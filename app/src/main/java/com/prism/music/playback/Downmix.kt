package com.prism.music.playback

import android.content.Context
import android.database.ContentObserver
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.Printer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.StreamKey
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.exoplayer.upstream.ParsingLoadable
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes
import com.prism.music.data.prefs.CrossfadeCurve
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * A decoder's output buffers turned into mono at a lower rate, as the scans read them: a buffer at a time in bulk into
 * one reused array, rather than a sample at a time through the buffer (a tenth of a scan's own work on the A16). Keeps its
 * place between buffers. Also notes the loudest sample it saw.
 */
internal class Downmix {
    private var shorts = ShortArray(4096)
    private var floats = FloatArray(4096)
    private var acc = 0f
    private var n = 0
    var peak = 0f
        private set

    /** Starts over at a new place in the song (the peak is kept). */
    fun restart() { acc = 0f; n = 0 }

    /**
     * Reads [frames] frames of [channels] channels at [buf]'s position, and calls [out] with every [factor]th average.
     * [out] is inlined, so a sample costs no call.
     */
    inline fun add(buf: ByteBuffer, frames: Int, channels: Int, isFloat: Boolean, factor: Int, out: (Float) -> Unit) {
        val samples = frames * channels
        val data = samplesOf(buf.order(ByteOrder.nativeOrder()), samples, isFloat)
        var i = 0
        for (f in 0 until frames) {
            var m = 0f
            for (c in 0 until channels) m += data[i++]
            push(m / channels)
            if (ready(factor)) out(take(factor))
        }
    }

    /** The next [samples] samples as floats (-1…1), in one array that's reused. */
    fun samplesOf(buf: ByteBuffer, samples: Int, isFloat: Boolean): FloatArray {
        if (floats.size < samples) floats = FloatArray(samples)
        val f = floats
        var top = peak
        if (isFloat) {
            buf.asFloatBuffer().get(f, 0, samples)
            for (i in 0 until samples) { val v = abs(f[i]); if (v > top) top = v }
        } else {
            if (shorts.size < samples) shorts = ShortArray(samples)
            val s = shorts
            buf.asShortBuffer().get(s, 0, samples)
            for (i in 0 until samples) { val v = s[i] / 32768f; f[i] = v; val a = abs(v); if (a > top) top = a }
        }
        peak = top
        return f
    }

    fun push(mono: Float) { acc += mono; n++ }
    fun ready(factor: Int) = n == factor
    fun take(factor: Int): Float { val v = acc / factor; acc = 0f; n = 0; return v }
}

// ============================================================================ Energy.kt

/**
 * A song's energy, 0 (calm) … 1 (energetic), from what the song scans already compute (1.8.3, no extra pass): how loud
 * it is, how clear and strong its beat is, and how bright its sound is. Rough on purpose: it sorts songs for smart
 * playlists, and DJ mode / Run mode use it only once real libraries show it sorts sensibly.
 */
object Energy {
    /** Loudness counts most, then the beat, then brightness. */
    private const val LOUD_WEIGHT = 0.5
    private const val BEAT_WEIGHT = 0.3
    private const val BRIGHT_WEIGHT = 0.2

    /** −20 LUFS (quiet, acoustic) … −6 LUFS (a loud modern master). */
    internal fun loudPart(lufs: Float): Double = ((lufs + 20.0) / 14.0).coerceIn(0.0, 1.0)

    /** [Tempo.confidence] 1.5 (hardly a beat) … 8 (a hard, steady one); no beat found at all counts as none. */
    internal fun beatPart(confidence: Double?): Double = confidence?.let { ((it - 1.5) / 6.5).coerceIn(0.0, 1.0) } ?: 0.0

    /** [brightness] 0.2 (dull, bass-heavy) … 0.6 (bright); pink noise (equal energy in every band) is 0.5. */
    internal fun brightPart(brightness: Double): Double = ((brightness - 0.2) / 0.4).coerceIn(0.0, 1.0)

    /**
     * The song's energy; null without its loudness. [brightness] is null for songs measured before 1.8.3 (it wasn't
     * kept): the other two then count in the same proportion.
     */
    fun of(lufs: Float?, confidence: Double?, brightness: Double?): Float? {
        if (lufs == null || lufs.isNaN()) return null
        var sum = LOUD_WEIGHT * loudPart(lufs) + BEAT_WEIGHT * beatPart(confidence)
        var weights = LOUD_WEIGHT + BEAT_WEIGHT
        if (brightness != null && !brightness.isNaN()) { sum += BRIGHT_WEIGHT * brightPart(brightness); weights += BRIGHT_WEIGHT }
        return (sum / weights).toFloat()
    }

    /**
     * Where the sound's energy sits across [bands] ([VideoSync.bandFeatures]: log energy per log-spaced band, per
     * frame), 0 (all in the lowest band) … 1 (all in the highest): the bands' average energy, weighted by place.
     */
    fun brightness(bands: Array<FloatArray>): Double? {
        if (bands.size < 2) return null
        val frames = bands.minOf { it.size }
        if (frames == 0) return null
        var weighted = 0.0
        var all = 0.0
        for (b in bands.indices) {
            var e = 0.0
            val x = bands[b]
            for (t in 0 until frames) e += exp(x[t].toDouble())
            weighted += b * e
            all += e
        }
        if (all <= 0.0) return null
        return weighted / all / (bands.size - 1)
    }
}

// ============================================================================ FlacFloatGuard.kt

/**
 * Which decoders are asked for float PCM. Lossless mode turns on the sink's float output so 24-bit files keep
 * their resolution, and Media3 then asks *every* decoder for float. A decoder that hands back float (or 24/32-bit)
 * makes `DefaultAudioSink` skip every audio processor: speed and pitch, Sing, EdgeSilence, TransitionFx, the
 * headphone EQ, Spatial, the normalizer, the level meter, the visualizer's tap and Mix's shift. So only hi-res
 * sources ask: raw PCM (WAV and the like), FLAC or ALAC known to be 24-bit, 32-bit or float. Compressed formats
 * (Opus, AAC, MP3, Vorbis, ...) and 16-bit lossless never do, whatever the device's decoder would do with it; a
 * lossless file of unknown depth doesn't either.
 *
 * Before 1.8.8.5 only FLAC was guarded: Samsung's FLAC decoder (`c2.sec.flac.decoder`) takes the request for 16-bit
 * files but still writes 16-bit samples, which then play as float: twice as fast and as harsh noise (#25, 44.1 kHz
 * / 16-bit FLAC on a Galaxy A55; 24-bit files were fine).
 */
@UnstableApi
object FloatRequest {
    private val LOSSLESS = setOf(MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_FLAC, MimeTypes.AUDIO_ALAC, MimeTypes.AUDIO_WAV)

    /** Whether [format]'s decoder is asked for float PCM, with Lossless mode [lossless]. */
    fun asks(format: Format, lossless: Boolean): Boolean = lossless && isHiRes(format)

    /** A lossless source known to be deeper than 16 bits. */
    fun isHiRes(format: Format): Boolean = format.sampleMimeType in LOSSLESS && isDeep(format.pcmEncoding)

    private fun isDeep(encoding: Int) = encoding == C.ENCODING_PCM_24BIT || encoding == C.ENCODING_PCM_32BIT ||
        encoding == C.ENCODING_PCM_FLOAT || encoding == C.ENCODING_PCM_24BIT_BIG_ENDIAN || encoding == C.ENCODING_PCM_32BIT_BIG_ENDIAN
}

/**
 * The audio renderer of every player Prism builds (the main one and Mix's second player, which also plays the
 * skip-blend's tail and the transition editor's previews): Media3's own, except that a decoder is asked for float
 * only by [FloatRequest]'s rule. The sink offers float only in Lossless mode, so the request is only ever taken away.
 */
@UnstableApi
class FlacFloatGuardRenderer(
    context: Context,
    selector: MediaCodecSelector,
    enableDecoderFallback: Boolean,
    handler: Handler?,
    listener: AudioRendererEventListener?,
    sink: AudioSink,
    private val losslessEnabled: () -> Boolean = { true },
) : MediaCodecAudioRenderer(context, selector, enableDecoderFallback, handler, listener, sink) {

    override fun getMediaFormat(format: Format, codecMimeType: String, codecMaxInputSize: Int, codecOperatingRate: Float): MediaFormat {
        val mediaFormat = super.getMediaFormat(format, codecMimeType, codecMaxInputSize, codecOperatingRate)
        // Media3 set the key only because the sink offers float; check the current lossless setting live (#25).
        if (!FloatRequest.asks(format, lossless = losslessEnabled()) && mediaFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            if (Build.VERSION.SDK_INT >= 29) mediaFormat.removeKey(MediaFormat.KEY_PCM_ENCODING)
            else mediaFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        }
        return mediaFormat
    }

    companion object {
        /** Swaps the stock audio renderer [DefaultRenderersFactory.buildAudioRenderers] made for this one. */
        fun install(
            out: ArrayList<Renderer>,
            context: Context,
            selector: MediaCodecSelector,
            enableDecoderFallback: Boolean,
            sink: AudioSink,
            handler: Handler,
            listener: AudioRendererEventListener,
            losslessEnabled: () -> Boolean = { true },
        ) {
            val i = out.indexOfFirst { it is MediaCodecAudioRenderer }
            if (i >= 0) out[i] = FlacFloatGuardRenderer(context, selector, enableDecoderFallback, handler, listener, sink, losslessEnabled)
        }
    }
}

// ============================================================================ HistoryShuffleOrder.kt

/**
 * The shuffle order, kept so that what's been heard stays behind the playing song and Previous goes back to the song
 * played last. Media3's own order slots every song added later (autoplay's suggestions, Add to queue) in at a random
 * place, often among the songs already heard, so Previous landed on one that had never played. Here songs added
 * straight after the playing one ([current], Play next) come next, and anything else goes at the end of the order.
 * [order] lists queue indices in play order.
 */
@OptIn(UnstableApi::class)
class HistoryShuffleOrder(private val order: IntArray, private val current: () -> Int) : ShuffleOrder {
    private val positions = IntArray(order.size).also { for ((pos, i) in order.withIndex()) it[i] = pos }

    override fun getLength() = order.size
    override fun getNextIndex(index: Int) = positions[index].let { if (it + 1 < order.size) order[it + 1] else C.INDEX_UNSET }
    override fun getPreviousIndex(index: Int) = positions[index].let { if (it > 0) order[it - 1] else C.INDEX_UNSET }
    override fun getLastIndex() = if (order.isEmpty()) C.INDEX_UNSET else order.last()
    override fun getFirstIndex() = if (order.isEmpty()) C.INDEX_UNSET else order.first()

    override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int): ShuffleOrder {
        val added = (insertionIndex until insertionIndex + insertionCount).toList()
        if (order.isEmpty()) return HistoryShuffleOrder(added.shuffled().toIntArray(), current)
        val shifted = order.map { if (it >= insertionIndex) it + insertionCount else it }.toMutableList()
        // [current] is read before the songs go in, so it's still the old queue's index.
        val cur = current().takeIf { it in order.indices }
        val before = insertionIndex - 1
        val at = when {
            cur == null -> shifted.size
            // Play next.
            insertionIndex == cur + 1 -> positions[cur] + 1
            // Added at the end of the queue (autoplay, Add to queue): the end of the order too.
            insertionIndex >= order.size -> shifted.size
            // Next to a song still to come (a song swapped for its video goes in beside itself): beside it here too.
            before >= 0 && positions[before] > positions[cur] -> positions[before] + 1
            else -> shifted.size
        }
        shifted.addAll(at, added)
        return HistoryShuffleOrder(shifted.toIntArray(), current)
    }

    override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int): ShuffleOrder {
        val count = indexToExclusive - indexFrom
        val kept = order.filter { it < indexFrom || it >= indexToExclusive }.map { if (it >= indexToExclusive) it - count else it }
        return HistoryShuffleOrder(kept.toIntArray(), current)
    }

    /** A song dragged to another place in the queue keeps its place in the play order. */
    override fun cloneAndMove(indexFrom: Int, indexToExclusive: Int, newIndexFrom: Int): ShuffleOrder {
        val queue = order.indices.toMutableList()
        val moved = queue.subList(indexFrom, indexToExclusive).toList()
        queue.removeAll(moved)
        queue.addAll(newIndexFrom, moved)
        val newIndexOf = IntArray(order.size).also { for ((newIndex, old) in queue.withIndex()) it[old] = newIndex }
        return HistoryShuffleOrder(order.map { newIndexOf[it] }.toIntArray(), current)
    }

    /** A new queue: a new order, starting from the song it starts on. */
    override fun cloneAndSet(insertionCount: Int, startIndex: Int): ShuffleOrder = shuffled(insertionCount, startIndex, current)

    override fun cloneAndClear(): ShuffleOrder = HistoryShuffleOrder(IntArray(0), current)

    /**
     * The order with [target] moved to straight after [from]: jumping to a song in the queue makes it the next one
     * played, so Previous from it comes back to [from].
     */
    fun playingNext(from: Int, target: Int): HistoryShuffleOrder {
        if (from !in order.indices || target !in order.indices || from == target) return this
        val list = order.toMutableList()
        list.remove(target)
        list.add(list.indexOf(from) + 1, target)
        return HistoryShuffleOrder(list.toIntArray(), current)
    }

    /**
     * The order with [index] moved to just after (or before) [beside]: a song dragged in the shuffled queue moves in the
     * play order, which is what the queue shows while shuffled. Nothing moves when either isn't in the order.
     */
    fun placed(index: Int, beside: Int, after: Boolean): HistoryShuffleOrder {
        if (index !in order.indices || beside !in order.indices || index == beside) return this
        val list = order.toMutableList()
        list.remove(index)
        list.add(list.indexOf(beside) + if (after) 1 else 0, index)
        return HistoryShuffleOrder(list.toIntArray(), current)
    }

    /**
     * 1.8.8.5 check: the order with [indices] (in their order) straight after [beside]: songs added with "Next, in the
     * order added" play after the listener's songs queued before them, wherever their queue index puts them
     * ([cloneAndInsert] goes by the index, which shuffled says little about where they play). Nothing moves when any
     * isn't in the order.
     */
    fun following(beside: Int, indices: List<Int>): HistoryShuffleOrder {
        if (beside !in order.indices || beside in indices || indices.any { it !in order.indices } || indices.toSet().size != indices.size) return this
        val moving = indices.toHashSet()
        val list = order.filterNot { it in moving }.toMutableList()
        list.addAll(list.indexOf(beside) + 1, indices)
        return HistoryShuffleOrder(list.toIntArray(), current)
    }

    /**
     * The order with [added] (songs just put in the queue) scattered among the songs still to come, each at a random
     * place after [playing] and the [keep] songs straight after it: a long list started from its first page shuffles
     * across all of it as the rest arrives (#356). What's been heard stays where it is.
     */
    fun scattered(added: Collection<Int>, playing: Int, keep: Int = 0, random: kotlin.random.Random = kotlin.random.Random.Default): HistoryShuffleOrder {
        val adding = added.toHashSet()
        val list = order.filterNot { it in adding }.toMutableList()
        val first = (list.indexOf(playing) + 1 + keep).coerceAtMost(list.size)
        added.shuffled(random).forEach { list.add(random.nextInt(first, list.size + 1), it) }
        return HistoryShuffleOrder(list.toIntArray(), current)
    }

    /** Whether [other] plays the queue in the same order. */
    fun sameOrderAs(other: HistoryShuffleOrder) = order.contentEquals(other.order)

    companion object {
        /** A fresh random order of [count] songs with [first] (if it's one of them) at the start. */
        fun shuffled(count: Int, first: Int, current: () -> Int): HistoryShuffleOrder {
            val rest = (0 until count).filter { it != first }.shuffled()
            return HistoryShuffleOrder((if (first in 0 until count) listOf(first) + rest else rest).toIntArray(), current)
        }
    }
}

