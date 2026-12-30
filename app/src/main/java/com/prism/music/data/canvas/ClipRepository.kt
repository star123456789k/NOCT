package com.prism.music.data.canvas

import com.prism.music.data.db.CanvasClipDao
import com.prism.music.data.db.CanvasClipEntity
import com.prism.music.data.model.Song
import com.prism.music.data.spotify.SpotifyCanvas
import com.prism.music.data.spotify.SpotifyCanvasAnswer
import com.prism.music.data.spotify.SpotifyError
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okio.BufferedSink
import okio.BufferedSource

/**
 * A song's Canvas loop from its music video, start to finish (1.8.6): the row that says which video and which seconds
 * ([ClipFinder], kept in `canvas_clips`), the file that holds them ([ClipFetcher]), and the loop inside that file that
 * starts on a key frame. What comes out is a [CanvasArtwork] the player shows like an animated cover.
 *
 * [allowed] is asked before anything touches the network (the caller folds Wi-Fi, the mobile-data chip and Data saver
 * into it): not allowed, a loop already on the phone still plays and every other song shows its cover.
 */
class ClipRepository(private val dao: CanvasClipDao, private val finder: ClipFinder, private val fetcher: ClipFetcher) {

    /** The listener's "Use:" for one song, if they chose. */
    suspend fun choice(songId: String): CanvasSource? = CanvasSource.of(dao.get(songId)?.prefer)

    /** The row as it stands (diagnostics, the song's menu). */
    suspend fun row(songId: String): CanvasClipEntity? = dao.get(songId)

    // ------------------------------------------------------------ The song's own choices (plan §3.8, the ⋯ menu)

    /** The kept loops on the phone, for "Not this video" to drop that video's files ([ClipFiles.delete]); set by the app. */
    var files: ClipFiles? = null

    private val changed = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Goes up each time the listener changes a song's row here, so the player looks at the song's canvas again. */
    val changes: kotlinx.coroutines.flow.StateFlow<Int> = changed

    private fun bump() {
        while (true) { val v = changed.value; if (changed.compareAndSet(v, v + 1)) return }
    }

    /** The song's loop as "Pick another part" shows it: the part playing first, then the other good ones. */
    data class Parts(val videoId: String, val current: Long, val others: List<Long>) {
        val all: List<Long> get() = listOf(current) + others
    }

    /** The parts of the song's loop, or null when it has none. */
    suspend fun parts(songId: String): Parts? {
        val row = dao.get(songId) ?: return null
        val video = row.videoId ?: return null
        return Parts(video, row.startMs, row.otherParts().filter { it != row.startMs }.take(MAX_OTHER_PARTS))
    }

    /**
     * "Use:" for one song ([source] null: back to the setting's order). Works before the song was ever looked up: the
     * row then only holds the choice, and is looked up as if new.
     */
    suspend fun setChoice(songId: String, source: CanvasSource?) {
        val row = dao.get(songId)
        if (row == null && source == null) return
        dao.put((row ?: clipRow(songId, null, NoClip.NO_VIDEO, null, now = 0)).copy(prefer = source?.stored))
        bump()
    }

    /**
     * "Pick another part": the loop becomes [PICK_LENGTH_MS] from [startMs] of the same video, picked by the listener (a
     * new guess never replaces it) and cut again to the real frames when it is next fetched. The part it was takes the
     * picked one's place among the others. False when the song has no loop.
     */
    suspend fun pickPart(songId: String, startMs: Long): Boolean {
        val row = dao.get(songId) ?: return false
        if (row.videoId == null || startMs < 0) return false
        // The part already playing: kept as it is (already cut to its frames), only marked as the listener's.
        if (startMs == row.startMs) {
            if (!row.picked) { dao.put(row.copy(picked = true)); bump() }
            return true
        }
        val others = row.otherParts().let { o ->
            val at = o.indexOf(startMs)
            if (at >= 0) o.toMutableList().apply { set(at, row.startMs) } else listOf(row.startMs) + o
        }.filter { it != startMs }.distinct()
        dao.put(row.copy(startMs = startMs, endMs = startMs + PICK_LENGTH_MS, refined = false, picked = true, windows = others.joinToString(","), crops = ""))
        bump()
        return true
    }

