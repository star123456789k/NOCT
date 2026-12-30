package com.prism.music.data.canvas

import android.graphics.Bitmap
import android.graphics.PointF
import android.media.FaceDetector
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import com.prism.music.data.db.CanvasClipEntity
import com.prism.music.data.innertube.arr
import com.prism.music.data.innertube.obj
import com.prism.music.data.innertube.str
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.AppSettings
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer
import okio.sink

/**
 * Canvas loops got ready before they show (1.8.6, plan-canvas §3.7 "Looking ahead", §11a R2, row 4.8):
 * - [ahead]: while a song plays, the next two songs' loops are found and fetched, one at a time, on Wi-Fi only (never
 *   on mobile data, whatever its chip says, and never with Data saver), after a short wait so skipping through a queue
 *   prepares nothing; a newer queue cancels what was under way.
 * - [keepWithDownload]: a downloaded song keeps its loop ("Save with downloads"), on Wi-Fi unless the downloads' own
 *   mobile-data switch allows it, as its animated cover does.
 * - [forgetDownloads]: a removed download's loop goes back to the recent folder (pruned like any other).
 *
 * Whether a loop is wanted at all is [canvasWant], the same rule the player uses. A loop already on the phone costs no
 * network ([ClipRepository.artworkFor] finds the kept file first).
 */
class CanvasAhead(
    private val scope: CoroutineScope,
    private val facts: Facts,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val waitMs: Long = WAIT_MS,
) {
    /** What the preparation reads and does; the app container wires the real ones, tests pass fakes. */
    interface Facts {
        /** The settings Prism uses ([AppSettings.effective]). */
        fun settings(): AppSettings
        /** On mobile data (a fresh check). */
        fun metered(): Boolean
        /** The song's Canvas loop is switched off from the player (its animated cover's switch is [hasCover]'s). */
        fun hidden(songId: String): Boolean
        /** The song's Canvas is kept for good (saved from the player, its album saved, or downloaded). */
        fun saved(song: Song): Boolean
        /** The same, by id alone (a song saved by its album doesn't count: its loop goes back to recent, and returns when played). */
        fun savedById(songId: String): Boolean
        suspend fun choice(songId: String): CanvasSource?
        /** Whether the song has an animated cover that may play ([canvasCoverWanted]; looked up if not known yet). */
        suspend fun hasCover(song: Song): Boolean
        /** Finds and fetches the loop ([ClipRepository.prepare]); true when it is on the phone. */
        suspend fun prepare(song: Song, height: Int, saved: Boolean, allowed: () -> Boolean): Boolean
        /** The video a song's loop is cut from, if it has one. */
        suspend fun videoOf(songId: String): String?
        /** Moves [videoId]'s saved loops back to recent ([ClipFiles.unsave]). */
        fun unsave(videoId: String)
    }

    private val lock = Any()
    private var job: Job? = null
    private var lastIds: List<String>? = null

    /**
     * Prepares the loops of [next] (the songs after the one playing, in play order; only the first [AHEAD] count).
     * A call with other songs cancels the one before; the same songs again leave it be. Returns what is under way.
     */
    fun ahead(next: List<Song>): Job? {
        val songs = next.take(AHEAD)
        val ids = songs.map { it.id }
        synchronized(lock) {
            val running = job
            if (ids == lastIds && running != null && !running.isCancelled) return running
            running?.cancel()
            lastIds = ids
            job = if (songs.isEmpty()) null else scope.launch(dispatcher) {
                delay(waitMs)
                // One at a time: each waits for the one before.
                for (song in songs) quietly { prepareAhead(song) }
            }
            return job
        }
    }

    private suspend fun prepareAhead(song: Song): Boolean {
        val s = facts.settings()
        if (!canvasMayPrepare(s, facts.metered())) return false
        val want = wanted(song, s, metered = false) ?: return false
        return facts.prepare(song, want.height, facts.saved(song)) { canvasMayPrepare(facts.settings(), facts.metered()) }
    }

    /**
     * The decision for [song] ([canvasWant]), the animated cover looked up only when it decides it (the default order
     * shows a song's animated cover first, so its loop is only wanted when it has none). Null: no loop wanted.
     */
    suspend fun wanted(song: Song, s: AppSettings, metered: Boolean): CanvasWant? {
        val hidden = facts.hidden(song.id)
        val isSong = ClipGate.isSong(song)
        val noCover = canvasWant(s, metered, hasCover = false, songChoice = null, hidden = hidden, isSong = isSong)
        if (!noCover.video) return null
        val choice = facts.choice(song.id)
        if (canvasWant(s, metered, hasCover = true, songChoice = choice, hidden = hidden, isSong = isSong).video) return noCover
        return if (facts.hasCover(song)) null else noCover
    }

    /**
     * A downloaded song keeps its loop when "Save with downloads" is on and a loop is wanted for it: kept with the
     * download (saved), on Wi-Fi unless the downloads' mobile-data switch for Canvas allows it.
     */
    fun keepWithDownload(song: Song): Job = scope.launch(dispatcher) {
        quietly {
            val s = facts.settings()
            val allowed = { !facts.metered() || facts.settings().behavior.canvas.withDownloadsCellular }
            if (!s.behavior.canvas.withDownloads || !allowed()) return@quietly
            val want = wanted(song, s, facts.metered()) ?: return@quietly
            facts.prepare(song, want.height, true, allowed)
        }
    }

    /** Removed downloads: their loops go back to the recent folder (unless the song is still kept another way). */
    fun forgetDownloads(ids: Collection<String>): Job = scope.launch(dispatcher) {
        for (id in ids) quietly {
            if (facts.savedById(id)) return@quietly
            facts.videoOf(id)?.let { facts.unsave(it) }
        }
    }

    /** A failure here is only a loop not ready: the player asks again when the song plays. */
    private suspend fun quietly(block: suspend () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("PrismCanvas", "Couldn't get a loop ready: $e")
        }
    }

    companion object {
        /** How many songs ahead are prepared (plan §11a R2: two). */
        const val AHEAD = 2
        /** How long a song plays before the ones after it are prepared: skipping through a queue prepares nothing. */
        const val WAIT_MS = 8_000L
    }
}

// ============================================================================ CanvasDiagnostics.kt

/**
 * The "Canvas" lines in Share diagnostics (1.8.6, plan-canvas 4.8), so a report like #446 can be read: the setting,
 * what shows for the song playing, and when it has no loop from its music video, why. English, like the rest of that
 * text. No titles: the video id is the most it names. Nothing here reaches the network.
 *
 * [stored] is the setting as the listener set it, [used] as Prism uses it ([AppSettings.effective]). [cover] is the
 * song's animated cover as far as it is known on the phone, [row] its `canvas_clips` row, [kept] the loop files kept for
 * the row's video. [hidden] is the song's loop switched off from the player, [coverHidden] its animated cover.
 */
