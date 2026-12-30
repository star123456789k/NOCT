package com.prism.music

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.Color
import com.prism.music.custom.MoodEffectTheme
import com.prism.music.custom.centralReadabilityAttenuation
import com.prism.music.custom.vfx.AccentFallbackCategory
import com.prism.music.custom.vfx.AnalogMode
import com.prism.music.custom.vfx.AnalogTextureEngine
import com.prism.music.custom.vfx.BokehMotion
import com.prism.music.custom.vfx.DofBokehEngine
import com.prism.music.custom.vfx.FlareHaloEngine
import com.prism.music.custom.vfx.FlareMode
import com.prism.music.custom.vfx.MoodTransitionPhysics
import com.prism.music.custom.vfx.MoodVfxRecipeRegistry
import com.prism.music.custom.vfx.OpticalParticlePool
import com.prism.music.custom.vfx.OpticalSpatialMask
import com.prism.music.custom.vfx.StreakEngine
import com.prism.music.custom.vfx.StreakMode
import com.prism.music.custom.vfx.TumbleShape
import com.prism.music.custom.vfx.TumbleSilhouetteEngine
import com.prism.music.custom.vfx.VeilCausticsEngine
import com.prism.music.custom.vfx.VeilMode
import com.prism.music.ui.theme.obsidian.ObsidianMoodPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpticalMoodVfxTest {

    @Test
    fun all60Recipes_coverEveryMoodEffectThemeWithoutOmissionAndWithVisiblePeakAlpha() {
        assertEquals(60, MoodEffectTheme.entries.size)
        assertEquals(30, MoodVfxRecipeRegistry.PHASE1_THEMES.size)
        assertEquals(30, MoodVfxRecipeRegistry.PHASE2_THEMES.size)

        val phase1Set = MoodVfxRecipeRegistry.PHASE1_THEMES.toSet()
        val phase2Set = MoodVfxRecipeRegistry.PHASE2_THEMES.toSet()
        assertEquals(30, phase1Set.size)
        assertEquals(30, phase2Set.size)
        assertTrue("Phase 1 and Phase 2 themes must be disjoint", phase1Set.intersect(phase2Set).isEmpty())
        assertEquals(
            "Phase 1 + Phase 2 must cover all 60 MoodEffectTheme entries without omission",
            MoodEffectTheme.entries.toSet(),
            phase1Set + phase2Set,
        )

        val seenIds = HashSet<String>()
        for (theme in MoodEffectTheme.entries) {
            val recipe = MoodVfxRecipeRegistry.recipeFor(theme)
            assertTrue("Duplicate recipe id for $theme: ${recipe.id}", seenIds.add(recipe.id))
            assertFalse("Theme $theme must not use fallback id: ${recipe.id}", recipe.id.startsWith("p2_"))
            assertTrue(
                "Peak alpha must be within 0.34..0.54 for $theme: ${recipe.peakAlpha}",
                recipe.peakAlpha in MoodVfxRecipeRegistry.MIN_OPTICAL_PEAK_ALPHA..MoodVfxRecipeRegistry.MAX_OPTICAL_PEAK_ALPHA,
            )
            assertTrue(
                "Recipe for $theme must combine at least 2 distinct optical layers, got ${recipe.activeLayerCount}",
                recipe.activeLayerCount >= 2,
            )
        }
        assertEquals(60, seenIds.size)

        // Titanium Moonlight fallback must also meet the standardized 0.34..0.54 presence and >=2 layers
        val titanium = MoodVfxRecipeRegistry.TITANIUM_MOONLIGHT_STARDUST_RECIPE
        assertTrue(
            "Titanium fallback peakAlpha must be within 0.34..0.54: ${titanium.peakAlpha}",
            titanium.peakAlpha in MoodVfxRecipeRegistry.MIN_OPTICAL_PEAK_ALPHA..MoodVfxRecipeRegistry.MAX_OPTICAL_PEAK_ALPHA,
        )
        assertTrue("Titanium fallback must have >= 2 layers", titanium.activeLayerCount >= 2)
    }

    @Test
    fun phase1Recipes_matchDetailedOpticalParametersFor1To30() {
        // 1. Rain: 15 deg silver streaks + wet-night mist veil + edge bokeh
        val rain = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.RAIN)
        val rainStreak = requireNotNull(rain.streak)
        val rainBokeh = requireNotNull(rain.bokeh)
        assertEquals(StreakMode.RAIN_DIAGONAL, rainStreak.mode)
        assertEquals(15f, rainStreak.angleDeg, 0.01f)
        assertTrue(rainStreak.widthDp in 0.85f..1.05f)
        assertTrue(rainStreak.alphaMin in 0.28f..0.34f)
        assertEquals(0.48f, rainStreak.alphaMax, 0.01f)
        assertTrue(rainBokeh.nearCount in 2..4)
        assertTrue(rainBokeh.edgeBiasOnly)
        assertEquals(VeilMode.MIST_DRIFT, rain.veil?.mode)

        // 2. City Rain: diagonal rain + vertical stretched neon bokeh
        val cityRain = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CITY_RAIN)
        assertEquals(StreakMode.RAIN_DIAGONAL, cityRain.streak?.mode)
        assertEquals(BokehMotion.STRETCHED_VERTICAL_NEON, cityRain.bokeh?.motion)

        // 3. Snow: 3-tier DOF bokeh + cool winter sky veil
        val snow = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SNOW)
        val snowBokeh = requireNotNull(snow.bokeh)
        assertEquals(VeilMode.CLOUD_STRATA, snow.veil?.mode)
        assertTrue(snowBokeh.farRadiusDp in 1.4f..1.8f)
        assertEquals(0.50f, snowBokeh.farAlpha, 0.01f)
        assertTrue(snowBokeh.midRadiusDp in 3.4f..3.8f)
        assertTrue(snowBokeh.midAlpha in 0.32f..0.40f)
        assertEquals(20f, snowBokeh.nearMinRadiusDp, 0.01f)
        assertEquals(28f, snowBokeh.nearMaxRadiusDp, 0.01f)
        assertTrue(snowBokeh.nearAlpha in 0.12f..0.18f)

        // 4. Blizzard: 50 deg streak + ice-white wind mist
        val blizzard = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.BLIZZARD)
        assertEquals(50f, requireNotNull(blizzard.streak).angleDeg, 0.01f)
        assertEquals(VeilMode.MIST_DRIFT, blizzard.veil?.mode)

        // 5. Storm: dark cloud veil + 5~8s sheet lightning (no zigzag)
        val storm = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.STORM)
        val stormFlare = requireNotNull(storm.flare)
        assertEquals(VeilMode.CLOUD_STRATA, storm.veil?.mode)
        assertEquals(FlareMode.SHEET_LIGHTNING, stormFlare.mode)
        assertEquals(5f, stormFlare.periodMinSec, 0.01f)
        assertEquals(8f, stormFlare.periodMaxSec, 0.01f)

        // 6. Thunderclouds: multi-layer heavy dark cloud strata + backlight pulse, NO lightning
        val thunder = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.THUNDER_CLOUD)
        val thunderVeil = requireNotNull(thunder.veil)
        assertEquals(VeilMode.CLOUD_STRATA, thunderVeil.mode)
        assertTrue(thunderVeil.layerCount >= 2)
        assertTrue(thunder.flare?.mode != FlareMode.SHEET_LIGHTNING)

        // 7-9. Mist, Blue Sky, Pastel Clouds
        assertEquals(VeilMode.MIST_DRIFT, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.MIST_FOG).veil?.mode)
        val blueSky = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CLOUD_SKY)
        assertEquals(VeilMode.CLOUD_STRATA, blueSky.veil?.mode)
        assertEquals(StreakMode.CONTRAIL_SLOW, blueSky.streak?.mode)
        assertEquals(BokehMotion.PASTEL_BOKEH_CLOUD, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.PASTEL_CLOUDS).bokeh?.motion)

        // 10-21. Season, Flora, Nature
        val summer = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SUMMER)
        assertEquals(VeilMode.HEAT_SHIMMER, summer.veil?.mode)
        assertEquals(FlareMode.RIM_GLOW_BACKLIGHT, summer.flare?.mode)
        assertEquals(FlareMode.ANAMORPHIC_FLARE, summer.secondaryFlare?.mode)
        assertEquals(TumbleShape.AUTUMN_CURVED_LEAF, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.AUTUMN).tumble?.shape)
        assertEquals(AnalogMode.FROST_EDGE_CORNERS, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.WINTER).analog?.mode)
        assertEquals(TumbleShape.SAKURA_PETAL, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CHERRY_BLOSSOM).tumble?.shape)
        assertEquals(TumbleShape.CRIMSON_PETAL, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.ROSE).tumble?.shape)

        val sunflower = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SUNFLOWER)
        assertEquals(BokehMotion.VIBRATE_CLUSTER, sunflower.bokeh?.motion)
        assertEquals(FlareMode.GOD_RAYS_DIAGONAL, sunflower.flare?.mode)

        val dandelionBokeh = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.DANDELION).bokeh)
        assertEquals(BokehMotion.DANDELION_HALO_SEED, dandelionBokeh.motion)
        assertTrue(dandelionBokeh.midCount in 10..15)

        val wisteria = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.WISTERIA)
        assertEquals(VeilMode.VERTICAL_DRAPES, wisteria.veil?.mode)
        assertEquals(TumbleShape.WISTERIA_PETAL, wisteria.tumble?.shape)

        assertEquals(FlareMode.GOD_RAYS_DIAGONAL, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.FOREST).flare?.mode)
        val bamboo = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.BAMBOO_WIND)
        assertEquals(VeilMode.BAMBOO_EDGE_SILHOUETTE, bamboo.veil?.mode)
        assertEquals(TumbleShape.BAMBOO_BLADE, bamboo.tumble?.shape)

        val desert = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.DESERT)
        assertEquals(StreakMode.SAND_GUST, desert.streak?.mode)
        assertEquals(VeilMode.HEAT_SHIMMER, desert.veil?.mode)

        // 22-26. Ocean & Water
        assertEquals(VeilMode.OCEAN_SILK_VEIL, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.OCEAN).veil?.mode)
        assertEquals(VeilMode.CONCENTRIC_RIPPLES, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.WATER_RIPPLE).veil?.mode)
        val underwater = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.UNDERWATER)
        assertEquals(VeilMode.UNDERWATER_CAUSTICS, underwater.veil?.mode)
        assertEquals(BokehMotion.BIOLUMINESCENT_PLANKTON, underwater.bokeh?.motion)
        assertEquals(FlareMode.SUN_GLINT_HORIZON, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SUN_GLINT).flare?.mode)
        val midnightOcean = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.MIDNIGHT_OCEAN)
        assertEquals(FlareMode.MOON_PATH_COLUMN, midnightOcean.flare?.mode)
        assertEquals(VeilMode.OCEAN_SILK_VEIL, midnightOcean.veil?.mode)

        // 27-30. Night Sky & Cosmos
        val nightSky = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.NIGHT_SKY)
        val nightBokeh = requireNotNull(nightSky.bokeh)
        val nightStreak = requireNotNull(nightSky.streak)
        assertEquals(BokehMotion.TWINKLE_PINPOINT, nightBokeh.motion)
        assertTrue(nightBokeh.twinkleMinAlpha in 0.14f..0.18f)
        assertTrue(nightBokeh.twinkleMaxAlpha in 0.62f..0.68f)
        assertEquals(StreakMode.METEOR_PERIODIC, nightStreak.mode)
        assertEquals(6f, nightStreak.periodMinSec, 0.01f)
        assertEquals(9f, nightStreak.periodMaxSec, 0.01f)

        assertEquals(VeilMode.AURORA_CURTAIN, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.AURORA).veil?.mode)
        val space = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SPACE)
        assertEquals(FlareMode.ORBITAL_ARC, space.flare?.mode)
        assertEquals(VeilMode.CLOUD_STRATA, space.veil?.mode)
        assertEquals(BokehMotion.TWINKLE_PINPOINT, space.bokeh?.motion)
        assertEquals(BokehMotion.MILKY_WAY_BAND, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.COSMIC_DUST).bokeh?.motion)
    }

    @Test
    fun phase2Recipes_matchDetailedOpticalParametersFor31To60() {
        // 31. Meteor Shower: 1.5~3.0s periodic 2~3 long diagonal meteor cluster
        val meteor = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.METEOR_SHOWER)
        val meteorStreak = requireNotNull(meteor.streak)
        assertEquals(StreakMode.METEOR_PERIODIC, meteorStreak.mode)
        assertTrue(meteorStreak.count in 2..3)
        assertEquals(1.5f, meteorStreak.periodMinSec, 0.01f)
        assertEquals(3.0f, meteorStreak.periodMaxSec, 0.01f)

        // 32. Moonlight: silver-white circular lunar halo behind album + thin night cloud strata
        val moonlight = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.MOONLIGHT)
        assertEquals(FlareMode.LUNAR_RING_HALO, moonlight.flare?.mode)
        assertEquals(1, moonlight.flare?.rayCount)
        assertEquals(VeilMode.CLOUD_STRATA, moonlight.veil?.mode)

        // 33. Blood Moon: dark edge vignette + crimson eclipse ring halo
        val bloodMoon = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.BLOOD_MOON)
        assertEquals(VeilMode.EDGE_VIGNETTE, bloodMoon.veil?.mode)
        assertEquals(FlareMode.LUNAR_RING_HALO, bloodMoon.flare?.mode)
        assertEquals(2, bloodMoon.flare?.rayCount)

        // 34-36. Dawn, Golden Hour, Sunset
        assertEquals(VeilMode.HORIZON_GRADIENT, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.DAWN).veil?.mode)
        val golden = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.GOLDEN_HOUR)
        assertEquals(FlareMode.GOD_RAYS_DIAGONAL, golden.flare?.mode)
        assertTrue(requireNotNull(golden.flare).anchorXNorm < 0.25f)
        assertEquals(BokehMotion.BEAM_DUST, golden.bokeh?.motion)
        assertEquals(VeilMode.HORIZON_GRADIENT, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SUNSET).veil?.mode)

        // 37-45. Light, Energy & Optics
        val flame = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.FIRE)
        assertEquals(VeilMode.HEAT_SHIMMER, flame.veil?.mode)
        assertEquals(BokehMotion.RISING_EMBERS, flame.bokeh?.motion)

        assertEquals(StreakMode.ELECTRIC_SPARKS, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.FIRE_SPARKS).streak?.mode)
        assertEquals(BokehMotion.WILLOW_FIREWORKS, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.FIREWORKS).bokeh?.motion)

        val fireflies = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.FIREFLY).bokeh)
        assertEquals(BokehMotion.FIREFLY_WANDER, fireflies.motion)
        assertTrue(fireflies.midCount in 12..18)
        assertTrue(fireflies.midRadiusDp in 3f..5f)

        val lantern = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.LANTERN).bokeh)
        assertEquals(BokehMotion.SKY_LANTERN_OVAL, lantern.motion)
        assertTrue(lantern.stretchY > 1.25f)

        val candle = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CANDLELIGHT).flare)
        assertEquals(FlareMode.CANDLE_ORGANIC_FLICKER, candle.mode)
        assertEquals(0xFFAA55, candle.primaryRgb)

        val gold = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.GOLD_LUXURY)
        assertEquals(FlareMode.GOD_RAYS_DIAGONAL, gold.flare?.mode)
        assertEquals(FlareMode.DIAMOND_GLINTS, gold.secondaryFlare?.mode)

        assertEquals(VeilMode.PRISM_LIGHT_LEAK, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.RAINBOW).veil?.mode)
        assertEquals(FlareMode.CAUSTIC_SHARDS, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CRYSTAL_PRISM).flare?.mode)

        // 46-53. City, Lounge & Retro
        assertEquals(BokehMotion.HORIZONTAL_NEON_DRIFT, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.NEON_CITY).bokeh?.motion)
        val cyber = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CYBER)
        assertEquals(FlareMode.ANAMORPHIC_FLARE, cyber.flare?.mode)
        assertEquals(-1f, requireNotNull(cyber.flare).anchorYNorm, 0.01f)
        assertEquals(AnalogMode.CYBER_SCANLINE_MATRIX, cyber.analog?.mode)

        val club = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CLUB)
        assertEquals(BokehMotion.MIRRORBALL_ARCS, club.bokeh?.motion)
        assertEquals(FlareMode.RIM_GLOW_BACKLIGHT, club.flare?.mode)

        val drive = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.MIDNIGHT_DRIVE).streak)
        assertEquals(StreakMode.HIGHWAY_TRAIL, drive.mode)
        assertEquals(0xF8FAFC, drive.primaryRgb)
        assertEquals(0xEF4444, drive.secondaryRgb)

        assertEquals(AnalogMode.FILM_35MM_SCRATCH_LEAK, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.NOSTALGIA).analog?.mode)
        val vinyl = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.VINYL_LOUNGE)
        assertEquals(FlareMode.VINYL_GROOVE_SHEEN, vinyl.flare?.mode)
        assertEquals(FlareMode.RIM_GLOW_BACKLIGHT, vinyl.secondaryFlare?.mode)

        val cafe = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.COFFEE_CAFE)
        assertEquals(VeilMode.STEAM_WISPS, cafe.veil?.mode)
        assertEquals(AnalogMode.GLASS_DROPLET_TRAILS, cafe.analog?.mode)
        assertTrue(requireNotNull(cafe.analog).densityCount in 1..2)

        val wine = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CHERRY_WINE)
        assertEquals(BokehMotion.CHAMPAGNE_EFFERVESCENCE, wine.bokeh?.motion)
        assertEquals(VeilMode.MIST_DRIFT, wine.veil?.mode)

        // 54-60. Emotion, Dream, Season & Travel
        assertEquals(BokehMotion.HEARTBEAT_SCREEN_BOKEH, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.LOVE).bokeh?.motion)
        val breakup = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.BREAKUP)
        assertEquals(AnalogMode.GLASS_DROPLET_TRAILS, breakup.analog?.mode)
        assertTrue(requireNotNull(breakup.analog).densityCount in 2..3)

        val dream = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.DREAM)
        assertEquals(VeilMode.AURORA_CURTAIN, dream.veil?.mode)
        assertEquals(BokehMotion.RISE_BUOYANT, dream.bokeh?.motion)

        val butterfly = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.BUTTERFLY).tumble)
        assertEquals(TumbleShape.LIGHT_WING, butterfly.shape)
        assertTrue(butterfly.count in 2..3)

        assertEquals(BokehMotion.SPIRAL_UPDRAFT, MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.ANIME_MAGIC).bokeh?.motion)
        val paperPlane = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.PAPER_PLANE).streak)
        assertEquals(StreakMode.PARABOLIC_ARC, paperPlane.mode)
        assertEquals(1, paperPlane.count)

        val snowyEve = MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SNOWY_NIGHT)
        assertEquals(BokehMotion.FALL_SINE, snowyEve.bokeh?.motion)
        assertEquals(BokehMotion.CORNER_WARM_LIGHTS, snowyEve.secondaryBokeh?.motion)
    }

    @Test
    fun spatialMask_allowsFullCanvasImmersionWithGentleCenterBreathing() {
        val floor = OpticalSpatialMask.PROTECTED_CENTER_MIN_ALPHA_FACTOR
        assertEquals(0.88f, floor, 0.01f)
        assertEquals(floor, OpticalSpatialMask.factor(0.50f, 0.60f), 0.01f)
        assertEquals(floor, OpticalSpatialMask.factor(0.50f, 0.68f), 0.01f)
        assertEquals(floor, centralReadabilityAttenuation(0.50f, 0.60f), 0.01f)

        // Top header, behind album art, and left/right edges stay 100% crisp
        assertEquals(1.0f, OpticalSpatialMask.factor(0.50f, 0.12f), 0.001f)
        assertEquals(1.0f, OpticalSpatialMask.factor(0.50f, 0.34f), 0.001f)
        assertEquals(1.0f, OpticalSpatialMask.factor(0.05f, 0.65f), 0.001f)
        assertEquals(1.0f, OpticalSpatialMask.factor(0.95f, 0.65f), 0.001f)

        // NOCT v2.1 §5.2 Guardrail 2: Outer-15% sanctuary mask attenuates center <= 0.20f while preserving edges
        assertEquals(0.20f, OpticalSpatialMask.PLAYER_SANCTUARY_CENTER_MAX_ALPHA, 0.001f)
        assertTrue(OpticalSpatialMask.playerSanctuaryFactor(0.50f, 0.50f) <= 0.201f)
        assertTrue(OpticalSpatialMask.playerSanctuaryFactor(0.50f, 0.72f) <= 0.201f)
        assertEquals(1.0f, OpticalSpatialMask.playerSanctuaryFactor(0.05f, 0.50f), 0.001f)
        assertEquals(1.0f, OpticalSpatialMask.playerSanctuaryFactor(0.95f, 0.50f), 0.001f)
        assertEquals(1.0f, OpticalSpatialMask.playerSanctuaryFactor(0.50f, 0.05f), 0.001f)
    }

    @Test
    fun cinematicTransitionPhysics_supports700msCrossDissolveAndPauseSlowDrift() {
        assertEquals(700, MoodTransitionPhysics.CROSSFADE_DURATION_MS)
        assertEquals(0.70f, MoodTransitionPhysics.CROSSFADE_DURATION_SEC, 0.001f)
        assertEquals(0.15f, MoodTransitionPhysics.PAUSE_SPEED_SCALE, 0.001f)
        assertEquals(0.50f, MoodTransitionPhysics.PAUSE_ALPHA_SCALE, 0.001f)
        assertTrue(
            "Anti-pop-in fade-in duration must be within 1200..1500ms",
            MoodTransitionPhysics.PRESENCE_FADE_IN_SEC in 1.20f..1.50f,
        )

        // 700ms exact cross-dissolve progress
        var progress = 0f
        repeat(35) { progress = MoodTransitionPhysics.advanceCrossfade(progress, 0.02f) }
        assertEquals(1f, progress, 0.001f)

        // Constant-sum dissolve weights at midpoint
        val outMid = MoodTransitionPhysics.outgoingDissolveWeight(0.5f)
        val inMid = MoodTransitionPhysics.incomingDissolveWeight(0.5f)
        assertEquals(0.5f, outMid, 0.001f)
        assertEquals(0.5f, inMid, 0.001f)
        assertEquals(1f, outMid + inMid, 0.001f)

        // Pause slow-motion drift decelerates smoothly to 0.15x speed and 50% luminance (never freezes at 0)
        var speed = 1f
        var alpha = 1f
        repeat(60) {
            speed = MoodTransitionPhysics.stepSpeedScale(speed, isPlaying = false, dtSec = 0.016f)
            alpha = MoodTransitionPhysics.stepPauseAlphaScale(alpha, isPlaying = false, dtSec = 0.016f)
        }
        assertEquals(MoodTransitionPhysics.PAUSE_SPEED_SCALE, speed, 0.005f)
        assertEquals(MoodTransitionPhysics.PAUSE_ALPHA_SCALE, alpha, 0.005f)
        val nextT = MoodTransitionPhysics.stepSimulationTime(10f, dtSec = 1f, speedScale = speed)
        assertEquals(10f + 0.1f * MoodTransitionPhysics.PAUSE_SPEED_SCALE, nextT, 0.002f)
    }

    @Test
    fun noLyricsAccentFallback_routesAll4TemperatureAndSaturationFamilies() {
        // 1. Cool Blue / Cyan -> MIDNIGHT_OCEAN or NIGHT_SKY
        val coolRes = MoodVfxRecipeRegistry.resolveNoLyricsAccentFallback(
            palette = null,
            fallbackAccent = Color(0xFF38BDF8),
            songSeed = "track_cool",
        )
        assertEquals(AccentFallbackCategory.COOL_BLUE_CYAN, coolRes.category)
        assertTrue(coolRes.theme == MoodEffectTheme.MIDNIGHT_OCEAN || coolRes.theme == MoodEffectTheme.NIGHT_SKY)

        // 2. Warm Red / Orange / Gold -> CANDLELIGHT or GOLDEN_HOUR
        val warmRes = MoodVfxRecipeRegistry.resolveNoLyricsAccentFallback(
            palette = null,
            fallbackAccent = Color(0xFFF59E0B),
            songSeed = "track_warm",
        )
        assertEquals(AccentFallbackCategory.WARM_RED_ORANGE_GOLD, warmRes.category)
        assertTrue(warmRes.theme == MoodEffectTheme.CANDLELIGHT || warmRes.theme == MoodEffectTheme.GOLDEN_HOUR)

        // 3. Purple / Magenta / Neon -> DREAM or CRYSTAL_PRISM
        val purpleRes = MoodVfxRecipeRegistry.resolveNoLyricsAccentFallback(
            palette = null,
            fallbackAccent = Color(0xFFC084FC),
            songSeed = "track_purple",
        )
        assertEquals(AccentFallbackCategory.PURPLE_MAGENTA_NEON, purpleRes.category)
        assertTrue(purpleRes.theme == MoodEffectTheme.DREAM || purpleRes.theme == MoodEffectTheme.CRYSTAL_PRISM)

        // 4. Achromatic / TitaniumMoonlight -> TitaniumMoonlight backlight + subtle COSMIC_DUST
        val titaniumRes = MoodVfxRecipeRegistry.resolveNoLyricsAccentFallback(
            palette = ObsidianMoodPalette.TitaniumMoonlight,
            fallbackAccent = ObsidianMoodPalette.TitaniumMoonlight.accent,
            songSeed = "track_mono",
        )
        assertEquals(AccentFallbackCategory.ACHROMATIC_TITANIUM, titaniumRes.category)
        assertEquals(MoodEffectTheme.COSMIC_DUST, titaniumRes.theme)
        assertEquals(MoodVfxRecipeRegistry.TITANIUM_MOONLIGHT_STARDUST_RECIPE.id, titaniumRes.recipe.id)
    }

    @Test
    fun all60ThemesAndTitaniumFallback_renderCleanlyAcrossAll6OpticalEngines() {
        val bitmap = Bitmap.createBitmap(360, 780, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val pool = OpticalParticlePool()

        val allRecipes = MoodEffectTheme.entries.map { MoodVfxRecipeRegistry.recipeFor(it) } +
            MoodVfxRecipeRegistry.TITANIUM_MOONLIGHT_STARDUST_RECIPE

        val sampleTimes = floatArrayOf(0.0f, 1.85f, 3.7f, 7.4f)
        for (recipe in allRecipes) {
            assertNotNull(recipe.id)
            for (t in sampleTimes) {
                val mask = recipe.spatialMaskStrength
                recipe.veil?.let { VeilCausticsEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, 0.25f, mask, it, pool, 0.34f) }
                recipe.secondaryVeil?.let { VeilCausticsEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, 0.25f, mask, it, pool, 0.34f) }
                recipe.flare?.let { FlareHaloEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, 0.30f, 0.25f, 0.34f, mask, it, pool) }
                recipe.secondaryFlare?.let { FlareHaloEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, 0.30f, 0.25f, 0.34f, mask, it, pool) }
                recipe.bokeh?.let { DofBokehEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, 0.30f, 0.25f, mask, it, pool, 0.34f) }
                recipe.secondaryBokeh?.let { DofBokehEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, 0.30f, 0.25f, mask, it, pool, 0.34f) }
                recipe.streak?.let { StreakEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, 0.30f, 0.25f, mask, it, pool, 0.34f) }
                recipe.secondaryStreak?.let { StreakEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, 0.30f, 0.25f, mask, it, pool, 0.34f) }
                recipe.tumble?.let { TumbleSilhouetteEngine.draw(canvas, 360f, 780f, 3f, t, 1f, 0.35f, mask, it, pool, 0.34f) }
                recipe.analog?.let { AnalogTextureEngine.draw(canvas, 360f, 780f, 3f, t, 1f, mask, it, pool, 0.34f) }
            }
        }
        bitmap.recycle()
    }

    @Test
    fun coverAwareFraming_deflectsOccludedCoordinatesAndExpandsPerimeterRadiiOutsideAlbumCover() {
        val w = 360f
        val h = 780f
        val coverY = 0.34f

        // Center of portrait album cover is occluded; sky crown, side gutters, and lower horizon are clear
        assertTrue(com.prism.music.custom.vfx.OpticalCoverFrame.isOccludedByCover(0.50f, 0.34f, w, h, coverY))
        assertFalse(com.prism.music.custom.vfx.OpticalCoverFrame.isOccludedByCover(0.50f, 0.06f, w, h, coverY))
        assertFalse(com.prism.music.custom.vfx.OpticalCoverFrame.isOccludedByCover(0.04f, 0.34f, w, h, coverY))
        assertFalse(com.prism.music.custom.vfx.OpticalCoverFrame.isOccludedByCover(0.96f, 0.34f, w, h, coverY))
        assertFalse(com.prism.music.custom.vfx.OpticalCoverFrame.isOccludedByCover(0.50f, 0.62f, w, h, coverY))

        // Landscape/wide mode does not falsely treat full center as occluded
        assertFalse(com.prism.music.custom.vfx.OpticalCoverFrame.isOccludedByCover(0.50f, 0.42f, 960f, 600f, 0.42f))

        // Deflection helpers always move occluded points strictly outside the portrait cover rectangle
        for (i in 0 until 24) {
            val defY = com.prism.music.custom.vfx.OpticalCoverFrame.deflectYOutsideCover(0.50f, 0.34f, i, w, h, coverY)
            assertFalse("deflectYOutsideCover must escape cover rect (i=$i, y=$defY)", com.prism.music.custom.vfx.OpticalCoverFrame.isOccludedByCover(0.50f, defY, w, h, coverY))
            val defX = com.prism.music.custom.vfx.OpticalCoverFrame.deflectXToSideCorridor(0.50f, 0.34f, i, w, h, coverY)
            assertFalse("deflectXToSideCorridor must escape cover rect (i=$i, x=$defX)", com.prism.music.custom.vfx.OpticalCoverFrame.isOccludedByCover(defX, 0.34f, w, h, coverY))
        }

        // Key cover-perimeter hero recipes must extend beyond the portrait cover's ~0.415*w half-width
        assertTrue(requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.MOONLIGHT).flare).radiusFraction >= 0.50f)
        assertTrue(requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.BLOOD_MOON).flare).radiusFraction >= 0.50f)
        assertTrue(requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.VINYL_LOUNGE).flare).radiusFraction >= 0.55f)
        assertTrue(requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SPACE).flare).radiusFraction >= 0.55f)
        assertTrue(requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.DREAM).veil).yEndNorm >= 0.60f)
        assertTrue(requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.AURORA).veil).yEndNorm >= 0.60f)
        assertTrue(requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.SUN_GLINT).flare).anchorYNorm >= 0.54f)
        assertTrue(requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.FIREWORKS).bokeh).yMaxNorm >= 0.60f)
    }

    @Test
    fun opticalShaderMatrixAndCinemaUpgrades_renderWithoutDoubleTranslationOrCrash() {
        val pool = OpticalParticlePool()
        val bitmap = Bitmap.createBitmap(360, 780, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val matrixValues = FloatArray(9)

        // 1) Elliptical drawRadialUnit must NOT double-translate shaderMatrix (local drawOval is centered at 0,0)
        pool.drawRadialUnit(
            nc = canvas,
            cx = 180f,
            cy = 420f,
            radiusX = 96f,
            radiusY = 24f,
            rgb = 0x38BDF8,
            alpha = 0.45f,
            shader = pool.unitSoftBokehShader,
        )
        pool.shaderMatrix.getValues(matrixValues)
        assertEquals("Elliptical shader local matrix tx must stay 0 (canvas handles translation)", 0f, matrixValues[android.graphics.Matrix.MTRANS_X], 0.001f)
        assertEquals("Elliptical shader local matrix ty must stay 0 (canvas handles translation)", 0f, matrixValues[android.graphics.Matrix.MTRANS_Y], 0.001f)

        // 2) Rotated circular drawRadialUnit must also avoid double-translation
        pool.drawRadialUnit(
            nc = canvas,
            cx = 210f,
            cy = 310f,
            radiusX = 48f,
            radiusY = 48f,
            rgb = 0xF472B6,
            alpha = 0.40f,
            shader = pool.unitOpticalRingShader,
            rotDeg = 32f,
        )
        pool.shaderMatrix.getValues(matrixValues)
        assertEquals(0f, matrixValues[android.graphics.Matrix.MTRANS_X], 0.001f)
        assertEquals(0f, matrixValues[android.graphics.Matrix.MTRANS_Y], 0.001f)

        // 3) Unrotated circular drawRadialUnit translates shaderMatrix to (cx, cy) because drawCircle uses world coords
        pool.drawRadialUnit(
            nc = canvas,
            cx = 140f,
            cy = 260f,
            radiusX = 36f,
            radiusY = 36f,
            rgb = 0xFFFFFF,
            alpha = 0.45f,
            shader = pool.unitLensDiskShader,
        )
        pool.shaderMatrix.getValues(matrixValues)
        assertEquals(140f, matrixValues[android.graphics.Matrix.MTRANS_X], 0.001f)
        assertEquals(260f, matrixValues[android.graphics.Matrix.MTRANS_Y], 0.001f)

        // 4) 2D feathered volumetric beam & 4-point Leica anamorphic glint render cleanly on dark & light surfaces
        pool.drawFeatheredBeam(canvas, 180f, 300f, 40f, 180f, -24f, 0x34D399, 0.42f)
        pool.drawAnamorphicGlint(canvas, 180f, 520f, 24f, 12f, 0xFDE68A, 0.50f, 2.5f)
        pool.setLightSurface(true)
        pool.drawRadialUnit(canvas, 180f, 400f, 44f, 44f, 0xF472B6, 0.35f, pool.unitLensDiskShader, pool.screenFillPaint)
        pool.setLightSurface(false)

        // 5) Cover-aligned FlareHaloEngine modes handle custom coverCenterYFraction cleanly
        val coverAlignedThemes = listOf(
            MoodEffectTheme.SUN_GLINT,
            MoodEffectTheme.MIDNIGHT_OCEAN,
            MoodEffectTheme.GOLD_LUXURY,
            MoodEffectTheme.CRYSTAL_PRISM,
            MoodEffectTheme.MOONLIGHT,
            MoodEffectTheme.BLOOD_MOON,
            MoodEffectTheme.VINYL_LOUNGE,
            MoodEffectTheme.CYBER,
            MoodEffectTheme.CLUB,
        )
        for (coverY in floatArrayOf(0.28f, 0.42f)) {
            for (theme in coverAlignedThemes) {
                val recipe = MoodVfxRecipeRegistry.recipeFor(theme)
                val flare = requireNotNull(recipe.flare)
                FlareHaloEngine.draw(canvas, 360f, 780f, 3f, 2.4f, 1f, 0.35f, 0.40f, 0.25f, coverY, 1f, flare, pool)
                recipe.secondaryFlare?.let { secondary ->
                    FlareHaloEngine.draw(canvas, 360f, 780f, 3f, 2.4f, 1f, 0.35f, 0.40f, 0.25f, coverY, 1f, secondary, pool)
                }
            }
        }
        bitmap.recycle()
    }

    @Test
    fun phase2ZeroBoxingCacheAndRecipePrecision_invariantsHold() {
        val pool = OpticalParticlePool()
        val bitmap = Bitmap.createBitmap(360, 780, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // 1) Primitive zero-boxing colorFilterFor cache hits return identical instance and stay strictly bounded
        val c1 = pool.colorFilterFor(0xF59E0B)
        val c2 = pool.colorFilterFor(0xF59E0B)
        assertTrue("Identical quantized RGB must hit zero-boxing primitive cache", c1 === c2)
        for (i in 0 until OpticalParticlePool.MAX_FILTER_CACHE + 128) {
            val rgb = ((i * 19) and 0xFC) or (((i * 43) and 0xFC) shl 8) or (((i * 71) and 0xFC) shl 16)
            pool.colorFilterFor(rgb)
        }
        assertTrue(
            "Primitive colorFilter cache must stay <= MAX_FILTER_CACHE (${pool.colorFilterCacheSize()})",
            pool.colorFilterCacheSize() <= OpticalParticlePool.MAX_FILTER_CACHE,
        )

        // 2) Sky Lanterns (#41) and Neon City (#46) render all 3 depth tiers within MAX_BOKEH without dropping foreground/far orbs
        val lantern = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.LANTERN).bokeh)
        assertTrue(lantern.farCount + lantern.midCount + lantern.nearCount in 32..OpticalParticlePool.MAX_BOKEH)
        DofBokehEngine.draw(canvas, 360f, 780f, 3f, 3.2f, 1f, 0.40f, 0.30f, 0.20f, 1f, lantern, pool, 0.34f)

        val neon = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.NEON_CITY).bokeh)
        assertTrue(neon.farCount + neon.midCount + neon.nearCount in 32..OpticalParticlePool.MAX_BOKEH)
        DofBokehEngine.draw(canvas, 360f, 780f, 3f, 3.2f, 1f, 0.45f, 0.35f, 0.55f, 1f, neon, pool, 0.34f)

        // 3) Meteor Shower (#31) parallel cluster, Club Party (#48) bass-reactive backlight, and Arcane Magic (#58) microDensityCount
        val meteor = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.METEOR_SHOWER).streak)
        StreakEngine.draw(canvas, 360f, 780f, 3f, 2.35f, 1f, 0.35f, 0.45f, 0.20f, 1f, meteor, pool, 0.34f)

        val clubFlare = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.CLUB).flare)
        FlareHaloEngine.draw(canvas, 360f, 780f, 3f, 1.5f, 1f, 0.55f, 0.40f, 0.85f, 0.34f, 1f, clubFlare, pool)

        val arcaneBokeh = requireNotNull(MoodVfxRecipeRegistry.recipeFor(MoodEffectTheme.ANIME_MAGIC).bokeh)
        assertTrue(arcaneBokeh.microDensityCount >= 110)
        DofBokehEngine.draw(canvas, 360f, 780f, 3f, 2.8f, 1f, 0.35f, 0.40f, 0.25f, 1f, arcaneBokeh, pool, 0.34f)

        bitmap.recycle()
    }

    @Test
    fun playerAtmosphereV2_curates6ModesMapsAll60ThemesAndEnforcesMaxAlpha025() {
        // 1. All 60 Library curation moods stay intact
        assertEquals(60, MoodEffectTheme.entries.size)

        // 2. Player selector is strictly 7 modes (OFF + 6 v2.1 active pure optical atmospheres)
        val allAtmo = com.prism.music.custom.PlayerAtmosphereEffect.entries
        val activeAtmo = com.prism.music.custom.PlayerAtmosphereEffect.ACTIVE_EFFECTS
        assertEquals(7, allAtmo.size)
        assertEquals(6, activeAtmo.size)
        assertFalse(activeAtmo.contains(com.prism.music.custom.PlayerAtmosphereEffect.OFF))

        // 3. Exhaustive 60 -> 6 mapping with every active atmosphere populated
        val mappedCounts = mutableMapOf<com.prism.music.custom.PlayerAtmosphereEffect, Int>()
        for (theme in MoodEffectTheme.entries) {
            val mapped = com.prism.music.custom.PlayerAtmosphereEffect.fromMoodTheme(theme)
            assertTrue("Theme $theme must map to an active optical atmosphere, got $mapped", mapped.isActive)
            mappedCounts[mapped] = (mappedCounts[mapped] ?: 0) + 1
        }
        assertEquals(60, mappedCounts.values.sum())
        for (a in activeAtmo) {
            assertTrue("Active atmosphere $a should receive mapped MoodEffectTheme entries", (mappedCounts[a] ?: 0) > 0)
        }

        // 4. Every player recipe & no-lyrics fallback stays strictly in 0.18f..0.25f with zero figurative tumble layers
        val cap = MoodVfxRecipeRegistry.MAX_PLAYER_ATMOSPHERE_ALPHA
        assertEquals(0.25f, cap, 0.0001f)
        assertEquals(null, MoodVfxRecipeRegistry.recipeForPlayer(com.prism.music.custom.PlayerAtmosphereEffect.OFF))

        fun assertRecipeAlphaCapped(recipe: com.prism.music.custom.vfx.MoodVfxRecipe) {
            assertTrue("${recipe.id} must compose >= 2 layers", recipe.activeLayerCount >= 2)
            assertTrue("${recipe.id} must not include figurative tumble shapes", recipe.tumble == null)
            assertTrue("${recipe.id}.peakAlpha=${recipe.peakAlpha} not in 0.18..$cap", recipe.peakAlpha in 0.18f..cap)
            recipe.streak?.let {
                assertTrue("${recipe.id}.streak.alphaMin=${it.alphaMin} > $cap", it.alphaMin <= cap)
                assertTrue("${recipe.id}.streak.alphaMax=${it.alphaMax} > $cap", it.alphaMax <= cap)
            }
            recipe.secondaryStreak?.let {
                assertTrue("${recipe.id}.secondaryStreak.alphaMin=${it.alphaMin} > $cap", it.alphaMin <= cap)
                assertTrue("${recipe.id}.secondaryStreak.alphaMax=${it.alphaMax} > $cap", it.alphaMax <= cap)
            }
            recipe.bokeh?.let {
                assertTrue("${recipe.id}.bokeh.farAlpha=${it.farAlpha} > $cap", it.farAlpha <= cap)
                assertTrue("${recipe.id}.bokeh.midAlpha=${it.midAlpha} > $cap", it.midAlpha <= cap)
                assertTrue("${recipe.id}.bokeh.nearAlpha=${it.nearAlpha} > $cap", it.nearAlpha <= cap)
                assertTrue("${recipe.id}.bokeh.twinkleMinAlpha=${it.twinkleMinAlpha} > $cap", it.twinkleMinAlpha <= cap)
                assertTrue("${recipe.id}.bokeh.twinkleMaxAlpha=${it.twinkleMaxAlpha} > $cap", it.twinkleMaxAlpha <= cap)
            }
            recipe.secondaryBokeh?.let {
                assertTrue("${recipe.id}.secondaryBokeh.farAlpha=${it.farAlpha} > $cap", it.farAlpha <= cap)
                assertTrue("${recipe.id}.secondaryBokeh.midAlpha=${it.midAlpha} > $cap", it.midAlpha <= cap)
                assertTrue("${recipe.id}.secondaryBokeh.nearAlpha=${it.nearAlpha} > $cap", it.nearAlpha <= cap)
                assertTrue("${recipe.id}.secondaryBokeh.twinkleMinAlpha=${it.twinkleMinAlpha} > $cap", it.twinkleMinAlpha <= cap)
                assertTrue("${recipe.id}.secondaryBokeh.twinkleMaxAlpha=${it.twinkleMaxAlpha} > $cap", it.twinkleMaxAlpha <= cap)
            }
            recipe.veil?.let {
                assertTrue("${recipe.id}.veil.peakAlpha=${it.peakAlpha} > $cap", it.peakAlpha <= cap)
                assertTrue("${recipe.id}.veil.topDawnGlowAlpha=${it.topDawnGlowAlpha} > $cap", it.topDawnGlowAlpha <= cap)
            }
            recipe.secondaryVeil?.let {
                assertTrue("${recipe.id}.secondaryVeil.peakAlpha=${it.peakAlpha} > $cap", it.peakAlpha <= cap)
                assertTrue("${recipe.id}.secondaryVeil.topDawnGlowAlpha=${it.topDawnGlowAlpha} > $cap", it.topDawnGlowAlpha <= cap)
            }
            recipe.flare?.let {
                assertTrue("${recipe.id}.flare.peakAlpha=${it.peakAlpha} > $cap", it.peakAlpha <= cap)
            }
            recipe.secondaryFlare?.let {
                assertTrue("${recipe.id}.secondaryFlare.peakAlpha=${it.peakAlpha} > $cap", it.peakAlpha <= cap)
            }
            recipe.analog?.let {
                assertTrue("${recipe.id}.analog.peakAlpha=${it.peakAlpha} > $cap", it.peakAlpha <= cap)
            }
        }

        for (atmo in activeAtmo) {
            val recipe = requireNotNull(MoodVfxRecipeRegistry.recipeForPlayer(atmo))
            assertRecipeAlphaCapped(recipe)
        }
        val noLyricsSeeds = listOf("a", "b")
        for (color in listOf(Color(0xFF38BDF8), Color(0xFFF59E0B), Color(0xFFC084FC))) {
            for (seed in noLyricsSeeds) {
                val fb = MoodVfxRecipeRegistry.resolvePlayerNoLyricsAtmosphere(null, color, seed)
                assertTrue(fb.atmosphere.isActive)
                assertRecipeAlphaCapped(fb.recipe)
            }
        }
        val titaniumFb = MoodVfxRecipeRegistry.resolvePlayerNoLyricsAtmosphere(
            ObsidianMoodPalette.TitaniumMoonlight,
            ObsidianMoodPalette.TitaniumMoonlight.accent,
            "mono",
        )
        assertTrue(titaniumFb.atmosphere.isActive)
        assertRecipeAlphaCapped(titaniumFb.recipe)

        // 5. Runtime Draw-phase hard ceiling test at peak audio intensity
        val bitmap = Bitmap.createBitmap(360, 780, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val pool = OpticalParticlePool()
        pool.maxRenderAlpha = cap
        pool.resetAlphaTelemetry()

        val sampleTimes = floatArrayOf(0.0f, 1.85f, 3.7f, 10.2f)
        for (atmo in activeAtmo) {
            val recipe = requireNotNull(MoodVfxRecipeRegistry.recipeForPlayer(atmo))
            for (t in sampleTimes) {
                val mask = recipe.spatialMaskStrength
                recipe.veil?.let { VeilCausticsEngine.draw(canvas, 360f, 780f, 3f, t, 1.0f, 1.0f, 1.5f, mask, it, pool, 0.34f) }
                recipe.secondaryVeil?.let { VeilCausticsEngine.draw(canvas, 360f, 780f, 3f, t, 1.0f, 1.0f, 1.5f, mask, it, pool, 0.34f) }
                recipe.flare?.let { FlareHaloEngine.draw(canvas, 360f, 780f, 3f, t, 1.0f, 1.0f, 1.0f, 1.5f, 0.34f, mask, it, pool) }
                recipe.secondaryFlare?.let { FlareHaloEngine.draw(canvas, 360f, 780f, 3f, t, 1.0f, 1.0f, 1.0f, 1.5f, 0.34f, mask, it, pool) }
                recipe.bokeh?.let { DofBokehEngine.draw(canvas, 360f, 780f, 3f, t, 1.0f, 1.0f, 1.0f, 1.5f, mask, it, pool, 0.34f) }
                recipe.streak?.let { StreakEngine.draw(canvas, 360f, 780f, 3f, t, 1.0f, 1.0f, 1.0f, 1.5f, mask, it, pool, 0.34f) }
                recipe.analog?.let { AnalogTextureEngine.draw(canvas, 360f, 780f, 3f, t, 1.0f, mask, it, pool, 0.34f) }
            }
        }
        assertTrue(
            "Observed peak alpha must stay visible yet strictly <= 0.25f, got ${pool.peakObservedAlpha}",
            pool.peakObservedAlpha in 0.05f..cap,
        )
        bitmap.recycle()
    }

    @Test
    fun playerAtmosphereV2_defaultsOffAndMigratesExplicitExistingUserSettingsSafely() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = ctx.getSharedPreferences("star_custom_prefs", android.content.Context.MODE_PRIVATE)

        // Case 1: Fresh install -> OFF default
        prefs.edit().clear().commit()
        assertFalse(com.prism.music.custom.CustomSettings.DEFAULT_MOOD_EFFECT_ENABLED)
        assertFalse(com.prism.music.custom.CustomSettings.isMoodEffectEnabled(ctx))
        assertEquals("", com.prism.music.custom.CustomSettings.getMoodEffectOverride(ctx))

        // Case 2: Existing user explicitly enabled -> preserved
        prefs.edit().clear().putBoolean("mood_effect_enabled", true).commit()
        assertTrue(com.prism.music.custom.CustomSettings.isMoodEffectEnabled(ctx))
        assertEquals("", com.prism.music.custom.CustomSettings.getMoodEffectOverride(ctx))

        // Case 3: Existing user explicitly disabled -> preserved
        prefs.edit().clear().putBoolean("mood_effect_enabled", false).commit()
        assertFalse(com.prism.music.custom.CustomSettings.isMoodEffectEnabled(ctx))

        // Case 4: Existing user pinned legacy mood CHERRY_BLOSSOM without explicit enabled flag -> enabled + OPTICAL_SHIMMER
        prefs.edit().clear().putString("mood_effect_override", "CHERRY_BLOSSOM").commit()
        assertTrue(com.prism.music.custom.CustomSettings.isMoodEffectEnabled(ctx))
        assertEquals(
            com.prism.music.custom.PlayerAtmosphereEffect.OPTICAL_SHIMMER.name,
            com.prism.music.custom.CustomSettings.getMoodEffectOverride(ctx),
        )

        // Case 5: Existing user pinned legacy mood BREAKUP -> GLASS_RAIN
        prefs.edit().clear().putString("mood_effect_override", "BREAKUP").commit()
        assertTrue(com.prism.music.custom.CustomSettings.isMoodEffectEnabled(ctx))
        assertEquals(
            com.prism.music.custom.PlayerAtmosphereEffect.GLASS_RAIN.name,
            com.prism.music.custom.CustomSettings.getMoodEffectOverride(ctx),
        )

        // Case 5b: Existing v2.0 stored key RAIN_STREAK / SOFT_SNOW_DOF / DREAM_VEIL safely migrates to v2.1 engines
        assertEquals(com.prism.music.custom.PlayerAtmosphereEffect.GLASS_RAIN, com.prism.music.custom.PlayerAtmosphereEffect.fromStoredOrLegacy("RAIN_STREAK"))
        assertEquals(com.prism.music.custom.PlayerAtmosphereEffect.FINE_DUST, com.prism.music.custom.PlayerAtmosphereEffect.fromStoredOrLegacy("SOFT_SNOW_DOF"))
        assertEquals(com.prism.music.custom.PlayerAtmosphereEffect.SILK_VEIL, com.prism.music.custom.PlayerAtmosphereEffect.fromStoredOrLegacy("DREAM_VEIL"))

        // Case 6: Implicit default (no enabled key, blank override) -> v2.1 OFF
        prefs.edit().clear().putString("mood_effect_override", "").commit()
        assertFalse(com.prism.music.custom.CustomSettings.isMoodEffectEnabled(ctx))
        assertEquals("", com.prism.music.custom.CustomSettings.getMoodEffectOverride(ctx))

        prefs.edit().clear().commit()
    }

    @Test
    fun moodAnimState_clearsOutgoingOnFadeOutAndRecoversImmediatelyOnNextTrack() {
        val anim = com.prism.music.custom.MoodAnimState()
        val rainRecipe = requireNotNull(MoodVfxRecipeRegistry.recipeForPlayer(com.prism.music.custom.PlayerAtmosphereEffect.GLASS_RAIN))
        val dustRecipe = requireNotNull(MoodVfxRecipeRegistry.recipeForPlayer(com.prism.music.custom.PlayerAtmosphereEffect.FINE_DUST))
        val silkRecipe = requireNotNull(MoodVfxRecipeRegistry.recipeForPlayer(com.prism.music.custom.PlayerAtmosphereEffect.SILK_VEIL))

        // Track A visible at full presence
        assertTrue(
            anim.applyMoodChange(
                atmosphere = com.prism.music.custom.PlayerAtmosphereEffect.GLASS_RAIN,
                theme = MoodEffectTheme.RAIN,
                accentActive = false,
                recipe = rainRecipe,
            ),
        )
        assertEquals(1f, anim.transitionProgress, 0.001f)
        assertFalse(anim.hasOutgoingMood())
        anim.presence = 1f

        // Track B starts loading lyrics -> switches to OFF while Track A was visible
        assertTrue(
            anim.applyMoodChange(
                atmosphere = com.prism.music.custom.PlayerAtmosphereEffect.OFF,
                theme = null,
                accentActive = false,
                recipe = null,
            ),
        )
        assertFalse(anim.hasCurrentMood())
        assertTrue(anim.hasOutgoingMood())
        assertEquals(0f, anim.transitionProgress, 0.001f)

        // Step for 0.65s (PRESENCE_FADE_OUT_SEC < CROSSFADE_DURATION_SEC = 0.70s)
        val dt = 0.01f
        repeat(65) {
            anim.presence = MoodTransitionPhysics.stepPresence(anim.presence, wantVisible = false, dtSec = dt)
            anim.transitionProgress = MoodTransitionPhysics.advanceCrossfade(anim.transitionProgress, dtSec = dt)
        }
        assertTrue("Presence must hit fade-out threshold by 0.65s", anim.presence <= 0.002f)
        assertTrue("Crossfade is still < 1.0f at 0.65s (reproduces the original bug condition)", anim.transitionProgress < 1f)

        // On empty-park cleanup, outgoing state must be cleared immediately
        anim.presence = 0f
        anim.clearOutgoing()
        assertFalse(anim.hasOutgoingMood())
        assertEquals(1f, anim.transitionProgress, 0.001f)

        // Track B resolves to FINE_DUST -> fades in smoothly over 1350ms (anti-pop-in) with no stale outgoing recipe
        assertTrue(
            anim.applyMoodChange(
                atmosphere = com.prism.music.custom.PlayerAtmosphereEffect.FINE_DUST,
                theme = MoodEffectTheme.NIGHT_SKY,
                accentActive = false,
                recipe = dustRecipe,
            ),
        )
        assertTrue(anim.hasCurrentMood())
        assertFalse(anim.hasOutgoingMood())
        assertEquals(1f, anim.transitionProgress, 0.001f)
        repeat(140) {
            anim.presence = MoodTransitionPhysics.stepPresence(anim.presence, wantVisible = true, dtSec = dt)
        }
        assertEquals(1f, anim.presence, 0.001f)

        // Same atmosphere resolution after fade-out to OFF also works cleanly
        assertTrue(anim.applyMoodChange(com.prism.music.custom.PlayerAtmosphereEffect.OFF, null, false, null))
        anim.presence = 0f
        anim.clearOutgoing()
        assertTrue(anim.applyMoodChange(com.prism.music.custom.PlayerAtmosphereEffect.GLASS_RAIN, MoodEffectTheme.RAIN, false, rainRecipe))
        assertTrue(anim.hasCurrentMood())
        assertFalse(anim.hasOutgoingMood())

        // Direct switch Track A (visible) -> cached Track B (SILK_VEIL) cross-dissolves over 700ms
        anim.presence = 1f
        assertTrue(
            anim.applyMoodChange(
                atmosphere = com.prism.music.custom.PlayerAtmosphereEffect.SILK_VEIL,
                theme = MoodEffectTheme.DREAM,
                accentActive = false,
                recipe = silkRecipe,
            ),
        )
        assertTrue(anim.hasOutgoingMood())
        assertEquals(rainRecipe.id, anim.prevRecipe?.id)
        assertEquals(0f, anim.transitionProgress, 0.001f)
        repeat(35) {
            anim.transitionProgress = MoodTransitionPhysics.advanceCrossfade(anim.transitionProgress, 0.02f)
        }
        assertEquals(1f, anim.transitionProgress, 0.001f)
        anim.clearOutgoing()
        assertFalse(anim.hasOutgoingMood())
    }
}