    /** The videos "Pick another video" offers for the song (a search; empty offline), and which one it uses now. */
    suspend fun videos(song: Song): List<ClipFinder.VideoChoice> = try {
        finder.choices(song, dao.get(song.id))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    /**
     * "Pick another video": the song's loop is cut from [videoId] from now on (the listener's pick: a new search never
     * replaces it), and the song uses its video even where its animated cover would come first. False when that video
     * can't make a loop (a still picture, not playable) or couldn't be asked about: the song keeps what it had.
     */
    suspend fun pickVideo(song: Song, videoId: String, height: Int, now: Long = System.currentTimeMillis()): Boolean = lock(song.id).withLock {
        val old = dao.get(song.id)
        val row = try { finder.forVideo(song, videoId, old, height, now) } catch (e: CancellationException) { throw e } catch (e: Exception) { return@withLock false }
        if (row.videoId == null) return@withLock false
        dao.put(row.copy(prefer = CanvasSource.VIDEO.stored))
        bump()
        true
    }

    /**
     * "Not this video": the song's video is never offered for it again (a later search skips it), its loop goes, and so
     * do the files kept of it; the song shows its animated cover if it has one, else its cover. False when it has no loop.
     */
    suspend fun rejectVideo(songId: String, now: Long = System.currentTimeMillis()): Boolean {
        val row = dao.get(songId) ?: return false
        val video = row.videoId ?: return false
        val rejected = (row.rejected() + video).joinToString(",")
        dao.put(clipRow(songId, null, NoClip.REJECTED, row.copy(rejectedVideos = rejected), now, videoType = row.videoType))
        files?.let { f -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { f.delete(video) } }
        bump()
        return true
    }

    /**
     * The loop for [song] cut at up to [height] lines, or null: no video that passes, nothing on the phone and no
     * network allowed, or the fetch failed (the cover shows; it is asked again next time).
     */
    suspend fun artworkFor(
        song: Song, height: Int, saved: Boolean, allowed: () -> Boolean, chorusMs: Long? = null, now: Long = System.currentTimeMillis(),
        /** The player's wait for this song ([times]), when it is the player asking: each step is counted on it. */
        run: CanvasTimes.Run? = null,
    ): CanvasArtwork? {
        run?.step("cover")
        return lock(song.id).withLock {
            run?.step("wait")
            loopFor(song, height, saved, allowed, chorusMs, now, retried = false, run).also { art ->
                if (run != null) { if (art != null) times.handed(run, art.url) else run.end("no loop") }
            }
        }
    }

    /** The player's waits, song by song, from asking to the loop's first frame drawn (the live test, diagnostics). */
    val times = CanvasTimes()

    /** One song at a time is worked on once: the player, the look ahead and a download may all ask for the same one. */
    private val locks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    private fun lock(songId: String) = locks.getOrPut(songId) { kotlinx.coroutines.sync.Mutex() }

    /**
     * Looks the song's video up (which video, which seconds: no video is fetched) if that hasn't been done, so the player
     * can do it while it still asks whether the song has an animated cover. Whoever asks for the loop next finds it done.
     */
    suspend fun findAhead(song: Song, height: Int, allowed: () -> Boolean, now: Long = System.currentTimeMillis(), run: CanvasTimes.Run? = null) {
        lock(song.id).withLock {
            if (needsFinding(dao.get(song.id), now) && allowed()) {
                // Its time runs beside the cover's lookup: what is left of it when the loop is asked for shows as "wait".
                val t = System.nanoTime()
                var steps = ""
                find(song, dao.get(song.id), height, null, now) { steps = it }
                run?.note("wait", "found ahead in ${(System.nanoTime() - t) / 1_000_000} ms: $steps")
            }
        }
    }

    private suspend fun loopFor(song: Song, height: Int, saved: Boolean, allowed: () -> Boolean, chorusMs: Long?, now: Long, retried: Boolean, run: CanvasTimes.Run?): CanvasArtwork? {
        var row = dao.get(song.id)
        // A "no loop" is asked again after a week (a video may have been posted); a loop that was found stays.
        if (needsFinding(row, now) && allowed()) row = find(song, row, height, chorusMs, now) { s -> run?.note("find", s) } ?: row
        run?.step("find")
        var clip = row?.clip() ?: return null
        var got = fetcher.fetch(clip.videoId, clip.startMs, clip.endMs, height, saved, allowed)
        run?.step("fetch")
        run?.note("fetch", fetchNote(got))
        if (got is ClipFetch.None && got.why in GONE && allowed() && row?.picked != true) {
            // The video went away or changed under the row: look once more, and take what that finds.
            row = find(song, row, height, chorusMs, now) { s -> run?.note("find", s) } ?: return null
            run?.step("find")
            clip = row.clip() ?: return null
            got = fetcher.fetch(clip.videoId, clip.startMs, clip.endMs, height, saved, allowed)
            run?.step("fetch")
            run?.note("fetch", fetchNote(got))
        }
        if (got !is ClipFetch.Got) return null
        var loop = loopIn(clip, got.startMs, got.endMs, got.keyFramesMs).copy(height = got.height)
        val current = row ?: return null
        // The second look, on the real frames, once per loop and before it is ever shown (a flashing loop never is).
        if (!loop.refined && got.file.path !in unreadable) {
            val judged = try { refiner?.refine(got.file, loop) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            run?.step("decode")
            run?.note("decode", when { judged == null -> "not read"; judged.flashing -> "flashing"; judged.closeUp -> "close-up"; else -> "calm" })
            when {
                judged == null -> if (refiner != null) unreadable += got.file.path
                judged.flashing -> {
                    // Another part of the same video, once; if that flashes too (or there is none), the cover.
                    val next = current.otherParts().firstOrNull { it != current.startMs }
                    if (next == null || retried) {
                        dao.put(clipRow(song.id, null, NoClip.FLASHING, current, now, videoType = current.videoType))
                        run?.step("write")
                        return null
                    }
                    dao.put(current.copy(
                        startMs = next, endMs = next + PICK_LENGTH_MS, refined = false, picked = false, crops = "",
                        windows = current.otherParts().filter { it != next && it != current.startMs }.joinToString(","),
                    ))
                    run?.step("write")
                    return loopFor(song, height, saved, allowed, chorusMs, now, retried = true, run)
                }
                // Mostly a face filling the frame (half a face, upright): the next part is tried once, unless the listener
                // picked this one. The part stays among the others, last, so "Pick another part" can still have it.
                judged.closeUp && !retried && !current.picked && allowed() && current.otherParts().any { it != current.startMs } -> {
                    val next = current.otherParts().first { it != current.startMs }
                    dao.put(current.copy(
                        startMs = next, endMs = next + PICK_LENGTH_MS, refined = false, crops = "",
                        windows = (current.otherParts().filter { it != next && it != current.startMs } + current.startMs).joinToString(","),
                    ))
                    run?.step("write")
                    return loopFor(song, height, saved, allowed, chorusMs, now, retried = true, run)
                }
                else -> loop = loop.copy(endMs = judged.endMs.coerceIn(loop.startMs + 1, got.endMs.coerceAtLeast(loop.startMs + 1)), cropX = judged.cropX ?: loop.cropX, refined = true, crops = judged.crops)
            }
        }
        if (loop.startMs != current.startMs || loop.endMs != current.endMs || got.height != current.height || got.itag != current.itag ||
            loop.cropX != current.cropX || loop.refined != current.refined || SceneCrop.encode(loop.crops) != current.crops
        ) {
            dao.put(current.copy(startMs = loop.startMs, endMs = loop.endMs, height = got.height, itag = got.itag, cropX = loop.cropX, refined = loop.refined, crops = SceneCrop.encode(loop.crops)))
        }
        run?.step("write")
        return CanvasArtwork(url = fileUrl(got.file, loop), title = song.title, artist = song.artistText, album = song.album?.title, clip = loop)
    }

    private fun fetchNote(got: ClipFetch): String = when (got) {
        is ClipFetch.Got -> if (got.fromNetwork) "network: ${got.steps}" else "kept"
        is ClipFetch.None -> "none: ${got.why.name.lowercase()}"
    }

    /**
     * The player's last wait for a loop, step by step, from asking to its first frame drawn (or to "no loop"): see
     * [CanvasTimes] (the live test, diagnostics).
     */
    val lastTimes: String? get() = times.last

    /** Reads a kept loop's real frames ([ClipDecode] on a phone); set by the app, absent in most tests. */
    var refiner: ClipRefiner? = null
    /** Files this phone couldn't read frames from: not tried again until Prism restarts. */
    private val unreadable = java.util.Collections.synchronizedSet(HashSet<String>())

    private suspend fun find(
        song: Song, old: CanvasClipEntity?, height: Int, chorusMs: Long?, now: Long, steps: (String) -> Unit = {},
    ): CanvasClipEntity? = try {
        val found = finder.findWithCost(song, old, height, chorusMs, now)
        steps(found.steps)
        found.row.also { dao.put(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Offline or a hiccup: what was known stays, and it is asked again next time.
        null
    }

    companion object {
        private val GONE = setOf(ClipFetch.Why.UNPLAYABLE, ClipFetch.Why.OUT_OF_RANGE, ClipFetch.Why.NO_STREAM)
        const val MIN_LOOP_MS = 5_000L
        const val MAX_LOOP_MS = 9_000L
        /** A part the listener picks runs this long from where they tapped (cut to the real frames when fetched). */
        const val PICK_LENGTH_MS = 8_000L
        /** "Pick another part" shows the part playing and up to this many others. */
        const val MAX_OTHER_PARTS = 4

        fun needsFinding(row: CanvasClipEntity?, now: Long): Boolean =
            row == null || (row.videoId == null && (now - row.checkedAt > CLIP_RECHECK_MS || (row.why in ASK_AGAIN && row.checkedAt < RULES_CHANGED_AT)))

        /**
         * 1.8.6, before its release: a first video refused by its title or type now has another searched for, and an
         * official lyric video is let through. A "no" of that kind given before then is asked again, not kept a week.
         */
        const val RULES_CHANGED_AT = 1794606067204L
        private val ASK_AGAIN = setOf(NoClip.TITLE.name, NoClip.NOT_OFFICIAL.name)

        /**
         * The loop inside a kept file: it must start on a key frame (the phone decodes everything since the last one
         * before the first frame shows, up to 1.4 s at 1080p on the A16), so the wanted start moves to the nearest key
         * frame that leaves at least [MIN_LOOP_MS] before the file ends, and the length stays within 5 to 9 s. A loop
         * already cut to the real frames keeps its end.
         */
        fun loopIn(want: VideoClip, fileStartMs: Long, fileEndMs: Long, keyFramesMs: List<Long>): VideoClip {
            val keys = (keyFramesMs + fileStartMs).filter { it >= fileStartMs && it + MIN_LOOP_MS <= fileEndMs }.distinct().sorted()
            val start = keys.minWithOrNull(compareBy<Long>({ kotlin.math.abs(it - want.startMs) }, { it })) ?: fileStartMs
            val end = if (want.refined && start == want.startMs) want.endMs.coerceIn(start + 1, fileEndMs.coerceAtLeast(start + 1))
            else (start + want.lengthMs.coerceIn(MIN_LOOP_MS, MAX_LOOP_MS)).coerceAtMost(fileEndMs.coerceAtLeast(start + 1))
            val kept = want.refined && start == want.startMs
            return want.copy(startMs = start, endMs = end, fileStartMs = fileStartMs, refined = kept, crops = if (kept) want.crops else emptyList())
        }

        /** The file's address for the player; the loop's seconds ride along so another part of the same file is another clip. */
        fun fileUrl(file: File, loop: VideoClip): String = "file://" + file.absolutePath + "#" + loop.startMs + "-" + loop.endMs
    }

    /**
     * Gets [song]'s loop onto the phone before it shows (the next songs, a download: [CanvasAhead]); what would show is
     * thrown away. A loop already kept costs no network. True when a loop is on the phone.
     */
    suspend fun prepare(song: Song, height: Int, saved: Boolean, allowed: () -> Boolean): Boolean =
        artworkFor(song, height, saved, allowed) != null
}

// ============================================================================ Fmp4.kt

/**
 * The few parts of a fragmented MP4 (YouTube's video-only streams: ftyp + moov, a sidx, then moof/mdat pairs) the
 * Canvas fetch needs to cut a few seconds out of a video and keep them as a file that plays by itself. Pure functions
 * over bytes, so each is tested on real YouTube bytes without a phone.
 */
object Fmp4 {

    /** One fragment as the stream's index (sidx) lists it: it starts on a key frame. Times in [Sidx.timescale] ticks. */
    data class Fragment(
        val index: Int,
        /** Byte range in the whole stream, [offset] inclusive to [end] exclusive. */
        val offset: Long,
        val size: Long,
        val startTicks: Long,
        val durationTicks: Long,
        /** The sidx reference's third word (starts-with-SAP, SAP type, delta), copied into the cut file's own index. */
        val sapWord: Long,
    ) {
        val end: Long get() = offset + size
        val endTicks: Long get() = startTicks + durationTicks
    }

    data class Sidx(
        val referenceId: Long,
        val timescale: Long,
        val fragments: List<Fragment>,
    ) {
        fun ms(ticks: Long): Long = ticks * 1000 / timescale
        fun startMs(f: Fragment): Long = ms(f.startTicks)
        fun endMs(f: Fragment): Long = ms(f.endTicks)
    }

    /**
     * Reads the sidx box at [boxStart] of [head] (the stream's first bytes, through the end of its index). [boxStart]
     * is where the box sits in the whole stream too, which is what the fragments' byte offsets are counted from.
     */
    fun parseSidx(head: ByteArray, boxStart: Int): Sidx {
        val size = u32(head, boxStart)
        if (type(head, boxStart) != "sidx") throw IOException("No sidx at $boxStart")
        if (boxStart + size > head.size) throw IOException("sidx cut short: needs ${boxStart + size} bytes, has ${head.size}")
        val version = head[boxStart + 8].toInt()
        var p = boxStart + 12
        val referenceId = u32(head, p); p += 4
        val timescale = u32(head, p); p += 4
        if (timescale <= 0) throw IOException("sidx without a timescale")
        val ept: Long
        val firstOffset: Long
        if (version == 0) {
            ept = u32(head, p); firstOffset = u32(head, p + 4); p += 8
        } else {
            ept = u64(head, p); firstOffset = u64(head, p + 8); p += 16
        }
        p += 2 // reserved
        val count = u16(head, p); p += 2
        var offset = boxStart + size + firstOffset
        var t = ept
        val list = ArrayList<Fragment>(count)
        for (i in 0 until count) {
            val word = u32(head, p)
            // A reference to another index (type 1) would mean a nested sidx; YouTube's never have one.
            if (word and 0x80000000L != 0L) throw IOException("Nested sidx is not supported")
            val refSize = word and 0x7FFFFFFFL
            val dur = u32(head, p + 4)
            val sap = u32(head, p + 8)
            list += Fragment(i, offset, refSize, t, dur, sap)
            offset += refSize
            t += dur
            p += 12
        }
        return Sidx(referenceId, timescale, list)
    }

    /** What the init segment (ftyp + moov) says that the cut needs: timescales, default sample flags, edit shift. */
    data class Init(
        /** The track's own timescale (mdhd): tfdt and sample durations are in it. */
        val mediaTimescale: Long,
        /** trex's default sample duration and flags, used where a fragment names none. */
        val defaultDuration: Long,
        val defaultFlags: Long,
        /** A single edit's media time (elst): what a player subtracts from every sample's time (B-frame delay). */
        val editShift: Long,
    )

    fun parseInit(init: ByteArray): Init {
        var mediaTs = 0L
        var defDur = 0L
        var defFlags = 0L
        var shift = 0L
        val moov = boxes(init, 0, init.size).firstOrNull { it.type == "moov" } ?: throw IOException("No moov")
        for (b in boxes(init, moov.body, moov.end)) {
            when (b.type) {
                "mvex" -> boxes(init, b.body, b.end).firstOrNull { it.type == "trex" }?.let { trex ->
                    // version/flags, track_ID, default_sample_description_index, duration, size, flags
                    defDur = u32(init, trex.body + 12)
                    defFlags = u32(init, trex.body + 20)
                }
                "trak" -> for (t in boxes(init, b.body, b.end)) {
                    if (t.type == "edts") boxes(init, t.body, t.end).firstOrNull { it.type == "elst" }?.let { elst ->
                        val v = init[elst.body].toInt()
                        val count = u32(init, elst.body + 4)
                        if (count == 1L) {
                            shift = if (v == 1) u64(init, elst.body + 16) else u32(init, elst.body + 12).toInt().toLong()
                            if (shift < 0) shift = 0 // -1 is an empty edit, not a shift
                        }
                    }
                    if (t.type == "mdia") boxes(init, t.body, t.end).firstOrNull { it.type == "mdhd" }?.let { mdhd ->
                        val v = init[mdhd.body].toInt()
                        mediaTs = u32(init, mdhd.body + if (v == 1) 20 else 12)
                    }
                }
            }
        }
        if (mediaTs <= 0) throw IOException("No track timescale in moov")
        return Init(mediaTs, defDur, defFlags, shift)
    }

    /** A box inside a byte array: its start, where its body starts (after size and type), and its end. */
    data class Box(val type: String, val start: Int, val body: Int, val end: Int)

    /** The boxes in [from]..[to] of [b], one level deep. Stops at anything malformed rather than reading past it. */
    fun boxes(b: ByteArray, from: Int, to: Int): List<Box> {
        val out = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            var size = u32(b, p)
            var body = p + 8
            if (size == 1L) {
                if (p + 16 > to) break
                size = u64(b, p + 8); body = p + 16
            } else if (size == 0L) size = (to - p).toLong()
            if (size < body - p || p + size > to) break
            out += Box(type(b, p), p, body, (p + size).toInt())
            p += size.toInt()
        }
        return out
    }

    /** The first moof's tfdt (decode time of its first sample, in the media timescale). */
    fun decodeTime(moof: ByteArray): Long {
        val tfdt = tfdtBox(moof) ?: throw IOException("moof without a tfdt")
        return if (moof[tfdt.body].toInt() == 1) u64(moof, tfdt.body + 4) else u32(moof, tfdt.body + 4)
    }

    private fun tfdtBox(moof: ByteArray): Box? {
        val top = boxes(moof, 0, moof.size).firstOrNull { it.type == "moof" } ?: return null
        val traf = boxes(moof, top.body, top.end).firstOrNull { it.type == "traf" } ?: return null
        return boxes(moof, traf.body, traf.end).firstOrNull { it.type == "tfdt" }
    }

    /**
     * Moves a moof's time back by [shift] (the first kept fragment's decode time), in place, so the cut file's time
     * starts at 0. Without this a player would wait from 0 to the fragment's real time (a minute in) before showing
     * the first frame. Both tfdt versions are kept at their size; [moved] is how far the moof moved in the file, for
     * a tfhd that names an absolute base offset (YouTube's don't; a moved one would point at the wrong bytes).
     */
    fun rewriteMoof(moof: ByteArray, shift: Long, moved: Long = 0) {
        val top = boxes(moof, 0, moof.size).firstOrNull { it.type == "moof" } ?: throw IOException("Not a moof")
        for (traf in boxes(moof, top.body, top.end).filter { it.type == "traf" }) {
            for (b in boxes(moof, traf.body, traf.end)) {
                when (b.type) {
                    "tfdt" -> {
                        if (moof[b.body].toInt() == 1) {
                            val t = u64(moof, b.body + 4) - shift
                            if (t < 0) throw IOException("tfdt before the cut's start")
                            put64(moof, b.body + 4, t)
                        } else {
                            val t = u32(moof, b.body + 4) - shift
                            if (t < 0) throw IOException("tfdt before the cut's start")
                            put32(moof, b.body + 4, t)
                        }
                    }
                    "tfhd" -> if (moved != 0L && u24(moof, b.body + 1) and 0x1L != 0L) {
                        val at = b.body + 8
                        put64(moof, at, u64(moof, at) + moved)
                    }
                }
            }
        }
    }

    /**
     * The decode times of a moof's key frames (samples not marked "non-sync"), shifted by [Init.editShift] to the
     * time a player shows them at: what a seek or a loop can start on without decoding anything before it.
     */
    fun keyFrameTicks(moof: ByteArray, init: Init): List<Long> {
        val top = boxes(moof, 0, moof.size).firstOrNull { it.type == "moof" } ?: return emptyList()
        val out = ArrayList<Long>()
        for (traf in boxes(moof, top.body, top.end).filter { it.type == "traf" }) {
            val inner = boxes(moof, traf.body, traf.end)
            var defDur = init.defaultDuration
            var defFlags = init.defaultFlags
            inner.firstOrNull { it.type == "tfhd" }?.let { h ->
                val flags = u24(moof, h.body + 1)
                var p = h.body + 8
                if (flags and 0x1L != 0L) p += 8
                if (flags and 0x2L != 0L) p += 4
                if (flags and 0x8L != 0L) { defDur = u32(moof, p); p += 4 }
                if (flags and 0x10L != 0L) p += 4
                if (flags and 0x20L != 0L) defFlags = u32(moof, p)
            }
            var t = inner.firstOrNull { it.type == "tfdt" }?.let { d ->
                if (moof[d.body].toInt() == 1) u64(moof, d.body + 4) else u32(moof, d.body + 4)
            } ?: 0L
            for (trun in inner.filter { it.type == "trun" }) {
                val version = moof[trun.body].toInt()
                val flags = u24(moof, trun.body + 1)
                val count = u32(moof, trun.body + 4)
                var p = trun.body + 8
                if (flags and 0x1L != 0L) p += 4
                var firstFlags: Long? = null
                if (flags and 0x4L != 0L) { firstFlags = u32(moof, p); p += 4 }
                for (i in 0 until count) {
                    var dur = defDur
                    var sf = if (i == 0L && firstFlags != null) firstFlags else defFlags
                    var cts = 0L
                    if (flags and 0x100L != 0L) { dur = u32(moof, p); p += 4 }
                    if (flags and 0x200L != 0L) p += 4
                    if (flags and 0x400L != 0L) { sf = u32(moof, p); p += 4 }
                    if (flags and 0x800L != 0L) {
                        cts = if (version == 0) u32(moof, p) else u32(moof, p).toInt().toLong()
                        p += 4
                    }
                    if (p > trun.end) break
                    if (sf and 0x10000L == 0L) out += t + cts - init.editShift
                    t += dur
                }
            }
        }
        return out.sorted()
    }

    /**
     * A fresh index for the cut file: the kept fragments, back to back right after it, the first at [earliest]. It
     * gives a player the file's length and lets it jump to any fragment (each starts on a key frame); without it a
     * fragmented file is "unseekable" and has no known duration. The stream's own sidx can't be kept: its offsets and
     * times are the whole video's.
     */
    fun writeSidx(sink: BufferedSink, referenceId: Long, timescale: Long, earliest: Long, fragments: List<Fragment>) {
        sink.writeInt(sidxSize(fragments.size).toInt()).writeUtf8("sidx").writeInt(0x01000000) // version 1, no flags
        sink.writeInt(referenceId.toInt()).writeInt(timescale.toInt())
        sink.writeLong(earliest).writeLong(0L) // first offset: the first moof follows the index at once
        sink.writeShort(0).writeShort(fragments.size)
        for (f in fragments) {
            sink.writeInt(f.size.toInt()).writeInt(f.durationTicks.toInt()).writeInt(f.sapWord.toInt())
        }
    }

    /** The size [writeSidx] writes for [count] fragments: box and full-box header, ids, version-1 times, references. */
    fun sidxSize(count: Int): Long = 8L + 4 + 4 + 4 + 16 + 4 + 12L * count

    /**
     * Copies fragments from [source] to [sink] box by box, rewriting each moof's times by [shift] (see [rewriteMoof]);
     * mdat bodies stream through without being held in memory. [expected] bytes must arrive, no more and no fewer.
     * Returns each moof's key-frame ticks (in the video's own time, before the shift) as it goes.
     */
    fun copyFragments(source: BufferedSource, sink: BufferedSink, expected: Long, init: Init, shift: Long, moved: Long): List<Long> {
        var read = 0L
        val keys = ArrayList<Long>()
        while (read < expected) {
            val header = source.readByteArray(8)
            var size = u32(header, 0)
            val type = type(header, 0)
            var headerBytes = header
            if (size == 1L) {
                val large = source.readByteArray(8)
                size = u64(large, 0)
                headerBytes = header + large
            }
            if (size < headerBytes.size || read + size > expected) throw IOException("Box $type of $size bytes runs past the fetched range")
            if (type == "moof") {
                if (size > 4L shl 20) throw IOException("moof of $size bytes")
                val moof = headerBytes + source.readByteArray(size - headerBytes.size)
                keys += keyFrameTicks(moof, init)
                rewriteMoof(moof, shift, moved)
                sink.write(moof)
            } else {
                sink.write(headerBytes)
                var left = size - headerBytes.size
                while (left > 0) {
                    val n = source.read(sink.buffer, minOf(left, 64L * 1024))
                    if (n < 0) throw IOException("Stream ended inside $type")
                    left -= n
                    sink.emitCompleteSegments()
                }
            }
            read += size
        }
        return keys
    }

    /** The cut file's top-level box types in order, for checks: "ftyp, moov, sidx, moof, mdat, …". */
    fun topLevel(file: ByteArray): List<String> = boxes(file, 0, file.size).map { it.type }

    internal fun u16(b: ByteArray, p: Int): Int = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
    internal fun u24(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0xFF) shl 16) or ((b[p + 1].toLong() and 0xFF) shl 8) or (b[p + 2].toLong() and 0xFF)
    internal fun u32(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0xFF) shl 24) or ((b[p + 1].toLong() and 0xFF) shl 16) or
            ((b[p + 2].toLong() and 0xFF) shl 8) or (b[p + 3].toLong() and 0xFF)
    internal fun u64(b: ByteArray, p: Int): Long = (u32(b, p) shl 32) or u32(b, p + 4)
    internal fun put32(b: ByteArray, p: Int, v: Long) { for (i in 0..3) b[p + i] = (v ushr (24 - 8 * i)).toByte() }
    internal fun put64(b: ByteArray, p: Int, v: Long) { for (i in 0..7) b[p + i] = (v ushr (56 - 8 * i)).toByte() }
    internal fun type(b: ByteArray, p: Int): String = String(b, p + 4, 4, Charsets.ISO_8859_1)
}

// ============================================================================ FrameJudge.kt

/**
 * Judges a whole video from its preview frames ([Grid]s, one every [Storyboard.intervalMs]): plan-canvas §3.3 and
 * §3.4, with what the by-eye round found (.claude/canvas-study/eye/verdicts.md). Pure functions: the same frames always
 * give the same answer.
 */
object FrameJudge {
    /** A loop's length as first guessed; the refine pass (4.3) moves its ends onto real cuts, 5 to 9 s apart. */
    const val WINDOW_MS = 8_000L
    /** Logos, title cards and the intro everyone replays: no loop starts this early. */
    const val HEAD_MS = 12_000L
    /** Credits and end cards: no loop ends this late. */
    const val TAIL_MS = 15_000L
    /** "Pick another part": runners-up at least this far from the chosen part and from each other. */
    const val APART_MS = 15_000L
    const val RUNNERS_UP = 4

