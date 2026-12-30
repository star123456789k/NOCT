package com.prism.music.data

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.data.db.HeatmapEntity
import com.prism.music.data.db.SongEntity
import com.prism.music.data.db.SongPlays
import com.prism.music.data.db.mergeUploads
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.SearchRank
import com.prism.music.data.innertube.arr
import com.prism.music.data.innertube.findAll
import com.prism.music.data.innertube.str
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes
import com.prism.music.playback.Tempo
import com.prism.music.tr
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * When Prism first saw each of the account's library albums (1.8.4, D56), for Library → Albums' "Recently added".
 * YouTube's library list comes without dates and in its own order (Prism asks for it without a sort), so the phone
 * keeps its own: every album that's new in a fetched list gets the time of that fetch. The albums of one fetch share
 * one time, so they keep YouTube's order among themselves, as do all the albums that were already there the first
 * time this ran ("seen at upgrade").
 *
 * Times are only dropped when an album is taken out from Prism ([forget]), never because a fetched list lacks it: a
 * list cut short by a failed page would otherwise make old albums new again.
 */
class AlbumFirstSeen(private val prefs: SharedPreferences, private val clock: () -> Long = System::currentTimeMillis) {
    /** Album id → when it was first seen in the library (ms). */
    val times = MutableStateFlow(decode(prefs.getString(KEY, null)))

    /** The library's albums as just loaded: the ones not seen before are first seen now. */
    @Synchronized
    fun note(ids: List<String>) {
        val next = noted(times.value, ids, clock())
        if (next != times.value) save(next)
    }

    /** An album taken out of the library here: saved again later, it's new again. */
    @Synchronized
    fun forget(id: String) {
        if (id in times.value) save(times.value - id)
    }

    private fun save(next: Map<String, Long>) {
        times.value = next
        prefs.edit().putString(KEY, encode(next)).apply()
    }

    companion object {
        /** In "library_order" (which backups carry), beside the sorts. */
        const val KEY = "albums:first_seen"

        /** [known] with [now] for each of [ids] it doesn't have yet. */
        fun noted(known: Map<String, Long>, ids: List<String>, now: Long): Map<String, Long> {
            val fresh = ids.filter { it.isNotEmpty() && it !in known }
            return if (fresh.isEmpty()) known else known + fresh.associateWith { now }
        }

        /**
         * [albums] with the most recently added first. Ones added at the same time, and ones with no time (they go
         * last), stay in the order they came in.
         */
        fun <T> newestFirst(albums: List<T>, addedAt: (T) -> Long?): List<T> = albums.sortedByDescending { addedAt(it) ?: 0L }

        fun encode(times: Map<String, Long>): String = times.entries.joinToString("\n") { "${it.key}\t${it.value}" }

        fun decode(text: String?): Map<String, Long> = text.orEmpty().lineSequence().mapNotNull { line ->
            val at = line.substringAfterLast('\t', "").toLongOrNull() ?: return@mapNotNull null
            line.substringBeforeLast('\t').takeIf { it.isNotEmpty() }?.let { it to at }
        }.toMap()
    }
}

// ============================================================================ AppCaches.kt

/**
 * #535: the caches Prism keeps, and emptying them all at once (TV Settings → Storage → Clear cache). Only what Prism
 * fetches again by itself: songs kept from streaming, pictures, recently played animated covers and their loops, and
 * pictures made for sharing. Never downloads (Smart Downloads' picks included), saved animated covers, likes,
 * history, settings or the sign-in: those live elsewhere ([com.prism.music.AppContainer.downloadCache], `filesDir`,
 * the database, DataStore) and no part here reaches them.
 */
class AppCaches(private val parts: List<Part>) {
    /** One cache: what it holds now, and how to empty it (through its own owner, never by deleting its folder under it). */
    class Part(val name: String, val bytes: () -> Long, val clear: () -> Unit)

    /** What the caches hold now, in bytes. */
    fun bytes(): Long = parts.sumOf { runCatching { it.bytes() }.getOrDefault(0L).coerceAtLeast(0L) }

    /** Empties every cache (one that fails doesn't stop the rest); the bytes freed. */
    fun clear(): Long {
        val before = bytes()
        parts.forEach { runCatching { it.clear() } }
        return (before - bytes()).coerceAtLeast(0L)
    }

    companion object {
        fun dirBytes(dir: File): Long = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        fun emptyDir(dir: File) { dir.listFiles()?.forEach { it.deleteRecursively() } }

        /** "812 MB", "1.4 GB". */
        fun size(bytes: Long): String =
            if (bytes < 1_073_741_824L) tr(R.string.t_0f_mb).format(bytes / 1_048_576.0) else tr(R.string.t_1f_gb).format(bytes / 1_073_741_824.0)
    }
}

/**
 * #535: the caches' room on a TV box. Boxes like the Onn 4K and Chromecast with Google TV have 8 GB in all, and the
 * phone's 5 GB song cache filled them (the only way out was wiping Prism's data). On a TV the song cache takes half of
 * what is free above [KEEP_FREE], at most [SONG_MAX] and at least [SONG_MIN] where that much is spare; the other caches have smaller fixed
 * rooms. A phone keeps its own rooms.
 */
object TvCacheRoom {
    private const val MB = 1_048_576L
    const val SONG_MAX = 1024 * MB
    const val SONG_MIN = 128 * MB
    /** What the song cache always leaves free on the box, for the system and other apps. */
    const val KEEP_FREE = 1024 * MB
    /** Recently played animated covers and loops together (a phone: 400 MB); TV's player doesn't show them. */
    const val CANVAS = 128 * MB
    /** Pictures (Coil's disk cache; a phone: 2% of the storage, up to 250 MB). */
    const val IMAGES = 96 * MB

