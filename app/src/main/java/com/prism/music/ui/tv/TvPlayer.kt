@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.prism.music.ui.tv

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.NavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.Text
import com.prism.music.AppLanguage
import com.prism.music.BuildConfig
import com.prism.music.R
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.AudioQuality
import com.prism.music.data.prefs.ThemeMode
import com.prism.music.tr
import com.prism.music.ui.components.Artwork
import com.prism.music.ui.player.SungLine
import com.prism.music.ui.player.rememberLyricsLook
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.PrismTheme
import kotlinx.coroutines.launch

/**
 * Now playing (TV): full screen, the cover on the left and the song on the right: title, artist, progress, then the
 * transport row (shuffle, previous, play/pause, next, repeat) and the row under it (lyrics, queue, video, like, more).
 * Focus opens on play/pause; Up/Down move between the two rows; Back returns where it was opened from.
 */
@Composable
fun TvNowPlayingScreen(
    now: TvNow,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onVideo: () -> Unit,
    onLike: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    /** Seeks by this many ms: the progress line takes focus and ← → move along it (1.8.3, D29). Null: only a line. */
    onSeek: ((Long) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize().testTag(TAG_PLAYER)) {
        TvMeshBackdrop(now.art)
        // Reddit (1.8.1): a two-line title with every row could run past a TV's foot, with large text or a TV that draws
        // bigger than most. The cover keeps to the room there is; the column's gaps give way, then the column itself.
        Row(Modifier.fillMaxSize().padding(TvSafe), verticalAlignment = Alignment.CenterVertically) {
            Artwork(now.art, Modifier.sizeIn(maxWidth = 340.dp, maxHeight = 340.dp).aspectRatio(1f), shape = RoundedCornerShape(18.dp), size = 1080)
            Spacer(Modifier.width(52.dp))
            TvFitColumn(Modifier.weight(1f).fillMaxHeight()) {
                Text(now.title, style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TvFitGap(6.dp)
                Text(now.artist, style = MaterialTheme.typography.headlineSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (now.album != null) Text(now.album, style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TvFitGap(32.dp)
                // Up from the controls lands on it; ← → seek, OK pauses; Down goes back to the controls. A live
                // stream has nothing to seek in: a plain line.
                if (onSeek != null && now.total.isNotEmpty()) TvSeekLine(
                    now, onSeek, onPlayPause,
                    // The line's ring needs room around it: drawn that much wider, so the bar lines up with the title.
                    Modifier.testTag("$TAG_PLAYER/progress").layout { m, c ->
                        val extra = 12.dp.roundToPx()
                        val w = c.maxWidth + 2 * extra
                        val p = m.measure(c.copy(minWidth = w, maxWidth = w))
                        layout(c.maxWidth, p.height) { p.place(-extra, 0) }
                    },
                ) else TvProgress(now.fraction, now.played, now.total, Modifier.testTag("$TAG_PLAYER/progress"))
                TvFitGap(20.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvIconButton(PrismIcons.Shuffle, tr(R.string.shuffle), onShuffle, Modifier.tvItem("$TAG_PLAYER/shuffle"), on = now.shuffle)
                    TvIconButton(PrismIcons.Previous, tr(R.string.previous_song), onPrevious, Modifier.tvItem("$TAG_PLAYER/previous"))
                    TvIconButton(
                        if (now.playing) PrismIcons.Pause else PrismIcons.Play, tr(if (now.playing) R.string.widget_pause else R.string.widget_play),
                        onPlayPause, Modifier.tvItem("$TAG_PLAYER/playpause", entry = true), big = true,
                    )
                    TvIconButton(PrismIcons.Next, tr(R.string.next_song), onNext, Modifier.tvItem("$TAG_PLAYER/next"))
                    TvIconButton(
                        PrismIcons.Repeat, tr(when (now.repeat) { 1 -> R.string.repeat_one; 2 -> R.string.repeat_all; else -> R.string.repeat_off }),
                        onRepeat, Modifier.tvItem("$TAG_PLAYER/repeat"), on = now.repeat != 0,
                    )
                }
                TvFitGap(20.dp)
                // Down from the controls lands on this row's first button, every time (as the design's path).
                val rowStart = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
                Row(Modifier.layoutId(TV_FIT_WIDE).focusProperties { onEnter = { if (byDpad()) rowStart.requestFocus() } }.focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (now.hasLyrics) TvButton(tr(R.string.lyrics), onLyrics, Modifier.focusRequester(rowStart).tvItem("$TAG_PLAYER/lyrics"), icon = PrismIcons.Lyrics)
                    TvButton(tr(R.string.queue), onQueue, (if (now.hasLyrics) Modifier else Modifier.focusRequester(rowStart)).tvItem("$TAG_PLAYER/queue"), icon = PrismIcons.Queue)
                    if (now.hasVideo) TvButton(tr(R.string.video), onVideo, Modifier.tvItem("$TAG_PLAYER/video"), icon = PrismIcons.Video)
                    TvIconButton(if (now.liked) PrismIcons.HeartFilled else PrismIcons.Heart, tr(if (now.liked) R.string.liked else R.string.widget_like), onLike, Modifier.tvItem("$TAG_PLAYER/like"), on = now.liked)
                    TvIconButton(PrismIcons.More, tr(R.string.more), onMore, Modifier.tvItem("$TAG_PLAYER/more"))
                }
                if (now.next != null) {
                    TvFitGap(28.dp)
                    Text(tr(R.string.tv_up_next_line, now.next), Modifier.testTag("$TAG_PLAYER/upnext"), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** A gap in a [TvFitColumn]: this high when there's room, less when there isn't. */
@Composable
private fun TvFitGap(height: androidx.compose.ui.unit.Dp) = Spacer(Modifier.height(height).layoutId(TV_FIT_GAP))

private const val TV_FIT_GAP = "gap"

/** A row of buttons in a [TvFitColumn]: it keeps its whole width, and the column is drawn smaller for it if it must be. */
private const val TV_FIT_WIDE = "wide"

/** How far a [TvFitColumn]'s gaps may close (a share of their height), before the column itself is drawn smaller. */
private const val TV_FIT_MIN_GAP = 0.35f

/**
 * A column centered in the height it's given, its parts at their own heights. Short of room, its gaps ([TvFitGap]) close
 * first; if that's not enough, the whole column is drawn smaller to fit (and for a row of buttons too wide for it,
 * [TV_FIT_WIDE], whose last ones would be squeezed off). So nothing runs off the screen or into the next part, at any TV
 * size or text size, and with room to spare it's a plain column.
 */
@Composable
private fun TvFitColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val widest = measurables.filter { it.layoutId == TV_FIT_WIDE }.maxOfOrNull { it.maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) } ?: 0
        val narrowed = if (widest > width) width.toFloat() / widest else 1f
        val room = constraints.maxHeight
        val inner = (width / narrowed).toInt()
        val parts = measurables.map { m -> (m.layoutId == TV_FIT_GAP) to m.measure(androidx.compose.ui.unit.Constraints(maxWidth = inner)) }
        val solid = parts.filterNot { it.first }.sumOf { it.second.height }
        val gaps = parts.filter { it.first }.sumOf { it.second.height }
        val fit = tvFit(solid, gaps, (room / narrowed).toInt())
        val scale = fit.scale * narrowed
        layout(width, room) {
            var y = (room - (solid + gaps * fit.gaps) * scale) / 2f
            for ((gap, p) in parts) {
                if (gap) { y += p.height * fit.gaps * scale; continue }
                if (scale >= 1f) p.placeRelative(0, y.toInt())
                else p.placeRelativeWithLayer(0, y.toInt()) {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                }
                y += p.height * scale
            }
        }
    }
}

/** How a [TvFitColumn] fits: its gaps at this share of their height, and the whole at this scale. */
internal data class TvFit(val gaps: Float, val scale: Float)

/** [solid] parts and [gaps] (px) into [room]: gaps close down to [TV_FIT_MIN_GAP] first, then the whole shrinks. */
internal fun tvFit(solid: Int, gaps: Int, room: Int): TvFit {
    if (solid + gaps <= room) return TvFit(1f, 1f)
    val share = if (gaps > 0) ((room - solid).toFloat() / gaps).coerceAtLeast(TV_FIT_MIN_GAP) else 1f
    if (share >= 1f || solid + gaps * share <= room) return TvFit(share.coerceAtMost(1f), 1f)
    return TvFit(share, room / (solid + gaps * share))
}

/**
 * The queue (TV): a panel over the player's right side, the playing song first, the rest under "Up next". Focus
 * opens on the next song; OK plays it, holding OK opens its menu (play next, remove); Back or Left closes the panel.
 */
@Composable
fun BoxScope.TvQueuePanel(source: String?, songs: List<TvSong>, current: Int, onSong: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color.Transparent, scheme.background.copy(alpha = 0.85f)))))
    Column(
        modifier.align(Alignment.CenterEnd).fillMaxHeight().width(460.dp).tvGlass(TvShapes.panelStart, TvPanelOverPage).padding(vertical = 27.dp, horizontal = 24.dp).testTag(TAG_QUEUE),
    ) {
        Text(tr(R.string.up_next), style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        if (source != null) Text(tr(R.string.tv_playing_from, source), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        // Opens at the playing song, so the next one (focus's place) is drawn however far down the queue it is.
        val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = current.coerceIn(0, (songs.size - 1).coerceAtLeast(0)))
        LazyColumn(Modifier.rememberedFocus(), state = list, contentPadding = PaddingValues(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(songs) { i, s ->
                TvSongRow(
                    s.title, s.artist, s.length, { onSong(i) },
                    // The next song; on the last song, that one (focus is never left behind the panel).
                    modifier = Modifier.tvItem("$TAG_QUEUE/$i", entry = i == (current + 1).coerceAtMost(songs.lastIndex)),
                    art = s.art, playing = i == current,
                )
            }
        }
    }
}

// The music video (its controls, the seek line, the queue over it): TvVideo.kt.

/** A small rounded label (not focusable): "Vocals out", "Key: +2". */
@Composable
fun TvChip(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, fill: Color, ink: Color) {
    Row(Modifier.background(fill, RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { androidx.tv.material3.Icon(icon, null, Modifier.size(18.dp), tint = ink); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = ink)
    }
}

/** One action in a side panel (the player's ⋯). */
data class TvAction(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val onClick: () -> Unit)

/**
 * A panel of actions over the right side of a screen (the player's ⋯: go to the album, the artist, Sing…). Focus
 * opens on the first; Back or Left closes it (the caller's BackHandler).
 */
@Composable
fun BoxScope.TvActionPanel(title: String, actions: List<TvAction>, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color.Transparent, scheme.background.copy(alpha = 0.85f)))))
    Column(
        modifier.align(Alignment.CenterEnd).fillMaxHeight().width(400.dp).tvGlass(TvShapes.panelStart, TvPanelOverPage).padding(vertical = 27.dp, horizontal = 24.dp).testTag(TAG_ACTIONS),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        // A list that scrolls: a choice can be long (Settings' 32 languages), and every one must be reachable.
        LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp)) {
            itemsIndexed(actions) { i, a -> TvButton(a.label, a.onClick, Modifier.fillMaxWidth().tvItem("$TAG_ACTIONS/$i", entry = i == 0), icon = a.icon) }
        }
    }
}

