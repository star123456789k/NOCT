package com.prism.music.data

import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeChannelApi
import com.prism.music.data.innertube.YouTubeChannelItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Signed-in YouTube channel subscriptions repository backed by `www.youtube.com` WEB InnerTube
 * (`FEchannels` + `guide` fallback) with a local JSON mirror at `files/library/youtube_subscriptions.json`
 * so subscribed channels open instantly and participate automatically in `BackupPart.LIBRARY` backups.
 */
class YouTubeSubscriptionsRepository(
    private val libraryDir: File,
    private val innerTube: InnerTube,
    private val channelApi: YouTubeChannelApi,
    private val scope: CoroutineScope,
) {
    @Serializable
    private data class StoreFile(
        val version: Int = 1,
        val updatedAtMs: Long = 0L,
        val channels: List<YouTubeChannelItem> = emptyList(),
    )

    private val file = File(libraryDir, FILE_NAME)
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _channels = MutableStateFlow<List<YouTubeChannelItem>>(emptyList())
    val channels: StateFlow<List<YouTubeChannelItem>> = _channels

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _hasMore = MutableStateFlow(false)
    val hasMore: StateFlow<Boolean> = _hasMore

    @Volatile private var continuation: String? = null
    @Volatile private var lastSyncedAtMs: Long = 0L

    init {
        reloadFromDisk()
    }

    /** Loads subscribed YouTube channels from `www.youtube.com` when signed in (with multi-page initial fetch). */
    suspend fun sync(force: Boolean = false) {
        if (!innerTube.signedIn) {
            _loading.value = false
            _error.value = null
            return
        }
        val now = System.currentTimeMillis()
        if (!force && _channels.value.isNotEmpty() && now - lastSyncedAtMs < CACHE_TTL_MS) {
            return
        }
        if (_loading.value && !force) return
        _loading.value = true
        _error.value = null
        try {
            val collected = LinkedHashMap<String, YouTubeChannelItem>()
            var token: String? = null
            var pages = 0
            do {
                val page = channelApi.loadSubscribedChannels(token)
                page.channels.forEach { ch ->
                    collected.putIfAbsent(ch.channelId, ch)
                }
                token = page.continuation?.takeIf { it.isNotBlank() && it != token }
                pages++
            } while (token != null && pages < INITIAL_AUTO_PAGES && collected.size < INITIAL_AUTO_CAP)

            val merged = collected.values.toList()
            continuation = token
            _hasMore.value = token != null
            lastSyncedAtMs = System.currentTimeMillis()
            if (merged.isNotEmpty() || force) {
                _channels.value = merged
                saveAsync(merged)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _error.value = e.friendlyMessage()
        } finally {
            _loading.value = false
        }
    }

    /** Loads the next page of subscribed channels when [hasMore] is true. */
    suspend fun loadMore() {
        val token = continuation ?: return
        if (_loading.value || !innerTube.signedIn) return
        _loading.value = true
        try {
            val page = channelApi.loadSubscribedChannels(token)
            val existing = _channels.value.associateByTo(LinkedHashMap()) { it.channelId }
            page.channels.forEach { ch -> existing.putIfAbsent(ch.channelId, ch) }
            val merged = existing.values.toList()
            continuation = page.continuation?.takeIf { it.isNotBlank() && it != token }
            _hasMore.value = continuation != null
            _channels.value = merged
            saveAsync(merged)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            continuation = null
            _hasMore.value = false
        } finally {
            _loading.value = false
        }
    }

    fun clear() {
        continuation = null
        lastSyncedAtMs = 0L
        _hasMore.value = false
        _error.value = null
        _channels.value = emptyList()
        scope.launch(Dispatchers.IO) {
            synchronized(lock) { runCatching { file.delete() } }
        }
    }

    fun reloadFromDisk() {
        val loaded = synchronized(lock) {
            runCatching {
                if (!file.exists()) return@runCatching emptyList()
                val parsed = json.decodeFromString<StoreFile>(file.readText())
                lastSyncedAtMs = parsed.updatedAtMs
                parsed.channels.distinctBy { it.channelId }
            }.getOrDefault(emptyList())
        }
        _channels.value = loaded
    }

    private fun saveAsync(items: List<YouTubeChannelItem>) {
        scope.launch(Dispatchers.IO) {
            writeSnapshot(items)
        }
    }

    internal suspend fun writeSnapshot(items: List<YouTubeChannelItem>) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            runCatching {
                if (!libraryDir.exists()) libraryDir.mkdirs()
                val tmp = File(libraryDir, "$FILE_NAME.tmp")
                tmp.writeText(
                    json.encodeToString(
                        StoreFile(
                            version = 1,
                            updatedAtMs = System.currentTimeMillis(),
                            channels = items,
                        ),
                    ),
                )
                if (!tmp.renameTo(file)) {
                    file.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    companion object {
        const val FILE_NAME = "youtube_subscriptions.json"
        private const val CACHE_TTL_MS = 5 * 60_000L
        private const val INITIAL_AUTO_PAGES = 3
        private const val INITIAL_AUTO_CAP = 180
    }
}
