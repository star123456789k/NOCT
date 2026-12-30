package com.prism.music.ui.player

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 순수 Kotlin 저음·서브우퍼 촉각 햅틱 의사결정 플래너 (0-Allocation, Android 런타임 비의존).
 * - LRA 리니어 모터 관성에 맞춘 3단 킥 엔벨로프(어택 → 바디 → 감쇠/서브 연결)를 계산합니다.
 * - 실제 Android 진동 모터 데드존(진폭 ~14 이상)을 넘는 부드러운 극저음 럼블 곡선과 65ms 고속 808 락온을 제공합니다.
 */
internal class BassHapticPlanner {
    enum class Action {
        NONE,
        KICK_WAVE,
        KICK_DRY,
        SUSTAIN_WAVE,
        FALLBACK_SUB_PULSE,
        RELEASE_TAIL,
        RELEASE_CANCEL,
    }

    class Decision {
        var action: Action = Action.NONE
        var peakAmp: Int = 0
        var bodyAmp: Int = 0
        var tailAmp: Int = 0
        var midAmp: Int = 0
        var sustainAmp: Int = 0
        var punchStrength: Float = 0f
        var attackMs: Long = 0L
        var bodyMs: Long = 0L
        var tailMs: Long = 0L
        var hasSubTail: Boolean = false
        var level: Int = 0

        fun clear() {
            action = Action.NONE
            peakAmp = 0
            bodyAmp = 0
            tailAmp = 0
            midAmp = 0
            sustainAmp = 0
            punchStrength = 0f
            attackMs = 0L
            bodyMs = 0L
            tailMs = 0L
            hasSubTail = false
            level = 0
        }
    }

    private var lastKickMs: Long = -10_000L
    private var lastRumbleMs: Long = -10_000L
    private var kickHoldUntilMs: Long = 0L
    private var subHighSinceMs: Long = 0L
    private var prevBass: Float = 0f
    private var prevSub: Float = 0f
    private var lastAmp: Int = 0
    internal var rumbling: Boolean = false
        private set

    fun reset(): Boolean {
        val wasRumbling = rumbling
        prevBass = 0f
        prevSub = 0f
        lastAmp = 0
        kickHoldUntilMs = 0L
        subHighSinceMs = 0L
        rumbling = false
        return wasRumbling
    }

