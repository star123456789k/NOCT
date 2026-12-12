package com.prism.music.custom

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.data.db.ArtistPlays
import com.prism.music.data.db.SongPlays
import com.prism.music.isKoreanLocale
import com.prism.music.trBi
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AiReplayReportTags {
    const val CARD = "ai_replay_report_card"
    const val GENERATE_BTN = "ai_replay_generate_button"
    const val REFRESH_BTN = "ai_replay_refresh_button"
    const val SETTINGS_BTN = "ai_replay_open_settings_button"
    const val RETRY_BTN = "ai_replay_retry_button"
}

/**
 * Replay 화면에 자연스럽게 녹아드는 리퀴드 글래스 'AI 개인화 음악 리포트' 카드.
 *
 * - 화면 진입·기간 전환 시 로컬 캐시만 즉시 불러오며 API를 자동 호출하지 않습니다.
 * - 사용자가 'AI 리포트 만들기' 또는 '다시 분석'을 눌렀을 때만 집계 요약본으로 1회 JSON 요청을 수행합니다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiReplayReportCard(
    periodKey: String,
    periodLabel: String,
    countedScopeKey: String,
    from: Long,
    to: Long,
    prevRange: Pair<Long, Long>?,
    totalMs: Long,
    plays: Int,
    songCount: Int,
    activeDays: Int,
    songs: List<SongPlays>,
    artists: List<ArtistPlays>,
    genres: List<Pair<String, Long>>,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = LocalContainer.current
    val dark = LocalIsDark.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme

    // AI 설정(API 키/모델) 변경을 실시간 반영
    val configKey = CustomTranslationManager.rememberConfigKey()
    val hasApiKey = remember(configKey) {
        AiTranslationConfigStore.getConfig(context).apiKey.isNotBlank()
    }

    val accentPrimary = remember(scheme.primary, dark) {
        CustomLiquidGlass.harmonizeAccentForGlass(scheme.primary, dark)
    }
    val accentTertiary = remember(scheme.tertiary, dark) {
        CustomLiquidGlass.harmonizeAccentForGlass(scheme.tertiary, dark)
    }

    var digest by remember(periodKey, countedScopeKey) { mutableStateOf<ReplayReportDigest?>(null) }
    var digestLoading by remember(periodKey, countedScopeKey) { mutableStateOf(true) }
    var report by remember(periodKey, countedScopeKey) { mutableStateOf<AiReplayReport?>(null) }
    var generating by remember(periodKey, countedScopeKey) { mutableStateOf(false) }
    var errorMessage by remember(periodKey, countedScopeKey) { mutableStateOf<String?>(null) }
    var requestSeq by remember(periodKey, countedScopeKey) { mutableIntStateOf(0) }
    var expanded by remember(periodKey, countedScopeKey) { mutableStateOf(true) }

    // 1) 로컬 캐시 즉시 복원 + 기존 DB/로컬 캐시 통계 집계 (API 호출 0회)
    LaunchedEffect(periodKey, countedScopeKey, from, to, totalMs, plays, songCount) {
        digestLoading = true
        errorMessage = null
        val cached = withContext(Dispatchers.IO) {
            AiReplayReportEngine.getCachedForPeriod(context, periodKey, countedScopeKey)
        }
        report = cached
        val built = runCatching {
            AiReplayReportEngine.buildDigest(
                context = context,
                container = container,
                periodKey = periodKey,
                periodLabel = periodLabel,
                countedScopeKey = countedScopeKey,
                from = from,
                to = to,
                prevRange = prevRange,
                totalMs = totalMs,
                plays = plays,
                songCount = songCount,
                activeDays = activeDays,
                songs = songs,
                artists = artists,
                genres = genres,
            )
        }.getOrNull()
        digest = built
        digestLoading = false
    }

    fun triggerAnalysis(forceRefresh: Boolean) {
        val currentDigest = digest ?: return
        if (generating) return
        val seq = ++requestSeq
        generating = true
        errorMessage = null
        scope.launch {
            val res = AiReplayReportEngine.generateReport(
                context = context,
                http = container.http,
                digest = currentDigest,
                forceRefresh = forceRefresh,
            )
            if (requestSeq != seq) return@launch
            res.onSuccess {
                report = it
                errorMessage = null
                expanded = true
            }.onFailure { err ->
                errorMessage = err.message?.takeIf { it.isNotBlank() } ?: trBi("AI 리포트 생성에 실패했습니다.", "Failed to generate AI report.")
            }
            generating = false
        }
    }

    val outerShape = RoundedCornerShape(24.dp)
    val settings = com.prism.music.ui.theme.LocalAppSettings.current
    val prismSynthOn = LocalPrismDesignTokens.current.isPrismSynth
    val glassOff = !settings.liquidGlass && !settings.frostedGlass && !prismSynthOn
    val glassFill = when {
        glassOff -> scheme.surfaceContainerHigh
        prismSynthOn -> Color.Transparent
        dark -> CustomLiquidGlass.recessedGlassFill(dark = true, surfaceHint = accentPrimary, alpha = 0.56f)
        else -> CustomLiquidGlass.recessedGlassFill(dark = false, surfaceHint = accentPrimary, alpha = 0.80f)
    }

    CustomLiquidGlass.SurfaceGlassBox(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .fillMaxWidth()
            .testTag(AiReplayReportTags.CARD),
        shape = outerShape,
        tint = glassFill,
        elevation = 8.dp,
        accentTint = accentPrimary,
        contentAlignment = Alignment.TopStart,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    // 은은한 리퀴드 글래스 우상단·좌하단 앰비언트 광원
                    val r1 = size.width * 0.62f
                    val c1 = Offset(size.width * 0.92f, size.height * 0.06f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentTertiary.copy(alpha = if (dark) 0.17f else 0.11f),
                                Color.Transparent,
                            ),
                            center = c1,
                            radius = r1,
                        ),
                        radius = r1,
                        center = c1,
                    )
                    val r2 = size.width * 0.52f
                    val c2 = Offset(size.width * 0.08f, size.height * 0.94f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentPrimary.copy(alpha = if (dark) 0.14f else 0.09f),
                                Color.Transparent,
                            ),
                            center = c2,
                            radius = r2,
                        ),
                        radius = r2,
                        center = c2,
                    )
                }
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val currentDigest = digest
            val currentReport = report
            val hasNewerData = currentReport != null &&
                currentDigest != null &&
                currentReport.dataFingerprint.isNotBlank() &&
                currentReport.dataFingerprint != currentDigest.dataFingerprint

            // ── 상단 헤더 ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accentPrimary.copy(alpha = if (dark) 0.22f else 0.14f))
                        .then(
                            with(CustomLiquidGlass) {
                                Modifier.specularGlassBorder(CircleShape, dark = dark, width = 1.dp, accentTint = accentPrimary)
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PrismIcons.StarFilled,
                        contentDescription = null,
                        tint = accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = trBi("AI 음악 리포트", "AI Music Report"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(scheme.onSurface.copy(alpha = if (dark) 0.09f else 0.06f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = periodLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (currentReport != null) {
                        Text(
                            text = if (hasNewerData) {
                                trBi("새 재생 기록이 반영될 수 있어요", "New listening history available")
                            } else {
                                trBi("로컬 캐시된 개인화 요약", "Cached personal summary")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasNewerData) accentPrimary else scheme.onSurfaceVariant.copy(alpha = 0.82f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // 캐시된 리포트가 있을 때: '다시 분석' 리퀴드 글래스 버튼 + 접기/펼치기
                if (currentReport != null) {
                    val canRefresh = hasApiKey && currentDigest?.hasEnoughData == true && !generating
                    GlassActionPill(
                        label = if (generating) trBi("분석 중", "Analyzing") else trBi("다시 분석", "Re-analyze"),
                        icon = if (generating) null else PrismIcons.Refresh,
                        accent = accentPrimary,
                        dark = dark,
                        loading = generating,
                        showAccentDot = hasNewerData && !generating,
                        enabled = !generating,
                        testTag = AiReplayReportTags.REFRESH_BTN,
                        contentDescription = trBi("AI 음악 리포트 다시 분석", "Re-analyze AI music report"),
                        onClick = {
                            if (canRefresh) {
                                triggerAnalysis(forceRefresh = true)
                            } else if (!hasApiKey) {
                                onOpenAiSettings()
                            }
                        },
                    )
                }
            }

            // ── 본문 상태 분기 ──
            when {
                digestLoading && currentReport == null -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = accentPrimary,
                        )
                        Text(
                            text = trBi("청취 데이터를 정리하고 있어요...", "Summarizing your listening data..."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

                currentReport != null -> {
                    // 에러 배너 (다시 분석 실패 시에도 기존 캐시 리포트는 유지)
                    if (!errorMessage.isNullOrBlank()) {
                        ErrorInlineNotice(
                            message = errorMessage!!,
                            accent = accentPrimary,
                            dark = dark,
                            showSettings = !hasApiKey,
                            onRetry = { triggerAnalysis(forceRefresh = true) },
                            onOpenSettings = onOpenAiSettings,
                        )
                    }

                    // 페르소나 헤더 (항상 표시)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(accentPrimary.copy(alpha = if (dark) 0.20f else 0.13f))
                                    .then(
                                        with(CustomLiquidGlass) {
                                            Modifier.specularGlassBorder(CircleShape, dark = dark, width = 0.8.dp, accentTint = accentPrimary)
                                        }
                                    )
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = currentReport.personaBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            // 접기/펼치기 경량 토글
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(CircleShape)
                                    .clickable { expanded = !expanded },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (expanded) PrismIcons.ChevronUp else PrismIcons.ChevronDown,
                                    contentDescription = if (expanded) trBi("리포트 접기", "Collapse report") else trBi("리포트 펼치기", "Expand report"),
                                    tint = scheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        Text(
                            text = currentReport.personaTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onSurface,
                        )

                        if (currentReport.headline.isNotBlank()) {
                            Text(
                                text = currentReport.headline,
                                style = MaterialTheme.typography.bodyMedium,
                                lineHeight = 21.sp,
                                color = scheme.onSurface.copy(alpha = 0.88f),
                            )
                        }

                        if (currentReport.keywords.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                currentReport.keywords.forEach { kw ->
                                    GlassTagChip(text = "#$kw", dark = dark, accent = accentTertiary)
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = expanded,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // 인사이트 카드 1: 청취 리듬
                            if (currentReport.listeningRhythmInsight.isNotBlank()) {
                                val rhythmBadges = buildList {
                                    currentDigest?.peakHour?.let { add(trBi("피크 %s", "Peak %s", AiReplayReportEngine.formatHourDisplay(it))) }
                                    currentDigest?.takeIf { it.longestStreakDays >= 2 }?.let { add(trBi("%d일 연속", "%dd streak", it.longestStreakDays)) }
                                    currentDigest?.takeIf { it.nightSharePct >= 20 }?.let { add(trBi("심야 %d%%", "Late night %d%%", it.nightSharePct)) }
                                    currentDigest?.takeIf { it.weekendSharePct >= 35 }?.let { add(trBi("주말 %d%%", "Weekend %d%%", it.weekendSharePct)) }
                                }.take(3)
                                RecessedInsightCard(
                                    icon = PrismIcons.Timer,
                                    title = trBi("청취 리듬", "Listening rhythm"),
                                    body = currentReport.listeningRhythmInsight,
                                    factChips = rhythmBadges,
                                    accent = accentPrimary,
                                    dark = dark,
                                )
                            }

                            // 인사이트 카드 2: 취향 & 분위기
                            if (currentReport.tasteAndMoodInsight.isNotBlank()) {
                                val tasteBadges = buildList {
                                    currentDigest?.topMoods?.take(2)?.forEach { add("${it.first} ${it.second}%") }
                                    currentDigest?.topGenres?.take(2)?.forEach { add(it.first) }
                                    currentDigest?.userTags?.take(1)?.forEach { add("#$it") }
                                }.take(3)
                                RecessedInsightCard(
                                    icon = PrismIcons.Mood,
                                    title = trBi("취향 & 분위기", "Taste & mood"),
                                    body = currentReport.tasteAndMoodInsight,
                                    factChips = tasteBadges,
                                    accent = accentTertiary,
                                    dark = dark,
                                )
                            }

                            // 하이라이트 순간
                            if (currentReport.highlightMoments.isNotEmpty()) {
                                val hlShape = RoundedCornerShape(16.dp)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(hlShape)
                                        .then(
                                            when {
                                                prismSynthOn -> Modifier.chromaticPrismOverlay(shape = hlShape, active = false, obsidianAlpha = 0.36f)
                                                glassOff -> Modifier.background(scheme.surfaceContainerHighest)
                                                else -> Modifier
                                                    .background(CustomLiquidGlass.recessedGlassFill(dark, accentPrimary, if (dark) 0.34f else 0.56f))
                                                    .then(with(CustomLiquidGlass) { Modifier.specularGlassBorder(hlShape, dark = dark, width = 0.8.dp) })
                                            },
                                        )
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = trBi("눈에 띄는 포인트", "Standout highlights"),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = scheme.onSurface,
                                    )
                                    currentReport.highlightMoments.forEach { item ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .padding(top = 7.dp)
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(accentPrimary),
                                            )
                                            Text(
                                                text = item,
                                                style = MaterialTheme.typography.bodySmall,
                                                lineHeight = 19.sp,
                                                color = scheme.onSurface.copy(alpha = 0.86f),
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }

                            // 큐레이터 마무리 문장
                            if (currentReport.closingNote.isNotBlank()) {
                                Text(
                                    text = currentReport.closingNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    lineHeight = 19.sp,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 2.dp),
                                )
                            }

                            // 메타 푸터 (모델명 + 생성 시각)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                val metaText = buildList {
                                    if (currentReport.modelLabel.isNotBlank()) add(currentReport.modelLabel)
                                    if (currentReport.generatedAt > 0L) add(formatReportTimestamp(currentReport.generatedAt))
                                }.joinToString(" · ")
                                Text(
                                    text = metaText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // 데이터 부족 안내 상태 (API 호출 없이 친절히 안내)
                currentDigest != null && !currentDigest.hasEnoughData -> {
                    val playProgress = (currentDigest.plays.toFloat() / AiReplayReportEngine.MIN_PLAYS).coerceIn(0f, 1f)
                    val minProgress = (currentDigest.totalMs.toFloat() / AiReplayReportEngine.MIN_TOTAL_MS).coerceIn(0f, 1f)
                    val overallProgress = minOf(playProgress, minProgress)
                    val emptyShape = RoundedCornerShape(16.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(emptyShape)
                            .then(
                                when {
                                    prismSynthOn -> Modifier.chromaticPrismOverlay(shape = emptyShape, active = false, obsidianAlpha = 0.36f)
                                    glassOff -> Modifier.background(scheme.surfaceContainerHighest)
                                    else -> Modifier
                                        .background(CustomLiquidGlass.recessedGlassFill(dark, accentPrimary, if (dark) 0.36f else 0.60f))
                                        .then(with(CustomLiquidGlass) { Modifier.specularGlassBorder(emptyShape, dark = dark, width = 0.8.dp) })
                                },
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = trBi("청취 기록이 조금 더 쌓이면 분석할 수 있어요", "Listen a little more to unlock your report"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                        )
                        Text(
                            text = trBi(
                                "정확한 개인화 리포트를 위해 최소 %d회 재생, 5분 이상 감상 기록이 필요해요. (현재 %d회 · %d분)",
                                "At least %d plays and 5 minutes of listening are needed for an accurate report. (Currently %d plays · %d min)",
                                AiReplayReportEngine.MIN_PLAYS,
                                currentDigest.plays,
                                currentDigest.totalMinutes,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            lineHeight = 19.sp,
                            color = scheme.onSurfaceVariant,
                        )
                        LinearProgressIndicator(
                            progress = { overallProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape),
                            color = accentPrimary,
                            trackColor = scheme.onSurface.copy(alpha = 0.10f),
                            strokeCap = StrokeCap.Round,
                        )
                    }
                }

                // API 키 미설정 안내 상태
                !hasApiKey -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = trBi("내 청취 패턴을 한눈에 읽는 AI 리포트", "Your listening patterns at a glance"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                        )
                        Text(
                            text = trBi(
                                "Gemini 또는 OpenAI API 키를 연결하면 재생 기록, 피크 시간대, 캐시된 무드와 장르를 압축 분석해 나만의 음악 리포트를 만들어 드려요.",
                                "Connect a Gemini or OpenAI API key to summarize your listening history, peak hours, moods, and genres into a personal music report.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            lineHeight = 19.sp,
                            color = scheme.onSurfaceVariant,
                        )
                        currentDigest?.let { QuickLocalSignalRow(it, dark, accentPrimary, accentTertiary) }
                        GlassPrimaryActionBar(
                            label = trBi("AI 설정 열기", "Open AI settings"),
                            icon = PrismIcons.Settings,
                            accent = accentPrimary,
                            dark = dark,
                            loading = false,
                            testTag = AiReplayReportTags.SETTINGS_BTN,
                            onClick = onOpenAiSettings,
                        )
                    }
                }

                // 최초 생성 중
                generating -> {
                    val genShape = RoundedCornerShape(16.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(genShape)
                            .then(
                                when {
                                    prismSynthOn -> Modifier.chromaticPrismOverlay(shape = genShape, active = false, obsidianAlpha = 0.36f)
                                    glassOff -> Modifier.background(scheme.surfaceContainerHighest)
                                    else -> Modifier.background(CustomLiquidGlass.recessedGlassFill(dark, accentPrimary, if (dark) 0.36f else 0.60f))
                                },
                            )
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.4.dp,
                            color = accentPrimary,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = trBi("%s 음악 취향을 분석하고 있어요", "Analyzing your %s music taste", periodLabel),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = scheme.onSurface,
                            )
                            Text(
                                text = trBi("집계된 통계 요약본 1회 요청 후 로컬에 저장됩니다", "Generated in a single summary request and cached locally"),
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 오류 발생 (캐시 없는 상태)
                !errorMessage.isNullOrBlank() -> {
                    ErrorInlineNotice(
                        message = errorMessage!!,
                        accent = accentPrimary,
                        dark = dark,
                        showSettings = true,
                        onRetry = { triggerAnalysis(forceRefresh = true) },
                        onOpenSettings = onOpenAiSettings,
                    )
                }

                // 분석 준비 완료 (API 키 O, 데이터 충분, 아직 캐시 없음 -> 탭 한 번으로 생성)
                currentDigest != null -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = trBi("%s 나만의 청취 리포트가 준비됐어요", "Your %s listening report is ready", periodLabel),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                        )
                        Text(
                            text = trBi(
                                "실제 재생 통계와 로컬 캐시 데이터를 요약해 AI가 1회 분석하며, 완료된 리포트는 기기에 저장되어 다시 열 때 중복 호출되지 않아요.",
                                "AI analyzes your real stats and cached signals in one request, then saves the report on-device so reopening won't repeat the call.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            lineHeight = 19.sp,
                            color = scheme.onSurfaceVariant,
                        )
                        QuickLocalSignalRow(currentDigest, dark, accentPrimary, accentTertiary)
                        GlassPrimaryActionBar(
                            label = trBi("AI 리포트 분석하기", "Generate AI report"),
                            icon = PrismIcons.StarFilled,
                            accent = accentPrimary,
                            dark = dark,
                            loading = false,
                            testTag = AiReplayReportTags.GENERATE_BTN,
                            onClick = { triggerAnalysis(forceRefresh = false) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickLocalSignalRow(
    digest: ReplayReportDigest,
    dark: Boolean,
    accentPrimary: Color,
    accentTertiary: Color,
) {
    val chips = remember(digest) {
        buildList {
            digest.peakHour?.let { add(trBi("피크 %s", "Peak %s", AiReplayReportEngine.formatHourDisplay(it))) }
            digest.topArtists.firstOrNull()?.let { add(trBi("1위 %s", "#1 %s", it.artistName)) }
            digest.topMoods.firstOrNull()?.let { add(trBi("무드 %s", "Mood %s", it.first)) }
            digest.topGenres.firstOrNull()?.let { add(trBi("장르 %s", "Genre %s", it.first)) }
            if (digest.longestStreakDays >= 2) add(trBi("%d일 연속", "%dd streak", digest.longestStreakDays))
        }.take(4)
    }
    if (chips.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        chips.forEachIndexed { idx, label ->
            GlassTagChip(
                text = label,
                dark = dark,
                accent = if (idx % 2 == 0) accentPrimary else accentTertiary,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecessedInsightCard(
    icon: ImageVector,
    title: String,
    body: String,
    factChips: List<String>,
    accent: Color,
    dark: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val settings = com.prism.music.ui.theme.LocalAppSettings.current
    val prismSynthOn = LocalPrismDesignTokens.current.isPrismSynth
    val glassOff = !settings.liquidGlass && !settings.frostedGlass && !prismSynthOn
    val innerShape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(innerShape)
            .then(
                when {
                    prismSynthOn -> Modifier.chromaticPrismOverlay(shape = innerShape, active = false, accentColor = accent, obsidianAlpha = 0.36f)
                    glassOff -> Modifier.background(scheme.surfaceContainerHighest)
                    else -> Modifier
                        .background(CustomLiquidGlass.recessedGlassFill(dark, accent, if (dark) 0.36f else 0.58f))
                        .then(with(CustomLiquidGlass) { Modifier.specularGlassBorder(innerShape, dark = dark, width = 0.8.dp, accentTint = accent) })
                },
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
            )
        }
        if (factChips.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                factChips.forEach { chip ->
                    GlassTagChip(text = chip, dark = dark, accent = accent)
                }
            }
        }
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            lineHeight = 20.sp,
            color = scheme.onSurface.copy(alpha = 0.88f),
        )
    }
}

@Composable
private fun GlassTagChip(
    text: String,
    dark: Boolean,
    accent: Color,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(accent.copy(alpha = if (dark) 0.14f else 0.10f))
            .then(
                with(CustomLiquidGlass) {
                    Modifier.specularGlassBorder(CircleShape, dark = dark, width = 0.7.dp, accentTint = accent)
                }
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GlassPrimaryActionBar(
    label: String,
    icon: ImageVector,
    accent: Color,
    dark: Boolean,
    loading: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .then(
                with(CustomLiquidGlass) {
                    Modifier.liquidGlassPress(interactionSource, enabled = !loading)
                }
            )
            .clip(CircleShape)
            .background(accent.copy(alpha = if (dark) 0.22f else 0.16f))
            .then(
                with(CustomLiquidGlass) {
                    Modifier.specularGlassBorder(CircleShape, dark = dark, width = 1.dp, accentTint = accent)
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                enabled = !loading,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = accent,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GlassActionPill(
    label: String,
    icon: ImageVector?,
    accent: Color,
    dark: Boolean,
    loading: Boolean,
    showAccentDot: Boolean,
    enabled: Boolean,
    testTag: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .then(
                    with(CustomLiquidGlass) {
                        Modifier.liquidGlassPress(interactionSource, enabled = enabled)
                    }
                )
                .clip(CircleShape)
                .background(accent.copy(alpha = if (dark) 0.18f else 0.13f))
                .then(
                    with(CustomLiquidGlass) {
                        Modifier.specularGlassBorder(CircleShape, dark = dark, width = 0.9.dp, accentTint = accent)
                    }
                )
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 1.8.dp,
                    color = accent,
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = accent,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            if (showAccentDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
            }
        }
    }
}

@Composable
private fun ErrorInlineNotice(
    message: String,
    accent: Color,
    dark: Boolean,
    showSettings: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val settings = com.prism.music.ui.theme.LocalAppSettings.current
    val prismSynthOn = LocalPrismDesignTokens.current.isPrismSynth
    val glassOff = !settings.liquidGlass && !settings.frostedGlass && !prismSynthOn
    val errShape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(errShape)
            .then(
                when {
                    prismSynthOn -> Modifier.chromaticPrismOverlay(shape = errShape, active = false, accentColor = scheme.error, obsidianAlpha = 0.38f)
                    glassOff -> Modifier.background(scheme.surfaceContainerHighest)
                    else -> Modifier
                        .background(CustomLiquidGlass.recessedGlassFill(dark, scheme.error, if (dark) 0.38f else 0.62f))
                        .then(with(CustomLiquidGlass) { Modifier.specularGlassBorder(errShape, dark = dark, width = 0.8.dp, accentTint = scheme.error) })
                },
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            lineHeight = 19.sp,
            color = scheme.onSurface.copy(alpha = 0.90f),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassActionPill(
                label = trBi("다시 시도", "Retry"),
                icon = PrismIcons.Refresh,
                accent = accent,
                dark = dark,
                loading = false,
                showAccentDot = false,
                enabled = true,
                testTag = AiReplayReportTags.RETRY_BTN,
                contentDescription = trBi("AI 음악 리포트 다시 시도", "Retry AI music report"),
                onClick = onRetry,
            )
            if (showSettings) {
                GlassActionPill(
                    label = trBi("AI 설정", "AI settings"),
                    icon = PrismIcons.Settings,
                    accent = scheme.onSurfaceVariant,
                    dark = dark,
                    loading = false,
                    showAccentDot = false,
                    enabled = true,
                    testTag = AiReplayReportTags.SETTINGS_BTN,
                    contentDescription = trBi("AI 설정 열기", "Open AI settings"),
                    onClick = onOpenSettings,
                )
            }
        }
    }
}

private fun formatReportTimestamp(ts: Long): String {
    val diffMs = (System.currentTimeMillis() - ts).coerceAtLeast(0L)
    val diffMin = diffMs / 60_000L
    return when {
        diffMin < 1L -> trBi("방금 생성됨", "Just now")
        diffMin < 60L -> trBi("%d분 전", "%dm ago", diffMin)
        diffMin < 24L * 60L -> trBi("%d시간 전", "%dh ago", diffMin / 60L)
        else -> runCatching {
            val fmt = if (isKoreanLocale()) {
                SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA)
            } else {
                SimpleDateFormat("MMM d, HH:mm", Locale.US)
            }
            fmt.format(Date(ts))
        }.getOrDefault("")
    }
}
