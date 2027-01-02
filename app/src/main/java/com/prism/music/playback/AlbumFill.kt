package com.prism.music.playback

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.model.Song
import com.prism.music.tr
import com.prism.music.trp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ln
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The album a playing song came without (#312: songs from Speed dial had no album to go to), from YouTube's queue for
 * it, whose first item is the song itself as YouTube Music's player lists it.
 */
object AlbumFill {
    /** Worth asking for: a song from YouTube Music with no album (videos, episodes, live streams and files have none). */
    fun wanted(song: Song): Boolean =
        song.album?.id == null && !song.isVideo && !song.isEpisode && !song.isLive && !song.isLocal && !song.isUpload

    /** [song] with the album [found] lists for it, or null when it lists none (or not this song). */
    fun withAlbum(song: Song, found: List<Song>): Song? {
        val album = found.firstOrNull { it.id == song.id }?.album?.takeIf { it.id != null && it.title.isNotBlank() } ?: return null
        return song.copy(album = album)
    }
}

/**
 * A music video playing as its own sound (no song of its length was found to play in its place) shows its song's cover
 * once that's found (Reddit 1.7.9); #328: its song's album too, when the video has none, so the player's title and
 * "Go to album" lead to it. Its title, artists and length stay the video's: that's what plays.
 */
object VideoCover {
    fun withSong(video: Song, song: Song, cover: String): Song = video.copy(
        thumbnail = cover,
        album = video.album?.takeIf { it.id != null } ?: song.album?.takeIf { it.id != null && it.title.isNotBlank() } ?: video.album,
    )
}

// ============================================================================ AudioDiagnostics.kt

/**
 * Playback diagnostics (Settings → About → Playback diagnostics, off by default): a log on the phone of what the audio
 * did, for chasing stutters on one listener's headphones. It records the AudioTrack being made and remade, underruns
 * (how long the player went without feeding it), Media3's own audio warnings, every audio device appearing and going,
 * every time Prism points the player at an output, how long Prism's own audio processing takes per buffer, and the
 * heavy background work (song scans, Sing, video sync) running beside the music. The listener marks the moments they
 * heard a stutter; [export] puts it all, with this app's own logcat, into one text file they can share. Nothing leaves
 * the phone unless they share it.
 *
 * Writing happens on its own thread (dropped when it falls behind), so the log can't slow the audio it watches.
 */
object AudioDiagnostics {
    @Volatile var enabled = false
        private set

    private var file: File? = null
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val writer = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(4_000), ThreadPoolExecutor.DiscardPolicy())

    fun init(context: Context) {
        file = File(context.filesDir, "diagnostics/audio.log").also { it.parentFile?.mkdirs() }
        summaryFile = File(context.filesDir, "diagnostics/diagnostics-summary.json")
    }

    /** 1.8.7: counts since the playback service started (it calls [SessionCounters.reset] as it starts). */
    val session = SessionCounters()

    private var summaryFile: File? = null

    /**
     * The tick's line ([session]'s counts, after [line]) and the session's counts written to `diagnostics-summary.json`
     * (`{"session": {...}}`), only while diagnostics are on.
     */
    fun tick(line: String) {
        if (!enabled) return
        log("tick", "$line; ${session.line()}")
        val json = session.json()
        val f = summaryFile ?: return
        writer.execute { runCatching { writeAtomically(f, json) } }
    }

    /** Turned on or off from the setting; [header] describes the phone and the audio settings at the start. */
    fun setEnabled(on: Boolean, header: () -> String) {
        if (on == enabled) return
        if (on) {
            enabled = true
            log("start", header())
        } else {
            log("stop", "diagnostics switched off")
            enabled = false
        }
    }

    /** One line in the log ([kind] is a short tag: "track", "underrun", "device", "route", "scan", "mark"…). */
    fun log(kind: String, message: String) {
        if (!enabled) return
        // The release check's night hunt reads these from logcat (a release build's files can't be read over adb):
        // only when it sets `adb shell setprop log.tag.PrismDiag DEBUG`, never otherwise.
        if (android.util.Log.isLoggable("PrismDiag", android.util.Log.DEBUG)) android.util.Log.d("PrismDiag", "[$kind] $message")
        val line = "${synchronized(stamp) { stamp.format(Date()) }} [$kind] $message\n"
        writer.execute { append(line) }
    }

    @Volatile private var lastMemSnapshotAt = 0L

    /**
     * Logs a lightweight process RSS, native heap, and Java heap snapshot off the main thread
     * whenever high-memory lifecycle events happen (modal open, video download, onTrimMemory).
     */
    fun logMemorySnapshot(reason: String) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        val urgent = reason.startsWith("trim-") || reason == "low-memory"
        if (!urgent && now - lastMemSnapshotAt < 1_500L) return
        lastMemSnapshotAt = now
        writer.execute {
            runCatching {
                val rt = Runtime.getRuntime()
                val javaUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
                val javaMaxMb = rt.maxMemory() / (1024L * 1024L)
                val nativeMb = android.os.Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)
                val rssMb = readProcessRssMb()
                val msg = buildString {
                    append(reason)
                    if (rssMb >= 0L) append(" rss=").append(rssMb).append("MB")
                    append(" native=").append(nativeMb).append("MB")
                    append(" java=").append(javaUsedMb).append('/').append(javaMaxMb).append("MB")
                }
                val line = "${synchronized(stamp) { stamp.format(Date()) }} [mem] $msg\n"
                append(line)
            }
        }
    }

    internal fun readProcessRssMb(): Long = runCatching {
        val status = File("/proc/self/status")
        if (!status.canRead()) return@runCatching -1L
        val rssLine = status.useLines { seq -> seq.firstOrNull { it.startsWith("VmRSS:") } } ?: return@runCatching -1L
        val kb = rssLine.substringAfter("VmRSS:").trim().substringBefore(' ').toLongOrNull() ?: return@runCatching -1L
        kb / 1024L
    }.getOrDefault(-1L)

    private fun append(line: String) {
        val f = file ?: return
        runCatching {
            // Kept to the last ~1.5 MB: the older half goes once it's full.
            if (f.length() > MAX_BYTES) {
                val keep = f.readText().takeLast((MAX_BYTES / 2).toInt())
                f.writeText("… (older lines dropped)\n" + keep.substringAfter('\n'))
            }
            f.appendText(line)
        }
    }

    // ------------------------------------------------------------------ Prism's own audio processing

    private class Timing(var buffers: Int = 0, var busyNs: Long = 0, var audioNs: Long = 0, var worstNs: Long = 0, var slow: Int = 0)

    private val timings = LinkedHashMap<String, Timing>()

    /**
     * A processor ([name]) took from [startNs] until now on a buffer of [frames] frames at [rate] Hz (wall time, so a
     * thread kept waiting by other work counts too). Summed for [summary], where a buffer over a fifth of the time it
     * plays for counts as slow; one over half of it is logged on its own.
     */
    fun processed(name: String, startNs: Long, frames: Int, rate: Int) {
        if (!enabled || frames <= 0 || rate <= 0) return
        val took = System.nanoTime() - startNs
        val plays = frames * 1_000_000_000L / rate
        synchronized(timings) {
            val t = timings.getOrPut(name) { Timing() }
            t.buffers++; t.busyNs += took; t.audioNs += plays
            if (took > t.worstNs) t.worstNs = took
            if (took > plays / 5) t.slow++
        }
        if (took > plays / 2) log("slow", "$name took %.1f ms on a %.1f ms buffer".format(took / 1e6, plays / 1e6))
    }

    /** The processing since the last summary, one line per processor; called every few seconds while playing. */
    fun summary(): String? = synchronized(timings) {
        if (timings.isEmpty()) return null
        timings.entries.joinToString("; ") { (n, t) ->
            "$n %.2f%% of real time, worst %.1f ms, %d slow".format(if (t.audioNs > 0) t.busyNs * 100.0 / t.audioNs else 0.0, t.worstNs / 1e6, t.slow)
        }.also { timings.clear() }
    }

    // ------------------------------------------------------------------ Devices

    /** "Bluetooth A2DP 'AirPods Pro' #23" (no addresses: they'd identify the headphones). */
    fun describe(d: AudioDeviceInfo?): String {
        if (d == null) return "none (follow the system)"
        val type = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired headphones"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired headset"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO (calls/mic)"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
            AudioDeviceInfo.TYPE_HDMI -> "HDMI"
            else -> if (Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET) "Bluetooth LE headset"
                else if (Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER) "Bluetooth LE speaker"
                else if (Build.VERSION.SDK_INT >= 33 && d.type == AudioDeviceInfo.TYPE_BLE_BROADCAST) "Bluetooth LE broadcast"
                else "type ${d.type}"
        }
        val dir = when { d.isSink && d.isSource -> "in/out"; d.isSink -> "out"; else -> "in" }
        return "$type '${d.productName}' $dir #${d.id}"
    }

    fun devices(context: Context, which: Int = AudioManager.GET_DEVICES_OUTPUTS): String =
        context.getSystemService(AudioManager::class.java)?.getDevices(which)?.joinToString(", ") { describe(it) } ?: "?"

    // ------------------------------------------------------------------ Export

    /**
     * Everything in one file in the share folder: [about] (the phone and settings now), the log, then this app's own
     * recent logcat (the AudioTrack's and Media3's own lines are there; an app can only read its own).
     */
    fun export(context: Context, about: String): File {
        val out = File(context.cacheDir, "share").apply { mkdirs() }
            .resolve("prism-playback-diagnostics-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.txt")
        // What's still queued is written first.
        runCatching { writer.submit {}.get(2, TimeUnit.SECONDS) }
        val logcat = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "4000", "--pid=${android.os.Process.myPid()}").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().use { it.readText() }.also { p.waitFor(5, TimeUnit.SECONDS) }
        }.getOrElse { "(couldn't read logcat: $it)" }
        out.writeText(
            buildString {
                append("Prism playback diagnostics\n").append(about).append("\n\n")
                append("===== Log =====\n").append(runCatching { file?.readText() }.getOrNull() ?: "(empty)").append('\n')
                // Crashes kept on the phone (CrashLog), newest first: the details of a crash that happened before now.
                val crashes = com.prism.music.CrashLog.text(context)
                if (crashes.isNotBlank()) append("===== Crashes =====\n").append(crashes).append('\n')
                append("===== This app's logcat =====\n").append(logcat)
            }
        )
        return out
    }

    /** The phone, Prism and every setting that touches the audio path, as they are now. */
    fun about(c: com.prism.music.AppContainer): String {
        val s = c.settings.current
        val n = c.nerdStats.value
        return buildString {
            append("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
            append("NOCT: ${com.prism.music.BuildConfig.VERSION_NAME} (${com.prism.music.BuildConfig.VERSION_CODE}) ${com.prism.music.BuildConfig.APPLICATION_ID}\n")
            val metered = c.app.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered
            // #372, #373, #377: with no secrets in it (cookie names, never their values).
            append("Account: ${com.prism.music.data.innertube.AccountSummary.of(s.cookie, s.authUser, s.dataSyncId, s.visitorData, s.behavior.accountSavedAt)}; YouTube takes requests as: ${c.innerTube.seen.value?.text ?: "not asked yet"}\n")
            append("Settings: Premium quality ${s.premiumStream} (${c.streams.premiumState.value}), Data saver ${s.dataSaver}, network metered $metered, history paused ${com.prism.music.data.HistoryPause.paused(s.behavior)}, ")
            append("quality ${s.audioQuality}, lossless ${s.lossless}, normalize ${s.normalize}, ")
            append("skip silence ${s.skipSilence}, crossfade ${s.mix.on} (${s.mix.seconds} s), DJ ${c.dj.onNow}\n")
            append("Now: ${n.codec} ${n.sampleRate} Hz → ${n.outputEncoding} ${n.outputSampleRate} Hz, decoder ${n.decoder}, offload ${n.offload}, underruns ${n.underruns}\n")
            append("Outputs: ${devices(c.app)}")
        }
    }

    /**
     * 1.8.6: the Canvas lines for the song playing ([com.prism.music.data.canvas.canvasDiagnostics]): the setting, what
     * shows, and why there is no loop from its music video. Reads the database and the loop folders: off the main thread.
     */
    suspend fun canvas(c: com.prism.music.AppContainer): String = runCatching {
        val song = c.player.currentSong.value
        val row = song?.let { c.canvasClips.row(it.id) }
        val kept = row?.videoId?.let { c.clipFiles.of(it) }.orEmpty()
        com.prism.music.data.canvas.canvasDiagnostics(
            stored = c.settings.stored.value, used = c.settings.current,
            metered = c.app.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == true,
            videoMode = c.player.videoMode.value, song = song, hidden = song != null && song.id in c.canvas.hiddenLoops.value,
            cover = song?.let { c.canvas.cached(it, spotifyOk = it.id !in c.canvas.hiddenSpotify.value, prismOk = it.id !in c.canvas.hidden.value) }, row = row, kept = kept,
            coverHidden = song != null && song.id in c.canvas.hidden.value,
            spotify = c.canvas.spotifyAsked(), spotifyHidden = song != null && song.id in c.canvas.hiddenSpotify.value,
        )
    }.getOrElse { "Canvas: couldn't read (${it.javaClass.simpleName})" }

    /** Clears the log (it starts again with a fresh header if diagnostics are on). */
    fun clear(header: () -> String) {
        runCatching { writer.submit { file?.delete() }.get(2, TimeUnit.SECONDS) }
        if (enabled) log("start", header())
    }

    private const val MAX_BYTES = 1_500_000L
}

