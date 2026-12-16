package com.prism.music.custom

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.trBi
import com.prism.music.ui.screens.settings.PickCardsRow
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke

object CustomAppIconUi {

    /**
     * 안드로이드 적응형 아이콘(108dp 규격)의 레이어를 1.5배 스케일링하여
     * 72dp 세이프존을 squircle 형태로 미리보기 렌더링
     */
    @Composable
    fun AdaptiveIconPreview(
        preset: CustomAppIconPreset,
        size: Dp = 56.dp,
        modifier: Modifier = Modifier,
    ) {
        Box(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(size / 3.8f))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(size / 3.8f),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(preset.backgroundRes),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.5f),
            )
            Image(
                painter = painterResource(preset.foregroundRes),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.5f),
            )
        }
    }

    /**
     * 설정 화면에 표시되는 앱 이름(NOCT / YT Music) 및 앱 아이콘(2종) 선택 섹션
     */
    @Composable
    fun CustomAppIconSection(modifier: Modifier = Modifier) {
        val context = LocalContext.current
        val currentPreset by CustomAppIconHelper.currentPresetFlow.collectAsState()
        val currentBrand by CustomAppIconHelper.currentBrandFlow.collectAsState()

        LaunchedEffect(Unit) {
            CustomAppIconHelper.init(context)
        }

        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        ) {
            // 1. 앱 이름 선택 (NOCT 시그니처 기본 / YT Music)
            SectionHeader(
                title = trBi("앱 이름", "App name"),
                subtitle = trBi("앱 이름과 앱 내 표시 문구를 선택하세요", "Choose the app name and in-app branding"),
                badge = currentBrand.label,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppBrandName.entries.forEach { brand ->
                    val isSelected = brand == currentBrand
                    AppBrandCard(
                        brand = brand,
                        isSelected = isSelected,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (!isSelected) {
                                CustomAppIconHelper.setAppBrand(context, brand)
                            }
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 2. 앱 아이콘 선택 (기본 NOCT Obsidian / YT Music 2종)
            SectionHeader(
                title = trBi("앱 아이콘", "App icon"),
                subtitle = trBi("홈 화면 런처 아이콘을 선택하세요 (탭하여 즉시 적용)", "Choose your home screen launcher icon (tap to apply)"),
                badge = currentPreset.title,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CustomAppIconPreset.entries.forEach { preset ->
                    val isSelected = preset == currentPreset
                    AppIconCard(
                        preset = preset,
                        isSelected = isSelected,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (!isSelected) {
                                CustomAppIconHelper.setAppIcon(context, preset)
                            }
                        },
                    )
                }
            }
        }
    }

    @Composable
    private fun SectionHeader(
        title: String,
        subtitle: String,
        badge: String,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Box(
                modifier = Modifier
                    .clip(com.prism.music.ui.theme.AppCorners.Pill)
                    .background(ObsidianColors.SurfaceLevel2)
                    .obsidianSpecularStroke(com.prism.music.ui.theme.AppCorners.Pill, ObsidianStrokeTier.Level2)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFD4D4DC),
                )
            }
        }
    }

    @Composable
    private fun ObsidianSelectedCheckBadge(modifier: Modifier = Modifier) {
        Box(
            modifier = modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(ObsidianColors.Canvas)
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "✓",
                color = Color.White,
                fontSize = 10.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }

    @Composable
    private fun AppBrandCard(
        brand: AppBrandName,
        isSelected: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
    ) {
        val cardShape = com.prism.music.ui.theme.AppCorners.MediumShape
        val cardBg = if (isSelected) Color(0xFF1B1B22) else ObsidianColors.SurfaceLevel1

        Box(
            modifier = modifier
                .clip(cardShape)
                .background(cardBg)
                .then(
                    if (isSelected) {
                        Modifier.border(1.25.dp, Color.White.copy(alpha = 0.80f), cardShape)
                    } else {
                        Modifier.obsidianSpecularStroke(cardShape, ObsidianStrokeTier.Level1)
                    },
                )
                .clickable(onClick = onClick),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp, horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = brand.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) Color.White else Color(0xFFE4E4EA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = if (brand == AppBrandName.NOCT) {
                        if (isSelected) trBi("시그니처 · 적용됨", "Signature · Active") else trBi("시그니처 · 탭하여 변경", "Signature · Tap to switch")
                    } else {
                        if (isSelected) trBi("적용됨", "Active") else trBi("탭하여 변경", "Tap to switch")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) Color(0xFFD4D4DC) else ObsidianColors.TextSecondary,
                    fontSize = 10.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (isSelected) {
                ObsidianSelectedCheckBadge(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 8.dp),
                )
            }
        }
    }

    @Composable
    private fun AppIconCard(
        preset: CustomAppIconPreset,
        isSelected: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
    ) {
        val cardShape = com.prism.music.ui.theme.AppCorners.MediumShape
        val cardBg = if (isSelected) Color(0xFF1B1B22) else ObsidianColors.SurfaceLevel1

        Box(
            modifier = modifier
                .clip(cardShape)
                .background(cardBg)
                .then(
                    if (isSelected) {
                        Modifier.border(1.25.dp, Color.White.copy(alpha = 0.80f), cardShape)
                    } else {
                        Modifier.obsidianSpecularStroke(cardShape, ObsidianStrokeTier.Level1)
                    },
                )
                .clickable(onClick = onClick),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp, horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AdaptiveIconPreview(preset = preset, size = 58.dp)

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = preset.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) Color.White else Color(0xFFE4E4EA),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Text(
                    text = if (preset == CustomAppIconPreset.NOCT_OBSIDIAN) {
                        if (isSelected) trBi("기본 · 적용됨", "Default · Active") else trBi("기본 · 탭하여 변경", "Default · Tap to switch")
                    } else {
                        if (isSelected) trBi("적용됨", "Active") else trBi("탭하여 변경", "Tap to switch")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) Color(0xFFD4D4DC) else ObsidianColors.TextSecondary,
                    fontSize = 10.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (isSelected) {
                ObsidianSelectedCheckBadge(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 8.dp),
                )
            }
        }
    }

    /**
     * PickCardsRow 호환 버전 (모달 바텀시트 형태)
     */
    @Composable
    fun CustomAppIconPickCardsRow() {
        val context = LocalContext.current
        val currentPreset by CustomAppIconHelper.currentPresetFlow.collectAsState()

        LaunchedEffect(Unit) {
            CustomAppIconHelper.init(context)
        }

        PickCardsRow(
            title = trBi("앱 아이콘 변경", "Change app icon"),
            options = CustomAppIconPreset.entries,
            selected = currentPreset,
            label = { it.title },
            info = trBi(
                "런처 홈 화면에 표시되는 앱 아이콘을 변경합니다. 런처에 따라 변경 반영에 수 초가 걸릴 수 있습니다.",
                "Changes the launcher icon shown on your home screen. Depending on your launcher, this may take a few seconds to update.",
            ),
            columns = 2,
            thumbnail = { AdaptiveIconPreview(it, 30.dp) },
            onPick = { CustomAppIconHelper.setAppIcon(context, it) },
        ) { preset ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                AdaptiveIconPreview(preset, 60.dp)
            }
        }
    }
}
