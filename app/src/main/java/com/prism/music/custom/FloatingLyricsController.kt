package com.prism.music.custom

import android.app.Dialog
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.media3.common.Player
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.prism.music.AppContainer
import com.prism.music.PrismActivity
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.Lyrics
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes
import com.prism.music.playback.CarLyricsCard
import com.prism.music.playback.toSong
import com.prism.music.trBi
import com.prism.music.ui.player.defaultTranslateTarget
import com.prism.music.ui.tv.TvDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.function.Consumer
import kotlin.math.roundToInt

/**
 * NOCT 시스템 전역 플로팅 가사 컨트롤러.
 *
 * - **「NOCT 옵티컬 필 (Optical Lyrics Pill)」** & **「시네마 HUD (Cinema HUD)」** 2종 시그니처 오버레이를 관리합니다.
 * - Android 12+(API 31+) `isCrossWindowBlurEnabled`를 실시간 감지해 안전한 라운드 클리핑 블러 또는
 *   `#0B0B0F @ 90%` 스모크드 옵시디언으로 자동 전환합니다.
 * - 상단 카메라 펀치홀/노치 `WindowInsets` 높이를 계산해 자석 도킹 스냅과 자유 드래그 위치 기억을 지원합니다.
 * - 기존 플로팅 가사 자동 분위기 이펙트·화면 가장자리 링 연동 코드는 완전히 분리·제거되었습니다.
 */
