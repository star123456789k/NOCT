package com.prism.music

import com.prism.music.custom.AiGateway
import com.prism.music.custom.AiGatewayRequest
import com.prism.music.custom.AiProviderSlot
import com.prism.music.custom.AiProviderType
import com.prism.music.custom.AiRoutingPolicy
import com.prism.music.custom.AiSecretStore
import com.prism.music.custom.AiTaskType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class FinalAuditFixesTest {

    @Before
    fun setUp() {
        AiGateway.resetAllHealthForTest()
        AiSecretStore.clearMemoryCache()
        AiSecretStore.setKeystoreFallbackForTest(false)
    }

    @After
    fun tearDown() {
        AiGateway.resetAllHealthForTest()
        AiSecretStore.clearMemoryCache()
        AiSecretStore.setKeystoreFallbackForTest(false)
    }

    private fun repoRoot(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        return when {
            File(cwd, "app/src/main").isDirectory -> cwd
            File(cwd, "src/main").isDirectory -> cwd.parentFile ?: cwd
            else -> cwd
        }
    }

    private fun readRepoFile(path: String): String = File(repoRoot(), path).readText()

    private class InMemoryBackend : AiSecretStore.KeyValueBackend {
        val strings = LinkedHashMap<String, String>()
        val booleans = LinkedHashMap<String, Boolean>()
        override fun getString(key: String): String? = strings[key]
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = booleans[key] ?: defaultValue
        override fun putString(key: String, value: String) { strings[key] = value }
        override fun putBoolean(key: String, value: Boolean) { booleans[key] = value }
        override fun remove(key: String) { strings.remove(key) }
    }

    @Test
    fun gateway_invalidEndpointUrlFailsOverToNextSlot() = runBlocking {
        val badSlot = AiProviderSlot(
            id = "slot_bad_url",
            label = "Bad URL",
            providerType = AiProviderType.OPENAI_COMPATIBLE,
            enabled = true,
            endpoint = "not-a-valid-url",
            tier1Model = "gpt-4o-mini",
            tier2Model = "gpt-4o-mini",
        )
        val goodSlot = AiProviderSlot(
            id = "slot_good",
            label = "Good OpenAI",
            providerType = AiProviderType.OPENAI_COMPATIBLE,
            enabled = true,
            endpoint = "https://api.example.com/v1",
            tier1Model = "gpt-4o-mini",
            tier2Model = "gpt-4o-mini",
        )
        val seenUrls = mutableListOf<String>()
        val resp = AiGateway.execute(
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = "sys",
                userPrompt = "usr",
            ),
            slots = listOf(badSlot, goodSlot),
            apiKeysBySlotId = mapOf(
                badSlot.id to "sk-bad",
                goodSlot.id to "sk-good",
            ),
            policy = AiRoutingPolicy(tier1PreferredSlotId = badSlot.id),
            transport = AiGateway.HttpTransport { req ->
                seenUrls += req.url
                if (req.url.startsWith("not-a-valid-url")) {
                    throw IllegalArgumentException("Expected URL scheme 'http' or 'https' but no scheme was found")
                }
                AiGateway.TransportResponse(
                    200,
                    """{"choices":[{"message":{"content":"{\"0\":\"안녕\"}"}}]}""",
                )
            },
        )

        assertEquals(2, seenUrls.size)
        assertEquals(goodSlot.id, resp.slotId)
        assertEquals("""{"0":"안녕"}""", resp.text)
    }

    @Test
    fun gateway_unrelatedHttp400DoesNotDisableThinkingBudget() = runBlocking {
        assertFalse(AiGateway.isThinkingConfigUnsupportedError("""{"error":{"message":"Request payload size exceeds the limit"}}"""))
        assertFalse(AiGateway.isThinkingConfigUnsupportedError("""{"error":{"message":"Invalid JSON mode with response_mime_type"}}"""))
        assertTrue(AiGateway.isThinkingConfigUnsupportedError("""{"error":{"message":"Unknown name 'thinkingConfig' at 'generation_config'"}}"""))
        assertTrue(AiGateway.isThinkingConfigUnsupportedError("""{"error":{"message":"thinkingBudget is not supported for this model"}}"""))

        val geminiSlot = AiProviderSlot(
            id = AiProviderSlot.SLOT_ID_GEMINI,
            label = "Gemini",
            providerType = AiProviderType.GEMINI,
            enabled = true,
            endpoint = "https://generativelanguage.googleapis.com/v1beta/models",
            tier1Model = "gemini-2.5-flash",
            tier2Model = "gemini-2.5-pro",
        )
        val bodies = mutableListOf<String>()
        val result = runCatching {
            AiGateway.execute(
                request = AiGatewayRequest(
                    taskType = AiTaskType.LYRICS_TRANSLATE,
                    systemPrompt = "sys",
                    userPrompt = "usr",
                    responseMimeType = "application/json",
                ),
                slots = listOf(geminiSlot),
                apiKeysBySlotId = mapOf(geminiSlot.id to "AIza-test"),
                policy = AiRoutingPolicy(tier1PreferredSlotId = geminiSlot.id),
                transport = AiGateway.HttpTransport { req ->
                    bodies += req.bodyJson
                    AiGateway.TransportResponse(
                        400,
                        """{"error":{"message":"Request payload size exceeds the limit"}}""",
                    )
                },
            )
        }
        assertTrue(result.isFailure)
        assertEquals(1, bodies.size)
        assertTrue(bodies[0].contains("thinkingConfig"))
        assertTrue(AiGateway.supportsThinkingBudget("gemini-2.5-flash"))
    }

    @Test
    fun secretStore_refusesPlaintextDiskWriteWhenEncryptionRequired() {
        val backend = InMemoryBackend()
        AiSecretStore.writeKeyToBackend(
            backend = backend,
            slotId = AiProviderSlot.SLOT_ID_GEMINI,
            plainKey = "AIza_SECRET_KEY",
            encryptFn = { it },
            isEncryptedFn = { it.startsWith("enc_v1:") },
            requireEncryptedOnDisk = true,
        )
        assertNull(backend.getString("slot_api_key_${AiProviderSlot.SLOT_ID_GEMINI}"))
        assertTrue(AiSecretStore.keystoreFallbackActive.value)

        AiSecretStore.writeKeyToBackend(
            backend = backend,
            slotId = AiProviderSlot.SLOT_ID_GEMINI,
            plainKey = "AIza_SECRET_KEY",
            encryptFn = { "enc_v1:$it" },
            isEncryptedFn = { it.startsWith("enc_v1:") },
            requireEncryptedOnDisk = true,
        )
        assertEquals("enc_v1:AIza_SECRET_KEY", backend.getString("slot_api_key_${AiProviderSlot.SLOT_ID_GEMINI}"))
        assertFalse(AiSecretStore.keystoreFallbackActive.value)
    }

    @Test
    fun lifecycle_receivers_obsidianLock_andDocs_regressionChecks() {
        val playbackService = readRepoFile("app/src/main/java/com/prism/music/playback/PlaybackService.kt")
        assertTrue(playbackService.contains("private fun ensureAttachedAndStarted()"))
        assertTrue(playbackService.contains("override fun onConfigurationChanged("))
        val onTaskRemovedBody = playbackService.substringAfter("override fun onTaskRemoved(")
            .substringBefore("override fun onConfigurationChanged(")
        assertFalse("onTaskRemoved must not detach PlayerConnection prematurely", onTaskRemovedBody.contains("c.player.detach()"))

        val floatingLyrics = readRepoFile("app/src/main/java/com/prism/music/custom/FloatingLyricsController.kt")
        assertTrue(floatingLyrics.contains("ContextCompat.RECEIVER_EXPORTED"))
        assertFalse(floatingLyrics.contains("ContextCompat.RECEIVER_NOT_EXPORTED"))
        assertTrue(floatingLyrics.contains("AiSecretStore.secretsVersionFlow"))
        assertTrue(floatingLyrics.contains("fun onConfigurationChanged()"))

        val bassHaptics = readRepoFile("app/src/main/java/com/prism/music/custom/GlobalBassHapticController.kt")
        assertTrue(bassHaptics.contains("ContextCompat.RECEIVER_EXPORTED"))
        assertFalse(bassHaptics.contains("ContextCompat.RECEIVER_NOT_EXPORTED"))

        val manifest = readRepoFile("app/src/main/AndroidManifest.xml")
        assertFalse(manifest.contains("application/zip"))

        val mainActivity = readRepoFile("app/src/main/java/com/prism/music/MainActivity.kt")
        assertFalse(mainActivity.contains("HolidayModeDialog"))
        assertFalse(mainActivity.contains("Routes.LOOK_SCAN"))
        assertFalse(mainActivity.contains("LookUndoBar"))

        val appContainer = readRepoFile("app/src/main/java/com/prism/music/AppContainer.kt")
        assertTrue(appContainer.contains("pendingLanguageRestart"))

        val enStrings = readRepoFile("app/src/main/res/values/strings.xml")
        val koStrings = readRepoFile("app/src/main/res/values-ko/strings.xml")
        val enHistPause = Regex("""<string name="hist_pause_info">(.*?)</string>""").find(enStrings)?.groupValues?.get(1).orEmpty()
        val koHistPause = Regex("""<string name="hist_pause_info">(.*?)</string>""").find(koStrings)?.groupValues?.get(1).orEmpty()
        assertFalse(enHistPause.contains("Last.fm", ignoreCase = true))
        assertFalse(koHistPause.contains("Last.fm", ignoreCase = true))

        val widePlayer = readRepoFile("app/src/main/java/com/prism/music/ui/player/WidePlayer.kt")
        assertTrue(widePlayer.contains("showArrow = false"))

        val customMoodEffects = readRepoFile("app/src/main/java/com/prism/music/custom/CustomMoodEffects.kt")
        assertTrue(customMoodEffects.contains("moodChangeTick.longValue != parkedMoodTick"))

        val readme = readRepoFile("README.md")
        assertFalse(readme.contains("Edge Mood Ring", ignoreCase = true))

        val aiUi = readRepoFile("app/src/main/java/com/prism/music/custom/AiTranslationSettingsUi.kt")
        assertFalse("UI must not mention Groq", aiUi.contains("Groq", ignoreCase = true))
        assertFalse("UI must not mention OpenRouter", aiUi.contains("OpenRouter", ignoreCase = true))
        assertEquals(2, AiProviderSlot.defaultSlots().size)
    }
}
