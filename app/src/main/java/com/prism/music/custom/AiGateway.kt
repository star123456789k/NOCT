package com.prism.music.custom

import android.content.Context
import android.util.Log
import com.prism.music.trBi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class AiTier {
    TIER_1,
    TIER_2,
}

enum class AiTaskType(val defaultTier: AiTier) {
    LYRICS_TRANSLATE(AiTier.TIER_1),
    LYRICS_REFINE(AiTier.TIER_2),
    SONG_ANALYSIS(AiTier.TIER_2),
    COMMENT_SUMMARY(AiTier.TIER_1),
    MOOD_CLASSIFY(AiTier.TIER_1),
    TITLE_TRANSLATE(AiTier.TIER_1),
    REPLAY_REPORT(AiTier.TIER_2),
    GENERIC_TEXT(AiTier.TIER_1),
}

enum class AiSlotStatus {
    HEALTHY,
    COOLDOWN,
    KEY_ERROR,
    HALF_OPEN,
}

data class AiSlotHealth(
    val slotId: String,
    val status: AiSlotStatus = AiSlotStatus.HEALTHY,
    val cooldownUntilMs: Long = 0L,
    val consecutiveFailures: Int = 0,
    val skippedModels: Set<String> = emptySet(),
    val lastError: String? = null,
    val updatedAtMs: Long = 0L,
    val lastLatencyMs: Long? = null,
    val todayCallCount: Int = 0,
    val callCountDayKey: String = "",
    val lastVerifiedAtMs: Long = 0L,
) {
    fun effectiveTodayCallCount(todayKey: String = AiGateway.currentDayKey()): Int =
        if (callCountDayKey == todayKey) todayCallCount else 0
}

data class AiConnectionProbeResult(
    val success: Boolean,
    val latencyMs: Long,
    val httpCode: Int = 0,
    val usedFallbackPost: Boolean = false,
    val cooldownPreserved: Boolean = false,
    val message: String = "",
)

/**
 * 슬롯별 Circuit Breaker 상태 스트림 및 수동 제어 진입점.
 * `설정 → AI` 상태 대시보드에서 [healthFlow]를 구독하여 실시간 상태 점·지연시간·쿨다운·일일 호출 수를 표시합니다.
 */
object AiCircuitBreaker {
    val healthFlow: StateFlow<Map<String, AiSlotHealth>>
        get() = AiGateway.slotHealthFlow

    fun getHealth(slotId: String): AiSlotHealth = AiGateway.getSlotHealth(slotId)

    fun resetSlot(slotId: String) = AiGateway.resetSlotHealth(slotId)

    fun clearCooldown(slotId: String) = AiGateway.clearSlotCooldown(slotId)
}

data class AiGatewayRequest(
    val taskType: AiTaskType,
    val systemPrompt: String,
    val userPrompt: String,
    val dedupKey: String? = null,
    val expectJsonObject: Boolean = true,
    val responseMimeType: String? = "application/json",
    val temperature: Double = 0.2,
    val maxOutputTokens: Int = 4096,
    val tierOverride: AiTier? = null,
    val preferJapaneseGemini: Boolean = false,
) {
    val effectiveTier: AiTier
        get() = tierOverride ?: taskType.defaultTier
}

data class AiGatewayResponse(
    val text: String,
    val slotId: String,
    val providerType: AiProviderType,
    val modelName: String,
    val requestedTier: AiTier,
    val actualTier: AiTier,
    val downgraded: Boolean,
)

/**
 * Prism의 모든 AI 호출(가사 번역·심층 해석·댓글 요약·60종 무드 분류·곡명 AI 번역·리플레이 리포트)을
 * 통합 관리하는 단일 공용 게이트웨이.
 *
 * - UI 라이프사이클과 독립된 `applicationScope(SupervisorJob() + Dispatchers.IO)`에서 공유 Deferred 실행
 * - `computeIfAbsent` + `CoroutineStart.LAZY` + `.start()` + 2-인자 `remove(key, deferred)`로 원자적 중복 차단
 * - 다중 프로바이더 Failover, Circuit Breaker(`StateFlow<Map<String, AiSlotHealth>>`),
 *   Tier 1(20s)/Tier 2(45s) 타임아웃, `thinkingBudget=0` 400 자동 재시도, Gemma 호환성 평탄화 지원
 * - Gemini 요청 시 URL 쿼리(`?key=...`)를 완전히 배제하고 `x-goog-api-key` 헤더로만 인증
 */
object AiGateway {
    private const val TAG = "AiGateway"

    const val CONNECT_TIMEOUT_SEC = 8L
    const val TIER1_READ_TIMEOUT_SEC = 20L
    const val TIER2_READ_TIMEOUT_SEC = 45L
    private const val WRITE_TIMEOUT_SEC = 15L

    internal const val COOLDOWN_RATE_LIMIT_DEFAULT_MS = 60_000L
    internal const val COOLDOWN_RATE_LIMIT_DAILY_MS = 30L * 60_000L
    internal const val COOLDOWN_SERVER_2X_MS = 30_000L
    internal const val COOLDOWN_SERVER_3X_MS = 60_000L
    private const val MIN_RETRY_AFTER_MS = 5_000L
    private const val MAX_RETRY_AFTER_MS = 60L * 60_000L

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val DAILY_QUOTA_TOKENS = listOf("daily", "per day", "rpd", "quota")

    /** UI 취소 전파로부터 격리된 애플리케이션 공용 IO 스코프 */
    internal val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val inFlightGateway = ConcurrentHashMap<String, Deferred<AiGatewayResponse>>()
    private val inFlightGeneric = ConcurrentHashMap<String, Deferred<Any?>>()

    private val _slotHealthFlow = MutableStateFlow<Map<String, AiSlotHealth>>(emptyMap())
    val slotHealthFlow: StateFlow<Map<String, AiSlotHealth>> = _slotHealthFlow.asStateFlow()

    /** `thinkingConfig` 400 미지원으로 확인된 모델 캐시 */
    private val thinkingUnsupportedModels = ConcurrentHashMap.newKeySet<String>()

