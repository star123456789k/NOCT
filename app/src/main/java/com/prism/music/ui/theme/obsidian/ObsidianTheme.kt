package com.prism.music.ui.theme.obsidian

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Independent OLED-safe color palette for the Cinematic Obsidian & Smoked Optical Glass system.
 *
 * Pure black (#000000) is strictly avoided on all UI surfaces to prevent OLED black-smearing and
 * crush. Material 3 `tonalElevation` overlays are never applied to Obsidian surfaces.
 */
@Immutable
data class ObsidianColors(
    /** Level 0: Primary OLED-safe canvas ground (#09090B). */
    val canvas: Color = Color(0xFF09090B),
    /** Level 1: Static containers and grouped cards (#141417). */
    val surface1: Color = Color(0xFF141417),
    /** Level 2: Clickable buttons, unselected chips, and search bars (#1E1E24). */
    val surface2: Color = Color(0xFF1E1E24),
    /** Level 2 subtle vertical gradient top stop (#23232A). */
    val surface2Top: Color = Color(0xFF23232A),
    /** Level 2 subtle vertical gradient bottom stop (#1B1B20). */
    val surface2Bottom: Color = Color(0xFF1B1B20),
    /** Level 3: Pressed, hovered, or elevated top popover state (#282830). */
    val surface3: Color = Color(0xFF282830),
    /** High-Contrast Anchor fill: 1 key focal CTA per screen (#FFFFFF). */
    val anchorFill: Color = Color(0xFFFFFFFF),
    /** High-Contrast Anchor ink: pure black text/icon over #FFFFFF anchor (#000000). */
    val anchorContent: Color = Color(0xFF000000),
    /** Anodized Smoked Obsidian top fill (#1E1E24 @ 94%). */
    val smokedGlassTop: Color = Color(0xFF1E1E24).copy(alpha = 0.94f),
    /** Anodized Smoked Obsidian bottom fill (#111115 @ 96%). */
    val smokedGlassBottom: Color = Color(0xFF111115).copy(alpha = 0.96f),
    /** Anodized Smoked Obsidian drop shadow color (#000000 @ 65%). */
    val smokedGlassShadow: Color = Color(0xFF000000).copy(alpha = 0.65f),
    /** Strict luminance tier 1: Primary ink (100% #FFFFFF). */
    val textPrimary: Color = Color(0xFFFFFFFF),
    /** Strict luminance tier 2: Secondary silver ink (~70% luminance). */
    val textSecondary: Color = Color(0xFFB3B3BC),
    /** Strict luminance tier 3: Tertiary quiet gray ink (~48% luminance). */
    val textTertiary: Color = Color(0xFF7A7A85),
    /** Dynamic accent derived from the current track's [ObsidianMoodPalette]. */
    val accent: Color = ObsidianMoodPalette.TitaniumMoonlight.accent,
    /** Hairline divider tone for subtle internal separation. */
    val divider: Color = Color.White.copy(alpha = 0.08f),
    /** Semantic error highlight. */
    val error: Color = Color(0xFFFF6B7A),
) {
    val surfaceLevel3: Color get() = surface3

    companion object {
        /** Level 0: OLED-safe canvas ground (#09090B). */
        val Canvas: Color = Color(0xFF09090B)
        val SurfaceLevel0: Color = Canvas

        /** Level 1: Static containers and grouped cards (#141417). */
        val SurfaceLevel1: Color = Color(0xFF141417)

        /** Level 2: Clickable buttons, unselected chips, and search bars (#1E1E24). */
        val SurfaceLevel2: Color = Color(0xFF1E1E24)

        /** Level 3: Pressed, hovered, or top popover state (#282830). */
        val SurfaceLevel3: Color = Color(0xFF282830)

        /** High-Contrast Anchor fill (#FFFFFF) + pure black ink (#000000). */
        val AnchorFill: Color = Color(0xFFFFFFFF)
        val AnchorInk: Color = Color(0xFF000000)

        /** 3-tier luminance ink tokens. */
        val TextPrimary: Color = Color(0xFFFFFFFF)
        val TextSecondary: Color = Color(0xFFB3B3BC)
        val TextTertiary: Color = Color(0xFF7A7A85)

        /** Top-Only Specular vertical gradient stroke stops. */
        val StrokeLevel1Top: Color = Color.White.copy(alpha = 0.09f)
        val StrokeLevel1Mid: Color = Color.White.copy(alpha = 0.02f)
        val StrokeLevel1Bottom: Color = Color.Transparent
        val StrokeLevel2Top: Color = Color.White.copy(alpha = 0.16f)
        val StrokeLevel2Mid: Color = Color.White.copy(alpha = 0.03f)
        val StrokeLevel2Bottom: Color = Color.Transparent
        val StrokeFloatingTop: Color = Color.White.copy(alpha = 0.22f)
        val StrokeFloatingMid: Color = Color.White.copy(alpha = 0.05f)
        val StrokeFloatingBottom: Color = Color.White.copy(alpha = 0.02f)
        val StrokeSmokedTop: Color = Color.White.copy(alpha = 0.18f)
        val StrokeSmokedBottom: Color = Color.White.copy(alpha = 0.02f)
    }
}

/**
 * Independent typography scale for [ObsidianTheme].
 *
 * Every [TextStyle] enforces `PlatformTextStyle(includeFontPadding = false)` for exact vertical
 * optical alignment, and numeric tokens enable tabular figures (`tnum`) to prevent jitter.
 */
@Immutable
data class ObsidianTypography(
    val displayLarge: TextStyle,
    val displayMedium: TextStyle,
    val headlineLarge: TextStyle,
    val headlineMedium: TextStyle,
    val titleLarge: TextStyle,
    val titleMedium: TextStyle,
    val titleSmall: TextStyle,
    val bodyLarge: TextStyle,
    val bodyMedium: TextStyle,
    val bodySmall: TextStyle,
    val labelLarge: TextStyle,
    val labelMedium: TextStyle,
    val labelSmall: TextStyle,
    /** Tabular-figure style for playback timestamps and scrubbers (`tnum`). */
    val timeDisplay: TextStyle,
    /** Compact tabular-figure style for track durations and inline counters (`tnum`). */
    val timeCompact: TextStyle,
    /** Large tabular-figure style for hero listening statistics (`tnum`). */
    val statHero: TextStyle,
    /** Medium tabular-figure style for numeric metric cards (`tnum`). */
    val statNumber: TextStyle,
    /** Tabular-figure badge/pill numeric label (`tnum`). */
    val labelTabular: TextStyle,
) {
    val tabularTime: TextStyle get() = timeDisplay
    val tabularStat: TextStyle get() = statNumber

    companion object {
        private val NoFontPadding = PlatformTextStyle(includeFontPadding = false)

        fun create(
            bodyFamily: FontFamily = FontFamily.Default,
            titleFamily: FontFamily = bodyFamily,
            monoFamily: FontFamily = bodyFamily,
        ): ObsidianTypography {
            fun token(
                sizeSp: Float,
                lineSp: Float,
                weight: FontWeight,
                trackingEm: Float = 0f,
                family: FontFamily = bodyFamily,
                tabular: Boolean = false,
            ): TextStyle = TextStyle(
                fontFamily = family,
                fontSize = sizeSp.sp,
                lineHeight = lineSp.sp,
                fontWeight = weight,
                letterSpacing = trackingEm.em,
                fontFeatureSettings = if (tabular) "tnum" else null,
                platformStyle = NoFontPadding,
            )

            return ObsidianTypography(
                displayLarge = token(44f, 48f, FontWeight.SemiBold, -0.025f, titleFamily),
                displayMedium = token(34f, 38f, FontWeight.SemiBold, -0.02f, titleFamily),
                headlineLarge = token(28f, 34f, FontWeight.SemiBold, -0.015f, titleFamily),
                headlineMedium = token(22f, 28f, FontWeight.Medium, -0.01f, titleFamily),
                titleLarge = token(19f, 24f, FontWeight.SemiBold, -0.008f, titleFamily),
                titleMedium = token(16f, 22f, FontWeight.Medium, -0.003f, bodyFamily),
                titleSmall = token(14f, 19f, FontWeight.Medium, 0f, bodyFamily),
                bodyLarge = token(15.5f, 22f, FontWeight.Normal, 0f, bodyFamily),
                bodyMedium = token(14f, 20f, FontWeight.Normal, 0f, bodyFamily),
                bodySmall = token(12.5f, 17f, FontWeight.Normal, 0.004f, bodyFamily),
                labelLarge = token(14f, 18f, FontWeight.SemiBold, 0.01f, bodyFamily),
                labelMedium = token(12.5f, 16f, FontWeight.Medium, 0.018f, bodyFamily),
                labelSmall = token(11f, 14f, FontWeight.Medium, 0.04f, bodyFamily),
                timeDisplay = token(13f, 16f, FontWeight.Medium, 0.01f, monoFamily, tabular = true),
                timeCompact = token(11.5f, 14f, FontWeight.Medium, 0.015f, monoFamily, tabular = true),
                statHero = token(40f, 44f, FontWeight.SemiBold, -0.02f, titleFamily, tabular = true),
                statNumber = token(20f, 24f, FontWeight.SemiBold, -0.01f, titleFamily, tabular = true),
                labelTabular = token(12f, 15f, FontWeight.SemiBold, 0.02f, bodyFamily, tabular = true),
            )
        }
    }
}

/**
 * Computes optically concentric inner corner radius from an outer container radius and padding.
 */
fun concentricRadius(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(4.dp)

/**
 * Convenience [RoundedCornerShape] built from [concentricRadius].
 */
fun concentricShape(outer: Dp, padding: Dp): RoundedCornerShape =
    RoundedCornerShape(concentricRadius(outer, padding))

/**
 * Shape tokens for the Obsidian design system.
 */
@Immutable
data class ObsidianShapes(
    val cardRadius: Dp = 22.dp,
    val floatingBarRadius: Dp = 26.dp,
    val sheetRadius: Dp = 28.dp,
    val buttonRadius: Dp = 14.dp,
    val fieldRadius: Dp = 16.dp,
    val chipRadius: Dp = 999.dp,
    val card: RoundedCornerShape = RoundedCornerShape(22.dp),
    val floatingBar: RoundedCornerShape = RoundedCornerShape(26.dp),
    val sheet: RoundedCornerShape = RoundedCornerShape(28.dp),
    val button: RoundedCornerShape = RoundedCornerShape(14.dp),
    val field: RoundedCornerShape = RoundedCornerShape(16.dp),
    val pill: RoundedCornerShape = RoundedCornerShape(999.dp),
) {
    fun innerOf(outer: Dp, padding: Dp): RoundedCornerShape = concentricShape(outer, padding)
}

val LocalObsidianColors = staticCompositionLocalOf { ObsidianColors() }
val LocalObsidianTypography = staticCompositionLocalOf { ObsidianTypography.create() }
val LocalObsidianShapes = staticCompositionLocalOf { ObsidianShapes() }
val LocalObsidianMoodPalette = staticCompositionLocalOf { ObsidianMoodPalette.TitaniumMoonlight }

/**
 * Entry point to read the active [ObsidianTheme] tokens without any Material 3 coupling.
 */
object ObsidianTheme {
    val colors: ObsidianColors
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianColors.current

    val typography: ObsidianTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianTypography.current

    val shapes: ObsidianShapes
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianShapes.current

    val mood: ObsidianMoodPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalObsidianMoodPalette.current
}

/**
 * Provides the independent Cinematic Obsidian & Smoked Optical Glass design system tokens.
 */
@Composable
fun ObsidianTheme(
    moodPalette: ObsidianMoodPalette = ObsidianMoodPalette.TitaniumMoonlight,
    bodyFontFamily: FontFamily = FontFamily.Default,
    titleFontFamily: FontFamily = bodyFontFamily,
    monoFontFamily: FontFamily = bodyFontFamily,
    shapes: ObsidianShapes = ObsidianShapes(),
    content: @Composable () -> Unit,
) {
    val animatedMood = rememberAnimatedObsidianMoodPalette(moodPalette)
    val colors = remember(animatedMood.accent) {
        ObsidianColors(accent = animatedMood.accent)
    }
    val typography = remember(bodyFontFamily, titleFontFamily, monoFontFamily) {
        ObsidianTypography.create(
            bodyFamily = bodyFontFamily,
            titleFamily = titleFontFamily,
            monoFamily = monoFontFamily,
        )
    }

    CompositionLocalProvider(
        LocalObsidianColors provides colors,
        LocalObsidianTypography provides typography,
        LocalObsidianShapes provides shapes,
        LocalObsidianMoodPalette provides animatedMood,
        LocalContentColor provides colors.textPrimary,
        content = content,
    )
}
