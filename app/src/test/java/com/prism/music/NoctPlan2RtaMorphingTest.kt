package com.prism.music

import com.prism.music.playback.MasteringHorizonRtaAnalyzer
import com.prism.music.playback.MasteringRtaFrame
import com.prism.music.playback.RtaConfig
import com.prism.music.playback.TimestampedRtaRingBuffer
import com.prism.music.ui.player.MasteringHorizonRtaState
import com.prism.music.ui.player.OrchestratedStillnessSpec
import com.prism.music.ui.player.PlayerVisualMode
import com.prism.music.ui.player.resolvePlayerRtaAtmosphereMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class NoctPlan2RtaMorphingTest {

    @Test
    fun spatialSmoothing3Tap_smoothsHighFreqSpikesAndPinsEndpointsAtZero() {
        val src = floatArrayOf(0.8f, 0.0f, 1.0f, 0.0f, 0.6f, 0.2f, 0.9f)
        val dst = FloatArray(src.size)
        RtaConfig.applySpatialSmoothing3Tap(src, dst, src.size)

        // Endpoints always pinned at exact 0f
        assertEquals(0f, dst[0], 1e-6f)
        assertEquals(0f, dst[src.lastIndex], 1e-6f)

        // Exact [0.25, 0.50, 0.25] kernel on interior indices
        assertEquals(0.25f * 0.8f + 0.50f * 0.0f + 0.25f * 1.0f, dst[1], 1e-5f)
        assertEquals(0.25f * 0.0f + 0.50f * 1.0f + 0.25f * 0.0f, dst[2], 1e-5f)
        assertEquals(0.25f * 1.0f + 0.50f * 0.0f + 0.25f * 0.6f, dst[3], 1e-5f)
        assertEquals(0.25f * 0.0f + 0.50f * 0.6f + 0.25f * 0.2f, dst[4], 1e-5f)
        assertEquals(0.25f * 0.6f + 0.50f * 0.2f + 0.25f * 0.9f, dst[5], 1e-5f)

        // Isolated sharp spike at index 2 attenuated cleanly by 50%
        assertTrue("Isolated peak must be attenuated from 1.0 to 0.5", dst[2] == 0.5f)
    }

    @Test
    fun silenceGate62Dbfs_gatesQuietNoiseToZeroAlphaWithNoResidualFloorLine() {
        val analyzer = MasteringHorizonRtaAnalyzer(RtaConfig.VERTEX_COUNT)
        val frame = MasteringRtaFrame(RtaConfig.VERTEX_COUNT)
        val state = MasteringHorizonRtaState(RtaConfig.VERTEX_COUNT)
        val sampleRate = 48_000
        val hop = RtaConfig.hopSizeForSampleRate(sampleRate)
        val ring = FloatArray(RtaConfig.FFT_SIZE)
        val mask = RtaConfig.FFT_SIZE - 1

        // 1. Feed loud -12 dBFS 1 kHz sine -> avgLevelDb well above -62 dBFS -> gate opens to 1.0f
        val loudAmp = 0.25f // ~ -12 dBFS peak, ~ -15 dBFS RMS
        for (i in 0 until RtaConfig.FFT_SIZE) {
            ring[i] = (loudAmp * sin(2.0 * PI * 1_000.0 * i / sampleRate)).toFloat()
        }
        repeat(10) { idx ->
            analyzer.processCircularWindow(ring, mask, 0, sampleRate, hop, idx * 16_666L, frame)
            state.activeFrame.copyFrom(frame)
            state.stepSilenceGate(1f / 60f, playing = true)
        }
        assertFalse("Loud signal must pass -62 dBFS silence gate", frame.isBelowSilenceGate())
        assertTrue("Silence gate alpha must open smoothly (>0.9f), was ${state.silenceGateAlpha}", state.silenceGateAlpha > 0.9f)

        // 2. Drop signal to ultra-quiet -72 dBFS noise -> avgLevelDb <= -62 dBFS -> gate alpha converges to exact 0.00f
        val quietAmp = 0.00025f // ~ -72 dBFS peak, ~ -75 dBFS RMS
        for (i in 0 until RtaConfig.FFT_SIZE) {
            ring[i] = (quietAmp * sin(2.0 * PI * 1_000.0 * i / sampleRate)).toFloat()
        }
        repeat(90) { idx ->
            analyzer.processCircularWindow(ring, mask, 0, sampleRate, hop, (10 + idx) * 16_666L, frame)
            state.activeFrame.copyFrom(frame)
            state.stepSilenceGate(1f / 60f, playing = true)
        }
        assertTrue("Sub -62 dBFS signal must trigger silence gate (avgLevelDb=${frame.avgLevelDb})", frame.isBelowSilenceGate())
        assertEquals("Silence gate alpha must reach exact 0.00f with zero residual floor line", 0f, state.silenceGateAlpha, 1e-6f)

        // 3. Ring buffer propagates avgLevelDb across timestamp interpolation
        val ringBuf = TimestampedRtaRingBuffer()
        val f1 = MasteringRtaFrame().apply {
            timestampUs = 100_000L
            avgLevelDb = -20f
            peakEnergy = 0.6f
            vertices[50] = 0.6f
        }
        val f2 = MasteringRtaFrame().apply {
            timestampUs = 120_000L
            avgLevelDb = -10f
            peakEnergy = 0.8f
            vertices[50] = 0.8f
        }
        ringBuf.publish(f1, mediaIdHash = 42, flushGen = 1)
        ringBuf.publish(f2, mediaIdHash = 42, flushGen = 1)
        val sampled = MasteringRtaFrame()
        assertTrue(ringBuf.sampleAtUs(110_000L, mediaIdHash = 42, expectedFlushGen = 1, out = sampled))
        assertEquals(-15f, sampled.avgLevelDb, 1e-3f)
    }

    @Test
    fun nineModePlayerRtaAtmosphereMatrix_matchesConfirmedPlan2Spec() {
        // 1. 음원 메인: RTA 100% / 1.00f | 6종 대기 100% ON
        val main = resolvePlayerRtaAtmosphereMatrix()
        assertEquals(PlayerVisualMode.MAIN_AUDIO, main.mode)
        assertEquals(1.00f, main.rtaHeightScale, 1e-4f)
        assertEquals(1.00f, main.rtaAlphaScale, 1e-4f)
        assertTrue(main.rtaEngineActive)
        assertEquals(1.00f, main.atmosphereAlphaScale, 1e-4f)
        assertTrue(main.atmosphereEngineActive)
        assertFalse(main.sheetPaused)

        // 2. 전문가용 통계: RTA 100% / 1.00f | 6종 대기 OFF
        val stats = resolvePlayerRtaAtmosphereMatrix(statsOpen = true)
        assertEquals(PlayerVisualMode.STATS_FOR_NERDS, stats.mode)
        assertEquals(1.00f, stats.rtaHeightScale, 1e-4f)
        assertEquals(1.00f, stats.rtaAlphaScale, 1e-4f)
        assertTrue(stats.rtaEngineActive)
        assertEquals(0.00f, stats.atmosphereAlphaScale, 1e-4f)
        assertFalse(stats.atmosphereEngineActive)

        // 3. 세로 MV / 라이브: RTA 70% (~105.dp) / 0.75f | 6종 대기 OFF
        val portraitMv = resolvePlayerRtaAtmosphereMatrix(videoMode = true)
        assertEquals(PlayerVisualMode.PORTRAIT_MV_LIVE, portraitMv.mode)
        assertEquals(0.70f, portraitMv.rtaHeightScale, 1e-4f)
        assertEquals(0.75f, portraitMv.rtaAlphaScale, 1e-4f)
        assertTrue(portraitMv.rtaEngineActive)
        assertEquals(0.00f, portraitMv.atmosphereAlphaScale, 1e-4f)
        assertFalse(portraitMv.atmosphereEngineActive)

        // 4. 전체 가사: RTA 47% (~70.dp) / 0.60f | 6종 대기 50% 디밍
        val lyrics = resolvePlayerRtaAtmosphereMatrix(lyricsOpen = true)
        assertEquals(PlayerVisualMode.FULL_LYRICS, lyrics.mode)
        assertEquals(0.47f, lyrics.rtaHeightScale, 1e-4f)
        assertEquals(0.60f, lyrics.rtaAlphaScale, 1e-4f)
        assertTrue(lyrics.rtaEngineActive)
        assertEquals(0.50f, lyrics.atmosphereAlphaScale, 1e-4f)
        assertTrue(lyrics.atmosphereEngineActive)

        // 4b. 전체 가사 사용자 스크롤 중: RTA alpha 0.00f 페이드아웃 (정지 1.5초 후 복귀)
        val lyricsScrolling = resolvePlayerRtaAtmosphereMatrix(lyricsOpen = true, lyricsUserScrolling = true)
        assertEquals(PlayerVisualMode.FULL_LYRICS, lyricsScrolling.mode)
        assertEquals(0.00f, lyricsScrolling.rtaAlphaScale, 1e-4f)
        assertEquals(0.50f, lyricsScrolling.atmosphereAlphaScale, 1e-4f)

        // 5. 대기열: RTA 43% (~65.dp) / 0.55f | 6종 대기 OFF
        val queue = resolvePlayerRtaAtmosphereMatrix(queueOpen = true)
        assertEquals(PlayerVisualMode.QUEUE, queue.mode)
        assertEquals(0.43f, queue.rtaHeightScale, 1e-4f)
        assertEquals(0.55f, queue.rtaAlphaScale, 1e-4f)
        assertTrue(queue.rtaEngineActive)
        assertEquals(0.00f, queue.atmosphereAlphaScale, 1e-4f)
        assertFalse(queue.atmosphereEngineActive)

        // 6. 가로 전체화면 MV / 영상: 절대 OFF / 절대 OFF
        val fullscreen = resolvePlayerRtaAtmosphereMatrix(videoMode = true, fullscreenVideo = true)
        assertEquals(PlayerVisualMode.FULLSCREEN_VIDEO, fullscreen.mode)
        assertEquals(0.00f, fullscreen.rtaHeightScale, 1e-4f)
        assertEquals(0.00f, fullscreen.rtaAlphaScale, 1e-4f)
        assertFalse(fullscreen.rtaEngineActive)
        assertEquals(0.00f, fullscreen.atmosphereAlphaScale, 1e-4f)
        assertFalse(fullscreen.atmosphereEngineActive)

        // 7. 댓글·옵션·재생목록 시트 열림: progress <= 0.3f 활성, > 0.3f 즉시 0fps 정지
        val sheetJustStarting = resolvePlayerRtaAtmosphereMatrix(sheetProgress = 0.25f)
        assertEquals(PlayerVisualMode.MAIN_AUDIO, sheetJustStarting.mode)
        assertFalse(sheetJustStarting.sheetPaused)
        assertTrue(sheetJustStarting.rtaEngineActive)

        val sheetOpen = resolvePlayerRtaAtmosphereMatrix(sheetProgress = 0.35f)
        assertEquals(PlayerVisualMode.SHEET_OPEN, sheetOpen.mode)
        assertTrue(sheetOpen.sheetPaused)
        assertFalse(sheetOpen.rtaEngineActive)
        assertFalse(sheetOpen.atmosphereEngineActive)
        assertEquals(0.00f, sheetOpen.rtaAlphaScale, 1e-4f)
        assertEquals(0.00f, sheetOpen.atmosphereAlphaScale, 1e-4f)

        // 8. 홈·보관함·검색·미니 플레이어: 절대 OFF
        val outside = resolvePlayerRtaAtmosphereMatrix(inPlayerScreen = false)
        assertEquals(PlayerVisualMode.OUTSIDE_PLAYER_OR_MINI, outside.mode)
        assertFalse(outside.rtaEngineActive)
        assertFalse(outside.atmosphereEngineActive)

        // 9. 전역 플로팅 가사: 절대 OFF
        val floating = resolvePlayerRtaAtmosphereMatrix(floatingLyricsOnly = true)
        assertEquals(PlayerVisualMode.FLOATING_LYRICS, floating.mode)
        assertFalse(floating.rtaEngineActive)
        assertFalse(floating.atmosphereEngineActive)
    }

    @Test
    fun orchestratedStillness_andSingleHoistedRtaLayerContract_areVerified() {
        // 4-Way Orchestrated Stillness constants
        assertEquals(0.86f, OrchestratedStillnessSpec.PAUSE_ART_SCALE, 1e-4f)
        assertEquals(0.65f, OrchestratedStillnessSpec.BACKLIGHT_PAUSE_INTENSITY, 1e-4f)
        assertEquals(0.35f, OrchestratedStillnessSpec.BACKLIGHT_DIM_FRACTION, 1e-4f)
        assertEquals(-62f, OrchestratedStillnessSpec.RTA_SILENCE_GATE_DB, 1e-4f)
        assertEquals(0.15f, OrchestratedStillnessSpec.ATMOSPHERE_PAUSE_SPEED_SCALE, 1e-4f)
        assertEquals(0.50f, OrchestratedStillnessSpec.ATMOSPHERE_PAUSE_ALPHA_SCALE, 1e-4f)

        // Single-hoisted MasteringHorizonRtaLayer check (strictly 1 call site in NowPlaying, 0 duplicates in panels/tabs)
        val srcRoot = File("src/main/java/com/prism/music").let {
            if (it.exists()) it else File("app/src/main/java/com/prism/music")
        }
        val nowPlayingSrc = File(srcRoot, "ui/player/NowPlaying.kt").readText()
        val lyricsSrc = File(srcRoot, "ui/player/PlayerLyrics.kt").readText()
        val queueSrc = File(srcRoot, "ui/player/PlayerQueue.kt").readText()
        val sheetsSrc = File(srcRoot, "ui/player/PlayerSheets.kt").readText()
        val wideSrc = File(srcRoot, "ui/player/WidePlayer.kt").readText()

        val callSiteCount = Regex("""MasteringHorizonRtaLayer\s*\(""").findAll(nowPlayingSrc).count()
        assertEquals("NowPlaying must hoist strictly ONE MasteringHorizonRtaLayer", 1, callSiteCount)
        assertFalse("LyricsPanel must not mount duplicate RTA layer", lyricsSrc.contains("MasteringHorizonRtaLayer("))
        assertFalse("InlineQueue must not mount duplicate RTA layer", queueSrc.contains("MasteringHorizonRtaLayer("))
        assertFalse("PlayerSheets must not mount duplicate RTA layer", sheetsSrc.contains("MasteringHorizonRtaLayer("))
        assertFalse("WidePlayer must not mount duplicate RTA layer", wideSrc.contains("MasteringHorizonRtaLayer("))

        // Draw-phase providers & scroll fadeout callback wiring
        assertTrue(nowPlayingSrc.contains("heightScaleProvider = { rtaHeightScaleState.value }"))
        assertTrue(nowPlayingSrc.contains("alphaScaleProvider = { rtaAlphaScaleState.value }"))
        assertTrue(nowPlayingSrc.contains("sheetPaused = visualMatrix.sheetPaused"))
        assertTrue(nowPlayingSrc.contains("onUserScrollingChanged = { lyricsUserScrolling = it }"))
        assertTrue(lyricsSrc.contains("RtaConfig.LYRICS_SCROLL_RESTORE_MS"))
    }
}
