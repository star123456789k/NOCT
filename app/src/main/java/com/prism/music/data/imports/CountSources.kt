package com.prism.music.data.imports

import android.content.Context
import android.content.SharedPreferences
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.Notifications
import com.prism.music.data.db.ImportMatchEntity
import com.prism.music.data.db.ImportSummary
import com.prism.music.data.db.ImportedPlayEntity
import com.prism.music.data.db.PrismDatabase
import com.prism.music.data.db.toEntity
import com.prism.music.data.innertube.SearchRank
import com.prism.music.data.model.Song
import com.prism.music.tr
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.longOrNull

/**
 * "Count history from" (1.8.1, the owner's request): every source listed, so the list is never empty at first. Prism's
 * own plays always count; a source with plays here, or a live one turned on, has its switch; the others are shown
 * greyed with the way to bring them in (or turn them on), and are never counted.
 */
object CountSources {
    enum class State {
        /** Has plays here, or (a live one) is turned on: the listener's switch. */
        COUNTABLE,
        /** Nothing brought in yet (a live one: off): greyed, with "Bring it in" or "Turn on". */
        MISSING,
    }

    data class Row(val source: ImportSource, val state: State, val plays: Int, val counted: Boolean)

    /** Every source in the page's order (Spotify, YouTube Music, Last.fm, then the live ones). */
    fun rows(summaries: List<ImportSummary>, liveOn: Set<ImportSource>, counted: Set<ImportSource>): List<Row> {
        val plays = summaries.associate { it.origin to it.plays }
        return ImportSource.entries.map { s ->
            val n = plays[s.key] ?: 0
            val state = if (n > 0 || (s.isLive && s in liveOn)) State.COUNTABLE else State.MISSING
            Row(s, state, n, counted = state == State.COUNTABLE && s in counted)
        }
    }
}

// ============================================================================ HistoryImporter.kt

/**
 * Stores imported plays (1.8.1): a [Session] takes plays as a file is read, a few thousand at a time into the database,
 * and keeps one entry per song for matching. Takeout and Last.fm plays that are really Prism's own (Prism reports its
 * plays to YouTube's history, and scrobbles them) are left out. Matching's answers come back through [applyMatch].
 *
 * A newer download of the same source adds only what's new ([ImportedIndex]): a play already brought in by an earlier
 * import is passed over, and only songs never seen before are lined up for matching.
 */
class HistoryImporter(private val db: PrismDatabase) {
    /**
     * [songs]: the songs of the plays stored (or upgraded) now; [upgraded]: account-data plays an extended download's
     * same plays took the place of (counted in [alreadyThere]); [library]: what the download's library added
     * ([HistoryImports.bring] fills it in).
     */
    data class Stats(
        val read: Int, val stored: Int, val alreadyThere: Int, val prismsOwn: Int, val songs: Int, val newSongs: Int,
        val upgraded: Int = 0, val library: LibraryNews = LibraryNews(),
    )

    /** What a download holds that isn't here yet ([HistoryImports.preview]); counted, nothing stored. */
    data class Novelty(val plays: Int, val firstAt: Long?, val lastAt: Long?, val prismsOwn: Int)

