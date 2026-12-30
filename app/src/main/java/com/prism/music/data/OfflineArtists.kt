package com.prism.music.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadata
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.db.ArtistPlays
import com.prism.music.data.db.PlayEventEntity
import com.prism.music.data.db.SongPlays
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.SearchRank
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.ArtistPage
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.CollectionKind
import com.prism.music.data.model.CollectionPage
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.tr
import com.prism.music.trp
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Artists without a network (1.8.2; a listener asked, Reddit). A page opened online is kept the way albums and playlists
 * are ([OfflineLibrary.saveArtist]). Offline that copy opens; with no copy, a page is built from what's on the phone:
 * downloads, files, liked and played songs, the albums those come from, and the artist's photo if it's kept.
 */
class ArtistOpened(
    val page: ArtistPage,
    /** Not YouTube's answer of a moment ago: a copy kept earlier, or a page built from the phone. */
    val kept: Boolean = false,
    /** Built from what's on the phone, with no kept copy behind it. */
    val fromPhone: Boolean = false,
)

/** How big a kept artist's photo is saved: their page shows it the width of the phone. */
private const val ARTIST_PHOTO_PX = 1440

/**
 * An artist's page: from YouTube when there's a network; else (or when asking fails) the copy kept, or one made from the
 * phone. Throws what asking threw when there's nothing at all to show.
 */
suspend fun AppContainer.openArtist(id: String): ArtistOpened {
    if (!network.isOnline()) return artistOffline(id) ?: throw java.io.IOException(tr(R.string.you_re_offline_check_your_connection))
    return try {
        ArtistOpened(ytm.artist(id))
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        artistOffline(id) ?: throw e
    }
}

/** Keeps [page] and, unless data saver holds it back, the artist's photo. In the background: leaving the page doesn't stop it. */
fun AppContainer.keepArtist(page: ArtistPage) {
    scope.launch(Dispatchers.IO) {
        if (offline.saveArtist(page) && !dataSaving()) artwork.save(page.thumbnail, ARTIST_PHOTO_PX)
    }
}

/** The copy kept of artist [id], else a page made from the phone; null when Prism knows nothing about them. */
suspend fun AppContainer.artistOffline(id: String): ArtistOpened? = withContext(Dispatchers.IO) {
    offline.artist(id)?.let { return@withContext ArtistOpened(it, kept = true) }
    val name = artistName(id)
    name?.let { offline.artistNamed(it) }?.let { return@withContext ArtistOpened(it, kept = true) }
    if (name == null) return@withContext null
    val songs = artistSongsOnPhone(id, name)
    // Their real id when a song says it, so stars and "name:" pages agree with the rest of Prism.
    val realId = if (!id.startsWith(YouTubeMusic.ARTIST_BY_NAME)) id else songs.firstNotNullOfOrNull { s -> s.artists.firstOrNull { sameArtist(it, null, name) }?.id } ?: id
    ArtistOpened(ArtistFromPhone.page(realId, name, songs, artistPhoto(realId, name, songs)), kept = true, fromPhone = true)
}

/**
 * Every song by the artist Prism has: on the phone first (downloads, then files), then liked and played ones. Those that
 * can't play offline are at the end ([AppContainer.availableOffline] tells them apart).
 */
suspend fun AppContainer.artistSongsOnPhone(id: String, name: String): List<Song> = withContext(Dispatchers.IO) {
    val realId = id.takeUnless { it.startsWith(YouTubeMusic.ARTIST_BY_NAME) }
    fun by(s: Song) = s.artists.any { sameArtist(it, realId, name) }
    // A failed read leaves what's on the phone: the artist's page asks with nothing to catch it.
    val rows = readOrElse("$name's songs", emptyList()) {
        (realId?.let { db.songs().mineWithArtistId(it) }.orEmpty() + (if (name.isBlank()) emptyList() else db.songs().mineWithArtistName(name))).map { it.toSong() }
    }
    val all = (downloads.completedSongs() + localMusic.tracks.value.map { it.song } + rows).filter(::by).distinctBy { it.id }
    val (here, elsewhere) = all.partition { availableOffline(it.id) }
    here + elsewhere
}

/**
 * An album's page made from its songs on the phone, for an album with no kept copy (offline, from an artist's page or the
 * Downloads page, which used to end on an error). Null when none of its songs are here.
 */
suspend fun AppContainer.albumFromPhone(id: String): CollectionPage? = withContext(Dispatchers.IO) {
    val songs = (downloads.completedSongs().filter { it.album?.id == id } + db.songs().mineOnAlbum(id).map { it.toSong() }).distinctBy { it.id }
    val first = songs.firstOrNull() ?: return@withContext null
    val artists = first.artists
    CollectionPage(
        id = id, kind = CollectionKind.ALBUM, title = first.album?.title ?: return@withContext null,
        subtitle = artists.joinToString(", ") { it.name }, thumbnail = songs.firstNotNullOfOrNull { it.thumbnail },
        songs = songs, artists = artists,
    )
}

