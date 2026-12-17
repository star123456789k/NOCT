package com.prism.music

import androidx.compose.ui.unit.dp
import com.prism.music.custom.LiquidCapsuleMotion
import com.prism.music.data.prefs.AppSettings
import com.prism.music.ui.Routes
import com.prism.music.ui.player.NoctMotionPhysics
import com.prism.music.ui.screens.LookChoices
import com.prism.music.ui.screens.ScreenChange
import com.prism.music.ui.theme.obsidian.NoctMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for NOCT Signature Motion Physics ("Weighted Silk & Optical Focus"),
 * route classification (Sequential Tab Fade-Through vs 3D Depth Parallax Push/Pop),
 * player Z-axis modal lift & stagger timings, Artist hero optical reveal tokens,
 * and backward-compatible 2-option transition settings migration.
 */
class NoctMotionTest {

    @Test
    fun noctMotionCoreTokensEnforceZeroOvershootWeightedSilkPhysics() {
        // Core weighted spring: damping 0.90, stiffness 340 (zero overshoot)
        val weighted = NoctMotion.weightedSpring<Float>()
        assertEquals(0.90f, weighted.dampingRatio, 1e-4f)
        assertEquals(340f, weighted.stiffness, 1e-4f)

        // Floating Dock Gliding Pill spring: damping 0.84, stiffness 420 (no cartoon bounce)
        val pill = NoctMotion.pillGlideSpring()
        assertEquals(0.84f, pill.dampingRatio, 1e-4f)
        assertEquals(420f, pill.stiffness, 1e-4f)
        assertEquals(pill.dampingRatio, LiquidCapsuleMotion.capsuleSpringSpec().dampingRatio, 1e-4f)
        assertEquals(pill.stiffness, LiquidCapsuleMotion.capsuleSpringSpec().stiffness, 1e-4f)

        // Mini <-> Full Player Z-axis modal lift spring: damping 0.88, stiffness 300
        val modal = NoctMotion.playerModalSpring()
        assertEquals(0.88f, modal.dampingRatio, 1e-4f)
        assertEquals(300f, modal.stiffness, 1e-4f)
        assertEquals(0.88f, NoctMotionPhysics.morphOpenSpring().dampingRatio, 1e-4f)
        assertEquals(300f, NoctMotionPhysics.morphOpenSpring().stiffness, 1e-4f)
        assertEquals(0.88f, NoctMotionPhysics.morphCloseSpring().dampingRatio, 1e-4f)
        assertEquals(300f, NoctMotionPhysics.morphCloseSpring().stiffness, 1e-4f)

        // NoctSilkEasing responds rapidly at 25% and settles smoothly to 1.0 without overshoot
        val early = NoctMotion.NoctSilkEasing.transform(0.25f)
        val mid = NoctMotion.NoctSilkEasing.transform(0.50f)
        val end = NoctMotion.NoctSilkEasing.transform(1.0f)
        assertTrue("Expected immediate response (> 0.65 at t=0.25), got $early", early > 0.65f && early < 1.0f)
        assertTrue("Expected monotonic settle without overshoot, got mid=$mid", mid > early && mid <= 1.0f)
        assertEquals(1.0f, end, 1e-4f)
    }

    @Test
    fun noctMotionDurationsAndSpatialConstantsMatchSpec() {
        // 1. Sequential Obsidian Fade-Through Tabs (240ms total, zero ghosting overlap)
        assertEquals(80, NoctMotion.TAB_EXIT_MS)
        assertEquals(80, NoctMotion.TAB_ENTER_DELAY_MS)
        assertEquals(160, NoctMotion.TAB_ENTER_MS)
        assertEquals(240, NoctMotion.TAB_TOTAL_MS)
        assertTrue(NoctMotion.TAB_ENTER_DELAY_MS >= NoctMotion.TAB_EXIT_MS)
        assertEquals(0.985f, NoctMotion.TAB_EXIT_SCALE, 1e-4f)
        assertEquals(8.dp, NoctMotion.TAB_ENTER_TRANSLATION_Y_DP)

        // 2. 3D Depth Parallax Push / Pop
        assertEquals(340, NoctMotion.PUSH_MS)
        assertEquals(110, NoctMotion.PUSH_ALPHA_MS)
        assertEquals(260, NoctMotion.POP_MS)
        assertEquals(0.28f, NoctMotion.PUSH_ENTER_OFFSET_FRACTION, 1e-4f)
        assertEquals(0.08f, NoctMotion.PUSH_EXIT_OFFSET_FRACTION, 1e-4f)
        assertEquals(0.955f, NoctMotion.PUSH_RETREAT_SCALE, 1e-4f)
        assertEquals(0.50f, NoctMotion.PUSH_RETREAT_SCRIM_ALPHA, 1e-4f)

        // 3. Mini <-> Full Player Z-Axis Lift & Mode Switch
        assertEquals(380, NoctMotion.PLAYER_MODAL_MS)
        assertEquals(0.93f, NoctMotion.PLAYER_HOST_MIN_SCALE, 1e-4f)
        assertEquals(24.dp, NoctMotion.PLAYER_HOST_CORNER_DP)
        assertEquals(0.40f, NoctMotion.PLAYER_HOST_SCRIM_ALPHA, 1e-4f)
        assertEquals(60, NoctMotion.PLAYER_CONTROLS_STAGGER_MS)
        assertEquals(12.dp, NoctMotion.PLAYER_CONTROLS_RISE_DP)
        assertEquals(280, NoctMotion.PLAYER_MODE_MS)
        assertEquals(10.dp, NoctMotion.PLAYER_MODE_RISE_DP)

        // 4. Artist Hero Optical Focus Reveal
        assertEquals(420, NoctMotion.HERO_PHOTO_MS)
        assertEquals(1.05f, NoctMotion.HERO_PHOTO_START_SCALE, 1e-4f)
        assertEquals(80, NoctMotion.HERO_TITLE_STAGGER_MS)
        assertEquals(380, NoctMotion.HERO_TITLE_MS)
        assertEquals(12.dp, NoctMotion.HERO_TITLE_RISE_DP)
    }

