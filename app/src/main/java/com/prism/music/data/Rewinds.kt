package com.prism.music.data

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.prism.music.AppContainer
import com.prism.music.BuildConfig
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.db.PrismDatabase
import com.prism.music.data.db.SongEntity
import com.prism.music.data.db.SongPlays
import com.prism.music.data.db.SongTagEntity
import com.prism.music.data.db.SongTraitsEntity
import com.prism.music.data.db.TagSummary
import com.prism.music.data.db.TraitsDao
import com.prism.music.data.db.mergeUploads
import com.prism.music.data.db.toEntity
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeSeen
import com.prism.music.data.innertube.str
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.AlbumRef
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.MoodItem
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.data.prefs.LyricsSource
import com.prism.music.data.stream.PlayerJsSolver
import com.prism.music.data.stream.StreamResolver
import com.prism.music.playback.AudioDiagnostics
import com.prism.music.playback.MusicKey
import com.prism.music.playback.SongShape
import com.prism.music.playback.Tempo
import com.prism.music.tr
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

/**
 * Rewind: the year in music, for every year Prism has history for. The current year's opens on 1 December; a finished
 * year is worked out once and kept ([RewindStore]), so it opens at once and stays the way it was.
 */
class Rewinds(private val c: AppContainer) {
    /** Kept Rewinds, and the rule for when a year is kept or worked out again ([RewindKeeper]). */
    private val keeper = RewindKeeper(RewindStore(File(c.app.filesDir, "rewind")))
    val store: RewindStore get() = keeper.store

    /** Debug builds open the current year's Rewind early, for trying it out. Release builds: 1 December only. */
    val early: Boolean get() = BuildConfig.DEBUG

    fun isOpen(year: Int, now: Long = System.currentTimeMillis()) = RewindCalendar.isOpen(year, now, early = early)

    /** Years with listening, newest first. */
    suspend fun years(): List<Int> = RewindCalendar.years(c.imports.replay().firstEvent(), System.currentTimeMillis())

    /** [year]'s Rewind: as kept, or worked out now (and kept, once the year's over). */
    suspend fun snapshot(year: Int): RewindSnapshot = withContext(Dispatchers.IO) {
        keeper.snapshot(year, c.imports.replay()) { y, stats -> build(y, stats) }
    }

    /** The year that's just ended, kept on the first launch after it (in the background, after start-up settles). */
    suspend fun freezeLastYear() {
        val last = RewindCalendar.yearOf(System.currentTimeMillis()) - 1
        if (store.load(last) != null) return
        val (from, to) = RewindCalendar.bounds(last)
        if (c.db.plays().count(from, to) == 0) return
        runCatching { snapshot(last) }.onFailure { Log.w(TAG, "couldn't freeze Rewind $last", it) }
    }

    private fun SongPlays.song() = Song(
        id = songId, title = title,
        artists = artistName.split(", ").mapIndexed { i, n -> ArtistRef(n, if (i == 0) artistId else null) },
        album = albumTitle?.let { AlbumRef(it) }, durationSec = durationSec, thumbnail = thumbnail,
    )

    suspend fun build(year: Int, dao: com.prism.music.data.imports.PlayStats = c.imports.replay()): RewindSnapshot = withContext(Dispatchers.IO) {
        // The slow, network-bound pieces (a lyric line, the top artist's photo) go first, alongside the counting.
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val (from0, end0) = RewindCalendar.bounds(year, zone)
        val topNow = dao.topSongs(from0, minOf(end0, now), 20).mergeUploads().firstOrNull()
        val lyricJob = async { topNow?.let { lyricLine(it) } }
        val imageJob = async {
            dao.topArtists(from0, minOf(end0, now), 1).firstOrNull()?.let { lead ->
                lead.artistId?.let { id -> withTimeoutOrNull(5_000) { runCatching { c.ytm.artist(id) }.getOrNull() } }
                    // Never another artist's photo, from a song that linked the name to the wrong page (1.8.8); a page
                    // whose title didn't read ("Artist") isn't judged, as in Replay.
                    ?.takeIf { ArtistPhotos.couldBe(it.name, lead.artistName) }?.thumbnail
            }
        }
        RewindBuild.build(
            year, dao, now, zone,
            genresOf = { songs -> c.meta.cachedGenres(songs.map { it.song() }) },
            lyric = { top -> if (top?.songId == topNow?.songId) lyricJob.await() else top?.let { lyricLine(it) } },
            image = { imageJob.await() },
        )
    }

    /** A line from [t], where its best part starts (its chorus, most likely); null without both. */
    private suspend fun lyricLine(t: SongPlays): String? = coroutineScope {
        val song = t.song()
        val start = async { withTimeoutOrNull(5_000) { runCatching { c.bestParts.startMs(song) }.getOrNull() } }
        val lyrics = async { withTimeoutOrNull(8_000) { runCatching { c.lyrics.auto(song) }.getOrNull() }?.takeIf { it.synced } }
        val s = start.await() ?: return@coroutineScope null
        val l = lyrics.await() ?: return@coroutineScope null
        l.lines.filter { !it.isGap && it.text.isNotBlank() }.firstOrNull { it.timeMs >= s - 1_500 }?.text?.trim()?.take(120)
    }

