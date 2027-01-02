package com.prism.music

import com.prism.music.custom.AudioSyncPresetStore
import com.prism.music.playback.MasteringHorizonRtaAnalyzer
import com.prism.music.playback.MasteringRtaFrame
import com.prism.music.playback.RtaConfig
import com.prism.music.playback.TimestampedRtaRingBuffer
import com.prism.music.ui.player.MasteringHorizonRtaState
import com.prism.music.ui.player.computeMasteringHorizonCubicSegments
import com.prism.music.ui.player.computeRtaStageHeightDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

class MasteringHorizonRtaTest {

    @Test
    fun rtaConfig_matchesConfirmedV2SingleSourceParameters() {
        assertEquals(4096, RtaConfig.FFT_SIZE)
        assertEquals(2048, RtaConfig.HALF_FFT)
        assertEquals(14, RtaConfig.PPO)
        assertEquals(148, RtaConfig.VERTEX_COUNT)
        assertEquals(20f, RtaConfig.MIN_FREQ_HZ, 1e-4f)
        assertEquals(20_000f, RtaConfig.MAX_FREQ_HZ, 1e-4f)
        assertEquals(0.020f, RtaConfig.EMA_ATTACK_SEC, 1e-5f)
        assertEquals(0.170f, RtaConfig.EMA_RELEASE_SEC, 1e-5f)
        assertEquals(3.8f, RtaConfig.TILT_DB_PER_OCT, 1e-5f)
        assertEquals(1_000f, RtaConfig.TILT_PIVOT_HZ, 1e-4f)
        assertEquals(-48f, RtaConfig.DB_FLOOR, 1e-4f)
        assertEquals(-8f, RtaConfig.DB_CEIL, 1e-4f)
        assertEquals(40f, RtaConfig.DB_RANGE, 1e-4f)
        assertEquals(1.40f, RtaConfig.DYNAMIC_GAMMA, 1e-4f)
        assertEquals(0.85f, RtaConfig.SOFT_LIMIT_KNEE, 1e-4f)
        assertEquals(0.35f, RtaConfig.AUTO_GAIN_ATTACK_SEC, 1e-4f)
        assertEquals(2.0f, RtaConfig.AUTO_GAIN_RELEASE_SEC, 1e-4f)
        assertEquals(-64f, RtaConfig.AUTO_GAIN_SILENCE_GATE_DB, 1e-4f)
        assertEquals(0.012f, RtaConfig.EDGE_TAPER_FRACTION, 1e-5f)
        val idx16k = (RtaConfig.logFreqNormalizedX(16_000f) * (RtaConfig.VERTEX_COUNT - 1)).toInt()
        assertEquals(1.0f, RtaConfig.edgeTaperGain(idx16k), 1e-5f)
        assertEquals(155f, RtaConfig.MAX_HEIGHT_DP, 1e-4f)
        assertEquals(112f, RtaConfig.WIDE_MAX_HEIGHT_DP, 1e-4f)
        assertEquals(14f, RtaConfig.OPUS_CLEARANCE_DP, 1e-4f)
        assertEquals(1.1f, RtaConfig.STROKE_WIDTH_DP, 1e-4f)
        assertEquals(0.45f, RtaConfig.STROKE_BASE_ALPHA, 1e-4f)
        assertEquals(0.55f, RtaConfig.STROKE_PEAK_ALPHA, 1e-4f)
        assertEquals(0.12f, RtaConfig.FILL_TOP_ALPHA, 1e-4f)
        assertEquals(0.00f, RtaConfig.FILL_BOTTOM_ALPHA, 1e-4f)
        assertEquals(0.45f, RtaConfig.CONTROL_HALO_ALPHA, 1e-4f)
        assertEquals(10f, RtaConfig.CONTROL_HALO_BLUR_DP, 1e-4f)
        assertEquals(0.5f, RtaConfig.GHOST_PEAK_STROKE_DP, 1e-4f)
        assertEquals(0.14f, RtaConfig.GHOST_PEAK_ALPHA, 1e-4f)
        assertEquals(-62f, RtaConfig.SILENCE_GATE_DB, 1e-4f)
        assertEquals(320, RtaConfig.MORPH_DURATION_MS)
        assertEquals(0.3f, RtaConfig.SHEET_PAUSE_THRESHOLD, 1e-4f)
        assertEquals(1_500L, RtaConfig.LYRICS_SCROLL_RESTORE_MS)

        // Dynamic 60Hz hop & Hann window center offset
        assertEquals(800, RtaConfig.hopSizeForSampleRate(48_000))
        assertEquals(735, RtaConfig.hopSizeForSampleRate(44_100))
        assertEquals(42_666L, RtaConfig.hannCenterOffsetUs(48_000))
        assertEquals(46_439L, RtaConfig.hannCenterOffsetUs(44_100))
    }

