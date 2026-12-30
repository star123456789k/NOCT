package com.prism.music.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import com.prism.music.R
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes
import com.prism.music.playback.videoModeId
import com.prism.music.tr
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.NoctLoadingRing
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import kotlinx.coroutines.delay

/** The "Theme" player background: a deep wash of the accent color, lighter at the top. */
@Composable
internal fun ThemeBackdrop() {
    val scheme = MaterialTheme.colorScheme
    fun Color.deep(f: Float) = Color(red * f, green * f, blue * f, 1f)
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(scheme.primary.deep(0.55f), scheme.tertiary.deep(0.28f), Color.Black.copy(alpha = 0.92f).compositeOver(scheme.primary.deep(0.1f))))
        ),
    )
}

/**
 * The background picked for Home in Appearance → Backgrounds. The player is always dark (white text and
 * controls), so the background is drawn in its dark version whatever the app's theme, under a veil whose
 * strength [show] sets, heavier toward the controls at the bottom.
 */
@Composable
internal fun AppearanceBackdrop(show: Float) {
    val s = com.prism.music.ui.theme.LocalAppSettings.current
    // The player's own pick (1.7.4), else Home's.
    val (style, photo) = com.prism.music.ui.theme.Backdrop.parse(
        s.backdrops[com.prism.music.ui.theme.PLAYER_BACKDROP] ?: s.backdrops[com.prism.music.ui.theme.BackdropScreen.HOME.name],
    )
    val primary = MaterialTheme.colorScheme.primary
    val darkScheme = remember(primary) {
        com.prism.music.ui.theme.schemeFromSeed(primary, dark = true, pureBlack = false).copy(primary = primary)
    }
    val veil = 1f - show
    MaterialTheme(colorScheme = darkScheme) {
        androidx.compose.runtime.CompositionLocalProvider(com.prism.music.ui.theme.LocalIsDark provides true) {
            Box(Modifier.fillMaxSize().background(darkScheme.background)) {
                com.prism.music.ui.theme.BackdropLayer(
                    style, photo, dim = 0.7f * veil, motion = s.backdropMotion && !s.reduceMotion, modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.10f * veil), 0.55f to Color.Black.copy(alpha = 0.18f * veil + 0.04f),
                            1f to Color.Black.copy(alpha = 0.45f * veil + 0.18f)),
                    ),
                )
            }
        }
    }
}

@Composable
internal fun VideoChip(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "videoChipScale",
    )
    val fill = if (pressed) ObsidianColors.SurfaceLevel3.copy(alpha = 0.92f) else ObsidianColors.SurfaceLevel2.copy(alpha = 0.85f)
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(36.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(CircleShape)
            .background(fill)
            .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
            .clickable(interactionSource = interaction, indication = null, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = Color.White, modifier = Modifier.size(19.dp))
    }
}

/** MV 화면 채우기(확대) 아이콘: 바깥쪽으로 뻗는 대각선 화살표 */
internal val VideoFillArrowsIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "VideoFillArrows",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = androidx.compose.ui.graphics.SolidColor(Color.White)
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                "M14 4 H20 V10 M20 4 L13.5 10.5 M10 20 H4 V14 M4 20 L10.5 13.5"
            ).toNodes(),
            stroke = stroke,
            strokeLineWidth = 2f,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
    }.build()
}

/** MV 화면 맞춤(축소) 아이콘: 안쪽으로 모이는 대각선 화살표 */
internal val VideoFitArrowsIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "VideoFitArrows",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = androidx.compose.ui.graphics.SolidColor(Color.White)
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                "M4 10 H10 V4 M10 10 L3.5 3.5 M20 14 H14 V20 M14 14 L20.5 20.5"
            ).toNodes(),
            stroke = stroke,
            strokeLineWidth = 2f,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
    }.build()
}

/** MV 배경 전체 채우기(Full-bleed) 아이콘: 스마트폰 세로 프레임 전체 확장 */
internal val VideoBackdropIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "VideoBackdrop",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = androidx.compose.ui.graphics.SolidColor(Color.White)
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                "M7 3 H17 A2 2 0 0 1 19 5 V19 A2 2 0 0 1 17 21 H7 A2 2 0 0 1 5 19 V5 A2 2 0 0 1 7 3 Z M12 7 V17 M9.5 9.5 L12 7 L14.5 9.5 M9.5 14.5 L12 17 L14.5 14.5"
            ).toNodes(),
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
    }.build()
}

