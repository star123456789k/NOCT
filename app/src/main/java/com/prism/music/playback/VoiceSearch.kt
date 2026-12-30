package com.prism.music.playback

import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import com.prism.music.AppContainer
import com.prism.music.data.innertube.YouTubeVideoItem
import com.prism.music.data.model.Song
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What a spoken "play … on Prism" asks for (1.8.1, Reddit: Android Auto's voice button did nothing for Prism). The
 * Assistant and Gemini send the words they heard ([MediaStore.EXTRA_MEDIA_FOCUS] says what kind of thing they took it for,
 * with the artist, album, title, genre or playlist they made out beside it), to the phone's activity or, in the car, to
 * the media session. Before, every request was looked up as a song: "play Taylor Swift" played one song, "play my liked
 * songs" a song called that, and a request with nothing found cleared what was playing.
 */
sealed interface VoiceRequest {
    /** Shuffle what's found ("shuffle my liked songs"). */
    val shuffle: Boolean

    /** "Play music on Prism": nothing named, so carry on with the last queue. */
    data object Resume : VoiceRequest { override val shuffle = false }

    /** "Play my liked songs". */
    data class Liked(override val shuffle: Boolean = false) : VoiceRequest

    /** "Play my downloads". */
    data class Downloads(override val shuffle: Boolean = false) : VoiceRequest

    /** "Play Taylor Swift" with the artist focus: the artist's top songs. */
    data class Artist(val name: String, override val shuffle: Boolean = false) : VoiceRequest

    /** "Play the album Midnights": the album, from its first song. */
    data class Album(val title: String, val artist: String?, override val shuffle: Boolean = false) : VoiceRequest

    /** "Play my playlist Road trip": one of the listener's own playlists by name, else a playlist found by it. */
    data class Playlist(val name: String, override val shuffle: Boolean = false) : VoiceRequest

    /** A song ("play Anti-Hero by Taylor Swift"), or a genre: the best song, then a radio from it. */
    data class Song(val text: String, override val shuffle: Boolean = false) : VoiceRequest

    /** Anything else: whatever Search's Top result is (an artist, album, playlist or song). */
    data class Top(val text: String, override val shuffle: Boolean = false) : VoiceRequest
}

/** Nothing to play for a voice request: the session's answer fails, so the queue playing stays as it was. */
class VoiceNotFound(val request: VoiceRequest) : Exception("Nothing to play for $request")

object VoiceSearch {
    const val FOCUS_ARTIST = MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE
    const val FOCUS_ALBUM = MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE
    const val FOCUS_SONG = MediaStore.Audio.Media.ENTRY_CONTENT_TYPE
    const val FOCUS_PLAYLIST = MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE
    const val FOCUS_GENRE = MediaStore.Audio.Genres.ENTRY_CONTENT_TYPE
    /** "Any kind": what the Assistant sends for a request it couldn't place ("play music on Prism" too). */
    const val FOCUS_ANY = "vnd.android.cursor.item/*"

    /** The request in [query] and the voice extras beside it (an intent's, or the media session's play-from-search). */
    fun parse(query: String?, extras: Bundle?): VoiceRequest = parse(
        query,
        focus = extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS),
        title = extras?.getString(MediaStore.EXTRA_MEDIA_TITLE),
        artist = extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST),
        album = extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM),
        genre = extras?.getString(MediaStore.EXTRA_MEDIA_GENRE),
        playlist = extras?.getString(MediaStore.EXTRA_MEDIA_PLAYLIST),
    )

    /** The voice extras that [parse] reads, copied out of an intent's [from] (null when there are none). */
    fun extrasOf(from: Bundle?): Bundle? {
        if (from == null) return null
        val out = Bundle()
        for (key in KEYS) from.getString(key)?.let { out.putString(key, it) }
        return out.takeIf { !it.isEmpty }
    }

    private val KEYS = listOf(
        MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.EXTRA_MEDIA_TITLE, MediaStore.EXTRA_MEDIA_ARTIST, MediaStore.EXTRA_MEDIA_ALBUM,
        MediaStore.EXTRA_MEDIA_GENRE, MediaStore.EXTRA_MEDIA_PLAYLIST,
    )

    fun parse(
        query: String?,
        focus: String? = null,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        genre: String? = null,
        playlist: String? = null,
    ): VoiceRequest {
        var text = clean(query)
        // "Shuffle …": the Assistant usually keeps the word in what it heard.
        val shuffle = SHUFFLE.containsMatchIn(text)
        text = text.replace(SHUFFLE, "").trim()
        val t = clean(title)
        val ar = clean(artist)
        val al = clean(album)
        val g = clean(genre)
        val pl = clean(playlist)
        // Words of its own first: "my liked songs" is the listener's, whatever kind the Assistant took it for.
        val own = pl.ifEmpty { text }
        if (LIKED.matches(own)) return VoiceRequest.Liked(shuffle)
        if (DOWNLOADS.matches(own)) return VoiceRequest.Downloads(shuffle)
        return when (focus) {
            FOCUS_ARTIST -> ar.ifEmpty { text }.takeIf { it.isNotEmpty() }?.let { VoiceRequest.Artist(it, shuffle) }
            FOCUS_ALBUM -> al.ifEmpty { text }.takeIf { it.isNotEmpty() }?.let { VoiceRequest.Album(it, ar.ifEmpty { null }, shuffle) }
            FOCUS_PLAYLIST -> pl.ifEmpty { text }.takeIf { it.isNotEmpty() }?.let { VoiceRequest.Playlist(it, shuffle) }
            FOCUS_SONG -> (if (t.isNotEmpty()) listOf(t, ar).filter { it.isNotEmpty() }.joinToString(" ") else text)
                .takeIf { it.isNotEmpty() }?.let { VoiceRequest.Song(it, shuffle) }
            FOCUS_GENRE -> g.ifEmpty { text }.takeIf { it.isNotEmpty() }?.let { VoiceRequest.Song(it, shuffle) }
            else -> null
        } ?: when {
            text.isNotEmpty() -> VoiceRequest.Top(text, shuffle)
            // No words, but the parts were made out ("play Midnights by Taylor Swift" sent in pieces).
            al.isNotEmpty() -> VoiceRequest.Album(al, ar.ifEmpty { null }, shuffle)
            t.isNotEmpty() -> VoiceRequest.Song(listOf(t, ar).filter { it.isNotEmpty() }.joinToString(" "), shuffle)
            ar.isNotEmpty() -> VoiceRequest.Artist(ar, shuffle)
            pl.isNotEmpty() -> VoiceRequest.Playlist(pl, shuffle)
            g.isNotEmpty() -> VoiceRequest.Song(g, shuffle)
            shuffle -> VoiceRequest.Liked(true)
            else -> VoiceRequest.Resume
        }
    }

    /** What was heard, without "on Prism" (when the Assistant leaves it in) or a leading "play". */
    private fun clean(s: String?): String {
        var t = s?.trim().orEmpty()
        if (t.isEmpty()) return t
        t = t.replace(ON_PRISM, "").replace(PLAY, "").trim()
        return t.replace(SPACES, " ")
    }

    /** Whether [name] is the playlist the listener named ([spoken]): the same words, or all of them in it. */
    fun names(name: String, spoken: String): Int {
        val a = words(name)
        val b = words(spoken)
        if (a.isEmpty() || b.isEmpty()) return 0
        return when {
            a == b -> 3
            a.joinToString("") == b.joinToString("") -> 3
            a.containsAll(b) -> 2
            b.containsAll(a) && a.size >= 2 -> 1
            else -> 0
        }
    }

    private fun words(s: String): List<String> =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(DIACRITICS, "").split(NOT_WORD).filter { it.isNotEmpty() && it !in FILLER }

    private val FILLER = setOf("my", "the", "playlist", "a")
    private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val SPACES = Regex("\\s+")
    private val ON_PRISM = Regex("(^|\\s+)(on|in|from|with|using)\\s+prism(\\s+music)?\\s*$", RegexOption.IGNORE_CASE)
    private val PLAY = Regex("^play\\s+", RegexOption.IGNORE_CASE)
    private val SHUFFLE = Regex("^shuffle\\b\\s*|\\s*\\bon shuffle$|\\s*\\bshuffled$", RegexOption.IGNORE_CASE)
    private val LIKED = Regex(
        "^(my\\s+)?((liked|favou?rite|loved)\\s+(songs|music|tracks)|likes|favou?rites|(songs|music)\\s+i\\s+(like|liked|love))$",
        RegexOption.IGNORE_CASE,
    )
    private val DOWNLOADS = Regex("^(my\\s+)?(downloads|downloaded\\s+(songs|music)|offline\\s+(songs|music))$", RegexOption.IGNORE_CASE)
}

