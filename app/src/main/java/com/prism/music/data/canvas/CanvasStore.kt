package com.prism.music.data.canvas

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.offline.HlsDownloader
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.offline.ProgressiveDownloader
import com.prism.music.data.BestPart
import com.prism.music.data.Heatmap
import com.prism.music.data.db.CanvasClipEntity
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.innertube.obj
import com.prism.music.data.innertube.str
import com.prism.music.data.model.Song
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request

/** The largest clip rendition played and saved (either side, in px). */
const val CANVAS_MAX_SIDE = 1280

/**
 * The largest rendition for this phone: no wider than its screen (1.7.6). A 720 px phone took the 1080 px clip, whose
 * frames cost it more memory and decoding than it can show. The player and the saved copies use the same size.
 */
fun canvasMaxSide(context: Context): Int {
    val m = context.resources.displayMetrics
    return minOf(m.widthPixels, m.heightPixels).coerceIn(480, CANVAS_MAX_SIDE)
}

/**
 * Where animated-cover clips live on the phone: recently played ones (a 400 MB cache) and saved ones
 * (kept for good — from the player, a whole album at a time, or with a download). Saved files are
 * keyed by "clipUrl|part", so a clip shared by an album's songs is stored once.
 */
@OptIn(UnstableApi::class)
class CanvasStore(
    private val context: Context,
    private val http: OkHttpClient,
    private val repo: CanvasRepository,
    private val ytm: YouTubeMusic,
    databaseProvider: DatabaseProvider,
    private val scope: CoroutineScope,
    /** The recently played clips' room (#535: smaller on a TV box). */
    recentMaxBytes: Long = 400L * 1024 * 1024,
) {
    private val recentCache = SimpleCache(File(context.cacheDir, "canvas_cache"), LeastRecentlyUsedCacheEvictor(recentMaxBytes), databaseProvider)
    private val savedCache = SimpleCache(File(context.filesDir, "canvas_saved"), NoOpCacheEvictor(), databaseProvider)
    /** A few clips at a time, so saving an album doesn't swamp the connection. */
    private val gate = Semaphore(2)
    /** Saves look their clips up one at a time; the player's own lookup never waits for this. */
    private val lookups = Semaphore(1)
    private val busy = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun recent() = CacheDataSource.Factory()
        .setCache(recentCache)
        .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(http))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    private fun savedKeys(clip: () -> String) = CacheKeyFactory { spec -> "${clip()}|${spec.key ?: spec.uri}" }

    /**
     * For the player: saved clips → recent clips → network. While [keep] says the song's cover is
     * saved, whatever plays is written to the saved store too (filling any gaps a download left).
     */
    fun dataSourceFactory(clip: () -> String, keep: () -> Boolean): DataSource.Factory {
        val recent = recent()
        val keys = savedKeys(clip)
        return DataSource.Factory {
            CacheDataSource.Factory()
                .setCache(savedCache)
                .setCacheKeyFactory(keys)
                .setUpstreamDataSourceFactory(recent)
                .apply { if (!keep()) setCacheWriteDataSinkFactory(null) }
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource()
        }
    }

    /**
     * 1.8.6: [dataSourceFactory], and files too: a loop cut from a music video is a file on the phone
     * ([ClipFiles]), which the network chain above can't open.
     */
    fun playerSourceFactory(clip: () -> String, keep: () -> Boolean): DataSource.Factory {
        val net = dataSourceFactory(clip, keep)
        return DataSource.Factory { FileOrNetwork(androidx.media3.datasource.FileDataSource(), net.createDataSource()) }
    }

    private class FileOrNetwork(private val file: DataSource, private val net: DataSource) : DataSource {
        private var open: DataSource? = null
        override fun addTransferListener(l: androidx.media3.datasource.TransferListener) { file.addTransferListener(l); net.addTransferListener(l) }
        override fun open(spec: androidx.media3.datasource.DataSpec): Long {
            val source = if (spec.uri.scheme == "file") file else net
            open = source
            return source.open(spec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = open!!.read(buffer, offset, length)
        override fun getUri(): android.net.Uri? = open?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = open?.responseHeaders ?: emptyMap()
        override fun close() { try { open?.close() } finally { open = null } }
    }

    /** Saves the cover from the player: this song's, and every other song's on the album. */
    fun save(song: Song) {
        repo.setSaved(song, true)
        scope.launch(Dispatchers.IO) {
            download(song)
            // The rest of the album, whose songs often share the clip (stored once) or have their own.
            val albumId = song.album?.id ?: return@launch
            val tracks = runCatching { ytm.album(albumId).songs }.getOrNull().orEmpty()
            tracks.filter { it.id != song.id }.forEach { download(it) }
        }
    }

    fun unsave(song: Song) {
        repo.setSaved(song, false)
        prune()
    }

    /** A downloaded song keeps its animated cover too. */
    fun saveWithDownload(song: Song) {
        repo.setSavedWithDownload(song.id, true)
        scope.launch(Dispatchers.IO) { download(song) }
    }

    fun forgetDownloads(ids: Collection<String>) {
        ids.forEach { repo.setSavedWithDownload(it, false) }
        prune()
    }

    /**
     * Fetches [song]'s clip into the saved store, if it has one and it isn't there yet. Prism's own animated cover only:
     * Spotify's canvas is never saved (1.8.7.6, plan D5).
     */
    private suspend fun download(song: Song) {
        val art = lookups.withPermit { runCatching { repo.prismCoverFor(song) }.getOrNull() } ?: return
        if (!busy.add(art.url)) return
        try {
            gate.withPermit {
                if (!fetch(art.url)) art.fallbackUrl?.let { fetch(it) }
            }
        } finally { busy.remove(art.url) }
    }

    /** Downloads one clip: the whole file, or for HLS the one rendition the player picks. True when it's all there. */
    private fun fetch(url: String): Boolean = runCatching {
        val factory = CacheDataSource.Factory()
            .setCache(savedCache)
            .setCacheKeyFactory(savedKeys { url })
            .setUpstreamDataSourceFactory(recent())
        if (url.substringBefore('?').endsWith(".m3u8")) {
            val item = MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8)
            variantFor(url)?.let { item.setStreamKeys(listOf(StreamKey(HlsMultivariantPlaylist.GROUP_INDEX_VARIANT, it))) }
            HlsDownloader(item.build(), factory).download(null)
        } else {
            ProgressiveDownloader(MediaItem.fromUri(url), factory).download(null)
        }
        true
    }.getOrDefault(false)

    /**
     * The rendition the player settles on: H.264 (preferred there too), the highest bitrate that
     * fits [canvasMaxSide]. Null for a playlist with a single rendition.
     */
    private fun variantFor(url: String): Int? {
        val playlist = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            HlsPlaylistParser().parse(Uri.parse(url), r.body.byteStream())
        } as? HlsMultivariantPlaylist ?: return null
        val side = canvasMaxSide(context)
        val fits = playlist.variants.withIndex().filter { (_, v) ->
            v.format.width <= side && v.format.height <= side
        }.ifEmpty { listOfNotNull(playlist.variants.withIndex().minByOrNull { it.value.format.width }) }
        val avc = fits.filter { it.value.format.codecs?.contains("avc1") == true }.ifEmpty { fits }
        return avc.maxByOrNull { it.value.format.bitrate }?.index
    }

    /** Removes saved clip files nothing saved uses any more. */
    private fun prune() {
        scope.launch(Dispatchers.IO) {
            val keep = repo.savedClipUrls()
            runCatching { savedCache.keys.filter { it.substringBefore('|') !in keep }.forEach { savedCache.removeResource(it) } }
        }
    }

    val savedBytes: Long get() = runCatching { savedCache.cacheSpace }.getOrDefault(0)
    val recentBytes: Long get() = runCatching { recentCache.cacheSpace }.getOrDefault(0)

    fun clearSaved() {
        repo.clearSaved()
        runCatching { savedCache.keys.toList().forEach { savedCache.removeResource(it) } }
    }

    fun clearRecent() {
        runCatching { recentCache.keys.toList().forEach { recentCache.removeResource(it) } }
    }
}

