package com.prism.music.ui.theme.obsidian

import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Surface hierarchy tiers for [ObsidianSurface].
 */
enum class ObsidianSurfaceLevel {
    /** Level 0: OLED-safe canvas ground (#09090B). */
    Level0,
    /** Level 1: Static container/group card (#141417) with Level 1 top-only specular stroke. */
    Level1,
    /** Level 2: Clickable control/chip/search container (#1E1E24) with Level 2 specular stroke. */
    Level2,
    /** Level 2 vertical micro-gradient (#23232A -> #1B1B20) with Level 2 specular stroke. */
    Level2Gradient,
    /** Level 3: Pressed, hovered, or elevated popover (#282830). */
    Level3,
    /** Anodized Smoked Obsidian non-blur glass for fast scrolling & floating bars. */
    SmokedGlass,
    /** Floating optical glass bar/sheet specular treatment. */
    FloatingGlass,
    /** High-Contrast Anchor (#FFFFFF fill + #000000 ink). */
    HighContrastAnchor,
}

/**
 * Top-Only Specular vertical gradient stroke profiles (0.75dp).
 * Strictly avoids uniform 1dp gray borders across all four sides.
 */
enum class ObsidianStrokeTier {
    None,
    /** Level 1 static card: Top white@0.09 -> Mid(35%) white@0.02 -> Bottom 0.00. */
    Level1,
    /** Level 2 button/chip: Top white@0.16 -> Mid(45%) white@0.03 -> Bottom 0.00. */
    Level2,
    /** Anodized Smoked Obsidian: Top white@0.18 -> Bottom white@0.02. */
    SmokedGlass,
    /** Floating glass bar/sheet: Top white@0.22 -> Mid(30%) white@0.05 -> Bottom white@0.02. */
    FloatingGlass,
    /** Modal bottom sheet top-shoulder glow only: Top 0..12% gleams, vertical sides fade to 0.00f. */
    SheetTopGlow,
    ;

    companion object {
        val LEVEL_1: ObsidianStrokeTier = Level1
        val LEVEL_2: ObsidianStrokeTier = Level2
        val SMOKED_GLASS: ObsidianStrokeTier = SmokedGlass
        val FLOATING_GLASS: ObsidianStrokeTier = FloatingGlass
        val SHEET_TOP_GLOW: ObsidianStrokeTier = SheetTopGlow
    }
}

private val SpecularStrokeWidthDp = 0.75.dp

/** NOCT 3/5 Smoked Optical Glass elliptical catchlight & 3D gallery lighting tokens. */
const val OBSIDIAN_CATCHLIGHT_PEAK_ALPHA: Float = 0.28f
const val OBSIDIAN_CATCHLIGHT_CORNER_ALPHA: Float = 0.04f
const val OBSIDIAN_SHEET_TOP_GLOW_HEIGHT_RATIO: Float = 0.12f

val OBSIDIAN_GALLERY_RIM_STROKE_WIDTH: Dp = 0.5.dp
const val OBSIDIAN_GALLERY_RIM_TOP_ALPHA: Float = 0.11f
const val OBSIDIAN_GALLERY_PINLIGHT_TOP_ALPHA: Float = 0.12f
const val OBSIDIAN_GALLERY_RIM_SILHOUETTE_ALPHA: Float = 0.035f
const val OBSIDIAN_GALLERY_SHADOW_ALPHA: Float = 0.65f
val OBSIDIAN_GALLERY_SHADOW_BLUR: Dp = 36.dp
val OBSIDIAN_GALLERY_SHADOW_OFFSET_Y: Dp = 16.dp
val OBSIDIAN_MARQUEE_EDGE_FADE_WIDTH: Dp = 16.dp

/**
 * Builds an anisotropic elliptical [ShaderBrush] centered at `(width * 0.5, 0)` (top-center)
 * using a cached [RadialGradient] + local scale/translate [Matrix] for 120fps single-pass strokes.
 */
private fun ellipticalCatchlightBrush(
    width: Float,
    height: Float,
    rxFraction: Float,
    ryPx: Float,
    colorStops: Array<Pair<Float, Color>>,
): Brush {
    if (width <= 0f || height <= 0f) return SolidColor(Color.Transparent)
    val rx = (width * rxFraction).coerceAtLeast(1f)
    val ry = ryPx.coerceAtLeast(1f)
    val colors = IntArray(colorStops.size) { colorStops[it].second.toArgb() }
    val positions = FloatArray(colorStops.size) { colorStops[it].first }
    val gradient = RadialGradient(
        0f,
        0f,
        1f,
        colors,
        positions,
        Shader.TileMode.CLAMP,
    )
    val matrix = Matrix().apply {
        setScale(rx, ry)
        postTranslate(width * 0.5f, 0f)
    }
    gradient.setLocalMatrix(matrix)
    return ShaderBrush(gradient)
}

/**
 * Pure normalized intensity model for the NOCT 3/5 elliptical catchlight stroke at normalized outline coordinates
 * `(uX ∈ [0, 1], uY ∈ [0, 1])` — used both for optical verification and unit testing.
 */
internal fun ellipticalCatchlightAlphaAt(
    tier: ObsidianStrokeTier,
    uX: Float,
    uY: Float,
): Float {
    val cx = 0.5f
    return when (tier) {
        ObsidianStrokeTier.None -> 0f
        ObsidianStrokeTier.FloatingGlass, ObsidianStrokeTier.SmokedGlass -> {
            val d = kotlin.math.hypot((uX - cx) / 0.54f, uY / 0.88f).coerceIn(0f, 1f)
            when {
                d <= 0.42f -> androidx.compose.ui.util.lerp(OBSIDIAN_CATCHLIGHT_PEAK_ALPHA, 0.16f, d / 0.42f)
                d <= 0.86f -> androidx.compose.ui.util.lerp(0.16f, OBSIDIAN_CATCHLIGHT_CORNER_ALPHA, (d - 0.42f) / 0.44f)
                else -> androidx.compose.ui.util.lerp(OBSIDIAN_CATCHLIGHT_CORNER_ALPHA, 0.015f, (d - 0.86f) / 0.14f)
            }
        }
        ObsidianStrokeTier.SheetTopGlow -> {
            val d = kotlin.math.hypot((uX - cx) / 0.54f, uY / OBSIDIAN_SHEET_TOP_GLOW_HEIGHT_RATIO).coerceIn(0f, 1f)
            when {
                d <= 0.42f -> androidx.compose.ui.util.lerp(OBSIDIAN_CATCHLIGHT_PEAK_ALPHA, 0.16f, d / 0.42f)
                d <= 0.80f -> androidx.compose.ui.util.lerp(0.16f, OBSIDIAN_CATCHLIGHT_CORNER_ALPHA, (d - 0.42f) / 0.38f)
                d <= 0.94f -> androidx.compose.ui.util.lerp(OBSIDIAN_CATCHLIGHT_CORNER_ALPHA, 0.01f, (d - 0.80f) / 0.14f)
                else -> androidx.compose.ui.util.lerp(0.01f, 0f, (d - 0.94f) / 0.06f)
            }
        }
        ObsidianStrokeTier.Level2 -> {
            val d = kotlin.math.hypot((uX - cx) / 0.56f, uY / 0.65f).coerceIn(0f, 1f)
            when {
                d <= 0.50f -> androidx.compose.ui.util.lerp(0.18f, 0.08f, d / 0.50f)
                d <= 0.88f -> androidx.compose.ui.util.lerp(0.08f, 0.03f, (d - 0.50f) / 0.38f)
                else -> androidx.compose.ui.util.lerp(0.03f, 0f, (d - 0.88f) / 0.12f)
            }
        }
        ObsidianStrokeTier.Level1 -> {
            val d = kotlin.math.hypot((uX - cx) / 0.56f, uY / 0.45f).coerceIn(0f, 1f)
            when {
                d <= 0.55f -> androidx.compose.ui.util.lerp(0.11f, 0.04f, d / 0.55f)
                else -> androidx.compose.ui.util.lerp(0.04f, 0f, (d - 0.55f) / 0.45f)
            }
        }
    }
}

