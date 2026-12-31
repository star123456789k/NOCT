package com.prism.music.ui.player

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.prism.music.ui.theme.obsidian.NoctLoadingRing
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.tr
import com.prism.music.ui.theme.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** NOCT final optical design tokens for the sanctified main player. */
val NOCT_PLAY_PAD_SIZE: Dp = 64.dp
val NOCT_PLAY_PAD_FILL: Color = Color.Transparent // 0% idle transparent — glyphs float directly over obsidian
val NOCT_PLAY_PAD_PRESSED_FILL: Color = Color.White.copy(alpha = 0.10f) // Pressed-only smoked circular halo
val NOCT_PLAY_GLYPH_SIZE: Dp = 31.dp // +19.2% over 26.dp for stronger frameless visual mass
val NOCT_PLAY_GLYPH_SIZE_COMPACT: Dp = 26.dp // +18.2% over 22.dp
val NOCT_TRANSPORT_CORNER_RADIUS: Dp = 2.dp
const val NOCT_PLAY_PAD_PRESS_SCALE: Float = 0.90f
val NOCT_HEADER_ACTION_ICON_SIZE: Dp = 22.dp
val NOCT_GALLERY_ART_EXTRA_DP: Dp = 0.dp // Flush with PLAYER_GUTTER (Title row & Seekbar reference width)
val NOCT_LYRIC_BREATHING_TOP: Dp = 16.dp
const val NOCT_LYRIC_GOLDEN_TOP_RATIO: Float = 0.57f

/**
 * Constructs a closed polygon [Path] whose vertices are bevel-rounded with an exact [cornerRadius]
 * using quadratic curves so NOCT geometric silhouettes stay razor-crisp on every Android API level.
 */
internal fun buildRoundedPolygonPath(points: List<Offset>, cornerRadius: Float): Path {
    val path = Path()
    if (points.size < 3) return path
    val n = points.size
    for (i in 0 until n) {
        val prev = points[(i - 1 + n) % n]
        val curr = points[i]
        val next = points[(i + 1) % n]

        val dxIn = prev.x - curr.x
        val dyIn = prev.y - curr.y
        val lenIn = hypot(dxIn, dyIn).coerceAtLeast(1e-3f)

        val dxOut = next.x - curr.x
        val dyOut = next.y - curr.y
        val lenOut = hypot(dxOut, dyOut).coerceAtLeast(1e-3f)

        val d = minOf(cornerRadius, lenIn * 0.42f, lenOut * 0.42f)
        val startX = curr.x + (dxIn / lenIn) * d
        val startY = curr.y + (dyIn / lenIn) * d
        val endX = curr.x + (dxOut / lenOut) * d
        val endY = curr.y + (dyOut / lenOut) * d

        if (i == 0) path.moveTo(startX, startY) else path.lineTo(startX, startY)
        path.quadraticTo(curr.x, curr.y, endX, endY)
    }
    path.close()
    return path
}

/**
 * NOCT precision geometric Play silhouette (`▶`):
 * Slim architectural triangle with razor-crisp `2.dp` corner radius and optical centering inside the circular pad.
 */
@Composable
fun NoctPlayGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = NOCT_TRANSPORT_CORNER_RADIUS,
) {
    Spacer(
        modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val r = cornerRadius.toPx()
            // Subtle rightward optical balance (+5% width) so the triangle's visual mass centers cleanly in a circle.
            val leftX = w * 0.21f
            val rightX = w * 0.89f
            val topY = h * 0.12f
            val bottomY = h * 0.88f
            val path = buildRoundedPolygonPath(
                points = listOf(
                    Offset(leftX, topY),
                    Offset(rightX, h * 0.50f),
                    Offset(leftX, bottomY),
                ),
                cornerRadius = r,
            )
            onDrawBehind {
                drawPath(path = path, color = tint)
            }
        },
    )
}

/**
 * NOCT precision geometric Pause silhouette (`||`):
 * Two slim, taut vertical architectural pillars with exact `2.dp` corner radius and disciplined negative gap.
 */
@Composable
fun NoctPauseGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = NOCT_TRANSPORT_CORNER_RADIUS,
) {
    Spacer(
        modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val barW = w * 0.24f
            val barH = h * 0.76f
            val gap = w * 0.22f
            val totalW = barW * 2f + gap
            val startX = (w - totalW) * 0.5f
            val topY = (h - barH) * 0.5f
            val cr = CornerRadius(cornerRadius.toPx())
            val barSize = Size(barW, barH)
            val leftTop = Offset(startX, topY)
            val rightTop = Offset(startX + barW + gap, topY)
            onDrawBehind {
                drawRoundRect(color = tint, topLeft = leftTop, size = barSize, cornerRadius = cr)
                drawRoundRect(color = tint, topLeft = rightTop, size = barSize, cornerRadius = cr)
            }
        },
    )
}

