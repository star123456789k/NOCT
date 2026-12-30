package com.prism.music.custom.vfx

import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import com.prism.music.custom.argb
import com.prism.music.custom.moodHash01
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-canvas natural immersion readability feathering for NOCT Leica Cinema Optical VFX.
 *
 * VFX renders on the bottom-most background layer beneath album art, pure-white lyrics, and
 * controls. Rather than carving an artificial dark hole out of the center, effects fill the
 * entire canvas at their natural physical scale while applying only an ultra-gentle soft center
 * breathing feather (`>= 0.88f` at full strength) paired with `BlendMode.Screen` on wide ambient
 * washes so white lyrics stay razor-sharp without dimming the surrounding cinema atmosphere.
 */
object OpticalSpatialMask {
    const val PROTECTED_CENTER_MIN_ALPHA_FACTOR: Float = 0.88f
    private const val CENTER_X = 0.50f
    private const val CENTER_Y = 0.65f
    private const val SEMI_AXIS_X = 0.38f
    private const val SEMI_AXIS_Y = 0.22f
    private const val INNER_PLATEAU_D2 = 0.25f
    private const val OUTER_CLEAR_D2 = 1.15f

    /**
     * Returns a gentle full-canvas alpha multiplier in `[0.88f, 1.0f]` for normalized screen
     * coordinates `(xNorm, yNorm)`. With default recipe `spatialMaskStrength = 0.45f`, center
     * stays ~`0.95f` for uninterrupted full-canvas presence.
     */
    fun factor(xNorm: Float, yNorm: Float, strength: Float = 1.0f): Float {
        if (strength <= 0.001f) return 1.0f
        val dx = (xNorm - CENTER_X) / SEMI_AXIS_X
        val dy = (yNorm - CENTER_Y) / SEMI_AXIS_Y
        val dist2 = dx * dx + dy * dy
        if (dist2 >= OUTER_CLEAR_D2) return 1.0f
        val base = if (dist2 <= INNER_PLATEAU_D2) {
            PROTECTED_CENTER_MIN_ALPHA_FACTOR
        } else {
            val t = ((dist2 - INNER_PLATEAU_D2) / (OUTER_CLEAR_D2 - INNER_PLATEAU_D2)).coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            PROTECTED_CENTER_MIN_ALPHA_FACTOR + (1f - PROTECTED_CENTER_MIN_ALPHA_FACTOR) * smooth
        }
        val s = strength.coerceIn(0f, 1f)
        return if (s >= 0.999f) base else 1f - (1f - base) * s
    }

    /** NOCT v2.1 §5.2 Guardrail 2: Central artwork/lyrics/controls sanctuary max alpha (`<= 0.20f`). */
    const val PLAYER_SANCTUARY_CENTER_MAX_ALPHA: Float = 0.20f

    /** NOCT v2.1 §5.2 Guardrail 2: Unattenuated outer framing edge margin (`15%`). */
    const val PLAYER_OUTER_MARGIN_NORM: Float = 0.15f

    /**
     * NOCT v2.1 §5.2 outer-15% sanctuary alpha mask for the player atmosphere layer.
     * - Left/right outer `15%` corridors and upper crown breathe freely (`~1.0f`).
     * - Central artwork, mini-lyrics, and transport controls sanctuary is attenuated to `<= 0.20f`.
     */
    fun playerSanctuaryFactor(xNorm: Float, yNorm: Float): Float {
        val xEdge = minOf(xNorm, 1f - xNorm).coerceIn(0f, 0.5f)
        val yClamped = yNorm.coerceIn(0f, 1f)
        val xT = ((xEdge - 0.11f) / 0.10f).coerceIn(0f, 1f)
        val yTopT = ((yClamped - 0.10f) / 0.09f).coerceIn(0f, 1f)
        val yBotT = ((0.94f - yClamped) / 0.08f).coerceIn(0f, 1f)
        val smoothX = xT * xT * (3f - 2f * xT)
        val smoothTop = yTopT * yTopT * (3f - 2f * yTopT)
        val smoothBot = yBotT * yBotT * (3f - 2f * yBotT)
        val insideSanctuary = smoothX * smoothTop * smoothBot
        return (1f - (1f - PLAYER_SANCTUARY_CENTER_MAX_ALPHA) * insideSanctuary)
            .coerceIn(PLAYER_SANCTUARY_CENTER_MAX_ALPHA, 1f)
    }
}

