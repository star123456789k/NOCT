package com.prism.music.ui.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.data.db.mergeUploads
import com.prism.music.data.foryou.ReleaseRadar
import com.prism.music.data.foryou.YourMusic
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.LyricWord
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.MoodItem
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.data.model.quickPicks
import com.prism.music.data.model.songCount
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.HomeSectionConfig
import com.prism.music.data.prefs.HomeSections
import com.prism.music.data.prefs.HomeShortcut
import com.prism.music.data.prefs.LyricsAlign
import com.prism.music.data.prefs.LyricsStyle
import com.prism.music.playback.QueueKind
import com.prism.music.playback.QueueSource
import com.prism.music.tr
import com.prism.music.ui.components.FrostedBackdrop
import com.prism.music.ui.components.rememberArtPalette
import com.prism.music.ui.components.rememberFrost
import com.prism.music.ui.player.ArtworkMeshBackdrop
import com.prism.music.ui.player.LyricsLook
import com.prism.music.ui.player.RestingLine
import com.prism.music.ui.player.SungLine
import com.prism.music.ui.player.drawStillMesh
import com.prism.music.ui.player.rememberArtworkMesh
import com.prism.music.ui.player.rememberLyricsLook
import com.prism.music.ui.screens.OwnSections
import com.prism.music.ui.screens.QrCode
import com.prism.music.ui.theme.AppFonts
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalLyricsFont
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.PrismTokens
import java.time.LocalDate
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The TV Home's rows made from your own music (1.8.0, the owner: "I do not see things like Prism Music mixes or Quick
 * picks etc. that match my phone app"), from the same places the phone's Home reads them: Made for you (ForYou's mixes
 * and YourMusic's), On repeat, Repeat rewind, Forgotten favorites, New from your artists, the Replay card, Moods &
 * genres, the shortcut tiles, Liked songs, Your top genres, Downloads and your pinned items and rules. Each is only
 * worked out while Home shows it (a hidden row costs nothing), off the main thread, and kept for the session so coming
 * back to Home shows it at once.
 */

/** What the rows were last, for this run of Prism (coming back to Home shows them at once). */
internal object TvHomeOwn {
    @Volatile var picks: List<Song>? = null
    /** [picks] were made with YouTube's own Quick picks (not from your listening alone, before the shelves came). */
    @Volatile var picksWithShelves = false
    @Volatile var yours: YourMusic.Sections? = null
    @Volatile var replay: TvReplay? = null
    @Volatile var moods: List<MoodItem>? = null
    @Volatile var genres: List<Pair<String, List<Song>>>? = null
    private var account: String? = null
    private var known = false

    /** Signing out: nothing of the account's is kept (its Quick picks, its moods). */
    @Synchronized fun clear() { picks = null; picksWithShelves = false; yours = null; replay = null; moods = null; genres = null }

    /**
     * Home shows [now]'s rows (null: signed out). Another account than the last (signed in with the phone, switched):
     * the last one's rows go, so one account never sees another's. True when they went.
     */
    @Synchronized fun forAccount(now: String?): Boolean {
        val changed = known && now != account
        account = now
        known = true
        if (changed) clear()
        return changed
    }

    /** Quick picks are made (again): none yet, or made before YouTube's shelves came, and they're here now. */
    fun picksDue(shelvesNow: Boolean): Boolean = picks == null || (!picksWithShelves && shelvesNow)
}

/**
 * The rows Home showed last (the hero too while it showed), for the editor: Up and Down carry a row past the rows on
 * Home, not past hidden, empty or out-of-season ones. Empty until Home has shown.
 */
internal object TvHomeOnHome {
    @Volatile var keys: Set<String> = emptySet()
}

/** The year so far: time listened and the top songs (best first), as of [at]. */
internal class TvReplay(val at: Long, val ms: Long, val top: List<Song>)

/** How long the Replay card's year counts as fresh. */
private const val REPLAY_FRESH_MS = 5 * 60_000L

