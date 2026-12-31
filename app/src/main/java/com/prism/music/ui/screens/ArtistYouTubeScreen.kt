package com.prism.music.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.offline.Download
import coil3.compose.AsyncImage
import com.prism.music.R
import com.prism.music.custom.CustomCommentIcons
import com.prism.music.custom.CustomVideoDetails
import com.prism.music.custom.TimestampClickableText
import com.prism.music.custom.YouTubeCommentsSheet
import com.prism.music.data.innertube.YouTubeChannelApi
import com.prism.music.data.innertube.YouTubeChannelPage
import com.prism.music.data.innertube.YouTubeChannelPlaylistItem
import com.prism.music.data.innertube.YouTubeChannelSummary
import com.prism.music.data.innertube.YouTubeChannelTabKind
import com.prism.music.data.innertube.YouTubeSortOrder
import com.prism.music.data.innertube.YouTubeVideoItem
import com.prism.music.playback.YouTubeVideoRegistry
import com.prism.music.tr
import com.prism.music.trBi
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.Routes
import com.prism.music.ui.components.ActionGroup
import com.prism.music.ui.components.ActionHeader
import com.prism.music.ui.components.ActionItem
import com.prism.music.ui.components.ActionSheet
import com.prism.music.ui.components.Artwork
import com.prism.music.ui.components.EmptyState
import com.prism.music.ui.components.ErrorState
import com.prism.music.ui.components.NoctToast
import com.prism.music.ui.components.PlaylistPicker
import com.prism.music.ui.components.PrismSheet
import com.prism.music.ui.components.RoundAction
import com.prism.music.ui.components.SubPage
import com.prism.music.ui.components.VideoQualityDownloadSheet
import com.prism.music.ui.components.runAction
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.NoctLoadingRing
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianDensity
import com.prism.music.ui.theme.obsidian.ObsidianFonts
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import com.prism.music.ui.theme.obsidian.rememberNoctHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full in-app YouTube Channel view for an artist's Official Artist Channel (OAC):
 * browse regular uploads (`동영상`), `Shorts`, `라이브`, and channel `재생목록`, sort by
 * `최신순 / 인기순 / 날짜순`, play directly inside NOCT via the hybrid Music/YouTube router,
 * save offline with the quality picker, or toggle Watch Later ("나중에 보기").
 */
