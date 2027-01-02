package com.prism.music.data

import android.content.SharedPreferences
import android.graphics.Bitmap
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.transformations
import coil3.size.Dimension
import coil3.size.Size
import coil3.transform.Transformation
import com.prism.music.AppContainer
import com.prism.music.data.db.TransitionDao
import com.prism.music.data.db.TransitionEntity
import com.prism.music.data.db.mainArtist
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.SearchRank
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.meta.Genres
import com.prism.music.data.model.CollectionPage
import com.prism.music.data.model.MoodItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.Song
import com.prism.music.playback.Transition
import com.prism.music.playback.TransitionStyle
import java.io.File
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/** #328 (1.8.1.1): the song as Prism shows it: as the version picked to play in its place, if any. */
val Song.shown: Song get() = SongVersions.shownOf(this)

/**
 * The version of a song the listener picked to hear in its place (1.7.9, Reddit: an album's song played as someone's
 * guitar cover, and nothing in Prism could change it). Song id → the picked recording's id, kept on the phone.
 * Everything that fetches the song's sound (playing, caching, downloading, scans) asks for the pick instead
 * ([com.prism.music.data.stream.StreamResolver.versionOf]); the song keeps its own id, lyrics, likes and history.
 * Where it shows (#328, 1.8.1.1: the player, lists, the notification, the car, widgets), it shows as the pick: its
 * cover, title, artists, album and length ([shown], and [com.prism.music.data.PlaylistCovers.art] for the cover).
 */
class SongVersions(private val prefs: SharedPreferences) {
    /**
     * A picked version: its id, what the menu shows for it ("Artist · Album · 3:41") and, picked since 1.8.1.1, the
     * version itself, whose details the song then shows (#328). Picks kept before that have none and show as the song.
     */
    data class Pick(val id: String, val label: String, val song: Song? = null)

    private val _picks = MutableStateFlow(read())
    val picks: StateFlow<Map<String, Pick>> = _picks

    /** The same picks as Compose state, so a song on screen shows a new pick (or the original again) at once. */
    private val shownPicks = androidx.compose.runtime.mutableStateOf(_picks.value)

    init { shared = this }

    /** Reads the picks again (after "Bring your Prism" merged a phone's in, 1.8.0). */
    fun reload() { _picks.value = read(); shownPicks.value = _picks.value }

    /** The recording that plays for [songId], or null for its own. */
    fun of(songId: String): String? = _picks.value[songId]?.id

    /** A file on this phone picked for [songId] (1.8.3, #243): its local id. It plays from the file. */
    fun fileOf(songId: String): String? = of(songId)?.takeIf { it.startsWith(Song.LOCAL_PREFIX) }

    /**
     * The recording to fetch from YouTube for [songId]: its pick, unless that's a file on the phone, which is never
     * streamed (casting, downloads and scans then use the song's own).
     */
    fun streamedOf(songId: String): String? = of(songId)?.takeUnless { it.startsWith(Song.LOCAL_PREFIX) }

    /** Plays [pick] for [songId] from now on; null goes back to the song's own. */
    fun set(songId: String, pick: Pick?) {
        val ed = prefs.edit()
        if (pick == null || pick.id == songId) ed.remove(songId) else ed.putString(songId, encode(pick))
        ed.apply()
        _picks.value = read(if (pick == null || pick.id == songId) _picks.value - songId else _picks.value + (songId to pick))
        shownPicks.value = _picks.value
    }

    /**
     * #328: [song] as it shows, with the picked version's cover, title, artists, album and length (it plays as that
     * recording). Its id and what it is (a song or a video, an upload) stay its own, so likes, playlists and history
     * still name it. With no pick (or one kept before 1.8.1.1), [song] itself. Read in a composable, it follows a pick.
     */
    fun shown(song: Song): Song {
        val picks = shownPicks.value
        if (picks.isEmpty()) return song
        return shownAs(song, picks[song.id]?.song)
    }

    /** The picked version's cover for song [songId], if it has one (#328). */
    fun coverOf(songId: String): String? = shownPicks.value.takeIf { it.isNotEmpty() }?.get(songId)?.song?.thumbnail

    private fun encode(pick: Pick): String = listOfNotNull(
        pick.id, pick.label,
        pick.song?.let { com.prism.music.data.innertube.InnerTube.json.encodeToString(Song.serializer(), it) },
    ).joinToString("\t")

    private fun read(now: Map<String, Pick>? = null): Map<String, Pick> = now ?: prefs.all.mapNotNull { (k, v) ->
        val parts = (v as? String)?.split('\t', limit = 3) ?: return@mapNotNull null
        val version = parts.getOrNull(2)?.let { runCatching { com.prism.music.data.innertube.InnerTube.json.decodeFromString(Song.serializer(), it) }.getOrNull() }
        parts[0].takeIf { it.isNotBlank() }?.let { k to Pick(it, parts.getOrElse(1) { "" }, version?.takeIf { s -> s.id == it }) }
    }.toMap()

