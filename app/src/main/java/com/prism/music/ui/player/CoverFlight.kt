package com.prism.music.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.prism.music.data.model.hiRes
import com.prism.music.ui.theme.obsidian.ObsidianColors
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * NOCT 4/5 Continuous Mini Player <-> Full Player Morph Controller (120fps Phase Skipping).
 *
 * Ties directly into [expansionFraction] (`0f` = collapsed mini player, `1f` = expanded full player)
 * without conflicting with existing vertical dismiss/sheet gestures:
 * - While dragging upward on the mini player or tapping to open, the mini thumbnail physically expands
 *   in position, size, and corner radius toward the full-player gallery artwork (`layout` + `graphicsLayer`
 *   only, 0 recompositions), while the Smoked Glass mini bar melts continuously into the `#09090B` Obsidian canvas.
 * - Uses NOCT spring physics ([NoctMotionPhysics.morphOpenSpring] / [NoctMotionPhysics.morphCloseSpring])
 *   and hands off seamlessly from the finger's live drag position without snapping back to `0f`.
 */
object CoverFlight {
    /** The mini player's cover thumbnail bounds in root window coordinates. */
    var mini: Rect? = null
    /** The mini player's smoked-glass container bar bounds in root window coordinates. */
    var miniBar: Rect? = null
    /** Mini player thumbnail corner radius (8dp card/slim, 22dp pill). */
    var miniArtCornerDp: Dp = 8.dp
    /** The full player's gallery artwork bounds in root coordinates (null while closed). */
    var player by mutableStateOf<Rect?>(null)
    /** Full player artwork corner radius. */
    var playerArtCornerDp: Dp = 14.dp
    /** True while an open/close spring flight is active. */
    var flying by mutableStateOf(false)
        private set
    /** True while the user's finger is actively dragging upward from the mini player to expand. */
    var draggingFromMini by mutableStateOf(false)
        private set
    /** Continuous expansion progress (`0f` = mini player, `1f` = full player). */
    val progress = Animatable(0f)

    /** Zero-recomposition expansion lambda read strictly inside draw/layout/graphicsLayer phases. */
    val expansionFraction: () -> Float = { progress.value.coerceIn(0f, 1f) }

    /** True whenever either live finger expansion or spring flight is rendering the morph overlay. */
    val isMorphing: Boolean get() = flying || draggingFromMini

    /** Records the mini player's cover bounds as it moves. */
    fun Modifier.miniCover(cornerDp: Dp = 8.dp): Modifier = onGloballyPositioned {
        mini = it.boundsInRoot()
        miniArtCornerDp = cornerDp
    }

    /** Records the mini player's smoked glass bar bounds for bar-to-canvas continuous morphing. */
    fun Modifier.miniBar(): Modifier = onGloballyPositioned {
        miniBar = it.boundsInRoot()
    }

    /** Records the full player's cover bounds as it moves or drags. */
    fun Modifier.playerCover(cornerDp: Dp = 14.dp): Modifier = onGloballyPositioned {
        player = it.boundsInRoot()
        playerArtCornerDp = cornerDp
    }

    /**
     * #562: song whose full-screen canvas was up last — opening over a full-screen canvas fades instead of flying.
     */
    var canvasSong: String? = null

    fun fliesFor(songId: String?): Boolean = songId == null || songId != canvasSong

    /** Live finger tracking during an upward drag on the mini player (no snap-back on release). */
    suspend fun updateMiniDrag(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (!draggingFromMini && clamped > 0.015f) {
            draggingFromMini = true
        }
        if (draggingFromMini) {
            progress.snapTo(clamped)
        }
    }

    /** Cancels an uncommitted upward mini-player drag by springing cleanly back into the mini bar. */
    suspend fun cancelMiniDrag() {
        if (!draggingFromMini) return
        try {
            progress.animateTo(0f, NoctMotionPhysics.morphCloseSpring())
        } finally {
            draggingFromMini = false
        }
    }

    /** Opening the player on [songId]: morphs continuously from mini (or current live drag fraction) into full player. */
    suspend fun open(songId: String?) {
        if (fliesFor(songId)) {
            fly()
        } else {
            draggingFromMini = false
            progress.snapTo(1f)
        }
    }

    /** Springs the cover & smoked glass bar continuously from current [progress] (0f on tap, or finger fraction on drag) to 1f. */
    suspend fun fly() {
        if (mini == null) {
            draggingFromMini = false
            return
        }
        val fromDrag = draggingFromMini
        val to = withTimeoutOrNull(300) { snapshotFlow { player }.filterNotNull().first() }
        if (to == null || to.width <= 0f) {
            draggingFromMini = false
            return
        }
        flying = true
        draggingFromMini = false
        try {
            if (!fromDrag && progress.value > 0.95f) {
                progress.snapTo(0f)
            }
            progress.animateTo(1f, NoctMotionPhysics.morphOpenSpring())
        } finally {
            flying = false
        }
    }

    /** #223: flying back to the mini player, which keeps its own cover unseen until it lands. */
    var returning by mutableStateOf(false)
        private set

    fun returnsWith(flight: Boolean, back: Boolean, reduceMotion: Boolean): Boolean = flight && back && !reduceMotion

    fun canReturn(): Boolean = player != null && mini != null

    /** Springs the full-player cover continuously back into the mini player thumbnail slot. */
    suspend fun flyBack() {
        if (!canReturn()) return
        flying = true
        returning = true
        draggingFromMini = false
        try {
            if (progress.value < 0.05f) progress.snapTo(1f)
            progress.animateTo(0f, NoctMotionPhysics.morphCloseSpring())
        } finally {
            flying = false
            returning = false
        }
    }