// ============================================================================ ClipFiles.kt

/**
 * Where loops cut from music videos are kept on the phone: "recent" (in the cache folder, least recently used go
 * first once they pass the caller's byte budget) and "saved" (in the files folder, for downloaded songs, kept until
 * removed). Plain files, one per loop, each a whole MP4 that plays by itself; everything about a loop is in its name,
 * so there is no index to keep in step:
 *
 *     <videoId>.<height>.<itag>.<startMs>-<endMs>[.c].mp4
 *
 * with the times in the video's own time (the file's own time starts at 0 = startMs) and ".c" when the fetch was
 * capped short of what was asked (so asking again for the same seconds doesn't fetch the same fragments again).
 */
class ClipFiles(
    private val recentDir: File,
    private val savedDir: File,
    /** The recent folder's budget in bytes, read at each prune (the caller's setting). */
    private val recentBudget: () -> Long,
) {
    data class Kept(
        val file: File,
        val videoId: String,
        val height: Int,
        val itag: Int,
        /** The kept seconds, in the video's time; the file's 0 is [startMs]. */
        val startMs: Long,
        val endMs: Long,
        /** Fetched short of the asked end by the size cap. */
        val capped: Boolean,
        val saved: Boolean,
    ) {
        /** Whether this file answers a request for [from]..[to] of the video. */
        fun covers(from: Long, to: Long): Boolean = startMs <= from && from < endMs && (endMs >= to || capped)
    }

    private val lock = Any()

    /**
     * The best kept file for [videoId]'s [startMs]..[endMs], at [minHeight] or more: the highest, saved before recent
     * at the same height. A recent one counts as used (it moves to the back of the pruning line).
     */
    fun find(videoId: String, startMs: Long, endMs: Long, minHeight: Int = 0): Kept? = synchronized(lock) {
        val best = (list(savedDir, true) + list(recentDir, false))
            .filter { it.videoId == safeId(videoId) && it.height >= minHeight && it.covers(startMs, endMs) }
            .sortedWith(compareByDescending<Kept> { it.height }.thenByDescending { it.saved })
            .firstOrNull() ?: return null
        if (!best.saved) touch(best.file)
        best
    }

    /** Every kept file of [videoId], both folders. */
    fun of(videoId: String): List<Kept> = synchronized(lock) {
        (list(savedDir, true) + list(recentDir, false)).filter { it.videoId == safeId(videoId) }
    }

    /** A temporary file to write a new loop into, in the folder it will end up in (so keeping it is a rename). */
    fun temp(saved: Boolean): File {
        val dir = if (saved) savedDir else recentDir
        dir.mkdirs()
        return File.createTempFile("clip", ".part", dir)
    }

    /** Keeps a finished [temp] file under the loop's name; prunes the recent folder after. */
    fun keep(temp: File, videoId: String, height: Int, itag: Int, startMs: Long, endMs: Long, capped: Boolean, saved: Boolean): Kept {
        val kept = synchronized(lock) {
            val dir = if (saved) savedDir else recentDir
            val target = File(dir, name(videoId, height, itag, startMs, endMs, capped))
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                throw java.io.IOException("Could not keep ${target.name}")
            }
            touch(target)
            Kept(target, safeId(videoId), height, itag, startMs, endMs, capped, saved)
        }
        if (!saved) prune(except = kept.file)
        return kept
    }

    /** Moves a recent loop to saved (a downloaded song's), or back; the same file under the other folder. */
    fun save(kept: Kept, saved: Boolean = true): Kept {
        val moved = synchronized(lock) {
            if (kept.saved == saved || !kept.file.exists()) return kept
            val dir = if (saved) savedDir else recentDir
            dir.mkdirs()
            val target = File(dir, kept.file.name)
            if (target.exists()) target.delete()
            if (!kept.file.renameTo(target)) {
                // Another volume (shouldn't be: both are the app's own storage): copy, then drop the old one.
                kept.file.copyTo(target, overwrite = true)
                kept.file.delete()
            }
            touch(target)
            kept.copy(file = target, saved = saved)
        }
        if (!saved) prune()
        return moved
    }

    /** Moves every saved loop of [videoId] back to recent (its song's download was removed): pruned like any other. */
    fun unsave(videoId: String) {
        of(videoId).filter { it.saved }.forEach { save(it, saved = false) }
    }

    fun delete(videoId: String) = synchronized(lock) {
        of(videoId).forEach { it.file.delete() }
    }

    val recentBytes: Long get() = synchronized(lock) { files(recentDir).sumOf { it.length() } }
    val savedBytes: Long get() = synchronized(lock) { files(savedDir).sumOf { it.length() } }

    fun clearRecent() = synchronized(lock) {
        recentDir.listFiles()?.forEach { it.delete() }
    }

    /** Settings → "Saved animated covers" → remove all: the downloaded songs' loops go with their covers. */
    fun clearSaved() = synchronized(lock) {
        savedDir.listFiles()?.forEach { it.delete() }
    }

    /** Drops the least recently used recent loops until the folder fits its budget; saved ones are never touched. */
    fun prune(except: File? = null) = synchronized(lock) {
        val budget = recentBudget()
        // The loop just kept is never the one dropped, even over a budget smaller than it: the caller is about to play it.
        val all = files(recentDir).filter { it != except }.sortedBy { it.lastModified() }
        var total = all.sumOf { it.length() } + (except?.takeIf { it.exists() }?.length() ?: 0L)
        for (f in all) {
            if (total <= budget) break
            total -= f.length()
            f.delete()
        }
        // Parts left by a fetch that died half way (the app killed mid-write).
        recentDir.listFiles { f -> f.name.endsWith(".part") && f.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.delete() }
    }

    private fun touch(f: File) { f.setLastModified(System.currentTimeMillis()) }

    private fun files(dir: File): List<File> = dir.listFiles { f -> f.isFile && f.name.endsWith(".mp4") }?.toList().orEmpty()

    private fun list(dir: File, saved: Boolean): List<Kept> = files(dir).mapNotNull { parse(it, saved) }

    companion object {
        private val NAME = Regex("""([A-Za-z0-9_-]+)\.(\d+)\.(\d+)\.(\d+)-(\d+)(\.c)?\.mp4""")

        /** Video ids are [A-Za-z0-9_-]; anything else is dropped so a name can never leave its folder. */
        fun safeId(videoId: String): String = videoId.filter { it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '-' }

        fun name(videoId: String, height: Int, itag: Int, startMs: Long, endMs: Long, capped: Boolean): String =
            "${safeId(videoId)}.$height.$itag.$startMs-$endMs${if (capped) ".c" else ""}.mp4"

        fun parse(f: File, saved: Boolean): Kept? {
            val m = NAME.matchEntire(f.name) ?: return null
            val (id, h, itag, s, e) = m.destructured
            return Kept(f, id, h.toInt(), itag.toInt(), s.toLong(), e.toLong(), m.groupValues[6].isNotEmpty(), saved)
        }
    }
}