    companion object {
        /** The phone's picks, for what draws a song without the app's container at hand (the media session, a row). */
        @Volatile var shared: SongVersions? = null
            internal set

        /** [shown] for [song], or [song] itself before the picks have been read. */
        fun shownOf(song: Song): Song = shared?.shown(song) ?: song

        /** [song] as it shows when [version] plays in its place ([shown]); [song] itself with none. */
        fun shownAs(song: Song, version: Song?): Song {
            val v = version ?: return song
            return song.copy(
                title = v.title.ifBlank { song.title },
                artists = v.artists.ifEmpty { song.artists },
                album = v.album,
                durationSec = v.durationSec.takeIf { it > 0 } ?: song.durationSec,
                thumbnail = v.thumbnail ?: song.thumbnail,
                explicit = v.explicit,
            )
        }

        private val BRACKETS = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
        private val DASH = Regex("\\s+[-–—]\\s+.*$")

        /** A title without its brackets and " - Remastered"-style tails, letters and digits only. */
        fun bare(title: String): String =
            title.replace(BRACKETS, " ").replace(DASH, "").lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

        /**
         * The other recordings of [song] among search [results]: the same title (brackets and tails aside), not the song
         * itself, one of each; the song's own artist first, slowed / sped-up / karaoke edits last, songs before videos.
         * At most [max].
         */
        fun candidates(song: Song, results: List<Song>, max: Int = 12): List<Song> {
            val want = bare(song.title)
            if (want.isEmpty()) return emptyList()
            val mine = song.artists.map { it.name.lowercase() }.filter { it.isNotBlank() }.toSet()
            fun byArtist(s: Song) = s.artists.any { a -> a.name.lowercase().let { n -> mine.any { it in n || n in it } } }
            val asked = com.prism.music.data.innertube.SearchRank.norm(song.title)
            // "sped up//nightcore": slashes would join the words, so they part them first.
            fun knockoff(s: Song) = com.prism.music.data.innertube.SearchRank.knockoffMarks(s.title.replace(Regex("[/|]+"), " "), asked).isNotEmpty()
            return results.asSequence()
                .filter { it.id != song.id && !it.isLive && !it.isEpisode && bare(it.title) == want }
                .distinctBy { it.id }
                .sortedWith(compareBy({ knockoff(it) }, { !byArtist(it) }, { it.isVideo }))
                .take(max)
                .toList()
        }

        /**
         * #393 (1.8.8.5): of the listed [versions], those the words typed in the sheet's filter fit: each word somewhere in
         * the title, the artists or the album (or "video" for a video), case and accents aside. Blank: all of them.
         */
        fun matching(versions: List<Song>, query: String): List<Song> {
            val words = LibrarySearch.norm(query).split(' ').filter { it.isNotBlank() }
            if (words.isEmpty()) return versions
            return versions.filter { v ->
                val hay = LibrarySearch.norm(listOfNotNull(v.title, v.artistText, v.album?.title, if (v.isVideo) "video" else null).joinToString(" "))
                words.all { it in hay }
            }
        }

        /**
         * #393: what a search of YouTube for the typed words offers as [song]'s version: any song or video found, not the
         * song itself, nor a live stream or an episode; one of each, in the search's order, at most [max].
         */
        fun searched(song: Song, results: List<Song>, max: Int = 20): List<Song> =
            results.asSequence().filter { it.id != song.id && !it.isLive && !it.isEpisode }.distinctBy { it.id }.take(max).toList()

        /** [v] is [song]'s own recording put up again (same album and length): "Another upload" in the list. */
        fun sameRecording(song: Song, v: Song): Boolean =
            !v.isVideo && song.album?.title != null && v.album?.title.equals(song.album?.title, ignoreCase = true) &&
                (song.durationSec <= 0 || v.durationSec <= 0 || kotlin.math.abs(song.durationSec - v.durationSec) <= 2)
    }
}

// ============================================================================ SongsFrom.kt

/**
 * Library → Songs' "From" (1.8.3, G142, #382): liked songs, as always, and the songs of playlists the listener picks,
 * together and once each. Only a view: nothing is liked and nothing is written to the account.
 */
data class SongsFrom(val liked: Boolean = true, val playlists: List<String> = emptyList()) {
    /** Liked songs only: Songs as it was before 1.8.3. */
    val isDefault get() = liked && playlists.isEmpty()

    fun encode(): String = (if (liked) LIKED else "") + "|" + playlists.joinToString(",")