/** Whether tapping [item] goes anywhere without a network; [phone]: the page's artist's songs Prism has. Touches files: off the main thread. */
fun AppContainer.opensOffline(item: BrowseItem, phone: List<Song>): Boolean = when (item) {
    is SongItem -> availableOffline(item.id)
    is AlbumItem -> offline.savedAt(item.id) > 0 || phone.any { it.album?.id == item.id }
    is PlaylistItem -> !item.isMix && offline.savedAt(item.id) > 0
    is ArtistItem -> offline.hasArtist(item.id)
    else -> false
}

private suspend fun AppContainer.artistName(id: String): String? {
    if (id.startsWith(YouTubeMusic.ARTIST_BY_NAME)) return id.removePrefix(YouTubeMusic.ARTIST_BY_NAME)
    library.artists.value.firstOrNull { it.id == id }?.let { return it.title }
    artistPrefs.favorites.value.firstOrNull { it.id == id }?.let { return it.name }
    val rows = db.songs().mineWithArtistId(id, limit = 5).map { it.toSong() }
    return (downloads.completedSongs() + rows).firstNotNullOfOrNull { s -> s.artists.firstOrNull { it.id == id }?.name?.takeIf(String::isNotBlank) }
}

/** The artist's photo if it's on the phone (it shows without a network); else a cover of theirs, for the page's colors. */
private fun AppContainer.artistPhoto(id: String, name: String, songs: List<Song>): String? {
    val known = listOfNotNull(
        library.artists.value.firstOrNull { it.id == id }?.thumbnail,
        artistPrefs.favorites.value.firstOrNull { it.id == id }?.thumbnail,
        library.artistPhoto(library.artistThumbs.value, id, name),
    )
    return known.firstOrNull { artwork.has(it) } ?: songs.firstOrNull { artwork.has(it.thumbnail) }?.thumbnail ?: known.firstOrNull() ?: songs.firstNotNullOfOrNull { it.thumbnail }
}

private fun sameArtist(ref: ArtistRef, id: String?, name: String) =
    (id != null && ref.id == id) || (name.isNotBlank() && SearchRank.norm(ref.name) == SearchRank.norm(name))

/** The page itself, apart from the phone it's read from. */
internal object ArtistFromPhone {
    /** [songs] in the order they should list. Shelf titles are the ones the artist page sorts by, not shown as they are. */
    fun page(id: String, name: String, songs: List<Song>, photo: String?): ArtistPage {
        val (videos, tracks) = songs.partition { it.isVideo }
        val albums = LibraryRepository.albumsFrom(tracks)
        return ArtistPage(
            id = id, name = name, thumbnail = photo, description = null, subscribers = null,
            shelves = listOfNotNull(
                Shelf("Songs", items = tracks.map(::SongItem)).takeIf { tracks.isNotEmpty() },
                Shelf("Albums", items = albums).takeIf { albums.isNotEmpty() },
                Shelf("Videos", items = videos.map(::SongItem)).takeIf { videos.isNotEmpty() },
            ),
            radioPlaylistId = null, shufflePlaylistId = null,
        )
    }
}

// ============================================================================ Pictures.kt

/**
 * Pictures the listener picks for Prism (a Blend's cover, their profile picture): read from the photo picker, cut to
 * a centred square at most [size] px, and kept as a JPEG in Prism's own files (so they're in backups). The original
 * is never touched.
 */
object Pictures {
    suspend fun saveSquare(context: Context, uri: Uri, dest: File, size: Int = 1080): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = decode(context, uri, size) ?: return@runCatching false
            val side = min(bitmap.width, bitmap.height)
            val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
            val out = if (side > size) Bitmap.createScaledBitmap(square, size, size, true) else square
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile, dest.name + ".tmp")
            tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            tmp.renameTo(dest) || run { dest.delete(); tmp.renameTo(dest) }
        }.getOrDefault(false)
    }

    /** The picture, turned the right way up (ImageDecoder reads the camera's rotation), about [size] px on its short side. */
    private fun decode(context: Context, uri: Uri, size: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val short = min(info.size.width, info.size.height)
                if (short > size) {
                    val k = size.toFloat() / short
                    decoder.setTargetSize(max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()))
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }
}

// ============================================================================ PlaylistMembership.kt

/**
 * #246 (1.8.1): which of the listener's playlists already hold a song, for Add to playlist's marks. Only what the phone
 * already knows: Prism playlists' own songs, the copies of YouTube Music playlists kept for offline (any opened one), and
 * what was added from this phone since. Nothing is asked from YouTube for it, so a playlist never opened here has no mark.
 */
object PlaylistMembership {
    /** Songs added to a YouTube Music playlist from this phone since Prism started (its kept copy may not have them yet). */
    private val added = ConcurrentHashMap<String, MutableSet<String>>()
    /** Songs removed from a YouTube Music playlist from this phone since Prism started. */
    private val removed = ConcurrentHashMap<String, MutableSet<String>>()
    /** Monotonic revision counter bumped whenever session membership changes so Compose observers recompute immediately. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** One playlist, however its id is written ("VLPL…" opened from the library, "PL…" for adding). */
    internal fun key(id: String): String = id.removePrefix("VL")