/** Ultra-fine dark inner border applied only to pure-white / high-luminance artwork (`L > 0.80f`). */
const val OBSIDIAN_HIGH_LUM_INNER_BORDER_ALPHA: Float = 0.08f
val OBSIDIAN_HIGH_LUM_INNER_BORDER_WIDTH: Dp = 0.5.dp

/**
 * Physical pixel snapping for `0.75.dp` elliptical catchlight strokes so hairline edges stay
 * razor-uniform across every Android DPI bucket (`max(1.5f, rawPx).roundToInt().toFloat()`).
 */
fun snapObsidianStrokePx(rawPx: Float): Float =
    kotlin.math.max(1.5f, rawPx).roundToInt().toFloat()

/**
 * Cached `0.75.dp` Top-Centered Elliptical Catchlight stroke rendered inside [Modifier.drawWithCache].
 *
 * - Floating dock, mini player, and smoked glass (`FloatingGlass` / `SmokedGlass`) catch ceiling light
 *   brightest at top-center (`white @ 0.28f`) and taper horizontally toward the corners (`white @ 0.04f`).
 * - Bottom sheets (`SheetTopGlow`) focus the elliptical catchlight exclusively onto the top `0..12%`
 *   curved shoulder and extinguish cleanly to `0.00f` along both vertical walls.
 */
fun Modifier.obsidianSpecularStroke(
    shape: Shape,
    tier: ObsidianStrokeTier,
    strokeWidth: Dp = SpecularStrokeWidthDp,
): Modifier {
    if (tier == ObsidianStrokeTier.None) return this
    return drawWithCache {
        val widthPx = snapObsidianStrokePx(strokeWidth.toPx())
        val halfStroke = widthPx * 0.5f
        val insetSize = Size(
            width = (size.width - widthPx).coerceAtLeast(0f),
            height = (size.height - widthPx).coerceAtLeast(0f),
        )
        val brush = when (tier) {
            ObsidianStrokeTier.Level1 -> ellipticalCatchlightBrush(
                width = insetSize.width,
                height = insetSize.height,
                rxFraction = 0.56f,
                ryPx = insetSize.height * 0.45f,
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = 0.11f),
                    0.55f to Color.White.copy(alpha = 0.04f),
                    1.00f to Color.Transparent,
                ),
            )
            ObsidianStrokeTier.Level2 -> ellipticalCatchlightBrush(
                width = insetSize.width,
                height = insetSize.height,
                rxFraction = 0.56f,
                ryPx = insetSize.height * 0.65f,
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = 0.18f),
                    0.50f to Color.White.copy(alpha = 0.08f),
                    0.88f to Color.White.copy(alpha = 0.03f),
                    1.00f to Color.Transparent,
                ),
            )
            ObsidianStrokeTier.SmokedGlass -> ellipticalCatchlightBrush(
                width = insetSize.width,
                height = insetSize.height,
                rxFraction = 0.54f,
                ryPx = insetSize.height * 0.90f,
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = OBSIDIAN_CATCHLIGHT_PEAK_ALPHA),
                    0.44f to Color.White.copy(alpha = 0.15f),
                    0.86f to Color.White.copy(alpha = OBSIDIAN_CATCHLIGHT_CORNER_ALPHA),
                    1.00f to Color.White.copy(alpha = 0.015f),
                ),
            )
            ObsidianStrokeTier.FloatingGlass -> ellipticalCatchlightBrush(
                width = insetSize.width,
                height = insetSize.height,
                rxFraction = 0.54f,
                ryPx = insetSize.height * 0.88f,
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = OBSIDIAN_CATCHLIGHT_PEAK_ALPHA),
                    0.42f to Color.White.copy(alpha = 0.16f),
                    0.85f to Color.White.copy(alpha = OBSIDIAN_CATCHLIGHT_CORNER_ALPHA),
                    1.00f to Color.White.copy(alpha = 0.015f),
                ),
            )
            ObsidianStrokeTier.SheetTopGlow -> ellipticalCatchlightBrush(
                width = insetSize.width,
                height = insetSize.height,
                rxFraction = 0.54f,
                ryPx = insetSize.height * OBSIDIAN_SHEET_TOP_GLOW_HEIGHT_RATIO,
                colorStops = arrayOf(
                    0.00f to Color.White.copy(alpha = OBSIDIAN_CATCHLIGHT_PEAK_ALPHA),
                    0.42f to Color.White.copy(alpha = 0.16f),
                    0.80f to Color.White.copy(alpha = OBSIDIAN_CATCHLIGHT_CORNER_ALPHA),
                    0.94f to Color.White.copy(alpha = 0.01f),
                    1.00f to Color.Transparent,
                ),
            )
            ObsidianStrokeTier.None -> SolidColor(Color.Transparent)
        }
        val outline = shape.createOutline(insetSize, layoutDirection, this)
        val stroke = Stroke(width = widthPx)
        onDrawWithContent {
            drawContent()
            if (insetSize.width > 0f && insetSize.height > 0f) {
                drawContext.canvas.save()
                drawContext.canvas.translate(halfStroke, halfStroke)
                drawOutline(outline = outline, brush = brush, style = stroke)
                drawContext.canvas.restore()
            }
        }
    }
}

/**
 * NOCT 3/5 Gallery Pin-Spotlight Top Rim (`0.5.dp`) cached inside [Modifier.drawWithCache]:
 * - Standard/dark covers: catches an ultra-fine overhead pin-light reflection (`white @ 0.12f -> 0.00f`)
 *   + whisper-quiet protective silhouette (`<= 0.05f`, default `0.04f`) around side/bottom edges.
 * - High-luminance pure-white covers ([isHighLuminanceArtwork] == true, `L > 0.80f`): preserves 100%
 *   original pixels with zero dimming, disables the white pin-light wash, and draws only an ultra-fine
 *   `0.5.dp` `#000000 @ 0.08f` inner border for crisp edge separation.
 */