// ============================================================================ AudioEffects.kt

/**
 * Serializes audio-session open/close broadcasts on a dedicated daemon thread so a stalled
 * Android audio server can never block the main thread.
 */
internal class EffectQueue(private val executor: ExecutorService) {
    fun run(task: () -> Unit) {
        try {
            executor.execute {
                try { task() } catch (e: Throwable) { android.util.Log.w("PrismEffects", "effect work failed", e) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Closed: the service is gone.
        }
    }

    fun close(last: () -> Unit) {
        run(last)
        executor.shutdown()
    }

    companion object {
        fun thread(): ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "PrismEffects").apply { isDaemon = true }
        }
    }
}

/**
 * Lightweight audio session announcer so Android / OEM system audio sessions know when
 * Prism's player opens and closes its audio session, plus output-device & encoding format helpers.
 */
class AudioEffects(
    private val context: Context,
    executor: ExecutorService = EffectQueue.thread(),
    private val announce: Boolean = true,
) {
    private val queue = EffectQueue(executor)

    // Touched only on the effects thread.
    private var sessionId = 0
    private var live = false
    private var trackBeforeSession = false
    private var announced = false

    /** Tests only: told of each announcement ("open 42", "close 42"). */
    @Volatile internal var trace: ((String) -> Unit)? = null

    /** Moves the session announcer to the player's audio session [newSession] (0 is ignored). */
    fun attach(newSession: Int) {
        if (newSession == 0) return
        queue.run { attachNow(newSession) }
    }

    /** The player made its audio track (Media3's onAudioTrackInitialized). */
    fun trackReady() {
        queue.run { trackReadyNow() }
    }

    /** Announces that the audio session is closed. */
    fun release(broadcast: Boolean = true) {
        queue.run { releaseNow(broadcast) }
    }

    /** Service shutting down: closes the session after queued work, then stops the thread. */
    fun shutdown() {
        queue.close { releaseNow(broadcast = true); sessionId = 0 }
    }

    private fun attachNow(newSession: Int) {
        if (newSession == sessionId) return
        val carried = sessionId == 0 && trackBeforeSession
        releaseNow(broadcast = true)
        sessionId = newSession
        live = false
        trackBeforeSession = false
        if (carried) trackReadyNow()
    }

    private fun trackReadyNow() {
        if (sessionId == 0) { trackBeforeSession = true; return }
        if (live) return
        live = true
        if (announce) {
            trace?.invoke("open $sessionId")
            context.sendBroadcast(Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            })
            announced = true
        }
    }

    private fun releaseNow(broadcast: Boolean) {
        if (sessionId != 0 && broadcast && announced) {
            trace?.invoke("close $sessionId")
            context.sendBroadcast(Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            })
            announced = false
        }
    }

    companion object {
        fun outputDevice(context: Context): String {
            val am = context.getSystemService(AudioManager::class.java) ?: return "Unknown"
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val preferred = listOf(
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            )
            val d = preferred.firstNotNullOfOrNull { t -> devices.firstOrNull { it.type == t } } ?: return "Unknown"
            val kind = when (d.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth"
                AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired"
                else -> "Speaker"
            }
            val name = d.productName?.toString()?.takeIf { it.isNotBlank() && it != android.os.Build.MODEL }
            return if (name != null) "$kind · $name" else kind
        }

        fun encodingName(encoding: Int): String = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
            AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM 24-bit"
            AudioFormat.ENCODING_PCM_32BIT -> "PCM 32-bit"
            AudioFormat.ENCODING_OPUS -> "Opus (offload)"
            AudioFormat.ENCODING_AAC_LC -> "AAC (offload)"
            else -> "Encoding $encoding"
        }
    }
}

