package com.prism.music.data

import android.Manifest
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.prism.music.AppContainer
import com.prism.music.PrismActivity
import com.prism.music.R
import com.prism.music.data.db.PlayEventEntity
import com.prism.music.data.imports.PlayStats
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.Song
import com.prism.music.tr
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * L1 (1.8.8.5, #609): a like or unlike sent to YouTube Music that no sync has seen land yet. Prism keeps it as it is
 * here ([liked]) meanwhile: a sync doesn't take a waiting like away (a like that never reached the account used to be
 * dropped at the next sync, so likes made in Prism vanished), and doesn't bring a waiting unlike back.
 */
@Serializable
data class WaitingLike(val liked: Boolean, val at: Long, val tries: Int = 1, val told: Boolean = false)

object LikeWaiting {
    /** Sends before Prism stops sending one again and says so (once). */
    const val MAX_TRIES = 3

    /**
     * How long an unlike given up on keeps the song unliked here. After that the account's word goes again: liked again
     * in another app, it comes back (kept for good, an unlike that never landed hid the song for ever).
     */
    const val GIVEN_UP_UNLIKE_MS = 7 * 24 * 3_600_000L

    /**
     * What a sync makes of the waiting likes, given the account's liked songs ([remote]):
     * - [still]: what keeps waiting (sent again: one more try; given up: kept here, [WaitingLike.told]);
     * - [resend]: sent again now, (id, liked);
     * - [givenUp]: reached [MAX_TRIES] with this sync and not told yet: the listener is told once.
     * One the account shows as Prism has it has landed and stops waiting. When the list wasn't read to the end
     * ([complete] false), an entry missing from it (like or unlike) may be further down: it waits as it was, with no try counted.
     */
    data class Settle(val still: Map<String, WaitingLike>, val resend: List<Pair<String, Boolean>>, val givenUp: List<String>)

    fun settle(waiting: Map<String, WaitingLike>, remote: Set<String>, now: Long = System.currentTimeMillis(), complete: Boolean = true): Settle {
        val still = LinkedHashMap<String, WaitingLike>()
        val resend = ArrayList<Pair<String, Boolean>>()
        val givenUp = ArrayList<String>()
        for ((id, w) in waiting) {
            val inRemote = id in remote
            if (!complete && !inRemote) { still[id] = w; continue }
            if (w.liked == inRemote) continue // landed
            when {
                w.told -> if (w.liked || now - w.at < GIVEN_UP_UNLIKE_MS) still[id] = w
                w.tries >= MAX_TRIES -> { givenUp += id; still[id] = w.copy(told = true) }
                else -> { resend += id to w.liked; still[id] = w.copy(tries = w.tries + 1) }
            }
        }
        return Settle(still, resend, givenUp)
    }

    /** Likes a sync mustn't take away (still waiting to land, liked here). */
    fun keepLiked(waiting: Map<String, WaitingLike>): Set<String> = waiting.filterValues { it.liked }.keys

    /** Unlikes a sync mustn't bring back (still waiting to land, unliked here). */
    fun keepUnliked(waiting: Map<String, WaitingLike>): Set<String> = waiting.filterValues { !it.liked }.keys
}

// ============================================================================ LikedMerge.kt

/**
 * GitHub #111: a song liked twice, once as the song and once as its music video ("Feel Good Inc." by Gorillaz, De La Soul
 * and its video by Gorillaz), shows once in the liked lists, as the song. Only the lists change: the video stays liked
 * (unlike the song and the video shows again), and nothing is sent to YouTube.
 *
 * A video goes when a liked song is known to be its counterpart ([pairs], song id → video id, as YouTube pairs them while
 * Prism plays), or when one has the same title (once the video's own words and brackets are gone) and an artist in common.
 */
object LikedMerge {
    /** [liked] without the videos whose song is also there, in the same order. */
    fun merge(liked: List<Song>, pairs: Map<String, String> = emptyMap()): List<Song> {
        val videos = liked.filter { it.isVideo }
        if (videos.isEmpty()) return liked
        val songs = liked.filter { !it.isVideo }
        val pairedVideos = songs.mapNotNull { pairs[it.id] }.toSet()
        val byTitle = songs.groupBy { titleKey(it.title) }
        val gone = videos.filter { v ->
            v.id in pairedVideos || videoKeys(v.title).any { k -> byTitle[k].orEmpty().any { s -> shareAnArtist(s, v) } }
        }.map { it.id }.toSet()
        return if (gone.isEmpty()) liked else liked.filter { it.id !in gone }
    }

    private val BRACKETS = Regex("\\(.*?\\)|\\[.*?]")
    private val FEAT = Regex("^(feat|ft|featuring|with)\\b.*", RegexOption.IGNORE_CASE)
    /** "Remastered 2009" is the same recording, freshened: its video is still its video. */
    private val REMASTER = Regex("\\bremaster")
    private val WORDS = Regex("\\b(${YouTubeMusic.VIDEO_WORDS.joinToString("|")})\\b")

