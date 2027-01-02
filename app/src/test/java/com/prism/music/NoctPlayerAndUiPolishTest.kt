package com.prism.music

import com.prism.music.playback.NerdStats
import com.prism.music.playback.RtaConfig
import com.prism.music.ui.player.SignalPathIntegrity
import com.prism.music.ui.player.computeBufferGaugeFraction
import com.prism.music.ui.player.computeGainOffsetFraction
import com.prism.music.ui.player.computeLoudnessGaugeFraction
import com.prism.music.ui.player.formatSignalPathBadge
import com.prism.music.ui.player.resolveSignalPathIntegrity
import com.prism.music.ui.player.shortenDecoderName
import com.prism.music.ui.player.shortenOutputEncoding
import com.prism.music.ui.player.shortenSourceLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NoctPlayerAndUiPolishTest {

    private fun readSrc(relPath: String): String {
        val candidates = listOf(
            File("src/main/java/com/prism/music/$relPath"),
            File("app/src/main/java/com/prism/music/$relPath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Source file not found: $relPath")
        return file.readText()
    }

    @Test
    fun signalChainConsole_resolvesBitPerfectDirectResampledAndOffloadAccurately() {
        val bitPerfect = NerdStats(
            codec = "audio/flac",
            bitDepth = 24,
            sampleRate = 96_000,
            outputSampleRate = 96_000,
            offload = false,
        )
        assertEquals(SignalPathIntegrity.BIT_PERFECT, resolveSignalPathIntegrity(bitPerfect))
        assertEquals("BIT-PERFECT", formatSignalPathBadge(bitPerfect).label)

        val directOpus = NerdStats(
            codec = "opus",
            sampleRate = 48_000,
            outputSampleRate = 48_000,
            offload = false,
        )
        assertEquals(SignalPathIntegrity.DIRECT, resolveSignalPathIntegrity(directOpus))
        assertTrue(formatSignalPathBadge(directOpus, korean = true).label.contains("DIRECT"))

        val resampled = NerdStats(
            codec = "mp4a.40.2",
            sampleRate = 44_100,
            outputSampleRate = 48_000,
            offload = false,
        )
        assertEquals(SignalPathIntegrity.RESAMPLED, resolveSignalPathIntegrity(resampled))
        val resampledBadge = formatSignalPathBadge(resampled)
        assertEquals("RESAMPLED", resampledBadge.label)
        assertEquals("44.1k→48k", resampledBadge.detail)

        val offload = NerdStats(
            codec = "opus",
            sampleRate = 48_000,
            outputSampleRate = 48_000,
            offload = true,
        )
        assertEquals(SignalPathIntegrity.OFFLOAD, resolveSignalPathIntegrity(offload))
        assertEquals("OFFLOAD", formatSignalPathBadge(offload).label)
    }

    @Test
    fun signalChainMeters_mapBufferLoudnessAndGainWithinUnitRange() {
        assertEquals(0f, computeBufferGaugeFraction(0L), 1e-5f)
        assertEquals(0.5f, computeBufferGaugeFraction(15_000L), 1e-3f)
        assertEquals(1f, computeBufferGaugeFraction(60_000L), 1e-5f)
        assertEquals(1f, computeBufferGaugeFraction(180_000L), 1e-5f)

        assertEquals(0f, computeLoudnessGaugeFraction(-24f), 1e-5f)
        assertEquals(0f, computeLoudnessGaugeFraction(-40f), 1e-5f)
        assertEquals(10f / 24f, computeLoudnessGaugeFraction(-14f), 1e-4f)
        assertEquals(1f, computeLoudnessGaugeFraction(0f), 1e-5f)

        assertEquals(0f, computeGainOffsetFraction(-12f), 1e-5f)
        assertEquals(0.5f, computeGainOffsetFraction(0f), 1e-5f)
        assertEquals(1f, computeGainOffsetFraction(12f), 1e-5f)

        assertEquals("c2.opus", shortenDecoderName("c2.android.opus.decoder", "Opus"))
        assertEquals("OMX.aac", shortenDecoderName("OMX.google.aac.decoder", "AAC"))
        assertEquals("LOCAL", shortenSourceLabel("Downloaded"))
        assertEquals("STREAM", shortenSourceLabel("Streaming"))
        assertEquals("PCM 32F", shortenOutputEncoding("PCM_FLOAT", offload = false))
        assertEquals("OFFLOAD", shortenOutputEncoding("PCM_16", offload = true))
    }

    @Test
    fun floatingLyricsOverlay_usesWideUnboundedAutoWrapWithoutEllipsis() {
        val src = readSrc("custom/FloatingLyricsOverlayView.kt")
        assertTrue("Floating pill width must expand to 92%", src.contains("NOCT_PILL_MAX_WIDTH_FRACTION: Float = 0.92f"))
        assertTrue("Floating lyrics must use unbounded maxLines = Int.MAX_VALUE", src.contains("maxLines = Int.MAX_VALUE"))
        assertTrue("Floating lyrics must use LineBreak.Heading for balanced wrap", src.contains("LineBreak.Heading"))
        assertFalse("Floating lyrics must not clip with TextOverflow.Ellipsis", src.contains("TextOverflow.Ellipsis"))
    }

    @Test
    fun playerChapterAndSponsorBlock_areFramelessDedicatedUtilityRowAndFlatSheet() {
        val nowPlayingSrc = readSrc("ui/player/NowPlaying.kt")
        assertTrue("Dedicated chapter control must keep testTag", nowPlayingSrc.contains("testTag(\"player_inline_chapter\")"))
        assertTrue("Frameless SponsorBlock skip control must expose testTag", nowPlayingSrc.contains("testTag(\"player_sponsorblock_skip\")"))
        // Verify SponsorBlock skip block no longer wraps in SurfaceLevel2 or obsidianSpecularStroke
        val sbIdx = nowPlayingSrc.indexOf("player_sponsorblock_skip")
        assertTrue(sbIdx > 0)
        val sbSnippet = nowPlayingSrc.substring((sbIdx - 250).coerceAtLeast(0), (sbIdx + 600).coerceAtMost(nowPlayingSrc.length))
        assertFalse("SponsorBlock popup must not draw rectangular SurfaceLevel2 box", sbSnippet.contains("SurfaceLevel2"))
        assertFalse("SponsorBlock popup must not draw obsidianSpecularStroke border", sbSnippet.contains("obsidianSpecularStroke"))

        val chaptersSrc = readSrc("custom/CustomVideoDetails.kt")
        assertTrue("VideoChaptersSheet must respect navigationBarsPadding", chaptersSrc.contains("navigationBarsPadding()"))
        assertTrue("VideoChaptersSheet must use NoctFlatSheetDivider", chaptersSrc.contains("NoctFlatSheetDivider"))
        assertFalse("VideoChaptersSheet must not use legacy boxed dark tint", chaptersSrc.contains("0xFF24242C"))
    }

    @Test
    fun searchBarAndRtaFloorFade_matchNoctV3FramelessContracts() {
        val searchSrc = readSrc("ui/screens/SearchScreen.kt")
        assertTrue("Search bar must use NOCT hairline bar testTag", searchSrc.contains("testTag(\"noct_search_hairline_bar\")"))
        assertFalse("Search bar must not use rounded 27.dp GlassSurface capsule", searchSrc.contains("ui.shape(27.dp)"))

        val rtaSrc = readSrc("ui/player/MasteringHorizonRta.kt")
        assertTrue(
            "RTA must suppress bottom horizontal wire via hardware clipRect at RTA_FLOOR_ZERO_DP and floor segment skip",
            rtaSrc.contains("RtaConfig.RTA_FLOOR_ZERO_DP") &&
                rtaSrc.contains("clipRect(") &&
                rtaSrc.contains("populateHorizonLineSegments("),
        )
        assertFalse("RTA must avoid 4-stop strokeFadeBrush shader on stroked paths", rtaSrc.contains("strokeFadeBrush"))
        assertTrue(
            "RTA must read screen width via LocalConfiguration without BoxWithConstraints SubcomposeLayout",
            rtaSrc.contains("LocalConfiguration") && !rtaSrc.contains("BoxWithConstraints"),
        )
        assertEquals(6.0f, RtaConfig.RTA_FLOOR_FADE_DP, 1e-4f)
        assertEquals(1.5f, RtaConfig.RTA_FLOOR_ZERO_DP, 1e-4f)

        val sheetsSrc = readSrc("ui/player/PlayerSheets.kt")
        assertTrue("NerdStatsPanel must delegate to NoctSignalChainConsole", sheetsSrc.contains("NoctSignalChainConsole("))
        assertFalse("Legacy boxed StatTile must be removed from PlayerSheets.kt", sheetsSrc.contains("private fun StatTile("))
    }
}
