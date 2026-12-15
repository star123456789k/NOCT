package com.prism.music.ui.theme.obsidian

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Immutable 2-orb ambient mood palette extracted from track artwork.
 *
 * Designed for 120fps zero-recomposition rendering in [ObsidianBackdrop] and smooth 650ms
 * track-transition interpolation via [rememberAnimatedObsidianMoodPalette].
 */
@Immutable
data class ObsidianMoodPalette(
    val base: Color,
    val orb1Color: Color,
    val orb1AlphaCenter: Float,
    val orb1AlphaMid: Float,
    val orb1MidStop: Float,
    val orb1CenterX: Float,
    val orb1CenterY: Float,
    val orb1RadiusFraction: Float,
    val orb2Color: Color,
    val orb2AlphaCenter: Float,
    val orb2CenterX: Float,
    val orb2CenterY: Float,
    val orb2RadiusFraction: Float,
    val accent: Color,
    val isTitaniumMoonlight: Boolean = false,
) {
    companion object {
        /**
         * Achromatic / monochrome fallback preset: 「Titanium Moonlight」.
         *
         * - Base: `#08080B`
         * - Orb 1: Cool Platinum `#AAB6C8` (`0.17f -> 0.06f@55% -> 0.00f`, center `(0.5f, 0.32f)`, radius width 95%)
         * - Orb 2: Deep Midnight Slate `#232C3B` (`0.32f -> 0.00f`, center `(0.85f, 0.78f)`, radius width 110%)
         */
        val TitaniumMoonlight = ObsidianMoodPalette(
            base = Color(0xFF08080B),
            orb1Color = Color(0xFFAAB6C8),
            orb1AlphaCenter = 0.17f,
            orb1AlphaMid = 0.06f,
            orb1MidStop = 0.55f,
            orb1CenterX = 0.50f,
            orb1CenterY = 0.32f,
            orb1RadiusFraction = 0.95f,
            orb2Color = Color(0xFF232C3B),
            orb2AlphaCenter = 0.32f,
            orb2CenterX = 0.85f,
            orb2CenterY = 0.78f,
            orb2RadiusFraction = 1.10f,
            accent = Color(0xFFAAB6C8),
            isTitaniumMoonlight = true,
        )
    }
}

/**
 * Dynamic color extraction pipeline with Muddy Zone rejection, safe HSL clamping,
 * Titanium Moonlight achromatic fallback, and `LruCache<String, ObsidianMoodPalette>` memoization.
 */
object ObsidianMoodExtractor {
    private const val ANALYSIS_SIZE_PX = 64
    private const val CACHE_MAX_ENTRIES = 96
    private const val MIN_SATURATION_ACHROMATIC = 0.12f
    private const val MIN_SATURATED_PIXEL_RATIO = 0.05f
    private const val MUDDY_HUE_MIN = 25f
    private const val MUDDY_HUE_MAX = 85f
    private const val MUDDY_MIN_SATURATION = 0.42f
    private const val MUDDY_MIN_LIGHTNESS = 0.35f
    private const val CLAMP_SAT_MIN = 0.45f
    private const val CLAMP_SAT_MAX = 0.75f
    private const val CLAMP_LIGHT_MIN = 0.32f
    private const val CLAMP_LIGHT_MAX = 0.50f

    private val cache = object : LruCache<String, ObsidianMoodPalette>(CACHE_MAX_ENTRIES) {}

    fun getCached(key: String): ObsidianMoodPalette? = synchronized(cache) { cache.get(key) }

    fun putCached(key: String, palette: ObsidianMoodPalette) {
        synchronized(cache) { cache.put(key, palette) }
    }

    fun clearCache() {
        synchronized(cache) { cache.evictAll() }
    }

    /**
     * Muddy Zone rejection: Hue ∈ [25°, 85°] with Saturation < 0.42 or Lightness < 0.35.
     */
    fun isMuddyZone(hue: Float, saturation: Float, lightness: Float): Boolean {
        val h = ((hue % 360f) + 360f) % 360f
        return h in MUDDY_HUE_MIN..MUDDY_HUE_MAX &&
            (saturation < MUDDY_MIN_SATURATION || lightness < MUDDY_MIN_LIGHTNESS)
    }

    /**
     * Returns true if the candidate color is achromatic (`S < 0.12`) or inside the Muddy Zone.
     */
    fun isRejectedColor(argb: Int): Boolean {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(argb or (0xFF shl 24), hsl)
        if (hsl[1] < MIN_SATURATION_ACHROMATIC) return true
        return isMuddyZone(hsl[0], hsl[1], hsl[2])
    }