    /**
     * The song cache's room, from what the box has [freeBytes] and what the cache already holds [usedBytes] (the two
     * together don't change as the cache trims, so neither does the room). Never more than what is free above
     * [KEEP_FREE] (#535: a box with under 1 GB free gets no room, the songs still stream); [SONG_MIN] only when there is
     * that much to spare. [freeBytes] below 0 is unknown (no good read yet): the smallest room.
     */
    fun songCache(freeBytes: Long, usedBytes: Long): Long {
        if (freeBytes < 0) return SONG_MIN
        val spare = (freeBytes + usedBytes - KEEP_FREE).coerceAtLeast(0L)
        return maxOf(spare / 2, minOf(SONG_MIN, spare)).coerceAtMost(SONG_MAX)
    }

    /**
     * The free space, read at most every [everyMs] (the evictor asks at every piece of a song it saves). A read of 0 or
     * one that fails is unknown (`File.usableSpace` answers 0 when it can't tell): the last good read stands, or -1
     * before there is one.
     */
    class FreeSpace(private val everyMs: Long = 10_000, private val now: () -> Long = System::currentTimeMillis, private val read: () -> Long) {
        @Volatile private var at = Long.MIN_VALUE
        @Volatile private var last = -1L
        operator fun invoke(): Long {
            val t = now()
            if (at == Long.MIN_VALUE || t - at >= everyMs) {
                runCatching(read).getOrNull()?.takeIf { it > 0 }?.let { last = it }
                at = t
            }
            return last
        }
    }
}

// ============================================================================ ArtistListening.kt

/** "You and this artist" on their page: from the plays on this phone, and shown nowhere else. */
data class ArtistYou(
    val firstPlayedAt: Long,
    val plays: Int,
    val ms: Long,
    val topSongId: String,
    val topSongTitle: String,
    val topSongPlays: Int,
) {
    companion object {
        /** From [songs] (each song's plays, as Replay counts them) and the first play; null with no plays. Uploads of one song count as one. */
        fun from(songs: List<SongPlays>, firstPlayedAt: Long?): ArtistYou? {
            if (firstPlayedAt == null) return null
            val top = songs.mergeUploads().firstOrNull() ?: return null
            return ArtistYou(firstPlayedAt, songs.sumOf { it.plays }, songs.sumOf { it.ms }, top.songId, top.title, top.plays)
        }
    }
}

/**
 * An artist's essentials for this listener: YouTube's top songs in their order, moved by how much the listener plays each,
 * with the songs they play most that aren't among those. No plays, or an order no different from YouTube's: none.
 */
object ArtistEssentials {
    /** How much a listener's plays count against YouTube's order: 10 plays outweigh being the artist's top song. */
    private const val PLAYS_WEIGHT = 0.6
    private const val MIN_PLAYS = 3
    const val SHOWN = 8

    private val BRACKETS = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    private fun key(title: String) = com.prism.music.data.innertube.SearchRank.norm(title.replace(BRACKETS, ""))

    /** [played]: the songs the listener played and how often. A video they played counts for its song, not as a song of its own. */
    fun pick(top: List<Song>, played: List<Pair<Song, Int>>, limit: Int = SHOWN): List<Song> {
        if (played.sumOf { it.second } < MIN_PLAYS) return emptyList()
        val plays = HashMap<String, Int>()
        played.forEach { (s, n) -> plays[key(s.title)] = (plays[key(s.title)] ?: 0) + n }
        val tops = top.filter { !it.isVideo }.distinctBy { key(it.title) }
        val known = tops.mapTo(HashSet()) { key(it.title) }
        val own = played.filter { (s, _) -> !s.isVideo && key(s.title) !in known }.sortedByDescending { it.second }.map { it.first }.distinctBy { key(it.title) }
        val all = tops + own
        fun score(s: Song): Double {
            val rank = tops.indexOf(s)
            val popular = if (rank < 0) 0.0 else 1.0 - rank.toDouble() / tops.size
            return popular + PLAYS_WEIGHT * ln(1.0 + (plays[key(s.title)] ?: 0))
        }
        val picked = all.sortedByDescending(::score).take(limit)
        return picked.takeUnless { it == tops.take(picked.size) }.orEmpty()
    }
}

/**
 * I23 (1.8.8.5, u/dreddykrueger): the listener's liked songs by an artist, for their page, in Liked songs' order (newest
 * like first). By the artist's page id, or by their name where a song names them without one (YouTube has several ids
 * for many). Whole names only: "Taylor Swift Covers" isn't Taylor Swift.
 */
object ArtistLiked {
    fun of(liked: List<Song>, id: String, name: String): List<Song> {
        val want = com.prism.music.data.innertube.SearchRank.norm(name)
        return liked.filter { s ->
            s.artists.any { a -> (a.id != null && a.id == id) || (want.isNotEmpty() && com.prism.music.data.innertube.SearchRank.norm(a.name) == want) }
        }
    }
}

/** The plays [ArtistYou] and [ArtistEssentials] read, by the artist's id or their name (YouTube has several ids for many). */
suspend fun AppContainer.artistYou(id: String, name: String): ArtistYou? = withContext(Dispatchers.IO) {
    val o = imports.countedOrigins()
    ArtistYou.from(db.counted().artistSongs(o, id, name), db.counted().artistFirstPlay(o, id, name))
}

suspend fun AppContainer.artistEssentials(id: String, name: String, top: List<Song>): List<Song> = withContext(Dispatchers.IO) {
    val plays = db.counted().artistTasteSongs(imports.countedOrigins(), id, name)
    if (plays.isEmpty()) return@withContext emptyList()
    val rows: Map<String, SongEntity> = plays.map { it.songId }.chunked(500).flatMap { db.songs().getAll(it) }.associateBy { it.id }
    ArtistEssentials.pick(top, plays.mapNotNull { p -> rows[p.songId]?.let { it.toSong() to p.plays } })
}