    /** Counts what of a download is new, as a [Session] of [source] would store it (nothing is written). */
    suspend fun novelty(source: ImportSource): NoveltyCounter = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        NoveltyCounter(ImportedIndex.of(db, source), if (source != ImportSource.SPOTIFY) PrismIndex.of(db) else null)
    }

    class NoveltyCounter internal constructor(private val stored: ImportedIndex, private val prism: PrismIndex?) {
        private var plays = 0
        private var dropped = 0
        private var first = Long.MAX_VALUE
        private var last = Long.MIN_VALUE

        /** One play read from the download (the readers call back plainly). */
        fun add(p: ParsedPlay) {
            val key = ImportKeys.songKey(p.title, p.artist)
            if (prism != null && prism.absorbs(p, key)) { dropped++; return }
            if (stored.absorb(p, key, upgrades = false) != ImportedIndex.Hit.New) return
            plays++
            if (p.timestamp < first) first = p.timestamp
            if (p.timestamp > last) last = p.timestamp
        }

        fun result() = Novelty(plays, first.takeIf { plays > 0 }, last.takeIf { plays > 0 }, dropped)
    }

    private class Seed(val title: String, val artist: String, val album: String?, val sourceId: String?, val youtubeId: String?) {
        var full = 0L
        var longest = 0L
    }

    fun session(source: ImportSource): Session = Session(source)

    inner class Session internal constructor(private val source: ImportSource) {
        private val buffer = ArrayList<ImportedPlayEntity>(BATCH)
        private val seeds = HashMap<String, Seed>()
        /** Songs seen since their match lines were last written ([writeSeeds]). */
        private val unwritten = HashSet<String>()
        private var prism: PrismIndex? = null
        private var earlier: ImportedIndex? = null
        private val upgrades = ArrayList<Pair<Long, ParsedPlay>>()
        private var read = 0
        private var stored = 0
        private var dropped = 0
        private var upgraded = 0
        private var fresh = 0

        /** One play read from the file. */
        suspend fun add(p: ParsedPlay) {
            read++
            val key = ImportKeys.songKey(p.title, p.artist)
            // Prism's plays go to YouTube's history and Last.fm, never to Spotify's. YouTube Music (live) leaves Prism's
            // out itself, over the whole time between its two reads (its times are only estimates).
            if (source != ImportSource.SPOTIFY && source != ImportSource.SPOTIFY_LIVE && source != ImportSource.YOUTUBE_LIVE) {
                val index = prism ?: PrismIndex.of(db).also { prism = it }
                if (index.absorbs(p, key)) { dropped++; return }
            }
            // Brought in by an earlier import: passed over (an account-data play takes the extended one's details).
            val before = earlier ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ImportedIndex.of(db, source) }.also { earlier = it }
            when (val hit = before.absorb(p, key, upgrades = source == ImportSource.SPOTIFY)) {
                ImportedIndex.Hit.New -> Unit
                ImportedIndex.Hit.Same -> return
                is ImportedIndex.Hit.Upgrade -> {
                    // Found by its title and a related artist: the row keeps its own song (and its match).
                    if (hit.sameSong) seedOf(key, p)
                    upgrades += hit.id to p
                    if (upgrades.size >= BATCH) flush()
                    return
                }
            }
            seedOf(key, p)
            buffer += ImportedPlayEntity(
                origin = source.key, timestamp = p.timestamp, playedMs = p.playedMs.coerceIn(0, MAX_PLAY_MS), skipped = p.skipped,
                estimated = p.estimated, title = p.title.take(MAX_TEXT), artist = p.artist.take(MAX_TEXT), album = p.album?.take(MAX_TEXT),
                sourceId = p.sourceId?.take(120), songKey = key,
            )
            if (buffer.size >= BATCH) flush()
        }

        private fun seedOf(key: String, p: ParsedPlay) {
            val seed = seeds.getOrPut(key) { Seed(p.title.take(MAX_TEXT), p.artist.take(MAX_TEXT), p.album?.take(MAX_TEXT), p.sourceId, p.youtubeId) }
            if (p.fullPlay) seed.full = maxOf(seed.full, p.playedMs)
            if (!p.estimated) seed.longest = maxOf(seed.longest, p.playedMs)
            unwritten += key
        }

        private suspend fun flush() {
            if (buffer.isEmpty() && upgrades.isEmpty()) return
            // The songs' match lines before their plays: an import stopped half way never leaves plays with none.
            writeSeeds()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                if (buffer.isNotEmpty()) stored += insertRows(buffer)
                if (upgrades.isNotEmpty()) upgraded += upgradeRows(upgrades)
            }
            buffer.clear()
            upgrades.clear()
        }

        /** Lines up the songs seen since the last time (a song matched before keeps its match and the listener's pick). */
        private suspend fun writeSeeds() {
            if (unwritten.isEmpty()) return
            val dao = db.imports()
            db.withTransaction {
                unwritten.toList().chunked(500).forEach { keys ->
                    val known = dao.matches(keys).associateBy { it.songKey }
                    val changed = keys.mapNotNull { k ->
                        val s = seeds.getValue(k)
                        val old = known[k]
                        if (old == null) fresh++
                        val next = old?.copy(
                            durationMs = maxOf(old.durationMs, s.full), atLeastMs = maxOf(old.atLeastMs, s.longest),
                            sourceId = old.sourceId ?: s.sourceId, youtubeId = old.youtubeId ?: s.youtubeId,
                        ) ?: ImportMatchEntity(
                            songKey = k, title = s.title, artist = s.artist, album = s.album, durationMs = s.full, atLeastMs = s.longest,
                            sourceId = s.sourceId, youtubeId = s.youtubeId, status = MatchStatus.PENDING.name,
                        )
                        next.takeIf { it != old }
                    }
                    if (changed.isNotEmpty()) dao.putMatches(changed)
                }
            }
            unwritten.clear()
        }

        /**
         * Stores what's left and lines the songs up for matching (songs matched before get their plays at once). A song
         * matched before keeps its match and the listener's pick; only songs never seen are new to matching.
         */
        suspend fun finish(): Stats {
            flush()
            writeSeeds()
            val dao = db.imports()
            db.withTransaction {
                // Nothing stored (the same download again): nothing to link or cap.
                if (stored > 0 || upgraded > 0) {
                    dao.linkKnown(source.key)
                    dao.capEstimatedAll(source.key)
                }
            }
            return Stats(read, stored, read - dropped - stored, dropped, seeds.size, fresh, upgraded)
        }
    }

    /**
     * Account-data plays an extended download's same plays take the place of: its time to the second, how long it was
     * heard, whether it was skipped, the album and the Spotify id. Returns how many rows changed.
     */
    private fun upgradeRows(rows: List<Pair<Long, ParsedPlay>>): Int {
        var n = 0
        db.runInTransaction {
            db.compileStatement(
                "UPDATE OR IGNORE imported_plays SET timestamp = ?, playedMs = ?, skipped = ?, album = COALESCE(album, ?), sourceId = ? WHERE id = ?"
            ).use { st ->
                for ((id, p) in rows) {
                    st.clearBindings()
                    st.bindLong(1, p.timestamp); st.bindLong(2, p.playedMs.coerceIn(0, MAX_PLAY_MS)); st.bindLong(3, if (p.skipped) 1 else 0)
                    p.album?.take(MAX_TEXT)?.let { st.bindString(4, it) } ?: st.bindNull(4)
                    p.sourceId?.take(120)?.let { st.bindString(5, it) } ?: st.bindNull(5)
                    st.bindLong(6, id)
                    n += st.executeUpdateDelete()
                }
            }
        }
        return n
    }

    /**
     * Stores [rows] in one transaction, [ROWS_PER_STATEMENT] to a statement (a long history is 100,000+ rows: one
     * statement each was most of an import's time). A row already there (the same file again) is passed over.
     * Returns how many were new.
     */
    private fun insertRows(rows: List<ImportedPlayEntity>): Int {
        var inserted = 0
        db.runInTransaction {
            for (chunk in rows.chunked(ROWS_PER_STATEMENT)) {
                val sql = "INSERT OR IGNORE INTO imported_plays (origin, timestamp, playedMs, skipped, estimated, title, artist, album, sourceId, songKey, matchedId) VALUES " +
                    chunk.joinToString(",") { "(?,?,?,?,?,?,?,?,?,?,?)" }
                db.compileStatement(sql).use { st ->
                    var i = 1
                    for (r in chunk) {
                        st.bindString(i++, r.origin); st.bindLong(i++, r.timestamp); st.bindLong(i++, r.playedMs)
                        st.bindLong(i++, if (r.skipped) 1 else 0); st.bindLong(i++, if (r.estimated) 1 else 0)
                        st.bindString(i++, r.title); st.bindString(i++, r.artist)
                        r.album?.let { st.bindString(i, it) } ?: st.bindNull(i); i++
                        r.sourceId?.let { st.bindString(i, it) } ?: st.bindNull(i); i++
                        st.bindString(i++, r.songKey)
                        r.matchedId?.let { st.bindString(i, it) } ?: st.bindNull(i); i++
                    }
                    inserted += st.executeUpdateDelete()
                }
            }
        }
        return inserted
    }

    /** Lines up library songs (Liked Songs, playlists) for matching, beside the history's. */
    suspend fun addLibrarySongs(tracks: List<LibraryTrack>) {
        val dao = db.imports()
        tracks.distinctBy { it.key }.chunked(500).forEach { chunk ->
            val known = dao.matches(chunk.map { it.key }).map { it.songKey }.toSet()
            dao.putMatches(chunk.filter { it.key !in known }.map { t ->
                ImportMatchEntity(t.key, t.title.take(MAX_TEXT), t.artist.take(MAX_TEXT), t.album?.take(MAX_TEXT), sourceId = t.sourceId, status = MatchStatus.PENDING.name)
            })
        }
    }

    /** Matching's answer for one song: kept, and its plays get (or lose) their song. */
    suspend fun applyMatch(m: ImportMatchEntity, r: MatchResult, now: Long = System.currentTimeMillis()) {
        val dao = db.imports()
        db.withTransaction {
            val song = r.song?.takeIf { r.status.matched }
            // A song Prism already knows keeps its row as it is: Replay's Prism-only numbers can't move.
            song?.let { s -> if (db.songs().get(s.id) == null) db.songs().upsert(s.toEntity()) }
            dao.putMatches(listOf(m.copy(
                status = r.status.name, matchedId = r.song?.id, candidates = r.candidates.takeIf { it.isNotEmpty() }?.let(::candidatesJson),
                checkedAt = now, tries = m.tries + 1,
            )))
            dao.setPlaysMatched(m.songKey, song?.id)
            song?.let { s -> if (s.durationSec > 0) dao.capEstimated(m.songKey, s.durationSec * 1000L) }
        }
    }

    /** The listener's own pick from "Needs a look" ([song] null: none of them). */
    suspend fun fix(m: ImportMatchEntity, song: Song?) =
        applyMatch(m, MatchResult(if (song != null) MatchStatus.FIXED else MatchStatus.SKIPPED, song, candidatesOf(m)))

    /**
     * #541 (1.8.8.5): each of [waiting] (Needs a look) takes its first candidate, the matcher's best, as if picked there
     * by hand; one with no candidate stays waiting. Returns how many were taken.
     */
    suspend fun takeBest(waiting: List<ImportMatchEntity>): Int {
        var n = 0
        for (m in waiting) {
            val best = candidatesOf(m).firstOrNull() ?: continue
            fix(m, best)
            n++
        }
        return n
    }

    /** Takes one source's plays away; matches nothing refers to any more go too (except [keep] and the listener's picks). */
    suspend fun remove(source: ImportSource, keep: Set<String>): Int = db.withTransaction {
        val n = db.imports().deletePlays(source.key)
        db.imports().orphanMatches().filter { it !in keep }.chunked(500).forEach { db.imports().deleteMatches(it) }
        n
    }

    companion object {
        const val BATCH = 2_000
        /** 11 columns each: 990 values, under SQLite's 999 on older Android versions. */
        private const val ROWS_PER_STATEMENT = 90
        private const val MAX_TEXT = 300
        private const val MAX_PLAY_MS = 6 * 3_600_000L

        private val songs = ListSerializer(Song.serializer())
        fun candidatesJson(list: List<Song>): String = ImportFiles.json.encodeToString(songs, list)
        fun candidatesOf(m: ImportMatchEntity): List<Song> = m.candidates?.let { runCatching { ImportFiles.json.decodeFromString(songs, it) }.getOrNull() }.orEmpty()
    }
}

