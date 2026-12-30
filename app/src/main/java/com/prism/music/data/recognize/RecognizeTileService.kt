package com.prism.music.data.recognize

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.Notifications
import com.prism.music.data.db.RecognitionEntity
import com.prism.music.data.innertube.SearchFilter
import com.prism.music.data.innertube.arr
import com.prism.music.data.innertube.obj
import com.prism.music.data.innertube.str
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.playback.sing.Fft
import com.prism.music.playback.sing.Resampler
import com.prism.music.tr
import com.prism.music.ui.screens.RecognizeActivity
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The "Recognize song" Quick Settings tile: the listening card over whatever is on screen, already listening. */
class RecognizeTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val intent = Intent(this, RecognizeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

// ============================================================================ Recognizer.kt

/**
 * Song recognition: listens through the microphone (up to 12 s, asking Shazam with what's heard at 4, 8 and 12 s and
 * stopping at the first match), then finds the song on YouTube Music. The sound never leaves the phone: only its
 * fingerprint ([ShazamSignature]) does. Offline, the fingerprint is kept and asked about once there's a network
 * ([RecognitionWorker]), with a notification for each song found.
 */
class Recognizer(private val c: AppContainer) {
    sealed interface State {
        data object Idle : State
        /** [heardMs] of up to [MAX_MS]; [level] 0..1, how loud it is (for the animation). */
        data class Listening(val heardMs: Long, val level: Float) : State
        /**
         * [offsetMs]: where in the song the recording began (Shazam's offset), when it says; [heardAt]: when it began
         * (SystemClock.elapsedRealtime), so playing it can carry on from there ([startMs], #215).
         */
        data class Found(val recognition: RecognitionEntity, val song: Song?, val offsetMs: Long? = null, val heardAt: Long = 0) : State {
            /** Where [song] starts if played [now] (elapsedRealtime). */
            fun startAt(now: Long): Long = startMs(offsetMs, heardAt, now, (song?.durationSec ?: 0) * 1000L)
        }
        data object NotFound : State
        /** Offline: kept, and asked about when there's a network. */
        data object Saved : State
        data object RateLimited : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private val shazam by lazy { Shazam(c.http) }
    private var job: Job? = null
    private var resumeAfter = false

    val history = c.db.recognitions().historyFlow()

    fun reset() { if (job?.isActive != true) _state.value = State.Idle }

    /** Starts listening ([pausePrism]: Prism's own playing pauses meanwhile, and resumes after). Needs RECORD_AUDIO. */
    fun start(pausePrism: Boolean) {
        if (job?.isActive == true) return
        resumeAfter = pausePrism && c.player.isPlaying.value
        if (resumeAfter) c.player.setPlaying(false)
        _state.value = State.Listening(0, 0f)
        job = c.scope.launch {
            try {
                _state.value = listen()
            } catch (e: kotlinx.coroutines.CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "recognition failed", e)
                _state.value = State.Failed(e.message ?: tr(R.string.couldn_t_listen))
            } finally {
                if (resumeAfter) { resumeAfter = false; withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { c.player.setPlaying(true) } }
            }
        }
    }

    fun cancel() { job?.cancel() }

    @SuppressLint("MissingPermission")
    private suspend fun listen(): State = withContext(Dispatchers.IO) {
        val (rec, rate) = openRecorder() ?: return@withContext State.Failed(tr(R.string.the_microphone_isn_t_available))
        val all = ShortArray(rate * MAX_MS.toInt() / 1000)
        var have = 0
        val chunk = ShortArray(rate / 10)
        val tries = ArrayList<kotlinx.coroutines.Deferred<ShazamResult?>>()
        var nextTry = 0
        var offline = false
        var rateLimited = false
        // Every fingerprint sent starts here, so Shazam's offset is where the song was at this moment.
        var heardAt = android.os.SystemClock.elapsedRealtime()
        try {
            rec.startRecording()
            heardAt = android.os.SystemClock.elapsedRealtime()
            while (isActive && have < all.size) {
                val n = rec.read(chunk, 0, minOf(chunk.size, all.size - have))
                if (n <= 0) { delay(10); continue }
                System.arraycopy(chunk, 0, all, have, n)
                have += n
                var sum = 0.0
                for (i in 0 until n) sum += chunk[i] * chunk[i].toDouble()
                val level = (sqrt(sum / n) / 6000).toFloat().coerceIn(0f, 1f)
                _state.value = State.Listening(have * 1000L / rate, level)
                // What's in by now goes to Shazam (in the background; listening goes on).
                if (nextTry < TRIES_MS.size && have * 1000L / rate >= TRIES_MS[nextTry]) {
                    nextTry++
                    if (c.network.online.value) {
                        val samples = to16k(all, have, rate)
                        tries += async { runCatching { shazam.recognize(ShazamSignature.of(samples)) }.onFailure { offline = true }.getOrNull() }
                    } else offline = true
                }
                tries.firstOrNull { it.isCompleted && it.getCompleted() is ShazamResult.Match }?.let { return@withContext found(it.getCompleted() as ShazamResult.Match, heardAt) }
                if (tries.any { it.isCompleted && it.getCompleted() == ShazamResult.RateLimited }) { rateLimited = true; break }
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
        // Listening's over: the last answers.
        for (t in tries) {
            val r = t.await()
            if (r is ShazamResult.Match) return@withContext found(r, heardAt)
            if (r == ShazamResult.RateLimited) rateLimited = true
        }
        when {
            rateLimited -> State.RateLimited
            offline && have >= rate * 3 -> {
                // Kept for later: only the fingerprint.
                val sig = ShazamSignature.of(to16k(all, have, rate))
                c.db.recognitions().insert(RecognitionEntity(at = System.currentTimeMillis(), status = "pending", signature = Base64.getEncoder().encodeToString(sig.encode())))
                RecognitionWorker.schedule(c.app)
                com.prism.music.widget.RecognizeWidgets.refresh(c.app)
                State.Saved
            }
            else -> State.NotFound
        }
    }

    private suspend fun found(m: ShazamResult.Match, heardAt: Long): State {
        val song = runCatching { youtubeSong(m) }.getOrNull()
        val row = RecognitionEntity(
            at = System.currentTimeMillis(), status = "found", title = m.title, artist = m.artist, album = m.album,
            cover = m.cover, shazamKey = m.key, videoId = song?.id,
        )
        val id = c.db.recognitions().insert(row)
        com.prism.music.widget.RecognizeWidgets.refresh(c.app)
        return State.Found(row.copy(id = id), song, m.offsetMs, heardAt)
    }

    /** The song on YouTube Music: the songs search for "title artist", the one whose title and artist agree best. */
    suspend fun youtubeSong(m: ShazamResult.Match): Song? {
        val results = c.ytm.search("${m.title} ${m.artist}", SearchFilter.SONGS).items.filterIsInstance<SongItem>().map { it.song }.take(10)
        val title = norm(m.title)
        val artists = m.artist.split(",", "&", " feat. ", " ft. ", " x ").map { norm(it) }.filter { it.isNotEmpty() }
        fun score(s: Song): Int {
            var p = 0
            val t = norm(s.title)
            if (t == title) p += 3 else if (t.startsWith(title) || title.startsWith(t)) p += 2
            if (s.artists.any { a -> artists.any { norm(a.name) == it || norm(a.name).contains(it) || it.contains(norm(a.name)) } }) p += 3
            return p
        }
        return results.maxByOrNull { score(it) }?.takeIf { score(it) >= 3 } ?: results.firstOrNull()
    }

    /** Audio at 16 kHz, as the fingerprint wants it. */
    private fun to16k(all: ShortArray, have: Int, rate: Int): ShortArray {
        if (rate == ShazamSignature.RATE) return all.copyOf(have)
        val f = FloatArray(have) { all[it] / 32768f }
        val r = Resampler.convert(f, 1, rate, ShazamSignature.RATE)
        return ShortArray(r.size) { (r[it] * 32767).toInt().coerceIn(-32768, 32767).toShort() }
    }

    /** The microphone at 16 kHz mono, or at 48 / 44.1 kHz (brought down to 16 kHz) where 16 kHz isn't offered. */
    @SuppressLint("MissingPermission")
    private fun openRecorder(): Pair<AudioRecord, Int>? {
        for (rate in intArrayOf(16_000, 48_000, 44_100)) {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
            }.getOrNull() ?: continue
            if (rec.state == AudioRecord.STATE_INITIALIZED) return rec to rate
            rec.release()
        }
        return null
    }

    companion object {
        private const val TAG = "PrismRecognize"
        const val MAX_MS = 12_000L
        private val TRIES_MS = longArrayOf(4_000, 8_000, 12_000)

        /** How near the end a song heard late starts at most, so a moment of it still plays. */
        private const val END_ROOM_MS = 5_000L

        /**
         * #215: where a recognized song starts so it carries on from what was heard: Shazam's [offsetMs] (where in the
         * song the recording began), plus the time since it began ([heardAt] to [now], on one clock), kept a few seconds
         * short of the song's end ([durationMs]; 0 when unknown). From the start when there's no offset or it isn't a
         * place in the song.
         */
        fun startMs(offsetMs: Long?, heardAt: Long, now: Long, durationMs: Long): Long {
            if (offsetMs == null || offsetMs < 0 || (durationMs > 0 && offsetMs >= durationMs)) return 0
            val at = offsetMs + (now - heardAt).coerceAtLeast(0)
            return if (durationMs > 0) at.coerceAtMost((durationMs - END_ROOM_MS).coerceAtLeast(0)) else at
        }

        fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase().replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").substringBefore(" - "), java.text.Normalizer.Form.NFD)
            .filter { it.isLetterOrDigit() }
    }
}

/** Fingerprints kept while offline, asked about once there's a network; each song found gets a notification. */
class RecognitionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val shazam = Shazam(c.http)
        for (p in c.db.recognitions().pending()) {
            val sig = runCatching { ShazamSignature.decode(Base64.getDecoder().decode(p.signature ?: continue)) }.getOrNull()
            if (sig == null) { c.db.recognitions().delete(p.id); continue }
            val r = runCatching { shazam.recognize(sig) }.getOrElse { return Result.retry() }
            when (r) {
                is ShazamResult.Match -> {
                    val song = runCatching { c.recognizer.youtubeSong(r) }.getOrNull()
                    c.db.recognitions().put(p.copy(status = "found", title = r.title, artist = r.artist, album = r.album, cover = r.cover, shazamKey = r.key, videoId = song?.id, signature = null))
                    Notifications.post(
                        c.app, Notifications.RECOGNITION, (4200 + p.id % 1000).toInt(), tr(R.string.found_it_2, r.title), r.artist,
                        song?.let { "https://music.youtube.com/watch?v=${it.id}" } ?: "prism://recognized",
                    )
                }
                ShazamResult.NoMatch -> c.db.recognitions().put(p.copy(status = "none", signature = null))
                ShazamResult.RateLimited -> return Result.retry()
            }
            com.prism.music.widget.RecognizeWidgets.refresh(applicationContext)
            delay(2_000)
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "recognitions", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<RecognitionWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
            )
        }
    }
}

