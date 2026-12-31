package com.prism.music.custom

import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.arr
import com.prism.music.data.innertube.bestThumbnail
import com.prism.music.data.innertube.findAll
import com.prism.music.data.innertube.findFirst
import com.prism.music.data.innertube.obj
import com.prism.music.data.innertube.str
import com.prism.music.data.innertube.text
import com.prism.music.trBi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.text.NumberFormat
import java.util.Locale

object YouTubeCommentsRepository {

    internal data class ToolbarStateInfo(
        val isHearted: Boolean = false,
        val isLiked: Boolean = false,
    )

    internal data class ToolbarActionTokens(
        val likeAction: String? = null,
        val unlikeAction: String? = null,
    )

    /**
     * 로그인 상태에서는 `webPostSignedIn`으로 요청해 본인 좋아요 여부와 `performCommentActionEndpoint`
     * 액션 토큰을 함께 수신하며, 실패 시 비로그인 `webPost`로 안전하게 폴백합니다.
     */
    private suspend fun postWebComments(innerTube: InnerTube, body: JsonObject): JsonObject {
        if (!innerTube.signedIn) return innerTube.webPost("next", body)
        return try {
            innerTube.webPostSignedIn("next", body)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            innerTube.webPost("next", body)
        }
    }

    /**
     * 특정 videoId의 유튜브 댓글 첫 페이지 및 정렬 옵션을 불러옵니다.
     */
    suspend fun loadInitialComments(
        innerTube: InnerTube,
        videoId: String
    ): CommentsState = withContext(Dispatchers.IO) {
        try {
            // 1단계: /next 엔드포인트에서 comment-item-section의 continuation 토큰 획득
            val nextRes = postWebComments(innerTube, buildJsonObject { put("videoId", videoId) })
            CustomVideoDetails.seedFromNext(videoId, nextRes)

            val itemSections = nextRes.findAll("itemSectionRenderer")
            val commentSection = itemSections.firstOrNull { it.str("sectionIdentifier") == "comment-item-section" }
                ?: nextRes.findAll("engagementPanelSectionListRenderer").firstOrNull {
                    it.str("panelIdentifier") == "engagement-panel-comments-section"
                }

            if (commentSection == null) {
                return@withContext CommentsState.Disabled(
                    trBi("이 곡에는 댓글이 지원되지 않거나 사용 중지되었습니다.", "Comments are turned off or not supported for this track.")
                )
            }

            val initialToken = commentSection.findAll("continuationCommand").firstOrNull()?.str("token")
            if (initialToken.isNullOrBlank()) {
                val message = commentSection.findAll("messageRenderer").firstOrNull()?.obj("text")?.text()
                return@withContext CommentsState.Disabled(
                    message ?: trBi("이 곡에는 댓글이 사용 중지되었거나 없습니다.", "Comments are turned off or unavailable for this track.")
                )
            }

            // 2단계: 토큰을 사용해 실제 댓글 목록과 헤더 정보 요청
            return@withContext loadCommentsByToken(innerTube, initialToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PrismComments", "Failed to load initial comments for $videoId: $e")
            return@withContext CommentsState.Error(
                trBi(
                    "댓글을 불러오는 중 오류가 발생했습니다: ${e.message?.take(60) ?: "네트워크 오류"}",
                    "Failed to load comments: ${e.message?.take(60) ?: "Network error"}"
                )
            )
        }
    }

    /**
     * 특정 continuation 토큰(정렬 변경 또는 초기 로드)으로 댓글 목록을 불러옵니다.
     */
    suspend fun loadCommentsByToken(
        innerTube: InnerTube,
        token: String
    ): CommentsState = withContext(Dispatchers.IO) {
        try {
            val res = postWebComments(innerTube, buildJsonObject { put("continuation", token) })
            val parsed = parseCommentsPage(res)

            if (parsed.comments.isEmpty()) {
                return@withContext CommentsState.Disabled(trBi("등록된 댓글이 없습니다.", "No comments yet."))
            }

            return@withContext CommentsState.Success(
                totalCountText = parsed.totalCountText,
                sortOptions = parsed.sortOptions,
                comments = parsed.comments,
                nextContinuationToken = parsed.nextContinuationToken
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PrismComments", "Failed to load comments by token: $e")
            return@withContext CommentsState.Error(
                trBi(
                    "댓글을 불러오지 못했습니다: ${e.message?.take(60) ?: "오류"}",
                    "Couldn't load comments: ${e.message?.take(60) ?: "Error"}"
                )
            )
        }
    }

    /**
     * 다음 페이지(무한 스크롤) 댓글을 추가로 불러옵니다.
     */
    suspend fun loadNextPage(
        innerTube: InnerTube,
        nextToken: String
    ): Result<Pair<List<YouTubeComment>, String?>> = withContext(Dispatchers.IO) {
        try {
            val res = postWebComments(innerTube, buildJsonObject { put("continuation", nextToken) })
            val parsed = parseCommentsPage(res)
            Result.success(parsed.comments to parsed.nextContinuationToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 특정 댓글의 대댓글(답글) 목록을 불러옵니다.
     */
    suspend fun loadReplies(
        innerTube: InnerTube,
        replyToken: String
    ): Result<Pair<List<YouTubeComment>, String?>> = withContext(Dispatchers.IO) {
        try {
            val res = postWebComments(innerTube, buildJsonObject { put("continuation", replyToken) })
            Result.success(parseReplies(res))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * YouTube `comment/perform_comment_action` 엔드포인트로 댓글/답글 좋아요 또는 좋아요 취소를 실행합니다.
     */
    suspend fun performCommentLike(
        innerTube: InnerTube,
        comment: YouTubeComment,
        targetLiked: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!innerTube.signedIn) {
            return@withContext Result.failure(
                IllegalStateException(
                    trBi("댓글에 좋아요를 누르려면 YouTube 계정에 로그인해 주세요", "Sign in to your YouTube account to like comments"),
                ),
            )
        }
        val actionToken = (if (targetLiked) comment.likeAction else comment.unlikeAction)?.trim()?.takeIf { it.isNotEmpty() }
            ?: return@withContext Result.failure(
                IllegalStateException(
                    trBi("이 댓글의 좋아요 토큰을 찾을 수 없습니다", "Like action is unavailable for this comment"),
                ),
            )
        try {
            val body = buildJsonObject {
                putJsonArray("actions") {
                    add(JsonPrimitive(actionToken))
                }
            }
            val res = innerTube.webPostSignedIn("comment/perform_comment_action", body)
            if (isCommentActionSucceeded(res)) {
                Result.success(Unit)
            } else {
                val msg = res.obj("error")?.str("message")
                    ?: trBi("댓글 좋아요 처리에 실패했습니다", "Couldn't update comment like")
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PrismComments", "Failed to perform comment like for ${comment.id}: $e")
            Result.failure(e)
        }
    }

    internal fun isCommentActionSucceeded(res: JsonObject): Boolean {
        if (res.obj("error") != null) return false
        val results = res.arr("actionResults")
        if (results == null || results.isEmpty()) return true
        return results.any { entry ->
            val obj = entry as? JsonObject ?: return@any false
            val status = obj.str("status").orEmpty()
            status.isBlank() || status.equals("STATUS_SUCCEEDED", ignoreCase = true)
        }
    }

    /**
     * 좋아요 토글 후 표시할 카운트 문자열을 계산합니다.
     * - YouTube가 내려준 `likeCountLiked` / `likeCountNotLiked` 쌍이 있으면 이를 최우선으로 사용합니다.
     * - 없으면 순수 정수 카운트를 ±1 증감하며, 축약 표기("1.2만", "3.4K")는 그대로 유지합니다.
     */
    internal fun resolveNextLikeCount(
        currentCount: String?,
        likeCountNotLiked: String?,
        likeCountLiked: String?,
        targetLiked: Boolean,
    ): String? {
        val cleanNotLiked = normalizeLikeCountText(likeCountNotLiked)
        val cleanLiked = normalizeLikeCountText(likeCountLiked)
        if (targetLiked && cleanLiked != null) return cleanLiked
        if (!targetLiked && likeCountNotLiked != null) return cleanNotLiked

        val currentClean = normalizeLikeCountText(currentCount)
        if (currentClean == null) {
            return if (targetLiked) "1" else null
        }
        val plainDigits = currentClean.replace(",", "").replace(" ", "")
        val numeric = plainDigits.toLongOrNull() ?: return currentClean
        val next = (numeric + if (targetLiked) 1L else -1L).coerceAtLeast(0L)
        if (next <= 0L) return null
        return if (next >= 1000L) {
            NumberFormat.getIntegerInstance(Locale.US).format(next)
        } else {
            next.toString()
        }
    }

    private fun normalizeLikeCountText(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "0") return null
        return trimmed
    }

    private fun extractContinuationToken(cir: JsonObject): String? {
        return cir.obj("continuationEndpoint", "continuationCommand")?.str("token")
            ?: cir.obj("button", "buttonRenderer", "command", "continuationCommand")?.str("token")
            ?: cir.findFirst("continuationCommand")?.str("token")
    }

    private fun extractContinuationItems(res: JsonObject, preferredTargetPrefix: String? = null): List<JsonObject> {
        val preferred = mutableListOf<JsonObject>()
        val fallback = mutableListOf<JsonObject>()
        val endpoints = res.arr("onResponseReceivedEndpoints") ?: return fallback
        for (ep in endpoints) {
            val epObj = ep as? JsonObject ?: continue
            val cmd = epObj.obj("reloadContinuationItemsCommand")
                ?: epObj.obj("appendContinuationItemsAction")
                ?: continue
            val targetId = cmd.str("targetId").orEmpty()
            val items = cmd.arr("continuationItems") ?: continue
            val matchesTarget = preferredTargetPrefix != null && targetId.startsWith(preferredTargetPrefix)
            for (item in items) {
                val obj = item as? JsonObject ?: continue
                if (matchesTarget) preferred.add(obj)
                fallback.add(obj)
            }
        }
        return if (preferred.isNotEmpty()) preferred else fallback
    }

    private fun extractToolbarStates(res: JsonObject): Map<String, ToolbarStateInfo> {
        val states = mutableMapOf<String, ToolbarStateInfo>()
        res.obj("frameworkUpdates", "entityBatchUpdate")?.arr("mutations")?.forEach { mut ->
            val state = (mut as? JsonObject)?.obj("payload", "engagementToolbarStateEntityPayload") ?: return@forEach
            val key = state.str("key") ?: return@forEach
            states[key] = ToolbarStateInfo(
                isHearted = state.str("heartState") == "TOOLBAR_HEART_STATE_HEARTED",
                isLiked = state.str("likeState") == "TOOLBAR_LIKE_STATE_LIKED",
            )
        }
        return states
    }

    private fun extractToolbarActionTokens(res: JsonObject): Map<String, ToolbarActionTokens> {
        val actions = mutableMapOf<String, ToolbarActionTokens>()
        res.obj("frameworkUpdates", "entityBatchUpdate")?.arr("mutations")?.forEach { mut ->
            val surface = (mut as? JsonObject)?.obj("payload", "engagementToolbarSurfaceEntityPayload") ?: return@forEach
            val key = surface.str("key") ?: return@forEach
            val likeAction = surface.obj("likeCommand")
                ?.findFirst("performCommentActionEndpoint")
                ?.str("action")
                ?.takeIf { it.isNotBlank() }
            val unlikeAction = surface.obj("unlikeCommand")
                ?.findFirst("performCommentActionEndpoint")
                ?.str("action")
                ?.takeIf { it.isNotBlank() }
            if (likeAction != null || unlikeAction != null) {
                actions[key] = ToolbarActionTokens(likeAction = likeAction, unlikeAction = unlikeAction)
            }
        }
        return actions
    }

    internal fun parseCommentsPage(res: JsonObject): CommentsPage {
        // 1. 헤더(총 댓글 수, 정렬 메뉴) 추출
        var countText: String? = null
        val sortOptions = mutableListOf<CommentsSortOption>()

        val header = res.findAll("commentsHeaderRenderer").firstOrNull()
        if (header != null) {
            countText = header.obj("countText")?.text() ?: header.str("countText", "simpleText")
            val subItems = header.findAll("sortFilterSubMenuItemRenderer")
            subItems.forEach { item ->
                val title = item.str("title") ?: item.obj("title")?.text() ?: ""
                val isSelected = item.str("selected") == "true" || item.str("isSelected") == "true"
                val sortToken = item.findAll("continuationCommand").firstOrNull()?.str("token")
                if (title.isNotBlank() && sortToken != null) {
                    sortOptions.add(CommentsSortOption(title, sortToken, isSelected))
                }
            }
        }

        // 2. commentEntityPayload 엔티티 맵 구축 (최신 YouTube WEB 응답 형식)
        val entityMap = mutableMapOf<String, JsonObject>()
        res.obj("frameworkUpdates", "entityBatchUpdate")?.arr("mutations")?.forEach { mut ->
            (mut as? JsonObject)?.obj("payload", "commentEntityPayload")?.let { payload ->
                val cid = payload.str("properties", "commentId")
                if (!cid.isNullOrBlank()) {
                    entityMap[cid] = payload
                }
            }
        }

        val toolbarStates = extractToolbarStates(res)
        val toolbarActions = extractToolbarActionTokens(res)

        // 3. 최상위 continuationItems 에서 댓글 스레드와 다음 페이지 continuation 토큰 분리 추출
        //    (대댓글 내부의 continuationItemRenderer와 혼동하지 않도록 최상위 항목만 검사)
        val topItems = extractContinuationItems(res, preferredTargetPrefix = "comments-section")
        val threadRenderers = if (topItems.isNotEmpty()) {
            topItems.mapNotNull { it.obj("commentThreadRenderer") }
                .ifEmpty { res.findAll("commentThreadRenderer") }
        } else {
            res.findAll("commentThreadRenderer")
        }

        val nextToken = if (topItems.isNotEmpty()) {
            topItems.mapNotNull { it.obj("continuationItemRenderer") }
                .mapNotNull { extractContinuationToken(it) }
                .lastOrNull()
        } else {
            null
        }

        val comments = mutableListOf<YouTubeComment>()
        val seenIds = HashSet<String>()

        for (thread in threadRenderers) {
            val cvm = thread.obj("commentViewModel", "commentViewModel")
            val cr = thread.obj("comment", "commentRenderer")
            val commentId = cvm?.str("commentId")
                ?: cr?.str("commentId")
                ?: continue
            if (commentId.isBlank() || !seenIds.add(commentId)) continue

            val entity = entityMap[commentId]

            val author = entity?.str("author", "displayName")
                ?: entity?.str("properties", "authorButtonA11y")
                ?: cr?.obj("authorText")?.text()
                ?: cr?.str("authorText", "simpleText")
                ?: trBi("익명", "Anonymous")

            val avatar = entity?.str("author", "avatarThumbnailUrl")
                ?: cr?.bestThumbnail()
                ?: cr?.arr("authorThumbnail", "thumbnails")?.lastOrNull()?.str("url")

            val text = entity?.str("properties", "content", "content")
                ?: cr?.obj("contentText")?.text()
                ?: ""

            val publishedTime = entity?.str("properties", "publishedTime")
                ?: cr?.obj("publishedTimeText")?.text()
                ?: cr?.str("publishedTimeText", "simpleText")
                ?: ""

            val toolbarStateKey = entity?.str("properties", "toolbarStateKey") ?: cvm?.str("toolbarStateKey")
            val toolbarSurfaceKey = cvm?.str("toolbarSurfaceKey") ?: entity?.str("properties", "toolbarSurfaceKey")
            val toolbarState = toolbarStateKey?.let { toolbarStates[it] }
            val surfaceActionTokens = toolbarSurfaceKey?.let { toolbarActions[it] }

            val legacyLikeToggle = cr?.obj("actionButtons", "commentActionButtonsRenderer", "likeButton", "toggleButtonRenderer")
            val isLiked = toolbarState?.isLiked == true
                || cr?.str("isLiked") == "true"
                || legacyLikeToggle?.str("isToggled") == "true"

            val likeCountNotLiked = entity?.str("toolbar", "likeCountNotliked")
            val likeCountLiked = entity?.str("toolbar", "likeCountLiked")
            val legacyVoteCount = cr?.obj("voteCount")?.text() ?: cr?.str("voteCount", "simpleText")
            val likes = if (isLiked) {
                normalizeLikeCountText(likeCountLiked) ?: normalizeLikeCountText(likeCountNotLiked) ?: normalizeLikeCountText(legacyVoteCount)
            } else {
                normalizeLikeCountText(likeCountNotLiked) ?: normalizeLikeCountText(legacyVoteCount)
            }

            val likeAction = surfaceActionTokens?.likeAction
                ?: legacyLikeToggle?.obj("defaultServiceEndpoint")?.findFirst("performCommentActionEndpoint")?.str("action")
            val unlikeAction = surfaceActionTokens?.unlikeAction
                ?: legacyLikeToggle?.obj("toggledServiceEndpoint")?.findFirst("performCommentActionEndpoint")?.str("action")

            val isCreator = entity?.str("author", "isCreator") == "true"
                || cr?.str("authorIsChannelOwner") == "true"
            val isArtist = entity?.str("author", "isArtist") == "true"
            val isHearted = (toolbarState?.isHearted == true)
                || cr?.obj("actionButtons", "commentActionButtonsRenderer", "creatorHeart", "creatorHeartRenderer")?.str("isHearted") == "true"
            val isPinned = cvm?.get("pinnedText") != null
                || entity?.obj("properties")?.get("pinnedText") != null
                || cr?.obj("pinnedCommentBadge") != null

            // 대댓글 정보 추출
            val repliesObj = thread.obj("replies", "commentRepliesRenderer")
            val replyCount = entity?.str("toolbar", "replyCount")
                ?: repliesObj?.obj("viewReplies", "buttonRenderer", "text")?.text()
            val replyToken = repliesObj?.findAll("continuationCommand")?.firstOrNull()?.str("token")

            comments.add(
                YouTubeComment(
                    id = commentId,
                    authorName = author,
                    authorAvatarUrl = avatar,
                    text = text,
                    publishedTime = publishedTime,
                    likeCount = likes,
                    replyCountText = replyCount?.takeIf { it.isNotBlank() && it != "0" && it != "답글 0개" },
                    isCreator = isCreator,
                    isArtist = isArtist,
                    isHearted = isHearted,
                    isPinned = isPinned,
                    replyToken = replyToken,
                    likeCountNotLiked = likeCountNotLiked,
                    likeCountLiked = likeCountLiked,
                    isLiked = isLiked,
                    likeAction = likeAction,
                    unlikeAction = unlikeAction,
                )
            )
        }

        return CommentsPage(
            totalCountText = countText,
            sortOptions = sortOptions,
            comments = comments,
            nextContinuationToken = nextToken
        )
    }

    internal fun parseReplies(res: JsonObject): Pair<List<YouTubeComment>, String?> {
        val entityMap = mutableMapOf<String, JsonObject>()
        res.obj("frameworkUpdates", "entityBatchUpdate")?.arr("mutations")?.forEach { mut ->
            (mut as? JsonObject)?.obj("payload", "commentEntityPayload")?.let { payload ->
                val cid = payload.str("properties", "commentId")
                if (!cid.isNullOrBlank()) {
                    entityMap[cid] = payload
                }
            }
        }

        val toolbarStates = extractToolbarStates(res)
        val toolbarActions = extractToolbarActionTokens(res)
        val topItems = extractContinuationItems(res, preferredTargetPrefix = "comment-replies-item")
        val viewModelsById = mutableMapOf<String, JsonObject>()
        topItems.forEach { item ->
            val vm = item.obj("commentViewModel") ?: return@forEach
            val cid = vm.str("commentId")?.takeIf { it.isNotBlank() } ?: return@forEach
            viewModelsById[cid] = vm
        }
        val replies = mutableListOf<YouTubeComment>()
        val seenIds = HashSet<String>()

        fun entityToComment(cid: String, entity: JsonObject, cvm: JsonObject? = null): YouTubeComment {
            val author = entity.str("author", "displayName")
                ?: entity.str("properties", "authorButtonA11y")
                ?: trBi("익명", "Anonymous")
            val avatar = entity.str("author", "avatarThumbnailUrl")
            val text = entity.str("properties", "content", "content") ?: ""
            val publishedTime = entity.str("properties", "publishedTime") ?: ""
            val toolbarStateKey = entity.str("properties", "toolbarStateKey") ?: cvm?.str("toolbarStateKey")
            val toolbarSurfaceKey = cvm?.str("toolbarSurfaceKey") ?: entity.str("properties", "toolbarSurfaceKey")
            val toolbarState = toolbarStateKey?.let { toolbarStates[it] }
            val surfaceActions = toolbarSurfaceKey?.let { toolbarActions[it] }
            val isLiked = toolbarState?.isLiked == true
            val likeCountNotLiked = entity.str("toolbar", "likeCountNotliked")
            val likeCountLiked = entity.str("toolbar", "likeCountLiked")
            val likes = if (isLiked) {
                normalizeLikeCountText(likeCountLiked) ?: normalizeLikeCountText(likeCountNotLiked)
            } else {
                normalizeLikeCountText(likeCountNotLiked)
            }
            val isCreator = entity.str("author", "isCreator") == "true"
            val isArtist = entity.str("author", "isArtist") == "true"
            val isHearted = toolbarState?.isHearted == true
            return YouTubeComment(
                id = cid,
                authorName = author,
                authorAvatarUrl = avatar,
                text = text,
                publishedTime = publishedTime,
                likeCount = likes,
                replyCountText = null,
                isCreator = isCreator,
                isArtist = isArtist,
                isHearted = isHearted,
                likeCountNotLiked = likeCountNotLiked,
                likeCountLiked = likeCountLiked,
                isLiked = isLiked,
                likeAction = surfaceActions?.likeAction,
                unlikeAction = surfaceActions?.unlikeAction,
            )
        }

        // 1. continuationItems 순서 기반 commentViewModel + entityMap 파싱
        val itemViewIds = topItems.mapNotNull { item ->
            item.obj("commentViewModel")?.str("commentId")?.takeIf { it.isNotBlank() }
        }
        if (itemViewIds.isNotEmpty() && entityMap.isNotEmpty()) {
            for (cid in itemViewIds) {
                val entity = entityMap[cid] ?: continue
                if (seenIds.add(cid)) {
                    replies.add(entityToComment(cid, entity, viewModelsById[cid]))
                }
            }
        } else if (entityMap.isNotEmpty()) {
            entityMap.forEach { (cid, entity) ->
                if (seenIds.add(cid)) {
                    replies.add(entityToComment(cid, entity, viewModelsById[cid]))
                }
            }
        } else {
            // 2. 레거시 commentRenderer 기반 파싱
            val commentRenderers = res.findAll("commentRenderer")
            for (cr in commentRenderers) {
                val cid = cr.str("commentId") ?: continue
                if (cid.isBlank() || !seenIds.add(cid)) continue
                val author = cr.obj("authorText")?.text() ?: cr.str("authorText", "simpleText") ?: trBi("익명", "Anonymous")
                val avatar = cr.bestThumbnail()
                val text = cr.obj("contentText")?.text().orEmpty()
                val publishedTime = cr.obj("publishedTimeText")?.text() ?: ""
                val legacyLikeToggle = cr.obj("actionButtons", "commentActionButtonsRenderer", "likeButton", "toggleButtonRenderer")
                val isLiked = cr.str("isLiked") == "true" || legacyLikeToggle?.str("isToggled") == "true"
                val likes = normalizeLikeCountText(cr.obj("voteCount")?.text())
                val isCreator = cr.str("authorIsChannelOwner") == "true"
                val likeAction = legacyLikeToggle?.obj("defaultServiceEndpoint")?.findFirst("performCommentActionEndpoint")?.str("action")
                val unlikeAction = legacyLikeToggle?.obj("toggledServiceEndpoint")?.findFirst("performCommentActionEndpoint")?.str("action")

                replies.add(
                    YouTubeComment(
                        id = cid,
                        authorName = author,
                        authorAvatarUrl = avatar,
                        text = text,
                        publishedTime = publishedTime,
                        likeCount = likes,
                        replyCountText = null,
                        isCreator = isCreator,
                        isLiked = isLiked,
                        likeAction = likeAction,
                        unlikeAction = unlikeAction,
                    )
                )
            }
        }

        val nextReplyToken = if (topItems.isNotEmpty()) {
            topItems.mapNotNull { it.obj("continuationItemRenderer") }
                .mapNotNull { extractContinuationToken(it) }
                .lastOrNull()
        } else {
            res.findAll("continuationItemRenderer").lastOrNull()
                ?.let { extractContinuationToken(it) }
        }

        return replies to nextReplyToken
    }
}