/**
 * Prism's own plays, to know a Takeout or Last.fm play that is one of them: the same song (by its YouTube id, or its
 * name) at about the same time. Prism notes a play when it ends; the others, when it starts.
 */
internal class PrismIndex private constructor(
    private val byId: Map<String, MutableList<Long>>,
    private val byKey: Map<String, MutableList<Long>>,
) {
    fun absorbs(p: ParsedPlay, key: String): Boolean {
        val list = (p.youtubeId?.let { byId[it] } ?: byKey[key]) ?: return false
        val hit = list.indexOfFirst { it in (p.timestamp - BEFORE_MS)..(p.timestamp + AFTER_MS) }
        if (hit < 0) return false
        // Each of Prism's plays stands for one imported play at most (a song played twice running is two).
        val ts = list.removeAt(hit)
        if (p.youtubeId != null) byKey[key]?.remove(ts) else byId.values.forEach { it.remove(ts) }
        return true
    }

    companion object {
        const val BEFORE_MS = 3 * 60_000L
        const val AFTER_MS = 15 * 60_000L

        suspend fun of(db: PrismDatabase): PrismIndex {
            val byId = HashMap<String, MutableList<Long>>()
            val byKey = HashMap<String, MutableList<Long>>()
            db.imports().prismPlays(0, Long.MAX_VALUE).forEach { r ->
                byId.getOrPut(r.songId) { ArrayList(2) } += r.timestamp
                // By its main artist, and by its whole credit (Prism scrobbles "A, B" to Last.fm unless told not to).
                val keys = setOf(ImportKeys.songKey(r.title, r.primaryArtist), ImportKeys.songKey(r.title, r.artistName))
                keys.forEach { k -> byKey.getOrPut(k) { ArrayList(2) } += r.timestamp }
            }
            return PrismIndex(byId, byKey)
        }
    }
}

// ============================================================================ ImportFiles.kt

/**
 * Reading the files a data download is made of (1.8.1): a zip as it came, or the JSON files taken out of it, a whole
 * file never in memory at once (a ten-year history is 100,000+ plays). Anything unexpected in a file is passed over.
 */
