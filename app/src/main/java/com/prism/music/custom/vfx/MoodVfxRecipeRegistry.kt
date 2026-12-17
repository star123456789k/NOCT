package com.prism.music.custom.vfx

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.prism.music.custom.MoodEffectTheme
import com.prism.music.custom.MoodMatchResult
import com.prism.music.ui.theme.obsidian.ObsidianMoodPalette

/**
 * 4-way optical fallback classification for instrumental / lyrics-less tracks based on
 * [ObsidianMoodPalette] color temperature and saturation.
 */
enum class AccentFallbackCategory {
    /** Cool Blue / Cyan hues -> MIDNIGHT_OCEAN or NIGHT_SKY */
    COOL_BLUE_CYAN,
    /** Warm Red / Orange / Gold hues -> CANDLELIGHT or GOLDEN_HOUR */
    WARM_RED_ORANGE_GOLD,
    /** Purple / Magenta / Neon hues -> DREAM or CRYSTAL_PRISM */
    PURPLE_MAGENTA_NEON,
    /** Achromatic / Monochrome / Low saturation -> TitaniumMoonlight backlight + subtle COSMIC_DUST */
    ACHROMATIC_TITANIUM,
}

data class NoLyricsAccentResolution(
    val category: AccentFallbackCategory,
    val theme: MoodEffectTheme,
    val recipe: MoodVfxRecipe,
) {
    fun toMatchResult(): MoodMatchResult = MoodMatchResult(
        theme = theme,
        keyword = when (category) {
            AccentFallbackCategory.COOL_BLUE_CYAN -> com.prism.music.trBi("쿨 톤 자동 매칭", "Cool Tone Auto")
            AccentFallbackCategory.WARM_RED_ORANGE_GOLD -> com.prism.music.trBi("웜 톤 자동 매칭", "Warm Tone Auto")
            AccentFallbackCategory.PURPLE_MAGENTA_NEON -> com.prism.music.trBi("네온 톤 자동 매칭", "Neon Tone Auto")
            AccentFallbackCategory.ACHROMATIC_TITANIUM -> com.prism.music.trBi("티타늄 문라이트", "Titanium Moonlight")
        },
        source = com.prism.music.trBi("강조 색상 자동 매칭", "Accent Color Auto"),
    )
}

/**
 * Data-driven Leica Cinema Optical VFX Recipe Registry covering all 60 [MoodEffectTheme] moods.
 *
 * - Phase 1 (1..30): Weather/Atmosphere (1..9), Season/Flora/Nature (10..21), Ocean/Water (22..26),
 *   and Night Sky/Cosmos (27..30).
 * - Phase 2 (31..60): Night/Cosmos/Time (31..36), Light/Energy/Optics (37..45), City/Lounge/Retro
 *   (46..53), and Emotion/Dream/Season/Travel (54..60).
 * - Instrumental / No-Lyrics 4-way Accent Matcher: Automatically connects tracks without lyrics
 *   to one of the 4 optical temperature/saturation categories using [ObsidianMoodPalette].
 *
 * Every single one of the 60 themes has an explicit, bespoke optical physics recipe calibrated to
 * `0.28f..0.52f` peak alpha with Spatial Masking and zero cartoon clipart.
 */
object MoodVfxRecipeRegistry {
    const val MIN_OPTICAL_PEAK_ALPHA: Float = 0.28f
    const val MAX_OPTICAL_PEAK_ALPHA: Float = 0.52f

    /** The 30 Phase-1 precision-mapped themes in canonical specification order (1..30). */
    val PHASE1_THEMES: List<MoodEffectTheme> = listOf(
        // [Weather · Atmosphere 1..9]
        MoodEffectTheme.RAIN,
        MoodEffectTheme.CITY_RAIN,
        MoodEffectTheme.SNOW,
        MoodEffectTheme.BLIZZARD,
        MoodEffectTheme.STORM,
        MoodEffectTheme.THUNDER_CLOUD,
        MoodEffectTheme.MIST_FOG,
        MoodEffectTheme.CLOUD_SKY,
        MoodEffectTheme.PASTEL_CLOUDS,
        // [Season · Flora · Nature 10..21]
        MoodEffectTheme.SPRING,
        MoodEffectTheme.SUMMER,
        MoodEffectTheme.AUTUMN,
        MoodEffectTheme.WINTER,
        MoodEffectTheme.CHERRY_BLOSSOM,
        MoodEffectTheme.ROSE,
        MoodEffectTheme.SUNFLOWER,
        MoodEffectTheme.DANDELION,
        MoodEffectTheme.WISTERIA,
        MoodEffectTheme.FOREST,
        MoodEffectTheme.BAMBOO_WIND,
        MoodEffectTheme.DESERT,
        // [Ocean · Water 22..26]
        MoodEffectTheme.OCEAN,
        MoodEffectTheme.WATER_RIPPLE,
        MoodEffectTheme.UNDERWATER,
        MoodEffectTheme.SUN_GLINT,
        MoodEffectTheme.MIDNIGHT_OCEAN,
        // [Night Sky · Cosmos 27..30]
        MoodEffectTheme.NIGHT_SKY,
        MoodEffectTheme.AURORA,
        MoodEffectTheme.SPACE,
        MoodEffectTheme.COSMIC_DUST,
    )

    /** The 30 Phase-2 precision-mapped themes in canonical specification order (31..60). */
    val PHASE2_THEMES: List<MoodEffectTheme> = listOf(
        // [Night Sky · Cosmos · Time of Day 31..36]
        MoodEffectTheme.METEOR_SHOWER,
        MoodEffectTheme.MOONLIGHT,
        MoodEffectTheme.BLOOD_MOON,
        MoodEffectTheme.DAWN,
        MoodEffectTheme.GOLDEN_HOUR,
        MoodEffectTheme.SUNSET,
        // [Light · Energy · Optics 37..45]
        MoodEffectTheme.FIRE,
        MoodEffectTheme.FIRE_SPARKS,
        MoodEffectTheme.FIREWORKS,
        MoodEffectTheme.FIREFLY,
        MoodEffectTheme.LANTERN,
        MoodEffectTheme.CANDLELIGHT,
        MoodEffectTheme.GOLD_LUXURY,
        MoodEffectTheme.RAINBOW,
        MoodEffectTheme.CRYSTAL_PRISM,
        // [City · Lounge · Retro 46..53]
        MoodEffectTheme.NEON_CITY,
        MoodEffectTheme.CYBER,
        MoodEffectTheme.CLUB,
        MoodEffectTheme.MIDNIGHT_DRIVE,
        MoodEffectTheme.NOSTALGIA,
        MoodEffectTheme.VINYL_LOUNGE,
        MoodEffectTheme.COFFEE_CAFE,
        MoodEffectTheme.CHERRY_WINE,
        // [Emotion · Dream · Season · Travel 54..60]
        MoodEffectTheme.LOVE,
        MoodEffectTheme.BREAKUP,
        MoodEffectTheme.DREAM,
        MoodEffectTheme.BUTTERFLY,
        MoodEffectTheme.ANIME_MAGIC,
        MoodEffectTheme.PAPER_PLANE,
        MoodEffectTheme.SNOWY_NIGHT,
    )

    /**
     * Dedicated achromatic fallback recipe: TitaniumMoonlight cool platinum backlight +
     * ultra-delicate Milky Way micro stardust.
     */
    val TITANIUM_MOONLIGHT_STARDUST_RECIPE: MoodVfxRecipe = MoodVfxRecipe(
        id = "titanium_moonlight_stardust",
        peakAlpha = 0.30f,
        spatialMaskStrength = 1.0f,
        flare = FlareHaloLayerConfig(
            mode = FlareMode.RIM_GLOW_BACKLIGHT,
            primaryRgb = 0xAAB6C8,
            secondaryRgb = 0x232C3B,
            peakAlpha = 0.34f,
            anchorXNorm = 0.50f,
            anchorYNorm = -1f, // follows coverCenterYFraction
            speed = 0.28f,
            radiusFraction = 0.68f,
        ),
        bokeh = DofBokehLayerConfig(
            motion = BokehMotion.MILKY_WAY_BAND,
            farAlpha = 0.30f,
            nearAlpha = 0.08f,
            primaryRgb = 0xE2E8F0,
            secondaryRgb = 0xAAB6C8,
            tertiaryRgb = 0xCBD5E1,
            speedNormPerSec = 0.004f,
            microDensityCount = 150,
        ),
    )

