package com.prism.music

import com.prism.music.custom.AiCircuitBreaker
import com.prism.music.custom.AiConfig
import com.prism.music.custom.AiGateway
import com.prism.music.custom.AiGatewayRequest
import com.prism.music.custom.AiProviderSlot
import com.prism.music.custom.AiProviderType
import com.prism.music.custom.AiRoutingPolicy
import com.prism.music.custom.AiSecretStore
import com.prism.music.custom.AiSlotStatus
import com.prism.music.custom.AiSongAnalyzer
import com.prism.music.custom.AiTaskType
import com.prism.music.custom.AiTier
import com.prism.music.data.Backup
import com.prism.music.data.BackupPart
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
import java.nio.file.Files

class AiPhase2IntegrationTest {

    @Before
    fun setUp() {
        AiGateway.resetAllHealthForTest()
    }

    @After
    fun tearDown() {
        AiGateway.resetAllHealthForTest()
    }

    @Test
    fun probe_geminiUsesGetModelsAndHeaderOnly() {
        val slot = AiProviderSlot(
            id = AiProviderSlot.SLOT_ID_GEMINI,
            label = "Google Gemini",
            providerType = AiProviderType.GEMINI,
            endpoint = AiConfig.DEFAULT_GEMINI_ENDPOINT,
            tier1Model = "gemini-2.5-flash-lite",
            tier2Model = "gemini-2.5-flash",
        )
        var now = 1_700_000_000_000L
        AiGateway.clockMs = { now }

        val recorded = mutableListOf<AiGateway.TransportRequest>()
        val result = AiGateway.probeSlotConnectionInternal(
            slot = slot,
            apiKey = "AIza-test-key",
            transport = AiGateway.HttpTransport { req ->
                recorded += req
                now += 85L
                AiGateway.TransportResponse(200, """{"name":"models/gemini-2.5-flash-lite"}""")
            },
        )

        assertTrue(result.success)
        assertFalse(result.usedFallbackPost)
        assertFalse(result.cooldownPreserved)
        assertEquals(85L, result.latencyMs)
        assertEquals(1, recorded.size)
        assertEquals("GET", recorded[0].method)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite",
            recorded[0].url,
        )
        assertFalse("URL must never contain ?key=", recorded[0].url.contains("key="))
        assertEquals("AIza-test-key", recorded[0].headers["x-goog-api-key"])

