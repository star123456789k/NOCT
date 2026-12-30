package com.prism.music.ui.tv

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.BatteryManager
import android.service.dreams.DreamService
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.innertube.SearchFilter
import com.prism.music.data.innertube.SearchRank
import com.prism.music.data.innertube.TopSearch
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.MoodItem
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.SongItem
import com.prism.music.playback.CarLyricsCard
import com.prism.music.tr
import com.prism.music.ui.components.Artwork
import com.prism.music.ui.player.rememberLyricsState
import com.prism.music.ui.screens.RecentSearches
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import java.text.DateFormat
import java.util.Date
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * When the listener last touched the screen or pressed a key ([touched] from the activities' onUserInteraction), for the
 * ambient screen to know the room has gone quiet.
 */
object Idle {
    @Volatile var lastInput: Long = System.currentTimeMillis()
        private set
    /** The ambient screen is showing: the next key only wakes it (it doesn't also press what's under it). */
    @Volatile var ambient: Boolean = false
        internal set
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun touched() {
        lastInput = System.currentTimeMillis()
        listeners.forEach { it() }
    }

    /** Coming back to Prism counts as the remote in hand: the quiet starts over (the ambient screen waits again). */
    fun reset() { lastInput = System.currentTimeMillis() }

    /** Pages that keep the ambient screen away while they're open ([HoldsAmbient]): pairing, typing a search. */
    @Volatile var holds = 0
        private set

    @Synchronized internal fun hold(on: Boolean) {
        holds = (holds + if (on) 1 else -1).coerceAtLeast(0)
        // Let go: the quiet counts from now.
        if (!on) reset()
    }

    internal fun listen(l: () -> Unit) = listeners.add(l)
    internal fun stop(l: () -> Unit) = listeners.remove(l)
}

/**
 * Keeps the ambient screen away while this is shown (it'd take the page's place: a pairing page closed, a search being
 * typed on the TV's keyboard, whose keys don't come through Prism, lost).
 */
@Composable
fun HoldsAmbient() {
    androidx.compose.runtime.DisposableEffect(Unit) {
        Idle.hold(true)
        onDispose { Idle.hold(false) }
    }
}

/** How often the ambient screen checks the time since the last input. */
private const val CHECK_MS = 5_000L

/** Whether the ambient screen should show now: music playing, [allowed], and [minutes] since the last input (0: never). */
fun ambientDue(playing: Boolean, allowed: Boolean, minutes: Int, idleMs: Long): Boolean =
    playing && allowed && minutes > 0 && idleMs >= minutes * 60_000L

/**
 * Whether the ambient screen may come at all (and, while music plays, the screen is kept on for it): a TV unless it's
 * set to Never ([minutes] 0: the TV's own screensaver then, never a screen kept on for good); a phone in desk mode
 * while charging. Never over a music video or Sing, which are what the listener is watching.
 */
fun ambientAllowed(onTv: Boolean, minutes: Int, deskMode: Boolean, charging: Boolean, video: Boolean, singing: Boolean): Boolean =
    minutes > 0 && (onTv || (deskMode && charging)) && !video && !singing

/**
 * Whether the screen is kept on: while something plays and the ambient screen may come (it's that, not the TV's
 * screensaver, that shows), and on a TV while a music video or Sing plays, which the ambient screen never covers and the
 * TV's own screensaver or sleep timer mustn't either (the owner's TV covered the video).
 */
fun keepScreenOn(playing: Boolean, allowed: Boolean, onTv: Boolean, video: Boolean, singing: Boolean): Boolean =
    playing && (allowed || (onTv && (video || singing)))

/** The slow drift that keeps the ambient screen burn-in safe: a few dp, one loop every several minutes. */
fun ambientDrift(nowMs: Long): DpOffset {
    val t = nowMs / 1000.0
    return DpOffset((14 * sin(t / 420.0 * 2 * Math.PI)).dp, (10 * sin(t / 300.0 * 2 * Math.PI)).dp)
}

/**
 * The ambient screen over everything, when it's due: on a TV after [TvPrefs.ambientMinutes] with no remote while music
 * plays; on a phone in desk mode (#265: switched on, charging, playing). While it's allowed and music plays the screen
 * stays on (it's the ambient screen that shows, not the TV's screensaver over the lyrics), and on a TV while a video or
 * Sing plays ([keepScreenOn]); paused, the screen may sleep.
 * The first key or touch only brings back what was there. On a TV the screens are [content], not drawn while the
 * ambient screen shows (nothing moves unseen under it); they come back as they were.
 */
@Composable
fun AmbientHost(onTv: Boolean, content: (@Composable () -> Unit)? = null) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val settings by c.settings.flow.collectAsState()
    val playing by c.player.isPlaying.collectAsState()
    val video by c.player.videoMode.collectAsState()
    // A phone asks about charging only while desk mode is on (off, this costs nothing).
    val desk = !onTv && settings.tv.deskMode
    val charging by produceState(false, desk) {
        while (desk) { value = isCharging(context); delay(CHECK_MS * 6) }
    }
    val allowed = ambientAllowed(onTv, settings.tv.ambientMinutes, settings.tv.deskMode, charging, video, singing = false)
    // The window's own flag (the player sets the view's for videos, #169): neither turns the other off. Held by name
    // (#616): the car's "Keep the screen on" holds the same flag, and neither lets go of the other's.
    com.prism.music.ui.KeepScreenOnWhile(keepScreenOn(playing, allowed, onTv, video, singing = false), "ambient")
    var shown by remember { mutableStateOf(false) }
    var input by remember { mutableLongStateOf(Idle.lastInput) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val l: () -> Unit = { input = Idle.lastInput; shown = false }
        Idle.listen(l)
        onDispose { Idle.stop(l) }
    }
    // The quiet only counts while Prism is on screen: away from it (another app, the TV's home) and back, it starts over
    // (the release check: the ambient screen came up the moment Prism was back).
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_START) Idle.reset() }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o) }
    }
    LaunchedEffect(allowed, playing, settings.tv.ambientMinutes, input) {
        if (!allowed || !playing) { shown = false; return@LaunchedEffect }
        while (true) {
            val here = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
            if (here && Idle.holds == 0 && ambientDue(true, true, settings.tv.ambientMinutes, System.currentTimeMillis() - Idle.lastInput)) { shown = true; break }
            if (!here || Idle.holds > 0) Idle.reset()
            delay(CHECK_MS)
        }
    }
    androidx.compose.runtime.SideEffect { Idle.ambient = shown }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Idle.ambient = false } }
    if (!shown || !onTv) content?.invoke()
    // Back never reaches the activity's keys (Android's own back handling, 13 and later): while the ambient screen
    // shows it only wakes it, ahead of the pages' Back (registered after theirs, so it's asked first).
    if (shown && onTv) androidx.activity.compose.BackHandler { Idle.touched() }
    if (shown) {
        val ambient: @Composable () -> Unit = {
            TvTheme(settings) {
                AmbientNow(c, Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { Idle.touched() } })
            }
        }
        // A phone: a window of its own over all of Prism (Back or a tap brings Prism back). A TV: drawn over the
        // screens, so the remote's keys keep going through the activity.
        if (onTv) ambient()
        else androidx.compose.ui.window.Dialog(
            onDismissRequest = { Idle.touched() },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            content = ambient,
        )
    }
}

