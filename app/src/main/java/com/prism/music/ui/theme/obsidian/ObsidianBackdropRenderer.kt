package com.prism.music.ui.theme.obsidian

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** NOCT 3/5 3D Volumetric Backlight & Pitch-Black Edge Vignette tokens. */
val OBSIDIAN_VIGNETTE_COLOR: Color = Color(0xFF070709)
const val OBSIDIAN_VOLUMETRIC_CORE_WEIGHT: Float = 0.80f
const val OBSIDIAN_SECONDARY_AURA_SCALE: Float = 0.42f
const val OBSIDIAN_TOP_VIGNETTE_MAX_ALPHA: Float = 0.86f
const val OBSIDIAN_BOTTOM_VIGNETTE_MAX_ALPHA: Float = 0.94f
const val OBSIDIAN_FILM_GRAIN_STRENGTH: Float = 0.010f

/**
 * Single-pass AGSL shader for API 33+ (Android 13+):
 * Computes [Base Canvas + Album-Centered 3D Volumetric Backlight (80% core energy) +
 * Top/Bottom Pitch-Black Vignette (#070709) + 2% mathematical hash monochrome film grain]
 * in a single fragment pass (1 overdraw, zero OLED color banding).
 */
internal const val OBSIDIAN_BACKDROP_AGSL = """
uniform float2 uResolution;
uniform half4 uBaseColor;
uniform half4 uVignetteColor;
uniform half4 uOrb1Color;
uniform float4 uOrb1Geom;      // xy = center UV, z = radius width fraction, w = drift phase
uniform float3 uOrb1Curve;     // x = alphaCenter, y = alphaMid, z = midStop (0.55)
uniform half4 uOrb2Color;
uniform float4 uOrb2Geom;      // xy = center UV, z = radius width fraction, w = alphaCenter
uniform float uGrainStrength;  // 0.02
uniform float uIntensity;      // Play=1.0 -> Pause=0.65 (35% standby amp dimming)

half filmGrain(float2 p) {
    float n = fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453123);
    return half((n - 0.5) * 2.0 * uGrainStrength);
}

half4 main(float2 fragCoord) {
    float w = max(uResolution.x, 1.0);
    float h = max(uResolution.y, 1.0);
    float2 uv = float2(fragCoord.x / w, fragCoord.y / h);
    float phase = uOrb1Geom.w;
    float driftX = sin(phase) * 0.022;
    float driftY = cos(phase * 0.7) * 0.015;
    float dimmer = clamp(uIntensity, 0.0, 1.5);
    // Perceptual OLED luminance curve: uIntensity 1.0 -> 1.00 (vivid gallery spotlight), 0.65 -> ~0.39 (calm standby amp dimming)
    float ampGain = pow(dimmer, 2.2);

    // Primary Volumetric Core (80% of light energy concentrated directly behind the album artwork center)
    float2 c1 = float2((uOrb1Geom.x + driftX) * w, (uOrb1Geom.y + driftY) * h);
    float r1 = max(uOrb1Geom.z * w, 1.0);
    float d1 = clamp(length(fragCoord - c1) / r1, 0.0, 1.0);
    float midStop = clamp(uOrb1Curve.z, 0.05, 0.95);
    float a1;
    if (d1 < midStop) {
        float t = smoothstep(0.0, midStop, d1);
        a1 = mix(uOrb1Curve.x, uOrb1Curve.y, t);
    } else {
        float t = smoothstep(midStop, 1.0, d1);
        a1 = mix(uOrb1Curve.y, 0.0, t);
    }
    // Tight volumetric pin-core bloom behind the LP sleeve radiating deeply in all directions
    float coreBloom = exp(-d1 * d1 * 4.2) * uOrb1Curve.x * 0.58;
    float volPrimary = clamp((a1 + coreBloom) * ampGain, 0.0, 0.86);

    // Secondary Atmospheric Depth Aura (~20% complementary depth hugging the artwork shoulder, never flooding bottom controls)
    float2 c2 = float2((uOrb2Geom.x - driftX * 0.7) * w, (uOrb2Geom.y - driftY * 0.7) * h);
    float r2 = max(uOrb2Geom.z * w, 1.0);
    float d2 = clamp(length(fragCoord - c2) / r2, 0.0, 1.0);
    float a2 = mix(uOrb2Geom.w * 0.46, 0.0, smoothstep(0.0, 1.0, d2)) * ampGain;

    half3 rgb = uBaseColor.rgb;
    rgb = mix(rgb, uOrb2Color.rgb, half(a2));
    rgb = mix(rgb, uOrb1Color.rgb, half(volPrimary));

    // Top status-bar & bottom controller pitch-black obsidian vignette (#070709)
    float topVig = (1.0 - smoothstep(0.00, 0.16, uv.y)) * 0.86;
    float botVig = smoothstep(0.58, 0.95, uv.y) * 0.94;
    float sideVig = smoothstep(0.38, 0.56, abs(uv.x - 0.5)) * 0.22;
    float vig = clamp(max(max(topVig, botVig), sideVig), 0.0, 0.96);
    rgb = mix(rgb, uVignetteColor.rgb, half(vig));

    // 2% monochrome mathematical hash film grain applied after vignette to eliminate 8-bit OLED banding
    half grain = filmGrain(fragCoord);
    rgb = clamp(rgb + half3(grain), half3(0.0), half3(1.0));

    return half4(rgb, 1.0);
}
"""