    companion object {
        private const val TAG = "PrismRewind"

        /** The "Your Rewind is ready" notification, 1 December at 10:00 this year (or next, once that's passed). */
        fun schedule(context: Context) {
            val now = System.currentTimeMillis()
            val (target, at) = RewindCalendar.nextNotice(now)
            WorkManager.getInstance(context).enqueueUniqueWork(
                "rewind_$target", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<RewindWorker>().setInitialDelay(at - now, TimeUnit.MILLISECONDS).build(),
            )
        }

        /**
         * Whether [year]'s notice goes out: switched on, not told about [year] already ([toldYear], the last year told:
         * a clock or time zone moved back after the notice lines the same year up again), and a year that's more than a
         * light one in what Replay counts ([yearMs], imported history included when it's counted).
         */
        fun tells(year: Int, on: Boolean, toldYear: Int, yearMs: Long): Boolean = on && toldYear < year && yearMs > StoryParts.LIGHT_MS
    }
}

/** 1 December: tells the listener their Rewind is ready (if they listened this year), then lines up next year's. */
class RewindWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val year = RewindCalendar.yearOf(System.currentTimeMillis())
        val (from, to) = RewindCalendar.bounds(year)
        val prefs = applicationContext.getSharedPreferences("rewind", Context.MODE_PRIVATE)
        // What the story counts: Prism's plays and any imported history counted (an imported-only year has a Rewind too).
        val yearMs = runCatching { c.imports.replay().totalMs(from, to) }.getOrElse { c.db.plays().totalMs(from, to) }
        if (Rewinds.tells(year, c.settings.current.rewindNotification, prefs.getInt(TOLD, 0), yearMs)) {
            prefs.edit().putInt(TOLD, year).apply()
            Notifications.post(
                applicationContext, Notifications.REWIND, 4800 + year % 100, tr(R.string.your_rewind_is_ready_2, year),
                tr(R.string.your_year_in_music_your_top), "prism://rewind/$year",
            )
        }
        Rewinds.schedule(applicationContext)
        return Result.success()
    }

    private companion object { const val TOLD = "told_year" }
}

// ============================================================================ SelfTest.kt

/** Where one check of "Is playback working?" stands. */
enum class CheckStatus { WAITING, RUNNING, OK, PROBLEM, SKIPPED }

/**
 * What one check found. [detail] is a short note for the shared text and the value line (which client worked, how old
 * the sign-in is); [fix] the one plain sentence on what to do, on a problem; [after] the title of the check this one
 * waited on, when it was skipped because that one didn't work.
 */
data class CheckResult(val status: CheckStatus, val detail: String? = null, val fix: String? = null, val after: String? = null) {
    companion object {
        fun ok(detail: String? = null) = CheckResult(CheckStatus.OK, detail)
        fun problem(detail: String? = null, fix: String? = null) = CheckResult(CheckStatus.PROBLEM, detail, fix)
        fun skipped(detail: String? = null) = CheckResult(CheckStatus.SKIPPED, detail)
    }
}

/**
 * One check: [run] says what it found (or throws: a problem). It runs only once every check in [needs] (by [key])
 * worked; otherwise it is skipped. Past [timeoutMs] it is a problem ("took too long") and the rest go on. [fix] is the
 * sentence a problem shows when [run] gives none of its own.
 */
class SelfTestCheck(
    val key: String,
    val title: String,
    val fix: String,
    val needs: List<String> = emptyList(),
    val timeoutMs: Long = 15_000,
    val run: suspend () -> CheckResult,
)

data class SelfTestRow(val check: SelfTestCheck, val result: CheckResult)

/**
 * Settings → Backup & about → "Is playback working?" (1.8.7, plan §9): [checks] one after another, each with its own
 * timeout; one that fails or takes too long does not stop the rest, but the checks that need it are skipped. Pure: what
 * each check asks of the phone or of YouTube is in its [SelfTestCheck.run] (SelfTestChecks builds the real ones), so
 * tests hand in fakes. [work] is where the checks' own work runs (blocking network calls are fine there): a check past its
 * timeout is let go, not waited for.
 */
class SelfTest(private val checks: List<SelfTestCheck>, private val work: CoroutineDispatcher = Dispatchers.IO) {
    /** Runs every check in order; [onUpdate] gets the whole list each time a check starts or ends (and once at first). */
    suspend fun run(onUpdate: (List<SelfTestRow>) -> Unit = {}): List<SelfTestRow> {
        val rows = checks.map { SelfTestRow(it, CheckResult(CheckStatus.WAITING)) }.toMutableList()
        onUpdate(rows.toList())
        val done = HashMap<String, CheckStatus>()
        val scope = CoroutineScope(work + SupervisorJob())
        try {
            checks.forEachIndexed { i, c ->
                val blocked = c.needs.firstOrNull { done[it] != CheckStatus.OK }
                val result = if (blocked != null) {
                    CheckResult(CheckStatus.SKIPPED, after = checks.firstOrNull { it.key == blocked }?.title ?: blocked)
                } else {
                    rows[i] = SelfTestRow(c, CheckResult(CheckStatus.RUNNING))
                    onUpdate(rows.toList())
                    one(scope, c)
                }
                done[c.key] = result.status
                rows[i] = SelfTestRow(c, result)
                onUpdate(rows.toList())
            }
        } finally {
            scope.cancel()
        }
        return rows
    }

    private suspend fun one(scope: CoroutineScope, c: SelfTestCheck): CheckResult {
        val job = scope.async { c.run() }
        val result: CheckResult = try {
            val found = withTimeoutOrNull(c.timeoutMs) { job.await() }
            if (found == null) job.cancel()
            found ?: CheckResult.problem(TIMED_OUT)
        } catch (e: CancellationException) {
            job.cancel()
            // The sheet was closed: stop here. Else the check itself was cancelled inside: that is its problem.
            currentCoroutineContext().ensureActive()
            CheckResult.problem(e.javaClass.simpleName)
        } catch (e: Exception) {
            CheckResult.problem((e.message ?: e.javaClass.simpleName).take(160))
        }
        return if (result.status == CheckStatus.PROBLEM && result.fix == null) result.copy(fix = c.fix) else result
    }

