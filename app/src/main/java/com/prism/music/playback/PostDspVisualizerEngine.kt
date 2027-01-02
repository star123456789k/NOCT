package com.prism.music.playback

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * NOCT v3.0 — Post-DSP 스펙트럼 정규화 · 정렬 엔진 (순수 Kotlin, GC 할당 0, JVM 단위 테스트 지원).
 *
 * Android 전역 출력 믹스(`Visualizer(0)`, 8-bit / ~20Hz / 1024-pt FFT)에서 캡처된 후단 스펙트럼을
 * Pre-DSP(32-bit Float PCM / 60Hz / 4096-pt FFT)와 완전히 동일한 기준 평면에 정렬합니다:
 *
 * 1. 동일한 `1/14 옥타브(PPO = 14)` `O(1)` Prefix Sum 파워 스무딩
 * 2. 동일한 `148`정점 로그 X축 이원화 매핑 (저역 선형 보간 / 고역 Peak Max)
 * 3. 동일한 `dt`-독립 비대칭 EMA (`20ms` Attack / `170ms` Release) — 60fps 렌더 프레임마다 연속 보간
 * 4. 동일한 `+3.8 dB/oct` (1kHz 피벗) 틸트 보정
 * 5. **절사 중앙값(Interquartile Trimmed-Median) 광대역 기준 오프셋 정규화** (`tau = 0.25s`):
 *    Flat EQ에서는 Pre/Post 오차가 `0.00 dB`에 수렴하고, 특정 대역 부스트/컷 시에도 기준선이 끌려가지 않습니다.
 * 6. Pre-DSP와 **동일한 `autoGainOffsetDb` · 40dB 창 `[-48, -8]` · `pow(1.40)` · `85% tanh` 소프트 리미터
 *    · 4% 엣지 테이퍼 · 3-탭 공간 스무딩**을 통과시켜 오직 실제 EQ/컨볼버 변화량만 선명하게 드러냅니다.
 */
