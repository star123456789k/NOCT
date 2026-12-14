package com.prism.music.custom

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max

// =================================================================================================
// 1. OpticalFiberDivider
// =================================================================================================

/**
 * `0.6.dp` optical-fiber hairline divider: brightest at center and vanishing smoothly at both ends.
 * Gradient: `Transparent → Accent 40% → White 65% → Accent 40% → Transparent`.
 */
@Composable
fun OpticalFiberDivider(
    modifier: Modifier = Modifier,
    accentColor: Color = Color.Unspecified,
    thickness: Dp = 0.6.dp,
    horizontalPadding: Dp = 0.dp,
) {
    val tokens = LocalPrismDesignTokens.current
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .height(thickness)
            .drawBehind {
                val brush = opticalFiberDividerBrush(resolvedAccent, size.width)
                drawRect(brush = brush)
            },
    )
}

/**
 * Bottom optical-fiber hairline modifier (`0.6.dp`) that draws without altering layout height.
 */
fun Modifier.opticalFiberBottomDivider(
    accentColor: Color = Color.Unspecified,
    thickness: Dp = 0.6.dp,
    horizontalInset: Dp = 0.dp,
): Modifier = composed {
    val tokens = LocalPrismDesignTokens.current
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    this.drawWithCache {
        val strokePx = thickness.toPx().coerceAtLeast(1f)
        val insetPx = horizontalInset.toPx()
        val drawWidth = (size.width - insetPx * 2f).coerceAtLeast(1f)
        val brush = opticalFiberDividerBrush(resolvedAccent, drawWidth, startX = insetPx)
        onDrawWithContent {
            drawContent()
            val y = size.height - strokePx * 0.5f
            drawLine(
                brush = brush,
                start = Offset(insetPx, y),
                end = Offset(size.width - insetPx, y),
                strokeWidth = strokePx,
            )
        }
    }
}

internal fun opticalFiberDividerBrush(
    accent: Color,
    width: Float,
    startX: Float = 0f,
): Brush = Brush.horizontalGradient(
    0.00f to Color.Transparent,
    0.18f to accent.copy(alpha = 0.34f),
    0.50f to Color.White.copy(alpha = 0.56f),
    0.82f to accent.copy(alpha = 0.34f),
    1.00f to Color.Transparent,
    startX = startX,
    endX = startX + width.coerceAtLeast(1f),
)

// =================================================================================================
// 2. CrystalTileBezel
// =================================================================================================

/**
 * Zero-blur ultra-lightweight glass bezel modifier for thumbnails & album covers:
 * - `0.75.dp` diagonal glass bezel outline
 * - Thin top-left lens specular sheen line (`LinearGradient`)
 */
fun Modifier.crystalTileBezel(
    shape: Shape,
    accentTint: Color = Color.Unspecified,
    bezelWidth: Dp = 0.75.dp,
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    return composed {
        val tokens = LocalPrismDesignTokens.current
        val schemePrimary = MaterialTheme.colorScheme.primary
        val resolvedAccent = remember(accentTint, schemePrimary, tokens.intensityLevel) {
            val raw = if (accentTint.isSpecified) accentTint else schemePrimary
            PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
        }
        val intensity = tokens.prismDispersionScale.coerceIn(0.65f, 1.45f)

        this.drawWithCache {
            val w = size.width
            val h = size.height
            val outline = shape.createOutline(size, layoutDirection, this)
            val strokePx = bezelWidth.toPx()

            val bezelBrush = Brush.linearGradient(
                0.00f to Color.White.copy(alpha = (0.34f * intensity).coerceAtMost(0.50f)),
                0.28f to resolvedAccent.copy(alpha = (0.20f * intensity).coerceAtMost(0.32f)),
                0.62f to Color.White.copy(alpha = 0.08f),
                1.00f to Color.White.copy(alpha = (0.20f * intensity).coerceAtMost(0.32f)),
                start = Offset.Zero,
                end = Offset(w.coerceAtLeast(1f), h.coerceAtLeast(1f)),
            )

            onDrawWithContent {
                drawContent()
                if (w <= 2f || h <= 2f) return@onDrawWithContent
                drawOutline(
                    outline = outline,
                    brush = bezelBrush,
                    style = Stroke(width = strokePx),
                )
            }
        }
    }
}

