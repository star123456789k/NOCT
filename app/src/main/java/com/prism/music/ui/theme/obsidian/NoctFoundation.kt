package com.prism.music.ui.theme.obsidian

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.data.prefs.PerformancePart
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalHazeState
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.rememberHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * NOCT v3.0 Plan 1/4 §2.1 — Global Z-Axis Elevation Opacity 3-Tier Single Source of Truth.
 *
 * Eliminates per-screen hardcoded overlay alphas and text bleed-through across video overlays,
 * symmetric smoked decks / bottom sheets, and text-over dropdown popovers.
 */
object NoctOverlayTokens {
    // ── Z1: Video integrated overlay bar (MV ⤢ PiP ⛶) ───────────────────────────────────────────
    val Z1BaseColor: Color = Color(0xFF09090B)
    const val Z1BackgroundAlpha: Float = 0.64f
    val Z1Background: Color = Z1BaseColor.copy(alpha = Z1BackgroundAlpha)
    val Z1BlurRadius: Dp = 18.dp
    val Z1TopCatchlightWidth: Dp = 0.5.dp
    const val Z1TopCatchlightAlpha: Float = 0.18f
    val Z1TopCatchlightColor: Color = Color.White.copy(alpha = Z1TopCatchlightAlpha)
    val Z1CornerRadius: Dp = 6.dp
    const val Z1AutoHideDelayMs: Long = 3_000L

    // ── Z2: Symmetric top/bottom smoked decks & bottom sheets ───────────────────────────────────
    val Z2DeckBaseColor: Color = Color(0xFF09090B)
    const val Z2DeckAlpha: Float = 0.94f
    val Z2DeckBackground: Color = Z2DeckBaseColor.copy(alpha = Z2DeckAlpha)

    val Z2SheetBaseColor: Color = Color(0xFF101014)
    const val Z2SheetAlpha: Float = 0.98f
    val Z2SheetBackground: Color = Z2SheetBaseColor.copy(alpha = Z2SheetAlpha)

    /** Exact shared symmetric boundary hairline (`0.5.dp`, `white @ 0.06f`) for top & bottom decks. */
    val Z2HairlineWidth: Dp = 0.5.dp
    const val Z2HairlineAlpha: Float = 0.06f
    val Z2HairlineColor: Color = Color.White.copy(alpha = Z2HairlineAlpha)

    /** Smoked vertical deck brush anchored strictly within `#09090B @ 94%` ~ `#101014 @ 98%`. */
    fun z2BottomDeckBrush(dark: Boolean, lightSurface: Color = Color(0xFFF6F8FC)): Brush =
        if (dark) {
            Brush.verticalGradient(
                colors = listOf(
                    Z2DeckBackground,
                    Z2SheetBackground,
                ),
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    lightSurface.copy(alpha = 0.96f),
                    lightSurface.copy(alpha = 0.99f),
                ),
            )
        }

    // ── Z3: Text-over dropdowns & popovers (Library …, Lyrics popover, Artist …) ────────────────
    val Z3BaseColor: Color = Color(0xFF16161C)
    const val Z3BackgroundAlpha: Float = 0.98f
    val Z3Background: Color = Z3BaseColor.copy(alpha = Z3BackgroundAlpha)
    const val Z3ShadowAlpha: Float = 0.72f
    val Z3ShadowColor: Color = Color.Black.copy(alpha = Z3ShadowAlpha)
    val Z3ShadowBlurRadius: Dp = 24.dp
    val Z3TopCatchlightWidth: Dp = 0.75.dp
    const val Z3TopCatchlightAlpha: Float = 0.16f
    val Z3TopCatchlightColor: Color = Color.White.copy(alpha = Z3TopCatchlightAlpha)
    val Z3BorderColor: Color = Color.White.copy(alpha = 0.08f)
    val Z3CornerRadius: Dp = 6.dp
}

/**
 * NOCT v3.0 Plan 1/4 §2.2 — Intangible Affordance 3-Rule Tokens for frameless bare actions.
 *
 * Keeps [StaticMetaInk] (`#767682`, Regular) visually distinct from clickable [BareActionInk]
 * (`#D8D8E2`, Medium) while leaving [ObsidianColors.TextSecondary] (`#868692`) intact for
 * existing WCAG AA body/secondary copy.
 */