class PostDspSpectrumProcessor(
    val vertexCount: Int = RtaConfig.VERTEX_COUNT,
) {
    private val maxHalfBins = 1024
    private val power = FloatArray(maxHalfBins + 1)
    private val prefixSum = DoubleArray(maxHalfBins + 2)
    private val smoothedPower = FloatArray(maxHalfBins + 1)
    private val smoothLoBin = IntArray(maxHalfBins + 1)
    private val smoothHiBin = IntArray(maxHalfBins + 1)

    private val vertexUseLinearInterp = BooleanArray(vertexCount)
    private val vertexLowBin = IntArray(vertexCount)
    private val vertexHighBin = IntArray(vertexCount)
    private val vertexInterpFrac = FloatArray(vertexCount)
    private val vertexNyquistMask = FloatArray(vertexCount)

    private val latestMappedLinearMag = FloatArray(vertexCount)
    private val emaMagnitude = FloatArray(vertexCount)
    private val postTiltDb = FloatArray(vertexCount) { Float.NEGATIVE_INFINITY }
    private val rawShapedVertices = FloatArray(vertexCount)
    private val diffScratch = FloatArray(vertexCount)

    private var cachedSampleRate: Int = 0
    private var cachedHalfBins: Int = 0
    private var hasTargetSpectrum: Boolean = false
    private var hasRefOffsetLock: Boolean = false
    internal var currentRefOffsetDb: Float = 0f
        private set

    val vertexFreqsHz: FloatArray = FloatArray(vertexCount) { i ->
        RtaConfig.vertexFrequencyHz(i, vertexCount)
    }
    private val vertexTiltDb: FloatArray = FloatArray(vertexCount) { i ->
        val ratio = (vertexFreqsHz[i] / RtaConfig.TILT_PIVOT_HZ).toDouble()
        (RtaConfig.TILT_DB_PER_OCT * (ln(ratio) / LN2)).toFloat()
    }
    private val vertexEdgeTaper: FloatArray = FloatArray(vertexCount) { i ->
        RtaConfig.edgeTaperGain(i, vertexCount)
    }

    fun reset() {
        latestMappedLinearMag.fill(0f)
        emaMagnitude.fill(0f)
        postTiltDb.fill(Float.NEGATIVE_INFINITY)
        rawShapedVertices.fill(0f)
        hasTargetSpectrum = false
        hasRefOffsetLock = false
        currentRefOffsetDb = 0f
    }

    private fun ensureTables(sampleRateHz: Int, halfBins: Int) {
        val sr = sampleRateHz.coerceAtLeast(8_000)
        val hb = halfBins.coerceIn(16, maxHalfBins)
        if (cachedSampleRate == sr && cachedHalfBins == hb) return
        cachedSampleRate = sr
        cachedHalfBins = hb

        val halfOctRatio = 2.0.pow(1.0 / (2.0 * RtaConfig.PPO))
        smoothLoBin[0] = 0
        smoothHiBin[0] = 0
        for (k in 1..hb) {
            val lo = (k.toDouble() / halfOctRatio).roundToInt().coerceIn(1, k)
            val hi = (k.toDouble() * halfOctRatio).roundToInt().coerceIn(k, hb)
            smoothLoBin[k] = lo
            smoothHiBin[k] = hi
        }

        val fftSize = hb * 2
        val binHz = sr.toDouble() / fftSize.toDouble()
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

            vertexNyquistMask[i] = when {
                fCenter >= nyquistHz * 0.99 -> 0f
                fCenter > nyquistHz * 0.92 ->
                    ((nyquistHz * 0.99 - fCenter) / (nyquistHz * 0.07)).coerceIn(0.0, 1.0).toFloat()
                else -> 1f
            }

            if (binHiF - binLoF < 1.0) {
                vertexUseLinearInterp[i] = true
                val k0 = floor(binExact).toInt().coerceIn(1, (hb - 1).coerceAtLeast(1))
                vertexLowBin[i] = k0
                vertexHighBin[i] = min(k0 + 1, hb)
                vertexInterpFrac[i] = (binExact - k0).toFloat().coerceIn(0f, 1f)
            } else {
                vertexUseLinearInterp[i] = false
                val kStart = floor(binLoF).toInt().coerceIn(1, hb)
                val kEnd = ceil(binHiF).toInt().coerceIn(kStart, hb)
                vertexLowBin[i] = kStart
                vertexHighBin[i] = kEnd
                vertexInterpFrac[i] = 0f
            }
        }
    }

    /**
     * Android `Visualizer.getFft` 바이트 배열을 파워 스펙트럼으로 변환하여 최신 타깃 정점 크기를 갱신합니다.
     * 포맷: `fft[0] = DC`, `fft[1] = Nyquist`, `fft[2k] = Re(k)`, `fft[2k+1] = Im(k)` (부호 있는 8-bit).
     */
    fun ingestVisualizerFftBytes(
        fftBytes: ByteArray,
        byteCount: Int,
        sampleRateHz: Int,
    ): Boolean {
        val safeLen = min(byteCount, fftBytes.size)
        if (safeLen < 64) return false
        val halfBins = (safeLen / 2).coerceIn(16, maxHalfBins)
        val invScale = 1f / 128f
        val invScaleSq = invScale * invScale

        val dc = fftBytes[0].toFloat()
        val nyq = fftBytes[1].toFloat()
        power[0] = dc * dc * invScaleSq
        var hasEnergy = false
        for (k in 1 until halfBins) {
            val re = fftBytes[2 * k].toFloat()
            val im = fftBytes[2 * k + 1].toFloat()
            val p = (re * re + im * im) * invScaleSq
            power[k] = p
            if (p > 1e-9f) hasEnergy = true
        }
        power[halfBins] = nyq * nyq * invScaleSq
        if (power[halfBins] > 1e-9f) hasEnergy = true

        ingestPowerBinsInternal(halfBins, sampleRateHz)
        return hasEnergy
    }

    /**
     * 순수 파워 스펙트럼 배열(`k = 0..halfBins`) 직접 주입 (결정론적 JVM 단위 테스트 및 범용 FFT 입력용).
     */
    fun ingestPowerBins(
        rawPower: FloatArray,
        halfBins: Int,
        sampleRateHz: Int,
    ) {
        val hb = halfBins.coerceIn(16, min(maxHalfBins, rawPower.size - 1))
        System.arraycopy(rawPower, 0, power, 0, hb + 1)
        ingestPowerBinsInternal(hb, sampleRateHz)
    }

    private fun ingestPowerBinsInternal(halfBins: Int, sampleRateHz: Int) {
        ensureTables(sampleRateHz, halfBins)

        // 1. O(1) Prefix Sum 1/14-Octave 파워 평균 스무딩
        prefixSum[0] = 0.0
        for (k in 0..halfBins) {
            prefixSum[k + 1] = prefixSum[k] + power[k].coerceAtLeast(0f).toDouble()
        }
        smoothedPower[0] = power[0]
        for (k in 1..halfBins) {
            val lo = smoothLoBin[k]
            val hi = smoothHiBin[k]
            val count = (hi - lo + 1).coerceAtLeast(1)
            val sum = prefixSum[hi + 1] - prefixSum[lo]
            smoothedPower[k] = if (sum > 0.0) (sum / count).toFloat() else 0f
        }

        // 2. 148정점 로그 X축 이원화 매핑 (저역 선형 보간 / 고역 Peak Max)
        for (v in 0 until vertexCount) {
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
            latestMappedLinearMag[v] = sqrt(mappedPower.coerceAtLeast(0f)) * vertexNyquistMask[v]
        }
        hasTargetSpectrum = true
    }

    /**
     * 60fps 렌더 프레임마다 `dt`-독립 비대칭 EMA + 절사 중앙값 기준 정규화 + 공유 오토게인/형상화를 수행합니다.
     * Pre-DSP [preFrame]과 완전히 동일한 Y 스케일로 정렬된 Post-DSP 결과를 [outPost]에 기록합니다.
     */
    fun stepFrame(
        dtSec: Float,
        preFrame: MasteringRtaFrame,
        outPost: MasteringRtaFrame,
    ): Boolean {
        if (!hasTargetSpectrum) {
            outPost.decayToSilence(dtSec)
            return false
        }
        val dt = dtSec.coerceIn(0.001f, 0.08f)
        val attackAlpha = RtaConfig.emaAlpha(dt, RtaConfig.EMA_ATTACK_SEC)
        val releaseAlpha = RtaConfig.emaAlpha(dt, RtaConfig.EMA_RELEASE_SEC)
        val outCount = min(vertexCount, outPost.vertexCount)

        // 1. Pre-DSP와 동일한 dt-독립 비대칭 EMA + 단일 dB & +3.8 dB/oct 틸트
        var hasPostSignal = false
        for (v in 0 until outCount) {
            val linearMag = latestMappedLinearMag[v]
            val prev = emaMagnitude[v]
            val alpha = if (linearMag >= prev) attackAlpha else releaseAlpha
            val next = prev + (linearMag - prev) * alpha
            val emaClean = if (next < RtaConfig.LINEAR_SILENCE_FLOOR) 0f else next
            emaMagnitude[v] = emaClean
            if (emaClean <= 0f) {
                postTiltDb[v] = Float.NEGATIVE_INFINITY
            } else {
                hasPostSignal = true
                postTiltDb[v] = 20f * log10(max(emaClean, RtaConfig.EPSILON)) + vertexTiltDb[v]
            }
        }
        if (!hasPostSignal) {
            outPost.decayToSilence(dt)
            return false
        }

        // 2. 절사 중앙값(Interquartile Trimmed-Median) 활성 대역 기준 오프셋 정규화
        //    8-bit Visualizer(0)의 -48dB 양자화 노이즈 플로어가 기준선을 끌어내리지 않도록,
        //    Pre-DSP 활성 피크 대비 -24dB 이내(실제 음악 에너지가 실린 대역) 정점만 비교에 포함합니다.
        val preCount = min(outCount, preFrame.tiltDb.size)
        var preActivePeakDb = Float.NEGATIVE_INFINITY
        for (v in 0 until preCount) {
            val f = vertexFreqsHz[v]
            if (f < REF_BAND_MIN_HZ || f > REF_BAND_MAX_HZ || vertexEdgeTaper[v] < 0.5f) continue
            val preDb = preFrame.tiltDb[v]
            if (preDb.isFinite() && preDb > preActivePeakDb) preActivePeakDb = preDb
        }
        val activeThresholdDb = max(preActivePeakDb - REF_ACTIVE_WINDOW_DB, RtaConfig.DB_FLOOR - 6f)

        var diffCount = 0
        if (preActivePeakDb.isFinite()) {
            for (v in 0 until preCount) {
                val f = vertexFreqsHz[v]
                if (f < REF_BAND_MIN_HZ || f > REF_BAND_MAX_HZ) continue
                if (vertexEdgeTaper[v] < 0.5f) continue
                val preDb = preFrame.tiltDb[v]
                val postDb = postTiltDb[v]
                if (preDb.isFinite() && postDb.isFinite() && preDb >= activeThresholdDb && postDb > REF_ACTIVE_FLOOR_DB) {
                    diffScratch[diffCount++] = preDb - postDb
                }
            }
        }

        if (diffCount >= 6) {
            // In-place insertion sort on tiny slice (<= 148 elements, zero allocation)
            for (i in 1 until diffCount) {
                val key = diffScratch[i]
                var j = i - 1
                while (j >= 0 && diffScratch[j] > key) {
                    diffScratch[j + 1] = diffScratch[j]
                    j--
                }
                diffScratch[j + 1] = key
            }
            val loIdx = (diffCount * 0.30f).toInt().coerceIn(0, diffCount - 1)
            val hiIdx = (diffCount * 0.70f).toInt().coerceIn(loIdx, diffCount - 1)
            var sum = 0.0
            var cnt = 0
            for (i in loIdx..hiIdx) {
                sum += diffScratch[i].toDouble()
                cnt++
            }
            val targetOffsetDb = (sum / cnt.coerceAtLeast(1)).toFloat().coerceIn(-48f, 48f)
            if (!hasRefOffsetLock) {
                currentRefOffsetDb = targetOffsetDb
                hasRefOffsetLock = true
            } else {
                val refAlpha = RtaConfig.emaAlpha(dt, RtaConfig.POST_REF_OFFSET_TAU_SEC)
                currentRefOffsetDb += (targetOffsetDb - currentRefOffsetDb) * refAlpha
            }
        }

        // 3. Pre-DSP와 완전히 동일한 autoGainOffsetDb · 40dB 창 · pow(1.40) · 85% tanh · 엣지 테이퍼 · 3-탭 스무딩
        val combinedOffsetDb = currentRefOffsetDb + preFrame.autoGainOffsetDb
        for (v in 0 until outCount) {
            val db = postTiltDb[v]
            val alignedDb = if (db.isFinite()) db + currentRefOffsetDb else Float.NEGATIVE_INFINITY
            outPost.tiltDb[v] = alignedDb
            val shapedTapered = if (emaMagnitude[v] <= 0f || !db.isFinite()) {
                0f
            } else {
                val adjDb = db + combinedOffsetDb
                val rawNorm = ((adjDb - RtaConfig.DB_FLOOR) / RtaConfig.DB_RANGE).coerceAtLeast(0f)
                val shaped = RtaConfig.shapeDynamicHeight(rawNorm)
                val tapered = shaped * vertexEdgeTaper[v]
                if (tapered < RtaConfig.PAUSE_ZERO_EPSILON) 0f else tapered
            }
            rawShapedVertices[v] = shapedTapered
        }

        RtaConfig.applySpatialSmoothing3Tap(rawShapedVertices, outPost.vertices, outCount)
        var framePeak = 0f
        for (v in 0 until outCount) {
            val h = outPost.vertices[v]
            if (h > framePeak) framePeak = h
        }
        outPost.peakEnergy = framePeak
        outPost.autoGainOffsetDb = preFrame.autoGainOffsetDb
        outPost.avgLevelDb = if (framePeak >= RtaConfig.PAUSE_ZERO_EPSILON) preFrame.avgLevelDb else Float.NEGATIVE_INFINITY
        outPost.timestampUs = preFrame.timestampUs
        return true
    }

    companion object {
        private val LN2: Double = ln(2.0)
        private const val REF_BAND_MIN_HZ: Float = 120f
        private const val REF_BAND_MAX_HZ: Float = 10_000f
        private const val REF_ACTIVE_FLOOR_DB: Float = -80f
        private const val REF_ACTIVE_WINDOW_DB: Float = 24f
    }
}

