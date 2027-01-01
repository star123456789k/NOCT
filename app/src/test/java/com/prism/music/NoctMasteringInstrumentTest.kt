package com.prism.music

import com.prism.music.custom.CustomSettings
import com.prism.music.playback.GlobalMixPostDspCapture
import com.prism.music.playback.MasteringHorizonRtaAnalyzer
import com.prism.music.playback.MasteringRtaFrame
import com.prism.music.playback.PostDspSpectrumProcessor
import com.prism.music.playback.RtaConfig
import com.prism.music.playback.TimestampedRtaRingBuffer
import com.prism.music.ui.player.PlayerVisualMode
import com.prism.music.ui.player.resolveEffectiveGhostPeakEnabled
import com.prism.music.ui.player.resolvePlayerRtaAtmosphereMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Unit & architectural contract tests for NOCT v3.0 Pro Mastering Instrument upgrades:
 * 1. Pre/Post-DSP Dual-Trace RTA (Global Mix Session 0, Trimmed-Median RMS Normalization,
 *    Platinum Boost / Amber Cut Dual-Clip fills, Max-2-Curve Ghost Peak suppression).
 * 2. Bottom Leica/Braun 1-Octave ISO 10-Band + Half-Octave Vernier Log-Scale Hz Ruler.
 */
class NoctMasteringInstrumentTest {

    private val srcRoot: File = listOf(
        File("app/src/main/java/com/prism/music"),
        File("src/main/java/com/prism/music"),
    ).first { it.isDirectory }

    private fun readSrc(rel: String): String = File(srcRoot, rel).readText()

    @Test
    fun bottomLogHzRuler_enforcesExact1OctaveUniformSpacingAndHalfOctaveVernierTicks() {
        val majors = RtaConfig.MAJOR_OCTAVE_TICKS
        assertEquals(10, majors.size)
        assertEquals(
            listOf("31", "63", "125", "250", "500", "1K", "2K", "4K", "8K", "16K"),
            majors.map { it.label },
        )

        val expectedOctaveStep = (log10(2.0) / 3.0).toFloat() // 0.10034333f
        for (i in 0 until majors.lastIndex) {
            val gap = majors[i + 1].normalizedX - majors[i].normalizedX
            assertEquals(
                "Consecutive major octave ticks must be uniformly spaced by 1 octave (~10.03%)",
                expectedOctaveStep,
                gap,
                0.0005f,
            )
        }

        // Safe bezel clearance: never clipped at 0% or 100% rounded corners
        assertTrue("Lowest tick '31' must sit >= 6% from left bezel", majors.first().normalizedX >= 0.06f)
        assertTrue("Highest tick '16K' must sit <= 97% from left bezel", majors.last().normalizedX <= 0.97f)

        // 9 Half-octave vernier ticks sit at exact midpoints between every major pair
        val minors = RtaConfig.MINOR_HALF_OCTAVE_TICKS_X
        assertEquals(9, minors.size)
        for (i in minors.indices) {
            val expectedMid = (majors[i].normalizedX + majors[i + 1].normalizedX) * 0.5f
            assertEquals(
                "Minor half-octave tick #$i must bisect major octave ticks",
                expectedMid,
                minors[i],
                0.0005f,
            )
        }

        // Leica / Braun visual engraving constraints
        assertEquals(8f, RtaConfig.FREQ_SCALE_LABEL_SP, 0.001f)
        assertTrue(
            "Active Hz label alpha must stay subtle in 0.22f..0.26f (never >= 0.32f)",
            RtaConfig.FREQ_SCALE_ACTIVE_ALPHA in 0.22f..0.26f,
        )
        assertEquals(0.08f, RtaConfig.FREQ_SCALE_PAUSED_ALPHA, 0.001f)
        assertEquals(1.0f, RtaConfig.FREQ_SCALE_MAJOR_TICK_WIDTH_DP, 0.001f)
        assertEquals(3.0f, RtaConfig.FREQ_SCALE_MAJOR_TICK_HEIGHT_DP, 0.001f)
        assertEquals(0.16f, RtaConfig.FREQ_SCALE_MAJOR_TICK_ALPHA, 0.001f)
        assertEquals(0.75f, RtaConfig.FREQ_SCALE_MINOR_TICK_WIDTH_DP, 0.001f)
        assertEquals(2.0f, RtaConfig.FREQ_SCALE_MINOR_TICK_HEIGHT_DP, 0.001f)
        assertEquals(0.10f, RtaConfig.FREQ_SCALE_MINOR_TICK_ALPHA, 0.001f)
    }