/** What the ambient screen shows now: the song, the line being sung (when it has lyrics), the time, drifting. */
@Composable
fun AmbientNow(c: AppContainer, modifier: Modifier = Modifier) {
    val now = rememberTvNow(c)
    val song by c.player.currentSong.collectAsState()
    val clock by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(CHECK_MS * 2) } }
    val time = remember(clock / 60_000) { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(clock)) }
    val accent = rememberTvAccent(now?.art)
    val line = song?.let { s ->
        val lyrics = rememberLyricsState(s)
        val lines = lyrics.lines
        val at by produceState(-1, lines) { while (true) { value = CarLyricsCard.lineAt(lines, c.player.lyricPosition); delay(500) } }
        lines.getOrNull(at)?.text?.takeIf { it.isNotBlank() }
    }
    val n = now ?: return
    TvAmbientScreen(n, line, time, modifier, drift = ambientDrift(clock), accent = accent)
}

private fun isCharging(context: android.content.Context): Boolean =
    context.getSystemService(BatteryManager::class.java)?.isCharging == true

// ============================================================================ PrismDream.kt

/**
 * Prism's system screensaver (1.8.0, plan §2), where the TV (or phone) lets the listener pick one: the ambient screen
 * while music plays, and otherwise the Prism mark and the time, drifting (burn-in safe).
 */
class PrismDream : DreamService(), LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        val c = applicationContext.container
        setContentView(ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@PrismDream)
            setViewTreeSavedStateRegistryOwner(this@PrismDream)
            setContent { CompositionLocalProvider(LocalContainer provides c) { TvTheme { DreamContent() } } }
        })
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        registry.currentState = Lifecycle.State.RESUMED
    }

    override fun onDreamingStopped() {
        registry.currentState = Lifecycle.State.CREATED
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        registry.currentState = Lifecycle.State.DESTROYED
        super.onDetachedFromWindow()
    }
}

