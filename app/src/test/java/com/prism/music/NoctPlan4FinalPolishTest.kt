package com.prism.music

import androidx.compose.ui.text.style.TextAlign
import com.prism.music.data.lyrics.YouTubeCaptions
import com.prism.music.ui.components.isCaptionTrackSelected
import com.prism.music.ui.screens.listenTotalFor
import com.prism.music.ui.theme.obsidian.NoctOverlayTokens
import com.prism.music.ui.theme.obsidian.NoctPrimaryTabTokens
import com.prism.music.ui.theme.obsidian.OBSIDIAN_MARQUEE_EDGE_FADE_WIDTH
import com.prism.music.ui.theme.obsidian.computeMarqueeStaticAlignmentOffsetPx
import com.prism.music.ui.theme.obsidian.computeOffsetMarqueeEdgeFades
import com.prism.music.ui.theme.obsidian.computeOffsetMarqueeLeadingFade
import com.prism.music.ui.theme.obsidian.computePrimaryTabIndicatorTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit & architectural contract tests for NOCT v3.0 Plan 4/4 ("마지막 5대 일관성 · 결벽 마감").
 */
class NoctPlan4FinalPolishTest {

    private val srcRoot: File = listOf(
        File("app/src/main/java/com/prism/music"),
        File("src/main/java/com/prism/music"),
    ).first { it.isDirectory }

    private fun readSrc(rel: String): String = File(srcRoot, rel).readText()

    @Test
    fun primaryUnderlineTabs_enforce20dpRailAndElasticTextWidthMorphing() {
        assertEquals(20f, NoctPrimaryTabTokens.RailHorizontalPadding.value, 0.001f)
        assertEquals(24f, NoctPrimaryTabTokens.ItemSpacing.value, 0.001f)
        assertEquals(1.5f, NoctPrimaryTabTokens.UnderlineHeight.value, 0.001f)
        assertEquals(0.82f, NoctPrimaryTabTokens.SpringDampingRatio, 0.0001f)
        assertEquals(380f, NoctPrimaryTabTokens.SpringStiffness, 0.0001f)

        // Exact content-space target interpolation: tab widths [120, 60, 100, 90]
        val widths = listOf(120f, 60f, 100f, 90f)
        val (left0, width0) = computePrimaryTabIndicatorTarget(
            tabCount = 4,
            currentPage = 0,
            pageOffsetFraction = 0f,
            railPaddingPx = 20f,
            spacingPx = 24f,
            widthOf = { widths[it] },
        )
        assertEquals(20f, left0, 0.01f)
        assertEquals(120f, width0, 0.01f)

        // Tab 1 ("기록") starts at 20 + 120 + 24 = 164 with exact width 60
        val (left1, width1) = computePrimaryTabIndicatorTarget(
            tabCount = 4,
            currentPage = 1,
            pageOffsetFraction = 0f,
            railPaddingPx = 20f,
            spacingPx = 24f,
            widthOf = { widths[it] },
        )
        assertEquals(164f, left1, 0.01f)
        assertEquals(60f, width1, 0.01f)

        // Mid-swipe between tab 0 and tab 1 blends both left and width linearly
        val (leftMid, widthMid) = computePrimaryTabIndicatorTarget(
            tabCount = 4,
            currentPage = 0,
            pageOffsetFraction = 0.5f,
            railPaddingPx = 20f,
            spacingPx = 24f,
            widthOf = { widths[it] },
        )
        assertEquals((20f + 164f) / 2f, leftMid, 0.01f)
        assertEquals((120f + 60f) / 2f, widthMid, 0.01f)

        // Source contract: PagerChips removes PrismChip box, uses 20.dp rail & 24.dp gap with zero horizontal item padding
        val componentsSrc = readSrc("ui/components/Components.kt")
        val pagerBody = componentsSrc.substringAfter("fun PagerChips(").substringBefore("fun PrismDropdownMenu(")
        assertFalse("PagerChips must not render boxed PrismChip pills", pagerBody.contains("PrismChip("))
        assertTrue("PagerChips must use NoctPrimaryTabTokens.RailHorizontalPadding", pagerBody.contains("NoctPrimaryTabTokens.RailHorizontalPadding"))
        assertTrue("PagerChips must use NoctPrimaryTabTokens.ItemSpacing", pagerBody.contains("NoctPrimaryTabTokens.ItemSpacing"))
        assertTrue("PagerChips must animate underline with Plan 4 spring tokens", pagerBody.contains("NoctPrimaryTabTokens.SpringDampingRatio") && pagerBody.contains("NoctPrimaryTabTokens.SpringStiffness"))
        assertFalse("PagerChips tab items must not add horizontal internal padding", pagerBody.contains("padding(horizontal = 12.dp)"))
    }

