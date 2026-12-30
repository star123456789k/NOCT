package com.prism.music.playback

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import com.prism.music.custom.CustomAppIconHelper
import com.prism.music.custom.CustomAppIconPreset
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request

/** Snapshot shown in the "Stats for nerds" overlay. */
data class NerdStats(
    val videoId: String = "",
    val source: String = "—",            // Downloaded / Cached / Streaming
    val itag: Int = 0,
    val container: String = "",
    val codec: String = "",
    val decoder: String = "",
    val streamBitrateKbps: Int = 0,
    val sampleRate: Int = 0,
    /** Bits per sample of uncompressed (PCM) input such as WAV; 0 when it's compressed or not known. */
    val bitDepth: Int = 0,
    val channels: Int = 0,
    val contentLength: Long = 0,
    val client: String = "",
    val outputEncoding: String = "",
    val outputSampleRate: Int = 0,
    val offload: Boolean = false,
    val bandwidthKbps: Long = 0,
    val bufferMs: Long = 0,
    /** The song's loudness: measured (LUFS) when [loudnessMeasured], else YouTube's figure (dB from its reference). */
    val loudnessDb: Double? = null,
    val loudnessMeasured: Boolean = false,
    val normalizationGainDb: Float = 0f,
    val audioSessionId: Int = 0,
    val outputDevice: String = "",
    val effects: String = "",
    val videoResolution: String = "",
    val videoCodec: String = "",
    val droppedFrames: Int = 0,
    val underruns: Int = 0,
    /** The format ("ALAC") of this song's file on the phone that this phone couldn't decode, so its stream plays; blank when none. */
    val undecodedFile: String = "",
)

/** A music file's format by its MIME type, as people know it: "audio/x-wav" → "WAV", "audio/mpeg" → "MP3". */
fun fileFormatName(mime: String): String {
    val sub = mime.substringAfter('/').removePrefix("x-").lowercase()
    return when {
        sub == "wav" || sub == "wave" || sub == "vnd.wave" -> "WAV"
        sub.startsWith("aif") -> "AIFF"
        sub == "mpeg" || sub == "mp3" -> "MP3"
        sub == "mp4" || sub == "m4a" || sub == "aac" -> "AAC"
        sub == "ogg" || sub == "vorbis" -> "Ogg"
        sub == "matroska" || sub == "mka" -> "MKA"
        else -> sub.uppercase()
    }
}

/**
 * Extracts bit depth from FLAC STREAMINFO or ALAC magic cookie initialization data when Media3
 * leaves [androidx.media3.common.Format.pcmEncoding] unset (e.g. MP4/MKA-wrapped lossless files).
 */
internal fun inferBitDepthFromInitData(mimeOrCodec: String, initData: List<ByteArray>): Int {
    if (initData.isEmpty()) return 0
    val lower = mimeOrCodec.lowercase(java.util.Locale.ROOT)
    if (lower.contains("flac")) {
        for (buf in initData) {
            val base = when {
                buf.size >= 42 && buf[0] == 'f'.code.toByte() && buf[1] == 'L'.code.toByte() &&
                    buf[2] == 'a'.code.toByte() && buf[3] == 'C'.code.toByte() -> 8
                buf.size == 34 -> 0
                else -> -1
            }
            if (base >= 0 && buf.size >= base + 14) {
                val bps = (((buf[base + 12].toInt() and 0x01) shl 4) or ((buf[base + 13].toInt() and 0xF0) ushr 4)) + 1
                if (bps in 8..32) return bps
            }
        }
    }
    if (lower.contains("alac")) {
        for (buf in initData) {
            val configOffset = when {
                buf.size >= 36 && buf[4] == 'a'.code.toByte() && buf[5] == 'l'.code.toByte() &&
                    buf[6] == 'a'.code.toByte() && buf[7] == 'c'.code.toByte() -> 12
                buf.size == 28 -> 4
                buf.size == 24 -> 0
                else -> -1
            }
            if (configOffset >= 0 && buf.size >= configOffset + 6) {
                val compatibleVersion = buf[configOffset + 4].toInt() and 0xFF
                val bps = buf[configOffset + 5].toInt() and 0xFF
                if (compatibleVersion == 0 && bps in setOf(16, 20, 24, 32)) return bps
            }
        }
    }
    return 0
}

// ============================================================================ NetworkRetry.kt

/**
 * 1.8.7 (plan 4.4): whether a song failed because the connection did (a timeout, a dropped or refused connection, no
 * route to YouTube), not because of the song. Such a song is tried again where it stopped ([NetworkRetry]); before, a
 * timeout at 0:40 skipped it. HTTP statuses (403, 410…) and a stream YouTube won't give have their own handling.
 */
internal fun networkFailure(errorCode: Int, error: Throwable): Boolean {
    if (errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) return true
    if (errorCode != PlaybackException.ERROR_CODE_IO_UNSPECIFIED) return false
    return generateSequence(error) { it.cause }.any { e ->
        e is java.net.SocketException || e is java.net.UnknownHostException || e is javax.net.ssl.SSLException ||
            // OkHttp's timeouts ("timeout") and SocketTimeoutException are InterruptedIOExceptions.
            e is java.io.InterruptedIOException || e.javaClass.simpleName == "StreamResetException"
    }
}

/**
 * What happens to a song whose connection failed ([networkFailure]): tried again in place after a short back-off
 * ([BACKOFF_MS]), waited on while the phone is offline (that wait doesn't use up a try), skipped only once the tries
 * are used up. Every path is bounded: tries and waits only start over for another song, or once the song has played
 * on [CLEAR_AFTER_MS] past where it last failed (a retry resumes at that place, so it can never clear its own count).
 */
