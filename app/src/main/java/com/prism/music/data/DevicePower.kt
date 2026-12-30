package com.prism.music.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.room.withTransaction
import com.prism.music.R
import com.prism.music.data.db.HistoryRow
import com.prism.music.data.db.PlayEventDao
import com.prism.music.data.db.PlayEventEntity
import com.prism.music.data.db.PlayedSongNames
import com.prism.music.data.db.PrismDatabase
import com.prism.music.data.db.RomanizedDao
import com.prism.music.data.db.RomanizedEntity
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.InnerTubeException
import com.prism.music.data.innertube.Parser
import com.prism.music.data.innertube.TopSearch
import com.prism.music.data.lyrics.Uncensor
import com.prism.music.data.lyrics.roman.Script
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.data.prefs.BehaviorPrefs
import com.prism.music.data.prefs.ExplicitContent
import com.prism.music.data.stream.StreamException
import com.prism.music.download.PlaylistDownloads
import com.prism.music.tr
import java.io.File
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import javax.net.ssl.SSLException
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/** What kind of phone Prism is on, for offering Performance mode (1.7.6). Nothing here leaves the phone. */
object DevicePower {
    /** 4 GB phones report a little under 4 GB to apps; this takes them in. */
    private const val SMALL_MEMORY = 4_400_000_000L

    /**
     * Android 9 or older, a phone that calls itself low on memory, or one with 4 GB or less: the phones GitHub's
     * slowness reports since 1.7 came from (a Galaxy Note 8 on Android 9, an Honor X6a).
     */
    fun mayBeSlow(context: Context): Boolean {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) return true
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        if (am.isLowRamDevice) return true
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return info.totalMem in 1 until SMALL_MEMORY
    }
}

// ============================================================================ Duplicates.kt

/**
 * The same song twice in a list (1.8.3): the same id, or the same title and artist with lengths within 2 s (a video
 * and its song, two uploads of one recording). A live take, a remix, an acoustic or sped-up version is another song.
 */
object Duplicates {
    /** One song found more than once: the copy kept (a song before a video, else the first), and the extra ones. */
    data class Group(val keep: Song, val extras: List<Song>)

