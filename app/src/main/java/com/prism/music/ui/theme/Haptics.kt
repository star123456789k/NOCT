package com.prism.music.ui.theme

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/** NOCT 4/5 restrained Hi-Fi dial haptic constants (`PRIMITIVE_LOW_TICK` @ 0.5f, 45ms debounce). */
const val NOCT_DIAL_HAPTIC_SCALE: Float = 0.5f
const val NOCT_DIAL_HAPTIC_DEBOUNCE_MS: Long = 45L

/**
 * Pure debounce gate for rapid scrubber drags so dial clicks stay crisp and never blur together.
 */
internal class DialHapticDebounce(
    private val minIntervalMs: Long = NOCT_DIAL_HAPTIC_DEBOUNCE_MS,
) {
    private var lastTriggerMs: Long = -1L

    fun shouldTrigger(nowMs: Long): Boolean {
        val prev = lastTriggerMs
        if (prev >= 0L && (nowMs - prev) < minIntervalMs) return false
        lastTriggerMs = nowMs
        return true
    }

    fun reset() {
        lastTriggerMs = -1L
    }
}

/** Player haptics, gated by the Haptics setting. */
class Haptics(private val view: View, private val enabled: () -> Boolean) {
    private val dialDebounce = DialHapticDebounce()

    private val vibrator: Vibrator? by lazy(LazyThreadSafetyMode.NONE) {
        val ctx = view.context
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private val lowTickEffect: VibrationEffect? by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@lazy null
        val v = vibrator ?: return@lazy null
        if (!v.hasVibrator()) return@lazy null
        val supported = runCatching {
            v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
        }.getOrDefault(false)
        if (!supported) return@lazy null
        runCatching {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, NOCT_DIAL_HAPTIC_SCALE)
                .compose()
        }.getOrNull()
    }

    private fun buzz(constant: Int) {
        if (enabled()) view.performHapticFeedback(constant)
    }

    /** A button press: play/pause, skip, like, shuffle… */
    fun click() = buzz(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)

    /** A lighter tick, for toggles and small controls. */
    fun tick() = buzz(HapticFeedbackConstants.CLOCK_TICK)

    /**
     * NOCT 4/5 restrained Hi-Fi dial detent tick for scrubber lyric boundaries & start/end edges:
     * - API 30+ supported hardware: `VibrationEffect.Composition.PRIMITIVE_LOW_TICK` at scale `0.5f`.
     * - Legacy / unsupported hardware: safe fallback to `HapticFeedbackConstants.CLOCK_TICK`.
     * - Debounced (`45ms`) so rapid scrubbing stays tactile and crisp.
     */
    fun dialTick(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!enabled()) return
        if (!dialDebounce.shouldTrigger(nowMs)) return
        val effect = lowTickEffect
        val v = vibrator
        if (effect != null && v != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { v.vibrate(effect) }.onFailure {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /** A swipe crossed the point where letting go changes the song. */
    fun threshold() = buzz(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CONTEXT_CLICK)

    /** A swipe changed the song. */
    fun gestureEnd() = buzz(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CONTEXT_CLICK)
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    val settings = LocalAppSettings.current
    val latest = androidx.compose.runtime.rememberUpdatedState(settings.haptics)
    return remember(view) { Haptics(view) { latest.value } }
}
