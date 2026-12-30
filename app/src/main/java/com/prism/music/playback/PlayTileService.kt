package com.prism.music.playback

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioDeviceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.prism.music.AppContainer
import com.prism.music.PrismActivity
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.foryou.LocalRadio
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.CrossfadeCurve
import com.prism.music.tr
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The "Prism" Quick Settings tile (1.7.8, Reddit): play or pause what Prism has lined up, with the song under its
 * name; lit while it plays. With nothing lined up (or Prism not running) a tap opens Prism. Holding it opens Prism too
 * (Android's tile long press, PrismActivity's QS_TILE_PREFERENCES filter).
 */
class PlayTileService : TileService() {
    override fun onStartListening() = refresh()

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val pc = applicationContext.container.player
        val ready = pc.player?.let { it.mediaItemCount > 0 } == true
        if (ready) {
            pc.togglePlay()
            // The state lands a moment later; the tile follows it then ([update] from the service), this is a first guess.
            qsTile?.apply { state = if (state == Tile.STATE_ACTIVE) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE; updateTile() }
            return
        }
        val intent = Intent(this, PrismActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val pc = applicationContext.container.player
        val song = pc.currentSong.value?.takeIf { pc.player != null }
        val playing = song != null && pc.isPlaying.value
        tile.label = tr(R.string.app_name)
        tile.state = if (playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, if (playing) R.drawable.ic_w_pause else R.drawable.ic_w_play)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = song?.title ?: tr(R.string.widget_open)
        tile.contentDescription = song?.let { "${if (playing) "Pause" else "Play"} ${it.title}" } ?: tr(R.string.widget_open)
        tile.updateTile()
    }

    companion object {
        /** Asks Android to show the tile afresh (playing ↔ paused, another song); nothing happens when it isn't added. */
        fun update(context: Context) {
            runCatching { requestListeningState(context, ComponentName(context, PlayTileService::class.java)) }
        }
    }
}

// ============================================================================ SessionCounters.kt

/**
 * 1.8.7 (plan 4.7): counts for the whole sitting, since the playback service started, where the per-song figures
 * (Stats for nerds' underruns) start again at every song. Written to every diagnostics tick line ([line]) and to
 * `diagnostics/diagnostics-summary.json` under `session` ([json]), which the soak reads.
 */
class SessionCounters(private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    @Serializable
    data class Snapshot(
        /** How long the service has run, ms. */
        val sinceStartMs: Long = 0,
        val underruns: Int = 0,
        /** Playback waiting for data while it should play (the first load of a song isn't counted). */
        val bufferingEvents: Int = 0,
        val bufferingTotalMs: Long = 0,
        val bufferingLongestMs: Long = 0,
        /** Player errors by Media3's code name (ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT…). */
        val errorsByCode: Map<String, Int> = emptyMap(),
        /** Streams asked for afresh after an error. */
        val reResolves: Int = 0,
        /** Errors whose answer was HTTP 403. */
        val http403: Int = 0,
        /** Songs given up on after an error (moved on from). */
        val skipsByError: Int = 0,
    )

    @Serializable
    private data class Summary(val session: Snapshot)

    private var startedAt = now()
    private var s = Snapshot()
    private var bufferingSince = -1L

    @Synchronized fun reset() { startedAt = now(); s = Snapshot(); bufferingSince = -1 }

    @Synchronized fun underrun() { s = s.copy(underruns = s.underruns + 1) }

    /** Playback started waiting for data; a second call while waiting changes nothing. */
    @Synchronized fun bufferingStarted() { if (bufferingSince < 0) bufferingSince = now() }

    /** It's playing again (or stopped): the wait counts, with its length. Nothing if no wait was going on. */
    @Synchronized fun bufferingEnded() {
        if (bufferingSince < 0) return
        val took = (now() - bufferingSince).coerceAtLeast(0)
        bufferingSince = -1
        s = s.copy(bufferingEvents = s.bufferingEvents + 1, bufferingTotalMs = s.bufferingTotalMs + took, bufferingLongestMs = maxOf(s.bufferingLongestMs, took))
    }

    @Synchronized fun error(codeName: String, http: Int?) {
        s = s.copy(errorsByCode = s.errorsByCode + (codeName to (s.errorsByCode[codeName] ?: 0) + 1), http403 = s.http403 + if (http == 403) 1 else 0)
    }

    @Synchronized fun reResolve() { s = s.copy(reResolves = s.reResolves + 1) }

    @Synchronized fun skippedByError() { s = s.copy(skipsByError = s.skipsByError + 1) }

    @Synchronized fun snapshot(): Snapshot = s.copy(sinceStartMs = now() - startedAt)

    /** For the tick line: "session 12 min: underruns 1, buffering 2 (3.4 s, longest 2.1 s), errors 1, re-resolves 1, 403s 0, skips 0". */
    fun line(): String = snapshot().run {
        "session ${sinceStartMs / 60_000} min: underruns $underruns, buffering $bufferingEvents (%.1f s, longest %.1f s), errors ${errorsByCode.values.sum()}, re-resolves $reResolves, 403s $http403, skips $skipsByError"
            .format(java.util.Locale.US, bufferingTotalMs / 1000.0, bufferingLongestMs / 1000.0)
    }

    /** `{"session": {...}}`. */
    fun json(): String = JSON.encodeToString(Summary.serializer(), Summary(snapshot()))

    private companion object {
        val JSON = Json { encodeDefaults = true }
    }
}

// ============================================================================ SessionHeard.kt

