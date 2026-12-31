package com.prism.music.data.innertube

import com.prism.music.data.model.ArtistPage
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.playback.YouTubeVideoMeta
import com.prism.music.playback.YouTubeVideoRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/** Channel tabs supported on www.youtube.com Official Artist Channels. */
enum class YouTubeChannelTabKind(
    val labelKo: String,
    val labelEn: String,
    val fallbackParams: String,
) {
    VIDEOS("동영상", "Videos", "EgZ2aWRlb3PyBgQKAjoA"),
    SHORTS("Shorts", "Shorts", "EgZzaG9ydHPyBgUKA5oBAA=="),
    LIVE("라이브", "Live", "EgdzdHJlYW1z8gYECgJ6AA=="),
    PLAYLISTS("재생목록", "Playlists", "EglwbGF5bGlzdHPyBgQKAkIA"),
}

/** Sort chips exposed inside YouTube channel Videos / Shorts / Live tabs. */
enum class YouTubeSortOrder(val labelKo: String, val labelEn: String) {
    LATEST("최신순", "Latest"),
    POPULAR("인기순", "Popular"),
    OLDEST("오래된순", "Oldest"),
}

/** A YouTube channel item returned by general YouTube channel search or signed-in subscriptions. */
@Serializable
data class YouTubeChannelItem(
    val channelId: String,
    val title: String,
    val handle: String? = null,
    val subscribers: String? = null,
    val videoCountText: String? = null,
    val thumbnail: String? = null,
    val verified: Boolean = false,
    val verifiedArtist: Boolean = false,
) {
    fun subtitleLine(): String = listOfNotNull(
        handle?.takeIf { it.isNotBlank() },
        subscribers?.takeIf { it.isNotBlank() },
        videoCountText?.takeIf { it.isNotBlank() && it != subscribers && it != handle },
    ).joinToString(" · ")
}

/** A paginated list of YouTube channels (from search or FEchannels subscriptions). */
data class YouTubeChannelListPage(
    val channels: List<YouTubeChannelItem> = emptyList(),
    val continuation: String? = null,
)