fun Modifier.obsidianArtworkTopRim(
    shape: Shape,
    strokeWidth: Dp = OBSIDIAN_GALLERY_RIM_STROKE_WIDTH,
    topPeakAlpha: Float = OBSIDIAN_GALLERY_RIM_TOP_ALPHA,
    silhouetteAlpha: Float = OBSIDIAN_GALLERY_RIM_SILHOUETTE_ALPHA,
    isHighLuminanceArtwork: Boolean = false,
): Modifier = drawWithCache {
    val effectiveStrokeDp = if (isHighLuminanceArtwork) OBSIDIAN_HIGH_LUM_INNER_BORDER_WIDTH else strokeWidth
    val widthPx = effectiveStrokeDp.toPx()
    val halfStroke = widthPx * 0.5f
    val insetSize = Size(
        width = (size.width - widthPx).coerceAtLeast(0f),
        height = (size.height - widthPx).coerceAtLeast(0f),
    )
    val safeSilhouette = silhouetteAlpha.coerceIn(0f, 0.05f)
    val rimBrush = if (isHighLuminanceArtwork) {
        SolidColor(Color.Black.copy(alpha = OBSIDIAN_HIGH_LUM_INNER_BORDER_ALPHA))
    } else {
        ellipticalCatchlightBrush(
            width = insetSize.width,
            height = insetSize.height,
            rxFraction = 0.56f,
            ryPx = maxOf(insetSize.height * 0.14f, 20.dp.toPx()),
            colorStops = arrayOf(
                0.00f to Color.White.copy(alpha = topPeakAlpha),
                0.40f to Color.White.copy(alpha = (topPeakAlpha * 0.52f).coerceAtLeast(safeSilhouette)),
                0.84f to Color.White.copy(alpha = safeSilhouette),
                1.00f to Color.White.copy(alpha = safeSilhouette),
            ),
        )
    }
    val pinHeightPx = 1.5.dp.toPx()
    val pinWashPeak = (topPeakAlpha * 0.36f).coerceIn(0f, 0.05f)
    val pinBrush = if (isHighLuminanceArtwork) {
        null
    } else {
        ellipticalCatchlightBrush(
            width = size.width,
            height = size.height,
            rxFraction = 0.42f,
            ryPx = pinHeightPx,
            colorStops = arrayOf(
                0.00f to Color.White.copy(alpha = pinWashPeak),
                0.55f to Color.White.copy(alpha = pinWashPeak * 0.35f),
                1.00f to Color.Transparent,
            ),
        )
    }
    val outerOutline = shape.createOutline(size, layoutDirection, this)
    val outerClipPath = if (pinBrush != null) {
        Path().apply {
            when (outerOutline) {
                is Outline.Rounded -> addRoundRect(outerOutline.roundRect)
                is Outline.Rectangle -> addRect(outerOutline.rect)
                is Outline.Generic -> addPath(outerOutline.path)
            }
        }
    } else {
        null
    }
    val outline = shape.createOutline(insetSize, layoutDirection, this)
    val stroke = Stroke(width = widthPx)
    onDrawWithContent {
        drawContent()
        if (insetSize.width > 0f && insetSize.height > 0f) {
            if (pinBrush != null && outerClipPath != null) {
                clipPath(outerClipPath) {
                    drawRect(
                        brush = pinBrush,
                        topLeft = Offset.Zero,
                        size = Size(size.width, pinHeightPx),
                    )
                }
            }
            drawContext.canvas.save()
            drawContext.canvas.translate(halfStroke, halfStroke)
            drawOutline(outline = outline, brush = rimBrush, style = stroke)
            drawContext.canvas.restore()
        }
    }
}

/**
 * Full-bleed `heroMode` top-edge `0.5.dp` Gallery Pin-Spotlight Rim (`white @ 0.12f -> 0.00f`,
 * horizontally centered) rendered strictly in Draw phase with zero clip attenuation.
 * When [isHighLuminanceArtwork] is true (`L > 0.80f`), the white pin-light is disabled and only
 * an ultra-fine `0.5.dp` `#000000 @ 0.08f` top hairline is drawn.
 */
fun Modifier.obsidianHeroTopPinRim(
    strokeWidth: Dp = OBSIDIAN_GALLERY_RIM_STROKE_WIDTH,
    isHighLuminanceArtwork: Boolean = false,
    alphaProvider: () -> Float = { 1f },
): Modifier = drawWithCache {
    val widthPx = (if (isHighLuminanceArtwork) OBSIDIAN_HIGH_LUM_INNER_BORDER_WIDTH else strokeWidth).toPx()
    val pinHeightPx = 2.5.dp.toPx()
    val pinWashBrush = if (isHighLuminanceArtwork) {
        null
    } else {
        ellipticalCatchlightBrush(
            width = size.width,
            height = size.height,
            rxFraction = 0.44f,
            ryPx = pinHeightPx,
            colorStops = arrayOf(
                0.00f to Color.White.copy(alpha = OBSIDIAN_GALLERY_PINLIGHT_TOP_ALPHA),
                0.55f to Color.White.copy(alpha = OBSIDIAN_GALLERY_PINLIGHT_TOP_ALPHA * 0.35f),
                1.00f to Color.Transparent,
            ),
        )
    }
    val topLineBrush = if (isHighLuminanceArtwork) {
        SolidColor(Color.Black.copy(alpha = OBSIDIAN_HIGH_LUM_INNER_BORDER_ALPHA))
    } else {
        Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.20f to Color.White.copy(alpha = 0.04f),
            0.50f to Color.White.copy(alpha = OBSIDIAN_GALLERY_PINLIGHT_TOP_ALPHA),
            0.80f to Color.White.copy(alpha = 0.04f),
            1.00f to Color.Transparent,
            startX = 0f,
            endX = size.width,
        )
    }
    onDrawWithContent {
        drawContent()
        val a = alphaProvider().coerceIn(0f, 1f)
        if (a > 0.005f && size.width > 1f) {
            if (pinWashBrush != null) {
                drawRect(
                    brush = pinWashBrush,
                    topLeft = Offset.Zero,
                    size = Size(size.width, pinHeightPx),
                    alpha = a,
                )
            }
            drawLine(
                brush = topLineBrush,
                start = Offset(0f, widthPx * 0.5f),
                end = Offset(size.width, widthPx * 0.5f),
                strokeWidth = widthPx,
                alpha = a,
            )
        }
    }
}

/**
 * Lightweight multi-ring soft drop shadow drawn outside the container without [BlurMaskFilter]
 * or Material 3 tonal elevation side-effects.
 *
 * Avoids native Skia/Vulkan alpha-mask blur cache churn on high-density displays (especially during
 * scrolling or animated play/pause weight transitions) while preserving a deep obsidian shadow.
 */