    /** A cell this dark or darker is black (JPEG noise keeps a bar's cells a little above 0). */
    internal const val BLACK = 24
    /** A row or column is a bar when it is black in at least this share of the frames that show anything. */
    internal const val BAR_SHARE = 0.9
    /** A frame "shows anything" when one of its cells is at least this bright. */
    internal const val LIT = 48
    /** Average change per cell between two frames below which nothing happened (JPEG noise is about 1). */
    internal const val STEP_MOVE = 3.0
    /** A video is a still when at least this share of its steps show no change in the middle of the frame. */
    internal const val STILL_SHARE = 0.6
    /** A window whose steps are this still has no score. */
    internal const val WINDOW_STILL_SHARE = 0.75
    /** Movement (average change per cell per step) that scores best; above it the picture gets busier. */
    internal const val IDEAL_MOVE = 18.0
    /** Movement this high or more is frantic: half the score. */
    internal const val FRANTIC_MOVE = 60.0
    /** Brightness (0..255) below which a window is a black screen, and from which it counts fully. */
    internal const val DARK = 16.0
    internal const val BRIGHT = 64.0
    /** The share of a 16:9 picture's width a full-height upright crop keeps (9:16 inside 16:9, rounded up). */
    internal const val CROP_SHARE = 0.32
    /** The subject's side must hold this much more detail and movement than the centre to move the crop off it. */
    internal const val CROP_LEAD = 1.15