object NoctBareActionTokens {
    // Rule 1: Luminance & Weight separation
    val StaticMetaInk: Color = ObsidianColors.BareActionStaticMeta // #767682
    val StaticMetaWeight: FontWeight = FontWeight.Normal
    val BareActionInk: Color = ObsidianColors.BareActionInk        // #D8D8E2
    val BareActionWeight: FontWeight = FontWeight.Medium
    val BareActionIconSize: Dp = 16.dp

    // Rule 2: Ghost Surface on Press
    const val GhostIdleAlpha: Float = 0f
    const val GhostPressedAlpha: Float = 0.08f
    val GhostSurfaceCornerRadius: Dp = 4.dp
    const val GhostEnterDurationMs: Int = 80
    const val GhostExitDurationMs: Int = 220
    const val GhostPressScale: Float = 0.96f

    // Rule 3: Visual spacing vs physical hitbox separation
    val VisualSpacing: Dp = 16.dp
    val MinTouchHeight: Dp = 48.dp
    val MinIconTouchSize: Dp = 48.dp
}

/**
 * NOCT v3.0 Plan 1/4 §2.3 — Continuous-Elevation Smoked Top Header constants and pure math.
 */
object NoctContinuousHeaderTokens {
    /** Hero / scroll boundary transition band (`0.dp -> 48.dp` maps continuously `0f -> 1f`). */
    val TransitionRange: Dp = 48.dp

    /** Top dark scrim at `scrollProgress == 0f` (`#09090B @ 0.50f -> 0.00f`). */
    val TopScrimColor: Color = Color(0xFF09090B)
    const val TopScrimMaxAlpha: Float = 0.50f

    /** Standard pinned header content height below status bar insets. */
    val BarHeight: Dp = 60.dp

    /** Pure-white tint for frameless top header bare icons (`←, ✓, ↑, …`). */
    val PureWhiteIconTint: Color = Color(0xFFFFFFFF)

    /**
     * Pure continuous interpolation across a [transitionRangePx] band starting at [boundaryOffsetPx].
     * Never uses abrupt binary `if (scrolled)` jumps.
     */
    fun computeScrollProgress(
        firstVisibleItemIndex: Int,
        firstVisibleItemScrollOffset: Int,
        transitionRangePx: Float,
        boundaryOffsetPx: Float = 0f,
    ): Float {
        if (firstVisibleItemIndex > 0) return 1f
        return computeScrollProgressFromOffset(
            scrollOffsetPx = firstVisibleItemScrollOffset.toFloat(),
            transitionRangePx = transitionRangePx,
            boundaryOffsetPx = boundaryOffsetPx,
        )
    }

    /** Continuous `0f..1f` interpolation from raw scroll pixel offset. */
    fun computeScrollProgressFromOffset(
        scrollOffsetPx: Float,
        transitionRangePx: Float,
        boundaryOffsetPx: Float = 0f,
    ): Float {
        val range = transitionRangePx.coerceAtLeast(1f)
        return ((scrollOffsetPx - boundaryOffsetPx) / range).coerceIn(0f, 1f)
    }

    /** Header smoked Z2 fill alpha: `0.00f -> 0.94f`. */
    fun headerBackgroundAlpha(scrollProgress: Float): Float =
        scrollProgress.coerceIn(0f, 1f) * NoctOverlayTokens.Z2DeckAlpha

    /** Header bottom hairline alpha: `0.00f -> 0.06f` (symmetric with fixed bottom deck). */
    fun headerHairlineAlpha(scrollProgress: Float): Float =
        scrollProgress.coerceIn(0f, 1f) * NoctOverlayTokens.Z2HairlineAlpha

    /** Top dark scrim alpha: `0.50f` at `0.dp` fading smoothly to `0.00f` as Z2 deck solidifies. */
    fun headerTopScrimAlpha(scrollProgress: Float): Float =
        (1f - scrollProgress.coerceIn(0f, 1f)) * TopScrimMaxAlpha
}