/**
 * #455: replaces the queue's item at [index] with another form of the same song (its music video, its sound again), which
 * keeps its place in the play order. Media3 replaces an item by adding the new one after it and taking the old one out,
 * and [HistoryShuffleOrder.cloneAndInsert] can't tell that from a song added there: a song already heard went to the end
 * of the shuffled order, so Previous found nothing before the playing song and only started it over.
 */
@OptIn(UnstableApi::class)
fun ExoPlayer.replaceKeepingOrder(index: Int, item: MediaItem) {
    val before = shuffleOrder as? HistoryShuffleOrder
    replaceMediaItem(index, item)
    val after = shuffleOrder as? HistoryShuffleOrder ?: return
    if (before != null && before.length == mediaItemCount && !after.sameOrderAs(before)) setShuffleOrder(before)
}

// ============================================================================ LevelMeter.kt

/**
 * 1.8.8.5 (the owner's listen of a skip-blend: "the sound level is too different between the two songs"): how loud a
 * player's sound is right now, after its normalization and before its volume, so "Blend when I skip" can bring the chosen
 * song in at the level of the song it leaves. Passes the sound through untouched; a sum of squares per buffer, nothing
 * more (light: no filters, no allocation).
 */
@UnstableApi
class LevelMeter(private val active: () -> Boolean = { true }) : BaseAudioProcessor() {
    private val level = Level()
    private var float = false
    private var channels = 2
    private var rate = 48_000
    private var pendingFloat = false
    private var pendingChannels = 2
    private var pendingRate = 48_000