// ============================================================================ ClipFinder.kt

/**
 * Canvas's clip finder (plan-canvas 4.1): for a song, whether it gets a loop from its music video and which ~8
 * seconds, without downloading or decoding any of the video. The gate is stricter than video mode's, because a silent
 * wrong picture is worse than none; each "no" says why ([NoClip]).
 *
 * Network failures are thrown, not turned into a "no": the caller keeps the old row and asks again later, rather than
 * storing a week-long "no loop" over a dropped connection. No database, settings or UI in here: the caller stores the row.
 */
class ClipFinder(private val net: Net) {
    /** What the finder asks the network for; [create] wires the real ones, tests pass fakes. */
    interface Net {
        /** The song's music video (YouTube's pairing, else a search), or null. */
        suspend fun findVideo(song: Song): String?
        /**
         * Other videos that may be the song's music video, best first, none of [not] (owner, 2026-11-13: YouTube pairs
         * "Pleaser" by Wallows with its lyric video, which is refused, while its music video is one search away).
         */
        suspend fun otherVideos(song: Song, not: Set<String>): List<String> = emptyList()
        /** Videos the listener may pick from for the song ("Pick another video"), YouTube's own pairing first. */
        suspend fun videoChoices(song: Song): List<VideoChoice> = emptyList()
        /** YouTube Music's own word for the video, as it says it ("MUSIC_VIDEO_TYPE_OMV"), or null. */
        suspend fun videoType(videoId: String): String?
        suspend fun player(videoId: String): PlayerInfo
        /** Every preview frame of [board]. */
        suspend fun frames(board: Storyboard): Frames
        suspend fun heatmap(videoId: String): Heatmap?
    }

    /** One video offered under "Pick another video": its id, its title and who posted it. */
    data class VideoChoice(val id: String, val title: String, val by: String)

    /** The videos offered for [song] under "Pick another video" (none the listener said "Not this video" to). */
    suspend fun choices(song: Song, old: CanvasClipEntity?): List<VideoChoice> =
        if (!ClipGate.isSong(song)) emptyList() else net.videoChoices(song).filter { it.id !in old?.rejected().orEmpty() }

    /**
     * The row for a video the listener picked themselves: its title and type are theirs to judge, so only what can't
     * make a loop refuses it (not playable, no stream, a still picture). Marked as picked: a later search keeps it.
     */
    suspend fun forVideo(song: Song, video: String, old: CanvasClipEntity?, height: Int, now: Long = System.currentTimeMillis()): CanvasClipEntity =
        tryVideo(net, song, video, old?.copy(picked = false), height, null, now, own = true).row.let { if (it.videoId != null) it.copy(picked = true) else it }

    /** A storyboard's frames, and how many bytes its sheets took. */
    class Frames(val grids: List<Grid>, val bytes: Long)

    /** A row, plus what it cost to find (diagnostics): the storyboard's bytes, and what the time went on ([CanvasTimes]). */
    class Found(val row: CanvasClipEntity, val boardBytes: Long, val steps: String = "")

    /**
     * The network asked through a clock (1.8.7): how long each kind of request took, added up ("video 310 ms, type 190 ms,
     * player 220 ms, board 480 ms, heat 260 ms"). Requests made side by side each count their own time.
     */
    private class Timed(private val net: Net) : Net by net {
        private val took = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private suspend fun <T> time(name: String, ask: suspend () -> T): T {
            val t = System.nanoTime()
            try { return ask() } finally { took.merge(name, (System.nanoTime() - t) / 1_000_000, Long::plus) }
        }
        override suspend fun findVideo(song: Song) = time("video") { net.findVideo(song) }
        override suspend fun otherVideos(song: Song, not: Set<String>) = time("others") { net.otherVideos(song, not) }
        override suspend fun videoType(videoId: String) = time("type") { net.videoType(videoId) }
        override suspend fun player(videoId: String) = time("player") { net.player(videoId) }
        override suspend fun frames(board: Storyboard) = time("board") { net.frames(board) }
        override suspend fun heatmap(videoId: String) = time("heat") { net.heatmap(videoId) }
        fun steps(): String = ORDER.mapNotNull { k -> took[k]?.let { "$k $it ms" } }.joinToString(", ")
        companion object { val ORDER = listOf("video", "others", "type", "player", "board", "heat") }
    }

    /**
     * The row for [song]: a loop (unrefined, cut later from the stream [height] lines tall) or the reason there is none.
     * The listener's choices in [old] are kept: videos they said "Not this video" to are never offered again, and a part
     * they picked stays while its video still passes. [chorusMs]: the song's best part, in the video's time, if known.
     */
    suspend fun find(song: Song, old: CanvasClipEntity?, height: Int, chorusMs: Long? = null, now: Long = System.currentTimeMillis()): CanvasClipEntity =
        findWithCost(song, old, height, chorusMs, now).row

