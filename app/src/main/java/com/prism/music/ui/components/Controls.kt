package com.prism.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.PrismTokens
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.VisualTransformation

/*
 * Prism's own controls (1.7 redesign, Aura × Spectrum): Material's buttons are tonal pills in the accent and its switch
 * a large capsule. These keep Material's behaviour and the parameters Prism uses, in the new look: pills, glass for
 * secondary actions, switches and sliders lit with the split light. Use them instead of Material's.
 */

private val ButtonPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)

/** The page's glass: a see-through fill and a light top edge (frosted on any background). */
@Composable
internal fun glassFill(strength: Float = 1f): Color = frostFill(strength)

@Composable
internal fun glassEdge(): Brush {
    val dark = LocalIsDark.current
    val s = com.prism.music.ui.theme.LocalAppSettings.current
    if (!s.liquidGlass && !s.frostedGlass) {
        return Brush.verticalGradient(listOf(ObsidianColors.StrokeLevel1Top, ObsidianColors.StrokeLevel1Mid, ObsidianColors.StrokeLevel1Bottom))
    }
    return Brush.verticalGradient(
        0.00f to Color.White.copy(alpha = if (dark) 0.16f else 0.72f),
        0.45f to Color.White.copy(alpha = if (dark) 0.03f else 0.22f),
        1.00f to Color.Transparent,
    )
}

/** The primary action: High-Contrast Anchor (#FFFFFF fill + #09090B ink) in a 4.dp precision monolith. */
@Composable
fun PrismButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = com.prism.music.ui.theme.LocalUi.current.button,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val s = MaterialTheme.colorScheme
    val glassOn = CustomLiquidGlass.isEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val btnMod = if (glassOn) {
        with(CustomLiquidGlass) { modifier.liquidGlassPress(interactionSource, enabled = enabled, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE) }
    } else {
        modifier
    }
    Button(
        onClick,
        btnMod.heightIn(min = 46.dp),
        enabled,
        shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (LocalIsDark.current) ObsidianColors.AnchorFill else s.onSurface,
            contentColor = if (LocalIsDark.current) ObsidianColors.Canvas else s.surface,
            disabledContainerColor = s.onSurface.copy(alpha = 0.12f), disabledContentColor = s.onSurface.copy(alpha = 0.38f),
        ),
        border = null,
        elevation = null,
        interactionSource = interactionSource,
        contentPadding = contentPadding,
        content = content,
    )
}

/** A secondary action: precision 4.dp smoked obsidian monolith with 0.75.dp top catchlight. */
@Composable
fun PrismOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = com.prism.music.ui.theme.LocalUi.current.button,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val s = MaterialTheme.colorScheme
    val glassOn = CustomLiquidGlass.isEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val dark = LocalIsDark.current
    val btnMod = if (glassOn) {
        with(CustomLiquidGlass) { modifier.liquidGlassPress(interactionSource, enabled = enabled, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE) }
    } else {
        modifier
    }
    OutlinedButton(
        onClick,
        btnMod.heightIn(min = 46.dp),
        enabled,
        shape,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (dark) Color(0xFF1C1C22) else glassFill(1.3f),
            contentColor = if (dark) ObsidianColors.TextPrimary else s.onSurface,
            disabledContentColor = s.onSurface.copy(alpha = 0.38f),
        ),
        border = BorderStroke(
            0.75.dp,
            CustomLiquidGlass.specularRimBrush(dark = dark, active = pressed),
        ),
        interactionSource = interactionSource,
        contentPadding = contentPadding,
        content = content,
    )
}

/** A quieter filled action: precision 4.dp smoked obsidian block. */
@Composable
fun PrismFilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = com.prism.music.ui.theme.LocalUi.current.button,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val s = MaterialTheme.colorScheme
    val glassOn = CustomLiquidGlass.isEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val dark = LocalIsDark.current
    val btnMod = if (glassOn) {
        with(CustomLiquidGlass) { modifier.liquidGlassPress(interactionSource, enabled = enabled, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE) }
    } else {
        modifier
    }
    FilledTonalButton(
        onClick,
        btnMod.heightIn(min = 46.dp),
        enabled,
        shape,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (dark) Color(0xFF1C1C22) else glassFill(2f),
            contentColor = if (dark) ObsidianColors.TextPrimary else s.onSurface,
            disabledContainerColor = ObsidianColors.SurfaceLevel1,
            disabledContentColor = s.onSurface.copy(alpha = 0.38f),
        ),
        border = if (enabled) BorderStroke(
            0.75.dp,
            CustomLiquidGlass.specularRimBrush(dark = dark, active = pressed),
        ) else null,
        elevation = null,
        interactionSource = interactionSource,
        contentPadding = contentPadding,
        content = content,
    )
}

