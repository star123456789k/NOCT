package com.prism.music.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.anodizedSmokedObsidian
import com.prism.music.ui.theme.obsidian.obsidianDropShadow
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource

/** The backdrop that floating Smoked Obsidian glass surfaces in the current subtree sample. */
val LocalHazeState = compositionLocalOf<HazeState?> { null }

internal enum class GlassPath { LIQUID, FROSTED, SOLID }

/** Android 12: the first with hardware RenderEffect blur. */
private const val BLUR_SDK = 31

/**
 * Upper API bound for live Haze 2.0.1 backdrop capture/blur.
 * On Android 16/17+ (API 36/37) Vulkan RenderEngine with strict per-app AnonSwap/LMK limits,
 * repeated full-screen Haze GraphicsLayer captures + RenderEffect blurs rapidly inflate native
 * graphics RSS; fall back cleanly to zero-blur Anodized Smoked Obsidian.
 */
internal const val MAX_SAFE_LIVE_BLUR_SDK = 35

/** Fixed clean blur radius for floating optical glass surfaces (no user blur/frost sliders). */
internal const val LEGIBLE_BLUR_DP = 16f

internal fun isLiveBlurSdkSupported(sdk: Int): Boolean = sdk in BLUR_SDK..MAX_SAFE_LIVE_BLUR_SDK

internal fun glassPath(sdk: Int, liquid: Boolean, frosted: Boolean, haze: Boolean, refract: Boolean = true): GlassPath = when {
    !haze || !isLiveBlurSdkSupported(sdk) -> GlassPath.SOLID
    liquid && refract -> GlassPath.LIQUID
    liquid || frosted -> GlassPath.FROSTED
    else -> GlassPath.SOLID
}

internal fun glassSamplesThePage(sdk: Int, liquid: Boolean, frosted: Boolean): Boolean =
    isLiveBlurSdkSupported(sdk) && (liquid || frosted)

internal fun Modifier.glassSource(haze: HazeState, on: Boolean, background: Color): Modifier =
    if (on) hazeSource(haze).background(background) else this

internal fun hiddenByKeyboard(keyboardPx: Int, heightPx: Float): Boolean =
    keyboardPx > 0 && keyboardPx >= heightPx

/**
 * Unified **Anodized Smoked Obsidian** & **Smoked Optical Glass** surface.
 *
 * - Floating bars & sheets (`!inPage`, API 31+, `haze != null`): hardware backdrop blur + smoked obsidian veil +
 *   `0.75.dp` Top-Only Specular vertical gradient stroke (`FloatingGlass` tier) + soft drop shadow.
 * - In-page cards / fast-scroll containers / API < 31: zero-blur **Anodized Smoked Obsidian** recipe
 *   (`#1E1E24 @ 0.94f` -> `#111115 @ 0.96f` + `0.75.dp` Top-Only Specular stroke + soft drop shadow).
 * - Glass disabled: OLED-safe Level 1 (`#141417`) surface + `0.75.dp` Level 1 Top-Only Specular stroke.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    tint: Color = Color.Unspecified,
    onMedia: Boolean = false,
    elevation: Dp = 10.dp,
    inPage: Boolean = false,
    refract: Boolean = true,
    enhancedOverlay: Boolean = true,
    scrimFloor: Boolean = false,
    liveBlur: Boolean = true,
    contentAlignment: Alignment = Alignment.TopStart,
    chromeOverlay: Modifier? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val settings = LocalAppSettings.current
    val haze = LocalHazeState.current.takeUnless { inPage || !liveBlur }
    val glassOn = settings.liquidGlass || settings.frostedGlass
    val useLiveBlur = liveBlur &&
        glassOn &&
        haze != null &&
        isLiveBlurSdkSupported(Build.VERSION.SDK_INT) &&
        !settings.performanceMode &&
        !settings.performancePauses(com.prism.music.data.prefs.PerformancePart.GLASS)

    if (!glassOn) {
        val fill = when {
            tint.isSpecified && tint.alpha > 0.01f -> tint.copy(alpha = 1f)
            onMedia -> ObsidianColors.SurfaceLevel2
            else -> ObsidianColors.SurfaceLevel1
        }
        Box(
            modifier = modifier
                .clip(shape)
                .background(fill, shape)
                .obsidianSpecularStroke(shape = shape, tier = ObsidianStrokeTier.Level1),
            contentAlignment = contentAlignment,
            content = content,
        )
        return
    }

    val strokeTier = when {
        inPage -> ObsidianStrokeTier.SmokedGlass
        else -> ObsidianStrokeTier.FloatingGlass
    }

    if (useLiveBlur) {
        val smokedVeil = remember(tint, onMedia, scrimFloor) {
            when {
                tint.isSpecified && tint.alpha > 0.01f -> tint
                onMedia -> ObsidianColors.SurfaceLevel2.copy(alpha = 0.72f)
                scrimFloor -> ObsidianColors.SurfaceLevel1.copy(alpha = 0.84f)
                else -> ObsidianColors.SurfaceLevel2.copy(alpha = 0.78f)
            }
        }
        val blurStyle = remember(smokedVeil) {
            HazeBlurStyle {
                blurRadius(LEGIBLE_BLUR_DP.dp)
                noiseFactor(0f)
                colorEffects(listOf(HazeColorEffect.tint(smokedVeil)))
            }
        }
        val shadowMod = if (onMedia || elevation <= 0.dp) {
            Modifier
        } else {
            Modifier.obsidianDropShadow(shape = shape, blurRadius = 24.dp, offsetY = 8.dp)
        }
        Box(
            modifier = modifier
                .then(shadowMod)
                .clip(shape)
                .hazeBlur(
                    input = HazeInput.Backdrop(haze),
                    style = blurStyle,
                    performanceMode = HazePerformanceMode.Performance,
                )
                .then(
                    chromeOverlay ?: if (refract) {
                        Modifier.obsidianSpecularStroke(shape = shape, tier = strokeTier)
                    } else {
                        Modifier.topHairlineStroke(ObsidianColors.StrokeFloatingTop)
                    },
                ),
            contentAlignment = contentAlignment,
            content = content,
        )
    } else {
        val baseModifier = if (liveBlur && tint.isSpecified && tint.alpha > 0.01f) {
            modifier
                .then(
                    if (onMedia || elevation <= 0.dp) Modifier
                    else Modifier.obsidianDropShadow(shape = shape, blurRadius = 24.dp, offsetY = 8.dp),
                )
                .clip(shape)
                .background(tint, shape)
                .then(
                    chromeOverlay ?: if (refract) {
                        Modifier.obsidianSpecularStroke(shape = shape, tier = strokeTier)
                    } else {
                        Modifier.topHairlineStroke(ObsidianColors.StrokeSmokedTop)
                    },
                )
        } else {
            modifier
                .anodizedSmokedObsidian(
                    shape = shape,
                    withShadow = !onMedia && elevation > 0.dp,
                    floatingStroke = !inPage && refract,
                )
                .then(
                    if (!refract && chromeOverlay == null) {
                        Modifier.topHairlineStroke(ObsidianColors.StrokeSmokedTop)
                    } else {
                        chromeOverlay ?: Modifier
                    },
                )
        }
        Box(
            modifier = baseModifier,
            contentAlignment = contentAlignment,
            content = content,
        )
    }
}

private fun Modifier.topHairlineStroke(topColor: Color): Modifier = drawWithContent {
    drawContent()
    drawLine(
        color = topColor,
        start = Offset(0f, 0f),
        end = Offset(size.width, 0f),
        strokeWidth = 0.75.dp.toPx(),
    )
}