    @Test
    fun secondaryDotTabs_areUnifiedAcrossCommentsAndArtistVideos() {
        val designSrc = readSrc("ui/components/Design.kt")
        val secondaryBody = designSrc.substringAfter("fun <T> SecondarySortRow(").substringBefore("fun <T> Segmented(")
        assertTrue("SecondarySortRow must delegate to unified NoctDotTabItem", secondaryBody.contains("NoctDotTabItem("))
        assertTrue("SecondarySortRow must align flush with 20.dp rail", secondaryBody.contains("PaddingValues(horizontal = 20.dp)") && secondaryBody.contains("horizontalPadding = 0.dp"))

        val artistSrc = readSrc("ui/screens/ArtistScreen.kt")
        assertTrue(
            "Artist Videos sort row must always supply a non-null active sort for leading dot",
            artistSrc.contains("selected = trackSort ?: com.prism.music.custom.ArtistTrackSort.POPULAR"),
        )
        val releaseGridBody = artistSrc.substringAfter("LazyListScope.releaseGrid(").substringBefore("private fun releaseArtist(")
        assertFalse("Discography releaseGrid sort must not render boxed PrismChip", releaseGridBody.contains("PrismChip("))
        assertTrue("Discography releaseGrid sort must use NoctDotTabItem", releaseGridBody.contains("NoctDotTabItem("))

        val commentsSrc = readSrc("custom/YouTubeCommentsSheet.kt")
        assertTrue("Comments sheet sort must keep NoctDotTabItem", commentsSrc.contains("NoctDotTabItem("))
    }

    @Test
    fun libraryMoreDropdown_enforcesZ3OpacityShadowAndFlushCatchlight() {
        assertEquals(0.98f, NoctOverlayTokens.Z3BackgroundAlpha, 0.0001f)
        assertEquals(0.72f, NoctOverlayTokens.Z3ShadowAlpha, 0.0001f)
        assertEquals(24f, NoctOverlayTokens.Z3ShadowBlurRadius.value, 0.001f)
        assertEquals(0.75f, NoctOverlayTokens.Z3TopCatchlightWidth.value, 0.001f)

        val componentsSrc = readSrc("ui/components/Components.kt")
        val menuBody = componentsSrc.substringAfter("fun PrismDropdownMenu(").substringBefore("fun <T> SortButton(")
        assertTrue("PrismDropdownMenu must use NoctOverlayTokens.Z3Background", menuBody.contains("NoctOverlayTokens.Z3Background"))
        assertTrue("PrismDropdownMenu must apply outer Z3ShadowBlurRadius shadowElevation", menuBody.contains("shadowElevation = if (useDarkMenu) NoctOverlayTokens.Z3ShadowBlurRadius"))
        assertTrue("PrismDropdownMenu must apply flush Z3 top catchlight via verticalGradient BorderStroke", menuBody.contains("NoctOverlayTokens.Z3TopCatchlightColor"))
        assertTrue("PrismDropdownMenu must reinforce inner background with containerColor to guarantee 0% text bleed", menuBody.contains(".background(containerColor)"))

        val librarySrc = readSrc("ui/screens/LibraryScreen.kt")
        assertTrue("Library top-right ... menu must use PrismDropdownMenu with testTag", librarySrc.contains("library_header_more_menu"))
    }

