package com.prism.music.custom

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.innertube.findAll
import com.prism.music.data.innertube.obj
import com.prism.music.data.innertube.str
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.isKoreanLocale
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Sort order shared by artist regular songs, music videos, and artist top-songs collections. */
enum class ArtistTrackSort(val labelKo: String, val labelEn: String) {
    LATEST("최신순", "Latest"),
    POPULAR("인기순", "Popular"),
    OLDEST("오래된순", "Oldest"),
}

/**
 * 유튜브 공식 좋아요 수(재생화면 알약 버튼) 및 음원 재생수(아티스트·앨범·빠른 선곡) 조회·영구 캐시·포맷터.
 *
 * - `filesDir/ai_song_stats_cache/stats.json`에 영구 저장되어 앱 재시작 및 백업·복원 시에도 유지됩니다.
 * - UI 스레드에서는 메모리 캐시만 논블로킹 조회하며, 디스크 로드·저장은 백그라운드 IO + 디바운스 + 원자적 쓰기로 처리합니다.
 */
object CustomSongStats {

    const val CACHE_DIR_NAME = "ai_song_stats_cache"
    private const val CACHE_FILE = "stats.json"
    private const val PLAY_CACHE_SCHEMA_VERSION = 2
    internal const val MAX_PERSISTED_ENTRIES = 10_000
    private const val PERSIST_DEBOUNCE_MS = 1_500L

    data class LikeCountInfo(
        val defaultText: String?,
        val toggledText: String?,
    )

    data class DisplayPlayCount(
        val count: Long,
        val isCatalogAggregate: Boolean,
    )

    private val likeCache = ConcurrentHashMap<String, LikeCountInfo>()
    private val playCountCache = ConcurrentHashMap<String, Long>()
    private val ytmPlayCountCache = ConcurrentHashMap<String, Long>()
    private val ytmPlayMissCache = ConcurrentHashMap.newKeySet<String>()
    private val releaseDateCache = ConcurrentHashMap<String, Long>()
    private val topSongsPlaylistIds = ConcurrentHashMap.newKeySet<String>()
    private val playFetchGate = Semaphore(4)
    private val diskLock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val persistLock = Any()
    private var persistJob: Job? = null

    fun markTopSongsPlaylist(playlistId: String?) {
        val raw = playlistId?.trim()?.takeIf { it.isNotBlank() } ?: return
        topSongsPlaylistIds.add(raw)
        topSongsPlaylistIds.add(raw.removePrefix("VL"))
    }

    fun isTopSongsPlaylist(playlistId: String?): Boolean {
        val raw = playlistId?.trim()?.takeIf { it.isNotBlank() } ?: return false
        return raw in topSongsPlaylistIds || raw.removePrefix("VL") in topSongsPlaylistIds
    }

    @Volatile
    private var diskLoaded = false

    private const val NO_COUNT = -1L
    private const val NO_DATE = Long.MIN_VALUE

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    /** 앱 시작 시 백그라운드 IO 스레드에서 통계 캐시를 미리 적재합니다. */
    fun preloadAsync(context: Context) {
        if (diskLoaded) return
        val appCtx = context.applicationContext
        ioScope.launch { ensureLoaded(appCtx) }
    }

    internal fun isLoaded(): Boolean = diskLoaded

    /** UI 스레드 안전: 디스크 I/O 없이 현재 메모리 캐시에서만 조회합니다. */
    internal fun peekLikeMemoryOnly(videoId: String): LikeCountInfo? = likeCache[videoId]

    /** UI 스레드 안전: 디스크 I/O 없이 현재 메모리 캐시에서만 조회합니다. */
    internal fun peekPlayCountMemoryOnly(videoId: String): Long? = playCountCache[videoId]?.takeIf { it > 0L }

    /** UI 스레드 안전: 메모리 캐시에 저장된 음원 발매/업로드 epochDay 조회. */
    internal fun peekReleaseEpochDayMemoryOnly(videoId: String): Long? =
        releaseDateCache[videoId]?.takeIf { it != NO_DATE }