const val TAG_ACTIONS = "tv_actions"
const val TAG_PLAYER = "tv_player"
const val TAG_LYRICS = "tv_lyrics"
const val TAG_QUEUE = "tv_queue"
const val TAG_VIDEO = "tv_video"

// ============================================================================ TvRoot.kt

/** Prism TV's top-level places, in the side navigation's order. */
enum class TvSection(val label: () -> String, val icon: () -> ImageVector) {
    HOME({ tr(R.string.home) }, { PrismIcons.Home }),
    SEARCH({ tr(R.string.search) }, { PrismIcons.Search }),
    LIBRARY({ tr(R.string.library) }, { PrismIcons.Library }),
    SETTINGS({ tr(R.string.settings) }, { PrismIcons.Settings }),
}

/** A page opened over the top-level places (Back closes it). [key] files its scroll and focus. */
sealed interface TvRoute {
    val key: String

    data object Player : TvRoute { override val key = "player" }
    data object Lyrics : TvRoute { override val key = "lyrics" }
    data object Video : TvRoute { override val key = "video" }
    /** An album or a playlist. */
    data class Collection(val item: BrowseItem) : TvRoute { override val key = "collection:${item.id}" }
    data class Artist(val id: String) : TvRoute { override val key = "artist:$id" }
    /** Pairing a phone: to sign in with it ([signIn]), or as a remote. */
    data class Pair(val signIn: Boolean, val firstRun: Boolean = false) : TvRoute { override val key = "pair:$signIn" }
    /** The first run's welcome. */
    data object Welcome : TvRoute { override val key = "welcome" }
    /** Customize Home: which rows show, in what order. */
    data object HomeEditor : TvRoute { override val key = "home_editor" }
    /** A mood or genre's page (Home's Moods & genres tiles). */
    data class Mood(val item: com.prism.music.data.model.MoodItem) : TvRoute { override val key = "mood:${item.id}:${item.params}" }
}