    /**
     * A title as a song and its video share it: brackets that only describe the video ("(Official Video)", "[HD]") or
     * credit a guest ("(feat. Pharrell)") go, other words in brackets stay ("(Live at …)" is another recording), and
     * only letters and digits count.
     */
    fun titleKey(title: String): String = title.lowercase()
        .replace(BRACKETS) { m ->
            val inside = m.value.trim('(', ')', '[', ']', ' ')
            if (FEAT.matches(inside) || REMASTER.containsMatchIn(inside) || inside.split(Regex("\\s+")).all { it in YouTubeMusic.VIDEO_WORDS }) " " else m.value
        }
        .replace(Regex("\\s-\\s[^-]*remaster[^-]*$"), " ")
        .replace(Regex("\\s(feat|ft|featuring)\\.?\\s.*$"), " ")
        .replace(WORDS, " ")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")

    /** A video's title as it is, and (for "Artist - Title" uploads) what comes after the dash. */
    private fun videoKeys(title: String): Set<String> =
        setOfNotNull(titleKey(title), title.substringAfter(" - ", "").takeIf { it.isNotBlank() }?.let(::titleKey)).filter { it.isNotEmpty() }.toSet()

    private fun artistKey(name: String) = name.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    /**
     * Each artist a song names, whole ("Gorillaz, De La Soul" as one name is both). VEVO channels name the artist with
     * "VEVO" on the end, and auto-made ones with " - Topic"; those go. Whole names only: a part matched before, so
     * "Love Story" by Taylor Swift Covers was folded into Taylor Swift's (Liked songs counted fewer than the account had),
     * and a channel called just "VEVO" matched everyone.
     */
    private fun artistKeys(song: Song): Set<String> = song.artists.flatMap { it.name.split(',', '&') }
        .map { artistKey(it.replace(TOPIC, "")).removeSuffix("vevo") }.filter { it.isNotEmpty() }.toSet()

    private val TOPIC = Regex("\\s+-\\s+topic\\s*$", RegexOption.IGNORE_CASE)

    private fun shareAnArtist(song: Song, video: Song): Boolean {
        val theirs = artistKeys(video)
        return artistKeys(song).any { it in theirs }
    }
}

// ============================================================================ LikedPlaylist.kt

/**
 * Liked songs as a real YouTube Music playlist (one that can be shared, pinned, opened in other
 * apps), kept up to date by Prism: a song liked anywhere is added to it, an unliked one taken
 * out. Oldest like first, so new likes land at the end. Needs a signed-in account; the playlist
 * id lives in this phone's `liked_playlist` prefs.
 */
class LikedPlaylist(private val c: AppContainer) {
    private val prefs = c.app.getSharedPreferences("liked_playlist", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    /** The playlist kept in step with Liked songs, or null when that's off. */
    val playlistId = MutableStateFlow(prefs.getString("id", null))
    val title = MutableStateFlow(prefs.getString("title", null))
    val syncing = MutableStateFlow(false)
    val lastSynced = MutableStateFlow(prefs.getLong("synced_at", 0))
    val lastError = MutableStateFlow<String?>(null)

    /** Songs known to be in the playlist after the last sync, so a new like is one quick request. */
    private var mirrored: Set<String> = prefs.getStringSet("ids", emptySet())!!.toSet()

    init {
        // A few seconds after likes change (a burst of likes is one update).
        @OptIn(FlowPreview::class)
        c.scope.launch { c.library.likedIds.drop(1).debounce(4_000).collect { if (playlistId.value != null) sync() } }
    }

    /** Oldest like first (any just-liked song the ordered list hasn't caught up with goes last). */
    private fun likedOldestFirst(): List<String> {
        val ordered = c.library.liked.value.asReversed().map { it.id }
        // Files on the phone aren't on YouTube, so they can't go in a YouTube playlist.
        return (ordered + c.library.likedIds.value).distinct().filterNot { it.startsWith(com.prism.music.data.model.Song.LOCAL_PREFIX) }
    }

    /** Makes the playlist from every liked song and starts keeping it up to date. */
    suspend fun create(name: String, privacy: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val ids = likedOldestFirst()
                // Made with the first few, then filled in batches: one huge create request can be refused.
                val id = c.ytm.createPlaylist(name, ids.take(50), tr(R.string.every_song_liked_in_prism_kept), privacy)
                    ?: throw java.io.IOException(tr(R.string.youtube_music_didn_t_make_the))
                if (ids.size > 50) c.ytm.addAllToPlaylist(id, ids.drop(50))
                save(id, name, ids.toSet())
                c.library.created(id, name, ids.size)
                id
            }.onFailure { lastError.value = it.friendlyMessage() }
        }
    }

    /** Stops updating the playlist; with [delete], deletes it from YouTube Music too. */
    suspend fun stop(delete: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val id = playlistId.value ?: return@withLock Result.success(Unit)
            runCatching { if (delete) c.ytm.deletePlaylist(id) }.onSuccess {
                forget()
                if (delete) c.library.refreshCollections()
            }
        }
    }

    /** Called when the playlist itself is deleted elsewhere in Prism. */
    fun forget() {
        playlistId.value = null
        title.value = null
        mirrored = emptySet()
        prefs.edit().clear().apply()
    }

    fun syncInBackground(full: Boolean = false) {
        if (playlistId.value != null) c.scope.launch { sync(full) }
    }

    /**
     * Brings the playlist in line with Liked songs. Usually only the likes since last time are
     * added; a [full] sync (at launch, or when songs were unliked) reads the playlist back first,
     * which also catches changes made to it outside Prism.
     */
    suspend fun sync(full: Boolean = false) = withContext(Dispatchers.IO) {
        if (!c.settings.current.isLoggedIn) return@withContext
        mutex.withLock {
            val id = playlistId.value ?: return@withLock
            val liked = likedOldestFirst()
            val likedSet = liked.toSet()
            // Likes not loaded yet look like "everything was unliked"; never empty the playlist on that.
            if (likedSet.isEmpty()) return@withLock
            syncing.value = true
            try {
                if (!full && (mirrored - likedSet).isEmpty()) {
                    val add = liked.filter { it !in mirrored }
                    if (add.isNotEmpty()) c.ytm.addAllToPlaylist(id, add)
                    save(id, title.value, mirrored + add)
                } else {
                    val slots = c.ytm.playlistSlots(id)
                    val add = liked.filter { it !in slots }
                    val remove = slots.filterKeys { it !in likedSet }.toList()
                    if (remove.isNotEmpty()) c.ytm.removeAllFromPlaylist(id, remove)
                    if (add.isNotEmpty()) c.ytm.addAllToPlaylist(id, add)
                    save(id, title.value, likedSet)
                }
                lastError.value = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError.value = e.friendlyMessage(tr(R.string.couldn_t_update_the_playlist))
            } finally {
                syncing.value = false
            }
        }
    }

    private fun save(id: String, name: String?, ids: Set<String>) {
        mirrored = ids
        val now = System.currentTimeMillis()
        playlistId.value = id
        title.value = name
        lastSynced.value = now
        prefs.edit().putString("id", id).putString("title", name).putStringSet("ids", ids).putLong("synced_at", now).apply()
    }
}