    suspend fun findWithCost(song: Song, old: CanvasClipEntity?, height: Int, chorusMs: Long?, now: Long): Found {
        val timed = Timed(net)
        val found = findOn(timed, song, old, height, chorusMs, now)
        return Found(found.row, found.boardBytes, timed.steps())
    }

    private suspend fun findOn(net: Net, song: Song, old: CanvasClipEntity?, height: Int, chorusMs: Long?, now: Long): Found {
        if (!ClipGate.isSong(song)) return Found(clipRow(song.id, null, NoClip.NOT_A_SONG, old, now), 0)
        val rejected = old?.rejected().orEmpty()
        // A part the listener picked: its video is asked first, so a new search can't take the part away.
        val picked = old?.takeIf { it.picked }?.videoId?.takeIf { it !in rejected && !song.isVideo }
        val first = picked?.let { tryVideo(net, song, it, old, height, chorusMs, now, own = true) }
        if (first != null && first.row.videoId != null) return first
        val bytes = first?.boardBytes ?: 0L
        val video = if (song.isVideo) song.id else net.findVideo(song)
        if (video == null) return Found(clipRow(song.id, null, NoClip.NO_VIDEO, old, now), bytes)
        if (video in rejected) return Found(clipRow(song.id, null, NoClip.REJECTED, old, now), bytes)
        // The search found the picked part's video again: it was just judged.
        if (first != null && video == picked) return first
        val tried = tryVideo(net, song, video, old, height, chorusMs, now)
        var spent = bytes + tried.boardBytes
        // The video YouTube gave is a lyric video, an audio upload or not official: the real one may be a search away.
        if (tried.row.videoId == null && tried.row.why in SEARCH_AGAIN && !song.isVideo) {
            val others = try { net.otherVideos(song, rejected + video) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            for (other in others.take(OTHER_VIDEOS)) {
                val next = tryVideo(net, song, other, old, height, chorusMs, now)
                spent += next.boardBytes
                if (next.row.videoId != null) return Found(next.row, spent)
            }
        }
        // No better video: the song's own, whatever it is called (a lyric video, a live take, not marked official).
        if (tried.row.videoId == null && tried.row.why in SEARCH_AGAIN) {
            val asItIs = tryVideo(net, song, video, old, height, chorusMs, now, own = true)
            spent += asItIs.boardBytes
            // Its own reason, when it has one (a still picture, not playable), says more than "its title".
            return Found(asItIs.row, spent)
        }
        return Found(tried.row, spent)
    }

    /** One video through the gate (official, title, playable, not a still) and, if it passes, its window. */
    private suspend fun tryVideo(net: Net, song: Song, video: String, old: CanvasClipEntity?, height: Int, chorusMs: Long?, now: Long, own: Boolean = false): Found =
        coroutineScope {
            // 1.8.7: the questions that need only the video's id are asked side by side, and each answer is looked at in
            // the same order as before, so the row is the same; a request whose answer isn't needed is let go.
            val answer = async { try { Result.success(net.player(video)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) } }
            var heat: kotlinx.coroutines.Deferred<Heatmap?>? = null
            try {
                tryVideoWith(net, song, video, old, height, chorusMs, now, own, { answer.await().getOrThrow() }) { _ ->
                    async { try { net.heatmap(video) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } }.also { heat = it }
                }
            } finally {
                answer.cancel(); heat?.cancel()
            }
        }

    private suspend fun tryVideoWith(
        net: Net, song: Song, video: String, old: CanvasClipEntity?, height: Int, chorusMs: Long?, now: Long, own: Boolean,
        player: suspend () -> PlayerInfo, heatFor: (Storyboard) -> kotlinx.coroutines.Deferred<Heatmap?>,
    ): Found {
        fun no(why: NoClip, type: String?, bytes: Long = 0) = Found(clipRow(song.id, null, why, old, now, videoType = type), bytes)
        val type = net.videoType(video)?.removePrefix(TYPE_PREFIX)
        // [own]: the song's own video, with no better one found: its type and title are not held against it (owner,
        // 2026-11-13: "if a song has a video, Canvas should be allowed. This should be a universal rule"). What is left
        // is what can't make a loop at all: not playable, no stream, a still picture; and later, on its frames, flashing.
        if (!own && type != OFFICIAL) return no(NoClip.NOT_OFFICIAL, type)
        val info = player()
        if (!own && ClipGate.titleSays(song.title, info.title)) return no(NoClip.TITLE, type)
        if (!info.playable) return no(NoClip.RESTRICTED, type)
        val board = Storyboard.parse(info.storyboardSpec, info.lengthMs)
        // The "most replayed" curve comes beside the storyboard's sheets; it is only used for a video that moves.
        val heat = board?.let(heatFor)
        val frames = board?.let { net.frames(it) }
        val bytes = frames?.bytes ?: 0
        val length = maxOf(info.lengthMs, if (board != null && frames != null) frames.grids.size * board.intervalMs else 0)
        // A video with no length and no frames: nothing to cut a loop from.
        if (length < FrameJudge.WINDOW_MS) return no(NoClip.NO_STREAM, type, bytes)
        val verdict = if (board == null || frames == null || frames.grids.size < MIN_FRAMES) {
            // No preview frames: nothing to judge by, so the middle of the video (plan §3.4).
            FrameJudge.noFrames(length)
        } else {
            val bars = FrameJudge.bars(frames.grids)
            // The still check first: a still upload needs no "most replayed" curve.
            if (FrameJudge.isStill(frames.grids, bars)) return no(NoClip.STILL, type, bytes)
            // Without the curve the chorus or the middle decides: not worth failing the whole find over.
            val peak = heat?.await()?.let { BestPart.peakMs(it, length) }
            FrameJudge.judge(frames.grids, board.intervalMs, length, peak, chorusMs)
        }
        if (verdict !is FrameJudge.Verdict.Loop) return no(NoClip.STILL, type, bytes)
        val keep = old?.takeIf { it.picked && it.videoId == video && it.endMs > it.startMs }
        val clip = when {
            // The same part, already cut to its real frames at this height: nothing to redo.
            keep != null && keep.refined && keep.height == height -> keep.clip()!!
            keep != null -> VideoClip(video, keep.startMs, keep.endMs, height, verdict.cropX, verdict.bars)
            else -> VideoClip(video, verdict.startMs, verdict.endMs, height, verdict.cropX, verdict.bars)
        }
        val others = verdict.otherParts.filter { kotlin.math.abs(it - clip.startMs) >= FrameJudge.APART_MS }
        return Found(clipRow(song.id, clip, null, old, now, videoType = type, otherParts = others, picked = keep != null), bytes)
    }

    companion object {
        private const val TYPE_PREFIX = "MUSIC_VIDEO_TYPE_"
        /** A first video refused for these is not the last word: another is searched for ([Net.otherVideos]). */
        private val SEARCH_AGAIN = setOf(NoClip.TITLE.name, NoClip.NOT_OFFICIAL.name)
        private const val OTHER_VIDEOS = 2
        /** Fewer preview frames than this can't tell a still from a moving video. */
        private const val MIN_FRAMES = 8
        /** Storyboards are 0.21 MB at the median and 0.47 MB at most (100 sampled videos): more is not a storyboard. */
        private const val MAX_BOARD_BYTES = 2L * 1024 * 1024

        /** The finder on the real network: YouTube Music for the video, its type and curve, the visionOS player for the rest. */
        fun create(
            ytm: YouTubeMusic, api: InnerTube, http: OkHttpClient, decoder: SheetDecoder = BitmapSheetDecoder,
            /** Each player answer is kept here for the fetch that follows ([ClipFetcher] asks for none again). */
            answers: PlayerAnswers? = null,
        ): ClipFinder =
            ClipFinder(object : Net {
                override suspend fun findVideo(song: Song) = ytm.findMusicVideo(song)
                override suspend fun otherVideos(song: Song, not: Set<String>) = ytm.otherMusicVideos(song, not) { ClipGate.titleSays(song.title, it) }
                override suspend fun videoChoices(song: Song) = ytm.musicVideoChoices(song).map { VideoChoice(it.id, it.title, it.artistText) }

                // The WEB_REMIX player answer carries the type even where that client can't play the video.
                override suspend fun videoType(videoId: String) =
                    api.post("player", buildJsonObject { put("videoId", videoId) }).str("videoDetails", "musicVideoType")

                override suspend fun player(videoId: String) = withContext(Dispatchers.IO) {
                    PlayerInfo.parse(api.visionOsPlayer(videoId).also { answers?.put(videoId, it) })
                }

                override suspend fun frames(board: Storyboard) = fetchFrames(http, board, decoder)

                override suspend fun heatmap(videoId: String) = ytm.heatmap(videoId)
            })

        /**
         * Downloads [board]'s sheets and cuts them into grids. A sheet that fails ends it: the frames so far are what
         * there is (the still check needs only a few). Only network errors are thrown.
         */
        suspend fun fetchFrames(http: OkHttpClient, board: Storyboard, decoder: SheetDecoder): Frames = withContext(Dispatchers.IO) {
            val grids = ArrayList<Grid>(board.count)
            var bytes = 0L
            for (n in 0 until board.sheets) {
                val body = http.newCall(Request.Builder().url(board.sheetUrl(n)).build()).execute().use { r ->
                    if (r.isSuccessful) r.body.bytes() else null
                } ?: break
                bytes += body.size
                val sheet = decoder.decode(body) ?: break
                board.cut(sheet, n, grids)
                if (bytes > MAX_BOARD_BYTES) break
            }
            Frames(grids, bytes)
        }
    }
}

/** What the visionOS player answer says about a video, for the gate and the storyboard. */
data class PlayerInfo(
    /** playabilityStatus.status: "OK", "LOGIN_REQUIRED" (age or sign-in), "UNPLAYABLE", "ERROR"… */
    val status: String,
    val title: String,
    val lengthMs: Long,
    val isPrivate: Boolean = false,
    /** A live stream (on now, or one with no length yet). A finished stream with a length is a video like any other. */
    val isLive: Boolean = false,
    val storyboardSpec: String? = null,
) {
    val playable: Boolean get() = status == "OK" && !isPrivate && !isLive

    companion object {
        fun parse(res: JsonObject): PlayerInfo {
            val d = res.obj("videoDetails")
            val length = d.str("lengthSeconds")?.toLongOrNull() ?: 0L
            val live = d.str("isLive") == "true" || d.str("isLiveContent") == "true" && length <= 0
            val spec = (res.obj("storyboards")?.values?.firstOrNull() as? JsonObject).str("spec")
            return PlayerInfo(
                status = res.str("playabilityStatus", "status") ?: "ERROR",
                title = d.str("title").orEmpty(),
                lengthMs = length * 1000,
                isPrivate = d.str("isPrivate") == "true",
                isLive = live,
                storyboardSpec = spec,
            )
        }
    }
}

/** The parts of the gate that need no network: is it a song at all, is the video's type official, what its title says. */
object ClipGate {
    /** Podcasts, feed episodes, files on the phone, the listener's uploads and live stations are never looked up. */
    fun isSong(song: Song): Boolean = !song.isRss && !song.isLocal && !song.isUpload && !song.isEpisode && !song.isLive

