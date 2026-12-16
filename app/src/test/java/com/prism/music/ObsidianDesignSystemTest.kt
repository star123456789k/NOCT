package com.prism.music

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.prism.music.ui.player.obsidianLyricsOverflowFade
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

    @Test
    fun songSubtitleAnnotatedString_alignsSingleBaselineWith3TierContrastHierarchy() {
        val subtitle = com.prism.music.ui.theme.obsidian.buildSongSubtitleAnnotatedString(
            artist = "YOASOBI",
            translatedTitle = "아이돌",
        )
        assertEquals("YOASOBI · 아이돌", subtitle.text)
        assertEquals(3, subtitle.spanStyles.size)

        val artistSpan = subtitle.spanStyles[0].item
        val sepSpan = subtitle.spanStyles[1].item
        val translatedSpan = subtitle.spanStyles[2].item

        // Line 1 is 100% white; Line 2 artist is ~50% gray, translated title is ~70% silver (strictly softer than Line 1)
        assertEquals(0.50f, artistSpan.color.alpha, 0.01f)
        assertEquals(0.36f, sepSpan.color.alpha, 0.01f)
        assertEquals(0.70f, translatedSpan.color.alpha, 0.01f)
        assertTrue(translatedSpan.color.alpha > artistSpan.color.alpha)
        assertTrue(translatedSpan.color.alpha < 1.0f)

        // Handles artist-only and translation-only without stray separator dots
        val artistOnly = com.prism.music.ui.theme.obsidian.buildSongSubtitleAnnotatedString(artist = "Aimer", translatedTitle = null)
        assertEquals("Aimer", artistOnly.text)
        val transOnly = com.prism.music.ui.theme.obsidian.buildSongSubtitleAnnotatedString(artist = "  ", translatedTitle = "잔향산가")
        assertEquals("잔향산가", transOnly.text)
    }

    @Test
    fun prismIcons_unifyAuxiliaryLineIconStrokeWeightTo1_8Dp() {
        assertEquals(1.8f, com.prism.music.ui.theme.PrismIcons.OBSIDIAN_ICON_STROKE_DP, 0.001f)
        // Thin auxiliary SVG strokes (1.0..1.55) unify cleanly to 1.8dp at Regular weight
        assertEquals(1.8f, com.prism.music.ui.theme.PrismIcons.resolvedStrokeWidth(1.5f, weightScale = 1.0f), 0.01f)
        assertEquals(1.8f, com.prism.music.ui.theme.PrismIcons.resolvedStrokeWidth(1.25f, weightScale = 1.0f), 0.01f)
        assertEquals(1.8f, com.prism.music.ui.theme.PrismIcons.resolvedStrokeWidth(1.0f, weightScale = 1.0f), 0.01f)
    }

    @Test
    fun songDataModels_areComposeStableWithImmutableValueSemantics() {
        val artist = com.prism.music.data.model.ArtistRef(name = "YOASOBI", id = "ar1")
        val album = com.prism.music.data.model.AlbumRef(title = "THE BOOK", id = "al1")
        val song = com.prism.music.data.model.Song(
            id = "s1",
            title = "Idol",
            artists = listOf(artist),
            album = album,
            durationSec = 213,
        )
        val item = com.prism.music.data.model.SongItem(song = song, plays = 1000L)
        assertEquals("YOASOBI", song.artistText)
        assertEquals(song.id, item.id)
        assertEquals(song, song.copy())
        // Compose compiler emits static $stable = 0 on @Immutable classes
        val stableField = com.prism.music.data.model.Song::class.java.getDeclaredField("\$stable")
        stableField.isAccessible = true
        assertEquals(0, stableField.getInt(null))
    }

    @Test
    fun playerScrubber_slimsBarHeightsAndUsesTabularTimeTypography() {
        val bold = com.prism.music.ui.player.barHeights(com.prism.music.data.prefs.ScrubberStyle.BOLD, 1f)
        val hairline = com.prism.music.ui.player.barHeights(com.prism.music.data.prefs.ScrubberStyle.HAIRLINE, 1f)
        val thumb = com.prism.music.ui.player.barHeights(com.prism.music.data.prefs.ScrubberStyle.THUMB, 1f)
        val ribbons = com.prism.music.ui.player.barHeights(com.prism.music.data.prefs.ScrubberStyle.RIBBONS, 1f)

        assertEquals(5.5.dp to 8.5.dp, bold)
        assertEquals(3.dp to 6.dp, hairline)
        assertEquals(2.5.dp to 4.dp, thumb)
        assertEquals(4.dp to 6.dp, ribbons)
        assertEquals("tnum", ObsidianTypography.create().tabularTime.fontFeatureSettings)
    }

    @Test
    fun nowPlaying_moodBokehOpacityAndBottomActionIconsMeetObsidianStandards() {
        assertTrue(com.prism.music.custom.OBSIDIAN_BOKEH_OPACITY_SCALE <= 0.50f)
        assertTrue(com.prism.music.custom.OBSIDIAN_BOKEH_MAX_ORB_ALPHA <= 0.30f)
        assertEquals(24.dp, com.prism.music.ui.player.OBSIDIAN_BOTTOM_ACTION_ICON_SIZE)
        assertEquals(1.8f, com.prism.music.ui.theme.PrismIcons.OBSIDIAN_ICON_STROKE_DP, 0.001f)
    }

    @Test
    fun portraitMusicVideo_computesAndClampsDynamicVideoAspectRatioTo1To239() {
        val ratio169 = com.prism.music.playback.computeVideoAspectRatio(1920, 1080)
        assertEquals(16f / 9f, ratio169, 0.001f)
        assertEquals(16f / 9f, com.prism.music.playback.clampPortraitVideoAspectRatio(ratio169), 0.001f)

        val ratioCinema = com.prism.music.playback.computeVideoAspectRatio(2390, 1000)
        assertEquals(2.39f, com.prism.music.playback.clampPortraitVideoAspectRatio(ratioCinema), 0.001f)

        // Ultra-wide clamps to 2.39f; vertical clamps to 1.0f; invalid dimensions fall back to 16:9
        assertEquals(2.39f, com.prism.music.playback.clampPortraitVideoAspectRatio(3.2f), 0.001f)
        assertEquals(1.0f, com.prism.music.playback.clampPortraitVideoAspectRatio(9f / 16f), 0.001f)
        assertEquals(16f / 9f, com.prism.music.playback.computeVideoAspectRatio(0, 0), 0.001f)
    }

    @Test
    fun portraitMusicVideo_breathingGlowSpecsFollow120fpsCinematicRange() {
        assertTrue(com.prism.music.ui.player.OBSIDIAN_VIDEO_GLOW_PERIOD_MS in 6000..8000)
        assertEquals(1.20f, com.prism.music.ui.player.OBSIDIAN_VIDEO_GLOW_WIDTH_RATIO, 0.001f)
        assertEquals(1.40f, com.prism.music.ui.player.OBSIDIAN_VIDEO_GLOW_HEIGHT_RATIO, 0.001f)

        assertEquals(0.26f, com.prism.music.ui.player.videoBreathingAlpha(0f), 0.001f)
        assertEquals(0.38f, com.prism.music.ui.player.videoBreathingAlpha(0.5f), 0.001f)
        assertEquals(0.26f, com.prism.music.ui.player.videoBreathingAlpha(1f), 0.001f)

        assertEquals(0.98f, com.prism.music.ui.player.videoBreathingScale(0f), 0.001f)
        assertEquals(1.04f, com.prism.music.ui.player.videoBreathingScale(0.5f), 0.001f)
        assertEquals(0.98f, com.prism.music.ui.player.videoBreathingScale(1f), 0.001f)
    }

    @Test
    fun lyricsPreview_overflowFadeAppliesStrictlyWhenOverflowingWithSafeChevronGap() {
        val base = androidx.compose.ui.Modifier
        assertTrue(com.prism.music.ui.player.OBSIDIAN_LYRIC_STRIP_ARROW_GAP >= 10.dp)
        assertTrue(com.prism.music.ui.player.OBSIDIAN_LYRIC_OVERFLOW_FADE_WIDTH >= 24.dp)
        // Non-overflowing lines pay zero offscreen compositing cost
        assertSame(base, base.obsidianLyricsOverflowFade(hasVisualOverflow = false))
        val faded = base.obsidianLyricsOverflowFade(hasVisualOverflow = true)
        assertNotEquals(base, faded)
    }

    @Test
    fun bottomSheets_enforceSolidDragHandleDenseOverlayIsolationAndUniformGroupRadii() {
        assertEquals(0.22f, com.prism.music.custom.CustomLiquidGlass.OBSIDIAN_DRAG_HANDLE_ALPHA, 0.001f)
        assertTrue(com.prism.music.custom.CustomLiquidGlass.MODAL_BACKDROP_BLUR_DP >= 36f)
        assertEquals(Color(0xFF0C0C0F), com.prism.music.custom.CustomLiquidGlass.OBSIDIAN_DENSE_OVERLAY_TINT)
        assertTrue(com.prism.music.custom.CustomLiquidGlass.OBSIDIAN_DENSE_OVERLAY_BLUR_ALPHA >= 0.82f)
        assertTrue(com.prism.music.custom.CustomLiquidGlass.OBSIDIAN_DENSE_OVERLAY_FALLBACK_ALPHA >= 0.95f)

        // Single-row & multi-row sheet groups keep the exact same architectural radius (< half row height so 1-row never morphs into a pill)
        val groupRadius = com.prism.music.custom.CustomLiquidGlass.OBSIDIAN_SHEET_GROUP_RADIUS
        assertEquals(16.dp, groupRadius)
        assertEquals(8.dp, concentricRadius(groupRadius, 8.dp))
    }

    @Test
    fun effectsSheet_mapsEveryMoodThemeToMonochrome1_8DpVectorSymbolWithZeroEmoji() {
        val map = com.prism.music.ui.player.ObsidianMoodSymbols.allThemeSymbols()
        assertEquals(com.prism.music.custom.MoodEffectTheme.entries.size, map.size)
        for ((theme, vector) in map) {
            assertTrue("Vector for ${theme.name} should have non-empty nodes", vector.root.size > 0)
            assertEquals(24.dp, vector.defaultWidth)
            assertEquals(24.dp, vector.defaultHeight)
        }
        assertTrue(com.prism.music.ui.player.ObsidianMoodSymbols.AutoSparkle.root.size > 0)
        assertTrue(com.prism.music.ui.player.ObsidianMoodSymbols.AccentRing.root.size > 0)
    }

    @Test
    fun queueRow_bareActionIconsUseLightweight45To50PercentRestingOpacity() {
        assertTrue(com.prism.music.ui.player.QUEUE_BARE_ACTION_REST_ALPHA in 0.45f..0.50f)
        assertTrue(com.prism.music.ui.player.QUEUE_BARE_ACTION_PRESSED_ALPHA >= 0.85f)
    }

    @Test
    fun matteObsidianCanvasLock_blocksDynamicBleedOnHomeLibrarySearchReplayAndSettings() {
        assertTrue(com.prism.music.ui.theme.isMatteObsidianCanvasScreen(com.prism.music.ui.theme.BackdropScreen.HOME))
        assertTrue(com.prism.music.ui.theme.isMatteObsidianCanvasScreen(com.prism.music.ui.theme.BackdropScreen.LIBRARY))
        assertTrue(com.prism.music.ui.theme.isMatteObsidianCanvasScreen(com.prism.music.ui.theme.BackdropScreen.SEARCH))
        assertTrue(com.prism.music.ui.theme.isMatteObsidianCanvasScreen(com.prism.music.ui.theme.BackdropScreen.REPLAY))
        assertTrue(com.prism.music.ui.theme.isMatteObsidianCanvasScreen(com.prism.music.ui.theme.BackdropScreen.SETTINGS))
    }

    @Test
    fun replayEditorial_heroDurationUsesSingleBaselineTnumAndProportionalUnits() {
        assertEquals(Color(0xFF111115), com.prism.music.ui.screens.REPLAY_HERO_BASE_COLOR)
        assertEquals(0.60f, com.prism.music.ui.screens.REPLAY_HERO_UNIT_SCALE, 0.001f)
        assertEquals(Color(0xFFD4D4DC), com.prism.music.ui.screens.MILESTONE_MONOCHROME_SILVER)
        assertEquals(Color(0xFFFF9E64), com.prism.music.ui.screens.MILESTONE_STREAK_EMBER_ACCENT)

        val annotated = com.prism.music.ui.screens.buildEditorialListenTimeAnnotatedString(
            rawText = "61시간 11분",
            numberSize = 42.sp,
        )
        assertEquals("61시간 11분", annotated.text)
        assertEquals(4, annotated.spanStyles.size)

        val firstNum = annotated.spanStyles[0].item
        val firstUnit = annotated.spanStyles[1].item
        val secondNum = annotated.spanStyles[2].item
        val secondUnit = annotated.spanStyles[3].item

        assertEquals(42.sp, firstNum.fontSize)
        assertEquals(FontWeight.Bold, firstNum.fontWeight)
        assertEquals("tnum", firstNum.fontFeatureSettings)

        assertEquals((42f * 0.60f).sp, firstUnit.fontSize)
        assertEquals(FontWeight.Medium, firstUnit.fontWeight)

        assertEquals(42.sp, secondNum.fontSize)
        assertEquals(FontWeight.Bold, secondNum.fontWeight)
        assertEquals("tnum", secondNum.fontFeatureSettings)

        assertEquals((42f * 0.60f).sp, secondUnit.fontSize)
        assertEquals(FontWeight.Medium, secondUnit.fontWeight)
    }

    @Test
    fun settingsEditorialMonochrome_enforcesBareIconsIslandSpacingAndMax4ItemsPerCard() {
        val tokens = com.prism.music.ui.screens.settings.SettingsEditorialTokens
        assertEquals(22.dp, tokens.BareIconSize)
        assertEquals(Color(0xFFD4D4DC), tokens.BareIconTint)
        assertTrue(tokens.SectionSpacing in 28.dp..32.dp)
        assertEquals(54.dp, tokens.InsetDividerStart)
        assertEquals(Color.White.copy(alpha = 0.05f), tokens.DividerColor)
        assertEquals(12.sp, tokens.SectionHeaderSize)
        assertEquals(0.05.em, tokens.SectionHeaderTracking)
        assertEquals(Color(0xFF7E7E8A), tokens.SectionHeaderColor)
        assertEquals(15.sp, tokens.MenuTitleSize)
        assertEquals(Color(0xFFF4F4F6), tokens.MenuTitleColor)
        assertEquals(13.sp, tokens.SubtitleValueSize)
        assertEquals(Color(0xFF80808C), tokens.SubtitleValueColor)
        assertEquals(Color.White.copy(alpha = 0.22f), tokens.ChevronColor)
        assertEquals(4, tokens.MaxItemsPerCard)

        val sections = com.prism.music.ui.screens.settings.splitSettingsRootSections(
            com.prism.music.ui.screens.settings.SettingsMap.groups,
        )
        assertTrue("All Settings root cards must have <= 4 items", sections.all { it.pages.size <= 4 })
        assertEquals(
            com.prism.music.ui.screens.settings.SettingsPageId.entries,
            sections.flatMap { it.pages },
        )

        assertTrue(com.prism.music.ui.screens.settings.shouldShowSettingsValueInline("한국어"))
        assertTrue(com.prism.music.ui.screens.settings.shouldShowSettingsValueInline("다크"))
        assertTrue(com.prism.music.ui.screens.settings.shouldShowSettingsValueInline("자동"))
        assertFalse(com.prism.music.ui.screens.settings.shouldShowSettingsValueInline("옵시디언 글래스 · 다크"))
        assertFalse(com.prism.music.ui.screens.settings.shouldShowSettingsValueInline("한국어", largeFont = true))
        assertFalse(com.prism.music.ui.screens.settings.shouldShowSettingsValueInline(""))
    }

    @Test
    fun coverStudio_coverSpecIsImmutableAndRoundTripsThroughJsonAndConfig() {
        val original = com.prism.music.custom.AestheticCoverConfig(
            style = com.prism.music.custom.AestheticCoverStyle.VINYL_PRISM,
            palette = com.prism.music.custom.AESTHETIC_PALETTES[1],
            customPrimary = 0xFF123456.toInt(),
            title = "JPOP-G",
            subtitle = "NIGHT",
            placement = com.prism.music.custom.CoverTitlePlacement.TOP_LEFT,
            grain = true,
            variantSeed = 7,
        )
        val spec = com.prism.music.custom.CoverSpec.fromConfig(original)
        val encoded = kotlinx.serialization.json.Json.encodeToString(com.prism.music.custom.CoverSpec.serializer(), spec)
        val decoded = kotlinx.serialization.json.Json.decodeFromString(com.prism.music.custom.CoverSpec.serializer(), encoded)
        assertEquals(spec, decoded)
        assertEquals(original, decoded.toConfig())

        val stableField = com.prism.music.custom.CoverSpec::class.java.getDeclaredField("\$stable")
        stableField.isAccessible = true
        assertEquals(0, stableField.getInt(null))

        assertEquals(2.dp, com.prism.music.custom.COVER_STUDIO_OFFSET_RING_GAP)
        assertEquals(1.5.dp, com.prism.music.custom.COVER_STUDIO_OFFSET_RING_WIDTH)
    }

    @Test
    fun appearanceSettingsPruning_removesObsidianConflictingLookKeysAndNormalizesRuntime() {
        assertEquals(listOf("contrast_level"), com.prism.music.ui.screens.settings.themeColorsLookKeys)

        val textKeys = com.prism.music.ui.screens.settings.textIconsLookKeys
        assertFalse("type_classic" in textKeys)
        assertFalse("button_shape" in textKeys)
        assertFalse("play_outlined" in textKeys)
        assertFalse("controls_classic" in textKeys)

        val tabKeys = com.prism.music.ui.screens.settings.tabsMiniPlayerLookKeys
        assertFalse("nav_bar_fill" in tabKeys)
        assertFalse("tab_icon_tint" in tabKeys)
        assertFalse("tab_line_hidden" in tabKeys)
        assertFalse("mini_progress_color" in tabKeys)
        assertFalse("mini_cover_color" in tabKeys)
        assertFalse("mini_fill_strength" in tabKeys)

        val playerKeys = com.prism.music.ui.screens.settings.playerLookKeys
        assertFalse("player_background" in playerKeys)
        assertFalse("player_backdrop_show" in playerKeys)
        assertFalse("player_gradient_depth" in playerKeys)
        assertFalse("mesh_speed" in playerKeys)
        assertFalse("player_blur" in playerKeys)
        assertFalse("play_ring" in playerKeys)
        assertFalse("scrubber_color" in playerKeys)

        val hlKeys = com.prism.music.ui.screens.settings.homeLibraryLookKeys
        assertFalse("replay_card" in hlKeys)
        assertTrue("replay_card_graph" in hlKeys)

        val legacySettings = com.prism.music.data.prefs.AppSettings(
            pureBlack = true,
            surfaceTint = com.prism.music.data.prefs.SurfaceTint.CUSTOM,
            surfaceColor = 0xFFFF0000.toInt(),
        )
        val colors = com.prism.music.ui.theme.themeColors(legacySettings, dark = true, seed = Color.Red, dynamic = null)
        assertEquals(ObsidianColors.Canvas, colors.scheme.background)
        assertEquals(ObsidianColors.Canvas, colors.scheme.surface)
        assertEquals(ObsidianColors.SurfaceLevel1, colors.scheme.surfaceContainerLow)
        assertEquals(ObsidianColors.SurfaceLevel2, colors.scheme.surfaceContainerHigh)
        assertEquals(ObsidianColors.SurfaceLevel3, colors.scheme.surfaceContainerHighest)

        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        com.prism.music.custom.CustomSettings.setMoodEffectGlobal(ctx, true)
        assertFalse(com.prism.music.custom.CustomSettings.isMoodEffectGlobal(ctx))
    }

    @Test
    fun finalPolish_enforcesOutlineLineIconsAndSheetTopGlowTier() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        com.prism.music.ui.theme.IconStyle.load(ctx)
        assertEquals(com.prism.music.ui.theme.IconFill.OUTLINE, com.prism.music.ui.theme.IconStyle.fill)
        assertEquals(com.prism.music.ui.theme.IconWeight.REGULAR, com.prism.music.ui.theme.IconStyle.weight)
        assertEquals(com.prism.music.ui.theme.IconPack.PRISM, com.prism.music.ui.theme.IconStyle.pack)
        assertTrue(com.prism.music.ui.theme.obsidian.ObsidianStrokeTier.entries.contains(
            com.prism.music.ui.theme.obsidian.ObsidianStrokeTier.SheetTopGlow,
        ))
    }
}




