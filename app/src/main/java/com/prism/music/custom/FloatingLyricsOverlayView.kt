package com.prism.music.custom

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint as AndroidPaint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import com.prism.music.ui.theme.PrismIcons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.prism.music.trBi
import com.prism.music.ui.theme.obsidian.NoctMiniEqualizer
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * NOCT 시스템 전역 플로팅 가사 오버레이 호스트 뷰.
 *
 * - **모드 1 — 「NOCT 옵티컬 필 (Optical Lyrics Pill)」:**
 *   양끝이 완전히 둥근 `24.dp` 슬림 캡슐(`animateContentSize(spring)`), 간주 시 `[26.dp 앨범 아트 + 3줄 NoctMiniEqualizer]`
 *   미니 알약 자동 축소, `#0B0B0F @ 86%` 유리 물성(Android 12+ `isCrossWindowBlurEnabled` 지원 시 `24.dp`
 *   `ShapeDrawable` + `ViewOutlineProvider` 클리핑 블러, 미지원 시 `#0B0B0F @ 90%` 스모크드 옵시디언 폴백),
 *   상단 중앙 집중형 `0.75.dp` 타원 캐치라이트(`white 0.24f → 0.04f`), 하단 평탄 직선 `1.5.dp` 진행선.
 * - **모드 2 — 「시네마 플로팅 자막 (Cinema HUD)」:**
 *   캡슐·박스·앨범 아트·글자 외곽선(Stroke) 전부 배제, 글자 뒤편에만 넓은 Soft Radial Dark Halo(`#000000 @ 0.50f`) +
 *   이중 소프트 드롭 섀도우를 깔아 흰/어두운 화면 모두에서 선명하게 읽히는 영화 자막 HUD.
 * - **평소 Idle 상태 버튼 0개**, 1회 탭 시 3초 자동 접힘 모노크롬 라인 Control HUD,
 *   잠금(`FLAG_NOT_TOUCHABLE`) 시 자물쇠 아이콘 없이 질감(`86% → 70%`)과 슬림화만으로 전달,
 *   상단 카메라 펀치홀 아래 자석 도킹 스냅 지원.
 */