/**
 * Post-DSP 실시간 캡처 연결 상태 (디스플레이 및 효과 시트 / 설정 상태 안내용).
 */
enum class PostDspCaptureStatus {
    IDLE,
    PERMISSION_REQUIRED,
    CAPTURING_GLOBAL_MIX,
    CAPTURING_APP_SESSION,
    UNAVAILABLE_FALLBACK,
}

/**
 * 현재 활성 Post-DSP 캡처 상태를 UI 시트에 실시간 브로드캐스트하는 경량 상태 홀더.
 */
object PostDspCaptureTelemetry {
    private val _status = kotlinx.coroutines.flow.MutableStateFlow(PostDspCaptureStatus.IDLE)
    val statusFlow: kotlinx.coroutines.flow.StateFlow<PostDspCaptureStatus> = _status

    fun update(status: PostDspCaptureStatus) {
        if (_status.value != status) _status.value = status
    }
}

/**
 * 제로-GC Post-DSP 타임스탬프 지연 링 버퍼 (블루투스 오디오 싱크 지연 `0..1200ms` 완벽 동기화용).
 * - Visualizer 콜백 시점(`uptimeMs`)의 FFT 바이트 스냅샷을 사전 할당 슬롯에 보관합니다.
 * - 블루투스 싱크 보정이 켜져 있을 때 Pre-DSP와 정확히 동일한 지연(`targetUptimeMs = nowMs - btOffsetMs`)
 *   시점의 스냅샷을 독출해 두 곡선 간 시간차(최대 200ms+ 드리프트)를 0에 가깝게 정렬합니다.
 */
