package com.prism.music.playback

import com.prism.music.AppContainer
import com.prism.music.data.innertube.YouTubeVideoItem
import com.prism.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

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