    /** [ids] went into the playlist [playlistId]. */
    fun noteAdded(playlistId: String, ids: Collection<String>) {
        if (ids.isEmpty()) return
        val k = key(playlistId)
        removed[k]?.removeAll(ids.toSet())
        added.getOrPut(k) { ConcurrentHashMap.newKeySet() }.addAll(ids)
        _changes.value = _changes.value + 1
    }

    /** [ids] were taken out of the playlist [playlistId] again: they no longer count as present. */
    fun noteRemoved(playlistId: String, ids: Collection<String>) {
        if (ids.isEmpty()) return
        val k = key(playlistId)
        added[k]?.removeAll(ids.toSet())
        removed.getOrPut(k) { ConcurrentHashMap.newKeySet() }.addAll(ids)
        _changes.value = _changes.value + 1
    }

    /** Forgets this session's additions/removals (signing out, switching accounts; tests). */
    fun forget() {
        added.clear()
        removed.clear()
        _changes.value = _changes.value + 1
    }

    /**
     * How many of [ids] each playlist in [contents] (playlist id → its songs' ids) holds, with this session's additions;
     * playlists holding none are left out.
     */
    fun counts(ids: Collection<String>, contents: Map<String, Collection<String>>): Map<String, Int> {
        val wanted = ids.toSet()
        if (wanted.isEmpty()) return emptyMap()
        return contents.keys.mapNotNull { id ->
            val k = key(id)
            val base = contents[id].orEmpty().toSet() - removed[k].orEmpty()
            val has = (base + added[k].orEmpty()).count { it in wanted }
            if (has > 0) id to has else null
        }.toMap()
    }

    /**
     * The songs the phone knows each of [playlists] to hold: a Prism playlist's own, else the copy kept when it was last
     * opened ([OfflineLibrary.page]). Reads files: call off the main thread.
     */
    fun known(
        playlists: List<PlaylistItem>,
        prism: Map<String, List<String>>,
        kept: (String) -> List<String>?,
    ): Map<String, List<String>> = playlists.associate { p ->
        p.id to (prism[p.id] ?: kept(p.id) ?: kept(key(p.id)) ?: kept("VL" + key(p.id)) ?: emptyList())
    }
}

// ============================================================================ PrismAccount.kt

/**
 * A Prism Account: who the listener is in Prism, kept only on this phone (and in their backups). There's no Prism
 * server, so it's not a sign-in anywhere: a name and a picture that Prism uses wherever it names you (Home's greeting,
 * Blend, Listen Together, handoff, the player's "Sam's Phone"), and the owner of everything Prism keeps on the phone
 * (likes, Prism playlists, saved albums, starred artists, Replay). Making one changes nothing that's already there.
 *
 * With YouTube Music signed in as well, [bringOver] copies that account's playlists, saved albums and artists into
 * Prism, so they stay on the phone after signing out (liked songs are on the phone already).
 */
class PrismAccount(private val c: AppContainer) {
    @Serializable
    data class Profile(
        val name: String,
        val createdAt: Long,
        /** Moves on when the picture changes (so pictures showing it reload); 0 when there's none. */
        val picture: Long = 0,
        /** One of Prism's own pictures ([com.prism.music.ui.theme.PrismAvatar] id), when no photo is picked. */
        val avatar: String? = null,
        /** YouTube Music playlist id → the Prism playlist it was copied into. */
        val brought: Map<String, String> = emptyMap(),
        val broughtAt: Long = 0,
    )

    private val dir = File(c.app.filesDir, "account")
    private val file = File(dir, "profile.json")
    val pictureFile = File(dir, "picture.jpg")

    private val _profile = MutableStateFlow(read())
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    private fun read(): Profile? = runCatching { InnerTube.json.decodeFromString(Profile.serializer(), file.readText()) }.getOrNull()