/**
 * Z1 surface modifier for integrated video overlay bars (`#09090B @ 64%` + blur + `0.5.dp` top catchlight).
 */
@Composable
fun Modifier.noctZ1VideoOverlaySurface(
    shape: Shape = RoundedCornerShape(NoctOverlayTokens.Z1CornerRadius),
    hazeState: HazeState? = LocalHazeState.current,
): Modifier {
    val settings = LocalAppSettings.current
    val allowLiveBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        hazeState != null &&
        !settings.performanceMode &&
        !settings.performancePauses(PerformancePart.GLASS)

    val base = if (allowLiveBlur && hazeState != null) {
        val blurStyle = remember {
            HazeBlurStyle {
                blurRadius(NoctOverlayTokens.Z1BlurRadius)
                noiseFactor(0f)
                colorEffects(listOf(HazeColorEffect.tint(NoctOverlayTokens.Z1Background)))
            }
        }
        this
            .clip(shape)
            .hazeBlur(
                input = HazeInput.Backdrop(hazeState),
                style = blurStyle,
                performanceMode = HazePerformanceMode.Performance,
            )
    } else {
        this
            .clip(shape)
            .background(NoctOverlayTokens.Z1Background, shape)
    }

    return base.drawWithContent {
        drawContent()
        val strokePx = NoctOverlayTokens.Z1TopCatchlightWidth.toPx()
        drawLine(
            color = NoctOverlayTokens.Z1TopCatchlightColor,
            start = Offset(0f, strokePx * 0.5f),
            end = Offset(size.width, strokePx * 0.5f),
            strokeWidth = strokePx,
        )
    }
}

/**
 * Z3 surface modifier for text-over popovers & dropdowns:
 * `#16161C @ 98%`, pure-black drop shadow (`#000000 @ 0.72f`, `24.dp` blur), and `0.75.dp` top catchlight.
 */
@Composable
fun Modifier.noctZ3PopoverSurface(
    shape: Shape = RoundedCornerShape(NoctOverlayTokens.Z3CornerRadius),
    dark: Boolean = LocalIsDark.current,
): Modifier {
    val fill = if (dark) NoctOverlayTokens.Z3Background else Color(0xFFF6F8FC).copy(alpha = 0.98f)
    return this
        .obsidianDropShadow(
            shape = shape,
            blurRadius = NoctOverlayTokens.Z3ShadowBlurRadius,
            offsetY = 8.dp,
            color = if (dark) NoctOverlayTokens.Z3ShadowColor else Color.Black.copy(alpha = 0.22f),
        )
        .clip(shape)
        .background(fill, shape)
        .drawWithContent {
            drawContent()
            if (dark) {
                val strokePx = NoctOverlayTokens.Z3TopCatchlightWidth.toPx()
                drawLine(
                    color = NoctOverlayTokens.Z3TopCatchlightColor,
                    start = Offset(0f, strokePx * 0.5f),
                    end = Offset(size.width, strokePx * 0.5f),
                    strokeWidth = strokePx,
                )
            }
        }
}

/**
 * Plan 1/4 §2.2 Rule 2 — Ghost Surface on Press modifier.
 *
 * - Idle: `0%` completely transparent background.
 * - Pressed: `4.dp` smoked square (`white @ 0.08f`, enter `80ms` / exit `220ms`) + `0.96f` elastic scale
 *   + micro haptic feedback on press down.
 */
