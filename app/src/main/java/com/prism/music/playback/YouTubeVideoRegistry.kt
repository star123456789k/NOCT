package com.prism.music.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight metadata remembered for direct YouTube channel videos (vlogs, behind-the-scenes,
 * teasers, Shorts, Watch Later items, and offline video downloads).
 */
data class YouTubeVideoMeta(
    val videoId: String,
    val channelId: String? = null,
    val channelName: String? = null,
    val viewCountText: String? = null,
    val publishedText: String? = null,
    val isShort: Boolean = false,
    val isLive: Boolean = false,
    val youtubeOnly: Boolean = false,
)

/**
 * Process-wide registry tracking:
 * 1. Which video IDs are non-music YouTube uploads (`YOUTUBE_ONLY`), so they stay excluded from
 *    Replay listening stats, history, and music recommendations (`집계 제외`) without mutating
 *    Room DB schemas.
 * 2. Per-video metadata (channel, views, publish date, Shorts flag) for player badges and offline
 *    rendering.
 * 3. Per-video requested resolution overrides for live quality switching and per-download quality
 *    selection (`360p / 480p / 720p / 1080p / 1440p`).
 */
object YouTubeVideoRegistry {
    private const val PREFS = "noct_youtube_video_registry_v1"
    private const val KEY_YOUTUBE_ONLY_IDS = "youtube_only_ids"
    private const val KEY_DOWNLOAD_HEIGHT_PREFIX = "dl_h_"
    private const val MAX_PERSISTED_IDS = 1500

    /** Allowed quality presets for in-app playback and offline video download pickers. */
    val QUALITY_PRESETS: List<Int> = listOf(1080, 720, 480, 360)
    val LIVE_QUALITY_PRESETS: List<Int> = listOf(1440, 1080, 720, 480, 360)

    private val youtubeOnlyIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val metadata = ConcurrentHashMap<String, YouTubeVideoMeta>()
    private val downloadHeights = ConcurrentHashMap<String, Int>()
    private val liveHeights = ConcurrentHashMap<String, Int>()

    private val _activeVideoMaxHeight = MutableStateFlow<Int?>(null)
    /** Active per-session video max height override for the currently playing video (null = follow Settings). */
    val activeVideoMaxHeight: StateFlow<Int?> = _activeVideoMaxHeight.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val ctx = context.applicationContext
            appContext = ctx
            runCatching {
                val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                prefs.getStringSet(KEY_YOUTUBE_ONLY_IDS, emptySet())?.let { youtubeOnlyIds.addAll(it) }
                prefs.all.forEach { (k, v) ->
                    if (k.startsWith(KEY_DOWNLOAD_HEIGHT_PREFIX) && v is Int && v > 0) {
                        downloadHeights[k.removePrefix(KEY_DOWNLOAD_HEIGHT_PREFIX)] = v
                    }
                }
            }
            loaded = true
        }
    }

    /** Marks [videoId] as a non-music YouTube-only upload (`YOUTUBE_ONLY`, excluded from Replay/stats). */
    fun markYouTubeOnly(videoId: String, youtubeOnly: Boolean = true) {
        if (videoId.isBlank()) return
        val changed = if (youtubeOnly) youtubeOnlyIds.add(videoId) else youtubeOnlyIds.remove(videoId)
        metadata.compute(videoId) { _, prev ->
            (prev ?: YouTubeVideoMeta(videoId)).copy(youtubeOnly = youtubeOnly)
        }
        if (changed) persistYouTubeOnlyIds()
    }

    fun isYouTubeOnly(videoId: String?): Boolean = !videoId.isNullOrBlank() && videoId in youtubeOnlyIds

    fun putMeta(meta: YouTubeVideoMeta) {
        if (meta.videoId.isBlank()) return
        metadata[meta.videoId] = meta
        if (meta.youtubeOnly) markYouTubeOnly(meta.videoId, true)
    }

    fun metaOf(videoId: String?): YouTubeVideoMeta? = videoId?.let { metadata[it] }

    /** Stores the resolution chosen in the Download Quality Picker for [videoId]. */
    fun setDownloadMaxHeight(videoId: String, maxHeight: Int) {
        if (videoId.isBlank() || maxHeight <= 0) return
        val clamped = maxHeight.coerceIn(144, 2160)
        downloadHeights[videoId] = clamped
        runCatching {
            appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.edit()
                ?.putInt(KEY_DOWNLOAD_HEIGHT_PREFIX + videoId, clamped)
                ?.apply()
        }
    }

    fun downloadMaxHeightOf(videoId: String?): Int? = videoId?.let { downloadHeights[it] }

    /** Sets the live streaming video resolution override for [videoId] (null resets to global Settings). */
    fun setLiveMaxHeight(videoId: String, maxHeight: Int?) {
        if (videoId.isBlank()) return
        if (maxHeight == null || maxHeight <= 0) {
            liveHeights.remove(videoId)
            _activeVideoMaxHeight.value = null
        } else {
            val clamped = maxHeight.coerceIn(144, 2160)
            liveHeights[videoId] = clamped
            _activeVideoMaxHeight.value = clamped
        }
    }

    fun liveMaxHeightOf(videoId: String?): Int? = videoId?.let { liveHeights[it] }

    fun syncActiveVideo(videoId: String?) {
        _activeVideoMaxHeight.value = videoId?.let { liveHeights[it] }
    }

    /**
     * Pure decision rule: returns true when playback of [songId] must NOT be counted in
     * Replay listening stats, play history, taste/recommendations, or YTM playback registration.
     */
    fun isExcludedFromMusicStats(
        songId: String?,
        isEpisode: Boolean = false,
        extraYouTubeOnly: Boolean = false,
    ): Boolean = isEpisode || extraYouTubeOnly || isYouTubeOnly(songId)

    /**
     * Rough estimated download size (in bytes) for a video of [durationSec] seconds at [maxHeight]p
     * (H.264 video + 128kbps audio), for display inside the Download Quality Picker sheet.
     */
    fun estimateVideoDownloadBytes(durationSec: Int, maxHeight: Int): Long {
        val sec = durationSec.takeIf { it > 0 } ?: 240
        val totalKbps = when {
            maxHeight >= 1440 -> 6200L
            maxHeight >= 1080 -> 3400L
            maxHeight >= 720 -> 1850L
            maxHeight >= 480 -> 950L
            else -> 520L
        }
        return sec.toLong() * totalKbps * 125L
    }

    /** Formats bytes compactly (e.g. `42 MB`, `1.2 GB`) for quality picker rows. */
    fun formatSizeCompact(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val mb = bytes / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0)
            mb >= 10.0 -> "${mb.toInt()} MB"
            else -> String.format(java.util.Locale.US, "%.1f MB", mb)
        }
    }

    private fun persistYouTubeOnlyIds() {
        val ctx = appContext ?: return
        val snapshot = if (youtubeOnlyIds.size > MAX_PERSISTED_IDS) {
            youtubeOnlyIds.take(MAX_PERSISTED_IDS).toSet()
        } else {
            youtubeOnlyIds.toSet()
        }
        runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putStringSet(KEY_YOUTUBE_ONLY_IDS, snapshot)
                .apply()
        }
    }

    /** Test helper to clear in-memory state cleanly between unit tests. */
    internal fun resetForTest() {
        youtubeOnlyIds.clear()
        metadata.clear()
        downloadHeights.clear()
        liveHeights.clear()
        _activeVideoMaxHeight.value = null
    }
}
