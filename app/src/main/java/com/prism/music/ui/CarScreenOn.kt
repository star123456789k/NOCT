package com.prism.music.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.view.Display
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.prism.music.data.AudioOutputMonitor
import com.prism.music.data.friendlyMessage
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.MoodItem
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.SongItem
import com.prism.music.playback.CarState
import com.prism.music.ui.player.rememberPhoneStrain
import com.prism.music.ui.theme.LocalContainer
import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * #616 (1.8.8.5), Settings → Car → "Keep the screen on in the car": whether the screen is kept on now. For a car
 * without Android Auto, which Prism only knows as the Bluetooth output the listener marked ([markedKey], by
 * [AudioOutputMonitor.keyOf]); no Bluetooth permission is needed for that. On while the switch is on, a car is marked, that
 * device is where the music goes now ([outputKey]), music is playing, and Android Auto isn't projecting (Auto has its
 * own screen; [projecting] is [com.prism.music.playback.CarState]).
 */
internal fun carKeepsScreenOn(switchOn: Boolean, markedKey: String, outputKey: String?, playing: Boolean, projecting: Boolean): Boolean =
    switchOn && markedKey.isNotBlank() && outputKey == markedKey && playing && !projecting

/** What "Use the device playing now as my car" marks: the output's key and name when it is Bluetooth, else nothing. */
internal fun carToMark(output: AudioOutputMonitor.Output?): Pair<String, String>? =
    output?.takeIf { it.key.startsWith("bt:") }?.let { it.key to it.name }

/**
 * The window's FLAG_KEEP_SCREEN_ON, held by name: set while anyone holds it, cleared when the last lets go, so the
 * ambient screen ([com.prism.music.ui.tv.AmbientHost]) and the car never turn each other's off.
 */
object ScreenOnHolds {
    private val holds = WeakHashMap<Window, MutableSet<String>>()

    fun hold(window: Window, who: String) {
        val set = holds.getOrPut(window) { LinkedHashSet() }
        if (set.isEmpty()) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        set += who
    }