    /** A scored stretch of the video. */
    data class Window(val startMs: Long, val endMs: Long, val score: Double)

    /** What the frames say: a still video, or the chosen loop with its framing and runners-up. */
    sealed interface Verdict {
        data object Still : Verdict
        data class Loop(val startMs: Long, val endMs: Long, val cropX: Float, val bars: Bars, val otherParts: List<Long>) : Verdict
    }

    /**
     * Everything at once: bars, the still check, window scores, the chosen window ([peakMs] of the video's "most
     * replayed" curve first, then the song's [chorusMs], then the middle third) and where the crop sits.
     */
    fun judge(frames: List<Grid>, intervalMs: Long, lengthMs: Long, peakMs: Long?, chorusMs: Long?): Verdict {
        val length = maxOf(lengthMs, frames.size * intervalMs)
        val bars = bars(frames)
        if (isStill(frames, bars)) return Verdict.Still
        val windows = windows(frames, intervalMs, length, bars)
        val chosen = choose(windows, length, peakMs, chorusMs) ?: return Verdict.Still
        val first = (chosen.startMs / intervalMs).toInt()
        val last = ((chosen.endMs + intervalMs - 1) / intervalMs).toInt().coerceAtMost(frames.size - 1)
        val crop = cropX(frames.subList(first, last + 1), bars)
        return Verdict.Loop(chosen.startMs, chosen.endMs, crop, bars, runnersUp(windows, chosen))
    }

