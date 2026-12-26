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
 * `0.34f..0.54f` peak alpha with Leica Core+Corona softness, full-canvas immersion, multi-layer
 * optical depth (>= 2 layers per mood), and zero cartoon clipart.
 */
object MoodVfxRecipeRegistry {
    const val MIN_OPTICAL_PEAK_ALPHA: Float = 0.34f
    const val MAX_OPTICAL_PEAK_ALPHA: Float = 0.54f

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
     * atmospheric silver-slate mist veil + delicate Milky Way micro stardust.
     */
    val TITANIUM_MOONLIGHT_STARDUST_RECIPE: MoodVfxRecipe = MoodVfxRecipe(
        id = "titanium_moonlight_stardust",
        peakAlpha = 0.42f,
        spatialMaskStrength = 0.45f,
        veil = VeilCausticsLayerConfig(
            mode = VeilMode.MIST_DRIFT,
            layerCount = 2,
            primaryRgb = 0xAAB6C8,
            secondaryRgb = 0x475569,
            tertiaryRgb = 0xCBD5E1,
            peakAlpha = 0.26f,
            speed = 0.16f,
            yStartNorm = 0.14f,
            yEndNorm = 0.84f,
        ),
        flare = FlareHaloLayerConfig(
            mode = FlareMode.RIM_GLOW_BACKLIGHT,
            primaryRgb = 0xAAB6C8,
            secondaryRgb = 0x232C3B,
            peakAlpha = 0.40f,
            anchorXNorm = 0.50f,
            anchorYNorm = -1f, // follows coverCenterYFraction
            speed = 0.28f,
            radiusFraction = 0.72f,
        ),
        bokeh = DofBokehLayerConfig(
            motion = BokehMotion.MILKY_WAY_BAND,
            farAlpha = 0.40f,
            nearAlpha = 0.12f,
            primaryRgb = 0xE2E8F0,
            secondaryRgb = 0xAAB6C8,
            tertiaryRgb = 0xCBD5E1,
            speedNormPerSec = 0.004f,
            microDensityCount = 160,
        ),
    )

    private val RECIPES: Map<MoodEffectTheme, MoodVfxRecipe> = buildMap {
        // =====================================================================
        // [날씨 · 대기 (1~9)]
        // =====================================================================

        // 1. 비 (Rain): 15° 사선 고속 은백색 빗줄기(코로나 포함) + 차가운 빗속 대기 안개 + 가장자리 아웃포커싱 빗방울 보케
        put(
            MoodEffectTheme.RAIN,
            MoodVfxRecipe(
                id = "01_rain",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0x334155,
                    secondaryRgb = 0x64748B,
                    tertiaryRgb = 0x94A3B8,
                    peakAlpha = 0.28f,
                    speed = 0.34f,
                    yStartNorm = 0.08f,
                    yEndNorm = 0.88f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.RAIN_DIAGONAL,
                    count = 56,
                    angleDeg = 15f,
                    speedNormPerSec = 1.42f,
                    widthDp = 0.95f,
                    minLengthDp = 28f,
                    maxLengthDp = 58f,
                    alphaMin = 0.30f,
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
                    nearCount = 4,
                    nearMinRadiusDp = 20f,
                    nearMaxRadiusDp = 30f,
                    nearAlpha = 0.22f,
                    primaryRgb = 0xBAE6FD,
                    secondaryRgb = 0xE2E8F0,
                    tertiaryRgb = 0x94A3B8,
                    speedNormPerSec = 0.045f,
                    swayAmpNorm = 0.008f,
                    edgeBiasOnly = true,
                ),
            ),
        )