// ============================================================================ BackgroundBudget.kt

/**
 * How much of the processor Prism's own heavy work may take while nobody needs it right now: song scans, video sync,
 * and Sing getting songs ready it wasn't asked for yet.
 *
 * A OnePlus 11 (#373's log, 1.8.1 and 1.8.1.1) had Prism closed three times by Android: "excessive cpu 295450 during
 * 300056", importance 400. Every five minutes Android looks at each process with no foreground service, and closes one
 * that used more than 25% of a core over the last five minutes while it has been in the background for up to ten
 * minutes, 10% up to fifteen, 2% after that ([ANDROID_LIMITS]). Nothing stopped the work when the listener left.
 *
 * The rule, in plain words: on screen, as before (a slow phone keeps it to a core's worth, so the screen's own threads
 * have the rest). While music plays with Prism out of sight, a core's worth at most: Android doesn't count a playing
 * app against it, but a phone in a pocket shouldn't run two cores flat out for the next three songs. With nothing playing
 * and nothing on screen: a little ([AWAY_SHARE]) for a minute, so a song in hand can finish, and then nothing at all
 * until the listener is back. The work waits where it is, asleep, and carries on.
 *
 * Only the pacing is here; each kind of work calls [pace] between its steps (never holding the main thread).
 */
object BackgroundBudget {
    enum class Where { ON_SCREEN, PLAYING, AWAY }

