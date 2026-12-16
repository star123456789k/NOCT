package com.prism.music.custom

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.prism.music.ui.theme.obsidian.NoctLoadingRing
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.trBi
import com.prism.music.ui.components.ColorPickerSheet
import com.prism.music.ui.components.PrismChip
import com.prism.music.ui.components.PrismSwitch
import com.prism.music.ui.components.PrismTextButton
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianFonts
import com.prism.music.ui.theme.obsidian.ObsidianPill
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.ObsidianTextField
import com.prism.music.ui.theme.obsidian.ObsidianTheme
import com.prism.music.ui.theme.obsidian.concentricShape
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Offset Ring geometry for Aesthetic Cover Studio preset & color swatch selection. */
internal val COVER_STUDIO_OFFSET_RING_WIDTH = 1.5.dp
internal val COVER_STUDIO_OFFSET_RING_GAP = 2.dp
internal val COVER_STUDIO_PRESET_OUTER_RADIUS = 17.5.dp

private enum class CustomColorSlot(private val labelKo: String, private val labelEn: String) {
    BG("배경", "BG"),
    PRIMARY("메인", "Main"),
    SECONDARY("보조", "Sub"),
    ACCENT("포인트", "Accent");

    val label: String get() = trBi(labelKo, labelEn)
}

private val SUBTITLE_PRESETS = listOf("", "PLAYLIST", "FAVORITES", "CHILL", "DRIVE", "NIGHT", "ESSENTIALS")

