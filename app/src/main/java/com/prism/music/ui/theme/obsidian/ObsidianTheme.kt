package com.prism.music.ui.theme.obsidian

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.prism.music.R

/** Hard floor (sp) for `Instrument Serif` to prevent thin-stroke OLED pixel breakup. */
const val OBSIDIAN_EDITORIAL_SERIF_MIN_SP: Float = 32f

/**
 * Bundled OFL signature font families for NOCT's hybrid typography system.
 *
 * All font files are packaged locally under `res/font/` for zero-FOUT offline rendering:
 * - [PrimarySans]: `pretendard_jp.ttf` (variable weight axis) for body copy, Korean/Japanese/Latin
 *   track titles, and general UI text.
 * - [TechnicalMono]: `geist_mono.ttf` (variable weight axis) for hi-fi DAC telemetry, timestamps,
 *   chart ranks, and uppercase technical micro-labels.
 * - [EditorialSerif]: `instrument_serif.ttf` (Regular) strictly locked to `>= 32.sp` display anchors.
 */
object ObsidianFonts {
    private val primaryWeights = listOf(100, 200, 300, 400, 500, 600, 700, 800, 900)

    @OptIn(ExperimentalTextApi::class)
    val PrimarySans: FontFamily = FontFamily(
        primaryWeights.map { w ->
            Font(
                R.font.plus_jakarta_sans,
                FontWeight(w),
                FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(w)),
            )
        },
    )

    @OptIn(ExperimentalTextApi::class)
    val PrimarySansAxis: FontFamily by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        FontFamily(
            (200..700 step 20).map { w ->
                Font(
                    R.font.plus_jakarta_sans,
                    FontWeight(w),
                    FontStyle.Normal,
                    variationSettings = FontVariation.Settings(FontVariation.weight(w)),
                )
            },
        )
    }

    @OptIn(ExperimentalTextApi::class)
    val TechnicalMono: FontFamily = FontFamily(
        Font(
            R.font.geist_mono,
            FontWeight.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(400)),
        ),
        Font(
            R.font.geist_mono,
            FontWeight.Medium,
            variationSettings = FontVariation.Settings(FontVariation.weight(500)),
        ),
        Font(
            R.font.geist_mono,
            FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(600)),
        ),
        Font(
            R.font.geist_mono,
            FontWeight.Bold,
            variationSettings = FontVariation.Settings(FontVariation.weight(700)),
        ),
    )

    val EditorialSerif: FontFamily = FontFamily(
        Font(R.font.instrument_serif, FontWeight.Normal),
    )
}

/**
 * Dual spatial density tokens for NOCT v2.0:
 * - Gallery Density (`28~32.dp`): spacious editorial section rhythm (Home, Replay, Player, Settings).
 * - Instrument Density (`56~60.dp`): studio-console precision row height (Playlist, Queue, Search).
 */
object ObsidianDensity {
    val GallerySectionSpacing: Dp = 30.dp
    val InstrumentRowMinHeight: Dp = 56.dp
    val InstrumentRowHeight: Dp = 58.dp
    val InstrumentRowMaxHeight: Dp = 60.dp
    val InstrumentRowArtworkSize: Dp = 46.dp
    val InstrumentRowVerticalPadding: Dp = 5.dp
}