/**
 * The songs heard this session (1.8.2, #159.4 "prevent the song to repeat in the current session"), for "No repeats this
 * session" to leave out of autoplay and radios.
 *
 * Every song that started playing counts, however briefly: a song skipped after three seconds never reaches the play
 * history, and the queue's own "already in the queue" check forgets a song once a new queue replaces it. A song is known
 * by its id, its music video's id and by name ([LocalRadio.sameSong], YouTube often has two uploads of one song).
 *
 * A session ends after [IDLE_MS] with nothing started. What's heard is kept through a restart (a phone short of memory
 * can end Prism between songs), read back by [load] and written by [save].
 */
class SessionHeard(
    private val load: () -> Map<String, Long> = { emptyMap() },
    private val save: (Map<String, Long>) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Key (an id or a name) -> when it last started playing. Oldest first. */
    private val heard: LinkedHashMap<String, Long> by lazy { LinkedHashMap(load()) }
    /** The songs themselves, for the rare time a radio has nothing new left. Not kept through a restart. */
    private val songs = LinkedHashMap<String, Song>()

    private fun keysOf(song: Song): List<String> =
        listOfNotNull(song.id, LocalRadio.sameSong(song).takeIf { it.substringBeforeLast('|').isNotBlank() })

    @Synchronized private fun expire() {
        val last = heard.values.maxOrNull() ?: return
        if (now() - last >= IDLE_MS) { heard.clear(); songs.clear() }
    }

    /** [song] started playing; [video] is its music video's id, when known. */
    @Synchronized fun note(song: Song, video: String? = null) {
        expire()
        val at = now()
        (keysOf(song) + listOfNotNull(video)).forEach { k -> heard.remove(k); heard[k] = at }
        songs.remove(song.id)
        songs[song.id] = song
        while (heard.size > MAX_KEYS) heard.remove(heard.keys.first())
        while (songs.size > MAX_SONGS) songs.remove(songs.keys.first())
        save(HashMap(heard))
    }

    /** Whether [song] (or another upload of it) has played this session. */
    @Synchronized fun has(song: Song): Boolean {
        expire()
        return keysOf(song).any { it in heard }
    }

    /** When [song] last started this session, null when it hasn't. */
    @Synchronized fun heardAt(song: Song): Long? {
        expire()
        return keysOf(song).mapNotNull { heard[it] }.maxOrNull()
    }

    /** The session's songs, the one heard longest ago first. */
    @Synchronized fun oldestFirst(): List<Song> {
        expire()
        return songs.values.toList()
    }

    /**
     * A radio's first songs without what's been heard, keeping the song it starts on: [songs] and [start] as
     * they should go into the queue. A list that would be left with hardly anything starts as it is: tapped by hand, it
     * still has to play, and the top-ups after it stay clear of repeats.
     */
    fun radioStart(songs: List<Song>, start: Int): Pair<List<Song>, Int> {
        val first = songs.getOrNull(start) ?: return songs to start
        val kept = songs.filterIndexed { i, s -> i == start || !has(s) }
        if (kept.size < MIN_START && songs.size >= MIN_START) return songs to start
        return kept to kept.indexOfFirst { it === first }.coerceAtLeast(0)
    }

    companion object {
        /** Six hours with nothing started ends the session: a day's listening is one, tomorrow's is another. */
        const val IDLE_MS = 6 * 3_600_000L
        /** A few keys per song; hundreds of songs before the oldest are let go. */
        private const val MAX_KEYS = 1500
        private const val MAX_SONGS = 500
        private const val MIN_START = 5
    }
}

// ============================================================================ ShiftProcessor.kt

/**
 * Moves a player's audio in time by whole frames: skips frames to jump ahead, adds silence to hold back. Mix uses it
 * to put its second player exactly in step with the main one while it's still muted (a speed change would do the
 * same more gently, but the player's reported position then glides for a second or more, so it can't be steered by).
 *
 * The player doesn't know about the shift, so its reported position stays behind by [shiftedMs] (once the shifted
 * audio has reached the speaker; until then it's in between).
 */
@UnstableApi
class ShiftProcessor : BaseAudioProcessor() {
    private val requestedUs = AtomicLong()
    private var pendingFrames = 0L
    @Volatile private var appliedFrames = 0L
    @Volatile private var rate = 48_000
    private var frameBytes = 4
    private var pendingRate = 48_000
    private var pendingFrameBytes = 4

    /** Jumps [ms] ahead (negative: holds back that long). */
    fun shift(ms: Long) {
        requestedUs.addAndGet(ms * 1000)
    }

    /** How far the audio has been moved ahead in all (negative: held back). */
    val shiftedMs: Long get() = appliedFrames * 1000 / rate

    @Volatile private var quietFrames = 0L
    private var encodingFloat = false
    private var pendingEncodingFloat = false