    @Test
    fun softLimiterAndDynamicExpansion_carveValleysAndNeverFlatClip() {
        val knee = RtaConfig.SOFT_LIMIT_KNEE
        // Below or equal to knee: exact linear pass-through
        assertEquals(0f, RtaConfig.softLimit(0f), 1e-6f)
        assertEquals(0.42f, RtaConfig.softLimit(0.42f), 1e-6f)
        assertEquals(knee, RtaConfig.softLimit(knee), 1e-6f)

        // C1 slope continuity right at the knee: right derivative ≈ 1.0
        val eps = 1e-4f
        val slopeRight = (RtaConfig.softLimit(knee + eps) - RtaConfig.softLimit(knee)) / eps
        assertEquals(1.0f, slopeRight, 1e-2f)

        // Strictly monotonic & asymptotically below 1.0f even on extreme hot peaks
        val y1 = RtaConfig.softLimit(0.95f)
        val y2 = RtaConfig.softLimit(1.15f)
        val y3 = RtaConfig.softLimit(1.60f)
        assertTrue("y1=$y1 must exceed knee", y1 > knee)
        assertTrue("softLimit must stay strictly monotonic ($y1 < $y2 < $y3)", y1 < y2 && y2 < y3)
        assertTrue("Hot peak y3=$y3 must compress below 1.0f without flat-top clipping", y3 < 1.0f)

        // Nonlinear dynamic expansion pow(1.40) deepens valleys relative to linear
        val midShaped = RtaConfig.shapeDynamicHeight(0.50f)
        assertEquals(0.50.pow(1.40).toFloat(), midShaped, 1e-4f)
        assertTrue("Mid valley ($midShaped) must sit deeper than linear 0.50f", midShaped < 0.42f)

        // Hot rawNorm > 1.0f enters soft limiter cleanly and stays < 1.0f
        val hot1 = RtaConfig.shapeDynamicHeight(1.00f)
        val hot2 = RtaConfig.shapeDynamicHeight(1.25f)
        assertTrue("hot1=$hot1 must enter soft compression zone (> 0.85)", hot1 in 0.90f..0.99f)
        assertTrue("hot2=$hot2 must exceed hot1 without flat clipping", hot2 > hot1 && hot2 < 1.0f)
    }