/** Moving between Prism TV's pages: [go] opens one over the others, [back] closes the top one. */
class TvNav(private val stack: SnapshotStateList<TvRoute>, private val memory: TvFocusMemory, private val sectionKey: () -> String) {
    val top: TvRoute? get() = stack.lastOrNull()

    fun go(route: TvRoute) {
        if (stack.lastOrNull() == route) return
        memory.opening(route.key)
        stack += route
    }

    /** Closes the top page; false when none is open (Back then belongs to the places). */
    fun back(): Boolean {
        if (stack.isEmpty()) return false
        stack.removeAt(stack.lastIndex)
        memory.opening(stack.lastOrNull()?.key ?: sectionKey())
        return true
    }

    /** Closes every page: back to the places. */
    fun clear() {
        while (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        memory.opening(sectionKey())
    }

    /** The first run is over (signed in with the phone, or not): its pages go, Home shows. */
    var firstRunDone: () -> Unit = {}
}

/**
 * Prism TV's shell (1.8.0): the side navigation (it opens wide while it has focus) and the place picked in it, with
 * pages (the player, an album…) opened over them. Back closes a page, then goes to Home from another place; Back on
 * Home leaves Prism, and the music plays on. Each page keeps its scroll and the item that had focus.
 */
@Composable
fun TvRoot(link: kotlinx.coroutines.flow.MutableStateFlow<android.net.Uri?> = remember { kotlinx.coroutines.flow.MutableStateFlow(null) }) {
    TvTheme {
        var section by rememberSaveable { mutableStateOf(TvSection.HOME) }
        val stack = remember { mutableStateListOf<TvRoute>() }
        val memory = remember { TvFocusMemory() }
        val sectionKey = "section:${section.name}"
        val nav = remember(stack, memory) { TvNav(stack, memory) { "section:${section.name}" } }
        // First run (plan §2): welcome, then sign in with the phone or carry on without an account.
        val c = com.prism.music.ui.theme.LocalContainer.current
        nav.firstRunDone = { c.settings.setOnboarded(true); c.settings.setTvWelcomed(); nav.clear() }
        // Once per TV, signed out: also a TV that had Prism's phone app before (onboarded there, never offered the
        // sign-in with the phone).
        androidx.compose.runtime.LaunchedEffect(Unit) {
            val s = c.settings.current
            if (tvWelcomeDue(s.tv.welcomed, s.isLoggedIn)) nav.go(TvRoute.Welcome)
        }
        // What the player has to say (a song that wouldn't play, Sing letting go so the song plays): the phone showed it,
        // the TV said nothing, and a song that failed looked as if it were still loading (1.8.1, Reddit).
        androidx.compose.runtime.LaunchedEffect(Unit) {
            c.player.errors.collect { android.widget.Toast.makeText(c.app, it, android.widget.Toast.LENGTH_LONG).show() }
        }
        BackHandler(enabled = stack.isNotEmpty() || section != TvSection.HOME) {
            if (!nav.back()) { section = TvSection.HOME; memory.opening("section:${TvSection.HOME.name}") }
        }
        val holder = rememberSaveableStateHolder()
        val top = stack.lastOrNull()
        val pick: (TvSection) -> Unit = { section = it; memory.opening("section:${it.name}") }
        // The song only (not its progress, which moves twice a second): the shell redraws when it changes, not as it plays.
        val playingNow by c.player.currentSong.collectAsState()
        // A link the TV was opened with (a YouTube Music link, the media notification): its song plays, or its page opens.
        val pending by link.collectAsState()
        androidx.compose.runtime.LaunchedEffect(pending) {
            val uri = pending ?: return@LaunchedEffect
            link.value = null
            when (val l = tvLinkFor(uri)) {
                // On the app's scope: clearing the link above starts this effect again, which cancelled the song's play
                // halfway (the player said "One moment", then went back).
                is TvLink.Song -> { nav.go(TvRoute.Player); c.scope.launch(kotlinx.coroutines.Dispatchers.Main) { TvPlay.single(c, l.id) } }
                is TvLink.Page -> nav.go(l.route)
                null -> Unit
            }
        }
        // Over everything, when the room has gone quiet while music plays; nothing is drawn under it meanwhile (no
        // lyrics or progress moving unseen), and each page comes back as it was.
        CompositionLocalProvider(LocalTvFocusMemory provides memory) { AmbientHost(onTv = true) { Box(Modifier.fillMaxSize()) {
            // Prism's Aura behind every place and page: the frost of what's playing (or played last).
            TvAura()
            // The side navigation stays put while the places change beside it (focus moves from it into the new place);
            // each place keeps its own scroll and focus.
            if (top == null) TvNavFrame(section, pick, focusNav = false, now = playingNow?.let { it.title to it.thumbnail }, onNowPlaying = { nav.go(TvRoute.Player) }) {
                holder.SaveableStateProvider(sectionKey) {
                    CompositionLocalProvider(LocalTvScreen provides sectionKey) { TvPlace(section, nav, pick) }
                }
            }
            else holder.SaveableStateProvider(top.key) {
                CompositionLocalProvider(LocalTvScreen provides top.key) {
                    when (top) {
                        TvRoute.Player -> TvPlayerPage(nav)
                        TvRoute.Lyrics -> TvLyricsPage(nav)
                        TvRoute.Video -> TvVideoPage(nav)
                        is TvRoute.Collection -> TvCollectionPage(top.item, nav)
                        is TvRoute.Artist -> TvArtistPage(top.id, nav)
                        is TvRoute.Pair -> if (top.firstRun) TvPairPage(top.signIn, nav) { nav.firstRunDone() } else TvPairPage(top.signIn, nav)
                        TvRoute.Welcome -> TvWelcomePage(nav)
                        TvRoute.HomeEditor -> TvHomeEditorPage(nav)
                        is TvRoute.Mood -> TvMoodPage(top.item, nav)
                    }
                }
            }
            // A phone bringing its Prism here: a card in the corner over any screen (never takes focus).
            TvBringBanner()
        } } }
    }
}

/**
 * The side navigation beside a top-level place's [content]. [focusNav]: focus opens on the picked place's item (while
 * a place has nothing to focus yet); otherwise the place's own first item takes it. While something plays ([now]) it
 * ends with "Now playing" (its cover, and its title when open), the way back to the player from any place.
 */
@Composable
fun TvNavFrame(
    section: TvSection,
    onSection: (TvSection) -> Unit,
    focusNav: Boolean,
    /** What's playing (its title and cover), for the navigation's "Now playing"; null with nothing lined up. */
    now: Pair<String, String?>? = null,
    onNowPlaying: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    // Entering the navigation (Left from a place) lands on the place being shown.
    val current = remember { androidx.compose.ui.focus.FocusRequester() }
    val scheme = MaterialTheme.colorScheme
    val light = tvLight()
    val itemColors = androidx.tv.material3.NavigationDrawerItemDefaults.colors(
        containerColor = androidx.compose.ui.graphics.Color.Transparent, contentColor = scheme.onSurfaceVariant,
        selectedContainerColor = TvGlassFill, selectedContentColor = scheme.onSurface,
        focusedContainerColor = scheme.onSurface, focusedContentColor = scheme.surface,
        focusedSelectedContainerColor = scheme.onSurface, focusedSelectedContentColor = scheme.surface,
    )
    val itemBorder = androidx.tv.material3.NavigationDrawerItemDefaults.border(focusedBorder = tvFocusBorder(androidx.compose.foundation.shape.CircleShape, TV_RING_THIN))
    Box(Modifier.fillMaxSize()) {
        // Over the place (a scrim behind it while open), not beside it: the place isn't laid out again on every frame of
        // the navigation opening and closing.
        androidx.tv.material3.ModalNavigationDrawer(
            scrimBrush = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)),
            drawerContent = {
                // Its own focus key: moving through it never counts as focus inside a place.
                CompositionLocalProvider(LocalTvScreen provides NAV_SCREEN) {
                    Column(
                        // Dark glass all the way across (open, it lies over the place: the place mustn't show through its names).
                        Modifier.fillMaxHeight()
                            .background(TvPanelFill.copy(alpha = 1f))
                            .padding(vertical = TV_SAFE_V, horizontal = 12.dp).selectableGroup()
                            .focusRestorerTo(current).testTag(TAG_NAV),
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    ) {
                        for (s in TvSection.entries) {
                            NavigationDrawerItem(
                                selected = section == s,
                                onClick = { onSection(s) },
                                leadingContent = { Icon(s.icon(), contentDescription = null) },
                                colors = itemColors,
                                border = itemBorder,
                                // Where you are: the split light's mark at its edge (as the phone's tab bar).
                                modifier = (if (s == section) Modifier.focusRequester(current) else Modifier)
                                    .tvCurrentMark(s == section, light)
                                    .tvItem("$TAG_NAV/${s.name}", entry = focusNav && s == section),
                            ) { Text(s.label()) }
                        }
                        if (now != null) {
                            androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 16.dp))
                            // Reddit (1.8.1): the song's title was cut off at the bottom here. The item leaves its two
                            // lines 32 dp (its height less its padding), so they're sized to that, whatever the text size.
                            val density = androidx.compose.ui.platform.LocalDensity.current
                            val body = MaterialTheme.typography.bodyMedium
                            fun line(size: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) = with(density) {
                                body.copy(fontSize = size.toSp(), lineHeight = height.toSp(), platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false))
                            }
                            NavigationDrawerItem(
                                selected = false,
                                onClick = onNowPlaying,
                                colors = itemColors,
                                border = itemBorder,
                                leadingContent = {
                                    com.prism.music.ui.components.Artwork(
                                        now.second, Modifier.size(28.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp), size = 96,
                                    )
                                },
                                supportingContent = { Text(now.first, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = line(11.dp, 14.dp)) },
                                modifier = Modifier.tvItem(TAG_NAV_NOW),
                            ) { Text(tr(R.string.now_playing), maxLines = 1, style = line(14.dp, 16.dp)) }
                        }
                    }
                }
            },
            // The place starts beside the closed navigation's icons.
            content = { Box(Modifier.fillMaxSize().padding(start = TV_RAIL)) { CompositionLocalProvider(LocalTvNavFocus provides current) { content() } } },
        )
    }
}

