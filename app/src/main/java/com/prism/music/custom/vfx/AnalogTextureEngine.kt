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
    ) {
        if (vis <= 0.005f) return
        when (cfg.mode) {
            AnalogMode.FROST_EDGE_CORNERS -> drawFrostEdgeCorners(nc, w, h, d, t, vis, cfg, pool)
            AnalogMode.GLASS_DROPLET_TRAILS -> drawGlassDropletTrails(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            AnalogMode.FILM_35MM_SCRATCH_LEAK -> drawFilm35mm(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            AnalogMode.CYBER_SCANLINE_MATRIX -> drawCyberScanlineMatrix(nc, w, h, d, t, vis, maskStrength, cfg, pool)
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

                // Sub-crystalline side branches (fine frost lattice)
                val midX = cx + (ex - cx) * 0.56f
                val midY = cy + (ey - cy) * 0.56f
                val subLen = len * 0.28f
                val a1 = angleRad + 0.48f
                val a2 = angleRad - 0.48f
                strokeP.strokeWidth = 0.65f * d
                strokeP.color = argb(cfg.primaryRgb, lineA * 0.72f)
                nc.drawLine(midX, midY, midX + dirX * cos(a1) * subLen, midY + dirY * sin(a1) * subLen, strokeP)
                nc.drawLine(midX, midY, midX + dirX * cos(a2) * subLen, midY + dirY * sin(a2) * subLen, strokeP)

                // Tiny crystalline pinpoint glint at frost tip
                if (glint > 0.72f) {
                    pool.drawRadialUnit(nc, ex, ey, 2.4f * d, 2.4f * d, 0xFFFFFF, lineA * 0.90f, pool.unitPinpointShader, fillP)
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
    ) {
        val count = min(cfg.densityCount, OpticalParticlePool.MAX_DROPLETS)
        val isSlowHeavyTear = count <= 3
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint

        for (i in 0 until count) {
            val baseX = if (isSlowHeavyTear) {
                when (i) {
                    0 -> 0.14f
                    1 -> 0.85f
                    else -> 0.24f
                }
            } else {
                pool.dropletX[i]
            }
            val xNorm = baseX + sin(t * (if (isSlowHeavyTear) 0.22f else 0.45f) + pool.dropletPhase[i]) * (if (isSlowHeavyTear) 0.008f else 0.004f)
            // Slow heavy surface-tension crawl for heartbreak/cafe vs rolling raindrop speed
            val baseSpeed = if (isSlowHeavyTear) (0.022f + i * 0.006f) else pool.dropletSpeed[i]
            val yNorm = wrap01(pool.dropletY[i] + t * baseSpeed * cfg.speed)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = (cfg.peakAlpha * (0.65f + 0.35f * pool.dropletSize[i].coerceIn(0.6f, 1.3f)) * vis * mask).coerceIn(0f, 0.52f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val trailLen = if (isSlowHeavyTear) (92f + i * 28f) * d else (18f + pool.dropletSize[i] * 26f) * d
            val dropR = if (isSlowHeavyTear) (3.4f + i * 0.5f) * d else (1.8f + pool.dropletSize[i] * 1.9f) * d

            // Thin damp glossy glass streak behind slow-gliding droplet
            pool.drawTaperedStreak(nc, cx, cy - trailLen, cx, cy, cfg.secondaryRgb, alpha * 0.52f, (if (isSlowHeavyTear) 1.35f else 0.85f) * d, strokeP)
            // Refracted liquid droplet bead
            pool.drawRadialUnit(nc, cx, cy, dropR, dropR * 1.35f, cfg.primaryRgb, alpha * 0.86f, pool.unitLensDiskShader, fillP)
            // Specular highlight dot
            pool.drawRadialUnit(nc, cx - dropR * 0.25f, cy - dropR * 0.25f, dropR * 0.45f, dropR * 0.45f, 0xFFFFFF, alpha * 0.94f, pool.unitPinpointShader, fillP)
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
    ) {
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val frameIdx = floor((t * 14f).toDouble()).toInt() // 14fps projector gate cadence for authentic 35mm jitter

        // Warm 35mm amber corner light leak (top-left + subtle opposite lower-right edge)
        val leakPulse = 0.68f + 0.32f * sin(t * 0.55f)
        val leakA = (cfg.peakAlpha * 0.56f * leakPulse * vis).coerceIn(0f, 0.38f)
        pool.drawRadialUnit(nc, w * 0.04f, h * 0.14f, w * 0.34f, h * 0.34f, cfg.secondaryRgb, leakA, pool.unitSoftBokehShader, fillP)
        pool.drawRadialUnit(nc, w * 0.96f, h * 0.88f, w * 0.26f, h * 0.24f, cfg.secondaryRgb, leakA * 0.55f, pool.unitSoftBokehShader, fillP)

        // Intermittent ultra-fine vertical 35mm projector hair scratches
        strokeP.shader = null
        strokeP.colorFilter = null
        strokeP.strokeWidth = 0.65f * d
        for (s in 0 until 4) {
            val roll = moodHash01(frameIdx * 919 + s * 313 + 7)
            if (roll < 0.46f) continue
            val sxNorm = 0.06f + moodHash01(frameIdx * 1741 + s * 89) * 0.88f
            val mask = OpticalSpatialMask.factor(sxNorm, 0.50f, maskStrength)
            val sa = (cfg.peakAlpha * 0.48f * vis * mask).coerceIn(0f, 0.32f)
            strokeP.color = argb(cfg.primaryRgb, sa)
            val sx = sxNorm * w
            nc.drawLine(sx, 0f, sx, h, strokeP)
        }

        // Intermittent film dust specks
        val speckCount = min(cfg.densityCount, 14)
        for (i in 0 until speckCount) {
            val sxNorm = moodHash01(frameIdx * 2311 + i * 71)
            val syNorm = moodHash01(frameIdx * 5381 + i * 43)
            val mask = OpticalSpatialMask.factor(sxNorm, syNorm, maskStrength)
            val a = (cfg.peakAlpha * 0.58f * vis * mask).coerceIn(0f, 0.36f)
            pool.drawRadialUnit(nc, sxNorm * w, syNorm * h, 1.35f * d, 1.35f * d, cfg.primaryRgb, a, pool.unitPinpointShader, fillP)
        }

        // Enhanced fine 35mm silver-halide film grain stipple across frame edges & upper sky
        fillP.shader = null
        fillP.colorFilter = null
        val grainCount = 46
        for (g in 0 until grainCount) {
            val gxNorm = moodHash01(frameIdx * 6131 + g * 197 + 13)
            val gyNorm = moodHash01(frameIdx * 7919 + g * 131 + 29)
            val mask = OpticalSpatialMask.factor(gxNorm, gyNorm, maskStrength)
            val ga = (cfg.peakAlpha * 0.34f * vis * mask).coerceIn(0f, 0.22f)
            if (ga <= 0.01f) continue
            fillP.color = argb(cfg.primaryRgb, ga)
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
    ) {
        // Cyber Synth: ultra-subtle pulsing horizontal scanlines + dot-matrix shimmer (strictly masked in lyrics zone)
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
            val sweepBoost = if (distSweep < 1f) (1f - distSweep) * 0.65f else 0f
            val mask = OpticalSpatialMask.factor(0.50f, yNorm, maskStrength)
            val lineA = (cfg.peakAlpha * (0.14f + sweepBoost * 0.36f) * vis * mask).coerceIn(0f, 0.28f)
            if (lineA > 0.008f) {
                strokeP.color = argb(if (sweepBoost > 0.2f) cfg.primaryRgb else cfg.secondaryRgb, lineA)
                nc.drawLine(0f, y, w, y, strokeP)
            }
            y += scanSpacing
        }

        // Sparse pulsing cyber dot-matrix nodes near upper and outer edges
        val cols = 10
        val rows = 6
        for (r in 0 until rows) {
            val yNorm = 0.06f + (r.toFloat() / (rows - 1)) * 0.86f
            for (c in 0 until cols) {
                val xNorm = 0.04f + (c.toFloat() / (cols - 1)) * 0.92f
                val pulse = (sin(t * 2.4f + r * 0.9f + c * 0.7f) + 1f) * 0.5f
                if (pulse < 0.55f) continue
                val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
                val dotA = (cfg.peakAlpha * 0.42f * (pulse - 0.55f) * 2.2f * vis * mask).coerceIn(0f, 0.34f)
                if (dotA <= 0.01f) continue
                fillP.color = argb(if ((r + c) % 2 == 0) cfg.primaryRgb else cfg.secondaryRgb, dotA)
                nc.drawCircle(xNorm * w, yNorm * h, 1.15f * d, fillP)
            }
        }
    }
}