private suspend fun loadReplay(c: AppContainer): TvReplay = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val start = Calendar.getInstance().apply {
        set(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val ids = runCatching { c.db.plays().topSongs(start, now, 50).mergeUploads().map { it.songId } }.getOrDefault(emptyList())
    val byId = runCatching { c.db.songs().getAll(ids).associateBy { it.id } }.getOrDefault(emptyMap())
    TvReplay(now, runCatching { c.db.plays().totalMs(start, now) }.getOrDefault(0L), ids.mapNotNull { byId[it]?.toSong() })
}

/** A row's name: the listener's own name for it (the phone's Customize Home), else Prism's, in their language. */
internal fun tvRowTitle(phone: List<HomeSectionConfig>, key: String, own: String? = null): String =
    phone.firstOrNull { it.key == key }?.name ?: own ?: HomeSections.inYourLanguage(HomeSectionConfig(key, phone.firstOrNull { it.key == key }?.title ?: key)).title

/**
 * The rows Prism makes from your own music for the TV's Home, for the ones it shows ([TvHomeLayout.isShown]); empty
 * ones are left out. [online]: offline, lists keep to songs that play without a connection, as on the phone.
 */
/**
 * The holiday row's mixes made ahead while it's [shown] (as the phone's Home does), so picking one plays at once: on
 * Wi-Fi only, one at a time, a few seconds in ([com.prism.music.data.seasonal.SeasonalMixes.makeAhead]).
 */
@Composable
internal fun TvHolidayAhead(seasonal: com.prism.music.data.seasonal.SeasonalMixes, shown: Boolean, mixes: List<com.prism.music.data.seasonal.HolidayMix>) {
    LaunchedEffect(shown, mixes) { if (shown) seasonal.makeAhead(mixes) }
}

@Composable
internal fun rememberTvOwnRows(
    c: AppContainer, settings: AppSettings, online: Boolean, recent: List<Song>,
    shelves: List<com.prism.music.data.model.Shelf> = emptyList(), owner: String? = null,
    /** The account signed in (null: none): another than last time, and the last one's rows go. */
    account: String? = null,
): List<TvOwnRow> {
    TvHomeOwn.forAccount(account)
    val stored = settings.tv.homeLayout
    val phone = settings.home.layout
    fun want(k: String) = TvHomeLayout.isShown(k, stored, phone, settings.autoAddSections)
    val offline: (Song) -> Boolean = { online || c.availableOffline(it.id) }
    val lastPlayed = recent.firstOrNull()?.id

    // Quick picks as the phone makes them: around the artists you play (favorites, new songs from radios of your top
    // artists, YouTube's own that fit), once a session; until then (or offline) YouTube's own.
    val wantPicks = online && want(HomeSections.QUICK_PICKS)
    val youtubePicks = remember(shelves, owner) {
        shelves.quickPicks(owner)?.items?.filterIsInstance<com.prism.music.data.model.SongItem>()?.map { it.song }.orEmpty()
    }
    // Made again for another account, and once YouTube's shelves come if they were first made without them.
    val picks by produceState(TvHomeOwn.picks, wantPicks, youtubePicks.isNotEmpty(), recent.isNotEmpty(), account) {
        value = TvHomeOwn.picks
        if (!wantPicks || !TvHomeOwn.picksDue(youtubePicks.isNotEmpty()) || (youtubePicks.isEmpty() && recent.isEmpty())) return@produceState
        val withShelves = youtubePicks.isNotEmpty()
        val made = withContext(Dispatchers.IO) {
            runCatching { c.yourMusic.quickPicks(youtubePicks, radioOf = { seed: Song -> c.ytm.next(seed.id, playlistId = "RDAMVM${seed.id}").songs }) }.getOrNull()
        }
        if (!made.isNullOrEmpty()) { value = made; TvHomeOwn.picks = made; TvHomeOwn.picksWithShelves = withShelves }
    }

    // The season's holiday mixes (November and December), online as on the phone. Their covers are drawn once, off the
    // main thread (HolidayCovers keeps them as files).
    val today = c.seasonal.today()
    val holidayMixes = remember(today) { com.prism.music.data.seasonal.HolidayMixes.on(today) }
    val wantHoliday = online && holidayMixes.isNotEmpty() && want(HomeSections.SEASONAL)
    val context = androidx.compose.ui.platform.LocalContext.current
    val holidayCovers by produceState(emptyMap<String, String?>(), wantHoliday, holidayMixes) {
        if (!wantHoliday) return@produceState
        value = withContext(Dispatchers.Default) { holidayMixes.associate { m -> m.id to runCatching { com.prism.music.ui.screens.HolidayCovers.file(context, m) }.getOrNull() } }
    }
    TvHolidayAhead(c.seasonal, wantHoliday, holidayMixes)

    // Made for you and the lists from your music (On repeat, Repeat rewind, Forgotten favorites).
    val wantMixes = want(HomeSections.MADE_FOR_YOU)
    val wantYours = wantMixes || want(HomeSections.ON_REPEAT) || want(HomeSections.REPEAT_REWIND) || want(HomeSections.FORGOTTEN)
    val mixes by c.forYou.mixes.collectAsState()
    // Made when due (once a day, the time-of-day one as the day moves on), on the app's scope as the phone does.
    LaunchedEffect(wantMixes) { if (wantMixes) c.scope.launch { runCatching { c.forYou.refresh() } } }
    val yours by produceState(TvHomeOwn.yours, wantYours, lastPlayed, online, account) {
        if (!wantYours) return@produceState
        runCatching { c.yourMusic.sections(offlineOnly = !online) }.getOrNull()?.let { value = it; TvHomeOwn.yours = it }
    }

    // New from your artists (online, as on the phone).
    val wantReleases = online && want(HomeSections.NEW_RELEASES)
    val releaseDay = remember { LocalDate.now() }
    val releases by remember(wantReleases) {
        if (!wantReleases) flowOf(emptyList())
        else c.db.releases().freshFlow(releaseDay.year - 1).map { l -> l.filter { ReleaseRadar.isRecent(it, releaseDay, 30) } }.flowOn(Dispatchers.Default)
    }.collectAsState(emptyList())
    LaunchedEffect(wantReleases) { if (wantReleases && c.releaseRadar.due()) ReleaseRadar.runSoon(c.app) }

    // The Replay card.
    val wantReplay = want(HomeSections.REPLAY)
    val replay by produceState(TvHomeOwn.replay, wantReplay, lastPlayed, account) {
        if (!wantReplay) return@produceState
        val have = TvHomeOwn.replay
        if (have != null && System.currentTimeMillis() - have.at < REPLAY_FRESH_MS) return@produceState
        runCatching { loadReplay(c) }.getOrNull()?.let { value = it; TvHomeOwn.replay = it }
    }

    // Moods & genres (online).
    val wantMoods = online && want(HomeSections.MOODS)
    val moods by produceState(TvHomeOwn.moods, wantMoods, account) {
        value = TvHomeOwn.moods
        if (!wantMoods || TvHomeOwn.moods != null) return@produceState
        withContext(Dispatchers.IO) { runCatching { c.taste.rank(c.ytm.moodsAndGenres()).picks }.getOrNull() }?.let { value = it; TvHomeOwn.moods = it }
    }

    // Liked songs, the tiles, your top genres and downloads.
    val liked by c.library.likedShown.collectAsState()
    val dls by c.downloadState.collectAsState()
    val wantDownloads = want(HomeSections.DOWNLOADS) || (want(HomeSections.GREETING) && HomeShortcut.DOWNLOADS in settings.home.shortcuts)
    val downloads by produceState(emptyList<Song>(), wantDownloads, dls.size) {
        if (!wantDownloads || dls.isEmpty()) return@produceState
        value = withContext(Dispatchers.Default) { runCatching { c.downloads.completedSongs() }.getOrDefault(emptyList()) }
    }
    val wantGenres = want(HomeSections.GENRES)
    val genres by produceState(TvHomeOwn.genres, wantGenres, liked.size) {
        if (!wantGenres || liked.isEmpty()) return@produceState
        val sample = liked.take(150)
        runCatching { tvTopGenres(sample, c.meta.cachedGenres(sample)) }.getOrNull()?.let { value = it; TvHomeOwn.genres = it }
    }
    val prismLists by c.prismLibrary.lists.collectAsState()

    // Your pinned albums, playlists, artists and mixes, and the rules over your listening.
    // A holiday mix pinned on its own shows only in its season, as on the phone.
    val ownKeys = HomeSections.inSeason(phone, today).filter { it.visible && TvHomeLayout.isOwn(it.key) }.map { it.key }
    val own = ownKeys.mapNotNull { k ->
        key(k) {
            val songs by OwnSections.rememberSongs(k, 0)
            // Offline, each song is looked up in the downloads: once per change, not on every redraw.
            val playable = remember(songs, online, dls.size) { songs.filter(offline) }
            tvSongRow(k, tvRowTitle(phone, k), playable)
        }
    }

    val year = remember { Calendar.getInstance().get(Calendar.YEAR) }
    return remember(holidayCovers, wantHoliday, picks, mixes, yours, releases, replay, moods, liked, downloads, genres, prismLists, recent, own, phone, online, settings.home.playlists, settings.home.shortcuts, settings.home.recentTiles) {
        buildList {
            if (wantPicks) picks?.let { tvSongRow(HomeSections.QUICK_PICKS, tvRowTitle(phone, HomeSections.QUICK_PICKS), it) }?.let(::add)
            if (wantHoliday) {
                val section = c.seasonal.holiday()?.section?.let { tr(it) }
                tvHolidayRow(tvRowTitle(phone, HomeSections.SEASONAL, section), holidayMixes, { tr(it.name) }, { tr(it.blurb) }) { holidayCovers[it.id] }?.let(::add)
            }
            if (wantMixes) {
                val made = mixes.orEmpty().let { list ->
                    if (online) list else list.map { m -> m.copy(songs = m.songs.filter(offline)) }.filter { it.songs.size >= 5 }
                }
                tvMixRow(tvRowTitle(phone, HomeSections.MADE_FOR_YOU), made + yours?.mixes.orEmpty())?.let(::add)
            }
            if (want(HomeSections.ON_REPEAT)) yours?.onRepeat?.let { tvSongRow(HomeSections.ON_REPEAT, tvRowTitle(phone, HomeSections.ON_REPEAT), it) }?.let(::add)
            if (want(HomeSections.REPEAT_REWIND)) yours?.repeatRewind?.let { tvSongRow(HomeSections.REPEAT_REWIND, tvRowTitle(phone, HomeSections.REPEAT_REWIND), it) }?.let(::add)
            if (want(HomeSections.FORGOTTEN)) yours?.forgotten?.let { tvSongRow(HomeSections.FORGOTTEN, tvRowTitle(phone, HomeSections.FORGOTTEN), it) }?.let(::add)
            if (wantReleases) tvReleaseRow(tvRowTitle(phone, HomeSections.NEW_RELEASES), releases)?.let(::add)
            if (wantReplay) replay?.let { r ->
                val top = r.top.firstOrNull()
                tvReplayRow(
                    tr(R.string.replay, year), r.ms, com.prism.music.ui.screens.hoursAndMinutes(r.ms / 60_000), tr(R.string.listened_this_year),
                    r.top, top?.let { tr(R.string.your_top_song, it.artists.joinToString { a -> a.name }) },
                )
            }?.let(::add)
            if (wantMoods) moods?.let { tvMoodRow(tvRowTitle(phone, HomeSections.MOODS), it) }?.let(::add)
            if (want(HomeSections.GREETING)) {
                val likedList = TvPlayList(tr(R.string.liked_songs), liked.filter(offline)).takeIf { HomeShortcut.LIKED in settings.home.shortcuts }
                val dlList = TvPlayList(tr(R.string.downloads), downloads).takeIf { HomeShortcut.DOWNLOADS in settings.home.shortcuts }
                // A Prism playlist shows its current name and cover; a deleted one's pin has nothing to open.
                val pinned: List<BrowseItem> = settings.home.playlists.mapNotNull { pin ->
                    val prism = pin.id.startsWith(com.prism.music.data.PrismLibrary.PREFIX)
                    val live = prismLists.firstOrNull { it.id == pin.id }?.item()
                    if (prism && live == null) null
                    else PlaylistItem(pin.id, live?.title ?: pin.title, tr(R.string.playlist), c.covers.art(pin.id, live?.thumbnail ?: pin.thumbnail))
                }
                val albums = recent.filter { it.album?.id != null }.distinctBy { it.album!!.id }.take(settings.home.recentTiles)
                    .map { s -> AlbumItem(s.album!!.id!!, s.album.title, s.primaryArtist, s.thumbnail) }
                tvTilesRow(
                    tvRowTitle(phone, HomeSections.GREETING), likedList, songCount(likedList?.songs?.size ?: 0),
                    dlList, songCount(dlList?.songs?.size ?: 0), pinned, albums,
                )?.let(::add)
            }
            if (want(HomeSections.LIKED)) tvSongRow(HomeSections.LIKED, tvRowTitle(phone, HomeSections.LIKED), liked.filter(offline))?.let(::add)
            if (wantGenres) genres?.let { g -> tvGenreRow(tr(R.string.your_top_genres), g) { songCount(it) } }?.let(::add)
            if (want(HomeSections.DOWNLOADS)) tvSongRow(HomeSections.DOWNLOADS, tvRowTitle(phone, HomeSections.DOWNLOADS), downloads)?.let(::add)
            addAll(own)
        }
    }
}

/**
 * OK on one of the own rows' cards: a [TV_PLAY] card plays its list (the player opens; a holiday mix is made first, on
 * [launch]); a mood or genre tile opens its page. False for any other card (it opens as cards do, [open]).
 */
internal fun openOwn(
    c: AppContainer, nav: TvNav, item: BrowseItem, plays: Map<String, TvPlayList>, launch: (suspend () -> Unit) -> Unit = {},
): Boolean {
    if (item is MoodItem) { nav.go(TvRoute.Mood(item)); return true }
    // A holiday mix is made when it's picked (as the phone's are), then plays.
    if (item.id.startsWith(TV_HOLIDAY)) {
        val id = item.id.removePrefix(TV_HOLIDAY)
        launch {
            val songs = withContext(Dispatchers.IO) { runCatching { c.seasonal.mix(id)?.songs }.getOrNull() }.orEmpty()
            if (songs.isNotEmpty()) {
                c.player.playQueue(songs, 0, QueueSource(QueueKind.PLAYLIST, item.title, originId = id))
                nav.go(TvRoute.Player)
            } else android.widget.Toast.makeText(c.app, tr(R.string.couldn_t_load, item.title), android.widget.Toast.LENGTH_SHORT).show()
        }
        return true
    }
    if (!item.id.startsWith(TV_PLAY)) return false
    val list = plays[item.id]?.takeIf { it.songs.isNotEmpty() } ?: return false
    c.player.playQueue(list.songs, 0, QueueSource(QueueKind.PLAYLIST, list.title, originId = item.id))
    nav.go(TvRoute.Player)
    return true
}

// ============================================================================ TvLook.kt

/*
 * Prism TV's look (1.8.0, after the owner's TV): the phone's Aura × Spectrum on a TV. The frost of what's playing (or
 * played last) behind the places, the cover's own frost behind its album or artist page, the cover-made mesh behind
 * the player; frosted glass panels; and the split light as the one focus mark (a spectrum ring round what has focus).
 *
 * Made for a mid-range TV's GPU: the frost is made once into a picture of the screen's size, from a small picture
 * blurred once in software (cached per cover), and shown as that picture; never blurred or drawn live (on the owner's
 * TV that took about 9 ms of every frame); nothing moves on its own while the remote is down.
 */

/** Soft corners, as the phone's ([PrismTokens.Radius]). */
object TvShapes {
    val card = RoundedCornerShape(PrismTokens.Radius.art)
    val panel = RoundedCornerShape(PrismTokens.Radius.large)
    val art = RoundedCornerShape(18.dp)
    /** A side panel's (the queue, a menu): soft on its leading edge, against the screen's edge on the other. */
    val panelStart = RoundedCornerShape(topStart = PrismTokens.Radius.large, bottomStart = PrismTokens.Radius.large)
}

/** The focus mark's width on cards and on buttons. */
val TV_RING = 3.dp
val TV_RING_THIN = 2.dp

/** The split light round what has focus (the phone's play ring, round any shape). */
@Composable
fun tvRing(): Brush = PrismTokens.spectrumRing()

/** The split light along a line (progress, the playing title, the current place's mark). */
@Composable
fun tvLight(): Brush = PrismTokens.spectrum(dark = true)

/** A focused card's or button's border: the split light round it. */
@Composable
fun tvFocusBorder(shape: Shape, width: androidx.compose.ui.unit.Dp = TV_RING): Border = Border(BorderStroke(width, tvRing()), shape = shape)

/** Frosted glass's fill on a TV (dark rooms: a light veil over the frost behind). */
val TvGlassFill = Color.White.copy(alpha = 0.10f)
/** Panels over a page (the queue, a menu, a setting's choices): darker glass, so what's on them reads. */
val TvPanelFill = Color(0xFF0C0C11).copy(alpha = 0.86f)
/**
 * Side panels lying over a page's own words (the player's queue and ⋯): nearly solid, or the title and "Up next" under
 * them read through their rows (Reddit, 1.8.1: "Up next" over the list).
 */
val TvPanelOverPage = Color(0xFF0C0C11)

/** Frosted glass: [fill], with the phone's light top edge. */
fun Modifier.tvGlass(shape: Shape, fill: Color = TvGlassFill): Modifier = this
    .background(fill, shape)
    .border(0.7.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.02f))), shape)