/**
 * Zero-allocation portrait album-cover occlusion frame helper.
 *
 * On NowPlaying portrait screens (`w < h`), the opaque square album artwork occupies roughly
 * `x ∈ [0.085, 0.915]` centered vertically at `coverCenterYFraction` (typically `0.35f`, so
 * `y ∈ [0.13, 0.53]`). Optical engines use [OpticalCoverFrame] to:
 * - Frame perimeter halos, rings, vinyl grooves, orbital arcs, and electric sparks cleanly
 *   *outside* the cover's silhouette so hero visuals are never swallowed by opaque artwork.
 * - Deflect small-count hero particles (fireflies, dandelion seeds, fireworks, stars, glints,
 *   light wings, parabolic arcs) into visible sky, side gutters, and the open lower horizon.
 */
object OpticalCoverFrame {
    const val COVER_LEFT_NORM: Float = 0.085f
    const val COVER_RIGHT_NORM: Float = 0.915f
    const val COVER_HALF_W_NORM: Float = 0.415f

    fun halfHeightNorm(w: Float, h: Float): Float {
        if (w <= 1f || h <= 1f || w >= h) return 0.16f
        return ((COVER_HALF_W_NORM * w) / h).coerceIn(0.15f, 0.23f)
    }

    fun topNorm(w: Float, h: Float, coverCenterYFraction: Float = 0.35f): Float =
        (coverCenterYFraction - halfHeightNorm(w, h)).coerceIn(0.08f, 0.20f)

    fun bottomNorm(w: Float, h: Float, coverCenterYFraction: Float = 0.35f): Float =
        (coverCenterYFraction + halfHeightNorm(w, h)).coerceIn(0.45f, 0.56f)

    fun isOccludedByCover(
        xNorm: Float,
        yNorm: Float,
        w: Float,
        h: Float,
        coverCenterYFraction: Float = 0.35f,
    ): Boolean {
        if (w >= h) return false // Landscape / wide split-pane keeps cover on left side
        val top = topNorm(w, h, coverCenterYFraction)
        val bot = bottomNorm(w, h, coverCenterYFraction)
        return xNorm in COVER_LEFT_NORM..COVER_RIGHT_NORM && yNorm in top..bot
    }

    /**
     * Remaps a normalized Y coordinate that falls inside the opaque cover rectangle into either
     * the visible top crown sky (`0.02..top-0.01`) or the open lower horizon (`bot+0.015..0.90`).
     */
    fun deflectYOutsideCover(
        xNorm: Float,
        yNorm: Float,
        seedIndex: Int,
        w: Float,
        h: Float,
        coverCenterYFraction: Float = 0.35f,
        maxLowerY: Float = 0.88f,
    ): Float {
        if (!isOccludedByCover(xNorm, yNorm, w, h, coverCenterYFraction)) return yNorm
        val top = topNorm(w, h, coverCenterYFraction)
        val bot = bottomNorm(w, h, coverCenterYFraction)
        val frac = ((yNorm - top) / (bot - top).coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        return if (seedIndex % 4 == 0 && top > 0.085f) {
            0.022f + frac * (top - 0.032f).coerceAtLeast(0.04f)
        } else {
            val lowerHi = maxLowerY.coerceAtLeast(bot + 0.08f)
            (bot + 0.018f) + frac * (lowerHi - (bot + 0.018f))
        }
    }

    /**
     * Pushes a normalized X coordinate that falls inside the opaque cover rectangle smoothly into
     * the visible left or right framing corridor (`0.015..0.082` or `0.918..0.985`).
     */
    fun deflectXToSideCorridor(
        xNorm: Float,
        yNorm: Float,
        seedIndex: Int,
        w: Float,
        h: Float,
        coverCenterYFraction: Float = 0.35f,
    ): Float {
        if (!isOccludedByCover(xNorm, yNorm, w, h, coverCenterYFraction)) return xNorm
        val frac = ((xNorm - COVER_LEFT_NORM) / (COVER_RIGHT_NORM - COVER_LEFT_NORM)).coerceIn(0f, 1f)
        return if (seedIndex % 2 == 0) {
            0.016f + frac * 0.064f
        } else {
            0.920f + frac * 0.064f
        }
    }
}

/**
 * Zero-allocation 120fps Structure-of-Arrays (SOA) particle pool and pre-allocated native Canvas
 * Paint / Path / Unit-Shader / Matrix cache shared by all 6 optical physics engines.
 *
 * Every per-frame operation mutates primitive arrays in place and transforms unit-space shaders
 * with [shaderMatrix], ensuring **0 object / Path / Brush / Shader allocations** inside `onDrawBehind`.
 */
internal class OpticalParticlePool {
    companion object {
        const val MAX_STREAKS = 96
        const val MAX_BOKEH = 80
        const val MAX_TUMBLE = 48
        const val MAX_MICRO = 240
        const val MAX_DROPLETS = 32
        const val MAX_FILTER_CACHE = 160
        private const val TWO_PI = (2.0 * PI).toFloat()
    }

