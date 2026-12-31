package com.prism.music.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.R
import com.prism.music.tr
import com.prism.music.ui.components.Eyebrow
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke

/**
 * What a Replay card shows: the year so far. [bars]: listening per bar of [graph], oldest first, the one now last
 * (months: January up to this month; or the last weeks or days).
 */
data class ReplayCardData(
    val year: Int,
    val total: String,
    val bars: List<Long>,
    val topSong: String?,
    val topSongArtist: String?,
    val topArtist: String?,
    /** 0..1: how far through the year it is. */
    val yearDone: Float,
    val songCount: Int,
    val graph: com.prism.music.data.prefs.ReplayGraph = com.prism.music.data.prefs.ReplayGraph.MONTHS,
    /** "Includes Spotify" when Replay counts imported histories too; null: Prism's own plays only. */
    val includes: String? = null,
) {
    /** The bars' caption when they aren't the year's months ("Last 14 days"). */
    val graphCaption: String? get() = when (graph) {
        com.prism.music.data.prefs.ReplayGraph.MONTHS -> null
        com.prism.music.data.prefs.ReplayGraph.WEEKS -> tr(R.string.replay_last_weeks, bars.size)
        com.prism.music.data.prefs.ReplayGraph.DAYS -> tr(R.string.replay_last_days, bars.size)
    }

    /** The card's line under the time: what it counts when that's more than Prism's plays, else what Replay holds. */
    val subtitle: String get() = includes ?: tr(R.string.your_top_songs_artists_and_genres)
}

/** "Includes Spotify, Last.fm": the imported histories Replay counts (null: none). */
fun replayIncludes(counted: Collection<com.prism.music.data.imports.ImportSource>): String? =
    counted.takeIf { it.isNotEmpty() }?.sortedBy { it.ordinal }?.joinToString(", ") { it.label }?.let { tr(R.string.imp_includes, it) }

/**
 * Listening in each bar of [graph], oldest first, the one [now] is in last: this year's months so far, the last
 * 12 weeks or the last 14 days, from what Replay counts ([plays]).
 */
suspend fun replayCardBars(plays: com.prism.music.data.imports.PlayStats, graph: com.prism.music.data.prefs.ReplayGraph, now: Long = System.currentTimeMillis()): List<Long> {
    val zone = java.time.ZoneId.systemDefault()
    val buckets = when (graph) {
        com.prism.music.data.prefs.ReplayGraph.MONTHS -> com.prism.music.data.ReplayBuckets.monthsSoFar(now, zone)
        com.prism.music.data.prefs.ReplayGraph.WEEKS -> com.prism.music.data.ReplayBuckets.lastWeeks(
            graph.count, now, zone, java.time.temporal.WeekFields.of(java.util.Locale.getDefault()).firstDayOfWeek,
        )
        com.prism.music.data.prefs.ReplayGraph.DAYS -> com.prism.music.data.ReplayBuckets.lastDays(graph.count, now, zone)
    }
    return buckets.map { b -> runCatching { plays.totalMs(b.start, minOf(b.end - 1, now)) }.getOrDefault(0L) }
}

private val CARD_HEIGHT = 156.dp

/**
 * Unified Cinematic Obsidian Editorial Replay Card for the Home screen.
 * Uses OLED-safe Level 1 (#141417) with a 0.75dp Top-Only Specular stroke, restrained silver aurora sheen,
 * single-baseline `tnum` editorial duration typography, and borderless monochrome fade-down bars.
 */