internal class NetworkRetry(
    private val backoffMs: List<Long> = BACKOFF_MS,
    private val maxWaits: Int = MAX_WAITS,
) {
    sealed interface Step {
        /** Play on from [positionMs] after [afterMs]; [attempt] counts from 1, [last] is the final try. */
        data class Retry(val afterMs: Long, val positionMs: Long, val attempt: Int, val last: Boolean) : Step
        /** Offline: wait for the network, then play on from [positionMs]. */
        data class WaitForNetwork(val positionMs: Long, val wait: Int) : Step
        /** Give up on the song, for [reason]. */
        data class Skip(val reason: String) : Step
    }

    private var songId: String? = null
    private var tries = 0
    private var waits = 0
    private var failedAtMs = 0L

    /** [id] failed at [positionMs] for [what] (e.g. the error code's name); [online]: a fresh check of the network. */
    @Synchronized fun failed(id: String, positionMs: Long, online: Boolean, what: String): Step {
        if (id != songId) { songId = id; tries = 0; waits = 0 }
        failedAtMs = positionMs
        val at = "at ${positionMs / 1000} s"
        if (!online) {
            if (waits < maxWaits) return Step.WaitForNetwork(positionMs, ++waits)
            return Step.Skip("$what $at, still failing after waiting for the network $maxWaits times")
        }
        if (tries < backoffMs.size) {
            val after = backoffMs[tries++]
            return Step.Retry(after, positionMs, tries, last = tries == backoffMs.size)
        }
        return Step.Skip("$what $at, ${backoffMs.size} tries in place used up")
    }

    /** Called while [id] plays at [positionMs]: once it got well past where it failed, a later failure starts afresh. */
    @Synchronized fun playing(id: String, positionMs: Long) {
        if (id == songId && positionMs - failedAtMs >= CLEAR_AFTER_MS) { songId = null; tries = 0; waits = 0 }
    }

    companion object {
        val BACKOFF_MS = listOf(500L, 2_000L, 5_000L)
        const val MAX_WAITS = 10
        const val CLEAR_AFTER_MS = 30_000L
        /** After the network is back, a moment for it to settle before the song is asked for again. */
        const val BACK_ONLINE_MS = 1_000L
        /** How often the network is checked afresh while waiting, as the callback can lag behind ([awaitOnline]). */
        const val RECHECK_MS = 5_000L
    }
}

/**
 * Suspends until [check] says the phone is online. Each round waits for [online] to change to true or [recheckMs],
 * whichever comes first, so a stale [online] never makes it spin.
 */
internal suspend fun awaitOnline(online: StateFlow<Boolean>, check: () -> Boolean, recheckMs: Long = NetworkRetry.RECHECK_MS) {
    while (!check()) withTimeoutOrNull(recheckMs) { online.drop(1).first { it } }
}

/**
 * Songs that failed on the network Prism was on: when the phone moves to another network (or comes back online), their
 * 5-minute block in the stream resolver ([com.prism.music.data.stream.RefusedSongs]) is lifted, as the new network may
 * well get them. [take] hands them over (with the song coming up, whose lookup may have failed ahead of time) and
 * starts afresh.
 */
internal class FailedOnThisNetwork(private val max: Int = 200) {
    private val ids = LinkedHashSet<String>()

    @Synchronized fun failed(id: String) {
        ids.remove(id); ids += id
        while (ids.size > max) ids.remove(ids.first())
    }

    @Synchronized fun take(also: Collection<String?> = emptyList()): Set<String> {
        val out = LinkedHashSet(ids).apply { also.filterNotNullTo(this) }
        ids.clear()
        return out
    }
}

// ============================================================================ PlayOrderTimeline.kt

/**
 * [inner]'s songs listed in the order they'll play (its shuffle order, from the playing song on), each window's
 * periods moving with it. Read in that order, "next" is simply the one after, shuffled or not, so whoever reads
 * this ([LyricsOverlayPlayer]'s session: Android Auto's queue) sees the queue as the phone does.
 * [order] maps a shown place to the real one.
 */
@OptIn(UnstableApi::class)
class PlayOrderTimeline private constructor(private val inner: Timeline, val order: IntArray) : Timeline() {
    private val inverse = IntArray(order.size).also { for ((shownAt, real) in order.withIndex()) it[real] = shownAt }
    /** Shown period index -> real period index, and back; each shown window's first period. */
    private val periodOrder: IntArray
    private val periodInverse = IntArray(inner.periodCount)
    private val firstPeriod = IntArray(order.size)

    init {
        val w = Window()
        val periods = ArrayList<Int>(inner.periodCount)
        for ((shownAt, real) in order.withIndex()) {
            inner.getWindow(real, w)
            firstPeriod[shownAt] = periods.size
            for (p in w.firstPeriodIndex..w.lastPeriodIndex) periods += p
        }
        periodOrder = periods.toIntArray()
        for ((shownAt, real) in periodOrder.withIndex()) periodInverse[real] = shownAt
    }

    fun shownIndexOf(realIndex: Int) = inverse[realIndex]

    override fun getWindowCount() = inner.windowCount

    override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
        inner.getWindow(order[windowIndex], window, defaultPositionProjectionUs)
        val periods = window.lastPeriodIndex - window.firstPeriodIndex
        window.firstPeriodIndex = firstPeriod[windowIndex]
        window.lastPeriodIndex = firstPeriod[windowIndex] + periods
        return window
    }

    override fun getPeriodCount() = inner.periodCount

    override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period {
        inner.getPeriod(periodOrder[periodIndex], period, setIds)
        period.windowIndex = inverse[period.windowIndex]
        return period
    }

    override fun getIndexOfPeriod(uid: Any): Int = inner.getIndexOfPeriod(uid).let { if (it == C.INDEX_UNSET) it else periodInverse[it] }

    override fun getUidOfPeriod(periodIndex: Int): Any = inner.getUidOfPeriod(periodOrder[periodIndex])

    companion object {
        /** [timeline] in its shuffled play order (first to last); null if that doesn't cover every song. */
        fun of(timeline: Timeline): PlayOrderTimeline? {
            if (timeline.periodCount == 0) return null
            val order = ArrayList<Int>(timeline.windowCount)
            var i = timeline.getFirstWindowIndex(true)
            while (i != C.INDEX_UNSET && order.size < timeline.windowCount) {
                order += i
                i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
            }
            if (order.size != timeline.windowCount || order.toSet().size != order.size) return null
            return PlayOrderTimeline(timeline, order.toIntArray())
        }
    }
}