    companion object {
        /** The detail of a check that took longer than its timeout. */
        const val TIMED_OUT = "timed out"
    }
}

// ============================================================================ SelfTestChecks.kt

/**
 * The twelve checks of "Is playback working?" (1.8.7, plan §9), in order, built on a [Probe]: what each asks of the phone
 * or of YouTube. [LiveProbe] is the real one (the pieces playback itself uses); tests hand in fakes. A check that throws
 * is a problem; a check that needs another is skipped when that one didn't work (offline skips everything that goes out).
 */
object SelfTestChecks {
    /**
     * The song the stream, bot and lyrics checks ask about: "Do I Wanna Know?" by Arctic Monkeys, a song every service
     * knows and has for years (WordLyricsLiveTest asks about it too).
     */
    const val SONG_ID = "bpOSxM0rNPM"
    const val SONG_TITLE = "Do I Wanna Know?"
    const val SONG_ARTIST = "Arctic Monkeys"
    const val SONG_ALBUM = "AM"
    const val SONG_SECONDS = 272

    // The checks' keys, for [SelfTestCheck.needs] and the sheet (the battery row's button).
    const val ONLINE = "online"
    const val YOUTUBE = "youtube"
    const val SIGN_IN = "signin"
    const val STREAM = "stream"
    const val FIRST_SECOND = "first_second"
    const val SOLVER = "solver"
    const val BOT = "bot"
    const val PREMIUM = "premium"
    const val LYRICS = "lyrics"
    const val OUTPUT = "output"
    const val BATTERY = "battery"
    const val NOTIFICATIONS = "notifications"

    /** A song's stream link as the resolver gave it: enough to read its start and say which way worked. */
    data class StreamLink(val url: String, val itag: Int, val kbps: Int, val client: String?)

    /** What reading the start of a link got: the HTTP code and how many bytes came. */
    data class Read(val code: Int, val bytes: Int)

    /** Premium's 256 kbps as far as Prism knows: not asked (signed out, or Premium quality off), coming, missing, not known yet. */
    enum class Premium { NOT_ASKED, GETTING, MISSING, NOT_KNOWN }

    /** The sound output in use, in words, and whether the music volume is at zero. */
    data class Output(val name: String, val silent: Boolean)

    /** What the checks ask. Each may block (they run off the main thread) or throw (a problem). */
    interface Probe {
        fun online(): Boolean
        /** Asks YouTube Music something small; throws when it can't be reached. */
        suspend fun youtube()
        fun signedIn(): Boolean
        /** When the sign-in was saved (ms), or null if not known (signed in before 1.8.2.1). */
        fun signedInAt(): Long?
        /** A signed-in request, and YouTube's own word on whether it took it as the account. */
        suspend fun accountSeen(): YouTubeSeen
        suspend fun streamLink(): StreamLink
        suspend fun readStart(link: StreamLink): Read
        /** Solves a made-up signature with YouTube's player script; throws when it can't. */
        suspend fun solver()
        /** Whether YouTube answered a player request with "Sign in to confirm you're not a bot". */
        suspend fun botAsked(): Boolean
        fun premium(): Premium
        /** Whether the lyrics service answered with lyrics for the song. */
        suspend fun lyrics(): Boolean
        fun output(): Output
        fun backgroundAllowed(): Boolean
        fun notificationsAllowed(): Boolean
    }

    /** Premium's formats (AAC 141, Opus 774), as the resolver knows them. */
    private val PREMIUM_ITAGS = setOf(141, 774)

