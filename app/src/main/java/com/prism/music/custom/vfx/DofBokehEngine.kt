package com.prism.music.custom.vfx

import android.graphics.Canvas as AndroidCanvas
import com.prism.music.custom.argb
import com.prism.music.custom.lerpRgb
import com.prism.music.custom.moodHash01
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Optical Engine 2: [DofBokehEngine]
 *
 * Authentic Leica 3-tier Depth-of-Field optical bokeh engine (Far crisp -> Mid soft -> Near large
 * out-of-focus lens disks), plus specialized optical distributions:
 * - Wet-glass vertically elongated neon streetlamp bokeh (City Rain)
 * - Upper-half 1~2px pinpoint starfield with multi-frequency independent twinkle (Night Sky)
 * - High-density bottom-left to top-right Milky Way stardust band (Stardust / TitaniumMoonlight)
 * - Pure-white optical fuzz-halo dandelion seeds gliding up-right (Dandelion)
 * - Deep-sea rising micro-bubbles & bioluminescent plankton points (Deep Sea)
 * - Sunlit honey-gold bokeh clusters (Sunflowers) & soft upper pastel bokeh clouds (Pastel Clouds)
 */
internal object DofBokehEngine {
    private const val TWO_PI = (2.0 * PI).toFloat()

    fun draw(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        midHigh: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float = 0.35f,
    ) {
        if (vis <= 0.005f) return
        when (cfg.motion) {
            BokehMotion.TWINKLE_PINPOINT -> drawPinpointStarfield(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool, coverCenterYFraction)
            BokehMotion.MILKY_WAY_BAND -> drawMilkyWayBand(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool)
            BokehMotion.STRETCHED_VERTICAL_NEON -> drawStretchedVerticalNeon(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
            BokehMotion.DANDELION_HALO_SEED -> drawDandelionSeeds(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            BokehMotion.BIOLUMINESCENT_PLANKTON -> drawDeepSeaBubblesAndPlankton(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            BokehMotion.PASTEL_BOKEH_CLOUD -> drawPastelBokehClouds(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
            BokehMotion.BEAM_DUST -> drawBeamDust(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            BokehMotion.RISING_EMBERS -> drawRisingEmbers(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
            BokehMotion.WILLOW_FIREWORKS -> drawWillowFireworks(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool, coverCenterYFraction)
            BokehMotion.FIREFLY_WANDER -> drawFireflies(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
            BokehMotion.SKY_LANTERN_OVAL -> drawSkyLanterns(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            BokehMotion.HORIZONTAL_NEON_DRIFT -> drawHorizontalNeonDrift(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
            BokehMotion.MIRRORBALL_ARCS -> drawMirrorballArcs(nc, w, h, d, t, vis, midHigh, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
            BokehMotion.CHAMPAGNE_EFFERVESCENCE -> drawChampagneEffervescence(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool)
            BokehMotion.HEARTBEAT_SCREEN_BOKEH -> drawHeartbeatScreenBokeh(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
            BokehMotion.SPIRAL_UPDRAFT -> drawSpiralUpdraft(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool, coverCenterYFraction)
            BokehMotion.CORNER_WARM_LIGHTS -> drawCornerWarmLights(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
            else -> drawThreeTierDofBokeh(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
        }
    }

    private fun drawThreeTierDofBokeh(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        val fillP = pool.addFillPaint
        val total = min(cfg.farCount + cfg.midCount + cfg.nearCount, OpticalParticlePool.MAX_BOKEH)
        val farEnd = cfg.farCount.coerceAtMost(total)
        val midEnd = (farEnd + cfg.midCount).coerceAtMost(total)
        val ySpan = (cfg.yMaxNorm - cfg.yMinNorm).coerceAtLeast(0.15f)
        val pulseBoost = 1f + rms * 0.14f + bassBounce * 0.08f

        for (i in 0 until total) {
            val tier = when {
                i < farEnd -> 0
                i < midEnd -> 1
                else -> 2
            }
            val depth = when (tier) {
                0 -> 0.30f + (pool.bokehDepth[i] * 0.20f)
                1 -> 0.58f + (pool.bokehDepth[i] * 0.22f)
                else -> 0.90f + (pool.bokehDepth[i] * 0.10f)
            }
            val phase = pool.bokehPhase[i]
            val speedScale = when (tier) {
                0 -> 0.65f
                1 -> 1.00f
                else -> 1.32f
            }

            var xNorm: Float
            var yNorm: Float
            when (cfg.motion) {
                BokehMotion.FALL_SINE -> {
                    val yProg = wrap01(pool.bokehY[i] + t * cfg.speedNormPerSec * speedScale)
                    yNorm = cfg.yMinNorm + yProg * ySpan
                    val sway = sin(t * (0.70f + tier * 0.22f) + phase) * cfg.swayAmpNorm * (0.75f + 0.45f * depth)
                    xNorm = wrap01(pool.bokehX[i] + sway)
                }
                BokehMotion.RISE_BUOYANT -> {
                    val yProg = wrap01(pool.bokehY[i] - t * cfg.speedNormPerSec * speedScale)
                    yNorm = cfg.yMinNorm + yProg * ySpan
                    val sway = sin(t * 0.85f + phase) * cfg.swayAmpNorm
                    xNorm = wrap01(pool.bokehX[i] + sway)
                }
                BokehMotion.DRIFT_BREEZE -> {
                    val yProg = wrap01(pool.bokehY[i] - t * cfg.speedNormPerSec * 0.48f * speedScale)
                    val xProg = wrap01(pool.bokehX[i] + t * cfg.speedNormPerSec * 0.72f * speedScale)
                    yNorm = cfg.yMinNorm + yProg * ySpan + sin(t * 0.9f + phase) * 0.018f
                    xNorm = xProg
                }
                BokehMotion.VIBRATE_CLUSTER -> {
                    // Sunlit circular bokeh cluster gently pulsing & vibrating around the cover perimeter
                    val microVibX = sin(t * (1.2f + tier * 0.35f) + phase) * cfg.swayAmpNorm
                    val microVibY = cos(t * (0.95f + tier * 0.28f) + phase * 1.3f) * cfg.swayAmpNorm * 0.7f
                    var rxNorm = (pool.bokehX[i] + microVibX).coerceIn(0.03f, 0.97f)
                    var ryNorm = (cfg.yMinNorm + pool.bokehY[i] * ySpan + microVibY).coerceIn(cfg.yMinNorm, cfg.yMaxNorm)
                    if (OpticalCoverFrame.isOccludedByCover(rxNorm, ryNorm, w, h, coverCenterYFraction)) {
                        if (i % 3 == 0) {
                            rxNorm = OpticalCoverFrame.deflectXToSideCorridor(rxNorm, ryNorm, i, w, h, coverCenterYFraction)
                        } else {
                            ryNorm = OpticalCoverFrame.deflectYOutsideCover(rxNorm, ryNorm, i, w, h, coverCenterYFraction, cfg.yMaxNorm)
                        }
                    }
                    xNorm = rxNorm
                    yNorm = ryNorm
                }
                else -> {
                    xNorm = pool.bokehX[i]
                    yNorm = cfg.yMinNorm + pool.bokehY[i] * ySpan
                }
            }

            if (cfg.edgeBiasOnly) {
                // Keep outer-edge bokeh strictly in visible left/right margins outside album cover
                val side = if (i % 2 == 0) 0 else 1
                val edgeFrac = 0.025f + (pool.bokehX[i] * 0.072f)
                xNorm = if (side == 0) edgeFrac else (1f - edgeFrac)
            }

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val breathe = if (cfg.motion == BokehMotion.VIBRATE_CLUSTER) {
                0.68f + 0.32f * ((sin(t * (1.6f + (i % 4) * 0.35f) + phase) + 1f) * 0.5f)
            } else {
                0.82f + 0.18f * sin(t * 1.1f + phase)
            }

            val baseAlpha = when (tier) {
                0 -> cfg.farAlpha
                1 -> cfg.midAlpha
                else -> cfg.nearAlpha
            }
            val alpha = (baseAlpha * breathe * vis * mask).coerceIn(0f, 0.68f)
            if (alpha <= 0.006f) continue

            val radiusPx = when (tier) {
                0 -> cfg.farRadiusDp * (0.80f + pool.bokehSize[i] * 0.35f) * d
                1 -> cfg.midRadiusDp * (0.82f + pool.bokehSize[i] * 0.36f) * d
                else -> (cfg.nearMinRadiusDp + (cfg.nearMaxRadiusDp - cfg.nearMinRadiusDp) * ((pool.bokehSize[i] - 0.72f) / 0.56f).coerceIn(0f, 1f)) * d * pulseBoost
            }

            val rgb = pickColor3(pool.bokehColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val shader = when (tier) {
                0 -> pool.unitPinpointShader
                1 -> pool.unitSoftBokehShader
                else -> pool.unitLensDiskShader
            }
            val cx = xNorm * w
            val cy = yNorm * h
            // Leica Noctilux foreground chromatic rim dispersion (subtle 1.4dp optical aberration on near bokeh only)
            if (tier == 2 && alpha > 0.04f && radiusPx > 12f * d) {
                val shift = (1.35f * d).coerceAtMost(radiusPx * 0.08f)
                pool.drawRadialUnit(nc, cx - shift, cy, radiusPx * 1.03f, radiusPx * cfg.stretchY * 1.03f, lerpRgb(rgb, 0x67E8F9, 0.42f), alpha * 0.28f, pool.unitLensDiskShader, fillP)
                pool.drawRadialUnit(nc, cx + shift, cy, radiusPx * 1.03f, radiusPx * cfg.stretchY * 1.03f, lerpRgb(rgb, 0xFDBA74, 0.36f), alpha * 0.24f, pool.unitLensDiskShader, fillP)
            }
            pool.drawRadialUnit(nc, cx, cy, radiusPx, radiusPx * cfg.stretchY, rgb, alpha, shader, fillP)
        }
    }

    private fun drawStretchedVerticalNeon(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // City Rain: wet-window vertically smeared amber / cyan / rose streetlamp bokeh along sides & lower background
        val fillP = pool.addFillPaint
        val count = (cfg.midCount + cfg.nearCount).coerceIn(8, 22)
        val pulseAudio = 1f + rms * 0.18f + bassBounce * 0.12f

        for (i in 0 until count) {
            // Place primarily along left edge, right edge, and lower background reflection zone
            val xNorm = when (i % 4) {
                0 -> 0.04f + pool.bokehX[i] * 0.15f
                1 -> 0.81f + pool.bokehX[i] * 0.15f
                else -> 0.10f + pool.bokehX[i] * 0.80f
            }
            val yNorm = if (i % 4 <= 1) {
                0.24f + pool.bokehY[i] * 0.66f
            } else {
                0.76f + pool.bokehY[i] * 0.21f
            }

            val shimmer = 0.72f + 0.28f * sin(t * (1.2f + (i % 5) * 0.28f) + pool.bokehPhase[i])
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val isLarge = i < cfg.nearCount
            val baseA = if (isLarge) cfg.nearAlpha else cfg.midAlpha
            val alpha = (baseA * shimmer * vis * mask).coerceIn(0f, 0.50f)
            if (alpha <= 0.008f) continue

            val rx = (if (isLarge) cfg.nearMinRadiusDp else cfg.midRadiusDp * 2.2f) * (0.85f + pool.bokehSize[i] * 0.35f) * d * pulseAudio
            val ry = rx * cfg.stretchY.coerceAtLeast(2.2f)
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val cx = xNorm * w + sin(t * 0.35f + pool.bokehPhase[i]) * 4f * d
            val cy = yNorm * h
            val wetBeadShift = sin(t * 1.9f + pool.bokehPhase[i]) * ry * 0.14f

            // Outer stretched wet-glass halo
            pool.drawRadialUnit(nc, cx, cy, rx, ry, rgb, alpha, pool.unitSoftBokehShader, fillP)
            // Brighter vertical wet-window refraction core + slight downward liquid streak
            pool.drawRadialUnit(nc, cx, cy + wetBeadShift * 0.4f, rx * 0.44f, ry * 0.62f, lerpRgb(rgb, 0xFFFFFF, 0.36f), alpha * 0.72f, pool.unitSoftBokehShader, fillP)
            // Subtle glossy top-edge streetlamp reflection bead
            if (isLarge && alpha > 0.08f) {
                pool.drawRadialUnit(nc, cx, cy - ry * 0.24f + wetBeadShift * 0.5f, rx * 0.26f, rx * 0.38f, 0xFFFFFF, alpha * 0.44f, pool.unitPinpointShader, fillP)
            }
        }
    }

    private fun drawPinpointStarfield(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Night Sky / Cosmos: 1~2px pinpoint stars twinkling independently (0.15 <-> 0.65),
        // deflected cleanly outside the portrait album cover into top sky crown, side gutters & open horizon
        val count = min(cfg.microDensityCount, OpticalParticlePool.MAX_MICRO)
        val fillP = pool.addFillPaint
        val ySpan = (cfg.yMaxNorm - cfg.yMinNorm).coerceAtLeast(0.15f)
        val minA = cfg.twinkleMinAlpha
        val maxA = cfg.twinkleMaxAlpha
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        val lowerStarCap = maxOf(cfg.yMaxNorm, (coverBot + 0.24f).coerceAtMost(0.80f))

        for (i in 0 until count) {
            var xNorm = pool.microX[i]
            var yNorm = cfg.yMinNorm + pool.microY[i] * ySpan
            if (OpticalCoverFrame.isOccludedByCover(xNorm, yNorm, w, h, coverCenterYFraction)) {
                if (i % 3 == 0) {
                    xNorm = OpticalCoverFrame.deflectXToSideCorridor(xNorm, yNorm, i, w, h, coverCenterYFraction)
                } else {
                    yNorm = OpticalCoverFrame.deflectYOutsideCover(xNorm, yNorm, i, w, h, coverCenterYFraction, lowerStarCap)
                }
            }
            val wave = (sin(t * pool.microFreq[i] + pool.microPhase[i]) + 1f) * 0.5f
            // Sharpen twinkle slightly for realistic atmospheric scintillation
            val scint = wave * wave * (3f - 2f * wave)
            val starAlpha = minA + (maxA - minA) * scint
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (starAlpha * (1f + midHigh * 0.14f) * vis * mask).coerceIn(0f, 0.78f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val rgb = pickColor3(pool.microColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            // True 1..2px crisp pinpoint stars (with tiny airy disk halo on brightest 15%)
            val pxRadius = (0.75f + pool.microSize[i] * 0.75f) * (if (d > 2.2f) 1.35f else 1.0f)
            fillP.shader = null
            fillP.colorFilter = null
            fillP.color = argb(rgb, pool.clampAlpha(alpha))
            nc.drawCircle(cx, cy, pxRadius, fillP)

            if (i % 8 == 0 && scint > 0.64f) {
                // Leica optical 4-point diffraction cross on brightest zenith stars
                val spike = (3.8f + pool.microSize[i] * 2.4f * scint) * d
                pool.drawAnamorphicGlint(nc, cx, cy, spike, spike * 0.85f, rgb, alpha * 0.68f, 0.65f * d, pool.addStrokePaint, fillP)
            } else if (i % 7 == 0 && scint > 0.48f) {
                pool.drawRadialUnit(nc, cx, cy, pxRadius * 3.8f, pxRadius * 3.8f, rgb, alpha * 0.44f, pool.unitPinpointShader, fillP)
            }
        }
    }

    private fun drawMilkyWayBand(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Stardust: high-density silver-platinum stardust band diagonally crossing bottom-left -> top-right
        val count = min(cfg.microDensityCount, OpticalParticlePool.MAX_MICRO)
        val fillP = pool.addFillPaint

        // Dual-depth optical Milky Way galactic ribbon along bottom-left -> top-right diagonal (2D feathered, zero hard edges)
        val bandAlpha = (cfg.nearAlpha * vis).coerceIn(0f, 0.28f)
        if (bandAlpha > 0.008f) {
            val midMask = OpticalSpatialMask.factor(0.50f, 0.48f, maskStrength * 0.65f)
            val diagLen = kotlin.math.hypot(w.toDouble(), h.toDouble()).toFloat() * 0.66f
            val diagAngle = -kotlin.math.atan2((h * 0.74f).toDouble(), w.toDouble()).toFloat() * (180f / PI.toFloat())
            val breath = 0.88f + 0.12f * sin(t * 0.35f)
            // Wide outer cosmic indigo-violet nebula veil
            pool.drawFeatheredBeam(
                nc = nc,
                cx = w * 0.50f,
                cy = h * 0.48f,
                halfW = diagLen,
                halfL = min(w, h) * 0.19f,
                angleDeg = diagAngle,
                rgb = cfg.secondaryRgb,
                alpha = bandAlpha * 0.78f * breath * midMask,
                paint = fillP,
            )
            // Tighter inner luminous silver-platinum galactic core band
            pool.drawFeatheredBeam(
                nc = nc,
                cx = w * 0.50f,
                cy = h * 0.48f,
                halfW = diagLen * 0.86f,
                halfL = min(w, h) * 0.085f,
                angleDeg = diagAngle,
                rgb = cfg.primaryRgb,
                alpha = bandAlpha * 0.66f * breath * midMask,
                paint = pool.screenFillPaint,
            )
        }

        // Hundreds of ultra-fine depth-layered stardust grains along the diagonal band
        for (i in 0 until count) {
            val u = wrap01(pool.microX[i] + t * cfg.speedNormPerSec * (0.35f + 0.65f * pool.microDepth[i]))
            // Bottom-left (0.0, 0.86) -> Top-right (1.0, 0.12)
            val bandCenterY = 0.86f - u * 0.74f
            val spread = 0.22f * pool.microBandOffset[i]
            val xNorm = (u + spread * 0.30f).coerceIn(0.01f, 0.99f)
            val yNorm = (bandCenterY + spread).coerceIn(0.02f, 0.98f)

            val depth = pool.microDepth[i]
            val coreCloseness = (1f - kotlin.math.abs(pool.microBandOffset[i])).coerceIn(0.15f, 1f)
            val tw = 0.26f + 0.74f * ((sin(t * pool.microFreq[i] + pool.microPhase[i]) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.farAlpha * (0.45f + 0.55f * depth) * coreCloseness * tw * (1f + midHigh * 0.14f) * vis * mask).coerceIn(0f, 0.74f)
            if (alpha <= 0.008f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val rgb = pickColor3(pool.microColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val rPx = (0.55f + pool.microSize[i] * 0.95f * depth) * (if (d > 2f) 1.3f else 1.0f)

            if (i % 19 == 0 && tw > 0.72f) {
                // Brightest deep-field cluster star with tiny crisp cross diffraction glint
                pool.drawAnamorphicGlint(nc, cx, cy, rPx * 3.4f, rPx * 2.8f, rgb, alpha * 0.74f, 0.60f * d, pool.addStrokePaint, fillP)
            } else if (i % 7 == 0) {
                // Brighter deep-field cluster star with Leica soft corona + Airy pinpoint
                pool.drawRadialUnit(nc, cx, cy, rPx * 4.4f, rPx * 4.4f, rgb, alpha * 0.38f, pool.unitSoftCoronaShader, pool.screenFillPaint)
                pool.drawRadialUnit(nc, cx, cy, rPx * 2.6f, rPx * 2.6f, rgb, alpha * 0.88f, pool.unitPinpointShader, fillP)
            } else {
                fillP.shader = null
                fillP.colorFilter = null
                fillP.color = argb(rgb, pool.clampAlpha(alpha))
                nc.drawCircle(cx, cy, rPx, fillP)
            }
        }
    }

    private fun drawDandelionSeeds(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // 10~15 pure-white luminous core points surrounded by ultra-fine gossamer halo gliding up-right
        val count = cfg.midCount.coerceIn(10, 15)
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint

        for (i in 0 until count) {
            val depth = 0.42f + pool.bokehDepth[i] * 0.58f
            val speed = cfg.speedNormPerSec * (0.65f + 0.55f * depth)
            // Smooth upward-right breeze glide routed around the portrait cover so seeds stay visible
            val xNorm = wrap01(pool.bokehX[i] + t * speed * 0.78f + sin(t * 0.65f + pool.bokehPhase[i]) * 0.028f)
            val rawY = wrap01(pool.bokehY[i] - t * speed * 0.62f + cos(t * 0.52f + pool.bokehPhase[i]) * 0.018f)
            val yNorm = OpticalCoverFrame.deflectYOutsideCover(xNorm, rawY, i, w, h, coverCenterYFraction, 0.88f)

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val breathe = 0.78f + 0.22f * sin(t * 1.4f + pool.bokehPhase[i])
            val alpha = (cfg.farAlpha * (0.60f + 0.40f * depth) * breathe * vis * mask).coerceIn(0f, 0.58f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val haloR = (cfg.midRadiusDp * (0.85f + pool.bokehSize[i] * 0.50f) * depth) * d

            // 1) Ultra-fine gossamer fuzzy outer optical corona
            pool.drawRadialUnit(nc, cx, cy, haloR * 2.4f, haloR * 2.4f, cfg.secondaryRgb, alpha * 0.44f, pool.unitSoftCoronaShader, pool.screenFillPaint)
            // 2) Delicate translucent radial gossamer ring (Leica dual-layer optical halo, zero vector circle!)
            pool.drawRadialUnit(nc, cx, cy, haloR * 1.08f, haloR * 1.08f, cfg.primaryRgb, alpha * 0.36f, pool.unitOpticalRingShader, pool.screenFillPaint)
            pool.drawOpticalRing(nc, cx, cy, haloR * 0.85f, cfg.primaryRgb, alpha * 0.30f, 0.60f * d, coronaWidthMul = 3.8f, coronaAlphaScale = 0.34f, corePaint = strokeP)
            // 3) Crisp pure-white luminous core point
            pool.drawRadialUnit(nc, cx, cy, (1.9f + depth * 1.4f) * d, (1.9f + depth * 1.4f) * d, cfg.primaryRgb, alpha, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawDeepSeaBubblesAndPlankton(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
    ) {
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint

        // 1) Deep-cyan bioluminescent plankton micro-dots slowly drifting
        val planktonCount = min(cfg.farCount, OpticalParticlePool.MAX_BOKEH / 2)
        for (i in 0 until planktonCount) {
            val xNorm = wrap01(pool.bokehX[i] + sin(t * 0.32f + pool.bokehPhase[i]) * 0.035f)
            val yNorm = wrap01(pool.bokehY[i] - t * 0.018f * (0.6f + pool.bokehDepth[i]))
            val pulse = (sin(t * (1.2f + (i % 4) * 0.4f) + pool.bokehPhase[i]) + 1f) * 0.5f
            val glow = pulse * pulse
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.farAlpha * (0.25f + 0.75f * glow) * (1f + rms * 0.18f) * vis * mask).coerceIn(0f, 0.58f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val r = (cfg.farRadiusDp * (0.7f + pool.bokehSize[i] * 0.6f)) * d
            pool.drawRadialUnit(nc, cx, cy, r * 2.4f, r * 2.4f, cfg.primaryRgb, alpha * 0.85f, pool.unitPinpointShader, fillP)
        }

        // 2) Fine transparent micro-bubbles rising vertically from bottom
        val bubbleCount = min(cfg.midCount, 24)
        strokeP.shader = null
        strokeP.colorFilter = null
        for (j in 0 until bubbleCount) {
            val idx = planktonCount + j
            if (idx >= OpticalParticlePool.MAX_BOKEH) break
            val depth = 0.35f + pool.bokehDepth[idx] * 0.65f
            val yNorm = wrap01(pool.bokehY[idx] - t * cfg.speedNormPerSec * (0.65f + 0.55f * depth))
            val wobbleX = sin(t * 2.1f + pool.bokehPhase[idx]) * 0.012f * depth
            val xNorm = wrap01(pool.bokehX[idx] + wobbleX)

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.midAlpha * (0.55f + 0.45f * depth) * vis * mask).coerceIn(0f, 0.48f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val r = (cfg.midRadiusDp * (0.55f + pool.bokehSize[idx] * 0.65f) * depth) * d

            // Leica dual-layer transparent refractive bubble rim + inner cyan caustic bounce + top-left specular dot
            pool.drawRadialUnit(nc, cx, cy, r * 1.38f, r * 1.38f, cfg.secondaryRgb, alpha * 0.34f, pool.unitOpticalRingShader, pool.screenFillPaint)
            pool.drawOpticalRing(nc, cx, cy, r, cfg.secondaryRgb, alpha * 0.72f, (0.72f + 0.32f * depth) * d, coronaWidthMul = 3.4f, coronaAlphaScale = 0.30f, corePaint = strokeP)
            pool.drawRadialUnit(nc, cx - r * 0.32f, cy - r * 0.32f, (r * 0.38f).coerceAtLeast(1.2f), (r * 0.38f).coerceAtLeast(1.2f), 0xFFFFFF, alpha * 0.88f, pool.unitPinpointShader, fillP)
            pool.drawRadialUnit(nc, cx + r * 0.26f, cy + r * 0.30f, (r * 0.28f).coerceAtLeast(0.9f), (r * 0.28f).coerceAtLeast(0.9f), cfg.primaryRgb, alpha * 0.52f, pool.unitSoftCoronaShader, pool.screenFillPaint)
        }
    }

    private fun drawPastelBokehClouds(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Pastel Clouds: Obsidian floor (y > 0.68f) strictly preserved; cozy overlapping rose/lavender/peach
        // soft bokeh clouds frame the top sky crown, peeking cover flanks, and immediately below cover!
        val fillP = pool.screenFillPaint
        val count = cfg.nearCount.coerceIn(6, 14)
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        val breatheAudio = 1f + rms * 0.12f

        for (i in 0 until count) {
            val depth = 0.45f + pool.bokehDepth[i] * 0.55f
            val driftX = wrap01(pool.bokehX[i] + t * cfg.speedNormPerSec * (0.55f + 0.45f * depth))
            val swayY = sin(t * 0.38f + pool.bokehPhase[i]) * 0.020f
            val xNorm: Float
            val yNorm: Float
            when (i % 3) {
                0 -> {
                    // Visible top sky crown above album cover
                    xNorm = driftX
                    yNorm = (0.025f + pool.bokehY[i] * (coverTop - 0.015f).coerceAtLeast(0.06f) + swayY).coerceIn(0.02f, coverTop + 0.02f)
                }
                1 -> {
                    // Peeking left & right outer cover flanks
                    xNorm = if (i % 2 == 0) (0.02f + pool.bokehX[i] * 0.10f) else (0.88f + pool.bokehX[i] * 0.10f)
                    yNorm = (coverTop + pool.bokehY[i] * (coverBot - coverTop) + swayY).coerceIn(0.06f, coverBot + 0.05f)
                }
                else -> {
                    // Soft pastel halo emerging cleanly beneath the album cover while preserving Obsidian floor
                    xNorm = driftX
                    yNorm = (coverBot + 0.015f + pool.bokehY[i] * 0.095f + swayY).coerceIn(coverBot, 0.65f)
                }
            }
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val shimmer = 0.80f + 0.20f * sin(t * 0.65f + pool.bokehPhase[i])
            val alpha = (cfg.nearAlpha * shimmer * vis * mask).coerceIn(0f, 0.42f)
            if (alpha <= 0.008f) continue

            val rx = (cfg.nearMinRadiusDp + (cfg.nearMaxRadiusDp - cfg.nearMinRadiusDp) * pool.bokehSize[i].coerceIn(0.6f, 1.3f)) * d * breatheAudio
            val ry = rx * 0.62f
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, rx, ry, rgb, alpha, pool.unitSoftBokehShader, fillP)
        }

        // Delicate luminous pastel dust motes framing top crown & cover horizon
        val moteCount = min(cfg.farCount, 20)
        for (j in 0 until moteCount) {
            val idx = count + j
            val xNorm = wrap01(pool.bokehX[idx] + t * cfg.speedNormPerSec * 0.45f)
            val rawY = 0.03f + pool.bokehY[idx] * 0.58f
            val yNorm = OpticalCoverFrame.deflectYOutsideCover(xNorm, rawY, j, w, h, coverCenterYFraction, 0.64f)
            val tw = 0.45f + 0.55f * ((sin(t * 1.4f + pool.bokehPhase[idx]) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.farAlpha * tw * vis * mask).coerceIn(0f, 0.46f)
            if (alpha <= 0.01f) continue
            val rgb = pickColor3(j, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, cfg.farRadiusDp * d * 1.8f, cfg.farRadiusDp * d * 1.8f, rgb, alpha, pool.unitSoftBokehShader, fillP)
        }
    }

    private fun drawBeamDust(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Golden Hour: warm golden dust motes sparkling STRICTLY inside the diagonal top-left window Light Shaft
        // Extended through the open lower horizon so sunlit motes shimmer both at top-left crown & below cover
        val fillP = pool.addFillPaint
        val count = min(cfg.farCount + cfg.midCount, OpticalParticlePool.MAX_BOKEH)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until count) {
            val u = wrap01(pool.bokehY[i] + t * cfg.speedNormPerSec * (0.55f + 0.55f * pool.bokehDepth[i]))
            val lateral = (pool.bokehX[i] - 0.5f) * 2f // -1..1 across beam width
            // Beam starts top-left (0.06, 0.03) and pours diagonally down-right to (0.86, 0.90)
            val beamX = 0.06f + u * 0.78f + lateral * (0.09f + u * 0.14f) + sin(t * 0.65f + pool.bokehPhase[i]) * 0.015f
            val beamY = 0.03f + u * 0.87f + lateral * 0.05f + cos(t * 0.52f + pool.bokehPhase[i]) * 0.012f
            if (beamX !in 0.01f..0.99f || beamY !in 0.01f..0.95f) continue

            // Soft attenuation toward shaft borders so motes glow ONLY inside the sunbeam
            val insideBeam = (1f - abs(lateral)).coerceIn(0f, 1f)
            val endFade = sin(u * PI.toFloat()).coerceIn(0f, 1f)
            val twinkle = 0.38f + 0.62f * ((sin(t * (1.8f + (i % 4) * 0.45f) + pool.bokehPhase[i]) + 1f) * 0.5f)
            val emergeBoost = if (beamY >= coverBot || beamX < 0.16f) 1.18f else 1.0f
            val mask = OpticalSpatialMask.factor(beamX, beamY, maskStrength)
            val alpha = (cfg.farAlpha * insideBeam * endFade * twinkle * emergeBoost * vis * mask).coerceIn(0f, 0.62f)
            if (alpha <= 0.01f) continue

            val r = (cfg.farRadiusDp * (0.78f + pool.bokehSize[i] * 0.85f)) * d
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, beamX * w, beamY * h, r * 2.2f, r * 2.2f, rgb, alpha, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawRisingEmbers(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Flame: hot orange embers rising in streamlined thermal curves from bottom edge & cooling/fading as they ascend
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val count = min(cfg.farCount + cfg.midCount, OpticalParticlePool.MAX_BOKEH)
        val lift = 1f + rms * 0.25f + bassBounce * 0.20f

        for (i in 0 until count) {
            val depth = 0.35f + pool.bokehDepth[i] * 0.65f
            val u = wrap01(pool.bokehY[i] + t * cfg.speedNormPerSec * (0.65f + 0.60f * depth) * lift)
            val yNorm = 0.99f - u * 0.86f
            val curl = sin(u * 6.5f + pool.bokehPhase[i] + t * 1.4f) * (0.04f + 0.03f * depth)
            val xNorm = (pool.bokehX[i] + curl).coerceIn(0.02f, 0.98f)

            val fadeIn = (u / 0.12f).coerceIn(0f, 1f)
            val coolFade = (1f - u) * (1f - u * 0.55f)
            val flicker = 0.68f + 0.32f * sin(t * (5.2f + (i % 5) * 1.3f) + pool.bokehPhase[i])
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.farAlpha * fadeIn * coolFade * flicker * vis * mask).coerceIn(0f, 0.68f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            // Color cools from incandescent gold -> hot orange -> deep vermilion as ember ascends
            val rgb = if (u < 0.35f) {
                lerpRgb(cfg.tertiaryRgb, cfg.primaryRgb, u / 0.35f)
            } else {
                lerpRgb(cfg.primaryRgb, cfg.secondaryRgb, ((u - 0.35f) / 0.65f).coerceIn(0f, 1f))
            }
            val r = (cfg.farRadiusDp * (0.7f + pool.bokehSize[i] * 0.9f) * depth) * d
            val tailDy = (8f + 12f * depth) * d
            pool.drawTaperedStreak(nc, cx - curl * 45f, cy + tailDy, cx, cy, rgb, alpha * 0.55f, r * 0.85f, strokeP)
            pool.drawRadialUnit(nc, cx, cy, r * 2.2f, r * 2.2f, rgb, alpha, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawWillowFireworks(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Fireworks (ZERO primary colors!): champagne gold & silver-white spherical willow blooms
        // Placed strictly in unobstructed sky crowns (top-left/top-right) & open lower flanks below cover
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val shells = 3
        val sparksPerShell = 26
        val period = 4.6f
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (s in 0 until shells) {
            val shifted = t + s * (period / shells)
            val cycleIdx = floor((shifted / period).toDouble()).toInt()
            val u = (shifted - cycleIdx * period) / period
            if (u < 0.04f || u > 0.94f) continue
            val life = (u - 0.04f) / 0.90f

            val rX = moodHash01(cycleIdx * 1741 + s * 97 + 11)
            val rY = moodHash01(cycleIdx * 2311 + s * 53 + 29)
            val slot = (s + (cycleIdx and 1)) % 3
            val oxNorm: Float
            val oyNorm: Float
            when (slot) {
                0 -> {
                    // Upper-left open sky crown
                    oxNorm = 0.14f + rX * 0.16f
                    oyNorm = 0.048f + rY * (coverTop - 0.065f).coerceAtLeast(0.035f)
                }
                1 -> {
                    // Upper-right open sky crown
                    oxNorm = 0.70f + rX * 0.16f
                    oyNorm = 0.048f + rY * (coverTop - 0.065f).coerceAtLeast(0.035f)
                }
                else -> {
                    // Open lower-flank horizon cleanly emerging below cover
                    oxNorm = if ((cycleIdx + s) % 2 == 0) (0.16f + rX * 0.18f) else (0.66f + rX * 0.18f)
                    oyNorm = (coverBot + 0.055f + rY * 0.085f).coerceAtMost(0.72f)
                }
            }
            val ox = oxNorm * w
            val oy = oyNorm * h
            val maxR = min(w, h) * (0.17f + moodHash01(cycleIdx * 641 + s * 19) * 0.08f)
            val gravity = maxR * 0.66f

            // Initial subtle champagne bloom flash at center of burst
            if (life < 0.24f) {
                val flashA = ((1f - life / 0.24f) * cfg.farAlpha * 0.90f * vis).coerceIn(0f, 0.48f)
                pool.drawRadialUnit(nc, ox, oy, maxR * 0.48f, maxR * 0.48f, cfg.primaryRgb, flashA, pool.unitSoftBokehShader, fillP)
            }

            // Decelerating spherical radial expansion + graceful downward gravity willow droop
            val expand = 1f - (1f - life) * (1f - life) * (1f - life)
            val prevLife = (life - 0.10f).coerceAtLeast(0f)
            val prevExpand = 1f - (1f - prevLife) * (1f - prevLife) * (1f - prevLife)
            val fadeOut = (1f - life) * (1f - life * 0.55f)

            for (k in 0 until sparksPerShell) {
                val angle = (k.toFloat() / sparksPerShell) * TWO_PI + moodHash01(cycleIdx * 919 + k * 37 + s) * 0.22f
                val radScale = 0.52f + moodHash01(cycleIdx * 1301 + k * 71 + s) * 0.58f
                val vx = cos(angle) * maxR * radScale
                val vy = sin(angle) * maxR * radScale

                val px = ox + vx * expand
                val py = oy + vy * expand + gravity * life * life
                val tx = ox + vx * prevExpand
                val ty = oy + vy * prevExpand + gravity * prevLife * prevLife

                val xNorm = (px / w).coerceIn(0f, 1f)
                val yNorm = (py / h).coerceIn(0f, 1f)
                val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
                val sparkle = 0.62f + 0.38f * sin(t * 11f + k * 2.1f + s)
                val alpha = (cfg.farAlpha * fadeOut * sparkle * (1f + midHigh * 0.16f) * vis * mask).coerceIn(0f, 0.64f)
                if (alpha <= 0.01f) continue

                val rgb = if (k % 3 == 0) cfg.secondaryRgb else if (k % 3 == 1) cfg.primaryRgb else cfg.tertiaryRgb
                pool.drawTaperedStreak(nc, tx, ty, px, py, rgb, alpha * 0.78f, 1.05f * d, strokeP)
                pool.drawRadialUnit(nc, px, py, 2.2f * d, 2.2f * d, 0xFFFFFF, alpha * 0.92f, pool.unitPinpointShader, fillP)
                // Second-stage brocade champagne glitter crackle along drooping willow tips
                if (life in 0.42f..0.88f && k % 2 == 0 && sparkle > 0.78f) {
                    val gx = (tx + px) * 0.5f + sin(t * 14f + k) * 2.2f * d
                    val gy = (ty + py) * 0.5f + cos(t * 12f + k) * 2.2f * d
                    pool.drawRadialUnit(nc, gx, gy, 1.8f * d, 1.8f * d, 0xFEF3C7, alpha * 0.76f, pool.unitPinpointShader, fillP)
                }
            }
        }
    }

    private fun drawFireflies(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Fireflies: 12~18 pale yellow-green & gold soft point lights (3~5dp) drifting slowly on irregular curves
        // Deflected cleanly outside the portrait cover so all 12~18 luminous orbs stay visible
        val count = cfg.midCount.coerceIn(12, 18)
        val fillP = pool.addFillPaint

        for (i in 0 until count) {
            val ph = pool.bokehPhase[i]
            val f1 = 0.24f + (i % 5) * 0.06f
            val f2 = 0.18f + (i % 4) * 0.05f
            var xNorm = wrap01(pool.bokehX[i] + sin(t * f1 + ph) * 0.11f + cos(t * f2 * 1.7f + ph * 0.6f) * 0.05f)
            var yNorm = (0.06f + pool.bokehY[i] * 0.84f + cos(t * f2 + ph * 1.3f) * 0.09f + sin(t * f1 * 0.8f + ph) * 0.04f).coerceIn(0.04f, 0.92f)
            if (OpticalCoverFrame.isOccludedByCover(xNorm, yNorm, w, h, coverCenterYFraction)) {
                if (i % 3 == 0) {
                    xNorm = OpticalCoverFrame.deflectXToSideCorridor(xNorm, yNorm, i, w, h, coverCenterYFraction)
                } else {
                    yNorm = OpticalCoverFrame.deflectYOutsideCover(xNorm, yNorm, i, w, h, coverCenterYFraction, 0.90f)
                }
            }

            // Slow breathing bioluminescent glow cycle (on/off gently)
            val breathWave = (sin(t * (0.85f + (i % 4) * 0.28f) + ph * 2.1f) + 1f) * 0.5f
            val glow = breathWave * breathWave
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.midAlpha * (0.16f + 0.84f * glow) * (1f + rms * 0.14f) * vis * mask).coerceIn(0f, 0.62f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            // True 3~5dp soft bioluminescent point lights
            val coreR = (cfg.midRadiusDp * (0.75f + pool.bokehSize[i] * 0.35f)) * d
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, cx, cy, coreR * 2.8f, coreR * 2.8f, rgb, alpha * 0.46f, pool.unitSoftBokehShader, fillP)
            pool.drawRadialUnit(nc, cx, cy, coreR, coreR, lerpRgb(rgb, 0xFFFFFF, 0.32f), alpha, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawSkyLanterns(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Sky Lanterns: warm amber-gold vertical-oval soft bokeh rising very slowly bottom->top with 3-tier perspective depth
        val fillP = pool.addFillPaint
        val total = min(cfg.farCount + cfg.midCount + cfg.nearCount, OpticalParticlePool.MAX_BOKEH)
        val farEnd = cfg.farCount.coerceAtMost(total)
        val midEnd = (farEnd + cfg.midCount).coerceAtMost(total)

        for (i in 0 until total) {
            val tier = when {
                i < farEnd -> 0
                i < midEnd -> 1
                else -> 2
            }
            val depth = when (tier) {
                0 -> 0.32f + pool.bokehDepth[i] * 0.18f
                1 -> 0.58f + pool.bokehDepth[i] * 0.22f
                else -> 0.90f + pool.bokehDepth[i] * 0.10f
            }
            val speedScale = when (tier) {
                0 -> 0.52f
                1 -> 0.85f
                else -> 1.18f
            }
            val yNorm = wrap01(pool.bokehY[i] - t * cfg.speedNormPerSec * speedScale)
            val sway = sin(t * (0.45f + tier * 0.14f) + pool.bokehPhase[i]) * cfg.swayAmpNorm * (0.7f + 0.5f * depth)
            val xNorm = wrap01(pool.bokehX[i] + sway)

            val flicker = 0.82f + 0.18f * sin(t * (2.6f + (i % 4) * 0.5f) + pool.bokehPhase[i]) + rms * 0.08f
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val baseA = when (tier) {
                0 -> cfg.farAlpha
                1 -> cfg.midAlpha
                else -> cfg.nearAlpha
            }
            val alpha = (baseA * flicker * vis * mask).coerceIn(0f, 0.56f)
            if (alpha <= 0.008f) continue

            val rx = when (tier) {
                0 -> cfg.farRadiusDp * (0.85f + pool.bokehSize[i] * 0.30f) * d
                1 -> cfg.midRadiusDp * (0.85f + pool.bokehSize[i] * 0.32f) * d
                else -> (cfg.nearMinRadiusDp + (cfg.nearMaxRadiusDp - cfg.nearMinRadiusDp) * pool.bokehDepth[i]) * d
            }
            val ry = rx * cfg.stretchY.coerceAtLeast(1.38f) // Soft vertical oval lantern silhouette
            val cx = xNorm * w
            val cy = yNorm * h
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)

            pool.drawRadialUnit(nc, cx, cy, rx * 1.45f, ry * 1.38f, cfg.secondaryRgb, alpha * 0.48f, pool.unitSoftBokehShader, fillP)
            pool.drawRadialUnit(nc, cx, cy, rx, ry, rgb, alpha, pool.unitSoftBokehShader, fillP)
            // Warm glowing flame center inside the vertical oval
            pool.drawRadialUnit(nc, cx, cy + ry * 0.14f, rx * 0.44f, ry * 0.42f, 0xFDE68A, alpha * 0.82f, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawHorizontalNeonDrift(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Neon City: 3-tier out-of-focus deep cyan, magenta & amber circular bokeh orbs along lower & side margins drifting horizontally
        val fillP = pool.addFillPaint
        val total = min(cfg.farCount + cfg.midCount + cfg.nearCount, OpticalParticlePool.MAX_BOKEH)
        val farEnd = cfg.farCount.coerceAtMost(total)
        val midEnd = (farEnd + cfg.midCount).coerceAtMost(total)
        val audioBoost = 1f + rms * 0.15f + bassBounce * 0.10f

        for (i in 0 until total) {
            val tier = when {
                i < farEnd -> 0
                i < midEnd -> 1
                else -> 2
            }
            val dir = if (i % 3 == 0) -1f else 1f
            val tierSpeed = when (tier) {
                0 -> 0.44f
                1 -> 0.78f
                else -> 1.25f
            }
            val speed = cfg.speedNormPerSec * tierSpeed * (0.75f + 0.50f * pool.bokehDepth[i])
            val rawX = wrap01(pool.bokehX[i] + dir * t * speed)
            val isSideOrb = (i % 3 == 0)
            val xNorm = if (isSideOrb) {
                if (i % 2 == 0) 0.03f + rawX * 0.17f else 0.80f + rawX * 0.17f
            } else {
                rawX
            }
            val yNorm = if (isSideOrb) {
                0.20f + pool.bokehY[i] * 0.72f
            } else {
                0.66f + pool.bokehY[i] * 0.30f
            }

            val shimmer = 0.76f + 0.24f * sin(t * (1.1f + (i % 4) * 0.35f) + pool.bokehPhase[i])
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val baseA = when (tier) {
                0 -> cfg.farAlpha
                1 -> cfg.midAlpha
                else -> cfg.nearAlpha
            }
            val alpha = (baseA * shimmer * vis * mask).coerceIn(0f, 0.48f)
            if (alpha <= 0.008f) continue

            val rad = when (tier) {
                0 -> cfg.farRadiusDp * (0.85f + pool.bokehSize[i] * 0.40f)
                1 -> cfg.midRadiusDp * (0.85f + pool.bokehSize[i] * 0.45f)
                else -> cfg.nearMinRadiusDp + (cfg.nearMaxRadiusDp - cfg.nearMinRadiusDp) * pool.bokehDepth[i]
            } * d * audioBoost
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val shader = if (tier == 0) pool.unitSoftBokehShader else pool.unitLensDiskShader
            val orbPaint = if (tier == 2) pool.screenFillPaint else fillP
            if (tier >= 1) {
                pool.drawRadialUnit(nc, xNorm * w, yNorm * h, rad * 1.38f, rad * 1.38f, rgb, alpha * 0.34f, pool.unitSoftCoronaShader, pool.screenFillPaint)
            }
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, rad, rad, rgb, alpha, shader, orbPaint)
        }
    }

    private fun drawMirrorballArcs(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Club Party: silver & white mirrorball reflection dots revolving along wide circular arcs outside album cover
        val fillP = pool.addFillPaint
        val count = min(cfg.farCount + cfg.midCount, 44)
        val cx0 = w * 0.50f
        val cy0 = h * coverCenterYFraction
        val minDim = min(w, h)

        for (i in 0 until count) {
            val ringIdx = i % 5
            // Expand orbits to 0.46..0.78 * minDim so every ring sweeps visibly outside the portrait cover
            val orbitRx = minDim * (0.46f + ringIdx * 0.075f)
            val orbitRy = orbitRx * 0.88f
            val angVel = cfg.speedNormPerSec * (if (ringIdx % 2 == 0) 1f else -0.82f) * (1.25f - ringIdx * 0.12f)
            val angle = pool.bokehPhase[i] + t * angVel
            val px = cx0 + cos(angle) * orbitRx
            val py = cy0 + sin(angle) * orbitRy
            val xNorm = px / w
            val yNorm = py / h
            if (xNorm !in 0.01f..0.99f || yNorm !in 0.01f..0.99f) continue

            // Crisp rhythmic mirrorball facet glint
            val glint = 0.38f + 0.62f * ((sin(t * (3.2f + (i % 5) * 0.6f) + pool.bokehPhase[i]) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.farAlpha * glint * (1f + midHigh * 0.22f + bassBounce * 0.14f) * vis * mask).coerceIn(0f, 0.64f)
            if (alpha <= 0.01f) continue

            val rad = (cfg.farRadiusDp * (0.78f + pool.bokehSize[i] * 0.65f)) * d
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, px, py, rad * 2.4f, rad * 2.4f, rgb, alpha * 0.48f, pool.unitSoftBokehShader, fillP)
            pool.drawRadialUnit(nc, px, py, rad, rad, 0xFFFFFF, alpha, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawChampagneEffervescence(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Jazz Lounge: ultra-fine gold micro-effervescence bubbles rising vertically like champagne in crisp columns
        val fillP = pool.addFillPaint
        val count = min(cfg.farCount + cfg.midCount, 48)
        val columns = 6

        for (i in 0 until count) {
            val col = i % columns
            // Place crisp vertical effervescence streams gracefully framing sides & upper-mid
            val colX = when (col) {
                0 -> 0.08f
                1 -> 0.16f
                2 -> 0.26f
                3 -> 0.74f
                4 -> 0.84f
                else -> 0.92f
            }
            val depth = 0.38f + pool.bokehDepth[i] * 0.62f
            val yNorm = wrap01(pool.bokehY[i] - t * cfg.speedNormPerSec * (0.70f + 0.65f * depth))
            val microWobble = sin(t * 3.4f + pool.bokehPhase[i]) * 0.005f
            val xNorm = (colX + microWobble).coerceIn(0.02f, 0.98f)

            val sparkle = 0.58f + 0.42f * sin(t * (4.2f + (i % 4) * 0.8f) + pool.bokehPhase[i])
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.farAlpha * (0.55f + 0.45f * depth) * sparkle * (1f + midHigh * 0.15f) * vis * mask).coerceIn(0f, 0.58f)
            if (alpha <= 0.01f) continue

            val r = (cfg.farRadiusDp * (0.65f + pool.bokehSize[i] * 0.65f) * depth) * d
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, r * 2.0f, r * 2.0f, rgb, alpha, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawHeartbeatScreenBokeh(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Love (ZERO heart stickers!): warm rose-gold, blush pink, candle-amber soft bokeh orbs using BlendMode.SCREEN floating upward on a heartbeat rhythm
        val screenP = pool.screenFillPaint
        val total = min(cfg.farCount + cfg.midCount + cfg.nearCount, OpticalParticlePool.MAX_BOKEH)
        val farEnd = cfg.farCount.coerceAtMost(total)
        val midEnd = (farEnd + cfg.midCount).coerceAtMost(total)

        // Realistic organic double-beat (lub-dub) heartbeat rhythm (~66 bpm, period ~0.92s)
        val beatU = wrap01(t / 0.92f)
        val lub = if (beatU < 0.16f) sin((beatU / 0.16f) * PI.toFloat()) else 0f
        val dub = if (beatU in 0.22f..0.38f) sin(((beatU - 0.22f) / 0.16f) * PI.toFloat()) * 0.65f else 0f
        val heartPulse = (lub + dub).coerceIn(0f, 1f) + bassBounce * 0.15f
        val sizeScale = 1f + heartPulse * 0.14f
        val lumScale = 0.80f + heartPulse * 0.28f + rms * 0.10f

        for (i in 0 until total) {
            val tier = when {
                i < farEnd -> 0
                i < midEnd -> 1
                else -> 2
            }
            val speedScale = when (tier) {
                0 -> 0.58f
                1 -> 0.88f
                else -> 1.15f
            }
            val yNorm = wrap01(pool.bokehY[i] - t * cfg.speedNormPerSec * speedScale)
            val sway = sin(t * (0.55f + tier * 0.18f) + pool.bokehPhase[i]) * cfg.swayAmpNorm
            val xNorm = wrap01(pool.bokehX[i] + sway)

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val baseA = when (tier) {
                0 -> cfg.farAlpha
                1 -> cfg.midAlpha
                else -> cfg.nearAlpha
            }
            val alpha = (baseA * lumScale * vis * mask).coerceIn(0f, 0.56f)
            if (alpha <= 0.008f) continue

            val rad = when (tier) {
                0 -> cfg.farRadiusDp * (0.85f + pool.bokehSize[i] * 0.35f) * d * sizeScale
                1 -> cfg.midRadiusDp * (0.85f + pool.bokehSize[i] * 0.40f) * d * sizeScale
                else -> (cfg.nearMinRadiusDp + (cfg.nearMaxRadiusDp - cfg.nearMinRadiusDp) * pool.bokehDepth[i]) * d * sizeScale
            }
            val rgb = pickColor3(pool.bokehColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val shader = if (tier == 2) pool.unitLensDiskShader else pool.unitSoftBokehShader
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, rad, rad, rgb, alpha, shader, screenP)
        }
    }

    private fun drawSpiralUpdraft(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Arcane Magic (ZERO magic circles!): fine golden stardust swirling upward along a 3D helical Spiral Updraft
        // Smoothly bows outward around the portrait album cover so particles coil visibly around its left & right edges
        val fillP = pool.addFillPaint
        val count = min(cfg.microDensityCount, OpticalParticlePool.MAX_MICRO)
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until count) {
            val u = wrap01(pool.microY[i] + t * cfg.speedNormPerSec * (0.55f + 0.65f * pool.microDepth[i]))
            val yNorm = 0.96f - u * 0.92f
            val helixAngle = u * TWO_PI * 2.2f + pool.microPhase[i] + t * (0.55f + pool.microDepth[i] * 0.35f)
            var spiralRadius = (0.16f + u * 0.28f) * (0.68f + 0.52f * pool.microX[i])
            if (w < h && yNorm in coverTop..coverBot) {
                // Bow helix cleanly around outer cover borders when passing through the artwork band
                val centerProximity = 1f - abs((yNorm - coverCenterYFraction) / ((coverBot - coverTop) * 0.5f).coerceAtLeast(0.1f)).coerceIn(0f, 1f)
                spiralRadius = maxOf(spiralRadius, 0.42f + centerProximity * 0.065f)
            }
            val xNorm = (0.50f + cos(helixAngle) * spiralRadius).coerceIn(0.02f, 0.98f)
            val depthFront = (sin(helixAngle) + 1f) * 0.5f // 0 = back of helix, 1 = front

            val edgeFade = sin(u * PI.toFloat()).coerceIn(0f, 1f)
            val twinkle = 0.45f + 0.55f * ((sin(t * pool.microFreq[i] + pool.microPhase[i]) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.farAlpha * edgeFade * (0.38f + 0.62f * depthFront) * twinkle * (1f + midHigh * 0.16f) * vis * mask).coerceIn(0f, 0.66f)
            if (alpha <= 0.01f) continue

            val r = (cfg.farRadiusDp * (0.65f + depthFront * 0.95f) * (0.7f + pool.microSize[i] * 0.5f)) * d
            val rgb = pickColor3(pool.microColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, r * 2.4f, r * 2.4f, rgb, alpha, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawCornerWarmLights(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: DofBokehLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Snowy Eve (ZERO santa/tree icons!): warm champagne-gold & deep-crimson out-of-focus bokeh tree lights
        // Pinned cleanly to lower corners and outer left/right borders outside the portrait album cover
        val fillP = pool.addFillPaint
        val count = min(cfg.midCount + cfg.nearCount, 22)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until count) {
            val isLarge = i < cfg.nearCount
            val xNorm = when (i % 4) {
                0 -> 0.03f + pool.bokehX[i] * 0.22f
                1 -> 0.75f + pool.bokehX[i] * 0.22f
                2 -> 0.025f + pool.bokehX[i] * 0.068f
                else -> 0.907f + pool.bokehX[i] * 0.068f
            }
            val yNorm = when (i % 4) {
                0, 1 -> 0.72f + pool.bokehY[i] * 0.25f
                else -> (coverBot - 0.12f).coerceAtLeast(0.30f) + pool.bokehY[i] * 0.52f
            }.coerceIn(0.06f, 0.97f)

            // Cozy slow twinkling Christmas fairy-light cadence
            val twinkle = 0.48f + 0.52f * ((sin(t * (1.3f + (i % 5) * 0.35f) + pool.bokehPhase[i]) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val baseA = if (isLarge) cfg.nearAlpha else cfg.midAlpha
            val alpha = (baseA * twinkle * (1f + rms * 0.12f) * vis * mask).coerceIn(0f, 0.52f)
            if (alpha <= 0.008f) continue

            val rad = (if (isLarge) {
                cfg.nearMinRadiusDp + (cfg.nearMaxRadiusDp - cfg.nearMinRadiusDp) * pool.bokehDepth[i]
            } else {
                cfg.midRadiusDp * (0.85f + pool.bokehSize[i] * 0.45f)
            }) * d
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val shader = if (isLarge) pool.unitLensDiskShader else pool.unitSoftBokehShader
            val orbPaint = if (isLarge) pool.screenFillPaint else fillP
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, rad * 1.36f, rad * 1.36f, rgb, alpha * 0.34f, pool.unitSoftCoronaShader, pool.screenFillPaint)
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, rad, rad, rgb, alpha, shader, orbPaint)
        }
    }
}
