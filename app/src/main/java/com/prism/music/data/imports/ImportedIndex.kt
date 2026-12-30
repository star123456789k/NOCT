package com.prism.music.data.imports

import android.content.Context
import android.content.SharedPreferences
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.prism.music.container
import com.prism.music.data.db.AlbumPlays
import com.prism.music.data.db.ArtistPlays
import com.prism.music.data.db.CountedPlayDao
import com.prism.music.data.db.DayTotal
import com.prism.music.data.db.FirstPlay
import com.prism.music.data.db.HourTotal
import com.prism.music.data.db.MonthTotal
import com.prism.music.data.db.PlayEventDao
import com.prism.music.data.db.PlayEventEntity
import com.prism.music.data.db.PrismDatabase
import com.prism.music.data.db.SongPlays
import com.prism.music.data.db.SourcePlays
import com.prism.music.data.imports.ImportFiles.bool
import com.prism.music.data.imports.ImportFiles.long
import com.prism.music.data.imports.ImportFiles.str
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.BitSet
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The plays an earlier import of one source brought (1.8.1, repeat imports), to know a play in a newer download that is
 * already here: the same song within [WINDOW_MS] of the same time is the same play. That covers a fresh copy of the same
 * download (the same times), and Spotify's two histories, whose times differ: the account data's to the minute, the
 * extended one's to the second.
 *
 * The two histories can also name a song's artist differently (the account data the song's own artist, the extended
 * one the album's: "Calvin Harris" against "Calvin Harris, Rihanna", or a featured singer's song on another's album).
 * So a play whose song isn't found by its name is also looked for by its title alone, among stored songs whose artist
 * is related to its own ([related]): one name inside the other, or an artist both credits name. Two songs that share a
 * title but no artist (two different "Stay"s in the same minute) stay two plays.
 *
 * Each stored play stands for one play of the new download at most (a song skipped and played again a minute later is
 * two plays in both). Between the two Spotify histories the extended play is the whole story: where a newer download's
 * extended play meets an account-data play stored before, [absorb] says to [Hit.Upgrade] that row in place.
 */
internal class ImportedIndex private constructor(
    private val songs: Map<String, Plays>,
    /** Each title's stored songs ([ImportKeys.core] → song keys), for the artist-mismatch case. */
    private val byTitle: Map<String, List<String>>,
) {
    /**
     * One song's stored plays, oldest first: their times, rows, and which were account-data plays (no Spotify id);
     * [artist]: the artist as its first play names it.
     */
    private class Plays(val at: LongArray, val ids: LongArray, val plain: BitSet, val artist: String) {
        val used = BitSet(at.size)
    }

    sealed interface Hit {
        /** Not here yet. */
        data object New : Hit
        /** Already here. */
        data object Same : Hit
        /**
         * Already here as an account-data play; [id]'s row takes the extended play's details. [sameSong]: found by its
         * name (false: by its title and a related artist, so the row keeps its own song).
         */
        data class Upgrade(val id: Long, val sameSong: Boolean = true) : Hit
    }

    val isEmpty: Boolean get() = songs.isEmpty()

    /** Whether [p] (its song as [key]) is a play already stored; once matched, that stored play can't match another. */
    fun absorb(p: ParsedPlay, key: String, upgrades: Boolean): Hit {
        songs[key]?.let { s -> nearest(s, p.timestamp)?.let { return claim(s, it, p, upgrades, sameSong = true) } }
        // Not by its name: the same title by a related artist, nearest in time.
        val others = byTitle[key.substringBeforeLast('|')] ?: return Hit.New
        var best: Plays? = null
        var at = -1
        var gap = Long.MAX_VALUE
        for (k in others) {
            if (k == key) continue
            val s = songs.getValue(k)
            if (!related(p.artist, s.artist)) continue
            val i = nearest(s, p.timestamp) ?: continue
            val d = kotlin.math.abs(s.at[i] - p.timestamp)
            if (d < gap) { best = s; at = i; gap = d }
        }
        return best?.let { claim(it, at, p, upgrades, sameSong = false) } ?: Hit.New
    }

    private fun claim(s: Plays, i: Int, p: ParsedPlay, upgrades: Boolean, sameSong: Boolean): Hit {
        s.used.set(i)
        return if (upgrades && p.sourceId != null && s.plain[i]) Hit.Upgrade(s.ids[i], sameSong) else Hit.Same
    }

    /** The nearest unused stored play of [s] within the window of [t] (a song played twice in a few minutes keeps both). */
    private fun nearest(s: Plays, t: Long): Int? {
        var i = java.util.Arrays.binarySearch(s.at, t - WINDOW_MS).let { if (it < 0) -it - 1 else it }
        var best = -1
        var gap = Long.MAX_VALUE
        while (i < s.at.size && s.at[i] <= t + WINDOW_MS) {
            val d = kotlin.math.abs(s.at[i] - t)
            if (!s.used[i] && d < gap) { best = i; gap = d }
            i++
        }
        return best.takeIf { it >= 0 }
    }

    companion object {
        /** "About a minute": the account data's times are to the minute, and its clock and the extended one's differ a little. */
        const val WINDOW_MS = 90_000L

        /**
         * Two credits that can be one song's: one name inside the other, as whole words ("Calvin Harris" in "Calvin
         * Harris, Rihanna"), or an artist both name ("A feat. B" and "B"). Nothing shared: two songs.
         */
        fun related(a: String, b: String): Boolean {
            val na = ImportKeys.norm(a)
            val nb = ImportKeys.norm(b)
            if (na.isEmpty() || nb.isEmpty()) return false
            if (" $na ".contains(" $nb ") || " $nb ".contains(" $na ")) return true
            val ma = ImportKeys.artists(a).map { ImportKeys.norm(it) }.filter { it.isNotEmpty() }.toSet()
            val mb = ImportKeys.artists(b).map { ImportKeys.norm(it) }.filter { it.isNotEmpty() }.toSet()
            return ma.any { it in mb } || ImportKeys.norm(ImportKeys.mainArtist(a)) == ImportKeys.norm(ImportKeys.mainArtist(b))
        }

        /** [source]'s stored plays, read straight off a cursor (a long history is 100,000+ rows). */
        fun of(db: PrismDatabase, source: ImportSource): ImportedIndex {
            val songs = HashMap<String, Plays>()
            db.query(
                androidx.sqlite.db.SimpleSQLiteQuery(
                    "SELECT songKey, timestamp, id, sourceId IS NULL, artist FROM imported_plays WHERE origin = ? ORDER BY songKey, timestamp",
                    arrayOf(source.key),
                )
            ).use { cur ->
                var key: String? = null
                var artist = ""
                val at = LongList(); val ids = LongList(); val plain = BitSet()
                fun close() {
                    val k = key ?: return
                    songs[k] = Plays(at.toArray(), ids.toArray(), plain.clone() as BitSet, artist)
                    at.clear(); ids.clear(); plain.clear()
                }
                while (cur.moveToNext()) {
                    val k = cur.getString(0)
                    if (k != key) { close(); key = k; artist = cur.getString(4) }
                    if (cur.getInt(3) != 0) plain.set(at.size)
                    at.add(cur.getLong(1)); ids.add(cur.getLong(2))
                }
                close()
            }
            // By title, for a play whose song name (its artist) differs from the one stored.
            val byTitle = songs.keys.groupBy { it.substringBeforeLast('|') }
            return ImportedIndex(songs, byTitle)
        }
    }

    /** A growable list of longs without boxing each. */
    private class LongList {
        private var a = LongArray(8)
        var size = 0; private set
        fun add(v: Long) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
        fun clear() { size = 0 }
        fun toArray(): LongArray = a.copyOf(size)
    }
}