    /** Android's own limits: (in the background for at most this long) to (share of a core over a five-minute look). */
    internal val ANDROID_LIMITS = listOf(10 * 60_000L to 0.25, 15 * 60_000L to 0.10, Long.MAX_VALUE to 0.02)
    internal const val ANDROID_LOOK_MS = 5 * 60_000L

    /** Share of one core the whole process may be using for work to go on; negative: no limit. */
    internal fun share(where: Where, awayForMs: Long, slowPhone: Boolean): Double = when (where) {
        Where.ON_SCREEN -> if (slowPhone) ONE_CORE else -1.0
        Where.PLAYING -> ONE_CORE
        Where.AWAY -> if (awayForMs < AWAY_GRACE_MS) AWAY_SHARE else 0.0
    }

    /**
     * How long to rest now (ms) for [cpuMs] of processor time over [wallMs] of real time to come down to [share]; 0 when
     * it's within it. [share] 0 is "not at all": [HOLD_MS] at a time, however little has been used.
     */
    internal fun restMs(cpuMs: Long, wallMs: Long, share: Double): Long = when {
        share < 0 -> 0
        share == 0.0 -> HOLD_MS
        else -> ((cpuMs / share) - wallMs).toLong().coerceIn(0, MAX_REST_MS)
    }

    /** The arithmetic, on its own clocks (a test runs it on made-up ones). */
    internal class Gauge(private val wallNow: () -> Long, private val cpuNow: () -> Long) {
        private var from = wallNow()
        private var cpuFrom = cpuNow()
        private var awaySince = -1L

        /** How long the caller should rest before going on. */
        @Synchronized fun rest(where: Where, slowPhone: Boolean): Long {
            val now = wallNow()
            if (where == Where.AWAY) { if (awaySince < 0) awaySince = now } else awaySince = -1
            val cpu = cpuNow()
            val rest = restMs(cpu - cpuFrom, now - from, share(where, if (awaySince < 0) 0 else now - awaySince, slowPhone))
            // A fresh look every few seconds, so what ran a while ago doesn't count for or against what runs now.
            if (now - from >= LOOK_MS) { from = now; cpuFrom = cpu }
            return rest
        }
    }

    /** Where Prism is now; set once by the app container. Until then, no limit. */
    @Volatile internal var where: () -> Where = { Where.ON_SCREEN }
    @Volatile internal var slowPhone: () -> Boolean = { false }

    private val gauge by lazy { Gauge({ SystemClock.elapsedRealtime() }, { Process.getElapsedCpuTime() }) }
    /** Work a scheduled job does (Android counts a job's process apart, and the job has its own limits). */
    private val inJob = ThreadLocal<Boolean>()
    @Volatile private var saidHeld = false

    /** Runs [block], which a scheduled job asked for, outside the budget. For blocking work on this thread. */
    fun <T> asJob(scheduled: Boolean, block: () -> T): T {
        if (!scheduled) return block()
        inJob.set(true)
        try { return block() } finally { inJob.remove() }
    }

    /**
     * Rests here while the work is over its share, for as long as [goOn] says the work is still wanted. Off the main
     * thread. Throws [InterruptedException] as any sleep does.
     */
    fun pace(goOn: () -> Boolean = { true }) {
        if (inJob.get() == true) return
        while (goOn()) {
            val place = where()
            val rest = gauge.rest(place, slowPhone())
            if (place != Where.AWAY) saidHeld = false
            if (rest <= 0) break
            if (place == Where.AWAY && !saidHeld) {
                saidHeld = true
                AudioDiagnostics.log("background", "nothing playing and nothing on screen: song scans and the like go slowly, then wait")
                Log.i(TAG, "out of sight with nothing playing: waiting")
            }
            Thread.sleep(rest)
        }
    }

    private const val TAG = "PrismBudget"
    private const val ONE_CORE = 1.0
    /** Out of sight with nothing playing: well under Android's lowest limit that can apply in the first minutes. */
    internal const val AWAY_SHARE = 0.15
    /** For this long after the listener left; then the work waits. */
    internal const val AWAY_GRACE_MS = 60_000L
    /** How long held work sleeps between looks: long enough to cost nothing. */
    internal const val HOLD_MS = 5_000L
    private const val MAX_REST_MS = 5_000L
    private const val LOOK_MS = 5_000L
}

