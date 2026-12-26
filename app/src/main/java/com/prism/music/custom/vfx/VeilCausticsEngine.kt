package com.prism.music.custom.vfx

import android.graphics.Canvas as AndroidCanvas
import com.prism.music.custom.argb
import com.prism.music.custom.lerpRgb
import com.prism.music.custom.moodHash01
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Optical Engine 3: [VeilCausticsEngine]
 *
 * Volumetric atmospheric light veils, fluid curtains, refractions, and ripples (0 allocations):
 * - Volumetric fluted Aurora curtains in emerald / cyan / violet across upper sky
 * - Majestic deep-cobalt & teal Ocean silk wave bands breathing on a 6~8s tide cycle
 * - Low-lying Morning Mist, icy Blizzard top wind-mist, and rising Winter breath mist
 * - Heavy charcoal-slate Thunderclouds, fast dark-navy Storm clouds, thin Blue Sky cirrus, Cosmos nebula
 * - Top-down refracted Underwater Caustics (zero jellyfish!)
 * - Ultra-fine silver elliptical Concentric Ripples (Lake Ripple)
 * - Soft top-edge Vertical Lavender Drapes (Wisteria)
 * - Atmospheric refractive Heat Shimmer (Summer / Desert) & defocused edge Bamboo Silhouettes
 */
internal object VeilCausticsEngine {
    private const val TWO_PI = (2.0 * PI).toFloat()