// ============================================================================ LinkHandling.kt

/**
 * YouTube Music links opening in Prism (Reddit R10). The manifest asks for music.youtube.com, but from Android 12 an app
 * that doesn't own a website only opens its links once the listener turns them on in Prism's "Open by default" page.
 */
object LinkHandling {
    private const val HOST = "music.youtube.com"

    /** Whether tapped music.youtube.com links open in Prism; null below Android 12 (there the phone asks each time). */
    fun opensYouTubeMusicLinks(context: Context): Boolean? {
        if (Build.VERSION.SDK_INT < 31) return null
        val dvm = context.getSystemService(android.content.pm.verify.domain.DomainVerificationManager::class.java) ?: return null
        val state = runCatching { dvm.getDomainVerificationUserState(context.packageName) }.getOrNull() ?: return null
        if (!state.isLinkHandlingAllowed) return false
        return state.hostToStateMap[HOST]?.let {
            it == android.content.pm.verify.domain.DomainVerificationUserState.DOMAIN_STATE_SELECTED ||
                it == android.content.pm.verify.domain.DomainVerificationUserState.DOMAIN_STATE_VERIFIED
        } ?: false
    }

    /** Prism's "Open by default" page (Android 12+), else its app info page. */
    fun openSettings(context: Context) {
        val pkg = Uri.parse("package:${context.packageName}")
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, pkg))
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
        }
        for (i in intents) {
            try {
                context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
    }
}

// ============================================================================ MilestoneWatch.kt

/** A milestone with what it's about, ready to show: the song's title and cover for a song's plays. */
data class ShownMilestone(val milestone: Milestone, val text: String, val thumbnail: String?, val fresh: Boolean)

/**
 * Milestones for Replay's list and for the notice (1.8.5). They're read from the history ([Milestones.of]); kept here
 * is only when they were first looked at on this phone (earlier ones aren't news) and which have been seen.
 */