    @Test
    fun routeClassificationSeparatesBottomTabFadeThroughFromHierarchyParallaxPush() {
        // Bottom peer tabs -> Sequential Obsidian Fade-Through
        assertTrue(NoctMotion.isBottomTabTransition(Routes.HOME, Routes.EXPLORE))
        assertTrue(NoctMotion.isBottomTabTransition(Routes.EXPLORE, Routes.REPLAY))
        assertTrue(NoctMotion.isBottomTabTransition(Routes.REPLAY, Routes.LIBRARY))
        assertTrue(NoctMotion.isBottomTabTransition(Routes.LIBRARY, Routes.SEARCH))
        assertTrue(NoctMotion.isBottomTabTransition(Routes.SEARCH, Routes.HOME))

        // Hierarchy pushes -> 3D Depth Parallax Push/Pop
        assertFalse(NoctMotion.isBottomTabTransition(Routes.HOME, Routes.SETTINGS))
        assertFalse(NoctMotion.isBottomTabTransition(Routes.SETTINGS, "settings/theme_colors?find=null"))
        assertFalse(NoctMotion.isBottomTabTransition(Routes.HOME, "artist/UC12345"))
        assertFalse(NoctMotion.isBottomTabTransition(Routes.LIBRARY, "playlist/PL999"))
        assertFalse(NoctMotion.isBottomTabTransition(Routes.SEARCH, "album/MPREb_123"))
        assertFalse(NoctMotion.isBottomTabTransition("artist/UC12345", "album/MPREb_123"))
    }

    @Test
    fun screenChangeSettingsConsolidateToTwoOptionsWithLegacyMigration() {
        assertEquals(2, ScreenChange.entries.size)
        assertEquals(ScreenChange.NOCT_MOTION, ScreenChange.entries[0])
        assertEquals(ScreenChange.REDUCE_MOTION, ScreenChange.entries[1])

        val base = AppSettings()

        // Legacy "페이드" (screenFades = true, pageSlide = false) -> NOCT_MOTION
        val legacyFade = base.copy(behavior = base.behavior.copy(screenFades = true, pageSlide = false))
        assertEquals(ScreenChange.NOCT_MOTION, LookChoices.screenChange(legacyFade))

        // Legacy "슬라이드" (screenFades = true, pageSlide = true) -> NOCT_MOTION
        val legacySlide = base.copy(behavior = base.behavior.copy(screenFades = true, pageSlide = true))
        assertEquals(ScreenChange.NOCT_MOTION, LookChoices.screenChange(legacySlide))

        // Legacy "없음" (screenFades = false, pageSlide = false/true) -> REDUCE_MOTION
        val legacyNone = base.copy(behavior = base.behavior.copy(screenFades = false, pageSlide = false))
        assertEquals(ScreenChange.REDUCE_MOTION, LookChoices.screenChange(legacyNone))
        val legacyNoneSlide = base.copy(behavior = base.behavior.copy(screenFades = false, pageSlide = true))
        assertEquals(ScreenChange.REDUCE_MOTION, LookChoices.screenChange(legacyNoneSlide))

        // Saving consolidated choices round-trips cleanly
        val (noctFades, noctSlide) = LookChoices.screenChangeValues(ScreenChange.NOCT_MOTION)
        assertTrue(noctFades)
        assertTrue(noctSlide)
        val (redFades, redSlide) = LookChoices.screenChangeValues(ScreenChange.REDUCE_MOTION)
        assertFalse(redFades)
        assertFalse(redSlide)
    }

