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
import org.junit.Assert.assertNull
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
            typo.technicalMicro,
            typo.technicalRank,
            typo.editorialWordmark,
            typo.editorialTitle,
            typo.editorialHeroNumber,
        )
        allStyles.forEach { style ->
            assertEquals(false, style.platformStyle?.paragraphStyle?.includeFontPadding)
        }

        // Time, rank, micro-label, and numeric stat styles enforce tabular figures ("tnum")
        listOf(
            typo.timeDisplay,
            typo.timeCompact,
            typo.statHero,
            typo.statNumber,
            typo.labelTabular,
            typo.technicalMicro,
            typo.technicalRank,
            typo.editorialHeroNumber,
        ).forEach { numericStyle ->
            assertEquals("tnum", numericStyle.fontFeatureSettings)
        }

        // NOCT 1/5 Hybrid Typography signatures: Technical Mono + Editorial Serif
        val fonts = com.prism.music.ui.theme.obsidian.ObsidianFonts
        assertEquals(fonts.TechnicalMono, typo.timeDisplay.fontFamily)
        assertEquals(fonts.TechnicalMono, typo.timeCompact.fontFamily)
        assertEquals(fonts.TechnicalMono, typo.technicalMicro.fontFamily)
        assertEquals(fonts.TechnicalMono, typo.technicalRank.fontFamily)
        assertTrue(typo.technicalMicro.fontSize.value in 10.5f..11.0f)
        assertEquals(0.10.em, typo.technicalMicro.letterSpacing)
        assertEquals(Color(0xFF868692), ObsidianColors.TechnicalMicroInk)

        assertEquals(fonts.EditorialSerif, typo.editorialWordmark.fontFamily)
        assertTrue(typo.editorialWordmark.fontSize.value >= 32f)
        assertEquals(fonts.EditorialSerif, typo.editorialTitle.fontFamily)
        assertEquals(fonts.EditorialSerif, typo.editorialHeroNumber.fontFamily)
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

        // Line 1 is #EFEFF4; Line 2 artist is ~54% readable metadata, separator is 28% decorative, translated title is ~70% silver
        assertEquals(0.54f, artistSpan.color.alpha, 0.01f)
        assertEquals(0.28f, sepSpan.color.alpha, 0.01f)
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

        assertEquals(5.dp to 9.dp, bold)
        assertEquals(3.dp to 6.dp, hairline)
        assertEquals(3.dp to 6.dp, thumb)
        assertEquals(3.5.dp to 7.5.dp, ribbons)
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

        // Ultra-wide clamps to 2.39f; vertical 9:16 Shorts preserve 9:16; invalid dimensions fall back to 16:9
        assertEquals(2.39f, com.prism.music.playback.clampPortraitVideoAspectRatio(3.2f), 0.001f)
        assertEquals(9f / 16f, com.prism.music.playback.clampPortraitVideoAspectRatio(9f / 16f), 0.001f)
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
        val atmoMap = com.prism.music.ui.player.ObsidianMoodSymbols.allAtmosphereSymbols()
        assertEquals(7, atmoMap.size)
        for ((atmo, vector) in atmoMap) {
            assertTrue("Vector for ${atmo.name} should have non-empty nodes", vector.root.size > 0)
            assertEquals(24.dp, vector.defaultWidth)
            assertEquals(24.dp, vector.defaultHeight)
        }
        val srcRoot = java.io.File("src/main/java/com/prism/music").let {
            if (it.exists()) it else java.io.File("app/src/main/java/com/prism/music")
        }
        val playerOptionsSrc = java.io.File(srcRoot, "ui/player/PlayerOptions.kt").readText()
        assertTrue(playerOptionsSrc.contains("PlayerAtmosphereEffect.ACTIVE_EFFECTS"))
        assertFalse(playerOptionsSrc.contains("items(com.prism.music.custom.MoodEffectTheme.entries"))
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
            numberSize = 50.sp,
        )
        assertEquals("61 시간 11 분", annotated.text)
        assertEquals(6, annotated.spanStyles.size)

        val firstNum = annotated.spanStyles[0].item
        val firstGap = annotated.spanStyles[1].item
        val firstUnit = annotated.spanStyles[2].item
        val secondNum = annotated.spanStyles[3].item
        val secondGap = annotated.spanStyles[4].item
        val secondUnit = annotated.spanStyles[5].item

        assertEquals(50.sp, firstNum.fontSize)
        assertEquals(com.prism.music.ui.theme.obsidian.ObsidianFonts.EditorialSerif, firstNum.fontFamily)
        assertEquals(FontWeight.Normal, firstNum.fontWeight)
        assertEquals(ObsidianColors.PureWhite, firstNum.color)
        assertEquals("tnum", firstNum.fontFeatureSettings)
        assertTrue(firstGap.fontSize.value in 7f..9f)

        assertEquals((50f * 0.60f).sp, firstUnit.fontSize)
        assertEquals(com.prism.music.ui.theme.obsidian.ObsidianFonts.PrimarySans, firstUnit.fontFamily)
        assertEquals(FontWeight.Medium, firstUnit.fontWeight)

        assertEquals(50.sp, secondNum.fontSize)
        assertEquals(com.prism.music.ui.theme.obsidian.ObsidianFonts.EditorialSerif, secondNum.fontFamily)
        assertEquals(FontWeight.Normal, secondNum.fontWeight)
        assertEquals("tnum", secondNum.fontFeatureSettings)
        assertTrue(secondGap.fontSize.value in 7f..9f)

        assertEquals((50f * 0.60f).sp, secondUnit.fontSize)
        assertEquals(com.prism.music.ui.theme.obsidian.ObsidianFonts.PrimarySans, secondUnit.fontFamily)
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
        assertEquals(Color(0xFF868692), tokens.SectionHeaderColor)
        assertEquals(15.sp, tokens.MenuTitleSize)
        assertEquals(Color(0xFFEFEFF4), tokens.MenuTitleColor)
        assertEquals(13.sp, tokens.SubtitleValueSize)
        assertEquals(Color(0xFF868692), tokens.SubtitleValueColor)
        assertEquals(Color.White.copy(alpha = 0.28f), tokens.ChevronColor)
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
            fontPreset = com.prism.music.custom.CoverFontPreset.EDITORIAL_SERIF,
            grain = true,
            variantSeed = 7,
        )
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
        for (preset in com.prism.music.custom.CoverFontPreset.entries) {
            val cfg = original.copy(fontPreset = preset)
            val spec = com.prism.music.custom.CoverSpec.fromConfig(cfg)
            val encoded = json.encodeToString(com.prism.music.custom.CoverSpec.serializer(), spec)
            val decoded = json.decodeFromString(com.prism.music.custom.CoverSpec.serializer(), encoded)
            assertEquals(spec, decoded)
            assertEquals(cfg, decoded.toConfig())
        }

        // Backward compatibility: legacy CoverSpec JSON lacking `fontPreset` safely defaults to GROTESK
        val legacyJsonWithoutFontPreset = """
            {"styleName":"VINYL_PRISM","paletteId":"cobalt_ocean","title":"LEGACY","subtitle":"NIGHT","placementName":"TOP_LEFT","grain":true,"variantSeed":3}
        """.trimIndent()
        val legacyDecoded = json.decodeFromString(com.prism.music.custom.CoverSpec.serializer(), legacyJsonWithoutFontPreset)
        assertEquals(com.prism.music.custom.CoverFontPreset.GROTESK, legacyDecoded.fontPreset)
        assertEquals(com.prism.music.custom.CoverFontPreset.GROTESK, legacyDecoded.toConfig().fontPreset)
        assertEquals("LEGACY", legacyDecoded.title)

        val stableField = com.prism.music.custom.CoverSpec::class.java.getDeclaredField("\$stable")
        stableField.isAccessible = true
        assertEquals(0, stableField.getInt(null))

        assertEquals(2.dp, com.prism.music.custom.COVER_STUDIO_OFFSET_RING_GAP)
        assertEquals(1.5.dp, com.prism.music.custom.COVER_STUDIO_OFFSET_RING_WIDTH)
    }

    @Test
    fun appearanceSettingsPruning_removesObsidianConflictingLookKeysAndNormalizesRuntime() {
        assertEquals(
            listOf(
                "contrast_level",
                "text_scale",
            ),
            com.prism.music.ui.screens.settings.themeColorsLookKeys,
        )

        val mergedKeys = com.prism.music.ui.screens.settings.themeColorsLookKeys
        assertFalse("font_choice" in mergedKeys)
        assertFalse("title_font" in mergedKeys)
        assertFalse("type_weight" in mergedKeys)
        assertFalse("type_spacing" in mergedKeys)
        assertFalse("type_classic" in mergedKeys)
        assertFalse("button_shape" in mergedKeys)
        assertFalse("play_outlined" in mergedKeys)
        assertFalse("controls_classic" in mergedKeys)
        assertTrue(com.prism.music.ui.screens.settings.SettingsPageId.entries.none { it.key == "text_icons" })
        assertEquals(
            com.prism.music.ui.screens.settings.SettingsPageId.THEME_COLORS,
            com.prism.music.ui.screens.settings.SettingsMap.resolve("text_icons")?.page,
        )
        assertEquals(
            com.prism.music.ui.screens.settings.SettingsPageId.THEME_COLORS,
            com.prism.music.ui.screens.settings.SettingsMap.resolve("text")?.page,
        )

        val legacyFontSettings = com.prism.music.data.prefs.AppSettings(
            fontChoice = com.prism.music.data.prefs.FontChoice.SERIF,
            type = com.prism.music.data.prefs.TypeLook(
                titleFont = com.prism.music.data.prefs.FontChoice.MONO,
                weight = com.prism.music.data.prefs.TypeWeight.BOLD,
                spacing = com.prism.music.data.prefs.TypeSpacing.WIDE,
            ),
        )
        val lockedType = com.prism.music.ui.theme.appTypography(legacyFontSettings)
        assertEquals(com.prism.music.ui.theme.obsidian.ObsidianFonts.PrimarySans, lockedType.bodyLarge.fontFamily)
        assertEquals(com.prism.music.ui.theme.obsidian.ObsidianFonts.PrimarySans, lockedType.headlineSmall.fontFamily)
        assertEquals(0.0.em, lockedType.bodyLarge.letterSpacing)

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

        val customMoodSrc = java.io.File(
            java.io.File(System.getProperty("user.dir") ?: ".").let { if (java.io.File(it, "app/src/main").isDirectory) java.io.File(it, "app/src/main/java/com/prism/music") else java.io.File(it, "src/main/java/com/prism/music") },
            "custom/CustomMoodEffects.kt",
        ).readText()
        assertTrue(customMoodSrc.contains("fun GlobalAppMoodBackdrop") && customMoodSrc.contains("pure Obsidian canvas (#09090B)"))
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

    @Test
    fun noctSanctifiedPlayer_enforcesGeometricTransportLuminousScrubberAndDacTelemetry() {
        // 1. Center 64dp frameless Play/Pause anchor (0% transparent idle, white@0.10f pressed halo, 0.90f spring scale, enlarged 31dp glyph)
        assertEquals(64.dp, com.prism.music.ui.player.NOCT_PLAY_PAD_SIZE)
        assertEquals(Color.Transparent, com.prism.music.ui.player.NOCT_PLAY_PAD_FILL)
        assertEquals(Color.White.copy(alpha = 0.10f), com.prism.music.ui.player.NOCT_PLAY_PAD_PRESSED_FILL)
        assertEquals(31.dp, com.prism.music.ui.player.NOCT_PLAY_GLYPH_SIZE)
        assertEquals(26.dp, com.prism.music.ui.player.NOCT_PLAY_GLYPH_SIZE_COMPACT)
        assertEquals(2.dp, com.prism.music.ui.player.NOCT_TRANSPORT_CORNER_RADIUS)
        assertEquals(0.90f, com.prism.music.ui.player.NOCT_PLAY_PAD_PRESS_SCALE, 0.001f)

        // 2. Album artwork aligned flush with Title row & Seekbar (0.dp extra) & floating lyric breathing room
        assertEquals(0.dp, com.prism.music.ui.player.NOCT_GALLERY_ART_EXTRA_DP)
        assertTrue(com.prism.music.ui.player.NOCT_LYRIC_BREATHING_TOP >= 14.dp)
        assertEquals(22.dp, com.prism.music.ui.player.NOCT_HEADER_ACTION_ICON_SIZE)

        // 3. Hi-Fi Luminous Tip & Acoustic String Scrubber: 3dp default / 2dp string idle -> 6dp elastic active spring
        assertEquals(3.dp, com.prism.music.ui.player.NOCT_SCRUBBER_IDLE_HEIGHT)
        assertEquals(6.dp, com.prism.music.ui.player.NOCT_SCRUBBER_ACTIVE_HEIGHT)
        assertEquals(2.dp, com.prism.music.ui.player.NOCT_ACOUSTIC_STRING_UNPLAYED_HEIGHT)
        assertEquals(0.16f, com.prism.music.ui.player.NOCT_ACOUSTIC_STRING_UNPLAYED_ALPHA, 0.001f)
        assertTrue(com.prism.music.ui.player.NOCT_ACOUSTIC_STRING_STROKE_WIDTH in 1.8.dp..2.0.dp)
        assertTrue(com.prism.music.ui.player.NOCT_ACOUSTIC_STRING_MAX_AMPLITUDE in 6.dp..9.dp)
        assertEquals(com.prism.music.data.prefs.ScrubberStyle.HAIRLINE, com.prism.music.data.prefs.AppSettings().scrubberStyle)
        assertTrue(com.prism.music.ui.player.NOCT_LUMINOUS_TIP_GLOW_ALPHA in 0.35f..0.55f)
        assertTrue(com.prism.music.ui.player.NOCT_LUMINOUS_TIP_GLOW_RADIUS_ACTIVE > com.prism.music.ui.player.NOCT_LUMINOUS_TIP_GLOW_RADIUS_IDLE)

        // 4. Pure-text Geist Mono DAC audio telemetry below scrubber (video quality intentionally omitted)
        assertEquals(10.sp, com.prism.music.ui.player.NOCT_QUALITY_TEXT_SIZE)
        assertEquals(0.08.em, com.prism.music.ui.player.NOCT_QUALITY_LETTER_SPACING)
        assertEquals(" · ", com.prism.music.ui.player.NOCT_QUALITY_SEPARATOR)
        assertEquals(Color.White.copy(alpha = 0.78f), com.prism.music.ui.player.NOCT_QUALITY_CODEC_COLOR)
        assertEquals(Color.White.copy(alpha = 0.48f), com.prism.music.ui.player.NOCT_QUALITY_LOSSY_CODEC_COLOR)
        assertEquals(Color.White.copy(alpha = 0.78f), com.prism.music.ui.player.NOCT_QUALITY_PREMIUM_ITAG_COLOR)
        assertEquals(Color.White.copy(alpha = 0.28f), com.prism.music.ui.player.NOCT_QUALITY_SEPARATOR_COLOR)
        assertEquals(Color.White.copy(alpha = 0.48f), com.prism.music.ui.player.NOCT_QUALITY_DETAIL_COLOR)
        assertEquals(3.5.dp, com.prism.music.ui.player.NOCT_QUALITY_LOSSLESS_DOT_SIZE)
        assertEquals(2.5.dp, com.prism.music.ui.player.NOCT_QUALITY_PREMIUM_OPUS_DOT_SIZE)
        assertEquals(6.dp, com.prism.music.ui.player.NOCT_QUALITY_LOSSLESS_GLOW_RADIUS)
        assertEquals(Color(0xFFE2C08D), com.prism.music.ui.player.NOCT_QUALITY_LOSSLESS_DOT_COLOR)
        assertEquals(Color(0xFFDCE3EC), com.prism.music.ui.player.NOCT_QUALITY_PREMIUM_OPUS_DOT_COLOR)
        assertEquals(Color(0xFFEFE2CE).copy(alpha = 0.80f), com.prism.music.ui.player.NOCT_QUALITY_LOSSLESS_CODEC_COLOR)

        val opus774 = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(codec = "audio/opus", itag = 774, sampleRate = 48_000, streamBitrateKbps = 250),
        )!!
        assertEquals("OPUS 774", opus774.displayText)
        assertEquals("OPUS 774", opus774.compactDisplayText)
        assertTrue(opus774.isPremiumOpus)
        assertFalse(opus774.isLosslessOrHiRes)

        val opus774WithBitrate = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(codec = "audio/opus", itag = 774, sampleRate = 48_000, streamBitrateKbps = 250),
            showBitrate = true,
        )!!
        assertEquals("OPUS 774 · 250K", opus774WithBitrate.displayText)
        assertEquals("OPUS 774", opus774WithBitrate.compactDisplayText)

        val opus251 = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(codec = "opus", itag = 251, sampleRate = 48_000, streamBitrateKbps = 117),
        )!!
        assertEquals("OPUS 251", opus251.displayText)
        assertEquals("OPUS 251", opus251.compactDisplayText)
        assertFalse(opus251.isPremiumOpus)
        assertFalse(opus251.isLosslessOrHiRes)

        val opus251WithBitrate = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(codec = "opus", itag = 251, sampleRate = 48_000, streamBitrateKbps = 117),
            showBitrate = true,
        )!!
        assertEquals("OPUS 251 · 117K", opus251WithBitrate.displayText)
        assertEquals("OPUS 251", opus251WithBitrate.compactDisplayText)

        // Video resolution / codec must never be rendered below the scrubber
        val video1080 = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(codec = "opus", itag = 251, sampleRate = 48_000, streamBitrateKbps = 128),
            videoMode = true,
            videoHeight = 1080,
            videoCodecLabel = "VP9",
        )!!
        assertEquals("OPUS 251", video1080.displayText)
        assertEquals("", video1080.videoPrefix)
        assertFalse(video1080.displayText.contains("1080"))
        assertFalse(video1080.displayText.contains("VP9"))
        assertFalse(video1080.isLosslessOrHiRes)

        val aac140 = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(codec = "mp4a.40.2", itag = 140, sampleRate = 44_100, streamBitrateKbps = 129),
        )!!
        assertEquals("AAC 140", aac140.displayText)
        assertEquals(
            "AAC 140 · 129K",
            com.prism.music.ui.player.formatNoctAudioTelemetry(
                com.prism.music.playback.NerdStats(codec = "mp4a.40.2", itag = 140, sampleRate = 44_100, streamBitrateKbps = 129),
                showBitrate = true,
            ),
        )
        assertFalse(aac140.isLosslessOrHiRes)

        val mp3Local = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(source = "On this phone · MP3", codec = "audio/mpeg", sampleRate = 44_100, streamBitrateKbps = 320),
        )!!
        assertEquals("MP3", mp3Local.displayText)
        assertEquals(
            "MP3 · 320K",
            com.prism.music.ui.player.formatNoctAudioTelemetry(
                com.prism.music.playback.NerdStats(source = "On this phone · MP3", codec = "audio/mpeg", sampleRate = 44_100, streamBitrateKbps = 320),
                showBitrate = true,
            ),
        )
        assertFalse(mp3Local.isLosslessOrHiRes)

        val flac16 = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(source = "Lossless · FLAC", codec = "audio/flac", bitDepth = 16, sampleRate = 48_000, streamBitrateKbps = 980),
        )!!
        assertEquals("FLAC · 16/48", flac16.displayText)
        assertEquals("FLAC · 16/48", flac16.compactDisplayText)
        assertTrue(flac16.isLosslessOrHiRes)

        val flac24 = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(source = "Lossless · FLAC", codec = "audio/flac", bitDepth = 24, sampleRate = 96_000, streamBitrateKbps = 2840),
        )!!
        assertEquals("FLAC · 24/96", flac24.displayText)
        assertTrue(flac24.isLosslessOrHiRes)

        val alac16 = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(source = "Lossless · ALAC", codec = "alac", bitDepth = 16, sampleRate = 44_100, streamBitrateKbps = 910),
        )!!
        assertEquals("ALAC · 16/44.1", alac16.displayText)
        assertTrue(alac16.isLosslessOrHiRes)

        val wavNoBitrate = com.prism.music.ui.player.resolveNoctAudioQuality(
            com.prism.music.playback.NerdStats(source = "Lossless · WAV", codec = "audio/raw", bitDepth = 24, sampleRate = 96_000),
        )!!
        assertEquals("WAV · 24/96", wavNoBitrate.displayText)
        assertEquals("", wavNoBitrate.bitrateText)
        assertTrue(wavNoBitrate.isLosslessOrHiRes)

        assertNull(com.prism.music.ui.player.resolveNoctAudioQuality(com.prism.music.playback.NerdStats()))
        assertEquals("", com.prism.music.ui.player.formatNoctAudioTelemetry(com.prism.music.playback.NerdStats()))

        // 5. FLAC STREAMINFO / ALAC magic cookie bit depth inference
        val flacStreamInfo16 = ByteArray(34).also {
            it[12] = 0x00
            it[13] = 0xF0.toByte()
        }
        assertEquals(16, com.prism.music.playback.inferBitDepthFromInitData("audio/flac", listOf(flacStreamInfo16)))
        val flacHeader24 = ByteArray(42).also {
            it[0] = 'f'.code.toByte()
            it[1] = 'L'.code.toByte()
            it[2] = 'a'.code.toByte()
            it[3] = 'C'.code.toByte()
            it[20] = 0x01
            it[21] = 0x70
        }
        assertEquals(24, com.prism.music.playback.inferBitDepthFromInitData("flac", listOf(flacHeader24)))
        val alacCookie16 = ByteArray(24).also {
            it[4] = 0
            it[5] = 16
        }
        assertEquals(16, com.prism.music.playback.inferBitDepthFromInitData("audio/alac", listOf(alacCookie16)))
        val alacAtom24 = ByteArray(36).also {
            it[4] = 'a'.code.toByte()
            it[5] = 'l'.code.toByte()
            it[6] = 'a'.code.toByte()
            it[7] = 'c'.code.toByte()
            it[16] = 0
            it[17] = 24
        }
        assertEquals(24, com.prism.music.playback.inferBitDepthFromInitData("alac", listOf(alacAtom24)))

        // 6. Both portrait and wide players wire QualityLabel to Stats for nerds
        val srcRoot = java.io.File("src/main/java/com/prism/music").let {
            if (it.exists()) it else java.io.File("app/src/main/java/com/prism/music")
        }
        val nowPlaying = java.io.File(srcRoot, "ui/player/NowPlaying.kt").readText()
        val widePlayer = java.io.File(srcRoot, "ui/player/WidePlayer.kt").readText()
        assertTrue(nowPlaying.contains("QualityLabel("))
        assertTrue(nowPlaying.contains("toggleStats()"))
        assertTrue(widePlayer.contains("QualityLabel("))
        assertTrue(widePlayer.contains("PlayerPane.STATS"))
    }

    @Test
    fun noctOpticalGlassAnd3dGalleryLighting_enforcesCatchlightTopRimAndVignetteSpecs() {
        // 1. Elliptical Catchlight: center white@0.28f tapering smoothly to corners white@0.04f;
        //    SheetTopGlow extinguishes cleanly to 0.00f along vertical sides past top 12%
        assertEquals(0.28f, com.prism.music.ui.theme.obsidian.OBSIDIAN_CATCHLIGHT_PEAK_ALPHA, 0.001f)
        assertEquals(0.04f, com.prism.music.ui.theme.obsidian.OBSIDIAN_CATCHLIGHT_CORNER_ALPHA, 0.001f)
        assertEquals(0.12f, com.prism.music.ui.theme.obsidian.OBSIDIAN_SHEET_TOP_GLOW_HEIGHT_RATIO, 0.001f)

        val floatCenter = com.prism.music.ui.theme.obsidian.ellipticalCatchlightAlphaAt(
            com.prism.music.ui.theme.obsidian.ObsidianStrokeTier.FloatingGlass, uX = 0.50f, uY = 0.00f,
        )
        val floatCorner = com.prism.music.ui.theme.obsidian.ellipticalCatchlightAlphaAt(
            com.prism.music.ui.theme.obsidian.ObsidianStrokeTier.FloatingGlass, uX = 0.00f, uY = 0.00f,
        )
        assertEquals(0.28f, floatCenter, 0.005f)
        assertTrue("Expected corner catchlight near 0.04f, got $floatCorner", floatCorner in 0.02f..0.05f)
        assertTrue(floatCenter > floatCorner * 4f)

        val sheetCenter = com.prism.music.ui.theme.obsidian.ellipticalCatchlightAlphaAt(
            com.prism.music.ui.theme.obsidian.ObsidianStrokeTier.SheetTopGlow, uX = 0.50f, uY = 0.00f,
        )
        val sheetVerticalWall = com.prism.music.ui.theme.obsidian.ellipticalCatchlightAlphaAt(
            com.prism.music.ui.theme.obsidian.ObsidianStrokeTier.SheetTopGlow, uX = 0.00f, uY = 0.14f,
        )
        val sheetLowerWall = com.prism.music.ui.theme.obsidian.ellipticalCatchlightAlphaAt(
            com.prism.music.ui.theme.obsidian.ObsidianStrokeTier.SheetTopGlow, uX = 1.00f, uY = 0.50f,
        )
        assertEquals(0.28f, sheetCenter, 0.005f)
        assertEquals(0.00f, sheetVerticalWall, 0.001f)
        assertEquals(0.00f, sheetLowerWall, 0.001f)

        // 2. Gallery Pin-Spotlight Top Rim (0.5dp, white@0.10..0.12f top, <=0.05f silhouette) + Deep Ambient Shadow (#000000@0.65f, blur 36dp, offsetY 16dp)
        assertEquals(0.5.dp, com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_RIM_STROKE_WIDTH)
        assertTrue(com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_RIM_TOP_ALPHA in 0.10f..0.12f)
        assertTrue(com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_RIM_SILHOUETTE_ALPHA <= 0.05f)
        assertEquals(0.65f, com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_ALPHA, 0.001f)
        assertEquals(36.dp, com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_BLUR)
        assertEquals(16.dp, com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_SHADOW_OFFSET_Y)

        // 3. Album-Centered 3D Volumetric Backlight + #070709 Top/Bottom Vignette + 2% Film Grain
        assertEquals(Color(0xFF070709), com.prism.music.ui.theme.obsidian.OBSIDIAN_VIGNETTE_COLOR)
        assertEquals(0.80f, com.prism.music.ui.theme.obsidian.OBSIDIAN_VOLUMETRIC_CORE_WEIGHT, 0.001f)
        assertEquals(0.010f, com.prism.music.ui.theme.obsidian.OBSIDIAN_FILM_GRAIN_STRENGTH, 0.001f)
        assertTrue(com.prism.music.ui.theme.obsidian.OBSIDIAN_BACKDROP_AGSL.contains("uVignetteColor"))
        assertTrue(com.prism.music.ui.theme.obsidian.OBSIDIAN_BACKDROP_AGSL.contains("coreBloom"))
        assertTrue(com.prism.music.ui.theme.obsidian.OBSIDIAN_BACKDROP_AGSL.contains("filmGrain"))

        // TitaniumMoonlight and extracted palettes both concentrate volumetric orbs behind the album art
        val tm = ObsidianMoodPalette.TitaniumMoonlight
        assertEquals(0.50f, tm.orb1CenterX, 0.01f)
        assertTrue(tm.orb1CenterY in 0.28f..0.38f)
        assertTrue("Orb2 should hug artwork shoulder rather than bottom-right corner", tm.orb2CenterY <= 0.50f)
    }

    @Test
    fun noctSignatureMotionPhysicsAndDialHaptics_enforcesSpringsStaggerMorphAndDebounce() {
        // 1. Play / Pause Lighting & Weight Synchronization
        assertEquals(0.86f, com.prism.music.ui.player.NoctMotionPhysics.PAUSE_ART_SCALE, 0.001f)
        assertEquals(1.00f, com.prism.music.ui.player.NoctMotionPhysics.PLAY_ART_SCALE, 0.001f)
        val pauseSpring = com.prism.music.ui.player.NoctMotionPhysics.artScaleSpring(playing = false)
        assertEquals(0.85f, pauseSpring.dampingRatio, 0.001f)
        assertEquals(300f, pauseSpring.stiffness, 0.001f)
        val playSpring = com.prism.music.ui.player.NoctMotionPhysics.artScaleSpring(playing = true)
        assertEquals(0.72f, playSpring.dampingRatio, 0.001f)
        assertEquals(280f, playSpring.stiffness, 0.001f)

        assertEquals(1.00f, com.prism.music.ui.player.NoctMotionPhysics.targetBacklightIntensity(playing = true), 0.001f)
        assertEquals(0.65f, com.prism.music.ui.player.NoctMotionPhysics.targetBacklightIntensity(playing = false), 0.001f)
        assertTrue(
            com.prism.music.ui.player.NoctMotionPhysics.targetShadowIntensity(playing = false) <
                com.prism.music.ui.player.NoctMotionPhysics.targetShadowIntensity(playing = true),
        )
        assertTrue(
            "AGSL shader must expose uIntensity uniform for 0-recomposition pause dimming",
            com.prism.music.ui.theme.obsidian.OBSIDIAN_BACKDROP_AGSL.contains("uniform float uIntensity"),
        )

        // 2. 3-Beat Staggered Track Transition Choreography
        assertEquals(260, com.prism.music.ui.player.NoctMotionPhysics.TRACK_ART_DURATION_MS)
        assertEquals(0.96f, com.prism.music.ui.player.NoctMotionPhysics.TRACK_ART_START_SCALE, 0.001f)
        assertEquals(60, com.prism.music.ui.player.NoctMotionPhysics.TRACK_TEXT_STAGGER_MS)
        assertEquals(340, com.prism.music.ui.player.NoctMotionPhysics.TRACK_TEXT_DURATION_MS)
        assertEquals(6.dp, com.prism.music.ui.player.NoctMotionPhysics.TRACK_TEXT_RISE_DP)
        assertEquals(750, com.prism.music.ui.player.NoctMotionPhysics.TRACK_BACKDROP_DIMMER_MS)
        assertEquals(750, com.prism.music.ui.theme.obsidian.OBSIDIAN_PALETTE_DIMMER_MS)

        val midPalette = com.prism.music.ui.theme.obsidian.lerpObsidianMoodPalette(
            start = ObsidianMoodPalette.TitaniumMoonlight,
            stop = ObsidianMoodPalette.TitaniumMoonlight.copy(
                orb1CenterX = 0.70f,
                isTitaniumMoonlight = false,
            ),
            fraction = 0.5f,
        )
        assertEquals(0.60f, midPalette.orb1CenterX, 0.005f)

        // 3. Continuous Mini Player <-> Full Player Morphing Math
        val fromRect = androidx.compose.ui.geometry.Rect(16f, 800f, 64f, 848f)
        val toRect = androidx.compose.ui.geometry.Rect(32f, 120f, 368f, 456f)
        val midRect = com.prism.music.ui.player.NoctMotionPhysics.interpolateRect(fromRect, toRect, 0.5f)
        assertEquals(24f, midRect.left, 0.01f)
        assertEquals(460f, midRect.top, 0.01f)
        assertEquals(216f, midRect.right, 0.01f)
        assertEquals(652f, midRect.bottom, 0.01f)
        assertEquals(1f, com.prism.music.ui.player.NoctMotionPhysics.miniBarAlpha(0f), 0.001f)
        assertEquals(0f, com.prism.music.ui.player.NoctMotionPhysics.miniBarAlpha(1f), 0.001f)
        assertEquals(0f, com.prism.music.ui.player.NoctMotionPhysics.fullPlayerChromeAlpha(0f), 0.001f)
        assertEquals(1f, com.prism.music.ui.player.NoctMotionPhysics.fullPlayerChromeAlpha(1f), 0.001f)
        assertEquals(0f, com.prism.music.ui.player.CoverFlight.expansionFraction(), 0.001f)

        // 4. Restrained Hi-Fi Dial Haptics (PRIMITIVE_LOW_TICK @ 0.5f, 40~50ms debounce, lyric + edge detents)
        assertEquals(0.5f, com.prism.music.ui.theme.NOCT_DIAL_HAPTIC_SCALE, 0.001f)
        assertTrue(
            "Dial haptic debounce must be in 40..50ms",
            com.prism.music.ui.theme.NOCT_DIAL_HAPTIC_DEBOUNCE_MS in 40L..50L,
        )
        val debounce = com.prism.music.ui.theme.DialHapticDebounce(minIntervalMs = 45L)
        assertTrue(debounce.shouldTrigger(1000L))
        assertFalse("Rapid drag within 45ms must be debounced", debounce.shouldTrigger(1020L))
        assertFalse("44ms must still be debounced", debounce.shouldTrigger(1044L))
        assertTrue("45ms or more must allow next dial tick", debounce.shouldTrigger(1045L))

        val lyricMarks = com.prism.music.ui.player.NoctMotionPhysics.computeLyricBoundaryFractions(
            lineTimesMs = listOf(0L, 15_000L, 45_000L, 90_000L, 120_000L),
            durationMs = 120_000L,
        )
        assertEquals(listOf(0.125f, 0.375f, 0.75f), lyricMarks)

        // Crossing a lyric boundary triggers a single crisp detent
        assertTrue(
            com.prism.music.ui.player.NoctMotionPhysics.crossedDialDetent(0.10f, 0.14f, lyricMarks),
        )
        // Scrubbing within empty space between lyric lines stays completely silent
        assertFalse(
            com.prism.music.ui.player.NoctMotionPhysics.crossedDialDetent(0.15f, 0.30f, lyricMarks),
        )
        // Locking onto track start (0:00) or end (1.0) triggers once, never repeats while holding
        assertTrue(
            com.prism.music.ui.player.NoctMotionPhysics.crossedDialDetent(0.02f, 0.0f, lyricMarks),
        )
        assertFalse(
            com.prism.music.ui.player.NoctMotionPhysics.crossedDialDetent(0.0f, 0.0f, lyricMarks),
        )
        assertTrue(
            com.prism.music.ui.player.NoctMotionPhysics.crossedDialDetent(0.98f, 1.0f, lyricMarks),
        )
        assertFalse(
            com.prism.music.ui.player.NoctMotionPhysics.crossedDialDetent(1.0f, 1.0f, lyricMarks),
        )
    }

    @Test
    fun noctFullRebrandingSplashLoadingAndEqualizer_enforcesBrandIconSplashAndMicroObjects() {
        // 1. Brand identity default & backward-compatible migration
        assertEquals(
            com.prism.music.custom.AppBrandName.NOCT,
            com.prism.music.custom.AppBrandName.fromKey(null),
        )
        assertEquals(
            com.prism.music.custom.AppBrandName.NOCT,
            com.prism.music.custom.AppBrandName.fromKey("prism"),
        )
        assertEquals(
            com.prism.music.custom.AppBrandName.NOCT,
            com.prism.music.custom.AppBrandName.fromKey("noct"),
        )
        assertEquals("NOCT", com.prism.music.custom.AppBrandName.NOCT.label)

        // Strings.applyBrand normalizes legacy Prism / YT Music copy to NOCT while protecting upstream attribution & YouTube Music
        Strings.setBrand(com.prism.music.custom.AppBrandName.NOCT)
        assertEquals("Open in NOCT", Strings.applyBrand("Open in Prism"))
        assertEquals("NOCT audio engine", Strings.applyBrand("YT Music audio engine"))
        assertEquals(
            "Sign in with YouTube Music",
            Strings.applyBrand("Sign in with YouTube Music"),
        )
        assertEquals(
            "Based on Original Prism (Yigder/Prism)",
            Strings.applyBrand("Based on Original Prism (Yigder/Prism)"),
        )

        // 2. Signature NOCT Obsidian launcher icon preset is #1 default with legacy "default" migration
        assertEquals(
            com.prism.music.custom.CustomAppIconPreset.NOCT_OBSIDIAN,
            com.prism.music.custom.CustomAppIconPreset.entries.first(),
        )
        assertEquals(
            ".MainActivity",
            com.prism.music.custom.CustomAppIconPreset.NOCT_OBSIDIAN.alias,
        )
        assertEquals(
            com.prism.music.custom.CustomAppIconPreset.NOCT_OBSIDIAN,
            com.prism.music.custom.CustomAppIconPreset.fromKey("default"),
        )
        assertEquals(
            com.prism.music.custom.CustomAppIconPreset.NOCT_OBSIDIAN,
            com.prism.music.custom.CustomAppIconPreset.fromKey(null),
        )

        // 3. 0.4s non-blocking breathing silver ring splash timing
        assertEquals(400, com.prism.music.ui.theme.obsidian.NOCT_SPLASH_DURATION_MS)
        assertEquals(
            com.prism.music.ui.theme.obsidian.NOCT_SPLASH_DURATION_MS,
            com.prism.music.ui.theme.obsidian.NOCT_SPLASH_BLOOM_MS +
                com.prism.music.ui.theme.obsidian.NOCT_SPLASH_FADEOUT_MS,
        )

        // 4. Signature ultra-fine 1.5dp silver loading ring
        assertEquals(1.5.dp, com.prism.music.ui.theme.obsidian.NOCT_LOADING_RING_STROKE)
        assertEquals(Color(0xFFE6E6EE), com.prism.music.ui.theme.obsidian.NOCT_SILVER_RING_COLOR)

        // 5. 3-bar sine-wave micro-equalizer settles cleanly on pause and stays bounded while playing
        assertEquals(3, com.prism.music.ui.theme.obsidian.NOCT_EQ_BAR_COUNT)
        for (bar in 0 until com.prism.music.ui.theme.obsidian.NOCT_EQ_BAR_COUNT) {
            val pausedHeight = com.prism.music.ui.theme.obsidian.noctEqualizerBarHeight(
                barIndex = bar,
                phaseRad = 1.7f,
                activeFactor = 0f,
            )
            assertEquals(
                com.prism.music.ui.theme.obsidian.NOCT_EQ_PAUSED_HEIGHTS[bar],
                pausedHeight,
                0.001f,
            )
            val activeHeight = com.prism.music.ui.theme.obsidian.noctEqualizerBarHeight(
                barIndex = bar,
                phaseRad = 1.7f,
                activeFactor = 1f,
            )
            assertTrue("Expected active bar height in 0.24..1.0, got $activeHeight", activeHeight in 0.24f..1.00f)
        }
    }

    @Test
    fun realDeviceHotfix_enforcesBrandMigrationSynchronousMorphAndPauseScale() {
        // 1. One-time upgrade migration resets legacy YT Music prefs to NOCT + NOCT_OBSIDIAN once,
        //    and preserves explicit manual selections afterwards.
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = ctx.getSharedPreferences("star_app_icon_prefs", android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putString("selected_app_brand", "yt_music")
            .putString("selected_app_icon", "ytm")
            .remove(com.prism.music.custom.CustomAppIconHelper.KEY_NOCT_REBRAND_MIGRATED_V1)
            .commit()

        com.prism.music.custom.CustomAppIconHelper.init(ctx)
        assertEquals(com.prism.music.custom.AppBrandName.NOCT, com.prism.music.custom.CustomAppIconHelper.currentBrandFlow.value)
        assertEquals(com.prism.music.custom.CustomAppIconPreset.NOCT_OBSIDIAN, com.prism.music.custom.CustomAppIconHelper.currentPresetFlow.value)
        assertTrue(prefs.getBoolean(com.prism.music.custom.CustomAppIconHelper.KEY_NOCT_REBRAND_MIGRATED_V1, false))

        // After migration flag is set, explicit user choice is respected on subsequent launches
        prefs.edit().putString("selected_app_brand", "yt_music").commit()
        com.prism.music.custom.CustomAppIconHelper.init(ctx)
        assertEquals(com.prism.music.custom.AppBrandName.YT_MUSIC, com.prism.music.custom.CustomAppIconHelper.currentBrandFlow.value)
        // Restore default brand for clean test state
        prefs.edit().putString("selected_app_brand", "noct").commit()
        com.prism.music.custom.CustomAppIconHelper.init(ctx)

        // 2. Synchronous CoverFlight open/close morph arming freezes resting mini rect at frame 0
        com.prism.music.ui.player.CoverFlight.resetForTest()
        val restingMini = androidx.compose.ui.geometry.Rect(16f, 820f, 60f, 864f)
        val restingBar = androidx.compose.ui.geometry.Rect(12f, 810f, 380f, 874f)
        com.prism.music.ui.player.CoverFlight.mini = restingMini
        com.prism.music.ui.player.CoverFlight.miniBar = restingBar
        assertTrue(com.prism.music.ui.player.CoverFlight.beginOpenMorph("song_123"))
        assertTrue(com.prism.music.ui.player.CoverFlight.isMorphing)
        assertTrue(com.prism.music.ui.player.CoverFlight.flying)
        assertEquals(0f, com.prism.music.ui.player.CoverFlight.expansionFraction(), 0.001f)
        assertEquals(restingMini, com.prism.music.ui.player.CoverFlight.frozenMini)
        assertEquals(restingBar, com.prism.music.ui.player.CoverFlight.frozenMiniBar)
        com.prism.music.ui.player.CoverFlight.resetForTest()

        // 3. Play/Pause artwork scale returns 0.86f on pause and 1.00f on play
        assertEquals(0.86f, com.prism.music.ui.player.pausedCoverScale(playing = false, shrinkWhenPaused = true, ownReduceMotion = false, fullWidth = false), 0.001f)
        assertEquals(1.00f, com.prism.music.ui.player.pausedCoverScale(playing = true, shrinkWhenPaused = true, ownReduceMotion = false, fullWidth = false), 0.001f)
    }

    @Test
    fun comprehensiveAuditStabilization_enforcesInputFocusUnifiedMorphLegacyPhaseSkipAndCleanSettings() {
        // 1. CoverFlight.clearMorph() disarms morph flags while preserving resting mini coordinates
        com.prism.music.ui.player.CoverFlight.resetForTest()
        val restingMini = androidx.compose.ui.geometry.Rect(16f, 820f, 60f, 864f)
        val restingBar = androidx.compose.ui.geometry.Rect(12f, 810f, 380f, 874f)
        com.prism.music.ui.player.CoverFlight.mini = restingMini
        com.prism.music.ui.player.CoverFlight.miniBar = restingBar
        assertTrue(com.prism.music.ui.player.CoverFlight.beginOpenMorph("song_audit"))
        assertTrue(com.prism.music.ui.player.CoverFlight.isMorphing)
        com.prism.music.ui.player.CoverFlight.clearMorph()
        assertFalse(com.prism.music.ui.player.CoverFlight.isMorphing)
        assertEquals(restingMini, com.prism.music.ui.player.CoverFlight.mini)
        assertEquals(restingBar, com.prism.music.ui.player.CoverFlight.miniBar)
        com.prism.music.ui.player.CoverFlight.resetForTest()

        val root = java.io.File("src/main/java/com/prism/music")

        // 2. ObsidianTextField BasicTextField fills max width so empty-field taps focus reliably
        val obsidianComponents = java.io.File(root, "ui/theme/obsidian/ObsidianComponents.kt").readText()
        assertTrue(
            "ObsidianTextField BasicTextField must include Modifier.fillMaxWidth()",
            obsidianComponents.contains("BasicTextField(\n                    value = value,\n                    onValueChange = onValueChange,\n                    modifier = Modifier.fillMaxWidth(),"),
        )

        // 3. Legacy PlayerYourWay removed and PlayerPart.QUALITY not exposed in PlayerParts
        val playerParts = java.io.File(root, "ui/screens/settings/PlayerParts.kt").readText()
        assertFalse(playerParts.contains("PlayerPart.QUALITY"))
        assertFalse(java.io.File(root, "ui/screens/PlayerYourWay.kt").exists())

        // 4. API < 33 obsidianBackdropLegacy evaluates paletteProvider strictly in Draw phase (0 recompositions)
        val backdropRenderer = java.io.File(root, "ui/theme/obsidian/ObsidianBackdropRenderer.kt").readText()
        assertTrue(backdropRenderer.contains("private fun Modifier.obsidianBackdropLegacy(\n    paletteProvider: () -> ObsidianMoodPalette,"))
        assertFalse(backdropRenderer.contains("palette = paletteProvider?.invoke()"))

        // 5. MainActivity routes secondary open/close points through unified openPlayer/closePlayer gateway
        val mainActivity = java.io.File(root, "MainActivity.kt").readText()
        assertFalse(mainActivity.contains("openPlayer = { playerOpen = true }"))
        assertFalse(mainActivity.contains("c.player.showPlayer.collect { playerOpen = true }"))
        assertFalse(mainActivity.contains("onLeave = { playerOpen = false }"))
        assertTrue(mainActivity.contains("CoverFlight.clearMorph()"))

        // 6. WidePlayer parity (OLED dimmer^3 backlight + commentsOpen + commentsSupported guard)
        val widePlayer = java.io.File(root, "ui/player/WidePlayer.kt").readText()
        assertTrue(widePlayer.contains("wideVis() * (d * d * d).coerceIn(0f, 1f)"))
        assertTrue(widePlayer.contains("commentsOpen = commentsOpen && commentsSupported"))

        // 7. NowPlaying guards YouTube comments on unsupported tracks & clears CoverFlight on panel-open close
        val nowPlaying = java.io.File(root, "ui/player/NowPlaying.kt").readText()
        assertTrue(nowPlaying.contains("val commentsSupported = !song.isLocal && !song.isLive && !song.isRss && !song.isEpisode"))
        assertTrue(nowPlaying.contains("if (!commentsSupported) showComments = false"))
        assertTrue(nowPlaying.contains("val flightTarget = !coverAway"))

        // 8. Zero remaining active Material LinearProgressIndicator calls across UI
        val checkedFiles = listOf(
            "custom/YouTubeCommentsSheet.kt",
            "custom/AiReplayReportCard.kt",
            "custom/PlaylistAiPreprocessManager.kt",
            "custom/PlaylistLyricsRefineManager.kt",
            "ui/screens/settings/BackupAboutParts.kt",
            "ui/tour/Coach.kt",
        )
        for (rel in checkedFiles) {
            val txt = java.io.File(root, rel).readText()
            assertFalse("Expected NoctLinearProgressBar instead of LinearProgressIndicator in $rel", txt.contains("LinearProgressIndicator("))
            assertTrue("Expected NoctLinearProgressBar in $rel", txt.contains("NoctLinearProgressBar("))
        }
    }

    @Test
    fun noctFinalQa_enforcesCleanBrandSwitchingZeroMaterialIndicatorsAndRepoCompatibility() {
        // 1. Brand switching & description integrity
        try {
            Strings.setBrand(com.prism.music.custom.AppBrandName.NOCT)
            assertTrue(com.prism.music.custom.AppBrandName.YT_MUSIC.description.contains("YT Music"))
            assertTrue(com.prism.music.custom.CustomAppIconPreset.YTM.description.contains("YT Music"))
            assertEquals("원본 Prism 출처", Strings.applyBrand("원본 Prism 출처"))
            assertEquals("오픈소스 Prism 기반", Strings.applyBrand("오픈소스 Prism 기반"))

            Strings.setBrand(com.prism.music.custom.AppBrandName.YT_MUSIC)
            assertEquals("YT Music Obsidian", Strings.applyBrand("NOCT Obsidian"))
            assertEquals("YT Music 옵시디언", Strings.applyBrand("NOCT 옵시디언"))
            assertEquals("YT Music", Strings.applyBrand("Noct"))
            assertEquals("원본 Prism 출처", Strings.applyBrand("원본 Prism 출처"))
            assertEquals("오픈소스 Prism 기반", Strings.applyBrand("오픈소스 Prism 기반"))
        } finally {
            Strings.setBrand(com.prism.music.custom.AppBrandName.NOCT)
        }

        val root = java.io.File("src/main/java/com/prism/music")
        val customIconUi = java.io.File(root, "custom/CustomAppIconUi.kt").readText()
        assertFalse(
            "AppBrandCard must not pass brand.label through trBi()",
            customIconUi.contains("trBi(\"%s (시그니처)\", \"%s (Signature)\", brand.label)"),
        )

        // 2. XML strings & NOCT onboarding copy integrity
        val enStrings = java.io.File("src/main/res/values/strings.xml").readText()
        val koStrings = java.io.File("src/main/res/values-ko/strings.xml").readText()
        assertTrue(enStrings.contains("<string name=\"widget_open\">Open NOCT</string>"))
        assertTrue(koStrings.contains("<string name=\"widget_open\">NOCT 열기</string>"))

        val welcomeLooksSubMatch = Regex("<string name=\"welcome_line_looks_sub\">(.*?)</string>").find(enStrings)
        assertTrue("welcome_line_looks_sub must exist in values/strings.xml", welcomeLooksSubMatch != null)
        val brandedWelcomeLooksSub = Strings.applyBrand(welcomeLooksSubMatch!!.groupValues[1])
        assertFalse("welcome_line_looks_sub must not contain NOCT/NOCT", brandedWelcomeLooksSub.contains("NOCT/NOCT"))
        assertFalse("welcome_line_looks_sub must not contain Prism", brandedWelcomeLooksSub.contains("Prism"))

        // 3. Repository & release metadata point to star123456789k/NOCT
        assertEquals("star123456789k/NOCT", com.prism.music.data.UpdateChecker.REPO)
        assertEquals("Prism-release.apk", com.prism.music.data.UpdateChecker.RELEASE_APK_NAME)
        assertEquals("https://github.com/star123456789k/NOCT", com.prism.music.ui.screens.FORK_SOURCE_URL)

        // 4. Zero active CircularProgressIndicator / LinearProgressIndicator imports or calls in app/src/main/java
        val javaFiles = java.io.File("src/main/java").walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        assertTrue(javaFiles.isNotEmpty())
        for (file in javaFiles) {
            if (file.name == "NoctBrandComponents.kt") continue
            val content = file.readText()
            assertFalse(
                "Unexpected CircularProgressIndicator reference in ${file.path}",
                content.contains("CircularProgressIndicator"),
            )
            assertFalse(
                "Unexpected LinearProgressIndicator reference in ${file.path}",
                content.contains("LinearProgressIndicator"),
            )
        }

        // 5. Nocturne Eclipse (evenOdd Boolean Subtract crescent optical ring, zero center dot, zero glow smudge)
        val bgIconXml = java.io.File("src/main/res/drawable/ic_launcher_background.xml").readText()
        val fgIconXml = java.io.File("src/main/res/drawable/ic_launcher_foreground.xml").readText()
        val monoIconXml = java.io.File("src/main/res/drawable/ic_launcher_monochrome.xml").readText()
        val notifIconXml = java.io.File("src/main/res/drawable/ic_notification.xml").readText()
        assertTrue(bgIconXml.contains("#FF09090B"))
        assertFalse("Background must not contain blurry radial glow smudge", bgIconXml.contains("radial"))
        assertTrue(fgIconXml.contains("Nocturne Eclipse"))
        assertTrue(fgIconXml.contains("android:fillType=\"evenOdd\""))
        assertTrue(fgIconXml.contains("#FF060608"))
        assertFalse(fgIconXml.contains("Folded-Platinum 'N' Monogram"))
        assertFalse(fgIconXml.contains("concentric micro-grooves"))
        assertTrue(monoIconXml.contains("Nocturne Eclipse"))
        assertTrue(monoIconXml.contains("android:fillType=\"evenOdd\""))
        assertFalse(monoIconXml.contains("android:strokeWidth"))
        assertFalse(monoIconXml.contains("Architectural 'N' Monogram"))
        assertTrue(notifIconXml.contains("Nocturne Eclipse"))
        assertTrue(notifIconXml.contains("android:fillType=\"evenOdd\""))
        assertFalse(notifIconXml.contains("android:strokeWidth"))
        assertFalse(notifIconXml.contains("The Prism mark"))

        // 6. Compatibility invariant: applicationId and package namespace remain preserved
        val buildGradle = java.io.File("build.gradle.kts").readText()
        assertTrue(buildGradle.contains("namespace = \"com.prism.music\""))
        assertTrue(buildGradle.contains("applicationId = \"com.star.prism\""))
        assertTrue(root.isDirectory)
    }

    @Test
    fun noctFinalGraduationPass_enforcesPlaylistHeroTypographyIconsMonochromeAndTopRim() {
        val root = java.io.File("src/main/java/com/prism/music")

        // 1. Playlist VL prefix normalization & legacy baked-cover hero synthesis (no title overlap + seamless melt)
        assertEquals(
            listOf("VLPL123", "PL123"),
            com.prism.music.data.PlaylistCovers.candidateKeys("VLPL123"),
        )
        assertEquals(
            listOf("PL123", "VLPL123"),
            com.prism.music.data.PlaylistCovers.candidateKeys("PL123"),
        )
        assertEquals(listOf("liked"), com.prism.music.data.PlaylistCovers.candidateKeys("liked"))

        val legacySynth = com.prism.music.ui.screens.synthesizedHeroSpecForLegacyCover("VL_JPOP_M", palette = null)
        assertEquals("", legacySynth.title)
        assertEquals("", legacySynth.subtitle)
        assertEquals(com.prism.music.custom.CoverTitlePlacement.NONE.name, legacySynth.placementName)

        val collectionScreen = java.io.File(root, "ui/screens/CollectionScreen.kt").readText()
        assertTrue(collectionScreen.contains("ObsidianCollectionBackdrop("))
        assertTrue(collectionScreen.contains("if (dark) ObsidianCollectionBackdrop(palette, heroHeight, heroScroll, m)"))
        assertFalse(collectionScreen.contains("ambientFallback = { m -> FrostedBackdrop("))

        val backupKt = java.io.File(root, "data/Backup.kt").readText()
        assertTrue(backupKt.contains("\"playlist_cover_specs\""))
        assertTrue(backupKt.contains("\"playlist_cover_hero_bg\""))

        // 2. NOCT brand card cleanly separates title "NOCT" from "시그니처 · 적용됨"
        val customIconUi = java.io.File(root, "custom/CustomAppIconUi.kt").readText()
        assertFalse(customIconUi.contains("\"\${brand.label} ("))
        assertTrue(customIconUi.contains("시그니처 · 적용됨"))

        // 3. Global typography guards: Geist Mono strictly isolated to Latin/ASCII; Instrument Serif on Latin artists
        val typo = ObsidianTypography.create()
        assertTrue(ObsidianTypography.isPureTechnicalMonoText("REWIND 2026"))
        assertTrue(ObsidianTypography.isPureTechnicalMonoText("00:00"))
        assertFalse(ObsidianTypography.isPureTechnicalMonoText("나의 1위 곡"))
        assertFalse(ObsidianTypography.isPureTechnicalMonoText("지금 재생 중"))
        assertEquals(com.prism.music.ui.theme.obsidian.ObsidianFonts.TechnicalMono, typo.microStyleFor("SAVE").fontFamily)
        assertNotEquals(com.prism.music.ui.theme.obsidian.ObsidianFonts.TechnicalMono, typo.microStyleFor("나의 1위 곡").fontFamily)

        assertEquals("editorial", com.prism.music.ui.theme.ArtistTypography.forArtist("ar1", "Rock", 5_000_000L, name = "King Gnu").key)
        assertEquals("standard", com.prism.music.ui.theme.ArtistTypography.forArtist("ar2", "Pop", 5_000_000L, name = "아이유").key)
        assertEquals("standard", com.prism.music.ui.theme.ArtistTypography.forArtist("ar3", "Pop", 5_000_000L, name = "米津玄師").key)

        // 4. Lyrics icon separated from Comment speech bubble
        val lyricsSvg = java.io.File("../design/icons/Lyrics.svg").let {
            if (it.exists()) it else java.io.File("design/icons/Lyrics.svg")
        }
        if (lyricsSvg.exists()) {
            val svgText = lyricsSvg.readText()
            assertFalse("Lyrics.svg must not draw a speech bubble path", svgText.contains("3.25V17"))
            assertTrue(svgText.contains("M4.5 7h15"))
        }

        // 5. Account default brown-avatar guard & achromatic UI enforcement + flush MixCover scrim
        assertTrue(com.prism.music.ui.screens.isGoogleDefaultAvatarUrl(null))
        assertTrue(com.prism.music.ui.screens.isGoogleDefaultAvatarUrl("https://lh3.googleusercontent.com/a/default-user=s96-c"))
        assertFalse(com.prism.music.ui.screens.isGoogleDefaultAvatarUrl("https://lh3.googleusercontent.com/a/ACg8ocRealPhotoToken123=s96-c"))

        assertTrue(com.prism.music.ui.theme.PrismTokens.white)
        val themeKt = java.io.File(root, "ui/theme/Theme.kt").readText()
        assertTrue(themeKt.contains("val white = true"))
        val aiTransUi = java.io.File(root, "custom/AiTranslationSettingsUi.kt").readText()
        assertFalse(aiTransUi.contains("androidx.compose.material3.Switch"))
        val forYouScreens = java.io.File(root, "ui/screens/ForYouScreens.kt").readText()
        assertFalse(forYouScreens.contains("PrismTokens.spectrum))"))

        // 6. Pitch-black album cover 0.5dp top pin-light rim placed outside/before clip & enabled in heroMode
        val nowPlaying = java.io.File(root, "ui/player/NowPlaying.kt").readText()
        assertTrue(nowPlaying.contains(".obsidianArtworkTopRim("))
        assertTrue(nowPlaying.contains("isHighLuminanceArtwork = rawObsidianMood.isHighLuminanceArtwork"))
        assertTrue(nowPlaying.indexOf(".obsidianArtworkTopRim(") < nowPlaying.indexOf(".clip(artShape)"))
        assertTrue(nowPlaying.contains(".obsidianHeroTopPinRim("))
        assertEquals(0.12f, com.prism.music.ui.theme.obsidian.OBSIDIAN_GALLERY_PINLIGHT_TOP_ALPHA, 0.001f)
    }

    @Test
    fun miniLyricsBeatSyncScrollAndHomeReplayToggleWorkEndToEnd() {
        // 1. Mini lyrics progress calculation & beat-synced horizontal scroll target
        val line1 = com.prism.music.data.lyrics.LyricLine(
            timeMs = 1_000L,
            text = "A very long lyric line that overflows the mini strip viewport",
            endMs = 5_000L,
        )
        val lines = listOf(line1)
        val startProgress = com.prism.music.ui.player.lyricLineProgress(lines, 0, line1, 1_000L, emptyList())
        val midProgress = com.prism.music.ui.player.lyricLineProgress(lines, 0, line1, 3_000L, emptyList())
        val endProgress = com.prism.music.ui.player.lyricLineProgress(lines, 0, line1, 5_000L, emptyList())
        assertEquals(0f, startProgress, 0.001f)
        assertTrue(midProgress in 0.45f..0.60f)
        assertEquals(1f, endProgress, 0.001f)

        // Short line does not scroll horizontally; overflowing line tracks forward monotonically
        assertEquals(0f, com.prism.music.ui.player.lyricScrollTargetPx(midProgress, contentWidthPx = 280, viewportWidthPx = 320), 0.001f)
        val scrollStart = com.prism.music.ui.player.lyricScrollTargetPx(0f, contentWidthPx = 640, viewportWidthPx = 300)
        val scrollMid = com.prism.music.ui.player.lyricScrollTargetPx(0.6f, contentWidthPx = 640, viewportWidthPx = 300)
        val scrollEnd = com.prism.music.ui.player.lyricScrollTargetPx(1f, contentWidthPx = 640, viewportWidthPx = 300)
        assertEquals(0f, scrollStart, 0.001f)
        assertTrue(scrollMid > 0f && scrollMid < 340f)
        assertEquals(340f, scrollEnd, 0.001f)

        // CurrentLyricStrip uses ProgressScrollingLyricRow by default (stripTwoLines = false) and shows the right chevron arrow
        assertFalse(com.prism.music.data.prefs.LyricsPrefs().stripTwoLines)
        val root = java.io.File("app/src/main/java/com/prism/music").let {
            if (it.exists()) it else java.io.File("src/main/java/com/prism/music")
        }
        val playerLyrics = java.io.File(root, "ui/player/PlayerLyrics.kt").readText()
        assertTrue(playerLyrics.contains("ProgressScrollingLyricRow("))
        assertTrue(playerLyrics.contains("showArrow: Boolean = true"))
        assertTrue(playerLyrics.contains("StripRow(onClick, note = instrumental, rtl = rtl, centered = centered, showArrow = showArrow)"))

        // 2. Home Replay preview can be toggled ON/OFF & rendered in HomeScreen
        assertTrue(com.prism.music.data.prefs.HomeSections.defaults.any { it.key == com.prism.music.data.prefs.HomeSections.REPLAY })
        val turnedOn = com.prism.music.ui.screens.settings.withReplayOnHome(
            com.prism.music.data.prefs.HomeSections.initial,
            on = true,
        )
        assertTrue(turnedOn.first { it.key == com.prism.music.data.prefs.HomeSections.REPLAY }.visible)
        val turnedOff = com.prism.music.ui.screens.settings.withReplayOnHome(turnedOn, on = false)
        assertFalse(turnedOff.first { it.key == com.prism.music.data.prefs.HomeSections.REPLAY }.visible)

        val homeScreen = java.io.File(root, "ui/screens/HomeScreen.kt").readText()
        assertTrue(homeScreen.contains("HomeSections.REPLAY -> ReplaySection(cfg, recap)"))
        assertTrue(homeScreen.contains("rememberRecapCard(wanted = layout.any { it.key == HomeSections.REPLAY })"))
    }

    @Test
    fun noctFinalThreePolish_highContrastIconSequentialLyricsMarqueeFadeAndFlatAvatarGuard() {
        val resRoot = java.io.File("src/main/res").let {
            if (it.exists()) it else java.io.File("app/src/main/res")
        }
        val srcRoot = java.io.File("src/main/java/com/prism/music").let {
            if (it.exists()) it else java.io.File("app/src/main/java/com/prism/music")
        }

        // 1. Nocturne Eclipse brand mark (exact Boolean Subtract evenOdd crescent, #060608 core, 0 center dots, 0 blurry glows)
        val fgXml = java.io.File(resRoot, "drawable/ic_launcher_foreground.xml").readText()
        assertTrue(fgXml.contains("Nocturne Eclipse"))
        assertTrue(fgXml.contains("android:fillType=\"evenOdd\""))
        assertTrue(fgXml.contains("A22,22"))
        assertTrue(fgXml.contains("A19.8,19.8"))
        assertTrue(fgXml.contains("55.54,35.74"))
        assertTrue(fgXml.contains("#FF060608"))
        assertTrue(fgXml.contains("#FFFFFFFF"))
        assertTrue(fgXml.contains("#1FFFFFFF"))
        assertFalse("Foreground must not contain 360-degree stroke ring", fgXml.contains("android:strokeWidth"))
        assertFalse("Foreground must not contain blurry radial glow smudge", fgXml.contains("android:type=\"radial\""))
        assertFalse("Foreground must not contain center dot", fgXml.contains("pin-light"))
        val densities = listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
        for (d in densities) {
            assertTrue("Missing mipmap-$d/ic_launcher.png", java.io.File(resRoot, "mipmap-$d/ic_launcher.png").length() > 1_000)
            assertTrue("Missing mipmap-$d/ic_launcher_round.png", java.io.File(resRoot, "mipmap-$d/ic_launcher_round.png").length() > 1_000)
        }
        assertEquals(Color(0xFF09090B), com.prism.music.ui.theme.obsidian.NOCT_ECLIPSE_BG_COLOR)
        assertEquals(Color(0xFF060608), com.prism.music.ui.theme.obsidian.NOCT_ECLIPSE_CORE_COLOR)
        assertEquals(22.0f / 72.0f, com.prism.music.ui.theme.obsidian.NOCT_ECLIPSE_OUTER_RADIUS_RATIO, 0.0001f)
        assertEquals(0.90f, com.prism.music.ui.theme.obsidian.NOCT_ECLIPSE_INNER_RADIUS_RATIO, 0.0001f)
        assertEquals(0.07f, com.prism.music.ui.theme.obsidian.NOCT_ECLIPSE_INNER_OFFSET_RATIO, 0.0001f)
        assertEquals(0.12f, com.prism.music.ui.theme.obsidian.NOCT_ECLIPSE_RING_END_ALPHA, 0.0001f)
        val brandComp = java.io.File(srcRoot, "ui/theme/obsidian/NoctBrandComponents.kt").readText()
        assertTrue(brandComp.contains("fun NocturneEclipseMark("))
        assertTrue(brandComp.contains("eclipseRingBrush"))
        assertFalse("Splash overlay must remove legacy uniform rimRingBrush", brandComp.contains("rimRingBrush"))
        assertFalse("Splash overlay must remove legacy centerDotBrush", brandComp.contains("centerDotBrush"))
        assertFalse("Splash overlay must remove legacy centerAuraBrush", brandComp.contains("centerAuraBrush"))
        assertFalse("Splash overlay must remove legacy haloBrush", brandComp.contains("haloBrush"))
        val customIconUi = java.io.File(srcRoot, "custom/CustomAppIconUi.kt").readText()
        assertTrue(customIconUi.contains("NocturneEclipseMark("))

        // 2. Sequential lyrics swap (100ms fast exit -> 60ms delay + 220ms NoctSilkEasing enter) & 16dp marquee fade
        assertEquals(100, com.prism.music.ui.player.NOCT_LYRIC_SWAP_EXIT_MS)
        assertEquals(220, com.prism.music.ui.player.NOCT_LYRIC_SWAP_ENTER_MS)
        assertEquals(60, com.prism.music.ui.player.NOCT_LYRIC_SWAP_ENTER_DELAY_MS)
        val playerLyrics = java.io.File(srcRoot, "ui/player/PlayerLyrics.kt").readText()
        assertTrue(playerLyrics.contains("noctSequentialLyricTransition(clipSize = false)"))

        assertEquals(16.dp, com.prism.music.ui.theme.obsidian.OBSIDIAN_MARQUEE_EDGE_FADE_WIDTH)
        assertEquals(0f to 0f, com.prism.music.ui.theme.obsidian.computeMarqueeEdgeFades(overflowing = false, marqueeEnabled = true, scrollFadeProgress = 1f))
        assertEquals(0f to 0f, com.prism.music.ui.theme.obsidian.computeMarqueeEdgeFades(overflowing = true, marqueeEnabled = false, scrollFadeProgress = 1f))
        assertEquals(0f to 1f, com.prism.music.ui.theme.obsidian.computeMarqueeEdgeFades(overflowing = true, marqueeEnabled = true, scrollFadeProgress = 0f, rtl = false))
        assertEquals(1f to 1f, com.prism.music.ui.theme.obsidian.computeMarqueeEdgeFades(overflowing = true, marqueeEnabled = true, scrollFadeProgress = 1f, rtl = false))
        assertEquals(1f to 0f, com.prism.music.ui.theme.obsidian.computeMarqueeEdgeFades(overflowing = true, marqueeEnabled = true, scrollFadeProgress = 0f, rtl = true))

        val playerControls = java.io.File(srcRoot, "ui/player/PlayerControls.kt").readText()
        val components = java.io.File(srcRoot, "ui/components/Components.kt").readText()
        assertTrue(playerControls.contains(".obsidianMarqueeEdgeFade("))
        assertTrue(components.contains(".obsidianMarqueeEdgeFade("))

        // 3. Flat 2-3 color Google/YouTube default avatar detection (shoulders touching bottom edge + any Material hue)
        val sz = 48
        fun argb(r: Int, g: Int, b: Int, a: Int = 255): Int =
            ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

        // (a) Classic muddy-brown Google default person silhouette whose shoulders touch the bottom edge
        val brownSilhouette = IntArray(sz * sz) { idx ->
            val x = idx % sz
            val y = idx / sz
            val headDist = kotlin.math.hypot((x - 24).toDouble(), (y - 17).toDouble())
            val shoulderDist = kotlin.math.hypot((x - 24).toDouble() / 1.45, (y - 45).toDouble())
            when {
                headDist <= 7.5 || shoulderDist <= 14.0 -> argb(215, 204, 200) // light tan silhouette touching bottom
                else -> argb(121, 85, 72) // #795548 flat brown background
            }
        }
        assertTrue(
            "Brown default silhouette with bottom shoulders must be detected",
            com.prism.music.ui.screens.isFlatDefaultAvatarPixels(brownSilhouette, sz, sz),
        )

        // (b) Non-brown Material flat initial-letter avatar (teal #00695C + white 'K')
        val tealInitial = IntArray(sz * sz) { idx ->
            val x = idx % sz
            val y = idx / sz
            val isLetter = (x in 18..21 && y in 14..34) || (x in 22..30 && kotlin.math.abs((y - 24) - (x - 22)) <= 2)
            if (isLetter) argb(255, 255, 255) else argb(0, 105, 92)
        }
        assertTrue(
            "Flat Material initial-letter avatar must be detected",
            com.prism.music.ui.screens.isFlatDefaultAvatarPixels(tealInitial, sz, sz),
        )

        // (c) Real colorful outdoor photo must NOT be filtered
        val realPhoto = IntArray(sz * sz) { idx ->
            val x = idx % sz
            val y = idx / sz
            when {
                y < 18 -> argb(90 + x * 2, 150 + y * 3, 230) // sky gradient
                y < 30 -> argb(210 - (x % 9) * 6, 165 - (y % 5) * 8, 130 + (x % 7) * 5) // textured subject
                else -> argb(40 + x * 3, 120 + (y % 6) * 10, 55 + (x % 8) * 7) // foliage
            }
        }
        assertFalse(
            "Real photographic avatar must be preserved",
            com.prism.music.ui.screens.isFlatDefaultAvatarPixels(realPhoto, sz, sz),
        )

        // (d) B&W continuous-tone studio portrait against solid dark background must NOT be filtered
        val bwStudioPortrait = IntArray(sz * sz) { idx ->
            val x = idx % sz
            val y = idx / sz
            val d = kotlin.math.hypot((x - 24).toDouble(), (y - 25).toDouble())
            if (d <= 15.0) {
                val shade = (40 + ((15.0 - d) / 15.0 * 175.0) + ((x - 24) * 3)).toInt().coerceIn(30, 235)
                argb(shade, shade, shade)
            } else {
                argb(18, 18, 20)
            }
        }
        assertFalse(
            "Continuous-tone B&W studio portrait must be preserved",
            com.prism.music.ui.screens.isFlatDefaultAvatarPixels(bwStudioPortrait, sz, sz),
        )

        // All account avatar sites route through ObsidianAccountAvatarImage + ObsidianDefaultAvatarTransformation
        val accountScreens = java.io.File(srcRoot, "ui/screens/AccountScreens.kt").readText()
        val settingsScreen = java.io.File(srcRoot, "ui/screens/SettingsScreen.kt").readText()
        assertTrue(accountScreens.contains("ObsidianDefaultAvatarTransformation"))
        assertTrue(accountScreens.contains(".allowHardware(false)"))
        assertTrue(settingsScreen.contains("ObsidianAccountAvatarImage("))
        assertFalse(settingsScreen.contains("if (a.avatar != null) AsyncImage(a.avatar"))

        // WidePlayer places obsidianArtworkTopRim outside clip matching NowPlaying
        val widePlayer = java.io.File(srcRoot, "ui/player/WidePlayer.kt").readText()
        assertTrue(widePlayer.contains(".obsidianArtworkTopRim(shape = shape, isHighLuminanceArtwork = wideVideoMood.isHighLuminanceArtwork)\n                    .clip(shape)"))
    }

    @Test
    fun noctFinalOpticalFinish_verifiesFramelessPlayPlaylistHeaderMiniLyricsAndGoldenRatio() {
        val srcRoot = java.io.File("src/main/java/com/prism/music")

        // 1. Frameless center Play/Pause: 0% idle background, no idle border, +19.2% enlarged glyph, pressed-only white@0.10f + 0.90f scale
        assertEquals(0f, com.prism.music.ui.player.NOCT_PLAY_PAD_FILL.alpha, 0.0001f)
        assertEquals(Color.White.copy(alpha = 0.10f), com.prism.music.ui.player.NOCT_PLAY_PAD_PRESSED_FILL)
        assertEquals(0.90f, com.prism.music.ui.player.NOCT_PLAY_PAD_PRESS_SCALE, 0.0001f)
        assertTrue(com.prism.music.ui.player.NOCT_PLAY_GLYPH_SIZE.value / 26f in 1.15f..1.20f)
        assertTrue(com.prism.music.ui.player.NOCT_PLAY_GLYPH_SIZE_COMPACT.value / 22f in 1.15f..1.20f)
        val transportSrc = java.io.File(srcRoot, "ui/player/NoctTransportGlyphs.kt").readText()
        assertFalse("Idle circular specular border must be removed from NoctPlayPausePad", transportSrc.contains("obsidianSpecularStroke"))

        // 2. Title row right icons: strictly [+] / [✓] (pure geometric 1.8dp Add/Check, never PlaylistAdd) + [...] and reactive PlaylistMembership.changes
        val nowPlayingSrc = java.io.File(srcRoot, "ui/player/NowPlaying.kt").readText()
        val widePlayerSrc = java.io.File(srcRoot, "ui/player/WidePlayer.kt").readText()
        val optionsSrc = java.io.File(srcRoot, "ui/player/PlayerOptions.kt").readText()
        assertTrue(nowPlayingSrc.contains("if (inAnyPlaylist) PrismIcons.Check else PrismIcons.Add"))
        assertTrue(nowPlayingSrc.contains("testTag(\"player_playlist_add_button\")"))
        assertFalse(nowPlayingSrc.contains("testTag(\"player_like_button\")"))
        assertTrue(widePlayerSrc.contains("if (inAnyPlaylist) PrismIcons.Check else PrismIcons.Add"))
        assertTrue(widePlayerSrc.contains("testTag(\"wide_player_playlist_add_button\")"))
        assertFalse(widePlayerSrc.contains("testTag(\"wide_player_like_button\")"))
        assertTrue("Like button must stay accessible at top of options sheet", optionsSrc.contains("if (isLiked) PrismIcons.HeartFilled else PrismIcons.Heart"))
        // Verify PlaylistMembership.changes bumps on add/remove/forget
        com.prism.music.data.PlaylistMembership.forget()
        val rev0 = com.prism.music.data.PlaylistMembership.changes.value
        com.prism.music.data.PlaylistMembership.noteAdded("PL_NOCT_TEST", listOf("song_1"))
        val rev1 = com.prism.music.data.PlaylistMembership.changes.value
        assertTrue(rev1 > rev0)
        com.prism.music.data.PlaylistMembership.noteRemoved("PL_NOCT_TEST", listOf("song_1"))
        val rev2 = com.prism.music.data.PlaylistMembership.changes.value
        assertTrue(rev2 > rev1)
        com.prism.music.data.PlaylistMembership.forget()

        // 3. Mini lyrics: original enlarged +12.5% (~17.1sp at default), translation scale untouched, silver alpha 0.68..0.72, tighter spacing
        assertTrue(com.prism.music.ui.player.NOCT_STRIP_ORIG_BASE_SP / 16f in 1.12f..1.15f)
        val defaultOrigSp = com.prism.music.ui.player.NOCT_STRIP_ORIG_BASE_SP * com.prism.music.custom.CustomSettings.DEFAULT_STRIP_SCALE
        assertTrue("Default original mini-lyric size should be ~16.5..17.2sp", defaultOrigSp in 16.5f..17.2f)
        val defaultSilverAlpha = com.prism.music.ui.player.noctStripTranslationAlpha(com.prism.music.custom.CustomSettings.DEFAULT_LYRICS_TRANS_BRIGHTNESS)
        assertTrue("Default mini-lyric translation alpha must be silver 0.68..0.72", defaultSilverAlpha in 0.68f..0.72f)
        assertEquals(0.dp, com.prism.music.ui.player.NOCT_STRIP_TRANS_TOP_GAP)
        val lyricsSrc = java.io.File(srcRoot, "ui/player/PlayerLyrics.kt").readText()
        assertTrue("Translation font size must remain untouched (16.sp * transScale)", lyricsSrc.contains("val transFontSize = 16.sp * transScale"))
        assertTrue("includeFontPadding = false must be applied to mini-lyric strip", lyricsSrc.contains("includeFontPadding = false"))

        // 4. Optical 57:43 golden ratio, zero-clipping mini-lyrics layout & enlarged album artwork (+16.dp extra)
        val defaultArtBoxBottom = com.prism.music.ui.player.noctStripTopPadding(com.prism.music.custom.CustomSettings.DEFAULT_STRIP_TOP_GAP.dp)
        assertEquals(16.dp, defaultArtBoxBottom)
        val visualAbove = 4f + defaultArtBoxBottom.value + com.prism.music.ui.player.NOCT_STRIP_TOP_PAD.value
        val visualBelow = com.prism.music.ui.player.NOCT_STRIP_BOTTOM_PAD.value + 16.5f
        val topRatio = visualAbove / (visualAbove + visualBelow)
        assertTrue("Mini-lyric optical top ratio ($topRatio) must lie within 0.56..0.58", topRatio in 0.56f..0.58f)
        assertTrue("Mini-lyrics strip must use heightIn so translation never clips", lyricsSrc.contains(".heightIn(min = fixedStripHeight)"))
        assertTrue("Mini-lyrics transition must disable clipSize to protect descenders/translations", lyricsSrc.contains("noctSequentialLyricTransition(clipSize = false)"))
        val coverFlightSrc = java.io.File(srcRoot, "ui/player/CoverFlight.kt").readText()
        assertTrue(coverFlightSrc.contains("PLAYER_GUTTER - NOCT_GALLERY_ART_EXTRA_DP"))

        // 5. Streamlined PlayerOptionsSheet: no comments, no add-to-playlist, no More fold, no category titles, unified ActionGroup
        assertFalse("Comments quick row must be removed from PlayerOptionsSheet", optionsSrc.contains("NoctQuickCommentsRow"))
        assertFalse("Add-to-playlist quick row must be removed from PlayerOptionsSheet", optionsSrc.contains("NoctQuickSaveRow"))
        assertFalse("Add-to-playlist action must be excluded from PlayerOptionsSheet items", optionsSrc.contains("put(MenuAction.ADD_TO_PLAYLIST"))
        assertFalse("More foldable section must be removed from PlayerOptionsSheet", optionsSrc.contains("layout.more.isNotEmpty()"))
        assertFalse("Display & Translation section header must be removed", optionsSrc.contains("표시 및 번역"))
        assertFalse("Info & Diagnostics section header must be removed", optionsSrc.contains("정보 및 진단"))
        assertTrue("All song options rows must render inside a single untitled ActionGroup", optionsSrc.contains("ActionGroup(null, unifiedRows)"))
    }

    @Test
    fun noctDesignConstitutionV2_verifiesAllFiveCoreUpgrades() {
        val srcRoot = java.io.File("src/main/java/com/prism/music").let {
            if (it.exists()) it else java.io.File("app/src/main/java/com/prism/music")
        }
        val resRoot = java.io.File("src/main/res").let {
            if (it.exists()) it else java.io.File("app/src/main/res")
        }

        // §0. Fixed OLED surfaces unchanged
        assertEquals(Color(0xFF09090B), ObsidianColors.Canvas)
        assertEquals(Color(0xFF141417), ObsidianColors.SurfaceLevel1)
        assertEquals(Color(0xFF1E1E24), ObsidianColors.SurfaceLevel2)
        assertEquals(Color(0xFF282830), ObsidianColors.SurfaceLevel3)

        // §1. Color hierarchy v2.0 & Semantic Micro-LEDs
        assertEquals(Color(0xFFEFEFF4), ObsidianColors.TextPrimary)
        assertEquals(Color(0xFFFFFFFF), ObsidianColors.PureWhite)
        assertEquals(Color(0xFF868692), ObsidianColors.TextSecondary)
        assertEquals(Color(0xFF868692), ObsidianColors.TextTertiary)
        assertTrue(ObsidianColors.DecorativeSymbol.alpha in 0.25f..0.32f)
        assertEquals(Color(0xFFD65A5A), ObsidianColors.SemanticError)
        assertEquals(Color(0xFFD49A5A), ObsidianColors.SemanticWarning)
        assertEquals(ObsidianColors.SemanticError, ObsidianColors().error)
        assertEquals(ObsidianColors.SemanticWarning, ObsidianColors().warning)

        // WCAG contrast of #868692 >= 5.0 against both #09090B (Level 0) and #141417 (Level 1)
        val cCanvas = ColorUtils.calculateContrast(ObsidianColors.TextSecondary.toArgb(), ObsidianColors.Canvas.toArgb())
        val cLevel1 = ColorUtils.calculateContrast(ObsidianColors.TextSecondary.toArgb(), ObsidianColors.SurfaceLevel1.toArgb())
        assertTrue("Expected #868692 contrast >= 5.0 on #09090B, got $cCanvas", cCanvas >= 5.0)
        assertTrue("Expected #868692 contrast >= 5.0 on #141417, got $cLevel1", cLevel1 >= 5.0)

        // No wide errorContainer fills in updated banners
        assertFalse(java.io.File(srcRoot, "custom/FloatingLyricsSettingsUi.kt").readText().contains("errorContainer"))
        assertFalse(java.io.File(srcRoot, "ui/screens/settings/BackupAboutParts.kt").readText().contains("errorContainer"))
        assertFalse(java.io.File(srcRoot, "custom/CustomProxySheet.kt").readText().contains("errorContainer"))
        assertFalse(java.io.File(srcRoot, "custom/YouTubeCommentsSheet.kt").readText().contains("errorContainer"))

        // §2. Pretendard JP bundled & Instrument Serif >= 32.sp hard floor
        val fontFile = java.io.File(resRoot, "font/pretendard_jp.ttf")
        assertTrue("pretendard_jp.ttf should be bundled offline", fontFile.exists() && fontFile.length() > 1_000_000L)
        assertEquals(32f, com.prism.music.ui.theme.obsidian.OBSIDIAN_EDITORIAL_SERIF_MIN_SP, 0.001f)
        assertTrue(ObsidianTypography.create().editorialWordmark.fontSize.value >= 32f)
        assertNotEquals(
            com.prism.music.ui.theme.obsidian.ObsidianFonts.EditorialSerif,
            ObsidianTypography.resolveEditorialSerifFamily(28f),
        )
        assertEquals(
            com.prism.music.ui.theme.obsidian.ObsidianFonts.EditorialSerif,
            ObsidianTypography.resolveEditorialSerifFamily(32f),
        )
        val replaySrc = java.io.File(srcRoot, "ui/screens/ReplayScreen.kt").readText()
        assertFalse("Replay Stat() must not use EditorialSerif at 28.sp", replaySrc.contains("editorialHeroNumber.copy(\n        fontSize = 28.sp"))
        val coverUiSrc = java.io.File(srcRoot, "custom/CustomAestheticCoverUi.kt").readText()
        assertFalse("Cover studio preset chip must not use EditorialSerif below 32.sp", coverUiSrc.contains("fontFamily = ObsidianFonts.EditorialSerif"))

        // §3. Dual Spatial Density
        assertTrue(com.prism.music.ui.theme.obsidian.ObsidianDensity.GallerySectionSpacing in 28.dp..32.dp)
        assertTrue(com.prism.music.ui.theme.obsidian.ObsidianDensity.InstrumentRowHeight in 56.dp..60.dp)
        assertTrue(java.io.File(srcRoot, "ui/components/Components.kt").readText().contains("ObsidianDensity.InstrumentRowHeight"))
        assertTrue(java.io.File(srcRoot, "ui/player/PlayerQueue.kt").readText().contains("ObsidianDensity.InstrumentRowHeight"))

        // §4. 4-Stage Haptic Grammar (NoctHaptics)
        assertEquals(4, com.prism.music.ui.theme.obsidian.NoctHapticPattern.entries.size)
        assertTrue(com.prism.music.ui.theme.obsidian.NOCT_HAPTIC_SCRUBBER_DEBOUNCE_MS in 40L..45L)
        assertEquals(0.35f, com.prism.music.ui.theme.obsidian.NOCT_HAPTIC_LYRIC_MICRO_TAP_SCALE, 0.001f)
        assertEquals(45, com.prism.music.ui.theme.obsidian.NOCT_HAPTIC_PLAYLIST_ADD_DELAY_MS)
        assertTrue(java.io.File(srcRoot, "ui/player/NoctTransportGlyphs.kt").readText().contains("haptics.playPauseToggle()"))
        assertTrue(java.io.File(srcRoot, "ui/player/MiniPlayer.kt").readText().contains("haptics.playPauseToggle()"))
        assertTrue(java.io.File(srcRoot, "ui/player/PlayerControls.kt").readText().contains("haptics.scrubberDragTick()"))
        assertTrue(java.io.File(srcRoot, "ui/player/PlayerLyrics.kt").readText().contains("haptics.lyricMicroTap()"))
        assertTrue(java.io.File(srcRoot, "ui/components/Components.kt").readText().contains("noctHaptics.playlistAddedConfirm()"))

        // §5. 5 Rendering Safeguards
        // 5.1 Film grain 0.8~1.2%
        assertTrue(com.prism.music.ui.theme.obsidian.OBSIDIAN_FILM_GRAIN_STRENGTH in 0.008f..0.012f)
        // 5.2 Physical pixel snapping
        assertEquals(2f, com.prism.music.ui.theme.obsidian.snapObsidianStrokePx(1.0f), 0.001f)
        assertEquals(2f, com.prism.music.ui.theme.obsidian.snapObsidianStrokePx(1.5f), 0.001f)
        assertEquals(2f, com.prism.music.ui.theme.obsidian.snapObsidianStrokePx(2.25f), 0.001f)
        assertEquals(3f, com.prism.music.ui.theme.obsidian.snapObsidianStrokePx(3.0f), 0.001f)
        // 5.3 Neon green / lime Hue [75, 150] clamp
        val bratLime = ColorUtils.HSLToColor(floatArrayOf(92f, 0.98f, 0.62f))
        val clampedBrat = ObsidianMoodExtractor.clampSurvivingColor(bratLime)
        val bratHsl = FloatArray(3)
        ColorUtils.colorToHSL(clampedBrat.toArgb(), bratHsl)
        assertTrue("Expected brat lime S <= 0.55f, got ${bratHsl[1]}", bratHsl[1] <= 0.56f)
        assertTrue("Expected brat lime L <= 0.38f, got ${bratHsl[2]}", bratHsl[2] <= 0.39f)
        // Non-green vivid blue still allows higher envelope (L > 0.38f, S > 0.55f)
        val vividBlue = ColorUtils.HSLToColor(floatArrayOf(220f, 0.95f, 0.72f))
        val clampedBlue = ObsidianMoodExtractor.clampSurvivingColor(vividBlue)
        val blueHsl = FloatArray(3)
        ColorUtils.colorToHSL(clampedBlue.toArgb(), blueHsl)
        assertTrue("Expected vivid blue S > 0.60f, got ${blueHsl[1]}", blueHsl[1] > 0.60f)
        assertTrue("Expected vivid blue L > 0.42f, got ${blueHsl[2]}", blueHsl[2] > 0.42f)
        // 5.4 Ultra-high-luminance pure-white cover (L > 0.80f) detection even on TitaniumMoonlight fallback
        val whitePixels = IntArray(16) { 0xFFFFFFFF.toInt() }
        val meanWhiteLum = ObsidianMoodExtractor.computeMeanLuminance(whitePixels)
        assertTrue(meanWhiteLum > 0.99f)
        val pureWhitePalette = ObsidianMoodExtractor.extractFromSwatchRgb(
            vibrantRgb = null,
            lightVibrantRgb = null,
            darkVibrantRgb = null,
            mutedRgb = null,
            saturatedPixelRatio = 0.0f,
            meanLuminance = meanWhiteLum,
        )
        assertTrue(pureWhitePalette.isTitaniumMoonlight)
        assertTrue(pureWhitePalette.isHighLuminanceArtwork)
        assertEquals(0.08f, com.prism.music.ui.theme.obsidian.OBSIDIAN_HIGH_LUM_INNER_BORDER_ALPHA, 0.001f)
        assertEquals(0.5.dp, com.prism.music.ui.theme.obsidian.OBSIDIAN_HIGH_LUM_INNER_BORDER_WIDTH)
        // 5.5 Scrim touch passthrough (zero pointerInput / clickable in ObsidianComponents scrims)
        val obsCompSrc = java.io.File(srcRoot, "ui/theme/obsidian/ObsidianComponents.kt").readText()
        val scrimSection = obsCompSrc.substringAfter("fun ObsidianTopFadeScrim(").substringBefore("const val OBSIDIAN_ARTIST_ALPHA")
        assertFalse("Top/bottom scrims must never intercept touches", scrimSection.contains("pointerInput"))
        assertFalse("Top/bottom scrims must never be clickable", scrimSection.contains("clickable"))
        val topLevelScreens = listOf(
            "ui/screens/HomeScreen.kt",
            "ui/screens/LibraryScreen.kt",
            "ui/screens/SearchScreen.kt",
            "ui/screens/SearchLanding.kt",
            "ui/screens/CollectionScreen.kt",
            "ui/screens/ArtistScreen.kt",
            "ui/screens/ReplayScreen.kt",
            "ui/screens/settings/SettingsPageScaffold.kt",
            "ui/screens/LocalMusicScreen.kt",
            "ui/screens/UploadsScreen.kt",
            "ui/screens/SavedWhilePlayingScreen.kt",
            "ui/screens/LibrarySearchScreen.kt",
        )
        topLevelScreens.forEach { rel ->
            val text = java.io.File(srcRoot, rel).readText()
            assertTrue("Expected bottom contentPadding clearance in $rel", text.contains("bottom = bottomPadding"))
        }
    }

    @Test
    fun noct20FinalOneShotPolish_verifiesAllSevenFixesAndReplayStatGuard() {
        val srcRoot = java.io.File("src/main/java/com/prism/music")

        // §0. Strict invariant: Replay auxiliary Stat() stays tabular TechnicalMono (never Instrument Serif),
        // while >= 32.sp hero numerals retain EditorialSerif.
        val replaySrc = java.io.File(srcRoot, "ui/screens/ReplayScreen.kt").readText()
        val statSection = replaySrc.substringAfter("private fun Stat(").substringBefore("@Composable")
        assertFalse("Replay auxiliary Stat() must never use Instrument Serif", statSection.contains("EditorialSerif"))
        assertTrue("Replay auxiliary Stat() must keep TechnicalMono tabular numerals", statSection.contains("ObsidianFonts.TechnicalMono"))
        assertTrue("Replay hero (>= 32.sp) retains EditorialSerif", replaySrc.contains("numberSize = 50.sp") && replaySrc.contains("ObsidianFonts.EditorialSerif"))
        assertTrue(replaySrc.contains("fontFeatureSettings = \"tnum\""))

        // #1. Comment sheet top curve (24~28.dp), borderless drag handle, SheetTopGlow, and monochrome default avatars
        assertTrue(com.prism.music.custom.COMMENTS_SHEET_TOP_CORNER_RADIUS in 24.dp..28.dp)
        val commentsSrc = java.io.File(srcRoot, "custom/YouTubeCommentsSheet.kt").readText()
        assertTrue(commentsSrc.contains("CustomLiquidGlass.GlassDragHandle()"))
        assertTrue(commentsSrc.contains("denseTextOverlay = false"))
        assertTrue(commentsSrc.contains("CommentAuthorAvatar("))
        assertTrue(commentsSrc.contains("ObsidianAccountAvatarImage("))
        assertFalse("Comments avatars must not fall back to bright primaryContainer", commentsSrc.contains("background(MaterialTheme.colorScheme.primaryContainer)"))
        // Transparent-perimeter pure-white silhouette icon is also caught by flat default avatar guard
        val whiteOnTransparent = IntArray(32 * 32) { idx ->
            val x = idx % 32
            val y = idx / 32
            if (x in 10..21 && y in 8..23) 0xFFFFFFFF.toInt() else 0x00000000
        }
        assertTrue(com.prism.music.ui.screens.isFlatDefaultAvatarPixels(whiteOnTransparent, 32, 32))

        // #2. Full lyrics bottom DstIn fade ends 12~16.dp ABOVE the 3 bottom pills (alpha=0f before reaching buttons)
        assertTrue(com.prism.music.ui.player.NOCT_LYRICS_BOTTOM_FADE_CLEARANCE_DP in 12.dp..16.dp)
        val (fadeStartOpen, fadeEndOpen) = com.prism.music.ui.player.computeLyricsBottomFadeStops(
            heightPx = 1000f,
            controlsOpen = true,
            clearancePx = 48f,
            fadeSpanPx = 192f,
        )
        assertTrue("Bottom fade end must finish strictly above 1.0f ($fadeEndOpen)", fadeEndOpen <= 0.96f)
        assertTrue("Bottom fade start must precede fade end ($fadeStartOpen < $fadeEndOpen)", fadeStartOpen < fadeEndOpen - 0.10f)
        val playerLyricsSrc = java.io.File(srcRoot, "ui/player/PlayerLyrics.kt").readText()
        assertTrue(playerLyricsSrc.contains("1.00f to Color.Transparent"))

        // #3. MiniPlayer text transition: clipToBounds + sequential exit-first fade (90ms fadeOut -> 180ms fadeIn after 40ms)
        assertEquals(90, com.prism.music.ui.player.NOCT_MINI_TEXT_EXIT_MS)
        assertEquals(180, com.prism.music.ui.player.NOCT_MINI_TEXT_ENTER_MS)
        assertEquals(40, com.prism.music.ui.player.NOCT_MINI_TEXT_ENTER_DELAY_MS)
        val miniPlayerSrc = java.io.File(srcRoot, "ui/player/MiniPlayer.kt").readText()
        assertTrue(miniPlayerSrc.contains(".clipToBounds()"))
        assertTrue(miniPlayerSrc.contains("noctMiniPlayerTrackTextTransition()"))
        assertFalse("MiniPlayer must not cross-slide old and new track text", miniPlayerSrc.contains("slideInHorizontally"))

        // #4. Marquee lyrics: both original & translation lines use 16.dp left/right DstIn fade, with left=0f when stationary or short
        assertEquals(16.dp, com.prism.music.ui.theme.obsidian.OBSIDIAN_MARQUEE_EDGE_FADE_WIDTH)
        assertEquals(
            0f to 0f,
            com.prism.music.ui.player.computeProgressLyricEdgeFades(overflowPx = 0f, scrollPx = 0f, fadePx = 48f),
        )
        assertEquals(
            0f to 1f,
            com.prism.music.ui.player.computeProgressLyricEdgeFades(overflowPx = 120f, scrollPx = 0f, fadePx = 48f, rtl = false),
        )
        assertEquals(
            1f to 1f,
            com.prism.music.ui.player.computeProgressLyricEdgeFades(overflowPx = 120f, scrollPx = 40f, fadePx = 48f, rtl = false),
        )
        assertEquals(
            1f to 0f,
            com.prism.music.ui.player.computeProgressLyricEdgeFades(overflowPx = 120f, scrollPx = 120f, fadePx = 48f, rtl = false),
        )
        assertTrue(playerLyricsSrc.contains("OBSIDIAN_MARQUEE_EDGE_FADE_WIDTH"))

        // #5. MV Mode: portrait 16:9 3s auto-hide + fullscreen subtitles lowered 12.dp, scrim 0.45f, shadow 0.40f / 4.dp blur
        assertEquals(3_000L, com.prism.music.ui.player.NOCT_PORTRAIT_MV_OVERLAY_AUTO_HIDE_MS)
        assertEquals(8.dp, com.prism.music.ui.player.NOCT_FULLSCREEN_MV_LYRICS_BOTTOM_CONTROLS_HIDDEN_DP)
        assertEquals(84.dp, com.prism.music.ui.player.NOCT_FULLSCREEN_MV_LYRICS_BOTTOM_CONTROLS_SHOWN_DP)
        assertTrue(com.prism.music.ui.player.NOCT_FULLSCREEN_MV_CINEMA_SCRIM_ALPHA in 0.42f..0.48f)
        assertEquals(0.40f, com.prism.music.ui.player.NOCT_FULLSCREEN_MV_SUBTITLE_SHADOW_ALPHA, 0.001f)
        assertEquals(4.dp, com.prism.music.ui.player.NOCT_FULLSCREEN_MV_SUBTITLE_SHADOW_BLUR_DP)

        // #6. Home top-left single-line N O C T wordmark (Geist Mono 13.sp, +0.22em, white@0.85f)
        assertEquals(13f, com.prism.music.ui.theme.obsidian.NOCT_HOME_WORDMARK_FONT_SIZE.value, 0.001f)
        assertEquals(0.22f, com.prism.music.ui.theme.obsidian.NOCT_HOME_WORDMARK_LETTER_SPACING.value, 0.001f)
        assertEquals(0.85f, com.prism.music.ui.theme.obsidian.NOCT_HOME_WORDMARK_ALPHA, 0.001f)
        val homeSrc = java.io.File(srcRoot, "ui/screens/HomeScreen.kt").readText()
        assertTrue(homeSrc.contains("NoctHomeHeaderWordmark("))

        // #7. AI Replay report blue accent desaturated into TitaniumMoonlight Midnight Slate Blue (#829AB8)
        assertEquals(Color(0xFF829AB8), com.prism.music.custom.NOCT_AI_REPORT_SLATE_BLUE)
        val slateHsl = FloatArray(3)
        ColorUtils.colorToHSL(com.prism.music.custom.NOCT_AI_REPORT_SLATE_BLUE.toArgb(), slateHsl)
        assertTrue("Expected muted slate blue saturation <= 0.34f, got ${slateHsl[1]}", slateHsl[1] <= 0.34f)
        assertFalse("ReplayScreen must not retain overly saturated #9CB4FF glow", replaySrc.contains("0xFF9CB4FF"))
    }

    @Test
    fun startScreenGuideAndGithubMainPolishV2() {
        val repoRoot = generateSequence(java.io.File(".").canonicalFile) { it.parentFile }
            .firstOrNull { java.io.File(it, "app/src/main/java/com/prism/music").isDirectory }
            ?: error("Could not locate repo root")
        val srcRoot = java.io.File(repoRoot, "app/src/main/java/com/prism/music")

        // 1. WelcomeScreen uses Obsidian v2.0 + NocturneEclipseMark with zero legacy rainbow neon hexes or auto-bottom jump
        val loginSrc = java.io.File(srcRoot, "ui/screens/LoginScreen.kt").readText()
        assertTrue(loginSrc.contains("NocturneEclipseMark("))
        assertTrue(loginSrc.contains("ObsidianColors.SurfaceLevel0"))
        assertTrue(loginSrc.contains("ObsidianColors.SurfaceLevel1"))
        listOf("0xFF7C5CFF", "0xFFFF3B5C", "0xFF00B4D8", "0xFFFFB627").forEach { neon ->
            assertFalse("WelcomeScreen must not keep legacy neon $neon", loginSrc.contains(neon))
        }
        assertFalse("WelcomeScreen must not auto-scroll to bottom on launch", loginSrc.contains("scroll.scrollTo(scroll.maxValue)"))

        // 2. Bilingual guide_first_steps_line accurately says 9 steps (not 14)
        val enStrings = java.io.File(repoRoot, "app/src/main/res/values/strings.xml").readText()
        val koStrings = java.io.File(repoRoot, "app/src/main/res/values-ko/strings.xml").readText()
        val enFirstStepsLine = Regex("""<string name="guide_first_steps_line">([^<]+)</string>""").find(enStrings)?.groupValues?.get(1).orEmpty()
        val koFirstStepsLine = Regex("""<string name="guide_first_steps_line">([^<]+)</string>""").find(koStrings)?.groupValues?.get(1).orEmpty()
        assertTrue("EN guide_first_steps_line must mention 9 steps: $enFirstStepsLine", enFirstStepsLine.contains("9") && !enFirstStepsLine.contains("14"))
        assertTrue("KO guide_first_steps_line must mention 9 steps: $koFirstStepsLine", koFirstStepsLine.contains("9") && !koFirstStepsLine.contains("14"))

        // 3. Tour V2_0 constants, versionNames, clean removed-feature copy, and 2-card replay plan
        assertEquals(2000, com.prism.music.ui.tour.Tour.V2_0)
        assertEquals("2.0", com.prism.music.ui.tour.Tour.versionNames[com.prism.music.ui.tour.Tour.V2_0])
        assertEquals("2.0", com.prism.music.ui.tour.Tour.versionNames[com.prism.music.ui.tour.Tour.V2_0_CORE])
        val tourSrc = java.io.File(srcRoot, "ui/tour/TourSteps.kt").readText()
        assertFalse("TourSteps must not advertise removed Edge Mood Ring", tourSrc.contains("Edge Mood Ring", ignoreCase = true))
        assertFalse("TourSteps must not advertise removed 가장자리 분위기 링", tourSrc.contains("가장자리 분위기 링"))
        assertFalse("TourSteps must not advertise 60종 라이카 광학 분위기", tourSrc.contains("60종 라이카 광학 분위기"))
        assertEquals(
            "NOCT 2.0 replayable What's New should have exactly 2 flagship cards",
            2,
            com.prism.music.ui.tour.Tour.allSteps.count { it.since == com.prism.music.ui.tour.Tour.V2_0 && it.kind == com.prism.music.ui.tour.TourStep.Kind.PLAIN },
        )

        // 4. Coach uses pure Obsidian scrim #C409090B and BackupAboutPage includes NocturneEclipseMark
        val coachSrc = java.io.File(srcRoot, "ui/tour/Coach.kt").readText()
        assertTrue(coachSrc.contains("Color(0xC409090B)"))
        assertFalse(coachSrc.contains("Color(0xBD09080E)"))
        val aboutSrc = java.io.File(srcRoot, "ui/screens/settings/BackupAboutPage.kt").readText()
        assertTrue(aboutSrc.contains("NocturneEclipseMark("))
        val firstStepsSrc = java.io.File(srcRoot, "ui/tour/FirstSteps.kt").readText()
        assertTrue(firstStepsSrc.contains("NocturneEclipseMark("))
        val tourOverlaySrc = java.io.File(srcRoot, "ui/tour/TourOverlay.kt").readText()
        assertTrue(tourOverlaySrc.contains("NocturneEclipseMark("))
        assertTrue(tourOverlaySrc.contains("fun whatsNewReplayPlan()"))

        // 5. Exact Nocturne Eclipse SVGs and README.md alignment
        val markSvg = java.io.File(repoRoot, "design/nocturne-eclipse-mark.svg")
        val bannerSvg = java.io.File(repoRoot, "design/nocturne-eclipse-banner.svg")
        assertTrue("design/nocturne-eclipse-mark.svg must exist", markSvg.isFile)
        assertTrue("design/nocturne-eclipse-banner.svg must exist", bannerSvg.isFile)
        assertTrue(markSvg.readText().contains("fill-rule=\"evenodd\"") && markSvg.readText().contains("#060608"))
        assertTrue(bannerSvg.readText().contains("fill-rule=\"evenodd\"") && bannerSvg.readText().contains("#060608"))
        val readme = java.io.File(repoRoot, "README.md").readText()
        assertTrue(readme.contains("design/nocturne-eclipse-banner.svg"))
        assertTrue(readme.contains("Nocturne Eclipse"))
        assertTrue(readme.contains("Pretendard JP"))
        assertFalse("README must not mention removed Edge Mood Ring", readme.contains("Edge Mood Ring", ignoreCase = true))
    }

    @Test
    fun noctDesignSpecV2_1_tokensTitleCleanerAndOfficialSpecDocAreVerified() {
        // 1. Official v2.1 Final tokens on ObsidianColors
        assertEquals(Color(0xFFB2B2BC), ObsidianColors.TextSubtitle)
        assertEquals(Color(0xFF868692), ObsidianColors.TextMetaOnL0)
        assertEquals(Color(0xFF9494A0), ObsidianColors.TextMetaOnL2)
        assertEquals(Color(0xFFE2C08D), ObsidianColors.LedLossless)
        assertEquals(Color(0xFFDCE3EC), ObsidianColors.LedPremiumOpus)
        assertEquals(Color(0xFF829AB8), ObsidianColors.AccentAiSlate)

        // 2. Whitelist-based ObsidianTitleCleaner protects artistic titles and dims noisy tags
        assertTrue(
            "Artistic parenthetical '404 (New Era)' must NOT be dimmed",
            com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.dimmedTagRanges("404 (New Era)").isEmpty(),
        )
        assertTrue(
            "Artistic parenthetical '연애의 조건 (LOVE OPTION)' must NOT be dimmed",
            com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.dimmedTagRanges("연애의 조건 (LOVE OPTION)").isEmpty(),
        )
        val mvRanges = com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.dimmedTagRanges("밤양갱 (Official M/V)")
        assertEquals(1, mvRanges.size)
        assertEquals("(Official M/V)", "밤양갱 (Official M/V)".substring(mvRanges[0].first, mvRanges[0].last + 1))

        val liveBracketRanges = com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.dimmedTagRanges("Idol [4K 60fps Live 직캠]")
        assertEquals(1, liveBracketRanges.size)
        assertEquals("[4K 60fps Live 직캠]", "Idol [4K 60fps Live 직캠]".substring(liveBracketRanges[0].first, liveBracketRanges[0].last + 1))

        val pipeTitle = "Nocturne (feat. Artist) | Official Audio"
        val pipeRanges = com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.dimmedTagRanges(pipeTitle)
        assertEquals(2, pipeRanges.size)
        assertEquals("(feat. Artist)", pipeTitle.substring(pipeRanges[0].first, pipeRanges[0].last + 1))
        assertTrue(pipeTitle.substring(pipeRanges[1].first, pipeRanges[1].last + 1).contains("Official Audio"))

        val formatted = com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.format(pipeTitle)
        assertEquals(pipeTitle, formatted.text)
        assertTrue(formatted.spanStyles.any { it.item.color == ObsidianColors.TextMetaOnL0 })

        // 3. Official Design Specification v2.1 Final document saved in docs/
        val repoRoot = java.io.File(".").canonicalFile.let {
            if (java.io.File(it, "docs/NOCT_DESIGN_SPEC_v2.1.md").exists()) it else it.parentFile
        }
        val specDoc = java.io.File(repoRoot, "docs/NOCT_DESIGN_SPEC_v2.1.md")
        assertTrue("docs/NOCT_DESIGN_SPEC_v2.1.md must exist", specDoc.isFile)
        val specText = specDoc.readText()
        assertTrue(specText.contains("NOCT Design System & UI Specification (v2.1 Final)"))
        assertTrue(specText.contains("Acoustic Backlight Resonance"))
        assertTrue(specText.contains("Hardware Audio Offload"))
        assertTrue(specText.contains("ObsidianTitleCleaner") || specText.contains("화이트리스트 기반 타이틀 클리너"))
    }

    @Test
    fun visualizerBacklightVideoChipAndTelemetryFixes_areVerifiedEndToEnd() {
        val srcRoot = java.io.File("src/main/java/com/prism/music").let {
            if (it.exists()) it else java.io.File("app/src/main/java/com/prism/music")
        }

        // 1. Visualizer Acoustic Backlight Resonance wired into ObsidianBackdrop (AGSL + Legacy) and ThinSlider Luminous Tip
        val backdropSrc = java.io.File(srcRoot, "ui/theme/obsidian/ObsidianBackdropRenderer.kt").readText()
        assertTrue(backdropSrc.contains("resonance: () -> Float = { 0f }"))
        assertTrue(backdropSrc.contains("OBSIDIAN_RESONANCE_RADIUS_BOOST"))
        val nowPlayingSrc = java.io.File(srcRoot, "ui/player/NowPlaying.kt").readText()
        assertTrue(
            "NowPlaying must wire reactiveState.acousticResonance into ObsidianBackdrop",
            nowPlayingSrc.contains("ObsidianBackdrop(") && nowPlayingSrc.contains("resonance = {"),
        )
        val controlsSrc = java.io.File(srcRoot, "ui/player/PlayerControls.kt").readText()
        assertTrue(
            "ThinSlider must scale canvas for Luminous Tip resonance halo expansion",
            controlsSrc.contains("drawContext.canvas.scale(idleScale, idleScale)"),
        )
        assertFalse(
            "ThinSlider must not clamp idleAlpha flat to 1f",
            controlsSrc.contains("val idleAlpha = ((1f - dragT) * (1f + resonance * 0.30f)).coerceIn(0f, 1f)"),
        )

        // 2. Portrait video overlay removed top-full-bleed backdrop button (`VideoBackdropIcon` / `full_bleed_video`) & locks videoBehind = false
        assertFalse("NowPlaying must not expose VideoBackdropIcon button", nowPlayingSrc.contains("VideoBackdropIcon"))
        assertFalse("NowPlaying must not expose full_bleed_video button", nowPlayingSrc.contains("R.string.full_bleed_video"))
        assertTrue("NowPlaying must force videoBehind = false", nowPlayingSrc.contains("val videoBehind = false"))

        // 3. OPUS 774 displays 2.5dp cool silver dot (#DCE3EC) & champagne gold dot kept for Lossless; bitrate defaults OFF
        assertTrue(
            "QualityLabel must draw a cool silver dot before OPUS 774",
            controlsSrc.contains("noct_scrubber_premium_opus_dot"),
        )
        assertTrue(
            "QualityLabel must keep champagne-gold Lossless dot",
            controlsSrc.contains("noct_scrubber_lossless_dot"),
        )
        assertTrue(
            "QualityLabel must read CustomSettings.rememberShowAudioBitrateEnabled() by default",
            controlsSrc.contains("rememberShowAudioBitrateEnabled()"),
        )

        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        com.prism.music.custom.CustomSettings.resetPlayerCustomSettings(ctx)
        assertFalse(
            "Show audio bitrate must default to OFF",
            com.prism.music.custom.CustomSettings.DEFAULT_SHOW_AUDIO_BITRATE,
        )
        assertFalse(com.prism.music.custom.CustomSettings.isShowAudioBitrateEnabled(ctx))
        com.prism.music.custom.CustomSettings.setShowAudioBitrateEnabled(ctx, true)
        assertTrue(com.prism.music.custom.CustomSettings.isShowAudioBitrateEnabled(ctx))
        com.prism.music.custom.CustomSettings.resetPlayerCustomSettings(ctx)
        assertFalse(com.prism.music.custom.CustomSettings.isShowAudioBitrateEnabled(ctx))

        val playerPageSrc = java.io.File(srcRoot, "ui/screens/settings/PlayerPage.kt").readText()
        val playerPartsSrc = java.io.File(srcRoot, "ui/screens/settings/PlayerParts.kt").readText()
        val customSettingsSrc = java.io.File(srcRoot, "custom/CustomSettings.kt").readText()
        assertTrue(playerPageSrc.contains("오디오 비트레이트 표시"))
        assertTrue(playerPageSrc.contains("어쿠스틱 스트링 스크러버"))
        assertFalse("10.dp Micro VU toggle must be removed from PlayerPage", playerPageSrc.contains("5-Bar 마이크로 VU 미터"))
        assertTrue(playerPartsSrc.contains("isShowAudioBitrateEnabled"))
        assertFalse("Micro VU reset must be removed from PlayerParts", playerPartsSrc.contains("isVisualizerMicroVuEnabled"))
        assertFalse("Micro VU pref must be removed from CustomSettings", customSettingsSrc.contains("KEY_VISUALIZER_MICRO_VU"))

        // 4. ObsidianTitleCleaner also dims full-width CJK YouTube brackets while protecting artistic titles
        val cjkRanges = com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.dimmedTagRanges("夜に駆ける 【Official MV】")
        assertEquals(1, cjkRanges.size)
        assertEquals("【Official MV】", "夜に駆ける 【Official MV】".substring(cjkRanges[0].first, cjkRanges[0].last + 1))
        assertTrue(
            "Artistic CJK full-width brackets without whitelist tags must stay bright",
            com.prism.music.ui.theme.obsidian.ObsidianTitleCleaner.dimmedTagRanges("春泥棒 【第一楽章】").isEmpty(),
        )
    }

    @Test
    fun acousticStringNavLibraryDownloadsAndDeadCodeCleanup_areVerified() {
        val srcRoot = java.io.File("src/main/java/com/prism/music").let {
            if (it.exists()) it else java.io.File("app/src/main/java/com/prism/music")
        }

        // 1. Acoustic String Scrubber replaces Micro VU & perimeter waves; subscribes to frameTick in Draw phase
        val controlsSrc = java.io.File(srcRoot, "ui/player/PlayerControls.kt").readText()
        val nowPlayingSrc = java.io.File(srcRoot, "ui/player/NowPlaying.kt").readText()
        val widePlayerSrc = java.io.File(srcRoot, "ui/player/WidePlayer.kt").readText()
        assertFalse("NoctMicroVuMeter must be completely removed", controlsSrc.contains("NoctMicroVuMeter"))
        assertTrue("ThinSlider must render Acoustic String via populateAcousticStringPath", controlsSrc.contains("populateAcousticStringPath("))
        assertTrue("Acoustic String must use Path.cubicTo splines", controlsSrc.contains("path.cubicTo("))
        assertTrue(
            "NowPlaying must wire acousticStringProvider from reactiveState.stringControlOffsets",
            nowPlayingSrc.contains("reactiveState.stringControlOffsets"),
        )
        assertTrue(
            "WidePlayer must wire acousticStringProvider from reactiveState.stringControlOffsets",
            widePlayerSrc.contains("reactiveState.stringControlOffsets"),
        )
        // Video mode must never pass video resolution/height to QualityLabel below scrubber
        assertFalse("NowPlaying must not pass videoHeight to QualityLabel", nowPlayingSrc.contains("videoHeight ="))
        assertFalse("WidePlayer must not pass videoHeight to QualityLabel", widePlayerSrc.contains("videoHeight ="))

        // 2. Home bottom TabBar & TabItem remove Replay tab and keep identical concentric CircleShape ripple
        val mainActivitySrc = java.io.File(srcRoot, "MainActivity.kt").readText()
        val tabBarBody = mainActivitySrc.substringAfter("private fun TabBar(").substringBefore("private fun swipeBetweenTabs(")
        assertTrue("TabBar sliding lens must use CircleShape", tabBarBody.contains("val lensShape = CircleShape"))
        assertFalse("TabBar must not hardcode RoundedCornerShape(26.dp)", tabBarBody.contains("RoundedCornerShape(26.dp)"))
        val tabItemBody = mainActivitySrc.substringAfter("internal fun TabItem(").substringBefore("private fun handleDeepLink(")
        assertTrue("TabItem must define tabShape = CircleShape", tabItemBody.contains("val tabShape = CircleShape"))
        assertTrue(
            "TabItem must apply pressMod BEFORE clip(tabShape) BEFORE clickable so every tab has identical rounded press indication",
            tabItemBody.contains("modifier.then(pressMod).clip(tabShape)"),
        )
        assertFalse("TabItem must not hardcode RoundedCornerShape(26.dp)", tabItemBody.contains("RoundedCornerShape(26.dp)"))
        assertEquals(
            listOf(
                com.prism.music.data.prefs.NavTab.HOME,
                com.prism.music.data.prefs.NavTab.LIBRARY,
                com.prism.music.data.prefs.NavTab.SEARCH,
            ),
            com.prism.music.data.prefs.AppSettings().navTabs,
        )
        val tabsMiniPlayerSrc = java.io.File(srcRoot, "ui/screens/settings/TabsMiniPlayerPage.kt").readText()
        assertTrue("Bottom bar picker must exclude NavTab.REPLAY", tabsMiniPlayerSrc.contains("it != NavTab.REPLAY"))

        // 3. Library tabs follow exact order: Playlists, History, Replay, Downloads (Songs/Albums/Artists removed)
        //    and Downloads cleanly separates YouTube videos from songs
        val libTabNames = com.prism.music.ui.screens.LibTab.entries.map { it.name }
        assertEquals(listOf("PLAYLISTS", "HISTORY", "REPLAY", "DOWNLOADS", "TAGS"), libTabNames)
        assertFalse("SONGS tab must be removed from Library", "SONGS" in libTabNames)
        assertFalse("ALBUMS tab must be removed from Library", "ALBUMS" in libTabNames)
        assertFalse("ARTISTS tab must be removed from Library", "ARTISTS" in libTabNames)
        val libraryScreenSrc = java.io.File(srcRoot, "ui/screens/LibraryScreen.kt").readText()
        assertTrue("Library Replay tab must embed ReplayContent", libraryScreenSrc.contains("ReplayContent(bottomPadding = bottomPadding, embedded = true)"))
        assertTrue("Library Downloads must expose Songs chip", libraryScreenSrc.contains("library_downloads_songs"))
        assertTrue("Library Downloads must expose YouTube Videos chip", libraryScreenSrc.contains("library_downloads_videos"))

        val musicTrack = com.prism.music.data.model.Song(id = "song_01", title = "Track", artists = emptyList(), isVideo = false)
        val mvWithSavedVideo = com.prism.music.data.model.Song(id = "song_02", title = "MV Track", artists = emptyList(), isVideo = false)
        val explicitVideo = com.prism.music.data.model.Song(id = "vid_01", title = "YouTube Video", artists = emptyList(), isVideo = true)
        val registryYouTubeOnly = com.prism.music.data.model.Song(id = "yt_01", title = "Vlog", artists = emptyList(), isVideo = false)
        val (partSongs, partVideos) = com.prism.music.ui.screens.DownloadKind.partition(
            songs = listOf(musicTrack, mvWithSavedVideo, explicitVideo, registryYouTubeOnly),
            videoSaved = { it.id == "song_02" },
            youtubeOnly = { it.id == "yt_01" },
        )
        assertEquals(listOf("song_01", "song_02"), partSongs.map { it.id })
        assertEquals(listOf("song_02", "vid_01", "yt_01"), partVideos.map { it.id })
        assertFalse(com.prism.music.ui.screens.DownloadKind.SONGS.shows(explicitVideo, videoSaved = false, youtubeOnly = false))
        assertFalse(com.prism.music.ui.screens.DownloadKind.SONGS.shows(registryYouTubeOnly, videoSaved = false, youtubeOnly = true))
        assertTrue(com.prism.music.ui.screens.DownloadKind.VIDEOS.shows(registryYouTubeOnly, videoSaved = false, youtubeOnly = true))

        // 4. QualityLabel (OPUS 774 / FLAC) stays dead-center horizontally with or without Lossless dot
        val plain = com.prism.music.ui.player.computeCenteredTelemetryPlacement(
            maxWidthPx = 600,
            textWidthPx = 160,
            leadingWidthPx = 0,
            gapPx = 18,
        )
        assertEquals(160, plain.totalWidthPx)
        assertEquals(0, plain.textX)

        val withLeadingDot = com.prism.music.ui.player.computeCenteredTelemetryPlacement(
            maxWidthPx = 600,
            textWidthPx = 160,
            leadingWidthPx = 12,
            gapPx = 18,
        )
        // Symmetric container width = 160 + 2 * (12 + 18) = 220 -> text center == container center (110 == 30 + 80)
        assertEquals(220, withLeadingDot.totalWidthPx)
        assertEquals(30, withLeadingDot.textX)
        assertEquals(0, withLeadingDot.leadingX)
        assertEquals(withLeadingDot.totalWidthPx / 2, withLeadingDot.textX + 160 / 2)

        val narrow = com.prism.music.ui.player.computeCenteredTelemetryPlacement(
            maxWidthPx = 200,
            textWidthPx = 160,
            leadingWidthPx = 12,
            gapPx = 18,
        )
        assertEquals(200, narrow.totalWidthPx)
        assertEquals(30, narrow.textX)
        assertEquals(0, narrow.leadingX)

        // 5. Dead audio tap, non-functional settings, unused UI code, and legacy M3 styling cleaned up
        val playbackServiceSrc = java.io.File(srcRoot, "playback/PlaybackService.kt").readText()
        assertFalse(
            "PlaybackService must not attach unused legacy TeeAudioProcessor(VisualizerTap)",
            playbackServiceSrc.contains("TeeAudioProcessor(VisualizerTap)"),
        )
        val recHistorySrc = java.io.File(srcRoot, "ui/screens/settings/RecommendationsHistoryPage.kt").readText()
        assertFalse(
            "RecommendationsHistoryPage must not show dead use_theme_colors toggle",
            recHistorySrc.contains("use_theme_colors"),
        )
        assertFalse("PlayerControls must remove dead LegacyBestPartChip", controlsSrc.contains("LegacyBestPartChip"))
        assertFalse("NowPlaying must remove no-op coverHolographicTilt", nowPlayingSrc.contains("coverHolographicTilt"))
        assertFalse("NowPlaying must remove no-op reactiveCoverChroma", nowPlayingSrc.contains("reactiveCoverChroma"))
        assertFalse("WidePlayer must remove no-op coverHolographicTilt", widePlayerSrc.contains("coverHolographicTilt"))
        val homeScreenSrc = java.io.File(srcRoot, "ui/screens/HomeScreen.kt").readText()
        assertFalse("HomeScreen must remove empty PerformanceOffer slot", homeScreenSrc.contains("PerformanceOffer"))
        val notifIconUiSrc = java.io.File(srcRoot, "custom/CustomNotificationIconUi.kt").readText()
        assertTrue("CustomNotificationIconUi must use ObsidianColors", notifIconUiSrc.contains("ObsidianColors"))
        assertFalse("CustomNotificationIconUi must not use legacy M3 primaryContainer", notifIconUiSrc.contains("primaryContainer"))
    }
}
