package com.prism.music.custom

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import com.prism.music.ui.theme.obsidian.NoctLoadingRing
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.prism.music.R
import com.prism.music.isKoreanLocale
import com.prism.music.trBi
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianDropShadow
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal val COMMENTS_SHEET_TOP_CORNER_RADIUS = 12.dp
internal val COMMENTS_SHEET_SHAPE = RoundedCornerShape(
    topStart = COMMENTS_SHEET_TOP_CORNER_RADIUS,
    topEnd = COMMENTS_SHEET_TOP_CORNER_RADIUS,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeCommentsSheet(
    videoId: String,
    songTitle: String = "",
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    com.prism.music.ui.components.NoctBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        denseTextOverlay = false,
        pauseBackgroundEffects = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
                .testTag("comments_modal_sheet_surface"),
        ) {
            YouTubeCommentsBody(
                videoId = videoId,
                songTitle = songTitle,
                fillHeight = false,
                onClose = {
                    scope.launch {
                        sheetState.hide()
                        onDismiss()
                    }
                },
            )
        }
    }
}

/**
 * 유튜브 스타일 도킹 댓글 패널:
 * - 상단 영상/앨범 커버 영역 아래 라인에 맞춰 도킹되어 영상·표지·분위기 이펙트·비주얼라이저를 가리지 않고 유지합니다.
 * - 옵션 시트(`ActionSheet` / `PrismSheet`)와 동일한 상단 `28.dp` 곡률 + 무테두리 `white @ 0.22f` 드래그 핸들 +
 *   상단 곡선부 한정 중앙 집중 타원 캐치라이트(`SheetTopGlow`, `0.75.dp`, 좌우 수직면 `0.00f`)를 적용해
 *   상단 일자 컷 회귀 없이 매끄럽게 마감합니다.
 */