// ============================================================================ LiveGuard.kt

/**
 * A live history source's kill switch (1.8.1, as Spotify's features have theirs): a failure counts, a success clears
 * the count, and [LIMIT] failures running pause the source for a day (written to diagnostics), so a YouTube that has
 * stopped answering is never asked again and again. Kept in the source's own preferences, so a restart doesn't reset it.
 */
class LiveGuard(
    private val prefs: SharedPreferences,
    private val name: String,
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    enum class State { OK, NOT_ANSWERING, PAUSED }

    private val failuresKey = FAILURES
    private val pausedKey = PAUSED_UNTIL

    private val _state = MutableStateFlow(stateNow())
    /** What the page says. */
    val state: StateFlow<State> = _state

    val failures: Int get() = prefs.getInt(failuresKey, 0)
    val pausedUntil: Long get() = prefs.getLong(pausedKey, 0)

    /** The source may ask now. */
    fun mayRun(): Boolean = pausedUntil <= now()

    private fun stateNow() = when {
        pausedUntil > now() -> State.PAUSED
        failures > 0 -> State.NOT_ANSWERING
        else -> State.OK
    }

    fun succeeded() {
        if (failures != 0 || pausedUntil != 0L) prefs.edit().remove(failuresKey).remove(pausedKey).apply()
        _state.value = State.OK
    }

    /** A run failed with [e]. Returns true when that paused the source. */
    fun failed(e: Throwable): Boolean {
        val n = failures + 1
        val edit = prefs.edit()
        val paused = n >= LIMIT
        if (paused) {
            edit.putLong(pausedKey, now() + DAY_MS).putInt(failuresKey, 0)
            log("$name: $n failures running, paused for a day (last: ${e.javaClass.simpleName}: ${e.message})")
        } else {
            edit.putInt(failuresKey, n)
            log("$name: failed ($n of $LIMIT): ${e.javaClass.simpleName}: ${e.message}")
        }
        edit.commit()
        _state.value = stateNow().let { if (it == State.OK) State.NOT_ANSWERING else it }
        return paused
    }

    /** Turned off and on again, or signed out. */
    fun reset() {
        prefs.edit().remove(failuresKey).remove(pausedKey).apply()
        _state.value = State.OK
    }

    companion object {
        const val LIMIT = 5
        const val FAILURES = "guard_failures"
        const val PAUSED_UNTIL = "guard_paused_until"
        const val DAY_MS = 86_400_000L
    }
}

// ============================================================================ PlayStats.kt

/**
 * What Replay, Rewind and the Replay card count (1.8.1): Prism's own plays, plus the imported sources the listener
 * counts ("Count history from"). With none of them, [PrismPlays] asks exactly what Replay always asked, so its numbers
 * can't change; with some, [CountedPlays] asks the same questions of [com.prism.music.data.db.CountedPlay].
 */
interface PlayStats {
    /** The imported sources counted besides Prism's own plays (empty: Prism only). */
    val sources: List<ImportSource>

    suspend fun totalMs(from: Long, to: Long): Long
    suspend fun count(from: Long, to: Long): Int
    suspend fun topSongs(from: Long, to: Long, limit: Int): List<SongPlays>
    suspend fun topArtists(from: Long, to: Long, limit: Int): List<ArtistPlays>
    suspend fun monthly(from: Long, to: Long): List<MonthTotal>
    /**
     * Time listened in each hour of each weekday of the listener's own time zone, for the clock. "Own" is the device's
     * current zone and its DST rules, applied to each play as it was then ([LocalClock]); the same for the two below.
     */
    suspend fun byHour(from: Long, to: Long): List<HourTotal>
    /** Time listened on each day (local date), for the calendar; days with nothing are left out. */
    suspend fun byDay(from: Long, to: Long): List<DayTotal>
    /** The most played songs in one hour of the day (0..23, local) within the period, for "tap an hour". */
    suspend fun topSongsInHour(from: Long, to: Long, hour: Int, limit: Int): List<SongPlays>
    suspend fun activeDays(from: Long, to: Long): Int
    suspend fun firstEvent(): Long?
    suspend fun events(from: Long, to: Long): List<PlayEventEntity>
    suspend fun songCount(from: Long, to: Long): Int
    /**
     * How many times [songId] was played up to [to]: the milestones' cheap check after a play (1.8.5). Both real
     * implementations ask SQLite; this fallback (for test fakes) counts [events].
     */
    suspend fun playsOf(songId: String, to: Long): Int = events(0, to).count { it.songId == songId }
    suspend fun artistCount(from: Long, to: Long): Int
    suspend fun newArtists(from: Long, to: Long): List<ArtistPlays>
    suspend fun topAlbums(from: Long, to: Long, limit: Int): List<AlbumPlays>
    suspend fun firstPlay(from: Long, to: Long): FirstPlay?
    suspend fun bySource(from: Long, to: Long): List<SourcePlays>
    suspend fun recognizedIn(from: Long, to: Long): Int
    suspend fun blendsIn(from: Long, to: Long): Int
    suspend fun releasesFoundIn(from: Long, to: Long): Int
}