/** The screensaver's view: what's playing as the ambient screen, else the mark and the time. */
@Composable
fun DreamContent() {
    val c = LocalContainer.current
    val song by c.player.currentSong.collectAsState()
    if (song != null) { AmbientNow(c, Modifier.fillMaxSize().testTag(TAG_DREAM)); return }
    val clock by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(10_000) } }
    val drift = ambientDrift(clock)
    Box(Modifier.fillMaxSize().tvBackdrop(null, Color(0xFF050507)).testTag(TAG_DREAM), contentAlignment = Alignment.Center) {
        Column(Modifier.offset(drift.x * 3, drift.y * 3), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(160.dp))
            Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(clock)), style = MaterialTheme.typography.displayMedium, color = Color(0xFFD8D8DE).copy(alpha = 0.7f))
        }
    }
}

const val TAG_DREAM = "tv_dream"

// ============================================================================ TvAmbient.kt

/**
 * The ambient screen (TV, and the phone's desk mode #265): after a while with no remote while music plays, the
 * screen dims to the cover, the song and the line being sung on near-black, instead of the TV's own screensaver
 * covering the lyrics. Burn-in safe: everything drifts slowly ([drift], a few dp per minute) and nothing is bright
 * white. Any key goes back to where the listener was; the key itself does nothing else.
 */