    fun evaluate(
        nowMs: Long,
        bassImpact: Float,
        subBassEnergy: Float,
        level: Int,
        playing: Boolean,
        hasAmplitude: Boolean,
        supportsDryPrimitives: Boolean,
        out: Decision,
    ) {
        out.clear()
        if (!playing || level <= 0) {
            if (reset()) {
                out.action = Action.RELEASE_CANCEL
            }
            return
        }

        val safeBass = bassImpact.coerceIn(0f, 1f)
        val safeSub = subBassEnergy.coerceIn(0f, 1f)
        val subDelta = safeSub - prevSub
        out.level = level

        val kickThreshold = when (level) {
            1 -> 0.48f
            2 -> 0.40f
            3 -> 0.33f
            else -> 0.26f
        }
        val kickCooldownMs = when (level) {
            1 -> 130L
            2 -> 110L
            3 -> 92L
            else -> 78L
        }
        val subEnter = when (level) {
            1 -> 0.54f
            2 -> 0.46f
            3 -> 0.38f
            else -> 0.32f
        }
        val subExit = subEnter * 0.72f

        val risingKick = safeBass >= kickThreshold &&
            (prevBass < kickThreshold * 0.88f || safeBass - prevBass >= 0.10f)
        val subPunch = safeSub >= 0.52f && subDelta >= 0.12f && safeBass >= kickThreshold * 0.68f
        val kickReady = (risingKick || subPunch) && (nowMs - lastKickMs >= kickCooldownMs)

        // 히스테리시스 + 65ms 고속 808 락온 (짧은 808 글라이드·드랍도 박자에 밀착 반응)
        val subActive = if (rumbling) {
            if (safeSub >= subExit) {
                true
            } else {
                subHighSinceMs = 0L
                false
            }
        } else if (safeSub >= subEnter) {
            if (subHighSinceMs == 0L) subHighSinceMs = nowMs
            nowMs - subHighSinceMs >= SUB_CONFIRM_MS
        } else {
            subHighSinceMs = 0L
            false
        }

        if (hasAmplitude) {
            val sustainAmp = if (subActive) computeSubAmplitude(safeSub, level, subExit) else 0
            if (kickReady) {
                val bassNorm = ((safeBass - kickThreshold * 0.55f) / (1f - kickThreshold * 0.55f)).coerceIn(0f, 1f)
                val subPunchNorm = if (subPunch) (subDelta * 2.8f + safeSub * 0.42f).coerceIn(0f, 1f) else 0f
                val punchStrength = maxOf(bassNorm, subPunchNorm).coerceIn(0f, 1f)
                val peakAmp = computeKickAmplitude(punchStrength, safeSub, level)
                out.punchStrength = punchStrength
                out.peakAmp = peakAmp

                if (!subActive && punchStrength < 0.44f && supportsDryPrimitives) {
                    // 건조하고 단단한 소형 킥: THUD/LOW_TICK 프리미티브로 잔진동 없이 선명한 타격
                    out.action = Action.KICK_DRY
                    kickHoldUntilMs = nowMs + 34L
                    lastAmp = 0
                    rumbling = false
                } else {
                    // LRA 3단 물리 스컬프팅: 고속 어택(12~16ms) + 저음 바디(14~20ms) + 감쇠/서브 연결(10~18ms)
                    val isHeavy = punchStrength >= 0.50f
                    val bodyScale = when {
                        level == 1 -> 0.42f
                        isHeavy -> 0.52f
                        else -> 0.44f
                    }
                    val bodyAmp = (peakAmp * bodyScale).roundToInt().coerceIn(12, 185)
                    val attackMs = if (level == 1) 12L else if (isHeavy) 16L else 14L
                    val bodyMs = if (level == 1) 14L else if (isHeavy) 20L else 15L
                    val tailMs = if (subActive) 18L else if (isHeavy) 14L else 10L
                    val tailAmp = if (subActive) {
                        sustainAmp.coerceAtLeast(14)
                    } else {
                        (peakAmp * 0.16f).roundToInt().coerceIn(8, 36)
                    }
                    out.action = Action.KICK_WAVE
                    out.bodyAmp = bodyAmp
                    out.tailAmp = tailAmp
                    out.sustainAmp = sustainAmp
                    out.attackMs = attackMs
                    out.bodyMs = bodyMs
                    out.tailMs = tailMs
                    out.hasSubTail = subActive
                    kickHoldUntilMs = nowMs + attackMs + bodyMs + tailMs - 2L
                    lastAmp = if (subActive) tailAmp else 0
                    rumbling = subActive
                    lastRumbleMs = nowMs
                }
                lastKickMs = nowMs
            } else if (nowMs >= kickHoldUntilMs && subActive && sustainAmp > 0) {
                // 연속 서브베이스 럼블: 30ms 오버랩 갱신 + 급변 시 즉시 추적 (데드존 이상에서 매끄러운 호흡)
                val elapsed = nowMs - lastRumbleMs
                val ampJump = abs(sustainAmp - lastAmp)
                if (!rumbling || elapsed >= 30L || (elapsed >= 18L && ampJump >= 10)) {
                    val midAmp = if (lastAmp > 0) ((lastAmp * 2 + sustainAmp * 3) / 5).coerceIn(1, 255) else sustainAmp
                    out.action = Action.SUSTAIN_WAVE
                    out.midAmp = midAmp
                    out.sustainAmp = sustainAmp
                    lastAmp = sustainAmp
                    rumbling = true
                    lastRumbleMs = nowMs
                }
            } else if (nowMs >= kickHoldUntilMs && rumbling && !subActive) {
                // 드랍 종료 시 잔진동 없이 깔끔하게 감쇠 또는 즉시 정지
                if (lastAmp <= 18) {
                    out.action = Action.RELEASE_CANCEL
                } else {
                    out.action = Action.RELEASE_TAIL
                    out.tailAmp = (lastAmp * 0.25f).roundToInt().coerceIn(8, 28)
                }
                lastAmp = 0
                rumbling = false
            }
        } else {
            if (kickReady) {
                val bassNorm = ((safeBass - kickThreshold * 0.55f) / (1f - kickThreshold * 0.55f)).coerceIn(0f, 1f)
                val subPunchNorm = if (subPunch) (subDelta * 2.8f + safeSub * 0.42f).coerceIn(0f, 1f) else 0f
                out.punchStrength = maxOf(bassNorm, subPunchNorm).coerceIn(0f, 1f)
                out.peakAmp = 220
                out.action = Action.KICK_DRY
                lastKickMs = nowMs
            } else if (subActive) {
                val pulseGap = when (level) {
                    1 -> 160L
                    2 -> 130L
                    3 -> 105L
                    else -> 88L
                }
                if (nowMs - lastRumbleMs >= pulseGap) {
                    out.action = Action.FALLBACK_SUB_PULSE
                    out.punchStrength = safeSub
                    lastRumbleMs = nowMs
                    rumbling = true
                }
            } else {
                rumbling = false
            }
        }

        prevBass = safeBass
        prevSub = safeSub
    }

