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
 * Edge-to-edge landscape video with tap-to-show controls. In picture-in-picture ([pip]) it's the
 * video alone: Android draws the window's own controls (from the media session) over it.
 */
@Composable
internal fun FullscreenVideo(
    song: Song,
    lyricsState: LyricsState,
    forceLandscape: Boolean,
    pip: Boolean = false,
    onExit: () -> Unit,
) {
    val pc = LocalContainer.current.player
    val view = LocalView.current
    val context = LocalContext.current
    val activity = view.context as? Activity
    val isPlaying by pc.isPlaying.collectAsState()
    var controls by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableIntStateOf(0) }
    val showVideoLyrics = com.prism.music.custom.CustomSettings.rememberFullscreenVideoLyricsEnabled()
    val showVideoTranslation = com.prism.music.custom.CustomSettings.rememberFullscreenVideoTranslationEnabled()
    val videoTranslationOnly = com.prism.music.custom.CustomSettings.rememberFullscreenVideoTranslationOnly()
    val position = rememberPositionState(fast = false)
    val prefs = LocalContainer.current.settings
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
    LaunchedEffect(controls, isPlaying, controlsTick) {
        if (controls && isPlaying) { delay(3500); controls = false }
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
            .pointerInput(Unit) { detectTapGestures(onTap = { controls = !controls }, onDoubleTap = { pc.togglePlay() }) }
            .then(if (pip) Modifier else Modifier.pointerInput(leaveAfter) {
                var pulled = 0f
                detectVerticalDragGestures(
                    onDragStart = { pulled = 0f },
                    onDragEnd = { if (SidewaysVideo.swipeLeaves(pulled, leaveAfter)) exit() },
                ) { change, dy -> pulled += dy; change.consume() }
            }),
    ) {
        MusicVideoSurface(Modifier.fillMaxSize(), fill = false)
        AnimatedVisibility(controls && !pip, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .displayCutoutPadding()
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            song.title,
                            color = Color.White,
                            style = com.prism.music.custom.CustomScriptLocale.applyScriptLocale(MaterialTheme.typography.titleLarge, song.title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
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
                            val transSize = (13.5f * fsTitleTransScale).sp
                            Text(
                                text = fsSubtitle,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = if (hasFsTrans) transSize else MaterialTheme.typography.bodyMedium.fontSize,
                                    lineHeight = if (hasFsTrans) transSize * 1.25f else MaterialTheme.typography.bodyMedium.lineHeight,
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val hasSyncedLyrics = lyricsState.lines.any { it.timeMs >= 0 }
                        if (!song.isEpisode && (hasSyncedLyrics || lyricsState.loading)) {
                            // 3단 자막 토글: 원문+번역 -> 번역만 -> 끄기
                            val captionModeLabel = when {
                                !showVideoLyrics -> com.prism.music.trBi("자막 끄기", "Captions off")
                                videoTranslationOnly -> com.prism.music.trBi("번역만", "Translation")
                                showVideoTranslation -> com.prism.music.trBi("원문+번역", "Dual")
                                else -> com.prism.music.trBi("원문만", "Original")
                            }
                            Row(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(CircleShape)
                                    .background(
                                        if (showVideoLyrics) ObsidianColors.SurfaceLevel3.copy(alpha = 0.88f)
                                        else ObsidianColors.SurfaceLevel2.copy(alpha = 0.85f),
                                    )
                                    .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
                                    .clickable {
                                        controlsTick++
                                        when {
                                            !showVideoLyrics -> {
                                                com.prism.music.custom.CustomSettings.setFullscreenVideoLyricsEnabled(context, true)
                                                com.prism.music.custom.CustomSettings.setFullscreenVideoTranslationEnabled(context, true)
                                                com.prism.music.custom.CustomSettings.setFullscreenVideoTranslationOnly(context, false)
                                            }
                                            !videoTranslationOnly -> {
                                                com.prism.music.custom.CustomSettings.setFullscreenVideoLyricsEnabled(context, true)
                                                com.prism.music.custom.CustomSettings.setFullscreenVideoTranslationEnabled(context, true)
                                                com.prism.music.custom.CustomSettings.setFullscreenVideoTranslationOnly(context, true)
                                            }
                                            else -> {
                                                com.prism.music.custom.CustomSettings.setFullscreenVideoLyricsEnabled(context, false)
                                                com.prism.music.custom.CustomSettings.setFullscreenVideoTranslationOnly(context, false)
                                            }
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (lyricsState.loading && !hasSyncedLyrics) {
                                    NoctLoadingRing(
                                        modifier = Modifier.size(14.dp),
                                        color = Color.White,
                                    )
                                } else {
                                    Icon(PrismIcons.Lyrics, com.prism.music.trBi("자막 모드", "Caption mode"), tint = Color.White, modifier = Modifier.size(17.dp))
                                }
                                Text(captionModeLabel, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Box(
                            Modifier
                                .minimumInteractiveComponentSize()
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(ObsidianColors.SurfaceLevel2.copy(alpha = 0.85f))
                                .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
                                .clickable(onClick = onExit),
                            contentAlignment = Alignment.Center,
                        ) { Icon(PrismIcons.FullscreenExit, tr(R.string.exit_full_screen), tint = Color.White) }
                    }
                }
                Box(
                    Modifier.align(Alignment.Center).size(72.dp).clip(CircleShape)
                        .background(ObsidianColors.SurfaceLevel2.copy(alpha = 0.85f))
                        .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
                        .clickable(remember { MutableInteractionSource() }, indication = null) { controlsTick++; pc.togglePlay() },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (isPlaying) PrismIcons.Pause else PrismIcons.Play, tr(R.string.play_pause), tint = Color.White, modifier = Modifier.size(44.dp)) }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().displayCutoutPadding().padding(horizontal = 32.dp, vertical = 16.dp)) {
                    PlayheadScrubber(position, pc.shownDuration)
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
