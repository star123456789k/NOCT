package com.prism.music.custom.vfx

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Path as AndroidPath
import com.prism.music.custom.argb
import com.prism.music.custom.lerpRgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Optical Engine 4: [TumbleSilhouetteEngine]
 *
 * Abstract 3D-tumbling translucent optical silhouettes using periodic horizontal width modulation
 * (`cos(flipPhase)`) to convey realistic 3D flip physics with zero cartoon/clipart shapes:
 * - Pale pink-white curved sakura petals + 2 foreground out-of-focus petals (Cherry Blossom)
 * - Heavy deep-crimson velvet petals with subtle ruby rim-light (Crimson Rose)
 * - Abstract curved-plane autumn leaves in amber / burning orange / bronze (Autumn)
 * - Sleek elongated emerald-silver bamboo leaf blades (Bamboo Grove)
 * - Tiny translucent lavender petals falling from upper vertical drapes (Wisteria)
 * - Abstract luminous light-ribbon wing silhouettes (Butterfly)
 */
internal object TumbleSilhouetteEngine {
    private const val UNIT = 100f

    // Pre-allocated immutable unit paths (0 per-frame Path allocations)
    private val sakuraCurvePath = AndroidPath().apply {
        // Soft asymmetric curved petal silhouette (abstract optical curve)
        moveTo(0f, -UNIT * 0.46f)
        cubicTo(UNIT * 0.44f, -UNIT * 0.52f, UNIT * 0.62f, -UNIT * 0.04f, UNIT * 0.08f, UNIT * 0.50f)
        cubicTo(-UNIT * 0.48f, UNIT * 0.14f, -UNIT * 0.40f, -UNIT * 0.40f, 0f, -UNIT * 0.46f)
        close()
    }

    private val crimsonPetalPath = AndroidPath().apply {
        // Broad velvet curved petal silhouette
        moveTo(0f, -UNIT * 0.50f)
        cubicTo(UNIT * 0.66f, -UNIT * 0.44f, UNIT * 0.68f, UNIT * 0.28f, 0f, UNIT * 0.52f)
        cubicTo(-UNIT * 0.68f, UNIT * 0.28f, -UNIT * 0.66f, -UNIT * 0.44f, 0f, -UNIT * 0.50f)
        close()
    }

    private val autumnCurvedPlanePath = AndroidPath().apply {
        // Abstract smooth curved-plane leaf silhouette (strictly zero jagged maple clipart!)
        moveTo(0f, -UNIT * 0.56f)
        cubicTo(UNIT * 0.50f, -UNIT * 0.24f, UNIT * 0.46f, UNIT * 0.22f, UNIT * 0.04f, UNIT * 0.56f)
        cubicTo(-UNIT * 0.36f, UNIT * 0.30f, -UNIT * 0.48f, -UNIT * 0.14f, 0f, -UNIT * 0.56f)
        close()
    }

    private val bambooBladePath = AndroidPath().apply {
        // Sleek, narrow, elongated bamboo leaf blade
        moveTo(0f, -UNIT * 0.64f)
        cubicTo(UNIT * 0.20f, -UNIT * 0.22f, UNIT * 0.18f, UNIT * 0.24f, 0f, UNIT * 0.64f)
        cubicTo(-UNIT * 0.18f, UNIT * 0.24f, -UNIT * 0.20f, -UNIT * 0.22f, 0f, -UNIT * 0.64f)
        close()
    }

    private val wisteriaPetalPath = AndroidPath().apply {
        // Tiny translucent teardrop petal
        moveTo(0f, -UNIT * 0.44f)
        cubicTo(UNIT * 0.38f, -UNIT * 0.16f, UNIT * 0.36f, UNIT * 0.28f, 0f, UNIT * 0.48f)
        cubicTo(-UNIT * 0.36f, UNIT * 0.28f, -UNIT * 0.38f, -UNIT * 0.16f, 0f, -UNIT * 0.44f)
        close()
    }

    private val lightWingPath = AndroidPath().apply {
        // Abstract optical light-ribbon crescent
        moveTo(-UNIT * 0.55f, 0f)
        cubicTo(-UNIT * 0.20f, -UNIT * 0.48f, UNIT * 0.32f, -UNIT * 0.34f, UNIT * 0.55f, 0f)
        cubicTo(UNIT * 0.24f, UNIT * 0.22f, -UNIT * 0.18f, UNIT * 0.18f, -UNIT * 0.55f, 0f)
        close()
    }