    @Test
    fun gentleTwoSecondAutoGain_liftsQuietTracks_tamesLoudTracks_andGatesSilence() {
        val sr = 48_000
        val hop = RtaConfig.hopSizeForSampleRate(sr)
        val ringMask = RtaConfig.FFT_SIZE - 1
        val analyzer = MasteringHorizonRtaAnalyzer()
        val out = MasteringRtaFrame()

        // 1. Quiet jazz/acoustic sine (~-26 dBFS @ 1kHz, amplitude = 10^(-26/20) ≈ 0.05012)
        val quietAmp = 10.0.pow(-26.0 / 20.0)
        val quietRing = FloatArray(RtaConfig.FFT_SIZE) { n ->
            (quietAmp * sin(2.0 * PI * 1_000.0 * n / sr)).toFloat()
        }
        // Frame 6 (EMA settled, auto-gain barely started moving)
        repeat(6) { idx ->
            analyzer.processCircularWindow(quietRing, ringMask, 0, sr, hop, idx * 16_667L, out)
        }
        val earlyQuietPeak = out.peakEnergy
        // Advance ~4 seconds (240 frames @ 60Hz) so 2-second gentle auto-gain lifts track cleanly into 70..98%
        repeat(240) { idx ->
            analyzer.processCircularWindow(quietRing, ringMask, 0, sr, hop, (idx + 6) * 16_667L, out)
        }
        val settledQuietPeak = out.peakEnergy
        assertTrue(
            "2s Auto-Gain must lift quiet -26dBFS track (early=$earlyQuietPeak -> settled=$settledQuietPeak)",
            settledQuietPeak > earlyQuietPeak + 0.18f && settledQuietPeak in 0.70f..0.98f,
        )
        assertTrue(
            "Auto-Gain offset on quiet track must be positive and capped <= +18dB (got ${analyzer.currentAutoGainOffsetDb})",
            analyzer.currentAutoGainOffsetDb in 8f..RtaConfig.AUTO_GAIN_MAX_OFFSET_DB,
        )

        // 2. Silence gate (< -64 dBFS): feeding digital silence must freeze Auto-Gain (zero noise-floor pumping)
        val offsetBeforeSilence = analyzer.currentAutoGainOffsetDb
        val silenceRing = FloatArray(RtaConfig.FFT_SIZE)
        repeat(90) { idx ->
            analyzer.processCircularWindow(silenceRing, ringMask, 0, sr, hop, (idx + 200) * 16_667L, out)
        }
        assertEquals(
            "Silence below -64dBFS must freeze Auto-Gain offset instead of boosting noise",
            offsetBeforeSilence,
            analyzer.currentAutoGainOffsetDb,
            1.5f,
        )

        // 3. Loud rock chorus (-4 dBFS @ 1kHz, amplitude ≈ 0.631): Auto-Gain pulls down softly, peak stays < 1.0f
        analyzer.reset()
        assertEquals(0f, analyzer.currentAutoGainOffsetDb, 1e-5f)
        val loudAmp = 10.0.pow(-4.0 / 20.0)
        val loudRing = FloatArray(RtaConfig.FFT_SIZE) { n ->
            (loudAmp * sin(2.0 * PI * 1_000.0 * n / sr)).toFloat()
        }
        repeat(60) { idx ->
            analyzer.processCircularWindow(loudRing, ringMask, 0, sr, hop, idx * 16_667L, out)
        }
        assertTrue(
            "Loud -4dBFS track must keep Auto-Gain offset negative within [-6, 0] dB (got ${analyzer.currentAutoGainOffsetDb})",
            analyzer.currentAutoGainOffsetDb in RtaConfig.AUTO_GAIN_MIN_OFFSET_DB..0f,
        )
        assertTrue(
            "Loud -4dBFS track must fill 75..99% via tanh soft limiter without clipping (got ${out.peakEnergy})",
            out.peakEnergy in 0.75f..0.999f,
        )
    }

    @Test
    fun radix2Fft4096_locates100Hz_1kHz_10kHz_sinePeaksAccurately() {
        val sr = 48_000
        val hop = RtaConfig.hopSizeForSampleRate(sr)
        val ringMask = RtaConfig.FFT_SIZE - 1
        val analyzer = MasteringHorizonRtaAnalyzer()
        val out = MasteringRtaFrame()

        listOf(100f, 1_000f, 10_000f).forEach { targetHz ->
            analyzer.reset()
            val ring = FloatArray(RtaConfig.FFT_SIZE) { n ->
                (0.5 * sin(2.0 * PI * targetHz * n / sr)).toFloat()
            }
            // Run 12 frames so fast 20ms linear EMA settles cleanly
            repeat(12) { frameIdx ->
                analyzer.processCircularWindow(
                    ring = ring,
                    ringMask = ringMask,
                    startIdx = 0,
                    sampleRate = sr,
                    hopSamples = hop,
                    centerTimestampUs = frameIdx * 16_667L,
                    out = out,
                )
            }
            val peakIdx = out.vertices.indices.maxByOrNull { out.vertices[it] } ?: -1
            assertTrue("Peak vertex index must be valid for ${targetHz}Hz", peakIdx in 1 until RtaConfig.VERTEX_COUNT - 1)
            val detectedHz = analyzer.vertexFreqsHz[peakIdx]
            val octError = abs(ln((detectedHz / targetHz).toDouble()) / ln(2.0))
            assertTrue(
                "Detected peak ${detectedHz}Hz for ${targetHz}Hz sine must be within 1/6 octave (err=$octError)",
                octError < (1.0 / 6.0),
            )
            assertTrue("Peak height for -6dBFS sine at ${targetHz}Hz must be prominent (got ${out.vertices[peakIdx]})", out.vertices[peakIdx] > 0.60f)
        }
    }