internal class TimedPostFftRing(
    val capacity: Int = 64,
    val maxBytes: Int = 1024,
) {
    private class Slot(maxBytes: Int) {
        var seq: Long = 0L
        var uptimeMs: Long = 0L
        var byteCount: Int = 0
        var sampleRateHz: Int = 48_000
        var hasEnergy: Boolean = false
        val fft: ByteArray = ByteArray(maxBytes)
    }

    private val slots = Array(capacity) { Slot(maxBytes) }
    private var writeCursor: Int = 0
    private var count: Int = 0
    private var seqCounter: Long = 0L
    @Volatile
    var latestPushUptimeMs: Long = 0L
        private set
    @Volatile
    var latestEnergyUptimeMs: Long = 0L
        private set

    fun clear() {
        writeCursor = 0
        count = 0
        latestPushUptimeMs = 0L
        latestEnergyUptimeMs = 0L
    }

    fun push(
        uptimeMs: Long,
        fft: ByteArray,
        byteCount: Int,
        sampleRateHz: Int,
        hasEnergy: Boolean,
    ): Long {
        val len = min(byteCount, min(fft.size, maxBytes))
        val slot = slots[writeCursor]
        seqCounter++
        slot.seq = seqCounter
        slot.uptimeMs = uptimeMs
        slot.byteCount = len
        slot.sampleRateHz = sampleRateHz
        slot.hasEnergy = hasEnergy
        if (len > 0) System.arraycopy(fft, 0, slot.fft, 0, len)
        writeCursor = (writeCursor + 1) % capacity
        if (count < capacity) count++
        latestPushUptimeMs = uptimeMs
        if (hasEnergy) latestEnergyUptimeMs = uptimeMs
        return seqCounter
    }

    fun pollAtUptimeMs(
        targetUptimeMs: Long,
        nowUptimeMs: Long,
        lastConsumedSeq: Long,
        dst: ByteArray,
        staleTimeoutMs: Long = RtaConfig.POST_DSP_STALE_TIMEOUT_MS,
        onSnapshot: (seq: Long, byteCount: Int, sampleRateHz: Int, isFresh: Boolean) -> Unit,
    ) {
        val fresh = count > 0 && latestPushUptimeMs > 0L && (nowUptimeMs - latestPushUptimeMs) <= staleTimeoutMs
        if (!fresh) {
            onSnapshot(lastConsumedSeq, 0, 48_000, false)
            return
        }
        // 가장 최근이면서 uptimeMs <= targetUptimeMs 인 슬롯을 탐색 (워밍업 초반에는 가장 오래된 유효 슬롯 사용)
        var chosen: Slot? = null
        var earliest: Slot? = null
        for (i in 0 until count) {
            val idx = (writeCursor - 1 - i + capacity) % capacity
            val s = slots[idx]
            if (s.byteCount < 64) continue
            if (earliest == null || s.uptimeMs < earliest.uptimeMs) earliest = s
            if (s.uptimeMs <= targetUptimeMs) {
                chosen = s
                break
            }
        }
        val selected = chosen ?: earliest
        if (selected == null) {
            onSnapshot(lastConsumedSeq, 0, 48_000, false)
            return
        }
        if (selected.seq != lastConsumedSeq) {
            val copyLen = min(selected.byteCount, dst.size)
            System.arraycopy(selected.fft, 0, dst, 0, copyLen)
            onSnapshot(selected.seq, copyLen, selected.sampleRateHz, true)
        } else {
            onSnapshot(selected.seq, 0, selected.sampleRateHz, true)
        }
    }
}