/**
 * Independent OLED-safe color palette for the Cinematic Obsidian & Smoked Optical Glass system.
 *
 * Pure black (#000000) is strictly avoided on all UI surfaces to prevent OLED black-smearing and
 * crush. Surface fixed Hex values (`#09090B`, `#141417`, `#1E1E24`, `#282830`) are locked.
 * General primary text uses `#EFEFF4` (94% off-white) to curb OLED halation while reserving
 * `#FFFFFF` ([PureWhite] / [AnchorFill]) exclusively for per-screen focal anchors.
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
    val anchorFill: Color = AnchorFill,
    /** High-Contrast Anchor ink: pure black text/icon over #FFFFFF anchor (#000000). */
    val anchorContent: Color = AnchorInk,
    /** Exclusive 100% pure-white focal anchor ink/fill (#FFFFFF). */
    val pureWhite: Color = PureWhite,
    /** Anodized Smoked Obsidian top fill (#1E1E24 @ 94%). */
    val smokedGlassTop: Color = Color(0xFF1E1E24).copy(alpha = 0.94f),
    /** Anodized Smoked Obsidian bottom fill (#111115 @ 96%). */
    val smokedGlassBottom: Color = Color(0xFF111115).copy(alpha = 0.96f),
    /** Anodized Smoked Obsidian drop shadow color (#000000 @ 65%). */
    val smokedGlassShadow: Color = Color(0xFF000000).copy(alpha = 0.65f),
    /** Strict luminance tier 1: General primary ink (94% off-white #EFEFF4). */
    val textPrimary: Color = TextPrimary,
    /** Strict luminance tier 2: Readable secondary metadata on L0 (#868692, 52%, WCAG AA 5.5:1+). */
    val textSecondary: Color = TextSecondary,
    /** Level 2 (#1E1E24) compensated secondary metadata (#9494A0, 58%, WCAG AA 5.0:1+). */
    val textMetaOnL2: Color = TextMetaOnL2,
    /** Strict luminance tier 3: Readable quiet metadata (#868692, >= 5:1 contrast). */
    val textTertiary: Color = TextTertiary,
    /** Decorative-only glyph ink (`white @ 28%` for separators `·`, chevrons `>`, eyebrows). */
    val decorativeSymbol: Color = DecorativeSymbol,
    /** Technical Mono uppercase micro-label ink (#868692, outdoor legibility). */
    val technicalMicroInk: Color = TechnicalMicroInk,
    /** Dynamic accent derived from the current track's [ObsidianMoodPalette]. */
    val accent: Color = ObsidianMoodPalette.TitaniumMoonlight.accent,
    /** Hairline divider tone for subtle internal separation. */
    val divider: Color = Color.White.copy(alpha = 0.08f),
    /** Vacuum-tube filament Semantic Micro-LED error/delete token (#D65A5A). */
    val error: Color = SemanticError,
    /** Vacuum-tube filament Semantic Micro-LED warning/offline token (#D49A5A). */
    val warning: Color = SemanticWarning,
    val semanticError: Color = SemanticError,
    val semanticWarning: Color = SemanticWarning,
    /** Hi-Fi Micro-LED tokens: Lossless champagne gold (#E2C08D) & YTM Premium Opus cool silver (#DCE3EC). */
    val ledLossless: Color = LedLossless,
    val ledPremiumOpus: Color = LedPremiumOpus,
    /** Low-saturation midnight slate blue reserved for AI Music Reports (#829AB8). */
    val accentAiSlate: Color = AccentAiSlate,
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

        /** 100% pure-white anchor reserved for focal CTAs, active tabs, lyric sweep, scrubber head, hero numerals. */
        val PureWhite: Color = Color(0xFFFFFFFF)

        /** v2.1 ink hierarchy tokens. */
        val TextPrimary: Color = Color(0xFFEFEFF4)
        val TextSubtitle: Color = Color(0xFFB2B2BC)
        val TextMetaOnL0: Color = Color(0xFF868692)
        val TextMetaOnL2: Color = Color(0xFF9494A0)
        val TextSecondary: Color = TextMetaOnL0
        val TextTertiary: Color = TextMetaOnL0

        /** Plan 1/4 Intangible Affordance tokens (kept distinct from TextSecondary #868692). */
        val BareActionStaticMeta: Color = Color(0xFF767682)
        val BareActionInk: Color = Color(0xFFD8D8E2)

        /** Decorative-only symbols (`·`, `>`, minor eyebrow chrome) suppressed to 28%. */
        val DecorativeSymbol: Color = Color.White.copy(alpha = 0.28f)

        /** Technical Mono micro-label ink (#868692, outdoor contrast >= 5:1). */
        val TechnicalMicroInk: Color = TextMetaOnL0

        /** Vacuum-tube filament Semantic Micro-LED tokens (text, line icons, micro dots ONLY). */
        val SemanticError: Color = Color(0xFFD65A5A)
        val SemanticWarning: Color = Color(0xFFD49A5A)
        val Error: Color = SemanticError
        val Warning: Color = SemanticWarning

        /** Hi-Fi DAC & AI Report Micro-LED tokens (v2.1 Final). */
        val LedLossless: Color = Color(0xFFE2C08D)
        val LedPremiumOpus: Color = Color(0xFFDCE3EC)
        val AccentAiSlate: Color = Color(0xFF829AB8)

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
 * Independent hybrid typography scale for [ObsidianTheme].
 *
 * - Body copy, song titles, artists, and lyrics keep crisp sans-serif readability.
 * - Technical telemetry, playback timestamps, chart ranks, and uppercase micro-labels use
 *   [ObsidianFonts.TechnicalMono] (`Geist Mono`) with tabular numerals (`tnum`).
 * - Brand wordmark (`NOCT`), `Replay` display heading, and giant hero numbers use
 *   [ObsidianFonts.EditorialSerif] (`Instrument Serif`).
 *
 * Every [TextStyle] enforces `PlatformTextStyle(includeFontPadding = false)` for exact vertical
 * optical alignment.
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
    /** Technical Mono tabular-figure style for playback timestamps and scrubbers (`tnum`). */
    val timeDisplay: TextStyle,
    /** Compact Technical Mono tabular-figure style for track durations and inline counters (`tnum`). */
    val timeCompact: TextStyle,
    /** Large tabular-figure style for hero listening statistics (`tnum`). */
    val statHero: TextStyle,
    /** Medium tabular-figure style for numeric metric cards (`tnum`). */
    val statNumber: TextStyle,
    /** Technical Mono tabular-figure badge/pill numeric label (`tnum`). */
    val labelTabular: TextStyle,
    /** Technical Mono uppercase micro-label (`10.5.sp`, `+0.10.em`, `tnum`) for DAC/section eyebrows. */
    val technicalMicro: TextStyle,
    /** Technical Mono chart & playlist rank numerals (`01`, `02`, `tnum`). */
    val technicalRank: TextStyle,
    /** Editorial Serif (`Instrument Serif`) brand wordmark (`NOCT`). */
    val editorialWordmark: TextStyle,
    /** Editorial Serif (`Instrument Serif`) display title for Replay header. */
    val editorialTitle: TextStyle,
    /** Editorial Serif (`Instrument Serif`) giant hero numeral (`tnum`). */
    val editorialHeroNumber: TextStyle,
) {
    val tabularTime: TextStyle get() = timeDisplay
    val tabularStat: TextStyle get() = statNumber

    /**
     * Selects [technicalMicro] (`Geist Mono`) strictly for pure Latin/ASCII/numeric strings, and
     * clean sans-serif ([labelSmall]) whenever Hangul, Kana, CJK, or other non-Latin scripts appear
     * so word spaces never stretch like double-spaces.
     */
    fun microStyleFor(text: String): TextStyle =
        if (isPureTechnicalMonoText(text)) technicalMicro
        else labelSmall.copy(
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.03.em,
        )

    companion object {
        private val NoFontPadding = PlatformTextStyle(includeFontPadding = false)

        /**
         * Returns `true` only when [text] consists strictly of Latin/ASCII/number/punctuation glyphs
         * so `Geist Mono` is never applied to Hangul, Japanese, or CJK strings.
         */
        fun isPureTechnicalMonoText(text: String): Boolean {
            if (text.isBlank()) return false
            return text.none { ch ->
                ch.code > 0x024F && ch !in '\u2000'..'\u206F'
            }
        }

        /**
         * Locks `Instrument Serif` strictly to `>= 32.sp`; smaller sizes fall back to [fallback]
         * (`Geist Mono` by default, or `Pretendard JP` where specified) to avoid OLED thin-stroke breakup.
         */
        fun resolveEditorialSerifFamily(
            fontSizeSp: Float,
            fallback: FontFamily = ObsidianFonts.TechnicalMono,
        ): FontFamily =
            if (fontSizeSp >= OBSIDIAN_EDITORIAL_SERIF_MIN_SP) ObsidianFonts.EditorialSerif else fallback

        fun create(
            bodyFamily: FontFamily = ObsidianFonts.PrimarySans,
            titleFamily: FontFamily = bodyFamily,
            monoFamily: FontFamily = ObsidianFonts.TechnicalMono,
            editorialSerifFamily: FontFamily = ObsidianFonts.EditorialSerif,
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
                timeDisplay = token(12.5f, 16f, FontWeight.Medium, 0.02f, monoFamily, tabular = true),
                timeCompact = token(11f, 14f, FontWeight.Medium, 0.02f, monoFamily, tabular = true),
                statHero = token(40f, 44f, FontWeight.SemiBold, -0.02f, titleFamily, tabular = true),
                statNumber = token(20f, 24f, FontWeight.SemiBold, -0.01f, titleFamily, tabular = true),
                labelTabular = token(11.5f, 15f, FontWeight.Medium, 0.03f, monoFamily, tabular = true),
                technicalMicro = token(10.5f, 14f, FontWeight.Medium, 0.10f, monoFamily, tabular = true),
                technicalRank = token(13f, 17f, FontWeight.Medium, 0.04f, monoFamily, tabular = true),
                editorialWordmark = token(OBSIDIAN_EDITORIAL_SERIF_MIN_SP, 34f, FontWeight.Normal, 0.04f, editorialSerifFamily),
                editorialTitle = token(36f, 40f, FontWeight.Normal, -0.01f, editorialSerifFamily),
                editorialHeroNumber = token(50f, 54f, FontWeight.Normal, -0.015f, editorialSerifFamily, tabular = true),
            )
        }
    }
}

