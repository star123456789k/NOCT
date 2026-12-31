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

/**
 * NOCT v3.0 — 20Hz–20kHz 1/12-Octave Mastering Horizon RTA 단일 기준 파라미터.
 * 모든 DSP·렌더·모션 상수를 단일 진실 원천으로 관리합니다.
 */
object RtaConfig {
    /** 4096-pt 제자리 Radix-2 FFT (48kHz 기준 ~11.72 Hz/bin). */
    const val FFT_SIZE: Int = 4096
    const val HALF_FFT: Int = FFT_SIZE / 2
    const val FFT_BITS: Int = 12

    /** 목표 프레임률 (48kHz 기준 hop = 800 샘플 = 정확히 60.0Hz). */
    const val TARGET_FPS: Int = 60
    const val FRAME_INTERVAL_NS: Long = 16_666_667L

    /** 1/12 옥타브 스무딩 (Points Per Octave = 12, 대역폭 ±1/24 oct). */
    const val PPO: Int = 12

    /** 출력 곡선 정점 수 (로그 스케일 20Hz–20kHz, 허용 범위 80..96). */
    const val VERTEX_COUNT: Int = 88
    const val MIN_FREQ_HZ: Float = 20f
    const val MAX_FREQ_HZ: Float = 20_000f

    /** 선형 크기 도메인 dt 독립 비대칭 EMA 시정수 (초). */
    const val EMA_ATTACK_SEC: Float = 0.045f
    const val EMA_RELEASE_SEC: Float = 0.220f

    /** 핑크 노이즈 평탄화 틸트 보정 (+3.5 dB/oct, 1kHz 피벗). */
    const val TILT_DB_PER_OCT: Float = 3.5f
    const val TILT_PIVOT_HZ: Float = 1_000f

    /** 최종 단일 dB 정규화 범위 (-68 dBFS ~ -6 dBFS -> 0f..1f). */
    const val DB_FLOOR: Float = -68f
    const val DB_CEIL: Float = -6f
    const val DB_RANGE: Float = DB_CEIL - DB_FLOOR

    /** 좌우 베젤 끝 4% 정점 코사인 페이드 비율 (20Hz/20kHz 자연 0 안착). */
    const val EDGE_TAPER_FRACTION: Float = 0.04f

    /** log10 언더플로우 방지 엡실론 및 완전 무음 스냅 임계치. */
    const val EPSILON: Float = 1e-12f
    const val LINEAR_SILENCE_FLOOR: Float = 1e-7f
    const val PAUSE_ZERO_EPSILON: Float = 0.002f

    /** 일시정지/정지 후 0px 안착용 탄도 감쇠 시정수 (~350ms 내 완전 0 수렴). */
    const val PAUSE_DECAY_TAU_SEC: Float = 0.090f
    const val PAUSE_LINEAR_FLOOR_RATE: Float = 1.6f

    /** 타임스탬프 링 버퍼 슬롯 수 (256 슬롯 ≈ 4.27초 @ 60Hz, 대용량 버퍼 + 최대 1200ms BT 싱크 커버). */
    const val RING_BUFFER_CAPACITY: Int = 256

    /** 레이아웃 및 시각 토큰. */
    const val MAX_HEIGHT_DP: Float = 48f
    const val STROKE_WIDTH_DP: Float = 1.1f
    const val STROKE_BASE_ALPHA: Float = 0.45f
    const val STROKE_PEAK_ALPHA: Float = 0.55f
    const val FILL_TOP_ALPHA: Float = 0.12f

    /** 고스트 피크 홀드 보조선 토큰. */
    const val GHOST_PEAK_STROKE_DP: Float = 0.5f
    const val GHOST_PEAK_ALPHA: Float = 0.14f
    const val GHOST_PEAK_HOLD_SEC: Float = 0.22f
    const val GHOST_PEAK_FALL_RATE_PER_SEC: Float = 0.55f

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

    /** 정점 인덱스 [index]의 로그 스케일 중심 주파수(Hz). */
    fun vertexFrequencyHz(index: Int, vertexCount: Int = VERTEX_COUNT): Float {
        val n = vertexCount.coerceAtLeast(2)
        val u = index.coerceIn(0, n - 1).toFloat() / (n - 1).toFloat()
        return (MIN_FREQ_HZ.toDouble() * (MAX_FREQ_HZ.toDouble() / MIN_FREQ_HZ.toDouble()).pow(u.toDouble())).toFloat()
    }