fun Modifier.obsidianDropShadow(
    shape: Shape,
    color: Color = Color(0xFF000000).copy(alpha = 0.65f),
    blurRadius: Dp = 24.dp,
    offsetY: Dp = 8.dp,
    intensityProvider: () -> Float = { 1f },
): Modifier = drawWithCache {
    val blurPx = blurRadius.toPx().coerceIn(2f, 48f)
    val dyPx = offsetY.toPx()
    val baseAlpha = color.alpha.coerceIn(0f, 1f)
    val outline = shape.createOutline(size, layoutDirection, this)
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
        this.color = color.toArgb()
    }
    val cachedAndroidPath = when (outline) {
        is Outline.Rounded -> {
            val rr = outline.roundRect
            val uniform = rr.topLeftCornerRadius == rr.topRightCornerRadius &&
                rr.topLeftCornerRadius == rr.bottomLeftCornerRadius &&
                rr.topLeftCornerRadius == rr.bottomRightCornerRadius
            if (uniform) null else android.graphics.Path().apply {
                addRoundRect(
                    rr.left, rr.top, rr.right, rr.bottom,
                    floatArrayOf(
                        rr.topLeftCornerRadius.x, rr.topLeftCornerRadius.y,
                        rr.topRightCornerRadius.x, rr.topRightCornerRadius.y,
                        rr.bottomRightCornerRadius.x, rr.bottomRightCornerRadius.y,
                        rr.bottomLeftCornerRadius.x, rr.bottomLeftCornerRadius.y,
                    ),
                    android.graphics.Path.Direction.CW,
                )
            }
        }
        else -> null
    }
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val ringExpands = floatArrayOf(blurPx * 0.45f, blurPx * 0.22f, blurPx * 0.06f)
    val ringWeights = floatArrayOf(0.14f, 0.24f, 0.34f)
    val ringDyScale = floatArrayOf(1.15f, 0.85f, 0.55f)
    onDrawBehind {
        val intensity = intensityProvider().coerceIn(0f, 1f)
        if (intensity <= 0.005f) return@onDrawBehind
        val scaledBaseAlpha = baseAlpha * (0.48f + 0.52f * intensity)
        val spreadScale = 0.90f + 0.10f * intensity
        val dynamicDy = dyPx * (0.55f + 0.45f * intensity)
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            for (i in 0..2) {
                val ringAlpha = (scaledBaseAlpha * ringWeights[i] * 255f).toInt().coerceIn(0, 255)
                if (ringAlpha <= 0) continue
                val pad = ringExpands[i] * spreadScale
                paint.alpha = ringAlpha
                native.save()
                native.translate(0f, dynamicDy * ringDyScale[i])
                if (spreadScale < 0.999f) {
                    native.scale(spreadScale, spreadScale, cx, cy)
                }
                when (outline) {
                    is Outline.Rectangle -> native.drawRect(
                        outline.rect.left - pad,
                        outline.rect.top - pad * 0.45f,
                        outline.rect.right + pad,
                        outline.rect.bottom + pad,
                        paint,
                    )
                    is Outline.Rounded -> {
                        val rr = outline.roundRect
                        if (cachedAndroidPath == null) {
                            val r = (rr.topLeftCornerRadius.x + pad * 0.65f).coerceAtLeast(0f)
                            native.drawRoundRect(
                                rr.left - pad,
                                rr.top - pad * 0.45f,
                                rr.right + pad,
                                rr.bottom + pad,
                                r,
                                r,
                                paint,
                            )
                        } else {
                            val sx = if (size.width > 1f) (size.width + pad * 2f) / size.width else 1f
                            val sy = if (size.height > 1f) (size.height + pad * 1.45f) / size.height else 1f
                            native.scale(sx, sy, cx, cy)
                            native.drawPath(cachedAndroidPath, paint)
                        }
                    }
                    is Outline.Generic -> {
                        native.drawRect(-pad, -pad * 0.45f, size.width + pad, size.height + pad, paint)
                    }
                }
                native.restore()
            }
        }
    }
}

/**
 * Anodized Smoked Obsidian recipe for non-blur, 120fps fast-scroll glass chrome:
 * - Vertical fill: Top `#1E1E24 @ 0.94f` -> Bottom `#111115 @ 0.96f`
 * - Specular stroke: `0.75.dp` Top `white @ 0.18f` -> Bottom `white @ 0.02f`
 * - Drop shadow: `#000000 @ 0.65f`, blur `24.dp`, offsetY `8.dp`
 */
fun Modifier.anodizedSmokedObsidian(
    shape: Shape,
    withShadow: Boolean = true,
    floatingStroke: Boolean = false,
    strokeTier: ObsidianStrokeTier? = null,
): Modifier {
    val shadowMod = if (withShadow) {
        Modifier.obsidianDropShadow(
            shape = shape,
            color = Color(0xFF000000).copy(alpha = 0.65f),
            blurRadius = 24.dp,
            offsetY = 8.dp,
        )
    } else {
        Modifier
    }
    return this
        .then(shadowMod)
        .clip(shape)
        .drawWithCache {
            val fillBrush = Brush.verticalGradient(
                0.0f to Color(0xFF1E1E24).copy(alpha = 0.94f),
                1.0f to Color(0xFF111115).copy(alpha = 0.96f),
                startY = 0f,
                endY = size.height,
            )
            onDrawBehind {
                drawRect(brush = fillBrush)
            }
        }
        .obsidianSpecularStroke(
            shape = shape,
            tier = strokeTier ?: if (floatingStroke) ObsidianStrokeTier.FloatingGlass else ObsidianStrokeTier.SmokedGlass,
        )
}

/**
 * Pure non-M3 container surface built directly on [Box] with cached OLED-safe fills and
 * Top-Only Specular vertical gradient strokes (zero Material 3 `tonalElevation`).
 */
