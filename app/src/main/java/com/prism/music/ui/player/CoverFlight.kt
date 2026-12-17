package com.prism.music.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlin.math.roundToInt

/**
 * NOCT Continuous Mini Player <-> Full Player Morph Controller (120fps Phase Skipping).
 *
 * Key real-device guarantees:
 * 1. **Zero-frame-gap synchronous launch (`beginOpenMorph` / `beginCloseMorph`):**
 *    Called synchronously at the moment the user taps or releases a drag BEFORE `playerOpen` flips,
 *    so Frame 0 ALREADY has `isMorphing = true` and frozen resting origin coordinates (`frozenMini`,
 *    `frozenMiniBar`) before `MiniPlayer` starts sliding out or `NowPlayingScreen` mounts.
 * 2. **Origin coordinate protection:**
 *    While `isMorphing` is true, `miniCover()` and `miniBar()` stop overwriting resting coordinates,
 *    so upward pulls or `AnimatedVisibility` exit slides NEVER corrupt the morph start rect.
 * 3. **Seamless dynamic target tracking:**
 *    Starts springing immediately at 120fps using a deterministic gallery rect on Frame 0 and
 *    continuously locks onto the exact `CoverFlight.player` bounds the moment `NowPlayingScreen`
 *    measures on Frame 1 — zero 300ms wait, zero flicker, zero snap-back.
 */
object CoverFlight {
    /** Resting mini player cover thumbnail bounds in root window coordinates. */
    var mini: Rect? = null
    /** Resting mini player smoked-glass bar bounds in root window coordinates. */
    var miniBar: Rect? = null
    /** Frozen snapshots captured at morph start so exit/drag animations never corrupt origin bounds. */
    internal var frozenMini: Rect? = null
        private set
    internal var frozenMiniBar: Rect? = null
        private set
    internal var frozenPlayer: Rect? = null
        private set

    /** Mini player thumbnail corner radius (8dp card/slim, 22dp pill). */
    var miniArtCornerDp: Dp = 8.dp
    /** Full player gallery artwork bounds in root coordinates (null while closed). */
    var player by mutableStateOf<Rect?>(null)
    /** Full player artwork corner radius. */
    var playerArtCornerDp: Dp = 14.dp

    /** True while an open/close spring flight is active. */
    var flying by mutableStateOf(false)
        private set
    /** True while the user's finger is actively dragging upward from the mini player to expand. */
    var draggingFromMini by mutableStateOf(false)
        private set
    /** True while returning from full player back down into the mini player thumbnail. */
    var returning by mutableStateOf(false)
        private set

    /**
     * Frame-0 guard: set true synchronously in [beginOpenMorph] (on tap) or [beginCloseMorph]
     * until the coroutine launches and snaps [progress], guaranteeing Frame 0 draws at the exact
     * start fraction (`0f` on open tap, `1f` on close) with zero single-frame flash.
     */
    private var pendingStartFraction by mutableStateOf<Float?>(null)

    /** Continuous expansion progress (`0f` = mini player, `1f` = full player). */
    val progress = Animatable(0f)

    /** Live swipe-down dismiss progress (`0f` = resting full player, `1f` = dragged off screen). */
    var dismissFraction by mutableFloatStateOf(0f)

    /** True when the current open morph originated from an interactive upward drag on the mini player. */
    var openedFromDrag: Boolean = false
        private set

    /** Zero-recomposition expansion lambda read strictly inside draw/layout/graphicsLayer phases. */
    val expansionFraction: () -> Float = {
        (pendingStartFraction ?: progress.value).coerceIn(0f, 1f)
    }

    /** True whenever either live finger expansion or spring flight is rendering the morph overlay. */
    val isMorphing: Boolean get() = flying || draggingFromMini

    /** Records the mini player's cover bounds while at rest (frozen during active morph). */
    fun Modifier.miniCover(cornerDp: Dp = 8.dp): Modifier = onGloballyPositioned {
        val rect = it.boundsInRoot()
        if (rect.width > 1f && rect.height > 1f) {
            if (!isMorphing) {
                mini = rect
                miniArtCornerDp = cornerDp
            } else if (returning) {
                // While flying back, track live mini cover landing rect if it wasn't frozen yet
                if (frozenMini == null) frozenMini = rect
            }
        }
    }

    /** Records the mini player's smoked glass bar bounds while at rest (frozen during active morph). */
    fun Modifier.miniBar(): Modifier = onGloballyPositioned {
        val rect = it.boundsInRoot()
        if (rect.width > 1f && rect.height > 1f && !isMorphing) {
            miniBar = rect
        }
    }

    /** Records the full player's cover bounds as it lays out or drags. */
    fun Modifier.playerCover(cornerDp: Dp = 14.dp): Modifier = onGloballyPositioned {
        val rect = it.boundsInRoot()
        if (rect.width > 1f && rect.height > 1f) {
            player = rect
            playerArtCornerDp = cornerDp
        }
    }