    /** The level now (dBFS, RMS over about [Level.TAU_S]); NaN until enough has been heard since the last flush. Any thread. */
    val db: Float get() = level.db

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        pendingFloat = enc == C.ENCODING_PCM_FLOAT
        pendingChannels = inputAudioFormat.channelCount.coerceAtLeast(1)
        pendingRate = inputAudioFormat.sampleRate.coerceAtLeast(1)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        if (active()) {
            val step = if (float) 4 else 2
            val n = bytes / step
            var pos = inputBuffer.position()
            val end = pos + n * step
            var sum = 0.0
            if (float) {
                while (pos < end) {
                    val x = inputBuffer.getFloat(pos).toDouble()
                    if (x.isFinite()) sum += x * x
                    pos += 4
                }
            } else {
                while (pos < end) {
                    val x = inputBuffer.getShort(pos) / 32768.0
                    sum += x * x
                    pos += 2
                }
            }
            level.add(sum, n, n.toDouble() / channels / rate)
        } else if (!level.db.isNaN()) {
            level.clear()
        }
        replaceOutputBuffer(bytes).put(inputBuffer).flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        float = pendingFloat
        channels = pendingChannels
        rate = pendingRate
        level.clear()
    }

    override fun onReset() {
        float = false
        channels = 2
        rate = 48_000
        pendingFloat = false
        pendingChannels = 2
        pendingRate = 48_000
        level.clear()
    }

    /** The arithmetic, apart from Media3 (unit-tested): an exponentially weighted mean of the squares. */
    class Level {
        private var power = 0.0
        private var heardS = 0.0
        @Volatile var db = Float.NaN
            private set

        /** [sumSquares] of [samples] samples lasting [seconds]. */
        fun add(sumSquares: Double, samples: Int, seconds: Double) {
            if (samples <= 0 || seconds <= 0.0) return
            val mean = sumSquares / samples
            val keep = exp(-seconds / TAU_S)
            power = if (heardS == 0.0) mean else power * keep + mean * (1 - keep)
            heardS += seconds
            db = if (heardS < READY_S) Float.NaN else (10 * log10(power + 1e-12)).toFloat()
        }

        fun clear() { power = 0.0; heardS = 0.0; db = Float.NaN }

        companion object {
            /** How far back the level reaches (s). */
            const val TAU_S = 0.4
            /** Heard this long before it's given. */
            const val READY_S = 0.15
        }
    }
}