// ============================================================================ ArtistPhotos.kt

/**
 * Whose photo an artist from play history gets (Replay, Rewind, the Replay card). Photos are kept by the artist's id
 * (and by name for songs saved without one), beside the name of the page each id opened ([pageKey]). YouTube sometimes
 * links a credit to someone else's page (Reddit, 2026-11: "Mehrama" credits "Pritam" with Darshan Raval's), so an id
 * whose page is plainly another artist's isn't used for that name: the name's own photo is, or none (the placeholder),
 * never the other artist's face.
 */
object ArtistPhotos {
    /** Where the name of [id]'s page is kept, among the photos. */
    fun pageKey(id: String) = "page:$id"

    /** Where the photo found by searching for [name] is kept. */
    fun nameKey(name: String) = "name:" + name.lowercase().trim()

    /**
     * Whether a page called [page] can be the artist credited as [credit]: the same name, or one inside the other word
     * for word ("Pritam Chakraborty" is Pritam's page). Names not written in plain Latin letters aren't judged (a page
     * can be named in another script than the credit): they count as the same, as before.
     */
    fun sameArtist(page: String, credit: String): Boolean {
        val a = SearchRank.norm(page)
        val b = SearchRank.norm(credit)
        if (a.isEmpty() || b.isEmpty() || a == b) return true
        if (!plain(a) || !plain(b)) return true
        return " $a ".contains(" $b ") || " $b ".contains(" $a ")
    }

    private fun plain(s: String) = s.all { it == ' ' || it in 'a'..'z' || it in '0'..'9' }

    /** What a page whose title didn't read is called ([com.prism.music.data.innertube.YouTubeMusic.artist]). */
    const val UNNAMED = "Artist"

    /** A page's name as kept: "" for one without a title of its own ([UNNAMED]), which judges no credit. */
    fun pageName(name: String): String = if (name.isBlank() || name == UNNAMED) "" else name

    /**
     * What to keep of [id]'s page called [name]: its name, or "" when it has none, so the page counts as known
     * ([pageKnown]) and isn't asked again at every Replay, Rewind or widget refresh.
     */
    fun pageEntry(id: String, name: String): Pair<String, String> = pageKey(id) to pageName(name)

    /** Whether a page called [page] can give [credit] its photo: an unnamed page isn't judged, as in [photo]. */
    fun couldBe(page: String, credit: String): Boolean = sameArtist(pageName(page), credit)

    /** Whether [id]'s page name is kept (an id from before 1.8.8 isn't checked until its page is asked again). */
    fun pageKnown(thumbs: Map<String, String>, id: String) = pageKey(id) in thumbs

    /** Whether [name]'s page (by [id]) or photo (by name) is still to be asked for: no photo, or an id whose page isn't known. */
    fun wanted(thumbs: Map<String, String>, id: String?, name: String): Boolean =
        photo(thumbs, id, name) == null || (id != null && !pageKnown(thumbs, id))

    /** The photo for [name]: by [id] unless that id's page is someone else's, then the one found by the name. */
    fun photo(thumbs: Map<String, String>, id: String?, name: String): String? {
        val own = id?.takeIf { i -> thumbs[pageKey(i)]?.let { sameArtist(it, name) } != false }
        return own?.let { thumbs[it] } ?: thumbs[nameKey(name)]
    }
}

// ============================================================================ ArtistPrefs.kt

/** An artist the listener starred. */
@Serializable
data class FavoriteArtist(val id: String, val name: String, val thumbnail: String? = null, val at: Long = 0)

/**
 * What the listener chose about artists, kept on this phone: the ones they starred, and the
 * signature style picked for an artist's name (instead of the one Prism would choose).
 */
class ArtistPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("artist_prefs", Context.MODE_PRIVATE)
    private val listSerializer = ListSerializer(FavoriteArtist.serializer())

    val favorites = MutableStateFlow(
        prefs.getString("favorites", null)?.let { runCatching { InnerTube.json.decodeFromString(listSerializer, it) }.getOrNull() } ?: emptyList()
    )

    /** Artist id -> signature style key. */
    val signatures = MutableStateFlow(
        prefs.all.filterKeys { it.startsWith(SIG) }.mapNotNull { (k, v) -> (v as? String)?.let { k.removePrefix(SIG) to it } }.toMap()
    )

    /** Reads the saved choices again (after "Bring your Prism" merged a phone's into them, 1.8.0). */
    fun reload() {
        favorites.value = prefs.getString("favorites", null)?.let { runCatching { InnerTube.json.decodeFromString(listSerializer, it) }.getOrNull() } ?: emptyList()
        signatures.value = prefs.all.filterKeys { it.startsWith(SIG) }.mapNotNull { (k, v) -> (v as? String)?.let { k.removePrefix(SIG) to it } }.toMap()
        colors.value = prefs.all.filterKeys { it.startsWith(COL) }.mapNotNull { (k, v) -> (v as? Int)?.let { k.removePrefix(COL) to it } }.toMap()
    }

    fun isFavorite(id: String) = favorites.value.any { it.id == id }

    fun setFavorite(artist: FavoriteArtist, on: Boolean) {
        val rest = favorites.value.filterNot { it.id == artist.id }
        val next = if (on) listOf(artist.copy(at = System.currentTimeMillis())) + rest else rest
        favorites.value = next
        prefs.edit().putString("favorites", InnerTube.json.encodeToString(listSerializer, next)).apply()
    }

    /** Takes [ids] off the starred list in one go. */
    fun unstar(ids: Set<String>) {
        if (ids.isEmpty()) return
        val next = favorites.value.filterNot { it.id in ids }
        favorites.value = next
        prefs.edit().putString("favorites", InnerTube.json.encodeToString(listSerializer, next)).apply()
    }

    /**
     * GitHub #182 (1.7.7.1): bringing the YouTube Music library over starred every artist of every library song (~1,000
     * for one listener), not only the ones the account follows. Once, the stars that came in such a batch are taken off
     * unless [followed] (the account's subscriptions; null when they can't be had, e.g. signed out) has them; stars
     * given by hand stay. False when it has to wait (the subscriptions couldn't be asked); true once done.
     */
    val starsRepaired: Boolean get() = prefs.getBoolean(REPAIRED, false)

    fun repairBroughtStars(followed: Set<String>?, signedIn: Boolean): Boolean {
        if (prefs.getBoolean(REPAIRED, false)) return true
        if (signedIn && followed == null) return false
        val batch = broughtInBatch(favorites.value)
        unstar(batch.map { it.id }.filterTo(HashSet()) { followed == null || it !in followed })
        prefs.edit().putBoolean(REPAIRED, true).apply()
        return true
    }

    /** Null means Prism picks (by genre and audience). */
    fun signature(id: String): String? = signatures.value[id]

    fun setSignature(id: String, key: String?) {
        signatures.value = if (key == null) signatures.value - id else signatures.value + (id to key)
        prefs.edit().apply { if (key == null) remove(SIG + id) else putString(SIG + id, key) }.apply()
    }

    /** Artist id -> their page's color (1.7.2), picked from the page's ⋯ menu; unset = the photo's. */
    val colors = MutableStateFlow(
        prefs.all.filterKeys { it.startsWith(COL) }.mapNotNull { (k, v) -> (v as? Int)?.let { k.removePrefix(COL) to it } }.toMap()
    )

    fun setColor(id: String, color: Int?) {
        colors.value = if (color == null) colors.value - id else colors.value + (id to color)
        prefs.edit().apply { if (color == null) remove(COL + id) else putInt(COL + id, color) }.apply()
    }

    companion object {
        private const val SIG = "sig:"
        private const val COL = "col:"
        private const val REPAIRED = "stars_repaired_182"

        /**
         * Stars that arrived as a batch: [MIN_BATCH] or more, each within [BATCH_GAP_MS] of the one before (bringing the
         * library over stars them milliseconds apart; a listener starring by hand never does ten in a row that fast).
         */
        internal fun broughtInBatch(list: List<FavoriteArtist>): List<FavoriteArtist> {
            val sorted = list.filter { it.at > 0 }.sortedBy { it.at }
            val out = ArrayList<FavoriteArtist>()
            var run = ArrayList<FavoriteArtist>()
            for (a in sorted) {
                if (run.isNotEmpty() && a.at - run.last().at > BATCH_GAP_MS) {
                    if (run.size >= MIN_BATCH) out += run
                    run = ArrayList()
                }
                run += a
            }
            if (run.size >= MIN_BATCH) out += run
            return out
        }

        private const val MIN_BATCH = 10
        private const val BATCH_GAP_MS = 5_000L
    }
}

// ============================================================================ ArtworkStore.kt

/**
 * Covers kept on the phone (#54, #55): downloaded songs' artwork (a lossless file's own embedded cover when it has
 * one), and the library's playlists' and albums', saved as files so they show offline: on the player and its blurred
 * backdrop, in lists, on the notification and on widgets. Any image request for a saved cover is answered from its
 * file, whatever size it asks for ([OfflineArtInterceptor]), so they also cost no data once saved.
 */
