package com.prism.music.playback

import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * NOCT v3.0 — 20Hz–20kHz 1/14-Octave Mastering Horizon RTA v2 단일 기준 파라미터.
 * 모든 DSP·오토게인·소프트 리미터·렌더·광학 보호 상수를 단일 진실 원천으로 관리합니다.
 */
object RtaConfig {
    /** 4096-pt 제자리 Radix-2 FFT (48kHz 기준 ~11.72 Hz/bin). */
    const val FFT_SIZE: Int = 4096
    const val HALF_FFT: Int = FFT_SIZE / 2
    const val FFT_BITS: Int = 12

    /** 목표 프레임률 (48kHz 기준 hop = 800 샘플 = 정확히 60.0Hz). */
    const val TARGET_FPS: Int = 60
    const val FRAME_INTERVAL_NS: Long = 16_666_667L

    /** 1/14 옥타브 스무딩 (Points Per Octave = 14, 대역폭 ±1/28 oct — 보컬 배음 봉우리 분해능 강화). */
    const val PPO: Int = 14

    /** 출력 곡선 정점 수 (로그 스케일 20Hz–20kHz, 허용 범위 140..160). */
    const val VERTEX_COUNT: Int = 148
    const val MIN_FREQ_HZ: Float = 20f
    const val MAX_FREQ_HZ: Float = 20_000f

    /** 선형 크기 도메인 dt 독립 비대칭 EMA 시정수 (초: 20ms 기민한 어택 / 170ms 탄력 있는 릴리즈). */
    const val EMA_ATTACK_SEC: Float = 0.020f
    const val EMA_RELEASE_SEC: Float = 0.170f

    /** 핑크 노이즈 평탄화 틸트 보정 (+3.8 dB/oct, 1kHz 피벗 — 심벌·보컬 고배음 선명도 보강). */
    const val TILT_DB_PER_OCT: Float = 3.8f
    const val TILT_PIVOT_HZ: Float = 1_000f

    /** 40 dB 압축 표시 창 (-48 dBFS ~ -8 dBFS) + 비선형 다이나믹 확장(1.40) + 85% tanh 소프트 리미터. */
    const val DB_FLOOR: Float = -48f
    const val DB_CEIL: Float = -8f
    const val DB_RANGE: Float = DB_CEIL - DB_FLOOR
    const val DYNAMIC_GAMMA: Float = 1.40f
    const val SOFT_LIMIT_KNEE: Float = 0.85f

    /** 최근 ~2초 피크 추적 완만 오토게인 (잔잔한 재즈/어쿠스틱과 록 트랙 모두 70~90% 무대 활용, 무음 노이즈 펌핑 차단). */
    const val AUTO_GAIN_ATTACK_SEC: Float = 0.35f
    const val AUTO_GAIN_RELEASE_SEC: Float = 2.0f
    const val AUTO_GAIN_HEADROOM_DB: Float = 2.0f
    const val AUTO_GAIN_MIN_OFFSET_DB: Float = -6f
    const val AUTO_GAIN_MAX_OFFSET_DB: Float = 18f
    const val AUTO_GAIN_SILENCE_GATE_DB: Float = -64f

    /** 좌우 베젤 극단 1.2% 정점 코사인 페이드 비율 (16kHz 포함 22Hz~18.2kHz 100% 무감쇠 유지, 20Hz/20kHz 자연 0 안착). */
    const val EDGE_TAPER_FRACTION: Float = 0.012f

    /** log10 언더플로우 방지 엡실론 및 완전 무음 스냅 임계치. */
    const val EPSILON: Float = 1e-12f
    const val LINEAR_SILENCE_FLOOR: Float = 1e-7f
    const val PAUSE_ZERO_EPSILON: Float = 0.002f

    /** 일시정지/정지 후 0px 안착용 탄도 감쇠 시정수 (~350ms 내 완전 0 수렴). */
    const val PAUSE_DECAY_TAU_SEC: Float = 0.090f
    const val PAUSE_LINEAR_FLOOR_RATE: Float = 1.6f

    /** 무음 게이트 임계치 (-62 dBFS 이하 시 선 알파 0.00f 완전 소거, 바닥 1.dp 잔류선 금지). */
    const val SILENCE_GATE_DB: Float = -62f
    const val SILENCE_GATE_ATTACK_TAU_SEC: Float = 0.030f
    const val SILENCE_GATE_RELEASE_TAU_SEC: Float = 0.085f

    /** 5개 뷰 연속 모핑 · 시트 즉시 0fps 정지 · 전체 가사 스크롤 복귀 상수. */
    const val MORPH_DURATION_MS: Int = 320
    const val SHEET_PAUSE_THRESHOLD: Float = 0.3f
    const val LYRICS_SCROLL_RESTORE_MS: Long = 1_500L

    /** 타임스탬프 링 버퍼 슬롯 수 (256 슬롯 ≈ 4.27초 @ 60Hz, 대용량 버퍼 + 최대 1200ms BT 싱크 커버). */
    const val RING_BUFFER_CAPACITY: Int = 256

    /** 레이아웃 · 강화 스모크 글래스 · 광학 컨트롤러 보호 토큰. */
    const val MAX_HEIGHT_DP: Float = 155f
    const val WIDE_MAX_HEIGHT_DP: Float = 112f
    const val OPUS_CLEARANCE_DP: Float = 14f
    const val STROKE_WIDTH_DP: Float = 1.1f
    const val STROKE_BASE_ALPHA: Float = 0.45f
    const val STROKE_PEAK_ALPHA: Float = 0.55f
    const val FILL_TOP_ALPHA: Float = 0.12f
    const val FILL_BOTTOM_ALPHA: Float = 0.00f
    const val CONTROL_HALO_ALPHA: Float = 0.45f
    const val CONTROL_HALO_BLUR_DP: Float = 10f

    /** 고스트 피크 홀드 보조선 토큰 (확장 155dp 무대 & 동일 tanh 소프트 리미터 공유). */
    const val GHOST_PEAK_STROKE_DP: Float = 0.5f
    const val GHOST_PEAK_ALPHA: Float = 0.14f
    const val GHOST_PEAK_HOLD_SEC: Float = 0.22f
    const val GHOST_PEAK_FALL_RATE_PER_SEC: Float = 0.55f

    // ---------------------------------------------------------------------------------------------
    // NOCT v3.0 Pro Mastering Instrument — Pre/Post-DSP 2-Trace RTA & Leica 1-Octave Hz Ruler
    // ---------------------------------------------------------------------------------------------

