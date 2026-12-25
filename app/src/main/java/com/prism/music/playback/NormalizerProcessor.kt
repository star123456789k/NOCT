package com.prism.music.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Volume normalization inside Prism's own audio chain, so it works on every
 * output (Bluetooth included) and offline. Each song gets a gain from its
 * loudness; quiet songs are lifted as well as loud ones lowered, and a
 * zero-GC stereo-linked 5 ms lookahead true-peak soft-knee mastering limiter
 * prevents digital clipping, inter-sample peaks, and harsh distortion when
 * boosting quiet tracks.
 *
 * Also performs zero-GC real-time stereo ITU-R BS.1770 (EBU R128) K-weighted
 * integrated loudness & true-peak metering directly on unmeasured tracks so
 * tracks with missing or inaccurate YouTube loudnessDb (e.g. -0.1 dB) normalize
 * accurately even on cellular data, offline, or single-song queues.
 */
@UnstableApi
class NormalizerProcessor(
    private val skippedFrames: () -> Long = { 0L },
) : BaseAudioProcessor() {
    /** The gain gone to (audio thread). */
    private var targetGain = 1f
    /** How long a change takes (s): quick before a song's sound starts, slow once it's playing. */
    private var glideSec = 0.1f
    private var gain = 1f
    /** [appVolume] as it glides (~30 ms), apart from the song's gain, which can take seconds. */
    private var vol = 1f
    private var rate = 48_000
    private var channels = 2
    private var inputFloat = false
    private var outputFloat = false
    private var configuredFormat = AudioProcessor.AudioFormat.NOT_SET

    @Volatile var repeatMode = Player.REPEAT_MODE_OFF
    @Volatile var shuffle = false
    @Volatile private var newTimeline: Timeline? = null
    private var timeline: Timeline? = null
    private var periodFrames = -1L
    private var periodStartStreamFrame = 0L
    private var receivedFramesSinceFlush = 0L
    private var flushOffsetFrames = 0L
    private val periodTmp = Timeline.Period()
    private val windowTmp = Timeline.Window()

    fun timelineChanged(tl: Timeline) {
        newTimeline = tl
    }

    /** Zero-GC stereo-linked 5 ms lookahead true-peak soft-knee limiter. */
    internal val limiter = LookaheadLimiter()
    private var pendingPreFill = 0
    @Volatile var normalizationEnabled: Boolean = true
    private var limiterDrained: Boolean = true

    /** Zero-GC 1-LSB TPDF dither generator state for 16-bit PCM output. */
    private var ditherSeed = 0x12345678

    /**
     * Lazy real-time BS.1770 loudness meter (28.8 KB buffer) kept for standalone unit tests/compatibility;
     * stays unallocated when [RawLoudnessMeterProcessor] handles metering upstream.
     */
    private var _liveMeter: LiveLoudnessMeter? = null
    internal val hasAllocatedLiveMeter: Boolean get() = _liveMeter != null
    private fun liveMeterOrCreate(): LiveLoudnessMeter =
        _liveMeter ?: LiveLoudnessMeter().also { it.configure(rate, channels); _liveMeter = it }
    private var liveMeasureActive = false
    @Volatile private var recheckLiveMeasure = false

    private fun nextRandFloat01(): Float {
        var x = ditherSeed
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        ditherSeed = x
        return (x ushr 8).toFloat() / 16777216f
    }

    private fun nextTpdfDither(): Float = nextRandFloat01() - nextRandFloat01()

    /**
     * Re-evaluates [shouldLiveMeasure] on the audio thread for the currently playing track
     * (e.g. when the user switches loudness normalization on mid-song).
     */
    fun requestLiveMeasureRecheck() {
        recheckLiveMeasure = true
    }

    /**
     * Sets the song's gain in dB; it glides there over ~100 ms, or over [glideSec] seconds. A song already playing changes
     * slowly so mid-song adjustments are smooth and seamless. [songId]: the song it's for (null: whichever plays);
     * taken from the next sound on, while that song is the one playing.
     */
    fun setGainDb(db: Float, glideSec: Float = 0.1f, songId: String? = null) {
        val safeDb = if (db.isFinite()) db.coerceIn(-96f, 36f) else 0f
        ask = Ask(songId, 10f.pow(safeDb / 20f), glideSec.coerceAtLeast(0.01f))
    }

    /**
     * A gain asked for by [setGainDb] (any thread), for the song [songId] (null: whatever plays). The audio thread takes it
     * ([takeAsk]) only while that song's sound is what it plays.
     */
    private class Ask(val songId: String?, val gain: Float, val glideSec: Float)
    @Volatile private var ask: Ask? = null
    /** The [ask] already taken, or passed over at a song change (audio thread). */
    private var taken: Ask? = null
    /** The song (its media id) the audio now comes from, as of the last flush; null when not known. */
    private var songId: String? = null

    private fun takeAsk() {
        if (recheckLiveMeasure) {
            recheckLiveMeasure = false
            val id = songId
            if (id != null && !liveMeasureActive) {
                liveMeasureActive = shouldLiveMeasure?.invoke(id) == true
            }
        }
        val a = ask ?: return
        if (a === taken) return
        if (a.songId != null && songId != null && a.songId != songId) return
        taken = a
        targetGain = a.gain
        glideSec = a.glideSec
    }

    /**
     * D62 (1.8.5): the gain (dB) a song gets from what's known of it now, asked here on the audio thread when its sound
     * starts (null: nothing known, it plays as it is).
     */
    @Volatile var songGainDb: ((MediaItem, Timeline) -> Float?)? = null

    /** Asked on the audio thread when a song starts: whether this track should be live-measured via BS.1770. */
    @Volatile var shouldLiveMeasure: ((songId: String) -> Boolean)? = null

    /**
     * Called from the audio thread when the live BS.1770 meter reaches a measurement checkpoint
     * (~2s, ~6s, ~15s, ~35s, or song end). [isFinal] is true once enough gated audio was heard to persist.
     */
    @Volatile var onLiveLoudness: ((songId: String, lufs: Float, peakDb: Float?, isFinal: Boolean) -> Unit)? = null

    /** The song (its period) the audio now comes from, as of the last flush. */
    private var periodUid: Any? = null

    companion object {
        /**
         * Prism's own volume (GitHub #116), on top of each song's gain in every player. 1 is full.
         */
        @Volatile var appVolume = 1f

        /** The sleep timer's fade-out (1.7.8, A5), on top of [appVolume]: 1 except while it fades. */
        @Volatile var fadeVolume = 1f

        /** A slider's place (0 … 1) as a volume: squared, so the slider's middle sounds like half as loud. */
        fun volumeFor(slider: Float): Float = slider.coerceIn(0f, 1f).let { it * it }

        /**
         * The gain (dB) that brings a song measured at [lufs] to the [target] level; [peakDb]: its loudest sample (dBFS).
         *
         * Uses true-peak-safe headroom:
         * - Tracks with known [peakDb] are lifted up to `CEILING_DB - peakDb + LIMITED_DB` so only occasional brief
         *   transient tips touch the lookahead soft-knee limiter (max 2.0 dB transparent reduction, zero clipping).
         * - Tracks with unknown [peakDb] (before live BS.1770 completes) are capped at [UNKNOWN_PEAK_LIFT_DB] (+2.5 dB)
         *   so hot full-scale recordings never clip before their true peak is measured.
         */
        fun gainFor(target: Float, lufs: Float, peakDb: Float? = null): Float {
            val want = target - lufs
            if (want <= 0f) return want.coerceAtLeast(-MAX_CUT_DB)
            val room = peakDb?.let { CEILING_DB - it + LIMITED_DB } ?: UNKNOWN_PEAK_LIFT_DB
            return minOf(want, room, MAX_LIFT_DB).coerceAtLeast(0f)
        }

        /** EBU R128 / ITU-R BS.1770 true-peak ceiling (-1.0 dBTP ≈ 0.89125). */
        internal const val CEILING_DB = -1f
        /** Max transparent peak reduction budget when true peak is known (2.0 dB prevents pumping & distortion). */
        internal const val LIMITED_DB = 2f
        /** Conservative boost cap while peakDb is unknown (protects hot 0 dBFS tracks before scan finishes). */
        internal const val UNKNOWN_PEAK_LIFT_DB = 2.5f
        /** At most this much up (a very quiet recording's hiss stays down) or down. */
        private const val MAX_LIFT_DB = 20f
        private const val MAX_CUT_DB = 24f
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        val ch = inputAudioFormat.channelCount.coerceAtLeast(1)
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, ch, enc)
    }

    private fun applyActiveFormatIfChanged(): Boolean {
        val fmt = this.inputAudioFormat
        if (fmt == AudioProcessor.AudioFormat.NOT_SET || fmt == configuredFormat) return false
        configuredFormat = fmt
        rate = fmt.sampleRate.coerceAtLeast(8_000)
        channels = fmt.channelCount.coerceAtLeast(1)
        inputFloat = fmt.encoding == C.ENCODING_PCM_FLOAT
        outputFloat = inputFloat
        limiter.configure(rate, channels)
        pendingPreFill = limiter.lookaheadFrames
        _liveMeter?.configure(rate, channels)
        return true
    }

    private fun identifyPeriodMetadata(): Triple<MediaItem?, Long, Long> {
        val tl = timeline ?: return Triple(null, -1L, -1L)
        val uid = periodUid ?: return Triple(null, -1L, -1L)
        val index = tl.getIndexOfPeriod(uid)
        if (index == C.INDEX_UNSET) return Triple(null, -1L, -1L)
        val period = tl.getPeriod(index, periodTmp)
        val window = tl.getWindow(period.windowIndex, windowTmp)
        val durUs = period.durationUs
        val durFrames = if (durUs == C.TIME_UNSET) -1L else durUs * rate / 1_000_000L
        val durMs = if (durUs == C.TIME_UNSET) -1L else durUs / 1_000L
        return Triple(window.mediaItem, durFrames, durMs)
    }

    private fun advancePeriod() {
        val tl = timeline ?: return
        val uid = periodUid ?: return
        if (periodFrames <= 0L) return
        periodStartStreamFrame += periodFrames
        val index = tl.getIndexOfPeriod(uid)
        val next = if (index == C.INDEX_UNSET) {
            C.INDEX_UNSET
        } else {
            tl.getNextPeriodIndex(index, periodTmp, windowTmp, repeatMode, shuffle)
        }
        if (next == C.INDEX_UNSET) {
            periodUid = null
            periodFrames = -1L
            songId = null
            return
        }
        val prevSongId = songId
        periodUid = tl.getUidOfPeriod(next)
        val (item, durFrames, durMs) = identifyPeriodMetadata()
        periodFrames = durFrames
        val nextId = item?.mediaId?.takeIf { it.isNotEmpty() }
        if (nextId != prevSongId) {
            if (liveMeasureActive && prevSongId != null) {
                _liveMeter?.emitFinalIfReady(prevSongId, onLiveLoudness, naturalEnd = true)
            }
            liveMeasureActive = nextId != null && (shouldLiveMeasure?.invoke(nextId) == true)
            if (liveMeasureActive) {
                liveMeterOrCreate().resetForNewSong(durMs)
            } else {
                _liveMeter?.resetForNewSong(durMs)
            }
            val gainOf = songGainDb
            if (gainOf != null) {
                val rawDb = item?.let { runCatching { gainOf(it, tl) }.getOrNull() } ?: 0f
                val db = if (rawDb.isFinite()) rawDb.coerceIn(-96f, 36f) else 0f
                targetGain = 10f.pow(db / 20f)
                glideSec = 0.08f
                ask?.let { if (nextId == null || it.songId != nextId) taken = it }
            }
        }
        songId = nextId
        takeAsk()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        newTimeline?.let { tl ->
            newTimeline = null
            timeline = tl.takeIf { !it.isEmpty }
            if (periodUid != null) {
                val (_, durFrames, durMs) = identifyPeriodMetadata()
                periodFrames = durFrames
                _liveMeter?.updateSongDuration(durMs)
            }
        }
        takeAsk()
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val ch = channels.coerceAtLeast(1)
        val inBytesPerSample = if (inputFloat) 4 else 2
        val outBytesPerSample = if (outputFloat) 4 else 2
        val frames = bytes / (inBytesPerSample * ch)
        if (frames <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val t0 = if (AudioDiagnostics.enabled) System.nanoTime() else 0L
        val volTarget = (appVolume * fadeVolume).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }
        val outFrames = (frames - pendingPreFill).coerceAtLeast(0)
        val out = if (outFrames > 0) replaceOutputBuffer(outFrames * outBytesPerSample * ch) else null
        val volGlide = 1f - exp(-1f / (0.03f * rate))
        val skipped = skippedFrames()

        var remainingFrames = frames
        while (remainingFrames > 0) {
            val streamFrame = flushOffsetFrames + receivedFramesSinceFlush + skipped
            var posInPeriod = streamFrame - periodStartStreamFrame
            while (periodFrames > 0L && posInPeriod >= periodFrames) {
                advancePeriod()
                posInPeriod = streamFrame - periodStartStreamFrame
            }
            val chunkFrames = if (periodFrames > 0L) {
                minOf(remainingFrames.toLong(), (periodFrames - posInPeriod).coerceAtLeast(1L)).toInt()
            } else {
                remainingFrames
            }
            val target = targetGain
            val glide = 1f - exp(-1f / (glideSec * rate))
            val sid = songId
            val meterOn = liveMeasureActive && sid != null
            val volTargetNow = volTarget
            val passthrough = !normalizationEnabled &&
                !meterOn &&
                inputFloat == outputFloat &&
                pendingPreFill == 0 &&
                limiterDrained &&
                abs(target - 1f) <= 1e-4f &&
                abs(gain - 1f) <= 1e-4f &&
                abs(volTargetNow - 1f) <= 1e-4f &&
                abs(vol - 1f) <= 1e-4f

            if (passthrough) {
                val copyBytes = chunkFrames * inBytesPerSample * ch
                val startPos = inputBuffer.position()
                if (out != null) {
                    val prevLimit = inputBuffer.limit()
                    inputBuffer.limit(startPos + copyBytes)
                    out.put(inputBuffer)
                    inputBuffer.limit(prevLimit)
                } else {
                    inputBuffer.position(startPos + copyBytes)
                }
            } else if (ch == 2) {
                limiterDrained = false
                for (f in 0 until chunkFrames) {
                    gain += (target - gain) * glide
                    vol += (volTarget - vol) * volGlide
                    val rawL = if (inputFloat) inputBuffer.float.let { if (it.isFinite()) it else 0f } else inputBuffer.short / 32768f
                    val rawR = if (inputFloat) inputBuffer.float.let { if (it.isFinite()) it else 0f } else inputBuffer.short / 32768f
                    if (meterOn && sid != null) {
                        liveMeterOrCreate().feedStereo(rawL, rawR, sid, onLiveLoudness)
                    }
                    val totalGain = gain * vol
                    val xL = rawL * totalGain
                    val xR = rawR * totalGain
                    limiter.processStereo(xL, xR)
                    if (pendingPreFill > 0) {
                        pendingPreFill--
                    } else if (out != null) {
                        val yL = limiter.outL
                        val yR = limiter.outR
                        if (outputFloat) {
                            out.putFloat(yL)
                            out.putFloat(yR)
                        } else {
                            val ditherActive = inputFloat || abs(totalGain - 1f) > 1e-4f || limiter.isLimiting
                            val dL = if (ditherActive) nextTpdfDither() else 0f
                            val dR = if (ditherActive) nextTpdfDither() else 0f
                            out.putShort((yL * 32767f + dL).roundToInt().coerceIn(-32767, 32767).toShort())
                            out.putShort((yR * 32767f + dR).roundToInt().coerceIn(-32767, 32767).toShort())
                        }
                    }
                }
            } else {
                limiterDrained = false
                val frameIn = limiter.ensureScratch(ch)
                for (f in 0 until chunkFrames) {
                    gain += (target - gain) * glide
                    vol += (volTarget - vol) * volGlide
                    val totalGain = gain * vol
                    var rawL = 0f
                    var rawR = 0f
                    for (c in 0 until ch) {
                        val raw = if (inputFloat) inputBuffer.float.let { if (it.isFinite()) it else 0f } else inputBuffer.short / 32768f
                        if (c == 0) rawL = raw else if (c == 1) rawR = raw
                        frameIn[c] = raw * totalGain
                    }
                    if (meterOn && sid != null) {
                        val meter = liveMeterOrCreate()
                        if (ch == 1) meter.feedMono(rawL, sid, onLiveLoudness)
                        else meter.feedStereo(rawL, rawR, sid, onLiveLoudness)
                    }
                    limiter.processMulti(frameIn, ch)
                    if (pendingPreFill > 0) {
                        pendingPreFill--
                    } else if (out != null) {
                        val ditherActive = inputFloat || abs(totalGain - 1f) > 1e-4f || limiter.isLimiting
                        for (c in 0 until ch) {
                            val y = limiter.outScratch[c]
                            if (outputFloat) {
                                out.putFloat(y)
                            } else {
                                val d = if (ditherActive) nextTpdfDither() else 0f
                                out.putShort((y * 32767f + d).roundToInt().coerceIn(-32767, 32767).toShort())
                            }
                        }
                    }
                }
            }
            receivedFramesSinceFlush += chunkFrames
            remainingFrames -= chunkFrames
        }
        inputBuffer.position(inputBuffer.limit())
        out?.flip()
        if (t0 != 0L) AudioDiagnostics.processed("normalizer", t0, frames, rate)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val formatChanged = applyActiveFormatIfChanged()
        newTimeline = null
        timeline = streamMetadata.timeline.takeIf { !it.isEmpty }
        flushOffsetFrames = if (streamMetadata.positionOffsetUs == C.TIME_UNSET) 0L else streamMetadata.positionOffsetUs * rate / 1_000_000L
        receivedFramesSinceFlush = 0L
        periodStartStreamFrame = 0L
        val uid = streamMetadata.periodUid
        val prevUid = periodUid
        val prevSongId = songId
        periodUid = uid
        if (uid != null && uid != prevUid) {
            val (item, durFrames, durMs) = identifyPeriodMetadata()
            periodFrames = durFrames
            val id = item?.mediaId?.takeIf { it.isNotEmpty() }
            val gainOf = songGainDb
            if (gainOf != null && (id == null || id != songId)) {
                val rawDb = item?.let { runCatching { gainOf(it, streamMetadata.timeline) }.getOrNull() } ?: 0f
                val db = if (rawDb.isFinite()) rawDb.coerceIn(-96f, 36f) else 0f
                targetGain = 10f.pow(db / 20f)
                glideSec = 0.1f
                ask?.let { if (id == null || it.songId != id) taken = it }
            }
            if (id != prevSongId) {
                if (liveMeasureActive && prevSongId != null) {
                    _liveMeter?.emitFinalIfReady(prevSongId, onLiveLoudness, naturalEnd = drained)
                }
                liveMeasureActive = id != null && (shouldLiveMeasure?.invoke(id) == true)
                if (liveMeasureActive) {
                    liveMeterOrCreate().resetForNewSong(durMs)
                } else {
                    _liveMeter?.resetForNewSong(durMs)
                }
            } else {
                _liveMeter?.resetFiltersOnSeek()
                _liveMeter?.updateSongDuration(durMs)
            }
            songId = id
        } else {
            if (uid == null && prevUid != null) songId = null
            val (_, durFrames, durMs) = if (uid != null) identifyPeriodMetadata() else Triple(null, -1L, -1L)
            periodFrames = durFrames
            // Same period (seek within current song): keep accumulated loudness blocks, only clear transient filter state.
            _liveMeter?.resetFiltersOnSeek()
            _liveMeter?.updateSongDuration(durMs)
            val id = songId
            if (id != null && !liveMeasureActive) {
                liveMeasureActive = shouldLiveMeasure?.invoke(id) == true
                if (liveMeasureActive) liveMeterOrCreate().updateSongDuration(durMs)
            }
        }
        takeAsk()
        gain = targetGain
        if (!drained || formatChanged) {
            vol = (appVolume * fadeVolume).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }
            limiter.reset()
            limiterDrained = true
            pendingPreFill = if (normalizationEnabled) limiter.lookaheadFrames else 0
        }
        playedOut.clear()
    }

    /** The sound before the next flush was played out to its end ([onQueueEndOfStream]): what follows goes on from it. */
    private val playedOut = PlayedOut()
    private val drained get() = playedOut.goesOn()

    override fun onQueueEndOfStream() {
        playedOut.mark()
        val id = songId
        if (liveMeasureActive && id != null) {
            _liveMeter?.emitFinalIfReady(id, onLiveLoudness, naturalEnd = true)
        }
        val buffered = if (limiterDrained) 0 else (limiter.lookaheadFrames - pendingPreFill).coerceAtLeast(0)
        // Drain only the actual buffered frames cleanly (zero 5 ms silence padding on gapless transitions or short clips)
        if (buffered > 0 && channels > 0) {
            val outBytesPerSample = if (outputFloat) 4 else 2
            val out = replaceOutputBuffer(buffered * channels * outBytesPerSample)
            val ditherActive = inputFloat || abs(gain * appVolume * fadeVolume - 1f) > 1e-4f || limiter.isLimiting
            if (channels == 2) {
                for (f in 0 until pendingPreFill) {
                    limiter.processStereo(0f, 0f)
                }
                for (f in 0 until buffered) {
                    limiter.processStereo(0f, 0f)
                    if (outputFloat) {
                        out.putFloat(limiter.outL)
                        out.putFloat(limiter.outR)
                    } else {
                        val dL = if (ditherActive) nextTpdfDither() else 0f
                        val dR = if (ditherActive) nextTpdfDither() else 0f
                        out.putShort((limiter.outL * 32767f + dL).roundToInt().coerceIn(-32767, 32767).toShort())
                        out.putShort((limiter.outR * 32767f + dR).roundToInt().coerceIn(-32767, 32767).toShort())
                    }
                }
            } else {
                val zeros = limiter.ensureScratch(channels)
                for (c in 0 until channels) zeros[c] = 0f
                for (f in 0 until pendingPreFill) {
                    limiter.processMulti(zeros, channels)
                }
                for (f in 0 until buffered) {
                    limiter.processMulti(zeros, channels)
                    for (c in 0 until channels) {
                        val y = limiter.outScratch[c]
                        if (outputFloat) {
                            out.putFloat(y)
                        } else {
                            val d = if (ditherActive) nextTpdfDither() else 0f
                            out.putShort((y * 32767f + d).roundToInt().coerceIn(-32767, 32767).toShort())
                        }
                    }
                }
            }
            out.flip()
        }
        limiter.reset()
        limiterDrained = true
        pendingPreFill = if (normalizationEnabled) limiter.lookaheadFrames else 0
    }

    override fun onReset() {
        val id = songId
        if (liveMeasureActive && id != null) {
            _liveMeter?.emitFinalIfReady(id, onLiveLoudness, naturalEnd = drained)
        }
        configuredFormat = AudioProcessor.AudioFormat.NOT_SET
        limiter.reset()
        limiterDrained = true
        pendingPreFill = if (normalizationEnabled) limiter.lookaheadFrames else 0
        vol = (appVolume * fadeVolume).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }
        playedOut.clear()
        timeline = null
        newTimeline = null
        periodUid = null
        periodFrames = -1L
        periodStartStreamFrame = 0L
        receivedFramesSinceFlush = 0L
        flushOffsetFrames = 0L
        songId = null
        liveMeasureActive = false
        _liveMeter?.resetForNewSong()
    }

    /**
     * Zero-GC stereo-linked 5 ms lookahead True-Peak Soft-Knee Mastering Limiter.
     *
     * Fixes all four sources of clipping/distortion when loudness normalization boosts dB:
     * 1. **5 ms Lookahead Delay + O(1) Sliding-Window Peak Max**: Gain smoothly ramps down *before* a transient
     *    arrives, eliminating single-sample gain discontinuities (clicks & harmonic buzz).
     * 2. **4x Catmull-Rom Inter-Sample True-Peak Detection**: Catches peaks *between* discrete PCM samples so
     *    DAC oversampling reconstruction stays strictly below 0 dBFS.
     * 3. **C¹-Continuous Soft Knee (-3 dBFS → -1 dBTP) + Adaptive Dual-Stage Release**: Transparent linear pass
     *    below -3 dBFS, smooth compression near ceiling, fast recovery on brief drums (no pumping) and smooth slow
     *    release on sustained bass/choruses (no low-frequency IM distortion).
     * 4. **Smooth Rational Soft-Ceiling Safety Guard**: Asymptotically bounds extreme unexpected impulses below
     *    -0.4 dBFS (0.955) with C¹ smoothness — mathematically impossible to hard-clip or wrap 16-bit PCM.
     */
    internal class LookaheadLimiter {
        var lookaheadFrames = 240
            private set
        private var channels = 2
        private var sampleRate = 48_000

        // Interleaved delay ring buffer [lookaheadFrames * channels]
        private var delayBuf = FloatArray(240 * 2)
        private var delayPos = 0

        // O(1) monotonic sliding-window maximum deque over upcoming lookaheadFrames peaks
        private var dequeIdx = LongArray(243)
        private var dequeVal = FloatArray(243)
        private var dequeHead = 0
        private var dequeTail = 0
        private var sampleCounter = 0L

        // 4-point Catmull-Rom true-peak history per channel
        private var h1 = FloatArray(2)
        private var h2 = FloatArray(2)
        private var h3 = FloatArray(2)

        // Gain envelope state
        private var currentGain = 1f
        private var attackCoeff = 0.02f
        private var fastReleaseCoeff = 0.0005f
        private var slowReleaseCoeff = 0.0001f
        private var sustainEnv = 0f
        private var sustainAttack = 0.0007f
        private var sustainRelease = 0.0002f

        // Reusable output fields (0 GC)
        var outL = 0f
            private set
        var outR = 0f
            private set
        var outScratch = FloatArray(2)
            private set
        private var inScratch = FloatArray(2)

        val isLimiting: Boolean get() = currentGain < 0.9999f

        fun ensureScratch(ch: Int): FloatArray {
            if (inScratch.size < ch) inScratch = FloatArray(ch)
            if (outScratch.size < ch) outScratch = FloatArray(ch)
            return inScratch
        }

        fun configure(rate: Int, ch: Int) {
            sampleRate = rate.coerceAtLeast(8_000)
            channels = ch.coerceAtLeast(1)
            lookaheadFrames = (sampleRate * LOOKAHEAD_SEC).roundToInt().coerceIn(32, 512)
            val neededDelay = lookaheadFrames * channels
            if (delayBuf.size != neededDelay) delayBuf = FloatArray(neededDelay)
            val neededDeque = lookaheadFrames + 3
            if (dequeIdx.size != neededDeque) {
                dequeIdx = LongArray(neededDeque)
                dequeVal = FloatArray(neededDeque)
            }
            if (h1.size != channels) {
                h1 = FloatArray(channels)
                h2 = FloatArray(channels)
                h3 = FloatArray(channels)
            }
            if (outScratch.size < channels) outScratch = FloatArray(channels)
            if (inScratch.size < channels) inScratch = FloatArray(channels)

            // Smooth attack reaches ~99.3% target gain within the 5 ms lookahead window before transient exits
            val tauAttack = (lookaheadFrames.toFloat() / sampleRate.toFloat()) / 5.0f
            attackCoeff = 1f - exp(-1f / (tauAttack * sampleRate))
            // Program-dependent dual-stage release: 45 ms fast for isolated drums, 220 ms slow for sustained bass
            fastReleaseCoeff = 1f - exp(-1f / (0.045f * sampleRate))
            slowReleaseCoeff = 1f - exp(-1f / (0.220f * sampleRate))
            sustainAttack = 1f - exp(-1f / (0.030f * sampleRate))
            sustainRelease = 1f - exp(-1f / (0.120f * sampleRate))
            reset()
        }

        fun reset() {
            delayBuf.fill(0f)
            delayPos = 0
            dequeHead = 0
            dequeTail = 0
            sampleCounter = 0L
            h1.fill(0f)
            h2.fill(0f)
            h3.fill(0f)
            currentGain = 1f
            sustainEnv = 0f
            outL = 0f
            outR = 0f
        }

        fun processStereo(xL: Float, xR: Float) {
            val sL = if (xL.isFinite()) xL.coerceIn(-MAX_SAFE_INPUT, MAX_SAFE_INPUT) else 0f
            val sR = if (xR.isFinite()) xR.coerceIn(-MAX_SAFE_INPUT, MAX_SAFE_INPUT) else 0f
            // 1. Estimate 4x inter-sample true peak on incoming stereo frame
            val tpL = truePeakChannel(0, sL)
            val tpR = truePeakChannel(1, sR)
            val framePeak = if (tpL >= tpR) tpL else tpR

            // 2. Push incoming peak into O(1) sliding-window max deque covering next 5 ms
            val windowPeak = pushWindowMax(framePeak)

            // 3. Update smooth lookahead gain envelope
            val g = updateGainEnvelope(windowPeak)

            // 4. Read delayed stereo frame from ring buffer and write new frame
            val idx = delayPos * 2
            val dL = delayBuf[idx]
            val dR = delayBuf[idx + 1]
            delayBuf[idx] = sL
            delayBuf[idx + 1] = sR
            if (++delayPos >= lookaheadFrames) delayPos = 0

            // 5. Apply smooth gain + C¹ rational soft-ceiling safety guard
            outL = softCeiling(dL * g)
            outR = softCeiling(dR * g)
        }

        fun processMulti(frameIn: FloatArray, ch: Int) {
            var framePeak = 0f
            for (c in 0 until ch) {
                val s = frameIn[c].let { if (it.isFinite()) it.coerceIn(-MAX_SAFE_INPUT, MAX_SAFE_INPUT) else 0f }
                frameIn[c] = s
                val tp = truePeakChannel(c, s)
                if (tp > framePeak) framePeak = tp
            }
            val windowPeak = pushWindowMax(framePeak)
            val g = updateGainEnvelope(windowPeak)

            val base = delayPos * ch
            for (c in 0 until ch) {
                val delayed = delayBuf[base + c]
                delayBuf[base + c] = frameIn[c]
                outScratch[c] = softCeiling(delayed * g)
            }
            if (++delayPos >= lookaheadFrames) delayPos = 0
        }

        /** 4-point Catmull-Rom 4x oversampled inter-sample true-peak estimate (0 GC). */
        private fun truePeakChannel(ch: Int, x0: Float): Float {
            val x1 = h1[ch]
            val x2 = h2[ch]
            val x3 = h3[ch]
            h3[ch] = x2
            h2[ch] = x1
            h1[ch] = x0

            var peak = maxOf(abs(x0), abs(x1), abs(x2))
            // Skip cubic interpolation when samples are well below knee start (-6 dBFS) to save CPU
            if (peak > 0.45f) {
                val mid = abs((-x0 + 9f * x1 + 9f * x2 - x3) * 0.0625f)
                val q1 = abs(-0.0703125f * x0 + 0.8671875f * x1 + 0.2265625f * x2 - 0.0234375f * x3)
                val q3 = abs(-0.0234375f * x0 + 0.2265625f * x1 + 0.8671875f * x2 - 0.0703125f * x3)
                if (mid > peak) peak = mid
                if (q1 > peak) peak = q1
                if (q3 > peak) peak = q3
            }
            return peak
        }

        private fun pushWindowMax(peak: Float): Float {
            val cap = dequeIdx.size
            val now = sampleCounter++
            // Pop older elements from back that are <= current peak
            while (dequeTail != dequeHead) {
                val back = (dequeTail - 1 + cap) % cap
                if (dequeVal[back] <= peak) dequeTail = back else break
            }
            dequeIdx[dequeTail] = now
            dequeVal[dequeTail] = peak
            dequeTail = (dequeTail + 1) % cap

            // Evict front elements older than the buffered lookahead window
            val minIdx = now - lookaheadFrames
            while (dequeHead != dequeTail && dequeIdx[dequeHead] < minIdx) {
                dequeHead = (dequeHead + 1) % cap
            }
            return dequeVal[dequeHead]
        }

        private fun updateGainEnvelope(windowPeak: Float): Float {
            val desired = softKneeTargetGain(windowPeak)
            val reducing = desired < 0.999f
            // Track sustained limiting vs brief transient for adaptive dual-stage release
            sustainEnv += ((if (reducing) 1f else 0f) - sustainEnv) * (if (reducing) sustainAttack else sustainRelease)
            if (desired < currentGain) {
                currentGain += (desired - currentGain) * attackCoeff
            } else {
                val releaseCoeff = fastReleaseCoeff + (slowReleaseCoeff - fastReleaseCoeff) * sustainEnv
                currentGain += (desired - currentGain) * releaseCoeff
            }
            return currentGain
        }

        companion object {
            private const val LOOKAHEAD_SEC = 0.005f // 5 ms lookahead
            /** Upper bound (+60 dBFS) for sanitized float inputs so 4x Catmull-Rom interpolation never overflows to Inf/NaN. */
            private const val MAX_SAFE_INPUT = 1024f
            internal const val CEILING_LINEAR = 0.8912509f // -1.0 dBTP
            internal const val SOFT_MAX_LINEAR = 0.9549926f // -0.4 dBFS asymptotic safety ceiling
            private const val KNEE_THRESHOLD_DB = -1.0f
            private const val KNEE_WIDTH_DB = 4.0f // Smooth soft knee spanning [-3.0 dBFS .. +1.0 dBFS]
            private const val KNEE_START_LINEAR = 0.7079458f // 10^(-3 / 20)

            /**
             * C¹-continuous soft-knee limiter gain curve in dB domain:
             * - <= -3.0 dBFS: 1.0 (completely transparent)
             * - -3.0 .. +1.0 dBFS: quadratic soft transition into limiting
             * - >= +1.0 dBFS: exact -1.0 dBTP ceiling tracking
             */
            internal fun softKneeTargetGain(peak: Float): Float {
                if (!peak.isFinite() || peak <= KNEE_START_LINEAR) return 1f
                val xDb = (20.0 * log10(peak.toDouble())).toFloat()
                val lower = KNEE_THRESHOLD_DB - KNEE_WIDTH_DB * 0.5f // -3.0 dB
                val upper = KNEE_THRESHOLD_DB + KNEE_WIDTH_DB * 0.5f // +1.0 dB
                val gainDb = when {
                    xDb <= lower -> 0f
                    xDb < upper -> {
                        val over = xDb - lower
                        -(over * over) / (2f * KNEE_WIDTH_DB)
                    }
                    else -> KNEE_THRESHOLD_DB - xDb
                }
                return 10f.pow(gainDb / 20f)
            }

            /**
             * C¹-smooth hyperbolic safety ceiling: passes <= -1 dBTP linearly, smoothly compresses any
             * extreme instantaneous overshoot asymptotically toward -0.4 dBFS (zero hard clipping).
             */
            internal fun softCeiling(x: Float): Float {
                if (!x.isFinite()) return 0f
                val a = abs(x)
                if (a <= CEILING_LINEAR) return x
                val excess = a - CEILING_LINEAR
                val headroom = SOFT_MAX_LINEAR - CEILING_LINEAR
                val shaped = CEILING_LINEAR + headroom * (excess / (excess + headroom))
                return if (x >= 0f) shaped else -shaped
            }
        }
    }

    /**
     * Zero-GC real-time stereo ITU-R BS.1770-4 / EBU R128 K-weighted integrated loudness & peak meter.
     * Computes 400ms overlapping blocks (100ms hop), applies -70 LUFS absolute gate and -10 LU relative gate.
     */
    internal class LiveLoudnessMeter {
        private var sampleRate = 48_000
        private var channelCount = 2
        private var hopFrames = 4_800

        // K-weighting biquad coefficients [b0, b1, b2, a1, a2]
        private var shB0 = 1.0; private var shB1 = 0.0; private var shB2 = 0.0; private var shA1 = 0.0; private var shA2 = 0.0
        private var hpB0 = 1.0; private var hpB1 = 0.0; private var hpB2 = 0.0; private var hpA1 = 0.0; private var hpA2 = 0.0

        // Per-channel Direct Form II Transposed filter states (L and R)
        private var ls1 = 0.0; private var ls2 = 0.0; private var lp1 = 0.0; private var lp2 = 0.0
        private var rs1 = 0.0; private var rs2 = 0.0; private var rp1 = 0.0; private var rp2 = 0.0

        // 4 consecutive 100ms hops = exact 400ms BS.1770 block
        private val hopRing = DoubleArray(4)
        private var hopIdx = 0
        private var hopsFilled = 0
        private var curHopFrames = 0
        private var curHopSumSq = 0.0

        // Stored audible 400ms block mean powers (above -70 LUFS), up to 6 minutes (3600 hops)
        private val blockPowers = DoubleArray(MAX_BLOCKS)
        private var blockCount = 0
        private var audibleSum = 0.0
        private var peakLinear = 0f

        private var nextCheckpointIdx = 0
        private var lastEmittedBlocks = 0
        /** Known song duration in 100ms hop blocks, or -1 if unknown. */
        private var songDurationBlocks = -1

        fun configure(rate: Int, channels: Int) {
            sampleRate = rate.coerceAtLeast(8_000)
            channelCount = channels.coerceAtLeast(1)
            hopFrames = (sampleRate / 10).coerceAtLeast(100)
            val shelf = biquadHighShelf(sampleRate, 1681.974450955533, 3.999843853973347, 0.7071752369554196)
            shB0 = shelf[0]; shB1 = shelf[1]; shB2 = shelf[2]; shA1 = shelf[3]; shA2 = shelf[4]
            val pass = biquadHighPass(sampleRate, 38.13547087602444, 0.5003270373238773)
            hpB0 = pass[0]; hpB1 = pass[1]; hpB2 = pass[2]; hpA1 = pass[3]; hpA2 = pass[4]
            resetFiltersOnSeek()
        }

        fun resetForNewSong(durationMs: Long = -1L) {
            resetFiltersOnSeek()
            blockCount = 0
            audibleSum = 0.0
            peakLinear = 0f
            nextCheckpointIdx = 0
            lastEmittedBlocks = 0
            songDurationBlocks = if (durationMs > 0L) (durationMs / 100L).toInt().coerceAtLeast(1) else -1
        }

        fun updateSongDuration(durationMs: Long) {
            if (durationMs > 0L) {
                songDurationBlocks = (durationMs / 100L).toInt().coerceAtLeast(1)
            }
        }

        fun resetFiltersOnSeek() {
            ls1 = 0.0; ls2 = 0.0; lp1 = 0.0; lp2 = 0.0
            rs1 = 0.0; rs2 = 0.0; rp1 = 0.0; rp2 = 0.0
            hopRing[0] = 0.0; hopRing[1] = 0.0; hopRing[2] = 0.0; hopRing[3] = 0.0
            hopIdx = 0
            hopsFilled = 0
            curHopFrames = 0
            curHopSumSq = 0.0
        }

        fun feedStereo(
            l: Float,
            r: Float,
            songId: String,
            cb: ((String, Float, Float?, Boolean) -> Unit)?,
        ) {
            val sL = if (l.isFinite()) l else 0f
            val sR = if (r.isFinite()) r else 0f
            val aL = abs(sL)
            val aR = abs(sR)
            if (aL > peakLinear) peakLinear = aL
            if (aR > peakLinear) peakLinear = aR

            // Channel L K-weighting
            val xl = sL.toDouble()
            val yl1 = shB0 * xl + ls1
            ls1 = shB1 * xl - shA1 * yl1 + ls2
            ls2 = shB2 * xl - shA2 * yl1
            val yl2 = hpB0 * yl1 + lp1
            lp1 = hpB1 * yl1 - hpA1 * yl2 + lp2
            lp2 = hpB2 * yl1 - hpA2 * yl2

            // Channel R K-weighting
            val xr = sR.toDouble()
            val yr1 = shB0 * xr + rs1
            rs1 = shB1 * xr - shA1 * yr1 + rs2
            rs2 = shB2 * xr - shA2 * yr1
            val yr2 = hpB0 * yr1 + rp1
            rp1 = hpB1 * yr1 - hpA1 * yr2 + rp2
            rp2 = hpB2 * yr1 - hpA2 * yr2

            // ITU-R BS.1770 stereo channel power sum: z_L + z_R
            curHopSumSq += yl2 * yl2 + yr2 * yr2
            if (++curHopFrames >= hopFrames) {
                completeHop(songId, cb)
            }
        }

        fun feedMono(
            m: Float,
            songId: String,
            cb: ((String, Float, Float?, Boolean) -> Unit)?,
        ) {
            val s = if (m.isFinite()) m else 0f
            val a = abs(s)
            if (a > peakLinear) peakLinear = a
            val x = s.toDouble()
            val y1 = shB0 * x + ls1
            ls1 = shB1 * x - shA1 * y1 + ls2
            ls2 = shB2 * x - shA2 * y1
            val y2 = hpB0 * y1 + lp1
            lp1 = hpB1 * y1 - hpA1 * y2 + lp2
            lp2 = hpB2 * y1 - hpA2 * y2
            // Dual-mono equivalence (+3.01 dB -> 2 * y^2) matches stereo speaker playback loudness
            curHopSumSq += 2.0 * y2 * y2
            if (++curHopFrames >= hopFrames) {
                completeHop(songId, cb)
            }
        }

        private fun completeHop(
            songId: String,
            cb: ((String, Float, Float?, Boolean) -> Unit)?,
        ) {
            val meanHopPower = curHopSumSq / curHopFrames.coerceAtLeast(1)
            curHopSumSq = 0.0
            curHopFrames = 0

            hopRing[hopIdx] = meanHopPower
            hopIdx = (hopIdx + 1) and 3
            if (hopsFilled < 4) {
                hopsFilled++
                if (hopsFilled < 4) return
            }

            val blockPower = (hopRing[0] + hopRing[1] + hopRing[2] + hopRing[3]) * 0.25
            // Absolute gate: > -70 LUFS (power > 10^((-70 + 0.691) / 10) ≈ 1.172e-7)
            if (blockPower > ABSOLUTE_GATE_POWER && blockCount < MAX_BLOCKS) {
                blockPowers[blockCount++] = blockPower
                audibleSum += blockPower

                if (nextCheckpointIdx < CHECKPOINTS.size && blockCount >= CHECKPOINTS[nextCheckpointIdx]) {
                    val isFinal = isFinalCoverage(blockCount, songDurationBlocks, naturalEnd = false)
                    nextCheckpointIdx++
                    computeGatedLufs()?.let { lufs ->
                        lastEmittedBlocks = blockCount
                        cb?.invoke(songId, lufs, currentPeakDb(), isFinal)
                    }
                }
            }
        }

        fun emitFinalIfReady(
            songId: String,
            cb: ((String, Float, Float?, Boolean) -> Unit)?,
            naturalEnd: Boolean = true,
        ) {
            if (blockCount < FINAL_MIN_BLOCKS || blockCount <= lastEmittedBlocks + 10) return
            if (!isFinalCoverage(blockCount, songDurationBlocks, naturalEnd)) return
            computeGatedLufs()?.let { lufs ->
                lastEmittedBlocks = blockCount
                cb?.invoke(songId, lufs, currentPeakDb(), true)
            }
        }

        internal fun computeGatedLufs(): Float? {
            if (blockCount == 0 || audibleSum <= 0.0) return null
            val ungatedMean = audibleSum / blockCount
            // Relative gate: -10 LU below ungated mean (factor 0.1 in linear power)
            val relativeThreshold = ungatedMean * 0.1
            var gatedSum = 0.0
            var gatedCount = 0
            for (i in 0 until blockCount) {
                val p = blockPowers[i]
                if (p > relativeThreshold) {
                    gatedSum += p
                    gatedCount++
                }
            }
            val finalPower = if (gatedCount > 0) gatedSum / gatedCount else ungatedMean
            if (finalPower <= 0.0) return null
            val lufs = (-0.691 + 10.0 * log10(finalPower)).toFloat()
            return lufs.coerceIn(-45f, -1f)
        }

        private fun currentPeakDb(): Float? =
            peakLinear.takeIf { it > 1e-5f }?.let { (20.0 * log10(it.toDouble())).toFloat().coerceIn(-60f, 0f) }

        companion object {
            private const val MAX_BLOCKS = 3600 // 6 minutes of 100ms hops
            private const val ABSOLUTE_GATE_POWER = 1.1724653e-7 // -70 LUFS
            // Progressive checkpoints (in 100ms audible blocks): ~2.0s, ~6.0s, ~15.0s, ~35.0s, ~60.0s
            private val CHECKPOINTS = intArrayOf(20, 60, 150, 350, 600)
            /** Persist mid-song only after >=60s of audible gated audio (avoids locking in quiet 15s intros). */
            internal const val PERSIST_MIN_BLOCKS = 600
            /** Minimum audible blocks before short tracks can persist on natural completion. */
            internal const val FINAL_MIN_BLOCKS = 80
            /** Minimum audible blocks when track duration is unknown and stream naturally ends. */
            internal const val UNKNOWN_DUR_NATURAL_END_BLOCKS = 300

            internal fun isFinalCoverage(blocks: Int, durationBlocks: Int, naturalEnd: Boolean): Boolean {
                if (blocks >= PERSIST_MIN_BLOCKS) return true
                if (durationBlocks > 0 && blocks >= FINAL_MIN_BLOCKS) {
                    val requiredPct = if (naturalEnd) 50L else 60L
                    return blocks.toLong() * 100L >= durationBlocks.toLong() * requiredPct
                }
                if (durationBlocks <= 0 && naturalEnd) {
                    return blocks >= UNKNOWN_DUR_NATURAL_END_BLOCKS
                }
                return false
            }

            private fun biquadHighShelf(rate: Int, fc: Double, gainDb: Double, q: Double): DoubleArray {
                val a = 10.0.pow(gainDb / 40.0)
                val w = 2.0 * PI * fc / rate
                val cw = cos(w)
                val alpha = sin(w) / (2.0 * q)
                val sa = 2.0 * sqrt(a) * alpha
                val b0 = a * ((a + 1.0) + (a - 1.0) * cw + sa)
                val b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cw)
                val b2 = a * ((a + 1.0) + (a - 1.0) * cw - sa)
                val a0 = (a + 1.0) - (a - 1.0) * cw + sa
                val a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cw)
                val a2 = (a + 1.0) - (a - 1.0) * cw - sa
                return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
            }

            private fun biquadHighPass(rate: Int, fc: Double, q: Double): DoubleArray {
                val w = 2.0 * PI * fc / rate
                val cw = cos(w)
                val alpha = sin(w) / (2.0 * q)
                val a0 = 1.0 + alpha
                return doubleArrayOf((1.0 + cw) / 2.0 / a0, -(1.0 + cw) / a0, (1.0 + cw) / 2.0 / a0, -2.0 * cw / a0, (1.0 - alpha) / a0)
            }
        }
    }
}