/** Prism's own plays only: [PlayEventDao] itself, call for call. */
class PrismPlays(private val d: PlayEventDao) : PlayStats {
    override val sources: List<ImportSource> get() = emptyList()
    override suspend fun totalMs(from: Long, to: Long) = d.totalMs(from, to)
    override suspend fun count(from: Long, to: Long) = d.count(from, to)
    override suspend fun topSongs(from: Long, to: Long, limit: Int) = d.topSongs(from, to, limit)
    override suspend fun topArtists(from: Long, to: Long, limit: Int) = d.topArtists(from, to, limit)
    override suspend fun monthly(from: Long, to: Long) = d.monthly(from, to)
    override suspend fun byHour(from: Long, to: Long) = d.clockHours(LocalClock.hours(LocalClock.PRISM, null, from, to))
    override suspend fun byDay(from: Long, to: Long) = d.clockDays(LocalClock.days(LocalClock.PRISM, null, from, to))
    override suspend fun topSongsInHour(from: Long, to: Long, hour: Int, limit: Int) =
        d.clockSongs(LocalClock.songs(LocalClock.PRISM, null, from, to, hour, limit))
    override suspend fun activeDays(from: Long, to: Long) = d.activeDays(from, to)
    override suspend fun firstEvent() = d.firstEvent()
    override suspend fun events(from: Long, to: Long) = d.events(from, to)
    override suspend fun songCount(from: Long, to: Long) = d.songCount(from, to)
    override suspend fun playsOf(songId: String, to: Long) = d.playsOf(songId, to)
    override suspend fun artistCount(from: Long, to: Long) = d.artistCount(from, to)
    override suspend fun newArtists(from: Long, to: Long) = d.newArtists(from, to)
    override suspend fun topAlbums(from: Long, to: Long, limit: Int) = d.topAlbums(from, to, limit)
    override suspend fun firstPlay(from: Long, to: Long) = d.firstPlay(from, to)
    override suspend fun bySource(from: Long, to: Long) = d.bySource(from, to)
    override suspend fun recognizedIn(from: Long, to: Long) = d.recognizedIn(from, to)
    override suspend fun blendsIn(from: Long, to: Long) = d.blendsIn(from, to)
    override suspend fun releasesFoundIn(from: Long, to: Long) = d.releasesFoundIn(from, to)
}

/** Prism's plays and the imported [sources]. */
class CountedPlays(override val sources: List<ImportSource>, private val d: CountedPlayDao, private val prism: PlayEventDao) : PlayStats {
    private val o = listOf(PRISM) + sources.map { it.key }
    override suspend fun totalMs(from: Long, to: Long) = d.totalMs(o, from, to)
    override suspend fun count(from: Long, to: Long) = d.count(o, from, to)
    override suspend fun topSongs(from: Long, to: Long, limit: Int) = d.topSongs(o, from, to, limit)
    override suspend fun topArtists(from: Long, to: Long, limit: Int) = d.topArtists(o, from, to, limit)
    override suspend fun monthly(from: Long, to: Long) = d.monthly(o, from, to)
    override suspend fun byHour(from: Long, to: Long) = d.clockHours(LocalClock.hours(LocalClock.COUNTED, o, from, to))
    override suspend fun byDay(from: Long, to: Long) = d.clockDays(LocalClock.days(LocalClock.COUNTED, o, from, to))
    override suspend fun topSongsInHour(from: Long, to: Long, hour: Int, limit: Int) =
        d.clockSongs(LocalClock.songs(LocalClock.COUNTED, o, from, to, hour, limit))
    override suspend fun activeDays(from: Long, to: Long) = d.activeDays(o, from, to)
    override suspend fun firstEvent() = d.firstEvent(o)
    override suspend fun events(from: Long, to: Long) = d.events(o, from, to)
    override suspend fun songCount(from: Long, to: Long) = d.songCount(o, from, to)
    override suspend fun playsOf(songId: String, to: Long) = d.playsOf(o, songId, to)
    override suspend fun artistCount(from: Long, to: Long) = d.artistCount(o, from, to)
    override suspend fun newArtists(from: Long, to: Long) = d.newArtists(o, from, to)
    override suspend fun topAlbums(from: Long, to: Long, limit: Int) = d.topAlbums(o, from, to, limit)
    override suspend fun firstPlay(from: Long, to: Long) = d.firstPlay(o, from, to)
    override suspend fun bySource(from: Long, to: Long) = d.bySource(o, from, to)
    // Not plays: Prism's own, whatever's counted.
    override suspend fun recognizedIn(from: Long, to: Long) = prism.recognizedIn(from, to)
    override suspend fun blendsIn(from: Long, to: Long) = prism.blendsIn(from, to)
    override suspend fun releasesFoundIn(from: Long, to: Long) = prism.releasesFoundIn(from, to)

    companion object { const val PRISM = "prism" }
}

/**
 * The listening clock's and calendar's SQL (1.8.5): plays grouped by local weekday, hour and date in SQLite, in the
 * device's current time zone ([ZoneId.systemDefault], read on every call) with its daylight saving and history rules,
 * each play placed by the offset in force when it was played (a play at 02:30 before the autumn change and one at 02:30
 * after it are both 02:30).
 *
 * Not strftime's 'localtime': that follows the C library's zone (bionic's on a phone, the computer's own under
 * Robolectric, where no test can set it), not Java's, which the rest of Replay uses ([com.prism.music.data.ReplayStats.habits]).
 * Instead each timestamp gets its offset from a CASE over the zone's offset changes within the period, newest first, so
 * most plays stop at the first test. Changes more than a year from now aren't listed: a play that far ahead keeps the
 * offset before them.
 */
internal object LocalClock {
    const val PRISM = "play_events"
    const val COUNTED = "counted_plays"
    private const val YEAR_MS = 366L * 86_400_000L

