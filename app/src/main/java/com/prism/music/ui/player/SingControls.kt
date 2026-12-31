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
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import com.prism.music.ui.theme.rememberHaptics

private val SING_BUTTON = 48.dp
private val NOCT_POPUP_BG = Color(0xFF18181E)
private val NOCT_POPUP_ACTIVE_BG = Color(0xFF26262F)
private val NOCT_LYRICS_ACTION_INK = Color(0xFFC8C8D2)

/**
 * The buttons under the open lyrics: borderless architectural typographic actions separated by
 * hairline vertical rules (`AI 해석 | 표시 | 번역`), plus optional lyrics source switcher.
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

    @Composable
    fun ActionHairline() {
        Box(
            Modifier
                .width(0.5.dp)
                .height(14.dp)
                .background(Color.White.copy(alpha = 0.14f)),
        )
    }

    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (source) Arrangement.spacedBy(2.dp) else Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
    ) {
        var needsDivider = false
        if (source) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                LyricsSourceButton(state, onChangeSource)
            }
            needsDivider = true
        }
        if (canAnalyze) {
            if (needsDivider) ActionHairline()
            LyricsAnalyzeButton {
                if (onAnalyze != null) onAnalyze() else localShowAnalysis = true
            }
            needsDivider = true
        }
        if (hasLyrics) {
            if (needsDivider) ActionHairline()
            LyricsDisplayMenuButton(
                mode = displayMode,
                onSelect = { selected ->
                    com.prism.music.custom.CustomSettings.setLyricsDisplayMode(context, selected)
                    if (selected.showsTranslation != settings.lyrics.translate) {
                        c.settings.setLyricsTranslate(selected.showsTranslation)
                    }
                },
            )
            needsDivider = true
        }
        if (canRetranslateAi) {
            if (needsDivider) ActionHairline()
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
    val haptics = rememberHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    val isAccentMode = mode == com.prism.music.custom.LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION
    val ink = if (menuOpen || isAccentMode) Color.White else NOCT_LYRICS_ACTION_INK
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box {
        Row(
            modifier = with(com.prism.music.custom.CustomLiquidGlass) {
                Modifier.liquidGlassPress(interaction, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
            }
                .height(SING_BUTTON)
                .clip(RoundedCornerShape(4.dp))
                .clickable(
                    interactionSource = interaction,
                    indication = androidx.compose.foundation.LocalIndication.current,
                    onClickLabel = com.prism.music.trBi("가사 표시 모드 선택", "Select lyrics display mode"),
                ) {
                    haptics.tick()
                    menuOpen = true
                }
                .padding(horizontal = 10.dp)
                .testTag("lyrics_display_menu_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = PrismIcons.Visible,
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = com.prism.music.trBi("표시", "Display"),
                style = MaterialTheme.typography.labelLarge,
                color = ink,
                maxLines = 1,
            )
            Icon(
                imageVector = PrismIcons.ChevronDown,
                contentDescription = null,
                tint = ink.copy(alpha = 0.65f),
                modifier = Modifier.size(14.dp),
            )
        }
        if (menuOpen) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val risePx = with(density) { (SING_BUTTON + 6.dp).roundToPx() }
            androidx.compose.ui.window.Popup(
                alignment = Alignment.BottomCenter,
                offset = androidx.compose.ui.unit.IntOffset(0, -risePx),
                onDismissRequest = { menuOpen = false },
                properties = androidx.compose.ui.window.PopupProperties(focusable = true),
            ) {
                val popupShape = RoundedCornerShape(6.dp)
                val itemShape = RoundedCornerShape(4.dp)
                val itemRipple = androidx.compose.foundation.LocalIndication.current
                Column(
                    modifier = Modifier
                        .widthIn(min = 216.dp)
                        .clip(popupShape)
                        .background(NOCT_POPUP_BG, popupShape)
                        .obsidianSpecularStroke(popupShape, ObsidianStrokeTier.Level2)
                        .padding(2.dp)
                        .testTag("lyrics_display_glass_menu"),
                ) {
                    val entries = com.prism.music.custom.LyricsDisplayMode.entries
                    entries.forEachIndexed { index, option ->
                        val selected = option == mode
                        if (index > 0) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp)
                                    .height(0.5.dp)
                                    .background(Color.White.copy(alpha = 0.08f)),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(itemShape)
                                .background(if (selected) NOCT_POPUP_ACTIVE_BG else Color.Transparent, itemShape)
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
                                    color = Color.White.copy(alpha = if (selected) 0.98f else 0.88f),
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

@Composable
private fun LyricsTranslateMenuButton(
    refining: Boolean,
    onRefine: () -> Unit,
    onRetranslate: () -> Unit,
) {
    val haptics = rememberHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    val ink = if (refining || menuOpen) Color.White else NOCT_LYRICS_ACTION_INK
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box {
        Row(
            modifier = with(com.prism.music.custom.CustomLiquidGlass) {
                Modifier.liquidGlassPress(interaction, enabled = !refining, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
            }
                .height(SING_BUTTON)
                .clip(RoundedCornerShape(4.dp))
                .clickable(
                    interactionSource = interaction,
                    indication = androidx.compose.foundation.LocalIndication.current,
                    enabled = !refining,
                    onClickLabel = com.prism.music.trBi("AI 가사 번역 옵션", "AI lyrics translation options"),
                ) {
                    haptics.tick()
                    menuOpen = true
                }
                .padding(horizontal = 10.dp)
                .testTag("lyrics_translate_menu_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (refining) {
                com.prism.music.ui.components.PrismSpinner(Modifier.size(14.dp), stroke = 1.8.dp)
            } else {
                Icon(
                    imageVector = PrismIcons.Translate,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = if (refining) com.prism.music.trBi("개선 중", "Refining") else com.prism.music.trBi("번역", "Translate"),
                style = MaterialTheme.typography.labelLarge,
                color = ink,
                maxLines = 1,
            )
            if (!refining) {
                Icon(
                    imageVector = PrismIcons.ChevronDown,
                    contentDescription = null,
                    tint = ink.copy(alpha = 0.65f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        if (menuOpen) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val risePx = with(density) { (SING_BUTTON + 6.dp).roundToPx() }
            androidx.compose.ui.window.Popup(
                alignment = Alignment.BottomEnd,
                offset = androidx.compose.ui.unit.IntOffset(0, -risePx),
                onDismissRequest = { menuOpen = false },
                properties = androidx.compose.ui.window.PopupProperties(focusable = true),
            ) {
                val popupShape = RoundedCornerShape(6.dp)
                val itemShape = RoundedCornerShape(4.dp)
                val itemRipple = androidx.compose.foundation.LocalIndication.current
                Column(
                    modifier = Modifier
                        .widthIn(min = 192.dp)
                        .clip(popupShape)
                        .background(NOCT_POPUP_BG, popupShape)
                        .obsidianSpecularStroke(popupShape, ObsidianStrokeTier.Level2)
                        .padding(2.dp)
                        .testTag("lyrics_translate_glass_menu"),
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
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                            .height(0.5.dp)
                            .background(Color.White.copy(alpha = 0.08f)),
                    )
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

@Composable
private fun LyricsAnalyzeButton(onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        modifier = with(com.prism.music.custom.CustomLiquidGlass) {
            Modifier.liquidGlassPress(interaction, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
        }
            .height(SING_BUTTON)
            .clip(RoundedCornerShape(4.dp))
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClickLabel = com.prism.music.trBi("AI 가사 해석", "AI Lyrics Analysis"),
            ) { haptics.tick(); onClick() }
            .padding(horizontal = 10.dp)
            .testTag("lyrics_ai_analyze_button"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = com.prism.music.custom.CustomCommentIcons.Sparkle,
            contentDescription = null,
            tint = NOCT_LYRICS_ACTION_INK,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = com.prism.music.trBi("AI 해석", "AI Insights"),
            style = MaterialTheme.typography.labelLarge,
            color = NOCT_LYRICS_ACTION_INK,
            maxLines = 1,
        )
    }
}

/**
 * Where the lyrics come from, as a sleek borderless typographic trigger of Sing's height.
 */