/**
 * Zero-latency pass-through ITU-R BS.1770 / EBU R128 integrated loudness & peak tap placed
 * at the very front of the audio chain so raw decoded PCM is measured accurately.
 */
@UnstableApi
class RawLoudnessMeterProcessor : BaseAudioProcessor() {
    private val meter = NormalizerProcessor.LiveLoudnessMeter()
    private var rate = 48_000
    private var channels = 2
    private var float = false
    private var configuredFormat = AudioProcessor.AudioFormat.NOT_SET
    @Volatile var repeatMode = Player.REPEAT_MODE_OFF
    @Volatile var shuffle = false
    @Volatile private var newTimeline: Timeline? = null
    private var timeline: Timeline? = null
    private var periodUid: Any? = null
    private var periodFrames = -1L
    private var position = 0L
    private var songId: String? = null
    private var active = false
    @Volatile private var recheck = false
    private val periodTmp = Timeline.Period()
    private val windowTmp = Timeline.Window()

    @Volatile var shouldLiveMeasure: ((songId: String) -> Boolean)? = null
    @Volatile var onLiveLoudness: ((songId: String, lufs: Float, peakDb: Float?, isFinal: Boolean) -> Unit)? = null

    fun timelineChanged(tl: Timeline) {
        newTimeline = tl
    }

