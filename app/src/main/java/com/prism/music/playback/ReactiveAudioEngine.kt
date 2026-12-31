package com.prism.music.playback

import android.os.Process
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 실시간 오디오 반응형 비주얼라이저용 분석 프레임 스냅샷.
 * UI 120fps 렌더 루프에서 사전 할당된 인스턴스를 재사용하여 GC 할당을 0으로 유지합니다.
 */
class ReactiveAudioFrame(
    bandCount: Int = ReactiveAudioEngine.BAND_COUNT,
) {
    /** 20~120Hz Spectral Flux + 0.4s 이동 평균 대비 급상승량 (Instant Attack / Exponential Decay, 0f..1f). */
    var bassImpact: Float = 0f

    /** 20~95Hz 강한 극저음 드랍 지속 에너지 (서브우퍼 드랍 햅틱용, 0f..1f). */
    var subBassEnergy: Float = 0f

    /** 중·고음(300Hz~10kHz, 보컬·기타·피아노·심벌) 대역 스무딩 에너지 (0f..1f). */
    var midHighEnergy: Float = 0f

    /** 곡 전체 성량 에너지 (사비/잔잔한 구간 구분용 느린 스무딩, 0f..1f). */
    var rmsEnergy: Float = 0f

    /** 좌우 대칭 스펙트럼 렌더링용 로그 스케일 주파수 밴드 배열 (40개, 각 0f..1f). */
    val bands: FloatArray = FloatArray(bandCount)

    /** 이 프레임이 대응하는 곡 미디어 타임스탬프 (ms). */
    var timestampMs: Long = 0L

    fun clear() {
        bassImpact = 0f
        subBassEnergy = 0f
        midHighEnergy = 0f
        rmsEnergy = 0f
        bands.fill(0f)
        timestampMs = 0L
    }

    fun decay(dtSec: Float) {
        val bassDecay = exp((-dtSec / 0.14f).toDouble()).toFloat()
        val subDecay = exp((-dtSec / 0.10f).toDouble()).toFloat()
        val midDecay = exp((-dtSec / 0.16f).toDouble()).toFloat()
        val rmsDecay = exp((-dtSec / 0.35f).toDouble()).toFloat()
        bassImpact = (bassImpact * bassDecay).let { if (it < 0.002f) 0f else it }
        subBassEnergy = (subBassEnergy * subDecay).let { if (it < 0.002f) 0f else it }
        midHighEnergy = (midHighEnergy * midDecay).let { if (it < 0.002f) 0f else it }
        rmsEnergy = (rmsEnergy * rmsDecay).let { if (it < 0.002f) 0f else it }
        for (i in bands.indices) {
            val v = bands[i] * midDecay
            bands[i] = if (v < 0.002f) 0f else v
        }
    }

    fun isNearZero(): Boolean {
        if (bassImpact > 0.002f || subBassEnergy > 0.002f || midHighEnergy > 0.002f || rmsEnergy > 0.002f) return false
        for (i in bands.indices) {
            if (bands[i] > 0.002f) return false
        }
        return true
    }
}

/**
 * 순수 Kotlin 실시간 오디오 DSP 분석기 (Hann 1024-샘플 제자리 Radix-2 FFT + 512-샘플 Hop).
 * Android 런타임에 의존하지 않아 단위 테스트에서 결정적으로 검증할 수 있습니다.
 */
