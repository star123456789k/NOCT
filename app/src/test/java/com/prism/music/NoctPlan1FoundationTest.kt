package com.prism.music

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.prism.music.ui.theme.obsidian.NoctBareActionTokens
import com.prism.music.ui.theme.obsidian.NoctContinuousHeaderTokens
import com.prism.music.ui.theme.obsidian.NoctOverlayTokens
import com.prism.music.ui.theme.obsidian.ObsidianColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit & source-contract tests for NOCT v3.0 Plan 1/4:
 * - Z1/Z2/Z3 global overlay elevation opacity tokens
 * - Intangible Affordance 3-rule bare-action tokens & hitbox invariants
 * - Continuous 48.dp smoked header math & top/bottom decimal symmetry
 * - Global overlay wrapper & existing screen wiring (zero abrupt binary header toggles)
 */
class NoctPlan1FoundationTest {

    private fun srcRoot(): File =
        File("src/main/java/com/prism/music").let {
            if (it.exists()) it else File("app/src/main/java/com/prism/music")
        }

    @Test
    fun zAxisOverlayOpacityTokens_matchExact3TierSpecification() {
        // Z1: Video integrated overlay bar (#09090B @ 64% + blur + top 0.5.dp catchlight, 3s auto-hide)
        assertEquals(Color(0xFF09090B), NoctOverlayTokens.Z1BaseColor)
        assertEquals(0.64f, NoctOverlayTokens.Z1BackgroundAlpha, 1e-4f)
        assertEquals(Color(0xFF09090B).copy(alpha = 0.64f), NoctOverlayTokens.Z1Background)
        assertEquals(0.5.dp, NoctOverlayTokens.Z1TopCatchlightWidth)
        assertEquals(3_000L, NoctOverlayTokens.Z1AutoHideDelayMs)

        // Z2: Top/bottom symmetric smoked decks & bottom sheets (#09090B @ 94% ~ #101014 @ 98% + 0.5.dp white @ 0.06f)
        assertEquals(Color(0xFF09090B), NoctOverlayTokens.Z2DeckBaseColor)
        assertEquals(0.94f, NoctOverlayTokens.Z2DeckAlpha, 1e-4f)
        assertEquals(Color(0xFF09090B).copy(alpha = 0.94f), NoctOverlayTokens.Z2DeckBackground)
        assertEquals(Color(0xFF101014), NoctOverlayTokens.Z2SheetBaseColor)
        assertEquals(0.98f, NoctOverlayTokens.Z2SheetAlpha, 1e-4f)
        assertEquals(Color(0xFF101014).copy(alpha = 0.98f), NoctOverlayTokens.Z2SheetBackground)
        assertEquals(0.5.dp, NoctOverlayTokens.Z2HairlineWidth)
        assertEquals(0.06f, NoctOverlayTokens.Z2HairlineAlpha, 1e-5f)
        assertEquals(Color.White.copy(alpha = 0.06f), NoctOverlayTokens.Z2HairlineColor)

        // Z3: Dropdowns & popovers over text (#16161C @ 98% + #000000 @ 0.72f blur 24.dp + top 0.75.dp catchlight)
        assertEquals(Color(0xFF16161C), NoctOverlayTokens.Z3BaseColor)
        assertEquals(0.98f, NoctOverlayTokens.Z3BackgroundAlpha, 1e-4f)
        assertEquals(Color(0xFF16161C).copy(alpha = 0.98f), NoctOverlayTokens.Z3Background)
        assertEquals(0.72f, NoctOverlayTokens.Z3ShadowAlpha, 1e-4f)
        assertEquals(Color.Black.copy(alpha = 0.72f), NoctOverlayTokens.Z3ShadowColor)
        assertEquals(24.dp, NoctOverlayTokens.Z3ShadowBlurRadius)
        assertEquals(0.75.dp, NoctOverlayTokens.Z3TopCatchlightWidth)
    }