/** The side navigation's place being shown, for a screen whose Left should open the navigation (Home's hero). */
val LocalTvNavFocus = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.focus.FocusRequester?> { null }

/** Test tag: the side navigation's "Now playing". */
const val TAG_NAV_NOW = "tv_nav/now"

/** One top-level place. */
@Composable
private fun TvPlace(section: TvSection, nav: TvNav, onSection: (TvSection) -> Unit) {
    Box(Modifier.fillMaxSize().testTag("$TAG_PLACE/${section.name}")) {
        when (section) {
            TvSection.HOME -> TvHomePlace(nav) { onSection(TvSection.SEARCH) }
            TvSection.SEARCH -> TvSearchPlace(nav)
            TvSection.LIBRARY -> TvLibraryPlace(nav)

            TvSection.SETTINGS -> TvSettingsPlace(nav)
        }
    }
}

private val TV_SAFE_V = 27.dp
/** The closed navigation's width (its icons and their margins): where the places start. */
private val TV_RAIL = 80.dp
/** Whether the TV's welcome (sign in with the phone) shows now: once per TV, and only signed out. */
fun tvWelcomeDue(welcomed: Boolean, signedIn: Boolean): Boolean = !welcomed && !signedIn

/** The side navigation's own focus key. */
private const val NAV_SCREEN = "nav"