// ============================================================================ PlaybackServices.kt

// Android Auto shows a media app with its media service's own icon, not the launcher's, and services have no aliases:
// one service per active app icon preset (NOCT Obsidian default, plus optional YT Music).
class PlaybackServiceYtm : PlaybackService()

object PlaybackServices {
    /** The playback service class running in this process, if one is. */
    @Volatile var running: Class<out PlaybackService>? = null
    /** Whether the currently running PlaybackService created its AudioSink with lossless float output enabled. */
    val startedWithLossless = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)
    /** Debug builds only, for the in-app tests: hands the running service a player error, as if the player had one. */
    @Volatile var failForTest: ((androidx.media3.common.PlaybackException) -> Unit)? = null
    /** Debug builds only, for the in-app tests: Prism swiped away from Recents (#274). */
    @Volatile var taskRemovedForTest: (() -> Unit)? = null
    /** Debug builds only, for the in-app tests: the running service's own player, for what it reports (GaplessAppTest). */
    @Volatile var playerForTest: androidx.media3.exoplayer.ExoPlayer? = null
    /** Debug builds only, for the in-app tests: the running service's skip-blend (SkipBlendTest: no second player left). */
    @Volatile var skipFadeForTest: SkipFade? = null
    /** Debug builds only, for the in-app tests: the running service's crossfade engine (AutomixAppTest: its moves). */
    @Volatile var mixForTest: MixEngine? = null

    fun classFor(preset: CustomAppIconPreset): Class<out PlaybackService> = when (preset) {
        CustomAppIconPreset.NOCT_OBSIDIAN -> PlaybackService::class.java
        CustomAppIconPreset.YTM -> PlaybackServiceYtm::class.java
    }

    /**
     * The service to connect to: the one running, or (none running) the one for the current app icon preset,
     * enabled now and the other disabled. Never switched while one runs: disabling a running service's component
     * stops it, music and all, so a new icon reaches Android Auto the next time playback starts from scratch.
     */
    fun target(context: Context): Class<out PlaybackService> {
        running?.let { return it }
        val want = classFor(CustomAppIconHelper.getCurrentPreset(context))
        runCatching {
            val pm = context.packageManager
            val wantCn = ComponentName(context, want)
            val wantDefaultEnabled = want == PlaybackService::class.java
            if (CustomAppIconHelper.needsComponentStateChange(pm.getComponentEnabledSetting(wantCn), wantEnabled = true, defaultEnabledInManifest = wantDefaultEnabled)) {
                pm.setComponentEnabledSetting(wantCn, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
            CustomAppIconPreset.entries.map { classFor(it) }.filter { it != want }.forEach { cls ->
                val cn = ComponentName(context, cls)
                val otherDefaultEnabled = cls == PlaybackService::class.java
                if (CustomAppIconHelper.needsComponentStateChange(pm.getComponentEnabledSetting(cn), wantEnabled = false, defaultEnabledInManifest = otherDefaultEnabled)) {
                    pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                }
            }
        }
        return want
    }
}

// ============================================================================ PlayedOut.kt

/**
 * For the effects that keep their state across a gapless change of song (plan item 10): the player plays the chain out
 * to the last song's end ([mark]) and flushes it for the next one at once. Only that flush is the sound going on
 * ([goesOn]); one that comes later (the queue ended and something else is played after a while) starts afresh, so the
 * end of one sitting never sounds into the start of the next.
 */
class PlayedOut(private val now: () -> Long = System::nanoTime, private val withinNanos: Long = 2_000_000_000L) {
    private var marked = false
    private var at = 0L

    fun mark() { marked = true; at = now() }

    fun goesOn(): Boolean = marked && now() - at < withinNanos

    fun clear() { marked = false }
}

// ============================================================================ PrismMediaSourceFactory.kt

/**
 * Builds audio-only sources normally, and an audio+video merged source when a
 * queue item is switched to its music video. The audio source is always first
 * so the timeline keeps the song's metadata.
 */
@OptIn(UnstableApi::class)
class PrismMediaSourceFactory(
    audioDsf: DataSource.Factory,
    videoDsf: DataSource.Factory,
    localDsf: DataSource.Factory? = null,
    /** A lossless file on the phone to play instead of the stream (the lossless add-on). */
    private val localAudio: ((MediaItem) -> Uri?)? = null,
    /** Live streams: prism://live/<id> resolved to the stream's HLS manifest. */
    liveDsf: DataSource.Factory? = null,
) : MediaSource.Factory {
    private val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
    private val audio = ProgressiveMediaSource.Factory(audioDsf, extractors).setLoadErrorHandlingPolicy(NoteVideoLegFailures(picture = false, DefaultLoadErrorHandlingPolicy()))
    private val video = ProgressiveMediaSource.Factory(videoDsf, extractors).setLoadErrorHandlingPolicy(NoteVideoLegFailures(picture = true, DefaultLoadErrorHandlingPolicy()))
    private val local = localDsf?.let { ProgressiveMediaSource.Factory(it, extractors) }
    private val live = liveDsf?.let { HlsMediaSource.Factory(it).setPlaylistParserFactory(BestLiveAudioParserFactory()) }

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        audio.setDrmSessionManagerProvider(drmSessionManagerProvider)
        local?.setDrmSessionManagerProvider(drmSessionManagerProvider)
        video.setDrmSessionManagerProvider(drmSessionManagerProvider)
        live?.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        audio.setLoadErrorHandlingPolicy(NoteVideoLegFailures(picture = false, loadErrorHandlingPolicy))
        local?.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        video.setLoadErrorHandlingPolicy(NoteVideoLegFailures(picture = true, loadErrorHandlingPolicy))
        live?.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER, C.CONTENT_TYPE_HLS)

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        if (live != null && mediaItem.localConfiguration?.uri?.authority == "live") {
            return live.createMediaSource(mediaItem.buildUpon().setMimeType(MimeTypes.APPLICATION_M3U8).setCustomCacheKey(null).build())
        }
        val videoId = mediaItem.localConfiguration?.uri?.getQueryParameter("video")
        if (videoId == null) {
            if (local != null) localAudio?.invoke(mediaItem)?.let { uri ->
                return local.createMediaSource(mediaItem.buildUpon().setUri(uri).setCustomCacheKey(null).build())
            }
            val item = if (mediaItem.localConfiguration == null) {
                mediaItem.buildUpon().setUri("prism://audio/${mediaItem.mediaId}").setCustomCacheKey(mediaItem.mediaId).build()
            } else mediaItem
            return audio.createMediaSource(item)
        }
        // A distinct URI marks the audio leg so toggling back rebuilds the source.
        val vh = mediaItem.localConfiguration?.uri?.getQueryParameter("vh")
        val audioItem = mediaItem.buildUpon()
            .setUri(Uri.parse("prism://audio/$videoId?leg=video"))
            .setCustomCacheKey(videoId)
            .build()
        val videoUri = if (!vh.isNullOrBlank()) "prism://video/$videoId?h=$vh" else "prism://video/$videoId"
        val videoItem = MediaItem.Builder().setMediaId("video:$videoId").setUri(videoUri).build()
        return MergingMediaSource(true, false, audio.createMediaSource(audioItem), video.createMediaSource(videoItem))
    }
}