fun Modifier.noctGhostAffordance(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    hapticOnPress: Boolean = true,
    cornerRadius: Dp = NoctBareActionTokens.GhostSurfaceCornerRadius,
): Modifier = composed {
    val ui = LocalUi.current
    val settings = LocalAppSettings.current
    val reducedMotion = ui.reduceMotion || settings.reduceMotion
    val haptics = rememberHaptics()
    val pressed by interactionSource.collectIsPressedAsState()

    if (hapticOnPress && enabled) {
        LaunchedEffect(pressed) {
            if (pressed) haptics.tick()
        }
    }

    val surfaceAlphaState = animateFloatAsState(
        targetValue = if (pressed && enabled) NoctBareActionTokens.GhostPressedAlpha else NoctBareActionTokens.GhostIdleAlpha,
        animationSpec = when {
            reducedMotion -> snap()
            pressed -> tween(durationMillis = NoctBareActionTokens.GhostEnterDurationMs)
            else -> tween(durationMillis = NoctBareActionTokens.GhostExitDurationMs)
        },
        label = "noctGhostSurfaceAlpha",
    )

    val scaleState = animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) NoctBareActionTokens.GhostPressScale else 1f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )
        },
        label = "noctGhostScale",
    )

    this
        .graphicsLayer {
            val s = scaleState.value
            scaleX = s
            scaleY = s
        }
        .drawBehind {
            val alpha = surfaceAlphaState.value
            if (alpha > 0.001f) {
                val r = cornerRadius.toPx()
                drawRoundRect(
                    color = Color.White.copy(alpha = alpha),
                    cornerRadius = CornerRadius(r, r),
                )
            }
        }
}

/**
 * Plan 1/4 §2.2 Rule 1 — Static descriptive / meta text (`#767682`, Regular) paired beside bare actions.
 */
@Composable
fun NoctStaticMetaText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    maxLines: Int = 1,
) {
    val color = if (LocalIsDark.current) {
        NoctBareActionTokens.StaticMetaInk
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = text,
        modifier = modifier,
        style = style.copy(fontWeight = NoctBareActionTokens.StaticMetaWeight),
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Plan 1/4 §2.2 — Box-free Intangible Affordance Bare Action (`저장`, `지우기`, `✦ AI 요약`, `+ 팔로우`, `한국 ⌄`).
 *
 * Enforces all 3 rules simultaneously:
 * 1. `#D8D8E2` (`Medium`) + `16.dp` crisp line icon (leading and/or trailing `⌄`/`›`).
 * 2. Idle `0%` transparent; press reveals `4.dp` `white @ 0.08f` ghost surface (`80ms`/`220ms`)
 *    + `0.96f` elastic scale + micro haptic.
 * 3. Guarantees `>= 48.dp` physical vertical touch hitbox while visual spacing stays `16.dp`.
 */
@Composable
fun NoctBareAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    enabled: Boolean = true,
    ink: Color = if (LocalIsDark.current) NoctBareActionTokens.BareActionInk else MaterialTheme.colorScheme.onSurface,
    contentDescriptionText: String? = null,
    testTagName: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val resolvedInk = if (enabled) ink else ink.copy(alpha = 0.38f)

    Row(
        modifier = modifier
            .then(if (testTagName != null) Modifier.testTag(testTagName) else Modifier)
            .minimumInteractiveComponentSize()
            .heightIn(min = NoctBareActionTokens.MinTouchHeight)
            .noctGhostAffordance(interactionSource = interaction, enabled = enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescriptionText ?: label,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = resolvedInk,
                modifier = Modifier.size(NoctBareActionTokens.BareActionIconSize),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = NoctBareActionTokens.BareActionWeight),
            color = resolvedInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = resolvedInk.copy(alpha = 0.85f),
                modifier = Modifier.size(NoctBareActionTokens.BareActionIconSize),
            )
        }
    }
}

/**
 * Horizontal group for adjacent [NoctBareAction] items enforcing exact `16.dp` visual spacing
 * while each child maintains a `>= 48.dp` physical touch target.
 */
@Composable
fun NoctBareActionRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(NoctBareActionTokens.VisualSpacing),
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * Plan 1/4 §2.3 — Frameless pure-white header icon button (`←, ✓, ↑, …`).
 *
 * Renders zero box or border at idle (floating directly over the top dark scrim `#09090B @ 50% -> 0%`),
 * reveals a `4.dp` Ghost Surface (`white @ 0.08f`, `80ms`/`220ms`) + `0.96f` scale + micro haptic
 * on press, and strictly guarantees a `48.dp × 48.dp` physical touch target.
 */