/**
 * Android 전역 출력 믹스(세션 `0`) 우선 + 플레이어 세션 자동 폴백 Post-DSP 캡처 브리지.
 * - `RECORD_AUDIO` 권한이 허용되고 플레이어 RTA가 실제 활성(재생·표시)일 때만 `Visualizer`를 켭니다.
 * - `SCALING_MODE_AS_PLAYED`를 사용해 프레임별 강제 AGC 출렁임(Flat EQ 가짜 부스트/컷)을 원천 방지하고,
 *   볼륨 오프셋은 `PostDspSpectrumProcessor`의 절사 중앙값 정규화가 안정적으로 상쇄합니다.
 * - `TimedPostFftRing`을 통해 블루투스 오디오 싱크 지연(`0..1200ms`)을 Pre-DSP와 동일하게 동기화합니다.
 * - 기기·OEM 정책으로 세션 `0` 생성이 실패하거나, Pre-DSP 재생 중 `800ms` 이상 무음 프레임만 지속 수신되면
 *   플레이어 `audioSessionId`로 자동 폴백해 Session-attached DSP(`Wavelet`·`Poweramp EQ`·`Equalizer314`)까지 캡처합니다.
 */
internal class GlobalMixPostDspCapture {
    private val lock = Any()
    private val lifecycleGen = AtomicLong(0L)
    private var visualizer: Visualizer? = null
    private val ring = TimedPostFftRing(capacity = 64, maxBytes = 1024)
    @Volatile
    private var startedUptimeMs: Long = 0L
    @Volatile
    private var triedAppSessionFallback: Boolean = false
    @Volatile
    private var cachedPermissionGranted: Boolean = false
    @Volatile
    private var fallbackPending: Boolean = false

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var activeSessionId: Int = -1
        private set