    const val FLIGHT_MS = 380
}

/** #562: a song's canvas is up in the player: it has one, and it shows on the cover ([onCover]) or behind the player ([behind]). */
internal fun canvasUp(hasCanvas: Boolean, onCover: Float, behind: Float): Boolean = hasCanvas && (onCover > 0f || behind > 0f)

/**
 * Continuous 120fps Morph Overlay rendered over the app chrome strictly while [CoverFlight.isMorphing]:
 * 1. **Smoked Glass Bar → Obsidian Canvas Veil:** expands smoothly from [CoverFlight.miniBar] bounds
 *    to full screen while melting `#1E1E24 @ 0.94f` Smoked Glass into `#09090B` Obsidian Canvas.
 * 2. **Physical Artwork Flight:** expands continuously from [CoverFlight.mini] to [CoverFlight.player]
 *    in position, size, and corner radius via `layout` + `graphicsLayer` (0 recompositions).
 */
@Composable
fun CoverFlightLayer(thumbnail: String?) {
    if (!CoverFlight.isMorphing) return
    val from = CoverFlight.mini ?: return
    val barFrom = CoverFlight.miniBar
    val density = LocalDensity.current
    val smallCornerPx = with(density) { CoverFlight.miniArtCornerDp.toPx() }
    val bigCornerPx = with(density) { CoverFlight.playerArtCornerDp.toPx() }
    val barStartCornerPx = with(density) { 24.dp.toPx() }
    val gutterPx = with(density) { 22.dp.toPx() }

    Box(Modifier.fillMaxSize()) {
        // Layer 1: Smoked Glass Bar melting continuously into Pitch-Black Obsidian Canvas (Draw-phase only)
        if (barFrom != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val f = CoverFlight.expansionFraction()
                        if (f <= 0.004f) return@drawBehind
                        val fullRect = Rect(0f, 0f, size.width, size.height)
                        val rect = NoctMotionPhysics.interpolateRect(barFrom, fullRect, f)
                        val corner = lerp(barStartCornerPx, 0f, (f * 1.35f).coerceIn(0f, 1f))
                        val surfaceColor = lerpColor(
                            ObsidianColors.SurfaceLevel2.copy(alpha = 0.94f),
                            ObsidianColors.Canvas.copy(alpha = 1.0f),
                            (f * 1.25f).coerceIn(0f, 1f),
                        )
                        // Fade the morph veil out gently once the full NowPlayingScreen settles at f -> 1f
                        val veilAlpha = if (CoverFlight.draggingFromMini) {
                            (f * 1.45f).coerceIn(0f, 0.96f)
                        } else {
                            (kotlin.math.sin(f * Math.PI).toFloat() * 0.85f).coerceIn(0f, 0.88f)
                        }
                        if (veilAlpha > 0.005f) {
                            drawRoundRect(
                                color = surfaceColor.copy(alpha = surfaceColor.alpha * veilAlpha),
                                topLeft = Offset(rect.left, rect.top),
                                size = Size(rect.width.coerceAtLeast(1f), rect.height.coerceAtLeast(1f)),
                                cornerRadius = CornerRadius(corner, corner),
                            )
                            val rimAlpha = ((1f - f) * 0.22f * veilAlpha).coerceIn(0f, 0.24f)
                            if (rimAlpha > 0.005f) {
                                drawRoundRect(
                                    brush = Brush.verticalGradient(
                                        0.0f to Color.White.copy(alpha = rimAlpha),
                                        0.25f to Color.Transparent,
                                        startY = rect.top,
                                        endY = rect.bottom,
                                    ),
                                    topLeft = Offset(rect.left, rect.top),
                                    size = Size(rect.width.coerceAtLeast(1f), rect.height.coerceAtLeast(1f)),
                                    cornerRadius = CornerRadius(corner, corner),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.75.dp.toPx()),
                                )
                            }
                        }
                    },
            )
        }

        // Layer 2: Physically expanding album artwork (Layout + GraphicsLayer phase only, 0 recompositions)
        Box(
            Modifier
                .layout { m, c ->
                    val f = CoverFlight.expansionFraction()
                    val currentFrom = if (CoverFlight.returning) CoverFlight.mini ?: from else from
                    val knownTo = CoverFlight.player
                    val target = if (knownTo != null && knownTo.width > 0f) {
                        knownTo
                    } else {
                        // Deterministic gallery fallback while dragging up before NowPlaying mounts its first frame
                        val side = (c.maxWidth - gutterPx * 2f).coerceAtLeast(currentFrom.width)
                        val left = (c.maxWidth - side) * 0.5f
                        val top = c.maxHeight * 0.14f
                        Rect(left, top, left + side, top + side)
                    }
                    val rect = NoctMotionPhysics.interpolateRect(currentFrom, target, f)
                    val w = rect.width.roundToInt().coerceAtLeast(1)
                    val h = rect.height.roundToInt().coerceAtLeast(1)
                    val p = m.measure(Constraints.fixed(w, h))
                    layout(c.maxWidth, c.maxHeight) {
                        p.place(rect.left.roundToInt(), rect.top.roundToInt())
                    }
                }
                .graphicsLayer {
                    val f = CoverFlight.expansionFraction()
                    clip = true
                    shape = RoundedCornerShape(lerp(smallCornerPx, bigCornerPx, f))
                    shadowElevation = lerp(4.dp.toPx(), 24.dp.toPx(), f)
                },
        ) {
            // Mini thumbnail (already in memory cache) underneath hi-res cover so there is zero frame flash
            coil3.compose.AsyncImage(thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            coil3.compose.AsyncImage(hiRes(thumbnail, 1200), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}