    private suspend fun ensureLoadedAsync(context: Context) {
        if (diskLoaded) return
        val appCtx = context.applicationContext
        withContext(Dispatchers.IO) { ensureLoaded(appCtx) }
    }

    private fun ensureLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(diskLock) {
            if (diskLoaded) return
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    fun reloadFromDisk(context: Context) {
        synchronized(persistLock) {
            persistJob?.cancel()
            persistJob = null
        }
        synchronized(diskLock) {
            likeCache.clear()
            playCountCache.clear()
            ytmPlayCountCache.clear()
            ytmPlayMissCache.clear()
            releaseDateCache.clear()
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    private fun loadFromDiskLocked(context: Context) {
        runCatching {
            val file = File(cacheDir(context), CACHE_FILE)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            root.optJSONObject("likes")?.let { likesObj ->
                val keys = likesObj.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val item = likesObj.optJSONObject(id) ?: continue
                    val def = item.optString("d", "").takeIf { it.isNotBlank() }
                    val tog = item.optString("t", "").takeIf { it.isNotBlank() }
                    if (id.isNotBlank()) likeCache[id] = LikeCountInfo(def, tog)
                }
            }
            val schemaVersion = root.optInt("playSchemaVersion", 1)
            if (schemaVersion >= PLAY_CACHE_SCHEMA_VERSION) {
                root.optJSONObject("plays")?.let { playsObj ->
                    val keys = playsObj.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        val v = playsObj.optLong(id, NO_COUNT)
                        if (id.isNotBlank() && v > 0L) playCountCache[id] = v
                    }
                }
                root.optJSONObject("ytmPlays")?.let { ytmPlaysObj ->
                    val keys = ytmPlaysObj.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        val v = ytmPlaysObj.optLong(id, NO_COUNT)
                        if (id.isNotBlank() && v > 0L) ytmPlayCountCache[id] = v
                    }
                }
            }
            root.optJSONObject("releaseDates")?.let { datesObj ->
                val keys = datesObj.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val v = datesObj.optLong(id, NO_DATE)
                    if (id.isNotBlank() && v != NO_DATE) releaseDateCache[id] = v
                }
            }
            CustomDiskIo.trimConcurrentMap(likeCache, MAX_PERSISTED_ENTRIES)
            CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
            CustomDiskIo.trimConcurrentMap(ytmPlayCountCache, MAX_PERSISTED_ENTRIES)
            CustomDiskIo.trimConcurrentMap(releaseDateCache, MAX_PERSISTED_ENTRIES)
        }
    }

    private fun schedulePersist(context: Context) {
        val appCtx = context.applicationContext
        synchronized(persistLock) {
            persistJob?.cancel()
            persistJob = ioScope.launch {
                delay(PERSIST_DEBOUNCE_MS)
                persistToDisk(appCtx)
            }
        }
    }

    private fun persistToDisk(context: Context) {
        synchronized(diskLock) {
            runCatching {
                CustomDiskIo.trimConcurrentMap(likeCache, MAX_PERSISTED_ENTRIES)
                CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
                CustomDiskIo.trimConcurrentMap(ytmPlayCountCache, MAX_PERSISTED_ENTRIES)
                CustomDiskIo.trimConcurrentMap(releaseDateCache, MAX_PERSISTED_ENTRIES)
                val root = JSONObject()
                val likesObj = JSONObject()
                likeCache.entries.toList().takeLast(MAX_PERSISTED_ENTRIES).forEach { (id, info) ->
                    likesObj.put(id, JSONObject().apply {
                        if (info.defaultText != null) put("d", info.defaultText)
                        if (info.toggledText != null) put("t", info.toggledText)
                    })
                }
                val playsObj = JSONObject()
                playCountCache.entries.filter { it.value > 0L }.takeLast(MAX_PERSISTED_ENTRIES).forEach { (id, count) ->
                    playsObj.put(id, count)
                }
                val ytmPlaysObj = JSONObject()
                ytmPlayCountCache.entries.filter { it.value > 0L }.takeLast(MAX_PERSISTED_ENTRIES).forEach { (id, count) ->
                    ytmPlaysObj.put(id, count)
                }
                val datesObj = JSONObject()
                releaseDateCache.entries.filter { it.value != NO_DATE }.takeLast(MAX_PERSISTED_ENTRIES).forEach { (id, day) ->
                    datesObj.put(id, day)
                }
                root.put("playSchemaVersion", PLAY_CACHE_SCHEMA_VERSION)
                root.put("likes", likesObj)
                root.put("plays", playsObj)
                root.put("ytmPlays", ytmPlaysObj)
                root.put("releaseDates", datesObj)
                CustomDiskIo.writeTextAtomic(File(cacheDir(context.applicationContext), CACHE_FILE), root.toString())
            }
        }
    }

    /** 백업 직전 메모리상의 좋아요·재생수 캐시(seed 포함)를 디스크에 즉시 원자적 동기화합니다. */
    fun flushToDisk(context: Context) {
        synchronized(persistLock) {
            persistJob?.cancel()
            persistJob = null
        }
        if (!diskLoaded && likeCache.isEmpty() && playCountCache.isEmpty() && ytmPlayCountCache.isEmpty() && releaseDateCache.isEmpty()) return
        ensureLoaded(context)
        if (likeCache.isNotEmpty() || playCountCache.isNotEmpty() || ytmPlayCountCache.isNotEmpty() || releaseDateCache.isNotEmpty()) {
            persistToDisk(context)
        }
    }

    fun seedPlayCount(songId: String, plays: Long?) {
        if (plays != null && plays > 0L) {
            playCountCache[songId] = plays
            ytmPlayCountCache[songId] = plays
            ytmPlayMissCache.remove(songId)
            CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
            CustomDiskIo.trimConcurrentMap(ytmPlayCountCache, MAX_PERSISTED_ENTRIES)
        }
    }

    fun seedPlayCounts(items: List<SongItem>) {
        var added = false
        for (item in items) {
            val p = item.plays
            if (p != null && p > 0L) {
                playCountCache[item.song.id] = p
                ytmPlayCountCache[item.song.id] = p
                ytmPlayMissCache.remove(item.song.id)
                added = true
            }
        }
        if (added) {
            CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
            CustomDiskIo.trimConcurrentMap(ytmPlayCountCache, MAX_PERSISTED_ENTRIES)
        }
    }

    /** UI 스레드 안전: YouTube Music 카탈로그 합산 재생수 메모리 캐시 조회. */
    fun peekYtmPlayCount(videoId: String): Long? = ytmPlayCountCache[videoId]?.takeIf { it > 0L }

    /**
     * YouTube Music 카탈로그 합산 재생수([catalogPlays])와 단일 업로드 조회수([singleVideoViews]) 중
     * 곡 정보 시트에 표시할 값을 선택합니다.
     * - 합산 재생수가 약식 표기 반올림 오차(6%)를 넘어 단일 영상 조회수보다 크면 합산 재생수를 채택합니다.
     * - 차이가 근소하거나 합산 재생수가 없으면 정확한 정수인 단일 업로드 조회수를 유지합니다.
     */
    fun pickDisplayPlayCount(catalogPlays: Long?, singleVideoViews: Long?): DisplayPlayCount? {
        val cat = catalogPlays?.takeIf { it > 0L }
        val views = singleVideoViews?.takeIf { it > 0L }
        return when {
            cat != null && (views == null || cat > (views * 1.06).toLong()) ->
                DisplayPlayCount(cat, isCatalogAggregate = true)
            views != null ->
                DisplayPlayCount(views, isCatalogAggregate = false)
            else -> null
        }
    }

    suspend fun resolveYtmPlayCount(
        ytm: YouTubeMusic,
        context: Context,
        song: Song,
        videoId: String,
    ): Long? {
        if (song.isVideo || song.isLocal || song.isRss || song.isEpisode || song.isUpload) return null
        return withContext(Dispatchers.IO) {
            ensureLoaded(context)
            ytmPlayCountCache[videoId]?.takeIf { it > 0L }?.let { return@withContext it }
            if (videoId in ytmPlayMissCache) return@withContext null
            var succeeded = false
            val fetched = try {
                playFetchGate.withPermit {
                    ytm.catalogPlayCount(
                        videoId = videoId,
                        albumId = song.album?.id,
                        title = song.title,
                        artist = song.artistText.ifBlank { song.primaryArtist },
                        artists = song.artists,
                        durationSec = song.durationSec,
                    ).also { succeeded = true }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val valid = fetched?.takeIf { it > 0L }
            if (valid != null) {
                ytmPlayCountCache[videoId] = valid
                playCountCache[videoId] = valid
                ytmPlayMissCache.remove(videoId)
                CustomDiskIo.trimConcurrentMap(ytmPlayCountCache, MAX_PERSISTED_ENTRIES)
                CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
                schedulePersist(context)
                return@withContext valid
            }
            if (succeeded) {
                if (ytmPlayMissCache.size > MAX_PERSISTED_ENTRIES) ytmPlayMissCache.clear()
                ytmPlayMissCache.add(videoId)
            }
            null
        }
    }

    fun hasLikeCached(context: Context, videoId: String): Boolean {
        ensureLoaded(context)
        return likeCache.containsKey(videoId)
    }

    fun hasPlayCountCached(context: Context, videoId: String): Boolean {
        ensureLoaded(context)
        val v = playCountCache[videoId]
        return v != null && v > 0L
    }

    /** 유튜브 뮤직 원본과 동일한 형식으로 음원 재생수를 포맷 (예: 908만회 재생, 2.1억회 재생). */
    fun formatPlayCount(count: Long, locale: Locale = Locale.getDefault()): String {
        if (count <= 0L) return ""
        return if (locale.language == "ko") {
            when {
                count >= 100_000_000L -> {
                    val v = count / 100_000_000.0
                    val s = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
                    "${s}억회 재생"
                }
                count >= 100_000L -> "${count / 10_000L}만회 재생"
                count >= 10_000L -> {
                    val v = count / 10_000.0
                    val s = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
                    "${s}만회 재생"
                }
                count >= 1_000L -> {
                    val v = count / 1_000.0
                    val s = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
                    "${s}천회 재생"
                }
                else -> "${count}회 재생"
            }
        } else {
            when {
                count >= 1_000_000_000L -> {
                    val s = String.format(Locale.US, "%.1f", count / 1_000_000_000.0).removeSuffix(".0")
                    "${s}B plays"
                }
                count >= 1_000_000L -> {
                    val s = String.format(Locale.US, "%.1f", count / 1_000_000.0).removeSuffix(".0")
                    "${s}M plays"
                }
                count >= 1_000L -> {
                    val s = String.format(Locale.US, "%.1f", count / 1_000.0).removeSuffix(".0")
                    "${s}K plays"
                }
                else -> "$count plays"
            }
        }
    }

    private fun validCountText(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() && it.any(Char::isDigit) }

    suspend fun fetchLikeCount(innerTube: InnerTube, videoId: String, context: Context? = null): LikeCountInfo? = withContext(Dispatchers.IO) {
        if (context != null) ensureLoaded(context)
        likeCache[videoId]?.let { return@withContext it }
        runCatching {
            val res = innerTube.webPost("next", buildJsonObject { put("videoId", videoId) })
            var defaultText: String? = null
            var toggledText: String? = null

            val seg = res.findAll("segmentedLikeDislikeButtonViewModel").firstOrNull()
            val toggle = seg
                ?.obj("likeButtonViewModel", "likeButtonViewModel", "toggleButtonViewModel", "toggleButtonViewModel")
            if (toggle != null) {
                defaultText = validCountText(toggle.obj("defaultButtonViewModel", "buttonViewModel")?.str("title"))
                toggledText = validCountText(toggle.obj("toggledButtonViewModel", "buttonViewModel")?.str("title"))
            }

            if (defaultText == null && toggledText == null) {
                val factoid = res.findAll("factoidRenderer").firstOrNull { f ->
                    val label = f.obj("label")?.str("simpleText").orEmpty()
                    label.contains("좋아요") || label.contains("Like", ignoreCase = true)
                }
                val fv = validCountText(factoid?.obj("value")?.str("simpleText"))
                defaultText = fv
                toggledText = fv
            }

            val info = LikeCountInfo(defaultText, toggledText)
            likeCache[videoId] = info
            CustomDiskIo.trimConcurrentMap(likeCache, MAX_PERSISTED_ENTRIES)
            if (context != null) schedulePersist(context)
            info
        }.onFailure { e ->
            if (e is CancellationException) throw e
        }.getOrNull()
    }

    suspend fun fetchPlayCount(ytm: YouTubeMusic, videoId: String, context: Context? = null): Long? = withContext(Dispatchers.IO) {
        if (context != null) ensureLoaded(context)
        val cached = playCountCache[videoId]
        if (cached != null) return@withContext cached.takeIf { it > 0L }
        var succeeded = false
        val facts = try {
            playFetchGate.withPermit {
                ytm.songFacts(videoId).also { succeeded = true }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val dateEpoch = (facts?.releasedOn ?: facts?.publishedOn)?.toEpochDay()
        if (dateEpoch != null) {
            releaseDateCache[videoId] = dateEpoch
            CustomDiskIo.trimConcurrentMap(releaseDateCache, MAX_PERSISTED_ENTRIES)
        }
        val valid = facts?.count?.takeIf { it > 0L }
        if (valid != null) {
            playCountCache[videoId] = valid
            CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
            if (context != null) schedulePersist(context)
            return@withContext valid
        }
        if (succeeded) {
            playCountCache[videoId] = NO_COUNT
            CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
            if (dateEpoch != null && context != null) schedulePersist(context)
        }
        null
    }

    /**
     * Resolves and caches release/publish epochDays (plus play counts) for artist songs/videos
     * so Latest / Popular / Oldest sorting works accurately across regular songs and music videos.
     */
    suspend fun resolveReleaseEpochDays(
        ytm: YouTubeMusic,
        context: Context,
        songs: List<Song>,
        maxFetch: Int = 60,
    ): Map<String, Long> = withContext(Dispatchers.IO) {
        ensureLoaded(context)
        val out = HashMap<String, Long>(songs.size)
        val missing = mutableListOf<Song>()
        for (s in songs) {
            if (s.isLocal || s.isRss) continue
            val cached = releaseDateCache[s.id]
            if (cached != null) {
                if (cached != NO_DATE) out[s.id] = cached
            } else if (missing.size < maxFetch) {
                missing += s
            }
        }
        if (missing.isEmpty()) return@withContext out
        var dirty = false
        kotlinx.coroutines.coroutineScope {
            missing.map { s ->
                launch {
                    val facts = try {
                        playFetchGate.withPermit { ytm.songFacts(s.id) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (facts != null) {
                        val day = (facts.releasedOn ?: facts.publishedOn)?.toEpochDay()
                        if (day != null) {
                            releaseDateCache[s.id] = day
                            synchronized(out) { out[s.id] = day }
                            dirty = true
                        } else {
                            releaseDateCache[s.id] = NO_DATE
                        }
                        val plays = facts.count?.takeIf { it > 0L }
                        if (plays != null && (playCountCache[s.id] ?: 0L) <= 0L) {
                            playCountCache[s.id] = plays
                            dirty = true
                        }
                    }
                }
            }.forEach { it.join() }
        }
        if (dirty) {
            CustomDiskIo.trimConcurrentMap(releaseDateCache, MAX_PERSISTED_ENTRIES)
            CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
            schedulePersist(context)
        }
        out
    }

    /**
     * Sorts regular artist songs or music videos by Latest / Popular / Oldest.
     * - POPULAR: descending by known play count (falling back to cached play counts, then original YouTube order).
     * - LATEST / OLDEST: by exact release/publish epochDay (falling back to album release year if supplied),
     *   keeping unknown-date tracks at the end in stable order.
     */
    fun <T> sortByArtistTrackOrder(
        items: List<T>,
        order: ArtistTrackSort,
        idOf: (T) -> String,
        playsOf: (T) -> Long?,
        releaseEpochOf: (T) -> Long?,
    ): List<T> {
        if (items.size <= 1) return items
        val indexed = items.withIndex().toList()
        return when (order) {
            ArtistTrackSort.POPULAR -> indexed.sortedWith(
                compareByDescending<IndexedValue<T>> { playsOf(it.value)?.takeIf { p -> p > 0L } ?: peekPlayCountMemoryOnly(idOf(it.value)) ?: -1L }
                    .thenBy { it.index },
            ).map { it.value }
            ArtistTrackSort.LATEST -> indexed.sortedWith(
                compareByDescending<IndexedValue<T>> { releaseEpochOf(it.value) ?: peekReleaseEpochDayMemoryOnly(idOf(it.value)) ?: Long.MIN_VALUE }
                    .thenBy { it.index },
            ).map { it.value }
            ArtistTrackSort.OLDEST -> indexed.sortedWith(
                compareBy<IndexedValue<T>> { releaseEpochOf(it.value) ?: peekReleaseEpochDayMemoryOnly(idOf(it.value)) ?: Long.MAX_VALUE }
                    .thenBy { it.index },
            ).map { it.value }
        }
    }

    /** 재생화면 좋아요 버튼용 유튜브 공식 좋아요 수 (예: "8.6천", "118만"). */
    @Composable
    fun rememberLikeCountText(song: Song, isLiked: Boolean): String? {
        if (song.isLocal || song.isRss) return null
        val c = LocalContainer.current
        val context = LocalContext.current
        val videoId = c.versions.streamedOf(song.id) ?: song.id
        var info by remember(videoId) {
            mutableStateOf(likeCache[videoId])
        }

        LaunchedEffect(videoId) {
            ensureLoadedAsync(context)
            val cached = likeCache[videoId]
            if (cached != null) {
                info = cached
                return@LaunchedEffect
            }
            info = fetchLikeCount(c.innerTube, videoId, context)
        }

        val current = info ?: return null
        return if (isLiked) current.toggledText ?: current.defaultText else current.defaultText ?: current.toggledText
    }

    /** 아티스트·앨범·빠른 선곡 곡 행용 음원 재생수 텍스트 (예: "908만회 재생", "2.1억회 재생"). */
    @Composable
    fun rememberPlayCountText(song: Song, knownPlays: Long? = null): String? {
        if (song.isLocal || song.isRss) return null
        val c = LocalContainer.current
        val context = LocalContext.current
        val videoId = c.versions.streamedOf(song.id) ?: song.id

        if (knownPlays != null && knownPlays > 0L) {
            playCountCache[videoId] = knownPlays
        }

        var count by remember(videoId, knownPlays) {
            mutableStateOf(knownPlays?.takeIf { it > 0L } ?: playCountCache[videoId])
        }

        LaunchedEffect(videoId, knownPlays) {
            ensureLoadedAsync(context)
            if (knownPlays != null && knownPlays > 0L) {
                if (playCountCache[videoId] != knownPlays) {
                    playCountCache[videoId] = knownPlays
                    CustomDiskIo.trimConcurrentMap(playCountCache, MAX_PERSISTED_ENTRIES)
                    schedulePersist(context)
                }
                count = knownPlays
                return@LaunchedEffect
            }
            val cached = playCountCache[videoId]
            if (cached != null) {
                count = cached
                return@LaunchedEffect
            }
            count = fetchPlayCount(c.ytm, videoId, context) ?: NO_COUNT
        }

        val valid = count?.takeIf { it > 0L } ?: return null
        val appLocale = if (isKoreanLocale()) Locale.KOREAN else Locale.ENGLISH
        return formatPlayCount(valid, appLocale)
    }
}