    /**
     * 메인 스레드 블로킹(Binder 권한 IPC 및 AudioFlinger `Visualizer` 동기 생성)을 피하기 위해
     * 전용 백그라운드 데몬 스레드에서 Post-DSP 캡처를 비동기 시작합니다.
     */
    fun startAsync(
        context: Context,
        fallbackSessionId: Int = 0,
    ) {
        val appCtx = context.applicationContext ?: context
        val gen = lifecycleGen.incrementAndGet()
        ioExecutor.execute {
            if (lifecycleGen.get() != gen) return@execute
            val granted = hasRecordAudioPermission(appCtx)
            cachedPermissionGranted = granted
            if (!granted) {
                synchronized(lock) {
                    if (lifecycleGen.get() == gen) {
                        stopLocked(PostDspCaptureStatus.PERMISSION_REQUIRED)
                    }
                }
                return@execute
            }
            synchronized(lock) {
                if (lifecycleGen.get() != gen) return@execute
                if (isRunning && visualizer != null) return@execute
                stopLocked(PostDspCaptureStatus.IDLE)
                triedAppSessionFallback = false
                fallbackPending = false
                if (startSessionLocked(GLOBAL_OUTPUT_MIX_SESSION_ID)) {
                    PostDspCaptureTelemetry.update(PostDspCaptureStatus.CAPTURING_GLOBAL_MIX)
                    return@execute
                }
                if (fallbackSessionId > 0) {
                    triedAppSessionFallback = true
                    if (startSessionLocked(fallbackSessionId)) {
                        PostDspCaptureTelemetry.update(PostDspCaptureStatus.CAPTURING_APP_SESSION)
                        return@execute
                    }
                }
                PostDspCaptureTelemetry.update(PostDspCaptureStatus.UNAVAILABLE_FALLBACK)
            }
        }
    }

