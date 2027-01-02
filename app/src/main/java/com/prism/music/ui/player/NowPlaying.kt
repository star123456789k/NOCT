package com.prism.music.ui.player

import com.prism.music.tr
import com.prism.music.custom.CustomLiquidGlass.extendedGlassRim
import com.prism.music.custom.CustomLiquidGlass.liquidGlassPress
import com.prism.music.ui.theme.obsidian.ObsidianBackdrop
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianArtworkTopRim
import com.prism.music.ui.theme.obsidian.obsidianDropShadow
import com.prism.music.ui.theme.obsidian.obsidianHeroTopPinRim
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import com.prism.music.ui.theme.obsidian.rememberAnimatedObsidianMoodPalette
import com.prism.music.ui.theme.obsidian.rememberObsidianMoodPalette
import com.prism.music.ui.theme.obsidian.rememberObsidianMoodPaletteProvider
import androidx.compose.material3.minimumInteractiveComponentSize
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import com.prism.music.data.prefs.CanvasPrefs
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.data.prefs.PlayerPart
import com.prism.music.data.prefs.shows
import com.prism.music.data.prefs.showsMenuButton
import com.prism.music.data.prefs.drawsCover
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.prism.music.ui.theme.obsidian.NoctLoadingRing
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrain
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset as offsetConstraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.prism.music.R
import com.prism.music.data.canvas.CanvasArtwork
import com.prism.music.data.model.Song
import com.prism.music.playback.videoModeId
import com.prism.music.data.model.hiRes
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.player.PlayerInk.inked
import com.prism.music.ui.Routes
import com.prism.music.ui.components.shareTarget
import com.prism.music.ui.components.tickWhileShown
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.obsidian.noctGhostAffordance
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val THUMB_SIZE = 54.dp
private val HEADER_HEIGHT = 60.dp
private val ART_TITLE_GAP = 16.dp
private val DISMISS_STRIP = 32.dp
/** How far a swipe on the controls goes before it opens or closes the queue or the lyrics (#200). */
private val PANEL_SWIPE_DP = 36.dp
private val ART_BOX_TOP_PAD = 8.dp
/** How far the title may drop below the cover toward the scrubber, when the screen has room to spare. */
private val TITLE_DROP_MAX = 8.dp
/** What the +/✓ and ⋯ buttons beside the title take up (a centred title is balanced against it). */
private val TITLE_BUTTONS_WIDTH = 98.dp
/** The +/✓ button beside the title and the space after it, left out when the buttons row has Add to playlist. */
private val LIKE_GLYPH_ROOM = 48.dp

/**
 * Computes the optical bottom padding under the title/artist row before the mini-lyrics strip.
 * Calibrated from stock `DEFAULT_STRIP_TOP_GAP` (`23.87.dp`) down to `NOCT_LYRIC_BREATHING_TOP` (`16.dp`),
 * reclaiming ~8.dp into gallery artwork while preserving full 1:1 responsiveness to user slider adjustments.
 */
internal fun noctStripTopPadding(stripTopGapDp: Dp): Dp {
    val delta = stripTopGapDp.value - com.prism.music.custom.CustomSettings.DEFAULT_STRIP_TOP_GAP
    return (NOCT_LYRIC_BREATHING_TOP.value + delta).coerceIn(8f, 36f).dp
}

/**
 * Resolves whether the bottom player deck and the video corner overlay chips should be visible
 * over a playing music video for all four [com.prism.music.ui.screens.settings.VideoControls] modes:
 * - ALWAYS (`false, false`): deck always shown; video chips follow [chipsToggled] (starts shown, never auto-hides).
 * - HIDE_CONTROLS (`true, false`): deck follows [deckRevealed] (auto-hides after 5s); video chips follow [chipsToggled] (starts shown, never auto-hides).
 * - HIDE_CONTROLS_AND_BUTTONS (`true, true`): both deck and video chips follow [deckRevealed] and hide together while playing.
 * - BUTTONS_WAIT (`false, true`): deck always shown; video chips start hidden and wait for tap ([chipsToggled], auto-hides after 3s).
 */
internal fun resolveVideoOverlayVisibility(
    controlsHide: Boolean,
    buttonsHide: Boolean,
    videoMode: Boolean,
    isPlaying: Boolean,
    deckRevealed: Boolean,
    chipsToggled: Boolean,
): Pair<Boolean, Boolean> {
    if (!videoMode) return true to false
    val deckVisible = !controlsHide || deckRevealed || !isPlaying
    val chipsVisible = when {
        controlsHide && buttonsHide -> deckRevealed || !isPlaying
        !controlsHide && buttonsHide -> chipsToggled || !isPlaying
        else -> chipsToggled
    }
    return deckVisible to chipsVisible
}

/**
 * Reactively reports whether [song] is already included in any editable local Prism playlist or known
 * YouTube Music playlist, driving the pure geometric `+` → `✓` (`1.8.dp`) transition in the player title row.
 */
@Composable
internal fun rememberSongInAnyPlaylist(song: com.prism.music.data.model.Song): Boolean {
    val c = LocalContainer.current
    val prismLists by c.prismLibrary.lists.collectAsState()
    val libraryPlaylists by c.library.playlists.collectAsState()
    val membershipVersion by com.prism.music.data.PlaylistMembership.changes.collectAsState()
    val inPrismList = remember(song.id, prismLists) {
        prismLists.any { list -> list.smart == null && list.songs.any { it.id == song.id } }
    }
    val signedIn = c.settings.current.isLoggedIn && !song.isLocal
    val ytmMine = remember(libraryPlaylists, signedIn) {
        if (!signedIn) emptyList()
        else libraryPlaylists.filterIsInstance<com.prism.music.data.model.PlaylistItem>()
            .filter { !it.id.startsWith("LM") && !it.isMix }
    }
    val inAny by androidx.compose.runtime.produceState(
        initialValue = inPrismList,
        song.id,
        inPrismList,
        ytmMine,
        membershipVersion,
    ) {
        if (inPrismList) {
            value = true
        } else if (ytmMine.isEmpty()) {
            value = false
        } else {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val known = com.prism.music.data.PlaylistMembership.known(ytmMine, emptyMap()) { id ->
                    c.offline.page(id)?.songs?.map { it.id }
                }
                com.prism.music.data.PlaylistMembership.counts(listOf(song.id), known).isNotEmpty()
            }
        }
    }
    return inAny
}
/** The space under each part of the deck when another follows it (as the deck was laid out before it could be arranged). */
private val DECK_GAP_AFTER = mapOf(
    com.prism.music.data.prefs.DeckPart.STRIP to 0.dp, com.prism.music.data.prefs.DeckPart.SCRUBBER to 8.dp,
    com.prism.music.data.prefs.DeckPart.TRANSPORT to 12.dp, com.prism.music.data.prefs.DeckPart.VOLUME to 6.dp,
    com.prism.music.data.prefs.DeckPart.BUTTONS to 10.dp,
)
private const val HERO_FADE = 0.42f
/** #293: "More room for the picture": the last quarter fades, not the last ~two fifths. */
private const val HERO_FADE_ROOMY = 0.24f

/** The deck's parts as they show, the gap after each one but the last, and room added under the last one. */
internal class DeckSpacing(val parts: List<com.prism.music.data.prefs.DeckPart>, val gaps: List<Dp>, val below: Dp)

/**
 * #329: the deck laid out from [shown] (its parts in the listener's order, the ones hidden from the player left out
 * already). A hidden volume bar leaves no hole of its own any more (its blank room sat between the controls and the
 * buttons row, so the gaps looked uneven): its room, kept so the controls and the cover above stay where they were
 * (1.6.5), is shared evenly between the gaps. [small]: Small over the lyrics or the queue, tight as before.
 * [tight] (#293): over a full-bleed picture that wants the room: a hidden volume bar keeps none, and the gaps are halved.
 * #361: the current lyric moved anywhere but over the progress bar sits midway between its neighbours.
 */
internal fun deckSpacing(shown: List<com.prism.music.data.prefs.DeckPart>, volumeShown: Boolean, small: Boolean, tight: Boolean = false): DeckSpacing {
    val volume = com.prism.music.data.prefs.DeckPart.VOLUME
    if (small) return DeckSpacing(shown, List((shown.size - 1).coerceAtLeast(0)) { 2.dp }, 0.dp)
    val hiddenVolume = !volumeShown && volume in shown
    val parts = if (hiddenVolume) shown - volume else shown
    if (tight) return DeckSpacing(parts, stripBalanced(parts, parts.dropLast(1).map { (DECK_GAP_AFTER[it] ?: 8.dp) / 2 }), 0.dp)
    // The room it had: the bar's own, and the gap under it when something followed.
    val spare = if (!hiddenVolume) 0.dp else VOLUME_ROW_HEIGHT + if (shown.last() != volume) DECK_GAP_AFTER.getValue(volume) else 0.dp
    val gaps = parts.dropLast(1).map { DECK_GAP_AFTER[it] ?: 8.dp }
    if (gaps.isEmpty()) return DeckSpacing(parts, gaps, spare)
    // 가사/대기열 패널을 열면 STRIP만 숨겨지므로, 숨긴 볼륨 바의 여분(spare)을 STRIP이 아닌
    // 고정 컨트롤 간격에만 분배해 시크바·재생 컨트롤이 위로 점프하지 않도록 앵커를 고정합니다.
    val fixedIndices = parts.dropLast(1).indices.filter { parts[it] != com.prism.music.data.prefs.DeckPart.STRIP }
    val targetIndices = fixedIndices.ifEmpty { gaps.indices.toList() }
    val bonus = spare / targetIndices.size
    val distributed = gaps.mapIndexed { idx, gap -> if (idx in targetIndices) gap + bonus else gap }
    return DeckSpacing(parts, stripBalanced(parts, distributed), 0.dp)
}

/** Whether the current lyric at [index] of [parts] is in its first place, right over the progress bar, where it hugs the bar. */
internal fun stripOverScrubber(parts: List<com.prism.music.data.prefs.DeckPart>, index: Int): Boolean =
    parts.getOrNull(index + 1) == com.prism.music.data.prefs.DeckPart.SCRUBBER

/**
 * #361: [gaps] with the current lyric's two shared out evenly. Its own gap is none, to hug the progress bar beneath it, so
 * moved above anything else it stayed against that (1.8.1.1's shared-out room moved it further down still). The deck's
 * height stays the same, so nothing else moves.
 */
private fun stripBalanced(parts: List<com.prism.music.data.prefs.DeckPart>, gaps: List<Dp>): List<Dp> {
    val at = parts.indexOf(com.prism.music.data.prefs.DeckPart.STRIP)
    if (at !in 1 until parts.lastIndex || stripOverScrubber(parts, at)) return gaps
    val even = (gaps[at - 1] + gaps[at]) / 2
    return gaps.toMutableList().also { it[at - 1] = even; it[at] = even }
}

/**
 * Whether the full-bleed cover is up: in full-bleed mode, once there's a picture to show, this song's or (#244) the
 * last one's while this one loads, or an animated cover.
 */
internal fun heroTarget(heroMode: Boolean, picture: Boolean, canvas: Boolean): Boolean = heroMode && (picture || canvas)

/**
 * The last song's picture stays under the new one only while that one loads (#244). A song whose own picture can't be
 * had (no address, or it failed) drops it: it stayed for the whole song, another artist's cover on this one (owner,
 * 2026-11-13: The Beatles' cover on a Memphis May Fire song).
 */
internal const val COVER_RETRIES = 3
internal const val COVER_RETRY_MS = 2_000L

internal fun <T> lastPictureWhile(last: T?, newFailed: Boolean): T? = if (newFailed) null else last

/**
 * #250: the player draws the band behind the navigation buttons itself on Android 15 and later ([sdk] 35+), where a
 * window's navigation bar color is ignored for apps targeting 35+; below that the window's color is the band.
 */
internal fun drawsNavBand(sdk: Int, on: Boolean): Boolean = on && sdk >= 35

/** The band's color: dark under the player, light over its White background (as the window's color below Android 15). */
internal fun navBandColor(light: Boolean): Color = if (light) Color(0x80F2F2F4) else Color(0x801B1B1B)

/**
 * The band behind three-button navigation (#250, Android 15+): as tall as the buttons' bar, from the tappable-element
 * insets, which are zero with gesture navigation (its handle isn't tappable), so there's no band there.
 */
@Composable
private fun PlayerNavBand(light: Boolean, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val buttons = WindowInsets.tappableElement.getBottom(density)
    if (buttons <= 0) return
    Box(modifier.fillMaxWidth().height(with(density) { buttons.toDp() }).background(navBandColor(light)).testTag("playerNavBand"))
}

/**
 * The cover's size: a little smaller while paused when asked, unless the listener chose Reduce motion themselves. A
 * Full width cover ([fullWidth]) stays edge to edge (#276: it shrank away from the screen's sides).
 */
internal fun pausedCoverScale(playing: Boolean, shrinkWhenPaused: Boolean, ownReduceMotion: Boolean, fullWidth: Boolean = false): Float =
    if (playing || !shrinkWhenPaused || ownReduceMotion || fullWidth) 1f else 0.86f

/**
 * A long title and artist scroll (Settings' "Scroll long titles") only while the song plays, with the player open and
 * nothing over it: paused, the player draws nothing (1.8.8.5 check, C25: the A16's paused player drew 58 frames a second,
 * the artist line among them). A paused long name ends in "…" and scrolls again on play.
 */
internal fun playerTitleScrolls(open: Boolean, covered: Boolean, setting: Boolean, playing: Boolean): Boolean =
    open && !covered && setting && playing

/**
 * The player's cover, [width] by [height], in a box [maxWidth] by [maxHeight] (the player's side margins [extra] wide
 * each, which Large and Full width reach into). It's square as big as the box lets it be; a Full width cover ([full])
 * always meets the screen's sides (#276: on most phones the player is too short for a square that wide, so Full kept the
 * margins in the Standard layout, looking just like Large), its top and bottom then cropped a little instead.
 */
internal fun coverBox(maxWidth: Dp, maxHeight: Dp, extra: Dp, full: Boolean, titleRoom: Dp = ART_TITLE_GAP + HEADER_HEIGHT, least: Dp = THUMB_SIZE): Pair<Dp, Dp> {
    val across = maxWidth + extra * 2
    val side = minOf(across, maxHeight - titleRoom).coerceAtLeast(least)
    return (if (full) maxOf(side, across) else side) to side
}

/**
 * [width] by [height] (a square when they're the same); it may be wider than the slot (a Large / Full width cover
 * reaches into the side margins). Taller than the slot, both sides give up the same.
 */
private fun Modifier.measuredBox(width: () -> Dp, height: () -> Dp): Modifier = layout { measurable, constraints ->
    val wanted = height().roundToPx()
    val h = wanted.coerceAtMost(constraints.maxHeight)
    val w = (width().roundToPx() - (wanted - h)).coerceAtLeast(0)
    val p = measurable.measure(Constraints.fixed(w, h))
    layout(minOf(p.width, constraints.maxWidth), p.height) { p.placeRelative(0, 0) }
}

@Composable
fun rememberPosition(fast: Boolean, hold: Boolean = false): Long = rememberPositionState(fast, hold).value

/**
 * The playhead as state, refreshed four times a second ([fast]: about 16). Read it where it's drawn (a draw block,
 * `graphicsLayer`) and only that redraws as the song plays, rather than everything around it recomposing (1.7.4: the
 * mini player, glass and all, was rebuilt four times a second over every screen).
 */
