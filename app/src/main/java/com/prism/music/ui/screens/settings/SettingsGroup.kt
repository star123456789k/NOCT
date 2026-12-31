package com.prism.music.ui.screens.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.prism.music.ui.components.LocalFrosted
import com.prism.music.ui.components.pane
import com.prism.music.ui.screens.InfoMark
import com.prism.music.ui.screens.InfoText
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.hairline
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke

/**
 * Editorial Monochrome tokens for the Settings experience (Phase 7):
 * - Bare 22.dp monochrome icons (`#D4D4DC`, 1.8.dp stroke) directly on Level 1 (`#141417`) cards
 * - Max 4 items per card with generous 30.dp island separation
 * - 54.dp left-indented hairline inset dividers (`white @ 5%`)
 * - 3-tier achromatic typography (`#F4F4F6` 15.sp Medium / `#80808C` 13.sp Regular / `white @ 22%` chevron)
 */
internal object SettingsEditorialTokens {
    val BareIconSize = 20.dp
    val BareIconGap = 16.dp
    val RowHorizontalPadding = 20.dp
    val BareIconTint = Color(0xFFD4D4DC)

    const val MaxItemsPerCard = 4
    val SectionSpacing = 32.dp
    val InsetDividerStart = RowHorizontalPadding + BareIconSize + BareIconGap // 56.dp exact text-start alignment
    val InsetDividerEnd = RowHorizontalPadding // 20.dp symmetric right inset
    val DividerColor = Color.White.copy(alpha = 0.055f)
    val DividerThickness = 0.5.dp

    val SectionHeaderSize = 11.5.sp
    val SectionHeaderTracking = 0.06.em
    val SectionHeaderColor = Color(0xFF767682)

    val MenuTitleSize = 15.sp
    val MenuTitleColor = ObsidianColors.TextPrimary

    val SubtitleValueSize = 13.sp
    val SubtitleValueColor = ObsidianColors.TextSecondary

    val ChevronColor = ObsidianColors.DecorativeSymbol
}

/** Whether a settings card is drawn as glass (true) or as a plain, solid surface (false: Performance mode, plain pages). */
val SettingsCardGlass = SemanticsPropertyKey<Boolean>("settings_card_glass")
var SemanticsPropertyReceiver.settingsCardGlass by SettingsCardGlass

/**
 * The surface of a settings group or preview:
 * - [flat] = true (NOCT v3.0 default for [SettingsGroup]): flat architectural layout directly on `#09090B` canvas.
 * - [flat] = false (pinned preview / account blocks): `6.dp` smoked obsidian container with top catchlight.
 */
@Composable
fun Modifier.settingsCard(shape: Shape, tag: String = SettingsTags.GROUP_CARD, flat: Boolean = false): Modifier {
    val performance = LocalAppSettings.current.performanceMode
    val dark = LocalIsDark.current
    val glass = LocalFrosted.current && !performance
    val scheme = MaterialTheme.colorScheme
    val surface = when {
        flat -> this
        performance && dark -> clip(shape).background(ObsidianColors.SurfaceLevel1).border(0.75.dp, Color.White.copy(alpha = 0.08f), shape)
        performance -> clip(shape).background(scheme.surfaceContainerHigh).border(1.dp, scheme.hairline, shape)
        dark -> clip(shape).background(ObsidianColors.SurfaceLevel1).obsidianSpecularStroke(shape, ObsidianStrokeTier.Level1)
        else -> pane(shape)
    }
    return surface.testTag(tag).semantics { settingsCardGlass = glass }
}

/**
 * NOCT v3.0 Flat Architectural Settings group:
 * `20.dp`-aligned micro editorial header directly above flat rows on `#09090B` separated by `0.5.dp` (`56.dp`–`20.dp`) inset hairlines.
 */
