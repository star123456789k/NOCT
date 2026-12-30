package com.prism.music

import androidx.media3.common.AdPlaybackState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import com.prism.music.playback.FxParam
import com.prism.music.playback.FxRamp
import com.prism.music.playback.FxScript
import com.prism.music.playback.LevelMeter
import com.prism.music.playback.NormalizerProcessor
import com.prism.music.playback.RawLoudnessMeterProcessor
import com.prism.music.playback.ReactiveAudioFrame
import com.prism.music.playback.ReactiveAudioProcessor
import com.prism.music.playback.ReactiveSpectralAnalyzer
import com.prism.music.playback.ShiftProcessor
import com.prism.music.playback.TimestampedFftRingBuffer
import com.prism.music.playback.TransitionFx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class AudioPipelineComprehensiveTest {

    private fun singleSongTimeline(id: String, durUs: Long): Timeline = object : Timeline() {
        override fun getWindowCount(): Int = 1
        override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
            window.set(
                id,
                MediaItem.Builder().setMediaId(id).build(),
                null,
                C.TIME_UNSET,
                C.TIME_UNSET,
                C.TIME_UNSET,
                true,
                false,
                null,
                0L,
                durUs,
                0,
                0,
                0L,
            )
            return window
        }

        override fun getPeriodCount(): Int = 1
        override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period {
            period.set(
                if (setIds) id else null,
                if (setIds) "uid-$id" else null,
                0,
                durUs,
                0L,
                AdPlaybackState.NONE,
                false,
            )
            return period
        }

        override fun getIndexOfPeriod(uid: Any): Int = if (uid == "uid-$id") 0 else C.INDEX_UNSET
        override fun getUidOfPeriod(periodIndex: Int): Any = "uid-$id"
    }

    private fun pcm16Sine(
        frames: Int,
        channels: Int,
        rate: Int,
        freqHz: Double = 1000.0,
        amp: Double = 0.5,
        phaseOffset: Int = 0,
    ): ByteBuffer {
        val buf = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val base = sin(2.0 * PI * freqHz * (i + phaseOffset) / rate)
            for (c in 0 until channels) {
                val chScale = if (c == 0) amp else amp * 0.85
                val s = (chScale * 32767.0 * base).roundToInt().coerceIn(-32768, 32767).toShort()
                buf.putShort(s)
            }
        }
        buf.flip()
        return buf
    }

    private fun pcmFloatSine(
        frames: Int,
        channels: Int,
        rate: Int,
        freqHz: Double = 1000.0,
        amp: Float = 0.5f,
        phaseOffset: Int = 0,
    ): ByteBuffer {
        val buf = ByteBuffer.allocate(frames * channels * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val v = (amp * sin(2.0 * PI * freqHz * (i + phaseOffset) / rate)).toFloat()
            for (c in 0 until channels) buf.putFloat(v)
        }
        buf.flip()
        return buf
    }

    private fun runChain(
        processors: List<AudioProcessor>,
        inFormat: AudioProcessor.AudioFormat,
        chunks: List<ByteBuffer>,
        metadata: AudioProcessor.StreamMetadata = AudioProcessor.StreamMetadata.Builder().build(),
    ): Pair<AudioProcessor.AudioFormat, ByteArray> {
        val active = mutableListOf<AudioProcessor>()
        var fmt = inFormat
        for (p in processors) {
            val outFmt = p.configure(fmt)
            if (outFmt != AudioProcessor.AudioFormat.NOT_SET) {
                active += p
                fmt = outFmt
            }
        }
        active.forEach { it.flush(metadata) }

        val collected = java.io.ByteArrayOutputStream()

        fun pumpFrom(startIdx: Int, input: ByteBuffer) {
            if (startIdx >= active.size) {
                val bytes = ByteArray(input.remaining())
                input.get(bytes)
                collected.write(bytes)
                return
            }
            val p = active[startIdx]
            p.queueInput(input)
            while (true) {
                val out = p.getOutput()
                if (!out.hasRemaining()) break
                pumpFrom(startIdx + 1, out)
            }
        }

        fun drainEosFrom(startIdx: Int) {
            if (startIdx >= active.size) return
            val p = active[startIdx]
            p.queueEndOfStream()
            while (true) {
                val out = p.getOutput()
                if (!out.hasRemaining()) break
                pumpFrom(startIdx + 1, out)
            }
            drainEosFrom(startIdx + 1)
        }

        for (c in chunks) pumpFrom(0, c)
        drainEosFrom(0)
        return fmt to collected.toByteArray()
    }

    // -------------------------------------------------------------------------
    // 1. End-to-End Main Pipeline across Sample Rates & Channel Configurations
    // -------------------------------------------------------------------------

    @Test
    fun fullMainAudioChain_endToEnd_conservesFramesAndPreventsClippingAcrossFormats() {
        val configs = listOf(
            Triple(44_100, 2, 12_000), // CD stereo
            Triple(48_000, 2, 12_000), // Standard stereo
            Triple(96_000, 2, 19_200), // Hi-Res stereo
            Triple(48_000, 1, 9_600),  // Mono
            Triple(48_000, 6, 9_600),  // 5.1 surround
        )

        for ((rate, channels, totalFrames) in configs) {
            val rawMeter = RawLoudnessMeterProcessor()
            val fx = TransitionFx()
            val normalizer = NormalizerProcessor().apply {
                setGainDb(6f, glideSec = 0.01f)
            }
            val level = LevelMeter(active = { true })
            val reactive = ReactiveAudioProcessor()

            val chain = listOf(rawMeter, fx, normalizer, level, reactive)
            val chunkFrames = totalFrames / 4
            val chunks = List(4) { i ->
                pcm16Sine(chunkFrames, channels, rate, freqHz = 880.0, amp = 0.7, phaseOffset = i * chunkFrames)
            }

            val (outFmt, bytes) = runChain(
                processors = chain,
                inFormat = AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT),
                chunks = chunks,
            )

            assertEquals("Output must stay native 16-bit PCM at ${rate}Hz/${channels}ch", C.ENCODING_PCM_16BIT, outFmt.encoding)
            assertEquals(rate, outFmt.sampleRate)
            assertEquals(channels, outFmt.channelCount)

            val expectedBytes = totalFrames * channels * 2
            assertEquals("Exact frame conservation required at ${rate}Hz/${channels}ch", expectedBytes, bytes.size)

            val sb = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asShortBuffer()
            var peak = 0
            var hardClips = 0
            for (i in 0 until sb.limit()) {
                val a = abs(sb.get(i).toInt())
                if (a > peak) peak = a
                if (a >= 32_767) hardClips++
            }
            assertTrue("Output must contain audible audio at ${rate}Hz/${channels}ch (peak=$peak)", peak > 8_000)
            assertEquals("Limiter must prevent full-scale hard clipping under heavy boost at ${rate}Hz/${channels}ch", 0, hardClips)
            assertFalse("LevelMeter should report valid dBFS at ${rate}Hz/${channels}ch", level.db.isNaN())
            assertTrue("LevelMeter dBFS must be finite at ${rate}Hz/${channels}ch", level.db.isFinite())
        }
    }

    // -------------------------------------------------------------------------
    // 2. TransitionFx: 44.1 kHz Low-Pass Neutral Recovery & NaN Resilience
    // -------------------------------------------------------------------------

    @Test
    fun transitionFx_44100Hz_lowPassSweepBackToNeutralFullyRecoversHighFrequencies() {
        val rate = 44_100
        val fx = TransitionFx()
        fx.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
        fx.flush(AudioProcessor.StreamMetadata.Builder().build())

        // Sweep low-pass from 22kHz -> 600Hz (0..50ms), hold until 150ms, sweep back to 22kHz (150..200ms)
        val script = FxScript(
            ramps = listOf(
                FxRamp(FxParam.LOW_PASS_HZ, atMs = 0.0, overMs = 50.0, to = 600f),
                FxRamp(FxParam.LOW_PASS_HZ, atMs = 150.0, overMs = 50.0, to = FxParam.LOW_PASS_HZ.neutral),
            ),
        )
        fx.arm(script, anchorMs = 0L)

        // Feed 400 ms of 10 kHz sine wave (0.5 amplitude) in 20 ms buffers
        val blockFrames = rate / 50 // 882 frames = 20 ms
        val peaksPerBlock = mutableListOf<Float>()
        for (b in 0 until 20) {
            val inBuf = pcmFloatSine(blockFrames, 2, rate, freqHz = 10_000.0, amp = 0.5f, phaseOffset = b * blockFrames)
            fx.queueInput(inBuf)
            val out = fx.getOutput()
            var peak = 0f
            while (out.remaining() >= 4) {
                val v = out.float
                assertTrue("TransitionFx output must remain finite", v.isFinite())
                val a = abs(v)
                if (a > peak) peak = a
            }
            peaksPerBlock += peak
        }

        // Around 100..140 ms (blocks 5..6), low-pass at 600 Hz must heavily attenuate 10 kHz tone
        val muffledPeak = peaksPerBlock[5]
        assertTrue("10 kHz tone must be strongly attenuated at 600 Hz LP (got $muffledPeak)", muffledPeak < 0.05f)

        // Around 260..360 ms (blocks 13..18), LP must be cleanly bypassed at 44.1 kHz (not stuck muffled!)
        val recoveredPeak = peaksPerBlock[15]
        assertTrue(
            "10 kHz tone at 44.1 kHz must recover full amplitude (~0.5) when LP returns to 22 kHz neutral (got $recoveredPeak)",
            recoveredPeak > 0.45f,
        )
        assertFalse("Script ending neutral should automatically finish and disengage", fx.running)
    }

    @Test
    fun transitionFx_echoAndNonFiniteInputsNeverCrashOrPoisonState() {
        val rate = 48_000
        val fx = TransitionFx()
        fx.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
        fx.flush(AudioProcessor.StreamMetadata.Builder().build())

        val script = FxScript(
            ramps = listOf(
                FxRamp(FxParam.HIGH_PASS_HZ, 0.0, 20.0, 400f),
                FxRamp(FxParam.BASS_DB, 0.0, 20.0, -12f),
                FxRamp(FxParam.ECHO_SEND, 0.0, 10.0, 0.6f),
                FxRamp(FxParam.ECHO_FEEDBACK, 0.0, 10.0, 0.5f),
            ),
            echoMs = 100.0,
        )
        fx.arm(script, anchorMs = 0L)

        // Inject NaN, +Infinity, -Infinity followed by clean sine wave
        val poisoned = ByteBuffer.allocate(2400 * 8).order(ByteOrder.nativeOrder())
        poisoned.putFloat(Float.NaN); poisoned.putFloat(Float.POSITIVE_INFINITY)
        poisoned.putFloat(Float.NEGATIVE_INFINITY); poisoned.putFloat(Float.NaN)
        for (i in 2 until 2400) {
            val v = (0.4f * sin(2.0 * PI * 1000.0 * i / rate)).toFloat()
            poisoned.putFloat(v); poisoned.putFloat(v)
        }
        poisoned.flip()

        fx.queueInput(poisoned)
        val out = fx.getOutput()
        assertEquals(2400 * 8, out.remaining())
        var finiteCount = 0
        var tailPeak = 0f
        var idx = 0
        while (out.remaining() >= 4) {
            val v = out.float
            assertTrue("All TransitionFx samples must be finite after NaN input", v.isFinite())
            finiteCount++
            if (idx > 2000) tailPeak = maxOf(tailPeak, abs(v))
            idx++
        }
        assertEquals(4800, finiteCount)
        assertTrue("Clean signal must survive after NaN sanitization (tailPeak=$tailPeak)", tailPeak > 0.1f)
    }

    // -------------------------------------------------------------------------
    // 3. NormalizerProcessor: Volume Snap, Same-Format Reconfigure, NaN Safety, Stale SongId
    // -------------------------------------------------------------------------

    @Test
    fun normalizerProcessor_lowAppAndFadeVolumeHasNoInitialLoudBurstOnFlush() {
        val prevAppVol = NormalizerProcessor.appVolume
        val prevFadeVol = NormalizerProcessor.fadeVolume
        try {
            NormalizerProcessor.appVolume = 0.05f
            NormalizerProcessor.fadeVolume = 0.5f // combined = 0.025x

            val norm = NormalizerProcessor()
            norm.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            norm.flush(AudioProcessor.StreamMetadata.Builder().build())

            // Feed 40 ms of full-scale sine wave
            val frames = 1920
            val inBuf = pcm16Sine(frames, 2, 48_000, freqHz = 1000.0, amp = 0.9)
            val outShorts = mutableListOf<Short>()
            fun drain() {
                while (true) {
                    val b = norm.getOutput()
                    if (!b.hasRemaining()) break
                    while (b.remaining() >= 2) outShorts += b.short
                }
            }
            norm.queueInput(inBuf)
            drain()
            norm.queueEndOfStream()
            drain()
            assertEquals(frames * 2, outShorts.size)

            // Expected peak = 0.9 * 0.025 * 32767 ≈ 737. Without vol snap on flush, initial samples burst up to ~29,000!
            val maxPeak = outShorts.maxOf { abs(it.toInt()) }
            assertTrue(
                "No initial loud burst allowed when appVolume*fadeVolume is low (maxPeak=$maxPeak, expected < 1200)",
                maxPeak < 1200,
            )
        } finally {
            NormalizerProcessor.appVolume = prevAppVol
            NormalizerProcessor.fadeVolume = prevFadeVol
        }
    }

    @Test
    fun normalizerProcessor_sameFormatConfigurePreservesLimiterLookaheadFrames() {
        val rate = 48_000
        val fmt = AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT)
        val norm = NormalizerProcessor()
        norm.configure(fmt)
        norm.flush(AudioProcessor.StreamMetadata.Builder().build())

        val firstFrames = 2400
        val secondFrames = 2400
        val outShorts = mutableListOf<Short>()

        fun drain() {
            while (true) {
                val b = norm.getOutput()
                if (!b.hasRemaining()) break
                while (b.remaining() >= 2) outShorts += b.short
            }
        }

        norm.queueInput(pcm16Sine(firstFrames, 2, rate, amp = 0.5))
        drain()

        // Reconfigure with identical format mid-stream (must NOT wipe limiter delay buffer!)
        val reFmt = norm.configure(fmt)
        assertEquals(C.ENCODING_PCM_16BIT, reFmt.encoding)

        norm.queueInput(pcm16Sine(secondFrames, 2, rate, amp = 0.5, phaseOffset = firstFrames))
        drain()
        norm.queueEndOfStream()
        drain()

        assertEquals(
            "Same-format configure() must preserve lookahead buffer and conserve every frame",
            (firstFrames + secondFrames) * 2,
            outShorts.size,
        )
    }

    @Test
    fun normalizerProcessor_sanitizesNonFiniteFloatInputAndExtremeSetGainDb() {
        val rate = 48_000
        val norm = NormalizerProcessor()
        norm.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
        norm.flush(AudioProcessor.StreamMetadata.Builder().build())

        // Extreme / NaN gain values must be safely clamped and never crash
        norm.setGainDb(Float.NaN, glideSec = 0.01f)
        norm.setGainDb(Float.POSITIVE_INFINITY, glideSec = 0.01f)
        norm.setGainDb(0f, glideSec = 0.01f)

        // 300 ms so the 45 ms fast limiter release fully recovers after the Float.MAX_VALUE transient
        val frames = 14_400
        val buf = ByteBuffer.allocate(frames * 8).order(ByteOrder.nativeOrder())
        // First 4 frames have NaN / +/-Infinity / extreme +/-Float.MAX_VALUE
        buf.putFloat(Float.NaN); buf.putFloat(Float.POSITIVE_INFINITY)
        buf.putFloat(Float.NEGATIVE_INFINITY); buf.putFloat(Float.NaN)
        buf.putFloat(Float.MAX_VALUE); buf.putFloat(-Float.MAX_VALUE)
        buf.putFloat(Float.NaN); buf.putFloat(0f)
        for (i in 4 until frames) {
            val v = (0.4f * sin(2.0 * PI * 1000.0 * i / rate)).toFloat()
            buf.putFloat(v); buf.putFloat(v)
        }
        buf.flip()

        val outFloats = mutableListOf<Float>()
        fun drain() {
            while (true) {
                val b = norm.getOutput()
                if (!b.hasRemaining()) break
                while (b.remaining() >= 4) outFloats += b.float
            }
        }
        norm.queueInput(buf)
        drain()
        norm.queueEndOfStream()
        drain()
        assertEquals(frames * 2, outFloats.size)
        assertTrue("All float output samples must remain finite", outFloats.all { it.isFinite() })

        // Tail must recover cleanly to ~0.4
        val tailPeak = outFloats.subList(outFloats.size - 1000, outFloats.size).maxOf { abs(it) }
        assertTrue("Normalizer must cleanly recover after NaN/Inf/MAX_VALUE samples (tailPeak=$tailPeak)", tailPeak in 0.36f..0.44f)
    }

    @Test
    fun normalizerAndRawMeter_clearStaleSongIdOnUnidentifiedFlush() {
        val rate = 48_000
        val timeline = singleSongTimeline("song-1", 5_000_000L)

        // NormalizerProcessor: after flush(periodUid=null), a setGainDb for "song-1" shouldn't stay gated to old id,
        // and a setGainDb for "song-2" must be accepted when songId is null.
        val norm = NormalizerProcessor()
        norm.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
        norm.flush(
            AudioProcessor.StreamMetadata.Builder()
                .setTimeline(timeline)
                .setPeriodUid("uid-song-1")
                .setPositionOffsetUs(0L)
                .build()
        )
        // Transition to unidentified stream flush
        norm.flush(AudioProcessor.StreamMetadata.Builder().build())
        norm.setGainDb(-12f, glideSec = 0.01f, songId = "song-2")

        val outFloats = mutableListOf<Float>()
        fun drainFloats() {
            while (true) {
                val b = norm.getOutput()
                if (!b.hasRemaining()) break
                while (b.remaining() >= 4) outFloats += b.float
            }
        }
        norm.queueInput(pcmFloatSine(4800, 2, rate, amp = 0.5f))
        drainFloats()
        norm.queueEndOfStream()
        drainFloats()
        assertEquals(4800 * 2, outFloats.size)
        val tailPeak = outFloats.subList(outFloats.size - 1000, outFloats.size).maxOf { abs(it) }
        // -12 dB of 0.5 ≈ 0.126
        assertTrue("Cleared stale songId must allow setGainDb for next track (tailPeak=$tailPeak)", tailPeak in 0.10f..0.16f)

        // RawLoudnessMeterProcessor: after flush(periodUid=null), audio must NOT be attributed to stale "song-1"
        val raw = RawLoudnessMeterProcessor()
        val attributed = mutableListOf<String>()
        raw.shouldLiveMeasure = { true }
        raw.onLiveLoudness = { id, _, _, _ -> attributed += id }
        raw.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        raw.flush(
            AudioProcessor.StreamMetadata.Builder()
                .setTimeline(timeline)
                .setPeriodUid("uid-song-1")
                .setPositionOffsetUs(0L)
                .build()
        )
        // Flush into unidentified stream before enough audio accumulated for song-1
        raw.flush(AudioProcessor.StreamMetadata.Builder().build())
        repeat(30) {
            raw.queueInput(pcm16Sine(4800, 2, rate, amp = 0.5))
            raw.getOutput()
        }
        raw.queueEndOfStream()
        assertTrue("Unidentified stream after flush must not emit loudness under stale song-1", attributed.isEmpty())
    }

    // -------------------------------------------------------------------------
    // 4. LevelMeter NaN Safety
    // -------------------------------------------------------------------------

    @Test
    fun levelMeter_handlesNonFiniteFloatInputsWithoutCrashOrPoisoning() {
        val rate = 48_000
        val level = LevelMeter(active = { true })
        val fmt = AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT)
        level.configure(fmt)
        level.flush(AudioProcessor.StreamMetadata.Builder().build())

        val frames = 9600 // 200 ms (> Level.READY_S)
        val inBuf = ByteBuffer.allocate(frames * 8).order(ByteOrder.nativeOrder())
        inBuf.putFloat(Float.NaN); inBuf.putFloat(Float.POSITIVE_INFINITY)
        inBuf.putFloat(Float.NEGATIVE_INFINITY); inBuf.putFloat(Float.NaN)
        for (i in 2 until frames) {
            val v = (0.35f * sin(2.0 * PI * 600.0 * i / rate)).toFloat()
            inBuf.putFloat(v); inBuf.putFloat(v * 0.6f)
        }
        inBuf.flip()

        level.queueInput(inBuf)
        val finalOut = level.getOutput()
        assertEquals(frames * 8, finalOut.remaining())
        assertTrue("LevelMeter.db must remain finite after NaN input (db=${level.db})", level.db.isFinite())
    }

    // -------------------------------------------------------------------------
    // 5. ReactiveAudioEngine: Seqlock Concurrency Stress & NaN-Safe FFT
    // -------------------------------------------------------------------------

    @Test
    fun timestampedFftRingBuffer_concurrentPublishClearAndSampleAtNeverWedgesSeqlock() {
        val ring = TimestampedFftRingBuffer(capacity = 64, bandCount = 40)
        val running = AtomicBoolean(true)
        val failure = AtomicReference<Throwable?>(null)
        val latch = CountDownLatch(3)
        val pool = Executors.newFixedThreadPool(3)

        // Writer 1: continuous publish()
        pool.execute {
            try {
                val frame = ReactiveAudioFrame(40)
                for (i in 1..4_000) {
                    frame.timestampMs = i * 10L
                    frame.rmsEnergy = 0.5f
                    frame.bassImpact = 0.3f
                    frame.bands.fill(0.4f)
                    ring.publish(frame, mediaIdHash = 42, flushGen = 7)
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                running.set(false)
                latch.countDown()
            }
        }

        // Writer 2: periodic clear() simulating release/reset races
        pool.execute {
            try {
                while (running.get()) {
                    ring.clear()
                    Thread.yield()
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                latch.countDown()
            }
        }

        // Reader: lock-free sampleAt()
        pool.execute {
            try {
                val out = ReactiveAudioFrame(40)
                var ts = 10L
                while (running.get()) {
                    if (ring.sampleAt(ts, mediaIdHash = 42, expectedFlushGen = 7, out = out)) {
                        assertTrue("Sampled rmsEnergy must be finite", out.rmsEnergy.isFinite())
                        assertTrue("Sampled bassImpact must be finite", out.bassImpact.isFinite())
                    }
                    ts += 10L
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                latch.countDown()
            }
        }

        assertTrue("Concurrency stress test timed out", latch.await(10, TimeUnit.SECONDS))
        pool.shutdownNow()
        failure.get()?.let { throw AssertionError("Concurrent ring buffer error", it) }

        // After concurrent storm ends, verify every slot is readable (no slot wedged with odd seq)
        ring.clear()
        val verifyFrame = ReactiveAudioFrame(40)
        for (i in 0 until 64) {
            verifyFrame.timestampMs = (i + 1) * 20L
            verifyFrame.rmsEnergy = 0.75f
            verifyFrame.bands.fill(0.6f)
            ring.publish(verifyFrame, mediaIdHash = 99, flushGen = 11)
        }
        val sampled = ReactiveAudioFrame(40)
        for (i in 0 until 64) {
            val ok = ring.sampleAt((i + 1) * 20L, mediaIdHash = 99, expectedFlushGen = 11, out = sampled)
            assertTrue("Slot $i must not be wedged odd after concurrent publish/clear storm", ok)
            assertEquals(0.75f, sampled.rmsEnergy, 0.01f)
        }
    }

    @Test
    fun reactiveSpectralAnalyzer_sanitizesNonFiniteInputSamples() {
        val analyzer = ReactiveSpectralAnalyzer(bandCount = 40)
        val ring = FloatArray(2048) { i ->
            when {
                i % 97 == 0 -> Float.NaN
                i % 131 == 0 -> Float.POSITIVE_INFINITY
                i % 157 == 0 -> Float.NEGATIVE_INFINITY
                else -> (0.5f * sin(2.0 * PI * 100.0 * i / 48_000)).toFloat()
            }
        }
        val out = ReactiveAudioFrame(40)
        analyzer.processCircularWindow(
            ring = ring,
            ringMask = ring.size - 1,
            startIdx = 0,
            sampleRate = 48_000,
            hopSamples = ReactiveSpectralAnalyzer.HOP_SIZE,
            timestampMs = 500L,
            out = out,
        )

        assertTrue(out.bassImpact.isFinite() && out.bassImpact in 0f..1f)
        assertTrue(out.subBassEnergy.isFinite() && out.subBassEnergy in 0f..1f)
        assertTrue(out.midHighEnergy.isFinite() && out.midHighEnergy in 0f..1f)
        assertTrue(out.rmsEnergy.isFinite() && out.rmsEnergy in 0f..1f)
        for (b in out.bands) {
            assertTrue("Every FFT band must be finite in 0..1 (got $b)", b.isFinite() && b in 0f..1f)
        }
    }

    // -------------------------------------------------------------------------
    // 6. ShiftProcessor
    // -------------------------------------------------------------------------

    @Test
    fun shiftProcessor_positiveSkipNegativeHoldQuietDetectionAndFlushReset() {
        val rate = 48_000
        val shift = ShiftProcessor()
        shift.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        shift.flush(AudioProcessor.StreamMetadata.Builder().build())

        // Positive shift (+50 ms = 2400 frames skipped)
        shift.shift(50L)
        shift.queueInput(pcm16Sine(4800, 2, rate, amp = 0.5))
        val afterSkip = shift.getOutput()
        assertEquals("Skipping 50 ms of 100 ms buffer leaves 50 ms (2400 frames)", 2400 * 4, afterSkip.remaining())
        assertEquals(50L, shift.shiftedMs)
        assertEquals(0L, shift.quietMs)

        // Negative shift (-25 ms = 1200 frames of silence prepended)
        shift.shift(-25L)
        shift.queueInput(pcm16Sine(2400, 2, rate, amp = 0.5))
        val afterHold = shift.getOutput()
        assertEquals("Prepending 25 ms silence to 50 ms buffer yields 75 ms (3600 frames)", 3600 * 4, afterHold.remaining())
        assertEquals(25L, shift.shiftedMs)

        // Silent buffer advances quietMs
        val silence = ByteBuffer.allocate(4800 * 4).order(ByteOrder.nativeOrder()) // 100 ms zeros
        shift.queueInput(silence)
        shift.getOutput()
        assertEquals(100L, shift.quietMs)

        // Flush resets shift & quiet counters
        shift.flush(AudioProcessor.StreamMetadata.Builder().build())
        assertEquals(0L, shift.shiftedMs)
        assertEquals(0L, shift.quietMs)
    }

    @Test
    fun liveLoudnessMeter_earlySkipAfterQuietIntroNeverPersists_butFullCoverageDoes() {
        val rate = 8_000 // fast low sample rate; 100ms hop = 800 frames
        val meter = NormalizerProcessor.LiveLoudnessMeter()
        meter.configure(rate, 2)
        // 3-minute song (180s = 1800 blocks)
        meter.resetForNewSong(durationMs = 180_000L)

        val finals = mutableListOf<Float>()
        val cb: (String, Float, Float?, Boolean) -> Unit = { _, lufs, _, isFinal ->
            if (isFinal) finals += lufs
        }

        // Play 18 seconds of a quiet intro, then skip early (naturalEnd = false)
        for (i in 0 until rate * 18) {
            val s = (0.08 * sin(2.0 * PI * 440.0 * i / rate)).toFloat()
            meter.feedStereo(s, s, "long-song", cb)
        }
        meter.emitFinalIfReady("long-song", cb, naturalEnd = false)
        assertTrue("Skipping after 18s of a 3-min track must NOT persist live loudness", finals.isEmpty())

        // Continue playing to 61s (>= PERSIST_MIN_BLOCKS = 600) -> MUST emit final
        for (i in rate * 18 until rate * 62) {
            val s = (0.25 * sin(2.0 * PI * 440.0 * i / rate)).toFloat()
            meter.feedStereo(s, s, "long-song", cb)
        }
        assertTrue("Listening >= 60s must persist confirmed live loudness", finals.isNotEmpty())

        // Coverage rule matrix
        assertFalse(NormalizerProcessor.LiveLoudnessMeter.isFinalCoverage(150, 1800, naturalEnd = false))
        assertFalse(NormalizerProcessor.LiveLoudnessMeter.isFinalCoverage(150, 1800, naturalEnd = true))
        assertTrue(NormalizerProcessor.LiveLoudnessMeter.isFinalCoverage(600, 1800, naturalEnd = false))
        assertTrue(NormalizerProcessor.LiveLoudnessMeter.isFinalCoverage(100, 180, naturalEnd = true)) // 55.5% natural end of 18s track
        assertFalse(NormalizerProcessor.LiveLoudnessMeter.isFinalCoverage(100, 180, naturalEnd = false)) // 55.5% early skip (<60%)
        assertTrue(NormalizerProcessor.LiveLoudnessMeter.isFinalCoverage(110, 180, naturalEnd = false)) // 61.1% >= 60%
        assertFalse(NormalizerProcessor.LiveLoudnessMeter.isFinalCoverage(150, -1, naturalEnd = true)) // unknown duration < 30s
        assertTrue(NormalizerProcessor.LiveLoudnessMeter.isFinalCoverage(300, -1, naturalEnd = true)) // unknown duration 30s natural end
    }

    @Test
    fun normalizationApplyPolicy_forcesSettingsAndTrackSwitch_whileSuppressingTinyMidSongJitter() {
        // Bug A: Turning Normalize OFF while current gain is +0.3 dB (< 0.5 dB) with force=true MUST apply immediately
        val toggleOff = com.prism.music.playback.NormalizationApplyPolicy.decide(
            underWay = true, currentGainDb = 0.3f, targetGainDb = 0f, force = true, immediate = true,
        )
        assertTrue("Setting toggle must not be blocked by 0.5 dB filter", toggleOff.shouldApply)
        assertEquals(0.1f, toggleOff.glideSec, 1e-4f)

        // Bug B: Crossfade / late track switch (underWay=true) with force=true, immediate=true MUST apply immediately
        val trackSwitch = com.prism.music.playback.NormalizationApplyPolicy.decide(
            underWay = true, currentGainDb = -3.2f, targetGainDb = -3.0f, force = true, immediate = true,
        )
        assertTrue("Track switch must not stick to previous song gain", trackSwitch.shouldApply)
        assertEquals(0.1f, trackSwitch.glideSec, 1e-4f)

        // Mid-song live checkpoint with < 0.5 dB delta (force=false) IS suppressed
        val tinyMidSong = com.prism.music.playback.NormalizationApplyPolicy.decide(
            underWay = true, currentGainDb = -2.0f, targetGainDb = -2.3f, force = false, immediate = false,
        )
        assertFalse("Sub-0.5 dB mid-song jitter should be skipped", tinyMidSong.shouldApply)

        // Mid-song live checkpoint with >= 0.5 dB delta (force=false) glides smoothly over 2.0s
        val bigMidSong = com.prism.music.playback.NormalizationApplyPolicy.decide(
            underWay = true, currentGainDb = -2.0f, targetGainDb = -3.5f, force = false, immediate = false,
        )
        assertTrue(bigMidSong.shouldApply)
        assertEquals(2.0f, bigMidSong.glideSec, 1e-4f)
    }

    @Test
    fun media3Processors_doNotMutateActiveFormatOrLimiterOnConfigureBeforeFlush() {
        val fmt48 = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        val fmt44 = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT)

        // 1. NormalizerProcessor
        val norm = NormalizerProcessor()
        norm.configure(fmt48)
        norm.flush()
        assertEquals("Limiter should be configured for 48kHz (240 frames = 5ms)", 240, norm.limiter.lookaheadFrames)
        // Feed 48kHz frames to fill the 5ms lookahead buffer
        norm.queueInput(pcm16Sine(512, 2, 48_000, amp = 0.5))
        assertTrue("Output should contain 512 - 240 = 272 frames", norm.getOutput().remaining() == 272 * 4)

        // Calling configure(44.1kHz FLOAT) BEFORE flush() must NOT alter active 48kHz 16-bit processing or limiter!
        norm.configure(fmt44)
        assertEquals("Limiter lookahead must stay at 48kHz until flush()", 240, norm.limiter.lookaheadFrames)
        norm.queueInput(pcm16Sine(256, 2, 48_000, amp = 0.5))
        val drainingOut = norm.getOutput()
        assertEquals("Draining 48kHz 16-bit stream must still emit 256*4 bytes intact", 256 * 4, drainingOut.remaining())

        // Now flush() promotes 44.1kHz FLOAT
        norm.flush()
        assertEquals("After flush(), limiter must reconfigure to 44.1kHz (~221 frames)", 221, norm.limiter.lookaheadFrames)

        // 2. RawLoudnessMeterProcessor
        val raw = RawLoudnessMeterProcessor()
        raw.configure(fmt48)
        raw.flush()
        raw.configure(fmt44) // pending only; stream is still 16-bit 48kHz
        val rawIn = pcm16Sine(128, 2, 48_000, amp = 0.4)
        val expectedBytes = rawIn.remaining()
        raw.queueInput(rawIn)
        assertEquals("RawLoudnessMeterProcessor must keep draining old format before flush()", expectedBytes, raw.getOutput().remaining())
        raw.flush()

        // 3. ReactiveAudioProcessor
        val reactive = ReactiveAudioProcessor()
        reactive.configure(fmt48)
        reactive.flush()
        reactive.configure(fmt44) // pending only; must not misparse 16-bit PCM as float before flush()
        val reactIn = pcm16Sine(128, 2, 48_000, amp = 0.4)
        val reactExpected = reactIn.remaining()
        reactive.queueInput(reactIn)
        assertEquals("ReactiveAudioProcessor must keep draining 16-bit stream before flush()", reactExpected, reactive.getOutput().remaining())
        reactive.flush()
    }

    @Test
    fun crossfadeGains_capCombinedIncomingAndOutgoingWithinFullScale() {
        val steps = 100
        for (i in 0..steps) {
            val p = i.toFloat() / steps
            for (curve in com.prism.music.data.prefs.CrossfadeCurve.entries) {
                val (inC, outC) = com.prism.music.playback.MixMoves.capFullScale(curve.gains(p))
                assertTrue("capFullScale($curve, $p) exceeded 1.0: ${inC + outC}", inC + outC <= 1.0001f)
                assertTrue(inC >= 0f && outC >= 0f)

                val (inB, outB) = com.prism.music.playback.MixMoves.fullScale(com.prism.music.playback.Move.BLEND, p, curve = curve)
                assertTrue("Move.BLEND fullScale($curve, $p) exceeded 1.0: ${inB + outB}", inB + outB <= 1.0001f)
            }
            for (style in com.prism.music.playback.TransitionStyle.entries) {
                if (style.move == com.prism.music.playback.Move.ECHO_OUT) continue // echo accounts for decayed feedback
                val (inS, outS) = com.prism.music.playback.TransitionSound.gains(style, p)
                assertTrue("TransitionSound.gains($style, $p) exceeded 1.0: ${inS + outS}", inS + outS <= 1.0001f)
            }
        }
        // Midpoint of EQUAL_POWER is normalized to 0.5 / 0.5 (preserving 1:1 balance without +3 dB AudioFlinger clipping)
        val (midIn, midOut) = com.prism.music.playback.MixMoves.capFullScale(
            com.prism.music.data.prefs.CrossfadeCurve.EQUAL_POWER.gains(0.5f)
        )
        assertEquals(0.5f, midIn, 1e-4f)
        assertEquals(0.5f, midOut, 1e-4f)
    }

    @Test
    fun normalizerProcessor_doesNotAllocateLiveMeterWhenUnused() {
        val norm = NormalizerProcessor()
        norm.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        norm.flush()
        norm.queueInput(pcm16Sine(512, 2, 48_000, amp = 0.5))
        norm.getOutput()
        assertFalse("NormalizerProcessor must keep LiveLoudnessMeter unallocated when shouldLiveMeasure is null", norm.hasAllocatedLiveMeter)
    }

    // -------------------------------------------------------------------------
    // 7. -11 LUFS ("Louder") Normalization & Full Audio Pipeline Fidelity
    // -------------------------------------------------------------------------

    @Test
    fun louderTargetMinus11Lufs_gainForAndSettingsMappingPreserveHeadroom() {
        // Louder (-11 LUFS) is listed first in Loudness.options right after OFF
        assertEquals(
            listOf(com.prism.music.ui.screens.settings.Loudness.OFF, -11, -14, -16, -23),
            com.prism.music.ui.screens.settings.Loudness.options,
        )
        assertEquals(-11, com.prism.music.ui.screens.settings.Loudness.toMerged(normalize = true, normalizeTarget = -11))
        assertEquals(true to -11, com.prism.music.ui.screens.settings.Loudness.toStored(-11, -14))

        // 1. Hot modern master (-8 LUFS, -0.3 dBFS peak): clean -3 dB linear cut (+3 dB louder than -14)
        assertEquals(-3f, NormalizerProcessor.gainFor(-11f, -8f, -0.3f), 0.01f)
        // 2. Quiet track with real headroom (-17 LUFS, -5.0 dBFS peak): full +6 dB lift right up to -11 LUFS
        assertEquals(6f, NormalizerProcessor.gainFor(-11f, -17f, -5.0f), 0.01f)
        // 3. Dynamic track near 0 dBFS (-14 LUFS, -1.0 dBFS peak): headroom-bounded to +2 dB (no pumping/clipping)
        assertEquals(2f, NormalizerProcessor.gainFor(-11f, -14f, -1.0f), 0.01f)
        // 4. Unknown peak before live BS.1770 completes: capped at +2.5 dB safe lift
        assertEquals(2.5f, NormalizerProcessor.gainFor(-11f, -20f, null), 0.01f)
    }

    @Test
    fun fullAudioPipeline_minus11Lufs_normalizesAccuratelyWithZeroClippingAndLowDistortion() {
        val rate = 48_000
        val channels = 2
        val totalFrames = rate * 2 // 2 seconds of stereo audio
        val chunkFrames = 4_800
        val numChunks = totalFrames / chunkFrames

        // Scenario A: Quiet stereo 1 kHz sine (~ -17.3 LUFS, amp = 0.14 => peak ~ -17.1 dBFS)
        // Measure exact raw LUFS first, then normalize to -11 LUFS through the entire real main chain
        // in BOTH 16-bit PCM (Standard) and 32-bit Float (Lossless).
        val quietAmp = 0.14
        val rawPeakDb = (20.0 * kotlin.math.log10(quietAmp)).toFloat()

        // A1: Full chain in native 16-bit PCM
        run {
            val rawSine16 = List(numChunks) { i ->
                pcm16Sine(chunkFrames, channels, rate, freqHz = 1_000.0, amp = quietAmp, phaseOffset = i * chunkFrames)
            }
            val refMeter16 = NormalizerProcessor.LiveLoudnessMeter().apply { configure(rate, channels) }
            for (chunk in rawSine16) {
                val dup = chunk.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
                for (f in 0 until chunkFrames) {
                    refMeter16.feedStereo(dup.get(f * 2) / 32768f, dup.get(f * 2 + 1) / 32768f, "quiet-16", null)
                }
            }
            val rawLufs16 = refMeter16.computeGatedLufs()!!
            val targetGainDb16 = NormalizerProcessor.gainFor(-11f, rawLufs16, rawPeakDb)
            assertTrue("Quiet 16-bit track should be lifted cleanly (>6 dB) to reach -11 LUFS (gain=$targetGainDb16 dB)", targetGainDb16 > 6f)

            val rawMeter = RawLoudnessMeterProcessor()
            val fx = TransitionFx()
            val norm = NormalizerProcessor().apply { setGainDb(targetGainDb16, glideSec = 0.01f) }
            val level = LevelMeter(active = { true })
            val reactive = ReactiveAudioProcessor()
            val (outFmt, outBytes) = runChain(
                processors = listOf(rawMeter, fx, norm, level, reactive),
                inFormat = AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT),
                chunks = rawSine16,
            )
            assertEquals(C.ENCODING_PCM_16BIT, outFmt.encoding)
            assertEquals(totalFrames * channels * 2, outBytes.size)

            val sb = ByteBuffer.wrap(outBytes).order(ByteOrder.nativeOrder()).asShortBuffer()
            val outMeter = NormalizerProcessor.LiveLoudnessMeter().apply { configure(rate, channels) }
            var hardClips = 0
            // Measure output loudness and harmonic purity (THD) on steady-state second half
            val steadyStart = totalFrames / 2
            val steadyLen = totalFrames / 2
            var fundCos = 0.0
            var fundSin = 0.0
            var totalPower = 0.0
            for (f in 0 until totalFrames) {
                val lShort = sb.get(f * 2)
                val rShort = sb.get(f * 2 + 1)
                if (kotlin.math.abs(lShort.toInt()) >= 32767 || kotlin.math.abs(rShort.toInt()) >= 32767) hardClips++
                val l = lShort / 32768f
                val r = rShort / 32768f
                if (f >= steadyStart) {
                    outMeter.feedStereo(l, r, "out-16", null)
                    val angle = 2.0 * Math.PI * 1_000.0 * f / rate
                    fundCos += l * kotlin.math.cos(angle)
                    fundSin += l * kotlin.math.sin(angle)
                    totalPower += l.toDouble() * l.toDouble()
                }
            }
            assertEquals("Zero hard clips allowed at -11 LUFS (16-bit)", 0, hardClips)
            val measuredOutLufs = outMeter.computeGatedLufs()!!
            assertEquals("16-bit output must hit -11.0 LUFS target accurately", -11.0f, measuredOutLufs, 0.15f)
            // Verify pure sinusoidal fidelity (SNR / THD+N > 60 dB => transparent lossless quality)
            val fundMag = 2.0 * kotlin.math.hypot(fundCos, fundSin) / steadyLen
            val fundPower = 0.5 * fundMag * fundMag
            val meanTotalPower = totalPower / steadyLen
            val noisePower = (meanTotalPower - fundPower).coerceAtLeast(1e-12)
            val sinadDb = 10.0 * kotlin.math.log10(fundPower / noisePower)
            assertTrue("16-bit -11 LUFS output must keep >60 dB SINAD (got $sinadDb dB)", sinadDb > 60.0)
        }

        // A2: Full chain in native 32-bit Float (Lossless mode)
        run {
            val rawFloatChunks = List(numChunks) { i ->
                pcmFloatSine(chunkFrames, channels, rate, freqHz = 1_000.0, amp = quietAmp.toFloat(), phaseOffset = i * chunkFrames)
            }
            val refMeterF32 = NormalizerProcessor.LiveLoudnessMeter().apply { configure(rate, channels) }
            for (chunk in rawFloatChunks) {
                val dup = chunk.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                for (f in 0 until chunkFrames) {
                    refMeterF32.feedStereo(dup.get(f * 2), dup.get(f * 2 + 1), "quiet-f32", null)
                }
            }
            val rawLufsF32 = refMeterF32.computeGatedLufs()!!
            val targetGainDbF32 = NormalizerProcessor.gainFor(-11f, rawLufsF32, rawPeakDb)
            assertTrue("Quiet float track should be lifted cleanly (>6 dB) to reach -11 LUFS (gain=$targetGainDbF32 dB)", targetGainDbF32 > 6f)

            val rawMeter = RawLoudnessMeterProcessor()
            val fx = TransitionFx()
            val norm = NormalizerProcessor().apply { setGainDb(targetGainDbF32, glideSec = 0.01f) }
            val level = LevelMeter(active = { true })
            val reactive = ReactiveAudioProcessor()
            val (outFmt, outBytes) = runChain(
                processors = listOf(rawMeter, fx, norm, level, reactive),
                inFormat = AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_FLOAT),
                chunks = rawFloatChunks,
            )
            assertEquals(C.ENCODING_PCM_FLOAT, outFmt.encoding)
            assertEquals(totalFrames * channels * 4, outBytes.size)

            val fb = ByteBuffer.wrap(outBytes).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val outMeter = NormalizerProcessor.LiveLoudnessMeter().apply { configure(rate, channels) }
            var maxAbs = 0f
            for (f in 0 until totalFrames) {
                val l = fb.get(f * 2)
                val r = fb.get(f * 2 + 1)
                assertTrue("Float output must be finite", l.isFinite() && r.isFinite())
                maxAbs = maxOf(maxAbs, kotlin.math.abs(l), kotlin.math.abs(r))
                if (f >= totalFrames / 2) outMeter.feedStereo(l, r, "out-f32", null)
            }
            assertTrue("Float peak must stay under soft ceiling (got $maxAbs)", maxAbs <= NormalizerProcessor.LookaheadLimiter.SOFT_MAX_LINEAR + 1e-4f)
            assertEquals("Float output must hit -11.0 LUFS accurately", -11.0f, outMeter.computeGatedLufs()!!, 0.15f)
        }

        // Scenario B: Hot peak-limited track (-14 LUFS, -0.5 dBFS peak) boosted toward -11 LUFS
        // Verifies true-peak soft-knee limiter prevents any hard clipping or harsh distortion
        run {
            val hotGainDb = NormalizerProcessor.gainFor(-11f, -14f, -0.5f) // +1.5 dB (headroom-protected)
            assertEquals(1.5f, hotGainDb, 0.01f)
            val hotChunks = List(numChunks) { i ->
                pcm16Sine(chunkFrames, channels, rate, freqHz = 880.0, amp = 0.944, phaseOffset = i * chunkFrames) // -0.5 dBFS
            }
            val rawMeter = RawLoudnessMeterProcessor()
            val fx = TransitionFx()
            val norm = NormalizerProcessor().apply { setGainDb(hotGainDb, glideSec = 0.01f) }
            val level = LevelMeter(active = { true })
            val reactive = ReactiveAudioProcessor()
            val (_, outBytes) = runChain(
                processors = listOf(rawMeter, fx, norm, level, reactive),
                inFormat = AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT),
                chunks = hotChunks,
            )
            val sb = ByteBuffer.wrap(outBytes).order(ByteOrder.nativeOrder()).asShortBuffer()
            var maxAbsSample = 0
            var hardClips = 0
            for (i in 0 until sb.limit()) {
                val a = kotlin.math.abs(sb.get(i).toInt())
                if (a > maxAbsSample) maxAbsSample = a
                if (a >= 32767) hardClips++
            }
            assertEquals("Hot track at -11 LUFS must have zero hard clips", 0, hardClips)
            assertTrue(
                "Hot track peak must be bounded cleanly by true-peak soft ceiling (got $maxAbsSample)",
                maxAbsSample <= (32767f * NormalizerProcessor.LookaheadLimiter.SOFT_MAX_LINEAR).toInt() + 16,
            )
        }
    }

    // -------------------------------------------------------------------------
    // 7. Upgraded ReactiveSpectralAnalyzer DSP, BassHapticPlanner & Visualizer Physics
    // -------------------------------------------------------------------------

    @Test
    fun reactiveSpectralAnalyzer_andBassHapticPlanner_fireConsistentlyOn4OnTheFloorAndRejectPureVocals() {
        val sr = 48_000
        val hop = ReactiveSpectralAnalyzer.HOP_SIZE
        val fftSize = ReactiveSpectralAnalyzer.FFT_SIZE
        val analyzer = ReactiveSpectralAnalyzer(bandCount = 40)
        val planner = com.prism.music.ui.player.BassHapticPlanner()
        val decision = com.prism.music.ui.player.BassHapticPlanner.Decision()
        val frame = ReactiveAudioFrame(40)

        // Scenario A: 8 consecutive 128 BPM kick beats (~468ms apart) over 4.0 seconds
        val totalSamples = sr * 4
        val kickTrack = FloatArray(totalSamples)
        val beatIntervalSamples = (sr * 60.0 / 128.0).toInt()
        for (beat in 0 until 8) {
            val start = beat * beatIntervalSamples + 2048
            val dur = (sr * 0.14).toInt()
            for (k in 0 until dur) {
                val idx = start + k
                if (idx >= totalSamples) break
                val t = k.toDouble() / sr
                // Classic pitch-dropped 120Hz -> 52Hz kick drum with crisp attack
                val freq = 52.0 + 70.0 * kotlin.math.exp(-t * 34.0)
                val env = kotlin.math.exp(-t * 16.0)
                kickTrack[idx] = (0.82 * env * sin(2.0 * PI * freq * t)).toFloat()
            }
        }

        val ring = FloatArray(fftSize)
        val ringMask = fftSize - 1
        var write = 0
        var kickTriggers = 0
        var lateHalfTriggers = 0
        for (pos in 0 until totalSamples) {
            ring[write and ringMask] = kickTrack[pos]
            write++
            if (write >= fftSize && (write - fftSize) % hop == 0) {
                val nowMs = (pos.toLong() * 1000L) / sr
                analyzer.processCircularWindow(ring, ringMask, (write - fftSize) and ringMask, sr, hop, nowMs, frame)
                planner.evaluate(
                    nowMs = nowMs,
                    bassImpact = frame.bassImpact,
                    subBassEnergy = frame.subBassEnergy,
                    level = 3,
                    playing = true,
                    hasAmplitude = true,
                    supportsDryPrimitives = true,
                    out = decision,
                )
                if (decision.action == com.prism.music.ui.player.BassHapticPlanner.Action.KICK_WAVE ||
                    decision.action == com.prism.music.ui.player.BassHapticPlanner.Action.KICK_DRY
                ) {
                    kickTriggers++
                    if (nowMs >= 1800L) lateHalfTriggers++
                }
            }
        }
        assertTrue("Expected at least 6 kick triggers across 8 128-BPM beats (got $kickTriggers)", kickTriggers >= 6)
        assertTrue("Peak-protected baseline must keep firing in late beats (got $lateHalfTriggers)", lateHalfTriggers >= 3)

        // Scenario B: Pure high-mid vocal/guitar signal (1.2 kHz + 3.2 kHz) must trigger ZERO kicks & ZERO sub-bass
        analyzer.reset()
        planner.reset()
        ring.fill(0f)
        write = 0
        var falseTriggers = 0
        var maxVocalSub = 0f
        for (pos in 0 until sr * 2) {
            val t = pos.toDouble() / sr
            val vocal = (0.45 * sin(2.0 * PI * 1200.0 * t) + 0.30 * sin(2.0 * PI * 3200.0 * t)).toFloat()
            ring[write and ringMask] = vocal
            write++
            if (write >= fftSize && (write - fftSize) % hop == 0) {
                val nowMs = (pos.toLong() * 1000L) / sr
                analyzer.processCircularWindow(ring, ringMask, (write - fftSize) and ringMask, sr, hop, nowMs, frame)
                if (frame.subBassEnergy > maxVocalSub) maxVocalSub = frame.subBassEnergy
                planner.evaluate(
                    nowMs = nowMs,
                    bassImpact = frame.bassImpact,
                    subBassEnergy = frame.subBassEnergy,
                    level = 4,
                    playing = true,
                    hasAmplitude = true,
                    supportsDryPrimitives = true,
                    out = decision,
                )
                if (decision.action != com.prism.music.ui.player.BassHapticPlanner.Action.NONE) {
                    falseTriggers++
                }
            }
        }
        assertEquals("Pure vocal/mid-high audio must not falsely fire bass haptics", 0, falseTriggers)
        assertTrue("Pure vocal/mid-high subBassEnergy must stay near zero (got $maxVocalSub)", maxVocalSub < 0.08f)
    }

    @Test
    fun reactiveSpectralAnalyzer_88HzSubBassSustainAgcAndVisualizerPeakPhysics() {
        val sr = 48_000
        val hop = ReactiveSpectralAnalyzer.HOP_SIZE
        val fftSize = ReactiveSpectralAnalyzer.FFT_SIZE
        val analyzer = ReactiveSpectralAnalyzer(bandCount = 40)
        val planner = com.prism.music.ui.player.BassHapticPlanner()
        val decision = com.prism.music.ui.player.BassHapticPlanner.Decision()
        val frame = ReactiveAudioFrame(40)
        val ring = FloatArray(fftSize)
        val ringMask = fftSize - 1

        // 1. Sustained 55 Hz 808 sub-bass for 0.8s followed by 0.6s silence -> fast sustain engage & clean release
        var write = 0
        var sustainCount = 0
        var releasedCleanly = false
        var minSustainAmp = Int.MAX_VALUE
        for (pos in 0 until (sr * 1.4).toInt()) {
            val s = if (pos < (sr * 0.8).toInt()) (0.55 * sin(2.0 * PI * 55.0 * pos / sr)).toFloat() else 0f
            ring[write and ringMask] = s
            write++
            if (write >= fftSize && (write - fftSize) % hop == 0) {
                val nowMs = (pos.toLong() * 1000L) / sr
                analyzer.processCircularWindow(ring, ringMask, (write - fftSize) and ringMask, sr, hop, nowMs, frame)
                planner.evaluate(
                    nowMs = nowMs,
                    bassImpact = frame.bassImpact,
                    subBassEnergy = frame.subBassEnergy,
                    level = 2,
                    playing = true,
                    hasAmplitude = true,
                    supportsDryPrimitives = true,
                    out = decision,
                )
                if (decision.action == com.prism.music.ui.player.BassHapticPlanner.Action.SUSTAIN_WAVE) {
                    sustainCount++
                    if (decision.sustainAmp < minSustainAmp) minSustainAmp = decision.sustainAmp
                } else if (decision.action == com.prism.music.ui.player.BassHapticPlanner.Action.RELEASE_TAIL ||
                    decision.action == com.prism.music.ui.player.BassHapticPlanner.Action.RELEASE_CANCEL
                ) {
                    releasedCleanly = true
                }
            }
        }
        assertTrue("55 Hz 808 sub-bass must trigger continuous SUSTAIN_WAVE (got $sustainCount)", sustainCount >= 5)
        assertTrue("Level 2 sub-bass amplitude must stay above LRA dead-zone >= 24 (got $minSustainAmp)", minSustainAmp >= 24)
        assertTrue("Sub-bass must emit clean release when silence starts", releasedCleanly)

        // Monotonic amplitude scaling across levels 1..4
        val subAmps = (1..4).map { com.prism.music.ui.player.BassHapticPlanner.computeSubAmplitude(0.8f, it, 0.25f) }
        val kickAmps = (1..4).map { com.prism.music.ui.player.BassHapticPlanner.computeKickAmplitude(0.8f, 0.6f, it) }
        for (i in 0 until 3) {
            assertTrue("Sub-bass amp must increase monotonically ($subAmps)", subAmps[i] < subAmps[i + 1])
            assertTrue("Kick amp must increase monotonically ($kickAmps)", kickAmps[i] < kickAmps[i + 1])
        }

        // 2. Adaptive AGC boosts quiet -34 dBFS musical tone into expressive visualizer range
        analyzer.reset()
        ring.fill(0f)
        write = 0
        var maxQuietBand = 0f
        for (pos in 0 until sr * 3) {
            val s = (0.020 * sin(2.0 * PI * 440.0 * pos / sr)).toFloat() // ~-34 dBFS quiet acoustic tone
            ring[write and ringMask] = s
            write++
            if (write >= fftSize && (write - fftSize) % hop == 0) {
                analyzer.processCircularWindow(ring, ringMask, (write - fftSize) and ringMask, sr, hop, (pos * 1000L) / sr, frame)
                for (b in frame.bands) if (b > maxQuietBand) maxQuietBand = b
            }
        }
        assertTrue("Adaptive AGC should bring quiet -34 dBFS tone clearly alive >= 0.45f (got $maxQuietBand)", maxQuietBand >= 0.45f)

        // 3. NOCT Acoustic String Scrubber + Acoustic Backlight Resonance (Attack 90ms/Release 340ms, Pin-End spring dampingRatio=0.7f)
        val vizState = com.prism.music.ui.player.ReactiveVisualizerState()
        assertEquals(0.120f, com.prism.music.ui.player.ReactiveVisualizerState.ACOUSTIC_RESONANCE_ATTACK_SEC, 0.001f)
        assertEquals(0.450f, com.prism.music.ui.player.ReactiveVisualizerState.ACOUSTIC_RESONANCE_RELEASE_SEC, 0.001f)
        assertEquals(7, com.prism.music.ui.player.ReactiveVisualizerState.ACOUSTIC_STRING_CONTROL_POINTS)
        assertEquals(7, vizState.stringControlOffsets.size)
        assertEquals(7, vizState.stringControlEnvelopes.size)
        assertTrue(
            "Acoustic String attack must be within 80..100ms",
            com.prism.music.ui.player.ReactiveVisualizerState.ACOUSTIC_STRING_ATTACK_SEC in 0.080f..0.100f,
        )
        assertTrue(
            "Acoustic String release must be within 300..380ms",
            com.prism.music.ui.player.ReactiveVisualizerState.ACOUSTIC_STRING_RELEASE_SEC in 0.300f..0.380f,
        )
        assertEquals(
            0.7f,
            com.prism.music.ui.player.ReactiveVisualizerState.ACOUSTIC_STRING_PAUSE_DAMPING_RATIO,
            0.001f,
        )
        assertTrue(
            "LTPO idle ambient pacing must lie within 30..45fps",
            com.prism.music.ui.player.ReactiveVisualizerState.IDLE_AMBIENT_FPS in 30f..45f,
        )

        vizState.frame.bassImpact = 0.88f
        vizState.frame.subBassEnergy = 0.78f
        vizState.frame.rmsEnergy = 0.65f
        vizState.frame.bands[2] = 0.90f
        vizState.frame.bands[15] = 0.72f
        vizState.frame.bands[26] = 0.64f
        vizState.frame.bands[35] = 0.54f
        val dtAmbient = 1f / com.prism.music.ui.player.ReactiveVisualizerState.IDLE_AMBIENT_FPS
        var peakStringDeflection = 0f
        repeat(24) {
            vizState.stepPhysics(dtAmbient, com.prism.music.data.prefs.VisualizerStyle.AUTO, playing = true)
            for (v in vizState.stringControlOffsets) {
                val a = kotlin.math.abs(v)
                if (a > peakStringDeflection) peakStringDeflection = a
            }
        }
        val resonancePeak = vizState.acousticResonance
        assertTrue("Acoustic Backlight Resonance must swell smoothly on low-band energy (got $resonancePeak)", resonancePeak >= 0.55f)
        assertTrue("Acoustic String control envelopes must respond to compressed FFT bands", vizState.stringControlEnvelopes[0] >= 0.35f)
        assertTrue("Acoustic String mid control point must respond to vocal/mid bands", vizState.stringControlEnvelopes[3] >= 0.25f)
        assertTrue("Acoustic String must vibrate tautly within [-1, 1] (peak=$peakStringDeflection)", peakStringDeflection in 0.15f..1.0f)
        assertFalse("Vibrating string must report !isStringAtRest()", vizState.isStringAtRest())

        // Verify Path.cubicTo Pin-End spline geometry: both 0:00 (x=0) and playhead (x=filled) stay strictly pinned to centerY
        val segments = com.prism.music.ui.player.computeAcousticStringCubicSegments(
            filled = 420f,
            centerY = 36f,
            controls = vizState.stringControlOffsets,
            maxAmpPx = 24f,
        )
        assertEquals(8, segments.size) // 7 interior control points + 2 pinned endpoints = 8 cubic segments
        assertTrue("First cubic segment starts smoothly from x=0", segments.first().c1x > 0f && segments.first().x2 > segments.first().c1x)
        assertEquals(420f, segments.last().x2, 1e-4f)
        assertEquals(36f, segments.last().y2, 1e-4f)
        segments.forEach { seg ->
            assertTrue("Spline Y must stay within amplitude clamp", seg.c1y in (36f - 27f)..(36f + 27f))
            assertTrue("Spline Y must stay within amplitude clamp", seg.c2y in (36f - 27f)..(36f + 27f))
            assertTrue("Spline endpoint Y must stay within amplitude clamp", seg.y2 in (36f - 27f)..(36f + 27f))
        }
        // Drag mode (maxAmpPx = 0f) flattens immediately to a dead-straight line at centerY
        val flatDragSegments = com.prism.music.ui.player.computeAcousticStringCubicSegments(
            filled = 420f,
            centerY = 36f,
            controls = vizState.stringControlOffsets,
            maxAmpPx = 0f,
        )
        assertTrue(flatDragSegments.all { it.c1y == 36f && it.c2y == 36f && it.y2 == 36f })

        // Pause transition: spring physics (dampingRatio = 0.7f) decays with brief organic tail and converges cleanly to 0f
        vizState.frame.clear()
        vizState.stepPhysics(dtAmbient, com.prism.music.data.prefs.VisualizerStyle.AUTO, playing = false)
        assertFalse("First paused frame should preserve organic damped spring tail instead of hard snapping", vizState.isStringAtRest())
        repeat(12) { vizState.stepPhysics(dtAmbient, com.prism.music.data.prefs.VisualizerStyle.AUTO, playing = false) }
        assertTrue(
            "Acoustic Backlight Resonance must decay smoothly with 450ms release (peak=$resonancePeak, after=${vizState.acousticResonance})",
            vizState.acousticResonance in 0.15f..resonancePeak,
        )
        repeat(48) { vizState.stepPhysics(dtAmbient, com.prism.music.data.prefs.VisualizerStyle.AUTO, playing = false) }
        assertTrue("Paused Acoustic String must converge cleanly to a flat straight line", vizState.isStringAtRest())
        assertTrue(vizState.stringControlOffsets.all { it == 0f })

        // 4. NOCT v2.1 §7.4: Hardware Audio Offload Protection & Zero-Work Pass-Through
        assertTrue(
            "Hardware offload must be enabled by default when Visualizer/Haptics/DSP are all OFF",
            com.prism.music.playback.AudioOffloadPolicy.shouldEnableHardwareOffload(
                visualizerStyle = com.prism.music.data.prefs.VisualizerStyle.OFF,
                bassHapticLevel = 0,
                vocalReactiveLyricsOn = false,
            ),
        )
        assertFalse(
            "Hardware offload must disable when Visualizer is ON",
            com.prism.music.playback.AudioOffloadPolicy.shouldEnableHardwareOffload(
                visualizerStyle = com.prism.music.data.prefs.VisualizerStyle.AUTO,
                bassHapticLevel = 0,
                vocalReactiveLyricsOn = false,
            ),
        )
        assertFalse(
            "Hardware offload must disable when Bass Haptics > 0",
            com.prism.music.playback.AudioOffloadPolicy.shouldEnableHardwareOffload(
                visualizerStyle = com.prism.music.data.prefs.VisualizerStyle.OFF,
                bassHapticLevel = 2,
                vocalReactiveLyricsOn = false,
            ),
        )
        assertFalse(
            "Hardware offload must disable when playback speed != 1.0x",
            com.prism.music.playback.AudioOffloadPolicy.shouldEnableHardwareOffload(
                visualizerStyle = com.prism.music.data.prefs.VisualizerStyle.OFF,
                bassHapticLevel = 0,
                vocalReactiveLyricsOn = false,
                playbackSpeed = 1.25f,
            ),
        )
        assertFalse(
            "Hardware offload must disable when loudness normalization or lossless float is ON",
            com.prism.music.playback.AudioOffloadPolicy.shouldEnableHardwareOffload(
                visualizerStyle = com.prism.music.data.prefs.VisualizerStyle.OFF,
                bassHapticLevel = 0,
                vocalReactiveLyricsOn = false,
                normalizeEnabled = true,
            ),
        )
        val processor = com.prism.music.playback.ReactiveAudioProcessor()
        assertEquals(!com.prism.music.playback.ReactiveAudioEngine.isListening, processor.isZeroWorkPassThrough)

        // 5. Mid-track Hardware Audio Offload transition policy (Visualizer ON disables offload immediately;
        //    Visualizer OFF while playing defers re-enable until track boundary to avoid pops/dropouts)
        assertTrue(
            "Turning Visualizer/DSP ON while currently offloaded and playing must disable offload IMMEDIATELY",
            com.prism.music.playback.AudioOffloadPolicy.shouldApplyTransitionNow(
                currentlyOffloaded = true,
                desiredOffload = false,
                deferEnableWhilePlaying = true,
                isPlaying = true,
            ),
        )
        assertFalse(
            "Turning Visualizer/DSP OFF while playing mid-track must DEFER re-enabling offload until track boundary",
            com.prism.music.playback.AudioOffloadPolicy.shouldApplyTransitionNow(
                currentlyOffloaded = false,
                desiredOffload = true,
                deferEnableWhilePlaying = true,
                isPlaying = true,
            ),
        )
        assertTrue(
            "Track boundary (deferEnableWhilePlaying = false) must re-enable offload cleanly",
            com.prism.music.playback.AudioOffloadPolicy.shouldApplyTransitionNow(
                currentlyOffloaded = false,
                desiredOffload = true,
                deferEnableWhilePlaying = false,
                isPlaying = true,
            ),
        )
        assertTrue(
            "Turning Visualizer/DSP OFF while paused may re-enable offload immediately",
            com.prism.music.playback.AudioOffloadPolicy.shouldApplyTransitionNow(
                currentlyOffloaded = false,
                desiredOffload = true,
                deferEnableWhilePlaying = true,
                isPlaying = false,
            ),
        )

        // 6. Low-band FFT RMS (bands[0..5], 32-135Hz) drives smooth Acoustic Backlight Resonance even without transient kicks
        val melodicState = com.prism.music.ui.player.ReactiveVisualizerState()
        melodicState.frame.bassImpact = 0f
        melodicState.frame.subBassEnergy = 0f
        for (i in 0..5) melodicState.frame.bands[i] = 0.72f
        repeat(18) { melodicState.stepPhysics(dtAmbient, com.prism.music.data.prefs.VisualizerStyle.AUTO, playing = true) }
        assertTrue(
            "Expected low-band FFT RMS to smoothly resonate melodic tracks (>0.35), got ${melodicState.acousticResonance}",
            melodicState.acousticResonance > 0.35f,
        )

        // 7. Verify PlaybackService observes live Visualizer / Bass Haptics / Vocal Lyrics changes and hints flush position
        val srcRoot = java.io.File("src/main/java/com/prism/music").let {
            if (it.exists()) it else java.io.File("app/src/main/java/com/prism/music")
        }
        val playbackServiceSrc = java.io.File(srcRoot, "playback/PlaybackService.kt").readText()
        assertTrue(playbackServiceSrc.contains("observeBassHapticLevel(this@PlaybackService)"))
        assertTrue(playbackServiceSrc.contains("observeVocalReactiveLyricsEnabled(this@PlaybackService)"))
        assertTrue(playbackServiceSrc.contains("applyAudioOffloadPolicy(deferEnableWhilePlaying = true)"))
        assertTrue(playbackServiceSrc.contains("reactiveAudio.hintFlushPositionMs("))
    }
}