// ============================================================================ Shazam.kt

/** What Shazam said about a signature. */
sealed interface ShazamResult {
    data class Match(
        val title: String,
        val artist: String,
        val album: String?,
        val cover: String?,
        /** Shazam's own id for the track. */
        val key: String?,
        val isrc: String?,
        /** Where in the song the recording was, in ms (Shazam's offset), when it says. */
        val offsetMs: Long?,
    ) : ShazamResult
    data object NoMatch : ShazamResult
    /** Too many asks lately: try again in a while. */
    data object RateLimited : ShazamResult
}

/**
 * Asks Shazam which song a [ShazamSignature] is, the way its Android app does (as SongRec does): only the fingerprint
 * and its length go, with fixed stand-in values for the location and time zone, never the phone's own.
 */
class Shazam(http: OkHttpClient) {
    private val http = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    fun recognize(signature: ShazamSignature): ShazamResult {
        val now = System.currentTimeMillis()
        val body = buildJsonObject {
            putJsonObject("geolocation") { put("altitude", 300); put("latitude", 45); put("longitude", 2) }
            putJsonObject("signature") {
                put("samplems", signature.sampleMs)
                put("timestamp", now.toInt())
                put("uri", signature.uri())
            }
            put("timestamp", now.toInt())
            put("timezone", "Europe/Paris")
        }
        val url = "https://amp.shazam.com/discovery/v5/en/US/android/-/tag/${UUID.randomUUID().toString().uppercase()}/${UUID.randomUUID()}".toHttpUrl()
            .newBuilder()
            .addQueryParameter("sync", "true").addQueryParameter("webv3", "true").addQueryParameter("sampling", "true")
            .addQueryParameter("connected", "").addQueryParameter("shazamapiversion", "v3").addQueryParameter("sharehub", "true")
            .addQueryParameter("video", "v3")
            .build()
        val req = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Content-Language", "en_US")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            if (r.code == 429) return ShazamResult.RateLimited
            if (!r.isSuccessful) throw java.io.IOException(tr(R.string.shazam_answered_http, r.code))
            return parse(json.parseToJsonElement(r.body.string()).jsonObject)
        }
    }

    companion object {
        private const val USER_AGENT = "Dalvik/2.1.0 (Linux; U; Android 13; Pixel 7 Build/TQ3A.230901.001)"

        fun parse(o: JsonObject): ShazamResult {
            val matches = o.arr("matches")
            if (matches.isNullOrEmpty()) return ShazamResult.NoMatch
            val track = o.obj("track") ?: return ShazamResult.NoMatch
            val title = track.str("title") ?: return ShazamResult.NoMatch
            val album = track.arr("sections")?.firstNotNullOfOrNull { s ->
                (s as? JsonObject)?.arr("metadata")?.firstNotNullOfOrNull { m -> (m as? JsonObject)?.takeIf { it.str("title") == "Album" }?.str("text") }
            }
            val offset = (matches.firstOrNull() as? JsonObject)?.str("offset")?.toDoubleOrNull()?.let { (it * 1000).toLong() }
            return ShazamResult.Match(
                title = title,
                artist = track.str("subtitle") ?: "",
                album = album,
                cover = track.obj("images")?.str("coverarthq") ?: track.obj("images")?.str("coverart"),
                key = track.str("key"),
                isrc = track.str("isrc"),
                offsetMs = offset,
            )
        }
    }
}

