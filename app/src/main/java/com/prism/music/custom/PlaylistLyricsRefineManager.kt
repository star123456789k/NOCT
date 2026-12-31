package com.prism.music.custom

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 플레이리스트 전체 곡의 AI 가사 번역을 음악적 리듬·운율과 문학적 감성을 고려해
 * 순차적으로 고도화(개선)하고 영구 디스크 캐시에 저장하는 백그라운드 관리자.
 */
object PlaylistLyricsRefineManager {

    private const val TAG = "PlaylistLyricsRefine"

    data class State(
        val running: Boolean = false,
        val finished: Boolean = false,
        val cancelled: Boolean = false,
        val playlistTitle: String = "",
        val total: Int = 0,
        val processed: Int = 0,
        val refinedCount: Int = 0,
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

    fun cancel(context: Context) {
        val jobToCancel: Job?
        val wasRunning: Boolean
        synchronized(jobLock) {
            jobToCancel = activeJob
            activeJob = null
            wasRunning = _state.value.running
            if (wasRunning) {
                _state.update {
                    it.copy(
                        running = false,
                        cancelled = true,
                        currentStep = trBi("사용자 요청으로 중단됨", "Stopped by user"),
                    )
                }
            }
        }
        jobToCancel?.cancel()
        if (wasRunning) {
            toast(context, trBi("전체 가사 번역 개선을 중단했습니다.", "Stopped playlist lyrics refinement."))
        }
    }

    fun start(
        context: Context,
        container: AppContainer,
        playlistTitle: String,
        songs: List<Song>,
        forceAll: Boolean = false,
    ): Boolean {
        val appCtx = context.applicationContext
        val config = AiTranslationConfigStore.getConfig(appCtx)
        if (!AiTranslationConfigStore.hasAnyConfiguredAiKey(appCtx)) {
            toast(
                appCtx,
                trBi(
                    "AI API 키를 먼저 설정해 주세요 (설정 → 가사 → AI 번역 설정)",
                    "Set up an AI API key first (Settings → Lyrics → AI Translation)"
                )
            )
            return false
        }

        val uniqueSongs = songs.filterNot { it.isEpisode }.distinctBy { it.id }
        if (uniqueSongs.isEmpty()) {
            toast(appCtx, trBi("가사를 개선할 곡이 없습니다.", "No tracks available to refine."))
            return false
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
                    refinedCount = 0,
                    skippedCount = 0,
                    failedCount = 0,
                    currentSongTitle = uniqueSongs.first().title,
                    currentStep = trBi("준비 중...", "Preparing..."),
                )
                null
            }
        }
        if (alreadyRunningTitle != null) {
            toast(appCtx, trBi("이미 '%s' 번역 개선이 진행 중입니다.", "Refining '%s' is already in progress.", alreadyRunningTitle))
            return true
        }

        // AI 번역 엔진 및 가사 번역 표시가 꺼져 있다면 결과를 바로 볼 수 있게 활성화
        if (AiTranslationConfigStore.getEngine(appCtx) != TranslationEngine.AI) {
            AiTranslationConfigStore.setEngine(appCtx, TranslationEngine.AI)
        }
        if (!container.settings.current.lyrics.translate) {
            container.settings.setLyricsTranslate(true)
        }