/**
 * The current place's mark (the side navigation, Settings' groups): a short bar at its leading edge with the split
 * light running down it, as the phone's tab mark (White light: white). [light] is kept for callers; the bar reads the
 * light itself, top to bottom (a bar this thin across a left-to-right light would show only its red end).
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.tvCurrentMark(on: Boolean, light: Brush? = null): Modifier = if (!on) this else drawWithContent {
    drawContent()
    val h = size.height * 0.5f
    val top = (size.height - h) / 2
    val run = Brush.verticalGradient(*PrismTokens.spectrumColors(dark = true).toTypedArray(), startY = top, endY = top + h)
    drawRoundRect(run, topLeft = Offset(4.dp.toPx(), top), size = Size(4.dp.toPx(), h), cornerRadius = CornerRadius(2.dp.toPx()))
}

/**
 * The frost behind Prism TV's places (Home, Search, Library, Settings): the phone's Ambient frost, from the cover of
 * what's playing or played last. Drawn once into its own layer; a new song's cover replaces it.
 */
@Composable
fun TvAura(modifier: Modifier = Modifier) {
    val c = LocalContainer.current
    val current by c.player.currentSong.collectAsState()
    val recent by c.library.recent.collectAsState()
    TvAuraFrom(current?.thumbnail ?: recent.firstOrNull()?.thumbnail, modifier)
}