    /**
     * How long the audio coming through has been near-silent (below about -50 dBFS), in ms: Mix's sign that the
     * ending song has run out (its music is over before its file is), so the next one should come in now.
     */
    val quietMs: Long get() = quietFrames * 1000 / rate

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val bytes = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_FLOAT -> 4
            else -> return AudioProcessor.AudioFormat.NOT_SET
        }
        pendingRate = inputAudioFormat.sampleRate.coerceAtLeast(1)
        pendingFrameBytes = bytes * inputAudioFormat.channelCount.coerceAtLeast(1)
        pendingEncodingFloat = bytes == 4
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val add = requestedUs.getAndSet(0)
        if (add != 0L) pendingFrames += add * rate / 1_000_000
        if (pendingFrames > 0) {
            val skip = minOf(pendingFrames, (inputBuffer.remaining() / frameBytes).toLong())
            inputBuffer.position(inputBuffer.position() + (skip * frameBytes).toInt())
            pendingFrames -= skip
            appliedFrames += skip
        }
        val silence = if (pendingFrames < 0) -pendingFrames else 0L
        pendingFrames += silence
        appliedFrames -= silence
        val silentBytes = (silence * frameBytes).toInt()
        if (silentBytes == 0 && !inputBuffer.hasRemaining()) return
        val out = replaceOutputBuffer(silentBytes + inputBuffer.remaining())
        repeat(silentBytes) { out.put(0) }
        out.put(inputBuffer)
        out.flip()
        meter(out)
    }

    /** Counts how long the audio has stayed quiet (the loudest sample in each buffer against [QUIET]). */
    private fun meter(out: ByteBuffer) {
        val sampleBytes = if (encodingFloat) 4 else 2
        var peak = 0f
        var i = out.position()
        val end = out.limit()
        // Absolute reads: the buffer's position is left where the player expects it.
        while (i + sampleBytes <= end) {
            val v = if (encodingFloat) kotlin.math.abs(out.getFloat(i)) else kotlin.math.abs(out.getShort(i) / 32768f)
            if (v > peak) peak = v
            i += sampleBytes
        }
        val frames = (end - out.position()).toLong() / frameBytes
        quietFrames = if (peak < QUIET) quietFrames + frames else 0
    }

    override fun onFlush() {
        // A seek: the player's position starts afresh from where it seeked to.
        rate = pendingRate
        frameBytes = pendingFrameBytes
        encodingFloat = pendingEncodingFloat
        pendingFrames = 0
        appliedFrames = 0
        quietFrames = 0
        requestedUs.set(0)
    }

    override fun onReset() {
        rate = 48_000
        frameBytes = 4
        encodingFloat = false
        pendingRate = 48_000
        pendingFrameBytes = 4
        pendingEncodingFloat = false
        pendingFrames = 0
        appliedFrames = 0
        quietFrames = 0
        requestedUs.set(0)
    }

    private companion object {
        /** About -50 dBFS: the end of a fade-out, or a silent tail. */
        const val QUIET = 0.003f
    }
}

// ============================================================================ SongShape.kt

/**
 * A song's shape a second at a time (1.8.8, Automix; plan-mix.md §3.3.1): how much energy each second has, overall and
 * in the bass (below about [BASS_HZ]), both as loudness (RMS) against the song's loudest second. Made by the song scan
 * from the samples it already decodes ([of]), kept beside the waveform outline ([com.prism.music.data.SongWaves], two
 * bytes a second, about half a kilobyte a song), so [Tempo] and its version stay as they are. From it Automix reads where
 * the song's outro begins ([outroStartMs]) and whether its intro has bass ([introHasBass]).
 */
class SongShape(val energy: FloatArray, val bass: FloatArray) {
    val seconds: Int get() = energy.size

    /** Two bytes a second (energy, bass), each the square root of its level so quiet seconds keep their detail. */
    fun encode(): ByteArray = ByteArray(seconds * 2) { i -> byteOf(if (i % 2 == 0) energy[i / 2] else bass[i / 2]) }

    /**
     * Where the song's outro begins (ms from its start): the second from which its energy, over three seconds, stays below
     * [OUTRO_BELOW] of its body's median until the music ends, when that lasts at least [MIN_OUTRO_S]. -1 when it has
     * none, or the song is too short to tell. [firstSoundMs] and [lastSoundMs] (the scan's [Tempo]) bound the music when
     * known; otherwise its first and last seconds above silence do.
     */
    fun outroStartMs(firstSoundMs: Long = -1, lastSoundMs: Long = -1): Long {
        val (first, last) = music(firstSoundMs, lastSoundMs) ?: return -1
        if (last - first + 1 < MIN_SONG_S) return -1
        val body = median(energy, first, last)
        if (body <= 0f) return -1
        fun smooth(s: Int): Float {
            var sum = 0f; var n = 0
            for (i in maxOf(first, s - 1)..minOf(last, s + 1)) { sum += energy[i]; n++ }
            return sum / n
        }
        var o = last
        while (o >= first && smooth(o) < OUTRO_BELOW * body) o--
        o++
        if (last - o + 1 < MIN_OUTRO_S || o - first < MIN_BODY_S) return -1
        return o * 1000L
    }

    /**
     * Whether the first [INTRO_S] seconds of music carry bass: their median bass at least [INTRO_BASS] of the body's. A song
     * with no bass to speak of anywhere hasn't any in its intro either. Null when the song is too short to tell.
     */
    fun introHasBass(firstSoundMs: Long = -1): Boolean? {
        val (first, last) = music(firstSoundMs, -1) ?: return null
        if (last - first + 1 < MIN_SONG_S) return null
        val body = median(bass, first, last)
        if (body < NO_BASS) return false
        return median(bass, first, minOf(last, first + INTRO_S - 1)) >= INTRO_BASS * body
    }

    /** The music's first and last seconds. */
    private fun music(firstSoundMs: Long, lastSoundMs: Long): Pair<Int, Int>? {
        if (seconds == 0) return null
        val first = if (firstSoundMs >= 0) (firstSoundMs / 1000).toInt() else energy.indexOfFirst { it > SILENT }
        val last = if (lastSoundMs >= 0) ((lastSoundMs - 1).coerceAtLeast(0) / 1000).toInt() else energy.indexOfLast { it > SILENT }
        if (first < 0 || last < 0) return null
        val a = first.coerceIn(0, seconds - 1); val b = last.coerceIn(0, seconds - 1)
        return if (b > a) a to b else null
    }

