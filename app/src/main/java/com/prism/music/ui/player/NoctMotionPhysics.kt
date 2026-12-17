package com.prism.music.ui.player

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/**
 * NOCT 4/5 Signature Motion Physics & Choreography specifications.
 *
 * All continuous animation states in the player are exposed as read-deferred lambdas (`() -> Float`)
 * and consumed strictly inside `Modifier.graphicsLayer`, `Modifier.drawBehind`, `Modifier.layout`,
 * or AGSL shader uniforms to guarantee 0 recompositions (120fps Phase Skipping).
 */
object NoctMotionPhysics {
    // ── 1. Play / Pause Lighting & Weight Synchronization ──────────────────────
    const val PAUSE_ART_SCALE: Float = 0.86f
    const val PLAY_ART_SCALE: Float = 1.00f

    const val PAUSE_SPRING_DAMPING: Float = 0.85f
    const val PAUSE_SPRING_STIFFNESS: Float = 300f

    const val PLAY_SPRING_DAMPING: Float = 0.72f
    const val PLAY_SPRING_STIFFNESS: Float = 280f

    /** Background 3D volumetric backlight intensity: dims 35% (1.0 -> 0.65) on pause like a standby hi-fi amp. */
    const val BACKLIGHT_PLAY_INTENSITY: Float = 1.00f
    const val BACKLIGHT_PAUSE_INTENSITY: Float = 0.65f
    const val BACKLIGHT_PLAY_DAMPING: Float = 0.78f
    const val BACKLIGHT_PLAY_STIFFNESS: Float = 140f
    const val BACKLIGHT_PAUSE_DAMPING: Float = 0.85f
    const val BACKLIGHT_PAUSE_STIFFNESS: Float = 220f

    /** Ambient LP shadow contraction factor synced to Play (1.0) vs Pause (0.52). */
    const val SHADOW_PLAY_INTENSITY: Float = 1.00f
    const val SHADOW_PAUSE_INTENSITY: Float = 0.52f

    fun artScaleSpring(playing: Boolean): SpringSpec<Float> = if (playing) {
        spring(dampingRatio = PLAY_SPRING_DAMPING, stiffness = PLAY_SPRING_STIFFNESS)
    } else {
        spring(dampingRatio = PAUSE_SPRING_DAMPING, stiffness = PAUSE_SPRING_STIFFNESS)
    }

    fun backlightIntensitySpring(playing: Boolean): SpringSpec<Float> = if (playing) {
        spring(dampingRatio = BACKLIGHT_PLAY_DAMPING, stiffness = BACKLIGHT_PLAY_STIFFNESS)
    } else {
        spring(dampingRatio = BACKLIGHT_PAUSE_DAMPING, stiffness = BACKLIGHT_PAUSE_STIFFNESS)
    }

    fun targetBacklightIntensity(playing: Boolean): Float =
        if (playing) BACKLIGHT_PLAY_INTENSITY else BACKLIGHT_PAUSE_INTENSITY

    fun targetShadowIntensity(playing: Boolean): Float =
        if (playing) SHADOW_PLAY_INTENSITY else SHADOW_PAUSE_INTENSITY

    // ── 2. 3-Beat Staggered Track Transition Choreography ────────────────────
    /** Beat 1: Album artwork reacts first (260ms, subtle 0.96 -> 1.0 scale + horizontal slide). */
    const val TRACK_ART_DURATION_MS: Int = 260
    const val TRACK_ART_START_SCALE: Float = 0.96f
    val TRACK_ART_SLIDE_DP: Dp = 20.dp

    /** Beat 2: Title & artist drift upward like mist after a 60ms stagger (340ms, 6dp rise). */
    const val TRACK_TEXT_STAGGER_MS: Int = 60
    const val TRACK_TEXT_DURATION_MS: Int = 340
    val TRACK_TEXT_RISE_DP: Dp = 6.dp

    /** Beat 3: Stage-dimmer ambient backdrop hue/palette transition (750ms). */
    const val TRACK_BACKDROP_DIMMER_MS: Int = 750

