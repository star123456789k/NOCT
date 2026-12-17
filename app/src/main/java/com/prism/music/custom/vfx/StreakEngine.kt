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
        coverCenterYFraction: Float = 0.35f,
    ) {
        if (vis <= 0.005f) return
        when (cfg.mode) {
            StreakMode.RAIN_DIAGONAL -> drawDiagonalStreaks(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool)
            StreakMode.METEOR_PERIODIC -> drawPeriodicMeteor(nc, w, h, d, t, vis, midHigh, maskStrength, cfg, pool, coverCenterYFraction)
            StreakMode.CONTRAIL_SLOW -> drawSlowContrail(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            StreakMode.SAND_GUST -> drawSandGust(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool)
            StreakMode.HIGHWAY_TRAIL -> drawHighwayTrails(nc, w, h, d, t, vis, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
            StreakMode.PARABOLIC_ARC -> drawParabolicArcs(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
            StreakMode.ELECTRIC_SPARKS -> drawElectricSparks(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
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

            // Subtle optical specular bead on foreground streaks + lower-edge micro splash mist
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
                if (yNorm > 0.87f && cfg.angleDeg < 30f && i % 3 == 0) {
                    val splashA = ((yNorm - 0.87f) / 0.13f).coerceIn(0f, 1f) * alpha * 0.45f
                    pool.drawRadialUnit(
                        nc = nc,
                        cx = headX,
                        cy = headY,
                        radiusX = widthPx * 5.2f,
                        radiusY = widthPx * 2.1f,
                        rgb = cfg.secondaryRgb,
                        alpha = splashA,
                        shader = pool.unitSoftBokehShader,
                        paint = fillP,
                    )
                }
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
        coverCenterYFraction: Float,
    ) {
        val isShowerCluster = cfg.count >= 2 && cfg.periodMaxSec <= 3.6f
        val avgPeriod = ((cfg.periodMinSec + cfg.periodMaxSec) * 0.5f).coerceAtLeast(1.4f)
        val streamCount = cfg.count.coerceIn(1, 3)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (s in 0 until streamCount) {
            val stagger = if (isShowerCluster) s * 0.24f else s * (avgPeriod * 0.43f)
            val shiftedT = t + stagger
            val cycleIdx = floor((shiftedT / avgPeriod).toDouble()).toInt()
            val localTime = shiftedT - cycleIdx * avgPeriod
            val jitterSpan = (cfg.periodMaxSec - cfg.periodMinSec).coerceAtLeast(0.4f)
            val jitterDelay = moodHash01(cycleIdx * 919 + s * 313 + 7) * jitterSpan * 0.45f
            val activeDur = if (isShowerCluster) 0.85f else 0.98f
            val u = (localTime - jitterDelay) / activeDur
            if (u <= 0f || u >= 1f) continue

            val ease = 1f - (1f - u) * (1f - u)
            val baseAngleDeg = cfg.angleDeg.coerceIn(22f, 52f)
            val useTopCrown: Boolean
            val effAngleDeg: Float
            val startXNorm: Float
            val startYNorm: Float

            if (isShowerCluster) {
                // Meteor Shower (#31): all 2~3 simultaneous meteors pour down along a consistent parallel diagonal angle
                val tinyNaturalSpread = (moodHash01(cycleIdx * 1307 + s * 41) - 0.5f) * 2.4f
                effAngleDeg = (baseAngleDeg + tinyNaturalSpread).coerceIn(20f, 54f)
                val corridor = (cycleIdx + s) % 3
                when (corridor) {
                    0 -> {
                        // Upper-right crown corridor sweeping cleanly above/past top-right of album art
                        useTopCrown = true
                        startXNorm = 0.42f + moodHash01(cycleIdx * 1741 + s * 97) * 0.54f
                        startYNorm = 0.015f + moodHash01(cycleIdx * 2311 + s * 53) * (coverTop * 0.45f).coerceIn(0.02f, 0.06f)
                    }
                    1 -> {
                        // Far-right celestial flank descending toward open lower-left horizon
                        useTopCrown = false
                        startXNorm = 0.88f + moodHash01(cycleIdx * 1741 + s * 97) * 0.14f
                        startYNorm = (coverBot - 0.04f).coerceIn(0.36f, 0.54f) + moodHash01(cycleIdx * 2311 + s * 53) * 0.10f
                    }
                    else -> {
                        // Open lower celestial horizon right below the album cover
                        useTopCrown = false
                        startXNorm = 0.54f + moodHash01(cycleIdx * 1741 + s * 97) * 0.44f
                        startYNorm = (coverBot + 0.015f) + moodHash01(cycleIdx * 2311 + s * 53) * 0.13f
                    }
                }
            } else {
                // Night Sky (#27): solitary meteor alternating cleanly between top sky crown and open lower horizon
                useTopCrown = ((cycleIdx + s) % 2 == 0)
                effAngleDeg = if (useTopCrown && w < h) 14f else baseAngleDeg
                startXNorm = 0.62f + moodHash01(cycleIdx * 1741 + s * 97) * 0.36f
                startYNorm = if (useTopCrown) {
                    0.018f + moodHash01(cycleIdx * 2311 + s * 53) * (coverTop * 0.42f).coerceIn(0.02f, 0.055f)
                } else {
                    (coverBot + 0.015f) + moodHash01(cycleIdx * 2311 + s * 53) * 0.14f
                }
            }
            val rad = effAngleDeg * (PI.toFloat() / 180f)
            val dirX = -cos(rad)
            val dirY = sin(rad)
            val travelDist = w * (if (isShowerCluster) 0.60f else 0.48f) * (0.82f + moodHash01(cycleIdx * 641 + s * 19) * 0.34f)
            val hx = startXNorm * w + dirX * ease * travelDist
            val hy = startYNorm * h + dirY * ease * travelDist

            val tailLen = (cfg.minLengthDp + (cfg.maxLengthDp - cfg.minLengthDp) * sin(u * PI.toFloat())) * d
            val tx = hx - dirX * tailLen
            val ty = hy - dirY * tailLen

            val envelope = sin(u * PI.toFloat())
            val mask = OpticalSpatialMask.factor((hx / w).coerceIn(0f, 1f), (hy / h).coerceIn(0f, 1f), maskStrength)
            val alpha = (envelope * (cfg.alphaMax + midHigh * 0.10f) * vis * mask).coerceIn(0f, 0.88f)
            if (alpha <= 0.01f) continue

            // 3-layer atmospheric ionization wake: wide silver-blue ionized halo -> razor incandescent core -> coma flare
            pool.drawTaperedStreak(nc, tx, ty, hx, hy, cfg.tertiaryRgb, alpha * 0.34f, cfg.widthDp * 3.4f * d, strokeP)
            pool.drawTaperedStreak(nc, (tx + hx) * 0.35f, (ty + hy) * 0.35f, hx, hy, cfg.secondaryRgb, alpha * 0.68f, cfg.widthDp * 1.85f * d, strokeP)
            pool.drawTaperedStreak(nc, (tx + hx) * 0.58f, (ty + hy) * 0.58f, hx, hy, cfg.primaryRgb, alpha, cfg.widthDp * d, strokeP)
            pool.drawRadialUnit(nc, hx, hy, 4.4f * d, 4.4f * d, 0xFFFFFF, alpha, pool.unitPinpointShader, fillP)
            if (envelope > 0.72f) {
                val flareA = ((envelope - 0.72f) / 0.28f) * alpha * 0.68f
                pool.drawAnamorphicGlint(nc, hx, hy, 8.5f * d, 4.2f * d, 0xFFFFFF, flareA, 0.75f * d, strokeP, fillP)
            }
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
        coverCenterYFraction: Float,
    ) {
        // Single ultra-fine white contrail slowly crossing diagonally across the open top sky crown cleanly above the album cover
        val cycleSec = cfg.periodMaxSec.coerceAtLeast(16f)
        val u = wrap01(t / cycleSec)
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val startX = -w * 0.08f
        val startY = h * (coverTop * 0.84f).coerceIn(0.06f, 0.11f)
        val endX = w * 1.10f
        val endY = h * 0.022f

        val headX = startX + (endX - startX) * u
        val headY = startY + (endY - startY) * u
        val tailU = (u - 0.62f).coerceAtLeast(0f)
        val tailX = startX + (endX - startX) * tailU
        val tailY = startY + (endY - startY) * tailU

        val edgeFade = sin(u.coerceIn(0f, 1f) * PI.toFloat()).coerceIn(0f, 1f)
        val mask = OpticalSpatialMask.factor((headX / w).coerceIn(0f, 1f), (headY / h).coerceIn(0f, 1f), maskStrength)
        val alpha = (cfg.alphaMax * (0.52f + 0.48f * edgeFade) * vis * mask).coerceIn(0f, 0.58f)
        if (alpha <= 0.008f) return

        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        // Realistic dispersing vapor wake widening softly behind the condensation line
        val midX = (tailX + headX) * 0.5f
        val midY = (tailY + headY) * 0.5f
        val contrailLen = kotlin.math.hypot((headX - tailX).toDouble(), (headY - tailY).toDouble()).toFloat()
        val contrailDeg = kotlin.math.atan2((headY - tailY).toDouble(), (headX - tailX).toDouble()).toFloat() * (180f / PI.toFloat())
        if (contrailLen > 8f) {
            pool.drawFeatheredBeam(
                nc = nc,
                cx = midX,
                cy = midY,
                halfW = contrailLen * 0.52f,
                halfL = cfg.widthDp * 8.0f * d,
                angleDeg = contrailDeg,
                rgb = cfg.secondaryRgb,
                alpha = alpha * 0.34f,
                paint = pool.screenFillPaint,
            )
        }
        // Soft dispersing atmospheric vapor halo
        pool.drawTaperedStreak(nc, tailX, tailY, headX, headY, cfg.secondaryRgb, alpha * 0.36f, cfg.widthDp * 4.0f * d, pool.screenStrokePaint)
        // Ultra-fine crisp white contrail filament
        pool.drawTaperedStreak(nc, tailX, tailY, headX, headY, cfg.primaryRgb, alpha * 0.92f, cfg.widthDp * d, strokeP)
        // Tiny sunlit glint + airy corona at leading tip (no aircraft icon!)
        pool.drawRadialUnit(nc, headX, headY, 8.5f * d, 8.5f * d, cfg.secondaryRgb, alpha * 0.42f, pool.unitSoftCoronaShader, pool.screenFillPaint)
        pool.drawRadialUnit(nc, headX, headY, 2.8f * d, 2.8f * d, 0xFFFFFF, alpha * 0.96f, pool.unitPinpointShader, fillP)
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
        coverCenterYFraction: Float,
    ) {
        // Midnight Drive: highway tunnel perspective — white headlights (left) & crimson taillights (right) streaking visibly outside the album cover & across lower margins
        val count = min(cfg.count, OpticalParticlePool.MAX_STREAKS)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val speedBoost = 1f + bassBounce * 0.25f
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until count) {
            val depth = pool.streakDepth[i]
            val rightLane = (i % 2 == 1)
            val progress = wrap01(pool.streakX[i] + t * cfg.speedNormPerSec * pool.streakSpeed[i] * (0.65f + 0.70f * depth) * speedBoost)
            val accel = progress * progress
            val baseY = cfg.yMinNorm + pool.streakY[i] * (cfg.yMaxNorm - cfg.yMinNorm)
            val ySpread = (baseY - 0.56f) * (0.80f + accel * 0.42f)
            val yNorm = (0.56f + ySpread).coerceIn(0.06f, 0.94f)
            // Stay outside the opaque album cover in the upper half, widen smoothly in the open lower half
            val inUpperCoverBand = w < h && yNorm < coverBot
            val xNorm = if (rightLane) {
                if (inUpperCoverBand) 0.90f + accel * 0.14f else 0.72f + accel * 0.32f
            } else {
                if (inUpperCoverBand) 0.10f - accel * 0.14f else 0.28f - accel * 0.32f
            }

            val fadeIn = (progress / 0.14f).coerceIn(0f, 1f)
            val fadeOut = ((1f - progress) / 0.14f).coerceIn(0f, 1f)
            val mask = OpticalSpatialMask.factor(xNorm.coerceIn(0f, 1f), yNorm, maskStrength)
            val alpha = ((cfg.alphaMin + (cfg.alphaMax - cfg.alphaMin) * depth) * fadeIn * fadeOut * vis * mask).coerceIn(0f, 0.68f)
            if (alpha <= 0.01f) continue

            val hx = xNorm * w
            val hy = yNorm * h
            val len = (cfg.minLengthDp + (cfg.maxLengthDp - cfg.minLengthDp) * (0.4f + 0.85f * progress) * depth) * d
            val dir = if (rightLane) 1f else -1f
            val slopeY = (yNorm - 0.54f) * len * 0.34f
            val rgb = if (rightLane) cfg.secondaryRgb else cfg.primaryRgb
            val widthPx = cfg.widthDp * (0.78f + progress * 0.85f) * d

            pool.drawTaperedStreak(nc, hx - dir * len, hy - slopeY, hx, hy, rgb, alpha, widthPx, strokeP)
            pool.drawRadialUnit(nc, hx, hy, widthPx * 4.0f, widthPx * 2.8f, rgb, alpha * 0.38f, pool.unitSoftCoronaShader, pool.screenFillPaint)
            pool.drawRadialUnit(nc, hx, hy, widthPx * 2.2f, widthPx * 1.6f, rgb, alpha * 0.66f, pool.unitPinpointShader, fillP)
            // Subtle Leica horizontal anamorphic headlight/taillight flare on nearest fast passes
            if (progress > 0.50f && depth > 0.55f) {
                val flareW = (16f + progress * 22f) * d
                pool.drawRadialUnit(nc, hx, hy, flareW, widthPx * 1.35f, rgb, alpha * 0.46f, pool.unitSoftCoronaShader, pool.screenFillPaint)
            }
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
        coverCenterYFraction: Float,
    ) {
        // Paper Plane: zero clipart! Single crisp pure-white point of light gliding cleanly below the album cover (and alternating high across top sky crown) with a fading slender silk trail
        val arcCount = cfg.count.coerceIn(1, 3)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val trailSteps = 12
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (a in 0 until arcCount) {
            val period = 8.4f + a * 2.4f
            val shifted = t + a * 3.1f
            val cycleIdx = floor((shifted / period).toDouble()).toInt()
            val u = (shifted - cycleIdx * period) / period
            val fade = sin(u * PI.toFloat()).coerceIn(0f, 1f)
            if (fade <= 0.02f) continue

            // Alternate between grand open lower-horizon parabolic arc right below album art & crisp high top-crown sky arc
            val highCrownArc = (cycleIdx % 3 == 2)
            val baseY = if (highCrownArc) (coverTop * 0.86f).coerceIn(0.06f, 0.11f) else (coverBot + 0.13f + a * 0.05f)
            val lift = if (highCrownArc) (coverTop * 0.56f).coerceIn(0.04f, 0.07f) else 0.11f
            val leftToRight = (cycleIdx % 2 == 0)
            val hxNorm = if (leftToRight) (-0.06f + u * 1.12f) else (1.06f - u * 1.12f)
            val hyNorm = baseY - sin(u * PI.toFloat()) * lift + sin(u * TWO_PI + a) * 0.012f
            val mask = OpticalSpatialMask.factor(hxNorm.coerceIn(0f, 1f), hyNorm.coerceIn(0f, 1f), maskStrength)
            val headAlpha = (cfg.alphaMax * 1.12f * fade * vis * mask).coerceIn(0f, 0.74f)
            if (headAlpha <= 0.01f) continue

            // Dual-layer Leica silk trail (soft outer corona + slender luminous core) softly dissolving behind the pure-white point
            val trailSpan = 0.36f
            var prevX = 0f
            var prevY = 0f
            for (step in 0..trailSteps) {
                val frac = step.toFloat() / trailSteps
                val su = (u - trailSpan * (1f - frac)).coerceAtLeast(0f)
                val sxNorm = if (leftToRight) (-0.06f + su * 1.12f) else (1.06f - su * 1.12f)
                val syNorm = baseY - sin(su * PI.toFloat()) * lift + sin(su * TWO_PI + a) * 0.012f
                val sx = sxNorm * w
                val sy = syNorm * h
                if (step > 0) {
                    val segAlpha = headAlpha * frac * frac * 0.88f
                    val segW = (cfg.widthDp * (0.42f + 0.82f * frac)) * d
                    val segRgb = if (frac > 0.65f) cfg.primaryRgb else cfg.secondaryRgb
                    pool.drawOpticalLine(nc, prevX, prevY, sx, sy, segRgb, segAlpha, segW, coronaWidthMul = 3.8f, coronaAlphaScale = 0.30f, corePaint = strokeP)
                }
                prevX = sx
                prevY = sy
            }

            // Sharp pure-white luminous point + Leica dual-corona halo (zero paper airplane icon!)
            val hx = hxNorm * w
            val hy = hyNorm * h
            pool.drawRadialUnit(nc, hx, hy, 14f * d, 14f * d, cfg.secondaryRgb, headAlpha * 0.44f, pool.unitSoftCoronaShader, pool.screenFillPaint)
            pool.drawRadialUnit(nc, hx, hy, 3.4f * d, 3.4f * d, 0xFFFFFF, headAlpha * 1.16f, pool.unitPinpointShader, fillP)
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
        coverCenterYFraction: Float,
    ) {
        // Electric Sparks: high-velocity platinum & electric-gold sparks bursting OUTWARD from the album cover's 4 outer edges & viewport borders!
        val count = min(cfg.count, OpticalParticlePool.MAX_STREAKS)
        val strokeP = pool.addStrokePaint
        val fillP = pool.addFillPaint
        val energy = 1f + rms * 0.25f + bassBounce * 0.25f
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until count) {
            val cycleDur = 0.68f + pool.streakSpeed[i] * 0.64f
            val localT = t * cfg.speedNormPerSec + pool.streakPhase[i]
            val cycleIdx = floor((localT / cycleDur).toDouble()).toInt()
            val u = (localT - cycleIdx * cycleDur) / cycleDur
            if (u <= 0f || u >= 0.74f) continue

            val life = u / 0.74f
            val ease = 1f - (1f - life) * (1f - life)
            val edgeSlot = (i + cycleIdx) % 5
            val along = moodHash01(cycleIdx * 1301 + i * 29)
            val spread = (moodHash01(cycleIdx * 7919 + i * 83) - 0.5f) * 1.45f // ±42° outward cone

            val originX: Float
            val originY: Float
            val angle: Float
            when (edgeSlot) {
                0 -> { // Album cover TOP rim -> shoot upward into open top sky
                    originX = OpticalCoverFrame.COVER_LEFT_NORM + along * (OpticalCoverFrame.COVER_RIGHT_NORM - OpticalCoverFrame.COVER_LEFT_NORM)
                    originY = coverTop
                    angle = -(PI.toFloat() * 0.5f) + spread
                }
                1 -> { // Album cover BOTTOM rim -> shoot downward into open lower stage
                    originX = OpticalCoverFrame.COVER_LEFT_NORM + along * (OpticalCoverFrame.COVER_RIGHT_NORM - OpticalCoverFrame.COVER_LEFT_NORM)
                    originY = coverBot
                    angle = (PI.toFloat() * 0.5f) + spread
                }
                2 -> { // Album cover LEFT rim -> shoot outward left
                    originX = OpticalCoverFrame.COVER_LEFT_NORM
                    originY = coverTop + along * (coverBot - coverTop)
                    angle = PI.toFloat() + spread * 0.75f
                }
                3 -> { // Album cover RIGHT rim -> shoot outward right
                    originX = OpticalCoverFrame.COVER_RIGHT_NORM
                    originY = coverTop + along * (coverBot - coverTop)
                    angle = spread * 0.75f
                }
                else -> { // Screen outer side borders shooting inward-diagonally across lower flanks
                    val leftSide = (i % 2 == 0)
                    originX = if (leftSide) 0.02f else 0.98f
                    originY = coverBot + along * 0.42f
                    angle = (if (leftSide) 0f else PI.toFloat()) + spread * 0.65f
                }
            }

            val dist = (0.09f + pool.streakDepth[i] * 0.18f) * energy
            val dx = cos(angle) * dist
            val dy = sin(angle) * dist + life * life * 0.055f // subtle ballistic gravity drop
            val xNorm = (originX + dx * ease).coerceIn(0.01f, 0.99f)
            val yNorm = (originY + dy * ease).coerceIn(0.01f, 0.99f)

            val prevEase = (ease - 0.24f).coerceAtLeast(0f)
            val pxNorm = (originX + dx * prevEase).coerceIn(0.01f, 0.99f)
            val pyNorm = (originY + dy * prevEase).coerceIn(0.01f, 0.99f)

            val env = (1f - life) * (1f - life) * (life / 0.12f).coerceIn(0f, 1f)
            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val alpha = ((cfg.alphaMin + (cfg.alphaMax - cfg.alphaMin) * pool.streakDepth[i]) * env * energy * vis * mask).coerceIn(0f, 0.76f)
            if (alpha <= 0.01f) continue

            val baseRgb = pickColor3(pool.streakColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            // Incandescent cooling curve: white-hot platinum ignition -> electric gold/amber tail
            val rgb = if (life < 0.25f) lerpRgb(0xFFFFFF, baseRgb, life / 0.25f) else lerpRgb(baseRgb, cfg.tertiaryRgb, ((life - 0.25f) / 0.75f) * 0.55f)
            val hx = xNorm * w
            val hy = yNorm * h
            pool.drawTaperedStreak(nc, pxNorm * w, pyNorm * h, hx, hy, rgb, alpha, cfg.widthDp * (0.80f + 0.55f * (1f - life)) * d, strokeP)
            pool.drawRadialUnit(nc, hx, hy, 2.6f * d, 2.6f * d, 0xFFFFFF, alpha * 0.96f, pool.unitPinpointShader, fillP)
            if (life < 0.20f && i % 3 == 0) {
                pool.drawAnamorphicGlint(nc, hx, hy, 6.0f * d, 3.5f * d, 0xFFFFFF, alpha * 0.70f, 0.70f * d, strokeP, fillP)
            }
        }
    }
}
