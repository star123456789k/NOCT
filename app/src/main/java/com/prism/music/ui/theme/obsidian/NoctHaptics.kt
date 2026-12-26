package com.prism.music.ui.theme.obsidian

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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import com.prism.music.ui.theme.LocalAppSettings

/**
 * NOCT v2.0 4-Stage Haptic Grammar constants (`VibrationEffect.Composition`, API 30+,
 * with safe `HapticFeedbackConstants` fallbacks and debounce gating).
 */
const val NOCT_HAPTIC_PLAY_PAUSE_THUD_SCALE: Float = 0.85f
const val NOCT_HAPTIC_PLAY_PAUSE_CLICK_SCALE: Float = 0.90f
const val NOCT_HAPTIC_PLAY_PAUSE_DEBOUNCE_MS: Long = 60L

const val NOCT_HAPTIC_SCRUBBER_SCALE: Float = 0.50f
const val NOCT_HAPTIC_SCRUBBER_DEBOUNCE_MS: Long = 45L

const val NOCT_HAPTIC_LYRIC_MICRO_TAP_SCALE: Float = 0.35f
const val NOCT_HAPTIC_LYRIC_MICRO_TAP_DEBOUNCE_MS: Long = 40L

const val NOCT_HAPTIC_PLAYLIST_ADD_FIRST_SCALE: Float = 0.55f
const val NOCT_HAPTIC_PLAYLIST_ADD_SECOND_SCALE: Float = 0.80f
const val NOCT_HAPTIC_PLAYLIST_ADD_DELAY_MS: Int = 45
const val NOCT_HAPTIC_PLAYLIST_ADD_DEBOUNCE_MS: Long = 120L

/** The 4 canonical tactile signatures of NOCT's studio-console haptic grammar. */
enum class NoctHapticPattern(
    val minDebounceMs: Long,
) {
    /** 1. Play/Pause toggle — heavy low-end thud. */
    PLAY_PAUSE_TOGGLE(NOCT_HAPTIC_PLAY_PAUSE_DEBOUNCE_MS),

    /** 2. Scrubber drag — crisp precision dial detent tick (`45ms` debounce). */
    SCRUBBER_DRAG_TICK(NOCT_HAPTIC_SCRUBBER_DEBOUNCE_MS),

    /** 3. Lyrics line snap / timeline tap — ultra-light micro tap (`0.35f`). */
    LYRIC_MICRO_TAP(NOCT_HAPTIC_LYRIC_MICRO_TAP_DEBOUNCE_MS),

    /** 4. Playlist add complete (`+` → `✓`) — distinct 2-step confirmation pulse (`45ms` gap). */
    PLAYLIST_ADDED_CONFIRM(NOCT_HAPTIC_PLAYLIST_ADD_DEBOUNCE_MS),
}