/** [TvAura] from the cover at [url] (the design pages draw it without the app around them). */
@Composable
fun TvAuraFrom(url: String?, modifier: Modifier = Modifier) {
    val frost = rememberFrost(url)
    val palette = rememberArtPalette(url)
    // Made once into a picture (a TV's GPU drew it live at half of each frame's time), and shown as that picture.
    FrostedBackdrop(frost, palette, TV_AURA_HEIGHT, { 0f }, modifier.fillMaxSize(), parallax = 0f, ambient = true, baked = true)
}

/**
 * A backdrop that doesn't move: drawn into a layer of its own, whose pixels the TV keeps and puts back each frame (a
 * focus move redraws what moved, not the frost and its grain under it).
 */
fun Modifier.tvStill(): Modifier = graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }

/** How much of the screen's top the frost's picture covers before its colors run on down (a TV's whole height). */
private val TV_AURA_HEIGHT = 540.dp

/**
 * An album's, playlist's or artist's page: its own picture's frost behind it, held to the Aura's deep tone (the
 * picture itself sits beside the text on a TV, not above it, so the whole page is where text reads). Drawn once into
 * its own layer.
 */
@Composable
fun TvPictureBackdrop(url: String?, modifier: Modifier = Modifier) {
    TvAuraFrom(url, modifier)
}