    companion object {
        /** Stored as `<id>.shape<VERSION>`: bumped when [of] changes what it measures. */
        const val VERSION = 1
        /** The bass is what's below this (two low-passes, 24 dB an octave). */
        const val BASS_HZ = 150.0
        /** An outro is energy below this share of the body's median (RMS)... */
        const val OUTRO_BELOW = 0.6f
        /** ...for at least this long, to the end of the music. */
        const val MIN_OUTRO_S = 6
        /** And no outro takes in a song's first half minute of music. */
        private const val MIN_BODY_S = 30
        /** Shorter music than this has no outro or intro worth telling. */
        private const val MIN_SONG_S = 20
        /** The intro whose bass [introHasBass] looks at. */
        const val INTRO_S = 8
        /** An intro with at least this share of the body's bass has bass. */
        const val INTRO_BASS = 0.5f
        /** Body bass below this (against the loudest second) is no bass at all. */
        private const val NO_BASS = 0.005f
        /** Below this (40 dB under the loudest second) a second is silence. */
        private const val SILENT = 0.01f

        private fun byteOf(v: Float) = (sqrt(v.coerceIn(0f, 1f)) * 255).roundToInt().toByte()
        private fun levelOf(b: Byte) = ((b.toInt() and 0xFF) / 255f).let { it * it }

        /** Null when [bytes] isn't a shape (an odd length, or none). */
        fun decode(bytes: ByteArray): SongShape? {
            if (bytes.isEmpty() || bytes.size % 2 != 0) return null
            val n = bytes.size / 2
            return SongShape(FloatArray(n) { levelOf(bytes[2 * it]) }, FloatArray(n) { levelOf(bytes[2 * it + 1]) })
        }

        /**
         * The shape of mono [pcm] (its first [count] samples, at [rate]): one value a second (a last part-second of under
         * half a second is left out), as stored ([encode]d and read back), so what's read later is what was measured.
         */
        fun of(pcm: FloatArray, count: Int, rate: Int): SongShape {
            val whole = count / rate
            val n = whole + if (count - whole * rate >= rate / 2) 1 else 0
            val e = FloatArray(n); val b = FloatArray(n)
            val lp = Biquad.of(EqFilter(EqFilter.Type.LOW_PASS, BASS_HZ, 0.0, 0.707), rate)
            val z = DoubleArray(4)
            for (s in 0 until n) {
                val from = s * rate; val to = minOf(count, from + rate)
                var sumE = 0.0; var sumB = 0.0
                for (i in from until to) {
                    val x = pcm[i].toDouble()
                    sumE += x * x
                    var y = x
                    if (lp != null) {
                        // Two stages of the same low-pass (transposed direct form II).
                        val y1 = lp.b0 * y + z[0]; z[0] = lp.b1 * y - lp.a1 * y1 + z[1]; z[1] = lp.b2 * y - lp.a2 * y1; y = y1
                        val y2 = lp.b0 * y + z[2]; z[2] = lp.b1 * y - lp.a1 * y2 + z[3]; z[3] = lp.b2 * y - lp.a2 * y2; y = y2
                    }
                    sumB += y * y
                }
                val len = (to - from).coerceAtLeast(1)
                e[s] = sqrt(sumE / len).toFloat(); b[s] = sqrt(sumB / len).toFloat()
            }
            val top = e.maxOrNull()?.takeIf { it > 0f } ?: 1f
            for (s in 0 until n) { e[s] /= top; b[s] = (b[s] / top).coerceAtMost(1f) }
            return decode(SongShape(e, b).encode()) ?: SongShape(e, b)
        }

        private fun median(x: FloatArray, from: Int, to: Int): Float {
            val part = x.copyOfRange(from, to + 1)
            part.sort()
            return part[part.size / 2]
        }
    }
}

// ============================================================================ SpeedOutput.kt

/**
 * #510: which audio outputs can play a speed or pitch other than 1×. Media3's DefaultAudioSink changes speed and pitch
 * in its audio processors (Sonic, after Prism's own). It sends float PCM (lossless mode: a hi-res file, or a decoder
 * that hands over float samples when asked for them) past every processor, and it can't stretch offloaded or tunneled
 * sound either: there it takes a new speed, then puts it back to 1× by itself. Prism used to put the picked speed back
 * each time, and the two went back and forth for as long as Prism ran (Motorola g04: the song stopped and no other
 * would play until a force stop).
 */
@UnstableApi
object SpeedOutput {
    /** Whether an output track with this [encoding] (C.ENCODING_*) plays the player's speed and pitch. */
    fun plays(encoding: Int, offload: Boolean, tunneling: Boolean): Boolean =
        !offload && !tunneling && Util.isEncodingLinearPcm(encoding) && encoding != C.ENCODING_PCM_FLOAT
}

// ============================================================================ SyncOffsetMediaCodecVideoRenderer.kt

/**
 * Pure timing math for delaying video frame release to match calibrated Bluetooth / external DAC audio latency.
 *
 * When audio arrives at the listener's ears [offsetMs] after ExoPlayer's audio clock (`positionUs`),
 * video frames must be held back by `offsetMs * playbackSpeed` so lip-sync and percussive hits stay
 * locked with lyrics, haptics, and wireless audio. Clamping to [streamStartPositionUs] ensures the
 * very first frame after playback start or seek renders immediately without a black-screen stall.
 */
object VideoSyncClockMath {
    const val MAX_OFFSET_MS = 1200

