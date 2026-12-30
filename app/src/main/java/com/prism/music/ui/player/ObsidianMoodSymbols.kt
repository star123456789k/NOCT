package com.prism.music.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.prism.music.custom.MoodEffectTheme
import com.prism.music.ui.theme.PrismIcons

/**
 * Monochrome minimal vector symbols (`1.8.dp` rounded stroke) for the `[화면 · 효과]` sheet.
 * Replaces all system emojis across the 60 [MoodEffectTheme] chips and status rows so the
 * sheet keeps a consistent architectural silver/white optical aesthetic.
 */
internal object ObsidianMoodSymbols {

    private fun symbol(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = "ObsidianMood.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = PrismIcons.OBSIDIAN_ICON_STROKE_DP,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        ).build()

    /** 4-point optical sparkle for Auto Match ("자동 매칭"). */
    val AutoSparkle: ImageVector = symbol("AutoSparkle") {
        moveTo(12f, 3f)
        lineTo(13.8f, 10.2f)
        lineTo(21f, 12f)
        lineTo(13.8f, 13.8f)
        lineTo(12f, 21f)
        lineTo(10.2f, 13.8f)
        lineTo(3f, 12f)
        lineTo(10.2f, 10.2f)
        close()
    }

    /** Concentric optical ring for Accent Color Effect ("강조 색상 이펙트"). */
    val AccentRing: ImageVector = symbol("AccentRing") {
        moveTo(12f, 4f)
        arcTo(8f, 8f, 0f, true, true, 11.99f, 4f)
        moveTo(12f, 8.5f)
        arcTo(3.5f, 3.5f, 0f, true, true, 11.99f, 8.5f)
    }

    /** Teardrop / rain glyph. */
    val RainDrop: ImageVector = symbol("RainDrop") {
        moveTo(12f, 3.2f)
        curveTo(12f, 3.2f, 6.2f, 10.4f, 6.2f, 14.5f)
        arcTo(5.8f, 5.8f, 0f, true, false, 17.8f, 14.5f)
        curveTo(17.8f, 10.4f, 12f, 3.2f, 12f, 3.2f)
        close()
    }

    /** 6-axis geometric crystal snowflake. */
    val SnowFlake: ImageVector = symbol("SnowFlake") {
        moveTo(12f, 3f); lineTo(12f, 21f)
        moveTo(4.2f, 7.5f); lineTo(19.8f, 16.5f)
        moveTo(19.8f, 7.5f); lineTo(4.2f, 16.5f)
        moveTo(9.8f, 5.2f); lineTo(12f, 7.4f); lineTo(14.2f, 5.2f)
        moveTo(9.8f, 18.8f); lineTo(12f, 16.6f); lineTo(14.2f, 18.8f)
    }

    /** Starfield / aurora constellation. */
    val NightStars: ImageVector = symbol("NightStars") {
        moveTo(10f, 4f); lineTo(11.3f, 8.7f); lineTo(16f, 10f); lineTo(11.3f, 11.3f); lineTo(10f, 16f); lineTo(8.7f, 11.3f); lineTo(4f, 10f); lineTo(8.7f, 8.7f); close()
        moveTo(18f, 14f); lineTo(18f, 20f)
        moveTo(15f, 17f); lineTo(21f, 17f)
    }

    /** Minimal botanical petal / blossom. */
    val Blossom: ImageVector = symbol("Blossom") {
        moveTo(12f, 12f); curveTo(9f, 9f, 9f, 4.5f, 12f, 4f); curveTo(15f, 4.5f, 15f, 9f, 12f, 12f)
        moveTo(12f, 12f); curveTo(15f, 9f, 19.5f, 9f, 20f, 12f); curveTo(19.5f, 15f, 15f, 15f, 12f, 12f)
        moveTo(12f, 12f); curveTo(15f, 15f, 15f, 19.5f, 12f, 20f); curveTo(9f, 19.5f, 9f, 15f, 12f, 12f)
        moveTo(12f, 12f); curveTo(9f, 15f, 4.5f, 15f, 4f, 12f); curveTo(4.5f, 9f, 9f, 9f, 12f, 12f)
    }

    /** Dual sine wave for ocean, ripples, and underwater themes. */
    val OceanWave: ImageVector = symbol("OceanWave") {
        moveTo(3f, 9.5f); curveTo(5.5f, 7f, 8.5f, 7f, 11f, 9.5f); curveTo(13.5f, 12f, 16.5f, 12f, 21f, 9.5f)
        moveTo(3f, 15.5f); curveTo(5.5f, 13f, 8.5f, 13f, 11f, 15.5f); curveTo(13.5f, 18f, 16.5f, 18f, 21f, 15.5f)
    }

    /** Botanical leaf & stem for forest, spring, autumn, bamboo. */
    val LeafWind: ImageVector = symbol("LeafWind") {
        moveTo(5f, 19f); curveTo(5.5f, 10.5f, 11f, 5.5f, 19.5f, 4.5f)
        curveTo(18.5f, 13f, 13.5f, 18.5f, 5f, 19f)
        moveTo(5f, 19f); lineTo(13.5f, 10.5f)
    }

    /** Minimal sun & horizon rays for summer, sunset, dawn, golden hour. */
    val SunRays: ImageVector = symbol("SunRays") {
        moveTo(12f, 8f); arcTo(4f, 4f, 0f, true, true, 11.99f, 8f)
        moveTo(12f, 3f); lineTo(12f, 5f)
        moveTo(12f, 19f); lineTo(12f, 21f)
        moveTo(3f, 12f); lineTo(5f, 12f)
        moveTo(19f, 12f); lineTo(21f, 12f)
        moveTo(5.6f, 5.6f); lineTo(7.1f, 7.1f)
        moveTo(16.9f, 16.9f); lineTo(18.4f, 18.4f)
        moveTo(18.4f, 5.6f); lineTo(16.9f, 7.1f)
        moveTo(7.1f, 16.9f); lineTo(5.6f, 18.4f)
    }

    /** Outlined minimal heart for love. */
    val HeartOutline: ImageVector = symbol("HeartOutline") {
        moveTo(12f, 20f)
        curveTo(12f, 20f, 4.5f, 14.8f, 4.5f, 9.4f)
        curveTo(4.5f, 6.7f, 6.6f, 4.8f, 9.1f, 4.8f)
        curveTo(10.6f, 4.8f, 11.5f, 5.6f, 12f, 6.6f)
        curveTo(12.5f, 5.6f, 13.4f, 4.8f, 14.9f, 4.8f)
        curveTo(17.4f, 4.8f, 19.5f, 6.7f, 19.5f, 9.4f)
        curveTo(19.5f, 14.8f, 12f, 20f, 12f, 20f)
        close()
    }

    /** Minimal flame / lantern warmth. */
    val FlameMinimal: ImageVector = symbol("FlameMinimal") {
        moveTo(12.5f, 3.5f)
        curveTo(16f, 7.2f, 18f, 10.6f, 18f, 14f)
        arcTo(6f, 6f, 0f, true, true, 6f, 14f)
        curveTo(6f, 11.2f, 7.6f, 8.6f, 9.5f, 7f)
        curveTo(9.4f, 9.4f, 10.4f, 10.8f, 11.8f, 11.2f)
        curveTo(11.3f, 8.8f, 11.7f, 6f, 12.5f, 3.5f)
        close()
    }

    /** Radiating burst for fireworks, meteors, fireflies, magic, sparks. */
    val SparkBurst: ImageVector = symbol("SparkBurst") {
        moveTo(12f, 3.5f); lineTo(12f, 8f)
        moveTo(12f, 16f); lineTo(12f, 20.5f)
        moveTo(3.5f, 12f); lineTo(8f, 12f)
        moveTo(16f, 12f); lineTo(20.5f, 12f)
        moveTo(6f, 6f); lineTo(9f, 9f)
        moveTo(15f, 15f); lineTo(18f, 18f)
        moveTo(18f, 6f); lineTo(15f, 9f)
        moveTo(9f, 15f); lineTo(6f, 18f)
    }

    /** Architectural skyline / grid for neon city, cyber, midnight drive. */
    val CityGrid: ImageVector = symbol("CityGrid") {
        moveTo(4f, 20f); lineTo(4f, 10f); lineTo(10f, 10f); lineTo(10f, 20f)
        moveTo(10f, 20f); lineTo(10f, 5f); lineTo(16f, 5f); lineTo(16f, 20f)
        moveTo(16f, 20f); lineTo(16f, 12f); lineTo(20f, 12f); lineTo(20f, 20f)
        moveTo(3f, 20f); lineTo(21f, 20f)
    }

    /** Soft cloud contour for dreamy, sky, mist, pastel clouds. */
    val CloudDrift: ImageVector = symbol("CloudDrift") {
        moveTo(7.5f, 18f)
        lineTo(17.2f, 18f)
        arcTo(3.8f, 3.8f, 0f, false, false, 17.5f, 10.4f)
        arcTo(5.5f, 5.5f, 0f, false, false, 6.8f, 9.2f)
        arcTo(4.2f, 4.2f, 0f, false, false, 7.5f, 18f)
        close()
    }

    /** Minimal lightning bolt for storm & thunderclouds. */
    val LightningBolt: ImageVector = symbol("LightningBolt") {
        moveTo(13.5f, 3f); lineTo(6.5f, 13f); lineTo(12f, 13f); lineTo(10.5f, 21f); lineTo(17.5f, 11f); lineTo(12f, 11f); close()
    }

    /** Ringed planet / orbital sphere for cosmos. */
    val OrbitPlanet: ImageVector = symbol("OrbitPlanet") {
        moveTo(12f, 7.5f); arcTo(4.5f, 4.5f, 0f, true, true, 11.99f, 7.5f)
        moveTo(3.5f, 14.5f); curveTo(6.5f, 17.5f, 17.5f, 10.5f, 20.5f, 9.5f)
    }

    /** Crescent moon for moonlight & blood moon. */
    val CrescentMoon: ImageVector = symbol("CrescentMoon") {
        moveTo(18.5f, 14.8f)
        arcTo(7.2f, 7.2f, 0f, true, true, 9.2f, 5.5f)
        arcTo(5.8f, 5.8f, 0f, false, false, 18.5f, 14.8f)
        close()
    }

    /** Analog vinyl record for vinyl lounge, nostalgia, club. */
    val VinylDisc: ImageVector = symbol("VinylDisc") {
        moveTo(12f, 3.5f); arcTo(8.5f, 8.5f, 0f, true, true, 11.99f, 3.5f)
        moveTo(12f, 9.5f); arcTo(2.5f, 2.5f, 0f, true, true, 11.99f, 9.5f)
    }

    /** Faceted crystal prism for crystal, rainbow, gold, sun glint. */
    val PrismDiamond: ImageVector = symbol("PrismDiamond") {
        moveTo(12f, 3.5f); lineTo(19.5f, 12f); lineTo(12f, 20.5f); lineTo(4.5f, 12f); close()
        moveTo(12f, 3.5f); lineTo(12f, 20.5f)
    }

    /** Glide vector for butterfly & paper plane. */
    val PaperGlide: ImageVector = symbol("PaperGlide") {
        moveTo(20.5f, 4.5f); lineTo(3.5f, 11.5f); lineTo(10.5f, 13.8f); lineTo(12.8f, 20.5f); close()
        moveTo(20.5f, 4.5f); lineTo(10.5f, 13.8f)
    }

    /** Warm cup / lounge glass silhouette for cafe & jazz lounge. */
    val LoungeCup: ImageVector = symbol("LoungeCup") {
        moveTo(5f, 9f); lineTo(16f, 9f); lineTo(16f, 14.5f)
        arcTo(5.5f, 5.5f, 0f, false, true, 5f, 14.5f); close()
        moveTo(16f, 10.5f); lineTo(18.2f, 10.5f); arcTo(2.2f, 2.2f, 0f, false, true, 18.2f, 14.9f); lineTo(16f, 14.9f)
        moveTo(5f, 20f); lineTo(17f, 20f)
    }

    /** Exhaustive monochrome vector icon mapper covering all 60 [MoodEffectTheme] entries. */
    fun of(theme: MoodEffectTheme): ImageVector = when (theme) {
        MoodEffectTheme.RAIN,
        MoodEffectTheme.CITY_RAIN,
        MoodEffectTheme.BREAKUP,
        -> RainDrop

        MoodEffectTheme.SNOW,
        MoodEffectTheme.WINTER,
        MoodEffectTheme.BLIZZARD,
        MoodEffectTheme.SNOWY_NIGHT,
        -> SnowFlake

        MoodEffectTheme.NIGHT_SKY,
        MoodEffectTheme.AURORA,
        MoodEffectTheme.COSMIC_DUST,
        -> NightStars

        MoodEffectTheme.CHERRY_BLOSSOM,
        MoodEffectTheme.ROSE,
        MoodEffectTheme.SUNFLOWER,
        MoodEffectTheme.DANDELION,
        MoodEffectTheme.WISTERIA,
        -> Blossom

        MoodEffectTheme.OCEAN,
        MoodEffectTheme.WATER_RIPPLE,
        MoodEffectTheme.UNDERWATER,
        MoodEffectTheme.MIDNIGHT_OCEAN,
        -> OceanWave

        MoodEffectTheme.SPRING,
        MoodEffectTheme.AUTUMN,
        MoodEffectTheme.FOREST,
        MoodEffectTheme.BAMBOO_WIND,
        -> LeafWind

        MoodEffectTheme.SUMMER,
        MoodEffectTheme.SUNSET,
        MoodEffectTheme.DAWN,
        MoodEffectTheme.GOLDEN_HOUR,
        MoodEffectTheme.DESERT,
        -> SunRays

        MoodEffectTheme.LOVE -> HeartOutline

        MoodEffectTheme.FIRE,
        MoodEffectTheme.LANTERN,
        MoodEffectTheme.CANDLELIGHT,
        -> FlameMinimal

        MoodEffectTheme.FIREFLY,
        MoodEffectTheme.FIREWORKS,
        MoodEffectTheme.ANIME_MAGIC,
        MoodEffectTheme.METEOR_SHOWER,
        MoodEffectTheme.FIRE_SPARKS,
        -> SparkBurst

        MoodEffectTheme.NEON_CITY,
        MoodEffectTheme.CYBER,
        MoodEffectTheme.MIDNIGHT_DRIVE,
        -> CityGrid

        MoodEffectTheme.DREAM,
        MoodEffectTheme.CLOUD_SKY,
        MoodEffectTheme.MIST_FOG,
        MoodEffectTheme.PASTEL_CLOUDS,
        -> CloudDrift

        MoodEffectTheme.STORM,
        MoodEffectTheme.THUNDER_CLOUD,
        -> LightningBolt

        MoodEffectTheme.SPACE -> OrbitPlanet

        MoodEffectTheme.MOONLIGHT,
        MoodEffectTheme.BLOOD_MOON,
        -> CrescentMoon

        MoodEffectTheme.NOSTALGIA,
        MoodEffectTheme.CLUB,
        MoodEffectTheme.VINYL_LOUNGE,
        -> VinylDisc

        MoodEffectTheme.GOLD_LUXURY,
        MoodEffectTheme.RAINBOW,
        MoodEffectTheme.CRYSTAL_PRISM,
        MoodEffectTheme.SUN_GLINT,
        -> PrismDiamond

        MoodEffectTheme.BUTTERFLY,
        MoodEffectTheme.PAPER_PLANE,
        -> PaperGlide

        MoodEffectTheme.COFFEE_CAFE,
        MoodEffectTheme.CHERRY_WINE,
        -> LoungeCup
    }

    /** Minimal crossed circle for Off ("없음"). */
    val AtmosphereOff: ImageVector = symbol("AtmosphereOff") {
        moveTo(12f, 4f); arcTo(8f, 8f, 0f, true, true, 11.99f, 4f)
        moveTo(6.4f, 17.6f); lineTo(17.6f, 6.4f)
    }

    /** Soft vertical-ribbon silk veil for Silk Veil ("실크 광막"). */
    val SilkAurora: ImageVector = symbol("SilkAurora") {
        moveTo(4.5f, 17.5f)
        curveTo(7.5f, 11f, 9.5f, 11f, 12f, 15.5f)
        curveTo(14.5f, 11f, 16.5f, 7f, 19.5f, 6.5f)
        moveTo(4.5f, 11.5f)
        curveTo(7.5f, 6.5f, 10.5f, 6.5f, 13.5f, 10.5f)
    }

    /** Minimal 35mm analog film frame for Analog Film ("아날로그 필름"). */
    val FilmFrame: ImageVector = symbol("FilmFrame") {
        moveTo(4.5f, 5.5f); lineTo(19.5f, 5.5f); lineTo(19.5f, 18.5f); lineTo(4.5f, 18.5f); close()
        moveTo(8f, 5.5f); lineTo(8f, 18.5f)
        moveTo(16f, 5.5f); lineTo(16f, 18.5f)
        moveTo(4.5f, 9.8f); lineTo(8f, 9.8f)
        moveTo(4.5f, 14.2f); lineTo(8f, 14.2f)
        moveTo(16f, 9.8f); lineTo(19.5f, 9.8f)
        moveTo(16f, 14.2f); lineTo(19.5f, 14.2f)
    }

    /** Horizontal anamorphic cinema lens flare streak for Optical Shimmer ("아나모픽 광택"). */
    val AnamorphicFlare: ImageVector = symbol("AnamorphicFlare") {
        moveTo(3f, 12f); lineTo(21f, 12f)
        moveTo(12f, 6f); lineTo(12f, 18f)
        moveTo(8.5f, 8.5f); lineTo(15.5f, 15.5f)
        moveTo(15.5f, 8.5f); lineTo(8.5f, 15.5f)
    }

    /** Monochrome symbol mapper for NOCT v2.1 6 curated optical atmosphere engines + OFF (7 entries). */
    fun of(atmosphere: com.prism.music.custom.PlayerAtmosphereEffect): ImageVector = when (atmosphere) {
        com.prism.music.custom.PlayerAtmosphereEffect.OFF -> AtmosphereOff
        com.prism.music.custom.PlayerAtmosphereEffect.GLASS_RAIN -> RainDrop
        com.prism.music.custom.PlayerAtmosphereEffect.FINE_DUST -> NightStars
        com.prism.music.custom.PlayerAtmosphereEffect.WARM_CANDLELIGHT -> FlameMinimal
        com.prism.music.custom.PlayerAtmosphereEffect.SILK_VEIL -> SilkAurora
        com.prism.music.custom.PlayerAtmosphereEffect.ANALOG_FILM -> FilmFrame
        com.prism.music.custom.PlayerAtmosphereEffect.OPTICAL_SHIMMER -> AnamorphicFlare
    }

    /** Returns the full curated player atmosphere->symbol map (7 entries: OFF + 6 optical engines). */
    fun allAtmosphereSymbols(): Map<com.prism.music.custom.PlayerAtmosphereEffect, ImageVector> =
        com.prism.music.custom.PlayerAtmosphereEffect.entries.associateWith(::of)

    /** Returns the full theme->symbol map (used for exhaustive unit test verification). */
    fun allThemeSymbols(): Map<MoodEffectTheme, ImageVector> =
        MoodEffectTheme.entries.associateWith(::of)
}
