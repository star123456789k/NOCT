package com.prism.music.ui.screens

import com.prism.music.data.model.Song

/**
 * Downloads' separation between Songs and YouTube Videos:
 * - [SONGS]: audio music tracks (excludes YouTube-only uploads and direct video rows).
 * - [VIDEOS]: direct YouTube videos (`isYouTubeOnly` or `song.isVideo`) and songs with a downloaded music video ([videoSaved]).
 */
internal enum class DownloadKind {
    ALL, SONGS, VIDEOS;

    fun shows(
        song: Song,
        videoSaved: Boolean,
        youtubeOnly: Boolean = com.prism.music.playback.YouTubeVideoRegistry.isYouTubeOnly(song.id),
    ): Boolean = when (this) {
        ALL -> true
        SONGS -> !song.isVideo && !youtubeOnly
        VIDEOS -> song.isVideo || youtubeOnly || videoSaved
    }

    companion object {
        /** Partitions downloaded items into `(songs, youtubeVideos)` for separated Downloads UI. */
        fun partition(
            songs: List<Song>,
            videoSaved: (Song) -> Boolean,
            youtubeOnly: (Song) -> Boolean = { com.prism.music.playback.YouTubeVideoRegistry.isYouTubeOnly(it.id) },
        ): Pair<List<Song>, List<Song>> {
            val musicSongs = songs.filter { SONGS.shows(it, videoSaved(it), youtubeOnly(it)) }
            val ytVideos = songs.filter { VIDEOS.shows(it, videoSaved(it), youtubeOnly(it)) }
            return musicSongs to ytVideos
        }

        /** Always show the separation chips whenever Downloads has at least one item. */
        fun worthShowing(
            songs: List<Song>,
            @Suppress("UNUSED_PARAMETER") videoSaved: (Song) -> Boolean,
        ): Boolean = songs.isNotEmpty()
    }
}