    @Test
    fun captionsCheckmarkAndReplayKoreanDuration_meetPrecisionFinish() {
        val koTrack = YouTubeCaptions.CaptionTrack(
            vssId = ".ko",
            languageCode = "ko-KR",
            name = "한국어",
            baseUrl = "https://example.com/ko",
            isAsr = false,
            isTranslatable = true,
            isDefaultAudioTrack = false,
        )
        val enTrack = YouTubeCaptions.CaptionTrack(
            vssId = ".en",
            languageCode = "en",
            name = "English",
            baseUrl = "https://example.com/en",
            isAsr = false,
            isTranslatable = true,
            isDefaultAudioTrack = false,
        )
        // Auto choice with region subtag ("ko" vs "ko-KR") still matches cleanly
        assertTrue(
            isCaptionTrackSelected(
                isOff = false,
                choice = YouTubeCaptions.CaptionChoice.Auto,
                activeInfo = YouTubeCaptions.ActiveCaptionInfo(videoId = "vid1", languageCode = "ko", label = "한국어", isAsr = false, isAutoTranslated = false, vssId = null),
                track = koTrack,
                defaultTrackVssId = ".ko",
            ),
        )
        // Auto choice before activeInfo arrives highlights the default active track
        assertTrue(
            isCaptionTrackSelected(
                isOff = false,
                choice = YouTubeCaptions.CaptionChoice.Auto,
                activeInfo = null,
                track = koTrack,
                defaultTrackVssId = ".ko",
            ),
        )
        assertFalse(
            isCaptionTrackSelected(
                isOff = false,
                choice = YouTubeCaptions.CaptionChoice.Auto,
                activeInfo = null,
                track = enTrack,
                defaultTrackVssId = ".ko",
            ),
        )
        // Off state clears all checkmarks
        assertFalse(
            isCaptionTrackSelected(
                isOff = true,
                choice = YouTubeCaptions.CaptionChoice.Track(".ko", "ko-KR", false, "한국어"),
                activeInfo = null,
                track = koTrack,
                defaultTrackVssId = ".ko",
            ),
        )

        val captionSrc = readSrc("ui/components/VideoDownloadSheet.kt")
        assertTrue("CaptionSimpleRow must render pure-white Check with caption_row_check tag", captionSrc.contains("caption_row_check") && captionSrc.contains("tint = ObsidianColors.PureWhite"))

        // Replay < 1h Korean duration formatting: "27분" + "" unit (so listened_2 -> "들음", no English "minutes")
        val koUnderHour = listenTotalFor(
            ms = 27L * 60_000L,
            replayHours = true,
            formatHoursMinutes = { m -> "%,d시간 %d분".format(m / 60, m % 60) },
            formatMinutesOnly = { m -> "%,d분".format(m) },
        )
        assertEquals(27L, koUnderHour.value)
        assertEquals("", koUnderHour.unit)
        assertEquals("27분", koUnderHour.text(koUnderHour.value))
        assertEquals("27분", koUnderHour.full)
        assertFalse("Korean Replay duration must never leak English 'minutes'", koUnderHour.full.contains("minute", ignoreCase = true))

        val koOverHour = listenTotalFor(
            ms = (62L * 60L + 23L) * 60_000L,
            replayHours = true,
            formatHoursMinutes = { m -> "%,d시간 %d분".format(m / 60, m % 60) },
            formatMinutesOnly = { m -> "%,d분".format(m) },
        )
        assertEquals("62시간 23분", koOverHour.full)
        assertEquals("", koOverHour.unit)

        val replaySrc = readSrc("ui/screens/ReplayScreen.kt")
        val listenTotalBody = replaySrc.substringAfter("fun listenTotal(").substringBefore("fun replayGradient(")
        assertFalse("listenTotal must not hardcode English 'minutes'", listenTotalBody.contains("\"minutes\""))
    }