/**
 * Computes optically concentric inner corner radius from an outer container radius and padding.
 */
fun concentricRadius(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(1.dp)

/**
 * Convenience [RoundedCornerShape] built from [concentricRadius].
 */
fun concentricShape(outer: Dp, padding: Dp): RoundedCornerShape =
    RoundedCornerShape(concentricRadius(outer, padding))

/**
 * Shape tokens for the NOCT v3.0 Architectural Hi-Fi Obsidian design system.
 */
@Immutable
data class ObsidianShapes(
    val cardRadius: Dp = 6.dp,
    val floatingBarRadius: Dp = 0.dp,
    val sheetRadius: Dp = 12.dp,
    val buttonRadius: Dp = 4.dp,
    val fieldRadius: Dp = 6.dp,
    val chipRadius: Dp = 4.dp,
    val card: RoundedCornerShape = RoundedCornerShape(6.dp),
    val floatingBar: RoundedCornerShape = RoundedCornerShape(0.dp),
    val sheet: RoundedCornerShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
    val button: RoundedCornerShape = RoundedCornerShape(4.dp),
    val field: RoundedCornerShape = RoundedCornerShape(6.dp),
    val pill: RoundedCornerShape = RoundedCornerShape(4.dp),
) {
    fun innerOf(outer: Dp, padding: Dp): RoundedCornerShape = concentricShape(outer, padding)
}

val LocalObsidianColors = compositionLocalOf { ObsidianColors() }
val LocalObsidianTypography = staticCompositionLocalOf { ObsidianTypography.create() }
val LocalObsidianShapes = staticCompositionLocalOf { ObsidianShapes() }
val LocalObsidianMoodPalette = compositionLocalOf { ObsidianMoodPalette.TitaniumMoonlight }
val LocalObsidianMoodPaletteProvider = staticCompositionLocalOf<() -> ObsidianMoodPalette> { { ObsidianMoodPalette.TitaniumMoonlight } }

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
    bodyFontFamily: FontFamily = ObsidianFonts.PrimarySans,
    titleFontFamily: FontFamily = bodyFontFamily,
    monoFontFamily: FontFamily = ObsidianFonts.TechnicalMono,
    editorialSerifFontFamily: FontFamily = ObsidianFonts.EditorialSerif,
    shapes: ObsidianShapes = ObsidianShapes(),
    content: @Composable () -> Unit,
) {
    val moodProvider = rememberObsidianMoodPaletteProvider(moodPalette)
    val colors = remember(moodPalette.accent) {
        ObsidianColors(accent = moodPalette.accent)
    }
    val typography = remember(bodyFontFamily, titleFontFamily, monoFontFamily, editorialSerifFontFamily) {
        ObsidianTypography.create(
            bodyFamily = bodyFontFamily,
            titleFamily = titleFontFamily,
            monoFamily = monoFontFamily,
            editorialSerifFamily = editorialSerifFontFamily,
        )
    }

    CompositionLocalProvider(
        LocalObsidianColors provides colors,
        LocalObsidianTypography provides typography,
        LocalObsidianShapes provides shapes,
        LocalObsidianMoodPalette provides moodPalette,
        LocalObsidianMoodPaletteProvider provides moodProvider,
        LocalContentColor provides colors.textPrimary,
        content = content,
    )
}