@Composable
fun TvAmbientScreen(now: TvNow, line: String?, clock: String, modifier: Modifier = Modifier, drift: DpOffset = DpOffset.Zero, accent: Color? = null) {
    val ink = Color(0xFFD8D8DE)
    Box(modifier.fillMaxSize().tvBackdrop(accent?.copy(alpha = 0.5f), Color(0xFF050507)).testTag(TAG_AMBIENT)) {
        Text(clock, Modifier.align(Alignment.TopEnd).padding(TvSafe).offset(drift.x, drift.y), style = MaterialTheme.typography.headlineMedium, color = ink.copy(alpha = 0.6f))
        Column(Modifier.align(Alignment.Center).offset(drift.x, drift.y), horizontalAlignment = Alignment.CenterHorizontally) {
            Artwork(now.art, Modifier.size(240.dp), shape = RoundedCornerShape(16.dp), size = 544)
            Spacer(Modifier.height(24.dp))
            Text(now.title, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(now.artist, style = MaterialTheme.typography.titleLarge, color = ink.copy(alpha = 0.6f), maxLines = 1)
            if (line != null) {
                Spacer(Modifier.height(28.dp))
                Text(line, Modifier.widthIn(max = 760.dp), style = MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp, fontWeight = FontWeight.Medium), color = ink.copy(alpha = 0.85f), textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

const val TAG_AMBIENT = "tv_ambient"

// ============================================================================ TvBring.kt

/**
 * A phone bringing its Prism to this TV (1.8.0, [com.prism.music.connect.BringTransfer]): a card in the corner, over
 * any screen, never taking focus. How far it is, then "Your listening, likes and playlists are here", or, when it
 * didn't finish, that nothing here changed and to try again on the phone. It goes by itself.
 */
@Composable
fun TvBringBanner(modifier: Modifier = Modifier) {
    val c = LocalContainer.current
    val state by c.handoff.bringIn.collectAsState()
    val s = state ?: return
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp), contentAlignment = Alignment.TopEnd) {
        Column(Modifier.width(420.dp).tvGlass(RoundedCornerShape(18.dp), TvPanelFill).padding(20.dp).testTag(TAG_BRING)) {
            Text(
                when {
                    s.done -> tr(R.string.bring_received)
                    s.failed -> tr(R.string.bring_failed_tv)
                    else -> tr(R.string.bring_receiving, s.from)
                },
                style = MaterialTheme.typography.titleMedium, color = scheme.onSurface,
            )
            if (!s.failed) {
                Spacer(Modifier.height(12.dp))
                val size = { b: Long -> android.text.format.Formatter.formatShortFileSize(context, b) }
                TvProgress(if (s.done) 1f else s.fraction, size(s.got), size(s.total), Modifier.fillMaxWidth())
            }
        }
    }
}

const val TAG_BRING = "tv_bring"

// ============================================================================ TvBrowsePages.kt

/**
 * Searches typed (or said) lately: the phone's own list (one store, as Prism is one app on both), kept as the phone keeps
 * it ([RecentSearches.KEEP]: a TV search once cut the phone's 30 to 12). The TV shows the newest [RecentSearches.SHOWN].
 */
internal object TvSearchHistory {
    private fun prefs(context: Context) = context.getSharedPreferences("search", Context.MODE_PRIVATE)

    fun read(context: Context): List<String> = prefs(context).getString("q", "")!!.split("\n").filter { it.isNotBlank() }

    /** What the TV's Search lists. */
    fun shown(context: Context): List<String> = read(context).take(RecentSearches.SHOWN)

    fun add(context: Context, q: String) {
        val v = q.trim().takeIf { it.isNotBlank() } ?: return
        prefs(context).edit().putString("q", RecentSearches.add(read(context), v).joinToString("\n")).apply()
    }
}

/** How long typing pauses before the results are asked for (each key on a TV keyboard is slow; this keeps up). */
private const val TYPE_PAUSE_MS = 450L

/** The rows Search shows under the top result and the songs, in this order (as the phone's Top results). */
private val SEARCH_ROWS = listOf(SearchFilter.ALBUMS, SearchFilter.ARTISTS, SearchFilter.PLAYLISTS, SearchFilter.VIDEOS)

/**
 * Search (TV): typing on the TV's keyboard (results come as you type), or by voice (the microphone button opens the
 * TV's speech recognizer; the remote's own Assistant button works anywhere through "Play … on Prism"). The results
 * are the phone's Top results, leaned toward what the listener plays.
 */
@Composable
fun TvSearchPlace(nav: TvNav) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var typing by remember { mutableStateOf(false) }
    val recent = remember { mutableStateListOf<String>().apply { addAll(TvSearchHistory.shown(context)) } }
    var result by remember { mutableStateOf<TopSearch?>(null) }
    LaunchedEffect(query) {
        if (query.isBlank()) { result = null; return@LaunchedEffect }
        delay(TYPE_PAUSE_MS)
        val taste = runCatching { c.taste.searchTaste() }.getOrDefault(SearchRank.Taste.NONE)
        result = runCatching { withContext(Dispatchers.Default) { c.ytm.searchTop(query.trim(), taste) } }.getOrNull() ?: result
    }
    var submitted by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val submit: (String) -> Unit = { q ->
        query = q; typing = false; submitted++
        TvSearchHistory.add(context, q)
        recent.clear(); recent.addAll(TvSearchHistory.shown(context))
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(submit)
    }
    val r = result
    val songs = r?.sections?.firstOrNull { it.first == SearchFilter.SONGS }?.second.orEmpty().filterIsInstance<SongItem>()
    val rows = SEARCH_ROWS.mapNotNull { f -> r?.sections?.firstOrNull { it.first == f }?.second?.takeIf { it.isNotEmpty() }?.let { f to it } }
    val openIt: (BrowseItem) -> Unit = { item ->
        if (item is SongItem) { c.player.playSingle(item.song); nav.go(TvRoute.Player) }
        else open(c, nav, item, listOf(item), 0, query, radio = false) { scope.launch { it() } }
    }
    TvSearchScreen(
        query,
        onType = { typing = true },
        onVoice = {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, tr(R.string.tv_search_hint))
            runCatching { voice.launch(intent) }.onFailure { Toast.makeText(context, tr(R.string.tv_no_voice), Toast.LENGTH_LONG).show() }
        },
        recent = recent,
        onRecent = submit,
        top = r?.top?.toTvItem(),
        songs = songs.map { s -> TvSong(s.id, s.song.title, s.song.artistText, if (s.song.isLive) null else tvTime(s.song.durationSec * 1000L), s.song.thumbnail) },
        shelves = rows.map { (f, items) -> TvShelf(f.label, items.map { it.toTvItem() }) },
        onItem = { item ->
            val found = (listOfNotNull(r?.top) + rows.flatMap { it.second }).firstOrNull { it.id == item.id }
            if (found != null) openIt(found)
        },
        onSong = { s -> songs.firstOrNull { it.id == s.id }?.let(openIt) },
        typing = typing,
        onQueryChange = { query = it },
        onSubmit = { submit(query) },
        onStopTyping = { typing = false },
        submitted = submitted,
    )
}

/** Library's tabs, in order. */
enum class TvLibraryTab { PLAYLISTS, ALBUMS, ARTISTS, LIKED, HISTORY }

/**
 * Library (TV): your playlists (YouTube's and Prism's own), albums, artists, liked songs and history, as on the phone
 * (signed in, what YouTube Music keeps for the account; Prism's own lists in any case). View and play only.
 */
@Composable
fun TvLibraryPlace(nav: TvNav) {
    val c = LocalContainer.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(TvLibraryTab.PLAYLISTS) }
    val ytPlaylists by c.library.playlists.collectAsState()
    val ytAlbums by c.library.albums.collectAsState()
    val artists by c.library.artists.collectAsState()
    val prismLists by c.prismLibrary.lists.collectAsState()
    val savedPlaylists by c.prismLibrary.playlists.collectAsState()
    val savedAlbums by c.prismLibrary.albums.collectAsState()
    val liked by c.library.likedShown.collectAsState()
    val recent by c.library.recent.collectAsState()
    val items: List<BrowseItem> = remember(tab, ytPlaylists, ytAlbums, artists, prismLists, savedPlaylists, savedAlbums, liked, recent) {
        when (tab) {
            TvLibraryTab.PLAYLISTS -> (prismLists.map { it.item() } + savedPlaylists.map { it.item() } + ytPlaylists).distinctBy { it.id.removePrefix("VL") }
            TvLibraryTab.ALBUMS -> (savedAlbums.map { it.item() } + ytAlbums).distinctBy { it.id }
            TvLibraryTab.ARTISTS -> artists
            TvLibraryTab.LIKED -> liked.map(::SongItem)
            TvLibraryTab.HISTORY -> recent.distinctBy { it.id }.map(::SongItem)
        }
    }
    val labels = listOf(tr(R.string.playlists), tr(R.string.albums), tr(R.string.artists), tr(R.string.liked_songs), tr(R.string.history))
    val settings by c.settings.flow.collectAsState()
    TvLibraryScreen(
        labels, tab.ordinal, { tab = TvLibraryTab.entries[it] },
        items.map { it.toTvItem() },
        onItem = { item ->
            val i = items.indexOfFirst { it.id == item.id }
            if (i >= 0) open(c, nav, items[i], items, i, labels[tab.ordinal], radio = false) { scope.launch { it() } }
        },
        // Prism's own lists and history show signed out too; an empty tab says why, and how to fill it.
        empty = { TvLibraryEmpty(settings.isLoggedIn) { nav.go(TvRoute.Pair(signIn = true)) } },
    )
}