/** MV 카드 박스 모드로 복귀 아이콘: 스마트폰 상단 비디오 카드 실루엣 */
internal val VideoBoxFrameIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "VideoBoxFrame",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = androidx.compose.ui.graphics.SolidColor(Color.White)
        val fill = androidx.compose.ui.graphics.SolidColor(Color.White)
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                "M7 3 H17 A2 2 0 0 1 19 5 V19 A2 2 0 0 1 17 21 H7 A2 2 0 0 1 5 19 V5 A2 2 0 0 1 7 3 Z M8 17 H16"
            ).toNodes(),
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                "M8.2 6.5 H15.8 A1 1 0 0 1 16.8 7.5 V12.5 A1 1 0 0 1 15.8 13.5 H8.2 A1 1 0 0 1 7.2 12.5 V7.5 A1 1 0 0 1 8.2 6.5 Z"
            ).toNodes(),
            fill = fill,
        )
    }.build()
}

/**
 * The main player's video, rendered via Compose's [AndroidEmbeddedExternalSurface] (TextureView-backed)
 * so rounded-corner clipping and transitions never suffer SurfaceView black-ghosting or corner tearing.
 * Dynamically honors ExoPlayer's live [PlayerConnection.videoAspectRatio] for exact fit or center-crop fill.
 */