class ArtworkStore(
    context: Context,
    private val http: OkHttpClient,
    /** Waits until saving won't compete with the music for the network. */
    private val quiet: suspend () -> Unit = {},
) {
    private val dir = File(context.filesDir, "artwork").apply { mkdirs() }
    private val saved: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply {
        // A cover saved under a key many covers used to share (every YouTube Music mix's) is dropped; they're saved again.
        SHARED_OLD_KEYS.forEach { File(dir, "$it.jpg").delete() }
        dir.list()?.filter { it.endsWith(".jpg") }?.forEach { add(it.removeSuffix(".jpg")) }
    }
    private val gate = Semaphore(3)

    /** The saved file for this cover, if there is one. Cheap: it's a lookup in memory. */
    fun fileFor(url: String?): File? = keyOf(url)?.takeIf { it in saved }?.let { File(dir, "$it.jpg") }

    fun has(url: String?): Boolean = keyOf(url)?.let { it in saved } == true

    /** Saved at about [size] px or more (a video's thumbnail, at most 480 px wide, counts as soon as it's saved). */
    fun hasFull(url: String?, size: Int = 1080): Boolean {
        val key = keyOf(url)?.takeIf { it in saved } ?: return false
        return url!!.contains("ytimg.com/vi") || widthOf(key) >= size * 3 / 4
    }

    /** Saves the cover at [url] (asked for at [size] px), unless it's already here. True once it's on the phone. */
    suspend fun save(url: String?, size: Int = 1080): Boolean {
        val key = keyOf(url) ?: return false
        // A downloaded song from a library album shares its cover, which was kept at the library's 544 px: the player
        // showed that one stretched (#86). A bigger ask fetches it again at the bigger size.
        fun enough() = hasFull(url, size)
        if (enough()) return true
        return gate.withPermit {
            quiet()
            if (enough()) return@withPermit true
            withContext(Dispatchers.IO) {
                runCatching {
                    http.newCall(Request.Builder().url(hiRes(url, size) ?: url!!).build()).execute().use { res ->
                        if (!res.isSuccessful) return@use false
                        val bytes = res.body.bytes()
                        bytes.isNotEmpty() && write(key, bytes)
                    }
                }.getOrDefault(false)
            }
        }
    }

    /** Keeps [bytes] (a cover embedded in a music file) as the cover for [url]. */
    fun saveBytes(url: String?, bytes: ByteArray): Boolean {
        val key = keyOf(url) ?: return false
        return write(key, bytes)
    }

    private val widths = ConcurrentHashMap<String, Int>()

    /** A saved cover's width in pixels (read from its header once). */
    private fun widthOf(key: String): Int = widths.getOrPut(key) {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(File(dir, "$key.jpg").path, o)
        o.outWidth.coerceAtLeast(0)
    }

    private fun write(key: String, bytes: ByteArray): Boolean {
        widths.remove(key)
        // Its own temporary name: two saves of the same cover (an album's songs finishing together) can overlap.
        val tmp = File(dir, "$key.${System.nanoTime()}.${Thread.currentThread().id}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(File(dir, "$key.jpg"))) { tmp.delete(); return false }
        saved += key
        return true
    }

    /** Deletes covers nothing on the phone uses any more ([keep]: every cover that should stay). */
    fun prune(keep: Collection<String?>) {
        val wanted = keep.mapNotNull(::keyOf).toSet()
        for (key in saved.toList()) if (key !in wanted) {
            File(dir, "$key.jpg").delete()
            saved -= key
        }
    }

    val bytesUsed: Long get() = dir.listFiles()?.sumOf { it.length() } ?: 0L

    companion object {
        /**
         * A cover's identity, whatever size it's asked for: Google's image addresses carry the size after "=", and
         * YouTube's thumbnails come in several names per video. Anything else is the whole address, query included:
         * YouTube Music's own mixes all have the same path (`music.youtube.com/image/mixart`) and differ only in
         * their `?r=…`, so leaving that out gave every mix one cover (My Supermix's). Null for what's on the phone.
         */
        fun keyOf(url: String?): String? {
            if (url.isNullOrBlank() || !url.startsWith("http")) return null
            // Every picture on screen asks (Coil runs its interceptors on the main thread), so the answer is kept: a
            // fresh SHA-1 and its hex for each cover of a long list showed up in a slow phone's stalls (#103).
            keys[url]?.let { return it }
            val bare = url.removePrefix("https://").removePrefix("http://")
            val base = when {
                bare.contains("googleusercontent.com") || bare.contains("ggpht.com") -> bare.substringBefore('=')
                bare.contains("ytimg.com/vi") -> "ytimg:" + bare.substringAfter("/vi").substringAfter('/').substringBefore('/')
                else -> bare
            }
            if (keys.size > MAX_KEYS) keys.clear()
            return sha1(base).also { keys[url] = it }
        }

        private const val MAX_KEYS = 4_000
        private val keys = ConcurrentHashMap<String, String>()
        private val HEX = "0123456789abcdef".toCharArray()

        private fun sha1(s: String): String {
            val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
            val out = CharArray(d.size * 2)
            for (i in d.indices) {
                val b = d[i].toInt() and 0xFF
                out[i * 2] = HEX[b ushr 4]
                out[i * 2 + 1] = HEX[b and 0x0F]
            }
            return String(out)
        }

        /**
         * Keys the old [keyOf] gave many different covers at once (every mix's): their files are one of those covers
         * shown for all of them, so they go. No cover gets one of these keys any more.
         */
        internal val SHARED_OLD_KEYS = listOf("music.youtube.com/image/mixart", "www.youtube.com/image/mixart").map(::sha1)
    }
}

/**
 * Data saver on mobile data (#40): pictures are asked of YouTube at the size they're shown at (at most [MAX_PX]), not
 * at the full size the app otherwise asks for, so a cover costs a few KB rather than a few hundred.
 */
class DataSaverInterceptor(private val active: () -> Boolean) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        if (!url.startsWith("http") || !active()) return chain.proceed()
        val want = (chain.size.width as? coil3.size.Dimension.Pixels)?.px ?: MAX_PX
        val px = want.coerceIn(96, MAX_PX)
        val small = when {
            url.contains("googleusercontent.com") || url.contains("ggpht.com") -> url.substringBefore('=') + "=w$px-h$px-l70-rj"
            url.contains("ytimg.com/vi") -> url.replace(Regex("/(maxresdefault|sddefault|hqdefault|hq720)\\.jpg"), "/mqdefault.jpg")
            else -> return chain.proceed()
        }
        return chain.withRequest(chain.request.newBuilder().data(small).build()).proceed()
    }

    private companion object {
        const val MAX_PX = 400
    }
}

/** Answers image requests for saved covers from their files ([ArtworkStore]); the network is only asked if that fails. */
class OfflineArtInterceptor(private val store: () -> ArtworkStore?) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val data = chain.request.data
        val url = when (data) {
            is String -> data
            is Uri -> data.toString()
            is coil3.Uri -> data.toString()
            else -> null
        } ?: return chain.proceed()
        val file = store()?.fileFor(url) ?: return chain.proceed()
        val local = chain.withRequest(chain.request.newBuilder().data(file).build()).proceed()
        return if (local is ErrorResult) chain.proceed() else local
    }
}

// ============================================================================ AudioOutputMonitor.kt

/** A Bluetooth device's address, or "" before Android 9 (where it doesn't exist and calling it crashes). */
fun AudioDeviceInfo.addressOrBlank(): String = if (android.os.Build.VERSION.SDK_INT >= 28) address else ""

/**
 * Tracks the currently active audio output device (Bluetooth, USB, wired, or speaker)
 * so features like "Keep screen on in the car" can react to audio route changes.
 */