    /**
     * #562: song whose full-screen canvas was up last — opening over a full-screen canvas fades instead of flying.
     */
    var canvasSong: String? = null

    fun fliesFor(songId: String?): Boolean = songId == null || songId != canvasSong

    /** Captures resting mini bounds right before an interactive upward finger drag begins. */
    fun beginMiniDrag() {
        if (!draggingFromMini) {
            frozenMini = mini
            frozenMiniBar = miniBar
            pendingStartFraction = null
        }
    }

    /** Live finger tracking during an upward drag on the mini player (no snap-back on release). */
    suspend fun updateMiniDrag(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (!draggingFromMini && clamped > 0.01f) {
            if (frozenMini == null) frozenMini = mini
            if (frozenMiniBar == null) frozenMiniBar = miniBar
            draggingFromMini = true
        }
        if (draggingFromMini) {
            pendingStartFraction = null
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
            frozenMini = null
            frozenMiniBar = null
            pendingStartFraction = null
        }
    }

    /**
     * Synchronously arms the open morph BEFORE `playerOpen = true` is committed.
     * Snapshots resting mini bounds and enters `flying = true` immediately so Frame 0 never flashes.
     */
    fun beginOpenMorph(songId: String?): Boolean {
        val origin = frozenMini ?: mini
        if (origin == null || origin.width <= 1f || !fliesFor(songId)) return false
        frozenMini = origin
        if (frozenMiniBar == null) frozenMiniBar = miniBar
        returning = false
        openedFromDrag = draggingFromMini
        if (!draggingFromMini) {
            pendingStartFraction = 0f
        }
        flying = true
        return true
    }

    /**
     * Synchronously arms the close morph BEFORE `playerOpen = false` is committed.
     * Snapshots the current full-player artwork rect and resting mini rect so Frame 0 never jumps.
     */
    fun beginCloseMorph(): Boolean {
        val origin = mini
        val currentPlayer = player
        if (origin == null || currentPlayer == null || currentPlayer.width <= 1f) return false
        frozenMini = origin
        frozenMiniBar = miniBar
        frozenPlayer = currentPlayer
        draggingFromMini = false
        pendingStartFraction = 1f
        returning = true
        flying = true
        return true
    }

    /** Opening the player on [songId]: morphs continuously from mini (or current live drag fraction) into full player. */
    suspend fun open(songId: String?) {
        if (fliesFor(songId)) {
            fly()
        } else {
            flying = false
            draggingFromMini = false
            returning = false
            pendingStartFraction = null
            frozenMini = null
            frozenMiniBar = null
            progress.snapTo(1f)
        }
    }

    /**
     * Springs the cover & smoked glass bar continuously from current [progress] (`0f` on tap,
     * or live finger fraction on drag) to `1f` immediately — no blocking wait for `player` bounds
     * because [CoverFlightLayer] seamlessly locks onto `player` as soon as Frame 1 lays out.
     */
    suspend fun fly() {
        val origin = frozenMini ?: mini
        if (origin == null || origin.width <= 1f) {
            flying = false
            draggingFromMini = false
            pendingStartFraction = null
            return
        }
        val fromDrag = draggingFromMini
        if (frozenMini == null) frozenMini = origin
        if (frozenMiniBar == null) frozenMiniBar = miniBar
        flying = true
        returning = false
        draggingFromMini = false
        try {
            if (!fromDrag) {
                progress.snapTo(0f)
            }
            pendingStartFraction = null
            progress.animateTo(1f, NoctMotionPhysics.morphOpenSpring())
        } finally {
            flying = false
            pendingStartFraction = null
            frozenMini = null
            frozenMiniBar = null
            frozenPlayer = null
        }
    }

    fun returnsWith(flight: Boolean, back: Boolean, reduceMotion: Boolean): Boolean = flight && back && !reduceMotion

    fun canReturn(): Boolean = (frozenPlayer ?: player) != null && (frozenMini ?: mini) != null

    /** Springs the full-player cover continuously back into the mini player thumbnail slot. */
    suspend fun flyBack() {
        if (!canReturn()) {
            flying = false
            returning = false
            pendingStartFraction = null
            return
        }
        if (frozenMini == null) frozenMini = mini
        if (frozenMiniBar == null) frozenMiniBar = miniBar
        if (frozenPlayer == null) frozenPlayer = player
        flying = true
        returning = true
        draggingFromMini = false
        try {
            progress.snapTo(1f)
            pendingStartFraction = null
            progress.animateTo(0f, NoctMotionPhysics.morphCloseSpring())
        } finally {
            flying = false
            returning = false
            pendingStartFraction = null
            frozenMini = null
            frozenMiniBar = null
            frozenPlayer = null
        }
    }

