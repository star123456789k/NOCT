package com.prism.music.custom.vfx

import androidx.compose.runtime.Immutable

// ----------------------------------------------------------------------------
// 1. StreakEngine configuration
// ----------------------------------------------------------------------------

@Immutable
enum class StreakMode {
    /** Crisp diagonal rain / blizzard streaks with angle, speed, width, and tapered luminance. */
    RAIN_DIAGONAL,
    /** Single periodic shooting star crossing the upper sky every [periodMinSec]..[periodMaxSec]. */
    METEOR_PERIODIC,
    /** Single ultra-fine white contrail slowly crossing upper sky diagonally with lingering wake. */
    CONTRAIL_SLOW,
    /** High-speed horizontal ultra-fine sand-gold particle wind streams. */
    SAND_GUST,
    /** Perspective / horizontal nocturnal highway light trails. */
    HIGHWAY_TRAIL,
    /** Graceful parabolic optical flight trajectory with fine slender silk trail. */
    PARABOLIC_ARC,
    /** High-velocity short platinum & electric-gold sparks firing with crisp fading trails. */
    ELECTRIC_SPARKS,
}

@Immutable
data class StreakLayerConfig(
    val mode: StreakMode,
    val count: Int = 36,
    val angleDeg: Float = 15f,
    val speedNormPerSec: Float = 1.25f,
    val widthDp: Float = 0.9f,
    val minLengthDp: Float = 24f,
    val maxLengthDp: Float = 52f,
    val alphaMin: Float = 0.28f,
    val alphaMax: Float = 0.48f,
    val primaryRgb: Int = 0xE2E8F0,
    val secondaryRgb: Int = 0xBAE6FD,
    val tertiaryRgb: Int = 0xFFFFFF,
    val yMinNorm: Float = 0.0f,
    val yMaxNorm: Float = 1.0f,
    val periodMinSec: Float = 6.0f,
    val periodMaxSec: Float = 9.0f,
    val windGustAmp: Float = 0.08f,
)

// ----------------------------------------------------------------------------
// 2. DofBokehEngine configuration (3-tier Far / Mid / Near optical depth)
// ----------------------------------------------------------------------------

@Immutable
enum class BokehMotion {
    /** Gentle sinusoidal horizontal drift while descending (Snow, Rain edge bokeh). */
    FALL_SINE,
    /** Buoyant upward rise (Deep Sea micro-bubbles, Candlelight warmth, Dandelion wind glide). */
    RISE_BUOYANT,
    /** Diagonal gentle breeze float (Spring pollen, Golden dust). */
    DRIFT_BREEZE,
    /** Sunlit bokeh cluster vibrating gently in place (Sunflowers). */
    VIBRATE_CLUSTER,
    /** Vertically stretched wet-glass neon streetlamp bokeh at lower/side margins (City Rain). */
    STRETCHED_VERTICAL_NEON,
    /** Upper-half 1..2px pinpoint stars twinkling independently at different frequencies (Night Sky). */
    TWINKLE_PINPOINT,
    /** High-density diagonal Milky Way band (bottom-left to top-right) with deep twinkle (Stardust). */
    MILKY_WAY_BAND,
    /** 10..15 pure-white luminous core seeds with soft gossamer radial halo gliding up-right (Dandelion). */
    DANDELION_HALO_SEED,
    /** Deep-cyan glowing plankton dots + rising transparent micro-bubbles (Deep Sea). */
    BIOLUMINESCENT_PLANKTON,
    /** Soft overlapping rose/lavender/peach bokeh clouds across upper sky & album back (Pastel Clouds). */
    PASTEL_BOKEH_CLOUD,
    /** Golden dust motes sparkling strictly inside a diagonal window light shaft (Golden Hour). */
    BEAM_DUST,
    /** Hot amber-orange embers rising in curved buoyant streamlines and cooling out (Flame). */
    RISING_EMBERS,
    /** Champagne-gold & silver-white spherical willow fireworks drooping under gravity (Fireworks). */
    WILLOW_FIREWORKS,
    /** 12..18 pale yellow-green & gold soft point lights (3..5dp) wandering & breathing organically (Fireflies). */
    FIREFLY_WANDER,
    /** Warm amber-gold vertical-oval soft bokeh rising slowly with 3-tier perspective depth (Sky Lanterns). */
    SKY_LANTERN_OVAL,
    /** Out-of-focus deep cyan/magenta/amber circular city bokeh drifting slowly horizontally (Neon City). */
    HORIZONTAL_NEON_DRIFT,
    /** Silver-white mirrorball reflection dots revolving along circular arcs (Club Party). */
    MIRRORBALL_ARCS,
    /** Ultra-fine gold micro-effervescence bubbles rising vertically like champagne (Jazz Lounge). */
    CHAMPAGNE_EFFERVESCENCE,
    /** Warm rose-gold/blush/amber soft Screen-blended bokeh floating up on a heartbeat rhythm (Love). */
    HEARTBEAT_SCREEN_BOKEH,
    /** Fine golden stardust swirling upward along a 3D helical spiral updraft (Arcane Magic). */
    SPIRAL_UPDRAFT,
    /** Warm champagne-gold & deep-crimson out-of-focus tree light bokeh twinkling in lower/side corners (Snowy Eve). */
    CORNER_WARM_LIGHTS,
}

