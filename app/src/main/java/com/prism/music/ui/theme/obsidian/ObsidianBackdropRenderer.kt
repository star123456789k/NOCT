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

/**
 * Single-pass AGSL shader for API 33+ (Android 13+):
 * Computes [Base Canvas + 2-Orb radial blending + 2% mathematical hash monochrome film grain]
 * in a single fragment pass (1 overdraw, zero OLED color banding).
 */
internal const val OBSIDIAN_BACKDROP_AGSL = """
uniform float2 uResolution;
uniform half4 uBaseColor;
uniform half4 uOrb1Color;
uniform float4 uOrb1Geom;      // xy = center UV, z = radius width fraction, w = drift phase
uniform float3 uOrb1Curve;     // x = alphaCenter, y = alphaMid, z = midStop (0.55)
uniform half4 uOrb2Color;
uniform float4 uOrb2Geom;      // xy = center UV, z = radius width fraction, w = alphaCenter
uniform float uGrainStrength;  // 0.02

half filmGrain(float2 p) {
    float n = fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453123);
    return half((n - 0.5) * 2.0 * uGrainStrength);
}

half4 main(float2 fragCoord) {
    float w = max(uResolution.x, 1.0);
    float h = max(uResolution.y, 1.0);
    float phase = uOrb1Geom.w;
    float driftX = sin(phase) * 0.025;
    float driftY = cos(phase * 0.7) * 0.018;

    // Orb 1: 3-stop smooth radial falloff (alphaCenter -> alphaMid @ midStop -> 0.0)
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

    // Orb 2: 2-stop smooth radial falloff (alphaCenter -> 0.0)
    float2 c2 = float2((uOrb2Geom.x - driftX * 0.8) * w, (uOrb2Geom.y - driftY * 0.8) * h);
    float r2 = max(uOrb2Geom.z * w, 1.0);
    float d2 = clamp(length(fragCoord - c2) / r2, 0.0, 1.0);
    float a2 = mix(uOrb2Geom.w, 0.0, smoothstep(0.0, 1.0, d2));

    half3 rgb = uBaseColor.rgb;
    rgb = mix(rgb, uOrb1Color.rgb, half(a1));
    rgb = mix(rgb, uOrb2Color.rgb, half(a2));

    // 2% monochrome mathematical hash film grain to eliminate 8-bit OLED banding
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

/**
 * 120fps single-pass cinematic obsidian ambient backdrop.
 *
 * - **API 33+ (Android 13+):** Renders `[Base Canvas + 2-Orb radial blending + 2% hash film grain]`
 *   inside a single AGSL [RuntimeShader] pass (1 overdraw, zero banding).
 * - **API < 33:** Uses [Modifier.drawWithCache] with 2-Orb [Brush.radialGradient] + tiled 128×128
 *   `ALPHA_8` monochrome noise (`ImageShader(TileMode.Repeated)`) at `alpha = 0.022f` with
 *   `Paint.isDither = true`.
 * - **Phase Skipping:** [driftPhase] is read strictly inside the draw phase (`onDrawBehind`),
 *   causing 0 recompositions during continuous animation.
 */
@Composable
fun ObsidianBackdrop(
    palette: ObsidianMoodPalette = ObsidianTheme.mood,
    driftPhase: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    val drawModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        modifier.obsidianBackdropAgsl(palette = palette, driftPhase = driftPhase)
    } else {
        modifier.obsidianBackdropLegacy(palette = palette, driftPhase = driftPhase)
    }
    Box(modifier = drawModifier)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.obsidianBackdropAgsl(
    palette: ObsidianMoodPalette,
    driftPhase: () -> Float,
): Modifier {
    val shader = remember { RuntimeShader(OBSIDIAN_BACKDROP_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }
    return drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        onDrawBehind {
            val phaseRad = driftPhase() * 2f * PI.toFloat()
            shader.setFloatUniform("uResolution", w, h)
            shader.setFloatUniform(
                "uBaseColor",
                palette.base.red,
                palette.base.green,
                palette.base.blue,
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
                palette.orb1RadiusFraction,
                phaseRad,
            )
            shader.setFloatUniform(
                "uOrb1Curve",
                palette.orb1AlphaCenter,
                palette.orb1AlphaMid,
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
                palette.orb2RadiusFraction,
                palette.orb2AlphaCenter,
            )
            shader.setFloatUniform("uGrainStrength", 0.02f)
            drawRect(brush = brush)
        }
    }
}

private fun Modifier.obsidianBackdropLegacy(
    palette: ObsidianMoodPalette,
    driftPhase: () -> Float,
): Modifier = drawWithCache {
    val w = size.width.coerceAtLeast(1f)
    val h = size.height.coerceAtLeast(1f)
    val r1 = (palette.orb1RadiusFraction * w).coerceAtLeast(1f)
    val r2 = (palette.orb2RadiusFraction * w).coerceAtLeast(1f)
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
        alpha = 0.022f
        shader = noiseShader
        asFrameworkPaint().isDither = true
    }

    val baseC1 = Offset(palette.orb1CenterX * w, palette.orb1CenterY * h)
    val baseC2 = Offset(palette.orb2CenterX * w, palette.orb2CenterY * h)
    val orb1Brush = Brush.radialGradient(
        colorStops = arrayOf(
            0.00f to palette.orb1Color.copy(alpha = palette.orb1AlphaCenter),
            palette.orb1MidStop to palette.orb1Color.copy(alpha = palette.orb1AlphaMid),
            1.00f to Color.Transparent,
        ),
        center = baseC1,
        radius = r1,
    )
    val orb2Brush = Brush.radialGradient(
        colorStops = arrayOf(
            0.00f to palette.orb2Color.copy(alpha = palette.orb2AlphaCenter),
            1.00f to Color.Transparent,
        ),
        center = baseC2,
        radius = r2,
    )

    onDrawBehind {
        val phaseRad = driftPhase() * 2f * PI.toFloat()
        val dx = sin(phaseRad) * 0.025f * w
        val dy = cos(phaseRad * 0.7f) * 0.018f * h

        drawIntoCanvas { canvas ->
            // Base canvas fill with dithering enabled
            ditherPaint.color = palette.base
            ditherPaint.shader = null
            canvas.drawRect(0f, 0f, w, h, ditherPaint)

            // Orb 1 radial blend (translated for zero per-frame Brush allocation)
            canvas.save()
            canvas.translate(dx, dy)
            drawRect(brush = orb1Brush, topLeft = Offset(-dx, -dy))
            canvas.restore()

            // Orb 2 radial blend
            val dx2 = -dx * 0.8f
            val dy2 = -dy * 0.8f
            canvas.save()
            canvas.translate(dx2, dy2)
            drawRect(brush = orb2Brush, topLeft = Offset(-dx2, -dy2))
            canvas.restore()

            // 128x128 ALPHA_8 tiled monochrome film grain at 2.2% alpha
            canvas.drawRect(0f, 0f, w, h, grainPaint)
        }
    }
}