    /** `response_format` 400 미지원으로 확인된 OpenAI 호환 모델 캐시 */
    private val responseFormatUnsupportedModels = ConcurrentHashMap.newKeySet<String>()

    /** 테스트용 시계 및 HTTP 전송 후크 */
    @Volatile
    internal var clockMs: () -> Long = { System.currentTimeMillis() }

    internal data class TransportRequest(
        val url: String,
        val headers: Map<String, String>,
        val bodyJson: String = "",
        val connectTimeoutSec: Long,
        val readTimeoutSec: Long,
        val method: String = "POST",
    )

    internal data class TransportResponse(
        val code: Int,
        val body: String,
        val retryAfterHeader: String? = null,
    )

    internal fun interface HttpTransport {
        @Throws(IOException::class)
        fun execute(req: TransportRequest): TransportResponse
    }

    @Volatile
    internal var testTransportOverride: HttpTransport? = null

    /**
     * 고수준 작업(캐시 확인 + 전처리 + 게이트웨이 호출 + 캐시 저장)을 UI 이탈 취소 전파 없이
     * 원자적으로 1회만 실행하도록 병합합니다.
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun <T> coalesce(
        dedupKey: String,
        block: suspend () -> T,
    ): T {
        val deferred = inFlightGeneric.computeIfAbsent(dedupKey) {
            applicationScope.async(start = CoroutineStart.LAZY) {
                block() as Any?
            }.also { created ->
                created.invokeOnCompletion {
                    inFlightGeneric.remove(dedupKey, created)
                }
            }
        }
        deferred.start()
        return deferred.await() as T
    }

    /**
     * 설정된 다중 슬롯과 라우팅 정책에 따라 공용 AI 게이트웨이 요청을 수행합니다.
     */
    suspend fun generate(
        context: Context,
        http: OkHttpClient,
        request: AiGatewayRequest,
    ): AiGatewayResponse {
        val appCtx = context.applicationContext
        val slots = AiTranslationConfigStore.getSlots(appCtx)
        val policy = AiTranslationConfigStore.getRoutingPolicy(appCtx)
        val apiKeys = slots.associate { slot ->
            slot.id to AiTranslationConfigStore.getSlotApiKey(appCtx, slot.id)
        }.toMutableMap()

        // 레거시 configFlow에 키가 있는데 슬롯 맵이 비어있다면 1순위 슬롯에 보완 반영
        val legacyConfig = AiTranslationConfigStore.getConfig(appCtx)
        val primarySlotId = slots.firstOrNull()?.id
        if (primarySlotId != null && apiKeys[primarySlotId].isNullOrBlank() && legacyConfig.apiKey.isNotBlank()) {
            apiKeys[primarySlotId] = legacyConfig.apiKey
        }

        val transport = testTransportOverride ?: okHttpTransport(http)
        return execute(
            request = request,
            slots = slots,
            apiKeysBySlotId = apiKeys,
            policy = policy,
            transport = transport,
        )
    }

    /**
     * 순수 JVM 단위 테스트 및 내부 실행용 진입점.
     */
    internal suspend fun execute(
        request: AiGatewayRequest,
        slots: List<AiProviderSlot>,
        apiKeysBySlotId: Map<String, String>,
        policy: AiRoutingPolicy,
        transport: HttpTransport,
    ): AiGatewayResponse {
        val dedupKey = request.dedupKey
        if (dedupKey.isNullOrBlank()) {
            return executeWithFailover(request, slots, apiKeysBySlotId, policy, transport)
        }
        val deferred = inFlightGateway.computeIfAbsent(dedupKey) {
            applicationScope.async(start = CoroutineStart.LAZY) {
                executeWithFailover(request, slots, apiKeysBySlotId, policy, transport)
            }.also { created ->
                created.invokeOnCompletion {
                    inFlightGateway.remove(dedupKey, created)
                }
            }
        }
        deferred.start()
        return deferred.await()
    }

    internal fun currentDayKey(nowMs: Long = clockMs()): String = runCatching {
        java.time.Instant.ofEpochMilli(nowMs)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDate()
            .toString()
    }.getOrElse {
        (nowMs / 86_400_000L).toString()
    }

    /**
     * 슬롯 설정(키·URL·모델명)이 저장될 때 호출되어 `KEY_ERROR`·`404` 스킵·쿨다운 상태를 즉시 초기화합니다.
     */
    fun resetSlotHealth(slotId: String) {
        if (slotId.isBlank()) return
        val now = clockMs()
        val today = currentDayKey(now)
        _slotHealthFlow.update { current ->
            val prev = current[slotId]
            val preservedCalls = prev?.effectiveTodayCallCount(today) ?: 0
            current + (
                slotId to AiSlotHealth(
                    slotId = slotId,
                    status = AiSlotStatus.HEALTHY,
                    cooldownUntilMs = 0L,
                    consecutiveFailures = 0,
                    skippedModels = emptySet(),
                    lastError = null,
                    updatedAtMs = now,
                    lastLatencyMs = null,
                    todayCallCount = preservedCalls,
                    callCountDayKey = today,
                    lastVerifiedAtMs = 0L,
                )
                )
        }
    }

    /**
     * 사용자가 대시보드에서 `쿨다운 해제`를 눌렀을 때 쿨다운/연속 실패 상태만 즉시 해제합니다.
     */
    fun clearSlotCooldown(slotId: String) {
        if (slotId.isBlank()) return
        val now = clockMs()
        updateSlotHealth(slotId) { prev ->
            prev.copy(
                status = AiSlotStatus.HEALTHY,
                cooldownUntilMs = 0L,
                consecutiveFailures = 0,
                lastError = null,
                updatedAtMs = now,
            )
        }
    }

    internal fun resetAllHealthForTest() {
        _slotHealthFlow.value = emptyMap()
        thinkingUnsupportedModels.clear()
        responseFormatUnsupportedModels.clear()
        testTransportOverride = null
        clockMs = { System.currentTimeMillis() }
    }