// ============================================================================ CoilBitmapLoader.kt

/**
 * The media session's covers (notification, lock screen, Android Auto, the watch), loaded like every other image in
 * Prism: from the covers kept on the phone first ([com.prism.music.data.ArtworkStore]), so a downloaded song shows its
 * cover offline too. Media3's own loader only knew the network.
 */
@UnstableApi
class CoilBitmapLoader(private val context: Context, private val scope: CoroutineScope) : BitmapLoader {
    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    /** The biggest side a session cover gets: no more than the system keeps, so it has nothing to scale (#594). */
    private val limit: Int by lazy { systemCoverLimit() }

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        BitmapFactory.decodeByteArray(data, 0, data.size)?.let { Futures.immediateFuture(fitted(it, limit)) }
            ?: Futures.immediateFailedFuture(IllegalArgumentException("Couldn't decode the cover"))

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = scope.future {
        val req = ImageRequest.Builder(context).data(uri.toString()).size(limit).allowHardware(false).build()
        val cached = (SingletonImageLoader.get(context).execute(req) as? SuccessResult)?.image?.toBitmap()
            ?: throw java.io.IOException("Couldn't load the cover")
        sessionCopy(cached, limit)
    }

    companion object {
        private const val SIZE = 544

        /** The session's loader (`PlaybackService`): every request gets a bitmap nobody has had before ([FreshCoverLoader]). */
        fun forSession(inner: BitmapLoader): BitmapLoader = FreshCoverLoader(inner)

        /**
         * The system's own limit for a media session's cover (`MediaSession.setMetadata` scales anything bigger, the
         * step that crashed on a recycled cover in #594), at most [SIZE].
         */
        fun systemCoverLimit(): Int {
            val res = android.content.res.Resources.getSystem()
            val id = res.getIdentifier("config_mediaMetadataBitmapMaxSize", "dimen", "android")
            val px = if (id != 0) runCatching { res.getDimensionPixelSize(id) }.getOrDefault(0) else 0
            return if (px > 0) minOf(SIZE, px) else SIZE
        }

        /** [bitmap] itself when it fits in [maxSide], else a scaled copy. */
        private fun fitted(bitmap: Bitmap, maxSide: Int): Bitmap {
            val side = maxOf(bitmap.width, bitmap.height)
            if (side <= maxSide) return bitmap
            val scale = maxSide.toFloat() / side
            return Bitmap.createScaledBitmap(
                bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true,
            )
        }

        /**
         * #594: the bitmap Coil returns is the one in its memory cache, shared with every other user of that cover.
         * Media3 keeps what we give it and the system scales it again at each metadata update, so a cover recycled
         * elsewhere crashed the app. The session gets a copy nobody else holds (about 1 MB at 544 px), and a cover
         * already recycled is refused, which media3 treats as "no artwork" instead of a crash.
         */
        fun sessionCopy(cached: Bitmap, maxSide: Int = Int.MAX_VALUE): Bitmap {
            if (cached.isRecycled) throw java.io.IOException("The cover was recycled")
            // Scaling down makes a new bitmap already; one that fits is copied.
            if (maxOf(cached.width, cached.height) > maxSide) return fitted(cached, maxSide)
            return cached.copy(cached.config ?: Bitmap.Config.ARGB_8888, false)
                ?: throw java.io.IOException("Couldn't copy the cover")
        }
    }
}

/**
 * #594, second report (on 1.8.8): Media3's `CacheBitmapLoader` keeps the last cover and hands the very same bitmap to
 * every metadata update of the song, without checking whether it was recycled. On one Xiaomi ROM the system recycles
 * the session's cover after using it, so the next update scaled a recycled bitmap and Prism closed at start.
 *
 * This keeps the last cover too (a song's cover is loaded once, as before), but holds it back: each request gets a fresh
 * copy. A kept cover that was recycled anyway, or a load that failed, is loaded again at the next request.
 */
@UnstableApi
class FreshCoverLoader(private val inner: BitmapLoader) : BitmapLoader {
    private var lastKey: Any? = null
    private var last: ListenableFuture<Bitmap>? = null

    override fun supportsMimeType(mimeType: String): Boolean = inner.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = fresh(Bytes(data)) { inner.decodeBitmap(data) }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = fresh(uri) { inner.loadBitmap(uri) }

    @Synchronized
    private fun fresh(key: Any, load: () -> ListenableFuture<Bitmap>): ListenableFuture<Bitmap> {
        var kept = last.takeIf { key == lastKey }
        if (kept != null && kept.isDone) {
            val bitmap = runCatching { Futures.getDone(kept) }.getOrNull()
            if (bitmap == null || bitmap.isRecycled) kept = null
        }
        val future = kept ?: load().also { lastKey = key; last = it }
        // One caller giving up (the notification, on a quick change) must not cancel the load the others wait for.
        return Futures.transform(
            Futures.nonCancellationPropagating(future), { CoilBitmapLoader.sessionCopy(it) }, MoreExecutors.directExecutor(),
        )
    }

    /** Cover bytes compared by what they hold (a new array with the same bytes is the same cover). */
    private class Bytes(val data: ByteArray) {
        private val hash = data.contentHashCode()
        override fun equals(other: Any?) = other is Bytes && other.data.contentEquals(data)
        override fun hashCode() = hash
    }
}

// ============================================================================ DjMode.kt