    /** The offset in seconds to add to `timestamp / 1000` for local time: a number, or a CASE on `timestamp`. */
    fun shift(zone: ZoneId, from: Long, to: Long, now: Long = System.currentTimeMillis()): String {
        val rules = zone.rules
        val lo = Instant.ofEpochMilli(from.coerceAtLeast(0))
        val hi = to.coerceAtMost(now + YEAR_MS)
        val first = rules.getOffset(lo).totalSeconds
        val changes = ArrayList<Pair<Long, Int>>()
        var t = rules.nextTransition(lo)
        while (t != null && t.instant.toEpochMilli() <= hi) {
            changes += t.instant.toEpochMilli() to t.offsetAfter.totalSeconds
            t = rules.nextTransition(t.instant)
        }
        if (changes.isEmpty()) return "$first"
        return changes.asReversed().joinToString(" ", prefix = "CASE ", postfix = " ELSE $first END") { (at, s) -> "WHEN timestamp >= $at THEN $s" }
    }

    /** The plays of [table] (origins [o] of `counted_plays`) between two times, with `t`, their local time in epoch seconds. */
    private fun plays(table: String, o: List<String>?, from: Long, to: Long, zone: ZoneId, cols: String, songsOnly: Boolean = false): Pair<String, List<Any>> {
        val origin = o?.let { "origin IN (${it.joinToString(",") { "?" }}) AND " }.orEmpty()
        val songs = if (songsOnly) " AND songId IS NOT NULL" else ""
        return "(SELECT $cols, timestamp / 1000 + (${shift(zone, from, to)}) AS t FROM $table WHERE ${origin}timestamp BETWEEN ? AND ?$songs)" to
            (o.orEmpty() + listOf(from, to))
    }

    fun hours(table: String, o: List<String>?, from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault()): SupportSQLiteQuery {
        val (src, args) = plays(table, o, from, to, zone, "playedMs")
        return SimpleSQLiteQuery(
            """SELECT (CAST(strftime('%w', t, 'unixepoch') AS INTEGER) + 6) % 7 AS weekday, CAST(strftime('%H', t, 'unixepoch') AS INTEGER) AS hour,
               SUM(playedMs) AS ms, COUNT(*) AS plays FROM $src GROUP BY weekday, hour ORDER BY weekday, hour""",
            args.toTypedArray(),
        )
    }

    fun days(table: String, o: List<String>?, from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault()): SupportSQLiteQuery {
        val (src, args) = plays(table, o, from, to, zone, "playedMs")
        return SimpleSQLiteQuery(
            "SELECT strftime('%Y-%m-%d', t, 'unixepoch') AS day, SUM(playedMs) AS ms, COUNT(*) AS plays FROM $src GROUP BY day ORDER BY day",
            args.toTypedArray(),
        )
    }

    /** As [PlayEventDao.topSongs] asks, for the plays in local [hour]; imported plays not matched to a song can't be listed. */
    fun songs(table: String, o: List<String>?, from: Long, to: Long, hour: Int, limit: Int, zone: ZoneId = ZoneId.systemDefault()): SupportSQLiteQuery {
        val (src, args) = plays(table, o, from, to, zone, "songId, playedMs", songsOnly = true)
        return SimpleSQLiteQuery(
            """SELECT e.songId AS songId, COUNT(*) AS plays, SUM(e.playedMs) AS ms, s.title AS title,
               s.artistName AS artistName, s.thumbnail AS thumbnail, s.albumTitle AS albumTitle,
               s.durationSec AS durationSec, s.artistId AS artistId, s.primaryArtist AS primaryArtist
               FROM $src e JOIN songs s ON s.id = e.songId
               WHERE CAST(strftime('%H', e.t, 'unixepoch') AS INTEGER) = ?
               GROUP BY e.songId ORDER BY ms DESC, plays DESC LIMIT ?""",
            (args + listOf(hour, limit)).toTypedArray(),
        )
    }
}

/**
 * What the mixes, radio and Quick picks learn from (1.8.1): Prism's own plays, and the imported ones once they're
 * matched to songs, when "Imported plays shape your mixes" is on. One seam: every recommendation reads plays here.
 */
class TasteHistory(
    private val prism: PlayEventDao,
    private val counted: CountedPlayDao,
    /** More to learn from that isn't plays (Spotify's top songs and artists, 1.8.1); null when there's none. */
    private val boost: () -> TasteBoost? = { null },
    private val imported: () -> List<ImportSource>,
) {
    private fun origins(): List<String>? = imported().takeIf { it.isNotEmpty() }?.let { listOf(CountedPlays.PRISM) + it.map { s -> s.key } }

    suspend fun tasteEventsSince(since: Long): List<PlayEventEntity> =
        origins()?.let { counted.tasteEventsSince(it, since) } ?: prism.tasteEventsSince(since)

    suspend fun tasteTopSongs(from: Long, to: Long, limit: Int): List<SongPlays> {
        val plays = origins()?.let { counted.tasteTopSongs(it, from, to, limit) } ?: prism.tasteTopSongs(from, to, limit)
        val more = boost()?.let { b -> runCatching { b.songs() }.getOrNull() }.orEmpty()
        return if (more.isEmpty()) plays else TasteBoost.mergeSongs(plays, more, limit)
    }

    suspend fun tasteTopArtists(from: Long, to: Long, limit: Int): List<ArtistPlays> {
        val plays = origins()?.let { counted.tasteTopArtists(it, from, to, limit) } ?: prism.tasteTopArtists(from, to, limit)
        val more = boost()?.let { b -> runCatching { b.artists() }.getOrNull() }.orEmpty()
        return if (more.isEmpty()) plays else TasteBoost.mergeArtists(plays, more, limit)
    }

    /** Changes whenever there are new plays to learn from (a snapshot's "anything new?" check). */
    suspend fun changeCount(now: Long): Int =
        prism.count(0, now) + (origins()?.let { o -> counted.matchedCount(o.drop(1), 0, now) } ?: 0) + (boost()?.version() ?: 0)
}

/**
 * Songs and artists the listener is into by another app's measure (Spotify's top items), counted as if they had been
 * played: added to the plays' own numbers, so a song both played here and in Spotify's top climbs, and one only in
 * the top joins the list.
 */
interface TasteBoost {
    suspend fun songs(): List<SongPlays>
    suspend fun artists(): List<ArtistPlays>
    /** Changes when what it says does. */
    fun version(): Int

