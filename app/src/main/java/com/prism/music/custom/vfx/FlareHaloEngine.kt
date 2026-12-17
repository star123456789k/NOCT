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
            FlareMode.SUN_GLINT_HORIZON -> drawSunGlintHorizon(nc, w, h, d, t, vis, midHigh, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.MOON_PATH_COLUMN -> drawMoonPathColumn(nc, w, h, d, t, vis, rms, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.ORBITAL_ARC -> drawOrbitalArc(nc, w, h, d, t, vis, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.RIM_GLOW_BACKLIGHT -> drawRimGlowBacklight(nc, w, h, d, t, vis, rms, bassBounce, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.ANAMORPHIC_FLARE -> drawAnamorphicFlare(nc, w, h, d, t, vis, midHigh, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.LUNAR_RING_HALO -> drawLunarRingHalo(nc, w, h, d, t, vis, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.VINYL_GROOVE_SHEEN -> drawVinylGrooveSheen(nc, w, h, d, t, vis, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.CANDLE_ORGANIC_FLICKER -> drawCandleOrganicFlicker(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            FlareMode.DIAMOND_GLINTS -> drawDiamondGlints(nc, w, h, d, t, vis, midHigh, coverCenterYFraction, maskStrength, cfg, pool)
            FlareMode.CAUSTIC_SHARDS -> drawCausticShards(nc, w, h, d, t, vis, midHigh, coverCenterYFraction, maskStrength, cfg, pool)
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
        val rays = cfg.rayCount.coerceIn(2, 7)
        val anchorX = w * cfg.anchorXNorm
        val anchorY = h * cfg.anchorYNorm
        val rayLen = h * cfg.radiusFraction.coerceIn(0.62f, 0.98f)
        val audioLift = 1f + rms * 0.16f

        val screenP = pool.screenFillPaint
        // Soft volumetric source crown visible above the album cover corner (Screen blend preserves lyrics)
        pool.drawRadialUnit(
            nc = nc,
            cx = anchorX,
            cy = anchorY,
            radiusX = w * 0.52f,
            radiusY = h * 0.26f,
            rgb = cfg.primaryRgb,
            alpha = (cfg.peakAlpha * 0.66f * vis).coerceIn(0f, 0.44f),
            shader = pool.unitSoftCoronaShader,
            paint = screenP,
        )

        for (i in 0 until rays) {
            val frac = if (rays <= 1) 0.5f else i.toFloat() / (rays - 1)
            val spreadAngle = cfg.angleDeg + (frac - 0.5f) * 28f + sin(t * cfg.speed + i * 1.35f) * 3.2f
            val rad = spreadAngle * (PI.toFloat() / 180f)
            val dirX = -sin(rad)
            val dirY = cos(rad)
            val cx = anchorX + dirX * (rayLen * 0.52f) + (frac - 0.5f) * w * 0.24f
            val cy = anchorY + dirY * (rayLen * 0.52f)

            val breathe = 0.58f + 0.42f * ((sin(t * (cfg.speed * 1.4f + i * 0.25f) + i * 2.1f) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor((cx / w).coerceIn(0f, 1f), (cy / h).coerceIn(0f, 1f), maskStrength)
            val alpha = (cfg.peakAlpha * 0.68f * breathe * audioLift * vis * mask).coerceIn(0f, 0.44f)
            if (alpha <= 0.008f) continue

            val halfW = (26f + (i % 3) * 15f) * d
            val rgb = if (i % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
            pool.drawFeatheredBeam(
                nc = nc,
                cx = cx,
                cy = cy,
                halfW = halfW,
                halfL = rayLen * 0.56f,
                angleDeg = spreadAngle,
                rgb = rgb,
                alpha = alpha,
                paint = screenP,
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

        // Sharp sheet pulse + secondary restrike + faint distant-cloud third flutter + smooth exponential cooling
        val pulse1 = if (elapsed < 0.07f) {
            elapsed / 0.07f
        } else {
            exp(-((elapsed - 0.07f) * 6.8f).toDouble()).toFloat()
        }
        val pulse2 = if (elapsed in 0.16f..0.48f) {
            val e2 = elapsed - 0.16f
            0.58f * exp(-(e2 * 9.2f).toDouble()).toFloat()
        } else {
            0f
        }
        val pulse3 = if (elapsed in 0.36f..0.82f) {
            val e3 = elapsed - 0.36f
            0.26f * exp(-(e3 * 6.5f).toDouble()).toFloat()
        } else {
            0f
        }
        val flash = maxOf(pulse1, maxOf(pulse2, pulse3)).coerceIn(0f, 1f)
        if (flash <= 0.015f) return

        val flashXNorm = 0.14f + moodHash01(cycleIdx * 2687 + 53) * 0.72f
        val flashYNorm = 0.04f + moodHash01(cycleIdx * 4219 + 29) * 0.08f
        val mask = OpticalSpatialMask.factor(flashXNorm, flashYNorm, maskStrength)
        val fillP = pool.addFillPaint
        val cx = flashXNorm * w
        val cy = flashYNorm * h

        // Deep-cloud wide scattered sheet glow visible across top sky & side edges
        val wideA = (cfg.peakAlpha * 0.92f * flash * vis * mask).coerceIn(0f, 0.56f)
        pool.drawRadialUnit(nc, cx, cy, w * 0.85f, h * 0.26f, cfg.secondaryRgb, wideA, pool.unitSoftBokehShader, fillP)
        // Brighter white-blue core buried inside upper storm clouds above the cover
        val coreA = (cfg.peakAlpha * 1.18f * flash * flash * vis * mask).coerceIn(0f, 0.62f)
        pool.drawRadialUnit(nc, cx, cy, w * 0.42f, h * 0.12f, cfg.primaryRgb, coreA, pool.unitSoftBokehShader, fillP)
        // Atmospheric cloud-scatter spill framing the left/right edges & lower cover horizon
        val sideX = if (flashXNorm < 0.50f) w * 0.06f else w * 0.94f
        val spillMask = OpticalSpatialMask.factor(if (flashXNorm < 0.50f) 0.06f else 0.94f, 0.56f, maskStrength)
        pool.drawRadialUnit(nc, sideX, h * 0.56f, w * 0.46f, h * 0.28f, cfg.secondaryRgb, wideA * 0.62f * spillMask, pool.unitSoftBokehShader, fillP)
    }

    private fun drawSunGlintHorizon(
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
        // Sun Glint: horizontal diamond micro-glints sparkling briefly & crisply along the open waterline below the album cover
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val glintCount = (cfg.rayCount * 8).coerceIn(28, 46)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        val horizonY = if (w < h) maxOf(cfg.anchorYNorm, coverBot + 0.05f) else cfg.anchorYNorm

        // Subtle horizontal sunlit waterline reflection sheen right below album cover
        val sheenMask = OpticalSpatialMask.factor(0.50f, horizonY, maskStrength * 0.65f)
        pool.drawRadialUnit(
            nc = nc,
            cx = w * 0.50f,
            cy = h * horizonY,
            radiusX = w * 0.62f,
            radiusY = h * 0.065f,
            rgb = cfg.secondaryRgb,
            alpha = (cfg.peakAlpha * 0.44f * vis * sheenMask).coerceIn(0f, 0.28f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        for (i in 0 until glintCount) {
            val u = pool.microX[i]
            val spreadY = (pool.microY[i] - 0.5f) * 0.22f
            val xNorm = (0.03f + u * 0.94f + sin(t * 0.45f + pool.microPhase[i]) * 0.014f).coerceIn(0.02f, 0.98f)
            val minY = if (w < h) (coverBot + 0.01f) else 0.32f
            val yNorm = (horizonY + spreadY).coerceIn(minY, 0.88f)

            // Crisp diamond sparkle: short sharp peak then dark (pow 4 for lively shimmer)
            val wave = (sin(t * (2.6f + pool.microFreq[i] * 1.5f) + pool.microPhase[i]) + 1f) * 0.5f
            val sharp = wave * wave * wave * wave
            if (sharp <= 0.05f) continue

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * 1.24f * sharp * (1f + midHigh * 0.18f) * vis * mask).coerceIn(0f, 0.68f)
            if (alpha <= 0.015f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val halfSpan = (6.5f + pool.microSize[i] * 12f * sharp) * d
            val rgb = if (i % 3 == 0) 0xFFFFFF else if (i % 3 == 1) cfg.primaryRgb else cfg.secondaryRgb

            // Leica symmetric horizontal diamond waterline glint + vertical diffraction spike on strongest crests
            val vSpan = if (sharp > 0.56f) halfSpan * 0.42f else 0f
            pool.drawAnamorphicGlint(nc, cx, cy, halfSpan, vSpan, rgb, alpha, (0.95f + 0.55f * sharp) * d, strokeP, fillP)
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
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Midnight Sea: silver-white lunar zenith crown above cover + shimmering moon-path water reflection below cover
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val cx = w * cfg.anchorXNorm
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)
        val zenithY = if (w < h) h * (coverTop * 0.52f).coerceIn(0.03f, 0.09f) else h * cfg.anchorYNorm
        val waterTopY = if (w < h) h * (coverBot + 0.015f) else h * cfg.anchorYNorm
        val botY = h * 0.96f
        val spanY = (botY - waterTopY).coerceAtLeast(40f)

        // Luminous silver lunar zenith glow crowning above the album cover
        pool.drawRadialUnit(
            nc = nc,
            cx = cx,
            cy = zenithY,
            radiusX = w * 0.46f,
            radiusY = h * 0.12f,
            rgb = cfg.primaryRgb,
            alpha = (cfg.peakAlpha * 0.78f * vis).coerceIn(0f, 0.44f),
            shader = pool.unitSoftBokehShader,
            paint = fillP,
        )

        // Shimmering horizontal water-ripple reflection bars starting cleanly below the album cover down to the bottom edge
        val barCount = 18
        for (i in 0 until barCount) {
            val frac = i.toFloat() / (barCount - 1)
            val y = waterTopY + frac * spanY
            val yNorm = y / h
            val rippleShift = sin(t * (1.35f + (i % 4) * 0.25f) + i * 1.3f) * (6f + frac * 16f) * d
            val halfW = (16f + frac * 64f + sin(t * 2.1f + i * 1.9f) * (5f + frac * 12f)) * d
            val shimmer = 0.48f + 0.52f * ((sin(t * (1.9f + (i % 3) * 0.45f) + i * 2.4f) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * (1.18f - frac * 0.28f) * shimmer * (1f + rms * 0.14f) * vis * mask).coerceIn(0f, 0.58f)
            if (alpha <= 0.01f) continue

            val rgb = if (i % 3 == 0) 0xFFFFFF else lerpRgb(cfg.primaryRgb, cfg.secondaryRgb, frac * 0.42f)
            val bx = cx + rippleShift
            val strokeW = (1.25f + frac * 1.35f) * d
            pool.drawTaperedStreak(nc, bx - halfW, y, bx + halfW, y, rgb, alpha, strokeW, strokeP)
            pool.drawRadialUnit(nc, bx, y, halfW * 0.62f, strokeW * 2.1f, rgb, alpha * 0.42f, pool.unitSoftBokehShader, fillP)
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
        // Cosmos: wide tilted geometric orbital arcs clearing the album artwork corners & sweeping across top sky and lower horizon
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val cx = w * 0.50f
        val cy = h * coverCenterYFraction
        val minDim = min(w, h)
        val rx = minDim * maxOf(cfg.radiusFraction, 0.58f).coerceIn(0.48f, 0.68f)
        val ry = rx * 0.64f
        val tiltDeg = cfg.angleDeg + sin(t * 0.08f) * 4f
        val mask = OpticalSpatialMask.factor(0.50f, coverCenterYFraction, maskStrength)
        val alpha = (cfg.peakAlpha * 0.92f * vis * mask).coerceIn(0f, 0.54f)
        if (alpha <= 0.01f) return

        val orbitAngle = t * cfg.speed
        val nodeXLocal = cos(orbitAngle) * rx
        val nodeYLocal = sin(orbitAngle) * ry
        val node2Angle = -t * cfg.speed * 0.72f + 2.1f
        val node2X = cos(node2Angle) * (rx * 1.12f)
        val node2Y = sin(node2Angle) * (ry * 0.94f)

        nc.save()
        nc.translate(cx, cy)
        nc.rotate(tiltDeg)

        // Primary Leica dual-layer orbital ring (soft outer optical corona + refined core)
        pool.drawOpticalOval(
            nc = nc,
            left = -rx,
            top = -ry,
            right = rx,
            bottom = ry,
            rgb = cfg.primaryRgb,
            alpha = alpha * 0.64f,
            strokeWidthPx = 1.05f * d,
            coronaWidthMul = 4.2f,
            coronaAlphaScale = 0.34f,
            corePaint = strokeP,
        )

        // Secondary counter-tilted orbital arc for deep cosmological parallax
        nc.save()
        nc.rotate(-tiltDeg * 1.85f)
        pool.drawOpticalOval(
            nc = nc,
            left = -rx * 1.12f,
            top = -ry * 0.94f,
            right = rx * 1.12f,
            bottom = ry * 0.94f,
            rgb = cfg.secondaryRgb,
            alpha = alpha * 0.44f,
            strokeWidthPx = 0.80f * d,
            coronaWidthMul = 4.0f,
            coronaAlphaScale = 0.32f,
            corePaint = strokeP,
        )
        pool.drawRadialUnit(nc, node2X, node2Y, 11.5f * d, 11.5f * d, cfg.primaryRgb, alpha * 0.54f, pool.unitSoftCoronaShader, pool.screenFillPaint)
        pool.drawRadialUnit(nc, node2X, node2Y, 2.4f * d, 2.4f * d, 0xFFFFFF, alpha * 0.95f, pool.unitPinpointShader, fillP)
        nc.restore()

        // Luminous orbiting optical satellite node with soft corona halation
        pool.drawRadialUnit(nc, nodeXLocal, nodeYLocal, 16f * d, 16f * d, cfg.secondaryRgb, alpha * 0.64f, pool.unitSoftCoronaShader, pool.screenFillPaint)
        pool.drawRadialUnit(nc, nodeXLocal, nodeYLocal, 3.2f * d, 3.2f * d, 0xFFFFFF, alpha * 1.12f, pool.unitPinpointShader, fillP)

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
        bassBounce: Float,
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        val fillP = pool.screenFillPaint
        val lockedAlbumCenter = cfg.anchorYNorm < 0f
        val cx = w * cfg.anchorXNorm
        val cy = if (lockedAlbumCenter) h * coverCenterYFraction else h * cfg.anchorYNorm
        val breathe = 0.86f + 0.14f * sin(t * cfg.speed) + rms * 0.14f + bassBounce * 0.16f
        val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, (cy / h).coerceIn(0f, 1f), maskStrength * 0.65f)
        val alpha = (cfg.peakAlpha * 0.82f * breathe * vis * mask).coerceIn(0f, 0.50f)
        if (alpha <= 0.008f) return

        // Album-centered backlights expand cleanly beyond the square cover so rim aura glows cinematically
        val minRadFrac = if (lockedAlbumCenter) 0.68f else 0.34f
        val beatRadiusScale = 1f + bassBounce * 0.055f
        val rad = min(w, h) * maxOf(cfg.radiusFraction, minRadFrac).coerceIn(0.34f, 0.94f) * beatRadiusScale
        pool.drawRadialUnit(nc, cx, cy, rad, rad * 0.92f, cfg.primaryRgb, alpha, pool.unitSoftCoronaShader, fillP)
        pool.drawRadialUnit(nc, cx, cy, rad * 0.62f, rad * 0.56f, cfg.secondaryRgb, alpha * 0.62f, pool.unitSoftBokehShader, fillP)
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
        // Horizontal Leica anamorphic cinema lens flare streak + cover-perimeter seam flare so it blazes past the album cover
        val fillP = pool.addFillPaint
        val lockedAlbumCenter = cfg.anchorYNorm < 0f
        val baseYNorm = if (lockedAlbumCenter) coverCenterYFraction else cfg.anchorYNorm
        val cx = w * (cfg.anchorXNorm + sin(t * cfg.speed * 0.7f) * (if (lockedAlbumCenter) 0.015f else 0.04f))
        val cy = h * (baseYNorm + cos(t * cfg.speed * 0.5f) * (if (lockedAlbumCenter) 0.004f else 0.015f))
        val mask = OpticalSpatialMask.factor((cx / w).coerceIn(0f, 1f), (cy / h).coerceIn(0f, 1f), maskStrength)
        val shimmer = 0.76f + 0.24f * sin(t * cfg.speed * 1.9f) + midHigh * 0.16f
        val alpha = (cfg.peakAlpha * shimmer * vis * mask).coerceIn(0f, 0.54f)
        if (alpha <= 0.008f) return

        // Wide razor-sharp horizontal anamorphic optical streak extending edge-to-edge past both cover sides
        val streakHalfW = w * maxOf(cfg.radiusFraction, if (lockedAlbumCenter) 0.68f else 0.52f)
        pool.drawRadialUnit(nc, cx, cy, streakHalfW, (if (lockedAlbumCenter) 4.4f else 4.8f) * d, cfg.primaryRgb, alpha * 0.90f, pool.unitSoftBokehShader, fillP)
        pool.drawRadialUnit(nc, cx, cy, streakHalfW * 0.82f, 1.6f * d, 0xFFFFFF, alpha * 0.98f, pool.unitPinpointShader, fillP)
        if (lockedAlbumCenter) {
            // Outer violet atmospheric flare wings visibly protruding past left/right edges of cover
            pool.drawRadialUnit(nc, cx, cy, streakHalfW * 0.96f, 16f * d, cfg.secondaryRgb, alpha * 0.42f, pool.unitSoftBokehShader, fillP)
            // Secondary razor anamorphic seam streak right along the open bottom edge of the album cover (100% unobstructed!)
            val seamYNorm = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction) + 0.012f
            val seamY = h * seamYNorm
            val seamMask = OpticalSpatialMask.factor(0.50f, seamYNorm, maskStrength * 0.70f)
            val seamA = (alpha * 0.82f * seamMask).coerceIn(0f, 0.48f)
            pool.drawRadialUnit(nc, cx, seamY, streakHalfW * 0.88f, 3.2f * d, cfg.primaryRgb, seamA * 0.85f, pool.unitSoftBokehShader, fillP)
            pool.drawRadialUnit(nc, cx, seamY, streakHalfW * 0.66f, 1.25f * d, 0xFFFFFF, seamA * 0.95f, pool.unitPinpointShader, fillP)
            pool.drawRadialUnit(nc, cx, seamY, streakHalfW * 0.72f, 11f * d, cfg.secondaryRgb, seamA * 0.34f, pool.unitSoftBokehShader, fillP)
            // Subtle Leica multi-coating aperture ghost rings flanking outer margins
            val ghostR = 13f * d
            pool.drawRadialUnit(nc, w * 0.08f, seamY, ghostR, ghostR, cfg.secondaryRgb, seamA * 0.36f, pool.unitLensDiskShader, fillP)
            pool.drawRadialUnit(nc, w * 0.92f, seamY, ghostR * 1.15f, ghostR * 1.15f, cfg.primaryRgb, seamA * 0.32f, pool.unitLensDiskShader, fillP)
        } else {
            val ghostX = w - cx
            val ghostY = h * (OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction) + 0.06f)
            val ghostMask = OpticalSpatialMask.factor((ghostX / w).coerceIn(0f, 1f), (ghostY / h).coerceIn(0f, 1f), maskStrength)
            pool.drawRadialUnit(nc, ghostX, ghostY, 18f * d, 18f * d, cfg.secondaryRgb, alpha * 0.44f * ghostMask, pool.unitLensDiskShader, fillP)
            // Secondary mid-axis chromatic coating ghost orb
            val midGhostX = (cx + ghostX) * 0.5f + (ghostX - cx) * 0.24f
            val midGhostY = (cy + ghostY) * 0.5f + (ghostY - cy) * 0.24f
            pool.drawRadialUnit(nc, midGhostX, midGhostY, 11f * d, 11f * d, cfg.primaryRgb, alpha * 0.30f * ghostMask, pool.unitLensDiskShader, fillP)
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
        // Expand halo ring cleanly past the 0.42*w half-width square album cover so the luminous arc wraps visibly outside all 4 edges!
        val rad = min(w, h) * maxOf(cfg.radiusFraction, 0.51f).coerceIn(0.48f, 0.58f)
        val breathe = 0.86f + 0.14f * sin(t * cfg.speed)
        val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, (cy / h).coerceIn(0f, 1f), maskStrength * 0.55f)
        val alpha = (cfg.peakAlpha * breathe * vis * mask).coerceIn(0f, 0.54f)
        if (alpha <= 0.01f) return

        // Wide atmospheric lunar / crimson eclipse corona bloom spilling around all 4 sides of the album cover
        val screenP = pool.screenFillPaint
        pool.drawRadialUnit(nc, cx, cy, rad * 1.54f, rad * 1.54f, cfg.secondaryRgb, alpha * (if (isEclipse) 0.66f else 0.56f), pool.unitSoftCoronaShader, screenP)

        if (isEclipse) {
            // Pitch-black total eclipse umbra shadow inside the burning crimson ring
            val darkP = pool.srcFillPaint
            darkP.shader = null
            darkP.colorFilter = null
            darkP.color = argb(0x050507, (0.86f * vis).coerceIn(0f, 0.92f))
            nc.drawCircle(cx, cy, rad * 0.92f, darkP)

            // Soft Gaussian crimson eclipse corona ring + Leica dual-layer photosphere rim
            pool.drawRadialUnit(nc, cx, cy, rad * 1.20f, rad * 1.20f, cfg.secondaryRgb, alpha * 0.86f, pool.unitOpticalRingShader, screenP)
            pool.drawOpticalRing(nc, cx, cy, rad, cfg.primaryRgb, alpha * 0.96f, 2.0f * d, coronaWidthMul = 4.2f, coronaAlphaScale = 0.42f, corePaint = strokeP)

            // Blazing asymmetric eclipse diamond-ring flare peeking visibly above-right of the album cover
            val flareAngle = -0.82f + sin(t * 0.35f) * 0.16f
            val fx = cx + cos(flareAngle) * rad
            val fy = cy + sin(flareAngle) * rad
            pool.drawRadialUnit(nc, fx, fy, 36f * d, 24f * d, cfg.primaryRgb, alpha * 0.84f, pool.unitSoftCoronaShader, screenP)
            pool.drawAnamorphicGlint(nc, fx, fy, 20f * d, 12f * d, 0xFEE2E2, alpha * 0.92f, 1.15f * d, strokeP, fillP)
            // Lower-edge crimson corona bleed below the cover
            val lowerY = h * (OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction) + 0.02f)
            pool.drawRadialUnit(nc, cx, lowerY, rad * 0.88f, 28f * d, cfg.primaryRgb, alpha * 0.44f, pool.unitSoftCoronaShader, screenP)
        } else {
            // Cool silver-white circular Lunar Halo crowning above the cover & spilling around all 4 sides
            val topCrownY = h * (OpticalCoverFrame.topNorm(w, h, coverCenterYFraction) - 0.02f).coerceAtLeast(0.04f)
            pool.drawRadialUnit(nc, cx, topCrownY, rad * 1.18f, rad * 0.58f, cfg.primaryRgb, alpha * 0.64f, pool.unitSoftCoronaShader, screenP)
            // Atmospheric 22° ice-crystal lunar optical halo ring + Leica dual-layer luminous rim
            pool.drawRadialUnit(nc, cx, cy, rad * 1.18f, rad * 1.18f, cfg.primaryRgb, alpha * 0.76f, pool.unitOpticalRingShader, screenP)
            pool.drawOpticalRing(nc, cx, cy, rad, cfg.primaryRgb, alpha * 0.70f, 1.6f * d, coronaWidthMul = 4.4f, coronaAlphaScale = 0.36f, corePaint = strokeP)
            pool.drawOpticalRing(nc, cx, cy, rad * 1.02f, 0xFFFFFF, alpha * 0.82f, 1.05f * d, coronaWidthMul = 3.2f, coronaAlphaScale = 0.28f, corePaint = strokeP)
            // Soft lunar mist reflection halo right below the album cover
            val lowerY = h * (OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction) + 0.02f)
            pool.drawRadialUnit(nc, cx, lowerY, rad * 0.94f, 30f * d, cfg.primaryRgb, alpha * 0.38f, pool.unitSoftCoronaShader, screenP)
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
        // Vinyl Lounge: concentric LP grooves protruding visibly beyond the album cover edges + paired opposing 45° silver hourglass specular sheen
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val cx = w * cfg.anchorXNorm
        val cy = if (cfg.anchorYNorm < 0f) h * coverCenterYFraction else h * cfg.anchorYNorm
        val maxR = min(w, h) * maxOf(cfg.radiusFraction, 0.58f).coerceIn(0.52f, 0.66f)
        val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, (cy / h).coerceIn(0f, 1f), maskStrength * 0.55f)
        val alpha = (cfg.peakAlpha * vis * mask).coerceIn(0f, 0.52f)
        if (alpha <= 0.01f) return

        // Soft optical ring-bed sheen behind the protruding LP groove band
        pool.drawRadialUnit(nc, cx, cy, maxR * 1.12f, maxR * 1.12f, cfg.secondaryRgb, alpha * 0.36f, pool.unitOpticalRingShader, pool.screenFillPaint)

        // Ultra-fine concentric LP micro-grooves with soft Leica halation backing
        val grooves = 12
        for (r in 0 until grooves) {
            val frac = r.toFloat() / (grooves - 1)
            val rad = maxR * (0.70f + frac * 0.36f)
            val shimmer = 0.30f + 0.22f * sin(t * 1.4f + r * 0.9f)
            pool.drawOpticalRing(
                nc = nc,
                cx = cx,
                cy = cy,
                radiusPx = rad,
                rgb = cfg.secondaryRgb,
                alpha = alpha * shimmer,
                strokeWidthPx = 0.80f * d,
                coronaWidthMul = 2.8f,
                coronaAlphaScale = 0.22f,
                corePaint = strokeP,
            )
        }

        // Slow-rotating micro specular glints riding visibly along the outer protruding vinyl grooves
        for (k in 0 until 6) {
            val a = t * cfg.speed + k * (TWO_PI / 6f)
            val rad = maxR * (0.82f + (k % 3) * 0.09f)
            val gx = cx + cos(a) * rad
            val gy = cy + sin(a) * rad
            pool.drawRadialUnit(nc, gx, gy, 7.2f * d, 7.2f * d, cfg.primaryRgb, alpha * 0.34f, pool.unitSoftCoronaShader, pool.screenFillPaint)
            pool.drawRadialUnit(nc, gx, gy, 3.8f * d, 3.8f * d, cfg.primaryRgb, alpha * 0.70f, pool.unitPinpointShader, fillP)
        }

        // Iconic paired 45° / 225° anisotropic vinyl bow-tie specular sheen extending cleanly past upper-right & lower-left cover corners
        val specAngle = 45f + sin(t * 0.38f) * 2.5f
        val specRad = specAngle * (PI.toFloat() / 180f)
        val offsetR = maxR * 0.58f
        val dx = sin(specRad) * offsetR
        val dy = -cos(specRad) * offsetR
        // Primary upper-right reflection lobe
        pool.drawFeatheredBeam(nc, cx + dx, cy + dy, 26f * d, maxR * 0.62f, specAngle, cfg.primaryRgb, alpha * 0.72f, fillP)
        pool.drawFeatheredBeam(nc, cx + dx, cy + dy, 8.5f * d, maxR * 0.58f, specAngle, 0xFFFFFF, alpha * 0.58f, fillP)
        // Opposing lower-left anisotropic reflection lobe
        pool.drawFeatheredBeam(nc, cx - dx, cy - dy, 26f * d, maxR * 0.62f, specAngle, cfg.primaryRgb, alpha * 0.66f, fillP)
        pool.drawFeatheredBeam(nc, cx - dx, cy - dy, 8.5f * d, maxR * 0.58f, specAngle, 0xFFFFFF, alpha * 0.52f, fillP)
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
        val screenP = pool.screenFillPaint
        val addP = pool.addFillPaint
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
        // Keep gentle warmth visible at bottom-center with BlendMode.Screen protecting white lyrics
        val mask = OpticalSpatialMask.factor(cfg.anchorXNorm, cfg.anchorYNorm, maskStrength * 0.45f)
        val alpha = (cfg.peakAlpha * flicker * vis * mask).coerceIn(0f, 0.52f)
        if (alpha <= 0.01f) return

        val outerR = min(w, h) * cfg.radiusFraction.coerceIn(0.42f, 0.88f) * (0.94f + flicker * 0.08f)
        // Outer warm ambient hearth bloom (Screen blend)
        pool.drawRadialUnit(nc, cx, cy, outerR, outerR * 0.80f, cfg.secondaryRgb, alpha * 0.52f, pool.unitSoftCoronaShader, screenP)
        // Core candle warmth (#FFAA55)
        pool.drawRadialUnit(nc, cx, cy - 8f * d, outerR * 0.52f, outerR * 0.44f, cfg.primaryRgb, alpha * 0.80f, pool.unitSoftBokehShader, screenP)
        // Delicate incandescent flame point + soft golden corona near lower anchor
        pool.drawRadialUnit(nc, cx, cy - 12f * d, 26f * d * flicker, 34f * d * flicker, cfg.primaryRgb, alpha * 0.42f, pool.unitSoftCoronaShader, screenP)
        pool.drawRadialUnit(nc, cx, cy - 12f * d, 14f * d * flicker, 20f * d * flicker, 0xFDE68A, alpha * 0.72f, pool.unitPinpointShader, addP)
    }

    private fun drawDiamondGlints(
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
        // Golden Glow: fleeting razor-crisp 4-point cross diamond glints flashing briefly like cut gemstone facets
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val glintCount = (cfg.rayCount * 5).coerceIn(14, 28)

        for (i in 0 until glintCount) {
            val xNorm = 0.04f + pool.microX[i] * 0.92f
            val rawY = 0.04f + pool.microY[i] * 0.88f
            val yNorm = OpticalCoverFrame.deflectYOutsideCover(xNorm, rawY, i, w, h, coverCenterYFraction)
            // Fleeting sharp diamond flash (pow 5) so glints sparkle crisply & unpredictably
            val wave = (sin(t * (1.8f + pool.microFreq[i] * 1.3f) + pool.microPhase[i]) + 1f) * 0.5f
            val flash = wave * wave * wave * wave * wave
            if (flash <= 0.07f) continue

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * 1.28f * flash * (1f + midHigh * 0.22f) * vis * mask).coerceIn(0f, 0.72f)
            if (alpha <= 0.015f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val arm = (7.0f + pool.microSize[i] * 11.5f * flash) * d
            val rgb = if (i % 3 == 0) 0xFFFFFF else if (i % 3 == 1) cfg.primaryRgb else cfg.secondaryRgb
            val wPx = (0.80f + 0.55f * flash) * d

            // Crisp symmetric 4-point diamond diffraction glint + brilliant gemstone core
            pool.drawAnamorphicGlint(nc, cx, cy, arm, arm * 0.88f, rgb, alpha, wPx, strokeP, fillP)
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
        coverCenterYFraction: Float,
        maskStrength: Float,
        cfg: FlareHaloLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Crystal Prism: sharp diagonal white refracted polyhedron caustic shards + 1~2px cyan/magenta chromatic aberration framing the cover perimeter
        val fillP = pool.addFillPaint
        val shardCount = cfg.rayCount.coerceIn(6, 10)
        val chromaShift = 2.0f * d
        val shimmerBoost = 1f + midHigh * 0.18f
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until shardCount) {
            val frac = i.toFloat() / (shardCount - 1).coerceAtLeast(1)
            val driftX = sin(t * cfg.speed * 0.65f + i * 1.5f) * 0.035f
            val driftY = cos(t * cfg.speed * 0.50f + i * 1.1f) * 0.025f
            // Distribute shards around visible cover perimeter: top crown, left/right corridors, and open lower horizon
            val xNorm: Float
            val yNorm: Float
            when (i % 4) {
                0 -> { // Top crown sky
                    xNorm = (0.14f + (i / 4f) * 0.36f + driftX).coerceIn(0.06f, 0.94f)
                    yNorm = (coverTop * 0.55f + driftY * 0.4f).coerceIn(0.03f, 0.12f)
                }
                1 -> { // Left framing corridor & lower-left corner
                    xNorm = (0.05f + (i % 2) * 0.05f + driftX * 0.5f).coerceIn(0.03f, 0.16f)
                    yNorm = (0.28f + (i / 8f) * 0.36f + driftY).coerceIn(0.14f, 0.72f)
                }
                2 -> { // Right framing corridor & lower-right corner
                    xNorm = (0.93f - (i % 2) * 0.05f + driftX * 0.5f).coerceIn(0.84f, 0.97f)
                    yNorm = (0.26f + (i / 8f) * 0.36f + driftY).coerceIn(0.14f, 0.72f)
                }
                else -> { // Open lower horizon sweeping right beneath the album cover
                    xNorm = (0.16f + frac * 0.68f + driftX).coerceIn(0.08f, 0.92f)
                    yNorm = (coverBot + 0.07f + (i % 3) * 0.06f + driftY).coerceIn(coverBot + 0.02f, 0.78f)
                }
            }

            val pulse = 0.56f + 0.44f * ((sin(t * (1.25f + i * 0.25f) + i * 2.3f) + 1f) * 0.5f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * 1.08f * pulse * shimmerBoost * vis * mask).coerceIn(0f, 0.54f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val angle = cfg.angleDeg + (frac - 0.5f) * 20f + sin(t * 0.35f + i) * 3f
            val halfW = (4.2f + (i % 3) * 2.6f) * d
            val halfL = h * (0.14f + (i % 2) * 0.08f)

            // Chromatic aberration cyan fringe (-shift)
            pool.drawFeatheredBeam(nc, cx - chromaShift, cy - chromaShift * 0.4f, halfW * 1.22f, halfL, angle, 0x22D3EE, alpha * 0.52f, fillP)
            // Chromatic aberration magenta fringe (+shift)
            pool.drawFeatheredBeam(nc, cx + chromaShift, cy + chromaShift * 0.4f, halfW * 1.22f, halfL, angle, 0xF472B6, alpha * 0.50f, fillP)
            // Pure sharp refracted white crystal core shard
            pool.drawFeatheredBeam(nc, cx, cy, halfW * 0.80f, halfL * 0.96f, angle, cfg.primaryRgb, alpha * 0.95f, fillP)
        }
    }
}
