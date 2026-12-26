package com.prism.music.custom.vfx

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas

/**
 * Master zero-allocation Draw-phase orchestrator for NOCT Leica Cinema Optical VFX.
 *
 * Composes all 6 optical physics engines in strict back-to-front visual depth order:
 * 1. [VeilCausticsEngine] (background volumetric veils, aurora, ocean silk, clouds, caustics, mist, ripples)
 * 2. [FlareHaloEngine] (backlights, God Rays, sheet lightning, orbital arcs, moon-path, sun glint, lens flares)
 * 3. [DofBokehEngine] (3-tier Far/Mid/Near optical bokeh, starfields, Milky Way band, wet-glass neon bokeh)
 * 4. [StreakEngine] (angled rain/blizzard streaks, periodic meteors, slow contrails, sand gusts)
 * 5. [TumbleSilhouetteEngine] (abstract 3D-tumbling petals, curved leaves, bamboo blades)
 * 6. [AnalogTextureEngine] (4-corner frost edge, wet glass droplet trails, 35mm film scratches)
 *
 * Reads animation time strictly via [timeProvider] during `DrawScope` execution so parent
 * composables incur **0 recompositions** at 120fps.
 */
internal object OpticalVfxCoordinator {
    fun DrawScope.drawOpticalRecipe(
        recipe: MoodVfxRecipe,
        pool: OpticalParticlePool,
        timeProvider: () -> Float,
        vis: Float,
        rms: Float,
        midHigh: Float,
        bassBounce: Float,
        coverCenterYFraction: Float = 0.35f,
        lightSurface: Boolean = false,
        maxAlphaCap: Float = MoodVfxRecipeRegistry.MAX_PLAYER_ATMOSPHERE_ALPHA,
    ) {
        if (vis <= 0.005f) return
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return

        val t = timeProvider()
        val d = density
        val nc = drawContext.canvas.nativeCanvas
        val maskStrength = recipe.spatialMaskStrength
        pool.setLightSurface(lightSurface)
        pool.maxRenderAlpha = maxAlphaCap.coerceIn(0f, 1f)

        // 1. Atmospheric Veils / Clouds / Aurora / Ocean / Caustics / Ripples
        recipe.veil?.let { cfg ->
            VeilCausticsEngine.draw(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
        }
        recipe.secondaryVeil?.let { cfg ->
            VeilCausticsEngine.draw(nc, w, h, d, t, vis, rms, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
        }

        // 2. Optical Flares / God Rays / Sheet Lightning / Moon Path / Orbital Arc / Rim Glow
        recipe.flare?.let { cfg ->
            FlareHaloEngine.draw(nc, w, h, d, t, vis, rms, midHigh, bassBounce, coverCenterYFraction, maskStrength, cfg, pool)
        }
        recipe.secondaryFlare?.let { cfg ->
            FlareHaloEngine.draw(nc, w, h, d, t, vis, rms, midHigh, bassBounce, coverCenterYFraction, maskStrength, cfg, pool)
        }

        // 3. 3-Tier Depth-of-Field Bokeh / Starfield / Milky Way / Wet Neon Bokeh
        recipe.bokeh?.let { cfg ->
            DofBokehEngine.draw(nc, w, h, d, t, vis, rms, midHigh, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
        }
        recipe.secondaryBokeh?.let { cfg ->
            DofBokehEngine.draw(nc, w, h, d, t, vis, rms, midHigh, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
        }

        // 4. High-Speed Streaks / Rain / Blizzard / Meteor / Contrail / Sand Gust
        recipe.streak?.let { cfg ->
            StreakEngine.draw(nc, w, h, d, t, vis, rms, midHigh, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
        }
        recipe.secondaryStreak?.let { cfg ->
            StreakEngine.draw(nc, w, h, d, t, vis, rms, midHigh, bassBounce, maskStrength, cfg, pool, coverCenterYFraction)
        }

        // 5. Abstract 3D-Tumbling Optical Silhouettes (Petals, Curved Leaves, Bamboo Blades)
        recipe.tumble?.let { cfg ->
            TumbleSilhouetteEngine.draw(nc, w, h, d, t, vis, rms, maskStrength, cfg, pool, coverCenterYFraction)
        }

        // 6. Optical Surface & Analog Texture (4-Corner Frost, Wet Glass Trails, 35mm Scratches)
        recipe.analog?.let { cfg ->
            AnalogTextureEngine.draw(nc, w, h, d, t, vis, maskStrength, cfg, pool, coverCenterYFraction)
        }
    }
}