    internal fun getSlotHealth(slotId: String): AiSlotHealth =
        _slotHealthFlow.value[slotId] ?: AiSlotHealth(slotId = slotId)

    private fun updateSlotHealth(slotId: String, transform: (AiSlotHealth) -> AiSlotHealth) {
        _slotHealthFlow.update { current ->
            val prev = current[slotId] ?: AiSlotHealth(slotId = slotId)
            current + (slotId to transform(prev))
        }
    }

    private data class CandidateSlot(
        val slot: AiProviderSlot,
        val apiKey: String,
        val isHalfOpenProbe: Boolean,
    )

    private data class ModelAttempt(
        val model: String,
        val actualTier: AiTier,
        val downgraded: Boolean,
    )

    internal fun orderSlots(
        slots: List<AiProviderSlot>,
        apiKeysBySlotId: Map<String, String>,
        policy: AiRoutingPolicy,
        request: AiGatewayRequest,
    ): List<Pair<AiProviderSlot, String>> {
        val eligible = slots.mapNotNull { slot ->
            if (!slot.enabled) return@mapNotNull null
            val key = apiKeysBySlotId[slot.id].orEmpty().trim()
            if (key.isEmpty()) return@mapNotNull null
            slot to key
        }
        if (eligible.size <= 1) return eligible

        val preferredId = when {
            request.preferJapaneseGemini -> policy.japaneseLyricsPreferredSlotId
            request.effectiveTier == AiTier.TIER_2 -> policy.tier2PreferredSlotId
            else -> policy.tier1PreferredSlotId
        }

        val ordered = ArrayList<Pair<AiProviderSlot, String>>(eligible.size)
        val remaining = eligible.toMutableList()

        // 1) 정책 지정 최우선 슬롯
        val prefIdx = remaining.indexOfFirst { it.first.id == preferredId }
        if (prefIdx >= 0) {
            ordered.add(remaining.removeAt(prefIdx))
        }

        // 2) 일본어 가사 요청 시 Gemini 슬롯을 비-Gemini보다 앞세움
        if (request.preferJapaneseGemini) {
            val geminiSlots = remaining.filter { it.first.providerType.isGemini }
            remaining.removeAll(geminiSlots.toSet())
            ordered.addAll(geminiSlots)
        }

        // 3) 나머지 슬롯은 등록 순서대로
        ordered.addAll(remaining)
        return ordered
    }

    private fun selectActiveCandidates(
        orderedSlots: List<Pair<AiProviderSlot, String>>,
        nowMs: Long,
    ): List<CandidateSlot> {
        val ready = mutableListOf<CandidateSlot>()
        val cooling = mutableListOf<Triple<AiProviderSlot, String, Long>>()

        for ((slot, key) in orderedSlots) {
            val health = getSlotHealth(slot.id)
            if (health.status == AiSlotStatus.KEY_ERROR) {
                continue
            }
            if (health.status == AiSlotStatus.COOLDOWN && nowMs < health.cooldownUntilMs) {
                cooling.add(Triple(slot, key, health.cooldownUntilMs))
                continue
            }
            // 쿨다운 만료 시 자동으로 HEALTHY 복귀
            if (health.status == AiSlotStatus.COOLDOWN && nowMs >= health.cooldownUntilMs) {
                updateSlotHealth(slot.id) {
                    it.copy(status = AiSlotStatus.HEALTHY, cooldownUntilMs = 0L, updatedAtMs = nowMs)
                }
            }
            ready.add(CandidateSlot(slot, key, isHalfOpenProbe = false))
        }

        if (ready.isNotEmpty()) return ready

        // 모든 슬롯이 쿨다운 상태이면 가장 빨리 풀리는 슬롯 1개만 Half-Open 시도 허용
        val earliest = cooling.minByOrNull { it.third } ?: return emptyList()
        updateSlotHealth(earliest.first.id) {
            it.copy(status = AiSlotStatus.HALF_OPEN, updatedAtMs = nowMs)
        }
        return listOf(CandidateSlot(earliest.first, earliest.second, isHalfOpenProbe = true))
    }

    private fun buildModelSequence(
        slot: AiProviderSlot,
        requestedTier: AiTier,
        skippedModels: Set<String>,
    ): List<ModelAttempt> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<ModelAttempt>()

        fun addIfEligible(model: String, actualTier: AiTier, downgraded: Boolean) {
            val trimmed = model.trim()
            if (trimmed.isEmpty()) return
            if (trimmed in skippedModels) return
            if (seen.add(trimmed)) {
                result.add(ModelAttempt(trimmed, actualTier, downgraded))
            }
        }