    private fun pathFor(shape: TumbleShape): AndroidPath = when (shape) {
        TumbleShape.SAKURA_PETAL -> sakuraCurvePath
        TumbleShape.CRIMSON_PETAL -> crimsonPetalPath
        TumbleShape.AUTUMN_CURVED_LEAF -> autumnCurvedPlanePath
        TumbleShape.BAMBOO_BLADE -> bambooBladePath
        TumbleShape.WISTERIA_PETAL -> wisteriaPetalPath
        TumbleShape.LIGHT_WING -> lightWingPath
    }

    fun draw(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: TumbleSilhouetteLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float = 0.35f,
    ) {
        if (vis <= 0.005f) return
        if (cfg.shape == TumbleShape.LIGHT_WING) {
            drawLightWingPairSilhouettes(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
            return
        }
        val total = min(cfg.count + cfg.foregroundOutOfFocusCount, OpticalParticlePool.MAX_TUMBLE)
        val fgCount = cfg.foregroundOutOfFocusCount.coerceIn(0, total)
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val path = pathFor(cfg.shape)
        val gust = sin(t * 0.55f) * 0.022f

        for (i in 0 until total) {
            val isFg = i < fgCount
            val depth = if (isFg) 0.96f else (0.30f + pool.tumbleDepth[i] * 0.60f)
            val speedScale = if (isFg) 1.38f else (0.65f + 0.55f * depth)

            // Diagonal glide with organic breeze oscillation
            val yNorm = wrap01(pool.tumbleY[i] + t * cfg.fallSpeedNorm * speedScale)
            val sway = sin(t * (0.90f + depth * 0.55f) + pool.tumblePhase[i]) * 0.036f * depth
            var xNorm = wrap01(pool.tumbleX[i] + t * (cfg.driftXNorm + gust) * speedScale + sway)
            // Bias a portion of petals/leaves to outer framing corridors beside portrait album art
            if ((isFg || i % 3 == 0) && OpticalCoverFrame.isOccludedByCover(xNorm, yNorm, w, h, coverCenterYFraction)) {
                xNorm = OpticalCoverFrame.deflectXToSideCorridor(xNorm, yNorm, i, w, h, coverCenterYFraction)
            }

            // For Wisteria, softly fade in petals detaching near the upper vertical drapes
            val detachFade = if (cfg.shape == TumbleShape.WISTERIA_PETAL && yNorm < 0.16f) {
                (yNorm / 0.16f).coerceIn(0f, 1f)
            } else {
                1f
            }

            // 3D tumble via periodic horizontal width modulation (cos)
            val flipAngle = pool.tumbleFlipPhase[i] + t * pool.tumbleFlipRate[i] * cfg.flipSpeedMul
            val cosFlip = cos(flipAngle)
            val widthMod = 0.18f + 0.82f * abs(cosFlip)
            val rotDeg = (pool.tumbleRotDeg[i] + t * pool.tumbleRotSpeed[i] * (0.65f + 0.35f * depth)) % 360f

            val mask = OpticalSpatialMask.factor(xNorm, yNorm, maskStrength)
            val baseAlpha = if (isFg) {
                cfg.foregroundAlpha
            } else {
                cfg.alphaMin + (cfg.alphaMax - cfg.alphaMin) * depth
            }
            // Slight optical sheen when face-on vs edge-on
            val angleLum = 0.78f + 0.22f * widthMod
            val alpha = (baseAlpha * angleLum * detachFade * (1f + rms * 0.10f) * vis * mask).coerceIn(0f, 0.56f)
            if (alpha <= 0.008f) continue

            val sizeDp = if (isFg) {
                cfg.foregroundSizeDp * (0.88f + pool.tumbleSize[i] * 0.22f)
            } else {
                cfg.minSizeDp + (cfg.maxSizeDp - cfg.minSizeDp) * depth * pool.tumbleSize[i].coerceIn(0.65f, 1.25f)
            }
            val scaleY = (sizeDp * d) / UNIT
            val scaleX = scaleY * widthMod
            val cx = xNorm * w
            val cy = yNorm * h
            val baseRgb = pickColor3(pool.tumbleColorSlot[i], cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)
            // Physical 3D light catch: as curved petal/leaf flips near edge-on, light grazes the plane briefly
            val edgeCatch = ((1f - widthMod) / 0.82f).coerceIn(0f, 1f)
            val specularFlash = edgeCatch * edgeCatch
            val rgb = if (specularFlash > 0.28f && !isFg) {
                lerpRgb(baseRgb, 0xFFFFFF, specularFlash * 0.34f)
            } else {
                baseRgb
            }

            if (isFg) {
                // Out-of-focus foreground optical bokeh halo (aligned to petal rotation) + ultra-soft translucent silhouette
                pool.drawRadialUnit(nc, cx, cy, sizeDp * d * 0.82f, sizeDp * d * 0.56f, baseRgb, alpha * 0.78f, pool.unitSoftCoronaShader, pool.screenFillPaint, rotDeg)
            } else {
                // Subtle Leica optical depth-bleed corona behind each tumbling silhouette so edges never look like pasted paper cutouts
                pool.drawRadialUnit(nc, cx, cy, sizeDp * d * 0.74f, sizeDp * d * 0.58f, rgb, alpha * (0.24f + 0.16f * specularFlash), pool.unitSoftCoronaShader, pool.screenFillPaint, rotDeg)
            }

            fillP.shader = null
            fillP.colorFilter = null
            fillP.color = argb(rgb, pool.clampAlpha(if (isFg) alpha * 0.50f else alpha))
            nc.save()
            nc.translate(cx, cy)
            nc.rotate(rotDeg)
            nc.scale(scaleX, scaleY)
            nc.drawPath(path, fillP)

            // Optional crisp rim-light edge (e.g., Crimson Rose ruby edge glint) or subtle specular catch during 3D flip
            if (!isFg) {
                if (cfg.rimLightRgb != 0 && cfg.rimLightAlpha > 0.005f) {
                    val rimA = (cfg.rimLightAlpha * (0.55f + 0.45f * edgeCatch) * vis * mask).coerceIn(0f, 0.62f)
                    strokeP.shader = null
                    strokeP.colorFilter = null
                    strokeP.strokeWidth = 7.5f
                    strokeP.color = argb(cfg.rimLightRgb, pool.clampAlpha(rimA))
                    nc.drawPath(path, strokeP)
                } else if (specularFlash > 0.42f) {
                    val catchA = (alpha * 0.56f * specularFlash).coerceIn(0f, 0.38f)
                    strokeP.shader = null
                    strokeP.colorFilter = null
                    strokeP.strokeWidth = 5.5f
                    strokeP.color = argb(0xFFFFFF, pool.clampAlpha(catchA))
                    nc.drawPath(path, strokeP)
                }
            }
            nc.restore()
        }
    }

    private fun drawLightWingPairSilhouettes(
        nc: AndroidCanvas,
        w: Float,
        h: Float,
        d: Float,
        t: Float,
        vis: Float,
        rms: Float,
        maskStrength: Float,
        cfg: TumbleSilhouetteLayerConfig,
        pool: OpticalParticlePool,
        coverCenterYFraction: Float,
    ) {
        // Butterfly (Abstract Optics): ONLY 2~3 translucent paired arched light-wings gliding along
        // unobstructed trajectories (open lower-cover horizon & upper sky crown) + silver scale-dust wake
        val count = cfg.count.coerceIn(2, 3)
        val fillP = pool.addFillPaint
        val strokeP = pool.addStrokePaint
        val coverTop = OpticalCoverFrame.topNorm(w, h, coverCenterYFraction)
        val coverBot = OpticalCoverFrame.bottomNorm(w, h, coverCenterYFraction)

        for (i in 0 until count) {
            val period = 13.5f + i * 3.8f
            val u = wrap01((t + i * 4.4f) / period)
            val fromLeft = (i % 2 == 0)
            val xNorm = if (fromLeft) (-0.06f + u * 1.12f) else (1.06f - u * 1.12f)
            val baseY: Float
            val waveAmp: Float
            val minY: Float
            val maxY: Float
            when (i) {
                0 -> {
                    // Primary hero pair gliding across open horizon immediately below album cover
                    baseY = (coverBot + 0.085f).coerceAtMost(0.68f)
                    waveAmp = 0.052f
                    minY = coverBot + 0.015f
                    maxY = 0.78f
                }
                1 -> {
                    // Upper sky crown pair soaring gracefully above the album cover
                    baseY = (coverTop * 0.54f).coerceIn(0.048f, 0.095f)
                    waveAmp = 0.022f
                    minY = 0.025f
                    maxY = (coverTop - 0.01f).coerceAtLeast(0.085f)
                }
                else -> {
                    // Sweeping lower-frame pair drifting across open lower canvas
                    baseY = (coverBot + 0.21f).coerceAtMost(0.80f)
                    waveAmp = 0.055f
                    minY = coverBot + 0.06f
                    maxY = 0.88f
                }
            }
            val yNorm = (baseY + sin(u * PI.toFloat() * 2.5f + i * 1.7f) * waveAmp).coerceIn(minY, maxY)
            val edgeFade = sin(u * PI.toFloat()).coerceIn(0f, 1f)
            val mask = OpticalSpatialMask.factor(xNorm.coerceIn(0f, 1f), yNorm, maskStrength)
            val alpha = (cfg.alphaMax * edgeFade * (1f + rms * 0.12f) * vis * mask).coerceIn(0f, 0.54f)
            if (alpha <= 0.01f) continue

            val cx = xNorm * w
            val cy = yNorm * h
            val rgb = pickColor3(i, cfg.primaryRgb, cfg.secondaryRgb, cfg.tertiaryRgb)

            // Faint silver scale-dust afterglow trailing gently behind streamlined flight path
            for (m in 1..6) {
                val mu = (u - m * 0.018f).coerceAtLeast(0f)
                val mx = (if (fromLeft) (-0.06f + mu * 1.12f) else (1.06f - mu * 1.12f)) * w
                val my = ((baseY + sin(mu * PI.toFloat() * 2.5f + i * 1.7f) * waveAmp).coerceIn(minY, maxY)) * h +
                    sin(t * 2.2f + m * 1.4f + i) * 3.5f * d
                val dustA = alpha * (1f - m / 7f) * 0.62f
                pool.drawRadialUnit(nc, mx, my, (1.5f + (6 - m) * 0.35f) * d, (1.5f + (6 - m) * 0.35f) * d, 0xE2E8F0, dustA, pool.unitPinpointShader, fillP)
            }

            // Smooth wing-fold cycle (two delicate arched luminous ribbons folding & opening)
            val flap = 0.22f + 0.78f * abs(cos(t * (2.6f + i * 0.45f) * cfg.flipSpeedMul + i * 1.9f))
            val wingScale = ((cfg.minSizeDp + (cfg.maxSizeDp - cfg.minSizeDp) * (0.4f + 0.3f * i)) * d) / UNIT
            val headingDeg = (if (fromLeft) -14f else 194f) + cos(u * PI.toFloat() * 2.5f + i * 1.7f) * 18f

            // Ethereal Leica dual-layer optical corona around wing spine + flap-crest iridescent sheen
            val crestSheen = (0.72f + 0.28f * flap)
            pool.drawRadialUnit(nc, cx, cy, 22f * d, 15f * d, rgb, alpha * 0.42f * crestSheen, pool.unitSoftCoronaShader, pool.screenFillPaint)
            pool.drawRadialUnit(nc, cx, cy, 11f * d, 7.5f * d, 0xFFFFFF, alpha * 0.34f * crestSheen, pool.unitSoftBokehShader, fillP)

            nc.save()
            nc.translate(cx, cy)
            nc.rotate(headingDeg)

            val screenStrokeP = pool.screenStrokePaint
            screenStrokeP.shader = null
            screenStrokeP.colorFilter = null
            screenStrokeP.strokeWidth = 16.0f
            screenStrokeP.color = argb(rgb, pool.clampAlpha(alpha * 0.36f))

            fillP.shader = null
            fillP.colorFilter = null
            fillP.color = argb(lerpRgb(rgb, 0xFFFFFF, (1f - flap) * 0.24f), pool.clampAlpha(alpha * 0.74f))
            strokeP.shader = null
            strokeP.colorFilter = null
            strokeP.strokeWidth = 5.5f
            strokeP.color = argb(0xFFFFFF, pool.clampAlpha(alpha * (0.54f + 0.26f * (1f - flap))))

            // Upper arched luminous wing (soft corona edge + translucent light fill + crisp rim)
            nc.save()
            nc.scale(wingScale, wingScale * flap)
            nc.translate(0f, -UNIT * 0.16f)
            nc.drawPath(lightWingPath, screenStrokeP)
            nc.drawPath(lightWingPath, fillP)
            nc.drawPath(lightWingPath, strokeP)
            nc.restore()

            // Lower mirrored arched luminous wing
            nc.save()
            nc.scale(wingScale * 0.88f, -wingScale * flap * 0.86f)
            nc.translate(0f, -UNIT * 0.14f)
            nc.drawPath(lightWingPath, screenStrokeP)
            nc.drawPath(lightWingPath, fillP)
            nc.drawPath(lightWingPath, strokeP)
            nc.restore()

            nc.restore()
        }
    }
}
