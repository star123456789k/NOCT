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
    ) {
        if (vis <= 0.005f) return
        when (cfg.mode) {
            VeilMode.AURORA_CURTAIN -> drawAuroraCurtain(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            VeilMode.OCEAN_SILK_VEIL -> drawOceanSilkVeil(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
            VeilMode.MIST_DRIFT -> drawMistDrift(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            VeilMode.CLOUD_STRATA -> drawCloudStrata(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            VeilMode.UNDERWATER_CAUSTICS -> drawUnderwaterCaustics(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            VeilMode.CONCENTRIC_RIPPLES -> drawConcentricRipples(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            VeilMode.VERTICAL_DRAPES -> drawVerticalDrapes(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            VeilMode.HEAT_SHIMMER -> drawHeatShimmer(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            VeilMode.BAMBOO_EDGE_SILHOUETTE -> drawBambooEdgeSilhouettes(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            VeilMode.HORIZON_GRADIENT -> drawHorizonGradient(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            VeilMode.EDGE_VIGNETTE -> drawEdgeVignette(nc, w, h, d, t, vis, cfg, pool)
            VeilMode.PRISM_LIGHT_LEAK -> drawPrismLightLeak(nc, w, h, d, t, vis, maskStrength, cfg, pool)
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
    ) {
        // Volumetric fluted emerald -> cyan -> violet northern lights curtains rippling across upper screen
        val fillP = pool.addFillPaint
        val ribbonColumns = 16
        val colW = w / ribbonColumns
        val baseTop = h * cfg.yStartNorm
        val maxH = h * (cfg.yEndNorm - cfg.yStartNorm).coerceAtLeast(0.22f)
        val audioLift = 1f + rms * 0.22f

        for (i in 0 until ribbonColumns) {
            val u = (i + 0.5f) / ribbonColumns
            val fold1 = sin(u * 4.8f + t * cfg.speed * 1.15f)
            val fold2 = cos(u * 8.2f - t * cfg.speed * 0.78f + 1.3f)
            val intensity = (0.35f + 0.65f * ((fold1 * 0.60f + fold2 * 0.40f + 1f) * 0.5f))
            val curHeight = maxH * (0.58f + 0.42f * intensity) * audioLift
            val cy = baseTop + curHeight * 0.46f + fold1 * 18f * d
            val cx = u * w + fold2 * 10f * d
            val mask = OpticalSpatialMask.factor(u, (cy / h).coerceIn(0f, 1f), maskStrength)
            val alpha = (cfg.peakAlpha * 0.42f * intensity * vis * mask).coerceIn(0f, 0.34f)
            if (alpha <= 0.008f) continue

            // Blend emerald -> cyan -> violet smoothly across curtain fold
            val colorPhase = ((u + sin(t * 0.22f + u * 2.6f) * 0.25f) % 1f + 1f) % 1f
            val rgb = if (colorPhase < 0.5f) {
                lerpRgb(cfg.primaryRgb, cfg.secondaryRgb, colorPhase * 2f)
            } else {
                lerpRgb(cfg.secondaryRgb, cfg.tertiaryRgb, (colorPhase - 0.5f) * 2f)
            }

            pool.drawFeatheredBeam(
                nc = nc,
                cx = cx,
                cy = cy,
                halfW = colW * 1.45f,
                halfL = curHeight * 0.55f,
                angleDeg = fold2 * 6.5f,
                rgb = rgb,
                alpha = alpha,
                paint = fillP,
            )
            // Bright luminous lower curtain edge
            pool.drawRadialUnit(
                nc = nc,
                cx = cx,
                cy = cy + curHeight * 0.24f,
                radiusX = colW * 1.3f,
                radiusY = curHeight * 0.16f,
                rgb = lerpRgb(rgb, 0xFFFFFF, 0.24f),
                alpha = alpha * 0.55f,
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

            fillP.shader = null
            fillP.colorFilter = null
            fillP.color = argb(rgb, fillA)
            nc.drawPath(path, fillP)

            // Crisp silk sheen along wave crest
            val crestA = (cfg.peakAlpha * 0.72f * breathe * vis * mask).coerceIn(0f, 0.44f)
            strokeP.shader = null
            strokeP.colorFilter = null
            strokeP.strokeWidth = (1.1f + 0.4f * frac) * d
            strokeP.color = argb(lerpRgb(rgb, 0xE0F2FE, 0.42f), crestA)
            nc.drawPath(crestPath, strokeP)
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
        val fillP = pool.addFillPaint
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
    ) {
        val fillP = pool.addFillPaint
        // Optional clear cobalt/indigo top illumination (Blue Sky / Cosmos)
        if (cfg.topDawnGlowRgb != 0 && cfg.topDawnGlowAlpha > 0.005f) {
            pool.drawRadialUnit(
                nc = nc,
                cx = w * 0.50f,
                cy = h * 0.08f,
                radiusX = w * 0.85f,
                radiusY = h * 0.34f,
                rgb = cfg.topDawnGlowRgb,
                alpha = (cfg.topDawnGlowAlpha * vis).coerceIn(0f, 0.46f),
                shader = pool.unitSoftBokehShader,
                paint = fillP,
            )
        }

        // Layered drifting atmospheric clouds / nebula / cirrus wisps
        val strataCount = (cfg.layerCount * 3).coerceIn(4, 12)
        val ySpan = (cfg.yEndNorm - cfg.yStartNorm).coerceAtLeast(0.16f)

        for (i in 0 until strataCount) {
            val layerIdx = i % cfg.layerCount.coerceAtLeast(1)
            val layerSpeed = cfg.speed * (0.62f + 0.48f * layerIdx)
            val xNorm = wrap01(moodHash01(i * 3191 + 19) + t * layerSpeed * 0.055f)
            val yNorm = cfg.yStartNorm + moodHash01(i * 5381 + 43) * ySpan + sin(t * 0.32f + i) * 0.018f

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val undulate = 0.72f + 0.28f * sin(t * (0.45f + layerIdx * 0.18f) + i * 2.1f)
            val alpha = (cfg.peakAlpha * (0.46f + 0.32f * undulate) * (1f + rms * 0.12f) * vis * mask).coerceIn(0f, 0.44f)
            if (alpha <= 0.006f) continue

            val rx = w * (0.30f + (i % 3) * 0.15f)
            val ry = h * (0.065f + (layerIdx % 2) * 0.055f)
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
    ) {
        // Deep Sea: top-down vertical refracted light caustics shimmering gently across upper water column
        val fillP = pool.addFillPaint
        val rays = (cfg.layerCount * 2).coerceIn(5, 10)
        val spanH = h * (cfg.yEndNorm - cfg.yStartNorm).coerceAtLeast(0.32f)

        for (i in 0 until rays) {
            val u = (i + 0.5f) / rays
            val sway = sin(t * cfg.speed * 1.1f + i * 1.45f) * 0.045f
            val xNorm = (u + sway).coerceIn(0.05f, 0.95f)
            val refractPulse = 0.42f + 0.58f * ((sin(t * (1.35f + (i % 3) * 0.35f) + i * 2.2f) + 1f) * 0.5f)
            val rayLen = spanH * (0.68f + 0.32f * refractPulse)
            val cy = h * cfg.yStartNorm + rayLen * 0.45f
            val mask = OpticalSpatialMask.factor(xNorm, (cy / h).coerceIn(0f, 1f), maskStrength)
            val alpha = (cfg.peakAlpha * 0.58f * refractPulse * (1f + rms * 0.15f) * vis * mask).coerceIn(0f, 0.38f)
            if (alpha <= 0.008f) continue

            val rgb = if (i % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
            val tilt = -8f + (u - 0.5f) * 20f + sin(t * 0.55f + i) * 3.5f
            pool.drawFeatheredBeam(
                nc = nc,
                cx = xNorm * w,
                cy = cy,
                halfW = (14f + (i % 3) * 8f) * d,
                halfL = rayLen * 0.52f,
                angleDeg = tilt,
                rgb = rgb,
                alpha = alpha,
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
    ) {
        // Lake Ripple: ultra-fine silver elliptical concentric ripples expanding and fading across dark surface
        val strokeP = pool.addStrokePaint
        strokeP.shader = null
        strokeP.colorFilter = null
        val emitters = cfg.layerCount.coerceIn(4, 8)
        val period = cfg.cycleSec.coerceAtLeast(3.2f)
        val ySpan = (cfg.yEndNorm - cfg.yStartNorm).coerceAtLeast(0.25f)

        for (e in 0 until emitters) {
            val phaseOffset = moodHash01(e * 1741 + 11) * period
            val localT = t + phaseOffset
            val cycleIdx = kotlin.math.floor((localT / period).toDouble()).toInt()
            val u = (localT - cycleIdx * period) / period

            // Slightly relocate ripple origin each cycle so water feels alive
            val xNorm = 0.08f + moodHash01(cycleIdx * 919 + e * 131 + 3) * 0.84f
            val yNorm = cfg.yStartNorm + moodHash01(cycleIdx * 2311 + e * 71 + 17) * ySpan
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val cx = xNorm * w
            val cy = yNorm * h

            // 3 nested concentric rings per ripple drop
            for (ring in 0 until 3) {
                val ru = u - ring * 0.14f
                if (ru <= 0.01f || ru >= 1f) continue
                val fadeIn = (ru / 0.12f).coerceIn(0f, 1f)
                val fadeOut = (1f - ru) * (1f - ru)
                val alpha = (cfg.peakAlpha * fadeIn * fadeOut * (1f - ring * 0.22f) * vis * mask).coerceIn(0f, 0.52f)
                if (alpha <= 0.008f) continue

                val rx = (8f + ru * 68f) * d
                val ry = rx * 0.34f // Perspective-foreshortened dark water surface
                val rgb = if (ring == 0) cfg.primaryRgb else cfg.secondaryRgb
                strokeP.strokeWidth = (1.15f - ring * 0.22f).coerceAtLeast(0.6f) * d
                strokeP.color = argb(rgb, alpha)
                nc.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, strokeP)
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
    ) {
        // Wisteria: translucent lavender/violet vertical light curtains hanging from the very top edge
        val fillP = pool.addFillPaint
        val drapes = cfg.layerCount.coerceIn(6, 12)

        for (i in 0 until drapes) {
            val u = 0.05f + (i.toFloat() / (drapes - 1).coerceAtLeast(1)) * 0.90f
            val lenFrac = cfg.yEndNorm * (0.58f + moodHash01(i * 1597 + 13) * 0.42f)
            val lenPx = h * lenFrac
            val swayDeg = sin(t * cfg.speed + i * 1.15f) * 4.5f
            val mask = OpticalSpatialMask.factor(u, (lenFrac * 0.45f).coerceIn(0f, 1f), maskStrength)
            val shimmer = 0.78f + 0.22f * sin(t * 0.9f + i * 1.8f)
            val alpha = (cfg.peakAlpha * shimmer * vis * mask).coerceIn(0f, 0.46f)
            if (alpha <= 0.008f) continue

            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val halfW = (10f + (i % 3) * 5.5f) * d
            pool.drawFeatheredBeam(
                nc = nc,
                cx = u * w,
                cy = lenPx * 0.44f,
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
    ) {
        // Subtle horizontal optical refractive heat-shimmer waves (Summer air / Desert lower mirage)
        val strokeP = pool.addStrokePaint
        strokeP.shader = null
        strokeP.colorFilter = null
        val path = pool.pathA
        val bands = cfg.layerCount.coerceIn(3, 7)
        val ySpan = (cfg.yEndNorm - cfg.yStartNorm).coerceAtLeast(0.18f)
        val step = (w / 12f).coerceAtLeast(24f)

        for (b in 0 until bands) {
            val frac = (b + 0.5f) / bands
            val yNorm = cfg.yStartNorm + frac * ySpan
            val baseY = yNorm * h
            val mask = OpticalSpatialMask.factor(0.50f, yNorm, maskStrength)
            val pulse = 0.45f + 0.55f * ((sin(t * cfg.speed * 2.1f + b * 1.7f) + 1f) * 0.5f)
            val alpha = (cfg.peakAlpha * 0.52f * pulse * vis * mask).coerceIn(0f, 0.34f)
            if (alpha <= 0.008f) continue

            path.rewind()
            var x = 0f
            var first = true
            while (x <= w + step) {
                val u = x / w.coerceAtLeast(1f)
                val y = baseY + sin(u * 9.5f - t * cfg.speed * 3.4f + b * 2.3f) * (3.5f + b * 0.6f) * d
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                x += step
            }
            val rgb = if (b % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
            strokeP.strokeWidth = (2.2f + (b % 2) * 1.2f) * d
            strokeP.color = argb(rgb, alpha)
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
    ) {
        // Dawn (deep navy -> pale blue + coral-peach intersection slowly brightening) & Sunset (deep violet -> burning orange + magenta)
        val fillP = pool.addFillPaint
        val breathe = 0.80f + 0.20f * sin(t * cfg.speed) + rms * 0.08f
        val yTop = h * cfg.yStartNorm
        val yMid = h * ((cfg.yStartNorm + cfg.yEndNorm) * 0.5f)
        val yBot = h * cfg.yEndNorm
        val shiftX = sin(t * cfg.speed * 0.65f) * w * 0.08f

        // Upper atmospheric canopy (deep violet for Sunset / pale blue for Dawn)
        val topMask = OpticalSpatialMask.factor(0.50f, cfg.yStartNorm.coerceIn(0.05f, 0.95f), maskStrength * 0.55f)
        pool.drawRadialUnit(
            nc = nc,
            cx = w * 0.50f - shiftX,
            cy = yTop,
            radiusX = w * 0.95f,
            radiusY = h * 0.34f,
            rgb = cfg.primaryRgb,
            alpha = (cfg.peakAlpha * 0.72f * breathe * vis * topMask).coerceIn(0f, 0.44f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        // Mid horizon intersection band (coral-peach for Dawn / burning orange for Sunset)
        val midMask = OpticalSpatialMask.factor(0.50f, ((cfg.yStartNorm + cfg.yEndNorm) * 0.5f).coerceIn(0.05f, 0.95f), maskStrength * 0.75f)
        pool.drawRadialUnit(
            nc = nc,
            cx = w * 0.50f + shiftX,
            cy = yMid,
            radiusX = w * 0.92f,
            radiusY = h * 0.22f,
            rgb = cfg.secondaryRgb,
            alpha = (cfg.peakAlpha * 0.86f * breathe * vis * midMask).coerceIn(0f, 0.48f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        // Lower horizon / deep complementary melt (deep navy for Dawn / rich magenta for Sunset)
        val botMask = OpticalSpatialMask.factor(0.50f, cfg.yEndNorm.coerceIn(0.05f, 0.95f), maskStrength * 0.80f)
        pool.drawRadialUnit(
            nc = nc,
            cx = w * 0.50f,
            cy = yBot,
            radiusX = w * 0.88f,
            radiusY = h * 0.24f,
            rgb = cfg.tertiaryRgb,
            alpha = (cfg.peakAlpha * 0.64f * breathe * vis * botMask).coerceIn(0f, 0.40f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        // Optional crisp sunrise/twilight horizon line gleam
        if (cfg.topDawnGlowRgb != 0 && cfg.topDawnGlowAlpha > 0.005f) {
            pool.drawRadialUnit(
                nc = nc,
                cx = w * 0.50f + shiftX * 0.5f,
                cy = yMid,
                radiusX = w * 0.76f,
                radiusY = 24f * d,
                rgb = cfg.topDawnGlowRgb,
                alpha = (cfg.topDawnGlowAlpha * breathe * vis * midMask).coerceIn(0f, 0.44f),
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

        // Subtle deep crimson edge bleed along far top/sides
        val addP = pool.addFillPaint
        val bleedA = (cfg.peakAlpha * 0.44f * pulse * vis).coerceIn(0f, 0.28f)
        pool.drawRadialUnit(nc, w * 0.04f, h * 0.34f, w * 0.28f, h * 0.32f, cfg.secondaryRgb, bleedA, pool.unitSoftBokehShader, addP)
        pool.drawRadialUnit(nc, w * 0.96f, h * 0.34f, w * 0.28f, h * 0.32f, cfg.secondaryRgb, bleedA, pool.unitSoftBokehShader, addP)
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
    ) {
        // Rainbow Prism (ZERO primary rainbow stripes!): ultra-transparent pastel spectral optical light leak drifting slowly diagonally
        val fillP = pool.addFillPaint
        val drift = sin(t * cfg.speed * 0.55f) * 0.12f
        val bands = 5
        val baseAngle = -32f + sin(t * cfg.speed * 0.35f) * 5f

        for (i in 0 until bands) {
            val frac = i.toFloat() / (bands - 1)
            val offset = (frac - 0.5f) * 0.24f
            val xNorm = (0.34f + frac * 0.34f + drift + offset * 0.35f).coerceIn(0.05f, 0.95f)
            val yNorm = (0.20f + frac * 0.26f + cos(t * cfg.speed * 0.42f + i) * 0.04f).coerceIn(0.06f, 0.72f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val shimmer = 0.72f + 0.28f * sin(t * (0.55f + i * 0.14f) + i * 1.4f)
            val alpha = (cfg.peakAlpha * 0.52f * shimmer * vis * mask).coerceIn(0f, 0.32f)
            if (alpha <= 0.008f) continue

            // Ultra-soft pastel spectral progression (rose -> peach -> mint -> sky -> lavender)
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
                cy = yNorm * h,
                halfW = (34f + (i % 2) * 14f) * d,
                halfL = h * 0.44f,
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
        val path = pool.pathA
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

            path.rewind()
            for (s in 0..segments) {
                val frac = s.toFloat() / segments
                val y = startY - frac * riseH - cycle * riseH * 0.18f
                val curl = sin(frac * 5.2f - t * cfg.speed * 1.4f + i * 2.1f) * (12f + frac * 18f) * d
                val x = xAnchorNorm * w + curl
                if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val rgb = if (i % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
            // Soft silk outer glow + whisper-fine inner core
            strokeP.strokeWidth = 7.0f * d
            strokeP.color = argb(rgb, alpha * 0.34f)
            nc.drawPath(path, strokeP)
            strokeP.strokeWidth = 2.0f * d
            strokeP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.25f), alpha * 0.65f)
            nc.drawPath(path, strokeP)
        }
    }
}
