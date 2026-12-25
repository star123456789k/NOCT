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
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.WeakHashMap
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
    internal const val MAX_RESPONSE_BODY_BYTES = 4L * 1024L * 1024L

    internal const val COOLDOWN_RATE_LIMIT_DEFAULT_MS = 60_000L
    internal const val COOLDOWN_RATE_LIMIT_DAILY_MS = 30L * 60_000L
    internal const val COOLDOWN_SERVER_2X_MS = 30_000L
    internal const val COOLDOWN_SERVER_3X_MS = 60_000L
    private const val MIN_RETRY_AFTER_MS = 5_000L
    private const val MAX_RETRY_AFTER_MS = 60L * 60_000L

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val DAILY_QUOTA_TOKENS = listOf("daily", "per day", "rpd", "quota")
    private val clientCacheLock = Any()
    private val derivedClientCache = WeakHashMap<OkHttpClient, ConcurrentHashMap<Pair<Long, Long>, OkHttpClient>>()
    private val REDACT_BEARER_REGEX = Regex("(?i)(Bearer\\s+)[A-Za-z0-9._\\-+/=]{8,}")
    private val REDACT_KEY_PARAM_REGEX = Regex("(?i)([?&]key=)[^&\\s\"']+")
    private val REDACT_KNOWN_KEY_REGEX = Regex("\\b(?:AIza[0-9A-Za-z_\\-]{16,}|sk-(?:proj-|or-v1-|or-)?[0-9A-Za-z_\\-]{16,}|gsk_[0-9A-Za-z_\\-]{16,}|xai-[0-9A-Za-z_\\-]{16,}|nvapi-[0-9A-Za-z_\\-]{16,}|csk-[0-9A-Za-z_\\-]{16,}|hf_[0-9A-Za-z_\\-]{16,}|pplx-[0-9A-Za-z_\\-]{16,})\\b")

    /** UI 취소 전파로부터 격리된 애플리케이션 공용 IO 스코프 */
    internal val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val inFlightGateway = ConcurrentHashMap<String, Deferred<AiGatewayResponse>>()
    private val inFlightGeneric = ConcurrentHashMap<String, Deferred<Any?>>()
    private val halfOpenInFlight = ConcurrentHashMap.newKeySet<String>()

    private val _slotHealthFlow = MutableStateFlow<Map<String, AiSlotHealth>>(emptyMap())
    val slotHealthFlow: StateFlow<Map<String, AiSlotHealth>> = _slotHealthFlow.asStateFlow()

    /** `thinkingConfig` 400 미지원으로 확인된 모델 캐시 */
    private val thinkingUnsupportedModels = ConcurrentHashMap.newKeySet<String>()

    /** `systemInstruction` 400 미지원으로 확인된 Gemini 모델 캐시 */
    private val geminiSystemInstructionUnsupportedModels = ConcurrentHashMap.newKeySet<String>()

    /** `responseMimeType` 400 미지원으로 확인된 Gemini 모델 캐시 */
    private val geminiResponseMimeUnsupportedModels = ConcurrentHashMap.newKeySet<String>()

    /** `response_format` 400 미지원으로 확인된 OpenAI 호환 모델 캐시 */
    private val responseFormatUnsupportedModels = ConcurrentHashMap.newKeySet<String>()

    /** `max_tokens` 대신 `max_completion_tokens`를 요구하는 OpenAI 호환 모델 캐시 */
    private val maxCompletionTokensModels = ConcurrentHashMap.newKeySet<String>()

    /** 커스텀 `temperature` 400 미지원으로 확인된 OpenAI 호환 모델 캐시 */
    private val temperatureUnsupportedModels = ConcurrentHashMap.newKeySet<String>()

    /** `role: "system"` 400 미지원으로 확인된 OpenAI 호환 모델 캐시 */
    private val openAiSystemRoleUnsupportedModels = ConcurrentHashMap.newKeySet<String>()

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

        // 레거시 configFlow에 키가 있는데 해당 프로바이더 슬롯 키가 비어있을 때만 같은 타입 슬롯에 보완 반영
        val legacyConfig = AiTranslationConfigStore.getConfig(appCtx)
        val expectedType = if (legacyConfig.provider == AiProvider.GEMINI) {
            AiProviderType.GEMINI
        } else {
            AiProviderType.OPENAI_COMPATIBLE
        }
        val matchingSlotId = slots.firstOrNull { it.providerType == expectedType }?.id
        if (matchingSlotId != null && apiKeys[matchingSlotId].isNullOrBlank() && legacyConfig.apiKey.isNotBlank()) {
            apiKeys[matchingSlotId] = legacyConfig.apiKey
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
        halfOpenInFlight.remove(slotId)
        val keyPrefix = "$slotId|"
        responseFormatUnsupportedModels.removeIf { it.startsWith(keyPrefix) }
        maxCompletionTokensModels.removeIf { it.startsWith(keyPrefix) }
        temperatureUnsupportedModels.removeIf { it.startsWith(keyPrefix) }
        openAiSystemRoleUnsupportedModels.removeIf { it.startsWith(keyPrefix) }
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
        halfOpenInFlight.remove(slotId)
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
        halfOpenInFlight.clear()
        thinkingUnsupportedModels.clear()
        geminiSystemInstructionUnsupportedModels.clear()
        geminiResponseMimeUnsupportedModels.clear()
        responseFormatUnsupportedModels.clear()
        maxCompletionTokensModels.clear()
        temperatureUnsupportedModels.clear()
        openAiSystemRoleUnsupportedModels.clear()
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

    private data class CandidateSelection(
        val candidates: List<CandidateSlot>,
        val earliestCooldownUntilMs: Long?,
    )

    private fun selectActiveCandidates(
        orderedSlots: List<Pair<AiProviderSlot, String>>,
        nowMs: Long,
    ): CandidateSelection {
        val ready = mutableListOf<CandidateSlot>()
        var earliestCooldownUntilMs: Long? = null

        for ((slot, key) in orderedSlots) {
            val health = getSlotHealth(slot.id)
            if (health.status == AiSlotStatus.KEY_ERROR) {
                continue
            }
            if (health.status == AiSlotStatus.COOLDOWN && nowMs < health.cooldownUntilMs) {
                earliestCooldownUntilMs = earliestCooldownUntilMs?.let { minOf(it, health.cooldownUntilMs) }
                    ?: health.cooldownUntilMs
                continue
            }
            // 쿨다운 만료 시 단 하나의 Half-Open 프로브만 진입 허용
            if (health.status == AiSlotStatus.COOLDOWN && nowMs >= health.cooldownUntilMs) {
                if (!halfOpenInFlight.add(slot.id)) {
                    continue
                }
                updateSlotHealth(slot.id) {
                    it.copy(status = AiSlotStatus.HALF_OPEN, updatedAtMs = nowMs)
                }
                ready.add(CandidateSlot(slot, key, isHalfOpenProbe = true))
                continue
            }
            if (health.status == AiSlotStatus.HALF_OPEN) {
                if (!halfOpenInFlight.add(slot.id)) {
                    continue
                }
                ready.add(CandidateSlot(slot, key, isHalfOpenProbe = true))
                continue
            }
            ready.add(CandidateSlot(slot, key, isHalfOpenProbe = false))
        }

        return CandidateSelection(ready, earliestCooldownUntilMs)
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
        val selection = selectActiveCandidates(orderedSlots, nowMs)
        val candidates = selection.candidates
        if (candidates.isEmpty()) {
            val earliestUntil = selection.earliestCooldownUntilMs
            if (earliestUntil != null) {
                val waitSec = ((earliestUntil - nowMs + 999L) / 1000L).coerceAtLeast(1L)
                throw HttpStatusException(
                    code = 429,
                    responseBody = """{"error":{"message":"AI slots in cooldown; retry in ${waitSec}s"}}""",
                    retryAfterHeader = waitSec.toString(),
                )
            }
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
            if (modelSequence.isEmpty()) {
                if (candidate.isHalfOpenProbe) halfOpenInFlight.remove(slot.id)
                continue
            }

            try {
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
                        val useGemini = shouldUseGeminiProtocol(slot)
                        val cleanKey = sanitizeApiKey(candidate.apiKey, stripBearerPrefix = !useGemini)
                        val text = if (useGemini) {
                            executeGeminiAttempt(
                                slot = slot,
                                apiKey = cleanKey,
                                attempt = attempt,
                                request = request,
                                readTimeoutSec = readTimeoutSec,
                                transport = transport,
                            )
                        } else {
                            executeOpenAiAttempt(
                                slot = slot,
                                apiKey = cleanKey,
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
                        val detail = extractProviderErrorMessage(e.responseBody)
                            ?.let { redactSensitiveText(it, listOf(candidate.apiKey)) }
                        when {
                            e.code == 429 -> {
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
                            isApiKeyAuthError(e.code, e.responseBody) -> {
                                val errLabel = detail?.take(72)?.let { "HTTP ${e.code} · $it" }
                                    ?: trBi("HTTP ${e.code} 인증 오류", "HTTP ${e.code} auth error")
                                updateSlotHealth(slot.id) {
                                    it.copy(
                                        status = AiSlotStatus.KEY_ERROR,
                                        cooldownUntilMs = 0L,
                                        lastError = errLabel,
                                        updatedAtMs = now,
                                    )
                                }
                                Log.w(TAG, "Slot ${slot.id} marked KEY_ERROR (HTTP ${e.code}: ${detail ?: "auth"}) -> failover")
                                continue@slotLoop
                            }
                            e.code == 404 -> {
                                updateSlotHealth(slot.id) {
                                    it.copy(
                                        skippedModels = it.skippedModels + attempt.model,
                                        lastError = detail?.take(72) ?: "HTTP 404 model=${attempt.model}",
                                        updatedAtMs = now,
                                    )
                                }
                                Log.w(TAG, "Model ${attempt.model} on ${slot.id} returned 404 -> skipping model")
                                continue@modelLoop
                            }
                            e.code in 500..599 -> {
                                recordTransientFailure(slot.id, detail?.take(72) ?: "HTTP ${e.code}", now)
                                Log.w(TAG, "Slot ${slot.id} server error HTTP ${e.code} -> failover")
                                continue@slotLoop
                            }
                            else -> {
                                // 기타 4xx (예: 400 모델/파라미터 오류): 다음 모델 시도 후 슬롯 이동
                                updateSlotHealth(slot.id) {
                                    it.copy(
                                        lastError = detail?.take(72) ?: "HTTP ${e.code} (${attempt.model})",
                                        updatedAtMs = now,
                                    )
                                }
                                val safeSnippet = redactSensitiveText(e.responseBody.take(160), listOf(candidate.apiKey))
                                Log.w(TAG, "Slot ${slot.id} model=${attempt.model} returned HTTP ${e.code}: $safeSnippet")
                                continue@modelLoop
                            }
                        }
                    } catch (e: ResponseContentException) {
                        lastError = e
                        Log.w(TAG, "Slot ${slot.id} model=${attempt.model} returned unusable content (${redactSensitiveText(e.message.orEmpty(), listOf(candidate.apiKey))}) -> next model")
                        continue@modelLoop
                    } catch (e: SocketTimeoutException) {
                        lastError = e
                        recordTransientFailure(slot.id, "Timeout", clockMs())
                        Log.w(TAG, "Slot ${slot.id} timed out (${readTimeoutSec}s) -> failover")
                        continue@slotLoop
                    } catch (e: IllegalArgumentException) {
                        lastError = e
                        val safeMsg = redactSensitiveText(e.message.orEmpty(), listOf(candidate.apiKey))
                        recordTransientFailure(slot.id, safeMsg.take(72).ifBlank { "Invalid endpoint URL" }, clockMs())
                        Log.w(TAG, "Slot ${slot.id} invalid endpoint URL ($safeMsg) -> failover")
                        continue@slotLoop
                    } catch (e: IOException) {
                        lastError = e
                        val safeMsg = redactSensitiveText(e.message.orEmpty(), listOf(candidate.apiKey))
                        recordTransientFailure(slot.id, safeMsg.take(72).ifBlank { "IO error" }, clockMs())
                        Log.w(TAG, "Slot ${slot.id} IO error ($safeMsg) -> failover")
                        continue@slotLoop
                    }
                }
            } finally {
                if (candidate.isHalfOpenProbe) {
                    halfOpenInFlight.remove(slot.id)
                    if (getSlotHealth(slot.id).status == AiSlotStatus.HALF_OPEN) {
                        val now = clockMs()
                        updateSlotHealth(slot.id) {
                            it.copy(
                                status = AiSlotStatus.COOLDOWN,
                                cooldownUntilMs = maxOf(it.cooldownUntilMs, now + COOLDOWN_SERVER_2X_MS),
                                updatedAtMs = now,
                            )
                        }
                    }
                }
            }
        }

        throw lastError ?: IOException(trBi("모든 AI 프로바이더 호출에 실패했습니다.", "All AI provider requests failed."))
    }

    private fun recordTransientFailure(slotId: String, reason: String, nowMs: Long) {
        updateSlotHealth(slotId) { prev ->
            val failures = prev.consecutiveFailures + 1
            if (prev.status == AiSlotStatus.HALF_OPEN || failures >= 2) {
                val cooldown = if (failures <= 2) COOLDOWN_SERVER_2X_MS else COOLDOWN_SERVER_3X_MS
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

    internal fun sanitizeApiKey(rawKey: String, stripBearerPrefix: Boolean = false): String {
        var cleaned = rawKey
            .replace(Regex("[\\u0000-\\u001F\\u007F\\u200B-\\u200D\\uFEFF]"), "")
            .trim()
            .trim('"', '\'')
            .trim()
        if (stripBearerPrefix && cleaned.startsWith("Bearer ", ignoreCase = true)) {
            cleaned = cleaned.substring("Bearer ".length).trim()
        }
        return cleaned
    }

    internal fun shouldUseGeminiProtocol(slot: AiProviderSlot): Boolean {
        val ep = slot.endpoint.trim().lowercase()
        if (ep.contains("/chat/completions") || ep.contains("/v1beta/openai") || ep.contains("/openai/")) {
            return false
        }
        if (ep.contains(":generatecontent") || ep.contains("{model}")) {
            return true
        }
        return slot.providerType.isGemini
    }

    private val GEMINI_HARDCODED_MODEL_SEGMENT = Regex("/models/[^/]+$")

    internal fun normalizeGeminiModelName(model: String): String =
        model.trim().removePrefix("models/").trim()

    /**
     * Gemini 요청 URL 생성: 쿼리 파라미터(`?key=...`)를 절대 포함하지 않습니다.
     * 하드코딩된 `/models/{oldModel}` 경로도 현재 시도 모델(`{cleanModel}`)로 교체해 Fallback/Tier2 오류를 방지합니다.
     */
    internal fun buildGeminiEndpointUrl(endpoint: String, model: String): String {
        val cleanModel = normalizeGeminiModelName(model).ifBlank { AiProviderSlot.DEFAULT_GEMINI_TIER1_MODEL }
        val stripped = stripKeyQueryParam(endpoint.trim().ifBlank { AiConfig.DEFAULT_GEMINI_ENDPOINT })
        val rawPath = stripped.substringBefore('?').trimEnd('/')
        val querySuffix = if (stripped.contains('?')) "?" + stripped.substringAfter('?') else ""
        val genIdx = rawPath.indexOf(":generatecontent", ignoreCase = true)
        val streamIdx = rawPath.indexOf(":streamgeneratecontent", ignoreCase = true)
        val actionIdx = when {
            genIdx >= 0 && streamIdx >= 0 -> minOf(genIdx, streamIdx)
            genIdx >= 0 -> genIdx
            else -> streamIdx
        }
        val resolvedPath = when {
            rawPath.contains("{model}") -> {
                val replaced = rawPath.replace("{model}", cleanModel)
                val rStreamIdx = replaced.indexOf(":streamgeneratecontent", ignoreCase = true)
                when {
                    rStreamIdx >= 0 -> replaced.substring(0, rStreamIdx) + ":generateContent"
                    replaced.contains(":generateContent", ignoreCase = true) -> {
                        val rGenIdx = replaced.indexOf(":generatecontent", ignoreCase = true)
                        replaced.substring(0, rGenIdx) + ":generateContent"
                    }
                    else -> "$replaced:generateContent"
                }
            }
            actionIdx >= 0 -> {
                val beforeAction = rawPath.substring(0, actionIdx).trimEnd('/')
                if (GEMINI_HARDCODED_MODEL_SEGMENT.containsMatchIn(beforeAction)) {
                    GEMINI_HARDCODED_MODEL_SEGMENT.replace(beforeAction, "/models/$cleanModel") + ":generateContent"
                } else {
                    "$beforeAction:generateContent"
                }
            }
            rawPath.endsWith("/models", ignoreCase = true) -> "$rawPath/$cleanModel:generateContent"
            GEMINI_HARDCODED_MODEL_SEGMENT.containsMatchIn(rawPath) ->
                GEMINI_HARDCODED_MODEL_SEGMENT.replace(rawPath, "/models/$cleanModel") + ":generateContent"
            rawPath.equals("https://generativelanguage.googleapis.com", ignoreCase = true) ->
                "$rawPath/v1beta/models/$cleanModel:generateContent"
            else -> "$rawPath/models/$cleanModel:generateContent"
        }
        return "$resolvedPath$querySuffix"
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
        val cleanModel = normalizeGeminiModelName(model).ifBlank { AiProviderSlot.DEFAULT_GEMINI_TIER1_MODEL }
        val basePath = stripKeyQueryParam(endpoint.trim().ifBlank { AiConfig.DEFAULT_GEMINI_ENDPOINT })
            .substringBefore('?')
        val genIdx = basePath.indexOf(":generatecontent", ignoreCase = true)
        val streamIdx = basePath.indexOf(":streamgeneratecontent", ignoreCase = true)
        val cutIdx = when {
            genIdx >= 0 && streamIdx >= 0 -> minOf(genIdx, streamIdx)
            genIdx >= 0 -> genIdx
            else -> streamIdx
        }
        val rawPath = (if (cutIdx >= 0) basePath.substring(0, cutIdx) else basePath).trimEnd('/')
        return when {
            rawPath.contains("{model}") -> rawPath.replace("{model}", cleanModel)
            rawPath.endsWith("/models", ignoreCase = true) -> "$rawPath/$cleanModel"
            GEMINI_HARDCODED_MODEL_SEGMENT.containsMatchIn(rawPath) ->
                GEMINI_HARDCODED_MODEL_SEGMENT.replace(rawPath, "/models/$cleanModel")
            rawPath.equals("https://generativelanguage.googleapis.com", ignoreCase = true) ->
                "$rawPath/v1beta/models/$cleanModel"
            else -> "$rawPath/models/$cleanModel"
        }
    }

    private fun normalizeOpenAiBasePath(pathOnly: String): String {
        val p = pathOnly.trimEnd('/')
        return when {
            p.equals("https://api.openai.com", ignoreCase = true) -> "$p/v1"
            p.equals("https://api.groq.com/openai", ignoreCase = true) -> "$p/v1"
            p.equals("https://openrouter.ai/api", ignoreCase = true) -> "$p/v1"
            else -> p
        }
    }

    /**
     * OpenAI 호환 Chat Completions POST URL 정규화.
     * 사용자가 호스트/베이스 URL만 입력해도 자동으로 `/chat/completions`를 보완합니다.
     */
    internal fun buildOpenAiChatEndpointUrl(endpoint: String): String {
        val base = stripKeyQueryParam(endpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT })
            .trimEnd('/')
        val pathOnly = normalizeOpenAiBasePath(base.substringBefore('?'))
        val querySuffix = if (base.contains('?')) "?" + base.substringAfter('?') else ""
        return when {
            pathOnly.endsWith("/chat/completions", ignoreCase = true) -> "$pathOnly$querySuffix"
            pathOnly.endsWith("/completions", ignoreCase = true) -> "$pathOnly$querySuffix"
            pathOnly.endsWith("/models", ignoreCase = true) ->
                pathOnly.dropLast("/models".length) + "/chat/completions$querySuffix"
            else -> "$pathOnly/chat/completions$querySuffix"
        }
    }

    /**
     * 파싱된 URL 호스트가 실제로 OpenRouter 도메인(`openrouter.ai` 또는 `*.openrouter.ai`)인지 엄격하게 검증합니다.
     */
    internal fun isOpenRouterHost(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return host == "openrouter.ai" || host.endsWith(".openrouter.ai")
    }

    /**
     * Ollama·LM Studio 등 로컬/사설 LAN 호스트인지 판별합니다. 원격 호스트의 평문 HTTP(API 키 유출 위험)를 차단하는 데 사용합니다.
     */
    internal fun isLocalOrPrivateCleartextHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase().trim('[', ']')
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "0:0:0:0:0:0:0:1") return true
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
        val parts = host.split('.')
        if (parts.size == 4) {
            val octets = parts.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            val a = octets[0]
            val b = octets[1]
            if (a == 10 || a == 127) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
            if (a == 169 && b == 254) return true
        }
        return false
    }

    /**
     * AI 엔드포인트 URL을 파싱·검증하고, 사설 LAN/로컬을 제외한 원격 평문 HTTP 전송을 차단합니다.
     */
    @Throws(IOException::class)
    internal fun validateEndpointUrl(rawUrl: String): HttpUrl {
        val parsed = rawUrl.trim().toHttpUrlOrNull()
            ?: throw IOException(trBi("유효하지 않은 AI 엔드포인트 URL입니다.", "Invalid AI endpoint URL."))
        if (parsed.scheme.equals("http", ignoreCase = true) && !isLocalOrPrivateCleartextHost(parsed.host)) {
            throw IOException(
                trBi(
                    "보안을 위해 원격 AI 엔드포인트는 HTTPS만 허용됩니다 (로컬/사설망 제외).",
                    "Remote AI endpoints must use HTTPS (HTTP is only allowed for local/LAN hosts).",
                ),
            )
        }
        return parsed
    }

    /**
     * 오류 메시지·로그에 API 키나 Bearer 토큰이 평문으로 노출되지 않도록 마스킹합니다.
     */
    internal fun redactSensitiveText(text: String, secrets: Collection<String> = emptyList()): String {
        if (text.isEmpty()) return text
        var masked = text
        for (secret in secrets) {
            val clean = secret.trim()
            if (clean.length >= 6 && masked.contains(clean)) {
                masked = masked.replace(clean, "[REDACTED]")
            }
        }
        masked = REDACT_BEARER_REGEX.replace(masked, "$1[REDACTED]")
        masked = REDACT_KEY_PARAM_REGEX.replace(masked, "$1[REDACTED]")
        masked = REDACT_KNOWN_KEY_REGEX.replace(masked, "[REDACTED]")
        return masked
    }

    /**
     * 무소모 연결 테스트용 OpenAI 호환 모델 목록 조회 URL (`GET .../models`).
     */
    internal fun buildOpenAiModelsProbeUrl(endpoint: String): String {
        val base = normalizeOpenAiBasePath(
            stripKeyQueryParam(endpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT })
                .substringBefore('?')
                .trimEnd('/'),
        )
        val root = when {
            base.endsWith("/chat/completions", ignoreCase = true) -> base.dropLast("/chat/completions".length)
            base.endsWith("/completions", ignoreCase = true) -> base.dropLast("/completions".length)
            base.endsWith("/models", ignoreCase = true) -> base.dropLast("/models".length)
            base.endsWith("/auth/key", ignoreCase = true) -> base.dropLast("/auth/key".length)
            else -> base
        }
        // 공개 /models 엔드포인트는 잘못된 키에도 200을 반환할 수 있는 호스트에서는 Bearer 인증 엔드포인트(/auth/key)를 사용
        if (isOpenRouterHost(root)) {
            return "$root/auth/key"
        }
        return "$root/models"
    }

    /**
     * 프로바이더 JSON 오류 응답에서 사람이 읽을 수 있는 핵심 에러 메시지를 추출합니다.
     */
    internal fun extractProviderErrorMessage(responseBody: String): String? {
        val trimmed = responseBody.trim()
        if (trimmed.isEmpty()) return null
        val parsed = runCatching {
            AiJsonAdapter.lenientJson.parseToJsonElement(trimmed) as? kotlinx.serialization.json.JsonObject
        }.getOrNull()
        if (parsed != null) {
            val errObj = parsed["error"] as? kotlinx.serialization.json.JsonObject
            val errMsg = (errObj?.get("message") as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()
                ?: (parsed["error"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()
                ?: (parsed["message"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()
                ?: (parsed["detail"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()
            if (!errMsg.isNullOrBlank()) {
                return errMsg.replace(Regex("\\s+"), " ").take(140)
            }
        }
        return trimmed.replace(Regex("\\s+"), " ").take(120)
    }

    /**
     * HTTP 401/403 뿐 아니라 Gemini REST API가 잘못된 API 키에 반환하는 HTTP 400 (`API_KEY_INVALID`)까지
     * 정확히 인증 오류(KEY_ERROR)로 판별합니다.
     */
    internal fun isApiKeyAuthError(httpCode: Int, responseBody: String): Boolean {
        if (httpCode == 401 || httpCode == 403) return true
        if (httpCode != 400) return false
        val lower = responseBody.lowercase()
        return lower.contains("api_key_invalid") ||
            lower.contains("api key not valid") ||
            lower.contains("invalid api key") ||
            lower.contains("invalid_api_key") ||
            lower.contains("api key expired") ||
            lower.contains("api_key_expired") ||
            lower.contains("incorrect api key") ||
            lower.contains("unauthorized")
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
        val useGemini = shouldUseGeminiProtocol(slot)
        val trimmedKey = sanitizeApiKey(apiKey, stripBearerPrefix = !useGemini)
        if (trimmedKey.isEmpty()) {
            return AiConnectionProbeResult(
                success = false,
                latencyMs = 0L,
                message = trBi("API 키가 입력되지 않았습니다.", "API key is empty."),
            )
        }

        val targetModel = slot.tier1Model.trim().ifBlank {
            slot.tier2Model.trim().ifBlank {
                if (useGemini) AiProviderSlot.DEFAULT_GEMINI_TIER1_MODEL
                else AiConfig.DEFAULT_OPENAI_MODEL
            }
        }
        val getUrl = if (useGemini) {
            buildGeminiModelProbeUrl(slot.endpoint, targetModel)
        } else {
            buildOpenAiModelsProbeUrl(slot.endpoint)
        }
        val headers = LinkedHashMap<String, String>().apply {
            if (useGemini) {
                put("x-goog-api-key", trimmedKey)
            } else {
                put("Authorization", "Bearer $trimmedKey")
                if (isOpenRouterHost(getUrl)) {
                    put("HTTP-Referer", "https://noct.app")
                    put("X-Title", "NOCT")
                }
            }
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

            // 400(비인증) / 404 / 405 미지원 엔드포인트에서는 경량 POST 폴백
            if (response.code in setOf(400, 404, 405) && !isApiKeyAuthError(response.code, response.body)) {
                usedFallbackPost = true
                val postHeaders = LinkedHashMap(headers).apply {
                    put("Content-Type", "application/json")
                }
                val postUrl = if (useGemini) {
                    buildGeminiEndpointUrl(slot.endpoint, targetModel)
                } else {
                    buildOpenAiChatEndpointUrl(slot.endpoint)
                }
                fun buildProbeOpenAiBody(useMaxCompletionTokens: Boolean, includeLimit: Boolean = true): String =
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
                        if (includeLimit) {
                            put(
                                if (useMaxCompletionTokens) "max_completion_tokens" else "max_tokens",
                                kotlinx.serialization.json.JsonPrimitive(16),
                            )
                        }
                    }.toString()

                val postBody = if (useGemini) {
                    buildGeminiPayloadJson(
                        model = targetModel,
                        systemPrompt = "",
                        userPrompt = "hi",
                        actualTier = AiTier.TIER_1,
                        responseMimeType = null,
                        temperature = 0.0,
                        maxOutputTokens = 16,
                        includeThinkingBudgetZero = false,
                    )
                } else {
                    buildProbeOpenAiBody(useMaxCompletionTokens = false, includeLimit = true)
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
                if (!useGemini && response.code == 400 && !isApiKeyAuthError(response.code, response.body)) {
                    val lower = response.body.lowercase()
                    if (lower.contains("max_completion_tokens") || lower.contains("max_tokens")) {
                        response = transport.execute(
                            TransportRequest(
                                url = postUrl,
                                headers = postHeaders,
                                bodyJson = buildProbeOpenAiBody(useMaxCompletionTokens = true, includeLimit = true),
                                connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                                readTimeoutSec = TIER1_READ_TIMEOUT_SEC,
                                method = "POST",
                            ),
                        )
                    }
                    if (response.code == 400 && !isApiKeyAuthError(response.code, response.body)) {
                        response = transport.execute(
                            TransportRequest(
                                url = postUrl,
                                headers = postHeaders,
                                bodyJson = buildProbeOpenAiBody(useMaxCompletionTokens = false, includeLimit = false),
                                connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                                readTimeoutSec = TIER1_READ_TIMEOUT_SEC,
                                method = "POST",
                            ),
                        )
                    }
                } else if (useGemini && response.code == 400 && !isApiKeyAuthError(response.code, response.body)) {
                    response = transport.execute(
                        TransportRequest(
                            url = postUrl,
                            headers = postHeaders,
                            bodyJson = buildGeminiPayloadJson(
                                model = targetModel,
                                systemPrompt = "",
                                userPrompt = "hi",
                                actualTier = AiTier.TIER_1,
                                responseMimeType = null,
                                temperature = 0.0,
                                maxOutputTokens = null,
                                includeThinkingBudgetZero = false,
                                includeTemperature = false,
                            ),
                            connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                            readTimeoutSec = TIER1_READ_TIMEOUT_SEC,
                            method = "POST",
                        ),
                    )
                }
            }

            val endMs = clockMs()
            val latencyMs = (endMs - startMs).coerceAtLeast(1L)
            val errDetail = extractProviderErrorMessage(response.body)
                ?.let { redactSensitiveText(it, listOf(trimmedKey)) }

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

                isApiKeyAuthError(response.code, response.body) -> {
                    val lastErr = errDetail?.take(72)?.let { "HTTP ${response.code} · $it" }
                        ?: trBi("HTTP ${response.code} 인증 오류", "HTTP ${response.code} auth error")
                    updateSlotHealth(slot.id) { current ->
                        current.copy(
                            status = AiSlotStatus.KEY_ERROR,
                            cooldownUntilMs = 0L,
                            lastError = lastErr,
                            updatedAtMs = endMs,
                        )
                    }
                    val detailSuffix = errDetail?.take(80)?.let { " · $it" }.orEmpty()
                    AiConnectionProbeResult(
                        success = false,
                        latencyMs = latencyMs,
                        httpCode = response.code,
                        usedFallbackPost = usedFallbackPost,
                        message = trBi(
                            "API 키 인증 실패 (HTTP ${response.code})",
                            "API key authentication failed (HTTP ${response.code})",
                        ) + detailSuffix,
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
                    val detailSuffix = errDetail?.take(90)?.let { " · $it" }.orEmpty()
                    AiConnectionProbeResult(
                        success = false,
                        latencyMs = latencyMs,
                        httpCode = response.code,
                        usedFallbackPost = usedFallbackPost,
                        message = trBi("연결 오류 (HTTP ${response.code})", "Connection error (HTTP ${response.code})") + detailSuffix,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val endMs = clockMs()
            val latencyMs = (endMs - startMs).coerceAtLeast(1L)
            val safeMsg = redactSensitiveText(e.message.orEmpty(), listOf(trimmedKey)).take(120)
            AiConnectionProbeResult(
                success = false,
                latencyMs = latencyMs,
                message = safeMsg.ifBlank { trBi("네트워크 오류", "Network error") },
            )
        }
    }

    internal fun isGemmaModel(model: String): Boolean =
        model.contains("gemma", ignoreCase = true)

    internal fun isThinkingConfigUnsupportedError(responseBody: String): Boolean {
        val lower = responseBody.lowercase()
        if (lower.contains("response_mime_type") || lower.contains("responsemimetype") || lower.contains("json mode")) {
            return false
        }
        return lower.contains("thinking") ||
            lower.contains("budget") ||
            lower.contains("unknown name") ||
            lower.contains("cannot find field")
    }

    internal fun isSystemInstructionUnsupportedError(responseBody: String): Boolean {
        val lower = responseBody.lowercase()
        return lower.contains("systeminstruction") ||
            lower.contains("system_instruction") ||
            lower.contains("developer instruction")
    }

    internal fun isResponseMimeUnsupportedError(responseBody: String): Boolean {
        val lower = responseBody.lowercase()
        return lower.contains("response_mime_type") ||
            lower.contains("responsemimetype") ||
            lower.contains("json mode") ||
            lower.contains("controlled generation") ||
            (lower.contains("unknown name") && lower.contains("mime"))
    }

    internal fun isMaxTokensError(responseBody: String): Boolean {
        val lower = responseBody.lowercase()
        val mentionsTokens = lower.contains("max_tokens") ||
            lower.contains("max_completion_tokens") ||
            lower.contains("maxoutputtokens") ||
            lower.contains("max_output_tokens") ||
            lower.contains("output tokens")
        if (!mentionsTokens) return false
        return lower.contains("maximum") ||
            lower.contains("exceed") ||
            lower.contains("too large") ||
            lower.contains("at most") ||
            lower.contains("invalid") ||
            lower.contains("range") ||
            lower.contains("limit") ||
            lower.contains("unsupported") ||
            lower.contains("unknown") ||
            lower.contains("<=") ||
            lower.contains("must be")
    }

    internal fun supportsThinkingBudget(model: String): Boolean {
        if (isGemmaModel(model)) return false
        val lower = model.lowercase()
        if (lower in thinkingUnsupportedModels) return false
        // gemini-2.5-pro and gemini-3-* reject thinkingBudget=0 with HTTP 400;
        // only the gemini-2.5-flash family reliably supports disabling thinking via budget=0.
        if (lower.contains("pro") || lower.contains("gemini-3") || lower.contains("thinking")) return false
        return lower.contains("gemini-2.5-flash")
    }

    internal fun buildGeminiPayloadJson(
        model: String,
        systemPrompt: String,
        userPrompt: String,
        actualTier: AiTier,
        responseMimeType: String?,
        temperature: Double,
        maxOutputTokens: Int?,
        includeThinkingBudgetZero: Boolean,
        useSystemInstruction: Boolean = !isGemmaModel(model),
        includeTemperature: Boolean = true,
    ): String {
        val isGemma = isGemmaModel(model)
        val effectiveUseSystem = !isGemma && useSystemInstruction && systemPrompt.isNotBlank()
        val safeUserPrompt = userPrompt.ifBlank { " " }
        val combinedUserText = if (!effectiveUseSystem && systemPrompt.isNotBlank()) {
            // Gemma 또는 systemInstruction 미지원 모델 -> contents[0] 유저 프롬프트 앞부분으로 평탄화
            "$systemPrompt\n\n$safeUserPrompt"
        } else {
            safeUserPrompt
        }

        val payload = kotlinx.serialization.json.buildJsonObject {
            if (effectiveUseSystem) {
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
                    if (includeTemperature) {
                        put("temperature", kotlinx.serialization.json.JsonPrimitive(temperature))
                    }
                    if (maxOutputTokens != null && maxOutputTokens > 0) {
                        put("maxOutputTokens", kotlinx.serialization.json.JsonPrimitive(maxOutputTokens))
                    }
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
        val cleanModel = normalizeGeminiModelName(attempt.model)
        val url = buildGeminiEndpointUrl(slot.endpoint, cleanModel)
        val headers = mapOf(
            "x-goog-api-key" to apiKey,
            "Content-Type" to "application/json",
        )
        val modelLower = cleanModel.lowercase()
        var useThinkingZero = attempt.actualTier == AiTier.TIER_1 && supportsThinkingBudget(cleanModel)
        var useSystemInstruction = !isGemmaModel(cleanModel) && modelLower !in geminiSystemInstructionUnsupportedModels
        var effectiveMimeType = request.responseMimeType?.takeIf { modelLower !in geminiResponseMimeUnsupportedModels }
        var effectiveMaxTokens: Int? = request.maxOutputTokens.takeIf { it > 0 }
        var includeTemperature = true

        fun send(): TransportResponse {
            val bodyJson = buildGeminiPayloadJson(
                model = cleanModel,
                systemPrompt = request.systemPrompt,
                userPrompt = request.userPrompt,
                actualTier = attempt.actualTier,
                responseMimeType = effectiveMimeType,
                temperature = request.temperature,
                maxOutputTokens = effectiveMaxTokens,
                includeThinkingBudgetZero = useThinkingZero,
                useSystemInstruction = useSystemInstruction,
                includeTemperature = includeTemperature,
            )
            return transport.execute(
                TransportRequest(
                    url = url,
                    headers = headers,
                    bodyJson = bodyJson,
                    connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                    readTimeoutSec = readTimeoutSec,
                ),
            )
        }

        var response = send()

        // HTTP 400이 API 키 인증 오류가 아닐 때만 호환성 파라미터를 순차적으로 조정하며 재시도
        var retries = 0
        while (response.code == 400 && retries < 5 && !isApiKeyAuthError(response.code, response.body)) {
            val body = response.body
            val lowerBody = body.lowercase()
            var adjusted = false

            when {
                useThinkingZero && isThinkingConfigUnsupportedError(body) -> {
                    val explicitThinkingErr = lowerBody.contains("thinking") || lowerBody.contains("budget")
                    useThinkingZero = false
                    retries++
                    val retried = send()
                    if (explicitThinkingErr || retried.code in 200..299) {
                        thinkingUnsupportedModels.add(modelLower)
                    }
                    response = retried
                    adjusted = true
                }
                useSystemInstruction && request.systemPrompt.isNotBlank() && isSystemInstructionUnsupportedError(body) -> {
                    useSystemInstruction = false
                    retries++
                    val retried = send()
                    geminiSystemInstructionUnsupportedModels.add(modelLower)
                    response = retried
                    adjusted = true
                }
                !effectiveMimeType.isNullOrBlank() && isResponseMimeUnsupportedError(body) -> {
                    effectiveMimeType = null
                    retries++
                    val retried = send()
                    geminiResponseMimeUnsupportedModels.add(modelLower)
                    response = retried
                    adjusted = true
                }
                effectiveMaxTokens != null && isMaxTokensError(body) -> {
                    effectiveMaxTokens = null
                    retries++
                    response = send()
                    adjusted = true
                }
                includeTemperature && lowerBody.contains("temperature") -> {
                    includeTemperature = false
                    retries++
                    response = send()
                    adjusted = true
                }
            }
            if (!adjusted) break
        }

        if (response.code !in 200..299) {
            throw HttpStatusException(response.code, response.body, response.retryAfterHeader, secrets = listOf(apiKey))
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
        val url = buildOpenAiChatEndpointUrl(slot.endpoint)
        val headers = LinkedHashMap<String, String>().apply {
            put("Authorization", "Bearer $apiKey")
            put("Content-Type", "application/json")
            if (isOpenRouterHost(url)) {
                put("HTTP-Referer", "https://noct.app")
                put("X-Title", "NOCT")
            }
        }

        val modelKey = "${slot.id}|${attempt.model.lowercase()}"
        val promptMentionsJson = request.systemPrompt.contains("json", ignoreCase = true) ||
            request.userPrompt.contains("json", ignoreCase = true)
        var attachJsonFormat = request.expectJsonObject &&
            request.responseMimeType == "application/json" &&
            promptMentionsJson &&
            modelKey !in responseFormatUnsupportedModels
        var useMaxCompletionTokens = modelKey in maxCompletionTokensModels
        var effectiveMaxTokens: Int? = request.maxOutputTokens.takeIf { it > 0 }
        var includeTemperature = modelKey !in temperatureUnsupportedModels
        var useSystemRole = request.systemPrompt.isNotBlank() && modelKey !in openAiSystemRoleUnsupportedModels
        val safeUserPrompt = request.userPrompt.ifBlank { " " }

        fun buildBody(): String = kotlinx.serialization.json.buildJsonObject {
            put("model", kotlinx.serialization.json.JsonPrimitive(attempt.model))
            put(
                "messages",
                kotlinx.serialization.json.buildJsonArray {
                    if (useSystemRole && request.systemPrompt.isNotBlank()) {
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("role", kotlinx.serialization.json.JsonPrimitive("system"))
                                put("content", kotlinx.serialization.json.JsonPrimitive(request.systemPrompt))
                            },
                        )
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                                put("content", kotlinx.serialization.json.JsonPrimitive(safeUserPrompt))
                            },
                        )
                    } else {
                        val combined = if (request.systemPrompt.isNotBlank()) {
                            "${request.systemPrompt}\n\n$safeUserPrompt"
                        } else {
                            safeUserPrompt
                        }
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                                put("content", kotlinx.serialization.json.JsonPrimitive(combined))
                            },
                        )
                    }
                },
            )
            if (includeTemperature) {
                put("temperature", kotlinx.serialization.json.JsonPrimitive(request.temperature))
            }
            if (effectiveMaxTokens != null) {
                put(
                    if (useMaxCompletionTokens) "max_completion_tokens" else "max_tokens",
                    kotlinx.serialization.json.JsonPrimitive(effectiveMaxTokens!!),
                )
            }
            if (attachJsonFormat) {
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
                bodyJson = buildBody(),
                connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                readTimeoutSec = readTimeoutSec,
            ),
        )

        var retries = 0
        while (response.code == 400 && retries < 5 && !isApiKeyAuthError(response.code, response.body)) {
            val body = response.body
            val lowerBody = body.lowercase()
            var adjusted = false
            var speculativeJsonDrop = false

            if (effectiveMaxTokens != null && !useMaxCompletionTokens && (
                    lowerBody.contains("max_completion_tokens") ||
                        (lowerBody.contains("max_tokens") && (
                            lowerBody.contains("unsupported") ||
                                lowerBody.contains("unknown") ||
                                lowerBody.contains("deprecated") ||
                                lowerBody.contains("not allowed")
                            ))
                    )
            ) {
                maxCompletionTokensModels.add(modelKey)
                useMaxCompletionTokens = true
                adjusted = true
            } else if (effectiveMaxTokens != null && isMaxTokensError(body)) {
                effectiveMaxTokens = null
                adjusted = true
            }
            if (includeTemperature && lowerBody.contains("temperature")) {
                temperatureUnsupportedModels.add(modelKey)
                includeTemperature = false
                adjusted = true
            }
            if (useSystemRole && (
                    lowerBody.contains("developer instruction") ||
                        lowerBody.contains("system role") ||
                        lowerBody.contains("messages[0].role") ||
                        (lowerBody.contains("system") && (
                            lowerBody.contains("not supported") ||
                                lowerBody.contains("unsupported") ||
                                lowerBody.contains("not enabled") ||
                                lowerBody.contains("invalid role")
                            ))
                    )
            ) {
                openAiSystemRoleUnsupportedModels.add(modelKey)
                useSystemRole = false
                adjusted = true
            }
            if (attachJsonFormat && (
                    lowerBody.contains("response_format") ||
                        lowerBody.contains("json_object") ||
                        lowerBody.contains("json mode") ||
                        lowerBody.contains("json_validate_failed") ||
                        lowerBody.contains("structured")
                    )
            ) {
                if (!lowerBody.contains("json_validate_failed")) {
                    responseFormatUnsupportedModels.add(modelKey)
                }
                attachJsonFormat = false
                adjusted = true
            }
            if (!adjusted && attachJsonFormat) {
                attachJsonFormat = false
                speculativeJsonDrop = true
                adjusted = true
            } else if (!adjusted && effectiveMaxTokens != null) {
                effectiveMaxTokens = null
                adjusted = true
            }
            if (!adjusted) break
            retries++
            response = transport.execute(
                TransportRequest(
                    url = url,
                    headers = headers,
                    bodyJson = buildBody(),
                    connectTimeoutSec = CONNECT_TIMEOUT_SEC,
                    readTimeoutSec = readTimeoutSec,
                ),
            )
            if (speculativeJsonDrop && response.code in 200..299) {
                responseFormatUnsupportedModels.add(modelKey)
            }
        }

        if (response.code !in 200..299) {
            throw HttpStatusException(response.code, response.body, response.retryAfterHeader, secrets = listOf(apiKey))
        }

        return extractOpenAiText(response.body)
    }

    internal fun extractGeminiText(responseBody: String): String {
        val root = runCatching {
            AiJsonAdapter.lenientJson.parseToJsonElement(responseBody) as? kotlinx.serialization.json.JsonObject
        }.getOrNull() ?: throw ResponseContentException(trBi("Gemini 응답이 올바른 JSON이 아닙니다.", "Gemini response is not valid JSON."))
        val blockReason = (root["promptFeedback"] as? kotlinx.serialization.json.JsonObject)
            ?.get("blockReason")
            ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
            ?.content
        val candidates = root["candidates"] as? kotlinx.serialization.json.JsonArray
            ?: throw ResponseContentException(
                blockReason?.let { trBi("Gemini 응답 차단 ($it)", "Gemini response blocked ($it)") }
                    ?: trBi("Gemini 응답에 candidates가 없습니다.", "Gemini response is missing candidates."),
            )
        if (candidates.isEmpty()) {
            throw ResponseContentException(
                blockReason?.let { trBi("Gemini 응답 차단 ($it)", "Gemini response blocked ($it)") }
                    ?: trBi("Gemini 응답 candidates가 비어 있습니다.", "Gemini response candidates are empty."),
            )
        }
        val firstCandidate = candidates[0] as? kotlinx.serialization.json.JsonObject
        val finishReason = (firstCandidate?.get("finishReason") as? kotlinx.serialization.json.JsonPrimitive)?.content
        val parts = firstCandidate
            ?.get("content")
            ?.let { it as? kotlinx.serialization.json.JsonObject }
            ?.get("parts")
            ?.let { it as? kotlinx.serialization.json.JsonArray }
            ?: throw ResponseContentException(
                finishReason?.let { trBi("Gemini 응답이 비어 있습니다 ($it)", "Gemini response empty ($it)") }
                    ?: trBi("Gemini 응답에 parts가 없습니다.", "Gemini response is missing parts."),
            )
        val sb = StringBuilder()
        for (elem in parts) {
            val part = elem as? kotlinx.serialization.json.JsonObject ?: continue
            val isThought = (part["thought"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
            if (isThought) continue
            val text = (part["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
            sb.append(text)
        }
        val text = AiJsonUtils.stripThinkingBlocks(sb.toString())
        if (text.isEmpty()) {
            throw ResponseContentException(
                finishReason?.let { trBi("Gemini 응답 텍스트가 비어 있습니다 ($it)", "Gemini response text is empty ($it)") }
                    ?: trBi("Gemini 응답 텍스트가 비어 있습니다.", "Gemini response text is empty."),
            )
        }
        return text
    }

    internal fun extractOpenAiText(responseBody: String): String {
        val root = runCatching {
            AiJsonAdapter.lenientJson.parseToJsonElement(responseBody) as? kotlinx.serialization.json.JsonObject
        }.getOrNull() ?: throw ResponseContentException(trBi("AI 응답이 올바른 JSON이 아닙니다.", "AI response is not valid JSON."))
        val choices = root["choices"] as? kotlinx.serialization.json.JsonArray
            ?: throw ResponseContentException(trBi("AI 응답에 choices가 없습니다.", "AI response is missing choices."))
        if (choices.isEmpty()) throw ResponseContentException(trBi("AI 응답 choices가 비어 있습니다.", "AI response choices are empty."))
        val firstChoice = choices[0] as? kotlinx.serialization.json.JsonObject
        val message = firstChoice?.get("message") as? kotlinx.serialization.json.JsonObject
        val rawContent = when (val contentElem = message?.get("content")) {
            is kotlinx.serialization.json.JsonPrimitive -> contentElem.content
            is kotlinx.serialization.json.JsonArray -> buildString {
                for (part in contentElem) {
                    val obj = part as? kotlinx.serialization.json.JsonObject ?: continue
                    val type = (obj["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    if (type == "reasoning" || type == "thinking") continue
                    val partText = (obj["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                    append(partText)
                }
            }
            else -> ""
        }
        val content = AiJsonUtils.stripThinkingBlocks(rawContent)
        if (content.isEmpty()) {
            val finishReason = (firstChoice?.get("finish_reason") as? kotlinx.serialization.json.JsonPrimitive)?.content
            throw ResponseContentException(
                finishReason?.let { trBi("AI 응답 텍스트가 비어 있습니다 ($it)", "AI response text is empty ($it)") }
                    ?: trBi("AI 응답 텍스트가 비어 있습니다.", "AI response text is empty."),
            )
        }
        return content
    }

    private fun getOrCreateClient(
        base: OkHttpClient,
        connectTimeoutSec: Long,
        readTimeoutSec: Long,
    ): OkHttpClient {
        val perBase = synchronized(clientCacheLock) {
            derivedClientCache.getOrPut(base) { ConcurrentHashMap() }
        }
        return perBase.computeIfAbsent(connectTimeoutSec to readTimeoutSec) {
            base.newBuilder()
                .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
                .writeTimeout(WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }
    }

    /**
     * 비정상 대용량 응답에 의한 메모리 초과(OOM)를 막기 위해 최대 [maxBytes]까지만 응답 본문을 읽습니다.
     */
    @Throws(IOException::class)
    internal fun readBoundedResponseBody(
        body: ResponseBody?,
        maxBytes: Long = MAX_RESPONSE_BODY_BYTES,
    ): String {
        if (body == null) return ""
        val declaredLen = body.contentLength()
        if (declaredLen > maxBytes) {
            throw IOException(trBi("AI 응답 크기가 허용 한도를 초과했습니다.", "AI response body exceeds maximum allowed size."))
        }
        val source = body.source()
        val buffer = okio.Buffer()
        var total = 0L
        while (true) {
            val read = source.read(buffer, 8192L)
            if (read == -1L) break
            total += read
            if (total > maxBytes) {
                throw IOException(trBi("AI 응답 크기가 허용 한도를 초과했습니다.", "AI response body exceeds maximum allowed size."))
            }
        }
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return buffer.readString(charset)
    }

    internal fun okHttpTransport(http: OkHttpClient): HttpTransport = HttpTransport { req ->
        val validatedUrl = validateEndpointUrl(req.url)
        val client = getOrCreateClient(http, req.connectTimeoutSec, req.readTimeoutSec)
        val builder = Request.Builder().url(validatedUrl)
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
                body = readBoundedResponseBody(res.body),
                retryAfterHeader = res.header("Retry-After"),
            )
        }
    }

    internal class ResponseContentException(message: String) : IOException(message)

    internal class HttpStatusException(
        val code: Int,
        val responseBody: String,
        val retryAfterHeader: String? = null,
        secrets: Collection<String> = emptyList(),
    ) : IOException(
        extractProviderErrorMessage(responseBody)
            ?.let { "HTTP $code: ${redactSensitiveText(it, secrets)}" }
            ?: "AI HTTP $code",
    )
}