    companion object {
        fun mergeSongs(plays: List<SongPlays>, more: List<SongPlays>, limit: Int): List<SongPlays> {
            val byId = LinkedHashMap<String, SongPlays>()
            plays.forEach { byId[it.songId] = it }
            more.forEach { m -> byId[m.songId] = byId[m.songId]?.let { it.copy(plays = it.plays + m.plays, ms = it.ms + m.ms) } ?: m }
            return byId.values.sortedWith(compareByDescending<SongPlays> { it.ms }.thenByDescending { it.plays }).take(limit)
        }

        fun mergeArtists(plays: List<ArtistPlays>, more: List<ArtistPlays>, limit: Int): List<ArtistPlays> {
            fun k(a: ArtistPlays) = ImportKeys.norm(a.artistName)
            val byName = LinkedHashMap<String, ArtistPlays>()
            plays.forEach { byName[k(it)] = it }
            more.forEach { m ->
                val key = k(m)
                byName[key] = byName[key]?.let { it.copy(plays = it.plays + m.plays, ms = it.ms + m.ms, thumbnail = it.thumbnail ?: m.thumbnail) } ?: m
            }
            return byName.values.sortedByDescending { it.ms }.take(limit)
        }
    }
}

// ============================================================================ SpotifyExport.kt

/**
 * Spotify's data download (1.8.1), from its Privacy page: "Account data" (a year of plays, the library, playlists) or
 * "Extended streaming history" (every play since the account began). Read as a zip, or the files taken out of it:
 *
 * - Extended history, `Streaming_History_Audio_*.json` (older: `endsong_*.json`): `ts` (when the play ended, UTC),
 *   `ms_played`, `master_metadata_track_name`, `master_metadata_album_artist_name`, `master_metadata_album_album_name`,
 *   `spotify_track_uri`, `reason_start`, `reason_end`, `skipped`… Podcast and audiobook plays have no track: left out.
 * - Account data's history, `StreamingHistory_music_*.json` (older: `StreamingHistory*.json`): `endTime`
 *   ("2023-01-04 21:15", UTC), `artistName`, `trackName`, `msPlayed`. Podcasts' own files are left out.
 * - `YourLibrary.json`: `tracks` (Liked Songs), `albums`, `artists` (followed).
 * - `Playlist*.json`: `playlists` [{name, items: [{track: {trackName, artistName, albumName, trackUri}}]}] (some
 *   downloads also give a playlist's `uri`).
 *
 * Where a download holds both histories, the extended one is the whole story and the account data's (the same plays
 * again, to the minute) is passed over: [Options.accountHistory].
 */
object SpotifyExport {
    data class Options(val history: Boolean = true, val accountHistory: Boolean = true, val library: Boolean = true)

    data class Result(val library: ParsedLibrary, val kinds: Set<FileKind>, val skippedFiles: Int)

    fun kindOf(file: String): FileKind? {
        val n = file.substringAfterLast('/').lowercase()
        if (!n.endsWith(".json")) return null
        return when {
            n.startsWith("streaming_history_audio") || n.startsWith("endsong") -> FileKind.SPOTIFY_EXTENDED
            n.startsWith("streaminghistory_music") -> FileKind.SPOTIFY_ACCOUNT
            // Podcasts and video histories aren't music.
            n.startsWith("streaminghistory_podcast") || n.startsWith("streaming_history_video") -> null
            n.startsWith("streaminghistory") -> FileKind.SPOTIFY_ACCOUNT
            n == "yourlibrary.json" -> FileKind.SPOTIFY_LIBRARY
            n.startsWith("playlist") -> FileKind.SPOTIFY_PLAYLISTS
            else -> null
        }
    }

    /** Reads one picked file or zip ([name] is its name), each play to [onPlay]; what's in the library comes back. */
    fun read(name: String, input: InputStream, options: Options = Options(), onPlay: (ParsedPlay) -> Unit): Result {
        var library = ParsedLibrary()
        val kinds = mutableSetOf<FileKind>()
        var skipped = 0
        ImportFiles.forEachFile(name, input) { file, stream ->
            when (val kind = kindOf(file)) {
                FileKind.SPOTIFY_EXTENDED -> { kinds += kind; if (options.history) ImportFiles.arrayItems(stream).forEach { o -> extended(o)?.let(onPlay) } }
                FileKind.SPOTIFY_ACCOUNT -> { kinds += kind; if (options.history && options.accountHistory) ImportFiles.arrayItems(stream).forEach { o -> account(o)?.let(onPlay) } }
                FileKind.SPOTIFY_LIBRARY -> { kinds += kind; if (options.library) library += yourLibrary(ImportFiles.whole(stream) as? JsonObject) }
                FileKind.SPOTIFY_PLAYLISTS -> { kinds += kind; if (options.library) library += playlists(ImportFiles.whole(stream) as? JsonObject) }
                else -> if (file.endsWith(".json", ignoreCase = true)) skipped++
            }
        }
        return Result(library, kinds, skipped)
    }

    /** An extended-history play; null for podcasts, audiobooks and entries without a song. */
    internal fun extended(o: JsonObject): ParsedPlay? {
        val title = o.str("master_metadata_track_name") ?: return null
        val artist = o.str("master_metadata_album_artist_name") ?: return null
        val end = o.str("ts")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
        val ms = (o.long("ms_played") ?: return null).coerceAtLeast(0)
        val reasonEnd = o.str("reason_end")
        return ParsedPlay(
            timestamp = end, playedMs = ms, title = title, artist = artist, album = o.str("master_metadata_album_album_name"),
            sourceId = o.str("spotify_track_uri"),
            skipped = o.bool("skipped") == true || reasonEnd == "fwdbtn",
            // Ran to its end: what it played is the song's whole length.
            fullPlay = reasonEnd == "trackdone",
        )
    }