/** Focus coming into this group goes to [target] (the navigation's current place), whatever was focused in it before. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun Modifier.focusRestorerTo(target: androidx.compose.ui.focus.FocusRequester): Modifier =
    this.focusProperties { onEnter = { target.requestFocus() } }.focusGroup()
/** Test tags (TV in-app tests): the side navigation, its items ("tv_nav/HOME"), and the shown place ("tv_place/HOME"). */
const val TAG_NAV = "tv_nav"
const val TAG_PLACE = "tv_place"

// ============================================================================ TvSettingsPages.kt

/** One setting's action on the TV: a switch flips, a choice opens its list. */
internal sealed interface TvSettingAction {
    data class Flip(val set: (Boolean) -> Unit, val now: Boolean) : TvSettingAction
    data class Choose(val options: List<Pair<String, () -> Unit>>) : TvSettingAction
    data class Run(val run: () -> Unit) : TvSettingAction
}

/** A setting with what OK does on it. */
internal class TvSettingRow(val setting: TvSetting, val action: TvSettingAction)

/**
 * I10 (1.8.8.5, #611): "Translate into" on the TV, as the phone's Lyrics settings have it (Off, or a language). The TV
 * already drew a translation under each line, but only a phone could turn it on.
 */
internal fun tvTranslateRow(s: com.prism.music.data.prefs.AppSettings, prefs: com.prism.music.data.prefs.SettingsRepository): TvSettingRow {
    val off = com.prism.music.ui.screens.settings.LS_TRANSLATE_OFF
    val now = com.prism.music.ui.screens.settings.translateToMerged(s.lyrics.translate, s.lyrics.translateTo)
    val codes = listOf(off) + com.prism.music.ui.screens.settings.LS_TRANSLATE_LANGUAGES.map { it.first }
    return TvSettingRow(
        TvSetting(tr(R.string.translate_into), com.prism.music.ui.screens.settings.translateLabel(now), info = tr(R.string.for_songs_in_another_language_machine)),
        TvSettingAction.Choose(codes.map { code ->
            com.prism.music.ui.screens.settings.translateLabel(code) to {
                if (code == off) prefs.setLyricsTranslate(false) else { prefs.setLyricsTranslateTo(code); prefs.setLyricsTranslate(true) }
            }
        }),
    )
}

/** The crossfade lengths offered on the TV (the phone's slider goes 1 to [com.prism.music.data.prefs.MAX_CROSSFADE_SECONDS] s). */
internal val TV_CROSSFADE_SECONDS = listOf(2, 4, 6, 8, 10, 12, 15, 20, 25, com.prism.music.data.prefs.MAX_CROSSFADE_SECONDS)

/**
 * #617 (1.8.8.5): Crossfade on the TV, under Sound. The phone's four faces (Off, Automatic, Fixed length, Automix) on
 * the same stored settings ([com.prism.music.ui.screens.SoundChoices.setCrossfade]); with a fixed length, its Length row
 * follows (a list of lengths, the TV having no slider; a length set on the phone that isn't listed is offered too).
 */
