package com.prism.music.ui.components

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.offline.Download
import com.prism.music.R
import com.prism.music.data.model.Song
import com.prism.music.playback.YouTubeVideoRegistry
import com.prism.music.tr
import com.prism.music.trBi
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianFonts
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import com.prism.music.ui.theme.obsidian.rememberNoctHaptics

/** Quality option row shown in [VideoQualityDownloadSheet] and [VideoStreamQualitySheet]. */
data class VideoQualityOption(
    val height: Int,
    val label: String,
    val detail: String,
)

internal fun videoDownloadQualityOptions(durationSec: Int): List<VideoQualityOption> = listOf(
    VideoQualityOption(
        height = 1080,
        label = "1080p",
        detail = trBi(
            "Full HD · 예상 약 %s",
            "Full HD · est. %s",
            YouTubeVideoRegistry.formatSizeCompact(YouTubeVideoRegistry.estimateVideoDownloadBytes(durationSec, 1080)),
        ),
    ),
    VideoQualityOption(
        height = 720,
        label = "720p",
        detail = trBi(
            "HD 균형 화질 · 예상 약 %s",
            "HD balanced · est. %s",
            YouTubeVideoRegistry.formatSizeCompact(YouTubeVideoRegistry.estimateVideoDownloadBytes(durationSec, 720)),
        ),
    ),
    VideoQualityOption(
        height = 480,
        label = "480p",
        detail = trBi(
            "SD 데이터 절약 · 예상 약 %s",
            "SD data saver · est. %s",
            YouTubeVideoRegistry.formatSizeCompact(YouTubeVideoRegistry.estimateVideoDownloadBytes(durationSec, 480)),
        ),
    ),
    VideoQualityOption(
        height = 360,
        label = "360p",
        detail = trBi(
            "저용량 · 예상 약 %s",
            "Compact · est. %s",
            YouTubeVideoRegistry.formatSizeCompact(YouTubeVideoRegistry.estimateVideoDownloadBytes(durationSec, 360)),
        ),
    ),
)

/**
 * Always-prompted Obsidian v2.0 sheet for picking offline video download quality (`1080p / 720p / 480p / 360p`),
 * supporting both single videos and batch downloads (e.g. Watch Later "모두 오프라인 저장").
 */
@Composable
fun VideoQualityDownloadSheet(
    songs: List<Song>,
    headerTitle: String? = null,
    youtubeOnly: Boolean = false,
    onDismiss: () -> Unit,
) {
    if (songs.isEmpty()) {
        onDismiss()
        return
    }
    val c = LocalContainer.current
    val haptics = rememberNoctHaptics()
    val videos by c.videoState.collectAsState()
    val single = songs.singleOrNull()
    val existing = single?.let { videos[it.id] }
    val savedHeight = single?.let { YouTubeVideoRegistry.downloadMaxHeightOf(it.id) }
    val totalDuration = remember(songs) { songs.sumOf { it.durationSec.takeIf { d -> d > 0 } ?: 240 } }
    val options = remember(totalDuration) { videoDownloadQualityOptions(totalDuration) }

    PrismSheet(onDismiss = onDismiss) { close ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 26.dp),
        ) {
            Text(
                text = "OFFLINE VIDEO QUALITY",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = ObsidianFonts.TechnicalMono,
                    letterSpacing = 1.4.sp,
                ),
                color = ObsidianColors.TechnicalMicroInk,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = headerTitle ?: trBi("오프라인 저장 화질 선택", "Choose video download quality"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = ObsidianColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (single != null) {
                    single.title
                } else {
                    trBi("동영상 %d개 · 선택한 화질 이하 최고 스트림으로 저장", "%d videos · saves best stream up to selected quality", songs.size)
                },
                style = MaterialTheme.typography.bodySmall,
                color = ObsidianColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { opt ->
                    val isRecommended = opt.height == 720
                    val isCurrentSaved = existing?.state == Download.STATE_COMPLETED && savedHeight == opt.height
                    val shape = RoundedCornerShape(14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (isCurrentSaved) ObsidianColors.SurfaceLevel3 else ObsidianColors.SurfaceLevel2)
                            .obsidianSpecularStroke(shape, ObsidianStrokeTier.Level2)
                            .clickable {
                                haptics.playlistAddedConfirm()
                                close {
                                    songs.forEach { s ->
                                        c.downloads.downloadVideo(
                                            song = s,
                                            maxHeight = opt.height,
                                            youtubeOnly = youtubeOnly || YouTubeVideoRegistry.isYouTubeOnly(s.id),
                                            replaceExisting = existing != null,
                                        )
                                    }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isRecommended) ObsidianColors.AnchorFill else ObsidianColors.SurfaceLevel3)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = opt.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = ObsidianFonts.TechnicalMono,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = if (isRecommended) ObsidianColors.AnchorInk else ObsidianColors.PureWhite,
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = opt.detail,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                    color = ObsidianColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (isCurrentSaved) {
                                Text(
                                    text = trBi("현재 저장된 화질", "Currently saved quality"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ObsidianColors.TextSecondary,
                                )
                            }
                        }
                        Icon(
                            imageVector = if (isCurrentSaved) PrismIcons.Check else PrismIcons.Download,
                            contentDescription = null,
                            tint = if (isCurrentSaved) ObsidianColors.PureWhite else ObsidianColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            if (single != null && existing != null) {
                Spacer(Modifier.height(12.dp))
                val removeShape = RoundedCornerShape(14.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(removeShape)
                        .background(ObsidianColors.SurfaceLevel1)
                        .obsidianSpecularStroke(removeShape, ObsidianStrokeTier.Level1)
                        .clickable {
                            close { c.downloads.removeVideo(single.id) }
                        }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = PrismIcons.Delete,
                        contentDescription = null,
                        tint = ObsidianColors.SemanticError,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        text = tr(R.string.remove_downloaded_video),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = ObsidianColors.SemanticError,
                    )
                }
            }
        }
    }
}