    @Test
    fun postDspNormalization_eliminatesFlatScaleMismatchAndRevealsTrueBoostAndCut() {
        val sampleRate = 48_000
        val preAnalyzer = MasteringHorizonRtaAnalyzer(RtaConfig.VERTEX_COUNT)
        val postProcessor = PostDspSpectrumProcessor(RtaConfig.VERTEX_COUNT)
        val preFrame = MasteringRtaFrame(RtaConfig.VERTEX_COUNT)
        val postFrame = MasteringRtaFrame(RtaConfig.VERTEX_COUNT)

        // Build deterministic broadband pink-weighted musical test signal (dense harmonics every 23Hz)
        // so both 4096-pt (Pre-DSP) and 1024-pt (Post-DSP Visualizer) see realistic continuous spectral density.
        val ring = FloatArray(RtaConfig.FFT_SIZE)
        val mask = RtaConfig.FFT_SIZE - 1
        var seed = 0x5EED1234L
        fun nextRand(): Double {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            return ((seed ushr 33).toDouble() / (1L shl 31).toDouble())
        }
        // Synthesize 240 logarithmically-and-linearly dense components spanning 35Hz..16kHz with 1/sqrt(f) pink slope
        val numComponents = 240
        val compFreqs = DoubleArray(numComponents) { c ->
            35.0 * (16_000.0 / 35.0).pow(c.toDouble() / (numComponents - 1))
        }
        val compPhases = DoubleArray(numComponents) { nextRand() * 2.0 * PI }
        val compAmps = DoubleArray(numComponents) { c ->
            // Pink power spectral density: equal energy per octave -> constant amplitude across log-spaced components
            0.032
        }
        for (i in 0 until RtaConfig.FFT_SIZE) {
            var s = 0.0
            val t = i.toDouble() / sampleRate.toDouble()
            for (c in 0 until numComponents) {
                s += compAmps[c] * sin(2.0 * PI * compFreqs[c] * t + compPhases[c])
            }
            ring[i] = s.toFloat()
        }

        // Compute REAL 1024-pt Hann FFT power bins of the exact same PCM window (authentic Android Visualizer(0) capture)
        // plus an arbitrary +11.5 dB global gain shift (simulating SCALING_MODE_NORMALIZED) + 8-bit noise floor (-48 dB)
        val halfBins = 512
        val fftSize = halfBins * 2
        val binHz = sampleRate.toDouble() / fftSize.toDouble()
        val flatPostPower = FloatArray(halfBins + 1)
        val scaleGainPower = 10.0.pow(11.5 / 10.0)
        val normScale = 4.0 / fftSize
        val normSq = normScale * normScale
        val quantFloorPower = 10.0.pow(-48.0 / 10.0) * scaleGainPower
        for (k in 0..halfBins) {
            var reSum = 0.0
            var imSum = 0.0
            val wStep = -2.0 * PI * k / fftSize
            for (n in 0 until fftSize) {
                val hann = 0.5 * (1.0 - cos(2.0 * PI * n / (fftSize - 1)))
                val x = ring[n] * hann
                val ang = wStep * n
                reSum += x * cos(ang)
                imSum += x * sin(ang)
            }
            val p = (reSum * reSum + imSum * imSum) * normSq * scaleGainPower
            flatPostPower[k] = maxOf(p, quantFloorPower).toFloat()
        }

        // Step 1: Run 40 frames at 60Hz under FLAT EQ (only +11.5 dB global scale shift + 8-bit floor)
        val hop = RtaConfig.hopSizeForSampleRate(sampleRate)
        val dt = 1f / 60f
        repeat(40) { idx ->
            preAnalyzer.processCircularWindow(ring, mask, 0, sampleRate, hop, idx * 16_666L, preFrame)
            postProcessor.ingestPowerBins(flatPostPower, halfBins, sampleRate)
            assertTrue(postProcessor.stepFrame(dt, preFrame, postFrame))
        }

        // Verify reference offset normalization converged to cancel the +11.5 dB global gain shift + 4096-vs-1024 bin-width factor
        assertTrue(
            "Trimmed-median ref offset should cancel global scale + FFT bin-width offset (got ${postProcessor.currentRefOffsetDb} dB)",
            postProcessor.currentRefOffsetDb in -22f..-10f,
        )

        // Check midband reference (1kHz) closely aligns under flat EQ
        val idx1k = (0 until RtaConfig.VERTEX_COUNT).minByOrNull { abs(preAnalyzer.vertexFreqsHz[it] - 1_000f) }!!
        val idx125 = (0 until RtaConfig.VERTEX_COUNT).minByOrNull { abs(preAnalyzer.vertexFreqsHz[it] - 125f) }!!
        val idx4k = (0 until RtaConfig.VERTEX_COUNT).minByOrNull { abs(preAnalyzer.vertexFreqsHz[it] - 4_000f) }!!
        val flatMidDelta = abs(postFrame.vertices[idx1k] - preFrame.vertices[idx1k])
        assertTrue("Flat EQ 1kHz Pre vs Post delta must stay small (was $flatMidDelta)", flatMidDelta < 0.08f)

        // Step 2: Apply +10 dB bass boost around 125Hz and -10 dB treble cut around 4kHz in Post-DSP
        val eqPostPower = flatPostPower.copyOf()
        val boostFactor = 10.0.pow(10.0 / 10.0).toFloat()
        val cutFactor = 10.0.pow(-10.0 / 10.0).toFloat()
        for (k in 1..halfBins) {
            val f = k * binHz
            if (f in 90.0..190.0) eqPostPower[k] *= boostFactor
            if (f in 3_000.0..5_200.0) eqPostPower[k] *= cutFactor
        }

        repeat(30) { idx ->
            preAnalyzer.processCircularWindow(ring, mask, 0, sampleRate, hop, (40 + idx) * 16_666L, preFrame)
            postProcessor.ingestPowerBins(eqPostPower, halfBins, sampleRate)
            assertTrue(postProcessor.stepFrame(dt, preFrame, postFrame))
        }

        assertTrue(
            "125Hz +10dB boost must render Post > Pre (pre=${preFrame.vertices[idx125]}, post=${postFrame.vertices[idx125]})",
            postFrame.vertices[idx125] > preFrame.vertices[idx125] + 0.08f,
        )
        assertTrue(
            "4kHz -10dB cut must render Post < Pre (pre=${preFrame.vertices[idx4k]}, post=${postFrame.vertices[idx4k]})",
            postFrame.vertices[idx4k] < preFrame.vertices[idx4k] - 0.08f,
        )

        // Verify RingBuffer propagates tiltDb & autoGainOffsetDb cleanly across interpolation
        val ringBuf = TimestampedRtaRingBuffer()
        val fA = MasteringRtaFrame().apply {
            timestampUs = 50_000L
            autoGainOffsetDb = 4f
            tiltDb[idx1k] = -24f
            vertices[idx1k] = 0.5f
        }
        val fB = MasteringRtaFrame().apply {
            timestampUs = 70_000L
            autoGainOffsetDb = 8f
            tiltDb[idx1k] = -20f
            vertices[idx1k] = 0.7f
        }
        ringBuf.publish(fA, mediaIdHash = 9, flushGen = 1)
        ringBuf.publish(fB, mediaIdHash = 9, flushGen = 1)
        val outMid = MasteringRtaFrame()
        assertTrue(ringBuf.sampleAtUs(60_000L, mediaIdHash = 9, expectedFlushGen = 1, out = outMid))
        assertEquals(6f, outMid.autoGainOffsetDb, 1e-3f)
        assertEquals(-22f, outMid.tiltDb[idx1k], 1e-3f)
    }