    fun requestLiveMeasureRecheck() {
        recheck = true
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    private fun applyActiveFormatIfChanged() {
        val fmt = this.inputAudioFormat
        if (fmt == AudioProcessor.AudioFormat.NOT_SET || fmt == configuredFormat) return
        configuredFormat = fmt
        rate = fmt.sampleRate.coerceAtLeast(8_000)
        channels = fmt.channelCount.coerceAtLeast(1)
        float = fmt.encoding == C.ENCODING_PCM_FLOAT
        meter.configure(rate, channels)
    }

    private fun identifyPeriod(): Triple<String?, Long, Long> {
        val tl = timeline ?: return Triple(null, -1L, -1L)
        val uid = periodUid ?: return Triple(null, -1L, -1L)
        val index = tl.getIndexOfPeriod(uid)
        if (index == C.INDEX_UNSET) return Triple(null, -1L, -1L)
        val period = tl.getPeriod(index, periodTmp)
        val window = tl.getWindow(period.windowIndex, windowTmp)
        val id = window.mediaItem.mediaId.takeIf { it.isNotEmpty() }
        val durUs = period.durationUs
        val durFrames = if (durUs == C.TIME_UNSET) -1L else durUs * rate / 1_000_000L
        val durMs = if (durUs == C.TIME_UNSET) -1L else durUs / 1_000L
        return Triple(id, durFrames, durMs)
    }

    private fun advancePeriod() {
        val tl = timeline ?: return
        val uid = periodUid ?: return
        if (periodFrames <= 0L) return
        position -= periodFrames
        val index = tl.getIndexOfPeriod(uid)
        val next = if (index == C.INDEX_UNSET) {
            C.INDEX_UNSET
        } else {
            tl.getNextPeriodIndex(index, periodTmp, windowTmp, repeatMode, shuffle)
        }
        val prevId = songId
        if (next == C.INDEX_UNSET) {
            if (active && prevId != null) meter.emitFinalIfReady(prevId, onLiveLoudness, naturalEnd = true)
            periodUid = null
            periodFrames = -1L
            songId = null
            active = false
            return
        }
        periodUid = tl.getUidOfPeriod(next)
        val (nextId, durFrames, durMs) = identifyPeriod()
        periodFrames = durFrames
        if (nextId != prevId) {
            if (active && prevId != null) meter.emitFinalIfReady(prevId, onLiveLoudness, naturalEnd = true)
            meter.resetForNewSong(durMs)
            active = nextId != null && (shouldLiveMeasure?.invoke(nextId) == true)
        } else {
            meter.resetFiltersOnSeek()
            meter.updateSongDuration(durMs)
        }
        songId = nextId
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        newTimeline?.let { tl ->
            newTimeline = null
            timeline = tl.takeIf { !it.isEmpty }
            if (periodUid != null) {
                val (_, durFrames, durMs) = identifyPeriod()
                periodFrames = durFrames
                meter.updateSongDuration(durMs)
            }
        }
        if (recheck) {
            recheck = false
            val id = songId
            if (id != null && !active) {
                active = shouldLiveMeasure?.invoke(id) == true
            }
        }
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val ch = channels.coerceAtLeast(1)
        val bytesPerSample = if (float) 4 else 2
        val frameBytes = bytesPerSample * ch
        val totalFrames = bytes / frameBytes
        if (totalFrames > 0) {
            val startPos = inputBuffer.position()
            var byteOffset = startPos
            var remainingFrames = totalFrames
            while (remainingFrames > 0) {
                while (periodFrames > 0L && position >= periodFrames) {
                    advancePeriod()
                }
                val chunkFrames = if (periodFrames > 0L) {
                    minOf(remainingFrames.toLong(), (periodFrames - position).coerceAtLeast(1L)).toInt()
                } else {
                    remainingFrames
                }
                val id = songId
                if (active && id != null) {
                    inputBuffer.position(byteOffset)
                    if (ch == 2) {
                        for (f in 0 until chunkFrames) {
                            val l = if (float) inputBuffer.float else inputBuffer.short / 32768f
                            val r = if (float) inputBuffer.float else inputBuffer.short / 32768f
                            meter.feedStereo(l, r, id, onLiveLoudness)
                        }
                    } else {
                        for (f in 0 until chunkFrames) {
                            var l = 0f
                            var r = 0f
                            for (c in 0 until ch) {
                                val s = if (float) inputBuffer.float else inputBuffer.short / 32768f
                                if (c == 0) l = s else if (c == 1) r = s
                            }
                            if (ch == 1) meter.feedMono(l, id, onLiveLoudness)
                            else meter.feedStereo(l, r, id, onLiveLoudness)
                        }
                    }
                }
                byteOffset += chunkFrames * frameBytes
                position += chunkFrames
                remainingFrames -= chunkFrames
            }
            inputBuffer.position(startPos)
        }
        replaceOutputBuffer(bytes).put(inputBuffer).flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        applyActiveFormatIfChanged()
        newTimeline = null
        timeline = streamMetadata.timeline.takeIf { !it.isEmpty }
        position = if (streamMetadata.positionOffsetUs == C.TIME_UNSET) 0L else streamMetadata.positionOffsetUs * rate / 1_000_000L
        val uid = streamMetadata.periodUid
        val prevUid = periodUid
        val prevId = songId
        periodUid = uid
        if (uid != null && uid != prevUid) {
            val (id, durFrames, durMs) = identifyPeriod()
            periodFrames = durFrames
            if (id != prevId) {
                if (active && prevId != null) meter.emitFinalIfReady(prevId, onLiveLoudness, naturalEnd = false)
                meter.resetForNewSong(durMs)
                active = id != null && (shouldLiveMeasure?.invoke(id) == true)
            } else {
                meter.resetFiltersOnSeek()
                meter.updateSongDuration(durMs)
            }
            songId = id
        } else if (uid == null && prevUid != null) {
            if (active && prevId != null) meter.emitFinalIfReady(prevId, onLiveLoudness, naturalEnd = false)
            periodFrames = -1L
            songId = null
            active = false
            meter.resetForNewSong()
        } else {
            val (_, durFrames, durMs) = if (uid != null) identifyPeriod() else Triple(null, -1L, -1L)
            periodFrames = durFrames
            meter.resetFiltersOnSeek()
            meter.updateSongDuration(durMs)
            val id = songId
            if (id != null && !active) {
                active = shouldLiveMeasure?.invoke(id) == true
            }
        }
        recheck = false
    }

    internal fun setSongForTest(id: String, durationMs: Long = -1L) {
        songId = id
        meter.resetForNewSong(durationMs)
        active = shouldLiveMeasure?.invoke(id) == true
    }

    override fun onQueueEndOfStream() {
        val id = songId
        if (active && id != null) meter.emitFinalIfReady(id, onLiveLoudness, naturalEnd = true)
    }

    override fun onReset() {
        val id = songId
        if (active && id != null) meter.emitFinalIfReady(id, onLiveLoudness, naturalEnd = false)
        configuredFormat = AudioProcessor.AudioFormat.NOT_SET
        timeline = null
        newTimeline = null
        periodUid = null
        periodFrames = -1L
        position = 0L
        songId = null
        active = false
        recheck = false
        meter.resetForNewSong()
    }
}

/**
 * Pure decision policy for whether a normalization gain update should be sent to [NormalizerProcessor]
 * and what glide duration to use:
 * - Explicit user setting toggles and track changes (`force = true, immediate = true`) ALWAYS apply immediately,
 *   even when `|target - current| < minMidSongChangeDb` or the player is past 400 ms (e.g. crossfade entry).
 * - Automatic mid-song arrivals (`force = false`) suppress sub-0.5 dB jitter and glide smoothly over 2 seconds.
 */
internal object NormalizationApplyPolicy {
    data class Decision(val shouldApply: Boolean, val glideSec: Float)

    fun decide(
        underWay: Boolean,
        currentGainDb: Float,
        targetGainDb: Float,
        force: Boolean,
        immediate: Boolean,
        minMidSongChangeDb: Float = 0.5f,
    ): Decision {
        val shouldApply = force || !underWay || abs(targetGainDb - currentGainDb) >= minMidSongChangeDb
        val glideSec = if (immediate || !underWay) 0.1f else 2f
        return Decision(shouldApply, glideSec)
    }
}