@Composable
fun ArtistYouTubeScreen(
    channelId: String,
    artistName: String,
    artistId: String?,
    bottomPadding: Dp,
) {
    val c = LocalContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberNoctHaptics()

    var selectedTab by rememberSaveable { mutableStateOf(YouTubeChannelTabKind.VIDEOS) }
    var selectedSort by rememberSaveable { mutableStateOf(YouTubeSortOrder.LATEST) }
    var summary by remember(channelId) { mutableStateOf<YouTubeChannelSummary?>(null) }
    var rawLatestVideos by remember(channelId, selectedTab) { mutableStateOf<List<YouTubeVideoItem>>(emptyList()) }
    var rawLatestContinuation by remember(channelId, selectedTab) { mutableStateOf<String?>(null) }
    var videos by remember(channelId, selectedTab) { mutableStateOf<List<YouTubeVideoItem>>(emptyList()) }
    var playlists by remember(channelId, selectedTab) { mutableStateOf<List<YouTubeChannelPlaylistItem>>(emptyList()) }
    var sortTokens by remember(channelId, selectedTab) { mutableStateOf<Map<YouTubeSortOrder, String>>(emptyMap()) }
    var continuation by remember(channelId, selectedTab) { mutableStateOf<String?>(null) }
    var usingClientSort by remember(channelId, selectedTab) { mutableStateOf(false) }
    var loading by remember(channelId, selectedTab) { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember(channelId, selectedTab) { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }

    var actionVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }
    var downloadVideoTarget by remember { mutableStateOf<YouTubeVideoItem?>(null) }
    var commentsVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }
    var detailsVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }

    // In-channel video search state
    var searchOpen by rememberSaveable(channelId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(channelId) { mutableStateOf("") }
    var searchSubmitTick by remember(channelId) { mutableStateOf(0) }
    var lastImmediateTick by remember(channelId) { mutableStateOf(0) }
    var searchResults by remember(channelId) { mutableStateOf<List<YouTubeVideoItem>>(emptyList()) }
    var searchContinuation by remember(channelId) { mutableStateOf<String?>(null) }
    var searchLoading by remember(channelId) { mutableStateOf(false) }
    var searchLoadingMore by remember(channelId) { mutableStateOf(false) }
    var searchError by remember(channelId) { mutableStateOf<String?>(null) }
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    val watchLaterIds by c.watchLater.ids.collectAsState()
    val videoDownloads by c.videoState.collectAsState()
    val listState = rememberLazyListState()

    val isSearchActive = searchOpen && searchQuery.isNotBlank()

    fun closeChannelSearch() {
        keyboardController?.hide()
        searchOpen = false
        searchQuery = ""
        searchResults = emptyList()
        searchContinuation = null
        searchLoading = false
        searchLoadingMore = false
        searchError = null
    }

    BackHandler(enabled = searchOpen) {
        closeChannelSearch()
    }

    LaunchedEffect(channelId, selectedTab, reloadKey) {
        loading = true
        errorMsg = null
        selectedSort = YouTubeSortOrder.LATEST
        usingClientSort = false
        runCatching { c.youtubeChannels.loadChannelTab(channelId, selectedTab) }
            .onSuccess { page ->
                if (page.summary != null) summary = page.summary
                rawLatestVideos = page.videos
                rawLatestContinuation = page.continuation
                videos = page.videos
                playlists = page.playlists
                sortTokens = page.sortTokens
                continuation = page.continuation
                loading = false
            }
            .onFailure { e ->
                errorMsg = e.message ?: trBi("YouTube 채널을 불러오지 못했습니다", "Couldn't load YouTube channel")
                loading = false
            }
    }

    fun applySort(order: YouTubeSortOrder) {
        if (selectedSort == order) return
        val token = sortTokens[order]
        selectedSort = order
        haptics.lyricMicroTap()
        if (!token.isNullOrBlank()) {
            usingClientSort = false
            scope.launch {
                loading = true
                errorMsg = null
                runCatching { c.youtubeChannels.loadChannelTab(channelId, selectedTab, continuation = token) }
                    .onSuccess { page ->
                        videos = page.videos
                        continuation = page.continuation
                        if (order == YouTubeSortOrder.LATEST) {
                            rawLatestVideos = page.videos
                            rawLatestContinuation = page.continuation
                        }
                        loading = false
                    }
                    .onFailure { e ->
                        // Fall back cleanly to client-side sorting if YouTube refuses the sort continuation.
                        usingClientSort = true
                        videos = YouTubeChannelApi.sortVideosClientSide(rawLatestVideos, order)
                        continuation = null
                        errorMsg = null
                        loading = false
                    }
            }
        } else if (order == YouTubeSortOrder.LATEST) {
            usingClientSort = false
            videos = rawLatestVideos
            continuation = rawLatestContinuation
        } else {
            usingClientSort = true
            videos = YouTubeChannelApi.sortVideosClientSide(rawLatestVideos, order)
            continuation = null
        }
    }

    val headerTitle = summary?.title?.takeIf { it.isNotBlank() } ?: artistName.ifBlank { "YouTube" }

    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    // Debounced / IME-submitted in-channel search
    LaunchedEffect(channelId, searchOpen, searchQuery, searchSubmitTick) {
        if (!searchOpen) return@LaunchedEffect
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            searchResults = emptyList()
            searchContinuation = null
            searchLoading = false
            searchError = null
            return@LaunchedEffect
        }
        val immediate = searchSubmitTick != lastImmediateTick
        lastImmediateTick = searchSubmitTick
        searchLoading = true
        searchError = null
        if (!immediate) delay(350L)
        val fallbackPool = rawLatestVideos.ifEmpty { videos }
        runCatching {
            c.youtubeChannels.searchChannelVideos(
                channelId = channelId,
                query = trimmed,
                channelName = headerTitle,
                localFallback = fallbackPool,
            )
        }.onSuccess { page ->
            searchResults = page.videos
            searchContinuation = page.continuation
            searchLoading = false
        }.onFailure { e ->
            searchResults = emptyList()
            searchContinuation = null
            searchError = e.message ?: trBi("채널 동영상을 검색하지 못했습니다", "Couldn't search channel videos")
            searchLoading = false
        }
    }

    // Infinite scroll continuation (supports both in-channel search results and normal channel tabs)
    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (isSearchActive) {
                !searchLoading && !searchLoadingMore && !searchContinuation.isNullOrBlank() && total > 0 && last >= total - 4
            } else {
                !loading && !loadingMore && !continuation.isNullOrBlank() && total > 0 && last >= total - 4
            }
        }
    }
    LaunchedEffect(shouldLoadMore, continuation, searchContinuation, isSearchActive) {
        if (!shouldLoadMore) return@LaunchedEffect
        if (isSearchActive) {
            val token = searchContinuation ?: return@LaunchedEffect
            searchLoadingMore = true
            runCatching {
                c.youtubeChannels.searchChannelVideos(
                    channelId = channelId,
                    query = searchQuery.trim(),
                    channelName = headerTitle,
                    continuation = token,
                )
            }.onSuccess { next ->
                searchResults = (searchResults + next.videos).distinctBy { it.videoId }
                searchContinuation = next.continuation
            }
            searchLoadingMore = false
        } else {
            val token = continuation ?: return@LaunchedEffect
            loadingMore = true
            runCatching { c.youtubeChannels.loadChannelTab(channelId, selectedTab, continuation = token) }
                .onSuccess { next ->
                    if (selectedTab == YouTubeChannelTabKind.PLAYLISTS) {
                        playlists = (playlists + next.playlists).distinctBy { it.playlistId }
                    } else {
                        val merged = (videos + next.videos).distinctBy { it.videoId }
                        videos = merged
                        if (selectedSort == YouTubeSortOrder.LATEST && !usingClientSort) {
                            rawLatestVideos = merged
                            rawLatestContinuation = next.continuation
                        }
                    }
                    continuation = next.continuation
                }
            loadingMore = false
        }
    }

    val activeVideos = if (isSearchActive) searchResults else videos

    SubPage(
        title = headerTitle,
        bottomPadding = bottomPadding,
        state = listState,
        showLargeTitle = false,
        actions = {
            RoundAction(
                icon = if (searchOpen) PrismIcons.Close else PrismIcons.Search,
                description = if (searchOpen) trBi("검색 닫기", "Close search") else trBi("채널 내 검색", "Search in channel"),
                modifier = Modifier.testTag("channel_search_toggle_button"),
                bare = true,
            ) {
                haptics.lyricMicroTap()
                if (searchOpen) closeChannelSearch() else searchOpen = true
            }
            if (watchLaterIds.isNotEmpty()) {
                RoundAction(PrismIcons.BookmarkFilled, trBi("나중에 보기", "Watch Later"), bare = true) {
                    nav.go(Routes.WATCH_LATER)
                }
            }
            RoundAction(PrismIcons.OpenInNew, trBi("YouTube에서 열기", "Open in YouTube"), bare = true) {
                openExternalYouTubeUrl(context, "https://www.youtube.com/channel/$channelId")
            }
        },
    ) {
        if (searchOpen) {
            item("channel-search-bar") {
                ChannelVideoSearchBar(
                    query = searchQuery,
                    channelTitle = headerTitle,
                    resultCount = if (isSearchActive && !searchLoading && searchError == null) searchResults.size else null,
                    focusRequester = searchFocusRequester,
                    onQueryChange = { searchQuery = it },
                    onSubmit = {
                        keyboardController?.hide()
                        searchSubmitTick++
                    },
                    onClear = {
                        searchQuery = ""
                        searchResults = emptyList()
                        searchContinuation = null
                        searchError = null
                    },
                    onClose = ::closeChannelSearch,
                )
            }
        }

        if (isSearchActive) {
            when {
                searchLoading -> item("search-loading") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
                        NoctLoadingRing(modifier = Modifier.size(28.dp))
                    }
                }
                searchError != null -> item("search-error") {
                    ErrorState(searchError!!) { searchSubmitTick++ }
                }
                searchResults.isEmpty() -> item("search-empty") {
                    EmptyState(
                        PrismIcons.Search,
                        trBi("검색 결과 없음", "No videos found"),
                        trBi("'%s'에 일치하는 채널 동영상이 없습니다", "No videos matching \"%s\" in this channel", searchQuery.trim()),
                    )
                }
                else -> {
                    itemsIndexed(searchResults, key = { idx, v -> "srch:$idx:${v.videoId}" }) { idx, video ->
                        val dl = videoDownloads[video.videoId]
                        YouTubeVideoRow(
                            video = video,
                            savedWatchLater = video.videoId in watchLaterIds,
                            downloadState = dl?.state,
                            downloadPercent = dl?.percent ?: 0f,
                            showChannel = false,
                            onClick = {
                                c.player.playYouTubeVideos(
                                    searchResults,
                                    idx,
                                    "$headerTitle · ${searchQuery.trim()}",
                                    artistIdFallback = artistId,
                                )
                            },
                            onToggleWatchLater = {
                                val added = c.watchLater.toggle(
                                    song = video.toSong(artistIdFallback = artistId),
                                    viewCountText = video.viewCountText,
                                    publishedText = video.publishedText,
                                )
                                if (added) haptics.playlistAddedConfirm() else haptics.lyricMicroTap()
                                NoctToast.show(
                                    context,
                                    if (added) trBi("나중에 보기에 추가됨", "Added to Watch Later") else trBi("나중에 보기에서 삭제됨", "Removed from Watch Later"),
                                )
                            },
                            onMore = { actionVideo = video },
                        )
                    }
                }
            }

            if (searchLoadingMore) {
                item("search-loading-more") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                        NoctLoadingRing(modifier = Modifier.size(22.dp))
                    }
                }
            }
        } else {
            // Channel header card
            item("channel-header") {
                ChannelSummaryHeader(
                    title = headerTitle,
                    summary = summary,
                    playableCount = videos.size,
                    onPlayAll = {
                        if (videos.isNotEmpty()) {
                            haptics.playPauseToggle()
                            c.player.playYouTubeVideos(videos, 0, headerTitle, artistIdFallback = artistId)
                        }
                    },
                )
            }

            // NOCT v3.0 naked typographic primary tabs (동영상 · Shorts · 라이브 · 재생목록)
            item("channel-tabs") {
                val tabsToShow = remember(summary) {
                    val discovered = summary?.availableTabs?.keys.orEmpty()
                    if (discovered.isEmpty()) YouTubeChannelTabKind.entries
                    else YouTubeChannelTabKind.entries.filter { it == YouTubeChannelTabKind.VIDEOS || it in discovered }
                }
                com.prism.music.ui.components.ChipRow(
                    options = tabsToShow,
                    selected = { it == selectedTab },
                    label = { trBi(it.labelKo, it.labelEn) },
                    onSelect = { tab ->
                        if (selectedTab != tab) {
                            haptics.lyricMicroTap()
                            selectedTab = tab
                        }
                    },
                )
            }

            // Secondary sort row (최신순 · 인기순 · 오래된순) with 3.dp pure-white dot indicator
            if (selectedTab != YouTubeChannelTabKind.PLAYLISTS && (videos.isNotEmpty() || sortTokens.isNotEmpty())) {
                item("channel-sorts") {
                    com.prism.music.ui.components.SecondarySortRow(
                        options = YouTubeSortOrder.entries,
                        selected = selectedSort,
                        label = { trBi(it.labelKo, it.labelEn) },
                        onSelect = { applySort(it) },
                    )
                }
            }

            when {
                loading -> item("loading") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
                        NoctLoadingRing(modifier = Modifier.size(28.dp))
                    }
                }
                errorMsg != null -> item("error") {
                    ErrorState(errorMsg!!) { reloadKey++ }
                }
                selectedTab == YouTubeChannelTabKind.PLAYLISTS -> {
                    if (playlists.isEmpty()) {
                        item("empty-playlists") {
                            EmptyState(PrismIcons.PlaylistPlay, trBi("재생목록 없음", "No playlists"), trBi("이 채널에 공개된 재생목록이 없습니다", "No public playlists found on this channel"))
                        }
                    } else {
                        items(playlists, key = { "pl:${it.playlistId}" }) { pl ->
                            YouTubePlaylistCardRow(pl) {
                                nav.go(Routes.youtubePlaylist(pl.playlistId, pl.title))
                            }
                        }
                    }
                }
                selectedTab == YouTubeChannelTabKind.SHORTS -> {
                    if (videos.isEmpty()) {
                        item("empty-shorts") {
                            EmptyState(PrismIcons.Video, trBi("Shorts 없음", "No Shorts"), trBi("업로드된 Shorts 동영상이 없습니다", "No Shorts uploaded on this channel"))
                        }
                    } else {
                        val pairs = videos.chunked(2)
                        itemsIndexed(pairs, key = { rowIdx, pair -> "shorts:$rowIdx:${pair.first().videoId}" }) { rowIdx, pair ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                pair.forEachIndexed { colIdx, item ->
                                    val flatIndex = rowIdx * 2 + colIdx
                                    YouTubeShortGridCard(
                                        item = item,
                                        savedWatchLater = item.videoId in watchLaterIds,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            c.player.playYouTubeVideos(videos, flatIndex, "$headerTitle · Shorts", artistIdFallback = artistId)
                                        },
                                        onLongClick = { actionVideo = item },
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                else -> {
                    if (videos.isEmpty()) {
                        item("empty-videos") {
                            EmptyState(
                                PrismIcons.Video,
                                trBi("동영상 없음", "No videos"),
                                trBi("이 탭에 표시할 동영상이 없습니다", "No videos available in this tab"),
                            )
                        }
                    } else {
                        itemsIndexed(videos, key = { idx, v -> "v:$idx:${v.videoId}" }) { idx, video ->
                            val dl = videoDownloads[video.videoId]
                            YouTubeVideoRow(
                                video = video,
                                savedWatchLater = video.videoId in watchLaterIds,
                                downloadState = dl?.state,
                                downloadPercent = dl?.percent ?: 0f,
                                showChannel = false,
                                onClick = {
                                    c.player.playYouTubeVideos(videos, idx, headerTitle, artistIdFallback = artistId)
                                },
                                onToggleWatchLater = {
                                    val added = c.watchLater.toggle(
                                        song = video.toSong(artistIdFallback = artistId),
                                        viewCountText = video.viewCountText,
                                        publishedText = video.publishedText,
                                    )
                                    if (added) haptics.playlistAddedConfirm() else haptics.lyricMicroTap()
                                    NoctToast.show(
                                        context,
                                        if (added) trBi("나중에 보기에 추가됨", "Added to Watch Later") else trBi("나중에 보기에서 삭제됨", "Removed from Watch Later"),
                                    )
                                },
                                onMore = { actionVideo = video },
                            )
                        }
                    }
                }
            }

            if (loadingMore) {
                item("loading-more") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                        NoctLoadingRing(modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }

    actionVideo?.let { target ->
        YouTubeVideoActionSheet(
            video = target,
            artistIdFallback = artistId,
            onPlay = {
                val idx = activeVideos.indexOfFirst { it.videoId == target.videoId }.coerceAtLeast(0)
                c.player.playYouTubeVideos(if (activeVideos.isNotEmpty()) activeVideos else listOf(target), idx, headerTitle, artistIdFallback = artistId)
            },
            onDownloadQuality = { downloadVideoTarget = target },
            onComments = { commentsVideo = target },
            onDetails = { detailsVideo = target },
            onDismiss = { actionVideo = null },
        )
    }
    downloadVideoTarget?.let { target ->
        VideoQualityDownloadSheet(
            songs = listOf(target.toSong(artistIdFallback = artistId)),
            youtubeOnly = YouTubeVideoRegistry.isYouTubeOnly(target.videoId),
            onDismiss = { downloadVideoTarget = null },
        )
    }
    commentsVideo?.let { target ->
        YouTubeCommentsSheet(target.videoId, target.title) { commentsVideo = null }
    }
    detailsVideo?.let { target ->
        YouTubeVideoDescriptionSheet(videoId = target.videoId, title = target.title) { detailsVideo = null }
    }
}

@Composable
private fun ChannelVideoSearchBar(
    query: String,
    channelTitle: String,
    resultCount: Int?,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    val fieldShape = RoundedCornerShape(6.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(fieldShape)
                .background(ObsidianColors.SurfaceLevel1)
                .obsidianSpecularStroke(fieldShape, ObsidianStrokeTier.Level1)
                .padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = PrismIcons.Search,
                contentDescription = null,
                tint = ObsidianColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = trBi("%s 채널 동영상 검색", "Search in %s", channelTitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ObsidianColors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = ObsidianColors.TextPrimary,
                    ),
                    cursorBrush = SolidColor(ObsidianColors.PureWhite),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("channel_search_input"),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.testTag("channel_search_clear_button"),
                ) {
                    Icon(
                        imageVector = PrismIcons.Close,
                        contentDescription = trBi("검색어 지우기", "Clear search"),
                        tint = ObsidianColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("channel_search_close_button"),
                ) {
                    Icon(
                        imageVector = PrismIcons.Close,
                        contentDescription = trBi("검색 닫기", "Close search"),
                        tint = ObsidianColors.TextTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (resultCount != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = trBi("채널 내 검색 결과 %d개", "%d results in channel", resultCount),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = ObsidianFonts.TechnicalMono,
                    letterSpacing = 0.6.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = ObsidianColors.TechnicalMicroInk,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/**
 * In-app YouTube Channel Playlist screen (e.g. `[IU TV]`, behind-the-scenes series).
 */
@Composable
fun YouTubePlaylistScreen(
    playlistId: String,
    title: String,
    bottomPadding: Dp,
) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val haptics = rememberNoctHaptics()

    var headerTitle by remember(playlistId) { mutableStateOf(title) }
    var subtitle by remember(playlistId) { mutableStateOf<String?>(null) }
    var videos by remember(playlistId) { mutableStateOf<List<YouTubeVideoItem>>(emptyList()) }
    var continuation by remember(playlistId) { mutableStateOf<String?>(null) }
    var loading by remember(playlistId) { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember(playlistId) { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }

    var actionVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }
    var downloadTargets by remember { mutableStateOf<List<YouTubeVideoItem>?>(null) }
    var commentsVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }
    var detailsVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }

    val watchLaterIds by c.watchLater.ids.collectAsState()
    val videoDownloads by c.videoState.collectAsState()
    val listState = rememberLazyListState()

    LaunchedEffect(playlistId, reloadKey) {
        loading = true
        errorMsg = null
        runCatching { c.youtubeChannels.loadPlaylist(playlistId) }
            .onSuccess { page ->
                if (page.title.isNotBlank()) headerTitle = page.title
                subtitle = page.subtitle
                videos = page.videos
                continuation = page.continuation
                loading = false
            }
            .onFailure { e ->
                errorMsg = e.message ?: trBi("재생목록을 불러오지 못했습니다", "Couldn't load playlist")
                loading = false
            }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            !loading && !loadingMore && !continuation.isNullOrBlank() && total > 0 && last >= total - 4
        }
    }
    LaunchedEffect(shouldLoadMore, continuation) {
        val token = continuation ?: return@LaunchedEffect
        if (!shouldLoadMore) return@LaunchedEffect
        loadingMore = true
        runCatching { c.youtubeChannels.loadPlaylist(playlistId, continuation = token) }
            .onSuccess { next ->
                videos = (videos + next.videos).distinctBy { it.videoId }
                continuation = next.continuation
            }
        loadingMore = false
    }

    SubPage(
        title = headerTitle.ifBlank { trBi("YouTube 재생목록", "YouTube Playlist") },
        bottomPadding = bottomPadding,
        state = listState,
        actions = {
            if (videos.isNotEmpty()) {
                RoundAction(PrismIcons.Download, trBi("모두 오프라인 저장", "Download all"), bare = true) {
                    downloadTargets = videos
                }
            }
        },
    ) {
        if (videos.isNotEmpty()) {
            item("pl-actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val actionShape = RoundedCornerShape(4.dp)
                    Row(
                        modifier = Modifier
                            .clip(actionShape)
                            .background(ObsidianColors.AnchorFill)
                            .clickable {
                                haptics.playPauseToggle()
                                c.player.playYouTubeVideos(videos, 0, headerTitle)
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(PrismIcons.Play, null, tint = ObsidianColors.AnchorInk, modifier = Modifier.size(18.dp))
                        Text(
                            text = trBi("모두 재생", "Play all"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = ObsidianColors.AnchorInk,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(actionShape)
                            .background(ObsidianColors.SurfaceLevel2)
                            .obsidianSpecularStroke(actionShape, ObsidianStrokeTier.Level2)
                            .clickable { downloadTargets = videos }
                            .padding(horizontal = 15.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(PrismIcons.Download, null, tint = ObsidianColors.TextPrimary, modifier = Modifier.size(17.dp))
                        Text(
                            text = trBi("화질 선택 저장", "Save offline"),
                            style = MaterialTheme.typography.labelLarge,
                            color = ObsidianColors.TextPrimary,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = subtitle ?: trBi("%d개", "%d", videos.size),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = ObsidianFonts.TechnicalMono,
                            fontFeatureSettings = "tnum",
                        ),
                        color = ObsidianColors.TextSecondary,
                    )
                }
            }
        }
        when {
            loading -> item("loading") {
                Box(Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
                    NoctLoadingRing(modifier = Modifier.size(28.dp))
                }
            }
            errorMsg != null -> item("err") { ErrorState(errorMsg!!) { reloadKey++ } }
            videos.isEmpty() -> item("empty") {
                EmptyState(PrismIcons.Video, trBi("비어 있는 재생목록", "Empty playlist"), trBi("표시할 동영상이 없습니다", "No videos found in this playlist"))
            }
            else -> itemsIndexed(videos, key = { i, v -> "ytpl:$i:${v.videoId}" }) { idx, video ->
                val dl = videoDownloads[video.videoId]
                YouTubeVideoRow(
                    video = video,
                    savedWatchLater = video.videoId in watchLaterIds,
                    downloadState = dl?.state,
                    downloadPercent = dl?.percent ?: 0f,
                    showChannel = true,
                    onClick = { c.player.playYouTubeVideos(videos, idx, headerTitle) },
                    onToggleWatchLater = {
                        val added = c.watchLater.toggle(video.toSong(), viewCountText = video.viewCountText, publishedText = video.publishedText)
                        if (added) haptics.playlistAddedConfirm() else haptics.lyricMicroTap()
                        NoctToast.show(
                            context,
                            if (added) trBi("나중에 보기에 추가됨", "Added to Watch Later") else trBi("나중에 보기에서 삭제됨", "Removed from Watch Later"),
                        )
                    },
                    onMore = { actionVideo = video },
                )
            }
        }
        if (loadingMore) {
            item("more") {
                Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                    NoctLoadingRing(modifier = Modifier.size(22.dp))
                }
            }
        }
    }

    actionVideo?.let { target ->
        YouTubeVideoActionSheet(
            video = target,
            artistIdFallback = null,
            onPlay = {
                val idx = videos.indexOfFirst { it.videoId == target.videoId }.coerceAtLeast(0)
                c.player.playYouTubeVideos(videos, idx, headerTitle)
            },
            onDownloadQuality = { downloadTargets = listOf(target) },
            onComments = { commentsVideo = target },
            onDetails = { detailsVideo = target },
            onDismiss = { actionVideo = null },
        )
    }
    downloadTargets?.let { list ->
        VideoQualityDownloadSheet(
            songs = list.map { it.toSong() },
            headerTitle = if (list.size > 1) trBi("재생목록 전체 저장 화질", "Download playlist videos") else null,
            onDismiss = { downloadTargets = null },
        )
    }
    commentsVideo?.let { target ->
        YouTubeCommentsSheet(target.videoId, target.title) { commentsVideo = null }
    }
    detailsVideo?.let { target ->
        YouTubeVideoDescriptionSheet(videoId = target.videoId, title = target.title) { detailsVideo = null }
    }
}

/**
 * Watch Later ("나중에 보기") screen: synced two-way with signed-in YouTube `WL` (`VLWL`)
 * and backed locally by `files/library/watch_later.json` for full offline access.
 */
@Composable
fun WatchLaterScreen(bottomPadding: Dp) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberNoctHaptics()

    val entries by c.watchLater.entries.collectAsState()
    val syncing by c.watchLater.syncing.collectAsState()
    val videoDownloads by c.videoState.collectAsState()
    val signedIn = c.settings.current.isLoggedIn

    var actionVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }
    var downloadTargets by remember { mutableStateOf<List<YouTubeVideoItem>?>(null) }
    var commentsVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }
    var detailsVideo by remember { mutableStateOf<YouTubeVideoItem?>(null) }

    LaunchedEffect(signedIn) {
        if (signedIn) c.watchLater.sync(force = false)
    }

    val videoItems = remember(entries) { entries.map { it.toVideoItem() } }
    val watchedCount = remember(entries) { entries.count { it.watched } }

    SubPage(
        title = trBi("나중에 보기", "Watch Later"),
        bottomPadding = bottomPadding,
        actions = {
            if (signedIn) {
                if (syncing) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        NoctLoadingRing(modifier = Modifier.size(20.dp))
                    }
                } else {
                    RoundAction(PrismIcons.Sync, trBi("YouTube와 동기화", "Sync with YouTube"), bare = true) {
                        scope.launch {
                            val ok = c.watchLater.sync(force = true)
                            NoctToast.show(
                                context,
                                if (ok) trBi("나중에 보기 동기화 완료", "Watch Later synced") else trBi("동기화하지 못했습니다", "Couldn't sync Watch Later"),
                            )
                        }
                    }
                }
            }
        },
    ) {
        item("wl-banner") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Text(
                    text = if (signedIn) "YOUTUBE WL · TWO-WAY SYNC" else "LOCAL WATCH LATER · OFFLINE READY",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = ObsidianFonts.TechnicalMono,
                        letterSpacing = 1.3.sp,
                    ),
                    color = ObsidianColors.TechnicalMicroInk,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = trBi(
                        "저장된 동영상 %d개 · 일반 YouTube 영상은 Replay 통계에서 제외됩니다",
                        "%d saved videos · Non-music YouTube videos are excluded from Replay stats",
                        entries.size,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = ObsidianColors.TextSecondary,
                )
                if (entries.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val wlActionShape = RoundedCornerShape(4.dp)
                        Row(
                            modifier = Modifier
                                .clip(wlActionShape)
                                .background(ObsidianColors.AnchorFill)
                                .clickable {
                                    haptics.playPauseToggle()
                                    c.player.playYouTubeVideos(videoItems, 0, trBi("나중에 보기", "Watch Later"))
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(PrismIcons.Play, null, tint = ObsidianColors.AnchorInk, modifier = Modifier.size(18.dp))
                            Text(
                                text = trBi("모두 재생", "Play all"),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = ObsidianColors.AnchorInk,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .clip(wlActionShape)
                                .background(ObsidianColors.SurfaceLevel2)
                                .obsidianSpecularStroke(wlActionShape, ObsidianStrokeTier.Level2)
                                .clickable { downloadTargets = videoItems }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(PrismIcons.Download, null, tint = ObsidianColors.TextPrimary, modifier = Modifier.size(16.dp))
                            Text(
                                text = trBi("모두 저장", "Save all"),
                                style = MaterialTheme.typography.labelLarge,
                                color = ObsidianColors.TextPrimary,
                            )
                        }
                        if (watchedCount > 0) {
                            Row(
                                modifier = Modifier
                                    .clip(wlActionShape)
                                    .background(ObsidianColors.SurfaceLevel2)
                                    .obsidianSpecularStroke(wlActionShape, ObsidianStrokeTier.Level2)
                                    .clickable {
                                        val removed = c.watchLater.clearWatched()
                                        NoctToast.show(
                                            context,
                                            trBi("시청 완료 %d개 정리됨", "Cleared %d watched", removed),
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = trBi("완료 정리 (%d)", "Clear watched (%d)", watchedCount),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ObsidianColors.TextSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (entries.isEmpty()) {
            item("wl-empty") {
                EmptyState(
                    PrismIcons.Bookmark,
                    trBi("나중에 볼 동영상이 없습니다", "Nothing in Watch Later"),
                    trBi(
                        "아티스트의 YouTube 채널 동영상이나 플레이어에서 북마크를 눌러 담아 두세요.",
                        "Bookmark any video from an artist's YouTube channel or player to watch it later.",
                    ),
                )
            }
        } else {
            itemsIndexed(entries, key = { _, e -> "wl:${e.song.id}" }) { idx, entry ->
                val video = entry.toVideoItem()
                val dl = videoDownloads[entry.song.id]
                YouTubeVideoRow(
                    video = video,
                    savedWatchLater = true,
                    watched = entry.watched,
                    downloadState = dl?.state,
                    downloadPercent = dl?.percent ?: 0f,
                    showChannel = true,
                    onClick = {
                        c.player.playYouTubeVideos(videoItems, idx, trBi("나중에 보기", "Watch Later"))
                    },
                    onToggleWatchLater = {
                        c.watchLater.remove(entry.song.id)
                        haptics.lyricMicroTap()
                        NoctToast.show(context, trBi("나중에 보기에서 삭제됨", "Removed from Watch Later"))
                    },
                    onMore = { actionVideo = video },
                )
            }
        }
    }

    actionVideo?.let { target ->
        YouTubeVideoActionSheet(
            video = target,
            artistIdFallback = null,
            onPlay = {
                val idx = videoItems.indexOfFirst { it.videoId == target.videoId }.coerceAtLeast(0)
                c.player.playYouTubeVideos(videoItems, idx, trBi("나중에 보기", "Watch Later"))
            },
            onDownloadQuality = { downloadTargets = listOf(target) },
            onComments = { commentsVideo = target },
            onDetails = { detailsVideo = target },
            onDismiss = { actionVideo = null },
        )
    }
    downloadTargets?.let { list ->
        VideoQualityDownloadSheet(
            songs = list.map { it.toSong() },
            headerTitle = if (list.size > 1) trBi("나중에 보기 전체 저장 화질", "Download Watch Later videos") else null,
            onDismiss = { downloadTargets = null },
        )
    }
    commentsVideo?.let { target ->
        YouTubeCommentsSheet(target.videoId, target.title) { commentsVideo = null }
    }
    detailsVideo?.let { target ->
        YouTubeVideoDescriptionSheet(videoId = target.videoId, title = target.title) { detailsVideo = null }
    }
}

@Composable
private fun ChannelSummaryHeader(
    title: String,
    summary: YouTubeChannelSummary?,
    playableCount: Int,
    onPlayAll: () -> Unit,
) {
    val cardShape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(cardShape)
            .background(ObsidianColors.SurfaceLevel1)
            .obsidianSpecularStroke(cardShape, ObsidianStrokeTier.Level1)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url = summary?.avatar,
            modifier = Modifier.size(54.dp),
            shape = CircleShape,
            size = 226,
            placeholderIcon = PrismIcons.Person,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "YOUTUBE CHANNEL",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = ObsidianFonts.TechnicalMono,
                    letterSpacing = 1.2.sp,
                ),
                color = ObsidianColors.TechnicalMicroInk,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ObsidianColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subLine = listOfNotNull(summary?.handle, summary?.subscribers, summary?.videoCountText)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (subLine.isNotBlank()) {
                Text(
                    text = subLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = ObsidianColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (playableCount > 0) {
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(ObsidianColors.AnchorFill)
                    .clickable(onClickLabel = tr(R.string.widget_play), onClick = onPlayAll),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PrismIcons.Play, null, tint = ObsidianColors.AnchorInk, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Reusable Obsidian v2.0 16:9 YouTube video row used in [ArtistScreen] preview,
 * [ArtistYouTubeScreen], [YouTubePlaylistScreen], and [WatchLaterScreen].
 */
@Composable
fun YouTubeVideoRow(
    video: YouTubeVideoItem,
    savedWatchLater: Boolean,
    watched: Boolean = false,
    downloadState: Int? = null,
    downloadPercent: Float = 0f,
    showChannel: Boolean = true,
    onClick: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onMore: () -> Unit,
) {
    val ui = LocalUi.current
    val thumbShape = ui.shape(4.dp)
    val metaLine = remember(video, showChannel) {
        buildList {
            if (showChannel && video.channelName.isNotBlank()) add(video.channelName)
            video.viewCountText?.takeIf { it.isNotBlank() }?.let(::add)
            video.publishedText?.takeIf { it.isNotBlank() }?.let(::add)
        }.joinToString(" · ")
    }
    val durationLabel = when {
        video.isLive -> "LIVE"
        !video.durationText.isNullOrBlank() -> video.durationText
        video.durationSec > 0 -> com.prism.music.data.model.formatDuration(video.durationSec)
        else -> null
    }
    val isDownloaded = downloadState == Download.STATE_COMPLETED
    val isDownloading = downloadState == Download.STATE_DOWNLOADING || downloadState == Download.STATE_QUEUED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onMore)
            .padding(start = 16.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(126.dp)
                .aspectRatio(16f / 9f)
                .clip(thumbShape)
                .background(ObsidianColors.SurfaceLevel1),
        ) {
            AsyncImage(
                model = video.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (durationLabel != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (video.isLive) ObsidianColors.SemanticError.copy(alpha = 0.92f)
                            else Color.Black.copy(alpha = 0.78f),
                        )
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = durationLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = ObsidianFonts.TechnicalMono,
                            fontSize = 10.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = ObsidianColors.PureWhite,
                        maxLines = 1,
                    )
                }
            }
            if (isDownloaded || isDownloading) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.Black.copy(alpha = 0.74f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = if (isDownloaded) {
                            YouTubeVideoRegistry.downloadMaxHeightOf(video.videoId)?.let { "${it}p" } ?: "OFFLINE"
                        } else {
                            "${downloadPercent.toInt().coerceIn(0, 99)}%"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = ObsidianFonts.TechnicalMono,
                            fontSize = 9.5.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = ObsidianColors.PureWhite,
                    )
                }
            }
            if (watched) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(ObsidianColors.PureWhite.copy(alpha = 0.85f)),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (watched) ObsidianColors.TextSecondary else ObsidianColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (metaLine.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = ObsidianColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onToggleWatchLater) {
            Icon(
                imageVector = if (savedWatchLater) PrismIcons.BookmarkFilled else PrismIcons.Bookmark,
                contentDescription = trBi("나중에 보기", "Watch Later"),
                tint = if (savedWatchLater) ObsidianColors.PureWhite else ObsidianColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(onClick = onMore) {
            Icon(
                imageVector = PrismIcons.More,
                contentDescription = tr(R.string.more),
                tint = ObsidianColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun YouTubeShortGridCard(
    item: YouTubeVideoItem,
    savedWatchLater: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = modifier
            .aspectRatio(9f / 14f)
            .clip(shape)
            .background(ObsidianColors.SurfaceLevel1)
            .obsidianSpecularStroke(shape, ObsidianStrokeTier.Level1)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        AsyncImage(
            model = item.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.84f),
                    ),
                ),
        )
        if (savedWatchLater) {
            Icon(
                PrismIcons.BookmarkFilled,
                contentDescription = null,
                tint = ObsidianColors.PureWhite,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(16.dp),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(10.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = ObsidianColors.PureWhite,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            item.viewCountText?.takeIf { it.isNotBlank() }?.let { views ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = views,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = ObsidianFonts.TechnicalMono,
                        fontFeatureSettings = "tnum",
                    ),
                    color = ObsidianColors.TextSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun YouTubePlaylistCardRow(
    playlist: YouTubeChannelPlaylistItem,
    onClick: () -> Unit,
) {
    val thumbShape = RoundedCornerShape(4.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(126.dp)
                .aspectRatio(16f / 9f)
                .clip(thumbShape)
                .background(ObsidianColors.SurfaceLevel1),
        ) {
            if (!playlist.thumbnail.isNullOrBlank()) {
                AsyncImage(
                    model = playlist.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            playlist.videoCountText?.takeIf { it.isNotBlank() }?.let { count ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = count,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = ObsidianFonts.TechnicalMono,
                            fontSize = 10.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = ObsidianColors.PureWhite,
                    )
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = ObsidianColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            playlist.channelName?.takeIf { it.isNotBlank() }?.let { ch ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = ch,
                    style = MaterialTheme.typography.bodySmall,
                    color = ObsidianColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(PrismIcons.ChevronRight, null, tint = ObsidianColors.DecorativeSymbol, modifier = Modifier.size(20.dp))
    }
}

/**
 * Action sheet for any direct YouTube video row (Play, Play Next, Watch Later, Quality-Picker Download,
 * Playlist Picker, Comments, Description/Chapters, and external YouTube fallback).
 */
@Composable
fun YouTubeVideoActionSheet(
    video: YouTubeVideoItem,
    artistIdFallback: String?,
    onPlay: () -> Unit,
    onDownloadQuality: () -> Unit,
    onComments: () -> Unit,
    onDetails: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val haptics = rememberNoctHaptics()
    val watchLaterIds by c.watchLater.ids.collectAsState()
    val videoDownloads by c.videoState.collectAsState()
    val inWatchLater = video.videoId in watchLaterIds
    val dl = videoDownloads[video.videoId]
    val downloaded = dl?.state == Download.STATE_COMPLETED
    val song = remember(video, artistIdFallback) { video.toSong(artistIdFallback = artistIdFallback) }
    var pickPlaylist by remember { mutableStateOf(false) }

    if (pickPlaylist) {
        PlaylistPicker(song) { pickPlaylist = false; onDismiss() }
        return
    }

    val actions = listOfNotNull(
        ActionItem(PrismIcons.Play, trBi("앱에서 재생 (비디오)", "Play in NOCT (Video)")) { onPlay() },
        ActionItem(PrismIcons.PlaylistPlay, tr(R.string.play_next)) { c.player.playNext(song) },
        ActionItem(
            if (inWatchLater) PrismIcons.BookmarkFilled else PrismIcons.Bookmark,
            if (inWatchLater) trBi("나중에 보기에서 삭제", "Remove from Watch Later") else trBi("나중에 보기에 추가", "Save to Watch Later"),
            active = inWatchLater,
        ) {
            val added = c.watchLater.toggle(song, viewCountText = video.viewCountText, publishedText = video.publishedText)
            if (added) haptics.playlistAddedConfirm() else haptics.lyricMicroTap()
        },
        if (!video.isLive) ActionItem(
            if (downloaded) PrismIcons.DownloadDone else PrismIcons.Download,
            if (downloaded) trBi("오프라인 저장됨 (화질 변경/삭제)", "Saved offline (change quality/remove)") else trBi("오프라인 동영상 저장 (화질 선택)", "Download video (pick quality)"),
            value = when {
                downloaded -> YouTubeVideoRegistry.downloadMaxHeightOf(video.videoId)?.let { "${it}p" } ?: tr(R.string.saved_2)
                dl != null -> "${dl.percent.toInt().coerceIn(0, 99)}%"
                else -> null
            },
            active = downloaded,
        ) { onDownloadQuality() } else null,
        ActionItem(PrismIcons.PlaylistAdd, tr(R.string.add_to_playlist), keepOpen = true) { pickPlaylist = true },
        ActionItem(CustomCommentIcons.Comment, trBi("유튜브 댓글", "YouTube comments")) { onComments() },
        ActionItem(PrismIcons.Info, trBi("영상 설명 · 챕터", "Description & chapters")) { onDetails() },
        ActionItem(PrismIcons.OpenInNew, trBi("YouTube 앱에서 열기", "Open in YouTube")) {
            openExternalYouTubeUrl(context, "https://www.youtube.com/watch?v=${video.videoId}")
        },
    )

    ActionSheet(video.thumbnail, onDismiss) { close ->
        ActionHeader(video.thumbnail, video.title, video.metaLine().ifBlank { video.channelName })
        ActionGroup(null, actions) { runAction(it, close) }
    }
}

/**
 * Obsidian v2.0 sheet showing a YouTube video's full description (with clickable seek timestamps)
 * and clickable chapter markers via [CustomVideoDetails].
 */
@Composable
fun YouTubeVideoDescriptionSheet(
    videoId: String,
    title: String,
    onDismiss: () -> Unit,
) {
    val c = LocalContainer.current
    val info = CustomVideoDetails.rememberVideoInfo(videoId, enabled = true)
    val currentSong by c.player.currentSong.collectAsState()
    val canSeekDirectly = currentSong?.id == videoId

    PrismSheet(onDismiss = onDismiss) { close ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 26.dp),
        ) {
            Text(
                text = "VIDEO DETAILS · CHAPTERS",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = ObsidianFonts.TechnicalMono,
                    letterSpacing = 1.3.sp,
                ),
                color = ObsidianColors.TechnicalMicroInk,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ObsidianColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))

            if (info == null) {
                Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    NoctLoadingRing(modifier = Modifier.size(24.dp))
                }
            } else {
                if (info.chapters.isNotEmpty()) {
                    Text(
                        text = trBi("챕터 (%d)", "Chapters (%d)", info.chapters.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = ObsidianColors.TextPrimary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        info.chapters.forEach { ch ->
                            val rowShape = RoundedCornerShape(4.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(ObsidianColors.SurfaceLevel2)
                                    .obsidianSpecularStroke(rowShape, ObsidianStrokeTier.Level2)
                                    .clickable {
                                        if (canSeekDirectly) c.player.seekTo(ch.startMs)
                                        close {}
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = CustomVideoDetails.formatTimestamp(ch.startMs),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = ObsidianFonts.TechnicalMono,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = ObsidianColors.PureWhite,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = ch.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ObsidianColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }

                val desc = info.description?.takeIf { it.isNotBlank() }
                if (desc != null) {
                    Text(
                        text = trBi("설명", "Description"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = ObsidianColors.TextPrimary,
                    )
                    Spacer(Modifier.height(6.dp))
                    TimestampClickableText(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                        color = ObsidianColors.TextSecondary,
                        linkColor = ObsidianColors.PureWhite,
                        onTimestampClick = { ms, _ ->
                            if (canSeekDirectly) {
                                c.player.seekTo(ms)
                                close {}
                            }
                        },
                    )
                } else if (info.chapters.isEmpty()) {
                    Text(
                        text = trBi("등록된 설명이나 챕터가 없습니다.", "No description or chapters available."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ObsidianColors.TextSecondary,
                    )
                }
            }
        }
    }
}

internal fun openExternalYouTubeUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Obsidian v2.0 Instrument-Density (`58.dp`) row for a general YouTube channel item
 * (used in Search "YouTube 채널" results and Library "YouTube 구독 채널").
 */
@Composable
fun YouTubeChannelRow(
    channel: com.prism.music.data.innertube.YouTubeChannelItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ObsidianDensity.InstrumentRowHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(ObsidianColors.SurfaceLevel2),
            contentAlignment = Alignment.Center,
        ) {
            if (!channel.thumbnail.isNullOrBlank()) {
                Artwork(
                    url = channel.thumbnail,
                    modifier = Modifier.fillMaxSize(),
                    shape = CircleShape,
                    size = 240,
                    placeholderIcon = PrismIcons.Person,
                )
            } else {
                Icon(
                    imageVector = PrismIcons.Person,
                    contentDescription = null,
                    tint = Color(0xFF9E9EAA),
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = channel.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = ObsidianColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (channel.verified || channel.verifiedArtist) {
                    Icon(
                        imageVector = if (channel.verifiedArtist) PrismIcons.Song else PrismIcons.Check,
                        contentDescription = null,
                        tint = ObsidianColors.TextSecondary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            val sub = channel.subtitleLine().ifBlank { trBi("YouTube 채널", "YouTube channel") }
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = ObsidianColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = PrismIcons.ChevronRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.28f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Compact circular channel card used inside Search's Top Results "YouTube 채널" carousel.
 */
@Composable
fun YouTubeChannelCard(
    channel: com.prism.music.data.innertube.YouTubeChannelItem,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(116.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(ObsidianColors.SurfaceLevel2)
                .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level1),
            contentAlignment = Alignment.Center,
        ) {
            if (!channel.thumbnail.isNullOrBlank()) {
                Artwork(
                    url = channel.thumbnail,
                    modifier = Modifier.fillMaxSize(),
                    shape = CircleShape,
                    size = 240,
                    placeholderIcon = PrismIcons.Person,
                )
            } else {
                Icon(
                    imageVector = PrismIcons.Person,
                    contentDescription = null,
                    tint = Color(0xFF9E9EAA),
                    modifier = Modifier.size(34.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = channel.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = ObsidianColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = channel.subscribers?.takeIf { it.isNotBlank() }
            ?: channel.handle?.takeIf { it.isNotBlank() }
            ?: trBi("YouTube 채널", "YouTube channel")
        Text(
            text = meta,
            style = MaterialTheme.typography.labelSmall,
            color = ObsidianColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Library destination displaying the signed-in user's subscribed YouTube channels (`FEchannels` + `guide` fallback)
 * with instant local filtering, pull/tap sync, infinite scroll, and 1-tap jump into [ArtistYouTubeScreen].
 */
@Composable
fun YouTubeSubscriptionsScreen(bottomPadding: Dp) {
    val c = LocalContainer.current
    val nav = LocalNavigator.current
    val settings = LocalAppSettings.current
    val scope = rememberCoroutineScope()
    val channels by c.youtubeSubscriptions.channels.collectAsState()
    val loading by c.youtubeSubscriptions.loading.collectAsState()
    val error by c.youtubeSubscriptions.error.collectAsState()
    val hasMore by c.youtubeSubscriptions.hasMore.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(settings.isLoggedIn) {
        if (settings.isLoggedIn) c.youtubeSubscriptions.sync()
    }

    val filtered = remember(channels, query) {
        val q = query.trim()
        if (q.isBlank()) channels
        else channels.filter { ch ->
            ch.title.contains(q, ignoreCase = true) ||
                ch.handle.orEmpty().contains(q, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianColors.Canvas)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundAction(PrismIcons.ArrowBack, tr(R.string.back), bare = true) { nav.back() }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    text = "YOUTUBE SUBSCRIPTIONS",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = ObsidianFonts.TechnicalMono,
                        letterSpacing = 1.4.sp,
                    ),
                    color = Color.White.copy(alpha = 0.30f),
                )
                Text(
                    text = trBi("YouTube 구독 채널", "YouTube Subscriptions"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = ObsidianColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (settings.isLoggedIn) {
                if (loading && channels.isEmpty()) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        NoctLoadingRing(Modifier.size(20.dp), color = ObsidianColors.TextSecondary)
                    }
                } else {
                    RoundAction(
                        PrismIcons.Refresh,
                        trBi("새로고침", "Refresh"),
                        bare = true,
                    ) { scope.launch { c.youtubeSubscriptions.sync(force = true) } }
                }
            }
        }

        if (!settings.isLoggedIn) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 32.dp),
                ) {
                    EmptyState(
                        PrismIcons.Person,
                        trBi("YouTube 구독 채널", "YouTube Subscriptions"),
                        trBi(
                            "YouTube 계정으로 로그인하면 구독 중인 채널과 최신 업로드를 NOCT에서 바로 볼 수 있어요.",
                            "Sign in with your YouTube account to browse your subscribed channels and their uploads directly in NOCT.",
                        ),
                    )
                    Spacer(Modifier.height(12.dp))
                    com.prism.music.ui.components.PrismButton(onClick = { nav.go(Routes.LOGIN) }) {
                        Text(tr(R.string.sign_in))
                    }
                }
            }
            return
        }

        if (channels.isNotEmpty() || query.isNotBlank()) {
            com.prism.music.ui.components.SearchField(
                query = query,
                hint = trBi("구독 채널 이름 또는 @핸들 검색", "Filter subscribed channels or @handles"),
                onChange = { query = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Text(
                text = if (query.isBlank()) {
                    trBi("구독 채널 %d개", "%d subscribed channels", channels.size)
                } else {
                    trBi("검색 결과 %d개", "%d matches", filtered.size)
                },
                style = MaterialTheme.typography.labelMedium,
                color = ObsidianColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }

        when {
            loading && channels.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    NoctLoadingRing(Modifier.size(28.dp), color = ObsidianColors.PureWhite)
                }
            }
            !error.isNullOrBlank() && channels.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ErrorState(error ?: trBi("구독 채널을 불러오지 못했어요", "Could not load subscriptions"))
                        Spacer(Modifier.height(10.dp))
                        com.prism.music.ui.components.PrismTextButton(
                            onClick = { scope.launch { c.youtubeSubscriptions.sync(force = true) } },
                        ) {
                            Text(trBi("다시 시도", "Retry"))
                        }
                    }
                }
            }
            channels.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        PrismIcons.Person,
                        trBi("구독 중인 채널이 없어요", "No subscribed channels yet"),
                        trBi(
                            "YouTube에서 구독한 채널이 여기에 표시됩니다.",
                            "Channels you subscribe to on YouTube will appear here.",
                        ),
                    )
                }
            }
            filtered.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        PrismIcons.Search,
                        tr(R.string.no_matches),
                        trBi("'%s'에 맞는 구독 채널이 없어요.", "No subscribed channels match '%s'.", query.trim()),
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding + 24.dp),
                ) {
                    items(filtered, key = { it.channelId }) { ch ->
                        YouTubeChannelRow(channel = ch) {
                            nav.go(Routes.artistYouTube(ch.channelId, ch.title))
                        }
                    }
                    if (hasMore && query.isBlank()) {
                        item(key = "yt-subs-load-more") {
                            LaunchedEffect(channels.size) { c.youtubeSubscriptions.loadMore() }
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                NoctLoadingRing(Modifier.size(22.dp), color = ObsidianColors.TextSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}