    companion object {
        const val SUB_CONFIRM_MS: Long = 65L

        fun computeSubAmplitude(sub: Float, level: Int, floor: Float): Int {
            val norm = ((sub - floor) / (1f - floor)).coerceIn(0f, 1f)
            val shaped = norm.pow(1.30f).coerceIn(0f, 1f)
            val (minAmp, maxAmp) = when (level) {
                1 -> 14 to 30
                2 -> 24 to 50
                3 -> 38 to 78
                else -> 56 to 118
            }
            return (minAmp + shaped * (maxAmp - minAmp)).roundToInt().coerceIn(1, 255)
        }

        fun computeKickAmplitude(intensity: Float, sub: Float, level: Int): Int {
            val boosted = (intensity * 0.88f + sub * 0.16f).coerceIn(0f, 1f)
            val curved = boosted.pow(0.85f).coerceIn(0f, 1f)
            val (minAmp, maxAmp) = when (level) {
                1 -> 48 to 92
                2 -> 96 to 158
                3 -> 162 to 228
                else -> 210 to 255
            }
            return (minAmp + curved * (maxAmp - minAmp)).roundToInt().coerceIn(12, 255)
        }
    }
}

/**
 * 서브우퍼 리얼 체감(연속 극저음 럼블 + 3단 LRA 킥 어택 타격) 촉각 햅틱 엔진.
 *
 * - **연속 극저음/서브베이스(`subBassEnergy`, 20~88Hz Butterworth LPF)**: 진폭 제어(`hasAmplitudeControl`)
 *   지원 모터에서 30ms 주기로 겹치는(overlapping) 데드존 보정 웨이브폼(`createWaveform`)을 공급해,
 *   808 베이스·드롭·극저음 지속 구간에서 실제 서브우퍼처럼 매끄럽게 떨림을 유지합니다.
 * - **킥 드럼 순간 타격(`bassImpact`)**: LRA 관성에 맞춘 고속 어택(12~16ms) + 저음 바디 + 깔끔한 감쇠로
 *   4-on-the-floor 연속 비트에서도 뭉개짐 없이 단단한 가슴 타격감을 전달합니다.
 * - **전역 백그라운드 허용**: Android 13+ `VibrationAttributes.USAGE_MEDIA` (하위 `AudioAttributes.USAGE_MEDIA`)
 *   지정으로 홈 화면·다른 앱 사용 중에도 Android OS가 진동을 차단하지 않습니다.
 */