// ============================================================================ TvComponents.kt

/*
 * Prism TV's pieces (1.8.0): every TV screen is made of these, so focus looks and behaves the same everywhere. Prism's
 * look (TvLook): frosted glass at rest; what has focus grows a little, fills white and gets the split light round it
 * (the one thing that looks picked, seen from across a room). No glow or blur: cheap on slow TVs.
 */

/**
 * A row of cards' padding: the screen's 48 dp margin inside the row (so the first card's focus growth isn't cut off
 * at the row's edge), and room above and below for it.
 */
val TvRowPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 12.dp)

/** How much a focused card grows. */
private const val FOCUS_SCALE = 1.08f

/** A row's title (Quick picks, Your mixes…), above its cards. */
@Composable
fun TvRowTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
}

/**
 * A song, album, playlist, mix or artist in a row: its picture (round for artists), with the title and a quiet second
 * line below. Focused, it grows with the split light round it. OK opens or plays it; holding OK is [onLongClick].
 */
@Composable
fun TvCard(
    art: String?,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    width: Dp = 132.dp,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = if (round) CircleShape else TvShapes.card
    Column(Modifier.width(width)) {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier.fillMaxWidth().aspectRatio(1f),
            shape = CardDefaults.shape(shape),
            scale = CardDefaults.scale(focusedScale = FOCUS_SCALE),
            border = CardDefaults.border(focusedBorder = tvFocusBorder(shape)),
            // No fill of its own: the artwork's tile covers it (a whole card's area drawn twice per frame for nothing).
            colors = CardDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        ) {
            Artwork(art, Modifier.fillMaxSize(), shape = shape, size = 360)
        }
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A labeled button (Play, Shuffle, Sign in with your phone…) on frosted glass; [primary] is the screen's main action,
 * its label in the accent. Focused it fills white with the split light round it: one thing looks picked, never two.
 */
@Composable
fun TvButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, primary: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier,
        scale = ButtonDefaults.scale(focusedScale = 1.05f),
        colors = ButtonDefaults.colors(
            containerColor = TvGlassFill, contentColor = if (primary) scheme.primary else scheme.onSurface,
            focusedContainerColor = scheme.onSurface, focusedContentColor = scheme.surface,
        ),
        border = ButtonDefaults.border(focusedBorder = tvFocusBorder(CircleShape, TV_RING_THIN)),
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

/**
 * A round icon button (the player's controls); [big] is play/pause, on a frosted disc with the phone's play ring round
 * it (Settings → the ring on the play button). Focused, it fills white with the split light round it. [label] is what
 * TalkBack reads.
 */
@Composable
fun TvIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, big: Boolean = false, on: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val size = if (big) 72.dp else 52.dp
    val ring = big && com.prism.music.ui.theme.LocalAppSettings.current.view.playRing
    val light = tvRing()
    IconButton(
        onClick = onClick,
        modifier = modifier.size(size).then(if (ring) Modifier.border(TV_RING_THIN, light, CircleShape) else Modifier),
        scale = IconButtonDefaults.scale(focusedScale = 1.1f),
        colors = IconButtonDefaults.colors(
            containerColor = if (big) TvGlassFill else Color.Transparent,
            contentColor = if (on) scheme.primary else scheme.onSurface,
            focusedContainerColor = scheme.onSurface, focusedContentColor = scheme.surface,
        ),
        border = IconButtonDefaults.border(focusedBorder = tvFocusBorder(CircleShape, TV_RING_THIN)),
    ) {
        Icon(icon, label, Modifier.size(if (big) 36.dp else 26.dp))
    }
}