    @Test
    fun tiltCorrection_pivotsAt1kHz_withPlus3Point8DbPerOctave() {
        val analyzer = MasteringHorizonRtaAnalyzer()
        fun nearestVertex(hz: Float): Int =
            analyzer.vertexFreqsHz.indices.minByOrNull { abs(analyzer.vertexFreqsHz[it] - hz) }!!

        val v500 = nearestVertex(500f)
        val v1k = nearestVertex(1_000f)
        val v2k = nearestVertex(2_000f)
        val v4k = nearestVertex(4_000f)

        assertEquals(0f, analyzer.vertexTiltDb[v1k], 0.20f)
        assertEquals(-3.8f, analyzer.vertexTiltDb[v500], 0.20f)
        assertEquals(3.8f, analyzer.vertexTiltDb[v2k], 0.20f)
        assertEquals(7.6f, analyzer.vertexTiltDb[v4k], 0.20f)
    }

    @Test
    fun dualXAxisMapping_usesLinearInterpForLowFreq_andPeakMaxForHighFreq() {
        val sr = 48_000
        val analyzer = MasteringHorizonRtaAnalyzer()
        analyzer.ensureTables(sr)

        // Low-frequency vertices (20..120Hz) have bin spacing < 1 bin per vertex -> linear interpolation
        assertTrue("20Hz vertex must use low-freq linear interpolation", analyzer.isLinearInterpVertex(0, sr))
        val idx80Hz = analyzer.vertexFreqsHz.indices.minByOrNull { abs(analyzer.vertexFreqsHz[it] - 80f) }!!
        assertTrue("80Hz vertex must use low-freq linear interpolation", analyzer.isLinearInterpVertex(idx80Hz, sr))

        // High-frequency vertices (2kHz..20kHz) span multiple FFT bins -> Peak Max
        val idx4kHz = analyzer.vertexFreqsHz.indices.minByOrNull { abs(analyzer.vertexFreqsHz[it] - 4_000f) }!!
        val idx12kHz = analyzer.vertexFreqsHz.indices.minByOrNull { abs(analyzer.vertexFreqsHz[it] - 12_000f) }!!
        assertFalse("4kHz vertex must use high-freq Peak Max", analyzer.isLinearInterpVertex(idx4kHz, sr))
        assertFalse("12kHz vertex must use high-freq Peak Max", analyzer.isLinearInterpVertex(idx12kHz, sr))
    }

    @Test
    fun prefixSumOneFourteenthOctaveSmoothing_concentratesMultiTonePeaks() {
        val sr = 48_000
        val hop = RtaConfig.hopSizeForSampleRate(sr)
        val analyzer = MasteringHorizonRtaAnalyzer()
        val out = MasteringRtaFrame()

        // Multi-tone signal across low/mid/high frequencies
        val ring = FloatArray(RtaConfig.FFT_SIZE) { n ->
            (0.25 * sin(2.0 * PI * 330.0 * n / sr) +
                0.30 * sin(2.0 * PI * 2_400.0 * n / sr) +
                0.20 * sin(2.0 * PI * 9_600.0 * n / sr)).toFloat()
        }
        analyzer.processCircularWindow(ring, RtaConfig.FFT_SIZE - 1, 0, sr, hop, 0L, out)

        // Verify smoothed power is non-negative, finite, and concentrated around tone bins
        val bin2400 = (2_400.0 * RtaConfig.FFT_SIZE / sr).roundToInt()
        val binQuiet = (5_800.0 * RtaConfig.FFT_SIZE / sr).roundToInt()
        assertTrue("Smoothed power around 2.4kHz tone must be strong", analyzer.smoothedPowerAt(bin2400) > 1e-3f)
        assertTrue(
            "Smoothed power in quiet 5.8kHz gap must stay orders of magnitude lower",
            analyzer.smoothedPowerAt(binQuiet) < analyzer.smoothedPowerAt(bin2400) * 1e-3f,
        )
    }