    fun computeAdjustedPositionUs(
        positionUs: Long,
        streamStartPositionUs: Long,
        offsetMs: Int,
        playbackSpeed: Float = 1f,
    ): Long {
        val clampedMs = offsetMs.coerceIn(0, MAX_OFFSET_MS)
        if (clampedMs == 0) return positionUs
        val safeSpeed = if (playbackSpeed.isFinite() && playbackSpeed > 0.05f) playbackSpeed else 1f
        val offsetUs = (clampedMs.toLong() * 1_000L * safeSpeed.toDouble()).roundToLong().coerceAtLeast(0L)
        val shifted = positionUs - offsetUs
        return if (streamStartPositionUs != C.TIME_UNSET && positionUs >= streamStartPositionUs) {
            maxOf(streamStartPositionUs, shifted)
        } else {
            shifted
        }
    }
}

/**
 * [MediaCodecVideoRenderer] subclass that applies NOCT's active output-device Bluetooth/DAC sync offset
 * in real time with zero allocations per frame and zero re-buffering when devices connect or disconnect.
 */
@OptIn(UnstableApi::class)
class SyncOffsetMediaCodecVideoRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    mediaCodecSelector: MediaCodecSelector,
    allowedJoiningTimeMs: Long,
    enableDecoderFallback: Boolean,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
    maxDroppedFramesToNotify: Int,
    private val videoSyncOffsetMsProvider: () -> Int,
) : MediaCodecVideoRenderer(
    context,
    codecAdapterFactory,
    mediaCodecSelector,
    allowedJoiningTimeMs,
    enableDecoderFallback,
    eventHandler,
    eventListener,
    maxDroppedFramesToNotify,
) {
    override fun processOutputBuffer(
        positionUs: Long,
        elapsedRealtimeUs: Long,
        codec: MediaCodecAdapter?,
        buffer: ByteBuffer?,
        bufferIndex: Int,
        bufferFlags: Int,
        sampleCount: Int,
        bufferPresentationTimeUs: Long,
        isDecodeOnlyBuffer: Boolean,
        isLastBuffer: Boolean,
        format: Format,
    ): Boolean {
        val offsetMs = videoSyncOffsetMsProvider()
        val adjustedPositionUs = if (offsetMs > 0) {
            VideoSyncClockMath.computeAdjustedPositionUs(
                positionUs = positionUs,
                streamStartPositionUs = outputStreamStartPositionUs,
                offsetMs = offsetMs,
                playbackSpeed = playbackSpeed,
            )
        } else {
            positionUs
        }
        return super.processOutputBuffer(
            adjustedPositionUs,
            elapsedRealtimeUs,
            codec,
            buffer,
            bufferIndex,
            bufferFlags,
            sampleCount,
            bufferPresentationTimeUs,
            isDecodeOnlyBuffer,
            isLastBuffer,
            format,
        )
    }
}

// ============================================================================ TailPlayer.kt

/**
 * Plan 5.1 (#409, #448: "a small stutter about 15 s before the end"): Mix's second player ([MixEngine]'s tail) only ever
 * plays a song's ending (a video, a live stream or an episode never blends), so it's made with the audio renderers alone.
 * The stock factory also built a video renderer, subtitles, metadata, camera and picture renderers for it, on the main
 * thread, at the moment it's made, and never used them.
 */
@OptIn(UnstableApi::class)
open class AudioOnlyRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
        eventHandler: Handler, eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
    ) = Unit

    override fun buildTextRenderers(context: Context, output: TextOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) = Unit

    override fun buildMetadataRenderers(context: Context, output: MetadataOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) = Unit

    override fun buildCameraMotionRenderers(context: Context, extensionRendererMode: Int, out: ArrayList<Renderer>) = Unit

    override fun buildImageRenderers(context: Context, out: ArrayList<Renderer>) = Unit
}

/**
 * Plan 5.1: the second player plays on the output picked in Prism's device sheet, as the main player does
 * ([PlayerConnection.setOutput]). It was never told, so during a blend the ending song came out wherever the system
 * sends music (the phone's speaker while the music played on a USB DAC, say), its audio track, on the main player's
 * audio session, opened on another output than the main one's. None picked: both follow the system.
 */
@OptIn(UnstableApi::class)
fun ExoPlayer.playOnPicked(output: AudioDeviceInfo?) {
    if (output != null) setPreferredAudioDevice(output)
}

// ============================================================================ Transitions.kt

/**
 * How a saved transition sounds (1.8.8, Mix it yourself; plan-mix.md §4.1): "Automatic", one of the volume curves, or one
 * of Automix's moves ([MixMoves]). [key] is what the database keeps ([com.prism.music.data.db.TransitionEntity.style]).
 *
 * Automix's own Blend and Cut on the beat are here as the curves they are (Smooth, Straight, Gentle; DJ cut), and a
 * length of 0 is a plain cut: the same sound twice in the list would only be confusing.
 */
enum class TransitionStyle(val key: String, val curve: CrossfadeCurve? = null, val move: Move? = null) {
    AUTOMATIC("auto"),
    SMOOTH("smooth", curve = CrossfadeCurve.EQUAL_POWER),
    STRAIGHT("straight", curve = CrossfadeCurve.LINEAR),
    GENTLE("gentle", curve = CrossfadeCurve.S_CURVE),
    DJ_CUT("dj_cut", curve = CrossfadeCurve.DJ_CUT),
    BASS_SWAP("bass_swap", move = Move.BASS_SWAP),
    FILTER_OUT("filter_out", move = Move.FILTER_OUT),
    ECHO_OUT("echo_out", move = Move.ECHO_OUT),
    ;