/**
 * One song in a list (an album, a playlist, the queue, search results): number or picture, title, artist, length. The
 * song playing has its number turned into the playing mark and its title in the split light, as on the phone.
 */
@Composable
fun TvSongRow(
    title: String,
    artist: String,
    length: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    art: String? = null,
    playing: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val light = tvLight()
    ListItem(
        selected = playing,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        interactionSource = interaction,
        scale = ListItemDefaults.scale(focusedScale = 1.02f),
        shape = ListItemDefaults.shape(TvShapes.card),
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent, selectedContainerColor = TvGlassFill, selectedContentColor = scheme.onSurface,
            focusedContainerColor = scheme.onSurface, focusedContentColor = scheme.surface,
            focusedSelectedContainerColor = scheme.onSurface, focusedSelectedContentColor = scheme.surface,
        ),
        border = ListItemDefaults.border(focusedBorder = tvFocusBorder(TvShapes.card, TV_RING_THIN)),
        leadingContent = when {
            art != null -> { { Artwork(art, Modifier.size(44.dp), shape = RoundedCornerShape(6.dp), size = 120) } }
            number != null && playing -> { { Box(Modifier.width(28.dp).testTag(TAG_PLAYING_MARK), contentAlignment = Alignment.Center) { Icon(PrismIcons.Equalizer, tr(R.string.now_playing), Modifier.size(20.dp)) } } }
            number != null -> { { Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { Text("$number", style = MaterialTheme.typography.titleSmall) } } }
            else -> null
        },
        headlineContent = {
            val style = MaterialTheme.typography.titleMedium
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = if (playing && !focused) style.copy(brush = light) else style)
        },
        supportingContent = { Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = length?.let { { Text(it, style = MaterialTheme.typography.bodyMedium) } },
    )
}

/** How far the song is: a thin line in the split light, with the time played and the song's length under it. */
@Composable
fun TvProgress(fraction: Float, played: String, total: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val light = tvLight()
    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(scheme.onSurface.copy(alpha = 0.18f))) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).clip(CircleShape).background(light))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(played, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            Text(total, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        }
    }
}
/** Test tag: the playing mark on the song playing in a list. */
const val TAG_PLAYING_MARK = "tv_playing_mark"

// ============================================================================ TvDevice.kt

/**
 * Prism TV (1.8.0): whether this device is a TV (Android TV / Google TV). One APK serves both: on a TV, Prism opens
 * [com.prism.music.TvActivity] and its own screens (`ui/tv`), never the phone's.
 */
object TvDevice {
    fun isTv(context: Context): Boolean =
        context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
}

// ============================================================================ TvFocus.kt

/*
 * Prism TV's focus rules (plan-1.8.0 §3), one helper each, so every TV screen follows them the same way:
 * - on entering a screen focus lands on a sensible item, never nothing ([entryFocus]);
 * - leaving a row or list and coming back returns to the item that had focus ([rememberedFocus]).
 * Back (overlay → up a level → leave Prism on Home) is the shell's ([TvRoot]); media keys reach the media session.
 */

/** How long [entryFocus] keeps asking: a screen's first item can take a few frames to be placed (lists, pictures). */
private const val ENTRY_TRIES = 40
private const val ENTRY_STEP_MS = 50L

/**
 * Takes focus when it first appears (the item a screen opens on). Asks again for a moment if it isn't placed yet;
 * once it has had focus it never takes it back (the listener has moved on).
 */
/**
 * Focus coming into a group by the D-pad (not given to one of its items: a page coming back puts it on the item left
 * there, and a group's own way in mustn't take it elsewhere, the release check).
 */
fun androidx.compose.ui.focus.FocusEnterExitScope.byDpad(): Boolean = requestedFocusDirection.let {
    it == androidx.compose.ui.focus.FocusDirection.Left || it == androidx.compose.ui.focus.FocusDirection.Right ||
        it == androidx.compose.ui.focus.FocusDirection.Up || it == androidx.compose.ui.focus.FocusDirection.Down
}