// ============================================================================ YouTubePlaybackRouter.kt

/**
 * Result of classifying a tapped YouTube channel/playlist/Watch Later video:
 * - [MusicSupported]: YouTube Music recognizes this video as an official music video / track,
 *   so NOCT plays it in **Music+Video mode** (video active immediately, Song↔Video switch works,
 *   synced lyrics, AI translation, and Replay stats work normally).
 * - [YouTubeOnly]: General YouTube upload (vlog, behind-the-scenes, talk, teaser, Shorts, etc.),
 *   so NOCT plays it in **In-App YouTube Watch mode** (`EXTRA_YOUTUBE_ONLY = true`, excluded from
 *   Replay stats/history/recommendations, YouTube related Up Next, resolution & speed controls).
 */
sealed interface MusicEligibility {
    data class MusicSupported(
        val counterpartSong: Song,
        val videoId: String,
    ) : MusicEligibility

    data class YouTubeOnly(
        val videoSong: Song,
    ) : MusicEligibility
}

/**
 * Hybrid playback router for direct YouTube videos ("Watch on YouTube Music" experience inside NOCT).
 */
object YouTubePlaybackRouter {
    private const val ELIGIBILITY_TIMEOUT_MS = 2_000L
    private const val MAX_DURATION_DELTA_SEC = 90

    private val eligibilityCache = ConcurrentHashMap<String, MusicEligibility>()