    // --- StreakEngine SOA state ---
    val streakX = FloatArray(MAX_STREAKS)
    val streakY = FloatArray(MAX_STREAKS)
    val streakDepth = FloatArray(MAX_STREAKS)
    val streakSpeed = FloatArray(MAX_STREAKS)
    val streakLenScale = FloatArray(MAX_STREAKS)
    val streakPhase = FloatArray(MAX_STREAKS)
    val streakColorSlot = IntArray(MAX_STREAKS)

    // --- DofBokehEngine SOA state ---
    val bokehX = FloatArray(MAX_BOKEH)
    val bokehY = FloatArray(MAX_BOKEH)
    val bokehDepth = FloatArray(MAX_BOKEH)
    val bokehSize = FloatArray(MAX_BOKEH)
    val bokehPhase = FloatArray(MAX_BOKEH)
    val bokehDrift = FloatArray(MAX_BOKEH)
    val bokehTier = IntArray(MAX_BOKEH) // 0 = far, 1 = mid, 2 = near foreground
    val bokehColorSlot = IntArray(MAX_BOKEH)

    // --- TumbleSilhouetteEngine SOA state ---
    val tumbleX = FloatArray(MAX_TUMBLE)
    val tumbleY = FloatArray(MAX_TUMBLE)
    val tumbleDepth = FloatArray(MAX_TUMBLE)
    val tumbleSize = FloatArray(MAX_TUMBLE)
    val tumbleRotDeg = FloatArray(MAX_TUMBLE)
    val tumbleRotSpeed = FloatArray(MAX_TUMBLE)
    val tumbleFlipPhase = FloatArray(MAX_TUMBLE)
    val tumbleFlipRate = FloatArray(MAX_TUMBLE)
    val tumblePhase = FloatArray(MAX_TUMBLE)
    val tumbleColorSlot = IntArray(MAX_TUMBLE)
    val tumbleForeground = IntArray(MAX_TUMBLE) // 1 = large out-of-focus foreground silhouette

    // --- High-density micro particle SOA state (Milky Way, Starfield, Sand Gust) ---
    val microX = FloatArray(MAX_MICRO)
    val microY = FloatArray(MAX_MICRO)
    val microDepth = FloatArray(MAX_MICRO)
    val microSize = FloatArray(MAX_MICRO)
    val microPhase = FloatArray(MAX_MICRO)
    val microFreq = FloatArray(MAX_MICRO)
    val microBandOffset = FloatArray(MAX_MICRO)
    val microColorSlot = IntArray(MAX_MICRO)

    // --- AnalogTextureEngine droplet trail SOA state ---
    val dropletX = FloatArray(MAX_DROPLETS)
    val dropletY = FloatArray(MAX_DROPLETS)
    val dropletSpeed = FloatArray(MAX_DROPLETS)
    val dropletSize = FloatArray(MAX_DROPLETS)
    val dropletPhase = FloatArray(MAX_DROPLETS)