    companion object {
        private const val LIKED = "liked"
        const val KEY = "library:songs:from"

        fun decode(s: String?): SongsFrom {
            if (s.isNullOrBlank() || '|' !in s) return SongsFrom()
            val (a, b) = s.split('|', limit = 2)
            val lists = b.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            // Nothing chosen at all would be an empty tab with no way to tell why: liked songs then.
            return if (a != LIKED && lists.isEmpty()) SongsFrom() else SongsFrom(a == LIKED, lists)
        }

        /**
         * Liked songs first (newest first, as today), then each playlist's songs in the order they were picked and
         * in the playlist's own order; a song in several shows once, where it first comes.
         */
        fun merge(liked: List<Song>, lists: List<List<Song>>, from: SongsFrom): List<Song> {
            val seen = HashSet<String>()
            val out = ArrayList<Song>()
            if (from.liked) liked.forEach { if (seen.add(it.id)) out += it }
            lists.forEach { l -> l.forEach { if (seen.add(it.id)) out += it } }
            return out
        }
    }
}

/** A playlist's songs and whether they're all of them: a read that stopped at a page that didn't come is shown, not kept. */
data class PlaylistRead(val songs: List<Song>, val complete: Boolean)

/**
 * A playlist's songs, all of them (up to [MAX]), for views that put several playlists together. Kept for the session:
 * [refresh] forgets one when it's opened again or edited.
 */
class PlaylistSongs(private val load: suspend (id: String) -> PlaylistRead) {
    private val kept = ConcurrentHashMap<String, List<Song>>()

    /**
     * Only a whole read is kept (#473): one that stopped at a page that didn't come shows what it has and is read again
     * next time; a cancelled one (the screen was left) keeps nothing.
     */
    suspend fun songs(id: String): List<Song>? = kept[id] ?: try {
        load(id).let { read -> if (read.complete) kept[id] = read.songs; read.songs }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** Whether [id]'s songs are kept whole (a read that stopped short isn't). */
    fun isComplete(id: String): Boolean = kept.containsKey(id)

    fun refresh(id: String) { kept.remove(id) }

    companion object {
        /** The most songs read of one playlist (as a queue takes). */
        const val MAX = 2000
    }
}

/**
 * A whole playlist for Library → Songs' "From" (#473, based on PR #474 by Irobrine): [first] and then each page after
 * it, up to [PlaylistSongs.MAX] songs. A page that doesn't come is asked again ([PAGE_TRIES] times, [retryMs] more apart
 * each time); if it still doesn't, the read is returned short and not [PlaylistRead.complete]. Cancelling the read (the
 * screen was left) is passed on, never turned into a short list.
 */
suspend fun readPlaylist(
    first: CollectionPage,
    page: suspend (String) -> YouTubeMusic.PlaylistChunk,
    retryMs: Long = PAGE_RETRY_MS,
): PlaylistRead {
    val songs = first.songs.toMutableList()
    var token = first.continuation
    var empty = 0
    while (token != null && songs.size < PlaylistSongs.MAX) {
        val chunk = pageWithRetries(page, token, retryMs)
            ?: return PlaylistRead(songs.distinctBy { it.id }, complete = false)
        // A page none of whose rows could be read may still point to more: read on. Page after page of nothing is
        // shown as far as it got and read again next time, not kept as the whole playlist.
        if (chunk.songs.isEmpty()) {
            if (chunk.next != null && ++empty >= EMPTY_PAGES) return PlaylistRead(songs.distinctBy { it.id }, complete = false)
        } else empty = 0
        songs += chunk.songs
        token = chunk.next
    }
    return PlaylistRead(songs.distinctBy { it.id }, complete = true)
}