internal object ImportFiles {
    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Each JSON file in [input] (a zip, or one file called [name]) with its name, as a stream to read; [block] must
     * read it there and then (a zip's next file follows straight after).
     */
    fun forEachFile(name: String, input: InputStream, block: (String, InputStream) -> Unit) {
        val buffered = PushbackInputStream(input.buffered(), 4)
        val head = ByteArray(4)
        val n = buffered.read(head).coerceAtLeast(0)
        if (n > 0) buffered.unread(head, 0, n)
        if (n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            val zip = ZipInputStream(buffered)
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory) block(e.name.substringAfterLast('/'), Unclosable(zip))
                zip.closeEntry()
            }
        } else block(name.substringAfterLast('/'), buffered)
    }

    /** The elements of a JSON array, one at a time; stops quietly where a file is cut short. */
    @OptIn(ExperimentalSerializationApi::class)
    fun arrayItems(input: InputStream): Sequence<JsonObject> = sequence {
        val it = runCatching { json.decodeToSequence(withoutBom(input), JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED).iterator() }.getOrNull() ?: return@sequence
        while (true) {
            val next = runCatching { if (it.hasNext()) it.next() else null }.getOrNull() ?: break
            (next as? JsonObject)?.let { o -> yield(o) }
        }
    }

    /** A whole (small) JSON file. */
    fun whole(input: InputStream): JsonElement? = runCatching { json.parseToJsonElement(withoutBom(input).readBytes().decodeToString()) }.getOrNull()

    private fun withoutBom(input: InputStream): InputStream {
        val p = PushbackInputStream(input, 3)
        val b = ByteArray(3)
        val n = p.read(b).coerceAtLeast(0)
        val bom = n == 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()
        if (!bom && n > 0) p.unread(b, 0, n)
        return p
    }

    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }
    fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }
    fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }

    /** A zip's file, which the reader of one file mustn't close (the zip goes on to the next one). */
    private class Unclosable(input: InputStream) : FilterInputStream(input) { override fun close() {} }
}

// ============================================================================ ImportKeys.kt

/**
 * How imported songs are named and compared (1.8.1): a song's key from its title and main artist (so the same song from
 * Spotify, Last.fm and a playlist is one song), its title without the brackets and tails that don't name the recording,
 * and the words that do name a different recording (live, acoustic, remix…).
 */
object ImportKeys {
    /** Lower case, no accents or punctuation, "&" read as "and" ([SearchRank.norm], which search uses). */
    fun norm(s: String): String = SearchRank.norm(s)

    /**
     * "A feat. B" / "A ft. B" / "A; B": the artists named. A comma, "&" and "x" stay inside a name: the sources give
     * one artist each (Spotify's album artist, a Takeout channel), and names have them (Earth, Wind & Fire; Tyler, The
     * Creator; Simon & Garfunkel).
     */
    fun artists(credit: String): List<String> =
        credit.split(Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+|\\s*;\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }.filter { it.isNotEmpty() }

    /** The main artist of a credit. A YouTube channel "Artist - Topic" is the artist. */
    fun mainArtist(credit: String): String = artists(credit.removeSuffix(" - Topic")).firstOrNull() ?: credit.trim()

    /** One key per song: its core title and main artist. */
    fun songKey(title: String, artist: String): String = core(title) + "|" + norm(mainArtist(artist))

