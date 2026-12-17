package com.prism.music.ui.theme.obsidian

import android.provider.Settings
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prism.music.ui.Routes
import kotlin.math.roundToInt

/**
 * NOCT Signature Motion Physics — "Weighted Silk & Optical Focus".
 *
 * Design laws:
 * 1. Strictly zero bouncy/overshoot springs (`dampingRatio >= 0.84f` everywhere).
 * 2. Core deceleration curve [NoctSilkEasing] responds immediately and settles like a manual cinema focus ring.
 * 3. Every continuous transform (`scale`, `translationX/Y`, `alpha`, `shape`/`clip`, depth scrims)
 *    executes strictly inside `Modifier.graphicsLayer` or `Modifier.drawWithCache` (0 recompositions, 120fps).
 */
@Immutable
object NoctMotion {
    // ── Core Curves & Springs (Zero Overshoot) ────────────────────────────────
    /** Weighted cinema focus-ring easing: immediate response, long silky settle. */
    val NoctSilkEasing: Easing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

    /** Fast exit curve for clearing old tabs cleanly into the #09090B canvas. */
    val NoctTabExitEasing: Easing = FastOutLinearInEasing

    /** Core critically-weighted spring (no overshoot). */
    const val WEIGHTED_SPRING_DAMPING: Float = 0.90f
    const val WEIGHTED_SPRING_STIFFNESS: Float = 340f

    /** Floating Dock active pill glide spring (smooth horizontal glide, no bounce). */
    const val PILL_GLIDE_DAMPING: Float = 0.84f
    const val PILL_GLIDE_STIFFNESS: Float = 420f

    /** Mini Player <-> Full Player Z-axis modal lift spring (~380ms weighted settle). */
    const val PLAYER_MODAL_DAMPING: Float = 0.88f
    const val PLAYER_MODAL_STIFFNESS: Float = 300f

    fun <T> weightedSpring(): SpringSpec<T> = spring(
        dampingRatio = WEIGHTED_SPRING_DAMPING,
        stiffness = WEIGHTED_SPRING_STIFFNESS,
    )

    fun pillGlideSpring(): SpringSpec<Float> = spring(
        dampingRatio = PILL_GLIDE_DAMPING,
        stiffness = PILL_GLIDE_STIFFNESS,
    )

    fun playerModalSpring(): SpringSpec<Float> = spring(
        dampingRatio = PLAYER_MODAL_DAMPING,
        stiffness = PLAYER_MODAL_STIFFNESS,
    )

    // ── 1. Bottom Tab Sequential Obsidian Fade-Through (240ms) ────────────────
    const val TAB_EXIT_MS: Int = 80
    const val TAB_ENTER_DELAY_MS: Int = 80
    const val TAB_ENTER_MS: Int = 160
    const val TAB_TOTAL_MS: Int = TAB_ENTER_DELAY_MS + TAB_ENTER_MS // 240ms
    const val TAB_EXIT_SCALE: Float = 0.985f
    const val TAB_ENTER_SCALE: Float = 0.985f
    val TAB_ENTER_TRANSLATION_Y_DP: Dp = 8.dp

    // ── 2. Hierarchy 3D Depth Parallax Push / Pop (340ms / 260ms) ─────────────
    const val PUSH_MS: Int = 340
    const val PUSH_ALPHA_MS: Int = 110
    const val POP_MS: Int = 260
    const val POP_EXIT_ALPHA_MS: Int = 170
    const val PUSH_ENTER_OFFSET_FRACTION: Float = 0.28f
    const val PUSH_EXIT_OFFSET_FRACTION: Float = 0.08f
    const val PUSH_RETREAT_SCALE: Float = 0.955f
    const val PUSH_RETREAT_SCRIM_ALPHA: Float = 0.50f
    val PUSH_EDGE_SHADOW_WIDTH_DP: Dp = 18.dp