/**
 * Cached 128×128 [Bitmap.Config.ALPHA_8] monochrome film grain texture for API < 33 fallback.
 */
internal object ObsidianGrainTexture {
    private const val SIZE = 128

    val bitmap: Bitmap by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ALPHA_8)
        val pixels = ByteArray(SIZE * SIZE)
        // Deterministic xorshift32 noise — fast, uniform, zero seams when tiled
        var state = 0x9E3779B9.toInt()
        for (i in pixels.indices) {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            pixels[i] = (state and 0xFF).toByte()
        }
        bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(pixels))
        bmp
    }
}

/** NOCT v2.1 §5.1 Acoustic Backlight Resonance bounds (0px extra geometry). */
const val OBSIDIAN_RESONANCE_RADIUS_BOOST: Float = 0.08f
const val OBSIDIAN_RESONANCE_CENTER_ALPHA_BOOST: Float = 0.09f
const val OBSIDIAN_RESONANCE_MID_ALPHA_BOOST: Float = 0.075f
const val OBSIDIAN_RESONANCE_SECONDARY_ALPHA_BOOST: Float = 0.07f

/**
 * 120fps single-pass cinematic obsidian 3D volumetric ambient backdrop.
 *
 * - **API 33+ (Android 13+):** Renders `[Base Canvas + 80% Album-Centered Volumetric Backlight +
 *   Top/Bottom #070709 Vignette + film grain]` inside a single AGSL [RuntimeShader] pass
 *   (1 overdraw, zero banding).
 * - **API < 33:** Uses [Modifier.drawWithCache] with cached album-centered volumetric [Brush.radialGradient] +
 *   cached top/bottom `#070709` [Brush.verticalGradient] vignette + tiled 128×128 `ALPHA_8` monochrome noise
 *   (`ImageShader(TileMode.Repeated)`) with `Paint.isDither = true`.
 * - **Phase Skipping:** [driftPhase], [intensity], [resonance], and optional [paletteProvider] are read
 *   strictly inside the draw phase (`onDrawBehind`), causing 0 recompositions during continuous animation,
 *   Acoustic Backlight Resonance, or pause dimming.
 */