/** A video uploaded on a YouTube channel, playlist, Watch Later list, or related feed. */
data class YouTubeVideoItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String? = null,
    val thumbnail: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
    val durationSec: Int = 0,
    val durationText: String? = null,
    val viewCountText: String? = null,
    val publishedText: String? = null,
    val isShort: Boolean = false,
    val isLive: Boolean = false,
    val setVideoId: String? = null,
) {
    /** Converts this YouTube video into NOCT's [Song] model for playback, Watch Later, and downloads. */
    fun toSong(artistIdFallback: String? = null): Song = Song(
        id = videoId,
        title = title,
        artists = listOfNotNull(
            channelName.takeIf { it.isNotBlank() }?.let { ArtistRef(it, artistIdFallback ?: channelId) },
        ),
        durationSec = durationSec,
        thumbnail = thumbnail.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
        isVideo = true,
        isLive = isLive,
    )

    fun metaLine(): String = listOfNotNull(
        viewCountText?.takeIf { it.isNotBlank() },
        publishedText?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
}

/** A playlist on an artist's YouTube channel (e.g. "[IU TV]", behind-the-scenes, tour vlogs). */
data class YouTubeChannelPlaylistItem(
    val playlistId: String,
    val title: String,
    val videoCountText: String? = null,
    val thumbnail: String? = null,
    val channelName: String? = null,
)

/** Channel header metadata discovered from www.youtube.com/browse. */
data class YouTubeChannelSummary(
    val channelId: String,
    val title: String,
    val handle: String? = null,
    val subscribers: String? = null,
    val videoCountText: String? = null,
    val avatar: String? = null,
    val banner: String? = null,
    val availableTabs: Map<YouTubeChannelTabKind, String> = emptyMap(),
    val searchParams: String? = null,
)

/** A loaded page of a YouTube channel tab (initial load or continuation). */
data class YouTubeChannelPage(
    val summary: YouTubeChannelSummary? = null,
    val tab: YouTubeChannelTabKind = YouTubeChannelTabKind.VIDEOS,
    val videos: List<YouTubeVideoItem> = emptyList(),
    val playlists: List<YouTubeChannelPlaylistItem> = emptyList(),
    val sortTokens: Map<YouTubeSortOrder, String> = emptyMap(),
    val continuation: String? = null,
)

/** A loaded page of a YouTube playlist (`VLPL...` or Watch Later `VLWL`). */
data class YouTubePlaylistPage(
    val playlistId: String,
    val title: String,
    val subtitle: String? = null,
    val videos: List<YouTubeVideoItem> = emptyList(),
    val continuation: String? = null,
)

/**
 * Direct www.youtube.com WEB InnerTube client for Official Artist Channels (OAC), channel tabs
 * (Videos / Shorts / Live / Playlists), sort chips, channel playlists, and related videos.
 *
 * Crucially solves the YouTube Music catalog-ID vs. Official Artist Channel (OAC) mismatch where
 * `music.youtube.com` artist IDs (e.g. catalog/topic `UC...`) omit regular channel uploads like
 * vlogs, behind-the-scenes, teasers, and Shorts.
 */
class YouTubeChannelApi(private val innerTube: InnerTube) {
    /** Artist page id -> resolved OAC UC... channel id (empty string = verified unavailable). */
    private val resolvedChannelCache = ConcurrentHashMap<String, String>()
    /** Channel id -> discovered channel summary + tab browse params. */
    private val summaryCache = ConcurrentHashMap<String, YouTubeChannelSummary>()

    /**
     * Resolves the real YouTube Official Artist Channel (`UC...`) for an [ArtistPage] using a
     * 4-step fallback so regular uploads are found even when YouTube Music links to a catalog ID:
     * 1. `page.channelId` (`subscribeButtonRenderer.channelId`) validated against youtube.com
     * 2. `page.id` (when different from `channelId` and starts with `UC`)
     * 3. Uploader `videoDetails.channelId` from one of the artist's MV items on `page.shelves`
     * 4. `www.youtube.com` channel search prioritizing `BADGE_STYLE_TYPE_VERIFIED_ARTIST`
     */
    suspend fun resolveChannelId(page: ArtistPage): String? = withContext(Dispatchers.IO) {
        val cacheKey = page.id
        resolvedChannelCache[cacheKey]?.let { return@withContext it.ifBlank { null } }

        val candidates = linkedSetOf<String>()
        page.channelId?.trim()?.takeIf { it.startsWith("UC") }?.let { candidates += it }
        page.id.trim().takeIf { it.startsWith("UC") }?.let { candidates += it }

        // Step 1 & 2: probe direct UC candidates from ArtistPage
        for (candidate in candidates) {
            val probe = runCatching { loadChannelTab(candidate, YouTubeChannelTabKind.VIDEOS) }.getOrNull()
            if (probe != null && (probe.videos.isNotEmpty() || probe.summary?.availableTabs?.containsKey(YouTubeChannelTabKind.VIDEOS) == true)) {
                resolvedChannelCache[cacheKey] = candidate
                return@withContext candidate
            }
        }

        // Step 3: resolve uploader channelId from an MV on the artist's page
        val sampleVideoIds = page.shelves
            .flatMap { it.items }
            .filterIsInstance<SongItem>()
            .filter { it.song.isVideo && !it.song.isLive }
            .map { it.song.id }
            .distinct()
            .take(2)
        for (vid in sampleVideoIds) {
            val uploaderId = runCatching {
                val res = innerTube.webPost("next", buildJsonObject { put("videoId", vid) })
                extractUploaderChannelId(res, page.name)
            }.getOrNull()
            if (!uploaderId.isNullOrBlank() && uploaderId !in candidates) {
                val probe = runCatching { loadChannelTab(uploaderId, YouTubeChannelTabKind.VIDEOS) }.getOrNull()
                if (probe != null && (probe.videos.isNotEmpty() || probe.summary?.availableTabs?.containsKey(YouTubeChannelTabKind.VIDEOS) == true)) {
                    resolvedChannelCache[cacheKey] = uploaderId
                    return@withContext uploaderId
                }
            }
        }

        // Step 4: search youtube.com channels for verified artist channel matching artist name
        val searched = runCatching {
            val res = innerTube.webPost(
                "search",
                buildJsonObject {
                    put("query", page.name)
                    put("params", CHANNEL_SEARCH_PARAMS)
                },
            )
            pickVerifiedArtistChannelId(res, page.name)
        }.getOrNull()
        if (!searched.isNullOrBlank()) {
            resolvedChannelCache[cacheKey] = searched
            return@withContext searched
        }

        // Final fallback: keep page.channelId or page.id if UC... even if empty right now
        val fallback = candidates.firstOrNull().orEmpty()
        resolvedChannelCache[cacheKey] = fallback
        fallback.ifBlank { null }
    }

    /**
     * Resolves the artist's YouTube channel and loads the first preview page of uploads for
     * [com.prism.music.ui.screens.ArtistScreen].
     */
    suspend fun loadArtistChannelPreview(page: ArtistPage): Pair<String, YouTubeChannelPage>? = withContext(Dispatchers.IO) {
        val channelId = resolveChannelId(page) ?: return@withContext null
        val loaded = runCatching { loadChannelTab(channelId, YouTubeChannelTabKind.VIDEOS) }.getOrNull()
            ?: return@withContext null
        channelId to loaded
    }

    /** Loads a tab (or sort/continuation page) of a YouTube channel. */
    suspend fun loadChannelTab(
        channelId: String,
        tab: YouTubeChannelTabKind = YouTubeChannelTabKind.VIDEOS,
        continuation: String? = null,
    ): YouTubeChannelPage = withContext(Dispatchers.IO) {
        val body = if (!continuation.isNullOrBlank()) {
            buildJsonObject { put("continuation", continuation) }
        } else {
            val cachedParams = summaryCache[channelId]?.availableTabs?.get(tab)
            buildJsonObject {
                put("browseId", channelId)
                put("params", cachedParams ?: tab.fallbackParams)
            }
        }
        val res = innerTube.webPost("browse", body)
        val parsed = parseChannelResponse(
            res = res,
            channelId = channelId,
            tab = tab,
            fallbackChannelName = summaryCache[channelId]?.title,
        )
        parsed.summary?.let { summaryCache[channelId] = it }
        parsed.videos.forEach { v ->
            YouTubeVideoRegistry.putMeta(
                YouTubeVideoMeta(
                    videoId = v.videoId,
                    channelId = v.channelId ?: channelId,
                    channelName = v.channelName.ifBlank { parsed.summary?.title ?: summaryCache[channelId]?.title },
                    viewCountText = v.viewCountText,
                    publishedText = v.publishedText,
                    isShort = v.isShort,
                    isLive = v.isLive,
                ),
            )
        }
        parsed
    }

    /**
     * Searches videos uploaded inside a specific YouTube channel (`www.youtube.com/youtubei/v1/browse`
     * with channel search params `EgZzZWFyY2g=` or the channel's `expandableTabRenderer` params).
     * Falls back cleanly to channel-filtered global search and then local filtering over already-loaded videos.
     */
    suspend fun searchChannelVideos(
        channelId: String,
        query: String,
        channelName: String = "",
        continuation: String? = null,
        localFallback: List<YouTubeVideoItem> = emptyList(),
    ): YouTubeChannelPage = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank() && continuation.isNullOrBlank()) {
            return@withContext YouTubeChannelPage(tab = YouTubeChannelTabKind.VIDEOS)
        }
        val owner = channelName.trim().ifBlank { summaryCache[channelId]?.title.orEmpty() }

        if (!continuation.isNullOrBlank()) {
            val res = innerTube.webPost("browse", buildJsonObject { put("continuation", continuation) })
            val parsed = parseChannelVideoSearchResponse(res, channelId, owner)
            registerChannelVideos(parsed.videos, channelId, owner)
            return@withContext parsed
        }

        val searchParams = summaryCache[channelId]?.searchParams?.takeIf { it.isNotBlank() }
            ?: CHANNEL_IN_SEARCH_PARAMS
        val primaryBody = buildJsonObject {
            put("browseId", channelId)
            put("params", searchParams)
            put("query", trimmed)
        }
        var lastError: Throwable? = null
        var result = runCatching {
            val res = innerTube.webPost("browse", primaryBody)
            parseChannelVideoSearchResponse(res, channelId, owner)
        }.onFailure { lastError = it }.getOrNull()

        // Fallback 1: global YouTube WEB search scoped to channelName + query, filtered strictly to this channel.
        if ((result == null || result.videos.isEmpty()) && owner.isNotBlank()) {
            val fallbackSearch = runCatching {
                val res = innerTube.webPost(
                    "search",
                    buildJsonObject { put("query", "$owner $trimmed") },
                )
                val all = parseVideosFromContainer(res, ownerName = "", channelId = null, isShortsTab = false)
                val scoped = all.filter { v ->
                    when {
                        !v.channelId.isNullOrBlank() -> v.channelId == channelId
                        v.channelName.isNotBlank() -> matchesArtistName(v.channelName, owner)
                        else -> false
                    }
                }.map { v ->
                    if (v.channelId.isNullOrBlank()) v.copy(channelId = channelId, channelName = v.channelName.ifBlank { owner }) else v
                }
                YouTubeChannelPage(tab = YouTubeChannelTabKind.VIDEOS, videos = scoped, continuation = null)
            }.onFailure { if (lastError == null) lastError = it }.getOrNull()
            if (fallbackSearch != null && fallbackSearch.videos.isNotEmpty()) {
                result = fallbackSearch
            }
        }

        // Fallback 2: filter already-loaded channel videos locally so the user always sees instant matches when offline/rate-limited.
        if (result == null || result.videos.isEmpty()) {
            val localMatches = filterVideosLocally(localFallback, trimmed)
            if (localMatches.isNotEmpty()) {
                result = YouTubeChannelPage(tab = YouTubeChannelTabKind.VIDEOS, videos = localMatches, continuation = null)
            } else if (result == null && lastError != null) {
                throw lastError
            }
        }

        val finalPage = result ?: YouTubeChannelPage(tab = YouTubeChannelTabKind.VIDEOS)
        finalPage.summary?.let { summaryCache[channelId] = it }
        registerChannelVideos(finalPage.videos, channelId, finalPage.summary?.title ?: owner)
        finalPage
    }

    private fun registerChannelVideos(
        videos: List<YouTubeVideoItem>,
        channelId: String,
        ownerName: String,
    ) {
        videos.forEach { v ->
            YouTubeVideoRegistry.putMeta(
                YouTubeVideoMeta(
                    videoId = v.videoId,
                    channelId = v.channelId ?: channelId,
                    channelName = v.channelName.ifBlank { ownerName },
                    viewCountText = v.viewCountText,
                    publishedText = v.publishedText,
                    isShort = v.isShort,
                    isLive = v.isLive,
                ),
            )
        }
    }

    /** Loads a YouTube playlist (e.g. channel playlist `PL...` / `OLAK5uy_...` / `VLPL...`). */
    suspend fun loadPlaylist(
        playlistId: String,
        continuation: String? = null,
        signedIn: Boolean = false,
    ): YouTubePlaylistPage = withContext(Dispatchers.IO) {
        val rawId = playlistId.trim()
        val cleanId = rawId.removePrefix("VL")
        val browseId = when {
            rawId.startsWith("VL") || rawId.startsWith("MPREb_") || rawId.startsWith("FE") -> rawId
            else -> "VL$cleanId"
        }

        if (!continuation.isNullOrBlank()) {
            val contBody = buildJsonObject { put("continuation", continuation) }
            val res = if (signedIn || innerTube.signedIn) {
                runCatching { innerTube.webPostSignedIn("browse", contBody) }
                    .getOrElse { innerTube.webPost("browse", contBody) }
            } else {
                innerTube.webPost("browse", contBody)
            }
            val page = parsePlaylistResponse(res, cleanId)
            registerPlaylistVideos(page.videos)
            return@withContext page
        }

        val browseBody = buildJsonObject { put("browseId", browseId) }
        var page = YouTubePlaylistPage(cleanId, "")
        var lastError: Throwable? = null

        // 1. Primary: www.youtube.com/browse (try signed-in first when requested/available, then anonymous fallback)
        if (signedIn || innerTube.signedIn) {
            runCatching { innerTube.webPostSignedIn("browse", browseBody) }
                .onSuccess { res -> page = parsePlaylistResponse(res, cleanId) }
                .onFailure { lastError = it }
        }
        if (page.videos.isEmpty()) {
            runCatching { innerTube.webPost("browse", browseBody) }
                .onSuccess { res ->
                    val parsed = parsePlaylistResponse(res, cleanId)
                    if (parsed.videos.isNotEmpty() || page.title.isBlank()) page = parsed
                }
                .onFailure { lastError = it }
        }

        // 2. Fallback: www.youtube.com/next with playlistId (handles PL..., OLAK5uy_..., UU..., RD... playlists reliably)
        if (page.videos.isEmpty() && !cleanId.startsWith("MPREb_")) {
            val nextBody = buildJsonObject { put("playlistId", cleanId) }
            val nextRes = if (signedIn || innerTube.signedIn) {
                runCatching { innerTube.webPostSignedIn("next", nextBody) }
                    .getOrElse { runCatching { innerTube.webPost("next", nextBody) }.getOrNull() }
            } else {
                runCatching { innerTube.webPost("next", nextBody) }.getOrNull()
            }
            if (nextRes != null) {
                val parsed = parsePlaylistResponse(nextRes, cleanId)
                if (parsed.videos.isNotEmpty()) {
                    page = parsed.copy(
                        title = parsed.title.ifBlank { page.title },
                        subtitle = parsed.subtitle ?: page.subtitle,
                    )
                }
            }
        }

        // 3. Fallback: YouTube Music WEB_REMIX browse (handles OAC release/album playlists like OLAK5uy_ / MPREb_)
        if (page.videos.isEmpty()) {
            runCatching { innerTube.post("browse", browseBody) }
                .onSuccess { res ->
                    val parsed = parsePlaylistResponse(res, cleanId)
                    if (parsed.videos.isNotEmpty()) {
                        page = parsed.copy(
                            title = parsed.title.ifBlank { page.title },
                            subtitle = parsed.subtitle ?: page.subtitle,
                        )
                    }
                }
                .onFailure { if (lastError == null) lastError = it }
        }

        if (page.videos.isEmpty() && page.title.isBlank() && lastError != null) {
            throw lastError!!
        }
        registerPlaylistVideos(page.videos)
        page
    }

    private fun registerPlaylistVideos(videos: List<YouTubeVideoItem>) {
        videos.forEach { v ->
            YouTubeVideoRegistry.putMeta(
                YouTubeVideoMeta(
                    videoId = v.videoId,
                    channelId = v.channelId,
                    channelName = v.channelName,
                    viewCountText = v.viewCountText,
                    publishedText = v.publishedText,
                    isShort = v.isShort,
                    isLive = v.isLive,
                ),
            )
        }
    }

    /** Loads YouTube "Up Next" related videos for a playing YouTube video (used for YouTube-only autoplay). */
    suspend fun loadRelatedVideos(videoId: String): List<YouTubeVideoItem> = withContext(Dispatchers.IO) {
        val res = innerTube.webPost("next", buildJsonObject { put("videoId", videoId) })
        parseRelatedVideos(res).also { list ->
            list.forEach { v ->
                YouTubeVideoRegistry.putMeta(
                    YouTubeVideoMeta(
                        videoId = v.videoId,
                        channelId = v.channelId,
                        channelName = v.channelName,
                        viewCountText = v.viewCountText,
                        publishedText = v.publishedText,
                        isShort = v.isShort,
                        isLive = v.isLive,
                    ),
                )
            }
        }
    }

    /**
     * Searches general YouTube channels (`www.youtube.com` WEB `search` with `type=channel`),
     * surfacing non-music creators and OAC channels that YouTube Music's artist search omits.
     */
    suspend fun searchChannels(
        query: String,
        continuation: String? = null,
    ): YouTubeChannelListPage = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank() && continuation.isNullOrBlank()) return@withContext YouTubeChannelListPage()
        val body = if (!continuation.isNullOrBlank()) {
            buildJsonObject { put("continuation", continuation) }
        } else {
            buildJsonObject {
                put("query", trimmed)
                put("params", CHANNEL_SEARCH_PARAMS)
            }
        }
        val res = innerTube.webPost("search", body)
        parseChannelSearchResponse(res)
    }

    /**
     * Loads the signed-in user's subscribed YouTube channels from `www.youtube.com` (`FEchannels`),
     * automatically falling back to signed-in `guide` subscriptions when `FEchannels` yields empty.
     */
    suspend fun loadSubscribedChannels(
        continuation: String? = null,
    ): YouTubeChannelListPage = withContext(Dispatchers.IO) {
        if (!innerTube.signedIn) return@withContext YouTubeChannelListPage()
        val body = if (!continuation.isNullOrBlank()) {
            buildJsonObject { put("continuation", continuation) }
        } else {
            buildJsonObject { put("browseId", SUBSCRIBED_CHANNELS_BROWSE_ID) }
        }
        val res = innerTube.webPostSignedIn("browse", body)
        val parsed = parseSubscribedChannelsResponse(res)
        if (parsed.channels.isNotEmpty() || !continuation.isNullOrBlank()) {
            return@withContext parsed
        }
        // Fallback: www.youtube.com/youtubei/v1/guide sidebar subscriptions (captures full expandable list).
        val guideRes = runCatching { innerTube.webPostSignedIn("guide", buildJsonObject {}) }.getOrNull()
        val guideChannels = parseGuideSubscriptionsResponse(guideRes)
        YouTubeChannelListPage(channels = guideChannels, continuation = null)
    }

    companion object {
        /** YouTube WEB search filter for Channels only (`type=channel`). */
        const val CHANNEL_SEARCH_PARAMS = "EgIQAg=="
        /** YouTube WEB in-channel search tab browse params (`"search"`). */
        const val CHANNEL_IN_SEARCH_PARAMS = "EgZzZWFyY2g="
        /** YouTube WEB browseId for the signed-in user's All Subscriptions page (`/feed/channels`). */
        const val SUBSCRIBED_CHANNELS_BROWSE_ID = "FEchannels"

        /**
         * Parses a www.youtube.com/youtubei/v1/browse response for a channel tab (or its
         * sort/infinite-scroll continuation). Pure function for unit testing.
         */
        internal fun parseChannelResponse(
            res: JsonElement?,
            channelId: String,
            tab: YouTubeChannelTabKind,
            fallbackChannelName: String? = null,
        ): YouTubeChannelPage {
            if (res == null) return YouTubeChannelPage(tab = tab)
            val summary = parseChannelSummary(res, channelId)
            val ownerName = summary?.title?.takeIf { it.isNotBlank() } ?: fallbackChannelName.orEmpty()

            // Determine the active tab's content subtree (or continuation items when paginated).
            val tabs = res.findAll("tabRenderer")
            val activeTab = tabs.firstOrNull { it.str("selected") == "true" }
            val contentRoot: JsonElement = activeTab?.obj("content")
                ?: res.obj("onResponseReceivedActions")
                ?: res

            val sortTokens = parseSortTokens(contentRoot)

            val videos = if (tab == YouTubeChannelTabKind.PLAYLISTS) {
                emptyList()
            } else {
                parseVideosFromContainer(contentRoot, ownerName, channelId, isShortsTab = tab == YouTubeChannelTabKind.SHORTS)
            }

            val playlists = if (tab == YouTubeChannelTabKind.PLAYLISTS) {
                parsePlaylistsFromContainer(contentRoot, ownerName)
            } else {
                emptyList()
            }

            // Pick the continuation token belonging to the content list (skipping sort-chip continuations).
            val continuation = extractFeedContinuation(contentRoot)

            return YouTubeChannelPage(
                summary = summary,
                tab = tab,
                videos = videos,
                playlists = playlists,
                sortTokens = sortTokens,
                continuation = continuation,
            )
        }

        internal fun parseChannelSummary(res: JsonElement?, channelId: String): YouTubeChannelSummary? {
            if (res == null) return null
            val meta = res.obj("metadata", "channelMetadataRenderer")
            val headerVm = res.findFirst("pageHeaderViewModel")
            val c4Header = res.findFirst("c4TabbedHeaderRenderer")

            val title = meta?.str("title")
                ?: headerVm?.obj("title", "dynamicTextViewModel", "text")?.str("content")
                ?: c4Header?.str("title")
                ?: return null

            // Extract handle / subscribers / video count from pageHeaderViewModel metadata rows or c4TabbedHeaderRenderer
            val metaParts = headerVm
                ?.obj("metadata", "contentMetadataViewModel")
                ?.arr("metadataRows")
                ?.flatMap { row -> row.arr("metadataParts").orEmpty() }
                ?.mapNotNull { it.obj("text")?.str("content")?.trim()?.takeIf { s -> s.isNotBlank() } }
                .orEmpty()

            val handle = metaParts.firstOrNull { it.startsWith("@") }
                ?: c4Header?.obj("channelHandleText")?.text()
            val subscribers = metaParts.firstOrNull {
                it.contains("구독자", true) || it.contains("subscriber", true) || it.contains("登録者", true)
            } ?: c4Header?.obj("subscriberCountText")?.text()
            val videoCount = metaParts.firstOrNull {
                it.contains("동영상", true) || it.contains("video", true) || it.contains("本", true)
            } ?: c4Header?.obj("videosCountText")?.text()

            val avatar = meta?.obj("avatar")?.bestThumbnail()
                ?: headerVm?.obj("image")?.bestThumbnail()
                ?: c4Header?.obj("avatar")?.bestThumbnail()
            val banner = headerVm?.obj("banner")?.bestThumbnail()
                ?: c4Header?.obj("banner")?.bestThumbnail()

            val availableTabs = linkedMapOf<YouTubeChannelTabKind, String>()
            res.findAll("tabRenderer").forEach { tabNode ->
                val tabTitle = tabNode.str("title").orEmpty().lowercase()
                val endpoint = tabNode.obj("endpoint", "browseEndpoint")
                val params = endpoint?.str("params")
                val url = tabNode.obj("endpoint", "commandMetadata", "webCommandMetadata")?.str("url").orEmpty().lowercase()
                val kind = when {
                    url.endsWith("/videos") || tabTitle == "videos" || tabTitle == "동영상" || tabTitle == "動画" -> YouTubeChannelTabKind.VIDEOS
                    url.endsWith("/shorts") || tabTitle == "shorts" || tabTitle == "ショート" -> YouTubeChannelTabKind.SHORTS
                    url.endsWith("/streams") || tabTitle == "live" || tabTitle == "라이브" || tabTitle == "ライブ" -> YouTubeChannelTabKind.LIVE
                    url.endsWith("/playlists") || tabTitle == "playlists" || tabTitle == "재생목록" || tabTitle == "再生リスト" -> YouTubeChannelTabKind.PLAYLISTS
                    else -> null
                }
                if (kind != null && !params.isNullOrBlank()) {
                    availableTabs[kind] = params
                }
            }

            val searchParams = res.findFirst("expandableTabRenderer")
                ?.obj("endpoint", "browseEndpoint")
                ?.str("params")
                ?.takeIf { it.isNotBlank() }

            return YouTubeChannelSummary(
                channelId = meta?.str("externalId") ?: channelId,
                title = title,
                handle = handle,
                subscribers = subscribers,
                videoCountText = videoCount,
                avatar = avatar,
                banner = banner,
                availableTabs = availableTabs,
                searchParams = searchParams,
            )
        }

        /**
         * Parses a `www.youtube.com/youtubei/v1/browse` in-channel search response (`expandableTabRenderer`
         * or its continuation). Pure function for unit testing.
         */
        internal fun parseChannelVideoSearchResponse(
            res: JsonElement?,
            channelId: String,
            fallbackChannelName: String? = null,
        ): YouTubeChannelPage {
            if (res == null) return YouTubeChannelPage(tab = YouTubeChannelTabKind.VIDEOS)
            val summary = parseChannelSummary(res, channelId)
            val ownerName = summary?.title?.takeIf { it.isNotBlank() } ?: fallbackChannelName.orEmpty()

            val expandable = res.findAll("expandableTabRenderer")
                .firstOrNull { it.str("selected") == "true" || it.obj("content") != null }
            val activeTab = res.findAll("tabRenderer").firstOrNull { it.str("selected") == "true" }
            val contentRoot: JsonElement = expandable?.obj("content")
                ?: res.obj("onResponseReceivedActions")
                ?: activeTab?.obj("content")
                ?: res

            val videos = parseVideosFromContainer(
                root = contentRoot,
                ownerName = ownerName,
                channelId = channelId,
                isShortsTab = false,
            )
            val continuation = extractFeedContinuation(contentRoot) ?: extractFeedContinuation(res)
            return YouTubeChannelPage(
                summary = summary,
                tab = YouTubeChannelTabKind.VIDEOS,
                videos = videos,
                continuation = continuation,
            )
        }

        /** Case-insensitive multi-token local filter over already-loaded channel videos. */
        internal fun filterVideosLocally(
            videos: List<YouTubeVideoItem>,
            query: String,
        ): List<YouTubeVideoItem> {
            val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (tokens.isEmpty()) return emptyList()
            return videos.filter { v ->
                val haystack = "${v.title} ${v.channelName}".lowercase()
                tokens.all { token -> token in haystack }
            }
        }

        internal fun parseSortTokens(root: JsonElement?): Map<YouTubeSortOrder, String> {
            if (root == null) return emptyMap()
            val out = linkedMapOf<YouTubeSortOrder, String>()
            fun matchOrder(label: String): YouTubeSortOrder? = when {
                label.contains("latest") || label.contains("최신") || label.contains("最新") -> YouTubeSortOrder.LATEST
                label.contains("popular") || label.contains("인기") || label.contains("人気") -> YouTubeSortOrder.POPULAR
                label.contains("oldest") || label.contains("날짜") || label.contains("오래") || label.contains("古い") -> YouTubeSortOrder.OLDEST
                else -> null
            }
            root.findAll("chipCloudChipRenderer").forEach { chip ->
                val label = chip.obj("text")?.text().orEmpty().trim().lowercase()
                val token = chip.findFirst("continuationCommand")?.str("token")
                    ?: chip.findFirst("reloadContinuationItemsCommand")?.str("token")
                    ?: return@forEach
                val order = matchOrder(label)
                if (order != null) out[order] = token
            }
            root.findAll("chipViewModel").forEach { chip ->
                val label = (chip.str("text") ?: chip.obj("text")?.str("content") ?: chip.obj("text")?.text()).orEmpty().trim().lowercase()
                val token = chip.findFirst("continuationCommand")?.str("token")
                    ?: chip.findFirst("reloadContinuationItemsCommand")?.str("token")
                    ?: return@forEach
                val order = matchOrder(label)
                if (order != null && order !in out) out[order] = token
            }
            return out
        }

        private val COUNT_NUMBER_REGEX = Regex("""([0-9]+(?:[.,][0-9]+)?)""")

        /** Parses view count labels across Korean/English/Japanese (e.g., "조회수 120만회", "45.2만회", "1.5M views", "1,234"). */
        internal fun parseViewCount(text: String?): Long? {
            val raw = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val normalized = raw.replace(" ", "")
            // Plain comma-separated integer when no multiplier unit is present
            val hasUnit = normalized.contains("억") || normalized.contains("만") || normalized.contains("천") ||
                normalized.contains("億") || normalized.contains("万") ||
                Regex("""[0-9][.,0-9]*[kmbKMB]\b""").containsMatchIn(raw)
            if (!hasUnit) {
                val digits = raw.replace(",", "").let { Regex("""\d+""").find(it)?.value } ?: return null
                return digits.toLongOrNull()
            }
            val numMatch = COUNT_NUMBER_REGEX.find(raw.replace(",", "")) ?: return null
            val base = numMatch.groupValues[1].replace(",", ".").toDoubleOrNull() ?: return null
            val after = raw.substring(numMatch.range.last + 1).trim().lowercase()
            val multiplier = when {
                after.startsWith("억") || after.startsWith("億") -> 100_000_000.0
                after.startsWith("만") || after.startsWith("万") -> 10_000.0
                after.startsWith("천") -> 1_000.0
                after.startsWith("b") -> 1_000_000_000.0
                after.startsWith("m") -> 1_000_000.0
                after.startsWith("k") -> 1_000.0
                else -> 1.0
            }
            return (base * multiplier).toLong().takeIf { it >= 0L }
        }

        /** Parses relative publish text into approximate age in minutes (smaller = newer, larger = older). */
        internal fun parsePublishedAgeMinutes(text: String?): Long? {
            val raw = text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            val num = Regex("""(\d+)""").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: return null
            val unitMinutes = when {
                raw.contains("년") || raw.contains("year") || raw.contains("年") -> 525_600L
                raw.contains("개월") || raw.contains("month") || raw.contains("か月") || raw.contains("ヶ月") -> 43_200L
                raw.contains("주") || raw.contains("week") || raw.contains("週間") -> 10_080L
                raw.contains("일") || raw.contains("day") || raw.contains("日") -> 1_440L
                raw.contains("시간") || raw.contains("hour") || raw.contains("時間") -> 60L
                raw.contains("분") || raw.contains("minute") || raw.contains("分") -> 1L
                raw.contains("초") || raw.contains("second") || raw.contains("秒") -> 0L
                else -> return null
            }
            return num * unitMinutes
        }

        /** Client-side sort fallback when YouTube omits a server sort continuation token (e.g., Oldest on Shorts). */
        internal fun sortVideosClientSide(
            videos: List<YouTubeVideoItem>,
            order: YouTubeSortOrder,
        ): List<YouTubeVideoItem> {
            if (videos.size <= 1) return videos
            val indexed = videos.withIndex().toList()
            val ages = videos.map { parsePublishedAgeMinutes(it.publishedText) }
            val hasAges = ages.count { it != null } * 2 >= videos.size
            return when (order) {
                YouTubeSortOrder.LATEST -> if (hasAges) {
                    indexed.sortedWith(
                        compareBy<IndexedValue<YouTubeVideoItem>> { ages[it.index] ?: Long.MAX_VALUE }
                            .thenBy { it.index },
                    ).map { it.value }
                } else {
                    videos
                }
                YouTubeSortOrder.POPULAR -> indexed.sortedWith(
                    compareByDescending<IndexedValue<YouTubeVideoItem>> { parseViewCount(it.value.viewCountText) ?: -1L }
                        .thenBy { it.index },
                ).map { it.value }
                YouTubeSortOrder.OLDEST -> if (hasAges) {
                    indexed.sortedWith(
                        compareByDescending<IndexedValue<YouTubeVideoItem>> { ages[it.index] ?: -1L }
                            .thenByDescending { it.index },
                    ).map { it.value }
                } else {
                    videos.asReversed()
                }
            }
        }

        internal fun parseVideosFromContainer(
            root: JsonElement?,
            ownerName: String,
            channelId: String?,
            isShortsTab: Boolean = false,
        ): List<YouTubeVideoItem> {
            if (root == null) return emptyList()
            val out = mutableListOf<YouTubeVideoItem>()
            val seen = HashSet<String>()

            fun addUnique(item: YouTubeVideoItem?) {
                if (item != null && item.videoId.isNotBlank() && seen.add(item.videoId)) {
                    out += item
                }
            }

            // 1. Standard videoRenderer & gridVideoRenderer (Videos / Live tabs)
            (root.findAll("videoRenderer") + root.findAll("gridVideoRenderer")).forEach { r ->
                addUnique(parseVideoRenderer(r, ownerName, channelId, isShort = isShortsTab))
            }

            // 2. Shorts: shortsLockupViewModel (2025+ WEB client) & legacy reelItemRenderer
            root.findAll("shortsLockupViewModel").forEach { r ->
                addUnique(parseShortsLockup(r, ownerName, channelId))
            }
            root.findAll("reelItemRenderer").forEach { r ->
                addUnique(parseReelItem(r, ownerName, channelId))
            }

            // 3. Modern lockupViewModel (some Live/Videos channel items)
            root.findAll("lockupViewModel").forEach { r ->
                if (r.str("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") {
                    addUnique(parseLockupVideo(r, ownerName, channelId))
                }
            }

            return out
        }

        internal fun parseVideoRenderer(
            r: JsonElement,
            ownerName: String,
            channelId: String?,
            isShort: Boolean = false,
        ): YouTubeVideoItem? {
            val id = r.str("videoId")?.takeIf { it.isNotBlank() } ?: return null
            // Drop upcoming premieres/scheduled reminders that have no playable stream yet
            if (r.obj("upcomingEventData") != null) return null
            val title = r.obj("title")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val lengthText = r.obj("lengthText")?.text()?.trim()
                ?: r.arr("thumbnailOverlays")?.firstNotNullOfOrNull {
                    it.obj("thumbnailOverlayTimeStatusRenderer")?.obj("text")?.text()?.trim()
                }
            val badges = r.arr("badges").orEmpty().mapNotNull { it.str("metadataBadgeRenderer", "style") }
            val overlays = r.arr("thumbnailOverlays").orEmpty().mapNotNull { it.str("thumbnailOverlayTimeStatusRenderer", "style") }
            val isLive = "BADGE_STYLE_TYPE_LIVE_NOW" in badges || "LIVE" in overlays ||
                lengthText.equals("LIVE", ignoreCase = true)
            val isShortOverlay = isShort || "SHORTS" in overlays
            val durationSec = if (isLive) 0 else parseDurationSec(lengthText)
            val views = (r.obj("shortViewCountText") ?: r.obj("viewCountText"))?.text()?.trim()
            val published = r.obj("publishedTimeText")?.text()?.trim()
            val ownerRun = (r.obj("ownerText") ?: r.obj("shortBylineText") ?: r.obj("longBylineText"))?.runs()?.firstOrNull()
            val resolvedChannelName = ownerRun?.str("text")?.takeIf { it.isNotBlank() } ?: ownerName
            val resolvedChannelId = ownerRun?.str("navigationEndpoint", "browseEndpoint", "browseId") ?: channelId
            val thumb = r.obj("thumbnail")?.bestThumbnail() ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
            return YouTubeVideoItem(
                videoId = id,
                title = title,
                channelName = resolvedChannelName,
                channelId = resolvedChannelId,
                thumbnail = thumb,
                durationSec = durationSec,
                durationText = lengthText?.takeIf { !isLive && durationSec > 0 },
                viewCountText = views,
                publishedText = published,
                isShort = isShortOverlay,
                isLive = isLive,
            )
        }

        private fun parseShortsLockup(r: JsonElement, ownerName: String, channelId: String?): YouTubeVideoItem? {
            val id = r.obj("onTap", "innertubeCommand", "reelWatchEndpoint")?.str("videoId")
                ?: r.findFirst("reelWatchEndpoint")?.str("videoId")
                ?: r.str("entityId")?.removePrefix("shorts-shelf-item-")?.takeIf { it.length == 11 }
                ?: return null
            val overlayMeta = r.obj("overlayMetadata")
            val title = overlayMeta?.obj("primaryText")?.str("content")?.trim()?.takeIf { it.isNotBlank() }
                ?: r.str("accessibilityText")?.substringBefore(",")?.trim()?.takeIf { it.isNotBlank() }
                ?: return null
            val views = overlayMeta?.obj("secondaryText")?.str("content")?.trim()
            val thumb = r.obj("thumbnail")?.bestThumbnail() ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
            return YouTubeVideoItem(
                videoId = id,
                title = title,
                channelName = ownerName,
                channelId = channelId,
                thumbnail = thumb,
                durationSec = 0,
                durationText = "Shorts",
                viewCountText = views,
                publishedText = null,
                isShort = true,
                isLive = false,
            )
        }

        private fun parseReelItem(r: JsonElement, ownerName: String, channelId: String?): YouTubeVideoItem? {
            val id = r.str("videoId")?.takeIf { it.isNotBlank() } ?: return null
            val title = r.obj("headline")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val views = r.obj("viewCountText")?.text()?.trim()
            val thumb = r.obj("thumbnail")?.bestThumbnail() ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
            return YouTubeVideoItem(
                videoId = id,
                title = title,
                channelName = ownerName,
                channelId = channelId,
                thumbnail = thumb,
                durationSec = 0,
                durationText = "Shorts",
                viewCountText = views,
                publishedText = null,
                isShort = true,
                isLive = false,
            )
        }

        private fun parseLockupVideo(r: JsonElement, ownerName: String, channelId: String?): YouTubeVideoItem? {
            val id = r.str("contentId")?.takeIf { it.isNotBlank() } ?: return null
            val meta = r.obj("metadata", "lockupMetadataViewModel") ?: return null
            val title = meta.str("title", "content")?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val badges = r.obj("contentImage")?.findAll("thumbnailBadgeViewModel").orEmpty()
            val isLive = badges.any { it.str("badgeStyle")?.contains("LIVE", true) == true || it.str("text").equals("LIVE", true) }
            val durationText = badges.firstNotNullOfOrNull { b ->
                b.str("text")?.trim()?.takeIf { parseDurationSec(it) > 0 }
            }
            val durationSec = if (isLive) 0 else parseDurationSec(durationText)
            val rows = meta.obj("metadata", "contentMetadataViewModel")?.arr("metadataRows").orEmpty()
            val parts = rows.flatMap { row ->
                row.arr("metadataParts").orEmpty().mapNotNull { it.obj("text")?.str("content")?.trim()?.takeIf { s -> s.isNotBlank() } }
            }
            val resolvedChannel = parts.firstOrNull()?.takeIf { parts.size >= 3 } ?: ownerName
            val remaining = if (parts.size >= 3) parts.drop(1) else parts
            val views = remaining.getOrNull(0)
            val published = remaining.getOrNull(1)
            val thumb = r.obj("contentImage")?.bestThumbnail() ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
            return YouTubeVideoItem(
                videoId = id,
                title = title,
                channelName = resolvedChannel.ifBlank { ownerName },
                channelId = channelId,
                thumbnail = thumb,
                durationSec = durationSec,
                durationText = durationText,
                viewCountText = views,
                publishedText = published,
                isShort = false,
                isLive = isLive,
            )
        }

        internal fun parsePlaylistsFromContainer(root: JsonElement?, ownerName: String): List<YouTubeChannelPlaylistItem> {
            if (root == null) return emptyList()
            val out = mutableListOf<YouTubeChannelPlaylistItem>()
            val seen = HashSet<String>()

            fun addUnique(item: YouTubeChannelPlaylistItem?) {
                if (item != null && item.playlistId.isNotBlank() && seen.add(item.playlistId)) out += item
            }

            fun extractPlaylistId(r: JsonElement): String? {
                val watchPlId = r.findFirst("watchEndpoint")?.str("playlistId")?.trim()?.takeIf { it.isNotBlank() }
                if (watchPlId != null) return watchPlId.removePrefix("VL")
                val browsePlId = r.findAll("browseEndpoint")
                    .firstNotNullOfOrNull { ep ->
                        ep.str("browseId")?.trim()?.takeIf { id ->
                            id.startsWith("VL") || id.startsWith("PL") || id.startsWith("OLAK") ||
                                id.startsWith("UU") || id.startsWith("RD") || id.startsWith("MPREb_")
                        }
                    }
                if (browsePlId != null) return browsePlId.removePrefix("VL")
                return r.str("contentId")?.trim()?.removePrefix("VL")?.takeIf { it.isNotBlank() }
            }

            // Modern lockupViewModel (LOCKUP_CONTENT_TYPE_PLAYLIST / ALBUM / PODCAST or collectionThumbnailViewModel)
            root.findAll("lockupViewModel").forEach { r ->
                val type = r.str("contentType").orEmpty()
                val hasCollectionThumb = r.obj("contentImage")?.findFirst("collectionThumbnailViewModel") != null
                val isPlaylistLike = type.contains("PLAYLIST", true) ||
                    type.contains("ALBUM", true) ||
                    type.contains("PODCAST", true) ||
                    (type.isBlank() && hasCollectionThumb)
                if (!isPlaylistLike) return@forEach
                val id = extractPlaylistId(r) ?: return@forEach
                val meta = r.obj("metadata", "lockupMetadataViewModel")
                val title = meta?.str("title", "content")?.trim()?.takeIf { it.isNotBlank() } ?: return@forEach
                val countBadge = r.obj("contentImage")?.findAll("thumbnailBadgeViewModel")
                    ?.firstNotNullOfOrNull { it.str("text")?.trim()?.takeIf { s -> s.isNotBlank() } }
                val firstVideoId = r.findFirst("watchEndpoint")?.str("videoId")?.trim()?.takeIf { it.isNotBlank() }
                val thumb = r.obj("contentImage")?.bestThumbnail()
                    ?: r.bestThumbnail()
                    ?: firstVideoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                addUnique(YouTubeChannelPlaylistItem(id, title, countBadge, thumb, ownerName.ifBlank { null }))
            }

            // Legacy gridPlaylistRenderer / playlistRenderer / compactPlaylistRenderer
            (root.findAll("gridPlaylistRenderer") + root.findAll("playlistRenderer") + root.findAll("compactPlaylistRenderer")).forEach { r ->
                val id = (r.str("playlistId") ?: extractPlaylistId(r))?.takeIf { it.isNotBlank() } ?: return@forEach
                val title = r.obj("title")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: return@forEach
                val count = (r.obj("videoCountShortText") ?: r.obj("videoCountText"))?.text()?.trim()
                val firstVideoId = r.findFirst("watchEndpoint")?.str("videoId")?.trim()?.takeIf { it.isNotBlank() }
                val thumb = r.obj("thumbnail")?.bestThumbnail()
                    ?: r.arr("thumbnails")?.firstOrNull()?.bestThumbnail()
                    ?: r.bestThumbnail()
                    ?: firstVideoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                addUnique(YouTubeChannelPlaylistItem(id, title, count, thumb, ownerName.ifBlank { null }))
            }

            return out
        }

        /**
         * Parses a www.youtube.com/browse, www.youtube.com/next, or YouTube Music browse playlist response
         * (`VLPL...`, `VLOLAK5uy_...`, `VLWL`, etc.). Also extracts `setVideoId` for two-way Watch Later removals.
         */
        internal fun parsePlaylistResponse(res: JsonElement?, playlistId: String): YouTubePlaylistPage {
            if (res == null) return YouTubePlaylistPage(playlistId, "")
            val header = res.findFirst("playlistHeaderRenderer")
                ?: res.findFirst("pageHeaderViewModel")
                ?: res.findFirst("musicResponsiveHeaderRenderer")
                ?: res.findFirst("musicDetailHeaderRenderer")
            val rawPanel = res.findFirst("playlist")
            val panel = rawPanel?.obj("playlist") ?: rawPanel
            val title = header?.obj("title")?.text()?.takeIf { it.isNotBlank() }
                ?: header?.obj("title", "dynamicTextViewModel", "text")?.str("content")?.takeIf { it.isNotBlank() }
                ?: res.obj("metadata", "playlistMetadataRenderer")?.str("title")?.takeIf { it.isNotBlank() }
                ?: panel?.str("title")?.takeIf { it.isNotBlank() }
                ?: panel?.obj("titleText")?.text()?.takeIf { it.isNotBlank() }
                ?: ""
            val subtitle = header?.obj("numVideosText")?.text()?.takeIf { it.isNotBlank() }
                ?: header?.obj("ownerText")?.text()?.takeIf { it.isNotBlank() }
                ?: header?.obj("subtitle")?.text()?.takeIf { it.isNotBlank() }
                ?: panel?.obj("ownerName")?.text()?.takeIf { it.isNotBlank() }

            val videos = mutableListOf<YouTubeVideoItem>()
            val seen = HashSet<String>()

            fun addVideo(v: YouTubeVideoItem?) {
                if (v != null && v.videoId.isNotBlank() && seen.add(v.videoId)) videos += v
            }

            // 1. Standard WEB playlistVideoRenderer
            res.findAll("playlistVideoRenderer").forEach { r ->
                val id = r.str("videoId")?.takeIf { it.isNotBlank() } ?: return@forEach
                val itemTitle = r.obj("title")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: return@forEach
                val lengthText = r.obj("lengthText")?.text()?.trim()
                val durationSec = r.str("lengthSeconds")?.toIntOrNull() ?: parseDurationSec(lengthText)
                val ownerRun = r.obj("shortBylineText")?.runs()?.firstOrNull()
                val channelName = ownerRun?.str("text").orEmpty()
                val channelId = ownerRun?.str("navigationEndpoint", "browseEndpoint", "browseId")
                val infoRuns = r.obj("videoInfo")?.runs().orEmpty().mapNotNull { it.str("text")?.trim()?.takeIf { s -> s.isNotBlank() && s != "•" && s != "·" } }
                val views = infoRuns.getOrNull(0)
                val published = infoRuns.getOrNull(1)
                val thumb = r.obj("thumbnail")?.bestThumbnail() ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                val setVideoId = r.str("setVideoId")
                addVideo(
                    YouTubeVideoItem(
                        videoId = id,
                        title = itemTitle,
                        channelName = channelName,
                        channelId = channelId,
                        thumbnail = thumb,
                        durationSec = durationSec,
                        durationText = lengthText,
                        viewCountText = views,
                        publishedText = published,
                        setVideoId = setVideoId,
                    ),
                )
            }

            // 2. WEB /next playlistPanelVideoRenderer
            res.findAll("playlistPanelVideoRenderer").forEach { r ->
                val id = r.str("videoId")?.takeIf { it.isNotBlank() } ?: return@forEach
                val itemTitle = r.obj("title")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: return@forEach
                val lengthText = r.obj("lengthText")?.text()?.trim()
                val durationSec = parseDurationSec(lengthText)
                val ownerRun = (r.obj("shortBylineText") ?: r.obj("longBylineText"))?.runs()?.firstOrNull()
                val channelName = ownerRun?.str("text").orEmpty()
                val channelId = ownerRun?.str("navigationEndpoint", "browseEndpoint", "browseId")
                val thumb = r.obj("thumbnail")?.bestThumbnail() ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                addVideo(
                    YouTubeVideoItem(
                        videoId = id,
                        title = itemTitle,
                        channelName = channelName,
                        channelId = channelId,
                        thumbnail = thumb,
                        durationSec = durationSec,
                        durationText = lengthText,
                    ),
                )
            }

            // 3. Modern lockupViewModel video rows inside playlists
            if (videos.isEmpty()) {
                res.findAll("lockupViewModel").forEach { r ->
                    val type = r.str("contentType").orEmpty()
                    if (type.isBlank() || type.contains("VIDEO", true)) {
                        addVideo(parseLockupVideo(r, ownerName = subtitle.orEmpty(), channelId = null))
                    }
                }
            }

            // 4. Fallback videoRenderer / gridVideoRenderer
            if (videos.isEmpty()) {
                (res.findAll("videoRenderer") + res.findAll("gridVideoRenderer")).forEach { r ->
                    addVideo(parseVideoRenderer(r, ownerName = subtitle.orEmpty(), channelId = null))
                }
            }

            // 5. Fallback YouTube Music musicResponsiveListItemRenderer
            if (videos.isEmpty()) {
                res.findAll("musicResponsiveListItemRenderer").forEach { r ->
                    val id = r.findFirst("watchEndpoint")?.str("videoId")?.takeIf { it.isNotBlank() }
                        ?: r.str("playlistItemData", "videoId")?.takeIf { it.isNotBlank() }
                        ?: return@forEach
                    val flexCols = r.arr("flexColumns").orEmpty()
                    val itemTitle = flexCols.getOrNull(0)
                        ?.obj("musicResponsiveListItemFlexColumnRenderer", "text")?.text()?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?: return@forEach
                    val subRuns = flexCols.getOrNull(1)
                        ?.obj("musicResponsiveListItemFlexColumnRenderer", "text")?.runs().orEmpty()
                    val artistRun = subRuns.firstOrNull { run ->
                        val t = run.str("text")?.trim().orEmpty()
                        t.isNotBlank() && t != "•" && t != "·" && parseDurationSec(t) == 0
                    }
                    val channelName = artistRun?.str("text")?.trim().orEmpty()
                    val channelId = artistRun?.str("navigationEndpoint", "browseEndpoint", "browseId")
                    val fixedCols = r.arr("fixedColumns").orEmpty()
                    val lengthText = fixedCols.firstNotNullOfOrNull { col ->
                        col.obj("musicResponsiveListItemFixedColumnRenderer", "text")?.text()?.trim()
                            ?.takeIf { parseDurationSec(it) > 0 }
                    } ?: subRuns.lastOrNull()?.str("text")?.trim()?.takeIf { parseDurationSec(it) > 0 }
                    val durationSec = parseDurationSec(lengthText)
                    val thumb = r.obj("thumbnail")?.bestThumbnail() ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                    addVideo(
                        YouTubeVideoItem(
                            videoId = id,
                            title = itemTitle,
                            channelName = channelName,
                            channelId = channelId,
                            thumbnail = thumb,
                            durationSec = durationSec,
                            durationText = lengthText,
                        ),
                    )
                }
            }

            val continuation = extractFeedContinuation(res)
            return YouTubePlaylistPage(
                playlistId = playlistId,
                title = title,
                subtitle = subtitle,
                videos = videos,
                continuation = continuation,
            )
        }

        /** Parses related videos from a www.youtube.com/next response (`secondaryResults`). */
        internal fun parseRelatedVideos(res: JsonElement?): List<YouTubeVideoItem> {
            if (res == null) return emptyList()
            val secondary = res.findFirst("secondaryResults") ?: res
            val out = mutableListOf<YouTubeVideoItem>()
            val seen = HashSet<String>()
            fun addUnique(v: YouTubeVideoItem?) {
                if (v != null && !v.isLive && v.videoId.isNotBlank() && seen.add(v.videoId)) out += v
            }
            secondary.findAll("compactVideoRenderer").forEach { r ->
                addUnique(parseVideoRenderer(r, ownerName = "", channelId = null))
            }
            secondary.findAll("lockupViewModel").forEach { r ->
                if (r.str("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") {
                    addUnique(parseLockupVideo(r, ownerName = "", channelId = null))
                }
            }
            return out
        }

        /** Extracts uploader UC... channelId from a www.youtube.com/next response. */
        internal fun extractUploaderChannelId(nextRes: JsonElement?, artistName: String): String? {
            if (nextRes == null) return null
            val ownerRenderer = nextRes.findFirst("videoOwnerRenderer")
            val ownerChannelId = ownerRenderer?.obj("navigationEndpoint", "browseEndpoint")?.str("browseId")
                ?: ownerRenderer?.obj("title")?.runs()?.firstOrNull()?.str("navigationEndpoint", "browseEndpoint", "browseId")
            val ownerName = ownerRenderer?.obj("title")?.text().orEmpty()
            val badges = ownerRenderer?.arr("badges").orEmpty().mapNotNull { it.str("metadataBadgeRenderer", "style") }
            val isVerifiedArtist = "BADGE_STYLE_TYPE_VERIFIED_ARTIST" in badges
            if (!ownerChannelId.isNullOrBlank() && ownerChannelId.startsWith("UC")) {
                if (isVerifiedArtist || matchesArtistName(ownerName, artistName)) return ownerChannelId
            }
            return null
        }

        /** Picks the best matching YouTube channel from a channel-filtered search response. */
        internal fun pickVerifiedArtistChannelId(searchRes: JsonElement?, artistName: String): String? {
            if (searchRes == null) return null
            val channels = searchRes.findAll("channelRenderer")
            var bestId: String? = null
            var bestScore = Int.MIN_VALUE
            for (ch in channels) {
                val id = ch.str("channelId")?.takeIf { it.startsWith("UC") } ?: continue
                val title = ch.obj("title")?.text().orEmpty()
                val badges = ch.arr("ownerBadges").orEmpty().mapNotNull { it.str("metadataBadgeRenderer", "style") }
                val isVerifiedArtist = "BADGE_STYLE_TYPE_VERIFIED_ARTIST" in badges
                val isVerified = "BADGE_STYLE_TYPE_VERIFIED" in badges
                val nameMatch = matchesArtistName(title, artistName)
                var score = 0
                if (isVerifiedArtist) score += 100
                if (isVerified) score += 20
                if (nameMatch) score += 50
                if (title.equals(artistName, ignoreCase = true)) score += 30
                if (score > bestScore && (isVerifiedArtist || nameMatch)) {
                    bestScore = score
                    bestId = id
                }
            }
            return bestId
        }

        internal fun matchesArtistName(candidate: String, target: String): Boolean {
            val c = normalizeName(candidate)
            val t = normalizeName(target)
            if (c.isEmpty() || t.isEmpty()) return false
            return c == t || c.contains(t) || t.contains(c)
        }

        private fun normalizeName(s: String): String = s.lowercase()
            .replace("official", "")
            .replace("vevo", "")
            .replace("topic", "")
            .replace(Regex("[^\\p{L}\\p{N}]"), "")

        /** Parses `MM:SS` or `HH:MM:SS` strings into seconds (returns 0 on invalid/LIVE). */
        internal fun parseDurationSec(raw: String?): Int {
            if (raw.isNullOrBlank()) return 0
            val clean = raw.trim()
            if (':' !in clean) return 0
            val parts = clean.split(':').map { it.trim().toIntOrNull() ?: return 0 }
            return when (parts.size) {
                2 -> parts[0] * 60 + parts[1]
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                else -> 0
            }.coerceAtLeast(0)
        }

        /** Normalizes protocol-relative YouTube avatar URLs (`//yt3...` -> `https://yt3...`). */
        internal fun normalizeThumbnailUrl(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return when {
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
                else -> null
            }
        }

        /** Parses a `www.youtube.com/youtubei/v1/search` (`params=EgIQAg==`) channel search response. */
        internal fun parseChannelSearchResponse(res: JsonElement?): YouTubeChannelListPage {
            if (res == null) return YouTubeChannelListPage()
            val out = mutableListOf<YouTubeChannelItem>()
            val seen = HashSet<String>()
            (res.findAll("channelRenderer") + res.findAll("gridChannelRenderer")).forEach { r ->
                val item = parseChannelRenderer(r) ?: return@forEach
                if (seen.add(item.channelId)) out += item
            }
            val cont = extractFeedContinuation(res)
            return YouTubeChannelListPage(channels = out, continuation = cont)
        }

        /** Parses a `www.youtube.com/youtubei/v1/browse` (`browseId=FEchannels`) subscriptions response. */
        internal fun parseSubscribedChannelsResponse(res: JsonElement?): YouTubeChannelListPage {
            if (res == null) return YouTubeChannelListPage()
            val out = mutableListOf<YouTubeChannelItem>()
            val seen = HashSet<String>()
            val candidates = res.findAll("channelRenderer") +
                res.findAll("gridChannelRenderer") +
                res.findAll("channelListItemRenderer")
            candidates.forEach { r ->
                val item = parseChannelRenderer(r) ?: return@forEach
                if (seen.add(item.channelId)) out += item
            }
            val cont = extractFeedContinuation(res)
            return YouTubeChannelListPage(channels = out, continuation = cont)
        }

        /** Parses signed-in subscribed channels from `www.youtube.com/youtubei/v1/guide`. */
        internal fun parseGuideSubscriptionsResponse(res: JsonElement?): List<YouTubeChannelItem> {
            if (res == null) return emptyList()
            val sections = res.findAll("guideSubscriptionsSectionRenderer")
            if (sections.isEmpty()) return emptyList()
            val out = mutableListOf<YouTubeChannelItem>()
            val seen = HashSet<String>()
            sections.forEach { section ->
                section.findAll("guideEntryRenderer").forEach { entry ->
                    val browseId = entry.str("navigationEndpoint", "browseEndpoint", "browseId")
                        ?.takeIf { it.startsWith("UC") }
                        ?: return@forEach
                    val title = entry.obj("formattedTitle")?.text()?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?: return@forEach
                    val canonical = entry.str("navigationEndpoint", "browseEndpoint", "canonicalBaseUrl")
                    val handle = canonical?.removePrefix("/")?.takeIf { it.startsWith("@") }
                    val thumb = normalizeThumbnailUrl(entry.obj("thumbnail")?.bestThumbnail())
                    if (seen.add(browseId)) {
                        out += YouTubeChannelItem(
                            channelId = browseId,
                            title = title,
                            handle = handle,
                            thumbnail = thumb,
                        )
                    }
                }
            }
            return out
        }

        private fun parseChannelRenderer(r: JsonElement): YouTubeChannelItem? {
            val id = (r.str("channelId")
                ?: r.str("navigationEndpoint", "browseEndpoint", "browseId"))
                ?.trim()
                ?.takeIf { it.startsWith("UC") }
                ?: return null
            val title = (r.obj("title")?.text() ?: r.str("title"))?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: return null
            val rawSub = r.obj("subscriberCountText")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val rawVid = r.obj("videoCountText")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val canonical = r.str("navigationEndpoint", "browseEndpoint", "canonicalBaseUrl")
                ?.removePrefix("/")
                ?.takeIf { it.startsWith("@") }

            // Modern YouTube WEB often places "@handle" in subscriberCountText and subscriber count in videoCountText.
            val handle: String?
            val subscribers: String?
            val videoCount: String?
            if (rawSub != null && rawSub.startsWith("@")) {
                handle = rawSub
                subscribers = rawVid
                videoCount = null
            } else {
                handle = canonical ?: rawVid?.takeIf { it.startsWith("@") }
                subscribers = rawSub
                videoCount = rawVid?.takeUnless { it.startsWith("@") }
            }

            val badges = (r.arr("ownerBadges").orEmpty() + r.arr("badges").orEmpty())
                .mapNotNull { it.str("metadataBadgeRenderer", "style") }
            val isVerifiedArtist = "BADGE_STYLE_TYPE_VERIFIED_ARTIST" in badges
            val isVerified = isVerifiedArtist || "BADGE_STYLE_TYPE_VERIFIED" in badges
            val thumb = normalizeThumbnailUrl(r.obj("thumbnail")?.bestThumbnail())

            return YouTubeChannelItem(
                channelId = id,
                title = title,
                handle = handle,
                subscribers = subscribers,
                videoCountText = videoCount,
                thumbnail = thumb,
                verified = isVerified,
                verifiedArtist = isVerifiedArtist,
            )
        }

        private fun extractFeedContinuation(root: JsonElement): String? {
            // continuationItemRenderer holds feed pagination tokens (distinct from sort chip continuations).
            val contItem = root.findAll("continuationItemRenderer").lastOrNull()
            return contItem?.findFirst("continuationCommand")?.str("token")
        }
    }
}