    // ── 3. Continuous Mini Player <-> Full Player Morph Physics ──────────────
    const val MORPH_OPEN_DAMPING: Float = com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODAL_DAMPING
    const val MORPH_OPEN_STIFFNESS: Float = com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODAL_STIFFNESS
    const val MORPH_CLOSE_DAMPING: Float = com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODAL_DAMPING
    const val MORPH_CLOSE_STIFFNESS: Float = com.prism.music.ui.theme.obsidian.NoctMotion.PLAYER_MODAL_STIFFNESS
    val MORPH_DRAG_DISTANCE_DP: Dp = 260.dp
    const val MORPH_COMMIT_THRESHOLD: Float = 0.14f

    fun morphOpenSpring(): SpringSpec<Float> =
        com.prism.music.ui.theme.obsidian.NoctMotion.playerModalSpring()

    fun morphCloseSpring(): SpringSpec<Float> =
        com.prism.music.ui.theme.obsidian.NoctMotion.playerModalSpring()

    /** Interpolates bounding [Rect] smoothly across continuous [expansionFraction] (0f = mini, 1f = full). */
    fun interpolateRect(from: Rect, to: Rect, expansionFraction: Float): Rect {
        val f = expansionFraction.coerceIn(0f, 1f)
        return Rect(
            left = lerp(from.left, to.left, f),
            top = lerp(from.top, to.top, f),
            right = lerp(from.right, to.right, f),
            bottom = lerp(from.bottom, to.bottom, f),
        )
    }

    /** Opacity of the floating Smoked Glass mini bar as it melts into the full Obsidian canvas. */
    fun miniBarAlpha(expansionFraction: Float): Float =
        (1f - expansionFraction.coerceIn(0f, 1f) * 2.2f).coerceIn(0f, 1f)

    /** Opacity of the full-player chrome fading in over the expanding Obsidian surface without hard cuts. */
    fun fullPlayerChromeAlpha(expansionFraction: Float): Float =
        ((expansionFraction.coerceIn(0f, 1f) - 0.18f) / 0.82f).coerceIn(0f, 1f)

    // ── 4. Hi-Fi Scrubber Dial Detent Detection ──────────────────────────────
    private const val EDGE_START_EPSILON = 0.004f
    private const val EDGE_END_EPSILON = 0.996f

    /**
     * Converts synced lyric timestamps into normalized scrubber fractions `(0.005..0.995)`
     * so dragging across lyric boundaries produces clean, discrete hi-fi dial detents.
     */
    fun computeLyricBoundaryFractions(lineTimesMs: List<Long>, durationMs: Long): List<Float> {
        if (durationMs <= 0L || lineTimesMs.isEmpty()) return emptyList()
        val dur = durationMs.toFloat()
        val out = ArrayList<Float>(lineTimesMs.size)
        var lastFraction = -1f
        for (timeMs in lineTimesMs) {
            if (timeMs <= 0L || timeMs >= durationMs) continue
            val fraction = (timeMs.toFloat() / dur).coerceIn(0.005f, 0.995f)
            if (fraction > lastFraction + 0.001f) {
                out.add(fraction)
                lastFraction = fraction
            }
        }
        return out
    }

    /**
     * Returns `true` strictly at the instant a scrubber drag crosses a lyric timeline boundary,
     * an explicit chapter/blend mark, or locks onto the exact track start (`0:00`) / end (`1.0`).
     * Never fires repeatedly while hovering on an edge or scrubbing across empty space.
     */
    fun crossedDialDetent(
        prevFraction: Float,
        nextFraction: Float,
        lyricMarks: List<Float>,
        otherMarks: List<Float> = emptyList(),
    ): Boolean {
        if (prevFraction < 0f) return false
        val hitStartEdge = prevFraction > EDGE_START_EPSILON && nextFraction <= EDGE_START_EPSILON
        val hitEndEdge = prevFraction < EDGE_END_EPSILON && nextFraction >= EDGE_END_EPSILON
        if (hitStartEdge || hitEndEdge) return true
        for (m in lyricMarks) {
            if ((prevFraction < m) != (nextFraction < m)) return true
        }
        for (m in otherMarks) {
            if ((prevFraction < m) != (nextFraction < m)) return true
        }
        return false
    }
}
