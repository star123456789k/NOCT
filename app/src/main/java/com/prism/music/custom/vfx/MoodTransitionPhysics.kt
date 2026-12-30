package com.prism.music.custom.vfx

/**
 * Pure, zero-allocation cinema transition & pause slow-motion physics for NOCT optical mood VFX.
 *
 * - **700ms Cross-Dissolve**: Smoothly dissolves outgoing mood air (`1 -> 0`) while blooming
 *   incoming mood air (`0 -> 1`) over exactly [CROSSFADE_DURATION_MS] (`700ms`).
 * - **Pause Slow-Motion Drift**: On pause, smoothly decelerates physical motion speed to
 *   [PAUSE_SPEED_SCALE] (`22%`, within the `20~25%` cinema drift band) instead of freezing abruptly,
 *   and dims VFX luminance by `35%` down to [PAUSE_ALPHA_SCALE] (`0.65f`, synced with
 *   `NoctMotionPhysics.targetBacklightIntensity(playing = false)`).
 * - **Zero-Allocation**: All math operates on primitive floats mutating a pre-allocated state holder.
 */
object MoodTransitionPhysics {
    const val CROSSFADE_DURATION_MS: Int = 700
    const val CROSSFADE_DURATION_SEC: Float = CROSSFADE_DURATION_MS / 1000f

    /** Target simulation speed multiplier while paused (v2.1 §5.2: 0.15x slow-motion drift). */
    const val PAUSE_SPEED_SCALE: Float = 0.15f

    /** Target luminance/alpha multiplier while paused (v2.1 §5.2: 50% dimmed -> 0.50f). */
    const val PAUSE_ALPHA_SCALE: Float = 0.50f

    /** Smooth ramp duration (seconds) when transitioning between playing and paused drift. */
    const val PAUSE_RAMP_DURATION_SEC: Float = 0.48f

    /** Smooth presence fade-in / fade-out durations (v2.1 §5.2: 1350ms anti-pop-in within 1200~1500ms). */
    const val PRESENCE_FADE_IN_SEC: Float = 1.35f
    const val PRESENCE_FADE_OUT_SEC: Float = 0.65f

    /** Smooth Hermite cubic ease (`3t^2 - 2t^3`) for zero-allocation optical dissolves. */
    fun smoothEase(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Computes outgoing (`1 - ease(p)`) dissolve weight for a crossfade progress `p` in `0..1`. */
    fun outgoingDissolveWeight(progress: Float): Float =
        (1f - smoothEase(progress)).coerceIn(0f, 1f)

    /** Computes incoming (`ease(p)`) dissolve weight for a crossfade progress `p` in `0..1`. */
    fun incomingDissolveWeight(progress: Float): Float =
        smoothEase(progress).coerceIn(0f, 1f)

    /** Advances crossfade progress (`0..1`) over [CROSSFADE_DURATION_SEC] (`700ms`). */
    fun advanceCrossfade(currentProgress: Float, dtSec: Float): Float {
        if (currentProgress >= 1f) return 1f
        val safeDt = dtSec.coerceIn(0f, 0.1f)
        return (currentProgress + safeDt / CROSSFADE_DURATION_SEC).coerceIn(0f, 1f)
    }

    /** Smoothly approaches target playback speed (`1.0f` playing <-> `0.22f` paused slow-motion). */
    fun stepSpeedScale(currentScale: Float, isPlaying: Boolean, dtSec: Float): Float {
        val target = if (isPlaying) 1.0f else PAUSE_SPEED_SCALE
        val safeDt = dtSec.coerceIn(0f, 0.1f)
        val delta = (1.0f - PAUSE_SPEED_SCALE) * (safeDt / PAUSE_RAMP_DURATION_SEC)
        return when {
            currentScale < target -> (currentScale + delta).coerceAtMost(target)
            currentScale > target -> (currentScale - delta).coerceAtLeast(target)
            else -> target
        }
    }

    /** Smoothly approaches target luminance scale (`1.0f` playing <-> `0.65f` paused, 35% dim). */
    fun stepPauseAlphaScale(currentAlphaScale: Float, isPlaying: Boolean, dtSec: Float): Float {
        val target = if (isPlaying) 1.0f else PAUSE_ALPHA_SCALE
        val safeDt = dtSec.coerceIn(0f, 0.1f)
        val delta = (1.0f - PAUSE_ALPHA_SCALE) * (safeDt / PAUSE_RAMP_DURATION_SEC)
        return when {
            currentAlphaScale < target -> (currentAlphaScale + delta).coerceAtMost(target)
            currentAlphaScale > target -> (currentAlphaScale - delta).coerceAtLeast(target)
            else -> target
        }
    }

    /** Advances mood presence (`0..1`) based on whether an active mood should be rendered. */
    fun stepPresence(currentPresence: Float, wantVisible: Boolean, dtSec: Float): Float {
        val safeDt = dtSec.coerceIn(0f, 0.1f)
        return if (wantVisible) {
            (currentPresence + safeDt / PRESENCE_FADE_IN_SEC).coerceAtMost(1f)
        } else {
            (currentPresence - safeDt / PRESENCE_FADE_OUT_SEC).coerceAtLeast(0f)
        }
    }

    /** Computes frame time advancement incorporating pause slow-motion drift and emotion speed. */
    fun stepSimulationTime(
        currentTimeSec: Float,
        dtSec: Float,
        speedScale: Float,
        emotionSpeedMultiplier: Float = 1f,
    ): Float {
        val safeDt = dtSec.coerceIn(0f, 0.1f)
        val clampedSpeed = speedScale.coerceIn(0f, 2f)
        val clampedEmotion = emotionSpeedMultiplier.coerceIn(0.5f, 2f)
        return currentTimeSec + safeDt * clampedSpeed * clampedEmotion
    }
}