// =================================================================================================
// 3. RefractiveRippleIndication (Modern IndicationNodeFactory + DrawModifierNode — zero deprecated APIs)
// =================================================================================================

/**
 * Specular light-ring touch feedback + subtle spring press (`0.97f`) built strictly with
 * modern Compose [IndicationNodeFactory] and [DrawModifierNode] (no deprecated ripple APIs).
 */
data class RefractiveRippleIndication(
    val bounded: Boolean = true,
    val accentColor: Color = Color(0xFF7DD3FC),
    val pressScale: Float = DEFAULT_PRESS_SCALE,
    val ringWidthDp: Dp = 1.6.dp,
) : IndicationNodeFactory {

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        RefractiveRippleNode(
            interactionSource = interactionSource,
            bounded = bounded,
            accentColor = accentColor,
            pressScale = pressScale.coerceIn(0.90f, 1.0f),
            ringWidthDp = ringWidthDp,
        )

    companion object {
        const val DEFAULT_PRESS_SCALE = 0.97f
    }
}

@Composable
fun rememberRefractiveRipple(
    bounded: Boolean = true,
    accentColor: Color = Color.Unspecified,
    pressScale: Float = RefractiveRippleIndication.DEFAULT_PRESS_SCALE,
): IndicationNodeFactory {
    val tokens = LocalPrismDesignTokens.current
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    return remember(bounded, resolvedAccent, pressScale) {
        RefractiveRippleIndication(
            bounded = bounded,
            accentColor = resolvedAccent,
            pressScale = pressScale,
        )
    }
}

private class RefractiveRippleNode(
    private val interactionSource: InteractionSource,
    private val bounded: Boolean,
    private val accentColor: Color,
    private val pressScale: Float,
    private val ringWidthDp: Dp,
) : Modifier.Node(), DrawModifierNode {

    private val pressScaleAnim = Animatable(1f)
    private val pressTintAnim = Animatable(0f)
    private var scaleJob: Job? = null
    private var tintJob: Job? = null

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        animatePress(pressed = true)
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        animatePress(pressed = false)
                    }
                }
            }
        }
    }

    private fun animatePress(pressed: Boolean) {
        scaleJob?.cancel()
        scaleJob = coroutineScope.launch {
            pressScaleAnim.animateTo(
                targetValue = if (pressed) pressScale.coerceAtLeast(0.97f) else 1f,
                animationSpec = tween(durationMillis = if (pressed) 90 else 150, easing = FastOutSlowInEasing),
            ) {
                invalidateDraw()
            }
        }
        tintJob?.cancel()
        tintJob = coroutineScope.launch {
            pressTintAnim.animateTo(
                targetValue = if (pressed) 1f else 0f,
                animationSpec = tween(durationMillis = if (pressed) 90 else 160, easing = FastOutSlowInEasing),
            ) {
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val currentScale = pressScaleAnim.value
        val tintAlpha = pressTintAnim.value
        val drawContentAndTint: ContentDrawScope.() -> Unit = {
            drawContent()
            if (tintAlpha > 0.005f && size.width > 0f && size.height > 0f) {
                val drawSubtleTint: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
                    drawRect(color = Color.White.copy(alpha = 0.07f * tintAlpha))
                }
                if (bounded) {
                    clipRect { drawSubtleTint() }
                } else {
                    drawSubtleTint()
                }
            }
        }

        if (currentScale != 1f) {
            scale(scaleX = currentScale, scaleY = currentScale, pivot = center) {
                this@draw.drawContentAndTint()
            }
        } else {
            drawContentAndTint()
        }
    }
}

// =================================================================================================
// 4. 120Hz List Row Press Capsule · Single Now-Playing Spotlight · Thumbnail Underglow
// =================================================================================================

/**
 * Zero-blur high-gloss glass capsule lit immediately while a list row is pressed in PRISM SYNTH.
 * Completely no-op when [pressed] is false to keep 120Hz list scrolling untouched.
 */