class MilestoneWatch internal constructor(
    /** What Replay counts, asked anew each time ("Count history from" can change). */
    private val stats: () -> PlayStats,
    prefsOf: () -> SharedPreferences,
    /** Whether the notice is turned on. */
    private val on: () -> Boolean,
    /** Posts the notice with this text. */
    private val notify: (String) -> Unit,
    private val scope: CoroutineScope,
) {
    constructor(c: AppContainer) : this(
        stats = { c.imports.replay() },
        prefsOf = { c.app.getSharedPreferences("milestones", Context.MODE_PRIVATE) },
        on = { c.settings.current.behavior.milestoneNotify },
        notify = { text -> Notifications.post(c.app, Notifications.REPLAY_NEWS, 5300, tr(R.string.ms_new), text, "prism://replay") },
        scope = c.scope,
    )

    private val prefs by lazy(prefsOf)

    /** When milestones were first looked at here: set on the first look, so years of history don't arrive as news. */
    private fun since(now: Long): Long = prefs.getLong(SINCE, 0L).takeIf { it > 0 } ?: now.also { prefs.edit().putLong(SINCE, it).apply() }
    private fun seen(): Set<String> = prefs.getStringSet(SEEN, emptySet()).orEmpty()

    /** Every milestone in what Replay counts, newest first, with the words to show. */
    suspend fun all(now: Long = System.currentTimeMillis()): List<ShownMilestone> = withContext(Dispatchers.IO) {
        val stats = stats()
        val songs = stats.topSongs(0, now, MAX_SONGS).associateBy { it.songId }
        val events = stats.events(0, now)
        val since = since(now)
        val seen = seen()
        Milestones.of(events, now = now) { songs[it]?.artistName?.substringBefore(", ") }
            .asReversed()
            .mapNotNull { m ->
                val song = m.songId?.let { songs[it] }
                // A song's plays without the song (an imported play not matched yet) has nothing to show.
                if (m.kind == MilestoneKind.SONG_PLAYS && song == null) null
                else ShownMilestone(m, line(m, song?.title), song?.thumbnail, fresh = m.at > since && m.key !in seen)
            }
    }

    /** The list was opened: what's in it now is seen. */
    fun markSeen(shown: List<ShownMilestone>) {
        val fresh = shown.filter { it.fresh }.map { it.milestone.key }
        if (fresh.isNotEmpty()) prefs.edit().putStringSet(SEEN, seen() + fresh).apply()
    }

    @Volatile private var lastCheck = 0L

    /**
     * After a play is saved: with the notice turned on, and not more than once in [CHECK_EVERY_MS], looks for a
     * milestone reached since the last look and tells about it. The whole history is read only when a play may have
     * reached one, or once a day ([mayHaveNews]). Off (as it comes), nothing is read at all.
     */
    fun afterPlay(now: Long = System.currentTimeMillis()) {
        if (!on()) return
        if (now - lastCheck < CHECK_EVERY_MS) return
        lastCheck = now
        scope.launch(Dispatchers.IO) { runCatching { tell(now) } }
    }

    internal suspend fun tell(now: Long, zone: ZoneId = ZoneId.systemDefault()): List<ShownMilestone> {
        if (!mayHaveNews(now, zone)) return emptyList()
        val fresh = all(now).filter { it.fresh }
        if (fresh.isEmpty()) return fresh
        markSeen(fresh)
        // One notice: the newest, and how many more.
        val text = fresh.first().text + if (fresh.size > 1) " " + tr(R.string.ms_and_more, fresh.size - 1) else ""
        notify(text)
        return fresh
    }

    /**
     * Whether the whole history is worth reading now: the plays since the last look could have reached a song's, the
     * hours' or the songs' next mark ([Milestones.mayHaveReached], a few counts in SQLite), or it's the day's first look
     * (streaks and the year's artist, which no cheap count shows, are looked at once a day). The very first look only
     * notes the time: nothing before it is news.
     */
    private suspend fun mayHaveNews(now: Long, zone: ZoneId): Boolean {
        val looked = prefs.getLong(LOOKED, 0L)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
        val daily = prefs.getLong(DAY, Long.MIN_VALUE) != today
        prefs.edit().putLong(LOOKED, now).putLong(DAY, today).apply()
        if (looked <= 0L) { since(now); return false }
        if (daily) return true
        val s = stats()
        val new = s.events(looked + 1, now)
        if (new.isEmpty()) return false
        val totalMs = s.totalMs(0, now)
        val beforeMs = totalMs - new.sumOf { it.playedMs }
        val songs = s.songCount(0, now)
        val songsBefore = s.songCount(0, looked)
        if (Milestones.mayHaveReached(0, beforeMs, totalMs, songsBefore, songs)) return true
        // Each song played since: any of its plays since then could be a mark (a song played twice may pass one between).
        return new.filter { it.songId.isNotEmpty() }.groupingBy { it.songId }.eachCount().any { (id, k) ->
            val n = s.playsOf(id, now)
            (n - k + 1..n).any { it in Milestones.SONG_PLAYS }
        }
    }

    companion object {
        private const val SINCE = "since"
        private const val SEEN = "seen"
        /** When the notice last looked (the plays after it are the ones the cheap check asks about), and on which day. */
        private const val LOOKED = "looked"
        private const val DAY = "looked_day"
        private const val MAX_SONGS = 100_000
        const val CHECK_EVERY_MS = 30 * 60_000L

        /** What a milestone says: "You've played Song 100 times", "500 hours of music". */
        fun line(m: Milestone, songTitle: String?): String = when (m.kind) {
            MilestoneKind.SONG_PLAYS -> tr(R.string.ms_song_plays, songTitle ?: "", m.value)
            MilestoneKind.HOURS -> tr(R.string.ms_hours, m.value)
            MilestoneKind.SONGS -> tr(R.string.ms_songs, m.value)
            MilestoneKind.STREAK -> tr(R.string.ms_streak, m.value)
            MilestoneKind.TOP_ARTIST -> tr(R.string.ms_top_artist, m.subject ?: "", m.value)
        }
    }
}