private suspend fun pageWithRetries(
    page: suspend (String) -> YouTubeMusic.PlaylistChunk,
    token: String,
    retryMs: Long,
): YouTubeMusic.PlaylistChunk? {
    for (attempt in 0 until PAGE_TRIES) {
        try {
            return page(token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (attempt < PAGE_TRIES - 1) delay(retryMs * (attempt + 1))
        }
    }
    return null
}

private const val PAGE_TRIES = 3
/** Pages in a row with no song read (but more to come) before the read stops short. */
private const val EMPTY_PAGES = 3
private const val PAGE_RETRY_MS = 500L

// ============================================================================ Taste.kt

/** Moods & genres tiles ordered by how well they fit what you listen to. */
data class RankedCategories(
    /** The best fits across every section, mixing moods and genres. */
    val picks: List<MoodItem>,
    /** YouTube's own sections (For you, Moods & moments, Genres…), each re-ordered best first. */
    val sections: List<Pair<String, List<MoodItem>>>,
) {
    companion object { val EMPTY = RankedCategories(emptyList(), emptyList()) }
}

/**
 * Builds a listening profile (genre weights from what you've played recently,
 * plus liked songs) and scores YouTube Music's mood and genre tiles against it.
 */
class TasteRepository(private val c: AppContainer) {
    @Volatile private var cached: Pair<Long, Map<String, Double>>? = null

    /** Genre bucket (see [com.prism.music.data.meta.Genres]) -> share of listening, summing to 1. */
    suspend fun profile(): Map<String, Double> {
        cached?.let { (at, p) -> if (System.currentTimeMillis() - at < 10 * 60_000) return p }
        // Off the main thread: Search's moods ask for it from the screen, and on a slow phone weighing a few hundred
        // songs held a frame up (#103's diagnostics).
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { buildProfile() }
    }

    private suspend fun buildProfile(): Map<String, Double> {
        val now = System.currentTimeMillis()
        val weights = LinkedHashMap<String, Double>()
        c.imports.taste.tasteTopSongs(now - 90L * 86_400_000, now, 120).forEach { weights.merge(it.songId, it.plays.toDouble(), Double::plus) }
        c.db.songs().liked().take(200).forEach { weights.merge(it.id, 0.6, Double::plus) }
        c.library.recent.value.take(30).forEach { weights.merge(it.id, 0.8, Double::plus) }
        if (weights.isEmpty()) return emptyMap()

        val songs = weights.keys.toList().chunked(500).flatMap { c.db.songs().getAll(it) }.map { it.toSong() }
        val genres: MutableMap<String, String?> = c.meta.cachedGenres(songs).toMutableMap()
        // Look up genres for the heaviest songs we haven't classified yet (cached after the first time).
        val byId = songs.associateBy { it.id }
        val missing = weights.entries.sortedByDescending { it.value }.map { it.key }.filter { it !in genres }.take(30).mapNotNull { byId[it] }
        if (missing.isNotEmpty()) withTimeoutOrNull(8_000) {
            coroutineScope { missing.map { s -> async { s.id to runCatching { c.meta.genreFor(s) }.getOrNull() } }.awaitAll() }
                .forEach { (id, g) -> genres[id] = g }
        }
        val byGenre = HashMap<String, Double>()
        weights.forEach { (id, w) -> genres[id]?.let { g -> byGenre.merge(g, w, Double::plus) } }
        val total = byGenre.values.sum().takeIf { it > 0 } ?: return emptyMap()
        return byGenre.mapValues { it.value / total }.also { cached = System.currentTimeMillis() to it }
    }

    @Volatile private var searchCached: Pair<Long, SearchRank.Taste>? = null

    /**
     * The artists and songs the listener knows, for leaning search their way: a year of plays,
     * liked songs, starred artists and the library's artists. Kept for a few minutes.
     */
    suspend fun searchTaste(): SearchRank.Taste {
        searchCached?.let { (at, t) -> if (System.currentTimeMillis() - at < 5 * 60_000) return t }
        // Worked out off the main thread: Search asks as you type, and with thousands of liked songs this took long
        // enough to stall typing (GitHub #91: "searching makes the app very laggy").
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { buildSearchTaste() }
    }

    private suspend fun buildSearchTaste(): SearchRank.Taste {
        val now = System.currentTimeMillis()
        val since = now - 365L * 86_400_000
        val plays = c.db.plays()
        // Artist name -> (plays, id); a liked song counts as two plays.
        val artistPlays = HashMap<String, Pair<Double, String?>>()
        fun add(name: String, n: Double, id: String?) {
            val key = name.trim().takeIf { it.isNotEmpty() } ?: return
            val (p, i) = artistPlays[key] ?: (0.0 to null)
            artistPlays[key] = (p + n) to (i ?: id)
        }
        val thumbs = c.library.artistThumbs.value
        // Plays count for each song's main artist (the one with the id), and a little for the artists featured on it.
        plays.tasteTopArtists(since, now, 300).forEach { a -> add(a.artistName, a.plays.toDouble(), a.artistId) }
        plays.tasteTopSongs(since, now, 300).forEach { s ->
            s.artistName.removePrefix(s.mainArtist).removePrefix(", ").split(", ").forEach { n -> add(n, s.plays * 0.4, null) }
        }
        c.db.songs().liked().forEach { e ->
            e.toSong().artists.forEachIndexed { i, a -> add(a.name, if (i == 0) 2.0 else 0.8, if (i == 0) e.artistId else null) }
        }
        val artists = artistPlays.map { (name, v) ->
            val (n, id) = v
            SearchRank.KnownArtist(id, name, id?.let { thumbs[it] }, 0.5 + 0.5 * (ln(1 + n) / ln(1 + 60.0)).coerceAtMost(1.0))
        }.toMutableList()
        // Starred artists are known best; artists saved on YouTube Music count for a fair bit too.
        c.artistPrefs.favorites.value.forEach { f -> artists += SearchRank.KnownArtist(f.id, f.name, f.thumbnail ?: thumbs[f.id], 1.0) }
        c.library.artists.value.forEach { a -> artists += SearchRank.KnownArtist(a.id, a.title, a.thumbnail ?: thumbs[a.id], 0.7) }

        val songs = HashMap<String, Double>()
        plays.tasteTopSongs(since, now, 500).forEach { s -> songs[s.songId] = 0.5 + 0.5 * (ln(1.0 + s.plays) / ln(1 + 30.0)).coerceAtMost(1.0) }
        c.library.likedIds.value.forEach { id -> songs[id] = maxOf(songs[id] ?: 0.0, 0.8) }
        return SearchRank.Taste(artists, songs).also { searchCached = System.currentTimeMillis() to it }
    }

    suspend fun rank(shelves: List<Shelf>): RankedCategories {
        val profile = runCatching { profile() }.getOrDefault(emptyMap())
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            CategoryRanker.rank(shelves, profile, Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        }
    }
}

object CategoryRanker {
    /** How naturally each genre fits each mood tile. */
    private val moodAffinity: Map<String, Map<String, Double>> = mapOf(
        "Hip-hop" to mapOf("workout" to 1.0, "party" to 0.9, "energ" to 0.8, "gaming" to 0.6, "commute" to 0.5),
        "R&B & soul" to mapOf("romance" to 1.0, "chill" to 0.8, "feel good" to 0.5, "sleep" to 0.3, "sad" to 0.3),
        "Dance & electronic" to mapOf("party" to 1.0, "workout" to 0.8, "energ" to 0.8, "gaming" to 0.7, "focus" to 0.5),
        "Pop" to mapOf("feel good" to 1.0, "party" to 0.7, "commute" to 0.7, "romance" to 0.5, "sad" to 0.4),
        "Rock" to mapOf("energ" to 0.8, "workout" to 0.7, "commute" to 0.6, "gaming" to 0.5),
        "Metal" to mapOf("workout" to 1.0, "gaming" to 0.8, "energ" to 0.8),
        "Indie & alternative" to mapOf("sad" to 0.8, "chill" to 0.7, "commute" to 0.6, "focus" to 0.5),
        "Country & Americana" to mapOf("feel good" to 0.8, "commute" to 0.7, "romance" to 0.5, "sad" to 0.4),
        "Jazz" to mapOf("focus" to 0.8, "chill" to 0.8, "romance" to 0.5, "sleep" to 0.5),
        "Classical" to mapOf("focus" to 1.0, "sleep" to 0.8, "chill" to 0.5),
        "Folk & acoustic" to mapOf("chill" to 0.8, "sad" to 0.6, "focus" to 0.4, "sleep" to 0.3),
        "Soundtracks & musicals" to mapOf("focus" to 0.8, "gaming" to 0.8, "sleep" to 0.3),
        "Reggae & caribbean" to mapOf("chill" to 0.8, "feel good" to 0.8, "party" to 0.5),
        "Christian & gospel" to mapOf("feel good" to 0.6, "chill" to 0.5),
        "Blues" to mapOf("chill" to 0.7, "sad" to 0.6, "romance" to 0.4),
    )


    private val moodWords =listOf("chill", "commute", "energ", "feel good", "focus", "gaming", "party", "romance", "sad", "sleep", "workout")

    private fun timeOfDay(hour: Int): Map<String, Double> = when (hour) {
        in 5..9 -> mapOf("commute" to 1.0, "energ" to 0.8, "feel good" to 0.6, "workout" to 0.5)
        in 10..15 -> mapOf("focus" to 1.0, "feel good" to 0.6, "workout" to 0.5, "energ" to 0.4)
        in 16..18 -> mapOf("commute" to 0.9, "workout" to 0.7, "feel good" to 0.6, "chill" to 0.5)
        in 19..21 -> mapOf("chill" to 0.9, "party" to 0.7, "gaming" to 0.7, "romance" to 0.6)
        else -> mapOf("sleep" to 1.0, "chill" to 0.8, "romance" to 0.5, "sad" to 0.4)
    }

    private fun isMood(title: String) = moodWords.any { title.lowercase().contains(it) }

    fun score(tile: MoodItem, profile: Map<String, Double>, hour: Int): Double {
        val t = tile.title.lowercase()
        var s = 0.0
        if (isMood(t)) {
            profile.forEach { (g, w) -> moodAffinity[g]?.forEach { (k, a) -> if (t.contains(k)) s += w * a } }
            s += 0.35 * (timeOfDay(hour).entries.firstOrNull { t.contains(it.key) }?.value ?: 0.0)
        } else {
            // Our categories are YouTube Music's own genre names, so a tile matches by name
            // (and its regional spins, e.g. "Hip-hop en Español", start with it).
            profile.forEach { (g, w) ->
                val k = g.lowercase()
                if (t == k || t.startsWith("$k ")) s += w * 1.6
            }

        }
        return s
    }

    fun rank(shelves: List<Shelf>, profile: Map<String, Double>, hour: Int): RankedCategories {
        // Prism sticks to mostly English-language music: regional tiles (K-Pop, Bollywood, "… en Español") are dropped.
        val sections = shelves.mapNotNull { sh ->
            val tiles = sh.items.filterIsInstance<MoodItem>().filter { !Genres.isRegional(it.title) }
            if (tiles.isEmpty()) null else sh.title to tiles
        }
        val personal = sections.firstOrNull { it.first.contains("for you", true) }?.second?.map { it.id + it.params }?.toSet() ?: emptySet()
        // YouTube's own "For you" picks get a small nudge; original order breaks ties.
        fun scored(list: List<MoodItem>) = list.mapIndexed { i, m ->
            m to score(m, profile, hour) + (if (m.id + m.params in personal) 0.06 else 0.0) - i * 0.0005
        }
        val ranked = sections.map { (title, list) -> title to scored(list).sortedByDescending { it.second }.map { it.first } }
        val all = scored(sections.flatMap { it.second }).distinctBy { it.first.title.lowercase() }.sortedByDescending { it.second }
        val moods = all.filter { isMood(it.first.title) }
        val genres = all.filter { !isMood(it.first.title) }
        // Alternate the best moods and genres so both kinds show up on Home.
        val picks = buildList {
            val n = maxOf(moods.size, genres.size)
            for (i in 0 until n) {
                genres.getOrNull(i)?.let { add(it) }
                moods.getOrNull(i)?.let { add(it) }
            }
        }.sortedByDescending { it.second }.let { list ->
            // Keep strong matches first, but make sure the first dozen isn't all one kind.
            val top = list.take(12).toMutableList()
            if (top.none { isMood(it.first.title) }) moods.firstOrNull()?.let { top[top.lastIndex] = it }
            if (top.none { !isMood(it.first.title) }) genres.firstOrNull()?.let { top[top.lastIndex] = it }
            top + list.drop(12).filter { it !in top }
        }.map { it.first }
        return RankedCategories(picks, ranked)
    }
}

// ============================================================================ TransitionStore.kt

/**
 * The listener's own transitions (1.8.8, Mix it yourself; plan-mix.md §4.2), kept in the database's `transitions` table
 * by playlist. The crossfade engine asks [cached] on its loop: it answers from memory, for the playlist the queue is
 * playing, which it keeps read from the table (one query a playlist, followed as rows change). Nothing is read for a
 * playlist nobody asks about. Rows neither changed nor played for a year go ([prune]).
 */
class TransitionStore(
    private val dao: TransitionDao,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Loaded(val playlistId: String, val rows: Map<Pair<String, String>, TransitionEntity>)

    @Volatile private var loaded: Loaded? = null
    @Volatile private var following: String? = null
    private var job: Job? = null

    /**
     * The transition saved for [from] into [to] in [playlistId], from memory (any thread, no database read): null when
     * there is none, or while that playlist is still being read (asked for the first time, it starts being read).
     */
    fun cached(playlistId: String, from: String, to: String): Transition? {
        val l = loaded
        if (l == null || l.playlistId != playlistId) { follow(playlistId); return null }
        return l.rows[from to to]?.toTransition()
    }

    /** Keeps [playlistId]'s rows in memory (the queue's playlist), and no other's. */
    @Synchronized
    fun follow(playlistId: String) {
        if (following == playlistId) return
        following = playlistId
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            dao.forPlaylistFlow(playlistId).collect { rows ->
                loaded = Loaded(playlistId, rows.associateBy { it.fromId to it.toId })
            }
        }
    }

    /** A playlist's saved pairs (from, to), for the marks between its rows: one query, followed as rows change. */
    fun pairs(playlistId: String): Flow<Set<Pair<String, String>>> =
        dao.forPlaylistFlow(playlistId).map { rows -> rows.mapTo(HashSet()) { it.fromId to it.toId } }

    suspend fun get(playlistId: String, from: String, to: String): Transition? = dao.get(playlistId, from, to)?.toTransition()

    /**
     * The listener's changes, one at a time in the order they were asked for: a save reads the row and writes it
     * again, so a Reset between the two would otherwise be undone by the save's write.
     */
    private val writes = Mutex()

    suspend fun save(playlistId: String, from: String, to: String, t: Transition) = writes.withLock {
        val old = dao.get(playlistId, from, to)
        dao.put(TransitionEntity(playlistId, from, to, t.outMs, t.inMs, t.lengthMs, t.style.key, t.snap, now(), old?.usedAt ?: 0))
    }

    /** Back to automatic: the row goes. */
    suspend fun reset(playlistId: String, from: String, to: String) = writes.withLock { dao.delete(playlistId, from, to) }

    /** The playlist was deleted ([ids]: the ids it is known by, its YouTube "VL" one and the queue's): its rows go. */
    suspend fun forgetPlaylist(vararg ids: String) {
        val all = ids.flatMap { listOf(it, it.removePrefix("VL")) }.distinct()
        if (all.isNotEmpty()) writes.withLock { dao.deletePlaylist(all) }
    }

    /** Every saved transition, for a backup's Library (they belong to the playlists, though they live in the database). */
    suspend fun export(): TransitionsFile = TransitionsFile(dao.all())

    /** After a restore: the transitions waiting in [file] ([PENDING]) put in place of these, once. Nothing to do otherwise. */
    suspend fun readPending(file: File) {
        if (!file.isFile) return
        runCatching { writes.withLock { dao.replaceAll(InnerTube.json.decodeFromString(TransitionsFile.serializer(), file.readText()).rows) } }
            .onFailure { android.util.Log.w("PrismTransitions", "the restored transitions didn't read", it) }
        file.delete()
    }

    /** [from] ran into [to] by its saved transition: it is in use (the yearly prune leaves it). */
    fun used(playlistId: String, from: String, to: String) {
        scope.launch(Dispatchers.IO) { runCatching { dao.used(playlistId, from, to, now()) } }
    }

    /** Rows neither changed nor played for [UNUSED_FOR_MS]: how many went. */
    suspend fun prune(): Int = dao.pruneBefore(now() - UNUSED_FOR_MS)

    companion object {
        /** A year. */
        const val UNUSED_FOR_MS = 365L * 24 * 60 * 60 * 1000

        /** A backup's transitions, among the library's files (`files/library/`); read in and removed after a restore. */
        const val PENDING = "transitions.json"

        fun TransitionEntity.toTransition() = Transition(outMs, inMs, lengthMs, TransitionStyle.of(style), snap)

        fun exportJson(file: TransitionsFile): String = InnerTube.json.encodeToString(TransitionsFile.serializer(), file)

        /**
         * The transitions in a database file Room hasn't opened (a restore, before the app starts), read straight from
         * it; null when it has none to read (older than 1.8.8, or not a database).
         */
        fun readFrom(dbFile: File): TransitionsFile? = runCatching {
            if (!dbFile.isFile) return@runCatching null
            android.database.sqlite.SQLiteDatabase.openDatabase(dbFile.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { sql ->
                sql.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'transitions'", null).use { if (!it.moveToFirst()) return@runCatching null }
                val rows = mutableListOf<TransitionEntity>()
                sql.rawQuery("SELECT playlistId, fromId, toId, outMs, inMs, lengthMs, style, snap, changedAt, usedAt FROM transitions", null).use { c ->
                    while (c.moveToNext()) rows += TransitionEntity(
                        c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getLong(5),
                        c.getString(6), c.getInt(7) != 0, c.getLong(8), c.getLong(9),
                    )
                }
                TransitionsFile(rows)
            }
        }.getOrNull()
    }
}

/** The listener's transitions as a backup carries them (`files/library/transitions.json`), with the Library. */
@Serializable
data class TransitionsFile(val rows: List<TransitionEntity> = emptyList())

// ============================================================================ VideoCovers.kt

/*
 * Square covers for videos (GitHub #92). YouTube's video thumbnails (i.ytimg.com/vi/…) are 4:3 frames with black bars
 * above and below a 16:9 picture, so a video played as a song showed those bars in its square cover: on the player, in
 * lists, the notification, the lock screen and Android Auto. With Settings → Player → "Square video covers" on, the
 * bars are trimmed and, wherever the cover is square, the middle of the picture is cut square. Wide places (a video's
 * 16:9 frame) only lose the bars.
 */

/** Adds [VideoFrameCrop] to every video thumbnail Prism loads while [active]. */
class VideoCoverInterceptor(private val active: () -> Boolean) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        if (!url.contains("ytimg.com/vi") || !active()) return chain.proceed()
        val request = chain.request.newBuilder().transformations(chain.request.transformations + VideoFrameCrop).build()
        return chain.withRequest(request).proceed()
    }
}