fun canvasDiagnostics(
    stored: AppSettings, used: AppSettings, metered: Boolean, videoMode: Boolean,
    song: Song?, hidden: Boolean, cover: CanvasArtwork?, row: CanvasClipEntity?, kept: List<ClipFiles.Kept>,
    now: Long = System.currentTimeMillis(), coverHidden: Boolean = false,
    /** 1.8.7.6: Spotify's canvas is being asked ([CanvasRepository.spotifyAsked]). Only "Spotify" and its file host are named. */
    spotify: Boolean = false,
    /** 1.8.7.6: the song's "Spotify canvas" switched off from the player. */
    spotifyHidden: Boolean = false,
): String = canvasSettingLine(stored) + "\n" + "Canvas now: " + canvasNow(stored, used, metered, videoMode, song, hidden, coverHidden, cover, row, kept, now, spotify, spotifyHidden)

/** "Canvas: full screen, music videos on (video first), videos on mobile data off, performance mode off". */
fun canvasSettingLine(stored: AppSettings): String {
    val p = stored.behavior.canvas
    val mode = when {
        !stored.behavior.canvas.enabled -> "off"
        stored.behavior.canvas.fillsBackground -> "full screen"
        else -> "on the cover"
    }
    val extras = listOfNotNull("video first".takeIf { p.videoFirst }, "lighter, 480p".takeIf { p.lighter })
    return buildString {
        append("Canvas: ").append(mode)
        if (!p.covers) append(", animated covers off")
        append(", music videos ").append(onOff(p.useVideos))
        if (p.useVideos && extras.isNotEmpty()) append(" (").append(extras.joinToString(", ")).append(')')
        append(", videos on mobile data ").append(onOff(p.videosOnCellular))
        append(", performance mode ").append(if (!stored.performanceMode) "off" else if (stored.performancePauses(com.prism.music.data.prefs.PerformancePart.CANVAS)) "on (Canvas paused)" else "on (Canvas kept)")
        if (p.spotifyFirst) append(", Spotify's canvas first on")
    }
}

private fun canvasNow(
    stored: AppSettings, used: AppSettings, metered: Boolean, videoMode: Boolean,
    song: Song?, hidden: Boolean, coverHidden: Boolean, cover: CanvasArtwork?, row: CanvasClipEntity?, kept: List<ClipFiles.Kept>, now: Long,
    spotify: Boolean, spotifyHidden: Boolean,
): String {
    if (song == null) return "nothing playing"
    // 1.8.7.6: Spotify's canvas is asked with Prism's own Canvas off too.
    if (!used.behavior.canvas.enabled && !spotify) return "still cover (" + (if (stored.performancePauses(com.prism.music.data.prefs.PerformancePart.CANVAS) && (stored.behavior.canvas.enabled || stored.behavior.canvas.spotifyFirst)) "Canvas paused by performance mode" else "Canvas off") + ")"
    if (videoMode) return "the music video plays (video mode), no canvas"
    // An animated cover that may not play counts as none ([canvasCoverWanted]), as in the player.
    val coverWanted = canvasCoverWanted(used, coverHidden, spotify, spotifyHidden)
    val shownCover = cover?.takeIf { coverWanted }
    val coverText = shownCover?.let { (if (it.spotify) "Spotify's canvas from " else "animated cover from ") + host(it.url) } ?: when {
        coverWanted -> "still cover (no animated cover known)"
        coverHidden && used.behavior.canvas.covers -> "still cover (animated cover hidden for this song)"
        else -> "still cover (animated covers off)"
    }
    val want = canvasWant(if (shownCover?.spotify == true) spotifyBeforeVideo(used) else used, metered, hasCover = shownCover != null, songChoice = CanvasSource.of(row?.prefer), hidden = hidden, isSong = ClipGate.isSong(song))
    val choice = row?.prefer?.let { ", this song set to $it" }.orEmpty()
    if (!want.video) return "$coverText; no loop: not asked: ${want.notAsked?.text}$choice"
    if (row == null) return "$coverText; no loop: not looked up yet" + (if (want.network) "" else " and no Wi-Fi")
    val clip = row.clip()
        ?: return "$coverText; no loop: ${row.why.ifBlank { "unknown" }} (checked ${days(now - row.checkedAt)})$choice"
    val file = kept.filter { it.covers(clip.startMs, clip.endMs) }.maxByOrNull { it.height }
    if (file == null && !want.network) return "$coverText; no loop: ${clip.videoId} not on this phone and no Wi-Fi$choice"
    val height = file?.height ?: row.height.takeIf { it > 0 } ?: want.height
    return String.format(
        Locale.US, "video loop %s (%s, %dp, %.1f s, %s) %s%s",
        clip.videoId, row.videoType ?: "type unknown", height, clip.lengthMs / 1000.0,
        if (clip.refined) "refined" else "storyboard guess",
        file?.let { String.format(Locale.US, "from a kept file (%s, %.1f MB)", if (it.saved) "saved" else "recent", it.file.length() / 1_048_576.0) }
            ?: "from the network",
        choice + (if (row.picked) ", part picked by the listener" else ""),
    )
}

private fun onOff(b: Boolean) = if (b) "on" else "off"

private fun host(url: String): String =
    runCatching { java.net.URI(url).host }.getOrNull() ?: if (url.startsWith("file:")) "a file" else "?"

private fun days(ms: Long): String {
    val d = ms / 86_400_000L
    return when {
        ms < 0 -> "just now"
        d == 0L -> "today"
        d == 1L -> "1 day ago"
        else -> "$d days ago"
    }
}

// ============================================================================ CanvasTimes.kt

/**
 * A song's way from "the player asked for its loop" to "the loop's first frame drawn" (1.8.7), step by step, for the
 * live test and [ClipRepository.lastTimes]. Each step is counted from the end of the step before, so the steps add up to
 * the whole wait, to the millisecond. Cheap: a clock read per step, a few songs remembered, nothing stored or sent.
 *
 * The steps, in order (a step that didn't happen is left out):
 * - cover: the player looking the song's animated cover up before it asked for the loop;
 * - wait: waiting for the song's lock (the video being found ahead, or another asker working on the same song);
 * - find: which video, which seconds (the details say what of it took long);
 * - fetch: the video's player answer and the fragments (or the kept file);
 * - decode: the frames read and checked ([ClipRefiner]; a second part tried counts here too);
 * - write: the row updated;
 * - handed: from the repository's answer to the loop's player being given it (the screen redrawn, a player made);
 * - ready: the player preparing the file until the decoder put the first frame out;
 * - drawn: that frame reaching the screen.
 */
class CanvasTimes(private val clock: () -> Long = System::nanoTime) {