/** A text-only action (dialogs, inline links), in the text color. */
@Composable
fun PrismTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = com.prism.music.ui.theme.LocalUi.current.button,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val s = MaterialTheme.colorScheme
    TextButton(
        onClick, modifier, enabled, shape,
        colors = ButtonDefaults.textButtonColors(contentColor = s.onSurface, disabledContentColor = s.onSurface.copy(alpha = 0.38f)),
        contentPadding = contentPadding, content = content,
    )
}

/**
 * NOCT v3.0 recessed obsidian text slot (6.dp) built directly on [BasicTextField].
 * Idle: `#16161B` with subtle `white @ 6%` bottom hairline. Focused: `#FFFFFF` `1.5.dp` bottom accent line.
 */
@Composable
fun PrismTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
) {
    val scheme = MaterialTheme.colorScheme
    val ink = ObsidianColors.TextPrimary
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val containerColor = when {
        !enabled -> ObsidianColors.SurfaceLevel1
        focused -> Color(0xFF1A1A21)
        else -> Color(0xFF16161B)
    }
    val resolvedTextStyle = textStyle.copy(
        color = if (enabled) ink else ObsidianColors.TextTertiary,
    )
    val bottomLineColor = when {
        isError -> scheme.error
        focused -> Color.White
        else -> Color.White.copy(alpha = 0.06f)
    }
    val bottomLineWidth = if (focused || isError) 1.5.dp else 0.75.dp

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        textStyle = resolvedTextStyle,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        visualTransformation = visualTransformation,
        interactionSource = interactionSource,
        cursorBrush = SolidColor(if (isError) scheme.error else ink),
        decorationBox = { innerTextField ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (label != null) {
                    val labelColor = when {
                        isError -> scheme.error
                        focused -> ink
                        else -> ObsidianColors.TextSecondary
                    }
                    CompositionLocalProvider(LocalContentColor provides labelColor) {
                        ProvideTextStyle(MaterialTheme.typography.labelMedium) {
                            Box(Modifier.padding(start = 2.dp)) { label() }
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .background(containerColor)
                        .drawWithContent {
                            drawContent()
                            val strokePx = bottomLineWidth.toPx()
                            drawLine(
                                color = bottomLineColor,
                                start = Offset(0f, size.height - strokePx / 2f),
                                end = Offset(size.width, size.height - strokePx / 2f),
                                strokeWidth = strokePx,
                            )
                        }
                        .padding(
                            start = if (leadingIcon != null) 8.dp else 14.dp,
                            end = if (trailingIcon != null) 4.dp else 14.dp,
                            top = 10.dp,
                            bottom = 10.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (leadingIcon != null) {
                        CompositionLocalProvider(
                            LocalContentColor provides if (focused) ink else ObsidianColors.TextSecondary,
                        ) {
                            leadingIcon()
                        }
                    }
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty() && placeholder != null) {
                            CompositionLocalProvider(LocalContentColor provides ObsidianColors.TextTertiary) {
                                ProvideTextStyle(resolvedTextStyle.copy(color = ObsidianColors.TextTertiary)) {
                                    placeholder()
                                }
                            }
                        }
                        innerTextField()
                    }
                    if (trailingIcon != null) {
                        CompositionLocalProvider(LocalContentColor provides ObsidianColors.TextSecondary) {
                            trailingIcon()
                        }
                    }
                }
                if (supportingText != null) {
                    CompositionLocalProvider(
                        LocalContentColor provides if (isError) scheme.error else ObsidianColors.TextSecondary,
                    ) {
                        ProvideTextStyle(MaterialTheme.typography.labelSmall) {
                            Box(Modifier.padding(start = 2.dp)) { supportingText() }
                        }
                    }
                }
            }
        },
    )
}

/**
 * NOCT v3.0 precision rectangular slide switch (Braun / Teenage Engineering geometry):
 * - Track: 38.dp × 20.dp, 4.dp corner radius (`#FFFFFF` ON / `#1E1E24` OFF).
 * - Thumb: 16.dp × 16.dp, 2.dp square corner radius (`#09090B` ON / `#7E7E8A` OFF).
 * - Touch target: guaranteed 48.dp via [minimumInteractiveComponentSize].
 */