    fun checks(p: Probe): List<SelfTestCheck> {
        // What one check found that a later one reads: the link the 403 check reads the start of.
        var link: StreamLink? = null
        return listOf(
            SelfTestCheck(ONLINE, tr(R.string.selftest_online), tr(R.string.selftest_fix_online), timeoutMs = 5_000) {
                if (p.online()) CheckResult.ok() else CheckResult.problem()
            },
            SelfTestCheck(YOUTUBE, tr(R.string.selftest_youtube), tr(R.string.selftest_fix_youtube), listOf(ONLINE)) {
                p.youtube()
                CheckResult.ok()
            },
            SelfTestCheck(SIGN_IN, tr(R.string.selftest_signin), tr(R.string.selftest_fix_signin), listOf(YOUTUBE)) {
                if (!p.signedIn()) return@SelfTestCheck CheckResult.skipped(tr(R.string.selftest_not_signed_in))
                val age = p.signedInAt()?.let { tr(R.string.selftest_signed_in_on, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it))) }
                val seen = p.accountSeen()
                val detail = listOfNotNull(age, seen.text).joinToString(", ")
                if (seen.signedIn == false) CheckResult.problem(detail) else CheckResult.ok(detail)
            },
            SelfTestCheck(STREAM, tr(R.string.selftest_stream), tr(R.string.selftest_fix_stream), listOf(YOUTUBE), timeoutMs = 30_000) {
                val l = p.streamLink().also { link = it }
                CheckResult.ok("itag ${l.itag}, ${l.kbps} kbps, client ${l.client ?: "?"}")
            },
            SelfTestCheck(FIRST_SECOND, tr(R.string.selftest_first_second), tr(R.string.selftest_fix_first_second), listOf(STREAM)) {
                val l = link ?: return@SelfTestCheck CheckResult.problem("no link")
                val r = p.readStart(l)
                val detail = "HTTP ${r.code}, ${r.bytes} bytes, client ${l.client ?: "?"}"
                if (r.code in 200..299 && r.bytes > 0) CheckResult.ok(detail) else CheckResult.problem(detail)
            },
            // Loading YouTube's player script into its sandbox can take a while on a slow phone.
            SelfTestCheck(SOLVER, tr(R.string.selftest_solver), tr(R.string.selftest_fix_solver), listOf(YOUTUBE), timeoutMs = 90_000) {
                p.solver()
                CheckResult.ok()
            },
            SelfTestCheck(BOT, tr(R.string.selftest_bot), tr(R.string.selftest_fix_bot), listOf(YOUTUBE)) {
                if (p.botAsked()) CheckResult.problem("asked") else CheckResult.ok()
            },
            SelfTestCheck(PREMIUM, tr(R.string.selftest_premium), tr(R.string.selftest_fix_premium), listOf(YOUTUBE)) {
                val l = link
                when {
                    !p.signedIn() -> CheckResult.skipped(tr(R.string.selftest_not_signed_in))
                    l != null && l.itag in PREMIUM_ITAGS -> CheckResult.ok("itag ${l.itag}")
                    else -> when (p.premium()) {
                        Premium.NOT_ASKED -> CheckResult.skipped(tr(R.string.selftest_premium_off))
                        Premium.GETTING -> CheckResult.ok()
                        Premium.MISSING -> CheckResult.problem()
                        Premium.NOT_KNOWN -> CheckResult.skipped(tr(R.string.selftest_premium_not_known))
                    }
                }
            },
            SelfTestCheck(LYRICS, tr(R.string.selftest_lyrics), tr(R.string.selftest_fix_lyrics), listOf(ONLINE)) {
                if (p.lyrics()) CheckResult.ok("LRCLIB") else CheckResult.problem("LRCLIB")
            },
            SelfTestCheck(OUTPUT, tr(R.string.selftest_output), tr(R.string.selftest_fix_output), timeoutMs = 5_000) {
                val o = p.output()
                if (o.silent) CheckResult.problem(o.name) else CheckResult.ok(o.name)
            },
            SelfTestCheck(BATTERY, tr(R.string.selftest_battery), tr(R.string.selftest_fix_battery), timeoutMs = 5_000) {
                if (p.backgroundAllowed()) CheckResult.ok() else CheckResult.problem()
            },
            SelfTestCheck(NOTIFICATIONS, tr(R.string.selftest_notifications), tr(R.string.selftest_fix_notifications), timeoutMs = 5_000) {
                if (p.notificationsAllowed()) CheckResult.ok() else CheckResult.problem()
            },
        )
    }
}

/** The self-test's words: each row's value line, and the text "Share the result" adds to the diagnostics. */
object SelfTestText {
    /** The last result shared, added to what "Share diagnostics" shares while Prism runs (kept in memory only). */
    @Volatile var last: String? = null

    fun status(r: CheckResult): String = when (r.status) {
        CheckStatus.WAITING -> tr(R.string.selftest_waiting)
        CheckStatus.RUNNING -> tr(R.string.selftest_checking)
        CheckStatus.OK -> tr(R.string.selftest_ok)
        CheckStatus.PROBLEM -> tr(R.string.selftest_problem)
        CheckStatus.SKIPPED -> r.after?.let { tr(R.string.selftest_skipped_after, it) } ?: tr(R.string.selftest_skipped)
    }

    /**
     * A row's value line in the sheet: what it found and, on a problem, what to do. The technical details (the client,
     * the HTTP code) stay in the shared text, apart from a skipped check's reason.
     */
    fun value(r: CheckResult): String = when (r.status) {
        CheckStatus.PROBLEM -> listOfNotNull(status(r), r.fix).joinToString("\n")
        CheckStatus.SKIPPED -> if (r.after == null && r.detail != null) "${status(r)}: ${r.detail}" else status(r)
        else -> status(r)
    }

    /** All of it as text: one line a check, with its details and, on a problem, what to do. */
    fun report(rows: List<SelfTestRow>, at: Long = System.currentTimeMillis()): String = buildString {
        append(tr(R.string.selftest_title)).append(" (")
            .append(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))).append(")\n")
        rows.forEachIndexed { i, row ->
            val r = row.result
            append(i + 1).append(". ").append(row.check.title).append(": ").append(status(r))
            r.detail?.let { append(" (").append(it).append(')') }
            if (r.status == CheckStatus.PROBLEM && r.fix != null) append(" ").append(r.fix)
            append('\n')
        }
    }.trimEnd()
}

// ============================================================================ SelfTestProbe.kt

/**
 * The self-test's real [SelfTestChecks.Probe]: the pieces playback itself uses, asked once. It goes only where playing
 * a song goes (YouTube Music, youtube.com's player script, googlevideo for the song's first second, LRCLIB for its
 * lyrics) and sends nothing of the listener's but what those requests always carry (the sign-in, for the signed-in ones).
 */
class LiveProbe(private val c: AppContainer, private val context: Context = c.app) : SelfTestChecks.Probe {
    override fun online() = c.network.isOnline()

    override suspend fun youtube() {
        // What Explore asks, without the account.
        c.innerTube.postAnonymous("browse", buildJsonObject { put("browseId", "FEmusic_explore") })
    }

    override fun signedIn() = c.settings.current.isLoggedIn