    fun draw(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float = 0.35f,
    ) {
        if (vis <= 0.005f) return
        when (cfg.mode) {
            VeilMode.AURORA_CURTAIN -> drawAuroraCurtain(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
            VeilMode.OCEAN_SILK_VEIL -> drawOceanSilkVeil(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
            VeilMode.MIST_DRIFT -> drawMistDrift(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            VeilMode.CLOUD_STRATA -> drawCloudStrata(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
            VeilMode.UNDERWATER_CAUSTICS -> drawUnderwaterCaustics(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
            VeilMode.CONCENTRIC_RIPPLES -> drawConcentricRipples(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            VeilMode.VERTICAL_DRAPES -> drawVerticalDrapes(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            VeilMode.HEAT_SHIMMER -> drawHeatShimmer(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            VeilMode.BAMBOO_EDGE_SILHOUETTE -> drawBambooEdgeSilhouettes(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            VeilMode.HORIZON_GRADIENT -> drawHorizonGradient(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
            VeilMode.EDGE_VIGNETTE -> drawEdgeVignette(nc, w, h, d, t, vis, cfg, pool)
            VeilMode.PRISM_LIGHT_LEAK -> drawPrismLightLeak(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            VeilMode.STEAM_WISPS -> drawSteamWisps(nc, w, h, d, t, vis, maskStrength, cfg, pool)
        }
    }

    private fun drawAuroraCurtain(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Volumetric fluted emerald -> cyan -> violet northern lights curtains framing top crown, side corridors & lower cover horizon
        val fillP = pool.addFillPaint
        val ribbonColumns = 22
        val colW = w / ribbonColumns
        val baseTop = h * cfg.yStartNorm.coerceAtMost(0.05f)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        val targetEnd = maxOf(cfg.yEndNorm, coverBot + 0.16f)
        val maxH = h * (targetEnd - cfg.yStartNorm.coerceAtMost(0.05f)).coerceAtLeast(0.42f)
        val audioLift = 1f + rms * 0.22f

        for (i in 0 until ribbonColumns) {
            val u = (i + 0.5f) / ribbonColumns
            val isSideFlank = (u < 0.22f || u > 0.78f)
            // Triple-harmonic magnetic curtain undulation for authentic fluted aurora folds
            val fold1 = sin(u * 4.8f + t * cfg.speed * 1.15f)
            val fold2 = cos(u * 8.6f - t * cfg.speed * 0.82f + 1.3f)
            val fold3 = sin(u * 14.2f + t * cfg.speed * 1.65f + 0.7f)
            val intensity = (0.36f + 0.64f * ((fold1 * 0.50f + fold2 * 0.34f + fold3 * 0.16f + 1f) * 0.5f))
            // Side curtain folds cascade dramatically down flanking both sides of the album cover
            val flankScale = if (isSideFlank) 1.20f else 0.96f
            val curHeight = maxH * (0.64f + 0.36f * intensity) * flankScale * audioLift
            val cy = baseTop + curHeight * 0.45f + fold1 * 15f * d
            val cx = u * w + fold2 * 11f * d
            val mask = OpticalSpatialMask.factor(u, (cy / h).coerceIn(0f, 1f), maskStrength)
            val alpha = (cfg.peakAlpha * (if (isSideFlank) 0.76f else 0.58f) * intensity * vis * mask).coerceIn(0f, 0.46f)
            if (alpha <= 0.008f) continue

            // Blend emerald (ionized lower curtain) -> cyan (body) -> violet (upper atmospheric crown)
            val colorPhase = ((u + sin(t * 0.22f + u * 2.6f) * 0.25f) % 1f + 1f) % 1f
            val bodyRgb = if (colorPhase < 0.5f) {
                lerpRgb(cfg.primaryRgb, cfg.secondaryRgb, colorPhase * 2f)
            } else {
                lerpRgb(cfg.secondaryRgb, cfg.tertiaryRgb, (colorPhase - 0.5f) * 2f)
            }
            val upperVioletRgb = lerpRgb(bodyRgb, cfg.tertiaryRgb, 0.52f)
            val lowerEmeraldRgb = lerpRgb(bodyRgb, cfg.primaryRgb, 0.48f)

            // Primary fluted volumetric aurora ray (2D feathered, zero hard clipping edges)
            pool.drawFeatheredBeam(
                nc = nc,
                cx = cx,
                cy = cy,
                halfW = colW * 1.65f,
                halfL = curHeight * 0.56f,
                angleDeg = fold2 * 6.5f,
                rgb = bodyRgb,
                alpha = alpha,
                paint = fillP,
            )
            // Upper violet-cyan atmospheric crown peeking vividly above the cover
            pool.drawRadialUnit(
                nc = nc,
                cx = cx,
                cy = h * 0.052f + fold1 * 6f * d,
                radiusX = colW * 1.75f,
                radiusY = h * 0.075f,
                rgb = lerpRgb(upperVioletRgb, 0xFFFFFF, 0.16f),
                alpha = alpha * 0.70f,
                shader = pool.unitSoftBokehShader,
                paint = fillP,
            )
            // Bright ionized lower aurora curtain edge emerging cleanly below the album cover
            val lowerFringeY = maxOf(cy + curHeight * 0.30f, h * (coverBot + 0.03f))
            val fringeMask = OpticalSpatialMask.factor(u, (lowerFringeY / h).coerceIn(0f, 1f), maskStrength)
            pool.drawRadialUnit(
                nc = nc,
                cx = cx,
                cy = lowerFringeY,
                radiusX = colW * 1.55f,
                radiusY = curHeight * 0.13f,
                rgb = lerpRgb(lowerEmeraldRgb, 0xFFFFFF, 0.24f),
                alpha = alpha * 0.72f * fringeMask,
                shader = pool.unitSoftBokehShader,
                paint = fillP,
            )
        }
    }

    private fun drawOceanSilkVeil(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Majestic slow deep-cobalt & teal silk waves breathing on a 6~8s ebb-and-flow cycle
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val path = pool.pathA
        val crestPath = pool.pathB
        val layers = cfg.layerCount.coerceIn(2, 4)
        val tidePhase = TWO_PI * (t / cfg.cycleSec.coerceAtLeast(4f))
        val tideLift = sin(tidePhase) * 18f * d * (1f + bassBounce * 0.15f)
        val step = (w / 14f).coerceAtLeast(20f)

        for (layer in 0 until layers) {
            val frac = layer.toFloat() / (layers - 1).coerceAtLeast(1)
            val baseYNorm = cfg.yStartNorm + frac * (cfg.yEndNorm - cfg.yStartNorm)
            val baseY = h * baseYNorm + tideLift * (0.65f + 0.35f * frac)
            val amp = (10f + layer * 4.5f) * d * (1f + rms * 0.16f)
            val freq = 1.15f + layer * 0.30f
            val shift = t * cfg.speed * (0.85f + layer * 0.24f) + layer * 1.7f

            path.rewind()
            crestPath.rewind()
            path.moveTo(0f, h)
            path.lineTo(0f, baseY)
            var x = 0f
            var first = true
            while (x <= w + step) {
                val u = x / w.coerceAtLeast(1f)
                val y = baseY +
                    sin(u * TWO_PI * freq + shift) * amp +
                    cos(u * TWO_PI * (freq * 0.55f) - shift * 0.6f) * (amp * 0.42f)
                path.lineTo(x, y)
                if (first) {
                    crestPath.moveTo(x, y)
                    first = false
                } else {
                    crestPath.lineTo(x, y)
                }
                x += step
            }
            path.lineTo(w, h)
            path.close()

            val mask = OpticalSpatialMask.factor(0.50f, baseYNorm, maskStrength)
            val breathe = 0.78f + 0.22f * sin(tidePhase + layer * 0.9f)
            val rgb = pickColor3(layer, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val fillA = (cfg.peakAlpha * (0.40f + 0.22f * frac) * breathe * vis * mask).coerceIn(0f, 0.34f)

            val screenFillP = pool.screenFillPaint
            screenFillP.shader = null
            screenFillP.colorFilter = null
            screenFillP.color = argb(rgb, pool.clampAlpha(fillA))
            nc.drawPath(path, screenFillP)

            // Multi-pass Leica silk sheen: wide soft Screen under-crest corona + refined silver-cyan crest core
            val crestA = (cfg.peakAlpha * 0.76f * breathe * vis * mask).coerceIn(0f, 0.48f)
            val crestRgb = lerpRgb(rgb, 0xE0F2FE, 0.46f)
            val screenStrokeP = pool.screenStrokePaint
            screenStrokeP.shader = null
            screenStrokeP.colorFilter = null
            screenStrokeP.strokeWidth = (6.2f + 2.0f * frac) * d
            screenStrokeP.color = argb(rgb, pool.clampAlpha(crestA * 0.34f))
            nc.drawPath(crestPath, screenStrokeP)
            strokeP.shader = null
            strokeP.colorFilter = null
            strokeP.strokeWidth = (1.15f + 0.40f * frac) * d
            strokeP.color = argb(crestRgb, pool.clampAlpha(crestA))
            nc.drawPath(crestPath, strokeP)

            // Delicate moonlit foam-glint shimmer riding along wave crest peaks
            for (g in 0 until 4) {
                val gu = (0.12f + g * 0.25f + sin(t * 0.25f + layer + g) * 0.06f).coerceIn(0.04f, 0.96f)
                val gy = baseY +
                    sin(gu * TWO_PI * freq + shift) * amp +
                    cos(gu * TWO_PI * (freq * 0.55f) - shift * 0.6f) * (amp * 0.42f)
                val glint = 0.35f + 0.65f * ((sin(t * 2.1f + g * 1.9f + layer * 2.3f) + 1f) * 0.5f)
                if (glint > 0.65f) {
                    val gxMask = OpticalSpatialMask.factor(gu, (gy / h).coerceIn(0f, 1f), maskStrength)
                    pool.drawRadialUnit(nc, gu * w, gy, (10f + 6f * frac) * d, 2.2f * d, 0xE0F2FE, crestA * glint * 0.72f * gxMask, pool.unitPinpointShader, fillP)
                }
            }
        }
    }

    private fun drawMistDrift(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
    ) {
        val fillP = pool.screenFillPaint
        // Optional faint platinum dawn glow at top (Morning Mist)
        if (cfg.topDawnGlowRgb != 0 && cfg.topDawnGlowAlpha > 0.005f) {
            val dawnA = (cfg.topDawnGlowAlpha * (0.88f + 0.12f * sin(t * 0.45f)) * vis).coerceIn(0f, 0.42f)
            pool.drawRadialUnit(
                nc = nc,
                cx = w * 0.50f,
                cy = h * 0.06f,
                radiusX = w * 0.78f,
                radiusY = h * 0.24f,
                rgb = cfg.topDawnGlowRgb,
                alpha = dawnA,
                shader = pool.unitSoftBokehShader,
                paint = fillP,
            )
        }

        val plumes = (cfg.layerCount * 3).coerceIn(4, 12)
        val ySpan = (cfg.yEndNorm - cfg.yStartNorm).coerceAtLeast(0.14f)

        for (i in 0 until plumes) {
            val frac = i.toFloat() / plumes
            val dir = if (i % 2 == 0) 1f else -1f
            val xNorm = if (cfg.edgeOnly) {
                if (i % 2 == 0) 0.08f + sin(t * cfg.speed + i) * 0.06f
                else 0.92f - sin(t * cfg.speed + i) * 0.06f
            } else {
                wrap01(moodHash01(i * 1973 + 7) + dir * t * cfg.speed * 0.065f)
            }
            val yNorm = cfg.yStartNorm + frac * ySpan + sin(t * 0.35f + i * 1.4f) * 0.025f
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val breathe = 0.74f + 0.26f * sin(t * 0.55f + i * 1.9f)
            val alpha = (cfg.peakAlpha * (0.48f + 0.34f * (1f - frac * 0.5f)) * breathe * (1f + rms * 0.10f) * vis * mask).coerceIn(0f, 0.42f)
            if (alpha <= 0.006f) continue

            val rx = w * (0.34f + (i % 3) * 0.14f)
            val ry = h * (0.09f + (i % 2) * 0.055f)
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, rx, ry, rgb, alpha, pool.unitSoftBokehShader, fillP)
        }
    }

    private fun drawCloudStrata(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        val fillP = pool.screenFillPaint
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        // Optional clear cobalt/indigo top illumination (Blue Sky / Cosmos)
        if (cfg.topDawnGlowRgb != 0 && cfg.topDawnGlowAlpha > 0.005f) {
            pool.drawRadialUnit(
                nc = nc,
                cx = w * 0.50f,
                cy = h * 0.06f,
                radiusX = w * 0.92f,
                radiusY = h * 0.26f,
                rgb = cfg.topDawnGlowRgb,
                alpha = (cfg.topDawnGlowAlpha * vis).coerceIn(0f, 0.48f),
                shader = pool.unitSoftBokehShader,
                paint = fillP,
            )
            // Also wash soft sky glow cleanly below the cover horizon so Blue Sky feels expansive
            val lowMask = OpticalSpatialMask.factor(0.50f, coverBot + 0.04f, maskStrength * 0.55f)
            pool.drawRadialUnit(
                nc = nc,
                cx = w * 0.50f,
                cy = h * (coverBot + 0.04f),
                radiusX = w * 0.88f,
                radiusY = h * 0.18f,
                rgb = cfg.topDawnGlowRgb,
                alpha = (cfg.topDawnGlowAlpha * 0.58f * vis * lowMask).coerceIn(0f, 0.32f),
                shader = pool.unitSoftBokehShader,
                paint = fillP,
            )
        }

        // Layered drifting atmospheric clouds / nebula / cirrus wisps framing top sky, sides & below-cover horizon
        val strataCount = (cfg.layerCount * 3).coerceIn(6, 12)
        val effectiveEnd = maxOf(cfg.yEndNorm, coverBot + 0.16f)
        val ySpan = (effectiveEnd - cfg.yStartNorm).coerceAtLeast(0.24f)

        for (i in 0 until strataCount) {
            val layerIdx = i % cfg.layerCount.coerceAtLeast(1)
            val layerSpeed = cfg.speed * (0.62f + 0.48f * layerIdx)
            val xNorm = wrap01(moodHash01(i * 3191 + 19) + t * layerSpeed * 0.055f)
            // Pin 1/3 to top sky crown above cover, 1/3 to visible lower-cover horizon, 1/3 spanning freely
            val yNorm = when (i % 3) {
                0 -> (0.02f + moodHash01(i * 5381 + 43) * (coverTop - 0.01f).coerceAtLeast(0.06f)) + sin(t * 0.32f + i) * 0.012f
                1 -> (coverBot + 0.01f + moodHash01(i * 5381 + 43) * 0.18f) + sin(t * 0.32f + i) * 0.018f
                else -> cfg.yStartNorm + moodHash01(i * 5381 + 43) * ySpan + sin(t * 0.32f + i) * 0.018f
            }.coerceIn(0.02f, 0.92f)

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val undulate = 0.72f + 0.28f * sin(t * (0.45f + layerIdx * 0.18f) + i * 2.1f)
            val alpha = (cfg.peakAlpha * (0.54f + 0.32f * undulate) * (1f + rms * 0.12f) * vis * mask).coerceIn(0f, 0.48f)
            if (alpha <= 0.006f) continue

            val rx = w * (0.34f + (i % 3) * 0.16f)
            val ry = h * (0.070f + (layerIdx % 2) * 0.055f)
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, rx, ry, rgb, alpha, pool.unitSoftBokehShader, fillP)
        }
    }

    private fun drawUnderwaterCaustics(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Deep Sea: shimmering water-surface caustic crown + deep vertical refracted rays extending past both sides & below the cover
        val fillP = pool.addFillPaint
        val rays = (cfg.layerCount * 2).coerceIn(6, 10)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        val effectiveEnd = maxOf(cfg.yEndNorm, coverBot + 0.28f).coerceAtMost(0.92f)
        val spanH = h * (effectiveEnd - cfg.yStartNorm).coerceAtLeast(0.55f)

        // Luminous top water-surface refraction crown visible above album art
        pool.drawRadialUnit(
            nc = nc,
            cx = w * (0.50f + sin(t * 0.42f) * 0.08f),
            cy = h * 0.045f,
            radiusX = w * 0.72f,
            radiusY = h * 0.10f,
            rgb = cfg.tertiaryRgb,
            alpha = (cfg.peakAlpha * 0.72f * vis).coerceIn(0f, 0.40f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        for (i in 0 until rays) {
            val u = (i + 0.5f) / rays
            val isSideRay = (u < 0.24f || u > 0.76f)
            val sway = sin(t * cfg.speed * 1.1f + i * 1.45f) * 0.045f
            val xNorm = (u + sway).coerceIn(0.04f, 0.96f)
            val refractPulse = 0.46f + 0.54f * ((sin(t * (1.35f + (i % 3) * 0.35f) + i * 2.2f) + 1f) * 0.5f)
            val rayLen = spanH * (0.76f + 0.24f * refractPulse)
            val cy = h * cfg.yStartNorm + rayLen * 0.48f
            val mask = OpticalSpatialMask.factor(xNorm, (cy / h).coerceIn(0f, 1f), maskStrength)
            val alpha = (cfg.peakAlpha * (if (isSideRay) 0.78f else 0.62f) * refractPulse * (1f + rms * 0.15f) * vis * mask).coerceIn(0f, 0.44f)
            if (alpha <= 0.008f) continue

            val rgb = if (i % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
            val tilt = -9f + (u - 0.5f) * 22f + sin(t * 0.55f + i) * 3.5f
            // Primary volumetric refracted water-surface ray
            pool.drawFeatheredBeam(
                nc = nc,
                cx = xNorm * w,
                cy = cy,
                halfW = (17f + (i % 3) * 9f) * d,
                halfL = rayLen * 0.54f,
                angleDeg = tilt,
                rgb = rgb,
                alpha = alpha,
                paint = fillP,
            )
            // Counter-drifting fine caustic interference filament for living underwater refraction shimmer
            val fineSway = cos(t * cfg.speed * 1.65f - i * 1.9f) * 0.032f
            val fineX = (u + fineSway).coerceIn(0.04f, 0.96f)
            pool.drawFeatheredBeam(
                nc = nc,
                cx = fineX * w,
                cy = cy - rayLen * 0.08f,
                halfW = (5.5f + (i % 2) * 3.5f) * d,
                halfL = rayLen * 0.42f,
                angleDeg = tilt + cos(t * 0.85f + i) * 5f,
                rgb = lerpRgb(rgb, cfg.tertiaryRgb, 0.55f),
                alpha = alpha * 0.62f,
                paint = fillP,
            )
        }
    }

    private fun drawConcentricRipples(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Lake Ripple: ultra-fine silver elliptical concentric ripples expanding visibly across open dark water below & around cover
        val strokeP = pool.addStrokePaint
        strokeP.shader = null
        strokeP.colorFilter = null
        val emitters = cfg.layerCount.coerceIn(5, 8)
        val period = cfg.cycleSec.coerceAtLeast(3.2f)
        val ySpan = (cfg.yEndNorm - cfg.yStartNorm).coerceAtLeast(0.25f)

        for (e in 0 until emitters) {
            val phaseOffset = moodHash01(e * 1741 + 11) * period
            val localT = t + phaseOffset
            val cycleIdx = kotlin.math.floor((localT / period).toDouble()).toInt()
            val u = (localT - cycleIdx * period) / period

            val xNorm = 0.08f + moodHash01(cycleIdx * 919 + e * 131 + 3) * 0.84f
            val rawY = cfg.yStartNorm + moodHash01(cycleIdx * 2311 + e * 71 + 17) * ySpan
            val yNorm = OpticalCoverFrame.deflectYOutsideCover(xNorm, rawY, e + cycleIdx, w, h, coverCenterYFraction, maxLowerY = 0.93f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val cx = xNorm * w
            val cy = yNorm * h
            val fillP = pool.addFillPaint

            // Brief central water-surface impact glint when ripple is born
            if (u < 0.14f) {
                val dropA = ((1f - u / 0.14f) * cfg.peakAlpha * 1.15f * vis * mask).coerceIn(0f, 0.62f)
                pool.drawRadialUnit(nc, cx, cy, 4.5f * d, 2.2f * d, 0xFFFFFF, dropA, pool.unitPinpointShader, fillP)
            }

            // 3 nested concentric rings per ripple drop (Leica soft optical ring corona + delicate silver core)
            for (ring in 0 until 3) {
                val ru = u - ring * 0.14f
                if (ru <= 0.01f || ru >= 1f) continue
                val fadeIn = (ru / 0.12f).coerceIn(0f, 1f)
                val fadeOut = (1f - ru) * (1f - ru)
                val alpha = (cfg.peakAlpha * 1.12f * fadeIn * fadeOut * (1f - ring * 0.20f) * vis * mask).coerceIn(0f, 0.56f)
                if (alpha <= 0.008f) continue

                val rx = (10f + ru * 76f) * d
                val ry = rx * 0.34f // Perspective-foreshortened dark water surface
                val rgb = if (ring == 0) cfg.primaryRgb else cfg.secondaryRgb
                if (ring <= 1) {
                    // Soft moonlit optical ring corona around leading & secondary crests
                    pool.drawRadialUnit(nc, cx, cy, rx * 1.18f, ry * 1.18f, rgb, alpha * (if (ring == 0) 0.42f else 0.24f), pool.unitOpticalRingShader, pool.screenFillPaint)
                }
                val coreW = (1.20f - ring * 0.20f).coerceAtLeast(0.65f) * d
                pool.drawOpticalOval(
                    nc = nc,
                    left = cx - rx,
                    top = cy - ry,
                    right = cx + rx,
                    bottom = cy + ry,
                    rgb = rgb,
                    alpha = alpha,
                    strokeWidthPx = coreW,
                    coronaWidthMul = 4.0f,
                    coronaAlphaScale = 0.34f,
                    corePaint = strokeP,
                )
            }
        }
    }

    private fun drawVerticalDrapes(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Wisteria: translucent lavender/violet vertical light curtains hanging from top edge AND cascading gracefully down both sides of the album cover
        val fillP = pool.addFillPaint
        val drapes = cfg.layerCount.coerceIn(8, 12)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until drapes) {
            val u = 0.03f + (i.toFloat() / (drapes - 1).coerceAtLeast(1)) * 0.94f
            val isSideFrame = (u < 0.18f || u > 0.82f)
            // Outer framing drapes cascade luxuriously past the sides of the album cover like a wisteria pergola
            val baseLenFrac = if (isSideFrame) {
                (coverBot + 0.10f) * (0.78f + moodHash01(i * 1597 + 13) * 0.34f)
            } else {
                cfg.yEndNorm * (0.58f + moodHash01(i * 1597 + 13) * 0.42f)
            }
            val lenPx = h * baseLenFrac.coerceAtMost(0.72f)
            val swayDeg = sin(t * cfg.speed + i * 1.15f) * 4.5f
            val mask = OpticalSpatialMask.factor(u, (baseLenFrac * 0.45f).coerceIn(0f, 1f), maskStrength)
            val shimmer = 0.78f + 0.22f * sin(t * 0.9f + i * 1.8f)
            val alpha = (cfg.peakAlpha * (if (isSideFrame) 1.08f else 0.90f) * shimmer * vis * mask).coerceIn(0f, 0.50f)
            if (alpha <= 0.008f) continue

            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val halfW = (if (isSideFrame) 14f else 10f + (i % 3) * 5.5f) * d
            pool.drawFeatheredBeam(
                nc = nc,
                cx = u * w,
                cy = lenPx * 0.45f,
                halfW = halfW,
                halfL = lenPx * 0.54f,
                angleDeg = swayDeg,
                rgb = rgb,
                alpha = alpha,
                paint = fillP,
            )
        }
    }

    private fun drawHeatShimmer(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Atmospheric optical refractive heat-shimmer waves visible below the cover (Summer air / Desert mirage / Flame heat)
        val strokeP = pool.addStrokePaint
        strokeP.shader = null
        strokeP.colorFilter = null
        val path = pool.pathA
        val bands = cfg.layerCount.coerceIn(4, 7)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        val effStart = if (w < h) maxOf(cfg.yStartNorm, coverBot + 0.02f) else cfg.yStartNorm
        val effEnd = maxOf(cfg.yEndNorm, effStart + 0.22f).coerceAtMost(0.98f)
        val ySpan = (effEnd - effStart).coerceAtLeast(0.18f)
        val step = (w / 12f).coerceAtLeast(24f)

        for (b in 0 until bands) {
            val frac = (b + 0.5f) / bands
            val yNorm = effStart + frac * ySpan
            val baseY = yNorm * h
            val mask = OpticalSpatialMask.factor(0.50f, yNorm, maskStrength)
            val pulse = 0.50f + 0.50f * ((sin(t * cfg.speed * 2.1f + b * 1.7f) + 1f) * 0.5f)
            val alpha = (cfg.peakAlpha * 0.68f * pulse * vis * mask).coerceIn(0f, 0.40f)
            if (alpha <= 0.008f) continue

            path.rewind()
            var x = 0f
            var first = true
            while (x <= w + step) {
                val u = x / w.coerceAtLeast(1f)
                val y = baseY + sin(u * 9.5f - t * cfg.speed * 3.4f + b * 2.3f) * (4.0f + b * 0.7f) * d
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                x += step
            }
            val rgb = if (b % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
            // Soft wide Screen optical heat-haze corona + refined refractive wave core
            val screenStrokeP = pool.screenStrokePaint
            screenStrokeP.shader = null
            screenStrokeP.colorFilter = null
            screenStrokeP.strokeWidth = (9.2f + (b % 2) * 3.2f) * d
            screenStrokeP.color = argb(rgb, pool.clampAlpha(alpha * 0.36f))
            nc.drawPath(path, screenStrokeP)
            strokeP.strokeWidth = (2.0f + (b % 2) * 1.0f) * d
            strokeP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.20f), pool.clampAlpha(alpha * 0.84f))
            nc.drawPath(path, strokeP)
        }
    }

    private fun drawBambooEdgeSilhouettes(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Bamboo Grove: faintly out-of-focus vertical bamboo silhouettes strictly along far left & right edges
        val fillP = pool.addFillPaint
        val stalksPerSide = (cfg.layerCount / 2).coerceIn(2, 4)

        for (side in 0..1) {
            for (k in 0 until stalksPerSide) {
                val inset = 0.022f + k * 0.036f
                val xNorm = if (side == 0) inset else (1f - inset)
                val swayDeg = sin(t * cfg.speed + k * 1.4f + side * 2.1f) * 1.8f + (if (side == 0) 1.5f else -1.5f)
                val mask = OpticalSpatialMask.factor(xNorm, 0.45f, maskStrength)
                val alpha = (cfg.peakAlpha * (0.72f - k * 0.14f).coerceAtLeast(0.28f) * vis * mask).coerceIn(0f, 0.36f)
                if (alpha <= 0.008f) continue

                val halfW = (6.5f + (stalksPerSide - k) * 3.2f) * d
                val rgb = if (k % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
                pool.drawFeatheredBeam(
                    nc = nc,
                    cx = xNorm * w,
                    cy = h * 0.50f,
                    halfW = halfW,
                    halfL = h * 0.54f,
                    angleDeg = swayDeg,
                    rgb = rgb,
                    alpha = alpha,
                    paint = fillP,
                )
            }
        }
    }

    private fun drawHorizonGradient(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Dawn & Sunset: full-canvas BlendMode.Screen atmospheric gradient (keeps white lyrics razor-sharp)
        val fillP = pool.screenFillPaint
        val breathe = 0.82f + 0.18f * sin(t * cfg.speed) + rms * 0.08f
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        val yTop = h * 0.04f
        val midNorm = if (w < h) maxOf((cfg.yStartNorm + cfg.yEndNorm) * 0.5f, coverBot + 0.03f) else (cfg.yStartNorm + cfg.yEndNorm) * 0.5f
        val yMid = h * midNorm
        val yBot = h * cfg.yEndNorm
        val shiftX = sin(t * cfg.speed * 0.65f) * w * 0.08f

        // Upper atmospheric canopy crowning visibly above the album cover
        val topMask = OpticalSpatialMask.factor(0.50f, 0.05f, maskStrength * 0.50f)
        pool.drawRadialUnit(
            nc = nc,
            cx = w * 0.50f - shiftX,
            cy = yTop,
            radiusX = w * 1.02f,
            radiusY = h * 0.28f,
            rgb = cfg.primaryRgb,
            alpha = (cfg.peakAlpha * 0.84f * breathe * vis * topMask).coerceIn(0f, 0.48f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        // Mid horizon intersection band emerging cleanly below the album cover (coral-peach Dawn / burning orange Sunset)
        val midMask = OpticalSpatialMask.factor(0.50f, midNorm.coerceIn(0.05f, 0.95f), maskStrength * 0.65f)
        pool.drawRadialUnit(
            nc = nc,
            cx = w * 0.50f + shiftX,
            cy = yMid,
            radiusX = w * 0.98f,
            radiusY = h * 0.24f,
            rgb = cfg.secondaryRgb,
            alpha = (cfg.peakAlpha * 0.92f * breathe * vis * midMask).coerceIn(0f, 0.50f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        // Lower horizon / deep complementary melt (deep navy Dawn / rich magenta Sunset)
        val botMask = OpticalSpatialMask.factor(0.50f, cfg.yEndNorm.coerceIn(0.05f, 0.95f), maskStrength * 0.72f)
        pool.drawRadialUnit(
            nc = nc,
            cx = w * 0.50f,
            cy = yBot,
            radiusX = w * 0.92f,
            radiusY = h * 0.26f,
            rgb = cfg.tertiaryRgb,
            alpha = (cfg.peakAlpha * 0.74f * breathe * vis * botMask).coerceIn(0f, 0.44f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        // Crisp glowing sunrise/twilight horizon band gleaming right beneath the cover
        if (cfg.topDawnGlowRgb != 0 && cfg.topDawnGlowAlpha > 0.005f) {
            pool.drawRadialUnit(
                nc = nc,
                cx = w * 0.50f + shiftX * 0.5f,
                cy = yMid,
                radiusX = w * 0.84f,
                radiusY = 26f * d,
                rgb = cfg.topDawnGlowRgb,
                alpha = (cfg.topDawnGlowAlpha * 1.12f * breathe * vis * midMask).coerceIn(0f, 0.48f),
                shader = pool.unitSoftBokehShader,
                paint = fillP,
            )
        }
    }

    private fun drawEdgeVignette(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Blood Moon: deep pitch-black/blood edge vignette framing the four edges for dramatic total-eclipse contrast
        val darkP = pool.srcFillPaint
        val pulse = 0.90f + 0.10f * sin(t * cfg.speed)
        val edgeA = (cfg.peakAlpha * pulse * vis).coerceIn(0f, 0.56f)
        if (edgeA <= 0.01f) return

        // Four corner deep shadow lobes using pre-baked unitSoftBokehShader with SrcOver paint
        val rx = w * 0.52f
        val ry = h * 0.32f
        pool.drawRadialUnit(nc, 0f, 0f, rx, ry, cfg.primaryRgb, edgeA, pool.unitSoftBokehShader, darkP)
        pool.drawRadialUnit(nc, w, 0f, rx, ry, cfg.primaryRgb, edgeA, pool.unitSoftBokehShader, darkP)
        pool.drawRadialUnit(nc, 0f, h, rx, ry, cfg.primaryRgb, edgeA * 0.92f, pool.unitSoftBokehShader, darkP)
        pool.drawRadialUnit(nc, w, h, rx, ry, cfg.primaryRgb, edgeA * 0.92f, pool.unitSoftBokehShader, darkP)

        // Subtle deep crimson edge bleed along far top/sides & lower-left/right corners
        val addP = pool.addFillPaint
        val bleedA = (cfg.peakAlpha * 0.52f * pulse * vis).coerceIn(0f, 0.32f)
        pool.drawRadialUnit(nc, w * 0.04f, h * 0.34f, w * 0.28f, h * 0.36f, cfg.secondaryRgb, bleedA, pool.unitSoftBokehShader, addP)
        pool.drawRadialUnit(nc, w * 0.96f, h * 0.34f, w * 0.28f, h * 0.36f, cfg.secondaryRgb, bleedA, pool.unitSoftBokehShader, addP)
    }

    private fun drawPrismLightLeak(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Rainbow Prism (ZERO primary rainbow stripes!): ultra-transparent pastel spectral optical light leak via BlendMode.Screen
        val fillP = pool.screenFillPaint
        val drift = sin(t * cfg.speed * 0.55f) * 0.10f
        val bands = 5
        val baseAngle = -34f + sin(t * cfg.speed * 0.35f) * 5f
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until bands) {
            val frac = i.toFloat() / (bands - 1)
            // Sweep cleanly from top-left corner across the lower-right open stage so every pastel band is unmistakably visible around the cover
            val xNorm = (0.08f + frac * 0.84f + drift).coerceIn(0.04f, 0.96f)
            val yNorm = when (i) {
                0 -> 0.08f
                1 -> 0.18f
                2 -> coverBot + 0.06f
                3 -> coverBot + 0.16f
                else -> coverBot + 0.24f
            } + cos(t * cfg.speed * 0.42f + i) * 0.03f
            val mask = OpticalSpatialMask.factor(xNorm, yNorm.coerceIn(0.04f, 0.92f), maskStrength)
            val shimmer = 0.76f + 0.24f * sin(t * (0.55f + i * 0.14f) + i * 1.4f)
            val alpha = (cfg.peakAlpha * 0.72f * shimmer * vis * mask).coerceIn(0f, 0.40f)
            if (alpha <= 0.008f) continue

            // Ultra-soft pastel spectral progression (rose -> champagne -> mint -> sky -> lavender)
            val rgb = when (i) {
                0 -> 0xFBCFE8 // Pastel Rose
                1 -> 0xFDE68A // Pastel Champagne Gold
                2 -> 0xA7F3D0 // Pastel Mint
                3 -> 0xBAE6FD // Pastel Sky
                else -> 0xDDD6FE // Pastel Lavender
            }
            pool.drawFeatheredBeam(
                nc = nc,
                cx = xNorm * w,
                cy = yNorm.coerceIn(0.04f, 0.92f) * h,
                halfW = (38f + (i % 2) * 16f) * d,
                halfL = h * 0.48f,
                angleDeg = baseAngle + (frac - 0.5f) * 10f,
                rgb = rgb,
                alpha = alpha,
                paint = fillP,
            )
        }
    }

    private fun drawSteamWisps(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: VeilCausticsLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Lo-Fi Cafe: silky ultra-thin warm steam wisps curling slowly upward from the bottom edge and dissolving softly
        val strokeP = pool.addStrokePaint
        strokeP.shader = null
        strokeP.colorFilter = null
        val wispCount = cfg.layerCount.coerceIn(3, 6)
        val segments = 12

        for (i in 0 until wispCount) {
            val baseXNorm = 0.12f + (i.toFloat() / (wispCount - 1).coerceAtLeast(1)) * 0.76f
            // Bias wisps slightly toward left/right edges so center lyrics stay pristine
            val xAnchorNorm = if (baseXNorm in 0.36f..0.64f) {
                if (i % 2 == 0) 0.18f + i * 0.03f else 0.82f - i * 0.03f
            } else {
                baseXNorm
            }
            val cycle = wrap01(t * cfg.speed * 0.18f + i * 0.27f)
            val fadeEnv = sin(cycle * PI.toFloat()).coerceIn(0f, 1f)
            if (fadeEnv <= 0.02f) continue

            val startY = h * cfg.yEndNorm
            val riseH = h * (cfg.yEndNorm - cfg.yStartNorm).coerceAtLeast(0.24f)
            val mask = OpticalSpatialMask.factor(xAnchorNorm, (cfg.yStartNorm + cfg.yEndNorm) * 0.5f, maskStrength)
            val alpha = (cfg.peakAlpha * 0.62f * fadeEnv * vis * mask).coerceIn(0f, 0.36f)
            if (alpha <= 0.008f) continue

            val rgb = if (i % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
            val coreRgb = lerpRgb(rgb, 0xFFFFFF, 0.26f)
            // Draw segment-by-segment with natural upward dissipation & expanding curl width
            var prevX = 0f
            var prevY = 0f
            for (s in 0..segments) {
                val frac = s.toFloat() / segments
                val y = startY - frac * riseH - cycle * riseH * 0.18f
                val curl = sin(frac * 5.2f - t * cfg.speed * 1.4f + i * 2.1f) * (12f + frac * 18f) * d
                val x = xAnchorNorm * w + curl
                if (s > 0) {
                    // Bell-shaped vertical fade: soft rise from cup edge, silky peak mid-steam, vanishing top
                    val vertFade = sin(frac * PI.toFloat()).coerceIn(0f, 1f) * (1f - frac * 0.35f)
                    val segA = alpha * vertFade
                    if (segA > 0.006f) {
                        val screenStrokeP = pool.screenStrokePaint
                        screenStrokeP.shader = null
                        screenStrokeP.colorFilter = null
                        screenStrokeP.strokeWidth = (6.8f + frac * 5.2f) * d
                        screenStrokeP.color = argb(rgb, pool.clampAlpha(segA * 0.36f))
                        nc.drawLine(prevX, prevY, x, y, screenStrokeP)
                        strokeP.strokeWidth = (1.6f + (1f - frac) * 0.9f) * d
                        strokeP.color = argb(coreRgb, pool.clampAlpha(segA * 0.66f))
                        nc.drawLine(prevX, prevY, x, y, strokeP)
                    }
                }
                prevX = x
                prevY = y
            }
        }
    }
}