@Composable
fun ObsidianBackdrop(
    palette: ObsidianMoodPalette = ObsidianTheme.mood,
    driftPhase: () -> Float = { 0f },
    intensity: () -> Float = { 1f },
    resonance: () -> Float = { 0f },
    paletteProvider: (() -> ObsidianMoodPalette)? = null,
    modifier: Modifier = Modifier,
) {
    val resolvedPaletteProvider = paletteProvider ?: { palette }
    val drawModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        modifier.obsidianBackdropAgsl(
            paletteProvider = resolvedPaletteProvider,
            driftPhase = driftPhase,
            intensity = intensity,
            resonance = resonance,
        )
    } else {
        modifier.obsidianBackdropLegacy(
            paletteProvider = resolvedPaletteProvider,
            driftPhase = driftPhase,
            intensity = intensity,
            resonance = resonance,
        )
    }
    Box(modifier = drawModifier)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.obsidianBackdropAgsl(
    paletteProvider: () -> ObsidianMoodPalette,
    driftPhase: () -> Float,
    intensity: () -> Float,
    resonance: () -> Float,
): Modifier {
    val shader = remember { RuntimeShader(OBSIDIAN_BACKDROP_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }
    return drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        onDrawBehind {
            val palette = paletteProvider()
            val phaseRad = driftPhase() * 2f * PI.toFloat()
            val dimmer = intensity().coerceIn(0f, 1.5f)
            val res = resonance().coerceIn(0f, 1f)
            val orb1Radius = palette.orb1RadiusFraction * (1f + res * OBSIDIAN_RESONANCE_RADIUS_BOOST)
            val orb1CenterA = (palette.orb1AlphaCenter + res * OBSIDIAN_RESONANCE_CENTER_ALPHA_BOOST).coerceAtMost(0.84f)
            val orb1MidA = (palette.orb1AlphaMid + res * OBSIDIAN_RESONANCE_MID_ALPHA_BOOST).coerceAtMost(0.58f)
            val orb2Radius = palette.orb2RadiusFraction * (1f + res * (OBSIDIAN_RESONANCE_RADIUS_BOOST * 0.75f))
            val orb2CenterA = (palette.orb2AlphaCenter + res * OBSIDIAN_RESONANCE_SECONDARY_ALPHA_BOOST).coerceAtMost(0.68f)
            shader.setFloatUniform("uResolution", w, h)
            shader.setFloatUniform(
                "uBaseColor",
                palette.base.red,
                palette.base.green,
                palette.base.blue,
                1f,
            )
            shader.setFloatUniform(
                "uVignetteColor",
                OBSIDIAN_VIGNETTE_COLOR.red,
                OBSIDIAN_VIGNETTE_COLOR.green,
                OBSIDIAN_VIGNETTE_COLOR.blue,
                1f,
            )
            shader.setFloatUniform(
                "uOrb1Color",
                palette.orb1Color.red,
                palette.orb1Color.green,
                palette.orb1Color.blue,
                1f,
            )
            shader.setFloatUniform(
                "uOrb1Geom",
                palette.orb1CenterX,
                palette.orb1CenterY,
                orb1Radius,
                phaseRad,
            )
            shader.setFloatUniform(
                "uOrb1Curve",
                orb1CenterA,
                orb1MidA,
                palette.orb1MidStop,
            )
            shader.setFloatUniform(
                "uOrb2Color",
                palette.orb2Color.red,
                palette.orb2Color.green,
                palette.orb2Color.blue,
                1f,
            )
            shader.setFloatUniform(
                "uOrb2Geom",
                palette.orb2CenterX,
                palette.orb2CenterY,
                orb2Radius,
                orb2CenterA,
            )
            shader.setFloatUniform("uGrainStrength", OBSIDIAN_FILM_GRAIN_STRENGTH)
            shader.setFloatUniform("uIntensity", dimmer)
            drawRect(brush = brush)
        }
    }
}