@Composable
fun NoctHeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = if (LocalIsDark.current) NoctContinuousHeaderTokens.PureWhiteIconTint else MaterialTheme.colorScheme.onSurface,
    iconSize: Dp = 22.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val resolvedTint = if (enabled) tint else tint.copy(alpha = 0.38f)

    Box(
        modifier = modifier
            .size(NoctBareActionTokens.MinIconTouchSize)
            .noctGhostAffordance(interactionSource = interaction, enabled = enabled)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = resolvedTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Draw-phase lambda computing continuous `0f -> 1f` [scrollProgress] over a `48.dp` transition zone
 * for a [LazyListState] with zero recompositions while scrolling.
 */
@Composable
fun rememberContinuousScrollProgress(
    listState: LazyListState,
    transitionRange: Dp = NoctContinuousHeaderTokens.TransitionRange,
    boundaryOffsetPx: Float = 0f,
): () -> Float {
    val rangePx = with(LocalDensity.current) { transitionRange.toPx().coerceAtLeast(1f) }
    return remember(listState, rangePx, boundaryOffsetPx) {
        {
            NoctContinuousHeaderTokens.computeScrollProgress(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                transitionRangePx = rangePx,
                boundaryOffsetPx = boundaryOffsetPx,
            )
        }
    }
}

/**
 * Draw-phase lambda computing continuous `0f -> 1f` [scrollProgress] over a `48.dp` transition zone
 * for a [LazyGridState] with zero recompositions while scrolling.
 */
@Composable
fun rememberContinuousScrollProgress(
    gridState: LazyGridState,
    transitionRange: Dp = NoctContinuousHeaderTokens.TransitionRange,
    boundaryOffsetPx: Float = 0f,
): () -> Float {
    val rangePx = with(LocalDensity.current) { transitionRange.toPx().coerceAtLeast(1f) }
    return remember(gridState, rangePx, boundaryOffsetPx) {
        {
            NoctContinuousHeaderTokens.computeScrollProgress(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                transitionRangePx = rangePx,
                boundaryOffsetPx = boundaryOffsetPx,
            )
        }
    }
}

/**
 * Plan 1/4 §2.3 — Continuous-Elevation Smoked Top Header.
 *
 * - At `0.dp` (`scrollProgress == 0f`): `0%` background, `0%` bottom hairline, optional soft top dark
 *   scrim (`#09090B @ 0.50f -> 0.00f`) so pure-white frameless icons stay legible over hero art.
 * - Across the `48.dp` boundary (`scrollProgress: 0f -> 1f`): smoothly interpolates background
 *   `#09090B @ 0% -> 94%` (`Z2`) and bottom hairline `0.5.dp` `white @ 0% -> 0.06f`, achieving exact
 *   decimal symmetry with the fixed bottom smoked deck top divider.
 */
@Composable
fun NoctContinuousSmokedHeader(
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
    barHeight: Dp = NoctContinuousHeaderTokens.BarHeight,
    showTopScrim: Boolean = false,
    forceSolid: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = LocalIsDark.current
    val lightSurface = MaterialTheme.colorScheme.surface
    val lightHairline = MaterialTheme.colorScheme.outlineVariant

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                val p = if (forceSolid) 1f else scrollProgress().coerceIn(0f, 1f)
                if (showTopScrim && dark) {
                    val scrimAlpha = NoctContinuousHeaderTokens.headerTopScrimAlpha(p)
                    if (scrimAlpha > 0.002f) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to NoctContinuousHeaderTokens.TopScrimColor.copy(alpha = scrimAlpha),
                                1.0f to Color.Transparent,
                            ),
                        )
                    }
                }
                val bgAlpha = NoctContinuousHeaderTokens.headerBackgroundAlpha(p)
                if (bgAlpha > 0.002f) {
                    val bgColor = if (dark) {
                        NoctOverlayTokens.Z2DeckBaseColor.copy(alpha = bgAlpha)
                    } else {
                        lightSurface.copy(alpha = bgAlpha)
                    }
                    drawRect(bgColor)
                }
                val lineAlpha = NoctContinuousHeaderTokens.headerHairlineAlpha(p)
                if (lineAlpha > 0.001f) {
                    val linePx = NoctOverlayTokens.Z2HairlineWidth.toPx()
                    val lineColor = if (dark) {
                        Color.White.copy(alpha = lineAlpha)
                    } else {
                        lightHairline.copy(alpha = p * 0.40f)
                    }
                    drawLine(
                        color = lineColor,
                        start = Offset(0f, size.height - linePx * 0.5f),
                        end = Offset(size.width, size.height - linePx * 0.5f),
                        strokeWidth = linePx,
                    )
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(barHeight),
            content = content,
        )
    }
}

