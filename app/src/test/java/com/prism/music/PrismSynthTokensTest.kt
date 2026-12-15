package com.prism.music

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import com.prism.music.custom.PrismBackdropMode
import com.prism.music.custom.PrismDesignTokens
import com.prism.music.custom.PrismDividerStyle
import com.prism.music.custom.PrismNumericStyle
import com.prism.music.custom.PrismRimStyle
import com.prism.music.custom.PrismRippleStyle
import com.prism.music.custom.PrismSurfaceMaterial
import com.prism.music.custom.PrismSynthPalette
import com.prism.music.custom.VisualThemeStyle
import android.os.PowerManager
import com.prism.music.custom.CHROMATIC_PRISM_RIM_AGSL
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.custom.CustomMoodEffects
import com.prism.music.custom.EDGE_REFRACTION_AGSL
import com.prism.music.custom.FLUID_AURORA_AGSL
import com.prism.music.custom.MoodRenderCache
import com.prism.music.custom.PrismShaderClock
import com.prism.music.custom.PrismShaderGuardrail
import com.prism.music.custom.PrismSurfaceTokens
import com.prism.music.custom.RefractiveRippleIndication
import com.prism.music.custom.VERTICAL_STREAK_ALPHA_SCALE
import com.prism.music.custom.VERTICAL_STREAK_LENGTH_SCALE
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.PlayerBackground
import com.prism.music.ui.screens.GlassChoice
import com.prism.music.ui.screens.LookChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrismSynthTokensTest {

    @Test
    fun visualThemeStyle_roundTripsStoredValue() {
        assertEquals(VisualThemeStyle.PRISM_SYNTH, VisualThemeStyle.fromStored(null))
        assertEquals(VisualThemeStyle.PRISM_SYNTH, VisualThemeStyle.fromStored("UNKNOWN"))
        assertEquals(VisualThemeStyle.LIQUID_GLASS, VisualThemeStyle.fromStored("LIQUID_GLASS"))
        assertEquals(VisualThemeStyle.PRISM_SYNTH, VisualThemeStyle.fromStored("PRISM_SYNTH"))
        assertTrue(VisualThemeStyle.PRISM_SYNTH.label == "✦ 프리즘 신스" || VisualThemeStyle.PRISM_SYNTH.label == "✦ Prism Synth")
    }

    @Test
    fun prismDesignTokens_resolvesLiquidGlassAndPrismSynthCorrectly() {
        val liquid = PrismDesignTokens.resolve(VisualThemeStyle.LIQUID_GLASS, intensityLevel = 1)
        assertFalse(liquid.isPrismSynth)
        assertEquals(Color(0xFF04060A), liquid.obsidianBaseColor)
        assertEquals(PrismBackdropMode.STANDARD, liquid.backdropMode)
        assertEquals(PrismSurfaceMaterial.LIQUID_GLASS, liquid.surfaceMaterial)
        assertEquals(PrismRimStyle.SPECULAR_BEVEL, liquid.rimStyle)
        assertEquals(PrismRippleStyle.MATERIAL_STANDARD, liquid.rippleStyle)
        assertEquals(PrismDividerStyle.HAIRLINE_SUBTLE, liquid.dividerStyle)
        assertEquals(1.0f, liquid.moodParticleAlphaMultiplier, 1e-4f)
        assertFalse(liquid.moodParticleScreenBlend)

        val synth = PrismDesignTokens.resolve(VisualThemeStyle.PRISM_SYNTH, intensityLevel = 1)
        assertTrue(synth.isPrismSynth)
        assertEquals(Color(0xFF04060A), synth.obsidianBaseColor)
        assertEquals(PrismBackdropMode.OBSIDIAN_FLUID_AURORA, synth.backdropMode)
        assertEquals(PrismSurfaceMaterial.OBSIDIAN_OPTICAL_SLAB, synth.surfaceMaterial)
        assertEquals(PrismRimStyle.PRISM_DISPERSION_HAIRLINE, synth.rimStyle)
        assertEquals(PrismRippleStyle.OPTICAL_PULSE_RING, synth.rippleStyle)
        assertEquals(PrismDividerStyle.SPECTRAL_FIBER, synth.dividerStyle)
        assertEquals(0.92f, synth.moodParticleAlphaMultiplier, 1e-4f)
        assertTrue(synth.moodParticleScreenBlend)
    }

    @Test
    fun prismDesignTokens_intensityLevelsScaleOpticalMultipliersMonotonically() {
        val subtle = PrismDesignTokens.resolve(VisualThemeStyle.PRISM_SYNTH, intensityLevel = 0)
        val balanced = PrismDesignTokens.resolve(VisualThemeStyle.PRISM_SYNTH, intensityLevel = 1)
        val vivid = PrismDesignTokens.resolve(VisualThemeStyle.PRISM_SYNTH, intensityLevel = 2)

        assertTrue(subtle.intensityScale < balanced.intensityScale && balanced.intensityScale < vivid.intensityScale)
        assertTrue(subtle.prismDispersionScale < balanced.prismDispersionScale && balanced.prismDispersionScale < vivid.prismDispersionScale)
        assertTrue(subtle.auroraSaturationScale < balanced.auroraSaturationScale && balanced.auroraSaturationScale < vivid.auroraSaturationScale)
        assertTrue(subtle.lyricsHaloScale < balanced.lyricsHaloScale && balanced.lyricsHaloScale < vivid.lyricsHaloScale)
        assertTrue(subtle.auraGlowScale < balanced.auraGlowScale && balanced.auraGlowScale < vivid.auraGlowScale)
        assertTrue("Vivid unlocks full dispersion headroom", vivid.prismDispersionScale >= 1.4f)
        assertTrue("Vivid unlocks full halo headroom", vivid.lyricsHaloScale >= 1.4f)
        assertTrue("Vivid unlocks full aura glow headroom", vivid.auraGlowScale >= 1.4f)
    }

    @Test
    fun prismSynthPalette_clampsExtremeCoversIntoSafeObsidianRanges() {
        val extremeCovers = listOf(
            Color.White,
            Color.Black,
            Color(0xFFFFFF00), // Neon yellow
            Color(0xFF808080), // Pure grey
            Color(0xFFFF1744), // Vivid crimson
            Color(0xFF0018A8), // Deep blue
        )

        for (cover in extremeCovers) {
            val balanced = PrismSynthPalette.fromAlbumColors(cover, cover, cover, intensityLevel = 1)
            assertEquals(Color(0xFF04060A), balanced.obsidianBase)

            for (aurora in listOf(balanced.auroraPrimary, balanced.auroraSecondary, balanced.auroraTertiary)) {
                val (_, s, l) = PrismSynthPalette.toHsl(aurora)
                assertTrue("Aurora L=$l out of [0.06, 0.22] for $cover", l in 0.055f..0.225f)
                assertTrue("Aurora S=$s out of [0.42, 0.76] for $cover", s in 0.40f..0.78f)
            }

            val (_, _, fiberL) = PrismSynthPalette.toHsl(balanced.fiberAccent)
            assertTrue("Fiber L=$fiberL out of [0.68, 0.86] for $cover", fiberL in 0.675f..0.865f)

            val vivid = PrismSynthPalette.fromAlbumColors(cover, cover, cover, intensityLevel = 2)
            for (aurora in listOf(vivid.auroraPrimary, vivid.auroraSecondary, vivid.auroraTertiary)) {
                val (_, s, l) = PrismSynthPalette.toHsl(aurora)
                assertTrue("Vivid Aurora L=$l out of [0.06, 0.22] for $cover", l in 0.055f..0.225f)
                assertTrue("Vivid Aurora S=$s out of [0.42, 0.88] for $cover", s in 0.40f..0.90f)
            }
        }

        // Vivid mode ('선명하게') expands upper saturation ceiling beyond 0.76 for saturated album covers
        val saturatedCover = Color(0xFFFF1744)
        val balS = PrismSynthPalette.toHsl(PrismSynthPalette.clampAuroraColor(saturatedCover, intensityLevel = 1)).second
        val vivS = PrismSynthPalette.toHsl(PrismSynthPalette.clampAuroraColor(saturatedCover, intensityLevel = 2)).second
        assertTrue("Expected vivid saturation ($vivS) > balanced ceiling ($balS)", vivS > balS)
    }

    @Test
    fun prismNumericStyle_usesMonospaceTnumForTelemetryAndGeometricDisplayForReplay() {
        val style = PrismNumericStyle.resolve(isPrismSynth = true)
        assertEquals(FontFamily.Monospace, style.telemetryTextStyle.fontFamily)
        assertEquals("tnum", style.telemetryTextStyle.fontFeatureSettings)
        assertEquals(0.04.em, style.telemetryTextStyle.letterSpacing)
        assertEquals(FontWeight.Medium, style.telemetryTextStyle.fontWeight)

        assertEquals("tnum", style.replayDisplayTextStyle.fontFeatureSettings)
        assertTrue(style.replayDisplayFontFamily != FontFamily.Monospace)
    }

    @Test
    fun glassChoice_exposesFourthPrismSynthCardAndResolvesCorrectly() {
        assertEquals(4, GlassChoice.entries.size)
        assertEquals(GlassChoice.PRISM_SYNTH, GlassChoice.entries.last())
        assertTrue(GlassChoice.PRISM_SYNTH.label == "✦ 프리즘 신스" || GlassChoice.PRISM_SYNTH.label == "✦ Prism Synth")

        val settings = AppSettings(liquidGlass = true)
        assertEquals(GlassChoice.PRISM_SYNTH, LookChoices.glass(settings, VisualThemeStyle.PRISM_SYNTH))
        assertEquals(GlassChoice.LIQUID_CLEAR, LookChoices.glass(settings, VisualThemeStyle.LIQUID_GLASS))
    }

    @Test
    fun prismShaderGuardrail_runsFull60FpsNormallyAndThrottlesOnPowerSaveOrThermal() {
        val normal = PrismShaderGuardrail.resolveBudget(
            isPowerSaveMode = false,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE,
            reduceMotion = false,
        )
        assertEquals(60, normal.targetFps)
        assertEquals(1.0f, normal.dispersionScale, 1e-4f)
        assertEquals(3, normal.warpLayers)
        assertEquals(0L, PrismShaderGuardrail.minFrameIntervalNanos(normal.targetFps))

        val lightThermal = PrismShaderGuardrail.resolveBudget(
            isPowerSaveMode = false,
            thermalStatus = PowerManager.THERMAL_STATUS_LIGHT,
            reduceMotion = false,
        )
        assertEquals(60, lightThermal.targetFps)

        val powerSave = PrismShaderGuardrail.resolveBudget(
            isPowerSaveMode = true,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE,
            reduceMotion = false,
        )
        assertEquals(30, powerSave.targetFps)
        assertTrue(powerSave.dispersionScale < normal.dispersionScale)
        assertEquals(2, powerSave.warpLayers)

        val moderateThermal = PrismShaderGuardrail.resolveBudget(
            isPowerSaveMode = false,
            thermalStatus = PowerManager.THERMAL_STATUS_MODERATE,
            reduceMotion = false,
        )
        assertEquals(30, moderateThermal.targetFps)
        assertEquals(2, moderateThermal.warpLayers)

        val severeThermal = PrismShaderGuardrail.resolveBudget(
            isPowerSaveMode = false,
            thermalStatus = PowerManager.THERMAL_STATUS_SEVERE,
            reduceMotion = false,
        )
        assertEquals(24, severeThermal.targetFps)
        assertTrue(severeThermal.dispersionScale < moderateThermal.dispersionScale)
        assertEquals(1, severeThermal.warpLayers)

        val reduced = PrismShaderGuardrail.resolveBudget(
            isPowerSaveMode = false,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE,
            reduceMotion = true,
        )
        assertEquals(0, reduced.targetFps)
    }

    @Test
    fun prismShaderSources_areStrictlyProceduralWithZeroBackdropSampling() {
        assertFalse(FLUID_AURORA_AGSL.contains("uniform shader"))
        assertFalse(CHROMATIC_PRISM_RIM_AGSL.contains("uniform shader"))
        assertTrue(FLUID_AURORA_AGSL.contains("uniform float uTime;"))
        assertTrue(FLUID_AURORA_AGSL.contains("uniform float2 uTilt;"))
        assertTrue(CHROMATIC_PRISM_RIM_AGSL.contains("uniform float2 uTilt;"))
        assertTrue(CHROMATIC_PRISM_RIM_AGSL.contains("uniform float uActive;"))
        assertTrue(CHROMATIC_PRISM_RIM_AGSL.contains("uniform float uIntensity;"))

        // Player media glass stays inside [0.38f, 0.46f] (~42% idle); Home & bottom bars stay darker [0.60f, 0.72f] (~64% idle)
        for ((active, pressed) in listOf(false to false, true to false, false to true, true to true)) {
            val playerA = PrismShaderGuardrail.playerGlassOverlayAlpha(active = active, pressed = pressed)
            assertTrue("Player media glass alpha $playerA out of [0.38, 0.46]", playerA in 0.38f..0.46f)
            val homeA = PrismShaderGuardrail.obsidianOverlayAlpha(active = active, pressed = pressed, scrimFloor = false)
            assertTrue("Home chrome obsidian alpha $homeA out of [0.60, 0.72]", homeA in 0.60f..0.72f)
            val floorA = PrismShaderGuardrail.obsidianOverlayAlpha(active = active, pressed = pressed, scrimFloor = true)
            assertTrue("Scrim floor obsidian alpha $floorA out of [0.60, 0.72]", floorA in 0.60f..0.72f)
            assertTrue("Home glass ($homeA) must stay darker than player media glass ($playerA)", homeA > playerA)
        }
        assertEquals(0.42f, PrismShaderGuardrail.playerGlassOverlayAlpha(active = false, pressed = false), 1e-4f)
        assertEquals(0.64f, PrismShaderGuardrail.obsidianOverlayAlpha(active = false, pressed = false, scrimFloor = false), 1e-4f)
        assertEquals(0.64f, PrismShaderGuardrail.obsidianOverlayAlpha(active = false, pressed = false, scrimFloor = true), 1e-4f)
    }

    @Test
    fun prismShaderClock_capsDeltaAndWrapsCleanly() {
        val clock = PrismShaderClock(initialSeconds = 0f)
        clock.advance(0.016f)
        assertEquals(0.016f, clock.timeSeconds, 1e-4f)
        // Large resume delta is clamped to 50ms so resuming from background never jumps
        clock.advance(12.5f)
        assertEquals(0.066f, clock.timeSeconds, 1e-4f)
    }

    @Test
    fun refractiveRippleIndication_implementsModernNodeFactoryWithDefaultPressScale() {
        val a = RefractiveRippleIndication(bounded = true, accentColor = Color.Cyan)
        val b = RefractiveRippleIndication(bounded = true, accentColor = Color.Cyan)
        val c = RefractiveRippleIndication(bounded = false, accentColor = Color.Magenta)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
        assertEquals(0.97f, a.pressScale, 1e-4f)
    }

    @Test
    fun capsuleTravelDispersion_vanishesAtRestAndTracksTravelDirection() {
        val (restIntensity, restDir) = com.prism.music.custom.LiquidCapsuleMotion.computeTravelDispersion(
            currentX = 100f,
            targetX = 100f,
            capsuleWidthPx = 120f,
            reduceMotion = false,
        )
        assertEquals(0f, restIntensity, 1e-4f)
        assertEquals(0f, restDir, 1e-4f)

        val (rightIntensity, rightDir) = com.prism.music.custom.LiquidCapsuleMotion.computeTravelDispersion(
            currentX = 40f,
            targetX = 160f,
            capsuleWidthPx = 120f,
            reduceMotion = false,
        )
        assertTrue("Moving right should produce dispersion > 0", rightIntensity > 0.5f)
        assertEquals(1f, rightDir, 1e-4f)

        val (leftIntensity, leftDir) = com.prism.music.custom.LiquidCapsuleMotion.computeTravelDispersion(
            currentX = 200f,
            targetX = 80f,
            capsuleWidthPx = 120f,
            reduceMotion = false,
        )
        assertTrue("Moving left should produce dispersion > 0", leftIntensity > 0.5f)
        assertEquals(-1f, leftDir, 1e-4f)

        val (reducedIntensity, reducedDir) = com.prism.music.custom.LiquidCapsuleMotion.computeTravelDispersion(
            currentX = 40f,
            targetX = 160f,
            capsuleWidthPx = 120f,
            reduceMotion = true,
        )
        assertEquals(0f, reducedIntensity, 1e-4f)
        assertEquals(0f, reducedDir, 1e-4f)
    }

    @Test
    fun crystalCutSubMode_activatesOnlyUnderPrismSynthAndBoostsAuroraAndMaterial() {
        // LIQUID_GLASS ignores crystalCutEnabled for PrismDesignTokens.isCrystalCut
        val liquidWithCrystal = PrismDesignTokens.resolve(
            style = VisualThemeStyle.LIQUID_GLASS,
            intensityLevel = 1,
            crystalCutEnabled = true,
        )
        assertFalse(liquidWithCrystal.isPrismSynth)
        assertFalse(liquidWithCrystal.isCrystalCut)
        assertEquals(PrismSurfaceMaterial.LIQUID_GLASS, liquidWithCrystal.surfaceMaterial)

        // PRISM_SYNTH with crystalCutEnabled = false stays obsidian
        val synthObsidian = PrismDesignTokens.resolve(
            style = VisualThemeStyle.PRISM_SYNTH,
            intensityLevel = 1,
            crystalCutEnabled = false,
        )
        assertTrue(synthObsidian.isPrismSynth)
        assertFalse(synthObsidian.isCrystalCut)
        assertEquals(PrismSurfaceMaterial.OBSIDIAN_OPTICAL_SLAB, synthObsidian.surfaceMaterial)

        // PRISM_SYNTH with crystalCutEnabled = true activates Cut Crystal sub-mode (+10% aurora sat)
        val synthCrystal = PrismDesignTokens.resolve(
            style = VisualThemeStyle.PRISM_SYNTH,
            intensityLevel = 1,
            crystalCutEnabled = true,
        )
        assertTrue(synthCrystal.isPrismSynth)
        assertTrue(synthCrystal.isCrystalCut)
        assertEquals(PrismSurfaceMaterial.CRYSTAL_CUT_GLASS, synthCrystal.surfaceMaterial)
        assertEquals(synthObsidian.auroraSaturationScale * 1.10f, synthCrystal.auroraSaturationScale, 1e-4f)
        assertTrue(PrismDesignTokens.CRYSTAL_READABILITY_SHADOW.blurRadius in 1.5f..3.5f)
        assertTrue(PrismDesignTokens.CRYSTAL_READABILITY_SHADOW.color.alpha in 0.55f..0.75f)
    }

    @Test
    fun crystalCutOptics_enforcesUltraClearHighGlossTintLowWhiteWashBackdropScrimBlurAndLiftedAurora() {
        // 1. Glass interior fill: ultra-clear dark optical tint 5~22% + white wash <= 5% (no muddy dark slab or milky gray haze)
        for ((active, pressed) in listOf(false to false, true to false, false to true, true to true)) {
            val darkA = PrismShaderGuardrail.crystalClearDarkAlpha(active = active, pressed = pressed, scrimFloor = false)
            val whiteA = PrismShaderGuardrail.crystalClearWhiteWashAlpha(active = active, pressed = pressed)
            assertTrue("Standard crystal dark alpha $darkA out of [0.05, 0.16]", darkA in 0.05f..0.16f)
            assertTrue("Crystal white wash alpha $whiteA exceeds 5%", whiteA in 0.0f..0.05f)

            // Scrim Floor (bottom floating nav bar & mini player): ultra-clear dark optical tint 10~22%
            val floorA = PrismShaderGuardrail.crystalClearDarkAlpha(active = active, pressed = pressed, scrimFloor = true)
            assertTrue("Scrim floor alpha $floorA out of [0.10, 0.22]", floorA in 0.10f..0.22f)
            assertTrue("Scrim floor alpha $floorA should be >= standard $darkA", floorA >= darkA)
        }

        // 1a. Active song thumbnail underglow strictly uses the provided accent hue (no hardcoded neon cyan/magenta)
        val limeAccent = Color(0xFF9BE870)
        val stops = com.prism.music.custom.prismThumbnailUnderglowStops(accent = limeAccent, glowGain = 1.0f)
        assertEquals(4, stops.size)
        val (accentHue, _, _) = PrismSynthPalette.toHsl(limeAccent)
        for (i in 0..2) {
            val stopColor = stops[i].second
            val (stopHue, _, _) = PrismSynthPalette.toHsl(stopColor)
            val diff = kotlin.math.abs(stopHue - accentHue).let { if (it > 180f) 360f - it else it }
            assertTrue("Stop $i hue ($stopHue) drifted from accent hue ($accentHue)", diff < 3f)
        }
        assertEquals(0f, stops[3].second.alpha, 1e-4f)

        // 1b. Bottom sheet backdrop: Black 50% scrim + 28dp blur
        assertEquals(28f, CustomLiquidGlass.CRYSTAL_MODAL_BACKDROP_BLUR_DP, 1e-4f)
        assertEquals(0.50f, CustomLiquidGlass.CRYSTAL_SHEET_SCRIM_ALPHA, 1e-4f)

        // 2. Jewelry-grade Cut Crystal prism rim dispersion alpha: 65~80%
        for (active in listOf(0.22f, 0.82f, 1.0f)) {
            for (intensity in listOf(0.65f, 1.0f, 1.45f)) {
                val rimA = PrismShaderGuardrail.crystalPrismRimAlpha(active = active, intensity = intensity)
                assertTrue("Crystal rim alpha $rimA out of [0.65, 0.80]", rimA in 0.65f..0.80f)
            }
        }

        // 3. Procedural AGSL shader declares uCrystal without backdrop sampling
        assertTrue(CHROMATIC_PRISM_RIM_AGSL.contains("uniform float uCrystal;"))
        assertFalse(CHROMATIC_PRISM_RIM_AGSL.contains("uniform shader"))

        // 4. Aurora palette lifts lightness by +0.04 and boosts saturation by +10% in Cut Crystal mode
        val sampleCover = Color(0xFF4A6FA5) // moderate saturation/lightness blue
        val baseAurora = PrismSynthPalette.clampAuroraColor(sampleCover, intensityLevel = 1, crystalCut = false)
        val crystalAurora = PrismSynthPalette.clampAuroraColor(sampleCover, intensityLevel = 1, crystalCut = true)
        val (_, baseS, baseL) = PrismSynthPalette.toHsl(baseAurora)
        val (_, crystalS, crystalL) = PrismSynthPalette.toHsl(crystalAurora)
        assertTrue("Expected crystal aurora lightness ($crystalL) ≈ base ($baseL) + 0.04", (crystalL - baseL) in 0.032f..0.048f)
        assertTrue("Expected crystal aurora saturation ($crystalS) > base ($baseS)", crystalS > baseS + 0.03f)
    }

    @Test
    fun darkPlayerBackdrop_suppressesWashAndLiftsMoodParticleVisibility() {
        // Pure Black player background -> max dark strength
        assertEquals(
            1f,
            CustomMoodEffects.computePlayerDarkBackdropStrength(
                background = PlayerBackground.BLACK,
                backdropShow = 0f,
                isDarkTheme = true,
            ),
            1e-4f,
        )
        // Dimmed Blur backdrop (negative backdropShow) -> strong dark strength
        val dimmedBlur = CustomMoodEffects.computePlayerDarkBackdropStrength(
            background = PlayerBackground.BLUR,
            backdropShow = -0.8f,
            isDarkTheme = true,
        )
        assertTrue("Expected dimmed blur dark strength ($dimmedBlur) >= 0.70f", dimmedBlur >= 0.70f)

        // Bright Blur backdrop (positive backdropShow) -> low dark strength
        val brightBlur = CustomMoodEffects.computePlayerDarkBackdropStrength(
            background = PlayerBackground.BLUR,
            backdropShow = 0.8f,
            isDarkTheme = true,
        )
        assertTrue("Expected bright blur dark strength ($brightBlur) < 0.20f", brightBlur < 0.20f)
        assertTrue("Expected dimmed blur ($dimmedBlur) to be much darker than bright blur ($brightBlur)", dimmedBlur > brightBlur + 0.50f)

        // MoodRenderCache wash suppression & particle lift on dark backdrop
        val cache = MoodRenderCache().apply {
            backgroundWashScale = 0f
            darkBackdropStrength = 1f
        }
        assertEquals(0f, cache.ambientWashScale(), 1e-4f)
        assertTrue("Ambient fill should be strongly attenuated on dark backdrop", cache.ambientFillAttenuation() <= 0.25f)
        val liftedMul = cache.effectivePrismParticleMul(
            baseMul = PrismDesignTokens.PRISM_SYNTH_MOOD_ALPHA_MULTIPLIER,
            prismSynth = true,
        )
        assertTrue("Expected PRISM SYNTH particle alpha lifted on dark backdrop ($liftedMul)", liftedMul >= 0.90f)
    }

    @Test
    fun darkAlbumPalette_andVisualizerLuminanceScaling_behaveSmoothly() {
        val darkPalette = listOf(Color(0xFF0E1420), Color(0xFF1A1E2A), Color(0xFF10131C))
        val brightPalette = listOf(Color(0xFFE5EEF8), Color(0xFFF3E8FF), Color(0xFFFDE68A))

        val darkMesh = CustomMoodEffects.computePlayerDarkBackdropStrength(
            background = PlayerBackground.MESH,
            backdropShow = 0f,
            isDarkTheme = true,
            albumColors = darkPalette,
        )
        val brightMesh = CustomMoodEffects.computePlayerDarkBackdropStrength(
            background = PlayerBackground.MESH,
            backdropShow = 0f,
            isDarkTheme = true,
            albumColors = brightPalette,
        )
        assertTrue("Expected dark album mesh strength ($darkMesh) >= 0.70f", darkMesh >= 0.70f)
        assertTrue("Expected dark album mesh ($darkMesh) > bright album mesh ($brightMesh) + 0.40f", darkMesh > brightMesh + 0.40f)

        val darkBackdropScale = com.prism.music.ui.player.computeBackdropVisualizerScale(0.05f)
        val brightBackdropScale = com.prism.music.ui.player.computeBackdropVisualizerScale(0.95f)
        assertTrue("Expected dark backdrop scale ($darkBackdropScale) < 0.50f", darkBackdropScale < 0.50f)
        assertTrue("Expected bright backdrop scale ($brightBackdropScale) > dark ($darkBackdropScale) + 0.40f", brightBackdropScale > darkBackdropScale + 0.40f)

        val darkBgAura = com.prism.music.ui.player.computeCoverAuraLuminanceScale(backdropLuminance = 0.05f, accentLuminance = 0.50f)
        val brightBgAura = com.prism.music.ui.player.computeCoverAuraLuminanceScale(backdropLuminance = 0.95f, accentLuminance = 0.50f)
        assertTrue("Expected cover aura restrained on dark backdrop ($darkBgAura < $brightBgAura)", darkBgAura < brightBgAura - 0.30f)

        val vividAccentAura = com.prism.music.ui.player.computeCoverAuraLuminanceScale(backdropLuminance = 0.50f, accentLuminance = 0.30f)
        val paleAccentAura = com.prism.music.ui.player.computeCoverAuraLuminanceScale(backdropLuminance = 0.50f, accentLuminance = 0.92f)
        assertTrue("Expected pale accent damped smoothly ($paleAccentAura < $vividAccentAura)", paleAccentAura < vividAccentAura - 0.20f)
    }

    @Test
    fun surfaceTokensEdgeRefractionShaderAndVerticalStreakPolish_matchDesignContract() {
        assertEquals(0.04f, PrismSurfaceTokens.WHITE_GLOSS_ALPHA, 1e-4f)
        assertEquals(0.42f, PrismSurfaceTokens.PLAYER_GLASS_BLACK_ALPHA, 1e-4f)
        assertEquals(0.64f, PrismSurfaceTokens.HOME_GLASS_BLACK_ALPHA, 1e-4f)
        assertEquals(0.64f, PrismSurfaceTokens.BOTTOM_BAR_BLACK_ALPHA, 1e-4f)
        assertEquals(2.0f, PrismSurfaceTokens.PLAYER_MEDIA_BLUR_DP, 1e-4f)
        assertEquals(0.56f, PrismSurfaceTokens.SHEET_GLASS_BLACK_ALPHA, 1e-4f)
        assertEquals(0.50f, PrismSurfaceTokens.SHEET_SCRIM_BLACK_ALPHA, 1e-4f)
        assertEquals(28f, PrismSurfaceTokens.SHEET_BACKDROP_BLUR_DP, 1e-4f)

        // EDGE_REFRACTION_AGSL must declare SDF uniforms, fast-path center return, and zero-length guard
        assertTrue(EDGE_REFRACTION_AGSL.contains("uniform shader content;"))
        assertTrue(EDGE_REFRACTION_AGSL.contains("uniform float2 uSize;"))
        assertTrue(EDGE_REFRACTION_AGSL.contains("uniform float uCornerRadius;"))
        assertTrue(EDGE_REFRACTION_AGSL.contains("uniform float uEdgeBandPx;"))
        assertTrue(EDGE_REFRACTION_AGSL.contains("uniform float uRefractionPx;"))
        assertTrue(EDGE_REFRACTION_AGSL.contains("sdRoundRect("))
        assertTrue(EDGE_REFRACTION_AGSL.contains("edge * edge"))
        assertTrue(EDGE_REFRACTION_AGSL.contains("lensCurve <= 0.0001"))
        assertTrue(EDGE_REFRACTION_AGSL.contains("max(length(grad), 1e-4)"))

        // CHROMATIC_PRISM_RIM_AGSL keeps required uniforms without fixed neon RGB rainbow constants
        assertFalse(CHROMATIC_PRISM_RIM_AGSL.contains("cCyan"))
        assertFalse(CHROMATIC_PRISM_RIM_AGSL.contains("cViolet"))
        assertFalse(CHROMATIC_PRISM_RIM_AGSL.contains("cGold"))
        assertFalse(CHROMATIC_PRISM_RIM_AGSL.contains("cRose"))

        // Vertical streak refinement tokens
        assertEquals(0.60f, VERTICAL_STREAK_LENGTH_SCALE, 1e-4f)
        assertEquals(0.40f, VERTICAL_STREAK_ALPHA_SCALE, 1e-4f)
    }
}