/**
 * The part of a music video that last failed to load (#411): its picture or its sound, and what it was read from (a
 * googlevideo link's itag, client and length, or the phone's own cache). The player's error says neither.
 */
data class VideoLegFailure(val videoId: String, val picture: Boolean, val uri: Uri?, val error: Throwable, val atMs: Long) {
    fun describe(): String {
        val from = when {
            uri == null -> "from an unknown source"
            uri.scheme == "prism" -> "read from the phone (Downloads or the song cache)"
            else -> "itag ${uri.getQueryParameter("itag")}, client ${uri.getQueryParameter("c")}, clen ${uri.getQueryParameter("clen")}"
        }
        return "${if (picture) "its picture" else "its sound"} failed ($from: ${error.javaClass.simpleName})"
    }
}

/** The last [VideoLegFailure], kept for the player's error that follows it. */
object VideoLegs {
    @Volatile var last: VideoLegFailure? = null

    /** [videoId]'s failure, when it's recent enough to be the one the player reports now. */
    fun lastFor(videoId: String, now: Long): VideoLegFailure? = last?.takeIf { it.videoId == videoId && now - it.atMs in 0..VIDEO_LEG_FAILURE_MS }

    const val VIDEO_LEG_FAILURE_MS = 60_000L
}

/** Notes each load error of a music video's legs ([VideoLegs]), then handles it as [inner] does. */
@OptIn(UnstableApi::class)
internal class NoteVideoLegFailures(
    private val picture: Boolean,
    private val inner: LoadErrorHandlingPolicy,
    private val now: () -> Long = android.os.SystemClock::elapsedRealtime,
) : LoadErrorHandlingPolicy by inner {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        runCatching {
            val asked = loadErrorInfo.loadEventInfo.dataSpec.uri
            // The picture's prism://video/<id>, or the sound's prism://audio/<id>?leg=video (a song alone isn't noted).
            if (asked.scheme == "prism" && (picture || asked.getQueryParameter("leg") == "video")) asked.lastPathSegment?.let { id ->
                VideoLegs.last = VideoLegFailure(id, picture, loadErrorInfo.loadEventInfo.uri, loadErrorInfo.exception, now())
            }
        }
        return inner.getRetryDelayMsFor(loadErrorInfo)
    }
}

// ============================================================================ QueueDrag.kt

/**
 * D46 (1.8.3): a song dragged in the queue. Each row it crossed used to move it in the player at once (and the whole
 * queue was read again), which lagged on long queues. Now the rows trade places on screen only, [offset] places from
 * where the song was in its section, and the player moves it once, when the finger lets go ([target]).
 */
data class QueueDrag(
    val uid: String,
    val offset: Int,
    /** Let go and sent to the player: still shown this way until the queue shows it moved (no flicker back meanwhile). */
    val settled: Boolean = false,
) {
    companion object {
        /** [section] as it shows while [drag] is under way: the dragged song [QueueDrag.offset] places from its own. */
        fun <T> shown(section: List<T>, drag: QueueDrag?, uid: (T) -> String): List<T> {
            if (drag == null || drag.offset == 0) return section
            val at = section.indexOfFirst { uid(it) == drag.uid }
            if (at < 0) return section
            val to = (at + drag.offset).coerceIn(0, section.lastIndex)
            return section.toMutableList().apply { add(to, removeAt(at)) }
        }

        /** One step down or up, or null at the section's end (the caller then does what it did before). */
        fun <T> step(section: List<T>, drag: QueueDrag, down: Boolean, uid: (T) -> String): QueueDrag? {
            val at = section.indexOfFirst { uid(it) == drag.uid }
            if (at < 0) return null
            val next = drag.offset + if (down) 1 else -1
            return if (at + next in section.indices) drag.copy(offset = next) else null
        }

        /** The song the dragged one ends up beside (in its place, pushed on by one), or null when it didn't move. */
        fun <T> target(section: List<T>, drag: QueueDrag, uid: (T) -> String): T? {
            if (drag.offset == 0) return null
            val at = section.indexOfFirst { uid(it) == drag.uid }
            return section.getOrNull(at + drag.offset).takeIf { at >= 0 }
        }
    }
}