    /**
     * 메인 스레드 블로킹 없이 Post-DSP 캡처를 즉시 비활성화하고 백그라운드 스레드에서 `Visualizer`를 해제합니다.
     */
    fun stopAsync(status: PostDspCaptureStatus = PostDspCaptureStatus.IDLE) {
        val gen = lifecycleGen.incrementAndGet()
        isRunning = false
        fallbackPending = false
        ioExecutor.execute {
            synchronized(lock) {
                if (lifecycleGen.get() != gen) return@execute
                stopLocked(status)
            }
        }
    }

    fun start(
        context: Context,
        fallbackSessionId: Int = 0,
    ): Boolean {
        lifecycleGen.incrementAndGet()
        val granted = hasRecordAudioPermission(context)
        cachedPermissionGranted = granted
        if (!granted) {
            stop(PostDspCaptureStatus.PERMISSION_REQUIRED)
            return false
        }
        synchronized(lock) {
            if (isRunning && visualizer != null) return true
            stopLocked(PostDspCaptureStatus.IDLE)
            triedAppSessionFallback = false
            fallbackPending = false
            if (startSessionLocked(GLOBAL_OUTPUT_MIX_SESSION_ID)) {
                PostDspCaptureTelemetry.update(PostDspCaptureStatus.CAPTURING_GLOBAL_MIX)
                return true
            }
            if (fallbackSessionId > 0) {
                triedAppSessionFallback = true
                if (startSessionLocked(fallbackSessionId)) {
                    PostDspCaptureTelemetry.update(PostDspCaptureStatus.CAPTURING_APP_SESSION)
                    return true
                }
            }
            PostDspCaptureTelemetry.update(PostDspCaptureStatus.UNAVAILABLE_FALLBACK)
            return false
        }
    }

    /**
     * 전역 믹스(세션 `0`)가 열렸지만 OEM/출력 경로 특성으로 Pre-DSP 활성 재생 중에도
     * `POST_DSP_SILENCE_FALLBACK_MS`(800ms) 이상 연속 무음 FFT만 반환할 경우 플레이어 세션으로 1회 자동 전환합니다.
     *
     * 60fps 렌더 프레임 루프에서 호출되므로 Binder 권한 IPC나 동기 `Visualizer` I/O를 절대 수행하지 않으며,
     * 락 없는 빠른 검사 후 조건 충족 시에만 백그라운드 스레드에서 세션을 전환합니다.
     */
    fun checkSilenceFallback(
        fallbackSessionId: Int,
        preSignalActive: Boolean,
        nowUptimeMs: Long = SystemClock.uptimeMillis(),
    ) {
        if (!preSignalActive || fallbackSessionId <= 0 || !isRunning || !cachedPermissionGranted) return
        if (activeSessionId != GLOBAL_OUTPUT_MIX_SESSION_ID || triedAppSessionFallback || fallbackPending) return
        val energyMs = ring.latestEnergyUptimeMs
        val refMs = if (energyMs > 0L) energyMs else startedUptimeMs
        if (refMs <= 0L || (nowUptimeMs - refMs) < RtaConfig.POST_DSP_SILENCE_FALLBACK_MS) return

        val gen = lifecycleGen.get()
        fallbackPending = true
        ioExecutor.execute {
            synchronized(lock) {
                try {
                    if (lifecycleGen.get() != gen) return@execute
                    if (!isRunning || activeSessionId != GLOBAL_OUTPUT_MIX_SESSION_ID || triedAppSessionFallback) {
                        return@execute
                    }
                    val curEnergyMs = ring.latestEnergyUptimeMs
                    val curRefMs = if (curEnergyMs > 0L) curEnergyMs else startedUptimeMs
                    val curNowMs = SystemClock.uptimeMillis()
                    if (curRefMs <= 0L || (curNowMs - curRefMs) < RtaConfig.POST_DSP_SILENCE_FALLBACK_MS) {
                        return@execute
                    }
                    triedAppSessionFallback = true
                    stopLocked(PostDspCaptureStatus.IDLE)
                    if (startSessionLocked(fallbackSessionId)) {
                        PostDspCaptureTelemetry.update(PostDspCaptureStatus.CAPTURING_APP_SESSION)
                    } else {
                        PostDspCaptureTelemetry.update(PostDspCaptureStatus.UNAVAILABLE_FALLBACK)
                    }
                } finally {
                    fallbackPending = false
                }
            }
        }
    }