/**
 * Live streaming resolution switcher sheet for in-app MV / YouTube playback (`Auto / 1440p / 1080p / 720p / 480p / 360p`).
 */
@Composable
fun VideoStreamQualitySheet(
    videoId: String,
    currentOverride: Int?,
    defaultMaxHeight: Int,
    availableHeights: List<Int>,
    onPick: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberNoctHaptics()
    val presets = remember(availableHeights) {
        val base = if (availableHeights.isNotEmpty()) {
            availableHeights.filter { it in listOf(2160, 1440, 1080, 720, 480, 360, 240) }
                .ifEmpty { YouTubeVideoRegistry.LIVE_QUALITY_PRESETS }
        } else {
            YouTubeVideoRegistry.LIVE_QUALITY_PRESETS
        }
        base.distinct().sortedDescending()
    }

    PrismSheet(onDismiss = onDismiss) { close ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 26.dp),
        ) {
            Text(
                text = "VIDEO STREAM QUALITY",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = ObsidianFonts.TechnicalMono,
                    letterSpacing = 1.4.sp,
                ),
                color = ObsidianColors.TechnicalMicroInk,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = trBi("재생 화질 선택", "Video quality"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = ObsidianColors.TextPrimary,
            )
            Spacer(Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val autoSelected = currentOverride == null
                QualityChoiceRow(
                    title = trBi("자동 (설정값 %dp)", "Auto (Setting %dp)", defaultMaxHeight),
                    badge = "AUTO",
                    selected = autoSelected,
                    onClick = {
                        haptics.lyricMicroTap()
                        close { onPick(null) }
                    },
                )
                presets.forEach { h ->
                    val tag = when {
                        h >= 2160 -> "4K"
                        h >= 1440 -> "QHD"
                        h >= 1080 -> "FHD"
                        h >= 720 -> "HD"
                        else -> "SD"
                    }
                    QualityChoiceRow(
                        title = "${h}p",
                        badge = tag,
                        selected = currentOverride == h,
                        onClick = {
                            haptics.lyricMicroTap()
                            close { onPick(h) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun QualityChoiceRow(
    title: String,
    badge: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) ObsidianColors.SurfaceLevel3 else ObsidianColors.SurfaceLevel2)
            .obsidianSpecularStroke(shape, ObsidianStrokeTier.Level2)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) ObsidianColors.AnchorFill else ObsidianColors.SurfaceLevel1)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = ObsidianFonts.TechnicalMono,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = if (selected) ObsidianColors.AnchorInk else ObsidianColors.TextSecondary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) ObsidianColors.PureWhite else ObsidianColors.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.AnchorFill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PrismIcons.Check, null, tint = ObsidianColors.AnchorInk, modifier = Modifier.size(14.dp))
            }
        }
    }
}