    private fun write(p: Profile?) {
        _profile.value = p
        runCatching {
            if (p == null) { file.delete(); return@runCatching }
            dir.mkdirs()
            val tmp = File(dir, "profile.json.tmp")
            tmp.writeText(InnerTube.json.encodeToString(Profile.serializer(), p))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    /** Re-reads the profile (after a backup is restored). */
    fun reload() { _profile.value = read() }

    fun create(name: String) {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return
        write(_profile.value?.copy(name = clean) ?: Profile(clean, System.currentTimeMillis()))
    }

    fun rename(name: String) = create(name)

    suspend fun setPicture(uri: Uri): Boolean {
        val p = _profile.value ?: return false
        val ok = Pictures.saveSquare(c.app, uri, pictureFile, size = 720)
        if (ok) write(p.copy(picture = System.currentTimeMillis(), avatar = null))
        return ok
    }

    /** One of Prism's own pictures instead of a photo (the photo, if any, goes). */
    fun setAvatar(id: String) {
        val p = _profile.value ?: return
        pictureFile.delete()
        write(p.copy(picture = 0, avatar = id))
    }

    fun clearPicture() {
        pictureFile.delete()
        _profile.value?.let { write(it.copy(picture = 0, avatar = null)) }
    }

    /** Removes the name and picture only: the music, likes, playlists and history on the phone stay. */
    fun delete() {
        pictureFile.delete()
        write(null)
    }

    // ------------------------------------------------------------ YouTube Music library into Prism

    data class Brought(val playlists: Int, val albums: Int, val artists: Int, val failed: Int)

    /**
     * Copies the signed-in YouTube Music library into Prism: each playlist becomes a Prism playlist (copied again on a
     * later run, songs and all, rather than twice), saved albums are saved in Prism, and the library's artists are
     * starred here (on this phone only). The account itself isn't changed. [progress] gets "3 of 12 playlists…".
     */
    suspend fun bringOver(progress: (String) -> Unit = {}): Brought = withContext(Dispatchers.IO) {
        if (!c.settings.current.isLoggedIn) return@withContext Brought(0, 0, 0, 0)
        runCatching { c.library.sync() }
        val lists = c.library.playlists.value.filterIsInstance<PlaylistItem>()
            .filter { !it.isMix && !it.id.startsWith("LM") && !it.id.startsWith("SE") && !PrismLibrary.isPrismList(it.id) }
        val brought = (_profile.value?.brought ?: emptyMap()).toMutableMap()
        var copied = 0
        var failed = 0
        lists.forEachIndexed { i, p ->
            progress(tr(R.string.playlists_of, i + 1, lists.size))
            val page = runCatching { c.ytm.playlistAll(p.id) }.getOrNull()
            if (page == null) { failed++; return@forEachIndexed }
            val songs = page.songs.filterNot { it.isLive }
            val existing = brought[p.id]?.let { c.prismLibrary.list(it) }
            if (existing != null) {
                c.prismLibrary.rename(existing.id, p.title, existing.description)
                c.prismLibrary.replace(existing.id, songs)
            } else {
                brought[p.id] = c.prismLibrary.create(p.title, songs, tr(R.string.from_youtube_music))
            }
            copied++
        }
        progress(tr(R.string.albums_and_artists))
        val now = System.currentTimeMillis()
        val albums = c.library.albums.value.filterIsInstance<AlbumItem>()
        albums.forEach { a ->
            if (!c.prismLibrary.isSaved(a.id)) c.prismLibrary.saveAlbum(SavedAlbum(a.id, a.title, a.subtitle, a.thumbnail, a.playlistId, now))
        }
        val starred = c.artistPrefs.favorites.value.map { it.id }.toSet()
        // Only the artists the account follows (#182): the library's artist list also holds the artist of every
        // library song, which starred ~1,000 artists for one listener.
        val artists = runCatching { c.ytm.librarySubscriptions() }.getOrDefault(emptyList())
        artists.filter { it.id !in starred }.forEach { a -> c.artistPrefs.setFavorite(FavoriteArtist(a.id, a.title, a.thumbnail), true) }
        _profile.value?.let { write(it.copy(brought = brought, broughtAt = now)) }
        Brought(copied, albums.size, artists.size, failed)
    }
}

// ============================================================================ Recap.kt

/**
 * The monthly recap's dates (1.8.5), on the phone's own clock: last month's recap shows on Home for the first
 * [CARD_DAYS] days of a month, and its notice (off unless turned on) comes on the 1st at 10:00.
 */
object RecapCalendar {
    /** Last month's recap is on Home from the 1st to this day of the month. */
    const val CARD_DAYS = 7
    private const val NOTICE_HOUR = 10

    /** [month] from its first millisecond to its last, in [zone] (as [RewindCalendar.bounds] does a year). */
    fun bounds(month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        return start to end
    }

    /** The month whose recap is on Home at [now]: last month, during a month's first [CARD_DAYS] days; else none. */
    fun cardMonth(now: Long, zone: ZoneId = ZoneId.systemDefault()): YearMonth? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return if (today.dayOfMonth <= CARD_DAYS) YearMonth.from(today).minusMonths(1) else null
    }

    /**
     * When [month]'s recap is told about: 10:00 on the 1st of the month after. November's waits a day, for 2 December:
     * 1 December at 10:00 is "Your Rewind is ready" ([Rewinds.schedule]), and two notices from Prism at once is one too many.
     */
    fun noticeAt(month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): Long {
        val first = month.plusMonths(1).atDay(1)
        val day: LocalDate = if (first.monthValue == RewindCalendar.OPENS_MONTH && first.dayOfMonth == RewindCalendar.OPENS_DAY) first.plusDays(1) else first
        return day.atTime(NOTICE_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
    }

    /** The next recap to tell about after [now], and when: this month's if last month's notice time has passed. */
    fun nextNotice(now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<YearMonth, Long> {
        val last = YearMonth.from(Instant.ofEpochMilli(now).atZone(zone).toLocalDate()).minusMonths(1)
        val at = noticeAt(last, zone)
        return if (now < at) last to at else last.plusMonths(1) to noticeAt(last.plusMonths(1), zone)
    }

    /** "October", in the listener's language. */
    fun name(month: YearMonth, locale: Locale = Locale.getDefault()): String =
        month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
}

/** Last month at a glance, for Home's card. */
data class RecapCard(val month: YearMonth, val totalMs: Long, val plays: Int, val topSong: SongPlays?, val topArtist: ArtistPlays?)

class Recaps(private val c: AppContainer) {
    /**
     * The recap card to show now, or null: outside a month's first week, or after a month too quiet to tell a story of
     * (as a light Replay story: under [StoryParts.LIGHT_MS] listened). Counts what Replay counts ("Count history from").
     */
    suspend fun card(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): RecapCard? {
        val month = RecapCalendar.cardMonth(now, zone) ?: return null
        return of(month, zone)
    }

    /** [month]'s recap at a glance, or null when it was too quiet. */
    suspend fun of(month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): RecapCard? {
        val stats = c.imports.replay()
        val (from, to) = RecapCalendar.bounds(month, zone)
        val total = stats.totalMs(from, to)
        if (total <= StoryParts.LIGHT_MS) return null
        return RecapCard(month, total, stats.count(from, to), stats.topSongs(from, to, 1).firstOrNull(), stats.topArtists(from, to, 1).firstOrNull())
    }

    companion object {
        /** The notice for the next recap ([RecapCalendar.nextNotice]); always lined up, it posts only if the switch is on then. */
        fun schedule(context: Context, now: Long = System.currentTimeMillis(), handled: YearMonth? = null) {
            val (month, at) = next(now, handled)
            WorkManager.getInstance(context).enqueueUniqueWork(
                "recap_$month", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<RecapWorker>().setInitialDelay((at - now).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                    .setInputData(androidx.work.workDataOf(RecapWorker.MONTH to month.toString())).build(),
            )
        }

        /**
         * The notice to line up next: at app start ([handled] null) the calendar's next one; after [handled]'s worker
         * ran, always the month after it. Not the calendar's then: a time zone or clock that moved back can make it
         * name [handled] again, whose unique work is the one running, so KEEP would drop it and the chain would stop.
         */
        fun next(now: Long, handled: YearMonth?, zone: ZoneId = ZoneId.systemDefault()): Pair<YearMonth, Long> =
            if (handled == null) RecapCalendar.nextNotice(now, zone)
            else handled.plusMonths(1).let { it to RecapCalendar.noticeAt(it, zone) }

        /**
         * Whether [month]'s notice goes out: switched on, a month with a recap ([hasRecap]), and later than the last
         * month told ([toldMonth]): a time zone or clock moved back lines the same month up again (as [Rewinds.tells]).
         */
        fun tells(month: YearMonth, on: Boolean, toldMonth: YearMonth?, hasRecap: Boolean): Boolean =
            on && hasRecap && (toldMonth == null || month > toldMonth)

        /** The deep link that opens [month]'s story on Replay. */
        fun link(month: YearMonth) = "prism://recap/$month"
    }
}

/** The 1st of the month: tells the listener last month's recap is ready (if turned on, and they listened), then lines up the next. */
class RecapWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val month = inputData.getString(MONTH)?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        val prefs = applicationContext.getSharedPreferences("recap", Context.MODE_PRIVATE)
        val told = prefs.getString(TOLD, null)?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        if (month != null && c.settings.current.behavior.recapNotify &&
            Recaps.tells(month, on = true, toldMonth = told, hasRecap = runCatching { c.recaps.of(month) }.getOrNull() != null)
        ) {
            prefs.edit().putString(TOLD, month.toString()).apply()
            Notifications.post(
                applicationContext, Notifications.REPLAY_NEWS, 5200 + month.monthValue,
                tr(R.string.recap_ready_title, RecapCalendar.name(month)), tr(R.string.recap_ready_text), Recaps.link(month),
            )
        }
        // The month after this one, under its own name: never this running work's (see Recaps.next).
        Recaps.schedule(applicationContext, handled = month)
        return Result.success()
    }

    companion object {
        const val MONTH = "month"
        /** The last month whose notice went out ("2026-10"). */
        private const val TOLD = "told_month"
    }
}

// ============================================================================ RecentCollections.kt

/**
 * The albums and playlists played lately, newest first (#196): Home's Recently played can list them instead of every
 * song. Kept on the phone ("recent_collections" prefs), the last [KEEP].
 */
class RecentCollections(context: Context) {
    @Serializable
    private data class Entry(val album: Boolean, val id: String, val title: String, val subtitle: String, val thumbnail: String?, val playlistId: String? = null)

    private val prefs = context.getSharedPreferences("recent_collections", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<BrowseItem>> = _items

    /** [item] was just played: it moves to the front. Only albums and (not mix) playlists count. */
    fun played(item: BrowseItem) {
        val entry = when (item) {
            is AlbumItem -> Entry(true, item.id, item.title, item.subtitle, item.thumbnail, item.playlistId)
            is PlaylistItem -> if (item.isMix) return else Entry(false, item.id, item.title, item.subtitle, item.thumbnail)
            else -> return
        }
        val next = (listOf(entry) + entries().filterNot { it.id == entry.id }).take(KEEP)
        prefs.edit().putString(KEY, json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Entry.serializer()), next)).apply()
        _items.value = next.map { it.toItem() }
    }

    private fun entries(): List<Entry> = runCatching {
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Entry.serializer()), prefs.getString(KEY, null) ?: "[]")
    }.getOrDefault(emptyList())

    private fun load(): List<BrowseItem> = entries().map { it.toItem() }

    private fun Entry.toItem(): BrowseItem =
        if (album) AlbumItem(id, title, subtitle, thumbnail, playlistId) else PlaylistItem(id, title, subtitle, thumbnail)

    private companion object {
        const val KEY = "items"
        const val KEEP = 20
    }
}

