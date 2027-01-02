package com.prism.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import coil3.size.Dimension
import coil3.size.Size
import com.prism.music.custom.AiConfig
import com.prism.music.custom.AiLyricsTranslator
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.data.Letterbox
import com.prism.music.data.VideoFrameCrop
import com.prism.music.data.stream.YouTubeStreamInterceptor
import com.prism.music.playback.AudioDiagnostics
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MemoryAndCrashStabilityTest {

    @Test
    fun modalBlurPolicyDisablesCrossWindowBlurAndClampsLiveBlurRadius() {
        assertFalse(
            "Cross-window FLAG_BLUR_BEHIND must remain disabled behind opaque Obsidian sheets",
            CustomLiquidGlass.MODAL_WINDOW_BLUR_ENABLED,
        )
        assertTrue(
            "Live blur cap should stay <= 20dp to prevent Vulkan RSS spikes",
            CustomLiquidGlass.MAX_SAFE_LIVE_BLUR_DP <= 20f,
        )
        assertEquals(CustomLiquidGlass.MAX_SAFE_LIVE_BLUR_DP, CustomLiquidGlass.clampedLiveBlurRadiusDp(40f), 0.001f)
        assertEquals(0f, CustomLiquidGlass.clampedLiveBlurRadiusDp(-5f), 0.001f)
        assertEquals(12f, CustomLiquidGlass.clampedLiveBlurRadiusDp(12f), 0.001f)
    }

    @Test
    fun scanlineLetterboxMatchesFullPixelArrayAndCropsSquare() = runBlocking {
        val w = 160
        val h = 120
        val bar = 20
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            val c = if (y < bar || y >= h - bar) Color.rgb(6, 6, 6) else Color.rgb(180, 120, 90)
            for (x in 0 until w) bmp.setPixel(x, y, c)
        }
        val pixels = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        val expected = Letterbox.content(pixels, w, h)
        val actual = Letterbox.content(bmp)
        assertArrayEquals(expected, actual)
        assertArrayEquals(intArrayOf(0, bar, w, h - bar), actual)

        val cropped = VideoFrameCrop.transform(bmp, Size(Dimension.Pixels(200), Dimension.Pixels(200)))
        assertEquals(80, cropped.width)
        assertEquals(80, cropped.height)

        val wide = VideoFrameCrop.transform(bmp, Size(Dimension.Pixels(320), Dimension.Pixels(180)))
        assertEquals(w, wide.width)
        assertEquals(80, wide.height)
    }

    @Test
    fun videoChunkSizeBoundedAndChunkedBodyCloseClosesCurrentAndPrefetchedResponses() {
        assertTrue(
            "VIDEO_CHUNK_SIZE should be capped <= 2 MB to avoid concurrent memory spikes",
            YouTubeStreamInterceptor.VIDEO_CHUNK_SIZE in (1L shl 20)..(2L shl 20),
        )

        val openedBodies = AtomicInteger(0)
        val closedBodies = AtomicInteger(0)

        fun trackedBody(size: Int): ResponseBody {
            openedBodies.incrementAndGet()
            val data = ByteArray(size) { 0x2A }
            val raw = Buffer().write(data)
            val trackingSource = object : ForwardingSource(raw) {
                private var closed = false
                override fun close() {
                    if (!closed) {
                        closed = true
                        closedBodies.incrementAndGet()
                    }
                    super.close()
                }
            }.buffer()
            return object : ResponseBody() {
                override fun contentType() = "video/mp4".toMediaType()
                override fun contentLength() = size.toLong()
                override fun source(): BufferedSource = trackingSource
            }
        }

        val chunkClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val range = req.url.queryParameter("range").orEmpty()
                val parts = range.split('-')
                val len = if (parts.size == 2) {
                    (parts[1].toLong() - parts[0].toLong() + 1).toInt().coerceAtLeast(1)
                } else 1024
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(trackedBody(len))
                    .build()
            }
            .build()

        val client = OkHttpClient.Builder()
            .addInterceptor(YouTubeStreamInterceptor(chunkClient = chunkClient, chunkSize = 64L * 1024))
            .addInterceptor { chain ->
                val req = chain.request()
                val range = req.url.queryParameter("range").orEmpty()
                val parts = range.split('-')
                val len = if (parts.size == 2) {
                    (parts[1].toLong() - parts[0].toLong() + 1).toInt().coerceAtLeast(1)
                } else 1024
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(trackedBody(len))
                    .build()
            }
            .build()

        val clen = 4 * 1024 * 1024
        val req = Request.Builder()
            .url("https://rr1---sn.googlevideo.com/videoplayback?id=test123&clen=$clen&mime=video/mp4&itag=137")
            .build()

        val resp = client.newCall(req).execute()
        val buf = ByteArray(1024)
        val n = resp.body.byteStream().read(buf)
        assertTrue(n > 0)
        // Give async prefetch a brief moment to enqueue/complete, then close immediately.
        Thread.sleep(60)
        resp.close()
        Thread.sleep(60)

        assertTrue("Expected at least 1 opened chunk body", openedBodies.get() >= 1)
        assertEquals(
            "Every opened chunk ResponseBody must be closed when the stream is closed",
            openedBodies.get(),
            closedBodies.get(),
        )
    }

    @Test
    fun aiLyricsCacheLookupSkipsDiskScanOnMainThread() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        AiLyricsTranslator.clearMemoryCache()
        AiLyricsTranslator.resetLegacyIndexForTest()
        val prevOverride = AiLyricsTranslator.mainThreadDetectorOverride
        try {
            AiLyricsTranslator.mainThreadDetectorOverride = { true }
            val cfg = AiConfig()
            // Must return quickly without synchronous File.listFiles() on the simulated UI thread.
            assertFalse(AiLyricsTranslator.hasCached(context, "missing_song_id_123", "ko", cfg))
            assertFalse(AiLyricsTranslator.isRefinedCached(context, "missing_song_id_123", "ko", cfg))
        } finally {
            AiLyricsTranslator.mainThreadDetectorOverride = prevOverride
        }
    }

    @Test
    fun audioDiagnosticsMemorySnapshotRunsSafely() {
        val rss = AudioDiagnostics.readProcessRssMb()
        // On Linux JVM /proc/self/status is readable; elsewhere -1L is a safe fallback.
        assertTrue(rss >= -1L)
        AudioDiagnostics.logMemorySnapshot("test-modal-open")
    }

    @Test
    fun liveHazeBlurDisabledOnAndroid16And17ToPreventVulkanRssSpike() {
        assertFalse(com.prism.music.ui.theme.glassSamplesThePage(30, liquid = true, frosted = true))
        assertTrue(com.prism.music.ui.theme.glassSamplesThePage(34, liquid = true, frosted = false))
        assertTrue(com.prism.music.ui.theme.glassSamplesThePage(35, liquid = false, frosted = true))
        assertFalse(
            "API 36 must fall back to zero-blur Anodized Smoked Obsidian",
            com.prism.music.ui.theme.glassSamplesThePage(36, liquid = true, frosted = true),
        )
        assertFalse(
            "API 37 (Android 17) must fall back to zero-blur Anodized Smoked Obsidian",
            com.prism.music.ui.theme.glassSamplesThePage(37, liquid = true, frosted = true),
        )
        assertEquals(
            com.prism.music.ui.theme.GlassPath.SOLID,
            com.prism.music.ui.theme.glassPath(37, liquid = true, frosted = true, haze = true),
        )
    }

    @Test
    fun artworkDecodePxBoundsThumbnailAndHeroSizes() {
        assertEquals(96, com.prism.music.ui.components.artworkDecodePx(32))
        assertEquals(226, com.prism.music.ui.components.artworkDecodePx(226))
        assertEquals(544, com.prism.music.ui.components.artworkDecodePx(544))
        assertEquals(640, com.prism.music.ui.components.artworkDecodePx(1440))
    }

    @Test
    fun videoFormatOfExtractsItagLengthAndLmtForResumedDownloadConsistency() {
        val u1 = android.net.Uri.parse("https://rr1---sn.googlevideo.com/videoplayback?itag=137&clen=48291000&lmt=1710000000000000")
        val u2 = android.net.Uri.parse("https://rr2---sn.googlevideo.com/videoplayback?itag=137&clen=48291000&lmt=1710000000000000")
        val u3 = android.net.Uri.parse("https://rr3---sn.googlevideo.com/videoplayback?itag=136&clen=21000000&lmt=1710000000000000")
        val f1 = AppContainer.videoFormatOf(u1)!!
        val f2 = AppContainer.videoFormatOf(u2)!!
        val f3 = AppContainer.videoFormatOf(u3)!!
        assertEquals(137, f1.itag)
        assertEquals(48291000L, f1.length)
        assertTrue(f1.sameFile(f2))
        assertFalse(f1.sameFile(f3))
    }
}