    private val FEAT = Regex("\\s*[(\\[](?:feat|ft|featuring|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val BRACKETS = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    private val TAIL = Regex("\\s+[-–—]\\s+.*$")

    /** "Song (feat. X) - Remastered 2011" → "song". */
    fun core(title: String): String = norm(title.replace(FEAT, "").replace(BRACKETS, "").replace(TAIL, "")).ifEmpty { norm(title) }

    /**
     * The words that make a recording another version of the song, as one word each: "live", "acoustic", "remaster",
     * "demo", "remix", "edit", "extended", "instrumental", "unplugged", "acapella", "orchestral", "rerecorded" (Taylor's
     * Version too), "sped up", "slowed", "karaoke", "cover", "mono", "clean". Only from the brackets and the tail (a
     * song called "Live Forever" isn't live).
     */
    fun versionMarks(title: String): Set<String> {
        val extra = (BRACKETS.findAll(title.replace(FEAT, "")).map { it.value } + TAIL.findAll(title).map { it.value }).joinToString(" ")
        val t = " " + norm(extra) + " "
        if (t.isBlank()) return emptySet()
        return MARKS.filter { (_, words) -> words.any { t.contains(" $it ") } }.keys
    }

    /** Version marks that are never the song itself: a candidate with one the track hasn't is a knock-off. */
    val KNOCKOFFS = setOf("karaoke", "cover", "instrumental", "sped up", "slowed", "tribute", "8d")

    private val MARKS: Map<String, List<String>> = linkedMapOf(
        "live" to listOf("live", "en vivo", "ao vivo", "en directo", "live at", "concert"),
        "acoustic" to listOf("acoustic", "acustico", "acoustique", "stripped"),
        "remaster" to listOf("remaster", "remastered", "remasterizado", "remasterise"),
        "demo" to listOf("demo"),
        // Not "mix" alone: "Original Mix" is the song.
        "remix" to listOf("remix", "rmx", "vip mix", "rework", "flip"),
        "edit" to listOf("edit", "radio edit"),
        "extended" to listOf("extended", "club mix"),
        "instrumental" to listOf("instrumental"),
        "unplugged" to listOf("unplugged"),
        "acapella" to listOf("acapella", "a cappella"),
        "orchestral" to listOf("orchestral", "symphonic"),
        "rerecorded" to listOf("taylors version", "rerecorded", "re recorded"),
        "sped up" to listOf("sped up", "speed up", "nightcore"),
        "slowed" to listOf("slowed", "reverb"),
        "karaoke" to listOf("karaoke", "made famous"),
        "cover" to listOf("cover"),
        "tribute" to listOf("tribute"),
        "8d" to listOf("8d"),
        "mono" to listOf("mono"),
        "clean" to listOf("clean"),
    )
}

// ============================================================================ ImportMatchWorker.kt

/** Says when another [every] songs have been done since it last said so (the count may start anywhere, or start over). */
class PlaceSteps(private val every: Int) {
    private var last = -1
    fun due(done: Int): Boolean {
        if (last < 0 || done < last) { last = done; return false }
        if (done - last < every) return false
        last = done
        return true
    }
}

/**
 * Matches imported songs to YouTube Music in the background (1.8.1): on Wi-Fi unless the listener allows mobile data,
 * a few minutes at a time (it carries on where it stopped, after a restart too), a quiet notification saying how far
 * it's got. Songs nothing was found for are tried again weekly ([enqueue]'s weekly run).
 */
class ImportMatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val until = System.currentTimeMillis() + RUN_MS
        // What is matched goes where it belongs as the run goes, not only at its end: Spotify's mirrored playlists and
        // waiting likes fill while the listener is anywhere in the app or out of it (only when Spotify is connected;
        // read from its sign-in preferences without building it).
        val spotifyOn = runCatching {
            val auth = applicationContext.getSharedPreferences(com.prism.music.data.spotify.SpotifyStore.AUTH_PREFS, Context.MODE_PRIVATE)
            com.prism.music.data.spotify.SpotifyStore.connectedIn(auth)
        }.getOrDefault(false)
        val steps = PlaceSteps(PLACE_EVERY)
        val finished = runCatching {
            c.imports.matchSome(until, { isStopped }) { done, total ->
                setProgress(workDataOf(DONE to done, TOTAL to total))
                notify(done, total)
                if (spotifyOn && steps.due(done)) runCatching { c.spotify.placeMatched() }
            }
        }.getOrDefault(false)
        cancelNotice()
        if (spotifyOn) runCatching { c.spotify.placeMatched() }
        // More to do (the time ran out, or the network went): WorkManager runs it again shortly.
        return if (finished) Result.success() else Result.retry()
    }

    private fun notify(done: Int, total: Int) {
        val ctx = applicationContext
        if (!Notifications.allowed(ctx) || total <= 0) return
        NotificationManagerCompat.from(ctx).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(tr(R.string.imp_title)).setDescription(tr(R.string.imp_channel_desc)).build()
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.imp_matching_notice))
            .setContentText(tr(R.string.imp_matching_n_of_n, done, total))
            .setProgress(total, done.coerceAtMost(total), false)
            .setOnlyAlertOnce(true).setSilent(true).setOngoing(false)
            .setContentIntent(Notifications.openIntent(ctx, "prism://bring", NOTICE_ID))
            .build()
        @Suppress("MissingPermission")
        runCatching { NotificationManagerCompat.from(ctx).notify(CHANNEL, NOTICE_ID, n) }
    }

    private fun cancelNotice() = runCatching { NotificationManagerCompat.from(applicationContext).cancel(CHANNEL, NOTICE_ID) }

    companion object {
        private const val NAME = "import_match"
        private const val WEEKLY = "import_match_weekly"
        private const val CHANNEL = "imports"
        private const val NOTICE_ID = 4_901
        /** One run's share of time; WorkManager stops a run at 10 minutes. */
        private const val RUN_MS = 8 * 60_000L
        /** Matched songs are placed (Spotify playlists, likes) every this many songs of a run. */
        const val PLACE_EVERY = 20
        const val DONE = "done"
        const val TOTAL = "total"

        private fun constraints(mobile: Boolean) = Constraints.Builder()
            .setRequiredNetworkType(if (mobile) NetworkType.CONNECTED else NetworkType.UNMETERED)
            .setRequiresBatteryNotLow(true)
            .build()

        /** Starts matching (or picks up its network rule again), and keeps the weekly retry lined up. */
        fun enqueue(context: Context, mobile: Boolean) {
            val wm = WorkManager.getInstance(context)
            wm.enqueueUniqueWork(
                NAME, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ImportMatchWorker>().setConstraints(constraints(mobile))
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS).build(),
            )
            wm.enqueueUniquePeriodicWork(WEEKLY, ExistingPeriodicWorkPolicy.UPDATE, weekly(mobile))
        }

        /** The weekly retry: its first run a week on (at once, it would match beside the one-time run just started). */
        internal fun weekly(mobile: Boolean) = PeriodicWorkRequestBuilder<ImportMatchWorker>(7, TimeUnit.DAYS)
            .setInitialDelay(7, TimeUnit.DAYS).setConstraints(constraints(mobile)).build()

        fun workName() = NAME
    }
}

// ============================================================================ ImportModels.kt

/** Where an imported history came from (1.8.1). [key] is what's stored with each play: never rename one. */
enum class ImportSource(val key: String, private val name_: String) {
    SPOTIFY("spotify", "Spotify"),
    TAKEOUT("takeout", "YouTube Music"),
    /** Recently played, read from the listener's own Spotify connection (1.8.1, "bring your own key"). */
    SPOTIFY_LIVE("spotify_live", ""),
    /** Songs newly at the top of the account's YouTube Music History page, read every few hours ([YouTubeLive]). */
    YOUTUBE_LIVE("youtube_live", "");

    /** Shown to the listener: the services' own names, and the live ones ("Spotify (live)") in the listener's language. */
    val label: String get() = when (this) {
        SPOTIFY_LIVE -> com.prism.music.tr(com.prism.music.R.string.spotify_live_source)
        YOUTUBE_LIVE -> com.prism.music.tr(com.prism.music.R.string.youtube_live_source)
        else -> name_
    }

    /** Read every few hours on its own once turned on, rather than brought in from a file or an account. */
    val isLive: Boolean get() = this == SPOTIFY_LIVE || this == YOUTUBE_LIVE

    companion object {
        fun of(key: String): ImportSource? = entries.firstOrNull { it.key == key }
    }
}

/** How far a song's match got ([com.prism.music.data.db.ImportMatchEntity.status]). */
enum class MatchStatus {
    /** Not looked up yet. */
    PENDING,
    /** Found, and sure of it. */
    SURE,
    /** Something was found, but it may be another version or length: the listener picks ("Needs a look"). */
    REVIEW,
    /** Picked by the listener. */
    FIXED,
    /** Nothing found; tried again in a week. */
    NONE,
    /** The listener said none of the candidates is it. */
    SKIPPED;

    val matched: Boolean get() = this == SURE || this == FIXED