class FloatingLyricsController(
    private val context: Context,
    private val c: AppContainer,
    private val player: Player,
    private val scope: CoroutineScope,
    private val onStateChanged: () -> Unit = {},
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private var configJob: Job? = null
    private var visibleJob: Job? = null
    private var permissionJob: Job? = null
    private var translateSettingJob: Job? = null
    private var loadJob: Job? = null
    private var translateJob: Job? = null
    private var tickJob: Job? = null
    private var pauseHideJob: Job? = null

    private var overlayDialog: Dialog? = null
    private var overlayView: FloatingLyricsOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var receiverRegistered = false
    private var blurListenerRegistered = false
    private var crossWindowBlurEnabled = false

    private var config = FloatingLyricsSettings.get(context)
    private var appVisible = c.visible.value
    private var screenInteractive = true
    private var pausedHidden = false

    private var currentSongId: String? = null
    private var loadedResourcesSongId: String? = null
    private var currentSong: Song? = null
    private var currentLyrics: Lyrics? = null
    private var currentTranslation: LyricsTranslator.Translation? = null
    private var currentArtwork: Bitmap? = null
    private var lastRenderedInstrumental: Boolean? = null
    private var lastEmptyFetchSongId: String? = null
    private var lastEmptyFetchAtMs: Long = 0L

    // Live drag tracking
    private var dragX: Int = 0
    private var dragY: Int = 0
    private var dragSnappedTop: Boolean = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    updateVisibility()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenInteractive = true
                    val blurNow = queryCrossWindowBlurEnabled()
                    if (crossWindowBlurEnabled != blurNow) {
                        crossWindowBlurEnabled = blurNow
                        overlayView?.setCrossWindowBlurEnabled(blurNow)
                        applyLayoutUpdate()
                    }
                    updateVisibility()
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val blurNow = queryCrossWindowBlurEnabled()
                    if (crossWindowBlurEnabled != blurNow) {
                        crossWindowBlurEnabled = blurNow
                        overlayView?.setCrossWindowBlurEnabled(blurNow)
                        applyLayoutUpdate()
                    }
                }
            }
        }
    }

    private val crossWindowBlurListener: Consumer<Boolean>? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Consumer { enabled ->
                if (crossWindowBlurEnabled != enabled) {
                    crossWindowBlurEnabled = enabled
                    overlayView?.setCrossWindowBlurEnabled(enabled)
                    applyLayoutUpdate()
                }
            }
        } else {
            null
        }

    fun start() {
        if (TvDevice.isTv(context)) return
        configJob?.cancel()
        visibleJob?.cancel()
        permissionJob?.cancel()
        translateSettingJob?.cancel()
        pauseHideJob?.cancel()
        config = FloatingLyricsSettings.get(context)
        appVisible = c.visible.value
        screenInteractive = power?.isInteractive != false
        pausedHidden = false
        crossWindowBlurEnabled = queryCrossWindowBlurEnabled()
        registerScreenReceiver()

        configJob = scope.launch(Dispatchers.Main) {
            FloatingLyricsSettings.observe(context).collect { next ->
                val prev = config
                config = next
                if (next.enabled && !prev.enabled) {
                    pausedHidden = false
                    pauseHideJob?.cancel()
                    lastEmptyFetchSongId = null
                }
                if (next.showTranslation && !prev.showTranslation && currentLyrics != null) {
                    currentSong?.let { song -> currentLyrics?.let { startTranslation(song, it) } }
                }
                if (next.enabled != prev.enabled ||
                    next.showMediaButton != prev.showMediaButton ||
                    next.touchThrough != prev.touchThrough
                ) {
                    onStateChanged()
                }
                syncNotification()
                updateVisibility(forceRelayout = true)
            }
        }

        visibleJob = scope.launch(Dispatchers.Main) {
            c.visible.collect { visible ->
                appVisible = visible
                updateVisibility()
            }
        }

        permissionJob = scope.launch(Dispatchers.Main) {
            FloatingLyricsSettings.permissionPulse.collect {
                syncNotification()
                onStateChanged()
                updateVisibility(forceRelayout = true)
            }
        }

        AiTranslationConfigStore.init(context)
        translateSettingJob = scope.launch(Dispatchers.Main) {
            combine(
                c.settings.flow.map { it.lyrics.translateTo }.distinctUntilChanged(),
                AiTranslationConfigStore.engineFlow,
                AiTranslationConfigStore.configFlow,
                CustomTranslationManager.lyricsRetranslateFlow,
                AiSecretStore.secretsVersionFlow,
            ) { targetLang, engine, aiCfg, retranslateVer, secretsVer ->
                arrayOf<Any>(targetLang, engine, aiCfg, retranslateVer, secretsVer).contentHashCode()
            }.distinctUntilChanged().drop(1).collectLatest {
                delay(250L)
                val song = currentSong
                val lyrics = currentLyrics
                if (config.enabled && config.showTranslation && song != null && lyrics != null) {
                    startTranslation(song, lyrics)
                }
            }
        }

        onSongChanged()
        onPlaybackChanged()
    }

    fun refreshNow() {
        if (TvDevice.isTv(context)) return
        val prev = config
        config = FloatingLyricsSettings.get(context)
        appVisible = c.visible.value
        screenInteractive = power?.isInteractive != false
        if (config.enabled) {
            pausedHidden = false
            pauseHideJob?.cancel()
            lastEmptyFetchSongId = null
        }
        if (config.enabled != prev.enabled ||
            config.showMediaButton != prev.showMediaButton ||
            config.touchThrough != prev.touchThrough
        ) {
            onStateChanged()
        }
        syncNotification()
        updateVisibility(forceRelayout = true)
    }

    fun stop() {
        configJob?.cancel()
        visibleJob?.cancel()
        permissionJob?.cancel()
        translateSettingJob?.cancel()
        loadJob?.cancel()
        translateJob?.cancel()
        tickJob?.cancel()
        pauseHideJob?.cancel()
        unregisterScreenReceiver()
        detachOverlay()
        FloatingLyricsNotification.cancel(context)
        currentSongId = null
        loadedResourcesSongId = null
        currentSong = null
        currentLyrics = null
        currentTranslation = null
        currentArtwork = null
        lastRenderedInstrumental = null
        lastEmptyFetchSongId = null
        lastEmptyFetchAtMs = 0L
    }

    fun onConfigurationChanged() {
        if (TvDevice.isTv(context)) return
        overlayView?.refreshDisplayMetrics()
        if (overlayView != null) {
            applyLayoutUpdate()
        }
    }

    private fun isActivelyPlaying(): Boolean =
        player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)

    private fun currentLyricPositionMs(): Long =
        (player.currentPosition + c.player.lyricShift.value).coerceAtLeast(0L)

    private fun createOverlayContext(): Context {
        val overlayBaseCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val dm = context.getSystemService(DisplayManager::class.java)
                val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
                val displayCtx = if (display != null) context.createDisplayContext(display) else context
                displayCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            }.recoverCatching {
                context.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            }.getOrElse { context }
        } else {
            context
        }
        return ContextThemeWrapper(overlayBaseCtx, android.R.style.Theme_Translucent_NoTitleBar)
    }

    private fun ensureCurrentSongSynced(): Boolean {
        val song = player.currentMediaItem?.toSong()
        if (song == null) {
            if (currentSongId == null && currentSong == null) return false
            currentSongId = null
            loadedResourcesSongId = null
            currentSong = null
            currentLyrics = null
            currentTranslation = null
            currentArtwork = null
            lastEmptyFetchSongId = null
            lastEmptyFetchAtMs = 0L
            loadJob?.cancel()
            translateJob?.cancel()
            return true
        }
        if (song.id == currentSongId && currentSong != null) return false

        currentSongId = song.id
        loadedResourcesSongId = null
        currentSong = song
        currentLyrics = null
        currentTranslation = null
        currentArtwork = null
        lastEmptyFetchSongId = null
        lastEmptyFetchAtMs = 0L

        overlayView?.setArtwork(null)
        overlayView?.updateLyricState(
            primary = "",
            translation = null,
            isInstrumental = true,
            karaokeProgress = 0f,
            songProgress = 0f,
        )
        lastRenderedInstrumental = true
        loadJob?.cancel()
        translateJob?.cancel()
        return true
    }

    fun onSongChanged() {
        if (TvDevice.isTv(context)) return
        val changed = ensureCurrentSongSynced()
        val song = currentSong
        if (changed && song != null && config.enabled) {
            loadSongResources(song)
        }
        syncNotification()
        updateVisibility()
    }

    private fun syncNotification() {
        if (TvDevice.isTv(context)) return
        FloatingLyricsNotification.sync(
            context = context,
            config = config,
            songTitle = currentSong?.title,
            hasSong = currentSong != null && player.mediaItemCount > 0,
        )
    }

    fun onPlaybackChanged() {
        if (TvDevice.isTv(context)) return
        val playing = isActivelyPlaying()
        overlayView?.setPlaying(playing)

        pauseHideJob?.cancel()
        if (playing) {
            pausedHidden = false
            updateVisibility()
        } else {
            tickJob?.cancel()
            tickJob = null
            if (config.hideWhenPaused) {
                pauseHideJob = scope.launch(Dispatchers.Main) {
                    delay(PAUSE_HIDE_DELAY_MS)
                    if (!isActivelyPlaying()) {
                        pausedHidden = true
                        updateVisibility()
                    }
                }
            } else {
                pausedHidden = false
                updateVisibility()
            }
            if (overlayView != null) runCatching { tickOnce() }
        }
    }

    private fun loadSongResources(song: Song, attachOnReady: Boolean = false) {
        loadJob?.cancel()
        loadedResourcesSongId = song.id
        loadJob = scope.launch(Dispatchers.Main, start = CoroutineStart.UNDISPATCHED) {
            // 1. 앨범 아트 로드 (96px 소프트 비트맵)
            launch {
                val bmp = withContext(Dispatchers.IO) { fetchArtwork(song.thumbnail) }
                if (currentSongId == song.id) {
                    currentArtwork = bmp
                    overlayView?.setArtwork(bmp)
                }
            }

            // 2. 동기화 가사 로드 (에피소드 제외)
            if (song.isEpisode) {
                if (attachOnReady && overlayView == null && shouldShowOverlay()) {
                    attachOverlay()
                }
                startTickerIfNeeded()
                tickOnce()
                return@launch
            }

            val fallbackAttach = if (attachOnReady) {
                launch {
                    delay(ATTACH_CACHE_WAIT_MS)
                    if (currentSongId == song.id && overlayView == null && shouldShowOverlay()) {
                        attachOverlay()
                        startTickerIfNeeded()
                        tickOnce()
                    }
                }
            } else {
                null
            }

            val cachedSynced = withContext(Dispatchers.IO) {
                runCatching { c.lyrics.savedOnly(song) }.getOrNull()
            }?.takeIf { isUsableSyncedLyrics(it) }
            fallbackAttach?.cancel()
            if (currentSongId != song.id) return@launch

            if (cachedSynced != null) {
                currentLyrics = cachedSynced
                lastEmptyFetchSongId = null
                if (overlayView == null && shouldShowOverlay()) {
                    attachOverlay()
                }
                startTickerIfNeeded()
                tickOnce()
                applyLayoutUpdate()
                overlayView?.post { applyLayoutUpdate() }
                if (config.showTranslation) {
                    startTranslation(song, cachedSynced)
                }
                return@launch
            }

            if (overlayView == null && shouldShowOverlay()) {
                attachOverlay()
                startTickerIfNeeded()
                tickOnce()
            }

            val fetched = withContext(Dispatchers.IO) {
                try {
                    c.lyrics.auto(song)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Floating lyrics fetch failed for ${song.id}: $e")
                    null
                }
            }
            if (currentSongId != song.id) return@launch

            val synced = fetched?.takeIf { isUsableSyncedLyrics(it) }
            currentLyrics = synced
            if (synced == null) {
                // Allow a clean retry when overlay visibility/settings update if network or cache had no synced lyrics
                loadedResourcesSongId = null
                lastEmptyFetchSongId = song.id
                lastEmptyFetchAtMs = SystemClock.elapsedRealtime()
            } else {
                lastEmptyFetchSongId = null
            }

            if (overlayView == null && shouldShowOverlay()) {
                attachOverlay()
            }
            startTickerIfNeeded()
            tickOnce()
            if (synced != null) {
                applyLayoutUpdate()
                overlayView?.post { applyLayoutUpdate() }
                if (config.showTranslation) {
                    startTranslation(song, synced)
                }
            }
        }
    }

    private fun startTranslation(song: Song, lyrics: Lyrics) {
        translateJob?.cancel()
        val lines = lyrics.lines
        if (lines.isEmpty()) return

        val texts = lines.map { l ->
            if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
        }
        if (texts.all { it.isBlank() }) return

        val targetLang = c.settings.current.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
        translateJob = scope.launch(Dispatchers.Main) {
            val result = withContext(Dispatchers.IO) {
                try {
                    CustomTranslationManager.translateSongLyrics(
                        context = context,
                        http = c.http,
                        translator = c.translator,
                        song = song,
                        lines = texts,
                        targetLang = targetLang,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Floating lyrics translation failed for ${song.id}: $e")
                    null
                }
            }
            if (currentSongId == song.id && result != null) {
                currentTranslation = result
                tickOnce()
            }
        }
    }

    private suspend fun fetchArtwork(thumbnail: String?): Bitmap? {
        val url = hiRes(thumbnail, 128) ?: return null
        return runCatching {
            val req = ImageRequest.Builder(context)
                .data(url)
                .size(96)
                .allowHardware(false)
                .build()
            (context.imageLoader.execute(req) as? SuccessResult)?.image?.toBitmap()
        }.getOrNull()
    }

    private fun shouldShowOverlay(): Boolean {
        if (TvDevice.isTv(context)) return false
        if (!config.enabled) return false
        if (!FloatingLyricsSettings.canDrawOverlays(context)) return false
        if (!screenInteractive) return false
        if (keyguard?.isKeyguardLocked == true) return false
        if (!config.showInApp && appVisible) return false
        if (currentSong == null) return false
        if (config.hideWhenPaused && pausedHidden && !isActivelyPlaying()) return false
        return player.mediaItemCount > 0
    }

    private fun updateVisibility(forceRelayout: Boolean = false) {
        ensureCurrentSongSynced()
        screenInteractive = power?.isInteractive != false
        if (!shouldShowOverlay()) {
            tickJob?.cancel()
            tickJob = null
            detachOverlay()
            return
        }

        val song = currentSong
        val needsLoad = song != null && shouldLoadResources(
            songId = song.id,
            loadedSongId = loadedResourcesSongId,
            hasSyncedLyrics = currentLyrics != null,
            loadJobActive = loadJob?.isActive == true,
            lastEmptySongId = lastEmptyFetchSongId,
            lastEmptyAtMs = lastEmptyFetchAtMs,
            nowMs = SystemClock.elapsedRealtime(),
        )
        if (song != null && needsLoad) {
            if (overlayView == null && currentLyrics == null && !song.isEpisode) {
                loadSongResources(song, attachOnReady = true)
                return
            }
            loadSongResources(song, attachOnReady = false)
        }

        if (overlayView == null) {
            attachOverlay()
        } else if (forceRelayout) {
            applyLayoutUpdate()
        }
        startTickerIfNeeded()
        tickOnce()
    }

    private fun attachOverlay() {
        val manager = wm ?: return
        if (!FloatingLyricsSettings.canDrawOverlays(context)) return

        crossWindowBlurEnabled = queryCrossWindowBlurEnabled()
        val themedCtx = createOverlayContext()

        val view = FloatingLyricsOverlayView(
            context = themedCtx,
            onPrev = {
                if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem() else player.seekTo(0L)
            },
            onPlayPause = {
                if (player.isPlaying) player.pause() else player.play()
            },
            onNext = {
                if (player.hasNextMediaItem()) player.seekToNextMediaItem()
            },
            onLock = {
                FloatingLyricsSettings.update(context) { it.copy(touchThrough = true) }
                Toast.makeText(
                    context,
                    trBi(
                        "터치 잠금됨 · 상단 알림바 또는 퀵타일에서 해제",
                        "Locked · Unlock from notification or Quick Settings tile",
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onToggleMode = {
                FloatingLyricsSettings.update(context) { it.copy(mode = it.mode.toggled()) }
            },
            onClose = {
                FloatingLyricsSettings.update(context) { it.copy(enabled = false, touchThrough = false) }
            },
            onOpenApp = {
                runCatching {
                    context.startActivity(
                        Intent(context, PrismActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            },
            onDragStart = {
                val lp = layoutParams
                dragX = lp?.x ?: 0
                dragY = lp?.y ?: topSafeDockYPx()
                dragSnappedTop = config.dockedTop
            },
            onDragMove = { dxPx, dyPx ->
                handleDragMove(dxPx, dyPx)
            },
            onDragEnd = {
                handleDragEnd()
            },
            onHudExpandedChanged = {
                applyLayoutUpdate()
            },
            onOverlaySizeChanged = {
                syncWindowOutlineAfterResize()
            },
        )

        crossWindowBlurEnabled = queryCrossWindowBlurEnabled()
        view.setCrossWindowBlurEnabled(crossWindowBlurEnabled)
        view.applyConfig(config)
        view.setArtwork(currentArtwork)
        view.setPlaying(isActivelyPlaying())
        lastRenderedInstrumental = applyLyricStateToView(view)

        val dialog = Dialog(themedCtx, android.R.style.Theme_Translucent_NoTitleBar).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCancelable(false)
            setCanceledOnTouchOutside(false)
            setContentView(
                view,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        val window = dialog.window
        if (window == null) {
            view.onDetached()
            return
        }

        // Bind Lifecycle/SavedState/ViewModelStore owners onto DecorView as well for Compose Recomposer
        window.decorView.setViewTreeLifecycleOwner(view)
        window.decorView.setViewTreeSavedStateRegistryOwner(view)
        window.decorView.setViewTreeViewModelStoreOwner(view)
        window.decorView.setPadding(0, 0, 0, 0)
        window.decorView.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                val cornerPx = FloatingLyricsOverlayView.NOCT_PILL_CORNER_RADIUS_DP * v.resources.displayMetrics.density
                val r = cornerPx.coerceAtMost(minOf(v.width, v.height) * 0.5f)
                outline.setRoundRect(0, 0, v.width, v.height, r)
            }
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.setDimAmount(0f)
        window.setLayout(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)

        val params = buildLayoutParams()
        applyWindowBlurSurface(window, view)
        val attrs = window.attributes
        attrs.copyFrom(params)
        window.attributes = attrs

        try {
            dialog.show()
            overlayDialog = dialog
            overlayView = view
            layoutParams = window.attributes
            registerCrossWindowBlurListener()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to attach floating lyrics overlay: $e")
            runCatching { dialog.dismiss() }
            view.onDetached()
            lastRenderedInstrumental = null
        }
    }

    private fun syncWindowOutlineAfterResize() {
        val window = overlayDialog?.window ?: return
        window.decorView.invalidateOutline()
    }

    private fun applyLayoutUpdate() {
        if (!FloatingLyricsSettings.canDrawOverlays(context)) {
            detachOverlay()
            return
        }
        val dialog = overlayDialog ?: return
        val window = dialog.window ?: return
        val view = overlayView ?: return
        view.setCrossWindowBlurEnabled(crossWindowBlurEnabled)
        view.applyConfig(config)
        val params = buildLayoutParams()
        try {
            applyWindowBlurSurface(window, view)
            val attrs = window.attributes
            attrs.copyFrom(params)
            window.attributes = attrs
            layoutParams = window.attributes
            view.invalidateOutline()
            view.requestLayout()
            window.decorView.invalidateOutline()
            window.decorView.requestLayout()
        } catch (e: WindowManager.BadTokenException) {
            Log.w(TAG, "Floating lyrics token invalid, detaching: $e")
            detachOverlay()
        } catch (e: SecurityException) {
            Log.w(TAG, "Floating lyrics permission revoked, detaching: $e")
            detachOverlay()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update floating lyrics layout: $e")
        }
    }

    /**
     * Android 12+(API 31+) `Window.setBackgroundBlurRadius()`로 **캡슐 내부 영역에만** 배경 블러를 적용합니다.
     * (`FLAG_BLUR_BEHIND`는 화면 전체를 흐리게 만들므로 절대 사용하지 않습니다!)
     * 미지원·저전력 기기 또는 시네마 HUD·컨트롤 HUD 확장 상태에서는 투명 윈도우 + 스모크드 옵시디언 폴백을 사용합니다.
     */
    private fun applyWindowBlurSurface(window: Window, view: FloatingLyricsOverlayView) {
        val useNativeBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            crossWindowBlurEnabled &&
            view.isNativeWindowBlurActive()
        val density = context.resources.displayMetrics.density
        window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        if (useNativeBlur) {
            window.setBackgroundDrawable(view.buildWindowBlurBackgroundDrawable())
            window.decorView.clipToOutline = true
            window.decorView.invalidateOutline()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                window.setBackgroundBlurRadius((NATIVE_BLUR_RADIUS_DP * density).roundToInt())
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                window.setBackgroundBlurRadius(0)
            }
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.decorView.clipToOutline = false
        }
    }

    private fun detachOverlay() {
        unregisterCrossWindowBlurListener()
        val dialog = overlayDialog
        val view = overlayView
        overlayDialog = null
        overlayView = null
        layoutParams = null
        lastRenderedInstrumental = null
        view?.onDetached()
        runCatching { dialog?.dismiss() }
    }

    private fun windowBoundsPx(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = runCatching { wm?.currentWindowMetrics?.bounds }.getOrNull()
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    private fun handleDragMove(dxPx: Float, dyPx: Float): Boolean {
        val window = overlayDialog?.window ?: return false
        val lp = layoutParams ?: return false
        val density = context.resources.displayMetrics.density
        val (screenWidthPx, screenHeightPx) = windowBoundsPx()
        val dockTopY = topSafeDockYPx()
        val maxY = (screenHeightPx - (72f * density).roundToInt()).coerceAtLeast(dockTopY)
        val halfSpanX = (screenWidthPx * 0.42f).roundToInt()

        dragX = (dragX + dxPx.roundToInt()).coerceIn(-halfSpanX, halfSpanX)
        dragY = (dragY + dyPx.roundToInt()).coerceIn(dockTopY, maxY)

        val nearDock = isWithinTopDockZone(dragY, dockTopY, density)
        dragSnappedTop = nearDock

        if (nearDock) {
            // Magnetic pull toward horizontal center right below the camera punch-hole
            lp.x = (dragX * 0.25f).roundToInt()
            lp.y = dockTopY
        } else {
            lp.x = dragX
            lp.y = dragY
        }

        runCatching { window.attributes = lp }
        return nearDock
    }

    private fun handleDragEnd() {
        val density = context.resources.displayMetrics.density
        val (screenWidthPx, _) = windowBoundsPx()
        if (dragSnappedTop) {
            FloatingLyricsSettings.update(context) { cur ->
                cur.copy(dockedTop = true)
            }
            // Guarantee immediate snap back to exact horizontal center (x = 0) even if dockedTop was already true
            applyLayoutUpdate()
        } else {
            val (xFraction, yDp) = computeFreePositionFromWindowCoords(
                windowX = dragX,
                windowY = dragY,
                screenWidthPx = screenWidthPx,
                density = density,
            )
            FloatingLyricsSettings.update(context) { cur ->
                cur.copy(
                    dockedTop = false,
                    posXFraction = xFraction,
                    posYDp = yDp,
                )
            }
            applyLayoutUpdate()
        }
    }

    private fun buildLayoutParams(): WindowManager.LayoutParams {
        val density = context.resources.displayMetrics.density
        val (screenWidthPx, screenHeightPx) = windowBoundsPx()
        val dockTopY = topSafeDockYPx()
        val maxY = (screenHeightPx - (72f * density).roundToInt()).coerceAtLeast(dockTopY)

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (config.touchThrough) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        val (targetX, targetY) = if (config.dockedTop) {
            0 to dockTopY
        } else {
            val halfSpanX = (screenWidthPx * 0.42f).roundToInt()
            val xPx = ((config.posXFraction - 0.5f) * screenWidthPx).roundToInt()
                .coerceIn(-halfSpanX, halfSpanX)
            val yPx = (config.posYDp * density).roundToInt().coerceIn(dockTopY, maxY)
            xPx to yPx
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = targetX
            y = targetY
            dimAmount = 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /**
     * 상단 카메라 펀치홀/노치 및 상태바 `WindowInsets` 높이를 계산하여 바로 아래에 깔끔하게
     * 자석 도킹되는 Y 좌표를 반환합니다.
     */
    private fun topSafeDockYPx(): Int {
        val density = context.resources.displayMetrics.density
        val clearancePx = (DOCK_CLEARANCE_DP * density).roundToInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insetTop = runCatching {
                val insets = wm?.currentWindowMetrics?.windowInsets
                val cutoutH = insets?.displayCutout?.boundingRectTop?.height() ?: 0
                val statusH = insets?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top ?: 0
                maxOf(cutoutH, statusH)
            }.getOrDefault(0)
            if (insetTop > 0) {
                return insetTop + clearancePx
            }
        }
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarPx = if (resId > 0) {
            context.resources.getDimensionPixelSize(resId)
        } else {
            (28f * density).roundToInt()
        }
        return statusBarPx.coerceIn((20f * density).roundToInt(), (56f * density).roundToInt()) + clearancePx
    }

    private fun queryCrossWindowBlurEnabled(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return runCatching { wm?.isCrossWindowBlurEnabled == true }.getOrDefault(false)
    }

    private fun registerCrossWindowBlurListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || blurListenerRegistered) return
        val listener = crossWindowBlurListener ?: return
        runCatching {
            wm?.addCrossWindowBlurEnabledListener(context.mainExecutor, listener)
            blurListenerRegistered = true
        }
    }

    private fun unregisterCrossWindowBlurListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !blurListenerRegistered) return
        val listener = crossWindowBlurListener ?: return
        blurListenerRegistered = false
        runCatching { wm?.removeCrossWindowBlurEnabledListener(listener) }
    }

    private fun startTickerIfNeeded() {
        if (!isActivelyPlaying()) {
            tickJob?.cancel()
            tickJob = null
            return
        }
        if (tickJob?.isActive == true) return
        tickJob = scope.launch(Dispatchers.Main) {
            try {
                while (isActive && isActivelyPlaying()) {
                    if (!FloatingLyricsSettings.canDrawOverlays(context)) {
                        detachOverlay()
                        break
                    }
                    runCatching { tickOnce() }
                    delay(TICK_INTERVAL_MS)
                }
            } finally {
                if (tickJob == coroutineContext[Job]) tickJob = null
            }
        }
    }

    private fun applyLyricStateToView(view: FloatingLyricsOverlayView): Boolean {
        val song = currentSong
        val pos = currentLyricPositionMs()
        val duration = player.duration
        val songProgress = if (duration > 0L) (pos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f

        val lyrics = currentLyrics
        if (song == null || lyrics == null || player.currentMediaItem?.mediaId != song.id) {
            // 가사 로딩 중이거나 가사가 없는 곡 → 우아한 [26.dp 앨범 아트 + 3줄 이퀄라이저] 미니 알약으로 접힘
            view.updateLyricState(
                primary = "",
                translation = null,
                isInstrumental = true,
                karaokeProgress = 0f,
                songProgress = songProgress,
            )
            return true
        }

        val lines = lyrics.lines
        val idx = CarLyricsCard.lineAt(lines, pos)
        val line = lines.getOrNull(idx)

        if (shouldCollapseToInstrumental(lines, idx, pos)) {
            view.updateLyricState(
                primary = "",
                translation = null,
                isInstrumental = true,
                karaokeProgress = 0f,
                songProgress = songProgress,
            )
            return true
        }

        val activeLine = line!!
        val origText = activeLine.text.trim()
        val transText = if (config.showTranslation) {
            currentTranslation
                ?.takeUnless { it.sameLanguage }
                ?.translations
                ?.getOrNull(idx)
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals(origText, ignoreCase = true) }
        } else {
            null
        }

        val nextSpokenTimeMs = findNextSpokenLine(lines, idx)?.timeMs
        val karaoke = computeKaraokeProgress(activeLine, pos, nextSpokenTimeMs)

        view.updateLyricState(
            primary = origText,
            translation = transText,
            isInstrumental = false,
            karaokeProgress = karaoke,
            songProgress = songProgress,
        )
        return false
    }

    private fun tickOnce() {
        val view = overlayView ?: return
        val prevInstrumental = lastRenderedInstrumental
        val nextInstrumental = applyLyricStateToView(view)
        lastRenderedInstrumental = nextInstrumental
        if (prevInstrumental == true && !nextInstrumental) {
            applyLayoutUpdate()
            overlayView?.post { applyLayoutUpdate() }
        }
    }

    private fun registerScreenReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        runCatching {
            // Exported on purpose: ACTION_USER_PRESENT is sent by System UI (protected broadcast),
            // so RECEIVER_NOT_EXPORTED drops unlock events on Android 14+ (matching LockScreenActivity).
            ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { context.unregisterReceiver(screenReceiver) }
    }

    companion object {
        private const val TAG = "FloatingLyrics"
        private const val TICK_INTERVAL_MS = 60L
        private const val PAUSE_HIDE_DELAY_MS = 3_000L
        private const val ATTACH_CACHE_WAIT_MS = 150L
        private const val NATIVE_BLUR_RADIUS_DP = 18f
        private const val DOCK_CLEARANCE_DP = 4f
        internal const val DOCK_SNAP_THRESHOLD_DP = 44f
        internal const val EMPTY_RETRY_COOLDOWN_MS = 3_000L

        internal fun isUsableSyncedLyrics(lyrics: Lyrics?): Boolean =
            lyrics != null &&
                lyrics.synced &&
                lyrics.lines.any { it.timeMs >= 0 && !it.isGap && it.text.isNotBlank() }

        internal fun shouldLoadResources(
            songId: String,
            loadedSongId: String?,
            hasSyncedLyrics: Boolean,
            loadJobActive: Boolean,
            lastEmptySongId: String?,
            lastEmptyAtMs: Long,
            nowMs: Long,
        ): Boolean {
            if (loadJobActive) return false
            if (loadedSongId != songId) return true
            if (!hasSyncedLyrics) {
                return lastEmptySongId != songId || (nowMs - lastEmptyAtMs) >= EMPTY_RETRY_COOLDOWN_MS
            }
            return false
        }

        /**
         * [afterIndex] 이후의 첫 번째 비공백 가사 줄을 리스트 복사 없이 O(k) 스캔으로 반환합니다.
         */
        internal fun findNextSpokenLine(lines: List<LyricLine>, afterIndex: Int): LyricLine? {
            val start = (afterIndex + 1).coerceAtLeast(0)
            for (i in start until lines.size) {
                val candidate = lines[i]
                if (!candidate.isGap && candidate.text.isNotBlank()) {
                    return candidate
                }
            }
            return null
        }

        /**
         * 간주(Instrumental) 또는 긴 가사 공백 구간인지 판별합니다.
         * 참일 때 옵티컬 필은 `[26.dp 둥근 앨범 아트 + 3줄 NoctMiniEqualizer]` 미니 알약으로 자동 축소됩니다.
         */
        internal fun shouldCollapseToInstrumental(
            lines: List<LyricLine>,
            activeIndex: Int,
            positionMs: Long,
        ): Boolean {
            val line = lines.getOrNull(activeIndex) ?: return true
            if (line.isGap || line.text.isBlank()) return true
            if (line.endMs > line.timeMs) {
                val next = findNextSpokenLine(lines, activeIndex)
                if (positionMs > line.endMs + 2_200L && (next == null || next.timeMs - positionMs > 3_000L)) {
                    return true
                }
            }
            return false
        }

        /**
         * 현재 재생 시각(`positionMs`)에 대응하는 0f..1f 가라오케 휘도 스윕 진행률을 계산합니다.
         * 단어 동기화(Word-synced) 가사는 단어별 문자 가중 보간을, 줄 동기화 가사는 라인 구간 선형 보간을 사용합니다.
         */
        internal fun computeKaraokeProgress(
            line: LyricLine,
            positionMs: Long,
            nextLineTimeMs: Long? = null,
        ): Float {
            if (line.isWordSynced) {
                val words = line.words
                val totalChars = words.sumOf { it.text.length }.coerceAtLeast(1)
                var charsDone = 0f
                for (w in words) {
                    val wLen = w.text.length.toFloat()
                    when {
                        positionMs >= w.endMs -> charsDone += wLen
                        positionMs <= w.startMs -> break
                        else -> {
                            val dur = (w.endMs - w.startMs).coerceAtLeast(1L)
                            val frac = ((positionMs - w.startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                            charsDone += wLen * frac
                            break
                        }
                    }
                }
                return (charsDone / totalChars.toFloat()).coerceIn(0f, 1f)
            }

            val start = line.timeMs
            val effectiveEnd = when {
                line.endMs > start -> line.endMs
                nextLineTimeMs != null && nextLineTimeMs > start -> nextLineTimeMs
                else -> start + 4_000L
            }
            val span = (effectiveEnd - start).coerceAtLeast(300L)
            return ((positionMs - start).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        }

        /**
         * 드래그 Y 좌표가 상단 카메라 펀치홀 자석 도킹 구간 안인지 판별합니다.
         */
        internal fun isWithinTopDockZone(
            dragYPx: Int,
            dockTopYPx: Int,
            density: Float,
        ): Boolean = dragYPx <= dockTopYPx + (DOCK_SNAP_THRESHOLD_DP * density).roundToInt()

        /**
         * WindowManager 좌표(`Gravity.TOP or Gravity.CENTER_HORIZONTAL`)를 영속화할
         * 정규화 좌표(`posXFraction`, `posYDp`)로 변환합니다.
         */
        internal fun computeFreePositionFromWindowCoords(
            windowX: Int,
            windowY: Int,
            screenWidthPx: Int,
            density: Float,
        ): Pair<Float, Float> {
            val safeWidth = screenWidthPx.coerceAtLeast(1)
            val safeDensity = density.coerceAtLeast(0.5f)
            val xFraction = (0.5f + windowX.toFloat() / safeWidth.toFloat())
                .coerceIn(FloatingLyricsConfig.POS_X_RANGE)
            val yDp = (windowY.toFloat() / safeDensity)
                .coerceIn(FloatingLyricsConfig.POS_Y_DP_RANGE)
            return xFraction to yDp
        }
    }
}
