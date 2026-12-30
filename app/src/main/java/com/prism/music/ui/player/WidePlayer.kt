package com.prism.music.ui.player

import com.prism.music.R
import com.prism.music.tr
import com.prism.music.custom.CustomLiquidGlass.coverHolographicTilt
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianArtworkTopRim
import com.prism.music.ui.theme.obsidian.obsidianDropShadow
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.prism.music.data.prefs.PlayerPart
import com.prism.music.data.prefs.shows
import com.prism.music.data.prefs.showsMenuButton
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.prism.music.data.canvas.CanvasArtwork
import com.prism.music.data.model.Song
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.Routes
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalWindowLayout
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the second pane of a wide player shows. */
enum class PlayerPane(val label: String) { LYRICS(tr(R.string.lyrics)), QUEUE(tr(R.string.up_next)), STATS(tr(R.string.stats)) }

/**
 * The player on a wide window (a tablet, an unfolded foldable, a phone on its side): the cover and controls on one
 * side and lyrics, the queue or stream stats on the other, both always in view, so nothing collapses into a header.
 * A foldable half-open like a laptop (tabletop) gets the cover above the fold and the controls below it.
 */
@Composable
internal fun WidePlayerContent(
    song: Song,
    isPlaying: Boolean,
    buffering: Boolean,
    /** Read only in the scrubber (and Previous's 3 s rule), so the player isn't recomposed as the song plays. */
    position: androidx.compose.runtime.State<Long>,
    hasNext: Boolean,
    hasPrevious: Boolean,
    videoMode: Boolean,
    videoAvailable: Boolean,
    lyricsState: LyricsState,
    covered: Boolean,
    canvas: CanvasArtwork?,
    canvasSaved: Boolean,
    artRequest: ImageRequest,
    volume: PlayerVolume,
    pane: PlayerPane,
    onPane: (PlayerPane) -> Unit,
    dismissGesture: Modifier,
    onMore: () -> Unit,
    onLyricsSource: () -> Unit,
    onCollapse: () -> Unit,
    onComments: () -> Unit = {},
    commentsOpen: Boolean = false,
    commentsSupported: Boolean = true,
    onAnalyze: () -> Unit = {},
    onLyricsSize: () -> Unit = {},
    /** The bottom row's buttons that open something over the player. */
    onButton: (com.prism.music.data.prefs.PlayerButton) -> Unit = {},
    reactiveState: ReactiveVisualizerState? = null,
    reactiveStyle: com.prism.music.data.prefs.VisualizerStyle = com.prism.music.data.prefs.VisualizerStyle.OFF,
    reactiveAccent: Color = Color.White,
    reactiveAlbumTint: Color = reactiveAccent,
    backdropLuminance: Float = 0.5f,
    vocalEnergy: (() -> Float)? = null,
    driftPhase: () -> Float = { 0f },
    isYouTubeOnly: Boolean = false,
) {
    val c = LocalContainer.current
    val pc = c.player
    val settings by c.settings.flow.collectAsState()
    val window = LocalWindowLayout.current
    val density = LocalDensity.current
    val liveVideoQuality by com.prism.music.playback.YouTubeVideoRegistry.activeVideoMaxHeight.collectAsState()
    val visualizerMicroVuOn = com.prism.music.custom.CustomSettings.rememberVisualizerMicroVuEnabled()

    val pastStart by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { position.value > 3000 } }
    val scrubberLyricMarks = remember(lyricsState.lines, pc.shownDuration) {
        NoctMotionPhysics.computeLyricBoundaryFractions(
            lineTimesMs = lyricsState.lines.map { it.timeMs },
            durationMs = pc.shownDuration,
        )
    }
    val deck: @Composable (short: Boolean) -> Unit = { short ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // What's on the player (1.8.0) hides parts here too.
            if (settings.shows(PlayerPart.PROGRESS)) {
                PlayheadScrubber(
                    position = position,
                    durationMs = pc.shownDuration,
                    lyricMarks = scrubberLyricMarks,
                    resonanceProvider = reactiveState?.let { st ->
                        {
                            @Suppress("UNUSED_VARIABLE") val tick = st.frameTick.longValue
                            st.acousticResonance * st.smoothPresence()
                        }
                    },
                ) {
                    if (!BestPartChip()) {
                        QualityLabel(
                            modifier = Modifier.align(Alignment.Center),
                            selected = pane == PlayerPane.STATS,
                            videoMode = videoMode,
                            videoHeight = liveVideoQuality ?: settings.videoMaxHeight,
                            microVuProvider = if (reactiveState != null && visualizerMicroVuOn && !videoMode) {
                                {
                                    @Suppress("UNUSED_VARIABLE") val tick = reactiveState.frameTick.longValue
                                    reactiveState.microVuLevels
                                }
                            } else null,
                            microVuPresenceProvider = if (reactiveState != null && visualizerMicroVuOn && !videoMode) {
                                { reactiveState.smoothPresence() }
                            } else null,
                            onClick = {
                                onPane(if (pane == PlayerPane.STATS) PlayerPane.LYRICS else PlayerPane.STATS)
                            },
                        )
                    }
                }
                Spacer(Modifier.height(if (short) 2.dp else 8.dp))
            }
            TransportRow(
                isPlaying, buffering, previousEnabled = hasPrevious || pastStart, nextEnabled = hasNext, compact = short, episode = song.isEpisode,
                skips = settings.shows(PlayerPart.PREV_NEXT),
            )
            if (!short) {
                Spacer(Modifier.height(10.dp))
                if (settings.shows(com.prism.music.data.prefs.PlayerPart.VOLUME)) VolumeRow(volume)
            }
            Spacer(Modifier.height(if (short) 2.dp else 6.dp))
            if (settings.shows(PlayerPart.BUTTONS)) PlayerActionRow(
                lyricsOpen = pane == PlayerPane.LYRICS, queueOpen = pane == PlayerPane.QUEUE, videoMode, videoAvailable,
                onToggleLyrics = { onPane(PlayerPane.LYRICS) },
                onToggleQueue = { onPane(if (pane == PlayerPane.QUEUE) PlayerPane.LYRICS else PlayerPane.QUEUE) },
                onVideoMode = { pc.setVideoMode(it) },
                episode = song.isEpisode,
                onButton = onButton,
                commentsOpen = commentsOpen && commentsSupported,
                onToggleComments = if (commentsSupported) onComments else null,
            )
            if (!short && settings.showOutputDevice) {
                Spacer(Modifier.height(10.dp))
                androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    OutputCaption()
                    SleepBadge(Modifier.padding(start = 8.dp))
                }
            } else if (!short) SleepBadge()
        }
    }

    val hinge = window.hinge
    if (window.tabletop && hinge != null) {
        // Half-open like a laptop: the cover (or video) stands up above the fold, everything you touch lies below it.
        val foldTop = with(density) { hinge.top.toDp() }
        val foldBottom = with(density) { hinge.bottom.toDp() }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(foldTop).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxHeight().then(dismissGesture), contentAlignment = Alignment.Center) {
                    WideCover(song, videoMode, isPlaying, covered, canvas, canvasSaved, artRequest, reactiveState = reactiveState, reactiveStyle = reactiveStyle, reactiveAccent = reactiveAccent, reactiveAlbumTint = reactiveAlbumTint, backdropLuminance = backdropLuminance, driftPhase = driftPhase, isYouTubeOnly = isYouTubeOnly)
                }
            }
            Spacer(Modifier.height(foldBottom - foldTop))
            Column(Modifier.fillMaxWidth().weight(1f).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 32.dp, vertical = 8.dp)) {
                PlayerCredits(song, onMore, onCollapse, onComments, onAddToPlaylist = { onButton(com.prism.music.data.prefs.PlayerButton.ADD_TO_PLAYLIST) })
                Spacer(Modifier.height(4.dp))
                if (!(isYouTubeOnly && lyricsState.lines.isEmpty())) {
                    CurrentLyricStrip(lyricsState, isPlaying && !covered, vocalEnergy = vocalEnergy, showArrow = false) { }
                }
                deck(true)
            }
        }
        return
    }

    Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        // ---------------- The cover and the controls
        BoxWithConstraints(Modifier.weight(if (window.shortLandscape) 0.5f else 0.46f).fillMaxHeight().padding(horizontal = 24.dp)) {
            val short = maxHeight < 520.dp
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(if (short) 18.dp else 28.dp).then(dismissGesture)) {
                    if (com.prism.music.ui.theme.LocalAppSettings.current.player.handle) Box(
                        Modifier.align(Alignment.Center).size(38.dp, 5.dp).clip(RoundedCornerShape(3.dp))
                            .background(Color.White.copy(alpha = 0.6f)),
                    )
                }
                if (short) {
                    // A phone on its side: a small cover beside the title, so the controls still fit underneath.
                    Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        BoxWithConstraints(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true), contentAlignment = Alignment.Center) {
                            WideCover(song, videoMode, isPlaying, covered, canvas, canvasSaved, artRequest, maxSide = minOf(maxWidth, maxHeight), reactiveState = reactiveState, reactiveStyle = reactiveStyle, reactiveAccent = reactiveAccent, reactiveAlbumTint = reactiveAlbumTint, backdropLuminance = backdropLuminance, driftPhase = driftPhase, isYouTubeOnly = isYouTubeOnly)
                        }
                        Spacer(Modifier.width(16.dp))
                        Box(Modifier.weight(1f)) { PlayerCredits(song, onMore, onCollapse, onComments, onAddToPlaylist = { onButton(com.prism.music.data.prefs.PlayerButton.ADD_TO_PLAYLIST) }) }
                    }
                } else {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        WideCover(song, videoMode, isPlaying, covered, canvas, canvasSaved, artRequest, maxSide = minOf(maxWidth, maxHeight), reactiveState = reactiveState, reactiveStyle = reactiveStyle, reactiveAccent = reactiveAccent, reactiveAlbumTint = reactiveAlbumTint, backdropLuminance = backdropLuminance, driftPhase = driftPhase, isYouTubeOnly = isYouTubeOnly)
                    }
                    Spacer(Modifier.height(16.dp))
                    PlayerCredits(song, onMore, onCollapse, onComments, onAddToPlaylist = { onButton(com.prism.music.data.prefs.PlayerButton.ADD_TO_PLAYLIST) })
                }
                Spacer(Modifier.height(if (short) 4.dp else 10.dp))
                deck(short)
                Spacer(Modifier.height(if (short) 4.dp else 12.dp))
            }
        }

        // ---------------- Lyrics / Up next / Stats
        Column(Modifier.weight(if (window.shortLandscape) 0.5f else 0.54f).fillMaxHeight().padding(start = 8.dp, end = 24.dp, top = 8.dp)) {
            PaneTabs(pane, onPane, Modifier.padding(bottom = 6.dp))
            Crossfade(pane, Modifier.weight(1f).fillMaxWidth(), animationSpec = tween(220), label = "pane") { p ->
                when (p) {
                    PlayerPane.LYRICS -> Column(Modifier.fillMaxSize()) {
                        LyricsPanel(lyricsState, isPlaying && !covered, controlsOpen = true, onRevealControls = {}, onHideControls = {}, modifier = Modifier.weight(1f).fillMaxWidth(), lyricsGround = false, onChangeSource = onLyricsSource, vocalEnergy = vocalEnergy)
                        LyricsButtonsRow(song, lyricsState, onChangeSource = onLyricsSource, modifier = Modifier.padding(top = 4.dp), onAnalyze = onAnalyze)
                        Spacer(Modifier.height(10.dp))
                    }
                    PlayerPane.QUEUE -> InlineQueue(onRevealPlayer = {}, onHidePlayer = {}, modifier = Modifier.fillMaxSize())
                    PlayerPane.STATS -> NerdStatsPanel(Modifier.fillMaxSize())
                }
            }
        }
    }
}

