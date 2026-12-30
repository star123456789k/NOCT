package com.prism.music.ui.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import com.prism.music.ui.theme.obsidian.ObsidianMoodPalette
import kotlin.math.PI
import kotlin.math.cos

/** Breathing cycle period for portrait MV ambient glow (7s, inside the 6..8s cinematic range). */
internal const val OBSIDIAN_VIDEO_GLOW_PERIOD_MS: Int = 7000
internal const val OBSIDIAN_VIDEO_GLOW_ALPHA_MIN: Float = 0.26f
internal const val OBSIDIAN_VIDEO_GLOW_ALPHA_MAX: Float = 0.38f
internal const val OBSIDIAN_VIDEO_GLOW_SCALE_MIN: Float = 0.98f
internal const val OBSIDIAN_VIDEO_GLOW_SCALE_MAX: Float = 1.04f
internal const val OBSIDIAN_VIDEO_GLOW_WIDTH_RATIO: Float = 1.20f
internal const val OBSIDIAN_VIDEO_GLOW_HEIGHT_RATIO: Float = 1.40f

/** Smooth sine EaseInOut wave in [0f, 1f] over normalized cycle [phase] in [0f, 1f). */
internal fun videoBreathingWave(phase: Float): Float =
    (0.5f - 0.5f * cos(phase.toDouble() * 2.0 * PI).toFloat()).coerceIn(0f, 1f)

internal fun videoBreathingAlpha(phase: Float): Float {
    val w = videoBreathingWave(phase)
    return OBSIDIAN_VIDEO_GLOW_ALPHA_MIN + (OBSIDIAN_VIDEO_GLOW_ALPHA_MAX - OBSIDIAN_VIDEO_GLOW_ALPHA_MIN) * w
}

internal fun videoBreathingScale(phase: Float): Float {
    val w = videoBreathingWave(phase)
    return OBSIDIAN_VIDEO_GLOW_SCALE_MIN + (OBSIDIAN_VIDEO_GLOW_SCALE_MAX - OBSIDIAN_VIDEO_GLOW_SCALE_MIN) * w
}

/**
 * Returns an infinite normalized breathing phase [0f, 1f] over [OBSIDIAN_VIDEO_GLOW_PERIOD_MS].
 * Read `.value` strictly inside a `graphicsLayer` or `drawBehind` lambda for 0-recomposition 120fps motion.
 */
@Composable
internal fun rememberObsidianVideoBreathPhase(): State<Float> {
    val transition = rememberInfiniteTransition(label = "obsidianVideoBreath")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = OBSIDIAN_VIDEO_GLOW_PERIOD_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "videoBreathPhase",
    )
}

/**
 * 120fps zero-recomposition cinematic ambient backlight behind the portrait MV frame.
 *
 * Uses the song's one-shot [ObsidianMoodPalette] (main + secondary orb, falling back to
 * [ObsidianMoodPalette.TitaniumMoonlight] for achromatic tracks — zero real-time frame pixel sampling)
 * rendered as two cached radial gradients spreading 120% horizontally and 140% vertically behind
 * the video container, modulated strictly inside [Modifier.graphicsLayer].
 */
@Composable
internal fun ObsidianVideoBreathingGlow(
    palette: ObsidianMoodPalette,
    breathPhase: () -> Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .graphicsLayer {
                clip = false
                val phase = breathPhase()
                alpha = videoBreathingAlpha(phase)
                val s = videoBreathingScale(phase)
                scaleX = s
                scaleY = s
            }
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val isPortrait = h > w
                val glowW = w * if (isPortrait) OBSIDIAN_VIDEO_GLOW_HEIGHT_RATIO else OBSIDIAN_VIDEO_GLOW_WIDTH_RATIO
                val glowH = h * if (isPortrait) OBSIDIAN_VIDEO_GLOW_WIDTH_RATIO else OBSIDIAN_VIDEO_GLOW_HEIGHT_RATIO
                val maxDim = maxOf(glowW, glowH).coerceAtLeast(1f)
                val scaleX = (glowW / maxDim).coerceAtLeast(0.25f)
                val scaleY = (glowH / maxDim).coerceAtLeast(0.25f)
                val pivot = Offset(w * 0.5f, h * 0.5f)

                val primaryRadius = (maxDim * 0.52f).coerceAtLeast(1f)
                val primaryBrush = Brush.radialGradient(
                    0.00f to palette.orb1Color.copy(alpha = 0.80f),
                    0.44f to palette.orb1Color.copy(alpha = 0.38f),
                    0.76f to palette.orb1Color.copy(alpha = 0.12f),
                    1.00f to Color.Transparent,
                    center = pivot,
                    radius = primaryRadius,
                )

                val lobeOffsetX = maxDim * 0.08f
                val lobeOffsetY = maxDim * 0.05f
                val lobeRadius = (maxDim * 0.44f).coerceAtLeast(1f)
                val leftLobeCenter = Offset(pivot.x - lobeOffsetX, pivot.y - lobeOffsetY)
                val rightLobeCenter = Offset(pivot.x + lobeOffsetX, pivot.y + lobeOffsetY)
                val leftLobeBrush = Brush.radialGradient(
                    0.00f to palette.orb2Color.copy(alpha = 0.46f),
                    0.48f to palette.orb2Color.copy(alpha = 0.20f),
                    0.78f to palette.orb2Color.copy(alpha = 0.06f),
                    1.00f to Color.Transparent,
                    center = leftLobeCenter,
                    radius = lobeRadius,
                )
                val rightLobeBrush = Brush.radialGradient(
                    0.00f to palette.orb2Color.copy(alpha = 0.46f),
                    0.48f to palette.orb2Color.copy(alpha = 0.20f),
                    0.78f to palette.orb2Color.copy(alpha = 0.06f),
                    1.00f to Color.Transparent,
                    center = rightLobeCenter,
                    radius = lobeRadius,
                )

                onDrawBehind {
                    withTransform({
                        scale(scaleX = scaleX, scaleY = scaleY, pivot = pivot)
                    }) {
                        drawCircle(brush = primaryBrush, radius = primaryRadius, center = pivot)
                        drawCircle(brush = leftLobeBrush, radius = lobeRadius, center = leftLobeCenter)
                        drawCircle(brush = rightLobeBrush, radius = lobeRadius, center = rightLobeCenter)
                    }
                }
            },
    )
}