@Composable
fun ReplayCard(d: ReplayCardData, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ui = LocalUi.current
    val shape = ui.card
    val unitFamily = com.prism.music.ui.theme.obsidian.ObsidianFonts.PrimarySans
    val heroText = buildEditorialListenTimeAnnotatedString(
        rawText = d.total,
        numberSize = 38.sp,
        numberColor = ObsidianColors.PureWhite,
        unitFontFamily = unitFamily,
    )
    val baseTextStyle = com.prism.music.ui.theme.obsidian.ObsidianTheme.typography.editorialHeroNumber.copy(
        fontSize = 38.sp,
        lineHeight = 42.sp,
        fontFeatureSettings = "tnum",
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

    Box(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(CARD_HEIGHT)
            .clip(shape)
            .background(ObsidianColors.SurfaceLevel1)
            .drawWithCache {
                val auroraBrush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFAAB6C8).copy(alpha = 0.11f),
                        Color(0xFF232C3B).copy(alpha = 0.05f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.90f, size.height * 0.14f),
                    radius = size.width * 0.62f,
                )
                onDrawBehind {
                    drawRect(auroraBrush)
                }
            }
            .obsidianSpecularStroke(shape, ObsidianStrokeTier.LEVEL_1)
            .clickable(onClick = onClick)
            .padding(20.dp),
    ) {
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(end = 14.dp),
            ) {
                Eyebrow(
                    tr(R.string.replay, d.year),
                    color = ObsidianColors.TechnicalMicroInk,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = heroText,
                    style = baseTextStyle,
                    color = Color(0xFFF4F4F6),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = d.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF8E8E9A),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                d.graphCaption?.let {
                    Text(
                        text = it,
                        modifier = Modifier.padding(bottom = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF7E7E8A),
                        maxLines = 1,
                    )
                }
                ObsidianReplayBars(
                    d = d,
                    modifier = Modifier.size(
                        width = (d.bars.size.coerceIn(6, 14) * 7).dp,
                        height = 56.dp,
                    ),
                )
            }
        }
        Icon(
            imageVector = PrismIcons.ChevronRight,
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(18.dp),
            tint = Color.White.copy(alpha = 0.28f),
        )
    }
}

/** How far through the year, in tenths of a percent, never rounded up ("81.3%"). */
fun yearPercent(fraction: Float): String {
    val tenths = kotlin.math.floor(fraction.toDouble() * 1000).toInt().coerceIn(0, 1000)
    return "${tenths / 10}.${tenths % 10}%"
}

/** How far through this year it is, to the minute. */
fun yearFraction(now: Long = System.currentTimeMillis()): Float {
    val start = java.util.Calendar.getInstance().apply {
        timeInMillis = now
        set(java.util.Calendar.DAY_OF_YEAR, 1)
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val end = (start.clone() as java.util.Calendar).apply { add(java.util.Calendar.YEAR, 1) }
    return ((now - start.timeInMillis).toFloat() / (end.timeInMillis - start.timeInMillis)).coerceIn(0f, 1f)
}

/**
 * Borderless monochrome silver-to-fade bars for the Obsidian Replay Card:
 * the latest period glows clean white at the crest and melts smoothly into the obsidian surface below.
 */
@Composable
private fun ObsidianReplayBars(d: ReplayCardData, modifier: Modifier) {
    val months = d.bars
    Canvas(modifier) {
        if (months.isEmpty()) return@Canvas
        val most = months.max().coerceAtLeast(1L).toFloat()
        val slots = months.size
        val step = size.width / slots
        val w = 3.5.dp.toPx()
        for (i in 0 until slots) {
            val x = step * i + (step - w) / 2f
            val ratio = (months[i] / most).coerceIn(0f, 1f)
            val h = (size.height * ratio).coerceAtLeast(w)
            val topY = size.height - h
            val isLatest = i == months.lastIndex
            val topAlpha = if (isLatest) 0.96f else if (months[i] > 0L) 0.42f else 0.12f
            val midAlpha = if (isLatest) 0.40f else if (months[i] > 0L) 0.14f else 0.04f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = topAlpha),
                    0.65f to Color.White.copy(alpha = midAlpha),
                    1.0f to Color.Transparent,
                    startY = topY,
                    endY = size.height,
                ),
                topLeft = Offset(x, topY),
                size = Size(w, h),
                cornerRadius = CornerRadius(1.5.dp.toPx()),
            )
        }
    }
}