@OptIn(UnstableApi::class)
@Composable
fun MusicVideoSurface(modifier: Modifier, fill: Boolean, bottomFade: Float = 0f, alpha: () -> Float = { 1f }) {
    val pc = LocalContainer.current.player
    val player = pc.player
    val rawAspect by pc.videoAspectRatio.collectAsState()
    val safeAspect = if (rawAspect.isFinite() && rawAspect > 0f) rawAspect else 16f / 9f
    var activeSurface by remember { mutableStateOf<android.view.Surface?>(null) }
    val latestPlayer by androidx.compose.runtime.rememberUpdatedState(player)

    DisposableEffect(player, activeSurface) {
        val p = player
        val s = activeSurface
        if (p != null && s != null && s.isValid) {
            p.setVideoSurface(s)
        }
        onDispose {
            if (p != null && s != null) {
                p.clearVideoSurface(s)
            }
        }
    }

    val fadeModifier = if (bottomFade > 0.001f) {
        Modifier
            .graphicsLayer {
                this.alpha = alpha()
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithCache {
                val fadeStart = (size.height * (1f - bottomFade.coerceIn(0f, 1f))).coerceIn(0f, size.height)
                val brush = Brush.verticalGradient(
                    0f to Color.Black,
                    1f to Color.Transparent,
                    startY = fadeStart,
                    endY = size.height,
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(
                        brush = brush,
                        topLeft = Offset(0f, fadeStart),
                        size = Size(size.width, (size.height - fadeStart).coerceAtLeast(0f)),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
    } else {
        Modifier.graphicsLayer { this.alpha = alpha() }
    }

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .then(fadeModifier),
        contentAlignment = Alignment.Center,
    ) {
        val containerW = maxWidth
        val containerH = maxHeight
        if (containerW > 0.dp && containerH > 0.dp) {
            val viewAspect = containerW / containerH
            val (surfaceW, surfaceH) = if (fill) {
                if (safeAspect > viewAspect) {
                    (containerH * safeAspect) to containerH
                } else {
                    containerW to (containerW / safeAspect)
                }
            } else {
                if (safeAspect > viewAspect) {
                    containerW to (containerW / safeAspect)
                } else {
                    (containerH * safeAspect) to containerH
                }
            }
            AndroidEmbeddedExternalSurface(
                modifier = Modifier.requiredSize(surfaceW, surfaceH),
                isOpaque = false,
            ) {
                onSurface { surface, _, _ ->
                    activeSurface = surface
                    latestPlayer?.setVideoSurface(surface)
                    surface.onDestroyed {
                        if (activeSurface === surface) activeSurface = null
                        latestPlayer?.clearVideoSurface(surface)
                    }
                }
            }
        }
    }
}

/** True while Prism is a picture-in-picture window (provided by MainActivity). */
val LocalPip = androidx.compose.runtime.compositionLocalOf { false }

/**
 * Edge-to-edge landscape video with tap-to-show cinema HUD controls & full options sheet.
 * In picture-in-picture ([pip]) it's the video alone: Android draws the window's own controls over it.
 */
@Composable
internal fun FullscreenVideo(
    song: Song,
    lyricsState: LyricsState,
    forceLandscape: Boolean,
    pip: Boolean = false,
    isYouTubeOnly: Boolean = false,
    onExit: () -> Unit,
) {
    val c = LocalContainer.current
    val pc = c.player
    val settings = com.prism.music.ui.theme.LocalAppSettings.current
    val view = LocalView.current
    val context = LocalContext.current
    val activity = view.context as? com.prism.music.MainActivity
    val haptics = com.prism.music.ui.theme.obsidian.rememberNoctHaptics()
    val isPlaying by pc.isPlaying.collectAsState()
    val liveVideoQuality by com.prism.music.playback.YouTubeVideoRegistry.activeVideoMaxHeight.collectAsState()
    val playbackSpeed by pc.musicSpeed.collectAsState()
    val watchLaterIds by c.watchLater.ids.collectAsState()
    val inWatchLater = song.id in watchLaterIds
    val btSyncOffsetMs = com.prism.music.custom.AudioSyncPresetStore.rememberActiveOffsetMs()
    val btVideoSyncEnabled = com.prism.music.custom.AudioSyncPresetStore.rememberVideoSyncEnabled()
    val btVideoExtraMs = com.prism.music.custom.AudioSyncPresetStore.rememberVideoExtraOffsetMs()
    val effectiveBtVideoSyncMs = com.prism.music.custom.AudioSyncPresetStore.effectiveVideoSyncOffsetMs(
        btSyncOffsetMs,
        btVideoSyncEnabled,
        btVideoExtraMs,
    )
    val ytCaptionVer by com.prism.music.data.lyrics.YouTubeCaptions.activeVersion.collectAsState()
    val activeCaptionInfo = remember(song.id, ytCaptionVer) {
        com.prism.music.data.lyrics.YouTubeCaptions.activeInfo(song.id)
    }

    var controls by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableIntStateOf(0) }
    var fillScreen by remember { mutableStateOf(false) }
    var seekFlash by remember { mutableStateOf<SeekFlash?>(null) }

    // Fullscreen modal option sheets (pausing auto-hide while any sheet is open)
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showCaptionSheet by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showSyncSheet by remember { mutableStateOf(false) }
    var showCommentsSheet by remember { mutableStateOf(false) }
    var showDescriptionSheet by remember { mutableStateOf(false) }
    var showDownloadSheet by remember { mutableStateOf(false) }
    val anySheetOpen = showOptionsSheet || showQualitySheet || showCaptionSheet || showSpeedSheet ||
        showSyncSheet || showCommentsSheet || showDescriptionSheet || showDownloadSheet

    val showVideoLyrics = com.prism.music.custom.CustomSettings.rememberFullscreenVideoLyricsEnabled()
    val showVideoTranslation = com.prism.music.custom.CustomSettings.rememberFullscreenVideoTranslationEnabled()
    val videoTranslationOnly = com.prism.music.custom.CustomSettings.rememberFullscreenVideoTranslationOnly()
    val position = rememberPositionState(fast = false)
    val prefs = c.settings
    val currentVideoId = pc.player?.currentMediaItem?.videoModeId ?: song.id
    val commentsSupported = !song.isLocal && !song.isLive && !song.isRss && !song.isEpisode

    fun seekBy(deltaMs: Long) {
        val dur = pc.shownDuration
        val target = (pc.position + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
        pc.seekTo(target)
        controlsTick++
        val ahead = deltaMs > 0L
        val now = System.currentTimeMillis()
        val prev = seekFlash
        val steps = if (prev != null && prev.ahead == ahead && now - prev.at < 900L) prev.steps + 1 else 1
        seekFlash = SeekFlash(ahead = ahead, steps = steps, at = now, step = 10)
    }

    LaunchedEffect(seekFlash?.at) {
        if (seekFlash != null) {
            delay(750)
            seekFlash = null
        }
    }

    DisposableEffect(forceLandscape) {
        val window = activity?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousOrientation = activity?.requestedOrientation
        if (forceLandscape) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            // Back to the bars as the settings have them (#115: the status bar may stay hidden).
            com.prism.music.ui.components.SystemBars.apply(ctl, com.prism.music.ui.components.SystemBars.hidden(prefs.current))
            if (forceLandscape) activity?.requestedOrientation = previousOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LaunchedEffect(controls, isPlaying, controlsTick, anySheetOpen) {
        if (controls && isPlaying && !anySheetOpen) {
            delay(3500)
            controls = false
        }
    }
    // #422: a swipe down leaves full screen, as its exit button does (not in picture-in-picture, which has no gestures).
    val leaveAfter = with(androidx.compose.ui.platform.LocalDensity.current) { SidewaysVideo.SWIPE_DOWN_DP.dp.toPx() }
    val exit by androidx.compose.runtime.rememberUpdatedState(onExit)
    val lyricsBottomPad by animateDpAsState(
        if (controls && !pip) NOCT_FULLSCREEN_MV_LYRICS_BOTTOM_CONTROLS_SHOWN_DP
        else NOCT_FULLSCREEN_MV_LYRICS_BOTTOM_CONTROLS_HIDDEN_DP,
        tween(240),
        label = "fsLyricsBottom",
    )
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        controls = !controls
                        if (controls) controlsTick++
                    },
                    onDoubleTap = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        when {
                            offset.x < w * 0.32f -> seekBy(-10_000L)
                            offset.x > w * 0.68f -> seekBy(10_000L)
                            else -> {
                                controlsTick++
                                pc.togglePlay()
                            }
                        }
                    },
                )
            }
            .then(if (pip) Modifier else Modifier.pointerInput(leaveAfter, anySheetOpen) {
                var pulled = 0f
                detectVerticalDragGestures(
                    onDragStart = { pulled = 0f },
                    onDragEnd = { if (!anySheetOpen && SidewaysVideo.swipeLeaves(pulled, leaveAfter)) exit() },
                ) { change, dy ->
                    if (!anySheetOpen) {
                        pulled += dy
                        change.consume()
                    }
                }
            }),
    ) {
        // 0.dp sharp full-bleed cinema video surface (zero corner clipping)
        MusicVideoSurface(Modifier.fillMaxSize(), fill = fillScreen)

        seekFlash?.let { flash ->
            SeekLabel(
                f = flash,
                modifier = Modifier
                    .align(if (flash.ahead) Alignment.CenterEnd else Alignment.CenterStart)
                    .displayCutoutPadding()
                    .padding(horizontal = 42.dp),
            )
        }

        AnimatedVisibility(controls && !pip, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f))) {
                // ---- Top cinema HUD bar: title + live status badges + CC + Options + Exit
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .displayCutoutPadding()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            song.title,
                            color = Color.White,
                            style = com.prism.music.custom.CustomScriptLocale.applyScriptLocale(MaterialTheme.typography.titleMedium, song.title),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val fsTranslatedTitle = com.prism.music.custom.CustomTitleTranslator.rememberTranslatedTitle(song)
                        val fsTitleTransScale = com.prism.music.custom.CustomSettings.rememberTitleTranslationScale()
                        val fsSubtitle = com.prism.music.ui.theme.obsidian.buildSongSubtitleAnnotatedString(
                            artist = song.artistText,
                            translatedTitle = fsTranslatedTitle,
                            baseColor = Color.White,
                        )
                        if (fsSubtitle.isNotEmpty()) {
                            val hasFsTrans = !fsTranslatedTitle.isNullOrBlank()
                            val transSize = (13f * fsTitleTransScale).sp
                            Text(
                                text = fsSubtitle,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = if (hasFsTrans) transSize else MaterialTheme.typography.bodySmall.fontSize,
                                    lineHeight = if (hasFsTrans) transSize * 1.25f else MaterialTheme.typography.bodySmall.lineHeight,
                                ),
                                textAlign = TextAlign.Start,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!song.isLive && !song.isLocal) {
                            FullscreenHudPill(
                                label = liveVideoQuality?.let { "${it}p" } ?: "${settings.videoMaxHeight}p",
                                active = liveVideoQuality != null,
                                mono = true,
                            ) {
                                controlsTick++
                                showQualitySheet = true
                            }
                        }
                        if (!song.isEpisode && !song.isLocal) {
                            val captionLabel = when {
                                !showVideoLyrics -> com.prism.music.trBi("자막 끄기", "CC Off")
                                activeCaptionInfo?.isAutoTranslated == true -> com.prism.music.trBi("자동 번역", "Auto Trans")
                                videoTranslationOnly -> com.prism.music.trBi("번역만", "Trans")
                                showVideoTranslation -> com.prism.music.trBi("자막", "CC")
                                else -> com.prism.music.trBi("원문 자막", "CC Orig")
                            }
                            FullscreenHudPill(
                                label = captionLabel,
                                icon = if (lyricsState.loading && lyricsState.lines.none { it.timeMs >= 0 }) null else PrismIcons.Lyrics,
                                loading = lyricsState.loading && lyricsState.lines.none { it.timeMs >= 0 },
                                active = showVideoLyrics && lyricsState.lyrics != null,
                            ) {
                                controlsTick++
                                showCaptionSheet = true
                            }
                        }
                        if (effectiveBtVideoSyncMs > 0) {
                            FullscreenHudPill(
                                label = "BT +${effectiveBtVideoSyncMs}ms",
                                active = true,
                                mono = true,
                            ) {
                                controlsTick++
                                showSyncSheet = true
                            }
                        }
                        // Fit / Fill toggle right in top HUD
                        FullscreenHudIconButton(
                            icon = if (fillScreen) VideoFitArrowsIcon else VideoFillArrowsIcon,
                            description = if (fillScreen) tr(R.string.fit_video) else tr(R.string.fill),
                            active = fillScreen,
                        ) {
                            controlsTick++
                            fillScreen = !fillScreen
                        }
                        // Fullscreen Options (⋯) button
                        FullscreenHudIconButton(
                            icon = PrismIcons.More,
                            description = com.prism.music.trBi("영상 옵션", "Video options"),
                        ) {
                            controlsTick++
                            showOptionsSheet = true
                        }
                        // Exit Fullscreen button
                        FullscreenHudIconButton(
                            icon = PrismIcons.FullscreenExit,
                            description = tr(R.string.exit_full_screen),
                            onClick = onExit,
                        )
                    }
                }

                // ---- Center cinema transport controls (-10s · Play/Pause · +10s)
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    if (!song.isLive) {
                        Box(
                            Modifier
                                .minimumInteractiveComponentSize()
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(ObsidianColors.SurfaceLevel2.copy(alpha = 0.80f))
                                .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
                                .clickable { seekBy(-10_000L) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "-10",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = com.prism.music.ui.theme.obsidian.ObsidianFonts.TechnicalMono,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = Color.White,
                            )
                        }
                    }
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(ObsidianColors.SurfaceLevel2.copy(alpha = 0.88f))
                            .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
                            .clickable(remember { MutableInteractionSource() }, indication = null) {
                                controlsTick++
                                pc.togglePlay()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (isPlaying) PrismIcons.Pause else PrismIcons.Play,
                            tr(R.string.play_pause),
                            tint = Color.White,
                            modifier = Modifier.size(42.dp),
                        )
                    }
                    if (!song.isLive) {
                        Box(
                            Modifier
                                .minimumInteractiveComponentSize()
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(ObsidianColors.SurfaceLevel2.copy(alpha = 0.80f))
                                .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
                                .clickable { seekBy(10_000L) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "+10",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = com.prism.music.ui.theme.obsidian.ObsidianFonts.TechnicalMono,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = Color.White,
                            )
                        }
                    }
                }

                // ---- Bottom cinema bar: Scrubber + compact quick-action row
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .displayCutoutPadding()
                        .padding(horizontal = 28.dp, vertical = 10.dp),
                ) {
                    PlayheadScrubber(position, pc.shownDuration)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isYouTubeOnly) {
                            Text(
                                text = "YOUTUBE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = com.prism.music.ui.theme.obsidian.ObsidianFonts.TechnicalMono,
                                    fontSize = 9.5.sp,
                                    letterSpacing = 1.sp,
                                ),
                                color = Color.White.copy(alpha = 0.55f),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        FullscreenHudPill(
                            label = if (kotlin.math.abs(playbackSpeed - 1f) < 0.01f) "1.0x" else String.format(java.util.Locale.ROOT, "%.2gx", playbackSpeed),
                            icon = PrismIcons.Speed,
                            active = kotlin.math.abs(playbackSpeed - 1f) >= 0.01f,
                            mono = true,
                        ) {
                            controlsTick++
                            showSpeedSheet = true
                        }
                        if (commentsSupported) {
                            FullscreenHudPill(
                                label = com.prism.music.trBi("댓글", "Comments"),
                                icon = com.prism.music.custom.CustomCommentIcons.Comment,
                            ) {
                                controlsTick++
                                showCommentsSheet = true
                            }
                        }
                        if (!song.isLocal && !song.isRss) {
                            FullscreenHudPill(
                                label = com.prism.music.trBi("나중에 보기", "Watch Later"),
                                icon = if (inWatchLater) PrismIcons.BookmarkFilled else PrismIcons.Bookmark,
                                active = inWatchLater,
                            ) {
                                controlsTick++
                                val added = c.watchLater.toggle(song, youtubeOnly = isYouTubeOnly)
                                if (added) haptics.playlistAddedConfirm() else haptics.lyricMicroTap()
                                android.widget.Toast.makeText(
                                    context,
                                    if (added) com.prism.music.trBi("나중에 보기에 추가됨", "Added to Watch Later")
                                    else com.prism.music.trBi("나중에 보기에서 삭제됨", "Removed from Watch Later"),
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        if (!song.isLocal && !song.isLive && !song.isRss) {
                            FullscreenHudPill(
                                label = com.prism.music.trBi("저장", "Download"),
                                icon = PrismIcons.Download,
                            ) {
                                controlsTick++
                                showDownloadSheet = true
                            }
                        }
                    }
                }
            }
        }

        if (!pip) {
            // 22%-height theatrical black cinema scrim behind lowered landscape MV subtitles (#000000 @ 0.00f -> 0.45f)
            if (showVideoLyrics && !song.isEpisode && lyricsState.lines.any { it.timeMs >= 0 }) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(0.22f)
                        .drawWithCache {
                            val cinemaScrim = Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.48f to Color.Black.copy(alpha = NOCT_FULLSCREEN_MV_CINEMA_SCRIM_ALPHA * 0.44f),
                                1.00f to Color.Black.copy(alpha = NOCT_FULLSCREEN_MV_CINEMA_SCRIM_ALPHA),
                            )
                            onDrawBehind { drawRect(cinemaScrim) }
                        },
                )
            }
            FullscreenVideoLyricsOverlay(
                state = lyricsState,
                isPlaying = isPlaying,
                showLyrics = showVideoLyrics,
                showTranslation = showVideoTranslation || videoTranslationOnly,
                translationOnly = videoTranslationOnly,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .displayCutoutPadding()
                    .padding(horizontal = 32.dp)
                    .padding(bottom = lyricsBottomPad),
            )
        }

        // ---- Fullscreen modal option sheets
        if (showOptionsSheet) {
            FullscreenVideoOptionsSheet(
                song = song,
                videoId = currentVideoId,
                isYouTubeOnly = isYouTubeOnly,
                liveQuality = liveVideoQuality,
                defaultMaxHeight = settings.videoMaxHeight,
                playbackSpeed = playbackSpeed,
                fillScreen = fillScreen,
                btVideoSyncMs = effectiveBtVideoSyncMs,
                activeCaptionLabel = activeCaptionInfo?.label,
                inWatchLater = inWatchLater,
                commentsSupported = commentsSupported,
                canPip = activity != null,
                onQuality = { showOptionsSheet = false; showQualitySheet = true },
                onCaptions = { showOptionsSheet = false; showCaptionSheet = true },
                onSpeed = { showOptionsSheet = false; showSpeedSheet = true },
                onToggleFill = { fillScreen = !fillScreen },
                onAudioSync = { showOptionsSheet = false; showSyncSheet = true },
                onToggleWatchLater = {
                    val added = c.watchLater.toggle(song, youtubeOnly = isYouTubeOnly)
                    if (added) haptics.playlistAddedConfirm() else haptics.lyricMicroTap()
                    android.widget.Toast.makeText(
                        context,
                        if (added) com.prism.music.trBi("나중에 보기에 추가됨", "Added to Watch Later")
                        else com.prism.music.trBi("나중에 보기에서 삭제됨", "Removed from Watch Later"),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
                onDownload = { showOptionsSheet = false; showDownloadSheet = true },
                onComments = { showOptionsSheet = false; showCommentsSheet = true },
                onDescription = { showOptionsSheet = false; showDescriptionSheet = true },
                onPip = {
                    showOptionsSheet = false
                    if (activity != null && !activity.enterPip()) {
                        android.widget.Toast.makeText(
                            context,
                            tr(R.string.picture_in_picture_is_off_for),
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                onOpenYouTube = {
                    showOptionsSheet = false
                    com.prism.music.ui.screens.openExternalYouTubeUrl(context, "https://www.youtube.com/watch?v=$currentVideoId")
                },
                onDismiss = { showOptionsSheet = false },
            )
        }
        if (showQualitySheet) {
            val availableHeights = remember(currentVideoId) { c.streams.availableVideoHeights(currentVideoId) }
            com.prism.music.ui.components.VideoStreamQualitySheet(
                videoId = currentVideoId,
                currentOverride = liveVideoQuality,
                defaultMaxHeight = settings.videoMaxHeight,
                availableHeights = availableHeights,
                onPick = { h -> pc.setVideoQualityOverride(h) },
                onDismiss = { showQualitySheet = false },
            )
        }
        if (showCaptionSheet) {
            com.prism.music.ui.components.VideoCaptionSheet(
                videoId = currentVideoId,
                lyricsState = lyricsState,
                onDismiss = { showCaptionSheet = false },
            )
        }
        if (showSpeedSheet) {
            SpeedPitchSheet(song) { showSpeedSheet = false }
        }
        if (showSyncSheet) {
            com.prism.music.custom.AudioSyncCalibrationSheet { showSyncSheet = false }
        }
        if (showCommentsSheet && commentsSupported) {
            com.prism.music.custom.YouTubeCommentsSheet(currentVideoId, song.title) { showCommentsSheet = false }
        }
        if (showDescriptionSheet) {
            com.prism.music.ui.screens.YouTubeVideoDescriptionSheet(
                videoId = currentVideoId,
                title = song.title,
                onDismiss = { showDescriptionSheet = false },
            )
        }
        if (showDownloadSheet) {
            com.prism.music.ui.components.VideoQualityDownloadSheet(
                songs = listOf(song),
                youtubeOnly = isYouTubeOnly,
                onDismiss = { showDownloadSheet = false },
            )
        }
    }
}

@Composable
private fun FullscreenHudIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .background(
                if (active) ObsidianColors.SurfaceLevel3.copy(alpha = 0.92f)
                else ObsidianColors.SurfaceLevel2.copy(alpha = 0.85f),
            )
            .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun FullscreenHudPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    loading: Boolean = false,
    active: Boolean = false,
    mono: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(
                if (active) ObsidianColors.SurfaceLevel3.copy(alpha = 0.92f)
                else ObsidianColors.SurfaceLevel2.copy(alpha = 0.84f),
            )
            .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (loading) {
            NoctLoadingRing(modifier = Modifier.size(13.dp), color = Color.White)
        } else if (icon != null) {
            Icon(icon, null, tint = if (active) Color.White else ObsidianColors.TextPrimary, modifier = Modifier.size(15.dp))
        }
        Text(
            text = label,
            color = if (active) Color.White else ObsidianColors.TextPrimary,
            style = if (mono) {
                MaterialTheme.typography.labelMedium.copy(
                    fontFamily = com.prism.music.ui.theme.obsidian.ObsidianFonts.TechnicalMono,
                    fontFeatureSettings = "tnum",
                    fontSize = 11.sp,
                )
            } else {
                MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp)
            },
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * Comprehensive Obsidian v2.0 options sheet launched from the fullscreen video player (`⋯`).
 */
@Composable
private fun FullscreenVideoOptionsSheet(
    song: Song,
    videoId: String,
    isYouTubeOnly: Boolean,
    liveQuality: Int?,
    defaultMaxHeight: Int,
    playbackSpeed: Float,
    fillScreen: Boolean,
    btVideoSyncMs: Int,
    activeCaptionLabel: String?,
    inWatchLater: Boolean,
    commentsSupported: Boolean,
    canPip: Boolean,
    onQuality: () -> Unit,
    onCaptions: () -> Unit,
    onSpeed: () -> Unit,
    onToggleFill: () -> Unit,
    onAudioSync: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onDownload: () -> Unit,
    onComments: () -> Unit,
    onDescription: () -> Unit,
    onPip: () -> Unit,
    onOpenYouTube: () -> Unit,
    onDismiss: () -> Unit,
) {
    com.prism.music.ui.components.ActionSheet(null, onDismiss) { close ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "FULLSCREEN OPTIONS",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = com.prism.music.ui.theme.obsidian.ObsidianFonts.TechnicalMono,
                    letterSpacing = 1.4.sp,
                ),
                color = Color.White.copy(alpha = 0.30f),
            )
            Text(
                text = com.prism.music.trBi("전체화면 영상 옵션", "Fullscreen Video Options"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = ObsidianColors.TextPrimary,
            )

            if (!song.isLive && !song.isLocal) {
                FullscreenOptionRow(
                    icon = PrismIcons.Video,
                    title = com.prism.music.trBi("재생 화질", "Video quality"),
                    value = liveQuality?.let { "${it}p" } ?: com.prism.music.trBi("자동 · %dp", "Auto · %dp", defaultMaxHeight),
                    onClick = { close(onQuality) },
                )
            }
            if (!song.isEpisode && !song.isLocal) {
                FullscreenOptionRow(
                    icon = PrismIcons.Lyrics,
                    title = com.prism.music.trBi("자막 · 자동 번역", "Captions & auto-translate"),
                    value = activeCaptionLabel ?: com.prism.music.trBi("제공 · 자동자막", "CC · Auto"),
                    onClick = { close(onCaptions) },
                )
            }
            FullscreenOptionRow(
                icon = PrismIcons.Speed,
                title = com.prism.music.trBi("재생 속도", "Playback speed"),
                value = if (kotlin.math.abs(playbackSpeed - 1f) < 0.01f) "1.0x" else String.format(java.util.Locale.ROOT, "%.2gx", playbackSpeed),
                onClick = { close(onSpeed) },
            )
            FullscreenOptionRow(
                icon = if (fillScreen) VideoFitArrowsIcon else VideoFillArrowsIcon,
                title = com.prism.music.trBi("화면 비율", "Aspect ratio"),
                value = if (fillScreen) com.prism.music.trBi("화면 채우기", "Fill") else com.prism.music.trBi("원본 비율", "Fit"),
                onClick = {
                    onToggleFill()
                    close {}
                },
            )
            FullscreenOptionRow(
                icon = PrismIcons.Headphones,
                title = com.prism.music.trBi("블루투스 동영상 싱크", "Bluetooth video sync"),
                value = if (btVideoSyncMs > 0) "+${btVideoSyncMs} ms" else "0 ms",
                onClick = { close(onAudioSync) },
            )
            if (!song.isLocal && !song.isRss) {
                FullscreenOptionRow(
                    icon = if (inWatchLater) PrismIcons.BookmarkFilled else PrismIcons.Bookmark,
                    title = if (inWatchLater) com.prism.music.trBi("나중에 보기에서 삭제", "Remove from Watch Later")
                    else com.prism.music.trBi("나중에 보기에 추가", "Save to Watch Later"),
                    value = if (inWatchLater) com.prism.music.trBi("저장됨", "Saved") else null,
                    onClick = {
                        onToggleWatchLater()
                        close {}
                    },
                )
            }
            if (!song.isLocal && !song.isLive && !song.isRss) {
                FullscreenOptionRow(
                    icon = PrismIcons.Download,
                    title = com.prism.music.trBi("오프라인 동영상 저장", "Download video (choose quality)"),
                    value = com.prism.music.trBi("화질 선택", "Pick quality"),
                    onClick = { close(onDownload) },
                )
            }
            if (commentsSupported) {
                FullscreenOptionRow(
                    icon = com.prism.music.custom.CustomCommentIcons.Comment,
                    title = com.prism.music.trBi("YouTube 댓글", "YouTube comments"),
                    onClick = { close(onComments) },
                )
            }
            if (!song.isLocal && !song.isRss) {
                FullscreenOptionRow(
                    icon = PrismIcons.Info,
                    title = com.prism.music.trBi("영상 설명 · 챕터", "Description & chapters"),
                    onClick = { close(onDescription) },
                )
            }
            if (canPip) {
                FullscreenOptionRow(
                    icon = PrismIcons.PictureInPicture,
                    title = tr(R.string.picture_in_picture),
                    onClick = { close(onPip) },
                )
            }
            if (!song.isLocal && !song.isRss && videoId.isNotBlank()) {
                FullscreenOptionRow(
                    icon = PrismIcons.OpenInNew,
                    title = com.prism.music.trBi("YouTube 앱에서 열기", "Open in YouTube"),
                    onClick = { close(onOpenYouTube) },
                )
            }
        }
    }
}

@Composable
private fun FullscreenOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ObsidianColors.SurfaceLevel2)
            .obsidianSpecularStroke(shape, ObsidianStrokeTier.Level2)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, tint = ObsidianColors.TextPrimary, modifier = Modifier.size(19.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = ObsidianColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = ObsidianColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            PrismIcons.ChevronRight,
            null,
            tint = Color.White.copy(alpha = 0.28f),
            modifier = Modifier.size(16.dp),
        )
    }
}