@Composable
fun LyricsSourceButton(state: LyricsState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val lyrics = state.lyrics
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        modifier = with(com.prism.music.custom.CustomLiquidGlass) {
            modifier.liquidGlassPress(interaction, scaleDown = com.prism.music.custom.LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
        }
            .height(SING_BUTTON)
            .clip(RoundedCornerShape(4.dp))
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClickLabel = tr(R.string.change_lyrics_source),
            ) { haptics.tick(); onClick() }
            .padding(horizontal = 8.dp)
            .testTag("lyricsSourceButton"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.loading) com.prism.music.ui.components.PrismSpinner(Modifier.size(15.dp), stroke = 2.dp)
        else Icon(PrismIcons.Lyrics, null, tint = NOCT_LYRICS_ACTION_INK, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            when {
                state.loading -> tr(R.string.looking_for_lyrics)
                lyrics == null -> tr(R.string.no_lyrics_found)
                else -> lyrics.sourceLabelOverride ?: lyrics.source.label
            },
            style = MaterialTheme.typography.labelLarge, color = NOCT_LYRICS_ACTION_INK,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
        if (lyrics?.wordSynced == true && !state.loading) Text(
            tr(R.string.karaoke).trimStart(), style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.50f),
            maxLines = 1, modifier = Modifier.padding(start = 5.dp),
        )
        Icon(PrismIcons.ChevronDown, null, Modifier.padding(start = 4.dp).size(14.dp), tint = Color.White.copy(alpha = 0.50f))
    }
}