    @Test
    fun reducedMotionHonorsAppSettingScreenChoiceAndOsAnimatorScaleZero() {
        assertFalse(NoctMotion.isMotionReduced(reduceMotionSetting = false, screenTransitionsEnabled = true, animatorDurationScale = 1f))
        assertTrue(NoctMotion.isMotionReduced(reduceMotionSetting = true, screenTransitionsEnabled = true, animatorDurationScale = 1f))
        assertTrue(NoctMotion.isMotionReduced(reduceMotionSetting = false, screenTransitionsEnabled = false, animatorDurationScale = 1f))
        assertTrue(NoctMotion.isMotionReduced(reduceMotionSetting = false, screenTransitionsEnabled = true, animatorDurationScale = 0f))

        // Explore outside active bottom tabs pushes with 3D Depth Parallax instead of Tab Fade
        assertFalse(
            NoctMotion.isBottomTabTransition(
                Routes.SEARCH,
                Routes.EXPLORE,
                activeTabRoutes = setOf(Routes.HOME, Routes.REPLAY, Routes.LIBRARY, Routes.SEARCH),
            ),
        )

        // Transition factories construct cleanly across all permutations (normal/reduced, LTR/RTL, predictive back)
        assertNotNull(NoctMotion.tabEnterTransition(reducedMotion = false, enterTranslationYPx = 24))
        assertNotNull(NoctMotion.tabExitTransition(reducedMotion = false))
        assertNotNull(NoctMotion.tabEnterTransition(reducedMotion = true, enterTranslationYPx = 24))
        assertNotNull(NoctMotion.tabExitTransition(reducedMotion = true))
        assertNotNull(NoctMotion.pushEnterTransition(reducedMotion = false, rtl = false))
        assertNotNull(NoctMotion.pushExitTransition(reducedMotion = false, rtl = true))
        assertNotNull(NoctMotion.popEnterTransition(reducedMotion = false, rtl = false))
        assertNotNull(NoctMotion.popEnterTransition(reducedMotion = false, rtl = false, predictiveBack = true))
        assertNotNull(NoctMotion.popExitTransition(reducedMotion = false, rtl = false, predictiveBack = true))
        assertNotNull(NoctMotion.popExitTransition(reducedMotion = true, rtl = false, predictiveBack = true))
    }

    @Test
    fun coverFlightDismissFractionAndReducedMotionSafetyWorkCleanly() {
        com.prism.music.ui.player.CoverFlight.dismissFraction = 0.45f
        com.prism.music.ui.player.CoverFlight.clearMorph()
        assertEquals(0f, com.prism.music.ui.player.CoverFlight.dismissFraction, 1e-4f)
        assertFalse(com.prism.music.ui.player.CoverFlight.openedFromDrag)

        com.prism.music.ui.player.CoverFlight.dismissFraction = 0.72f
        com.prism.music.ui.player.CoverFlight.resetForTest()
        assertEquals(0f, com.prism.music.ui.player.CoverFlight.dismissFraction, 1e-4f)
        assertFalse(com.prism.music.ui.player.CoverFlight.openedFromDrag)

        val screenChangeReduced = NoctMotion.isMotionReduced(
            reduceMotionSetting = false,
            screenTransitionsEnabled = false,
            animatorDurationScale = 1f,
        )
        assertTrue(screenChangeReduced)
        assertFalse(
            com.prism.music.ui.player.CoverFlight.returnsWith(
                flight = true,
                back = true,
                reduceMotion = screenChangeReduced,
            ),
        )
    }

    @Test
    fun navTransitionRegistryTracksEntriesIndependentlyWithoutSnapshotWrites() {
        val registry = com.prism.music.ui.theme.obsidian.NoctNavTransitionRegistry()
        registry.record(initialEntryId = "home-1", targetEntryId = "artist-1", kind = com.prism.music.ui.theme.obsidian.NoctNavTransitionKind.PUSH)
        assertEquals(com.prism.music.ui.theme.obsidian.NoctNavTransitionKind.PUSH, registry.kindOf("home-1"))
        assertEquals(com.prism.music.ui.theme.obsidian.NoctNavTransitionKind.PUSH, registry.kindOf("artist-1"))

        registry.record(initialEntryId = "artist-1", targetEntryId = "home-1", kind = com.prism.music.ui.theme.obsidian.NoctNavTransitionKind.POP)
        assertEquals(com.prism.music.ui.theme.obsidian.NoctNavTransitionKind.POP, registry.kindOf("artist-1"))
        assertEquals(com.prism.music.ui.theme.obsidian.NoctNavTransitionKind.POP, registry.kindOf("home-1"))

        registry.forget("artist-1")
        assertEquals(com.prism.music.ui.theme.obsidian.NoctNavTransitionKind.TAB, registry.kindOf("artist-1"))
        assertEquals(com.prism.music.ui.theme.obsidian.NoctNavTransitionKind.POP, registry.kindOf("home-1"))
    }

    @Test
    fun playerPanelRevealStaysClearWhileCoverShrinksThenRisesMonotonically() {
        assertEquals(0f, NoctMotion.playerPanelReveal(0f), 1e-4f)
        assertEquals(0f, NoctMotion.playerPanelReveal(0.20f), 1e-4f)
        assertEquals(0f, NoctMotion.playerPanelReveal(0.35f), 1e-4f)
        val mid = NoctMotion.playerPanelReveal(0.675f)
        assertTrue("Expected mid reveal near 0.5, got $mid", mid in 0.45f..0.55f)
        assertEquals(1f, NoctMotion.playerPanelReveal(1.0f), 1e-4f)
    }
}