    @Test
    fun dtIndependentAsymmetricEma_matchesAcross60fpsAnd120fps() {
        fun simulateAttack(stepHz: Int, totalSec: Float): Float {
            val steps = (stepHz * totalSec).roundToInt()
            val dt = 1f / stepHz
            val alpha = RtaConfig.emaAlpha(dt, RtaConfig.EMA_ATTACK_SEC)
            var v = 0f
            repeat(steps) { v += (1f - v) * alpha }
            return v
        }

        fun simulateRelease(stepHz: Int, totalSec: Float): Float {
            val steps = (stepHz * totalSec).roundToInt()
            val dt = 1f / stepHz
            val alpha = RtaConfig.emaAlpha(dt, RtaConfig.EMA_RELEASE_SEC)
            var v = 1f
            repeat(steps) { v += (0f - v) * alpha }
            return v
        }

        val attack60 = simulateAttack(60, 0.050f)
        val attack120 = simulateAttack(120, 0.050f)
        assertEquals(attack60, attack120, 1e-4f)
        // Analytical 1 - exp(-0.050 / 0.020) ≈ 0.91792
        assertEquals((1.0 - exp(-0.050 / 0.020)).toFloat(), attack60, 1e-3f)

        val release60 = simulateRelease(60, 0.250f)
        val release120 = simulateRelease(120, 0.250f)
        assertEquals(release60, release120, 1e-4f)
        // Analytical exp(-0.250 / 0.170) ≈ 0.22979
        assertEquals(exp(-0.250 / 0.170).toFloat(), release60, 1e-3f)
        assertTrue("Attack must respond significantly faster than Release", (1f - attack60) < release60)
    }

    @Test
    fun edgeCosineTaper_and_midXCubicBezier_guaranteeZeroOvershoot() {
        // 4% outer cosine taper: exact 0 at ends, symmetric, 1f in interior
        assertEquals(0f, RtaConfig.edgeTaperGain(0), 1e-6f)
        assertEquals(0f, RtaConfig.edgeTaperGain(RtaConfig.VERTEX_COUNT - 1), 1e-6f)
        assertEquals(1f, RtaConfig.edgeTaperGain(RtaConfig.VERTEX_COUNT / 2), 1e-6f)
        assertEquals(
            RtaConfig.edgeTaperGain(1),
            RtaConfig.edgeTaperGain(RtaConfig.VERTEX_COUNT - 2),
            1e-5f,
        )

        // Sharp impulse test (0 -> 1 -> 0): midX cubicTo MUST have 0% overshoot
        val sharp = FloatArray(RtaConfig.VERTEX_COUNT)
        sharp[32] = 1f
        sharp[33] = 0f
        sharp[74] = 0.95f
        val height = 465f
        val topInset = 4.5f
        val segments = computeMasteringHorizonCubicSegments(sharp, width = 1080f, height = height, topInsetPx = topInset)
        assertEquals(RtaConfig.VERTEX_COUNT - 1, segments.size)

        segments.forEach { seg ->
            assertEquals(seg.y0, seg.c1y, 1e-5f)
            assertEquals(seg.y1, seg.c2y, 1e-5f)
            val loY = minOf(seg.y0, seg.y1)
            val hiY = maxOf(seg.y0, seg.y1)
            for (s in 0..20) {
                val t = s / 20f
                val u = 1f - t
                val y = u * u * u * seg.y0 +
                    3f * u * u * t * seg.c1y +
                    3f * u * t * t * seg.c2y +
                    t * t * t * seg.y1
                assertTrue("Bezier Y=$y must stay within [$loY, $hiY]", y in (loY - 1e-4f)..(hiY + 1e-4f))
                assertTrue("Bezier Y=$y must never dip below baseline=$height", y <= height + 1e-4f)
                assertTrue("Bezier Y=$y must stay >= topInset=$topInset", y >= topInset - 1e-4f)
            }
        }
    }