    companion object {
        fun of(s: String?): MatchStatus = entries.firstOrNull { it.name == s } ?: PENDING
    }
}

/**
 * One play read from a file, before it's stored. [endMs]-style or start-style times as the source has them (see
 * [com.prism.music.data.db.ImportedPlayEntity.timestamp]). [fullPlay]: it ran to the song's end, so [playedMs] is the
 * song's length (Spotify's "trackdone").
 */
data class ParsedPlay(
    val timestamp: Long,
    val playedMs: Long,
    val title: String,
    val artist: String,
    val album: String? = null,
    val sourceId: String? = null,
    val skipped: Boolean = false,
    val fullPlay: Boolean = false,
    val estimated: Boolean = false,
    /** A YouTube video id the source names (Google Takeout). */
    val youtubeId: String? = null,
)

/** A song in an imported library (liked, or in a playlist). */
@Serializable
data class LibraryTrack(val title: String, val artist: String, val album: String? = null, val sourceId: String? = null) {
    val key: String get() = ImportKeys.songKey(title, artist)
}

/** [uri]: Spotify's own id for the playlist, when the download names it (a newer download then finds it if renamed). */
@Serializable
data class LibraryPlaylist(val name: String, val tracks: List<LibraryTrack>, val uri: String? = null)

@Serializable
data class LibraryAlbum(val title: String, val artist: String)

/** What a Spotify data download holds besides plays: Liked Songs, playlists, saved albums, followed artists. */
@Serializable
data class ParsedLibrary(
    val liked: List<LibraryTrack> = emptyList(),
    val playlists: List<LibraryPlaylist> = emptyList(),
    val albums: List<LibraryAlbum> = emptyList(),
    val artists: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = liked.isEmpty() && playlists.isEmpty() && albums.isEmpty() && artists.isEmpty()

    operator fun plus(o: ParsedLibrary) = ParsedLibrary(
        (liked + o.liked).distinctBy { it.key }, playlists + o.playlists,
        (albums + o.albums).distinctBy { ImportKeys.norm(it.title) + "|" + ImportKeys.norm(it.artist) }, (artists + o.artists).distinctBy { ImportKeys.norm(it) },
    )
}

/** What a picked file (or zip) holds, counted before anything is brought in. */
data class ImportPreview(
    val source: ImportSource,
    val plays: Int = 0,
    val songs: Int = 0,
    val firstAt: Long? = null,
    val lastAt: Long? = null,
    val library: ParsedLibrary = ParsedLibrary(),
    /** Files read and what they were, for the screen to say ("Extended streaming history"). */
    val kinds: Set<FileKind> = emptySet(),
    /** Files in it Prism doesn't read (a podcast history, an HTML Takeout). */
    val skippedFiles: Int = 0,
    /** Plays not brought in before (a repeat import: an earlier import's plays, to about the minute, are passed over). */
    val newPlays: Int = plays,
    val newFirstAt: Long? = firstAt,
    val newLastAt: Long? = lastAt,
    /** When this source was last brought in; null for a first import. */
    val lastImportAt: Long? = null,
    /** What of the library is new to Prism (a first import: all of it). */
    val libraryNews: LibraryNews = LibraryNews.of(library),
    /** History entries read (Takeout), music or not: a history with none of YouTube Music's plays says it was read. */
    val entries: Int = 0,
) {
    val isEmpty: Boolean get() = plays == 0 && library.isEmpty

    /** A repeat import: this source was brought in before. */
    val isRepeat: Boolean get() = lastImportAt != null

    /** An older or the same download again: nothing in it that isn't here. */
    val nothingNew: Boolean get() = isRepeat && !isEmpty && newPlays == 0 && libraryNews.isEmpty
}

/**
 * What a download's library adds to what earlier imports brought ([LibraryJob.news]): Liked Songs not liked yet,
 * playlists not brought before, new songs of ones that were, albums and artists not saved or starred yet.
 */
data class LibraryNews(
    val liked: Int = 0,
    val playlists: Int = 0,
    /** New songs of playlists an earlier import made, and how many playlists get them. */
    val playlistSongs: Int = 0,
    val playlistsGrowing: Int = 0,
    val albums: Int = 0,
    val artists: Int = 0,
) {
    val isEmpty: Boolean get() = liked == 0 && playlists == 0 && playlistSongs == 0 && albums == 0 && artists == 0

    companion object {
        fun of(lib: ParsedLibrary) = LibraryNews(lib.liked.size, lib.playlists.size, 0, 0, lib.albums.size, lib.artists.size)
    }
}

/** The kinds of file a data download holds that Prism reads. */
enum class FileKind { SPOTIFY_EXTENDED, SPOTIFY_ACCOUNT, SPOTIFY_LIBRARY, SPOTIFY_PLAYLISTS, TAKEOUT_HISTORY }

// ============================================================================ ImportReminders.kt

/**
 * Keeping an imported history current (1.8.1, the owner's choice): Spotify and Google Takeout give a history only as a
 * download, so Prism says when the last one was brought in and, every few months, gently reminds the listener to ask
 * for a fresh one (bringing it adds only what's new). Only for a source the listener has imported at least once: never
 * for anyone else. Off, 1, 3 (the default) or 6 months, in the imports' own preferences; checked once a day.
 */
object ImportReminders {
    /** The sources that come as a download (Last.fm's scrobbles Prism asks for itself). */
    val SOURCES = listOf(ImportSource.SPOTIFY, ImportSource.TAKEOUT)
    val CHOICES = listOf(0, 1, 3, 6)
    const val DEFAULT_MONTHS = 3

    /** Where each source's fresh download is asked for. */
    fun requestUrl(source: ImportSource): String? = when (source) {
        ImportSource.SPOTIFY -> "https://www.spotify.com/account/privacy/"
        ImportSource.TAKEOUT -> "https://takeout.google.com/"
        else -> null
    }

    internal const val MONTHS = "remind_months"
    internal fun lastKey(s: ImportSource) = "last_import_${s.key}"
    internal fun remindedKey(s: ImportSource) = "reminded_${s.key}"