    private val RECIPES: Map<MoodEffectTheme, MoodVfxRecipe> = buildMap {
        // =====================================================================
        // [날씨 · 대기 (1~9)]
        // =====================================================================

        // 1. 비 (Rain): 15° 사선 고속 은백색 빛줄기(0.9dp, 0.28~0.48f) + 가장자리 아웃포커싱 빗방울 보케 2~3개
        put(
            MoodEffectTheme.RAIN,
            MoodVfxRecipe(
                id = "01_rain",
                peakAlpha = 0.48f,
                streak = StreakLayerConfig(
                    mode = StreakMode.RAIN_DIAGONAL,
                    count = 54,
                    angleDeg = 15f,
                    speedNormPerSec = 1.42f,
                    widthDp = 0.9f,
                    minLengthDp = 26f,
                    maxLengthDp = 56f,
                    alphaMin = 0.28f,
                    alphaMax = 0.48f,
                    primaryRgb = 0xE2E8F0,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0xFFFFFF,
                    windGustAmp = 0.05f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FALL_SINE,
                    farCount = 0,
                    midCount = 0,
                    nearCount = 3,
                    nearMinRadiusDp = 20f,
                    nearMaxRadiusDp = 28f,
                    nearAlpha = 0.18f,
                    primaryRgb = 0xBAE6FD,
                    secondaryRgb = 0xE2E8F0,
                    tertiaryRgb = 0x94A3B8,
                    speedNormPerSec = 0.045f,
                    swayAmpNorm = 0.008f,
                    edgeBiasOnly = true,
                ),
            ),
        )

        // 2. 도시의 빗속 (City Rain): 비 사선 빛줄기 + 하단/좌우 젖은 유리창 세로 번짐 앰버·시안·로즈 네온 보케
        put(
            MoodEffectTheme.CITY_RAIN,
            MoodVfxRecipe(
                id = "02_city_rain",
                peakAlpha = 0.48f,
                streak = StreakLayerConfig(
                    mode = StreakMode.RAIN_DIAGONAL,
                    count = 48,
                    angleDeg = 15f,
                    speedNormPerSec = 1.38f,
                    widthDp = 0.9f,
                    minLengthDp = 24f,
                    maxLengthDp = 52f,
                    alphaMin = 0.28f,
                    alphaMax = 0.46f,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xF8FAFC,
                    windGustAmp = 0.06f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.STRETCHED_VERTICAL_NEON,
                    farCount = 0,
                    midCount = 10,
                    midRadiusDp = 7.5f,
                    midAlpha = 0.28f,
                    nearCount = 6,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 26f,
                    nearAlpha = 0.24f,
                    primaryRgb = 0xF59E0B, // Amber streetlamp
                    secondaryRgb = 0x22D3EE, // Cyan neon
                    tertiaryRgb = 0xFB7185, // Rose neon
                    stretchY = 3.0f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.GLASS_DROPLET_TRAILS,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0x67E8F9,
                    peakAlpha = 0.30f,
                    densityCount = 12,
                    speed = 0.55f,
                ),
            ),
        )

        // 3. 눈 (Snow): 3중 DOF 보케 — 원경(1.5dp, 0.50f) + 중경(3.5dp, 0.32f) + 전경 대형(20~28dp, 0.12f) 좌우 사인파 느린 하강
        put(
            MoodEffectTheme.SNOW,
            MoodVfxRecipe(
                id = "03_snow",
                peakAlpha = 0.50f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FALL_SINE,
                    farCount = 34,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.50f,
                    midCount = 20,
                    midRadiusDp = 3.5f,
                    midAlpha = 0.32f,
                    nearCount = 6,
                    nearMinRadiusDp = 20f,
                    nearMaxRadiusDp = 28f,
                    nearAlpha = 0.12f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xBAE6FD,
                    speedNormPerSec = 0.052f,
                    swayAmpNorm = 0.038f,
                ),
            ),
        )