    @Test
    fun intangibleAffordanceTokens_satisfy3RulesAndPreserveGlobalTextSecondary() {
        // Rule 1: Static meta #767682 (Regular) vs Clickable bare action #D8D8E2 (Medium) + 16.dp icon
        assertEquals(Color(0xFF767682), NoctBareActionTokens.StaticMetaInk)
        assertEquals(FontWeight.Normal, NoctBareActionTokens.StaticMetaWeight)
        assertEquals(Color(0xFFD8D8E2), NoctBareActionTokens.BareActionInk)
        assertEquals(FontWeight.Medium, NoctBareActionTokens.BareActionWeight)
        assertEquals(16.dp, NoctBareActionTokens.BareActionIconSize)

        // Coexistence contract: existing global ObsidianColors.TextSecondary (#868692) remains untouched
        assertEquals(Color(0xFF868692), ObsidianColors.TextSecondary)
        assertEquals(Color(0xFF767682), ObsidianColors.BareActionStaticMeta)
        assertEquals(Color(0xFFD8D8E2), ObsidianColors.BareActionInk)

        // Rule 2: Ghost Surface on Press (0% idle -> 4.dp white @ 0.08f enter 80ms / exit 220ms + 0.96f scale)
        assertEquals(0f, NoctBareActionTokens.GhostIdleAlpha, 1e-5f)
        assertEquals(0.08f, NoctBareActionTokens.GhostPressedAlpha, 1e-5f)
        assertEquals(4.dp, NoctBareActionTokens.GhostSurfaceCornerRadius)
        assertEquals(80, NoctBareActionTokens.GhostEnterDurationMs)
        assertEquals(220, NoctBareActionTokens.GhostExitDurationMs)
        assertEquals(0.96f, NoctBareActionTokens.GhostPressScale, 1e-5f)

        // Rule 3: Visual spacing 16.dp separated from >= 48.dp physical touch target
        assertEquals(16.dp, NoctBareActionTokens.VisualSpacing)
        assertTrue(NoctBareActionTokens.MinTouchHeight >= 48.dp)
        assertTrue(NoctBareActionTokens.MinIconTouchSize >= 48.dp)
    }

    @Test
    fun continuousHeaderInterpolation_isSmoothAcross48dpAndSymmetricWithBottomDeck() {
        assertEquals(48.dp, NoctContinuousHeaderTokens.TransitionRange)
        assertEquals(Color(0xFF09090B), NoctContinuousHeaderTokens.TopScrimColor)
        assertEquals(0.50f, NoctContinuousHeaderTokens.TopScrimMaxAlpha, 1e-5f)
        assertEquals(Color(0xFFFFFFFF), NoctContinuousHeaderTokens.PureWhiteIconTint)

        val rangePx = 144f // e.g., 48.dp at 3x density

        // At 0.dp: background 0%, hairline 0%, top scrim 0.50f
        val p0 = NoctContinuousHeaderTokens.computeScrollProgress(0, 0, rangePx)
        assertEquals(0f, p0, 1e-5f)
        assertEquals(0f, NoctContinuousHeaderTokens.headerBackgroundAlpha(p0), 1e-5f)
        assertEquals(0f, NoctContinuousHeaderTokens.headerHairlineAlpha(p0), 1e-5f)
        assertEquals(0.50f, NoctContinuousHeaderTokens.headerTopScrimAlpha(p0), 1e-5f)

        // Midpoint (24.dp = 72px): background 47%, hairline 3%, top scrim 25%
        val pMid = NoctContinuousHeaderTokens.computeScrollProgress(0, 72, rangePx)
        assertEquals(0.5f, pMid, 1e-5f)
        assertEquals(0.47f, NoctContinuousHeaderTokens.headerBackgroundAlpha(pMid), 1e-5f)
        assertEquals(0.03f, NoctContinuousHeaderTokens.headerHairlineAlpha(pMid), 1e-5f)
        assertEquals(0.25f, NoctContinuousHeaderTokens.headerTopScrimAlpha(pMid), 1e-5f)

        // End of 48.dp band (144px): background 94%, hairline 6%, top scrim 0%
        val p1 = NoctContinuousHeaderTokens.computeScrollProgress(0, 144, rangePx)
        assertEquals(1f, p1, 1e-5f)
        assertEquals(NoctOverlayTokens.Z2DeckAlpha, NoctContinuousHeaderTokens.headerBackgroundAlpha(p1), 1e-5f)
        assertEquals(NoctOverlayTokens.Z2HairlineAlpha, NoctContinuousHeaderTokens.headerHairlineAlpha(p1), 1e-5f)
        assertEquals(0f, NoctContinuousHeaderTokens.headerTopScrimAlpha(p1), 1e-5f)

        // Hero boundary offset: stays 0f until boundary, interpolates continuously over 48.dp, clamps at 1f
        val boundaryPx = 600f
        assertEquals(0f, NoctContinuousHeaderTokens.computeScrollProgress(0, 500, rangePx, boundaryPx), 1e-5f)
        assertEquals(0f, NoctContinuousHeaderTokens.computeScrollProgress(0, 600, rangePx, boundaryPx), 1e-5f)
        assertEquals(0.5f, NoctContinuousHeaderTokens.computeScrollProgress(0, 672, rangePx, boundaryPx), 1e-5f)
        assertEquals(1f, NoctContinuousHeaderTokens.computeScrollProgress(0, 744, rangePx, boundaryPx), 1e-5f)
        assertEquals(1f, NoctContinuousHeaderTokens.computeScrollProgress(0, 999, rangePx, boundaryPx), 1e-5f)
        assertEquals(1f, NoctContinuousHeaderTokens.computeScrollProgress(1, 0, rangePx, boundaryPx), 1e-5f)
    }