// ============================================================================ LiveAudio.kt

/**
 * YouTube's live manifests offer two audio renditions: HE-AAC at ~48 kbps (itag 233, `mp4a.40.5`) and AAC-LC at
 * 128 kbps (itag 234, `mp4a.40.2`), both marked default, and the player could settle on either. This drops the
 * HE-AAC one whenever the AAC-LC one is there, so live streams always play the better audio (video or not).
 */
@OptIn(UnstableApi::class)
class BestLiveAudioParserFactory(private val inner: HlsPlaylistParserFactory = DefaultHlsPlaylistParserFactory()) : HlsPlaylistParserFactory {
    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> {
        val parser = inner.createPlaylistParser()
        return ParsingLoadable.Parser { uri: Uri, input: InputStream -> bestAudio(parser.parse(uri, input)) }
    }

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?,
    ): ParsingLoadable.Parser<HlsPlaylist> = inner.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist)

    companion object {
        fun bestAudio(playlist: HlsPlaylist): HlsPlaylist {
            if (playlist !is HlsMultivariantPlaylist || playlist.audios.size < 2) return playlist
            fun lc(r: HlsMultivariantPlaylist.Rendition) =
                r.format.codecs?.contains("mp4a.40.2") == true || r.url.toString().contains("/itag/234/")
            if (playlist.audios.none(::lc)) return playlist
            val keys = buildList {
                playlist.variants.indices.forEach { add(StreamKey(HlsMultivariantPlaylist.GROUP_INDEX_VARIANT, it)) }
                playlist.audios.forEachIndexed { i, r -> if (lc(r)) add(StreamKey(HlsMultivariantPlaylist.GROUP_INDEX_AUDIO, i)) }
                playlist.subtitles.indices.forEach { add(StreamKey(HlsMultivariantPlaylist.GROUP_INDEX_SUBTITLE, it)) }
            }
            android.util.Log.i("PrismLive", "audio renditions ${playlist.audios.map { it.format.codecs }} -> AAC-LC only")
            return playlist.copy(keys)
        }
    }
}