// ============================================================================ ReplayBuckets.kt

/**
 * Replay's graphs by time (#286, #287, 1.8.1): the stretches a chart's bars stand for (hours, days, weeks or months on
 * the phone's clock, whatever daylight saving does) and the listening in each. Until 1.8.1 Replay only drew months, so a
 * week or a month had no graph at all, and the Home card always showed this year's months.
 */
object ReplayBuckets {
    enum class Unit { HOUR, DAY, WEEK, MONTH }

    /** One bar: from [start] up to (not including) [end]. */
    data class Bucket(val start: Long, val end: Long)

    /** What a chart of [from]..[to] is drawn in: a day by hours, up to two months by days, half a year by weeks, else months. */
    fun unitFor(from: Long, to: Long): Unit {
        val hours = (to - from) / 3_600_000.0
        return when {
            hours <= 25.5 -> Unit.HOUR
            hours <= 62 * 24.0 -> Unit.DAY
            hours <= 183 * 24.0 -> Unit.WEEK
            else -> Unit.MONTH
        }
    }

    /** The start of the [unit] that [at] falls in. */
    fun startOf(at: Long, unit: Unit, zone: ZoneId, firstDay: DayOfWeek = DayOfWeek.MONDAY): ZonedDateTime {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        return when (unit) {
            Unit.HOUR -> t.truncatedTo(ChronoUnit.HOURS)
            Unit.DAY -> t.toLocalDate().atStartOfDay(zone)
            Unit.WEEK -> t.toLocalDate().with(TemporalAdjusters.previousOrSame(firstDay)).atStartOfDay(zone)
            Unit.MONTH -> t.toLocalDate().withDayOfMonth(1).atStartOfDay(zone)
        }
    }