/**
 * Lightweight continuous smoked status-bar / top-edge header strip for root tabs (`Home`, `Library`,
 * `Replay`) where content scrolls underneath the status bar without a dedicated 60.dp navigation bar.
 */
@Composable
fun NoctContinuousStatusBarScrim(
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
    extraHeight: Dp = 0.dp,
) {
    val dark = LocalIsDark.current
    val lightSurface = MaterialTheme.colorScheme.surface
    val lightHairline = MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(extraHeight)
            .drawBehind {
                val p = scrollProgress().coerceIn(0f, 1f)
                val bgAlpha = NoctContinuousHeaderTokens.headerBackgroundAlpha(p)
                if (bgAlpha > 0.002f) {
                    val bgColor = if (dark) {
                        NoctOverlayTokens.Z2DeckBaseColor.copy(alpha = bgAlpha)
                    } else {
                        lightSurface.copy(alpha = bgAlpha)
                    }
                    drawRect(bgColor)
                }
                val lineAlpha = NoctContinuousHeaderTokens.headerHairlineAlpha(p)
                if (lineAlpha > 0.001f) {
                    val linePx = NoctOverlayTokens.Z2HairlineWidth.toPx()
                    drawLine(
                        color = if (dark) Color.White.copy(alpha = lineAlpha) else lightHairline.copy(alpha = p * 0.40f),
                        start = Offset(0f, size.height - linePx * 0.5f),
                        end = Offset(size.width, size.height - linePx * 0.5f),
                        strokeWidth = linePx,
                    )
                }
            },
    )
}

// =================================================================================================
// NOCT v3.0 Plan 3/4 — Box Budget Dismantling & Structural Finish Shared Primitives
// =================================================================================================

/**
 * Shared constants for Plan 3/4 frameless secondary dot-tabs, bare mode toggles, and
 * top-only elliptical card catchlights.
 */
object NoctBoxBudgetTokens {
    /** Active pure-white dot diameter for frameless secondary dot-tabs (`• 인기순  최신순`). */
    val DotTabIndicatorSize: Dp = 4.dp

    /** Active pure-white underline dash dimensions for bare mode toggles (`셔플 | 반복 | 자동재생`). */
    val ModeDashWidth: Dp = 16.dp
    val ModeDashHeight: Dp = 1.5.dp

    /** Ultra-lightweight borderless recent-search tag fill (`#141418`, `4.dp` radius, zero stroke). */
    val RecentTagFill: Color = Color(0xFF141418)
    val RecentTagCornerRadius: Dp = 4.dp

    /** Top-only elliptical specular catchlight for geometric genre cards (replaces 4-sided borders). */
    val CardTopCatchlightWidth: Dp = 0.75.dp
    const val CardTopCatchlightPeakAlpha: Float = 0.22f
}

/**
 * Plan 3/4 — Frameless `48.dp × 48.dp` bare icon button with Plan 1 Ghost Surface on Press
 * (`white @ 0.08f`, `80ms`/`220ms`, `0.96f` scale, micro haptic).
 *
 * Uses `#FFFFFF` when [active] and [NoctBareActionTokens.BareActionInk] (`#D8D8E2`) at rest.
 */