    override fun signedInAt(): Long? = c.settings.current.behavior.accountSavedAt.takeIf { it > 0 }

    override suspend fun accountSeen(): YouTubeSeen {
        // What Home asks, as the account: YouTube's answer says whether it took it as the account.
        val answer = c.innerTube.post("browse", buildJsonObject { put("browseId", "FEmusic_home") })
        return YouTubeSeen.of(answer)
    }

    override suspend fun streamLink(): SelfTestChecks.StreamLink = withContext(Dispatchers.IO) {
        // Asked afresh, as a song not played for a while would be.
        c.streams.invalidate(SelfTestChecks.SONG_ID)
        val r = c.streams.resolve(SelfTestChecks.SONG_ID)
        SelfTestChecks.StreamLink(r.audioUrl, r.itag, r.bitrate, r.client)
    }

    override suspend fun readStart(link: SelfTestChecks.StreamLink): SelfTestChecks.Read = withContext(Dispatchers.IO) {
        // About a second of sound (at least 16 kB), read through the player's own client.
        val bytes = maxOf(16_384, link.kbps * 125)
        val req = Request.Builder().url(link.url).header("Range", "bytes=0-${bytes - 1}").build()
        c.streamHttp.newCall(req).execute().use { r ->
            val got = if (r.isSuccessful) r.body.byteStream().use { s -> countUpTo(s, bytes) } else 0
            SelfTestChecks.Read(r.code, got)
        }
    }

    private fun countUpTo(s: java.io.InputStream, max: Int): Int {
        val buf = ByteArray(8192)
        var n = 0
        while (n < max) {
            val read = s.read(buf, 0, minOf(buf.size, max - n))
            if (read < 0) break
            n += read
        }
        return n
    }

    override suspend fun solver() = withContext(Dispatchers.IO) {
        // A solver of its own, let go at once: the player's is left as it is.
        val solver = PlayerJsSolver(context, c.http)
        try {
            val (id, _) = solver.currentPlayer()
            val sig = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".repeat(2)
            val (solved, _) = solver.solve(id, sig, "AbCdEfGhIjKlMnOp")
            if (solved.isNullOrEmpty() || solved == sig) throw IOException("player $id gave no signature")
        } finally {
            solver.close()
        }
    }

    override suspend fun botAsked(): Boolean = withContext(Dispatchers.IO) {
        val res = c.innerTube.visionOsPlayer(SelfTestChecks.SONG_ID)
        res.str("playabilityStatus", "status") == "LOGIN_REQUIRED" &&
            res.str("playabilityStatus", "reason")?.contains("bot", ignoreCase = true) == true
    }

    override fun premium(): SelfTestChecks.Premium {
        val s = c.settings.current
        if (!s.isLoggedIn || !s.premiumStream) return SelfTestChecks.Premium.NOT_ASKED
        if (!c.streams.premiumStateIsCurrent()) return SelfTestChecks.Premium.NOT_KNOWN
        return when (c.streams.premiumState.value) {
            StreamResolver.PremiumState.GETTING -> SelfTestChecks.Premium.GETTING
            StreamResolver.PremiumState.MISSING -> SelfTestChecks.Premium.MISSING
            StreamResolver.PremiumState.NOT_KNOWN -> SelfTestChecks.Premium.NOT_KNOWN
        }
    }

    override suspend fun lyrics(): Boolean {
        val song = Song(
            SelfTestChecks.SONG_ID, SelfTestChecks.SONG_TITLE, listOf(ArtistRef(SelfTestChecks.SONG_ARTIST)),
            AlbumRef(SelfTestChecks.SONG_ALBUM), SelfTestChecks.SONG_SECONDS,
        )
        return c.lyrics.fetch(song, LyricsSource.LRCLIB, force = true)?.lines?.any { !it.isGap } == true
    }

    override fun output(): SelfTestChecks.Output {
        val am = context.getSystemService(AudioManager::class.java) ?: return SelfTestChecks.Output("?", false)
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        val name = if (Build.VERSION.SDK_INT >= 33) {
            am.getAudioDevicesForAttributes(media).joinToString(", ") { AudioDiagnostics.describe(it) }.ifEmpty { AudioDiagnostics.devices(context) }
        } else AudioDiagnostics.devices(context)
        return SelfTestChecks.Output(name, am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0)
    }

    override fun backgroundAllowed(): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) != false

    override fun notificationsAllowed() = Notifications.allowed(context)

    companion object {
        /**
         * Android's page for battery restrictions: its list of apps (asking for Prism alone needs a permission Prism
         * doesn't have), else Prism's own app info.
         */
        fun openBatteryPage(context: Context) {
            val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(list) }.recoverCatching { context.startActivity(app) }
        }

        /** Android's notification settings for this app, falling back to app info. */
        fun openNotificationPage(context: Context) {
            val notif = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(notif) }.recoverCatching { context.startActivity(app) }
        }
    }
}

// ============================================================================ ShareLinks.kt

/**
 * music.youtube.com links for what Prism shares. They open in YouTube Music (or Prism, which
 * handles them too) for whoever gets them.
 */
object ShareLinks {
    private const val BASE = "https://music.youtube.com"

    fun song(videoId: String) = "$BASE/watch?v=$videoId"
    fun album(browseId: String) = "$BASE/browse/$browseId"
    fun playlist(id: String) = "$BASE/playlist?list=${id.removePrefix("VL")}"
    fun artist(channelId: String) = "$BASE/channel/$channelId"