    @Test
    fun globalWrappersAndExistingHeaders_usePlan1FoundationWithoutForbiddenPatterns() {
        val root = srcRoot()

        // Portrait MV overlay uses frameless optical halo controls (no Z1 border/box), while NowPlayingVideo retains foundation modifiers
        val nowPlayingSrc = File(root, "ui/player/NowPlaying.kt").readText()
        val nowPlayingVideoSrc = File(root, "ui/player/NowPlayingVideo.kt").readText()
        assertFalse(nowPlayingSrc.contains("z1VideoOverlayBarModifier()"))
        assertTrue(nowPlayingSrc.contains("noctOpticalControlHalo("))
        assertTrue(nowPlayingVideoSrc.contains("noctZ1VideoOverlaySurface()"))
        assertTrue(nowPlayingVideoSrc.contains("noctGhostAffordance("))

        // Z2 bottom deck + NoctBottomSheet exact hairline symmetry
        val mainActivitySrc = File(root, "MainActivity.kt").readText()
        val overlaysSrc = File(root, "ui/components/NoctOverlays.kt").readText()
        assertTrue(mainActivitySrc.contains("NoctOverlayTokens.z2BottomDeckBrush"))
        assertTrue(mainActivitySrc.contains("NoctOverlayTokens.Z2HairlineWidth"))
        assertTrue(mainActivitySrc.contains("NoctOverlayTokens.Z2HairlineColor"))
        assertTrue(overlaysSrc.contains("NoctOverlayTokens.Z2SheetBackground"))
        assertTrue(overlaysSrc.contains("NoctOverlayTokens.Z2HairlineColor"))

        // Z3 dropdowns & lyrics popovers (zero hardcoded #18181E)
        val componentsSrc = File(root, "ui/components/Components.kt").readText()
        val singControlsSrc = File(root, "ui/player/SingControls.kt").readText()
        assertTrue(componentsSrc.contains("NoctOverlayTokens.Z3Background"))
        assertTrue(componentsSrc.contains("NoctOverlayTokens.Z3ShadowBlurRadius"))
        assertFalse("PrismDropdownMenu must not hardcode 0xFF18181E", componentsSrc.contains("Color(0xFF18181E)"))
        assertTrue(singControlsSrc.contains("noctZ3PopoverSurface("))
        assertFalse("SingControls must not hardcode 0xFF18181E", singControlsSrc.contains("0xFF18181E"))

        // Continuous smoked headers across SubPage, Settings, Artist, Collection, Home, Library, Replay
        val continuousTargets = listOf(
            "ui/components/Design.kt",
            "ui/screens/settings/SettingsPageScaffold.kt",
            "ui/screens/ArtistScreen.kt",
            "ui/screens/CollectionScreen.kt",
            "ui/screens/HomeScreen.kt",
            "ui/screens/LibraryScreen.kt",
            "ui/screens/ReplayScreen.kt",
        )
        continuousTargets.forEach { rel ->
            val src = File(root, rel).readText()
            assertTrue("$rel must use rememberContinuousScrollProgress", src.contains("rememberContinuousScrollProgress("))
            assertFalse("$rel must not use binary animateFloatAsState(if (scrolled)", src.contains("animateFloatAsState(if (scrolled)"))
            assertFalse("$rel must not use binary animateFloatAsState(if (topScrolled)", src.contains("if (topScrolled) 1f else 0f"))
            assertFalse("$rel must not use binary animateFloatAsState(if (anyScrolled)", src.contains("if (anyScrolled) 1f else 0f"))
        }

        // Pure-white frameless header icons wired into top-bar screens
        listOf(
            "ui/components/Design.kt",
            "ui/screens/settings/SettingsPageScaffold.kt",
            "ui/screens/ArtistScreen.kt",
            "ui/screens/CollectionScreen.kt",
        ).forEach { rel ->
            val src = File(root, rel).readText()
            assertTrue("$rel must use NoctContinuousSmokedHeader", src.contains("NoctContinuousSmokedHeader("))
            assertTrue("$rel must use NoctHeaderIconButton", src.contains("NoctHeaderIconButton("))
        }
    }
}
