package com.prism.music.ui.theme.obsidian

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.prism.music.R
import com.prism.music.tr
import kotlin.math.PI
import kotlin.math.sin

// ── NOCT 5/5 Brand Micro-Object & Splash Constants ────────────────────────────

/** Total non-blocking breathing silver ring splash duration (0.4s). */
const val NOCT_SPLASH_DURATION_MS: Int = 400
const val NOCT_SPLASH_BLOOM_MS: Int = 160
const val NOCT_SPLASH_FADEOUT_MS: Int = 240

/** NOCT ultra-fine metallic silver loading ring stroke weight. */
val NOCT_LOADING_RING_STROKE: Dp = 1.5.dp
val NOCT_SILVER_RING_COLOR: Color = Color(0xFFE6E6EE)
const val NOCT_LOADING_ROTATE_MS: Int = 1250
const val NOCT_LOADING_BREATHE_MS: Int = 1400

/** 3-bar sine-wave micro-equalizer constants. */
const val NOCT_EQ_BAR_COUNT: Int = 3
const val NOCT_EQ_CYCLE_MS: Int = 1320
val NOCT_EQ_PAUSED_HEIGHTS: FloatArray = floatArrayOf(0.22f, 0.30f, 0.18f)

private val NOCT_EQ_FREQ_MULT = floatArrayOf(1.0f, 1.5f, 1.25f)
private val NOCT_EQ_PHASE_OFFSETS = floatArrayOf(0.0f, 2.05f, 4.10f)

/**
 * Pure sine-wave height calculation for bar [barIndex] (0..2) in [NoctMiniEqualizer].
 * Smoothly blends between resting low paused bars (`activeFactor = 0f`) and
 * organic audio-cadence sine motion (`activeFactor = 1f`).
 */
fun noctEqualizerBarHeight(
    barIndex: Int,
    phaseRad: Float,
    activeFactor: Float,
): Float {
    val idx = barIndex.coerceIn(0, NOCT_EQ_BAR_COUNT - 1)
    val paused = NOCT_EQ_PAUSED_HEIGHTS[idx]
    val a = activeFactor.coerceIn(0f, 1f)
    if (a <= 0.001f) return paused
    val wave = 0.5f + 0.5f * sin((phaseRad * NOCT_EQ_FREQ_MULT[idx] + NOCT_EQ_PHASE_OFFSETS[idx]).toDouble()).toFloat()
    val dancing = lerp(0.24f, 1.00f, wave)
    return lerp(paused, dancing, a)
}

/** Tracks single cold-launch display of [NoctSplashOverlay] per process. */
internal object NoctSplashState {
    @Volatile
    var consumed: Boolean = false
}

/**
 * Ultra-lightweight, non-blocking 0.4s NOCT Folded-Platinum 'N' Monogram launch dissolve.
 *
 * - Never intercepts pointer events (touches pass straight through to Home).
 * - Matches Android 12+ `#09090B` system SplashScreen canvas seamlessly with zero flash.
 * - Zero recompositions per frame: all paths, gradients, and progress states are cached & read
 *   strictly inside `drawWithCache` / `onDrawBehind`.
 */