/**
 * The player's (and lyrics') backdrop: the phone's cover-made mesh, still, without a live blur; until the mesh is made
 * (a moment after a new cover), the cover's frost, so the player is never flat black.
 */
@Composable
fun TvMeshBackdrop(url: String?, modifier: Modifier = Modifier) {
    val mesh = rememberArtworkMesh(url)
    // Settings → Look → Background (1.8.1): darker, as the listener likes it behind the lyrics.
    val shade = com.prism.music.data.prefs.TvPrefs.coverShade(LocalAppSettings.current.tv.backdropDim)
    if (mesh == null) androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
        TvAuraFrom(url)
        // A moment, till the mesh is made.
        if (shade > 0f) androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = shade)))
    }
    // Made once into a picture, as the frost is (drawn live it cost the TV's GPU most of each frame); the shade is made
    // into it too, so it costs nothing as the lyrics move.
    else TvBaked(mesh to shade, modifier) {
        drawStillMesh(mesh)
        if (shade > 0f) drawRect(Color.Black.copy(alpha = shade))
    }
}

/**
 * A backdrop made once into a picture of its size (off the main thread) from [draw], again whenever [key] changes, and
 * shown as that picture; a new one fades in over the old.
 */
@Composable
fun TvBaked(key: Any, modifier: Modifier = Modifier, draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    var size by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val latest by androidx.compose.runtime.rememberUpdatedState(draw)
    val picture by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, key, size, density) {
        if (size.width <= 0 || size.height <= 0) return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { com.prism.music.ui.components.bakeFrost(size, density, latest) }.getOrNull()
        } ?: value
    }
    androidx.compose.animation.Crossfade(
        picture, modifier.fillMaxSize().onSizeChanged { size = it },
        animationSpec = androidx.compose.animation.core.tween(600), label = "baked",
    ) { p -> androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) { if (p != null) drawImage(p) else drawRect(com.prism.music.ui.player.PlayerFallbackBackdrop) } }
}

/**
 * Settings → Colors (TV): the split light (Spectrum, as Prism comes) or White light (a white ring and white lines:
 * monochrome highlights). The phone's own setting ([com.prism.music.data.prefs.AppSettings.lightStyle]), so the phone
 * and the TV agree. Each choice shows a focused card and a progress line in its light; OK picks it.
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.TvLightChoice(
    current: com.prism.music.data.prefs.LightStyle,
    onPick: (com.prism.music.data.prefs.LightStyle) -> Unit,
) {
    val scheme = androidx.tv.material3.MaterialTheme.colorScheme
    androidx.compose.foundation.layout.Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color.Transparent, scheme.background.copy(alpha = 0.85f)))))
    androidx.compose.foundation.layout.Column(
        Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.5f).tvGlass(TvShapes.panelStart, TvPanelFill)
            .padding(horizontal = 32.dp, vertical = 27.dp).testTag(TAG_LIGHT),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) {
        androidx.tv.material3.Text(com.prism.music.tr(com.prism.music.R.string.colors), style = androidx.tv.material3.MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp)) {
            for (style in com.prism.music.data.prefs.LightStyle.entries) {
                val white = style == com.prism.music.data.prefs.LightStyle.WHITE
                androidx.tv.material3.Surface(
                    onClick = { onPick(style) },
                    modifier = Modifier.weight(1f).tvItem("$TAG_LIGHT/${style.name.lowercase()}", entry = style == current),
                    shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(TvShapes.card),
                    colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(containerColor = TvGlassFill, focusedContainerColor = scheme.onSurface.copy(alpha = 0.16f)),
                    border = androidx.tv.material3.ClickableSurfaceDefaults.border(focusedBorder = tvFocusBorder(TvShapes.card, TV_RING_THIN)),
                    scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
                ) {
                    androidx.compose.foundation.layout.Column(Modifier.padding(18.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
                        TvLightExample(white)
                        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            androidx.tv.material3.Text(style.label, style = androidx.tv.material3.MaterialTheme.typography.titleMedium, color = scheme.onSurface, modifier = Modifier.weight(1f))
                            if (style == current) androidx.tv.material3.Icon(com.prism.music.ui.theme.PrismIcons.Check, null, Modifier.size(22.dp), tint = scheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

/** A focused card and a progress line in the split light ([white] false) or White light, whichever is in use now. */
@Composable
private fun TvLightExample(white: Boolean) {
    val ring = Brush.sweepGradient(PrismTokens.ringOf(white, PrismTokens.whiteAccent, PrismTokens.light))
    val line = Brush.horizontalGradient(*PrismTokens.runOf(white, PrismTokens.whiteAccent, PrismTokens.light, dark = true).toTypedArray())
    androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
        androidx.compose.foundation.layout.Box(
            Modifier.size(96.dp).border(TV_RING, ring, TvShapes.card).padding(6.dp)
                .background(Brush.linearGradient(listOf(Color(0xFF36B8FF), Color(0xFF3DDC97))), TvShapes.card),
        )
        androidx.compose.foundation.layout.Box(Modifier.width(150.dp).height(6.dp).background(Color.White.copy(alpha = 0.18f), androidx.compose.foundation.shape.CircleShape)) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(0.55f).height(6.dp).background(line, androidx.compose.foundation.shape.CircleShape))
        }
    }
}

/** Test tags: Settings → Colors' choices ("tv_light/spectrum", "tv_light/white"). */
const val TAG_LIGHT = "tv_light"

// ============================================================================ TvLyricsStyles.kt

/**
 * Settings → Lyrics → Lyrics style (TV, 1.8.0, the owner's pick): the phone's lyrics styles (Prism, Classic karaoke,
 * Bold card, Glow, Typewriter, Calm), picked as the phone's "Start from" picks them, so the phone and the TV agree. The
 * focused style's live example is pinned on the left: three made-up lines, the middle one sung over and over in that
 * style. Light on a TV's GPU: no offscreen layer (Glow's halo is a soft text shadow here, not a blurred copy), and it
 * moves only while this panel is open (held still with Reduce motion on).
 */