        synchronized(jobLock) {
            activeJob = scope.launch {
                val targetLang = container.settings.current.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
                var processed = 0
                var refinedCount = 0
                var skippedCount = 0
                var failedCount = 0

            try {
                for (song in uniqueSongs) {
                    if (!isActive) break
                    val shown = SongVersions.shownOf(song)

                    if (!forceAll && AiLyricsTranslator.isRefinedCached(appCtx, song.id, targetLang, config)) {
                        skippedCount++
                        processed++
                        _state.update {
                            it.copy(
                                processed = processed,
                                skippedCount = skippedCount,
                                currentSongTitle = shown.title,
                                currentStep = trBi("이미 개선 완료됨 (건너뜀)", "Already refined (skipped)"),
                            )
                        }
                        continue
                    }

                    _state.update {
                        it.copy(
                            currentSongTitle = shown.title,
                            currentStep = trBi("가사 불러오는 중...", "Loading lyrics..."),
                        )
                    }
                    val lyrics = runCatching {
                        container.lyrics.savedOnly(song) ?: container.lyrics.auto(song)
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                    }.getOrNull()

                    if (!isActive) break

                    val texts = lyrics?.lines?.map { l ->
                        if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
                    }.orEmpty()

                    if (texts.all { it.isBlank() }) {
                        skippedCount++
                        processed++
                        _state.update {
                            it.copy(
                                processed = processed,
                                skippedCount = skippedCount,
                                currentSongTitle = shown.title,
                                currentStep = trBi("가사 없음 (건너뜀)", "No lyrics (skipped)"),
                            )
                        }
                        continue
                    }

                    _state.update {
                        it.copy(
                            currentSongTitle = shown.title,
                            currentStep = trBi("음악적·문학적 감성으로 번역 개선 중...", "Refining with musical & poetic nuance..."),
                        )
                    }

                    val ok = runCatching {
                        PlaylistAiPreprocessManager.runWithRateLimitRetry(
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
                            AiLyricsTranslator.refineLyrics(
                                context = appCtx,
                                http = container.http,
                                songId = song.id,
                                songTitle = shown.title,
                                artistName = shown.artistText,
                                lines = texts,
                                targetLang = targetLang,
                                config = config,
                            )
                        }
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        Log.w(TAG, "Refine failed for ${song.id}: $e")
                    }.isSuccess

                    if (ok) {
                        refinedCount++
                        CustomTranslationManager.setTranslationSource(song.id, LyricsTranslationSource.AI_REFINED)
                        if (container.player.currentSong.value?.id == song.id) {
                            CustomTranslationManager.notifyLyricsUpdated()
                        }
                    } else {
                        failedCount++
                    }

                    processed++
                    _state.update {
                        it.copy(
                            processed = processed,
                            refinedCount = refinedCount,
                            skippedCount = skippedCount,
                            failedCount = failedCount,
                        )
                    }

                    if (isActive && processed < uniqueSongs.size) {
                        delay(450L)
                    }
                }

                if (isActive) {
                    CustomTranslationManager.notifyLyricsUpdated()
                    _state.update {
                        it.copy(
                            running = false,
                            finished = true,
                            currentStep = trBi(
                                "완료되었습니다 (개선 ${refinedCount}곡 · 건너뜀 ${skippedCount}곡 · 실패 ${failedCount}곡)",
                                "Completed ($refinedCount refined · $skippedCount skipped · $failedCount failed)"
                            ),
                        )
                    }
                    toast(
                        appCtx,
                        trBi(
                            "'$playlistTitle' 가사 번역 개선 완료! (개선 ${refinedCount}곡)",
                            "'$playlistTitle' lyrics refinement complete! ($refinedCount refined)"
                        )
                    )
                }
            } catch (_: CancellationException) {
                // 사용자 중단
            } catch (e: Exception) {
                Log.w(TAG, "Batch refine error: $e")
                _state.update {
                    it.copy(
                        running = false,
                        finished = true,
                        currentStep = trBi(
                            "오류로 중단됨: ${e.message?.take(60) ?: "알 수 없는 오류"}",
                            "Stopped with error: ${e.message?.take(60) ?: "Unknown error"}"
                        ),
                    )
                }
            } finally {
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
        }
        return true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistLyricsRefineSheet(
    playlistTitle: String? = null,
    pendingSongs: List<Song>? = null,
    onDismiss: () -> Unit,
) {
    val state by PlaylistLyricsRefineManager.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val container = LocalContainer.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val config = remember { AiTranslationConfigStore.getConfig(context) }
    val aiConfigured = AiTranslationConfigStore.hasAnyConfiguredAiKey(context)
    val targetLang = remember(container) {
        container.settings.current.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
    }
    val uniquePending = remember(pendingSongs) {
        pendingSongs?.filterNot { it.isEpisode }?.distinctBy { it.id }.orEmpty()
    }
    var startedFromSheet by remember(playlistTitle, pendingSongs) { mutableStateOf(false) }
    val showPreRunConfirm = !state.running && !startedFromSheet && !playlistTitle.isNullOrBlank() && uniquePending.isNotEmpty()
    val cachedCount = remember(showPreRunConfirm, uniquePending, targetLang, config) {
        if (!showPreRunConfirm) 0
        else uniquePending.count { AiLyricsTranslator.isRefinedCached(context, it.id, targetLang, config) }
    }
    val remainingCount = (uniquePending.size - cachedCount).coerceAtLeast(0)

    com.prism.music.ui.components.NoctBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        pauseBackgroundEffects = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
        ) {
            Text(
                text = trBi("전체 곡 가사 번역 개선", "Refine All Lyrics Translations"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${(playlistTitle ?: state.playlistTitle).ifBlank { trBi("플레이리스트", "Playlist") }} · " +
                    trBi("음악적 리듬·운율 & 문학적 감성 다듬기", "Polishing musical rhythm & poetic nuance"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(16.dp))

            if (showPreRunConfirm) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.20f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (remainingCount > 0) {
                            trBi(
                                "대상 ${uniquePending.size}곡 중 미처리 ${remainingCount}곡 · 예상 AI 요청 약 ${remainingCount}회",
                                "$remainingCount of ${uniquePending.size} tracks remaining · ~$remainingCount AI requests"
                            )
                        } else {
                            trBi(
                                "전체 ${uniquePending.size}곡 모두 이미 번역 개선이 완료되었습니다.",
                                "All ${uniquePending.size} tracks are already refined."
                            )
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = if (!aiConfigured) {
                            trBi(
                                "AI API 키가 설정되지 않았습니다. 설정 → 가사 → AI 번역 설정에서 API 키를 먼저 등록해 주세요.",
                                "AI API key is not set. Add your API key in Settings → Lyrics → AI Translation."
                            )
                        } else {
                            trBi(
                                "이미 개선된 ${cachedCount}곡은 자동 건너뛰며, API 한도 초과(429) 시 지수 백오프로 자동 재시도합니다. 진행 중 언제든 중단할 수 있습니다.",
                                "$cachedCount already refined tracks will be skipped automatically. Rate limits (429) retry with exponential backoff, and you can stop anytime."
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(trBi("취소", "Cancel"))
                    }
                    Button(
                        onClick = {
                            if (PlaylistLyricsRefineManager.start(context, container, playlistTitle.orEmpty(), uniquePending)) {
                                startedFromSheet = true
                            }
                        },
                        enabled = aiConfigured && remainingCount > 0,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(trBi("번역 개선 시작", "Start Refining"))
                    }
                }
            } else {
                val progress = if (state.total > 0) (state.processed.toFloat() / state.total.toFloat()).coerceIn(0f, 1f) else 0f
                com.prism.music.ui.theme.obsidian.NoctLinearProgressBar(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(3.5.dp),
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = trBi("${state.processed} / ${state.total}곡", "${state.processed} / ${state.total} tracks"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = trBi(
                            "개선 ${state.refinedCount} · 건너뜀 ${state.skippedCount}",
                            "Refined ${state.refinedCount} · Skipped ${state.skippedCount}"
                        ) + if (state.failedCount > 0) trBi(" · 실패 ${state.failedCount}", " · Failed ${state.failedCount}") else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(14.dp))

                if (state.currentSongTitle.isNotBlank()) {
                    Text(
                        text = state.currentSongTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    text = state.currentStep,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.running) {
                        OutlinedButton(
                            onClick = { PlaylistLyricsRefineManager.cancel(context) },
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
                            Text(trBi("백그라운드 계속", "Keep in Background"))
                        }
                    } else {
                        Button(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(trBi("닫기", "Close"))
                        }
                    }
                }
            }
        }
    }
}