        // 4. 눈보라 (Blizzard): 50° 급경사 고속 휘몰아치는 사선 입자 + 상단을 스치는 차가운 아이스-화이트 바람결 안개
        put(
            MoodEffectTheme.BLIZZARD,
            MoodVfxRecipe(
                id = "04_blizzard",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 3,
                    primaryRgb = 0xF0F9FF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xE0F2FE,
                    peakAlpha = 0.36f,
                    speed = 1.15f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.62f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.RAIN_DIAGONAL,
                    count = 68,
                    angleDeg = 50f,
                    speedNormPerSec = 1.72f,
                    widthDp = 1.15f,
                    minLengthDp = 16f,
                    maxLengthDp = 36f,
                    alphaMin = 0.28f,
                    alphaMax = 0.48f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xBAE6FD,
                    windGustAmp = 0.22f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FALL_SINE,
                    farCount = 16,
                    farRadiusDp = 1.8f,
                    farAlpha = 0.38f,
                    midCount = 8,
                    midRadiusDp = 3.6f,
                    midAlpha = 0.26f,
                    nearCount = 2,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.11f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xE0F2FE,
                    speedNormPerSec = 0.24f,
                    swayAmpNorm = 0.065f,
                ),
            ),
        )

        // 5. 폭풍·번개 (Storm): 빠르게 흐르는 묵직한 암청색 구름 광막 + 5~8초 불규칙 주기 백청색 시트 섬광 (지그재그 금지!)
        put(
            MoodEffectTheme.STORM,
            MoodVfxRecipe(
                id = "05_storm",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 3,
                    primaryRgb = 0x1E3A5F,
                    secondaryRgb = 0x0F172A,
                    tertiaryRgb = 0x334155,
                    peakAlpha = 0.44f,
                    speed = 0.92f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.62f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.SHEET_LIGHTNING,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0x60A5FA,
                    peakAlpha = 0.52f,
                    periodMinSec = 5.0f,
                    periodMaxSec = 8.0f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.RAIN_DIAGONAL,
                    count = 44,
                    angleDeg = 26f,
                    speedNormPerSec = 1.65f,
                    widthDp = 0.95f,
                    minLengthDp = 26f,
                    maxLengthDp = 58f,
                    alphaMin = 0.24f,
                    alphaMax = 0.42f,
                    primaryRgb = 0xCBD5E1,
                    secondaryRgb = 0x93C5FD,
                    tertiaryRgb = 0xE0F2FE,
                    windGustAmp = 0.16f,
                ),
            ),
        )

        // 6. 먹구름 (Thunderclouds): 번개 없이 묵직하고 어두운 차콜-슬레이트 2중 구름층 느리게 횡단 + 앨범 백라이트 깊이감 일렁임
        put(
            MoodEffectTheme.THUNDER_CLOUD,
            MoodVfxRecipe(
                id = "06_thunderclouds",
                peakAlpha = 0.40f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 2,
                    primaryRgb = 0x475569,
                    secondaryRgb = 0x334155,
                    tertiaryRgb = 0x1E293B,
                    peakAlpha = 0.42f,
                    speed = 0.20f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.66f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x64748B,
                    secondaryRgb = 0x334155,
                    peakAlpha = 0.38f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // album backlight breathing depth
                    speed = 0.42f,
                    radiusFraction = 0.72f,
                ),
            ),
        )

        // 7. 새벽 안개 (Morning Mist): 하단·좌우 수평 유입 고운 우유빛 쿨그레이 저층 안개 + 상단 희미한 백금 여명
        put(
            MoodEffectTheme.MIST_FOG,
            MoodVfxRecipe(
                id = "07_morning_mist",
                peakAlpha = 0.38f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 4,
                    primaryRgb = 0xCBD5E1,
                    secondaryRgb = 0x94A3B8,
                    tertiaryRgb = 0xE2E8F0,
                    peakAlpha = 0.36f,
                    speed = 0.26f,
                    yStartNorm = 0.54f,
                    yEndNorm = 0.98f,
                    topDawnGlowRgb = 0xE2E8F0,
                    topDawnGlowAlpha = 0.28f,
                ),
                secondaryVeil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0xE2E8F0,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0x94A3B8,
                    peakAlpha = 0.30f,
                    speed = 0.22f,
                    yStartNorm = 0.30f,
                    yEndNorm = 0.86f,
                    edgeOnly = true,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.30f,
                    midCount = 8,
                    midRadiusDp = 4.2f,
                    midAlpha = 0.20f,
                    nearCount = 0,
                    primaryRgb = 0xE2E8F0,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0xF8FAFC,
                    speedNormPerSec = 0.022f,
                ),
            ),
        )

        // 8. 푸른 하늘·구름 (Blue Sky): 맑은 딥 코발트 상단 광원 + 얇은 권운 실크 결 + 상단 대각선 극세사 흰 비행운 잔광 1줄
        put(
            MoodEffectTheme.CLOUD_SKY,
            MoodVfxRecipe(
                id = "08_blue_sky",
                peakAlpha = 0.42f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 3,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0x93C5FD,
                    peakAlpha = 0.36f,
                    speed = 0.16f,
                    yStartNorm = 0.03f,
                    yEndNorm = 0.62f,
                    topDawnGlowRgb = 0x1D4ED8,
                    topDawnGlowAlpha = 0.42f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.CONTRAIL_SLOW,
                    count = 1,
                    widthDp = 0.95f,
                    alphaMin = 0.30f,
                    alphaMax = 0.44f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xBAE6FD,
                    yMinNorm = 0.03f,
                    yMaxNorm = 0.14f,
                    periodMaxSec = 24f,
                ),
            ),
        )

        // 9. 파스텔 구름 (Pastel Clouds): 옵시디언 바닥 유지 + 상단~좌우·앨범 하단 테두리 로즈·라벤더·피치 소프트 보케 구름 광막
        put(
            MoodEffectTheme.PASTEL_CLOUDS,
            MoodVfxRecipe(
                id = "09_pastel_clouds",
                peakAlpha = 0.42f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.PASTEL_BOKEH_CLOUD,
                    farCount = 18,
                    farRadiusDp = 2.0f,
                    farAlpha = 0.40f,
                    midCount = 0,
                    nearCount = 12,
                    nearMinRadiusDp = 44f,
                    nearMaxRadiusDp = 82f,
                    nearAlpha = 0.34f,
                    primaryRgb = 0xF9A8D4, // Rose
                    secondaryRgb = 0xC4B5FD, // Lavender
                    tertiaryRgb = 0xFDBA74, // Peach
                    speedNormPerSec = 0.020f,
                    yMinNorm = 0.03f,
                    yMaxNorm = 0.62f, // Frames upper sky, cover flanks & just below cover; Obsidian floor preserved!
                ),
            ),
        )

        // =====================================================================
        // [계절 · 꽃 · 자연 (10~21)]
        // =====================================================================

        // 10. 봄 (Spring): 연한 웜 아이보리·연두빛 미세 꽃가루 입자 산들바람 대각선 부유 + 좌상단 맑고 따뜻한 햇살 광원
        put(
            MoodEffectTheme.SPRING,
            MoodVfxRecipe(
                id = "10_spring",
                peakAlpha = 0.44f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xBBF7D0,
                    peakAlpha = 0.42f,
                    anchorXNorm = 0.14f,
                    anchorYNorm = 0.10f,
                    speed = 0.38f,
                    radiusFraction = 0.64f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 30,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.44f,
                    midCount = 16,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.32f,
                    nearCount = 3,
                    nearMinRadiusDp = 16f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.14f,
                    primaryRgb = 0xFEF9C3, // Warm ivory
                    secondaryRgb = 0xBBF7D0, // Pale spring green
                    tertiaryRgb = 0xFDE68A,
                    speedNormPerSec = 0.055f,
                    swayAmpNorm = 0.025f,
                ),
            ),
        )

        // 11. 여름 (Summer): 청량한 아쿠아-시안·화이트 상단 광원 + 여름 아지랑이(Shimmer) + 맑은 렌즈 플레어
        put(
            MoodEffectTheme.SUMMER,
            MoodVfxRecipe(
                id = "11_summer",
                peakAlpha = 0.44f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x67E8F9,
                    secondaryRgb = 0xF0FDFA,
                    peakAlpha = 0.42f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.08f,
                    speed = 0.45f,
                    radiusFraction = 0.72f,
                ),
                secondaryFlare = FlareHaloLayerConfig(
                    mode = FlareMode.ANAMORPHIC_FLARE,
                    primaryRgb = 0xA5F3FC,
                    secondaryRgb = 0xFFFFFF,
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.68f,
                    anchorYNorm = 0.18f,
                    speed = 0.35f,
                    radiusFraction = 0.48f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HEAT_SHIMMER,
                    layerCount = 5,
                    primaryRgb = 0x67E8F9,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xFFFFFF,
                    peakAlpha = 0.30f,
                    speed = 0.48f,
                    yStartNorm = 0.24f,
                    yEndNorm = 0.76f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT,
                    farCount = 18,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.36f,
                    midCount = 8,
                    midRadiusDp = 3.4f,
                    midAlpha = 0.24f,
                    nearCount = 2,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.12f,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0x67E8F9,
                    tertiaryRgb = 0xFEF9C3,
                    speedNormPerSec = 0.036f,
                ),
            ),
        )

        // 12. 가을 (Autumn): 깊은 앰버·버닝 오렌지·브론즈 추상 곡면 낙엽 실루엣 3D 회전 낙하 + 따뜻한 석양빛 림 글로우
        put(
            MoodEffectTheme.AUTUMN,
            MoodVfxRecipe(
                id = "12_autumn",
                peakAlpha = 0.44f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xEA580C,
                    secondaryRgb = 0xF59E0B,
                    peakAlpha = 0.38f,
                    anchorXNorm = 0.78f,
                    anchorYNorm = 0.24f,
                    speed = 0.32f,
                    radiusFraction = 0.68f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.AUTUMN_CURVED_LEAF,
                    count = 20,
                    foregroundOutOfFocusCount = 2,
                    minSizeDp = 7.5f,
                    maxSizeDp = 15.0f,
                    foregroundSizeDp = 26f,
                    alphaMin = 0.28f,
                    alphaMax = 0.44f,
                    foregroundAlpha = 0.16f,
                    primaryRgb = 0xD97706, // Deep Amber
                    secondaryRgb = 0xEA580C, // Burning Orange
                    tertiaryRgb = 0x92400E, // Bronze
                    fallSpeedNorm = 0.064f,
                    driftXNorm = 0.044f,
                    flipSpeedMul = 0.85f,
                ),
            ),
        )

        // 13. 겨울 (Winter): 네 모서리 끝단 차가운 크리스탈 서리(Frost Edge) + 투명하게 피어올라 사라지는 입김 기류(Breath Mist)
        put(
            MoodEffectTheme.WINTER,
            MoodVfxRecipe(
                id = "13_winter",
                peakAlpha = 0.42f,
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.FROST_EDGE_CORNERS,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0x7DD3FC,
                    peakAlpha = 0.42f,
                    speed = 0.55f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 3,
                    primaryRgb = 0xF0F9FF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xE2E8F0,
                    peakAlpha = 0.28f,
                    speed = 0.32f,
                    yStartNorm = 0.36f,
                    yEndNorm = 0.82f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT,
                    farCount = 18,
                    farRadiusDp = 1.3f,
                    farAlpha = 0.36f,
                    midCount = 8,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xF0F9FF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xE2E8F0,
                    speedNormPerSec = 0.040f,
                    swayAmpNorm = 0.028f,
                ),
            ),
        )

        // 14. 벚꽃 (Cherry Blossom): 반투명 연분홍-백색(#FFE4EC, 0.22~0.42f) 곡선 꽃잎 3D 뒤집힘 대각선 활강 + 전경 아웃포커싱 2개
        put(
            MoodEffectTheme.CHERRY_BLOSSOM,
            MoodVfxRecipe(
                id = "14_cherry_blossom",
                peakAlpha = 0.42f,
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.SAKURA_PETAL,
                    count = 24,
                    foregroundOutOfFocusCount = 2,
                    minSizeDp = 6.5f,
                    maxSizeDp = 13.0f,
                    foregroundSizeDp = 28f,
                    alphaMin = 0.22f,
                    alphaMax = 0.42f,
                    foregroundAlpha = 0.16f,
                    primaryRgb = 0xFFE4EC,
                    secondaryRgb = 0xFBCFE8,
                    tertiaryRgb = 0xFFF1F5,
                    fallSpeedNorm = 0.072f,
                    driftXNorm = 0.058f,
                    flipSpeedMul = 1.15f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 14,
                    farRadiusDp = 1.6f,
                    farAlpha = 0.32f,
                    midCount = 6,
                    midRadiusDp = 3.8f,
                    midAlpha = 0.20f,
                    nearCount = 0,
                    primaryRgb = 0xFFE4EC,
                    secondaryRgb = 0xF9A8D4,
                    tertiaryRgb = 0xFFFFFF,
                    speedNormPerSec = 0.042f,
                ),
            ),
        )

        // 15. 장미·유혹 (Crimson Rose): 벨벳 버건디-루비 백라이트 + 무겁고 느리게 떨어지는 딥 크림슨 꽃잎(미세 림라이트)
        put(
            MoodEffectTheme.ROSE,
            MoodVfxRecipe(
                id = "15_crimson_rose",
                peakAlpha = 0.44f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x9F1239, // Velvet Burgundy-Ruby
                    secondaryRgb = 0x881337,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // behind album art
                    speed = 0.30f,
                    radiusFraction = 0.68f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.CRIMSON_PETAL,
                    count = 16,
                    foregroundOutOfFocusCount = 2,
                    minSizeDp = 8.5f,
                    maxSizeDp = 15.5f,
                    foregroundSizeDp = 28f,
                    alphaMin = 0.28f,
                    alphaMax = 0.44f,
                    foregroundAlpha = 0.18f,
                    primaryRgb = 0x9F1239,
                    secondaryRgb = 0xBE123C,
                    tertiaryRgb = 0x881337,
                    rimLightRgb = 0xFDA4AF, // Delicate ruby edge rim-light
                    rimLightAlpha = 0.34f,
                    fallSpeedNorm = 0.044f, // Heavy & slow
                    driftXNorm = 0.018f,
                    flipSpeedMul = 0.62f,
                ),
            ),
        )

        // 16. 해바라기·들꽃 (Sunflowers): 꽃 그림 금지! 허니 골드·선라이트 옐로우 원형 햇살 보케 군집 진동 + 상단 황금빛 햇살 줄기
        put(
            MoodEffectTheme.SUNFLOWER,
            MoodVfxRecipe(
                id = "16_sunflowers",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.GOD_RAYS_DIAGONAL,
                    primaryRgb = 0xFDE047,
                    secondaryRgb = 0xF59E0B,
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.68f,
                    anchorYNorm = 0.04f,
                    rayCount = 5,
                    angleDeg = 22f,
                    speed = 0.32f,
                    radiusFraction = 0.68f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.VIBRATE_CLUSTER,
                    farCount = 22,
                    farRadiusDp = 2.0f,
                    farAlpha = 0.46f,
                    midCount = 16,
                    midRadiusDp = 6.5f,
                    midAlpha = 0.34f,
                    nearCount = 6,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 28f,
                    nearAlpha = 0.18f,
                    primaryRgb = 0xF59E0B, // Honey gold
                    secondaryRgb = 0xFDE047, // Sunlight yellow
                    tertiaryRgb = 0xFEF3C7,
                    swayAmpNorm = 0.014f,
                    yMinNorm = 0.06f,
                    yMaxNorm = 0.88f,
                ),
            ),
        )

        // 17. 민들레 홀씨 (Dandelion): 중심점 주위 극세사 솜털 후광을 두른 순백 홀씨 입자 10~15개 우상단 상승 활공
        put(
            MoodEffectTheme.DANDELION,
            MoodVfxRecipe(
                id = "17_dandelion",
                peakAlpha = 0.46f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DANDELION_HALO_SEED,
                    farCount = 0,
                    farAlpha = 0.46f,
                    midCount = 13, // Strictly 10~15 gossamer seeds
                    midRadiusDp = 7.5f,
                    midAlpha = 0.34f,
                    nearCount = 0,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xFEFCE8,
                    tertiaryRgb = 0xFDE68A,
                    speedNormPerSec = 0.048f,
                ),
            ),
        )

        // 18. 등나무 꽃비 (Wisteria): 최상단 연보라·라벤더 수직 빛 커튼(Vertical Drapes) + 끝에서 흩날리는 미세 보라 꽃잎
        put(
            MoodEffectTheme.WISTERIA,
            MoodVfxRecipe(
                id = "18_wisteria",
                peakAlpha = 0.44f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.VERTICAL_DRAPES,
                    layerCount = 9,
                    primaryRgb = 0xC084FC,
                    secondaryRgb = 0xE9D5FF,
                    tertiaryRgb = 0xA855F7,
                    peakAlpha = 0.42f,
                    speed = 0.72f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.58f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.WISTERIA_PETAL,
                    count = 24,
                    foregroundOutOfFocusCount = 1,
                    minSizeDp = 4.5f,
                    maxSizeDp = 9.0f,
                    foregroundSizeDp = 20f,
                    alphaMin = 0.26f,
                    alphaMax = 0.44f,
                    foregroundAlpha = 0.14f,
                    primaryRgb = 0xE9D5FF,
                    secondaryRgb = 0xC084FC,
                    tertiaryRgb = 0xD8B4FE,
                    fallSpeedNorm = 0.068f,
                    driftXNorm = 0.028f,
                    flipSpeedMul = 1.25f,
                ),
            ),
        )

        // 19. 숲·자연 (Forest): 깊은 포레스트 그린 암영 사이로 비스듬히 쏟아지는 대각선 햇살 기둥(God Rays / 코모레비) 느린 흔들림
        put(
            MoodEffectTheme.FOREST,
            MoodVfxRecipe(
                id = "19_forest",
                peakAlpha = 0.44f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 2,
                    primaryRgb = 0x064E3B,
                    secondaryRgb = 0x065F46,
                    tertiaryRgb = 0x14532D,
                    peakAlpha = 0.34f,
                    speed = 0.14f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.34f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.GOD_RAYS_DIAGONAL,
                    primaryRgb = 0xFEF9C3,
                    secondaryRgb = 0x86EFAC,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.24f,
                    anchorYNorm = 0.02f,
                    rayCount = 5,
                    angleDeg = -28f,
                    speed = 0.26f,
                    radiusFraction = 0.78f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 20,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.38f,
                    midCount = 8,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.24f,
                    nearCount = 0,
                    primaryRgb = 0xD9F99D,
                    secondaryRgb = 0xFEF9C3,
                    tertiaryRgb = 0x86EFAC,
                    speedNormPerSec = 0.026f,
                ),
            ),
        )

        // 20. 대나무 숲 (Bamboo Grove): 좌우 가장자리 아웃포커싱 수직 대나무 실루엣 기둥 + 에메랄드-실버 댓잎 사선 낙하
        put(
            MoodEffectTheme.BAMBOO_WIND,
            MoodVfxRecipe(
                id = "20_bamboo_grove",
                peakAlpha = 0.44f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.BAMBOO_EDGE_SILHOUETTE,
                    layerCount = 6,
                    primaryRgb = 0x059669,
                    secondaryRgb = 0x10B981,
                    tertiaryRgb = 0x047857,
                    peakAlpha = 0.32f,
                    speed = 0.48f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.BAMBOO_BLADE,
                    count = 20,
                    foregroundOutOfFocusCount = 2,
                    minSizeDp = 8.5f,
                    maxSizeDp = 16.0f,
                    foregroundSizeDp = 28f,
                    alphaMin = 0.28f,
                    alphaMax = 0.44f,
                    foregroundAlpha = 0.15f,
                    primaryRgb = 0x6EE7B7,
                    secondaryRgb = 0x34D399,
                    tertiaryRgb = 0xD1FAE5, // Emerald-silver highlight
                    fallSpeedNorm = 0.088f,
                    driftXNorm = 0.072f, // Crisp diagonal glide
                    flipSpeedMul = 0.95f,
                ),
            ),
        )

        // 21. 사막·모래바람 (Desert Wind): 웜 샌드·테라코타 골드 초미세 모래 고속 수평 기류 + 하단 아지랑이 일렁임
        put(
            MoodEffectTheme.DESERT,
            MoodVfxRecipe(
                id = "21_desert_wind",
                peakAlpha = 0.46f,
                streak = StreakLayerConfig(
                    mode = StreakMode.SAND_GUST,
                    count = 72,
                    speedNormPerSec = 0.88f,
                    widthDp = 0.95f,
                    minLengthDp = 16f,
                    maxLengthDp = 44f,
                    alphaMin = 0.26f,
                    alphaMax = 0.46f,
                    primaryRgb = 0xF59E0B, // Warm Sand
                    secondaryRgb = 0xD97706, // Terracotta Gold
                    tertiaryRgb = 0xFDE68A,
                    yMinNorm = 0.08f,
                    yMaxNorm = 0.94f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HEAT_SHIMMER,
                    layerCount = 5,
                    primaryRgb = 0xF59E0B,
                    secondaryRgb = 0xFB923C,
                    tertiaryRgb = 0xFDE68A,
                    peakAlpha = 0.34f,
                    speed = 0.62f,
                    yStartNorm = 0.62f,
                    yEndNorm = 0.96f,
                ),
            ),
        )

        // =====================================================================
        // [바다 · 물결 (22~26)]
        // =====================================================================

        // 22. 바다 (Ocean): 하단~중단 깊은 코발트·틸 톤의 느리고 웅장한 파도 실크 광막 (6~8초 주기 밀물·썰물 호흡)
        put(
            MoodEffectTheme.OCEAN,
            MoodVfxRecipe(
                id = "22_ocean",
                peakAlpha = 0.42f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.OCEAN_SILK_VEIL,
                    layerCount = 4,
                    primaryRgb = 0x1D4ED8, // Deep Cobalt
                    secondaryRgb = 0x0D9488, // Deep Teal
                    tertiaryRgb = 0x38BDF8,
                    peakAlpha = 0.42f,
                    speed = 0.42f,
                    cycleSec = 7.0f, // 6~8s majestic tide breathing
                    yStartNorm = 0.50f,
                    yEndNorm = 0.92f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT,
                    farCount = 14,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.32f,
                    midCount = 6,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xBAE6FD,
                    secondaryRgb = 0x5EEAD4,
                    tertiaryRgb = 0xE0F2FE,
                    speedNormPerSec = 0.025f,
                    yMinNorm = 0.48f,
                    yMaxNorm = 0.98f,
                ),
            ),
        )

        // 23. 호수·물결 (Lake Ripple): 어두운 수면 곳곳에서 가느다란 은빛 동심원 파문(Concentric Ripples) 번졌다 사라짐
        put(
            MoodEffectTheme.WATER_RIPPLE,
            MoodVfxRecipe(
                id = "23_lake_ripple",
                peakAlpha = 0.44f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CONCENTRIC_RIPPLES,
                    layerCount = 6,
                    primaryRgb = 0xE2E8F0, // Silver ripple
                    secondaryRgb = 0x94A3B8,
                    tertiaryRgb = 0xBAE6FD,
                    peakAlpha = 0.44f,
                    cycleSec = 4.6f,
                    yStartNorm = 0.20f,
                    yEndNorm = 0.92f,
                ),
            ),
        )

        // 24. 심해·아쿠아리움 (Deep Sea): 해파리 그림 금지! 최상단 수직 투과 수중 빛 굴절(Caustics) + 상승 기포 + 딥 시안 발광 플랑크톤
        put(
            MoodEffectTheme.UNDERWATER,
            MoodVfxRecipe(
                id = "24_deep_sea",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.UNDERWATER_CAUSTICS,
                    layerCount = 4,
                    primaryRgb = 0x38BDF8,
                    secondaryRgb = 0x06B6D4,
                    tertiaryRgb = 0xBAE6FD,
                    peakAlpha = 0.44f,
                    speed = 0.52f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.78f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.BIOLUMINESCENT_PLANKTON,
                    farCount = 28,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.46f,
                    midCount = 18,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.36f,
                    nearCount = 0,
                    primaryRgb = 0x22D3EE, // Deep cyan bioluminescent plankton
                    secondaryRgb = 0xBAE6FD, // Transparent micro-bubbles
                    tertiaryRgb = 0x0EA5E9,
                    speedNormPerSec = 0.068f,
                ),
            ),
        )

        // 25. 윤슬·물빛 (Sun Glint): 수평선(앨범 하단~중단) 따라 다이아몬드처럼 짧고 날카롭게 반짝였다 꺼지는 가로형 미세 반사광 군집
        put(
            MoodEffectTheme.SUN_GLINT,
            MoodVfxRecipe(
                id = "25_sun_glint",
                peakAlpha = 0.50f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.SUN_GLINT_HORIZON,
                    primaryRgb = 0xFEF9C3,
                    secondaryRgb = 0x7DD3FC,
                    peakAlpha = 0.50f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.56f, // Open waterline horizon cleanly below album cover
                    rayCount = 5,
                    speed = 0.80f,
                ),
            ),
        )

        // 26. 달빛 밤바다 (Midnight Sea): 미드나잇 네이비 위 상단 중앙~하단 길게 뻗은 은백색 달빛 물기둥(Moon-Path Reflection) 잔물결 흔들림
        put(
            MoodEffectTheme.MIDNIGHT_OCEAN,
            MoodVfxRecipe(
                id = "26_midnight_sea",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.OCEAN_SILK_VEIL,
                    layerCount = 3,
                    primaryRgb = 0x1E3A8A, // Midnight Navy
                    secondaryRgb = 0x172554,
                    tertiaryRgb = 0x3B82F6,
                    peakAlpha = 0.34f,
                    speed = 0.32f,
                    cycleSec = 7.5f,
                    yStartNorm = 0.58f,
                    yEndNorm = 0.95f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.MOON_PATH_COLUMN,
                    primaryRgb = 0xF1F5F9, // Silver-white moon-path
                    secondaryRgb = 0x94A3B8,
                    peakAlpha = 0.46f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.14f, // Stretches from upper-center down to bottom
                    speed = 0.65f,
                ),
            ),
        )

        // =====================================================================
        // [밤하늘 · 우주 전반 (27~30)]
        // =====================================================================

        // 27. 밤하늘 (Night Sky): 상단 절반 1~2px 핀포인트 별빛 서로 다른 주기 명멸(0.15<->0.65f) + 6~9초마다 상단 극세사 은빛 유성 1줄기
        put(
            MoodEffectTheme.NIGHT_SKY,
            MoodVfxRecipe(
                id = "27_night_sky",
                peakAlpha = 0.50f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xC7D2FE,
                    tertiaryRgb = 0xBAE6FD,
                    yMinNorm = 0.02f,
                    yMaxNorm = 0.52f, // Strictly upper half starfield
                    twinkleMinAlpha = 0.15f,
                    twinkleMaxAlpha = 0.65f,
                    microDensityCount = 86,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.METEOR_PERIODIC,
                    count = 1,
                    widthDp = 1.0f,
                    minLengthDp = 42f,
                    maxLengthDp = 82f,
                    alphaMin = 0.32f,
                    alphaMax = 0.52f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xC7D2FE,
                    tertiaryRgb = 0xE2E8F0,
                    yMinNorm = 0.04f,
                    yMaxNorm = 0.36f,
                    periodMinSec = 6.0f,
                    periodMaxSec = 9.0f,
                ),
            ),
        )

        // 28. 오로라 (Aurora): 화면 상단 에메랄드·시안·바이올렛 수직 커튼 결 볼류메트릭 극광
        put(
            MoodEffectTheme.AURORA,
            MoodVfxRecipe(
                id = "28_aurora",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.AURORA_CURTAIN,
                    layerCount = 4,
                    primaryRgb = 0x34D399, // Emerald
                    secondaryRgb = 0x22D3EE, // Cyan
                    tertiaryRgb = 0xA78BFA, // Violet
                    peakAlpha = 0.50f,
                    speed = 0.42f,
                    yStartNorm = 0.02f,
                    yEndNorm = 0.64f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0xA7F3D0,
                    tertiaryRgb = 0xDDD6FE,
                    yMinNorm = 0.02f,
                    yMaxNorm = 0.72f,
                    twinkleMinAlpha = 0.14f,
                    twinkleMaxAlpha = 0.48f,
                    microDensityCount = 48,
                ),
            ),
        )

        // 29. 우주·성운 (Cosmos): 딥 인디고·퍼플 성운 구름 + 앨범 아트 중심 아주 느리게 공전하는 극세사 기하학 궤도 호 + 무중력 별빛
        put(
            MoodEffectTheme.SPACE,
            MoodVfxRecipe(
                id = "29_cosmos",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 3,
                    primaryRgb = 0x312E81, // Deep Indigo
                    secondaryRgb = 0x6D28D9, // Deep Purple
                    tertiaryRgb = 0x4C1D95,
                    peakAlpha = 0.40f,
                    speed = 0.14f,
                    yStartNorm = 0.03f,
                    yEndNorm = 0.72f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.ORBITAL_ARC,
                    primaryRgb = 0xE2E8F0,
                    secondaryRgb = 0xA78BFA,
                    peakAlpha = 0.48f,
                    angleDeg = -22f,
                    speed = 0.18f, // Very slow orbital revolution cleanly outside album art
                    radiusFraction = 0.58f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xC4B5FD,
                    tertiaryRgb = 0x67E8F9,
                    yMinNorm = 0.02f,
                    yMaxNorm = 0.88f,
                    twinkleMinAlpha = 0.14f,
                    twinkleMaxAlpha = 0.56f,
                    microDensityCount = 72,
                ),
            ),
        )

        // 30. 은하수·성단 (Stardust): 좌하단->우상단 대각선 고밀도 은빛 별먼지 띠 — 수백 개 극미세 입자의 깊이감 있는 명멸
        put(
            MoodEffectTheme.COSMIC_DUST,
            MoodVfxRecipe(
                id = "30_stardust",
                peakAlpha = 0.50f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.MILKY_WAY_BAND,
                    farAlpha = 0.50f,
                    nearAlpha = 0.16f,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xC4B5FD,
                    tertiaryRgb = 0xE2E8F0,
                    speedNormPerSec = 0.006f,
                    microDensityCount = 220, // Hundreds of ultra-fine depth-layered stardust grains
                ),
            ),
        )

        // =====================================================================
        // [밤하늘 · 우주 · 시간대 후반 (31~36)]
        // =====================================================================

        // 31. 유성우 (Meteor Shower): 일정한 대각선 각도로 1.5~3초마다 2~3줄기씩 쏟아져 내리는 긴 빛꼬리 유성群
        put(
            MoodEffectTheme.METEOR_SHOWER,
            MoodVfxRecipe(
                id = "31_meteor_shower",
                peakAlpha = 0.52f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0x93C5FD,
                    tertiaryRgb = 0xE0E7FF,
                    yMinNorm = 0.02f,
                    yMaxNorm = 0.58f,
                    twinkleMinAlpha = 0.16f,
                    twinkleMaxAlpha = 0.60f,
                    microDensityCount = 86,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.METEOR_PERIODIC,
                    count = 3, // 2~3 synchronized diagonal meteor cluster
                    angleDeg = 32f,
                    widthDp = 1.25f,
                    minLengthDp = 58f,
                    maxLengthDp = 112f,
                    alphaMin = 0.36f,
                    alphaMax = 0.52f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0x93C5FD,
                    tertiaryRgb = 0xE0E7FF,
                    yMinNorm = 0.03f,
                    yMaxNorm = 0.42f,
                    periodMinSec = 1.5f,
                    periodMaxSec = 3.0f,
                ),
            ),
        )

        // 32. 달빛·만월 (Moonlight): 앨범 아트 뒤편 상단 쿨 실버-화이트 원형 월광 헤일로 + 얇은 밤구름 결
        put(
            MoodEffectTheme.MOONLIGHT,
            MoodVfxRecipe(
                id = "32_moonlight",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.LUNAR_RING_HALO,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xCBD5E1,
                    peakAlpha = 0.48f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // Wraps cleanly outside square album art
                    rayCount = 1, // Full silver-white lunar halo mode
                    speed = 0.28f,
                    radiusFraction = 0.52f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 3,
                    primaryRgb = 0xCBD5E1,
                    secondaryRgb = 0x94A3B8,
                    tertiaryRgb = 0xE2E8F0,
                    peakAlpha = 0.34f,
                    speed = 0.14f,
                    yStartNorm = 0.04f,
                    yEndNorm = 0.64f,
                ),
            ),
        )

        // 33. 붉은 달·다크 (Blood Moon): 칠흑 바탕 위 앨범 뒤편 개기월식 크림슨-블러드 링 헤일로 + 짙은 가장자리 비네팅
        put(
            MoodEffectTheme.BLOOD_MOON,
            MoodVfxRecipe(
                id = "33_blood_moon",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.EDGE_VIGNETTE,
                    layerCount = 2,
                    primaryRgb = 0x050507,
                    secondaryRgb = 0x7F1D1D,
                    tertiaryRgb = 0x450A0A,
                    peakAlpha = 0.46f,
                    speed = 0.22f,
                    yStartNorm = 0.0f,
                    yEndNorm = 1.0f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.LUNAR_RING_HALO,
                    primaryRgb = 0xEF4444,
                    secondaryRgb = 0x991B1B,
                    peakAlpha = 0.50f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // Total eclipse ring framing outside album art
                    rayCount = 2, // Eclipse dark umbra + burning crimson corona ring
                    speed = 0.34f,
                    radiusFraction = 0.51f,
                ),
            ),
        )

        // 34. 새벽·여명 (Dawn): 하단 딥 네이비 -> 상단 수평선 코랄-피치 & 페일 블루 교차 일출 직전 대기 광원
        put(
            MoodEffectTheme.DAWN,
            MoodVfxRecipe(
                id = "34_dawn",
                peakAlpha = 0.44f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HORIZON_GRADIENT,
                    layerCount = 3,
                    primaryRgb = 0x93C5FD, // Pale blue upper sky
                    secondaryRgb = 0xFDBA74, // Calm coral-peach pre-dawn horizon
                    tertiaryRgb = 0x1E3A8A, // Deep navy lower depth
                    peakAlpha = 0.44f,
                    speed = 0.22f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.96f,
                    topDawnGlowRgb = 0xFED7AA,
                    topDawnGlowAlpha = 0.38f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFDBA74,
                    secondaryRgb = 0x93C5FD,
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.54f,
                    speed = 0.20f,
                    radiusFraction = 0.72f,
                ),
            ),
        )

        // 35. 골든아워 (Golden Hour): 좌상단 창가 대각선 호박빛 햇살 기둥 + 빛줄기 내부에서만 반짝이는 황금 먼지 입자
        put(
            MoodEffectTheme.GOLDEN_HOUR,
            MoodVfxRecipe(
                id = "35_golden_hour",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.GOD_RAYS_DIAGONAL,
                    primaryRgb = 0xFDE68A,
                    secondaryRgb = 0xF59E0B,
                    peakAlpha = 0.48f,
                    anchorXNorm = 0.10f, // Top-left window source
                    anchorYNorm = 0.06f,
                    rayCount = 5,
                    angleDeg = -34f, // Diagonal beam pouring down-right
                    speed = 0.24f,
                    radiusFraction = 0.88f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.BEAM_DUST, // Golden motes strictly inside top-left shaft
                    farCount = 36,
                    farRadiusDp = 1.6f,
                    farAlpha = 0.46f,
                    midCount = 16,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.34f,
                    nearCount = 4,
                    nearMinRadiusDp = 16f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.14f,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFBBF24,
                    tertiaryRgb = 0xF59E0B,
                    speedNormPerSec = 0.024f,
                ),
            ),
        )

        // 36. 노을 (Sunset): 상단 딥 바이올렛 -> 중단 버닝 오렌지·마젠타 황혼 수평선 그라데이션
        put(
            MoodEffectTheme.SUNSET,
            MoodVfxRecipe(
                id = "36_sunset",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HORIZON_GRADIENT,
                    layerCount = 3,
                    primaryRgb = 0x5B21B6, // Deep twilight violet upper
                    secondaryRgb = 0xF97316, // Burning sunset orange mid
                    tertiaryRgb = 0xDB2777, // Rich magenta lower-mid glow
                    peakAlpha = 0.48f,
                    speed = 0.26f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.94f,
                    topDawnGlowRgb = 0xFB923C,
                    topDawnGlowAlpha = 0.40f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFB923C,
                    secondaryRgb = 0xEC4899,
                    peakAlpha = 0.38f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.56f,
                    speed = 0.26f,
                    radiusFraction = 0.74f,
                ),
            ),
        )

        // =====================================================================
        // [불빛 · 에너지 · 빛/광학 (37~45)]
        // =====================================================================

        // 37. 불꽃 (Flame): 하단 가장자리 딥 앰버·버밀리온 열기 광막 + 주황빛 불씨(Embers)의 유선형 상승 소멸
        put(
            MoodEffectTheme.FIRE,
            MoodVfxRecipe(
                id = "37_flame",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HEAT_SHIMMER,
                    layerCount = 4,
                    primaryRgb = 0xEA580C, // Deep amber heat haze
                    secondaryRgb = 0xDC2626, // Vermilion glow
                    tertiaryRgb = 0xF59E0B,
                    peakAlpha = 0.38f,
                    speed = 0.85f,
                    yStartNorm = 0.62f,
                    yEndNorm = 1.0f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xEA580C,
                    secondaryRgb = 0xDC2626,
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.94f, // Bottom heat rim glow
                    speed = 1.45f,
                    radiusFraction = 0.68f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISING_EMBERS,
                    farCount = 34,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.48f,
                    midCount = 16,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.36f,
                    nearCount = 4,
                    nearMinRadiusDp = 16f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.14f,
                    primaryRgb = 0xFB923C,
                    secondaryRgb = 0xF97316,
                    tertiaryRgb = 0xFEF08A,
                    speedNormPerSec = 0.14f,
                    swayAmpNorm = 0.048f,
                ),
            ),
        )

        // 38. 불꽃 스파크 (Electric Sparks): 앨범 뒤·가장자리 고속 백금·일렉트릭 골드 스파크 & 가느다란 소멸 궤적
        put(
            MoodEffectTheme.FIRE_SPARKS,
            MoodVfxRecipe(
                id = "38_electric_sparks",
                peakAlpha = 0.50f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFACC15,
                    secondaryRgb = 0xFB923C,
                    peakAlpha = 0.38f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f,
                    speed = 1.80f,
                    radiusFraction = 0.68f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.ELECTRIC_SPARKS,
                    count = 40,
                    speedNormPerSec = 1.35f,
                    widthDp = 1.15f,
                    minLengthDp = 16f,
                    maxLengthDp = 42f,
                    alphaMin = 0.34f,
                    alphaMax = 0.50f,
                    primaryRgb = 0xF8FAFC, // Platinum white spark core
                    secondaryRgb = 0xFACC15, // Electric gold
                    tertiaryRgb = 0xFB923C, // Hot amber trail
                ),
            ),
        )

        // 39. 불꽃놀이 (Fireworks): 원색 폭죽 금지! 샴페인 골드·실버-화이트 버들불꽃(Willow Fireworks)
        put(
            MoodEffectTheme.FIREWORKS,
            MoodVfxRecipe(
                id = "39_willow_fireworks",
                peakAlpha = 0.50f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.WILLOW_FIREWORKS,
                    farCount = 30,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.50f,
                    midCount = 12,
                    midRadiusDp = 2.6f,
                    midAlpha = 0.36f,
                    primaryRgb = 0xFDE68A, // Champagne gold
                    secondaryRgb = 0xF8FAFC, // Silver-white
                    tertiaryRgb = 0xFEF3C7, // Warm champagne pearl
                    yMinNorm = 0.04f,
                    yMaxNorm = 0.68f,
                ),
            ),
        )

        // 40. 반딧불 (Fireflies): 깊은 숲 어둠 속 연황록·골드빛 소프트 점광원(3~5dp) 12~18개 유영 & 호흡 점멸
        put(
            MoodEffectTheme.FIREFLY,
            MoodVfxRecipe(
                id = "40_fireflies",
                peakAlpha = 0.46f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FIREFLY_WANDER,
                    farCount = 0,
                    midCount = 15, // Strictly 12..18 luminous firefly orbs
                    midRadiusDp = 4.0f, // 3..5dp soft glowing point sources
                    midAlpha = 0.46f,
                    nearCount = 0,
                    primaryRgb = 0xD9F99D, // Pale yellow-green
                    secondaryRgb = 0xFDE047, // Warm firefly gold
                    tertiaryRgb = 0xBEF264, // Soft forest lime
                    speedNormPerSec = 0.026f,
                ),
            ),
        )

        // 41. 풍등·등불 (Sky Lanterns): 하단->상단 아주 느리게 떠오르는 앰버-골드 세로 타원형 원근 심도 보케
        put(
            MoodEffectTheme.LANTERN,
            MoodVfxRecipe(
                id = "41_sky_lanterns",
                peakAlpha = 0.46f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.SKY_LANTERN_OVAL,
                    farCount = 18,
                    farRadiusDp = 2.4f,
                    farAlpha = 0.34f,
                    midCount = 11,
                    midRadiusDp = 6.2f,
                    midAlpha = 0.46f,
                    nearCount = 4,
                    nearMinRadiusDp = 15f,
                    nearMaxRadiusDp = 22f,
                    nearAlpha = 0.24f,
                    primaryRgb = 0xF59E0B, // Warm amber
                    secondaryRgb = 0xFDE68A, // Golden lantern core
                    tertiaryRgb = 0xEA580C, // Deep warm orange
                    speedNormPerSec = 0.022f, // Very slow contemplative rise
                    swayAmpNorm = 0.024f,
                    stretchY = 1.48f, // Vertical oval silhouette
                ),
            ),
        )

        // 42. 촛불·온기 (Candlelight): 화면 하단 중앙 #FFAA55 단일 광원의 불규칙한 유기적 일렁임(Organic Flicker)
        put(
            MoodEffectTheme.CANDLELIGHT,
            MoodVfxRecipe(
                id = "42_candlelight",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.CANDLE_ORGANIC_FLICKER,
                    primaryRgb = 0xFFAA55, // Exact warm candle color
                    secondaryRgb = 0xB45309, // Deep warm hearth shadow
                    peakAlpha = 0.46f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.88f, // Bottom-center warm light source
                    speed = 1.0f,
                    radiusFraction = 0.66f,
                ),
            ),
        )

        // 43. 골드·찬란 (Golden Glow): 샴페인 골드·백금 사선 빛줄기 + 보석 커팅면 찰나 4각 십자 글린트
        put(
            MoodEffectTheme.GOLD_LUXURY,
            MoodVfxRecipe(
                id = "43_golden_glow",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.GOD_RAYS_DIAGONAL,
                    primaryRgb = 0xFEF3C7, // Champagne gold
                    secondaryRgb = 0xE2E8F0, // Platinum sheen
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.86f,
                    anchorYNorm = 0.06f,
                    rayCount = 4,
                    angleDeg = 36f,
                    speed = 0.22f,
                    radiusFraction = 0.78f,
                ),
                secondaryFlare = FlareHaloLayerConfig(
                    mode = FlareMode.DIAMOND_GLINTS,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFFFFFF,
                    peakAlpha = 0.48f,
                    rayCount = 16, // Crisp fleeting 4-point gemstone glints
                    speed = 1.0f,
                ),
            ),
        )

        // 44. 무지개·프리즘 (Rainbow Prism): 원색 무지개 띠 금지! 극도로 투명한 파스텔 스펙트럼 광학 라이트 리크
        put(
            MoodEffectTheme.RAINBOW,
            MoodVfxRecipe(
                id = "44_rainbow_prism",
                peakAlpha = 0.40f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.PRISM_LIGHT_LEAK,
                    layerCount = 5, // Translucent pastel spectral optical bands
                    primaryRgb = 0xBAE6FD, // Pastel ice cyan
                    secondaryRgb = 0xFBCFE8, // Pastel rose blush
                    tertiaryRgb = 0xFEF08A, // Pastel champagne gold
                    peakAlpha = 0.40f,
                    speed = 0.16f, // Slow diagonal lens drift
                    yStartNorm = 0.04f,
                    yEndNorm = 0.86f,
                ),
            ),
        )

        // 45. 크리스탈 프리즘 (Crystal Prism): 유리 다면체 사선 굴절광(Caustic Shards) + 극미세 1~2px 시안/마젠타 색수차
        put(
            MoodEffectTheme.CRYSTAL_PRISM,
            MoodVfxRecipe(
                id = "45_crystal_prism",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.CAUSTIC_SHARDS,
                    primaryRgb = 0xFFFFFF, // Pure clear white glass refraction
                    secondaryRgb = 0xE0F2FE,
                    peakAlpha = 0.48f,
                    rayCount = 8,
                    angleDeg = 34f,
                    speed = 0.30f,
                    radiusFraction = 0.62f,
                ),
                secondaryFlare = FlareHaloLayerConfig(
                    mode = FlareMode.DIAMOND_GLINTS,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xBAE6FD,
                    peakAlpha = 0.38f,
                    rayCount = 10,
                    speed = 0.85f,
                ),
            ),
        )

        // =====================================================================
        // [도시 · 라운지 · 레트로 (46~53)]
        // =====================================================================

        // 46. 도시·네온 (Neon City): 하단·측면 가장자리 딥 시안·마젠타·앰버 아웃포커싱 원형 보케의 느린 수평 유영
        put(
            MoodEffectTheme.NEON_CITY,
            MoodVfxRecipe(
                id = "46_neon_city",
                peakAlpha = 0.44f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.HORIZONTAL_NEON_DRIFT,
                    farCount = 12,
                    farRadiusDp = 4.5f,
                    farAlpha = 0.30f,
                    midCount = 14,
                    midRadiusDp = 12.0f,
                    midAlpha = 0.36f,
                    nearCount = 8,
                    nearMinRadiusDp = 24f,
                    nearMaxRadiusDp = 38f,
                    nearAlpha = 0.22f,
                    primaryRgb = 0x06B6D4, // Deep neon cyan
                    secondaryRgb = 0xEC4899, // Neon magenta
                    tertiaryRgb = 0xF59E0B, // Streetlamp amber
                    speedNormPerSec = 0.022f,
                    edgeBiasOnly = true,
                ),
            ),
        )

        // 47. 사이버·신스 (Cyber Synth): 앨범 중앙선 가로지르는 블루-바이올렛 아나모픽 플레어 + 스캔라인·도트 매트릭스
        put(
            MoodEffectTheme.CYBER,
            MoodVfxRecipe(
                id = "47_cyber_synth",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.ANAMORPHIC_FLARE,
                    primaryRgb = 0x38BDF8, // Electric cyan-blue core
                    secondaryRgb = 0x8B5CF6, // Synth violet wing
                    peakAlpha = 0.48f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // Locked strictly across album center line
                    speed = 0.42f,
                    radiusFraction = 0.56f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.CYBER_SCANLINE_MATRIX,
                    primaryRgb = 0x22D3EE,
                    secondaryRgb = 0x818CF8,
                    peakAlpha = 0.32f,
                    densityCount = 24,
                    speed = 0.55f,
                ),
            ),
        )

        // 48. 클럽·파티 (Club Party): 미러볼 반사광 은빛·백색 점광원 원호 회전 + 리듬감 있는 배경 광원 맥동
        put(
            MoodEffectTheme.CLUB,
            MoodVfxRecipe(
                id = "48_club_party",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xEC4899, // Rhythmic club magenta-indigo pulse
                    secondaryRgb = 0x4F46E5,
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f,
                    speed = 2.15f, // Rhythmic pulse cadence
                    radiusFraction = 0.64f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.MIRRORBALL_ARCS,
                    farCount = 22,
                    farRadiusDp = 1.8f,
                    farAlpha = 0.46f,
                    midCount = 14,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.36f,
                    primaryRgb = 0xFFFFFF, // Pure white mirrorball glint
                    secondaryRgb = 0xE2E8F0, // Silver reflection
                    tertiaryRgb = 0xBAE6FD,
                    speedNormPerSec = 0.28f,
                ),
            ),
        )

        // 49. 새벽 드라이브 (Midnight Drive): 좌우 가장자리 헤드라이트 백색·테일라이트 적색 고속 원근 궤적
        put(
            MoodEffectTheme.MIDNIGHT_DRIVE,
            MoodVfxRecipe(
                id = "49_midnight_drive",
                peakAlpha = 0.48f,
                streak = StreakLayerConfig(
                    mode = StreakMode.HIGHWAY_TRAIL,
                    count = 34,
                    speedNormPerSec = 1.05f,
                    widthDp = 1.45f,
                    minLengthDp = 38f,
                    maxLengthDp = 88f,
                    alphaMin = 0.30f,
                    alphaMax = 0.48f,
                    primaryRgb = 0xF8FAFC, // Pure white headlights
                    secondaryRgb = 0xEF4444, // Red taillights
                    tertiaryRgb = 0xFDE68A, // Warm sodium highway lamp glint
                    yMinNorm = 0.14f,
                    yMaxNorm = 0.90f,
                ),
            ),
        )

        // 50. 추억·레트로 (Nostalgia): 35mm 미세 세로 스크래치·더스트·코너 앰버 라이트 리크 + 강화 필름 그레인
        put(
            MoodEffectTheme.NOSTALGIA,
            MoodVfxRecipe(
                id = "50_nostalgia_35mm",
                peakAlpha = 0.44f,
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.FILM_35MM_SCRATCH_LEAK,
                    primaryRgb = 0xFEF3C7, // Film highlight dust & scratch
                    secondaryRgb = 0xF59E0B, // Warm amber corner light leak
                    peakAlpha = 0.44f,
                    densityCount = 16,
                    speed = 0.48f,
                ),
            ),
        )

        // 51. 바이닐 라운지 (Vinyl Lounge): 앨범 뒤 미세 동심원 LP 그루브 + 45° 은빛 반사광 + 진공관 오렌지 백라이트
        put(
            MoodEffectTheme.VINYL_LOUNGE,
            MoodVfxRecipe(
                id = "51_vinyl_lounge",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.VINYL_GROOVE_SHEEN,
                    primaryRgb = 0xE2E8F0, // 45-degree specular silver groove sheen
                    secondaryRgb = 0x94A3B8,
                    peakAlpha = 0.48f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // Concentric LP grooves protruding cleanly outside album cover
                    speed = 0.42f,
                    radiusFraction = 0.58f,
                ),
                secondaryFlare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xEA580C, // Warm vacuum-tube orange glow
                    secondaryRgb = 0xF59E0B,
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.78f,
                    speed = 0.35f,
                    radiusFraction = 0.66f,
                ),
            ),
        )

        // 52. 카페·로파이 (Lo-Fi Cafe): 에스프레소-앰버 배경광 + 하단에서 느리게 피어오르는 실크 스팀 + 창가 빗방울 1~2줄기
        put(
            MoodEffectTheme.COFFEE_CAFE,
            MoodVfxRecipe(
                id = "52_lofi_cafe",
                peakAlpha = 0.44f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xD97706, // Warm espresso-amber room glow
                    secondaryRgb = 0x78350F,
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.58f,
                    speed = 0.28f,
                    radiusFraction = 0.72f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.STEAM_WISPS,
                    layerCount = 4, // Ultra-thin curling coffee steam wisps
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFDE68A,
                    tertiaryRgb = 0xE2E8F0,
                    peakAlpha = 0.40f,
                    speed = 0.32f,
                    yStartNorm = 0.48f,
                    yEndNorm = 0.98f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.GLASS_DROPLET_TRAILS,
                    primaryRgb = 0xFDE68A,
                    secondaryRgb = 0xBAE6FD,
                    peakAlpha = 0.38f,
                    densityCount = 2, // Delicate 1~2 windowpane raindrop trails
                    speed = 0.30f,
                ),
            ),
        )

        // 53. 와인·재즈바 (Jazz Lounge): 딥 버건디·앰버 위스키 스포트라이트 + 미세 샴페인 금빛 기포 + 희미한 재즈 스모크
        put(
            MoodEffectTheme.CHERRY_WINE,
            MoodVfxRecipe(
                id = "53_jazz_lounge",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x881337, // Deep burgundy velvet spotlight
                    secondaryRgb = 0xD97706, // Warm amber whiskey glow
                    peakAlpha = 0.42f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.56f,
                    speed = 0.30f,
                    radiusFraction = 0.72f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2, // Faint drifting jazz-club haze
                    primaryRgb = 0x9F1239,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0xFDE68A,
                    peakAlpha = 0.30f,
                    speed = 0.14f,
                    yStartNorm = 0.44f,
                    yEndNorm = 0.82f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.CHAMPAGNE_EFFERVESCENCE,
                    farCount = 34,
                    farRadiusDp = 1.25f,
                    farAlpha = 0.46f,
                    midCount = 14,
                    midRadiusDp = 2.2f,
                    midAlpha = 0.32f,
                    primaryRgb = 0xFDE68A, // Champagne gold micro bubbles
                    secondaryRgb = 0xFBBF24,
                    tertiaryRgb = 0xFEF3C7,
                    speedNormPerSec = 0.11f,
                ),
            ),
        )

        // =====================================================================
        // [감정 · 몽환 · 계절 · 여행 (54~60)]
        // =====================================================================

        // 54. 사랑 (Love): 하트 스티커 영구 금지! 로즈골드·블러시 핑크·캔들 앰버 Screen 블렌드 보케의 심박 리듬 상승
        put(
            MoodEffectTheme.LOVE,
            MoodVfxRecipe(
                id = "54_love_screen_bokeh",
                peakAlpha = 0.44f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.HEARTBEAT_SCREEN_BOKEH,
                    farCount = 14,
                    farRadiusDp = 4.2f,
                    farAlpha = 0.36f,
                    midCount = 14,
                    midRadiusDp = 11.5f,
                    midAlpha = 0.42f,
                    nearCount = 6,
                    nearMinRadiusDp = 22f,
                    nearMaxRadiusDp = 34f,
                    nearAlpha = 0.22f,
                    primaryRgb = 0xFDA4AF, // Rose gold
                    secondaryRgb = 0xF9A8D4, // Blush pink
                    tertiaryRgb = 0xFDBA74, // Warm candle amber
                    speedNormPerSec = 0.036f,
                    swayAmpNorm = 0.028f,
                ),
            ),
        )

        // 55. 이별 (Breakup): 차가운 딥 슬레이트 블루 배경광 + 투명 물방울 2~3줄기의 아주 느리고 묵직한 눈물 궤적
        put(
            MoodEffectTheme.BREAKUP,
            MoodVfxRecipe(
                id = "55_breakup_teardrops",
                peakAlpha = 0.44f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x334155, // Cold deep slate blue
                    secondaryRgb = 0x1E3A8A, // Somber nocturnal cobalt
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.56f,
                    speed = 0.22f,
                    radiusFraction = 0.74f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.GLASS_DROPLET_TRAILS,
                    primaryRgb = 0xE0F2FE, // Clear glassy highlight
                    secondaryRgb = 0x93C5FD, // Cold slate-blue tear reflection
                    peakAlpha = 0.46f,
                    densityCount = 3, // Strictly 2~3 slow, heavy glossy droplet trails
                    speed = 0.32f,
                ),
            ),
        )

        // 56. 꿈·몽환 (Dream): 앨범 뒤 얇은 파스텔 실버 실크 베일 + 중력 역행 초미세 발광 더스트
        put(
            MoodEffectTheme.DREAM,
            MoodVfxRecipe(
                id = "56_dream_silk",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.AURORA_CURTAIN,
                    layerCount = 3,
                    primaryRgb = 0xDDD6FE, // Translucent pastel lavender silk
                    secondaryRgb = 0xE2E8F0, // Silver-mist veil
                    tertiaryRgb = 0xBAE6FD, // Ethereal pale sky
                    peakAlpha = 0.42f,
                    speed = 0.16f,
                    yStartNorm = 0.03f,
                    yEndNorm = 0.66f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT, // Anti-gravity luminescent micro dust
                    farCount = 36,
                    farRadiusDp = 1.35f,
                    farAlpha = 0.44f,
                    midCount = 12,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.30f,
                    nearCount = 3,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 26f,
                    nearAlpha = 0.14f,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xDDD6FE,
                    tertiaryRgb = 0xBAE6FD,
                    speedNormPerSec = 0.028f,
                    swayAmpNorm = 0.030f,
                ),
            ),
        )

        // 57. 나비·환상 (Butterfly): 만화 나비 금지! 반투명 빛 날개 실루엣 2~3쌍의 유선형 비행 + 은빛 인분 잔광
        put(
            MoodEffectTheme.BUTTERFLY,
            MoodVfxRecipe(
                id = "57_light_wings",
                peakAlpha = 0.46f,
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.LIGHT_WING,
                    count = 3, // Strictly 2~3 translucent paired light-wings + scale-dust wake
                    foregroundOutOfFocusCount = 0,
                    minSizeDp = 14f,
                    maxSizeDp = 20f,
                    alphaMin = 0.32f,
                    alphaMax = 0.46f,
                    primaryRgb = 0xBAE6FD, // Translucent luminous sky-silver
                    secondaryRgb = 0xDDD6FE, // Ethereal violet light
                    tertiaryRgb = 0xFFFFFF, // Silver scale-dust afterglow
                    fallSpeedNorm = -0.028f,
                    driftXNorm = 0.042f,
                    flipSpeedMul = 1.25f,
                ),
            ),
        )

        // 58. 마법·판타지 (Arcane Magic): 마법진·지팡이 금지! 딥 인디고·골드 배경 위 나선형 상승 미세 금빛 성단 입자
        put(
            MoodEffectTheme.ANIME_MAGIC,
            MoodVfxRecipe(
                id = "58_arcane_spiral",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x312E81, // Deep midnight indigo atmosphere
                    secondaryRgb = 0xD97706, // Mystical warm gold undertone
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f,
                    speed = 0.32f,
                    radiusFraction = 0.66f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.SPIRAL_UPDRAFT, // Helical rising stardust updraft
                    farCount = 34,
                    farRadiusDp = 1.45f,
                    farAlpha = 0.48f,
                    midCount = 16,
                    midRadiusDp = 2.8f,
                    midAlpha = 0.36f,
                    primaryRgb = 0xFDE68A, // Fine golden stardust
                    secondaryRgb = 0xFBBF24, // Arcane gold
                    tertiaryRgb = 0xFFFFFF, // Starlight white sparkle
                    speedNormPerSec = 0.068f,
                    microDensityCount = 110,
                ),
            ),
        )

        // 59. 종이비행기 (Paper Plane): 비행기 아이콘 금지! 청명한 하늘빛 위 순백 광점 1개의 포물선 실크 궤적
        put(
            MoodEffectTheme.PAPER_PLANE,
            MoodVfxRecipe(
                id = "59_silk_trajectory",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xBAE6FD, // Clear dawn-lit sky glow
                    secondaryRgb = 0xFED7AA, // Subtle warm horizon air
                    peakAlpha = 0.36f,
                    anchorXNorm = 0.78f,
                    anchorYNorm = 0.08f,
                    speed = 0.20f,
                    radiusFraction = 0.76f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.PARABOLIC_ARC,
                    count = 1, // Single poetic pure-white point + slender fading silk trail
                    widthDp = 1.15f,
                    alphaMin = 0.32f,
                    alphaMax = 0.46f,
                    primaryRgb = 0xFFFFFF, // Pure crisp white leading point
                    secondaryRgb = 0xE0F2FE, // Translucent silk wake
                    tertiaryRgb = 0xBAE6FD,
                ),
            ),
        )

        // 60. 눈 오는 밤·성탄 (Snowy Eve): 산타·트리 아이콘 금지! 고요한 3중 심도 눈 + 모서리 샴페인 골드·크림슨 트리 전구 보케
        put(
            MoodEffectTheme.SNOWY_NIGHT,
            MoodVfxRecipe(
                id = "60_snowy_eve",
                peakAlpha = 0.46f,
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FALL_SINE,
                    farCount = 26,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.46f,
                    midCount = 15,
                    midRadiusDp = 3.5f,
                    midAlpha = 0.30f,
                    nearCount = 4,
                    nearMinRadiusDp = 20f,
                    nearMaxRadiusDp = 28f,
                    nearAlpha = 0.12f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xF8FAFC,
                    speedNormPerSec = 0.052f, // Calm silent snowfall
                    swayAmpNorm = 0.026f,
                ),
                secondaryBokeh = DofBokehLayerConfig(
                    motion = BokehMotion.CORNER_WARM_LIGHTS,
                    nearCount = 10, // Warm out-of-focus tree lights twinkling in lower & side corners
                    nearMinRadiusDp = 20f,
                    nearMaxRadiusDp = 34f,
                    nearAlpha = 0.34f,
                    primaryRgb = 0xFDE68A, // Warm champagne gold light
                    secondaryRgb = 0xBE123C, // Deep holiday crimson light
                    tertiaryRgb = 0xF59E0B, // Warm amber candle light
                    edgeBiasOnly = true,
                ),
            ),
        )
    }

    /** Returns the immutable optical VFX recipe for [theme]. Always non-null for all 60 themes. */
    fun recipeFor(theme: MoodEffectTheme): MoodVfxRecipe =
        RECIPES[theme] ?: TITANIUM_MOONLIGHT_STARDUST_RECIPE

    /** Returns true if [theme] has a precision-mapped Phase-1 optical recipe (1..30). */
    fun isPhase1Theme(theme: MoodEffectTheme): Boolean = theme in PHASE1_THEMES

    /** Returns true if [theme] has a precision-mapped Phase-2 optical recipe (31..60). */
    fun isPhase2Theme(theme: MoodEffectTheme): Boolean = theme in PHASE2_THEMES

    /**
     * Classifies [palette] / [fallbackAccent] into one of the 4 optical fallback categories for
     * instrumental or lyrics-less tracks:
     * - Cool Blue / Cyan -> `MIDNIGHT_OCEAN` or `NIGHT_SKY`
     * - Warm Red / Orange / Gold -> `CANDLELIGHT` or `GOLDEN_HOUR`
     * - Purple / Magenta / Neon -> `DREAM` or `CRYSTAL_PRISM`
     * - Achromatic / Monochrome -> `TitaniumMoonlight` backlight + subtle `COSMIC_DUST` micro stardust
     */
    fun classifyAccentCategory(
        palette: ObsidianMoodPalette?,
        fallbackAccent: Color = Color.Unspecified,
    ): AccentFallbackCategory {
        if (palette != null && palette.isTitaniumMoonlight) {
            return AccentFallbackCategory.ACHROMATIC_TITANIUM
        }
        val color = when {
            palette != null && palette.accent != Color.Unspecified -> palette.accent
            fallbackAccent != Color.Unspecified -> fallbackAccent
            else -> return AccentFallbackCategory.ACHROMATIC_TITANIUM
        }
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color.toArgb() or (0xFF shl 24), hsl)
        val hue = ((hsl[0] % 360f) + 360f) % 360f
        val sat = hsl[1]

        if (sat < 0.16f) {
            return AccentFallbackCategory.ACHROMATIC_TITANIUM
        }
        return when {
            // Purple / Violet / Magenta / Neon Pink
            hue in 255f..335f -> AccentFallbackCategory.PURPLE_MAGENTA_NEON
            // Cool Blue / Cyan / Teal
            hue in 135f..255f -> AccentFallbackCategory.COOL_BLUE_CYAN
            // Warm Red / Orange / Amber / Gold / Warm Yellow-Green
            else -> AccentFallbackCategory.WARM_RED_ORANGE_GOLD
        }
    }

    /**
     * Deterministically resolves an instrumental / lyrics-less track's optical fallback theme & recipe
     * from its [ObsidianMoodPalette] and [songSeed] (e.g., song ID hash).
     */
    fun resolveNoLyricsAccentFallback(
        palette: ObsidianMoodPalette?,
        fallbackAccent: Color = Color.Unspecified,
        songSeed: String = "",
    ): NoLyricsAccentResolution {
        val category = classifyAccentCategory(palette, fallbackAccent)
        val pickSecond = (songSeed.hashCode() and 1) == 1
        return when (category) {
            AccentFallbackCategory.COOL_BLUE_CYAN -> {
                val theme = if (pickSecond) MoodEffectTheme.NIGHT_SKY else MoodEffectTheme.MIDNIGHT_OCEAN
                NoLyricsAccentResolution(category, theme, recipeFor(theme))
            }
            AccentFallbackCategory.WARM_RED_ORANGE_GOLD -> {
                val theme = if (pickSecond) MoodEffectTheme.GOLDEN_HOUR else MoodEffectTheme.CANDLELIGHT
                NoLyricsAccentResolution(category, theme, recipeFor(theme))
            }
            AccentFallbackCategory.PURPLE_MAGENTA_NEON -> {
                val theme = if (pickSecond) MoodEffectTheme.CRYSTAL_PRISM else MoodEffectTheme.DREAM
                NoLyricsAccentResolution(category, theme, recipeFor(theme))
            }
            AccentFallbackCategory.ACHROMATIC_TITANIUM -> {
                NoLyricsAccentResolution(
                    category = category,
                    theme = MoodEffectTheme.COSMIC_DUST,
                    recipe = TITANIUM_MOONLIGHT_STARDUST_RECIPE,
                )
            }
        }
    }
}