    fun official(type: String?): Boolean = type?.removePrefix("MUSIC_VIDEO_TYPE_") == OFFICIAL

    /**
     * Whether a video's title says it is not the music video itself: the audio, a lyric video, a live take, a stage, a
     * cover, a fancam, a recording session, a jukebox, a film's background score… A word that is in the song's own
     * title doesn't count (a live album's song may use its live video). "Visualizer" is allowed: the still check
     * decides. "Full song" only counts when the title doesn't also say video ("Full Video Song" is the video).
     */
    fun titleSays(songTitle: String, videoTitle: String, lyricsOk: Boolean = false): Boolean {
        val song = songTitle.lowercase()
        val video = videoTitle.lowercase()
        fun counts(r: Regex) = r.containsMatchIn(video) && !r.containsMatchIn(song)
        if (WORDS.any(::counts)) return true
        if (!lyricsOk && LYRIC_WORDS.any(::counts)) return true
        if (FULL_SONG.containsMatchIn(video) && !VIDEO.containsMatchIn(video) && !FULL_SONG.containsMatchIn(song)) return true
        return (if (lyricsOk) SCRIPT - LYRIC_SCRIPT else SCRIPT).any { it in video && it !in song }
    }

    /** As in MusicVideoMatch: a word only where it stands alone ("live" is not in "alive", "stage" not in "backstage"). */
    private fun words(vararg w: String) = w.map { Regex("(?<![\\p{L}\\p{N}])${Regex.escape(it)}(?![\\p{L}\\p{N}])") }