fun Modifier.prismListRowPressCapsule(
    pressed: Boolean,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    accentColor: Color = Color.Unspecified,
): Modifier {
    if (!pressed) return this
    return composed {
        val tokens = LocalPrismDesignTokens.current
        if (!tokens.isPrismSynth) return@composed this
        val isCrystalCut = tokens.isCrystalCut
        val schemePrimary = MaterialTheme.colorScheme.primary
        val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
            val raw = if (accentColor.isSpecified) accentColor else schemePrimary
            PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
        }
        val disp = tokens.prismDispersionScale.coerceIn(0.75f, 1.40f)
        this.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val clipShapePath = Path().apply { addOutlineToPath(outline) }
            val strokePx = (if (isCrystalCut) 1.8.dp else 1.15.dp).toPx()
            val innerBevelPx = 0.5.dp.toPx().coerceAtLeast(1f)
            val innerInsetPx = strokePx + 1.0.dp.toPx()
            val topGloss = if (isCrystalCut) {
                Brush.verticalGradient(
                    0.00f to Color.White.copy(alpha = (0.20f * disp).coerceAtMost(0.28f)),
                    0.28f to Color.White.copy(alpha = (0.06f * disp).coerceAtMost(0.09f)),
                    0.56f to Color.Transparent,
                    1.00f to Color.White.copy(alpha = (0.08f * disp).coerceAtMost(0.12f)),
                    startY = 0f,
                    endY = size.height.coerceAtLeast(1f),
                )
            } else {
                Brush.verticalGradient(
                    0.00f to Color.White.copy(alpha = (0.16f * disp).coerceAtMost(0.24f)),
                    0.38f to Color.White.copy(alpha = 0.04f),
                    1.00f to Color.Transparent,
                    startY = 0f,
                    endY = size.height.coerceAtLeast(1f),
                )
            }
            val rimAlpha = if (isCrystalCut) PrismShaderGuardrail.crystalPrismRimAlpha(1f, disp) else (0.52f * disp).coerceAtMost(0.72f)
            val rimHighlight = lerp(resolvedAccent, Color.White, 0.42f)
            val rimBrush = Brush.linearGradient(
                0.00f to rimHighlight.copy(alpha = rimAlpha),
                0.35f to Color.White.copy(alpha = (rimAlpha * 1.04f).coerceAtMost(0.84f)),
                0.68f to resolvedAccent.copy(alpha = (rimAlpha * 0.92f).coerceAtMost(0.80f)),
                1.00f to rimHighlight.copy(alpha = (rimAlpha * 0.84f).coerceAtMost(0.76f)),
                start = Offset.Zero,
                end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f)),
            )
            val innerBevelBrush = Brush.linearGradient(
                0.0f to Color.White.copy(alpha = 0.68f),
                1.0f to Color.White.copy(alpha = 0.30f),
                start = Offset.Zero,
                end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f)),
            )
            onDrawWithContent {
                clipPath(clipShapePath) {
                    if (isCrystalCut) {
                        drawRect(color = tokens.obsidianBaseColor.copy(alpha = PrismShaderGuardrail.crystalClearDarkAlpha(active = true, pressed = true)))
                        drawRect(color = Color.White.copy(alpha = PrismShaderGuardrail.crystalClearWhiteWashAlpha(active = true, pressed = true)))
                    } else {
                        drawRect(color = tokens.obsidianBaseColor.copy(alpha = 0.44f))
                    }
                    drawRect(brush = topGloss)
                    if (isCrystalCut && size.width > innerInsetPx * 2.5f && size.height > innerInsetPx * 2.5f) {
                        val sx = ((size.width - innerInsetPx * 2f) / size.width).coerceIn(0.62f, 0.99f)
                        val sy = ((size.height - innerInsetPx * 2f) / size.height).coerceIn(0.62f, 0.99f)
                        scale(scaleX = sx, scaleY = sy, pivot = center) {
                            drawOutline(outline = outline, brush = innerBevelBrush, style = Stroke(width = innerBevelPx))
                        }
                    }
                }
                drawContent()
                drawOutline(outline = outline, brush = rimBrush, style = Stroke(width = strokePx))
            }
        }
    }
}

/**
 * Retained as a source-compatible no-op: Cut Crystal keeps icons completely clean without any
 * circular dark radial smudge behind them; only text uses [PrismDesignTokens.CRYSTAL_READABILITY_SHADOW].
 */
fun Modifier.crystalReadabilityIconShadow(): Modifier = this

/**
 * Spotlight treatment reserved EXCLUSIVELY for the single currently playing row in a list/queue:
 * - Floating high-gloss prism glass capsule (`ChromaticPrismOverlay`)
 * - Left `2.4.dp` luminous optical filament bar strictly matching the song/theme accent color
 */