        // 2. 도시의 빗속 (City Rain): 비 사선 빛줄기 + 하단/좌우 젖은 유리창 세로 번짐 앰버·시안·로즈 네온 보케 + 유리 빗방울 궤적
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
                    widthDp = 0.95f,
                    minLengthDp = 24f,
                    maxLengthDp = 54f,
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
                    midRadiusDp = 8.0f,
                    midAlpha = 0.32f,
                    nearCount = 6,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 28f,
                    nearAlpha = 0.26f,
                    primaryRgb = 0xF59E0B, // Amber streetlamp
                    secondaryRgb = 0x22D3EE, // Cyan neon
                    tertiaryRgb = 0xFB7185, // Rose neon
                    stretchY = 3.0f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.GLASS_DROPLET_TRAILS,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0x67E8F9,
                    peakAlpha = 0.34f,
                    densityCount = 12,
                    speed = 0.55f,
                ),
            ),
        )

        // 3. 눈 (Snow): 차가운 겨울밤 은빛 대기 광막 + 3중 DOF 눈송이 보케 좌우 사인파 느린 하강
        put(
            MoodEffectTheme.SNOW,
            MoodVfxRecipe(
                id = "03_snow",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 2,
                    primaryRgb = 0x94A3B8,
                    secondaryRgb = 0x475569,
                    tertiaryRgb = 0xCBD5E1,
                    peakAlpha = 0.30f,
                    speed = 0.12f,
                    yStartNorm = 0.02f,
                    yEndNorm = 0.58f,
                    topDawnGlowRgb = 0xCBD5E1,
                    topDawnGlowAlpha = 0.22f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FALL_SINE,
                    farCount = 36,
                    farRadiusDp = 1.6f,
                    farAlpha = 0.50f,
                    midCount = 22,
                    midRadiusDp = 3.6f,
                    midAlpha = 0.36f,
                    nearCount = 6,
                    nearMinRadiusDp = 20f,
                    nearMaxRadiusDp = 28f,
                    nearAlpha = 0.16f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xBAE6FD,
                    speedNormPerSec = 0.052f,
                    swayAmpNorm = 0.038f,
                ),
            ),
        )

        // 4. 눈보라 (Blizzard): 50° 급경사 고속 휘몰아치는 사선 입자 + 상단을 스치는 차가운 아이스-화이트 바람결 안개 + 설원 심도 입자
        put(
            MoodEffectTheme.BLIZZARD,
            MoodVfxRecipe(
                id = "04_blizzard",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 3,
                    primaryRgb = 0xF0F9FF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xE0F2FE,
                    peakAlpha = 0.40f,
                    speed = 1.15f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.66f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.RAIN_DIAGONAL,
                    count = 68,
                    angleDeg = 50f,
                    speedNormPerSec = 1.72f,
                    widthDp = 1.15f,
                    minLengthDp = 18f,
                    maxLengthDp = 38f,
                    alphaMin = 0.30f,
                    alphaMax = 0.50f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xBAE6FD,
                    windGustAmp = 0.22f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FALL_SINE,
                    farCount = 16,
                    farRadiusDp = 1.8f,
                    farAlpha = 0.40f,
                    midCount = 8,
                    midRadiusDp = 3.6f,
                    midAlpha = 0.28f,
                    nearCount = 2,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.14f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xE0F2FE,
                    speedNormPerSec = 0.24f,
                    swayAmpNorm = 0.065f,
                ),
            ),
        )

        // 5. 폭풍·번개 (Storm): 빠르게 흐르는 묵직한 암청색 구름 광막 + 5~8초 불규칙 주기 백청색 시트 섬광 + 폭우 사선
        put(
            MoodEffectTheme.STORM,
            MoodVfxRecipe(
                id = "05_storm",
                peakAlpha = 0.52f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 3,
                    primaryRgb = 0x1E3A5F,
                    secondaryRgb = 0x0F172A,
                    tertiaryRgb = 0x334155,
                    peakAlpha = 0.46f,
                    speed = 0.92f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.66f,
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
                    count = 46,
                    angleDeg = 26f,
                    speedNormPerSec = 1.65f,
                    widthDp = 0.95f,
                    minLengthDp = 26f,
                    maxLengthDp = 58f,
                    alphaMin = 0.26f,
                    alphaMax = 0.44f,
                    primaryRgb = 0xCBD5E1,
                    secondaryRgb = 0x93C5FD,
                    tertiaryRgb = 0xE0F2FE,
                    windGustAmp = 0.16f,
                ),
            ),
        )

        // 6. 먹구름 (Thunderclouds): 번개 없이 묵직한 차콜-슬레이트 3중 구름층 횡단 + 앨범 백라이트 깊이감 일렁임 + 고고도 습윤 미스트 입자
        put(
            MoodEffectTheme.THUNDER_CLOUD,
            MoodVfxRecipe(
                id = "06_thunderclouds",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 3,
                    primaryRgb = 0x64748B,
                    secondaryRgb = 0x475569,
                    tertiaryRgb = 0x334155,
                    peakAlpha = 0.46f,
                    speed = 0.22f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.70f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x94A3B8,
                    secondaryRgb = 0x334155,
                    peakAlpha = 0.42f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // album backlight breathing depth
                    speed = 0.42f,
                    radiusFraction = 0.76f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.30f,
                    midCount = 6,
                    midRadiusDp = 3.4f,
                    midAlpha = 0.20f,
                    nearCount = 0,
                    primaryRgb = 0xCBD5E1,
                    secondaryRgb = 0x94A3B8,
                    tertiaryRgb = 0x64748B,
                    speedNormPerSec = 0.024f,
                ),
            ),
        )

        // 7. 새벽 안개 (Morning Mist): 하단·좌우 수평 유입 고운 우유빛 쿨그레이 저층 안개 + 상단 백금 여명 + 부유 미세 안개 입자
        put(
            MoodEffectTheme.MIST_FOG,
            MoodVfxRecipe(
                id = "07_morning_mist",
                peakAlpha = 0.45f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 4,
                    primaryRgb = 0xCBD5E1,
                    secondaryRgb = 0x94A3B8,
                    tertiaryRgb = 0xE2E8F0,
                    peakAlpha = 0.42f,
                    speed = 0.26f,
                    yStartNorm = 0.50f,
                    yEndNorm = 0.98f,
                    topDawnGlowRgb = 0xE2E8F0,
                    topDawnGlowAlpha = 0.34f,
                ),
                secondaryVeil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0xE2E8F0,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0x94A3B8,
                    peakAlpha = 0.34f,
                    speed = 0.22f,
                    yStartNorm = 0.28f,
                    yEndNorm = 0.86f,
                    edgeOnly = true,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 18,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.36f,
                    midCount = 8,
                    midRadiusDp = 4.2f,
                    midAlpha = 0.24f,
                    nearCount = 0,
                    primaryRgb = 0xE2E8F0,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0xF8FAFC,
                    speedNormPerSec = 0.022f,
                ),
            ),
        )

        // 8. 푸른 하늘·구름 (Blue Sky): 맑은 딥 코발트 상단 광원 + 얇은 권운 실크 결 + 상단 대각선 흰 비행운 잔광 + 청명 대기 입자
        put(
            MoodEffectTheme.CLOUD_SKY,
            MoodVfxRecipe(
                id = "08_blue_sky",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 3,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0x93C5FD,
                    peakAlpha = 0.42f,
                    speed = 0.16f,
                    yStartNorm = 0.03f,
                    yEndNorm = 0.64f,
                    topDawnGlowRgb = 0x2563EB,
                    topDawnGlowAlpha = 0.46f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.CONTRAIL_SLOW,
                    count = 1,
                    widthDp = 1.05f,
                    alphaMin = 0.34f,
                    alphaMax = 0.48f,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xBAE6FD,
                    yMinNorm = 0.03f,
                    yMaxNorm = 0.14f,
                    periodMaxSec = 24f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.32f,
                    midCount = 6,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.20f,
                    nearCount = 0,
                    primaryRgb = 0xF0F9FF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xFFFFFF,
                    speedNormPerSec = 0.028f,
                ),
            ),
        )

        // 9. 파스텔 구름 (Pastel Clouds): 옵시디언 바닥 유지 + 로즈·라벤더·피치 파스텔 실크 대기광 + 소프트 보케 구름 광막
        put(
            MoodEffectTheme.PASTEL_CLOUDS,
            MoodVfxRecipe(
                id = "09_pastel_clouds",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.PRISM_LIGHT_LEAK,
                    layerCount = 4,
                    primaryRgb = 0xF9A8D4, // Rose silk
                    secondaryRgb = 0xC4B5FD, // Lavender mist
                    tertiaryRgb = 0xFDBA74, // Warm peach
                    peakAlpha = 0.34f,
                    speed = 0.14f,
                    yStartNorm = 0.03f,
                    yEndNorm = 0.64f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.PASTEL_BOKEH_CLOUD,
                    farCount = 20,
                    farRadiusDp = 2.0f,
                    farAlpha = 0.44f,
                    midCount = 0,
                    nearCount = 12,
                    nearMinRadiusDp = 44f,
                    nearMaxRadiusDp = 82f,
                    nearAlpha = 0.38f,
                    primaryRgb = 0xF9A8D4, // Rose
                    secondaryRgb = 0xC4B5FD, // Lavender
                    tertiaryRgb = 0xFDBA74, // Peach
                    speedNormPerSec = 0.020f,
                    yMinNorm = 0.03f,
                    yMaxNorm = 0.64f,
                ),
            ),
        )

        // =====================================================================
        // [계절 · 꽃 · 자연 (10~21)]
        // =====================================================================

        // 10. 봄 (Spring): 웜 아이보리·연두빛 미세 꽃가루 산들바람 부유 + 좌상단 따뜻한 햇살 광원 + 맑은 봄 공기 광막
        put(
            MoodEffectTheme.SPRING,
            MoodVfxRecipe(
                id = "10_spring",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0xFEF9C3,
                    secondaryRgb = 0xBBF7D0,
                    tertiaryRgb = 0xFDE68A,
                    peakAlpha = 0.26f,
                    speed = 0.18f,
                    yStartNorm = 0.08f,
                    yEndNorm = 0.70f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xBBF7D0,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.14f,
                    anchorYNorm = 0.10f,
                    speed = 0.38f,
                    radiusFraction = 0.68f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 30,
                    farRadiusDp = 1.45f,
                    farAlpha = 0.46f,
                    midCount = 16,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.36f,
                    nearCount = 3,
                    nearMinRadiusDp = 16f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.16f,
                    primaryRgb = 0xFEF9C3, // Warm ivory
                    secondaryRgb = 0xBBF7D0, // Pale spring green
                    tertiaryRgb = 0xFDE68A,
                    speedNormPerSec = 0.055f,
                    swayAmpNorm = 0.025f,
                ),
            ),
        )

        // 11. 여름 (Summer): 청량한 아쿠아-시안·화이트 상단 광원 + 여름 아지랑이(Shimmer) + 아나모픽 렌즈 플레어 + 청량 입자
        put(
            MoodEffectTheme.SUMMER,
            MoodVfxRecipe(
                id = "11_summer",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x67E8F9,
                    secondaryRgb = 0xF0FDFA,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.08f,
                    speed = 0.45f,
                    radiusFraction = 0.74f,
                ),
                secondaryFlare = FlareHaloLayerConfig(
                    mode = FlareMode.ANAMORPHIC_FLARE,
                    primaryRgb = 0xA5F3FC,
                    secondaryRgb = 0xFFFFFF,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.68f,
                    anchorYNorm = 0.18f,
                    speed = 0.35f,
                    radiusFraction = 0.50f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HEAT_SHIMMER,
                    layerCount = 5,
                    primaryRgb = 0x67E8F9,
                    secondaryRgb = 0xE0F2FE,
                    tertiaryRgb = 0xFFFFFF,
                    peakAlpha = 0.36f,
                    speed = 0.48f,
                    yStartNorm = 0.24f,
                    yEndNorm = 0.76f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT,
                    farCount = 18,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.40f,
                    midCount = 8,
                    midRadiusDp = 3.4f,
                    midAlpha = 0.28f,
                    nearCount = 2,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.14f,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0x67E8F9,
                    tertiaryRgb = 0xFEF9C3,
                    speedNormPerSec = 0.036f,
                ),
            ),
        )

        // 12. 가을 (Autumn): 깊은 앰버·버닝 오렌지·브론즈 추상 곡면 낙엽 3D 낙하 + 석양빛 림 글로우 + 황금빛 가을 먼지
        put(
            MoodEffectTheme.AUTUMN,
            MoodVfxRecipe(
                id = "12_autumn",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xEA580C,
                    secondaryRgb = 0xF59E0B,
                    peakAlpha = 0.42f,
                    anchorXNorm = 0.78f,
                    anchorYNorm = 0.24f,
                    speed = 0.32f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.34f,
                    midCount = 6,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xFDE68A,
                    secondaryRgb = 0xF59E0B,
                    tertiaryRgb = 0xFB923C,
                    speedNormPerSec = 0.034f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.AUTUMN_CURVED_LEAF,
                    count = 20,
                    foregroundOutOfFocusCount = 2,
                    minSizeDp = 7.5f,
                    maxSizeDp = 15.0f,
                    foregroundSizeDp = 26f,
                    alphaMin = 0.30f,
                    alphaMax = 0.46f,
                    foregroundAlpha = 0.18f,
                    primaryRgb = 0xD97706, // Deep Amber
                    secondaryRgb = 0xEA580C, // Burning Orange
                    tertiaryRgb = 0x92400E, // Bronze
                    fallSpeedNorm = 0.064f,
                    driftXNorm = 0.044f,
                    flipSpeedMul = 0.85f,
                ),
            ),
        )

        // 13. 겨울 (Winter): 네 모서리 끝단 차가운 크리스탈 서리(Frost Edge) + 입김 기류(Breath Mist) + 차가운 빙정 미세 입자
        put(
            MoodEffectTheme.WINTER,
            MoodVfxRecipe(
                id = "13_winter",
                peakAlpha = 0.46f,
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.FROST_EDGE_CORNERS,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0x7DD3FC,
                    peakAlpha = 0.46f,
                    speed = 0.55f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 3,
                    primaryRgb = 0xF0F9FF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xE2E8F0,
                    peakAlpha = 0.34f,
                    speed = 0.32f,
                    yStartNorm = 0.36f,
                    yEndNorm = 0.84f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT,
                    farCount = 20,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.40f,
                    midCount = 8,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.26f,
                    nearCount = 0,
                    primaryRgb = 0xF0F9FF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xE2E8F0,
                    speedNormPerSec = 0.040f,
                    swayAmpNorm = 0.028f,
                ),
            ),
        )

        // 14. 벚꽃 (Cherry Blossom): 연분홍 햇살 광원 + 반투명 연분홍-백색(#FFE4EC) 곡선 꽃잎 3D 대각선 활강 + 꽃잎 잔광 보케
        put(
            MoodEffectTheme.CHERRY_BLOSSOM,
            MoodVfxRecipe(
                id = "14_cherry_blossom",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFFE4EC,
                    secondaryRgb = 0xF9A8D4,
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.18f,
                    anchorYNorm = 0.12f,
                    speed = 0.30f,
                    radiusFraction = 0.68f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.SAKURA_PETAL,
                    count = 24,
                    foregroundOutOfFocusCount = 2,
                    minSizeDp = 6.5f,
                    maxSizeDp = 13.0f,
                    foregroundSizeDp = 28f,
                    alphaMin = 0.28f,
                    alphaMax = 0.46f,
                    foregroundAlpha = 0.18f,
                    primaryRgb = 0xFFE4EC,
                    secondaryRgb = 0xFBCFE8,
                    tertiaryRgb = 0xFFF1F5,
                    fallSpeedNorm = 0.072f,
                    driftXNorm = 0.058f,
                    flipSpeedMul = 1.15f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.6f,
                    farAlpha = 0.36f,
                    midCount = 6,
                    midRadiusDp = 3.8f,
                    midAlpha = 0.24f,
                    nearCount = 0,
                    primaryRgb = 0xFFE4EC,
                    secondaryRgb = 0xF9A8D4,
                    tertiaryRgb = 0xFFFFFF,
                    speedNormPerSec = 0.042f,
                ),
            ),
        )

        // 15. 장미·유혹 (Crimson Rose): 벨벳 버건디-루비 백라이트 + 무겁고 느리게 떨어지는 딥 크림슨 꽃잎(루비 림라이트) + 루비 미세 먼지
        put(
            MoodEffectTheme.ROSE,
            MoodVfxRecipe(
                id = "15_crimson_rose",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x9F1239, // Velvet Burgundy-Ruby
                    secondaryRgb = 0x881337,
                    peakAlpha = 0.46f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // behind album art
                    speed = 0.30f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 14,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.30f,
                    midCount = 6,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xFDA4AF,
                    secondaryRgb = 0xE11D48,
                    tertiaryRgb = 0xFECDD3,
                    speedNormPerSec = 0.020f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.CRIMSON_PETAL,
                    count = 16,
                    foregroundOutOfFocusCount = 2,
                    minSizeDp = 8.5f,
                    maxSizeDp = 15.5f,
                    foregroundSizeDp = 28f,
                    alphaMin = 0.30f,
                    alphaMax = 0.46f,
                    foregroundAlpha = 0.20f,
                    primaryRgb = 0x9F1239,
                    secondaryRgb = 0xBE123C,
                    tertiaryRgb = 0x881337,
                    rimLightRgb = 0xFDA4AF, // Delicate ruby edge rim-light
                    rimLightAlpha = 0.40f,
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
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.GOD_RAYS_DIAGONAL,
                    primaryRgb = 0xFDE047,
                    secondaryRgb = 0xF59E0B,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.68f,
                    anchorYNorm = 0.04f,
                    rayCount = 5,
                    angleDeg = 22f,
                    speed = 0.32f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.VIBRATE_CLUSTER,
                    farCount = 24,
                    farRadiusDp = 2.0f,
                    farAlpha = 0.48f,
                    midCount = 16,
                    midRadiusDp = 6.5f,
                    midAlpha = 0.38f,
                    nearCount = 6,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 28f,
                    nearAlpha = 0.20f,
                    primaryRgb = 0xF59E0B, // Honey gold
                    secondaryRgb = 0xFDE047, // Sunlight yellow
                    tertiaryRgb = 0xFEF3C7,
                    swayAmpNorm = 0.014f,
                    yMinNorm = 0.06f,
                    yMaxNorm = 0.88f,
                ),
            ),
        )

        // 17. 민들레 홀씨 (Dandelion): 따뜻한 들판 햇살 광원 + 극세사 솜털 후광을 두른 순백 홀씨 입자 13개 우상단 활공 + 원경 꽃가루
        put(
            MoodEffectTheme.DANDELION,
            MoodVfxRecipe(
                id = "17_dandelion",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFEF9C3, // Sunlit meadow ivory
                    secondaryRgb = 0xFDE68A, // Warm afternoon gold
                    peakAlpha = 0.36f,
                    anchorXNorm = 0.16f,
                    anchorYNorm = 0.16f,
                    speed = 0.26f,
                    radiusFraction = 0.68f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DANDELION_HALO_SEED,
                    farCount = 0,
                    farAlpha = 0.48f,
                    midCount = 13, // Strictly 10~15 gossamer seeds
                    midRadiusDp = 7.8f,
                    midAlpha = 0.40f,
                    nearCount = 0,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xFEFCE8,
                    tertiaryRgb = 0xFDE68A,
                    speedNormPerSec = 0.048f,
                ),
                secondaryBokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 22,
                    farRadiusDp = 1.35f,
                    farAlpha = 0.34f,
                    midCount = 6,
                    midRadiusDp = 2.8f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xFEFCE8,
                    secondaryRgb = 0xFDE68A,
                    tertiaryRgb = 0xFFFFFF,
                    speedNormPerSec = 0.036f,
                ),
            ),
        )

        // 18. 등나무 꽃비 (Wisteria): 최상단 연보라·라벤더 수직 빛 커튼(Vertical Drapes) + 끝에서 흩날리는 미세 보라 꽃잎
        put(
            MoodEffectTheme.WISTERIA,
            MoodVfxRecipe(
                id = "18_wisteria",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.VERTICAL_DRAPES,
                    layerCount = 9,
                    primaryRgb = 0xC084FC,
                    secondaryRgb = 0xE9D5FF,
                    tertiaryRgb = 0xA855F7,
                    peakAlpha = 0.44f,
                    speed = 0.72f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.60f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.WISTERIA_PETAL,
                    count = 24,
                    foregroundOutOfFocusCount = 1,
                    minSizeDp = 4.5f,
                    maxSizeDp = 9.0f,
                    foregroundSizeDp = 20f,
                    alphaMin = 0.28f,
                    alphaMax = 0.46f,
                    foregroundAlpha = 0.16f,
                    primaryRgb = 0xE9D5FF,
                    secondaryRgb = 0xC084FC,
                    tertiaryRgb = 0xD8B4FE,
                    fallSpeedNorm = 0.068f,
                    driftXNorm = 0.028f,
                    flipSpeedMul = 1.25f,
                ),
            ),
        )

        // 19. 숲·자연 (Forest): 깊은 포레스트 그린 암영 사이로 비스듬히 쏟아지는 대각선 햇살 기둥(God Rays / 코모레비) + 숲 먼지
        put(
            MoodEffectTheme.FOREST,
            MoodVfxRecipe(
                id = "19_forest",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 2,
                    primaryRgb = 0x065F46,
                    secondaryRgb = 0x047857,
                    tertiaryRgb = 0x14532D,
                    peakAlpha = 0.38f,
                    speed = 0.14f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.38f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.GOD_RAYS_DIAGONAL,
                    primaryRgb = 0xFEF9C3,
                    secondaryRgb = 0x86EFAC,
                    peakAlpha = 0.46f,
                    anchorXNorm = 0.24f,
                    anchorYNorm = 0.02f,
                    rayCount = 5,
                    angleDeg = -28f,
                    speed = 0.26f,
                    radiusFraction = 0.80f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 22,
                    farRadiusDp = 1.45f,
                    farAlpha = 0.42f,
                    midCount = 8,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.26f,
                    nearCount = 0,
                    primaryRgb = 0xD9F99D,
                    secondaryRgb = 0xFEF9C3,
                    tertiaryRgb = 0x86EFAC,
                    speedNormPerSec = 0.026f,
                ),
            ),
        )

        // 20. 대나무 숲 (Bamboo Grove): 좌우 가장자리 아웃포커싱 수직 대나무 실루엣 기둥 + 에메랄드-실버 댓잎 사선 낙하 + 청량한 숲바람 입자
        put(
            MoodEffectTheme.BAMBOO_WIND,
            MoodVfxRecipe(
                id = "20_bamboo_grove",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.BAMBOO_EDGE_SILHOUETTE,
                    layerCount = 6,
                    primaryRgb = 0x059669,
                    secondaryRgb = 0x10B981,
                    tertiaryRgb = 0x047857,
                    peakAlpha = 0.38f,
                    speed = 0.48f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.32f,
                    midCount = 6,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xD1FAE5,
                    secondaryRgb = 0x6EE7B7,
                    tertiaryRgb = 0xA7F3D0,
                    speedNormPerSec = 0.036f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.BAMBOO_BLADE,
                    count = 20,
                    foregroundOutOfFocusCount = 2,
                    minSizeDp = 8.5f,
                    maxSizeDp = 16.0f,
                    foregroundSizeDp = 28f,
                    alphaMin = 0.30f,
                    alphaMax = 0.46f,
                    foregroundAlpha = 0.17f,
                    primaryRgb = 0x6EE7B7,
                    secondaryRgb = 0x34D399,
                    tertiaryRgb = 0xD1FAE5, // Emerald-silver highlight
                    fallSpeedNorm = 0.088f,
                    driftXNorm = 0.072f, // Crisp diagonal glide
                    flipSpeedMul = 0.95f,
                ),
            ),
        )

        // 21. 사막·모래바람 (Desert Wind): 테라코타 태양광 + 웜 샌드·골드 초미세 모래 고속 수평 기류 + 하단 아지랑이 일렁임
        put(
            MoodEffectTheme.DESERT,
            MoodVfxRecipe(
                id = "21_desert_wind",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xF59E0B,
                    secondaryRgb = 0xB45309,
                    peakAlpha = 0.36f,
                    anchorXNorm = 0.80f,
                    anchorYNorm = 0.16f,
                    speed = 0.28f,
                    radiusFraction = 0.72f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.SAND_GUST,
                    count = 72,
                    speedNormPerSec = 0.88f,
                    widthDp = 0.95f,
                    minLengthDp = 18f,
                    maxLengthDp = 46f,
                    alphaMin = 0.28f,
                    alphaMax = 0.48f,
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
                    peakAlpha = 0.38f,
                    speed = 0.62f,
                    yStartNorm = 0.60f,
                    yEndNorm = 0.96f,
                ),
            ),
        )

        // =====================================================================
        // [바다 · 물결 (22~26)]
        // =====================================================================

        // 22. 바다 (Ocean): 깊은 코발트·틸 웅장한 파도 실크 광막(7초 밀물·썰물) + 수평선 광원 + 부유 해무 물보라
        put(
            MoodEffectTheme.OCEAN,
            MoodVfxRecipe(
                id = "22_ocean",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x38BDF8,
                    secondaryRgb = 0x0D9488,
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.56f,
                    speed = 0.24f,
                    radiusFraction = 0.74f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.OCEAN_SILK_VEIL,
                    layerCount = 4,
                    primaryRgb = 0x1D4ED8, // Deep Cobalt
                    secondaryRgb = 0x0D9488, // Deep Teal
                    tertiaryRgb = 0x38BDF8,
                    peakAlpha = 0.46f,
                    speed = 0.42f,
                    cycleSec = 7.0f, // 6~8s majestic tide breathing
                    yStartNorm = 0.48f,
                    yEndNorm = 0.94f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT,
                    farCount = 16,
                    farRadiusDp = 1.45f,
                    farAlpha = 0.36f,
                    midCount = 6,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.24f,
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

        // 23. 호수·물결 (Lake Ripple): 고요한 달빛 호수 반사광 + 어두운 수면 은빛 동심원 파문(2중 코로나) + 수면 미세 물빛 반짝임
        put(
            MoodEffectTheme.WATER_RIPPLE,
            MoodVfxRecipe(
                id = "23_lake_ripple",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xCBD5E1, // Quiet moonlit lake sheen
                    secondaryRgb = 0x1E293B,
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.62f,
                    speed = 0.22f,
                    radiusFraction = 0.72f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CONCENTRIC_RIPPLES,
                    layerCount = 6,
                    primaryRgb = 0xE2E8F0, // Silver ripple
                    secondaryRgb = 0x94A3B8,
                    tertiaryRgb = 0xBAE6FD,
                    peakAlpha = 0.46f,
                    cycleSec = 4.6f,
                    yStartNorm = 0.20f,
                    yEndNorm = 0.92f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xF1F5F9,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0x94A3B8,
                    yMinNorm = 0.42f,
                    yMaxNorm = 0.92f,
                    twinkleMinAlpha = 0.12f,
                    twinkleMaxAlpha = 0.44f,
                    microDensityCount = 34,
                ),
            ),
        )

        // 24. 심해·아쿠아리움 (Deep Sea): 해파리 그림 금지! 최상단 수직 투과 수중 빛 굴절(Caustics) + 상승 기포 + 딥 시안 발광 플랑크톤
        put(
            MoodEffectTheme.UNDERWATER,
            MoodVfxRecipe(
                id = "24_deep_sea",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.UNDERWATER_CAUSTICS,
                    layerCount = 4,
                    primaryRgb = 0x38BDF8,
                    secondaryRgb = 0x06B6D4,
                    tertiaryRgb = 0xBAE6FD,
                    peakAlpha = 0.46f,
                    speed = 0.52f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.80f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.BIOLUMINESCENT_PLANKTON,
                    farCount = 28,
                    farRadiusDp = 1.45f,
                    farAlpha = 0.48f,
                    midCount = 18,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.38f,
                    nearCount = 0,
                    primaryRgb = 0x22D3EE, // Deep cyan bioluminescent plankton
                    secondaryRgb = 0xBAE6FD, // Transparent micro-bubbles
                    tertiaryRgb = 0x0EA5E9,
                    speedNormPerSec = 0.068f,
                ),
            ),
        )

        // 25. 윤슬·물빛 (Sun Glint): 청록 물결 실크 광막 + 수평선 따라 다이아몬드처럼 반짝이는 윤슬 군집 + 바닷바람 반짝임 입자
        put(
            MoodEffectTheme.SUN_GLINT,
            MoodVfxRecipe(
                id = "25_sun_glint",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.OCEAN_SILK_VEIL,
                    layerCount = 3,
                    primaryRgb = 0x0EA5E9, // Sunlit turquoise water
                    secondaryRgb = 0x06B6D4,
                    tertiaryRgb = 0xBAE6FD,
                    peakAlpha = 0.34f,
                    speed = 0.36f,
                    cycleSec = 6.2f,
                    yStartNorm = 0.50f,
                    yEndNorm = 0.94f,
                ),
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
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.34f,
                    midCount = 6,
                    midRadiusDp = 2.8f,
                    midAlpha = 0.24f,
                    nearCount = 0,
                    primaryRgb = 0xFEF9C3,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xFFFFFF,
                    speedNormPerSec = 0.028f,
                ),
            ),
        )

        // 26. 달빛 밤바다 (Midnight Sea): 미드나잇 네이비 파도 + 상단~하단 은백색 달빛 물기둥(Moon-Path) + 밤바다 상단 별빛
        put(
            MoodEffectTheme.MIDNIGHT_OCEAN,
            MoodVfxRecipe(
                id = "26_midnight_sea",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.OCEAN_SILK_VEIL,
                    layerCount = 3,
                    primaryRgb = 0x1E3A8A, // Midnight Navy
                    secondaryRgb = 0x172554,
                    tertiaryRgb = 0x3B82F6,
                    peakAlpha = 0.38f,
                    speed = 0.32f,
                    cycleSec = 7.5f,
                    yStartNorm = 0.56f,
                    yEndNorm = 0.95f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.MOON_PATH_COLUMN,
                    primaryRgb = 0xF1F5F9, // Silver-white moon-path
                    secondaryRgb = 0x94A3B8,
                    peakAlpha = 0.48f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.14f, // Stretches from upper-center down to bottom
                    speed = 0.65f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0x93C5FD,
                    yMinNorm = 0.02f,
                    yMaxNorm = 0.38f,
                    twinkleMinAlpha = 0.12f,
                    twinkleMaxAlpha = 0.46f,
                    microDensityCount = 38,
                ),
            ),
        )

        // =====================================================================
        // [밤하늘 · 우주 전반 (27~30)]
        // =====================================================================

        // 27. 밤하늘 (Night Sky): 깊은 밤하늘 광막 + 상단 절반 1~2px 핀포인트 별빛 명멸 + 6~9초마다 상단 극세사 은빛 유성 1줄기
        put(
            MoodEffectTheme.NIGHT_SKY,
            MoodVfxRecipe(
                id = "27_night_sky",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 2,
                    primaryRgb = 0x1E293B,
                    secondaryRgb = 0x312E81,
                    tertiaryRgb = 0x0F172A,
                    peakAlpha = 0.28f,
                    speed = 0.10f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.56f,
                    topDawnGlowRgb = 0x312E81,
                    topDawnGlowAlpha = 0.24f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xC7D2FE,
                    tertiaryRgb = 0xBAE6FD,
                    yMinNorm = 0.02f,
                    yMaxNorm = 0.52f, // Strictly upper half starfield
                    twinkleMinAlpha = 0.16f,
                    twinkleMaxAlpha = 0.66f,
                    microDensityCount = 88,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.METEOR_PERIODIC,
                    count = 1,
                    widthDp = 1.05f,
                    minLengthDp = 44f,
                    maxLengthDp = 84f,
                    alphaMin = 0.34f,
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

        // 28. 오로라 (Aurora): 화면 상단 에메랄드·시안·바이올렛 수직 커튼 결 볼류메트릭 극광 + 극지방 별빛
        put(
            MoodEffectTheme.AURORA,
            MoodVfxRecipe(
                id = "28_aurora",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.AURORA_CURTAIN,
                    layerCount = 4,
                    primaryRgb = 0x34D399, // Emerald
                    secondaryRgb = 0x22D3EE, // Cyan
                    tertiaryRgb = 0xA78BFA, // Violet
                    peakAlpha = 0.52f,
                    speed = 0.42f,
                    yStartNorm = 0.02f,
                    yEndNorm = 0.66f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xE0F2FE,
                    secondaryRgb = 0xA7F3D0,
                    tertiaryRgb = 0xDDD6FE,
                    yMinNorm = 0.02f,
                    yMaxNorm = 0.72f,
                    twinkleMinAlpha = 0.16f,
                    twinkleMaxAlpha = 0.50f,
                    microDensityCount = 52,
                ),
            ),
        )

        // 29. 우주·성운 (Cosmos): 딥 인디고·퍼플 성운 구름 + 앨범 아트 중심 아주 느리게 공전하는 극세사 기하학 궤도 호 + 무중력 별빛
        put(
            MoodEffectTheme.SPACE,
            MoodVfxRecipe(
                id = "29_cosmos",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 3,
                    primaryRgb = 0x312E81, // Deep Indigo
                    secondaryRgb = 0x6D28D9, // Deep Purple
                    tertiaryRgb = 0x4C1D95,
                    peakAlpha = 0.44f,
                    speed = 0.14f,
                    yStartNorm = 0.03f,
                    yEndNorm = 0.74f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.ORBITAL_ARC,
                    primaryRgb = 0xE2E8F0,
                    secondaryRgb = 0xA78BFA,
                    peakAlpha = 0.50f,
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
                    twinkleMinAlpha = 0.16f,
                    twinkleMaxAlpha = 0.58f,
                    microDensityCount = 74,
                ),
            ),
        )

        // 30. 은하수·성단 (Stardust): 딥 바이올렛 은하 성운 광막 + 은빛 중심 광원 + 좌하단->우상단 대각선 고밀도 은빛 별먼지 띠
        put(
            MoodEffectTheme.COSMIC_DUST,
            MoodVfxRecipe(
                id = "30_stardust",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.CLOUD_STRATA,
                    layerCount = 2,
                    primaryRgb = 0x312E81, // Galactic dust lane indigo
                    secondaryRgb = 0x4C1D95, // Deep violet haze
                    tertiaryRgb = 0x6366F1,
                    peakAlpha = 0.32f,
                    speed = 0.12f,
                    yStartNorm = 0.12f,
                    yEndNorm = 0.86f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xC4B5FD,
                    secondaryRgb = 0x312E81,
                    peakAlpha = 0.30f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.44f,
                    speed = 0.22f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.MILKY_WAY_BAND,
                    farAlpha = 0.50f,
                    nearAlpha = 0.18f,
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

        // 31. 유성우 (Meteor Shower): 밤하늘 대기 광막 + 핀포인트 별밭 + 1.5~3초마다 3줄기씩 쏟아지는 긴 빛꼬리 유성군
        put(
            MoodEffectTheme.METEOR_SHOWER,
            MoodVfxRecipe(
                id = "31_meteor_shower",
                peakAlpha = 0.52f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0x1E3A8A,
                    secondaryRgb = 0x312E81,
                    tertiaryRgb = 0x60A5FA,
                    peakAlpha = 0.26f,
                    speed = 0.18f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.52f,
                ),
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

        // 32. 달빛·만월 (Moonlight): 앨범 아트 뒤편 쿨 실버-화이트 원형 월광 헤일로 + 얇은 밤구름 결 + 은빛 달밤 별빛
        put(
            MoodEffectTheme.MOONLIGHT,
            MoodVfxRecipe(
                id = "32_moonlight",
                peakAlpha = 0.48f,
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
                    peakAlpha = 0.38f,
                    speed = 0.14f,
                    yStartNorm = 0.04f,
                    yEndNorm = 0.64f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.TWINKLE_PINPOINT,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0xE2E8F0,
                    yMinNorm = 0.02f,
                    yMaxNorm = 0.54f,
                    twinkleMinAlpha = 0.12f,
                    twinkleMaxAlpha = 0.42f,
                    microDensityCount = 36,
                ),
            ),
        )

        // 33. 붉은 달·다크 (Blood Moon): 칠흑 바탕 위 앨범 뒤편 개기월식 크림슨-블러드 링 헤일로 + 짙은 가장자리 비네팅 + 붉은 잔광 입자
        put(
            MoodEffectTheme.BLOOD_MOON,
            MoodVfxRecipe(
                id = "33_blood_moon",
                peakAlpha = 0.52f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.EDGE_VIGNETTE,
                    layerCount = 2,
                    primaryRgb = 0x050507,
                    secondaryRgb = 0x7F1D1D,
                    tertiaryRgb = 0x450A0A,
                    peakAlpha = 0.48f,
                    speed = 0.22f,
                    yStartNorm = 0.0f,
                    yEndNorm = 1.0f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.LUNAR_RING_HALO,
                    primaryRgb = 0xEF4444,
                    secondaryRgb = 0x991B1B,
                    peakAlpha = 0.52f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // Total eclipse ring framing outside album art
                    rayCount = 2, // Eclipse dark umbra + burning crimson corona ring
                    speed = 0.34f,
                    radiusFraction = 0.51f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT,
                    farCount = 16,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.34f,
                    midCount = 6,
                    midRadiusDp = 2.8f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xF87171,
                    secondaryRgb = 0xDC2626,
                    tertiaryRgb = 0xFCA5A5,
                    speedNormPerSec = 0.026f,
                ),
            ),
        )

        // 34. 새벽·여명 (Dawn): 하단 딥 네이비 -> 상단 수평선 코랄-피치 & 페일 블루 교차 일출 직전 대기 광원 + 새벽 이슬 입자
        put(
            MoodEffectTheme.DAWN,
            MoodVfxRecipe(
                id = "34_dawn",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HORIZON_GRADIENT,
                    layerCount = 3,
                    primaryRgb = 0x93C5FD, // Pale blue upper sky
                    secondaryRgb = 0xFDBA74, // Calm coral-peach pre-dawn horizon
                    tertiaryRgb = 0x1E3A8A, // Deep navy lower depth
                    peakAlpha = 0.46f,
                    speed = 0.22f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.96f,
                    topDawnGlowRgb = 0xFED7AA,
                    topDawnGlowAlpha = 0.42f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFDBA74,
                    secondaryRgb = 0x93C5FD,
                    peakAlpha = 0.38f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.54f,
                    speed = 0.20f,
                    radiusFraction = 0.74f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.32f,
                    midCount = 6,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xFED7AA,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xFFFFFF,
                    speedNormPerSec = 0.020f,
                ),
            ),
        )

        // 35. 골든아워 (Golden Hour): 좌상단 창가 대각선 호박빛 햇살 기둥 + 빛줄기 내부에서만 반짝이는 황금 먼지 입자
        put(
            MoodEffectTheme.GOLDEN_HOUR,
            MoodVfxRecipe(
                id = "35_golden_hour",
                peakAlpha = 0.50f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.GOD_RAYS_DIAGONAL,
                    primaryRgb = 0xFDE68A,
                    secondaryRgb = 0xF59E0B,
                    peakAlpha = 0.50f,
                    anchorXNorm = 0.10f, // Top-left window source
                    anchorYNorm = 0.06f,
                    rayCount = 5,
                    angleDeg = -34f, // Diagonal beam pouring down-right
                    speed = 0.24f,
                    radiusFraction = 0.88f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.BEAM_DUST, // Golden motes strictly inside top-left shaft
                    farCount = 38,
                    farRadiusDp = 1.6f,
                    farAlpha = 0.48f,
                    midCount = 16,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.36f,
                    nearCount = 4,
                    nearMinRadiusDp = 16f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.16f,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFBBF24,
                    tertiaryRgb = 0xF59E0B,
                    speedNormPerSec = 0.024f,
                ),
            ),
        )

        // 36. 노을 (Sunset): 상단 딥 바이올렛 -> 중단 버닝 오렌지·마젠타 황혼 수평선 그라데이션 + 노을 백라이트 + 황혼 먼지
        put(
            MoodEffectTheme.SUNSET,
            MoodVfxRecipe(
                id = "36_sunset",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HORIZON_GRADIENT,
                    layerCount = 3,
                    primaryRgb = 0x5B21B6, // Deep twilight violet upper
                    secondaryRgb = 0xF97316, // Burning sunset orange mid
                    tertiaryRgb = 0xDB2777, // Rich magenta lower-mid glow
                    peakAlpha = 0.50f,
                    speed = 0.26f,
                    yStartNorm = 0.0f,
                    yEndNorm = 0.94f,
                    topDawnGlowRgb = 0xFB923C,
                    topDawnGlowAlpha = 0.44f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFB923C,
                    secondaryRgb = 0xEC4899,
                    peakAlpha = 0.42f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.56f,
                    speed = 0.26f,
                    radiusFraction = 0.76f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.45f,
                    farAlpha = 0.32f,
                    midCount = 6,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xFDBA74,
                    secondaryRgb = 0xF472B6,
                    tertiaryRgb = 0xFEF08A,
                    speedNormPerSec = 0.024f,
                ),
            ),
        )

        // =====================================================================
        // [불빛 · 에너지 · 빛/광학 (37~45)]
        // =====================================================================

        // 37. 불꽃 (Flame): 하단 가장자리 딥 앰버·버밀리온 열기 광막 + 하단 열기 백라이트 + 주황빛 불씨(Embers) 상승 소멸
        put(
            MoodEffectTheme.FIRE,
            MoodVfxRecipe(
                id = "37_flame",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HEAT_SHIMMER,
                    layerCount = 4,
                    primaryRgb = 0xEA580C, // Deep amber heat haze
                    secondaryRgb = 0xDC2626, // Vermilion glow
                    tertiaryRgb = 0xF59E0B,
                    peakAlpha = 0.42f,
                    speed = 0.85f,
                    yStartNorm = 0.60f,
                    yEndNorm = 1.0f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xEA580C,
                    secondaryRgb = 0xDC2626,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.94f, // Bottom heat rim glow
                    speed = 1.45f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISING_EMBERS,
                    farCount = 36,
                    farRadiusDp = 1.55f,
                    farAlpha = 0.50f,
                    midCount = 16,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.38f,
                    nearCount = 4,
                    nearMinRadiusDp = 16f,
                    nearMaxRadiusDp = 24f,
                    nearAlpha = 0.16f,
                    primaryRgb = 0xFB923C,
                    secondaryRgb = 0xF97316,
                    tertiaryRgb = 0xFEF08A,
                    speedNormPerSec = 0.14f,
                    swayAmpNorm = 0.048f,
                ),
            ),
        )

        // 38. 불꽃 스파크 (Electric Sparks): 앨범 뒤·가장자리 고속 백금·일렉트릭 골드 스파크 & 2중 코로나 소멸 궤적
        put(
            MoodEffectTheme.FIRE_SPARKS,
            MoodVfxRecipe(
                id = "38_electric_sparks",
                peakAlpha = 0.52f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFACC15,
                    secondaryRgb = 0xFB923C,
                    peakAlpha = 0.42f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f,
                    speed = 1.80f,
                    radiusFraction = 0.72f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.ELECTRIC_SPARKS,
                    count = 42,
                    speedNormPerSec = 1.35f,
                    widthDp = 1.2f,
                    minLengthDp = 18f,
                    maxLengthDp = 44f,
                    alphaMin = 0.36f,
                    alphaMax = 0.52f,
                    primaryRgb = 0xF8FAFC, // Platinum white spark core
                    secondaryRgb = 0xFACC15, // Electric gold
                    tertiaryRgb = 0xFB923C, // Hot amber trail
                ),
            ),
        )

        // 39. 불꽃놀이 (Fireworks): 샴페인 밤하늘 여운 광원 + 샴페인 골드·실버-화이트 버들불꽃(Willow) + 천천히 낙하하는 금빛 잔불
        put(
            MoodEffectTheme.FIREWORKS,
            MoodVfxRecipe(
                id = "39_willow_fireworks",
                peakAlpha = 0.52f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFDE68A,
                    secondaryRgb = 0x312E81,
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.28f,
                    speed = 0.42f,
                    radiusFraction = 0.70f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.WILLOW_FIREWORKS,
                    farCount = 32,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.52f,
                    midCount = 14,
                    midRadiusDp = 2.7f,
                    midAlpha = 0.38f,
                    primaryRgb = 0xFDE68A, // Champagne gold
                    secondaryRgb = 0xF8FAFC, // Silver-white
                    tertiaryRgb = 0xFEF3C7, // Warm champagne pearl
                    yMinNorm = 0.04f,
                    yMaxNorm = 0.68f,
                ),
                secondaryBokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FALL_SINE,
                    farCount = 18,
                    farRadiusDp = 1.35f,
                    farAlpha = 0.34f,
                    midCount = 6,
                    midRadiusDp = 2.4f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xFDE68A,
                    secondaryRgb = 0xF59E0B,
                    tertiaryRgb = 0xFEF3C7,
                    speedNormPerSec = 0.032f,
                    swayAmpNorm = 0.022f,
                ),
            ),
        )

        // 40. 반딧불 (Fireflies): 깊은 숲 에메랄드 밤안개 + 연황록·골드빛 소프트 점광원 15개 유영 & 호흡 점멸 + 원경 숲속 미세 꽃가루
        put(
            MoodEffectTheme.FIREFLY,
            MoodVfxRecipe(
                id = "40_fireflies",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0x065F46, // Deep woodland twilight mist
                    secondaryRgb = 0x064E3B,
                    tertiaryRgb = 0x365314,
                    peakAlpha = 0.32f,
                    speed = 0.16f,
                    yStartNorm = 0.50f,
                    yEndNorm = 0.96f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FIREFLY_WANDER,
                    farCount = 0,
                    midCount = 15, // Strictly 12..18 luminous firefly orbs
                    midRadiusDp = 4.2f, // 3..5dp soft glowing point sources
                    midAlpha = 0.48f,
                    nearCount = 0,
                    primaryRgb = 0xD9F99D, // Pale yellow-green
                    secondaryRgb = 0xFDE047, // Warm firefly gold
                    tertiaryRgb = 0xBEF264, // Soft forest lime
                    speedNormPerSec = 0.026f,
                ),
                secondaryBokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.25f,
                    farAlpha = 0.28f,
                    midCount = 0,
                    nearCount = 0,
                    primaryRgb = 0xD9F99D,
                    secondaryRgb = 0xA3E635,
                    tertiaryRgb = 0xFEF08A,
                    speedNormPerSec = 0.018f,
                ),
            ),
        )

        // 41. 풍등·등불 (Sky Lanterns): 하단 따뜻한 앰버 수평선 발광 + 앰버-골드 세로 타원형 원근 심도 보케 + 미세 상승 불씨
        put(
            MoodEffectTheme.LANTERN,
            MoodVfxRecipe(
                id = "41_sky_lanterns",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xF59E0B, // Warm distant lantern-sea glow
                    secondaryRgb = 0xB45309,
                    peakAlpha = 0.36f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.90f,
                    speed = 0.24f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.SKY_LANTERN_OVAL,
                    farCount = 18,
                    farRadiusDp = 2.5f,
                    farAlpha = 0.38f,
                    midCount = 12,
                    midRadiusDp = 6.4f,
                    midAlpha = 0.48f,
                    nearCount = 4,
                    nearMinRadiusDp = 15f,
                    nearMaxRadiusDp = 22f,
                    nearAlpha = 0.26f,
                    primaryRgb = 0xF59E0B, // Warm amber
                    secondaryRgb = 0xFDE68A, // Golden lantern core
                    tertiaryRgb = 0xEA580C, // Deep warm orange
                    speedNormPerSec = 0.022f, // Very slow contemplative rise
                    swayAmpNorm = 0.024f,
                    stretchY = 1.48f, // Vertical oval silhouette
                ),
                secondaryBokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISING_EMBERS,
                    farCount = 18,
                    farRadiusDp = 1.3f,
                    farAlpha = 0.32f,
                    midCount = 4,
                    midRadiusDp = 2.4f,
                    midAlpha = 0.20f,
                    nearCount = 0,
                    primaryRgb = 0xFDE68A,
                    secondaryRgb = 0xFB923C,
                    tertiaryRgb = 0xFEF3C7,
                    speedNormPerSec = 0.055f,
                    swayAmpNorm = 0.026f,
                ),
            ),
        )

        // 42. 촛불·온기 (Candlelight): 하단 중앙 #FFAA55 유기적 일렁임(Organic Flicker) + 따뜻한 열기 대류 + 상승 금빛 부유 먼지
        put(
            MoodEffectTheme.CANDLELIGHT,
            MoodVfxRecipe(
                id = "42_candlelight",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HEAT_SHIMMER,
                    layerCount = 3,
                    primaryRgb = 0xFFAA55,
                    secondaryRgb = 0xD97706,
                    tertiaryRgb = 0xFEF3C7,
                    peakAlpha = 0.28f,
                    speed = 0.42f,
                    yStartNorm = 0.58f,
                    yEndNorm = 0.98f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.CANDLE_ORGANIC_FLICKER,
                    primaryRgb = 0xFFAA55, // Exact warm candle color
                    secondaryRgb = 0xB45309, // Deep warm hearth shadow
                    peakAlpha = 0.48f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.88f, // Bottom-center warm light source
                    speed = 1.0f,
                    radiusFraction = 0.68f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT,
                    farCount = 16,
                    farRadiusDp = 1.35f,
                    farAlpha = 0.34f,
                    midCount = 6,
                    midRadiusDp = 2.8f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFFAA55,
                    tertiaryRgb = 0xFDE68A,
                    speedNormPerSec = 0.028f,
                    swayAmpNorm = 0.024f,
                ),
            ),
        )

        // 43. 골드·찬란 (Golden Glow): 샴페인 골드·백금 사선 빛줄기 + 보석 커팅면 4각 십자 글린트 + 금빛 공기 입자
        put(
            MoodEffectTheme.GOLD_LUXURY,
            MoodVfxRecipe(
                id = "43_golden_glow",
                peakAlpha = 0.50f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.GOD_RAYS_DIAGONAL,
                    primaryRgb = 0xFEF3C7, // Champagne gold
                    secondaryRgb = 0xE2E8F0, // Platinum sheen
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.86f,
                    anchorYNorm = 0.06f,
                    rayCount = 4,
                    angleDeg = 36f,
                    speed = 0.22f,
                    radiusFraction = 0.80f,
                ),
                secondaryFlare = FlareHaloLayerConfig(
                    mode = FlareMode.DIAMOND_GLINTS,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFFFFFF,
                    peakAlpha = 0.50f,
                    rayCount = 16, // Crisp fleeting 4-point gemstone glints
                    speed = 1.0f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 18,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.34f,
                    midCount = 6,
                    midRadiusDp = 3.0f,
                    midAlpha = 0.24f,
                    nearCount = 0,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFDE68A,
                    tertiaryRgb = 0xFFFFFF,
                    speedNormPerSec = 0.024f,
                ),
            ),
        )

        // 44. 무지개·프리즘 (Rainbow Prism): 원색 무지개 띠 금지! 파스텔 스펙트럼 광학 라이트 리크 + 소프트 아나모픽 플레어 + 프리즘 미세 먼지
        put(
            MoodEffectTheme.RAINBOW,
            MoodVfxRecipe(
                id = "44_rainbow_prism",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.PRISM_LIGHT_LEAK,
                    layerCount = 5, // Translucent pastel spectral optical bands
                    primaryRgb = 0xBAE6FD, // Pastel ice cyan
                    secondaryRgb = 0xFBCFE8, // Pastel rose blush
                    tertiaryRgb = 0xFEF08A, // Pastel champagne gold
                    peakAlpha = 0.44f,
                    speed = 0.16f, // Slow diagonal lens drift
                    yStartNorm = 0.04f,
                    yEndNorm = 0.86f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.ANAMORPHIC_FLARE,
                    primaryRgb = 0xBAE6FD,
                    secondaryRgb = 0xFBCFE8,
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.34f,
                    anchorYNorm = 0.24f,
                    speed = 0.24f,
                    radiusFraction = 0.54f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 18,
                    farRadiusDp = 1.45f,
                    farAlpha = 0.34f,
                    midCount = 6,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.24f,
                    nearCount = 0,
                    primaryRgb = 0xBAE6FD,
                    secondaryRgb = 0xFBCFE8,
                    tertiaryRgb = 0xFEF08A,
                    speedNormPerSec = 0.026f,
                ),
            ),
        )

        // 45. 크리스탈 프리즘 (Crystal Prism): 유리 다면체 사선 굴절광(Caustic Shards) + 극미세 시안/마젠타 색수차 + 다이아몬드 글린트
        put(
            MoodEffectTheme.CRYSTAL_PRISM,
            MoodVfxRecipe(
                id = "45_crystal_prism",
                peakAlpha = 0.50f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.CAUSTIC_SHARDS,
                    primaryRgb = 0xFFFFFF, // Pure clear white glass refraction
                    secondaryRgb = 0xE0F2FE,
                    peakAlpha = 0.50f,
                    rayCount = 8,
                    angleDeg = 34f,
                    speed = 0.30f,
                    radiusFraction = 0.64f,
                ),
                secondaryFlare = FlareHaloLayerConfig(
                    mode = FlareMode.DIAMOND_GLINTS,
                    primaryRgb = 0xFFFFFF,
                    secondaryRgb = 0xBAE6FD,
                    peakAlpha = 0.42f,
                    rayCount = 12,
                    speed = 0.85f,
                ),
            ),
        )

        // =====================================================================
        // [도시 · 라운지 · 레트로 (46~53)]
        // =====================================================================

        // 46. 도시·네온 (Neon City): 젖은 야경 시안·마젠타 대기 광막 + 수평 아나모픽 야경 플레어 + 아웃포커싱 네온 보케 수평 유영
        put(
            MoodEffectTheme.NEON_CITY,
            MoodVfxRecipe(
                id = "46_neon_city",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.HORIZON_GRADIENT,
                    layerCount = 2,
                    primaryRgb = 0x164E63, // Deep wet cyan twilight
                    secondaryRgb = 0x831843, // Neon magenta air wash
                    tertiaryRgb = 0x1E1B4B, // Midnight indigo city depth
                    peakAlpha = 0.32f,
                    speed = 0.20f,
                    yStartNorm = 0.16f,
                    yEndNorm = 0.96f,
                    topDawnGlowRgb = 0x06B6D4,
                    topDawnGlowAlpha = 0.22f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.ANAMORPHIC_FLARE,
                    primaryRgb = 0x06B6D4,
                    secondaryRgb = 0xEC4899,
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.74f,
                    speed = 0.30f,
                    radiusFraction = 0.54f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.HORIZONTAL_NEON_DRIFT,
                    farCount = 14,
                    farRadiusDp = 4.5f,
                    farAlpha = 0.34f,
                    midCount = 14,
                    midRadiusDp = 12.0f,
                    midAlpha = 0.42f,
                    nearCount = 8,
                    nearMinRadiusDp = 24f,
                    nearMaxRadiusDp = 38f,
                    nearAlpha = 0.28f,
                    primaryRgb = 0x06B6D4, // Deep neon cyan
                    secondaryRgb = 0xEC4899, // Neon magenta
                    tertiaryRgb = 0xF59E0B, // Streetlamp amber
                    speedNormPerSec = 0.022f,
                    edgeBiasOnly = true,
                ),
            ),
        )

        // 47. 사이버·신스 (Cyber Synth): 앨범 중앙선 가로지르는 블루-바이올렛 아나모픽 플레어 + 코로나 스캔라인·도트 매트릭스
        put(
            MoodEffectTheme.CYBER,
            MoodVfxRecipe(
                id = "47_cyber_synth",
                peakAlpha = 0.50f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.ANAMORPHIC_FLARE,
                    primaryRgb = 0x38BDF8, // Electric cyan-blue core
                    secondaryRgb = 0x8B5CF6, // Synth violet wing
                    peakAlpha = 0.50f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // Locked strictly across album center line
                    speed = 0.42f,
                    radiusFraction = 0.58f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.CYBER_SCANLINE_MATRIX,
                    primaryRgb = 0x22D3EE,
                    secondaryRgb = 0x818CF8,
                    peakAlpha = 0.38f,
                    densityCount = 24,
                    speed = 0.55f,
                ),
            ),
        )

        // 48. 클럽·파티 (Club Party): 미러볼 반사광 은빛·백색 점광원 원호 회전 + 리듬감 있는 마젠타-인디고 배경 광원 맥동
        put(
            MoodEffectTheme.CLUB,
            MoodVfxRecipe(
                id = "48_club_party",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xEC4899, // Rhythmic club magenta-indigo pulse
                    secondaryRgb = 0x4F46E5,
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f,
                    speed = 2.15f, // Rhythmic pulse cadence
                    radiusFraction = 0.68f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.MIRRORBALL_ARCS,
                    farCount = 24,
                    farRadiusDp = 1.9f,
                    farAlpha = 0.48f,
                    midCount = 14,
                    midRadiusDp = 3.4f,
                    midAlpha = 0.38f,
                    primaryRgb = 0xFFFFFF, // Pure white mirrorball glint
                    secondaryRgb = 0xE2E8F0, // Silver reflection
                    tertiaryRgb = 0xBAE6FD,
                    speedNormPerSec = 0.28f,
                ),
            ),
        )

        // 49. 새벽 드라이브 (Midnight Drive): 심야 고속도로 터널 안개 + 헤드라이트·테일라이트 고속 원근 궤적 + 원경 차량 보케
        put(
            MoodEffectTheme.MIDNIGHT_DRIVE,
            MoodVfxRecipe(
                id = "49_midnight_drive",
                peakAlpha = 0.50f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0x1E293B, // Midnight highway air
                    secondaryRgb = 0x7F1D1D, // Distant taillight haze
                    tertiaryRgb = 0x92400E, // Sodium lamp amber wash
                    peakAlpha = 0.30f,
                    speed = 0.42f,
                    yStartNorm = 0.36f,
                    yEndNorm = 0.94f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.HIGHWAY_TRAIL,
                    count = 36,
                    speedNormPerSec = 1.05f,
                    widthDp = 1.45f,
                    minLengthDp = 40f,
                    maxLengthDp = 90f,
                    alphaMin = 0.32f,
                    alphaMax = 0.50f,
                    primaryRgb = 0xF8FAFC, // Pure white headlights
                    secondaryRgb = 0xEF4444, // Red taillights
                    tertiaryRgb = 0xFDE68A, // Warm sodium highway lamp glint
                    yMinNorm = 0.14f,
                    yMaxNorm = 0.90f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.HORIZONTAL_NEON_DRIFT,
                    farCount = 8,
                    farRadiusDp = 3.6f,
                    farAlpha = 0.28f,
                    midCount = 8,
                    midRadiusDp = 10.0f,
                    midAlpha = 0.32f,
                    nearCount = 4,
                    nearMinRadiusDp = 22f,
                    nearMaxRadiusDp = 34f,
                    nearAlpha = 0.20f,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xEF4444,
                    tertiaryRgb = 0xFDE68A,
                    speedNormPerSec = 0.042f,
                    edgeBiasOnly = true,
                ),
            ),
        )

        // 50. 추억·레트로 (Nostalgia): 따뜻한 영사기 텅스텐 광원 + 영사광선 부유 먼지 + 35mm 세로 스크래치·더스트·앰버 라이트 리크
        put(
            MoodEffectTheme.NOSTALGIA,
            MoodVfxRecipe(
                id = "50_nostalgia_35mm",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xF59E0B, // Warm tungsten cinema-projector glow
                    secondaryRgb = 0x78350F, // Vintage sepia shadow
                    peakAlpha = 0.36f,
                    anchorXNorm = 0.84f,
                    anchorYNorm = 0.14f,
                    speed = 0.32f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.BEAM_DUST,
                    farCount = 24,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.34f,
                    midCount = 8,
                    midRadiusDp = 2.8f,
                    midAlpha = 0.24f,
                    nearCount = 0,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFDE68A,
                    tertiaryRgb = 0xD97706,
                    speedNormPerSec = 0.018f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.FILM_35MM_SCRATCH_LEAK,
                    primaryRgb = 0xFEF3C7, // Film highlight dust & scratch
                    secondaryRgb = 0xF59E0B, // Warm amber corner light leak
                    peakAlpha = 0.46f,
                    densityCount = 16,
                    speed = 0.48f,
                ),
            ),
        )

        // 51. 바이닐 라운지 (Vinyl Lounge): 앨범 뒤 미세 동심원 LP 그루브(2중 코로나) + 45° 은빛 반사광 + 진공관 오렌지 백라이트 + 아날로그 부유 먼지
        put(
            MoodEffectTheme.VINYL_LOUNGE,
            MoodVfxRecipe(
                id = "51_vinyl_lounge",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.VINYL_GROOVE_SHEEN,
                    primaryRgb = 0xE2E8F0, // 45-degree specular silver groove sheen
                    secondaryRgb = 0x94A3B8,
                    peakAlpha = 0.50f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f, // Concentric LP grooves protruding cleanly outside album cover
                    speed = 0.42f,
                    radiusFraction = 0.58f,
                ),
                secondaryFlare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xEA580C, // Warm vacuum-tube orange glow
                    secondaryRgb = 0xF59E0B,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.78f,
                    speed = 0.35f,
                    radiusFraction = 0.68f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.35f,
                    farAlpha = 0.30f,
                    midCount = 6,
                    midRadiusDp = 2.6f,
                    midAlpha = 0.20f,
                    nearCount = 0,
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFDBA74,
                    tertiaryRgb = 0xE2E8F0,
                    speedNormPerSec = 0.016f,
                ),
            ),
        )

        // 52. 카페·로파이 (Lo-Fi Cafe): 에스프레소-앰버 배경광 + 하단에서 느리게 피어오르는 실크 스팀 + 창가 빗방울 1~2줄기
        put(
            MoodEffectTheme.COFFEE_CAFE,
            MoodVfxRecipe(
                id = "52_lofi_cafe",
                peakAlpha = 0.46f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xD97706, // Warm espresso-amber room glow
                    secondaryRgb = 0x78350F,
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.58f,
                    speed = 0.28f,
                    radiusFraction = 0.74f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.STEAM_WISPS,
                    layerCount = 4, // Ultra-thin curling coffee steam wisps
                    primaryRgb = 0xFEF3C7,
                    secondaryRgb = 0xFDE68A,
                    tertiaryRgb = 0xE2E8F0,
                    peakAlpha = 0.44f,
                    speed = 0.32f,
                    yStartNorm = 0.48f,
                    yEndNorm = 0.98f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.GLASS_DROPLET_TRAILS,
                    primaryRgb = 0xFDE68A,
                    secondaryRgb = 0xBAE6FD,
                    peakAlpha = 0.42f,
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
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x881337, // Deep burgundy velvet spotlight
                    secondaryRgb = 0xD97706, // Warm amber whiskey glow
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.56f,
                    speed = 0.30f,
                    radiusFraction = 0.74f,
                ),
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2, // Faint drifting jazz-club haze
                    primaryRgb = 0x9F1239,
                    secondaryRgb = 0xCBD5E1,
                    tertiaryRgb = 0xFDE68A,
                    peakAlpha = 0.34f,
                    speed = 0.14f,
                    yStartNorm = 0.44f,
                    yEndNorm = 0.84f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.CHAMPAGNE_EFFERVESCENCE,
                    farCount = 36,
                    farRadiusDp = 1.3f,
                    farAlpha = 0.48f,
                    midCount = 14,
                    midRadiusDp = 2.3f,
                    midAlpha = 0.34f,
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

        // 54. 사랑 (Love): 하트 스티커 영구 금지! 벨벳 로즈-샴페인 광원 + 블러시 실크 안개 + 로즈골드 Screen 보케 심박 리듬 상승
        put(
            MoodEffectTheme.LOVE,
            MoodVfxRecipe(
                id = "54_love_screen_bokeh",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0xF9A8D4, // Soft blush silk air
                    secondaryRgb = 0xFDA4AF,
                    tertiaryRgb = 0xFDBA74,
                    peakAlpha = 0.26f,
                    speed = 0.16f,
                    yStartNorm = 0.16f,
                    yEndNorm = 0.86f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xFDA4AF, // Velvety rose-champagne ambient backlight
                    secondaryRgb = 0xFDBA74,
                    peakAlpha = 0.36f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f,
                    speed = 0.56f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.HEARTBEAT_SCREEN_BOKEH,
                    farCount = 16,
                    farRadiusDp = 4.2f,
                    farAlpha = 0.40f,
                    midCount = 14,
                    midRadiusDp = 11.5f,
                    midAlpha = 0.46f,
                    nearCount = 6,
                    nearMinRadiusDp = 22f,
                    nearMaxRadiusDp = 34f,
                    nearAlpha = 0.26f,
                    primaryRgb = 0xFDA4AF, // Rose gold
                    secondaryRgb = 0xF9A8D4, // Blush pink
                    tertiaryRgb = 0xFDBA74, // Warm candle amber
                    speedNormPerSec = 0.036f,
                    swayAmpNorm = 0.028f,
                ),
            ),
        )

        // 55. 이별 (Breakup): 차가운 딥 슬레이트 블루 배경광 + 서늘한 밤비 안개 + 투명 물방울 3줄기의 느리고 묵직한 눈물 궤적
        put(
            MoodEffectTheme.BREAKUP,
            MoodVfxRecipe(
                id = "55_breakup_teardrops",
                peakAlpha = 0.46f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0x475569, // Cold midnight drizzle mist
                    secondaryRgb = 0x1E3A8A,
                    tertiaryRgb = 0x64748B,
                    peakAlpha = 0.30f,
                    speed = 0.16f,
                    yStartNorm = 0.20f,
                    yEndNorm = 0.90f,
                ),
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x334155, // Cold deep slate blue
                    secondaryRgb = 0x1E3A8A, // Somber nocturnal cobalt
                    peakAlpha = 0.44f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = 0.56f,
                    speed = 0.22f,
                    radiusFraction = 0.76f,
                ),
                analog = AnalogTextureLayerConfig(
                    mode = AnalogMode.GLASS_DROPLET_TRAILS,
                    primaryRgb = 0xE0F2FE, // Clear glassy highlight
                    secondaryRgb = 0x93C5FD, // Cold slate-blue tear reflection
                    peakAlpha = 0.48f,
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
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.AURORA_CURTAIN,
                    layerCount = 3,
                    primaryRgb = 0xDDD6FE, // Translucent pastel lavender silk
                    secondaryRgb = 0xE2E8F0, // Silver-mist veil
                    tertiaryRgb = 0xBAE6FD, // Ethereal pale sky
                    peakAlpha = 0.44f,
                    speed = 0.16f,
                    yStartNorm = 0.03f,
                    yEndNorm = 0.68f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.RISE_BUOYANT, // Anti-gravity luminescent micro dust
                    farCount = 38,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.46f,
                    midCount = 12,
                    midRadiusDp = 3.2f,
                    midAlpha = 0.32f,
                    nearCount = 3,
                    nearMinRadiusDp = 18f,
                    nearMaxRadiusDp = 26f,
                    nearAlpha = 0.16f,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xDDD6FE,
                    tertiaryRgb = 0xBAE6FD,
                    speedNormPerSec = 0.028f,
                    swayAmpNorm = 0.030f,
                ),
            ),
        )

        // 57. 나비·환상 (Butterfly): 만화 나비 금지! 몽환 바이올렛-스카이 광원 + 반투명 빛 날개 실루엣 3쌍 + 은빛 인분 잔광 입자
        put(
            MoodEffectTheme.BUTTERFLY,
            MoodVfxRecipe(
                id = "57_light_wings",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xBAE6FD, // Ethereal twilight sky glow
                    secondaryRgb = 0xDDD6FE, // Dreamy violet halo
                    peakAlpha = 0.34f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f,
                    speed = 0.28f,
                    radiusFraction = 0.72f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 24,
                    farRadiusDp = 1.4f,
                    farAlpha = 0.38f,
                    midCount = 8,
                    midRadiusDp = 2.8f,
                    midAlpha = 0.26f,
                    nearCount = 0,
                    primaryRgb = 0xF8FAFC,
                    secondaryRgb = 0xDDD6FE,
                    tertiaryRgb = 0xBAE6FD,
                    speedNormPerSec = 0.026f,
                ),
                tumble = TumbleSilhouetteLayerConfig(
                    shape = TumbleShape.LIGHT_WING,
                    count = 3, // Strictly 2~3 translucent paired light-wings + scale-dust wake
                    foregroundOutOfFocusCount = 0,
                    minSizeDp = 14f,
                    maxSizeDp = 20f,
                    alphaMin = 0.34f,
                    alphaMax = 0.48f,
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
                peakAlpha = 0.50f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0x312E81, // Deep midnight indigo atmosphere
                    secondaryRgb = 0xD97706, // Mystical warm gold undertone
                    peakAlpha = 0.40f,
                    anchorXNorm = 0.50f,
                    anchorYNorm = -1f,
                    speed = 0.32f,
                    radiusFraction = 0.70f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.SPIRAL_UPDRAFT, // Helical rising stardust updraft
                    farCount = 36,
                    farRadiusDp = 1.5f,
                    farAlpha = 0.50f,
                    midCount = 16,
                    midRadiusDp = 2.9f,
                    midAlpha = 0.38f,
                    primaryRgb = 0xFDE68A, // Fine golden stardust
                    secondaryRgb = 0xFBBF24, // Arcane gold
                    tertiaryRgb = 0xFFFFFF, // Starlight white sparkle
                    speedNormPerSec = 0.068f,
                    microDensityCount = 114,
                ),
            ),
        )

        // 59. 종이비행기 (Paper Plane): 비행기 아이콘 금지! 청명한 하늘빛 광원 + 순백 광점 1개의 포물선 실크 궤적 + 하늘바람 입자
        put(
            MoodEffectTheme.PAPER_PLANE,
            MoodVfxRecipe(
                id = "59_silk_trajectory",
                peakAlpha = 0.48f,
                flare = FlareHaloLayerConfig(
                    mode = FlareMode.RIM_GLOW_BACKLIGHT,
                    primaryRgb = 0xBAE6FD, // Clear dawn-lit sky glow
                    secondaryRgb = 0xFED7AA, // Subtle warm horizon air
                    peakAlpha = 0.42f,
                    anchorXNorm = 0.78f,
                    anchorYNorm = 0.08f,
                    speed = 0.20f,
                    radiusFraction = 0.78f,
                ),
                streak = StreakLayerConfig(
                    mode = StreakMode.PARABOLIC_ARC,
                    count = 1, // Single poetic pure-white point + slender fading silk trail
                    widthDp = 1.2f,
                    alphaMin = 0.34f,
                    alphaMax = 0.48f,
                    primaryRgb = 0xFFFFFF, // Pure crisp white leading point
                    secondaryRgb = 0xE0F2FE, // Translucent silk wake
                    tertiaryRgb = 0xBAE6FD,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.DRIFT_BREEZE,
                    farCount = 16,
                    farRadiusDp = 1.35f,
                    farAlpha = 0.32f,
                    midCount = 6,
                    midRadiusDp = 2.8f,
                    midAlpha = 0.22f,
                    nearCount = 0,
                    primaryRgb = 0xF0F9FF,
                    secondaryRgb = 0xBAE6FD,
                    tertiaryRgb = 0xFED7AA,
                    speedNormPerSec = 0.032f,
                ),
            ),
        )

        // 60. 눈 오는 밤·성탄 (Snowy Eve): 산타·트리 아이콘 금지! 겨울밤 대기 안개 + 3중 심도 눈 + 모서리 샴페인 골드·크림슨 전구 보케
        put(
            MoodEffectTheme.SNOWY_NIGHT,
            MoodVfxRecipe(
                id = "60_snowy_eve",
                peakAlpha = 0.48f,
                veil = VeilCausticsLayerConfig(
                    mode = VeilMode.MIST_DRIFT,
                    layerCount = 2,
                    primaryRgb = 0x1E3A5F, // Cozy winter-eve twilight
                    secondaryRgb = 0x78350F, // Subtle warm hearth glow undertone
                    tertiaryRgb = 0xCBD5E1,
                    peakAlpha = 0.26f,
                    speed = 0.14f,
                    yStartNorm = 0.14f,
                    yEndNorm = 0.88f,
                ),
                bokeh = DofBokehLayerConfig(
                    motion = BokehMotion.FALL_SINE,
                    farCount = 28,
                    farRadiusDp = 1.55f,
                    farAlpha = 0.48f,
                    midCount = 16,
                    midRadiusDp = 3.5f,
                    midAlpha = 0.32f,
                    nearCount = 4,
                    nearMinRadiusDp = 20f,
                    nearMaxRadiusDp = 28f,
                    nearAlpha = 0.15f,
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
                    nearAlpha = 0.40f,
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

    // =========================================================================
    // NOCT 디자인 헌법 v2.0 — 플레이어 전용 추상 광학 대기 5종 (`peakAlpha <= 0.25f`)
    // =========================================================================

    const val MIN_PLAYER_ATMOSPHERE_ALPHA: Float = 0.12f
    const val MAX_PLAYER_ATMOSPHERE_ALPHA: Float = 0.25f

    data class PlayerNoLyricsAtmosphereResolution(
        val category: AccentFallbackCategory,
        val atmosphere: com.prism.music.custom.PlayerAtmosphereEffect,
        val recipe: MoodVfxRecipe,
    )

    /**
     * 플레이어 전용 절제 광학 레시피 5종:
     * 모든 레이어의 알파 상한을 `0.25f` 이하로 잠가 앨범 아트·가사·타이포와 경쟁하지 않는 공기감만 유지합니다.
     */
    val PLAYER_ATMOSPHERE_RECIPES: Map<com.prism.music.custom.PlayerAtmosphereEffect, MoodVfxRecipe> = mapOf(
        // 1. 빗결 (Rain Streak): 극도로 절제된 사선 미세 빛줄기
        com.prism.music.custom.PlayerAtmosphereEffect.RAIN_STREAK to MoodVfxRecipe(
            id = "noct_v2_rain_streak",
            peakAlpha = 0.22f,
            spatialMaskStrength = 0.55f,
            veil = VeilCausticsLayerConfig(
                mode = VeilMode.MIST_DRIFT,
                layerCount = 2,
                primaryRgb = 0x334155,
                secondaryRgb = 0x64748B,
                tertiaryRgb = 0x94A3B8,
                peakAlpha = 0.11f,
                speed = 0.26f,
                yStartNorm = 0.08f,
                yEndNorm = 0.88f,
            ),
            streak = StreakLayerConfig(
                mode = StreakMode.RAIN_DIAGONAL,
                count = 28,
                angleDeg = 15f,
                speedNormPerSec = 1.28f,
                widthDp = 0.85f,
                minLengthDp = 22f,
                maxLengthDp = 46f,
                alphaMin = 0.10f,
                alphaMax = 0.22f,
                primaryRgb = 0xE2E8F0,
                secondaryRgb = 0xCBD5E1,
                tertiaryRgb = 0xFFFFFF,
                windGustAmp = 0.04f,
            ),
            bokeh = DofBokehLayerConfig(
                motion = BokehMotion.FALL_SINE,
                farCount = 0,
                farAlpha = 0f,
                midCount = 0,
                midAlpha = 0f,
                nearCount = 3,
                nearMinRadiusDp = 20f,
                nearMaxRadiusDp = 28f,
                nearAlpha = 0.11f,
                primaryRgb = 0xBAE6FD,
                secondaryRgb = 0xE2E8F0,
                tertiaryRgb = 0x94A3B8,
                speedNormPerSec = 0.040f,
                swayAmpNorm = 0.008f,
                edgeBiasOnly = true,
                twinkleMinAlpha = 0f,
                twinkleMaxAlpha = 0f,
            ),
        ),
        // 2. 설경 보케 (Soft Snow DOF): 느리게 떠다니는 저밀도 3중 심도 보케
        com.prism.music.custom.PlayerAtmosphereEffect.SOFT_SNOW_DOF to MoodVfxRecipe(
            id = "noct_v2_soft_snow_dof",
            peakAlpha = 0.23f,
            spatialMaskStrength = 0.55f,
            veil = VeilCausticsLayerConfig(
                mode = VeilMode.CLOUD_STRATA,
                layerCount = 2,
                primaryRgb = 0x94A3B8,
                secondaryRgb = 0x475569,
                tertiaryRgb = 0xCBD5E1,
                peakAlpha = 0.10f,
                speed = 0.10f,
                yStartNorm = 0.02f,
                yEndNorm = 0.58f,
                topDawnGlowRgb = 0xCBD5E1,
                topDawnGlowAlpha = 0.09f,
            ),
            bokeh = DofBokehLayerConfig(
                motion = BokehMotion.FALL_SINE,
                farCount = 18,
                farRadiusDp = 1.5f,
                farAlpha = 0.22f,
                midCount = 10,
                midRadiusDp = 3.4f,
                midAlpha = 0.17f,
                nearCount = 3,
                nearMinRadiusDp = 20f,
                nearMaxRadiusDp = 28f,
                nearAlpha = 0.09f,
                primaryRgb = 0xFFFFFF,
                secondaryRgb = 0xE0F2FE,
                tertiaryRgb = 0xBAE6FD,
                speedNormPerSec = 0.042f,
                swayAmpNorm = 0.034f,
                twinkleMinAlpha = 0f,
                twinkleMaxAlpha = 0f,
            ),
        ),
        // 3. 별빛 성단 (Stardust Veil): 극세사 핀포인트 별빛 명멸 + 아주 드문 은빛 유성
        com.prism.music.custom.PlayerAtmosphereEffect.STARDUST_VEIL to MoodVfxRecipe(
            id = "noct_v2_stardust_veil",
            peakAlpha = 0.24f,
            spatialMaskStrength = 0.55f,
            veil = VeilCausticsLayerConfig(
                mode = VeilMode.CLOUD_STRATA,
                layerCount = 2,
                primaryRgb = 0x1E293B,
                secondaryRgb = 0x312E81,
                tertiaryRgb = 0x0F172A,
                peakAlpha = 0.09f,
                speed = 0.08f,
                yStartNorm = 0.0f,
                yEndNorm = 0.56f,
                topDawnGlowRgb = 0x312E81,
                topDawnGlowAlpha = 0.08f,
            ),
            bokeh = DofBokehLayerConfig(
                motion = BokehMotion.TWINKLE_PINPOINT,
                farAlpha = 0.20f,
                midAlpha = 0.14f,
                nearAlpha = 0.08f,
                primaryRgb = 0xF8FAFC,
                secondaryRgb = 0xC7D2FE,
                tertiaryRgb = 0xBAE6FD,
                yMinNorm = 0.02f,
                yMaxNorm = 0.54f,
                twinkleMinAlpha = 0.07f,
                twinkleMaxAlpha = 0.24f,
                microDensityCount = 64,
            ),
            streak = StreakLayerConfig(
                mode = StreakMode.METEOR_PERIODIC,
                count = 1,
                widthDp = 0.95f,
                minLengthDp = 42f,
                maxLengthDp = 76f,
                alphaMin = 0.14f,
                alphaMax = 0.24f,
                primaryRgb = 0xFFFFFF,
                secondaryRgb = 0xC7D2FE,
                tertiaryRgb = 0xE2E8F0,
                yMinNorm = 0.04f,
                yMaxNorm = 0.36f,
                periodMinSec = 9.0f,
                periodMaxSec = 14.0f,
            ),
        ),
        // 4. 유리창 물방울 (Glass Raindrop): `이별`에서 검증된 유리창 위 느린 투명 물방울 궤적
        com.prism.music.custom.PlayerAtmosphereEffect.GLASS_RAINDROP to MoodVfxRecipe(
            id = "noct_v2_glass_raindrop",
            peakAlpha = 0.24f,
            spatialMaskStrength = 0.55f,
            veil = VeilCausticsLayerConfig(
                mode = VeilMode.MIST_DRIFT,
                layerCount = 2,
                primaryRgb = 0x475569,
                secondaryRgb = 0x1E3A8A,
                tertiaryRgb = 0x64748B,
                peakAlpha = 0.11f,
                speed = 0.13f,
                yStartNorm = 0.20f,
                yEndNorm = 0.90f,
            ),
            flare = FlareHaloLayerConfig(
                mode = FlareMode.RIM_GLOW_BACKLIGHT,
                primaryRgb = 0x334155,
                secondaryRgb = 0x1E3A8A,
                peakAlpha = 0.14f,
                anchorXNorm = 0.50f,
                anchorYNorm = 0.56f,
                speed = 0.18f,
                radiusFraction = 0.76f,
            ),
            analog = AnalogTextureLayerConfig(
                mode = AnalogMode.GLASS_DROPLET_TRAILS,
                primaryRgb = 0xE0F2FE,
                secondaryRgb = 0x93C5FD,
                peakAlpha = 0.24f,
                densityCount = 3,
                speed = 0.28f,
            ),
        ),
        // 5. 실크 오로라 (Dream Veil): 중력을 거스르는 미세 부유 먼지 + 은은한 실크 광막
        com.prism.music.custom.PlayerAtmosphereEffect.DREAM_VEIL to MoodVfxRecipe(
            id = "noct_v2_dream_veil",
            peakAlpha = 0.23f,
            spatialMaskStrength = 0.55f,
            veil = VeilCausticsLayerConfig(
                mode = VeilMode.AURORA_CURTAIN,
                layerCount = 3,
                primaryRgb = 0xDDD6FE,
                secondaryRgb = 0xE2E8F0,
                tertiaryRgb = 0xBAE6FD,
                peakAlpha = 0.20f,
                speed = 0.14f,
                yStartNorm = 0.03f,
                yEndNorm = 0.68f,
            ),
            bokeh = DofBokehLayerConfig(
                motion = BokehMotion.RISE_BUOYANT,
                farCount = 24,
                farRadiusDp = 1.35f,
                farAlpha = 0.22f,
                midCount = 8,
                midRadiusDp = 3.0f,
                midAlpha = 0.15f,
                nearCount = 2,
                nearMinRadiusDp = 18f,
                nearMaxRadiusDp = 24f,
                nearAlpha = 0.08f,
                primaryRgb = 0xF8FAFC,
                secondaryRgb = 0xDDD6FE,
                tertiaryRgb = 0xBAE6FD,
                speedNormPerSec = 0.024f,
                swayAmpNorm = 0.028f,
                twinkleMinAlpha = 0f,
                twinkleMaxAlpha = 0f,
            ),
        ),
    )

    fun recipeForPlayer(effect: com.prism.music.custom.PlayerAtmosphereEffect): MoodVfxRecipe? =
        if (!effect.isActive) null else PLAYER_ATMOSPHERE_RECIPES[effect]

    fun recipeForPlayerMood(theme: MoodEffectTheme): MoodVfxRecipe =
        PLAYER_ATMOSPHERE_RECIPES.getValue(com.prism.music.custom.PlayerAtmosphereEffect.fromMoodTheme(theme))

    fun resolvePlayerNoLyricsAtmosphere(
        palette: ObsidianMoodPalette?,
        fallbackAccent: Color = Color.Unspecified,
        songSeed: String = "",
    ): PlayerNoLyricsAtmosphereResolution {
        val category = classifyAccentCategory(palette, fallbackAccent)
        val pickSecond = (songSeed.hashCode() and 1) == 1
        val atmosphere = when (category) {
            AccentFallbackCategory.COOL_BLUE_CYAN ->
                if (pickSecond) com.prism.music.custom.PlayerAtmosphereEffect.GLASS_RAINDROP
                else com.prism.music.custom.PlayerAtmosphereEffect.STARDUST_VEIL
            AccentFallbackCategory.WARM_RED_ORANGE_GOLD ->
                if (pickSecond) com.prism.music.custom.PlayerAtmosphereEffect.SOFT_SNOW_DOF
                else com.prism.music.custom.PlayerAtmosphereEffect.DREAM_VEIL
            AccentFallbackCategory.PURPLE_MAGENTA_NEON ->
                com.prism.music.custom.PlayerAtmosphereEffect.DREAM_VEIL
            AccentFallbackCategory.ACHROMATIC_TITANIUM ->
                com.prism.music.custom.PlayerAtmosphereEffect.STARDUST_VEIL
        }
        return PlayerNoLyricsAtmosphereResolution(
            category = category,
            atmosphere = atmosphere,
            recipe = PLAYER_ATMOSPHERE_RECIPES.getValue(atmosphere),
        )
    }
}
