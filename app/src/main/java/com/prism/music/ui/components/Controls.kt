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

/** Classic controls (1.7.8, #155): Material's own drawing, in the accent, as Prism 1.6 had them. */
@Composable
private fun classic(): Boolean = com.prism.music.ui.theme.LocalUi.current.classicControls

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

/** The primary action: High-Contrast Anchor (#FFFFFF fill + #000000 ink). */
@Composable
fun PrismButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = com.prism.music.ui.theme.LocalUi.current.button,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    if (classic()) { Button(onClick, modifier, enabled, contentPadding = contentPadding, content = content); return }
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
            containerColor = s.onSurface,
            contentColor = s.surface,
            disabledContainerColor = s.onSurface.copy(alpha = 0.12f), disabledContentColor = s.onSurface.copy(alpha = 0.38f),
        ),
        border = null,
        elevation = null,
        interactionSource = interactionSource,
        contentPadding = contentPadding,
        content = content,
    )
}

/** A secondary action: a smoked obsidian pill. */
@Composable
fun PrismOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = com.prism.music.ui.theme.LocalUi.current.button,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    if (classic()) { OutlinedButton(onClick, modifier, enabled, contentPadding = contentPadding, content = content); return }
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
            containerColor = if (dark) ObsidianColors.SurfaceLevel2 else glassFill(1.3f),
            contentColor = s.onSurface,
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

/** A quieter filled action: a smoked obsidian Level 2 pill. */
@Composable
fun PrismFilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = com.prism.music.ui.theme.LocalUi.current.button,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    if (classic()) { FilledTonalButton(onClick, modifier, enabled, contentPadding = contentPadding, content = content); return }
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
            containerColor = if (dark) ObsidianColors.SurfaceLevel2 else glassFill(2f),
            contentColor = s.onSurface,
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
    if (classic()) { TextButton(onClick, modifier, enabled, contentPadding = contentPadding, content = content); return }
    val s = MaterialTheme.colorScheme
    TextButton(
        onClick, modifier, enabled, shape,
        colors = ButtonDefaults.textButtonColors(contentColor = s.onSurface, disabledContentColor = s.onSurface.copy(alpha = 0.38f)),
        contentPadding = contentPadding, content = content,
    )
}

/**
 * Custom text field built directly on [BasicTextField] (zero Material 3 `OutlinedTextField` leakage).
 * Uses OLED-safe Level 2/3 surfaces with cached `0.75.dp` Top-Only Specular stroke.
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
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
) {
    val scheme = MaterialTheme.colorScheme
    val ink = ObsidianColors.TextPrimary
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val containerColor = when {
        !enabled -> ObsidianColors.SurfaceLevel1
        focused -> ObsidianColors.SurfaceLevel3
        else -> ObsidianColors.SurfaceLevel2
    }
    val resolvedTextStyle = textStyle.copy(
        color = if (enabled) ink else ObsidianColors.TextTertiary,
    )
    val strokeModifier = if (isError) {
        Modifier.border(0.75.dp, scheme.error.copy(alpha = 0.78f), shape)
    } else {
        Modifier.obsidianSpecularStroke(
            shape = shape,
            tier = if (focused) ObsidianStrokeTier.FloatingGlass else ObsidianStrokeTier.Level2,
        )
    }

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
                            Box(Modifier.padding(start = 4.dp)) { label() }
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .clip(shape)
                        .background(containerColor)
                        .then(strokeModifier)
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
                            Box(Modifier.padding(start = 4.dp)) { supportingText() }
                        }
                    }
                }
            }
        },
    )
}

/**
 * An on/off switch: on, its track fills with the split light and the knob is white; off, a glass track with a quiet
 * knob. [onCheckedChange] null: it only shows the state (its row does the toggling), as Material's does.
 */