/** Trims a video frame's black bars, then cuts its middle square when it's to fill a square (or an unknown) size. */
object VideoFrameCrop : Transformation() {
    override val cacheKey: String = "prism.videoFrameCrop.2"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        if (w < 8 || h < 8) return input
        val copied = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            input.config == Bitmap.Config.HARDWARE
        val readable = if (copied) input.copy(Bitmap.Config.ARGB_8888, false) ?: return input else input
        return try {
            val (l, t, r, b) = Letterbox.content(readable).let { if (wantsSquare(size)) Letterbox.square(it) else it }
            if (l == 0 && t == 0 && r == w && b == h) {
                input
            } else {
                Bitmap.createBitmap(readable, l, t, r - l, b - t)
            }
        } finally {
            if (copied) readable.recycle()
        }
    }

    /** A square slot, or one Coil doesn't know the shape of (Prism's covers are square unless shown as a video). */
    private fun wantsSquare(size: Size): Boolean {
        val w = (size.width as? Dimension.Pixels)?.px ?: return true
        val h = (size.height as? Dimension.Pixels)?.px ?: return true
        val ratio = w.toFloat() / h
        return ratio in 0.8f..1.25f
    }
}

/** Finding the picture inside a frame's black bars. Pure, so it's tested on the JVM ([com.prism.music.VideoCoverTest]). */
internal object Letterbox {
    /** Below this in every channel a pixel counts as black (JPEG leaves bars a little above 0). */
    private const val DARK = 30