// ============================================================================ MainThreadWatch.kt

/**
 * What kept the screen from drawing (1.7.4; GitHub #100: "stuttering everywhere", on a fast phone too). While
 * diagnostics are on (Settings → About → Diagnostics), every piece of main-thread work longer than [STALL_MS] goes into
 * the diagnostics log with what it was, and, for one still running after [FIRST_SAMPLE_MS], where the main thread was
 * at that moment (a stack sample, taken from a thread of its own). Compose's frames and effects all show up as one of
 * its own callbacks, so the sample is what names the code.
 *
 * Off, it costs nothing: Android only builds the per-message description while a [Printer] is set.
 */
object MainThreadWatch {
    @Volatile private var on = false
    @Volatile private var startedAt = 0L
    /** Bumped for every message, so the sampler knows which one it's looking at. */
    @Volatile private var message = 0L
    @Volatile private var what: String = ""
    private val samples = ArrayList<String>(4)
    private var sampler: Thread? = null

    /** Also logged to logcat (tag PrismStall) when [toLogcat], for looking at a test build without the log file. */
    @Volatile var toLogcat = false

    private val printer = Printer { s ->
        if (s.startsWith(">")) {
            what = s
            message++
            startedAt = SystemClock.uptimeMillis()
        } else {
            val took = SystemClock.uptimeMillis() - startedAt
            startedAt = 0L
            val taken = synchronized(samples) { samples.toList().also { samples.clear() } }
            if (took >= STALL_MS) report(took, what, taken)
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled == on) return
        on = enabled
        Looper.getMainLooper().setMessageLogging(if (enabled) printer else null)
        if (enabled && sampler == null) sampler = Thread(::sample, "PrismStallWatch").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1; start() }
        else if (enabled) sampler?.let { java.util.concurrent.locks.LockSupport.unpark(it) }
    }

    /** Samples the main thread's stack while a message runs long: at [FIRST_SAMPLE_MS], then every [SAMPLE_EVERY_MS] (≤ 4). */
    private fun sample() {
        val main = Looper.getMainLooper().thread
        var sampledMessage = -1L
        var taken = 0
        var nextAt = 0L
        while (true) {
            // Turned off: asleep until it's turned on again (it used to wake twice a second for nothing).
            if (!on) { java.util.concurrent.locks.LockSupport.park(this); continue }
            val start = startedAt
            val id = message
            if (start == 0L) { Thread.sleep(16); continue }
            if (id != sampledMessage) { sampledMessage = id; taken = 0; nextAt = start + FIRST_SAMPLE_MS }
            val now = SystemClock.uptimeMillis()
            if (taken < 4 && now >= nextAt) {
                val stack = runCatching { main.stackTrace }.getOrNull()
                // Still the same message? Then the sample belongs to it.
                if (stack != null && message == id && startedAt == start) {
                    synchronized(samples) { if (samples.size < 4) samples += "at ${now - start} ms: " + describe(stack) }
                    taken++
                }
                nextAt = now + SAMPLE_EVERY_MS
            }
            // Until the next sample is due (or a fresh look at the next message).
            Thread.sleep((nextAt - SystemClock.uptimeMillis()).coerceIn(4L, 16L))
        }
    }

    // A slow phone drops frames one after another while it scrolls: a few are logged in full, the rest counted, so the
    // log (which the audio's lines share, ~1.5 MB) isn't swamped.
    private var windowStart = 0L
    private var inWindow = 0
    private var skipped = 0

    private fun report(took: Long, what: String, taken: List<String>) {
        val now = SystemClock.uptimeMillis()
        if (now - windowStart > WINDOW_MS) {
            if (skipped > 0) AudioDiagnostics.log("stall", "… $skipped more over $STALL_MS ms in the ${WINDOW_MS / 1000} s before")
            windowStart = now; inWindow = 0; skipped = 0
        }
        if (++inWindow > PER_WINDOW) { skipped++; return }
        val line = "${took} ms: ${shorten(what)}" + if (taken.isEmpty()) "" else taken.joinToString("") { "\n    $it" }
        AudioDiagnostics.log("stall", line)
        if (toLogcat) Log.w(TAG, line)
    }

    /** The message without Android's framing: "Choreographer frame", or the handler and what it ran. */
    private fun shorten(s: String): String {
        val body = s.removePrefix(">>>>> Dispatching to ")
        return when {
            "Choreographer\$FrameDisplayEventReceiver" in body -> "a frame (composition, layout, drawing)"
            else -> body.replace(Regex("@[0-9a-f]+"), "").replace(Regex("\\{[0-9a-f]+\\}"), "").take(240)
        }
    }

    /**
     * A sampled stack, compact: the innermost frames (what was actually running) and then Prism's own frames below
     * them (which of Prism's code got there), at most [MAX_FRAMES] in all.
     */
    internal fun describe(stack: Array<StackTraceElement>): String {
        val inner = stack.take(INNER_FRAMES)
        val ours = stack.drop(INNER_FRAMES).filter { it.className.startsWith("com.prism.") }.take(MAX_FRAMES - INNER_FRAMES)
        return (inner + ours).joinToString(" < ") { e ->
            "${e.className.substringAfterLast('.')}.${e.methodName}" + (e.lineNumber.takeIf { it > 0 }?.let { ":$it" } ?: "")
        }
    }

    private const val TAG = "PrismStall"
    /** Two frames at 60 Hz: work this long drops at least one frame. */
    private const val STALL_MS = 32L
    private const val FIRST_SAMPLE_MS = 24L
    private const val SAMPLE_EVERY_MS = 40L
    private const val INNER_FRAMES = 5
    private const val MAX_FRAMES = 14
    private const val WINDOW_MS = 2_000L
    private const val PER_WINDOW = 5
}