private fun Modifier.obsidianBackdropLegacy(
    paletteProvider: () -> ObsidianMoodPalette,
    driftPhase: () -> Float,
    intensity: () -> Float,
    resonance: () -> Float,
): Modifier = drawWithCache {
    val w = size.width.coerceAtLeast(1f)
    val h = size.height.coerceAtLeast(1f)
    val noiseShader = ImageShader(
        image = ObsidianGrainTexture.bitmap.asImageBitmap(),
        tileModeX = TileMode.Repeated,
        tileModeY = TileMode.Repeated,
    )
    val ditherPaint = Paint().apply {
        asFrameworkPaint().isDither = true
    }
    val grainPaint = Paint().apply {
        color = Color.White
        alpha = OBSIDIAN_FILM_GRAIN_STRENGTH
        shader = noiseShader
        asFrameworkPaint().isDither = true
    }
    // Cached top status-bar & bottom controller deep pitch-black obsidian vignette (#070709)
    val vignetteBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.00f to OBSIDIAN_VIGNETTE_COLOR.copy(alpha = OBSIDIAN_TOP_VIGNETTE_MAX_ALPHA),
            0.16f to Color.Transparent,
            0.58f to Color.Transparent,
            0.82f to OBSIDIAN_VIGNETTE_COLOR.copy(alpha = 0.72f),
            0.96f to OBSIDIAN_VIGNETTE_COLOR.copy(alpha = OBSIDIAN_BOTTOM_VIGNETTE_MAX_ALPHA),
            1.00f to OBSIDIAN_VIGNETTE_COLOR.copy(alpha = OBSIDIAN_BOTTOM_VIGNETTE_MAX_ALPHA),
        ),
        startY = 0f,
        endY = h,
    )
    var cachedPalette: ObsidianMoodPalette? = null
    var orb1Brush: Brush? = null
    var orb1ResonanceBrush: Brush? = null
    var orb2Brush: Brush? = null
    var cachedC1 = Offset(w * 0.5f, h * 0.33f)

    onDrawBehind {
        val palette = paletteProvider()
        if (palette != cachedPalette || orb1Brush == null || orb2Brush == null) {
            cachedPalette = palette
            val r1 = (palette.orb1RadiusFraction * w).coerceAtLeast(1f)
            val r2 = (palette.orb2RadiusFraction * w).coerceAtLeast(1f)
            val baseC1 = Offset(palette.orb1CenterX * w, palette.orb1CenterY * h)
            val baseC2 = Offset(palette.orb2CenterX * w, palette.orb2CenterY * h)
            cachedC1 = baseC1
            val coreAlpha = (palette.orb1AlphaCenter * 1.32f).coerceAtMost(0.68f)
            orb1Brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to palette.orb1Color.copy(alpha = coreAlpha),
                    0.24f to palette.orb1Color.copy(alpha = palette.orb1AlphaCenter),
                    palette.orb1MidStop to palette.orb1Color.copy(alpha = palette.orb1AlphaMid),
                    1.00f to Color.Transparent,
                ),
                center = baseC1,
                radius = r1,
            )
            orb1ResonanceBrush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to palette.orb1Color.copy(alpha = 0.85f),
                    palette.orb1MidStop to palette.orb1Color.copy(alpha = 0.45f),
                    1.00f to Color.Transparent,
                ),
                center = baseC1,
                radius = r1,
            )
            orb2Brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to palette.orb2Color.copy(alpha = palette.orb2AlphaCenter * OBSIDIAN_SECONDARY_AURA_SCALE),
                    1.00f to Color.Transparent,
                ),
                center = baseC2,
                radius = r2,
            )
        }
        val activeOrb1 = orb1Brush ?: return@onDrawBehind
        val activeOrb1Res = orb1ResonanceBrush
        val activeOrb2 = orb2Brush ?: return@onDrawBehind
        val phaseRad = driftPhase() * 2f * PI.toFloat()
        val rawDimmer = intensity().coerceIn(0f, 1f)
        val res = resonance().coerceIn(0f, 1f)
        val glowIntensity = (rawDimmer * rawDimmer * rawDimmer * 0.85f + rawDimmer * 0.15f).coerceIn(0f, 1f)
        val dx = sin(phaseRad) * 0.022f * w
        val dy = cos(phaseRad * 0.7f) * 0.015f * h
        val resScale = 1f + res * OBSIDIAN_RESONANCE_RADIUS_BOOST

        drawIntoCanvas { canvas ->
            // Base canvas fill with dithering enabled
            ditherPaint.color = palette.base
            ditherPaint.shader = null
            canvas.drawRect(0f, 0f, w, h, ditherPaint)

            // Secondary volumetric depth aura scaled by Play/Pause dimmer
            val dx2 = -dx * 0.7f
            val dy2 = -dy * 0.7f
            canvas.save()
            canvas.translate(dx2, dy2)
            drawRect(brush = activeOrb2, topLeft = Offset(-dx2, -dy2), alpha = glowIntensity)
            canvas.restore()

            // Primary 80% album-centered volumetric spotlight (translated, scaled +8% on resonance, dimmed in Draw phase)
            canvas.save()
            canvas.translate(cachedC1.x + dx, cachedC1.y + dy)
            canvas.scale(resScale, resScale)
            canvas.translate(-cachedC1.x, -cachedC1.y)
            drawRect(brush = activeOrb1, topLeft = Offset(-w * 0.2f, -h * 0.2f), size = androidx.compose.ui.geometry.Size(w * 1.4f, h * 1.4f), alpha = glowIntensity)
            if (res > 0.01f && activeOrb1Res != null) {
                drawRect(
                    brush = activeOrb1Res,
                    topLeft = Offset(-w * 0.2f, -h * 0.2f),
                    size = androidx.compose.ui.geometry.Size(w * 1.4f, h * 1.4f),
                    alpha = (res * OBSIDIAN_RESONANCE_CENTER_ALPHA_BOOST * glowIntensity).coerceIn(0f, 0.14f),
                )
            }
            canvas.restore()

            // Deep #070709 top status-bar & bottom controller vignette
            drawRect(brush = vignetteBrush)

            // 128x128 ALPHA_8 tiled monochrome film grain at 1.0% alpha
            canvas.drawRect(0f, 0f, w, h, grainPaint)
        }
    }
}