// ============================================================================ QueueEdit.kt

/** Moving several of the queue's songs at once (R11, #159), worked out apart from the player so it can be tested. */
object QueueEdit {
    /**
     * Q4 (1.8.8.5, #405): the line under the queue's title, "42 songs · 2 hr 50 min": how many [songs] are still to
     * come and how long they last (songs with no known length count, but add no time); null when nothing is to come.
     */
    fun summary(songs: List<com.prism.music.data.model.Song>): String? {
        if (songs.isEmpty()) return null
        val count = com.prism.music.data.model.songCount(songs.size)
        val sec = songs.sumOf { it.durationSec.coerceAtLeast(0).toLong() }
        val minutes = sec / 60
        if (minutes < 1) return count
        val h = minutes / 60
        val m = minutes % 60
        val length = if (h > 0) com.prism.music.tr(com.prism.music.R.string.hr_min, h, m) else com.prism.music.tr(com.prism.music.R.string.min, m)
        return "$count · $length"
    }

    /** What "Save the queue" sends to YouTube Music: [ids], and how many of the queue's phone files stayed out. */
    class ForYouTube(val ids: List<String>, val phoneFilesLeftOut: Int)

    /** The most songs "Save the queue" puts in a YouTube Music playlist. */
    const val SAVE_MAX = 300

    /**
     * #620: the ids "Save the queue" sends to YouTube Music, signed in, from [songs] (the playing song, then what's to
     * come). A file on the phone (YouTube has no copy of it: one in the request made the whole save fail), a live stream
     * or an episode stays out, as the signed-out save and "Add to playlist" leave them out; only YouTube video ids
     * ([com.prism.music.data.innertube.YouTubeMusic.videoIdsFor]), once each, in order, at most [SAVE_MAX].
     * Empty when nothing of the queue can go there: then YouTube isn't asked at all.
     */
    fun forYouTube(songs: List<com.prism.music.data.model.Song>): ForYouTube {
        val ids = com.prism.music.data.innertube.YouTubeMusic.videoIdsFor(songs.filter { !it.isLive && !it.isEpisode && !it.isLocal }.map { it.id })
        return ForYouTube(ids.take(SAVE_MAX), songs.filter { it.isLocal }.distinctBy { it.id }.size)
    }

    /** The player's moves (from, to) in order, the queue's order after them, and where autoplay's suggestions start. */
    class Plan(val moves: List<Pair<Int, Int>>, val order: List<Int>, val autoplayStart: Int)

    /**
     * Moves the songs at [indices] (of a queue of [size]) one after another: each comes out, and [to] gives its new place
     * in a running copy of the queue's order (the songs' original indices). The songs moved are the listener's from then
     * on, so autoplay's suggestions ([autoplayStart], -1 for none) start again at the first of theirs that stayed.
     */
    fun plan(size: Int, indices: List<Int>, autoplayStart: Int, to: (MutableList<Int>, Int) -> Int): Plan {
        val list = MutableList(size) { it }
        val moves = ArrayList<Pair<Int, Int>>()
        for (s in indices) {
            val from = list.indexOf(s)
            if (from < 0) continue
            list.removeAt(from)
            val at = to(list, s).coerceIn(0, list.size)
            list.add(at, s)
            moves += from to at
        }
        val moved = indices.toSet()
        val auto = if (autoplayStart < 0) -1 else list.indexOfFirst { it >= autoplayStart && it !in moved }.let { if (it < 0) list.size else it }
        return Plan(moves, list, auto)
    }

    /**
     * #368: Play next on a song already coming up moves it up instead of putting it in twice. [ahead]: the ids of the
     * songs still to come, in play order; [wanted]: the songs tapped. The places in [ahead] of the copies that make way
     * (the first copy of each song, so a list that holds a song twice keeps its other copy), lowest first.
     */
    fun copiesMovingUp(ahead: List<String>, wanted: List<String>): List<Int> {
        val taken = java.util.TreeSet<Int>()
        for (id in wanted) ahead.indices.firstOrNull { it !in taken && ahead[it] == id }?.let { taken += it }
        return taken.toList()
    }

    /**
     * Q1 (1.8.8.5, #428 #554 #568 #589 #599), "Add to queue puts songs: Next, in the order added": the queue index a
     * song added to the queue goes in at. [ahead]: the queue indices still to come, in play order (shuffled, the shuffled
     * order); [current]: the playing song's. It goes straight after the listener's own songs that come next (Play next's
     * and earlier adds), or straight after the playing song when there are none: the first add plays next, the second
     * after it. Shuffled, the queue index alone doesn't say where it plays: it's placed in the play order straight after
     * [nextInOrderAfter] (1.8.8.5 check: with the playing song last in the queue, or below the queued songs after a tap,
     * an add went to the end of the order or in front of the earlier adds).
     */
    fun nextInOrderSpot(ahead: List<Int>, current: Int, isQueued: (Int) -> Boolean): Int =
        nextInOrderAfter(ahead, current, isQueued) + 1

    /** The queue index of the song an add plays straight after: the last of the listener's songs that come next, or [current]. */
    fun nextInOrderAfter(ahead: List<Int>, current: Int, isQueued: (Int) -> Boolean): Int =
        ahead.takeWhile(isQueued).lastOrNull() ?: current