    private fun isDark(p: Int): Boolean =
        (p shr 16 and 255) < DARK && (p shr 8 and 255) < DARK && (p and 255) < DARK

    /**
     * Scanline-based letterbox detection directly on [bitmap]: allocates only a single row (`IntArray(w)`)
     * and column (`IntArray(h)`) buffer instead of an entire `w * h` pixel array on the Large Object Space.
     */
    fun content(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        val rowBuf = IntArray(w)
        fun rowDark(y: Int): Boolean {
            bitmap.getPixels(rowBuf, 0, w, 0, y, w, 1)
            var lit = 0
            val maxLit = w / 50
            for (x in 0 until w) {
                if (!isDark(rowBuf[x])) {
                    lit++
                    if (lit > maxLit) return false
                }
            }
            return true
        }
        var top = 0
        while (top < h / 3 && rowDark(top)) top++
        var bottom = 0
        while (bottom < h / 3 && rowDark(h - 1 - bottom)) bottom++
        val bar = minOf(top, bottom)
        val t = bar
        val b = h - bar
        val spanH = (b - t).coerceAtLeast(1)
        val colBuf = IntArray(spanH)
        fun colDark(x: Int): Boolean {
            bitmap.getPixels(colBuf, 0, 1, x, t, 1, spanH)
            var lit = 0
            val maxLit = spanH / 50
            for (i in 0 until spanH) {
                if (!isDark(colBuf[i])) {
                    lit++
                    if (lit > maxLit) return false
                }
            }
            return true
        }
        var left = 0
        while (left < w / 3 && colDark(left)) left++
        var right = 0
        while (right < w / 3 && colDark(w - 1 - right)) right++
        val side = minOf(left, right)
        return intArrayOf(side, t, w - side, b)
    }