class FloatingLyricsOverlayView(
    context: Context,
    private val onPrev: () -> Unit,
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onLock: () -> Unit,
    private val onToggleMode: () -> Unit,
    private val onClose: () -> Unit,
    private val onOpenApp: () -> Unit,
    private val onDragStart: () -> Unit,
    private val onDragMove: (dxPx: Float, dyPx: Float) -> Boolean,
    private val onDragEnd: () -> Unit,
    private val onHudExpandedChanged: (Boolean) -> Unit,
    private val onOverlaySizeChanged: () -> Unit = {},
) : FrameLayout(context), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val handler = Handler(Looper.getMainLooper())

    // Compose reactive state (zero layout/allocation thrash in WindowManager)
    private var configState by mutableStateOf(FloatingLyricsConfig())
    private var lyricTextState by mutableStateOf("")
    private var transTextState by mutableStateOf<String?>(null)
    private var instrumentalState by mutableStateOf(true)
    private var karaokeProgressState by mutableFloatStateOf(0f)
    private var songProgressState by mutableFloatStateOf(0f)
    private var artworkState by mutableStateOf<ImageBitmap?>(null)
    private var playingState by mutableStateOf(false)
    private var hudExpandedState by mutableStateOf(false)
    private var crossWindowBlurSupported by mutableStateOf(false)
    private var isDraggingState by mutableStateOf(false)
    private var dragNearDockState by mutableStateOf(false)
    private var maxPillWidthDpState by mutableStateOf(computeMaxPillWidthDp())

    private val composeView: ComposeView
    private var pillCornerRadiusPx = NOCT_PILL_CORNER_RADIUS_DP * context.resources.displayMetrics.density

    private val autoCollapseRunnable = Runnable { setHudExpanded(false) }
    private val longPressRunnable = Runnable {
        if (pointerActive && !dragging && !configState.touchThrough) {
            longPressTriggered = true
            onOpenApp()
        }
    }

    private var pointerActive = false
    private var dragging = false
    private var longPressTriggered = false
    private var touchStartedInHud = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f

    init {
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED

        setViewTreeLifecycleOwner(this)
        setViewTreeSavedStateRegistryOwner(this)
        setViewTreeViewModelStoreOwner(this)

        clipChildren = false
        clipToPadding = false

        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = pillCornerRadiusPx.coerceAtMost(view.height * 0.5f)
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }

        composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(this@FloatingLyricsOverlayView)
            setViewTreeSavedStateRegistryOwner(this@FloatingLyricsOverlayView)
            setViewTreeViewModelStoreOwner(this@FloatingLyricsOverlayView)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            setContent {
                NoctFloatingOverlayContent(
                    config = configState,
                    lyricText = lyricTextState,
                    transText = transTextState,
                    isInstrumental = instrumentalState,
                    karaokeProgress = karaokeProgressState,
                    songProgress = songProgressState,
                    artwork = artworkState,
                    isPlaying = playingState,
                    hudExpanded = hudExpandedState,
                    useNativeBlurSurface = isNativeWindowBlurActive(),
                    dragNearDock = dragNearDockState,
                    maxPillWidth = maxPillWidthDpState,
                    onPrev = {
                        scheduleHudAutoCollapse()
                        onPrev()
                    },
                    onPlayPause = {
                        scheduleHudAutoCollapse()
                        onPlayPause()
                    },
                    onNext = {
                        scheduleHudAutoCollapse()
                        onNext()
                    },
                    onLock = {
                        setHudExpanded(false)
                        onLock()
                    },
                    onToggleMode = {
                        scheduleHudAutoCollapse()
                        onToggleMode()
                    },
                    onClose = {
                        setHudExpanded(false)
                        onClose()
                    },
                )
            }
        }
        addView(composeView)
        syncWindowBlurSurface()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshDisplayMetrics()
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshDisplayMetrics()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) {
            invalidateOutline()
            onOverlaySizeChanged()
        }
    }

    fun refreshDisplayMetrics() {
        val currentDensity = context.resources.displayMetrics.density.coerceAtLeast(0.5f)
        pillCornerRadiusPx = NOCT_PILL_CORNER_RADIUS_DP * currentDensity
        maxPillWidthDpState = computeMaxPillWidthDp()
        invalidateOutline()
    }

    private fun computeMaxPillWidthDp(): Dp {
        val currentDensity = context.resources.displayMetrics.density.coerceAtLeast(0.5f)
        val widthPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { windowManager?.currentWindowMetrics?.bounds?.width() }
                .getOrNull()
                ?.takeIf { it > 0 }
                ?: context.resources.displayMetrics.widthPixels
        } else {
            context.resources.displayMetrics.widthPixels
        }
        return (widthPx / currentDensity * NOCT_PILL_MAX_WIDTH_FRACTION).dp
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(autoCollapseRunnable)
        handler.removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    fun onDetached() {
        handler.removeCallbacks(autoCollapseRunnable)
        handler.removeCallbacks(longPressRunnable)
        runCatching { composeView.disposeComposition() }
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        }
        store.clear()
    }

    fun isNativeWindowBlurActive(): Boolean =
        crossWindowBlurSupported &&
            configState.mode == FloatingLyricsMode.OPTICAL_PILL &&
            !hudExpandedState

    fun isHudExpanded(): Boolean = hudExpandedState

    fun setCrossWindowBlurEnabled(enabled: Boolean) {
        if (crossWindowBlurSupported == enabled) return
        crossWindowBlurSupported = enabled
        syncWindowBlurSurface()
        invalidateOutline()
    }

    fun applyConfig(config: FloatingLyricsConfig) {
        configState = config
        if (config.touchThrough && hudExpandedState) {
            setHudExpanded(false)
        }
        syncWindowBlurSurface()
    }

    fun setArtwork(bitmap: Bitmap?) {
        artworkState = bitmap?.takeUnless { it.isRecycled }?.let { runCatching { it.asImageBitmap() }.getOrNull() }
    }

    fun setPlaying(playing: Boolean) {
        playingState = playing
    }

    fun updateLyricState(
        primary: String,
        translation: String?,
        isInstrumental: Boolean,
        karaokeProgress: Float,
        songProgress: Float,
    ) {
        if (lyricTextState != primary) lyricTextState = primary
        if (transTextState != translation) transTextState = translation
        if (instrumentalState != isInstrumental) instrumentalState = isInstrumental
        karaokeProgressState = karaokeProgress.coerceIn(0f, 1f)
        songProgressState = songProgress.coerceIn(0f, 1f)
    }

    private fun setHudExpanded(expanded: Boolean) {
        val next = expanded && !configState.touchThrough
        if (hudExpandedState == next) {
            if (next) scheduleHudAutoCollapse()
            return
        }
        hudExpandedState = next
        handler.removeCallbacks(autoCollapseRunnable)
        if (next) {
            scheduleHudAutoCollapse()
        }
        syncWindowBlurSurface()
        onHudExpandedChanged(next)
    }

    private fun scheduleHudAutoCollapse() {
        handler.removeCallbacks(autoCollapseRunnable)
        handler.postDelayed(autoCollapseRunnable, HUD_AUTO_COLLAPSE_MS)
    }

    /**
     * Android 12+ `Window.setBackgroundBlurRadius()`가 둥근 `24.dp` 캡슐 바깥으로 사각형 블러 잔상을
     * 흘리지 않도록 `GradientDrawable.getOutline()`이 정확한 24dp 라운드 아웃라인을 제공하도록 구성합니다.
     */
    fun buildWindowBlurBackgroundDrawable(): GradientDrawable {
        val fillAlpha = if (configState.touchThrough) NOCT_PILL_LOCKED_ALPHA else NOCT_PILL_BLUR_ALPHA
        val a = (fillAlpha * 255f).roundToInt().coerceIn(0, 255)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = pillCornerRadiusPx
            setColor(android.graphics.Color.argb(a, 0x0B, 0x0B, 0x0F))
        }
    }

    /**
     * 루트 뷰 클리핑 및 아웃라인을 현재 블러/모드 상태와 동기화합니다.
     */
    private fun syncWindowBlurSurface() {
        val nativeBlur = isNativeWindowBlurActive()
        background = null
        if (nativeBlur) {
            clipToOutline = true
            elevation = 10f * context.resources.displayMetrics.density
            invalidateOutline()
            invalidate()
        } else {
            clipToOutline = false
            elevation = 0f
            invalidate()
        }
    }

    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (configState.touchThrough) return false

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                pointerActive = true
                dragging = false
                longPressTriggered = false
                downRawX = ev.rawX
                downRawY = ev.rawY
                lastRawX = ev.rawX
                lastRawY = ev.rawY
                // Expanded Control HUD occupies the lower ~64.dp band when open
                val hudBandTopPx = if (hudExpandedState) {
                    (height - 64f * context.resources.displayMetrics.density).coerceAtLeast(0f)
                } else {
                    Float.MAX_VALUE
                }
                touchStartedInHud = hudExpandedState && ev.y >= hudBandTopPx
                if (!touchStartedInHud) {
                    handler.removeCallbacks(longPressRunnable)
                    handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                }
                super.dispatchTouchEvent(ev)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!pointerActive) return super.dispatchTouchEvent(ev)
                if (touchStartedInHud) {
                    return super.dispatchTouchEvent(ev)
                }
                val pointerIndex = ev.findPointerIndex(activePointerId)
                if (pointerIndex < 0) return super.dispatchTouchEvent(ev)
                val curRawX = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    ev.getRawX(pointerIndex)
                } else {
                    ev.rawX
                }
                val curRawY = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    ev.getRawY(pointerIndex)
                } else {
                    ev.rawY
                }
                val totalDist = hypot(curRawX - downRawX, curRawY - downRawY)
                if (!dragging && totalDist > touchSlop) {
                    dragging = true
                    isDraggingState = true
                    handler.removeCallbacks(longPressRunnable)
                    if (hudExpandedState) setHudExpanded(false)
                    onDragStart()
                    // Cancel pressed visual state inside ComposeView while dragging
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                }
                if (dragging) {
                    val dx = curRawX - lastRawX
                    val dy = curRawY - lastRawY
                    lastRawX = curRawX
                    lastRawY = curRawY
                    dragNearDockState = onDragMove(dx, dy)
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val actionIndex = ev.actionIndex
                val liftedId = ev.getPointerId(actionIndex)
                if (liftedId == activePointerId) {
                    val newIndex = if (actionIndex == 0) 1 else 0
                    if (newIndex < ev.pointerCount) {
                        activePointerId = ev.getPointerId(newIndex)
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            lastRawX = ev.getRawX(newIndex)
                            lastRawY = ev.getRawY(newIndex)
                        } else {
                            lastRawX = ev.rawX
                            lastRawY = ev.rawY
                        }
                    } else {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                }
                return super.dispatchTouchEvent(ev)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                val wasDragging = dragging
                val wasLongPress = longPressTriggered
                val wasInHud = touchStartedInHud
                val isUp = ev.actionMasked == MotionEvent.ACTION_UP
                activePointerId = MotionEvent.INVALID_POINTER_ID
                pointerActive = false
                dragging = false
                longPressTriggered = false
                touchStartedInHud = false
                isDraggingState = false
                dragNearDockState = false

                if (wasDragging) {
                    onDragEnd()
                    return true
                }
                if (wasInHud) {
                    return super.dispatchTouchEvent(ev)
                }
                super.dispatchTouchEvent(ev)
                if (isUp && !wasLongPress) {
                    setHudExpanded(!hudExpandedState)
                }
                return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    companion object {
        const val NOCT_PILL_CORNER_RADIUS_DP: Float = 6f
        const val NOCT_PILL_MAX_WIDTH_FRACTION: Float = 0.92f
        const val NOCT_PILL_BLUR_ALPHA: Float = 0.86f
        const val NOCT_PILL_FALLBACK_ALPHA: Float = 0.90f
        val NOCT_PILL_FALLBACK_TOP_COLOR: Color = Color(0xFF1E1E24)
        val NOCT_PILL_FALLBACK_BOTTOM_COLOR: Color = Color(0xFF111115)
        const val NOCT_PILL_FALLBACK_TOP_ALPHA: Float = 0.94f
        const val NOCT_PILL_FALLBACK_BOTTOM_ALPHA: Float = 0.96f
        const val NOCT_PILL_LOCKED_ALPHA: Float = 0.70f
        const val HUD_AUTO_COLLAPSE_MS: Long = 3_000L
        private const val LONG_PRESS_MS: Long = 480L
    }
}