    private val WORDS = words(
        "audio", "karaoke", "chords", "performance", "live", "stage", "cover", "fancam", "fan cam",
        "recording", "jukebox", "bgm",
        // Spanish, Portuguese.
        "en vivo", "ao vivo", "en directo",
    )
    /**
     * "Lyric video" and its like. An official one is let through when the song has no other video ([lyricsOk]; owner,
     * 2026-11-13: "if the song has a video it should have a canvas"): the still check and the second look still apply.
     */
    private val LYRIC_WORDS = words("lyric", "lyrics", "lyrical", "letra", "letras", "paroles", "testo")
    private val LYRIC_SCRIPT = setOf("가사", "歌詞", "歌词")
    private val FULL_SONG = words("full song").single()
    private val VIDEO = words("video").single()

    /** Words in scripts without spaces between words: matched anywhere in the title. */
    private val SCRIPT = listOf(
        "직캠", "무대", "가사", "라이브", // Korean: fancam, stage, lyrics, live
        "推しカメラ", "歌詞", "ライブ", "歌ってみた", // Japanese: member cam, lyrics, live, "I sang it" covers
        "歌词", "现场", "翻唱", // Chinese: lyrics, live, cover
    )
}

// ============================================================================ ClipRefine.kt

/**
 * The second look at a Canvas loop, on its real frames (1.8.6, plan-canvas §3.4 and §11a R4). The finder chose the
 * seconds from preview pictures two seconds apart; here the kept file's own frames, read small, say three things:
 * - **where the loop ends**: on one of the video's own cuts, 5 to 9 s in, so the restart looks like its editing;
 * - **whether it flashes**: more than three flashes in any second over a quarter of the picture is never shown;
 * - **where the people are**: the crop follows the faces found (Android's own face finder), so heads aren't cut off.
 *
 * Everything here is plain arithmetic on small grids ([ClipDecode] reads them from the file), so it is tested without
 * a phone.
 */
object ClipRefine {
    const val GRID_W = 32
    const val GRID_H = 18

    /** One frame read small: its time in the video and its brightness on a [GRID_W] x [GRID_H] grid (0..255 each). */
    class Frame(val timeMs: Long, val grid: ByteArray)

    /** A face found in a frame: its middle across the whole frame (0..1), its size (eye distance over the frame's width), how sure. */
    data class Face(val timeMs: Long, val x: Float, val size: Float, val confidence: Float)

    /** What the second look says. [cropX] null: no faces to go by, the finder's guess stays. */
    data class Refined(
        val endMs: Long, val cropX: Float?, val flashing: Boolean, val cutsMs: List<Long>, val faces: Int,
        /** The crop scene by scene (from each cut on), for the scenes whose faces agree; empty when none does. */
        val crops: List<SceneCrop> = emptyList(),
        /** Most of the loop is a face filling the frame: an upright crop of it shows half a face, larger than life. */
        val closeUp: Boolean = false,
    )

    /** A face this large (eye distance over the frame's width) fills an upright crop: seen on the A16, 2026-11-13. */
    private const val CLOSE_FACE = 0.085f

    /**
     * True when more than half of the loop's time is close-ups: the stretches between sightings of a large face. A
     * silent close-up of someone singing other words than the ones heard is also what looks most out of step.
     */
    fun closeUp(faces: List<Face>, startMs: Long, endMs: Long, cutsMs: List<Long> = emptyList()): Boolean {
        if (endMs <= startMs) return false
        // Scene by scene (the finder misses a sighting now and then): a scene with two large sightings counts whole.
        val starts = listOf(startMs) + cutsMs.filter { it > startMs && it < endMs }
        var close = 0L
        starts.forEachIndexed { i, from ->
            val to = starts.getOrElse(i + 1) { endMs }
            val seen = faces.filter { it.timeMs >= from && it.timeMs < to }
            val large = seen.filter { it.size >= CLOSE_FACE }.map { it.timeMs }.distinct().size
            // Large in most of the scene's sightings, not for a moment of it.
            if (large >= 2 && large * 2 > seen.map { it.timeMs }.distinct().size) close += to - from
        }
        return close >= (endMs - startMs) * CLOSE_SHARE
    }

    /** The share of a loop's time that close-ups may take before another part is tried. */
    private const val CLOSE_SHARE = 0.45f

    /** A cut: this much of the brightness changes from one frame to the next (of 255), and far more than around it. */
    private const val CUT = 22f
    /** A cell counts toward a flash when it changes by a tenth of the range; a flash needs a quarter of the picture. */
    private const val FLASH_STEP = 26
    private const val FLASH_AREA = 0.25f
    /** More than three flashes (a change and its opposite) in a second: seven changes of direction or more. */
    private const val FLASH_CHANGES = 7
    /** The upright band a tall phone shows of a wide picture, as a share of its width (for placing the crop). */
    const val BAND = 0.3f
    /** The crop follows the faces when this share of them (by size and sureness) fits in one band. */
    private const val AGREE = 0.6

    /** How much two frames differ: the mean change of a cell, 0..255. */
    fun change(a: ByteArray, b: ByteArray): Float {
        var sum = 0
        for (i in a.indices) sum += abs((a[i].toInt() and 0xff) - (b[i].toInt() and 0xff))
        return sum.toFloat() / a.size
    }

    /** The times of the first frame after each cut. */
    fun cuts(frames: List<Frame>): List<Long> {
        if (frames.size < 3) return emptyList()
        val d = FloatArray(frames.size)
        for (i in 1 until frames.size) d[i] = change(frames[i - 1].grid, frames[i].grid)
        val out = ArrayList<Long>()
        for (i in 1 until frames.size) {
            val before = if (i > 1) d[i - 1] else 0f
            val after = if (i + 1 < frames.size) d[i + 1] else 0f
            // A cut stands alone: movement and dissolves change several frames in a row by about as much.
            if (d[i] >= CUT && d[i] >= 3f * maxOf(before, after, 2f)) out += frames[i].timeMs
        }
        return out
    }

    /** True when the frames flash more than three times in any one second over a quarter of the picture or more. */
    fun flashing(frames: List<Frame>): Boolean {
        // Each large change of brightness, and which way it went.
        val times = ArrayList<Long>(); val up = ArrayList<Boolean>()
        for (i in 1 until frames.size) {
            val a = frames[i - 1].grid; val b = frames[i].grid
            var cells = 0; var sum = 0
            for (k in a.indices) {
                val step = (b[k].toInt() and 0xff) - (a[k].toInt() and 0xff)
                if (abs(step) >= FLASH_STEP) { cells++; sum += step }
            }
            if (cells >= a.size * FLASH_AREA && sum != 0) { times += frames[i].timeMs; up += sum > 0 }
        }
        // Changes of direction inside any one second.
        for (i in times.indices) {
            var changes = 1; var last = up[i]
            var j = i + 1
            while (j < times.size && times[j] - times[i] <= 1000) {
                if (up[j] != last) { changes++; last = up[j] }
                j++
            }
            if (changes >= FLASH_CHANGES) return true
        }
        return false
    }