    /** Pre-DSP (원음 레퍼런스): 채움 없음 · 0.75.dp 극세사 고스트 실선 (white @ 0.20f, 0.18~0.22f). */
    const val PRE_TRACE_STROKE_DP: Float = 0.75f
    const val PRE_TRACE_ALPHA: Float = 0.20f

    /** Post-DSP (후단 출력): 1.15.dp 실버-화이트 곡선 (#FFFFFF @ 0.42~0.50f) + 스모크 채움 (0.09f -> 0.00f). */
    const val POST_TRACE_STROKE_DP: Float = 1.15f
    const val POST_TRACE_BASE_ALPHA: Float = 0.42f
    const val POST_TRACE_PEAK_ALPHA: Float = 0.50f
    const val POST_FILL_TOP_ALPHA: Float = 0.09f
    const val POST_FILL_BOTTOM_ALPHA: Float = 0.00f

    /** RTA 바닥선 수평 잔여선(가로실) 완전 소거용 수직 알파 페이드 높이 및 0-알파 바닥 마진. */
    const val RTA_FLOOR_FADE_DP: Float = 6.0f
    const val RTA_FLOOR_ZERO_DP: Float = 1.5f

    /** Delta Fill — Boost (Post > Pre): 쿨 플래티넘 (#DCE3EC @ 0.16f) 고정. */
    const val BOOST_DELTA_COLOR_ARGB: Long = 0xFFDCE3ECL
    const val BOOST_DELTA_ALPHA: Float = 0.16f

    /** Delta Fill — Cut (Post < Pre): 웜 앰버 (#D49A5A @ 0.09f) 고정. */
    const val CUT_DELTA_COLOR_ARGB: Long = 0xFFD49A5AL
    const val CUT_DELTA_ALPHA: Float = 0.09f

    /** Post-DSP 기준 오프셋(Trimmed Median) 추종 시정수 & 출력 믹스 동기화 지연/만료/세션 폴백 상수. */
    const val POST_REF_OFFSET_TAU_SEC: Float = 0.25f
    const val POST_DSP_OUTPUT_LATENCY_MS: Long = 24L
    const val POST_DSP_STALE_TIMEOUT_MS: Long = 420L
    const val POST_DSP_SILENCE_FALLBACK_MS: Long = 800L

    /** 하단 모서리 라운드(`16K` 글자 보호) 최소 대칭 좌우 안전 여백 — 20Hz~20kHz 최대한 넓게 펼치되 `16K` 절단 차단. */
    const val RTA_MIN_CORNER_SAFE_PAD_DP: Float = 4f
    const val RTA_MAX_CORNER_SAFE_PAD_DP: Float = 20f

    /** 하단 로그 스케일 Hz 눈금 — 라이카·브라운 각인 타이포 & 틱 스펙. */
    const val FREQ_SCALE_LABEL_SP: Float = 8f
    const val FREQ_SCALE_ACTIVE_ALPHA: Float = 0.24f
    const val FREQ_SCALE_PAUSED_ALPHA: Float = 0.08f
    const val FREQ_SCALE_MAJOR_TICK_WIDTH_DP: Float = 1.0f
    const val FREQ_SCALE_MAJOR_TICK_HEIGHT_DP: Float = 3.0f
    const val FREQ_SCALE_MAJOR_TICK_ALPHA: Float = 0.16f
    const val FREQ_SCALE_MINOR_TICK_WIDTH_DP: Float = 0.75f
    const val FREQ_SCALE_MINOR_TICK_HEIGHT_DP: Float = 2.0f
    const val FREQ_SCALE_MINOR_TICK_ALPHA: Float = 0.10f
    const val FREQ_SCALE_BOTTOM_INSET_EXTRA_DP: Float = 2.0f

    /**
     * 휴대폰 하단 좌·우 디스플레이 라운드 코너 곡률 반경([bottomLeftRadiusPx], [bottomRightRadiusPx])과
     * 시스템 내비게이션 바 높이([navBarBottomPx])에서 20Hz·20kHz 극단은 라운드에 바짝 붙여 넓게 확보하되,
     * `16K` 글자(우측 끝에서 자체적으로 `3.23%` 내측 위치)와 틱만 단 1px도 잘리지 않도록
     * RTA 곡선과 하단 Hz 눈금에 공통 적용할 대칭 좌우 안전 여백(dp)을 산출합니다.
     */
    fun computeBottomCornerSafeHorizontalPaddingDp(
        bottomLeftRadiusPx: Float,
        bottomRightRadiusPx: Float,
        navBarBottomPx: Float,
        density: Float,
        screenWidthDp: Float = 390f,
    ): Float {
        if (density <= 0f) return RTA_MIN_CORNER_SAFE_PAD_DP
        val rDp = max(bottomLeftRadiusPx, bottomRightRadiusPx).coerceAtLeast(0f) / density
        val yDp = (navBarBottomPx.coerceAtLeast(0f) / density) + FREQ_SCALE_BOTTOM_INSET_EXTRA_DP
        val cornerInsetDp = if (rDp > 0f && yDp < rDp) {
            val dy = rDp - yDp
            (rDp - sqrt(max(0f, rDp * rDp - dy * dy))).coerceAtLeast(0f)
        } else {
            0f
        }
        val norm16k = logFreqNormalizedX(16_000f)
        val builtIn16kRightMarginDp = screenWidthDp.coerceAtLeast(240f) * (1f - norm16k)
        // 16K 중심에서 우측 화면 끝까지 거리 = pad * (2 * norm16k - 1) + builtIn16kRightMarginDp
        // "16K" 반폭(~7.5dp) + 2.5dp 여유 = 10dp 이상을 cornerInsetDp 안쪽에 확보
        val scaleFactor = (2f * norm16k - 1f).coerceAtLeast(0.5f)
        val requiredPadDp = (cornerInsetDp + 10f - builtIn16kRightMarginDp) / scaleFactor
        return requiredPadDp.coerceIn(RTA_MIN_CORNER_SAFE_PAD_DP, RTA_MAX_CORNER_SAFE_PAD_DP)
    }

    /** 로그 축 정규화 X좌표 (`20Hz -> 0.0f`, `20kHz -> 1.0f`, `log10(f / 20) / 3.0`). */
    fun logFreqNormalizedX(freqHz: Float): Float {
        if (freqHz <= MIN_FREQ_HZ) return 0f
        if (freqHz >= MAX_FREQ_HZ) return 1f
        return (log10(freqHz.toDouble() / MIN_FREQ_HZ.toDouble()) / 3.0).toFloat().coerceIn(0f, 1f)
    }