    private val ACCOUNT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** An account-data play ("endTime" to the minute, UTC). */
    internal fun account(o: JsonObject): ParsedPlay? {
        val title = o.str("trackName") ?: return null
        val artist = o.str("artistName") ?: return null
        val end = o.str("endTime")?.let { t ->
            runCatching { LocalDateTime.parse(t.take(16), ACCOUNT_TIME).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
                ?: runCatching { Instant.parse(t).toEpochMilli() }.getOrNull()
        } ?: return null
        val ms = (o.long("msPlayed") ?: return null).coerceAtLeast(0)
        // "Unknown Track" by "Unknown Artist": a file on the phone Spotify knew nothing about.
        if (title == "Unknown Track" && artist == "Unknown Artist") return null
        return ParsedPlay(timestamp = end, playedMs = ms, title = title, artist = artist)
    }

    internal fun yourLibrary(o: JsonObject?): ParsedLibrary {
        o ?: return ParsedLibrary()
        val tracks = (o["tracks"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { t ->
            val title = t.str("track") ?: return@mapNotNull null
            val artist = t.str("artist") ?: return@mapNotNull null
            LibraryTrack(title, artist, t.str("album"), t.str("uri"))
        }
        val albums = (o["albums"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { a ->
            LibraryAlbum(a.str("album") ?: return@mapNotNull null, a.str("artist") ?: return@mapNotNull null)
        }
        val artists = (o["artists"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") }
        return ParsedLibrary(tracks.distinctBy { it.key }, emptyList(), albums, artists.distinct())
    }

    internal fun playlists(o: JsonObject?): ParsedLibrary {
        val lists = (o?.get("playlists") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { p ->
            val name = p.str("name") ?: return@mapNotNull null
            val tracks = (p["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { item ->
                // Episodes and the phone's own files ("localTrack") aren't songs to find.
                val t = item["track"] as? JsonObject ?: return@mapNotNull null
                LibraryTrack(t.str("trackName") ?: return@mapNotNull null, t.str("artistName") ?: return@mapNotNull null, t.str("albumName"), t.str("trackUri"))
            }
            // Its "uri", when a download has one: a renamed playlist is still the same one.
            LibraryPlaylist(name, tracks, p.str("uri"))
        }
        return ParsedLibrary(playlists = lists)
    }
}

// ============================================================================ TakeoutHistory.kt

/**
 * YouTube Music's history from Google Takeout (1.8.1): `watch-history.json` (YouTube and YouTube Music → history, as
 * JSON), newest first, each entry `header` ("YouTube Music" for its plays, "YouTube" for videos), `title` ("Watched
 * <song>"), `titleUrl` (…watch?v=<id>), `subtitles` [{name: "<Artist> - Topic"}], `time`. Only YouTube Music's count.
 *
 * Takeout says nothing of how long each was heard: a play counts as the song's length, never more than the time to the
 * next play (it's [estimated]: Replay counts it once its song is known, held to the song's length).
 */
object TakeoutHistory {
    /** The longest a play is counted before its song's length is known. */
    const val CAP_MS = 10 * 60_000L

    /** "Watched X" in the languages Takeout writes it in. */
    private val WATCHED = listOf(
        "Watched ", "Has visto ", "Viste ", "Visto ", "Vous avez regardé ", "A regardé ", "Angesehen: ", "Hai guardato ", "Assistiu a ", "Assistiu ",
        "Bekeken: ", "Obejrzano: ", "Просмотрено: ", "Вы посмотрели ", "İzlendi: ", "Đã xem ", "Menonton ", "Ditonton ",
    )

    fun isHistoryFile(file: String): Boolean = file.substringAfterLast('/').lowercase().let { it.endsWith(".json") && (it.startsWith("watch-history") || it.startsWith("watch history")) }

    /**
     * Reads a picked history file, or a Takeout zip holding one. False when there was none in it. Takeout names the file
     * in the account's language (#375: `historial-de-reproducciones.json`), so any JSON in it is read, and it counts by
     * what's inside: [entry] only takes YouTube Music plays of a video, with their time. Searches, subscriptions and the
     * rest give none. The English name counts as a history even with no music in it, as it always has.
     */
    fun read(name: String, input: InputStream, onEntry: () -> Unit = {}, onPlay: (ParsedPlay) -> Unit): Boolean {
        var found = false
        // A Takeout with My Activity in it too lists the same plays there: each counts once, whichever file it's in.
        val seen = HashSet<Long>()
        ImportFiles.forEachFile(name, input) { file, stream ->
            if (!file.endsWith(".json", ignoreCase = true)) return@forEachFile
            if (isHistoryFile(file)) found = true
            var later: Long? = null
            ImportFiles.arrayItems(stream).forEach { o ->
                // Every history entry read, music or not: a history with no YouTube Music plays in it says how many it read.
                if (o.str("header") != null) onEntry()
                val p = entry(o, later) ?: return@forEach
                found = true
                // Newest first: this play's "next" is the one read before it (out of order: no gap known).
                if (later == null || p.timestamp <= later!!) later = p.timestamp
                if (seen.add(p.timestamp * 31 + p.sourceId.hashCode())) onPlay(p)
            }
        }
        return found
    }

    /** One entry, [laterAt] the next play's time; null for anything that isn't a YouTube Music play of a known video. */
    internal fun entry(o: JsonObject, laterAt: Long?): ParsedPlay? {
        val url = o.str("titleUrl") ?: return null
        // Takeout heads some YouTube Music plays "YouTube": their link to music.youtube.com tells them apart from videos.
        val header = o.str("header")
        if (header != "YouTube Music" && !(header == "YouTube" && MUSIC_URL.containsMatchIn(url))) return null
        val id = videoId(url) ?: return null
        val at = o.str("time")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
        val raw = o.str("title") ?: return null
        val title = WATCHED.firstOrNull { raw.startsWith(it) }?.let { raw.removePrefix(it) } ?: raw
        // An ad YouTube played ("From Google Ads") isn't a song.
        if ((o["details"] as? JsonArray)?.any { (it as? JsonObject)?.str("name")?.contains("Ads", ignoreCase = true) == true } == true) return null
        val channel = ((o["subtitles"] as? JsonArray)?.firstOrNull() as? JsonObject)?.str("name").orEmpty()
        val artist = channel.removeSuffix(" - Topic").removeSuffix("VEVO").trim()
        val gap = laterAt?.let { it - at }?.takeIf { it > 0 }
        return ParsedPlay(
            timestamp = at, playedMs = gap?.coerceAtMost(CAP_MS) ?: CAP_MS, title = title, artist = artist,
            sourceId = id, youtubeId = id, estimated = true,
        )
    }

    private val ID = Regex("[?&]v=([A-Za-z0-9_-]{11})")
    private val MUSIC_URL = Regex("^https?://music\\.youtube\\.com/", RegexOption.IGNORE_CASE)

    fun videoId(url: String): String? = ID.find(url)?.groupValues?.get(1)
}

// ============================================================================ TrackMatcher.kt

/** A song from another app to find on YouTube Music. Lengths in ms, 0 when the source doesn't say. */
data class TrackToMatch(
    val title: String,
    val artist: String,
    val album: String? = null,
    /** The song's exact length (a Spotify play that ran to its end). */
    val durationMs: Long = 0,
    /** The longest play of it: the song is at least this long. */
    val atLeastMs: Long = 0,
    /** Its ISRC, when the source knows it (none of today's files: kept for Spotify's own data later). */
    val isrc: String? = null,
    /** The YouTube video the source itself names (Google Takeout). */
    val youtubeId: String? = null,
)

data class MatchResult(val status: MatchStatus, val song: Song?, val candidates: List<Song>)

/**
 * Finds a song from another app on YouTube Music (1.8.1). How sure it is decides what happens: a sure match counts
 * at once, an unsure one waits in "Needs a look" for the listener to pick, nothing found is tried again in a week.
 *
 * 1. The ISRC, when known, is searched first: what it finds with the right title and artist is the recording.
 * 2. Else "title artist" in YouTube Music's song search (its own ranking, which Prism's search reads too), each result
 *    held to the track: the same artist, the same title (brackets and "feat." aside), no knock-off the track isn't
 *    (karaoke, cover, sped up…), not shorter than its longest play.
 * 3. The length decides: within [SURE_MS] → sure; within [LOOK_MS] → needs a look; further, or a different version word
 *    (live, acoustic, remix, demo…) → needs a look. Without a length, the first result that fits every rule is sure.
 *    A remaster of the same length (within [REMASTER_MS]) is the same recording: sure.
 */
class TrackMatcher(private val search: suspend (String) -> List<Song>) {
    suspend fun match(t: TrackToMatch): MatchResult {
        t.isrc?.takeIf { it.isNotBlank() }?.let { isrc ->
            val r = judge(t, runCatching { search(isrc) }.getOrDefault(emptyList()))
            if (r.status == MatchStatus.SURE) return r
        }
        val found = search(queryFor(t))
        if (t.youtubeId != null) return byId(t, found)
        val r = judge(t, found)
        // A title with words in brackets YouTube writes otherwise: once more with the title alone.
        if (r.status == MatchStatus.NONE && ImportKeys.core(t.title) != ImportKeys.norm(t.title)) {
            val again = judge(t, runCatching { search(plainQuery(t)) }.getOrDefault(emptyList()))
            if (again.status != MatchStatus.NONE) return again
        }
        return r
    }

    companion object {
        const val SURE_MS = 3_000L
        const val LOOK_MS = 10_000L
        const val REMASTER_MS = 2_000L

        private val FEAT = Regex("\\s*[(\\[](?:feat|ft|featuring|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)

        fun queryFor(t: TrackToMatch) = "${t.title.replace(FEAT, "").trim()} ${ImportKeys.mainArtist(t.artist)}".trim()
        /** The second try, when the first finds nothing: the title without its brackets. */
        fun plainQuery(t: TrackToMatch) = "${ImportKeys.core(t.title)} ${ImportKeys.norm(ImportKeys.mainArtist(t.artist))}".trim()

        /** Takeout names the video itself: that's the song, with what search knows of it when it's among the results. */
        fun byId(t: TrackToMatch, found: List<Song>): MatchResult {
            val id = t.youtubeId ?: return MatchResult(MatchStatus.NONE, null, emptyList())
            val known = found.firstOrNull { it.id == id }
            val song = known ?: Song(id, t.title, listOfNotNull(t.artist.takeIf { it.isNotBlank() }?.let { ArtistRef(it) }), durationSec = 0)
            return MatchResult(MatchStatus.SURE, song, listOf(song))
        }

        private fun artistKey(name: String) = ImportKeys.norm(name).removePrefix("the ").replace(" ", "")

        private fun sameArtist(track: Set<String>, song: Song): Boolean = song.artists.any { a ->
            val k = artistKey(a.name)
            k.isNotEmpty() && (k in track || track.any { x -> x.length >= 4 && k.length >= 4 && (k.contains(x) || x.contains(k)) })
        }

        /** 0..1: how alike two core titles are (word overlap; one inside the other for titles without spaces). */
        internal fun likeness(a: String, b: String): Double {
            if (a == b) return 1.0
            if (a.isEmpty() || b.isEmpty()) return 0.0
            val wa = a.split(" ").toSet(); val wb = b.split(" ").toSet()
            val words = wa.intersect(wb).size.toDouble() / wa.union(wb).size
            val inside = if (a.contains(b) || b.contains(a)) minOf(a.length, b.length).toDouble() / maxOf(a.length, b.length) else 0.0
            return maxOf(words, inside)
        }

        private class Scored(
            val song: Song, val rank: Int, val artistOk: Boolean, val titleOk: Boolean, val titleNear: Boolean,
            val marksSame: Boolean, val onlyRemaster: Boolean, val knockoff: Boolean, val delta: Long?, val tooShort: Boolean,
            /** Words in its brackets the track's title hasn't ("Jai Ho! (You Are My Destiny)"): maybe another song. */
            val extraNotes: Boolean,
        )

        /** Judges [candidates] (YouTube's order) against [t]. */
        fun judge(t: TrackToMatch, candidates: List<Song>): MatchResult {
            val tCore = ImportKeys.core(t.title)
            val tMarks = ImportKeys.versionMarks(t.title)
            val tArtists = (ImportKeys.artists(t.artist) + t.artist).map(::artistKey).filter { it.isNotEmpty() }.toSet()
            val scored = candidates.filter { !it.isLive && !it.isEpisode && !it.isUpload }.distinctBy { it.id }.mapIndexed { i, s ->
                val cCore = ImportKeys.core(s.title)
                val cMarks = ImportKeys.versionMarks(s.title)
                val ms = s.durationSec * 1000L
                Scored(
                    song = s, rank = i, artistOk = sameArtist(tArtists, s), titleOk = cCore == tCore,
                    titleNear = likeness(cCore, tCore) >= 0.6,
                    // Remasters of different years are different masters (Hey Jude's 2009 and 2015).
                    marksSame = cMarks == tMarks && sameRemasterYear(s.title, t.title),
                    onlyRemaster = (cMarks - "remaster") == (tMarks - "remaster") && sameRemasterYear(s.title, t.title),
                    knockoff = (cMarks - tMarks).any { it in ImportKeys.KNOCKOFFS },
                    delta = if (t.durationMs > 0 && ms > 0) abs(ms - t.durationMs) else null,
                    tooShort = t.atLeastMs > 0 && ms > 0 && ms < t.atLeastMs - SURE_MS,
                    extraNotes = extraNotes(s.title, t.title),
                )
            }
            val fits = scored.filter { it.artistOk && it.titleNear && !it.knockoff && !it.tooShort }
            fun review(first: Scored?) = MatchResult(MatchStatus.REVIEW, first?.song, top3(first, fits.ifEmpty { scored }))
            val exact = fits.filter { it.titleOk && !it.song.isVideo && (it.marksSame || it.onlyRemaster) }
            if (exact.isNotEmpty()) {
                if (t.durationMs > 0) {
                    val timed = exact.filter { it.delta != null }
                    val closest = timed.minWithOrNull(compareBy<Scored> { it.delta }.thenBy { if (it.marksSame) 0 else 1 }.thenBy { if (it.song.explicit) 0 else 1 }.thenBy { it.rank })
                    if (closest != null) {
                        val d = closest.delta!!
                        val sure = if (closest.marksSame) d <= SURE_MS else d <= REMASTER_MS
                        return if (sure) MatchResult(MatchStatus.SURE, closest.song, top3(closest, fits)) else review(closest)
                    }
                }
                // No length to hold it to: the first that fits every rule, in YouTube's order (the explicit one when
                // YouTube lists both versions next to each other: Spotify plays the explicit one unless told not to).
                // Without a length, a title with more in its brackets than the track's (a subtitle, another song's
                // name) isn't sure either.
                val plain = exact.filter { it.marksSame && !it.extraNotes }
                if (plain.isNotEmpty()) {
                    val first = plain.first()
                    val explicitTwin = plain.firstOrNull { it.song.explicit && it.rank <= first.rank + 2 && it.delta == first.delta }
                    val pick = if (!first.song.explicit && explicitTwin != null) explicitTwin else first
                    return MatchResult(MatchStatus.SURE, pick.song, top3(pick, fits))
                }
                return review(exact.first())
            }
            if (fits.isNotEmpty()) {
                val best = fits.sortedWith(compareBy<Scored> { if (it.titleOk) 0 else 1 }.thenBy { if (it.marksSame) 0 else 1 }.thenBy { it.delta ?: Long.MAX_VALUE }.thenBy { it.rank }).first()
                return review(best)
            }
            // The right title by another name for the artist ("Ye" for Kanye West, a name in another script).
            val namedOtherwise = scored.firstOrNull { it.titleOk && !it.knockoff && !it.tooShort && it.marksSame && !it.song.isVideo }
            if (namedOtherwise != null) return MatchResult(MatchStatus.REVIEW, namedOtherwise.song, top3(namedOtherwise, scored))
            return MatchResult(MatchStatus.NONE, null, emptyList())
        }

        private val YEAR = Regex("\\b(19|20)\\d\\d\\b")

        /** Both name the year of their remaster and the years differ: false. */
        internal fun sameRemasterYear(a: String, b: String): Boolean {
            fun year(s: String) = s.takeIf { ImportKeys.versionMarks(it).contains("remaster") }
                ?.let { Regex("[(\\[][^)\\]]*[)\\]]|\\s+[-–—]\\s+.*$").findAll(it).joinToString(" ") { m -> m.value } }
                ?.let { YEAR.find(it)?.value }
            val ya = year(a) ?: return true
            val yb = year(b) ?: return true
            return ya == yb
        }

        /** Notes that only say what a recording is (or where it's from): they don't make it another song. */
        private val NOTE_WORDS = setOf(
            "version", "edition", "remaster", "remastered", "original", "album", "single", "explicit", "clean", "mono", "stereo",
            "deluxe", "bonus", "track", "edit", "radio", "mix", "live", "acoustic", "remix", "demo", "instrumental", "taylors", "from", "the", "vault",
        )

        /** [candidate]'s brackets hold words that are neither in [track]'s title nor only notes ("feat. …", "From …", years). */
        internal fun extraNotes(candidate: String, track: String): Boolean {
            val trackWords = ImportKeys.norm(track).split(" ").toSet()
            return Regex("[(\\[]([^)\\]]*)[)\\]]").findAll(candidate).map { ImportKeys.norm(it.groupValues[1]) }
                .filterNot { it.startsWith("feat ") || it.startsWith("ft ") || it.startsWith("featuring ") || it.startsWith("with ") || it.startsWith("from ") }
                .any { note -> note.split(" ").any { w -> w.isNotEmpty() && w !in trackWords && w !in NOTE_WORDS && !w.all(Char::isDigit) } }
        }

        private fun top3(first: Scored?, rest: List<Scored>): List<Song> =
            (listOfNotNull(first) + rest.filter { it !== first }).map { it.song }.distinctBy { it.id }.take(3)
    }
}

// ============================================================================ YouTubeLiveWorker.kt

/**
 * YouTube Music (live)'s job (1.8.1): every few hours, on any network, one read of the History page ([YouTubeLive]).
 * Only while signed in and turned on: otherwise it cancels itself, and nothing is asked.
 */
class YouTubeLiveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val prefs = applicationContext.getSharedPreferences(YouTubeLive.PREFS, Context.MODE_PRIVATE)
        if (!c.settings.current.isLoggedIn || !YouTubeLive.isOn(prefs)) { cancel(applicationContext); return Result.success() }
        c.imports.runYouTubeLive()
        return Result.success()
    }

    /** The app's [YouTubeLive.Jobs]. */
    class Jobs(private val context: Context) : YouTubeLive.Jobs {
        override fun schedule() = schedule(context)
        override fun cancel() = cancel(context)
    }

    companion object {
        private const val NAME = "youtube_live"
        const val HOURS = 3L

        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<YouTubeLiveWorker>(HOURS, TimeUnit.HOURS).setConstraints(constraints).build(),
            )
        }

        fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(NAME) }

        fun workName() = NAME
    }
}