    /** One song's wait. Steps come from several threads, one after another (never two at once for one run). */
    inner class Run internal constructor(val songId: String) {
        internal val began = clock()
        private val marks = ArrayList<Pair<String, Long>>()
        private val notes = LinkedHashMap<String, String>()
        @Volatile var ended = false; private set

        /** The step [name] ends now (a step that comes again, as a second part's fetch, adds to the first). */
        fun step(name: String) = synchronized(this) { if (!ended) marks += name to clock() }

        /** A few words about a step, shown after its time ("network: answer 210 ms, ..."); a step noted again keeps both. */
        fun note(name: String, text: String) = synchronized(this) {
            if (!ended) notes[name] = notes[name]?.let { "$it; then $text" } ?: text
        }

        /** The run is over: [how] says how ("shown", "no loop"). The line it leaves is [last]. */
        /** No loop was asked for, and why (a line for the diagnostics log, not shown in the app). */
        fun endNotAsked(why: String?) = end("no loop asked ($why)")

        fun end(how: String) {
            val line = synchronized(this) {
                if (ended) return
                ended = true
                line(how)
            }
            last = line
        }

        /** The steps so far, as one line: "6812 ms to shown: cover 2400, find 0, fetch 812 (network), ...". */
        fun line(how: String = "so far"): String = synchronized(this) {
            // Each step's end, in whole ms from the start; the steps are the gaps between them, so they add up exactly.
            val totals = LinkedHashMap<String, Long>()
            var before = 0L
            for ((name, at) in marks) {
                val end = (at - began) / 1_000_000
                totals[name] = (totals[name] ?: 0L) + (end - before)
                before = end
            }
            val again = marks.groupingBy { it.first }.eachCount()
            buildString {
                append(before).append(" ms to ").append(how)
                if (totals.isNotEmpty()) append(": ")
                append(totals.entries.joinToString(", ") { (name, ms) ->
                    val n = again[name] ?: 1
                    val note = notes[name]
                    "$name $ms" + (if (n > 1) " (x$n)" else "") + (note?.let { " ($it)" } ?: "")
                })
            }
        }
    }

    private val runs = LinkedHashMap<String, Run>()
    private val byUrl = LinkedHashMap<String, Run>()

    /** The last run that ended. */
    @Volatile var last: String? = null; private set

    /**
     * The player asks for [songId]'s picture: a new run, or the one still open for the song if it began less than a
     * minute ago (the player asked again before it showed: the wait carries on from the first ask).
     */
    fun asked(songId: String): Run = synchronized(this) {
        runs[songId]?.takeIf { !it.ended && clock() - it.began < OPEN_NS }?.let { return it }
        val run = Run(songId)
        runs.remove(songId)
        runs[songId] = run
        while (runs.size > KEPT) runs.remove(runs.keys.first())
        run
    }

    /** [run]'s loop is [url]: what the loop's player does with that address next ([shown]) belongs to it. */
    fun handed(run: Run, url: String) = synchronized(this) {
        byUrl.remove(url)
        byUrl[url] = run
        while (byUrl.size > KEPT) byUrl.remove(byUrl.keys.first())
    }

    /** A step of the run [url] was handed to, if one is open (the loop's player knows the address, not the song). */
    fun step(url: String, name: String) { open(url)?.step(name) }

    /** [url]'s first frame is on the screen: its run ends. */
    fun shown(url: String) {
        val run = open(url) ?: return
        run.step("drawn")
        run.end("shown")
    }

    private fun open(url: String): Run? = synchronized(this) { byUrl[url]?.takeIf { !it.ended } }

    companion object {
        /** Songs remembered at once (the player's, the ones prepared ahead). */
        private const val KEPT = 8
        /** An ask older than this is not carried on (a song played again later is a new wait). */
        private const val OPEN_NS = 60_000_000_000L
    }
}

// ============================================================================ CanvasWanted.kt

/**
 * Whether a song's Canvas loop from its music video is wanted (1.8.6, plan-canvas §3.1, §3.7, §11a R1), in one place, so
 * the player, the next-song preparation ([CanvasAhead]), downloads and diagnostics can never disagree.
 *
 * [settings] are the ones Prism uses ([AppSettings.effective]: Performance mode reads as Canvas off).
 */
data class CanvasWant(
    /** A loop is the picture that would show, if the song has one. */
    val video: Boolean,
    /** The stream height it is cut from: 480 lighter, 1080 full screen, else 720. 0 when not [video]. */
    val height: Int,
    /** The network may be used for it now (else only a loop already on the phone plays). */
    val network: Boolean,
    /** Why no loop is asked for, when not [video]. */
    val notAsked: NotAsked?,
)

/** Why a loop isn't asked for (diagnostics' "not asked: …"). */
enum class NotAsked(val text: String) {
    CANVAS_OFF("Canvas off"),
    VIDEOS_OFF("music videos off"),
    HIDDEN("Canvas loop hidden for this song"),
    NOT_A_SONG("not a song (a file, an upload, an episode or live)"),
    COVER_FIRST("the animated cover shows first"),
}

/**
 * The decision: [hasCover] is whether the song has an animated cover that may play ([canvasCoverWanted]), [songChoice]
 * the listener's "Use:" for it, [hidden] its Canvas loop switched off from the player (not its animated cover), [isSong] [ClipGate.isSong]. [metered]: on mobile data (or any
 * network that charges by use).
 */
fun canvasWant(
    settings: AppSettings, metered: Boolean, hasCover: Boolean, songChoice: CanvasSource?, hidden: Boolean, isSong: Boolean,
): CanvasWant {
    val prefs = settings.behavior.canvas
    val notAsked = when {
        !settings.behavior.canvas.enabled -> NotAsked.CANVAS_OFF
        !prefs.useVideos -> NotAsked.VIDEOS_OFF
        hidden -> NotAsked.HIDDEN
        !isSong -> NotAsked.NOT_A_SONG
        pickSource(hasCover, true, true, prefs.videoFirst, songChoice) != CanvasSource.VIDEO -> NotAsked.COVER_FIRST
        else -> null
    }
    if (notAsked != null) return CanvasWant(false, 0, false, notAsked)
    return CanvasWant(true, canvasHeight(settings), canvasNetworkAllowed(settings, metered), null)
}

/**
 * Whether the loop from the song's music video is the picture whatever its animated cover (1.8.7): the video comes
 * first (the setting, or "Use:" for this song). Then nothing about the cover changes the answer, and the player asks for
 * the loop at once instead of after the cover's lookup ([showCanvas]).
 */
fun canvasLoopFirst(settings: AppSettings, metered: Boolean, songChoice: CanvasSource?, hidden: Boolean, isSong: Boolean): Boolean =
    canvasWant(settings, metered, hasCover = true, songChoice = songChoice, hidden = hidden, isSong = isSong).video

/**
 * The order a song's picture comes in on the player (1.8.7). [cover] looks the animated cover up (showing one already
 * known on the way, through the function it is given) and gives what it found; [loop] gives the song's loop from its
 * music video for whether it has a cover (null: none, or not wanted); [show] puts a picture up.
 *
 * Without [loopFirst] the loop waits for the cover's answer, which decides whether it is wanted. With it the loop is
 * asked for at once, beside the cover's lookup (on the A16 that lookup was two to three seconds of a new song's wait):
 * the cover shows while the loop comes and stays when there is none, and once the loop is up nothing takes its place.
 * Runs on one thread (the player's).
 */
