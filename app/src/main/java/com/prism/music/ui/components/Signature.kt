package com.prism.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.prism.music.ui.theme.ArtistType
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.SignatureEffect
import com.prism.music.ui.theme.obsidian.NoctMotion
import com.prism.music.ui.theme.obsidian.rememberOsAnimatorDurationScale
import kotlinx.coroutines.delay

/** The text style for a signature at [sizeSp], with its effect (outline, glow, gradient) in the page's accent. */
@Composable
fun signatureStyle(type: ArtistType, sizeSp: Float, align: TextAlign = TextAlign.Center): TextStyle {
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val dark = LocalIsDark.current
    val density = LocalDensity.current
    // Standard is the plain headline, so it's in the font picked for Prism (#139: it was Google Sans Flex on a Pixel and
    // Android's own font elsewhere, whatever the listener had chosen). The other styles are typefaces of their own.
    val appFont = MaterialTheme.typography.headlineLarge.fontFamily
    val resolvedFamily = when {
        type.key == com.prism.music.ui.theme.ArtistTypography.standard.key && appFont != null -> appFont
        type.family == com.prism.music.ui.theme.obsidian.ObsidianFonts.EditorialSerif &&
            sizeSp < com.prism.music.ui.theme.obsidian.OBSIDIAN_EDITORIAL_SERIF_MIN_SP ->
            appFont ?: com.prism.music.ui.theme.obsidian.ObsidianFonts.PrimarySans
        else -> type.family
    }
    val base = TextStyle(
        fontFamily = resolvedFamily,
        fontWeight = type.weight,
        fontStyle = if (type.italic) FontStyle.Italic else FontStyle.Normal,
        fontSize = sizeSp.sp,
        lineHeight = (sizeSp * type.lineHeight).sp,
        letterSpacing = type.tracking.em,
        textAlign = align,
        color = ink,
        shadow = when (type.effect) {
            SignatureEffect.GLOW -> Shadow(accent.copy(alpha = 0.95f), blurRadius = sizeSp * 0.9f)
            else -> Shadow(Color.Black.copy(alpha = if (dark) 0.32f else 0f), blurRadius = 18f)
        },
        drawStyle = if (type.effect == SignatureEffect.OUTLINE) {
            Stroke(width = with(density) { (sizeSp * 0.03f).sp.toPx() }.coerceAtLeast(2f), join = StrokeJoin.Round)
        } else null,
    )
    return if (type.effect == SignatureEffect.GRADIENT) {
        // The accent, drifting a little round the color wheel.
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(accent.toArgb(), it) }
        val second = Color(ColorUtils.HSLToColor(floatArrayOf((hsl[0] + 48f) % 360f, hsl[1], (hsl[2] + if (dark) 0.08f else -0.06f).coerceIn(0.2f, 0.85f))))
        base.copy(brush = Brush.linearGradient(listOf(accent, second, ink.copy(alpha = 0.9f))))
    } else base
}

/**
 * NOCT Optical Focus Reveal for artist hero titles:
 * Permanently removes the legacy left-to-right horizontal clip wipe (which sliced letters mid-glyph)
 * and replaces it with an 80ms-staggered vertical rise (`12.dp -> 0.dp`, `alpha 0f -> 1f`, `380ms`,
 * [NoctMotion.NoctSilkEasing]) executed strictly in `graphicsLayer` (0 recompositions).
 */
@Composable
fun ArtistSignature(
    name: String,
    type: ArtistType,
    ready: Boolean,
    modifier: Modifier = Modifier,
    revealDelayMs: Int = NoctMotion.HERO_TITLE_STAGGER_MS,
    onLongPress: (() -> Unit)? = null,
) {
    val settings = LocalAppSettings.current
    val osAnimatorScale = rememberOsAnimatorDurationScale()
    val reduceMotion = NoctMotion.isMotionReduced(
        reduceMotionSetting = LocalUi.current.reduceMotion || settings.reduceMotion,
        screenTransitionsEnabled = settings.behavior.screenFades,
        animatorDurationScale = osAnimatorScale,
    )
    var scale by remember(name, type) { mutableFloatStateOf(1f) }
    var fits by remember(name, type) { mutableStateOf(false) }
    val reveal = remember(name) { Animatable(0f) }
    var revealedOnce by remember(name) { mutableStateOf(false) }
    LaunchedEffect(ready, fits, name, reduceMotion, revealDelayMs) {
        if (!ready || (!fits && !revealedOnce)) return@LaunchedEffect
        if (revealedOnce) {
            reveal.snapTo(1f)
            return@LaunchedEffect
        }
        revealedOnce = true
        if (reduceMotion) {
            reveal.animateTo(1f, tween(NoctMotion.REDUCED_FADE_MS))
        } else {
            if (revealDelayMs > 0) delay(revealDelayMs.toLong())
            reveal.animateTo(
                1f,
                tween(
                    durationMillis = NoctMotion.HERO_TITLE_MS,
                    easing = NoctMotion.NoctSilkEasing,
                ),
            )
        }
    }
    val text = if (type.caps) name.uppercase() else name
    Text(
        text,
        modifier
            .then(if (onLongPress != null) Modifier.pointerInput(onLongPress) { detectTapGestures(onLongPress = { onLongPress() }) } else Modifier)
            .graphicsLayer {
                val r = if (fits || revealedOnce) reveal.value else 0f
                alpha = r
                translationY = if (reduceMotion) 0f else (1f - r) * NoctMotion.HERO_TITLE_RISE_DP.toPx()
            },
        maxLines = 2,
        softWrap = true,
        style = signatureStyle(type, type.size * scale),
        onTextLayout = { r ->
            if ((r.hasVisualOverflow || r.lineCount > 2 || (r.lineCount == 2 && name.length < 12)) && scale > 0.45f) {
                scale *= 0.9f
            } else {
                fits = true
            }
        },
    )
}

/** A one-line sample of a signature, for the style picker. */
@Composable
fun SignatureSample(name: String, type: ArtistType, modifier: Modifier = Modifier) {
    val rawSize = (type.size * 0.62f).coerceAtMost(34f)
    val size = if (type.key == com.prism.music.ui.theme.ArtistTypography.editorial.key) {
        rawSize.coerceAtLeast(com.prism.music.ui.theme.obsidian.OBSIDIAN_EDITORIAL_SERIF_MIN_SP)
    } else {
        rawSize
    }
    Text(
        if (type.caps) name.uppercase() else name, modifier,
        style = signatureStyle(type, size, TextAlign.Start).let { if (type.effect == SignatureEffect.GLOW) it else it.copy(shadow = null) },
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}