    /** 좌우 외곽 4% 정점 코사인 엣지 테이퍼 계수 (양 끝 정확히 0f, 내부 1f). */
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
}

/**
 * 88정점 Mastering Horizon RTA 프레임 스냅샷 (사전 할당 후 재사용, GC 0).
 */
class MasteringRtaFrame(
    val vertexCount: Int = RtaConfig.VERTEX_COUNT,
) {
    /** 각 로그 주파수 정점의 최종 정규화 높이 (0f..1f, 엣지 테이퍼링 적용 완료). */
    val vertices: FloatArray = FloatArray(vertexCount)

    /** 능선 피크 미세 강조용 프레임 최대 에너지 (0f..1f). */
    var peakEnergy: Float = 0f

    /** Hann 윈도우 중심 보정이 적용된 미디어 타임스탬프 (µs). */
    var timestampUs: Long = 0L

    fun clear() {
        vertices.fill(0f)
        peakEnergy = 0f
        timestampUs = 0L
    }

    fun copyFrom(other: MasteringRtaFrame) {
        val n = min(vertexCount, other.vertexCount)
        System.arraycopy(other.vertices, 0, vertices, 0, n)
        peakEnergy = other.peakEnergy
        timestampUs = other.timestampUs
    }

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
        peakEnergy = peak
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
 * 순수 Kotlin 4096-pt 1/12-옥타브 Mastering Horizon RTA DSP 엔진.
 *
 * 파이프라인 (프레임당 GC 할당 0):
 * 1. Hann 윈도우 + 비트 리버스 배치 + 제자리 Radix-2 Cooley-Tukey 4096-pt FFT
 * 2. 파워 스펙트럼(`re² + im²`) + `O(1)` Prefix Sum 1/12-옥타브(`±1/24 oct`) 구간 평균 스무딩
 * 3. 88개 로그 정점(20Hz–20kHz) 이원화 X축 매핑 (저역: 인접 빈 선형 보간 / 고역: Peak Max)
 * 4. 선형 크기(`sqrt(avgPower)`) 도메인 dt 독립 비대칭 EMA (Attack 45ms / Release 220ms)
 * 5. 최종 단 1회 dB 변환 + +3.5 dB/oct(1kHz 피벗) 틸트 보정 + [-68, -6] dBFS 클램핑 + 4% 코사인 엣지 테이퍼링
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

    // 샘플레이트 의존 사전 계산 테이블 (SR 변경 시에만 갱신)
    private var cachedSampleRate: Int = 0
    private val smoothLoBin = IntArray(RtaConfig.HALF_FFT + 1)
    private val smoothHiBin = IntArray(RtaConfig.HALF_FFT + 1)

    // 88정점 X축 이원화 매핑 테이블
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
        power.fill(0f)
        smoothedPower.fill(0f)
        prefixSum.fill(0.0)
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

        // 1. Hann 윈도우 적용 + 비트 리버스 배치
        for (i in 0 until RtaConfig.FFT_SIZE) {
            val raw = ring[(startIdx + i) and ringMask]
            val x = if (raw.isFinite()) raw else 0f
            val dst = BIT_REV[i]
            re[dst] = x * HANN[i]
            im[dst] = 0f
        }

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

        // 4. 1/12 옥타브(±1/24 oct) O(1) Prefix Sum 파워 평균 스무딩
        smoothedPower[0] = p0
        for (k in 1..RtaConfig.HALF_FFT) {
            val lo = smoothLoBin[k]
            val hi = smoothHiBin[k]
            val count = (hi - lo + 1).coerceAtLeast(1)
            val sum = prefixSum[hi + 1] - prefixSum[lo]
            smoothedPower[k] = if (sum > 0.0) (sum / count).toFloat() else 0f
        }

        // 5. 88개 로그 정점 이원화 X축 매핑 + 선형 크기 dt 독립 비대칭 EMA + 최종 단 1회 dB/틸트/정규화/테이퍼
        val safeHop = hopSamples.coerceIn(1, RtaConfig.FFT_SIZE)
        val dtSec = safeHop.toFloat() / sr.toFloat()
        val attackAlpha = RtaConfig.emaAlpha(dtSec, RtaConfig.EMA_ATTACK_SEC)
        val releaseAlpha = RtaConfig.emaAlpha(dtSec, RtaConfig.EMA_RELEASE_SEC)

        var framePeak = 0f
        val outCount = min(vertexCount, out.vertexCount)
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

            // 최종 단 1회 dB 변환 + +3.5 dB/oct 틸트 + [-68, -6] 클램핑 + 4% 엣지 테이퍼
            val finalHeight = if (emaClean <= 0f) {
                0f
            } else {
                val db = 20f * log10(max(emaClean, RtaConfig.EPSILON)) + vertexTiltDb[v]
                val norm = ((db - RtaConfig.DB_FLOOR) / RtaConfig.DB_RANGE).coerceIn(0f, 1f)
                val tapered = norm * vertexEdgeTaper[v]
                if (tapered < RtaConfig.PAUSE_ZERO_EPSILON) 0f else tapered
            }

            out.vertices[v] = finalHeight
            if (finalHeight > framePeak) framePeak = finalHeight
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
        val vertices: FloatArray = FloatArray(vertexCount)
    }

    private val slots = Array(capacity) { Slot(vertexCount) }
    private val writeCount = AtomicLong(0L)
    private val writeLock = Any()

    // UI 스레드 단일 소비자용 스크래치 버퍼 (GC 할당 0)
    private val beforeVertices = FloatArray(vertexCount)
    private val afterVertices = FloatArray(vertexCount)
    private var scratchPeak: Float = 0f

    fun clear() = synchronized(writeLock) {
        for (slot in slots) {
            val s = slot.seq
            slot.seq = s + 1
            slot.timestampUs = Long.MIN_VALUE
            slot.flushGen = -1
            slot.mediaIdHash = 0
            slot.peakEnergy = 0f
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
        System.arraycopy(frame.vertices, 0, slot.vertices, 0, min(vertexCount, frame.vertexCount))
        slot.seq = s + 2
        writeCount.incrementAndGet()
    }

    private fun readSlot(
        slotIdx: Int,
        mediaIdHash: Int,
        expectedFlushGen: Int,
        dstVertices: FloatArray,
    ): Boolean {
        val slot = slots[slotIdx]
        for (attempt in 0 until 3) {
            val s1 = slot.seq
            if ((s1 and 1) != 0) continue
            if (slot.flushGen != expectedFlushGen || slot.timestampUs == Long.MIN_VALUE) return false
            if (mediaIdHash != 0 && slot.mediaIdHash != 0 && slot.mediaIdHash != mediaIdHash) return false
            scratchPeak = slot.peakEnergy
            System.arraycopy(slot.vertices, 0, dstVertices, 0, vertexCount)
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
        if (bestBeforeIdx >= 0 && readSlot(bestBeforeIdx, mediaIdHash, expectedFlushGen, beforeVertices)) {
            hasBefore = true
            beforePeak = scratchPeak
        }

        var hasAfter = false
        var afterPeak = 0f
        if (bestAfterIdx >= 0 && readSlot(bestAfterIdx, mediaIdHash, expectedFlushGen, afterVertices)) {
            hasAfter = true
            afterPeak = scratchPeak
        }

        val outCount = min(vertexCount, out.vertexCount)
        return when {
            hasBefore && hasAfter -> {
                val span = bestAfterTs - bestBeforeTs
                if (span in 1L..160_000L) {
                    val t = ((playheadUs - bestBeforeTs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                    for (i in 0 until outCount) {
                        out.vertices[i] = beforeVertices[i] + (afterVertices[i] - beforeVertices[i]) * t
                    }
                    out.peakEnergy = beforePeak + (afterPeak - beforePeak) * t
                    out.timestampUs = playheadUs
                    true
                } else if (playheadUs - bestBeforeTs <= 120_000L) {
                    System.arraycopy(beforeVertices, 0, out.vertices, 0, outCount)
                    out.peakEnergy = beforePeak
                    out.timestampUs = bestBeforeTs
                    true
                } else {
                    false
                }
            }
            hasBefore && (playheadUs - bestBeforeTs) in 0L..120_000L -> {
                System.arraycopy(beforeVertices, 0, out.vertices, 0, outCount)
                out.peakEnergy = beforePeak
                out.timestampUs = bestBeforeTs
                true
            }
            hasAfter && (bestAfterTs - playheadUs) in 0L..120_000L -> {
                System.arraycopy(afterVertices, 0, out.vertices, 0, outCount)
                out.peakEnergy = afterPeak
                out.timestampUs = bestAfterTs
                true
            }
            else -> false
        }
    }
}