/**
 * DJ mode's state (switched on in the queue, or by "Play as a DJ set"): while it's on, the playback service scans the
 * songs ahead for their key and tempo and puts them in an order that blends ([DjSequencer]), with Crossfade and beat
 * matching on. It's for the queue it was turned on in: a new queue starts with it off.
 */
class DjMode {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    @Volatile var onNow = false
        private set

    /** How the songs ahead are getting on (null while off). */
    private val _progress = MutableStateFlow<DjProgress?>(null)
    val progress: StateFlow<DjProgress?> = _progress

    /** Bumped as songs' keys and tempos come in (the queue's badges show them). */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision

    /** Bumped to look at the songs ahead again (after mobile data was allowed for it). */
    private val _rescan = MutableStateFlow(0)
    val rescan: StateFlow<Int> = _rescan

    fun setOn(v: Boolean) {
        onNow = v
        _on.value = v
        if (!v) _progress.value = null
    }

    /**
     * Mobile data allowed for its scans from the queue's "Use mobile data", until Prism closes. The setting ("Measure
     * songs on mobile data") isn't changed by it.
     */
    @Volatile var dataAllowed = false
        private set

    /** Looks at the songs ahead again; [allowData]: mobile data was just allowed for it. */
    fun rescan(allowData: Boolean = false) {
        if (allowData) dataAllowed = true
        _rescan.update { it + 1 }
    }

    /** Bumped when Shuffle is pressed with DJ mode on (#374): the playback service deals a new DJ set. */
    private val _newSets = MutableStateFlow(0)
    val newSets: StateFlow<Int> = _newSets

    /** A new DJ set: another song next, the rest in the order that follows on from it. */
    fun newSet() = _newSets.update { it + 1 }

    internal fun setProgress(p: DjProgress?) { _progress.value = p }
    internal fun bump() = _revision.update { it + 1 }
}

/**
 * The songs DJ mode is looking at: [looked] of [all] done, [keyed] with a key and tempo read, [needNetwork] left
 * because they'd have to be downloaded and that isn't allowed now (mobile data).
 */
data class DjProgress(val looked: Int, val all: Int, val keyed: Int, val needNetwork: Int = 0)

/** How the Crossfade settings read while DJ mode is on. Pure, so each case is a plain unit test ([DjBlendTest]). */
object DjBlend {
    /**
     * Whether blends work out their own length ([MixEngine.autoLengthMs]): as the listener set it, and in DJ mode
     * unless they set a fixed length (#502: Crossfade on, not Automatic). With Crossfade off DJ mode blends anyway, at
     * the automatic length (the length stored for Off isn't one they chose to hear).
     */
    fun automatic(mixOn: Boolean, mixAuto: Boolean, dj: Boolean): Boolean = if (dj) mixAuto || !mixOn else mixAuto

    /**
     * Whether DJ mode's keys may stretch or cut a blend's length ([MixEngine]'s harmonic): only a length worked out
     * ([automatic]); a fixed one is the listener's (#502).
     */
    fun keysSetLength(dj: Boolean, automatic: Boolean): Boolean = dj && automatic
}

/** What the queue says about DJ mode, honestly: it only claims an order it has. */
object DjStatus {
    /** The line, and whether to offer "Use mobile data" beside it. */
    fun of(p: DjProgress?): Pair<String, Boolean> = when {
        p == null || p.all == 0 -> tr(R.string.dj_mode) to false
        // Songs waiting for Wi-Fi aren't being read: they're said apart (with the chip at once), not counted as done.
        p.looked < p.all -> {
            val reading = tr(R.string.dj_mode_reading_keys_and_tempos, p.looked - p.needNetwork, p.all - p.needNetwork)
            if (p.needNetwork > 0) tr(R.string.wait_for_wi_fi, reading, p.needNetwork) to true else reading to false
        }
        p.needNetwork > 0 && p.keyed < MIN_ORDERED ->
            trp(R.plurals.dj_keys_wait_for_wifi, p.needNetwork) to true
        p.keyed < MIN_ORDERED -> tr(R.string.dj_mode_no_clear_keys_to) to false
        p.keyed < p.all ->
            trp(R.plurals.dj_n_of_songs_in_key, p.all, p.keyed, p.all) + (if (p.needNetwork > 0) tr(R.string.the_rest_wait_for_wi_fi) else tr(R.string.the_rest_stay_put)) to (p.needNetwork > 0)
        else -> tr(R.string.dj_mode_in_key_order_beat) to false
    }

    /** The next song plus two to order after it. */
    private const val MIN_ORDERED = 3
}

// ============================================================================ DjPrescan.kt

/**
 * DJ mode's head start: once a day, on Wi-Fi while the phone charges, the songs the listener plays most and likes get
 * their quick scan ([MixTempo.quickScan]), so a DJ set of their own music starts in key order rather than reading as it
 * goes. Up to [MAX_SONGS] a run, for at most [MAX_MINUTES]; already scanned songs cost nothing.
 *
 * Only while the phone is left alone (1.8.1.1, #343): one song at a time at the lowest priority, and it stops (to try
 * again later) as soon as the screen comes on or music plays. Three at once kept a budget phone's audio decoder at
 * ~60% of its CPU while the listener used Prism.
 */
class DjPrescanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val power = applicationContext.getSystemService(PowerManager::class.java)
        fun idle() = mayRun(screenOn = power?.isInteractive != false, playing = c.player.isPlaying.value)
        if (!idle()) return Result.retry()
        val now = System.currentTimeMillis()
        val ids = (c.db.plays().mostPlayedIds(now - 90L * 86_400_000, MAX_SONGS) + c.db.songs().liked().map { it.id })
            .distinct()
            .filter { !it.startsWith(com.prism.music.data.model.Song.LOCAL_PREFIX) && !c.mixTempo.keyed(it) }
            .take(MAX_SONGS)
        if (ids.isEmpty()) return Result.success()
        val started = System.currentTimeMillis()
        var done = 0
        var interrupted = false
        withTimeoutOrNull(MAX_MINUTES * 60_000L) {
            for (id in ids) {
                if (!idle()) { interrupted = true; break }
                if (c.mixTempo.quickScan(id, network = true, priority = android.os.Process.THREAD_PRIORITY_LOWEST, scheduled = true) == MixTempo.QuickResult.KEYED) done++
            }
        }
        Log.i("PrismDj", "pre-scanned $done of ${ids.size} songs in ${(System.currentTimeMillis() - started) / 1000} s" + if (interrupted) " (the phone's in use: later)" else "")
        return if (interrupted) Result.retry() else Result.success()
    }

    companion object {
        private const val MAX_SONGS = 200
        private const val MAX_MINUTES = 20

        /** Only while nobody's using the phone: the screen off and nothing playing. */
        internal fun mayRun(screenOn: Boolean, playing: Boolean) = !screenOn && !playing

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<DjPrescanWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresCharging(true)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("dj_prescan", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

// ============================================================================ DjSequencer.kt

/** How a DJ set's energy should go: level, rising to a peak, or settling down. */
enum class DjFlow(val label: String) { STEADY(tr(R.string.steady)), BUILD(tr(R.string.build_up)), WIND_DOWN(tr(R.string.wind_down)) }

/** What DJ mode knows about a song: its key and tempo when they're clear, its loudness, and its artist. */
data class DjTrack(val id: String, val key: MusicKey?, val bpm: Double?, val loudness: Float?, val artist: String?)

/**
 * Orders songs into a DJ set, the way a DJ picks the next record: in a key that blends (the Camelot wheel), at a
 * tempo close enough to beat-match (octave-free, so 85 and 170 BPM sit together), along an energy curve ([DjFlow]),
 * and not the same artist twice running. A greedy pass from the playing song, then 2-opt (reversing stretches of
 * the set while that makes it smoother overall). Pure, so it's unit-tested.
 */
object DjSequencer {
    private const val W_KEY = 1.0
    private const val W_TEMPO = 0.8
    private const val W_ENERGY = 0.6
    private const val W_ARTIST = 0.7
    /** Tempos up to this far apart (8%) can be beat-matched: cheap. */
    private val TEMPO_MATCH = ln(1.08)
    /** Beyond matching, the gap costs more up to this far apart (25%), the most past it. */
    private val TEMPO_FAR = ln(1.25)
    /** A key that isn't clear: neither a neighbour nor a clash, but nothing to build a blend on either. */
    private const val KEY_UNKNOWN = 0.5

    /**
     * The set's order: [tracks] (not [start], the song before them) arranged to follow on from [start] as smoothly
     * as can be found. [first] (one of [tracks]): that song goes first, and the rest are the set that follows on from it
     * (#374, Shuffle in DJ mode); null, the default, leaves the whole order to the set.
     */
    fun order(start: DjTrack, tracks: List<DjTrack>, flow: DjFlow, first: DjTrack? = null): List<DjTrack> {
        if (first != null && first in tracks) return listOf(first) + order(first, tracks - first, flow)
        if (tracks.size < 2) return tracks
        val energy = energies(listOf(start) + tracks)
        val n = tracks.size
        // Greedy: each next song is the one that follows best from the last.
        val left = tracks.indices.toMutableList()
        val seq = ArrayList<Int>(n)
        var prev = -1
        while (left.isNotEmpty()) {
            val pos = seq.size + 1
            val pick = left.minBy { i -> step(trackOf(start, tracks, prev), tracks[i], energyOf(energy, prev), energy[i + 1], pos, n, flow) }
            seq += pick; left.remove(pick); prev = pick
        }
        // 2-opt: reverse any stretch that lowers the whole set's cost, until none does (a few passes at most). Steps
        // count squared, so one clash costs more than a few small compromises: a set is judged by its worst blends.
        var best = total(start, tracks, seq, energy, flow)
        repeat(6) {
            var improved = false
            for (i in 0 until n - 1) for (j in i + 1 until n) {
                seq.subList(i, j + 1).reverse()
                val c = total(start, tracks, seq, energy, flow)
                if (c < best - 1e-9) { best = c; improved = true } else seq.subList(i, j + 1).reverse()
            }
            if (!improved) return seq.map { tracks[it] }
        }
        return seq.map { tracks[it] }
    }

    /**
     * #374: Shuffle with DJ mode on deals a new set. [window] is the stretch of the queue DJ mode orders, as it is now
     * (null: a song it can't place yet, not scanned, or not a song: those stay after the set, in their order), following
     * [start] (the song before it; null when unknown). Another song than the window's first leads, picked at random
     * among the better-blending half of those that could follow [start], and the rest is the set that follows on from it
     * ([order] with `first`). Returns the window's new order as indices into it, or null when there's no other order.
     */
    fun newSet(start: DjTrack?, window: List<DjTrack?>, flow: DjFlow, random: java.util.Random): List<Int>? {
        if (window.size < 2) return null
        val known = window.indices.filter { window[it] != null }
        val rest = window.indices.filter { window[it] == null }
        val from = start ?: DjTrack("", null, null, null, null)
        if (known.size < 2) {
            // Nothing to order by: another song first, the rest as they were.
            val lead = (1 until window.size).random(kotlin.random.Random(random.nextLong()))
            return listOf(lead) + window.indices.filter { it != lead }
        }
        val tracks = known.map { window[it]!! }
        val energy = energies(listOf(from) + tracks)
        val candidates = known.indices.filter { known[it] != 0 }
            .sortedBy { k -> step(from, tracks[k], energy[0], energy[k + 1], 1, tracks.size, flow) }
        val better = candidates.take(maxOf(1, (candidates.size + 1) / 2))
        val lead = tracks[better[random.nextInt(better.size)]]
        val set = order(from, tracks, flow, first = lead)
        return set.map { t -> known[tracks.indexOf(t)] } + rest
    }

    private fun trackOf(start: DjTrack, tracks: List<DjTrack>, i: Int) = if (i < 0) start else tracks[i]
    private fun energyOf(energy: DoubleArray, i: Int) = energy[i + 1]

    /** The whole set's cost, [seq] following [start] (each step's cost squared). */
    fun total(start: DjTrack, tracks: List<DjTrack>, seq: List<Int>, energy: DoubleArray, flow: DjFlow): Double {
        var sum = 0.0
        var prev = -1
        for ((k, i) in seq.withIndex()) {
            val s = step(trackOf(start, tracks, prev), tracks[i], energyOf(energy, prev), energy[i + 1], k + 1, seq.size, flow)
            sum += s * s
            prev = i
        }
        return sum
    }

    /** What going from [a] to [b] costs, [b] being the [pos]th of [n] songs in the set. */
    fun step(a: DjTrack, b: DjTrack, ea: Double, eb: Double, pos: Int, n: Int, flow: DjFlow): Double {
        val key = if (a.key?.sure == true && b.key?.sure == true) MusicKey.clash(a.key, b.key) else KEY_UNKNOWN
        val tempo = tempoGap(a.bpm, b.bpm)?.let { g ->
            if (g <= TEMPO_MATCH) 0.5 * g / TEMPO_MATCH else 0.5 + 0.5 * ((g - TEMPO_MATCH) / (TEMPO_FAR - TEMPO_MATCH)).coerceAtMost(1.0)
        } ?: 0.5
        // Where in the set [b] falls, 0 (first) to 1 (last): the energy curve's target there.
        val p = if (n > 1) (pos - 1).toDouble() / (n - 1) else 0.5
        val energy = when (flow) {
            DjFlow.STEADY -> abs(eb - ea)
            DjFlow.BUILD -> abs(eb - p)
            DjFlow.WIND_DOWN -> abs(eb - (1 - p))
        }
        val artist = if (a.artist != null && a.artist.equals(b.artist, ignoreCase = true)) 1.0 else 0.0
        return W_KEY * key + W_TEMPO * tempo + W_ENERGY * energy + W_ARTIST * artist
    }

    /** How far apart two tempos are (|ln ratio|), octave-free; null when either is unknown. */
    fun tempoGap(a: Double?, b: Double?): Double? {
        if (a == null || b == null || a <= 0 || b <= 0) return null
        return listOf(b, b * 2, b / 2).minOf { abs(ln(it / a)) }
    }

    /**
     * Each song's energy within the set, 0 (calmest) to 1 (most intense): its loudness and tempo, ranked among the
     * set's songs (all but the first, the one playing, which is placed among them), so it's relative to the set rather
     * than an absolute scale. Unknown counts as the middle.
     */
    fun energies(tracks: List<DjTrack>): DoubleArray {
        val raw = tracks.map { t ->
            val loud = t.loudness?.toDouble()
            // ~10 BPM counts like 1 dB (a faster song feels more intense at the same loudness).
            if (loud == null) null else loud + ((t.bpm ?: 110.0) - 110.0) / 10.0
        }
        val known = raw.withIndex().drop(1).filter { it.value != null }.sortedBy { it.value }
        val out = DoubleArray(tracks.size) { 0.5 }
        if (known.size < 2) return out
        for ((rank, v) in known.withIndex()) out[v.index] = rank.toDouble() / (known.size - 1)
        raw[0]?.let { first -> out[0] = known.count { it.value!! < first }.toDouble() / known.size }
        return out
    }
}

// ============================================================================ OutputTap.kt

/**
 * 1.8.8.1 (#610, measured sound checks): the hook for debug builds' output recorder, which writes what each player hands
 * its audio track to WAV files on one shared clock, so a blend can be rebuilt and measured on the PC (clipping, a repeated
 * or missing stretch, loudness across the hand-over). The recorder itself lives in `src/debug` only: a release build has
 * no such class, [installIfDebug] does nothing there, and [recorder] stays null, so no player gets a piece of it.
 */
object OutputTap {
    interface Recorder {
        /** A pass-through processor, last in a player's chain; [shiftMs]: song time moved or left out before it. */
        fun processor(label: String, shiftMs: () -> Long): AudioProcessor

        /** Follows [player]'s place and volume for [processor]'s file (main thread); [shiftMs]: as the player's position lags the song. */
        fun watch(processor: AudioProcessor, player: ExoPlayer, shiftMs: () -> Long)
    }

    /** Null unless a debug build put its recorder in. */
    @Volatile var recorder: Recorder? = null

    /** Debug builds only: puts the recorder in, by name (release builds don't contain it). */
    fun installIfDebug(context: Context) {
        if (!com.prism.music.BuildConfig.DEBUG || recorder != null) return
        runCatching {
            Class.forName("com.prism.music.debug.OutputRecorder").getMethod("install", Context::class.java).invoke(null, context)
        }
    }
}

// ============================================================================ RetryKeys.kt

/**
 * The playback service's once-only retries ("file:", "cache:", "codec:", "stuck:" and a song's own count), all cleared
 * at each song change (1.8.7, plan 4.2). Before, only the song's own count and "stuck:" were: an unreadable download or
 * cached part got its one retry once per service lifetime, so the same song broken again later (played again, or after
 * a skip back) was skipped at once. A retry itself plays on without a song change, so it can't loop.
 */
internal object RetryKeys {
    fun onSongChange(retries: MutableMap<String, Int>) = retries.clear()
}
