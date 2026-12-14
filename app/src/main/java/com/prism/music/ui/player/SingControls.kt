package com.prism.music.ui.player

import com.prism.music.R
import com.prism.music.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.prism.music.data.model.Song
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.rememberHaptics

private val SING_BUTTON = 44.dp

/**
 * The buttons under the open lyrics: lyrics source (when enabled), AI analysis, display mode, and AI translation controls.
 */
@Composable
fun LyricsButtonsRow(
    song: Song,
    state: LyricsState,
    onChangeSource: () -> Unit,
    modifier: Modifier = Modifier,
    onAnalyze: (() -> Unit)? = null,
    onLyricsSize: (() -> Unit)? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = LocalContainer.current
    val settings = LocalAppSettings.current
    val source = settings.lyrics.sourceButton
    val hasLyrics = !song.isEpisode && state.lines.any { !it.isGap && it.text.isNotBlank() }
    val canAnalyze = hasLyrics
    val displayMode = com.prism.music.custom.CustomSettings.rememberLyricsDisplayMode()
    val aiConfigKey = com.prism.music.custom.CustomTranslationManager.rememberConfigKey()
    val canRetranslateAi = hasLyrics && displayMode.showsTranslation && remember(aiConfigKey) {
        com.prism.music.custom.CustomTranslationManager.isAiTranslationEnabled(context)
    }
    val refining = com.prism.music.custom.CustomTranslationManager.rememberIsRefining(song.id)
    var localShowAnalysis by remember(song.id) { mutableStateOf(false) }
    if (!source && !canAnalyze && !hasLyrics && !canRetranslateAi) return
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (source) Arrangement.spacedBy(6.dp) else Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (source) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                LyricsSourceButton(state, onChangeSource)
            }
        }
        if (canAnalyze) LyricsAnalyzeButton {
            if (onAnalyze != null) onAnalyze() else localShowAnalysis = true
        }
        if (hasLyrics) {
            LyricsDisplayMenuButton(
                mode = displayMode,
                onSelect = { selected ->
                    com.prism.music.custom.CustomSettings.setLyricsDisplayMode(context, selected)
                    if (selected.showsTranslation != settings.lyrics.translate) {
                        c.settings.setLyricsTranslate(selected.showsTranslation)
                    }
                },
            )
        }
        if (canRetranslateAi) {
            LyricsTranslateMenuButton(
                refining = refining,
                onRefine = {
                    val targetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
                    val texts = state.lines.map { l ->
                        if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
                    }
                    com.prism.music.custom.CustomTranslationManager.refineSongLyrics(
                        context = context,
                        http = c.http,
                        song = song,
                        lines = texts,
                        targetLang = targetLang,
                    )
                },
                onRetranslate = {
                    com.prism.music.custom.CustomTranslationManager.retranslateSongLyrics(context, song.id)
                },
            )
        }
    }
    if (onAnalyze == null && localShowAnalysis) {
        com.prism.music.custom.AiSongAnalysisSheet(
            song = song,
            lyricsLines = state.lines,
            onDismiss = { localShowAnalysis = false },
        )
    }
}