@Composable
fun ObsidianSurface(
    modifier: Modifier = Modifier,
    level: ObsidianSurfaceLevel = ObsidianSurfaceLevel.Level1,
    shape: Shape = ObsidianTheme.shapes.card,
    strokeTier: ObsidianStrokeTier? = null,
    withShadow: Boolean = level == ObsidianSurfaceLevel.SmokedGlass || level == ObsidianSurfaceLevel.FloatingGlass,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = ObsidianTheme.colors
    val pressed by interactionSource.collectIsPressedAsState()
    val effectiveLevel = if (onClick != null && enabled && pressed && (level == ObsidianSurfaceLevel.Level2 || level == ObsidianSurfaceLevel.Level2Gradient)) {
        ObsidianSurfaceLevel.Level3
    } else {
        level
    }

    val resolvedStroke = strokeTier ?: when (effectiveLevel) {
        ObsidianSurfaceLevel.Level0, ObsidianSurfaceLevel.HighContrastAnchor -> ObsidianStrokeTier.None
        ObsidianSurfaceLevel.Level1 -> ObsidianStrokeTier.Level1
        ObsidianSurfaceLevel.Level2, ObsidianSurfaceLevel.Level2Gradient, ObsidianSurfaceLevel.Level3 -> ObsidianStrokeTier.Level2
        ObsidianSurfaceLevel.SmokedGlass -> ObsidianStrokeTier.SmokedGlass
        ObsidianSurfaceLevel.FloatingGlass -> ObsidianStrokeTier.FloatingGlass
    }

    val contentColor = if (effectiveLevel == ObsidianSurfaceLevel.HighContrastAnchor) {
        colors.anchorContent
    } else {
        colors.textPrimary
    }

    val surfaceModifier = when (effectiveLevel) {
        ObsidianSurfaceLevel.SmokedGlass -> modifier.anodizedSmokedObsidian(
            shape = shape,
            withShadow = withShadow,
            floatingStroke = false,
        )
        ObsidianSurfaceLevel.FloatingGlass -> modifier.anodizedSmokedObsidian(
            shape = shape,
            withShadow = withShadow,
            floatingStroke = true,
        )
        ObsidianSurfaceLevel.Level2Gradient -> {
            val top = colors.surface2Top
            val bottom = colors.surface2Bottom
            modifier
                .then(if (withShadow) Modifier.obsidianDropShadow(shape) else Modifier)
                .clip(shape)
                .drawWithCache {
                    val brush = Brush.verticalGradient(
                        0.0f to top,
                        1.0f to bottom,
                        startY = 0f,
                        endY = size.height,
                    )
                    onDrawBehind { drawRect(brush) }
                }
                .obsidianSpecularStroke(shape, resolvedStroke)
        }
        else -> {
            val fill = when (effectiveLevel) {
                ObsidianSurfaceLevel.Level0 -> colors.canvas
                ObsidianSurfaceLevel.Level1 -> colors.surface1
                ObsidianSurfaceLevel.Level2 -> colors.surface2
                ObsidianSurfaceLevel.Level3 -> colors.surface3
                ObsidianSurfaceLevel.HighContrastAnchor -> colors.anchorFill
                ObsidianSurfaceLevel.Level2Gradient,
                ObsidianSurfaceLevel.SmokedGlass,
                ObsidianSurfaceLevel.FloatingGlass -> colors.surface1
            }
            modifier
                .then(if (withShadow) Modifier.obsidianDropShadow(shape) else Modifier)
                .clip(shape)
                .background(fill)
                .obsidianSpecularStroke(shape, resolvedStroke)
        }
    }

    val interactiveModifier = if (onClick != null) {
        surfaceModifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        surfaceModifier
    }

    Box(
        modifier = interactiveModifier,
        contentAlignment = contentAlignment,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

/**
 * Custom pill/chip/CTA button built without M3 `FilterChip` or `Button`.
 *
 * - Default unselected: Level 2 subtle vertical gradient (`#23232A` -> `#1B1B20`) + Level 2 Top-Only specular stroke.
 * - Pressed: Level 3 (`#282830`).
 * - Selected (`useHighContrastAnchor = true`): High-Contrast Anchor (`#FFFFFF` fill + `#000000` ink).
 */
@Composable
fun ObsidianPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    useHighContrastAnchor: Boolean = true,
    enabled: Boolean = true,
    minHeight: Dp = 48.dp,
    shape: RoundedCornerShape = ObsidianTheme.shapes.pill,
    labelStyle: TextStyle? = null,
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = ObsidianTheme.colors
    val typography = ObsidianTheme.typography
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val level = when {
        selected && useHighContrastAnchor -> ObsidianSurfaceLevel.HighContrastAnchor
        pressed && enabled -> ObsidianSurfaceLevel.Level3
        selected -> ObsidianSurfaceLevel.Level3
        else -> ObsidianSurfaceLevel.Level2Gradient
    }
    val textColor = when {
        !enabled -> colors.textTertiary
        selected && useHighContrastAnchor -> colors.anchorContent
        selected -> colors.textPrimary
        else -> colors.textSecondary
    }

    ObsidianSurface(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = minHeight)
            .semantics {
                role = Role.Button
                this.selected = selected
            },
        level = level,
        shape = shape,
        strokeTier = if (selected && useHighContrastAnchor) ObsidianStrokeTier.None else ObsidianStrokeTier.Level2,
        withShadow = false,
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompositionLocalProvider(LocalContentColor provides textColor) {
                leading?.invoke(this)
                BasicText(
                    text = label,
                    style = (labelStyle ?: typography.labelLarge).copy(color = textColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                trailing?.invoke(this)
            }
        }
    }
}

/**
 * Custom text field built directly on [BasicTextField] (no Material 3 `OutlinedTextField`).
 *
 * Uses OLED-safe Level 2 container (`#1E1E24`) with cached `0.75.dp` Top-Only Specular stroke.
 */
@Composable
fun ObsidianTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    textStyle: TextStyle = ObsidianTheme.typography.bodyLarge,
    shape: RoundedCornerShape = ObsidianTheme.shapes.field,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = ObsidianTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val slotFill = Color(0xFF16161B)
    val bottomLineColor = if (focused) Color.White else Color.White.copy(alpha = 0.06f)
    val bottomLineWidth = if (focused) 1.5.dp else 0.75.dp

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .background(slotFill)
            .drawWithCache {
                val strokePx = bottomLineWidth.toPx()
                onDrawWithContent {
                    drawContent()
                    drawLine(
                        color = bottomLineColor,
                        start = Offset(0f, size.height - strokePx / 2f),
                        end = Offset(size.width, size.height - strokePx / 2f),
                        strokeWidth = strokePx,
                    )
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (leading != null) {
                CompositionLocalProvider(LocalContentColor provides if (focused) colors.textPrimary else colors.textSecondary) {
                    leading()
                }
            }
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    BasicText(
                        text = placeholder,
                        style = textStyle.copy(color = colors.textTertiary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    readOnly = readOnly,
                    singleLine = singleLine,
                    maxLines = maxLines,
                    textStyle = textStyle.copy(color = if (enabled) colors.textPrimary else colors.textTertiary),
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                    visualTransformation = visualTransformation,
                    interactionSource = interactionSource,
                    cursorBrush = SolidColor(colors.textPrimary),
                )
            }
            if (trailing != null) {
                CompositionLocalProvider(LocalContentColor provides colors.textSecondary) {
                    trailing()
                }
            }
        }
    }
}

/**
 * Strictly non-interactive (touch-pass-through) top progressive vignette scrim.
 * Masks scrolling content behind headers and back buttons without any `pointerInput` interception.
 */
@Composable
fun ObsidianTopFadeScrim(
    height: Dp,
    modifier: Modifier = Modifier,
    color: Color = ObsidianColors.Canvas,
    alphaProvider: () -> Float = { 1f },
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { alpha = alphaProvider().coerceIn(0f, 1f) }
            .drawWithCache {
                val brush = Brush.verticalGradient(
                    0.00f to color.copy(alpha = 1.00f),
                    0.55f to color.copy(alpha = 1.00f),
                    0.80f to color.copy(alpha = 0.40f),
                    1.00f to Color.Transparent,
                    startY = 0f,
                    endY = size.height,
                )
                onDrawBehind { drawRect(brush = brush) }
            },
    )
}

/**
 * Strictly non-interactive (touch-pass-through) bottom progressive vignette scrim.
 * Placed directly beneath the floating mini player and dock bar so list content never peeks
 * sharply through the 8dp gap or rounded bottom corners.
 */
@Composable
fun ObsidianBottomVignetteScrim(
    height: Dp,
    modifier: Modifier = Modifier,
    color: Color = ObsidianColors.Canvas,
    alphaProvider: () -> Float = { 1f },
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { alpha = alphaProvider().coerceIn(0f, 1f) }
            .drawWithCache {
                val brush = Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    0.20f to color.copy(alpha = 0.56f),
                    0.42f to color.copy(alpha = 0.92f),
                    0.72f to color.copy(alpha = 0.98f),
                    1.00f to color.copy(alpha = 1.00f),
                    startY = 0f,
                    endY = size.height,
                )
                onDrawBehind { drawRect(brush = brush) }
            },
    )
}