    // ── 3. Mini Player <-> Full Player Z-Axis Modal & Mode Switch ─────────────
    const val PLAYER_MODAL_MS: Int = 380
    const val PLAYER_HOST_MIN_SCALE: Float = 0.93f
    val PLAYER_HOST_CORNER_DP: Dp = 24.dp
    const val PLAYER_HOST_SCRIM_ALPHA: Float = 0.40f
    const val PLAYER_CONTROLS_STAGGER_MS: Int = 60
    const val PLAYER_CONTROLS_DURATION_MS: Int = 320
    val PLAYER_CONTROLS_RISE_DP: Dp = 12.dp
    const val PLAYER_MODE_MS: Int = 280
    val PLAYER_MODE_RISE_DP: Dp = 10.dp

    // ── 4. Artist Hero Optical Focus Reveal ───────────────────────────────────
    const val HERO_PHOTO_MS: Int = 420
    const val HERO_PHOTO_START_SCALE: Float = 1.05f
    const val HERO_TITLE_STAGGER_MS: Int = 80
    const val HERO_TITLE_MS: Int = 380
    val HERO_TITLE_RISE_DP: Dp = 12.dp

    // ── 5. Reduced Motion / OS Accessibility Fallback ─────────────────────────
    const val REDUCED_FADE_MS: Int = 90

    /**
     * Resolves whether NOCT should run in Reduced Motion mode (ultra-short fade only,
     * zero translation/scale). Honors app accessibility, the consolidated "움직임 줄이기"
     * screen transition toggle, and Android OS `ANIMATOR_DURATION_SCALE == 0`.
     */
    fun isMotionReduced(
        reduceMotionSetting: Boolean,
        screenTransitionsEnabled: Boolean,
        animatorDurationScale: Float = 1f,
    ): Boolean = reduceMotionSetting || !screenTransitionsEnabled || animatorDurationScale <= 0f

    // ── Route Classification (Bottom Tabs vs Hierarchical Push/Pop) ───────────
    val DEFAULT_BOTTOM_TAB_ROUTES: Set<String> = setOf(
        Routes.HOME,
        Routes.EXPLORE,
        Routes.REPLAY,
        Routes.LIBRARY,
        Routes.SEARCH,
    )

    fun normalizeRoute(route: String?): String =
        route?.substringBefore('?')?.trim().orEmpty()

    /**
     * Returns `true` when navigating strictly between peer bottom-navigation tabs
     * (e.g. Home ↔ Explore ↔ Replay ↔ Library ↔ Search) so NOCT runs the
     * 240ms Sequential Obsidian Fade-Through. Navigating to any hierarchical route
     * (Settings, Settings sub-pages, Artist, Album, Playlist, Browse, etc.) returns `false`
     * so NOCT runs the 3D Depth Parallax Push / Pop.
     */
    fun isBottomTabTransition(
        initialRoute: String?,
        targetRoute: String?,
        activeTabRoutes: Set<String> = DEFAULT_BOTTOM_TAB_ROUTES,
    ): Boolean {
        val from = normalizeRoute(initialRoute)
        val to = normalizeRoute(targetRoute)
        if (from.isEmpty() || to.isEmpty()) return false
        return from in activeTabRoutes && to in activeTabRoutes
    }

    // ── Transition Specs: 1. Bottom Tab Sequential Obsidian Fade-Through ──────
    fun tabEnterTransition(reducedMotion: Boolean, enterTranslationYPx: Int): EnterTransition =
        if (reducedMotion) {
            fadeIn(tween(REDUCED_FADE_MS))
        } else {
            fadeIn(tween(TAB_ENTER_MS, delayMillis = TAB_ENTER_DELAY_MS, easing = NoctSilkEasing)) +
                slideInVertically(tween(TAB_ENTER_MS, delayMillis = TAB_ENTER_DELAY_MS, easing = NoctSilkEasing)) { enterTranslationYPx }
        }

    fun tabExitTransition(reducedMotion: Boolean): ExitTransition =
        if (reducedMotion) {
            fadeOut(tween(REDUCED_FADE_MS))
        } else {
            fadeOut(tween(TAB_EXIT_MS, easing = NoctTabExitEasing)) +
                scaleOut(tween(TAB_EXIT_MS, easing = NoctTabExitEasing), targetScale = TAB_EXIT_SCALE)
        }