@Immutable
data class DofBokehLayerConfig(
    val motion: BokehMotion,
    val farCount: Int = 24,
    val farRadiusDp: Float = 1.5f,
    val farAlpha: Float = 0.46f,
    val midCount: Int = 16,
    val midRadiusDp: Float = 3.5f,
    val midAlpha: Float = 0.32f,
    val nearCount: Int = 4,
    val nearMinRadiusDp: Float = 20f,
    val nearMaxRadiusDp: Float = 28f,
    val nearAlpha: Float = 0.14f,
    val primaryRgb: Int = 0xFFFFFF,
    val secondaryRgb: Int = 0xBAE6FD,
    val tertiaryRgb: Int = 0xE2E8F0,
    val speedNormPerSec: Float = 0.07f,
    val swayAmpNorm: Float = 0.032f,
    val yMinNorm: Float = 0.0f,
    val yMaxNorm: Float = 1.0f,
    val edgeBiasOnly: Boolean = false,
    val stretchY: Float = 1.0f,
    val twinkleMinAlpha: Float = 0.15f,
    val twinkleMaxAlpha: Float = 0.65f,
    val microDensityCount: Int = 180,
)

// ----------------------------------------------------------------------------
// 3. VeilCausticsEngine configuration
// ----------------------------------------------------------------------------

@Immutable
enum class VeilMode {
    /** Volumetric fluted emerald/cyan/violet northern lights curtain across upper sky (Aurora). */
    AURORA_CURTAIN,
    /** Slow majestic deep-cobalt & teal ocean silk wave veil breathing on a 6..8s cycle (Ocean). */
    OCEAN_SILK_VEIL,
    /** Fine low-lying horizontal mist / top icy wind mist / rising breath mist (Morning Mist / Blizzard / Winter). */
    MIST_DRIFT,
    /** Multi-layer heavy storm clouds, charcoal-slate thunderclouds, cirrus wisps, or indigo nebula. */
    CLOUD_STRATA,
    /** Top-down refracted underwater caustic light ripples (Deep Sea). */
    UNDERWATER_CAUSTICS,
    /** Ultra-fine silver elliptical concentric ripples expanding across dark water (Lake Ripple). */
    CONCENTRIC_RIPPLES,
    /** Soft violet/lavender vertical light drapes hanging from the very top edge (Wisteria). */
    VERTICAL_DRAPES,
    /** Delicate atmospheric refractive shimmer / heat haze waves (Summer / Desert). */
    HEAT_SHIMMER,
    /** Softly defocused vertical emerald-shadow bamboo silhouettes along far left/right edges (Bamboo Grove). */
    BAMBOO_EDGE_SILHOUETTE,
    /** Atmospheric multi-stop horizon twilight/pre-dawn gradient veil (Dawn / Sunset). */
    HORIZON_GRADIENT,
    /** Deep dark edge vignette framing for total eclipse contrast (Blood Moon). */
    EDGE_VIGNETTE,
    /** Ultra-transparent pastel spectral optical light leak drifting slowly diagonally (Rainbow Prism). */
    PRISM_LIGHT_LEAK,
    /** Silky ultra-thin steam wisps curling slowly upward from the bottom edge (Lo-Fi Cafe). */
    STEAM_WISPS,
}