class AudioOutputMonitor(
    private val context: Context,
    scope: CoroutineScope,
    /** The output picked in the player, if any (else the system's media route counts). */
    private val preferred: StateFlow<AudioDeviceInfo?>,
) {
    /** Where the music is currently routed. */
    data class Output(val key: String, val name: String, val headphones: Boolean)

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val redetect = Runnable { _output.value = detect() }

    @Volatile private var lastDetected: Output? = null
    private val _output = MutableStateFlow(detect())
    val output: StateFlow<Output?> = _output

    init {
        context.getSystemService(AudioManager::class.java)?.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = detectSoon()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = detectSoon()
        }, null)
        scope.launch(Dispatchers.Main) {
            preferred.collect { _output.value = detect() }
        }
    }

    private fun detect(): Output? {
        val d = runCatching { com.prism.music.ui.player.currentOutput(context, preferred.value) }.getOrNull() ?: return null
        return Output(keyOf(d), nameOf(d), isHeadphones(d)).also { o ->
            if (o != lastDetected) {
                com.prism.music.playback.AudioDiagnostics.log(
                    "output",
                    "output is now ${com.prism.music.playback.AudioDiagnostics.describe(d)}",
                )
            }
            lastDetected = o
        }
    }

    fun refreshOutput() { _output.value = detect() }

    private fun detectSoon() {
        main.removeCallbacks(redetect)
        main.postDelayed(redetect, SETTLE_MS)
    }

    companion object {
        private const val SETTLE_MS = 1_000L

        fun isHeadphones(d: AudioDeviceInfo): Boolean = d.type in setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )

        /** Stable device key across reconnects: Bluetooth by address, others by kind and name. */
        fun keyOf(d: AudioDeviceInfo): String = when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                "bt:" + d.addressOrBlank().ifBlank { d.productName.toString() }
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "usb:" + d.productName
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"
            else -> "other:${d.type}"
        }

        fun nameOf(d: AudioDeviceInfo): String = when (d.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> tr(R.string.wired_headphones)
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> tr(R.string.phone_speaker)
            else -> d.productName?.toString()?.takeIf { it.isNotBlank() && it != android.os.Build.MODEL } ?: tr(R.string.headphones)
        }
    }
}

// ============================================================================ AutoplayLength.kt

/**
 * #299 (1.8.2): keeps long songs out of Autoplay ("Longest song", Playback & sound). Mixes and compilations that run for an
 * hour are what it's for. A song's length not being known lets it through, so nothing is lost to a missing figure.
 */
object AutoplayLength {
    /** The slider's far end, and its steps. */
    const val MAX_MINUTES = 60
    const val STEP_MINUTES = 5

    /** Whether [song] may be added with a limit of [maxMinutes] (0: no limit). */
    fun fits(song: Song, maxMinutes: Int): Boolean =
        maxMinutes <= 0 || song.durationSec <= 0 || song.durationSec <= maxMinutes * 60

    /** [songs] as Autoplay may add them. */
    fun keep(songs: List<Song>, maxMinutes: Int): List<Song> =
        if (maxMinutes <= 0) songs else songs.filter { fits(it, maxMinutes) }
}

// ============================================================================ BestPart.kt

/** YouTube's "Most replayed" curve for a video: how much each stretch of [segmentMs] is replayed, 0..1. */
data class Heatmap(val segmentMs: Long, val intensity: List<Float>) {
    val durationMs: Long get() = segmentMs * intensity.size

    fun encode(): String = intensity.joinToString(",") { "%.3f".format(java.util.Locale.ROOT, it) }

    companion object {
        fun decode(segmentMs: Long, s: String): Heatmap? =
            s.split(',').mapNotNull { it.toFloatOrNull() }.takeIf { it.size >= 10 }?.let { Heatmap(segmentMs, it) }
    }
}

/**
 * Where a song's best part starts: the stretch YouTube's listeners replay most (the "Most replayed" heat markers on
 * youtube.com), or, without them, the first time the chorus comes round in the lyrics. The start is then pulled back
 * to where a lyric line or a bar begins, so it doesn't land mid-word.
 */
object BestPart {
    /** Nothing in a song's opening seconds counts: everyone "replays" the start, so it's always hot. */
    const val SKIP_HEAD_MS = 5_000L
    /** A best part needs some song left after it. */
    const val SKIP_TAIL_MS = 30_000L
    /** Shorter songs (interludes, skits) have no best part to skip to. */
    const val MIN_SONG_MS = 60_000L
    /** How far (as a share) the peak must stand above the song's trend around it to count as one. */
    private const val MIN_RISE = 0.08f
    /** …and at least this much in absolute terms (curves are 0..1). */
    private const val MIN_LIFT = 0.03f
    /** The trend around a moment: the median of the curve this far either side. */
    private const val TREND_HALF_MS = 45_000.0

    /** The heat markers in a youtube.com `next` answer, or null when YouTube has none for the video (too few views). */
    fun parse(res: JsonObject): Heatmap? {
        val entity = res.findAll("macroMarkersListEntity").firstOrNull { it.str("markersList", "markerType") == "MARKER_TYPE_HEATMAP" }
            ?: return null
        val markers = entity.arr("markersList", "markers")?.mapNotNull { m ->
            val start = m.str("startMillis")?.toLongOrNull() ?: return@mapNotNull null
            val length = m.str("durationMillis")?.toLongOrNull() ?: return@mapNotNull null
            val heat = m.str("intensityScoreNormalized")?.toFloatOrNull() ?: return@mapNotNull null
            Triple(start, length, heat.coerceIn(0f, 1f))
        }?.sortedBy { it.first } ?: return null
        if (markers.size < 10) return null
        // YouTube's segments are equal (the length / 100); the median is used in case one is cut short at the end.
        val segment = markers.map { it.second }.sorted()[markers.size / 2]
        if (segment <= 0) return null
        return Heatmap(segment, markers.map { it.third })
    }