    /**
     * Clamps surviving color into the safe cinematic OLED envelope:
     * `Saturation ∈ [0.45, 0.75]`, `Lightness ∈ [0.32, 0.50]`.
     */
    fun clampSurvivingColor(argb: Int): Color {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(argb or (0xFF shl 24), hsl)
        val clamped = floatArrayOf(
            hsl[0],
            hsl[1].coerceIn(CLAMP_SAT_MIN, CLAMP_SAT_MAX),
            hsl[2].coerceIn(CLAMP_LIGHT_MIN, CLAMP_LIGHT_MAX),
        )
        return Color(ColorUtils.HSLToColor(clamped))
    }

    /**
     * Pure deterministic extraction from ordered swatch RGB candidates.
     * Priority order strictly excludes `dominantSwatch`:
     * `vibrantSwatch` > `lightVibrantSwatch` > `darkVibrantSwatch` > `mutedSwatch`.
     */
    fun extractFromSwatchRgb(
        vibrantRgb: Int?,
        lightVibrantRgb: Int?,
        darkVibrantRgb: Int?,
        mutedRgb: Int?,
        saturatedPixelRatio: Float = 1f,
    ): ObsidianMoodPalette {
        if (saturatedPixelRatio < MIN_SATURATED_PIXEL_RATIO) {
            return ObsidianMoodPalette.TitaniumMoonlight
        }

        val orderedCandidates = listOfNotNull(
            vibrantRgb,
            lightVibrantRgb,
            darkVibrantRgb,
            mutedRgb,
        )

        val surviving = orderedCandidates.filterNot(::isRejectedColor)
        if (surviving.isEmpty()) {
            return ObsidianMoodPalette.TitaniumMoonlight
        }

        val primaryColor = clampSurvivingColor(surviving.first())
        val secondarySource = surviving.drop(1).firstOrNull { candidate ->
            hueDistance(surviving.first(), candidate) >= 18f
        }
        val secondaryColor = if (secondarySource != null) {
            clampSurvivingColor(secondarySource)
        } else {
            deriveSecondaryOrbColor(primaryColor)
        }

        return ObsidianMoodPalette(
            base = Color(0xFF09090B),
            orb1Color = primaryColor,
            orb1AlphaCenter = 0.24f,
            orb1AlphaMid = 0.08f,
            orb1MidStop = 0.55f,
            orb1CenterX = 0.50f,
            orb1CenterY = 0.30f,
            orb1RadiusFraction = 0.95f,
            orb2Color = secondaryColor,
            orb2AlphaCenter = 0.28f,
            orb2CenterX = 0.84f,
            orb2CenterY = 0.78f,
            orb2RadiusFraction = 1.10f,
            accent = primaryColor,
            isTitaniumMoonlight = false,
        )
    }

    /**
     * Analyzes a bitmap downsampled to 64×64 on [Dispatchers.Default].
     */
    suspend fun extractFromBitmap(
        bitmap: Bitmap,
        cacheKey: String? = null,
    ): ObsidianMoodPalette {
        if (cacheKey != null) {
            getCached(cacheKey)?.let { return it }
        }
        val extracted = withContext(Dispatchers.Default) {
            extractFromBitmapSync(bitmap)
        }
        if (cacheKey != null) {
            putCached(cacheKey, extracted)
        }
        return extracted
    }

    /**
     * Synchronous 64×64 bitmap extraction (must be invoked off the main thread).
     */
    fun extractFromBitmapSync(bitmap: Bitmap): ObsidianMoodPalette {
        val scaled = if (bitmap.width > ANALYSIS_SIZE_PX || bitmap.height > ANALYSIS_SIZE_PX) {
            Bitmap.createScaledBitmap(bitmap, ANALYSIS_SIZE_PX, ANALYSIS_SIZE_PX, true)
        } else {
            bitmap
        }
        val createdScaled = scaled !== bitmap
        return try {
            val saturatedRatio = measureSaturatedPixelRatio(scaled)
            if (saturatedRatio < MIN_SATURATED_PIXEL_RATIO) {
                return ObsidianMoodPalette.TitaniumMoonlight
            }
            val palette = Palette.from(scaled)
                .clearFilters()
                .maximumColorCount(16)
                .generate()

            extractFromSwatchRgb(
                vibrantRgb = palette.vibrantSwatch?.rgb,
                lightVibrantRgb = palette.lightVibrantSwatch?.rgb,
                darkVibrantRgb = palette.darkVibrantSwatch?.rgb,
                mutedRgb = palette.mutedSwatch?.rgb,
                saturatedPixelRatio = saturatedRatio,
            )
        } finally {
            if (createdScaled) {
                scaled.recycle()
            }
        }
    }