@Composable
fun PrismSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (classic()) { androidx.compose.material3.Switch(checked, onCheckedChange, modifier, enabled = enabled); return }
    val s = MaterialTheme.colorScheme
    val dim = if (enabled) 1f else 0.4f
    val glassOn = CustomLiquidGlass.isEnabled()
    val glassScale = CustomLiquidGlass.intensityScale()
    val dark = LocalIsDark.current
    val switchInteraction = remember { MutableInteractionSource() }
    val switchPressed by switchInteraction.collectIsPressedAsState()
    val reduceMotion = com.prism.music.ui.theme.LocalAppSettings.current.reduceMotion
    val stretchActive = glassOn && switchPressed && enabled && !reduceMotion
    val lit by animateFloatAsState(if (checked) 1f else 0f, tween(PrismTokens.Motion.STANDARD), label = "lit")
    val white = PrismTokens.white
    val accent = PrismTokens.whiteAccent != null
    val track = if (accent) s.primary else s.onSurface
    val knob by animateColorAsState(
        if (checked) (if (white) (if (accent) s.onPrimary else s.surface) else Color.White) else s.onSurface.copy(alpha = 0.6f),
        tween(PrismTokens.Motion.QUICK), label = "knob",
    )
    val knobWidth by animateDpAsState(
        if (stretchActive) 25.dp else 20.dp,
        if (reduceMotion) snap() else spring(dampingRatio = 0.68f, stiffness = 460f),
        label = "knobW",
    )
    val x by animateDpAsState(
        if (checked) (if (stretchActive) 16.dp else 19.dp) else 3.dp,
        if (glassOn && !reduceMotion) spring(dampingRatio = 0.72f, stiffness = 440f) else tween(PrismTokens.Motion.STANDARD),
        label = "x",
    )
    val off = if (dark) ObsidianColors.SurfaceLevel2 else glassFill(2.2f)
    val offInk = switchOffInk(dark, LocalFrosted.current, s.onSurface)
    Box(
        modifier.then(
            if (onCheckedChange != null) Modifier.minimumInteractiveComponentSize()
                .toggleable(checked, interactionSource = switchInteraction, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            else Modifier
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(width = 44.dp, height = 26.dp)
                .clip(CircleShape)
                .background(off, CircleShape)
                .then(if (offInk != null) Modifier.background(offInk.first, CircleShape) else Modifier)
                .then(if (white) Modifier.background(track.copy(alpha = lit * dim), CircleShape) else Modifier.background(PrismTokens.spectrum, CircleShape, alpha = lit * dim))
                .then(if (glassOn) Modifier.background(CustomLiquidGlass.topMeniscusBrush(dark = dark, active = checked, pressed = switchPressed, intensity = glassScale * 0.75f), CircleShape) else Modifier)
                .border(
                    0.75.dp,
                    CustomLiquidGlass.specularRimBrush(dark = dark, active = checked),
                    CircleShape,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier.offset(x = x)
                    .size(width = knobWidth, height = 20.dp)
                    .shadow(if (checked || stretchActive) 3.dp else 0.dp, CircleShape)
                    .background(knob.copy(alpha = knob.alpha * dim), CircleShape)
                    .border(0.75.dp, Color.White.copy(alpha = if (dark) 0.32f else 0.72f), CircleShape),
            )
        }
    }
}

internal fun switchOffInk(dark: Boolean, frosted: Boolean, ink: Color): Pair<Color, Color>? =
    if (dark || !frosted) null else ink.copy(alpha = 0.10f) to ink.copy(alpha = 0.40f)

