package com.prism.music.custom.vfx

import android.graphics.Canvas as AndroidCanvas
import com.prism.music.custom.argb
import com.prism.music.custom.lerpRgb
import com.prism.music.custom.moodHash01
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Optical Engine 1: [StreakEngine]
 *
 * Renders physically grounded optical light streaks and trajectories with 0 per-frame allocations:
 * - Crisp angled rain streaks (`15°`, `0.9dp`) and steep blizzard flurries (`50°`)
 * - Periodic shooting stars (`6~9s`) with razor-fine tapered trails & coma head
 * - Single ultra-fine slow diagonal contrail with feathered dispersion wake
 * - High-speed horizontal desert sand gusts, highway light trails, and parabolic flight arcs
 */
internal object StreakEngine {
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
        cfg: StreakLayerConfig,
        pool: OpticalParticlePool,
    ) {
        if (vis <= 0.005f) return
        when (cfg.mode) {
            StreakMode.RAIN_DIAGONAL -> drawDiagonalStreaks(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
            StreakMode.METEOR_PERIODIC -> drawPeriodicMeteor(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool)
            StreakMode.CONTRAIL_SLOW -> drawSlowContrail(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            StreakMode.SAND_GUST -> drawSandGust(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            StreakMode.HIGHWAY_TRAIL -> drawHighwayTrails(nc, w, h, d, t, vis, bassBounce, maskStrength, cfg, pool)
            StreakMode.PARABOLIC_ARC -> drawParabolicArcs(nc, w, h, d, t, vis, maskStrength, cfg, pool)
            StreakMode.ELECTRIC_SPARKS -> drawElectricSparks(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
        }
    }

    private fun drawDiagonalStreaks(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: StreakLayerConfig,
        pool: OpticalParticlePool,
    ) {
        val count = min(cfg.count, OpticalParticlePool.MAX_STREAKS)
        val gustAngle = sin(t * 0.65f) * cfg.windGustAmp * 18f
        val angle = cfg.angleDeg + gustAngle
        val dirX = angleDownDx(angle)
        val dirY = angleDownDy(angle)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val ySpan = (cfg.yMaxNorm - cfg.yMinNorm).coerceAtLeast(0.15f)
        val speedBoost = 1f + rms * 0.14f + bassBounce * 0.10f

        for (i in 0 until count) {
            val depth = pool.streakDepth[i]
            val speed = cfg.speedNormPerSec * pool.streakSpeed[i] * (0.68f + 0.56f * depth) * speedBoost
            val travel = t * speed
            val yProg = wrap01(pool.streakY[i] + travel * dirY)
            val yNorm = cfg.yMinNorm + yProg * ySpan
            val xNorm = wrap01(pool.streakX[i] + travel * dirX * (h / w.coerceAtLeast(1f)))

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val rawAlpha = (cfg.alphaMin + (cfg.alphaMax - cfg.alphaMin) * depth) * vis * mask
            val alpha = rawAlpha.coerceIn(0f, 0.72f)
            if (alpha <= 0.01f) continue

            val headX = xNorm * w
            val headY = yNorm * h
            val lenPx = (cfg.minLengthDp + (cfg.maxLengthDp - cfg.minLengthDp) * depth * pool.streakLenScale[i]) * d
            val tailX = headX - dirX * lenPx
            val tailY = headY - dirY * lenPx
            val widthPx = (cfg.widthDp * (0.72f + 0.52f * depth)) * d
            val rgb = pickColor3(pool.streakColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)

            pool.drawTaperedStreak(nc, tailX, tailY, headX, headY, rgb, alpha, widthPx, strokeP)

            // Subtle optical specular bead on foreground streaks only
            if (depth > 0.78f && alpha > 0.14f) {
                pool.drawRadialUnit(
                    nc = nc,
                    cx = headX,
                    cy = headY,
                    radiusX = widthPx * 1.45f,
                    radiusY = widthPx * 1.45f,
                    rgb = 0xFFFFFF,
                    alpha = alpha * 0.52f,
                    shader = pool.unitPinpointShader,
                    paint = fillP,
                )
            }
        }
    }

    private fun drawPeriodicMeteor(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        midHigh: Float,
        maskStrength: Float,
        cfg: StreakLayerConfig,
        pool: OpticalParticlePool,
    ) {
        val isShowerCluster = cfg.count >= 2 && cfg.periodMaxSec <= 3.6f
        val avgPeriod = ((cfg.periodMinSec + cfg.periodMaxSec) * 0.5f).coerceAtLeast(1.4f)
        val streamCount = cfg.count.coerceIn(1, 3)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        // Consistent radiant diagonal vector for meteor shower vs organic diagonal for single meteor
        val rad = cfg.angleDeg.coerceIn(18f, 65f) * (PI.toFloat() / 180f)
        val dirX = -cos(rad)
        val dirY = sin(rad)

        for (s in 0 until streamCount) {
            val stagger = if (isShowerCluster) s * 0.24f else s * (avgPeriod * 0.43f)
            val shiftedT = t + stagger
            val cycleIdx = floor((shiftedT / avgPeriod).toDouble()).toInt()
            val localTime = shiftedT - cycleIdx * avgPeriod
            val jitterSpan = (cfg.periodMaxSec - cfg.periodMinSec).coerceAtLeast(0.4f)
            val jitterDelay = moodHash01(cycleIdx * 919 + s * 313 + 7) * jitterSpan * 0.55f
            val activeDur = if (isShowerCluster) 0.78f else 0.92f
            val u = (localTime - jitterDelay) / activeDur
            if (u <= 0f || u >= 1f) continue

            val ease = 1f - (1f - u) * (1f - u)
            val startXNorm = if (isShowerCluster) {
                0.34f + moodHash01(cycleIdx * 1741 + s * 97) * 0.64f
            } else {
                0.54f + moodHash01(cycleIdx * 1741 + s * 97) * 0.42f
            }
            val startYNorm = cfg.yMinNorm + moodHash01(cycleIdx * 2311 + s * 53) * ((cfg.yMaxNorm - cfg.yMinNorm) * 0.55f)
            val travelDist = w * (if (isShowerCluster) 0.52f else 0.42f) * (0.78f + moodHash01(cycleIdx * 641 + s * 19) * 0.40f)
            val hx = startXNorm * w + dirX * ease * travelDist
            val hy = startYNorm * h + dirY * ease * travelDist

            val tailLen = (cfg.minLengthDp + (cfg.maxLengthDp - cfg.minLengthDp) * sin(u * PI.toFloat())) * d
            val tx = hx - dirX * tailLen
            val ty = hy - dirY * tailLen

            val envelope = sin(u * PI.toFloat())
            val mask = OpticalSpatialMask.factor((hx / w).coerceIn(0f, 1f), (hy / h).coerceIn(0f, 1f), maskStrength)
            val alpha = (envelope * (cfg.alphaMax + midHigh * 0.10f) * vis * mask).coerceIn(0f, 0.85f)
            if (alpha <= 0.01f) continue

            pool.drawTaperedStreak(nc, tx, ty, hx, hy, cfg.secondaryRgb, alpha * 0.42f, cfg.widthDp * 2.4f * d, strokeP)
            pool.drawTaperedStreak(nc, (tx + hx) * 0.45f, (ty + hy) * 0.45f, hx, hy, cfg.primaryRgb, alpha, cfg.widthDp * d, strokeP)
            pool.drawRadialUnit(nc, hx, hy, 3.6f * d, 3.6f * d, 0xFFFFFF, alpha, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawSlowContrail(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: StreakLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Single ultra-fine white contrail slowly crossing diagonally across upper sky
        val cycleSec = cfg.periodMaxSec.coerceAtLeast(16f)
        val u = wrap01(t / cycleSec)
        val startX = -w * 0.10f
        val startY = h * (cfg.yMinNorm + 0.18f)
        val endX = w * 1.12f
        val endY = h * (cfg.yMinNorm + 0.04f)

        val headX = startX + (endX - startX) * u
        val headY = startY + (endY - startY) * u
        val tailU = (u - 0.56f).coerceAtLeast(0f)
        val tailX = startX + (endX - startX) * tailU
        val tailY = startY + (endY - startY) * tailU

        val edgeFade = sin(u.coerceIn(0f, 1f) * PI.toFloat()).coerceIn(0f, 1f)
        val mask = OpticalSpatialMask.factor((headX / w).coerceIn(0f, 1f), (headY / h).coerceIn(0f, 1f), maskStrength)
        val alpha = (cfg.alphaMax * (0.45f + 0.55f * edgeFade) * vis * mask).coerceIn(0f, 0.56f)
        if (alpha <= 0.008f) return

        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        // Soft dispersing atmospheric vapor halo
        pool.drawTaperedStreak(nc, tailX, tailY, headX, headY, cfg.secondaryRgb, alpha * 0.28f, cfg.widthDp * 5.2f * d, strokeP)
        // Ultra-fine crisp white contrail filament
        pool.drawTaperedStreak(nc, tailX, tailY, headX, headY, cfg.primaryRgb, alpha * 0.85f, cfg.widthDp * d, strokeP)
        // Tiny sunlit glint at leading aircraft tip (no aircraft icon!)
        pool.drawRadialUnit(nc, headX, headY, 2.2f * d, 2.2f * d, 0xFFFFFF, alpha * 0.90f, pool.unitPinpointShader, fillP)
    }

    private fun drawSandGust(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: StreakLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // High-speed horizontal ultra-fine warm sand-gold air streams
        val count = min(cfg.count, OpticalParticlePool.MAX_STREAKS)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val gustWave = 0.82f + 0.28f * sin(t * 0.95f) + rms * 0.20f

        for (i in 0 until count) {
            val depth = pool.streakDepth[i]
            val speed = cfg.speedNormPerSec * pool.streakSpeed[i] * (0.70f + 0.65f * depth) * gustWave
            val xNorm = wrap01(pool.streakX[i] + t * speed)
            val baseY = cfg.yMinNorm + pool.streakY[i] * (cfg.yMaxNorm - cfg.yMinNorm)
            val waveY = sin(xNorm * 5.2f + pool.streakPhase[i] + t * 1.4f) * 0.022f * depth
            val yNorm = (baseY + waveY).coerceIn(0.02f, 0.98f)

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            // Gust envelope makes wind currents visibly surge and ebb
            val densityPulse = 0.55f + 0.45f * sin(xNorm * 4.5f - t * 2.2f + pool.streakPhase[i])
            val alpha = ((cfg.alphaMin + (cfg.alphaMax - cfg.alphaMin) * depth) * densityPulse * vis * mask).coerceIn(0f, 0.60f)
            if (alpha <= 0.01f) continue

            val headX = xNorm * w
            val headY = yNorm * h
            val lenPx = (cfg.minLengthDp + (cfg.maxLengthDp - cfg.minLengthDp) * depth * pool.streakLenScale[i]) * d
            val tiltY = lenPx * 0.07f
            val rgb = pickColor3(pool.streakColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            val widthPx = (cfg.widthDp * (0.75f + 0.55f * depth)) * d

            pool.drawTaperedStreak(nc, headX - lenPx, headY + tiltY, headX, headY, rgb, alpha * 0.85f, widthPx, strokeP)

            // Ultra-fine sunlit sand grain pinpoint
            if (i % 2 == 0) {
                pool.drawRadialUnit(nc, headX, headY, (1.1f + depth * 0.9f) * d, (1.1f + depth * 0.9f) * d, lerpRgb(rgb, 0xFFFBEB, 0.35f), alpha * 0.78f, pool.unitPinpointShader, fillP)
            }
        }
    }

    private fun drawHighwayTrails(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: StreakLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Midnight Drive: highway tunnel perspective — white headlights (left) & crimson taillights (right) streaking past outer edges
        val count = min(cfg.count, OpticalParticlePool.MAX_STREAKS)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val speedBoost = 1f + bassBounce * 0.25f

        for (i in 0 until count) {
            val depth = pool.streakDepth[i]
            val rightLane = (i % 2 == 1)
            val progress = wrap01(pool.streakX[i] + t * cfg.speedNormPerSec * pool.streakSpeed[i] * (0.65f + 0.70f * depth) * speedBoost)
            // Accelerate outward along perspective tunnel from center-edge toward outer viewport edge
            val accel = progress * progress
            val xNorm = if (rightLane) {
                0.76f + accel * 0.28f
            } else {
                0.24f - accel * 0.28f
            }
            val baseY = cfg.yMinNorm + pool.streakY[i] * (cfg.yMaxNorm - cfg.yMinNorm)
            val ySpread = (baseY - 0.50f) * (0.78f + accel * 0.42f)
            val yNorm = (0.50f + ySpread).coerceIn(0.06f, 0.94f)

            val fadeIn = (progress / 0.14f).coerceIn(0f, 1f)
            val fadeOut = ((1f - progress) / 0.14f).coerceIn(0f, 1f)
            val mask = OpticalSpatialMask.factor(xNorm.coerceIn(0f, 1f), yNorm, maskStrength)
            val alpha = ((cfg.alphaMin + (cfg.alphaMax - cfg.alphaMin) * depth) * fadeIn * fadeOut * vis * mask).coerceIn(0f, 0.65f)
            if (alpha <= 0.01f) continue

            val hx = xNorm * w
            val hy = yNorm * h
            val len = (cfg.minLengthDp + (cfg.maxLengthDp - cfg.minLengthDp) * (0.4f + 0.85f * progress) * depth) * d
            val dir = if (rightLane) 1f else -1f
            val slopeY = (yNorm - 0.50f) * len * 0.34f
            // Left incoming lane = crisp white/warm-white headlights; right lane = rich red taillights
            val rgb = if (rightLane) cfg.secondaryRgb else cfg.primaryRgb
            val widthPx = cfg.widthDp * (0.75f + progress * 0.85f) * d

            pool.drawTaperedStreak(nc, hx - dir * len, hy - slopeY, hx, hy, rgb, alpha, widthPx, strokeP)
            pool.drawRadialUnit(nc, hx, hy, widthPx * 1.9f, widthPx * 1.4f, rgb, alpha * 0.55f, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawParabolicArcs(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        maskStrength: Float,
        cfg: StreakLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Paper Plane: zero clipart! Single crisp pure-white point of light gliding on a poetic parabolic arc with a fading slender silk trail
        val arcCount = cfg.count.coerceIn(1, 3)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val trailSteps = 10

        for (a in 0 until arcCount) {
            val period = 8.8f + a * 2.4f
            val u = wrap01((t + a * 3.1f) / period)
            val fade = sin(u * PI.toFloat()).coerceIn(0f, 1f)
            if (fade <= 0.02f) continue

            val baseY = 0.28f + a * 0.14f
            val lift = 0.14f
            val hxNorm = -0.06f + u * 1.12f
            val hyNorm = baseY - sin(u * PI.toFloat()) * lift + sin(u * TWO_PI + a) * 0.020f
            val mask = OpticalSpatialMask.factor(hxNorm.coerceIn(0f, 1f), hyNorm.coerceIn(0f, 1f), maskStrength)
            val headAlpha = (cfg.alphaMax * fade * vis * mask).coerceIn(0f, 0.68f)
            if (headAlpha <= 0.01f) continue

            // Slender curved silk trail softly dissolving behind the pure-white leading point
            val trailSpan = 0.28f
            strokeP.shader = null
            strokeP.colorFilter = null
            var prevX = 0f
            var prevY = 0f
            for (step in 0..trailSteps) {
                val frac = step.toFloat() / trailSteps // 0 = far tail, 1 = head
                val su = (u - trailSpan * (1f - frac)).coerceAtLeast(0f)
                val sxNorm = -0.06f + su * 1.12f
                val syNorm = baseY - sin(su * PI.toFloat()) * lift + sin(su * TWO_PI + a) * 0.020f
                val sx = sxNorm * w
                val sy = syNorm * h
                if (step > 0) {
                    val segAlpha = headAlpha * frac * frac * 0.80f
                    strokeP.strokeWidth = (cfg.widthDp * (0.35f + 0.75f * frac)) * d
                    strokeP.color = argb(if (frac > 0.65f) cfg.primaryRgb else cfg.secondaryRgb, segAlpha)
                    nc.drawLine(prevX, prevY, sx, sy, strokeP)
                }
                prevX = sx
                prevY = sy
            }

            // Sharp pure-white luminous point + whisper-soft halo (zero paper airplane icon!)
            val hx = hxNorm * w
            val hy = hyNorm * h
            pool.drawRadialUnit(nc, hx, hy, 8.5f * d, 8.5f * d, cfg.secondaryRgb, headAlpha * 0.42f, pool.unitSoftBokehShader, fillP)
            pool.drawRadialUnit(nc, hx, hy, 2.8f * d, 2.8f * d, 0xFFFFFF, headAlpha * 1.15f, pool.unitPinpointShader, fillP)
        }
    }

    private fun drawElectricSparks(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        bassBounce: Float,
        maskStrength: Float,
        cfg: StreakLayerConfig,
        pool: OpticalParticlePool,
    ) {
        // Electric Sparks: short intense platinum & electric-gold sparks firing rapidly from behind album & edges with thin fading trails
        val count = min(cfg.count, OpticalParticlePool.MAX_STREAKS)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val energy = 1f + rms * 0.25f + bassBounce * 0.25f

        for (i in 0 until count) {
            val cycleDur = 0.72f + pool.streakSpeed[i] * 0.68f
            val localT = t * cfg.speedNormPerSec + pool.streakPhase[i]
            val cycleIdx = floor((localT / cycleDur).toDouble()).toInt()
            val u = (localT - cycleIdx * cycleDur) / cycleDur
            if (u <= 0f || u >= 0.72f) continue

            val life = u / 0.72f
            // Decelerating ballistic burst
            val ease = 1f - (1f - life) * (1f - life)
            val fromAlbum = (i % 3 != 0)
            val originX = if (fromAlbum) {
                0.50f + (moodHash01(cycleIdx * 1301 + i * 29) - 0.5f) * 0.34f
            } else {
                if (i % 2 == 0) 0.04f else 0.96f
            }
            val originY = if (fromAlbum) {
                0.35f + (moodHash01(cycleIdx * 2311 + i * 43) - 0.5f) * 0.22f
            } else {
                0.14f + moodHash01(cycleIdx * 4219 + i * 17) * 0.72f
            }

            val angle = moodHash01(cycleIdx * 7919 + i * 83) * TWO_PI
            val dist = (0.10f + pool.streakDepth[i] * 0.18f) * energy
            val dx = cos(angle) * dist
            val dy = sin(angle) * dist + life * life * 0.045f // slight gravity pull at tail end
            val xNorm = (originX + dx * ease).coerceIn(0.01f, 0.99f)
            val yNorm = (originY + dy * ease).coerceIn(0.01f, 0.99f)

            val prevEase = (ease - 0.22f).coerceAtLeast(0f)
            val pxNorm = (originX + dx * prevEase).coerceIn(0.01f, 0.99f)
            val pyNorm = (originY + dy * prevEase).coerceIn(0.01f, 0.99f)

            val env = (1f - life) * (1f - life) * (life / 0.14f).coerceIn(0f, 1f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = ((cfg.alphaMin + (cfg.alphaMax - cfg.alphaMin) * pool.streakDepth[i]) * env * energy * vis * mask).coerceIn(0f, 0.72f)
            if (alpha <= 0.01f) continue

            val rgb = pickColor3(pool.streakColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            pool.drawTaperedStreak(nc, pxNorm * w, pyNorm * h, xNorm * w, yNorm * h, rgb, alpha, cfg.widthDp * (0.75f + 0.5f * (1f - life)) * d, strokeP)
            pool.drawRadialUnit(nc, xNorm * w, yNorm * h, 2.2f * d, 2.2f * d, 0xFFFFFF, alpha * 0.95f, pool.unitPinpointShader, fillP)
        }
    }
}