// ============================================================================ ShazamSignature.kt

/**
 * Shazam's audio fingerprint ("signature"), made on the phone from 16 kHz mono audio: the spectrum's strongest local
 * peaks (frequency and loudness, per frame), in four frequency bands. Only this is sent to Shazam, never the sound.
 *
 * A port of SongRec's `algorithm.rs` and `signature_format.rs` (Marin M., GPL-3.0; https://github.com/marin-m/SongRec),
 * which worked the format out: 2048-sample Hann-windowed FFTs every 128 samples, peaks spread over frequency and time,
 * a peak kept when it beats its neighbours 46 frames back, and the binary layout below.
 */
class ShazamSignature private constructor(
    val sampleRateHz: Int,
    val numberSamples: Int,
    /** Band (0: 250–520 Hz, 1: 520–1450 Hz, 2: 1450–3500 Hz, 3: 3500–5500 Hz) -> its peaks in time order. */
    val bands: Map<Int, List<Peak>>,
) {
    data class Peak(val fftPassNumber: Int, val magnitude: Int, val correctedBin: Int)

    /** How long the audio was, in ms (what the request reports). */
    val sampleMs: Int get() = (numberSamples.toFloat() / sampleRateHz * 1000).toInt()

    fun peakCount() = bands.values.sumOf { it.size }

    /** The binary signature (little-endian), with its CRC-32 and sizes filled in. */
    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        fun u32(v: Long) { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()) }
        u32(0xcafe2580L)           // magic 1
        u32(0)                     // CRC-32, below
        u32(0)                     // size minus the header, below
        u32(0x94119c00L)           // magic 2
        u32(0); u32(0); u32(0)     // void
        u32(sampleRateId(sampleRateHz).toLong() shl 27)
        u32(0); u32(0)             // void
        u32((numberSamples + (sampleRateHz * 0.24f).toInt()).toLong())
        u32(((15 shl 19) + 0x40000).toLong())
        u32(0x40000000L)
        u32(0)                     // size minus the header again, below
        for ((band, peaks) in bands.toSortedMap()) {
            val p = ByteArrayOutputStream()
            var pass = 0
            for (peak in peaks) {
                if (peak.fftPassNumber - pass >= 255) {
                    p.write(0xff)
                    p.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(peak.fftPassNumber).array())
                    pass = peak.fftPassNumber
                }
                p.write(peak.fftPassNumber - pass)
                p.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(peak.magnitude.toShort()).array())
                p.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(peak.correctedBin.toShort()).array())
                pass = peak.fftPassNumber
            }
            val bytes = p.toByteArray()
            u32(0x60030040L + band)
            u32(bytes.size.toLong())
            out.write(bytes)
            repeat((4 - bytes.size % 4) % 4) { out.write(0) }
        }
        val buf = out.toByteArray()
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(8, buf.size - 48)
        bb.putInt(52, buf.size - 48)
        val crc = CRC32().apply { update(buf, 8, buf.size - 8) }.value
        bb.putInt(4, crc.toInt())
        return buf
    }

    /** The signature as Shazam's request carries it. */
    fun uri(): String = "data:audio/vnd.shazam.sig;base64," + Base64.getEncoder().encodeToString(encode())

    companion object {
        const val RATE = 16_000
        private const val WINDOW = 2048
        private const val HOP = 128
        private const val BINS = 1025

        private fun sampleRateId(hz: Int) = when (hz) { 8000 -> 1; 11025 -> 2; 16000 -> 3; 32000 -> 4; 44100 -> 5; 48000 -> 6; else -> error("unsupported rate $hz") }

        /** numpy's hanning(2050)[1:-1]. */
        private val hann = FloatArray(WINDOW) { i -> (0.5 - 0.5 * cos(2 * PI * (i + 1) / (WINDOW + 1))).toFloat() }

        /** The signature of [samples] (16 kHz mono, 16-bit). */
        fun of(samples: ShortArray): ShazamSignature = Generator(samples.size).run {
            var i = 0
            while (i + HOP <= samples.size) {
                feed(samples, i)
                i += HOP
            }
            result()
        }

        /** Reads back a binary signature (for tests, and for queued ones). */
        fun decode(bytes: ByteArray): ShazamSignature {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bb.getInt(0) == 0xcafe2580.toInt()) { "not a signature" }
            val rateId = (bb.getInt(28) ushr 27)
            val rate = mapOf(1 to 8000, 2 to 11025, 3 to 16000, 4 to 32000, 5 to 44100, 6 to 48000).getValue(rateId)
            val samples = bb.getInt(40) - (rate * 0.24f).toInt()
            val bands = sortedMapOf<Int, List<Peak>>()
            var at = 56
            while (at + 8 <= bytes.size) {
                val band = bb.getInt(at) - 0x60030040; val size = bb.getInt(at + 4)
                at += 8
                val peaks = ArrayList<Peak>()
                var p = at; var pass = 0
                while (p < at + size) {
                    var off = bytes[p].toInt() and 0xff
                    if (off == 0xff) { pass = bb.getInt(p + 1); p += 5; off = bytes[p].toInt() and 0xff }
                    pass += off
                    peaks += Peak(pass, bb.getShort(p + 1).toInt() and 0xffff, bb.getShort(p + 3).toInt() and 0xffff)
                    p += 5
                }
                bands[band] = peaks
                at += size + (4 - size % 4) % 4
            }
            return ShazamSignature(rate, samples, bands)
        }
    }

    /** SongRec's SignatureGenerator, as it is (ring buffers of samples, FFT outputs and spread outputs). */
    private class Generator(private val total: Int) {
        private val samples = ShortArray(WINDOW)
        private var samplePos = 0
        private val fftOutputs = Array(256) { FloatArray(BINS) }
        private var fftPos = 0
        private val spread = Array(256) { FloatArray(BINS) }
        private var spreadPos = 0
        private var spreadWritten = 0
        private val fft = Fft(WINDOW)
        private val re = DoubleArray(WINDOW)
        private val im = DoubleArray(WINDOW)
        private val bands = sortedMapOf<Int, MutableList<Peak>>()

        fun feed(input: ShortArray, from: Int) {
            doFft(input, from)
            doPeakSpreading()
            spreadWritten++
            if (spreadWritten >= 46) doPeakRecognition()
        }

        fun result() = ShazamSignature(RATE, total, bands)

        private fun doFft(input: ShortArray, from: Int) {
            System.arraycopy(input, from, samples, samplePos, HOP)
            samplePos = (samplePos + HOP) and (WINDOW - 1)
            for (i in 0 until WINDOW) {
                re[i] = (samples[(i + samplePos) and (WINDOW - 1)] * hann[i]).toDouble()
                im[i] = 0.0
            }
            fft.transform(re, im)
            val out = fftOutputs[fftPos]
            for (k in 0 until BINS) out[k] = max(((re[k] * re[k] + im[k] * im[k]) / (1 shl 17)).toFloat(), 1e-10f)
            fftPos = (fftPos + 1) and 255
        }

        private fun doPeakSpreading() {
            val real = fftOutputs[(fftPos - 1) and 255]
            val s = spread[spreadPos]
            System.arraycopy(real, 0, s, 0, BINS)
            for (p in 0..1022) s[p] = max(max(s[p], s[p + 1]), s[p + 2])
            val copy = s.copyOf()
            for (p in 0 until BINS) for (former in intArrayOf(1, 3, 6)) {
                val f = spread[(spreadPos - former) and 255]
                f[p] = max(f[p], copy[p])
            }
            spreadPos = (spreadPos + 1) and 255
        }

        private fun doPeakRecognition() {
            val m46 = fftOutputs[(fftPos - 46) and 255]
            val m49 = spread[(spreadPos - 49) and 255]
            for (bin in 10..1014) {
                val v = m46[bin]
                if (v < 1f / 64 || v < m49[bin - 1]) continue
                var maxNeighbor = 0f
                for (o in intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)) maxNeighbor = max(maxNeighbor, m49[bin + o])
                if (v <= maxNeighbor) continue
                var maxOther = maxNeighbor
                for (o in intArrayOf(-53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249)) {
                    maxOther = max(maxOther, spread[(spreadPos + o) and 255][bin - 1])
                }
                if (v <= maxOther) continue
                val pass = spreadWritten - 46
                fun mag(x: Float) = max(ln(x), 1f / 64) * 1477.3f + 6144f
                val peak = mag(v)
                val before = mag(m46[bin - 1])
                val after = mag(m46[bin + 1])
                val variation1 = peak * 2 - before - after
                if (variation1 <= 0f) continue
                val variation2 = (after - before) * 32 / variation1
                val corrected = bin * 64 + variation2.toInt()
                val hz = corrected * (RATE / 2f / 1024f / 64f)
                val band = when (hz.toInt()) {
                    in 250..519 -> 0
                    in 520..1449 -> 1
                    in 1450..3499 -> 2
                    in 3500..5500 -> 3
                    else -> continue
                }
                bands.getOrPut(band) { ArrayList() } += Peak(pass, peak.toInt(), corrected)
            }
        }
    }
}