/**
 * A panel or card over a page: the D-pad keeps focus inside it (the release check: Left, Up or Down could leave it for a
 * control hidden behind it, which OK then pressed). It's closed with Back, or its own way.
 */
fun Modifier.tvHoldsFocus(): Modifier = this
    .then(Modifier.focusProperties { onExit = { cancelFocusChange() } })
    .then(Modifier.focusGroup())

@Composable
fun Modifier.entryFocus(key: Any? = Unit): Modifier {
    val requester = remember { FocusRequester() }
    var had by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        var i = 0
        while (!had && i++ < ENTRY_TRIES) {
            runCatching { requester.requestFocus() }
            delay(ENTRY_STEP_MS)
        }
    }
    return this.focusRequester(requester).onFocusChanged { if (it.hasFocus) had = true }
}

/**
 * A row or list that remembers which of its items had focus: coming back into it (D-pad from above or below, or
 * back from a page) lands there, not on its first item.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.rememberedFocus(): Modifier = this.focusRestorer()

/**
 * Which item had focus on each screen, so coming back to a screen (Back from the player, from an album) lands on the
 * item the listener left, not on the screen's first one. Lives as long as the TV app's screen.
 */
class TvFocusMemory {
    internal val lastFocused = HashMap<String, String>()
    /** Screens where something has taken focus since they were last opened. */
    internal val landed = HashSet<String>()

    /** [screen] is opening (again): its items may take focus anew. */
    fun opening(screen: String) { landed -= screen }
}

/** How long a screen waits for the item the listener left to take focus before its first item does instead. */
private const val RESTORE_WAIT_MS = 700L

val LocalTvFocusMemory = staticCompositionLocalOf { TvFocusMemory() }
/** The screen being drawn, as the key [TvFocusMemory] files its focus under ("section:HOME", "player", "album:…"). */
val LocalTvScreen = staticCompositionLocalOf { "" }

/**
 * A focusable item on a TV screen, named [tag] (its test tag too). It takes focus when the screen opens if it's the
 * screen's [entry] item, or, coming back to the screen, if it's the item that had focus when the listener left.
 */
@Composable
fun Modifier.tvItem(tag: String, entry: Boolean = false): Modifier {
    val memory = LocalTvFocusMemory.current
    val screen = LocalTvScreen.current
    val left = remember(screen) { memory.lastFocused[screen] }
    val takes = if (left != null) left == tag else entry
    // The item left isn't there any more (the row changed): the screen's first item, so focus is never nowhere.
    val fallback = entry && left != null && left != tag
    val requester = remember { FocusRequester() }
    if (fallback) LaunchedEffect(screen) {
        delay(RESTORE_WAIT_MS)
        if (screen !in memory.landed) runCatching { requester.requestFocus() }
    }
    return (if (takes) this.entryFocus(screen) else this)
        .focusRequester(requester)
        .onFocusChanged {
            if (it.isFocused) { memory.lastFocused[screen] = tag; memory.landed += screen }
        }
        .testTag(tag)
}

// ============================================================================ TvHomeMood.kt

/** A mood's or genre's shelves, kept for this run of Prism (Back and in again shows them at once). */
private val moodShelves = java.util.concurrent.ConcurrentHashMap<String, List<Shelf>>()

/**
 * A mood or genre's page on the TV (Home's Moods & genres tiles, 1.8.0): its YouTube shelves as rows, drawn as Home's
 * are (its name on top), each card opening or playing as on Home.
 */
@Composable
fun TvMoodPage(mood: MoodItem, nav: TvNav) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val key = mood.id + ":" + mood.params
    val shelves by produceState(moodShelves[key], key) {
        if (value != null) return@produceState
        val got = withContext(Dispatchers.IO) { runCatching { c.ytm.browseShelves(mood.id, mood.params) }.getOrNull() }
        if (got.isNullOrEmpty()) {
            Toast.makeText(context, tr(R.string.couldn_t_start, mood.title), Toast.LENGTH_SHORT).show()
            nav.back()
        } else { moodShelves[key] = got; value = got }
    }
    val loaded = shelves ?: run { TvStarting {}; return }
    val rows = remember(loaded) { loaded.mapNotNull { s -> s.items.take(20).takeIf { it.isNotEmpty() }?.let { s.title to it } } }
    val tvShelves = remember(rows) { rows.map { (title, items) -> TvShelf(title, items.map { it.toTvItem() }) } }
    TvHomeScreen(
        mood.title, null, tvShelves,
        onPlayPause = {}, onOpenPlayer = {}, onOpenLyrics = {},
        onItem = { r, i ->
            val (title, items) = rows.getOrNull(r) ?: return@TvHomeScreen
            val item = items.getOrNull(i) ?: return@TvHomeScreen
            if (!openOwn(c, nav, item, emptyMap()) && !open(c, nav, item, items, i, title, radio = false) { scope.launch { it() } })
                Toast.makeText(context, tr(R.string.couldn_t_start, item.title), Toast.LENGTH_SHORT).show()
        },
        heroAt = -1,
    )
}

