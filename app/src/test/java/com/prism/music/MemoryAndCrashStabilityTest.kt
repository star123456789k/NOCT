package com.prism.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.test.core.app.ApplicationProvider
import coil3.size.Dimension
import coil3.size.Size
import com.prism.music.custom.AiConfig
import com.prism.music.custom.AiLyricsTranslator
import com.prism.music.data.Letterbox
import com.prism.music.data.VideoFrameCrop
import com.prism.music.data.stream.YouTubeStreamInterceptor
import com.prism.music.playback.AudioDiagnostics
import com.prism.music.ui.player.populateDualTraceDeltaPaths
import com.prism.music.ui.player.populateHorizonLineSegments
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
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MemoryAndCrashStabilityTest {

    private fun readAppFile(relFromMain: String): String {
        val candidates = listOf(
            File("src/main/$relFromMain"),
            File("app/src/main/$relFromMain"),
        )
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("File not found: $relFromMain")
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

    @Test
    fun wideColorGamutDisabledInManifestAndActivitiesToHalveVulkanSurfaceMemory() {
        val manifest = readAppFile("AndroidManifest.xml")
        val mainActivity = readAppFile("java/com/prism/music/MainActivity.kt")
        val lockActivity = readAppFile("java/com/prism/music/ui/lockscreen/LockScreenActivity.kt")
        assertFalse("AndroidManifest must not force 64-bit wideColorGamut surfaces", manifest.contains("wideColorGamut"))
        assertFalse("MainActivity must not force COLOR_MODE_WIDE_COLOR_GAMUT", mainActivity.contains("window.colorMode = android.content.pm.ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT"))
        assertFalse("LockScreenActivity must not force COLOR_MODE_WIDE_COLOR_GAMUT", lockActivity.contains("COLOR_MODE_WIDE_COLOR_GAMUT"))
    }

    @Test
    fun nowPlayingAudioSessionIdUsesDistinctUntilChangedInsteadOfRawNerdStats() {
        val nowPlaying = readAppFile("java/com/prism/music/ui/player/NowPlaying.kt")
        assertFalse(
            "NowPlayingScreen must not subscribe directly to 1Hz c.nerdStats.collectAsState()",
            nowPlaying.contains("c.nerdStats.collectAsState()"),
        )
        assertTrue(
            "NowPlayingScreen must map audioSessionId with distinctUntilChanged()",
            nowPlaying.contains("c.nerdStats.map { it.audioSessionId }.distinctUntilChanged()"),
        )
    }

    @Test
    fun postDspCaptureRunsOffMainThreadWithZeroPermissionIpcOn60fpsPath() {
        val postDsp = readAppFile("java/com/prism/music/playback/PostDspVisualizerEngine.kt")
        assertTrue("PostDsp capture must provide async start/stop off main thread", postDsp.contains("fun startAsync(") && postDsp.contains("fun stopAsync("))
        val fallbackBody = postDsp.substringAfter("fun checkSilenceFallback(").substringBefore("private fun startSessionLocked(")
        assertFalse("60fps checkSilenceFallback must never call hasRecordAudioPermission Binder IPC", fallbackBody.contains("hasRecordAudioPermission"))
        assertFalse("60fps checkSilenceFallback must never call checkSelfPermission Binder IPC", fallbackBody.contains("checkSelfPermission"))
    }

    @Test
    fun masteringHorizonRtaSuppressesFloorWireAndBuildsZeroClipPathDeltaPolygons() {
        val buf = FloatArray(32)
        // Silent floor vertices emit 0 segments (zero horizontal bottom wire)
        val silent = floatArrayOf(0f, 0.002f, 0.004f, 0f, 0f)
        assertEquals(0, populateHorizonLineSegments(silent, width = 400f, height = 100f, topInsetPx = 2f, heightScale = 1f, outLines = buf))

        // Single peak surrounded by silent tails emits only the 2 rising/falling slopes (8 floats)
        val peak = floatArrayOf(0f, 0f, 0.5f, 0f, 0f)
        val count = populateHorizonLineSegments(peak, width = 400f, height = 100f, topInsetPx = 0f, heightScale = 1f, outLines = buf)
        assertEquals(8, count)
        // Segment 0: (100, 100) -> (200, 50); Segment 1: (200, 50) -> (300, 100)
        assertEquals(100f, buf[0], 1e-3f)
        assertEquals(100f, buf[1], 1e-3f)
        assertEquals(200f, buf[2], 1e-3f)
        assertEquals(50f, buf[3], 1e-3f)
        assertEquals(200f, buf[4], 1e-3f)
        assertEquals(50f, buf[5], 1e-3f)
        assertEquals(300f, buf[6], 1e-3f)
        assertEquals(100f, buf[7], 1e-3f)

        // Geometric Boost/Cut crossing polygons
        val boostPath = Path()
        val cutPath = Path()
        val flat = floatArrayOf(0.4f, 0.4f, 0.4f, 0.4f)
        assertEquals(0, populateDualTraceDeltaPaths(flat, flat, 300f, 100f, 0f, 1f, boostPath, cutPath))

        val pre = floatArrayOf(0.2f, 0.2f, 0.7f, 0.7f)
        val post = floatArrayOf(0.6f, 0.6f, 0.3f, 0.3f)
        val maskBoth = populateDualTraceDeltaPaths(pre, post, 300f, 100f, 0f, 1f, boostPath, cutPath)
        assertEquals("Crossing Pre/Post traces must emit both Boost (bit 0) and Cut (bit 1) regions", 3, maskBoth)

        val boostOnly = populateDualTraceDeltaPaths(flat, floatArrayOf(0.4f, 0.8f, 0.8f, 0.4f), 300f, 100f, 0f, 1f, boostPath, cutPath)
        assertEquals(1, boostOnly)

        val cutOnly = populateDualTraceDeltaPaths(floatArrayOf(0.4f, 0.8f, 0.8f, 0.4f), flat, 300f, 100f, 0f, 1f, boostPath, cutPath)
        assertEquals(2, cutOnly)
    }

    @Test
    fun lyricsLiveUnboundedBlurGuardedBelowAndroid16() {
        val styles = readAppFile("java/com/prism/music/ui/player/LyricStyles.kt")
        val lyrics = readAppFile("java/com/prism/music/ui/player/PlayerLyrics.kt")
        assertTrue("LyricStyles halo blur must guard API 31..35", styles.contains("SDK_INT !in 31..35"))
        assertTrue("PlayerLyrics focus blur must guard API 31..35", lyrics.contains("SDK_INT in 31..35"))
    }
}