    /** 1옥타브 정간격 ISO 10밴드 주 눈금 (정확히 10.034% 등간격: 31 · 63 · 125 · 250 · 500 · 1K · 2K · 4K · 8K · 16K). */
    data class FreqScaleTick(val freqHz: Float, val label: String, val normalizedX: Float)

    val MAJOR_OCTAVE_TICKS: List<FreqScaleTick> = listOf(
        31.25f to "31",
        62.5f to "63",
        125f to "125",
        250f to "250",
        500f to "500",
        1_000f to "1K",
        2_000f to "2K",
        4_000f to "4K",
        8_000f to "8K",
        16_000f to "16K",
    ).map { (hz, label) -> FreqScaleTick(hz, label, logFreqNormalizedX(hz)) }

    /** 반옥타브 미세 버니어 틱 (인접 주 눈금 정확 중간점 +5.017%, 라벨 없음). */
    val MINOR_HALF_OCTAVE_TICKS_X: FloatArray = FloatArray(MAJOR_OCTAVE_TICKS.size - 1) { i ->
        val midHz = MAJOR_OCTAVE_TICKS[i].freqHz * sqrt(2.0).toFloat()
        logFreqNormalizedX(midHz)
    }

    /** 샘플레이트별 60Hz 동적 Hop 크기 산출 (48kHz -> 800 샘플). */
    fun hopSizeForSampleRate(sampleRate: Int): Int {
        val sr = sampleRate.coerceAtLeast(8_000)
        return (sr / TARGET_FPS).coerceIn(256, FFT_SIZE)
    }

    /** Hann 윈도우 중심 시간 오프셋 (마이크로초, 48kHz -> 42,666 µs ≈ 42.67ms). */
    fun hannCenterOffsetUs(sampleRate: Int): Long {
        val sr = sampleRate.coerceAtLeast(8_000)
        return (FFT_SIZE / 2L) * 1_000_000L / sr
    }

    /** dt 독립 지수 EMA 계수: alpha = 1 - exp(-dt / tau). */
    fun emaAlpha(dtSec: Float, tauSec: Float): Float {
        if (dtSec <= 0f) return 0f
        if (tauSec <= 0f) return 1f
        return (1.0 - exp((-dtSec / tauSec).toDouble())).toFloat().coerceIn(0f, 1f)
    }

    /**
     * C¹ 연속 천장 `tanh` 소프트 리미터:
     * [knee](기본 0.85f) 이하에서는 선형 그대로 통과하고, 초과 구간은 탄력 있게 1.0f에 점근 수렴하여
     * 고출력 피크에서도 납작한 클리핑 없이 OPUS 774 아래 안전 영역을 지킵니다.
     */
    fun softLimit(x: Float, knee: Float = SOFT_LIMIT_KNEE): Float {
        if (x <= 0f) return 0f
        val k = knee.coerceIn(0.1f, 0.99f)
        if (x <= k) return x
        val headroom = 1f - k
        return (k + headroom * tanh(((x - k) / headroom).toDouble()).toFloat()).coerceIn(0f, 1f)
    }

    /**
     * 비선형 다이나믹 확장(`rawNorm^1.40`) 후 `85%` `tanh` 소프트 리미터를 적용해
     * 골짜기는 깊게 파이고 보컬·스네어 피크만 날카롭게 솟는 산맥 실루엣을 생성합니다.
     */
    fun shapeDynamicHeight(rawNorm: Float): Float {
        if (rawNorm <= 0f) return 0f
        val safeNorm = rawNorm.coerceAtMost(2.5f)
        val expanded = safeNorm.toDouble().pow(DYNAMIC_GAMMA.toDouble()).toFloat()
        return softLimit(expanded, SOFT_LIMIT_KNEE)
    }

    /** 정점 인덱스 [index]의 로그 스케일 중심 주파수(Hz). */
    fun vertexFrequencyHz(index: Int, vertexCount: Int = VERTEX_COUNT): Float {
        val n = vertexCount.coerceAtLeast(2)
        val u = index.coerceIn(0, n - 1).toFloat() / (n - 1).toFloat()
        return (MIN_FREQ_HZ.toDouble() * (MAX_FREQ_HZ.toDouble() / MIN_FREQ_HZ.toDouble()).pow(u.toDouble())).toFloat()
    }

    /** 좌우 외곽 1.2% 정점 코사인 엣지 테이퍼 계수 (양 끝 정확히 0f, 22Hz~18.2kHz 내부 1f). */
    fun edgeTaperGain(index: Int, vertexCount: Int = VERTEX_COUNT): Float {
        val n = vertexCount.coerceAtLeast(2)
        val u = index.coerceIn(0, n - 1).toFloat() / (n - 1).toFloat()
        val w = EDGE_TAPER_FRACTION
        if (w <= 0f) return 1f
        return when {
            u <= 0f || u >= 1f -> 0f
            u < w -> (0.5 * (1.0 - cos(PI * (u / w)))).toFloat()
            u > 1f - w -> (0.5 * (1.0 - cos(PI * ((1f - u) / w)))).toFloat()
            else -> 1f
        }
    }

    /**
     * 최종 화면 Y배열 1패스 3-탭 공간 스무딩 `[0.25, 0.50, 0.25]`.
     * `midX` 수평 접선 `cubicTo` 직전 단 1회 적용하여 고음역 첨점을 매끈하게 완화하며,
     * 양 끝 정점(`0`, `count - 1`)은 항상 `0f`에 고정합니다 (사전 할당 버퍼 재사용, GC 0).
     */
    fun applySpatialSmoothing3Tap(
        src: FloatArray,
        dst: FloatArray,
        count: Int = min(src.size, dst.size),
    ) {
        if (count <= 0) return
        if (count <= 2) {
            for (i in 0 until count) dst[i] = 0f
            return
        }
        dst[0] = 0f
        val last = count - 1
        for (i in 1 until last) {
            val smoothed = 0.25f * src[i - 1] + 0.50f * src[i] + 0.25f * src[i + 1]
            dst[i] = if (smoothed < PAUSE_ZERO_EPSILON) 0f else smoothed.coerceIn(0f, 1f)
        }
        dst[last] = 0f
    }
}

/**
 * 148정점 Mastering Horizon RTA v2 프레임 스냅샷 (사전 할당 후 재사용, GC 0).
 */
