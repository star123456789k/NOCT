package com.prism.music.data

import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeChannelApi
import com.prism.music.data.innertube.YouTubeVideoItem
import com.prism.music.data.innertube.findAll
import com.prism.music.data.innertube.str
import com.prism.music.data.model.Song
import com.prism.music.playback.YouTubeVideoMeta
import com.prism.music.playback.YouTubeVideoRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File

@Serializable
data class WatchLaterEntry(
    val song: Song,
    val addedAt: Long = System.currentTimeMillis(),
    val setVideoId: String? = null,
    val watched: Boolean = false,
    val youtubeOnly: Boolean = false,
    val viewCountText: String? = null,
    val publishedText: String? = null,
) {
    fun toVideoItem(): YouTubeVideoItem = YouTubeVideoItem(
        videoId = song.id,
        title = song.title,
        channelName = song.artistText,
        channelId = song.artists.firstOrNull()?.id,
        thumbnail = song.thumbnail ?: "https://i.ytimg.com/vi/${song.id}/hqdefault.jpg",
        durationSec = song.durationSec,
        durationText = song.durationSec.takeIf { it > 0 }?.let { com.prism.music.data.model.formatDuration(it) },
        viewCountText = viewCountText,
        publishedText = publishedText,
        isLive = song.isLive,
        setVideoId = setVideoId,
    )
}

@Serializable
private data class WatchLaterSnapshot(
    val version: Int = 1,
    val entries: List<WatchLaterEntry> = emptyList(),
    val lastSyncedAt: Long = 0L,
)

/**
 * Watch Later ("나중에 보기") repository backed by:
 * 1. Local JSON store under `files/library/watch_later.json` (automatically included in
 *    NOCT `BackupPart.LIBRARY` backups and restores, and 100% functional offline / signed out).
 * 2. Two-way sync with the signed-in YouTube account's Watch Later playlist (`WL` / `VLWL`)
 *    via `www.youtube.com` WEB InnerTube (`webPostSignedIn`).
 */
