package com.prism.music.ui.components

import com.prism.music.R
import com.prism.music.tr
import com.prism.music.ui.theme.PrismIcons
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.custom.CustomLiquidGlass.extendedGlassRim
import com.prism.music.custom.LiquidCapsuleMotion
import com.prism.music.custom.liquidCapsuleContainer
import com.prism.music.custom.liquidCapsuleSlot
import com.prism.music.custom.liquidSlidingCapsule
import com.prism.music.custom.rememberLiquidCapsuleState
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.data.prefs.TitleSize
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.hairline
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Unified top-level page title specification shared across all main tabs
 * (Home, Library, Explore, Search, Replay, Settings).
 */
@Composable
fun pageTitleStyle(): TextStyle = com.prism.music.ui.theme.obsidian.ObsidianTheme.typography.headlineLarge.copy(
    fontFamily = MaterialTheme.typography.headlineLarge.fontFamily,
    fontSize = 28.sp,
    lineHeight = 34.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = (-0.02).em,
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
)

/** A top-level page's heading: a big title, an optional quiet line under it, and round actions on the right. */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    eyebrow: String? = null,
    titleStyle: TextStyle = pageTitleStyle(),
    actions: @Composable RowScope.() -> Unit = {},
) {
    val ui = LocalUi.current
    val dark = LocalIsDark.current
    Row(
        modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 14.dp, top = ui.gap(14.dp), bottom = ui.gap(6.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (!eyebrow.isNullOrBlank()) {
                ObsidianTabEyebrow(eyebrow)
                Spacer(Modifier.height(3.dp))
            }
            Text(
                title,
                style = titleStyle,
                color = if (dark) ObsidianColors.TextPrimary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = if (dark) ObsidianColors.TextSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/**
 * NOCT v3.0 smoked obsidian micro-square (`4.dp`, `#09090B @ 72%` with subtle `0.5.dp` hairline)
 * behind header/hero controls floating over photography or artwork.
 */
@Composable
fun FloatingDisc(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.(ink: Color) -> Unit) {
    val dark = LocalIsDark.current
    val squareShape = RoundedCornerShape(4.dp)
    val fill = if (dark) Color(0xFF09090B).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.84f)
    val ink = if (dark) ObsidianColors.TextPrimary else Color(0xFF1C1418)
    Box(
        modifier
            .size(40.dp)
            .clip(squareShape)
            .background(fill)
            .border(0.5.dp, Color.White.copy(alpha = if (dark) 0.10f else 0.25f), squareShape),
        contentAlignment = Alignment.Center,
    ) { content(ink) }
}

/** A header action: bare frameless icon ([bare], circular press ripple exception), floating 4.dp smoked square ([glass]), or 4.dp Level 2 square. */
@Composable
fun RoundAction(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    glass: Boolean = false,
    enabled: Boolean = true,
    bare: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = (if (LocalIsDark.current) ObsidianColors.TextPrimary else MaterialTheme.colorScheme.onSurface)
        .copy(alpha = if (enabled) 1f else 0.38f)
    val interaction = remember { MutableInteractionSource() }
    val indication = androidx.compose.foundation.LocalIndication.current
    val squareShape = RoundedCornerShape(4.dp)
    when {
        bare -> {
            Box(
                modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(interactionSource = interaction, indication = indication, enabled = enabled, onClickLabel = description, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, description, Modifier.size(22.dp), tint = tint)
            }
        }
        glass -> {
            Box(
                modifier
                    .size(48.dp)
                    .clip(squareShape)
                    .clickable(interactionSource = interaction, indication = indication, enabled = enabled, onClickLabel = description, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                FloatingDisc { ink ->
                    Icon(icon, description, Modifier.size(21.dp), tint = ink.copy(alpha = if (enabled) 1f else 0.38f))
                }
            }
        }
        else -> {
            Box(
                modifier
                    .size(48.dp)
                    .clip(squareShape)
                    .clickable(interactionSource = interaction, indication = indication, enabled = enabled, onClickLabel = description, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(squareShape)
                        .background(ObsidianColors.SurfaceLevel2)
                        .obsidianSpecularStroke(squareShape, ObsidianStrokeTier.LEVEL_2),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, description, Modifier.size(21.dp), tint = tint) }
            }
        }
    }
}

/** The widest a [SubPage]'s content gets; wider windows centre it. */
val SUBPAGE_MAX_WIDTH = 760.dp

/**
 * A secondary page (settings pages, Customize Home, Equalizer…): a big title that scrolls away under
 * a slim bar with a back button, which turns solid and shows the title once you've scrolled.
 */
@Composable
fun SubPage(
    title: String,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    eyebrow: String? = null,
    state: LazyListState = rememberLazyListState(),
    horizontalPadding: Dp = 0.dp,
    spacing: Dp = 0.dp,
    showBack: Boolean = true,
    showLargeTitle: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    pinned: (@Composable () -> Unit)? = null,
    pinnedKey: Any? = null,
    content: LazyListScope.() -> Unit,
) {
    val nav = LocalNavigator.current
    val scheme = MaterialTheme.colorScheme
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val showPinned by remember(state, pinnedKey) {
        derivedStateOf {
            if (pinned == null || pinnedKey == null) false
            else {
                val item = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == pinnedKey }
                if (item == null) state.firstVisibleItemIndex > 0 else item.offset + item.size * 0.6f < 0
            }
        }
    }
    val scrolled by remember(state, showLargeTitle) {
        derivedStateOf {
            val thresholdPx = if (showLargeTitle) 60 else 180
            state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > thresholdPx
        }
    }
    val bar by animateFloatAsState(if (scrolled) 1f else 0f, tween(220), label = "bar")
    val melts = LocalFrosted.current && LocalPageBackdrop.current != null
    BoxWithConstraints(modifier.fillMaxSize()) {
        val gutter = ((maxWidth - SUBPAGE_MAX_WIDTH) / 2).coerceAtLeast(0.dp)
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = horizontalPadding + gutter, end = horizontalPadding + gutter, top = statusTop + 60.dp, bottom = bottomPadding + 28.dp),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            if (showLargeTitle) {
                item(key = "subpage:title") {
                    Column(Modifier.padding(start = 20.dp - horizontalPadding.coerceAtMost(20.dp), end = 20.dp, bottom = 10.dp)) {
                        if (!eyebrow.isNullOrBlank()) {
                            ObsidianTabEyebrow(eyebrow)
                            Spacer(Modifier.height(3.dp))
                        }
                        Text(title, style = pageTitleStyle(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    }
                }
            }
            content()
        }
        if (melts) TopScrollEdge({ bar }, 60.dp)
        val pinnedBg = ObsidianColors.SurfaceLevel0.copy(alpha = 0.94f)
        if (pinned != null) androidx.compose.animation.AnimatedVisibility(
            showPinned,
            Modifier.padding(top = statusTop + 60.dp).fillMaxWidth(),
            enter = androidx.compose.animation.fadeIn(tween(160)) + androidx.compose.animation.slideInVertically(tween(200)) { -it / 3 },
            exit = androidx.compose.animation.fadeOut(tween(140)),
        ) {
            Box(Modifier.fillMaxWidth().background(pinnedBg).padding(start = horizontalPadding + gutter, end = horizontalPadding + gutter, bottom = 6.dp)) { pinned() }
        }
        if (!showPinned && !melts) {
            val topScrimAlpha = if (bar > 0.02f) 1f else 0f
            com.prism.music.ui.theme.obsidian.ObsidianTopFadeScrim(
                height = statusTop + 60.dp + 56.dp,
                color = if (LocalIsDark.current) ObsidianColors.Canvas else scheme.surface,
                alphaProvider = { topScrimAlpha },
            )
        }
        Box(
            Modifier.fillMaxWidth()
                .background(if (showPinned) pinnedBg else Color.Transparent)
                .statusBarsPadding()
                .height(60.dp),
        ) {
            if (showBack) RoundAction(PrismIcons.ArrowBack, tr(R.string.back), Modifier.align(Alignment.CenterStart).padding(start = 12.dp), glass = true) { nav.back() }
            Text(
                title, Modifier.align(Alignment.Center).padding(horizontal = 72.dp).graphicsLayer { alpha = bar },
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions,
            )
        }
    }
}

/**
 * NOCT v3.0 precision-milled 4.dp architectural block chip (used in ChoiceFlow, tags, and filter grids):
 * - Selected: High-Contrast Anchor (`#FFFFFF` fill + `#09090B` ink).
 * - Unselected: `#1C1C22` smoked block + `0.75.dp` Top-Only Specular catchlight.
 */
@Composable
fun PrismChip(
    selected: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier, icon: ImageVector? = null,
    idle: Color = Color.Unspecified, onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null,
) {
    val blockShape = RoundedCornerShape(4.dp)
    val targetBg = when {
        selected -> ObsidianColors.AnchorFill
        idle != Color.Unspecified && idle.alpha >= 0.99f -> idle
        else -> Color(0xFF1C1C22)
    }
    val bg by animateColorAsState(targetBg, tween(160), label = "chipBg")
    val fg by animateColorAsState(
        if (selected) ObsidianColors.Canvas else ObsidianColors.TextSecondary,
        tween(160),
        label = "chipFg",
    )
    val extended = CustomLiquidGlass.isEnabled()
    val chipInteraction = remember { MutableInteractionSource() }
    val pressed by chipInteraction.collectIsPressedAsState()
    val chipMod = if (extended) with(CustomLiquidGlass) { modifier.liquidGlassPress(chipInteraction, scaleDown = LiquidCapsuleMotion.BUTTON_PRESS_SCALE) } else modifier
    val chipIndication = androidx.compose.foundation.LocalIndication.current
    Row(
        chipMod
            .height(36.dp)
            .clip(blockShape)
            .background(if (pressed && !selected) ObsidianColors.SurfaceLevel3 else bg)
            .then(
                if (selected) Modifier
                else Modifier.obsidianSpecularStroke(blockShape, ObsidianStrokeTier.LEVEL_2),
            )
            .semantics { this.selected = selected }
            .then(
                if (onLongClick == null) Modifier.clickable(interactionSource = chipInteraction, indication = chipIndication, onClick = onClick)
                else Modifier.combinedClickable(interactionSource = chipInteraction, indication = chipIndication, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel),
            ).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = fg); Spacer(Modifier.width(6.dp)) }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * NOCT v3.0 Naked Typographic Horizon Primary Tabs:
 * - Zero rounded pill background or border.
 * - Pure `14.5.sp` typography (`#FFFFFF` SemiBold active / `#767682` Medium inactive).
 * - `1.5.dp` pure-white horizontal underline `6.dp` below text with damped spring glide.
 * - Guaranteed `48.dp` touch target height and subtle `4.dp` rectangular ripple (`white @ 8%`).
 */
@Composable
fun <T> ChipRow(
    options: List<T>,
    selected: (T) -> Boolean,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
    onSelect: (T) -> Unit,
) {
    val rowState = rememberLazyListState()
    val selectedIndex = options.indexOfFirst(selected)
    val reduceMotion = com.prism.music.ui.theme.LocalAppSettings.current.reduceMotion
    LaunchedEffect(selectedIndex, options.size) {
        if (selectedIndex >= 0) {
            rowState.animateScrollToItem((selectedIndex - 1).coerceAtLeast(0))
        }
    }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        state = rowState,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(options.size) { i ->
            val o = options[i]
            val isSelected = selected(o)
            val fg by animateColorAsState(
                targetValue = if (isSelected) Color.White else Color(0xFF767682),
                animationSpec = if (reduceMotion) snap() else tween(160),
                label = "tabFg",
            )
            val underlineFraction by animateFloatAsState(
                targetValue = if (isSelected) 1f else 0f,
                animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.8f, stiffness = 400f),
                label = "tabUnderline",
            )
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            Box(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (pressed) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                    .semantics { this.selected = isSelected }
                    .clickable(interactionSource = interaction, indication = null) { onSelect(o) }
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = label(o),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 14.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .height(1.5.dp)
                            .width(24.dp)
                            .graphicsLayer {
                                scaleX = underlineFraction.coerceIn(0f, 1f)
                                alpha = underlineFraction.coerceIn(0f, 1f)
                            }
                            .background(Color.White),
                    )
                }
            }
        }
    }
}