// ============================================================================ Milestones.kt

/** What a [Milestone] marks. */
enum class MilestoneKind {
    /** A song's Nth play ([Milestone.songId] is the song). */
    SONG_PLAYS,
    /** N hours listened in all. */
    HOURS,
    /** N different songs played. */
    SONGS,
    /** N days in a row with music, the first time a run got that long. */
    STREAK,
    /**
     * An artist is the most-listened one of [Milestone.value] (a year); [Milestone.subject] is the artist. The current
     * year's only from December on ([Milestones.of]).
     */
    TOP_ARTIST,
}

/**
 * A moment worth marking in the listener's history (1.8.5): [value] is the number reached (plays, hours, songs, days) or
 * the year for [MilestoneKind.TOP_ARTIST], [at] when it was reached.
 */
data class Milestone(val kind: MilestoneKind, val value: Int, val at: Long, val songId: String? = null, val subject: String? = null) {
    /** The same milestone however often the history is read again (what "seen" and "told about" are kept by). */
    val key: String get() = "${kind.name}:$value:${songId ?: subject ?: ""}"
}

/**
 * Milestones are read from the history each time, never stored: one pass over the plays in order. So turning a "Count
 * history from" source on or off, taking a play out of the history, or restoring a backup can't leave one that is no
 * longer true, and a first run after updating has nothing to backfill. Only what's been seen is kept ([Milestones.fresh]).
 */
object Milestones {
    val SONG_PLAYS = listOf(25, 50, 100, 250, 500, 1000, 2500)
    val HOURS = listOf(10, 50, 100, 250, 500, 1000, 2500, 5000, 10000)
    val SONGS = listOf(100, 500, 1000, 2500, 5000, 10000, 25000)
    val STREAKS = listOf(7, 30, 100, 365)
    /** An artist leads a year only with at least this much listened: the first song of January isn't a milestone. */
    const val TOP_ARTIST_MIN_MS = 60 * 60_000L

    /**
     * Every milestone in [events], oldest first. [events] in time order (as [com.prism.music.data.imports.PlayStats.events]
     * gives them). [artistOf] names a song's main artist, for the year's top artist; without it there's none of those.
     * [now] is when they're read: it says which year is still going.
     */
    fun of(
        events: List<PlayEventEntity>,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Long = System.currentTimeMillis(),
        artistOf: (String) -> String? = { null },
    ): List<Milestone> {
        val out = ArrayList<Milestone>()
        val plays = HashMap<String, Int>()
        var totalMs = 0L
        var hoursAt = 0
        var songsAt = 0
        var streaksAt = 0
        var run = 0
        var lastDay: LocalDate? = null
        // The year's leader: who, and when they took the lead. One milestone a year, for whoever leads at its end (or now).
        var year = Int.MIN_VALUE
        val artistMs = HashMap<String, Long>()
        var leader: String? = null
        var leaderSince = 0L
        // This year's leader is only the year's top artist in its last month: before December it's no milestone (no
        // notice at the first hour, nor at each change of leader); in December it's reached on the 1st, or when they took
        // the lead after it. Past years are whoever led at the end, since they took the lead.
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val december = today.withMonth(12).withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
        fun closeYear() {
            val who = leader ?: return
            when {
                year < today.year -> out += Milestone(MilestoneKind.TOP_ARTIST, year, leaderSince, subject = who)
                year == today.year && today.monthValue == 12 -> out += Milestone(MilestoneKind.TOP_ARTIST, year, maxOf(leaderSince, december), subject = who)
            }
        }

        for (e in events) {
            // An imported play not matched to a song yet ("") is listening time and a day with music, but no song.
            if (e.songId.isNotEmpty()) {
                val n = (plays[e.songId] ?: 0) + 1
                plays[e.songId] = n
                if (n in SONG_PLAYS) out += Milestone(MilestoneKind.SONG_PLAYS, n, e.timestamp, songId = e.songId)
            }

            totalMs += e.playedMs
            while (hoursAt < HOURS.size && totalMs >= HOURS[hoursAt] * 3_600_000L) out += Milestone(MilestoneKind.HOURS, HOURS[hoursAt++], e.timestamp)
            while (songsAt < SONGS.size && plays.size >= SONGS[songsAt]) out += Milestone(MilestoneKind.SONGS, SONGS[songsAt++], e.timestamp)

            val t = Instant.ofEpochMilli(e.timestamp).atZone(zone)
            val day = t.toLocalDate()
            if (day != lastDay) {
                run = if (lastDay != null && lastDay.plusDays(1) == day) run + 1 else 1
                lastDay = day
                while (streaksAt < STREAKS.size && run >= STREAKS[streaksAt]) out += Milestone(MilestoneKind.STREAK, STREAKS[streaksAt++], e.timestamp)
            }

            if (t.year != year) {
                closeYear()
                year = t.year; artistMs.clear(); leader = null
            }
            val artist = artistOf(e.songId)?.takeIf { it.isNotBlank() } ?: continue
            val ms = (artistMs[artist] ?: 0) + e.playedMs
            artistMs[artist] = ms
            if (artist != leader && ms >= TOP_ARTIST_MIN_MS && ms > (leader?.let { artistMs[it] } ?: 0)) {
                leader = artist; leaderSince = e.timestamp
            }
        }
        closeYear()
        return out.sortedBy { it.at }
    }