// ============================================================================ TvLinkPages.kt

/** The first run's welcome (Back is "Continue without an account"). */
@Composable
fun TvWelcomePage(nav: TvNav) {
    androidx.activity.compose.BackHandler { nav.firstRunDone() }
    TvWelcomeScreen(onPhone = { nav.go(TvRoute.Pair(signIn = true, firstRun = true)) }, onSkip = { nav.firstRunDone() })
}

/**
 * Pairing a phone with this TV (1.8.0, plan §4): "Sign in with your phone" ([signIn]) or "Use your phone as a remote".
 * While this page is open the TV takes a pairing, with the code on screen (typed on the phone, or read from the QR
 * code by its camera); once paired, a remote is done, and a sign-in waits for the phone's yes and the account.
 */
@Composable
fun TvPairPage(signIn: Boolean, nav: TvNav, onDone: () -> Unit = { nav.back() }) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val handoff = c.handoff
    val first = remember { handoff.openPairing() }
    DisposableEffect(Unit) { onDispose { handoff.closePairing() } }
    // The ambient screen would take this page's place, and closing it closes the pairing.
    HoldsAmbient()
    // A new code after every try (on screen and in the QR code); once a phone has paired none is taken, and the last
    // one stays on screen.
    val inForce by handoff.tvCode.collectAsState()
    var code by remember { mutableStateOf(first) }
    LaunchedEffect(inForce) { inForce?.let { code = it } }
    var status by remember { mutableStateOf(tr(R.string.tv_waiting_phone)) }
    LaunchedEffect(Unit) {
        handoff.pairedWith.collect { phone ->
            if (!signIn) {
                Toast.makeText(context, tr(R.string.tv_paired_with, phone), Toast.LENGTH_LONG).show()
                onDone()
            } else status = tr(R.string.tv_confirm_on_phone, phone)
        }
    }
    LaunchedEffect(Unit) {
        handoff.signedIn.collect { account ->
            Toast.makeText(context, tr(R.string.tv_signed_in_as, account), Toast.LENGTH_LONG).show()
            onDone()
        }
    }
    TvPairScreen(
        title = tr(if (signIn) R.string.tv_sign_in_with_phone else R.string.tv_phone_as_remote),
        code = code,
        link = handoff.pairingLink(code, signIn) ?: "prism://pair",
        tvName = handoff.name,
        status = status,
        onCancel = { nav.back() },
        signIn = signIn,
    )
}

// ============================================================================ TvLinks.kt

/**
 * A link opened on the TV (a music.youtube.com link, a YouTube link shared to Prism, the media notification's
 * prism://player): what it opens there, as the phone's links do ([com.prism.music.MainActivity]).
 */
sealed interface TvLink {
    /** A song: it plays, and the player opens. */
    data class Song(val id: String) : TvLink
    /** A page: an album, a playlist, an artist, or the player. */
    data class Page(val route: TvRoute) : TvLink
}

/** What [uri] opens on the TV, or null for a link the TV has no place for. */
fun tvLinkFor(uri: Uri): TvLink? {
    val v = uri.getQueryParameter("v")?.takeIf { it.isNotBlank() }
    val list = uri.getQueryParameter("list")?.takeIf { it.isNotBlank() }
    val path = uri.pathSegments.orEmpty()
    return when {
        uri.scheme == "prism" && uri.host == "player" -> TvLink.Page(TvRoute.Player)
        uri.scheme == "prism" -> null
        uri.host == "youtu.be" && path.isNotEmpty() -> TvLink.Song(path[0])
        v != null -> TvLink.Song(v)
        list != null -> TvLink.Page(TvRoute.Collection(PlaylistItem(list, "", "", null)))
        path.firstOrNull() == "browse" && path.size > 1 && path[1].startsWith("MPRE") -> TvLink.Page(TvRoute.Collection(AlbumItem(path[1], "", "", null)))
        path.firstOrNull() == "channel" && path.size > 1 -> TvLink.Page(TvRoute.Artist(path[1]))
        else -> null
    }
}