    /** The middle of a video with no preview frames (plan §3.4's fallback): centred, no bars, no runners-up. */
    fun noFrames(lengthMs: Long): Verdict.Loop {
        val window = minOf(WINDOW_MS, lengthMs)
        val start = ((lengthMs - window) / 2).coerceAtLeast(0)
        return Verdict.Loop(start, start + window, 0.5f, Bars.NONE, emptyList())
    }

    // ---------------------------------------------------------------- Bars

    /** The inside of the picture, in grid cells: x in [x0, x1), y in [y0, y1). */
    internal class Area(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val w get() = x1 - x0
        val h get() = y1 - y0
    }

    internal fun area(bars: Bars) = Area(
        (bars.left * Grid.W).roundToInt(), (bars.top * Grid.H).roundToInt(),
        Grid.W - (bars.right * Grid.W).roundToInt(), Grid.H - (bars.bottom * Grid.H).roundToInt(),
    )

    /**
     * Black bars baked into the picture, on all four sides (11 in 100 sampled videos are 4:3 inside 16:9, so side bars
     * are as common as a film's top and bottom ones): the rows and columns from each edge that are black in nearly
     * every frame that shows anything. Fades to black don't count either way. A side that would leave less than half
     * the picture is a dark video, not bars.
     */
    fun bars(frames: List<Grid>): Bars {
        val lit = frames.filter { f -> f.v.any { it >= LIT } }
        if (lit.size < 3) return Bars.NONE
        fun blackCol(f: Grid, x: Int) = (0 until Grid.H).count { f[x, it] <= BLACK } >= Grid.H * 9 / 10
        fun blackRow(f: Grid, y: Int) = (0 until Grid.W).count { f[it, y] <= BLACK } >= Grid.W * 9 / 10
        val need = lit.size * BAR_SHARE
        val col = BooleanArray(Grid.W) { x -> lit.count { blackCol(it, x) } >= need }
        val row = BooleanArray(Grid.H) { y -> lit.count { blackRow(it, y) } >= need }
        var left = 0; while (left < Grid.W && col[left]) left++
        var right = 0; while (right < Grid.W - left && col[Grid.W - 1 - right]) right++
        var top = 0; while (top < Grid.H && row[top]) top++
        var bottom = 0; while (bottom < Grid.H - top && row[Grid.H - 1 - bottom]) bottom++
        if (left + right > Grid.W / 2) { left = 0; right = 0 }
        if (top + bottom > Grid.H / 2) { top = 0; bottom = 0 }
        return Bars(left.toFloat() / Grid.W, top.toFloat() / Grid.H, right.toFloat() / Grid.W, bottom.toFloat() / Grid.H)
    }