@Immutable
data class VeilCausticsLayerConfig(
    val mode: VeilMode,
    val layerCount: Int = 3,
    val primaryRgb: Int = 0x38BDF8,
    val secondaryRgb: Int = 0x818CF8,
    val tertiaryRgb: Int = 0xE2E8F0,
    val peakAlpha: Float = 0.34f,
    val speed: Float = 0.25f,
    val cycleSec: Float = 7.0f,
    val yStartNorm: Float = 0.0f,
    val yEndNorm: Float = 0.55f,
    val edgeOnly: Boolean = false,
    val topDawnGlowRgb: Int = 0,
    val topDawnGlowAlpha: Float = 0f,
)

// ----------------------------------------------------------------------------
// 4. TumbleSilhouetteEngine configuration (Abstract 3D horizontal-width flip)
// ----------------------------------------------------------------------------

@Immutable
enum class TumbleShape {
    /** Translucent pale pink-white curved sakura petal silhouette (Cherry Blossom). */
    SAKURA_PETAL,
    /** Heavy slow deep-crimson petal with subtle ruby rim-light (Crimson Rose). */
    CRIMSON_PETAL,
    /** Abstract curved-plane autumn leaf in amber/orange/bronze — zero jagged clipart (Autumn). */
    AUTUMN_CURVED_LEAF,
    /** Sleek elongated emerald-silver bamboo blade silhouette (Bamboo Grove). */
    BAMBOO_BLADE,
    /** Delicate tiny lavender-violet petal detaching from top vertical drapes (Wisteria). */
    WISTERIA_PETAL,
    /** Abstract luminous translucent light-ribbon wing silhouette. */
    LIGHT_WING,
}

@Immutable
data class TumbleSilhouetteLayerConfig(
    val shape: TumbleShape,
    val count: Int = 22,
    val foregroundOutOfFocusCount: Int = 2,
    val minSizeDp: Float = 6.5f,
    val maxSizeDp: Float = 13.5f,
    val foregroundSizeDp: Float = 26f,
    val alphaMin: Float = 0.24f,
    val alphaMax: Float = 0.44f,
    val foregroundAlpha: Float = 0.16f,
    val primaryRgb: Int = 0xFFE4EC,
    val secondaryRgb: Int = 0xFBCFE8,
    val tertiaryRgb: Int = 0xFFFFFF,
    val rimLightRgb: Int = 0,
    val rimLightAlpha: Float = 0f,
    val fallSpeedNorm: Float = 0.085f,
    val driftXNorm: Float = 0.055f,
    val flipSpeedMul: Float = 1.0f,
    val ySpawnMaxNorm: Float = 0.25f,
)

// ----------------------------------------------------------------------------
// 5. FlareHaloEngine configuration (Cinema lens flares, rays, halos, reflections)
// ----------------------------------------------------------------------------

@Immutable
enum class FlareMode {
    /** Diagonal volumetric God Rays (Forest komorebi, Sunflowers beams, Golden Hour). */
    GOD_RAYS_DIAGONAL,
    /** Irregular 5..8s deep-cloud sheet lightning flash + cooling afterglow (Storm, ZERO zigzags!). */
    SHEET_LIGHTNING,
    /** Horizontal diamond micro-glints sparkling along the horizon band (Sun Glint). */
    SUN_GLINT_HORIZON,
    /** Silver-white shimmering vertical moon-path water reflection column (Midnight Sea). */
    MOON_PATH_COLUMN,
    /** Ultra-fine geometric elliptical orbital arc revolving around album art center (Cosmos). */
    ORBITAL_ARC,
    /** Soft volumetric rim glow / directional top-corner sunlight / velvet backlight. */
    RIM_GLOW_BACKLIGHT,
    /** Horizontal Leica anamorphic cinema lens flare streak + crisp core. */
    ANAMORPHIC_FLARE,
    /** Lunar / total eclipse luminous ring halo. */
    LUNAR_RING_HALO,
    /** 45-degree specular vinyl groove reflection sheen. */
    VINYL_GROOVE_SHEEN,
    /** Single warm bottom-center candle flame light with irregular organic flicker (Candlelight). */
    CANDLE_ORGANIC_FLICKER,
    /** Fleeting crisp 4-point cross diamond glints flashing like cut gemstones (Golden Glow). */
    DIAMOND_GLINTS,
    /** Sharp diagonal refracted white caustic shards with subtle cyan/magenta chromatic aberration (Crystal Prism). */
    CAUSTIC_SHARDS,
}