class WatchLaterRepository(
    libraryDir: File,
    private val innerTube: InnerTube? = null,
    private val channelApi: YouTubeChannelApi? = null,
    private val scope: CoroutineScope? = null,
) {
    private val storeFile = File(libraryDir, FILE_NAME)
    private val fileLock = Any()
    private val syncMutex = Mutex()

    private val _entries = MutableStateFlow<List<WatchLaterEntry>>(emptyList())
    val entries: StateFlow<List<WatchLaterEntry>> = _entries.asStateFlow()

    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    private val _lastSyncedAt = MutableStateFlow(0L)
    val lastSyncedAt: StateFlow<Long> = _lastSyncedAt.asStateFlow()

    init {
        loadFromDisk()
    }

    fun contains(videoId: String): Boolean = videoId in _ids.value

    /** Adds [song] to Watch Later (deduped, prepended to top) and mirrors to YouTube `WL` if signed in. */
    fun add(
        song: Song,
        youtubeOnly: Boolean = YouTubeVideoRegistry.isYouTubeOnly(song.id),
        viewCountText: String? = null,
        publishedText: String? = null,
    ): Boolean {
        if (song.id.isBlank() || song.isLocal || song.isRss) return false
        val normalized = song.copy(isVideo = true)
        if (youtubeOnly) {
            YouTubeVideoRegistry.putMeta(
                YouTubeVideoMeta(
                    videoId = normalized.id,
                    channelId = normalized.artists.firstOrNull()?.id,
                    channelName = normalized.artistText,
                    viewCountText = viewCountText,
                    publishedText = publishedText,
                    isLive = normalized.isLive,
                    youtubeOnly = true,
                ),
            )
        }
        val already = _entries.value.any { it.song.id == normalized.id }
        val entry = WatchLaterEntry(
            song = normalized,
            addedAt = System.currentTimeMillis(),
            youtubeOnly = youtubeOnly,
            viewCountText = viewCountText,
            publishedText = publishedText,
        )
        val updated = listOf(entry) + _entries.value.filterNot { it.song.id == normalized.id }
        updateState(updated, persist = true)

        if (innerTube?.signedIn == true && scope != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val res = innerTube.webPostSignedIn(
                        "browse/edit_playlist",
                        buildJsonObject {
                            put("playlistId", "WL")
                            putJsonArray("actions") {
                                addJsonObject {
                                    put("action", "ACTION_ADD_VIDEO")
                                    put("addedVideoId", normalized.id)
                                    put("dedupeOption", "DEDUPE_OPTION_SKIP")
                                }
                            }
                        },
                    )
                    val newSetId = res.findAll("playlistEditVideoAddedResultData").firstOrNull()?.str("setVideoId")
                    if (!newSetId.isNullOrBlank()) {
                        val patched = _entries.value.map {
                            if (it.song.id == normalized.id) it.copy(setVideoId = newSetId) else it
                        }
                        updateState(patched, persist = true)
                    }
                }
            }
        }
        return !already
    }

    /** Convenience overload for [YouTubeVideoItem]. */
    fun addVideo(video: YouTubeVideoItem, youtubeOnly: Boolean = YouTubeVideoRegistry.isYouTubeOnly(video.videoId)): Boolean =
        add(
            song = video.toSong(),
            youtubeOnly = youtubeOnly,
            viewCountText = video.viewCountText,
            publishedText = video.publishedText,
        )

    /** Removes [videoId] from Watch Later locally and from YouTube `WL` when signed in. */
    fun remove(videoId: String): Boolean {
        val target = _entries.value.firstOrNull { it.song.id == videoId } ?: return false
        updateState(_entries.value.filterNot { it.song.id == videoId }, persist = true)

        if (innerTube?.signedIn == true && scope != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    var setId = target.setVideoId
                    if (setId.isNullOrBlank() && channelApi != null) {
                        val remote = channelApi.loadPlaylist("VLWL", signedIn = true)
                        setId = remote.videos.firstOrNull { it.videoId == videoId }?.setVideoId
                    }
                    if (!setId.isNullOrBlank()) {
                        innerTube.webPostSignedIn(
                            "browse/edit_playlist",
                            buildJsonObject {
                                put("playlistId", "WL")
                                putJsonArray("actions") {
                                    addJsonObject {
                                        put("action", "ACTION_REMOVE_VIDEO")
                                        put("setVideoId", setId)
                                        put("removedVideoId", videoId)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        return true
    }

    /** Toggles [song] in Watch Later. Returns `true` if added, `false` if removed. */
    fun toggle(
        song: Song,
        youtubeOnly: Boolean = YouTubeVideoRegistry.isYouTubeOnly(song.id),
        viewCountText: String? = null,
        publishedText: String? = null,
    ): Boolean {
        return if (contains(song.id)) {
            remove(song.id)
            false
        } else {
            add(song, youtubeOnly = youtubeOnly, viewCountText = viewCountText, publishedText = publishedText)
            true
        }
    }

    /** Marks [videoId] as watched when the listener plays it through, enabling 1-tap cleanup. */
    fun markWatched(videoId: String) {
        if (videoId !in _ids.value) return
        val current = _entries.value
        if (current.firstOrNull { it.song.id == videoId }?.watched == true) return
        val updated = current.map { if (it.song.id == videoId) it.copy(watched = true) else it }
        updateState(updated, persist = true)
    }

    /** Removes every entry marked watched and returns how many were cleared. */
    fun clearWatched(): Int {
        val watchedIds = _entries.value.filter { it.watched }.map { it.song.id }
        if (watchedIds.isEmpty()) return 0
        watchedIds.forEach { remove(it) }
        return watchedIds.size
    }

    /** Syncs Watch Later from YouTube (`VLWL`) when signed in, preserving local watched markers. */
    suspend fun sync(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (innerTube?.signedIn != true || channelApi == null) return@withContext false
        val now = System.currentTimeMillis()
        if (!force && now - _lastSyncedAt.value < MIN_SYNC_GAP_MS && _entries.value.isNotEmpty()) {
            return@withContext true
        }
        syncMutex.withLock {
            _syncing.value = true
            try {
                val collected = mutableListOf<YouTubeVideoItem>()
                var page = channelApi.loadPlaylist("VLWL", signedIn = true)
                collected += page.videos
                var hops = 0
                while (!page.continuation.isNullOrBlank() && hops < 2) {
                    page = channelApi.loadPlaylist("VLWL", continuation = page.continuation, signedIn = true)
                    collected += page.videos
                    hops++
                }
                val localById = _entries.value.associateBy { it.song.id }
                val merged = collected.distinctBy { it.videoId }.mapIndexed { index, v ->
                    val existing = localById[v.videoId]
                    WatchLaterEntry(
                        song = v.toSong(),
                        addedAt = existing?.addedAt ?: (now - index * 1000L),
                        setVideoId = v.setVideoId ?: existing?.setVideoId,
                        watched = existing?.watched ?: false,
                        youtubeOnly = existing?.youtubeOnly ?: YouTubeVideoRegistry.isYouTubeOnly(v.videoId),
                        viewCountText = v.viewCountText ?: existing?.viewCountText,
                        publishedText = v.publishedText ?: existing?.publishedText,
                    )
                }
                _lastSyncedAt.value = now
                updateState(merged, persist = true)
                true
            } catch (_: Exception) {
                false
            } finally {
                _syncing.value = false
            }
        }
    }

    fun reloadFromDisk() {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        synchronized(fileLock) {
            if (!storeFile.isFile) {
                _entries.value = emptyList()
                _ids.value = emptySet()
                return
            }
            val parsed = runCatching {
                json.decodeFromString(WatchLaterSnapshot.serializer(), storeFile.readText())
            }.getOrNull()
            if (parsed != null) {
                val unique = parsed.entries.distinctBy { it.song.id }
                unique.forEach { entry ->
                    if (entry.youtubeOnly) YouTubeVideoRegistry.markYouTubeOnly(entry.song.id, true)
                }
                _entries.value = unique
                _ids.value = unique.mapTo(HashSet()) { it.song.id }
                _lastSyncedAt.value = parsed.lastSyncedAt
            }
        }
    }

    private fun updateState(entries: List<WatchLaterEntry>, persist: Boolean) {
        val unique = entries.distinctBy { it.song.id }
        _entries.value = unique
        _ids.value = unique.mapTo(HashSet()) { it.song.id }
        if (persist) persistToDisk(unique, _lastSyncedAt.value)
    }

    private fun persistToDisk(entries: List<WatchLaterEntry>, syncedAt: Long) {
        synchronized(fileLock) {
            runCatching {
                storeFile.parentFile?.mkdirs()
                val tmp = File(storeFile.parentFile, "$FILE_NAME.tmp")
                tmp.writeText(json.encodeToString(WatchLaterSnapshot.serializer(), WatchLaterSnapshot(1, entries, syncedAt)))
                if (!tmp.renameTo(storeFile)) {
                    storeFile.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    companion object {
        const val FILE_NAME = "watch_later.json"
        private const val MIN_SYNC_GAP_MS = 2 * 60_000L
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
