package com.prism.music

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.prism.music.ui.theme.obsidian.NoctBoxBudgetTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * NOCT v3.0 Plan 3/4 verification tests:
 * - Shared Plan 3 frameless primitives & tokens (`NoctBoxBudgetTokens`)
 * - All 7 Box-Budget dismantling targets (Queue, Comments, Hero/MV Z1, Captions, Search recents,
 *   Artist/Library/Explore/AI Report, Display & Effects sheet)
 * - Both structural finishes (top-only 0.75.dp elliptical card catchlight & open 4-col QuickActions bar)
 */
class NoctPlan3BoxBudgetTest {

    private fun readSource(relativePath: String): String {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath"),
            File("../app/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Source file not found: $relativePath (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    @Test
    fun boxBudgetTokens_matchPlan3Specification() {
        assertEquals(4.dp, NoctBoxBudgetTokens.DotTabIndicatorSize)
        assertEquals(16.dp, NoctBoxBudgetTokens.ModeDashWidth)
        assertEquals(1.5.dp, NoctBoxBudgetTokens.ModeDashHeight)
        assertEquals(Color(0xFF141418), NoctBoxBudgetTokens.RecentTagFill)
        assertEquals(4.dp, NoctBoxBudgetTokens.RecentTagCornerRadius)
        assertEquals(0.75.dp, NoctBoxBudgetTokens.CardTopCatchlightWidth)
        assertEquals(0.22f, NoctBoxBudgetTokens.CardTopCatchlightPeakAlpha, 1e-6f)
    }

    @Test
    fun target1_queueTopSixBoxes_dismantledToFramelessBareActionsAndActiveDashModes() {
        val src = readSource("src/main/java/com/prism/music/ui/player/PlayerQueue.kt")
        val headerAndHelpers = src.substringAfter("internal fun QueueHeader(")
            .substringBefore("private fun djBadge(")

        assertTrue("QueueHeader must use NoctBareIconButton for lock", headerAndHelpers.contains("NoctBareIconButton("))
        assertTrue("QueueChip must delegate to Plan 1 NoctBareAction", headerAndHelpers.contains("NoctBareAction("))
        assertTrue("QueueModeToggleChip must delegate to NoctBareModeToggle", headerAndHelpers.contains("NoctBareModeToggle("))
        assertFalse("QueueHeader/Chips must not retain boxed SurfaceLevel2", headerAndHelpers.contains("ObsidianColors.SurfaceLevel2"))
        assertFalse("QueueHeader/Chips must not retain boxed obsidianSpecularStroke", headerAndHelpers.contains("obsidianSpecularStroke("))
        assertTrue("Queue mode toolbar must preserve testTags", src.contains("queue_shuffle_chip") && src.contains("queue_repeat_chip") && src.contains("queue_autoplay_chip"))
    }

    @Test
    fun target2_commentsSheetTopFourBoxes_dismantledToBareActionsAndDotTabs() {
        val src = readSource("src/main/java/com/prism/music/custom/YouTubeCommentsSheet.kt")
        val header = src.substringAfter("private fun CommentsHeader(")
            .substringBefore("/**\n * Unified Obsidian monochrome avatar")

        assertTrue("CommentsHeader must use NoctDotTabItem for sort options", header.contains("NoctDotTabItem("))
        assertTrue("CommentsHeader must use NoctBareIconButton for refresh/close", header.contains("NoctBareIconButton("))
        assertTrue("CommentsHeader must apply Plan 1 noctGhostAffordance", header.contains("noctGhostAffordance("))
        assertFalse("CommentsHeader must not define boxed CommentGlassSortChip", header.contains("CommentGlassSortChip"))
        assertFalse("CommentsHeader must not render boxed SurfaceLevel2 chips", header.contains("ObsidianColors.SurfaceLevel2"))
        assertFalse("CommentsHeader must not render boxed obsidianSpecularStroke", header.contains("obsidianSpecularStroke("))
        assertTrue("CommentsHeader must preserve summary & batch translate testTags", header.contains("comments_summary_toggle_button") && header.contains("comments_batch_translate_button"))
    }

    @Test
    fun target3_heroTopBarsAndMvOverlay_unifyIntoFramelessIconsAndSingleZ1Bar() {
        val collectionSrc = readSource("src/main/java/com/prism/music/ui/screens/CollectionScreen.kt")
        val collectionTopBar = collectionSrc.substringAfter("private fun CollectionTopBar(")
            .substringBefore("private fun Header(")
        assertTrue("CollectionTopBar uses NoctContinuousSmokedHeader", collectionTopBar.contains("NoctContinuousSmokedHeader("))
        assertTrue("CollectionTopBar uses frameless NoctHeaderIconButton", collectionTopBar.contains("NoctHeaderIconButton("))

        val artistSrc = readSource("src/main/java/com/prism/music/ui/screens/ArtistScreen.kt")
        val artistTopBar = artistSrc.substringAfter("internal fun ArtistTopBar(")
            .substringBefore("private fun AppleHeader(")
        assertTrue("ArtistTopBar uses NoctContinuousSmokedHeader", artistTopBar.contains("NoctContinuousSmokedHeader("))
        assertTrue("ArtistTopBar uses frameless NoctHeaderIconButton", artistTopBar.contains("NoctHeaderIconButton("))

        val nowPlayingSrc = readSource("src/main/java/com/prism/music/ui/player/NowPlaying.kt")
        val mvOverlay = nowPlayingSrc.substringAfter("val renderOverlayChips:")
            .substringBefore("val videoSlotHeight =")
        assertFalse("Portrait MV overlay must not draw boxed Z1 blur/gloss bar", mvOverlay.contains("z1VideoOverlayBarModifier()"))
        assertTrue("Portrait MV overlay uses frameless soft radial optical halo", mvOverlay.contains("noctOpticalControlHalo("))
        assertTrue("Portrait MV bar integrates leading MV control", mvOverlay.contains("video_overlay_mv_toggle") && mvOverlay.contains("\"MV\""))
        assertTrue("Portrait MV bar integrates Fit/Fill, PiP, and Fullscreen", mvOverlay.contains("VideoFillArrowsIcon") && mvOverlay.contains("PictureInPicture") && mvOverlay.contains("PrismIcons.Fullscreen"))

        val videoSrc = readSource("src/main/java/com/prism/music/ui/player/NowPlayingVideo.kt")
        val hudBtn = videoSrc.substringAfter("private fun FullscreenHudIconButton(")
            .substringBefore("private fun FullscreenVideoOptionsSheet(")
        assertTrue("FullscreenHudIconButton uses frameless noctGhostAffordance", hudBtn.contains("noctGhostAffordance("))
        assertFalse("FullscreenHudIconButton must not render individual boxed SurfaceLevel2", hudBtn.contains("ObsidianColors.SurfaceLevel2"))
    }

    @Test
    fun target4_captionsSheet_dismantlesFifteenLanguageBoxesIntoFlatHairlineList() {
        val src = readSource("src/main/java/com/prism/music/ui/components/VideoDownloadSheet.kt")
        val captionSection = src.substringAfter("fun VideoCaptionSheet(")
            .substringBefore("internal fun isCaptionTrackSelected(")

        assertTrue("VideoCaptionSheet must separate flat rows with NoctFlatSheetDivider", captionSection.contains("NoctFlatSheetDivider("))
        assertTrue("VideoCaptionSheet must use NoctDotTabItem for display modes", captionSection.contains("NoctDotTabItem("))
        assertTrue("VideoCaptionSheet auto-translate back button must be frameless NoctBareIconButton", captionSection.contains("NoctBareIconButton("))
        assertTrue("CaptionSimpleRow must wire Plan 1 noctGhostAffordance", captionSection.contains("noctGhostAffordance("))
        assertFalse("VideoCaptionSheet must not draw per-row RoundedCornerShape(13.dp) boxes", captionSection.contains("RoundedCornerShape(13.dp)"))
        assertFalse("VideoCaptionSheet must not draw per-row SurfaceLevel2 boxes", captionSection.contains("ObsidianColors.SurfaceLevel2"))
        assertFalse("VideoCaptionSheet must not draw per-row obsidianSpecularStroke borders", captionSection.contains("obsidianSpecularStroke("))
    }

    @Test
    fun target5_searchRecentChips_removeAllClockIconsAndBorders() {
        val src = readSource("src/main/java/com/prism/music/ui/screens/SearchLanding.kt")
        val recentFn = src.substringAfter("internal fun RecentSearchChips(")
            .substringBefore("internal fun SearchLanding(")

        assertFalse("RecentSearchChips must remove all duplicate PrismIcons.History clock icons", recentFn.contains("PrismIcons.History"))
        assertFalse("RecentSearchChips must not draw 0.5.dp borders", recentFn.contains(".border("))
        assertTrue("RecentSearchChips must use borderless #141418 RecentTagFill", recentFn.contains("NoctBoxBudgetTokens.RecentTagFill"))
        assertTrue("RecentSearchChips must wire noctGhostAffordance", recentFn.contains("noctGhostAffordance("))
        assertTrue("SearchLanding Clear All must use NoctBareAction", src.contains("clear_all_recent_searches") && src.contains("NoctBareAction("))
    }

    @Test
    fun target6_remainingFourScreens_dismantleSecondaryBoxes() {
        // 6a. Artist action row
        val artistSrc = readSource("src/main/java/com/prism/music/ui/screens/ArtistScreen.kt")
        val artistActions = artistSrc.substringAfter("private fun HeroFollowPill(")
            .substringBefore("private fun PlayCapsule(")
        assertTrue("Artist follow pill must use frameless NoctBareAction", artistActions.contains("NoctBareAction("))
        assertTrue("Artist secondary icons must use frameless NoctBareIconButton", artistActions.contains("NoctBareIconButton("))
        assertFalse("Artist secondary actions must not draw boxed SurfaceLevel2", artistActions.contains("ObsidianColors.SurfaceLevel2"))
        assertTrue("Artist primary PlayCapsule box remains pure white", artistSrc.contains("private fun PlayCapsule(") && artistSrc.contains("if (dark) Color.White"))

        // 6b. Library Downloads sub-tabs
        val librarySrc = readSource("src/main/java/com/prism/music/ui/screens/LibraryScreen.kt")
        val dlChips = librarySrc.substringAfter("item(key = \"dl-kind-chips\"")
            .substringBefore("item(key = \"dl-summary-bar\"")
        assertTrue("Library Downloads uses frameless NoctDotTabItem", dlChips.contains("NoctDotTabItem("))
        assertTrue("Library Downloads formats counts with thousands commas", dlChips.contains("%,d"))
        assertFalse("Library Downloads must not use boxed PrismChip", dlChips.contains("PrismChip("))
        assertTrue("Library Downloads preserves testTags", dlChips.contains("library_downloads_songs") && dlChips.contains("library_downloads_videos"))

        // 6c. Explore country selector
        val exploreSrc = readSource("src/main/java/com/prism/music/ui/screens/ExploreScreen.kt")
        val appleHeader = exploreSrc.substringAfter("item(\"appleChartsHeader\")")
            .substringBefore("if (page.topSongs.isNotEmpty())")
        val ytHeader = exploreSrc.substringAfter("item(\"chartsHeader\")")
            .substringBefore("exploreShelves(page.shelves")
        assertTrue("Apple Music Charts merges inline NoctBareAction country dropdown", appleHeader.contains("NoctBareAction(") && appleHeader.contains("explore_country_selector"))
        assertFalse("Apple Music Charts must not use boxed PrismChip", appleHeader.contains("PrismChip("))
        assertTrue("YouTube Music Charts merges inline NoctBareAction country dropdown", ytHeader.contains("NoctBareAction(") && ytHeader.contains("explore_country_selector"))
        assertFalse("YouTube Music Charts must not use boxed PrismChip", ytHeader.contains("PrismChip("))

        // 6d. AI Replay report tags
        val replaySrc = readSource("src/main/java/com/prism/music/custom/AiReplayReportCard.kt")
        val quickRow = replaySrc.substringAfter("private fun QuickLocalSignalRow(")
            .substringBefore("private fun GlassPrimaryActionBar(")
        assertTrue("AI Replay report renders single tabular metadata line", quickRow.contains("ai_replay_meta_line") && quickRow.contains("fontFeatureSettings = \"tnum\""))
        assertFalse("AI Replay report must remove boxed GlassTagChip", replaySrc.contains("private fun GlassTagChip("))
    }

    @Test
    fun target7_displayAndEffectsSheet_flattensThreeCardsAndFiveHapticBoxes() {
        val src = readSource("src/main/java/com/prism/music/ui/player/PlayerOptions.kt")
        val cardBody = src.substringAfter("private fun VisualizerModeQuickCard(")
            .substringBefore("private fun ActionItem.tile(")

        assertTrue("Display & Effects sheet uses flat sections with NoctFlatSheetDivider", cardBody.contains("OptionFlatSection(") && cardBody.contains("NoctFlatSheetDivider("))
        assertFalse("Display & Effects sheet must not wrap 3 sections in OptionSectionCard / SurfaceLevel1 boxes", cardBody.contains("OptionSectionCard(") || cardBody.contains("ObsidianColors.SurfaceLevel1"))
        assertTrue("Haptics uses frameless horizontal NoctDotTabItem selector", cardBody.contains("haptic_dot_selector_row") && cardBody.contains("NoctDotTabItem("))
        assertFalse("Auto mood effects must not render manual mood_effects_chip_row", cardBody.contains("mood_effects_chip_row"))
        assertTrue("Auto mood effects toggle clears manual override when enabled", cardBody.contains("onSelectMoodOverride(\"\")"))
        assertFalse("Display & Effects sheet must not retain boxed optionPillMod", cardBody.contains("optionPillMod("))
    }

    @Test
    fun structuralFinishes_genreCardsUseTopEllipticalCatchlightAndQuickActionsUsesOpenHairlineBar() {
        // Finish 1: Search & Components geometric genre cards
        val searchSrc = readSource("src/main/java/com/prism/music/ui/screens/SearchLanding.kt")
        val prismTile = searchSrc.substringAfter("internal fun PrismMoodTile(")
            .substringBefore("internal fun ArrangeSearchSheet(")
        assertTrue("PrismMoodTile applies top-only 0.75.dp elliptical catchlight", prismTile.contains("noctEllipticalTopCatchlight("))
        assertFalse("PrismMoodTile removes bottom rainbow spectrum bar", prismTile.contains("PrismTokens.spectrumColors"))

        val componentsSrc = readSource("src/main/java/com/prism/music/ui/components/Components.kt")
        val moodTile = componentsSrc.substringAfter("fun MoodTile(")
            .substringBefore("private fun Color.compositeOverBlack()")
        assertTrue("MoodTile applies top-only 0.75.dp elliptical catchlight", moodTile.contains("noctEllipticalTopCatchlight("))
        assertFalse("MoodTile removes 4-sided liquidGlassChrome border", moodTile.contains("liquidGlassChrome("))

        // Finish 2: ActionSheet QuickActions open 4-column bar
        val sheetSrc = readSource("src/main/java/com/prism/music/ui/components/ActionSheet.kt")
        val quickActions = sheetSrc.substringAfter("fun QuickActions(")
            .substringBefore("fun ActionGroup(")
        assertTrue("QuickActions renders open hairline bar testTag", quickActions.contains("action_sheet_open_quick_bar"))
        assertTrue("QuickActions frames bar ONLY with top and bottom NoctFlatSheetDivider", quickActions.split("NoctFlatSheetDivider(").size - 1 == 2)
        assertTrue("QuickActions uses Plan 1 noctGhostAffordance", quickActions.contains("noctGhostAffordance("))
        assertFalse("QuickActions removes 4 individual boxed 46.dp tiles", quickActions.contains("size(46.dp)") || quickActions.contains("obsidianSpecularStroke("))
    }
}