@Composable
private fun LyricsDisplayMenuButton(
    mode: com.prism.music.custom.LyricsDisplayMode,
    onSelect: (com.prism.music.custom.LyricsDisplayMode) -> Unit,
) {
    val shape = LocalUi.current.button
    val haptics = rememberHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    val isAccentMode = mode == com.prism.music.custom.LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box {
        com.prism.music.custom.CustomLiquidGlass.MediaGlassBox(
            modifier = with(com.prism.music.custom.CustomLiquidGlass) {
                Modifier.liquidGlassPress(interaction, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
            }
                .height(SING_BUTTON)
                .clip(shape)
                .clickable(interactionSource = interaction, indication = null, onClickLabel = com.prism.music.trBi("가사 표시 모드 선택", "Select lyrics display mode")) {
                    haptics.tick()
                    menuOpen = true
                }
                .testTag("lyrics_display_menu_button"),
            shape = shape,
            active = menuOpen || isAccentMode,
            elevation = 6.dp,
            fallbackBg = Color.White.copy(alpha = if (menuOpen || isAccentMode) 0.18f else 0.12f),
            fallbackBorder = Color.White.copy(alpha = if (menuOpen || isAccentMode) 0.28f else 0.20f),
        ) {
            Row(
                Modifier.padding(start = 11.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = PrismIcons.Visible,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = com.prism.music.trBi("표시", "Display"),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.94f),
                    maxLines = 1,
                )
                Icon(
                    imageVector = PrismIcons.ChevronDown,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        if (menuOpen) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val risePx = with(density) { (SING_BUTTON + 8.dp).roundToPx() }
            androidx.compose.ui.window.Popup(
                alignment = Alignment.BottomCenter,
                offset = androidx.compose.ui.unit.IntOffset(0, -risePx),
                onDismissRequest = { menuOpen = false },
                properties = androidx.compose.ui.window.PopupProperties(focusable = true),
            ) {
                val prismTokens = com.prism.music.custom.LocalPrismDesignTokens.current
                val prismSynthOn = prismTokens.isPrismSynth
                val popupShape = RoundedCornerShape(18.dp)
                val itemShape = RoundedCornerShape(com.prism.music.custom.CustomLiquidGlass.concentricRadius(18.dp, 6.dp))
                val itemRipple = if (prismSynthOn) com.prism.music.custom.rememberRefractiveRipple(bounded = true) else androidx.compose.foundation.LocalIndication.current
                com.prism.music.custom.CustomLiquidGlass.MediaGlassBox(
                    modifier = Modifier
                        .widthIn(min = 216.dp)
                        .testTag("lyrics_display_glass_menu"),
                    shape = popupShape,
                    active = prismSynthOn,
                    elevation = 12.dp,
                    fallbackBg = if (prismSynthOn) prismTokens.obsidianBaseColor.copy(alpha = 0.88f) else com.prism.music.custom.CustomLiquidGlass.recessedGlassFill(dark = true, alpha = 0.72f),
                    fallbackBorder = Color.White.copy(alpha = 0.24f),
                ) {
                    Column(
                        modifier = Modifier
                            .background(if (prismSynthOn) Color.Transparent else Color.Black.copy(alpha = 0.14f), popupShape)
                            .then(
                                if (prismSynthOn) {
                                    Modifier
                                } else {
                                    with(com.prism.music.custom.CustomLiquidGlass) {
                                        Modifier.specularGlassBorder(
                                            shape = popupShape,
                                            dark = true,
                                            width = 1.dp,
                                            elevated = true,
                                        )
                                    }
                                }
                            )
                            .padding(6.dp),
                    ) {
                        val entries = com.prism.music.custom.LyricsDisplayMode.entries
                        entries.forEachIndexed { index, option ->
                            val selected = option == mode
                            if (index > 0) {
                                if (prismSynthOn) {
                                    com.prism.music.custom.OpticalFiberDivider(horizontalPadding = 12.dp)
                                } else {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp)
                                            .height(0.6.dp)
                                            .background(Color.White.copy(alpha = 0.12f)),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .background(if (selected) Color.White.copy(alpha = if (prismSynthOn) 0.12f else 0.14f) else Color.Transparent, itemShape)
                                    .clickable(
                                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                        indication = itemRipple,
                                    ) {
                                        menuOpen = false
                                        haptics.tick()
                                        onSelect(option)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("lyrics_display_option_${option.name.lowercase()}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White.copy(alpha = if (selected) 0.98f else 0.90f),
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = option.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = if (selected) 0.72f else 0.56f),
                                        maxLines = 1,
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = PrismIcons.Check,
                                        contentDescription = com.prism.music.trBi("선택됨", "Selected"),
                                        tint = Color.White.copy(alpha = 0.95f),
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsTranslateMenuButton(
    refining: Boolean,
    onRefine: () -> Unit,
    onRetranslate: () -> Unit,
) {
    val shape = LocalUi.current.button
    val haptics = rememberHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box {
        com.prism.music.custom.CustomLiquidGlass.MediaGlassBox(
            modifier = with(com.prism.music.custom.CustomLiquidGlass) {
                Modifier.liquidGlassPress(interaction, enabled = !refining, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
            }
                .height(SING_BUTTON)
                .clip(shape)
                .clickable(interactionSource = interaction, indication = null, enabled = !refining, onClickLabel = com.prism.music.trBi("AI 가사 번역 옵션", "AI lyrics translation options")) {
                    haptics.tick()
                    menuOpen = true
                }
                .testTag("lyrics_translate_menu_button"),
            shape = shape,
            active = refining,
            elevation = 6.dp,
            fallbackBg = Color.White.copy(alpha = if (refining) 0.20f else 0.12f),
            fallbackBorder = Color.White.copy(alpha = if (refining) 0.30f else 0.20f),
        ) {
            Row(
                Modifier.padding(start = 12.dp, end = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (refining) {
                    com.prism.music.ui.components.PrismSpinner(Modifier.size(14.dp), stroke = 1.8.dp)
                } else {
                    Icon(
                        imageVector = PrismIcons.Translate,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(15.dp),
                    )
                }
                Text(
                    text = if (refining) com.prism.music.trBi("개선 중", "Refining") else com.prism.music.trBi("번역", "Translate"),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 1,
                )
                if (!refining) {
                    Icon(
                        imageVector = PrismIcons.ChevronDown,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        if (menuOpen) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val risePx = with(density) { (SING_BUTTON + 8.dp).roundToPx() }
            androidx.compose.ui.window.Popup(
                alignment = Alignment.BottomEnd,
                offset = androidx.compose.ui.unit.IntOffset(0, -risePx),
                onDismissRequest = { menuOpen = false },
                properties = androidx.compose.ui.window.PopupProperties(focusable = true),
            ) {
                val prismTokens = com.prism.music.custom.LocalPrismDesignTokens.current
                val prismSynthOn = prismTokens.isPrismSynth
                val popupShape = RoundedCornerShape(18.dp)
                val itemShape = RoundedCornerShape(com.prism.music.custom.CustomLiquidGlass.concentricRadius(18.dp, 6.dp))
                val itemRipple = if (prismSynthOn) com.prism.music.custom.rememberRefractiveRipple(bounded = true) else androidx.compose.foundation.LocalIndication.current
                com.prism.music.custom.CustomLiquidGlass.MediaGlassBox(
                    modifier = Modifier
                        .widthIn(min = 192.dp)
                        .testTag("lyrics_translate_glass_menu"),
                    shape = popupShape,
                    active = prismSynthOn,
                    elevation = 12.dp,
                    fallbackBg = if (prismSynthOn) prismTokens.obsidianBaseColor.copy(alpha = 0.88f) else com.prism.music.custom.CustomLiquidGlass.recessedGlassFill(dark = true, alpha = 0.70f),
                    fallbackBorder = Color.White.copy(alpha = 0.24f),
                ) {
                    Column(
                        modifier = Modifier
                            .background(if (prismSynthOn) Color.Transparent else Color.Black.copy(alpha = 0.14f), popupShape)
                            .then(
                                if (prismSynthOn) {
                                    Modifier
                                } else {
                                    with(com.prism.music.custom.CustomLiquidGlass) {
                                        Modifier.specularGlassBorder(
                                            shape = popupShape,
                                            dark = true,
                                            width = 1.dp,
                                            elevated = true,
                                        )
                                    }
                                }
                            )
                            .padding(6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(itemShape)
                                .clickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                    indication = itemRipple,
                                ) {
                                    menuOpen = false
                                    haptics.tick()
                                    onRefine()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(PrismIcons.Edit, null, tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(17.dp))
                            Text(
                                com.prism.music.trBi("AI 감성 번역 개선", "AI Poetic Refinement"),
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White.copy(alpha = 0.96f),
                                maxLines = 1,
                            )
                        }
                        if (prismSynthOn) {
                            com.prism.music.custom.OpticalFiberDivider(horizontalPadding = 12.dp)
                        } else {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .height(0.6.dp)
                                    .background(Color.White.copy(alpha = 0.12f)),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(itemShape)
                                .clickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                    indication = itemRipple,
                                ) {
                                    menuOpen = false
                                    haptics.tick()
                                    onRetranslate()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(PrismIcons.Refresh, null, tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(17.dp))
                            Text(
                                com.prism.music.trBi("가사 다시 번역", "Retranslate Lyrics"),
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White.copy(alpha = 0.92f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsAnalyzeButton(onClick: () -> Unit) {
    val shape = LocalUi.current.button
    val haptics = rememberHaptics()
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    com.prism.music.custom.CustomLiquidGlass.MediaGlassBox(
        modifier = with(com.prism.music.custom.CustomLiquidGlass) {
            Modifier.liquidGlassPress(interaction, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
        }
            .height(SING_BUTTON)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null, onClickLabel = com.prism.music.trBi("AI 가사 해석", "AI Lyrics Analysis")) { haptics.tick(); onClick() }
            .testTag("lyrics_ai_analyze_button"),
        shape = shape,
        elevation = 6.dp,
        fallbackBg = Color.White.copy(alpha = 0.12f),
        fallbackBorder = Color.White.copy(alpha = 0.20f),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = com.prism.music.custom.CustomCommentIcons.Sparkle,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.94f),
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = com.prism.music.trBi("AI 해석", "AI Insights"),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White.copy(alpha = 0.94f),
                maxLines = 1,
            )
        }
    }
}

/**
 * Where the lyrics come from, as a glass button of Sing's height and shape: the source (and "Karaoke" when the words
 * are timed), and a tap opens the Lyrics source sheet.
 */
@Composable
fun LyricsSourceButton(state: LyricsState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = LocalUi.current.button
    val haptics = rememberHaptics()
    val lyrics = state.lyrics
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    com.prism.music.custom.CustomLiquidGlass.MediaGlassBox(
        modifier = with(com.prism.music.custom.CustomLiquidGlass) {
            modifier.liquidGlassPress(interaction, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
        }
            .height(SING_BUTTON)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null, onClickLabel = tr(R.string.change_lyrics_source)) { haptics.tick(); onClick() }
            .testTag("lyricsSourceButton"),
        shape = shape,
        elevation = 6.dp,
        fallbackBg = Color.White.copy(alpha = 0.10f),
        fallbackBorder = Color.White.copy(alpha = 0.16f),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.loading) com.prism.music.ui.components.PrismSpinner(Modifier.size(16.dp), stroke = 2.dp)
            else Icon(PrismIcons.Lyrics, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    state.loading -> tr(R.string.looking_for_lyrics)
                    lyrics == null -> tr(R.string.no_lyrics_found)
                    else -> lyrics.sourceLabelOverride ?: lyrics.source.label
                },
                style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.85f),
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            // Timed word by word (" · Karaoke"), quieter than the source. Android drops the string's leading space, so the
            // gap is padding (it read "LyricsPlus· Karaoke" on the phone).
            if (lyrics?.wordSynced == true && !state.loading) Text(
                tr(R.string.karaoke).trimStart(), style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.55f),
                maxLines = 1, modifier = Modifier.padding(start = 5.dp),
            )
            Icon(PrismIcons.ChevronDown, null, Modifier.padding(start = 4.dp).size(16.dp), tint = Color.White.copy(alpha = 0.5f))
        }
    }
}