    // ---------------------------------------------------------------- Still

    /** The middle of the picture inside the bars: its centre 60% across and down. */
    internal fun middle(a: Area): Area {
        val dx = (a.w * 0.2).roundToInt(); val dy = (a.h * 0.2).roundToInt()
        return Area(a.x0 + dx, a.y0 + dy, (a.x1 - dx).coerceAtLeast(a.x0 + dx + 1), (a.y1 - dy).coerceAtLeast(a.y0 + dy + 1))
    }

    /** The average change per cell inside [a] from frame [p] to frame [q]. */
    internal fun diff(p: Grid, q: Grid, a: Area): Double {
        var sum = 0L
        for (y in a.y0 until a.y1) for (x in a.x0 until a.x1) sum += abs(p[x, y] - q[x, y])
        return sum.toDouble() / (a.w * a.h)
    }

    /** The share of steps that show no change in the middle of the picture. */
    fun stillShare(frames: List<Grid>, bars: Bars): Double {
        if (frames.size < 2) return 1.0
        val m = middle(area(bars))
        return (1 until frames.size).count { diff(frames[it - 1], frames[it], m) < STEP_MOVE }.toDouble() / (frames.size - 1)
    }

    /**
     * A still upload: most steps show no change in the middle of the picture. The middle, not the whole frame: label
     * "BGM" uploads turn an ornament slowly around a still cover, and that passed a whole-frame measure.
     */
    fun isStill(frames: List<Grid>, bars: Bars): Boolean = stillShare(frames, bars) >= STILL_SHARE

    // ---------------------------------------------------------------- Windows

