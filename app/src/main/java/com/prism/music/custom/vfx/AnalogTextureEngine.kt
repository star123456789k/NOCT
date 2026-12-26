package com.prism.music.custom.vfx

import android.graphics.Canvas as AndroidCanvas
import com.prism.music.custom.argb
import com.prism.music.custom.moodHash01
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Optical Engine 6: [AnalogTextureEngine]
 *
 * Authentic optical lens-surface & 35mm analog film surface effects (0 allocations per frame):
 * - Crystalline Frost Edge strictly clinging to the 4 outer corners of the frame (Winter)
 * - Defocused wet-glass condensation streaks & rolling raindrop beads along outer edges
 * - 35mm fine vertical hair scratches, micro dust motes, and warm analog edge light leak
 */
internal object AnalogTextureEngine {
    fun draw(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: AnalogTextureLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float = 0.35f,
    ) {
        if (vis <= 0.005f) return
        when (cfg.mode) {
            AnalogMode.FROST_EDGE_CORNERS -> drawFrostEdgeCorners(nc, w, h, d, t, vis, cfg, pool)
            AnalogMode.GLASS_DROPLET_TRAILS -> drawGlassDropletTrails(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            AnalogMode.FILM_35MM_SCRATCH_LEAK -> drawFilm35mm(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            AnalogMode.CYBER_SCANLINE_MATRIX -> drawCyberScanlineMatrix(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
        }
    }

    private fun drawFrostEdgeCorners(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        cfg: AnalogTextureLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Winter: fine crystalline frost lattice & icy rim strictly clinging to the 4 screen corners
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        strokeP.shader = null
        strokeP.colorFilter = null

        val cornerSpan = min(w, h) * 0.25f
        val shimmerGlobal = 0.84f + 0.16f * sin(t * cfg.speed)
        val baseA = (cfg.peakAlpha * shimmerGlobal * vis).coerceIn(0f, 0.48f)
        if (baseA <= 0.01f) return

        // 4 corners: (0,0), (w,0), (0,h), (w,h)
        for (corner in 0 until 4) {
            val cx = if (corner % 2 == 0) 0f else w
            val cy = if (corner < 2) 0f else h
            val dirX = if (corner % 2 == 0) 1f else -1f
            val dirY = if (corner < 2) 1f else -1f

            // Soft icy radial frost bloom pinned strictly in corner
            pool.drawRadialUnit(
                nc = nc,
                cx = cx,
                cy = cy,
                radiusX = cornerSpan * 1.05f,
                radiusY = cornerSpan * 0.88f,
                rgb = cfg.secondaryRgb,
                alpha = baseA * 0.48f,
                shader = pool.unitSoftBokehShader,
                paint = fillP,
            )

            // Delicate crystalline frost fern-like micro-filaments branching from each corner
            val needles = 6
            for (n in 0 until needles) {
                val frac = (n + 0.5f) / needles
                val angleRad = (0.12f + frac * 1.32f) // 7..82 degrees into viewport
                val len = cornerSpan * (0.42f + moodHash01(corner * 197 + n * 53 + 11) * 0.46f)
                val ex = cx + dirX * cos(angleRad) * len
                val ey = cy + dirY * sin(angleRad) * len
                val glint = 0.55f + 0.45f * sin(t * (1.2f + n * 0.3f) + corner * 1.7f + n)
                val lineA = (baseA * 0.62f * glint).coerceIn(0f, 0.44f)

                pool.drawTaperedStreak(nc, ex, ey, cx, cy, cfg.primaryRgb, lineA, 0.85f * d, strokeP)

                // Sub-crystalline dendritic side branches with icy Leica optical corona (fine frost lattice)
                val midX = cx + (ex - cx) * 0.56f
                val midY = cy + (ey - cy) * 0.56f
                val subLen = len * 0.28f
                val a1 = angleRad + 0.48f
                val a2 = angleRad - 0.48f
                pool.drawOpticalLine(nc, midX, midY, midX + dirX * cos(a1) * subLen, midY + dirY * sin(a1) * subLen, cfg.primaryRgb, lineA * 0.74f, 0.65f * d, coronaWidthMul = 3.4f, coronaAlphaScale = 0.28f, corePaint = strokeP)
                pool.drawOpticalLine(nc, midX, midY, midX + dirX * cos(a2) * subLen, midY + dirY * sin(a2) * subLen, cfg.primaryRgb, lineA * 0.74f, 0.65f * d, coronaWidthMul = 3.4f, coronaAlphaScale = 0.28f, corePaint = strokeP)
                // Inner secondary pair closer to corner origin
                val inX = cx + (ex - cx) * 0.30f
                val inY = cy + (ey - cy) * 0.30f
                val inSub = len * 0.22f
                pool.drawOpticalLine(nc, inX, inY, inX + dirX * cos(a1) * inSub, inY + dirY * sin(a1) * inSub, cfg.secondaryRgb, lineA * 0.62f, 0.55f * d, coronaWidthMul = 3.2f, coronaAlphaScale = 0.26f, corePaint = strokeP)
                pool.drawOpticalLine(nc, inX, inY, inX + dirX * cos(a2) * inSub, inY + dirY * sin(a2) * inSub, cfg.secondaryRgb, lineA * 0.62f, 0.55f * d, coronaWidthMul = 3.2f, coronaAlphaScale = 0.26f, corePaint = strokeP)

                // Crisp crystalline diamond glint at peak frost tips
                if (glint > 0.76f) {
                    pool.drawAnamorphicGlint(nc, ex, ey, 4.2f * d, 4.2f * d, 0xFFFFFF, lineA * 0.92f, 0.65f * d, strokeP, fillP)
                } else if (glint > 0.62f) {
                    pool.drawRadialUnit(nc, ex, ey, 2.2f * d, 2.2f * d, 0xFFFFFF, lineA * 0.85f, pool.unitPinpointShader, fillP)
                }
            }
        }
    }

    private fun drawGlassDropletTrails(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: AnalogTextureLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        val count = min(cfg.densityCount, OpticalParticlePool.MAX_DROPLETS)
        val isSlowHeavyTear = count <= 3
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until count) {
            val baseSpeed = if (isSlowHeavyTear) (0.022f + i * 0.006f) else pool.dropletSpeed[i]
            // Subtle stick-slip surface-tension glide modulation on glass
            val stickSlip = if (isSlowHeavyTear) sin(t * 0.85f + pool.dropletPhase[i]) * 0.012f else 0f
            val rawY = wrap01(pool.dropletY[i] + t * baseSpeed * cfg.speed + stickSlip)
            val baseX: Float
            val yNorm: Float
            if (isSlowHeavyTear) {
                when (i) {
                    // Tear 0 & 1 crawl along unobstructed outer left & right glass margins outside cover
                    0 -> {
                        baseX = 0.048f
                        yNorm = rawY
                    }
                    1 -> {
                        baseX = 0.952f
                        yNorm = rawY
                    }
                    else -> {
                        // Tear 2 glides visibly down the open lower glass pane beneath the album cover
                        baseX = 0.165f
                        val loStart = (coverBot + 0.015f).coerceAtMost(0.58f)
                        yNorm = loStart + rawY * (0.97f - loStart)
                    }
                }
            } else {
                yNorm = rawY
                baseX = OpticalCoverFrame.deflectXToSideCorridor(pool.dropletX[i], yNorm, i, w, h, coverCenterYFraction)
            }
            val xNorm = (baseX + sin(t * (if (isSlowHeavyTear) 0.22f else 0.45f) + pool.dropletPhase[i]) * (if (isSlowHeavyTear) 0.006f else 0.004f)).coerceIn(0.015f, 0.985f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * (0.68f + 0.32f * pool.dropletSize[i].coerceIn(0.6f, 1.3f)) * vis * mask).coerceIn(0f, 0.56f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val trailLen = if (isSlowHeavyTear) (98f + i * 28f) * d else (18f + pool.dropletSize[i] * 26f) * d
            val dropR = if (isSlowHeavyTear) (3.6f + i * 0.5f) * d else (1.8f + pool.dropletSize[i] * 1.9f) * d

            // Thin damp glossy glass streak behind slow-gliding droplet
            pool.drawTaperedStreak(nc, cx, cy - trailLen, cx, cy, cfg.secondaryRgb, alpha * 0.62f, (if (isSlowHeavyTear) 1.45f else 0.85f) * d, strokeP)
            // Refracted liquid droplet bead
            pool.drawRadialUnit(nc, cx, cy, dropR, dropR * 1.38f, cfg.primaryRgb, alpha * 0.88f, pool.unitLensDiskShader, fillP)
            // Convex-lens focused bottom meniscus caustic highlight (signature real wet-glass optics)
            pool.drawRadialUnit(nc, cx, cy + dropR * 0.62f, dropR * 0.72f, dropR * 0.34f, 0xFFFFFF, alpha * 0.80f, pool.unitPinpointShader, fillP)
            // Crisp top-left specular highlight dot
            pool.drawRadialUnit(nc, cx - dropR * 0.28f, cy - dropR * 0.34f, dropR * 0.42f, dropR * 0.42f, 0xFFFFFF, alpha * 0.96f, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawFilm35mm(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: AnalogTextureLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val frameIdx = floor((t * 14f).toDouble()).toInt() // 14fps projector gate cadence for authentic 35mm jitter
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        // Warm 35mm amber edge light leaks positioned cleanly in visible corners & lower-cover flank
        // Subtle 14fps projector lamp cadence (±5%) for authentic organic analog cinema breath
        val bulbFlicker = 0.95f + 0.05f * (moodHash01(frameIdx * 3571 + 19) * 2f - 1f)
        val leakPulse = (0.68f + 0.32f * sin(t * 0.55f)) * bulbFlicker
        val leakA = (cfg.peakAlpha * 0.66f * leakPulse * vis).coerceIn(0f, 0.44f)
        val screenP = pool.screenFillPaint
        pool.drawRadialUnit(nc, w * 0.04f, h * 0.07f, w * 0.38f, h * 0.26f, cfg.secondaryRgb, leakA, pool.unitSoftCoronaShader, screenP)
        pool.drawRadialUnit(nc, w * 0.96f, h * 0.88f, w * 0.30f, h * 0.26f, cfg.secondaryRgb, leakA * 0.64f, pool.unitSoftCoronaShader, screenP)
        pool.drawRadialUnit(nc, w * 0.03f, h * (coverBot + 0.05f), w * 0.26f, h * 0.24f, cfg.secondaryRgb, leakA * 0.54f, pool.unitSoftCoronaShader, screenP)

        // Intermittent ultra-fine vertical 35mm projector hair scratches with whisper-soft halation corona
        for (s in 0 until 4) {
            val roll = moodHash01(frameIdx * 919 + s * 313 + 7)
            if (roll < 0.42f) continue
            val sxNorm = if (s % 2 == 0) {
                0.02f + moodHash01(frameIdx * 1741 + s * 89) * 0.07f
            } else {
                0.06f + moodHash01(frameIdx * 1741 + s * 89) * 0.88f
            }
            val mask = OpticalSpatialMask.factor(sxNorm, 0.50f, maskStrength)
            val sa = (cfg.peakAlpha * 0.52f * vis * mask).coerceIn(0f, 0.34f)
            val sx = sxNorm * w
            pool.drawOpticalLine(nc, sx, 0f, sx, h, cfg.primaryRgb, sa, 0.68f * d, coronaWidthMul = 3.2f, coronaAlphaScale = 0.24f, corePaint = strokeP)
        }

        // Intermittent film dust specks deflected outside portrait cover so analog texture reads immediately
        val speckCount = min(cfg.densityCount, 16)
        for (i in 0 until speckCount) {
            val sxNorm = moodHash01(frameIdx * 2311 + i * 71)
            val rawSy = moodHash01(frameIdx * 5381 + i * 43)
            val syNorm = OpticalCoverFrame.deflectYOutsideCover(sxNorm, rawSy, i, w, h, coverCenterYFraction, 0.94f)
            val mask = OpticalSpatialMask.factor(sxNorm, syNorm, maskStrength)
            val a = (cfg.peakAlpha * 0.62f * vis * mask).coerceIn(0f, 0.38f)
            pool.drawRadialUnit(nc, sxNorm * w, syNorm * h, 1.4f * d, 1.4f * d, cfg.primaryRgb, a, pool.unitPinpointShader, fillP)
        }

        // Enhanced fine 35mm silver-halide film grain stipple across frame edges, sky crown & lower deck
        fillP.shader = null
        fillP.colorFilter = null
        val grainCount = 52
        for (g in 0 until grainCount) {
            val gxNorm = moodHash01(frameIdx * 6131 + g * 197 + 13)
            val rawGy = moodHash01(frameIdx * 7919 + g * 131 + 29)
            val gyNorm = OpticalCoverFrame.deflectYOutsideCover(gxNorm, rawGy, g, w, h, coverCenterYFraction, 0.96f)
            val mask = OpticalSpatialMask.factor(gxNorm, gyNorm, maskStrength)
            val ga = (cfg.peakAlpha * 0.36f * vis * mask).coerceIn(0f, 0.24f)
            if (ga <= 0.01f) continue
            fillP.color = argb(cfg.primaryRgb, pool.clampAlpha(ga))
            nc.drawCircle(gxNorm * w, gyNorm * h, 0.85f * d, fillP)
        }
    }

    private fun drawCyberScanlineMatrix(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: AnalogTextureLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Cyber Synth: subtle pulsing horizontal scanlines + dot-matrix shimmer around top, outer rails & lower deck
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        strokeP.shader = null
        strokeP.colorFilter = null
        fillP.shader = null
        fillP.colorFilter = null

        val scanSpacing = 12f * d
        val scanScroll = (t * 18f * cfg.speed * d) % scanSpacing
        val sweepY = wrap01(t * 0.16f * cfg.speed) * h
        strokeP.strokeWidth = 0.65f * d

        var y = scanScroll
        while (y < h) {
            val yNorm = y / h
            val distSweep = kotlin.math.abs(y - sweepY) / (h * 0.16f)
            val sweepBoost = if (distSweep < 1f) (1f - distSweep) * 0.72f else 0f
            val mask = OpticalSpatialMask.factor(0.50f, yNorm, maskStrength)
            val lineA = (cfg.peakAlpha * (0.16f + sweepBoost * 0.42f) * vis * mask).coerceIn(0f, 0.32f)
            if (lineA > 0.008f) {
                val lineRgb = if (sweepBoost > 0.2f) cfg.primaryRgb else cfg.secondaryRgb
                if (sweepBoost > 0.22f) {
                    // Active CRT scanline sweep gets Leica optical halation corona + crisp core
                    pool.drawOpticalLine(nc, 0f, y, w, y, lineRgb, lineA, 0.70f * d, coronaWidthMul = 4.2f, coronaAlphaScale = 0.32f, corePaint = strokeP)
                } else {
                    pool.screenStrokePaint.shader = null
                    pool.screenStrokePaint.colorFilter = null
                    pool.screenStrokePaint.strokeWidth = 0.70f * d
                    pool.screenStrokePaint.color = argb(lineRgb, pool.clampAlpha(lineA))
                    nc.drawLine(0f, y, w, y, pool.screenStrokePaint)
                }
            }
            y += scanSpacing
        }

        // Pulsing cinema CRT optical dot-matrix nodes (soft corona bloom + pinpoint core, zero raw vector dots)
        val cols = 10
        val rows = 7
        for (r in 0 until rows) {
            val rawY = 0.04f + (r.toFloat() / (rows - 1)) * 0.90f
            for (c in 0 until cols) {
                val rawX = 0.035f + (c.toFloat() / (cols - 1)) * 0.93f
                val pulse = (sin(t * 2.4f + r * 0.9f + c * 0.7f) + 1f) * 0.5f
                if (pulse < 0.50f) continue
                val xNorm: Float
                val yNorm: Float
                if (OpticalCoverFrame.isOccludedByCover(rawX, rawY, w, h, coverCenterYFraction)) {
                    xNorm = OpticalCoverFrame.deflectXToSideCorridor(rawX, rawY, r + c, w, h, coverCenterYFraction)
                    yNorm = rawY
                } else {
                    xNorm = rawX
                    yNorm = rawY
                }
                val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
                val dotA = (cfg.peakAlpha * 0.52f * (pulse - 0.50f) * 2.0f * vis * mask).coerceIn(0f, 0.40f)
                if (dotA <= 0.01f) continue
                val dotRgb = if ((r + c) % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb
                val cx = xNorm * w
                val cy = yNorm * h
                pool.drawRadialUnit(nc, cx, cy, 4.6f * d, 4.6f * d, dotRgb, dotA * 0.42f, pool.unitSoftCoronaShader, pool.screenFillPaint)
                pool.drawRadialUnit(nc, cx, cy, 1.55f * d, 1.55f * d, 0xFFFFFF, dotA * 0.92f, pool.unitPinpointShader, fillP)
            }
        }
    }
}