/** Standard 3-tier song subtitle opacity constants for OLED readability without glare (v2.0). */
const val OBSIDIAN_ARTIST_ALPHA: Float = 0.54f
const val OBSIDIAN_SEPARATOR_ALPHA: Float = 0.28f
const val OBSIDIAN_TRANSLATED_TITLE_ALPHA: Float = 0.70f

/**
 * Vacuum-tube filament Semantic Micro-LED status dot (NO wide colored background boxes).
 * Renders a soft radial outer halo (`color @ 0.24f`) and crisp inner filament dot strictly in `drawBehind`.
 */
@Composable
fun ObsidianMicroLedDot(
    color: Color,
    size: Dp = 6.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = size, minHeight = size)
            .size(size)
            .drawBehind {
                val r = this.size.minDimension * 0.5f
                val c = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
                drawCircle(color = color.copy(alpha = 0.24f), radius = r * 1.65f, center = c)
                drawCircle(color = color, radius = r, center = c)
            },
    )
}

/**
 * Builds a single-baseline [AnnotatedString] for a song item's 2nd line (`artist · translatedTitle`).
 *
 * Hierarchy:
 * - Line 1 (song title): `#EFEFF4` (94% off-white)
 * - Line 2 artist: ~54% readable metadata (`OBSIDIAN_ARTIST_ALPHA`)
 * - Line 2 separator `·`: ~28% decorative symbol (`OBSIDIAN_SEPARATOR_ALPHA`)
 * - Line 2 translated title: ~70% silver (`OBSIDIAN_TRANSLATED_TITLE_ALPHA`, Medium)
 */
fun buildSongSubtitleAnnotatedString(
    artist: String? = null,
    translatedTitle: String? = null,
    extraMeta: String? = null,
    baseColor: Color = Color.White,
    artistAlpha: Float = OBSIDIAN_ARTIST_ALPHA,
    separatorAlpha: Float = OBSIDIAN_SEPARATOR_ALPHA,
    translatedAlpha: Float = OBSIDIAN_TRANSLATED_TITLE_ALPHA,
    translatedFontWeight: FontWeight = FontWeight.Medium,
): AnnotatedString = buildAnnotatedString {
    val cleanArtist = artist?.trim().orEmpty()
    val cleanTranslated = translatedTitle?.trim().orEmpty()
    val cleanExtra = extraMeta?.trim().orEmpty()
    val artistStyle = SpanStyle(color = baseColor.copy(alpha = artistAlpha))
    val sepStyle = SpanStyle(color = baseColor.copy(alpha = separatorAlpha))
    val translatedStyle = SpanStyle(
        color = baseColor.copy(alpha = translatedAlpha),
        fontWeight = translatedFontWeight,
    )

    var wroteAny = false
    if (cleanArtist.isNotEmpty()) {
        withStyle(artistStyle) { append(cleanArtist) }
        wroteAny = true
    }
    if (cleanTranslated.isNotEmpty()) {
        if (wroteAny) withStyle(sepStyle) { append(" · ") }
        withStyle(translatedStyle) { append(cleanTranslated) }
        wroteAny = true
    }
    if (cleanExtra.isNotEmpty()) {
        if (wroteAny) withStyle(sepStyle) { append(" · ") }
        withStyle(artistStyle) { append(cleanExtra) }
    }
}

/**
 * Signature `NOCT` brand wordmark:
 * - `>= 32.sp`: Editorial Serif (`Instrument Serif`).
 * - `< 32.sp`: automatically switches to `Geist Mono` Medium (`+0.14.em` tracking) to satisfy
 *   the v2.0 `Instrument Serif >= 32.sp` OLED hard floor.
 */