    /**
     * The ones to tell the listener about: reached after [since] (when milestones were first looked at on this phone, so
     * years of history don't arrive as news) and not among the [seen] keys.
     */
    fun fresh(all: List<Milestone>, since: Long, seen: Set<String>): List<Milestone> = all.filter { it.at > since && it.key !in seen }

    /**
     * Whether a play that brought a song to [songPlays] plays, the total to [totalMs] (from [beforeMs]) could have reached
     * a milestone: the cheap check after each play, so the whole history is only read when there may be news.
     * Streaks and the year's artist are looked at once a day instead ([com.prism.music.data.MilestoneWatch]).
     */
    fun mayHaveReached(songPlays: Int, beforeMs: Long, totalMs: Long, songsBefore: Int, songs: Int): Boolean =
        songPlays in SONG_PLAYS ||
            HOURS.any { beforeMs < it * 3_600_000L && totalMs >= it * 3_600_000L } ||
            SONGS.any { songsBefore < it && songs >= it }
}

// ============================================================================ ModelStore.kt

/**
 * Big data files some features need, downloaded the first time they're used rather than carried in every APK:
 * each one a zip attached to Prism's own GitHub release `models-v1`, checked against its SHA-256 before use, and kept
 * in `filesDir/models` (left out of backups; it can always be downloaded again).
 */
class ModelStore(private val context: Context, private val http: OkHttpClient) {
    enum class Model(val id: String, val file: String, val sha256: String, val bytes: Long, val title: String, /** Its size unpacked on the phone. */ val unpacked: Long) {
        /** Kuromoji's IPADIC dictionary (Apache-2.0 / IPADIC licence): readings for Japanese lyrics' kanji. */
        JAPANESE(
            "ja-ipadic", "ja-ipadic-0.9.0.zip",
            "286c372433219548c20fed47f813a84b334a68a7eb694787369789d8008f0b2a", 13_331_021, tr(R.string.japanese_kanji_readings), 33_443_143,
        ),
        ;

        companion object {
            /** "13 MB download, 33 MB on the phone": the same words wherever the size of [models] is told. */
            fun sizeText(vararg models: Model): String =
                tr(R.string.mb_download_mb_on_the_phone, models.sumOf { it.bytes } / 1_000_000, models.sumOf { it.unpacked } / 1_000_000)
        }
    }

    sealed interface State {
        data object Missing : State
        data class Downloading(val fraction: Float) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val root by lazy { File(context.filesDir, "models") }
    private val _states = MutableStateFlow(Model.entries.associateWith { if (ready(it)) State.Ready else State.Missing })
    val states: StateFlow<Map<Model, State>> = _states
    private val locks = Model.entries.associateWith { Mutex() }

    /** Looks at what's on the phone again (a model removed or put back outside a download). */
    fun refresh() = _states.update { states ->
        states.mapValues { (m, s) -> if (s is State.Downloading) s else if (ready(m)) State.Ready else if (s is State.Failed) s else State.Missing }
    }

    fun dir(m: Model) = File(root, m.id)
    fun ready(m: Model) = File(dir(m), READY).isFile

    /**
     * Downloads, checks and unpacks [m] (once at a time; at once if it's already there). True when it's ready.
     * The download runs on the store's own scope: closing the sheet that started it (and so cancelling the caller)
     * leaves it going, and its state ends up Ready, not "failed", when it finishes (2026-10-20: Sing's engine had
     * downloaded, but Settings still offered to download it).
     */
    suspend fun download(m: Model): Boolean = work.async {
        locks.getValue(m).withLock {
            if (ready(m)) return@withLock true.also { set(m, State.Ready) }
            set(m, State.Downloading(0f))
            val result = runCatching { fetch(m) }
            set(m, if (ready(m)) State.Ready else State.Failed(result.exceptionOrNull()?.message ?: tr(R.string.download_failed)))
            ready(m)
        }
    }.await()

    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Removes [m] from the phone (Settings, to free the space). */
    fun delete(m: Model) {
        dir(m).deleteRecursively()
        set(m, State.Missing)
    }

    fun sizeOnPhone(m: Model): Long = dir(m).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun set(m: Model, s: State) = _states.update { it + (m to s) }