internal val NOCT_FULLSCREEN_MV_LYRICS_BOTTOM_CONTROLS_HIDDEN_DP = 8.dp
internal val NOCT_FULLSCREEN_MV_LYRICS_BOTTOM_CONTROLS_SHOWN_DP = 84.dp
internal const val NOCT_FULLSCREEN_MV_CINEMA_SCRIM_ALPHA: Float = 0.45f

/** A seek shown over the cover: [steps] in a row of [step] seconds each, back or [ahead]. */
internal data class SeekFlash(val ahead: Boolean, val steps: Int, val at: Long, val step: Int = 10)

/** "−10 s" / "+10 s" over the cover's side while double-taps seek. */
@Composable
internal fun SeekLabel(f: SeekFlash, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!f.ahead) Icon(PrismIcons.Previous, null, tint = Color.White, modifier = Modifier.size(16.dp))
        Text(
            (if (f.ahead) "+" else "−") + "${f.steps * f.step} s",
            color = Color.White, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 6.dp),
        )
        if (f.ahead) Icon(PrismIcons.Next, null, tint = Color.White, modifier = Modifier.size(16.dp))
    }
}

/**
 * "Covers blend too" (1.7.8, A6, after Apple Music): while a crossfade plays into [songId], the ending song's cover lies
 * over it and fades away over the blend, so the cover changes with the sound instead of at the blend's start. With
 * Reduce motion it simply switches halfway. Nothing is drawn otherwise.
 */
@Composable
internal fun BlendingCover(songId: String, modifier: Modifier) {
    // 1.8.8: on skip-blends too ([blendingFrom]); its alpha read in the layer, not on every step of the blend.
    val (from, over) = blendingFrom(songId) ?: return
    BlendOver(over, modifier) {
        coil3.compose.AsyncImage(hiRes(from.thumbnail, 1200), null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}