    private fun ZonedDateTime.next(unit: Unit): ZonedDateTime = when (unit) {
        Unit.HOUR -> plusHours(1)
        // By the date, not 24 hours: a day of a clock change is 23 or 25 hours long.
        Unit.DAY -> toLocalDate().plusDays(1).atStartOfDay(zone)
        Unit.WEEK -> toLocalDate().plusWeeks(1).atStartOfDay(zone)
        Unit.MONTH -> toLocalDate().plusMonths(1).atStartOfDay(zone)
    }

    /** The [unit]s from the one [from] falls in up to [until] (at most [MAX] of them). */
    fun edges(from: Long, until: Long, unit: Unit, zone: ZoneId, firstDay: DayOfWeek = DayOfWeek.MONDAY): List<Bucket> {
        val out = ArrayList<Bucket>()
        var start = startOf(from, unit, zone, firstDay)
        while (start.toInstant().toEpochMilli() < until && out.size < MAX) {
            val end = start.next(unit)
            out += Bucket(start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli())
            start = end
        }
        return out
    }

    /** The last [n] days, today last. */
    fun lastDays(n: Int, now: Long, zone: ZoneId): List<Bucket> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val from = today.minusDays((n - 1).toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        return edges(from, today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), Unit.DAY, zone)
    }

    /** The last [n] weeks as the phone's region starts them ([firstDay]), this week last. */
    fun lastWeeks(n: Int, now: Long, zone: ZoneId, firstDay: DayOfWeek): List<Bucket> {
        val week = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(firstDay))
        val from = week.minusWeeks((n - 1).toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        return edges(from, week.plusWeeks(1).atStartOfDay(zone).toInstant().toEpochMilli(), Unit.WEEK, zone, firstDay)
    }

    /** This year's months so far, January first, this month last. */
    fun monthsSoFar(now: Long, zone: ZoneId): List<Bucket> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val from = LocalDate.of(today.year, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        return edges(from, today.withDayOfMonth(1).plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli(), Unit.MONTH, zone)
    }

    /** Listening ([playedMs] of plays at [at]) in each bucket; plays outside them aren't counted. */
    fun sum(buckets: List<Bucket>, at: LongArray, playedMs: LongArray): List<Long> {
        val out = LongArray(buckets.size)
        if (buckets.isEmpty()) return out.toList()
        val starts = LongArray(buckets.size) { buckets[it].start }
        for (i in at.indices) {
            val t = at[i]
            var k = java.util.Arrays.binarySearch(starts, t)
            if (k < 0) k = -k - 2
            if (k < 0 || t >= buckets[k].end) continue
            out[k] += playedMs[i]
        }
        return out.toList()
    }

    /** The bar with the most listening (null: none had any). */
    fun busiest(values: List<Long>): Int? = values.indices.filter { values[it] > 0 }.maxByOrNull { values[it] }

    /** The index of the bar [now] falls in (null: none, a stretch in the past). */
    fun current(buckets: List<Bucket>, now: Long): Int? = buckets.indexOfFirst { now >= it.start && now < it.end }.takeIf { it >= 0 }

    /**
     * Which of [n] bars of [unit] get a label under them, so the labels never crowd: every sixth hour, each day of a
     * week (else about six days), about five weeks, every month up to a year (else about eight).
     */
    fun labeled(n: Int, unit: Unit): Set<Int> {
        if (n <= 0) return emptySet()
        val step = when (unit) {
            Unit.HOUR -> 6
            Unit.DAY -> if (n <= 7) 1 else kotlin.math.ceil(n / 6.0).toInt()
            Unit.WEEK -> kotlin.math.ceil(n / 5.0).toInt()
            Unit.MONTH -> if (n <= 12) 1 else kotlin.math.ceil(n / 8.0).toInt()
        }.coerceAtLeast(1)
        return (0 until n step step).toSet()
    }

    const val MAX = 400
}