    companion object {
        /**
         * The editor's list, in its order: the ONE place it is kept. A move the owner strikes after the listening round
         * (plan-mix.md §3.4) is one line out of here; transitions already saved with it then play as Automatic ([of]).
         */
        val offered: List<TransitionStyle> = listOf(
            AUTOMATIC,
            SMOOTH, STRAIGHT, GENTLE, DJ_CUT,
            BASS_SWAP,
            FILTER_OUT,
            ECHO_OUT,
        )

        /** The style stored as [key]; Automatic for one no longer offered (or unknown). */
        fun of(key: String?): TransitionStyle = offered.firstOrNull { it.key == key } ?: AUTOMATIC
    }
}

/**
 * A transition the listener made for two songs (plan-mix.md §4.1): the two start to overlap [outMs] into the first song,
 * the second comes in [inMs] into itself, they overlap for [lengthMs] (0 is a cut), in [style]. [snap]: the handles
 * were kept on the beat (the editor's; the engine plays the points as they are).
 */
data class Transition(
    val outMs: Long,
    val inMs: Long,
    val lengthMs: Long,
    val style: TransitionStyle = TransitionStyle.AUTOMATIC,
    val snap: Boolean = false,
)

/**
 * A [Transition] as it can play between two songs of these lengths ([Transitions.fit]): where the overlap starts in the
 * first song ([startMs]), where the second comes in ([inMs]), and for how long ([lengthMs]). [shortened]: the overlap
 * had to be shorter than the one asked for (the editor says so rather than saving it silently different).
 */
data class FittedTransition(val startMs: Long, val inMs: Long, val lengthMs: Long, val shortened: Boolean) {
    val cut: Boolean get() = lengthMs == 0L
}

object Transitions {
    /** The longest overlap the editor offers (plan-mix.md §4.1). */
    const val MAX_LENGTH_MS = 30_000L
    /** How much of each song the editor shows: the first one's last 90 s, the second's first 90 s. */
    const val WINDOW_MS = 90_000L
    /** At most this share of either song overlaps (the cap that protects every blend, as Mix's own: a third). */
    const val MAX_SHARE = 3L
    /** A transition leaves at least this much of each song's file around it. */
    private const val SPARE_MS = 1_000L

    /**
     * [t] between a first song [fromMs] long and a second [toMs] long (null: not known yet). The overlap is never longer
     * than [MAX_LENGTH_MS], a third of either song, or what is left of either song from its point on; the points stay in
     * their songs.
     */
    fun fit(t: Transition, fromMs: Long, toMs: Long?): FittedTransition {
        val from = fromMs.coerceAtLeast(3 * SPARE_MS)
        val to = toMs?.takeIf { it > 0 }
        val asked = t.lengthMs.coerceIn(0, MAX_LENGTH_MS)
        var len = minOf(asked, from / MAX_SHARE)
        if (to != null) len = minOf(len, to / MAX_SHARE)
        val start = t.outMs.coerceIn(0, from - SPARE_MS)
        len = minOf(len, from - start)
        val inMs = if (to == null) t.inMs.coerceAtLeast(0) else t.inMs.coerceIn(0, (to - SPARE_MS).coerceAtLeast(0))
        if (to != null) len = minOf(len, (to - inMs).coerceAtLeast(0))
        len = len.coerceAtLeast(0)
        return FittedTransition(start, inMs, len, shortened = len < asked)
    }

    /**
     * C3 (1.8.8.5): what plays, for the engine and the editor alike. The first song is as long as the player has it
     * ([fromPlayedMs], its file without the silence at its ends) once that's known, else as long as it's listed
     * ([fromListedMs]); the second as long as it's listed ([toListedMs]; the player hasn't opened it yet). The editor
     * said "Plays 8.8 s" from the listed lengths while the engine, with the played one, played 8.2 s.
     */
    fun playing(t: Transition, fromListedMs: Long, fromPlayedMs: Long?, toListedMs: Long?): FittedTransition =
        fit(t, fromPlayedMs?.takeIf { it > 0 } ?: fromListedMs, toListedMs?.takeIf { it > 0 })

    /** The plain transition a pair gets before the listener moves anything: today's automatic blend's points. */
    fun automatic(from: Tempo?, to: Tempo?, fromMs: Long): Transition {
        val len = MixEngine.autoLengthMs(from, to)
        val end = from?.lastSoundMs?.takeIf { it in fromMs / 2..fromMs } ?: fromMs
        return Transition(
            outMs = (end - len).coerceAtLeast(0),
            inMs = (to?.firstSoundMs ?: 0L).coerceIn(0, 10_000),
            lengthMs = len,
            snap = from?.steady == true && to?.steady == true,
        )
    }

    /**
     * The beat of [t] nearest [ms], or [ms] when it has no clear beat. On its ending's grid ([Tempo.outroBeatMs], where a
     * song is left), or with [fromStart] on its start's ([Tempo.firstBeatMs], where a song comes in): the scan's tempo
     * is a hair off over minutes, so each end is counted from its own beat.
     */
    fun nearestBeat(t: Tempo?, ms: Long, fromStart: Boolean = false): Long {
        if (t == null || !t.steady) return ms
        val beat = t.periodMs
        val anchor = if (fromStart) t.firstBeatMs else t.outroBeatMs
        return (anchor + Math.round((ms - anchor) / beat) * beat).toLong()
    }