@Composable
fun NoctSplashOverlay(
    reduceMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var visible by remember { mutableStateOf(!NoctSplashState.consumed && !reduceMotion) }
    if (!visible) return

    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        NoctSplashState.consumed = true
        // 0.00 -> 0.40 (160ms): folded-platinum N monogram breathes alive on #09090B obsidian
        progress.animateTo(
            targetValue = 0.40f,
            animationSpec = tween(durationMillis = NOCT_SPLASH_BLOOM_MS, easing = FastOutSlowInEasing),
        )
        // 0.40 -> 1.00 (240ms): monogram & obsidian veil dissolve smoothly into Home
        progress.animateTo(
            targetValue = 1.00f,
            animationSpec = tween(durationMillis = NOCT_SPLASH_FADEOUT_MS, easing = FastOutSlowInEasing),
        )
        visible = false
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("noct_splash_overlay")
            .drawWithCache {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val unitPx = 1.45.dp.toPx()
                val rPx = 2.0f * unitPx
                val glintStrokePx = 0.85f * unitPx
                fun pt(vx: Float, vy: Float): Offset = Offset(
                    center.x + (vx - 54f) * unitPx,
                    center.y + (vy - 54f) * unitPx,
                )

                val haloRadius = 46f * unitPx
                val haloBrush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.00f to Color(0x36DDE4FF),
                        0.52f to Color(0x129AA4C4),
                        1.00f to Color.Transparent,
                    ),
                    center = center,
                    radius = haloRadius,
                )

                val leftPillarPath = Path().apply {
                    val tl = pt(34.0f, 33.0f)
                    val br = pt(42.2f, 75.0f)
                    addRoundRect(RoundRect(tl.x, tl.y, br.x, br.y, CornerRadius(rPx, rPx)))
                }
                val rightPillarPath = Path().apply {
                    val tl = pt(65.8f, 33.0f)
                    val br = pt(74.0f, 75.0f)
                    addRoundRect(RoundRect(tl.x, tl.y, br.x, br.y, CornerRadius(rPx, rPx)))
                }
                val ribbonPath = Path().apply {
                    val p0 = pt(36.0f, 33.0f)
                    val p1 = pt(41.2f, 33.0f)
                    val q1c = pt(42.1f, 33.0f)
                    val q1e = pt(42.7f, 33.7f)
                    val p2 = pt(73.5f, 69.7f)
                    val q2c = pt(74.0f, 70.3f)
                    val q2e = pt(74.0f, 71.2f)
                    val p3 = pt(74.0f, 73.0f)
                    val q3c = pt(74.0f, 75.0f)
                    val q3e = pt(72.0f, 75.0f)
                    val p4 = pt(66.8f, 75.0f)
                    val q4c = pt(65.9f, 75.0f)
                    val q4e = pt(65.3f, 74.3f)
                    val p5 = pt(34.5f, 38.3f)
                    val q5c = pt(34.0f, 37.7f)
                    val q5e = pt(34.0f, 36.8f)
                    val p6 = pt(34.0f, 35.0f)
                    val q6c = pt(34.0f, 33.0f)
                    moveTo(p0.x, p0.y)
                    lineTo(p1.x, p1.y)
                    quadraticTo(q1c.x, q1c.y, q1e.x, q1e.y)
                    lineTo(p2.x, p2.y)
                    quadraticTo(q2c.x, q2c.y, q2e.x, q2e.y)
                    lineTo(p3.x, p3.y)
                    quadraticTo(q3c.x, q3c.y, q3e.x, q3e.y)
                    lineTo(p4.x, p4.y)
                    quadraticTo(q4c.x, q4c.y, q4e.x, q4e.y)
                    lineTo(p5.x, p5.y)
                    quadraticTo(q5c.x, q5c.y, q5e.x, q5e.y)
                    lineTo(p6.x, p6.y)
                    quadraticTo(q6c.x, q6c.y, p0.x, p0.y)
                    close()
                }
                val leftShadowPath = Path().apply {
                    val a = pt(34.0f, 36.8f)
                    val b = pt(42.2f, 46.4f)
                    val c = pt(42.2f, 57.2f)
                    val d = pt(34.0f, 47.6f)
                    moveTo(a.x, a.y)
                    lineTo(b.x, b.y)
                    lineTo(c.x, c.y)
                    lineTo(d.x, d.y)
                    close()
                }
                val rightShadowPath = Path().apply {
                    val a = pt(65.8f, 50.8f)
                    val b = pt(74.0f, 60.4f)
                    val c = pt(74.0f, 71.2f)
                    val d = pt(65.8f, 61.6f)
                    moveTo(a.x, a.y)
                    lineTo(b.x, b.y)
                    lineTo(c.x, c.y)
                    lineTo(d.x, d.y)
                    close()
                }

                val leftPillarBrush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.00f to Color(0xFF9BA3B8),
                        0.48f to Color(0xFF5E6476),
                        1.00f to Color(0xFF3E4352),
                    ),
                    start = pt(34.0f, 33.0f),
                    end = pt(42.2f, 75.0f),
                )
                val rightPillarBrush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.00f to Color(0xFF4A5060),
                        0.52f to Color(0xFF7C8499),
                        1.00f to Color(0xFFCFD5E4),
                    ),
                    start = pt(65.8f, 33.0f),
                    end = pt(74.0f, 75.0f),
                )
                val leftShadowBrush = Brush.linearGradient(
                    0.00f to Color(0xB4040407),
                    1.00f to Color.Transparent,
                    start = pt(38.1f, 41.6f),
                    end = pt(38.1f, 52.4f),
                )
                val rightShadowBrush = Brush.linearGradient(
                    0.00f to Color(0xB4040407),
                    1.00f to Color.Transparent,
                    start = pt(69.9f, 66.4f),
                    end = pt(69.9f, 55.6f),
                )
                val ribbonBrush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.00f to Color.White,
                        0.36f to Color(0xFFF3F5FB),
                        0.74f to Color(0xFFD1D6E6),
                        1.00f to Color(0xFFB2B9CD),
                    ),
                    start = pt(34.0f, 33.0f),
                    end = pt(74.0f, 75.0f),
                )
                val glintStart = pt(42.2f, 33.7f)
                val glintEnd = pt(73.4f, 70.1f)
                val glintBrush = Brush.linearGradient(
                    0.00f to Color(0xCCFFFFFF),
                    1.00f to Color(0x1AFFFFFF),
                    start = glintStart,
                    end = glintEnd,
                )

                onDrawBehind {
                    val t = progress.value.coerceIn(0f, 1f)
                    val fadePhase = ((t - 0.40f) / 0.60f).coerceIn(0f, 1f)
                    val bloomPhase = (t / 0.40f).coerceIn(0f, 1f)

                    // Veil dissolves smoothly into Home without blocking interaction
                    val veilAlpha = (1f - fadePhase) * 0.92f
                    if (veilAlpha > 0.002f) {
                        drawRect(color = ObsidianColors.Canvas.copy(alpha = veilAlpha))
                    }

                    // Breathing scale (0.94 -> 1.00 -> 1.04) and optical platinum luminance
                    val scale = lerp(0.94f, 1.04f, t)
                    val monoAlpha = lerp(0.32f, 1.0f, bloomPhase) * (1f - fadePhase)
                    if (monoAlpha > 0.004f) {
                        withTransform({
                            scale(scaleX = scale, scaleY = scale, pivot = center)
                        }) {
                            drawCircle(
                                brush = haloBrush,
                                radius = haloRadius,
                                center = center,
                                alpha = monoAlpha,
                            )
                            drawPath(leftPillarPath, brush = leftPillarBrush, alpha = monoAlpha)
                            drawPath(rightPillarPath, brush = rightPillarBrush, alpha = monoAlpha)
                            drawPath(leftShadowPath, brush = leftShadowBrush, alpha = monoAlpha)
                            drawPath(rightShadowPath, brush = rightShadowBrush, alpha = monoAlpha)
                            drawPath(ribbonPath, brush = ribbonBrush, alpha = monoAlpha)
                            drawLine(
                                brush = glintBrush,
                                start = glintStart,
                                end = glintEnd,
                                strokeWidth = glintStrokePx,
                                cap = StrokeCap.Round,
                                alpha = monoAlpha,
                            )
                        }
                    }
                }
            },
    )
}