suspend fun showCanvas(
    loopFirst: Boolean,
    cover: suspend (show: (CanvasArtwork?) -> Unit) -> CanvasArtwork?,
    loop: suspend (hasCover: Boolean) -> CanvasArtwork?,
    show: (CanvasArtwork?) -> Unit,
): Unit = kotlinx.coroutines.coroutineScope {
    var loopUp = false
    val early = if (loopFirst) async { loop(true)?.also { loopUp = true; show(it) } } else null
    val coverShows: (CanvasArtwork?) -> Unit = { if (!loopUp) show(it) }
    val found = cover(coverShows)
    coverShows(found)
    if (early != null) early.await() else loop(found != null)?.let(show)
}

/**
 * Whether a song's animated cover may play (1.8.6), in one place for the player, the next-song preparation and
 * diagnostics: Canvas on, "Animated covers" on, and not switched off for this song ([coverHidden], the ⋯ menu's
 * "Animated cover"). Apart from the loop from the music video: a song whose cover may not play counts as having none, so
 * its video's loop may show ([canvasWant] with `hasCover = false`).
 *
 * 1.8.7.6: [spotify] is Spotify's canvas being asked ([CanvasRepository.spotifyAsked]): it shows where the animated
 * cover would, so with it the cover's place is wanted whatever Prism's own two switches say ("Animated covers" and
 * "Canvas" may both be off: Spotify's canvas depends on its own switch alone, [spotifyCanvasOn]).
 */
fun canvasCoverWanted(settings: AppSettings, coverHidden: Boolean, spotify: Boolean = false, spotifyHidden: Boolean = false): Boolean =
    (!coverHidden && prismCoversOn(settings)) || (spotify && !spotifyHidden)

/** Prism's own animated covers may play: Canvas on and "Animated covers" on (both off keeps the flag, Canvas off). */
fun prismCoversOn(settings: AppSettings): Boolean = settings.behavior.canvas.enabled && settings.behavior.canvas.covers

/**
 * 1.8.7.6, "Spotify's canvas first" may be asked: its own switch and the Spotify web-player session sign-in
 * ([session]), nothing else. Prism's "Animated covers" and "Canvas" don't matter (owner, 2026-11-16: "Turn on" must
 * always end in Spotify's canvases showing). Performance mode pauses it: [settings] are the ones Prism uses
 * ([AppSettings.effective], where it reads as off).
 */
fun spotifyCanvasOn(settings: AppSettings, session: Boolean): Boolean = settings.behavior.canvas.spotifyFirst && session

/**
 * 1.8.7.6 (owner, 2026-11-16): beside Spotify's canvas, "When a song has both: music video first" does not put the video
 * first. Spotify's canvas is tried first for every song, and only the song's own choice (the ⋯ menu's "Prism Canvas" or
 * "Use:") shows its video's loop instead. These are [settings] as they count beside Spotify's canvas.
 */
fun spotifyBeforeVideo(settings: AppSettings): AppSettings =
    if (!settings.behavior.canvas.videoFirst) settings
    else settings.copy(behavior = settings.behavior.copy(canvas = settings.behavior.canvas.copy(videoFirst = false)))

/**
 * Whether the player asks for the loop from the music video at once ([canvasLoopFirst]). While Spotify's canvas is tried
 * for the song ([spotifyTried]: asked, the network may be used, not switched off for the song) only the song's own
 * choice does that ([spotifyBeforeVideo]).
 */
fun playerLoopFirst(settings: AppSettings, metered: Boolean, songChoice: CanvasSource?, hidden: Boolean, isSong: Boolean, spotifyTried: Boolean): Boolean =
    canvasLoopFirst(if (spotifyTried) spotifyBeforeVideo(settings) else settings, metered, songChoice, hidden, isSong)

/**
 * The player's canvas for a song (1.8.7.6, moved out of the player so it can be tested): [showCanvas] for Prism's
 * cover and loop, with Spotify's canvas first in the cover's place.
 *
 * Spotify's answer is waited for about 4 s ([SpotifyCanvasSource.WAIT_MS]) before Prism's own cover is looked up. An
 * answer that comes later (the first ask after a start builds the Spotify connection and fetches its token: 7 s on the
 * A16) still shows when it comes, in place of what Prism showed meanwhile, unless the music video's loop comes first
 * for this song ([loopFirst]) and is already up. Without this a late loop was remembered but only shown the next time
 * the song played.
 *
 * [loop] is the player's loop from the music video for whether the song has a cover and whether that cover is Spotify's
 * canvas (then the song's video comes first only by its own choice, [spotifyBeforeVideo]); [shown] what is up now.
 */
suspend fun playerCanvas(
    settings: AppSettings, song: com.prism.music.data.model.Song, repo: CanvasRepository,
    coverHidden: Boolean, metered: Boolean, coverAllowed: Boolean, loopFirst: Boolean,
    loop: suspend (hasCover: Boolean, spotifys: Boolean) -> CanvasArtwork?,
    shown: () -> CanvasArtwork?, show: (CanvasArtwork?) -> Unit,
    spotifyHidden: Boolean = false,
): Unit = kotlinx.coroutines.coroutineScope {
    val asked = repo.spotifyAsked()
    if (!settings.behavior.canvas.enabled && !asked) { show(null); return@coroutineScope }
    val spotifyNet = canvasNetworkAllowed(settings, metered)
    // The song's own switches (owner, 2026-11-16: each on its own): "Spotify canvas" off leaves Prism's animated cover,
    // "Animated cover" off leaves Spotify's canvas.
    val spotify = asked && !spotifyHidden
    val prismCover = coverAllowed && !coverHidden
    val coverWanted = canvasCoverWanted(settings, coverHidden, asked, spotifyHidden)
    // Once Spotify's late loop is up, Prism's cover (still being looked up) doesn't take its place.
    var spotifyUp = false
    var foundSpotifys = false
    val put: (CanvasArtwork?) -> Unit = { if (!spotifyUp || it?.spotify == true) show(it) }
    if (coverWanted && spotify && spotifyNet) launch {
        val late = repo.spotifyLate(song) ?: return@launch
        val now = shown()
        if (now?.spotify == true) return@launch
        if (loopFirst) { if (now?.clip == null) show(late) } else { spotifyUp = true; show(late) }
    }
    showCanvas(
        loopFirst,
        cover = { early ->
            // Spotify's canvas by the loops' mobile-data rule, Prism's animated cover by its own ([coverAllowed]).
            if (coverWanted && (prismCover || (spotify && spotifyNet))) {
                val known = repo.cached(song, spotifyOk = spotifyNet && !spotifyHidden, prismOk = prismCover)
                early(known)
                if (known == null) kotlinx.coroutines.delay(500)
                repo.canvasFor(song, spotifyOk = spotifyNet && !spotifyHidden, prismOk = prismCover).also { foundSpotifys = it?.spotify == true }
            } else null
        },
        loop = { hasCover -> loop(hasCover, foundSpotifys) },
        show = put,
    )
}