class MasteringRtaFrame(
    val vertexCount: Int = RtaConfig.VERTEX_COUNT,
) {
    /** 각 로그 주파수 정점의 최종 정규화 높이 (0f..1f, 다이나믹 확장·tanh 리미터·엣지 테이퍼 적용 완료). */
    val vertices: FloatArray = FloatArray(vertexCount)

    /** 틸트 보정 완료된 정점별 dB 스펙트럼 (Pre/Post 기준 오프셋 정규화용, GC 0). */
    val tiltDb: FloatArray = FloatArray(vertexCount) { Float.NEGATIVE_INFINITY }

    /** 해당 프레임에 적용된 완만 오토게인 오프셋 (dB) — Post-DSP가 동일 기준 평면 공유. */
    var autoGainOffsetDb: Float = 0f

    /** 능선 피크 미세 강조용 프레임 최대 에너지 (0f..1f). */
    var peakEnergy: Float = 0f

    /** EMA 스무딩된 프레임 AC RMS 평균 레벨 (dBFS, -62 dBFS 이하 무음 게이트 기준). */
    var avgLevelDb: Float = Float.NEGATIVE_INFINITY

    /** Hann 윈도우 중심 보정이 적용된 미디어 타임스탬프 (µs). */
    var timestampUs: Long = 0L

    fun clear() {
        vertices.fill(0f)
        tiltDb.fill(Float.NEGATIVE_INFINITY)
        autoGainOffsetDb = 0f
        peakEnergy = 0f
        avgLevelDb = Float.NEGATIVE_INFINITY
        timestampUs = 0L
    }

    fun copyFrom(other: MasteringRtaFrame) {
        val n = min(vertexCount, other.vertexCount)
        System.arraycopy(other.vertices, 0, vertices, 0, n)
        System.arraycopy(other.tiltDb, 0, tiltDb, 0, n)
        autoGainOffsetDb = other.autoGainOffsetDb
        peakEnergy = other.peakEnergy
        avgLevelDb = other.avgLevelDb
        timestampUs = other.timestampUs
    }

    /** 평균 레벨이 -62 dBFS 무음 게이트 이하인지 여부. */
    fun isBelowSilenceGate(): Boolean =
        !avgLevelDb.isFinite() || avgLevelDb <= RtaConfig.SILENCE_GATE_DB

    /** 일시정지/무음 시 탄도 감쇠로 0px까지 부드럽게 수렴 (~350ms). */
    fun decayToSilence(dtSec: Float) {
        val dt = dtSec.coerceIn(0.001f, 0.08f)
        val mult = exp((-dt / RtaConfig.PAUSE_DECAY_TAU_SEC).toDouble()).toFloat()
        val linearStep = dt * RtaConfig.PAUSE_LINEAR_FLOOR_RATE
        var peak = 0f
        for (i in 0 until vertexCount) {
            val v = vertices[i]
            if (v <= 0f) continue
            val next = max(0f, min(v * mult, v - linearStep * 0.25f))
            val cleaned = if (next < RtaConfig.PAUSE_ZERO_EPSILON) 0f else next
            vertices[i] = cleaned
            if (cleaned > peak) peak = cleaned
        }
        tiltDb.fill(Float.NEGATIVE_INFINITY)
        peakEnergy = peak
        avgLevelDb = Float.NEGATIVE_INFINITY
    }

    fun isZero(): Boolean {
        if (peakEnergy >= RtaConfig.PAUSE_ZERO_EPSILON) return false
        for (i in 0 until vertexCount) {
            if (vertices[i] >= RtaConfig.PAUSE_ZERO_EPSILON) return false
        }
        return true
    }
}

/**
 * 순수 Kotlin 4096-pt 1/14-옥타브 Mastering Horizon RTA v2 DSP 엔진.
 *
 * 파이프라인 (프레임당 GC 할당 0):
 * 1. Hann 윈도우 + 비트 리버스 배치 + 제자리 Radix-2 Cooley-Tukey 4096-pt FFT
 * 2. 파워 스펙트럼(`re² + im²`) + `O(1)` Prefix Sum 1/14-옥타브(`±1/28 oct`) 구간 평균 스무딩
 * 3. 148개 로그 정점(20Hz–20kHz) 이원화 X축 매핑 (저역: 인접 빈 선형 보간 / 고역: Peak Max)
 * 4. 선형 크기(`sqrt(avgPower)`) 도메인 dt 독립 비대칭 EMA (Attack 20ms / Release 170ms)
 * 5. 최종 단 1회 dB 변환 + +3.8 dB/oct(1kHz 피벗) 틸트 + 2초 완만 오토게인 + 40dB 창[-48,-8]
 *    + `pow(1.40)` 비선형 확장 + 85% `tanh` 소프트 리미터 + 4% 코사인 엣지 테이퍼링
 */