    @Test
    fun dualTraceVisualSpec_defaultsOffMax2CurvesAndGlobalMixSession0() {
        // Both new audiophile features default strictly OFF
        assertFalse("Pre/Post-DSP compare must default OFF", CustomSettings.DEFAULT_RTA_DSP_COMPARE)
        assertFalse("Bottom Hz scale must default OFF", CustomSettings.DEFAULT_RTA_FREQ_SCALE)

        // Exact FabFilter monochrome / platinum / amber 2-Trace visual tokens
        assertEquals(0.75f, RtaConfig.PRE_TRACE_STROKE_DP, 0.001f)
        assertTrue("Pre-DSP stroke alpha must stay in 0.18f..0.22f", RtaConfig.PRE_TRACE_ALPHA in 0.18f..0.22f)
        assertEquals(1.15f, RtaConfig.POST_TRACE_STROKE_DP, 0.001f)
        assertEquals(0.42f, RtaConfig.POST_TRACE_BASE_ALPHA, 0.001f)
        assertEquals(0.50f, RtaConfig.POST_TRACE_PEAK_ALPHA, 0.001f)
        assertEquals(0.09f, RtaConfig.POST_FILL_TOP_ALPHA, 0.001f)
        assertEquals(0.01f, RtaConfig.POST_FILL_BOTTOM_ALPHA, 0.001f)
        assertEquals(0xFFDCE3ECL, RtaConfig.BOOST_DELTA_COLOR_ARGB)
        assertEquals(0.16f, RtaConfig.BOOST_DELTA_ALPHA, 0.001f)
        assertEquals(0xFFD49A5AL, RtaConfig.CUT_DELTA_COLOR_ARGB)
        assertEquals(0.09f, RtaConfig.CUT_DELTA_ALPHA, 0.001f)

        // Max 2 curves rule: Ghost Peak Hold is automatically suppressed while DSP compare is ON
        assertFalse(resolveEffectiveGhostPeakEnabled(ghostPeakRequested = true, dspCompareEnabled = true))
        assertFalse(resolveEffectiveGhostPeakEnabled(ghostPeakRequested = false, dspCompareEnabled = true))
        assertTrue(resolveEffectiveGhostPeakEnabled(ghostPeakRequested = true, dspCompareEnabled = false))
        assertFalse(resolveEffectiveGhostPeakEnabled(ghostPeakRequested = false, dspCompareEnabled = false))

        // Always captures global output mix session 0
        assertEquals(0, GlobalMixPostDspCapture.GLOBAL_OUTPUT_MIX_SESSION_ID)
    }