    /** The link for any card; null for Prism's own lists and for moods (pages of shelves). */
    fun of(item: BrowseItem): String? = when (item) {
        is SongItem -> song(item.id)
        is AlbumItem -> album(item.id)
        // Radios and mixes are made for whoever opens them, so there's nothing stable to send.
        is PlaylistItem -> if (item.isMix || item.id.startsWith("RD")) null else playlist(item.id)
        is ArtistItem -> artist(item.id)
        // A show's address on YouTube Music is its episodes' playlist.
        is com.prism.music.data.model.PodcastItem -> playlist(item.playlistId)
        is MoodItem -> null
    }

    /**
     * [url] (one of the links above) as a YouTube one, for listeners who'd rather send those (Reddit R9): a song as a
     * youtu.be link, a playlist or artist on youtube.com. An album has no page on YouTube, so it stays YouTube Music's.
     */
    fun asYouTube(url: String): String {
        if (!url.startsWith(BASE)) return url
        val rest = url.removePrefix(BASE)
        return when {
            rest.startsWith("/watch?v=") -> "https://youtu.be/" + rest.removePrefix("/watch?v=").substringBefore('&')
            rest.startsWith("/playlist?list=") || rest.startsWith("/channel/") -> "https://www.youtube.com$rest"
            else -> url
        }
    }

    /**
     * The first YouTube or YouTube Music link in [text] (what other apps put in a share), as the
     * music.youtube.com address Prism opens. youtu.be and youtube.com watch links count too.
     */
    fun findIn(text: String?): String? {
        val raw = Regex("https?://\\S+").findAll(text ?: return null).map { it.value.trimEnd('.', ',', ')', '"', '\'') }
            .firstOrNull { u -> listOf("youtube.com", "youtu.be").any { u.contains(it, ignoreCase = true) } } ?: return null
        val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val query = uri.rawQuery.orEmpty().split('&').mapNotNull { p ->
            val k = p.substringBefore('=', "")
            if (k.isBlank()) null else k to java.net.URLDecoder.decode(p.substringAfter('='), "UTF-8")
        }.toMap()
        val v = query["v"]?.takeIf { it.isNotBlank() }
        val list = query["list"]?.takeIf { it.isNotBlank() }
        return when {
            host == "youtu.be" -> path.firstOrNull()?.let(::song)
            host == "music.youtube.com" -> raw
            !host.endsWith("youtube.com") -> null
            v != null -> song(v)
            path.firstOrNull() == "shorts" && path.size > 1 -> song(path[1])
            list != null -> playlist(list)
            path.firstOrNull() == "channel" && path.size > 1 -> artist(path[1])
            else -> null
        }
    }
}

// ============================================================================ SongTags.kt

/** Tags as a backup carries them (`files/library/tags.json`): each tag with its songs, so they show on any phone. */
@Serializable
data class TagsFile(val tags: List<TagEntry> = emptyList())

@Serializable
data class TagEntry(val tag: String, val songs: List<TaggedSong> = emptyList())

@Serializable
data class TaggedSong(val song: Song, val at: Long)

/**
 * The listener's own tags on songs (1.8.3): from a song's menu, the player's ⋯ or Select many; Library → Tags lists
 * them, each a list to play. In the database (smart playlists ask for them in one query), in backups as
 * [TagsFile] beside the library ([PENDING] is one waiting to be read in after a restore).
 */
class TagStore(private val db: PrismDatabase, scope: CoroutineScope, private val libraryDir: File) {
    private val dao get() = db.tags()

    /** Every tag, the one added to last first. Asked for when something shows them (Library), not at start. */
    val summaries: StateFlow<List<TagSummary>> = dao.summariesFlow().stateIn(scope, SharingStarted.Lazily, emptyList())

    fun tagsOf(songId: String): Flow<List<String>> = dao.tagsOfFlow(songId)

    fun songs(tag: String): Flow<List<Song>> = dao.songsFlow(tag).map { rows -> rows.map(SongEntity::toSong) }

    /** How many of [ids] each tag has. */
    suspend fun holds(ids: List<String>): Map<String, Int> = withContext(Dispatchers.IO) {
        ids.distinct().chunked(500).flatMap { dao.holds(it) }.groupBy { it.tag }.mapValues { (_, v) -> v.sumOf { it.n } }
    }

    /** The name a typed tag goes under: an existing tag that differs only in case, else the typed one tidied ([clean]). */
    suspend fun nameFor(typed: String): String? {
        val name = clean(typed) ?: return null
        return withContext(Dispatchers.IO) { dao.names() }.firstOrNull { it.equals(name, ignoreCase = true) } ?: name
    }

    /** Tags [songs] with [tag] (songs it has already keep their place); how many were new to it. */
    suspend fun add(tag: String, songs: List<Song>): Int = withContext(Dispatchers.IO) {
        val name = nameFor(tag) ?: return@withContext 0
        val list = songs.filter { taggable(it) }.distinctBy { it.id }
        if (list.isEmpty()) return@withContext 0
        keepSongs(list)
        val now = System.currentTimeMillis()
        // Newest first in the tag, in the order given: the first song gets the latest time.
        list.mapIndexed { i, s -> SongTagEntity(name, s.id, now + list.size - i) }.chunked(500).sumOf { rows -> dao.add(rows).count { it != -1L } }
    }

    suspend fun remove(tag: String, ids: List<String>): Int = withContext(Dispatchers.IO) { ids.distinct().chunked(500).sumOf { dao.remove(tag, it) } }