// ----------------------------------------------------------------------------
// Compose Optical Pill & Cinema HUD UI
// ----------------------------------------------------------------------------

internal val NoctObsidianGlassBase: Color = Color(0xFF0B0B0F)
internal val NoctTranslationInk: Color = Color(0xFFA4A4B0)
internal val NoctKaraokeUnplayedInk: Color = Color(0xFF8A8A98)
internal val NoctSilverInk: Color = Color(0xFFE6E6EE)

@Composable
internal fun NoctFloatingOverlayContent(
    config: FloatingLyricsConfig,
    lyricText: String,
    transText: String?,
    isInstrumental: Boolean,
    karaokeProgress: Float,
    songProgress: Float,
    artwork: ImageBitmap?,
    isPlaying: Boolean,
    hudExpanded: Boolean,
    useNativeBlurSurface: Boolean,
    dragNearDock: Boolean,
    maxPillWidth: Dp,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onLock: () -> Unit,
    onToggleMode: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .wrapContentSize()
            .testTag("noct_floating_overlay_root"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (config.mode) {
            FloatingLyricsMode.OPTICAL_PILL -> {
                OpticalLyricsPillSurface(
                    config = config,
                    lyricText = lyricText,
                    transText = transText,
                    isInstrumental = isInstrumental,
                    karaokeProgress = karaokeProgress,
                    songProgress = songProgress,
                    artwork = artwork,
                    isPlaying = isPlaying,
                    useNativeBlurSurface = useNativeBlurSurface,
                    isDockedCompact = config.dockedTop || dragNearDock,
                    maxPillWidth = maxPillWidth,
                )
            }

            FloatingLyricsMode.CINEMA_HUD -> {
                CinemaFloatingSubtitleHud(
                    config = config,
                    lyricText = lyricText,
                    transText = transText,
                    isInstrumental = isInstrumental,
                    karaokeProgress = karaokeProgress,
                    hudExpanded = hudExpanded,
                    maxWidth = maxPillWidth,
                )
            }
        }

        // 1-Tap 3-Second Monochrome Line Control HUD (Idle state: 0 buttons!)
        AnimatedVisibility(
            visible = hudExpanded && !config.touchThrough,
            enter = fadeIn(tween(180)) + expandVertically(
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                expandFrom = Alignment.Top,
            ),
            exit = fadeOut(tween(150)) + shrinkVertically(
                animationSpec = tween(160),
                shrinkTowards = Alignment.Top,
            ),
        ) {
            NoctControlHudBar(
                mode = config.mode,
                isPlaying = isPlaying,
                onPrev = onPrev,
                onPlayPause = onPlayPause,
                onNext = onNext,
                onLock = onLock,
                onToggleMode = onToggleMode,
                onClose = onClose,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
internal fun OpticalLyricsPillSurface(
    config: FloatingLyricsConfig,
    lyricText: String,
    transText: String?,
    isInstrumental: Boolean,
    karaokeProgress: Float,
    songProgress: Float,
    artwork: ImageBitmap?,
    isPlaying: Boolean,
    useNativeBlurSurface: Boolean,
    isDockedCompact: Boolean,
    maxPillWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val locked = config.touchThrough
    val targetBgAlpha = when {
        locked -> FloatingLyricsOverlayView.NOCT_PILL_LOCKED_ALPHA
        useNativeBlurSurface -> FloatingLyricsOverlayView.NOCT_PILL_BLUR_ALPHA
        else -> FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_ALPHA
    }
    val bgAlpha by animateFloatAsState(
        targetValue = targetBgAlpha,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "pill_bg_alpha",
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (locked) 0.82f else 1.0f,
        animationSpec = tween(durationMillis = 220),
        label = "pill_content_alpha",
    )
    val lockedScale by animateFloatAsState(
        targetValue = if (locked) 0.965f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 360f),
        label = "pill_locked_scale",
    )
    val verticalPad by animateDpAsState(
        targetValue = when {
            isInstrumental -> if (locked) 5.dp else 6.dp
            locked -> 5.dp
            isDockedCompact -> 6.dp
            else -> 8.dp
        },
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
        label = "pill_vpad",
    )
    val horizontalPad by animateDpAsState(
        targetValue = when {
            isInstrumental -> 10.dp
            isDockedCompact -> 12.dp
            else -> 14.dp
        },
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
        label = "pill_hpad",
    )

    // When native Android 12+ cross-window blur is active, use zero outer shadow gutter so the
    // Window round-rect outline clips the blur tightly to 24.dp with zero square bleed.
    // On fallback path, reserve generous gutter (18dp H / 16dp V) so soft 14dp shadow never clips on white apps.
    val outerShadowPaddingH = if (useNativeBlurSurface) 0.dp else 18.dp
    val outerShadowPaddingV = if (useNativeBlurSurface) 0.dp else 16.dp
    val cornerDp = FloatingLyricsOverlayView.NOCT_PILL_CORNER_RADIUS_DP.dp
    val pillShape = RoundedCornerShape(cornerDp)

    Box(
        modifier = modifier
            .padding(
                horizontal = outerShadowPaddingH,
                vertical = outerShadowPaddingV,
            )
            .graphicsLayer {
                scaleX = lockedScale
                scaleY = lockedScale
            }
            .wrapContentWidth()
            .widthIn(max = maxPillWidth)
            .animateContentSize(
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
            )
            .drawWithCache {
                val rPx = cornerDp.toPx().coerceAtMost(size.height * 0.5f)
                val catchlightStrokePx = com.prism.music.ui.theme.obsidian.snapObsidianStrokePx(0.75.dp.toPx())
                val outerRimStrokePx = com.prism.music.ui.theme.obsidian.snapObsidianStrokePx(0.75.dp.toPx())
                val progressHeightPx = 1.5.dp.toPx()
                val progressBottomMarginPx = 2.dp.toPx()

                // Anodized Smoked Obsidian live fallback (#1E1E24 @ 0.94f -> #111115 @ 0.96f)
                val anodizedFallbackBrush = Brush.verticalGradient(
                    0.00f to FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_TOP_COLOR.copy(
                        alpha = if (locked) 0.78f else FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_TOP_ALPHA,
                    ),
                    1.00f to FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_BOTTOM_COLOR.copy(
                        alpha = if (locked) 0.82f else FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_BOTTOM_ALPHA,
                    ),
                    startY = 0f,
                    endY = size.height,
                )

                // NOCT Signature 0.75dp top-center elliptical pure-white catchlight (0.24f -> 0.04f)
                val catchlightBrush = buildTopEllipticalCatchlight(
                    width = size.width,
                    height = size.height,
                    peakAlpha = 0.24f,
                    edgeAlpha = 0.04f,
                )

                // Soft layered shadow (zero BlurMaskFilter to avoid Skia/Vulkan alpha-mask churn in overlay windows)
                val shadowPaint = if (!useNativeBlurSurface) {
                    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                        style = AndroidPaint.Style.FILL
                        color = android.graphics.Color.argb(122, 0, 0, 0)
                    }
                } else {
                    null
                }
                val shadowRings = floatArrayOf(8.dp.toPx(), 4.dp.toPx(), 1.5.dp.toPx())
                val shadowRingWeights = floatArrayOf(0.22f, 0.34f, 0.44f)
                val shadowOffsetY = 4.dp.toPx()

                onDrawBehind {
                    if (shadowPaint != null) {
                        val sAlpha = if (locked) 76 else 128
                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            for (i in 0..2) {
                                val pad = shadowRings[i]
                                shadowPaint.alpha = (sAlpha * shadowRingWeights[i]).toInt().coerceIn(0, 255)
                                nc.drawRoundRect(
                                    -pad,
                                    shadowOffsetY - pad * 0.4f,
                                    size.width + pad,
                                    size.height + shadowOffsetY + pad,
                                    rPx + pad * 0.6f,
                                    rPx + pad * 0.6f,
                                    shadowPaint,
                                )
                            }
                        }
                    }

                    // Anodized Smoked Obsidian fallback (#1E1E24 @ 0.94f -> #111115 @ 0.96f) when cross-window blur is off
                    if (!useNativeBlurSurface) {
                        drawRoundRect(
                            brush = anodizedFallbackBrush,
                            cornerRadius = CornerRadius(rPx, rPx),
                        )
                    }

                    // Outer dark architectural rim (#000000 @ 0.40f) for razor clarity over white apps
                    drawRoundRect(
                        color = Color.Black.copy(alpha = if (locked) 0.28f else 0.40f),
                        topLeft = Offset(outerRimStrokePx * 0.5f, outerRimStrokePx * 0.5f),
                        size = Size(
                            (size.width - outerRimStrokePx).coerceAtLeast(1f),
                            (size.height - outerRimStrokePx).coerceAtLeast(1f),
                        ),
                        cornerRadius = CornerRadius(rPx, rPx),
                        style = Stroke(width = outerRimStrokePx),
                    )

                    // Inner top-center elliptical pure-white catchlight (0.75dp, 0.24f -> 0.04f)
                    val inset = outerRimStrokePx + catchlightStrokePx * 0.5f
                    drawRoundRect(
                        brush = catchlightBrush,
                        topLeft = Offset(inset, inset),
                        size = Size(
                            (size.width - inset * 2f).coerceAtLeast(1f),
                            (size.height - inset * 2f).coerceAtLeast(1f),
                        ),
                        cornerRadius = CornerRadius((rPx - inset).coerceAtLeast(0f), (rPx - inset).coerceAtLeast(0f)),
                        alpha = if (locked) 0.65f else 1.0f,
                        style = Stroke(width = catchlightStrokePx),
                    )

                    // Bottom flat straight-segment 1.5dp hairline progress bar (strictly inside flat bottom!)
                    val flatStart = (rPx + 2.dp.toPx()).coerceAtMost(size.width * 0.42f)
                    val flatWidth = (size.width - flatStart * 2f)
                    if (!isInstrumental && flatWidth > 14.dp.toPx()) {
                        val barY = size.height - progressBottomMarginPx - progressHeightPx
                        val capR = progressHeightPx * 0.5f
                        drawRoundRect(
                            color = Color.White.copy(alpha = if (locked) 0.05f else 0.09f),
                            topLeft = Offset(flatStart, barY),
                            size = Size(flatWidth, progressHeightPx),
                            cornerRadius = CornerRadius(capR, capR),
                        )
                        val p = songProgress.coerceIn(0f, 1f)
                        if (p > 0.005f) {
                            drawRoundRect(
                                color = Color.White.copy(alpha = if (locked) 0.28f else 0.44f),
                                topLeft = Offset(flatStart, barY),
                                size = Size((flatWidth * p).coerceAtLeast(progressHeightPx), progressHeightPx),
                                cornerRadius = CornerRadius(capR, capR),
                            )
                        }
                    }
                }
            }
            .clip(pillShape)
            .padding(horizontal = horizontalPad, vertical = verticalPad)
            .testTag("noct_optical_pill"),
        contentAlignment = Alignment.Center,
    ) {
        if (isInstrumental) {
            // Instrumental / Lyric-Gap Auto-Collapse: ultra-sleek [26.dp rounded album art + 3-bar NoctMiniEqualizer] mini pill
            Row(
                modifier = Modifier
                    .graphicsLayer { alpha = contentAlpha }
                    .testTag("noct_optical_pill_instrumental"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MiniRoundedAlbumArt(artwork = artwork, size = 26.dp)
                NoctMiniEqualizer(
                    playing = isPlaying,
                    color = NoctSilverInk,
                    modifier = Modifier.size(14.dp),
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .graphicsLayer { alpha = contentAlpha }
                    .padding(bottom = 2.dp), // breathing clearance above bottom 1.5dp hairline progress
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left 26.dp visual anchor: Album Art or 3-bar silver NoctMiniEqualizer
                when (config.leftAccessory) {
                    FloatingLeftAccessory.ALBUM_ART -> {
                        MiniRoundedAlbumArt(artwork = artwork, size = 26.dp)
                    }
                    FloatingLeftAccessory.EQUALIZER -> {
                        Box(
                            modifier = Modifier.size(26.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            NoctMiniEqualizer(
                                playing = isPlaying,
                                color = NoctSilverInk,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.width(10.dp))

                // Right: 1~2 lines of lyrics with 4.dp micro upward fade & karaoke luminance sweep
                val lyricBundle = remember(lyricText, transText, config.showTranslation) {
                    LyricDisplayPair(
                        primary = lyricText,
                        translation = if (config.showTranslation) transText?.takeIf { it.isNotBlank() } else null,
                    )
                }
                val origSizeSp = (13.5f * config.fontScale).sp
                val transSizeSp = (11.5f * config.fontScale).sp
                val slideOffsetPx = with(LocalDensity.current) { 4.dp.roundToPx() }

                AnimatedContent(
                    targetState = lyricBundle,
                    modifier = Modifier.weight(1f, fill = false),
                    transitionSpec = {
                        (slideInVertically(
                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                            initialOffsetY = { slideOffsetPx },
                        ) + fadeIn(tween(220))) togetherWith
                            (slideOutVertically(
                                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                                targetOffsetY = { -slideOffsetPx },
                            ) + fadeOut(tween(150)))
                    },
                    label = "pill_lyric_fade",
                ) { pair ->
                    Column(
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        val sweptText = remember(pair.primary, karaokeProgress) {
                            buildKaraokeSweepText(
                                text = pair.primary,
                                progress = karaokeProgress,
                                sungColor = Color.White,
                                upcomingColor = NoctKaraokeUnplayedInk,
                            )
                        }
                        Text(
                            text = sweptText,
                            style = TextStyle(
                                fontSize = origSizeSp,
                                lineHeight = (13.5f * config.fontScale * 1.24f).sp,
                                fontWeight = FontWeight.SemiBold,
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                            ),
                            softWrap = true,
                            maxLines = Int.MAX_VALUE,
                            overflow = TextOverflow.Clip,
                        )
                        if (pair.translation != null) {
                            Text(
                                text = pair.translation,
                                style = TextStyle(
                                    color = NoctTranslationInk,
                                    fontSize = transSizeSp,
                                    lineHeight = (11.5f * config.fontScale * 1.22f).sp,
                                    fontWeight = FontWeight.Normal,
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                ),
                                softWrap = true,
                                maxLines = Int.MAX_VALUE,
                                overflow = TextOverflow.Clip,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Secondary Minimal Mode: 「시네마 플로팅 자막 (Cinema HUD)」.
 *
 * - Strictly ZERO capsule, ZERO background box, ZERO album art, ZERO black text stroke!
 * - Pure cinema subtitle typography backed solely by a wide, seamless Soft Radial Dark Halo
 *   (`#000000 @ 0.50f`, large feathered radius) + dual soft drop shadow for effortless legibility
 *   on both pure-white apps and pitch-dark full-screen video/games.
 */
@Composable
internal fun CinemaFloatingSubtitleHud(
    config: FloatingLyricsConfig,
    lyricText: String,
    transText: String?,
    isInstrumental: Boolean,
    karaokeProgress: Float,
    hudExpanded: Boolean,
    maxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val locked = config.touchThrough
    val showSubtitle = !isInstrumental && lyricText.isNotBlank()
    val alphaTarget = when {
        !showSubtitle && hudExpanded -> 0.55f
        !showSubtitle -> 0.0f
        locked -> 0.78f
        else -> 1.0f
    }
    val hudAlpha by animateFloatAsState(
        targetValue = alphaTarget,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "cinema_hud_alpha",
    )

    if (!showSubtitle && hudAlpha <= 0.01f && !hudExpanded) {
        // Keep tiny invisible anchor during instrumental silence so layout never jumps
        Spacer(Modifier.size(1.dp))
        return
    }

    val displayPair = remember(lyricText, transText, config.showTranslation, showSubtitle) {
        if (showSubtitle) {
            LyricDisplayPair(
                primary = lyricText,
                translation = if (config.showTranslation) transText?.takeIf { it.isNotBlank() } else null,
            )
        } else {
            LyricDisplayPair(primary = "·  ·  ·", translation = null)
        }
    }

    val origSp = (15.0f * config.fontScale).sp
    val transSp = (12.0f * config.fontScale).sp
    val slideOffsetPx = with(LocalDensity.current) { 4.dp.roundToPx() }

    Box(
        modifier = modifier
            .wrapContentWidth()
            .widthIn(max = maxWidth)
            .graphicsLayer { alpha = hudAlpha }
            // drawWithCache BEFORE padding so the radial dark mist fills the full padded bounds and
            // fades to exact 0.00f BEFORE reaching the Window surface edges (zero hard rectangular edge!)
            .drawWithCache {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val rx = (size.width * 0.5f).coerceAtLeast(1f)
                val ry = (size.height * 0.5f).coerceAtLeast(1f)
                val haloBrush = buildSoftRadialMistBrush(
                    centerX = cx,
                    centerY = cy,
                    rx = rx,
                    ry = ry,
                    centerAlpha = 0.50f,
                )
                onDrawBehind {
                    drawOval(
                        brush = haloBrush,
                        topLeft = Offset.Zero,
                        size = size,
                    )
                }
            }
            .padding(horizontal = 24.dp, vertical = 18.dp)
            .testTag("noct_cinema_hud"),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = displayPair,
            transitionSpec = {
                (slideInVertically(
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    initialOffsetY = { slideOffsetPx },
                ) + fadeIn(tween(220))) togetherWith
                    (slideOutVertically(
                        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                        targetOffsetY = { -slideOffsetPx },
                    ) + fadeOut(tween(150)))
            },
            label = "cinema_lyric_fade",
        ) { pair ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val sweptOrig = remember(pair.primary, karaokeProgress, showSubtitle) {
                    if (showSubtitle) {
                        buildKaraokeSweepText(
                            text = pair.primary,
                            progress = karaokeProgress,
                            sungColor = Color.White,
                            upcomingColor = Color(0xFFD0D0DC),
                        )
                    } else {
                        AnnotatedString(pair.primary)
                    }
                }
                // Dual soft drop shadow (wide ambient dark veil + tight crisp legibility shadow, ZERO stroke!)
                CinemaDualShadowText(
                    text = sweptOrig,
                    fontSize = origSp,
                    lineHeight = (15.0f * config.fontScale * 1.26f).sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = Int.MAX_VALUE,
                )
                if (pair.translation != null) {
                    CinemaDualShadowText(
                        text = AnnotatedString(pair.translation),
                        fontSize = transSp,
                        lineHeight = (12.0f * config.fontScale * 1.22f).sp,
                        fontWeight = FontWeight.Normal,
                        baseColor = Color(0xFFE0E0EA),
                        maxLines = Int.MAX_VALUE,
                    )
                }
            }
        }
    }
}

@Composable
private fun CinemaDualShadowText(
    text: AnnotatedString,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight,
    maxLines: Int = Int.MAX_VALUE,
    baseColor: Color = Color.White,
) {
    Box(contentAlignment = Alignment.Center) {
        // Layer 1: Wide soft ambient drop shadow (zero stroke, balanced lineBreak synced 1:1 with foreground)
        Text(
            text = text.text,
            style = TextStyle(
                color = Color.Transparent,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = fontWeight,
                textAlign = TextAlign.Center,
                lineBreak = LineBreak.Heading,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.58f),
                    offset = Offset(0f, 3f),
                    blurRadius = 18f,
                ),
            ),
            softWrap = true,
            maxLines = maxLines,
            overflow = TextOverflow.Clip,
        )
        // Layer 2: Crisp primary typography with tight secondary soft drop shadow
        Text(
            text = text,
            style = TextStyle(
                color = baseColor,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = fontWeight,
                textAlign = TextAlign.Center,
                lineBreak = LineBreak.Heading,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.80f),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 6f,
                ),
            ),
            softWrap = true,
            maxLines = maxLines,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun NoctControlHudBar(
    mode: FloatingLyricsMode,
    isPlaying: Boolean,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onLock: () -> Unit,
    onToggleMode: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hudShape = RoundedCornerShape(6.dp)
    Row(
        modifier = modifier
            .drawWithCache {
                val rPx = 6.dp.toPx().coerceAtMost(size.height * 0.5f)
                val catchlight = buildTopEllipticalCatchlight(size.width, size.height, 0.22f, 0.04f)
                val strokePx = 0.75.dp.toPx()
                onDrawBehind {
                    drawRoundRect(
                        color = NoctObsidianGlassBase.copy(alpha = 0.92f),
                        cornerRadius = CornerRadius(rPx, rPx),
                    )
                    drawRoundRect(
                        color = Color.Black.copy(alpha = 0.44f),
                        topLeft = Offset(strokePx * 0.5f, strokePx * 0.5f),
                        size = Size(
                            (size.width - strokePx).coerceAtLeast(1f),
                            (size.height - strokePx).coerceAtLeast(1f),
                        ),
                        cornerRadius = CornerRadius(rPx, rPx),
                        style = Stroke(width = strokePx),
                    )
                    val inset = strokePx * 1.5f
                    drawRoundRect(
                        brush = catchlight,
                        topLeft = Offset(inset, inset),
                        size = Size(
                            (size.width - inset * 2f).coerceAtLeast(1f),
                            (size.height - inset * 2f).coerceAtLeast(1f),
                        ),
                        cornerRadius = CornerRadius((rPx - inset).coerceAtLeast(0f), (rPx - inset).coerceAtLeast(0f)),
                        style = Stroke(width = strokePx),
                    )
                }
            }
            .clip(hudShape)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag("noct_control_hud_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        HudIconAction(
            icon = PrismIcons.Previous,
            contentDescription = trBi("이전 곡", "Previous track"),
            tag = "hud_prev",
            onClick = onPrev,
        )
        HudIconAction(
            icon = if (isPlaying) PrismIcons.Pause else PrismIcons.Play,
            contentDescription = if (isPlaying) trBi("일시정지", "Pause") else trBi("재생", "Play"),
            tag = "hud_play_pause",
            onClick = onPlayPause,
        )
        HudIconAction(
            icon = PrismIcons.Next,
            contentDescription = trBi("다음 곡", "Next track"),
            tag = "hud_next",
            onClick = onNext,
        )

        // Subtle vertical hairline divider separating playback vs HUD controls
        Box(
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .width(0.75.dp)
                .height(16.dp)
                .background(Color.White.copy(alpha = 0.14f)),
        )

        HudIconAction(
            icon = PrismIcons.Lock,
            contentDescription = trBi("터치 통과 잠금", "Lock touch-through"),
            tag = "hud_lock",
            onClick = onLock,
        )
        HudIconAction(
            icon = if (mode == FloatingLyricsMode.OPTICAL_PILL) PrismIcons.Lyrics else PrismIcons.Carousel,
            contentDescription = if (mode == FloatingLyricsMode.OPTICAL_PILL) {
                trBi("시네마 HUD로 전환", "Switch to Cinema HUD")
            } else {
                trBi("옵티컬 필로 전환", "Switch to Optical Pill")
            },
            tag = "hud_mode_toggle",
            onClick = onToggleMode,
        )
        HudIconAction(
            icon = PrismIcons.Close,
            contentDescription = trBi("플로팅 가사 닫기", "Close floating lyrics"),
            tag = "hud_close",
            onClick = onClose,
        )
    }
}

@Composable
private fun HudIconAction(
    icon: ImageVector,
    contentDescription: String,
    tag: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, radius = 24.dp, color = Color.White),
                role = Role.Button,
                onClick = onClick,
            )
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color(0xFFF4F4F8),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun MiniRoundedAlbumArt(
    artwork: ImageBitmap?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val artShape = RoundedCornerShape(4.dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(artShape)
            .background(Color(0xFF1D1D24))
            .drawBehind {
                val r = 4.dp.toPx()
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.14f),
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(width = 0.6.dp.toPx()),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (artwork != null) {
            Image(
                bitmap = artwork,
                contentDescription = trBi("앨범 커버", "Album artwork"),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(artShape),
            )
        } else {
            Icon(
                imageVector = PrismIcons.Song,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.68f),
                modifier = Modifier.size(size * 0.54f),
            )
        }
    }
}

private data class LyricDisplayPair(
    val primary: String,
    val translation: String?,
)

/**
 * Pure monochrome karaoke luminance sweep (`#FFFFFF` sung -> `#8A8A98` upcoming) with a soft
 * 4-character feather zone so both single-line and wrapped two-line lyrics sweep fluidly.
 */
internal fun buildKaraokeSweepText(
    text: String,
    progress: Float,
    sungColor: Color,
    upcomingColor: Color,
): AnnotatedString {
    if (text.isEmpty()) return AnnotatedString("")
    val p = progress.coerceIn(0f, 1f)
    if (p >= 0.995f) return buildAnnotatedString { withStyle(SpanStyle(color = sungColor)) { append(text) } }
    if (p <= 0.005f) return buildAnnotatedString { withStyle(SpanStyle(color = upcomingColor)) { append(text) } }

    val len = text.length
    val leadIndex = p * len
    val featherChars = 3.5f
    val solidEnd = (leadIndex - featherChars * 0.5f).toInt().coerceIn(0, len)
    val featherEnd = (leadIndex + featherChars * 0.5f).toInt().coerceIn(solidEnd, len)

    return buildAnnotatedString {
        if (solidEnd > 0) {
            withStyle(SpanStyle(color = sungColor)) {
                append(text, 0, solidEnd)
            }
        }
        for (i in solidEnd until featherEnd) {
            val t = ((leadIndex + featherChars * 0.5f - (i + 0.5f)) / featherChars).coerceIn(0f, 1f)
            val blended = lerp(upcomingColor, sungColor, t)
            withStyle(SpanStyle(color = blended)) {
                append(text[i])
            }
        }
        if (featherEnd < len) {
            withStyle(SpanStyle(color = upcomingColor)) {
                append(text, featherEnd, len)
            }
        }
    }
}

/**
 * Builds NOCT's top-center elliptical pure-white catchlight brush (`peakAlpha` at top-center ->
 * `edgeAlpha` toward the curved ends and bottom).
 */
internal fun buildTopEllipticalCatchlight(
    width: Float,
    height: Float,
    peakAlpha: Float = 0.24f,
    edgeAlpha: Float = 0.04f,
): Brush {
    if (width <= 1f || height <= 1f) return SolidColor(Color.Transparent)
    val rx = (width * 0.48f).coerceAtLeast(1f)
    val ry = (height * 0.58f).coerceAtLeast(1f)
    val colors = intArrayOf(
        Color.White.copy(alpha = peakAlpha).toArgb(),
        Color.White.copy(alpha = (peakAlpha + edgeAlpha) * 0.42f).toArgb(),
        Color.White.copy(alpha = edgeAlpha).toArgb(),
        Color.White.copy(alpha = 0.015f).toArgb(),
    )
    val stops = floatArrayOf(0.0f, 0.42f, 0.78f, 1.0f)
    val shader = RadialGradient(0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP)
    val matrix = Matrix().apply {
        setScale(rx, ry)
        postTranslate(width * 0.5f, 0f)
    }
    shader.setLocalMatrix(matrix)
    return ShaderBrush(shader)
}

/**
 * Builds an ultra-wide elliptical feathered radial dark mist for Cinema HUD (`#000000 @ 0.50f`
 * center fading cleanly to `0.00f` with zero hard contour).
 */
internal fun buildSoftRadialMistBrush(
    centerX: Float,
    centerY: Float,
    rx: Float,
    ry: Float,
    centerAlpha: Float = 0.50f,
): Brush {
    if (rx <= 1f || ry <= 1f) return SolidColor(Color.Transparent)
    val colors = intArrayOf(
        Color.Black.copy(alpha = centerAlpha).toArgb(),
        Color.Black.copy(alpha = centerAlpha * 0.74f).toArgb(),
        Color.Black.copy(alpha = centerAlpha * 0.34f).toArgb(),
        Color.Black.copy(alpha = 0.0f).toArgb(),
    )
    val stops = floatArrayOf(0.0f, 0.38f, 0.72f, 1.0f)
    val shader = RadialGradient(0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP)
    val matrix = Matrix().apply {
        setScale(rx, ry)
        postTranslate(centerX, centerY)
    }
    shader.setLocalMatrix(matrix)
    return ShaderBrush(shader)
}