    // ── Transition Specs: 2. 3D Depth Parallax Push / Pop ─────────────────────
    fun pushEnterTransition(reducedMotion: Boolean, rtl: Boolean): EnterTransition {
        if (reducedMotion) return fadeIn(tween(REDUCED_FADE_MS))
        val side = if (rtl) -1 else 1
        // Pure opaque full-width horizontal push: keeps #09090B canvas 100% opaque on Frame 0 (zero text bleed-through).
        return slideInHorizontally(tween(PUSH_MS, easing = NoctSilkEasing)) { width ->
            width * side
        }
    }

    fun pushExitTransition(reducedMotion: Boolean, rtl: Boolean): ExitTransition {
        if (reducedMotion) return fadeOut(tween(REDUCED_FADE_MS))
        val side = if (rtl) -1 else 1
        return slideOutHorizontally(tween(PUSH_MS, easing = NoctSilkEasing)) { width ->
            -(width * PUSH_EXIT_OFFSET_FRACTION).roundToInt() * side
        } + scaleOut(tween(PUSH_MS, easing = NoctSilkEasing), targetScale = PUSH_RETREAT_SCALE)
    }

    fun popEnterTransition(reducedMotion: Boolean, rtl: Boolean, predictiveBack: Boolean = false): EnterTransition {
        if (reducedMotion) return fadeIn(tween(REDUCED_FADE_MS))
        val side = if (rtl) -1 else 1
        val easing = if (predictiveBack) androidx.compose.animation.core.LinearEasing else NoctSilkEasing
        return slideInHorizontally(tween(POP_MS, easing = easing)) { width ->
            -(width * PUSH_EXIT_OFFSET_FRACTION).roundToInt() * side
        } + scaleIn(tween(POP_MS, easing = easing), initialScale = PUSH_RETREAT_SCALE)
    }

    fun popExitTransition(reducedMotion: Boolean, rtl: Boolean, predictiveBack: Boolean = false): ExitTransition {
        if (reducedMotion) return fadeOut(tween(REDUCED_FADE_MS))
        val side = if (rtl) -1 else 1
        val easing = if (predictiveBack) androidx.compose.animation.core.LinearEasing else NoctSilkEasing
        // Pure opaque horizontal slide off-screen (zero semi-transparent ghosting over underlying screen).
        return slideOutHorizontally(tween(POP_MS, easing = easing)) { width ->
            width * side
        }
    }

    /**
     * Maps `collapse` (`0f` = cover expanded, `1f` = lyrics/queue/stats open) to panel reveal (`0f..1f`).
     * Keeps the panel invisible (`0f`) while the cover clears center, then glides cleanly `0f -> 1f`
     * with zero abrupt cut when unmounted at `collapse <= 0.34f`.
     */
    fun playerPanelReveal(collapseProgress: Float): Float =
        ((collapseProgress.coerceIn(0f, 1f) - 0.35f) / 0.65f).coerceIn(0f, 1f)
}

/**
 * Observes Android's global `ANIMATOR_DURATION_SCALE` setting (refreshed on Lifecycle.Event.ON_RESUME)
 * so NOCT automatically degrades to zero-translation clean fades when OS animations are disabled.
 */
@Composable
fun rememberOsAnimatorDurationScale(): Float {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    fun readScale(): Float = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)

    var scale by remember(context) { mutableFloatStateOf(readScale()) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scale = readScale()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return scale
}

/** Classifies the active NavHost transition for depth-scrim and edge-shadow choreography. */
enum class NoctNavTransitionKind {
    TAB,
    PUSH,
    POP,
}

/**
 * Synchronous, non-Snapshot per-entry registry storing each `NavBackStackEntry`'s active
 * [NoctNavTransitionKind] without mutating Compose `MutableState` inside `NavHost` transition lambdas.
 *
 * Guarantees Frame-0 accuracy for both exiting and entering destinations with zero extra recompositions
 * and zero 1-frame scrim/shadow swaps across rapid Push, Pop, and Tab switches.
 */
class NoctNavTransitionRegistry {
    private val kinds = HashMap<String, NoctNavTransitionKind>()

    fun record(initialEntryId: String, targetEntryId: String, kind: NoctNavTransitionKind) {
        kinds[initialEntryId] = kind
        kinds[targetEntryId] = kind
    }