    /**
     * Where the most replayed stretch begins, in ms, for a song [durationMs] long (the heatmap's own length if 0).
     * Null when nothing stands out (a flat curve) or the song is too short.
     *
     * A curve mostly falls from start to end (listeners drift off as a song goes on), so the hottest moment is nearly
     * always near the start. What marks the best part is a bump above that trend: each moment is measured against
     * the median of the curve around it (about 45 s either side), and the biggest rise wins.
     */
    fun peakMs(h: Heatmap, durationMs: Long = 0): Long? {
        val duration = durationMs.takeIf { it > 0 } ?: h.durationMs
        if (duration < MIN_SONG_MS || h.intensity.size < 10) return null
        val seg = h.segmentMs
        val n = h.intensity.size
        // About 9 s either side together: one hot moment doesn't win over a whole hot chorus.
        val half = ((4_500.0 / seg).roundToInt()).coerceAtLeast(1)
        val smooth = FloatArray(n) { i ->
            var sum = 0f; var count = 0
            for (j in (i - half).coerceAtLeast(0)..(i + half).coerceAtMost(n - 1)) { sum += h.intensity[j]; count++ }
            sum / count
        }
        val wide = ((TREND_HALF_MS / seg).roundToInt()).coerceAtLeast(3)
        val trend = FloatArray(n) { i ->
            // The opening's own heat (everyone starts there) is left out of the trend.
            val from = (i - wide).coerceAtLeast(1)
            val window = (from..(i + wide).coerceAtMost(n - 1)).map { smooth[it] }.sorted()
            window[window.size / 2]
        }
        fun rise(i: Int) = smooth[i] / trend[i].coerceAtLeast(0.05f) - 1f
        val head = maxOf(SKIP_HEAD_MS, 2 * seg)
        val candidates = (0 until n).filter { i -> i * seg >= head && i * seg <= duration - SKIP_TAIL_MS }
        if (candidates.isEmpty()) return null
        val peak = candidates.maxBy { rise(it) }
        if (rise(peak) < MIN_RISE || smooth[peak] - trend[peak] < MIN_LIFT) return null
        // Back to where the heat starts to rise: half the peak's rise above the trend.
        val floor = rise(peak) * 0.5f
        var start = peak
        while (start - 1 in candidates && rise(start - 1) >= floor) start--
        // The rise is gradual in the smoothed curve; the raw segments say where it actually jumps.
        var jump = start
        for (i in start..peak) if (h.intensity[i] / trend[i].coerceAtLeast(0.05f) - 1f >= floor) { jump = i; break }
        return jump * seg
    }

    /**
     * The first time the chorus comes round, from time-synced lyrics: the earliest line of the most repeated lyric
     * (and the lines of that block before it). Null when nothing repeats.
     */
    fun chorusMs(lines: List<LyricLine>, durationMs: Long): Long? {
        if (durationMs in 1 until MIN_SONG_MS) return null
        val timed = lines.filter { it.timeMs >= 0 && !it.isGap && it.text.isNotBlank() }
        if (timed.size < 4) return null
        val keys = timed.map { normalize(it.text) }
        val counts = keys.filter { it.length >= 4 }.groupingBy { it }.eachCount()
        val most = counts.values.maxOrNull() ?: return null
        if (most < 2) return null
        val limit = if (durationMs > 0) durationMs - SKIP_TAIL_MS else Long.MAX_VALUE
        // The first line of the chorus block: walk back over lines that repeat as often (they're the same block).
        val first = keys.indices.firstOrNull { i -> counts[keys[i]] == most && timed[i].timeMs >= SKIP_HEAD_MS && timed[i].timeMs <= limit } ?: return null
        var start = first
        while (start - 1 >= 0 && (counts[keys[start - 1]] ?: 0) >= 2 && (counts[keys[start - 1]] ?: 0) >= most - 1 &&
            timed[start - 1].timeMs >= SKIP_HEAD_MS && first - start < 4
        ) start--
        return timed[start].timeMs
    }

    /**
     * Pulls [targetMs] back to a natural start: a lyric line beginning near it (just before, or a moment after), else
     * the bar line before it on the song's beat grid ([tempo], from the song scan), else a second before.
     */
    fun snap(targetMs: Long, lineStarts: List<Long>, tempo: Tempo?): Long {
        lineStarts.filter { it in (targetMs - 4_000)..(targetMs + 1_500) }.minByOrNull { abs(it - targetMs) + if (it > targetMs) 1_500 else 0 }?.let {
            return (it - 250).coerceAtLeast(0)
        }
        if (tempo != null && tempo.bpm > 0 && tempo.steady && tempo.firstBeatMs >= 0) {
            val bar = 4 * tempo.periodMs
            val bars = ((targetMs - tempo.firstBeatMs) / bar).toLong()
            if (bars >= 0) return (tempo.firstBeatMs + bars * bar).toLong()
        }
        return (targetMs - 1_000).coerceAtLeast(0)
    }

    private fun normalize(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
}

// ============================================================================ BestParts.kt

/**
 * Songs' best parts ([BestPart]): the heat curves, kept in the database (a month; "none" for a week, as songs gain
 * views), and the playing song's, for the player's scrubber and its "Best part" button.
 */
class BestParts(private val c: AppContainer) {
    /**
     * The playing song's: its heat curve (if YouTube has one), where its best part starts (if it has one), and how far
     * into the song that became known ([knownAtMs]: the player's button stays up a while from then).
     */
    data class Current(val songId: String, val heat: Heatmap?, val startMs: Long?, val knownAtMs: Long = 0, val mine: Boolean = false)

    /**
     * Best parts the listener set themselves (hold the player's Best part button, or ⋯ → Your best part): song id → ms
     * in the song's own (lyrics') timeline. They win over the heat curve and the chorus everywhere a best part is used.
     */
    private val minePrefs by lazy { c.app.getSharedPreferences("best_part_mine", android.content.Context.MODE_PRIVATE) }