class ReactiveSpectralAnalyzer(
    private val bandCount: Int = ReactiveAudioEngine.BAND_COUNT,
) {
    private val re = FloatArray(FFT_SIZE)
    private val im = FloatArray(FFT_SIZE)
    private val mag = FloatArray(HALF_FFT + 1)
    private val prevMag = FloatArray(HALF_FFT + 1)
    private val smoothBands = FloatArray(bandCount)
    private val rawBandDb = FloatArray(bandCount)

    // 2-pole Butterworth time-domain LPFs for sub-bass (88 Hz) & kick punch (145 Hz):
    // solves 1024-pt FFT low-frequency bin coarseness (~46.9 Hz/bin @ 48 kHz) with zero extra latency or GC.
    private var subB0 = 0f; private var subB1 = 0f; private var subB2 = 0f
    private var subA1 = 0f; private var subA2 = 0f
    private var subZ1 = 0f; private var subZ2 = 0f

    private var kickB0 = 0f; private var kickB1 = 0f; private var kickB2 = 0f
    private var kickA1 = 0f; private var kickA2 = 0f
    private var kickZ1 = 0f; private var kickZ2 = 0f

    private var prevTdKickRms = 0f
    private var emaBass = 0f
    private var emaFlux = 0f
    private var bassEnv = 0f
    private var smoothSubBass = 0f
    private var smoothMidHigh = 0f
    private var smoothRms = 0f
    private var bandAgcDb = -16f
    private var hasPrevMag = false

    private var cachedSampleRate = 0
    private val bandLowBin = FloatArray(bandCount)
    private val bandHighBin = FloatArray(bandCount)

    fun reset() {
        prevMag.fill(0f)
        smoothBands.fill(0f)
        rawBandDb.fill(-96f)
        subZ1 = 0f; subZ2 = 0f
        kickZ1 = 0f; kickZ2 = 0f
        prevTdKickRms = 0f
        emaBass = 0f
        emaFlux = 0f
        bassEnv = 0f
        smoothSubBass = 0f
        smoothMidHigh = 0f
        smoothRms = 0f
        bandAgcDb = -16f
        hasPrevMag = false
    }

    private fun ensureBandTable(sampleRate: Int) {
        if (cachedSampleRate == sampleRate && sampleRate > 0) return
        val sr = sampleRate.coerceAtLeast(8_000)
        cachedSampleRate = sr
        val fMin = 32.0
        val fMax = min(15_000.0, sr * 0.46)
        val ratio = (fMax / fMin).pow(1.0 / bandCount)
        val binHz = sr.toDouble() / FFT_SIZE
        var f = fMin
        for (i in 0 until bandCount) {
            val next = f * ratio
            bandLowBin[i] = (f / binHz).toFloat().coerceIn(1f, HALF_FFT.toFloat())
            bandHighBin[i] = (next / binHz).toFloat().coerceIn(bandLowBin[i], HALF_FFT.toFloat())
            f = next
        }
        configureButterworthLpf(sr, 88.0) { b0, b1, b2, a1, a2 ->
            subB0 = b0; subB1 = b1; subB2 = b2; subA1 = a1; subA2 = a2
        }
        configureButterworthLpf(sr, 145.0) { b0, b1, b2, a1, a2 ->
            kickB0 = b0; kickB1 = b1; kickB2 = b2; kickA1 = a1; kickA2 = a2
        }
        subZ1 = 0f; subZ2 = 0f
        kickZ1 = 0f; kickZ2 = 0f
    }

    private inline fun configureButterworthLpf(
        sampleRate: Int,
        cutoffHz: Double,
        assign: (Float, Float, Float, Float, Float) -> Unit,
    ) {
        val fc = cutoffHz.coerceIn(20.0, sampleRate * 0.40)
        val omega = 2.0 * PI * fc / sampleRate
        val sn = sin(omega)
        val cs = cos(omega)
        val alpha = sn / (2.0 * 0.7071067811865476) // Butterworth Q = 1/sqrt(2)
        val a0 = 1.0 + alpha
        val b0 = ((1.0 - cs) * 0.5) / a0
        val b1 = (1.0 - cs) / a0
        val b2 = b0
        val a1 = (-2.0 * cs) / a0
        val a2 = (1.0 - alpha) / a0
        assign(b0.toFloat(), b1.toFloat(), b2.toFloat(), a1.toFloat(), a2.toFloat())
    }

    /**
     * 원형 슬라이딩 버퍼 [ring]에서 [startIdx]부터 [FFT_SIZE] 샘플을 읽어 FFT 및 지표 계산을 수행합니다.
     * [ringMask]는 ring.size - 1 (2의 거듭제곱)입니다.
     */
    fun processCircularWindow(
        ring: FloatArray,
        ringMask: Int,
        startIdx: Int,
        sampleRate: Int,
        hopSamples: Int,
        timestampMs: Long,
        out: ReactiveAudioFrame,
    ) {
        val sr = sampleRate.coerceAtLeast(8_000)
        ensureBandTable(sr)
        val safeHop = hopSamples.coerceIn(1, FFT_SIZE)
        val hopSec = safeHop.toFloat() / sr
        val tdStart = if (!hasPrevMag) 0 else (FFT_SIZE - safeHop)

        // 1. 시간 영역 RMS + 2-Pole Butterworth Sub/Kick LPF + Hann 윈도우 적용 + 비트 리버스 배치
        var sumSq = 0.0
        var tdSubSq = 0.0
        var tdKickSq = 0.0
        var tdKickPeak = 0f
        var tdCount = 0
        var sZ1 = subZ1
        var sZ2 = subZ2
        var kZ1 = kickZ1
        var kZ2 = kickZ2
        for (i in 0 until FFT_SIZE) {
            val raw = ring[(startIdx + i) and ringMask]
            val x = if (raw.isFinite()) raw else 0f
            sumSq += (x * x).toDouble()
            if (i >= tdStart) {
                val subY = subB0 * x + sZ1
                sZ1 = subB1 * x - subA1 * subY + sZ2
                sZ2 = subB2 * x - subA2 * subY
                val kickY = kickB0 * x + kZ1
                kZ1 = kickB1 * x - kickA1 * kickY + kZ2
                kZ2 = kickB2 * x - kickA2 * kickY
                tdSubSq += (subY * subY).toDouble()
                tdKickSq += (kickY * kickY).toDouble()
                val kAbs = kotlin.math.abs(kickY)
                if (kAbs > tdKickPeak) tdKickPeak = kAbs
                tdCount++
            }
            val dst = BIT_REV[i]
            re[dst] = x * HANN[i]
            im[dst] = 0f
        }
        // Flush denormals to 0 so silence costs zero CPU
        subZ1 = if (kotlin.math.abs(sZ1) < 1e-18f) 0f else sZ1
        subZ2 = if (kotlin.math.abs(sZ2) < 1e-18f) 0f else sZ2
        kickZ1 = if (kotlin.math.abs(kZ1) < 1e-18f) 0f else kZ1
        kickZ2 = if (kotlin.math.abs(kZ2) < 1e-18f) 0f else kZ2

        val tdSubRms = if (tdCount > 0) sqrt((tdSubSq / tdCount).toFloat()) else 0f
        val tdKickRms = if (tdCount > 0) sqrt((tdKickSq / tdCount).toFloat()) else 0f

        // 2. 제자리(in-place) Radix-2 Cooley-Tukey FFT
        var halfSize = 1
        var tableStep = FFT_SIZE shr 1
        while (halfSize < FFT_SIZE) {
            val step = halfSize shl 1
            var i = 0
            while (i < FFT_SIZE) {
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

        // 3. 크기 스펙트럼 (Hann coherent gain 0.5 보정 -> 진폭 1.0 정현파 ≈ 1.0)
        val normScale = 4f / FFT_SIZE
        for (k in 0..HALF_FFT) {
            val r = re[k]
            val q = im[k]
            mag[k] = sqrt(r * r + q * q) * normScale
        }

        // 4. 전체 성량 에너지 (rmsEnergy): 느린 스무딩(τ = 0.52s)으로 사비/잔잔한 구간 구분
        val rms = sqrt((sumSq / FFT_SIZE).toFloat())
        val rmsDb = 20f * log10(rms + 1e-6f)
        val rmsNorm = ((rmsDb + 44f) / 38f).coerceIn(0f, 1f)
        val alphaRms = 1f - exp((-hopSec / 0.52f).toDouble()).toFloat()
        smoothRms += (rmsNorm - smoothRms) * alphaRms

        // 5. 중·고음 에너지 (midHighEnergy: 300Hz ~ 10kHz 보컬·기타·피아노·심벌) — 저음 도미넌스 가드에 먼저 사용
        val binHz = sr.toFloat() / FFT_SIZE
        val mhStart = max(1, (300f / binHz).toInt())
        val mhEnd = min(HALF_FFT, (10_000f / binHz).toInt())
        var mhSq = 0f
        var mhCount = 0
        for (k in mhStart..mhEnd) {
            val m = mag[k]
            mhSq += m * m
            mhCount++
        }
        val mhRms = if (mhCount > 0) sqrt(mhSq / mhCount) else 0f
        val mhDb = 20f * log10(mhRms + 1e-6f)
        val mhNorm = ((mhDb + 54f) / 36f).coerceIn(0f, 1f)
        val mhTau = if (mhNorm > smoothMidHigh) 0.042f else 0.155f
        val alphaMh = 1f - exp((-hopSec / mhTau).toDouble()).toFloat()
        smoothMidHigh += (mhNorm - smoothMidHigh) * alphaMh

        // 6. 하이브리드 저음 타격감 (bassImpact):
        //    FFT 25~145Hz 스펙트럼 플럭스 + 시간 영역 145Hz LPF 트랜지언트 + 피크 보호 비대칭 베이스라인
        //    (4-on-the-floor 연속 킥 드롭에서도 베이스라인이 킥을 삼키지 않도록 상한 클램핑)
        var bassSum = 0f
        var fluxSum = 0f
        var bassWeight = 0f
        val maxBassBin = min(HALF_FFT, ((145f / binHz) + 1.5f).toInt())
        for (k in 1..maxBassBin) {
            val binLo = (k - 0.5f) * binHz
            val binHi = (k + 0.5f) * binHz
            val overlap = (min(binHi, 145f) - max(binLo, 25f)) / binHz
            if (overlap > 0f) {
                val centerFreq = k * binHz
                val punchWeight = if (centerFreq <= 115f) 1.0f else 0.72f
                val w = overlap * punchWeight
                val m = mag[k]
                bassSum += m * w
                val diff = if (hasPrevMag) max(0f, m - prevMag[k]) else m
                fluxSum += diff * w
                bassWeight += w
            }
        }
        val denom = max(bassWeight, 0.5f)
        val fftBassE = bassSum / denom
        val fftBassF = fluxSum / denom
        val tdKickDelta = if (hasPrevMag) max(0f, tdKickRms - prevTdKickRms) else tdKickRms
        val tdCrest = (tdKickPeak - tdKickRms).coerceAtLeast(0f)

        val lowBlend = fftBassE * 0.52f + tdKickRms * 0.48f
        val lowFlux = fftBassF * 0.56f + tdKickDelta * 0.92f + tdCrest * 0.14f

        val surgeE = ((lowBlend - emaBass * 1.08f) / (emaBass + 0.065f)).coerceAtLeast(0f)
        val surgeF = ((lowFlux - emaFlux * 1.06f) / (emaFlux + 0.042f)).coerceAtLeast(0f)
        val noiseGate = ((lowBlend - 0.012f) / 0.045f).coerceIn(0f, 1f)
        // 고음·보컬·심벌만 강할 때 저음 킥 오발 방지
        val kickDominance = ((lowBlend / (mhRms * 0.78f + 0.022f)) - 0.30f).coerceIn(0f, 1f)
        val domFactor = 0.18f + 0.82f * kickDominance
        val rawImpact = ((surgeE * 0.32f + surgeF * 0.40f) * noiseGate * domFactor).coerceIn(0f, 1f)

        // Instant Attack / Crisp Musical Decay (τ = 108ms: 빠른 160~180 BPM 더블킥까지 또렷하게 분리)
        if (rawImpact >= bassEnv) {
            bassEnv = rawImpact
        } else {
            bassEnv *= exp((-hopSec / 0.108f).toDouble()).toFloat()
            if (bassEnv < 0.001f) bassEnv = 0f
        }

        // 피크 보호 비대칭 이동 평균: 강한 킥 피크가 베이스라인을 끌어올려 다음 박자 킥을 죽이지 못하게 보호
        val protectedBass = if (lowBlend > emaBass) min(lowBlend, emaBass * 1.24f + 0.032f) else lowBlend
        val protectedFlux = if (lowFlux > emaFlux) min(lowFlux, emaFlux * 1.22f + 0.022f) else lowFlux
        val bassTau = if (protectedBass > emaBass) 0.70f else 0.24f
        val fluxTau = if (protectedFlux > emaFlux) 0.65f else 0.22f
        emaBass += (protectedBass - emaBass) * (1f - exp((-hopSec / bassTau).toDouble()).toFloat())
        emaFlux += (protectedFlux - emaFlux) * (1f - exp((-hopSec / fluxTau).toDouble()).toFloat())
        prevTdKickRms = tdKickRms

        // 7. 하이브리드 진성 서브베이스 지속 에너지 (20~88Hz Butterworth LPF + FFT 20~90Hz 융합)
        //    808 베이스·서브 드랍에 민첩하고 매끄럽게 반응하면서 순수 보컬/기타는 엄격히 배제합니다.
        var subSq = 0f
        var subW = 0f
        val maxSubBin = min(HALF_FFT, ((92f / binHz) + 1.5f).toInt())
        for (k in 1..maxSubBin) {
            val binLo = (k - 0.5f) * binHz
            val binHi = (k + 0.5f) * binHz
            val subOv = (min(binHi, 90f) - max(binLo, 20f)) / binHz
            if (subOv > 0f) {
                val m = mag[k]
                subSq += m * m * subOv
                subW += subOv
            }
        }
        val fftSubRms = if (subW > 0.01f) sqrt(subSq / subW) else 0f
        val hybridSub = max(tdSubRms, fftSubRms * 0.86f)
        val subDb = 20f * log10(hybridSub + 1e-6f)
        val subNorm = ((subDb + 30f) / 22f).coerceIn(0f, 1f)
        val subGate = ((hybridSub - 0.032f) / 0.090f).coerceIn(0f, 1f)
        val subDominance = ((hybridSub / (mhRms * 1.05f + 0.025f)) - 0.42f).coerceIn(0f, 1f)
        val rawSub = (subNorm * subGate * (0.14f + 0.86f * subDominance)).coerceIn(0f, 1f)
        val subTau = if (rawSub > smoothSubBass) 0.048f else 0.068f
        val alphaSub = 1f - exp((-hopSec / subTau).toDouble()).toFloat()
        smoothSubBass += (rawSub - smoothSubBass) * alphaSub
        if (smoothSubBass < 0.002f) smoothSubBass = 0f

        // 8. 스펙트럼용 40개 로그 주파수 밴드 + 완만한 적응형 AGC (잔잔한 곡도 생동감 있게, 큰 곡도 뭉개지지 않게)
        var framePeakDb = -96f
        for (i in 0 until bandCount) {
            val lo = bandLowBin[i]
            val hi = bandHighBin[i]
            val rawMag: Float = if (hi - lo < 1f) {
                val mid = (lo + hi) * 0.5f
                val k0 = mid.toInt().coerceIn(1, HALF_FFT - 1)
                val frac = (mid - k0).coerceIn(0f, 1f)
                mag[k0] + (mag[k0 + 1] - mag[k0]) * frac
            } else {
                val kStart = lo.toInt().coerceIn(1, HALF_FFT)
                val kEnd = hi.toInt().coerceIn(kStart, HALF_FFT)
                var peak = 0f
                var avg = 0f
                var cnt = 0
                for (k in kStart..kEnd) {
                    val m = mag[k]
                    if (m > peak) peak = m
                    avg += m
                    cnt++
                }
                if (cnt > 0) peak * 0.65f + (avg / cnt) * 0.35f else 0f
            }
            // 고역대 감쇠를 보정하는 완만한 스펙트럼 틸트 (핑크 노이즈 평탄화)
            val tilt = 1f + 0.92f * (i.toFloat() / (bandCount - 1).coerceAtLeast(1))
            val db = 20f * log10(rawMag * tilt + 1e-6f)
            rawBandDb[i] = db
            if (db > framePeakDb) framePeakDb = db
        }

        if (framePeakDb > -52f) {
            val agcTarget = (framePeakDb + 3.5f).coerceIn(-32f, -10f)
            val agcTau = if (agcTarget > bandAgcDb) 0.35f else 2.50f
            val agcAlpha = 1f - exp((-hopSec / agcTau).toDouble()).toFloat()
            bandAgcDb += (agcTarget - bandAgcDb) * agcAlpha
        }
        val silenceGate = ((framePeakDb + 62f) / 14f).coerceIn(0f, 1f)
        val floorDb = bandAgcDb - 40f

        val bandAttack = 1f - exp((-hopSec / 0.020f).toDouble()).toFloat()
        val bandRelease = 1f - exp((-hopSec / 0.115f).toDouble()).toFloat()
        for (i in 0 until bandCount) {
            val target = (((rawBandDb[i] - floorDb) / 40f).coerceIn(0f, 1f) * silenceGate)
            val prev = smoothBands[i]
            val a = if (target > prev) bandAttack else bandRelease
            val next = prev + (target - prev) * a
            smoothBands[i] = if (next < 0.002f) 0f else next
            out.bands[i] = smoothBands[i]
        }

        // 다음 프레임 Spectral Flux 계산용 스펙트럼 백업
        System.arraycopy(mag, 0, prevMag, 0, mag.size)
        hasPrevMag = true

        out.bassImpact = bassEnv.coerceIn(0f, 1f)
        out.subBassEnergy = smoothSubBass.coerceIn(0f, 1f)
        out.midHighEnergy = smoothMidHigh.coerceIn(0f, 1f)
        out.rmsEnergy = smoothRms.coerceIn(0f, 1f)
        out.timestampMs = timestampMs
    }

    companion object {
        const val FFT_SIZE = 1024
        const val HALF_FFT = FFT_SIZE / 2
        const val HOP_SIZE = 512

        private val HANN = FloatArray(FFT_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
        }

        private val BIT_REV = IntArray(FFT_SIZE) { i ->
            var x = i
            var r = 0
            for (b in 0 until 10) {
                r = (r shl 1) or (x and 1)
                x = x ushr 1
            }
            r
        }

        private val COS_TAB = FloatArray(HALF_FFT) { k -> cos(-2.0 * PI * k / FFT_SIZE).toFloat() }
        private val SIN_TAB = FloatArray(HALF_FFT) { k -> sin(-2.0 * PI * k / FFT_SIZE).toFloat() }
    }
}

/**
 * 타임스탬프가 기록된 FFT 프레임 링 버퍼 (Lock-Free Sequence-Lock 읽기, 256슬롯 ≈ 2.7초 커버).
 * 오디오 버퍼 선행 시간을 고정 상수 없이 UI 재생 시점(`playheadMs`)과 자동 동기화합니다.
 */
class TimestampedFftRingBuffer(
    private val capacity: Int = 256,
    private val bandCount: Int = ReactiveAudioEngine.BAND_COUNT,
) {
    private val mask = capacity - 1

    init {
        require(capacity > 0 && (capacity and mask) == 0) { "capacity must be a power of 2" }
    }

    private class Slot(bandCount: Int) {
        @Volatile var seq: Int = 0
        var timestampMs: Long = Long.MIN_VALUE
        var mediaIdHash: Int = 0
        var flushGen: Int = -1
        var bassImpact: Float = 0f
        var subBassEnergy: Float = 0f
        var midHighEnergy: Float = 0f
        var rmsEnergy: Float = 0f
        val bands: FloatArray = FloatArray(bandCount)
    }

    private val slots = Array(capacity) { Slot(bandCount) }
    private val writeCount = AtomicLong(0L)
    /** Serializes writers ([publish], [clear]) so seqlock versions stay strictly even at rest; readers remain 100% lock-free. */
    private val writeLock = Any()

    // UI 스레드 단일 소비자용 스크래치 버퍼 (할당 0)
    private val beforeBands = FloatArray(bandCount)
    private val afterBands = FloatArray(bandCount)

    fun clear() = synchronized(writeLock) {
        for (slot in slots) {
            val s = slot.seq
            slot.seq = s + 1
            slot.timestampMs = Long.MIN_VALUE
            slot.flushGen = -1
            slot.mediaIdHash = 0
            slot.seq = s + 2
        }
        writeCount.set(0L)
    }

    fun publish(frame: ReactiveAudioFrame, mediaIdHash: Int, flushGen: Int) = synchronized(writeLock) {
        val idx = (writeCount.get() and mask.toLong()).toInt()
        val slot = slots[idx]
        val s = slot.seq
        slot.seq = s + 1 // odd = writing
        slot.timestampMs = frame.timestampMs
        slot.mediaIdHash = mediaIdHash
        slot.flushGen = flushGen
        slot.bassImpact = frame.bassImpact
        slot.subBassEnergy = frame.subBassEnergy
        slot.midHighEnergy = frame.midHighEnergy
        slot.rmsEnergy = frame.rmsEnergy
        System.arraycopy(frame.bands, 0, slot.bands, 0, bandCount)
        slot.seq = s + 2 // even = committed
        writeCount.incrementAndGet()
    }

    private val scalarScratch = FloatArray(4)

    private fun readSlot(
        slotIdx: Int,
        mediaIdHash: Int,
        expectedFlushGen: Int,
        dstBands: FloatArray,
    ): Boolean {
        val slot = slots[slotIdx]
        for (attempt in 0 until 3) {
            val s1 = slot.seq
            if ((s1 and 1) != 0) continue
            if (slot.flushGen != expectedFlushGen || slot.timestampMs == Long.MIN_VALUE) return false
            if (mediaIdHash != 0 && slot.mediaIdHash != 0 && slot.mediaIdHash != mediaIdHash) return false
            scalarScratch[0] = slot.bassImpact
            scalarScratch[1] = slot.subBassEnergy
            scalarScratch[2] = slot.midHighEnergy
            scalarScratch[3] = slot.rmsEnergy
            System.arraycopy(slot.bands, 0, dstBands, 0, bandCount)
            if (slot.seq == s1) return true
        }
        return false
    }

    /**
     * [playheadMs] 시점과 가장 가까운 전/후 FFT 프레임을 찾아 선형 보간 결과를 [out]에 기록합니다.
     * 일치하는 유효 프레임이 없으면 false를 반환합니다.
     */
    fun sampleAt(playheadMs: Long, mediaIdHash: Int, expectedFlushGen: Int, out: ReactiveAudioFrame): Boolean {
        val total = writeCount.get()
        if (total <= 0L) return false
        val scanCount = min(total, capacity.toLong()).toInt()

        var bestBeforeIdx = -1
        var bestBeforeTs = Long.MIN_VALUE
        var bestAfterIdx = -1
        var bestAfterTs = Long.MAX_VALUE

        // 최신 슬롯부터 역순 탐색 (인덱스·타임스탬프만 비교해 스캔 중 불필요한 배열 복사 제거)
        for (offset in 0 until scanCount) {
            val idx = ((total - 1L - offset) and mask.toLong()).toInt()
            val slot = slots[idx]
            val s1 = slot.seq
            if ((s1 and 1) != 0) continue // 작성 중 슬롯 건너뜀

            val fg = slot.flushGen
            val mh = slot.mediaIdHash
            val ts = slot.timestampMs
            if (slot.seq != s1) continue
            if (fg != expectedFlushGen || ts == Long.MIN_VALUE) continue
            if (mediaIdHash != 0 && mh != 0 && mh != mediaIdHash) continue

            if (ts <= playheadMs) {
                if (bestBeforeIdx < 0 || ts > bestBeforeTs) {
                    bestBeforeIdx = idx
                    bestBeforeTs = ts
                    // 이미 playhead 직전과 직후를 모두 찾았으면 더 과거는 볼 필요 없음
                    if (bestAfterIdx >= 0 && playheadMs - bestBeforeTs <= 30L) break
                }
            } else {
                if (bestAfterIdx < 0 || ts < bestAfterTs) {
                    bestAfterIdx = idx
                    bestAfterTs = ts
                }
            }
        }

        var hasBefore = false
        var beforeBass = 0f
        var beforeSub = 0f
        var beforeMid = 0f
        var beforeRms = 0f
        if (bestBeforeIdx >= 0 && readSlot(bestBeforeIdx, mediaIdHash, expectedFlushGen, beforeBands)) {
            hasBefore = true
            beforeBass = scalarScratch[0]
            beforeSub = scalarScratch[1]
            beforeMid = scalarScratch[2]
            beforeRms = scalarScratch[3]
        }

        var hasAfter = false
        var afterBass = 0f
        var afterSub = 0f
        var afterMid = 0f
        var afterRms = 0f
        if (bestAfterIdx >= 0 && readSlot(bestAfterIdx, mediaIdHash, expectedFlushGen, afterBands)) {
            hasAfter = true
            afterBass = scalarScratch[0]
            afterSub = scalarScratch[1]
            afterMid = scalarScratch[2]
            afterRms = scalarScratch[3]
        }

        return when {
            hasBefore && hasAfter -> {
                val span = bestAfterTs - bestBeforeTs
                if (span in 1L..160L) {
                    val t = ((playheadMs - bestBeforeTs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                    out.bassImpact = beforeBass + (afterBass - beforeBass) * t
                    out.subBassEnergy = beforeSub + (afterSub - beforeSub) * t
                    out.midHighEnergy = beforeMid + (afterMid - beforeMid) * t
                    out.rmsEnergy = beforeRms + (afterRms - beforeRms) * t
                    for (i in 0 until bandCount) {
                        out.bands[i] = beforeBands[i] + (afterBands[i] - beforeBands[i]) * t
                    }
                    out.timestampMs = playheadMs
                    true
                } else if (playheadMs - bestBeforeTs <= 120L) {
                    out.bassImpact = beforeBass
                    out.subBassEnergy = beforeSub
                    out.midHighEnergy = beforeMid
                    out.rmsEnergy = beforeRms
                    System.arraycopy(beforeBands, 0, out.bands, 0, bandCount)
                    out.timestampMs = bestBeforeTs
                    true
                } else {
                    false
                }
            }
            hasBefore && (playheadMs - bestBeforeTs) in 0L..120L -> {
                out.bassImpact = beforeBass
                out.subBassEnergy = beforeSub
                out.midHighEnergy = beforeMid
                out.rmsEnergy = beforeRms
                System.arraycopy(beforeBands, 0, out.bands, 0, bandCount)
                out.timestampMs = bestBeforeTs
                true
            }
            hasAfter && (bestAfterTs - playheadMs) in 0L..120L -> {
                out.bassImpact = afterBass
                out.subBassEnergy = afterSub
                out.midHighEnergy = afterMid
                out.rmsEnergy = afterRms
                System.arraycopy(afterBands, 0, out.bands, 0, bandCount)
                out.timestampMs = bestAfterTs
                true
            }
            else -> false
        }
    }
}

/**
 * 실시간 오디오 분석 싱글톤 엔진:
 * - 오디오 스레드 -> Lock-Free SPSC PCM 링 버퍼 -> 전용 백그라운드 FFT 워커 스레드 -> 타임스탬프 FFT 링 버퍼 -> UI 120fps 조회.
 * - 리스너가 0이면 PCM 복사 및 워커 스레드를 즉시 정지(park)해 CPU 0% 유지.
 */
object ReactiveAudioEngine {
    const val BAND_COUNT = 40
    private const val PCM_RING_CAP = 32_768
    private const val PCM_RING_MASK = PCM_RING_CAP - 1
    private const val CHUNK_CAP = 512
    private const val CHUNK_MASK = CHUNK_CAP - 1

    private class PcmChunkMeta {
        var sampleStartIdx: Long = 0L
        var frameCount: Int = 0
        var startMediaTimeMs: Long = 0L
        var startMediaTimeUs: Long = 0L
        var sampleRate: Int = 48_000
        var mediaIdHash: Int = 0
        var flushGen: Int = 0
    }

    private val listeners = AtomicInteger(0)
    private val rtaListeners = AtomicInteger(0)
    private val flushGeneration = AtomicInteger(1)

    // SPSC PCM + 청크 메타데이터 링 버퍼 (생산자: 오디오 스레드, 소비자: FFT 워커)
    private val pcmRing = FloatArray(PCM_RING_CAP)
    private val pcmWriteIdx = AtomicLong(0L)
    private val pcmReadIdx = AtomicLong(0L)
    private val chunkRing = Array(CHUNK_CAP) { PcmChunkMeta() }
    private val chunkWriteIdx = AtomicLong(0L)
    private val chunkReadIdx = AtomicLong(0L)

    // 타임스탬프 동기화 FFT 결과 링 버퍼 (512슬롯 ≈ 5.4초 커버로 대용량 PCM 오디오 버퍼 선행 구간까지 누락 없이 동기화)
    private val fftRing = TimestampedFftRingBuffer(capacity = 512, bandCount = BAND_COUNT)

    // NOCT v3.0 Mastering Horizon RTA 전용 4096-pt 1/12옥타브 마이크로초 타임스탬프 링 버퍼
    private val rtaRing = TimestampedRtaRingBuffer(
        capacity = RtaConfig.RING_BUFFER_CAPACITY,
        vertexCount = RtaConfig.VERTEX_COUNT,
    )

    @Volatile private var workerThread: Thread? = null

    val isListening: Boolean get() = listeners.get() > 0 || rtaListeners.get() > 0
    val isRtaListening: Boolean get() = rtaListeners.get() > 0
    val currentFlushGen: Int get() = flushGeneration.get()

    /** UI가 비주얼라이저 표시를 시작할 때 호출 (짝을 맞춰 반드시 [release] 호출). */
    fun acquire() {
        val wasIdle = !isListening
        listeners.incrementAndGet()
        if (wasIdle) {
            ensureWorkerStarted()
            LockSupport.unpark(workerThread)
        }
    }

    /** UI가 비주얼라이저를 끌 때(Off, 시트 덮임, 가사/대기열, 미니 플레이어 축소, 백그라운드) 호출. */
    fun release() {
        val now = listeners.decrementAndGet()
        if (now <= 0) {
            if (now < 0) listeners.set(0)
            fftRing.clear()
        }
    }

    /** Mastering Horizon RTA(4096-pt 60Hz) 구독 시작 (짝을 맞춰 반드시 [releaseRta] 호출). */
    fun acquireRta() {
        val wasIdle = !isListening
        rtaListeners.incrementAndGet()
        if (wasIdle) {
            ensureWorkerStarted()
            LockSupport.unpark(workerThread)
        } else {
            LockSupport.unpark(workerThread)
        }
    }

    /** Mastering Horizon RTA 구독 해제 (일시정지·패널·MV·백그라운드 시 즉시 4096-pt 연산 중단). */
    fun releaseRta() {
        val now = rtaListeners.decrementAndGet()
        if (now <= 0) {
            if (now < 0) rtaListeners.set(0)
            rtaRing.clear()
        }
    }

    /** ExoPlayer 탐색/트랙 전환으로 오디오 파이프라인이 flush될 때 호출 (실시간 오디오 스레드: 락/루프 없이 세대 번호만 증가). */
    fun onStreamFlush() {
        flushGeneration.incrementAndGet()
        if (isListening) LockSupport.unpark(workerThread)
    }

    /** 오디오 스레드에서 호출: 스테레오/다채널 PCM을 모노 Float으로 다운믹스해 SPSC 링 버퍼에 기록 (할당 0, 락 0). */
    internal fun pushPcmBuffer(
        src: ByteBuffer,
        frames: Int,
        channels: Int,
        isFloat: Boolean,
        startMediaTimeMs: Long,
        sampleRate: Int,
        mediaIdHash: Int,
        flushGen: Int,
        startMediaTimeUs: Long = startMediaTimeMs * 1_000L,
    ) {
        if (!isListening || frames <= 0 || channels <= 0) return

        val cw = chunkWriteIdx.get()
        val cr = chunkReadIdx.get()
        if (cw - cr >= CHUNK_CAP - 2) return // 워커 일시 지연 시 오디오 스레드 절대 블로킹 금지

        val pw = pcmWriteIdx.get()
        val pr = pcmReadIdx.get()
        val freeSamples = (PCM_RING_CAP - 64) - (pw - pr).toInt()
        if (freeSamples <= 0) return
        val toWrite = min(frames, freeSamples)

        val invCh = 1f / channels
        var idx = pw
        if (isFloat) {
            for (f in 0 until toWrite) {
                var sum = 0f
                for (c in 0 until channels) {
                    val s = src.float
                    if (s.isFinite()) sum += s
                }
                pcmRing[(idx and PCM_RING_MASK.toLong()).toInt()] = sum * invCh
                idx++
            }
        } else {
            val scale = invCh / 32768f
            for (f in 0 until toWrite) {
                var sum = 0f
                for (c in 0 until channels) sum += src.short.toFloat()
                pcmRing[(idx and PCM_RING_MASK.toLong()).toInt()] = sum * scale
                idx++
            }
        }

        val meta = chunkRing[(cw and CHUNK_MASK.toLong()).toInt()]
        meta.sampleStartIdx = pw
        meta.frameCount = toWrite
        meta.startMediaTimeMs = startMediaTimeMs
        meta.startMediaTimeUs = startMediaTimeUs
        meta.sampleRate = sampleRate
        meta.mediaIdHash = mediaIdHash
        meta.flushGen = flushGen

        pcmWriteIdx.set(pw + toWrite)
        chunkWriteIdx.set(cw + 1L)
        LockSupport.unpark(workerThread)
    }

    /**
     * UI 렌더 루프에서 호출: 보간된 `ExoPlayer.currentPosition`([playheadMs])과 일치하는 FFT 프레임을 자동 동기화 조회.
     */
    fun sampleAt(playheadMs: Long, mediaIdHash: Int, out: ReactiveAudioFrame): Boolean {
        if (listeners.get() <= 0) return false
        return fftRing.sampleAt(playheadMs, mediaIdHash, flushGeneration.get(), out)
    }

    /**
     * Mastering Horizon RTA 60fps 렌더 루프에서 호출:
     * 오디오 싱크 오프셋이 보정된 재생 시점([playheadUs], µs)과 일치하는 88정점 RTA 프레임을 동기화 조회.
     */
    fun sampleRtaAtUs(playheadUs: Long, mediaIdHash: Int, out: MasteringRtaFrame): Boolean {
        if (!isRtaListening) return false
        return rtaRing.sampleAtUs(playheadUs, mediaIdHash, flushGeneration.get(), out)
    }

    private fun ensureWorkerStarted() {
        if (workerThread != null) return
        synchronized(this) {
            if (workerThread != null) return
            val t = Thread(::workerLoop, "PrismReactiveFFT").apply {
                isDaemon = true
                start()
            }
            workerThread = t
        }
    }

    private fun workerLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT) }
        val analyzer = ReactiveSpectralAnalyzer(BAND_COUNT)
        val slideRing = FloatArray(ReactiveSpectralAnalyzer.FFT_SIZE)
        val slideMask = ReactiveSpectralAnalyzer.FFT_SIZE - 1
        val scratchFrame = ReactiveAudioFrame(BAND_COUNT)

        val rtaAnalyzer = MasteringHorizonRtaAnalyzer(RtaConfig.VERTEX_COUNT)
        val rtaSlideRing = FloatArray(RtaConfig.FFT_SIZE)
        val rtaSlideMask = RtaConfig.FFT_SIZE - 1
        val rtaScratchFrame = MasteringRtaFrame(RtaConfig.VERTEX_COUNT)

        var slideWrite = 0
        var slideFilled = 0
        var hopAccum = 0
        var rtaSlideWrite = 0
        var rtaSlideFilled = 0
        var rtaHopAccum = 0
        var rtaWasActive = false
        var activeGen = -1
        var activeMediaIdHash = 0

        while (true) {
            if (!isListening) {
                // 비활성화 시 남은 오래된 청크를 비우고 완전히 대기 (0% CPU)
                while (chunkReadIdx.get() < chunkWriteIdx.get()) {
                    val crDrain = chunkReadIdx.get()
                    val m = chunkRing[(crDrain and CHUNK_MASK.toLong()).toInt()]
                    pcmReadIdx.set(m.sampleStartIdx + m.frameCount)
                    chunkReadIdx.set(crDrain + 1L)
                }
                slideWrite = 0
                slideFilled = 0
                hopAccum = 0
                rtaSlideWrite = 0
                rtaSlideFilled = 0
                rtaHopAccum = 0
                rtaWasActive = false
                activeGen = -1
                analyzer.reset()
                rtaAnalyzer.reset()
                LockSupport.park()
                continue
            }

            val cr = chunkReadIdx.get()
            val cw = chunkWriteIdx.get()
            if (cr >= cw) {
                LockSupport.parkNanos(4_000_000L) // 4ms 안전 대기 (unpark로 즉시 깨어남)
                continue
            }

            val meta = chunkRing[(cr and CHUNK_MASK.toLong()).toInt()]
            val latestGen = flushGeneration.get()
            if (meta.flushGen < latestGen) {
                // 탐색(seek) 이전의 오래된 청크 즉시 폐기
                pcmReadIdx.set(meta.sampleStartIdx + meta.frameCount)
                chunkReadIdx.set(cr + 1L)
                continue
            }

            if (meta.flushGen != activeGen) {
                activeGen = meta.flushGen
                activeMediaIdHash = meta.mediaIdHash
                slideWrite = 0
                slideFilled = 0
                hopAccum = 0
                rtaSlideWrite = 0
                rtaSlideFilled = 0
                rtaHopAccum = 0
                analyzer.reset()
                rtaAnalyzer.reset()
            } else if (meta.mediaIdHash != activeMediaIdHash) {
                // 갭리스 다음 곡 전환: 기존 링 버퍼는 유지해 이전 곡 끝부분 재생이 끊기지 않게 함
                activeMediaIdHash = meta.mediaIdHash
            }

            val sr = meta.sampleRate.coerceAtLeast(8_000)
            val startIdx = meta.sampleStartIdx
            val count = meta.frameCount
            val chunkStartMs = meta.startMediaTimeMs
            val chunkStartUs = meta.startMediaTimeUs
            val runReactive = listeners.get() > 0
            val runRta = rtaListeners.get() > 0
            if (runRta && !rtaWasActive) {
                rtaSlideWrite = 0
                rtaSlideFilled = 0
                rtaHopAccum = 0
                rtaAnalyzer.reset()
                rtaWasActive = true
            } else if (!runRta && rtaWasActive) {
                rtaSlideWrite = 0
                rtaSlideFilled = 0
                rtaHopAccum = 0
                rtaAnalyzer.reset()
                rtaWasActive = false
            }

            val halfWinMs = (ReactiveSpectralAnalyzer.FFT_SIZE / 2) * 1000L / sr
            val rtaHopSize = RtaConfig.hopSizeForSampleRate(sr)
            val rtaHalfWinUs = RtaConfig.hannCenterOffsetUs(sr)

            for (i in 0 until count) {
                val sample = pcmRing[((startIdx + i) and PCM_RING_MASK.toLong()).toInt()]

                if (runReactive) {
                    slideRing[slideWrite and slideMask] = sample
                    slideWrite++
                    if (slideFilled < ReactiveSpectralAnalyzer.FFT_SIZE) slideFilled++
                    hopAccum++

                    if (slideFilled >= ReactiveSpectralAnalyzer.FFT_SIZE && hopAccum >= ReactiveSpectralAnalyzer.HOP_SIZE) {
                        hopAccum = 0
                        val sampleEndMs = chunkStartMs + ((i + 1).toLong() * 1000L / sr)
                        val centerMs = (sampleEndMs - halfWinMs).coerceAtLeast(0L)
                        val winStart = (slideWrite - ReactiveSpectralAnalyzer.FFT_SIZE) and slideMask
                        analyzer.processCircularWindow(
                            ring = slideRing,
                            ringMask = slideMask,
                            startIdx = winStart,
                            sampleRate = sr,
                            hopSamples = ReactiveSpectralAnalyzer.HOP_SIZE,
                            timestampMs = centerMs,
                            out = scratchFrame,
                        )
                        if (activeGen == flushGeneration.get()) {
                            fftRing.publish(scratchFrame, activeMediaIdHash, activeGen)
                        }
                    }
                }

                if (runRta) {
                    rtaSlideRing[rtaSlideWrite and rtaSlideMask] = sample
                    rtaSlideWrite++
                    if (rtaSlideFilled < RtaConfig.FFT_SIZE) rtaSlideFilled++
                    rtaHopAccum++

                    if (rtaSlideFilled >= RtaConfig.FFT_SIZE && rtaHopAccum >= rtaHopSize) {
                        rtaHopAccum = 0
                        // Hann 윈도우 중심 오프셋(-42.67ms @ 48kHz)을 적용해 오디오-비주얼 정합도 극대화
                        val sampleEndUs = chunkStartUs + ((i + 1).toLong() * 1_000_000L / sr)
                        val centerUs = (sampleEndUs - rtaHalfWinUs).coerceAtLeast(0L)
                        val winStart = (rtaSlideWrite - RtaConfig.FFT_SIZE) and rtaSlideMask
                        rtaAnalyzer.processCircularWindow(
                            ring = rtaSlideRing,
                            ringMask = rtaSlideMask,
                            startIdx = winStart,
                            sampleRate = sr,
                            hopSamples = rtaHopSize,
                            centerTimestampUs = centerUs,
                            out = rtaScratchFrame,
                        )
                        if (activeGen == flushGeneration.get()) {
                            rtaRing.publish(rtaScratchFrame, activeMediaIdHash, activeGen)
                        }
                    }
                }
            }

            pcmReadIdx.set(startIdx + count)
            chunkReadIdx.set(cr + 1L)
        }
    }
}

/**
 * Media3 ExoPlayer AudioProcessor 파이프라인에서 PCM을 직접 추출해 [ReactiveAudioEngine]으로 공급합니다.
 * - `BaseAudioProcessor.onFlush(StreamMetadata)` + `EdgeSilenceProcessor.skippedFrames`로 누적 샘플 미디어 타임스탬프를 정확히 추적.
 * - `EdgeSilenceProcessor`와 동일한 `periodFrames` 롤오버로 갭리스 곡 전환 시에도 타임스탬프를 끊김 없이 유지.
 * - `RECORD_AUDIO` 권한 및 Android `Visualizer` API 미사용.
 */
@UnstableApi
class ReactiveAudioProcessor(
    private val skippedFrames: () -> Long = { 0L },
) : BaseAudioProcessor() {

    @Volatile var repeatMode: Int = Player.REPEAT_MODE_OFF
    @Volatile var shuffle: Boolean = false

    private var rate: Int = 48_000
    private var channels: Int = 2
    private var isFloat: Boolean = false
    private var frameBytes: Int = 4
    private var configuredFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET

    private var timeline: Timeline? = null
    @Volatile private var pendingTimeline: Timeline? = null
    private var periodUid: Any? = null
    private var periodFrames: Long = -1L
    /** 마지막 flush 이후 누적된 입력 기준 프레임 수(출력 프레임 + 앞단 무음 스킵 프레임)의 현재 period 시작점 오프셋. */
    private var periodStartStreamFrame: Long = 0L
    /** 마지막 flush 이후 이 프로세서에 도착한 누적 출력 프레임 수. */
    private var receivedFramesSinceFlush: Long = 0L
    private var flushOffsetFrames: Long = 0L
    private var mediaIdHash: Int = 0
    @Volatile private var hintedFlushPosMs: Long = C.TIME_UNSET
    @Volatile private var hintedFlushMediaIdHash: Int = 0
    @Volatile private var hintedFlushAtUptimeMs: Long = 0L
    private val periodTmp = Timeline.Period()
    private val windowTmp = Timeline.Window()

    fun timelineChanged(newTimeline: Timeline) {
        pendingTimeline = newTimeline
    }

    /**
     * Records a short-lived playhead hint immediately before disabling Hardware Audio Offload mid-track
     * so `onFlush` retains exact media timestamps even if a Media3/ROM reconfiguration omits `positionOffsetUs`.
     */
    fun hintFlushPositionMs(positionMs: Long, mediaId: String?) {
        if (positionMs < 0L) return
        hintedFlushPosMs = positionMs
        hintedFlushMediaIdHash = mediaId?.takeIf { it.isNotEmpty() }?.hashCode() ?: 0
        hintedFlushAtUptimeMs = android.os.SystemClock.uptimeMillis()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    private fun applyActiveFormatIfChanged() {
        val fmt = this.inputAudioFormat
        if (fmt == AudioProcessor.AudioFormat.NOT_SET || fmt == configuredFormat) return
        configuredFormat = fmt
        rate = fmt.sampleRate.coerceAtLeast(8_000)
        channels = fmt.channelCount.coerceAtLeast(1)
        isFloat = fmt.encoding == C.ENCODING_PCM_FLOAT
        frameBytes = (if (isFloat) 4 else 2) * channels
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        applyActiveFormatIfChanged()
        pendingTimeline = null
        timeline = streamMetadata.timeline.takeIf { !it.isEmpty }
        periodUid = streamMetadata.periodUid
        val hintFresh = hintedFlushPosMs != C.TIME_UNSET &&
            (android.os.SystemClock.uptimeMillis() - hintedFlushAtUptimeMs) in 0L..2_500L
        flushOffsetFrames = if (streamMetadata.positionOffsetUs != C.TIME_UNSET) {
            streamMetadata.positionOffsetUs * rate / 1_000_000L
        } else if (hintFresh) {
            hintedFlushPosMs * rate / 1_000L
        } else {
            0L
        }
        receivedFramesSinceFlush = 0L
        periodStartStreamFrame = 0L
        identifyPeriod()
        if (mediaIdHash == 0 && hintFresh && hintedFlushMediaIdHash != 0) {
            mediaIdHash = hintedFlushMediaIdHash
        }
        hintedFlushPosMs = C.TIME_UNSET
        ReactiveAudioEngine.onStreamFlush()
    }

    override fun onReset() {
        configuredFormat = AudioProcessor.AudioFormat.NOT_SET
        timeline = null
        pendingTimeline = null
        periodUid = null
        periodFrames = -1L
        periodStartStreamFrame = 0L
        receivedFramesSinceFlush = 0L
        flushOffsetFrames = 0L
        mediaIdHash = 0
        hintedFlushPosMs = C.TIME_UNSET
        hintedFlushMediaIdHash = 0
        ReactiveAudioEngine.onStreamFlush()
    }

    private fun identifyPeriod() {
        periodFrames = -1L
        mediaIdHash = 0
        val tl = timeline ?: return
        val index = periodUid?.let { tl.getIndexOfPeriod(it) }?.takeIf { it != C.INDEX_UNSET } ?: return
        val period = tl.getPeriod(index, periodTmp)
        val window = tl.getWindow(period.windowIndex, windowTmp)
        mediaIdHash = window.mediaItem.mediaId.hashCode()
        periodFrames = if (period.durationUs == C.TIME_UNSET) -1L else period.durationUs * rate / 1_000_000L
    }

    private fun advanceToNextPeriod() {
        if (periodFrames > 0L) periodStartStreamFrame += periodFrames
        val tl = timeline
        val index = periodUid?.let { tl?.getIndexOfPeriod(it) } ?: C.INDEX_UNSET
        val next = if (tl == null || index == C.INDEX_UNSET) {
            C.INDEX_UNSET
        } else {
            tl.getNextPeriodIndex(index, periodTmp, windowTmp, repeatMode, shuffle)
        }
        periodUid = if (next == C.INDEX_UNSET) null else tl!!.getUidOfPeriod(next)
        identifyPeriod()
    }

    /** NOCT v2.1 §7.4: True when no visualizer/haptic consumer is active and PCM passes through with 0 DSP work. */
    val isZeroWorkPassThrough: Boolean
        get() = !ReactiveAudioEngine.isListening

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return

        pendingTimeline?.let { tl ->
            pendingTimeline = null
            timeline = tl.takeIf { !it.isEmpty }
            identifyPeriod()
        }

        val listening = ReactiveAudioEngine.isListening
        if (!listening) {
            // NOCT v2.1 §7.4: Zero-work pass-through without mid-track AudioProcessor detach (0 pop noise, ~0% CPU).
            val frames = bytes / frameBytes
            receivedFramesSinceFlush += frames
            val streamFrame = flushOffsetFrames + receivedFramesSinceFlush + skippedFrames()
            while (periodFrames > 0L && (streamFrame - periodStartStreamFrame) >= periodFrames) {
                advanceToNextPeriod()
            }
            replaceOutputBuffer(bytes).put(inputBuffer).flip()
            return
        }

        val src = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val gen = ReactiveAudioEngine.currentFlushGen
        val skipped = skippedFrames()
        var remainingFrames = bytes / frameBytes

        while (remainingFrames > 0) {
            val streamFrame = flushOffsetFrames + receivedFramesSinceFlush + skipped
            var posInPeriod = streamFrame - periodStartStreamFrame
            while (periodFrames > 0L && posInPeriod >= periodFrames) {
                advanceToNextPeriod()
                posInPeriod = streamFrame - periodStartStreamFrame
            }
            val chunkFrames = if (periodFrames > 0L) {
                min(remainingFrames.toLong(), (periodFrames - posInPeriod).coerceAtLeast(1L)).toInt()
            } else {
                remainingFrames
            }
            val srcStartPos = src.position()
            val posFrames = posInPeriod.coerceAtLeast(0L)
            val mediaTimeUs = (posFrames * 1_000_000L) / rate
            val mediaTimeMs = mediaTimeUs / 1_000L
            ReactiveAudioEngine.pushPcmBuffer(
                src = src,
                frames = chunkFrames,
                channels = channels,
                isFloat = isFloat,
                startMediaTimeMs = mediaTimeMs,
                sampleRate = rate,
                mediaIdHash = mediaIdHash,
                flushGen = gen,
                startMediaTimeUs = mediaTimeUs,
            )
            src.position((srcStartPos + chunkFrames * frameBytes).coerceAtMost(src.limit()))
            receivedFramesSinceFlush += chunkFrames
            remainingFrames -= chunkFrames
        }

        replaceOutputBuffer(bytes).put(inputBuffer).flip()
    }
}