    /**
     * Where the loop ends: on the last cut that leaves it 5 to 9 s long; with no such cut, 8 s in or where the frames
     * end, whichever comes first (never under what there is).
     */
    fun end(startMs: Long, cutsMs: List<Long>, framesEndMs: Long): Long {
        val cut = cutsMs.lastOrNull { it - startMs in ClipRepository.MIN_LOOP_MS..ClipRepository.MAX_LOOP_MS && it <= framesEndMs }
        return cut ?: minOf(startMs + 8_000L, framesEndMs).coerceAtLeast(startMs + 1)
    }

    /**
     * Where the crop sits (0 the picture's left edge, 1 its right: [VideoClip.cropX]) so that the faces are in an upright
     * band. Faces seen in one frame only are not trusted (the finder calls a lamp a face now and then): null then.
     */
    fun cropX(faces: List<Face>, bars: Bars, sightings: Int = 3): Float? {
        if (faces.map { it.timeMs }.distinct().size < sightings) return null
        val across = (1f - bars.left - bars.right).takeIf { it > 0.1f } ?: 1f
        val left = if (across == 1f) 0f else bars.left
        // The middle by weight: large, sure faces count most, and one face off to the side doesn't pull it.
        val sorted = faces.map { ((it.x - left) / across).coerceIn(0f, 1f) to (it.size * it.confidence).coerceAtLeast(0.0001f) }.sortedBy { it.first }
        val half = sorted.sumOf { it.second.toDouble() } / 2
        var run = 0.0
        var middle = sorted.last().first
        for ((x, w) in sorted) { run += w; if (run >= half) { middle = x; break } }
        // One place for the whole loop only when the faces agree on it: a loop of several scenes with people here and
        // there (or a wall the finder took for a face) keeps the finder's guess, which a wrong move would only spoil.
        val near = sorted.filter { abs(it.first - middle) <= BAND / 2f }.sumOf { it.second.toDouble() }
        if (near < AGREE * 2 * half) return null
        return ((middle - BAND / 2f) / (1f - BAND)).coerceIn(0f, 1f)
    }

    /** Where what moves is, when no faces say: a share of the movement this large in one upright band is the subject. */
    private const val MOTION_SHARE = 0.55f

    /**
     * Where the crop sits by movement alone (the face finder only knows faces turned to the camera): the upright band
     * that holds most of what changes from frame to frame, when one band clearly does (someone dancing or running in
     * front of a still background). A moving camera changes the whole picture alike, and a still scene nothing: null.
     */
    fun motionX(frames: List<Frame>, bars: Bars): Float? {
        if (frames.size < 10) return null
        val cols = FloatArray(GRID_W)
        var pairs = 0
        for (i in 1 until frames.size) {
            val a = frames[i - 1].grid; val b = frames[i].grid
            if (change(a, b) >= CUT) continue
            for (k in a.indices) cols[k % GRID_W] += abs((b[k].toInt() and 0xff) - (a[k].toInt() and 0xff))
            pairs++
        }
        if (pairs < 8) return null
        val across = (1f - bars.left - bars.right).takeIf { it > 0.1f } ?: 1f
        val first = if (across == 1f) 0 else Math.round(bars.left * GRID_W)
        val n = Math.round(across * GRID_W).coerceAtMost(GRID_W - first)
        val w = Math.round(BAND * n).coerceAtLeast(1)
        if (n < 4 || w >= n) return null
        var total = 0f
        for (c in first until first + n) total += cols[c]
        // Barely anything moves (under one step of brightness a cell, a frame): nothing to go by.
        if (total / pairs / (n * GRID_H) < 1f) return null
        var best = 0f; var bestAt = first
        for (s in first..first + n - w) {
            var sum = 0f
            for (c in s until s + w) sum += cols[c]
            if (sum > best) { best = sum; bestAt = s }
        }
        if (best < total * MOTION_SHARE) return null
        val middle = (bestAt - first + w / 2f) / n
        return ((middle - BAND / 2f) / (1f - BAND)).coerceIn(0f, 1f)
    }

    /** The whole second look at a loop that starts at [startMs] (the frames' own clock). */
    fun judge(frames: List<Frame>, faces: List<Face>, startMs: Long, bars: Bars): Refined {
        val from = frames.filter { it.timeMs >= startMs }
        val step = if (from.size > 1) (from.last().timeMs - from.first().timeMs) / (from.size - 1) else 33L
        val framesEnd = (from.lastOrNull()?.timeMs ?: startMs) + step
        val cuts = cuts(from)
        // The longest calm loop: if the stretch up to the last cut flashes (a strobe late in it), an earlier cut is the end.
        var end = end(startMs, cuts, framesEnd)
        while (flashing(from.filter { it.timeMs < end })) {
            end = cuts.lastOrNull { it < end && it - startMs >= ClipRepository.MIN_LOOP_MS } ?: break
        }
        val shown = from.filter { it.timeMs < end }
        val seen = faces.filter { it.timeMs in startMs until end }
        val scenes = sceneCrops(seen, startMs, end, cuts, bars, shown)
        // With a crop per scene, the scenes that have none keep the finder's guess: the faces of the other scenes say
        // nothing about them.
        return Refined(end, if (scenes.isEmpty()) cropX(seen, bars) ?: motionX(shown, bars) else null, flashing(shown), cuts, faces.size, scenes, closeUp(seen, startMs, end, cuts))
    }

