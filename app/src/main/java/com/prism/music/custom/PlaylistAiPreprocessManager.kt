package com.prism.music.custom

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.AppContainer
import com.prism.music.data.SongVersions
import com.prism.music.data.model.Song
import com.prism.music.trBi
import com.prism.music.ui.player.defaultTranslateTarget
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 플레이리스트 전체 곡의 AI/메타데이터 사전 처리(좋아요 수·재생수·구간 인기도 히트맵·곡명 번역·
 * 가사 다운로드 및 싱크 정렬·가사 번역·42종 분위기 이펙트 AI 분류·AI 종합 노래 해석)를
 * 순차적으로 실행하고 모두 영구 디스크 캐시에 저장하는 관리자.
 *
 * - 이미 저장된 항목은 건너뛰어 불필요한 네트워크/AI 토큰 소모를 방지합니다.
 * - 진행 중 시트를 닫아도 백그라운드에서 계속 실행되며 완료 시 토스트로 안내합니다.
 */
object PlaylistAiPreprocessManager {

    private const val TAG = "PlaylistAiPreprocess"

    data class Options(
        val fetchStats: Boolean = true,
        val translateTitle: Boolean = true,
        val fetchAndTranslateLyrics: Boolean = true,
        val classifyMoodEffect: Boolean = true,
        val analyzeSongMeaning: Boolean = false,
    ) {
        fun anySelected(): Boolean =
            fetchStats || translateTitle || fetchAndTranslateLyrics || classifyMoodEffect || analyzeSongMeaning
    }

