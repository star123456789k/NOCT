package com.prism.music.custom

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import com.prism.music.custom.vfx.MoodTransitionPhysics
import com.prism.music.custom.vfx.MoodVfxRecipe
import com.prism.music.custom.vfx.MoodVfxRecipeRegistry
import com.prism.music.custom.vfx.OpticalParticlePool
import com.prism.music.custom.vfx.OpticalSpatialMask
import com.prism.music.custom.vfx.OpticalVfxCoordinator
import com.prism.music.ui.theme.obsidian.ObsidianMoodPalette
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prism.music.data.SongVersions
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.PerformancePart
import com.prism.music.ui.components.rememberArtPalette
import com.prism.music.ui.player.ReactiveVisualizerState
import com.prism.music.ui.player.onDark
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalIsDark
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.pow

enum class MoodEffectTheme(
    val labelKo: String,
    val labelEn: String,
    val emoji: String,
    val sampleKeywords: String,
    val primaryColorInt: Int,
    val secondaryColorInt: Int,
) {
    RAIN("비", "Rain", "🌧️", "비, 빗소리, 장마, 우산, 소나기, 雨, rain", 0xFF60A5FA.toInt(), 0xFFBAE6FD.toInt()),
    SNOW("눈", "Snow", "❄️", "첫눈, 함박눈, 눈송이, 雪, 粉雪, snow", 0xFFBAE6FD.toInt(), 0xFFFFFFFF.toInt()),
    NIGHT_SKY("밤하늘", "Night Sky", "🌌", "밤하늘, 은하수, 별빛, 유성, 달빛, 夜空, 星空, starry", 0xFF818CF8.toInt(), 0xFFC4B5FD.toInt()),
    CHERRY_BLOSSOM("벚꽃", "Cherry Blossom", "🌸", "벚꽃, 꽃잎, 꽃비, 사쿠라, 桜, 花びら, sakura", 0xFFF9A8D4.toInt(), 0xFFF472B6.toInt()),
    OCEAN("바다", "Ocean", "🌊", "바다, 파도, 해변, 수평선, 심해, 海, 波, ocean", 0xFF0EA5E9.toInt(), 0xFF67E8F9.toInt()),
    SPRING("봄", "Spring", "🌿", "봄바람, 봄날, 새싹, 꽃바람, 春, 春風, spring", 0xFF4ADE80.toInt(), 0xFFFDE68A.toInt()),
    SUMMER("여름", "Summer", "☀️", "여름, 한여름, 태양, 해바라기, 청량, 夏, summer", 0xFFFACC15.toInt(), 0xFFFB923C.toInt()),
    AUTUMN("가을", "Autumn", "🍁", "가을, 낙엽, 단풍, 코스모스, 秋, 紅葉, autumn", 0xFFF97316.toInt(), 0xFFFBBF24.toInt()),
    WINTER("겨울", "Winter", "🧊", "겨울, 한겨울, 입김, 서리, 빙하, 冬, winter", 0xFF38BDF8.toInt(), 0xFFA5F3FC.toInt()),
    BREAKUP("이별", "Heartbreak", "💧", "이별, 그리움, 눈물, 외로움, 슬픔, 別れ, 涙, goodbye", 0xFF3B82F6.toInt(), 0xFF93C5FD.toInt()),
    LOVE("사랑", "Love", "💗", "사랑, 설렘, 고백, 두근, 로맨스, 愛, 恋, love", 0xFFF43F5E.toInt(), 0xFFF9A8D4.toInt()),
    FIRE("불꽃", "Flame", "🔥", "불꽃, 타올라, 화염, 불타, 열정, 炎, fire, flame", 0xFFEF4444.toInt(), 0xFFFACC15.toInt()),
    SUNSET("노을", "Sunset", "🌅", "노을, 석양, 황혼, 해질녘, 夕焼け, 黄昏, sunset", 0xFFF97316.toInt(), 0xFFEC4899.toInt()),
    FIREFLY("반딧불", "Fireflies", "✨", "반딧불, 숲속, 초원, 여름밤, 마법, 蛍, firefly", 0xFFBEF264.toInt(), 0xFFFDE047.toInt()),
    NEON_CITY("도시·네온", "Neon City", "🌃", "네온, 야경, 도시, 빌딩, 가로등, ネオン, neon, city", 0xFF06B6D4.toInt(), 0xFFEC4899.toInt()),
    DREAM("꿈·몽환", "Dreamy", "☁️", "꿈, 몽환, 환상, 날개, 夢, 雲, dream, daydream", 0xFFA78BFA.toInt(), 0xFF7DD3FC.toInt()),
    FIREWORKS("불꽃놀이", "Fireworks", "🎆", "불꽃놀이, 축제, 파티, 팡파레, 폭죽, 花火, fireworks", 0xFFFDE047.toInt(), 0xFFFB7185.toInt()),
    STORM("폭풍·번개", "Storm", "⚡", "폭풍, 번개, 천둥, 태풍, 벼락, 嵐, 雷, storm", 0xFF38BDF8.toInt(), 0xFFE2E8F0.toInt()),
    FOREST("숲·자연", "Forest", "🌲", "숲, 나무, 나뭇잎, 초록, 들판, 森, 木々, 木漏れ日, forest", 0xFF22C55E.toInt(), 0xFFA3E635.toInt()),
    AURORA("오로라", "Aurora", "🌠", "오로라, 극광, 북극, 빛의 커튼, オーロラ, 極光, aurora", 0xFF34D399.toInt(), 0xFFA78BFA.toInt()),
    SPACE("우주·성운", "Cosmos", "🪐", "우주, 행성, 궤도, 무중력, 블랙홀, 宇宙, 惑星, space, cosmos", 0xFFC084FC.toInt(), 0xFF22D3EE.toInt()),
    MOONLIGHT("달빛·만월", "Moonlight", "🌕", "보름달, 초승달, 달빛, 월광, 은빛, 満月, 月光, moonlight", 0xFFE2E8F0.toInt(), 0xFF818CF8.toInt()),
    DAWN("새벽·여명", "Dawn", "🌄", "새벽, 여명, 첫빛, 일출, 아침안개, 夜明け, 朝焼け, dawn", 0xFFFDBA74.toInt(), 0xFFF472B6.toInt()),
    NOSTALGIA("추억·레트로", "Nostalgia", "🎞️", "추억, 사진, 필름, 기억, 아날로그, 思い出, レトロ, retro", 0xFFF59E0B.toInt(), 0xFFFDE68A.toInt()),
    CYBER("사이버·신스", "Cyber Synth", "💠", "사이버, 글리치, 디지털, 매트릭스, サイバー, cyber, glitch", 0xFF00F5D4.toInt(), 0xFFF43F5E.toInt()),
    CLUB("클럽·파티", "Club Party", "🪩", "춤, 댄스, 리듬, 비트, 미러볼, 클럽, ダンス, dance, disco", 0xFFEC4899.toInt(), 0xFF22D3EE.toInt()),
    ROSE("장미·유혹", "Crimson Rose", "🌹", "장미, 가시, 매혹, 유혹, 벨벳, 루비, 薔薇, rose, crimson", 0xFFE11D48.toInt(), 0xFFFB7185.toInt()),
    DESERT("사막·모래바람", "Desert Wind", "🏜️", "사막, 모래, 신기루, 오아시스, 砂漠, 砂, desert, sand, mirage", 0xFFD97706.toInt(), 0xFFFDE68A.toInt()),
    // 신규 14종 분위기 테마 (총 42종)
    LANTERN("풍등·등불", "Sky Lanterns", "🏮", "등불, 풍등, 소원, 촛불, 호롱불, ランタン, 灯り, lantern", 0xFFF59E0B.toInt(), 0xFFFEF08A.toInt()),
    BUTTERFLY("나비·환상", "Butterfly", "🦋", "나비, 호접몽, 날갯짓, 팔랑, 蝶, ちょう, butterfly", 0xFF60A5FA.toInt(), 0xFFC084FC.toInt()),
    GOLD_LUXURY("골드·찬란", "Golden Glow", "👑", "황금, 다이아, 보석, 왕관, 영광, 輝き, 黄金, gold, diamond", 0xFFFBBF24.toInt(), 0xFFFEF3C7.toInt()),
    RAINBOW("무지개·프리즘", "Rainbow Prism", "🌈", "무지개, 프리즘, 일곱빛깔, 스펙트럼, 虹, rainbow, prism", 0xFF38BDF8.toInt(), 0xFFF472B6.toInt()),
    BLOOD_MOON("붉은 달·다크", "Blood Moon", "🩸", "월식, 블러드문, 핏빛, 그림자, 뱀파이어, 紅い月, 闇, eclipse", 0xFFDC2626.toInt(), 0xFFFB7185.toInt()),
    CLOUD_SKY("푸른 하늘·구름", "Blue Sky", "🌤️", "파란 하늘, 흰구름, 비행운, 청명, 青空, 白い雲, blue sky", 0xFF38BDF8.toInt(), 0xFFE0F2FE.toInt()),
    COFFEE_CAFE("카페·로파이", "Lo-Fi Cafe", "☕", "커피, 라떼, 카페, 에스프레소, 비오는 창가, 珈琲, 喫茶店, coffee", 0xFFD97706.toInt(), 0xFFFDE68A.toInt()),
    MIDNIGHT_DRIVE("새벽 드라이브", "Midnight Drive", "🚗", "드라이브, 고속도로, 헤드라이트, 백미러, ドライブ, 夜道, highway", 0xFFF59E0B.toInt(), 0xFFEF4444.toInt()),
    ANIME_MAGIC("마법·판타지", "Arcane Magic", "🪄", "마법, 마법진, 주문, 요정, 신비, 魔法, 呪文, magic, spell", 0xFFA855F7.toInt(), 0xFF22D3EE.toInt()),
    CHERRY_WINE("와인·재즈바", "Jazz Lounge", "🍷", "와인, 샴페인, 재즈, 칵테일, 위스키, ワイン, ジャズ, jazz, wine", 0xFFBE123C.toInt(), 0xFFFCD34D.toInt()),
    WATER_RIPPLE("호수·물결", "Lake Ripple", "🪷", "호수, 연못, 잔물결, 반영, 연꽃, 湖, 波紋, ripple, lake", 0xFF14B8A6.toInt(), 0xFFBAE6FD.toInt()),
    UNDERWATER("심해·아쿠아리움", "Deep Sea", "🪼", "수족관, 아쿠아리움, 해파리, 물고기, 深海, クラゲ, aquarium, jellyfish", 0xFF0284C7.toInt(), 0xFF38BDF8.toInt()),
    SUNFLOWER("해바라기·들꽃", "Sunflowers", "🌻", "해바라기, 민들레, 들꽃, 꽃밭, 햇살, ひまわり, 花畑, sunflower", 0xFFFACC15.toInt(), 0xFF84CC16.toInt()),
    SNOWY_NIGHT("눈 오는 밤·성탄", "Snowy Eve", "🎄", "크리스마스, 성탄절, 캐롤, 트리, 산타, 종소리, 聖夜, イブ, christmas", 0xFFF59E0B.toInt(), 0xFFEF4444.toInt()),
    // 신규 18종 분위기 테마 (총 60종)
    METEOR_SHOWER("유성우", "Meteor Shower", "☄️", "유성우, 별똥별, 유성, 소원빌기, 流星群, 流れ星, meteor, shooting star", 0xFF60A5FA.toInt(), 0xFFF8FAFC.toInt()),
    BLIZZARD("눈보라", "Blizzard", "🌬️", "눈보라, 폭설, 설원, 혹한, 吹雪, 銀世界, blizzard, snowstorm", 0xFFBAE6FD.toInt(), 0xFFF0F9FF.toInt()),
    MIST_FOG("새벽 안개", "Morning Mist", "🌫️", "안개, 물안개, 새벽안개, 흐린날, 霧, 朝霧, mist, fog, haze", 0xFFCBD5E1.toInt(), 0xFF94A3B8.toInt()),
    CANDLELIGHT("촛불·온기", "Candlelight", "🕯️", "촛불, 벽난로, 온기, 촛농, 따스함, ろうそく, 暖炉, candle, fireplace", 0xFFF59E0B.toInt(), 0xFFFDE68A.toInt()),
    DANDELION("민들레 홀씨", "Dandelion", "🌼", "민들레, 홀씨, 솜털, 바람결, たんぽぽ, 綿毛, dandelion, seeds", 0xFFFEFCE8.toInt(), 0xFFFDE047.toInt()),
    CITY_RAIN("도시의 빗속", "City Rain", "☔", "밤비, 빗길, 네온비, 가로등 비, 雨の街, 夜雨, city rain, rainy night", 0xFF22D3EE.toInt(), 0xFFF472B6.toInt()),
    SUN_GLINT("윤슬·물빛", "Sun Glint", "💎", "윤슬, 물빛, 반짝이는 물결, 햇살 파도, きらめき, 水面, sun glint, shimmer", 0xFF38BDF8.toInt(), 0xFFFEF9C3.toInt()),
    COSMIC_DUST("은하수·성단", "Stardust", "✨", "은하수, 성운, 성간, 별먼지, 天の川, 星屑, milky way, stardust", 0xFFA78BFA.toInt(), 0xFFF9A8D4.toInt()),
    CRYSTAL_PRISM("크리스탈 프리즘", "Crystal Prism", "🔮", "크리스탈, 수정, 유리구슬, 굴절, 結晶, ガラス, crystal, prism glass", 0xFFE0F2FE.toInt(), 0xFFC4B5FD.toInt()),
    GOLDEN_HOUR("골든아워", "Golden Hour", "🌇", "골든아워, 오후 햇살, 창가 햇빛, 주황빛, 夕日, 木漏れ日, golden hour, sunlight", 0xFFFBBF24.toInt(), 0xFFFB923C.toInt()),
    PAPER_PLANE("종이비행기", "Paper Plane", "✈️", "종이비행기, 여행, 떠나자, 비행기, 紙飛行機, 旅立ち, paper plane, journey", 0xFF60A5FA.toInt(), 0xFFF8FAFC.toInt()),
    VINYL_LOUNGE("바이닐 라운지", "Vinyl Lounge", "💿", "바이닐, LP, 턴테이블, 레코드, 어쿠스틱, レコード, 蓄音機, vinyl, turntable", 0xFFD97706.toInt(), 0xFFFCD34D.toInt()),
    THUNDER_CLOUD("먹구름", "Thunderclouds", "⛈️", "먹구름, 흐린 하늘, 소나기 전, 우울한 구름, 暗雲, 曇り空, dark clouds, overcast", 0xFF64748B.toInt(), 0xFFA5B4FC.toInt()),
    WISTERIA("등나무 꽃비", "Wisteria", "🪻", "등나무, 라벤더, 보라꽃, 제비꽃, 藤の花, ラベンダー, wisteria, lavender", 0xFFC084FC.toInt(), 0xFFE9D5FF.toInt()),
    BAMBOO_WIND("대나무 숲", "Bamboo Grove", "🎋", "대나무, 댓잎, 산들바람, 정원, 竹林, そよ風, bamboo, breeze", 0xFF34D399.toInt(), 0xFF6EE7B7.toInt()),
    FIRE_SPARKS("불꽃 스파크", "Electric Sparks", "⚡", "스파크, 불티, 전율, 폭발, 질주, 火花, 閃光, sparks, ignite, electric", 0xFFFB923C.toInt(), 0xFFFEF08A.toInt()),
    PASTEL_CLOUDS("파스텔 구름", "Pastel Clouds", "🫧", "솜사탕, 파스텔, 분홍구름, 포근한, 綿あめ, パステル, pastel, cotton candy", 0xFFF9A8D4.toInt(), 0xFF93C5FD.toInt()),
    MIDNIGHT_OCEAN("달빛 밤바다", "Midnight Sea", "🌙", "밤바다, 새벽바다, 달빛 파도, 고요한 바다, 夜の海, 月の海, midnight sea, dark ocean", 0xFF3B82F6.toInt(), 0xFFCBD5E1.toInt());

    val label: String
        get() = com.prism.music.trBi(labelKo, labelEn)

    companion object {
        fun fromKey(raw: String?): MoodEffectTheme? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            val norm = trimmed.uppercase()
            return entries.firstOrNull {
                it.name == norm || it.labelKo == trimmed || it.labelEn.equals(trimmed, ignoreCase = true)
            }
        }
    }
}