    fun months(prefs: SharedPreferences): Int = prefs.getInt(MONTHS, DEFAULT_MONTHS).takeIf { it in CHOICES } ?: DEFAULT_MONTHS
    fun lastImport(prefs: SharedPreferences, s: ImportSource): Long? = prefs.getLong(lastKey(s), 0).takeIf { it > 0 }

    /**
     * The sources a reminder is due for at [now]: imported once at least, [months] (0: never) since the last import
     * and since the last reminder, by the calendar of [zone].
     */
    fun due(now: Long, months: Int, lastImport: Map<ImportSource, Long>, reminded: Map<ImportSource, Long>, zone: ZoneId = ZoneId.systemDefault()): List<ImportSource> {
        if (months <= 0) return emptyList()
        return SOURCES.filter { s ->
            val last = lastImport[s] ?: return@filter false
            val since = maxOf(last, reminded[s] ?: 0L)
            Instant.ofEpochMilli(since).atZone(zone).plusMonths(months.toLong()).toInstant().toEpochMilli() <= now
        }
    }

    fun due(prefs: SharedPreferences, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<ImportSource> = due(
        now, months(prefs),
        SOURCES.mapNotNull { s -> lastImport(prefs, s)?.let { s to it } }.toMap(),
        SOURCES.mapNotNull { s -> prefs.getLong(remindedKey(s), 0).takeIf { it > 0 }?.let { s to it } }.toMap(),
        zone,
    )

    /** Whether the daily check is wanted at all: reminders on, and a download-kind source imported. */
    fun wanted(prefs: SharedPreferences): Boolean = months(prefs) > 0 && SOURCES.any { lastImport(prefs, it) != null }

    private const val WORK = "import_reminder"

    /** Lines the daily check up when it's wanted, and takes it away when it isn't. */
    fun schedule(context: Context) {
        val prefs = context.getSharedPreferences(HistoryImports.PREFS, Context.MODE_PRIVATE)
        val wm = WorkManager.getInstance(context)
        if (wanted(prefs)) {
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<ImportReminderWorker>(1, TimeUnit.DAYS).build())
        } else {
            wm.cancelUniqueWork(WORK)
        }
    }

    /** Posts the reminders due now (a quiet notification each), and notes them so the next is months away. */
    fun remind(context: Context, now: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(HistoryImports.PREFS, Context.MODE_PRIVATE)
        val due = due(prefs, now)
        if (due.isEmpty()) return
        due.forEach { s ->
            val last = lastImport(prefs, s) ?: return@forEach
            val day = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(last))
            val (title, text) = when (s) {
                ImportSource.TAKEOUT -> tr(R.string.imp_remind_takeout_title) to tr(R.string.imp_remind_takeout_text, day)
                else -> tr(R.string.imp_remind_spotify_title) to tr(R.string.imp_remind_spotify_text, day)
            }
            Notifications.post(context, Notifications.IMPORT_REMINDERS, NOTICE_ID + s.ordinal, title, text, "prism://bring")
        }
        prefs.edit().apply { due.forEach { putLong(remindedKey(it), now) } }.apply()
    }

    private const val NOTICE_ID = 4_910
}

/** The daily look at whether a fresh download is due ([ImportReminders]). */
class ImportReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { ImportReminders.remind(applicationContext) }
        return Result.success()
    }
}

// ============================================================================ LibraryJob.kt

/**
 * A playlist being brought over: its songs by key, and the Prism playlist made for it once its songs were matched.
 * [uri]: Spotify's id for it when the download had one; a newer download finds it by that, else by its name.
 */
@Serializable
data class PlaylistJob(val name: String, val keys: List<String>, val prismId: String? = null, val added: Set<String> = emptySet(), val uri: String? = null) {
    /** [p] is this playlist in a newer download. */
    fun isSame(p: LibraryPlaylist): Boolean = if (uri != null && p.uri != null) uri == p.uri else name == p.name
}

/**
 * The library a data download brought (1.8.1), and how far bringing it got: songs are liked and put in playlists as
 * they're matched (a song picked later in "Needs a look" goes in then), albums saved and artists starred once found.
 * Kept in files/imports/library.json, so it carries on after a restart and is in backups with the history.
 */