    /** Safely disarms any active or pending morph without wiping resting [mini] / [miniBar] coordinates. */
    fun clearMorph() {
        flying = false
        draggingFromMini = false
        returning = false
        openedFromDrag = false
        pendingStartFraction = null
        dismissFraction = 0f
        frozenMini = null
        frozenMiniBar = null
        frozenPlayer = null
    }

    /** Clears any morph state safely (used in unit tests or abrupt resets). */
    internal fun resetForTest() {
        mini = null
        miniBar = null
        clearMorph()
        player = null
    }

    const val FLIGHT_MS = 380
}

/** #562: a song's canvas is up in the player: it has one, and it shows on the cover ([onCover]) or behind the player ([behind]). */
internal fun canvasUp(hasCanvas: Boolean, onCover: Float, behind: Float): Boolean = hasCanvas && (onCover > 0f || behind > 0f)

/**
 * Continuous 120fps Morph Overlay rendered over the app chrome strictly while [CoverFlight.isMorphing]:
 * 1. **Smoked Glass Bar → Obsidian Canvas Veil:** expands smoothly from frozen [CoverFlight.miniBar] bounds
 *    to full screen while melting `#1E1E24 @ 0.96f` Smoked Glass into `#09090B` Obsidian Canvas.
 * 2. **Physical Artwork Flight:** expands continuously from frozen [CoverFlight.mini] to [CoverFlight.player]
 *    in position, size, and corner radius via `layout` + `graphicsLayer` (0 recompositions).
 */
@Composable
fun CoverFlightLayer(thumbnail: String?) {
    if (!CoverFlight.isMorphing) return
    val from = CoverFlight.frozenMini ?: CoverFlight.mini ?: return
    val barFrom = CoverFlight.frozenMiniBar ?: CoverFlight.miniBar
    val density = LocalDensity.current
    val smallCornerPx = with(density) { CoverFlight.miniArtCornerDp.toPx() }
    val bigCornerPx = with(density) { CoverFlight.playerArtCornerDp.toPx() }
    val barStartCornerPx = with(density) { 24.dp.toPx() }
    val gutterPx = with(density) { (PLAYER_GUTTER - NOCT_GALLERY_ART_EXTRA_DP).coerceAtLeast(10.dp).toPx() }

    Box(Modifier.fillMaxSize()) {
        // Layer 1: Smoked Glass Bar expanding veil — ONLY rendered while the user is actively dragging
        // upward from the mini bar BEFORE NowPlayingScreen has mounted. Once NowPlayingScreen is mounted
        // (during tap-open or flyBack close), NowPlayingScreen itself renders the rounded Z-axis sheet so
        // this veil NEVER blacks out controls or covers the recessed host corners.
        if (barFrom != null && CoverFlight.draggingFromMini) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val f = CoverFlight.expansionFraction()
                        if (f <= 0.002f) return@drawBehind
                        val fullRect = Rect(0f, 0f, size.width, size.height)
                        val rect = NoctMotionPhysics.interpolateRect(barFrom, fullRect, f)
                        val corner = lerp(barStartCornerPx, 24.dp.toPx(), f)
                        val surfaceColor = lerpColor(
                            ObsidianColors.SurfaceLevel2.copy(alpha = 0.96f),
                            ObsidianColors.Canvas.copy(alpha = 1.0f),
                            (f * 1.15f).coerceIn(0f, 1f),
                        )
                        val veilAlpha = (f * 1.65f).coerceIn(0f, 0.96f)
                        if (veilAlpha > 0.004f) {
                            drawRoundRect(
                                color = surfaceColor.copy(alpha = surfaceColor.alpha * veilAlpha),
                                topLeft = Offset(rect.left, rect.top),
                                size = Size(rect.width.coerceAtLeast(1f), rect.height.coerceAtLeast(1f)),
                                cornerRadius = CornerRadius(corner, corner),
                            )
                            val rimAlpha = ((1f - f) * 0.28f * veilAlpha).coerceIn(0f, 0.28f)
                            if (rimAlpha > 0.004f) {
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
                    val currentFrom = CoverFlight.frozenMini ?: from
                    val knownTo = if (CoverFlight.returning) {
                        CoverFlight.frozenPlayer ?: CoverFlight.player
                    } else {
                        CoverFlight.player
                    }
                    val target = if (knownTo != null && knownTo.width > 1f) {
                        knownTo
                    } else {
                        // Deterministic gallery fallback on Frame 0 before NowPlaying reports exact bounds on Frame 1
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
                    shadowElevation = lerp(4.dp.toPx(), 28.dp.toPx(), f)
                },
        ) {
            // Mini thumbnail (already in memory cache) underneath hi-res cover so there is zero frame flash
            coil3.compose.AsyncImage(thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            coil3.compose.AsyncImage(hiRes(thumbnail, 1200), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}