    // --- Reusable native drawing objects (0 per-frame allocations) ---
    val addFillPaint: AndroidPaint = createBlendPaint(AndroidPaint.Style.FILL, additive = true)
    val screenFillPaint: AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = AndroidBlendMode.SCREEN
        } else {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
    }
    val addStrokePaint: AndroidPaint = createBlendPaint(AndroidPaint.Style.STROKE, additive = true)
    /** Soft Screen-blended stroke paint for wide Leica outer corona halation passes (zero white blowout). */
    val screenStrokePaint: AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.STROKE
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = AndroidBlendMode.SCREEN
        } else {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
    }
    val srcFillPaint: AndroidPaint = createBlendPaint(AndroidPaint.Style.FILL, additive = false)
    val srcStrokePaint: AndroidPaint = createBlendPaint(AndroidPaint.Style.STROKE, additive = false)

    val pathA: AndroidPath = AndroidPath()
    val pathB: AndroidPath = AndroidPath()
    val shaderMatrix: Matrix = Matrix()

    // --- Pre-baked unit-space shaders (transformed via shaderMatrix, 0 per-frame shader allocations) ---
    val unitSoftBokehShader: RadialGradient = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            0xFFFFFFFF.toInt(),
            0xDEFFFFFF.toInt(),
            0x78FFFFFF.toInt(),
            0x22FFFFFF.toInt(),
            0x00FFFFFF,
        ),
        floatArrayOf(0f, 0.26f, 0.56f, 0.82f, 1f),
        Shader.TileMode.CLAMP,
    )

    /** Leica cinema-lens out-of-focus bokeh disk with luminous spherical-aberration specular rim. */
    val unitLensDiskShader: RadialGradient = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            0x76FFFFFF.toInt(),
            0x86FFFFFF.toInt(),
            0xD6FFFFFF.toInt(),
            0x78FFFFFF.toInt(),
            0x00FFFFFF,
        ),
        floatArrayOf(0f, 0.56f, 0.83f, 0.93f, 1f),
        Shader.TileMode.CLAMP,
    )

    /** Razor-crisp optical pinpoint core for stars, sun glint, and specular highlights. */
    val unitPinpointShader: RadialGradient = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            0xFFFFFFFF.toInt(),
            0xEBFFFFFF.toInt(),
            0x4CFFFFFF.toInt(),
            0x00FFFFFF,
        ),
        floatArrayOf(0f, 0.22f, 0.48f, 1f),
        Shader.TileMode.CLAMP,
    )

    /** Smooth 2D-feathered volumetric beam shader (zero rectangular end-clipping for aurora, god rays, caustics). */
    val unitVolumetricBeamShader: RadialGradient = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            0xFFFFFFFF.toInt(),
            0xE0FFFFFF.toInt(),
            0x8FFFFFFF.toInt(),
            0x38FFFFFF.toInt(),
            0x0DFFFFFF.toInt(),
            0x00FFFFFF,
        ),
        floatArrayOf(0f, 0.25f, 0.52f, 0.76f, 0.91f, 1f),
        Shader.TileMode.CLAMP,
    )

    /** Soft Gaussian optical halo ring peaking at r=0.84 for lunar coronas, total eclipse rings, and water ripples. */
    val unitOpticalRingShader: RadialGradient = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            0x00FFFFFF,
            0x00FFFFFF,
            0x62FFFFFF.toInt(),
            0xF5FFFFFF.toInt(),
            0x56FFFFFF.toInt(),
            0x00FFFFFF,
        ),
        floatArrayOf(0f, 0.58f, 0.74f, 0.84f, 0.94f, 1f),
        Shader.TileMode.CLAMP,
    )

    /** Wide ultra-smooth Gaussian corona shader for Leica halation bloom behind cores, rings, and glints. */
    val unitSoftCoronaShader: RadialGradient = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            0xE6FFFFFF.toInt(),
            0x96FFFFFF.toInt(),
            0x44FFFFFF.toInt(),
            0x14FFFFFF.toInt(),
            0x00FFFFFF,
        ),
        floatArrayOf(0f, 0.22f, 0.50f, 0.78f, 1f),
        Shader.TileMode.CLAMP,
    )

    private val addXfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val screenXfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private var configuredLightSurface = false

    /** Hard per-draw alpha ceiling enforced across all 6 optical engines (v2.0 player mode = `0.25f`). */
    var maxRenderAlpha: Float = 1.0f

    /** Telemetry peak alpha observed after clamping during the most recent draw pass (0-GC). */
    var peakObservedAlpha: Float = 0f

    fun resetAlphaTelemetry() {
        peakObservedAlpha = 0f
    }

    fun clampAlpha(alpha: Float): Float {
        val cap = maxRenderAlpha.coerceIn(0f, 1f)
        val clamped = alpha.coerceIn(0f, cap)
        if (clamped > peakObservedAlpha) peakObservedAlpha = clamped
        return clamped
    }

    // Zero-boxing primitive RGB -> PorterDuffColorFilter cache (0 Integer boxing, 0 steady-state GC at 120fps)
    private val filterKeys = IntArray(MAX_FILTER_CACHE) { -1 }
    private val filterValues = arrayOfNulls<ColorFilter>(MAX_FILTER_CACHE)
    private var filterCount = 0
    private var filterEvictCursor = 0

    init {
        seedDeterministicPool()
    }

    private fun createBlendPaint(style: AndroidPaint.Style, additive: Boolean): AndroidPaint =
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            this.style = style
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            if (additive) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    blendMode = AndroidBlendMode.PLUS
                } else {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
                }
            }
        }

    fun setLightSurface(light: Boolean) {
        if (configuredLightSurface == light) return
        configuredLightSurface = light
        if (light) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                addFillPaint.blendMode = AndroidBlendMode.SRC_OVER
                addStrokePaint.blendMode = AndroidBlendMode.SRC_OVER
                screenFillPaint.blendMode = AndroidBlendMode.SRC_OVER
                screenStrokePaint.blendMode = AndroidBlendMode.SRC_OVER
            } else {
                addFillPaint.xfermode = null
                addStrokePaint.xfermode = null
                screenFillPaint.xfermode = null
                screenStrokePaint.xfermode = null
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                addFillPaint.blendMode = AndroidBlendMode.PLUS
                addStrokePaint.blendMode = AndroidBlendMode.PLUS
                screenFillPaint.blendMode = AndroidBlendMode.SCREEN
                screenStrokePaint.blendMode = AndroidBlendMode.SCREEN
            } else {
                addFillPaint.xfermode = addXfermode
                addStrokePaint.xfermode = addXfermode
                screenFillPaint.xfermode = screenXfermode
                screenStrokePaint.xfermode = screenXfermode
            }
        }
    }

    fun colorFilterFor(rgb: Int): ColorFilter {
        // Quantize to 6-bit per channel so smooth color lerps reuse cached filters (0 boxing, 0 steady-state GC)
        val q = rgb and 0xFCFCFC
        val base = (((q * 0x9E3779B1.toInt()) ushr 24) and 0xFF) % MAX_FILTER_CACHE
        var emptySlot = -1
        for (probe in 0 until 8) {
            val idx = (base + probe) % MAX_FILTER_CACHE
            val key = filterKeys[idx]
            if (key == q) {
                return filterValues[idx]!!
            }
            if (key == -1 && emptySlot == -1) {
                emptySlot = idx
            }
        }
        val created = PorterDuffColorFilter(
            argb(q, 1f),
            PorterDuff.Mode.SRC_IN,
        )
        val targetSlot = if (emptySlot != -1) {
            filterCount++
            emptySlot
        } else {
            val slot = (base + (filterEvictCursor++ and 7)) % MAX_FILTER_CACHE
            if (filterKeys[slot] == -1) filterCount++
            slot
        }
        filterKeys[targetSlot] = q
        filterValues[targetSlot] = created
        return created
    }

    fun colorFilterCacheSize(): Int = filterCount

    /**
     * Draws a zero-allocation unit radial orb (soft, lens-disk, pinpoint, or optical ring)
     * with optional elliptical squash and rotation.
     *
     * Note on Android Canvas shader local-matrix coordinate space:
     * When drawing via [nc.translate]/[nc.rotate] around `(0, 0)`, the shader's local matrix
     * MUST only scale by `(radiusX, radiusY)` (without duplicating translate/rotate), so the
     * gradient remains perfectly centered on the oval.
     */
    fun drawRadialUnit(
        nc: AndroidCanvas,
        cx: Float,
        cy: Float,
        radiusX: Float,
        radiusY: Float,
        rgb: Int,
        alpha: Float,
        shader: RadialGradient,
        paint: AndroidPaint = addFillPaint,
        rotDeg: Float = 0f,
    ) {
        val a = clampAlpha(alpha)
        if (a <= 0.004f || radiusX <= 0.4f || radiusY <= 0.4f) return
        shaderMatrix.reset()
        shaderMatrix.setScale(radiusX, radiusY)
        paint.colorFilter = colorFilterFor(rgb)
        paint.alpha = (a * 255f + 0.5f).toInt().coerceIn(1, 255)
        if (rotDeg == 0f && radiusX == radiusY) {
            shaderMatrix.postTranslate(cx, cy)
            shader.setLocalMatrix(shaderMatrix)
            paint.shader = shader
            nc.drawCircle(cx, cy, radiusX, paint)
        } else {
            shader.setLocalMatrix(shaderMatrix)
            paint.shader = shader
            nc.save()
            nc.translate(cx, cy)
            if (rotDeg != 0f) nc.rotate(rotDeg)
            nc.drawOval(-radiusX, -radiusY, radiusX, radiusY, paint)
            nc.restore()
        }
        paint.shader = null
        paint.colorFilter = null
        paint.alpha = 255
    }

    /**
     * Draws a zero-allocation 2D-feathered volumetric light beam / curtain / ray centered at
     * `(cx, cy)` with half-width `halfW`, half-length `halfL`, rotated by `angleDeg`.
     * Uses [unitVolumetricBeamShader] over an oval so BOTH lateral edges AND lengthwise tips
     * dissolve smoothly with zero hard rectangular clipping artifacts.
     */
    fun drawFeatheredBeam(
        nc: AndroidCanvas,
        cx: Float,
        cy: Float,
        halfW: Float,
        halfL: Float,
        angleDeg: Float,
        rgb: Int,
        alpha: Float,
        paint: AndroidPaint = addFillPaint,
    ) {
        val a = clampAlpha(alpha)
        if (a <= 0.004f || halfW <= 0.5f || halfL <= 0.5f) return
        shaderMatrix.reset()
        shaderMatrix.setScale(halfW, halfL)
        unitVolumetricBeamShader.setLocalMatrix(shaderMatrix)
        paint.shader = unitVolumetricBeamShader
        paint.colorFilter = colorFilterFor(rgb)
        paint.alpha = (a * 255f + 0.5f).toInt().coerceIn(1, 255)
        nc.save()
        nc.translate(cx, cy)
        if (angleDeg != 0f) nc.rotate(angleDeg)
        nc.drawOval(-halfW, -halfL, halfW, halfL, paint)
        nc.restore()
        paint.shader = null
        paint.colorFilter = null
        paint.alpha = 255
    }

    /**
     * Draws a zero-allocation Leica dual-layer optical line: wide soft Screen-blended corona halo
     * + crisp inner light core, completely eliminating raw digital vector line edges.
     */
    fun drawOpticalLine(
        nc: AndroidCanvas,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        rgb: Int,
        alpha: Float,
        strokeWidthPx: Float,
        coronaWidthMul: Float = 3.6f,
        coronaAlphaScale: Float = 0.30f,
        corePaint: AndroidPaint = addStrokePaint,
    ) {
        val a = clampAlpha(alpha)
        if (a <= 0.005f || strokeWidthPx <= 0.2f) return
        // Pass 1: Wide soft optical corona halo
        screenStrokePaint.shader = null
        screenStrokePaint.colorFilter = null
        val ca = clampAlpha(a * coronaAlphaScale)
        if (ca > 0.004f) {
            screenStrokePaint.color = argb(rgb, ca)
            screenStrokePaint.strokeWidth = strokeWidthPx * coronaWidthMul
            nc.drawLine(x0, y0, x1, y1, screenStrokePaint)
        }
        // Pass 2: Crisp luminous core
        corePaint.shader = null
        corePaint.colorFilter = null
        corePaint.color = argb(rgb, a)
        corePaint.strokeWidth = strokeWidthPx
        nc.drawLine(x0, y0, x1, y1, corePaint)
    }

    /**
     * Draws a zero-allocation Leica dual-layer optical circle ring: wide soft Screen corona halo
     * + refined inner ring core, eliminating sharp vector strokes on halos, seeds, and bubbles.
     */
    fun drawOpticalRing(
        nc: AndroidCanvas,
        cx: Float,
        cy: Float,
        radiusPx: Float,
        rgb: Int,
        alpha: Float,
        strokeWidthPx: Float,
        coronaWidthMul: Float = 3.8f,
        coronaAlphaScale: Float = 0.32f,
        corePaint: AndroidPaint = addStrokePaint,
    ) {
        val a = clampAlpha(alpha)
        if (a <= 0.005f || radiusPx <= 0.5f || strokeWidthPx <= 0.2f) return
        screenStrokePaint.shader = null
        screenStrokePaint.colorFilter = null
        val ca = clampAlpha(a * coronaAlphaScale)
        if (ca > 0.004f) {
            screenStrokePaint.color = argb(rgb, ca)
            screenStrokePaint.strokeWidth = strokeWidthPx * coronaWidthMul
            nc.drawCircle(cx, cy, radiusPx, screenStrokePaint)
        }
        corePaint.shader = null
        corePaint.colorFilter = null
        corePaint.color = argb(rgb, a)
        corePaint.strokeWidth = strokeWidthPx
        nc.drawCircle(cx, cy, radiusPx, corePaint)
    }

    /**
     * Draws a zero-allocation Leica dual-layer optical oval ring: wide soft Screen corona halo
     * + refined inner oval core, eliminating sharp digital vector lines on ripples and orbital arcs.
     */
    fun drawOpticalOval(
        nc: AndroidCanvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        rgb: Int,
        alpha: Float,
        strokeWidthPx: Float,
        coronaWidthMul: Float = 3.8f,
        coronaAlphaScale: Float = 0.32f,
        corePaint: AndroidPaint = addStrokePaint,
    ) {
        val a = clampAlpha(alpha)
        if (a <= 0.005f || strokeWidthPx <= 0.2f) return
        screenStrokePaint.shader = null
        screenStrokePaint.colorFilter = null
        val ca = clampAlpha(a * coronaAlphaScale)
        if (ca > 0.004f) {
            screenStrokePaint.color = argb(rgb, ca)
            screenStrokePaint.strokeWidth = strokeWidthPx * coronaWidthMul
            nc.drawOval(left, top, right, bottom, screenStrokePaint)
        }
        corePaint.shader = null
        corePaint.colorFilter = null
        corePaint.color = argb(rgb, a)
        corePaint.strokeWidth = strokeWidthPx
        nc.drawOval(left, top, right, bottom, corePaint)
    }

    /**
     * Draws a zero-allocation Leica dual-layer tapered cinema light streak from `(x0, y0)` (tail)
     * to `(x1, y1)` (luminous head): wide soft Screen corona pass + 4-stage crisp core filament.
     */
    fun drawTaperedStreak(
        nc: AndroidCanvas,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        rgb: Int,
        alpha: Float,
        strokeWidthPx: Float,
        paint: AndroidPaint = addStrokePaint,
    ) {
        val a = clampAlpha(alpha)
        if (a <= 0.005f || strokeWidthPx <= 0.25f) return
        val dx = x1 - x0
        val dy = y1 - y0
        val p1x = x0 + dx * 0.30f
        val p1y = y0 + dy * 0.30f
        val p2x = x0 + dx * 0.62f
        val p2y = y0 + dy * 0.62f
        val p3x = x0 + dx * 0.84f
        val p3y = y0 + dy * 0.84f

        // Pass 1: Soft Leica outer corona halation (Screen blend keeps lyrics clean)
        screenStrokePaint.shader = null
        screenStrokePaint.colorFilter = null
        val bodyCoronaA = clampAlpha(a * 0.22f)
        if (bodyCoronaA > 0.004f) {
            screenStrokePaint.color = argb(rgb, bodyCoronaA)
            screenStrokePaint.strokeWidth = strokeWidthPx * 3.1f
            nc.drawLine(p1x, p1y, x1, y1, screenStrokePaint)
        }
        val headCoronaA = clampAlpha(a * 0.30f)
        if (headCoronaA > 0.004f) {
            screenStrokePaint.color = argb(rgb, headCoronaA)
            screenStrokePaint.strokeWidth = strokeWidthPx * 4.2f
            nc.drawLine(p2x, p2y, x1, y1, screenStrokePaint)
        }

        // Pass 2: 4-stage tapered crisp optical core
        paint.shader = null
        paint.colorFilter = null
        // Gossamer tail
        paint.color = argb(rgb, clampAlpha(a * 0.18f))
        paint.strokeWidth = strokeWidthPx * 0.46f
        nc.drawLine(x0, y0, p1x, p1y, paint)
        // Lower-mid taper
        paint.color = argb(rgb, clampAlpha(a * 0.46f))
        paint.strokeWidth = strokeWidthPx * 0.72f
        nc.drawLine(p1x, p1y, p2x, p2y, paint)
        // Upper-mid luminous body
        paint.color = argb(rgb, clampAlpha(a * 0.80f))
        paint.strokeWidth = strokeWidthPx * 0.92f
        nc.drawLine(p2x, p2y, p3x, p3y, paint)
        // Razor-crisp head
        paint.color = argb(rgb, a)
        paint.strokeWidth = strokeWidthPx * 1.04f
        nc.drawLine(p3x, p3y, x1, y1, paint)
    }

    /**
     * Draws a zero-allocation Leica cinema 4-point specular diffraction glint (soft corona bloom
     * + symmetric tapered horizontal/vertical arms + Airy-disk pinpoint core).
     */
    fun drawAnamorphicGlint(
        nc: AndroidCanvas,
        cx: Float,
        cy: Float,
        armH: Float,
        armV: Float,
        rgb: Int,
        alpha: Float,
        strokeWidthPx: Float,
        strokePaint: AndroidPaint = addStrokePaint,
        fillPaint: AndroidPaint = addFillPaint,
    ) {
        val a = clampAlpha(alpha)
        if (a <= 0.01f || armH <= 1f) return
        // Soft Gaussian corona backing so glints bloom like cinema star filters, never digital crosses
        val coronaR = (armH * 0.72f).coerceAtLeast(strokeWidthPx * 3.8f)
        drawRadialUnit(nc, cx, cy, coronaR, coronaR * 0.72f, rgb, a * 0.34f, unitSoftCoronaShader, screenFillPaint)
        // Symmetric horizontal diffraction spikes tapering outward from center
        drawTaperedStreak(nc, cx - armH, cy, cx, cy, rgb, a, strokeWidthPx, strokePaint)
        drawTaperedStreak(nc, cx + armH, cy, cx, cy, rgb, a, strokeWidthPx, strokePaint)
        if (armV > 1.2f) {
            drawTaperedStreak(nc, cx, cy - armV, cx, cy, rgb, a * 0.84f, strokeWidthPx * 0.85f, strokePaint)
            drawTaperedStreak(nc, cx, cy + armV, cx, cy, rgb, a * 0.84f, strokeWidthPx * 0.85f, strokePaint)
        }
        val coreR = (armH * 0.24f).coerceAtLeast(strokeWidthPx * 1.4f)
        drawRadialUnit(nc, cx, cy, coreR, coreR, 0xFFFFFF, clampAlpha(a * 1.08f), unitPinpointShader, fillPaint)
    }

    private fun seedDeterministicPool() {
        for (i in 0 until MAX_STREAKS) {
            streakX[i] = moodHash01(i * 1973 + 11)
            streakY[i] = moodHash01(i * 9277 + 37)
            streakDepth[i] = 0.25f + moodHash01(i * 5381 + 73) * 0.75f
            streakSpeed[i] = 0.78f + moodHash01(i * 6131 + 109) * 0.48f
            streakLenScale[i] = 0.70f + moodHash01(i * 4219 + 191) * 0.65f
            streakPhase[i] = moodHash01(i * 7919 + 53) * TWO_PI
            streakColorSlot[i] = i % 3
        }
        for (i in 0 until MAX_BOKEH) {
            bokehX[i] = moodHash01(i * 2311 + 19)
            bokehY[i] = moodHash01(i * 7547 + 89)
            val roll = moodHash01(i * 3571 + 43)
            val tier = when {
                roll < 0.48f -> 0 // far
                roll < 0.84f -> 1 // mid
                else -> 2         // near foreground
            }
            bokehTier[i] = tier
            bokehDepth[i] = when (tier) {
                0 -> 0.25f + moodHash01(i * 1597 + 7) * 0.25f
                1 -> 0.55f + moodHash01(i * 1597 + 13) * 0.25f
                else -> 0.85f + moodHash01(i * 1597 + 29) * 0.15f
            }
            bokehSize[i] = 0.72f + moodHash01(i * 4813 + 61) * 0.56f
            bokehPhase[i] = moodHash01(i * 9431 + 17) * TWO_PI
            bokehDrift[i] = (moodHash01(i * 2687 + 97) - 0.5f) * 2f
            bokehColorSlot[i] = i % 3
        }
        for (i in 0 until MAX_TUMBLE) {
            tumbleX[i] = moodHash01(i * 3371 + 23)
            tumbleY[i] = moodHash01(i * 8111 + 67)
            val isFg = if (i < 4) 1 else 0
            tumbleForeground[i] = isFg
            tumbleDepth[i] = if (isFg == 1) 0.94f else 0.32f + moodHash01(i * 6421 + 19) * 0.58f
            tumbleSize[i] = 0.76f + moodHash01(i * 4999 + 83) * 0.52f
            tumbleRotDeg[i] = moodHash01(i * 1301 + 41) * 360f
            tumbleRotSpeed[i] = (moodHash01(i * 7121 + 11) - 0.5f) * 58f
            tumbleFlipPhase[i] = moodHash01(i * 5119 + 31) * TWO_PI
            tumbleFlipRate[i] = 1.15f + moodHash01(i * 2089 + 59) * 1.45f
            tumblePhase[i] = moodHash01(i * 6311 + 13) * TWO_PI
            tumbleColorSlot[i] = i % 3
        }
        for (i in 0 until MAX_MICRO) {
            microX[i] = moodHash01(i * 2903 + 7)
            microY[i] = moodHash01(i * 6733 + 53)
            microDepth[i] = 0.20f + moodHash01(i * 4129 + 19) * 0.80f
            microSize[i] = 0.65f + moodHash01(i * 8291 + 41) * 0.85f
            microPhase[i] = moodHash01(i * 5417 + 89) * TWO_PI
            microFreq[i] = 0.65f + moodHash01(i * 3671 + 13) * 2.15f
            // Gaussian-like bell spread around diagonal Milky Way axis (-1..+1)
            val u1 = moodHash01(i * 1741 + 5)
            val u2 = moodHash01(i * 9137 + 17)
            val u3 = moodHash01(i * 4507 + 31)
            microBandOffset[i] = ((u1 + u2 + u3) / 3f - 0.5f) * 2f
            microColorSlot[i] = i % 4
        }
        for (i in 0 until MAX_DROPLETS) {
            // Place primarily near left & right margins for glass edge refraction
            val side = if (i % 2 == 0) 0f else 1f
            val inset = 0.02f + moodHash01(i * 3191 + 13) * 0.16f
            dropletX[i] = if (side == 0f) inset else (1f - inset)
            dropletY[i] = moodHash01(i * 7417 + 29)
            dropletSpeed[i] = 0.035f + moodHash01(i * 5237 + 47) * 0.065f
            dropletSize[i] = 0.70f + moodHash01(i * 2819 + 71) * 0.75f
            dropletPhase[i] = moodHash01(i * 6043 + 11) * TWO_PI
        }
    }
}

/**
 * Helper to compute deterministic wrapped fractional progress in `[0, 1)` with zero allocations.
 */
internal fun wrap01(v: Float): Float {
    val r = v % 1f
    return if (r < 0f) r + 1f else r
}

/**
 * Smooth 3-color palette selector using a primitive slot index.
 */
internal fun pickColor3(slot: Int, c0: Int, c1: Int, c2: Int): Int = when (slot % 3) {
    0 -> c0
    1 -> c1
    else -> c2
}

/**
 * Computes normalized angle unit vector components `(dx, dy)` in screen coordinates
 * where `0°` = straight down, positive angle tilts toward bottom-left (natural wind slant).
 */
internal fun angleDownDx(angleDeg: Float): Float = -sin(angleDeg * (PI.toFloat() / 180f))
internal fun angleDownDy(angleDeg: Float): Float = cos(angleDeg * (PI.toFloat() / 180f))