    private fun fetch(m: Model) {
        root.mkdirs()
        val part = File(root, m.file + ".part")
        val req = Request.Builder().url("$BASE/${m.file}").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException(tr(R.string.the_download_answered_http, resp.code))
            val body = resp.body
            val total = body.contentLength().takeIf { it > 0 } ?: m.bytes
            val digest = MessageDigest.getInstance("SHA-256")
            part.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = 0f
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        val f = (done.toFloat() / total).coerceIn(0f, 1f)
                        if (f - shown >= 0.01f) { shown = f; set(m, State.Downloading(f)) }
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (sha != m.sha256) { part.delete(); throw IOException(tr(R.string.the_download_didn_t_check_out)) }
        }
        install(m, part)
    }

    /** Unpacks a checked zip into the model's folder; the ready marker goes last, so a half-unpacked one never counts. */
    internal fun install(m: Model, zip: File) {
        val dir = dir(m)
        dir.deleteRecursively()
        dir.mkdirs()
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = File(e.name).name
                if (e.isDirectory || name.isBlank()) continue
                File(dir, name).outputStream().use { z.copyTo(it) }
            }
        }
        // Native code loaded from here is kept read-only (Android 14 asks that of anything loaded at run time).
        dir.listFiles()?.filter { it.name.endsWith(".so") }?.forEach { it.setWritable(false, false) }
        zip.delete()
        File(dir, READY).writeText(m.sha256)
    }

    private companion object {
        const val BASE = "https://github.com/Yigder/Prism/releases/download/models-v1"
        const val READY = ".ready"
    }
}

// ============================================================================ MoodsCache.kt

/**
 * D40 (1.8.3): YouTube Music's "Moods & genres" page, kept in memory and on the phone for [MAX_AGE_MS]. It was asked for
 * again on every visit (Home, Search and the Moods page each), though it hardly ever changes. Kept per page language
 * ([key]); when YouTube can't be reached, a kept page older than that still shows.
 */
class MoodsCache(dir: File, private val now: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, "home/moods.json")
    private val lock = Mutex()
    @Volatile private var memory: Kept? = null
    /** [memory]'s page as it was read last (1.8.7): each visit parsed the whole kept page again. One reader is assumed. */
    private var read: Pair<Kept, List<*>>? = null

    @Serializable
    private data class Kept(val key: String, val at: Long, val page: String)

    /** The page for [key]: kept while fresh, else [fetch]ed (and kept when it has anything). [parse] reads a page. */
    suspend fun <T> get(key: String, fetch: suspend () -> JsonObject, parse: (JsonObject) -> List<T>): List<T> = lock.withLock {
        val kept = memory?.takeIf { it.key == key } ?: readFile()?.takeIf { it.key == key }?.also { memory = it }
        if (kept != null && now() - kept.at in 0 until MAX_AGE_MS) parsed(kept, parse).let { if (it.isNotEmpty()) return@withLock it }
        val fresh = try { fetch() } catch (e: Exception) {
            // Offline: an old page beats an error.
            if (kept != null) return@withLock parsed(kept, parse)
            throw e
        }
        val shelves = parse(fresh)
        if (shelves.isNotEmpty()) Kept(key, now(), fresh.toString()).also { memory = it; read = it to shelves; writeFile(it) }
        shelves
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> parsed(kept: Kept, parse: (JsonObject) -> List<T>): List<T> =
        read?.takeIf { it.first === kept }?.let { it.second as List<T> }
            ?: parse(Json.parseToJsonElement(kept.page) as JsonObject).also { read = kept to it }

    fun clear() { memory = null; read = null; runCatching { file.delete() } }

    private suspend fun readFile(): Kept? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        runCatching { Json.decodeFromString(Kept.serializer(), file.readText()) }.onFailure { Log.w(TAG, "couldn't read the kept moods", it) }.getOrNull()
    }

    private suspend fun writeFile(k: Kept) = withContext(Dispatchers.IO) {
        runCatching {
            file.parentFile?.mkdirs()
            val next = File(file.parentFile, "moods.json.new")
            next.writeText(Json.encodeToString(Kept.serializer(), k))
            if (!next.renameTo(file)) { file.delete(); next.renameTo(file) }
        }.onFailure { Log.w(TAG, "couldn't keep the moods", it) }
    }

    companion object {
        /** A day: the page changes a few times a year. */
        const val MAX_AGE_MS = 24 * 60 * 60_000L
        private const val TAG = "PrismMoods"
    }
}

// ============================================================================ NetworkState.kt

/**
 * Whether the phone can reach the internet right now, and over what. Offline, Prism shows what it saved (playlists,
 * covers, downloads) instead of waiting on requests that can't go anywhere; on mobile data, data saver applies.
 */