@Immutable
data class FlareHaloLayerConfig(
    val mode: FlareMode,
    val primaryRgb: Int = 0xFEF9C3,
    val secondaryRgb: Int = 0xF59E0B,
    val peakAlpha: Float = 0.38f,
    val anchorXNorm: Float = 0.50f,
    val anchorYNorm: Float = 0.20f,
    val rayCount: Int = 4,
    val angleDeg: Float = 28f,
    val speed: Float = 0.35f,
    val periodMinSec: Float = 5.0f,
    val periodMaxSec: Float = 8.0f,
    val radiusFraction: Float = 0.42f,
)

// ----------------------------------------------------------------------------
// 6. AnalogTextureEngine configuration (35mm film, frost edge, wet glass)
// ----------------------------------------------------------------------------

@Immutable
enum class AnalogMode {
    /** Crystalline ice frost lattice + cold glint strictly clinging to the 4 screen corners (Winter). */
    FROST_EDGE_CORNERS,
    /** Defocused wet-glass droplet trails gliding down left/right edges (City Rain / Heartbreak). */
    GLASS_DROPLET_TRAILS,
    /** 35mm fine vertical scratches, micro dust specks, warm amber light leak, and enhanced film grain. */
    FILM_35MM_SCRATCH_LEAK,
    /** Subtle pulsing scanlines & dot-matrix telemetry shimmer (Cyber Synth). */
    CYBER_SCANLINE_MATRIX,
}

@Immutable
data class AnalogTextureLayerConfig(
    val mode: AnalogMode,
    val primaryRgb: Int = 0xE0F2FE,
    val secondaryRgb: Int = 0xBAE6FD,
    val peakAlpha: Float = 0.36f,
    val densityCount: Int = 18,
    val speed: Float = 0.45f,
)

// ----------------------------------------------------------------------------
// Master Immutable Recipe
// ----------------------------------------------------------------------------

/**
 * Data-driven Leica Cinema Optical VFX recipe combining any subset of the 6 shared optical engines.
 *
 * Annotated `@Immutable` for zero-recomposition Compose stability (`$stable == 0`).
 */
@Immutable
data class MoodVfxRecipe(
    val id: String,
    val peakAlpha: Float = 0.46f,
    val spatialMaskStrength: Float = 0.45f,
    val paletteTintBlend: Float = 0.0f,
    val streak: StreakLayerConfig? = null,
    val secondaryStreak: StreakLayerConfig? = null,
    val bokeh: DofBokehLayerConfig? = null,
    val secondaryBokeh: DofBokehLayerConfig? = null,
    val veil: VeilCausticsLayerConfig? = null,
    val secondaryVeil: VeilCausticsLayerConfig? = null,
    val tumble: TumbleSilhouetteLayerConfig? = null,
    val flare: FlareHaloLayerConfig? = null,
    val secondaryFlare: FlareHaloLayerConfig? = null,
    val analog: AnalogTextureLayerConfig? = null,
) {
    /** Total number of active optical engine layers composed by this recipe (all 60 moods >= 2). */
    val activeLayerCount: Int
        get() = (if (streak != null) 1 else 0) +
            (if (secondaryStreak != null) 1 else 0) +
            (if (bokeh != null) 1 else 0) +
            (if (secondaryBokeh != null) 1 else 0) +
            (if (veil != null) 1 else 0) +
            (if (secondaryVeil != null) 1 else 0) +
            (if (tumble != null) 1 else 0) +
            (if (flare != null) 1 else 0) +
            (if (secondaryFlare != null) 1 else 0) +
            (if (analog != null) 1 else 0)
}