internal fun tvCrossfadeRows(s: com.prism.music.data.prefs.AppSettings, prefs: com.prism.music.data.prefs.SettingsRepository): List<TvSettingRow> {
    val choices = com.prism.music.ui.screens.SoundChoices
    val now = choices.crossfade(s)
    val seconds: (Int) -> String = { com.prism.music.ui.screens.settings.ListeningResets.seconds(it) }
    return buildList {
        add(
            TvSettingRow(
                TvSetting(tr(R.string.crossfade), now.label, info = com.prism.music.ui.screens.settings.crossfadeInfo(null)),
                TvSettingAction.Choose(com.prism.music.ui.screens.Crossfade.entries.map { x -> x.label to { choices.setCrossfade(prefs, x) } }),
            ),
        )
        // As on the phone: hidden with Off, Automatic and Automix (the last two work the length out for each pair).
        if (now == com.prism.music.ui.screens.Crossfade.FIXED) add(
            TvSettingRow(
                TvSetting(tr(R.string.length), seconds(s.mix.seconds)),
                TvSettingAction.Choose((TV_CROSSFADE_SECONDS + s.mix.seconds).distinct().sorted().map { n -> seconds(n) to { prefs.setMixSeconds(n) } }),
            ),
        )
    }
}

/** The TV's Sound group (its nearest to the phone's Playback): quality, same loudness, then Crossfade and its length. */
internal fun tvSoundRows(s: com.prism.music.data.prefs.AppSettings, prefs: com.prism.music.data.prefs.SettingsRepository): List<TvSettingRow> = listOf(
    TvSettingRow(
        TvSetting(tr(R.string.tv_sound_quality), s.audioQuality.label),
        TvSettingAction.Choose(AudioQuality.entries.map { q -> q.label to { prefs.setAudioQuality(q) } }),
    ),
    TvSettingRow(TvSetting(tr(R.string.tv_same_loudness), on = s.normalize, info = tr(R.string.tv_same_loudness_info)), TvSettingAction.Flip({ prefs.setNormalize(it) }, s.normalize)),
) + tvCrossfadeRows(s, prefs)

/** Choices offered for the lyrics' size and Prism's text size (as on the phone's Text size). */
private val SIZES = listOf(0.85f, 1f, 1.15f, 1.3f)
private val LYRICS_SIZES = listOf(0.75f, 1f, 1.25f, 1.5f)
private val AMBIENT_MINUTES = listOf(1, 3, 5, 10)
/** The background's steps, lighter to darkest ([com.prism.music.data.prefs.TvPrefs.backdropDim]). */
internal val TV_BACKDROP_DIMS = (com.prism.music.data.prefs.TvPrefs.DIM_LIGHTER..com.prism.music.data.prefs.TvPrefs.DIM_DARKEST).toList()

internal fun tvBackdropLabel(dim: Int): String = tr(
    when (dim) {
        -1 -> R.string.tv_backdrop_lighter
        1 -> R.string.tv_backdrop_darker
        2 -> R.string.tv_backdrop_much_darker
        3 -> R.string.tv_backdrop_darkest
        else -> R.string.tv_backdrop_as_it_comes
    },
)

/**
 * Settings on the TV (1.8.0, plan §2): the short TV set, on the same settings as the phone (one Prism). Groups on the
 * left, a group's settings on the right; OK flips a switch or opens a choice's list (a panel at the right); a
 * setting's explanation is behind its ⓘ, never shown as a note.
 */