    fun release(window: Window, who: String) {
        val set = holds[window] ?: return
        if (set.remove(who) && set.isEmpty()) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

/** Holds the activity's screen on as [who] while [keep]; lets go when it stops or leaves the composition. */
@Composable
fun KeepScreenOnWhile(keep: Boolean, who: String) {
    val window = (LocalView.current.context as? android.app.Activity)?.window
    DisposableEffect(keep, window) {
        val w = window
        if (keep && w != null) ScreenOnHolds.hold(w, who)
        onDispose { if (keep && w != null) ScreenOnHolds.release(w, who) }
    }
}

/**
 * The phone activity's part of "Keep the screen on in the car" ([carKeepsScreenOn]). Nothing is watched until the
 * switch is on and a car is marked; then only what Prism already follows: the playing state, the output
 * ([AudioOutputMonitor.output], from Android's device callbacks) and Android Auto's broadcasts. No polling.
 */
@Composable
fun CarScreenOnEffect(switchOn: Boolean, markedKey: String) {
    if (switchOn && markedKey.isNotBlank()) CarScreenOnWatch(markedKey)
}

@Composable
private fun CarScreenOnWatch(markedKey: String) {
    val c = LocalContainer.current
    val playing by c.player.isPlaying.collectAsState()
    val output by c.audioOutput.output.collectAsState()
    val projecting = rememberInCar(true)
    KeepScreenOnWhile(carKeepsScreenOn(true, markedKey, output?.key, playing, projecting), "car")
}

// ============================================================================ FastDisplayMode.kt

/** One display mode of the screen, as [Display.Mode] gives it (plain values, so the choice can be tested). */
data class DisplayModeInfo(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

/**
 * #336 (1.8.7), "Smoother scrolling": the display mode to ask the window for ([android.view.WindowManager.LayoutParams.preferredDisplayModeId]).
 *
 * - 0 ("the system decides") when it isn't [wanted], when the current mode isn't among [modes], or when the screen has
 *   no faster mode than its slowest at the current resolution (a 60 Hz screen).
 * - Otherwise the mode with the highest refresh rate at the CURRENT mode's resolution, also when that is the current
 *   mode already: once asked for, the request stays the same (it doesn't flip back to 0 because it was granted). A mode
 *   of another resolution is never taken, however fast.
 */
internal fun fastestModeId(modes: List<DisplayModeInfo>, currentId: Int, wanted: Boolean): Int {
    if (!wanted) return 0
    val current = modes.firstOrNull { it.id == currentId } ?: return 0
    val same = modes.filter { it.width == current.width && it.height == current.height }
    val fastest = same.maxByOrNull { it.refreshRate } ?: return 0
    val slowest = same.minOf { it.refreshRate }
    // Rates differ by fractions (59.94 / 60.0): under 1 Hz apart is the same speed.
    return if (fastest.refreshRate - slowest >= 1f) fastest.id else 0
}

/** The screen has a faster mode than its slowest at the current resolution (90 or 120 Hz): the switch can do something. */
internal fun hasFasterMode(modes: List<DisplayModeInfo>, currentId: Int): Boolean = fastestModeId(modes, currentId, wanted = true) != 0

/** The modes of [display] and the id of the one it is in now. */
internal fun displayModes(display: Display?): Pair<List<DisplayModeInfo>, Int> {
    if (display == null) return emptyList<DisplayModeInfo>() to 0
    val modes = display.supportedModes.map { DisplayModeInfo(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
    return modes to display.mode.modeId
}

/** The display [activity]'s window is on. */
@Suppress("DEPRECATION")
internal fun displayOf(activity: Activity): Display? =
    (if (Build.VERSION.SDK_INT >= 30) runCatching { activity.display }.getOrNull() else null)
        ?: runCatching { activity.windowManager.defaultDisplay }.getOrNull()

/**
 * The phone activity's window asks for the screen's fastest mode while [on] (the setting, as Performance mode leaves
 * it: off there) and battery saver is off; otherwise 0, the system's own choice. Not used on the TV.
 */
@Composable
fun SmoothScrollingEffect(on: Boolean) {
    val view = LocalView.current
    val powerSave by rememberPhoneStrain()
    // A new resolution or a move to another screen comes with a new configuration: choose again.
    val config = LocalConfiguration.current
    LaunchedEffect(on, powerSave.powerSave, config) {
        val activity = view.context as? Activity ?: return@LaunchedEffect
        val window = activity.window ?: return@LaunchedEffect
        val wanted = on && !powerSave.powerSave
        val id = if (!wanted) 0 else displayModes(displayOf(activity)).let { (modes, current) -> fastestModeId(modes, current, true) }
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId != id) {
            attrs.preferredDisplayModeId = id
            window.attributes = attrs
        }
    }
}

// ============================================================================ Nav.kt

object Routes {
    const val WELCOME = "welcome"
    const val HOME = "home"
    const val SEARCH = "search"
    const val LIBRARY = "library"
    const val REPLAY = "replay"
    const val SETTINGS = "settings"
    const val CATALOGUE = "catalogue"
    const val LOGIN = "login"
    /** Signs another Google account in beside the current one (to switch between them). */
    const val LOGIN_ADD = "login_add"
    /** Signs in to Discord for "Listening to Prism" on the listener's profile. */
    const val DISCORD_LOGIN = "discord_login"
    /** "Before you sign in" to Spotify (1.8.7.5): what the unsanctioned sign-in means, then [SPOTIFY_LOGIN]. */
    const val SPOTIFY_BEFORE = "spotify_before"
    /** Spotify's own sign-in page (read-only session). */
    const val SPOTIFY_LOGIN = "spotify_login"
    const val DOWNLOADS = "downloads"
    const val LOCAL = "local"
    const val MOODS = "moods"
    const val IMPORT = "import"
    const val TOGETHER = "together"
    const val PODCASTS = "podcasts"
    /** Library → Uploads: the music the listener uploaded to YouTube Music (#332). */
    const val UPLOADS = "uploads"
    const val SAVED = "saved_while_playing"
    const val EXPLORE = "explore"
    /** Release Radar's page: new albums, singles and EPs from the listener's artists. */
    const val NEW_RELEASES = "new_releases"
    /** "Pick artists you like" (after the welcome screen, or Settings → Home screen → Your artists). */
    const val PICK_ARTISTS = "pick_artists"
    /** The Prism Account: make one (after the welcome screen, or from Settings) or change it. */
    const val ACCOUNT = "prism_account"
    const val EXCLUSIONS = "exclusions"
    /** Bring your history (1.8.1): Spotify's data download, Google Takeout, Last.fm. */
    const val BRING_HISTORY = "bring_history"
    /** The imported songs that need a look: pick which song each is. */
    const val IMPORT_REVIEW = "import_review"
    /** Blend: your code, scanning a friend's, and your Blends. */
    const val BLENDS = "blends"
    const val BLEND_SCAN = "blend_scan"
    /** Scanning a Look's QR code (Appearance → Looks). */
    const val LOOK_SCAN = "look_scan"
    fun blend(who: String) = "blend/${Uri.encode(who)}"
    /** Song recognition: listening, and what it found. */
    const val RECOGNIZE = "recognize"
    const val RECOGNIZED = "recognized"
    /** Every shared component of the 1.7 redesign (debug builds, from Settings → About). */
    const val DESIGN_GALLERY = "design_gallery"
    /** 1.8.7.6: the people who supported Prism (from Settings → Backup & about → About). */
    const val SUPPORTERS = "supporters"
    /** 1.8.8: the Guide, every tour card by topic (from Settings → Backup & about, and What's new's "more things"). */
    const val GUIDE = "guide"
    /** One of the Guide's topics ([com.prism.music.ui.tour.TourTopic], by its name in lower case). */
    fun guideTopic(topic: String) = "guide/$topic"
    /** One of Prism's own mixes (Daily Mix 1, the time-of-day mix, Release Radar). */
    fun mix(id: String) = "mix/${Uri.encode(id)}"
    fun podcast(id: String) = "podcast/${Uri.encode(id)}"
    /** A settings page; [find] is the group to bring into view (a Settings search result, #73). */
    fun settings(section: String, find: String? = null) = "settings/$section" + (find?.let { "?find=${Uri.encode(it)}" } ?: "")
    fun album(id: String) = "album/${Uri.encode(id)}"
    fun playlist(id: String) = "playlist/${Uri.encode(id)}"
    /** A folder of playlists in Library (1.7.6). */
    fun folder(id: String) = "folder/${Uri.encode(id)}"
    /** One of the listener's tags (1.8.3), by its name. */
    fun tag(name: String) = "tag/${Uri.encode(name)}"
    /** Mood-classified collection playlist by MoodEffectTheme name. */
    fun moodCollection(themeName: String) = "mood/${Uri.encode(themeName)}"
    /** Searching your library (1.8.3), with [query] typed in. */
    fun librarySearch(query: String = "") = "library-search?q=${Uri.encode(query)}"
    fun artist(id: String) = "artist/${Uri.encode(id)}"
    /** An artist's page; one a song names without a link (#78) is looked up by name when it opens. */
    fun artist(ref: com.prism.music.data.model.ArtistRef) =
        artist(ref.id ?: (com.prism.music.data.innertube.YouTubeMusic.ARTIST_BY_NAME + ref.name))
    fun liked(genre: String? = null) = if (genre == null) "liked" else "liked?genre=${Uri.encode(genre)}"
    const val WATCH_LATER = "watch_later"
    const val YOUTUBE_SUBSCRIPTIONS = "youtube_subscriptions"
    fun artistYouTube(channelId: String, artistName: String, artistId: String? = null) =
        "artist-youtube/${Uri.encode(channelId)}?name=${Uri.encode(artistName)}" +
            (artistId?.takeIf { it.isNotBlank() }?.let { "&artistId=${Uri.encode(it)}" } ?: "")
    fun youtubePlaylist(playlistId: String, title: String) =
        "youtube-playlist/${Uri.encode(playlistId)}?title=${Uri.encode(title)}"
    fun browse(id: String, params: String?, title: String) =
        "browse/${Uri.encode(id)}?params=${Uri.encode(params ?: "")}&title=${Uri.encode(title)}"
}

// Android's (ICU) regex wants the closing brace escaped too.
private val ROUTE_ARGUMENT = Regex("\\{([^\\}]+)\\}")
private val EMPTY_QUERY = Regex("[?&][^=&?]+=(?=&|$)")

/** Without empty query arguments ("settings/about?find=" is "settings/about"). */
internal fun normalizedRoute(route: String) = route.replace(EMPTY_QUERY, "").replace("?&", "?").removeSuffix("?")

/**
 * A destination's [pattern] filled in with its arguments ([arg] by name, null for none), as the route that opened it:
 * "settings/{section}?find={find}" for Looks is "settings/looks". The coach's steps read the page this way (1.8.8).
 */
fun filledRoute(pattern: String, arg: (String) -> String?): String =
    normalizedRoute(ROUTE_ARGUMENT.replace(pattern) { m -> arg(m.groupValues[1])?.let(Uri::encode) ?: "" })

/** Everything a screen needs to move around the app. */
class Navigator(val nav: NavController, val openPlayer: () -> Unit, private val playMix: (PlaylistItem) -> Unit = {}) {
    /** Hook wired by PrismRoot to switch bottom tabs cleanly when a destination is already a tab. */
    internal var tabOpener: ((String) -> Boolean)? = null

    /**
     * Opens [route] on top. Only the very page that's showing is not opened twice (a double tap): launchSingleTop alone
     * compared the destination ("artist/{id}"), so a similar artist, another album or Licenses from About replaced the
     * page it was opened from, and Back skipped it.
     */
    fun go(route: String) {
        if (currentRoute() == normalized(route)) return
        nav.navigate(route)
    }

    /** Switches to [route] as a bottom tab when it's currently in the navigation bar; otherwise opens it on top. */
    fun goTab(route: String) {
        if (tabOpener?.invoke(route) != true) go(route)
    }

    /** The page showing, as the route that opened it (its pattern filled in with its arguments). */
    private fun currentRoute(): String? {
        val e = nav.currentBackStackEntry ?: return null
        val pattern = e.destination.route ?: return null
        @Suppress("DEPRECATION")
        return filledRoute(pattern) { e.arguments?.get(it)?.toString() }
    }
    fun back() = nav.popBackStack()

    private fun normalized(route: String) = normalizedRoute(route)

    fun open(item: BrowseItem, onSong: (SongItem) -> Unit) {
        when (item) {
            is SongItem -> onSong(item)
            is AlbumItem -> go(Routes.album(item.id))
            // Stations and mixes only exist as a watch queue: tapping one starts it, as on YouTube Music.
            is PlaylistItem -> if (item.isMix) playMix(item) else go(Routes.playlist(item.id))
            is ArtistItem -> go(Routes.artist(item.id))
            is com.prism.music.data.model.PodcastItem -> go(Routes.podcast(item.id))
            is MoodItem -> go(Routes.browse(item.id, item.params, item.title))
        }
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator") }

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

class LoaderViewModel : ViewModel() {
    val state = MutableStateFlow<Load<Any?>>(Load.Loading)
    var started = false
    var refreshing = MutableStateFlow(false)

    fun load(block: suspend () -> Any?, silent: Boolean = false) {
        started = true
        if (!silent) state.value = Load.Loading
        refreshing.value = silent
        viewModelScope.launch {
            state.value = try {
                // Off the main thread: the requests already were, but reading their answers into shelves and pages
                // wasn't, and a long playlist or Home held a slow phone's frames up for a few hundred ms (#103's log).
                Load.Ok(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { block() })
            } catch (e: Exception) {
                if (silent && state.value is Load.Ok) state.value else Load.Err(e.friendlyMessage())
            }
            refreshing.value = false
        }
    }
}

class Loaded<T>(val state: Load<T>, val refreshing: Boolean, val reload: (silent: Boolean) -> Unit)

/** Loads data once per back-stack entry (survives recomposition and tab switches). */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T> rememberLoad(key: String, block: suspend () -> T): Loaded<T> {
    val vm: LoaderViewModel = viewModel(key = key)
    LaunchedEffect(key) { if (!vm.started) vm.load(block) }
    val state by vm.state.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    return Loaded(state as Load<T>, refreshing) { silent -> vm.load(block, silent) }
}

// ============================================================================ PortraitLock.kt

/** Android's hidden "no request at all" value (ActivityInfo.SCREEN_ORIENTATION_UNSET). */
private const val ORIENTATION_UNSET = -2

/**
 * Settings → Controls & gestures → "Lock to portrait" (#190): the orientation the phone activity should ask for now, or
 * null to leave its request as it is.
 *
 * - Portrait while the switch is on, on a phone (a tablet keeps its own layouts), and not in a car.
 * - #582: in a car (Android Auto projecting, car mode, or Android Automotive) nothing is forced. One listener's Android
 *   Auto dropped after about five minutes with the switch on and stayed up with it off; the phone's screen is the car's
 *   business while it projects.
 * - Only Prism's own two values are replaced: anything else (a full-screen video's landscape) is left alone, and it
 *   puts back what it found when it closes.
 * - Nothing when the request already is the one wanted, so the activity is never asked twice for the same thing.
 */
internal fun portraitLockOrientation(lockPortrait: Boolean, tablet: Boolean, inCar: Boolean, current: Int): Int? {
    val ours = current == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT || current == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED ||
        current == ORIENTATION_UNSET
    if (!ours) return null
    val want = if (lockPortrait && !tablet && !inCar) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    return want.takeIf { it != current && !(it == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED && current == ORIENTATION_UNSET) }
}

/** The phone is in a car ([CarState]); only watched while [watch] (the switch is on), so nothing runs otherwise. */
@Composable
internal fun rememberInCar(watch: Boolean): Boolean {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var driving by remember { mutableStateOf(false) }
    // Car mode also comes with the configuration (the activity handles uiMode itself): seen at once, without a look.
    val carMode = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_CAR
    DisposableEffect(watch) {
        if (!watch) {
            driving = false
            onDispose {}
        } else {
            lateinit var state: CarState
            state = CarState(context.applicationContext, scope) { driving = state.driving }
            state.start()
            onDispose { state.stop() }
        }
    }
    return carMode || driving
}

/** The phone activity's orientation for "Lock to portrait" ([portraitLockOrientation]). Not used on the TV. */
@Composable
fun PortraitLockEffect(lockPortrait: Boolean) {
    val view = LocalView.current
    val config = LocalConfiguration.current
    val tablet = config.smallestScreenWidthDp >= 600
    val inCar = rememberInCar(lockPortrait)
    // Also after each new configuration: a full-screen video closing puts back the portrait it found, maybe since a car
    // came; then the car's "nothing forced" is put back here.
    LaunchedEffect(lockPortrait, tablet, inCar, config) {
        val activity = view.context as? Activity ?: return@LaunchedEffect
        portraitLockOrientation(lockPortrait, tablet, inCar, activity.requestedOrientation)?.let { activity.requestedOrientation = it }
    }
}