    /**
     * Every window of about [WINDOW_MS], one per frame, with a score from its movement inside the bars (some, not
     * frantic), its brightness (not a black screen) and its distance from the video's first [HEAD_MS] and last
     * [TAIL_MS]. A still window gets no score (it is left out).
     */
    fun windows(frames: List<Grid>, intervalMs: Long, lengthMs: Long, bars: Bars): List<Window> {
        if (frames.size < 2 || intervalMs <= 0) return emptyList()
        val a = area(bars)
        val m = middle(a)
        val steps = (WINDOW_MS.toDouble() / intervalMs).roundToInt().coerceIn(1, frames.size - 1)
        val move = DoubleArray(frames.size - 1) { diff(frames[it], frames[it + 1], a) }
        val moveMiddle = DoubleArray(frames.size - 1) { diff(frames[it], frames[it + 1], m) }
        val light = DoubleArray(frames.size) { i -> mean(frames[i], a) }
        // A short video can't keep clear of both ends: then the ends only cost.
        val roomy = lengthMs >= HEAD_MS + TAIL_MS + 3 * WINDOW_MS
        val out = ArrayList<Window>()
        for (i in 0..frames.size - 1 - steps) {
            val start = i * intervalMs
            val end = minOf(start + WINDOW_MS, lengthMs)
            val nearEnds = start < HEAD_MS || end > lengthMs - TAIL_MS
            if (nearEnds && roomy) continue
            val still = (i until i + steps).count { moveMiddle[it] < STEP_MOVE }
            if (still >= steps * WINDOW_STILL_SHARE) continue
            val motion = (i until i + steps).sumOf { move[it] } / steps
            val bright = (i..i + steps).sumOf { light[it] } / (steps + 1)
            val dark = (i..i + steps).count { light[it] < DARK }.toDouble() / (steps + 1)
            val moveScore = if (motion <= IDEAL_MOVE) motion / IDEAL_MOVE
            else 1.0 - 0.5 * ((motion - IDEAL_MOVE) / (FRANTIC_MOVE - IDEAL_MOVE)).coerceAtMost(1.0)
            val brightScore = ((bright - DARK) / (BRIGHT - DARK)).coerceIn(0.0, 1.0)
            val score = moveScore * brightScore * (1.0 - dark) * (if (nearEnds) 0.5 else 1.0)
            out += Window(start, end, score)
        }
        return out
    }

    private fun mean(g: Grid, a: Area): Double {
        var sum = 0L
        for (y in a.y0 until a.y1) for (x in a.x0 until a.x1) sum += g[x, y]
        return sum.toDouble() / (a.w * a.h)
    }

    // ---------------------------------------------------------------- Which window

    /** Within this of the "most replayed" peak (before / after it), a window counts as near. */
    private const val PEAK_BEFORE_MS = 4_000L
    private const val PEAK_AFTER_MS = 8_000L
    /** Within this of the chorus, either way. */
    private const val CHORUS_NEAR_MS = 10_000L
    /** A window near the peak or the chorus must score at least this share of the video's best to be taken. */
    private const val GOOD_ENOUGH = 0.3

    /** Best first; equal scores: the earlier one (so the answer never depends on anything but the frames). */
    private val best = compareByDescending<Window> { it.score }.thenBy { it.startMs }

    /**
     * The loop's window: the best-scoring one near the video's most-replayed [peakMs] (a peak in the first [HEAD_MS]
     * is the intro everyone replays: ignored), else the best near the song's [chorusMs], else the best in the middle
     * third, else the best anywhere. Null when no window scores.
     */
    fun choose(windows: List<Window>, lengthMs: Long, peakMs: Long?, chorusMs: Long?): Window? {
        if (windows.isEmpty()) return null
        val top = windows.minWith(best).score
        fun pick(near: (Window) -> Boolean) = windows.filter { near(it) && it.score > 0 && it.score >= top * GOOD_ENOUGH }.minWithOrNull(best)
        peakMs?.takeIf { it >= HEAD_MS }?.let { p -> pick { it.startMs in (p - PEAK_BEFORE_MS)..(p + PEAK_AFTER_MS) }?.let { return it } }
        chorusMs?.let { c -> pick { abs(it.startMs - c) <= CHORUS_NEAR_MS }?.let { return it } }
        return pick { it.startMs >= lengthMs / 3 && it.startMs <= lengthMs * 2 / 3 } ?: windows.minWith(best)
    }

    /** Up to [RUNNERS_UP] other good parts' starts, best first, each [APART_MS] from the chosen one and each other. */
    fun runnersUp(windows: List<Window>, chosen: Window): List<Long> {
        val taken = mutableListOf(chosen.startMs)
        val out = ArrayList<Long>()
        for (w in windows.filter { it.score > 0 }.sortedWith(best)) {
            if (out.size >= RUNNERS_UP) break
            if (taken.any { abs(it - w.startMs) < APART_MS }) continue
            taken += w.startMs; out += w.startMs
        }
        return out
    }

    // ---------------------------------------------------------------- Crop