    /**
     * The picture inside [w]×[h] ARGB [pixels]: left, top, right, bottom (right and bottom exclusive). Bars are taken off
     * evenly (a letterbox is), each side by the smaller of what's black at either edge, so a dark sky at the top of a
     * picture isn't mistaken for a bar; at most a third of the frame each way.
     */
    fun content(pixels: IntArray, w: Int, h: Int): IntArray {
        // A line is a bar when nearly all of it (98%) is black.
        fun rowDark(y: Int): Boolean {
            var lit = 0
            for (x in 0 until w) if (!isDark(pixels[y * w + x])) lit++
            return lit <= w / 50
        }
        fun colDark(x: Int, top: Int, bottom: Int): Boolean {
            var lit = 0
            for (y in top until bottom) if (!isDark(pixels[y * w + x])) lit++
            return lit <= (bottom - top) / 50
        }
        var top = 0
        while (top < h / 3 && rowDark(top)) top++
        var bottom = 0
        while (bottom < h / 3 && rowDark(h - 1 - bottom)) bottom++
        val bar = minOf(top, bottom)
        val t = bar
        val b = h - bar
        var left = 0
        while (left < w / 3 && colDark(left, t, b)) left++
        var right = 0
        while (right < w / 3 && colDark(w - 1 - right, t, b)) right++
        val side = minOf(left, right)
        return intArrayOf(side, t, w - side, b)
    }

    /** The middle square of the picture [box] (left, top, right, bottom). */
    fun square(box: IntArray): IntArray {
        val (l, t, r, b) = box
        val side = minOf(r - l, b - t)
        val x = l + (r - l - side) / 2
        val y = t + (b - t - side) / 2
        return intArrayOf(x, y, x + side, y + side)
    }
}