    /** [t]'s beats inside [fromMs]..[toMs] (the editor's ticks), on the grid [nearestBeat] uses; empty without a clear beat. */
    fun beats(t: Tempo?, fromMs: Long, toMs: Long, fromStart: Boolean = false): List<Long> {
        if (t == null || !t.steady || toMs <= fromMs) return emptyList()
        val beat = t.periodMs
        val anchor = if (fromStart) t.firstBeatMs else t.outroBeatMs
        var b = anchor + Math.ceil((fromMs - anchor) / beat) * beat
        val out = ArrayList<Long>()
        while (b <= toMs && out.size < 1000) { if (b >= 0) out += b.toLong(); b += beat }
        return out
    }
}

/**
 * How a saved transition sounds, for the real engine ([MixEngine]) and the editor's Listen ([MixPreview]) alike: one
 * shared function, so what is heard in the editor is what plays later (plan-mix.md §4.3). The volume laws and the
 * effects are [MixMoves]'.
 */
object TransitionSound {
    /**
     * Whether a style whose sound IS its effects (bass swap, filter out, echo out) plays as made: on since B5 put
     * [TransitionFx] in both of the queue's players ([MixEngine] arms them), as the editor's Listen has its own two.
     * Off, such a style would play with the blend's volume law (the listener's curve) and no effects, in the queue and
     * the editor alike. Automatic stays the listener's curve at the saved points.
     */
    const val EFFECTS_PLAY = true

    /** The moves that are nothing without their effects. */
    private val FX_MOVES = setOf(Move.BASS_SWAP, Move.FILTER_OUT, Move.ECHO_OUT)

    /** Whether [style]'s own sound plays (false: it falls back to the blend's law until [EFFECTS_PLAY]). */
    fun playsAsMade(style: TransitionStyle): Boolean = style.move == null || style.move !in FX_MOVES || EFFECTS_PLAY

    /**
     * The (incoming, outgoing) volumes [p] (0 … 1) of the way through a transition in [style]; [pivot]: the move's moment
     * as a share of it ([MovePlace.pivot]); [listener]: the listener's own curve (Settings → Crossfade → How they cross).
     */
    fun gains(style: TransitionStyle, p: Float, pivot: Float = 0.5f, listener: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER): Pair<Float, Float> {
        style.curve?.let { return MixMoves.capFullScale(it.gains(p)) }
        val move = style.move
        // As the players get them: within full scale together (#610, [MixMoves.fullScale]).
        return if (move != null && playsAsMade(style)) MixMoves.fullScale(move, p, pivot, listener) else MixMoves.fullScale(Move.BLEND, p, curve = listener)
    }

    /** Where [style]'s move sits for [fit] ([MixMoves.scripts]' input): the pivot on the first song's beat when it has one. */
    fun place(style: TransitionStyle, fit: FittedTransition, beatMs: Double = 0.0): MovePlace {
        val move = style.move ?: if (fit.cut) Move.CUT else Move.BLEND
        val pivot = if (move == Move.BASS_SWAP && beatMs > 0) fit.startMs + (Math.round(fit.lengthMs / 2.0 / beatMs) * beatMs).toLong()
            else fit.startMs + fit.lengthMs / 2
        return MovePlace(move, fit.startMs, fit.inMs, fit.lengthMs.coerceAtLeast(1), 1f, beatMs, pivot)
    }

    /** Each song's effects for [style] at [place] (the first song's, the second's); none for a curve, or with [EFFECTS_PLAY] off. */
    fun scripts(style: TransitionStyle, place: MovePlace): Pair<FxScript, FxScript> {
        val none = FxScript(emptyList())
        if (style.move == null || !playsAsMade(style) || style.move !in FX_MOVES) return none to none
        return MixMoves.scripts(place)
    }
}

// ============================================================================ VideoOnData.kt

/**
 * #281 (1.8.2): "No videos on mobile data", with Data saver on. A video is by far the most data Prism can use, so it's
 * unavailable there, like a song that has no video, and one playing when Wi-Fi drops carries on as audio.
 */
object VideoOnData {
    /**
     * How long mobile data has to last before a playing video stops: moving between networks passes through a moment of
     * mobile data, or of none.
     */
    const val SETTLE_MS = 3_000L

    /**
     * Whether videos are off right now. No connection at all isn't mobile data: nothing's being spent, and the video's
     * buffer can still play.
     */
    fun off(chosen: Boolean, dataSaver: Boolean, online: Boolean, metered: Boolean): Boolean =
        chosen && dataSaver && online && metered

    /** What's kept on the phone costs no data, so a downloaded video always plays. */
    fun stops(off: Boolean, downloaded: Boolean): Boolean = off && !downloaded

    fun off(c: AppContainer): Boolean = c.settings.current.let {
        off(it.behavior.noVideoOnData, it.dataSaver, c.network.online.value, c.network.metered.value)
    }
}

// ============================================================================ VideoWatch.kt

/*
 * When a music video that isn't showing gives way to its song (1.8.0, the owner's TV: after a fast skip or a long
 * seek the video often never came back, only the cover). The rules are plain functions so they're tested on the PC.
 */

/** How often the watchdog looks for the video's picture. */
const val VIDEO_WATCH_STEP_MS = 20_000L
/** How long a video still loading is waited for before its song plays instead. */
const val VIDEO_WAIT_MAX_MS = 80_000L
/** A video's streams are asked for afresh after an error up to [MAX_VIDEO_RETRIES_PER_WINDOW] times per window. */
const val VIDEO_RETRY_WINDOW_MS = 60_000L
const val MAX_VIDEO_RETRIES_PER_WINDOW = 3

enum class VideoWatch { FINE, WAIT, GIVE_UP, UNSEEN }

