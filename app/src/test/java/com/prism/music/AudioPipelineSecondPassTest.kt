package com.prism.music

import androidx.media3.common.AdPlaybackState
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import com.prism.music.data.prefs.CrossfadeCurve
import com.prism.music.playback.EqFilter
import com.prism.music.playback.EqProfile
import com.prism.music.playback.FloatRequest
import com.prism.music.playback.LevelMeter
import com.prism.music.playback.NormalizerProcessor
import com.prism.music.playback.ParametricEqProcessor
import com.prism.music.playback.Pcm16ToFloatProcessor
import com.prism.music.playback.RawLoudnessMeterProcessor
import com.prism.music.playback.SkipFadeRules
import com.prism.music.playback.SkipNow
import com.prism.music.playback.SpatialAudioProcessor
import com.prism.music.playback.sing.VocalStemProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class AudioPipelineSecondPassTest {

    private fun twoSongTimeline(idA: String, durUsA: Long, idB: String, durUsB: Long): Timeline {
        val ids = listOf(idA, idB)
        val durs = longArrayOf(durUsA, durUsB)
        return object : Timeline() {
            override fun getWindowCount(): Int = 2

            override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
                window.set(
                    ids[windowIndex],
                    MediaItem.Builder().setMediaId(ids[windowIndex]).build(),
                    null,
                    C.TIME_UNSET,
                    C.TIME_UNSET,
                    C.TIME_UNSET,
                    true,
                    false,
                    null,
                    0L,
                    durs[windowIndex],
                    windowIndex,
                    windowIndex,
                    0L,
                )
                return window
            }

            override fun getPeriodCount(): Int = 2

            override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period {
                val id = ids[periodIndex]
                period.set(
                    if (setIds) id else null,
                    if (setIds) "uid-$id" else null,
                    periodIndex,
                    durs[periodIndex],
                    0L,
                    AdPlaybackState.NONE,
                    false,
                )
                return period
            }

            override fun getIndexOfPeriod(uid: Any): Int = when (uid) {
                "uid-$idA" -> 0
                "uid-$idB" -> 1
                else -> C.INDEX_UNSET
            }

            override fun getUidOfPeriod(periodIndex: Int): Any = "uid-${ids[periodIndex]}"
        }
    }

    private fun drainShorts(processor: AudioProcessor, out: MutableList<Short>) {
        while (true) {
            val buf = processor.getOutput()
            if (!buf.hasRemaining()) break
            while (buf.remaining() >= 2) out += buf.short
        }
    }

    private fun drainFloats(processor: AudioProcessor, out: MutableList<Float>) {
        while (true) {
            val buf = processor.getOutput()
            if (!buf.hasRemaining()) break
            while (buf.remaining() >= 4) out += buf.float
        }
    }

    private fun stereoSine16Buffer(frames: Int, amp: Double, freqHz: Double = 1000.0, rate: Int = 48_000): ByteBuffer {
        val buf = ByteBuffer.allocate(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val s = (amp * 32767.0 * sin(2.0 * PI * freqHz * i / rate)).roundToInt().coerceIn(-32768, 32767).toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        buf.flip()
        return buf
    }

    @Test
    fun normalizerProcessor_sameFormatGaplessAdvancesSongIdAndAppliesNewGain() {
        val rate = 48_000
        val durUsA = 500_000L // 24,000 frames
        val durUsB = 1_500_000L // 72,000 frames
        val timeline = twoSongTimeline("song-A", durUsA, "song-B", durUsB)
        var skipped = 480L // simulate 10 ms leading silence trimmed upstream

        val normalizer = NormalizerProcessor(skippedFrames = { skipped }, outputPcm16 = false)
        normalizer.songGainDb = { item, _ ->
            when (item.mediaId) {
                "song-A" -> 0f
                "song-B" -> -12f
                else -> 0f
            }
        }
        normalizer.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
        normalizer.flush(
            AudioProcessor.StreamMetadata.Builder()
                .setTimeline(timeline)
                .setPeriodUid("uid-song-A")
                .setPositionOffsetUs(0L)
                .build()
        )
        normalizer.timelineChanged(timeline)

        // Feed song-A remaining frames after upstream trimmed 480 frames -> 23,520 frames reach normalizer
        val framesA = 24_000 - skipped.toInt()
        val framesB = 72_000
        val inBuf = ByteBuffer.allocate((framesA + framesB) * 8).order(ByteOrder.nativeOrder())
        for (i in 0 until framesA + framesB) {
            val v = (0.4f * sin(2.0 * PI * 1000.0 * i / rate)).toFloat()
            inBuf.putFloat(v)
            inBuf.putFloat(v)
        }
        inBuf.flip()

        // Feed in 2400-frame chunks WITHOUT calling flush() between song-A and song-B (same-format gapless)
        val outFloats = mutableListOf<Float>()
        val chunkBytes = 2400 * 8
        var askedForB = false
        var fedFrames = 0
        while (inBuf.hasRemaining()) {
            val n = minOf(chunkBytes, inBuf.remaining())
            val slice = inBuf.slice().order(ByteOrder.nativeOrder())
            slice.limit(n)
            inBuf.position(inBuf.position() + n)
            normalizer.queueInput(slice)
            drainFloats(normalizer, outFloats)
            fedFrames += n / 8
            if (!askedForB && fedFrames >= framesA + 19_200) {
                // Late main-thread setGainDb(-18f, songId = "song-B") must be accepted now that songId advanced to song-B
                normalizer.setGainDb(-18f, glideSec = 0.02f, songId = "song-B")
                askedForB = true
            }
        }
        normalizer.queueEndOfStream()
        drainFloats(normalizer, outFloats)

        assertEquals((framesA + framesB) * 2, outFloats.size)
        val peakA = outFloats.subList(2000, framesA * 2 - 2000).maxOf { abs(it) }
        val peakBStart = outFloats.subList((framesA + 15_000) * 2, (framesA + 17_500) * 2).maxOf { abs(it) }
        val peakBLate = outFloats.subList(outFloats.size - 4000, outFloats.size).maxOf { abs(it) }

        assertTrue("Expected song-A peak near 0.40, got $peakA", peakA in 0.38f..0.42f)
        // After -12 dB (0.251x) -> ~0.10 once 80ms glide settles
        assertTrue("Gapless transition to song-B must apply -12 dB songGainDb without flush(), got $peakBStart", peakBStart in 0.08f..0.13f)
        // After setGainDb(-18 dB, songId = "song-B") (0.126x) -> ~0.05
        assertTrue("setGainDb for song-B must not be blocked by stale song-A id, got $peakBLate", peakBLate in 0.04f..0.065f)
    }

    @Test
    fun rawLoudnessMeterProcessor_sameFormatGaplessSeparatesSongsWithoutContamination() {
        val rate = 48_000
        val durUs = 3_000_000L // 3 seconds per track
        val timeline = twoSongTimeline("loud-A", durUs, "quiet-B", durUs)

        val meter = RawLoudnessMeterProcessor()
        val measuredBySong = linkedMapOf<String, MutableList<Float>>()
        meter.shouldLiveMeasure = { true }
        meter.onLiveLoudness = { id, lufs, _, _ ->
            measuredBySong.getOrPut(id) { mutableListOf() }.add(lufs)
        }
        meter.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        meter.flush(
            AudioProcessor.StreamMetadata.Builder()
                .setTimeline(timeline)
                .setPeriodUid("uid-loud-A")
                .setPositionOffsetUs(0L)
                .build()
        )
        meter.timelineChanged(timeline)

        // Feed 3s loud (0.5 amp ≈ -6 LUFS) then 3s quiet (0.05 amp ≈ -26 LUFS) continuously without flush()
        val chunkFrames = 4800 // 100 ms
        repeat(30) {
            val buf = stereoSine16Buffer(chunkFrames, amp = 0.5)
            meter.queueInput(buf)
            meter.getOutput()
        }
        repeat(30) {
            val buf = stereoSine16Buffer(chunkFrames, amp = 0.05)
            meter.queueInput(buf)
            meter.getOutput()
        }
        meter.queueEndOfStream()

        val loudList = measuredBySong["loud-A"]
        val quietList = measuredBySong["quiet-B"]
        assertNotNull("Expected live LUFS checkpoints for loud-A", loudList)
        assertNotNull("Expected live LUFS checkpoints for quiet-B after same-format gapless transition", quietList)

        val lufsA = loudList!!.last()
        val lufsB = quietList!!.last()
        val diff = lufsA - lufsB
        assertTrue("Expected ~20 LU separation without song contamination (A=$lufsA, B=$lufsB, diff=$diff)", diff in 17.5f..22.5f)
    }

    @Test
    fun floatInternalBus_preservesEqBoostHeadroomBeforeNormalizerAttenuation() {
        val rate = 48_000
        val inFmt = AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT)

        val floatBus = Pcm16ToFloatProcessor()
        val eq = ParametricEqProcessor().apply {
            configure(EqProfile(name = "Boost12", preampDb = 12.0, filters = listOf(EqFilter(EqFilter.Type.PEAK, 1000.0, 0.0, 0.7))), strength = 1f)
        }
        val spatial = SpatialAudioProcessor(softLimitFloat = false).apply { configure(false, 0f) }
        val normalizer = NormalizerProcessor(outputPcm16 = true).apply { setGainDb(-12f, glideSec = 0.01f) }

        val fmt1 = floatBus.configure(inFmt)
        assertEquals(C.ENCODING_PCM_FLOAT, fmt1.encoding)
        val fmt2 = eq.configure(fmt1)
        assertEquals(C.ENCODING_PCM_FLOAT, fmt2.encoding)
        val fmt3 = spatial.configure(fmt2)
        assertEquals(C.ENCODING_PCM_FLOAT, fmt3.encoding)
        val fmtOut = normalizer.configure(fmt3)
        assertEquals(C.ENCODING_PCM_16BIT, fmtOut.encoding)

        listOf(floatBus, eq, spatial, normalizer).forEach { it.flush(AudioProcessor.StreamMetadata.Builder().build()) }

        // Input amplitude 0.65 (21299) + 12 dB EQ boost (= 2.59x, > 0 dBFS in 16-bit) - 12 dB normalizer cut (= 0.65x)
        val frames = 4800
        val inBuf = stereoSine16Buffer(frames, amp = 0.65)
        val outShorts = mutableListOf<Short>()
        floatBus.queueInput(inBuf)
        while (true) {
            val b = floatBus.getOutput()
            if (!b.hasRemaining()) break
            eq.queueInput(b)
            while (true) {
                val eqOut = eq.getOutput()
                if (!eqOut.hasRemaining()) break
                spatial.queueInput(eqOut)
                while (true) {
                    val spOut = spatial.getOutput()
                    if (!spOut.hasRemaining()) break
                    normalizer.queueInput(spOut)
                    drainShorts(normalizer, outShorts)
                }
            }
        }
        normalizer.queueEndOfStream()
        drainShorts(normalizer, outShorts)
        assertEquals(frames * 2, outShorts.size)

        // Check steady-state tail after initial lookahead fill
        val steadyPeak = outShorts.subList(outShorts.size / 2, outShorts.size).maxOf { abs(it.toInt()) }
        val hardClipped = outShorts.subList(outShorts.size / 2, outShorts.size).count { abs(it.toInt()) >= 32767 }
        assertEquals("Float bus + attenuating normalizer must have zero 16-bit hard clipping", 0, hardClipped)
        // Without float bus, softGuard16 in ParametricEq would crush 2.59x down to <1.0 then normalizer cuts to ~0.25 (<8200).
        // With 32-bit float bus, full unclipped 0.65 amplitude (~21299) survives 1:1!
        assertTrue("Expected unclipped full-headroom peak ~21299 (+/-800), got $steadyPeak", steadyPeak in 20_500..22_100)
    }

    @Test
    fun skipFadeRules_fadingNeverExceedsFullScaleSum() {
        val rules = SkipFadeRules { CrossfadeCurve.EQUAL_POWER }
        rules.start(now = 0L, target = 1, warm = true)

        // Transition LOADING -> FADING
        val startStep = rules.step(SkipNow(now = 50L, mainPlaying = true, mainWants = true, mainIndex = 0, mainPos = 10_000L, headPlaying = true, headPos = 0L))
        assertEquals(0f, startStep.headVolume ?: -1f, 1e-4f)

        var maxSum = 0f
        var sawEarlyHold = false
        var sawEnd = false
        for (t in 100L..6200L step 50L) {
            val step = rules.step(
                SkipNow(
                    now = t,
                    mainPlaying = true,
                    mainWants = true,
                    mainIndex = 0,
                    mainPos = 10_000L + t,
                    headPlaying = true,
                    headPos = t,
                    mainDb = -14f,
                    headDb = -14f,
                )
            )
            val hv = step.headVolume
            val mv = step.mainVolume
            if (hv != null && mv != null) {
                val sum = hv + mv
                if (sum > maxSum) maxSum = sum
                if (t < 1800L && mv > hv) sawEarlyHold = true
            }
            if (step.moveMs != null) {
                sawEnd = true
                assertEquals(1f, step.headVolume ?: 0f, 1e-4f)
                assertEquals(0f, step.mainVolume ?: 1f, 1e-4f)
                break
            }
        }
        assertTrue("Skip-blend must hold outgoing song louder early while capping dual-player sum <= 1.0 (maxSum=$maxSum)", maxSum <= 1.0002f)
        assertTrue("Expected early hold where main > head before HOLD_SHARE", sawEarlyHold)
        assertTrue("Expected fade to complete and move main player", sawEnd)
    }

    @Test
    fun vocalStemSoftGuard_andLevelMeterGating() {
        // VocalStemProcessor soft guard passes linear below -0.5 dBFS and bounds 4.0x spikes smoothly below 1.0
        assertEquals(0.5f, VocalStemProcessor.softGuard16(0.5f), 1e-6f)
        assertEquals(-0.9f, VocalStemProcessor.softGuard16(-0.9f), 1e-6f)
        val guarded = VocalStemProcessor.softGuard16(4.0f)
        assertTrue("Extreme phase overshoot must stay < 0.998 (got $guarded)", guarded in 0.945f..0.998f)
        assertTrue("Negative extreme must stay > -0.998", VocalStemProcessor.softGuard16(-4.0f) in -0.998f..-0.945f)

        // Inactive LevelMeter performs pass-through without populating RMS dB or moving caller expectation
        var isActive = false
        val meter = LevelMeter(active = { isActive })
        meter.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        meter.flush(AudioProcessor.StreamMetadata.Builder().build())

        val bufInactive = stereoSine16Buffer(9600, amp = 0.5) // 200 ms (> 150 ms READY_S)
        val originalBytes = ByteArray(bufInactive.remaining()).also {
            bufInactive.duplicate().get(it)
        }
        meter.queueInput(bufInactive)
        assertEquals(0, bufInactive.remaining())
        val outInactive = meter.getOutput()
        val actualBytes = ByteArray(outInactive.remaining()).also { outInactive.get(it) }
        assertTrue("Inactive LevelMeter must pass audio bit-exact", originalBytes.contentEquals(actualBytes))
        assertTrue("Inactive LevelMeter must stay NaN (not measuring)", meter.db.isNaN())

        // Active LevelMeter computes accurate dBFS without allocating duplicate
        isActive = true
        val bufActive = stereoSine16Buffer(12_000, amp = 0.5) // 250 ms
        meter.queueInput(bufActive)
        meter.getOutput()
        // 0.5 amplitude sine RMS is 0.5 / sqrt(2) = -9.03 dBFS
        assertFalse(meter.db.isNaN())
        assertTrue("Expected ~-9.03 dBFS for 0.5 sine, got ${meter.db}", meter.db in -9.6f..-8.5f)
    }

    @Test
    fun floatRequest_respectsDynamicLosslessFlag() {
        val flac24 = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_FLAC)
            .setPcmEncoding(C.ENCODING_PCM_24BIT)
            .build()
        val flac16 = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_FLAC)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .build()
        val opus = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_OPUS)
            .setPcmEncoding(C.ENCODING_PCM_FLOAT)
            .build()

        assertTrue(FloatRequest.asks(flac24, lossless = true))
        assertFalse(FloatRequest.asks(flac24, lossless = false))
        assertFalse(FloatRequest.asks(flac16, lossless = true))
        assertFalse(FloatRequest.asks(opus, lossless = true))
    }
}