    /**
     * 1.8.8.5 check: the new list's songs (queue indices of [ids]) that go in when [kept] (the ids of the listener's queued
     * songs a new list keeps, I24) follow its first song at [start]: the list's own copy of a kept song that would play
     * later is left out, so the song plays once, as queued (shuffled every other song plays later; in order, those after
     * [start]). The song it starts on always stays.
     */
    fun listBesideKept(ids: List<String>, start: Int, kept: Set<String>, shuffled: Boolean): List<Int> =
        ids.indices.filter { i -> i == start || ids[i] !in kept || (!shuffled && i < start) }

    /**
     * I24 (1.8.8.5, Ege on Ko-fi): with "Next, in the order added", the songs a new list keeps from the queue it replaces:
     * the listener's own songs that came next ([ahead] in play order, from the one after the playing song), as "Next in
     * queue" listed them. They follow the new list's first song, as Spotify keeps its "Next in queue".
     */
    fun keptForNewList(ahead: List<Int>, isQueued: (Int) -> Boolean): List<Int> = ahead.takeWhile(isQueued)

    /**
     * Q1: tapping a song further on in the queue ([target], not shuffled) with "Next, in the order added": the listener's
     * own songs between the playing one ([current]) and it, which then follow it instead of being left behind.
     */
    fun carriedOnJump(current: Int, target: Int, isQueued: (Int) -> Boolean): List<Int> =
        if (target <= current) emptyList() else (current + 1 until target).filter(isQueued)

    /** The queue's sections, which between them list the songs in exactly the order they play. */
    class Sections<T>(val queued: List<T>, val upcoming: List<T>, val autoplay: List<T>)

    /**
     * #368: [order] (what's still to come, in play order) under the queue's headings. "Next in queue" is the listener's
     * songs that really come next; the rest stay where they play. It used to pick the listener's songs out from anywhere:
     * a song added to the queue was listed first though it plays after the list's own songs (Next seemed to skip it), and
     * a song tapped with Play next had its other copy, further down, listed right beside it.
     */
    fun <T> sections(order: List<T>, isQueued: (T) -> Boolean, isAutoplay: (T) -> Boolean): Sections<T> {
        val queued = order.takeWhile(isQueued)
        val rest = order.drop(queued.size)
        val upcoming = rest.takeWhile { !isAutoplay(it) }
        return Sections(queued, upcoming, rest.drop(upcoming.size))
    }

    /**
     * Where Undo puts a song taken out of the queue back (#149; Reddit, 1.8.1.1: "Undo does nothing"): its place in the
     * play order as it is when Undo is tapped. [order]: the songs' ids in play order now (the shuffled order while
     * shuffled); [now]: the playing song's place in it (-1: none). [after] / [before]: the songs it played after and
     * before when it went; [ahead]: it was still to come then; [near]: its place in the play order then.
     *
     * It goes back beside those songs (the nearest, for a song in the queue twice), on its own side of the playing song.
     * It used to go back by its old index, or (shuffled, 1.8.0) beside its neighbours matched as the player's items, so
     * once the song before it had finished (or a neighbour's item changed, as the next song's does when its stream is
     * lined up) it landed among the songs already played, or at the end of the shuffled order: out of sight.
     */
    fun undoSpot(order: List<String>, now: Int, after: String?, before: String?, ahead: Boolean, near: Int): Int {
        fun nearest(id: String?) = id?.let { order.indices.filter { i -> order[i] == it }.minByOrNull { i -> kotlin.math.abs(i - near) } }
        fun fits(spot: Int) = now < 0 || (if (ahead) spot > now else spot <= now)
        nearest(after)?.let { it + 1 }?.takeIf(::fits)?.let { return it }
        nearest(before)?.takeIf(::fits)?.let { return it }
        return when {
            now < 0 -> near.coerceIn(0, order.size)
            ahead -> near.coerceIn(now + 1, order.size)
            else -> near.coerceIn(0, now)
        }
    }
}

// ============================================================================ QueuePlace.kt

/**
 * #388 (1.8.3): where playback is in the queue, kept every [EVERY_MS] while playing. queue.json is only written when
 * the queue or the song changes (and on pause), so after a crash or Android closing Prism for memory the song started
 * again near 0. This is a few bytes in a file of its own; the queue's list isn't written again for it.
 */
@Serializable
data class QueuePlace(val songId: String, val index: Int, val positionMs: Long)

class PlaceKeeper(private val write: (QueuePlace) -> Unit) {
    private var last: QueuePlace? = null

    /** Called every [EVERY_MS] while playing: writes [now] only when playback moved on since the last write. */
    fun tick(now: QueuePlace?) {
        if (now == null || now.songId.isEmpty()) return
        val l = last
        if (l != null && l.songId == now.songId && l.index == now.index && abs(now.positionMs - l.positionMs) < MIN_MOVE_MS) return
        last = now
        write(now)
    }

    /** The queue itself was just saved with its own place: the next tick compares with that. */
    fun saved(now: QueuePlace?) { last = now }

    companion object {
        const val EVERY_MS = 10_000L
        private const val MIN_MOVE_MS = 2_000L

        /**
         * Where a restored queue starts: the kept place when it's newer than the queue file and its song is still in the
         * queue (at its index, else wherever it is), else the queue file's own place.
         */
        fun start(songIds: List<String>, index: Int, positionMs: Long, place: QueuePlace?, placeIsNewer: Boolean): Pair<Int, Long> {
            if (place == null || !placeIsNewer || songIds.isEmpty()) return index to positionMs
            val at = if (songIds.getOrNull(place.index) == place.songId) place.index else songIds.indexOf(place.songId)
            return if (at < 0) index to positionMs else at to place.positionMs.coerceAtLeast(0)
        }
    }
}

/**
 * Writes [text] to [target] whole or not at all (1.8.7, #388): to `<name>.tmp` beside it first, which then takes its
 * place, so a write cut short (Prism killed, the disk full) leaves the old file as it was. [write] is the writing
 * itself (a test's can fail midway).
 */