    @Test
    fun stageHeightComputation_guarantees14dpClearanceBelowOpus774() {
        // Generous 180dp canvas below OPUS 774 -> capped at 155dp (leaves 25dp >= 14dp)
        val roomy = computeRtaStageHeightDp(rootBottomPx = 2400f, scrubberBottomPx = 1860f, density = 3f, wide = false)
        assertEquals(155f, roomy.value, 1e-3f)

        // Tight 120dp canvas below OPUS 774 -> strictly clamped to 120 - 14 = 106dp
        val tight = computeRtaStageHeightDp(rootBottomPx = 2400f, scrubberBottomPx = 2040f, density = 3f, wide = false)
        assertEquals(106f, tight.value, 1e-3f)

        // Landscape WidePlayer -> capped at 112dp
        val wide = computeRtaStageHeightDp(rootBottomPx = 1080f, scrubberBottomPx = 700f, density = 3f, wide = true)
        assertEquals(112f, wide.value, 1e-3f)
    }

    @Test
    fun timestampedRingBuffer_syncsWithBluetoothOffset_and_invalidatesOnFlush() {
        val ring = TimestampedRtaRingBuffer(capacity = 64, vertexCount = RtaConfig.VERTEX_COUNT)
        val f1 = MasteringRtaFrame().apply {
            timestampUs = 1_000_000L
            peakEnergy = 0.2f
            vertices.fill(0.2f)
        }
        val f2 = MasteringRtaFrame().apply {
            timestampUs = 1_020_000L
            peakEnergy = 0.8f
            vertices.fill(0.8f)
        }
        val mediaHash = "track_rta_1".hashCode()
        ring.publish(f1, mediaIdHash = mediaHash, flushGen = 1)
        ring.publish(f2, mediaIdHash = mediaHash, flushGen = 1)

        // With Bluetooth 250ms offset, playhead at 1,260ms corresponds to synced audio time 1,010ms (midpoint between f1 and f2)
        val syncedMs = AudioSyncPresetStore.applySyncedPosition(positionMs = 1_260L, offsetMs = 250)
        assertEquals(1_010L, syncedMs)
        val out = MasteringRtaFrame()
        assertTrue(ring.sampleAtUs(syncedMs * 1_000L, mediaHash, expectedFlushGen = 1, out = out))
        assertEquals(0.5f, out.vertices[74], 1e-4f)
        assertEquals(0.5f, out.peakEnergy, 1e-4f)

        // Flush generation bump invalidates pre-seek frames immediately
        assertFalse(ring.sampleAtUs(syncedMs * 1_000L, mediaHash, expectedFlushGen = 2, out = out))
    }

    @Test
    fun pauseDecay_and_ghostPeakHold_convergeToExactZeroFor0fpsIdle() {
        val state = MasteringHorizonRtaState()
        state.activeFrame.vertices.fill(0.85f)
        state.activeFrame.peakEnergy = 0.85f
        state.stepGhostPeaks(dtSec = 0.016f, playing = true, enabled = true)
        assertEquals(0.85f, state.ghostPeaks[74], 1e-4f)
        assertFalse("Active RTA must not report isAtRest()", state.isAtRest())

        // While playing and signal drops, ghost peak holds briefly then falls slowly
        state.activeFrame.vertices.fill(0.20f)
        state.activeFrame.peakEnergy = 0.20f
        state.stepGhostPeaks(dtSec = 0.10f, playing = true, enabled = true)
        assertEquals("Ghost peak should hold during initial 220ms window", 0.85f, state.ghostPeaks[74], 1e-4f)
        repeat(20) { state.stepGhostPeaks(dtSec = 0.05f, playing = true, enabled = true) }
        assertTrue("Ghost peak should fall below 0.85f after hold expires", state.ghostPeaks[74] < 0.60f)

        // Pause: decay smoothly and settle to exact 0f within ~500ms so 60fps loop exits to 0fps idle
        repeat(35) { // 35 * 16.67ms ≈ 583ms
            state.activeFrame.decayToSilence(1f / 60f)
            state.stepGhostPeaks(dtSec = 1f / 60f, playing = false, enabled = true)
        }
        assertTrue("Paused RTA + ghost peak must reach exact zero rest for 0fps idle", state.isAtRest())
        assertTrue("All main vertices must be exact 0f at rest", state.activeFrame.vertices.all { it == 0f })
        assertTrue("All ghost peaks must be exact 0f at rest", state.ghostPeaks.all { it == 0f })
    }