/**
 * NOCT Design Specification v2.1 §5.2 — 플레이어 전용 추상 광학 대기 6종 (`OFF` + 활성 6종).
 * - 보관함 `분위기별 모음`의 60종 [MoodEffectTheme] AI 가사 감성 분류 엔진은 100% 보존하고,
 *   재생 화면 시각 연출은 구상적 쇼 요소 없이 6개의 순수 추상 광학 대기(최대 알파 `0.18f..0.25f`)로만 매핑합니다.
 */
enum class PlayerAtmosphereEffect(
    val labelKo: String,
    val labelEn: String,
    val subtitleKo: String,
    val subtitleEn: String,
) {
    OFF("없음", "Off", "이펙트 끄기", "Effect off"),
    GLASS_RAIN("유리창 빗방울", "Glass Rain", "외곽 유리면을 흐르는 빗방울 궤적", "Slow raindrop trails on outer glass"),
    FINE_DUST("극세사 부유", "Fine Dust", "3중 심도로 흐르는 미세 입자", "3-tier DOF fine drifting particles"),
    WARM_CANDLELIGHT("촛불 온기", "Warm Candlelight", "가장자리의 앰버·로즈 보케와 플리커", "Warm edge amber bokeh & flicker"),
    SILK_VEIL("실크 광막", "Silk Veil", "앨범 뒤편을 느리게 횡단하는 유체 광막", "Slow fluid silk veil behind art"),
    ANALOG_FILM("아날로그 필름", "Analog Film", "미세 그레인 · 더스트 · 모서리 라이트 리크", "Fine grain, dust & edge light leak"),
    OPTICAL_SHIMMER("아나모픽 광택", "Optical Shimmer", "얇은 수평 아나모픽 플레어와 미세 글린트", "Thin horizontal flare & micro glints");

    val label: String
        get() = com.prism.music.trBi(labelKo, labelEn)

    val subtitle: String
        get() = com.prism.music.trBi(subtitleKo, subtitleEn)

    val isActive: Boolean
        get() = this != OFF

    companion object {
        val ACTIVE_EFFECTS: List<PlayerAtmosphereEffect> = listOf(
            GLASS_RAIN,
            FINE_DUST,
            WARM_CANDLELIGHT,
            SILK_VEIL,
            ANALOG_FILM,
            OPTICAL_SHIMMER,
        )

        /** 60종 AI 분위기 분류 결과를 v2.1 6종 순수 추상 광학 대기로 완전 매핑 (누락 없음). */
        fun fromMoodTheme(theme: MoodEffectTheme): PlayerAtmosphereEffect = when (theme) {
            // 1. Glass Rain (비, 도시비, 이별, 폭풍, 카페 등) — 8종
            MoodEffectTheme.RAIN,
            MoodEffectTheme.CITY_RAIN,
            MoodEffectTheme.BREAKUP,
            MoodEffectTheme.STORM,
            MoodEffectTheme.THUNDER_CLOUD,
            MoodEffectTheme.COFFEE_CAFE,
            MoodEffectTheme.CHERRY_WINE,
            MoodEffectTheme.WATER_RIPPLE,
            -> GLASS_RAIN

            // 2. Fine Dust (눈, 겨울, 밤하늘, 우주, 유성우, 성탄 등) — 12종
            MoodEffectTheme.SNOW,
            MoodEffectTheme.BLIZZARD,
            MoodEffectTheme.WINTER,
            MoodEffectTheme.SNOWY_NIGHT,
            MoodEffectTheme.NIGHT_SKY,
            MoodEffectTheme.COSMIC_DUST,
            MoodEffectTheme.SPACE,
            MoodEffectTheme.METEOR_SHOWER,
            MoodEffectTheme.MOONLIGHT,
            MoodEffectTheme.DANDELION,
            MoodEffectTheme.FIREFLY,
            MoodEffectTheme.ANIME_MAGIC,
            -> FINE_DUST

            // 3. Warm Candlelight (사랑, 촛불, 풍등, 불꽃, 노을, 재즈바 등) — 11종
            MoodEffectTheme.LOVE,
            MoodEffectTheme.CANDLELIGHT,
            MoodEffectTheme.LANTERN,
            MoodEffectTheme.FIRE,
            MoodEffectTheme.FIREWORKS,
            MoodEffectTheme.FIRE_SPARKS,
            MoodEffectTheme.SUNSET,
            MoodEffectTheme.GOLDEN_HOUR,
            MoodEffectTheme.DAWN,
            MoodEffectTheme.ROSE,
            MoodEffectTheme.GOLD_LUXURY,
            -> WARM_CANDLELIGHT

            // 4. Silk Veil (바다, 호수, 심해, 오로라, 꿈, 안개, 구름 등) — 12종
            MoodEffectTheme.OCEAN,
            MoodEffectTheme.UNDERWATER,
            MoodEffectTheme.MIDNIGHT_OCEAN,
            MoodEffectTheme.AURORA,
            MoodEffectTheme.DREAM,
            MoodEffectTheme.MIST_FOG,
            MoodEffectTheme.CLOUD_SKY,
            MoodEffectTheme.PASTEL_CLOUDS,
            MoodEffectTheme.FOREST,
            MoodEffectTheme.BAMBOO_WIND,
            MoodEffectTheme.BUTTERFLY,
            MoodEffectTheme.PAPER_PLANE,
            -> SILK_VEIL

            // 5. Analog Film (레트로, 바이닐, 가을, 사막, 붉은 달 등) — 5종
            MoodEffectTheme.NOSTALGIA,
            MoodEffectTheme.VINYL_LOUNGE,
            MoodEffectTheme.AUTUMN,
            MoodEffectTheme.DESERT,
            MoodEffectTheme.BLOOD_MOON,
            -> ANALOG_FILM

            // 6. Optical Shimmer (사이버, 네온, 드라이브, 프리즘, 봄·여름·벚꽃 등) — 12종
            MoodEffectTheme.CYBER,
            MoodEffectTheme.NEON_CITY,
            MoodEffectTheme.MIDNIGHT_DRIVE,
            MoodEffectTheme.CRYSTAL_PRISM,
            MoodEffectTheme.RAINBOW,
            MoodEffectTheme.SPRING,
            MoodEffectTheme.SUMMER,
            MoodEffectTheme.CHERRY_BLOSSOM,
            MoodEffectTheme.WISTERIA,
            MoodEffectTheme.SUNFLOWER,
            MoodEffectTheme.SUN_GLINT,
            MoodEffectTheme.CLUB,
            -> OPTICAL_SHIMMER
        }

        fun fromKey(raw: String?): PlayerAtmosphereEffect? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            val norm = trimmed.uppercase()
            return entries.firstOrNull {
                it.name == norm || it.labelKo == trimmed || it.labelEn.equals(trimmed, ignoreCase = true)
            }
        }

        /** Safely migrates legacy v2.0 5-mode keys and 60-theme keys onto the v2.1 6 optical engines. */
        fun fromStoredOrLegacy(raw: String?): PlayerAtmosphereEffect? {
            fromKey(raw)?.let { return it }
            val norm = raw?.trim()?.uppercase() ?: return null
            return when (norm) {
                "RAIN_STREAK", "GLASS_RAINDROP" -> GLASS_RAIN
                "SOFT_SNOW_DOF", "STARDUST_VEIL" -> FINE_DUST
                "DREAM_VEIL" -> SILK_VEIL
                else -> MoodEffectTheme.fromKey(raw)?.let(::fromMoodTheme)
            }
        }
    }
}

data class MoodMatchResult(
    val theme: MoodEffectTheme,
    val keyword: String,
    val source: String,
    val reason: String = "",
)

data class MoodCollectionEntry(
    val songId: String,
    val theme: MoodEffectTheme,
    val title: String,
    val artistText: String,
    val thumbnail: String?,
    val durationSec: Int,
    val keyword: String,
    val source: String,
    val updatedAt: Long,
)

/**
 * AI 가사 분석 + 다국어 키워드·후렴 가중·감성 분류 기반 60종 곡 분위기 자동 매칭 이펙트 엔진.
 */
object CustomMoodEffects {
    const val CACHE_DIR_NAME = "ai_mood_effect_cache"
    private const val CACHE_VERSION = "v4"
    private const val RESOLVED_INDEX_FILE = "resolved_moods.json"

    /** 재생 화면 분위기 이펙트가 현재 실제로 보이고 있는지(0f..1f) — 베이스 모드 흰 빛 대체용. */
    @Volatile
    var activeVisualPresence: Float = 0f

    private val _activeMoodFlow = MutableStateFlow<MoodMatchResult?>(null)
    val activeMoodFlow: StateFlow<MoodMatchResult?> = _activeMoodFlow

    private val _activeCustomRecipeFlow = MutableStateFlow<MoodVfxRecipe?>(null)
    val activeCustomRecipeFlow: StateFlow<MoodVfxRecipe?> = _activeCustomRecipeFlow

    private val _noLyricsAccentFlow = MutableStateFlow(false)
    val noLyricsAccentFlow: StateFlow<Boolean> = _noLyricsAccentFlow

    private val _moodCollectionsVersion = MutableStateFlow(0)
    val moodCollectionsVersion: StateFlow<Int> = _moodCollectionsVersion

    private val _activeAtmosphereFlow = MutableStateFlow(PlayerAtmosphereEffect.OFF)
    val activeAtmosphereFlow: StateFlow<PlayerAtmosphereEffect> = _activeAtmosphereFlow

    private val overlayPauseLock = Any()
    private var overlayPauseCount = 0
    private val _overlayPausedFlow = MutableStateFlow(false)
    /** 읽기용 모달 시트(AI 해석·댓글·옵션)가 화면을 덮은 동안 배경 이펙트·비주얼라이저 루프를 일시 정지합니다. */
    val overlayPausedFlow: StateFlow<Boolean> = _overlayPausedFlow

    /** HazeSource DrawModifierNode가 매 프레임 실시간 입자 위치를 다시 캡처하도록 그리기 단계에서만 읽는 틱. */
    internal val playerBackdropTick = mutableLongStateOf(0L)
    internal val globalBackdropTick = mutableLongStateOf(0L)

    fun pushOverlayPause() {
        synchronized(overlayPauseLock) {
            overlayPauseCount++
            _overlayPausedFlow.value = overlayPauseCount > 0
        }
    }

    fun popOverlayPause() {
        synchronized(overlayPauseLock) {
            overlayPauseCount = (overlayPauseCount - 1).coerceAtLeast(0)
            _overlayPausedFlow.value = overlayPauseCount > 0
        }
    }

    private const val INDEX_PERSIST_DEBOUNCE_MS = 1_500L
    private val indexIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val indexPersistLock = Any()
    private val indexDiskLock = Any()
    private var indexPersistJob: Job? = null
    private val indexLock = Any()
    private val resolvedIndex = LinkedHashMap<String, MoodCollectionEntry>()
    @Volatile private var indexLoaded = false
    @Volatile private var legacySynced = false
    @Volatile private var lastSyncedSignature: String? = null

    @Volatile
    var resolvedSongId: String? = null

    @Volatile
    var resolvedOverride: String = ""

    fun markResolved(songId: String?, overrideKey: String) {
        resolvedSongId = songId
        resolvedOverride = overrideKey
    }

    /**
     * 플레이어 배경 설정과 밝기(배경 보이기) 슬라이더에 따라 어두운 배경 보존 강도(0f..1f)를 계산합니다.
     * - 순수 검정(BLACK) 및 어둡게 내린 BLUR/APPEARANCE 배경에서는 0.70..1.0f를 반환해
     *   분위기 이펙트가 배경을 밝히지 않고 파티클·광점만 선명하게 떠오르도록 보정합니다.
     */
    fun computePlayerDarkBackdropStrength(
        background: com.prism.music.data.prefs.PlayerBackground,
        backdropShow: Float,
        isDarkTheme: Boolean,
        albumColors: List<Color> = emptyList(),
    ): Float {
        val paletteDarkness = if (albumColors.isNotEmpty()) {
            var sum = 0f
            var count = 0
            for (col in albumColors) {
                if (col != Color.Unspecified) {
                    sum += col.luminance().coerceIn(0f, 1f)
                    count++
                }
            }
            if (count > 0) {
                val avgLuma = sum / count
                ((0.46f - avgLuma) / 0.46f).coerceIn(0f, 1f).pow(1.15f) * 0.86f
            } else {
                0f
            }
        } else {
            0f
        }
        return when (background) {
            com.prism.music.data.prefs.PlayerBackground.BLACK -> 1.0f
            com.prism.music.data.prefs.PlayerBackground.BLUR,
            com.prism.music.data.prefs.PlayerBackground.APPEARANCE -> {
                val blackout = com.prism.music.ui.player.backdropBlackout(backdropShow)
                val dimFromShow = (1f - backdropShow.coerceIn(0f, 1f)) * 0.78f
                val base = maxOf(blackout, dimFromShow)
                val paletteContrib = paletteDarkness * (1f - backdropShow.coerceIn(0f, 1f) * 0.65f)
                maxOf(base, paletteContrib).coerceIn(0f, 1f)
            }
            com.prism.music.data.prefs.PlayerBackground.THEME,
            com.prism.music.data.prefs.PlayerBackground.GRADIENT -> {
                val base = if (isDarkTheme) 0.55f else 0f
                maxOf(base, paletteDarkness * 0.90f).coerceIn(0f, 1f)
            }
            com.prism.music.data.prefs.PlayerBackground.MESH -> {
                maxOf(0.28f, paletteDarkness).coerceIn(0f, 1f)
            }
            com.prism.music.data.prefs.PlayerBackground.WHITE -> 0f
        }
    }

    fun clearActiveMood() {
        resolvedSongId = null
        resolvedOverride = ""
        _activeMoodFlow.value = null
        _activeCustomRecipeFlow.value = null
        _noLyricsAccentFlow.value = false
        _activeAtmosphereFlow.value = PlayerAtmosphereEffect.OFF
    }

    fun updateActiveAtmosphere(atmosphere: PlayerAtmosphereEffect) {
        _activeAtmosphereFlow.value = atmosphere
    }

    fun updateActiveCustomRecipe(recipe: MoodVfxRecipe?) {
        _activeCustomRecipeFlow.value = recipe
    }

    fun setNoLyricsAccentMode(active: Boolean) {
        _noLyricsAccentFlow.value = active
        if (!active) _activeCustomRecipeFlow.value = null
    }