@Composable
fun PrismSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val s = MaterialTheme.colorScheme
    val dim = if (enabled) 1f else 0.4f
    val dark = LocalIsDark.current
    val switchInteraction = remember { MutableInteractionSource() }
    val reduceMotion = com.prism.music.ui.theme.LocalAppSettings.current.reduceMotion
    val trackShape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp)
    val thumbShape = androidx.compose.foundation.shape.RoundedCornerShape(2.dp)
    val trackColor by animateColorAsState(
        targetValue = when {
            checked && dark -> ObsidianColors.AnchorFill
            checked -> s.onSurface
            dark -> ObsidianColors.SurfaceLevel2
            else -> s.onSurface.copy(alpha = 0.14f)
        }.copy(alpha = dim),
        animationSpec = if (reduceMotion) snap() else tween(PrismTokens.Motion.QUICK),
        label = "switchTrack",
    )
    val thumbColor by animateColorAsState(
        targetValue = when {
            checked && dark -> ObsidianColors.Canvas
            checked -> s.surface
            dark -> ObsidianColors.TextSecondary
            else -> s.onSurface.copy(alpha = 0.62f)
        }.copy(alpha = dim),
        animationSpec = if (reduceMotion) snap() else tween(PrismTokens.Motion.QUICK),
        label = "switchThumb",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.84f, stiffness = 460f),
        label = "switchX",
    )
    val borderColor = if (checked) Color.Transparent else Color.White.copy(alpha = if (dark) 0.10f else 0.18f)
    Box(
        modifier.then(
            if (onCheckedChange != null) Modifier.minimumInteractiveComponentSize()
                .toggleable(checked, interactionSource = switchInteraction, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            else Modifier
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 38.dp, height = 20.dp)
                .clip(trackShape)
                .background(trackColor, trackShape)
                .border(0.75.dp, borderColor, trackShape),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .offset(x = thumbOffset)
                    .size(width = 16.dp, height = 16.dp)
                    .clip(thumbShape)
                    .background(thumbColor, thumbShape),
            )
        }
    }
}

internal fun switchOffInk(dark: Boolean, frosted: Boolean, ink: Color): Pair<Color, Color>? =
    if (dark || !frosted) null else ink.copy(alpha = 0.10f) to ink.copy(alpha = 0.40f)

/** NOCT v3.0 linear precision slider: 2.5.dp crisp horizontal track + 2.dp rectangular machined handle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrismSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val s = MaterialTheme.colorScheme
    val dark = LocalIsDark.current
    val reduceMotion = com.prism.music.ui.theme.LocalAppSettings.current.reduceMotion
    val sliderInteraction = remember { MutableInteractionSource() }
    val dragged by sliderInteraction.collectIsDraggedAsState()
    val pressed by sliderInteraction.collectIsPressedAsState()
    val thumbActive = enabled && (dragged || pressed)
    val thumbW by animateDpAsState(if (thumbActive) 12.dp else 10.dp, if (reduceMotion) snap() else spring(dampingRatio = 0.84f, stiffness = 460f), label = "thumbW")
    val thumbH by animateDpAsState(if (thumbActive) 20.dp else 18.dp, if (reduceMotion) snap() else spring(dampingRatio = 0.84f, stiffness = 460f), label = "thumbH")
    val track = if (dark) Color.White.copy(alpha = 0.14f) else s.onSurface.copy(alpha = 0.14f)
    val activeInk = if (dark) Color.White else s.onSurface
    val alpha = if (enabled) 1f else 0.4f
    val thumbShape = androidx.compose.foundation.shape.RoundedCornerShape(2.dp)
    Slider(
        value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled,
        valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished,
        interactionSource = sliderInteraction,
        thumb = {
            Box(
                Modifier
                    .size(width = thumbW, height = thumbH)
                    .shadow(if (thumbActive) 4.dp else 2.dp, thumbShape)
                    .clip(thumbShape)
                    .background(activeInk.copy(alpha = alpha))
                    .border(0.75.dp, Color.White.copy(alpha = if (thumbActive) 0.45f else 0.20f), thumbShape),
            )
        },
        track = { state ->
            val span = state.valueRange.endInclusive - state.valueRange.start
            val f = if (span <= 0f) 0f else ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxWidth().height(20.dp).padding(horizontal = 2.dp)) {
                val y = size.height / 2
                val w = 2.5.dp.toPx()
                drawLine(track, Offset(0f, y), Offset(size.width, y), w, StrokeCap.Butt)
                if (f > 0f) {
                    drawLine(activeInk, Offset(0f, y), Offset(size.width * f, y), w, StrokeCap.Butt, alpha = alpha)
                }
                if (state.steps > 0) for (i in 0..state.steps + 1) {
                    val tx = size.width * i / (state.steps + 1)
                    if (tx > size.width * f) {
                        val tickH = 5.dp.toPx()
                        drawLine(
                            color = s.onSurface.copy(alpha = 0.28f),
                            start = Offset(tx, y - tickH / 2f),
                            end = Offset(tx, y + tickH / 2f),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                }
            }
        },
    )
}

/** Monochrome Obsidian tab ink: legacy accent/spectrum tab tinting is safely ignored. */
@Composable
fun Modifier.tabTint(tint: com.prism.music.data.prefs.TabTint): Modifier = this

/** A thin ring of split light round [shape]: the mark of what's picked (a chip, a background, a Sing button that's on). */
fun Modifier.spectrumRing(shape: Shape, width: androidx.compose.ui.unit.Dp = 1.5.dp): Modifier = border(width, PrismTokens.spectrum, shape)