    private val NON_MUSIC_TITLE_REGEX = Regex(
        pattern = """(?i)(\b(vlog|behind|making|teaser|trailer|interview|commentary|reaction|unboxing|q&a|qna|ep\.\s*\d+|episode\s*\d+|challenge|shorts|practice|rehearsal|highlight|recap|talk|podcast|mukbang|grwm)\b|\[.*?(tv|vlog|behind|making|log)\b|비하인드|메이킹|티저|예고|인터뷰|리액션|언박싱|브이로그|챌린지|연습실|안무\s*연습|하이라이트|토크|코멘터리|쇼츠|먹방)""",
    )

    /**
     * Resolves whether [video] is supported as a YouTube Music song (with an official audio track)
     * or should play as an in-app YouTube-only video (`YOUTUBE_ONLY`, excluded from Replay stats).
     */
    suspend fun resolveEligibility(
        c: AppContainer,
        video: YouTubeVideoItem,
        artistIdFallback: String? = null,
    ): MusicEligibility {
        val videoSong = video.toSong(artistIdFallback)
        // Shorts and live streams always play directly in YouTube watch mode.
        if (video.isShort || video.isLive) {
            return markYouTubeOnlyAndReturn(video, videoSong)
        }
        eligibilityCache[video.videoId]?.let { return it }

        // Already classified offline/persisted as YouTube-only? Respect it offline.
        if (!c.network.isOnline() && YouTubeVideoRegistry.isYouTubeOnly(video.videoId)) {
            return MusicEligibility.YouTubeOnly(videoSong)
        }

        val resolved = withContext(Dispatchers.IO) {
            withTimeoutOrNull(ELIGIBILITY_TIMEOUT_MS) {
                // 1. Exact YouTube Music watch-queue pairing for THIS exact videoId (highest precision).
                val nextPair = runCatching {
                    c.ytm.next(video.videoId, null).videoSongs()[video.videoId]
                }.getOrNull()
                if (nextPair != null && isDurationCompatibleForMusicMatch(video.durationSec, nextPair.durationSec)) {
                    c.plays.learnAll(listOf(video.videoId to nextPair), com.prism.music.data.meta.PairSource.PLAYLIST)
                    c.queue.counterparts[nextPair.id] = video.videoId
                    return@withTimeoutOrNull MusicEligibility.MusicSupported(nextPair, video.videoId)
                }

                // 2. Guard: if the title clearly indicates a vlog / behind-the-scenes / teaser / talk,
                // never run fuzzy title search (prevents matching a 15-min vlog to a 3-min song!).
                if (isLikelyNonMusicTitle(video.title) || video.durationSec > 600) {
                    return@withTimeoutOrNull null
                }

                // 3. Cached or YTM title/artist pairing via PlaysAs / songForVideo with strict duration check.
                val paired = runCatching { c.player.songFor(videoSong, timeoutMs = 1_500L) }.getOrNull()
                if (paired != null && isDurationCompatibleForMusicMatch(video.durationSec, paired.durationSec)) {
                    c.queue.counterparts[paired.id] = video.videoId
                    return@withTimeoutOrNull MusicEligibility.MusicSupported(paired, video.videoId)
                }
                null
            }
        }

        return if (resolved != null) {
            YouTubeVideoRegistry.markYouTubeOnly(video.videoId, false)
            eligibilityCache[video.videoId] = resolved
            resolved
        } else {
            markYouTubeOnlyAndReturn(video, videoSong)
        }
    }

    private fun markYouTubeOnlyAndReturn(video: YouTubeVideoItem, videoSong: Song): MusicEligibility.YouTubeOnly {
        YouTubeVideoRegistry.putMeta(
            YouTubeVideoMeta(
                videoId = video.videoId,
                channelId = video.channelId,
                channelName = video.channelName,
                viewCountText = video.viewCountText,
                publishedText = video.publishedText,
                isShort = video.isShort,
                isLive = video.isLive,
                youtubeOnly = true,
            ),
        )
        return MusicEligibility.YouTubeOnly(videoSong).also {
            eligibilityCache[video.videoId] = it
        }
    }

    /** True when the title strongly indicates non-music YouTube content (vlog, behind, teaser, etc.). */
    internal fun isLikelyNonMusicTitle(title: String): Boolean =
        title.isNotBlank() && NON_MUSIC_TITLE_REGEX.containsMatchIn(title)

    /**
     * Checks that a candidate music audio counterpart's duration is close enough to the video's
     * duration so a long vlog or short teaser never falsely binds to a music track.
     */
    internal fun isDurationCompatibleForMusicMatch(videoSec: Int, songSec: Int): Boolean {
        if (videoSec <= 0 || songSec <= 0) return true
        // Very short clips (< 45s) are teasers/shorts, not full music videos.
        if (videoSec < 45 && songSec >= 90) return false
        return abs(videoSec - songSec) <= MAX_DURATION_DELTA_SEC
    }

    internal fun clearCacheForTest() {
        eligibilityCache.clear()
    }
}

// ============================================================================ YouTubeVideoRegistry.kt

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