/**
 * NOCT symmetrical precision geometric Skip silhouette (`|<` / `>|`):
 * Sharp vertical stop-bar paired with a crisp architectural pointer triangle (`2.dp` bevel corners),
 * horizontally mirrored with exact mathematical symmetry.
 */
@Composable
fun NoctSkipGlyph(
    forward: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = NOCT_TRANSPORT_CORNER_RADIUS,
) {
    Spacer(
        modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val r = cornerRadius.toPx()
            val barW = w * 0.115f
            val barH = h * 0.64f
            val barTop = (h - barH) * 0.5f
            val barCorner = CornerRadius((cornerRadius * 0.75f).toPx())

            val triTop = h * 0.17f
            val triBottom = h * 0.83f
            val triMidY = h * 0.50f
            val gap = w * 0.045f

            val barLeft: Float
            val triPath: Path
            if (forward) {
                barLeft = w * 0.86f - barW
                val tipX = barLeft - gap
                val baseX = w * 0.14f
                triPath = buildRoundedPolygonPath(
                    points = listOf(
                        Offset(baseX, triTop),
                        Offset(tipX, triMidY),
                        Offset(baseX, triBottom),
                    ),
                    cornerRadius = r,
                )
            } else {
                barLeft = w * 0.14f
                val tipX = barLeft + barW + gap
                val baseX = w * 0.86f
                triPath = buildRoundedPolygonPath(
                    points = listOf(
                        Offset(baseX, triTop),
                        Offset(baseX, triBottom),
                        Offset(tipX, triMidY),
                    ),
                    cornerRadius = r,
                )
            }
            val barTopLeft = Offset(barLeft, barTop)
            val barSize = Size(barW, barH)

            onDrawBehind {
                drawPath(path = triPath, color = tint)
                drawRoundRect(color = tint, topLeft = barTopLeft, size = barSize, cornerRadius = barCorner)
            }
        },
    )
}

/**
 * NOCT Frameless Center Transport Anchor:
 * Idle state is 0% transparent with zero border so the enlarged pure-white geometric Play/Pause symbol
 * (`31.dp`, +19.2%) floats directly over the obsidian canvas like a Hi-Fi LED indicator.
 * Touching reveals a subtle pressed-only circular halo (`white @ 0.10f`) with elastic `0.90f` spring scale.
 */
@Composable
fun NoctPlayPausePad(
    isPlaying: Boolean,
    isLoading: Boolean,
    compact: Boolean = false,
    size: Dp = if (compact) 54.dp else NOCT_PLAY_PAD_SIZE,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed) NOCT_PLAY_PAD_PRESS_SCALE else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
        label = "noctPlayPadScale",
    )
    val fill by animateColorAsState(
        targetValue = if (pressed) NOCT_PLAY_PAD_PRESSED_FILL else NOCT_PLAY_PAD_FILL,
        animationSpec = tween(130),
        label = "noctPlayPadFill",
    )
    val label = if (isPlaying) tr(R.string.widget_pause) else tr(R.string.widget_play)
    val glyphSize = if (compact) NOCT_PLAY_GLYPH_SIZE_COMPACT else NOCT_PLAY_GLYPH_SIZE
    val opticalHalo = LocalRtaOpticalHaloEnabled.current

    Box(
        modifier = modifier
            .size(size)
            .testTag("noct_play_pause_pad")
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .noctOpticalControlHalo(enabled = opticalHalo)
            .clip(CircleShape)
            .background(fill, CircleShape)
            .semantics {
                contentDescription = label
                role = Role.Button
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = !isLoading,
                onClickLabel = label,
            ) {
                haptics.playPauseToggle()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (isLoading) {
            NoctLoadingRing(
                color = Color.White.copy(alpha = 0.90f),
                modifier = Modifier.size(glyphSize),
            )
        } else {
            Crossfade(
                targetState = isPlaying,
                animationSpec = tween(150),
                label = "noctPlayPauseGlyph",
            ) { playing ->
                if (playing) {
                    NoctPauseGlyph(
                        tint = Color.White,
                        modifier = Modifier.size(glyphSize),
                    )
                } else {
                    NoctPlayGlyph(
                        tint = Color.White,
                        modifier = Modifier.size(glyphSize),
                    )
                }
            }
        }
    }
}

/**
 * Bare frameless NOCT geometric Previous / Next button:
 * Supports regular tap, optional long-press previous-song restart, and hold-to-seek repeat.
 */