@Composable
fun rememberPositionState(fast: Boolean, hold: Boolean = false): androidx.compose.runtime.State<Long> {
    val pc = LocalContainer.current.player
    val pos = remember { mutableLongStateOf(pc.position) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // [hold]: hidden under a sheet, the player isn't recomposed four times a second for a clock nobody sees; nor while
    // Prism is out of sight (the screen off, another app in front).
    // Q0 (1.8.8.5): the song shown's own place, the chosen song's during a skip-blend ([PlayerConnection.shownPosition]).
    val mix = LocalContainer.current.mixState
    LaunchedEffect(fast, hold, lifecycle) {
        pos.longValue = pc.shownPosition
        if (!hold) kotlinx.coroutines.coroutineScope {
            // 1.8.8.5 check (#7): the title and length change the moment a skip-blend picks the next song, so the place
            // is read again then too, not up to 250 ms later (the old song's time showed under the new title).
            launch {
                kotlinx.coroutines.flow.combine(pc.currentSong, mix.blend) { song, blend -> shownSongKey(song?.id, blend?.toId) }
                    .distinctUntilChanged().drop(1).collect { pos.longValue = pc.shownPosition }
            }
            lifecycle.tickWhileShown(if (fast) 60 else 250) { pos.longValue = pc.shownPosition }
        }
    }
    return pos
}

/** Which song the player shows: during a skip-blend the chosen one, else the one playing. A change re-reads the place. */
internal fun shownSongKey(currentId: String?, blendToId: String?): String? = blendToId ?: currentId


/**
 * Now Playing, modelled on BitChord v1.7 (itself after Apple Music): artwork
 * that shrinks while paused, a hairline scrubber, oversized transport glyphs, a
 * volume capsule, and lyrics / Song·Video / queue along the bottom. Lyrics and
 * the queue live inside the player; the sleeve collapses into a header for them.
 */
@Composable
fun NowPlayingScreen(onCollapse: () -> Unit) {
    val c = LocalContainer.current
    val pc = c.player
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val view = LocalView.current
    val settings by c.settings.flow.collectAsState()
    val playing = pc.currentSong.collectAsState().value ?: return
    // 1.8.8 "Blend when I skip": the chosen song is shown at once (its cover, title and loop) while the one heard fades out;
    // the main player, and with it the lyrics, moves to it as the fade ends. Read through derivedStateOf: the blend's
    // progress changes every few ms and the screen isn't recomposed for that.
    val blendState = c.mixState.blend.collectAsState()
    val skippingTo by remember(playing.id) { derivedStateOf { skipShownId(playing.id, blendState.value) } }
    val song = remember(playing, skippingTo) { skippingTo?.let { id -> pc.queue.value.firstOrNull { it.song.id == id }?.song } ?: playing }
    val isPlaying by pc.isPlaying.collectAsState()
    val buffering by pc.buffering.collectAsState()
    val videoMode by pc.videoMode.collectAsState()
    val videoAvailable by pc.videoAvailable.collectAsState()
    val isYouTubeOnly by pc.currentYouTubeOnly.collectAsState()
    val hasNext by pc.hasNext.collectAsState()
    val hasPrevious by pc.hasPrevious.collectAsState()
    val liked by c.library.likedIds.collectAsState()

    // #280: "Reopen on the last page". Nothing's read or written with it off.
    val pageMemory = remember(settings.behavior.playerRemembersPage) { if (settings.behavior.playerRemembersPage) PlayerPageMemory(view.context) else null }
    val opensOn = remember { pageMemory?.opensOn(playing.isEpisode) ?: PlayerPage.COVER }
    // Opened on a page, its controls start as opening that page would start them ("Full screen" hides them).
    val openPanelControls = opensOn == PlayerPage.COVER || settings.view.panelPlayer != com.prism.music.data.prefs.PanelPlayer.HIDDEN
    var lyricsOpen by rememberSaveable { mutableStateOf(opensOn == PlayerPage.LYRICS) }
    var queueOpen by rememberSaveable { mutableStateOf(opensOn == PlayerPage.QUEUE) }
    var lyricsControlsOpen by remember { mutableStateOf(openPanelControls) }
    var queueControlsOpen by remember { mutableStateOf(openPanelControls) }
    var showProviders by remember { mutableStateOf(false) }
    var statsOpen by rememberSaveable { mutableStateOf(false) }
    var showActions by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showTiming by remember { mutableStateOf(false) }
    // Opened from the player's own buttons (1.7.4): where the sound goes, a playlist to add to, sharing.
    var showOutputs by remember { mutableStateOf(false) }
    var showPlaylists by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showComments by remember { mutableStateOf(false) }
    val commentsSupported = !song.isLocal && !song.isLive && !song.isRss && !song.isEpisode
    LaunchedEffect(song.id, commentsSupported) {
        if (!commentsSupported) showComments = false
    }
    var showAnalysis by remember { mutableStateOf(false) }
    var showLyricsSize by remember { mutableStateOf(false) }
    var fullscreenVideo by rememberSaveable { mutableStateOf(false) }
    var videoFill by rememberSaveable { mutableStateOf(NOCT_PORTRAIT_VIDEO_FILL_DEFAULT) }

    // A sheet over the player (⋯, lyrics source, sleep timer): what moves underneath it every frame (the animated
    // cover, the word sweep, the title marquee) holds still, since both windows draw on the same thread and dragging
    // the sheet stuttered. The timing sheet isn't counted: the lyrics are what's being lined up there.
    val covered = showActions || showProviders || showSleep || showOutputs || showPlaylists || showShare || showSpeed || showAnalysis
    // Where the lyrics are on show (the lyrics view, immersive mode, the source sheet): with "Lyrics on mobile data"
    // off, that's when they're looked up on mobile data (#95).
    // NOCT single Obsidian player layout.
    val layout = com.prism.music.data.prefs.PlayerLayout.STANDARD
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val sidewaysFull = SidewaysVideo.fills(landscape, settings.behavior.sidewaysVideoFull, SidewaysVideo.stayInPlayer)
    val inPip = LocalPip.current
    // Q0 (1.8.8.5): the lyrics of the song shown, asked for at a skip-blend's press, so the lyric line never shows the
    // song fading out under the chosen one's cover; the time they follow is the shown song's too ([rememberPositionState]).
    val lyricsState = rememberLyricsState(
        song,
        opened = lyricsOpen || showProviders || layout == com.prism.music.data.prefs.PlayerLayout.LYRICS || (videoMode && (fullscreenVideo || sidewaysFull || isYouTubeOnly) && !inPip)
    )
    // With the lyrics in, the best part can start where a line does (or come from the chorus, without a heat curve).
    // Highlight (BestPart) feature removed.
    // The playhead is read only where it's shown (the scrubber), so the player isn't recomposed as the song plays.
    val position = rememberPositionState(fast = false, hold = covered)
    val pastStart by remember { derivedStateOf { position.value > 3000 } }
    val volume = rememberPlayerVolume()
    val scope = rememberCoroutineScope()
    // A wide window (tablet, foldable, phone on its side) shows the cover and controls beside lyrics / the queue.
    val window = com.prism.music.ui.theme.LocalWindowLayout.current
    val wide = window.twoPanePlayer || window.shortLandscape || window.tabletop
    // A wide player has its own panes, always showing one of them: only a phone's page is remembered.
    LaunchedEffect(lyricsOpen, queueOpen, pageMemory, wide) { if (!wide) pageMemory?.keep(PlayerPage.of(lyricsOpen, queueOpen)) }

    // The player is always dark, so it owns light system-bar icons, and the navigation bar's scrim (three-button
    // navigation) is a dark one: in light mode a light grey strip sat under the player.
    // Player → Show on the player → "Band behind the navigation buttons" (#250, 1.7.9.1): off, the player shows through.
    val navBand = settings.player.navBand
    DisposableEffect(navBand) {
        val window = (view.context as? Activity)?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        val previous = ctl?.isAppearanceLightStatusBars
        val previousNav = ctl?.isAppearanceLightNavigationBars
        ctl?.isAppearanceLightStatusBars = false
        ctl?.isAppearanceLightNavigationBars = false
        @Suppress("DEPRECATION")
        val previousNavColor = window?.navigationBarColor
        @Suppress("DEPRECATION")
        window?.navigationBarColor = if (navBand) android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b) else android.graphics.Color.TRANSPARENT
        // Android's own scrim behind three buttons (10+) would put a band back. On 15+ the color above isn't drawn (edge to
        // edge is enforced) and the player draws its band itself ([PlayerNavBand]), so the system's scrim stays off there.
        val previousEnforced = if (android.os.Build.VERSION.SDK_INT >= 29) window?.isNavigationBarContrastEnforced else null
        if (android.os.Build.VERSION.SDK_INT >= 29 && (!navBand || android.os.Build.VERSION.SDK_INT >= 35)) window?.isNavigationBarContrastEnforced = false
        onDispose {
            if (previous != null) ctl.isAppearanceLightStatusBars = previous
            if (previousNav != null) ctl.isAppearanceLightNavigationBars = previousNav
            @Suppress("DEPRECATION")
            if (previousNavColor != null) window.navigationBarColor = previousNavColor
            if (android.os.Build.VERSION.SDK_INT >= 29 && previousEnforced != null) window?.isNavigationBarContrastEnforced = previousEnforced
        }
    }
    // Lyrics on screen keep it awake (a wide player shows them unless its other pane is picked), and so does a music
    // video while it plays (GitHub #169: the screen went off mid-video).
    val lyricsInView = lyricsOpen || (wide && !queueOpen && !statsOpen)
    val awake = lyricsInView || (videoMode && isPlaying)
    DisposableEffect(awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }
    // #484: "Keep the screen on in the player": the window's flag, held by name while the full player is open (this
    // screen is only there while it is) and music plays.
    com.prism.music.ui.KeepScreenOnWhile(playerKeepsScreenOn(settings.behavior.playerScreenOn, playerOpen = true, playing = isPlaying), PLAYER_SCREEN_ON_HOLD)

    // Settings → Player → "Lyrics and the queue" (#193, #197): the controls hide after a moment (as before), always stay,
    // or start hidden so the lyrics and the queue get the whole screen (a tap or a swipe up brings them).
    val panelPlayer = settings.view.panelPlayer
    // Small (#230): they stay too, in less room.
    val controlsStay = panelPlayer == com.prism.music.data.prefs.PanelPlayer.ALWAYS || panelPlayer == com.prism.music.data.prefs.PanelPlayer.SMALL
    val controlsAtOpen = panelPlayer != com.prism.music.data.prefs.PanelPlayer.HIDDEN
    val openLyrics = { lyricsControlsOpen = controlsAtOpen; lyricsOpen = true; queueOpen = false; statsOpen = false }
    val closeLyrics = { lyricsControlsOpen = false; lyricsOpen = false }
    // #215: a recognized song played opens on its lyrics (taken once, by that song).
    LaunchedEffect(PlayerAsks.lyricsFor, playing.id) {
        if (PlayerAsks.lyricsFor == playing.id) { PlayerAsks.lyricsFor = null; openLyrics() }
    }
    val toggleQueue = {
        val opening = !queueOpen
        queueOpen = opening
        if (opening) { closeLyrics(); statsOpen = false; queueControlsOpen = controlsAtOpen }
    }
    val toggleStats = {
        val opening = !statsOpen
        statsOpen = opening
        if (opening) { closeLyrics(); queueOpen = false }
    }
    LaunchedEffect(lyricsOpen, lyricsControlsOpen, volume.dragging, controlsStay, showAnalysis, showLyricsSize) {
        if (lyricsOpen && lyricsControlsOpen && !volume.dragging && !controlsStay && !showAnalysis && !showLyricsSize) { delay(5000); lyricsControlsOpen = false }
    }
    // Cover layout: a tap on the cover brings the controls up; they go again after a few seconds of music.
    var coverDeck by remember { mutableStateOf(false) }
    // A playing music video does the same when "Controls hide over videos" is on (#166): they show as the video starts,
    // go after a few seconds, and a tap on the video brings them; they stay away from song to song.
    val videoHidesDeck = settings.view.videoControlsHide && videoMode
    val videoHidesButtons = settings.view.videoButtonsHide && videoMode
    val deckOnTap = layout == com.prism.music.data.prefs.PlayerLayout.COVER || videoHidesDeck
    LaunchedEffect(videoHidesDeck) { if (videoHidesDeck) coverDeck = true }
    LaunchedEffect(coverDeck, isPlaying, volume.dragging, deckOnTap) {
        if (coverDeck && isPlaying && !volume.dragging && deckOnTap) { delay(5000); coverDeck = false }
    }
    // Vertical MV overlay chips: tap to reveal and smoothly auto-hide after 3s of inactivity while playing,
    // while keeping resolveVideoOverlayVisibility semantics intact across all 4 VideoControls modes.
    var videoChips by remember { mutableStateOf(false) }
    var videoChipsTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(videoMode, settings.view.videoControlsHide, settings.view.videoButtonsHide) {
        videoChips = videoMode && !(settings.view.videoButtonsHide && !settings.view.videoControlsHide)
        if (videoChips) videoChipsTick++
    }
    LaunchedEffect(videoMode, videoChips, videoChipsTick, isPlaying, videoHidesDeck) {
        if (videoMode && videoChips && !videoHidesDeck && isPlaying) {
            delay(NOCT_PORTRAIT_MV_OVERLAY_AUTO_HIDE_MS)
            videoChips = false
        }
    }
    // Lyrics layout: each song opens on its lyrics once they're in (a song without any stays on the cover).
    val hasLyrics = lyricsState.lyrics != null
    if (com.prism.music.ui.tour.TourAnchors.running) {
        com.prism.music.ui.tour.TourSignals.Player(lyricsOpen, lyricsState.forTour, queueOpen, showActions) // the coach (1.8.8)
        val dismissSeq = com.prism.music.ui.tour.TourSignals.dismissOverlaysSeq
        LaunchedEffect(dismissSeq) {
            if (dismissSeq > 0) {
                lyricsOpen = false
                queueOpen = false
                showActions = false
            }
        }
    }
    LaunchedEffect(playing.id, hasLyrics, layout) {
        if (layout == com.prism.music.data.prefs.PlayerLayout.LYRICS && hasLyrics && !queueOpen && !statsOpen && !lyricsOpen) openLyrics()
    }

    // Sideways, a video fills the screen; its exit (or Back) keeps it in the player instead, until the phone turns upright
    // (#245: on a Fold held sideways it went straight back to full screen, no way out but turning it). #422 (1.8.8.5): that
    // choice is no longer forgotten with each video, and "Videos go full screen when sideways" off never fills it by itself.
    LaunchedEffect(landscape) { SidewaysVideo.stayInPlayer = SidewaysVideo.keeps(SidewaysVideo.stayInPlayer, landscape) }
    fun leaveFullscreenVideo() {
        fullscreenVideo = false
        SidewaysVideo.stayInPlayer = SidewaysVideo.afterLeaving(SidewaysVideo.stayInPlayer, landscape)
    }
    val osAnimatorScale = com.prism.music.ui.theme.obsidian.rememberOsAnimatorDurationScale()
    val playerMotionReduced = com.prism.music.ui.theme.obsidian.NoctMotion.isMotionReduced(
        reduceMotionSetting = settings.reduceMotion,
        screenTransitionsEnabled = settings.behavior.screenFades,
        animatorDurationScale = osAnimatorScale,
    )
    // How far the player has been pulled down (px). Closing slides it the rest of the way, from wherever it is, the same
    // way for Back and for a swipe (#26: a swipe used to hand over to a different exit animation part-way down).
    val dismiss = remember { Animatable(0f) }
    val screenPx = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(dismiss, screenPx) {
        snapshotFlow { (dismiss.value / screenPx.coerceAtLeast(1f)).coerceIn(0f, 1f) }
            .collect { CoverFlight.dismissFraction = it }
    }
    DisposableEffect(Unit) { onDispose { CoverFlight.dismissFraction = 0f } }
    fun slideClosed() {
        if (closing) return
        closing = true
        // #223: the cover flies back from where it is, and the player fades around it, instead of sliding away.
        // Only run CoverFlight return when collapsing from rest (not after the user already dragged the sheet down).
        val draggedDown = dismiss.value > 8f
        if (!draggedDown && CoverFlight.returnsWith(settings.view.coverFlight, settings.view.coverFlightBack, playerMotionReduced) && CoverFlight.canReturn()) {
            onCollapse()
            // Opened again while it fades, this is the same player still: it has to be able to close again.
            scope.launch { delay(CoverFlight.FLIGHT_MS + 100L); closing = false }
            return
        }
        scope.launch {
            dismiss.animateTo(
                screenPx,
                tween(
                    durationMillis = if (playerMotionReduced) com.prism.music.ui.theme.obsidian.NoctMotion.REDUCED_FADE_MS else com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODAL_MS,
                    easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing,
                ),
            )
            onCollapse()
        }
    }
    // Pulled down (or sliding closed), the page under the player shows again: its backgrounds move again.
    val cover = com.prism.music.ui.components.LocalPlayerCover.current
    LaunchedEffect(cover) { snapshotFlow { dismiss.value > 0f || closing }.collect { cover.pulled = it } }
    DisposableEffect(cover) { onDispose { cover.pulled = false } }
    // Opened again before it had gone, this is the same player still, pulled down or slid away: it comes back to its place,
    // and can close again. (While it leaves it stays where it is: the cover flies back from there.)
    LaunchedEffect(cover) {
        snapshotFlow { cover.leaving }.collect { leaving ->
            if (!leaving && (closing || dismiss.value != 0f)) {
                closing = false
                dismiss.animateTo(0f, com.prism.music.ui.theme.obsidian.NoctMotion.playerModalSpring())
            }
        }
    }
    BackHandler {
        when {
            fullscreenVideo || (videoMode && sidewaysFull) -> leaveFullscreenVideo()
            showComments -> showComments = false
            // A wide player always shows its lyrics pane: "open" (left from portrait) isn't something Back undoes there.
            // #280: with "Reopen on the last page", Back leaves the player on that page: stepping back to the cover first
            // would make the cover the last page every time.
            lyricsOpen && !wide -> if (pageMemory != null) slideClosed() else closeLyrics()
            queueOpen -> if (pageMemory != null && !wide) slideClosed() else queueOpen = false
            statsOpen -> statsOpen = false
            else -> slideClosed()
        }
    }
    // Picture-in-picture: a music video playing here floats over other apps when the listener
    // leaves Prism (or taps the PiP button); the window then shows just the video.
    val activity = view.context as? com.prism.music.MainActivity
    DisposableEffect(videoMode, isPlaying, activity) {
        val size = pc.player?.videoSize
        activity?.setPipEligible(
            videoMode && isPlaying,
            ((size?.width ?: 0) * (size?.pixelWidthHeightRatio ?: 1f)).toInt(), size?.height ?: 0,
        )
        onDispose { activity?.setPipEligible(false) }
    }
    if (videoMode && (fullscreenVideo || sidewaysFull || inPip)) {
        FullscreenVideo(
            song = song,
            lyricsState = lyricsState,
            forceLandscape = fullscreenVideo && !inPip,
            pip = inPip,
            isYouTubeOnly = isYouTubeOnly,
            onExit = { leaveFullscreenVideo() }
        )
        return
    }

    // ---------------------------------------------------------------- Motion
    val modeDurationMs = if (playerMotionReduced) {
        com.prism.music.ui.theme.obsidian.NoctMotion.REDUCED_FADE_MS
    } else {
        com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODE_MS
    }
    val collapse = animateFloatAsState(
        targetValue = if (lyricsOpen || queueOpen || statsOpen) 1f else 0f,
        animationSpec = tween(modeDurationMs, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing),
        label = "collapse",
    )
    val p: () -> Float = { collapse.value }
    val collapsePastHalf by remember { androidx.compose.runtime.derivedStateOf { collapse.value >= 0.5f } }
    // Settings → Player → What's on the player (1.8.0): a hidden part leaves the player; the cover, title and buttons come
    // back in the header over the lyrics and the queue, where they say which song it is.
    val inHeader = { part: PlayerPart -> settings.shows(part) || collapsePastHalf }
    var lastPanelKind by remember { mutableStateOf(0) }
    LaunchedEffect(lyricsOpen, statsOpen, queueOpen) {
        when {
            lyricsOpen -> lastPanelKind = 1
            statsOpen -> lastPanelKind = 2
            queueOpen -> lastPanelKind = 3
        }
    }
    // Mount lyrics/queue/stats only once the cover has cleared the center stage (collapse > 0.34f),
    // synchronized with NoctMotion.playerPanelReveal(collapse.value) (0f until 0.35f -> 1f at 1.0f).
    val showPanel by remember { androidx.compose.runtime.derivedStateOf { collapse.value > 0.34f } }
    // 60ms staggered vertical rise for bottom controls when Full Player opens by tap (skip when dragged open by finger).
    val openedFromDrag = remember { CoverFlight.openedFromDrag }
    val deckOpenStagger = remember { Animatable(if (playerMotionReduced || openedFromDrag) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (playerMotionReduced || openedFromDrag) {
            deckOpenStagger.snapTo(1f)
        } else {
            kotlinx.coroutines.delay(com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_CONTROLS_STAGGER_MS.toLong())
            deckOpenStagger.animateTo(
                1f,
                tween(
                    durationMillis = com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_CONTROLS_DURATION_MS,
                    easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing,
                ),
            )
        }
    }
    // The listener's own Reduce motion, not Performance mode's (Reddit, 1.7.9.3: Performance mode turns Reduce motion on,
    // which took the shrink away too; it's one scale of one layer, nothing to save).
    val ownReduceMotion = c.settings.stored.collectAsState().value.reduceMotion || osAnimatorScale <= 0f
    // NOCT 4/5 Play/Pause Lighting & Weight Sync (State<Float> without `by` -> 0 recompositions via () -> Float Phase Skipping)
    val artScaleState = animateFloatAsState(
        targetValue = pausedCoverScale(isPlaying, settings.artShrinkOnPause, ownReduceMotion, fullWidth = false),
        animationSpec = NoctMotionPhysics.artScaleSpring(isPlaying),
        label = "artScale",
    )
    val backlightIntensityState = animateFloatAsState(
        targetValue = if (ownReduceMotion) NoctMotionPhysics.BACKLIGHT_PLAY_INTENSITY else NoctMotionPhysics.targetBacklightIntensity(isPlaying),
        animationSpec = NoctMotionPhysics.backlightIntensitySpring(isPlaying),
        label = "noctBacklightIntensity",
    )
    val shadowIntensityState = animateFloatAsState(
        targetValue = if (ownReduceMotion) NoctMotionPhysics.SHADOW_PLAY_INTENSITY else NoctMotionPhysics.targetShadowIntensity(isPlaying),
        animationSpec = NoctMotionPhysics.artScaleSpring(isPlaying),
        label = "noctShadowIntensity",
    )

    // NOCT 4/5 3-Beat Staggered Track Transition Choreography (read strictly in graphicsLayer -> 0 recompositions)
    val trackArtProgress = remember { Animatable(1f) }
    val trackTextProgress = remember { Animatable(1f) }
    val trackSlideDir = remember { mutableFloatStateOf(1f) }
    val lastSongIdRef = remember { mutableStateOf<String?>(null) }
    val lastQueueIdxRef = remember { mutableIntStateOf(-1) }
    LaunchedEffect(song.id) {
        val currentIdx = pc.queue.value.indexOfFirst { it.song.id == song.id }
        val prevId = lastSongIdRef.value
        val prevIdx = lastQueueIdxRef.intValue
        lastSongIdRef.value = song.id
        lastQueueIdxRef.intValue = currentIdx
        if (prevId == null || prevId == song.id || ownReduceMotion) {
            trackArtProgress.snapTo(1f)
            trackTextProgress.snapTo(1f)
            return@LaunchedEffect
        }
        trackSlideDir.floatValue = if (prevIdx >= 0 && currentIdx >= 0 && currentIdx < prevIdx) -1f else 1f
        // Beat 1 (260ms): Album artwork reacts immediately with micro-scale (0.96 -> 1.0) & directional slide
        launch {
            trackArtProgress.snapTo(0f)
            trackArtProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(NoctMotionPhysics.TRACK_ART_DURATION_MS, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing),
            )
        }
        // Beat 2 (340ms after 60ms stagger): Title & artist drift upward 6dp like mist
        launch {
            trackTextProgress.snapTo(0f)
            delay(NoctMotionPhysics.TRACK_TEXT_STAGGER_MS.toLong())
            trackTextProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(NoctMotionPhysics.TRACK_TEXT_DURATION_MS, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing),
            )
        }
    }
    val swipe = remember { Animatable(0f) }
    val haptics = com.prism.music.ui.theme.rememberHaptics()
    var seekFlash by remember { mutableStateOf<SeekFlash?>(null) }
    LaunchedEffect(seekFlash?.at) { if (seekFlash != null) { delay(750); seekFlash = null } }

    // ---------------------------------------------------------------- Canvas
    val metered = remember { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true }
    val savedCanvases by c.canvas.saved.collectAsState()
    val canvasSaved = savedCanvases.has(song.id, com.prism.music.data.canvas.CanvasRepository.albumKey(song))
    val canvasPrefs = settings.behavior.canvas
    // The song's two switches in the ⋯ menu: its animated cover off, its loop from the video off. One leaves the other.
    val coverHidden = song.id in c.canvas.hidden.collectAsState().value
    val loopHidden = song.id in c.canvas.hiddenLoops.collectAsState().value
    // 1.8.7.6, "Spotify's canvas first": Spotify's loop takes the animated cover's place. It is fetched only where Canvas's
    // loops may be ("Use mobile data" in Canvas's sheet, Data saver), and the song's "Animated cover" switch hides it too.
    val spotifyCanvas = c.canvas.spotifyAsked()
    val spotifyNet = com.prism.music.data.canvas.canvasNetworkAllowed(settings, metered)
    // The song's "Spotify canvas" switch, apart from its "Animated cover" (owner, 2026-11-16).
    val spotifyHidden = song.id in c.canvas.hiddenSpotify.collectAsState().value
    val coverWanted = com.prism.music.data.canvas.canvasCoverWanted(settings, coverHidden, spotify = spotifyCanvas, spotifyHidden = spotifyHidden)
    val songCanvas by produceState<CanvasArtwork?>(
        if (coverWanted) c.canvas.cached(song, spotifyOk = spotifyNet && !spotifyHidden, prismOk = !coverHidden) else null, song.id, song.album?.title, settings.behavior.canvas.enabled,
        canvasPrefs.covers, canvasPrefs.useVideos, canvasPrefs.videoFirst, canvasPrefs.lighter, settings.behavior.canvas.fillsBackground,
        spotifyCanvas,
        // The song's own choices from the ⋯ menu (another part, "Use:", "Not this video"): looked at again.
        c.canvasClips.changes.collectAsState().value,
        coverHidden, loopHidden, spotifyHidden,
    ) {
        // 1.8.7.6: Spotify's canvas plays with Prism's own Canvas off too (its own switch alone decides it).
        if (!settings.behavior.canvas.enabled && !spotifyCanvas) { value = null; return@produceState }
        // Loops from music videos only while Canvas itself is on (both of Prism's switches off keeps their flags).
        val useVideos = settings.behavior.canvas.enabled && canvasPrefs.useVideos
        // 1.8.7: the wait for the loop, step by step, from here to its first frame drawn ([CanvasTimes]).
        val loopWait = if (useVideos && !loopHidden && com.prism.music.data.canvas.ClipGate.isSong(song)) c.canvasClips.times.asked(song.id) else null
        // 1.8.6: the song's music video is looked up meanwhile (no video is fetched by this), so a song without an
        // animated cover doesn't wait for that answer first: three seconds less before a new song's loop shows.
        if (useVideos && !loopHidden && com.prism.music.data.canvas.ClipGate.isSong(song)) launch {
            runCatching {
                c.canvasClips.findAhead(song, com.prism.music.data.canvas.canvasHeight(settings), allowed = {
                    com.prism.music.data.canvas.canvasNetworkAllowed(settings, context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true)
                }, run = loopWait)
            }
        }
        // Saved clips play from the phone, so mobile data doesn't matter for them.
        val coverAllowed = !(metered && (!settings.behavior.canvas.onCellular || settings.dataSaver)) || c.canvas.isSaved(song)
        val isSong = com.prism.music.data.canvas.ClipGate.isSong(song)
        val choice = if (useVideos) c.canvasClips.choice(song.id) else null
        // 1.8.7: where the video comes first anyway, its loop is asked for beside the cover's lookup, not after it.
        // 1.8.7.6: while Spotify's canvas is tried for the song, only the song's own choice puts its video first.
        val loopFirst = useVideos && com.prism.music.data.canvas.playerLoopFirst(settings, metered, choice, loopHidden, isSong, spotifyTried = spotifyCanvas && spotifyNet && !spotifyHidden)
        // The animated cover only when it may play ([canvasCoverWanted]), Spotify's canvas first in its place (1.8.7.6),
        // and Spotify's loop shown when it comes even after Prism carried on ([playerCanvas]).
        com.prism.music.data.canvas.playerCanvas(
            settings, song, c.canvas, coverHidden = coverHidden, metered = metered, coverAllowed = coverAllowed, loopFirst = loopFirst,
            // 1.8.6: a loop from the song's music video, where the song has no animated cover or the listener put the
            // video first (the setting, or "Use:" for this song). It is only asked for when it is the one that would show:
            // [canvasWant], the rule the next-song preparation, downloads and diagnostics share.
            loop = { hasCover, spotifys ->
                if (!useVideos) null else {
                    val want = com.prism.music.data.canvas.canvasWant(if (spotifys) com.prism.music.data.canvas.spotifyBeforeVideo(settings) else settings, metered, hasCover = hasCover, songChoice = choice, hidden = loopHidden, isSong = isSong)
                    if (want.video) c.canvasClips.artworkFor(song, want.height, saved = c.canvas.isSaved(song), allowed = {
                        val onData = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true
                        com.prism.music.data.canvas.canvasNetworkAllowed(settings, onData)
                    }, run = loopWait)
                    else { loopWait?.endNotAsked(want.notAsked?.text); null }
                }
            },
            shown = { value },
            show = { value = it },
            spotifyHidden = spotifyHidden,
        )
    }
    // What a song switched off from the ⋯ menu may show is decided above (its cover, its loop, each on its own).
    val canvas = songCanvas.takeIf { !videoMode }
    var canvasCover by remember(canvas) { mutableFloatStateOf(0f) }

    // ---------------------------------------------------------------- Artwork
    // The cover picked for the song or its album (#305), else its own.
    val songArt = c.covers.art(song)
    val artUrl = hiRes(songArt, 1200)
    // Decoded at full size whatever size the cover is first laid out at (#86): opened mid-animation or with lyrics
    // open it starts out small, and the picture decoded for that size was then stretched over the whole cover.
    // A cover that failed to load is asked for again a few times (it wasn't: one dropped connection left the song
    // without its picture until the next song).
    var artTry by remember(artUrl) { mutableStateOf(0) }
    var artFailed by remember(artUrl) { mutableStateOf(false) }
    val artRequest = remember(artUrl, settings.fullBleedArtwork, artTry) { playerCoverRequest(context, artUrl, settings.fullBleedArtwork) }
    var artLoaded by remember(artUrl) { mutableStateOf(false) }
    LaunchedEffect(artUrl, artFailed, artTry) {
        if (artFailed && artUrl != null && artTry < COVER_RETRIES) { delay(COVER_RETRY_MS); artFailed = false; artTry++ }
    }
    val heroMode = settings.fullBleedArtwork && !videoMode && !wide
    // Canvas, Full screen: the loop plays behind the whole player instead of in the cover, over the edge-to-edge
    // banner too (which stays as the cover until the loop is up).
    val canvasBehind = canvasFullScreen(settings.behavior.canvas.fillsBackground, videoMode, wide, loop = canvasFillsPlayer(canvas, settings.behavior.canvas.enabled))
    // 1.8.6 Canvas, Full screen: after a few seconds without a touch the controls fade away, leaving the title, the
    // artist and a thin progress line over the picture; a tap brings them back ([canvasControlsMayFade] says when not).
    val screenReader by rememberTouchExploration()
    val canvasFades = canvasControlsMayFade(
        fullScreen = canvasBehind, hasCanvas = canvas != null, keepControls = canvasPrefs.keepControls, playing = isPlaying,
        covered = covered, panelOpen = lyricsOpen || queueOpen || statsOpen, dragging = volume.dragging,
        screenReader = screenReader, reduceMotion = settings.reduceMotion, coachRunning = com.prism.music.ui.tour.TourAnchors.running,
    )
    // Canvas was on before 1.8.6 and music videos were never decided: asked once, here (either answer is kept).
    if (canvasAsksOnce(settings.behavior.canvas.enabled, remember(settings) { c.settings.canvasVideosAnswered }, playerOpen = !lyricsOpen && !queueOpen && !statsOpen)) {
        com.prism.music.ui.components.NoctAlertDialog(
            onDismissRequest = { c.settings.setCanvasUseVideos(false) },
            title = { Text(tr(R.string.canvas_ask_title)) },
            text = { Text(tr(R.string.canvas_ask_text)) },
            confirmButton = { com.prism.music.ui.components.PrismTextButton(onClick = { c.settings.setCanvasUseVideos(true) }) { Text(tr(R.string.canvas_use_videos)) } },
            dismissButton = { com.prism.music.ui.components.PrismTextButton(onClick = { c.settings.setCanvasUseVideos(false) }) { Text(tr(R.string.not_now)) } },
        )
    }
    // How much of the full-screen canvas is up (0 while it loads, or under a sheet): the album cover goes as it comes.
    var canvasBehindShown by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    if (!canvasBehind || canvas == null) canvasBehindShown = 0f
    // #562: the song's canvas is up (on the cover or behind the player): the next opening fades in, no cover flies.
    val canvasUp = canvasUp(canvas != null, canvasCover, canvasBehindShown)
    LaunchedEffect(song.id) { if (CoverFlight.canvasSong != song.id) CoverFlight.canvasSong = null }
    LaunchedEffect(song.id, canvasUp) { if (canvasUp) CoverFlight.canvasSong = song.id }
    var canvasQuiet by remember { mutableStateOf(false) }
    val canvasTouches = remember { kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
    LaunchedEffect(canvasFades) {
        canvasQuiet = false
        if (canvasFades) kotlinx.coroutines.flow.merge(kotlinx.coroutines.flow.flowOf(Unit), canvasTouches).collectLatest {
            canvasQuiet = false
            delay(CANVAS_CONTROLS_MS)
            canvasQuiet = true
        }
    }
    val canvasCtlT = animateFloatAsState(if (canvasQuiet) 0f else 1f, tween(if (canvasQuiet) 700 else 200), label = "canvasControls")
    // How much of the controls shows (read where it's drawn, so the fade recomposes nothing).
    val ctl: () -> Float = { canvasCtlT.value }
    // Whether any of the controls shows (what's drawn only under them, or only without them, follows it).
    val controlsUp by remember { derivedStateOf { canvasCtlT.value >= 0.999f } }
    val controlsGone by remember { derivedStateOf { canvasCtlT.value <= 0.001f } }
    // The controls' height: the kept title rides down into their place while they're away.
    var deckHeightPx by remember { mutableStateOf(0) }
    val keptRoomPx = with(LocalDensity.current) { 30.dp.toPx() }
    val keptDrop: () -> Float = { (1f - ctl()) * (deckHeightPx - keptRoomPx).coerceAtLeast(0f) }
    // Portrait video stays strictly inside the Fixed Media Stage (top-full-bleed backdrop mode removed).
    val videoBehind = false
    // #293: "More room for the picture": over a full-bleed picture the controls close up, the picture takes what they
    // give back, and it fades later.
    val bleedRoomy = settings.view.bleedRoomy && (heroMode || videoBehind)
    val heroFade = if (bleedRoomy) HERO_FADE_ROOMY else HERO_FADE
    var heroHeight by remember { mutableStateOf(0.dp) }
    var commentsDockTopDp by remember { mutableStateOf(0.dp) }
    // #244 (1.7.9.3): once the full-bleed cover has shown it stays up while the next song's picture loads, over the last
    // one (it used to drop to the square cover for every new song, then grow back, a jump on each skip).
    var heroPicture by remember { mutableStateOf<coil3.request.ImageRequest?>(null) }
    LaunchedEffect(heroMode) { if (!heroMode) heroPicture = null }
    val heroT = animateFloatAsState(if (heroTarget(heroMode, artLoaded || heroPicture != null, canvasCover > 0f)) 1f else 0f, tween(420, easing = FastOutSlowInEasing), label = "hero")
    val heroVisible: () -> Float = { heroT.value * (1f - p()) }
    // #232, #338: only compute full-screen artwork blur while lyrics, queue, or stats overlay is open/animating.
    val fullBlurState = animateFloatAsState(
        if (lyricsOpen || queueOpen || statsOpen) 1f else 0f,
        tween(modeDurationMs, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing),
        label = "fullBlur",
    )
    val blurImage = rememberFullArtworkBlur(songArt.takeIf { lyricsOpen || queueOpen || statsOpen || fullBlurState.value > 0f }, settings.player.blur)
    val fullBlurPastHalf by remember { androidx.compose.runtime.derivedStateOf { fullBlurState.value >= 0.5f } }
    // #320: over the White background the type and controls are dark ([PlayerInk]); over the lyrics and the queue (their
    // dark blurred cover), a canvas or a video behind, or a wide player they're white as ever.
    val inkLight = settings.player.background == com.prism.music.data.prefs.PlayerBackground.WHITE && !wide && !canvasBehind && !videoBehind &&
        !fullBlurPastHalf
    PlayerInk.light = inkLight
    DisposableEffect(Unit) { onDispose { PlayerInk.light = false } }
    // The status bar's and the navigation bar's icons dark over it too.
    DisposableEffect(inkLight, settings.player.navBand) {
        if (!inkLight) return@DisposableEffect onDispose {}
        val window = (view.context as? Activity)?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        ctl?.isAppearanceLightStatusBars = true
        ctl?.isAppearanceLightNavigationBars = true
        @Suppress("DEPRECATION")
        val previousNavColor = window?.navigationBarColor
        @Suppress("DEPRECATION")
        if (settings.player.navBand) window?.navigationBarColor = android.graphics.Color.argb(0x80, 0xf2, 0xf2, 0xf4)
        onDispose {
            ctl?.isAppearanceLightStatusBars = false
            ctl?.isAppearanceLightNavigationBars = false
            @Suppress("DEPRECATION")
            if (previousNavColor != null) window.navigationBarColor = previousNavColor
        }
    }
    val statusTop = statusBarRoom().asPaddingValues().calculateTopPadding()
    // Collapsed into the header thumbnail, the sleeve keeps gentle corners whatever the setting.
    // A Full width cover meets the screen's edges, so it has square corners until it shrinks into the header.
    val artCorners = if (settings.coverSize == com.prism.music.data.prefs.CoverSize.FULL) 0.dp else settings.player.artCorners.dp
    // Another shape picked for the player's cover (1.7.7) keeps it all the way into the header.
    val dynamicArtShape = remember(artCorners) {
        com.prism.music.ui.theme.obsidian.DynamicRoundedCornerShape(artCorners, 4.dp, p)
    }
    val artShape = dynamicArtShape
    val roomyCover = settings.coverSize != com.prism.music.data.prefs.CoverSize.STANDARD

    // ---------------------------------------------------------------- Reactive Visualizer (NOCT Auto · Clean Classic) + 보컬 연동
    val vizStyle = settings.visualizer
    val reactiveAccent = onDark(MaterialTheme.colorScheme.primary)
    val reactiveVisible = !covered && (wide || (!lyricsOpen && !queueOpen && !statsOpen))
    val vocalReactiveLyricsOn = com.prism.music.custom.CustomSettings.rememberVocalReactiveLyricsEnabled()
    val moodEffectEnabled = com.prism.music.custom.CustomSettings.rememberMoodEffectEnabled()
    var lyricsUserScrolling by remember { mutableStateOf(false) }
    LaunchedEffect(lyricsOpen, song.id) {
        if (!lyricsOpen) lyricsUserScrolling = false
    }
    val morphDurationMs = if (playerMotionReduced) {
        com.prism.music.ui.theme.obsidian.NoctMotion.REDUCED_FADE_MS
    } else {
        com.prism.music.playback.RtaConfig.MORPH_DURATION_MS
    }
    val commentsSheetOpen = showComments && !wide && commentsSupported
    val commentsSheetProgressState = animateFloatAsState(
        targetValue = if (commentsSheetOpen) 1f else 0f,
        animationSpec = tween(
            durationMillis = morphDurationMs,
            easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing,
        ),
        label = "commentsSheetProgress",
    )
    val commentsSheetPaused by remember {
        androidx.compose.runtime.derivedStateOf {
            commentsSheetProgressState.value > com.prism.music.playback.RtaConfig.SHEET_PAUSE_THRESHOLD
        }
    }
    val effectiveSheetProgress = when {
        covered || showLyricsSize -> 1f
        commentsSheetPaused -> 1f
        else -> 0f
    }
    val visualMatrix = resolvePlayerRtaAtmosphereMatrix(
        inPlayerScreen = true,
        floatingLyricsOnly = false,
        sheetProgress = effectiveSheetProgress,
        fullscreenVideo = videoMode && (fullscreenVideo || sidewaysFull || inPip),
        videoMode = videoMode,
        statsOpen = statsOpen,
        lyricsOpen = lyricsOpen && !wide,
        queueOpen = queueOpen && !wide,
        lyricsUserScrolling = lyricsUserScrolling,
        inkLight = inkLight,
        canvasQuiet = canvasQuiet,
        isYouTubeOnly = isYouTubeOnly,
    )
    val moodOnPanel = visualMatrix.atmosphereEngineActive && (lyricsOpen || queueOpen)
    val emotionTracker = com.prism.music.custom.rememberEmotionIntensityTracker(
        songId = song.id,
        lyricsLines = lyricsState.lines,
        songDurationMs = pc.shownDuration.takeIf { it > 0L } ?: (song.durationSec.toLong() * 1000L),
    )
    val reactiveState = rememberReactiveVisualizer(
        style = vizStyle,
        songId = song.id,
        isPlaying = isPlaying,
        visible = reactiveVisible,
        reduceMotion = settings.reduceMotion,
        bassStarSpeedMultiplier = 0.65f,
        bassSpectrumOffsetDp = 0f,
        melodyClassicBuild42 = true,
        emotionTracker = emotionTracker,
    )
    val rtaGhostPeakHold = com.prism.music.custom.CustomSettings.rememberRtaGhostPeakHoldEnabled()
    val rtaDspCompare = com.prism.music.custom.CustomSettings.rememberRtaDspCompareEnabled()
    val rtaFreqScale = com.prism.music.custom.CustomSettings.rememberRtaFreqScaleEnabled()
    val rtaEnabled = vizStyle != com.prism.music.data.prefs.VisualizerStyle.OFF &&
        !settings.reduceMotion &&
        !settings.performancePauses(com.prism.music.data.prefs.PerformancePart.VISUALIZER)
    val rtaVisible = visualMatrix.rtaEngineActive
    val rtaState = rememberMasteringHorizonRtaState(
        enabled = rtaEnabled,
        ghostPeakEnabled = rtaGhostPeakHold,
        songId = song.id,
        isPlaying = isPlaying,
        visible = rtaVisible,
        reduceMotion = settings.reduceMotion,
        sheetPaused = visualMatrix.sheetPaused,
        dspCompareEnabled = rtaDspCompare,
    )
    val rtaHeightScaleState = animateFloatAsState(
        targetValue = visualMatrix.rtaHeightScale,
        animationSpec = tween(
            durationMillis = morphDurationMs,
            easing = androidx.compose.animation.core.FastOutSlowInEasing,
        ),
        label = "rtaHeightScaleMorph",
    )
    val rtaAlphaScaleState = animateFloatAsState(
        targetValue = visualMatrix.rtaAlphaScale,
        animationSpec = tween(
            durationMillis = morphDurationMs,
            easing = androidx.compose.animation.core.FastOutSlowInEasing,
        ),
        label = "rtaAlphaScaleMorph",
    )
    var playerRootBottomPx by remember { mutableFloatStateOf(0f) }
    var scrubberRowBottomPx by remember { mutableFloatStateOf(0f) }
    val rtaDensity = LocalDensity.current.density
    val rtaMaxHeightDp = computeRtaStageHeightDp(
        rootBottomPx = playerRootBottomPx,
        scrubberBottomPx = scrubberRowBottomPx,
        density = rtaDensity,
        wide = wide,
    )
    // 비주얼라이저가 꺼져 있거나 전체 가사 화면이 열려 있을 때도 보컬 연동 가사 및 자동 분위기 이펙트를 끊김 없이 유지
    val mainHandlesAudio = reactiveState != null && reactiveVisible
    val auxVocalState = rememberReactiveVocalState(
        songId = song.id,
        isPlaying = isPlaying,
        active = !covered && !videoMode && !mainHandlesAudio,
        enableVocal = vocalReactiveLyricsOn || (moodOnPanel && moodEffectEnabled),
        reduceMotion = settings.reduceMotion,
    )
    val vocalEnergyReader: (() -> Float)? = remember(vocalReactiveLyricsOn, settings.reduceMotion, reactiveState, auxVocalState, mainHandlesAudio) {
        if (!vocalReactiveLyricsOn || settings.reduceMotion) null
        else ({
            if (mainHandlesAudio && reactiveState != null) {
                @Suppress("UNUSED_VARIABLE") val tick = reactiveState.frameTick.longValue
                reactiveState.vocalEnergySmooth
            } else if (auxVocalState != null) {
                @Suppress("UNUSED_VARIABLE") val tick = auxVocalState.frameTick.longValue
                auxVocalState.vocalEnergy
            } else 0f
        })
    }
    val extractedObsidianMood = rememberObsidianMoodPalette(songArt)
    // NOCT v2.1 §2.4: General YouTube videos (no official album art) lock to neutral Titanium Moonlight
    // to prevent clickbait thumbnails from polluting the darkroom; official MVs preserve album art backlight.
    val rawObsidianMood = if (isYouTubeOnly) {
        com.prism.music.ui.theme.obsidian.ObsidianMoodPalette.TitaniumMoonlight
    } else {
        extractedObsidianMood
    }
    // Beat 3 (750ms): Stage-dimmer backdrop palette provider read strictly in Draw phase (0 recompositions on API 33+)
    val obsidianMoodProvider = rememberObsidianMoodPaletteProvider(
        target = rawObsidianMood,
        durationMillis = if (ownReduceMotion) 0 else NoctMotionPhysics.TRACK_BACKDROP_DIMMER_MS,
    )
    val obsidianMood = rawObsidianMood
    val obsidianDriftPhase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying, covered, settings.reduceMotion) {
        if (!isPlaying || covered || settings.reduceMotion) return@LaunchedEffect
        var lastEmittedNanos = -1L
        while (true) {
            androidx.compose.runtime.withFrameNanos { now ->
                if (lastEmittedNanos >= 0L && (now - lastEmittedNanos) < ReactiveVisualizerState.IDLE_AMBIENT_FRAME_INTERVAL_NS) {
                    return@withFrameNanos
                }
                if (lastEmittedNanos >= 0L) {
                    val dt = ((now - lastEmittedNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
                    obsidianDriftPhase.floatValue = (obsidianDriftPhase.floatValue + dt * 0.014f) % 1f
                }
                lastEmittedNanos = now
            }
        }
    }
    val reactiveAlbumColors = remember(obsidianMood) {
        AlbumThreeColors(obsidianMood.orb1Color, obsidianMood.orb2Color, obsidianMood.accent)
    }
    val auroraAlbumColors = if (wide) rememberAlbumThreeColors(songArt, obsidianMood.accent) else reactiveAlbumColors

    // The bottom row's buttons that open something over the player (Settings → Player → Buttons).
    val onButton: (com.prism.music.data.prefs.PlayerButton) -> Unit = { b ->
        when (b) {
            com.prism.music.data.prefs.PlayerButton.SLEEP -> showSleep = true
            com.prism.music.data.prefs.PlayerButton.OUTPUT -> showOutputs = true
            com.prism.music.data.prefs.PlayerButton.ADD_TO_PLAYLIST -> showPlaylists = true
            com.prism.music.data.prefs.PlayerButton.SHARE -> showShare = true
            com.prism.music.data.prefs.PlayerButton.SPEED -> showSpeed = true
            else -> {}
        }
    }

    val liveVideoQuality by com.prism.music.playback.YouTubeVideoRegistry.activeVideoMaxHeight.collectAsState()
    var showVideoQuality by remember { mutableStateOf(false) }
    var showVideoDetails by remember { mutableStateOf(false) }
    var showVideoSyncSheet by remember { mutableStateOf(false) }
    var showVideoCaptions by remember { mutableStateOf(false) }

    val activeVideoId = pc.player?.currentMediaItem?.videoModeId
        ?: c.versions.streamedOf(song.id)
        ?: song.id
    val videoInfo = com.prism.music.custom.CustomVideoDetails.rememberVideoInfo(
        videoId = activeVideoId,
        enabled = !song.isLocal && !song.isLive,
    )
    val chapters = videoInfo?.chapters.orEmpty()
    var chaptersSheetOpen by remember(activeVideoId) { mutableStateOf(false) }
    val sbEnabled = com.prism.music.custom.SponsorBlockManager.rememberEnabled()
    val sbActionMode = com.prism.music.custom.SponsorBlockManager.rememberActionMode()
    val sbSegments = com.prism.music.custom.SponsorBlockManager.rememberSegments(activeVideoId)
    var sbManuallySkippedUuids by remember(activeVideoId) { mutableStateOf<Set<String>>(emptySet()) }

    // The sheets that open over the player.
    val playerSheets = @Composable {
        if (showProviders) LyricsProviderSheet(lyricsState) { showProviders = false }
        if (showActions) PlayerOptionsSheet(
            song,
            // Something shows now; the menu itself adds the song's two switches, each kept after it was switched off
            // (owner, 2026-11-13: with only a video loop the row went with the loop, and there was no way back).
            hasCanvas = songCanvas != null,
            shownClip = canvas?.clip,
            statsShown = statsOpen,
            hasNext = hasNext,
            // What the player's hidden parts did (1.8.0): open the lyrics or the queue, the music video, the buttons.
            onOpenLyrics = { openLyrics() },
            onOpenQueue = { if (!queueOpen) toggleQueue() },
            videoMode = videoMode,
            videoAvailable = videoAvailable,
            onVideoMode = { pc.setVideoMode(it) },
            onButton = { onButton(it) },
            onOpenComments = if (commentsSupported) {
                {
                    lyricsOpen = false
                    queueOpen = false
                    statsOpen = false
                    showComments = true
                }
            } else null,
            isYouTubeOnly = isYouTubeOnly,
            onVideoQuality = { showVideoQuality = true },
            onVideoDetails = { showVideoDetails = true },
            onAudioSync = { showVideoSyncSheet = true },
            onVideoCaptions = { showVideoCaptions = true },
            onLyricsSource = { showProviders = true },
            onLyricsTiming = { showTiming = true },
            onRedownloadLyrics = { lyricsState.redownload() },
            onToggleStats = { toggleStats() },
            onSleepTimer = { showSleep = true },
            onSpeedPitch = { showSpeed = true },
            onCollapse = onCollapse,
            romanizable = hasForeignScript(lyricsState),
        ) { showActions = false }
        if (showSleep) SleepTimerDialog { showSleep = false }
        if (showTiming) LyricsTimingSheet { showTiming = false }
        if (showOutputs) {
            val profile by c.account.profile.collectAsState()
            val name = (profile?.name ?: settings.accountName).trim().split(" ").firstOrNull()?.takeIf { it.isNotBlank() }?.let { tr(R.string.s_phone, it) } ?: tr(R.string.this_phone)
            OutputPickerSheet(name) { showOutputs = false }
        }
        if (showPlaylists) com.prism.music.ui.components.PlaylistPicker(song) { showPlaylists = false }
        if (showShare) com.prism.music.ui.components.ShareSheet(song.shareTarget()) { showShare = false }
        if (showSpeed) SpeedPitchSheet(song) { showSpeed = false }
        if (showComments && wide && commentsSupported) com.prism.music.custom.YouTubeCommentsSheet(song.id, song.title) { showComments = false }
        if (showAnalysis) com.prism.music.custom.AiSongAnalysisSheet(song, lyricsState.lines) { showAnalysis = false }
        if (showLyricsSize) com.prism.music.custom.LyricsQuickSizeSheet { showLyricsSize = false }
        if (showVideoQuality) {
            val vid = pc.player?.currentMediaItem?.videoModeId ?: song.id
            val availableHeights = remember(vid) { c.streams.availableVideoHeights(vid) }
            com.prism.music.ui.components.VideoStreamQualitySheet(
                videoId = vid,
                currentOverride = liveVideoQuality,
                defaultMaxHeight = settings.videoMaxHeight,
                availableHeights = availableHeights,
                onPick = { h -> pc.setVideoQualityOverride(h) },
                onDismiss = { showVideoQuality = false },
            )
        }
        if (showVideoDetails) {
            val vid = pc.player?.currentMediaItem?.videoModeId ?: song.id
            com.prism.music.ui.screens.YouTubeVideoDescriptionSheet(
                videoId = vid,
                title = song.title,
                onDismiss = { showVideoDetails = false },
            )
        }
        if (showVideoSyncSheet) {
            com.prism.music.custom.AudioSyncCalibrationSheet { showVideoSyncSheet = false }
        }
        if (showVideoCaptions) {
            val vid = pc.player?.currentMediaItem?.videoModeId ?: song.id
            com.prism.music.ui.components.VideoCaptionSheet(
                videoId = vid,
                lyricsState = lyricsState,
                onDismiss = { showVideoCaptions = false },
            )
        }
        if (chaptersSheetOpen && chapters.size >= 2) {
            com.prism.music.custom.VideoChaptersSheet(
                songTitle = song.title,
                chapters = chapters,
                positionMs = position.value,
                onSelect = { ch -> pc.seekTo(ch.startMs) },
                onDismiss = { chaptersSheetOpen = false },
            )
        }
    }

    val dismissSheetShape = remember(screenPx) {
        com.prism.music.ui.theme.obsidian.DynamicRoundedCornerShape(0.dp, 12.dp) {
            (dismiss.value / (screenPx * 0.28f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (dismiss.value < 0.5f) {
                    val b = coords.boundsInRoot().bottom
                    if (b > 0f && kotlin.math.abs(b - playerRootBottomPx) > 0.5f) playerRootBottomPx = b
                }
            }
            .offset { IntOffset(0, dismiss.value.roundToInt()) }
            .graphicsLayer {
                val f = (dismiss.value / screenPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                scaleX = 1f - f * 0.06f; scaleY = 1f - f * 0.06f
                shape = dismissSheetShape; clip = dismiss.value > 0.5f
            }
            .background(PlayerFallbackBackdrop)
            // A touch or a key anywhere keeps the controls up over a full-screen canvas (seen on its way down, taken from nobody).
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    if (!canvasQuiet) canvasTouches.tryEmit(Unit)
                }
            }
            .onPreviewKeyEvent { canvasTouches.tryEmit(Unit); false },
    ) {
        // ------------------------------------------------ Backdrop
        val playerHaze = remember { HazeState() }
        val playerGlassOn = com.prism.music.custom.CustomLiquidGlass.shouldSampleBackdrop()
        val darkTheme = com.prism.music.ui.theme.LocalIsDark.current
        val backdropPaletteColors = remember(auroraAlbumColors) {
            listOf(auroraAlbumColors.c0, auroraAlbumColors.c1, auroraAlbumColors.c2)
        }
        val playerDarkBackdropStrength = remember(settings.player.background, settings.player.backdropShow, darkTheme, backdropPaletteColors) {
            com.prism.music.custom.CustomMoodEffects.computePlayerDarkBackdropStrength(
                background = settings.player.background,
                backdropShow = settings.player.backdropShow,
                isDarkTheme = darkTheme,
                albumColors = backdropPaletteColors,
            )
        }
        val playerBackdropLuminance = (1f - playerDarkBackdropStrength).coerceIn(0f, 1f)
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(0f)
                .then(
                    if (playerGlassOn) {
                        Modifier
                            .hazeSource(playerHaze)
                            .background(PlayerFallbackBackdrop)
                            .drawBehind {
                                @Suppress("UNUSED_VARIABLE")
                                val sync = com.prism.music.custom.CustomMoodEffects.playerBackdropTick.longValue
                            }
                    } else {
                        Modifier
                    },
                ),
        ) {
        // Single-pass Obsidian AGSL (API 33+) / tiled grain fallback backdrop using Muddy-Zone-safe mood palette + Titanium Moonlight achromatic fallback
        // Reads paletteProvider (750ms dimmer), driftPhase, resonance, and Play/Pause intensity (1.0 -> 0.65) strictly in Draw phase (0 recompositions)
        ObsidianBackdrop(
            palette = obsidianMood,
            driftPhase = { obsidianDriftPhase.floatValue },
            intensity = { backlightIntensityState.value },
            resonance = {
                val st = reactiveState
                if (st != null && !videoMode) {
                    @Suppress("UNUSED_VARIABLE") val tick = st.frameTick.longValue
                    (st.acousticResonance * st.smoothPresence()).coerceIn(0f, 1f)
                } else 0f
            },
            paletteProvider = obsidianMoodProvider,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val b = fullBlurState.value
                    if (b > 0.002f) drawRect(ObsidianColors.Canvas.copy(alpha = 0.36f * b))
                },
        )
        // Settings → Lyrics → Background (1.7.5): while the lyrics are open, their own background over the player's.
        val lyricsGround = settings.lyricsPageBackground()
        val lyricsGroundTState = animateFloatAsState(
            if (lyricsOpen && lyricsGround != com.prism.music.data.prefs.LyricsBackground.PLAYER) 1f else 0f,
            tween(modeDurationMs, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing),
            label = "lyricsGround",
        )
        val showLyricsGround by remember { androidx.compose.runtime.derivedStateOf { lyricsGroundTState.value > 0.002f } }
        if (showLyricsGround) LyricsBackdrop(
            lyricsGround, settings, songArt, blurImage, canvas, canvasSaved, isPlaying,
            Modifier.fillMaxSize().graphicsLayer { alpha = lyricsGroundTState.value }, hold = covered,
        )
        // Settings → Player → Background → "Animated cover fills the player" (1.7.4): the clip plays behind everything,
        // darkened under the type, and the cover itself shows the still picture (one clip playing, not two).
        if (canvasBehind) canvas?.takeIf { !collapsePastHalf }?.let { clip ->
            CanvasPlayer(
                clip, canvasSaved, isPlaying, Modifier.fillMaxSize(), hold = covered,
                // 1.8.8 (plan-mix §2.4): with a blend under way, the loop comes and goes with the sound.
                presentationAlpha = { (1f - 2f * p()).coerceIn(0f, 1f) * canvasBlendAlpha(blendState.value, song.id) },
                onCoverChanged = { canvasBehindShown = it },
            )
            // Darkened under the type: lighter while the controls are away, stronger under the lyrics and the queue.
            val video = clip.clip != null || clip.spotify
            Box(Modifier.fillMaxSize().testTag("canvasScrim").drawBehind {
                val s = canvasScrim(ctl(), fullBlurState.value, video)
                drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = s[0]), 0.5f to Color.Black.copy(alpha = s[1]), 1f to Color.Black.copy(alpha = s[2])))
            })
        }
        if (videoBehind && heroHeight > 0.dp && !collapsePastHalf) {
            MusicVideoSurface(
                Modifier.fillMaxWidth().height(heroHeight), fill = true, bottomFade = 0f,
                alpha = { (1f - 2f * p()).coerceIn(0f, 1f) },
            )
        }

        // ------------------------------------------------ Full-bleed banner (+ canvas)
        if (heroMode && heroHeight > 0.dp && !(collapsePastHalf && heroVisible() < 0.001f)) {
            // "Whole cover" (#175): the square cover isn't cropped to the banner's shape; it sits whole on a blurred,
            // cropped copy of itself that fills the rest.
            val fit = settings.view.bleedFit == com.prism.music.data.prefs.BleedFit.FIT
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(heroHeight)
                    .then(if (!(lyricsOpen || queueOpen || statsOpen)) with(CoverFlight) { Modifier.playerCover(cornerDp = 0.dp) } else Modifier)
                    .graphicsLayer {
                        val s = artScaleState.value
                        scaleX = s
                        scaleY = s
                        alpha = if (CoverFlight.flying) 0f else heroVisible() * (1f - canvasCover) * coverOverCanvas(canvasBehind, canvasBehindShown, p())
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height * (1f - heroFade), endY = size.height),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                    .obsidianHeroTopPinRim(
                        isHighLuminanceArtwork = rawObsidianMood.isHighLuminanceArtwork,
                        alphaProvider = {
                            if (CoverFlight.flying) 0f
                            else heroVisible() * (1f - canvasCover) * coverOverCanvas(canvasBehind, canvasBehindShown, p())
                        },
                    ),
            ) {
                // Prism's own software frost of the cover, so it's soft below Android 12 too.
                val frost = if (fit) com.prism.music.ui.components.rememberFrost(artUrl) else null
                if (frost != null) androidx.compose.foundation.Image(
                    frost.image, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().graphicsLayer { alpha = 0.8f },
                )
                // The last song's picture under the new one until it's in (#244).
                heroPicture?.takeIf { it != artRequest }?.let { last ->
                    AsyncImage(last, null, contentScale = if (fit) ContentScale.Fit else ContentScale.Crop, modifier = Modifier.matchParentSize())
                }
                AsyncImage(
                    artRequest, null, contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
                    onState = {
                        if (it is AsyncImagePainter.State.Success) { artLoaded = true; heroPicture = artRequest }
                        else if (it is AsyncImagePainter.State.Error) { artFailed = true; heroPicture = lastPictureWhile(heroPicture, newFailed = true) }
                    },
                    modifier = Modifier.matchParentSize(),
                )
            }
            if (!canvasBehind) canvas?.takeIf { !collapsePastHalf }?.let { clip ->
                CanvasPlayer(
                    clip, canvasSaved, isPlaying,
                    Modifier.fillMaxWidth().height(heroHeight),
                    bottomFade = heroFade,
                    presentationAlpha = { heroT.value * (1f - 2f * p()).coerceIn(0f, 1f) * canvasBlendAlpha(blendState.value, song.id) },
                    onCoverChanged = { canvasCover = it },
                )
            }
        }
        // 라이카 시네마 광학 물리(Optical Physics) 6종 대기 VFX 레이어 — 9단계 매트릭스(메인 100%, 전체 가사 50%, 통계·MV·대기열·시트>0.3f 즉시 정지) 320ms 연속 모핑
        val atmosphereAlphaState = animateFloatAsState(
            targetValue = visualMatrix.atmosphereAlphaScale,
            animationSpec = tween(morphDurationMs, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing),
            label = "atmosphereAlphaMorph",
        )
        val moodAlbumColors = remember(obsidianMood) {
            listOf(obsidianMood.orb1Color, obsidianMood.orb2Color, obsidianMood.accent)
        }
        if (!inkLight && !videoBehind && !settings.reduceMotion && !settings.performancePauses(com.prism.music.data.prefs.PerformancePart.VISUALIZER)) {
            com.prism.music.custom.MoodEffectOverlayLayer(
                song = song,
                lyricsLines = lyricsState.lines,
                isPlaying = isPlaying,
                // NOCT v3.0 9단계 매트릭스: 음원 메인(100%)·전체 가사(50%)만 활성, 통계·MV·대기열·전체화면·시트(>0.3f) 즉시 정지
                visible = visualMatrix.atmosphereEngineActive && !visualMatrix.sheetPaused,
                inkLight = inkLight,
                reduceMotion = settings.reduceMotion,
                visibility = { atmosphereAlphaState.value.coerceIn(0f, 1f) },
                lyricsLoading = lyricsState.loading,
                accentColor = obsidianMood.accent,
                obsidianPalette = obsidianMood,
                albumColors = moodAlbumColors,
                coverCenterYFraction = if (wide) 0.42f else 0.34f,
                bassSpeedMultiplier = 1.0f,
                bassWeightProvider = { 0f },
                bassBounceProvider = { reactiveState?.bassBounce ?: 0f },
                kickImpulseProvider = { reactiveState?.kickImpulse ?: 0f },
                rmsProvider = { reactiveState?.takeIf { mainHandlesAudio }?.let { maxOf(it.bassRmsSmooth, it.melodyHaloRms) } ?: auxVocalState?.rmsEnergy ?: 0f },
                midHighProvider = { reactiveState?.takeIf { mainHandlesAudio }?.frame?.midHighEnergy ?: auxVocalState?.vocalEnergy ?: 0f },
                emotionTracker = emotionTracker,
                darkBackdropStrength = 0.85f,
            )
        }
        // Status-bar scrim (none on the White background, whose status bar has dark icons)
        if (!inkLight) Box(Modifier.fillMaxWidth().height(statusTop + DISMISS_STRIP).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.32f), Color.Transparent))))
        // 밝은 앨범 커버나 강한 백라이트 공명에서도 하단 제목·시크바·컨트롤 가독성 유지 (일시정지 시 함께 부드럽게 페이드아웃)
        ReactiveControlLegibilityScrim(
            state = reactiveState,
            inkLight = inkLight,
            visibility = { if (wide) 1f else (1f - fullBlurState.value).coerceIn(0f, 1f) * (1f - 2f * p()).coerceIn(0f, 1f) },
        )
        }

        // NOCT v3.0 Mastering Horizon RTA v2 단일 호이스팅 레이어 (PlayerScaffold 루트 하단 1개 고정, 5개 뷰 320ms 연속 모핑, 리컴포지션 0회)
        MasteringHorizonRtaLayer(
            state = rtaState,
            visible = rtaVisible,
            albumTint = obsidianMood.accent,
            ghostPeakEnabled = rtaGhostPeakHold,
            maxHeightDp = rtaMaxHeightDp,
            heightScaleProvider = { rtaHeightScaleState.value },
            alphaScaleProvider = { rtaAlphaScaleState.value },
            dspCompareEnabled = rtaDspCompare,
            freqScaleEnabled = rtaFreqScale,
            freqScaleVisible = visualMatrix.showFreqScale,
            isPlaying = isPlaying,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(0.5f),
        )

        val dismissGesture = Modifier.pointerInput(Unit) {
            val dismissThresholdPx = 88.dp.toPx()
            detectVerticalDragGestures(
                onDragEnd = { if (dismiss.value > dismissThresholdPx) slideClosed() else scope.launch { dismiss.animateTo(0f, com.prism.music.ui.theme.obsidian.NoctMotion.playerModalSpring()) } },
                onDragCancel = { if (!closing) scope.launch { dismiss.animateTo(0f, com.prism.music.ui.theme.obsidian.NoctMotion.playerModalSpring()) } },
            ) { change, amount ->
                change.consume()
                if (!closing) scope.launch { dismiss.snapTo((dismiss.value + amount).coerceAtLeast(0f)) }
            }
        }
        // Settings → Player → Gestures (1.7.4): what a swipe, double tap or long press on the cover does. Read from the
        // settings as each gesture happens (the gesture handlers live as long as the player).
        fun runGesture(g: com.prism.music.data.prefs.PlayerGesture) {
            when (g) {
                com.prism.music.data.prefs.PlayerGesture.NEXT -> pc.next()
                com.prism.music.data.prefs.PlayerGesture.PREVIOUS -> pc.previous()
                com.prism.music.data.prefs.PlayerGesture.SEEK_BACK, com.prism.music.data.prefs.PlayerGesture.SEEK_AHEAD -> {
                    val ahead = g == com.prism.music.data.prefs.PlayerGesture.SEEK_AHEAD
                    pc.seekBy(if (ahead) 10_000L else -10_000L)
                    seekFlash = SeekFlash(ahead, if (seekFlash?.ahead == ahead) seekFlash!!.steps + 1 else 1, System.nanoTime(), 10)
                }
                com.prism.music.data.prefs.PlayerGesture.PLAY_PAUSE -> pc.togglePlay()
                com.prism.music.data.prefs.PlayerGesture.LIKE -> c.library.toggleLike(song)
                com.prism.music.data.prefs.PlayerGesture.QUEUE -> toggleQueue()
                com.prism.music.data.prefs.PlayerGesture.LYRICS -> if (lyricsOpen) closeLyrics() else openLyrics()
                com.prism.music.data.prefs.PlayerGesture.SLEEP -> showSleep = true
                com.prism.music.data.prefs.PlayerGesture.VIDEO -> if (videoAvailable || videoMode) pc.setVideoMode(!videoMode)
                com.prism.music.data.prefs.PlayerGesture.SING -> {}
                com.prism.music.data.prefs.PlayerGesture.MENU -> showActions = true
                com.prism.music.data.prefs.PlayerGesture.STOP -> { pc.stop(); slideClosed() }
                // OPEN is the mini player's; the player is open already.
                com.prism.music.data.prefs.PlayerGesture.SEEK_SIDES, com.prism.music.data.prefs.PlayerGesture.OPEN,
                com.prism.music.data.prefs.PlayerGesture.NONE -> {}
            }
        }
        // Drag on the sleeve: down closes the player, up does what's set (the queue comes in, by default).
        fun sleeveDrag(lyrics: Boolean, queue: Boolean, stats: Boolean) = Modifier.pointerInput(lyrics, queue, stats) {
            if (lyrics || stats) return@pointerInput
            val swipePx = 36.dp.toPx()
            val dismissThresholdPx = 88.dp.toPx()
            var total = 0f
            // With the queue open, pulling the header down closes the queue (#149), as swiping up brought it.
            if (queue) {
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { if (total > swipePx) { haptics.gestureEnd(); toggleQueue() } },
                ) { change, amount -> change.consume(); total += amount }
                return@pointerInput
            }
            detectVerticalDragGestures(
                onDragStart = { total = 0f },
                onDragEnd = {
                    if (dismiss.value > dismissThresholdPx) slideClosed()
                    else scope.launch {
                        val up = c.settings.current.gestures.coverSwipeUp
                        if (total < -swipePx && up != com.prism.music.data.prefs.PlayerGesture.NONE) { dismiss.snapTo(0f); haptics.gestureEnd(); runGesture(up) }
                        else dismiss.animateTo(0f, com.prism.music.ui.theme.obsidian.NoctMotion.playerModalSpring())
                    }
                },
                // An interrupted drag (a system gesture, a sheet opening) used to leave the player part-way down.
                onDragCancel = { if (!closing) scope.launch { dismiss.animateTo(0f, com.prism.music.ui.theme.obsidian.NoctMotion.playerModalSpring()) } },
            ) { change, amount ->
                change.consume()
                total += amount
                // Back above where it started: follow the finger back to the top rather than stopping short of it.
                if (!closing) scope.launch { dismiss.snapTo(total.coerceAtLeast(0f)) }
            }
        }
        val sleeveGesture = sleeveDrag(lyricsOpen, queueOpen, statsOpen)
        // Double-tap the cover: by default its left or right half seeks back or ahead (#79, as on YouTube Music); long
        // press: nothing unless one's set. A double tap set to nothing leaves single taps instant.
        val seekStep = settings.doubleTapSeekSeconds
        val doubleTap = settings.gestures.coverDoubleTap.takeUnless { it == com.prism.music.data.prefs.PlayerGesture.SEEK_SIDES && seekStep <= 0 }
            ?: com.prism.music.data.prefs.PlayerGesture.NONE
        val longPress = settings.gestures.coverLongPress
        val tapForDeck = deckOnTap
        fun tapsAndHolds(panelOpen: Boolean, tapShowsDeck: Boolean) = Modifier.pointerInput(panelOpen, seekStep, doubleTap, longPress, tapShowsDeck) {
            if (panelOpen) return@pointerInput
            if (doubleTap == com.prism.music.data.prefs.PlayerGesture.NONE && longPress == com.prism.music.data.prefs.PlayerGesture.NONE && !tapShowsDeck) return@pointerInput
            detectTapGestures(
                onTap = if (!tapShowsDeck) null else { _ -> coverDeck = !coverDeck },
                onDoubleTap = if (doubleTap == com.prism.music.data.prefs.PlayerGesture.NONE) null else { at ->
                    haptics.gestureEnd()
                    if (doubleTap == com.prism.music.data.prefs.PlayerGesture.SEEK_SIDES) {
                        val ahead = at.x > size.width / 2
                        pc.seekBy(if (ahead) seekStep * 1000L else -seekStep * 1000L)
                        // Taps in a row add up on the label, as YouTube's does.
                        seekFlash = SeekFlash(ahead, if (seekFlash?.ahead == ahead) seekFlash!!.steps + 1 else 1, System.nanoTime(), seekStep)
                    } else runGesture(doubleTap)
                },
                onLongPress = if (longPress == com.prism.music.data.prefs.PlayerGesture.NONE) null else { _ -> haptics.click(); runGesture(longPress) },
            )
        }
        val doubleTapSeek = tapsAndHolds(lyricsOpen || queueOpen || statsOpen, tapForDeck)
        fun sideSwipe(panelOpen: Boolean) = Modifier.sideSwipeGesture(
            enabled = !panelOpen,
            gesture = { toLeft -> c.settings.current.gestures.let { if (toLeft) it.coverSwipeLeft else it.coverSwipeRight } },
            onFollow = { x -> scope.launch { swipe.snapTo(x * 0.35f) } },
            onThreshold = { haptics.threshold() },
            onRelease = { scope.launch { swipe.animateTo(0f, com.prism.music.ui.theme.obsidian.NoctMotion.weightedSpring()) } },
        ) { g -> haptics.gestureEnd(); runGesture(g) }
        val skipGesture = sideSwipe(lyricsOpen || queueOpen || statsOpen)
        // #551: over the lyrics, the song's title row (with the small cover) takes the cover's sideways swipe, so
        // next and previous are a swipe away there too. The lyrics' own list is below it and keeps its scrolling.
        val titleSwipe = sideSwipe(panelOpen = !(lyricsOpen && !queueOpen && !statsOpen))

        androidx.compose.runtime.CompositionLocalProvider(
            com.prism.music.custom.LocalExtendedHazeState provides (if (playerGlassOn) playerHaze else null),
            LocalRtaOpticalHaloEnabled provides (!inkLight),
        ) {
        if (wide) Box(Modifier.fillMaxSize().zIndex(1f)) { WidePlayerContent(
            song, isPlaying, buffering, position, hasNext, hasPrevious, videoMode, videoAvailable, lyricsState, covered,
            canvas, canvasSaved, artRequest, volume,
            pane = when { queueOpen -> PlayerPane.QUEUE; statsOpen -> PlayerPane.STATS; else -> PlayerPane.LYRICS },
            onPane = { p ->
                // The lyrics are the wide player's resting pane; the flags only say when another one is picked.
                lyricsOpen = false
                queueOpen = p == PlayerPane.QUEUE
                statsOpen = p == PlayerPane.STATS
            },
            dismissGesture = dismissGesture,
            onMore = { showActions = true },
            onLyricsSource = { showProviders = true },
            onCollapse = onCollapse,
            onButton = onButton,
            onComments = { showComments = !showComments },
            commentsOpen = showComments,
            commentsSupported = commentsSupported,
            onAnalyze = { showAnalysis = true },
            onLyricsSize = { showLyricsSize = true },
            reactiveState = reactiveState,
            reactiveStyle = vizStyle,
            reactiveAccent = reactiveAccent,
            reactiveAlbumTint = reactiveAlbumColors.c0,
            backdropLuminance = playerBackdropLuminance,
            vocalEnergy = vocalEnergyReader,
            driftPhase = { obsidianDriftPhase.floatValue },
            isYouTubeOnly = isYouTubeOnly,
        ) } else
        Column(
            Modifier
                .fillMaxSize()
                .zIndex(1f)
                .windowInsetsPadding(statusBarRoom())
                .navigationBarsPadding()
                .then(skipGesture),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ------------------------------------------------ Handle + caption
            val handleCoverAlpha by animateFloatAsState(if (covered || showLyricsSize) 0f else 1f, tween(160), label = "handleCover")
            Box(Modifier.fillMaxWidth().height(DISMISS_STRIP).then(dismissGesture).graphicsLayer { alpha = ctl() * handleCoverAlpha }.inked()) {
                // Settings → Player → Show on the player → Handle at the top (Reddit, 1.7.9.1): off, the strip still
                // takes the swipe down.
                if (settings.player.handle) {
                    Box(
                        Modifier.align(Alignment.TopCenter).testTag("playerHandle")
                            .offset { IntOffset(0, lerp(10.dp, (DISMISS_STRIP - 5.dp) / 2, p()).roundToPx()) }
                            .clickable(onClickLabel = tr(R.string.close), role = androidx.compose.ui.semantics.Role.Button, onClick = { slideClosed() })
                            .size(width = 32.dp, height = 2.5.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(Color.White.copy(alpha = 0.25f)),
                    )
                }
            }

            val stripTopGapDp = com.prism.music.custom.CustomSettings.rememberStripTopGap().dp
            val effectiveStripTopGap = if (settings.lyrics.onPlayer) noctStripTopPadding(stripTopGapDp) else if (roomyCover) 12.dp else 18.dp
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = PLAYER_GUTTER), horizontalAlignment = Alignment.CenterHorizontally) {
                BoxWithConstraints(
                    Modifier.weight(1f).fillMaxWidth()
                        // #276: a swipe down anywhere round the cover closes the player, not only on the cover and the strip
                        // at the top (the Cover and Minimal layouts leave room above the cover that took nothing). What's
                        // on it (the cover, the title's buttons) takes its own drags first.
                        .then(if (lyricsOpen || queueOpen || statsOpen) Modifier else dismissGesture)
                        .testTag("playerArtBox")
                        .padding(
                            top = ART_BOX_TOP_PAD,
                            bottom = effectiveStripTopGap,
                        ),
                ) {
                    // NOCT Optical Column Alignment: keep album artwork strictly flush with the Title row & Seekbar
                    // horizontal bounds (PLAYER_GUTTER) so CoverFlight, title, mini-lyrics, and scrubber share one edge.
                    val extra = if (layout == com.prism.music.data.prefs.PlayerLayout.COVER) {
                        maxOf(settings.coverSize.extra, com.prism.music.data.prefs.CoverSize.LARGE.extra)
                    } else {
                        NOCT_GALLERY_ART_EXTRA_DP.value
                    }
                    val fullWidth = false
                    // The title and the artist under the cover, and the room they take (#464: more than HEADER_HEIGHT
                    // in a tall font or a large text size, so the artist line isn't squeezed and cut off).
                    val shownSong = com.prism.music.data.SongVersions.shownOf(song)
                    val titleStyle = playerTitleStyle(MaterialTheme.typography, settings)
                    val artistStyle = playerArtistStyle(MaterialTheme.typography, settings)
                    val titleTransEnabled = com.prism.music.custom.CustomSettings.rememberTitleTranslationEnabled()
                    val titleTransScale = com.prism.music.custom.CustomSettings.rememberTitleTranslationScale()
                    val effectiveSubStyle = if (titleTransEnabled) {
                        val transFontVal = 14f * titleTransScale
                        val maxFont = maxOf(artistStyle.fontSize.value, transFontVal).sp
                        val maxLine = maxOf(artistStyle.lineHeight.value, transFontVal * 1.32f).sp
                        artistStyle.copy(fontSize = maxFont, lineHeight = maxLine)
                    } else artistStyle
                    val headerHeight = playerHeaderHeight(shownSong.title, titleStyle, shownSong.artistText, effectiveSubStyle) + 4.dp
                    val (artWidth, fullArt) = coverBox(maxWidth, maxHeight, extra.dp, fullWidth, titleRoom = ART_TITLE_GAP + headerHeight)
                    // Optical 57:43 golden-ratio balance: keep art + title grounded so no awkward void opens
                    // beneath the title while mini lyrics anchor gracefully toward the seekbar group.
                    val slack = (maxHeight - fullArt - ART_TITLE_GAP - headerHeight).coerceAtLeast(0.dp)
                    val stripGapDelta = stripTopGapDp.value - com.prism.music.custom.CustomSettings.DEFAULT_STRIP_TOP_GAP
                    val topFraction = if (settings.lyrics.onPlayer && !bleedRoomy) (0.65f - (stripGapDelta / 24f) * 0.16f).coerceIn(0.48f, 0.72f) else 0.5f
                    val groupTop = slack * topFraction
                    // #293: the title sits right above the controls, and the picture runs down to it.
                    val titleDrop = if (bleedRoomy) slack - groupTop else minOf(slack - groupTop, TITLE_DROP_MAX)
                    val bannerBottom = statusTop + DISMISS_STRIP + ART_BOX_TOP_PAD + groupTop + fullArt + ART_TITLE_GAP / 2 +
                        if (bleedRoomy) titleDrop + ART_TITLE_GAP / 2 else 0.dp
                    if (!lyricsOpen && !queueOpen && !statsOpen && bannerBottom != heroHeight) SideEffect { heroHeight = bannerBottom }
                    val sleeveMaxWidth = maxWidth
                    val computedCommentsDockTop = when {
                        lyricsOpen || queueOpen || statsOpen -> statusTop + DISMISS_STRIP + THUMB_SIZE + 22.dp
                        videoBehind -> bannerBottom + 4.dp
                        videoMode && !videoFill -> {
                            val rawRatio = pc.videoAspectRatio.value
                            val dynRatio = com.prism.music.playback.clampPortraitVideoAspectRatio(rawRatio)
                            val videoSlotHeight = fullArt + ART_TITLE_GAP / 2
                            val fullBleedWidth = (sleeveMaxWidth + PLAYER_GUTTER * 2).coerceAtLeast(160.dp)
                            val videoDynHeight = (fullBleedWidth / dynRatio)
                                .coerceAtMost(videoSlotHeight)
                            val centeredBottom = (videoSlotHeight + videoDynHeight) / 2f
                            statusTop + DISMISS_STRIP + ART_BOX_TOP_PAD + groupTop + centeredBottom + 6.dp
                        }
                        videoMode -> statusTop + DISMISS_STRIP + ART_BOX_TOP_PAD + groupTop + fullArt + ART_TITLE_GAP / 2 + 6.dp
                        heroMode -> bannerBottom + 4.dp
                        else -> statusTop + DISMISS_STRIP + ART_BOX_TOP_PAD + groupTop + fullArt + 10.dp
                    }
                    if (computedCommentsDockTop != commentsDockTopDp) SideEffect { commentsDockTopDp = computedCommentsDockTop }
                    fun artSize(): Dp = lerp(fullArt, THUMB_SIZE, p())
                    fun artWidthNow(): Dp = lerp(artWidth, THUMB_SIZE, p())
                    fun artTop(): Dp = lerp(groupTop, 0.dp, p())
                    fun artStart(): Dp = lerp((maxWidth - artWidth) / 2, 0.dp, p())
                    fun titleTop(): Dp = lerp(groupTop + fullArt + ART_TITLE_GAP + titleDrop, 0.dp, p())
                    fun titleStart(): Dp = lerp(0.dp, THUMB_SIZE + 12.dp, p())

                    // ---- NOCT v2.1 §4.3 Cinema Video Frame: 0.dp sharp corners, edge-to-edge full-bleed inside fixed media stage
                    //      (9:16 vertical videos stay bounded by videoSlotHeight with #09090B obsidian pillarboxing).
                    if (videoMode && !collapsePastHalf) {
                        val rawVideoRatio by pc.videoAspectRatio.collectAsState()
                        val portraitVideoRatio = com.prism.music.playback.clampPortraitVideoAspectRatio(rawVideoRatio)
                        val videoShape = androidx.compose.ui.graphics.RectangleShape
                        val (_, chipsShown) = resolveVideoOverlayVisibility(
                            controlsHide = settings.view.videoControlsHide,
                            buttonsHide = settings.view.videoButtonsHide,
                            videoMode = videoMode,
                            isPlaying = isPlaying,
                            deckRevealed = coverDeck,
                            chipsToggled = videoChips,
                        )
                        val chipsAlpha by animateFloatAsState(
                            targetValue = if (chipsShown) 1f else 0f,
                            animationSpec = tween(
                                durationMillis = if (chipsShown) 220 else 320,
                                easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing,
                            ),
                            label = "videoChips",
                        )
                        val renderOverlayChips: @Composable (Modifier) -> Unit = { chipsModifier ->
                            if (chipsShown || chipsAlpha > 0.01f) {
                                Row(
                                    chipsModifier
                                        .graphicsLayer { alpha = chipsAlpha }
                                        .then(z1VideoOverlayBarModifier())
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("videoChips"),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val mvInteraction = remember { MutableInteractionSource() }
                                    Box(
                                        modifier = Modifier
                                            .testTag("video_overlay_mv_toggle")
                                            .minimumInteractiveComponentSize()
                                            .height(36.dp)
                                            .then(
                                                if (!isYouTubeOnly) {
                                                    Modifier
                                                        .noctGhostAffordance(interactionSource = mvInteraction)
                                                        .clickable(
                                                            interactionSource = mvInteraction,
                                                            indication = null,
                                                            onClickLabel = tr(R.string.song),
                                                        ) {
                                                            if (chipsShown) {
                                                                videoChipsTick++
                                                                pc.setVideoMode(false)
                                                            }
                                                        }
                                                } else Modifier,
                                            )
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "MV",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                letterSpacing = 0.6.sp,
                                            ),
                                            color = ObsidianColors.PureWhite,
                                            maxLines = 1,
                                        )
                                    }
                                    Box(
                                        Modifier
                                            .size(width = 0.5.dp, height = 16.dp)
                                            .background(Color.White.copy(alpha = 0.16f)),
                                    )
                                    VideoChip(if (videoFill) VideoFitArrowsIcon else VideoFillArrowsIcon, if (videoFill) tr(R.string.fit_video) else tr(R.string.fill)) {
                                        if (chipsShown) { videoChipsTick++; videoFill = !videoFill }
                                    }
                                    if (activity != null) VideoChip(PrismIcons.PictureInPicture, tr(R.string.picture_in_picture)) {
                                        if (chipsShown) {
                                            videoChipsTick++
                                            if (!activity.enterPip()) com.prism.music.ui.components.NoctToast.show(
                                                context, tr(R.string.picture_in_picture_is_off_for),
                                            )
                                        }
                                    }
                                    VideoChip(PrismIcons.Fullscreen, tr(R.string.full_screen)) {
                                        if (chipsShown) { videoChipsTick++; fullscreenVideo = true }
                                    }
                                }
                            }
                        }
                        val videoSlotHeight = fullArt + ART_TITLE_GAP / 2
                        val fullBleedVideoWidth = (sleeveMaxWidth + PLAYER_GUTTER * 2).coerceAtLeast(160.dp)
                        val fittedVideoWidth = minOf(fullBleedVideoWidth, videoSlotHeight * portraitVideoRatio)
                        val fittedVideoHeight = (fittedVideoWidth / portraitVideoRatio).coerceAtMost(videoSlotHeight)
                        Box(
                            Modifier
                                .offset { IntOffset(0, artTop().roundToPx()) }
                                .requiredWidth(fullBleedVideoWidth)
                                .height(videoSlotHeight)
                                .graphicsLayer {
                                    clip = false
                                    alpha = 1f - 2f * p()
                                }
                                .then(sleeveGesture)
                                // Tap the vertical MV area to reveal or hide video controls & overlay chips per VideoControls mode.
                                .pointerInput(videoHidesDeck, videoHidesButtons) {
                                    detectTapGestures(onTap = {
                                        if (videoHidesDeck) {
                                            val next = !coverDeck
                                            coverDeck = next
                                            if (videoHidesButtons) {
                                                videoChips = next
                                                if (next) videoChipsTick++
                                            }
                                        } else {
                                            val next = !videoChips
                                            videoChips = next
                                            if (next) videoChipsTick++
                                        }
                                    })
                                },
                        ) {
                            if (!videoBehind) {
                                val videoBreathPhase = rememberObsidianVideoBreathPhase()
                                // 0.dp sharp full-bleed cinema frame inside Fixed Media Stage;
                                // upper/lower theater cove lighting spills behind top & bottom edges.
                                val frameModifier = if (videoFill) {
                                    Modifier.fillMaxSize()
                                } else {
                                    Modifier
                                        .align(Alignment.Center)
                                        .size(width = fittedVideoWidth, height = fittedVideoHeight)
                                }
                                Box(frameModifier) {
                                    // Phase-skipping 2-Orb cove lighting spreading softly behind the top & bottom edges
                                    ObsidianVideoBreathingGlow(
                                        palette = obsidianMood,
                                        breathPhase = { videoBreathPhase.value },
                                        modifier = Modifier.matchParentSize(),
                                    )
                                    Box(
                                        Modifier
                                            .matchParentSize()
                                            .clip(videoShape)
                                            .background(ObsidianColors.Canvas),
                                    ) {
                                        MusicVideoSurface(
                                            modifier = Modifier.fillMaxSize(),
                                            fill = videoFill,
                                            bottomFade = 0f,
                                        )
                                    }
                                    // Circular overlay buttons strictly anchored inside the sharp video frame's bottom-right safe padding (12.dp)
                                    renderOverlayChips(
                                        Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(end = 12.dp, bottom = 12.dp),
                                    )
                                }
                            } else {
                                renderOverlayChips(
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(end = 12.dp, bottom = 12.dp),
                                )
                            }
                        }
                    }

                    // ---- The sleeve (collapses to a header thumbnail)
                    // #464: a play / pause tapped on the small cover over the lyrics shows its sign on it for a moment.
                    var playFlash by remember { mutableStateOf<PlayFlash?>(null) }
                    val coverReactiveVis: () -> Float = { if (heroMode || videoMode || canvasBehind) 0f else (1f - 2f * p()).coerceIn(0f, 1f) }
                    val trackArtSlidePx = with(LocalDensity.current) { NoctMotionPhysics.TRACK_ART_SLIDE_DP.toPx() }
                    val trackTextRisePx = with(LocalDensity.current) { NoctMotionPhysics.TRACK_TEXT_RISE_DP.toPx() }
                    Box(
                        Modifier
                            .offset { IntOffset(artStart().roundToPx(), artTop().roundToPx()) }
                            .measuredBox(::artWidthNow, ::artSize)
                            .then(if (!videoMode) sleeveGesture.then(doubleTapSeek) else Modifier)
                            .reactiveCoverLayer(
                                state = if (heroMode || videoMode || canvasBehind) null else reactiveState,
                                style = vizStyle,
                                baseScale = {
                                    val pauseScale = artScaleState.value
                                    val beat1T = trackArtProgress.value
                                    val trackScale = NoctMotionPhysics.TRACK_ART_START_SCALE + (1f - NoctMotionPhysics.TRACK_ART_START_SCALE) * beat1T
                                    (pauseScale + (1f - pauseScale) * p()) * (trackScale + (1f - trackScale) * p())
                                },
                                baseTranslationX = {
                                    val slide = (1f - trackArtProgress.value) * trackArtSlidePx * trackSlideDir.floatValue
                                    (swipe.value + slide) * (1f - p())
                                },
                                // Over a full-screen canvas the cover isn't seen: the picture has its place.
                                baseAlpha = {
                                    val beat1Alpha = 0.78f + 0.22f * trackArtProgress.value
                                    ctl() * coverOverCanvas(canvasBehind, canvasBehindShown, p()) * beat1Alpha
                                },
                                visibility = coverReactiveVis,
                            )
                            .smallCoverTaps(
                                lyricsOpen, queueOpen || statsOpen, settings.behavior.lyricsCoverPlays, isPlaying,
                                onPlayPause = { playFlash = playFlashAfterTap(isPlaying); pc.togglePlay() },
                                onClose = { queueOpen = false; statsOpen = false; closeLyrics() },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        // A hidden cover (What's on the player, 1.8.0) isn't drawn at all until it shrinks into the header:
                        // no animated cover decoding, no record or tape turning, no blend or ring around nothing.
                        val coverAway = !settings.drawsCover(collapsePastHalf)
                        // 앨범 아트 뒤편(Backlight) 확산광 — NOCT v2.1 어쿠스틱 백라이트 공명 (추가 도형 0px, Recomposition 0회)
                        if (!collapsePastHalf && !heroMode && !coverAway && !canvasBehind && !videoMode) {
                            ObsidianArtworkBacklightGlow(
                                primaryColor = obsidianMood.orb1Color,
                                secondaryColor = obsidianMood.orb2Color,
                                resonanceProvider = {
                                    val st = reactiveState
                                    if (st != null) {
                                        @Suppress("UNUSED_VARIABLE") val tick = st.frameTick.longValue
                                        (st.acousticResonance * st.smoothPresence()).coerceIn(0f, 1f)
                                    } else 0f
                                },
                                breathProvider = { obsidianDriftPhase.floatValue },
                                visibilityProvider = {
                                    val dimmer = backlightIntensityState.value.coerceIn(0f, 1f)
                                    coverReactiveVis() * (dimmer * dimmer * dimmer)
                                },
                                modifier = Modifier.matchParentSize(),
                            )
                        }
                        // The cover flying in from the mini player lands here (#199): where it is, and unseen until then.
                        // #562: nor over a canvas that is up (it is what shows there), unless the cover is already on its way.
                        // Also exclude coverAway (lyrics/queue/stats open) so closing from a panel fades cleanly without cover-size jumps.
                        val flightTarget = !coverAway && !heroMode && !videoMode && !(canvasUp && !CoverFlight.flying)
                        // #223: nothing to fly back from when it isn't this cover that's showing (preserve heroMode when cover is visible).
                        LaunchedEffect(flightTarget, heroMode, coverAway) {
                            if (coverAway || (!flightTarget && !heroMode)) CoverFlight.player = null
                        }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .then(if (flightTarget) with(CoverFlight) { Modifier.playerCover(cornerDp = artCorners) } else Modifier)
                                .graphicsLayer {
                                    alpha = when {
                                        CoverFlight.flying -> 0f
                                        videoMode -> (2f * p() - 1f).coerceIn(0f, 1f)
                                        heroMode && (artLoaded || heroPicture != null) -> 1f - heroVisible()
                                        // Hidden (1.8.0): it shows only as it shrinks into the header.
                                        !settings.shows(PlayerPart.COVER) -> p()
                                        else -> 1f
                                    }
                                }
                                // NOCT 3/5 + 4/5 3D Gallery Lighting: deep ambient LP sleeve shadow (#000000 @ 0.65f, blur 36dp, offsetY 16dp)
                                // dynamically contracting on Pause via Draw-phase intensityProvider (0 recompositions) + 0.5dp top pin-spotlight rim.
                                .then(
                                    if (artLoaded) Modifier.obsidianDropShadow(
                                        shape = artShape,
                                        color = Color(0xFF000000).copy(alpha = com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_ALPHA),
                                        blurRadius = com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_BLUR,
                                        offsetY = com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_OFFSET_Y,
                                        intensityProvider = { shadowIntensityState.value },
                                    ) else Modifier,
                                )
                                .obsidianArtworkTopRim(
                                    shape = artShape,
                                    isHighLuminanceArtwork = rawObsidianMood.isHighLuminanceArtwork,
                                )
                                .clip(artShape)
                                .background(ObsidianColors.SurfaceLevel1),
                            contentAlignment = Alignment.Center,
                        ) {
                            // A file on the phone with no artwork gets a cover of its own rather than a bare note.
                            if (!artLoaded) {
                                if (song.isLocal) com.prism.music.ui.components.LocalCoverFill(song)
                                else Icon(PrismIcons.Song, null, tint = Color.White.copy(alpha = 0.35f), modifier = Modifier.size(40.dp))
                            }
                            AsyncImage(
                                artRequest, null, contentScale = ContentScale.Crop,
                                onState = { if (it is AsyncImagePainter.State.Success) artLoaded = true },
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (!videoMode && !coverAway) BlendingCover(song.id, Modifier.fillMaxSize())
                            if (!heroMode && !videoMode && !canvasBehind && !coverAway) canvas?.takeIf { !collapsePastHalf }?.let { clip ->
                                CanvasPlayer(clip, canvasSaved, isPlaying, Modifier.fillMaxSize(), presentationAlpha = { canvasBlendAlpha(blendState.value, song.id) }, onCoverChanged = { canvasCover = it })
                            }
                        }
                        seekFlash?.takeIf { !collapsePastHalf }?.let { f ->
                            SeekLabel(f, Modifier.align(if (f.ahead) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 18.dp))
                        }
                        playFlash?.let { flash ->
                            LaunchedEffect(flash) { delay(700); playFlash = null }
                            PlayFlashSign(flash, artShape, Modifier.matchParentSize())
                        }
                    }

                    val commentsTitleAlpha by animateFloatAsState(
                        if (showComments && !wide) 0f else 1f,
                        tween(180),
                        label = "commentsTitleAlpha",
                    )

                    var headerTextHeightPx by remember { mutableIntStateOf(0) }
                    var utilityPillHeightPx by remember { mutableIntStateOf(0) }

                    // ---- Credits: title, artist, like, menu
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(0, (titleTop() - lerp(0.dp, (headerHeight - THUMB_SIZE) / 2, p())).roundToPx()) }
                            .layout { measurable, constraints ->
                                val start = titleStart().roundToPx()
                                val placeable = measurable.measure(constraints.offsetConstraints(horizontal = -start))
                                layout(constraints.constrainWidth(placeable.width + start), constraints.constrainHeight(placeable.height)) {
                                    placeable.placeRelative(start, 0)
                                }
                            }
                            .height(headerHeight)
                            .graphicsLayer {
                                val textT = trackTextProgress.value
                                translationY = keptDrop() + (1f - textT) * trackTextRisePx
                                alpha = commentsTitleAlpha * textT
                            }
                            .then(sleeveGesture)
                            .then(titleSwipe)
                            .testTag("playerTitleRow")
                            // #320: dark over the White background.
                            .inked(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Settings → Player → Title (1.7.4): centred titles sit in the middle of the screen (a space as wide
                        // as the buttons on the right balances them), until the cover shrinks into the header.
                        val centred = false
                        // Add to playlist picked for the buttons row: one +/✓ is enough while that row is on screen.
                        val addPlaylistBelow = com.prism.music.data.prefs.PlayerButton.ADD_TO_PLAYLIST in settings.player.buttons &&
                            settings.shows(PlayerPart.BUTTONS) &&
                            layout != com.prism.music.data.prefs.PlayerLayout.MINIMAL && layout != com.prism.music.data.prefs.PlayerLayout.COVER &&
                            !lyricsOpen && !queueOpen && !statsOpen
                        if (centred) Spacer(Modifier.width(if (addPlaylistBelow) TITLE_BUTTONS_WIDTH - LIKE_GLYPH_ROOM else TITLE_BUTTONS_WIDTH))
                        val coverExpanded by remember { androidx.compose.runtime.derivedStateOf { collapse.value < 0.01f } }
                        val scrolls = playerTitleScrolls(coverExpanded, covered, settings.player.titleScroll, isPlaying)
                        // "Cover and title blend too" (1.8.8): the song before's title and artist fade out over the new ones.
                        val activeChapIdx by remember(chapters) {
                            derivedStateOf {
                                if (chapters.size < 2) -1
                                else com.prism.music.custom.CustomVideoDetails.activeChapterIndex(chapters, position.value)
                            }
                        }
                        val activeChap = if (!collapsePastHalf) chapters.getOrNull(activeChapIdx) else null
                        val titleFrom = blendingFrom(song.id)
                        TitleBlend(
                            titleFrom?.second, centred,
                            Modifier.weight(1f).onSizeChanged { headerTextHeightPx = it.height }.graphicsLayer {
                                val s = 1f - 0.2f * p()
                                scaleX = s; scaleY = s
                                transformOrigin = TransformOrigin(if (centred) 0.5f else 0f, 0.5f)
                            },
                            old = {
                                val before = com.prism.music.data.SongVersions.shownOf(titleFrom!!.first)
                                val cleanedBeforeTitle = remember(before.title) {
                                    com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.format(
                                        before.title,
                                        primaryColor = ObsidianColors.TextPrimary,
                                        dimColor = ObsidianColors.TextMetaOnL0,
                                    )
                                }
                                if (inHeader(PlayerPart.TITLE)) PlayerMarquee(cleanedBeforeTitle, titleStyle, ObsidianColors.TextPrimary, false, Modifier.fillMaxWidth())
                                if (inHeader(PlayerPart.ARTIST)) {
                                    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        PlayerMarquee(before.artistText, artistStyle.copy(textAlign = TextAlign.Start), Color.White.copy(alpha = 0.6f), false, Modifier.weight(1f))
                                    }
                                }
                            },
                        ) {
                            // With the ⋯ button hidden (1.8.0), a long press on the title or the artist opens the menu.
                            val menuHeld: (() -> Unit)? = if (settings.shows(PlayerPart.MENU)) null else ({ showActions = true })
                            // #328: the title, artists and album of the version picked to play in its place, if any.
                            @Suppress("NAME_SHADOWING") val song = com.prism.music.data.SongVersions.shownOf(song)
                            val cleanedTitle = remember(song.title) {
                                com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.format(
                                    song.title,
                                    primaryColor = ObsidianColors.TextPrimary,
                                    dimColor = ObsidianColors.TextMetaOnL0,
                                )
                            }
                            if (inHeader(PlayerPart.TITLE)) PlayerMarquee(
                                // The title leads, the artist under it a size smaller (#41). Spectrum: large and light.
                                cleanedTitle,
                                com.prism.music.custom.CustomScriptLocale.applyScriptLocale(titleStyle, song.title),
                                ObsidianColors.TextPrimary,
                                scrolls,
                                Modifier
                                    .fillMaxWidth()
                                    .testTag("playerTitle")
                                    .combinedClickable(enabled = song.album?.id != null || menuHeld != null, onLongClick = menuHeld) {
                                        song.album?.id?.let { onCollapse(); nav.go(Routes.album(it)) }
                                    },
                            )
                            val translatedTitle = com.prism.music.custom.CustomTitleTranslator.rememberTranslatedTitle(song)
                            // With more than one artist, the name asks which one to open (#42).
                            // Artists YouTube names without a link open by name (#78).
                            val linked = com.prism.music.ui.components.openableArtists(song)
                            var pickArtist by remember(song.id) { mutableStateOf(false) }
                            val showTranslatedLine = inHeader(PlayerPart.TITLE) && !translatedTitle.isNullOrBlank()
                            val showArtistOrTrans = showTranslatedLine || inHeader(PlayerPart.ARTIST)
                            if (showArtistOrTrans || activeChap != null) {
                                val transSize = (14f * titleTransScale).sp
                                val pairedArtistSize = minOf(artistStyle.fontSize.value, 15f).sp
                                val artistRowClickable = inHeader(PlayerPart.ARTIST) && (linked.isNotEmpty() || menuHeld != null)
                                val onArtistRowClick: () -> Unit = {
                                    if (linked.size > 1) pickArtist = true
                                    else linked.firstOrNull()?.let { onCollapse(); nav.go(Routes.artist(it)) }
                                }
                                val showArtistText = inHeader(PlayerPart.ARTIST) && song.artistText.isNotBlank()
                                val artistMaxWidth = if (collapsePastHalf) 108.dp else 152.dp
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (showArtistOrTrans) {
                                        Box(
                                            Modifier
                                                .then(if (activeChap != null) Modifier.weight(1f, fill = false) else Modifier.fillMaxWidth())
                                                .clip(RoundedCornerShape(4.dp))
                                                .then(
                                                    if (inHeader(PlayerPart.ARTIST)) {
                                                        Modifier
                                                            .testTag("playerArtist")
                                                            .combinedClickable(
                                                                enabled = artistRowClickable,
                                                                onLongClick = menuHeld,
                                                                onClick = onArtistRowClick,
                                                            )
                                                    } else Modifier,
                                                )
                                                .padding(top = 2.dp, bottom = 2.dp),
                                        ) {
                                            val combinedLine = if (showArtistText && showTranslatedLine) {
                                                val artistLine = artistLinkText(song.artistText, linked, settings.view.artistLinks) { a -> onCollapse(); nav.go(Routes.artist(a)) }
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
                                                artistLinkText(song.artistText, linked, settings.view.artistLinks) { a -> onCollapse(); nav.go(Routes.artist(a)) }
                                            } else {
                                                com.prism.music.ui.theme.obsidian.buildSongSubtitleAnnotatedString(
                                                    translatedTitle = translatedTitle,
                                                    baseColor = Color.White,
                                                )
                                            }
                                            PlayerMarquee(
                                                combinedLine,
                                                if (showTranslatedLine) {
                                                    MaterialTheme.typography.bodyMedium.copy(
                                                        fontSize = transSize,
                                                        lineHeight = transSize * 1.28f,
                                                        textAlign = TextAlign.Start,
                                                    )
                                                } else {
                                                    artistStyle.copy(textAlign = TextAlign.Start)
                                                },
                                                Color.White.copy(alpha = com.prism.music.ui.theme.obsidian.OBSIDIAN_ARTIST_ALPHA),
                                                scrolls,
                                                if (activeChap != null) Modifier else Modifier.fillMaxWidth(),
                                                delayMs = if (showTranslatedLine) 4500 else 5500,
                                            )
                                            if (inHeader(PlayerPart.ARTIST)) {
                                                com.prism.music.ui.components.PrismDropdownMenu(pickArtist, { pickArtist = false }, onMedia = true) {
                                                    linked.forEach { a ->
                                                        DropdownMenuItem(
                                                            { Text(a.name) }, { pickArtist = false; onCollapse(); nav.go(Routes.artist(a)) },
                                                            leadingIcon = { Icon(PrismIcons.Person, null) },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (activeChap != null) {
                                        if (showArtistOrTrans) {
                                            Text(
                                                text = " · ",
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontSize = if (showTranslatedLine) transSize else pairedArtistSize,
                                                ),
                                                color = Color.White.copy(alpha = com.prism.music.ui.theme.obsidian.OBSIDIAN_SEPARATOR_ALPHA),
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 2.dp),
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .testTag("player_inline_chapter")
                                                .widthIn(max = 156.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .clickable(
                                                    onClickLabel = com.prism.music.trBi("챕터 목록", "Chapters"),
                                                ) { chaptersSheetOpen = true }
                                                .padding(horizontal = 2.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Text(
                                                text = "${activeChapIdx + 1}/${chapters.size}",
                                                style = com.prism.music.ui.theme.obsidian.ObsidianTheme.typography.timeCompact,
                                                color = Color.White.copy(alpha = 0.56f),
                                                maxLines = 1,
                                            )
                                            Text(
                                                text = activeChap.title,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Medium,
                                                ),
                                                color = Color.White.copy(alpha = 0.84f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            Icon(
                                                imageVector = PrismIcons.ChevronRight,
                                                contentDescription = com.prism.music.trBi("챕터 목록", "Chapters"),
                                                tint = Color.White.copy(alpha = 0.58f),
                                                modifier = Modifier.size(13.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        // NOCT Final Sanctified Header: strictly max 2 bare 1.8dp monochrome line icons ([+] Add/✓ Saved & [⋯] Options)
                        // quietly aligned to the right end of the title/artist row; Like (♡) remains directly at top of Options sheet.
                        Row(Modifier.graphicsLayer { alpha = ctl() }, verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(4.dp))
                            // A Smart Shuffle pick: keep it in the playlist, or turn it down.
                            val smartPicks by c.queue.smartPicks.collectAsState()
                            if (song.id in smartPicks) {
                                SmartPickButton(song)
                                Spacer(Modifier.width(4.dp))
                            }
                            val showHeaderAddPlaylist = !addPlaylistBelow && !song.isEpisode && !song.isRss
                            val inAnyPlaylist = if (showHeaderAddPlaylist) rememberSongInAnyPlaylist(song) else false
                            if (showHeaderAddPlaylist) {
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
                                    modifier = Modifier
                                        .testTag("player_playlist_add_button")
                                        .then(com.prism.music.ui.tour.TourAnchor.PLAYER_LIKE.mark),
                                ) {
                                    showPlaylists = true
                                }
                            }
                            if (settings.showsMenuButton() || collapsePastHalf) {
                                NoctHeaderActionGlyph(
                                    icon = PrismIcons.More,
                                    description = tr(R.string.song_options),
                                    modifier = Modifier
                                        .testTag("player_more_button")
                                        .then(com.prism.music.ui.tour.TourAnchor.PLAYER_MORE.mark),
                                ) {
                                    showActions = true
                                }
                            }
                        }
                    }
                    // ---- Transient SponsorBlock skip pill between Artist name and Mini-Lyrics (never shifts mini-lyrics)
                    if (!collapsePastHalf) {
                        val activeSkipSegment by remember(sbEnabled, sbActionMode, sbSegments, sbManuallySkippedUuids) {
                            derivedStateOf {
                                if (!sbEnabled || sbActionMode != com.prism.music.custom.SponsorBlockActionMode.SHOW_BUTTON || sbSegments.isEmpty()) {
                                    null
                                } else {
                                    com.prism.music.custom.SponsorBlockManager.findActiveSkipSegment(
                                        segments = sbSegments,
                                        positionMs = position.value,
                                        skippedUuids = sbManuallySkippedUuids,
                                    )
                                }
                            }
                        }
                        activeSkipSegment?.let { seg ->
                            val miniLyricsVisible = settings.lyrics.onPlayer && !(isYouTubeOnly && lyricsState.lines.isEmpty())
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onSizeChanged { utilityPillHeightPx = it.height }
                                    .offset {
                                        val headerHeightPx = headerHeight.toPx()
                                        val titleTopPx = titleTop().toPx()
                                        val artistVisualBottomPx = if (headerTextHeightPx > 0) {
                                            titleTopPx + (headerHeightPx + headerTextHeightPx) / 2f - 2.dp.toPx()
                                        } else {
                                            titleTopPx + headerHeightPx - 4.dp.toPx()
                                        }
                                        val miniLyricsVisualTopPx = (
                                            maxHeight + effectiveStripTopGap + if (miniLyricsVisible) NOCT_STRIP_TOP_PAD else 0.dp
                                        ).toPx()
                                        val pillH = if (utilityPillHeightPx > 0) utilityPillHeightPx.toFloat() else 24.dp.toPx()
                                        val centeredTopPx = ((artistVisualBottomPx + miniLyricsVisualTopPx - pillH) / 2f)
                                            .coerceAtLeast(artistVisualBottomPx + 2.dp.toPx())
                                        IntOffset(0, centeredTopPx.roundToInt())
                                    }
                                    .graphicsLayer {
                                        val vis = (1f - 2f * p()).coerceIn(0f, 1f)
                                        alpha = ctl() * commentsTitleAlpha * vis
                                        translationY = keptDrop()
                                    }
                                    .inked(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.End,
                            ) {
                                val skipShape = RoundedCornerShape(4.dp)
                                Row(
                                    modifier = Modifier
                                        .clip(skipShape)
                                        .background(ObsidianColors.SurfaceLevel2)
                                        .obsidianSpecularStroke(skipShape, ObsidianStrokeTier.Level2)
                                        .clickable {
                                                haptics.click()
                                                sbManuallySkippedUuids = sbManuallySkippedUuids + seg.uuid
                                                val totalMs = pc.shownDuration
                                                val nearEnd = totalMs > 0L && seg.endMs >= totalMs - 600L
                                                if (nearEnd && hasNext) {
                                                    pc.next()
                                                } else {
                                                    val targetMs = if (totalMs > 0L) seg.endMs.coerceAtMost(totalMs - 100L).coerceAtLeast(0L) else seg.endMs
                                                    pc.seekTo(targetMs)
                                                }
                                                if (com.prism.music.custom.SponsorBlockManager.isShowSkipToastEnabled(context)) {
                                                    val msg = com.prism.music.trBi(
                                                        "SponsorBlock · ${seg.category.label} 건너뜀 (${seg.durationSec}초)",
                                                        "SponsorBlock · Skipped ${seg.category.label} (${seg.durationSec}s)",
                                                    )
                                                    com.prism.music.ui.components.NoctToast.show(context, msg)
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Box(
                                            Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(Color(seg.category.colorArgb)),
                                        )
                                        Text(
                                            text = com.prism.music.trBi("건너뛰기 · ${seg.category.label}", "Skip · ${seg.category.label}"),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White.copy(alpha = 0.92f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Icon(
                                            imageVector = PrismIcons.ChevronRight,
                                            contentDescription = com.prism.music.trBi("구간 건너뛰기", "Skip segment"),
                                            tint = Color.White.copy(alpha = 0.68f),
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                }
                            }
                        }
                    // The thin progress line kept under the title while the controls are away.
                    if (canvasFades) Box(
                        Modifier.fillMaxWidth().height(2.dp).testTag("canvasProgress")
                            .offset { IntOffset(0, (titleTop() + headerHeight + 8.dp).roundToPx()) }
                            .graphicsLayer { translationY = keptDrop(); alpha = 1f - ctl() }
                            .drawBehind {
                                val total = pc.shownDuration
                                val done = if (total > 0) (position.value.toFloat() / total).coerceIn(0f, 1f) else 0f
                                val r = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx())
                                drawRoundRect(Color.White.copy(alpha = 0.28f), cornerRadius = r)
                                drawRoundRect(Color.White.copy(alpha = 0.92f), size = androidx.compose.ui.geometry.Size(size.width * done, size.height), cornerRadius = r)
                            },
                    )
                    // 1.8.7 (owner, 2026-11-14), Canvas's "Keep lyrics showing": the line being sung stays over the picture
                    // while the controls are away, above the kept title, and goes as they come back. Not put together
                    // at all while the controls are up.
                    if (canvasLyricShown(canvasFades, canvasPrefs.lyrics, controlsUp)) CanvasLyricLine(
                        lyricsState, isPlaying && !covered,
                        Modifier.fillMaxWidth().testTag("canvasLyric")
                            .offset { IntOffset(0, titleTop().roundToPx()) }
                            .graphicsLayer {
                                translationY = keptDrop() - size.height - CANVAS_LYRIC_GAP.toPx()
                                alpha = 1f - ctl()
                            },
                    )

                    // ---- Lyrics and queue panels, under the collapsed header (staged reveal after cover clears center)
                    if (showPanel) {
                        val shownKind = when {
                            lyricsOpen -> 1
                            statsOpen -> 2
                            queueOpen -> 3
                            else -> lastPanelKind
                        }
                        if (shownKind == 1) {
                            LyricsPanel(
                                lyricsState, isPlaying && !covered, lyricsControlsOpen,
                                onRevealControls = { lyricsControlsOpen = true },
                                onHideControls = { if (!controlsStay) lyricsControlsOpen = false },
                                modifier = Modifier.fillMaxSize().padding(top = HEADER_HEIGHT).graphicsLayer {
                                    val r = com.prism.music.ui.theme.obsidian.NoctMotion.playerPanelReveal(collapse.value)
                                    alpha = r
                                    translationY = if (playerMotionReduced) 0f else (1f - r) * com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODE_RISE_DP.toPx()
                                },
                                onChangeSource = { showProviders = true },
                                vocalEnergy = vocalEnergyReader,
                                onAnalyze = { showAnalysis = true },
                                onUserScrollingChanged = { lyricsUserScrolling = it },
                            )
                        } else if (shownKind == 2) {
                            val panelTop = maxOf(HEADER_HEIGHT, headerHeight) + 8.dp
                            NerdStatsPanel(
                                Modifier.fillMaxSize().padding(top = panelTop).graphicsLayer {
                                    val r = com.prism.music.ui.theme.obsidian.NoctMotion.playerPanelReveal(collapse.value)
                                    alpha = r
                                    translationY = if (playerMotionReduced) 0f else (1f - r) * com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODE_RISE_DP.toPx()
                                },
                            )
                        } else if (shownKind == 3) {
                            val panelTop = maxOf(HEADER_HEIGHT, headerHeight) + 8.dp
                            InlineQueue(
                                onRevealPlayer = { queueControlsOpen = true },
                                onHidePlayer = { if (!controlsStay) queueControlsOpen = false },
                                onClose = { haptics.gestureEnd(); toggleQueue() },
                                modifier = Modifier.fillMaxSize().padding(top = panelTop).graphicsLayer {
                                    val r = com.prism.music.ui.theme.obsidian.NoctMotion.playerPanelReveal(collapse.value)
                                    alpha = r
                                    translationY = if (playerMotionReduced) 0f else (1f - r) * com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODE_RISE_DP.toPx()
                                },
                            )
                        }
                    }
                }

                // ------------------------------------------------ The deck
                // Cover layout: the deck stays away until the cover's tapped (the lyrics and queue bring it as before).
                val deckShown = (!lyricsOpen || lyricsControlsOpen || controlsStay) && (!queueOpen || queueControlsOpen || controlsStay) &&
                    (!deckOnTap || coverDeck || lyricsOpen || queueOpen || statsOpen || (videoHidesDeck && !isPlaying))
                AnimatedVisibility(
                    deckShown,
                    enter = expandVertically(tween(modeDurationMs, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing), expandFrom = Alignment.Top) +
                        fadeIn(tween(modeDurationMs, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing)),
                    exit = shrinkVertically(tween(modeDurationMs, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing), shrinkTowards = Alignment.Top) +
                        fadeOut(tween(modeDurationMs, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing)),
                ) {
                    // Settings → Controls & gestures → "Swipe up for the queue" (#200, #197): up on the controls opens the
                    // queue (from their right half) or the lyrics (left half); down closes whichever is open. One-handed,
                    // instead of reaching for the buttons or the top of the screen.
                    val swipes = if (!settings.behavior.panelSwipes) Modifier else Modifier.pointerInput(panelPlayer) {
                        val swipePx = PANEL_SWIPE_DP.toPx()
                        var total = 0f
                        var fromRight = true
                        detectVerticalDragGestures(
                            onDragStart = { at -> total = 0f; fromRight = at.x > size.width / 2 },
                            onDragEnd = {
                                when {
                                    total < -swipePx && !lyricsOpen && !queueOpen -> { haptics.gestureEnd(); if (fromRight) toggleQueue() else openLyrics() }
                                    total > swipePx && queueOpen -> { haptics.gestureEnd(); toggleQueue() }
                                    total > swipePx && lyricsOpen -> { haptics.gestureEnd(); closeLyrics() }
                                }
                            },
                        ) { change, amount -> change.consume(); total += amount }
                    }
                    // #259 (1.7.9.2): "Gestures anywhere on the player": the cover's swipes, double tap and long press work
                    // around the controls too (the buttons and bars keep their own taps and drags).
                    val coverGestures = when {
                        settings.behavior.panelSwipes -> Modifier
                        // #282: below the lyrics, the deck takes the cover's gestures. The lyrics are their own list above it,
                        // so scrolling them never reaches this.
                        lyricsOpen && !queueOpen && !statsOpen && settings.behavior.gesturesUnderLyrics ->
                            sleeveDrag(lyrics = false, queue = false, stats = false)
                                .then(tapsAndHolds(panelOpen = false, tapShowsDeck = false))
                                .then(sideSwipe(panelOpen = false))
                        !settings.behavior.gesturesEverywhere || lyricsOpen || queueOpen || statsOpen -> Modifier
                        else -> sleeveGesture.then(doubleTapSeek)
                    }
                    val commentsDeckAlpha by animateFloatAsState(
                        targetValue = if (showComments && !wide) 0f else 1f,
                        animationSpec = tween(180),
                        label = "commentsDeckAlpha",
                    )
                    Column(
                        swipes.then(coverGestures).testTag("playerDeck").onSizeChanged { deckHeightPx = it.height }.graphicsLayer {
                            val stagger = deckOpenStagger.value
                            alpha = ctl() * commentsDeckAlpha * stagger
                            translationY = if (playerMotionReduced) 0f else (1f - stagger) * com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_CONTROLS_RISE_DP.toPx()
                        }.inked(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // #293: closer together over a full-bleed picture ("More room for the picture").
                        // 가사·대기열 패널 전환 시에도 하단 덱 간격을 유지해 시크바·재생 버튼이 위로 점프하지 않게 고정합니다.
                        val tightDeck = bleedRoomy
                        val deckGap = if (tightDeck) 8.dp else if (roomyCover) 12.dp else 18.dp
                        if (lyricsOpen) LyricsButtonsRow(
                            song,
                            lyricsState,
                            onChangeSource = { showProviders = true },
                            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                            onAnalyze = { showAnalysis = true },
                        )
                        // NOCT 2/5: 4-pill utility bar dismantled — album artwork & floating lyrics breathe in uninterrupted obsidian space.
                        // Minimal: play, and gestures for the rest (the lyrics and queue still have the whole deck).
                        if (layout == com.prism.music.data.prefs.PlayerLayout.MINIMAL && !lyricsOpen && !queueOpen && !statsOpen) {
                            MinimalPlay(isPlaying, buffering)
                            Spacer(Modifier.height(deckGap))
                        } else {
                            // The parts in the listener's order (Settings → Player → Arrange, 1.7.4); what's switched off
                            // elsewhere stays off.
                            // Small (#230): over the lyrics or the queue, only the progress, a smaller transport and the
                            // buttons (they switch between lyrics and queue), so the list keeps most of the screen.
                            val small = (lyricsOpen || queueOpen) && panelPlayer == com.prism.music.data.prefs.PanelPlayer.SMALL
                            // NOCT v2.1 §4.3: General YouTube videos with no lyrics cleanly collapse the mini-lyrics strip with no placeholder text.
                            val hideEmptyVideoStrip = isYouTubeOnly && lyricsState.lines.isEmpty()
                            val parts = settings.player.deck.filter { it != com.prism.music.data.prefs.DeckPart.STRIP || (!lyricsOpen && !queueOpen && !statsOpen && settings.lyrics.onPlayer && !hideEmptyVideoStrip) }
                                .filter { !small || it == com.prism.music.data.prefs.DeckPart.SCRUBBER || it == com.prism.music.data.prefs.DeckPart.TRANSPORT || it == com.prism.music.data.prefs.DeckPart.BUTTONS }
                                // What's on the player (1.8.0): the progress bar and the buttons row can go too.
                                .filter { it != com.prism.music.data.prefs.DeckPart.SCRUBBER || settings.shows(PlayerPart.PROGRESS) }
                                .filter { it != com.prism.music.data.prefs.DeckPart.BUTTONS || settings.shows(PlayerPart.BUTTONS) }
                            // #329: what's hidden leaves no hole; the hidden volume bar's room is shared between the gaps.
                            val spacing = deckSpacing(parts, settings.shows(PlayerPart.VOLUME), small, tight = tightDeck)
                            val scrubberLyricMarks = remember(lyricsState.lines, pc.shownDuration) {
                                NoctMotionPhysics.computeLyricBoundaryFractions(
                                    lineTimesMs = lyricsState.lines.map { it.timeMs },
                                    durationMs = pc.shownDuration,
                                )
                            }
                            spacing.parts.forEachIndexed { i, part ->
                                when (part) {
                                    com.prism.music.data.prefs.DeckPart.STRIP -> CurrentLyricStrip(lyricsState, isPlaying && !covered && !controlsGone, overScrubber = stripOverScrubber(spacing.parts, i), vocalEnergy = vocalEnergyReader, onClick = openLyrics)
                                    com.prism.music.data.prefs.DeckPart.SCRUBBER -> PlayheadScrubber(
                                        position = position,
                                        durationMs = pc.shownDuration,
                                        lyricMarks = scrubberLyricMarks,
                                        resonanceProvider = reactiveState?.let { st ->
                                            {
                                                @Suppress("UNUSED_VARIABLE") val tick = st.frameTick.longValue
                                                st.acousticResonance * st.smoothPresence()
                                            }
                                        },
                                        onTimeRowBottomPositioned = { b ->
                                            if (dismiss.value < 0.5f && b > 0f && kotlin.math.abs(b - scrubberRowBottomPx) > 0.5f) {
                                                scrubberRowBottomPx = b
                                            }
                                        },
                                    ) {
                                        QualityLabel(
                                            modifier = Modifier.align(Alignment.Center),
                                            selected = statsOpen,
                                            videoMode = videoMode,
                                            onClick = {
                                                showComments = false
                                                toggleStats()
                                            },
                                        )
                                    }
                                    com.prism.music.data.prefs.DeckPart.TRANSPORT ->
                                        TransportRow(
                                            isPlaying, buffering, previousEnabled = hasPrevious || pastStart, nextEnabled = hasNext, compact = small || tightDeck, episode = song.isEpisode,
                                            skips = settings.shows(PlayerPart.PREV_NEXT),
                                        )
                                    com.prism.music.data.prefs.DeckPart.VOLUME -> VolumeRow(volume)
                                    com.prism.music.data.prefs.DeckPart.BUTTONS -> PlayerActionRow(
                                        lyricsOpen, queueOpen, videoMode, videoAvailable,
                                        onToggleLyrics = {
                                            showComments = false
                                            if (lyricsOpen) closeLyrics() else openLyrics()
                                        },
                                        onToggleQueue = {
                                            showComments = false
                                            toggleQueue()
                                        },
                                        onVideoMode = { pc.setVideoMode(it) },
                                        episode = song.isEpisode,
                                        onButton = onButton,
                                        commentsOpen = showComments && commentsSupported,
                                        onToggleComments = if (commentsSupported) {
                                            {
                                                if (showComments) {
                                                    showComments = false
                                                } else {
                                                    lyricsOpen = false
                                                    queueOpen = false
                                                    statsOpen = false
                                                    showComments = true
                                                }
                                            }
                                        } else null,
                                    )
                                }
                                // The gaps the deck always had after each part (none after the last); Small keeps them tight.
                                spacing.gaps.getOrNull(i)?.let { Spacer(Modifier.height(it)) }
                            }
                            Spacer(Modifier.height((if (small) 6.dp else deckGap) + spacing.below))
                        }
                        val smallDeck = (lyricsOpen || queueOpen) && panelPlayer == com.prism.music.data.prefs.PanelPlayer.SMALL
                        // The device line, with the sleep timer beside it while one is set (on its own when the line is hidden).
                        if (smallDeck) SleepBadge()
                        else if (settings.showOutputDevice) Row(verticalAlignment = Alignment.CenterVertically) {
                            OutputCaption()
                            SleepBadge(Modifier.padding(start = 8.dp))
                        } else {
                            SleepBadge()
                            if (!roomyCover && !tightDeck) Spacer(Modifier.height(14.dp))
                        }
                        Spacer(Modifier.height(if (smallDeck) 6.dp else deckGap))
                    }
                }
                // The controls away over the lyrics or the queue: a swipe up from the bottom edge brings them back (a tap
                // on the lyrics or the queue does too).
                if (!deckShown && (lyricsOpen || queueOpen)) Box(
                    Modifier.fillMaxWidth().height(40.dp).pointerInput(Unit) {
                        var total = 0f
                        val pullThresholdPx = -16.dp.toPx()
                        detectVerticalDragGestures(
                            onDragStart = { total = 0f },
                            onDragEnd = { if (total < pullThresholdPx) { lyricsControlsOpen = true; queueControlsOpen = true } },
                        ) { change, amount -> change.consume(); total += amount }
                    },
                )
            }
        }
        // The controls away over a full-screen canvas: a tap anywhere brings them back (and presses nothing under it);
        // the swipes still skip and close.
        if (canvasQuiet && !wide) Box(
            Modifier.fillMaxSize().testTag("canvasWake").then(skipGesture).then(dismissGesture)
                .pointerInput(Unit) { detectTapGestures(onTap = { canvasTouches.tryEmit(Unit) }) },
        )
        // #250 on Android 15 and later, where a window's navigation bar color isn't drawn: the band is the player's own.
        if (drawsNavBand(android.os.Build.VERSION.SDK_INT, navBand)) PlayerNavBand(inkLight, Modifier.align(Alignment.BottomCenter))
        // 유튜브 스타일 도킹 댓글창: 영상/앨범 영역 아래 라인부터 자연스럽게 올라오며 상단 영상·표지·분위기 이펙트·비주얼라이저를 유지
        val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
        val maxDockTop = (screenHeightDp - 260.dp).coerceAtLeast(statusTop + 130.dp)
        val effectiveDockTop = (if (commentsDockTopDp > 0.dp) commentsDockTopDp else (screenHeightDp * 0.44f))
            .coerceIn(statusTop + 100.dp, maxDockTop)
        AnimatedVisibility(
            visible = showComments && !wide && commentsSupported,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = tween(
                    durationMillis = if (playerMotionReduced) com.prism.music.ui.theme.obsidian.NoctMotion.REDUCED_FADE_MS else com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODE_MS,
                    easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing,
                ),
            ) + fadeIn(tween(180, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing)),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = tween(
                    durationMillis = if (playerMotionReduced) com.prism.music.ui.theme.obsidian.NoctMotion.REDUCED_FADE_MS else 240,
                    easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing,
                ),
            ) + fadeOut(tween(160, easing = com.prism.music.ui.theme.obsidian.NoctMotion.NoctSilkEasing)),
            modifier = Modifier
                .fillMaxSize()
                .zIndex(5f)
                .padding(top = effectiveDockTop),
        ) {
            com.prism.music.custom.YouTubeCommentsDockedPanel(
                videoId = song.id,
                songTitle = song.title,
                onDismiss = { showComments = false },
                modifier = Modifier.fillMaxSize(),
                hazeState = null,
            )
        }
        }
    }

    playerSheets()
}

internal const val NOCT_PORTRAIT_MV_OVERLAY_AUTO_HIDE_MS: Long = 3_000L
/** Full-bleed sharp cinema frame corner radius for the active video player body (0.dp = zero rounded corner cropping). */
internal val NOCT_VIDEO_PLAYER_CORNER_DP = 0.dp
/** Portrait MV/YouTube video defaults to compact fitted aspect ratio; tapping the expand chip grows to album size. */
internal const val NOCT_PORTRAIT_VIDEO_FILL_DEFAULT: Boolean = false

/**
 * The status bar's room at the top, also while it's hidden (Hide status bar): the player keeps its place and only the bar
 * goes (the owner, 1.8.0: it moved the whole player up).
 */
@kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun statusBarRoom(): WindowInsets = WindowInsets.statusBarsIgnoringVisibility

/**
 * The player's title under the cover: a size under headlineMedium (#41; a tenth under, so longer titles fit before they
 * scroll), at Settings → Player → Title's size and weight.
 */
internal fun playerTitleStyle(type: androidx.compose.material3.Typography, settings: com.prism.music.data.prefs.AppSettings): androidx.compose.ui.text.TextStyle {
    val titleScale = settings.player.titleSize.scale
    return type.headlineMedium.let { it.copy(fontSize = it.fontSize * 0.9f * titleScale, lineHeight = it.lineHeight * 0.9f * titleScale, fontWeight = settings.type.playerTitleWeight.title ?: it.fontWeight) }
}

/**
 * What a tap does on the small cover beside the title while a panel is open. Over the queue or the stats, and over the
 * lyrics with [tapPlays] off (Settings → Gestures & buttons, "Tap the small cover to play or pause", off by default), a
 * tap closes the panels ([onClose]), as always. Over the lyrics with it on (#464, 1.8.5), [lyricsCoverTaps]. With no
 * panel open, nothing (the big cover's own gestures are set elsewhere).
 */
@Composable
internal fun Modifier.smallCoverTaps(
    lyricsOpen: Boolean, otherPanelOpen: Boolean, tapPlays: Boolean, isPlaying: Boolean,
    onPlayPause: () -> Unit, onClose: () -> Unit,
): Modifier = when {
    lyricsOpen && !otherPanelOpen && tapPlays -> lyricsCoverTaps(isPlaying, onPlayPause, onClose)
    lyricsOpen || otherPanelOpen -> clickable { onClose() }
    else -> this
}

/**
 * #464 (1.8.5): the small cover beside the title while the lyrics are open, with "Tap the small cover to play or pause"
 * on. A tap plays or pauses (the lyrics stay up); a long press closes the lyrics, as a tap on it does with the switch
 * off. Nothing else is set on it there (the cover's own double tap, long press and swipes are for the big cover, and
 * wait while a panel is open).
 */
@Composable
internal fun Modifier.lyricsCoverTaps(isPlaying: Boolean, onPlayPause: () -> Unit, onClose: () -> Unit): Modifier {
    val haptics = com.prism.music.ui.theme.rememberHaptics()
    return combinedClickable(
        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
        indication = null,
        onClickLabel = if (isPlaying) tr(R.string.widget_pause) else tr(R.string.widget_play),
        onLongClickLabel = tr(R.string.close_lyrics),
        onLongClick = { haptics.click(); onClose() },
    ) { haptics.click(); onPlayPause() }
}

/**
 * The sign on the small cover after a tap plays or pauses over the lyrics (#464). [pausing]: the tap paused, so it
 * shows the pause sign. Taken from the state at the tap, not from the player's, which changes a moment later: drawn
 * from the player's, it showed the play sign first and then the pause sign (#551).
 */
internal data class PlayFlash(val at: Long, val pausing: Boolean)

/** The [PlayFlash] for a tap made while [wasPlaying]. */
internal fun playFlashAfterTap(wasPlaying: Boolean, at: Long = System.nanoTime()) = PlayFlash(at, pausing = wasPlaying)

@Composable
internal fun PlayFlashSign(flash: PlayFlash, shape: androidx.compose.ui.graphics.Shape, modifier: Modifier = Modifier) {
    Box(modifier.clip(shape).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
        Icon(
            if (flash.pausing) PrismIcons.Pause else PrismIcons.Play, null, tint = Color.White,
            modifier = Modifier.size(22.dp).testTag(if (flash.pausing) "playFlashPause" else "playFlashPlay"),
        )
    }
}

/**
 * The cover's sideways swipe (Settings → Gestures & buttons): a drag past 72 dp to the left runs [gesture] (true),
 * to the right [gesture] (false), through [onGesture]. [onFollow] has the distance dragged (0 toward a swipe set to
 * Nothing, #222), [onThreshold] fires as the drag crosses the line either way (not toward Nothing), [onRelease] when
 * the finger lifts (true) or the drag is cancelled (false). The player's cover, its deck under the lyrics (#282) and
 * the title row over the lyrics (#551) share it.
 */
internal fun Modifier.sideSwipeGesture(
    enabled: Boolean,
    gesture: (toLeft: Boolean) -> com.prism.music.data.prefs.PlayerGesture,
    onFollow: (Float) -> Unit = {},
    onThreshold: () -> Unit = {},
    onRelease: (ended: Boolean) -> Unit = {},
    onGesture: (com.prism.music.data.prefs.PlayerGesture) -> Unit,
): Modifier = pointerInput(enabled) {
    if (!enabled) return@pointerInput
    val none = com.prism.music.data.prefs.PlayerGesture.NONE
    var total = 0f
    val threshold = 72.dp.toPx()
    detectHorizontalDragGestures(
        onDragStart = { total = 0f },
        onDragCancel = { onRelease(false) },
        onDragEnd = {
            val g = when {
                total <= -threshold -> gesture(true)
                total >= threshold -> gesture(false)
                else -> none
            }
            if (g != none) onGesture(g)
            onRelease(true)
        },
    ) { _, d ->
        val off = gesture(total + d < 0f) == none
        if (!off && (kotlin.math.abs(total) < threshold) != (kotlin.math.abs(total + d) < threshold)) onThreshold()
        total += d
        onFollow(if (off) 0f else total)
    }
}

/** The artists' line under the player's title, a size smaller than it (#41). */
internal fun playerArtistStyle(type: androidx.compose.material3.Typography, settings: com.prism.music.data.prefs.AppSettings): androidx.compose.ui.text.TextStyle =
    type.bodyLarge.let { it.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = settings.type.playerTitleWeight.artist ?: it.fontWeight) }

/**
 * How tall the title and artist block under the cover (and in the header over the lyrics and the queue) is: 60 dp, or
 * as much as its two lines need when that's more. #464 (1.8.4.1): in a tall font (Nothing's NDot as the app's and the
 * titles' font) or a larger text size, the title took its height and the artist line got what was left of a fixed 60 dp,
 * so it was cut off at the bottom. Both lines are counted even when one is hidden (the header over the lyrics shows
 * both), so the cover doesn't change size as the player closes into it.
 */
@Composable
internal fun playerHeaderHeight(
    title: String,
    titleStyle: androidx.compose.ui.text.TextStyle,
    artist: String,
    artistStyle: androidx.compose.ui.text.TextStyle,
): Dp {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    val needed = remember(title, titleStyle, artist, artistStyle, density, measurer) {
        fun line(text: String, style: androidx.compose.ui.text.TextStyle) =
            measurer.measure(text, style, maxLines = 1, softWrap = false).size.height
        with(density) { (line(title, titleStyle) + line(artist, artistStyle)).toDp() }
    }
    return maxOf(HEADER_HEIGHT, needed)
}