    @Test
    fun offsetDrivenTitleMarquee_enforcesLeft16dpFadeOffAtZeroOffset() {
        assertEquals(16f, OBSIDIAN_MARQUEE_EDGE_FADE_WIDTH.value, 0.001f)

        // Non-overflowing or disabled -> 0f on both edges
        assertEquals(0f to 0f, computeOffsetMarqueeEdgeFades(false, true, 40f, 400f, 48f))
        assertEquals(0f to 0f, computeOffsetMarqueeEdgeFades(true, false, 40f, 400f, 48f))

        // At offset == 0 (stationary before scroll): left fade strictly OFF (0f), right fade ON (1f)
        assertEquals(0f, computeOffsetMarqueeLeadingFade(0f, 400f, 48f), 0.0001f)
        assertEquals(0f to 1f, computeOffsetMarqueeEdgeFades(true, true, 0f, 400f, 48f, rtl = false))

        // Mid-entry ramp (halfway through 16.dp = 24px / 48px -> 0.5f)
        assertEquals(0.5f, computeOffsetMarqueeLeadingFade(24f, 400f, 48f), 0.001f)

        // Full glide mid-scroll -> symmetric 1f left & 1f right fade
        assertEquals(1f to 1f, computeOffsetMarqueeEdgeFades(true, true, 180f, 400f, 48f, rtl = false))

        // Approaching cycle end (24px remaining -> 0.5f ramp down before snapping back to 0f)
        assertEquals(0.5f, computeOffsetMarqueeLeadingFade(376f, 400f, 48f), 0.001f)

        // Source contract: PlayerMarquee, MarqueeText, NowPlaying Line 1, and WidePlayer Line 1 all wire offset marquee
        val controlsSrc = readSrc("ui/player/PlayerControls.kt")
        assertTrue("PlayerMarquee must use rememberObsidianOffsetMarqueeState", controlsSrc.contains("rememberObsidianOffsetMarqueeState("))
        assertTrue("PlayerMarquee must use ObsidianOffsetMarqueeTrack", controlsSrc.contains("ObsidianOffsetMarqueeTrack("))

        val componentsSrc = readSrc("ui/components/Components.kt")
        assertTrue("MarqueeText must use ObsidianOffsetMarqueeTrack", componentsSrc.contains("ObsidianOffsetMarqueeTrack("))

        val nowPlayingSrc = readSrc("ui/player/NowPlaying.kt")
        val titleBlock = nowPlayingSrc.substringAfter("if (inHeader(PlayerPart.TITLE)) PlayerMarquee(").substringBefore("val translatedTitle =")
        assertTrue("NowPlaying Line 1 title PlayerMarquee must fillMaxWidth() for bounded viewport overflow detection", titleBlock.contains(".fillMaxWidth()"))
    }

