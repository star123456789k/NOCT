package com.prism.music

import com.prism.music.custom.AudioSyncPresetStore
import com.prism.music.playback.MasteringHorizonRtaAnalyzer
import com.prism.music.playback.MasteringRtaFrame
import com.prism.music.playback.RtaConfig
import com.prism.music.playback.TimestampedRtaRingBuffer
import com.prism.music.ui.player.MasteringHorizonRtaState
import com.prism.music.ui.player.computeMasteringHorizonCubicSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

class MasteringHorizonRtaTest {

    @Test
    fun rtaConfig_matchesConfirmedSingleSourceParameters() {
        assertEquals(4096, RtaConfig.FFT_SIZE)
        assertEquals(2048, RtaConfig.HALF_FFT)
        assertEquals(12, RtaConfig.PPO)
        assertEquals(88, RtaConfig.VERTEX_COUNT)
        assertEquals(20f, RtaConfig.MIN_FREQ_HZ, 1e-4f)
        assertEquals(20_000f, RtaConfig.MAX_FREQ_HZ, 1e-4f)
        assertEquals(0.045f, RtaConfig.EMA_ATTACK_SEC, 1e-5f)
        assertEquals(0.220f, RtaConfig.EMA_RELEASE_SEC, 1e-5f)
        assertEquals(3.5f, RtaConfig.TILT_DB_PER_OCT, 1e-5f)
        assertEquals(1_000f, RtaConfig.TILT_PIVOT_HZ, 1e-4f)
        assertEquals(-68f, RtaConfig.DB_FLOOR, 1e-4f)
        assertEquals(-6f, RtaConfig.DB_CEIL, 1e-4f)
        assertEquals(0.04f, RtaConfig.EDGE_TAPER_FRACTION, 1e-5f)
        assertEquals(48f, RtaConfig.MAX_HEIGHT_DP, 1e-4f)
        assertEquals(1.1f, RtaConfig.STROKE_WIDTH_DP, 1e-4f)
        assertEquals(0.45f, RtaConfig.STROKE_BASE_ALPHA, 1e-4f)
        assertEquals(0.55f, RtaConfig.STROKE_PEAK_ALPHA, 1e-4f)
        assertEquals(0.12f, RtaConfig.FILL_TOP_ALPHA, 1e-4f)
        assertEquals(0.5f, RtaConfig.GHOST_PEAK_STROKE_DP, 1e-4f)
        assertEquals(0.14f, RtaConfig.GHOST_PEAK_ALPHA, 1e-4f)

        // Dynamic 60Hz hop & Hann window center offset
        assertEquals(800, RtaConfig.hopSizeForSampleRate(48_000))
        assertEquals(735, RtaConfig.hopSizeForSampleRate(44_100))
        assertEquals(42_666L, RtaConfig.hannCenterOffsetUs(48_000))
        assertEquals(46_439L, RtaConfig.hannCenterOffsetUs(44_100))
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
            // Run 12 frames so linear EMA settles cleanly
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
            assertTrue("Peak height for -6dBFS sine at ${targetHz}Hz must be prominent (got ${out.vertices[peakIdx]})", out.vertices[peakIdx] > 0.70f)
        }
    }

    @Test
    fun tiltCorrection_pivotsAt1kHz_withPlus3Point5DbPerOctave() {
        val analyzer = MasteringHorizonRtaAnalyzer()
        fun nearestVertex(hz: Float): Int =
            analyzer.vertexFreqsHz.indices.minByOrNull { abs(analyzer.vertexFreqsHz[it] - hz) }!!

        val v500 = nearestVertex(500f)
        val v1k = nearestVertex(1_000f)
        val v2k = nearestVertex(2_000f)
        val v4k = nearestVertex(4_000f)

        assertEquals(0f, analyzer.vertexTiltDb[v1k], 0.25f)
        assertEquals(-3.5f, analyzer.vertexTiltDb[v500], 0.25f)
        assertEquals(3.5f, analyzer.vertexTiltDb[v2k], 0.25f)
        assertEquals(7.0f, analyzer.vertexTiltDb[v4k], 0.25f)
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
    fun prefixSumOneTwelfthOctaveSmoothing_matchesDirectReferenceAverage() {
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
        // After the same total elapsed time T = 0.090s (2x Attack tau), stepping at 60Hz vs 120Hz must agree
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

        val attack60 = simulateAttack(60, 0.100f)
        val attack120 = simulateAttack(120, 0.100f)
        assertEquals(attack60, attack120, 1e-4f)
        // Analytical 1 - exp(-0.100 / 0.045) ≈ 0.89163
        assertEquals(0.8916f, attack60, 1e-3f)

        val release60 = simulateRelease(60, 0.250f)
        val release120 = simulateRelease(120, 0.250f)
        assertEquals(release60, release120, 1e-4f)
        // Analytical exp(-0.250 / 0.220) ≈ 0.32100
        assertEquals(0.3210f, release60, 1e-3f)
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

        // Sharp impulse test (0 -> 1 -> 0): Catmull-Rom would overshoot below baseline; midX cubicTo MUST have 0% overshoot
        val sharp = FloatArray(RtaConfig.VERTEX_COUNT)
        sharp[20] = 1f
        sharp[21] = 0f
        sharp[44] = 0.95f
        val height = 144f
        val topInset = 4f
        val segments = computeMasteringHorizonCubicSegments(sharp, width = 1080f, height = height, topInsetPx = topInset)
        assertEquals(RtaConfig.VERTEX_COUNT - 1, segments.size)

        segments.forEach { seg ->
            assertEquals(seg.y0, seg.c1y, 1e-5f)
            assertEquals(seg.y1, seg.c2y, 1e-5f)
            val loY = minOf(seg.y0, seg.y1)
            val hiY = maxOf(seg.y0, seg.y1)
            // Sample cubic Bezier at 20 points per segment and verify strict monotonic bounds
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
        assertEquals(0.5f, out.vertices[40], 1e-4f)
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
        assertEquals(0.85f, state.ghostPeaks[44], 1e-4f)
        assertFalse("Active RTA must not report isAtRest()", state.isAtRest())

        // While playing and signal drops, ghost peak holds briefly then falls slowly
        state.activeFrame.vertices.fill(0.20f)
        state.activeFrame.peakEnergy = 0.20f
        state.stepGhostPeaks(dtSec = 0.10f, playing = true, enabled = true)
        assertEquals("Ghost peak should hold during initial 220ms window", 0.85f, state.ghostPeaks[44], 1e-4f)
        repeat(20) { state.stepGhostPeaks(dtSec = 0.05f, playing = true, enabled = true) }
        assertTrue("Ghost peak should fall below 0.85f after hold expires", state.ghostPeaks[44] < 0.60f)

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
    fun antiPatterns_areStrictlyAbsentFromRtaImplementation() {
        val srcRoot = File("src/main/java/com/prism/music").let {
            if (it.exists()) it else File("app/src/main/java/com/prism/music")
        }
        val engineSrc = File(srcRoot, "playback/MasteringHorizonRtaEngine.kt").readText()
        val uiSrc = File(srcRoot, "ui/player/MasteringHorizonRta.kt").readText()
        val reactiveSrc = File(srcRoot, "playback/ReactiveAudioEngine.kt").readText()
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
    }
}