@Serializable
data class LibraryJob(
    val liked: List<LibraryTrack> = emptyList(),
    val likedDone: Set<String> = emptySet(),
    val playlists: List<PlaylistJob> = emptyList(),
    val albums: List<LibraryAlbum> = emptyList(),
    val albumsDone: Set<String> = emptySet(),
    val artists: List<String> = emptyList(),
    val artistsDone: Set<String> = emptySet(),
) {
    /** Every song it waits on. */
    val keys: Set<String> get() = (liked.map { it.key } + playlists.flatMap { it.keys }).toSet()

    /** Albums and artists done, every playlist made (songs still to be found or picked may follow). */
    val settled: Boolean get() = albumsDone.size >= albums.size && artistsDone.size >= artists.size && playlists.all { it.prismId != null }

    /**
     * The same job with [lib] added (a newer download, or more of the same: nothing twice). A playlist brought before
     * (by its Spotify id, else its name) gets the download's new songs added to the same Prism playlist; songs gone from
     * it on Spotify stay in Prism's.
     */
    fun plus(lib: ParsedLibrary, chosen: LibraryChoice): LibraryJob = copy(
        liked = if (chosen.liked) (liked + lib.liked).distinctBy { it.key } else liked,
        playlists = if (chosen.playlists) mergePlaylists(lib.playlists) else playlists,
        albums = if (chosen.albums) (albums + lib.albums).distinctBy { albumKey(it) } else albums,
        artists = if (chosen.artists) (artists + lib.artists).distinctBy { ImportKeys.norm(it) } else artists,
    )

    private fun mergePlaylists(incoming: List<LibraryPlaylist>): List<PlaylistJob> {
        val out = playlists.toMutableList()
        // Each earlier playlist is one of the download's at most (Spotify lets two have one name).
        val taken = BooleanArray(playlists.size)
        for (p in incoming) {
            val keys = p.tracks.map { it.key }.distinct()
            val i = playlists.indices.firstOrNull { !taken[it] && out[it].isSame(p) }
            if (i == null) { out += PlaylistJob(p.name, keys, uri = p.uri); continue }
            taken[i] = true
            val old = out[i]
            val have = old.keys.toHashSet()
            out[i] = old.copy(name = p.name, keys = old.keys + keys.filter { have.add(it) }, uri = old.uri ?: p.uri)
        }
        return out
    }

    /** What [lib] would add to this job: new likes, new playlists, new songs of earlier ones, new albums and artists. */
    fun news(lib: ParsedLibrary): LibraryNews {
        val likedKeys = liked.map { it.key }.toHashSet() + likedDone
        val taken = BooleanArray(playlists.size)
        var newLists = 0
        var songs = 0
        var growing = 0
        for (p in lib.playlists) {
            val i = playlists.indices.firstOrNull { !taken[it] && playlists[it].isSame(p) }
            if (i == null) { newLists++; continue }
            taken[i] = true
            val have = playlists[i].keys.toHashSet() + playlists[i].added
            val more = p.tracks.map { it.key }.distinct().count { it !in have }
            if (more > 0) { songs += more; growing++ }
        }
        val albumKeys = albums.map { albumKey(it) }.toHashSet() + albumsDone
        val artistKeys = artists.map { ImportKeys.norm(it) }.toHashSet() + artistsDone
        return LibraryNews(
            liked = lib.liked.count { it.key !in likedKeys }, playlists = newLists, playlistSongs = songs, playlistsGrowing = growing,
            albums = lib.albums.count { albumKey(it) !in albumKeys }, artists = lib.artists.count { ImportKeys.norm(it) !in artistKeys },
        )
    }

    /**
     * What's kept when the history it came with is removed: what was already done (liked, added, saved, starred) and
     * which Prism playlist each one made, so bringing a download again later tops those up instead of making them
     * twice or liking again what the listener has since unliked. It waits on no song any more.
     */
    fun remembered(): LibraryJob = LibraryJob(
        likedDone = likedDone,
        playlists = playlists.filter { it.prismId != null }.map { it.copy(keys = emptyList()) },
        albumsDone = albumsDone, artistsDone = artistsDone,
    )

    /** What the listener chose to bring from a download's library. */
    data class LibraryChoice(
        val liked: Boolean = true, val playlists: Boolean = true, val albums: Boolean = true, val artists: Boolean = true,
        /** #541 (1.8.8.5): the download's playlists left unticked, by their place in it (two can share a name). */
        val skipPlaylists: Set<Int> = emptySet(),
    ) {
        /** [lib] without the playlists left unticked: what is brought. */
        fun applyTo(lib: ParsedLibrary): ParsedLibrary =
            if (skipPlaylists.isEmpty()) lib else lib.copy(playlists = lib.playlists.filterIndexed { i, _ -> i !in skipPlaylists })
    }

    /** Where bringing the library happens (Prism's library, YouTube's search), apart so it can be tried without them. */
    interface Hands {
        /** The songs matched so far, of [keys] (a key's song, or none: not matched, or passed over). */
        suspend fun matched(keys: Collection<String>): Map<String, Song>
        /** Keys not looked up yet. */
        suspend fun pending(keys: Collection<String>): Set<String>
        suspend fun like(songs: List<Song>)
        fun createPlaylist(name: String, songs: List<Song>): String
        fun addToPlaylist(id: String, songs: List<Song>)
        fun playlistExists(id: String): Boolean
        /** Finds and saves an album; false when it wasn't found (it's not asked again). */
        suspend fun saveAlbum(album: LibraryAlbum): Boolean
        suspend fun starArtist(name: String): Boolean
    }

    /** Does what can be done now; returns the job as it stands after. */
    suspend fun apply(hands: Hands): LibraryJob {
        var job = this
        val all = keys
        val matched = hands.matched(all)
        val pending = hands.pending(all - matched.keys)
        // Liked Songs, in the download's order; one found later (or picked in "Needs a look") is liked then.
        val toLike = liked.filter { it.key !in likedDone && it.key in matched }
        if (toLike.isNotEmpty()) hands.like(toLike.mapNotNull { matched[it.key] })
        job = job.copy(likedDone = likedDone + toLike.map { it.key })
        // Playlists: made once every song has been looked up, with the ones found; later finds are added after.
        job = job.copy(playlists = job.playlists.map { p ->
            if (p.prismId == null) {
                if (p.keys.any { it in pending }) return@map p
                val found = p.keys.filter { it in matched }
                p.copy(prismId = hands.createPlaylist(p.name, found.mapNotNull { matched[it] }.distinctBy { it.id }), added = found.toSet())
            } else if (!hands.playlistExists(p.prismId)) {
                // The listener deleted it: left alone.
                p.copy(added = p.keys.toSet())
            } else {
                val more = p.keys.filter { it !in p.added && it in matched }
                if (more.isNotEmpty()) hands.addToPlaylist(p.prismId, more.mapNotNull { matched[it] })
                p.copy(added = p.added + more)
            }
        })
        val albumsLeft = job.albums.filter { albumKey(it) !in job.albumsDone }
        for (a in albumsLeft) {
            runCatching { hands.saveAlbum(a) }.onSuccess { job = job.copy(albumsDone = job.albumsDone + albumKey(a)) }
        }
        val artistsLeft = job.artists.filter { ImportKeys.norm(it) !in job.artistsDone }
        for (a in artistsLeft) {
            runCatching { hands.starArtist(a) }.onSuccess { job = job.copy(artistsDone = job.artistsDone + ImportKeys.norm(a)) }
        }
        return job
    }

    companion object {
        fun albumKey(a: LibraryAlbum) = ImportKeys.norm(a.title) + "|" + ImportKeys.norm(a.artist)

        fun load(file: File): LibraryJob =
            runCatching { ImportFiles.json.decodeFromString(serializer(), file.readText()) }.getOrNull() ?: LibraryJob()

        fun save(file: File, job: LibraryJob) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(ImportFiles.json.encodeToString(serializer(), job))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}