@Composable
fun TvSettingsPlace(nav: TvNav) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.flow.collectAsState()
    var group by rememberSaveable { mutableIntStateOf(0) }
    var choosing by remember { mutableStateOf<Pair<String, List<Pair<String, () -> Unit>>>?>(null) }
    var info by remember { mutableStateOf<TvSetting?>(null) }
    var pickingLight by remember { mutableStateOf(false) }
    var pickingLyricsStyle by remember { mutableStateOf(false) }
    val say: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    // For an answer that may come after Settings has closed.
    val app = context.applicationContext
    val sayLater: (String) -> Unit = { Toast.makeText(app, it, Toast.LENGTH_LONG).show() }
    fun percent(v: Float) = tr(R.string.tv_percent, (v * 100).toInt())
    // #535: what the caches hold, read off the main thread (again after a clear).
    var cacheVersion by remember { mutableIntStateOf(0) }
    val cacheBytes by androidx.compose.runtime.produceState<Long?>(null, cacheVersion) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.caches.bytes() }
    }

    val groups: List<Pair<TvSettingGroup, List<TvSettingRow>>> = listOf(
        TvSettingGroup(tr(R.string.account), PrismIcons.Person, emptyList()) to buildList {
            if (settings.isLoggedIn) add(TvSettingRow(TvSetting(tr(R.string.tv_signed_in_as, settings.accountName.ifBlank { settings.accountEmail }), settings.accountEmail.takeIf { it.isNotBlank() }), TvSettingAction.Run {}))
            // Not signed in: OK signs in with the phone (it isn't a row that does nothing).
            else add(TvSettingRow(TvSetting(tr(R.string.tv_not_signed_in), tr(R.string.tv_sign_in_with_phone)), TvSettingAction.Run { nav.go(TvRoute.Pair(signIn = true)) }))
            add(TvSettingRow(TvSetting(tr(R.string.tv_sign_in_with_phone)), TvSettingAction.Run { nav.go(TvRoute.Pair(signIn = true)) }))
            add(TvSettingRow(TvSetting(tr(R.string.tv_phone_as_remote)), TvSettingAction.Run { nav.go(TvRoute.Pair(signIn = false)) }))
            if (settings.isLoggedIn) add(TvSettingRow(TvSetting(tr(R.string.sign_out)), TvSettingAction.Choose(listOf(tr(R.string.sign_out) to { tvSignOut(c) }))))
        },
        TvSettingGroup(tr(R.string.language), PrismIcons.Translate, emptyList()) to listOf(
            TvSettingRow(
                TvSetting(tr(R.string.language), AppLanguage.picked(context).takeIf { it.isNotBlank() }?.let(AppLanguage::nativeName) ?: tr(R.string.tv_language_tv)),
                TvSettingAction.Choose(listOf(tr(R.string.tv_language_tv) to { AppLanguage.pick(context, AppLanguage.PHONE) }) + AppLanguage.available.map { tag -> AppLanguage.nativeName(tag) to { AppLanguage.pick(context, tag) } }),
            ),
        ),
        TvSettingGroup(tr(R.string.sound), PrismIcons.Equalizer, emptyList()) to tvSoundRows(settings, c.settings),
        TvSettingGroup(tr(R.string.lyrics), PrismIcons.Lyrics, emptyList()) to listOf(
            TvSettingRow(
                TvSetting(tr(R.string.tv_lyrics_size), percent(settings.tv.lyricsScale)),
                TvSettingAction.Choose(LYRICS_SIZES.map { v -> percent(v) to { c.settings.setTvLyricsScale(v) } }),
            ),
            // The phone's own lyrics style, with a live example of each (TvLyricsStyleChoice).
            TvSettingRow(TvSetting(tr(R.string.lyrics_style), settings.lyricsLook.style.label), TvSettingAction.Run { pickingLyricsStyle = true }),
            // How dark the background is behind the player and lyrics (1.8.1, Reddit); as it comes unless picked.
            TvSettingRow(
                TvSetting(tr(R.string.tv_backdrop), tvBackdropLabel(settings.tv.backdropDim), info = tr(R.string.tv_backdrop_info)),
                TvSettingAction.Choose(TV_BACKDROP_DIMS.map { d -> tvBackdropLabel(d) to { c.settings.setTvBackdropDim(d) } }),
            ),
            TvSettingRow(
                TvSetting(tr(R.string.lyrics_source), settings.lyricsSources.firstOrNull()?.label),
                TvSettingAction.Choose(settings.lyricsSources.map { s -> s.label to { c.settings.setLyricsOrder(listOf(s) + settings.lyrics.order.filter { it != s }) } }),
            ),
            tvTranslateRow(settings, c.settings),
        ),
        TvSettingGroup(tr(R.string.tv_ambient_screen), PrismIcons.Moon, emptyList()) to listOf(
            TvSettingRow(
                TvSetting(tr(R.string.tv_ambient_screen), if (settings.tv.ambientMinutes == 0) tr(R.string.never) else tr(R.string.tv_ambient_after, settings.tv.ambientMinutes), info = tr(R.string.tv_ambient_info)),
                TvSettingAction.Choose(AMBIENT_MINUTES.map { m -> tr(R.string.tv_ambient_after, m) to { c.settings.setTvAmbientMinutes(m) } } + (tr(R.string.never) to { c.settings.setTvAmbientMinutes(0) })),
            ),
        ),
        // Home's rows: shown or hidden, in what order (also from the end of Home itself); the editor is TvHomeEditor.
        TvSettingGroup(tr(R.string.home), PrismIcons.Home, emptyList()) to listOf(
            TvSettingRow(
                TvSetting(tr(R.string.customize_home), TvHomeLayout.hiddenCount(settings.tv.homeLayout, settings.home.layout).takeIf { it > 0 }?.let { tr(R.string.tv_home_hidden_count, it) }),
                TvSettingAction.Run { nav.go(TvRoute.HomeEditor) },
            ),
        ),
        TvSettingGroup(tr(R.string.text_size), PrismIcons.Visible, emptyList()) to listOf(
            TvSettingRow(TvSetting(tr(R.string.text_size), percent(settings.textScale)), TvSettingAction.Choose(SIZES.map { v -> percent(v) to { c.settings.setTextScale(v) } })),
        ),
        // The highlights' light: Spectrum or White light (monochrome), the phone's own Color setting.
        TvSettingGroup(tr(R.string.colors), PrismIcons.Palette, emptyList()) to listOf(
            TvSettingRow(TvSetting(tr(R.string.colors), settings.lightStyle.label), TvSettingAction.Run { pickingLight = true }),
        ),
        // #535: TV boxes have little room (8 GB); the caches can be emptied here, with OK on a confirmation.
        TvSettingGroup(tr(R.string.tv_storage), PrismIcons.Delete, emptyList()) to listOf(
            TvSettingRow(
                TvSetting(tr(R.string.clear_cache), cacheBytes?.let { tr(R.string.using, com.prism.music.data.AppCaches.size(it)) }, info = tr(R.string.clear_cache_info)),
                TvSettingAction.Choose(
                    listOf(
                        tr(R.string.clear_cache) to {
                            c.scope.launch {
                                val freed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.caches.clear() }
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    sayLater(tr(R.string.cache_cleared, com.prism.music.data.AppCaches.size(freed)))
                                    cacheVersion++
                                }
                            }
                        },
                    ),
                ),
            ),
        ),
        TvSettingGroup(tr(R.string.about_3), PrismIcons.Info, emptyList()) to listOf(
            TvSettingRow(TvSetting(tr(R.string.tv_version, BuildConfig.VERSION_NAME)), TvSettingAction.Run {}),
            TvSettingRow(TvSetting(tr(R.string.check_for_updates)), TvSettingAction.Run { scope.launch { say(runCatching { c.updates.checkNow()?.let { tr(R.string.tv_update_ready, it) } ?: tr(R.string.you_re_up_to_date) }.getOrElse { it.message ?: tr(R.string.you_re_up_to_date) }) } }),
        ),
    )
    val rows = groups.getOrNull(group)?.second.orEmpty()
    Box(Modifier.fillMaxSize()) {
        TvSettingsScreen(
            groups.map { (g, r) -> g.copy(settings = r.map { it.setting }) },
            group, { group = it },
            onSetting = { i ->
                when (val a = rows.getOrNull(i)?.action) {
                    is TvSettingAction.Flip -> a.set(!a.now)
                    is TvSettingAction.Choose -> choosing = rows[i].setting.title to a.options
                    is TvSettingAction.Run -> a.run()
                    null -> Unit
                }
            },
            onInfo = { i -> info = rows.getOrNull(i)?.setting },
        )
        choosing?.let { (title, options) ->
            BackHandler { choosing = null }
            TvPanelBox(LocalTvScreen.current + "/choice") {
                TvActionPanel(title, options.map { (label, pick) -> TvAction(label, PrismIcons.Check) { pick(); choosing = null } })
            }
        }
        if (pickingLight) {
            BackHandler { pickingLight = false }
            TvPanelBox(LocalTvScreen.current + "/light") { TvLightChoice(settings.lightStyle) { c.settings.setLightStyle(it); pickingLight = false } }
        }
        if (pickingLyricsStyle) {
            BackHandler { pickingLyricsStyle = false }
            // As the phone's "Start from": the style with its own parts (motion, glow, weight).
            TvPanelBox(LocalTvScreen.current + "/lyricsstyle") {
                TvLyricsStyleChoice(settings.lyricsLook.style) { c.settings.setLyricsStartFrom(it); pickingLyricsStyle = false }
            }
        }
        info?.let { s ->
            BackHandler { info = null }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                TvPanelBox(LocalTvScreen.current + "/info") {
                    TvInfoCard(s.title, s.info.orEmpty(), Modifier.align(Alignment.Center).tvItem("$TAG_SETTINGS/infoclose", entry = true).clickable { info = null })
                }
            }
        }
    }
}