    data class State(
        val running: Boolean = false,
        val finished: Boolean = false,
        val cancelled: Boolean = false,
        val playlistTitle: String = "",
        val total: Int = 0,
        val processed: Int = 0,
        val updatedCount: Int = 0,
        val skippedCount: Int = 0,
        val failedCount: Int = 0,
        val currentSongTitle: String = "",
        val currentStep: String = "",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    private val jobLock = Any()
    private var activeJob: Job? = null

    private fun toast(context: Context, message: String) {
        val appCtx = context.applicationContext
        mainHandler.post { com.prism.music.ui.components.NoctToast.show(appCtx, message) }
    }

    fun isRunning(): Boolean = _state.value.running

    /** HTTP 429 / AI 공급자 레이트 리밋·할당량 일시 초과 오류 여부 판별 (테스트 가능 순수 함수) */
    fun isRateLimitError(error: Throwable?): Boolean {
        var cur = error
        var depth = 0
        while (cur != null && depth < 5) {
            val msg = cur.message?.lowercase().orEmpty()
            if (
                msg.contains("429") ||
                msg.contains("rate limit") ||
                msg.contains("rate_limit") ||
                msg.contains("too many requests") ||
                msg.contains("resource_exhausted") ||
                msg.contains("quota exceeded")
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    /** 429 레이트 리밋 재시도 지수 백오프 시간(ms): 2초 → 4초 → 8초 → 16초 (최대 32초) */
    fun rateLimitBackoffMs(attempt: Int): Long {
        val clamped = attempt.coerceIn(0, 4)
        return 2000L shl clamped
    }

    /** 선택한 옵션과 곡 수 기준 최대 예상 AI API 요청 횟수 산출 */
    fun estimatePreprocessApiCalls(songCount: Int, options: Options, aiEnabled: Boolean): Int {
        if (songCount <= 0) return 0
        val titleCalls = if (options.translateTitle) (songCount + CustomTitleTranslator.LIST_BATCH_MAX_SIZE - 1) / CustomTitleTranslator.LIST_BATCH_MAX_SIZE else 0
        val lyricsCalls = if (options.fetchAndTranslateLyrics && aiEnabled) songCount else 0
        val moodCalls = if (options.classifyMoodEffect && aiEnabled) songCount else 0
        val analysisCalls = if (options.analyzeSongMeaning && aiEnabled) songCount else 0
        return titleCalls + lyricsCalls + moodCalls + analysisCalls
    }

    /** HTTP 429 등 레이트 리밋 오류 시 지수 백오프로 최대 [maxRetries]회 자동 재시도 */
    internal suspend fun <T> runWithRateLimitRetry(
        maxRetries: Int = 3,
        onRateLimitWait: (attempt: Int, delayMs: Long) -> Unit = { _, _ -> },
        block: suspend () -> T,
    ): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (attempt >= maxRetries || !isRateLimitError(e)) throw e
                val waitMs = rateLimitBackoffMs(attempt)
                onRateLimitWait(attempt, waitMs)
                delay(waitMs)
                attempt++
            }
        }
    }

    fun cancel(context: Context) {
        val wasRunning = synchronized(jobLock) {
            val job = activeJob
            activeJob = null
            job?.cancel()
            val cur = _state.value
            if (cur.running) {
                _state.value = cur.copy(
                    running = false,
                    cancelled = true,
                    currentStep = trBi("사용자 요청으로 중단됨", "Stopped by user"),
                )
                true
            } else {
                false
            }
        }
        if (wasRunning) {
            toast(context, trBi("플레이리스트 사전 처리를 중단했습니다.", "Stopped playlist preprocessing."))
        }
    }

    fun start(
        context: Context,
        container: AppContainer,
        playlistTitle: String,
        songs: List<Song>,
        options: Options = Options(),
    ) {
        val appCtx = context.applicationContext
        if (!options.anySelected()) {
            toast(appCtx, trBi("사전 처리할 항목을 하나 이상 선택해 주세요.", "Select at least one item to preprocess."))
            return
        }
        val uniqueSongs = songs.distinctBy { it.id }
        if (uniqueSongs.isEmpty()) {
            toast(appCtx, trBi("처리할 곡이 없습니다.", "No tracks to process."))
            return
        }

        val alreadyRunningTitle: String? = synchronized(jobLock) {
            if (_state.value.running || activeJob?.isActive == true) {
                _state.value.playlistTitle.ifBlank { playlistTitle }
            } else {
                _state.value = State(
                    running = true,
                    finished = false,
                    cancelled = false,
                    playlistTitle = playlistTitle,
                    total = uniqueSongs.size,
                    processed = 0,
                    updatedCount = 0,
                    skippedCount = 0,
                    failedCount = 0,
                    currentSongTitle = uniqueSongs.first().title,
                    currentStep = trBi("준비 중...", "Preparing..."),
                )
                null
            }
        }
        if (alreadyRunningTitle != null) {
            toast(appCtx, trBi("이미 '%s' 사전 처리가 진행 중입니다.", "Preprocessing for '%s' is already running.", alreadyRunningTitle))
            return
        }

        // 곡명 번역 옵션이 켜진 경우 사용자가 사전 처리 결과를 바로 볼 수 있도록 표시 설정 활성화
        if (options.translateTitle && !CustomSettings.isTitleTranslationEnabled(appCtx)) {
            CustomSettings.setTitleTranslationEnabled(appCtx, true)
        }

        synchronized(jobLock) {
            val launched = scope.launch {
            val targetLang = container.settings.current.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
            val aiTranslationOn = CustomTranslationManager.isAiTranslationEnabled(appCtx)
            val aiConfig = AiTranslationConfigStore.getConfig(appCtx)
            val hasAiKey = AiTranslationConfigStore.hasAnyConfiguredAiKey(appCtx)

            var processed = 0
            var updatedCount = 0
            var skippedCount = 0
            var failedCount = 0

            try {
                // 0. 곡명 번역은 최대 20곡씩 일괄 배치 요청으로 선처리 (API 호출 횟수 최대 20배 절감)
                val batchTranslatedIds: Set<String> = if (options.translateTitle) {
                    val uncachedTitles = uniqueSongs.count {
                        !CustomTitleTranslator.isPlayerTranslated(appCtx, SongVersions.shownOf(it), targetLang)
                    }
                    if (uncachedTitles > 0) {
                        _state.update {
                            it.copy(
                                currentSongTitle = playlistTitle,
                                currentStep = trBi("곡명 %d곡 일괄 배치 번역 중...", "Batch translating %d track titles...", uncachedTitles),
                            )
                        }
                        runCatching {
                            runWithRateLimitRetry(
                                onRateLimitWait = { attempt, waitMs ->
                                    _state.update {
                                        it.copy(
                                            currentSongTitle = playlistTitle,
                                            currentStep = if (com.prism.music.isKoreanLocale()) {
                                                "API 한도 대기 중 (${waitMs / 1000}초 후 재시도 ${attempt + 1}/3)..."
                                            } else {
                                                "Rate limit wait (retrying ${attempt + 1}/3 in ${waitMs / 1000}s)..."
                                            },
                                        )
                                    }
                                },
                            ) {
                                CustomTitleTranslator.translateTitlesBatchForPreprocess(
                                    context = appCtx,
                                    http = container.http,
                                    translator = container.translator,
                                    songs = uniqueSongs,
                                    targetLang = targetLang,
                                )
                            }
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            Log.w(TAG, "Batch title preprocess failed, will fallback per song: $e")
                        }.getOrDefault(emptySet())
                    } else {
                        emptySet()
                    }
                } else {
                    emptySet()
                }

                for (song in uniqueSongs) {
                    if (!isActive) break
                    val shown = SongVersions.shownOf(song)
                    val videoId = container.versions.streamedOf(song.id) ?: song.id
                    var didWorkForSong = shown.id in batchTranslatedIds || song.id in batchTranslatedIds
                    var songError = false

                    val (stageWorked, stageFailed) = coroutineScope {
                        // 1. 좋아요 갯수 & 음원 재생수 조회는 가사/AI 파이프라인과 병렬로 실행
                        val statsDeferred = async(Dispatchers.IO) {
                            var worked = false
                            if (options.fetchStats && !song.isLocal && !song.isRss) {
                                val needLike = !CustomSongStats.hasLikeCached(appCtx, videoId)
                                val needPlays = !CustomSongStats.hasPlayCountCached(appCtx, videoId)
                                if (needLike || needPlays) {
                                    if (needLike) {
                                        runCatching { CustomSongStats.fetchLikeCount(container.innerTube, videoId, appCtx) }
                                            .onFailure { e -> if (e is CancellationException) throw e }
                                        worked = true
                                    }
                                    if (needPlays) {
                                        runCatching { CustomSongStats.fetchPlayCount(container.ytm, videoId, appCtx) }
                                            .onFailure { e -> if (e is CancellationException) throw e }
                                        worked = true
                                    }
                                }
                            }
                            worked
                        }

                        var localWorked = false
                        var localError = false

                        // 배치에서 누락된 곡명만 개별 폴백
                        if (options.translateTitle && !CustomTitleTranslator.isPlayerTranslated(appCtx, shown, targetLang)) {
                            _state.update {
                                it.copy(
                                    currentSongTitle = shown.title,
                                    currentStep = trBi("곡명 번역 보완 중...", "Translating remaining title..."),
                                )
                            }
                            runCatching {
                                runWithRateLimitRetry(
                                    onRateLimitWait = { attempt, waitMs ->
                                        _state.update {
                                            it.copy(
                                                currentSongTitle = shown.title,
                                                currentStep = trBi(
                                                    "API 한도 대기 중 (${waitMs / 1000}초 후 재시도 ${attempt + 1}/3)...",
                                                    "Rate limit wait (retrying ${attempt + 1}/3 in ${waitMs / 1000}s)..."
                                                ),
                                            )
                                        }
                                    },
                                ) {
                                    CustomTitleTranslator.translateTitle(
                                        context = appCtx,
                                        http = container.http,
                                        translator = container.translator,
                                        song = shown,
                                        targetLang = targetLang,
                                    )
                                }
                            }.onFailure { e ->
                                if (e is CancellationException) throw e
                                localError = true
                                Log.w(TAG, "Title translate failed for ${song.id}: $e")
                            }
                            localWorked = true
                        }

                        // 2. 가사 로드 + 단어 싱크 정렬
                        val needLyricsStage = !song.isEpisode &&
                            (options.fetchAndTranslateLyrics || options.classifyMoodEffect || options.analyzeSongMeaning)
                        val lyrics = if (needLyricsStage) {
                            val cachedLyrics = runCatching { container.lyrics.savedOnly(song) }.getOrNull()
                            cachedLyrics ?: run {
                                _state.update {
                                    it.copy(
                                        currentSongTitle = shown.title,
                                        currentStep = trBi("가사 다운로드 · 싱크 정렬 중...", "Fetching & syncing lyrics..."),
                                    )
                                }
                                localWorked = true
                                runCatching { container.lyrics.auto(song) }.onFailure { e ->
                                    if (e is CancellationException) throw e
                                    Log.w(TAG, "Lyrics fetch failed for ${song.id}: $e")
                                }.getOrNull()
                            }
                        } else {
                            null
                        }

                        if (lyrics != null && lyrics.lines.isNotEmpty()) {
                            val texts = lyrics.lines.map { l ->
                                if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
                            }
                            val needLyricsTranslate = options.fetchAndTranslateLyrics && run {
                                val hasLines = texts.any { it.isNotBlank() }
                                hasLines && !(aiTranslationOn && hasAiKey && AiLyricsTranslator.hasCached(appCtx, song.id, targetLang, aiConfig, lines = texts))
                            }
                            val hasActualLyrics = CustomMoodEffects.hasActualLyrics(lyrics.lines)
                            val existingMood = if (options.classifyMoodEffect && !song.isEpisode && hasActualLyrics) {
                                CustomMoodEffects.getCachedAiMatch(appCtx, song.id)
                            } else {
                                null
                            }
                            val needMoodAi = options.classifyMoodEffect && !song.isEpisode && hasActualLyrics && existingMood == null && hasAiKey

                            if (existingMood != null) {
                                CustomMoodEffects.recordResolvedMood(appCtx, song, existingMood)
                            } else if (options.classifyMoodEffect && !song.isEpisode && hasActualLyrics && !hasAiKey) {
                                val transTitle = CustomTitleTranslator.getBestCached(appCtx, shown, targetLang)
                                CustomMoodEffects.matchByKeywords(appCtx, song, lyrics.lines, transTitle)?.let { kw ->
                                    CustomMoodEffects.recordResolvedMood(appCtx, song, kw)
                                }
                            }

                            if (needLyricsTranslate || needMoodAi) {
                                _state.update {
                                    it.copy(
                                        currentSongTitle = shown.title,
                                        currentStep = when {
                                            needLyricsTranslate && needMoodAi -> trBi("AI 가사 번역 · 60종 분위기 병렬 분석 중...", "Translating lyrics & analyzing 60 mood effects...")
                                            needLyricsTranslate -> if (aiTranslationOn && hasAiKey) trBi("AI 가사 번역 중...", "Translating lyrics with AI...") else trBi("가사 번역 중...", "Translating lyrics...")
                                            else -> trBi("곡 분위기 이펙트(60종) AI 분석 중...", "Analyzing song mood effect (60 themes)...")
                                        },
                                    )
                                }
                            }

                            // 3 & 4. 가사 번역과 60종 분위기 AI 분류를 병렬 실행해 곡당 대기 시간 단축
                            val lyricsTranslateJob = if (needLyricsTranslate) {
                                async(Dispatchers.IO) {
                                    runCatching {
                                        runWithRateLimitRetry(
                                            onRateLimitWait = { attempt, waitMs ->
                                                _state.update {
                                                    it.copy(
                                                        currentSongTitle = shown.title,
                                                        currentStep = trBi(
                                                            "가사 번역 API 한도 대기 중 (${waitMs / 1000}초 후 재시도 ${attempt + 1}/3)...",
                                                            "Lyrics API rate limit wait (retrying ${attempt + 1}/3 in ${waitMs / 1000}s)..."
                                                        ),
                                                    )
                                                }
                                            },
                                        ) {
                                            CustomTranslationManager.translateSongLyrics(
                                                context = appCtx,
                                                http = container.http,
                                                translator = container.translator,
                                                song = song,
                                                lines = texts,
                                                targetLang = targetLang,
                                            )
                                        }
                                        true
                                    }.onFailure { e ->
                                        if (e is CancellationException) throw e
                                        Log.w(TAG, "Lyrics translate failed for ${song.id}: $e")
                                    }.getOrDefault(false)
                                }
                            } else null

                            val moodJob = if (needMoodAi) {
                                async(Dispatchers.IO) {
                                    runCatching {
                                        val moodRes = runWithRateLimitRetry(
                                            onRateLimitWait = { attempt, waitMs ->
                                                _state.update {
                                                    it.copy(
                                                        currentSongTitle = shown.title,
                                                        currentStep = trBi(
                                                            "분위기 분석 API 한도 대기 중 (${waitMs / 1000}초 후 재시도 ${attempt + 1}/3)...",
                                                            "Mood analysis API rate limit wait (retrying ${attempt + 1}/3 in ${waitMs / 1000}s)..."
                                                        ),
                                                    )
                                                }
                                            },
                                        ) {
                                            CustomMoodEffects.classifyWithAiOrThrow(
                                                appCtx, container.http, song, lyrics.lines
                                            )
                                        }
                                        if (moodRes != null && container.player.currentSong.value?.id == song.id) {
                                            CustomMoodEffects.updateActiveMood(moodRes)
                                        }
                                        moodRes != null
                                    }.onFailure { e ->
                                        if (e is CancellationException) throw e
                                        Log.w(TAG, "Mood classify failed for ${song.id}: $e")
                                    }.getOrDefault(false)
                                }
                            } else null

                            if (lyricsTranslateJob != null) {
                                localWorked = true
                                if (!lyricsTranslateJob.await()) localError = true
                            }
                            if (moodJob != null) {
                                localWorked = true
                                if (!moodJob.await()) localError = true
                            }

                            // 5. AI 노래·가사 종합 해석 v2 사전 생성 (선택 항목)
                            if (options.analyzeSongMeaning && !song.isEpisode && hasAiKey &&
                                hasActualLyrics && AiSongAnalyzer.getCached(appCtx, song.id, lyrics.lines) == null
                            ) {
                                _state.update {
                                    it.copy(
                                        currentSongTitle = shown.title,
                                        currentStep = trBi("AI 노래·가사 종합 해석 생성 중...", "Generating AI song & lyrics analysis..."),
                                    )
                                }
                                runCatching {
                                    runWithRateLimitRetry(
                                        onRateLimitWait = { attempt, waitMs ->
                                            _state.update {
                                                it.copy(
                                                    currentSongTitle = shown.title,
                                                    currentStep = trBi(
                                                        "곡 해석 API 한도 대기 중 (${waitMs / 1000}초 후 재시도 ${attempt + 1}/3)...",
                                                        "Song analysis API rate limit wait (retrying ${attempt + 1}/3 in ${waitMs / 1000}s)..."
                                                    ),
                                                )
                                            }
                                        },
                                    ) {
                                        AiSongAnalyzer.analyze(appCtx, container.http, song, lyrics.lines).getOrThrow()
                                    }
                                }.onFailure { e ->
                                    if (e is CancellationException) throw e
                                    localError = true
                                    Log.w(TAG, "Song analysis failed for ${song.id}: $e")
                                }
                                localWorked = true
                            }
                        }

                        val statsWorked = statsDeferred.await()
                        (localWorked || statsWorked) to localError
                    }

                    if (stageWorked) didWorkForSong = true
                    if (stageFailed) songError = true

                    processed++
                    when {
                        songError -> failedCount++
                        didWorkForSong -> updatedCount++
                        else -> skippedCount++
                    }
                    _state.update {
                        it.copy(
                            processed = processed,
                            updatedCount = updatedCount,
                            skippedCount = skippedCount,
                            failedCount = failedCount,
                        )
                    }

                    if (didWorkForSong && isActive) {
                        delay(120L)
                    }
                }

                if (isActive) {
                    _state.update {
                        it.copy(
                            running = false,
                            finished = true,
                            currentStep = trBi("모든 선택 항목의 사전 처리 및 저장이 완료되었습니다.", "All selected items have been preprocessed and cached."),
                        )
                    }
                    toast(
                        appCtx,
                        trBi(
                            "'$playlistTitle' 사전 처리 완료 (처리 ${updatedCount}곡 · 캐시 ${skippedCount}곡)",
                            "'$playlistTitle' preprocessing done ($updatedCount processed · $skippedCount cached)"
                        )
                    )
                }
            } catch (_: CancellationException) {
                _state.update { it.copy(running = false, cancelled = true) }
            } finally {
                runCatching { CustomSongStats.flushToDisk(appCtx) }
                runCatching { CustomTitleTranslator.flushToDisk(appCtx) }
                runCatching { CustomMoodEffects.flushToDisk(appCtx) }
                synchronized(jobLock) {
                    if (activeJob === coroutineContext[Job]) {
                        activeJob = null
                    }
                    if (_state.value.running) {
                        _state.update { it.copy(running = false) }
                    }
                }
            }
            }
            activeJob = launched
        }
    }
}

/**
 * 플레이리스트 전체 곡 AI 사전 처리 설정 및 진행 현황 바텀시트.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistPreprocessSheet(
    playlistTitle: String,
    songs: List<Song>,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = LocalContainer.current
    val st by PlaylistAiPreprocessManager.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val aiConfigured = remember { AiTranslationConfigStore.hasAnyConfiguredAiKey(context) }

    var showConfig by remember(playlistTitle, st.running, st.finished, st.playlistTitle) {
        mutableStateOf(!st.running && (!st.finished || st.playlistTitle != playlistTitle))
    }
    var options by remember { mutableStateOf(PlaylistAiPreprocessManager.Options()) }
    val fraction = if (st.total > 0) (st.processed.toFloat() / st.total.toFloat()).coerceIn(0f, 1f) else 0f

    com.prism.music.ui.components.NoctBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        pauseBackgroundEffects = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = trBi("플레이리스트 전체 AI 사전 처리", "Playlist AI Preprocessing"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            if (showConfig && !st.running) {
                val distinctCount = songs.distinctBy { it.id }.size
                Text(
                    text = trBi(
                        "$playlistTitle (${distinctCount}곡) · 재생 전에 미리 캐시에 저장할 항목을 선택하세요.",
                        "$playlistTitle ($distinctCount tracks) · Select items to cache ahead of playback."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                PreprocessOptionCheckRow(
                    title = trBi("좋아요 수 · 음원 재생수", "Likes & Play Counts"),
                    subtitle = trBi("곡 정보 및 인기 지표를 미리 저장합니다.", "Pre-fetch track stats and popularity metrics."),
                    checked = options.fetchStats,
                ) { options = options.copy(fetchStats = it) }

                PreprocessOptionCheckRow(
                    title = trBi("곡명 자동 번역", "Auto Title Translation"),
                    subtitle = trBi("노래 제목 번역을 미리 생성·저장합니다.", "Pre-generate and cache translated track titles."),
                    checked = options.translateTitle,
                ) { options = options.copy(translateTitle = it) }

                PreprocessOptionCheckRow(
                    title = trBi("가사 다운로드 · 싱크 정렬 · 가사 번역", "Lyrics Fetch · Sync · Translation"),
                    subtitle = trBi("싱크 가사와 번역을 미리 저장합니다 (이미 캐시된 곡은 건너뜀).", "Pre-fetch synced lyrics and translations (skips cached tracks)."),
                    checked = options.fetchAndTranslateLyrics,
                ) { options = options.copy(fetchAndTranslateLyrics = it) }

                PreprocessOptionCheckRow(
                    title = trBi("60종 곡 분위기 자동 이펙트 (AI 분석)", "60 Auto Song Mood Effects (AI)"),
                    subtitle = if (aiConfigured) {
                        trBi(
                            "가사를 분석해 60종 전용 배경·아일랜드 이펙트(v4 캐시)를 미리 매칭합니다.",
                            "Analyzes lyrics to pre-match 60 custom background & island effects (v4 cache)."
                        )
                    } else {
                        trBi("AI API 키가 설정되지 않아 설정 후 사용 가능합니다.", "Requires an AI API key in Settings.")
                    },
                    checked = options.classifyMoodEffect && aiConfigured,
                    enabled = aiConfigured,
                ) { options = options.copy(classifyMoodEffect = it) }

                PreprocessOptionCheckRow(
                    title = trBi("AI 노래 · 가사 종합 해석 (심층 분석)", "AI Deep Song & Lyrics Analysis"),
                    subtitle = if (aiConfigured) {
                        trBi(
                            "곡별 화자·감정선·표현 노트를 생성합니다 (AI 토큰 사용량이 높음).",
                            "Generates narrative, emotional arc, and expression notes per track (higher AI token usage)."
                        )
                    } else {
                        trBi("AI API 키가 설정되지 않아 설정 후 사용 가능합니다.", "Requires an AI API key in Settings.")
                    },
                    checked = options.analyzeSongMeaning && aiConfigured,
                    enabled = aiConfigured,
                ) { options = options.copy(analyzeSongMeaning = it) }

                val uniqueSongCount = remember(songs) { songs.distinctBy { it.id }.size }
                val effectiveOptions = options.copy(
                    classifyMoodEffect = options.classifyMoodEffect && aiConfigured,
                    analyzeSongMeaning = options.analyzeSongMeaning && aiConfigured,
                )
                val estimatedAiCalls = PlaylistAiPreprocessManager.estimatePreprocessApiCalls(
                    songCount = uniqueSongCount,
                    options = effectiveOptions,
                    aiEnabled = aiConfigured,
                )
                var confirmLargeBatch by remember { mutableStateOf(false) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.20f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = if (estimatedAiCalls > 0) {
                            trBi(
                                "대상 ${uniqueSongCount}곡 · 예상 AI 요청 최대 약 ${estimatedAiCalls}회",
                                "$uniqueSongCount tracks · up to ~$estimatedAiCalls AI requests"
                            )
                        } else {
                            trBi(
                                "대상 ${uniqueSongCount}곡 · AI API 요청 없이 메타데이터·가사 캐시만 준비",
                                "$uniqueSongCount tracks · metadata & lyrics cache only (no AI calls)"
                            )
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = trBi(
                            "이미 저장된 곡은 자동 건너뛰며, 한도 초과(429) 시 지수 백오프로 자동 재시도합니다.",
                            "Already cached tracks are skipped automatically, and 429 rate limits retry with exponential backoff."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(trBi("닫기", "Close"))
                    }
                    Button(
                        onClick = {
                            if (estimatedAiCalls >= 15) {
                                confirmLargeBatch = true
                            } else {
                                PlaylistAiPreprocessManager.start(context, c, playlistTitle, songs, effectiveOptions)
                                showConfig = false
                            }
                        },
                        enabled = options.anySelected(),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(trBi("사전 처리 시작", "Start"))
                    }
                }

                if (confirmLargeBatch) {
                    com.prism.music.ui.components.NoctAlertDialog(
                        onDismissRequest = { confirmLargeBatch = false },
                        title = { Text(trBi("대량 AI 사전 처리 확인", "Confirm Large AI Batch")) },
                        text = {
                            Text(
                                trBi(
                                    "'$playlistTitle'의 ${uniqueSongCount}곡에 대해 최대 약 ${estimatedAiCalls}회의 AI 요청이 발생할 수 있습니다.\n\n이미 캐시된 곡은 자동으로 건너뛰며, 진행 중 언제든 중단할 수 있습니다. 시작할까요?",
                                    "Preprocessing $uniqueSongCount tracks in '$playlistTitle' may make up to ~$estimatedAiCalls AI requests.\n\nAlready cached tracks are skipped automatically, and you can stop anytime. Start?"
                                )
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    confirmLargeBatch = false
                                    PlaylistAiPreprocessManager.start(context, c, playlistTitle, songs, effectiveOptions)
                                    showConfig = false
                                },
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Text(trBi("시작", "Start"))
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { confirmLargeBatch = false },
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Text(trBi("취소", "Cancel"))
                            }
                        },
                    )
                }
            } else {
                Text(
                    text = trBi(
                        "${st.playlistTitle} · 선택한 항목을 순차 저장합니다 (기존 캐시 자동 건너뜀).",
                        "${st.playlistTitle} · Caching selected items sequentially (cached tracks skipped)."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = trBi("${st.processed} / ${st.total}곡", "${st.processed} / ${st.total} tracks"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${(fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    com.prism.music.ui.theme.obsidian.NoctLinearProgressBar(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(3.5.dp),
                    )
                }

                if (st.currentSongTitle.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = st.currentSongTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = st.currentStep,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Text(
                    text = trBi(
                        "신규 처리 ${st.updatedCount}곡 · 이미 저장됨 ${st.skippedCount}곡",
                        "Processed ${st.updatedCount} · Cached ${st.skippedCount}"
                    ) + if (st.failedCount > 0) trBi(" · 일부 실패 ${st.failedCount}곡", " · Failed ${st.failedCount}") else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (st.running) {
                        OutlinedButton(
                            onClick = { PlaylistAiPreprocessManager.cancel(context) },
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(trBi("중단", "Stop"))
                        }
                        Button(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(trBi("백그라운드 실행", "Run in Background"))
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showConfig = true },
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(trBi("다시 설정", "Configure Again"))
                        }
                        Button(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(trBi("닫기", "Close"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreprocessOptionCheckRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = if (enabled) onCheckedChange else null,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 0.9f else 0.55f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
