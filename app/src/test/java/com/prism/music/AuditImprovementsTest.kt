package com.prism.music

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.prism.music.custom.AiConfig
import com.prism.music.custom.AiGateway
import com.prism.music.custom.AiGatewayRequest
import com.prism.music.custom.AiProviderSlot
import com.prism.music.custom.AiProviderType
import com.prism.music.custom.AiRoutingPolicy
import com.prism.music.custom.AiSlotStatus
import com.prism.music.custom.AiTaskType
import com.prism.music.custom.AiTier
import com.prism.music.custom.AppBrandName
import com.prism.music.custom.CustomProxyManager
import com.prism.music.custom.LyricSectionAnalysis
import com.prism.music.custom.SongAnalysisResult
import com.prism.music.custom.Tier0GoogleTranslator
import com.prism.music.data.Backup
import com.prism.music.playback.NormalizerProcessor
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AuditImprovementsTest {

    @Before
    fun setUp() {
        AiGateway.resetAllHealthForTest()
        AiGateway.clockMs = { System.currentTimeMillis() }
        Strings.setBrand(AppBrandName.NOCT)
    }

    @After
    fun tearDown() {
        AiGateway.resetAllHealthForTest()
        AiGateway.clockMs = { System.currentTimeMillis() }
        Strings.setBrand(AppBrandName.NOCT)
    }

    @Test
    fun secretModels_toStringRedactsSensitiveValues() {
        val proxySecret = "super-secret-proxy-pass"
        val aiSecret = "sk-live-secret-1234567890"
        val proxyCfg = CustomProxyManager.ProxyConfig(
            enabled = true,
            host = "proxy.example.com",
            port = 8080,
            username = "alice",
            password = proxySecret,
        )
        val parsed = CustomProxyManager.ParsedProxyInput(
            protocol = CustomProxyManager.ProxyProtocol.HTTP,
            host = "proxy.example.com",
            port = 8080,
            username = "alice",
            password = proxySecret,
        )
        val aiCfg = AiConfig(apiKey = aiSecret)

        assertTrue(proxyCfg.toString().contains("[REDACTED]"))
        assertFalse(proxyCfg.toString().contains(proxySecret))
        assertTrue(parsed.toString().contains("[REDACTED]"))
        assertFalse(parsed.toString().contains(proxySecret))
        assertTrue(aiCfg.toString().contains("[REDACTED]"))
        assertFalse(aiCfg.toString().contains(aiSecret))
    }

    @Test
    fun backup_stripLegacyProxyPasswordFromXml_removesPasswordOnly() {
        val raw = """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <map>
                <string name="proxy_host">127.0.0.1</string>
                <string name="proxy_password">s3cr3t-value</string>
                <int name="proxy_port" value="8080" />
            </map>
        """.trimIndent()

        val stripped = Backup.stripLegacyProxyPasswordFromXml(raw)
        assertFalse(stripped.contains("s3cr3t-value"))
        assertFalse(stripped.contains("proxy_password"))
        assertTrue(stripped.contains("proxy_host"))
        assertTrue(stripped.contains("proxy_port"))
    }

    @Test
    fun aiGateway_httpStatusException_redactsKnownAndExplicitSecrets() {
        val xaiKey = "xai-abcdef1234567890abcdef"
        val nvKey = "nvapi-1234567890abcdef1234"
        val customSecret = "my-custom-opaque-key-xyz"
        val body = """{"error":{"message":"Invalid keys $xaiKey and $nvKey and $customSecret"}}"""

        val ex = AiGateway.HttpStatusException(
            code = 401,
            responseBody = body,
            secrets = listOf(customSecret),
        )
        val msg = ex.message.orEmpty()
        assertFalse(msg.contains(xaiKey))
        assertFalse(msg.contains(nvKey))
        assertFalse(msg.contains(customSecret))
        assertTrue(msg.contains("[REDACTED]"))
    }

    @Test
    fun aiGateway_cooldownFailFast_andSingleHalfOpenProbe_andReCooldownOnFailure() = runBlocking {
        var now = 1_000_000L
        AiGateway.clockMs = { now }
        val slot = AiProviderSlot.defaultSlots().first { it.id == AiProviderSlot.SLOT_ID_GEMINI }
        val policy = AiRoutingPolicy(
            tier1PreferredSlotId = slot.id,
            tier2PreferredSlotId = slot.id,
        )
        val keys = mapOf(slot.id to "test-key")

        // Put slot into cooldown via 429
        val initialFail = runCatching {
            AiGateway.execute(
                request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
                slots = listOf(slot),
                apiKeysBySlotId = keys,
                policy = policy,
                transport = AiGateway.HttpTransport {
                    AiGateway.TransportResponse(429, "rate limit")
                },
            )
        }.exceptionOrNull()
        assertTrue(initialFail is AiGateway.HttpStatusException)
        assertEquals(AiSlotStatus.COOLDOWN, AiGateway.slotHealthFlow.value[slot.id]!!.status)

        // While cooldown is active, fail fast with 429 without calling transport
        val callsDuringCooldown = AtomicInteger(0)
        val fastFail = runCatching {
            AiGateway.execute(
                request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
                slots = listOf(slot),
                apiKeysBySlotId = keys,
                policy = policy,
                transport = AiGateway.HttpTransport {
                    callsDuringCooldown.incrementAndGet()
                    AiGateway.TransportResponse(200, "{}")
                },
            )
        }.exceptionOrNull()
        assertTrue(fastFail is AiGateway.HttpStatusException)
        assertEquals(429, (fastFail as AiGateway.HttpStatusException).code)
        assertEquals(0, callsDuringCooldown.get())

        // Advance past cooldown -> only ONE caller may enter half-open probe at a time
        now += AiGateway.COOLDOWN_RATE_LIMIT_DEFAULT_MS + 1L
        val probeEntered = CountDownLatch(1)
        val releaseProbe = CountDownLatch(1)
        val probeCalls = AtomicInteger(0)

        val first = async(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                AiGateway.execute(
                    request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
                    slots = listOf(slot),
                    apiKeysBySlotId = keys,
                    policy = policy,
                    transport = AiGateway.HttpTransport {
                        probeCalls.incrementAndGet()
                        probeEntered.countDown()
                        releaseProbe.await(5, TimeUnit.SECONDS)
                        AiGateway.TransportResponse(503, "still down")
                    },
                )
            }
        }
        assertTrue(probeEntered.await(5, TimeUnit.SECONDS))

        val secondResult = runCatching {
            AiGateway.execute(
                request = AiGatewayRequest(AiTaskType.MOOD_CLASSIFY, "s", "u"),
                slots = listOf(slot),
                apiKeysBySlotId = keys,
                policy = policy,
                transport = AiGateway.HttpTransport {
                    probeCalls.incrementAndGet()
                    AiGateway.TransportResponse(200, "{}")
                },
            )
        }
        assertTrue(secondResult.isFailure)
        assertEquals(1, probeCalls.get())

        releaseProbe.countDown()
        assertTrue(first.await().isFailure)
        val afterFailedProbe = AiGateway.slotHealthFlow.value[slot.id]!!
        assertEquals(AiSlotStatus.COOLDOWN, afterFailedProbe.status)
        assertTrue(afterFailedProbe.cooldownUntilMs > now)
    }

    @Test
    fun tier0GoogleTranslator_abortsImmediatelyOnRateLimitWithoutHalvingStorm() {
        val dictCalls = AtomicInteger(0)
        val gtxCalls = AtomicInteger(0)
        val backend = object : Tier0GoogleTranslator.Backend {
            override fun requestDict(texts: List<String>, targetLang: String): List<String>? {
                dictCalls.incrementAndGet()
                throw Tier0GoogleTranslator.TransportAbortException(429, "dict HTTP 429")
            }

            override fun requestGtx(text: String, targetLang: String): String? {
                gtxCalls.incrementAndGet()
                throw Tier0GoogleTranslator.TransportAbortException(429, "gtx HTTP 429")
            }
        }

        val comments = (1..24).map { "comment $it" }
        val result = Tier0GoogleTranslator.translateCommentsBatchWithBackend(
            backend = backend,
            texts = comments,
            targetLang = "ko",
            batchSize = 12,
        )
        assertEquals(24, result.size)
        assertTrue(result.all { it == null })
        assertEquals(1, dictCalls.get())
        assertEquals(1, gtxCalls.get())
    }

    @Test
    fun normalizerProcessor_bitTransparentPassthrough_whenDisabled() {
        // PCM 16-bit
        val pcm16Proc = NormalizerProcessor()
        pcm16Proc.normalizationEnabled = false
        NormalizerProcessor.appVolume = 1f
        NormalizerProcessor.fadeVolume = 1f
        val fmt16 = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        pcm16Proc.configure(fmt16)
        pcm16Proc.flush(AudioProcessor.StreamMetadata.Builder().build())
        val in16 = ByteBuffer.allocate(256 * 2 * 2).order(ByteOrder.nativeOrder())
        val expected16 = ByteArray(in16.capacity())
        for (i in 0 until 256 * 2) {
            in16.putShort(((i * 97) % 16000 - 8000).toShort())
        }
        in16.flip()
        in16.duplicate().get(expected16)
        pcm16Proc.queueInput(in16)
        val out16 = pcm16Proc.getOutput()
        val actual16 = ByteArray(out16.remaining()).also { out16.get(it) }
        assertArrayEquals(expected16, actual16)

        // PCM Float
        val pcmFloatProc = NormalizerProcessor()
        pcmFloatProc.normalizationEnabled = false
        val fmtFloat = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)
        pcmFloatProc.configure(fmtFloat)
        pcmFloatProc.flush(AudioProcessor.StreamMetadata.Builder().build())
        val inFloat = ByteBuffer.allocate(256 * 2 * 4).order(ByteOrder.nativeOrder())
        val expectedFloat = ByteArray(inFloat.capacity())
        for (i in 0 until 256 * 2) {
            inFloat.putFloat(((i % 100) - 50) / 100f)
        }
        inFloat.flip()
        inFloat.duplicate().get(expectedFloat)
        pcmFloatProc.queueInput(inFloat)
        val outFloat = pcmFloatProc.getOutput()
        val actualFloat = ByteArray(outFloat.remaining()).also { outFloat.get(it) }
        assertArrayEquals(expectedFloat, actualFloat)
    }

    @Test
    fun songAnalysisResult_toShareableText_usesResolvedEmotionArc() {
        val result = SongAnalysisResult(
            oneLineSummary = "Summary",
            moodKeywords = listOf("calm"),
            emotionArc = emptyList(),
            backgroundAndTheme = "Theme",
            sections = listOf(
                LyricSectionAnalysis(
                    sectionTitle = "Verse 1",
                    lyricExcerpt = "Line 1",
                    emotionTag = "Longing",
                    interpretation = "Intro desc",
                    phase = "Intro",
                    intensity = 2,
                ),
                LyricSectionAnalysis(
                    sectionTitle = "Chorus",
                    lyricExcerpt = "Line 2",
                    emotionTag = "Release",
                    interpretation = "Climax desc",
                    phase = "Peak",
                    intensity = 5,
                ),
            ),
        )
        val shared = result.toShareableText("Title", "Artist")
        assertTrue(shared.contains("Intro(Longing)"))
        assertTrue(shared.contains("Peak(Release)"))
    }

    @Test
    fun strings_applyBrand_preservesExceptionsInNoctMode() {
        Strings.setBrand(AppBrandName.NOCT)
        assertEquals("NOCT / YT Music", Strings.applyBrand("NOCT / YT Music"))
        assertEquals("Rainbow Prism", Strings.applyBrand("Rainbow Prism"))
        assertEquals("Crystal Prism", Strings.applyBrand("Crystal Prism"))
        assertEquals("Prism Crystal", Strings.applyBrand("Prism Crystal"))
        assertEquals("Album Prism", Strings.applyBrand("Album Prism"))
        assertEquals("YT Music 재생", Strings.applyBrand("YT Music 재생"))
        assertEquals("Plays via YT Music", Strings.applyBrand("Plays via YT Music"))
        assertEquals("원본 Prism 출처", Strings.applyBrand("원본 Prism 출처"))
        assertEquals("오픈소스 Prism 기반", Strings.applyBrand("오픈소스 Prism 기반"))
        assertEquals("Open NOCT now", Strings.applyBrand("Open Prism now"))
        assertEquals("From NOCT library", Strings.applyBrand("From YT Music library"))
    }
}
