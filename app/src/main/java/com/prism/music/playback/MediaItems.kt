package com.prism.music.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes

const val EXTRA_SONG = "prism.song"
const val EXTRA_VIDEO = "prism.video"
const val EXTRA_YOUTUBE_ONLY = "prism.youtube_only"
const val EXTRA_VIDEO_MAX_HEIGHT = "prism.video_max_height"

/**
 * prism://audio/<id>[?video=<videoId>&vh=<maxHeight>] – resolved to a real stream URL at load time.
 * Live streams are prism://live/<id>, resolved to their HLS manifest, which carries the picture too: their video mode
 * keeps the same URI (so switching doesn't reload the stream) and only turns the video track on.
 */
fun Song.toMediaItem(
    videoId: String? = null,
    youtubeOnly: Boolean = YouTubeVideoRegistry.isYouTubeOnly(id),
    videoMaxHeight: Int? = videoId?.let { YouTubeVideoRegistry.liveMaxHeightOf(it) },
): MediaItem {
    val uri = if (isLive) Uri.Builder().scheme("prism").authority("live").appendPath(id).build()
    else Uri.Builder().scheme("prism").authority("audio").appendPath(id).apply {
        if (videoId != null) {
            appendQueryParameter("video", videoId)
            if (videoMaxHeight != null && videoMaxHeight > 0) {
                appendQueryParameter("vh", videoMaxHeight.toString())
            }
        }
        // The listener's own upload (#101): asked for as their account from the start.
        if (isUpload) appendQueryParameter("upload", "1")
    }.build()
    val extras = Bundle().apply {
        putString(EXTRA_SONG, InnerTube.json.encodeToString(Song.serializer(), this@toMediaItem))
        if (videoId != null) putString(EXTRA_VIDEO, videoId)
        if (youtubeOnly) putBoolean(EXTRA_YOUTUBE_ONLY, true)
        if (videoMaxHeight != null && videoMaxHeight > 0) putInt(EXTRA_VIDEO_MAX_HEIGHT, videoMaxHeight)
    }
    // #328: shown as the version picked to play in its place (the item itself stays the song, for history and likes).
    val shown = com.prism.music.data.SongVersions.shownOf(this)
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .setCustomCacheKey(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(shown.title)
                .setArtist(shown.artistText)
                .setAlbumTitle(shown.album?.title)
                // The cover picked for the song or its album (#305), or a file's own (#350), through the artwork provider:
                // a car or a watch can't open Prism's files, nor Android's album art without its own permission.
                .setArtworkUri(com.prism.music.data.PlaylistCovers.artOf(this@toMediaItem).let { art ->
                    if (art != null && (art.startsWith("file:") || art.startsWith(ArtworkProvider.LOCAL_ALBUM_ART))) ArtworkProvider.contentUri(art)
                    else hiRes(art, 544)?.let(Uri::parse)
                })
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(if (isEpisode) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(extras)
                .build()
        )
        .build()
}

fun MediaItem.toSong(): Song? = mediaMetadata.extras?.getString(EXTRA_SONG)?.let {
    runCatching { InnerTube.json.decodeFromString(Song.serializer(), it) }.getOrNull()
}

val MediaItem.videoModeId: String? get() = mediaMetadata.extras?.getString(EXTRA_VIDEO)

val MediaItem.isYouTubeOnly: Boolean
    get() = mediaMetadata.extras?.getBoolean(EXTRA_YOUTUBE_ONLY, false) == true ||
        YouTubeVideoRegistry.isYouTubeOnly(mediaId)

val MediaItem.videoMaxHeightOverride: Int?
    get() = mediaMetadata.extras?.getInt(EXTRA_VIDEO_MAX_HEIGHT, 0)?.takeIf { it > 0 }