    /** [from] renamed to [to] (joining that tag if there is one); the name it went under, or null for an empty name. */
    suspend fun rename(from: String, to: String): String? = withContext(Dispatchers.IO) {
        val name = clean(to) ?: return@withContext null
        val target = dao.names().firstOrNull { it != from && it.equals(name, ignoreCase = true) } ?: name
        dao.rename(from, target)
        target
    }

    suspend fun delete(tag: String) = withContext(Dispatchers.IO) { dao.delete(tag) }

    /** Every tag with its songs, for a backup. */
    suspend fun export(): TagsFile = withContext(Dispatchers.IO) {
        TagsFile(dao.allWithSongs().groupBy { it.tag }.map { (tag, rows) -> TagEntry(tag, rows.map { TaggedSong(it.song.toSong(), it.addedAt) }) })
    }

    fun exportJson(file: TagsFile): String = InnerTube.json.encodeToString(TagsFile.serializer(), file)

    /** Every tag replaced by [file]'s (a restore); songs not on this phone yet are kept for their names and covers. */
    suspend fun replaceWith(file: TagsFile) = withContext(Dispatchers.IO) {
        val entries = file.tags.mapNotNull { e -> clean(e.tag)?.let { it to e.songs.filter { s -> taggable(s.song) } } }
        keepSongs(entries.flatMap { (_, songs) -> songs.map { it.song } }.distinctBy { it.id })
        dao.replaceAll(entries.flatMap { (tag, songs) -> songs.map { SongTagEntity(tag, it.song.id, it.at) } })
    }

    /** After a restore: the backup's tags ([PENDING]) put in place of these, once. Nothing to do otherwise. */
    suspend fun readPending() = withContext(Dispatchers.IO) {
        val f = File(libraryDir, PENDING)
        if (!f.isFile) return@withContext
        runCatching { replaceWith(InnerTube.json.decodeFromString(TagsFile.serializer(), f.readText())) }
            .onFailure { android.util.Log.w("PrismTags", "the restored tags didn't read", it) }
        f.delete()
    }

    /** Songs a tag shows come from the songs table: each tagged one goes in (keeping what's known of one there). */
    private suspend fun keepSongs(songs: List<Song>) {
        songs.chunked(500).forEach { part ->
            val have = db.songs().getAll(part.map { it.id }).associateBy { it.id }
            db.songs().upsertAll(part.map { it.toEntity(have[it.id]) })
        }
    }

    companion object {
        /** A backup's tags, at its place among the library's files; read in and removed after a restore. */
        const val PENDING = "tags.json"
        const val MAX_LENGTH = 40

        /** A tag as typed, tidied: spaces trimmed and run together, at most [MAX_LENGTH] letters; null when empty. */
        fun clean(typed: String): String? = typed.trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH).trim().takeIf { it.isNotEmpty() }

        /** Songs and files; a feed's episodes come and go with the feed. */
        fun taggable(s: Song) = !s.isRss

        /**
         * The tags in a database file that Room hasn't opened (a restore, before the app starts): read straight from it,
         * or null when it has none to read (older than 1.8.3, or not a database).
         */
        fun readFrom(dbFile: File): TagsFile? = runCatching {
            if (!dbFile.isFile) return@runCatching null
            android.database.sqlite.SQLiteDatabase.openDatabase(dbFile.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { sql ->
                sql.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'song_tags'", null).use { if (!it.moveToFirst()) return@runCatching null }
                val rows = mutableListOf<Pair<String, TaggedSong>>()
                sql.rawQuery(
                    """SELECT t.tag, t.addedAt, s.id, s.title, s.artistName, s.artistId, s.albumTitle, s.albumId, s.durationSec,
                       s.thumbnail, s.isVideo, s.primaryArtist, s.artistsJson
                       FROM song_tags t JOIN songs s ON s.id = t.songId ORDER BY t.addedAt""",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        val e = SongEntity(
                            id = c.getString(2), title = c.getString(3), artistName = c.getString(4), artistId = c.getString(5),
                            albumTitle = c.getString(6), albumId = c.getString(7), durationSec = c.getInt(8), thumbnail = c.getString(9),
                            isVideo = c.getInt(10) != 0, primaryArtist = c.getString(11).orEmpty(), artistsJson = c.getString(12),
                        )
                        rows += c.getString(0) to TaggedSong(e.toSong(), c.getLong(1))
                    }
                }
                TagsFile(rows.groupBy({ it.first }, { it.second }).map { (tag, songs) -> TagEntry(tag, songs) })
            }
        }.getOrNull()
    }
}

// ============================================================================ SongTraits.kt

/** What a song scan found ([com.prism.music.playback.MixTempo]), as it goes into the `song_traits` table (1.8.3). */
data class SongTraits(
    val id: String,
    val tempo: Tempo?,
    val key: MusicKey?,
    val lufs: Float?,
    val energy: Float?,
    /** From the whole song, or DJ mode's quick scan of three stretches. */
    val whole: Boolean,
    val at: Long = System.currentTimeMillis(),
) {
    fun entity() = SongTraitsEntity(
        songId = id,
        bpm = tempo?.bpm?.takeIf { it > 0 },
        bpmSure = tempo?.steady == true,
        key = key?.encode(),
        // Only a clear key is filterable (DJ mode goes by the same line); the guess stays in [key].
        camelot = key?.takeIf { it.sure }?.camelot,
        lufs = lufs?.takeIf { !it.isNaN() },
        energy = energy,
        whole = whole,
        measuredAt = at,
    )

    companion object {
        /** A new measurement replaces the one there unless that's of the whole song and this one isn't. */
        fun replaces(new: SongTraits, old: SongTraitsEntity?): Boolean = old == null || new.whole || !old.whole
    }
}