internal fun writeAtomically(target: File, text: String, write: (File, String) -> Unit = { f, t -> f.writeText(t) }) {
    val tmp = File(target.parentFile, target.name + ".tmp")
    try {
        write(tmp, text)
    } catch (e: Exception) {
        tmp.delete()
        throw e
    }
    val moved = runCatching {
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }.isSuccess || tmp.renameTo(target)
    // Neither worked (a file system without atomic moves): written in place, as before.
    if (!moved) { target.writeText(text); tmp.delete() }
}

// ============================================================================ QueueState.kt

enum class QueueKind { SINGLE, ALBUM, PLAYLIST, RADIO, LIBRARY, REPLAY, OTHER }

data class QueueSource(
    val kind: QueueKind,
    val title: String,
    /** Seed for autoplay / radio continuation. */
    val seedId: String? = null,
    /** The album, playlist or artist the queue was started from, so a play button for it can show pause. */
    val originId: String? = null,
    /** The album or playlist itself, as a card that opens it: Home's Recently played can list it (#196). */
    val page: com.prism.music.data.model.BrowseItem? = null,
) {
    /** A radio started from one song: it keeps going with similar music, Autoplay or not. */
    val isSongRadio: Boolean get() = kind == QueueKind.RADIO && seedId != null
}

/** Shared queue bookkeeping between the UI-facing [PlayerConnection] and [PlaybackService]. */
class QueueState {
    val source = MutableStateFlow(QueueSource(QueueKind.OTHER, ""))
    /** audio track id -> official music video id */
    val counterparts = ConcurrentHashMap<String, String>()
    /** ids YouTube had no music video for: not asked again for an hour (a bad moment shouldn't hide one all session). */
    val noVideo = NoVideo()

    class NoVideo {
        private val at = ConcurrentHashMap<String, Long>()
        fun add(id: String) { at[id] = System.currentTimeMillis() }
        operator fun contains(id: String): Boolean {
            val t = at[id] ?: return false
            if (System.currentTimeMillis() - t < RETRY_MS) return true
            at.remove(id)
            return false
        }
        private companion object { const val RETRY_MS = 60 * 60_000L }
    }
    @Volatile var autoplayContinuation: String? = null
    /** The other song's radio this queue moved on to when its own ran dry (No repeats this session), and for which queue. */
    @Volatile private var reseeded: Pair<QueueSource, String>? = null
    fun reseed(source: QueueSource, seed: String) { reseeded = source to seed }
    /** The radio [source] moved on to, if it did. A new queue is a new source, so it starts from its own again. */
    fun reseededFor(source: QueueSource): String? = reseeded?.takeIf { it.first === source }?.second
    @Volatile var autoplayLoading = false
    /** A long list's later pages are still on their way into the queue (#356): autoplay's suggestions wait for them. */
    @Volatile var filling = false
    /** Index in the queue where autoplay suggestions begin (-1 when none). */
    val autoplayStart = MutableStateFlow(-1)
    /** Songs the listener added themselves (Play next, Add to queue) and hasn't reached yet: "Next in queue". */
    val userQueued = MutableStateFlow<Set<String>>(emptySet())
    /** Playing along with a Listen Together host: their queue decides what's next (no autoplay or skipping here). */
    @Volatile var followingHost = false
    /** Smart Shuffle: shuffle with recommendations mixed in (the shuffle button's third state). */
    val smartShuffle = MutableStateFlow(false)
    /** The songs Smart Shuffle added (marked ✦ in the queue, counted as "smart" plays). */
    val smartPicks = MutableStateFlow<Set<String>>(emptySet())
    /**
     * Counts the queues that started in Smart Shuffle. A list taking Smart Shuffle over from the queue before it (#416)
     * turns [smartShuffle] off and on again inside one call, which its collectors never see (same value as before).
     */
    val smartStarted = MutableStateFlow(0)
    /** What the playback service follows: true when Smart Shuffle's picks should go in (turned on, or a new queue in it), false when they leave. */
    val smartOn: Flow<Boolean> = merge(smartShuffle.drop(1), smartStarted.drop(1).map { true })

    /** Queues Smart Shuffle can add to: the listener's own lists, not radios (already all recommendations). */
    fun smartAllowed(): Boolean = !followingHost && source.value.kind in setOf(QueueKind.PLAYLIST, QueueKind.ALBUM, QueueKind.LIBRARY)
}

// ============================================================================ QuickScan.kt

/**
 * DJ mode's quick look at a song: its key, tempo and loudness from three 25-second stretches (a quarter, half and three
 * quarters of the way in) instead of the whole song. Only those stretches are fetched (by range, through [RangedSource])
 * and decoded, about a third of the work, so DJ mode can order a queue in seconds rather than minutes. Crossfade's and
 * Normalize's own scans still read the whole song (their edges and exact loudness need it).
 */
object QuickScan {
    /** The stretches to hear, as (start, length) in ms: three in the body of the song, or a short song whole. */
    fun windows(durationMs: Long): List<Pair<Long, Long>> =
        if (durationMs < WHOLE_BELOW_MS) listOf(0L to durationMs.coerceAtLeast(1))
        else listOf(0.25, 0.5, 0.75).map { f -> ((durationMs * f).toLong() - WINDOW_MS / 2).coerceAtLeast(0) to WINDOW_MS }

    /** [brightness]: [Energy.brightness] over the stretches (1.8.3), from the same band features as the tempo. */
    class Result(val key: MusicKey?, val tempo: Tempo?, val lufs: Float?, val brightness: Double? = null)