/**
 * NOCT Signature Ultra-Fine Silver Breathing Ring (`1.5.dp`), replacing all stock Android
 * `CircularProgressIndicator` spinners across the app.
 *
 * Strictly zero recompositions per frame: rotation and breathing luminance are read only inside
 * `drawWithCache` -> `onDrawBehind`.
 */
@Composable
fun NoctLoadingRing(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    strokeWidth: Dp = NOCT_LOADING_RING_STROKE,
    color: Color = NOCT_SILVER_RING_COLOR,
    trackColor: Color = color.copy(alpha = 0.12f),
    progress: (() -> Float)? = null,
) {
    val reduceMotion = com.prism.music.ui.theme.LocalUi.current.reduceMotion
    val loadingDesc = tr(R.string.loading)

    val rotationState: State<Float>
    val breatheState: State<Float>
    if (reduceMotion || progress != null) {
        rotationState = remember { mutableFloatStateOf(0f) }
        breatheState = remember { mutableFloatStateOf(0.88f) }
    } else {
        val infinite = rememberInfiniteTransition(label = "noct_loading_ring")
        rotationState = infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = NOCT_LOADING_ROTATE_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "noct_ring_rot",
        )
        breatheState = infinite.animateFloat(
            initialValue = 0.44f,
            targetValue = 0.96f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = NOCT_LOADING_BREATHE_MS, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "noct_ring_breathe",
        )
    }

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = loadingDesc }
            .drawWithCache {
                val strokePx = strokeWidth.toPx().coerceAtLeast(1f)
                val inset = strokePx * 0.5f
                val arcSize = Size(
                    width = (this.size.width - strokePx).coerceAtLeast(1f),
                    height = (this.size.height - strokePx).coerceAtLeast(1f),
                )
                val topLeft = Offset(inset, inset)
                val trackStroke = Stroke(width = strokePx)
                val activeStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                val sweepBrush = Brush.sweepGradient(
                    colorStops = arrayOf(
                        0.00f to color.copy(alpha = 0.00f),
                        0.18f to color.copy(alpha = 0.16f),
                        0.55f to color.copy(alpha = 0.78f),
                        0.78f to color,
                        1.00f to color.copy(alpha = 0.00f),
                    ),
                    center = Offset(this.size.width * 0.5f, this.size.height * 0.5f),
                )
                onDrawBehind {
                    // Subtle recessed obsidian track ring
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = trackStroke,
                    )
                    if (progress != null) {
                        val sweep = (progress().coerceIn(0f, 1f) * 360f).coerceAtLeast(6f)
                        drawArc(
                            color = color,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = activeStroke,
                        )
                    } else {
                        val breathe = breatheState.value
                        rotate(degrees = rotationState.value) {
                            drawArc(
                                brush = sweepBrush,
                                startAngle = 0f,
                                sweepAngle = 290f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                alpha = breathe,
                                style = activeStroke,
                            )
                        }
                    }
                }
            },
    )
}