/**
 * The watchdog's verdict [waitedMs] after the video was switched on: it has a picture (fine); it's still loading and
 * hasn't been waited for too long (wait); or the song plays on without a picture, or loading never ends (give up).
 * [canShow] false (the screen is off or no video view is attached): a playing video has nowhere to draw, so having no
 * picture says nothing about it (unseen: the wait starts again once it can show). 1.8.8.5 night hunt: with music videos
 * on and the phone locked, every song went back to its sound ~20 s in, with a ~1 s gap and "didn't load". Loading that
 * never ends still gives up.
 */
fun videoWatchVerdict(hasPicture: Boolean, buffering: Boolean, waitedMs: Long, canShow: Boolean = true): VideoWatch = when {
    hasPicture -> VideoWatch.FINE
    buffering && waitedMs < VIDEO_WAIT_MAX_MS -> VideoWatch.WAIT
    !canShow && !buffering -> VideoWatch.UNSEEN
    else -> VideoWatch.GIVE_UP
}

/** Whether a video that just failed may have its streams asked for afresh (up to [maxRetries] within the window). */
fun videoRetryAllowed(lastRetryAt: Long?, now: Long, retryCount: Int = 1, maxRetries: Int = 1): Boolean =
    lastRetryAt == null || now - lastRetryAt >= VIDEO_RETRY_WINDOW_MS || retryCount < maxRetries

/**
 * A music video's retry: its streams asked for afresh, and with [forgetCachedSound], its sound's cached part dropped too.
 * [serverBusy] (#514): its server kept answering 5xx, so the lookup asks another way first rather than the refused-link
 * steps (the same way over IPv4 only, then NewPipe, both visionOS links again).
 */
data class VideoRetry(val forgetCachedSound: Boolean, val serverBusy: Boolean = false)

/**
 * Whether a music video that failed gets another go ([videoRetryAllowed]) and how; null: back to the song. Refused (403,
 * 410), its server busy (5xx, #514), unreadable or a network failure is worth one. [unreadable] (#411): its bytes couldn't
 * be read, so its sound's cached part goes too, as a song's does: asking afresh alone read the same cached bytes again and
 * failed at once.
 */
fun videoRetry(
    httpCode: Int?,
    unreadable: Boolean,
    network: Boolean,
    lastRetryAt: Long?,
    now: Long,
    retryCount: Int = 1,
    maxRetries: Int = 1,
): VideoRetry? {
    val busy = com.prism.music.data.stream.serverBusy(httpCode)
    return if (videoRetryAllowed(lastRetryAt, now, retryCount, maxRetries) && (httpCode == 403 || httpCode == 410 || busy || unreadable || network)) {
        VideoRetry(forgetCachedSound = unreadable, serverBusy = busy)
    } else null
}

/** How near its end the song may take over from its video and still be heard ([videoTakeOver]). */
const val SONG_TAKEOVER_END_MS = 2_000L

/** What follows a music video that failed: its song from [atMs], or the video once more where it was. */
sealed interface VideoTakeOver {
    data class Song(val atMs: Long) : VideoTakeOver
    data object VideoAgain : VideoTakeOver
}

/**
 * A music video that failed gives way to its song at the same moment: [videoPosMs] less the video's lead [lagMs] (its
 * intro; 0 when not measured). A video often runs on past its song (scenes after the music, an intro the lead doesn't
 * know of), so that moment can be at or past the end of the song's own length [songMs]: the song then ended at once and
 * the next one started while the video still had a while to go (Ko-fi, Android TV, a Xiaomi box: "some music videos
 * skip to the next song before they end"). There the video gets one more go instead, the first time ([triedAgain]
 * false); after that the song takes over as before. [songMs] 0 (not known): the song, as before.
 */
fun videoTakeOver(videoPosMs: Long, lagMs: Long, songMs: Long, triedAgain: Boolean): VideoTakeOver {
    val at = (videoPosMs - lagMs).coerceAtLeast(0)
    val pastSong = songMs > 0 && at >= songMs - SONG_TAKEOVER_END_MS
    return if (pastSong && !triedAgain) VideoTakeOver.VideoAgain else VideoTakeOver.Song(at)
}

// ============================================================================ VoicePlayActivity.kt

/**
 * "Hey Google, play … on Prism" from the phone (Assistant sends `MEDIA_PLAY_FROM_SEARCH` to an activity, and only lists
 * apps that declare it as music sources; Gemini plays from its own list of linked services, #362, so it can't reach
 * Prism whatever's declared here). No screen: the query and the voice extras
 * (what kind of thing was asked for, the artist, album or playlist made out: [VoiceSearch]) go to the playback
 * service as a search request, and this closes at once. In the car, Android Auto asks the session directly
 * (the same request, through its play-from-search). It may be started with the phone locked, as it is in the car:
 * the manifest lets it run over the lock screen, where it shows nothing.
 */
class VoicePlayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val query = intent?.getStringExtra(SearchManager.QUERY)?.trim().orEmpty()
        val extras = VoiceSearch.extrasOf(intent?.extras)
        val app = applicationContext
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackServices.target(app)))).buildAsync()
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            val item = MediaItem.Builder()
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).setExtras(extras).build())
                .build()
            // The service starts playing once the request's songs are in: a queued prepare/play here would also run
            // after a request that found nothing, and resume the old queue.
            controller.setMediaItem(item)
            // Let the service pick up the request before this controller goes away.
            controller.addListener(object : androidx.media3.common.Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) controller.release() }
            })
            android.os.Handler(app.mainLooper).postDelayed({ controller.release() }, 20_000)
        }, ContextCompat.getMainExecutor(app))
        finish()
    }
}