// ============================================================================ ReplayStats.kt

/** When you listen: by hour and weekday, your longest run of days, and your biggest day. */
class Habits(
    /** Milliseconds listened in each hour of the day, 0 = midnight. */
    val byHour: LongArray,
    /** Milliseconds listened on each weekday, 0 = Monday. */
    val byWeekday: LongArray,
    val longestStreak: Int,
    val biggestDay: LocalDate?,
    val biggestDayMs: Long,
) {
    val peakHour: Int get() = byHour.indices.maxByOrNull { byHour[it] } ?: 20
    val topWeekday: Int get() = byWeekday.indices.maxByOrNull { byWeekday[it] } ?: 5
    private val total: Long get() = byHour.sum().coerceAtLeast(1)
    /** Share of listening between 10 PM and 4 AM. */
    val nightShare: Double get() = (listOf(22, 23, 0, 1, 2, 3).sumOf { byHour[it] }).toDouble() / total
    /** Share of listening between 5 and 9 AM. */
    val morningShare: Double get() = ((5..8).sumOf { byHour[it] }).toDouble() / total
}

@kotlinx.serialization.Serializable
data class Personality(val name: String, val line: String)

object ReplayStats {
    val weekdays = listOf(tr(R.string.monday), tr(R.string.tuesday), tr(R.string.wednesday), tr(R.string.thursday), tr(R.string.friday), tr(R.string.saturday), tr(R.string.sunday))

    fun hourLabel(h: Int): String = when (h) {
        0 -> tr(R.string.t_12_am); 12 -> tr(R.string.t_12_pm)
        in 1..11 -> "$h AM"
        else -> "${h - 12} PM"
    }

    fun habits(events: List<PlayEventEntity>, zone: ZoneId = ZoneId.systemDefault()): Habits {
        val byHour = LongArray(24)
        val byWeekday = LongArray(7)
        val byDay = HashMap<LocalDate, Long>()
        for (e in events) {
            val t = Instant.ofEpochMilli(e.timestamp).atZone(zone)
            byHour[t.hour] += e.playedMs
            byWeekday[t.dayOfWeek.value - 1] += e.playedMs
            byDay.merge(t.toLocalDate(), e.playedMs, Long::plus)
        }
        var longest = 0
        var run = 0
        var prev: LocalDate? = null
        for (d in byDay.keys.sorted()) {
            run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
            longest = maxOf(longest, run)
            prev = d
        }
        val biggest = byDay.maxByOrNull { it.value }
        return Habits(byHour, byWeekday, longest, biggest?.key, biggest?.value ?: 0)
    }