@Composable
fun NoctBareIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    iconSize: Dp = 18.dp,
    tint: Color = if (LocalIsDark.current) {
        if (active) ObsidianColors.PureWhite else NoctBareActionTokens.BareActionInk
    } else {
        if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    },
    testTagName: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val resolvedTint = if (enabled) tint else tint.copy(alpha = 0.38f)

    Box(
        modifier = modifier
            .then(if (testTagName != null) Modifier.testTag(testTagName) else Modifier)
            .size(NoctBareActionTokens.MinIconTouchSize)
            .noctGhostAffordance(interactionSource = interaction, enabled = enabled)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = resolvedTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Plan 3/4 — Frameless secondary dot-tab (`• 인기순  최신순`, `• 노래 1,005  유튜브 영상 1`,
 * `• 끄기  초미세  미세  보통  강함`).
 *
 * - Idle: zero box, zero border.
 * - Selected: leading `4.dp` pure-white dot + `#FFFFFF` SemiBold typography.
 * - Unselected: [NoctBareActionTokens.BareActionInk] (`#D8D8E2`) Medium typography.
 * - Press: Plan 1 Ghost Surface (`white @ 0.08f`, `80ms`/`220ms`) + `0.96f` scale + micro haptic,
 *   always reserving `>= 48.dp` vertical touch target.
 */
@Composable
fun NoctDotTabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescriptionText: String? = null,
    testTagName: String? = null,
    horizontalPadding: Dp = 6.dp,
) {
    val dark = LocalIsDark.current
    val interaction = remember { MutableInteractionSource() }
    val activeInk = if (dark) ObsidianColors.PureWhite else MaterialTheme.colorScheme.onSurface
    val idleInk = if (dark) NoctBareActionTokens.BareActionInk.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant
    val ink = (if (selected) activeInk else idleInk).let { if (enabled) it else it.copy(alpha = 0.38f) }

    Row(
        modifier = modifier
            .then(if (testTagName != null) Modifier.testTag(testTagName) else Modifier)
            .minimumInteractiveComponentSize()
            .heightIn(min = NoctBareActionTokens.MinTouchHeight)
            .noctGhostAffordance(interactionSource = interaction, enabled = enabled)
            .semantics {
                if (contentDescriptionText != null) this.contentDescription = contentDescriptionText
                this.role = Role.Tab
                this.selected = selected
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Tab,
                onClickLabel = contentDescriptionText ?: label,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(NoctBoxBudgetTokens.DotTabIndicatorSize)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(activeInk),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else NoctBareActionTokens.BareActionWeight,
                fontFeatureSettings = "tnum",
            ),
            color = ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Plan 3/4 — Frameless bare mode toggle (`셔플 | 반복 | 자동재생`) matching the Lyrics toolbar:
 * zero box or border at idle; active item renders `#FFFFFF` + centered `16.dp × 1.5.dp` pure-white
 * dash underneath; press reveals Plan 1 Ghost Surface (`48.dp` min vertical touch target).
 */
@Composable
fun NoctBareModeToggle(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTagName: String? = null,
) {
    val dark = LocalIsDark.current
    val interaction = remember { MutableInteractionSource() }
    val activeInk = if (dark) ObsidianColors.PureWhite else MaterialTheme.colorScheme.onSurface
    val idleInk = if (dark) NoctBareActionTokens.BareActionInk else MaterialTheme.colorScheme.onSurfaceVariant
    val tint = if (active) activeInk else idleInk

    androidx.compose.foundation.layout.Column(
        modifier = modifier
            .then(if (testTagName != null) Modifier.testTag(testTagName) else Modifier)
            .minimumInteractiveComponentSize()
            .heightIn(min = NoctBareActionTokens.MinTouchHeight)
            .noctGhostAffordance(interactionSource = interaction)
            .semantics {
                this.role = Role.Switch
                this.selected = active
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(NoctBareActionTokens.BareActionIconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (active) FontWeight.SemiBold else NoctBareActionTokens.BareActionWeight,
                ),
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
        Box(
            modifier = Modifier
                .padding(top = 4.dp)
                .size(
                    width = NoctBoxBudgetTokens.ModeDashWidth,
                    height = NoctBoxBudgetTokens.ModeDashHeight,
                )
                .graphicsLayer { alpha = if (active) 1f else 0f }
                .clip(RoundedCornerShape(1.dp))
                .background(activeInk),
        )
    }
}

/**
 * Plan 3/4 — Standard `0.5.dp` (`white @ 0.06f`) hairline divider for flat sheets & open action bars.
 */
@Composable
fun NoctFlatSheetDivider(
    modifier: Modifier = Modifier,
) {
    val dark = LocalIsDark.current
    androidx.compose.material3.HorizontalDivider(
        modifier = modifier,
        thickness = NoctOverlayTokens.Z2HairlineWidth,
        color = if (dark) {
            NoctOverlayTokens.Z2HairlineColor
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
    )
}

/**
 * Plan 3/4 §3.2 — Top-only elliptical specular catchlight (`0.75.dp`, `0% -> 22% -> 0%`) for
 * geometric genre cards, replacing full 4-sided borders and bottom accent strips.
 */
fun Modifier.noctEllipticalTopCatchlight(
    strokeWidth: Dp = NoctBoxBudgetTokens.CardTopCatchlightWidth,
    peakAlpha: Float = NoctBoxBudgetTokens.CardTopCatchlightPeakAlpha,
): Modifier = drawWithContent {
    drawContent()
    val strokePx = strokeWidth.toPx()
    if (size.width > 0f && strokePx > 0f) {
        drawLine(
            brush = Brush.horizontalGradient(
                0.00f to Color.Transparent,
                0.18f to Color.White.copy(alpha = peakAlpha * 0.35f),
                0.50f to Color.White.copy(alpha = peakAlpha),
                0.82f to Color.White.copy(alpha = peakAlpha * 0.35f),
                1.00f to Color.Transparent,
                startX = 0f,
                endX = size.width,
            ),
            start = Offset(0f, strokePx * 0.5f),
            end = Offset(size.width, strokePx * 0.5f),
            strokeWidth = strokePx,
        )
    }
}

/**
 * NOCT v3.0 Plan 4/4 §2.1 — Primary Editorial Underline Tab tokens (1px 20.dp optical rail lock
 * + elastic text-width morphing spring).
 */
object NoctPrimaryTabTokens {
    val RailHorizontalPadding: Dp = 20.dp
    val ItemSpacing: Dp = 24.dp
    val UnderlineHeight: Dp = 1.5.dp
    const val SpringDampingRatio: Float = 0.82f
    const val SpringStiffness: Float = 380f
}

/**
 * Pure content-space target `(leftPx, widthPx)` computation for Plan 4/4 elastic morphing
 * primary underline tabs, supporting both discrete page jumps and live pager swipe interpolation.
 */
internal fun computePrimaryTabIndicatorTarget(
    tabCount: Int,
    currentPage: Int,
    pageOffsetFraction: Float,
    railPaddingPx: Float,
    spacingPx: Float,
    widthOf: (Int) -> Float,
    slotWidthOf: (Int) -> Float = widthOf,
    textOffsetOf: (Int) -> Float = { 0f },
): Pair<Float, Float> {
    if (tabCount <= 0) return railPaddingPx to 0f
    val clampedPage = currentPage.coerceIn(0, tabCount - 1)
    fun leftOf(index: Int): Float {
        var x = railPaddingPx
        for (i in 0 until index) {
            x += slotWidthOf(i).coerceAtLeast(0f) + spacingPx
        }
        return x + textOffsetOf(index).coerceAtLeast(0f)
    }
    val baseLeft = leftOf(clampedPage)
    val baseWidth = widthOf(clampedPage).coerceAtLeast(0f)
    val fraction = pageOffsetFraction.coerceIn(-1f, 1f)
    if (kotlin.math.abs(fraction) < 0.001f) return baseLeft to baseWidth
    val targetIdx = if (fraction > 0f) {
        (clampedPage + 1).coerceAtMost(tabCount - 1)
    } else {
        (clampedPage - 1).coerceAtLeast(0)
    }
    if (targetIdx == clampedPage) return baseLeft to baseWidth
    val t = kotlin.math.abs(fraction)
    val targetLeft = leftOf(targetIdx)
    val targetWidth = widthOf(targetIdx).coerceAtLeast(0f)
    return (baseLeft + (targetLeft - baseLeft) * t) to (baseWidth + (targetWidth - baseWidth) * t)
}