    @Test
    fun freqScaleVisibilityMatrix_andUiPermissionContracts_areWiredEndToEnd() {
        // Shown ONLY in Main Audio, Stats for Nerds, and Portrait MV
        assertTrue(resolvePlayerRtaAtmosphereMatrix().showFreqScale)
        assertTrue(resolvePlayerRtaAtmosphereMatrix(statsOpen = true).showFreqScale)
        assertTrue(resolvePlayerRtaAtmosphereMatrix(videoMode = true).showFreqScale)

        // Strictly hidden in Full Lyrics, Queue, Fullscreen Video, Sheet Open, Outside Player, Floating Lyrics, and Light/Quiet modes
        assertFalse(resolvePlayerRtaAtmosphereMatrix(lyricsOpen = true).showFreqScale)
        assertFalse(resolvePlayerRtaAtmosphereMatrix(queueOpen = true).showFreqScale)
        assertFalse(resolvePlayerRtaAtmosphereMatrix(videoMode = true, fullscreenVideo = true).showFreqScale)
        assertFalse(resolvePlayerRtaAtmosphereMatrix(sheetProgress = 0.5f).showFreqScale)
        assertFalse(resolvePlayerRtaAtmosphereMatrix(inPlayerScreen = false).showFreqScale)
        assertFalse(resolvePlayerRtaAtmosphereMatrix(floatingLyricsOnly = true).showFreqScale)
        assertFalse(resolvePlayerRtaAtmosphereMatrix(inkLight = true).showFreqScale)
        assertFalse(resolvePlayerRtaAtmosphereMatrix(canvasQuiet = true).showFreqScale)
        assertEquals(PlayerVisualMode.PORTRAIT_MV_LIVE, resolvePlayerRtaAtmosphereMatrix(videoMode = true).mode)

        // Architectural source wiring contracts
        val rtaSrc = readSrc("ui/player/MasteringHorizonRta.kt")
        assertTrue("Dual-Trace must use GPU Dual-Clip boost fill", rtaSrc.contains("clipPath(preUpperClipPath)"))
        assertTrue("Dual-Trace must use GPU Dual-Clip cut fill", rtaSrc.contains("clipPath(postUpperClipPath)"))
        assertTrue("Hz ruler must use Geist Mono (ObsidianFonts.TechnicalMono)", rtaSrc.contains("ObsidianFonts.TechnicalMono"))
        assertTrue("Hz ruler must respect WindowInsets.navigationBars", rtaSrc.contains("WindowInsets.navigationBars"))
        assertTrue("Hz ruler must tag noct_rta_freq_scale", rtaSrc.contains("noct_rta_freq_scale"))

        val optionsSrc = readSrc("ui/player/PlayerOptions.kt")
        assertTrue("Display & Effects sheet must expose rta_dsp_compare_toggle", optionsSrc.contains("rta_dsp_compare_toggle"))
        assertTrue("Display & Effects sheet must expose rta_freq_scale_toggle", optionsSrc.contains("rta_freq_scale_toggle"))
        assertTrue("Display & Effects sheet must request RECORD_AUDIO only when enabling DSP compare", optionsSrc.contains("RECORD_AUDIO"))

        val playerPageSrc = readSrc("ui/screens/settings/PlayerPage.kt")
        assertTrue("Settings Player page must expose DSP compare toggle with RECORD_AUDIO launcher", playerPageSrc.contains("setRtaDspCompareEnabled") && playerPageSrc.contains("RECORD_AUDIO"))
        assertTrue("Settings Player page must expose Hz scale toggle", playerPageSrc.contains("setRtaFreqScaleEnabled"))

        val nowPlayingSrc = readSrc("ui/player/NowPlaying.kt")
        assertTrue("NowPlaying must wire dspCompareEnabled and freqScaleVisible", nowPlayingSrc.contains("dspCompareEnabled = rtaDspCompare") && nowPlayingSrc.contains("freqScaleVisible = visualMatrix.showFreqScale"))
    }
}