// ============================================================================ MediaItems.kt

const val EXTRA_SONG = "prism.song"
const val EXTRA_VIDEO = "prism.video"
const val EXTRA_YOUTUBE_ONLY = "prism.youtube_only"
const val EXTRA_VIDEO_MAX_HEIGHT = "prism.video_max_height"

/**
 * prism://audio/<id>[?video=<videoId>&vh=<maxHeight>] – resolved to a real stream URL at load time.
 * Live streams are prism://live/<id>, resolved to their HLS manifest, which carries the picture too: their video mode
 * keeps the same URI (so switching doesn't reload the stream) and only turns the video track on.
 */
fun Song.toMediaItem(
    videoId: String? = null,
    youtubeOnly: Boolean = YouTubeVideoRegistry.isYouTubeOnly(id),
    videoMaxHeight: Int? = videoId?.let { YouTubeVideoRegistry.liveMaxHeightOf(it) },
): MediaItem {
    val uri = if (isLive) Uri.Builder().scheme("prism").authority("live").appendPath(id).build()
    else Uri.Builder().scheme("prism").authority("audio").appendPath(id).apply {
        if (videoId != null) {
            appendQueryParameter("video", videoId)
            if (videoMaxHeight != null && videoMaxHeight > 0) {
                appendQueryParameter("vh", videoMaxHeight.toString())
            }
        }
        // The listener's own upload (#101): asked for as their account from the start.
        if (isUpload) appendQueryParameter("upload", "1")
    }.build()
    val extras = Bundle().apply {
        putString(EXTRA_SONG, InnerTube.json.encodeToString(Song.serializer(), this@toMediaItem))
        if (videoId != null) putString(EXTRA_VIDEO, videoId)
        if (youtubeOnly) putBoolean(EXTRA_YOUTUBE_ONLY, true)
        if (videoMaxHeight != null && videoMaxHeight > 0) putInt(EXTRA_VIDEO_MAX_HEIGHT, videoMaxHeight)
    }
    // #328: shown as the version picked to play in its place (the item itself stays the song, for history and likes).
    val shown = com.prism.music.data.SongVersions.shownOf(this)
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .setCustomCacheKey(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(shown.title)
                .setArtist(shown.artistText)
                .setAlbumTitle(shown.album?.title)
                // The cover picked for the song or its album (#305), or a file's own (#350), through the artwork provider:
                // a car or a watch can't open Prism's files, nor Android's album art without its own permission.
                .setArtworkUri(com.prism.music.data.PlaylistCovers.artOf(this@toMediaItem).let { art ->
                    if (art != null && (art.startsWith("file:") || art.startsWith(ArtworkProvider.LOCAL_ALBUM_ART))) ArtworkProvider.contentUri(art)
                    else hiRes(art, 544)?.let(Uri::parse)
                })
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(if (isEpisode) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(extras)
                .build()
        )
        .build()
}

fun MediaItem.toSong(): Song? = mediaMetadata.extras?.getString(EXTRA_SONG)?.let {
    runCatching { InnerTube.json.decodeFromString(Song.serializer(), it) }.getOrNull()
}

val MediaItem.videoModeId: String? get() = mediaMetadata.extras?.getString(EXTRA_VIDEO)

val MediaItem.isYouTubeOnly: Boolean
    get() = mediaMetadata.extras?.getBoolean(EXTRA_YOUTUBE_ONLY, false) == true ||
        YouTubeVideoRegistry.isYouTubeOnly(mediaId)

val MediaItem.videoMaxHeightOverride: Int?
    get() = mediaMetadata.extras?.getInt(EXTRA_VIDEO_MAX_HEIGHT, 0)?.takeIf { it > 0 }

// ============================================================================ MixPreview.kt

/**
 * What the editor's Listen plays (1.8.8, Mix it yourself; plan-mix.md §4.3), as pure values: the first song from
 * [LEAD_MS] before the transition, the second from where it comes in, to [AFTER_MS] past the overlap. The volumes are
 * [TransitionSound]'s, the very function the crossfade engine plays the saved transition with, and so are the effects
 * ([scripts]).
 */
data class PreviewPlan(val fit: FittedTransition, val style: TransitionStyle, val place: MovePlace, val listener: CrossfadeCurve) {
    /** Where the first song starts playing. */
    val fromMs: Long get() = (fit.startMs - LEAD_MS).coerceAtLeast(0)
    /** Where the second song stops. */
    val untilMs: Long get() = fit.inMs + fit.lengthMs + AFTER_MS
    /** The end of the overlap, in the first song's time. */
    val overlapEndMs: Long get() = fit.startMs + fit.lengthMs

    /** Whether the second song plays with the first at [firstMs]. */
    fun secondPlays(firstMs: Long): Boolean = firstMs >= fit.startMs

    /** The (second song's, first song's) volumes with the first at [firstMs]. */
    fun volumes(firstMs: Long): Pair<Float, Float> = when {
        firstMs < fit.startMs -> 0f to 1f
        fit.cut || firstMs >= overlapEndMs -> 1f to 0f
        else -> TransitionSound.gains(style, (firstMs - fit.startMs).toFloat() / fit.lengthMs, place.pivot, listener)
    }

    /** Each song's effects (the first's, the second's). */
    val scripts: Pair<FxScript, FxScript> get() = TransitionSound.scripts(style, place)

    companion object {
        const val LEAD_MS = 6_000L
        const val AFTER_MS = 6_000L

        /** [t] between songs [fromMs] and [toMs] long; [beatMs]: the first song's beat (0: none clear). */
        fun of(t: Transition, fromMs: Long, toMs: Long?, beatMs: Double, listener: CrossfadeCurve): PreviewPlan {
            val f = Transitions.fit(t, fromMs, toMs)
            return PreviewPlan(f, t.style, TransitionSound.place(t.style, f, beatMs), listener)
        }
    }
}

/**
 * The editor's Listen: its own two small players (never the queue's), each with its own [TransitionFx], built by
 * [build] (the playback service's, with the same sources and sound as the queue's second player). Played by a loop
 * that follows the first song's position: the second starts at the saved spot, the volumes cross by [PreviewPlan].
 * [stop] (or the end) releases both. The queue's own song is the caller's to pause and bring back.
 */
@OptIn(UnstableApi::class)
class MixPreview(
    private val scope: CoroutineScope,
    private val build: (MediaItem, TransitionFx) -> ExoPlayer?,
) {
    enum class Phase { IDLE, LOADING, PLAYING }

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase

    private var first: ExoPlayer? = null
    private var second: ExoPlayer? = null
    private var job: Job? = null

    /** Plays [plan] for [from] into [to]; false when no player could be made. */
    fun play(from: MediaItem, to: MediaItem, plan: PreviewPlan): Boolean {
        stop()
        val fxA = TransitionFx()
        val fxB = TransitionFx()
        val a = build(from, fxA) ?: return false
        val b = build(to, fxB) ?: run { a.release(); return false }
        first = a; second = b
        a.volume = 1f
        a.setMediaItem(from, plan.fromMs)
        a.prepare()
        a.playWhenReady = true
        b.volume = 0f
        b.setMediaItem(to, plan.fit.inMs)
        b.prepare()
        b.playWhenReady = false
        val (sa, sb) = plan.scripts
        if (sa.ramps.isNotEmpty()) fxA.arm(sa, plan.fromMs)
        if (sb.ramps.isNotEmpty()) fxB.arm(sb, plan.fit.inMs)
        _phase.value = Phase.LOADING
        // On the main thread, where the players were made (ExoPlayer is used from its own thread only).
        job = scope.launch(kotlinx.coroutines.Dispatchers.Main) { follow(a, b, plan) }
        return true
    }

    private suspend fun follow(a: ExoPlayer, b: ExoPlayer, plan: PreviewPlan) {
        val asked = SystemClock.elapsedRealtime()
        while (currentCoroutineContext().isActive && !a.isPlaying) {
            if (SystemClock.elapsedRealtime() - asked > LOAD_LIMIT_MS || a.playerError != null || a.playbackState == Player.STATE_ENDED) { stop(); return }
            delay(30)
        }
        _phase.value = Phase.PLAYING
        var firstGone = false
        while (currentCoroutineContext().isActive) {
            if (!firstGone) {
                val pos = a.currentPosition
                if (plan.secondPlays(pos) && !b.playWhenReady) b.playWhenReady = true
                val (incoming, outgoing) = plan.volumes(pos)
                b.volume = incoming
                a.volume = outgoing
                if (pos >= plan.overlapEndMs || (plan.fit.cut && plan.secondPlays(pos)) || a.playbackState == Player.STATE_ENDED) {
                    b.playWhenReady = true
                    b.volume = 1f
                    a.release()
                    first = null
                    firstGone = true
                }
            }
            if (b.playerError != null || b.playbackState == Player.STATE_ENDED || (b.playWhenReady && b.currentPosition >= plan.untilMs)) break
            delay(STEP_MS)
        }
        stop()
    }

    /** Stops what plays, releasing both players. */
    fun stop() {
        val j = job
        job = null
        first?.let { runCatching { it.release() } }
        second?.let { runCatching { it.release() } }
        first = null
        second = null
        _phase.value = Phase.IDLE
        j?.cancel()
    }

    companion object {
        private const val STEP_MS = 20L
        /** The first song not playing this long after Listen (no network, say): nothing plays. */
        private const val LOAD_LIMIT_MS = 15_000L
    }
}

// ============================================================================ MuteWatch.kt

/**
 * Settings → Playback & sound → "Pause when muted" (#157): turning the phone's media volume all the way down pauses the
 * music, turning it back up plays on, but only when it was the mute that paused it (a pause of your own stays).
 * Android announces volume changes through its settings, which this watches while the setting is on.
 */
class MuteWatch(private val context: Context, private val player: Player, private val on: () -> Boolean) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var pausedByMute = false
    private var last = -1
    private var registered = false

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = check()
    }

    /** Starts or stops watching to match the setting. Call when settings change, on the main thread. */
    fun update() {
        val want = on()
        if (want == registered) return
        registered = want
        if (want) {
            last = volume()
            runCatching { context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer) }
        } else {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
            pausedByMute = false
        }
    }

    fun release() {
        if (registered) runCatching { context.contentResolver.unregisterContentObserver(observer) }
        registered = false
    }

    private fun volume() = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(-1)

    private fun check() {
        if (!on()) return
        val now = volume()
        if (now == last || now < 0) return
        val was = last
        last = now
        when {
            now == 0 && was > 0 && player.playWhenReady -> {
                pausedByMute = true
                player.pause()
                AudioDiagnostics.log("state", "paused: the phone's media volume went to 0")
            }
            now > 0 && was == 0 && pausedByMute -> {
                pausedByMute = false
                if (!player.playWhenReady && player.mediaItemCount > 0) {
                    player.play()
                    AudioDiagnostics.log("state", "playing on: the phone's media volume came back")
                }
            }
            // Anything else the listener did meanwhile (played or paused by hand) ends the mute's claim.
            now > 0 -> pausedByMute = false
        }
    }
}