@Composable
fun BoxScope.TvLyricsStyleChoice(current: LyricsStyle, onPick: (LyricsStyle) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var shown by remember { mutableStateOf(current) }
    Row(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.6f)).testTag(TAG_LYRICS_STYLE)) {
        TvLyricsStyleExample(shown, Modifier.weight(0.55f).fillMaxHeight())
        Column(
            // Solid: Settings' rows didn't belong showing through the choices.
            Modifier.weight(0.45f).fillMaxHeight().tvGlass(TvShapes.panelStart, TvPanelFill.copy(alpha = 1f))
                .verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(tr(R.string.lyrics_style), style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface, modifier = Modifier.padding(bottom = 6.dp))
            for (style in LyricsStyle.entries) {
                Surface(
                    onClick = { onPick(style) },
                    modifier = Modifier.fillMaxWidth()
                        .onFocusChanged { if (it.isFocused) shown = style }
                        .tvItem("$TAG_LYRICS_STYLE/${style.name.lowercase()}", entry = style == current),
                    shape = ClickableSurfaceDefaults.shape(TvShapes.card),
                    colors = ClickableSurfaceDefaults.colors(containerColor = TvGlassFill, focusedContainerColor = scheme.onSurface.copy(alpha = 0.16f)),
                    border = ClickableSurfaceDefaults.border(focusedBorder = tvFocusBorder(TvShapes.card, TV_RING_THIN)),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(style.label, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                            Text(style.note, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2)
                        }
                        if (style == current) Icon(PrismIcons.Check, null, Modifier.size(22.dp), tint = scheme.onSurface)
                    }
                }
            }
        }
    }
}

/** How long the example's sung line takes, then rests, before it's sung again. */
private const val EXAMPLE_LOOP_MS = 3_800L

/** Where the example is held with Reduce motion on: part-way through the line (as the phone's own example). */
private const val EXAMPLE_HELD_MS = 1_300L

/**
 * The lyrics in [style] as the TV draws them: the line before and after resting, the middle one sung word by word, on
 * the lyrics' ground (Bold card's color for Bold card).
 */
@Composable
private fun TvLyricsStyleExample(style: LyricsStyle, modifier: Modifier) {
    val settings = LocalAppSettings.current
    val prefs = remember(settings.lyricsLook, style) { settings.copy(lyricsLook = settings.lyricsLook.startFrom(style)) }
    val look = rememberLyricsLook(prefs, null)
    val axis = remember(settings.lyrics.font, settings.fontChoice) { tvLyricsAxisChoice(settings)?.let(AppFonts::axis) }
    val clock = remember { mutableLongStateOf(EXAMPLE_HELD_MS) }
    // Only while the panel is open (this leaves the composition with it); still with Reduce motion on.
    if (!settings.reduceMotion) LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { t -> clock.longValue = (t - start) % EXAMPLE_LOOP_MS }
    }
    val centred = settings.lyrics.align == LyricsAlign.CENTER
    val base = TextStyle(
        fontSize = 30.sp * look.sizeScale, lineHeight = 38.sp * look.sizeScale, fontWeight = FontWeight(look.weight),
        fontFamily = LocalLyricsFont.current ?: MaterialTheme.typography.bodyLarge.fontFamily,
        textAlign = if (centred) TextAlign.Center else TextAlign.Start,
    )
    val sung = remember(look.uppercase) {
        val words = Regex("\\S+\\s*").findAll(tr(R.string.every_color_finds_its_way)).map { it.value }.toList()
        look.shown(LyricLine(0, words.joinToString(""), 2_800, words.mapIndexed { k, w -> LyricWord(k * 520L, k * 520L + 480L, w) }))
    }
    val ground = look.card?.let { Brush.verticalGradient(listOf(it, lerp(it, Color.Black, 0.35f))) }
        ?: Brush.verticalGradient(listOf(Color(0xFF1A1A22), Color(0xFF0B0B0E)))
    val example = tvExampleLook(look)
    Box(modifier.background(ground).padding(horizontal = 48.dp).testTag("$TAG_LYRICS_STYLE/example/${style.name.lowercase()}"), contentAlignment = Alignment.CenterStart) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy((22 * look.spacing).dp)) {
            RestingLine(look.shown(LyricLine(-1, tr(R.string.somewhere_a_light_is_turning_on))), base, look, 0.7f * look.othersAlpha, Modifier.fillMaxWidth())
            Box(Modifier.fillMaxWidth()) {
                // Glow: a soft light behind the line, from a text shadow (the lyrics page blurs a copy; that's an
                // offscreen layer, too much to keep running in Settings on a TV).
                if (look.halo) Text(
                    sung.text, Modifier.fillMaxWidth(),
                    style = base.copy(fontWeight = FontWeight(look.sungWeight), shadow = Shadow(look.sungSolid.copy(alpha = 0.85f), blurRadius = 18f)),
                    color = Color.Transparent,
                )
                SungLine(sung, clock, base, example, axis, Modifier.fillMaxWidth().testTag("$TAG_LYRICS_STYLE/sung"), onCard = look.card != null)
            }
            RestingLine(look.shown(LyricLine(-1, tr(R.string.we_follow_the_line_of_the))), base, look, 0.7f * look.othersAlpha, Modifier.fillMaxWidth())
        }
    }
}

/**
 * The look the example's sung line is drawn in: [look] without Glow's blurred copy (its light is a shadow behind it
 * instead), its words a step bolder as Glow sets them.
 */
internal fun tvExampleLook(look: LyricsLook): LyricsLook = if (!look.halo) look else look.copy(halo = false, weight = look.weight + 100)

/** Test tags: Settings → Lyrics style ("tv_lyrics_style/glow"), its example ("tv_lyrics_style/example/glow"). */
const val TAG_LYRICS_STYLE = "tv_lyrics_style"

// ============================================================================ TvPlay.kt