/** The cover (or the canvas, or the music video) at up to [maxSide], with the cover's own gestures: double-tap a half to seek, swipe to skip. */
@Composable
private fun WideCover(
    song: Song,
    videoMode: Boolean,
    isPlaying: Boolean,
    covered: Boolean,
    canvas: CanvasArtwork?,
    canvasSaved: Boolean,
    artRequest: ImageRequest,
    maxSide: Dp = Dp.Unspecified,
    reactiveState: ReactiveVisualizerState? = null,
    reactiveStyle: com.prism.music.data.prefs.VisualizerStyle = com.prism.music.data.prefs.VisualizerStyle.OFF,
    reactiveAccent: Color = Color.White,
    reactiveAlbumTint: Color = reactiveAccent,
    backdropLuminance: Float = 0.5f,
    vocalEnergy: (() -> Float)? = null,
    driftPhase: () -> Float = { 0f },
    isYouTubeOnly: Boolean = false,
) {
    val c = LocalContainer.current
    val pc = c.player
    val settings by c.settings.flow.collectAsState()
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val swipe = remember { Animatable(0f) }
    var seekFlash by remember { mutableStateOf<SeekFlash?>(null) }
    LaunchedEffect(seekFlash?.at) { if (seekFlash != null) { delay(750); seekFlash = null } }
    var canvasCover by remember(canvas) { mutableFloatStateOf(0f) }
    val seekStep = settings.doubleTapSeekSeconds
    val shape = RoundedCornerShape(settings.player.artCorners.dp)
    val sized = if (maxSide != Dp.Unspecified) Modifier.size(maxSide) else Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true)
    val ownReduceMotion = c.settings.stored.collectAsState().value.reduceMotion
    val artScaleState = animateFloatAsState(
        targetValue = pausedCoverScale(isPlaying, settings.artShrinkOnPause, ownReduceMotion),
        animationSpec = NoctMotionPhysics.artScaleSpring(isPlaying),
        label = "wideArtScale",
    )
    val shadowIntensityState = animateFloatAsState(
        targetValue = if (ownReduceMotion) NoctMotionPhysics.SHADOW_PLAY_INTENSITY else NoctMotionPhysics.targetShadowIntensity(isPlaying),
        animationSpec = NoctMotionPhysics.artScaleSpring(isPlaying),
        label = "wideShadowIntensity",
    )
    val backlightIntensityState = animateFloatAsState(
        targetValue = if (ownReduceMotion) NoctMotionPhysics.BACKLIGHT_PLAY_INTENSITY else NoctMotionPhysics.targetBacklightIntensity(isPlaying),
        animationSpec = NoctMotionPhysics.backlightIntensitySpring(isPlaying),
        label = "wideBacklightIntensity",
    )
    val trackArtProgress = remember { Animatable(1f) }
    val lastWideSongId = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(song.id) {
        val prev = lastWideSongId.value
        lastWideSongId.value = song.id
        if (prev == null || prev == song.id || ownReduceMotion) {
            trackArtProgress.snapTo(1f)
            return@LaunchedEffect
        }
        trackArtProgress.snapTo(0f)
        trackArtProgress.animateTo(1f, tween(NoctMotionPhysics.TRACK_ART_DURATION_MS, easing = FastOutSlowInEasing))
    }
    val trackArtSlidePx = with(LocalDensity.current) { NoctMotionPhysics.TRACK_ART_SLIDE_DP.toPx() }
    val wideVis: () -> Float = { if (videoMode) 0f else 1f }
    Box(
        sized
            .reactiveCoverLayer(
                state = if (videoMode) null else reactiveState,
                style = reactiveStyle,
                baseScale = {
                    val t = trackArtProgress.value
                    val beat1Scale = NoctMotionPhysics.TRACK_ART_START_SCALE + (1f - NoctMotionPhysics.TRACK_ART_START_SCALE) * t
                    artScaleState.value * beat1Scale
                },
                baseTranslationX = { swipe.value + (1f - trackArtProgress.value) * trackArtSlidePx },
                baseAlpha = { 0.78f + 0.22f * trackArtProgress.value },
                visibility = wideVis,
            )
            .pointerInput(seekStep) {
                if (seekStep <= 0) return@pointerInput
                detectTapGestures(onDoubleTap = { at ->
                    val ahead = at.x > size.width / 2
                    haptics.gestureEnd()
                    pc.seekBy(if (ahead) seekStep * 1000L else -seekStep * 1000L)
                    seekFlash = SeekFlash(ahead, if (seekFlash?.ahead == ahead) seekFlash!!.steps + 1 else 1, System.nanoTime(), seekStep)
                })
            }
            .pointerInput(Unit) {
                var total = 0f
                val threshold = 72.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragCancel = { scope.launch { swipe.animateTo(0f) } },
                    onDragEnd = {
                        if (total <= -threshold) { haptics.gestureEnd(); pc.next() }
                        else if (total >= threshold) { haptics.gestureEnd(); pc.previous() }
                        scope.launch { swipe.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
                    },
                ) { _, d ->
                    if ((abs(total) < threshold) != (abs(total + d) < threshold)) haptics.threshold()
                    total += d
                    scope.launch { swipe.snapTo(total * 0.35f) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val extractedWideMood = com.prism.music.ui.theme.obsidian.rememberObsidianMoodPalette(
            com.prism.music.data.PlaylistCovers.artOf(song),
        )
        val wideVideoMood = if (isYouTubeOnly) {
            com.prism.music.ui.theme.obsidian.ObsidianMoodPalette.TitaniumMoonlight
        } else {
            extractedWideMood
        }
        if (videoMode) {
            val rawVideoRatio by pc.videoAspectRatio.collectAsState()
            val wideVideoRatio = com.prism.music.playback.clampPortraitVideoAspectRatio(rawVideoRatio)
            val videoBreathPhase = rememberObsidianVideoBreathPhase()
            Box(Modifier.fillMaxWidth().aspectRatio(wideVideoRatio)) {
                ObsidianVideoBreathingGlow(
                    palette = wideVideoMood,
                    breathPhase = { videoBreathPhase.value },
                    modifier = Modifier.matchParentSize(),
                )
                Box(
                    Modifier
                        .matchParentSize()
                        .clip(androidx.compose.ui.graphics.RectangleShape)
                        .background(Color.Black),
                ) {
                    MusicVideoSurface(Modifier.fillMaxSize(), fill = false)
                }
            }
        } else {
            ObsidianArtworkBacklightGlow(
                primaryColor = reactiveAlbumTint,
                secondaryColor = reactiveAccent,
                resonanceProvider = {
                    val st = reactiveState
                    if (st != null) {
                        @Suppress("UNUSED_VARIABLE") val tick = st.frameTick.longValue
                        (st.acousticResonance * st.smoothPresence()).coerceIn(0f, 1f)
                    } else 0f
                },
                breathProvider = driftPhase,
                visibilityProvider = {
                    val d = backlightIntensityState.value
                    wideVis() * (d * d * d).coerceIn(0f, 1f)
                },
                modifier = Modifier.matchParentSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .coverHolographicTilt(
                        enabled = !videoMode,
                        weightProvider = { if (covered) 0f else 1f },
                    )
                    .reactiveCoverChroma(reactiveState, reactiveStyle, wideVis)
                    .obsidianDropShadow(
                        shape = shape,
                        color = Color(0xFF000000).copy(alpha = com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_ALPHA),
                        blurRadius = com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_BLUR,
                        offsetY = com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_OFFSET_Y,
                        intensityProvider = { shadowIntensityState.value },
                    )
                    .obsidianArtworkTopRim(shape = shape, isHighLuminanceArtwork = wideVideoMood.isHighLuminanceArtwork)
                    .clip(shape)
                    .background(ObsidianColors.SurfaceLevel1),
                contentAlignment = Alignment.Center,
            ) {
                if (song.isLocal) com.prism.music.ui.components.LocalCoverFill(song)
                else Icon(PrismIcons.Song, null, tint = Color.White.copy(alpha = 0.35f), modifier = Modifier.size(40.dp))
                AsyncImage(artRequest, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 1f - canvasCover })
                canvas?.let { clip -> CanvasPlayer(clip, canvasSaved, isPlaying, Modifier.fillMaxSize(), onCoverChanged = { canvasCover = it }, hold = covered) }
            }
        }
        seekFlash?.let { f -> SeekLabel(f, Modifier.align(if (f.ahead) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 18.dp)) }
    }
}

/** Lyrics · Up next · Stats over the second pane, in the player's white-on-dark. */
@Composable
private fun PaneTabs(pane: PlayerPane, onPane: (PlayerPane) -> Unit, modifier: Modifier) {
    val haptics = rememberHaptics()
    val pillShape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(pillShape)
            .background(ObsidianColors.SurfaceLevel2, pillShape)
            .obsidianSpecularStroke(pillShape, ObsidianStrokeTier.Level2),
    ) {
        Row(Modifier.padding(3.dp)) {
            PlayerPane.entries.forEach { p ->
                val on = p == pane
                Box(
                    Modifier.clip(pillShape)
                        .background(if (on) Color.White else Color.Transparent)
                        .clickable(onClickLabel = p.label) { haptics.tick(); onPane(p) }
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                    Text(
                        p.label, color = if (on) Color.Black else Color.White.copy(alpha = 0.68f),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

/** Title and artist (each opens its page), pure geometric +/✓ playlist add, and the song's menu (strictly max 2 icons). */
@Composable
internal fun PlayerCredits(
    song: Song,
    onMore: () -> Unit,
    onCollapse: () -> Unit,
    onComments: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
) {
    val c = LocalContainer.current
    val nav = LocalNavigator.current
    val settings by c.settings.flow.collectAsState()
    val showAddPlaylist = (com.prism.music.data.prefs.PlayerButton.ADD_TO_PLAYLIST !in settings.player.buttons || !settings.shows(PlayerPart.BUTTONS)) &&
        !song.isEpisode && !song.isRss
    val inAnyPlaylist = if (showAddPlaylist) rememberSongInAnyPlaylist(song) else false
    // With the ⋯ button hidden (1.8.0), a long press on the title or the artist opens the menu.
    val menuHeld: (() -> Unit)? = if (settings.shows(PlayerPart.MENU)) null else onMore
    // Scroll long titles only while playing (C25: a paused player draws nothing).
    val playing by c.player.isPlaying.collectAsState()
    val scrolls = playerTitleScrolls(open = true, covered = false, setting = settings.player.titleScroll, playing = playing)
    val ownReduceMotion = c.settings.stored.collectAsState().value.reduceMotion
    val trackTextProgress = remember { Animatable(1f) }
    val lastCreditsSongId = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(song.id) {
        val prev = lastCreditsSongId.value
        lastCreditsSongId.value = song.id
        if (prev == null || prev == song.id || ownReduceMotion) {
            trackTextProgress.snapTo(1f)
            return@LaunchedEffect
        }
        trackTextProgress.snapTo(0f)
        delay(NoctMotionPhysics.TRACK_TEXT_STAGGER_MS.toLong())
        trackTextProgress.animateTo(1f, tween(NoctMotionPhysics.TRACK_TEXT_DURATION_MS, easing = FastOutSlowInEasing))
    }
    val trackTextRisePx = with(LocalDensity.current) { NoctMotionPhysics.TRACK_TEXT_RISE_DP.toPx() }
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val t = trackTextProgress.value
                translationY = (1f - t) * trackTextRisePx
                alpha = t
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // #328: the title, artists and album of the version picked to play in its place, if any.
            val shown = com.prism.music.data.SongVersions.shownOf(song)
            val cleanedWideTitle = remember(shown.title) {
                com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.format(
                    shown.title,
                    primaryColor = ObsidianColors.TextPrimary,
                    dimColor = ObsidianColors.TextMetaOnL0,
                )
            }
            if (settings.shows(PlayerPart.TITLE)) PlayerMarquee(
                cleanedWideTitle, MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp), ObsidianColors.TextPrimary, scrolls,
                Modifier.combinedClickable(enabled = shown.album?.id != null || menuHeld != null, onLongClick = menuHeld) {
                    shown.album?.id?.let { onCollapse(); nav.go(Routes.album(it)) }
                },
            )
            val translatedTitle = com.prism.music.custom.CustomTitleTranslator.rememberTranslatedTitle(shown)
            val titleTransScale = com.prism.music.custom.CustomSettings.rememberTitleTranslationScale()
            val linked = com.prism.music.ui.components.openableArtists(shown)
            var pickArtist by remember(shown.id) { mutableStateOf(false) }
            val showTranslatedLine = settings.shows(PlayerPart.TITLE) && !translatedTitle.isNullOrBlank()
            if (showTranslatedLine || settings.shows(PlayerPart.ARTIST)) {
                val transSize = (14f * titleTransScale).sp
                val showArtistText = settings.shows(PlayerPart.ARTIST) && shown.artistText.isNotBlank()
                val artistRowClickable = settings.shows(PlayerPart.ARTIST) && (linked.isNotEmpty() || menuHeld != null)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .then(
                            if (settings.shows(PlayerPart.ARTIST)) {
                                Modifier.combinedClickable(enabled = artistRowClickable, onLongClick = menuHeld) {
                                    if (linked.size > 1) pickArtist = true else linked.firstOrNull()?.let { onCollapse(); nav.go(Routes.artist(it)) }
                                }
                            } else Modifier,
                        )
                        .padding(top = 2.dp),
                ) {
                    val wideCombined = if (showArtistText && showTranslatedLine) {
                        val artistLine = artistLinkText(shown.artistText, linked, settings.view.artistLinks) { a -> onCollapse(); nav.go(Routes.artist(a)) }
                        androidx.compose.ui.text.buildAnnotatedString {
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = Color.White.copy(alpha = com.prism.music.ui.theme.obsidian.OBSIDIAN_ARTIST_ALPHA)))
                            append(artistLine)
                            pop()
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = Color.White.copy(alpha = com.prism.music.ui.theme.obsidian.OBSIDIAN_SEPARATOR_ALPHA)))
                            append(" · ")
                            pop()
                            pushStyle(
                                androidx.compose.ui.text.SpanStyle(
                                    color = Color.White.copy(alpha = com.prism.music.ui.theme.obsidian.OBSIDIAN_TRANSLATED_TITLE_ALPHA),
                                    fontWeight = FontWeight.Medium,
                                ),
                            )
                            append(translatedTitle!!)
                            pop()
                        }
                    } else if (showArtistText) {
                        artistLinkText(shown.artistText, linked, settings.view.artistLinks) { a -> onCollapse(); nav.go(Routes.artist(a)) }
                    } else {
                        com.prism.music.ui.theme.obsidian.buildSongSubtitleAnnotatedString(
                            translatedTitle = translatedTitle,
                            baseColor = Color.White,
                        )
                    }
                    PlayerMarquee(
                        wideCombined,
                        if (showTranslatedLine) {
                            MaterialTheme.typography.bodyMedium.copy(
                                fontSize = transSize,
                                lineHeight = transSize * 1.28f,
                                textAlign = TextAlign.Start,
                            )
                        } else {
                            MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.W500,
                                fontSize = 17.sp,
                                lineHeight = 22.sp,
                                textAlign = TextAlign.Start,
                            )
                        },
                        Color.White.copy(alpha = com.prism.music.ui.theme.obsidian.OBSIDIAN_ARTIST_ALPHA),
                        scrolls,
                        Modifier.fillMaxWidth(),
                        delayMs = if (showTranslatedLine) 4500 else 5500,
                    )
                    if (settings.shows(PlayerPart.ARTIST)) {
                        com.prism.music.ui.components.PrismDropdownMenu(pickArtist, { pickArtist = false }, onMedia = true) {
                            linked.forEach { a ->
                                DropdownMenuItem({ Text(a.name) }, { pickArtist = false; onCollapse(); nav.go(Routes.artist(a)) }, leadingIcon = { Icon(PrismIcons.Person, null) })
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        if (showAddPlaylist) {
            val noctHaptics = com.prism.music.ui.theme.obsidian.rememberNoctHaptics()
            val prevSavedState = remember { mutableStateOf<Pair<String, Boolean>?>(null) }
            LaunchedEffect(song.id, inAnyPlaylist) {
                val prev = prevSavedState.value
                if (prev != null && prev.first == song.id && !prev.second && inAnyPlaylist) {
                    noctHaptics.playlistAddedConfirm()
                }
                prevSavedState.value = song.id to inAnyPlaylist
            }
            NoctHeaderActionGlyph(
                icon = if (inAnyPlaylist) PrismIcons.Check else PrismIcons.Add,
                description = tr(R.string.add_to_playlist),
                active = inAnyPlaylist,
                modifier = Modifier.testTag("wide_player_playlist_add_button"),
            ) {
                onAddToPlaylist()
            }
        }
        if (settings.showsMenuButton(wide = true)) {
            NoctHeaderActionGlyph(
                icon = PrismIcons.More,
                description = tr(R.string.song_options),
                modifier = Modifier.testTag("wide_player_more_button"),
            ) {
                onMore()
            }
        }
    }
}