    private val memCache = object : LinkedHashMap<String, MoodMatchResult>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MoodMatchResult>?) = size > 96
    }
    private val cacheWriteCounter = java.util.concurrent.atomic.AtomicInteger(0)

    private data class KeywordRule(
        val theme: MoodEffectTheme,
        val strongWords: List<String>,
        val normalWords: List<String>,
        val specificityBonus: Int = 0,
    )

    private val KEYWORD_RULES = listOf(
        KeywordRule(
            MoodEffectTheme.SNOWY_NIGHT,
            strongWords = listOf("크리스마스", "성탄절", "화이트 크리스마스", "징글벨", "산타클로스", "크리스마스 이브", "クリスマス", "聖夜", "ジングルベル", "christmas", "xmas", "silent night", "santa"),
            normalWords = listOf("트리", "캐롤", "선물", "이브", "종소리", "눈 오는 밤", "winter wonderland", "carol", "mistletoe"),
        ),
        KeywordRule(
            MoodEffectTheme.CHERRY_BLOSSOM,
            strongWords = listOf("벚꽃", "사쿠라", "꽃비", "桜", "さくら", "sakura", "cherry blossom", "cherry blossoms"),
            normalWords = listOf("꽃잎", "흩날리", "꽃잎이", "花びら", "petal", "petals"),
        ),
        KeywordRule(
            MoodEffectTheme.FIREWORKS,
            strongWords = listOf("불꽃놀이", "폭죽", "팡파레", "花火", "打ち上げ花火", "firework", "fireworks"),
            normalWords = listOf("축제", "페스티벌", "파티", "祭り", "festival", "celebration"),
        ),
        KeywordRule(
            MoodEffectTheme.BUTTERFLY,
            strongWords = listOf("나비", "호접몽", "나비처럼", "나비가", "날갯짓", "蝶々", "胡蝶", "butterfly", "butterflies", "monarch"),
            normalWords = listOf("번데기", "팔랑", "날개짓", "蝶", "ちょう", "flutter", "wings"),
        ),
        KeywordRule(
            MoodEffectTheme.LANTERN,
            strongWords = listOf("풍등", "등불", "청사초롱", "촛불", "초롱불", "ランタン", "灯篭", "提灯", "sky lantern", "lantern", "lanterns"),
            normalWords = listOf("등불이", "작은 불빛", "소원을 빌", "candlelight", "candle", "wishing light"),
        ),
        KeywordRule(
            MoodEffectTheme.ANIME_MAGIC,
            strongWords = listOf("마법", "마법진", "마법처럼", "주문", "마녀", "판타지", "아르카나", "魔法", "呪文", "魔力", "magic", "magical", "arcane", "witchcraft"),
            normalWords = listOf("기적", "요술", "신비한", "마력", "spell", "enchant", "wizard", "sorcery"),
        ),
        KeywordRule(
            MoodEffectTheme.BLOOD_MOON,
            strongWords = listOf("붉은 달", "블러드문", "월식", "개기월식", "뱀파이어", "핏빛", "紅い月", "ブラッドムーン", "月食", "blood moon", "eclipse", "vampire"),
            normalWords = listOf("그림자", "어둠 속", "심연", "붉은 밤", "影", "闇", "crimson moon", "shadow", "darkness"),
        ),
        KeywordRule(
            MoodEffectTheme.RAINBOW,
            strongWords = listOf("무지개", "프리즘", "일곱빛깔", "오색", "스펙트럼", "虹", "虹色", "プリズム", "rainbow", "prism", "over the rainbow"),
            normalWords = listOf("무지갯빛", "다채로운", "일곱 색", "multicolor", "spectrum"),
        ),
        KeywordRule(
            MoodEffectTheme.GOLD_LUXURY,
            strongWords = listOf("다이아몬드", "황금", "왕관", "크라운", "황금빛", "골드", "찬란", "ダイヤモンド", "黄金", "王冠", "diamond", "diamonds", "golden", "crown", "luxury"),
            normalWords = listOf("보석", "반짝이는 금", "티아라", "빛나", "gold", "jewel", "treasure", "shine bright"),
        ),
        KeywordRule(
            MoodEffectTheme.COFFEE_CAFE,
            strongWords = listOf("아메리카노", "에스프레소", "카푸치노", "카페라떼", "카페", "커피", "원두", "티타임", "珈琲", "コーヒー", "カフェ", "coffee", "espresso", "cafe", "latte", "cappuccino"),
            normalWords = listOf("라떼", "홍차", "찻잔", "로파이", "따뜻한 잔", "喫茶", "tea time", "lo-fi", "lofi"),
        ),
        KeywordRule(
            MoodEffectTheme.MIDNIGHT_DRIVE,
            strongWords = listOf("새벽 드라이브", "드라이브", "고속도로", "헤드라이트", "백미러", "차창", "와이퍼", "深夜ドライブ", "高速道路", "midnight drive", "highway", "headlight", "headlights"),
            normalWords = listOf("핸들", "액셀", "밤길", "아스팔트", "ドライブ", "夜道", "driving", "rearview", "cruising"),
        ),
        KeywordRule(
            MoodEffectTheme.CHERRY_WINE,
            strongWords = listOf("와인", "샴페인", "재즈", "칵테일", "위스키", "버건디", "체리와인", "ワイン", "シャンパン", "ジャズ", "cherry wine", "champagne", "whiskey", "cocktail", "jazz"),
            normalWords = listOf("바텐더", "취해", "건배", "라운지", "벨벳 밤", "bar", "lounge", "tipsy", "red wine"),
        ),
        KeywordRule(
            MoodEffectTheme.UNDERWATER,
            strongWords = listOf("아쿠아리움", "수족관", "해파리", "심해", "산호초", "인어", "물고기", "水族館", "クラゲ", "深海", "aquarium", "jellyfish", "underwater", "coral", "mermaid"),
            normalWords = listOf("바닷속", "잠수", "유영", "숨을 참", "deep sea", "submerged", "dolphin"),
        ),
        KeywordRule(
            MoodEffectTheme.WATER_RIPPLE,
            strongWords = listOf("물결", "잔물결", "파문", "호수", "연못", "연꽃", "윤슬", "수면", "波紋", "湖", "水面", "ripple", "ripples", "lake", "pond", "lotus"),
            normalWords = listOf("강물", "흐르는 물", "비친 모습", "맑은 물", "river", "stream", "reflection"),
        ),
        KeywordRule(
            MoodEffectTheme.CLOUD_SKY,
            strongWords = listOf("파란 하늘", "푸른 하늘", "뭉게구름", "비행운", "비행기", "구름 위", "청명", "青空", "ひこうき雲", "入道雲", "blue sky", "clear sky", "contrail", "above the clouds"),
            normalWords = listOf("하늘을 보", "흰 구름", "맑은 하늘", "구름", "雲", "空", "sky", "clouds", "airplane"),
        ),
        KeywordRule(
            MoodEffectTheme.SUNFLOWER,
            strongWords = listOf("해바라기", "민들레", "코스모스", "들꽃", "꽃밭", "유채꽃", "ひまわり", "たんぽぽ", "花畑", "sunflower", "dandelion", "wildflower", "meadow"),
            normalWords = listOf("꽃이 피", "들판", "노란 꽃", "화원", "blooming", "flower field", "daisy"),
        ),
        KeywordRule(
            MoodEffectTheme.AURORA,
            strongWords = listOf("오로라", "극광", "빛의 커튼", "オーロラ", "極光", "aurora", "northern lights"),
            normalWords = listOf("북극", "영롱한 빛", "극지방", "polar"),
        ),
        KeywordRule(
            MoodEffectTheme.SPACE,
            strongWords = listOf("은하계", "블랙홀", "무중력", "우주선", "행성", "성운", "코스모스", "宇宙", "惑星", "星雲", "cosmos", "spaceship", "planet", "nebula", "zero gravity"),
            normalWords = listOf("우주", "궤도", "소행성", "space", "universe", "orbit", "gravity", "astronaut"),
        ),
        KeywordRule(
            MoodEffectTheme.MOONLIGHT,
            strongWords = listOf("보름달", "초승달", "달빛", "월광", "満月", "三日月", "月明かり", "月光", "moonlight", "full moon", "crescent"),
            normalWords = listOf("달님", "은빛 달", "둥근 달", "月", "moon", "lunar"),
        ),
        KeywordRule(
            MoodEffectTheme.CYBER,
            strongWords = listOf("사이버", "글리치", "매트릭스", "신스웨이브", "홀로그램", "サイバー", "グリッチ", "cyberpunk", "cyber", "glitch", "matrix", "hologram"),
            normalWords = listOf("디지털", "가상세계", "시뮬레이션", "인공지능", "デジタル", "digital", "virtual", "synthwave"),
        ),
        KeywordRule(
            MoodEffectTheme.CLUB,
            strongWords = listOf("미러볼", "댄스플로어", "스테이지", "클럽", "디스코", "ディスコ", "クラブ", "disco", "dance floor", "nightclub", "spotlight"),
            normalWords = listOf("춤춰", "춤을 춰", "댄스", "리듬", "그루브", "비트", "ダンス", "踊", "dance", "club", "groove", "rhythm"),
        ),
        KeywordRule(
            MoodEffectTheme.ROSE,
            strongWords = listOf("장미", "장미꽃", "붉은 장미", "장미 가시", "薔薇", "バラ", "rose", "roses", "crimson rose", "scarlet"),
            normalWords = listOf("가시", "매혹", "유혹", "벨벳", "루비", "붉게 물든", "velvet", "thorn", "ruby", "crimson"),
        ),
        KeywordRule(
            MoodEffectTheme.DESERT,
            strongWords = listOf("사막", "신기루", "오아시스", "모래바람", "모래언덕", "砂漠", "蜃気楼", "desert", "mirage", "oasis", "sandstorm"),
            normalWords = listOf("모래", "황야", "열기", "협곡", "砂", "sand", "dune", "canyon"),
        ),
        KeywordRule(
            MoodEffectTheme.FOREST,
            strongWords = listOf("나무들", "숲속", "울창한 숲", "나뭇잎", "피톤치드", "木々", "木漏れ日", "深い森", "forest", "woodland", "canopy"),
            normalWords = listOf("숲", "나무", "초록빛", "풀잎", "산책길", "森", "緑", "木の葉", "woods", "trees", "nature", "leaves"),
        ),
        KeywordRule(
            MoodEffectTheme.DAWN,
            strongWords = listOf("새벽녁", "여명", "동트기", "해돋이", "일출", "아침안개", "이른 아침", "夜明け", "朝焼け", "黎明", "dawn", "sunrise", "daybreak", "first light"),
            normalWords = listOf("새벽", "첫빛", "동이 트", "이슬", "아침 햇살", "morning mist", "early morning"),
        ),
        KeywordRule(
            MoodEffectTheme.NOSTALGIA,
            strongWords = listOf("추억", "필름카메라", "폴라로이드", "카세트테이프", "옛 사진", "아날로그", "思い出", "懐かしい", "レトロ", "nostalgia", "polaroid", "vintage", "retro"),
            normalWords = listOf("어린시절", "옛날", "기억", "앨범", "필름", "흑백", "memory", "memories", "film", "photograph", "yesterday"),
        ),
        KeywordRule(
            MoodEffectTheme.STORM,
            strongWords = listOf("천둥", "번개", "벼락", "폭풍", "태풍", "폭우", "雷", "稲妻", "嵐", "thunder", "lightning", "thunderstorm"),
            normalWords = listOf("바람이 몰아", "소용돌이", "storm", "tempest", "hurricane"),
        ),
        KeywordRule(
            MoodEffectTheme.RAIN,
            strongWords = listOf("빗소리", "빗물", "소나기", "장마", "우산", "이슬비", "가랑비", "雨音", "梅雨", "傘", "raindrop", "raindrops", "drizzle"),
            normalWords = listOf("비가 ", "비가내", "비 내리", "비에 젖", "비처럼", "아메", "雨", "rain", "rainy", "pouring"),
        ),
        KeywordRule(
            MoodEffectTheme.SNOW,
            strongWords = listOf("첫눈", "함박눈", "눈꽃", "눈송이", "설원", "눈이 내", "눈사람", "粉雪", "吹雪", "snowfall", "snowflake", "snowflakes"),
            normalWords = listOf("하얀 눈", "흰 눈", "설경", "雪", "ゆき", "snow", "snowing", "snowy"),
        ),
        KeywordRule(
            MoodEffectTheme.NIGHT_SKY,
            strongWords = listOf("밤하늘", "은하수", "별똥별", "유성", "별빛", "별자리", "夜空", "星空", "銀河", "流れ星", "night sky", "starlight", "milky way"),
            normalWords = listOf("새벽별", "밤의 별", "어둔 하늘", "별이 빛", "星", "starry", "stars", "galaxy", "constellation"),
        ),
        KeywordRule(
            MoodEffectTheme.OCEAN,
            strongWords = listOf("바닷가", "파도", "해변", "수평선", "백사장", "바닷물", "모래사장", "砂浜", "海辺", "波音", "ocean", "waves", "seashore"),
            normalWords = listOf("바다", "항해", "푸른 물", "海", "波", "sea", "beach", "tide", "surf"),
        ),
        KeywordRule(
            MoodEffectTheme.SUNSET,
            strongWords = listOf("노을", "석양", "황혼", "해질녘", "붉은 하늘", "夕焼け", "夕暮れ", "黄昏", "sunset", "twilight", "dusk"),
            normalWords = listOf("저녁놀", "해가 지", "저무는", "golden hour", "horizon"),
        ),
        KeywordRule(
            MoodEffectTheme.FIREFLY,
            strongWords = listOf("반딧불", "반딧불이", "개똥벌레", "蛍", "ほたる", "firefly", "fireflies"),
            normalWords = listOf("반짝이는 숲", "요정", "마법 같은", "동화 속", "fairytale", "enchanted", "glowing"),
        ),
        KeywordRule(
            MoodEffectTheme.NEON_CITY,
            strongWords = listOf("네온", "네온사인", "야경", "가로등", "미드나잇", "ネオン", "夜景", "都会", "neon", "skyline", "city lights"),
            normalWords = listOf("도시", "빌딩", "새벽 거리", "전광판", "街灯", "midnight", "downtown"),
        ),
        KeywordRule(
            MoodEffectTheme.SPRING,
            strongWords = listOf("봄바람", "봄날", "새봄", "꽃바람", "새싹", "春風", "春の日", "springtime"),
            normalWords = listOf("봄이 ", "봄은 ", "봄의 ", "따스한", "꽃봉오리", "산들바람", "春", "spring", "breeze", "bloom"),
        ),
        KeywordRule(
            MoodEffectTheme.SUMMER,
            strongWords = listOf("한여름", "뜨거운 태양", "여름밤", "여름날", "아이스", "真夏", "summertime"),
            normalWords = listOf("여름", "태양", "햇살", "청량", "선풍기", "夏", "太陽", "summer", "sunshine", "sunny"),
        ),
        KeywordRule(
            MoodEffectTheme.AUTUMN,
            strongWords = listOf("가을", "낙엽", "단풍", "갈대", "은행나무", "紅葉", "落ち葉", "枯葉", "autumn", "fall leaves"),
            normalWords = listOf("쓸쓸한 바람", "낙엽이", "붉은 잎", "秋", "あき", "september", "october"),
        ),
        KeywordRule(
            MoodEffectTheme.WINTER,
            strongWords = listOf("한겨울", "입김", "빙하", "고드름", "서리", "겨울밤", "真冬", "frost"),
            normalWords = listOf("겨울", "추위", "얼음", "시린", "찬 바람", "冬", "ふゆ", "winter", "december", "freezing"),
        ),
        KeywordRule(
            MoodEffectTheme.FIRE,
            strongWords = listOf("화염", "불길", "불꽃", "타올라", "불태워", "잿더미", "炎", "燃え", "inferno", "wildfire"),
            normalWords = listOf("불타", "뜨겁게", "열정", "불씨", "火花", "fire", "flame", "burn", "burning", "blaze"),
        ),
        KeywordRule(
            MoodEffectTheme.BREAKUP,
            strongWords = listOf("이별", "헤어짐", "헤어져", "이별하", "실연", "미련", "別れ", "失恋", "heartbreak", "breakup"),
            normalWords = listOf("눈물", "그리움", "그리워", "외로움", "혼자", "떠나간", "슬픔", "안녕", "涙", "寂しい", "lonely", "tears", "goodbye", "miss you"),
        ),
        KeywordRule(
            MoodEffectTheme.LOVE,
            strongWords = listOf("사랑해", "사랑하", "첫사랑", "고백", "로맨스", "심장박동", "愛してる", "大好き", "恋心", "fall in love"),
            normalWords = listOf("사랑", "설렘", "두근거", "연인", "키스", "포옹", "마음속", "愛", "恋", "好き", "love", "darling", "romance", "heartbeat", "sweetheart"),
        ),
        KeywordRule(
            MoodEffectTheme.DREAM,
            strongWords = listOf("몽환", "백일몽", "꿈결", "꿈속", "유영", "幻想", "夢の中", "daydream", "floating"),
            normalWords = listOf("꿈", "환상", "날개", "하늘을 날", "천사", "夢", "翼", "dream", "fantasy", "angel"),
        ),
        // 신규 18종 분위기 테마 키워드 규칙 (구체적 이미지에 specificityBonus 부여)
        KeywordRule(
            MoodEffectTheme.METEOR_SHOWER,
            strongWords = listOf("유성우", "별똥별", "유성", "떨어지는 별", "流星群", "流れ星", "meteor", "shooting star", "falling star"),
            normalWords = listOf("소원을 빌", "별이 떨어", "별이 쏟아", "밤하늘을 가르", "願い事", "comet", "wish upon"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.BLIZZARD,
            strongWords = listOf("눈보라", "폭설", "설원", "혹한", "눈폭풍", "吹雪", "大雪", "blizzard", "snowstorm", "whiteout"),
            normalWords = listOf("얼어붙", "매서운 바람", "눈이 몰아", "凍える", "frozen wind", "freezing snow"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.MIST_FOG,
            strongWords = listOf("물안개", "새벽안개", "안개 속", "안개가 낀", "짙은 안개", "朝霧", "濃霧", "mist", "foggy", "haze"),
            normalWords = listOf("안개", "뿌연", "희미한", "흐릿한", "霧", "霞", "fog", "blurry", "veil"),
            specificityBonus = 1,
        ),
        KeywordRule(
            MoodEffectTheme.CANDLELIGHT,
            strongWords = listOf("촛불", "벽난로", "촛농", "양초", "장작불", "ろうそく", "キャンドル", "暖炉", "candlelight", "fireplace"),
            normalWords = listOf("온기", "따스한 빛", "작은 불빛", "포근한 밤", "灯火", "candle", "hearth", "warm glow"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.DANDELION,
            strongWords = listOf("민들레", "홀씨", "민들레 홀씨", "たんぽぽ", "綿毛", "dandelion", "dandelion seeds"),
            normalWords = listOf("솜털", "바람에 날려", "흩날려 가", "피어나는 들꽃", "ふわり", "fluff", "drifting seed"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.CITY_RAIN,
            strongWords = listOf("밤비", "빗길", "네온 비", "비 오는 밤거리", "젖은 아스팔트", "雨の街", "夜雨", "city rain", "rainy night", "wet street"),
            normalWords = listOf("가로등 아래 비", "우산 속 거리", "창밖 빗물", "네온사인 비", "ネオンと雨", "rainy city", "puddle"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.SUN_GLINT,
            strongWords = listOf("윤슬", "물빛", "반짝이는 물결", "수면 위 햇살", "水面", "きらめき", "sun glint", "water shimmer", "sparkling water"),
            normalWords = listOf("빛나는 바다", "햇살이 부서", "잔잔히 빛나", "波光", "glittering sea", "sunlit waves"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.COSMIC_DUST,
            strongWords = listOf("은하수", "성간", "별먼지", "은하", "성단", "天の川", "星屑", "銀河", "milky way", "stardust", "nebula"),
            normalWords = listOf("수억 개의 별", "별빛이 쏟아", "우주의 먼지", "星々", "galaxy", "constellation", "starlight"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.CRYSTAL_PRISM,
            strongWords = listOf("크리스탈", "유리구슬", "수정", "프리즘 빛", "유리조각", "クリスタル", "結晶", "ガラス玉", "crystal", "prism", "glass shard"),
            normalWords = listOf("투명한 빛", "굴절", "반짝이는 유리", "透明", "refract", "shimmering glass", "diamond light"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.GOLDEN_HOUR,
            strongWords = listOf("골든아워", "오후 햇살", "창가 햇빛", "황금빛 노을", "golden hour", "afternoon sun", "amber light"),
            normalWords = listOf("따스한 햇살", "주황빛 하늘", "늦은 오후", "긴 그림자", "夕陽", "日差し", "warm sunlight", "sunbeam"),
            specificityBonus = 1,
        ),
        KeywordRule(
            MoodEffectTheme.PAPER_PLANE,
            strongWords = listOf("종이비행기", "비행기 표", "여행을 떠나", "紙飛行機", "paper plane", "paper airplane"),
            normalWords = listOf("떠나자", "여행", "공항", "하늘을 날아", "멀리 날아", "旅立ち", "飛行機", "journey", "take flight", "wanderlust"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.VINYL_LOUNGE,
            strongWords = listOf("바이닐", "턴테이블", "LP판", "레코드판", "축음기", "レコード", "ターンテーブル", "vinyl", "turntable", "gramophone"),
            normalWords = listOf("LP", "레코드", "어쿠스틱", "재즈 라운지", "지지직", "바늘이 돌", "analog", "lofi", "lo-fi", "cassette"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.THUNDER_CLOUD,
            strongWords = listOf("먹구름", "비구름", "소나기 전", "어두운 구름", "暗雲", "雨雲", "thundercloud", "dark clouds", "overcast"),
            normalWords = listOf("흐린 하늘", "잿빛 하늘", "우중충", "먹먹한 하늘", "曇り空", "heavy sky", "grey clouds", "gloomy"),
            specificityBonus = 1,
        ),
        KeywordRule(
            MoodEffectTheme.WISTERIA,
            strongWords = listOf("등나무", "라벤더", "보라꽃", "제비꽃", "라일락", "藤の花", "ラベンダー", "ライラック", "wisteria", "lavender", "lilac"),
            normalWords = listOf("보랏빛 꽃", "연보라", "꽃향기", "紫の花", "violet petals", "purple bloom"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.BAMBOO_WIND,
            strongWords = listOf("대나무", "댓잎", "대숲", "산들바람", "竹林", "笹の葉", "bamboo", "bamboo forest"),
            normalWords = listOf("청량한 바람", "초록 바람", "풀잎 소리", "솔바람", "そよ風", "青葉", "gentle breeze", "rustling leaves"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.FIRE_SPARKS,
            strongWords = listOf("스파크", "불티", "불꽃이 튀", "전율", "폭발해", "火花", "閃光", "sparks", "ignite", "wildfire", "electric shock"),
            normalWords = listOf("질주", "터져버려", "심장이 터", "아드레날린", "번쩍", "燃え上がれ", "overdrive", "adrenaline", "explosion", "voltage"),
            specificityBonus = 1,
        ),
        KeywordRule(
            MoodEffectTheme.PASTEL_CLOUDS,
            strongWords = listOf("솜사탕", "파스텔", "분홍 구름", "마시멜로", "綿あめ", "パステル", "cotton candy", "pastel clouds", "marshmallow"),
            normalWords = listOf("포근한 구름", "달콤한 하늘", "핑크빛 하늘", "몽실몽실", "ふわふわ", "fluffy clouds", "sweet sky", "soft pink"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.MIDNIGHT_OCEAN,
            strongWords = listOf("밤바다", "새벽바다", "달빛 바다", "검은 바다", "夜の海", "月の海", "midnight ocean", "midnight sea", "dark ocean"),
            normalWords = listOf("고요한 파도", "어두운 수평선", "밤의 파도", "밤 해변", "夜の波", "moonlit sea", "night waves"),
            specificityBonus = 2,
        ),
    )

    fun updateActiveMood(result: MoodMatchResult?) {
        _activeMoodFlow.value = result
    }

    fun clearMemoryCache() {
        synchronized(memCache) { memCache.clear() }
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun cacheDir(context: Context): File = File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun cacheKey(songId: String, config: AiConfig): String =
        "${CACHE_VERSION}_${md5(songId)}_${md5("${config.provider.name}_${config.model}_${config.endpoint}").take(10)}"

    private fun cleanLyricTexts(lines: List<LyricLine>): List<String> = lines.mapNotNull { line ->
        if (line.isGap) return@mapNotNull null
        val t = line.text.trim()
        if (t.isBlank() || (t.startsWith("[") && t.endsWith("]"))) null else t
    }

    fun hasActualLyrics(lines: List<LyricLine>): Boolean = cleanLyricTexts(lines).isNotEmpty()

    fun getCachedAiMatch(context: Context, songId: String): MoodMatchResult? {
        val appCtx = context.applicationContext
        val config = AiTranslationConfigStore.getConfig(appCtx)
        val key = cacheKey(songId, config)
        synchronized(memCache) { memCache[key]?.let { return it } }
        val dir = cacheDir(appCtx)
        val exactFile = File(dir, "$key.json")
        if (exactFile.exists()) {
            parseAiCacheFile(exactFile)?.let { res ->
                synchronized(memCache) { memCache[key] = res }
                return res
            }
        }
        // 모델/프로바이더 변경 후에도 같은 곡의 기존 AI 분석 캐시 파일을 재사용
        val prefix = "${CACHE_VERSION}_${md5(songId)}_"
        val altFiles = dir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        for (f in altFiles) {
            parseAiCacheFile(f)?.let { res ->
                synchronized(memCache) { memCache[key] = res }
                return res
            }
        }
        // 백업 복원 직후 등 resolvedIndex에만 남아있는 AI 판별 결과 폴백
        ensureIndexLoaded(appCtx)
        val indexed = synchronized(indexLock) { resolvedIndex[songId] }
        if (indexed != null && indexed.source.contains("AI", ignoreCase = true)) {
            val res = MoodMatchResult(
                theme = indexed.theme,
                keyword = indexed.keyword.ifBlank { indexed.theme.label },
                source = indexed.source,
                reason = "",
            )
            synchronized(memCache) { memCache[key] = res }
            return res
        }
        return null
    }

    fun localizeSource(raw: String): String = when (raw.trim()) {
        "AI 분석", "AI Analysis" -> com.prism.music.trBi("AI 분석", "AI Analysis")
        "AI 가사 분석", "AI Lyrics Analysis" -> com.prism.music.trBi("AI 가사 분석", "AI Lyrics Analysis")
        "AI · 가사 키워드", "AI · Lyrics Keywords" -> com.prism.music.trBi("AI · 가사 키워드", "AI · Lyrics Keywords")
        "가사 · 제목 키워드", "Lyrics · Title Keywords" -> com.prism.music.trBi("가사 · 제목 키워드", "Lyrics · Title Keywords")
        "감성 분위기 추론", "Mood Inference" -> com.prism.music.trBi("감성 분위기 추론", "Mood Inference")
        "가사 감성 분석", "Lyrics Sentiment" -> com.prism.music.trBi("가사 감성 분석", "Lyrics Sentiment")
        "자동 판별", "Auto-detected" -> com.prism.music.trBi("자동 판별", "Auto-detected")
        "직접 고정 선택", "Manual selection" -> com.prism.music.trBi("직접 고정 선택", "Manual selection")
        else -> raw
    }

    private fun parseAiCacheFile(file: File): MoodMatchResult? = runCatching {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@runCatching null
        val keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label }
        val reason = obj.optString("reason", "").trim()
        MoodMatchResult(theme = theme, keyword = keyword, source = com.prism.music.trBi("AI 분석", "AI Analysis"), reason = reason)
    }.getOrNull()

    private fun saveAiMatch(context: Context, key: String, song: Song, result: MoodMatchResult) {
        synchronized(memCache) { memCache[key] = result }
        val shown = SongVersions.shownOf(song)
        runCatching {
            val obj = JSONObject().apply {
                put("songId", song.id)
                put("theme", result.theme.name)
                put("keyword", result.keyword)
                put("reason", result.reason)
                put("title", shown.title)
                put("artistText", shown.artistText)
                put("thumbnail", shown.thumbnail ?: song.thumbnail ?: "")
                put("durationSec", song.durationSec)
                put("savedAt", System.currentTimeMillis())
            }
            val dir = cacheDir(context)
            CustomDiskIo.writeTextAtomic(File(dir, "$key.json"), obj.toString())
            lastSyncedSignature = null
            if ((cacheWriteCounter.incrementAndGet() and 0x1F) == 0) {
                CustomDiskIo.pruneCacheDirectory(
                    dir = dir,
                    maxFiles = 600,
                    maxTotalBytes = 8L * 1024L * 1024L,
                    fileFilter = { it.isFile && it.name.endsWith(".json") && it.name != RESOLVED_INDEX_FILE },
                )
            }
        }
        recordResolvedMood(context, song, result)
    }

    private fun ensureIndexLoaded(context: Context) {
        if (indexLoaded) return
        val appCtx = context.applicationContext
        synchronized(indexDiskLock) {
            if (indexLoaded) return
            val parsed = LinkedHashMap<String, MoodCollectionEntry>()
            val file = File(cacheDir(appCtx), RESOLVED_INDEX_FILE)
            if (file.exists()) {
                runCatching {
                    val arr = JSONArray(file.readText(Charsets.UTF_8))
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val songId = o.optString("songId").trim()
                        val theme = MoodEffectTheme.fromKey(o.optString("theme")) ?: continue
                        if (songId.isBlank()) continue
                        parsed[songId] = MoodCollectionEntry(
                            songId = songId,
                            theme = theme,
                            title = o.optString("title"),
                            artistText = o.optString("artistText"),
                            thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() },
                            durationSec = o.optInt("durationSec", 0),
                            keyword = o.optString("keyword", theme.label),
                            source = localizeSource(o.optString("source", com.prism.music.trBi("자동 판별", "Auto-detected"))),
                            updatedAt = o.optLong("updatedAt", 0L),
                        )
                    }
                }
            }
            synchronized(indexLock) {
                if (!indexLoaded) {
                    // Preserve any entries recorded in-memory while loading from disk.
                    for ((id, entry) in parsed) {
                        resolvedIndex.putIfAbsent(id, entry)
                    }
                    indexLoaded = true
                }
            }
        }
    }

    private fun writeIndexToDisk(context: Context) {
        val appCtx = context.applicationContext
        val snapshot = synchronized(indexLock) { resolvedIndex.values.toList() }
        synchronized(indexDiskLock) {
            runCatching {
                val arr = JSONArray()
                for (e in snapshot) {
                    arr.put(JSONObject().apply {
                        put("songId", e.songId)
                        put("theme", e.theme.name)
                        put("title", e.title)
                        put("artistText", e.artistText)
                        put("thumbnail", e.thumbnail ?: "")
                        put("durationSec", e.durationSec)
                        put("keyword", e.keyword)
                        put("source", e.source)
                        put("updatedAt", e.updatedAt)
                    })
                }
                CustomDiskIo.writeTextAtomic(File(cacheDir(appCtx), RESOLVED_INDEX_FILE), arr.toString())
            }
        }
    }

    /** 앱 시작 시 백그라운드 IO 스레드에서 무드 컬렉션 인덱스를 미리 적재합니다. */
    fun preloadAsync(context: Context) {
        if (indexLoaded) return
        val appCtx = context.applicationContext
        indexIoScope.launch {
            val wasLoaded = indexLoaded
            ensureIndexLoaded(appCtx)
            if (!wasLoaded && synchronized(indexLock) { resolvedIndex.isNotEmpty() }) {
                _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
            }
        }
    }

    private fun schedulePersistIndex(context: Context) {
        val appCtx = context.applicationContext
        synchronized(indexPersistLock) {
            indexPersistJob?.cancel()
            indexPersistJob = indexIoScope.launch {
                delay(INDEX_PERSIST_DEBOUNCE_MS)
                writeIndexToDisk(appCtx)
            }
        }
    }

    fun flushToDisk(context: Context) {
        val appCtx = context.applicationContext
        synchronized(indexPersistLock) {
            indexPersistJob?.cancel()
            indexPersistJob = null
        }
        ensureIndexLoaded(appCtx)
        val dir = cacheDir(appCtx)
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("${CACHE_VERSION}_") && f.name.endsWith(".json") }
        val existingIds = synchronized(indexLock) { resolvedIndex.keys.toHashSet() }
        val discovered = ArrayList<MoodCollectionEntry>()
        // 아직 resolvedIndex에 반영되지 않았더라도 자체 메타데이터를 지닌 v4_*.json 항목을 락 밖에서 파싱해 병합 보장
        files?.forEach { f ->
            runCatching {
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                val songId = obj.optString("songId").trim()
                val title = obj.optString("title").trim()
                val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@runCatching
                if (songId.isNotBlank() && songId !in existingIds && title.isNotBlank()) {
                    discovered.add(
                        MoodCollectionEntry(
                            songId = songId,
                            theme = theme,
                            title = title,
                            artistText = obj.optString("artistText"),
                            thumbnail = obj.optString("thumbnail").takeIf { it.isNotBlank() },
                            durationSec = obj.optInt("durationSec", 0),
                            keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label },
                            source = com.prism.music.trBi("AI 분석", "AI Analysis"),
                            updatedAt = obj.optLong("savedAt", f.lastModified()),
                        ),
                    )
                }
            }
        }
        if (discovered.isNotEmpty()) {
            synchronized(indexLock) {
                for (entry in discovered) {
                    resolvedIndex.putIfAbsent(entry.songId, entry)
                }
            }
        }
        writeIndexToDisk(appCtx)
    }

    fun reloadFromDisk(context: Context) {
        val appCtx = context.applicationContext
        synchronized(indexPersistLock) {
            indexPersistJob?.cancel()
            indexPersistJob = null
        }
        synchronized(indexLock) {
            resolvedIndex.clear()
            indexLoaded = false
            legacySynced = false
            lastSyncedSignature = null
        }
        ensureIndexLoaded(appCtx)
        _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
    }

    fun recordResolvedMood(context: Context, song: Song, result: MoodMatchResult) {
        if (result.source == "직접 고정 선택" || result.source == "Manual selection") return
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        val shown = SongVersions.shownOf(song)
        val now = System.currentTimeMillis()
        var changed = false
        synchronized(indexLock) {
            val existing = resolvedIndex[song.id]
            val incomingIsAi = result.source.contains("AI", ignoreCase = true)
            val existingIsAi = existing?.source?.contains("AI", ignoreCase = true) == true
            if (existing != null && existingIsAi && !incomingIsAi) {
                return
            }
            val next = MoodCollectionEntry(
                songId = song.id,
                theme = result.theme,
                title = shown.title,
                artistText = shown.artistText,
                thumbnail = shown.thumbnail ?: song.thumbnail,
                durationSec = song.durationSec.takeIf { it > 0 } ?: (existing?.durationSec ?: 0),
                keyword = result.keyword,
                source = result.source,
                updatedAt = now,
            )
            val metaChanged = existing == null ||
                existing.theme != next.theme ||
                existing.source != next.source ||
                existing.title != next.title ||
                existing.thumbnail != next.thumbnail
            resolvedIndex[song.id] = next
            if (metaChanged) {
                changed = true
            }
        }
        if (changed) {
            schedulePersistIndex(appCtx)
            _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
        }
    }

    fun removeResolvedMood(context: Context, songId: String) {
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        val removed = synchronized(indexLock) {
            val prev = resolvedIndex.remove(songId)
            prev != null
        }
        if (removed) {
            schedulePersistIndex(appCtx)
            _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
        }
    }

    fun getMoodCollectionSummaries(context: Context): List<Pair<MoodEffectTheme, List<MoodCollectionEntry>>> {
        val appCtx = context.applicationContext
        if (!indexLoaded) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                preloadAsync(appCtx)
            } else {
                ensureIndexLoaded(appCtx)
            }
        }
        val snapshot = synchronized(indexLock) { resolvedIndex.values.toList() }
        if (snapshot.isEmpty()) return emptyList()
        return snapshot
            .groupBy { it.theme }
            .entries
            .map { (theme, list) -> theme to list.sortedByDescending { it.updatedAt } }
            .sortedWith(
                compareByDescending<Pair<MoodEffectTheme, List<MoodCollectionEntry>>> { it.second.size }
                    .thenByDescending { it.second.firstOrNull()?.updatedAt ?: 0L },
            )
    }

    fun getSongsForMood(context: Context, theme: MoodEffectTheme): List<MoodCollectionEntry> {
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        return synchronized(indexLock) {
            resolvedIndex.values.filter { it.theme == theme }.sortedByDescending { it.updatedAt }
        }
    }

    /**
     * 주어진 곡 ID 목록에 대해 로컬에 이미 캐시된 무드 테마(resolvedIndex 또는 AI 분석 캐시)를 읽기 전용으로 조회합니다.
     * 네트워크 요청이나 AI API 호출을 절대 수행하지 않습니다.
     */
    fun getCachedMoodThemesForSongs(context: Context, songIds: Collection<String>): Map<String, MoodEffectTheme> {
        if (songIds.isEmpty()) return emptyMap()
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        val result = LinkedHashMap<String, MoodEffectTheme>(songIds.size)
        val missing = ArrayList<String>()
        synchronized(indexLock) {
            for (id in songIds) {
                if (id.isBlank()) continue
                val entry = resolvedIndex[id]
                if (entry != null) {
                    result[id] = entry.theme
                } else {
                    missing.add(id)
                }
            }
        }
        for (id in missing) {
            getCachedAiMatch(appCtx, id)?.let { result[id] = it.theme }
        }
        return result
    }

    fun hasAnyAiCacheFiles(context: Context): Boolean {
        val dir = File(context.applicationContext.filesDir, CACHE_DIR_NAME)
        if (!dir.exists()) return false
        val names = dir.list() ?: return false
        val prefix = "${CACHE_VERSION}_"
        return names.any { it.startsWith(prefix) && it.endsWith(".json") }
    }

    suspend fun syncExistingAiCaches(context: Context, knownSongs: Collection<Song>) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        if (legacySynced && knownSongs.isEmpty()) return@withContext
        val dir = cacheDir(appCtx)
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("${CACHE_VERSION}_") && f.name.endsWith(".json") }
            ?.takeIf { it.isNotEmpty() } ?: run {
            legacySynced = true
            lastSyncedSignature = "empty"
            return@withContext
        }

        var maxModified = 0L
        var fileNameXor = 0
        for (f in files) {
            val lm = f.lastModified()
            if (lm > maxModified) maxModified = lm
            fileNameXor = fileNameXor xor f.name.hashCode()
        }
        var songsXor = 0
        var songsSum = 0
        for (s in knownSongs) {
            val h = s.id.hashCode()
            songsXor = songsXor xor h
            songsSum += h
        }
        val syncSignature = "${files.size}:$maxModified:$fileNameXor:${knownSongs.size}:$songsXor:$songsSum"
        if (legacySynced && lastSyncedSignature == syncSignature) return@withContext

        data class CachedDiskMood(
            val songId: String?,
            val theme: MoodEffectTheme,
            val keyword: String,
            val savedAt: Long,
            val title: String?,
            val artistText: String,
            val thumbnail: String?,
            val durationSec: Int,
        )
        val byMd5 = HashMap<String, CachedDiskMood>(files.size)
        for (f in files) {
            ensureActive()
            val parts = f.nameWithoutExtension.split('_')
            val hash = parts.getOrNull(1)?.takeIf { it.length == 32 } ?: continue
            runCatching {
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@runCatching
                val keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label }
                val savedAt = obj.optLong("savedAt", f.lastModified())
                val songId = obj.optString("songId").trim().takeIf { it.isNotBlank() }
                val title = obj.optString("title").trim().takeIf { it.isNotBlank() }
                val artistText = obj.optString("artistText")
                val thumbnail = obj.optString("thumbnail").trim().takeIf { it.isNotBlank() }
                val durationSec = obj.optInt("durationSec", 0)
                val prev = byMd5[hash]
                if (prev == null || savedAt > prev.savedAt) {
                    byMd5[hash] = CachedDiskMood(songId, theme, keyword, savedAt, title, artistText, thumbnail, durationSec)
                }
            }
        }
        if (byMd5.isEmpty()) {
            legacySynced = true
            lastSyncedSignature = syncSignature
            return@withContext
        }

        val existingIds = synchronized(indexLock) { resolvedIndex.keys.toHashSet() }
        val songMap = HashMap<String, Song>(knownSongs.size)
        for (s in knownSongs) {
            songMap.putIfAbsent(s.id, s)
        }
        val needsHashLookup = byMd5.values.any { it.songId == null }
        val md5ToSong = if (needsHashLookup && songMap.isNotEmpty()) {
            HashMap<String, Song>(songMap.size).apply {
                for (s in songMap.values) {
                    if (s.id !in existingIds) {
                        put(md5(s.id), s)
                    }
                }
            }
        } else {
            emptyMap()
        }

        val toInsert = LinkedHashMap<String, MoodCollectionEntry>()
        for ((songMd5, cached) in byMd5) {
            val directId = cached.songId
            if (directId != null) {
                if (directId !in existingIds) {
                    val song = songMap[directId]
                    if (song != null) {
                        val shown = SongVersions.shownOf(song)
                        toInsert[song.id] = MoodCollectionEntry(
                            songId = song.id,
                            theme = cached.theme,
                            title = shown.title,
                            artistText = shown.artistText,
                            thumbnail = shown.thumbnail ?: song.thumbnail,
                            durationSec = song.durationSec,
                            keyword = cached.keyword,
                            source = com.prism.music.trBi("AI 분석", "AI Analysis"),
                            updatedAt = cached.savedAt,
                        )
                    } else if (!cached.title.isNullOrBlank()) {
                        toInsert[directId] = MoodCollectionEntry(
                            songId = directId,
                            theme = cached.theme,
                            title = cached.title,
                            artistText = cached.artistText,
                            thumbnail = cached.thumbnail,
                            durationSec = cached.durationSec,
                            keyword = cached.keyword,
                            source = com.prism.music.trBi("AI 분석", "AI Analysis"),
                            updatedAt = cached.savedAt,
                        )
                    }
                }
                continue
            }
            val matched = md5ToSong[songMd5]
            if (matched != null && matched.id !in existingIds) {
                val shown = SongVersions.shownOf(matched)
                toInsert[matched.id] = MoodCollectionEntry(
                    songId = matched.id,
                    theme = cached.theme,
                    title = shown.title,
                    artistText = shown.artistText,
                    thumbnail = shown.thumbnail ?: matched.thumbnail,
                    durationSec = matched.durationSec,
                    keyword = cached.keyword,
                    source = com.prism.music.trBi("AI 분석", "AI Analysis"),
                    updatedAt = cached.savedAt,
                )
            }
        }

        var added = false
        if (toInsert.isNotEmpty()) {
            synchronized(indexLock) {
                for ((id, entry) in toInsert) {
                    if (id !in resolvedIndex) {
                        resolvedIndex[id] = entry
                        added = true
                    }
                }
            }
        }
        if (added) {
            writeIndexToDisk(appCtx)
            _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
        }
        legacySynced = true
        lastSyncedSignature = syncSignature
    }

    private fun isAsciiWordKeyword(word: String): Boolean {
        for (i in word.indices) {
            if (word[i].code > 127) return false
        }
        return word.any { it in 'a'..'z' || it in 'A'..'Z' }
    }

    private fun isAsciiLetterAt(text: String, idx: Int): Boolean {
        if (idx < 0 || idx >= text.length) return false
        val ch = text[idx]
        return ch in 'a'..'z' || ch in 'A'..'Z'
    }

    private fun containsKeyword(haystack: String, needle: String): Boolean {
        if (haystack.isEmpty() || needle.isEmpty()) return false
        if (!isAsciiWordKeyword(needle)) return needle in haystack
        var idx = 0
        while (true) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) return false
            val end = found + needle.length
            if (!isAsciiLetterAt(haystack, found - 1) && !isAsciiLetterAt(haystack, end)) {
                return true
            }
            idx = found + 1
        }
    }

    private fun countKeywordOccurrences(haystack: String, needle: String): Int {
        if (haystack.isEmpty() || needle.isEmpty()) return 0
        val asciiWord = isAsciiWordKeyword(needle)
        var count = 0
        var idx = 0
        while (count < 6) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            val end = found + needle.length
            if (!asciiWord || (!isAsciiLetterAt(haystack, found - 1) && !isAsciiLetterAt(haystack, end))) {
                count++
                idx = end
            } else {
                idx = found + 1
            }
        }
        return count
    }

    /** 한국어 짧은 형태소 오탐 방지(예: '비밀'→'비', '이별'→'별', '눈물'→'눈') */
    private val KOREAN_FALSE_POSITIVES: Map<String, List<String>> = mapOf(
        "비" to listOf("비밀", "비교", "준비", "신비", "소비", "경비", "낭비", "비율", "비슷", "비웃", "비명", "비행", "비추", "비춰", "비켜"),
        "눈" to listOf("눈물", "눈빛", "눈동자", "눈감", "눈을 감", "눈을 떠", "눈앞", "눈치", "눈길", "눈시울", "두 눈"),
        "별" to listOf("이별", "특별", "구별", "작별", "별거", "별로", "별일"),
        "봄" to listOf("돌아봄", "바라봄", "올려봄", "내려봄"),
    )

    private fun countSafeOccurrences(haystack: String, needle: String, maxCount: Int): Int {
        if (haystack.isEmpty() || needle.isEmpty()) return 0
        val asciiWord = isAsciiWordKeyword(needle)
        val fpList = KOREAN_FALSE_POSITIVES[needle]
        var count = 0
        var idx = 0
        while (count < maxCount) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            val end = found + needle.length
            val boundaryOk = !asciiWord || (!isAsciiLetterAt(haystack, found - 1) && !isAsciiLetterAt(haystack, end))
            val notFalsePositive = fpList == null || fpList.none { fp ->
                val startCheck = (found - fp.length).coerceAtLeast(0)
                val endCheck = (end + fp.length).coerceAtMost(haystack.length)
                val window = haystack.substring(startCheck, endCheck)
                val fpIdx = window.indexOf(fp)
                fpIdx >= 0 && (startCheck + fpIdx) <= found && (startCheck + fpIdx + fp.length) >= end
            }
            if (boundaryOk && notFalsePositive) {
                count++
                idx = end
            } else {
                idx = found + 1
            }
        }
        return count
    }

    /**
     * 직설적 자연/사물 키워드가 없는 가사 곡을 위한 2단계 감성·에너지 시맨틱 분류기.
     * 가사가 있는 곡이라면 곡의 정서(따스함·그리움·에너지·몽환·청량·레트로·고독·찬란함)에 꼭 맞는 테마를 선택한다.
     */
    private fun inferSemanticMoodFallback(
        titleBlock: String,
        aiBlock: String,
        lyricsBlock: String,
    ): MoodMatchResult? {
        val allText = "$titleBlock $aiBlock $lyricsBlock"
        if (allText.trim().length < 18) return null

        data class SentimentBucket(
            val theme: MoodEffectTheme,
            val label: String,
            val cues: List<String>,
        )

        val buckets = listOf(
            SentimentBucket(
                MoodEffectTheme.FIRE_SPARKS,
                com.prism.music.trBi("강렬한 에너지", "High Energy"),
                listOf("fight", "run", "faster", "wild", "power", "crazy", "boom", "burn", "loud", "higher", "미쳐", "달려", "터져", "뜨거워", "강렬", "멈추지", "질주", "소리쳐", "燃え", "走れ"),
            ),
            SentimentBucket(
                MoodEffectTheme.CITY_RAIN,
                com.prism.music.trBi("쓸쓸한 밤 감성", "Lonely Night"),
                listOf("alone", "cry", "sorry", "hurt", "empty", "cold", "pain", "gone", "leave", "forget", "아파", "미안", "지워", "차가운", "혼자", "공허", "슬퍼", "울어", "切ない", "痛い"),
            ),
            SentimentBucket(
                MoodEffectTheme.CANDLELIGHT,
                com.prism.music.trBi("따스한 위로", "Warm Comfort"),
                listOf("warm", "hold", "stay", "home", "hug", "gentle", "soft", "safe", "beside", "always", "따뜻", "안아", "곁에", "위로", "포근", "지켜줄", "괜찮아", "머물러", "優しい", "そばに"),
            ),
            SentimentBucket(
                MoodEffectTheme.GOLDEN_HOUR,
                com.prism.music.trBi("설레는 빛", "Radiant Glow"),
                listOf("smile", "laugh", "happy", "bright", "shine", "beautiful", "today", "together", "hand", "웃어", "행복", "빛나", "아름다", "함께", "손을 잡", "눈부셔", "설레", "笑顔", "幸せ"),
            ),
            SentimentBucket(
                MoodEffectTheme.COSMIC_DUST,
                com.prism.music.trBi("몽환적 울림", "Ethereal Echo"),
                listOf("forever", "eternal", "infinity", "fade", "echo", "silence", "slow", "deep", "wonder", "영원", "아득", "깊은", "고요", "울려", "스며", "시간을 멈", "永遠", "響く"),
            ),
            SentimentBucket(
                MoodEffectTheme.VINYL_LOUNGE,
                com.prism.music.trBi("아날로그 여운", "Analog Warmth"),
                listOf("memory", "yesterday", "old", "time", "story", "letter", "song", "melody", "guitar", "기억", "어제", "시간", "편지", "노래", "멜로디", "계절", "그때", "記憶", "季節"),
            ),
            SentimentBucket(
                MoodEffectTheme.PAPER_PLANE,
                com.prism.music.trBi("자유로운 비행", "Free Flight"),
                listOf("free", "fly", "road", "way", "tomorrow", "new", "world", "far", "step", "자유", "내일", "세상", "멀리", "발걸음", "길 위", "새로운", "향해", "明日", "世界"),
            ),
            SentimentBucket(
                MoodEffectTheme.PASTEL_CLOUDS,
                com.prism.music.trBi("포근한 설렘", "Soft Flutter"),
                listOf("sweet", "cute", "pink", "candy", "sugar", "heart", "crush", "kiss", "달콤", "두근", "부드러", "향기", "좋아해", "설레는", "甘い", "ときめき"),
            ),
            SentimentBucket(
                MoodEffectTheme.MIDNIGHT_OCEAN,
                com.prism.music.trBi("깊은 밤의 여운", "Deep Midnight"),
                listOf("night", "midnight", "dark", "shadow", "secret", "breathe", "sleep", "quiet", "밤", "새벽", "어둠", "그림자", "숨결", "고요한", "잠들", "夜", "静か"),
            ),
            SentimentBucket(
                MoodEffectTheme.CRYSTAL_PRISM,
                com.prism.music.trBi("투명한 울림", "Crystal Clarity"),
                listOf("clear", "pure", "glass", "mirror", "light", "voice", "true", "miracle", "투명", "거울", "목소리", "기적", "순수", "반짝", "奇跡", "光"),
            ),
        )

        var bestBucket: SentimentBucket? = null
        var bestHits = 0
        for (b in buckets) {
            var hits = 0
            for (cue in b.cues) {
                val c = countSafeOccurrences(allText, cue, 4)
                if (c > 0) hits += c
            }
            if (hits > bestHits) {
                bestHits = hits
                bestBucket = b
            }
        }
        val chosen = bestBucket?.takeIf { bestHits >= 2 } ?: run {
            // 최소 단서조차 적은 짧은 가사라도 결정론적·부드러운 감성 테마 매핑
            val fallbackPool = arrayOf(
                MoodEffectTheme.CRYSTAL_PRISM,
                MoodEffectTheme.GOLDEN_HOUR,
                MoodEffectTheme.COSMIC_DUST,
                MoodEffectTheme.CANDLELIGHT,
                MoodEffectTheme.SUN_GLINT,
                MoodEffectTheme.PASTEL_CLOUDS,
            )
            val idx = ((titleBlock.hashCode() and 0x7FFFFFFF) % fallbackPool.size)
            return MoodMatchResult(
                theme = fallbackPool[idx],
                keyword = fallbackPool[idx].label,
                source = com.prism.music.trBi("감성 분위기 추론", "Mood Inference"),
            )
        }
        return MoodMatchResult(
            theme = chosen.theme,
            keyword = chosen.label,
            source = com.prism.music.trBi("가사 감성 분석", "Lyrics Sentiment"),
        )
    }

    fun matchByKeywords(
        context: Context,
        song: Song,
        lyricsLines: List<LyricLine>,
        translatedTitle: String? = null,
        translatedLyrics: List<String>? = null,
    ): MoodMatchResult? {
        val rawTitle = song.title.lowercase()
        val transTitle = translatedTitle.orEmpty().lowercase()
        val cachedAi = runCatching { AiSongAnalyzer.getCached(context, song.id, lyricsLines) }.getOrNull()
        val aiKeywordsBlock = buildString {
            cachedAi?.moodKeywords?.forEach { append(' ').append(it) }
            cachedAi?.oneLineSummary?.let { append(' ').append(it) }
            cachedAi?.narrativeFrame?.setting?.let { append(' ').append(it) }
        }.lowercase()

        val rawLines = cleanLyricTexts(lyricsLines).take(140)
        val allLyricLines = (rawLines + translatedLyrics.orEmpty().take(140)).map { it.lowercase() }
        val lyricsBlock = allLyricLines.joinToString("\n")

        if (rawTitle.isBlank() && transTitle.isBlank() && aiKeywordsBlock.isBlank() && lyricsBlock.isBlank()) return null

        // 후렴구(2회 이상 반복되는 가사 줄) + 도입/엔딩 핵심 줄 추출
        val lineFreq = HashMap<String, Int>()
        for (line in allLyricLines) {
            val norm = line.trim()
            if (norm.length >= 6) lineFreq[norm] = (lineFreq[norm] ?: 0) + 1
        }
        val chorusBlock = lineFreq.entries
            .filter { it.value >= 2 }
            .joinToString("\n") { it.key }
        val framingBlock = if (allLyricLines.size >= 8) {
            (allLyricLines.take(4) + allLyricLines.takeLast(4)).joinToString("\n")
        } else ""

        var bestTheme: MoodEffectTheme? = null
        var bestScore = 0f
        var bestKeyword = ""
        var bestFromAi = false

        for (rule in KEYWORD_RULES) {
            var score = 0f
            var matchedKw = ""
            var hitInAi = false

            for (w in rule.strongWords) {
                val wl = w.lowercase()
                if (countSafeOccurrences(rawTitle, wl, 1) > 0) {
                    score += 10f
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (transTitle.isNotEmpty() && countSafeOccurrences(transTitle, wl, 1) > 0) {
                    score += 9f
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (aiKeywordsBlock.isNotEmpty() && countSafeOccurrences(aiKeywordsBlock, wl, 1) > 0) {
                    score += 8f
                    hitInAi = true
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (lyricsBlock.isNotEmpty()) {
                    val count = countSafeOccurrences(lyricsBlock, wl, 5)
                    if (count > 0) {
                        score += 4.2f * count
                        if (chorusBlock.isNotEmpty() && countSafeOccurrences(chorusBlock, wl, 2) > 0) {
                            score += 4.5f // 후렴구 핵심 이미지 가산
                        }
                        if (framingBlock.isNotEmpty() && countSafeOccurrences(framingBlock, wl, 1) > 0) {
                            score += 1.5f // 도입/엔딩 가산
                        }
                        if (matchedKw.isEmpty()) matchedKw = w.trim()
                    }
                }
            }
            for (w in rule.normalWords) {
                val wl = w.lowercase()
                if (countSafeOccurrences(rawTitle, wl, 1) > 0) {
                    score += 5f
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (transTitle.isNotEmpty() && countSafeOccurrences(transTitle, wl, 1) > 0) {
                    score += 4.5f
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (aiKeywordsBlock.isNotEmpty() && countSafeOccurrences(aiKeywordsBlock, wl, 1) > 0) {
                    score += 4.2f
                    hitInAi = true
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (lyricsBlock.isNotEmpty()) {
                    val count = countSafeOccurrences(lyricsBlock, wl, 5)
                    if (count > 0) {
                        score += 2.0f * count
                        if (chorusBlock.isNotEmpty() && countSafeOccurrences(chorusBlock, wl, 2) > 0) {
                            score += 2.2f
                        }
                        if (matchedKw.isEmpty()) matchedKw = w.trim()
                    }
                }
            }

            if (score >= 4.0f) {
                val adjustedScore = score + rule.specificityBonus * 0.85f
                if (adjustedScore > bestScore) {
                    bestScore = adjustedScore
                    bestTheme = rule.theme
                    bestKeyword = matchedKw.ifBlank { rule.theme.label }
                    bestFromAi = hitInAi
                }
            }
        }

        val chosen = bestTheme
        if (chosen != null) {
            val src = if (bestFromAi) com.prism.music.trBi("AI · 가사 키워드", "AI · Lyrics Keywords") else com.prism.music.trBi("가사 · 제목 키워드", "Lyrics · Title Keywords")
            return MoodMatchResult(
                theme = chosen,
                keyword = bestKeyword,
                source = src,
            )
        }
        // 가사가 있는 곡인데 직설적 자연 키워드가 없는 경우 2단계 감성 시맨틱 분류로 매칭
        if (rawLines.isNotEmpty()) {
            return inferSemanticMoodFallback("$rawTitle $transTitle", aiKeywordsBlock, lyricsBlock)
        }
        return null
    }

    internal fun sampleRepresentativeLyrics(
        cleaned: List<String>,
        maxLines: Int = 56,
        maxChars: Int = 1800,
    ): String {
        if (cleaned.isEmpty()) return ""
        val estimated = cleaned.sumOf { it.length + 5 }
        if (cleaned.size <= maxLines && estimated <= maxChars) {
            return buildString(estimated + 16) {
                cleaned.forEachIndexed { idx, line -> appendLine("${idx + 1}. $line") }
            }
        }
        val headCount = (maxLines * 0.40).toInt().coerceAtLeast(8)
        val tailCount = (maxLines * 0.25).toInt().coerceAtLeast(6)
        val midCount = (maxLines - headCount - tailCount).coerceAtLeast(6)
        val headRange = 0 until headCount.coerceAtMost(cleaned.size)
        val tailStart = (cleaned.size - tailCount).coerceAtLeast(headRange.last + 1)
        val tailRange = tailStart until cleaned.size
        val midSpan = (tailStart - (headRange.last + 1)).coerceAtLeast(0)
        val midStart = headRange.last + 1 + ((midSpan - midCount).coerceAtLeast(0) / 2)
        val midRange = midStart until (midStart + midCount).coerceAtMost(tailStart)

        fun appendBudget(sb: StringBuilder, range: IntRange, budget: Int) {
            var used = 0
            for (idx in range) {
                val entry = "${idx + 1}. ${cleaned[idx]}\n"
                if (used + entry.length > budget && used > 0) break
                sb.append(entry)
                used += entry.length
            }
        }
        return buildString(maxChars + 64) {
            appendBudget(this, headRange, (maxChars * 0.40).toInt())
            if (midRange.first <= midRange.last) {
                appendLine("...")
                appendBudget(this, midRange, (maxChars * 0.35).toInt())
            }
            if (tailRange.first <= tailRange.last) {
                appendLine("...")
                val tailBudget = (maxChars * 0.25).toInt()
                val picked = ArrayList<Int>(tailRange.count())
                var used = 0
                for (idx in tailRange.last downTo tailRange.first) {
                    val len = "${idx + 1}. ${cleaned[idx]}\n".length
                    if (used + len > tailBudget && picked.isNotEmpty()) break
                    picked.add(idx)
                    used += len
                }
                picked.reverse()
                for (idx in picked) {
                    appendLine("${idx + 1}. ${cleaned[idx]}")
                }
            }
        }
    }

    suspend fun classifyWithAiIfAvailable(
        context: Context,
        http: OkHttpClient,
        song: Song,
        lyricsLines: List<LyricLine>,
    ): MoodMatchResult? = try {
        classifyWithAiOrThrow(context, http, song, lyricsLines)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    internal suspend fun classifyWithAiOrThrow(
        context: Context,
        http: OkHttpClient,
        song: Song,
        lyricsLines: List<LyricLine>,
    ): MoodMatchResult? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        if (!AiTranslationConfigStore.hasAnyConfiguredAiKey(appCtx)) return@withContext null

        val targetLang = if (com.prism.music.isKoreanLocale()) "ko" else "en"
        val normKey = AiNormalizedCache.CacheKey(
            videoId = song.id,
            taskType = AiTaskType.MOOD_CLASSIFY,
            targetLang = targetLang,
        )

        // 1) 신형 정규화 캐시 조회
        AiNormalizedCache.get(appCtx, normKey)?.let { entry ->
            val cached = runCatching {
                val obj = JSONObject(entry.payloadJson)
                val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@runCatching null
                MoodMatchResult(
                    theme = theme,
                    keyword = obj.optString("keyword", theme.label).ifBlank { theme.label },
                    source = com.prism.music.trBi("AI 가사 분석", "AI Lyrics Analysis"),
                    reason = obj.optString("reason", ""),
                )
            }.getOrNull()
            if (cached != null) {
                recordResolvedMood(appCtx, song, cached)
                return@withContext cached
            }
        }

        // 2) 신형 캐시 미스 시 기존 v4 레거시 디스크 캐시 1회 폴백 조회
        getCachedAiMatch(appCtx, song.id)?.let {
            recordResolvedMood(appCtx, song, it)
            return@withContext it
        }

        val cleaned = cleanLyricTexts(lyricsLines)
        if (cleaned.isEmpty()) return@withContext null

        val config = AiTranslationConfigStore.getConfig(appCtx)
        val legacyKey = cacheKey(song.id, config)

        AiGateway.coalesce("mood_classify|${song.id}|$targetLang") {
            getCachedAiMatch(appCtx, song.id)?.let {
                recordResolvedMood(appCtx, song, it)
                return@coalesce it
            }

            val lyricSample = sampleRepresentativeLyrics(cleaned, maxLines = 56, maxChars = 1800)
            val localHint = runCatching { matchByKeywords(appCtx, song, lyricsLines, null) }.getOrNull()

            val allowedKeys = MoodEffectTheme.entries.joinToString(", ") { "${it.name}(${it.label})" }
            val jsonSchemaLine = if (com.prism.music.isKoreanLocale()) {
                """{"theme":"THEME_KEY","keyword":"가장 상징적인 한국어 키워드 1~2단어","reason":"짧은 한국어 이유 1문장"}"""
            } else {
                """{"theme":"THEME_KEY","keyword":"1-2 vivid English keywords","reason":"One short English sentence explaining the mood"}"""
            }
            val systemPrompt = """You are an art director classifying a song's dominant visual & emotional atmosphere from its title, artist, and lyrics into ONE visual theme key.
Prefer vivid, poetic, and specific themes over generic ones whenever the song's imagery or mood fits.
Allowed theme keys (choose exactly ONE key name before parentheses):
$allowedKeys

Return pure JSON only:
$jsonSchemaLine"""

            val userPrompt = buildString {
                appendLine("Title: ${song.title}")
                if (song.artistText.isNotBlank()) appendLine("Artist: ${song.artistText}")
                if (localHint != null) {
                    appendLine("Keyword hint (override freely if overall imagery fits another theme better): ${localHint.theme.name}(${localHint.theme.label})")
                }
                appendLine("Lyrics:")
                append(lyricSample)
            }

            val gwResponse = AiGateway.generate(
                context = appCtx,
                http = http,
                request = AiGatewayRequest(
                    taskType = AiTaskType.MOOD_CLASSIFY,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    expectJsonObject = true,
                    responseMimeType = "application/json",
                    temperature = 0.25,
                    maxOutputTokens = 512,
                    tierOverride = AiTier.TIER_1,
                ),
            )
            val obj = AiJsonAdapter.parseJsonObject(gwResponse.text) ?: return@coalesce null
            val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@coalesce null
            val keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label }
            val reason = obj.optString("reason", "").trim()
            val result = MoodMatchResult(
                theme = theme,
                keyword = keyword,
                source = com.prism.music.trBi("AI 가사 분석", "AI Lyrics Analysis"),
                reason = reason,
            )
            val payloadJson = JSONObject().apply {
                put("theme", theme.name)
                put("keyword", keyword)
                put("reason", reason)
            }.toString()
            AiNormalizedCache.put(
                context = appCtx,
                key = normKey,
                payloadJson = payloadJson,
                meta = AiNormalizedCache.CacheMetadata(
                    modelTier = gwResponse.actualTier.name,
                    modelName = gwResponse.modelName,
                    downgraded = gwResponse.downgraded,
                    cachedAt = System.currentTimeMillis(),
                ),
            )
            saveAiMatch(appCtx, legacyKey, song, result)
            result
        }
    }
}

/** 0-GC 결정론적 해시(0f..1f): x+y=const 대각 계단 패턴 없이 입자를 2D 전역에 자연스럽게 분산 */
internal fun moodHash01(seed: Int): Float {
    var x = seed xor 0x27d4eb2d
    x = (x xor (x ushr 15)) * 0x85ebca6b.toInt()
    x = (x xor (x ushr 13)) * 0xc2b2ae35.toInt()
    x = x xor (x ushr 16)
    return (x and 0x7FFFFFFF).toFloat() / 2147483647f
}

internal class MoodAnimState {
    var presence: Float = 0f
    var speedScale: Float = 1f
    var pauseAlphaScale: Float = 1f
    var timeSec: Float = 0f
    var currentAtmosphere: PlayerAtmosphereEffect = PlayerAtmosphereEffect.OFF
    var prevAtmosphere: PlayerAtmosphereEffect = PlayerAtmosphereEffect.OFF
    var currentTheme: MoodEffectTheme? = null
    var prevTheme: MoodEffectTheme? = null
    var currentRecipe: MoodVfxRecipe? = null
    var prevRecipe: MoodVfxRecipe? = null
    var currentAccentActive: Boolean = false
    var prevAccentActive: Boolean = false
    var transitionProgress: Float = 1f

    fun hasCurrentMood(): Boolean =
        currentRecipe != null || currentAtmosphere.isActive || currentAccentActive

    fun hasOutgoingMood(): Boolean =
        prevRecipe != null || prevAtmosphere.isActive || prevAccentActive

    fun clearOutgoing() {
        prevAtmosphere = PlayerAtmosphereEffect.OFF
        prevTheme = null
        prevRecipe = null
        prevAccentActive = false
        transitionProgress = 1f
    }

    fun applyMoodChange(
        atmosphere: PlayerAtmosphereEffect,
        theme: MoodEffectTheme?,
        accentActive: Boolean,
        recipe: MoodVfxRecipe?,
    ): Boolean {
        if (
            atmosphere == currentAtmosphere &&
            theme == currentTheme &&
            accentActive == currentAccentActive &&
            recipe?.id == currentRecipe?.id
        ) {
            return false
        }
        val hadVisiblePrevious = hasCurrentMood() && presence > 0.01f
        if (hadVisiblePrevious) {
            prevAtmosphere = currentAtmosphere
            prevTheme = currentTheme
            prevRecipe = currentRecipe
            prevAccentActive = currentAccentActive
            transitionProgress = 0f
        } else {
            clearOutgoing()
        }
        currentAtmosphere = atmosphere
        currentTheme = theme
        currentRecipe = recipe
        currentAccentActive = accentActive
        return true
    }
}

/**
 * 재생 화면 배경 위로 NOCT v2.0 절제 추상 광학 대기 5종(최대 알파 `0.25f`)을 출력하는 컴포저블.
 * - 보관함 `분위기별 모음`용 60종 AI/가사 분류 파이프라인은 플레이어 이펙트 ON/OFF와 독립적으로 계속 동작합니다.
 * - 모든 파티클/셰이더는 사전 할당 풀([OpticalParticlePool])로 관리되며 Draw 단계 람다 `() -> Float`로 0 Recomposition · 0 Allocation을 유지합니다.
 */
@Composable
fun MoodEffectOverlayLayer(
    song: Song,
    lyricsLines: List<LyricLine>,
    isPlaying: Boolean,
    visible: Boolean,
    inkLight: Boolean,
    reduceMotion: Boolean,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
    lyricsLoading: Boolean = false,
    accentColor: Color = Color(0xFFA78BFA),
    obsidianPalette: ObsidianMoodPalette? = null,
    albumColors: List<Color> = emptyList(),
    coverCenterYFraction: Float = 0.35f,
    bassSpeedMultiplier: Float = 1.0f,
    bassWeightProvider: () -> Float = { 0f },
    bassBounceProvider: () -> Float = { 0f },
    kickImpulseProvider: () -> Float = { 0f },
    rmsProvider: () -> Float = { 0f },
    midHighProvider: () -> Float = { 0f },
    emotionTracker: EmotionIntensityTracker? = null,
    darkBackdropStrength: Float = 0f,
) {
    val context = LocalContext.current
    val c = LocalContainer.current
    val pc = c.player
    val audioSyncOffsetMs by AudioSyncPresetStore.observeActiveOffsetMs(context).collectAsState()
    val audioSyncOffsetRef = rememberUpdatedState(audioSyncOffsetMs)
    val isPlayingRef = rememberUpdatedState(isPlaying)
    val visibleRef = rememberUpdatedState(visible)
    val emotionTrackerRef = rememberUpdatedState(emotionTracker)
    val rmsProviderRef = rememberUpdatedState(rmsProvider)
    val midHighProviderRef = rememberUpdatedState(midHighProvider)
    val enabled = CustomSettings.rememberMoodEffectEnabled()
    val intensityLevel = CustomSettings.DEFAULT_MOOD_EFFECT_INTENSITY
    val overrideName = CustomSettings.rememberMoodEffectOverride()

    // 1) 보관함 `분위기별 모음` 60종 AI/키워드 큐레이션 분류는 플레이어 시각 효과 ON/OFF와 무관하게 계속 동작
    val lyricsKey = lyricsLines.size
    var curationMatch by remember(song.id) { mutableStateOf<MoodMatchResult?>(null) }
    LaunchedEffect(song.id, lyricsKey, lyricsLoading) {
        if (song.isEpisode || song.isLive) {
            curationMatch = null
            return@LaunchedEffect
        }
        val cachedAi = withContext(Dispatchers.IO) {
            CustomMoodEffects.getCachedAiMatch(context, song.id)
        }
        if (cachedAi != null) {
            curationMatch = cachedAi
        }
        if (CustomMoodEffects.hasActualLyrics(lyricsLines)) {
            val targetLang = c.settings.current.lyrics.translateTo
            val quick = withContext(Dispatchers.IO) {
                val transTitle = runCatching { CustomTitleTranslator.getBestCached(context, song, targetLang) }.getOrNull()
                val match = cachedAi
                    ?: CustomMoodEffects.matchByKeywords(context, song, lyricsLines, transTitle)
                if (match != null) {
                    CustomMoodEffects.recordResolvedMood(context, song, match)
                }
                match
            }
            if (quick != null) {
                curationMatch = quick
            }
            val ai = CustomMoodEffects.classifyWithAiIfAvailable(context, c.http, song, lyricsLines)
            if (ai != null) {
                curationMatch = ai
                withContext(Dispatchers.IO) {
                    CustomMoodEffects.recordResolvedMood(context, song, ai)
                }
            }
        } else if (!lyricsLoading && cachedAi == null) {
            curationMatch = null
        }
    }

    val manualAtmosphere = remember(overrideName) {
        if (overrideName.isBlank()) null else PlayerAtmosphereEffect.fromStoredOrLegacy(overrideName)
    }

    // 2) 기본값 OFF 또는 경량 모드에서는 광학 파티클 풀·120Hz 프레임 루프·캔버스를 전혀 할당하지 않음
    if (!enabled || inkLight || reduceMotion || manualAtmosphere == PlayerAtmosphereEffect.OFF) {
        LaunchedEffect(enabled, inkLight, reduceMotion, manualAtmosphere) {
            CustomMoodEffects.activeVisualPresence = 0f
            if (!enabled || manualAtmosphere == PlayerAtmosphereEffect.OFF) {
                CustomMoodEffects.clearActiveMood()
            } else {
                CustomMoodEffects.updateActiveAtmosphere(PlayerAtmosphereEffect.OFF)
            }
        }
        return
    }

    // 3) 플레이어 전용 5종 추상 광학 대기 해석 (자동 매칭 시 60종 AI 결과 → 5종으로 우아하게 매핑)
    var resolvedMatch by remember(song.id, overrideName) { mutableStateOf<MoodMatchResult?>(null) }
    var resolvedAccentMode by remember(song.id, overrideName) { mutableStateOf(false) }
    var resolvedAtmosphere by remember(song.id, overrideName) { mutableStateOf(PlayerAtmosphereEffect.OFF) }
    var resolvedCustomRecipe by remember(song.id, overrideName) { mutableStateOf<MoodVfxRecipe?>(null) }

    LaunchedEffect(song.id, overrideName, manualAtmosphere, curationMatch, lyricsLoading) {
        if (manualAtmosphere != null && manualAtmosphere.isActive) {
            val legacyTheme = MoodEffectTheme.fromKey(overrideName)
            resolvedMatch = legacyTheme?.let {
                MoodMatchResult(it, it.label, com.prism.music.trBi("직접 고정 선택", "Manual selection"))
            }
            resolvedAtmosphere = manualAtmosphere
            resolvedCustomRecipe = MoodVfxRecipeRegistry.recipeForPlayer(manualAtmosphere)
            resolvedAccentMode = false
            CustomMoodEffects.setNoLyricsAccentMode(false)
            CustomMoodEffects.updateActiveCustomRecipe(resolvedCustomRecipe)
            CustomMoodEffects.updateActiveMood(resolvedMatch)
            CustomMoodEffects.updateActiveAtmosphere(manualAtmosphere)
            CustomMoodEffects.markResolved(song.id, overrideName)
            return@LaunchedEffect
        }

        val curated = curationMatch
        if (curated != null) {
            val mapped = PlayerAtmosphereEffect.fromMoodTheme(curated.theme)
            resolvedMatch = curated
            resolvedAtmosphere = mapped
            resolvedCustomRecipe = MoodVfxRecipeRegistry.recipeForPlayer(mapped)
            resolvedAccentMode = false
            CustomMoodEffects.setNoLyricsAccentMode(false)
            CustomMoodEffects.updateActiveCustomRecipe(resolvedCustomRecipe)
            CustomMoodEffects.updateActiveMood(curated)
            CustomMoodEffects.updateActiveAtmosphere(mapped)
            CustomMoodEffects.markResolved(song.id, overrideName)
        } else if (!lyricsLoading) {
            resolvedAccentMode = true
            CustomMoodEffects.setNoLyricsAccentMode(true)
            CustomMoodEffects.markResolved(song.id, overrideName)
        } else {
            resolvedMatch = null
            resolvedAtmosphere = PlayerAtmosphereEffect.OFF
            resolvedCustomRecipe = null
            resolvedAccentMode = false
            CustomMoodEffects.updateActiveAtmosphere(PlayerAtmosphereEffect.OFF)
        }
    }

    LaunchedEffect(resolvedAccentMode, obsidianPalette, accentColor, song.id) {
        if (resolvedAccentMode) {
            val fallback = MoodVfxRecipeRegistry.resolvePlayerNoLyricsAtmosphere(
                palette = obsidianPalette,
                fallbackAccent = accentColor,
                songSeed = song.id,
            )
            resolvedMatch = null
            resolvedAtmosphere = fallback.atmosphere
            resolvedCustomRecipe = fallback.recipe
            CustomMoodEffects.updateActiveCustomRecipe(fallback.recipe)
            CustomMoodEffects.updateActiveMood(null)
            CustomMoodEffects.updateActiveAtmosphere(fallback.atmosphere)
        }
    }

    val activeTheme = resolvedMatch?.theme
    val activeAtmosphere = resolvedAtmosphere
    val activeRecipe: MoodVfxRecipe? = remember(activeAtmosphere, resolvedCustomRecipe) {
        resolvedCustomRecipe ?: MoodVfxRecipeRegistry.recipeForPlayer(activeAtmosphere)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var lifecycleStarted by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            CustomMoodEffects.activeVisualPresence = 0f
        }
    }

    val opticalPool = remember { OpticalParticlePool() }
    val frameTick = remember { mutableLongStateOf(0L) }
    val moodChangeTick = remember { mutableLongStateOf(0L) }
    val anim = remember { MoodAnimState() }
    val timeProvider = remember(anim) { { anim.timeSec } }
    var canvasMounted by remember { mutableStateOf(false) }

    LaunchedEffect(song.id, activeAtmosphere, activeTheme, resolvedAccentMode, activeRecipe) {
        val changed = anim.applyMoodChange(
            atmosphere = activeAtmosphere,
            theme = activeTheme,
            accentActive = resolvedAccentMode,
            recipe = activeRecipe,
        )
        if (changed || (anim.hasCurrentMood() && (!canvasMounted || anim.presence < 0.01f))) {
            moodChangeTick.longValue++
        }
    }

    val overlayPaused by CustomMoodEffects.overlayPausedFlow.collectAsState()
    val hasEffect = activeRecipe != null ||
        activeAtmosphere.isActive ||
        resolvedAccentMode ||
        anim.hasCurrentMood() ||
        anim.hasOutgoingMood()
    val activeAnim = visible && lifecycleStarted && !overlayPaused && hasEffect

    LaunchedEffect(activeAnim) {
        if (!activeAnim) {
            CustomMoodEffects.activeVisualPresence = 0f
            anim.presence = 0f
            canvasMounted = false
            return@LaunchedEffect
        }
        if (!canvasMounted && (anim.hasCurrentMood() || anim.hasOutgoingMood())) {
            canvasMounted = true
        }
        // NOCT v2.1 §7.3: LTPO OLED dual frame pacing — idle optical atmosphere paces at ~36fps (30~45fps band)
        // so LTPO panels enter low-power refresh rates while keeping touch/scroll transitions at 120fps.
        val activeIdleIntervalNs = ReactiveVisualizerState.IDLE_AMBIENT_FRAME_INTERVAL_NS
        val pausedFrameIntervalSec = 1f / 24f
        val pausedIdleParkSec = 45f
        var lastEmittedNanos = -1L
        var smoothDt = 1f / ReactiveVisualizerState.IDLE_AMBIENT_FPS
        var firstFrame = true
        var pausedAccumDt = 0f
        var pausedIdleSec = 0f
        while (true) {
            var parkForEmpty = false
            var parkForPausedIdle = false
            withFrameNanos { nowNanos ->
                if (lastEmittedNanos >= 0L && (nowNanos - lastEmittedNanos) < activeIdleIntervalNs) {
                    return@withFrameNanos
                }
                val rawDt = if (lastEmittedNanos < 0L) {
                    1f / ReactiveVisualizerState.IDLE_AMBIENT_FPS
                } else {
                    ((nowNanos - lastEmittedNanos) / 1_000_000_000f).coerceIn(0.004f, 0.080f)
                }
                lastEmittedNanos = nowNanos
                smoothDt = if (firstFrame) rawDt else (smoothDt * 0.72f + rawDt * 0.28f)
                firstFrame = false
                val dt = smoothDt.coerceIn(0.004f, 0.080f)

                val hasMood = anim.hasCurrentMood()
                val wantVisible = hasMood && visibleRef.value
                val playingNow = isPlayingRef.value

                anim.presence = MoodTransitionPhysics.stepPresence(anim.presence, wantVisible, dt)
                anim.speedScale = MoodTransitionPhysics.stepSpeedScale(anim.speedScale, playingNow, dt)
                anim.pauseAlphaScale = MoodTransitionPhysics.stepPauseAlphaScale(anim.pauseAlphaScale, playingNow, dt)

                if (anim.transitionProgress < 1f) {
                    anim.transitionProgress = MoodTransitionPhysics.advanceCrossfade(anim.transitionProgress, dt)
                    if (anim.transitionProgress >= 1f) {
                        anim.clearOutgoing()
                    }
                }

                val pEase = MoodTransitionPhysics.smoothEase(anim.presence)
                CustomMoodEffects.activeVisualPresence = if (hasMood) pEase * anim.pauseAlphaScale else 0f

                if (anim.presence <= 0.002f && !wantVisible) {
                    anim.presence = 0f
                    anim.clearOutgoing()
                    CustomMoodEffects.activeVisualPresence = 0f
                    canvasMounted = false
                    parkForEmpty = true
                } else {
                    if (!canvasMounted) canvasMounted = true
                    val pauseSettled = !playingNow &&
                        anim.transitionProgress >= 1f &&
                        anim.presence >= 0.999f &&
                        anim.speedScale <= MoodTransitionPhysics.PAUSE_SPEED_SCALE + 0.002f &&
                        anim.pauseAlphaScale <= MoodTransitionPhysics.PAUSE_ALPHA_SCALE + 0.002f

                    if (playingNow) {
                        pausedAccumDt = 0f
                        pausedIdleSec = 0f
                    } else if (pauseSettled) {
                        pausedIdleSec += dt
                        pausedAccumDt += dt
                        if (pausedIdleSec >= pausedIdleParkSec) {
                            parkForPausedIdle = true
                            return@withFrameNanos
                        }
                        if (pausedAccumDt < pausedFrameIntervalSec) {
                            return@withFrameNanos
                        }
                    }

                    val stepDt = if (pauseSettled) pausedAccumDt.also { pausedAccumDt = 0f } else dt
                    val syncedPosMs = AudioSyncPresetStore.applySyncedPosition(pc.position, audioSyncOffsetRef.value)
                    val fallbackEnergy = if (playingNow) {
                        (rmsProviderRef.value().coerceIn(0f, 1f) * 0.60f + midHighProviderRef.value().coerceIn(0f, 1f) * 0.40f).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val tracker = emotionTrackerRef.value
                    if (playingNow) {
                        tracker?.stepAtFrame(nowNanos, syncedPosMs, stepDt, fallbackEnergy)
                    }
                    val eSpeed = if (playingNow) (tracker?.speedMultiplier() ?: 1f) else 1f

                    anim.timeSec = MoodTransitionPhysics.stepSimulationTime(
                        currentTimeSec = anim.timeSec,
                        dtSec = stepDt,
                        speedScale = anim.speedScale,
                        emotionSpeedMultiplier = eSpeed,
                    )
                    frameTick.longValue++
                    CustomMoodEffects.playerBackdropTick.longValue = frameTick.longValue
                }
            }
            if (parkForEmpty) {
                val parkedMoodTick = moodChangeTick.longValue
                snapshotFlow {
                    moodChangeTick.longValue != parkedMoodTick ||
                        (anim.hasCurrentMood() && visibleRef.value)
                }.first { it }
                if (anim.hasCurrentMood() && visibleRef.value && !canvasMounted) {
                    canvasMounted = true
                }
                lastEmittedNanos = -1L
                firstFrame = true
                pausedAccumDt = 0f
                pausedIdleSec = 0f
            } else if (parkForPausedIdle) {
                val parkedMoodTick = moodChangeTick.longValue
                snapshotFlow { isPlayingRef.value || !visibleRef.value || moodChangeTick.longValue != parkedMoodTick }.first { it }
                lastEmittedNanos = -1L
                firstFrame = true
                pausedAccumDt = 0f
                pausedIdleSec = 0f
            }
        }
    }

    if (!canvasMounted && !activeAnim) return

    val intensityMul = when (intensityLevel) {
        0 -> 0.68f
        2 -> 1.00f
        else -> 1.00f
    }

    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val cx = w * 0.50f
                val cy = h * 0.54f
                val rx = (w * 0.42f).coerceAtLeast(1f)
                val ry = (h * 0.44f).coerceAtLeast(1f)
                val scaleY = (ry / rx).coerceAtLeast(0.1f)
                val invScaleY = 1f / scaleY
                val maskTop = cy - cy * invScaleY
                val maskHeight = h * invScaleY
                // NOCT v2.1 §5.2 Guardrail 2: Cached outer-15% sanctuary DstIn mask (0 allocations/frame).
                // Central artwork/lyrics/controls stay <= 0.20f alpha while outer 15% rails & top crown breathe at 1.0f.
                val sanctuaryMaskBrush = Brush.radialGradient(
                    0.00f to Color.Black.copy(alpha = 0.16f),
                    0.56f to Color.Black.copy(alpha = OpticalSpatialMask.PLAYER_SANCTUARY_CENTER_MAX_ALPHA),
                    0.82f to Color.Black.copy(alpha = 0.72f),
                    1.00f to Color.Black,
                    center = Offset(cx, cy),
                    radius = rx,
                )
                onDrawBehind {
                    @Suppress("UNUSED_VARIABLE")
                    val tick = frameTick.longValue
                    val playingNow = isPlayingRef.value
                    val eGlow = if (playingNow) (emotionTrackerRef.value?.glowLuminanceMultiplier() ?: 1f).coerceIn(0.82f, 1.0f) else 1f
                    val eAmp = if (playingNow) (emotionTrackerRef.value?.auraAmplitudeMultiplier() ?: 1f) else 0f
                    val pEase = MoodTransitionPhysics.smoothEase(anim.presence)
                    val vis = (visibility().coerceIn(0f, 1f) * pEase * anim.pauseAlphaScale * intensityMul * eGlow).coerceIn(0f, 1.0f)
                    if (vis <= 0.005f) return@onDrawBehind

                    val pT = anim.transitionProgress.coerceIn(0f, 1f)
                    val outWeight = MoodTransitionPhysics.outgoingDissolveWeight(pT)
                    val inWeight = MoodTransitionPhysics.incomingDissolveWeight(pT)
                    val oldRecipe = anim.prevRecipe
                        ?: anim.prevAtmosphere.takeIf { it.isActive }?.let { MoodVfxRecipeRegistry.recipeForPlayer(it) }
                        ?: anim.prevTheme?.let { MoodVfxRecipeRegistry.recipeForPlayerMood(it) }
                    val newRecipe = anim.currentRecipe
                        ?: anim.currentAtmosphere.takeIf { it.isActive }?.let { MoodVfxRecipeRegistry.recipeForPlayer(it) }
                        ?: anim.currentTheme?.let { MoodVfxRecipeRegistry.recipeForPlayerMood(it) }
                    val bb = if (playingNow) bassBounceProvider().coerceIn(0f, 1.5f) else 0f
                    val rms = if (playingNow) (rmsProvider().coerceIn(0f, 1f) * eAmp).coerceIn(0f, 1f) else 0f
                    val mh = if (playingNow) (midHighProvider().coerceIn(0f, 1f) * eAmp).coerceIn(0f, 1f) else 0f

                    if (outWeight > 0.005f && oldRecipe != null) {
                        with(OpticalVfxCoordinator) {
                            drawOpticalRecipe(
                                recipe = oldRecipe,
                                pool = opticalPool,
                                timeProvider = timeProvider,
                                vis = vis * outWeight,
                                rms = rms,
                                midHigh = mh,
                                bassBounce = bb,
                                coverCenterYFraction = coverCenterYFraction,
                                lightSurface = false,
                                maxAlphaCap = MoodVfxRecipeRegistry.MAX_PLAYER_ATMOSPHERE_ALPHA,
                            )
                        }
                    }
                    if (inWeight > 0.005f && newRecipe != null) {
                        with(OpticalVfxCoordinator) {
                            drawOpticalRecipe(
                                recipe = newRecipe,
                                pool = opticalPool,
                                timeProvider = timeProvider,
                                vis = vis * inWeight,
                                rms = rms,
                                midHigh = mh,
                                bassBounce = bb,
                                coverCenterYFraction = coverCenterYFraction,
                                lightSurface = false,
                                maxAlphaCap = MoodVfxRecipeRegistry.MAX_PLAYER_ATMOSPHERE_ALPHA,
                            )
                        }
                    }

                    // Enforce outer-15% + top-crown sanctuary mask via single cached elliptical DstIn pass
                    drawContext.canvas.save()
                    drawContext.canvas.translate(cx, cy)
                    drawContext.canvas.scale(1f, scaleY)
                    drawContext.canvas.translate(-cx, -cy)
                    drawRect(
                        brush = sanctuaryMaskBrush,
                        topLeft = Offset(0f, maskTop),
                        size = Size(w, maskHeight),
                        blendMode = BlendMode.DstIn,
                    )
                    drawContext.canvas.restore()
                }
            },
    )
}

/**
 * 홈·플레이리스트·보관함 등 앱 전역 배경에서 공유하는 단일 분위기 이펙트 시뮬레이션 상태.
 */
class GlobalAppMoodState {
    internal val anim = MoodAnimState()
    internal val opticalPool = OpticalParticlePool()
    val frameTick = mutableLongStateOf(0L)
    var mounted by mutableStateOf(false)
    var currentSongThumbnail by mutableStateOf<String?>(null)
    var currentSongId by mutableStateOf<String?>(null)
}

val LocalGlobalAppMoodState = compositionLocalOf<GlobalAppMoodState?> { null }

/**
 * MainActivity 루트에서 한 번만 실행되어 현재 재생 곡의 60종 분위기를 보관함 큐레이션 인덱스에 반영하고,
 * 플레이어 이펙트가 켜져 있는 경우에만 [PlayerAtmosphereEffect] 활성 상태를 동기화합니다.
 */
@Composable
fun GlobalAppMoodDriver(
    state: GlobalAppMoodState,
    playerOpen: Boolean,
    hiddenByPlayer: () -> Boolean,
) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val settings = LocalAppSettings.current
    val enabled = CustomSettings.rememberMoodEffectEnabled()
    val overrideName = CustomSettings.rememberMoodEffectOverride()
    val song by c.player.currentSong.collectAsState()

    SideEffect {
        state.currentSongThumbnail = song?.thumbnail
        state.currentSongId = song?.id
        state.anim.presence = 0f
        state.mounted = false
    }

    val playerUsesWhite = settings.player.background == com.prism.music.data.prefs.PlayerBackground.WHITE
    LaunchedEffect(song?.id, enabled, overrideName, playerOpen, playerUsesWhite) {
        val curSong = song
        if (curSong == null) {
            CustomMoodEffects.clearActiveMood()
            return@LaunchedEffect
        }
        val manualAtmo = if (overrideName.isBlank()) null else PlayerAtmosphereEffect.fromStoredOrLegacy(overrideName)
        if (!enabled) {
            CustomMoodEffects.clearActiveMood()
            if (curSong.isEpisode || curSong.isLive) return@LaunchedEffect
            // 플레이어 연출은 꺼 두되, 로컬 캐시 기반 60종 보관함 `분위기별 모음` 인덱싱은 0-네트워크로 조용히 유지
            withContext(Dispatchers.IO) {
                val cached = CustomMoodEffects.getCachedAiMatch(context, curSong.id)
                if (cached != null) {
                    CustomMoodEffects.recordResolvedMood(context, curSong, cached)
                    return@withContext
                }
                val lines = runCatching { c.lyrics.savedOnly(curSong)?.lines.orEmpty() }.getOrDefault(emptyList())
                if (CustomMoodEffects.hasActualLyrics(lines)) {
                    val targetLang = c.settings.current.lyrics.translateTo
                    val transTitle = runCatching { CustomTitleTranslator.getBestCached(context, curSong, targetLang) }.getOrNull()
                    CustomMoodEffects.matchByKeywords(context, curSong, lines, transTitle)?.let { match ->
                        CustomMoodEffects.recordResolvedMood(context, curSong, match)
                    }
                }
            }
            return@LaunchedEffect
        }
        if (manualAtmo != null) {
            if (!manualAtmo.isActive) {
                CustomMoodEffects.clearActiveMood()
            } else {
                val legacyTheme = MoodEffectTheme.fromKey(overrideName)
                CustomMoodEffects.setNoLyricsAccentMode(false)
                CustomMoodEffects.updateActiveMood(
                    legacyTheme?.let {
                        MoodMatchResult(it, it.label, com.prism.music.trBi("직접 고정 선택", "Manual selection"))
                    },
                )
                CustomMoodEffects.updateActiveAtmosphere(manualAtmo)
                CustomMoodEffects.markResolved(curSong.id, overrideName)
            }
            return@LaunchedEffect
        }
        if (playerOpen && !playerUsesWhite) {
            return@LaunchedEffect
        }
        if (CustomMoodEffects.resolvedSongId == curSong.id && CustomMoodEffects.resolvedOverride == overrideName) {
            return@LaunchedEffect
        }

        val cachedInstant = withContext(Dispatchers.IO) {
            CustomMoodEffects.getCachedAiMatch(context, curSong.id)
        }
        if (cachedInstant != null) {
            CustomMoodEffects.setNoLyricsAccentMode(false)
            CustomMoodEffects.updateActiveMood(cachedInstant)
            CustomMoodEffects.updateActiveAtmosphere(PlayerAtmosphereEffect.fromMoodTheme(cachedInstant.theme))
            CustomMoodEffects.markResolved(curSong.id, overrideName)
            return@LaunchedEffect
        }

        if (curSong.isEpisode || curSong.isLive) {
            CustomMoodEffects.updateActiveMood(null)
            CustomMoodEffects.setNoLyricsAccentMode(true)
            CustomMoodEffects.markResolved(curSong.id, overrideName)
            return@LaunchedEffect
        }

        // GlobalAppMoodBackdrop is disabled under Obsidian policy; reuse locally cached lyrics only and avoid
        // network fetches or LLM API calls until Now Playing renders MoodEffectOverlayLayer.
        val cachedLyrics = withContext(Dispatchers.IO) {
            runCatching { c.lyrics.savedOnly(curSong) }.getOrNull()
        }
        val lines = cachedLyrics?.lines.orEmpty()
        if (CustomMoodEffects.hasActualLyrics(lines)) {
            CustomMoodEffects.setNoLyricsAccentMode(false)
            val targetLang = c.settings.current.lyrics.translateTo
            val quick = withContext(Dispatchers.IO) {
                val transTitle = runCatching { CustomTitleTranslator.getBestCached(context, curSong, targetLang) }.getOrNull()
                val match = CustomMoodEffects.matchByKeywords(context, curSong, lines, transTitle)
                if (match != null) {
                    CustomMoodEffects.recordResolvedMood(context, curSong, match)
                }
                match
            }
            if (quick != null) {
                CustomMoodEffects.updateActiveMood(quick)
                CustomMoodEffects.updateActiveAtmosphere(PlayerAtmosphereEffect.fromMoodTheme(quick.theme))
            } else {
                CustomMoodEffects.updateActiveMood(null)
                CustomMoodEffects.setNoLyricsAccentMode(true)
            }
        } else {
            CustomMoodEffects.updateActiveMood(null)
            CustomMoodEffects.setNoLyricsAccentMode(true)
        }
        CustomMoodEffects.markResolved(curSong.id, overrideName)
    }
}

/**
 * 홈·플레이리스트·보관함·아티스트 등 일반 화면 배경 레이어 위에 라이카 시네마 광학 이펙트를 부드럽게 그립니다.
 */
@Composable
fun GlobalAppMoodBackdrop(
    modifier: Modifier = Modifier,
    darkSurface: Boolean = LocalIsDark.current,
) {
    // NOCT Obsidian policy: mood VFX render exclusively on the Now Playing screen;
    // home, library, and settings stay grounded on pure Obsidian canvas (#09090B).
    return
}

/**
 * AI 가사 해석·댓글·옵션 시트 등 화면을 덮는 모달이 열려 있는 동안
 * 뒤쪽의 분위기 이펙트 및 오디오 비주얼라이저 렌더링 루프를 자동 일시정지합니다.
 */
@Composable
fun PauseBackgroundEffectsWhileOpen() {
    DisposableEffect(Unit) {
        CustomMoodEffects.pushOverlayPause()
        onDispose { CustomMoodEffects.popOverlayPause() }
    }
}