@Composable
fun NoctSkipButton(
    forward: Boolean,
    enabled: Boolean,
    compact: Boolean = false,
    holdSeek: (() -> Unit)? = null,
    onLongPressPrevious: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val viewConfig = LocalViewConfiguration.current
    var pressed by remember { mutableStateOf(false) }
    val scaleState = animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "noctSkipScale",
    )
    val inkAlpha by animateFloatAsState(
        targetValue = when {
            !enabled -> 0.30f
            pressed -> 1.00f
            else -> 0.88f
        },
        animationSpec = tween(120),
        label = "noctSkipAlpha",
    )
    val clickNow by rememberUpdatedState(onClick)
    val holdNow by rememberUpdatedState(holdSeek)
    val prevSongNow by rememberUpdatedState(onLongPressPrevious)
    val enabledNow by rememberUpdatedState(enabled)

    val label = if (forward) tr(R.string.widget_next) else tr(R.string.widget_previous)
    val touchSize = if (compact) 48.dp else 56.dp
    val glyphSize = if (compact) 23.dp else 27.dp
    val opticalHalo = LocalRtaOpticalHaloEnabled.current

    Box(
        modifier = modifier
            .size(touchSize)
            .testTag(if (forward) "noct_next_button" else "noct_previous_button")
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .noctOpticalControlHalo(enabled = opticalHalo)
            .semantics {
                contentDescription = label
                role = Role.Button
                onClick(label = label) {
                    if (enabledNow) {
                        haptics.tick()
                        clickNow()
                        true
                    } else false
                }
            }
            .pointerInput(forward, holdSeek != null, onLongPressPrevious != null) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    if (!enabledNow) {
                        waitForUpOrCancellation()
                        return@awaitEachGesture
                    }
                    pressed = true
                    var held = false
                    val holdJob = scope.launch {
                        delay(viewConfig.longPressTimeoutMillis)
                        val seekFn = holdNow
                        val prevSongFn = prevSongNow
                        if (seekFn != null) {
                            held = true
                            while (true) {
                                haptics.tick()
                                seekFn()
                                delay(280L)
                            }
                        } else if (!forward && prevSongFn != null) {
                            held = true
                            haptics.tick()
                            prevSongFn()
                        }
                    }
                    val up = waitForUpOrCancellation()
                    holdJob.cancel()
                    pressed = false
                    if (up != null && !held && enabledNow) {
                        haptics.tick()
                        clickNow()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        NoctSkipGlyph(
            forward = forward,
            tint = Color.White.copy(alpha = inkAlpha),
            modifier = Modifier.size(glyphSize),
        )
    }
}

/**
 * Restrained bare monochrome `1.8.dp` line icon for the main player title/artist row (`♡` Like & `⋯` Options).
 * Strictly frameless (no pill/circle container chrome) with a full `48.dp` accessible touch target
 * and a whisper-quiet pure-white halo when active.
 */
@Composable
fun NoctHeaderActionGlyph(
    icon: ImageVector,
    description: String,
    active: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
        label = "noctHeaderActionScale",
    )
    val inkAlpha by animateFloatAsState(
        targetValue = when {
            active -> 1.00f
            pressed -> 0.92f
            else -> 0.66f
        },
        animationSpec = tween(160),
        label = "noctHeaderActionAlpha",
    )
    val activeHaloAlpha = animateFloatAsState(
        targetValue = if (active) 0.16f else 0f,
        animationSpec = tween(220),
        label = "noctHeaderActionHalo",
    )

    Box(
        modifier = modifier
            .size(48.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .drawWithCache {
                val haloRadius = 18.dp.toPx()
                val boxCenter = Offset(size.width * 0.5f, size.height * 0.5f)
                val haloBrush = Brush.radialGradient(
                    0.0f to Color.White,
                    1.0f to Color.Transparent,
                    center = boxCenter,
                    radius = haloRadius,
                )
                onDrawBehind {
                    val alpha = activeHaloAlpha.value
                    if (alpha > 0.005f) {
                        drawCircle(
                            brush = haloBrush,
                            radius = haloRadius,
                            center = boxCenter,
                            alpha = alpha,
                        )
                    }
                }
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClickLabel = description,
            ) {
                haptics.click()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(icon, animationSpec = tween(160), label = "noctHeaderGlyph") { vec ->
            Icon(
                imageVector = vec,
                contentDescription = description,
                tint = Color.White.copy(alpha = inkAlpha),
                modifier = Modifier.size(NOCT_HEADER_ACTION_ICON_SIZE),
            )
        }
    }
}