/**
 * Apple Music 스타일 에스테틱 플레이리스트 커버 스튜디오 시트.
 * 12종 그래픽 스타일 × 14종 큐레이션 팔레트(+ 4색 직접 커스텀) × 구도 변주 × 타이포그래피를
 * 실시간 미리보기로 조합해 [CoverSpec]과 1200×1200 썸네일/히어로 분리 비트맵으로 저장합니다.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AestheticCoverStudioSheet(
    key: String,
    initialTitle: String,
    onDismiss: () -> Unit,
) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var config by remember(key) {
        val existing = c.covers.coverSpec(key)?.toConfig()
        mutableStateOf(
            existing ?: AestheticCoverConfig(
                style = AestheticCoverStyle.AURA_MESH,
                palette = AESTHETIC_PALETTES.first(),
                title = initialTitle.take(60),
                subtitle = "",
                placement = CoverTitlePlacement.TOP_LEFT,
                grain = true,
                variantSeed = kotlin.math.abs(key.hashCode()) % 12,
            ),
        )
    }
    var pickingSlot by remember { mutableStateOf<CustomColorSlot?>(null) }
    var saving by remember { mutableStateOf(false) }

    val hasCustomColors = config.customBgDeep != null ||
        config.customPrimary != null ||
        config.customSecondary != null ||
        config.customAccent != null

    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    PauseBackgroundEffectsWhileOpen()
    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = sheetState,
        containerColor = Color.Transparent,
        contentColor = ObsidianColors.TextPrimary,
        tonalElevation = 0.dp,
        scrimColor = CustomLiquidGlass.readingSheetScrimColor(),
        shape = sheetShape,
        dragHandle = null,
    ) {
        CustomLiquidGlass.ApplyModalWindowBlur()
        Column(
            Modifier
                .fillMaxWidth()
                .clip(sheetShape)
                .background(ObsidianColors.SurfaceLevel1)
                .obsidianSpecularStroke(sheetShape, ObsidianStrokeTier.FloatingGlass)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CustomLiquidGlass.GlassDragHandle()
            }

            // 상단 타이틀 + 랜덤 / 구도 변주 버튼
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        trBi("에스테틱 커버 스튜디오", "Aesthetic Cover Studio"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = ObsidianColors.TextPrimary,
                    )
                    Text(
                        "${config.style.label} · ${config.style.desc}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ObsidianColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StudioMiniPill(
                    icon = PrismIcons.Refresh,
                    label = trBi("구도", "Layout"),
                ) {
                    config = config.copy(variantSeed = (config.variantSeed + 1) % 99)
                }
                Spacer(Modifier.width(6.dp))
                StudioMiniPill(
                    icon = PrismIcons.Shuffle,
                    label = trBi("랜덤", "Random"),
                ) {
                    val styles = AestheticCoverStyle.entries
                    val nextStyle = styles[Random.nextInt(styles.size)]
                    val nextPalette = AESTHETIC_PALETTES[Random.nextInt(AESTHETIC_PALETTES.size)]
                    config = config.copy(
                        style = nextStyle,
                        palette = nextPalette,
                        customBgDeep = null,
                        customPrimary = null,
                        customSecondary = null,
                        customAccent = null,
                        variantSeed = Random.nextInt(1, 99),
                    )
                }
            }

            // 실시간 대형 커버 미리보기
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                val previewShape = RoundedCornerShape(20.dp)
                Canvas(
                    Modifier
                        .size(228.dp)
                        .shadow(18.dp, previewShape, ambientColor = config.primaryColor.copy(alpha = 0.45f), spotColor = config.primaryColor.copy(alpha = 0.45f))
                        .clip(previewShape)
                        .obsidianSpecularStroke(previewShape, ObsidianStrokeTier.Level2),
                ) {
                    drawAestheticCover(config, measurer, drawTypography = true)
                }
            }

            // 1. 그래픽 스타일 선택 (12종 실시간 썸네일 · Offset Ring)
            SectionLabel(trBi("그래픽 종류 (12종)", "Artwork styles (12)"))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(AestheticCoverStyle.entries, key = { it.name }) { style ->
                    val selected = config.style == style
                    val thumbConfig = remember(style, config.palette, config.customBgDeep, config.customPrimary, config.customSecondary, config.customAccent, config.variantSeed) {
                        config.copy(style = style, grain = false, placement = CoverTitlePlacement.NONE)
                    }
                    val ringPadding = COVER_STUDIO_OFFSET_RING_WIDTH + COVER_STUDIO_OFFSET_RING_GAP
                    val outerShape = RoundedCornerShape(COVER_STUDIO_PRESET_OUTER_RADIUS)
                    val gapShape = concentricShape(COVER_STUDIO_PRESET_OUTER_RADIUS, COVER_STUDIO_OFFSET_RING_WIDTH)
                    val innerShape = concentricShape(COVER_STUDIO_PRESET_OUTER_RADIUS, ringPadding)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(80.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { config = config.copy(style = style) }
                            .padding(vertical = 2.dp),
                    ) {
                        Box(
                            Modifier
                                .size(76.dp)
                                .then(
                                    if (selected) {
                                        Modifier
                                            .border(COVER_STUDIO_OFFSET_RING_WIDTH, ObsidianColors.AnchorFill, outerShape)
                                            .padding(COVER_STUDIO_OFFSET_RING_WIDTH)
                                            .background(ObsidianColors.Canvas, gapShape)
                                            .padding(COVER_STUDIO_OFFSET_RING_GAP)
                                    } else {
                                        Modifier.padding(ringPadding)
                                    },
                                )
                                .clip(innerShape)
                                .then(
                                    if (!selected) Modifier.obsidianSpecularStroke(innerShape, ObsidianStrokeTier.Level1)
                                    else Modifier,
                                ),
                        ) {
                            Canvas(Modifier.fillMaxSize()) {
                                drawAestheticCover(thumbConfig, textMeasurer = null, drawTypography = false)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            style.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) ObsidianColors.TextPrimary else ObsidianColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // 2. 색상 팔레트 선택 (14종 스튜디오 팔레트 · Offset Ring)
            SectionLabel(trBi("색상 테마 (14종)", "Color themes (14)"))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(AESTHETIC_PALETTES, key = { it.id }) { pal ->
                    val selected = config.palette.id == pal.id && !hasCustomColors
                    val ringPadding = COVER_STUDIO_OFFSET_RING_WIDTH + COVER_STUDIO_OFFSET_RING_GAP
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(66.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                config = config.copy(
                                    palette = pal,
                                    customBgDeep = null,
                                    customPrimary = null,
                                    customSecondary = null,
                                    customAccent = null,
                                )
                            }
                            .padding(vertical = 2.dp),
                    ) {
                        Box(
                            Modifier
                                .size(52.dp)
                                .then(
                                    if (selected) {
                                        Modifier
                                            .border(COVER_STUDIO_OFFSET_RING_WIDTH, ObsidianColors.AnchorFill, CircleShape)
                                            .padding(COVER_STUDIO_OFFSET_RING_WIDTH)
                                            .background(ObsidianColors.Canvas, CircleShape)
                                            .padding(COVER_STUDIO_OFFSET_RING_GAP)
                                    } else {
                                        Modifier.padding(ringPadding)
                                    },
                                )
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(pal.bgDeep), Color(pal.primary), Color(pal.secondary), Color(pal.accent)),
                                    ),
                                )
                                .then(
                                    if (!selected) Modifier.obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level1)
                                    else Modifier,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    PrismIcons.Check,
                                    contentDescription = null,
                                    tint = if (pal.lightMode) Color(0xFF181420) else Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            pal.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) ObsidianColors.TextPrimary else ObsidianColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // 3. 세부 색상 직접 지정
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    trBi("색상 미세 조정", "Fine-tune colors"),
                    style = MaterialTheme.typography.labelLarge,
                    color = ObsidianColors.TextSecondary,
                )
                if (hasCustomColors) {
                    Text(
                        trBi("팔레트로 복원", "Reset to palette"),
                        style = MaterialTheme.typography.labelMedium,
                        color = ObsidianColors.TextPrimary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                config = config.copy(
                                    customBgDeep = null,
                                    customPrimary = null,
                                    customSecondary = null,
                                    customAccent = null,
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CustomColorChip(CustomColorSlot.BG.label, config.bgColor, Modifier.weight(1f)) { pickingSlot = CustomColorSlot.BG }
                CustomColorChip(CustomColorSlot.PRIMARY.label, config.primaryColor, Modifier.weight(1f)) { pickingSlot = CustomColorSlot.PRIMARY }
                CustomColorChip(CustomColorSlot.SECONDARY.label, config.secondaryColor, Modifier.weight(1f)) { pickingSlot = CustomColorSlot.SECONDARY }
                CustomColorChip(CustomColorSlot.ACCENT.label, config.accentColor, Modifier.weight(1f)) { pickingSlot = CustomColorSlot.ACCENT }
            }

            // 4. 제목 배치 & 텍스트 (ObsidianTextField · 외부 상단 라벨)
            SectionLabel(trBi("표지 텍스트 배치", "Cover text layout"))
            FlowRow(
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CoverTitlePlacement.entries.forEach { p ->
                    PrismChip(
                        selected = config.placement == p,
                        onClick = { config = config.copy(placement = p) },
                        label = p.label,
                    )
                }
            }

            if (config.placement != CoverTitlePlacement.NONE) {
                // 4-1. 에디토리얼 타이포그래피 프리셋 3종 (ObsidianPill Level 2 + 순백 앵커)
                SectionLabel(trBi("표지 폰트 프리셋", "Cover typography"))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(CoverFontPreset.entries, key = { it.name }) { preset ->
                        val selected = config.fontPreset == preset
                        val chipLabelStyle = when (preset) {
                            CoverFontPreset.GROTESK -> ObsidianTheme.typography.labelLarge
                            CoverFontPreset.EDITORIAL_SERIF -> ObsidianTheme.typography.labelLarge.copy(
                                fontFamily = ObsidianFonts.EditorialSerif,
                                fontWeight = FontWeight.Normal,
                            )
                            CoverFontPreset.TECHNICAL_MONO -> ObsidianTheme.typography.labelTabular.copy(
                                fontFamily = ObsidianFonts.TechnicalMono,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        ObsidianPill(
                            label = preset.label,
                            onClick = { config = config.copy(fontPreset = preset) },
                            selected = selected,
                            useHighContrastAnchor = true,
                            labelStyle = chipLabelStyle,
                            modifier = Modifier.testTag("cover_studio_font_${preset.name.lowercase()}"),
                        )
                    }
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = trBi("표지 제목", "Cover title"),
                        style = MaterialTheme.typography.labelMedium,
                        color = ObsidianColors.TextSecondary,
                        modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
                    )
                    ObsidianTextField(
                        value = config.title,
                        onValueChange = { config = config.copy(title = it.take(60)) },
                        placeholder = trBi("표지에 표시할 제목 입력", "Enter cover title"),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cover_studio_title_input"),
                    )
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = trBi("보조 라벨 (선택 · 예: PLAYLIST, 2026)", "Subtitle (optional · e.g. PLAYLIST, 2026)"),
                        style = MaterialTheme.typography.labelMedium,
                        color = ObsidianColors.TextSecondary,
                        modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
                    )
                    ObsidianTextField(
                        value = config.subtitle,
                        onValueChange = { config = config.copy(subtitle = it.take(28)) },
                        placeholder = trBi("예: PLAYLIST, 2026", "e.g. PLAYLIST, 2026"),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cover_studio_subtitle_input"),
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(SUBTITLE_PRESETS) { preset ->
                        val label = if (preset.isEmpty()) trBi("없음", "None") else preset
                        PrismChip(
                            selected = config.subtitle.equals(preset, ignoreCase = true),
                            onClick = { config = config.copy(subtitle = preset) },
                            label = label,
                        )
                    }
                }
            }

            // 5. 필름 그레인 질감 스위치
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { config = config.copy(grain = !config.grain) }
                    .padding(horizontal = 22.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        trBi("필름 그레인 질감", "Film grain texture"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ObsidianColors.TextPrimary,
                    )
                    Text(
                        trBi("은은한 무광 질감을 더해 그라데이션을 부드럽게 표현합니다", "Adds subtle matte texture for smoother studio gradients"),
                        style = MaterialTheme.typography.bodySmall,
                        color = ObsidianColors.TextSecondary,
                    )
                }
                Spacer(Modifier.width(12.dp))
                PrismSwitch(
                    checked = config.grain,
                    onCheckedChange = { config = config.copy(grain = it) },
                )
            }

            // 6. 하단 적용 / 취소 버튼
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrismTextButton(onClick = onDismiss, enabled = !saving) {
                    Text(trBi("취소", "Cancel"), color = ObsidianColors.TextSecondary)
                }
                Row(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(ObsidianColors.AnchorFill)
                        .clickable(enabled = !saving) {
                            if (saving) return@clickable
                            saving = true
                            val snapshot = config
                            val spec = CoverSpec.fromConfig(snapshot)
                            scope.launch {
                                val ok = runCatching {
                                    val (titledBmp, bgOnlyBmp) = withContext(Dispatchers.Default) {
                                        val titled = renderAestheticCoverBitmap(context, snapshot, px = 1200, drawTypography = true)
                                        val bgOnly = renderAestheticCoverBitmap(context, snapshot, px = 1200, drawTypography = false)
                                        titled to bgOnly
                                    }
                                    c.covers.useAestheticCover(key, spec, titledBmp, bgOnlyBmp)
                                }.getOrDefault(false)
                                saving = false
                                if (ok) {
                                    Toast.makeText(context, trBi("에스테틱 커버가 적용되었습니다", "Aesthetic cover applied"), Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                } else {
                                    Toast.makeText(context, trBi("커버 저장에 실패했습니다", "Failed to save cover"), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .padding(horizontal = 22.dp)
                        .testTag("cover_studio_apply_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (saving) {
                        NoctLoadingRing(
                            modifier = Modifier.size(16.dp),
                            color = ObsidianColors.AnchorInk,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = if (saving) trBi("생성 중...", "Rendering...") else trBi("이 커버 적용", "Apply cover"),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = ObsidianColors.AnchorInk,
                    )
                }
            }
        }
    }

    // 개별 색상 커스텀 피커
    pickingSlot?.let { slot ->
        val initialInt = when (slot) {
            CustomColorSlot.BG -> config.bgColor.toArgb()
            CustomColorSlot.PRIMARY -> config.primaryColor.toArgb()
            CustomColorSlot.SECONDARY -> config.secondaryColor.toArgb()
            CustomColorSlot.ACCENT -> config.accentColor.toArgb()
        }
        ColorPickerSheet(
            title = trBi("%s 색상 선택", "Pick %s color", slot.label),
            initial = initialInt,
            onDismiss = { pickingSlot = null },
        ) { picked ->
            config = when (slot) {
                CustomColorSlot.BG -> config.copy(customBgDeep = picked)
                CustomColorSlot.PRIMARY -> config.copy(customPrimary = picked)
                CustomColorSlot.SECONDARY -> config.copy(customSecondary = picked)
                CustomColorSlot.ACCENT -> config.copy(customAccent = picked)
            }
            pickingSlot = null
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = ObsidianColors.TextSecondary,
        modifier = Modifier.padding(start = 22.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun StudioMiniPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(ObsidianColors.SurfaceLevel2)
            .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(15.dp), tint = ObsidianColors.TextPrimary)
        Text(label, style = MaterialTheme.typography.labelMedium, color = ObsidianColors.TextPrimary)
    }
}

@Composable
private fun CustomColorChip(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val chipShape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .clip(chipShape)
            .background(ObsidianColors.SurfaceLevel2)
            .obsidianSpecularStroke(chipShape, ObsidianStrokeTier.Level2)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(color)
                .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level1),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = ObsidianColors.TextPrimary,
            maxLines = 1,
        )
    }
}