@Composable
fun SettingsGroup(
    title: String?,
    modifier: Modifier = Modifier,
    info: String? = null,
    highlight: Boolean = false,
    content: @Composable () -> Unit,
) {
    val ui = LocalUi.current
    val dark = LocalIsDark.current
    val shape = ui.shape(com.prism.music.ui.theme.AppCorners.Large)
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable(title, "settings-group") { mutableStateOf(false) }
    val glow = remember { Animatable(0f) }
    if (highlight) LaunchedEffect(Unit) {
        if (ui.reduceMotion) glow.snapTo(1f) else glow.animateTo(1f, tween(220))
        kotlinx.coroutines.delay(1100)
        if (ui.reduceMotion) glow.snapTo(0f) else glow.animateTo(0f, tween(800))
    }
    val isAsciiMicro = !title.isNullOrBlank() &&
        title.any { it in 'A'..'Z' || it in 'a'..'z' } &&
        title.none { it.code > 0x024F }
    val headerColor = when {
        !dark -> scheme.onSurfaceVariant
        isAsciiMicro -> ObsidianColors.TechnicalMicroInk
        else -> SettingsEditorialTokens.SectionHeaderColor
    }
    val headerStyle = if (isAsciiMicro) {
        com.prism.music.ui.theme.obsidian.ObsidianTheme.typography.technicalMicro
    } else {
        MaterialTheme.typography.labelMedium.copy(
            fontSize = SettingsEditorialTokens.SectionHeaderSize,
            letterSpacing = SettingsEditorialTokens.SectionHeaderTracking,
            fontWeight = FontWeight.Medium,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
    }
    Column(modifier.fillMaxWidth().testTag(SettingsTags.GROUP)) {
        if (!title.isNullOrBlank()) Row(
            Modifier.padding(
                start = SettingsEditorialTokens.RowHorizontalPadding,
                end = SettingsEditorialTokens.RowHorizontalPadding,
                bottom = if (info != null) 4.dp else 8.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (isAsciiMicro) title.uppercase() else title,
                Modifier.weight(1f, fill = false).semantics { heading() },
                style = headerStyle,
                color = headerColor,
            )
            if (info != null) InfoMark(open, title) { open = !open }
        }
        Column(
            Modifier.fillMaxWidth().settingsCard(shape, flat = true)
                .then(
                    if (glow.value > 0.02f) {
                        Modifier.background(Color.White.copy(alpha = 0.06f * glow.value))
                    } else Modifier,
                ),
        ) {
            InfoText(
                open && info != null,
                info,
                Modifier.padding(horizontal = SettingsEditorialTokens.RowHorizontalPadding, vertical = 10.dp),
            )
            HairlineColumn(content)
        }
    }
}

/** [content]'s children top to bottom, with an inset hairline (`white @ 5.5%`, `0.5.dp`, left `56.dp`..right `20.dp`) between rows. */
@Composable
private fun HairlineColumn(content: @Composable () -> Unit) {
    val dark = LocalIsDark.current
    val color = if (dark) SettingsEditorialTokens.DividerColor else MaterialTheme.colorScheme.hairline
    val strokeDp = if (dark) SettingsEditorialTokens.DividerThickness else 1.dp
    // Where the lines go (x: the inset from the start edge, y: the line), found while placing the rows.
    var lines by remember { mutableStateOf<List<Offset>>(emptyList()) }
    Layout(
        content,
        Modifier.fillMaxWidth().drawWithContent {
            drawContent()
            val rtl = layoutDirection == LayoutDirection.Rtl
            val strokePx = strokeDp.toPx()
            val endInsetPx = SettingsEditorialTokens.InsetDividerEnd.toPx()
            lines.forEach { (inset, y) ->
                val startX = if (rtl) endInsetPx else inset
                val endX = if (rtl) size.width - inset else size.width - endInsetPx
                if (endX > startX) {
                    drawLine(color, Offset(startX, y), Offset(endX, y), strokePx)
                }
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        val tops = IntArray(placeables.size)
        val found = ArrayList<Offset>()
        var y = 0
        var any = false
        placeables.forEachIndexed { i, p ->
            tops[i] = y
            // A sheet or dialog a row keeps beside itself takes no room, and gets no line.
            if (p.height > 0) {
                if (any) {
                    val startInset = (measurables[i].parentData as? HairlineInset)?.start
                        ?: SettingsEditorialTokens.RowHorizontalPadding
                    found += Offset(startInset.toPx(), y.toFloat())
                }
                any = true
            }
            y += p.height
        }
        if (found != lines) lines = found
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else placeables.maxOfOrNull { it.width } ?: 0
        layout(width, y.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            placeables.forEachIndexed { i, p -> p.placeRelative(0, tops[i]) }
        }
    }
}