        val health = AiCircuitBreaker.healthFlow.value[slot.id]
        assertNotNull(health)
        assertEquals(AiSlotStatus.HEALTHY, health!!.status)
        assertEquals(85L, health.lastLatencyMs)
        assertEquals(0, health.todayCallCount) // 무소모 조회는 일일 호출 수를 늘리지 않음
    }

    @Test
    fun probe_openAiUsesGetModelsAndFallsBackToMaxTokensSixteenOn404Or405() {
        val slot = AiProviderSlot(
            id = AiProviderSlot.SLOT_ID_OPENAI,
            label = "OpenAI-Compatible",
            providerType = AiProviderType.OPENAI_COMPATIBLE,
            endpoint = AiConfig.DEFAULT_OPENAI_ENDPOINT,
            tier1Model = AiConfig.DEFAULT_OPENAI_MODEL,
            tier2Model = AiConfig.DEFAULT_OPENAI_MODEL,
        )
        var now = 1_700_000_000_000L
        AiGateway.clockMs = { now }

        val recorded = mutableListOf<AiGateway.TransportRequest>()
        val result = AiGateway.probeSlotConnectionInternal(
            slot = slot,
            apiKey = "sk_test_123",
            transport = AiGateway.HttpTransport { req ->
                recorded += req
                now += 40L
                if (req.method == "GET") {
                    AiGateway.TransportResponse(405, "Method Not Allowed")
                } else {
                    AiGateway.TransportResponse(200, """{"choices":[{"message":{"content":"ok"}}]}""")
                }
            },
        )

        assertTrue(result.success)
        assertTrue(result.usedFallbackPost)
        assertEquals(2, recorded.size)
        assertEquals("GET", recorded[0].method)
        assertEquals("https://api.openai.com/v1/models", recorded[0].url)
        assertEquals("Bearer sk_test_123", recorded[0].headers["Authorization"])
        assertEquals("POST", recorded[1].method)
        assertEquals(AiConfig.DEFAULT_OPENAI_ENDPOINT, recorded[1].url)
        assertTrue(recorded[1].bodyJson.contains("\"max_tokens\":16"))
    }

    @Test
    fun probe_200OkPreservesExistingActive429CooldownAndUpdatesLatency() = runBlocking {
        val gemini = AiProviderSlot(
            id = AiProviderSlot.SLOT_ID_GEMINI,
            label = "Gemini",
            providerType = AiProviderType.GEMINI,
            endpoint = AiConfig.DEFAULT_GEMINI_ENDPOINT,
            tier1Model = "gemini-2.5-flash-lite",
            tier2Model = "gemini-2.5-flash",
        )
        val openAiSlot = AiProviderSlot(
            id = AiProviderSlot.SLOT_ID_OPENAI,
            label = "OpenAI-Compatible",
            providerType = AiProviderType.OPENAI_COMPATIBLE,
            endpoint = AiConfig.DEFAULT_OPENAI_ENDPOINT,
            tier1Model = AiConfig.DEFAULT_OPENAI_MODEL,
            tier2Model = AiConfig.DEFAULT_OPENAI_MODEL,
        )
        var now = 1_700_000_000_000L
        AiGateway.clockMs = { now }

        // 1) Gemini가 429를 받아 90초 쿨다운 진입, OpenAI 호환으로 Failover 성공
        AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.MOOD_CLASSIFY,
                systemPrompt = "sys",
                userPrompt = "user",
            ),
            slots = listOf(gemini, openAiSlot),
            apiKeysBySlotId = mapOf(gemini.id to "gem-key", openAiSlot.id to "openai-key"),
            policy = AiRoutingPolicy(tier1PreferredSlotId = gemini.id),
            transport = AiGateway.HttpTransport { req ->
                now += 50L
                if (req.url.contains("googleapis")) {
                    AiGateway.TransportResponse(429, "rate limit", retryAfterHeader = "90")
                } else {
                    AiGateway.TransportResponse(200, """{"choices":[{"message":{"content":"{\"mood\":\"CALM\"}"}}]}""")
                }
            },
        )

        val coolingBefore = AiCircuitBreaker.getHealth(gemini.id)
        assertEquals(AiSlotStatus.COOLDOWN, coolingBefore.status)
        val originalCooldownUntil = coolingBefore.cooldownUntilMs
        assertTrue(originalCooldownUntil > now)

        // 2) 쿨다운 도중 무소모 연결 테스트 수행 -> 200 OK 반환
        now += 5_000L
        val probe = AiGateway.probeSlotConnectionInternal(
            slot = gemini,
            apiKey = "gem-key",
            transport = AiGateway.HttpTransport {
                now += 120L
                AiGateway.TransportResponse(200, """{"name":"models/gemini-2.5-flash-lite"}""")
            },
        )

        assertTrue(probe.success)
        assertTrue(probe.cooldownPreserved)
        assertEquals(120L, probe.latencyMs)

        // 기존 429 쿨다운 상태와 만료 시각이 덮어쓰기 되지 않고 그대로 유지되어야 함
        val coolingAfter = AiCircuitBreaker.getHealth(gemini.id)
        assertEquals(AiSlotStatus.COOLDOWN, coolingAfter.status)
        assertEquals(originalCooldownUntil, coolingAfter.cooldownUntilMs)
        assertEquals(120L, coolingAfter.lastLatencyMs)
        assertTrue(coolingAfter.lastVerifiedAtMs > 0L)

        // 3) 사용자가 '쿨다운 해제' 클릭 시 즉시 HEALTHY 복귀
        AiCircuitBreaker.clearCooldown(gemini.id)
        val cleared = AiCircuitBreaker.getHealth(gemini.id)
        assertEquals(AiSlotStatus.HEALTHY, cleared.status)
        assertEquals(0L, cleared.cooldownUntilMs)
    }

    @Test
    fun backup_excludesAiSecretsByDefaultAndIncludesOnlyWhenOptedIn() {
        // Backup.PREFS_PARTS에 star_ai_secrets_prefs가 명시적 null로 등록되어야 함
        assertNull(Backup.prefsPart(AiSecretStore.SECRETS_PREFS_NAME))

        val tempRoot = Files.createTempDirectory("prism_backup_test_").toFile()
        try {
            val sharedPrefs = File(tempRoot, "shared_prefs").apply { mkdirs() }
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val customPref = File(sharedPrefs, "star_ai_translation_prefs.xml").apply { writeText("<map/>") }
            val secretPref = File(sharedPrefs, "${AiSecretStore.SECRETS_PREFS_NAME}.xml").apply { writeText("<map/>") }

            val allParts = BackupPart.entries.toSet()
            val defaultFiles = Backup.filesToBackUp(tempRoot, filesDir, allParts, includeAiApiKeys = false)
            assertTrue("Normal AI config pref should be backed up", defaultFiles.any { it.name == customPref.name })
            assertFalse("AI secrets pref must be excluded by default", defaultFiles.any { it.name == secretPref.name })

            val optInFiles = Backup.filesToBackUp(tempRoot, filesDir, allParts, includeAiApiKeys = true)
            assertTrue("AI secrets pref should be included when user opts in", optInFiles.any { it.name == secretPref.name })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun songAnalysisResult_propagatesDowngradedFlag() = runBlocking {
        val slot = AiProviderSlot(
            id = AiProviderSlot.SLOT_ID_GEMINI,
            label = "Gemini",
            providerType = AiProviderType.GEMINI,
            endpoint = AiConfig.DEFAULT_GEMINI_ENDPOINT,
            tier1Model = "gemini-2.5-flash-lite",
            tier2Model = "gemini-2.5-flash",
        )
        // Tier 2 모델 404 시 Tier 1 경량 모델로 자동 강등되어 downgraded == true 반환
        val gwRes = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.SONG_ANALYSIS,
                systemPrompt = "sys",
                userPrompt = "lyrics",
                tierOverride = AiTier.TIER_2,
            ),
            slots = listOf(slot),
            apiKeysBySlotId = mapOf(slot.id to "gem-key"),
            policy = AiRoutingPolicy(tier2PreferredSlotId = slot.id),
            transport = AiGateway.HttpTransport { req ->
                if (req.url.contains("gemini-2.5-flash:")) {
                    AiGateway.TransportResponse(404, "not found")
                } else {
                    AiGateway.TransportResponse(
                        200,
                        """{"candidates":[{"content":{"parts":[{"text":"{\"oneLineSummary\":\"요약\"}"}]}}]}""",
                    )
                }
            },
        )
        assertTrue(gwRes.downgraded)
        assertEquals(AiTier.TIER_1, gwRes.actualTier)

        val downgradedResult = com.prism.music.custom.SongAnalysisResult(
            oneLineSummary = "요약",
            moodKeywords = listOf("감성"),
            backgroundAndTheme = "배경",
            sections = emptyList(),
            modelLabel = "${gwRes.providerType.label} · ${gwRes.modelName}",
            downgraded = gwRes.downgraded,
        )
        assertTrue(downgradedResult.downgraded)
        val refreshedResult = downgradedResult.copy(downgraded = false)
        assertFalse(refreshedResult.downgraded)
    }

    @Test
    fun portableAiSecrets_roundTripWithPassphraseAndRejectsWrongPassphrase() {
        val secrets = mapOf(
            AiProviderSlot.SLOT_ID_GEMINI to "AIza-cross-device-123",
            AiProviderSlot.SLOT_ID_OPENAI to "sk-cross-device-456",
            "__proxy_password__" to "s3cr3t-proxy",
        )
        val blob1 = AiSecretStore.serializePortableSecrets(secrets, "StrongPass!23")
        val blob2 = AiSecretStore.serializePortableSecrets(secrets, "StrongPass!23")
        assertTrue(blob1.startsWith("pbkdf2_v1:"))
        assertFalse("Each export must use a fresh random salt & IV", blob1 == blob2)
        assertFalse("Plaintext secrets must not appear in encrypted blob", blob1.contains("AIza-cross-device-123"))

        val restored = AiSecretStore.deserializePortableSecrets(blob1, "StrongPass!23")
        assertEquals(secrets, restored)

        assertNull("Wrong passphrase must fail authentication cleanly", AiSecretStore.deserializePortableSecrets(blob1, "WrongPass!23"))
        assertNull("Empty passphrase must fail cleanly", AiSecretStore.deserializePortableSecrets(blob1, ""))
    }

    @Test
    fun artworkProvider_strictHostAllowlistBlocksLookalikeDomainsAndUserInfo() {
        assertTrue(com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("https://lh3.googleusercontent.com/abc=w544-h544"))
        assertTrue(com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("https://yt3.ggpht.com/avatar"))
        assertTrue(com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("https://i.ytimg.com/vi/abc/hqdefault.jpg"))
        assertTrue(com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("https://music.youtube.com/image/mixart?r=1"))

        assertFalse(
            "Lookalike suffix domain must be rejected",
            com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("https://evil-ytimg.com/steal.jpg"),
        )
        assertFalse(
            "Lookalike googleusercontent suffix must be rejected",
            com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("https://attacker-googleusercontent.com/a.jpg"),
        )
        assertFalse(
            "Embedded userInfo bypass must be rejected",
            com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("https://i.ytimg.com@evil.com/steal.jpg"),
        )
        assertFalse(
            "Non-HTTPS artwork URL must be rejected",
            com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("http://i.ytimg.com/vi/abc/hqdefault.jpg"),
        )
        assertFalse(
            "Non-image YouTube path or traversal must be rejected",
            com.prism.music.playback.ArtworkProvider.isAllowedArtworkUrl("https://music.youtube.com/image/../secret"),
        )
    }

    @Test
    fun customAppIconHelper_skipsNoOpComponentStateChanges() {
        val defaultState = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val enabledState = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val disabledState = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED

        // Clean install defaults: .MainActivity (defaultEnabled=true) and other aliases (defaultEnabled=false) require 0 IPC calls
        assertFalse(com.prism.music.custom.CustomAppIconHelper.needsComponentStateChange(defaultState, wantEnabled = true, defaultEnabledInManifest = true))
        assertFalse(com.prism.music.custom.CustomAppIconHelper.needsComponentStateChange(defaultState, wantEnabled = false, defaultEnabledInManifest = false))
        assertFalse(com.prism.music.custom.CustomAppIconHelper.needsComponentStateChange(enabledState, wantEnabled = true, defaultEnabledInManifest = false))
        assertFalse(com.prism.music.custom.CustomAppIconHelper.needsComponentStateChange(disabledState, wantEnabled = false, defaultEnabledInManifest = true))

        // Actual transitions still execute
        assertTrue(com.prism.music.custom.CustomAppIconHelper.needsComponentStateChange(defaultState, wantEnabled = false, defaultEnabledInManifest = true))
        assertTrue(com.prism.music.custom.CustomAppIconHelper.needsComponentStateChange(defaultState, wantEnabled = true, defaultEnabledInManifest = false))
        assertTrue(com.prism.music.custom.CustomAppIconHelper.needsComponentStateChange(disabledState, wantEnabled = true, defaultEnabledInManifest = true))
        assertTrue(com.prism.music.custom.CustomAppIconHelper.needsComponentStateChange(enabledState, wantEnabled = false, defaultEnabledInManifest = false))
    }
}