class MasteringHorizonRtaAnalyzer(
    val vertexCount: Int = RtaConfig.VERTEX_COUNT,
) {
    private val re = FloatArray(RtaConfig.FFT_SIZE)
    private val im = FloatArray(RtaConfig.FFT_SIZE)
    private val power = FloatArray(RtaConfig.HALF_FFT + 1)
    private val prefixSum = DoubleArray(RtaConfig.HALF_FFT + 2)
    private val smoothedPower = FloatArray(RtaConfig.HALF_FFT + 1)
    private val emaMagnitude = FloatArray(vertexCount)
    private val vertexDb = FloatArray(vertexCount) { Float.NEGATIVE_INFINITY }
    private val rawShapedVertices = FloatArray(vertexCount)
    private var emaRmsLevel: Float = 0f

    // 2초 완만 오토게인 상태 (프레임당 GC 할당 0, reset() 시 기준 헤드룸으로 초기화)
    private var autoGainPeakDb: Float = RtaConfig.DB_CEIL - RtaConfig.AUTO_GAIN_HEADROOM_DB
    internal var currentAutoGainOffsetDb: Float = 0f
        private set

    // 샘플레이트 의존 사전 계산 테이블 (SR 변경 시에만 갱신)
    private var cachedSampleRate: Int = 0
    private val smoothLoBin = IntArray(RtaConfig.HALF_FFT + 1)
    private val smoothHiBin = IntArray(RtaConfig.HALF_FFT + 1)

    // 148정점 X축 이원화 매핑 테이블
    private val vertexUseLinearInterp = BooleanArray(vertexCount)
    private val vertexLowBin = IntArray(vertexCount)
    private val vertexHighBin = IntArray(vertexCount)
    private val vertexInterpFrac = FloatArray(vertexCount)
    private val vertexNyquistMask = FloatArray(vertexCount)

    // 정점별 고정 테이블 (주파수, 틸트 dB, 좌우 4% 코사인 테이퍼)
    val vertexFreqsHz: FloatArray = FloatArray(vertexCount) { i ->
        RtaConfig.vertexFrequencyHz(i, vertexCount)
    }
    val vertexTiltDb: FloatArray = FloatArray(vertexCount) { i ->
        val ratio = (vertexFreqsHz[i] / RtaConfig.TILT_PIVOT_HZ).toDouble()
        (RtaConfig.TILT_DB_PER_OCT * (ln(ratio) / LN2)).toFloat()
    }
    val vertexEdgeTaper: FloatArray = FloatArray(vertexCount) { i ->
        RtaConfig.edgeTaperGain(i, vertexCount)
    }

    fun reset() {
        emaMagnitude.fill(0f)
        vertexDb.fill(Float.NEGATIVE_INFINITY)
        rawShapedVertices.fill(0f)
        emaRmsLevel = 0f
        power.fill(0f)
        smoothedPower.fill(0f)
        prefixSum.fill(0.0)
        autoGainPeakDb = RtaConfig.DB_CEIL - RtaConfig.AUTO_GAIN_HEADROOM_DB
        currentAutoGainOffsetDb = 0f
    }

    internal fun ensureTables(sampleRate: Int) {
        val sr = sampleRate.coerceAtLeast(8_000)
        if (cachedSampleRate == sr) return
        cachedSampleRate = sr

        // 1. 1/12 옥타브 (±1/24 oct) Prefix Sum 구간 테이블
        val halfOctRatio = 2.0.pow(1.0 / (2.0 * RtaConfig.PPO))
        smoothLoBin[0] = 0
        smoothHiBin[0] = 0
        for (k in 1..RtaConfig.HALF_FFT) {
            val lo = (k.toDouble() / halfOctRatio).roundToInt().coerceIn(1, k)
            val hi = (k.toDouble() * halfOctRatio).roundToInt().coerceIn(k, RtaConfig.HALF_FFT)
            smoothLoBin[k] = lo
            smoothHiBin[k] = hi
        }

        // 2. 88정점 로그 X축 이원화 매핑 테이블 (저역: 선형 보간 / 고역: Peak Max)
        val binHz = sr.toDouble() / RtaConfig.FFT_SIZE
        val nyquistHz = sr * 0.5
        val logStep = (RtaConfig.MAX_FREQ_HZ.toDouble() / RtaConfig.MIN_FREQ_HZ.toDouble())
            .pow(1.0 / (vertexCount - 1).coerceAtLeast(1))
        val halfStep = sqrt(logStep)

        for (i in 0 until vertexCount) {
            val fCenter = vertexFreqsHz[i].toDouble()
            val fLo = fCenter / halfStep
            val fHi = fCenter * halfStep
            val binExact = fCenter / binHz
            val binLoF = fLo / binHz
            val binHiF = fHi / binHz

            // 나이퀴스트 초과 정점 안전 마스킹 (44.1kHz 이하 환경 보호)
            vertexNyquistMask[i] = when {
                fCenter >= nyquistHz * 0.99 -> 0f
                fCenter > nyquistHz * 0.92 -> {
                    val t = ((nyquistHz * 0.99 - fCenter) / (nyquistHz * 0.07)).coerceIn(0.0, 1.0)
                    t.toFloat()
                }
                else -> 1f
            }

            if (binHiF - binLoF < 1.0) {
                // 저역: 1개 FFT 빈이 여러 정점에 걸침 -> 인접 빈 선형 보간
                vertexUseLinearInterp[i] = true
                val k0 = floor(binExact).toInt().coerceIn(1, RtaConfig.HALF_FFT - 1)
                vertexLowBin[i] = k0
                vertexHighBin[i] = k0 + 1
                vertexInterpFrac[i] = (binExact - k0).toFloat().coerceIn(0f, 1f)
            } else {
                // 고역: 여러 FFT 빈이 1개 정점 구간에 모임 -> Peak Max
                vertexUseLinearInterp[i] = false
                val kStart = floor(binLoF).toInt().coerceIn(1, RtaConfig.HALF_FFT)
                val kEnd = ceil(binHiF).toInt().coerceIn(kStart, RtaConfig.HALF_FFT)
                vertexLowBin[i] = kStart
                vertexHighBin[i] = kEnd
                vertexInterpFrac[i] = 0f
            }
        }
    }

    /**
     * 테스트/검증용 헬퍼: 원형 버퍼에서 1/12 옥타브 스무딩 완료된 파워 배열을 조회합니다.
     */
    internal fun smoothedPowerAt(bin: Int): Float = smoothedPower[bin.coerceIn(0, RtaConfig.HALF_FFT)]

    /**
     * 테스트/검증용 헬퍼: 정점 [index]가 저역 선형 보간 모드인지 반환합니다.
     */
    internal fun isLinearInterpVertex(index: Int, sampleRate: Int): Boolean {
        ensureTables(sampleRate)
        return vertexUseLinearInterp[index.coerceIn(0, vertexCount - 1)]
    }

    /**
     * 원형 슬라이딩 버퍼 [ring]에서 [startIdx]부터 4096 샘플을 분석하여 [out]에 기록합니다.
     * [ringMask]는 `ring.size - 1` (2의 거듭제곱)이어야 합니다.
     */
    fun processCircularWindow(
        ring: FloatArray,
        ringMask: Int,
        startIdx: Int,
        sampleRate: Int,
        hopSamples: Int,
        centerTimestampUs: Long,
        out: MasteringRtaFrame,
    ) {
        val sr = sampleRate.coerceAtLeast(8_000)
        ensureTables(sr)

        // 1. Hann 윈도우 적용 + 비트 리버스 배치 + 프레임 AC RMS 산출 (-62 dBFS 무음 게이트용)
        var sum = 0.0
        var sumSq = 0.0
        for (i in 0 until RtaConfig.FFT_SIZE) {
            val raw = ring[(startIdx + i) and ringMask]
            val x = if (raw.isFinite()) raw else 0f
            val xd = x.toDouble()
            sum += xd
            sumSq += xd * xd
            val dst = BIT_REV[i]
            re[dst] = x * HANN[i]
            im[dst] = 0f
        }
        val mean = sum / RtaConfig.FFT_SIZE
        val acVariance = (sumSq / RtaConfig.FFT_SIZE - mean * mean).coerceAtLeast(0.0)
        val frameRms = sqrt(acVariance).toFloat()

        // 2. 제자리(In-Place) Radix-2 Cooley-Tukey 4096-pt FFT
        var halfSize = 1
        var tableStep = RtaConfig.FFT_SIZE shr 1
        while (halfSize < RtaConfig.FFT_SIZE) {
            val step = halfSize shl 1
            var i = 0
            while (i < RtaConfig.FFT_SIZE) {
                var t = 0
                for (j in 0 until halfSize) {
                    val a = i + j
                    val b = a + halfSize
                    val wr = COS_TAB[t]
                    val wi = SIN_TAB[t]
                    val tr = wr * re[b] - wi * im[b]
                    val ti = wr * im[b] + wi * re[b]
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                    t += tableStep
                }
                i += step
            }
            halfSize = step
            tableStep = tableStep shr 1
        }

        // 3. 파워 스펙트럼(re² + im²) + Prefix Sum O(1) 누적합 구축
        //    Hann coherent gain(0.5) + single-sided 보정: amplitude 1.0 sine -> magnitude 1.0 (0 dBFS)
        val normScale = 4f / RtaConfig.FFT_SIZE
        val powerScale = normScale * normScale
        val dcPowerScale = (2f / RtaConfig.FFT_SIZE) * (2f / RtaConfig.FFT_SIZE)

        val p0 = (re[0] * re[0] + im[0] * im[0]) * dcPowerScale
        power[0] = p0
        prefixSum[0] = 0.0
        prefixSum[1] = p0.toDouble()
        for (k in 1 until RtaConfig.HALF_FFT) {
            val r = re[k]
            val q = im[k]
            val pk = (r * r + q * q) * powerScale
            power[k] = pk
            prefixSum[k + 1] = prefixSum[k] + pk.toDouble()
        }
        val pNyq = (re[RtaConfig.HALF_FFT] * re[RtaConfig.HALF_FFT] + im[RtaConfig.HALF_FFT] * im[RtaConfig.HALF_FFT]) * dcPowerScale
        power[RtaConfig.HALF_FFT] = pNyq
        prefixSum[RtaConfig.HALF_FFT + 1] = prefixSum[RtaConfig.HALF_FFT] + pNyq.toDouble()

        // 4. 1/14 옥타브(±1/28 oct) O(1) Prefix Sum 파워 평균 스무딩
        smoothedPower[0] = p0
        for (k in 1..RtaConfig.HALF_FFT) {
            val lo = smoothLoBin[k]
            val hi = smoothHiBin[k]
            val count = (hi - lo + 1).coerceAtLeast(1)
            val sum = prefixSum[hi + 1] - prefixSum[lo]
            smoothedPower[k] = if (sum > 0.0) (sum / count).toFloat() else 0f
        }

        // 5. 148개 로그 정점 이원화 X축 매핑 + 선형 크기 dt 독립 비대칭 EMA (20ms/170ms) + 단일 dB/틸트 산출
        val safeHop = hopSamples.coerceIn(1, RtaConfig.FFT_SIZE)
        val dtSec = safeHop.toFloat() / sr.toFloat()
        val attackAlpha = RtaConfig.emaAlpha(dtSec, RtaConfig.EMA_ATTACK_SEC)
        val releaseAlpha = RtaConfig.emaAlpha(dtSec, RtaConfig.EMA_RELEASE_SEC)

        val outCount = min(vertexCount, out.vertexCount)
        var frameMaxDb = Float.NEGATIVE_INFINITY
        for (v in 0 until outCount) {
            val mappedPower: Float = if (vertexUseLinearInterp[v]) {
                val k0 = vertexLowBin[v]
                val k1 = vertexHighBin[v]
                val frac = vertexInterpFrac[v]
                val pLo = smoothedPower[k0]
                val pHi = smoothedPower[k1]
                pLo + (pHi - pLo) * frac
            } else {
                val kStart = vertexLowBin[v]
                val kEnd = vertexHighBin[v]
                var maxP = 0f
                for (k in kStart..kEnd) {
                    val p = smoothedPower[k]
                    if (p > maxP) maxP = p
                }
                maxP
            }

            // 선형 크기(sqrt(avgPower)) 도메인 비대칭 EMA
            val linearMag = sqrt(mappedPower.coerceAtLeast(0f)) * vertexNyquistMask[v]
            val prev = emaMagnitude[v]
            val alpha = if (linearMag >= prev) attackAlpha else releaseAlpha
            val next = prev + (linearMag - prev) * alpha
            val emaClean = if (next < RtaConfig.LINEAR_SILENCE_FLOOR) 0f else next
            emaMagnitude[v] = emaClean

            if (emaClean <= 0f) {
                vertexDb[v] = Float.NEGATIVE_INFINITY
            } else {
                val db = 20f * log10(max(emaClean, RtaConfig.EPSILON)) + vertexTiltDb[v]
                vertexDb[v] = db
                if (vertexEdgeTaper[v] >= 0.5f && db > frameMaxDb) {
                    frameMaxDb = db
                }
            }
        }

        // 6. 최근 ~2초 완만 피크 추적 오토게인 (무음 게이트 -64 dBFS 미만 시 홀드하여 노이즈 펌핑 차단)
        if (frameMaxDb > RtaConfig.AUTO_GAIN_SILENCE_GATE_DB) {
            val agTau = if (frameMaxDb >= autoGainPeakDb) {
                RtaConfig.AUTO_GAIN_ATTACK_SEC
            } else {
                RtaConfig.AUTO_GAIN_RELEASE_SEC
            }
            val agAlpha = RtaConfig.emaAlpha(dtSec, agTau)
            autoGainPeakDb += (frameMaxDb - autoGainPeakDb) * agAlpha
            val targetPeakDb = RtaConfig.DB_CEIL - RtaConfig.AUTO_GAIN_HEADROOM_DB
            currentAutoGainOffsetDb = (targetPeakDb - autoGainPeakDb).coerceIn(
                RtaConfig.AUTO_GAIN_MIN_OFFSET_DB,
                RtaConfig.AUTO_GAIN_MAX_OFFSET_DB,
            )
        }

        // 7. 40dB 표시 창[-48, -8] + pow(1.40) 비선형 다이나믹 확장 + 85% tanh 소프트 리미터 + 4% 엣지 테이퍼
        val agOffsetDb = currentAutoGainOffsetDb
        for (v in 0 until outCount) {
            val db = vertexDb[v]
            val shapedTapered = if (emaMagnitude[v] <= 0f || !db.isFinite()) {
                0f
            } else {
                val adjDb = db + agOffsetDb
                val rawNorm = ((adjDb - RtaConfig.DB_FLOOR) / RtaConfig.DB_RANGE).coerceAtLeast(0f)
                val shaped = RtaConfig.shapeDynamicHeight(rawNorm)
                val tapered = shaped * vertexEdgeTaper[v]
                if (tapered < RtaConfig.PAUSE_ZERO_EPSILON) 0f else tapered
            }
            rawShapedVertices[v] = shapedTapered
        }

        // 8. 최종 화면 Y배열 1패스 3-탭 공간 스무딩 [0.25, 0.50, 0.25] (고음역 첨점 보정, GC 0)
        RtaConfig.applySpatialSmoothing3Tap(rawShapedVertices, out.vertices, outCount)
        var framePeak = 0f
        for (v in 0 until outCount) {
            val h = out.vertices[v]
            if (h > framePeak) framePeak = h
        }

        // 9. EMA AC RMS 평균 레벨 및 Pre/Post 기준 정렬용 tiltDb · autoGainOffsetDb 저장
        val rmsAlpha = if (frameRms >= emaRmsLevel) attackAlpha else releaseAlpha
        val nextRms = emaRmsLevel + (frameRms - emaRmsLevel) * rmsAlpha
        emaRmsLevel = if (nextRms < RtaConfig.LINEAR_SILENCE_FLOOR) 0f else nextRms
        System.arraycopy(vertexDb, 0, out.tiltDb, 0, outCount)
        out.autoGainOffsetDb = agOffsetDb
        out.avgLevelDb = if (emaRmsLevel <= 0f) {
            Float.NEGATIVE_INFINITY
        } else {
            20f * log10(max(emaRmsLevel, RtaConfig.EPSILON))
        }
        out.peakEnergy = framePeak
        out.timestampUs = centerTimestampUs
    }

    companion object {
        private val LN2: Double = ln(2.0)

        private val HANN = FloatArray(RtaConfig.FFT_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (RtaConfig.FFT_SIZE - 1)))).toFloat()
        }

        private val BIT_REV = IntArray(RtaConfig.FFT_SIZE) { i ->
            var x = i
            var r = 0
            for (b in 0 until RtaConfig.FFT_BITS) {
                r = (r shl 1) or (x and 1)
                x = x ushr 1
            }
            r
        }

        private val COS_TAB = FloatArray(RtaConfig.HALF_FFT) { k ->
            cos(-2.0 * PI * k / RtaConfig.FFT_SIZE).toFloat()
        }

        private val SIN_TAB = FloatArray(RtaConfig.HALF_FFT) { k ->
            sin(-2.0 * PI * k / RtaConfig.FFT_SIZE).toFloat()
        }
    }
}