        if (requestedTier == AiTier.TIER_2) {
            val t2 = slot.tier2Model.ifBlank { slot.tier1Model }
            addIfEligible(t2, AiTier.TIER_2, downgraded = false)
            if (slot.tier1Model.isNotBlank() && slot.tier1Model != t2) {
                addIfEligible(slot.tier1Model, AiTier.TIER_1, downgraded = true)
            }
            for (fb in slot.fallbackModels) {
                val isPrimaryTier2 = fb.equals(t2, ignoreCase = true)
                addIfEligible(
                    model = fb,
                    actualTier = if (isPrimaryTier2) AiTier.TIER_2 else AiTier.TIER_1,
                    downgraded = !isPrimaryTier2,
                )
            }
        } else {
            val t1 = slot.tier1Model.ifBlank { slot.tier2Model }
            addIfEligible(t1, AiTier.TIER_1, downgraded = false)
            for (fb in slot.fallbackModels) {
                addIfEligible(fb, AiTier.TIER_1, downgraded = false)
            }
        }
        return result
    }

    private fun executeWithFailover(
        request: AiGatewayRequest,
        slots: List<AiProviderSlot>,
        apiKeysBySlotId: Map<String, String>,
        policy: AiRoutingPolicy,
        transport: HttpTransport,
    ): AiGatewayResponse {
        val orderedSlots = orderSlots(slots, apiKeysBySlotId, policy, request)
        if (orderedSlots.isEmpty()) {
            throw IOException(trBi("사용 가능한 AI API 키가 설정되지 않았습니다.", "No active AI API key is configured."))
        }

        val nowMs = clockMs()
        val candidates = selectActiveCandidates(orderedSlots, nowMs)
        if (candidates.isEmpty()) {
            throw IOException(
                trBi(
                    "활성화된 AI 슬롯이 모두 인증 오류(KEY_ERROR) 상태입니다. API 키를 확인해 주세요.",
                    "All enabled AI slots have authentication errors (KEY_ERROR). Please check your API keys.",
                ),
            )
        }

        val readTimeoutSec = if (request.effectiveTier == AiTier.TIER_2) {
            TIER2_READ_TIMEOUT_SEC
        } else {
            TIER1_READ_TIMEOUT_SEC
        }

        var lastError: Exception? = null

        slotLoop@ for (candidate in candidates) {
            val slot = candidate.slot
            val health = getSlotHealth(slot.id)
            val modelSequence = buildModelSequence(slot, request.effectiveTier, health.skippedModels)
            if (modelSequence.isEmpty()) continue

            modelLoop@ for (attempt in modelSequence) {
                val attemptStartMs = clockMs()
                val attemptDayKey = currentDayKey(attemptStartMs)
                updateSlotHealth(slot.id) { prev ->
                    val nextCalls = prev.effectiveTodayCallCount(attemptDayKey) + 1
                    prev.copy(
                        todayCallCount = nextCalls,
                        callCountDayKey = attemptDayKey,
                    )
                }
                try {
                    val text = if (slot.providerType.isGemini) {
                        executeGeminiAttempt(
                            slot = slot,
                            apiKey = candidate.apiKey,
                            attempt = attempt,
                            request = request,
                            readTimeoutSec = readTimeoutSec,
                            transport = transport,
                        )
                    } else {
                        executeOpenAiAttempt(
                            slot = slot,
                            apiKey = candidate.apiKey,
                            attempt = attempt,
                            request = request,
                            readTimeoutSec = readTimeoutSec,
                            transport = transport,
                        )
                    }

                    // 성공 시 슬롯 상태 즉시 정상화 + 실측 응답 지연시간 기록
                    val finishedMs = clockMs()
                    val latencyMs = (finishedMs - attemptStartMs).coerceAtLeast(1L)
                    updateSlotHealth(slot.id) {
                        it.copy(
                            status = AiSlotStatus.HEALTHY,
                            cooldownUntilMs = 0L,
                            consecutiveFailures = 0,
                            lastError = null,
                            updatedAtMs = finishedMs,
                            lastLatencyMs = latencyMs,
                            lastVerifiedAtMs = finishedMs,
                        )
                    }

                    return AiGatewayResponse(
                        text = text,
                        slotId = slot.id,
                        providerType = slot.providerType,
                        modelName = attempt.model,
                        requestedTier = request.effectiveTier,
                        actualTier = attempt.actualTier,
                        downgraded = attempt.downgraded,
                    )
                } catch (e: HttpStatusException) {
                    lastError = e
                    val now = clockMs()
                    when (e.code) {
                        429 -> {
                            val cooldownMs = computeRateLimitCooldownMs(e.retryAfterHeader, e.responseBody, now)
                            updateSlotHealth(slot.id) {
                                it.copy(
                                    status = AiSlotStatus.COOLDOWN,
                                    cooldownUntilMs = now + cooldownMs,
                                    lastError = "HTTP 429 (${cooldownMs / 1000}s)",
                                    updatedAtMs = now,
                                )
                            }
                            Log.w(TAG, "Slot ${slot.id} rate-limited (429), cooldown ${cooldownMs / 1000}s -> failover")
                            continue@slotLoop
                        }
                        401, 403 -> {
                            updateSlotHealth(slot.id) {
                                it.copy(
                                    status = AiSlotStatus.KEY_ERROR,
                                    cooldownUntilMs = 0L,
                                    lastError = trBi("HTTP ${e.code} 인증 오류", "HTTP ${e.code} auth error"),
                                    updatedAtMs = now,
                                )
                            }
                            Log.w(TAG, "Slot ${slot.id} marked KEY_ERROR (HTTP ${e.code}) -> failover")
                            continue@slotLoop
                        }
                        404 -> {
                            updateSlotHealth(slot.id) {
                                it.copy(
                                    skippedModels = it.skippedModels + attempt.model,
                                    lastError = "HTTP 404 model=${attempt.model}",
                                    updatedAtMs = now,
                                )
                            }
                            Log.w(TAG, "Model ${attempt.model} on ${slot.id} returned 404 -> skipping model")
                            continue@modelLoop
                        }
                        in 500..599 -> {
                            recordTransientFailure(slot.id, "HTTP ${e.code}", now)
                            Log.w(TAG, "Slot ${slot.id} server error HTTP ${e.code} -> failover")
                            continue@slotLoop
                        }
                        else -> {
                            // 기타 4xx (예: 400): 다음 모델 시도 후 슬롯 이동
                            Log.w(TAG, "Slot ${slot.id} model=${attempt.model} returned HTTP ${e.code}: ${e.responseBody.take(160)}")
                            continue@modelLoop
                        }
                    }
                } catch (e: SocketTimeoutException) {
                    lastError = e
                    recordTransientFailure(slot.id, "Timeout", clockMs())
                    Log.w(TAG, "Slot ${slot.id} timed out (${readTimeoutSec}s) -> failover")
                    continue@slotLoop
                } catch (e: IOException) {
                    lastError = e
                    recordTransientFailure(slot.id, e.message ?: "IO error", clockMs())
                    Log.w(TAG, "Slot ${slot.id} IO error (${e.message}) -> failover")
                    continue@slotLoop
                }
            }
        }

        throw lastError ?: IOException(trBi("모든 AI 프로바이더 호출에 실패했습니다.", "All AI provider requests failed."))
    }

    private fun recordTransientFailure(slotId: String, reason: String, nowMs: Long) {
        updateSlotHealth(slotId) { prev ->
            val failures = prev.consecutiveFailures + 1
            if (failures >= 2) {
                val cooldown = if (failures == 2) COOLDOWN_SERVER_2X_MS else COOLDOWN_SERVER_3X_MS
                prev.copy(
                    status = AiSlotStatus.COOLDOWN,
                    cooldownUntilMs = nowMs + cooldown,
                    consecutiveFailures = failures,
                    lastError = "$reason (${failures}x)",
                    updatedAtMs = nowMs,
                )
            } else {
                prev.copy(
                    status = AiSlotStatus.HEALTHY,
                    consecutiveFailures = failures,
                    lastError = reason,
                    updatedAtMs = nowMs,
                )
            }
        }
    }

    internal fun computeRateLimitCooldownMs(
        retryAfterHeader: String?,
        responseBody: String,
        nowMs: Long = clockMs(),
    ): Long {
        parseRetryAfterMs(retryAfterHeader, nowMs)?.let { return it }
        val lower = responseBody.lowercase()
        if (DAILY_QUOTA_TOKENS.any { lower.contains(it) }) {
            return COOLDOWN_RATE_LIMIT_DAILY_MS
        }
        return COOLDOWN_RATE_LIMIT_DEFAULT_MS
    }

    internal fun parseRetryAfterMs(headerValue: String?, nowMs: Long = clockMs()): Long? {
        val raw = headerValue?.trim().orEmpty()
        if (raw.isEmpty()) return null
        raw.toLongOrNull()?.let { seconds ->
            return (seconds * 1000L).coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
        }
        return runCatching {
            val targetMs = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            (targetMs - nowMs).coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
        }.getOrNull()
    }

    /**
     * Gemini 요청 URL 생성: 쿼리 파라미터(`?key=...`)를 절대 포함하지 않습니다.
     */
    internal fun buildGeminiEndpointUrl(endpoint: String, model: String): String {
        val base = endpoint.trim().ifBlank { AiConfig.DEFAULT_GEMINI_ENDPOINT }
        val resolved = when {
            base.contains("{model}") -> base.replace("{model}", model)
            base.contains(":generateContent") -> base
            else -> base.trimEnd('/') + "/models/$model:generateContent"
        }
        // 혹시 사용자가 과거 ?key=... 가 포함된 URL을 입력했더라도 쿼리에서 key 제거
        return stripKeyQueryParam(resolved)
    }

    internal fun stripKeyQueryParam(url: String): String {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return url
        val path = url.substring(0, qIdx)
        val query = url.substring(qIdx + 1)
        val kept = query.split('&').filter { part ->
            val key = part.substringBefore('=').trim().lowercase()
            part.isNotBlank() && key != "key"
        }
        return if (kept.isEmpty()) path else "$path?${kept.joinToString("&")}"
    }

    /**
     * 무소모 연결 테스트용 Gemini 모델 조회 URL (`GET /v1beta/models/{model}`).
     * URL 쿼리에 `?key=`를 절대 포함하지 않습니다.
     */
    internal fun buildGeminiModelProbeUrl(endpoint: String, model: String): String {
        val cleanModel = model.trim().ifBlank { AiProviderSlot.DEFAULT_GEMINI_TIER1_MODEL }
        val base = stripKeyQueryParam(endpoint.trim().ifBlank { AiConfig.DEFAULT_GEMINI_ENDPOINT })
            .substringBefore('?')
        val resolved = when {
            base.contains("{model}") -> base.replace("{model}", cleanModel)
            base.contains(":generateContent") -> base
            base.contains(":streamGenerateContent") -> base
            base.trimEnd('/').endsWith("/models/$cleanModel") -> base.trimEnd('/')
            base.trimEnd('/').endsWith("/models") -> "${base.trimEnd('/')}/$cleanModel"
            else -> "${base.trimEnd('/')}/models/$cleanModel"
        }
        return resolved
            .substringBefore(":generateContent")
            .substringBefore(":streamGenerateContent")
            .trimEnd('/')
    }

    /**
     * 무소모 연결 테스트용 OpenAI 호환 모델 목록 조회 URL (`GET .../models`).
     */
    internal fun buildOpenAiModelsProbeUrl(endpoint: String): String {
        val base = stripKeyQueryParam(endpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT })
            .substringBefore('?')
            .trimEnd('/')
        return when {
            base.endsWith("/chat/completions") -> base.removeSuffix("/chat/completions") + "/models"
            base.endsWith("/completions") -> base.removeSuffix("/completions") + "/models"
            base.endsWith("/models") -> base
            else -> "$base/models"
        }
    }

    /**
     * 토큰을 소모하지 않는 연결 테스트 (`GET /v1beta/models/{model}` 또는 `GET /models` 우선 조회).
     * - 404/405 미지원 엔드포인트에서는 `max_tokens = 1` 초단문 POST 폴백을 1회 수행합니다.
     * - `200 OK`가 반환되어도 해당 슬롯에 활성 429 쿨다운이 남아 있다면 쿨다운 상태를 덮어쓰지 않고 유지하면서
     *   연결 확인 시각 및 지연시간(`lastLatencyMs`)만 갱신합니다.
     */
    suspend fun probeSlotConnection(
        context: Context,
        http: OkHttpClient,
        slot: AiProviderSlot,
        apiKeyOverride: String? = null,
    ): AiConnectionProbeResult = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val apiKey = (apiKeyOverride ?: AiTranslationConfigStore.getSlotApiKey(appCtx, slot.id)).trim()
        val transport = testTransportOverride ?: okHttpTransport(http)
        probeSlotConnectionInternal(slot, apiKey, transport)
    }

    internal fun probeSlotConnectionInternal(
        slot: AiProviderSlot,
        apiKey: String,
        transport: HttpTransport,
    ): AiConnectionProbeResult {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return AiConnectionProbeResult(
                success = false,
                latencyMs = 0L,
                message = trBi("API 키가 입력되지 않았습니다.", "API key is empty."),
            )
        }

        val targetModel = slot.tier1Model.trim().ifBlank {
            slot.tier2Model.trim().ifBlank {
                if (slot.providerType.isGemini) AiProviderSlot.DEFAULT_GEMINI_TIER1_MODEL
                else AiConfig.DEFAULT_OPENAI_MODEL
            }
        }
        val headers = LinkedHashMap<String, String>().apply {
            if (slot.providerType.isGemini) {
                put("x-goog-api-key", trimmedKey)
            } else {
                put("Authorization", "Bearer $trimmedKey")
                if (slot.providerType == AiProviderType.OPENROUTER) {
                    put("X-Title", "Prism Music")
                }
            }
        }
        val getUrl = if (slot.providerType.isGemini) {
            buildGeminiModelProbeUrl(slot.endpoint, targetModel)
        } else {
            buildOpenAiModelsProbeUrl(slot.endpoint)
        }

        val startMs = clockMs()
        return try {
            var usedFallbackPost = false
            var response = transport.execute(
                TransportRequest(
                    url = getUrl,
                    headers = headers,
                    bodyJson = "",
                    connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                    readTimeoutSec = TIER1_READ_TIMEOUT_SEC,
                    method = "GET",
                ),
            )

            // 404 / 405 미지원 엔드포인트에서는 max_tokens = 1 초단문 POST 폴백
            if (response.code == 404 || response.code == 405) {
                usedFallbackPost = true
                val postHeaders = LinkedHashMap(headers).apply {
                    put("Content-Type", "application/json")
                }
                val postUrl = if (slot.providerType.isGemini) {
                    buildGeminiEndpointUrl(slot.endpoint, targetModel)
                } else {
                    slot.endpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT }
                }
                val postBody = if (slot.providerType.isGemini) {
                    buildGeminiPayloadJson(
                        model = targetModel,
                        systemPrompt = "",
                        userPrompt = "hi",
                        actualTier = AiTier.TIER_1,
                        responseMimeType = null,
                        temperature = 0.0,
                        maxOutputTokens = 1,
                        includeThinkingBudgetZero = false,
                    )
                } else {
                    kotlinx.serialization.json.buildJsonObject {
                        put("model", kotlinx.serialization.json.JsonPrimitive(targetModel))
                        put(
                            "messages",
                            kotlinx.serialization.json.buildJsonArray {
                                add(
                                    kotlinx.serialization.json.buildJsonObject {
                                        put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                                        put("content", kotlinx.serialization.json.JsonPrimitive("hi"))
                                    },
                                )
                            },
                        )
                        put("max_tokens", kotlinx.serialization.json.JsonPrimitive(1))
                    }.toString()
                }
                response = transport.execute(
                    TransportRequest(
                        url = postUrl,
                        headers = postHeaders,
                        bodyJson = postBody,
                        connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                        readTimeoutSec = TIER1_READ_TIMEOUT_SEC,
                        method = "POST",
                    ),
                )
            }

            val endMs = clockMs()
            val latencyMs = (endMs - startMs).coerceAtLeast(1L)

            when {
                response.code in 200..299 -> {
                    val prev = getSlotHealth(slot.id)
                    val hasActiveCooldown = prev.status == AiSlotStatus.COOLDOWN && endMs < prev.cooldownUntilMs
                    updateSlotHealth(slot.id) { current ->
                        val stillCooling = current.status == AiSlotStatus.COOLDOWN && endMs < current.cooldownUntilMs
                        if (stillCooling) {
                            // 기존 429 쿨다운 유지: 연결 확인 시각과 지연시간만 갱신
                            current.copy(
                                lastLatencyMs = latencyMs,
                                lastVerifiedAtMs = endMs,
                                updatedAtMs = endMs,
                            )
                        } else {
                            current.copy(
                                status = AiSlotStatus.HEALTHY,
                                cooldownUntilMs = 0L,
                                consecutiveFailures = 0,
                                lastError = null,
                                lastLatencyMs = latencyMs,
                                lastVerifiedAtMs = endMs,
                                updatedAtMs = endMs,
                            )
                        }
                    }
                    AiConnectionProbeResult(
                        success = true,
                        latencyMs = latencyMs,
                        httpCode = response.code,
                        usedFallbackPost = usedFallbackPost,
                        cooldownPreserved = hasActiveCooldown,
                        message = if (hasActiveCooldown) {
                            trBi(
                                "연결 확인됨 (${latencyMs}ms · 기존 쿨다운 유지)",
                                "Connection verified (${latencyMs}ms · cooldown preserved)",
                            )
                        } else {
                            trBi("연결 정상 (${latencyMs}ms)", "Connected (${latencyMs}ms)")
                        },
                    )
                }

                response.code == 401 || response.code == 403 -> {
                    updateSlotHealth(slot.id) { current ->
                        current.copy(
                            status = AiSlotStatus.KEY_ERROR,
                            cooldownUntilMs = 0L,
                            lastError = trBi("HTTP ${response.code} 인증 오류", "HTTP ${response.code} auth error"),
                            updatedAtMs = endMs,
                        )
                    }
                    AiConnectionProbeResult(
                        success = false,
                        latencyMs = latencyMs,
                        httpCode = response.code,
                        usedFallbackPost = usedFallbackPost,
                        message = trBi("API 키 인증 실패 (HTTP ${response.code})", "API key authentication failed (HTTP ${response.code})"),
                    )
                }

                response.code == 429 -> {
                    val cooldownMs = computeRateLimitCooldownMs(response.retryAfterHeader, response.body, endMs)
                    updateSlotHealth(slot.id) { current ->
                        current.copy(
                            status = AiSlotStatus.COOLDOWN,
                            cooldownUntilMs = endMs + cooldownMs,
                            lastError = "HTTP 429 (${cooldownMs / 1000}s)",
                            updatedAtMs = endMs,
                        )
                    }
                    AiConnectionProbeResult(
                        success = false,
                        latencyMs = latencyMs,
                        httpCode = response.code,
                        usedFallbackPost = usedFallbackPost,
                        message = trBi(
                            "요청 한도 초과 (HTTP 429 · ${cooldownMs / 1000}초 쿨다운)",
                            "Rate limit exceeded (HTTP 429 · ${cooldownMs / 1000}s cooldown)",
                        ),
                    )
                }

                else -> {
                    AiConnectionProbeResult(
                        success = false,
                        latencyMs = latencyMs,
                        httpCode = response.code,
                        usedFallbackPost = usedFallbackPost,
                        message = trBi("연결 오류 (HTTP ${response.code})", "Connection error (HTTP ${response.code})"),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val endMs = clockMs()
            val latencyMs = (endMs - startMs).coerceAtLeast(1L)
            AiConnectionProbeResult(
                success = false,
                latencyMs = latencyMs,
                message = e.message?.take(120) ?: trBi("네트워크 오류", "Network error"),
            )
        }
    }

    internal fun isGemmaModel(model: String): Boolean =
        model.contains("gemma", ignoreCase = true)

    internal fun supportsThinkingBudget(model: String): Boolean {
        if (isGemmaModel(model)) return false
        val lower = model.lowercase()
        if (lower in thinkingUnsupportedModels) return false
        return lower.contains("gemini-2.5") || lower.contains("gemini-3") || lower.contains("thinking")
    }

    internal fun buildGeminiPayloadJson(
        model: String,
        systemPrompt: String,
        userPrompt: String,
        actualTier: AiTier,
        responseMimeType: String?,
        temperature: Double,
        maxOutputTokens: Int,
        includeThinkingBudgetZero: Boolean,
    ): String {
        val isGemma = isGemmaModel(model)
        val combinedUserText = if (isGemma && systemPrompt.isNotBlank()) {
            // Gemma는 systemInstruction 미지원 -> contents[0] 유저 프롬프트 앞부분으로 평탄화
            "$systemPrompt\n\n$userPrompt"
        } else {
            userPrompt
        }

        val payload = kotlinx.serialization.json.buildJsonObject {
            if (!isGemma && systemPrompt.isNotBlank()) {
                put(
                    "systemInstruction",
                    kotlinx.serialization.json.buildJsonObject {
                        put(
                            "parts",
                            kotlinx.serialization.json.buildJsonArray {
                                add(
                                    kotlinx.serialization.json.buildJsonObject {
                                        put("text", kotlinx.serialization.json.JsonPrimitive(systemPrompt))
                                    },
                                )
                            },
                        )
                    },
                )
            }
            put(
                "contents",
                kotlinx.serialization.json.buildJsonArray {
                    add(
                        kotlinx.serialization.json.buildJsonObject {
                            put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                            put(
                                "parts",
                                kotlinx.serialization.json.buildJsonArray {
                                    add(
                                        kotlinx.serialization.json.buildJsonObject {
                                            put("text", kotlinx.serialization.json.JsonPrimitive(combinedUserText))
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                kotlinx.serialization.json.buildJsonObject {
                    put("temperature", kotlinx.serialization.json.JsonPrimitive(temperature))
                    put("maxOutputTokens", kotlinx.serialization.json.JsonPrimitive(maxOutputTokens))
                    // Gemma 폴백 호출 시 responseMimeType 비활성화 (400 방지)
                    if (!isGemma && !responseMimeType.isNullOrBlank()) {
                        put("responseMimeType", kotlinx.serialization.json.JsonPrimitive(responseMimeType))
                    }
                    if (includeThinkingBudgetZero && !isGemma && actualTier == AiTier.TIER_1) {
                        put(
                            "thinkingConfig",
                            kotlinx.serialization.json.buildJsonObject {
                                put("thinkingBudget", kotlinx.serialization.json.JsonPrimitive(0))
                            },
                        )
                    }
                },
            )
        }
        return payload.toString()
    }

    private fun executeGeminiAttempt(
        slot: AiProviderSlot,
        apiKey: String,
        attempt: ModelAttempt,
        request: AiGatewayRequest,
        readTimeoutSec: Long,
        transport: HttpTransport,
    ): String {
        val url = buildGeminiEndpointUrl(slot.endpoint, attempt.model)
        val headers = mapOf(
            "x-goog-api-key" to apiKey,
            "Content-Type" to "application/json",
        )
        val useThinkingZero = attempt.actualTier == AiTier.TIER_1 && supportsThinkingBudget(attempt.model)
        val bodyJson = buildGeminiPayloadJson(
            model = attempt.model,
            systemPrompt = request.systemPrompt,
            userPrompt = request.userPrompt,
            actualTier = attempt.actualTier,
            responseMimeType = request.responseMimeType,
            temperature = request.temperature,
            maxOutputTokens = request.maxOutputTokens,
            includeThinkingBudgetZero = useThinkingZero,
        )

        var response = transport.execute(
            TransportRequest(
                url = url,
                headers = headers,
                bodyJson = bodyJson,
                connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                readTimeoutSec = readTimeoutSec,
            ),
        )

        // Tier 1 thinkingBudget=0 적용 시 400 응답이면 thinkingConfig 제거 후 1회 자동 재시도
        if (response.code == 400 && useThinkingZero) {
            thinkingUnsupportedModels.add(attempt.model.lowercase())
            val retryBody = buildGeminiPayloadJson(
                model = attempt.model,
                systemPrompt = request.systemPrompt,
                userPrompt = request.userPrompt,
                actualTier = attempt.actualTier,
                responseMimeType = request.responseMimeType,
                temperature = request.temperature,
                maxOutputTokens = request.maxOutputTokens,
                includeThinkingBudgetZero = false,
            )
            response = transport.execute(
                TransportRequest(
                    url = url,
                    headers = headers,
                    bodyJson = retryBody,
                    connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                    readTimeoutSec = readTimeoutSec,
                ),
            )
        }

        if (response.code !in 200..299) {
            throw HttpStatusException(response.code, response.body, response.retryAfterHeader)
        }

        return extractGeminiText(response.body)
    }

    private fun executeOpenAiAttempt(
        slot: AiProviderSlot,
        apiKey: String,
        attempt: ModelAttempt,
        request: AiGatewayRequest,
        readTimeoutSec: Long,
        transport: HttpTransport,
    ): String {
        val url = slot.endpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT }
        val headers = LinkedHashMap<String, String>().apply {
            put("Authorization", "Bearer $apiKey")
            put("Content-Type", "application/json")
            if (slot.providerType == AiProviderType.OPENROUTER) {
                put("X-Title", "Prism Music")
            }
        }

        val modelKey = "${slot.id}|${attempt.model.lowercase()}"
        val attachJsonFormat = request.expectJsonObject &&
            request.responseMimeType == "application/json" &&
            modelKey !in responseFormatUnsupportedModels

        fun buildBody(includeResponseFormat: Boolean): String = kotlinx.serialization.json.buildJsonObject {
            put("model", kotlinx.serialization.json.JsonPrimitive(attempt.model))
            put(
                "messages",
                kotlinx.serialization.json.buildJsonArray {
                    if (request.systemPrompt.isNotBlank()) {
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("role", kotlinx.serialization.json.JsonPrimitive("system"))
                                put("content", kotlinx.serialization.json.JsonPrimitive(request.systemPrompt))
                            },
                        )
                    }
                    add(
                        kotlinx.serialization.json.buildJsonObject {
                            put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                            put("content", kotlinx.serialization.json.JsonPrimitive(request.userPrompt))
                        },
                    )
                },
            )
            put("temperature", kotlinx.serialization.json.JsonPrimitive(request.temperature))
            put("max_tokens", kotlinx.serialization.json.JsonPrimitive(request.maxOutputTokens))
            if (includeResponseFormat) {
                put(
                    "response_format",
                    kotlinx.serialization.json.buildJsonObject {
                        put("type", kotlinx.serialization.json.JsonPrimitive("json_object"))
                    },
                )
            }
        }.toString()

        var response = transport.execute(
            TransportRequest(
                url = url,
                headers = headers,
                bodyJson = buildBody(attachJsonFormat),
                connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                readTimeoutSec = readTimeoutSec,
            ),
        )

        if (response.code == 400 && attachJsonFormat) {
            responseFormatUnsupportedModels.add(modelKey)
            response = transport.execute(
                TransportRequest(
                    url = url,
                    headers = headers,
                    bodyJson = buildBody(includeResponseFormat = false),
                    connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                    readTimeoutSec = readTimeoutSec,
                ),
            )
        }

        if (response.code !in 200..299) {
            throw HttpStatusException(response.code, response.body, response.retryAfterHeader)
        }

        return extractOpenAiText(response.body)
    }

    private fun extractGeminiText(responseBody: String): String {
        val root = runCatching {
            AiJsonAdapter.lenientJson.parseToJsonElement(responseBody) as? kotlinx.serialization.json.JsonObject
        }.getOrNull() ?: throw IOException(trBi("Gemini 응답이 올바른 JSON이 아닙니다.", "Gemini response is not valid JSON."))
        val candidates = root["candidates"] as? kotlinx.serialization.json.JsonArray
            ?: throw IOException(trBi("Gemini 응답에 candidates가 없습니다.", "Gemini response is missing candidates."))
        if (candidates.isEmpty()) throw IOException(trBi("Gemini 응답 candidates가 비어 있습니다.", "Gemini response candidates are empty."))
        val parts = (candidates[0] as? kotlinx.serialization.json.JsonObject)
            ?.get("content")
            ?.let { it as? kotlinx.serialization.json.JsonObject }
            ?.get("parts")
            ?.let { it as? kotlinx.serialization.json.JsonArray }
            ?: throw IOException(trBi("Gemini 응답에 parts가 없습니다.", "Gemini response is missing parts."))
        val sb = StringBuilder()
        for (elem in parts) {
            val part = elem as? kotlinx.serialization.json.JsonObject ?: continue
            val isThought = (part["thought"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
            if (isThought) continue
            val text = (part["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
            sb.append(text)
        }
        val text = sb.toString().trim()
        if (text.isEmpty()) throw IOException(trBi("Gemini 응답 텍스트가 비어 있습니다.", "Gemini response text is empty."))
        return text
    }

    private fun extractOpenAiText(responseBody: String): String {
        val root = runCatching {
            AiJsonAdapter.lenientJson.parseToJsonElement(responseBody) as? kotlinx.serialization.json.JsonObject
        }.getOrNull() ?: throw IOException(trBi("AI 응답이 올바른 JSON이 아닙니다.", "AI response is not valid JSON."))
        val choices = root["choices"] as? kotlinx.serialization.json.JsonArray
            ?: throw IOException(trBi("AI 응답에 choices가 없습니다.", "AI response is missing choices."))
        if (choices.isEmpty()) throw IOException(trBi("AI 응답 choices가 비어 있습니다.", "AI response choices are empty."))
        val content = (choices[0] as? kotlinx.serialization.json.JsonObject)
            ?.get("message")
            ?.let { it as? kotlinx.serialization.json.JsonObject }
            ?.get("content")
            ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
            ?.content
            ?.trim()
            .orEmpty()
        if (content.isEmpty()) throw IOException(trBi("AI 응답 텍스트가 비어 있습니다.", "AI response text is empty."))
        return content
    }

    private fun okHttpTransport(http: OkHttpClient): HttpTransport = HttpTransport { req ->
        val client = http.newBuilder()
            .connectTimeout(req.connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(req.readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
        val builder = Request.Builder().url(req.url)
        if (req.method.equals("GET", ignoreCase = true)) {
            builder.get()
        } else {
            builder.post(req.bodyJson.toRequestBody(JSON_MEDIA_TYPE))
        }
        for ((name, value) in req.headers) {
            builder.header(name, value)
        }
        client.newCall(builder.build()).execute().use { res ->
            TransportResponse(
                code = res.code,
                body = res.body?.string().orEmpty(),
                retryAfterHeader = res.header("Retry-After"),
            )
        }
    }

    internal class HttpStatusException(
        val code: Int,
        val responseBody: String,
        val retryAfterHeader: String? = null,
    ) : IOException("AI HTTP $code: ${responseBody.take(200)}")
}
