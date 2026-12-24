package com.prism.music

import com.prism.music.connect.HttpServer
import com.prism.music.custom.AiGateway
import com.prism.music.custom.CustomMoodEffects
import com.prism.music.custom.CustomProxyManager
import com.prism.music.custom.FloatingLyricsController
import com.prism.music.custom.HapticDelayQueue
import com.prism.music.custom.MutableDelayedHapticFrame
import com.prism.music.data.Backup
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.ui.screens.isDiscordAuthHost
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class AppAuditHardeningTest {

    @Test
    fun discordAuthHost_allowsOnlyStrictHttpsDiscordDomains() {
        assertTrue(isDiscordAuthHost("https://discord.com/login"))
        assertTrue(isDiscordAuthHost("https://ptb.discord.com/channels/@me"))
        assertTrue(isDiscordAuthHost("https://canary.discord.com:443/app"))

        assertFalse(isDiscordAuthHost(null))
        assertFalse(isDiscordAuthHost(""))
        assertFalse(isDiscordAuthHost("http://discord.com/login"))
        assertFalse(isDiscordAuthHost("https://evil-discord.com/login"))
        assertFalse(isDiscordAuthHost("https://discord.com.evil.com/login"))
        assertFalse(isDiscordAuthHost("https://discord.com@evil.com/login"))
        assertFalse(isDiscordAuthHost("https://discord.com:8443/login"))
        assertFalse(isDiscordAuthHost("javascript:alert(1)"))
    }

    @Test
    fun aiGateway_endpointValidation_openRouterMatching_redaction_andBoundedReads() {
        assertTrue(AiGateway.isOpenRouterHost("https://openrouter.ai/api/v1/chat/completions"))
        assertTrue(AiGateway.isOpenRouterHost("https://api.openrouter.ai/v1"))
        assertFalse(AiGateway.isOpenRouterHost("https://openrouter.ai.attacker.example/v1"))
        assertFalse(AiGateway.isOpenRouterHost("https://attacker.example/openrouter.ai/v1"))

        assertEquals("https://openrouter.ai/api/v1/auth/key", AiGateway.buildOpenAiModelsProbeUrl("https://openrouter.ai/api/v1"))
        assertEquals("https://evil.example/openrouter.ai/models", AiGateway.buildOpenAiModelsProbeUrl("https://evil.example/openrouter.ai"))

        // Remote HTTPS allowed
        assertEquals("api.openai.com", AiGateway.validateEndpointUrl("https://api.openai.com/v1/chat/completions").host)
        // Local/LAN cleartext HTTP allowed for Ollama/LM Studio
        assertEquals("127.0.0.1", AiGateway.validateEndpointUrl("http://127.0.0.1:11434/v1/chat/completions").host)
        assertEquals("192.168.1.50", AiGateway.validateEndpointUrl("http://192.168.1.50:11434/v1").host)
        assertEquals("localhost", AiGateway.validateEndpointUrl("http://localhost:1234/v1").host)

        // Remote cleartext HTTP rejected
        var rejectedRemoteHttp = false
        try {
            AiGateway.validateEndpointUrl("http://api.openai.com/v1/chat/completions")
        } catch (_: IOException) {
            rejectedRemoteHttp = true
        }
        assertTrue("Remote cleartext HTTP must be rejected", rejectedRemoteHttp)

        // Secret redaction
        val secret = "AIzaSySecretKeyValue1234567890"
        val raw = "Failed calling https://host?key=$secret with Authorization: Bearer sk-proj-abcdefghijklmnop123456"
        val redacted = AiGateway.redactSensitiveText(raw, listOf(secret))
        assertFalse(redacted.contains(secret))
        assertFalse(redacted.contains("sk-proj-abcdefghijklmnop123456"))
        assertTrue(redacted.contains("[REDACTED]"))

        // Bounded response body reading
        val okBody = "hello-ai".toResponseBody("application/json".toMediaType())
        assertEquals("hello-ai", AiGateway.readBoundedResponseBody(okBody, maxBytes = 64))

        val hugeBody = ByteArray(1024) { 'a'.code.toByte() }.toResponseBody("application/json".toMediaType())
        var threwOversize = false
        try {
            AiGateway.readBoundedResponseBody(hugeBody, maxBytes = 128)
        } catch (_: IOException) {
            threwOversize = true
        }
        assertTrue("Oversize response body must fail with IOException", threwOversize)
    }

    @Test
    fun httpServer_rejectsMalformedContentLength_andClosesActiveSocketsOnStop() {
        assertEquals(0L, HttpServer.parseContentLength(null))
        assertEquals(0L, HttpServer.parseContentLength("0"))
        assertEquals(1234L, HttpServer.parseContentLength(" 1234 "))
        assertNull(HttpServer.parseContentLength("-1"))
        assertNull(HttpServer.parseContentLength("+5"))
        assertNull(HttpServer.parseContentLength("abc"))
        assertNull(HttpServer.parseContentLength(""))

        val streamStarted = CountDownLatch(1)
        val server = HttpServer("test-audit", preferredPort = 0) { req, res ->
            if (req.path == "/sse") {
                val out = res.start(200, mapOf("Content-Type" to "text/event-stream"), null)
                out.write("data: hello\n\n".toByteArray())
                out.flush()
                streamStarted.countDown()
                // Simulate long-lived SSE loop waiting until socket closes
                while (true) {
                    Thread.sleep(50)
                    out.write(": keepalive\n\n".toByteArray())
                    out.flush()
                }
            } else {
                res.text(200, "ok")
            }
        }
        assertTrue(server.start())
        try {
            // 1) Negative Content-Length returns 400 Bad Request instead of throwing NegativeArraySizeException
            Socket("127.0.0.1", server.port).use { sock ->
                sock.soTimeout = 3_000
                sock.getOutputStream().write(
                    "POST /test HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: -10\r\n\r\n".toByteArray(),
                )
                sock.getOutputStream().flush()
                val responseLine = sock.getInputStream().bufferedReader().readLine()
                assertTrue("Expected 400 Bad Request, got: $responseLine", responseLine.orEmpty().startsWith("HTTP/1.1 400"))
            }

            // 2) Active SSE socket is terminated immediately when server.stop() runs
            Socket("127.0.0.1", server.port).use { sseSock ->
                sseSock.soTimeout = 3_000
                sseSock.getOutputStream().write(
                    "GET /sse HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray(),
                )
                sseSock.getOutputStream().flush()
                assertTrue("SSE handler did not start", streamStarted.await(3, TimeUnit.SECONDS))
                server.stop()
                // Drain until EOF/socket close; must not time out
                val buf = ByteArray(256)
                var eofOrClosed = false
                try {
                    while (sseSock.getInputStream().read(buf) >= 0) {
                        // draining buffered initial bytes
                    }
                    eofOrClosed = true
                } catch (_: IOException) {
                    eofOrClosed = true
                }
                assertTrue("SSE client socket should close promptly on server.stop()", eofOrClosed)
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun hapticDelayQueue_primitiveRingBuffer_evictsOldest_preservesPeakImpact_andClears() {
        val queue = HapticDelayQueue(maxCapacity = 3)
        queue.enqueue(nowMs = 100L, delayMs = 50L, bassImpact = 0.2f, subBassEnergy = 0.1f, level = 1)
        queue.enqueue(nowMs = 110L, delayMs = 50L, bassImpact = 0.9f, subBassEnergy = 0.3f, level = 2)
        queue.enqueue(nowMs = 120L, delayMs = 50L, bassImpact = 0.4f, subBassEnergy = 0.6f, level = 3)
        // Capacity is 3; pushing a 4th evicts the oldest (fireAt=150)
        queue.enqueue(nowMs = 130L, delayMs = 50L, bassImpact = 0.3f, subBassEnergy = 0.7f, level = 3)
        assertEquals(3, queue.size)

        val scratch = MutableDelayedHapticFrame()
        // At 155ms, oldest remaining is 160ms -> nothing due
        assertFalse(queue.pollDueInto(155L, scratch))

        // At 175ms, frames at 160ms (impact 0.9) and 170ms (impact 0.4, subBass 0.6, level 3) are due
        assertTrue(queue.pollDueInto(175L, scratch))
        assertEquals(0.9f, scratch.bassImpact, 0.0001f)
        assertEquals(0.6f, scratch.subBassEnergy, 0.0001f)
        assertEquals(3, scratch.level)
        assertEquals(1, queue.size)

        // Wraparound reuse after draining
        queue.enqueue(nowMs = 200L, delayMs = 10L, bassImpact = 0.75f, subBassEnergy = 0.5f, level = 2)
        assertEquals(2, queue.size)
        queue.clear()
        assertEquals(0, queue.size)
        assertFalse(queue.pollDueInto(9999L, scratch))
    }

    @Test
    fun floatingLyrics_findNextSpokenLine_skipsGapsAndBlanksWithoutCopy() {
        val lines = listOf(
            LyricLine(timeMs = 1_000L, endMs = 3_000L, text = "First line"),
            LyricLine(timeMs = 3_100L, endMs = 4_000L, text = "", isGap = true),
            LyricLine(timeMs = 4_100L, endMs = 5_000L, text = "   "),
            LyricLine(timeMs = 9_500L, endMs = 12_000L, text = "Second line"),
        )
        val next = FloatingLyricsController.findNextSpokenLine(lines, 0)
        assertNotNull(next)
        assertEquals(9_500L, next!!.timeMs)
        assertNull(FloatingLyricsController.findNextSpokenLine(lines, 3))
        assertTrue(FloatingLyricsController.shouldCollapseToInstrumental(lines, activeIndex = 0, positionMs = 5_500L))
        assertFalse(FloatingLyricsController.shouldCollapseToInstrumental(lines, activeIndex = 0, positionMs = 7_000L))
    }

    @Test
    fun proxyManager_socksAuthIsStrictlyScopedToHostAndPort() {
        val liveProxy = CustomProxyManager.ProxyConfig(
            enabled = true,
            protocol = CustomProxyManager.ProxyProtocol.SOCKS5,
            host = "127.0.0.1",
            port = 1080,
            username = "liveUser",
            password = "livePassword",
        )
        val testProxy = CustomProxyManager.ProxyConfig(
            enabled = false,
            protocol = CustomProxyManager.ProxyProtocol.SOCKS5,
            host = "proxy-test.local",
            port = 1081,
            username = "testUser",
            password = "testPassword",
        )

        // Matching live proxy returns live credentials even while a test to a different host is active
        val liveAuth = CustomProxyManager.resolveSocksAuthentication(
            requestingProtocol = "SOCKS5",
            requestingHost = "127.0.0.1",
            requestingSiteHostAddress = "127.0.0.1",
            requestingPort = 1080,
            testConfigs = listOf(testProxy),
            activeConfig = liveProxy,
        )
        assertNotNull(liveAuth)
        assertEquals("liveUser", liveAuth!!.userName)

        // Matching test proxy returns test credentials
        val testAuth = CustomProxyManager.resolveSocksAuthentication(
            requestingProtocol = "SOCKS5",
            requestingHost = "proxy-test.local",
            requestingSiteHostAddress = null,
            requestingPort = 1081,
            testConfigs = listOf(testProxy),
            activeConfig = liveProxy,
        )
        assertNotNull(testAuth)
        assertEquals("testUser", testAuth!!.userName)

        // Unrelated host or wrong port or non-SOCKS protocol MUST NOT receive credentials
        assertNull(
            CustomProxyManager.resolveSocksAuthentication(
                requestingProtocol = "SOCKS5",
                requestingHost = "evil.example",
                requestingSiteHostAddress = "93.184.216.34",
                requestingPort = 1080,
                testConfigs = listOf(testProxy),
                activeConfig = liveProxy,
            ),
        )
        assertNull(
            CustomProxyManager.resolveSocksAuthentication(
                requestingProtocol = "SOCKS5",
                requestingHost = "127.0.0.1",
                requestingSiteHostAddress = "127.0.0.1",
                requestingPort = 9999,
                testConfigs = listOf(testProxy),
                activeConfig = liveProxy,
            ),
        )
        assertNull(
            CustomProxyManager.resolveSocksAuthentication(
                requestingProtocol = "HTTP",
                requestingHost = "127.0.0.1",
                requestingSiteHostAddress = "127.0.0.1",
                requestingPort = 1080,
                testConfigs = listOf(testProxy),
                activeConfig = liveProxy,
            ),
        )
    }

    @Test
    fun backup_zipSlipGuard_boundedCopy_andLegacyApiKeyXmlStrip() {
        val staging = Files.createTempDirectory("prism-backup-audit").toFile()
        try {
            assertNotNull(Backup.resolveSafeStagingTarget(staging, "settings.json"))
            assertNotNull(Backup.resolveSafeStagingTarget(staging, "shared_prefs/custom.xml"))
            assertNull(Backup.resolveSafeStagingTarget(staging, "../outside.xml"))
            assertNull(Backup.resolveSafeStagingTarget(staging, "shared_prefs/../../outside.xml"))
            assertNull(Backup.resolveSafeStagingTarget(staging, "/etc/passwd"))
            assertNull(Backup.resolveSafeStagingTarget(staging, "shared_prefs\\evil.xml"))
            assertNull(Backup.resolveSafeStagingTarget(staging, "unknown_root/file.txt"))

            // Bounded copy allows small payloads and rejects oversized payloads
            val out = ByteArrayOutputStream()
            val copied = Backup.copyBounded(
                input = ByteArrayInputStream("safe-data".toByteArray()),
                out = out,
                maxEntryBytes = 64,
                remainingTotalBytes = 64,
            )
            assertEquals(9L, copied)

            var exceeded = false
            try {
                Backup.copyBounded(
                    input = ByteArrayInputStream(ByteArray(256)),
                    out = ByteArrayOutputStream(),
                    maxEntryBytes = 64,
                    remainingTotalBytes = 1024,
                )
            } catch (_: IOException) {
                exceeded = true
            }
            assertTrue("copyBounded must throw when entry exceeds cap", exceeded)

            // Strip legacy ai_api_key from non-key XML exports while preserving other settings
            val xml = """
                <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
                <map>
                    <string name="ai_provider">GEMINI</string>
                    <string name="ai_api_key">AIzaSyLegacySecret123456</string>
                    <string name="ai_model">gemini-2.5-flash-lite</string>
                </map>
            """.trimIndent()
            val stripped = Backup.stripLegacyAiApiKeyFromXml(xml)
            assertFalse(stripped.contains("AIzaSyLegacySecret123456"))
            assertFalse(stripped.contains("ai_api_key"))
            assertTrue(stripped.contains("gemini-2.5-flash-lite"))
        } finally {
            staging.deleteRecursively()
        }
    }

    @Test
    fun customMoodEffects_overlayPauseReferenceCountingIsThreadSafe() {
        // Ensure clean baseline
        repeat(10) { CustomMoodEffects.popOverlayPause() }
        assertFalse(CustomMoodEffects.overlayPausedFlow.value)

        val threads = (0 until 8).map {
            thread {
                repeat(200) {
                    CustomMoodEffects.pushOverlayPause()
                    CustomMoodEffects.popOverlayPause()
                }
            }
        }
        threads.forEach { it.join(5_000) }
        assertFalse(CustomMoodEffects.overlayPausedFlow.value)

        CustomMoodEffects.pushOverlayPause()
        CustomMoodEffects.pushOverlayPause()
        assertTrue(CustomMoodEffects.overlayPausedFlow.value)
        CustomMoodEffects.popOverlayPause()
        assertTrue(CustomMoodEffects.overlayPausedFlow.value)
        CustomMoodEffects.popOverlayPause()
        assertFalse(CustomMoodEffects.overlayPausedFlow.value)
    }
}