    @Test
    fun opticalControlProtection_marqueeLeftFade_andAntiPatterns_areVerified() {
        val srcRoot = File("src/main/java/com/prism/music").let {
            if (it.exists()) it else File("app/src/main/java/com/prism/music")
        }
        val engineSrc = File(srcRoot, "playback/MasteringHorizonRtaEngine.kt").readText()
        val uiSrc = File(srcRoot, "ui/player/MasteringHorizonRta.kt").readText()
        val reactiveSrc = File(srcRoot, "playback/ReactiveAudioEngine.kt").readText()
        val nowPlayingSrc = File(srcRoot, "ui/player/NowPlaying.kt").readText()
        val transportSrc = File(srcRoot, "ui/player/NoctTransportGlyphs.kt").readText()
        val controlsSrc = File(srcRoot, "ui/player/PlayerControls.kt").readText()
        val lyricsSrc = File(srcRoot, "ui/player/PlayerLyrics.kt").readText()
        val obsidianCompSrc = File(srcRoot, "ui/theme/obsidian/ObsidianComponents.kt").readText()

        // Anti-patterns strictly absent
        assertFalse(
            "RTA engine/UI must never request RECORD_AUDIO",
            engineSrc.contains("Manifest.permission.RECORD_AUDIO") ||
                uiSrc.contains("Manifest.permission.RECORD_AUDIO") ||
                reactiveSrc.contains("Manifest.permission.RECORD_AUDIO"),
        )
        assertFalse("Must never use android.media.audiofx.Visualizer", engineSrc.contains("audiofx.Visualizer") || uiSrc.contains("audiofx.Visualizer"))
        assertFalse("Must never force LAYER_TYPE_SOFTWARE", uiSrc.contains("LAYER_TYPE_SOFTWARE"))
        assertFalse("Must never use saveLayerAlpha", uiSrc.contains("saveLayerAlpha"))
        assertTrue("UI must use drawWithCache for zero per-frame allocations", uiSrc.contains(".drawWithCache {"))
        assertTrue("UI must tag full-bleed RTA layer", uiSrc.contains("testTag(\"mastering_horizon_rta\")"))

        // Optical control legibility protection wiring
        assertTrue("NowPlaying must pass dynamic OPUS-cleared maxHeightDp to RTA", nowPlayingSrc.contains("maxHeightDp = rtaMaxHeightDp"))
        assertTrue("NowPlaying must provide LocalRtaOpticalHaloEnabled", nowPlayingSrc.contains("LocalRtaOpticalHaloEnabled provides (!inkLight)"))
        assertTrue("NoctTransportGlyphs must apply Micro Dark Halo", transportSrc.contains(".noctOpticalControlHalo("))
        assertTrue("PlayerControls must apply Micro Dark Halo to bottom & mode glyphs", controlsSrc.contains(".noctOpticalControlHalo("))

        // Marquee lyrics & titles left-edge 16dp fade fix (clipped Offscreen + eased DstOut)
        assertTrue("ProgressScrollingLyricRow must clip inside Offscreen layer", lyricsSrc.contains("compositingStrategy = CompositingStrategy.Offscreen") && lyricsSrc.contains("clip = true"))
        assertTrue("ProgressScrollingLyricRow must erase left/right edges with BlendMode.DstOut", lyricsSrc.contains("blendMode = BlendMode.DstOut"))
        assertTrue("obsidianMarqueeEdgeFade must clip inside Offscreen layer with BlendMode.DstOut", obsidianCompSrc.contains("clip = true") && obsidianCompSrc.contains("blendMode = BlendMode.DstOut"))
    }
}