/**
 * NOCT v3.0 Secondary Typographic Sort Tabs (`12.5.sp`, zero underline, `3.dp` pure-white leading dot
 * + luminance contrast `#FFFFFF` vs `#686874`). Guaranteed `48.dp` touch target height.
 */
@Composable
fun <T> SecondarySortRow(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
    onSelect: (T) -> Unit,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(options.size) { i ->
            val o = options[i]
            val isSelected = o == selected
            val fg by animateColorAsState(
                targetValue = if (isSelected) Color.White else Color(0xFF686874),
                animationSpec = tween(150),
                label = "sortFg",
            )
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            Row(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (pressed) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                    .semantics { this.selected = isSelected }
                    .clickable(interactionSource = interaction, indication = null) { onSelect(o) }
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (isSelected) {
                    Box(
                        Modifier
                            .size(3.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                    )
                }
                Text(
                    text = label(o),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.5.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** NOCT v3.0 precision hardware segmented control: 6.dp outer track (#141417), 2.dp concentric padding, 4.dp sliding indicator (#26262F). */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    if (options.isEmpty()) return
    val settings = com.prism.music.ui.theme.LocalAppSettings.current
    val reduceMotion = settings.reduceMotion
    val selectedIdx = options.indexOf(selected).coerceAtLeast(0)
    val capsuleState = rememberLiquidCapsuleState(
        selectedIndex = selectedIdx,
        slotCount = options.size,
        reduceMotion = reduceMotion,
    )
    val outerShape = RoundedCornerShape(6.dp)
    val innerShape = RoundedCornerShape(4.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(outerShape)
            .background(ObsidianColors.SurfaceLevel1)
            .obsidianSpecularStroke(outerShape, ObsidianStrokeTier.LEVEL_1)
            .padding(2.dp)
            .liquidCapsuleContainer(capsuleState),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .liquidSlidingCapsule(
                    state = capsuleState,
                    reduceMotion = reduceMotion,
                )
                .clip(innerShape)
                .background(Color(0xFF26262F))
                .obsidianSpecularStroke(innerShape, ObsidianStrokeTier.Level2),
        )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            options.forEachIndexed { idx, o ->
                val on = o == selected
                val fg by animateColorAsState(
                    if (on) ObsidianColors.TextPrimary else ObsidianColors.TextSecondary,
                    tween(160),
                    label = "segInk",
                )
                val segInteraction = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .liquidCapsuleSlot(capsuleState, idx)
                        .clip(innerShape)
                        .semantics { this.selected = on }
                        .clickable(interactionSource = segInteraction, indication = null) { onSelect(o) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(o),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = fg,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }
        }
    }
}

/** Choices that wrap onto more lines when there are many. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceFlow(options: List<T>, selected: (T) -> Boolean, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> PrismChip(selected(o), { onSelect(o) }, label(o)) }
    }
}

/** Main-tab English Technical Mono eyebrow (`10.sp`, `+0.14.em`, `white @ 0.35f`) anchored above display titles. */
@Composable
fun ObsidianTabEyebrow(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = if (LocalIsDark.current) Color.White.copy(alpha = 0.35f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = com.prism.music.ui.theme.obsidian.ObsidianTheme.typography.technicalMicro.copy(
            fontSize = 10.sp,
            lineHeight = 13.sp,
            letterSpacing = 0.14.em,
        ),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * A small eyebrow label over a group: Technical Mono (`10.5.sp`, `+0.10.em`, `white @ 0.42f`, `tnum`)
 * for pure Latin/ASCII strings, and clean sans-serif for Korean/CJK strings.
 */
@Composable
fun Eyebrow(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = if (LocalIsDark.current) ObsidianColors.TechnicalMicroInk else MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val pureMono = com.prism.music.ui.theme.obsidian.ObsidianTypography.isPureTechnicalMonoText(text)
    Text(
        if (pureMono) text.uppercase() else text,
        modifier,
        style = com.prism.music.ui.theme.obsidian.ObsidianTheme.typography.microStyleFor(text),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