    /**
     * The crop scene by scene: a loop of several scenes has its people in a different place in each, and no one place
     * serves them all. A scene gets its own when two sightings or more in it agree; the others are marked to use the
     * loop's own (below 0). Empty when no scene has one, or the loop is a single scene (its crop is the loop's).
     */
    fun sceneCrops(faces: List<Face>, startMs: Long, endMs: Long, cutsMs: List<Long>, bars: Bars, frames: List<Frame> = emptyList()): List<SceneCrop> {
        val starts = listOf(startMs) + cutsMs.filter { it > startMs && it < endMs }
        if (starts.size < 2) return emptyList()
        val crops = starts.mapIndexed { i, from ->
            val to = starts.getOrElse(i + 1) { endMs }
            SceneCrop(
                from,
                cropX(faces.filter { it.timeMs >= from && it.timeMs < to }, bars, sightings = 2)
                    ?: motionX(frames.filter { it.timeMs >= from && it.timeMs < to }, bars) ?: -1f,
            )
        }
        return if (crops.any { it.cropX >= 0f }) crops else emptyList()
    }
}

/** Reads a kept loop's frames and judges them ([ClipRefine]); null when this phone can't read the file. */
fun interface ClipRefiner {
    suspend fun refine(file: java.io.File, loop: VideoClip): ClipRefine.Refined?
}

// ============================================================================ Storyboard.kt

/**
 * A video's preview frames ("storyboards"): small pictures of the whole video, one every 1, 2 or 5 seconds, sent with
 * the player answer (plan-canvas §1.2, §3.3). Canvas judges a whole video from them without downloading or decoding any
 * of the video itself: is it a still picture, where are its black bars, which seconds move.
 *
 * The spec is "base url|level 0|level 1|…", each level "width#height#count#columns#rows#interval ms#name#sigh"; the last
 * level has the largest frames (160x90). A sheet holds columns x rows frames.
 */
class Storyboard(
    private val base: String,
    private val level: Int,
    private val name: String,
    private val sigh: String,
    val frameW: Int,
    val frameH: Int,
    val count: Int,
    val cols: Int,
    val rows: Int,
    val intervalMs: Long,
) {
    val perSheet: Int get() = cols * rows
    val sheets: Int get() = (count + perSheet - 1) / perSheet

    /** The [n]th sheet's address (the sigh's "$" must be escaped, or YouTube answers 404). */
    fun sheetUrl(n: Int): String =
        base.replace("\$L", level.toString()).replace("\$N", name.replace("\$M", n.toString())) + "&sigh=" + sigh.replace("$", "%24")

    /**
     * Cuts the frames out of sheet number [n] (decoded to grey values) and adds each, reduced to a [Grid], to [out];
     * stops at [count]. A sheet smaller than it should be (the last one often is) gives what it holds.
     */
    fun cut(sheet: Sheet, n: Int, out: MutableList<Grid>) {
        for (i in 0 until perSheet) {
            if (n * perSheet + i >= count) return
            val x0 = (i % cols) * frameW
            val y0 = (i / cols) * frameH
            if (x0 + frameW > sheet.width || y0 + frameH > sheet.height) return
            out += Grid.of(sheet, x0, y0, frameW, frameH)
        }
    }

    /** Where one frame sits: sheet number [sheet], its top-left corner at ([x], [y]) in that sheet. */
    data class Spot(val sheet: Int, val x: Int, val y: Int)

    /** The frame nearest the video's [ms] (the stills of "Pick another part"). */
    fun frameAt(ms: Long): Spot {
        val i = ((ms.coerceAtLeast(0) + intervalMs / 2) / intervalMs).coerceAtMost(count - 1L).toInt()
        val k = i % perSheet
        return Spot(i / perSheet, (k % cols) * frameW, (k / cols) * frameH)
    }

    companion object {
        /** The largest level of [spec]; null when it can't be read. [lengthMs] stands in for a missing interval. */
        fun parse(spec: String?, lengthMs: Long = 0): Storyboard? {
            val parts = spec?.split('|') ?: return null
            if (parts.size < 2) return null
            val f = parts.last().split('#')
            if (f.size < 8) return null
            val w = f[0].toIntOrNull() ?: return null
            val h = f[1].toIntOrNull() ?: return null
            val count = f[2].toIntOrNull() ?: return null
            val cols = f[3].toIntOrNull() ?: return null
            val rows = f[4].toIntOrNull() ?: return null
            if (w <= 0 || h <= 0 || count <= 0 || cols <= 0 || rows <= 0) return null
            // Level 0's interval is 0 (its frames are spread over the video); the larger levels say theirs.
            val interval = f[5].toLongOrNull()?.takeIf { it > 0 } ?: (if (lengthMs > 0) lengthMs / count else return null)
            return Storyboard(parts[0], parts.size - 2, f[6], f[7], w, h, count, cols, rows, interval)
        }
    }
}

/** A decoded sheet as grey values (0..255), row by row. */
class Sheet(val width: Int, val height: Int, val luma: IntArray)

/** Turns a sheet's bytes (a JPEG or WebP) into grey values. Behind an interface so tests need no Android. */
fun interface SheetDecoder {
    fun decode(bytes: ByteArray): Sheet?

    companion object {
        /** Grey value of an ARGB pixel, by the eye's weights (green counts most). */
        fun luma(argb: Int): Int = ((argb shr 16 and 255) * 3 + (argb shr 8 and 255) * 6 + (argb and 255)) / 10
    }
}

/** The real decoder: Android's own. */
object BitmapSheetDecoder : SheetDecoder {
    override fun decode(bytes: ByteArray): Sheet? {
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return try {
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            Sheet(bmp.width, bmp.height, IntArray(px.size) { SheetDecoder.luma(px[it]) })
        } finally {
            bmp.recycle()
        }
    }
}

/** One preview frame reduced to [W] x [H] grey values (0..255), row by row: all the judging needs. */
class Grid(val v: IntArray) {
    init { require(v.size == W * H) }

    operator fun get(x: Int, y: Int): Int = v[y * W + x]

    companion object {
        const val W = 32
        const val H = 18

        /** The average of each cell of the [w] x [h] frame at ([x0], [y0]) in [sheet]. */
        fun of(sheet: Sheet, x0: Int, y0: Int, w: Int, h: Int): Grid {
            val out = IntArray(W * H)
            for (cy in 0 until H) for (cx in 0 until W) {
                val ya = y0 + cy * h / H
                val yb = (y0 + (cy + 1) * h / H).coerceAtLeast(ya + 1)
                val xa = x0 + cx * w / W
                val xb = (x0 + (cx + 1) * w / W).coerceAtLeast(xa + 1)
                var sum = 0; var n = 0
                for (y in ya until yb) for (x in xa until xb) { sum += sheet.luma[y * sheet.width + x]; n++ }
                out[cy * W + cx] = if (n > 0) sum / n else 0
            }
            return Grid(out)
        }

        /** A grid as text (base64 of its bytes), for saved fixtures and diagnostics. */
        fun encode(g: Grid): String = java.util.Base64.getEncoder().encodeToString(ByteArray(W * H) { g.v[it].coerceIn(0, 255).toByte() })

        fun decode(s: String): Grid = java.util.Base64.getDecoder().decode(s.trim()).let { b -> Grid(IntArray(W * H) { b[it].toInt() and 255 }) }
    }
}