internal class BassHapticEngine(context: Context) {
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }.getOrNull()

    internal val hasVibrator: Boolean = runCatching { vibrator?.hasVibrator() == true }.getOrDefault(false)
    private val hasAmplitude: Boolean = runCatching { vibrator?.hasAmplitudeControl() == true }.getOrDefault(false)

    private val mediaVibrationAttributes: VibrationAttributes? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA)
            }.getOrNull()
        } else null

    private val legacyMediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val supportsThud: Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && hasVibrator) {
        runCatching {
            vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD) == true
        }.getOrDefault(false)
    } else false

    private val supportsLowTick: Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && hasVibrator) {
        runCatching {
            vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) == true
        }.getOrDefault(false)
    } else false

    private val supportsTick: Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasVibrator) {
        runCatching {
            vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) == true
        }.getOrDefault(false)
    } else false

    private val planner = BassHapticPlanner()
    private val decisionScratch = BassHapticPlanner.Decision()

    private val pendingOp = AtomicReference<Any?>(null)
    private val drainScheduled = AtomicBoolean(false)

    private fun scheduleDrain() {
        if (drainScheduled.compareAndSet(false, true)) {
            hapticExecutor.execute {
                try {
                    while (true) {
                        val op = pendingOp.getAndSet(null) ?: break
                        if (op === CANCEL_SENTINEL) {
                            runCatching { vibrator?.cancel() }
                        } else if (op is VibrationEffect) {
                            performVibrate(op)
                        }
                    }
                } finally {
                    drainScheduled.set(false)
                    if (pendingOp.get() != null) {
                        scheduleDrain()
                    }
                }
            }
        }
    }

    private fun enqueueEffect(effect: VibrationEffect) {
        pendingOp.set(effect)
        scheduleDrain()
    }

    private fun enqueueCancel() {
        pendingOp.set(CANCEL_SENTINEL)
        scheduleDrain()
    }

    fun reset(cancelActive: Boolean = false) {
        val wasRumbling = planner.reset()
        if (wasRumbling && cancelActive) {
            enqueueCancel()
        }
    }

    /**
     * 매 틱(~10ms) 실시간 저음 타격(`bassImpact`) + 극저음 지속 에너지(`subBassEnergy`)를 입력받아
     * 서브우퍼 연속 럼블과 킥 타격을 유기적으로 합성합니다.
     *
     * @param level 0: 끄기, 1: 초미세, 2: 미세, 3: 보통, 4: 강함
     */
    fun step(
        bassImpact: Float,
        subBassEnergy: Float,
        level: Int,
        playing: Boolean,
    ) {
        if (!hasVibrator) {
            planner.reset()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val supportsDry = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (supportsThud || supportsLowTick)
        planner.evaluate(
            nowMs = now,
            bassImpact = bassImpact,
            subBassEnergy = subBassEnergy,
            level = level,
            playing = playing,
            hasAmplitude = hasAmplitude,
            supportsDryPrimitives = supportsDry,
            out = decisionScratch,
        )

        when (decisionScratch.action) {
            BassHapticPlanner.Action.NONE -> Unit
            BassHapticPlanner.Action.KICK_WAVE -> {
                emit(
                    VibrationEffect.createWaveform(
                        longArrayOf(decisionScratch.attackMs, decisionScratch.bodyMs, decisionScratch.tailMs),
                        intArrayOf(decisionScratch.peakAmp, decisionScratch.bodyAmp, decisionScratch.tailAmp),
                        -1,
                    ),
                )
            }
            BassHapticPlanner.Action.KICK_DRY -> {
                fireDryKick(decisionScratch.level, decisionScratch.punchStrength, decisionScratch.peakAmp)
            }
            BassHapticPlanner.Action.SUSTAIN_WAVE -> {
                emit(
                    VibrationEffect.createWaveform(
                        longArrayOf(14L, 34L),
                        intArrayOf(decisionScratch.midAmp, decisionScratch.sustainAmp),
                        -1,
                    ),
                )
            }
            BassHapticPlanner.Action.FALLBACK_SUB_PULSE -> {
                fireFallbackSubPulse(decisionScratch.level, decisionScratch.punchStrength)
            }
            BassHapticPlanner.Action.RELEASE_TAIL -> {
                emit(VibrationEffect.createOneShot(10L, decisionScratch.tailAmp))
            }
            BassHapticPlanner.Action.RELEASE_CANCEL -> {
                enqueueCancel()
            }
        }
    }

    /** 설정 변경 시 사용자가 선택한 서브우퍼 강도를 즉시 체감할 수 있는 샘플 진동 ("퉁! … 퉁—"). */
    fun preview(level: Int) {
        if (level <= 0 || !hasVibrator) return
        if (hasAmplitude) {
            val kickAmp = BassHapticPlanner.computeKickAmplitude(0.86f, 0.72f, level)
            val bodyAmp = (kickAmp * (if (level == 1) 0.42f else 0.52f)).roundToInt().coerceIn(12, 185)
            val dampAmp = (kickAmp * 0.16f).roundToInt().coerceIn(8, 36)
            val subTail = BassHapticPlanner.computeSubAmplitude(0.78f, level, 0.30f)
            val attackMs = if (level == 1) 12L else 16L
            val bodyMs = if (level == 1) 14L else 20L
            emit(
                VibrationEffect.createWaveform(
                    longArrayOf(attackMs, bodyMs, 10L, 90L, attackMs, bodyMs, 42L),
                    intArrayOf(kickAmp, bodyAmp, dampAmp, 0, kickAmp, bodyAmp, subTail),
                    -1,
                ),
            )
        } else {
            fireDryKick(level, 0.85f, 220)
        }
    }

    private fun fireDryKick(level: Int, intensity: Float, fallbackAmp: Int) {
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (supportsThud || supportsLowTick || supportsTick)) {
            val scale = when (level) {
                1 -> 0.18f + intensity * 0.16f
                2 -> 0.34f + intensity * 0.24f
                3 -> 0.56f + intensity * 0.28f
                else -> 0.78f + intensity * 0.22f
            }.coerceIn(0.12f, 1.0f)

            val comp = VibrationEffect.startComposition()
            when {
                level == 1 && supportsLowTick -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale)
                }
                supportsThud -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale)
                    if (level >= 3 && supportsLowTick && intensity > 0.52f) {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, (scale * 0.65f).coerceIn(0.20f, 0.90f), 12)
                    }
                }
                supportsLowTick -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale)
                else -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale)
            }
            comp.compose()
        } else {
            val durMs = when (level) {
                1 -> 10L
                2 -> 14L
                3 -> 20L
                else -> 26L
            }
            VibrationEffect.createOneShot(durMs, fallbackAmp.coerceIn(12, 255))
        }
        emit(effect)
    }

    private fun fireFallbackSubPulse(level: Int, sub: Float) {
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (supportsLowTick || supportsThud)) {
            val scale = when (level) {
                1 -> 0.12f + sub * 0.10f
                2 -> 0.20f + sub * 0.16f
                3 -> 0.32f + sub * 0.22f
                else -> 0.46f + sub * 0.26f
            }.coerceIn(0.08f, 0.76f)
            val comp = VibrationEffect.startComposition()
            comp.addPrimitive(
                if (supportsLowTick) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else VibrationEffect.Composition.PRIMITIVE_THUD,
                scale,
            )
            comp.compose()
        } else {
            VibrationEffect.createOneShot(if (level == 1) 12L else 22L, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        emit(effect)
    }

    private fun emit(effect: VibrationEffect) {
        if (!hasVibrator) return
        enqueueEffect(effect)
    }

    private fun performVibrate(effect: VibrationEffect) {
        val vib = vibrator ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && mediaVibrationAttributes != null) {
                vib.vibrate(effect, mediaVibrationAttributes)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(effect, legacyMediaAudioAttributes)
            }
        }
    }

    private companion object {
        private val CANCEL_SENTINEL = Any()
        private val hapticExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "PrismHapticIPC").apply {
                isDaemon = true
            }
        }
    }
}