    /**
     * Your listening personality: whichever of these describes you most strongly,
     * each measured against what would make it stand out.
     */
    fun personality(
        totalMs: Long,
        topFiveArtistsMs: Long,
        artistCount: Int,
        newArtistCount: Int?,
        plays: Int,
        songCount: Int,
        topSongPlays: Int,
        topSongTitle: String?,
        activeDays: Int,
        topGenreShare: Double?,
        habits: Habits,
    ): Personality {
        val total = totalMs.coerceAtLeast(1).toDouble()
        val loyal = topFiveArtistsMs / total
        val minutesPerDay = totalMs / 60_000.0 / activeDays.coerceAtLeast(1)
        val candidates = buildList {
            add(Triple(loyal / 0.55, tr(R.string.the_loyalist), tr(R.string.you_know_what_you_love_your, (loyal * 100).toInt())))
            if (newArtistCount != null && artistCount > 0) {
                val share = newArtistCount.toDouble() / artistCount
                add(Triple(share / 0.35, tr(R.string.the_explorer), trp(R.plurals.explorer_n_of_artists, artistCount, newArtistCount, artistCount)))
            }
            if (songCount > 0) add(Triple(plays.toDouble() / songCount / 4.0, tr(R.string.the_replayer),
                tr(R.string.when_a_song_hits_you_run, topSongTitle?.let { trp(R.plurals.alone_got_n_plays, topSongPlays, it, topSongPlays) } ?: "").trim()))
            add(Triple(habits.nightShare / 0.35, tr(R.string.the_night_owl), tr(R.string.your_music_comes_alive_after_dark, (habits.nightShare * 100).toInt())))
            add(Triple(habits.morningShare / 0.30, tr(R.string.the_early_riser), tr(R.string.you_start_the_day_with_a, (habits.morningShare * 100).toInt())))
            add(Triple(minutesPerDay / 150.0, tr(R.string.the_marathoner), trp(R.plurals.marathon_n_minutes, minutesPerDay.toInt())))
            if (topGenreShare != null) add(Triple((1 - topGenreShare) / 0.65, tr(R.string.the_shapeshifter), tr(R.string.no_single_sound_could_hold_you)))
        }
        val best = candidates.maxByOrNull { it.first } ?: return Personality(tr(R.string.the_listener), tr(R.string.every_play_counted))
        return Personality(best.second, best.third)
    }
}

// ============================================================================ RestoredInstall.kt

/**
 * Android's own backup (to Google, or copied phone to phone) brings Prism's files to a new install. The sign-ins kept
 * in files of their own stay out of it (res/xml/data_extraction_rules.xml, backup_rules.xml), but the YouTube Music
 * sign-in lives with the settings, which should come along. So a restored copy signs out of it once, at start.
 *
 * A restore is told from an update by the time Android installed the app: the one saved in [PREFS] (which is backed up
 * with the rest) belongs to another install. Prism's own backups leave [PREFS] out, so restoring one of those, with
 * its accounts, signs nothing out.
 */
object RestoredInstall {
    const val PREFS = "install"
    private const val INSTALLED_AT = "installed_at"

    /** True when this is another install's restored data: [signOut] has then been called. */
    fun check(context: Context, signOut: () -> Unit): Boolean {
        val now = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime }.getOrNull() ?: return false
        return check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), now, signOut)
    }

    internal fun check(prefs: android.content.SharedPreferences, installedAt: Long, signOut: () -> Unit): Boolean {
        val saved = prefs.getLong(INSTALLED_AT, 0L)
        if (saved == installedAt) return false
        prefs.edit().putLong(INSTALLED_AT, installedAt).commit()
        // Never seen (a new install, or the update that brought this in): nothing came from elsewhere.
        if (saved == 0L) return false
        signOut()
        return true
    }
}

// ============================================================================ SavedWhilePlaying.kt

/**
 * Library's "Saved while playing" (#159): the songs that came to the phone in full as they played, so they play with no
 * connection, without having been downloaded. They live in the song cache, which Prism clears as it needs the room.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object SavedWhilePlaying {
    /**
     * Whether all of [key] is in [cache]: the cache knows the song's full length, and its saved spans cover every byte
     * from the start to there. A length is only known once a request has run to the end (or Load ahead recorded it,
     * [AppContainer.markWhole]), so a song part saved never counts, and neither does one with no known length.
     */
    fun isWhole(cache: Cache, key: String): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length > 0 && cache.isCached(key, 0, length)
    }

    /** Every key saved whole. One short look per key, so playback's reads and writes get their turn in between. */
    fun wholeKeys(cache: Cache): Set<String> = cache.keys.filterTo(HashSet()) { isWhole(cache, it) }

    /**
     * The songs that would play from [whole], given the picked versions ([picks]: song to the recording that plays in its
     * place, kept under that recording's own key). So a song with a version picked counts by that version's bytes, not by
     * what's left of its own, and neither do keys for what isn't kept here: files on the phone and podcast feeds.
     */
    fun songIds(whole: Set<String>, picks: Map<String, String>): Set<String> =
        (whole + picks.filterValues { it in whole }.keys)
            .filterTo(LinkedHashSet()) { (picks[it] ?: it) in whole && !it.startsWith(Song.LOCAL_PREFIX) && !it.startsWith(Song.RSS_PREFIX) }

    /** What [scan] finds; nothing when it fails. Leaving the page isn't failing: that says nothing yet. */
    suspend fun orNone(scan: suspend () -> List<Song>): List<Song> = try {
        scan()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        emptyList()
    }

    /** Most recently played first, without what Downloads lists already or what Prism has no name for. Off the main thread. */
    suspend fun list(c: AppContainer): List<Song> = withContext(Dispatchers.IO) {
        val whole = wholeKeys(c.playerCache)
        val ids = songIds(whole, c.versions.picks.value.mapValues { it.value.id }).filterNot { c.downloads.isDownloaded(it) }
        ids.chunked(500).flatMap { c.db.songs().getAll(it) }
            .sortedWith(compareByDescending<com.prism.music.data.db.SongEntity> { it.lastPlayed }.thenBy { it.title.lowercase() })
            .map { it.toSong() }
    }
}