@Composable
fun YouTubeCommentsDockedPanel(
    videoId: String,
    songTitle: String = "",
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") hazeState: dev.chrisbanes.haze.HazeState? = null,
) {
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    BackHandler { latestOnDismiss() }
    val sheetShape = COMMENTS_SHEET_SHAPE
    val dragOffset = remember { androidx.compose.animation.core.Animatable(0f) }
    val dismissThresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 110.dp.toPx() }
    val dragToDismissModifier = Modifier.pointerInput(dismissThresholdPx) {
        detectVerticalDragGestures(
            onDragEnd = {
                if (dragOffset.value >= dismissThresholdPx) {
                    latestOnDismiss()
                } else {
                    scope.launch {
                        dragOffset.animateTo(
                            0f,
                            androidx.compose.animation.core.spring(
                                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                                stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
                            ),
                        )
                    }
                }
            },
            onDragCancel = {
                scope.launch { dragOffset.animateTo(0f) }
            },
            onVerticalDrag = { change, dragAmount ->
                change.consume()
                val next = (dragOffset.value + dragAmount).coerceAtLeast(0f)
                scope.launch { dragOffset.snapTo(next) }
            },
        )
    }

    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalContentColor provides com.prism.music.ui.theme.obsidian.ObsidianColors.TextPrimary,
    ) {
        Box(
            modifier = modifier
                .offset { androidx.compose.ui.unit.IntOffset(0, dragOffset.value.toInt()) }
                .clip(sheetShape)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) { /* Absorb stray taps on empty panel surface without intercepting child buttons or list scroll */ }
                .let { base ->
                    with(CustomLiquidGlass) {
                        base.obsidianModalSheetSurface(
                            shape = sheetShape,
                            denseTextOverlay = false,
                            hazeState = null,
                        )
                    }
                }
                .testTag("comments_docked_panel_surface"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(dragToDismissModifier),
                    contentAlignment = Alignment.Center,
                ) {
                    CustomLiquidGlass.GlassDragHandle()
                }
                YouTubeCommentsBody(
                    videoId = videoId,
                    songTitle = songTitle,
                    fillHeight = true,
                    headerModifier = dragToDismissModifier,
                    onClose = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.YouTubeCommentsBody(
    videoId: String,
    songTitle: String,
    fillHeight: Boolean,
    onClose: () -> Unit,
    headerModifier: Modifier = Modifier,
) {
    val container = LocalContainer.current
    val innerTube = container.innerTube
    val http = container.http
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = com.prism.music.ui.theme.obsidian.rememberNoctHaptics()
    val configKey = CustomTranslationManager.rememberConfigKey()

    var state by remember(videoId) { mutableStateOf<CommentsState>(CommentsState.Loading) }
    val comments = remember(videoId) { mutableStateListOf<YouTubeComment>() }
    var nextToken by remember(videoId) { mutableStateOf<String?>(null) }
    var totalCountText by remember(videoId) { mutableStateOf<String?>(null) }
    var sortOptions by remember(videoId) { mutableStateOf<List<CommentsSortOption>>(emptyList()) }
    var isLoadingMore by remember(videoId) { mutableStateOf(false) }
    var loadMoreError by remember(videoId) { mutableStateOf<String?>(null) }
    var sessionVersion by remember(videoId) { mutableIntStateOf(0) }

    // AI 댓글 요약 상태
    var summaryExpanded by remember(videoId) { mutableStateOf(false) }
    var isSummarizing by remember(videoId) { mutableStateOf(false) }
    var summaryStatus by remember(videoId) { mutableStateOf<String?>(null) }
    var summaryText by remember(videoId) { mutableStateOf<String?>(null) }
    var summaryError by remember(videoId) { mutableStateOf<String?>(null) }
    var summarizedCount by remember(videoId) { mutableIntStateOf(0) }

    // 보이는 댓글 일괄 번역 상태 (12건 배치 처리, 진행률 표시 및 중단 가능)
    val batchTranslatedMap = remember(videoId) { mutableStateMapOf<String, String>() }
    val batchAutoShownIds = remember(videoId) { mutableStateMapOf<String, Boolean>() }
    var isBatchTranslating by remember(videoId) { mutableStateOf(false) }
    var batchTranslateDone by remember(videoId) { mutableIntStateOf(0) }
    var batchTranslateTotal by remember(videoId) { mutableIntStateOf(0) }
    var batchTranslateJob by remember(videoId) { mutableStateOf<Job?>(null) }

    DisposableEffect(videoId) {
        onDispose {
            batchTranslateJob?.cancel()
            batchTranslateJob = null
        }
    }

    // 로컬 정렬 fallback 상태
    var localSortByLikes by remember(videoId) { mutableStateOf(true) }

    val activeSortKey = sortOptions.firstOrNull { it.isSelected }?.title ?: "default"
    val summaryCacheKey = "v2_${videoId}_${activeSortKey}_$configKey"

    val cancelBatchTranslate: () -> Unit = {
        batchTranslateJob?.cancel()
        batchTranslateJob = null
        isBatchTranslating = false
    }

    val startBatchTranslate: () -> Unit = {
        if (isBatchTranslating) {
            cancelBatchTranslate()
        } else {
            val koreanUi = isKoreanLocale()
            val targetLang = if (koreanUi) "ko" else "en"
            val candidates = comments.mapNotNull { c ->
                val needsTranslate = if (koreanUi) {
                    !CustomTranslationManager.isKorean(c.text)
                } else {
                    c.text.any { ch -> ch.isLetter() && ch.code > 127 }
                }
                if (!needsTranslate) return@mapNotNull null
                val cacheId = if (koreanUi) c.id else "${c.id}__en"
                cacheId to c.text
            }
            if (candidates.isEmpty()) {
                com.prism.music.ui.components.NoctToast.show(
                    context,
                    trBi("번역할 외국어 댓글이 없습니다", "No foreign comments to translate"),
                )
            } else {
                val ver = sessionVersion
                batchTranslateTotal = candidates.size
                batchTranslateDone = 0
                isBatchTranslating = true
                batchTranslateJob?.cancel()
                batchTranslateJob = scope.launch {
                    try {
                        val batchSize = Tier0GoogleTranslator.DEFAULT_COMMENT_BATCH_SIZE // 12건 배치
                        val chunks = candidates.chunked(batchSize)
                        var completed = 0
                        for (chunk in chunks) {
                            if (!isActive || sessionVersion != ver) break
                            val translatedChunk = CustomTranslationManager.translateCommentsBatch(
                                context = context,
                                http = http,
                                comments = chunk,
                                targetLang = targetLang,
                                batchSize = batchSize,
                            )
                            if (!isActive || sessionVersion != ver) break
                            translatedChunk.forEach { (cacheId, translated) ->
                                batchTranslatedMap[cacheId] = translated
                                batchAutoShownIds[cacheId] = true
                            }
                            completed += chunk.size
                            batchTranslateDone = completed.coerceAtMost(candidates.size)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } finally {
                        if (sessionVersion == ver) {
                            isBatchTranslating = false
                            batchTranslateJob = null
                        }
                    }
                }
            }
        }
    }

    suspend fun fetchNextPage(ver: Int) {
        val tok = nextToken ?: return
        if (isLoadingMore) return
        isLoadingMore = true
        loadMoreError = null
        try {
            val pageResult = YouTubeCommentsRepository.loadNextPage(innerTube, tok)
            if (sessionVersion != ver) return
            pageResult.onSuccess { (moreComments, newNextToken) ->
                val existingIds = comments.mapTo(HashSet()) { it.id }
                val fresh = moreComments.filter { it.id.isNotBlank() && it.id !in existingIds }
                if (fresh.isNotEmpty()) {
                    comments.addAll(fresh)
                }
                nextToken = if (newNextToken.isNullOrBlank() || newNextToken == tok || fresh.isEmpty()) {
                    null
                } else {
                    newNextToken
                }
            }.onFailure { err ->
                loadMoreError = err.message ?: trBi("추가 댓글을 불러오지 못했습니다.", "Couldn't load more comments.")
            }
        } finally {
            if (sessionVersion == ver) {
                isLoadingMore = false
            }
        }
    }

    val runSummary: (Boolean) -> Unit = { forceRefresh ->
        summaryExpanded = true
        val cached = if (!forceRefresh) CustomTranslationManager.getCachedCommentSummary(summaryCacheKey) else null
        if (cached != null) {
            summaryText = cached.summary
            summarizedCount = cached.analyzedCount
            summaryError = null
            summaryStatus = null
        } else if (!isSummarizing) {
            isSummarizing = true
            summaryError = null
            summaryStatus = trBi("인기 댓글을 수집하는 중...", "Gathering top comments...")
            val ver = sessionVersion
            scope.launch {
                try {
                    val pool = LinkedHashMap<String, YouTubeComment>()
                    comments.forEach { if (it.id.isNotBlank()) pool[it.id] = it }

                    // 현재 정렬이 인기순(첫 번째 정렬 옵션)이 아니라면 인기 댓글도 우선 확보해 함께 분석
                    val topSortOption = sortOptions.firstOrNull()
                    if (topSortOption != null && !topSortOption.isSelected && topSortOption.token.isNotBlank()) {
                        summaryStatus = trBi("좋아요 상위 인기 댓글을 불러오는 중...", "Loading top-liked comments...")
                        val topRes = YouTubeCommentsRepository.loadCommentsByToken(innerTube, topSortOption.token)
                        if (sessionVersion != ver) return@launch
                        if (topRes is CommentsState.Success) {
                            topRes.comments.forEach { if (it.id.isNotBlank()) pool[it.id] = it }
                            var topNext = topRes.nextContinuationToken
                            var extraTopPages = 0
                            while (pool.size < 90 && !topNext.isNullOrBlank() && extraTopPages < 3) {
                                extraTopPages++
                                summaryStatus = trBi("인기 댓글 수집 중... (%d개 확보)", "Gathering top comments... (%d collected)", pool.size)
                                val pageRes = YouTubeCommentsRepository.loadNextPage(innerTube, topNext)
                                if (sessionVersion != ver) return@launch
                                val (more, nextTok) = pageRes.getOrNull() ?: break
                                var added = 0
                                more.forEach {
                                    if (it.id.isNotBlank() && pool.putIfAbsent(it.id, it) == null) added++
                                }
                                if (added == 0 || nextTok.isNullOrBlank() || nextTok == topNext) break
                                topNext = nextTok
                            }
                        }
                    }

                    // 현재 목록에서도 추가 페이지를 최대 4페이지 더 확보해 최대 100~120개 댓글 표본 구성
                    var extraPages = 0
                    while (pool.size < 110 && nextToken != null && extraPages < 4) {
                        extraPages++
                        summaryStatus = trBi("댓글 수집 중... (%d개 확보)", "Collecting comments... (%d collected)", pool.size)
                        fetchNextPage(ver)
                        if (sessionVersion != ver) return@launch
                        val before = pool.size
                        comments.forEach { if (it.id.isNotBlank()) pool.putIfAbsent(it.id, it) }
                        if (pool.size == before) break
                    }
                    if (sessionVersion != ver) return@launch

                    val snapshot = pool.values.toList()
                    val rankedCount = CustomTranslationManager.rankCommentsForSummary(snapshot, maxCount = 100).size
                    summarizedCount = rankedCount
                    summaryStatus = trBi(
                        "좋아요 상위 댓글 중심으로 %d개 반응을 AI 분석하는 중...",
                        "Analyzing %d top-liked listener comments with AI...",
                        rankedCount
                    )
                    val res = CustomTranslationManager.summarizeComments(
                        context = context,
                        http = http,
                        cacheKey = summaryCacheKey,
                        songTitle = songTitle,
                        comments = snapshot,
                        forceRefresh = forceRefresh
                    )
                    if (sessionVersion == ver) {
                        res.onSuccess {
                            summaryText = it.summary
                            summarizedCount = it.analyzedCount
                            summaryError = null
                        }.onFailure { err ->
                            summaryError = err.message ?: trBi("댓글 요약에 실패했습니다.", "Failed to summarize comments.")
                        }
                    }
                } finally {
                    if (sessionVersion == ver) {
                        isSummarizing = false
                        summaryStatus = null
                    }
                }
            }
        }
    }

    // 첫 페이지 로드
    LaunchedEffect(videoId) {
        val ver = ++sessionVersion
        state = CommentsState.Loading
        comments.clear()
        nextToken = null
        isLoadingMore = false
        loadMoreError = null
        summaryExpanded = false
        isSummarizing = false
        summaryText = null
        summaryError = null
        summarizedCount = 0
        val result = YouTubeCommentsRepository.loadInitialComments(innerTube, videoId)
        if (sessionVersion != ver) return@LaunchedEffect
        state = result
        if (result is CommentsState.Success) {
            comments.addAll(result.comments)
            nextToken = result.nextContinuationToken
            totalCountText = result.totalCountText
            sortOptions = result.sortOptions
        }
    }

    // 헤더 바
    Box(modifier = Modifier.fillMaxWidth().then(headerModifier)) {
        CommentsHeader(
            totalCount = totalCountText,
            sortOptions = sortOptions,
            localSortByLikes = localSortByLikes,
            onSelectLocalSort = { byLikes -> localSortByLikes = byLikes },
            canSummarize = state is CommentsState.Success && comments.isNotEmpty(),
            summaryExpanded = summaryExpanded,
            isSummarizing = isSummarizing,
            onToggleSummary = {
                if (summaryExpanded) {
                    summaryExpanded = false
                } else {
                    runSummary(false)
                }
            },
            onRefreshSummary = { runSummary(true) },
            isBatchTranslating = isBatchTranslating,
            batchTranslateDone = batchTranslateDone,
            batchTranslateTotal = batchTranslateTotal,
            onToggleBatchTranslate = startBatchTranslate,
            onSelectSort = { sortOption ->
                scope.launch {
                    cancelBatchTranslate()
                    val ver = ++sessionVersion
                    state = CommentsState.Loading
                    comments.clear()
                    nextToken = null
                    isLoadingMore = false
                    loadMoreError = null
                    summaryExpanded = false
                    isSummarizing = false
                    summaryText = null
                    summaryError = null
                    summarizedCount = 0
                    val result = YouTubeCommentsRepository.loadCommentsByToken(innerTube, sortOption.token)
                    if (sessionVersion != ver) return@launch
                    state = result
                    if (result is CommentsState.Success) {
                        comments.addAll(result.comments)
                        nextToken = result.nextContinuationToken
                        totalCountText = result.totalCountText
                        sortOptions = result.sortOptions.ifEmpty {
                            sortOptions.map { it.copy(isSelected = it.token == sortOption.token) }
                        }
                    }
                }
            },
            onClose = {
                cancelBatchTranslate()
                onClose()
            },
        )
    }

    // 일괄 번역 진행률 바 (중단 가능)
    AnimatedVisibility(visible = isBatchTranslating && batchTranslateTotal > 0) {
        val progress = (batchTranslateDone.toFloat() / batchTranslateTotal.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .testTag("comments_batch_translate_progress"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                    Text(
                        text = trBi(
                            "보이는 댓글 일괄 번역 중 (%d/%d · 12건 배치)",
                            "Batch translating comments (%d/%d · 12/batch)",
                            batchTranslateDone,
                            batchTranslateTotal,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = com.prism.music.ui.theme.obsidian.ObsidianColors.TextPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    TextButton(
                        onClick = cancelBatchTranslate,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("comments_batch_translate_cancel_button"),
                    ) {
                        Text(
                            text = trBi("중단", "Stop"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                com.prism.music.ui.theme.obsidian.NoctLinearProgressBar(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                )
            }
        }

        // AI 댓글 요약 카드
        AnimatedVisibility(visible = summaryExpanded) {
            CommentsSummaryCard(
                summaryText = summaryText,
                summaryError = summaryError,
                summaryStatus = summaryStatus,
                isSummarizing = isSummarizing,
                analyzedCount = summarizedCount,
                onRefresh = { runSummary(true) },
                onDismiss = { summaryExpanded = false }
            )
        }

        // 본문
        when (val s = state) {
            is CommentsState.Loading -> {
                Box(
                    modifier = if (fillHeight) {
                        Modifier.fillMaxWidth().weight(1f)
                    } else {
                        Modifier.fillMaxWidth().height(300.dp)
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        NoctLoadingRing(
                            modifier = Modifier.size(36.dp),
                            color = com.prism.music.ui.theme.obsidian.NOCT_SILVER_RING_COLOR
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = trBi("댓글을 불러오는 중...", "Loading comments..."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = com.prism.music.ui.theme.obsidian.ObsidianColors.TextSecondary
                        )
                    }
                }
            }

            is CommentsState.Disabled -> {
                Box(
                    modifier = (if (fillHeight) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(260.dp))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            painter = painterResource(R.drawable.ic_custom_comment),
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = com.prism.music.ui.theme.obsidian.ObsidianColors.TextTertiary
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = s.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = com.prism.music.ui.theme.obsidian.ObsidianColors.TextSecondary
                        )
                    }
                }
            }

            is CommentsState.Error -> {
                Box(
                    modifier = (if (fillHeight) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(260.dp))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = s.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = {
                                scope.launch {
                                    val ver = ++sessionVersion
                                    state = CommentsState.Loading
                                    comments.clear()
                                    nextToken = null
                                    isLoadingMore = false
                                    loadMoreError = null
                                    val result = YouTubeCommentsRepository.loadInitialComments(innerTube, videoId)
                                    if (sessionVersion != ver) return@launch
                                    state = result
                                    if (result is CommentsState.Success) {
                                        comments.addAll(result.comments)
                                        nextToken = result.nextContinuationToken
                                        totalCountText = result.totalCountText
                                        sortOptions = result.sortOptions
                                    }
                                }
                            },
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = com.prism.music.ui.theme.obsidian.ObsidianColors.TextPrimary,
                                contentColor = com.prism.music.ui.theme.obsidian.ObsidianColors.Canvas,
                            ),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("comments_retry_button"),
                        ) {
                            Text(trBi("다시 시도", "Retry"), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

        is CommentsState.Success -> {
            val listState = rememberLazyListState()
            val currentNextToken by rememberUpdatedState(nextToken)
            val currentLoadingMore by rememberUpdatedState(isLoadingMore)
            val currentSession by rememberUpdatedState(sessionVersion)

            val loadNextPageAction: () -> Unit = {
                val ver = currentSession
                if (currentNextToken != null && !currentLoadingMore) {
                    scope.launch {
                        fetchNextPage(ver)
                    }
                }
            }

            // 무한 스크롤 감지: isLoadingMore 전환 시 LaunchedEffect가 취소되지 않도록 sessionVersion/listState만 키로 사용
            LaunchedEffect(sessionVersion, listState) {
                snapshotFlow {
                    val layout = listState.layoutInfo
                    val total = layout.totalItemsCount
                    val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                    val nearEnd = total > 0 && lastVisible >= (total - 4).coerceAtLeast(0)
                    nearEnd && nextToken != null && !isLoadingMore && loadMoreError == null
                }.collect { shouldTrigger ->
                    if (shouldTrigger) {
                        loadNextPageAction()
                    }
                }
            }

            val onTimestampClick: (Long, String) -> Unit = { ms, label ->
                val playing = container.player.currentSong.value
                val playingStreamId = playing?.let { container.versions.streamedOf(it.id) ?: it.id }
                if (playing != null && (playing.id == videoId || playingStreamId == videoId)) {
                    container.player.seekTo(ms)
                    com.prism.music.ui.components.NoctToast.show(context, trBi("%s 으로 이동", "Jumped to %s", label))
                } else {
                    com.prism.music.ui.components.NoctToast.show(
                        context,
                        trBi("현재 재생 중인 곡에서만 타임스탬프 이동이 가능합니다", "Timestamp jump is available only for the currently playing track"),
                    )
                }
            }

            val isNewestMode = remember(sortOptions, localSortByLikes) {
                isNewestSortSelected(sortOptions, localSortByLikes)
            }
            val displayedComments by remember(sortOptions, localSortByLikes, isNewestMode) {
                androidx.compose.runtime.derivedStateOf {
                    reorderCommentsForSort(
                        comments = comments.toList(),
                        isNewestMode = isNewestMode,
                        fromServerSort = sortOptions.isNotEmpty(),
                    )
                }
            }
            LaunchedEffect(isNewestMode, sessionVersion) {
                if (displayedComments.isNotEmpty()) {
                    listState.scrollToItem(0)
                }
            }

            val toggleLikeComment: (YouTubeComment, String?) -> Unit = { target, parentCommentId ->
                if (!innerTube.signedIn) {
                    com.prism.music.ui.components.NoctToast.show(
                        context,
                        trBi("댓글에 좋아요를 누르려면 YouTube 계정에 로그인해 주세요", "Sign in to your YouTube account to like comments"),
                    )
                } else {
                    fun updateItem(transform: (YouTubeComment) -> YouTubeComment): YouTubeComment? {
                        return if (parentCommentId == null) {
                            val i = comments.indexOfFirst { it.id == target.id }
                            if (i == -1) null else {
                                val prev = comments[i]
                                comments[i] = transform(prev)
                                prev
                            }
                        } else {
                            val pIdx = comments.indexOfFirst { it.id == parentCommentId }
                            if (pIdx == -1) null else {
                                val parent = comments[pIdx]
                                val rIdx = parent.replies.indexOfFirst { it.id == target.id }
                                if (rIdx == -1) null else {
                                    val prev = parent.replies[rIdx]
                                    val updatedReplies = parent.replies.toMutableList().apply {
                                        this[rIdx] = transform(prev)
                                    }
                                    comments[pIdx] = parent.copy(replies = updatedReplies)
                                    prev
                                }
                            }
                        }
                    }

                    val latest = if (parentCommentId == null) {
                        comments.firstOrNull { it.id == target.id }
                    } else {
                        comments.firstOrNull { it.id == parentCommentId }?.replies?.firstOrNull { it.id == target.id }
                    }
                    if (latest != null && !latest.isLiking) {
                        val nextLiked = !latest.isLiked
                        val token = if (nextLiked) latest.likeAction else latest.unlikeAction
                        if (token.isNullOrBlank()) {
                            com.prism.music.ui.components.NoctToast.show(
                                context,
                                trBi("이 댓글은 좋아요를 누를 수 없습니다", "Can't like this comment right now"),
                            )
                        } else {
                            haptics.lyricMicroTap()
                            val nextCount = YouTubeCommentsRepository.resolveNextLikeCount(
                                currentCount = latest.likeCount,
                                likeCountNotLiked = latest.likeCountNotLiked,
                                likeCountLiked = latest.likeCountLiked,
                                targetLiked = nextLiked,
                            )
                            val ver = sessionVersion
                            updateItem { it.copy(isLiked = nextLiked, likeCount = nextCount, isLiking = true) }
                            scope.launch {
                                val res = YouTubeCommentsRepository.performCommentLike(innerTube, latest, nextLiked)
                                if (sessionVersion != ver) return@launch
                                res.onSuccess {
                                    updateItem { it.copy(isLiking = false) }
                                }.onFailure { err ->
                                    updateItem {
                                        it.copy(
                                            isLiked = latest.isLiked,
                                            likeCount = latest.likeCount,
                                            isLiking = false,
                                        )
                                    }
                                    com.prism.music.ui.components.NoctToast.show(
                                        context,
                                        err.message ?: trBi("댓글 좋아요 처리에 실패했습니다", "Couldn't update comment like"),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = fillHeight),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(
                    items = displayedComments,
                    key = { _, item -> item.id }
                ) { idx, comment ->
                    val cacheId = if (isKoreanLocale()) comment.id else "${comment.id}__en"
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (idx > 0) {
                            androidx.compose.material3.HorizontalDivider(
                                thickness = 0.5.dp,
                                color = Color.White.copy(alpha = 0.05f),
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                        }
                        CommentRow(
                        comment = comment,
                        batchTranslatedText = batchTranslatedMap[cacheId],
                        batchAutoShown = batchAutoShownIds[cacheId] == true,
                        onTimestampClick = onTimestampClick,
                        onToggleLike = { toggleLikeComment(comment, null) },
                        onToggleReplyLike = { reply -> toggleLikeComment(reply, comment.id) },
                        onToggleReplies = {
                            val idx = comments.indexOfFirst { it.id == comment.id }
                            if (idx == -1) return@CommentRow
                            val current = comments[idx]
                            if (current.isRepliesExpanded) {
                                comments[idx] = current.copy(isRepliesExpanded = false)
                            } else if (current.replies.isNotEmpty()) {
                                comments[idx] = current.copy(isRepliesExpanded = true)
                            } else if (current.replyToken != null) {
                                val ver = sessionVersion
                                comments[idx] = current.copy(isLoadingReplies = true)
                                scope.launch {
                                    val repRes = YouTubeCommentsRepository.loadReplies(innerTube, current.replyToken)
                                    if (sessionVersion != ver) return@launch
                                    val targetIdx = comments.indexOfFirst { it.id == current.id }
                                    if (targetIdx == -1) return@launch
                                    val latest = comments[targetIdx]
                                    repRes.onSuccess { (repList, nextRepToken) ->
                                        comments[targetIdx] = latest.copy(
                                            replies = repList,
                                            nextReplyToken = nextRepToken,
                                            isLoadingReplies = false,
                                            isRepliesExpanded = true
                                        )
                                    }.onFailure {
                                        comments[targetIdx] = latest.copy(isLoadingReplies = false)
                                    }
                                }
                            }
                        },
                        onLoadMoreReplies = {
                            val idx = comments.indexOfFirst { it.id == comment.id }
                            if (idx == -1) return@CommentRow
                            val current = comments[idx]
                            val repToken = current.nextReplyToken ?: return@CommentRow
                            val ver = sessionVersion
                            comments[idx] = current.copy(isLoadingReplies = true)
                            scope.launch {
                                val repRes = YouTubeCommentsRepository.loadReplies(innerTube, repToken)
                                if (sessionVersion != ver) return@launch
                                val targetIdx = comments.indexOfFirst { it.id == current.id }
                                if (targetIdx == -1) return@launch
                                val latest = comments[targetIdx]
                                repRes.onSuccess { (moreRep, nextRepToken) ->
                                    val existingRepIds = latest.replies.mapTo(HashSet()) { it.id }
                                    val freshRep = moreRep.filter { it.id !in existingRepIds }
                                    comments[targetIdx] = latest.copy(
                                        replies = latest.replies + freshRep,
                                        nextReplyToken = if (nextRepToken == repToken || freshRep.isEmpty()) null else nextRepToken,
                                        isLoadingReplies = false
                                    )
                                }.onFailure {
                                    comments[targetIdx] = latest.copy(isLoadingReplies = false)
                                }
                            }
                        }
                    )
                    }
                }

                // 하단 추가 로딩 / 수동 더보기 / 오류 재시도 푸터
                if (isLoadingMore || nextToken != null || loadMoreError != null) {
                    item(key = "__comments_footer__") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                isLoadingMore -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        NoctLoadingRing(
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Text(
                                            text = trBi("댓글 더 불러오는 중...", "Loading more comments..."),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                loadMoreError != null -> {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = loadMoreError ?: trBi("추가 댓글을 불러오지 못했습니다.", "Couldn't load more comments."),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                        TextButton(onClick = loadNextPageAction) {
                                            Text(trBi("다시 불러오기", "Retry"))
                                        }
                                    }
                                }
                                nextToken != null -> {
                                    TextButton(onClick = loadNextPageAction) {
                                        Text(trBi("댓글 더 보기 (%d개 로드됨)", "Load more comments (%d loaded)", comments.size))
                                    }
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
private fun CommentsSummaryCard(
    summaryText: String?,
    summaryError: String?,
    summaryStatus: String?,
    isSummarizing: Boolean,
    analyzedCount: Int,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val dark = com.prism.music.ui.theme.LocalIsDark.current
    val accent = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.primary, dark)
    val cardShape = RoundedCornerShape(CustomLiquidGlass.OBSIDIAN_SHEET_GROUP_RADIUS)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(cardShape)
            .background(ObsidianColors.SurfaceLevel1)
            .obsidianSpecularStroke(cardShape, ObsidianStrokeTier.Level1)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = CustomCommentIcons.Sparkle,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = accent
                )
                Text(
                    text = if (analyzedCount > 0) {
                        trBi("AI 댓글 요약 (%d개 · 인기 우선)", "AI Summary (%d · Top first)", analyzedCount)
                    } else {
                        trBi("AI 댓글 요약", "AI Comment Summary")
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!isSummarizing) {
                    TextButton(
                        onClick = onRefresh,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("comments_summary_card_refresh_button"),
                    ) {
                        Text(trBi("새로고침", "Refresh"), fontSize = 12.sp)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(trBi("접기", "Hide"), fontSize = 12.sp)
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        when {
            isSummarizing -> {
                Row(
                    modifier = Modifier.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    NoctLoadingRing(
                        modifier = Modifier.size(16.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = summaryStatus ?: trBi("인기 댓글 중심으로 반응을 분석하고 있습니다...", "Analyzing top comments..."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            summaryError != null -> {
                Text(
                    text = summaryError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            !summaryText.isNullOrBlank() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

internal fun parseCommentLikesCount(raw: String?): Long {
    if (raw.isNullOrBlank()) return 0L
    val cleaned = raw.trim().replace(",", "").replace(" ", "")
    val koMan = Regex("""^([0-9]+(?:\.[0-9]+)?)만$""").matchEntire(cleaned)
    if (koMan != null) return ((koMan.groupValues[1].toDoubleOrNull() ?: 0.0) * 10_000.0).toLong()
    val koCheon = Regex("""^([0-9]+(?:\.[0-9]+)?)천$""").matchEntire(cleaned)
    if (koCheon != null) return ((koCheon.groupValues[1].toDoubleOrNull() ?: 0.0) * 1_000.0).toLong()
    val suffix = cleaned.lastOrNull()?.uppercaseChar()
    val numPart = cleaned.dropLast(1).toDoubleOrNull()
    return when {
        suffix == 'K' && numPart != null -> (numPart * 1_000.0).toLong()
        suffix == 'M' && numPart != null -> (numPart * 1_000_000.0).toLong()
        else -> cleaned.filter { it.isDigit() }.toLongOrNull() ?: 0L
    }
}

/**
 * 유튜브 댓글 상대 시간 문자열("3분 전", "2 hours ago", "5日前", "1년 전" 등)을 분 단위 경과 시간으로 환산합니다.
 * 최신 댓글일수록 작은 값을 반환합니다.
 */
internal fun parseCommentAgeMinutes(publishedTime: String?): Long {
    if (publishedTime.isNullOrBlank()) return Long.MAX_VALUE / 2
    val raw = publishedTime.trim().lowercase(java.util.Locale.US)
    if ("방금" in raw || "just now" in raw || "now" == raw || "たった今" in raw) return 0L
    val num = Regex("""(\d+)""").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: return Long.MAX_VALUE / 2
    return when {
        "초" in raw || "second" in raw || "sec" in raw || "秒" in raw -> (num / 60L).coerceAtLeast(0L)
        "분" in raw || "minute" in raw || "min" in raw || "分" in raw -> num
        "시간" in raw || "hour" in raw || "hr" in raw || "時間" in raw -> num * 60L
        "일" in raw || "day" in raw || "日" in raw -> num * 1_440L
        "주" in raw || "week" in raw || "週" in raw -> num * 10_080L
        "개월" in raw || "달" in raw || "month" in raw || "か月" in raw || "ヶ月" in raw || "カ月" in raw -> num * 43_200L
        "년" in raw || "year" in raw || "年" in raw -> num * 525_600L
        else -> Long.MAX_VALUE / 2
    }
}

internal fun isNewestSortSelected(
    sortOptions: List<CommentsSortOption>,
    localSortByLikes: Boolean,
): Boolean {
    if (sortOptions.isEmpty()) return !localSortByLikes
    val selectedIdx = sortOptions.indexOfFirst { it.isSelected }
    if (selectedIdx < 0) return false
    val title = sortOptions[selectedIdx].title.lowercase(java.util.Locale.US)
    if ("최신" in title || "newest" in title || "recent" in title || "新しい" in title) return true
    if ("인기" in title || "top" in title || "人気" in title) return false
    return selectedIdx > 0
}

/**
 * 댓글 정렬 모드(인기순 / 최신순)에 맞게 목록을 정리합니다.
 * - 최신순 전환 시 YouTube가 최상단에 계속 고정해 내려주는 고정(Pinned) 댓글을 시간순 위치로 이동시켜
 *   실제 가장 최신 댓글이 최상단에 표시되도록 합니다.
 * - 서버 정렬 토큰이 없는 로컬 폴백 모드에서는 인기순(좋아요 내림차순)과 최신순(경과 시간 오름차순)을 정확히 구분 정렬합니다.
 */
internal fun reorderCommentsForSort(
    comments: List<YouTubeComment>,
    isNewestMode: Boolean,
    fromServerSort: Boolean,
): List<YouTubeComment> {
    if (comments.size <= 1) return comments
    if (!fromServerSort) {
        return if (isNewestMode) {
            comments.sortedBy { parseCommentAgeMinutes(it.publishedTime) }
        } else {
            comments.sortedByDescending { parseCommentLikesCount(it.likeCount) }
        }
    }
    if (!isNewestMode) return comments

    val first = comments[0]
    val firstAge = parseCommentAgeMinutes(first.publishedTime)
    val secondAge = parseCommentAgeMinutes(comments[1].publishedTime)
    val looksPinnedAtTop = first.isPinned || (
        firstAge < Long.MAX_VALUE / 4 &&
            secondAge < Long.MAX_VALUE / 4 &&
            firstAge >= 60L &&
            firstAge > secondAge * 2L
        )
    if (!looksPinnedAtTop) return comments

    val rest = comments.drop(1).toMutableList()
    val insertIdx = rest.indexOfFirst { parseCommentAgeMinutes(it.publishedTime) >= firstAge }
    if (insertIdx == -1) rest.add(first) else rest.add(insertIdx, first)
    return rest
}

@Composable
private fun CommentsHeader(
    totalCount: String?,
    sortOptions: List<CommentsSortOption>,
    localSortByLikes: Boolean,
    onSelectLocalSort: (Boolean) -> Unit,
    canSummarize: Boolean,
    summaryExpanded: Boolean,
    isSummarizing: Boolean,
    onToggleSummary: () -> Unit,
    onRefreshSummary: () -> Unit,
    isBatchTranslating: Boolean,
    batchTranslateDone: Int,
    batchTranslateTotal: Int,
    onToggleBatchTranslate: () -> Unit,
    onSelectSort: (CommentsSortOption) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = trBi("댓글", "Comments"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                val cleanedCount = totalCount
                    ?.trim()
                    ?.replace(Regex("^(댓글|Comments?)\\s*", RegexOption.IGNORE_CASE), "")
                    ?.trim()
                if (!cleanedCount.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = cleanedCount,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (canSummarize) {
                    val summaryShape = RoundedCornerShape(4.dp)
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onToggleSummary)
                            .testTag("comments_summary_toggle_button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(summaryShape)
                                .background(
                                    if (summaryExpanded) ObsidianColors.AnchorFill
                                    else ObsidianColors.SurfaceLevel2,
                                )
                                .then(
                                    if (summaryExpanded) Modifier
                                    else Modifier.obsidianSpecularStroke(summaryShape, ObsidianStrokeTier.Level2),
                                )
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (isSummarizing) {
                                NoctLoadingRing(
                                    modifier = Modifier.size(13.dp),
                                    color = if (summaryExpanded) ObsidianColors.AnchorInk
                                    else MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Icon(
                                    imageVector = CustomCommentIcons.Sparkle,
                                    contentDescription = trBi("AI 댓글 요약", "AI Summary"),
                                    modifier = Modifier.size(14.dp),
                                    tint = if (summaryExpanded) ObsidianColors.AnchorInk
                                    else MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                text = if (summaryExpanded) trBi("요약 접기", "Hide") else trBi("AI 댓글 요약", "AI Summary"),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (summaryExpanded) ObsidianColors.AnchorInk
                                else ObsidianColors.TextPrimary
                            )
                        }
                    }

                    // AI 댓글 요약 수동 새로고침 버튼 (48dp 터치 영역)
                    IconButton(
                        onClick = onRefreshSummary,
                        enabled = !isSummarizing,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("comments_summary_refresh_button"),
                    ) {
                        Icon(
                            imageVector = PrismIcons.Refresh,
                            contentDescription = trBi("AI 댓글 요약 새로고침", "Refresh AI comment summary"),
                            modifier = Modifier.size(20.dp),
                            tint = if (isSummarizing) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            else MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("comments_close_button"),
                ) {
                    Icon(
                        imageVector = PrismIcons.Close,
                        contentDescription = trBi("닫기", "Close"),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // 정렬 옵션 칩 + 보이는 댓글 일괄 번역 액션 바
        val sortDark = com.prism.music.ui.theme.LocalIsDark.current
        val sortAccent = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.primary, sortDark)
        @Composable
        fun CommentGlassSortChip(
            label: String,
            selected: Boolean,
            onClick: () -> Unit,
        ) {
            val chipInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val chipShape = RoundedCornerShape(4.dp)
            Box(
                modifier = with(CustomLiquidGlass) {
                    Modifier.liquidGlassPress(chipInteraction, scaleDown = LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
                }
                    .minimumInteractiveComponentSize()
                    .clickable(interactionSource = chipInteraction, indication = null, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(chipShape)
                        .background(
                            if (selected) ObsidianColors.AnchorFill
                            else ObsidianColors.SurfaceLevel2,
                        )
                        .then(
                            if (selected) Modifier
                            else Modifier.obsidianSpecularStroke(chipShape, ObsidianStrokeTier.Level2),
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) com.prism.music.ui.theme.obsidian.ObsidianColors.AnchorInk
                        else com.prism.music.ui.theme.obsidian.ObsidianColors.TextSecondary,
                        maxLines = 1,
                    )
                }
            }
        }

        if (sortOptions.isNotEmpty() || canSummarize) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (sortOptions.isNotEmpty()) {
                        sortOptions.forEach { opt ->
                            CommentGlassSortChip(
                                label = opt.title,
                                selected = opt.isSelected,
                                onClick = { if (!opt.isSelected) onSelectSort(opt) },
                            )
                        }
                    } else if (canSummarize) {
                        CommentGlassSortChip(
                            label = trBi("인기순", "Top"),
                            selected = localSortByLikes,
                            onClick = { onSelectLocalSort(true) },
                        )
                        CommentGlassSortChip(
                            label = trBi("최신순", "Newest"),
                            selected = !localSortByLikes,
                            onClick = { onSelectLocalSort(false) },
                        )
                    }
                }

                // 보이는 댓글 일괄 번역 버튼 (12건 배치 처리 · 진행률 표시 · 중단 가능 · 48dp 터치 영역)
                if (canSummarize) {
                    val batchShape = RoundedCornerShape(4.dp)
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onToggleBatchTranslate)
                            .testTag("comments_batch_translate_button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(batchShape)
                                .background(ObsidianColors.SurfaceLevel2)
                                .obsidianSpecularStroke(batchShape, ObsidianStrokeTier.Level2)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (isBatchTranslating) {
                                com.prism.music.ui.theme.obsidian.ObsidianMicroLedDot(
                                    color = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticError,
                                )
                                Icon(
                                    imageVector = PrismIcons.Close,
                                    contentDescription = trBi("일괄 번역 중단", "Stop batch translation"),
                                    modifier = Modifier.size(14.dp),
                                    tint = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticError,
                                )
                                Text(
                                    text = trBi("중단 %d/%d", "Stop %d/%d", batchTranslateDone, batchTranslateTotal),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticError,
                                    maxLines = 1,
                                )
                            } else {
                                Icon(
                                    imageVector = PrismIcons.Globe,
                                    contentDescription = trBi("보이는 댓글 일괄 번역", "Translate visible comments"),
                                    modifier = Modifier.size(14.dp),
                                    tint = ObsidianColors.TextPrimary,
                                )
                                Text(
                                    text = trBi("보이는 댓글 일괄 번역", "Batch translate"),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ObsidianColors.TextPrimary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Unified Obsidian monochrome avatar for YouTube comments & replies:
 * - Renders `#1E1E24` (`ObsidianColors.SurfaceLevel2`) circle + `#9E9EAA` silver person silhouette
 *   matching Home/Settings (`ObsidianAccountAvatarImage`) whenever no photo exists or YouTube serves
 *   a flat/pure-white default avatar, keeping the `인기순` pure-white anchor visually uncontested.
 */
@Composable
private fun CommentAuthorAvatar(
    avatarUrl: String?,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(ObsidianColors.SurfaceLevel2)
            .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2),
        contentAlignment = Alignment.Center,
    ) {
        com.prism.music.ui.screens.ObsidianAccountAvatarImage(
            url = avatarUrl?.takeIf { it.isNotBlank() },
            description = null,
            iconSize = iconSize,
        )
    }
}

@Composable
private fun CommentRow(
    comment: YouTubeComment,
    batchTranslatedText: String? = null,
    batchAutoShown: Boolean = false,
    onTimestampClick: (Long, String) -> Unit,
    onToggleLike: () -> Unit,
    onToggleReplyLike: (YouTubeComment) -> Unit,
    onToggleReplies: () -> Unit,
    onLoadMoreReplies: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        // 프로필 이미지 (기본/단색/순백 아바타 → #1E1E24 + #9E9EAA 실버 실루엣 통일)
        CommentAuthorAvatar(
            avatarUrl = comment.authorAvatarUrl,
            size = 36.dp,
            iconSize = 19.dp,
        )

        // 댓글 본문 내용
        Column(modifier = Modifier.weight(1f)) {
            // 작성자 & 작성 시간 & 배지
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = comment.authorName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (comment.isCreator) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = trBi("작성자", "Creator"),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (comment.isPinned) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = PrismIcons.Pin,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = com.prism.music.ui.theme.obsidian.ObsidianColors.TextSecondary,
                        )
                        Text(
                            text = trBi("고정됨", "Pinned"),
                            color = com.prism.music.ui.theme.obsidian.ObsidianColors.TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Text(
                    text = comment.publishedTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(4.dp))

            val context = LocalContext.current
            val http = LocalContainer.current.http
            val scope = rememberCoroutineScope()
            val koreanUi = isKoreanLocale()
            val translateTarget = if (koreanUi) "ko" else "en"
            val commentCacheId = if (koreanUi) comment.id else "${comment.id}__en"
            var isTranslated by remember(commentCacheId) { mutableStateOf(batchAutoShown && batchTranslatedText != null) }
            var translatedText by remember(commentCacheId) {
                mutableStateOf(batchTranslatedText ?: CustomTranslationManager.getCachedCommentTranslation(commentCacheId, translateTarget))
            }
            var isTranslating by remember(commentCacheId) { mutableStateOf(false) }

            LaunchedEffect(batchTranslatedText, batchAutoShown) {
                if (batchTranslatedText != null) {
                    translatedText = batchTranslatedText
                    if (batchAutoShown) {
                        isTranslated = true
                    }
                }
            }

            // 댓글 텍스트 (타임스탬프 2:30 등 자동 감지 및 클릭 시 즉시 이동)
            val displayedText = if (isTranslated && translatedText != null) translatedText!! else comment.text
            TimestampClickableText(
                text = displayedText,
                style = CustomScriptLocale.applyScriptLocale(MaterialTheme.typography.bodyMedium, displayedText),
                color = MaterialTheme.colorScheme.onSurface,
                linkColor = MaterialTheme.colorScheme.primary,
                onTimestampClick = onTimestampClick,
            )

            val showTranslate = if (koreanUi) {
                !CustomTranslationManager.isKorean(comment.text)
            } else {
                comment.text.any { it.isLetter() && it.code > 127 }
            }
            if (showTranslate) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = !isTranslating) {
                            if (isTranslated) {
                                isTranslated = false
                            } else {
                                if (translatedText != null) {
                                    isTranslated = true
                                } else {
                                    scope.launch {
                                        isTranslating = true
                                        val res = CustomTranslationManager.translateComment(
                                            context = context,
                                            http = http,
                                            commentId = commentCacheId,
                                            text = comment.text,
                                            targetLang = translateTarget,
                                        )
                                        translatedText = res
                                        isTranslated = true
                                        isTranslating = false
                                    }
                                }
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 10.dp)
                        .testTag("comment_translate_button_${comment.id}")
                ) {
                    Text(
                        text = if (isTranslated) trBi("원문 보기", "See original") else trBi("한국어로 번역", "Translate to English"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (isTranslating) {
                        Spacer(Modifier.width(6.dp))
                        NoctLoadingRing(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            // 좋아요 (터치 가능, 48dp 접근성 터치 영역) & 크리에이터 하트
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val likedTint = if (comment.isLiked) ObsidianColors.TextPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(
                            enabled = !comment.isLiking,
                            onClickLabel = if (comment.isLiked) trBi("좋아요 취소", "Unlike comment") else trBi("좋아요", "Like comment"),
                            onClick = onToggleLike,
                        )
                        .testTag("comment_like_button_${comment.id}"),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = if (comment.isLiked) CustomCommentIcons.ThumbUpFilled else CustomCommentIcons.ThumbUp,
                            contentDescription = if (comment.isLiked) trBi("좋아요 취소", "Unlike") else trBi("좋아요", "Like"),
                            modifier = Modifier.size(15.dp),
                            tint = likedTint,
                        )
                        if (!comment.likeCount.isNullOrBlank()) {
                            Text(
                                text = comment.likeCount,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (comment.isLiked) FontWeight.SemiBold else FontWeight.Normal,
                                color = likedTint,
                            )
                        }
                    }
                }

                if (comment.isHearted) {
                    Icon(
                        imageVector = CustomCommentIcons.Heart,
                        contentDescription = trBi("크리에이터 하트", "Creator heart"),
                        modifier = Modifier.size(14.dp),
                        tint = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticError
                    )
                }
            }

            // 대댓글(답글) 토글 버튼
            if (!comment.replyCountText.isNullOrBlank() || comment.replyToken != null) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(onClick = onToggleReplies)
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val replyLabel = comment.replyCountText ?: trBi("답글", "Replies")
                    Text(
                        text = if (comment.isRepliesExpanded) trBi("답글 접기 ▴", "Hide replies ▴") else "$replyLabel >",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    if (comment.isLoadingReplies) {
                        Spacer(Modifier.width(6.dp))
                        NoctLoadingRing(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // 펼쳐진 대댓글 목록
                AnimatedVisibility(visible = comment.isRepliesExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        comment.replies.forEach { reply ->
                            ReplyRow(
                                reply = reply,
                                onTimestampClick = onTimestampClick,
                                onToggleLike = { onToggleReplyLike(reply) },
                            )
                        }

                        if (comment.nextReplyToken != null) {
                            TextButton(
                                onClick = onLoadMoreReplies,
                                modifier = Modifier.padding(start = 32.dp)
                            ) {
                                Text(
                                    text = trBi("답글 더보기...", "Show more replies..."),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary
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
private fun ReplyRow(
    reply: YouTubeComment,
    onTimestampClick: (Long, String) -> Unit,
    onToggleLike: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        CommentAuthorAvatar(
            avatarUrl = reply.authorAvatarUrl,
            size = 28.dp,
            iconSize = 15.dp,
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = reply.authorName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (reply.isCreator) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = trBi("작성자", "Creator"),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = reply.publishedTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(2.dp))

            val context = LocalContext.current
            val http = LocalContainer.current.http
            val scope = rememberCoroutineScope()
            val koreanUi = isKoreanLocale()
            val translateTarget = if (koreanUi) "ko" else "en"
            val replyCacheId = if (koreanUi) reply.id else "${reply.id}__en"
            var isTranslated by remember(replyCacheId) {
                mutableStateOf(CustomTranslationManager.getCachedCommentTranslation(replyCacheId, translateTarget) != null)
            }
            var translatedText by remember(replyCacheId) {
                mutableStateOf(CustomTranslationManager.getCachedCommentTranslation(replyCacheId, translateTarget))
            }
            var isTranslating by remember(replyCacheId) { mutableStateOf(false) }

            TimestampClickableText(
                text = if (isTranslated && translatedText != null) translatedText!! else reply.text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                linkColor = MaterialTheme.colorScheme.primary,
                onTimestampClick = onTimestampClick,
            )

            val showTranslate = if (koreanUi) {
                !CustomTranslationManager.isKorean(reply.text)
            } else {
                reply.text.any { it.isLetter() && it.code > 127 }
            }
            if (showTranslate) {
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = !isTranslating) {
                            if (isTranslated) {
                                isTranslated = false
                            } else {
                                if (translatedText != null) {
                                    isTranslated = true
                                } else {
                                    scope.launch {
                                        isTranslating = true
                                        val res = CustomTranslationManager.translateComment(
                                            context = context,
                                            http = http,
                                            commentId = replyCacheId,
                                            text = reply.text,
                                            targetLang = translateTarget,
                                        )
                                        translatedText = res
                                        isTranslated = true
                                        isTranslating = false
                                    }
                                }
                            }
                        }
                        .padding(vertical = 2.dp)
                ) {
                    Text(
                        text = if (isTranslated) trBi("원문 보기", "See original") else trBi("한국어로 번역", "Translate to English"),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isTranslating) {
                        Spacer(Modifier.width(4.dp))
                        NoctLoadingRing(
                            modifier = Modifier.size(10.dp),
                            strokeWidth = 1.2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val replyLikeTint = if (reply.isLiked) ObsidianColors.TextPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(
                            enabled = !reply.isLiking,
                            onClickLabel = if (reply.isLiked) trBi("좋아요 취소", "Unlike reply") else trBi("좋아요", "Like reply"),
                            onClick = onToggleLike,
                        )
                        .testTag("reply_like_button_${reply.id}"),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (reply.isLiked) CustomCommentIcons.ThumbUpFilled else CustomCommentIcons.ThumbUp,
                            contentDescription = if (reply.isLiked) trBi("좋아요 취소", "Unlike") else trBi("좋아요", "Like"),
                            modifier = Modifier.size(13.dp),
                            tint = replyLikeTint,
                        )
                        if (!reply.likeCount.isNullOrBlank()) {
                            Text(
                                text = reply.likeCount,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (reply.isLiked) FontWeight.SemiBold else FontWeight.Normal,
                                color = replyLikeTint,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }

                if (reply.isHearted) {
                    Icon(
                        imageVector = CustomCommentIcons.Heart,
                        contentDescription = trBi("크리에이터 하트", "Creator heart"),
                        modifier = Modifier.size(12.dp),
                        tint = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticError
                    )
                }
            }
        }
    }
}