/** A panel's own focus memory (a screen key of its own). */
@Composable
private fun TvPanelBox(screen: String, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val memory = LocalTvFocusMemory.current
    remember(screen) { memory.opening(screen); true }
    // Focus stays in the panel (Settings' rows behind it can't be reached and pressed unseen).
    androidx.compose.runtime.CompositionLocalProvider(LocalTvScreen provides screen) { Box(Modifier.fillMaxSize().tvHoldsFocus(), content = content) }
}

// ============================================================================ TvTheme.kt

/**
 * Prism TV's theme (1.8.0): the phone's own [PrismTheme] (accent, Look colors, fonts) in its dark form, since TVs are
 * watched in dim rooms, with Compose for TV's theme laid over it in the same colors. Shared drawing (artwork, lyrics,
 * backgrounds) keeps reading Material 3; the TV's focus cards and side navigation read Compose for TV's.
 */
@Composable
fun TvTheme(content: @Composable () -> Unit) {
    val settings by LocalContainer.current.settings.flow.collectAsState()
    TvTheme(settings, content)
}

/** [TvTheme] on given [settings] (the design pages and tests draw TV screens without the app around them). */
@Composable
fun TvTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val dark = remember(settings) { if (settings.themeMode == ThemeMode.DARK) settings else settings.copy(themeMode = ThemeMode.DARK) }
    PrismTheme(dark, artworkColor = null) {
        val m3 = androidx.compose.material3.MaterialTheme.colorScheme
        val type = androidx.compose.material3.MaterialTheme.typography
        val scheme = remember(m3) { tvScheme(m3) }
        val typography = remember(type) { tvTypography(type) }
        androidx.tv.material3.MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}

/** Material 3's colors in Compose for TV's scheme (the same roles; TV adds [border] for focus rings). */
internal fun tvScheme(m: androidx.compose.material3.ColorScheme): androidx.tv.material3.ColorScheme = androidx.tv.material3.darkColorScheme(
    primary = m.primary, onPrimary = m.onPrimary, primaryContainer = m.primaryContainer, onPrimaryContainer = m.onPrimaryContainer,
    inversePrimary = m.inversePrimary,
    secondary = m.secondary, onSecondary = m.onSecondary, secondaryContainer = m.secondaryContainer, onSecondaryContainer = m.onSecondaryContainer,
    tertiary = m.tertiary, onTertiary = m.onTertiary, tertiaryContainer = m.tertiaryContainer, onTertiaryContainer = m.onTertiaryContainer,
    background = m.background, onBackground = m.onBackground,
    surface = m.surface, onSurface = m.onSurface, surfaceVariant = m.surfaceVariant, onSurfaceVariant = m.onSurfaceVariant,
    surfaceTint = m.surfaceTint, inverseSurface = m.inverseSurface, inverseOnSurface = m.inverseOnSurface,
    error = m.error, onError = m.onError, errorContainer = m.errorContainer, onErrorContainer = m.onErrorContainer,
    border = m.outline, borderVariant = m.outlineVariant, scrim = m.scrim,
)

/** Prism's type (its font and the listener's text size) in Compose for TV's styles. */
internal fun tvTypography(t: androidx.compose.material3.Typography): androidx.tv.material3.Typography = androidx.tv.material3.Typography(
    displayLarge = t.displayLarge, displayMedium = t.displayMedium, displaySmall = t.displaySmall,
    headlineLarge = t.headlineLarge, headlineMedium = t.headlineMedium, headlineSmall = t.headlineSmall,
    titleLarge = t.titleLarge, titleMedium = t.titleMedium, titleSmall = t.titleSmall,
    bodyLarge = t.bodyLarge, bodyMedium = t.bodyMedium, bodySmall = t.bodySmall,
    labelLarge = t.labelLarge, labelMedium = t.labelMedium, labelSmall = t.labelSmall,
)

/**
 * TV design's overscan-safe margins (plan §3): 48 dp at the sides, 27 dp at the top and bottom. Nothing a listener
 * needs to read or reach is drawn outside them; backgrounds may run to the edges.
 */
val TvSafe = PaddingValues(horizontal = 48.dp, vertical = 27.dp)