/**
 * Lock-Free Sequence-Lock 기반 마이크로초 타임스탬프 RTA 링 버퍼 (할당 0).
 * 256 슬롯(60Hz 기준 ~4.27초)으로 대용량 오디오 파이프라인 선행 버퍼와
 * 블루투스 싱크 오프셋(최대 1200ms)을 끊김 없이 동기화합니다.
 */
class TimestampedRtaRingBuffer(
    private val capacity: Int = RtaConfig.RING_BUFFER_CAPACITY,
    private val vertexCount: Int = RtaConfig.VERTEX_COUNT,
) {
    private val mask = capacity - 1

    init {
        require(capacity > 0 && (capacity and mask) == 0) { "capacity must be a power of 2" }
    }

    private class Slot(vertexCount: Int) {
        @Volatile var seq: Int = 0
        var timestampUs: Long = Long.MIN_VALUE
        var mediaIdHash: Int = 0
        var flushGen: Int = -1
        var peakEnergy: Float = 0f
        var avgLevelDb: Float = Float.NEGATIVE_INFINITY
        var autoGainOffsetDb: Float = 0f
        val vertices: FloatArray = FloatArray(vertexCount)
        val tiltDb: FloatArray = FloatArray(vertexCount) { Float.NEGATIVE_INFINITY }
    }

    private val slots = Array(capacity) { Slot(vertexCount) }
    private val writeCount = AtomicLong(0L)
    private val writeLock = Any()

    // UI 스레드 단일 소비자용 스크래치 버퍼 (GC 할당 0)
    private val beforeVertices = FloatArray(vertexCount)
    private val afterVertices = FloatArray(vertexCount)
    private val beforeTiltDb = FloatArray(vertexCount) { Float.NEGATIVE_INFINITY }
    private val afterTiltDb = FloatArray(vertexCount) { Float.NEGATIVE_INFINITY }
    private var scratchPeak: Float = 0f
    private var scratchAvgLevelDb: Float = Float.NEGATIVE_INFINITY
    private var scratchAutoGainOffsetDb: Float = 0f

    fun clear() = synchronized(writeLock) {
        for (slot in slots) {
            val s = slot.seq
            slot.seq = s + 1
            slot.timestampUs = Long.MIN_VALUE
            slot.flushGen = -1
            slot.mediaIdHash = 0
            slot.peakEnergy = 0f
            slot.avgLevelDb = Float.NEGATIVE_INFINITY
            slot.autoGainOffsetDb = 0f
            slot.tiltDb.fill(Float.NEGATIVE_INFINITY)
            slot.seq = s + 2
        }
        writeCount.set(0L)
    }

    fun publish(frame: MasteringRtaFrame, mediaIdHash: Int, flushGen: Int) = synchronized(writeLock) {
        val idx = (writeCount.get() and mask.toLong()).toInt()
        val slot = slots[idx]
        val s = slot.seq
        slot.seq = s + 1
        slot.timestampUs = frame.timestampUs
        slot.mediaIdHash = mediaIdHash
        slot.flushGen = flushGen
        slot.peakEnergy = frame.peakEnergy
        slot.avgLevelDb = frame.avgLevelDb
        slot.autoGainOffsetDb = frame.autoGainOffsetDb
        val n = min(vertexCount, frame.vertexCount)
        System.arraycopy(frame.vertices, 0, slot.vertices, 0, n)
        System.arraycopy(frame.tiltDb, 0, slot.tiltDb, 0, n)
        slot.seq = s + 2
        writeCount.incrementAndGet()
    }

    private fun readSlot(
        slotIdx: Int,
        mediaIdHash: Int,
        expectedFlushGen: Int,
        dstVertices: FloatArray,
        dstTiltDb: FloatArray,
    ): Boolean {
        val slot = slots[slotIdx]
        for (attempt in 0 until 3) {
            val s1 = slot.seq
            if ((s1 and 1) != 0) continue
            if (slot.flushGen != expectedFlushGen || slot.timestampUs == Long.MIN_VALUE) return false
            if (mediaIdHash != 0 && slot.mediaIdHash != 0 && slot.mediaIdHash != mediaIdHash) return false
            scratchPeak = slot.peakEnergy
            scratchAvgLevelDb = slot.avgLevelDb
            scratchAutoGainOffsetDb = slot.autoGainOffsetDb
            System.arraycopy(slot.vertices, 0, dstVertices, 0, vertexCount)
            System.arraycopy(slot.tiltDb, 0, dstTiltDb, 0, vertexCount)
            if (slot.seq == s1) return true
        }
        return false
    }

    /**
     * [playheadUs] 시점에 가장 인접한 전/후 RTA 프레임을 찾아 선형 보간 결과를 [out]에 기록합니다.
     * 유효 프레임이 없으면 false를 반환합니다.
     */
    fun sampleAtUs(
        playheadUs: Long,
        mediaIdHash: Int,
        expectedFlushGen: Int,
        out: MasteringRtaFrame,
    ): Boolean {
        val total = writeCount.get()
        if (total <= 0L) return false
        val scanCount = min(total, capacity.toLong()).toInt()

        var bestBeforeIdx = -1
        var bestBeforeTs = Long.MIN_VALUE
        var bestAfterIdx = -1
        var bestAfterTs = Long.MAX_VALUE

        for (offset in 0 until scanCount) {
            val idx = ((total - 1L - offset) and mask.toLong()).toInt()
            val slot = slots[idx]
            val s1 = slot.seq
            if ((s1 and 1) != 0) continue

            val fg = slot.flushGen
            val mh = slot.mediaIdHash
            val ts = slot.timestampUs
            if (slot.seq != s1) continue
            if (fg != expectedFlushGen || ts == Long.MIN_VALUE) continue
            if (mediaIdHash != 0 && mh != 0 && mh != mediaIdHash) continue

            if (ts <= playheadUs) {
                if (bestBeforeIdx < 0 || ts > bestBeforeTs) {
                    bestBeforeIdx = idx
                    bestBeforeTs = ts
                    if (bestAfterIdx >= 0 && playheadUs - bestBeforeTs <= 35_000L) break
                }
            } else {
                if (bestAfterIdx < 0 || ts < bestAfterTs) {
                    bestAfterIdx = idx
                    bestAfterTs = ts
                }
            }
        }

        var hasBefore = false
        var beforePeak = 0f
        var beforeAvgDb = Float.NEGATIVE_INFINITY
        var beforeAgDb = 0f
        if (bestBeforeIdx >= 0 && readSlot(bestBeforeIdx, mediaIdHash, expectedFlushGen, beforeVertices, beforeTiltDb)) {
            hasBefore = true
            beforePeak = scratchPeak
            beforeAvgDb = scratchAvgLevelDb
            beforeAgDb = scratchAutoGainOffsetDb
        }

        var hasAfter = false
        var afterPeak = 0f
        var afterAvgDb = Float.NEGATIVE_INFINITY
        var afterAgDb = 0f
        if (bestAfterIdx >= 0 && readSlot(bestAfterIdx, mediaIdHash, expectedFlushGen, afterVertices, afterTiltDb)) {
            hasAfter = true
            afterPeak = scratchPeak
            afterAvgDb = scratchAvgLevelDb
            afterAgDb = scratchAutoGainOffsetDb
        }

        val outCount = min(vertexCount, out.vertexCount)
        return when {
            hasBefore && hasAfter -> {
                val span = bestAfterTs - bestBeforeTs
                if (span in 1L..160_000L) {
                    val t = ((playheadUs - bestBeforeTs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                    for (i in 0 until outCount) {
                        out.vertices[i] = beforeVertices[i] + (afterVertices[i] - beforeVertices[i]) * t
                        val bDb = beforeTiltDb[i]
                        val aDb = afterTiltDb[i]
                        out.tiltDb[i] = when {
                            bDb.isFinite() && aDb.isFinite() -> bDb + (aDb - bDb) * t
                            bDb.isFinite() -> bDb
                            aDb.isFinite() -> aDb
                            else -> Float.NEGATIVE_INFINITY
                        }
                    }
                    out.peakEnergy = beforePeak + (afterPeak - beforePeak) * t
                    out.autoGainOffsetDb = beforeAgDb + (afterAgDb - beforeAgDb) * t
                    out.avgLevelDb = when {
                        beforeAvgDb.isFinite() && afterAvgDb.isFinite() ->
                            beforeAvgDb + (afterAvgDb - beforeAvgDb) * t
                        beforeAvgDb.isFinite() -> beforeAvgDb
                        afterAvgDb.isFinite() -> afterAvgDb
                        else -> Float.NEGATIVE_INFINITY
                    }
                    out.timestampUs = playheadUs
                    true
                } else if (playheadUs - bestBeforeTs <= 120_000L) {
                    System.arraycopy(beforeVertices, 0, out.vertices, 0, outCount)
                    System.arraycopy(beforeTiltDb, 0, out.tiltDb, 0, outCount)
                    out.peakEnergy = beforePeak
                    out.autoGainOffsetDb = beforeAgDb
                    out.avgLevelDb = beforeAvgDb
                    out.timestampUs = bestBeforeTs
                    true
                } else {
                    false
                }
            }
            hasBefore && (playheadUs - bestBeforeTs) in 0L..120_000L -> {
                System.arraycopy(beforeVertices, 0, out.vertices, 0, outCount)
                System.arraycopy(beforeTiltDb, 0, out.tiltDb, 0, outCount)
                out.peakEnergy = beforePeak
                out.autoGainOffsetDb = beforeAgDb
                out.avgLevelDb = beforeAvgDb
                out.timestampUs = bestBeforeTs
                true
            }
            hasAfter && (bestAfterTs - playheadUs) in 0L..120_000L -> {
                System.arraycopy(afterVertices, 0, out.vertices, 0, outCount)
                System.arraycopy(afterTiltDb, 0, out.tiltDb, 0, outCount)
                out.peakEnergy = afterPeak
                out.autoGainOffsetDb = afterAgDb
                out.avgLevelDb = afterAvgDb
                out.timestampUs = bestAfterTs
                true
            }
            else -> false
        }
    }
}