    fun kindOf(entryId: String): NoctNavTransitionKind =
        kinds[entryId] ?: NoctNavTransitionKind.TAB

    fun forget(entryId: String) {
        kinds.remove(entryId)
    }
}

/**
 * Wraps every `NavHost` destination so hierarchical pushes guarantee:
 * 1. A 100% opaque theme background floor (zero underlying text bleed-through).
 * 2. A `#000000 @ 0.50f` retreating depth scrim over the recessed underlying screen during Push (`0 -> 0.50f`) and Pop (`0.50f -> 0`).
 * 3. A subtle exterior start-edge drop shadow cast onto the retreating screen during horizontal Push/Pop transit.
 *
 * All dynamic alphas and brushes are evaluated/cached strictly in Draw phase (`drawWithCache`).
 */
@Composable
fun AnimatedContentScope.NoctNavDestinationFrame(
    entryId: String,
    registry: NoctNavTransitionRegistry,
    rtl: Boolean,
    reducedMotion: Boolean,
    content: @Composable () -> Unit,
) {
    DisposableEffect(entryId, registry) {
        onDispose { registry.forget(entryId) }
    }
    val floorColor = androidx.compose.material3.MaterialTheme.colorScheme.background

    val depthScrimAlphaState = transition.animateFloat(
        transitionSpec = {
            val kind = registry.kindOf(entryId)
            when {
                reducedMotion || kind == NoctNavTransitionKind.TAB -> tween(0)
                kind == NoctNavTransitionKind.PUSH -> tween(NoctMotion.PUSH_MS, easing = NoctMotion.NoctSilkEasing)
                else -> tween(NoctMotion.POP_MS, easing = NoctMotion.NoctSilkEasing)
            }
        },
        label = "noctDepthScrim",
    ) { state ->
        val kind = registry.kindOf(entryId)
        when {
            reducedMotion || kind == NoctNavTransitionKind.TAB -> 0f
            state == EnterExitState.PostExit && kind == NoctNavTransitionKind.PUSH -> NoctMotion.PUSH_RETREAT_SCRIM_ALPHA
            state == EnterExitState.PreEnter && kind == NoctNavTransitionKind.POP -> NoctMotion.PUSH_RETREAT_SCRIM_ALPHA
            else -> 0f
        }
    }

    val edgeShadowAlphaState = transition.animateFloat(
        transitionSpec = {
            val kind = registry.kindOf(entryId)
            when {
                reducedMotion || kind == NoctNavTransitionKind.TAB -> tween(0)
                // Keep exterior shadow crisp while sliding in, fading cleanly right as it docks at x = 0.
                kind == NoctNavTransitionKind.PUSH -> tween(NoctMotion.PUSH_MS, easing = FastOutLinearInEasing)
                // Appear immediately as the foreground page lifts and slides off on Pop.
                else -> tween(NoctMotion.POP_MS, easing = NoctMotion.NoctSilkEasing)
            }
        },
        label = "noctEdgeShadow",
    ) { state ->
        val kind = registry.kindOf(entryId)
        when {
            reducedMotion || kind == NoctNavTransitionKind.TAB -> 0f
            state == EnterExitState.PreEnter && kind == NoctNavTransitionKind.PUSH -> 1f
            state == EnterExitState.PostExit && kind == NoctNavTransitionKind.POP -> 1f
            else -> 0f
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(floorColor)
            .drawWithCache {
                val shadowW = NoctMotion.PUSH_EDGE_SHADOW_WIDTH_DP.toPx()
                // Exterior drop shadow cast outside the foreground page's leading edge onto the retreating screen.
                val leadingShadowBrush = if (rtl) {
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.45f),
                        1f to Color.Transparent,
                        startX = size.width,
                        endX = size.width + shadowW,
                    )
                } else {
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.45f),
                        startX = -shadowW,
                        endX = 0f,
                    )
                }
                val hairlineColor = Color.White.copy(alpha = 0.06f)
                val hairlineWidth = 0.75.dp.toPx()
                onDrawWithContent {
                    drawContent()
                    val scrim = depthScrimAlphaState.value
                    if (scrim > 0.002f) {
                        drawRect(Color.Black.copy(alpha = scrim.coerceIn(0f, NoctMotion.PUSH_RETREAT_SCRIM_ALPHA)))
                    }
                    val edgeA = edgeShadowAlphaState.value
                    if (edgeA > 0.002f && scrim <= 0.002f) {
                        val edgeX = if (rtl) size.width else -shadowW
                        drawRect(
                            brush = leadingShadowBrush,
                            topLeft = Offset(edgeX, 0f),
                            size = Size(shadowW, size.height),
                            alpha = edgeA,
                        )
                        val lineX = if (rtl) size.width - hairlineWidth else 0f
                        drawRect(
                            color = hairlineColor,
                            topLeft = Offset(lineX, 0f),
                            size = Size(hairlineWidth, size.height),
                            alpha = edgeA,
                        )
                    }
                }
            },
    ) {
        content()
    }
}