// ============================================================================ ParametricEq.kt

/** One filter specification used to build a [Biquad] (transition and loudness filters). */
@Serializable
data class EqFilter(val type: Type, val hz: Double, val gainDb: Double, val q: Double) {
    enum class Type { PEAK, LOW_SHELF, HIGH_SHELF, LOW_PASS, HIGH_PASS }
}

/** A biquad's coefficients (normalized by a0), RBJ Audio EQ Cookbook. */
class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    /** Gain in dB at [hz] for a sample rate [rate]: for tests and drawing the curve. */
    fun responseDb(hz: Double, rate: Int): Double {
        val w = 2 * PI * hz / rate
        val cw = cos(w); val sw = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = b0 + b1 * cw + b2 * c2; val ni = -(b1 * sw + b2 * s2)
        val dr = 1 + a1 * cw + a2 * c2; val di = -(a1 * sw + a2 * s2)
        return 20 * log10(hypot(nr, ni) / hypot(dr, di))
    }

    companion object {
        /** [f] at a sample rate [rate], its gain scaled by [strength] (0..1). Null when it can't be applied there. */
        fun of(f: EqFilter, rate: Int, strength: Double = 1.0): Biquad? {
            // A band at or past the top of what this sample rate can carry can't be drawn there.
            if (f.hz >= rate * 0.49) return null
            val gain = f.gainDb * strength
            val a = 10.0.pow(gain / 40)
            val w0 = 2 * PI * f.hz / rate
            val cw = cos(w0)
            val alpha = sin(w0) / (2 * f.q)
            val (b0, b1, b2, a0, a1, a2) = when (f.type) {
                EqFilter.Type.PEAK -> listOf(1 + alpha * a, -2 * cw, 1 - alpha * a, 1 + alpha / a, -2 * cw, 1 - alpha / a)
                EqFilter.Type.LOW_SHELF -> {
                    val s = 2 * sqrt(a) * alpha
                    listOf(a * ((a + 1) - (a - 1) * cw + s), 2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) - (a - 1) * cw - s),
                        (a + 1) + (a - 1) * cw + s, -2 * ((a - 1) + (a + 1) * cw), (a + 1) + (a - 1) * cw - s)
                }
                EqFilter.Type.HIGH_SHELF -> {
                    val s = 2 * sqrt(a) * alpha
                    listOf(a * ((a + 1) + (a - 1) * cw + s), -2 * a * ((a - 1) + (a + 1) * cw), a * ((a + 1) + (a - 1) * cw - s),
                        (a + 1) - (a - 1) * cw + s, 2 * ((a - 1) - (a + 1) * cw), (a + 1) - (a - 1) * cw - s)
                }
                // Pass filters aren't scaled by strength (half a cut-off doesn't mean anything); at 0 they're left out.
                EqFilter.Type.LOW_PASS -> if (strength <= 0) return null else
                    listOf((1 - cw) / 2, 1 - cw, (1 - cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
                EqFilter.Type.HIGH_PASS -> if (strength <= 0) return null else
                    listOf((1 + cw) / 2, -(1 + cw), (1 + cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
            }
            return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        private operator fun <T> List<T>.component6() = this[5]
    }
}