    /** The listener's own best part for [songId], if they set one. */
    fun mine(songId: String): Long? = minePrefs.getLong(songId, -1L).takeIf { it >= 0 }

    /** Sets (or with null, clears) the listener's own best part for [song]; the player picks it up at once. */
    suspend fun setMine(song: Song, ms: Long?) {
        minePrefs.edit().apply { if (ms == null) remove(song.id) else putLong(song.id, ms.coerceAtLeast(0)) }.apply()
        val now = _current.value?.takeIf { it.songId == song.id } ?: return
        _current.value = now.copy(startMs = ms ?: startFor(song, now.heat, own = false), mine = ms != null)
    }

    /** Where [song]'s best part would be without the listener's own (the most replayed part, or the chorus). */
    suspend fun automaticMs(song: Song): Long? {
        val heat = if (hasHeat(song)) heatmap(song.id, fetch = false) else null
        return startFor(song, heat, own = false)
    }

    private val _current = MutableStateFlow<Current?>(null)
    val current: StateFlow<Current?> = _current

    private val memory = ConcurrentHashMap<String, Heatmap>()
    private val none = ConcurrentHashMap.newKeySet<String>()

    private fun hasHeat(song: Song) = !song.isLocal && !song.isLive && !song.isEpisode

    /** The heat curve for [videoId], from memory, the database, or (with [fetch]) youtube.com. */
    suspend fun heatmap(videoId: String, fetch: Boolean = true): Heatmap? = withContext(Dispatchers.IO) {
        memory[videoId]?.let { return@withContext it }
        if (videoId in none && !fetch) return@withContext null
        val now = System.currentTimeMillis()
        val saved = runCatching { c.db.heatmaps().get(videoId) }.getOrNull()
        if (saved != null) {
            val heat = Heatmap.decode(saved.segmentMs, saved.intensity)
            val fresh = now - saved.fetchedAt < if (heat != null) MONTH_MS else WEEK_MS
            if (fresh || !fetch || !c.network.online.value) {
                if (heat != null) memory[videoId] = heat else none += videoId
                return@withContext heat
            }
        }
        if (!fetch || !c.network.online.value) return@withContext null
        val heat = runCatching { c.ytm.heatmap(videoId) }.getOrElse { return@withContext null }
        runCatching {
            c.db.heatmaps().put(HeatmapEntity(videoId, heat?.segmentMs ?: 0, heat?.encode() ?: "", now))
        }
        if (heat != null) memory[videoId] = heat else none += videoId
        heat
    }

    /**
     * Where [song]'s best part starts, in ms: from its heat curve, else its chorus in saved time-synced lyrics,
     * pulled back to a lyric line or bar. Null when it has none. [fetch] allows asking youtube.com for the curve.
     */
    suspend fun startMs(song: Song, fetch: Boolean = true): Long? {
        val heat = if (hasHeat(song)) heatmap(song.id, fetch) else null
        return startFor(song, heat)
    }

    private suspend fun startFor(song: Song, heat: Heatmap?, own: Boolean = true): Long? {
        if (own) mine(song.id)?.let { return it }
        val duration = song.durationSec * 1000L
        val lines = runCatching { c.lyrics.best(song, fetch = false)?.takeIf { it.synced }?.lines }.getOrNull().orEmpty()
        val raw = heat?.let { BestPart.peakMs(it, duration) } ?: BestPart.chorusMs(lines, duration) ?: return null
        return BestPart.snap(raw, lines.filter { it.timeMs >= 0 && !it.isGap }.map { it.timeMs }, c.mixTempo.cached(song.id))
    }

    /**
     * The player moved to [song]: its curve and best part are looked up. Usually the curve was fetched while the song
     * before it played ([prefetch]). If not (the first song of a queue, a skip, a song tapped in a list), it's asked for
     * as soon as the song is playing: it used to wait for the song's first 20 s, and the button only shows in the
     * first seconds, so for those songs it hardly ever appeared. One request (~0.5 MB), beside a song loading whole.
     */
    suspend fun onSongStarted(song: Song) {
        _current.value = Current(song.id, memory[song.id], mine(song.id), mine = mine(song.id) != null)
        val heat = if (hasHeat(song)) {
            heatmap(song.id, fetch = false) ?: if (c.dataSaving()) null else {
                // Its own start first: the moment sound comes out (or 3 s, whichever's sooner).
                withTimeoutOrNull(3_000) { c.player.isPlaying.first { it } }
                withTimeoutOrNull(10_000) { heatmap(song.id) }
            }
        } else null
        if (_current.value?.songId != song.id) return
        _current.value = Current(song.id, heat, startFor(song, heat), knownAtMs = c.player.position, mine = mine(song.id) != null)
    }

    /** A coming song's curve, fetched while this one plays (not with data saver on mobile data). */
    suspend fun prefetch(song: Song) {
        if (!hasHeat(song) || c.dataSaving() || memory.containsKey(song.id)) return
        c.quietNetwork()
        withTimeoutOrNull(15_000) { heatmap(song.id) }
    }

    /** The playing song's lyrics have loaded: its best part can now start at a lyric line (or come from the chorus). */
    suspend fun refine(song: Song) {
        val now = _current.value?.takeIf { it.songId == song.id } ?: return
        val start = startFor(song, now.heat)
        if (_current.value?.songId == song.id) _current.value = now.copy(startMs = start, mine = mine(song.id) != null)
    }

    private companion object {
        const val MONTH_MS = 30L * 24 * 3600 * 1000
        const val WEEK_MS = 7L * 24 * 3600 * 1000
    }
}
