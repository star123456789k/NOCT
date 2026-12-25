package com.prism.music

import com.prism.music.custom.AiConfig
import com.prism.music.custom.AiGateway
import com.prism.music.custom.AiGatewayRequest
import com.prism.music.custom.AiJsonAdapter
import com.prism.music.custom.AiLyricsTranslator
import com.prism.music.custom.AiNormalizedCache
import com.prism.music.custom.AiProviderSlot
import com.prism.music.custom.AiProviderType
import com.prism.music.custom.AiRoutingPolicy
import com.prism.music.custom.AiSecretStore
import com.prism.music.custom.AiSlotStatus
import com.prism.music.custom.AiTaskType
import com.prism.music.custom.AiTier
import com.prism.music.custom.AiTranslationConfigStore
import com.prism.music.custom.LyricsDisplayMode
import com.prism.music.custom.LyricsTranslationPreprocessor
import com.prism.music.custom.Tier0GoogleTranslator
import com.prism.music.data.lyrics.LyricsTranslator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AiGatewayCoreTest {

    @Before
    fun setUp() {
        AiGateway.resetAllHealthForTest()
        AiSecretStore.clearMemoryCache()
    }

    @After
    fun tearDown() {
        AiGateway.resetAllHealthForTest()
        AiSecretStore.clearMemoryCache()
    }

    private class InMemoryBackend(
        initial: Map<String, String> = emptyMap(),
    ) : AiSecretStore.KeyValueBackend {
        val strings = LinkedHashMap<String, String>(initial)
        val booleans = LinkedHashMap<String, Boolean>()
        override fun getString(key: String): String? = strings[key]
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = booleans[key] ?: defaultValue
        override fun putString(key: String, value: String) { strings[key] = value }
        override fun putBoolean(key: String, value: Boolean) { booleans[key] = value }
        override fun remove(key: String) { strings.remove(key) }
    }

    private fun geminiResponseJson(text: String): String {
        val escaped = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        return """{"candidates":[{"content":{"parts":[{"text":"$escaped"}]}}]}"""
    }

    private fun openAiResponseJson(text: String): String {
        val escaped = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        return """{"choices":[{"message":{"content":"$escaped"}}]}"""
    }

    @Test
    fun secretStore_migratesLegacyKeyToPrimarySlotAndHandlesExceptionsSafely() {
        val legacy = InMemoryBackend(mapOf(AiSecretStore.LEGACY_API_KEY_FIELD to "AIza_LEGACY_KEY_123"))
        val secrets = InMemoryBackend()

        val migrated = AiSecretStore.migrateLegacyKeyInternal(
            secretsBackend = secrets,
            legacyBackend = legacy,
            primarySlotId = AiProviderSlot.SLOT_ID_GEMINI,
            encryptFn = { "enc_v1:$it" },
            decryptFn = { it.removePrefix("enc_v1:") },
            isEncryptedFn = { it.startsWith("enc_v1:") },
        )

        assertEquals("AIza_LEGACY_KEY_123", migrated)
        assertNull("Legacy prefs should no longer keep raw api key", legacy.getString(AiSecretStore.LEGACY_API_KEY_FIELD))
        assertEquals("enc_v1:AIza_LEGACY_KEY_123", secrets.getString("slot_api_key_${AiProviderSlot.SLOT_ID_GEMINI}"))

        // Throwing backend must never crash
        val brokenBackend = object : AiSecretStore.KeyValueBackend {
            override fun getString(key: String): String? = throw SecurityException("Keystore locked")
            override fun getBoolean(key: String, defaultValue: Boolean): Boolean = throw SecurityException("Keystore locked")
            override fun putString(key: String, value: String) = throw SecurityException("Keystore locked")
            override fun putBoolean(key: String, value: Boolean) = throw SecurityException("Keystore locked")
            override fun remove(key: String) = throw SecurityException("Keystore locked")
        }
        val safeResult = AiSecretStore.migrateLegacyKeyInternal(
            secretsBackend = brokenBackend,
            legacyBackend = brokenBackend,
            primarySlotId = AiProviderSlot.SLOT_ID_GEMINI,
        )
        assertEquals("", safeResult)
    }

    @Test
    fun slotsAndRoutingPolicy_roundTripJsonSerialization() {
        val defaults = AiProviderSlot.defaultSlots()
        assertEquals(2, defaults.size)
        assertEquals(AiProviderSlot.SLOT_ID_GEMINI, defaults[0].id)
        assertEquals(AiProviderSlot.SLOT_ID_OPENAI, defaults[1].id)
        assertEquals(AiProviderType.OPENAI_COMPATIBLE, defaults[1].providerType)
        assertFalse(defaults[1].label.contains("Groq", ignoreCase = true))
        assertFalse(defaults[1].label.contains("OpenRouter", ignoreCase = true))

        val encoded = AiTranslationConfigStore.serializeSlotsJson(defaults)
        val decoded = AiTranslationConfigStore.parseSlotsJson(encoded)
        assertEquals(defaults, decoded)

        val policy = AiRoutingPolicy(
            tier1PreferredSlotId = AiProviderSlot.SLOT_ID_OPENAI,
            tier2PreferredSlotId = AiProviderSlot.SLOT_ID_GEMINI,
            japaneseLyricsPreferredSlotId = AiProviderSlot.SLOT_ID_GEMINI,
        )
        assertEquals(policy, AiTranslationConfigStore.parseRoutingPolicyJson(AiTranslationConfigStore.serializeRoutingPolicyJson(policy)))

        // Legacy 3-slot JSON consolidates cleanly into 2 slots preserving the keyed OpenAI-compatible slot
        val legacyJson = """
            [
              {"id":"slot_gemini","label":"Google Gemini","providerType":"GEMINI","enabled":true,"endpoint":"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent","tier1Model":"gemini-2.5-flash-lite","tier2Model":"gemini-2.5-flash","fallbackModels":["gemini-2.5-flash"]},
              {"id":"slot_groq","label":"Groq","providerType":"GROQ","enabled":true,"endpoint":"https://api.example.com/v1/chat/completions","tier1Model":"custom-fast","tier2Model":"custom-pro","fallbackModels":["custom-pro"]},
              {"id":"slot_openrouter","label":"OpenRouter / Custom","providerType":"OPENROUTER","enabled":true,"endpoint":"https://openrouter.ai/api/v1/chat/completions","tier1Model":"google/gemini-2.5-flash-lite","tier2Model":"google/gemini-2.5-flash","fallbackModels":[]}
            ]
        """.trimIndent()
        val parsedLegacy = AiTranslationConfigStore.parseSlotsJson(legacyJson)
        val (consolidated, sourceKeyId) = AiTranslationConfigStore.consolidateLegacySlots(
            slots = parsedLegacy,
            hasKey = { it == "slot_groq" },
            preferredSlotId = "slot_groq",
        )
        assertEquals(2, consolidated.size)
        assertEquals(AiProviderSlot.SLOT_ID_OPENAI, consolidated[1].id)
        assertEquals(AiProviderType.OPENAI_COMPATIBLE, consolidated[1].providerType)
        assertEquals("https://api.example.com/v1/chat/completions", consolidated[1].endpoint)
        assertEquals("custom-fast", consolidated[1].tier1Model)
        assertEquals("slot_groq", sourceKeyId)

        val remappedPolicy = AiTranslationConfigStore.normalizeRoutingPolicy(
            AiRoutingPolicy(tier1PreferredSlotId = "slot_groq", tier2PreferredSlotId = "slot_openrouter"),
            hasOpenAiKey = true,
        )
        assertEquals(AiProviderSlot.SLOT_ID_OPENAI, remappedPolicy.tier1PreferredSlotId)
        assertEquals(AiProviderSlot.SLOT_ID_OPENAI, remappedPolicy.tier2PreferredSlotId)
    }

    @Test
    fun geminiAuth_neverIncludesKeyQueryParamAndUsesHeaderOnly() = runBlocking {
        val builtUrl = AiLyricsTranslator.buildGeminiUrl(
            endpoint = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key=LEAKED&alt=json",
            model = "gemini-2.5-flash-lite",
            apiKey = "SECRET_API_KEY",
        )
        assertFalse("Gemini URL must never contain key=", builtUrl.contains("key="))
        assertTrue(builtUrl.contains("gemini-2.5-flash-lite:generateContent"))
        assertTrue(builtUrl.contains("alt=json"))

        val slot = AiProviderSlot.defaultSlots().first()
        var capturedReq: AiGateway.TransportRequest? = null
        val resp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "sys",
                userPrompt = "usr",
            ),
            slots = listOf(slot),
            apiKeysBySlotId = mapOf(slot.id to "SECRET_HEADER_KEY"),
            policy = AiRoutingPolicy(),
            transport = AiGateway.HttpTransport { req ->
                capturedReq = req
                AiGateway.TransportResponse(200, geminiResponseJson("""{"0":"안녕"}"""))
            },
        )
        assertNotNull(capturedReq)
        assertFalse(capturedReq!!.url.contains("key="))
        assertEquals("SECRET_HEADER_KEY", capturedReq!!.headers["x-goog-api-key"])
        assertEquals(AiGateway.CONNECT_TIMEOUT_SEC, capturedReq!!.connectTimeoutSec)
        assertEquals(AiGateway.TIER1_READ_TIMEOUT_SEC, capturedReq!!.readTimeoutSec)
        assertEquals("""{"0":"안녕"}""", resp.text)
    }

    @Test
    fun preprocessor_lineLevelForeignDetection_mixedLineWhole_andChorusDedup() {
        // Pure Korean song -> skip API (0 foreign lines)
        val pureKo = listOf("밤하늘의 별을 따서", "너에게 줄게", "사랑해")
        val purePrepared = LyricsTranslationPreprocessor.prepare(pureKo, "ko", LyricsDisplayMode.TRANSLATION)
        assertTrue(purePrepared.skipApi)

        // Mostly Korean song with 1 mixed Ko/En line & repeated chorus with extra spaces -> do NOT skip
        val mixedSong = listOf(
            "오늘 밤도 달빛 아래",
            "너와 함께 걷는 Midnight sky",
            "  Fly   me to the moon  ",
            "다시 돌아올게",
            "Fly me to the moon",
            "Oh, oh, oh",
        )
        val prepared = LyricsTranslationPreprocessor.prepare(mixedSong, "ko", LyricsDisplayMode.TRANSLATION)
        assertFalse(prepared.skipApi)
        assertEquals(2, prepared.uniqueLines.size)
        // First-appearance order preserved
        assertEquals("너와 함께 걷는 Midnight sky", prepared.uniqueLines[0].text)
        assertEquals(listOf(1), prepared.uniqueLines[0].originalIndices)
        assertEquals("Fly   me to the moon", prepared.uniqueLines[1].text)
        assertEquals(listOf(2, 4), prepared.uniqueLines[1].originalIndices)

        // Expand back onto original 6-line timeline with zero line drift
        val parsed = mapOf(
            0 to AiLyricsTranslator.TranslatedLineEntry("너와 함께 걷는 한밤중의 하늘"),
            1 to AiLyricsTranslator.TranslatedLineEntry("나를 달로 데려가 줘"),
        )
        val (expanded, readings) = LyricsTranslationPreprocessor.expandToTimeline(prepared, parsed, mixedSong)
        assertEquals(6, expanded.size)
        assertNull(expanded[0])
        assertEquals("너와 함께 걷는 한밤중의 하늘", expanded[1])
        assertEquals("나를 달로 데려가 줘", expanded[2])
        assertNull(expanded[3])
        assertEquals("나를 달로 데려가 줘", expanded[4])
        assertNull(expanded[5])
        assertTrue(readings.isEmpty())
    }

    @Test
    fun preprocessor_readingKoRequestedOnlyForPronunciationModeWithNonLatinAndKoreanTarget() {
        val jpLyrics = listOf("君の瞳に恋してる", "Dancing tonight")
        val enLyrics = listOf("Dancing in the moonlight", "Hold me close")

        assertTrue(
            LyricsTranslationPreprocessor.shouldRequestReadingKo(
                LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION, "ko", jpLyrics,
            ),
        )
        assertFalse(
            "English pop songs must NOT request reading_ko even in pronunciation mode",
            LyricsTranslationPreprocessor.shouldRequestReadingKo(
                LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION, "ko", enLyrics,
            ),
        )
        assertFalse(
            "Standard translation mode must NOT request reading_ko",
            LyricsTranslationPreprocessor.shouldRequestReadingKo(
                LyricsDisplayMode.TRANSLATION, "ko", jpLyrics,
            ),
        )
        assertFalse(
            "Non-Korean target must NOT request reading_ko",
            LyricsTranslationPreprocessor.shouldRequestReadingKo(
                LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION, "en", jpLyrics,
            ),
        )
        assertTrue(LyricsTranslationPreprocessor.detectJapaneseLyrics(jpLyrics))
        assertFalse(LyricsTranslationPreprocessor.detectJapaneseLyrics(enLyrics))
    }

    @Test
    fun jsonAdapter_stripsMarkdownAndProse_recoversCompactMapsAndLegacyArrays() {
        val fencedSimpleMap = """
            Here is your translation:
            ```json
            {"0": "달빛 아래 춤춰", "1": "나를 안아줘"}
            ```
            Hope you enjoy!
        """.trimIndent()
        val simple = AiJsonAdapter.parseIndexedTranslations(fencedSimpleMap, 2)
        assertEquals("달빛 아래 춤춰", simple[0]?.translation)
        assertNull(simple[0]?.readingKo)
        assertEquals("나를 안아줘", simple[1]?.translation)

        val readingPairMap = """
            ```json
            {"0": ["너의 눈동자", "키미노 히토미"], "1": ["안녕", ""]}
            ```
        """.trimIndent()
        val pairs = AiJsonAdapter.parseIndexedTranslations(readingPairMap, 2)
        assertEquals("너의 눈동자", pairs[0]?.translation)
        assertEquals("키미노 히토미", pairs[0]?.readingKo)
        assertEquals("안녕", pairs[1]?.translation)
        assertNull(pairs[1]?.readingKo)

        val legacyArray = """Sure! [{"id": 0, "t": "미러 튠", "reading_ko": "미러 튠"}, {"id": 1, "t": "밤의 거리"}]"""
        val legacy = AiJsonAdapter.parseIndexedTranslations(legacyArray, 2)
        assertEquals("미러 튠", legacy[0]?.translation)
        assertEquals("미러 튠", legacy[0]?.readingKo)
        assertEquals("밤의 거리", legacy[1]?.translation)
    }

    @Test
    fun gateway_coalescesConcurrentCallsAndIsolatesCallerCancellation() = runBlocking {
        val slot = AiProviderSlot.defaultSlots().first()
        val callCount = AtomicInteger(0)
        val enteredLatch = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)

        val transport = AiGateway.HttpTransport {
            callCount.incrementAndGet()
            enteredLatch.countDown()
            releaseLatch.await(5, TimeUnit.SECONDS)
            AiGateway.TransportResponse(200, geminiResponseJson("""{"0":"병합 성공"}"""))
        }

        val req = AiGatewayRequest(
            taskType = AiTaskType.LYRICS_TRANSLATE,
            dedupKey = "song_123_coalesce",
            systemPrompt = "sys",
            userPrompt = "usr",
        )

        val caller1 = launch(kotlinx.coroutines.Dispatchers.Default) {
            try {
                AiGateway.execute(req, listOf(slot), mapOf(slot.id to "k1"), AiRoutingPolicy(), transport)
            } catch (_: CancellationException) {
                // Expected when caller1 screen navigates away
            }
        }
        val caller2 = async(kotlinx.coroutines.Dispatchers.Default) {
            AiGateway.execute(req, listOf(slot), mapOf(slot.id to "k1"), AiRoutingPolicy(), transport)
        }
        val caller3 = async(kotlinx.coroutines.Dispatchers.Default) {
            AiGateway.execute(req, listOf(slot), mapOf(slot.id to "k1"), AiRoutingPolicy(), transport)
        }

        assertTrue("Transport should start executing", enteredLatch.await(5, TimeUnit.SECONDS))
        // Caller 1 leaves screen -> must NOT cancel shared applicationScope Deferred
        caller1.cancelAndJoin()
        delay(50)
        releaseLatch.countDown()

        val r2 = caller2.await()
        val r3 = caller3.await()
        assertEquals(1, callCount.get())
        assertEquals("""{"0":"병합 성공"}""", r2.text)
        assertEquals("""{"0":"병합 성공"}""", r3.text)
    }

    @Test
    fun gateway_thinkingBudget400AutoRetry_andGemmaPayloadFlattening() = runBlocking {
        val geminiSlot = AiProviderSlot(
            id = AiProviderSlot.SLOT_ID_GEMINI,
            label = "Gemini",
            providerType = AiProviderType.GEMINI,
            enabled = true,
            endpoint = AiConfig.DEFAULT_GEMINI_ENDPOINT,
            tier1Model = "gemini-2.5-flash-lite",
            tier2Model = "gemini-2.5-flash",
            fallbackModels = listOf("gemma-3-27b-it"),
        )

        val seenBodies = mutableListOf<String>()
        val resp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "SYSTEM_RULES",
                userPrompt = "USER_LYRICS",
            ),
            slots = listOf(geminiSlot),
            apiKeysBySlotId = mapOf(geminiSlot.id to "k-gem"),
            policy = AiRoutingPolicy(tier1PreferredSlotId = geminiSlot.id),
            transport = AiGateway.HttpTransport { req ->
                seenBodies.add(req.bodyJson)
                if (seenBodies.size == 1) {
                    // 1st attempt includes thinkingBudget:0 -> simulate 400
                    AiGateway.TransportResponse(400, """{"error":"thinkingConfig unsupported"}""")
                } else {
                    AiGateway.TransportResponse(200, geminiResponseJson("""{"0":"재시도 성공"}"""))
                }
            },
        )
        assertEquals(2, seenBodies.size)
        assertTrue("1st attempt should include thinkingBudget", seenBodies[0].contains("thinkingBudget"))
        assertFalse("2nd retry should strip thinkingConfig", seenBodies[1].contains("thinkingBudget"))
        assertEquals("""{"0":"재시도 성공"}""", resp.text)

        // Gemma payload must omit responseMimeType and flatten systemInstruction into contents[0]
        val gemmaPayload = AiGateway.buildGeminiPayloadJson(
            model = "gemma-3-27b-it",
            systemPrompt = "SYSTEM_PROMPT",
            userPrompt = "USER_TEXT",
            actualTier = AiTier.TIER_1,
            responseMimeType = "application/json",
            temperature = 0.2,
            maxOutputTokens = 1024,
            includeThinkingBudgetZero = true,
        )
        assertFalse("Gemma payload must not contain responseMimeType", gemmaPayload.contains("responseMimeType"))
        assertFalse("Gemma payload must not contain systemInstruction", gemmaPayload.contains("systemInstruction"))
        assertFalse("Gemma payload must not contain thinkingConfig", gemmaPayload.contains("thinkingConfig"))
        assertTrue("Gemma payload must flatten system prompt into user text", gemmaPayload.contains("SYSTEM_PROMPT\\n\\nUSER_TEXT"))
    }

    @Test
    fun gateway_languageRoutingAndTier2TimeoutAndDowngradeFlag() = runBlocking {
        val slots = AiProviderSlot.defaultSlots() // Gemini + OpenAI-Compatible
        val keys = mapOf(
            AiProviderSlot.SLOT_ID_GEMINI to "k-gemini",
            AiProviderSlot.SLOT_ID_OPENAI to "k-openai",
        )
        val policy = AiRoutingPolicy(
            tier1PreferredSlotId = AiProviderSlot.SLOT_ID_OPENAI,
            tier2PreferredSlotId = AiProviderSlot.SLOT_ID_GEMINI,
            japaneseLyricsPreferredSlotId = AiProviderSlot.SLOT_ID_GEMINI,
        )

        // 1) English lyrics (Tier 1) -> OpenAI-Compatible first, 20s timeout
        var seenReadTimeout = -1L
        val enResp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "sys",
                userPrompt = "en",
                preferJapaneseGemini = false,
            ),
            slots = slots,
            apiKeysBySlotId = keys,
            policy = policy,
            transport = AiGateway.HttpTransport { req ->
                seenReadTimeout = req.readTimeoutSec
                AiGateway.TransportResponse(200, openAiResponseJson("""{"0":"영어"}"""))
            },
        )
        assertEquals(AiProviderSlot.SLOT_ID_OPENAI, enResp.slotId)
        assertEquals(20L, seenReadTimeout)

        // 2) Japanese lyrics (Tier 1) -> Gemini first
        val jpResp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "sys",
                userPrompt = "jp",
                preferJapaneseGemini = true,
            ),
            slots = slots,
            apiKeysBySlotId = keys,
            policy = policy,
            transport = AiGateway.HttpTransport {
                AiGateway.TransportResponse(200, geminiResponseJson("""{"0":"일본어"}"""))
            },
        )
        assertEquals(AiProviderSlot.SLOT_ID_GEMINI, jpResp.slotId)

        // 3) Tier 2 deep analysis: 45s timeout, 404 on tier2 model -> falls back to tier1 model with downgraded=true
        var tier2ReadTimeout = -1L
        val analysisResp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.SONG_ANALYSIS,
                systemPrompt = "sys",
                userPrompt = "lyrics",
            ),
            slots = slots,
            apiKeysBySlotId = keys,
            policy = policy,
            transport = AiGateway.HttpTransport { req ->
                tier2ReadTimeout = req.readTimeoutSec
                if (req.url.contains(AiProviderSlot.DEFAULT_GEMINI_TIER2_MODEL)) {
                    AiGateway.TransportResponse(404, """{"error":"model not found"}""")
                } else {
                    AiGateway.TransportResponse(200, geminiResponseJson("""{"oneLineSummary":"ok"}"""))
                }
            },
        )
        assertEquals(45L, tier2ReadTimeout)
        assertTrue(analysisResp.downgraded)
        assertEquals(AiTier.TIER_1, analysisResp.actualTier)
        assertTrue(
            AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_GEMINI]
                ?.skippedModels
                ?.contains(AiProviderSlot.DEFAULT_GEMINI_TIER2_MODEL) == true,
        )
    }

    @Test
    fun gateway_circuitBreaker_429_401_5xx_halfOpen_andResetSlotHealth() = runBlocking {
        var now = 1_000_000L
        AiGateway.clockMs = { now }

        val slots = AiProviderSlot.defaultSlots()
        val keys = mapOf(
            AiProviderSlot.SLOT_ID_GEMINI to "k-gem",
            AiProviderSlot.SLOT_ID_OPENAI to "k-openai",
        )
        val policy = AiRoutingPolicy(tier1PreferredSlotId = AiProviderSlot.SLOT_ID_GEMINI)

        // 429 with daily/quota -> 30 min cooldown + immediate failover to OpenAI-Compatible
        val r1 = AiGateway.execute(
            request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
            slots = slots,
            apiKeysBySlotId = keys,
            policy = policy,
            transport = AiGateway.HttpTransport { req ->
                if (req.url.contains("googleapis")) {
                    AiGateway.TransportResponse(429, "Daily RPD quota exceeded")
                } else {
                    AiGateway.TransportResponse(200, openAiResponseJson("""{"theme":"RAIN"}"""))
                }
            },
        )
        assertEquals(AiProviderSlot.SLOT_ID_OPENAI, r1.slotId)
        val gemHealth = AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_GEMINI]!!
        assertEquals(AiSlotStatus.COOLDOWN, gemHealth.status)
        assertEquals(now + AiGateway.COOLDOWN_RATE_LIMIT_DAILY_MS, gemHealth.cooldownUntilMs)

        // 429 with Retry-After header takes top priority
        assertEquals(90_000L, AiGateway.computeRateLimitCooldownMs("90", "Daily quota exceeded", now))
        // 429 without header or daily token -> 60s
        assertEquals(60_000L, AiGateway.computeRateLimitCooldownMs(null, "Too many requests", now))

        // Reset slot health clears cooldown/KEY_ERROR/404 skips immediately
        AiGateway.resetSlotHealth(AiProviderSlot.SLOT_ID_GEMINI)
        assertEquals(AiSlotStatus.HEALTHY, AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_GEMINI]!!.status)

        // 401 marks KEY_ERROR and moves to next slot
        val r2 = AiGateway.execute(
            request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
            slots = slots,
            apiKeysBySlotId = keys,
            policy = policy,
            transport = AiGateway.HttpTransport { req ->
                if (req.url.contains("googleapis")) {
                    AiGateway.TransportResponse(401, "Invalid API key")
                } else {
                    AiGateway.TransportResponse(200, openAiResponseJson("""{"theme":"NIGHT"}"""))
                }
            },
        )
        assertEquals(AiProviderSlot.SLOT_ID_OPENAI, r2.slotId)
        assertEquals(AiSlotStatus.KEY_ERROR, AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_GEMINI]!!.status)

        // Reset Gemini & test 2 consecutive 5xx/timeouts triggering short cooldown + Half-Open probe when all cooling
        AiGateway.resetSlotHealth(AiProviderSlot.SLOT_ID_GEMINI)
        AiGateway.resetSlotHealth(AiProviderSlot.SLOT_ID_OPENAI)

        // Two consecutive timeouts on Gemini -> enters 30s cooldown while OpenAI-Compatible succeeds
        repeat(2) {
            AiGateway.execute(
                request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
                slots = slots,
                apiKeysBySlotId = keys,
                policy = policy,
                transport = AiGateway.HttpTransport { req ->
                    if (req.url.contains("googleapis")) throw SocketTimeoutException("read timed out")
                    AiGateway.TransportResponse(200, openAiResponseJson("""{"theme":"SUNSET"}"""))
                },
            )
        }
        val gemAfter2 = AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_GEMINI]!!
        assertEquals(AiSlotStatus.COOLDOWN, gemAfter2.status)
        assertEquals(now + AiGateway.COOLDOWN_SERVER_2X_MS, gemAfter2.cooldownUntilMs)

        // Put Groq into a longer 60s cooldown via 429 -> now BOTH are in cooldown; Gemini expires sooner -> Half-Open probe picks Gemini!
        runCatching {
            AiGateway.execute(
                request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
                slots = slots,
                apiKeysBySlotId = keys,
                policy = policy,
                transport = AiGateway.HttpTransport {
                    AiGateway.TransportResponse(429, "rate limit")
                },
            )
        }
        assertEquals(AiSlotStatus.COOLDOWN, AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_OPENAI]!!.status)

        now += AiGateway.COOLDOWN_SERVER_2X_MS
        val halfOpenResp = AiGateway.execute(
            request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
            slots = slots,
            apiKeysBySlotId = keys,
            policy = policy,
            transport = AiGateway.HttpTransport { req ->
                assertTrue("Half-Open must probe earliest-expiring slot (Gemini)", req.url.contains("googleapis"))
                AiGateway.TransportResponse(200, geminiResponseJson("""{"theme":"AURORA"}"""))
            },
        )
        assertEquals(AiProviderSlot.SLOT_ID_GEMINI, halfOpenResp.slotId)
        assertEquals(AiSlotStatus.HEALTHY, AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_GEMINI]!!.status)
    }

    @Test
    fun normalizedCache_supersetReuse_andTtlPolicies() {
        val tempDir: File = Files.createTempDirectory("prism_ai_norm_cache_test").toFile()
        try {
            val baseTime = 10_000_000L
            val readingKey = AiNormalizedCache.CacheKey(
                videoId = "vid_jp_01",
                taskType = AiTaskType.LYRICS_TRANSLATE,
                targetLang = "ko",
                lyricsHash = "abc12345",
                includeReading = true,
            )
            val translation = LyricsTranslator.Translation(
                from = "ja",
                to = "ko",
                translations = listOf("너의 눈동자", "밤의 거리"),
                readings = listOf("키미노 히토미", "요루노 마치"),
            )
            AiNormalizedCache.putLyricsTranslation(
                rootDir = tempDir,
                key = readingKey,
                translation = translation,
                refined = false,
                meta = AiNormalizedCache.CacheMetadata("TIER_1", "gemini-2.5-flash-lite", false, baseTime),
            )

            // Superset reuse: includeReading=false hits includeReading=true cache & strips readings
            val plainKey = readingKey.copy(includeReading = false)
            val supersetHit = AiNormalizedCache.getLyricsTranslationWithSuperset(tempDir, plainKey, nowMs = baseTime + 1000L)
            assertNotNull(supersetHit)
            assertTrue(supersetHit!!.second.fromSuperset)
            assertEquals(listOf("너의 눈동자", "밤의 거리"), supersetHit.first.translations)
            assertTrue("Plain mode must strip readings from superset cache", supersetHit.first.readings.isEmpty())

            // Downgraded Tier 2->Tier 1 analysis has 24h TTL
            val analysisKey = AiNormalizedCache.CacheKey(
                videoId = "vid_an_01",
                taskType = AiTaskType.SONG_ANALYSIS,
                targetLang = "ko",
                lyricsHash = "hash1",
            )
            AiNormalizedCache.put(
                rootDir = tempDir,
                key = analysisKey,
                payloadJson = """{"oneLineSummary":"강등 해석"}""",
                meta = AiNormalizedCache.CacheMetadata("TIER_1", "gemini-2.5-flash-lite", downgraded = true, cachedAt = baseTime),
            )
            assertNotNull(
                AiNormalizedCache.get(
                    tempDir, analysisKey,
                    downgradedTtlMs = AiNormalizedCache.DOWNGRADED_ANALYSIS_TTL_MS,
                    nowMs = baseTime + 23L * 3600_000L,
                ),
            )
            assertNull(
                "Downgraded analysis must expire after 24h",
                AiNormalizedCache.get(
                    tempDir, analysisKey,
                    downgradedTtlMs = AiNormalizedCache.DOWNGRADED_ANALYSIS_TTL_MS,
                    nowMs = baseTime + 25L * 3600_000L,
                ),
            )

            // Comment summary has 10-day TTL
            val summaryKey = AiNormalizedCache.CacheKey(
                videoId = "vid_cm_01",
                taskType = AiTaskType.COMMENT_SUMMARY,
                targetLang = "ko",
            )
            AiNormalizedCache.put(
                rootDir = tempDir,
                key = summaryKey,
                payloadJson = """{"summary":"좋은 반응","analyzedCount":40}""",
                meta = AiNormalizedCache.CacheMetadata("TIER_1", "llama-3.1-8b-instant", downgraded = false, cachedAt = baseTime),
            )
            assertNotNull(
                AiNormalizedCache.get(
                    tempDir, summaryKey,
                    ttlMs = AiNormalizedCache.COMMENT_SUMMARY_TTL_MS,
                    nowMs = baseTime + 9L * 24 * 3600_000L,
                ),
            )
            assertNull(
                "Comment summary must expire after 10 days",
                AiNormalizedCache.get(
                    tempDir, summaryKey,
                    ttlMs = AiNormalizedCache.COMMENT_SUMMARY_TTL_MS,
                    nowMs = baseTime + 11L * 24 * 3600_000L,
                ),
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun tier0GoogleTranslator_dictPrimary_gtxLooseRegex_andHalfSplitRecovery() {
        // 1) dict response parser handles both [["trans","src"]] and ["trans"]
        val parsedDict = Tier0GoogleTranslator.parseDictResponse(
            """[["첫번째 댓글","en"],["두번째 댓글","ja"]]""",
            expectedCount = 2,
        )
        assertEquals(listOf("첫번째 댓글", "두번째 댓글"), parsedDict)

        // 2) gtx whitespace-tolerant delimiter regex tolerates injected spaces
        val mangledGtx = "< < < PRISM _ C _ 0 > > >\n첫 번째 번역\n<<< PRISM_C_1 >>>\n두 번째 번역"
        val split = Tier0GoogleTranslator.splitGtxDelimited(mangledGtx, expectedCount = 2)
        assertEquals(listOf("첫 번째 번역", "두 번째 번역"), split)

        // 3) Count mismatch on 4-item gtx fallback triggers recursive half-split down to valid chunks
        val gtxBatchCalls = mutableListOf<Int>()
        val backend = object : Tier0GoogleTranslator.Backend {
            override fun requestDict(texts: List<String>, targetLang: String): List<String>? = null // Force gtx fallback
            override fun requestGtx(text: String, targetLang: String): String {
                val count = Tier0GoogleTranslator.LOOSE_DELIM_REGEX.findAll(text).count()
                gtxBatchCalls.add(count)
                return when (count) {
                    4 -> "<<<PRISM_C_0>>> 망가진 하나로 병합됨" // Only 1 delimiter -> mismatch -> split 2 + 2
                    2 -> {
                        val lines = text.lines().filter { !it.startsWith("<<<PRISM_C_") }
                        "<<< PRISM_C_0 >>>\n번역_${lines[0]}\n<<< PRISM_C_1 >>>\n번역_${lines[1]}"
                    }
                    else -> "번역_$text"
                }
            }
        }
        val result = Tier0GoogleTranslator.translateCommentsBatchWithBackend(
            backend = backend,
            texts = listOf("A", "B", "C", "D"),
            targetLang = "ko",
            batchSize = 12,
        )
        assertEquals(listOf("번역_A", "번역_B", "번역_C", "번역_D"), result)
        assertEquals(listOf(4, 2, 2), gtxBatchCalls)
    }

    @Test
    fun gateway_endpointNormalization_openAiBaseUrl_openRouterAuthProbe_andGeminiModelsPrefix() {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiGateway.buildOpenAiChatEndpointUrl("https://api.openai.com/v1"),
        )
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            AiGateway.buildOpenAiChatEndpointUrl("https://api.groq.com/openai/v1/"),
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiGateway.buildOpenAiChatEndpointUrl("https://api.openai.com/v1/models"),
        )
        assertEquals(
            "https://openrouter.ai/api/v1/auth/key",
            AiGateway.buildOpenAiModelsProbeUrl("https://openrouter.ai/api/v1/chat/completions"),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent",
            AiGateway.buildGeminiEndpointUrl(
                "https://generativelanguage.googleapis.com/v1beta/models",
                "models/gemini-2.5-flash-lite",
            ),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash",
            AiGateway.buildGeminiModelProbeUrl(
                "https://generativelanguage.googleapis.com/v1beta/models",
                "models/gemini-2.5-flash",
            ),
        )
    }

    @Test
    fun gateway_gemini400ApiKeyInvalid_marksKeyErrorAndFailsOverWithoutPoisoningThinkingCache() = runBlocking {
        val slots = AiProviderSlot.defaultSlots()
        val keys = mapOf(
            AiProviderSlot.SLOT_ID_GEMINI to "bad-gemini-key",
            AiProviderSlot.SLOT_ID_OPENAI to "good-openai-key",
        )
        val policy = AiRoutingPolicy(tier1PreferredSlotId = AiProviderSlot.SLOT_ID_GEMINI)
        val geminiCalls = AtomicInteger(0)

        val geminiInvalidBody = """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID"}]}}"""

        val resp = AiGateway.execute(
            request = AiGatewayRequest(AiTaskType.LYRICS_TRANSLATE, "sys", "usr"),
            slots = slots,
            apiKeysBySlotId = keys,
            policy = policy,
            transport = AiGateway.HttpTransport { req ->
                if (req.url.contains("googleapis")) {
                    geminiCalls.incrementAndGet()
                    AiGateway.TransportResponse(400, geminiInvalidBody)
                } else {
                    AiGateway.TransportResponse(200, openAiResponseJson("""{"0":"성공"}"""))
                }
            },
        )

        assertEquals(AiProviderSlot.SLOT_ID_OPENAI, resp.slotId)
        assertEquals(1, geminiCalls.get())
        val gemHealth = AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_GEMINI]!!
        assertEquals(AiSlotStatus.KEY_ERROR, gemHealth.status)
        assertTrue(gemHealth.lastError.orEmpty().contains("API key not valid"))
        assertTrue(
            "Invalid key 400 must not mark gemini-2.5-flash-lite as thinking-unsupported",
            AiGateway.supportsThinkingBudget("gemini-2.5-flash-lite"),
        )

        // Probe must also classify Gemini 400 API_KEY_INVALID as KEY_ERROR
        AiGateway.resetSlotHealth(AiProviderSlot.SLOT_ID_GEMINI)
        val probe = AiGateway.probeSlotConnectionInternal(
            slot = slots[0],
            apiKey = "bad-gemini-key",
            transport = AiGateway.HttpTransport {
                AiGateway.TransportResponse(400, geminiInvalidBody)
            },
        )
        assertFalse(probe.success)
        assertEquals(AiSlotStatus.KEY_ERROR, AiGateway.slotHealthFlow.value[AiProviderSlot.SLOT_ID_GEMINI]!!.status)
    }

    @Test
    fun gateway_openAiCompatibilityRetry_jsonArrayContent_andThinkingBlockStripping() = runBlocking {
        val openAiSlot = AiProviderSlot(
            id = "slot_custom_oai",
            label = "Custom OpenAI",
            providerType = AiProviderType.OPENAI_COMPATIBLE,
            enabled = true,
            endpoint = "https://api.example.com/v1",
            tier1Model = "o3-mini",
            tier2Model = "o3-mini",
        )
        val seenRequests = mutableListOf<AiGateway.TransportRequest>()
        val resp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "sys",
                userPrompt = "usr",
                expectJsonObject = true,
                responseMimeType = "application/json",
            ),
            slots = listOf(openAiSlot),
            apiKeysBySlotId = mapOf(openAiSlot.id to "sk-test"),
            policy = AiRoutingPolicy(tier1PreferredSlotId = openAiSlot.id),
            transport = AiGateway.HttpTransport { req ->
                seenRequests += req
                when (seenRequests.size) {
                    1 -> AiGateway.TransportResponse(
                        400,
                        """{"error":{"message":"Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."}}""",
                    )
                    2 -> AiGateway.TransportResponse(
                        400,
                        """{"error":{"message":"Unsupported value: 'temperature' does not support 0.25 with this model."}}""",
                    )
                    else -> AiGateway.TransportResponse(
                        200,
                        """{"choices":[{"message":{"content":[{"type":"text","text":"<think>reasoning draft</think>\n{\"0\":\"달빛 아래\"}"}]}}]}""",
                    )
                }
            },
        )

        assertEquals(3, seenRequests.size)
        assertEquals("https://api.example.com/v1/chat/completions", seenRequests[0].url)
        assertTrue(seenRequests[0].bodyJson.contains("\"max_tokens\""))
        assertTrue(seenRequests[1].bodyJson.contains("\"max_completion_tokens\""))
        assertFalse(seenRequests[2].bodyJson.contains("\"temperature\""))
        assertEquals("""{"0":"달빛 아래"}""", resp.text)

        val parsed = AiJsonAdapter.parseIndexedTranslations("<think>internal thoughts</think>\n{\"0\":\"안녕\"}", 1)
        assertEquals("안녕", parsed[0]?.translation)
    }

    @Test
    fun gateway_emptyCandidateFallsBackToNextModelInSameSlot() = runBlocking {
        val geminiSlot = AiProviderSlot.defaultSlots().first()
        val triedUrls = mutableListOf<String>()

        val resp = AiGateway.execute(
            request = AiGatewayRequest(AiTaskType.LYRICS_TRANSLATE, "sys", "usr"),
            slots = listOf(geminiSlot),
            apiKeysBySlotId = mapOf(geminiSlot.id to "k-gem"),
            policy = AiRoutingPolicy(tier1PreferredSlotId = geminiSlot.id),
            transport = AiGateway.HttpTransport { req ->
                triedUrls += req.url
                if (triedUrls.size == 1) {
                    AiGateway.TransportResponse(200, """{"candidates":[{"finishReason":"SAFETY"}]}""")
                } else {
                    AiGateway.TransportResponse(200, geminiResponseJson("""{"0":"폴백 성공"}"""))
                }
            },
        )

        assertEquals(2, triedUrls.size)
        assertTrue(triedUrls[0].contains(AiProviderSlot.DEFAULT_GEMINI_TIER1_MODEL))
        assertTrue(triedUrls[1].contains(AiProviderSlot.DEFAULT_GEMINI_TIER2_MODEL))
        assertEquals("""{"0":"폴백 성공"}""", resp.text)
    }

    @Test
    fun lyricsPromptBuilder_includesCustomStyleInstructionsWithTargetLangSubstitution() {
        assertFalse(AiConfig.DEFAULT_PROMPT.contains("""[{"id": 0"""))
        assertFalse(AiConfig.DEFAULT_PROMPT.contains("{count}"))
        assertFalse(AiConfig.isLegacyDefaultPrompt(AiConfig.DEFAULT_PROMPT))
        assertFalse(AiConfig.isLegacyDefaultPrompt("Translate into poetic {target_lang} using gentle polite tone."))

        val legacyArrayPrompt = """
            You are a professional music lyric translator and phonetic transcriber.
            Format: [{"id": 0, "t": "translation of line 0", "reading_ko": "한글 발음 또는 빈 문자열"}]
        """.trimIndent()
        assertTrue(AiConfig.isLegacyDefaultPrompt(legacyArrayPrompt))

        val defaultPrompt = AiLyricsTranslator.buildCompactLyricsSystemPrompt(
            langName = "Korean (한국어)",
            includeReading = false,
            isRepair = false,
            customPrompt = AiConfig.DEFAULT_PROMPT,
        )
        assertFalse(defaultPrompt.contains("USER STYLE INSTRUCTIONS"))
        assertTrue(defaultPrompt.contains("enjambment"))

        val legacySuppressedPrompt = AiLyricsTranslator.buildCompactLyricsSystemPrompt(
            langName = "Korean (한국어)",
            includeReading = true,
            isRepair = false,
            customPrompt = legacyArrayPrompt,
        )
        assertFalse(legacySuppressedPrompt.contains("USER STYLE INSTRUCTIONS"))
        assertTrue(legacySuppressedPrompt.contains("enjambment"))
        assertTrue(legacySuppressedPrompt.contains("reading_ko"))
        assertTrue(legacySuppressedPrompt.contains("Output ONLY a JSON object"))

        val customPrompt = AiLyricsTranslator.buildCompactLyricsSystemPrompt(
            langName = "Korean (한국어)",
            includeReading = false,
            isRepair = false,
            customPrompt = "Translate into poetic {target_lang} using gentle polite tone.",
        )
        assertTrue(customPrompt.contains("USER STYLE INSTRUCTIONS"))
        assertTrue(customPrompt.contains("poetic Korean (한국어) using gentle polite tone."))
        assertTrue(customPrompt.contains("Output ONLY a JSON object"))
    }

    @Test
    fun gateway_http400Hardening_thinkingModels_urlNormalization_sanitization_andRetries() = runBlocking {
        // 1) Thinking budget=0 only enabled on gemini-2.5-flash family (never pro or gemini-3)
        assertTrue(AiGateway.supportsThinkingBudget("gemini-2.5-flash"))
        assertTrue(AiGateway.supportsThinkingBudget("gemini-2.5-flash-lite"))
        assertFalse(AiGateway.supportsThinkingBudget("gemini-2.5-pro"))
        assertFalse(AiGateway.supportsThinkingBudget("gemini-3-flash"))

        // 2) URL normalization handles baked-in Gemini models and bare OpenAI/Gemini hosts
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            AiGateway.buildGeminiEndpointUrl(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent",
                "gemini-2.5-flash",
            ),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent",
            AiGateway.buildGeminiEndpointUrl("https://generativelanguage.googleapis.com", "gemini-2.5-flash-lite"),
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiGateway.buildOpenAiChatEndpointUrl("https://api.openai.com"),
        )

        // 3) Key sanitization & protocol auto-detection
        assertEquals("sk-abc123", AiGateway.sanitizeApiKey("  Bearer sk-abc123\r\n", stripBearerPrefix = true))
        val gemWithOpenAiUrl = AiProviderSlot.defaultSlots()[0].copy(
            endpoint = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        )
        assertFalse(AiGateway.shouldUseGeminiProtocol(gemWithOpenAiUrl))

        // 4) Gemini 400 recovery: systemInstruction -> maxOutputTokens
        val gemSlot = AiProviderSlot.defaultSlots()[0].copy(fallbackModels = emptyList())
        val gemBodies = mutableListOf<String>()
        val gemResp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "Translate to JSON",
                userPrompt = "hello",
                maxOutputTokens = 8192,
            ),
            slots = listOf(gemSlot),
            apiKeysBySlotId = mapOf(gemSlot.id to "AIza-test"),
            policy = AiRoutingPolicy(tier1PreferredSlotId = gemSlot.id),
            transport = AiGateway.HttpTransport { req ->
                gemBodies += req.bodyJson
                when (gemBodies.size) {
                    1 -> AiGateway.TransportResponse(400, """{"error":{"message":"Developer instruction is not enabled for this model"}}""")
                    2 -> AiGateway.TransportResponse(400, """{"error":{"message":"maxOutputTokens exceeds maximum limit"}}""")
                    else -> AiGateway.TransportResponse(200, geminiResponseJson("""{"0":"안녕"}"""))
                }
            },
        )
        assertEquals(3, gemBodies.size)
        assertFalse(gemBodies[1].contains("systemInstruction"))
        assertFalse(gemBodies[2].contains("maxOutputTokens"))
        assertEquals("""{"0":"안녕"}""", gemResp.text)

        // 5) OpenAI-Compatible 400 recovery across 3+ retries (max_tokens too large, system role, temperature, response_format)
        val oaiSlot = AiProviderSlot.defaultSlots()[1].copy(tier1Model = "strict-model", tier2Model = "strict-model")
        val oaiBodies = mutableListOf<String>()
        val oaiResp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "Return valid JSON object.",
                userPrompt = "hello",
                expectJsonObject = true,
                responseMimeType = "application/json",
                maxOutputTokens = 8192,
            ),
            slots = listOf(oaiSlot),
            apiKeysBySlotId = mapOf(oaiSlot.id to "sk-test"),
            policy = AiRoutingPolicy(tier1PreferredSlotId = oaiSlot.id),
            transport = AiGateway.HttpTransport { req ->
                oaiBodies += req.bodyJson
                when (oaiBodies.size) {
                    1 -> AiGateway.TransportResponse(400, """{"error":{"message":"max_tokens is too large: maximum allowed is 4096"}}""")
                    2 -> AiGateway.TransportResponse(400, """{"error":{"message":"system role is not supported"}}""")
                    3 -> AiGateway.TransportResponse(400, """{"error":{"message":"temperature not supported"}}""")
                    4 -> AiGateway.TransportResponse(400, """{"error":{"message":"Failed to generate JSON","code":"json_validate_failed"}}""")
                    else -> AiGateway.TransportResponse(200, openAiResponseJson("""{"0":"완료"}"""))
                }
            },
        )
        assertEquals(5, oaiBodies.size)
        assertFalse(oaiBodies[1].contains("max_tokens"))
        assertFalse(oaiBodies[2].contains("\"role\":\"system\""))
        assertFalse(oaiBodies[3].contains("\"temperature\""))
        assertFalse(oaiBodies[4].contains("response_format"))
        assertEquals("""{"0":"완료"}""", oaiResp.text)

        // 6) response_format skipped when prompt does not mention JSON
        val noJsonBodies = mutableListOf<String>()
        AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "Translate lines",
                userPrompt = "hello",
                expectJsonObject = true,
                responseMimeType = "application/json",
            ),
            slots = listOf(oaiSlot.copy(tier1Model = "fresh-model")),
            apiKeysBySlotId = mapOf(oaiSlot.id to "sk-test"),
            policy = AiRoutingPolicy(tier1PreferredSlotId = oaiSlot.id),
            transport = AiGateway.HttpTransport { req ->
                noJsonBodies += req.bodyJson
                AiGateway.TransportResponse(200, openAiResponseJson("""{"0":"ok"}"""))
            },
        )
        assertFalse(noJsonBodies[0].contains("response_format"))
    }
}