    @Test
    fun marqueeStaticAlignment_preservesCenterEndRtlAndBeforeTitleWidth() {
        // LTR slack = 300 - 100 = 200
        assertEquals(0, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Start, rtl = false))
        assertEquals(0, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Unspecified, rtl = false))
        assertEquals(100, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Center, rtl = false))
        assertEquals(200, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.End, rtl = false))
        assertEquals(0, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Left, rtl = false))
        assertEquals(200, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Right, rtl = false))

        // RTL flips Start/End while preserving absolute Left/Right and Center
        assertEquals(200, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Start, rtl = true))
        assertEquals(0, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.End, rtl = true))
        assertEquals(100, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Center, rtl = true))
        assertEquals(0, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Left, rtl = true))
        assertEquals(200, computeMarqueeStaticAlignmentOffsetPx(300, 100, TextAlign.Right, rtl = true))

        // Zero slack / overflowing text clamps cleanly to 0
        assertEquals(0, computeMarqueeStaticAlignmentOffsetPx(100, 220, TextAlign.Center, rtl = false))
        assertEquals(0, computeMarqueeStaticAlignmentOffsetPx(100, 100, TextAlign.End, rtl = false))

        val controlsSrc = readSrc("ui/player/PlayerControls.kt")
        assertTrue("PlayerMarquee must forward style.textAlign into ObsidianOffsetMarqueeTrack", controlsSrc.contains("textAlign = style.textAlign"))

        val componentsSrc = readSrc("ui/components/Components.kt")
        val marqueeTextBody = componentsSrc.substringAfter("fun MarqueeText(").substringBefore("fun SongRow(")
        assertTrue("MarqueeText must forward style.textAlign into ObsidianOffsetMarqueeTrack", marqueeTextBody.contains("textAlign = style.textAlign"))

        val nowPlayingSrc = readSrc("ui/player/NowPlaying.kt")
        val beforeTitleBlock = nowPlayingSrc.substringAfter("cleanedBeforeTitle").substringBefore("cleanedBeforeArtist")
        assertTrue("Swipe-transition beforeTitle PlayerMarquee must apply fillMaxWidth() parity", beforeTitleBlock.contains(".fillMaxWidth()"))
    }

    @Test
    fun sortButton_usesPlan1BareIntangibleAffordanceAndPureWhiteCheck() {
        val componentsSrc = readSrc("ui/components/Components.kt")
        val sortBody = componentsSrc.substringAfter("fun <T> SortButton(").substringBefore("fun SortBar(")
        assertTrue("SortButton must tag sort_bare_action", sortBody.contains("sort_bare_action"))
        assertTrue("SortButton must enforce 48.dp touch target via minimumInteractiveComponentSize", sortBody.contains("minimumInteractiveComponentSize()"))
        assertTrue("SortButton must apply Plan 1 noctGhostAffordance", sortBody.contains("noctGhostAffordance("))
        assertTrue("SortButton must use NoctBareActionTokens ink and icon sizing", sortBody.contains("NoctBareActionTokens.BareActionInk") && sortBody.contains("NoctBareActionTokens.BareActionIconSize"))
        assertTrue("SortButton menu must use Z3 PrismDropdownMenu with pure-white selected check", sortBody.contains("PrismDropdownMenu(") && sortBody.contains("ObsidianColors.PureWhite"))
    }

    @Test
    fun localLibraryAndCollectionFilters_unifyUnderFramelessNoctGrammar() {
        val localSrc = readSrc("ui/screens/LocalMusicScreen.kt")
        val sectionChipsBody = localSrc.substringAfter("private fun SectionChips(").substringBefore("internal fun SectionsEditor(")
        assertFalse("LocalMusic SectionChips must not render boxed PrismChip", sectionChipsBody.contains("PrismChip("))
        assertTrue("LocalMusic SectionChips must delegate to shared 20.dp-rail PagerChips", sectionChipsBody.contains("PagerChips("))
        assertTrue("LocalMusic SectionChips must render Edit as frameless NoctBareAction", sectionChipsBody.contains("NoctBareAction(") && sectionChipsBody.contains("local_sections_edit_action"))

        val librarySrc = readSrc("ui/screens/LibraryScreen.kt")
        val libFilterBody = librarySrc
            .substringAfter("if (rearranging || onlyMoods || folders.isNotEmpty() || hiddenCount > 0)")
            .substringBefore("if (rearranging) item(span = { GridItemSpan(maxLineSpan) })")
        assertFalse("Library playlist filter row must not render boxed PrismChip", libFilterBody.contains("PrismChip("))
        assertTrue("Library playlist filter row must use NoctBareAction for Done/All exits", libFilterBody.contains("NoctBareAction("))
        assertTrue("Library playlist filter row must use NoctDotTabItem while preserving onlyFolders and hiddenPlaylists tags", libFilterBody.contains("NoctDotTabItem(") && libFilterBody.contains("\"onlyFolders\"") && libFilterBody.contains("\"hiddenPlaylists\""))

        val collectionSrc = readSrc("ui/screens/CollectionScreen.kt")
        val collectionFiltersBody = collectionSrc
            .substringAfter("if (kindChips) item(key = \"downloadKinds\")")
            .substringBefore("if (visible.isEmpty()) item {")
        assertFalse("Collection downloadKinds and genres rows must not render boxed PrismChip", collectionFiltersBody.contains("PrismChip("))
        assertTrue("Collection filters must use 20.dp-rail NoctDotTabItem and preserve downloadKind testTag", collectionFiltersBody.contains("NoctDotTabItem(") && collectionFiltersBody.contains("downloadKind:\${kind.name}") && collectionFiltersBody.contains("horizontal = 20.dp"))
    }
}