/** Sharp where it fills the screen, lighter on the cover (plan §11a R1); "lighter" is 480 everywhere. */
fun canvasHeight(settings: AppSettings): Int = when {
    settings.behavior.canvas.lighter -> 480
    settings.behavior.canvas.fillsBackground -> 1080
    else -> 720
}

/**
 * Whether a loop may be fetched now: on Wi-Fi always; on mobile data only with "Canvas from videos" in "Use mobile data
 * for" and Data saver off (Data saver, like the rest of Prism's, only bites on mobile data).
 */
fun canvasNetworkAllowed(settings: AppSettings, metered: Boolean): Boolean =
    !metered || (settings.behavior.canvas.videosOnCellular && !settings.dataSaver)

/**
 * Whether a loop may be prepared ahead of time ([CanvasAhead]): only on an unmetered connection and never with Data
 * saver, whatever the mobile-data chip says (as today's next-song prefetch keeps to Wi-Fi).
 */
fun canvasMayPrepare(settings: AppSettings, metered: Boolean): Boolean = !metered && !settings.dataSaver

// ============================================================================ ClipDecode.kt

/**
 * Reads a kept Canvas loop's frames small, once, for [ClipRefine] (1.8.6): the phone's own video decoder, no picture
 * shown, each frame reduced to a brightness grid, and a handful looked at by Android's own face finder
 * (`android.media.FaceDetector`: part of the system, nothing leaves the phone). A few seconds of work per song, off the
 * main thread, with a time limit; anything this phone can't do here (a decoder that won't hand frames out, a file it
 * can't read) gives null and the loop plays as the finder guessed it.
 */
object ClipDecode : ClipRefiner {
    /** At most this long on one loop. */
    private const val BUDGET_MS = 12_000L
    /** Faces are looked for about this often, in a picture this wide. */
    private const val FACE_EVERY_MS = 450L
    private const val FACE_W = 480
    private const val MAX_FACES = 3

    /** How long the last loops took here and what they said, for Share diagnostics and the tests. */
    @Volatile var last: String? = null; private set

    override suspend fun refine(file: File, loop: VideoClip): ClipRefine.Refined? = withContext(Dispatchers.Default) {
        val began = System.currentTimeMillis()
        // The file's own clock starts at 0 where the kept part starts.
        val start = (loop.startMs - loop.fileStartMs).coerceAtLeast(0)
        var plain = false
        val read = runCatching {
            hurriedFirst({ it.frames.size >= MIN_FRAMES }) { hurry ->
                plain = !hurry
                read(file, start, start + ClipRepository.MAX_LOOP_MS + 200, began + BUDGET_MS, hurry)
            }
        }.onFailure { last = "couldn't read ${file.name}: $it" }.getOrNull() ?: return@withContext null
        if (read.frames.size < MIN_FRAMES) { last = "only ${read.frames.size} frames from ${file.name}"; return@withContext null }
        val r = ClipRefine.judge(read.frames, read.faces, start, loop.bars)
        last = "${read.frames.size} frames, ${read.faces.size} faces, ${r.cutsMs.size} cuts, ${if (r.flashing) "flashing" else "calm"}, " +
            "ends ${r.endMs - start} ms in, crop ${r.cropX ?: "kept"}, scenes ${r.crops.joinToString(" ") { "${it.fromMs - start}:${it.cropX}" }}, ${System.currentTimeMillis() - began} ms" +
            (if (plain) " (read again unhurried)" else "") +
            read.faces.joinToString(prefix = " [", postfix = "]") { "${it.timeMs - start}:${(it.x * 100).toInt()}/${(it.size * 100).toInt()}/${(it.confidence * 100).toInt()}" }
        // Back on the video's clock.
        r.copy(endMs = r.endMs + loop.fileStartMs, cutsMs = r.cutsMs.map { it + loop.fileStartMs }, crops = r.crops.map { it.copy(fromMs = it.fromMs + loop.fileStartMs) })
    }

    /** Fewer frames than this can't be judged. */
    private const val MIN_FRAMES = 30

    internal class Read(val frames: List<ClipRefine.Frame>, val faces: List<ClipRefine.Face>)

    /**
     * 1.8.7: the decoder is told this is work to get through, not playback to keep pace with (a decoder left to itself
     * may run at the video's own frame rate's pace). A hint only: the frames it gives are the same.
     */
    internal fun hurried(format: MediaFormat): MediaFormat = format.apply {
        setInteger(MediaFormat.KEY_PRIORITY, 1)
        setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
    }

    /**
     * Reads hurried first; a decoder that refuses the hint or gives too few frames with it ([enough]) is read again
     * without it, as before 1.8.7. Never fewer looks than before: a loop is not shown unchecked because of the hint.
     */
    internal fun <T : Any> hurriedFirst(enough: (T) -> Boolean, read: (hurry: Boolean) -> T): T {
        val first = try { read(true) } catch (e: Exception) { null }
        if (first != null && enough(first)) return first
        return read(false)
    }