/**
 * NOCT 3-Bar Sine-Wave Micro-Equalizer for currently-playing tracks in Queue, Playlists, and Library.
 *
 * - Single `Box` + `drawBehind` with zero child layout nodes and zero recompositions per frame
 *   (120fps list-scroll safe).
 * - Smoothly settles into calm low static bars (`NOCT_EQ_PAUSED_HEIGHTS`) when paused.
 */
@Composable
fun NoctMiniEqualizer(
    playing: Boolean,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
) {
    val reduceMotion = com.prism.music.ui.theme.LocalUi.current.reduceMotion
    val hidden = com.prism.music.ui.components.LocalHiddenByPlayer.current()
    val isActive = playing && !reduceMotion && !hidden

    // Smoothly settle bars down on pause instead of snapping abruptly
    val activeFactorState = animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 260f),
        label = "noct_eq_active",
    )

    val phaseState: State<Float> = if (isActive) {
        rememberInfiniteTransition(label = "noct_eq_wave").animateFloat(
            initialValue = 0f,
            targetValue = (PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = NOCT_EQ_CYCLE_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "noct_eq_phase",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    Box(
        modifier = modifier
            .size(width = 14.dp, height = 14.dp)
            .drawBehind {
                val gapPx = 2.dp.toPx()
                val barWidth = ((size.width - gapPx * (NOCT_EQ_BAR_COUNT - 1)) / NOCT_EQ_BAR_COUNT)
                    .coerceAtLeast(1.5.dp.toPx())
                val radius = CornerRadius(barWidth * 0.5f, barWidth * 0.5f)
                val phase = phaseState.value
                val active = activeFactorState.value
                val barAlpha = lerp(0.55f, 1.00f, active)
                val drawColor = color.copy(alpha = color.alpha * barAlpha)

                for (i in 0 until NOCT_EQ_BAR_COUNT) {
                    val hFrac = noctEqualizerBarHeight(i, phase, active)
                    val barHeight = (size.height * hFrac).coerceAtLeast(barWidth)
                    val x = i * (barWidth + gapPx)
                    val y = size.height - barHeight
                    drawRoundRect(
                        color = drawColor,
                        topLeft = Offset(x, y),
                        size = Size(barWidth, barHeight),
                        cornerRadius = radius,
                    )
                }
            },
    )
}

/**
 * NOCT Signature Hairline Linear Progress Bar, replacing stock Material `LinearProgressIndicator`.
 *
 * Reads [progress] strictly inside `drawBehind` (zero recompositions during incremental updates)
 * and renders a sleek obsidian recessed track with a pure-white luminous beam tip.
 */
@Composable
fun NoctLinearProgressBar(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    trackColor: Color = Color.White.copy(alpha = 0.14f),
) {
    Box(
        modifier = modifier
            .drawBehind {
                val p = progress().coerceIn(0f, 1f)
                val barH = size.height.coerceAtLeast(2.dp.toPx())
                val radius = CornerRadius(barH * 0.5f, barH * 0.5f)
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, barH),
                    cornerRadius = radius,
                )
                if (p > 0.002f) {
                    val filledW = (size.width * p).coerceAtLeast(barH)
                    drawRoundRect(
                        color = color,
                        topLeft = Offset.Zero,
                        size = Size(filledW, barH),
                        cornerRadius = radius,
                    )
                    // Subtle luminous tip halo along the leading edge
                    val tipX = filledW.coerceAtMost(size.width)
                    val haloRadius = (barH * 1.9f).coerceAtLeast(5.dp.toPx())
                    drawCircle(
                        color = color.copy(alpha = 0.24f),
                        radius = haloRadius,
                        center = Offset(tipX, barH * 0.5f),
                    )
                }
            },
    )
}