    /** Words in brackets that only say what kind of upload it is: the same recording either way. */
    private val UPLOAD_WORDS = Regex(
        """\s*[(\[]\s*(official\s*)?(music\s*)?(video|audio|lyric(s)?(\s*video)?|visuali[sz]er|mv|m/v|hd|hq|4k|explicit|clean)\s*[)\]]""",
        RegexOption.IGNORE_CASE,
    )
    /** Words that make it another version, wherever they are in the title. */
    private val VERSION_WORDS = Regex(
        """\b(live|remix|mix|acoustic|unplugged|instrumental|karaoke|cover|sped\s*up|slowed|nightcore|reverb|demo|edit|version|remaster(ed)?|8d|extended|piano|orchestral)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** The artist without spaces or a channel's "VEVO" / " - Topic" ("TheKillersVEVO" is The Killers). */
    private fun artistKey(s: Song) = LibrarySearch.norm(s.primaryArtist.removeSuffix("VEVO").removeSuffix(" - Topic")).replace(" ", "")

    /** The title as the same recording would be named anywhere ("Artist - Title (Official Video)" → "title"). */
    internal fun titleKey(s: Song): String {
        var t = s.title.replace(UPLOAD_WORDS, " ")
        // A video's "Artist - Title".
        val dash = t.indexOf(" - ")
        if (dash > 0 && LibrarySearch.norm(t.substring(0, dash)).replace(" ", "") == artistKey(s)) t = t.substring(dash + 3)
        return LibrarySearch.norm(t)
    }

    private fun versions(s: Song) = VERSION_WORDS.findAll(s.title).map { it.value.lowercase().replace(Regex("\\s+"), "") }.toSortedSet()

    /** Whether [a] and [b] are the same song. */
    fun same(a: Song, b: Song): Boolean {
        if (a.id == b.id) return true
        if (a.durationSec <= 0 || b.durationSec <= 0 || abs(a.durationSec - b.durationSec) > 2) return false
        val ta = titleKey(a)
        return ta.isNotEmpty() && ta == titleKey(b) && artistKey(a) == artistKey(b) && versions(a) == versions(b)
    }

    /** The songs of [songs] found more than once, in the order they first come. */
    fun find(songs: List<Song>): List<Group> {
        val groups = ArrayList<MutableList<Song>>()
        // Most songs differ in title: only those with the same title and artist are compared with each other.
        val byKey = HashMap<String, MutableList<MutableList<Song>>>()
        val byId = HashMap<String, MutableList<Song>>()
        for (s in songs) {
            byId[s.id]?.let { it += s; continue }
            val key = titleKey(s) + "\u0000" + artistKey(s)
            val near = byKey.getOrPut(key) { ArrayList() }
            val g = near.firstOrNull { g -> same(g.first(), s) }
            if (g != null) { g += s; byId[s.id] = g; continue }
            val fresh = mutableListOf(s)
            near += fresh
            groups += fresh
            byId[s.id] = fresh
        }
        return groups.filter { it.size > 1 }.map { g ->
            val keep = g.firstOrNull { !it.isVideo } ?: g.first()
            // The kept one's own other copies (the same id) go too, all but one.
            val extras = ArrayList(g)
            extras.remove(keep)
            Group(keep, extras)
        }
    }
}

// ============================================================================ EpisodeProgress.kt

/**
 * How far into each podcast episode the listener got, kept on the phone (like the rest of Prism's history), so an
 * episode picks up where it was left and Podcasts can offer "Continue listening". An episode heard to within a
 * minute of its end counts as played and drops off the list.
 */
class EpisodeProgress(context: Context) {
    @Serializable
    data class Entry(val song: Song, val positionMs: Long, val durationMs: Long, val updatedAt: Long) {
        val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        val leftMs: Long get() = (durationMs - positionMs).coerceAtLeast(0)
    }

    private val prefs = context.getSharedPreferences("episode_progress", Context.MODE_PRIVATE)
    private val playedPrefs = context.getSharedPreferences("episode_played", Context.MODE_PRIVATE)

    private val _inProgress = MutableStateFlow(load())
    /** Unfinished episodes, most recently heard first. */
    val inProgress: StateFlow<List<Entry>> = _inProgress
    private val _played = MutableStateFlow(playedPrefs.all.keys.toSet())
    /** Episodes heard to the end on this phone. */
    val played: StateFlow<Set<String>> = _played

    private fun load(): List<Entry> = prefs.all.values.mapNotNull { v ->
        (v as? String)?.let { runCatching { InnerTube.json.decodeFromString(Entry.serializer(), it) }.getOrNull() }
    }.sortedByDescending { it.updatedAt }

    /** Where to start [id] from (0 when it's new or was finished). */
    fun positionOf(id: String): Long = _inProgress.value.firstOrNull { it.song.id == id }?.positionMs ?: 0L

    /** Remembers [positionMs] into [song]; near the end, the episode is marked played instead. */
    fun save(song: Song, positionMs: Long, durationMs: Long) {
        if (!song.isEpisode || positionMs < 0) return
        if (durationMs > 0 && positionMs >= durationMs - FINISHED_WITHIN_MS) { markPlayed(song.id); return }
        // A few seconds in isn't worth coming back to.
        if (positionMs < MIN_KEEP_MS) return
        val entry = Entry(song, positionMs, durationMs, System.currentTimeMillis())
        prefs.edit().putString(song.id, InnerTube.json.encodeToString(Entry.serializer(), entry)).apply()
        _inProgress.value = (listOf(entry) + _inProgress.value.filter { it.song.id != song.id }).take(MAX_KEPT)
        if (_inProgress.value.size >= MAX_KEPT) {
            // The oldest fall off.
            val keep = _inProgress.value.map { it.song.id }.toSet()
            prefs.edit().apply { prefs.all.keys.filter { it !in keep }.forEach { remove(it) } }.apply()
        }
    }

    fun markPlayed(id: String) {
        prefs.edit().remove(id).apply()
        playedPrefs.edit().putLong(id, System.currentTimeMillis()).apply()
        _inProgress.value = _inProgress.value.filter { it.song.id != id }
        _played.value = _played.value + id
    }

    fun unmarkPlayed(id: String) {
        playedPrefs.edit().remove(id).apply()
        _played.value = _played.value - id
    }

    /** Takes an episode off "Continue listening" (it starts from the top next time). */
    fun forget(id: String) {
        prefs.edit().remove(id).apply()
        _inProgress.value = _inProgress.value.filter { it.song.id != id }
    }

    private companion object {
        const val FINISHED_WITHIN_MS = 60_000L
        const val MIN_KEEP_MS = 30_000L
        const val MAX_KEPT = 50
    }
}

// ============================================================================ Errors.kt

/**
 * [read], or [fallback] when it fails, for a read of the phone's own data on a scope with nothing to catch it: the
 * playback service's, or a page's produceState, where a failure (#103's CursorWindow, on a low-memory phone) closes Prism.
 * A cancelled coroutine stays cancelled.
 */
inline fun <T> readOrElse(what: String, fallback: T, read: () -> T): T = try {
    read()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    android.util.Log.w("PrismRead", "couldn't read $what", e)
    fallback
}

/**
 * What to tell the listener when something failed: plain words for connection trouble (instead of
 * `Unable to resolve host "music.youtube.com"…`), Prism's and YouTube's own messages otherwise.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun Throwable.friendlyMessage(fallback: String = tr(R.string.something_went_wrong)): String {
    val chain = generateSequence(this) { it.cause }.take(8).toList()
    val code = chain.firstNotNullOfOrNull { (it as? InnerTubeException)?.code?.takeIf { c -> c > 0 } }
    // Media3's own watchdog words ("Player stuck playing with no progress for 10000 ms") aren't for the listener.
    val stuck = chain.firstNotNullOfOrNull { it as? androidx.media3.common.util.StuckPlayerException }
    return when {
        stuck?.stuckType == androidx.media3.common.util.StuckPlayerException.STUCK_PLAYING_NO_PROGRESS -> tr(R.string.sound_output_not_responding)
        stuck != null -> fallback
        chain.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException } ->
            tr(R.string.you_re_offline_check_your_connection)
        chain.any { it is SocketTimeoutException } -> tr(R.string.prism_music_took_too_long_to)
        chain.any { it is SSLException } -> tr(R.string.couldn_t_connect_securely_on_public)
        code == 429 -> tr(R.string.youtube_is_limiting_requests_right_now)
        code != null && code >= 500 -> tr(R.string.prism_music_is_having_trouble_right)
        else -> chain.firstOrNull { it is StreamException || it is InnerTubeException }?.message?.takeIf { it.isNotBlank() }
            ?: chain.mapNotNull { it.message }.firstOrNull(::readable)
            ?: fallback
    }
}

/** A message a person can read: not a class name, stack detail or a wall of text. */
private fun readable(m: String): Boolean =
    m.isNotBlank() && m.length <= 160 && !m.contains("Exception") && !m.startsWith("java.") && m != "Source error"

// ============================================================================ ExplicitFilter.kt

/**
 * #216 (1.8.1): the explicit filter's rules in one place. Prism goes by YouTube Music's own "E" mark, which comes with
 * the songs it lists (search, albums, playlists, radios, Home); a song kept on the phone without it (an older like, a
 * file) isn't known to be explicit, so it's let through.
 */
object ExplicitFilter {
    /** Whether [song] may play: always with the filter off, else only when it isn't marked explicit. */
    fun plays(mode: ExplicitContent, song: Song): Boolean = mode == ExplicitContent.SHOW || !song.explicit

    /** Whether [song] is listed: only Hide leaves explicit songs out of lists. */
    fun shows(mode: ExplicitContent, song: Song): Boolean = mode != ExplicitContent.HIDE || !song.explicit

    /** [songs] as a list shows them. */
    fun shown(mode: ExplicitContent, songs: List<Song>): List<Song> =
        if (mode != ExplicitContent.HIDE) songs else songs.filter { !it.explicit }

    /** Search results and shelves: explicit songs left out with Hide (albums, artists and playlists stay). */
    fun <T : BrowseItem> items(mode: ExplicitContent, items: List<T>): List<T> =
        if (mode != ExplicitContent.HIDE) items else items.filter { !(it is SongItem && it.song.explicit) }

    /** Top results with Hide: an explicit song isn't the top card (the best of what's left is), nor in a row. */
    fun top(mode: ExplicitContent, top: TopSearch): TopSearch {
        if (mode != ExplicitContent.HIDE) return top
        val sections = top.sections.map { (f, list) -> f to items(mode, list) }.filter { it.second.isNotEmpty() }
        val card = top.top?.takeUnless { it is SongItem && it.song.explicit }
        return TopSearch(card ?: sections.firstOrNull()?.second?.firstOrNull(), sections)
    }

    /**
     * A queue about to start from [songs] at [start], without what may not play: the songs left and where to start in
     * them (the tapped song, else the first allowed one after it, else the first of all). Null when none may play.
     */
    fun queue(mode: ExplicitContent, songs: List<Song>, start: Int): Pair<List<Song>, Int>? {
        if (mode == ExplicitContent.SHOW || songs.none { it.explicit }) return songs to start
        val kept = songs.withIndex().filter { plays(mode, it.value) }
        if (kept.isEmpty()) return null
        val at = kept.indexOfFirst { it.index >= start }.takeIf { it >= 0 } ?: 0
        return kept.map { it.value } to at
    }
}

// ============================================================================ FinishLyric.kt

/**
 * "Finish the lyric" (1.8.5, plan §3.8): a small game on Replay. A line from one of the listener's most played songs
 * shows with its last word missing (with Chinese or Japanese, its last two characters), and four endings to pick from:
 * the real one and endings of other lines, from the same song first, then from the other songs. A round is [ROUND]
 * questions, each from a different song.
 *
 * Only lyrics already saved on the phone go in (the screen loads them with no lyric service asked); this part is the
 * pure game: which lines can be asked, the choices and the round, all from a seeded [Random] so a round can be rebuilt
 * the same after the screen turns.
 */
object FinishLyric {
    /** Questions in a round, each from its own song: fewer songs than this with lines that can be asked, no game. */
    const val ROUND = 5
    /** Choices per question: the right ending and three others. */
    const val CHOICES = 4
    /** Fewest words a line needs (in languages written with spaces), so there's something to go on. */
    const val MIN_WORDS = 4
    /** Fewest letters a line needs in Chinese or Japanese, where the ending is its last [CJK_ENDING] characters. */
    const val MIN_CJK_LETTERS = 6
    const val CJK_ENDING = 2
    /** Longer lines are run-ons (a whole verse on one line) or not lyrics at all. */
    const val MAX_LINE = 100
    /** A "word" longer than this is a phrase in a script written without spaces (Thai), not a word. */
    const val MAX_WORD = 14

    /** One played song with its saved lyrics, as plain lines. */
    data class SongLyrics(
        val songId: String,
        val title: String,
        val artist: String,
        val thumbnail: String?,
        val lines: List<String>,
    )

    /** How a line's ending was cut: the last word, or (no spaces between words) the last characters. */
    enum class Mode { WORD, CHARS }

    /** A line that can be asked: [prompt] shown, [ending] to find. */
    data class Blank(val prompt: String, val ending: String, val mode: Mode, val script: String) {
        /** The ending as compared: no case, accents or punctuation. */
        val key: String = norm(ending)
    }

    data class Question(val song: SongLyrics, val prompt: String, val answer: String, val choices: List<String>) {
        val answerIndex: Int get() = choices.indexOf(answer)
    }

    private val censoredWord = Regex("[*#]{2,}")
    private val notes = Regex("[♪♫♬♩🎵🎶]")
    private val bracketed = Regex("^[\\[(（【{<].*[\\])）】}>]$")
    private val trailingAside = Regex("\\s*[(（][^()（）]*[)）]\\s*$")
    private val instrumental = Regex(
        "^\\W*(instrumental|interlude|intro|outro|solo|guitar solo|music|musica|música|musique|break|instrumental break|间奏|間奏|前奏|尾奏)\\W*$",
        RegexOption.IGNORE_CASE,
    )
    /** Credit lines some sources put on top ("作词 : …", "Written by: …", "Produced by …"). */
    private val credit = Regex(
        "^\\s*(written|lyrics|lyricist|words|music|composer|composed|producer|produced|arranged|arranger|mixed|mastered|vocals)" +
            "(\\s+by)?\\s*[:：]|^\\s*(written|lyrics|music|composed|produced|arranged|mixed|mastered)\\s+by\\b",
        RegexOption.IGNORE_CASE,
    )
    private val cjkCredit = Regex("^\\s*(作词|作詞|作曲|编曲|編曲|制作|製作|监制|監製|混音|母带|和声|吉他|贝斯|鼓|演唱|原唱|出品|词|詞|曲|작사|작곡|편곡)[^:：]{0,12}[:：]")
    /** Leftovers of web pages in plain lyrics (Genius): "123 Contributors", "…Embed", "You might also like". */
    private val pageJunk = Regex("\\d+\\s*Contributors|Embed$|^You might also like|^See .* Live$|Lyrics$", RegexOption.IGNORE_CASE)

    /** A word or ending as compared: lower case, no accents or marks, letters and digits only. */
    fun norm(s: String): String = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").filter { it.isLetterOrDigit() }

    /** A whole line as compared (for repeats): as [norm], with single spaces between the words kept. */
    fun normLine(s: String): String = s.split(Regex("\\s+")).map(::norm).filter { it.isNotEmpty() }.joinToString(" ")

    private fun isMark(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }

    /** Part of a word: a letter, a digit, or a mark on a letter (Hindi's vowel signs, Arabic's short vowels). */
    private fun wordy(cp: Int): Boolean = Character.isLetterOrDigit(cp) || isMark(cp)

    private fun isCjk(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
        else -> false
    }

    /** The script a word is written in ("LATIN", "ARABIC", "CJK"…), so choices are never in another one. */
    fun scriptOf(word: String): String {
        val cp = word.codePoints().filter { Character.isLetter(it) }.findFirst().orElse(-1)
        if (cp < 0) return "NONE"
        return if (isCjk(cp)) "CJK" else Character.UnicodeScript.of(cp).name
    }

    /** Whether [text] reads right to left (its first strong letter is Hebrew, Arabic and the like). */
    fun isRtl(text: String): Boolean {
        for (ch in text) when (Character.getDirectionality(ch)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        }
        return false
    }

    /** [line] as a question, or null when it can't fairly be one (too short, a marker, a credit, starred out…). */
    fun blank(line: String): Blank? {
        var t = line.trim()
        if (t.isEmpty() || t.length > MAX_LINE) return null
        if (notes.containsMatchIn(t) || bracketed.matches(t) || instrumental.matches(t)) return null
        if (t.endsWith(":") || t.endsWith("：") || credit.containsMatchIn(t) || cjkCredit.containsMatchIn(t) || pageJunk.containsMatchIn(t)) return null
        if (censoredWord.containsMatchIn(t) || Uncensor.isStarred(t)) return null
        // Background vocals at the end ("…tonight (tonight)") aren't the line's ending.
        t = t.replace(trailingAside, "").trim()
        if (t.isEmpty()) return null
        // The end of the line without its closing punctuation.
        var end = t.length
        while (end > 0 && !wordy(t.codePointBefore(end))) end -= Character.charCount(t.codePointBefore(end))
        if (end == 0) return null
        val body = t.substring(0, end)
        val lastCp = body.codePointBefore(body.length)
        if (isCjk(lastCp)) {
            // Chinese and Japanese have no spaces between words: the last characters, when they're all CJK letters.
            if (body.codePoints().filter { Character.isLetter(it) }.count() < MIN_CJK_LETTERS) return null
            var cut = body.length
            repeat(CJK_ENDING) {
                if (cut == 0) return null
                val cp = body.codePointBefore(cut)
                if (!isCjk(cp) || !Character.isLetter(cp)) return null
                cut -= Character.charCount(cp)
            }
            val prompt = body.substring(0, cut).trimEnd()
            if (prompt.none { it.isLetter() }) return null
            return Blank(prompt, body.substring(cut), Mode.CHARS, "CJK")
        }
        val words = body.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size < MIN_WORDS) return null
        // The last word without the punctuation around it ("\"home" → "home"); apostrophes inside stay ("lovin'" keeps
        // its own end, which went with the closing punctuation, so it's "lovin").
        val raw = words.last()
        var s = 0
        while (s < raw.length && !Character.isLetterOrDigit(raw.codePointAt(s))) s += Character.charCount(raw.codePointAt(s))
        val ending = raw.substring(s)
        // Two letters at least (a vowel sign in Hindi or a mark in Arabic counts with its letter); not a whole phrase.
        if (ending.codePoints().filter { Character.isLetter(it) || isMark(it) }.count() < 2 || ending.none { it.isLetter() }) return null
        if (ending.codePointCount(0, ending.length) > MAX_WORD) return null
        val prompt = body.substring(0, body.length - ending.length).trimEnd()
        if (prompt.count { it.isLetter() } < 2) return null
        return Blank(prompt, ending, Mode.WORD, scriptOf(ending))
    }

    /**
     * The lines of one song that can be asked: each line once however often it's sung (a chorus is asked once), and
     * never a line whose start is sung with another ending elsewhere in the song (both endings would be right).
     */
    fun usable(lines: List<String>): List<Blank> {
        val all = lines.mapNotNull { l -> blank(l)?.let { normLine(l.trim()) to it } }
        val endingsByPrompt = all.groupBy({ normLine(it.second.prompt) }, { it.second.key })
        val seen = HashSet<String>()
        return all.filter { (lineKey, b) ->
            endingsByPrompt[normLine(b.prompt)].orEmpty().toSet().size == 1 && b.key.isNotEmpty() && seen.add(lineKey)
        }.map { it.second }
    }

    private fun group(b: Blank) = "${b.mode}|${b.script}"

    private class Pool(songs: List<SongLyrics>) {
        val blanks: List<Pair<SongLyrics, List<Blank>>> = songs.map { it to usable(it.lines) }
        /** Every distinct ending by script and kind, with the songs it comes from, in a fixed order. */
        val endings: Map<String, List<Pair<String, Blank>>> = LinkedHashMap<String, MutableList<Pair<String, Blank>>>().also { m ->
            val seen = HashSet<String>()
            for ((song, bs) in blanks) for (b in bs) if (seen.add(group(b) + "|" + b.key)) m.getOrPut(group(b)) { mutableListOf() }.add(song.songId to b)
        }

        /** The other endings [b] could be given, the same song's first, in [random] order within each; distinct. */
        fun others(song: SongLyrics, b: Blank, random: Random): List<String> {
            // [endings] holds each ending once already, so these differ from each other and from the answer.
            val same = endings[group(b)].orEmpty().filter { it.second.key != b.key }
            val own = same.filter { it.first == song.songId }.map { it.second.ending }
            val rest = same.filter { it.first != song.songId }.map { it.second.ending }
            return own.shuffled(random) + rest.shuffled(random)
        }

        /** [bs] that have enough other endings in their script to choose from (theirs is in the list once too). */
        fun askable(bs: List<Blank>) = bs.filter { endings[group(it)].orEmpty().size - 1 >= CHOICES - 1 }
    }

    /** How many of [songs] have a line that can be asked with enough other endings to choose from. */
    fun playableSongs(songs: List<SongLyrics>): Int = Pool(songs).let { p -> p.blanks.count { (_, bs) -> p.askable(bs).isNotEmpty() } }

    /** Whether there's enough for a whole round (the card and the game show only then). */
    fun canPlay(songs: List<SongLyrics>): Boolean = playableSongs(songs) >= ROUND

    /**
     * A round: [size] questions from as many different songs, picked and shuffled with [random]. Empty when there
     * aren't enough songs ([canPlay]). The same [random] seed gives the same round.
     */
    fun round(songs: List<SongLyrics>, random: Random, size: Int = ROUND): List<Question> {
        val pool = Pool(songs)
        val playable = pool.blanks.mapNotNull { (s, bs) -> pool.askable(bs).takeIf { it.isNotEmpty() }?.let { s to it } }
        if (playable.size < size) return emptyList()
        return playable.shuffled(random).take(size).map { (song, bs) ->
            val b = bs[random.nextInt(bs.size)]
            val choices = (pool.others(song, b, random).take(CHOICES - 1) + b.ending).shuffled(random)
            Question(song, b.prompt, b.ending, choices)
        }
    }

    /** Right answers in [picks] (the chosen choice per question; null for none). */
    fun score(questions: List<Question>, picks: List<Int?>): Int =
        questions.indices.count { i -> picks.getOrNull(i) != null && picks[i] == questions[i].answerIndex }
}

// ============================================================================ HistoryRemoval.kt

/**
 * "Remove from history" (#469): takes plays out of this phone's history by their own ids (one play, not every play of the
 * song), keeping them for Undo exactly as they were. Only Prism's own plays (`play_events`); brought-in histories are
 * managed on their own page.
 *
 * What counts plays reads them from the database as it needs them (Replay, the mixes' "anything new?" check by count,
 * Room's lists), so a removal shows there on its own; Home's Replay card keeps its year for a few minutes and is told
 * by the caller. A kept Rewind of a finished year ([RewindStore]) is not written again: finished years stay as they were.
 */
object HistoryRemoval {
    /** What a removal took: the plays as stored, and the songs' "last played" before it (for Undo). */
    class Removed(val events: List<PlayEventEntity>, val lastPlayed: Map<String, Long>) {
        val count get() = events.size
    }

    private const val CHUNK = 500

    /**
     * Takes the plays [ids] out. A song whose latest play went gets its "last played" from the play before it (0 with
     * none left), so Recently played doesn't keep showing it; one started again later (a skip, kept as started but not as a
     * play) keeps its time. Null when none of them was there.
     */
    suspend fun remove(db: PrismDatabase, ids: Collection<Long>): Removed? {
        if (ids.isEmpty()) return null
        val list = ids.distinct()
        return db.withTransaction {
            val plays = db.plays()
            val events = list.chunked(CHUNK).flatMap { plays.byIds(it) }
            if (events.isEmpty()) return@withTransaction null
            if (list.size == 1) plays.deleteById(list[0]) else list.chunked(CHUNK).forEach { plays.deleteByIds(it) }
            val before = HashMap<String, Long>()
            for ((songId, gone) in events.groupBy { it.songId }) {
                val song = db.songs().get(songId) ?: continue
                before[songId] = song.lastPlayed
                // "Last played" is written as a song starts, its play as it ends: a later time is a later start.
                if (song.lastPlayed > gone.maxOf { it.timestamp }) continue
                db.songs().touch(songId, plays.lastPlayOf(songId) ?: 0L)
            }
            Removed(events, before)
        }
    }

    /** Undo: the same plays back (same ids and all), and each song's "last played" as it was unless it was played since. */
    suspend fun restore(db: PrismDatabase, removed: Removed) {
        db.withTransaction {
            db.plays().reinsert(removed.events)
            for ((songId, at) in removed.lastPlayed) {
                val now = db.songs().get(songId)?.lastPlayed ?: continue
                if (at > now) db.songs().touch(songId, at)
            }
        }
    }
}

// ============================================================================ HistoryRules.kt

/**
 * When a song counts as played (#263, 1.8.1): how long it has to be heard before it's kept in Replay and History. Until
 * 1.8.1 that was always ten seconds, and it stays the default; YouTube Music's own history was told as a song started.
 */
object PlayCount {
    /** Seconds to choose from (0: any play at all, however short). */
    val CHOICES = listOf(0, 5, 10, 30, 60)
    const val DEFAULT_SEC = 10

    /** Whether [heardMs] of a song is a play under [seconds]. */
    fun counts(heardMs: Long, seconds: Int): Boolean = if (seconds <= 0) heardMs > 0 else heardMs >= seconds * 1000L

    /**
     * How long a song is heard before YouTube Music's history is told of it: at once (as before 1.8.1), or, with "Same
     * for your YouTube Music history" on, when it counts here too ([counts]), so a song skipped at once is in neither.
     */
    fun accountAfterMs(prefs: BehaviorPrefs): Long = if (prefs.playCountOnAccount) prefs.playCountSeconds.coerceAtLeast(0) * 1000L else 0L

    /** "Any time", "5 s", "1 min". */
    fun label(seconds: Int): String = when {
        seconds <= 0 -> tr(R.string.hist_count_any)
        seconds % 60 == 0 -> tr(R.string.hist_count_minutes, seconds / 60)
        else -> tr(R.string.hist_count_seconds, seconds)
    }
}

/**
 * Pausing history (#296, 1.8.1): for a while, or until it's turned back on, nothing Prism keeps of what you play or
 * search is written: no plays for Replay, Rewind and History, no "last played" for Recently played, no recent searches
 * or "Recently opened", and (signed in) no plays sent to your YouTube Music history. Like Spotify's private session,
 * Last.fm gets no scrobbles or "now playing" meanwhile, and skipped suggestions aren't learned from: a pause leaves no
 * trace anywhere. Likes are still likes (and loved on Last.fm when that's on): they're something you did on purpose.
 * What's already kept stays.
 */
object HistoryPause {
    /** Paused until turned back on. */
    const val FOREVER = Long.MAX_VALUE

    enum class Choice(val hours: Int) {
        OFF(0), HOUR(1), DAY(24), UNTIL_ON(-1);

        val label: String get() = when (this) {
            OFF -> tr(R.string.off)
            HOUR -> tr(R.string.hist_pause_hour)
            DAY -> tr(R.string.hist_pause_day)
            UNTIL_ON -> tr(R.string.hist_pause_until_on)
        }
    }

    /** The time a [choice] made at [now] pauses history until (0: not paused). */
    fun until(choice: Choice, now: Long): Long = when (choice) {
        Choice.OFF -> 0L
        Choice.UNTIL_ON -> FOREVER
        else -> now + choice.hours * 3_600_000L
    }

    fun isPaused(until: Long, now: Long = System.currentTimeMillis()): Boolean = until > now

    /** Which choice [until] reads as now (a timed pause shows as the shortest choice that still covers what's left). */
    fun choiceOf(until: Long, now: Long = System.currentTimeMillis()): Choice = when {
        !isPaused(until, now) -> Choice.OFF
        until == FOREVER -> Choice.UNTIL_ON
        until - now <= Choice.HOUR.hours * 3_600_000L -> Choice.HOUR
        else -> Choice.DAY
    }

    /** Whether [prefs] pause history now. */
    fun paused(prefs: BehaviorPrefs, now: Long = System.currentTimeMillis()): Boolean = isPaused(prefs.historyPausedUntil, now)

    /**
     * Whether a play heard for [heardMs] is kept in Prism's history: not paused, and long enough ([PlayCount]). Podcast
     * episodes never are (Replay is about music).
     */
    fun keepsPlay(prefs: BehaviorPrefs, heardMs: Long, episode: Boolean, now: Long = System.currentTimeMillis()): Boolean =
        !episode && !paused(prefs, now) && PlayCount.counts(heardMs, prefs.playCountSeconds)
}

// ============================================================================ HistorySearch.kt

/**
 * Searching Library → History (#469): the whole of this phone's history, not only the plays shown so far. Each played
 * song's names (title, artists, album) are read once into an [Index] (a few thousand short rows even for years of
 * listening), matched in Kotlin as the Library tabs match (every word, without minding capitals or accents), and the
 * matching songs' plays are read from the database, newest first.
 */
object HistorySearch {
    /** Ids per `IN (…)`: well under SQLite's 999 variables on older Androids. */
    private const val CHUNK = 500

    /** The played songs with their names lowered and without accents, ready to match as one types. */
    class Index(songs: List<PlayedSongNames>) {
        internal val ids = Array(songs.size) { songs[it].id }
        internal val hays = Array(songs.size) { i ->
            val s = songs[i]
            listOfNotNull(s.title, s.artistName, s.albumTitle).joinToString(" ") { LibrarySearch.norm(it) }
        }
        internal val raw = Array(songs.size) { i -> songs[i].let { listOfNotNull(it.title, it.artistName, it.albumTitle).joinToString(" ") } }
        val size get() = ids.size
    }

    /** The ids of the songs [query] finds: every word anywhere in the names (a search of only punctuation as typed). */
    fun match(index: Index, query: String): List<String> {
        val words = LibrarySearch.norm(query).split(' ').filter { it.isNotBlank() }
        val plain = query.trim()
        if (words.isEmpty() && plain.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (i in index.ids.indices) {
            val hit = if (words.isEmpty()) index.raw[i].contains(plain, ignoreCase = true) else words.all { it in index.hays[i] }
            if (hit) out += index.ids[i]
        }
        return out
    }

    /** The latest [limit] plays of [songIds], newest first, in chunks the database takes. */
    suspend fun rows(dao: PlayEventDao, songIds: List<String>, limit: Int, minMs: Long = 0): List<HistoryRow> {
        if (songIds.isEmpty()) return emptyList()
        val all = songIds.chunked(CHUNK).flatMap { dao.historyOf(it, limit, minMs) }
        return if (songIds.size <= CHUNK) all else all.sortedByDescending { it.playedAt }.take(limit)
    }

    /**
     * One search box's worth: keeps the [Index] until the history changes ([version], the unfiltered list's latest
     * emission: a new play or a removal), so typing only matches.
     */
    class Searcher(private val dao: PlayEventDao, private val minMs: Long = 0) {
        private var index: Index? = null
        private var at: Any? = null

        suspend fun find(query: String, limit: Int, version: Any?): List<HistoryRow> {
            val idx = index?.takeIf { at === version } ?: Index(dao.playedSongNames(minMs)).also { index = it; at = version }
            return rows(dao, match(idx, query), limit, minMs)
        }
    }
}

// ============================================================================ HomeCache.kt

/**
 * Home as YouTube last sent it (#126): its pages kept on the phone, so the next start shows Home at once while the
 * new one loads behind it, instead of a spinner. Only the account's own Home is kept, and it goes when the account
 * does ([clear], from signing out and switching accounts).
 */
class HomeCache(dir: File) {
    private val file = File(dir, "home/feed.json")

    /** The shelves of the last Home, or null when none is kept. Parsed off the main thread. */
    suspend fun read(): List<Shelf>? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        runCatching { Json.parseToJsonElement(file.readText()).jsonArray.flatMap { Parser.shelves(it) }.distinctBy { it.title } }
            .onFailure { Log.w(TAG, "couldn't read the kept Home", it) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
    }

    suspend fun write(pages: List<JsonObject>) = withContext(Dispatchers.IO) { writeNow(pages) }

    /** [write]'s work, on the calling thread (the tests count what it allocates). */
    internal fun writeNow(pages: List<JsonObject>) {
        if (pages.isEmpty()) return
        runCatching {
            file.parentFile?.mkdirs()
            // Written beside and moved over, so a start never reads half a file.
            val next = File(file.parentFile, "feed.json.new")
            // Streamed to the file (1.8.7.5): JsonElement.toString() makes a string of every object and list inside
            // another, so the whole page is copied again at each level of YouTube's deep nesting. A 1.4 MB Home made
            // about a thousand large strings, 100+ MB, within a second on an A16, each time Home loaded.
            next.bufferedWriter().use { it.appendJson(JsonArray(pages)) }
            if (!next.renameTo(file)) { file.delete(); next.renameTo(file) }
        }.onFailure { Log.w(TAG, "couldn't keep Home", it) }
    }

    fun clear() {
        runCatching { file.delete() }
        runCatching { picksFile.delete() }
    }

    private val picksFile = File(dir, "home/picks.json")

    /**
     * #371: the Quick picks made today for [account], so the next start today shows them at once: making them means
     * waiting on Home and three radios (about 5 s on the reporter's video). Null on another day, or for another account.
     */
    suspend fun readPicks(day: String, account: String): List<Song>? = withContext(Dispatchers.IO) {
        if (!picksFile.exists()) return@withContext null
        runCatching { InnerTube.json.decodeFromString(KeptPicks.serializer(), picksFile.readText()) }
            .onFailure { Log.w(TAG, "couldn't read the kept Quick picks", it) }.getOrNull()
            ?.takeIf { it.day == day && it.account == account }?.songs?.takeIf { it.isNotEmpty() }
    }

    suspend fun writePicks(day: String, account: String, songs: List<Song>) = withContext(Dispatchers.IO) {
        runCatching {
            picksFile.parentFile?.mkdirs()
            val next = File(picksFile.parentFile, "picks.json.new")
            next.writeText(InnerTube.json.encodeToString(KeptPicks.serializer(), KeptPicks(day, account, songs)))
            if (!next.renameTo(picksFile)) { picksFile.delete(); next.renameTo(picksFile) }
        }.onFailure { Log.w(TAG, "couldn't keep Quick picks", it) }
    }

    @kotlinx.serialization.Serializable
    private data class KeptPicks(val day: String, val account: String, val songs: List<Song>)

    private companion object {
        const val TAG = "PrismHome"
    }
}

/** [e] written as [JsonElement.toString] writes it, character for character, without a string made of each part. */
internal fun Appendable.appendJson(e: JsonElement) {
    when (e) {
        is JsonObject -> {
            append('{')
            var first = true
            for ((k, v) in e) {
                if (!first) append(',')
                first = false
                append(JsonPrimitive(k).toString()).append(':')
                appendJson(v)
            }
            append('}')
        }
        is JsonArray -> {
            append('[')
            e.forEachIndexed { i, v -> if (i > 0) append(','); appendJson(v) }
            append(']')
        }
        // A single value: its own text, as toString() gives it (a string quoted and escaped).
        else -> append(e.toString())
    }
}

// ============================================================================ LibraryDownloaded.kt

/**
 * Library's "Downloaded" chip (#537, 1.8.8.5): Songs, Playlists and Albums show only what has downloads, in the order
 * they had. Nothing is read for it: only what Library already knows (the downloads, the playlists kept downloaded, the
 * songs of Prism's own playlists and of the pages kept for offline).
 */
object LibraryDownloaded {
    fun songs(list: List<Song>, done: (String) -> Boolean): List<Song> = list.filter { done(it.id) }

    /** An album with at least one downloaded song, by its id or (another edition's id) by its title. */
    fun <T : BrowseItem> albums(list: List<T>, perId: Map<String, Int>, perTitle: Map<String, Int>, keptWithDownloads: Set<String> = emptySet()): List<T> =
        list.filter { a -> (perId[a.id] ?: 0) > 0 || (perTitle[a.title.lowercase()] ?: 0) > 0 || a.id in keptWithDownloads }

    /**
     * A playlist kept downloaded ([kept], as "Download" keeps it up to date), or one whose songs Prism knows ([songsOf])
     * with at least one of them downloaded.
     */
    fun <T : BrowseItem> playlists(list: List<T>, kept: Set<String>, songsOf: (String) -> List<Song>?, done: (String) -> Boolean): List<T> =
        list.filter { p ->
            PlaylistDownloads.keepKey(p.id) in kept || songsOf(p.id)?.any { done(it.id) } == true
        }
}

// ============================================================================ LibrarySearch.kt

/** What a library search can be narrowed to (1.8.3). */
enum class LibKind { SONG, PLAYLIST, TAG, ARTIST, ALBUM }

/**
 * A library search's filters: one kind (null: every kind), and for songs, liked / downloaded / a file on this phone
 * (all that are on must hold). A song filter on leaves only songs.
 */
data class LibFilter(val kind: LibKind? = null, val liked: Boolean = false, val downloaded: Boolean = false, val onPhone: Boolean = false) {
    val songFlags get() = liked || downloaded || onPhone
    fun allows(k: LibKind) = (kind == null || kind == k) && (!songFlags || k == LibKind.SONG)
}

/** One thing in the library to find: what it is, the names it goes by, and (a song) where it is. */
class LibEntry(
    val kind: LibKind,
    val item: BrowseItem,
    val names: List<String>,
    val liked: Boolean = false,
    val downloaded: Boolean = false,
    val onPhone: Boolean = false,
)

/**
 * Searching your library (1.8.3): songs (liked, downloaded, files on the phone, in your playlists, tagged), playlists,
 * tags, artists and albums, each word typed anywhere in a name, without minding capitals or accents, and in Latin
 * letters for titles in other scripts (#363) once [TitleSpellings] has spelled them.
 */
object LibrarySearch {
    private val MARKS = Regex("\\p{Mn}+")
    // Marks that stay (Hindi's and Bengali's vowel signs) are part of the word, not a gap in it.
    private val NOT_WORDS = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    /** Lower case, accents off, punctuation as spaces ("Beyoncé" → "beyonce", "AC/DC" → "ac dc"). */
    fun norm(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(MARKS, "").replace(NOT_WORDS, " ").trim()

    /**
     * The library's songs as entries, each once: [liked], [downloaded] and [files] say where a song is; [others] are
     * songs that are the listener's some other way (in a playlist, tagged).
     */
    fun songEntries(liked: List<Song>, downloaded: List<Song>, files: List<Song>, others: List<Song>): List<LibEntry> {
        val likedIds = liked.mapTo(HashSet()) { it.id }
        val downIds = downloaded.mapTo(HashSet()) { it.id }
        val fileIds = files.mapTo(HashSet()) { it.id }
        val seen = HashSet<String>()
        return (liked + downloaded + files + others).filter { seen.add(it.id) }.map { s ->
            LibEntry(
                LibKind.SONG, SongItem(s), listOfNotNull(s.title, s.artistText, s.album?.title),
                liked = s.id in likedIds, downloaded = s.id in downIds, onPhone = s.id in fileIds || s.id.startsWith(Song.LOCAL_PREFIX),
            )
        }
    }

    /** An index of [entries] to search as one types, with [spellings] (a name → its Latin spelling) in it too. */
    class Index(val entries: List<LibEntry>, spellings: Map<String, String>) {
        internal val titles = Array(entries.size) { norm(spelled(entries[it].names.first(), spellings)) }
        internal val hays = Array(entries.size) { i -> entries[i].names.joinToString(" ") { norm(spelled(it, spellings)) } }

        private fun spelled(name: String, spellings: Map<String, String>) = spellings[name]?.let { "$name $it" } ?: name
    }

    /**
     * What [query] finds in [index] with [filter], grouped by kind (songs first) and in each, names that start with
     * it first, then those it's all in the title of, then the rest; at most [limit].
     */
    fun find(index: Index, query: String, filter: LibFilter, limit: Int = 500): List<LibEntry> {
        val q = norm(query)
        val words = q.split(' ').filter { it.isNotBlank() }
        val hits = ArrayList<Pair<Int, Int>>()
        for (i in index.entries.indices) {
            val e = index.entries[i]
            if (!filter.allows(e.kind)) continue
            if (filter.liked && !e.liked || filter.downloaded && !e.downloaded || filter.onPhone && !e.onPhone) continue
            val rank = when {
                // Nothing typed (filters alone): everything they let through.
                words.isEmpty() -> if (query.isBlank()) 2 else if (e.names.any { it.contains(query.trim(), ignoreCase = true) }) 1 else null
                !words.all { it in index.hays[i] } -> null
                index.titles[i].startsWith(q) -> 0
                words.all { it in index.titles[i] } -> 1
                else -> 2
            } ?: continue
            hits += i to rank
        }
        return hits.sortedWith(compareBy<Pair<Int, Int>> { index.entries[it.first].kind.ordinal }.thenBy { it.second })
            .take(limit).map { index.entries[it.first] }
    }
}

/**
 * Titles in other scripts spelled in Latin letters for searching (#363), with the phone's engines ([spell]): worked out
 * in the background in small batches when a search wants them (never at start-up), and kept in the `romanized` table so
 * each title is spelled once. [japaneseReady]: whether kanji can be read now (a title spelled without the dictionary is
 * spelled again once it's there).
 */
class TitleSpellings(
    private val dao: RomanizedDao,
    private val scope: CoroutineScope,
    private val japaneseReady: () -> Boolean,
    private val spell: suspend (String) -> String?,
) {
    private val _known = MutableStateFlow<Map<String, String>>(emptyMap())
    /** A title → its Latin spelling, for those spelled so far. */
    val known: StateFlow<Map<String, String>> = _known
    private val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val queue = ConcurrentLinkedQueue<String>()
    @Volatile private var job: Job? = null

    private fun key(text: String) = "title:$VERSION:${if (japaneseReady()) "ja" else "-"}:$text"

    /** Spells those of [titles] in other scripts not spelled yet, in the background. */
    fun want(titles: Collection<String>) {
        titles.forEach { t -> if (Script.foreignIn(t).isNotEmpty() && asked.add(key(t))) queue += t }
        if (queue.isEmpty() || job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            val found = HashMap<String, String>()
            var n = 0
            while (true) {
                val text = queue.poll() ?: break
                val k = key(text)
                val spelled = runCatching { dao.get(k) }.getOrNull()?.content ?: (runCatching { spell(text) }.getOrNull() ?: "").also {
                    // "" too: a title no engine here can spell isn't tried again.
                    runCatching { dao.put(RomanizedEntity(k, it, System.currentTimeMillis())) }
                }
                if (spelled.isNotBlank()) found[text] = spelled
                if (++n % BATCH == 0) {
                    if (found.isNotEmpty()) { _known.value = _known.value + found; found.clear() }
                    delay(PAUSE_MS)
                }
            }
            if (found.isNotEmpty()) _known.value = _known.value + found
        }.also { j ->
            // Titles queued after the loop found it empty, but while the job still counted as active, would wait for the
            // next search: once it's done, it starts again for them (not after a cancel: the scope is closing).
            j.invokeOnCompletion { cause -> if (cause == null && queue.isNotEmpty()) want(emptyList()) }
        }
    }

    companion object {
        const val VERSION = 1
        const val BATCH = 40
        const val PAUSE_MS = 30L
    }
}
