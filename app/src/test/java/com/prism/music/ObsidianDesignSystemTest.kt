package com.prism.music

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianMoodExtractor
import com.prism.music.ui.theme.obsidian.ObsidianMoodPalette
import com.prism.music.ui.theme.obsidian.ObsidianTypography
import com.prism.music.ui.theme.obsidian.concentricRadius
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ObsidianDesignSystemTest {

    @Before
    fun setUp() {
        ObsidianMoodExtractor.clearCache()
    }

    @Test
    fun obsidianColors_enforceOledSafeFixedHexTiersWithoutPureBlackSurfaces() {
        val c = ObsidianColors()
        val pureBlack = Color(0xFF000000)

        assertEquals(Color(0xFF09090B), c.canvas)
        assertEquals(Color(0xFF141417), c.surface1)
        assertEquals(Color(0xFF1E1E24), c.surface2)
        assertEquals(Color(0xFF282830), c.surface3)
        assertEquals(Color(0xFFFFFFFF), c.anchorFill)
        assertEquals(pureBlack, c.anchorContent)

        // All 4 OLED surfaces must never be pure #000000
        assertNotEquals(pureBlack, c.canvas)
        assertNotEquals(pureBlack, c.surface1)
        assertNotEquals(pureBlack, c.surface2)
        assertNotEquals(pureBlack, c.surface3)

        // Companion static tokens match instance defaults
        assertEquals(c.canvas, ObsidianColors.Canvas)
        assertEquals(c.surface1, ObsidianColors.SurfaceLevel1)
        assertEquals(c.surface2, ObsidianColors.SurfaceLevel2)
        assertEquals(c.surface3, ObsidianColors.SurfaceLevel3)
        assertEquals(c.anchorFill, ObsidianColors.AnchorFill)
        assertEquals(c.anchorContent, ObsidianColors.AnchorInk)
    }

    @Test
    fun obsidianTypography_disablesFontPaddingGloballyAndEnablesTabularNums() {
        val typo = ObsidianTypography.create()
        val allStyles = listOf(
            typo.displayLarge,
            typo.displayMedium,
            typo.headlineLarge,
            typo.headlineMedium,
            typo.titleLarge,
            typo.titleMedium,
            typo.titleSmall,
            typo.bodyLarge,
            typo.bodyMedium,
            typo.bodySmall,
            typo.labelLarge,
            typo.labelMedium,
            typo.labelSmall,
            typo.timeDisplay,
            typo.timeCompact,
            typo.statHero,
            typo.statNumber,
            typo.labelTabular,
        )
        allStyles.forEach { style ->
            assertEquals(false, style.platformStyle?.paragraphStyle?.includeFontPadding)
        }

        // Time and numeric stat styles enforce tabular figures ("tnum")
        listOf(
            typo.timeDisplay,
            typo.timeCompact,
            typo.statHero,
            typo.statNumber,
            typo.labelTabular,
        ).forEach { numericStyle ->
            assertEquals("tnum", numericStyle.fontFeatureSettings)
        }
    }

    @Test
    fun concentricRadius_subtractsPaddingAndClampsToMinimum4Dp() {
        assertEquals(16.dp, concentricRadius(outer = 24.dp, padding = 8.dp))
        assertEquals(12.dp, concentricRadius(outer = 22.dp, padding = 10.dp))
        assertEquals(4.dp, concentricRadius(outer = 10.dp, padding = 8.dp))
        assertEquals(4.dp, concentricRadius(outer = 6.dp, padding = 12.dp))
    }

    @Test
    fun moodExtractor_rejectsMuddyZoneAndClampsSurvivingSwatch() {
        // Muddy olive-brown: Hue=50°, Sat=0.30 (< 0.42), Light=0.40 -> rejected
        assertTrue(ObsidianMoodExtractor.isMuddyZone(hue = 50f, saturation = 0.30f, lightness = 0.40f))
        // Muddy dark amber: Hue=35°, Sat=0.55, Light=0.25 (< 0.35) -> rejected
        assertTrue(ObsidianMoodExtractor.isMuddyZone(hue = 35f, saturation = 0.55f, lightness = 0.25f))
        // Rich clean gold: Hue=45°, Sat=0.68, Light=0.45 -> survives
        assertFalse(ObsidianMoodExtractor.isMuddyZone(hue = 45f, saturation = 0.68f, lightness = 0.45f))
        // Cool indigo outside Hue [25°, 85°]: survives even at low lightness
        assertFalse(ObsidianMoodExtractor.isMuddyZone(hue = 225f, saturation = 0.30f, lightness = 0.25f))

        val muddyOlive = ColorUtils.HSLToColor(floatArrayOf(55f, 0.32f, 0.42f))
        val neonBlue = ColorUtils.HSLToColor(floatArrayOf(220f, 0.96f, 0.72f))

        // Muddy vibrantSwatch is rejected; lightVibrantSwatch (neonBlue) survives and is clamped
        val palette = ObsidianMoodExtractor.extractFromSwatchRgb(
            vibrantRgb = muddyOlive,
            lightVibrantRgb = neonBlue,
            darkVibrantRgb = null,
            mutedRgb = null,
            saturatedPixelRatio = 0.40f,
        )
        assertFalse(palette.isTitaniumMoonlight)
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(palette.orb1Color.toArgb(), hsl)
        assertTrue("Expected clamped saturation in [0.45, 0.75], got ${hsl[1]}", hsl[1] in 0.44f..0.76f)
        assertTrue("Expected clamped lightness in [0.32, 0.50], got ${hsl[2]}", hsl[2] in 0.31f..0.51f)
    }

    @Test
    fun moodExtractor_fallsBackToTitaniumMoonlightForAchromaticOrLowSatArtwork() {
        val neutralGray = ColorUtils.HSLToColor(floatArrayOf(210f, 0.05f, 0.50f))
        val achromaticPalette = ObsidianMoodExtractor.extractFromSwatchRgb(
            vibrantRgb = neutralGray,
            lightVibrantRgb = neutralGray,
            darkVibrantRgb = null,
            mutedRgb = neutralGray,
            saturatedPixelRatio = 0.80f,
        )
        assertEquals(ObsidianMoodPalette.TitaniumMoonlight, achromaticPalette)
        assertTrue(achromaticPalette.isTitaniumMoonlight)
        assertEquals(Color(0xFF08080B), achromaticPalette.base)
        assertEquals(Color(0xFFAAB6C8), achromaticPalette.orb1Color)
        assertEquals(0.17f, achromaticPalette.orb1AlphaCenter, 1e-4f)
        assertEquals(0.06f, achromaticPalette.orb1AlphaMid, 1e-4f)
        assertEquals(0.55f, achromaticPalette.orb1MidStop, 1e-4f)
        assertEquals(Color(0xFF232C3B), achromaticPalette.orb2Color)
        assertEquals(0.32f, achromaticPalette.orb2AlphaCenter, 1e-4f)

        // Saturated pixel ratio below 5% triggers Titanium Moonlight even if a vivid swatch exists
        val lowRatioPalette = ObsidianMoodExtractor.extractFromSwatchRgb(
            vibrantRgb = ColorUtils.HSLToColor(floatArrayOf(330f, 0.80f, 0.50f)),
            lightVibrantRgb = null,
            darkVibrantRgb = null,
            mutedRgb = null,
            saturatedPixelRatio = 0.03f,
        )
        assertEquals(ObsidianMoodPalette.TitaniumMoonlight, lowRatioPalette)
    }

    @Test
    fun moodExtractor_cachesPalettesInLruCache() {
        val key = "https://example.com/album_cover_123.jpg"
        val custom = ObsidianMoodExtractor.extractFromSwatchRgb(
            vibrantRgb = ColorUtils.HSLToColor(floatArrayOf(275f, 0.70f, 0.44f)),
            lightVibrantRgb = null,
            darkVibrantRgb = null,
            mutedRgb = null,
            saturatedPixelRatio = 0.60f,
        )
        ObsidianMoodExtractor.putCached(key, custom)
        assertSame(custom, ObsidianMoodExtractor.getCached(key))
    }
}