/** Where song scans put what they found; [TraitsStore] in the app, a list in tests. */
fun interface TraitsSink {
    fun record(t: SongTraits)
    fun forget(id: String) {}
}

/** The `song_traits` table, written in the background as songs are measured. */
class TraitsStore(private val dao: TraitsDao, private val scope: CoroutineScope) : TraitsSink {
    override fun record(t: SongTraits) {
        scope.launch(Dispatchers.IO) { runCatching { if (SongTraits.replaces(t, dao.get(t.id))) dao.put(t.entity()) } }
    }

    override fun forget(id: String) {
        scope.launch(Dispatchers.IO) { runCatching { dao.delete(id) } }
    }

    /**
     * Copies what the scans' own prefs hold into the table, for songs it has no row for: once after 1.8.3 arrives, and
     * again whenever the two disagree (a backup restored with its history but not its settings, or the other way). The
     * table never loses a newer row this way. [ids] are the songs measured; [read] what the prefs say of one.
     */
    suspend fun copyMissing(ids: Collection<String>, read: (String) -> SongTraits?): Int {
        if (ids.isEmpty()) return 0
        // Which songs have no row (not how many rows there are: a restored history can hold other songs than the prefs).
        val have = dao.ids().toHashSet()
        val missing = ids.filter { it !in have }
        var copied = 0
        for (chunk in missing.chunked(200)) {
            val rows = chunk.mapNotNull { id -> runCatching { read(id) }.getOrNull()?.entity() }
            dao.putMissing(rows)
            copied += rows.size
        }
        return copied
    }
}

// ============================================================================ SongWaves.kt

/**
 * Songs' loudness outlines for the waveform progress bar (Settings → Player → Progress bar → Waveform, 1.7.4): [POINTS]
 * values a song, 0–1, made by the song scan ([com.prism.music.playback.MixTempo]) from the audio it already decodes, so
 * nothing extra is downloaded. Kept on the phone in files/waves (one byte a point; a few thousand songs is well under a
 * megabyte). A song not scanned yet has none, and its bar is a plain line until it is.
 */
class SongWaves(context: Context) {
    private val dir = File(context.filesDir, "waves").apply { mkdirs() }
    private val memory = object : LinkedHashMap<String, FloatArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 64
    }
    private val _stamp = MutableStateFlow(0L)
    /** Bumped when an outline is saved, so a bar waiting for its song's can look again. */
    val stamp: StateFlow<Long> = _stamp

    private fun file(id: String) = File(dir, id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".wav1")

    /** The outline of song [id], or null if it hasn't been scanned since waveforms came in. Reads a file: off the main thread. */
    fun get(id: String): FloatArray? {
        synchronized(memory) { memory[id] }?.let { return it }
        val bytes = runCatching { file(id).takeIf { it.isFile }?.readBytes() }.getOrNull() ?: return null
        if (bytes.size != POINTS) return null
        val wave = FloatArray(POINTS) { (bytes[it].toInt() and 0xFF) / 255f }
        synchronized(memory) { memory[id] = wave }
        return wave
    }

    fun has(id: String): Boolean = synchronized(memory) { id in memory } || file(id).isFile

    /** Forgets song [id]'s outline and shape (another version of it plays now). */
    fun forget(id: String) {
        synchronized(memory) { memory.remove(id) }
        runCatching { file(id).delete() }
        runCatching { shapeFile(id).delete() }
    }

    private fun shapeFile(id: String) = File(dir, id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".shape${SongShape.VERSION}")

    /**
     * Song [id]'s shape for Automix (1.8.8: energy and bass a second at a time, [SongShape]), or null if it hasn't been
     * scanned since shapes came in. Reads a file: off the main thread.
     */
    fun shape(id: String): SongShape? =
        runCatching { shapeFile(id).takeIf { it.isFile }?.readBytes() }.getOrNull()?.let(SongShape::decode)

    fun hasShape(id: String): Boolean = shapeFile(id).isFile

    fun putShape(id: String, shape: SongShape) {
        if (shape.seconds == 0) return
        runCatching { shapeFile(id).writeBytes(shape.encode()) }
    }

    fun put(id: String, wave: FloatArray) {
        if (wave.size != POINTS) return
        runCatching { file(id).writeBytes(ByteArray(POINTS) { (wave[it].coerceIn(0f, 1f) * 255).toInt().toByte() }) }
        synchronized(memory) { memory[id] = wave }
        _stamp.value = System.nanoTime()
    }

    companion object {
        const val POINTS = 100

        /**
         * [pcm]'s outline: the loudness (RMS) of each of [POINTS] equal slices, on a gentle curve (square root) so quiet
         * passages still show, scaled so the loudest slice is 1.
         */
        fun outline(pcm: FloatArray, count: Int = pcm.size): FloatArray {
            val out = FloatArray(POINTS)
            if (count <= 0) return out
            for (i in 0 until POINTS) {
                val from = (count.toLong() * i / POINTS).toInt()
                val to = (count.toLong() * (i + 1) / POINTS).toInt().coerceAtLeast(from + 1).coerceAtMost(count)
                var sum = 0.0
                for (j in from until to) sum += pcm[j] * pcm[j]
                out[i] = sqrt(sqrt(sum / (to - from))).toFloat()
            }
            val top = out.max().takeIf { it > 0f } ?: return out
            for (i in out.indices) out[i] = out[i] / top
            return out
        }
    }
}