/** A slider: a soft 4 dp track lit with the active accent up to a white knob; steps show as dots. */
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
    if (classic()) {
        Slider(value, onValueChange, modifier, enabled, valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished)
        return
    }
    val s = MaterialTheme.colorScheme
    val dark = LocalIsDark.current
    val glassOn = CustomLiquidGlass.isEnabled()
    val glassScale = CustomLiquidGlass.intensityScale()
    val reduceMotion = com.prism.music.ui.theme.LocalAppSettings.current.reduceMotion
    val sliderInteraction = remember { MutableInteractionSource() }
    val dragged by sliderInteraction.collectIsDraggedAsState()
    val pressed by sliderInteraction.collectIsPressedAsState()
    val thumbActive = glassOn && enabled && (dragged || pressed)
    val thumbW by animateDpAsState(if (thumbActive) 28.dp else 20.dp, if (reduceMotion) snap() else spring(dampingRatio = 0.65f, stiffness = 460f), label = "thumbW")
    val thumbH by animateDpAsState(if (thumbActive) 22.dp else 20.dp, if (reduceMotion) snap() else spring(dampingRatio = 0.65f, stiffness = 460f), label = "thumbH")
    val track = s.onSurface.copy(alpha = 0.14f)
    val alpha = if (enabled) 1f else 0.4f
    Slider(
        value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled,
        valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished,
        interactionSource = sliderInteraction,
        thumb = {
            val thumbFill = Color.White.copy(alpha = if (thumbActive) 0.85f else alpha)
            Box(
                Modifier.size(width = thumbW, height = thumbH)
                    .shadow(if (thumbActive) 5.dp else 3.dp, CircleShape)
                    .clip(CircleShape)
                    .background(thumbFill)
                    .border(
                        0.75.dp,
                        CustomLiquidGlass.specularRimBrush(dark = false, active = thumbActive),
                        CircleShape,
                    ),
            )
        },
        track = { state ->
            val span = state.valueRange.endInclusive - state.valueRange.start
            val f = if (span <= 0f) 0f else ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxWidth().height(20.dp).padding(horizontal = 2.dp)) {
                val y = size.height / 2
                val w = 4.dp.toPx()
                drawLine(track, Offset(0f, y), Offset(size.width, y), w, StrokeCap.Round)
                if (f > 0f) {
                    val activeBrush = PrismTokens.spectrum(dark, 0f, size.width)
                    if (glassOn) {
                        drawLine(activeBrush, Offset(0f, y), Offset(size.width * f, y), w + 3.dp.toPx(), StrokeCap.Round, alpha = alpha * 0.20f * glassScale)
                    }
                    drawLine(activeBrush, Offset(0f, y), Offset(size.width * f, y), w, StrokeCap.Round, alpha = alpha)
                    if (glassOn) {
                        drawLine(
                            Color.White.copy(alpha = (0.34f * glassScale * alpha).coerceIn(0f, 0.60f)),
                            Offset(0f, y - w * 0.25f),
                            Offset(size.width * f, y - w * 0.25f),
                            0.75.dp.toPx(),
                            StrokeCap.Round,
                        )
                    }
                }
                if (state.steps > 0) for (i in 0..state.steps + 1) {
                    val tx = size.width * i / (state.steps + 1)
                    if (tx > size.width * f) drawCircle(s.onSurface.copy(alpha = 0.3f), 1.5.dp.toPx(), Offset(tx, y))
                }
            }
        },
    )
}

/**
 * An icon in [tint] (1.7.7, Icons & shapes → The tab you're on): as drawn ([com.prism.music.data.prefs.TabTint.INK]), or
 * repainted in the accent or the split light across it (its own small layer, only on the one tab).
 */
@Composable
fun Modifier.tabTint(tint: com.prism.music.data.prefs.TabTint): Modifier {
    if (tint == com.prism.music.data.prefs.TabTint.INK) return this
    val dark = LocalIsDark.current
    val accent = MaterialTheme.colorScheme.primary
    return this
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val brush = if (tint == com.prism.music.data.prefs.TabTint.ACCENT) androidx.compose.ui.graphics.SolidColor(accent)
                else PrismTokens.spectrum(dark, 0f, size.width)
            drawRect(brush, blendMode = androidx.compose.ui.graphics.BlendMode.SrcIn)
        }
}

/** A thin ring of split light round [shape]: the mark of what's picked (a chip, a background, a Sing button that's on). */
fun Modifier.spectrumRing(shape: Shape, width: androidx.compose.ui.unit.Dp = 1.5.dp): Modifier = border(width, PrismTokens.spectrum, shape)
