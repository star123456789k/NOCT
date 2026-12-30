package com.prism.music.ui.player

import com.prism.music.R
import com.prism.music.tr
import com.prism.music.ui.theme.PrismIcons
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.data.prefs.MiniPlayerStyle
import com.prism.music.data.prefs.MiniProgress
import com.prism.music.data.prefs.PlayerGesture
import com.prism.music.ui.components.Artwork
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.hairline
import androidx.compose.ui.draw.drawBehind
import com.prism.music.ui.tour.TourAnchor
import com.prism.music.ui.tour.tourAnchor
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun MiniPlayer(
    modifier: Modifier = Modifier,
    /** No surface of its own: it sits in the tab bar's glass ("Joined to the tab bar", 1.7.6). */
    bare: Boolean = false,
    onOpen: () -> Unit,
) {
    val pc = LocalContainer.current.player
    val song by pc.currentSong.collectAsState()
    val playing by pc.isPlaying.collectAsState()
    val s = song ?: return
    val settings = LocalAppSettings.current
    val ui = LocalUi.current
    // Read only in the progress drawing below, so the playhead moving redraws that line, not the whole mini player.
    val position = rememberPositionState(fast = false)
    val drag = remember { Animatable(0f) }
    // Pulled down far enough, it stops the music and goes (#59).
    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val haptics = com.prism.music.ui.theme.rememberHaptics()
    val style = MiniPlayerStyle.CARD
    var menu by remember { mutableStateOf(false) }
    if (menu) com.prism.music.ui.components.SongActionsSheet(s) { menu = false }
    val container = LocalContainer.current
    var sleep by remember { mutableStateOf(false) }
    if (sleep) SleepTimerDialog { sleep = false }
    val currentSongState by rememberUpdatedState(s)
    val latestOnOpen by rememberUpdatedState(onOpen)
    // The mini player's swipes (Settings → Player → Gestures): what doesn't need the full player.
    fun runMiniGesture(g: PlayerGesture) {
        when (g) {
            PlayerGesture.NEXT -> pc.next()
            PlayerGesture.PREVIOUS -> pc.previous()
            PlayerGesture.SEEK_BACK -> pc.seekBy(-10_000L)
            PlayerGesture.SEEK_AHEAD -> pc.seekBy(10_000L)
            PlayerGesture.PLAY_PAUSE -> pc.togglePlay()
            PlayerGesture.LIKE -> container.library.toggleLike(currentSongState)
            PlayerGesture.SLEEP -> sleep = true
            PlayerGesture.MENU -> menu = true
            PlayerGesture.STOP -> pc.stop()
            // The ones about the full player open it.
            PlayerGesture.OPEN, PlayerGesture.QUEUE, PlayerGesture.LYRICS, PlayerGesture.VIDEO, PlayerGesture.SING -> latestOnOpen()
            PlayerGesture.SEEK_SIDES, PlayerGesture.NONE -> {}
        }
    }

    // Card: the full-width piece of glass over the tab bar, its progress line along the bottom.
    val bar = style == MiniPlayerStyle.CARD
    val height = when (style) { MiniPlayerStyle.CARD -> 64.dp; MiniPlayerStyle.SLIM -> 54.dp; MiniPlayerStyle.PILL -> 56.dp }
    val shape = when (style) {
        MiniPlayerStyle.CARD -> ui.shape(com.prism.music.ui.theme.AppCorners.Large)
        MiniPlayerStyle.SLIM -> ui.shape(com.prism.music.ui.theme.AppCorners.Large)
        MiniPlayerStyle.PILL -> com.prism.music.ui.theme.AppCorners.Pill
    }
    val artSize = when (style) { MiniPlayerStyle.CARD -> 44.dp; MiniPlayerStyle.SLIM -> 40.dp; MiniPlayerStyle.PILL -> 44.dp }
    val artShape = if (style == MiniPlayerStyle.PILL) com.prism.music.ui.theme.AppCorners.Pill else ui.shape(com.prism.music.ui.theme.AppCorners.Small)
    // The shown song's length with its shown place (the chosen song's during a skip-blend, Q0), not the one fading out's.
    fun fraction() = (position.value.toFloat() / pc.shownDuration.coerceAtLeast(1)).coerceIn(0f, 1f)
    val dark = com.prism.music.ui.theme.LocalIsDark.current
    // #231 (1.7.9.2): the progress in your accent, plain ink or the cover's color instead of the split light.
    val progressBrush = if (settings.miniProgress == MiniProgress.NONE) {
        null
    } else {
        miniProgressBrush(settings.view.miniProgressColor, com.prism.music.data.PlaylistCovers.artOf(s), dark)
    }
    // The same piece of glass as the tab bar under it, with the tab bar's own Background (see-through, solid…): Card used
    // to turn into a solid bar with the progress along its top whenever Frosted Glass was off (owner, 1.7.6).
    val tint = com.prism.music.navFill(settings.navBarFill)
    val surface: @Composable (Modifier, @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) -> Unit = { m, content ->
        if (bare) Box(m, content = content)
        else GlassSurface(m, shape = shape, tint = tint, scrimFloor = true, liveBlur = false, content = content)
    }

    val osAnimatorScale = com.prism.music.ui.theme.obsidian.rememberOsAnimatorDurationScale()
    val motionReduced = com.prism.music.ui.theme.obsidian.NoctMotion.isMotionReduced(
        reduceMotionSetting = settings.reduceMotion,
        screenTransitionsEnabled = settings.behavior.screenFades,
        animatorDurationScale = osAnimatorScale,
    )
    val flightEnabled = settings.view.coverFlight && !motionReduced
    val miniArtCornerDp = if (style == MiniPlayerStyle.PILL) artSize / 2 else 8.dp
    surface(
        modifier
            .fillMaxWidth()
            .height(height)
            .testTag("miniPlayer")
            .tourAnchor(TourAnchor.MINI_PLAYER)
            .let { m -> with(CoverFlight) { m.miniBar() } }
            .offset { IntOffset(drag.value.roundToInt(), pull.value.roundToInt()) }
            .graphicsLayer {
                val pullAlpha = 1f - (pull.value / (height.toPx() * 1.6f)).coerceIn(0f, 0.85f)
                val morphAlpha = if (CoverFlight.isMorphing) {
                    NoctMotionPhysics.miniBarAlpha(CoverFlight.expansionFraction())
                } else 1f
                alpha = (pullAlpha * morphAlpha).coerceIn(0f, 1f)
            }
            .pointerInput(flightEnabled) {
                val stopAt = height.toPx() * 0.9f
                // Up (#149, 1.7.7 + NOCT 4/5): dragging up tracks live continuous expansionFraction when opening player.
                val upAt = -height.toPx() * 0.22f
                val upMost = -height.toPx() * 0.34f
                val morphTravelPx = NoctMotionPhysics.MORPH_DRAG_DISTANCE_DP.toPx()
                var raw = 0f
                var morphingUp = false
                detectVerticalDragGestures(
                    onDragStart = {
                        raw = pull.value
                        morphingUp = false
                    },
                    onDragEnd = {
                        scope.launch {
                            val up = container.settings.current.gestures.miniSwipeUp
                            if (morphingUp) {
                                morphingUp = false
                                val committed = CoverFlight.expansionFraction() >= NoctMotionPhysics.MORPH_COMMIT_THRESHOLD || pull.value <= upAt
                                if (committed) {
                                    haptics.gestureEnd()
                                    latestOnOpen()
                                    pull.snapTo(0f)
                                } else {
                                    launch { CoverFlight.cancelMiniDrag() }
                                    pull.animateTo(0f, NoctMotionPhysics.morphCloseSpring())
                                }
                                return@launch
                            }
                            if (pull.value <= upAt && up != PlayerGesture.NONE) {
                                haptics.gestureEnd()
                                runMiniGesture(up)
                                pull.animateTo(0f)
                                return@launch
                            }
                            // Pulled down: stop (#59) or whatever's set in Settings → Player → Gestures (1.7.4).
                            val down = container.settings.current.gestures.miniSwipeDown
                            if (pull.value > stopAt && down != PlayerGesture.NONE) {
                                haptics.gestureEnd()
                                if (down == PlayerGesture.STOP) {
                                    pull.animateTo(height.toPx() * 1.6f)
                                    pc.stop()
                                    pull.snapTo(0f)
                                } else {
                                    runMiniGesture(down)
                                    pull.animateTo(0f)
                                }
                            } else pull.animateTo(0f)
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            if (morphingUp) {
                                morphingUp = false
                                launch { CoverFlight.cancelMiniDrag() }
                            }
                            pull.animateTo(0f, NoctMotionPhysics.morphCloseSpring())
                        }
                    },
                ) { change, d ->
                    change.consume()
                    raw += d
                    // #222: a way with no gesture set (Settings → Player → Gestures: Nothing) doesn't move the card at all.
                    val now = container.settings.current
                    val continuousOpen = flightEnabled && raw < 0f && now.gestures.miniSwipeUp == PlayerGesture.OPEN
                    if (continuousOpen) {
                        if (!morphingUp) CoverFlight.beginMiniDrag()
                        val dragFrac = (-raw / morphTravelPx).coerceIn(0f, 1f)
                        val prevFrac = CoverFlight.expansionFraction()
                        if ((prevFrac < NoctMotionPhysics.MORPH_COMMIT_THRESHOLD) != (dragFrac < NoctMotionPhysics.MORPH_COMMIT_THRESHOLD)) {
                            haptics.threshold()
                        }
                        morphingUp = true
                        scope.launch {
                            CoverFlight.updateMiniDrag(dragFrac)
                            pull.snapTo((raw * 0.22f).coerceAtLeast(upMost))
                        }
                    } else {
                        if (morphingUp && raw >= 0f) {
                            morphingUp = false
                            scope.launch { CoverFlight.cancelMiniDrag() }
                        }
                        val after = when {
                            raw >= 0f -> if (now.gestures.miniSwipeDown == PlayerGesture.NONE) 0f else raw
                            now.gestures.miniSwipeUp == PlayerGesture.NONE -> 0f
                            else -> (raw / 3f).coerceAtLeast(upMost)
                        }
                        if ((pull.value < stopAt) != (after < stopAt) || (pull.value > upAt) != (after > upAt)) haptics.threshold()
                        scope.launch { pull.snapTo(after) }
                    }
                }
            }
            .pointerInput(Unit) {
                var rawX = 0f
                val thresholdPx = 56.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { rawX = drag.value },
                    onDragEnd = {
                        scope.launch {
                            val now = container.settings.current
                            val g = when {
                                drag.value < -thresholdPx -> now.gestures.miniSwipeLeft
                                drag.value > thresholdPx -> now.gestures.miniSwipeRight
                                else -> PlayerGesture.NONE
                            }
                            if (g != PlayerGesture.NONE) { haptics.gestureEnd(); runMiniGesture(g) }
                            drag.animateTo(0f)
                        }
                    },
                ) { _, d ->
                    val before = drag.value
                    rawX += d
                    // #222: nor sideways, toward a swipe set to Nothing.
                    val now = container.settings.current
                    val after = if ((if (rawX < 0f) now.gestures.miniSwipeLeft else now.gestures.miniSwipeRight) == PlayerGesture.NONE) 0f else rawX
                    if ((kotlin.math.abs(before) < thresholdPx) != (kotlin.math.abs(after) < thresholdPx)) haptics.threshold()
                    scope.launch { drag.snapTo(after) }
                }
            },
    ) {
        // Fill: progress sweep across the mini player, honoring custom progress color when configured.
        if (settings.miniProgress == MiniProgress.FILL) Box(
            Modifier.matchParentSize().drawBehind {
                val f = fraction()
                if (f > 0f) {
                    val fillSize = androidx.compose.ui.geometry.Size(size.width * f, size.height)
                    if (progressBrush != null) {
                        drawRect(brush = progressBrush, size = fillSize, alpha = 0.16f)
                    } else {
                        drawRect(Color.White.copy(alpha = 0.12f), size = fillSize)
                    }
                }
            },
        )
        val miniInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val miniIndication = androidx.compose.foundation.LocalIndication.current
        Row(
            // Holding it brings up the song's actions (like, add to playlist, share…) without opening the player.
            Modifier.fillMaxSize().combinedClickable(
                interactionSource = miniInteraction,
                indication = miniIndication,
                onClick = onOpen,
                onLongClick = { haptics.click(); menu = true },
            )
                .padding(start = if (style == MiniPlayerStyle.PILL) 6.dp else if (bar) 12.dp else 10.dp, end = if (style == MiniPlayerStyle.PILL) 8.dp else if (bar) 8.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val glassOn = CustomLiquidGlass.isEnabled()
            val glassScale = CustomLiquidGlass.intensityScale()
            val dark = com.prism.music.ui.theme.LocalIsDark.current
            Artwork(
                com.prism.music.data.PlaylistCovers.artOf(s),
                with(CoverFlight) {
                    Modifier.size(artSize).miniCover(cornerDp = miniArtCornerDp)
                        .graphicsLayer { alpha = if (isMorphing) 0f else 1f }
                        .let { m ->
                            if (glassOn) with(CustomLiquidGlass) { m.extendedGlassRim(artShape, dark = dark, width = 0.75.dp) } else m
                        }
                },
                artShape,
                size = 226,
            )
            Spacer(Modifier.width(12.dp))
            AnimatedContent(
                targetState = s,
                contentKey = { "${it.id}|${it.title}|${it.artistText}" },
                transitionSpec = { noctMiniPlayerTrackTextTransition() },
                modifier = Modifier
                    .weight(1f)
                    .clipToBounds(),
                label = "mini",
            ) { playing ->
                // #328: as the version picked to play in its place, if any.
                val song = com.prism.music.data.SongVersions.shownOf(playing)
                val miniTranslated = com.prism.music.custom.CustomTitleTranslator.rememberListTranslatedTitle(song)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clipToBounds(),
                ) {
                    val miniTitleInk = if (dark) com.prism.music.ui.theme.obsidian.ObsidianColors.TextPrimary else scheme.onSurface
                    val miniCleanedTitle = remember(song.title, miniTitleInk) {
                        com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.format(
                            title = song.title,
                            primaryColor = miniTitleInk,
                            dimColor = com.prism.music.ui.theme.obsidian.ObsidianColors.TextMetaOnL2,
                        )
                    }
                    Text(
                        miniCleanedTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = miniTitleInk,
                        style = com.prism.music.custom.CustomScriptLocale.applyScriptLocale(
                            MaterialTheme.typography.titleSmall,
                            song.title,
                        ),
                    )
                    if (style != MiniPlayerStyle.SLIM || song.artistText.isNotBlank() || !miniTranslated.isNullOrBlank()) {
                        val subtitleText = com.prism.music.ui.theme.obsidian.buildSongSubtitleAnnotatedString(
                            artist = song.artistText,
                            translatedTitle = miniTranslated,
                            baseColor = if (dark) Color.White else scheme.onSurface,
                        )
                        if (subtitleText.isNotEmpty()) {
                            Text(
                                text = subtitleText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            if (settings.miniPrevButton) {
                IconButton(onClick = { haptics.click(); pc.previous() }) { Icon(PrismIcons.Previous, tr(R.string.widget_previous), Modifier.size(24.dp)) }
            }
            // Play / pause can be left off (Reddit, 1.8.1): a tap still opens the player.
            if (!settings.view.miniPlayButton) {
                if (!settings.miniSkipButtons) Spacer(Modifier.width(8.dp))
            } else if (style == MiniPlayerStyle.PILL) {
                val playInteraction = remember { MutableInteractionSource() }
                val playPressed by playInteraction.collectIsPressedAsState()
                val pillInteractionMod = if (glassOn) {
                    with(CustomLiquidGlass) { Modifier.liquidGlassPress(playInteraction, scaleDown = 0.92f) }
                } else Modifier
                val pillBorderMod = if (glassOn) {
                    Modifier
                        .background(CustomLiquidGlass.topMeniscusBrush(dark = !dark, active = true, pressed = playPressed, intensity = glassScale * 0.75f))
                        .let { m -> with(CustomLiquidGlass) { m.extendedGlassRim(CircleShape, dark = dark, active = true, width = 0.85.dp) } }
                } else Modifier
                Box(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .size(40.dp)
                        .then(pillInteractionMod)
                        .clip(CircleShape)
                        .background(scheme.onSurface)
                        .then(pillBorderMod)
                        .clickable(interactionSource = playInteraction, indication = androidx.compose.foundation.LocalIndication.current) { haptics.playPauseToggle(); pc.togglePlay() },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (playing) PrismIcons.Pause else PrismIcons.Play, tr(R.string.play_pause), Modifier.size(24.dp), tint = scheme.surface) }
            } else {
                IconButton(onClick = { haptics.playPauseToggle(); pc.togglePlay() }) {
                    Icon(if (playing) PrismIcons.Pause else PrismIcons.Play, tr(R.string.play_pause), Modifier.size(if (style == MiniPlayerStyle.SLIM) 26.dp else 28.dp))
                }
            }
            if (settings.miniSkipButtons) {
                IconButton(onClick = { haptics.click(); pc.next() }) { Icon(PrismIcons.Next, tr(R.string.widget_next), Modifier.size(24.dp)) }
            }
        }
        if (settings.miniProgress == MiniProgress.LINE) {
            val horizontalInset = if (style == MiniPlayerStyle.PILL) 32.dp else 24.dp
            val activeColor = if (dark) Color.White else scheme.onSurface
            val trackColor = activeColor.copy(alpha = 0.14f)
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(start = horizontalInset, end = horizontalInset, bottom = 2.dp)
                    .height(1.dp),
            ) {
                val y = size.height * 0.5f
                val stroke = 1.dp.toPx()
                drawLine(trackColor, Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
                val f = fraction()
                if (f > 0f) {
                    if (progressBrush != null) {
                        drawLine(progressBrush, Offset(0f, y), Offset(size.width * f, y), stroke, StrokeCap.Round)
                    } else {
                        drawLine(activeColor, Offset(0f, y), Offset(size.width * f, y), stroke, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

internal const val NOCT_MINI_TEXT_EXIT_MS: Int = 90
internal const val NOCT_MINI_TEXT_ENTER_MS: Int = 180
internal const val NOCT_MINI_TEXT_ENTER_DELAY_MS: Int = 40

/**
 * Exit-first sequential fade transition for [MiniPlayer] title/subtitle swaps:
 * clears the outgoing glyphs (`90ms`, [FastOutLinearInEasing]) before bringing in the next track
 * (`180ms`, `40ms` delay, [com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing]) with
 * clipped bounds to guarantee 0% overlapping character ghosting.
 */
internal fun noctMiniPlayerTrackTextTransition(): ContentTransform {
    val silk = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing
    val enter = fadeIn(
        tween(
            durationMillis = NOCT_MINI_TEXT_ENTER_MS,
            delayMillis = NOCT_MINI_TEXT_ENTER_DELAY_MS,
            easing = silk,
        ),
    )
    val exit = fadeOut(
        tween(
            durationMillis = NOCT_MINI_TEXT_EXIT_MS,
            easing = FastOutLinearInEasing,
        ),
    )
    return ContentTransform(
        targetContentEnter = enter,
        initialContentExit = exit,
        sizeTransform = SizeTransform(clip = true),
    )
}

/** The mini player's progress in [color] (#231); null keeps the split light. Unlike the player it can sit on light glass. */
@Composable
private fun miniProgressBrush(color: com.prism.music.data.prefs.ScrubberColor, cover: String?, dark: Boolean):androidx.compose.ui.graphics.Brush? {
    val scheme = MaterialTheme.colorScheme
    return when (color) {
        com.prism.music.data.prefs.ScrubberColor.SPECTRUM -> null
        com.prism.music.data.prefs.ScrubberColor.WHITE -> androidx.compose.ui.graphics.SolidColor(scheme.onSurface)
        com.prism.music.data.prefs.ScrubberColor.ACCENT -> androidx.compose.ui.graphics.SolidColor(scheme.primary)
        com.prism.music.data.prefs.ScrubberColor.COVER -> {
            val palette = com.prism.music.ui.components.rememberArtPalette(cover)
            androidx.compose.ui.graphics.SolidColor(palette?.vibrant?.let { miniCoverProgress(it, dark) } ?: scheme.primary)
        }
    }
}

/**
 * The cover's color for the mini player's progress (#623): on dark glass ([LocalIsDark][com.prism.music.ui.theme.LocalIsDark],
 * what the mini player's own split light goes by) a cover color too deep to see is lifted toward white, keeping its hue,
 * as the lyrics do ([readableOnDark]); on light glass it stays as it is.
 */
internal fun miniCoverProgress(c: androidx.compose.ui.graphics.Color, darkBackground: Boolean): androidx.compose.ui.graphics.Color =
    if (darkBackground) readableOnDark(c) else c