    /** The key from all the stretches together, the tempo from the one with the clearest beat, the loudness over all. */
    fun analyse(pieces: List<FloatArray>, rate: Int): Result {
        val all = FloatArray(pieces.sumOf { it.size }).also { out -> var at = 0; pieces.forEach { p -> p.copyInto(out, at); at += p.size } }
        val key = runCatching { KeyDetector.detect(all, rate) }.getOrNull()
        val frameMs = (rate / 100) * 1000.0 / rate
        val bands = pieces.map { p -> runCatching { VideoSync.bandFeatures(p, rate) }.getOrNull() }
        val tempo = bands.mapNotNull { b -> b?.let { runCatching { Tempo.analyze(it, frameMs) }.getOrNull() } }
            .maxByOrNull { it.confidence }
        val brightness = bands.mapNotNull { b -> b?.let(Energy::brightness) }.takeIf { it.isNotEmpty() }?.average()
        val lufs = MixTempo.integratedLoudness(all, rate)?.let { it + MONO_TO_STEREO_DB }
        return Result(key, tempo, lufs, brightness)
    }

    /**
     * Decodes [windows] of the extractor's selected audio track [track] to mono at about 11 kHz, one piece per window.
     * Null when it can't be decoded.
     */
    fun decode(ex: MediaExtractor, track: Int, windows: List<Pair<Long, Long>>): Pair<List<FloatArray>, Int>? {
        val fmt = ex.getTrackFormat(track)
        val dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME) ?: return null)
        try {
            dec.configure(fmt, null, null, 0)
            dec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var factor = max(1, rate / 11025)
            val pieces = ArrayList<FloatArray>()
            val mono = Downmix()
            val info = MediaCodec.BufferInfo()
            for ((startMs, lengthMs) in windows) {
                val from = startMs * 1000
                val to = (startMs + lengthMs) * 1000
                ex.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                dec.flush()
                var out = FloatArray(((lengthMs / 1000.0 + 1) * rate / factor).toInt().coerceAtLeast(1024))
                var count = 0
                mono.restart()
                var inputDone = false
                var idle = 0
                while (true) {
                    if (!inputDone) {
                        val i = dec.dequeueInputBuffer(5_000)
                        if (i >= 0) {
                            val size = runCatching { ex.readSampleData(dec.getInputBuffer(i)!!, 0) }.getOrDefault(-1)
                            if (size < 0 || ex.sampleTime > to + 250_000) {
                                dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    MixTempo.ease()
                    val o = dec.dequeueOutputBuffer(info, 5_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = dec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                        if (pieces.isEmpty() && count == 0) factor = max(1, rate / 11025)
                    } else if (o >= 0) {
                        if (info.presentationTimeUs in from until to && info.size > 0) {
                            val buf = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val frames = info.size / (channels * (if (isFloat) 4 else 2))
                            mono.add(buf, frames, channels, isFloat, factor) { v ->
                                if (count == out.size) out = out.copyOf(out.size * 2)
                                out[count++] = v
                            }
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    } else if (inputDone && o == MediaCodec.INFO_TRY_AGAIN_LATER && ++idle > 200) {
                        break
                    }
                }
                if (count > 0) pieces += out.copyOf(count)
            }
            val sr = rate / factor
            return if (pieces.sumOf { it.size } >= sr * 10) pieces to sr else null
        } finally {
            runCatching { dec.stop() }
            runCatching { dec.release() }
        }
    }

    private const val WINDOW_MS = 25_000L
    /** A song shorter than this is heard whole. */
    private const val WHOLE_BELOW_MS = 100_000L
    /** As [MixTempo]'s full scan: mono reads about 3 dB under the two channels counted apart. */
    private const val MONO_TO_STEREO_DB = 3.0f
}

/**
 * A stream's bytes on demand, in [BLOCK]-sized pieces fetched with range requests (kept, the last few), so a decoder
 * that seeks to a few stretches of a song downloads only those, not the whole file.
 */
class RangedSource(private val http: OkHttpClient, private val url: String, private val length: Long) : MediaDataSource() {
    private val blocks = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > 12
    }
    /** Bytes downloaded so far. */
    var fetched = 0L
        private set
    /** A read that failed, if one did. */
    @Volatile var failure: IOException? = null
        private set

    override fun getSize(): Long = length

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= length || size <= 0) return -1
        val index = position / BLOCK
        val block = synchronized(blocks) { blocks[index] } ?: fetch(index).also { synchronized(blocks) { blocks[index] = it } }
        val inBlock = (position - index * BLOCK).toInt()
        val n = minOf(size, block.size - inBlock)
        if (n <= 0) return -1
        System.arraycopy(block, inBlock, buffer, offset, n)
        return n
    }

    private fun fetch(index: Long): ByteArray {
        val from = index * BLOCK
        val to = minOf(length, from + BLOCK) - 1
        try {
            http.newCall(Request.Builder().url(url).header("Range", "bytes=$from-$to").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("audio returned HTTP ${r.code}")
                return r.body.bytes().also { fetched += it.size }
            }
        } catch (e: IOException) {
            failure = e
            throw e
        }
    }

    override fun close() = synchronized(blocks) { blocks.clear() }

    private companion object { const val BLOCK = 512L * 1024 }
}

// ============================================================================ RadioNotice.kt

/**
 * "Radio started" (Reddit, 1.8.8: the Radio buttons gave only a small vibration). A Radio button asks for the notice
 * ([asked]) with the radio's queue; it's said once that radio's first songs are in the queue ([take]), so a radio that
 * never gets going (no connection, the explicit filter, another queue started meanwhile) says nothing new.
 */
class RadioNotice {
    @Volatile private var waiting: QueueSource? = null

    fun asked(source: QueueSource) { waiting = source }

    /** True once: when [source] is the radio asked for and [added] songs joined it. */
    fun take(source: QueueSource, added: Int): Boolean {
        if (added <= 0 || waiting !== source) return false
        waiting = null
        return true
    }
}