/** Pure debounce gate for a single haptic channel. */
internal class NoctHapticDebounce(
    private val minIntervalMs: Long,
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

/**
 * Shared NOCT v2.0 haptic controller implementing all 4 tactile grammar patterns via
 * `VibrationEffect.Composition` (API 30+) with graceful fallback to `HapticFeedbackConstants`.
 */
class NoctHaptics(
    private val view: View,
    private val enabled: () -> Boolean,
) {
    private val playPauseDebounce = NoctHapticDebounce(NOCT_HAPTIC_PLAY_PAUSE_DEBOUNCE_MS)
    private val scrubberDebounce = NoctHapticDebounce(NOCT_HAPTIC_SCRUBBER_DEBOUNCE_MS)
    private val lyricTapDebounce = NoctHapticDebounce(NOCT_HAPTIC_LYRIC_MICRO_TAP_DEBOUNCE_MS)
    private val playlistAddDebounce = NoctHapticDebounce(NOCT_HAPTIC_PLAYLIST_ADD_DEBOUNCE_MS)

    private val vibrator: Vibrator? by lazy(LazyThreadSafetyMode.NONE) {
        val ctx = view.context
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun supportsPrimitive(primitiveId: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val v = vibrator ?: return false
        if (!v.hasVibrator()) return false
        return runCatching { v.areAllPrimitivesSupported(primitiveId) }.getOrDefault(false)
    }

    private val playPauseEffect: VibrationEffect? by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@lazy null
        runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD) -> {
                    VibrationEffect.startComposition()
                        .addPrimitive(
                            VibrationEffect.Composition.PRIMITIVE_THUD,
                            NOCT_HAPTIC_PLAY_PAUSE_THUD_SCALE,
                        )
                        .compose()
                }
                supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK) -> {
                    VibrationEffect.startComposition()
                        .addPrimitive(
                            VibrationEffect.Composition.PRIMITIVE_CLICK,
                            NOCT_HAPTIC_PLAY_PAUSE_CLICK_SCALE,
                        )
                        .compose()
                }
                else -> null
            }
        }.getOrNull()
    }

    private val scrubberTickEffect: VibrationEffect? by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@lazy null
        runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) -> {
                    VibrationEffect.startComposition()
                        .addPrimitive(
                            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                            NOCT_HAPTIC_SCRUBBER_SCALE,
                        )
                        .compose()
                }
                supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK) -> {
                    VibrationEffect.startComposition()
                        .addPrimitive(
                            VibrationEffect.Composition.PRIMITIVE_TICK,
                            0.45f,
                        )
                        .compose()
                }
                else -> null
            }
        }.getOrNull()
    }

    private val lyricMicroTapEffect: VibrationEffect? by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@lazy null
        runCatching {
            if (supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK)) {
                VibrationEffect.startComposition()
                    .addPrimitive(
                        VibrationEffect.Composition.PRIMITIVE_TICK,
                        NOCT_HAPTIC_LYRIC_MICRO_TAP_SCALE,
                    )
                    .compose()
            } else {
                null
            }
        }.getOrNull()
    }

    private val playlistAddedEffect: VibrationEffect? by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@lazy null
        runCatching {
            val firstPrim = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) ->
                    VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK) ->
                    VibrationEffect.Composition.PRIMITIVE_TICK
                else -> return@runCatching null
            }
            if (!supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK)) return@runCatching null
            val firstScale = if (firstPrim == VibrationEffect.Composition.PRIMITIVE_TICK) {
                0.45f
            } else {
                NOCT_HAPTIC_PLAYLIST_ADD_FIRST_SCALE
            }
            VibrationEffect.startComposition()
                .addPrimitive(firstPrim, firstScale)
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    NOCT_HAPTIC_PLAYLIST_ADD_SECOND_SCALE,
                    NOCT_HAPTIC_PLAYLIST_ADD_DELAY_MS,
                )
                .compose()
        }.getOrNull()
    }

    private fun fireEffectOrFallback(effect: VibrationEffect?, fallback: () -> Unit) {
        val v = vibrator
        if (effect != null && v != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { v.vibrate(effect) }.onFailure { fallback() }
        } else {
            fallback()
        }
    }

    /** 1. Play / Pause toggle — Heavy Thud (`PRIMITIVE_THUD` or weighted `PRIMITIVE_CLICK`). */
    fun playPauseToggle(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!enabled() || !playPauseDebounce.shouldTrigger(nowMs)) return
        fireEffectOrFallback(playPauseEffect) {
            val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
            view.performHapticFeedback(constant)
        }
    }

    /** 2. Scrubber drag tick — Precision dial (`PRIMITIVE_LOW_TICK` / `CLOCK_TICK`, `45ms` debounce). */
    fun scrubberDragTick(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!enabled() || !scrubberDebounce.shouldTrigger(nowMs)) return
        fireEffectOrFallback(scrubberTickEffect) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /** 3. Lyrics line snap / timeline tap — ultra-light micro tap (`PRIMITIVE_TICK @ 0.35f`). */
    fun lyricMicroTap(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!enabled() || !lyricTapDebounce.shouldTrigger(nowMs)) return
        fireEffectOrFallback(lyricMicroTapEffect) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /** 4. Playlist add complete (`+` → `✓`) — distinct double-pulse confirmation (`45ms` gap). */
    fun playlistAddedConfirm(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!enabled() || !playlistAddDebounce.shouldTrigger(nowMs)) return
        fireEffectOrFallback(playlistAddedEffect) {
            val first = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.CONTEXT_CLICK
            }
            view.performHapticFeedback(first)
            if (view.isAttachedToWindow) {
                view.postDelayed(
                    {
                        if (enabled() && view.isAttachedToWindow) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    },
                    NOCT_HAPTIC_PLAYLIST_ADD_DELAY_MS.toLong(),
                )
            }
        }
    }
}

@Composable
fun rememberNoctHaptics(): NoctHaptics {
    val view = LocalView.current
    val settings = LocalAppSettings.current
    val latest = rememberUpdatedState(settings.haptics)
    return remember(view) { NoctHaptics(view) { latest.value } }
}