/**
 * Starting music from Prism TV's screens, with the calls the phone's screens make (Home, Search's top card, the
 * artist page), so a song, album, playlist, mix or artist plays the same way on both. Each returns false when nothing
 * could start (no connection, YouTube refused), for the screen to say so.
 */
object TvPlay {
    /** A song in a row plays with the rest of the row after it, or as a radio from it ([radio], Quick picks' setting). */
    fun song(c: AppContainer, row: List<BrowseItem>, index: Int, rowTitle: String, radio: Boolean) {
        val songs = row.filterIsInstance<SongItem>().map { it.song }
        val tapped = (row.getOrNull(index) as? SongItem)?.song ?: return
        if (radio || songs.size < 2) c.player.playRadio(tapped)
        else c.player.playQueue(songs, songs.indexOf(tapped).coerceAtLeast(0), QueueSource(QueueKind.OTHER, rowTitle, seedId = tapped.id))
    }

    /** A station or mix: it only exists as a watch queue, started here (as on the phone; a station can open on a live stream). */
    suspend fun mix(c: AppContainer, mix: PlaylistItem): Boolean {
        val r = try {
            withContext(Dispatchers.IO) { c.radio(mix.seedVideoId, mix.id, mix.params, keepFirst = true) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (r == null || r.songs.isEmpty()) return false
        val first = r.songs.first()
        val live = first.isLive || withContext(Dispatchers.IO) {
            withTimeoutOrNull(LIVE_CHECK_MS) { runCatching { c.streams.isLive(first.id) }.getOrDefault(false) } ?: false
        }
        val songs = if (live && !first.isLive) listOf(first.copy(isLive = true)) + r.songs.drop(1) else r.songs
        c.queue.counterparts.putAll(r.counterparts)
        c.player.playQueue(songs, 0, QueueSource(QueueKind.RADIO, mix.title))
        return true
    }

    /**
     * [block]'s answer, or false when it failed; but a cancellation (the page left, a new pick) goes on up rather than
     * counting as a failure ("Couldn't start" was said for a play that was only cancelled).
     */
    internal suspend fun tried(block: suspend () -> Boolean): Boolean = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** An album or playlist from its first song, or shuffled. */
    suspend fun collection(c: AppContainer, item: BrowseItem, shuffle: Boolean = false, from: Int = 0): Boolean = tried tried@{
        val (kind, songs) = withContext<Pair<QueueKind, List<com.prism.music.data.model.Song>>?>(Dispatchers.IO) {
            when (item) {
                is AlbumItem -> QueueKind.ALBUM to c.ytm.album(item.id).songs
                is PlaylistItem -> QueueKind.PLAYLIST to (
                    if (com.prism.music.data.PrismLibrary.isPrismList(item.id)) c.prismLibrary.list(item.id)?.songs.orEmpty() else c.ytm.playlist(item.id).songs
                    )
                else -> null
            }
        } ?: return@tried false
        if (songs.isEmpty()) return@tried false
        c.player.playQueue(songs, from.coerceIn(0, songs.lastIndex), QueueSource(kind, item.title, originId = item.id, page = item), shuffle = shuffle)
        true
    }

    /** An artist, shuffled (YouTube's shuffle of their songs), or their radio ([radio]). */
    suspend fun artist(c: AppContainer, id: String, radio: Boolean = false): Boolean = tried tried@{
        val a = withContext(Dispatchers.IO) { c.ytm.artist(id) }
        val list = (if (radio) a.radioPlaylistId ?: a.shufflePlaylistId else a.shufflePlaylistId ?: a.radioPlaylistId) ?: return@tried false
        val r = withContext(Dispatchers.IO) {
            if (radio) c.radio(a.radioVideoId ?: a.shuffleVideoId, list, a.radioParams ?: a.shuffleParams)
            else c.radio(a.shuffleVideoId ?: a.radioVideoId, list, a.shuffleParams ?: a.radioParams)
        }
        if (r.songs.isEmpty()) return@tried false
        c.player.playQueue(r.songs, 0, QueueSource(QueueKind.RADIO, if (radio) tr(R.string.mix, a.name) else a.name, originId = id))
        true
    }

    /** One song by its id (a link), as the phone plays a link's song: its details from YouTube, then it alone. */
    suspend fun single(c: AppContainer, id: String) {
        val r = withContext(Dispatchers.IO) { runCatching { c.ytm.next(id) }.getOrNull() }
        val song = r?.songs?.firstOrNull { it.id == id } ?: com.prism.music.data.model.Song(id, tr(R.string.loading_2))
        withContext(Dispatchers.Main) { c.player.playSingle(song) }
    }

    private const val LIVE_CHECK_MS = 8_000L
}

// ============================================================================ TvSettings.kt

/** One setting on the TV: a title, its value (a choice) or a switch, and an explanation behind ⓘ (never shown as a note). */
data class TvSetting(val title: String, val value: String? = null, val on: Boolean? = null, val info: String? = null)

/** A group of settings in the left column. */
data class TvSettingGroup(val title: String, val icon: ImageVector, val settings: List<TvSetting>)

/**
 * Settings (TV): the short TV set (account, language, sound quality, lyrics, Sing, ambient screen, text size, about
 * and updates). Groups on the left; moving along them shows each group's settings on the right, where Right enters.
 * OK changes a setting (a switch flips, a choice opens its list); a setting with ⓘ has its explanation one step Right.
 * Built on the phone's settings layout (1.8.0's settings clean-up): the same groups, names and words.
 */
@Composable
fun TvSettingsScreen(
    groups: List<TvSettingGroup>,
    group: Int,
    onGroup: (Int) -> Unit,
    onSetting: (Int) -> Unit,
    onInfo: (Int) -> Unit,
    modifier: Modifier = Modifier,
    focusedSetting: Int? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val light = tvLight()
    Row(modifier.fillMaxSize().padding(start = 48.dp, top = 27.dp, bottom = 27.dp).testTag(TAG_SETTINGS)) {
        LazyColumn(Modifier.width(300.dp).fillMaxHeight().rememberedFocus(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(groups) { i, g ->
                ListItem(
                    selected = i == group,
                    onClick = { onGroup(i) },
                    modifier = Modifier.tvCurrentMark(i == group, light).tvItem("$TAG_SETTINGS/group/$i", entry = i == group && focusedSetting == null).onFocusChanged { if (it.isFocused && i != group) onGroup(i) },
                    leadingContent = { Icon(g.icon, null, Modifier.size(22.dp)) },
                    headlineContent = { Text(g.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = ListItemDefaults.colors(
                        selectedContainerColor = TvGlassFill, focusedContainerColor = scheme.onSurface, focusedContentColor = scheme.surface,
                        focusedSelectedContainerColor = scheme.onSurface, focusedSelectedContentColor = scheme.surface,
                    ),
                    shape = ListItemDefaults.shape(TvShapes.card),
                    border = ListItemDefaults.border(focusedBorder = tvFocusBorder(TvShapes.card, TV_RING_THIN)),

                )
            }
        }
        Spacer(Modifier.width(32.dp))
        val settings = groups.getOrNull(group)?.settings.orEmpty()
        // Right from the groups enters a group's settings at its first one (the design's path), whatever its height.
        val firstSetting = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
        LazyColumn(
            Modifier.weight(1f).fillMaxHeight().tvGlass(TvShapes.panelStart).padding(20.dp)
                .focusProperties { onEnter = { if (byDpad()) firstSetting.requestFocus() } }.focusGroup(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(settings) { i, s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ListItem(
                        selected = false,
                        onClick = { onSetting(i) },
                        modifier = Modifier.weight(1f).then(if (i == 0) Modifier.focusRequester(firstSetting) else Modifier).then(Modifier.tvItem("$TAG_SETTINGS/setting/$i", entry = i == focusedSetting)),
                        headlineContent = { Text(s.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = s.value?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                        trailingContent = s.on?.let { on -> { Switch(checked = on, onCheckedChange = null) } },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = scheme.onSurface, focusedContentColor = scheme.surface),
                        shape = ListItemDefaults.shape(TvShapes.card),
                        border = ListItemDefaults.border(focusedBorder = tvFocusBorder(TvShapes.card, TV_RING_THIN)),
                    )
                    if (s.info != null) {
                        Spacer(Modifier.width(8.dp))
                        TvIconButton(PrismIcons.Info, s.info, { onInfo(i) }, Modifier.tvItem("$TAG_SETTINGS/info/$i"))
                    }
                }
            }
        }
    }
}

/** A setting's explanation (its ⓘ), over the settings until Back or OK. */
@Composable
fun TvInfoCard(title: String, text: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.width(520.dp).tvGlass(TvShapes.panel, TvPanelFill).padding(32.dp).testTag("$TAG_SETTINGS/infocard")) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        Spacer(Modifier.size(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
    }
}

const val TAG_SETTINGS = "tv_settings"

// ============================================================================ TvSetup.kt

/**
 * First run (TV): welcome, then "Sign in with your phone" (the phone's Prism sends the account over the encrypted
 * home-network link, after the listener confirms on the phone) or "Continue without an account". The TV's language
 * is Prism's. Focus opens on "Sign in with your phone".
 */
@Composable
fun TvWelcomeScreen(onPhone: () -> Unit, onSkip: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize().testTag(TAG_WELCOME), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(180.dp))
            Text(tr(R.string.welcome_to_prism), style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground)
            Spacer(Modifier.height(10.dp))
            Text(tr(R.string.tv_welcome_line), style = MaterialTheme.typography.titleLarge, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(40.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                TvButton(tr(R.string.tv_sign_in_with_phone), onPhone, Modifier.tvItem("$TAG_WELCOME/phone", entry = true), icon = PrismIcons.Phone, primary = true)
                TvButton(tr(R.string.tv_continue_without_account), onSkip, Modifier.tvItem("$TAG_WELCOME/skip"))
            }
        }
    }
}

/**
 * Pairing a phone (TV): the code the phone enters (and a QR code the phone's camera can read instead), with the
 * steps beside it. Used for signing in with the phone and for "Use your phone as a remote". Focus is on Cancel; the
 * screen moves on by itself when the phone confirms.
 */
@Composable
fun TvPairScreen(
    title: String, code: String, link: String, tvName: String, status: String, onCancel: () -> Unit, modifier: Modifier = Modifier,
    /** Signing in: what to tap on the phone once paired, and how the library comes over too. */
    signIn: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier.fillMaxSize().padding(horizontal = 96.dp, vertical = 40.dp).testTag(TAG_PAIR), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground)
            Spacer(Modifier.height(20.dp))
            Step(1, tr(R.string.tv_pair_step_open))
            // Where on the phone, in its own words (1.8.1, Reddit: "I had to stop and think about how to finish"): the
            // line under the player's controls, a plain tap; then Remote beside this TV.
            Step(2, tr(R.string.tv_pair_step_where, tvName))
            Step(3, tr(R.string.tv_pair_step_code))
            if (signIn) Step(4, tr(R.string.tv_pair_step_sign_in))
            Spacer(Modifier.height(16.dp))
            Text(code.chunked(3).joinToString(" "), style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = 6.sp), color = scheme.onBackground, modifier = Modifier.testTag("$TAG_PAIR/code"))
            Spacer(Modifier.height(8.dp))
            Text(status, style = MaterialTheme.typography.titleMedium, color = scheme.primary)
            Spacer(Modifier.height(20.dp))
            TvButton(tr(R.string.cancel), onCancel, Modifier.tvItem("$TAG_PAIR/cancel", entry = true))
        }
        Spacer(Modifier.width(48.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(280.dp).background(Color.White, RoundedCornerShape(18.dp)).padding(18.dp)) { QrCode(link, Modifier.fillMaxSize()) }
            Spacer(Modifier.height(14.dp))
            Text(tr(R.string.tv_pair_qr), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.width(280.dp))
        }
    }
}

@Composable
private fun Step(n: Int, text: String) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).tvGlass(CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
        }
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, color = scheme.onBackground)
    }
}

const val TAG_WELCOME = "tv_welcome"
const val TAG_PAIR = "tv_pair"