class NetworkState(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    private val _online = MutableStateFlow(read().first)
    /** A network with internet access (see [read]). */
    val online: StateFlow<Boolean> = _online
    private val _metered = MutableStateFlow(read().second)
    /** On mobile data (or another network that charges by use). */
    val metered: StateFlow<Boolean> = _metered

    /**
     * A network with internet that isn't stuck behind a sign-in page counts as online. Android's own check
     * (VALIDATED) isn't required: it fails on some networks that work fine, and Prism would act offline there.
     */
    private fun read(): Pair<Boolean, Boolean> = of(cm?.getNetworkCapabilities(cm.activeNetwork))

    private fun of(caps: NetworkCapabilities?): Pair<Boolean, Boolean> {
        caps ?: return false to true
        return (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) to
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /** [block] runs (on a background thread) each time the phone gets back online. */
    fun onReconnect(block: () -> Unit) { listeners += block }

    private val switch = NetworkSwitch()
    private val _changes = MutableStateFlow(0)
    /**
     * 1.8.7: goes up each time the phone moves to another network or comes back online (not for the first network
     * seen, nor for changes within one network). Playback lifts its blocks on songs that failed on the old one.
     */
    val changes: StateFlow<Int> = _changes

    init {
        // The default network's own capabilities, as the callback hands them over: activeNetwork can lag behind it (seen
        // after Android's system restarted: the phone was back on mobile data, Prism stayed "offline").
        runCatching {
            cm?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(of(caps), network)
                override fun onLost(network: Network) = update(false to true, null)
                override fun onAvailable(network: Network) = update(of(cm.getNetworkCapabilities(network)), network)
            })
        }
    }

    private fun update(state: Pair<Boolean, Boolean>, network: Network?) {
        if (synchronized(switch) { switch.seen(network, state.first) }) _changes.value++
        update(state)
    }

    private fun update(state: Pair<Boolean, Boolean>) {
        val (online, metered) = state
        val back = online && !_online.value
        _online.value = online
        _metered.value = metered
        if (back) listeners.forEach { runCatching { it() } }
    }

    /** True when it's worth trying the network (a fresh check, as the callback can lag a moment behind). */
    fun isOnline(): Boolean = read().first
}

/**
 * Tells a move to another network from the callbacks of one ([NetworkState.changes]): true when the phone is online now
 * and was offline before, or on another network. The first network seen only sets where it starts.
 */
internal class NetworkSwitch {
    private var known = false
    private var current: Any? = null

    fun seen(network: Any?, online: Boolean): Boolean {
        val was = current
        val wasKnown = known
        known = true
        current = if (online) network else null
        return online && wasKnown && was != network
    }
}

// ============================================================================ Notifications.kt

/**
 * Prism's own notifications (besides playback and downloads, which have theirs): each kind has its channel, so the
 * listener can also silence one in Android's settings, and each is off when its switch in Prism's Settings is.
 */
object Notifications {
    const val NEW_RELEASES = "new_releases"
    const val REWIND = "rewind"
    const val RECOGNITION = "recognition"
    const val CONNECT = "connect"
    /** "Time for a fresh Spotify download?" every few months (1.8.1), quiet: no sound, no pop-up. */
    const val IMPORT_REMINDERS = "import_reminders"
    /** The monthly recap and milestones (1.8.5), each off unless its switch is turned on. */
    const val REPLAY_NEWS = "replay_news"

    fun createChannels(context: Context) {
        val nm = NotificationManagerCompat.from(context)
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(IMPORT_REMINDERS, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(tr(R.string.imp_remind_channel)).setDescription(tr(R.string.imp_remind_channel_desc)).build()
        )
        // Pairing codes are wanted on screen at once (the other device is waiting for them).
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CONNECT, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(tr(R.string.prism_connect)).setDescription(tr(R.string.pairing_codes_when_another_device_wants)).build()
        )
        listOf(
            Triple(NEW_RELEASES, tr(R.string.new_releases), tr(R.string.new_music_from_artists_you_follow)),
            Triple(REWIND, tr(R.string.rewind_3), tr(R.string.when_your_year_in_music_is)),
            Triple(RECOGNITION, tr(R.string.song_recognition), tr(R.string.songs_recognized_after_you_were_offline)),
            Triple(REPLAY_NEWS, tr(R.string.replay_news_channel), tr(R.string.replay_news_channel_desc)),
        ).forEach { (id, name, description) ->
            nm.createNotificationChannel(
                NotificationChannelCompat.Builder(id, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(name).setDescription(description).build()
            )
        }
    }

    /** Whether Android lets Prism post at all (the permission on 13+, and notifications not blocked for the app). */
    fun allowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Opens Prism at [link] (a deep link MainActivity understands, e.g. "prism://releases"), or just Prism. */
    fun openIntent(context: Context, link: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, PrismActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (link != null) intent.data = Uri.parse(link)
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Posts a notification on [channel]; quietly does nothing when notifications aren't allowed. */
    fun post(context: Context, channel: String, id: Int, title: String, text: String, link: String?, build: (NotificationCompat.Builder) -> Unit = {}) {
        if (!allowed(context)) return
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openIntent(context, link, id))
            .also(build)
            .build()
        @Suppress("MissingPermission")
        runCatching { NotificationManagerCompat.from(context).notify(channel, id, n) }
    }
}