@Composable
fun NoctWordmark(
    modifier: Modifier = Modifier,
    fontSize: TextUnit = OBSIDIAN_EDITORIAL_SERIF_MIN_SP.sp,
    color: Color = ObsidianColors.TextPrimary,
) {
    val brand = com.prism.music.Strings.brand
    val useSerif = fontSize.value >= OBSIDIAN_EDITORIAL_SERIF_MIN_SP
    val style = if (useSerif) {
        ObsidianTheme.typography.editorialWordmark.copy(
            fontSize = fontSize,
            lineHeight = fontSize * 1.08f,
            color = color,
        )
    } else {
        ObsidianTheme.typography.technicalMicro.copy(
            fontFamily = ObsidianFonts.TechnicalMono,
            fontWeight = FontWeight.Medium,
            fontSize = fontSize,
            lineHeight = fontSize * 1.12f,
            letterSpacing = if (brand == com.prism.music.custom.AppBrandName.NOCT) 0.14.em else 0.04.em,
            color = color,
        )
    }
    BasicText(
        text = brand.label,
        style = style,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

/** Ultra-restrained single-line Home top-left `N O C T` wordmark tokens (`0.dp` extra vertical height). */
internal val NOCT_HOME_WORDMARK_FONT_SIZE: TextUnit = 13.sp
internal val NOCT_HOME_WORDMARK_LETTER_SPACING: TextUnit = 0.22.em
internal const val NOCT_HOME_WORDMARK_ALPHA: Float = 0.85f

/**
 * Single-line ultra-restrained `N O C T` (or active brand) wordmark placed at Home's top-left,
 * horizontally center-aligned with the top-right profile avatar circle.
 */
@Composable
fun NoctHomeHeaderWordmark(
    modifier: Modifier = Modifier,
    color: Color = Color.White.copy(alpha = NOCT_HOME_WORDMARK_ALPHA),
) {
    val brand = com.prism.music.Strings.brand
    BasicText(
        text = brand.label,
        style = TextStyle(
            fontFamily = ObsidianFonts.TechnicalMono,
            fontWeight = FontWeight.Medium,
            fontSize = NOCT_HOME_WORDMARK_FONT_SIZE,
            lineHeight = NOCT_HOME_WORDMARK_FONT_SIZE,
            letterSpacing = if (brand == com.prism.music.custom.AppBrandName.NOCT) NOCT_HOME_WORDMARK_LETTER_SPACING else 0.04.em,
            color = color,
            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
        ),
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

/**
 * Precision Technical Mono uppercase micro-label (`10.5.sp`, `+0.10.em`, `white @ 0.42f`, `tnum`)
 * for hi-fi audio telemetry, `REWIND 2026`, `UP NEXT`, and section eyebrows.
 */
@Composable
fun ObsidianTechnicalLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = ObsidianColors.TechnicalMicroInk,
    maxLines: Int = 1,
) {
    val pureMono = ObsidianTypography.isPureTechnicalMonoText(text)
    BasicText(
        text = if (pureMono) text.uppercase() else text,
        style = ObsidianTheme.typography.microStyleFor(text).copy(color = color),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * Pure left/right marquee edge fade intensity calculator (`0f..1f` for `(left, right)`).
 *
 * - Non-overflowing or disabled marquee text returns `0f to 0f` (zero darkening of the first glyph).
 * - Overflowing text resting before scroll (`scrollFadeProgress == 0f`) fades only the trailing edge
 *   (`0f to 1f` in LTR, `1f to 0f` in RTL) so the first letter stays 100% crisp.
 * - While scrolling (`scrollFadeProgress > 0f`), both left and right edges soften smoothly across `16.dp`.
 */
internal fun computeMarqueeEdgeFades(
    overflowing: Boolean,
    marqueeEnabled: Boolean,
    scrollFadeProgress: Float,
    rtl: Boolean = false,
): Pair<Float, Float> {
    if (!overflowing || !marqueeEnabled) return 0f to 0f
    val leadingFade = scrollFadeProgress.coerceIn(0f, 1f)
    val trailingFade = 1f
    return if (rtl) trailingFade to leadingFade else leadingFade to trailingFade
}

/**
 * Synchronizes a smooth leading-edge alpha fade (`0f` during initial/repeat stationary holds,
 * ramping smoothly to `1f` while `basicMarquee` glides content past the leading boundary)
 * without triggering recompositions per frame.
 */
@Composable
fun rememberMarqueeLeadingFadeAlpha(
    contentKey: Any,
    enabled: Boolean,
    overflowing: Boolean,
    viewportWidthPx: Int,
    contentWidthPx: Int,
    initialDelayMillis: Int,
    repeatDelayMillis: Int,
    velocity: Dp,
): () -> Float {
    val density = LocalDensity.current
    val leadingFade = remember(contentKey) { Animatable(0f) }
    LaunchedEffect(
        contentKey,
        enabled,
        overflowing,
        viewportWidthPx,
        contentWidthPx,
        initialDelayMillis,
        repeatDelayMillis,
        velocity,
    ) {
        leadingFade.snapTo(0f)
        if (!enabled || !overflowing || viewportWidthPx <= 0 || contentWidthPx <= viewportWidthPx) {
            return@LaunchedEffect
        }
        val velocityPxPerSec = with(density) { velocity.toPx() }.coerceAtLeast(1f)
        val spacingPx = viewportWidthPx / 3f
        val distancePx = (contentWidthPx + spacingPx).coerceAtLeast(1f)
        val scrollMs = ((distancePx / velocityPxPerSec) * 1000f).toLong().coerceAtLeast(320L)
        val rampMs = minOf(220L, scrollMs / 4L).toInt().coerceAtLeast(60)
        val holdMs = (scrollMs - rampMs * 2L).coerceAtLeast(0L)

        if (initialDelayMillis > 0) {
            delay(initialDelayMillis.toLong())
        }
        while (true) {
            leadingFade.animateTo(1f, tween(durationMillis = rampMs, easing = LinearEasing))
            if (holdMs > 0L) delay(holdMs)
            leadingFade.animateTo(0f, tween(durationMillis = rampMs, easing = LinearEasing))
            if (repeatDelayMillis > 0) delay(repeatDelayMillis.toLong())
        }
    }
    return remember(leadingFade) { { leadingFade.value } }
}

/**
 * Applies a `16.dp` left/right eased `BlendMode.DstOut` alpha fade mask inside a clipped offscreen
 * compositing layer (`CompositingStrategy.Offscreen`, `clip = true`) around marquee text so scrolling
 * glyphs dissolve smoothly instead of being hard-clipped mid-character, while keeping non-overflowing
 * or stationary leading glyphs 100% crisp.
 */
fun Modifier.obsidianMarqueeEdgeFade(
    overflowing: Boolean,
    marqueeEnabled: Boolean,
    leadingFadeProvider: () -> Float,
    fadeWidth: Dp = OBSIDIAN_MARQUEE_EDGE_FADE_WIDTH,
): Modifier {
    if (!overflowing || !marqueeEnabled) return this
    return this
        .graphicsLayer(
            compositingStrategy = CompositingStrategy.Offscreen,
            clip = true,
        )
        .drawWithCache {
            val fadePx = fadeWidth.toPx().coerceAtMost(size.width * 0.35f)
            val rightStart = (size.width - fadePx).coerceAtLeast(0f)
            val leftEraseBrush = if (fadePx > 1f) {
                Brush.horizontalGradient(
                    0.00f to Color.Black,
                    0.30f to Color.Black.copy(alpha = 0.80f),
                    0.65f to Color.Black.copy(alpha = 0.34f),
                    1.00f to Color.Transparent,
                    startX = 0f,
                    endX = fadePx,
                )
            } else null
            val rightEraseBrush = if (fadePx > 1f) {
                Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.35f to Color.Black.copy(alpha = 0.34f),
                    0.70f to Color.Black.copy(alpha = 0.80f),
                    1.00f to Color.Black,
                    startX = rightStart,
                    endX = size.width,
                )
            } else null

            onDrawWithContent {
                drawContent()
                if (fadePx <= 1f) return@onDrawWithContent
                val rtl = layoutDirection == LayoutDirection.Rtl
                val (leftFade, rightFade) = computeMarqueeEdgeFades(
                    overflowing = true,
                    marqueeEnabled = true,
                    scrollFadeProgress = leadingFadeProvider(),
                    rtl = rtl,
                )
                if (leftFade > 0.005f && leftEraseBrush != null) {
                    drawRect(
                        brush = leftEraseBrush,
                        topLeft = Offset.Zero,
                        size = Size(fadePx, size.height),
                        alpha = leftFade.coerceIn(0f, 1f),
                        blendMode = BlendMode.DstOut,
                    )
                }
                if (rightFade > 0.005f && rightEraseBrush != null) {
                    drawRect(
                        brush = rightEraseBrush,
                        topLeft = Offset(rightStart, 0f),
                        size = Size(fadePx, size.height),
                        alpha = rightFade.coerceIn(0f, 1f),
                        blendMode = BlendMode.DstOut,
                    )
                }
            }
        }
}

/**
 * Plan 4/4 §2.5 — Pure leading-edge fade intensity (`0f..1f`) driven strictly by the true pixel
 * scroll offset (`scrollOffsetPx`).
 *
 * - Strictly `0f` (OFF) when `scrollOffsetPx <= 0.5f` (stationary initial rest or repeat pause).
 * - Smoothly ramps `0f -> 1f` across the first `fadePx` (`16.dp`) of scroll travel so entering
 *   glyphs never pop or clip hard on the left edge.
 * - Smoothly ramps `1f -> 0f` across the final `fadePx` before the wrapped copy returns to `0f`.
 */
internal fun computeOffsetMarqueeLeadingFade(
    scrollOffsetPx: Float,
    cycleDistancePx: Float,
    fadePx: Float,
): Float {
    if (scrollOffsetPx <= 0.5f || cycleDistancePx <= 1f || fadePx <= 1f) return 0f
    val clampedOffset = scrollOffsetPx.coerceIn(0f, cycleDistancePx)
    val enterRamp = (clampedOffset / fadePx).coerceIn(0f, 1f)
    val remaining = (cycleDistancePx - clampedOffset).coerceAtLeast(0f)
    val exitRamp = (remaining / fadePx).coerceIn(0f, 1f)
    return minOf(enterRamp, exitRamp)
}

/**
 * Plan 4/4 §2.5 — Pure left/right `16.dp` edge-fade calculator driven directly by true pixel
 * scroll offset (`scrollOffsetPx`).
 */
internal fun computeOffsetMarqueeEdgeFades(
    overflowing: Boolean,
    marqueeEnabled: Boolean,
    scrollOffsetPx: Float,
    cycleDistancePx: Float,
    fadePx: Float,
    rtl: Boolean = false,
): Pair<Float, Float> {
    if (!overflowing || !marqueeEnabled) return 0f to 0f
    val leading = computeOffsetMarqueeLeadingFade(scrollOffsetPx, cycleDistancePx, fadePx)
    val trailing = 1f
    return if (rtl) trailing to leading else leading to trailing
}

/**
 * State holder for the Plan 4/4 true scroll-offset-driven marquee used by both Line 1 (song/video
 * title) and Line 2 (artist · translation) so left `16.dp` fade is guaranteed OFF at `offset == 0`
 * and tracks scroll progress with zero timer drift or per-frame recomposition.
 */
@Stable
class ObsidianOffsetMarqueeState internal constructor(
    internal val scrollOffset: Animatable<Float, *>,
    internal val minSpacingPx: Float,
    internal val fadePx: Float,
) {
    internal var viewportWidthPx by mutableIntStateOf(0)
    internal var contentWidthPx by mutableIntStateOf(0)

    val isOverflowing: Boolean
        get() = viewportWidthPx > 0 && contentWidthPx > viewportWidthPx

    internal val spacingPx: Float
        get() = (viewportWidthPx / 3f).coerceAtLeast(minSpacingPx)

    internal val cycleDistancePx: Float
        get() = (contentWidthPx + spacingPx).coerceAtLeast(1f)

    /** Draw-phase lambda reading real [scrollOffset] without triggering recomposition. */
    val leadingFadeProvider: () -> Float = {
        if (!isOverflowing) {
            0f
        } else {
            computeOffsetMarqueeLeadingFade(
                scrollOffsetPx = scrollOffset.value,
                cycleDistancePx = cycleDistancePx,
                fadePx = fadePx.coerceAtMost(viewportWidthPx * 0.35f),
            )
        }
    }
}

@Composable
fun rememberObsidianOffsetMarqueeState(
    contentKey: Any,
    enabled: Boolean,
    initialDelayMillis: Int = 2500,
    repeatDelayMillis: Int = 5000,
    velocity: Dp = 26.dp,
    fadeWidth: Dp = OBSIDIAN_MARQUEE_EDGE_FADE_WIDTH,
): ObsidianOffsetMarqueeState {
    val density = LocalDensity.current
    val minSpacingPx = with(density) { 32.dp.toPx() }
    val fadePx = with(density) { fadeWidth.toPx() }
    val scrollOffset = remember(contentKey) { Animatable(0f) }
    val state = remember(contentKey, minSpacingPx, fadePx) {
        ObsidianOffsetMarqueeState(
            scrollOffset = scrollOffset,
            minSpacingPx = minSpacingPx,
            fadePx = fadePx,
        )
    }

    LaunchedEffect(
        contentKey,
        enabled,
        state.isOverflowing,
        state.viewportWidthPx,
        state.contentWidthPx,
        initialDelayMillis,
        repeatDelayMillis,
        velocity,
    ) {
        scrollOffset.snapTo(0f)
        if (!enabled || !state.isOverflowing) return@LaunchedEffect
        val velocityPxPerSec = with(density) { velocity.toPx() }.coerceAtLeast(1f)
        val distancePx = state.cycleDistancePx
        val durationMs = ((distancePx / velocityPxPerSec) * 1000f).roundToInt().coerceAtLeast(400)
        if (initialDelayMillis > 0) {
            delay(initialDelayMillis.toLong())
        }
        while (true) {
            scrollOffset.animateTo(
                targetValue = distancePx,
                animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
            )
            scrollOffset.snapTo(0f)
            if (repeatDelayMillis > 0) {
                delay(repeatDelayMillis.toLong())
            }
        }
    }
    return state
}

/**
 * Pure horizontal placement offset for non-overflowing marquee text so `TextAlign.Center`,
 * `TextAlign.End`, `TextAlign.Left`, `TextAlign.Right`, and RTL layouts align identically to
 * standard `Text` even when constrained with `Modifier.fillMaxWidth()`.
 */
internal fun computeMarqueeStaticAlignmentOffsetPx(
    layoutWidthPx: Int,
    contentWidthPx: Int,
    textAlign: TextAlign,
    rtl: Boolean = false,
): Int {
    val slack = (layoutWidthPx - contentWidthPx).coerceAtLeast(0)
    if (slack == 0) return 0
    return when (textAlign) {
        TextAlign.Center -> slack / 2
        TextAlign.Right -> slack
        TextAlign.Left -> 0
        TextAlign.End -> if (rtl) 0 else slack
        TextAlign.Start, TextAlign.Unspecified, TextAlign.Justify -> if (rtl) slack else 0
        else -> if (rtl) slack else 0
    }
}

/**
 * Measures intrinsic single-line text width against the bounded viewport and glides primary +
 * wrapped clone copies purely via graphicsLayer `translationX` driven by [state.scrollOffset].
 */
@Composable
fun ObsidianOffsetMarqueeTrack(
    state: ObsidianOffsetMarqueeState,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Unspecified,
    content: @Composable (overflow: TextOverflow) -> Unit,
) {
    if (!enabled) {
        Box(modifier = modifier) {
            content(TextOverflow.Ellipsis)
        }
        return
    }
    Layout(
        modifier = modifier,
        content = {
            content(TextOverflow.Visible)
            if (state.isOverflowing) {
                content(TextOverflow.Visible)
            }
        },
    ) { measurables, constraints ->
        val unbounded = Constraints(
            minWidth = 0,
            maxWidth = Constraints.Infinity,
            minHeight = constraints.minHeight,
            maxHeight = constraints.maxHeight,
        )
        val primary = measurables[0].measure(unbounded)
        val viewportW = if (constraints.hasBoundedWidth) constraints.maxWidth else primary.width
        val contentW = primary.width
        if (state.viewportWidthPx != viewportW) state.viewportWidthPx = viewportW
        if (state.contentWidthPx != contentW) state.contentWidthPx = contentW

        val isOverflow = viewportW > 0 && contentW > viewportW
        val layoutW = if (isOverflow) {
            viewportW
        } else {
            primary.width.coerceIn(constraints.minWidth, constraints.maxWidth)
        }
        val clone = if (isOverflow && measurables.size > 1) {
            measurables[1].measure(unbounded)
        } else null
        val cyclePx = (contentW + (viewportW / 3f).coerceAtLeast(state.minSpacingPx)).coerceAtLeast(1f)

        layout(layoutW, primary.height) {
            val isRtl = layoutDirection == LayoutDirection.Rtl
            if (!isOverflow) {
                val alignedX = computeMarqueeStaticAlignmentOffsetPx(
                    layoutWidthPx = layoutW,
                    contentWidthPx = primary.width,
                    textAlign = textAlign,
                    rtl = isRtl,
                )
                primary.place(alignedX, 0)
            } else {
                primary.placeWithLayer(0, 0) {
                    val off = state.scrollOffset.value
                    translationX = if (isRtl) off else -off
                }
                clone?.placeWithLayer(0, 0) {
                    val off = state.scrollOffset.value
                    translationX = if (isRtl) (off - cyclePx) else (cyclePx - off)
                }
            }
        }
    }
}