    /**
     * Loads the artwork URL at 64×64 via Coil and computes + caches its [ObsidianMoodPalette]
     * asynchronously on [Dispatchers.Default].
     */
    suspend fun extractFromUrl(
        context: Context,
        url: String?,
        imageLoader: ImageLoader = SingletonImageLoader.get(context),
    ): ObsidianMoodPalette {
        if (url.isNullOrBlank()) return ObsidianMoodPalette.TitaniumMoonlight
        getCached(url)?.let { return it }

        val palette = withContext(Dispatchers.Default) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .size(ANALYSIS_SIZE_PX, ANALYSIS_SIZE_PX)
                    .scale(Scale.FILL)
                    .allowHardware(false)
                    .build()
                val result = imageLoader.execute(request) as? SuccessResult ?: return@runCatching ObsidianMoodPalette.TitaniumMoonlight
                val bmp = result.image.toBitmap(ANALYSIS_SIZE_PX, ANALYSIS_SIZE_PX)
                extractFromBitmapSync(bmp)
            }.getOrDefault(ObsidianMoodPalette.TitaniumMoonlight)
        }
        putCached(url, palette)
        return palette
    }

    private fun measureSaturatedPixelRatio(bitmap: Bitmap): Float {
        val w = bitmap.width
        val h = bitmap.height
        val total = w * h
        if (total <= 0) return 0f
        val pixels = IntArray(total)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val hsl = FloatArray(3)
        var saturatedCount = 0
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha < 128) continue
            ColorUtils.colorToHSL(pixel, hsl)
            if (hsl[1] >= MIN_SATURATION_ACHROMATIC && hsl[2] in 0.08f..0.94f) {
                saturatedCount++
            }
        }
        return saturatedCount.toFloat() / total.toFloat()
    }

    private fun hueDistance(argbA: Int, argbB: Int): Float {
        val hslA = FloatArray(3)
        val hslB = FloatArray(3)
        ColorUtils.colorToHSL(argbA or (0xFF shl 24), hslA)
        ColorUtils.colorToHSL(argbB or (0xFF shl 24), hslB)
        val diff = kotlin.math.abs(hslA[0] - hslB[0])
        return minOf(diff, 360f - diff)
    }

    private fun deriveSecondaryOrbColor(primary: Color): Color {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(primary.toArgb(), hsl)
        val shiftedHue = (hsl[0] + 28f) % 360f
        val secondarySat = (hsl[1] * 0.82f).coerceIn(CLAMP_SAT_MIN, CLAMP_SAT_MAX)
        val secondaryLight = (hsl[2] * 0.78f).coerceIn(CLAMP_LIGHT_MIN, CLAMP_LIGHT_MAX)
        return Color(ColorUtils.HSLToColor(floatArrayOf(shiftedHue, secondarySat, secondaryLight)))
    }
}

/**
 * Asynchronously resolves and caches the [ObsidianMoodPalette] for [artworkUrl].
 */
@Composable
fun rememberObsidianMoodPalette(artworkUrl: String?): ObsidianMoodPalette {
    val context = LocalContext.current
    var palette by remember(artworkUrl) {
        mutableStateOf(
            artworkUrl?.let { ObsidianMoodExtractor.getCached(it) }
                ?: ObsidianMoodPalette.TitaniumMoonlight,
        )
    }
    LaunchedEffect(artworkUrl, context) {
        palette = ObsidianMoodExtractor.extractFromUrl(context, artworkUrl)
    }
    return palette
}

/**
 * Smoothly interpolates [target] palette across track transitions using
 * `tween(650, easing = FastOutSlowInEasing)`.
 */
@Composable
fun rememberAnimatedObsidianMoodPalette(target: ObsidianMoodPalette): ObsidianMoodPalette {
    val spec = remember { tween<Color>(durationMillis = 650, easing = FastOutSlowInEasing) }
    val base by animateColorAsState(target.base, spec, label = "obsidian_base")
    val orb1 by animateColorAsState(target.orb1Color, spec, label = "obsidian_orb1")
    val orb2 by animateColorAsState(target.orb2Color, spec, label = "obsidian_orb2")
    val accent by animateColorAsState(target.accent, spec, label = "obsidian_accent")
    return remember(base, orb1, orb2, accent, target) {
        target.copy(
            base = base,
            orb1Color = orb1,
            orb2Color = orb2,
            accent = accent,
        )
    }
}