fun Modifier.prismNowPlayingSpotlight(
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    accentColor: Color = Color.Unspecified,
): Modifier = composed {
    val tokens = LocalPrismDesignTokens.current
    if (!tokens.isPrismSynth) return@composed this
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    val disp = tokens.prismDispersionScale.coerceIn(0.75f, 1.45f)
    this
        .chromaticPrismOverlay(
            shape = shape,
            accentColor = resolvedAccent,
            active = true,
            rimWidth = 1.4.dp,
            obsidianAlpha = 0.54f,
        )
        .drawWithCache {
            val filamentW = 2.4.dp.toPx()
            val barH = (size.height * 0.48f).coerceIn(14.dp.toPx(), size.height * 0.50f)
            val startY = (size.height - barH) * 0.5f
            val endY = startY + barH
            val capR = filamentW * 0.5f
            val centerX = 3.5.dp.toPx() + capR
            val centerY = size.height * 0.5f
            val accentSoft = lerp(resolvedAccent, Color.White, 0.24f)
            val filamentBrush = Brush.verticalGradient(
                0.00f to resolvedAccent.copy(alpha = (0.78f * disp).coerceIn(0.45f, 0.94f)),
                0.35f to Color.White.copy(alpha = (0.94f * disp).coerceIn(0.75f, 1.0f)),
                0.65f to accentSoft.copy(alpha = (0.92f * disp).coerceIn(0.68f, 1.0f)),
                1.00f to resolvedAccent.copy(alpha = (0.80f * disp).coerceIn(0.48f, 0.94f)),
                startY = startY,
                endY = endY,
            )
            val glowRadius = (barH * 0.68f).coerceAtLeast(14.dp.toPx())
            val glowBrush = Brush.radialGradient(
                0.0f to resolvedAccent.copy(alpha = (0.34f * disp).coerceAtMost(0.50f)),
                0.55f to accentSoft.copy(alpha = (0.14f * disp).coerceAtMost(0.24f)),
                1.0f to Color.Transparent,
                center = Offset(centerX, centerY),
                radius = glowRadius,
            )
            onDrawWithContent {
                drawContent()
                if (size.width > 12f && size.height > 12f) {
                    drawCircle(
                        brush = glowBrush,
                        radius = glowRadius,
                        center = Offset(centerX, centerY),
                        blendMode = BlendMode.Screen,
                    )
                    drawLine(
                        brush = filamentBrush,
                        start = Offset(centerX, (startY + capR).coerceAtMost(centerY)),
                        end = Offset(centerX, (endY - capR).coerceAtLeast(centerY)),
                        strokeWidth = filamentW,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
}

/**
 * Computes pure accent-toned radial underglow stops for the active playing row's thumbnail
 * (zero hardcoded neon cyan/magenta hues).
 */
internal fun prismThumbnailUnderglowStops(
    accent: Color,
    glowGain: Float,
): Array<Pair<Float, Color>> {
    val g = glowGain.coerceIn(0.75f, 1.45f)
    val core = lerp(accent, Color.White, 0.18f)
    return arrayOf(
        0.00f to core.copy(alpha = (0.56f * g).coerceAtMost(0.78f)),
        0.46f to accent.copy(alpha = (0.30f * g).coerceAtMost(0.46f)),
        0.78f to accent.copy(alpha = (0.12f * g).coerceAtMost(0.22f)),
        1.00f to Color.Transparent,
    )
}

/**
 * Accent-matched radial color underglow reserved EXCLUSIVELY for the 1 currently playing row's thumbnail.
 */
fun Modifier.prismThumbnailUnderglow(
    accentColor: Color = Color.Unspecified,
): Modifier = composed {
    val tokens = LocalPrismDesignTokens.current
    if (!tokens.isPrismSynth) return@composed this
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    val glowGain = tokens.auraGlowScale.coerceIn(0.75f, 1.45f)
    val stops = remember(resolvedAccent, glowGain) {
        prismThumbnailUnderglowStops(resolvedAccent, glowGain)
    }
    this.drawBehind {
        if (size.width <= 1f || size.height <= 1f) return@drawBehind
        val radius = max(size.width, size.height) * 0.96f
        val glowBrush = Brush.radialGradient(
            colorStops = stops,
            center = center,
            radius = radius,
        )
        drawCircle(
            brush = glowBrush,
            radius = radius,
            center = center,
            blendMode = BlendMode.Screen,
        )
    }
}