    /**
     * Where an upright crop sits across the picture inside the bars, from the loop's own frames: the band about a
     * third of the width wide (what a full-height upright crop of a 16:9 picture keeps) holding the most detail and
     * movement. As a share of the room the crop can move in: 0 at the left edge, 0.5 centred, 1 at the right edge.
     * 0.5 when no side clearly leads (the refine pass sets the real crop on real frames).
     */
    fun cropX(frames: List<Grid>, bars: Bars): Float {
        if (frames.isEmpty()) return 0.5f
        val a = area(bars)
        if (a.w < 4) return 0.5f
        val weight = DoubleArray(a.w)
        for ((i, f) in frames.withIndex()) {
            for (y in a.y0 until a.y1) for (x in a.x0 until a.x1) {
                val k = x - a.x0
                if (x + 1 < a.x1) {
                    val d = abs(f[x + 1, y] - f[x, y]).toDouble()
                    weight[k] += d / 2; weight[k + 1] += d / 2
                }
                if (i > 0) weight[k] += abs(f[x, y] - frames[i - 1][x, y]).toDouble()
            }
        }
        val band = (a.w * CROP_SHARE).roundToInt().coerceIn(1, a.w)
        val room = a.w - band
        if (room <= 0) return 0.5f
        fun sum(s: Int) = (s until s + band).sumOf { weight[it] }
        val centre = room / 2
        val centreSum = sum(centre)
        // Ties go to the band nearer the centre.
        val bestStart = (0..room).minWith(compareByDescending<Int> { sum(it) }.thenBy { abs(it * 2 - room) })
        if (sum(bestStart) <= centreSum * CROP_LEAD) return 0.5f
        return bestStart.toFloat() / room
    }
}

// ============================================================================ SpotifyCanvasSource.kt

/**
 * "Spotify's canvas first" (1.8.7.6, plan-spotify-canvas.md §3): Spotify's own canvas for a song, asked before Prism's
 * animated covers while the switch is on and Prism is signed in to Spotify with the web-player session ([enabled]).
 *
 * - With [enabled] false nothing is asked and nothing remembered is given: Prism Canvas shows as it always did.
 * - Answers are remembered per song id: a loop for [LOOP_MS] (a day: its link is asked for again after that), "none"
 *   and "no sure match" for [NONE_MS] (a week). Kept in a small file beside the animated covers' own index.
 * - A 429 quiets every canvas ask until its Retry-After has passed ([quietUntil]: the reader's own, which the library
 *   reads keep too). Any other failure (refused, no network, signed out, codes changed) gives nothing, is not remembered,
 *   and pauses the asks for [ERROR_PAUSE_MS] so a broken Spotify isn't asked about every song.
 * - The player waits at most [waitMs] for an answer, then Prism Canvas carries on; a lookup still running finishes in
 *   the background and its answer is remembered for the next time.
 *
 * Nothing about the account, the token or the session is kept or logged here: song ids, loop addresses on Spotify's
 * file host and times only; a failure is logged by its kind ("RateLimited"), never its message.
 */
class SpotifyCanvasSource(
    private val scope: CoroutineScope,
    /** Spotify may be asked now ([spotifyCanvasOn]): the switch on and signed in with the session; Performance mode pauses it. */
    val enabled: () -> Boolean,
    /** What asks Spotify; called only once something is to be asked (it builds the Spotify connection). */
    private val finder: () -> SpotifyCanvas,
    /** Until when Spotify asked for quiet (a 429's Retry-After). */
    private val quietUntil: () -> Long = { 0L },
    private val file: File? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val waitMs: Long = WAIT_MS,
    private val log: (String) -> Unit = {},
) {
    @Serializable
    private data class Kept(val url: String? = null, val at: Long = 0, val sure: Boolean = true)

    private val kept = object : LinkedHashMap<String, Kept>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>) = size > MAX_ENTRIES
    }
    private val inFlight = HashMap<String, Deferred<CanvasArtwork?>>()
    @Volatile private var pausedUntil = 0L
    private var writeJob: Job? = null

    init {
        file?.let { f ->
            scope.launch {
                val stored = runCatching { json.decodeFromString(serializer, f.readText()) }.getOrNull() ?: return@launch
                val t = now()
                synchronized(kept) { stored.forEach { (id, k) -> if (id !in kept && fresh(k, t)) kept[id] = k } }
            }
        }
    }

    private fun fresh(k: Kept, t: Long) = t - k.at in 0 until (if (k.url != null) LOOP_MS else NONE_MS)

    private fun Kept.art(): CanvasArtwork? = url?.let { CanvasArtwork(it, spotify = true) }

    /** The song's loop as remembered (no asking), while [enabled]. */
    fun known(song: Song): CanvasArtwork? {
        if (!enabled()) return null
        val t = now()
        return synchronized(kept) { kept[song.id]?.takeIf { fresh(it, t) }?.art() }
    }

    /**
     * The song's Spotify loop, or null (Spotify has none, the match isn't sure, Spotify is slow, quiet or failing, or
     * [enabled] is false: then nothing is asked at all). Waits [wait] at most; a second call for the same song shares
     * the ask still running ([CanvasRepository.spotifyLate] waits longer for it).
     */
    suspend fun lookup(song: Song, wait: Long = waitMs): CanvasArtwork? {
        if (!enabled() || !ClipGate.isSong(song) || song.title.isBlank()) return null
        val t = now()
        synchronized(kept) { kept[song.id]?.takeIf { fresh(it, t) } }?.let { return it.art() }
        if (t < quietUntil() || t < pausedUntil) return null
        val job = synchronized(inFlight) {
            inFlight[song.id] ?: scope.async { try { ask(song) } finally { synchronized(inFlight) { inFlight.remove(song.id) } } }
                .also { inFlight[song.id] = it }
        }
        return withTimeoutOrNull(wait) { job.await() }
    }

    private suspend fun ask(song: Song): CanvasArtwork? {
        val started = now()
        val answer = try {
            finder().find(song)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyError.RateLimited) {
            // The reader keeps the quiet ([quietUntil]); nothing is remembered.
            log("canvas: rate limited")
            return null
        } catch (e: Exception) {
            pausedUntil = now() + ERROR_PAUSE_MS
            log("canvas: ${e.javaClass.simpleName}")
            return null
        }
        val k = when (answer) {
            is SpotifyCanvasAnswer.Loop -> Kept(answer.url, now())
            SpotifyCanvasAnswer.None -> Kept(null, now())
            SpotifyCanvasAnswer.NoSureMatch -> Kept(null, now(), sure = false)
        }
        synchronized(kept) { kept[song.id] = k }
        // How long Spotify took, and what it said (no link, no title: the song id is all).
        log("canvas: ${song.id} " + when (answer) { is SpotifyCanvasAnswer.Loop -> "loop"; SpotifyCanvasAnswer.None -> "none"; SpotifyCanvasAnswer.NoSureMatch -> "no sure match" } + " in ${now() - started} ms")
        scheduleWrite()
        return k.art()
    }

    /** Everything remembered goes (Disconnect). */
    fun forget() {
        synchronized(kept) { kept.clear() }
        writeJob?.cancel()
        file?.let { f -> scope.launch { runCatching { f.delete() } } }
    }

    private fun scheduleWrite() {
        val f = file ?: return
        writeJob?.cancel()
        writeJob = scope.launch {
            delay(1500)
            val snapshot = synchronized(kept) { HashMap(kept) }
            runCatching {
                val tmp = File(f.path + ".tmp")
                tmp.writeText(json.encodeToString(serializer, snapshot))
                tmp.renameTo(f)
            }
        }
    }

    /** For tests: how many songs have an answer remembered. */
    internal val rememberedCount: Int get() = synchronized(kept) { kept.size }

    companion object {
        /** About 4 s for the whole lookup (search and canvas: about 1.1 s on the A16), then Prism Canvas. */
        const val WAIT_MS = 4_000L
        /** How long the player still waits for a late answer, after Prism Canvas carried on ([CanvasRepository.spotifyLate]). */
        const val LATE_MS = 30_000L
        const val LOOP_MS = 86_400_000L
        const val NONE_MS = 7 * 86_400_000L
        const val ERROR_PAUSE_MS = 60_000L
        private const val MAX_ENTRIES = 3000
        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = MapSerializer(String.serializer(), Kept.serializer())
    }
}
