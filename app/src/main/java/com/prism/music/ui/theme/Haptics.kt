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

/** Player haptics, gated by the Haptics setting, backed by [com.prism.music.ui.theme.obsidian.NoctHaptics]. */
class Haptics(private val view: View, private val enabled: () -> Boolean) {
    private val noct = com.prism.music.ui.theme.obsidian.NoctHaptics(view, enabled)

    private fun buzz(constant: Int) {
        if (enabled()) view.performHapticFeedback(constant)
    }

    /** A button press: play/pause, skip, like, shuffle… */
    fun click() = buzz(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)

    /** A lighter tick, for toggles and small controls. */
    fun tick() = buzz(HapticFeedbackConstants.CLOCK_TICK)

    /** 1. Play/Pause toggle — heavy low-end thud (`PRIMITIVE_THUD` or weighted `PRIMITIVE_CLICK`). */
    fun playPauseToggle(nowMs: Long = SystemClock.elapsedRealtime()) = noct.playPauseToggle(nowMs)

    /**
     * 2. NOCT restrained Hi-Fi dial detent tick for scrubber drag & lyric boundaries (`45ms` debounce).
     */
    fun dialTick(nowMs: Long = SystemClock.elapsedRealtime()) = noct.scrubberDragTick(nowMs)

    /** Alias for [dialTick] matching the v2.0 haptic grammar name. */
    fun scrubberDragTick(nowMs: Long = SystemClock.elapsedRealtime()) = noct.scrubberDragTick(nowMs)

    /** 3. Lyrics line snap / timeline tap — ultra-light micro tap (`PRIMITIVE_TICK @ 0.35f`). */
    fun lyricMicroTap(nowMs: Long = SystemClock.elapsedRealtime()) = noct.lyricMicroTap(nowMs)

    /** 4. Playlist add complete (`+` → `✓`) — distinct 2-step confirmation pulse (`45ms` gap). */
    fun playlistAddedConfirm(nowMs: Long = SystemClock.elapsedRealtime()) = noct.playlistAddedConfirm(nowMs)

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