/**
 * Dynamic top-rounded clip shape driven by a deferred [fraction] lambda (0f = sharp screen edges,
 * 1f = [maxTopCornerDp] rounded top corners) for Z-axis recessed host and lifting modal sheets.
 */
@Immutable
internal class DynamicTopRoundedShape(
    private val maxTopCornerDp: Dp,
    private val fraction: () -> Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val f = fraction().coerceIn(0f, 1f)
        if (f <= 0.002f) return Outline.Rectangle(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
        val radiusPx = with(density) { maxTopCornerDp.toPx() } * f
        val topCorner = CornerRadius(radiusPx, radiusPx)
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                topLeftCornerRadius = topCorner,
                topRightCornerRadius = topCorner,
                bottomRightCornerRadius = CornerRadius.Zero,
                bottomLeftCornerRadius = CornerRadius.Zero,
            ),
        )
    }
}

/** Creates a dynamic rounded-corner [Shape] interpolating between [startCorner] and [endCorner] in Draw phase. */
@Immutable
internal class DynamicRoundedCornerShape(
    private val startCorner: Dp,
    private val endCorner: Dp,
    private val fraction: () -> Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val f = fraction().coerceIn(0f, 1f)
        val radiusPx = with(density) { lerp(startCorner.toPx(), endCorner.toPx(), f) }
        if (radiusPx <= 0.5f) return Outline.Rectangle(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
        val corner = CornerRadius(radiusPx, radiusPx)
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                topLeftCornerRadius = corner,
                topRightCornerRadius = corner,
                bottomRightCornerRadius = corner,
                bottomLeftCornerRadius = corner,
            ),
        )
    }
}

/**
 * Applies the NOCT Z-axis Cinematic Lift backdrop physics to the main app host container behind the Full Player:
 * - Scales down `1.00f -> 0.93f`
 * - Rounds top corners `0.dp -> 24.dp`
 * - Dims with `#000000 @ 0.40f` scrim
 *
 * Strictly evaluated inside `graphicsLayer` and `drawWithCache` (zero recompositions during drag or spring settle).
 */
@Composable
fun Modifier.noctPlayerHostBackdrop(
    expansionFraction: () -> Float,
    reducedMotion: Boolean,
): Modifier {
    val dynamicShape = remember(expansionFraction) {
        DynamicTopRoundedShape(NoctMotion.PLAYER_HOST_CORNER_DP, expansionFraction)
    }
    return this
        .graphicsLayer {
            val f = if (reducedMotion) 0f else expansionFraction().coerceIn(0f, 1f)
            val s = lerp(1f, NoctMotion.PLAYER_HOST_MIN_SCALE, f)
            scaleX = s
            scaleY = s
            transformOrigin = TransformOrigin(0.5f, 0.5f)
            shape = dynamicShape
            clip = f > 0.002f
        }
        .drawWithCache {
            onDrawWithContent {
                drawContent()
                val f = if (reducedMotion) 0f else expansionFraction().coerceIn(0f, 1f)
                if (f > 0.002f) {
                    drawRect(Color.Black.copy(alpha = NoctMotion.PLAYER_HOST_SCRIM_ALPHA * f))
                }
            }
        }
}