    private fun startSessionLocked(sessionId: Int): Boolean {
        return try {
            val viz = Visualizer(sessionId)
            val range = Visualizer.getCaptureSizeRange()
            val captureSize = range[1].coerceIn(range[0], 1024)
            viz.captureSize = captureSize
            // SCALING_MODE_AS_PLAYED prevents 0ms per-frame AGC pumping on beats (flat EQ stays locked)
            runCatching { viz.scalingMode = Visualizer.SCALING_MODE_AS_PLAYED }
            val rateMilliHz = Visualizer.getMaxCaptureRate()
            ring.clear()
            startedUptimeMs = SystemClock.uptimeMillis()
            viz.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) = Unit

                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (fft == null || fft.isEmpty()) return
                        val srHz = (samplingRate / 1000).coerceIn(8_000, 192_000)
                        val nowMs = SystemClock.uptimeMillis()
                        val hasEnergy = hasNonZeroFftEnergy(fft, fft.size)
                        synchronized(lock) {
                            ring.push(nowMs, fft, fft.size, srHz, hasEnergy)
                        }
                    }
                },
                rateMilliHz,
                /* waveform = */ false,
                /* fft = */ true,
            )
            viz.enabled = true
            visualizer = viz
            activeSessionId = sessionId
            isRunning = true
            true
        } catch (_: Throwable) {
            stopLocked(PostDspCaptureStatus.IDLE)
            false
        }
    }

    fun stop(status: PostDspCaptureStatus = PostDspCaptureStatus.IDLE) {
        lifecycleGen.incrementAndGet()
        fallbackPending = false
        synchronized(lock) {
            stopLocked(status)
        }
    }

    private fun stopLocked(status: PostDspCaptureStatus) {
        isRunning = false
        activeSessionId = -1
        startedUptimeMs = 0L
        val viz = visualizer
        visualizer = null
        ring.clear()
        if (viz != null) {
            runCatching { viz.setDataCaptureListener(null, 0, false, false) }
            runCatching { viz.enabled = false }
            runCatching { viz.release() }
        }
        PostDspCaptureTelemetry.update(status)
    }

    /**
     * 블루투스 오디오 싱크 지연([btDelayMs])만큼 과거 시점의 Post-DSP FFT 스냅샷을 조회합니다 (GC 할당 0).
     */
    fun pollLatestDelayed(
        btDelayMs: Long,
        lastConsumedSeq: Long,
        dst: ByteArray,
        staleTimeoutMs: Long = RtaConfig.POST_DSP_STALE_TIMEOUT_MS,
        onSnapshot: (seq: Long, byteCount: Int, sampleRateHz: Int, isFresh: Boolean) -> Unit,
    ) {
        val nowMs = SystemClock.uptimeMillis()
        val targetMs = (nowMs - btDelayMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        synchronized(lock) {
            if (!isRunning) {
                onSnapshot(lastConsumedSeq, 0, 48_000, false)
                return
            }
            ring.pollAtUptimeMs(
                targetUptimeMs = targetMs,
                nowUptimeMs = nowMs,
                lastConsumedSeq = lastConsumedSeq,
                dst = dst,
                staleTimeoutMs = staleTimeoutMs,
                onSnapshot = onSnapshot,
            )
        }
    }

    companion object {
        const val GLOBAL_OUTPUT_MIX_SESSION_ID: Int = 0

        private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "noct-post-dsp-viz").apply { isDaemon = true }
        }

        fun hasRecordAudioPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        internal fun hasNonZeroFftEnergy(fft: ByteArray, byteCount: Int): Boolean {
            val len = min(byteCount, fft.size)
            for (i in 2 until len) {
                if (fft[i].toInt() != 0) return true
            }
            return false
        }
    }
}
