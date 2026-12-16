package com.prism.music.custom.vfx

import android.graphics.Canvas as AndroidCanvas
import com.prism.music.custom.argb
import com.prism.music.custom.lerpRgb
import com.prism.music.custom.moodHash01
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Optical Engine 5: [FlareHaloEngine]
 *
 * Leica cinema lens flares, volumetric light shafts, sheet lightning, orbital arcs,
 * and specular water reflections — strictly zero allocations per frame:
 * - Diagonal volumetric God Rays (Forest komorebi, Sunflowers beams, Golden Hour)
 * - Deep-cloud Sheet Lightning flash + cooling afterglow every 5~8s (Storm, ZERO zigzag bolts!)
 * - Horizon diamond micro-glints sparkling briefly along waterline (Sun Glint)
 * - Shimmering silver-white vertical Moon-Path water reflection column (Midnight Sea)
 * - Ultra-fine geometric Orbital Arc slowly revolving around album center (Cosmos)
 * - Velvet / warm / platinum volumetric Rim Glow Backlight & horizontal Anamorphic Lens Flare
 */
internal object FlareHaloEngine {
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
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        if (vis <= 0.005f) return
        when (cfg.mode) {
            FlareMode.GOD_RAYS_DIAGONAL -> drawGodRays(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            FlareMode.SHEET_LIGHTNING -> drawSheetLightning(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            FlareMode.SUN_GLINT_HORIZON -> drawSunGlintHorizon(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool)
            FlareMode.MOON_PATH_COLUMN -> drawMoonPathColumn(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            FlareMode.ORBITAL_ARC -> drawOrbitalArc(nc, w, h, d, t, vis, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.RIM_GLOW_BACKLIGHT -> drawRimGlowBacklight(nc, w, h, d, t, vis, rms, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.ANAMORPHIC_FLARE -> drawAnamorphicFlare(nc, w, h, d, t, vis, midHigh, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.LUNAR_RING_HALO -> drawLunarRingHalo(nc, w, h, d, t, vis, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.VINYL_GROOVE_SHEEN -> drawVinylGrooveSheen(nc, w, h, d, t, vis, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.CANDLE_ORGANIC_FLICKER -> drawCandleOrganicFlicker(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            FlareMode.DIAMOND_GLINTS -> drawDiamondGlints(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool)
            FlareMode.CAUSTIC_SHARDS -> drawCausticShards(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool)
        }
    }

    private fun drawGodRays(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Slow-swaying diagonal volumetric sunlight shafts (Forest komorebi, Sunflowers, Spring, Golden Hour)
        val fillP = pool.addFillPaint
        val rays = cfg.rayCount.coerceIn(2, 7)
        val anchorX = w * cfg.anchorXNorm
        val anchorY = h * cfg.anchorYNorm
        val rayLen = h * cfg.radiusFraction.coerceIn(0.42f, 0.92f)
        val audioLift = 1f + rms * 0.16f

        // Soft volumetric source crown
        pool.drawRadialUnit(
            nc = nc,
            cx = anchorX,
            cy = anchorY,
            radiusX = w * 0.44f,
            radiusY = h * 0.24f,
            rgb = cfg.primaryRgb,
            alpha = (cfg.peakAlpha * 0.52f * vis).coerceIn(0f, 0.36f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        for (i in 0 until rays) {
            val frac = if (rays <= 1) 0.5f else i.toFloat() / (rays - 1)
            val spreadAngle = cfg.angleDeg + (frac - 0.5f) * 26f + sin(t * cfg.speed + i * 1.35f) * 3.2f
            val rad = spreadAngle * (PI.toFloat() / 180f)
            val dirX = -sin(rad)
            val dirY = cos(rad)
            val cx = anchorX + dirX * (rayLen * 0.46f) + (frac - 0.5f) * w * 0.22f
            val cy = anchorY + dirY * (rayLen * 0.46f)

            val breathe = 0.55f + 0.45f * ((sin(t * (cfg.speed * 1.4f + i * 0.25f) + i * 2.1f) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor((cx / w).coerceIn(0f, 1f), (cy / h).coerceIn(0f, 1f), maskStrength)
            val alpha = (cfg.peakAlpha * 0.54f * breathe * audioLift * vis * mask).coerceIn(0f, 0.34f)
            if (alpha <= 0.008f) continue

            val halfW = (24f + (i % 3) * 14f) * d
            val rgb = if (i % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
            pool.drawFeatheredBeam(
                nc = nc,
                cx = cx,
                cy = cy,
                halfW = halfW,
                halfL = rayLen * 0.54f,
                angleDeg = spreadAngle,
                rgb = rgb,
                alpha = alpha,
                paint = fillP,
            )
        }
    }

    private fun drawSheetLightning(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Storm: irregular 5~8s deep-cloud white-blue sheet flash + cooling afterglow (ZERO zigzag lines!)
        val avgPeriod = ((cfg.periodMinSec + cfg.periodMaxSec) * 0.5f).coerceAtLeast(4.5f)
        val cycleIdx = floor((t / avgPeriod).toDouble()).toInt()
        val localT = t - cycleIdx * avgPeriod
        val jitter = moodHash01(cycleIdx * 1301 + 17) * (cfg.periodMaxSec - cfg.periodMinSec).coerceAtLeast(1f) * 0.6f
        val elapsed = localT - jitter
        if (elapsed < 0f || elapsed > 1.05f) return

        // Sharp sheet pulse + subtle secondary restrike + smooth exponential cooling glow
        val pulse1 = if (elapsed < 0.07f) {
            elapsed / 0.07f
        } else {
            exp(-((elapsed - 0.07f) * 6.8f).toDouble()).toFloat()
        }
        val pulse2 = if (elapsed in 0.16f..0.48f) {
            val e2 = elapsed - 0.16f
            0.55f * exp(-(e2 * 9.5f).toDouble()).toFloat()
        } else {
            0f
        }
        val flash = maxOf(pulse1, pulse2).coerceIn(0f, 1f)
        if (flash <= 0.015f) return

        val flashXNorm = 0.20f + moodHash01(cycleIdx * 2687 + 53) * 0.60f
        val flashYNorm = 0.07f + moodHash01(cycleIdx * 4219 + 29) * 0.15f
        val mask = OpticalSpatialMask.factor(flashXNorm, flashYNorm, maskStrength)
        val fillP = pool.addFillPaint
        val cx = flashXNorm * w
        val cy = flashYNorm * h

        // Deep-cloud wide scattered sheet glow
        val wideA = (cfg.peakAlpha * 0.85f * flash * vis * mask).coerceIn(0f, 0.52f)
        pool.drawRadialUnit(nc, cx, cy, w * 0.72f, h * 0.28f, cfg.secondaryRgb, wideA, pool.unitSoftBokehShader, fillP)
        // Brighter white-blue core buried inside upper clouds
        val coreA = (cfg.peakAlpha * 1.15f * flash * flash * vis * mask).coerceIn(0f, 0.58f)
        pool.drawRadialUnit(nc, cx, cy, w * 0.34f, h * 0.14f, cfg.primaryRgb, coreA, pool.unitSoftBokehShader, fillP)
    }

    private fun drawSunGlintHorizon(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Sun Glint: horizontal diamond micro-glints sparkling briefly & crisply along horizon band (below album to mid)
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val glintCount = (cfg.rayCount * 7).coerceIn(22, 42)
        val horizonY = cfg.anchorYNorm

        // Subtle horizontal sunlit waterline reflection sheen
        val sheenMask = OpticalSpatialMask.factor(0.50f, horizonY, maskStrength)
        pool.drawRadialUnit(
            nc = nc,
            cx = w * 0.50f,
            cy = h * horizonY,
            radiusX = w * 0.56f,
            radiusY = h * 0.055f,
            rgb = cfg.secondaryRgb,
            alpha = (cfg.peakAlpha * 0.34f * vis * sheenMask).coerceIn(0f, 0.22f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        for (i in 0 until glintCount) {
            val u = pool.microX[i]
            val spreadY = (pool.microY[i] - 0.5f) * 0.18f
            val xNorm = (0.04f + u * 0.92f + sin(t * 0.45f + pool.microPhase[i]) * 0.014f).coerceIn(0.02f, 0.98f)
            val yNorm = (horizonY + spreadY).coerceIn(0.32f, 0.78f)

            // Crisp diamond sparkle: short sharp peak then dark (pow 5)
            val wave = (sin(t * (2.6f + pool.microFreq[i] * 1.5f) + pool.microPhase[i]) + 1f) * 0.5f
            val sharp = wave * wave * wave * wave * wave
            if (sharp <= 0.06f) continue

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * 1.18f * sharp * (1f + midHigh * 0.18f) * vis * mask).coerceIn(0f, 0.62f)
            if (alpha <= 0.015f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val halfSpan = (5.5f + pool.microSize[i] * 11f * sharp) * d
            val rgb = if (i % 3 == 0) 0xFFFFFF else if (i % 3 == 1) cfg.primaryRgb else cfg.secondaryRgb

            // Crisp horizontal diamond glint streak + pinpoint core (Leica specular reflection)
            pool.drawTaperedStreak(nc, cx - halfSpan, cy, cx + halfSpan, cy, rgb, alpha, (0.95f + 0.55f * sharp) * d, strokeP)
            pool.drawRadialUnit(nc, cx, cy, halfSpan * 0.42f, (1.6f + sharp * 1.8f) * d, 0xFFFFFF, alpha * 0.92f, pool.unitPinpointShader, fillP)
            // Delicate tiny vertical specular cross on strongest glints only
            if (sharp > 0.68f) {
                val vSpan = halfSpan * 0.34f
                pool.drawTaperedStreak(nc, cx, cy - vSpan, cx, cy + vSpan, 0xFFFFFF, alpha * 0.65f, 0.75f * d, strokeP)
            }
        }
    }

    private fun drawMoonPathColumn(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Midnight Sea: silver-white shimmering moon-path water reflection column stretching from upper-center to bottom
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val cx = w * cfg.anchorXNorm
        val topY = h * cfg.anchorYNorm
        val botY = h * 0.95f
        val spanY = (botY - topY).coerceAtLeast(40f)

        // Subtle silver lunar zenith glow at top of the moon path
        pool.drawRadialUnit(
            nc = nc,
            cx = cx,
            cy = topY,
            radiusX = w * 0.32f,
            radiusY = h * 0.14f,
            rgb = cfg.primaryRgb,
            alpha = (cfg.peakAlpha * 0.56f * vis).coerceIn(0f, 0.34f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        // Shimmering horizontal water-ripple reflection bars tapering narrower at top and widening softly toward bottom
        val barCount = 18
        for (i in 0 until barCount) {
            val frac = i.toFloat() / (barCount - 1)
            val y = topY + frac * spanY
            val yNorm = y / h
            val rippleShift = sin(t * (1.35f + (i % 4) * 0.25f) + i * 1.3f) * (5f + frac * 14f) * d
            val halfW = (10f + frac * 54f + sin(t * 2.1f + i * 1.9f) * (4f + frac * 10f)) * d
            val shimmer = 0.42f + 0.58f * ((sin(t * (1.9f + (i % 3) * 0.45f) + i * 2.4f) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * (1.05f - frac * 0.35f) * shimmer * (1f + rms * 0.14f) * vis * mask).coerceIn(0f, 0.52f)
            if (alpha <= 0.01f) continue

            val rgb = if (i % 3 == 0) 0xFFFFFF else lerpRgb(cfg.primaryRgb, cfg.secondaryRgb, frac * 0.45f)
            val bx = cx + rippleShift
            val strokeW = (1.1f + frac * 1.2f) * d
            pool.drawTaperedStreak(nc, bx - halfW, y, bx + halfW, y, rgb, alpha, strokeW, strokeP)
            pool.drawRadialUnit(nc, bx, y, halfW * 0.55f, strokeW * 1.9f, rgb, alpha * 0.35f, pool.unitSoftBokehShader, fillP)
        }
    }

    private fun drawOrbitalArc(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Cosmos: ultra-fine geometric elliptical orbital arc revolving very slowly around album artwork center
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val cx = w * 0.50f
        val cy = h * coverCenterYFraction
        val rx = min(w, h) * cfg.radiusFraction.coerceIn(0.30f, 0.56f)
        val ry = rx * 0.46f
        val tiltDeg = cfg.angleDeg + sin(t * 0.08f) * 4f
        val mask = OpticalSpatialMask.factor(0.50f, coverCenterYFraction, maskStrength)
        val alpha = (cfg.peakAlpha * 0.78f * vis * mask).coerceIn(0f, 0.48f)
        if (alpha <= 0.01f) return

        val orbitAngle = t * cfg.speed
        val nodeXLocal = cos(orbitAngle) * rx
        val nodeYLocal = sin(orbitAngle) * ry

        nc.save()
        nc.translate(cx, cy)
        nc.rotate(tiltDeg)

        // Primary hairline geometric orbital ring
        strokeP.shader = null
        strokeP.colorFilter = null
        strokeP.strokeWidth = 0.85f * d
        strokeP.color = argb(cfg.primaryRgb, alpha * 0.52f)
        nc.drawOval(-rx, -ry, rx, ry, strokeP)

        // Secondary tilted faint orbital arc for cosmological depth
        nc.save()
        nc.rotate(-tiltDeg * 1.6f)
        strokeP.strokeWidth = 0.65f * d
        strokeP.color = argb(cfg.secondaryRgb, alpha * 0.30f)
        nc.drawOval(-rx * 1.18f, -ry * 0.88f, rx * 1.18f, ry * 0.88f, strokeP)
        nc.restore()

        // Luminous orbiting optical node + fine trailing arc glow
        pool.drawRadialUnit(nc, nodeXLocal, nodeYLocal, 10f * d, 10f * d, cfg.secondaryRgb, alpha * 0.68f, pool.unitSoftBokehShader, fillP)
        pool.drawRadialUnit(nc, nodeXLocal, nodeYLocal, 2.8f * d, 2.8f * d, 0xFFFFFF, alpha * 1.1f, pool.unitPinpointShader, fillP)

        nc.restore()
    }

    private fun drawRimGlowBacklight(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        val fillP = pool.addFillPaint
        val cx = w * cfg.anchorXNorm
        val cy = if (cfg.anchorYNorm < 0f) h * coverCenterYFraction else h * cfg.anchorYNorm
        val breathe = 0.86f + 0.14f * sin(t * cfg.speed) + rms * 0.14f
        val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, (cy / h).coerceIn(0f, 1f), maskStrength * 0.65f)
        val alpha = (cfg.peakAlpha * 0.72f * breathe * vis * mask).coerceIn(0f, 0.44f)
        if (alpha <= 0.008f) return

        val rad = min(w, h) * cfg.radiusFraction.coerceIn(0.28f, 0.90f)
        pool.drawRadialUnit(nc, cx, cy, rad, rad * 0.85f, cfg.primaryRgb, alpha, pool.unitSoftBokehShader, fillP)
        pool.drawRadialUnit(nc, cx, cy, rad * 0.50f, rad * 0.46f, cfg.secondaryRgb, alpha * 0.58f, pool.unitSoftBokehShader, fillP)
    }

    private fun drawAnamorphicFlare(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Horizontal Leica anamorphic cinema lens flare streak + crisp focal core (anchorYNorm < 0 locks to album center!)
        val fillP = pool.addFillPaint
        val lockedAlbumCenter = cfg.anchorYNorm < 0f
        val baseYNorm = if (lockedAlbumCenter) coverCenterYFraction else cfg.anchorYNorm
        val cx = w * (cfg.anchorXNorm + sin(t * cfg.speed * 0.7f) * (if (lockedAlbumCenter) 0.015f else 0.04f))
        val cy = h * (baseYNorm + cos(t * cfg.speed * 0.5f) * (if (lockedAlbumCenter) 0.004f else 0.015f))
        val mask = OpticalSpatialMask.factor((cx / w).coerceIn(0f, 1f), (cy / h).coerceIn(0f, 1f), maskStrength)
        val shimmer = 0.74f + 0.26f * sin(t * cfg.speed * 1.9f) + midHigh * 0.16f
        val alpha = (cfg.peakAlpha * shimmer * vis * mask).coerceIn(0f, 0.52f)
        if (alpha <= 0.008f) return

        // Wide razor-sharp horizontal anamorphic optical streak
        val streakHalfW = w * cfg.radiusFraction
        pool.drawRadialUnit(nc, cx, cy, streakHalfW, (if (lockedAlbumCenter) 3.4f else 4.5f) * d, cfg.primaryRgb, alpha * 0.86f, pool.unitSoftBokehShader, fillP)
        pool.drawRadialUnit(nc, cx, cy, streakHalfW * 0.74f, 1.4f * d, 0xFFFFFF, alpha * 0.96f, pool.unitPinpointShader, fillP)
        if (lockedAlbumCenter) {
            // Secondary subtle violet outer halo framing the razor flare
            pool.drawRadialUnit(nc, cx, cy, streakHalfW * 0.88f, 12f * d, cfg.secondaryRgb, alpha * 0.34f, pool.unitSoftBokehShader, fillP)
        } else {
            val ghostX = w - cx
            val ghostY = h * (baseYNorm + 0.12f)
            val ghostMask = OpticalSpatialMask.factor((ghostX / w).coerceIn(0f, 1f), (ghostY / h).coerceIn(0f, 1f), maskStrength)
            pool.drawRadialUnit(nc, ghostX, ghostY, 16f * d, 16f * d, cfg.secondaryRgb, alpha * 0.34f * ghostMask, pool.unitLensDiskShader, fillP)
        }
    }

    private fun drawLunarRingHalo(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val isEclipse = cfg.rayCount == 2 // Blood Moon total eclipse ring
        val cx = w * cfg.anchorXNorm
        val cy = if (cfg.anchorYNorm < 0f) h * coverCenterYFraction else h * cfg.anchorYNorm
        val rad = min(w, h) * cfg.radiusFraction.coerceIn(0.20f, 0.48f)
        val breathe = 0.86f + 0.14f * sin(t * cfg.speed)
        val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, (cy / h).coerceIn(0f, 1f), maskStrength * 0.55f)
        val alpha = (cfg.peakAlpha * breathe * vis * mask).coerceIn(0f, 0.52f)
        if (alpha <= 0.01f) return

        // Outer atmospheric lunar / crimson eclipse corona bloom
        pool.drawRadialUnit(nc, cx, cy, rad * 1.55f, rad * 1.55f, cfg.secondaryRgb, alpha * (if (isEclipse) 0.56f else 0.44f), pool.unitSoftBokehShader, fillP)

        if (isEclipse) {
            // Pitch-black total eclipse umbra shadow inside the burning crimson ring
            val darkP = pool.srcFillPaint
            darkP.shader = null
            darkP.colorFilter = null
            darkP.color = argb(0x050507, (0.86f * vis).coerceIn(0f, 0.92f))
            nc.drawCircle(cx, cy, rad * 0.95f, darkP)

            // Burning crimson-blood corona ring + rotating fiery prominence glow
            strokeP.shader = null
            strokeP.colorFilter = null
            strokeP.strokeWidth = 4.6f * d
            strokeP.color = argb(cfg.secondaryRgb, alpha * 0.64f)
            nc.drawCircle(cx, cy, rad, strokeP)
            strokeP.strokeWidth = 1.8f * d
            strokeP.color = argb(cfg.primaryRgb, alpha * 0.94f)
            nc.drawCircle(cx, cy, rad, strokeP)

            // Asymmetric eclipse diamond-ring flare along upper rim
            val flareAngle = -1.12f + sin(t * 0.35f) * 0.18f
            val fx = cx + cos(flareAngle) * rad
            val fy = cy + sin(flareAngle) * rad
            pool.drawRadialUnit(nc, fx, fy, 26f * d, 16f * d, cfg.primaryRgb, alpha * 0.78f, pool.unitSoftBokehShader, fillP)
            pool.drawRadialUnit(nc, fx, fy, 6f * d, 6f * d, 0xFEE2E2, alpha * 0.92f, pool.unitPinpointShader, fillP)
        } else {
            // Cool silver-white circular Lunar Halo wrapping the upper back of album art
            pool.drawRadialUnit(nc, cx, cy - rad * 0.18f, rad * 1.24f, rad * 1.18f, cfg.primaryRgb, alpha * 0.46f, pool.unitSoftBokehShader, fillP)
            strokeP.shader = null
            strokeP.colorFilter = null
            strokeP.strokeWidth = 2.6f * d
            strokeP.color = argb(cfg.primaryRgb, alpha * 0.62f)
            nc.drawCircle(cx, cy, rad, strokeP)
            strokeP.strokeWidth = 1.0f * d
            strokeP.color = argb(0xFFFFFF, alpha * 0.80f)
            nc.drawCircle(cx, cy, rad * 1.02f, strokeP)
        }
    }

    private fun drawVinylGrooveSheen(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Vinyl Lounge: ultra-fine concentric LP grooves rotating slowly behind album art with crisp 45° silver specular reflection
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val cx = w * cfg.anchorXNorm
        val cy = if (cfg.anchorYNorm < 0f) h * coverCenterYFraction else h * cfg.anchorYNorm
        val maxR = min(w, h) * cfg.radiusFraction.coerceIn(0.34f, 0.58f)
        val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, (cy / h).coerceIn(0f, 1f), maskStrength * 0.55f)
        val alpha = (cfg.peakAlpha * vis * mask).coerceIn(0f, 0.48f)
        if (alpha <= 0.01f) return

        // Ultra-fine concentric LP micro-grooves
        strokeP.shader = null
        strokeP.colorFilter = null
        strokeP.strokeWidth = 0.70f * d
        val grooves = 11
        for (r in 0 until grooves) {
            val frac = r.toFloat() / (grooves - 1)
            val rad = maxR * (0.42f + frac * 0.58f)
            val shimmer = 0.24f + 0.16f * sin(t * 1.4f + r * 0.9f)
            strokeP.color = argb(cfg.secondaryRgb, alpha * shimmer)
            nc.drawCircle(cx, cy, rad, strokeP)
        }

        // Slow-rotating micro specular glints riding along the grooves
        for (k in 0 until 4) {
            val a = t * cfg.speed + k * (PI.toFloat() * 0.5f)
            val rad = maxR * (0.58f + (k % 3) * 0.14f)
            val gx = cx + cos(a) * rad
            val gy = cy + sin(a) * rad
            pool.drawRadialUnit(nc, gx, gy, 3.2f * d, 3.2f * d, cfg.primaryRgb, alpha * 0.55f, pool.unitPinpointShader, fillP)
        }

        // Iconic 45° silver vinyl specular reflection wedge + counter-diagonal reflection
        val specAngle = 45f + sin(t * 0.38f) * 2.5f
        pool.drawFeatheredBeam(nc, cx, cy, 18f * d, maxR * 0.98f, specAngle, cfg.primaryRgb, alpha * 0.58f, fillP)
        pool.drawFeatheredBeam(nc, cx, cy, 6.5f * d, maxR * 0.94f, specAngle, 0xFFFFFF, alpha * 0.44f, fillP)
    }

    private fun drawCandleOrganicFlicker(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Candlelight: single warm candle light (#FFAA55) anchored at bottom-center with subtle irregular organic flicker
        val fillP = pool.addFillPaint
        // Multi-harmonic non-repeating organic candle flame flicker
        val flicker = 0.80f +
            0.09f * sin(t * 3.7f) +
            0.06f * sin(t * 7.3f + 1.4f) +
            0.04f * cos(t * 12.1f + 0.8f) +
            rms * 0.08f
        val swayX = (sin(t * 2.4f) * 3.2f + cos(t * 5.9f) * 1.4f) * d
        val swayY = (sin(t * 4.1f + 0.6f) * 2.2f) * d

        val cx = w * cfg.anchorXNorm + swayX
        val cy = h * cfg.anchorYNorm + swayY
        // Keep gentle warmth visible at bottom-center while respecting readability
        val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, cfg.anchorYNorm, maskStrength * 0.45f)
        val alpha = (cfg.peakAlpha * flicker * vis * mask).coerceIn(0f, 0.52f)
        if (alpha <= 0.01f) return

        val outerR = min(w, h) * cfg.radiusFraction.coerceIn(0.40f, 0.86f) * (0.94f + flicker * 0.08f)
        // Outer warm ambient hearth bloom
        pool.drawRadialUnit(nc, cx, cy, outerR, outerR * 0.78f, cfg.secondaryRgb, alpha * 0.48f, pool.unitSoftBokehShader, fillP)
        // Core candle warmth (#FFAA55)
        pool.drawRadialUnit(nc, cx, cy - 8f * d, outerR * 0.48f, outerR * 0.42f, cfg.primaryRgb, alpha * 0.78f, pool.unitSoftBokehShader, fillP)
        // Delicate incandescent flame point near lower anchor
        pool.drawRadialUnit(nc, cx, cy - 12f * d, 14f * d * flicker, 20f * d * flicker, 0xFDE68A, alpha * 0.72f, pool.unitPinpointShader, fillP)
    }

    private fun drawDiamondGlints(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Golden Glow: fleeting razor-crisp 4-point cross diamond glints flashing briefly like cut gemstone facets
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val glintCount = (cfg.rayCount * 5).coerceIn(14, 28)

        for (i in 0 until glintCount) {
            val xNorm = 0.06f + pool.microX[i] * 0.88f
            val yNorm = 0.06f + pool.microY[i] * 0.82f
            // Fleeting sharp diamond flash (pow 6) so glints sparkle briefly & unpredictably
            val wave = (sin(t * (1.8f + pool.microFreq[i] * 1.3f) + pool.microPhase[i]) + 1f) * 0.5f
            val flash = wave * wave * wave * wave * wave * wave
            if (flash <= 0.08f) continue

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * 1.25f * flash * (1f + midHigh * 0.22f) * vis * mask).coerceIn(0f, 0.68f)
            if (alpha <= 0.015f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val arm = (6.5f + pool.microSize[i] * 10.5f * flash) * d
            val rgb = if (i % 3 == 0) 0xFFFFFF else if (i % 3 == 1) cfg.primaryRgb else cfg.secondaryRgb
            val wPx = (0.75f + 0.55f * flash) * d

            // Crisp 4-point diamond cross glint (horizontal + vertical)
            pool.drawTaperedStreak(nc, cx - arm, cy, cx + arm, cy, rgb, alpha, wPx, strokeP)
            pool.drawTaperedStreak(nc, cx, cy - arm * 0.88f, cx, cy + arm * 0.88f, rgb, alpha * 0.92f, wPx, strokeP)
            // Pinpoint brilliant gemstone facet core
            pool.drawRadialUnit(nc, cx, cy, arm * 0.36f, arm * 0.36f, 0xFFFFFF, alpha * 0.95f, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawCausticShards(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Crystal Prism: sharp diagonal white refracted polyhedron caustic shards + 1~2px cyan/magenta chromatic aberration edges
        val fillP = pool.addFillPaint
        val shardCount = cfg.rayCount.coerceIn(4, 8)
        val chromaShift = 1.8f * d
        val shimmerBoost = 1f + midHigh * 0.18f

        for (i in 0 until shardCount) {
            val frac = i.toFloat() / (shardCount - 1).coerceAtLeast(1)
            val xNorm = (0.14f + frac * 0.72f + sin(t * cfg.speed * 0.65f + i * 1.5f) * 0.05f).coerceIn(0.06f, 0.94f)
            val yNorm = (0.16f + (i % 3) * 0.14f + cos(t * cfg.speed * 0.50f + i * 1.1f) * 0.03f).coerceIn(0.08f, 0.68f)
            val pulse = 0.52f + 0.48f * ((sin(t * (1.25f + i * 0.25f) + i * 2.3f) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * pulse * shimmerBoost * vis * mask).coerceIn(0f, 0.48f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val angle = cfg.angleDeg + (frac - 0.5f) * 18f + sin(t * 0.35f + i) * 3f
            val halfW = (3.8f + (i % 3) * 2.4f) * d
            val halfL = h * (0.16f + (i % 2) * 0.09f)

            // Chromatic aberration cyan fringe (-shift)
            pool.drawFeatheredBeam(nc, cx - chromaShift, cy - chromaShift * 0.4f, halfW * 1.15f, halfL, angle, 0x22D3EE, alpha * 0.44f, fillP)
            // Chromatic aberration magenta fringe (+shift)
            pool.drawFeatheredBeam(nc, cx + chromaShift, cy + chromaShift * 0.4f, halfW * 1.15f, halfL, angle, 0xF472B6, alpha * 0.42f, fillP)
            // Pure sharp refracted white crystal core shard
            pool.drawFeatheredBeam(nc, cx, cy, halfW * 0.78f, halfL * 0.96f, angle, cfg.primaryRgb, alpha * 0.92f, fillP)
        }
    }
}