    private fun read(file: File, fromMs: Long, toMs: Long, deadline: Long, hurry: Boolean): Read {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val frames = ArrayList<ClipRefine.Frame>(300); val faces = java.util.Collections.synchronizedList(ArrayList<ClipRefine.Face>())
        // Faces are looked for beside the decoding (two at a time), so they add little to the wait.
        val lookers = java.util.concurrent.Executors.newFixedThreadPool(2)
        val looks = ArrayList<java.util.concurrent.Future<*>>()
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: return Read(frames, faces)
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            extractor.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            if (hurry) hurried(format)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var fed = false; var done = false
            var nextFace = fromMs
            while (!done && System.currentTimeMillis() < deadline) {
                if (!fed) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (size < 0 || extractor.sampleTime > toMs * 1000) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true
                        } else {
                            codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o >= 0) {
                    val ms = info.presentationTimeUs / 1000
                    if (info.size > 0 && ms in fromMs..toMs) codec.getOutputImage(o)?.use { image ->
                        frames += ClipRefine.Frame(ms, grid(image))
                        if (ms >= nextFace) { nextFace = ms + FACE_EVERY_MS; grey(image)?.let { g -> looks += lookers.submit { faces += facesIn(g, ms) } } }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                }
            }
            looks.forEach { runCatching { it.get(3, java.util.concurrent.TimeUnit.SECONDS) } }
        } finally {
            lookers.shutdownNow()
            runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { extractor.release() }
        }
        frames.sortBy { it.timeMs }
        return Read(frames, faces.sortedBy { it.timeMs })
    }

    /** The picture's brightness on the grid: four points to a cell. */
    private fun grid(image: Image): ByteArray {
        val plane = image.planes[0]; val buf = plane.buffer
        val crop = image.cropRect; val w = crop.width(); val h = crop.height()
        val out = ByteArray(ClipRefine.GRID_W * ClipRefine.GRID_H)
        for (gy in 0 until ClipRefine.GRID_H) for (gx in 0 until ClipRefine.GRID_W) {
            var sum = 0
            for (sy in 0..1) for (sx in 0..1) {
                val x = crop.left + ((gx + 0.25f + 0.5f * sx) * w / ClipRefine.GRID_W).toInt().coerceIn(0, w - 1)
                val y = crop.top + ((gy + 0.25f + 0.5f * sy) * h / ClipRefine.GRID_H).toInt().coerceIn(0, h - 1)
                sum += buf.get(y * plane.rowStride + x * plane.pixelStride).toInt() and 0xff
            }
            out[gy * ClipRefine.GRID_W + gx] = (sum / 4).toByte()
        }
        return out
    }

    /** A small grey copy of a frame, for the face finder (made here, while the decoder's picture is still ours). */
    private fun grey(image: Image): Bitmap? {
        val plane = image.planes[0]; val buf = plane.buffer
        val crop = image.cropRect; val w = crop.width(); val h = crop.height()
        if (w < 64 || h < 64) return null
        // The finder wants an even width and RGB 565.
        val bw = FACE_W; val bh = (FACE_W.toLong() * h / w).toInt().coerceAtLeast(2) and 1.inv()
        val pixels = IntArray(bw * bh)
        for (y in 0 until bh) {
            val row = (crop.top + y.toLong() * h / bh).toInt() * plane.rowStride
            for (x in 0 until bw) {
                val v = buf.get(row + (crop.left + (x.toLong() * w / bw).toInt()) * plane.pixelStride).toInt() and 0xff
                pixels[y * bw + x] = (0xff shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565)
        bitmap.setPixels(pixels, 0, bw, 0, 0, bw, bh)
        return bitmap
    }

    /** The faces in a frame's grey copy (which is let go of here). */
    private fun facesIn(bitmap: Bitmap, ms: Long): List<ClipRefine.Face> {
        val bw = bitmap.width; val bh = bitmap.height
        val found = arrayOfNulls<FaceDetector.Face>(MAX_FACES)
        val n = FaceDetector(bw, bh, MAX_FACES).findFaces(bitmap, found)
        bitmap.recycle()
        val mid = PointF()
        return (0 until n).mapNotNull { found[it] }.filter { it.confidence() >= 0.4f }.map {
            it.getMidPoint(mid)
            ClipRefine.Face(ms, mid.x / bw, it.eyesDistance() / bw, it.confidence())
        }
    }
}

// ============================================================================ ClipFetch.kt

/** What [ClipFetcher.fetch] gives back. */
sealed interface ClipFetch {
    /**
     * A loop on the phone. Times are in the video's own time, so they can be stored; the file's own time starts at 0,
     * which is [startMs] (a key frame: the first kept fragment's start).
     */
    data class Got(
        val file: File,
        val height: Int,
        val itag: Int,
        val startMs: Long,
        val endMs: Long,
        /** Every key frame in the kept seconds (fragment starts among them), in the video's time: where a loop can start. */
        val keyFramesMs: List<Long>,
        val bytes: Long,
        val fromNetwork: Boolean,
        val saved: Boolean,
        /** What a fetch over the network spent its time on ("answer 210 ms, head 150 ms, fragments 442 ms"), for [CanvasTimes]. */
        val steps: String = "",
    ) : ClipFetch

    data class None(val why: Why, val detail: String = "") : ClipFetch

    enum class Why {
        /** Nothing kept, and the caller's rules (Wi-Fi only, data saver…) said no network. */
        NOT_ALLOWED,
        /** The video's player answer could not be had, or says it can't be played (age, region, private…). */
        UNPLAYABLE,
        /** No video-only H.264 stream with an index (see [ClipFetcher.chooseStream]). */
        NO_STREAM,
        /** The asked seconds lie outside the video. */
        OUT_OF_RANGE,
        /** The fetch failed (refused twice, cut short, malformed). */
        NETWORK,
    }
}

/**
 * The visionOS player answers the finder just had (1.8.7), so the fetch that follows within minutes asks for none again:
 * one request less (about 0.2 s) before the fragments. It is the same request with the same answer; an answer is taken
 * once, and only while fresh (its links last hours, it is kept minutes), so a link turned away gets a fresh answer as
 * before. A handful kept, in memory only.
 */
class PlayerAnswers(private val keepMs: Long = 10 * 60_000L, private val clock: () -> Long = System::currentTimeMillis) {
    private val kept = LinkedHashMap<String, Pair<Long, JsonObject>>()

    @Synchronized fun put(videoId: String, answer: JsonObject) {
        kept.remove(videoId)
        kept[videoId] = clock() to answer
        while (kept.size > MAX) kept.remove(kept.keys.first())
    }

    /** [videoId]'s answer if one is fresh; it is gone afterwards either way. */
    @Synchronized fun take(videoId: String): JsonObject? {
        val (at, answer) = kept.remove(videoId) ?: return null
        return answer.takeIf { clock() - at in 0..keepMs }
    }

    private companion object { const val MAX = 8 }
}

/**
 * Fetches a few seconds of a music video for Canvas (plan §3.4, row 4.2): only the fragments that hold them, of the
 * video-only H.264 stream, and keeps them as a small MP4 that plays by itself offline ([ClipFiles]).
 *
 * Two requests a loop: the stream's first couple of KB (its init segment and index), then the wanted fragments as one
 * byte range. The link comes from a fresh player answer every time (links expire in hours) and is never kept; a link
 * turned away (403) gets one fresh answer and one more try.
 *
 * [http] is the app's stream client, whose interceptor turns a Range header into the ranged POST googlevideo wants
 * (and stitches long reads from short ones). [player] is the visionOS player answer for a video id.
 */
class ClipFetcher(
    private val http: OkHttpClient,
    private val player: suspend (videoId: String) -> JsonObject,
    private val files: ClipFiles,
    /** The most media one fetch takes, whichever of the two comes first (fragments are dropped from the end). */
    private val capMs: Long = 20_000,
    private val capBytes: Long = 12L shl 20,
    /** The player answers the finder just had for the same videos (1.8.7): the first try takes its link from one. */
    private val answers: PlayerAnswers? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Fetches under way, so the player and the next-song preparation asking for the same loop share one. */
    private val inFlight = HashMap<String, Deferred<ClipFetch>>()

    /**
     * The loop for [videoId]'s [startMs]..[endMs]: a kept file when there is one (no network at all), else fetched at
     * the best height up to [maxHeight] if [allowed] says the network may be used now (the caller folds Wi-Fi, the
     * mobile-data chip and Data saver into it). [saved] keeps it with the song's download. A kept file below
     * [minHeight] doesn't count (to fetch a sharper one); offline callers leave it at 0.
     */
    suspend fun fetch(
        videoId: String, startMs: Long, endMs: Long, maxHeight: Int, saved: Boolean,
        allowed: () -> Boolean, minHeight: Int = 0,
    ): ClipFetch {
        require(endMs > startMs) { "endMs must be after startMs" }
        val kept = withContext(Dispatchers.IO) { files.find(videoId, startMs, endMs, minHeight) }
        if (kept != null) return withContext(Dispatchers.IO) { gotFromFile(if (saved) files.save(kept) else kept) }
        if (!allowed()) return ClipFetch.None(ClipFetch.Why.NOT_ALLOWED)
        val key = "$videoId/$startMs-$endMs/$maxHeight/$minHeight"
        val job = synchronized(inFlight) {
            inFlight[key] ?: scope.async(start = CoroutineStart.LAZY) {
                try { network(videoId, startMs, endMs, maxHeight, saved) } finally { synchronized(inFlight) { inFlight.remove(key) } }
            }.also { inFlight[key] = it }
        }
        val got = job.await()
        // A second asker wanted it saved, the first didn't: same file, moved.
        if (saved && got is ClipFetch.Got && !got.saved) {
            val moved = withContext(Dispatchers.IO) {
                ClipFiles.parse(got.file, false)?.let { files.save(it) }
            }
            if (moved != null) return got.copy(file = moved.file, saved = true)
        }
        return got
    }

    /** One stream, as the player answer lists it. */
    data class Stream(
        val itag: Int, val url: String, val height: Int, val fps: Int, val contentLength: Long,
        val initEnd: Long, val indexStart: Long, val indexEnd: Long,
    )

    private suspend fun network(videoId: String, startMs: Long, endMs: Long, maxHeight: Int, saved: Boolean): ClipFetch {
        var lastError = ""
        val steps = StringBuilder()
        for (attempt in 0..1) {
            val asked = System.nanoTime()
            // The finder's answer for this video, if it had one minutes ago; a link turned away gets a fresh one.
            val known = if (attempt == 0) answers?.take(videoId) else null
            val answer = known ?: try { player(videoId) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                return ClipFetch.None(ClipFetch.Why.UNPLAYABLE, e.message.orEmpty())
            }
            if (steps.isNotEmpty()) steps.append(", again: ")
            steps.append("answer ").append((System.nanoTime() - asked) / 1_000_000).append(" ms").append(if (known != null) " (the finder's)" else "")
            val status = answer.str("playabilityStatus", "status")
            if (status != "OK") return ClipFetch.None(ClipFetch.Why.UNPLAYABLE, status ?: "no status")
            val stream = chooseStream(answer, maxHeight) ?: return ClipFetch.None(ClipFetch.Why.NO_STREAM)
            try {
                return cut(videoId, stream, startMs, endMs, saved, steps)
            } catch (e: Refused) {
                // An expired or turned-away link: once more with a fresh one.
                lastError = e.message.orEmpty()
            } catch (e: OutOfRange) {
                return ClipFetch.None(ClipFetch.Why.OUT_OF_RANGE, e.message.orEmpty())
            } catch (e: IOException) {
                return ClipFetch.None(ClipFetch.Why.NETWORK, e.message.orEmpty())
            }
        }
        return ClipFetch.None(ClipFetch.Why.NETWORK, lastError)
    }

    private class Refused(message: String) : IOException(message)
    private class OutOfRange(message: String) : IOException(message)

    private fun cut(videoId: String, stream: Stream, startMs: Long, endMs: Long, saved: Boolean, steps: StringBuilder): ClipFetch.Got {
        // The init segment (ftyp + moov) and the index (sidx) sit together at the head: one small request.
        val asked = System.nanoTime()
        val head = get(stream.url, 0, stream.indexEnd) { it.readByteArray() }
        val gotHead = System.nanoTime()
        steps.append(", head ").append((gotHead - asked) / 1_000_000).append(" ms")
        if (head.size.toLong() != stream.indexEnd + 1) throw IOException("Head: ${head.size} bytes, wanted ${stream.indexEnd + 1}")
        val sidx = Fmp4.parseSidx(head, stream.indexStart.toInt())
        val initBytes = head.copyOfRange(0, stream.indexStart.toInt())
        val init = Fmp4.parseInit(initBytes)
        val pick = pickFragments(sidx, startMs, endMs, capMs, capBytes)
            ?: throw OutOfRange("$startMs-$endMs ms is outside the video's ${sidx.fragments.lastOrNull()?.let(sidx::endMs) ?: 0} ms")
        val frags = pick.fragments
        val from = frags.first().offset
        val to = frags.last().end - 1
        val tmp = files.temp(saved)
        try {
            val keys = ArrayList<Long>()
            tmp.sink().buffer().use { out ->
                out.write(initBytes)
                val sidxStart = initBytes.size.toLong()
                val sidxSize = Fmp4.sidxSize(frags.size)
                // The first moof's own decode time is the shift; it is read from the moof, not assumed from the index.
                get(stream.url, from, to) { src ->
                    val firstHeader = src.peek().readByteArray(8)
                    val firstSize = Fmp4.u32(firstHeader, 0)
                    if (String(firstHeader, 4, 4, Charsets.ISO_8859_1) != "moof" || firstSize > 4L shl 20) throw IOException("Range doesn't start on a moof")
                    val shift = Fmp4.decodeTime(src.peek().readByteArray(firstSize))
                    // The index keeps the first fragment's presentation offset from its decode time (the B-frame delay).
                    val shiftInSidx = shift * sidx.timescale / init.mediaTimescale
                    Fmp4.writeSidx(out, sidx.referenceId, sidx.timescale, (frags.first().startTicks - shiftInSidx).coerceAtLeast(0), frags)
                    val moved = sidxStart + sidxSize - from
                    keys += Fmp4.copyFragments(src, out, to - from + 1, init, shift, moved)
                }
            }
            val gotFragments = System.nanoTime()
            val startOut = sidx.startMs(frags.first())
            val endOut = sidx.endMs(frags.last())
            val kept = files.keep(tmp, videoId, stream.height, stream.itag, startOut, endOut, pick.capped, saved)
            val keyMs = mergeKeys(keys.map { it * 1000 / init.mediaTimescale }, frags.map(sidx::startMs))
            steps.append(", fragments ").append((gotFragments - gotHead) / 1_000_000).append(" ms (").append((to - from + 1) / 1024).append(" KB)")
                .append(", kept ").append((System.nanoTime() - gotFragments) / 1_000_000).append(" ms")
            return ClipFetch.Got(kept.file, stream.height, stream.itag, startOut, endOut, keyMs, kept.file.length(), fromNetwork = true, saved = saved, steps = steps.toString())
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** Asks for bytes [from]..[to] of [url]; a refusal is [Refused], so the caller can ask for a fresh link. */
    private fun <T> get(url: String, from: Long, to: Long, read: (okio.BufferedSource) -> T): T {
        val req = Request.Builder().url(url).header("Range", "bytes=$from-$to").build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 410 || resp.code == 401) throw Refused("HTTP ${resp.code} for bytes $from-$to")
            if (resp.code != 206 && !(resp.code == 200 && from == 0L && resp.body.contentLength() == to + 1)) {
                throw IOException("HTTP ${resp.code} for bytes $from-$to")
            }
            val len = resp.body.contentLength()
            if (len >= 0 && len != to - from + 1) throw IOException("Got $len bytes for $from-$to")
            return try { read(resp.body.source()) } catch (e: IOException) {
                // A later chunk of a stitched read turned away: as the first one would be.
                if (e.message?.contains("403") == true) throw Refused(e.message.orEmpty()) else throw e
            }
        }
    }

    /** A kept file as a result: its key frames are read back from its own moofs (no network, no side files). */
    private fun gotFromFile(k: ClipFiles.Kept): ClipFetch.Got {
        val keys = runCatching { keyFramesOf(k.file) }.getOrDefault(emptyList()).map { k.startMs + it }
        return ClipFetch.Got(k.file, k.height, k.itag, k.startMs, k.endMs, keys.ifEmpty { listOf(k.startMs) }, k.file.length(), fromNetwork = false, saved = k.saved)
    }

    companion object {
        /** The heights a loop is cut at, best first. */
        val LADDER = listOf(1080, 720, 480, 360)

        /**
         * The stream to cut from: video-only H.264 with a direct link and an index, the best height on [LADDER] not
         * above [maxHeight]. At a height the lowest frame rate; a height with only 50/60 frames a second gives way to
         * the next one down that has 30 or fewer (a loop doesn't need the frames, and they cost decoding), unless no
         * height has, when the lowest frame rate at the best height is taken.
         */
        fun chooseStream(answer: JsonObject, maxHeight: Int): Stream? {
            val all = answer.arr("streamingData", "adaptiveFormats").orEmpty().mapNotNull { e ->
                val f = e as? JsonObject ?: return@mapNotNull null
                val mime = f.str("mimeType") ?: return@mapNotNull null
                if (!mime.startsWith("video/mp4") || !mime.contains("avc1")) return@mapNotNull null
                val url = f.str("url") ?: return@mapNotNull null
                val init = f.obj("initRange") ?: return@mapNotNull null
                val index = f.obj("indexRange") ?: return@mapNotNull null
                val w = f.str("width")?.toIntOrNull() ?: 0
                val h = f.str("height")?.toIntOrNull() ?: 0
                // "1080p" is the shorter side's lines: a 21:9 film's is 1920×800, an upright video's 1080×1920.
                val lines = f.str("qualityLabel")?.takeWhile { it.isDigit() }?.toIntOrNull()
                    ?: if (w > 0 && h > 0) minOf(w, h) else h
                Stream(
                    itag = f.str("itag")?.toIntOrNull() ?: return@mapNotNull null,
                    url = url,
                    height = lines,
                    fps = f.str("fps")?.toIntOrNull() ?: 30,
                    contentLength = f.str("contentLength")?.toLongOrNull() ?: 0,
                    initEnd = init.str("end")?.toLongOrNull() ?: return@mapNotNull null,
                    indexStart = index.str("start")?.toLongOrNull() ?: return@mapNotNull null,
                    indexEnd = index.str("end")?.toLongOrNull() ?: return@mapNotNull null,
                ).takeIf { it.indexStart > it.initEnd && it.indexEnd > it.indexStart && it.indexEnd < 1L shl 20 }
            }
            val ladder = LADDER.filter { it <= maxHeight }
            for (h in ladder) {
                all.filter { it.height == h && it.fps <= 30 }.sortedWith(compareBy({ it.fps }, { it.itag })).firstOrNull()?.let { return it }
            }
            for (h in ladder) {
                all.filter { it.height == h }.sortedWith(compareBy({ it.fps }, { it.itag })).firstOrNull()?.let { return it }
            }
            return null
        }

        data class Pick(val fragments: List<Fmp4.Fragment>, val capped: Boolean)

        /**
         * The fragments that hold [startMs]..[endMs]: from the one [startMs] falls in (so the loop starts on its key
         * frame) through the one [endMs] falls in. Dropped from the end past [capMs] of media or [capBytes], but the
         * first is always kept. Null when the start is past the video's end.
         */
        fun pickFragments(sidx: Fmp4.Sidx, startMs: Long, endMs: Long, capMs: Long, capBytes: Long): Pick? {
            val frags = sidx.fragments
            if (frags.isEmpty()) return null
            // Compared in the index's own ticks: a fragment ending at 3586.9 ms holds 3586 ms.
            val ts = sidx.timescale
            val first = frags.indexOfFirst { it.endTicks * 1000 > startMs * ts }.takeIf { it >= 0 } ?: return null
            var last = frags.indexOfFirst { it.endTicks * 1000 >= endMs * ts }.let { if (it < 0) frags.lastIndex else it }
            if (last < first) last = first
            val out = ArrayList<Fmp4.Fragment>()
            var bytes = 0L
            for (i in first..last) {
                val f = frags[i]
                val span = sidx.endMs(f) - sidx.startMs(frags[first])
                if (out.isNotEmpty() && (span > capMs || bytes + f.size > capBytes)) return Pick(out, capped = true)
                out += f
                bytes += f.size
            }
            return Pick(out, capped = false)
        }

        /**
         * The samples marked as key frames, plus the fragment starts the index promises are key frames (a fragment's
         * first sample is marked too, so they mostly agree; one counted from the index and one from the samples can
         * differ by a rounding millisecond, kept once).
         */
        fun mergeKeys(samples: List<Long>, fragmentStarts: List<Long>): List<Long> {
            val out = samples.distinct().sorted().toMutableList()
            for (s in fragmentStarts) if (out.none { kotlin.math.abs(it - s) <= 2 }) out += s
            return out.sorted()
        }

        /** The key frames of a kept file, in its own time (0 = its first frame), from its moofs. */
        fun keyFramesOf(file: File): List<Long> {
            val raf = java.io.RandomAccessFile(file, "r")
            raf.use {
                val head = ByteArray(minOf(raf.length(), 64L * 1024).toInt())
                raf.readFully(head)
                val boxes = Fmp4.boxes(head, 0, head.size)
                val moov = boxes.firstOrNull { it.type == "moov" } ?: return emptyList()
                val init = Fmp4.parseInit(head.copyOfRange(0, moov.end))
                val out = ArrayList<Long>()
                var p = 0L
                val hdr = ByteArray(16)
                while (p + 8 <= raf.length()) {
                    raf.seek(p)
                    raf.readFully(hdr, 0, 8)
                    var size = Fmp4.u32(hdr, 0)
                    if (size == 1L) { raf.readFully(hdr, 8, 8); size = Fmp4.u64(hdr, 8) }
                    if (size < 8 || p + size > raf.length()) break
                    if (String(hdr, 4, 4, Charsets.ISO_8859_1) == "moof" && size < 4L shl 20) {
                        val moof = ByteArray(size.toInt())
                        raf.seek(p)
                        raf.readFully(moof)
                        out += Fmp4.keyFrameTicks(moof, init).map { it * 1000 / init.mediaTimescale }
                    }
                    p += size
                }
                return out.distinct().sorted()
            }
        }
    }
}
