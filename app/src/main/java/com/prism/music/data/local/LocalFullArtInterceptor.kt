package com.prism.music.data.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.size.Dimension
import com.prism.music.AppContainer
import com.prism.music.data.local.LocalLossless.Companion.norm
import com.prism.music.data.lyrics.Lyrics
import com.prism.music.data.model.AlbumRef
import com.prism.music.data.model.Song
import java.io.File
import java.io.RandomAccessFile
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * #520: a local album's cover on a large view (the player, the album page) comes from the album's own picture
 * ([LocalMusic.fullArt]), decoded at the view's size like any other picture; lists keep Android's small album art.
 */
class LocalFullArtInterceptor(private val local: () -> LocalMusic?) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        val album = LocalMusic.fullArtAlbum(
            url, (chain.size.width as? Dimension.Pixels)?.px, (chain.size.height as? Dimension.Pixels)?.px,
        ) ?: return chain.proceed()
        val file = local()?.fullArt(album) ?: return chain.proceed()
        val full = chain.withRequest(chain.request.newBuilder().data(file).build()).proceed()
        return if (full is ErrorResult) chain.proceed() else full
    }
}

// ============================================================================ LocalLossless.kt

/**
 * The lossless add-on: lossless files on the phone (FLAC, WAV, AIFF, ALAC) that match
 * songs in Prism are played instead of YouTube's compressed stream.
 * YouTube Music itself has no lossless audio, so this is where real lossless comes from.
 * Since 1.8.1 (#314) it also lists your own MP3/AAC/Ogg files when "Use your own song files" is on ([OwnFiles]).
 */
class LocalLossless(private val context: Context) {
    data class Track(
        val uri: Uri,
        val title: String,
        val artist: String,
        val durationMs: Long,
        val mime: String,
        val size: Long,
        /** The file's name ("Song.opus"); only read for your own lossy files ([OwnFiles]). */
        val name: String = "",
        /** When the file last changed (seconds, the media store's); only for your own lossy files. */
        val modified: Long = 0,
        /** The bitrate the media store read from the file (Android 11+), in kbps; 0 = not known. */
        val tagKbps: Int = 0,
        /** Hz, from the media store (Android 14+); 0 = not known. */
        val sampleRate: Int = 0,
    ) {
        /** One of your own MP3/AAC/Ogg files (1.8.1, #314), not a lossless one. */
        val lossy: Boolean get() = OwnFiles.isLossyMime(mime)
        val format: String get() = when {
            mime.contains("flac") -> "FLAC"
            mime.contains("wav") -> "WAV"
            mime.contains("aif") -> "AIFF"
            mime.contains("alac") -> "ALAC"
            else -> OwnFiles.formatOf(mime, name) ?: "Lossless"
        }
        val kbps: Int get() = if (durationMs > 0) (size * 8 / durationMs).toInt() else 0
        /** The audio's own bitrate when the media store knows it (a cover picture in the tags would add to [kbps]). */
        val bitrateKbps: Int get() = tagKbps.takeIf { it > 0 } ?: kbps
        /** Lossless sync's key for the file: its uri (as in 1.8.0), or for your own files its uri and when it changed. */
        val key: String get() = if (lossy) OwnFiles.key(uri.toString(), modified) else uri.toString()
    }

    private val mimes = listOf("audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/wave", "audio/aiff", "audio/x-aiff")
    /** MP4 audio: ALAC or AAC inside, which only the file itself says ([isAlac]). */
    private val mp4Mimes = OwnFiles.MP4_MIMES
    private val alacChecks by lazy { context.getSharedPreferences("lossless_alac", Context.MODE_PRIVATE) }

    /**
     * Whether an .m4a holds ALAC (Apple Lossless, #135) rather than AAC: read once per file (by id and size) with
     * Android's own MediaExtractor, and remembered. Unreadable counts as no.
     */
    private fun isAlac(uri: Uri, key: String): Boolean {
        if (alacChecks.contains(key)) return alacChecks.getBoolean(key, false)
        val alac = runCatching {
            val x = android.media.MediaExtractor()
            try {
                x.setDataSource(context, uri, null)
                (0 until x.trackCount).any { i -> x.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME)?.contains("alac", true) == true }
            } finally { x.release() }
        }.getOrDefault(false)
        alacChecks.edit().putBoolean(key, alac).apply()
        return alac
    }

    @Volatile private var byTitle: Map<String, List<Track>> = emptyMap()
    /** Every lossless file found in the last scan. */
    @Volatile var tracks: List<Track> = emptyList()
        private set
    /** Files lossless sync has tied to a song, by video id: these always match, whatever their tags say. */
    @Volatile var linked: Map<String, Uri> = emptyMap()
    /** Songs Prism has matched to a file, by video id (for stats). */
    val matched = ConcurrentHashMap<String, Track>()
    /** Files this phone couldn't decode (ALAC without a decoder, #135): the song's stream plays instead, this run. */
    val unplayable: MutableSet<Uri> = ConcurrentHashMap.newKeySet()
    /**
     * Songs whose file was set aside so ([setAside]), by video id -> the file's format ("ALAC"): Stats for nerds says on
     * the song that its stream plays because this phone can't decode the file (1.8.4.1; Reddit took the quiet stream for
     * ALAC not being supported at all). This run only, as [unplayable].
     */
    val streamInstead = ConcurrentHashMap<String, String>()
    /** How many lossless files were found in the last scan (-1 = not scanned). */
    val found = MutableStateFlow(-1)
    /** How many of your own lossy files (good enough to play instead of the stream) the last scan found; -1 = not looked for. */
    val ownFound = MutableStateFlow(-1)

    fun hasPermission(): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Lists the files on the phone: lossless ones when [lossless] (as in 1.8.0), and with [lossy] (#314, "Use your own
     * song files") your own MP3/AAC/Ogg files too, those clearly worse than the stream left out ([PlaySourceRule]). Each
     * kind is asked for by MIME type in the query itself.
     */
    suspend fun scan(lossless: Boolean = true, lossy: Boolean = false) = withContext(Dispatchers.IO) {
        if (!hasPermission()) { found.value = -1; ownFound.value = -1; return@withContext }
        val tracks = mutableListOf<Track>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.SIZE,
        )
        if (lossless) {
            val selection = "${MediaStore.Audio.Media.MIME_TYPE} IN (${mimes.joinToString { "?" }})"
            runCatching {
                context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, selection, mimes.toTypedArray(), null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        tracks += Track(
                            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                            c.getString(1) ?: continue, c.getString(2) ?: "", c.getLong(3), c.getString(4) ?: "", c.getLong(5),
                        )
                    }
                }
            }
        }
        // Your own files' extra columns: the file's name (.opus), when it changed (the lookup cache's key), and what the
        // media store read of its bitrate and sample rate, where this Android has them.
        val ownProjection = projection + listOfNotNull(
            MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATE_MODIFIED,
            if (Build.VERSION.SDK_INT >= 30) "bitrate" else null,
            // The media store only has the column from Android 14: asked for below that, the whole query fails.
            if (Build.VERSION.SDK_INT >= 34) "samplerate" else null,
        )
        fun own(c: android.database.Cursor, uri: Uri, mime: String): Track? {
            val bitrate = if (Build.VERSION.SDK_INT >= 30) c.getColumnIndex("bitrate").takeIf { it >= 0 }?.let { c.getLong(it) } ?: 0L else 0L
            val rate = if (Build.VERSION.SDK_INT >= 34) c.getColumnIndex("samplerate").takeIf { it >= 0 }?.let { c.getInt(it) } ?: 0 else 0
            return Track(
                uri, c.getString(1) ?: return null, c.getString(2) ?: "", c.getLong(3), mime, c.getLong(5),
                name = c.getString(6) ?: "", modified = c.getLong(7), tagKbps = (bitrate / 1000).toInt(), sampleRate = rate,
            ).takeIf { PlaySourceRule.beatsStream(it) }
        }
        if (lossy) runCatching {
            val selection = "${MediaStore.Audio.Media.MIME_TYPE} IN (${OwnFiles.LOSSY_MIMES.joinToString { "?" }})"
            context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ownProjection, selection, OwnFiles.LOSSY_MIMES.toTypedArray(), null)?.use { c ->
                while (c.moveToNext()) {
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                    own(c, uri, c.getString(4) ?: continue)?.let { tracks += it }
                }
            }
        }.onFailure { android.util.Log.w("PrismLossless", "the MP3/AAC/Ogg pass failed", it) }
        // ALAC (#135): .m4a files whose track is Apple Lossless, looked at once each (a few hundred a scan at most; the
        // rest on the next scans). The others are AAC: your own files when [lossy].
        runCatching {
            var reads = 0
            val mp4 = "${MediaStore.Audio.Media.MIME_TYPE} IN (${mp4Mimes.joinToString { "?" }})"
            context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, if (lossy) ownProjection else projection, mp4, mp4Mimes.toTypedArray(), null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    val key = "$id:${c.getLong(5)}"
                    if (!alacChecks.contains(key) && reads++ >= MAX_ALAC_READS) continue
                    if (isAlac(uri, key)) {
                        if (lossless) tracks += Track(uri, c.getString(1) ?: continue, c.getString(2) ?: "", c.getLong(3), "audio/alac", c.getLong(5))
                    } else if (lossy) {
                        own(c, uri, c.getString(4) ?: continue)?.let { tracks += it }
                    }
                }
            }
        }.onFailure { android.util.Log.w("PrismLossless", "the .m4a pass failed", it) }
        use(tracks)
        found.value = tracks.count { !it.lossy }
        ownFound.value = if (lossy) tracks.count { it.lossy } else -1
    }

    /** The files a scan found, lossless ones first. */
    internal fun use(found: List<Track>) {
        val ordered = found.sortedBy { if (it.lossy) 1 else 0 }
        // Your own files by their cleaned title ("03 - Artist - Title" is filed under "title").
        byTitle = ordered.groupBy { norm(if (it.lossy) OwnFiles.clean(it.title, it.artist).title else it.title) }
        tracks = ordered
        matched.clear()
    }

    /**
     * The file a song plays from, if there is one ([PlaySourceRule]: lossless, then your own lossy file, then the stream):
     * the one lossless sync tied to it, else a lossless file with the same title, artist and about the same length (as
     * in 1.8.0), else one of your own files that is strictly the same song ([OwnFiles.sameSong]). [lossless] / [lossy]:
     * which kinds the settings allow right now (turned off, a kind is passed over at once, before the next scan).
     */
    fun match(song: Song, lossless: Boolean = true, lossy: Boolean = true, note: Boolean = true): Track? {
        if (byTitle.isEmpty() || song.isVideo) return null
        fun allowed(t: Track) = t.uri !in unplayable && (if (t.lossy) lossy && PlaySourceRule.beatsStream(t) else lossless)
        val tied = linked[song.id]?.let { uri -> tracks.firstOrNull { it.uri == uri && allowed(it) } }
        // A tied lossy file still gives way to a lossless one of the same song.
        if (tied != null && !tied.lossy) { if (note) matched[song.id] = tied; return tied }
        val candidates = byTitle[norm(song.title)]?.filter(::allowed).orEmpty()
        val artist = norm(song.primaryArtist)
        val hit = candidates.firstOrNull { t ->
            if (t.lossy) return@firstOrNull false
            val a = norm(t.artist)
            val artistOk = artist.isBlank() || a.isBlank() || a.contains(artist) || artist.contains(a)
            val lengthOk = song.durationSec <= 0 || t.durationMs <= 0 || kotlin.math.abs(t.durationMs / 1000 - song.durationSec) <= 4
            artistOk && lengthOk
        } ?: tied ?: candidates.firstOrNull { it.lossy && OwnFiles.sameSong(it.title, it.artist, it.durationMs, song) }
        hit ?: return null
        // [note]: a play, kept for the stats; a song row only asking (#385) isn't one.
        if (note) matched[song.id] = hit
        return hit
    }

    /**
     * The file [songId] played from won't decode on this phone (ALAC without a decoder, #135): it's set aside for this run,
     * so the song's stream plays, and the song is noted in [streamInstead]. False when there's nothing to set aside (no
     * file matched, or it already was): the error is then the song's own.
     */
    fun setAside(songId: String): Boolean {
        val track = matched[songId] ?: return false
        if (!unplayable.add(track.uri)) return false
        streamInstead[songId] = track.format
        // The stream plays now: the file's size no longer stands for what's playing (Stats for nerds' bitrate).
        matched.remove(songId)
        return true
    }

    companion object {
        /** .m4a files opened per scan to see whether they're ALAC. */
        private const val MAX_ALAC_READS = 400
        val permission: String = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

        /** "Mr. Brightside (Remastered 2020) [feat. X]" -> "mr brightside" */
        fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(BRACKETS, "")
            .replace(VERSION_TAIL, "")
            .replace(FEATURING, "")
            .replace(NOT_WORD, "")
            .replace(SPACES, " ")
            .trim()

        // Compiled once: song rows ask the matcher too (#385), not only playback.
        private val BRACKETS = Regex("\\(.*?\\)|\\[.*?]")
        private val VERSION_TAIL = Regex("\\s-\\s.*(remaster|version|edit|mix|live).*")
        private val FEATURING = Regex("\\b(feat|ft|featuring)\\b.*")
        private val NOT_WORD = Regex("[^\\p{L}\\p{N} ]")
        private val SPACES = Regex("\\s+")
    }
}

// ============================================================================ LyricsTags.kt

/**
 * Lyrics written into music files' own tags (#16), so other players and devices show them too: FLAC files get a
 * LYRICS Vorbis comment, MP3s an ID3v2 USLT frame, both holding LRC text ("[01:02.34]A line") when the lyrics are
 * synced, or plain text when they aren't. Any lyrics already in the tag are replaced; everything else is kept as it
 * was. The file is written to [output]; the caller swaps it in once it's whole.
 */
object LyricsTags {
    enum class Kind { FLAC, MP3, M4A }

    fun kindOf(mime: String, name: String = ""): Kind? = when {
        mime.contains("flac", true) || name.endsWith(".flac", true) -> Kind.FLAC
        mime.contains("mpeg", true) || mime.contains("mp3", true) || name.endsWith(".mp3", true) -> Kind.MP3
        // AAC and ALAC in MP4 (1.7.8, Reddit): a ©lyr atom, as iTunes and most players read it.
        mime.contains("mp4", true) || mime.contains("m4a", true) || mime.contains("aac", true) || mime.contains("alac", true) ||
            name.endsWith(".m4a", true) -> Kind.M4A
        else -> null
    }

    /**
     * Whether [output] still holds exactly [input]'s audio: for FLAC and MP3 their endings match (the tag is at the
     * start); for M4A the audio box (mdat) is byte for byte the same, wherever it sits.
     */
    fun audioIntact(input: File, output: File, kind: Kind): Boolean = when (kind) {
        Kind.M4A -> runCatching { mdatDigest(input)?.let { it.contentEquals(mdatDigest(output)) } ?: false }.getOrDefault(false)
        else -> sameEnding(input, output)
    }

    private fun sameEnding(a: File, b: File): Boolean {
        val n = minOf(1L shl 20, a.length(), b.length()).toInt()
        if (n <= 0) return false
        fun tail(f: File) = RandomAccessFile(f, "r").use { r -> ByteArray(n).also { r.seek(f.length() - n); r.readFully(it) } }
        return tail(a).contentEquals(tail(b))
    }

    /**
     * The lyrics as LRC (one "[mm:ss.xx]line" per line, an empty one for each instrumental break), or plain text.
     * [words] (1.7.9.2, Reddit): a word-timed line keeps each word's start, as enhanced LRC ("[00:12.00]<00:12.00>Word
     * <00:12.48>by"), which karaoke-capable players (Poweramp and others) light word by word. [translations] (one per
     * line, null where a line has none): each goes under its line, with the same time, as two-language LRC does.
     */
    fun text(l: Lyrics, words: Boolean = false, translations: List<String?>? = null): String {
        fun under(i: Int) = translations?.getOrNull(i)?.takeIf { it.isNotBlank() && it != l.lines[i].text }
        if (!l.synced) return l.lines.withIndex().joinToString("\n") { (i, line) -> listOfNotNull(line.text, under(i)).joinToString("\n") }.trim()
        // Western digits whatever the phone's language: players read LRC times as those.
        fun stamp(ms: Long): String { val cs = ms / 10; return "%02d:%02d.%02d".format(java.util.Locale.ROOT, cs / 6000, cs / 100 % 60, cs % 100) }
        return l.lines.withIndex().filter { it.value.timeMs >= 0 }.joinToString("\n") { (i, line) ->
            val text = when {
                line.isGap -> ""
                words && line.words.isNotEmpty() -> line.words.joinToString("") { "<${stamp(it.startMs)}>${it.text}" }
                else -> line.text
            }
            "[${stamp(line.timeMs)}]$text" + (under(i)?.let { "\n[${stamp(line.timeMs)}]$it" } ?: "")
        }
    }

    /** Writes [input] with [lyrics] in its tag to [output]. False (and nothing written) for a file it can't read safely. */
    fun write(input: File, output: File, kind: Kind, lyrics: String): Boolean = runCatching {
        when (kind) {
            Kind.FLAC -> flac(input, output, lyrics)
            Kind.MP3 -> mp3(input, output, lyrics)
            Kind.M4A -> m4a(input, output, lyrics)
        }
    }.getOrDefault(false).also { if (!it) output.delete() }

    // ------------------------------------------------------------ FLAC

    private class Block(val type: Int, val data: ByteArray)

    private fun flac(input: File, output: File, lyrics: String): Boolean {
        RandomAccessFile(input, "r").use { f ->
            // Some FLAC files carry an ID3v2 tag in front: kept as it is.
            var start = 0L
            val head = ByteArray(10)
            f.readFully(head)
            if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
                start = 10L + syncsafe(head, 6) + if (head[5].toInt() and 0x10 != 0) 10 else 0
            }
            f.seek(start)
            val magic = ByteArray(4).also { f.readFully(it) }
            if (String(magic, Charsets.US_ASCII) != "fLaC") return false
            val blocks = ArrayList<Block>()
            while (true) {
                val h = f.readUnsignedByte()
                val len = (f.readUnsignedByte() shl 16) or (f.readUnsignedByte() shl 8) or f.readUnsignedByte()
                blocks += Block(h and 0x7F, ByteArray(len).also { f.readFully(it) })
                if (h and 0x80 != 0) break
                if (blocks.size > 1000) return false
            }
            if (blocks.firstOrNull()?.type != 0) return false // STREAMINFO comes first in every valid file
            val audioAt = f.filePointer
            val oldComment = blocks.firstOrNull { it.type == 4 }
            val comment = Block(4, vorbisComment(oldComment?.data, lyrics))
            val kept = blocks.filter { it.type != 4 && it.type != 1 }.toMutableList()
            kept.add(1, comment)
            // Room to grow next time: the padding there was, or 4 KB.
            kept += Block(1, ByteArray(blocks.firstOrNull { it.type == 1 }?.data?.size?.coerceIn(1024, 65536) ?: 4096))
            output.outputStream().buffered().use { out ->
                if (start > 0) { val pre = ByteArray(start.toInt()); f.seek(0); f.readFully(pre); out.write(pre) }
                out.write(magic)
                kept.forEachIndexed { i, b ->
                    if (b.data.size >= 1 shl 24) return false
                    out.write((if (i == kept.lastIndex) 0x80 else 0) or b.type)
                    out.write(b.data.size shr 16 and 0xFF); out.write(b.data.size shr 8 and 0xFF); out.write(b.data.size and 0xFF)
                    out.write(b.data)
                }
                f.seek(audioAt)
                copyRest(f, out)
            }
        }
        return true
    }

    /** A Vorbis comment block with every comment kept except old lyrics, and LYRICS=[lyrics] added. */
    private fun vorbisComment(old: ByteArray?, lyrics: String): ByteArray {
        var vendor = "Prism".toByteArray()
        val comments = ArrayList<ByteArray>()
        if (old != null) {
            var p = 0
            fun int(): Int { val v = (old[p].toInt() and 0xFF) or ((old[p + 1].toInt() and 0xFF) shl 8) or ((old[p + 2].toInt() and 0xFF) shl 16) or ((old[p + 3].toInt() and 0xFF) shl 24); p += 4; return v }
            val vl = int(); vendor = old.copyOfRange(p, p + vl); p += vl
            repeat(int()) {
                val cl = int()
                val c = old.copyOfRange(p, p + cl); p += cl
                val key = String(c, Charsets.UTF_8).substringBefore('=').uppercase()
                if (key != "LYRICS" && key != "UNSYNCEDLYRICS" && key != "SYNCEDLYRICS") comments += c
            }
        }
        comments += "LYRICS=$lyrics".toByteArray(Charsets.UTF_8)
        val out = java.io.ByteArrayOutputStream()
        fun le(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF); out.write(v shr 16 and 0xFF); out.write(v shr 24 and 0xFF) }
        le(vendor.size); out.write(vendor)
        le(comments.size); comments.forEach { le(it.size); out.write(it) }
        return out.toByteArray()
    }

    // ------------------------------------------------------------ MP3

    private fun mp3(input: File, output: File, lyrics: String): Boolean {
        RandomAccessFile(input, "r").use { f ->
            val head = ByteArray(10)
            val hasTag = f.length() >= 10 && run { f.readFully(head); String(head, 0, 3, Charsets.ISO_8859_1) == "ID3" }
            val major = if (hasTag) head[3].toInt() else 4
            val flags = if (hasTag) head[5].toInt() and 0xFF else 0
            // ID3v2.2, and tags that are unsynchronised or have extended headers or footers, are left alone (rare
            // today, and rewriting them wrong could spoil the file).
            if (hasTag && (major !in 3..4 || flags != 0)) return false
            val tagSize = if (hasTag) syncsafe(head, 6) else 0
            val frames = java.io.ByteArrayOutputStream()
            if (hasTag) {
                val body = ByteArray(tagSize).also { f.seek(10); f.readFully(it) }
                var p = 0
                while (p + 10 <= body.size && body[p].toInt() != 0) {
                    val id = String(body, p, 4, Charsets.ISO_8859_1)
                    val size = if (major == 4) syncsafe(body, p + 4) else be(body, p + 4)
                    if (size < 0 || p + 10 + size > body.size) return false
                    if (id != "USLT") frames.write(body, p, 10 + size)
                    p += 10 + size
                }
            }
            frames.write(uslt(major, lyrics))
            val padding = 2048
            val newSize = frames.size() + padding
            output.outputStream().buffered().use { out ->
                out.write("ID3".toByteArray(Charsets.ISO_8859_1))
                out.write(major); out.write(0); out.write(0)
                out.write(syncsafeBytes(newSize))
                frames.writeTo(out)
                out.write(ByteArray(padding))
                f.seek(if (hasTag) 10L + tagSize else 0L)
                copyRest(f, out)
            }
        }
        return true
    }

    /** An unsynchronised-lyrics frame: UTF-8 in ID3v2.4, UTF-16 in v2.3 (which has no UTF-8). */
    private fun uslt(major: Int, lyrics: String): ByteArray {
        val body = java.io.ByteArrayOutputStream()
        if (major == 4) {
            body.write(3); body.write("eng".toByteArray()); body.write(0)
            body.write(lyrics.toByteArray(Charsets.UTF_8))
        } else {
            body.write(1); body.write("eng".toByteArray())
            body.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0)) // an empty description, with its BOM
            body.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte())); body.write(lyrics.toByteArray(Charsets.UTF_16LE))
        }
        val data = body.toByteArray()
        val out = java.io.ByteArrayOutputStream()
        out.write("USLT".toByteArray(Charsets.ISO_8859_1))
        out.write(if (major == 4) syncsafeBytes(data.size) else byteArrayOf((data.size shr 24).toByte(), (data.size shr 16).toByte(), (data.size shr 8).toByte(), data.size.toByte()))
        out.write(0); out.write(0)
        out.write(data)
        return out.toByteArray()
    }

    // ------------------------------------------------------------ M4A (MP4)

    /** One box: its type, where it starts in the file, its whole size, and its header's length (8, or 16 for a 64-bit size). */
    private class Box(val type: String, val at: Long, val size: Long, val header: Int)

    /** The boxes from [from] to [to] in [f]; null when one is malformed. */
    private fun boxes(f: RandomAccessFile, from: Long, to: Long): List<Box>? {
        val out = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            f.seek(p)
            var size = f.readInt().toLong() and 0xFFFFFFFFL
            val type = ByteArray(4).also { f.readFully(it) }.toString(Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) { size = f.readLong(); header = 16 } else if (size == 0L) size = to - p
            if (size < header || p + size > to) return null
            out += Box(type, p, size, header)
            p += size
            if (out.size > 10_000) return null
        }
        return out
    }

    /** The boxes inside a container box held in [b] (bytes), from [start]; null when malformed. */
    private fun children(b: ByteArray, start: Int, end: Int): List<Triple<String, Int, Int>>? {
        val out = ArrayList<Triple<String, Int, Int>>()
        var p = start
        while (p + 8 <= end) {
            val size = be(b, p)
            val type = String(b, p + 4, 4, Charsets.ISO_8859_1)
            if (size < 8 || p + size > end) return null
            out += Triple(type, p, size)
            p += size
        }
        return if (p == end) out else null
    }

    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val body = parts.fold(ByteArray(0)) { a, b -> a + b }
        val size = 8 + body.size
        return byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()) + type.toByteArray(Charsets.ISO_8859_1) + body
    }

    private val CONTAINERS = setOf("trak", "mdia", "minf", "stbl", "edts", "dinf", "udta")

    /**
     * MP4 with the lyrics in moov/udta/meta/ilst as "©lyr" (made if missing). When moov comes before the audio, every
     * chunk offset (stco/co64) moves by however much moov grew. Fragmented files (moof) are left alone.
     */
    private fun m4a(input: File, output: File, lyrics: String): Boolean {
        RandomAccessFile(input, "r").use { f ->
            val top = boxes(f, 0, f.length()) ?: return false
            if (top.firstOrNull()?.type != "ftyp" || top.any { it.type == "moof" }) return false
            val moov = top.singleOrNull { it.type == "moov" } ?: return false
            if (moov.header != 8 || moov.size > 64L shl 20) return false
            val mdatAfter = top.filter { it.type == "mdat" }.let { m -> m.isNotEmpty() && m.all { it.at > moov.at } }
            val mdatBefore = top.filter { it.type == "mdat" }.all { it.at < moov.at }
            if (!mdatAfter && !mdatBefore) return false
            val old = ByteArray(moov.size.toInt()).also { f.seek(moov.at); f.readFully(it) }
            val inner = rebuildMoov(old, lyrics) ?: return false
            val grew = inner.size.toLong() + 8 - moov.size
            val moved = if (mdatAfter && grew != 0L) shiftOffsets(inner, grew) ?: return false else inner
            val newMoov = box("moov", moved)
            output.outputStream().buffered().use { out ->
                val buf = ByteArray(256 * 1024)
                fun copy(from: Long, len: Long) {
                    f.seek(from); var left = len
                    while (left > 0) { val n = f.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break; out.write(buf, 0, n); left -= n }
                }
                copy(0, moov.at)
                out.write(newMoov)
                copy(moov.at + moov.size, f.length() - moov.at - moov.size)
            }
        }
        return true
    }

    /** moov's body (without its own header) with the lyrics put in; null when its layout isn't understood. */
    private fun rebuildMoov(moov: ByteArray, lyrics: String): ByteArray? {
        val kids = children(moov, 8, moov.size) ?: return null
        val lyr = box("©lyr", box("data", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0), lyrics.toByteArray(Charsets.UTF_8)))
        val udta = kids.firstOrNull { it.first == "udta" }
        val newUdta = if (udta == null) box("udta", newMeta(null, lyr) ?: return null) else {
            val (_, at, size) = udta
            val u = children(moov, at + 8, at + size) ?: return null
            val meta = u.firstOrNull { it.first == "meta" }
            val parts = u.filter { it.first != "meta" }.map { (_, a, s) -> moov.copyOfRange(a, a + s) }
            val newMeta = newMeta(meta?.let { (_, a, s) -> moov.copyOfRange(a, a + s) }, lyr) ?: return null
            box("udta", *(parts + listOf(newMeta)).toTypedArray())
        }
        val body = java.io.ByteArrayOutputStream()
        kids.forEach { (t, a, s) -> if (t != "udta") body.write(moov, a, s) }
        body.write(newUdta)
        return body.toByteArray()
    }

    /** A meta box ([old], or a new one) whose ilst has [lyr] in place of any lyrics it had. */
    private fun newMeta(old: ByteArray?, lyr: ByteArray): ByteArray? {
        // An iTunes metadata handler: version and flags, pre_defined, "mdir", "appl" and 8 reserved bytes, an empty name.
        val hdlr = box("hdlr", ByteArray(8), "mdirappl".toByteArray(Charsets.ISO_8859_1), ByteArray(9))
        if (old == null) return box("meta", ByteArray(4), hdlr, box("ilst", lyr))
        // meta is a full box: four bytes of version and flags before its children.
        val m = children(old, 12, old.size) ?: return null
        val ilst = m.firstOrNull { it.first == "ilst" }
        val items = ilst?.let { (_, a, s) -> children(old, a + 8, a + s) ?: return null }.orEmpty()
            .filter { it.first != "©lyr" }.map { (_, a, s) -> old.copyOfRange(a, a + s) }
        val rest = m.filter { it.first != "ilst" }.map { (_, a, s) -> old.copyOfRange(a, a + s) }
        val withHdlr = if (m.any { it.first == "hdlr" }) rest else listOf(hdlr) + rest
        val newIlst = box("ilst", *(items + listOf(lyr)).toTypedArray())
        return box("meta", old.copyOfRange(8, 12), *(withHdlr + listOf(newIlst)).toTypedArray())
    }

    /** moov's body with every chunk offset (stco, co64) in its tracks moved by [by]; null when one won't fit. */
    private fun shiftOffsets(body: ByteArray, by: Long): ByteArray? {
        val b = body.copyOf()
        fun walk(start: Int, end: Int): Boolean {
            val kids = children(b, start, end) ?: return false
            for ((t, a, s) in kids) when (t) {
                in CONTAINERS -> if (!walk(a + 8, a + s)) return false
                "stco" -> {
                    val n = be(b, a + 12)
                    if (16 + n.toLong() * 4 > s) return false
                    for (i in 0 until n) {
                        val at = a + 16 + i * 4
                        val v = (be(b, at).toLong() and 0xFFFFFFFFL) + by
                        if (v < 0 || v > 0xFFFFFFFFL) return false
                        b[at] = (v shr 24).toByte(); b[at + 1] = (v shr 16).toByte(); b[at + 2] = (v shr 8).toByte(); b[at + 3] = v.toByte()
                    }
                }
                "co64" -> {
                    val n = be(b, a + 12)
                    if (16 + n.toLong() * 8 > s) return false
                    for (i in 0 until n) {
                        val at = a + 16 + i * 8
                        var v = 0L
                        for (k in 0 until 8) v = (v shl 8) or (b[at + k].toLong() and 0xFF)
                        v += by
                        for (k in 0 until 8) b[at + k] = (v shr (56 - 8 * k)).toByte()
                    }
                }
            }
            return true
        }
        return if (walk(0, b.size)) b else null
    }

    /** A digest of an MP4 file's audio boxes (mdat), in order; null when it has none or can't be read. */
    private fun mdatDigest(file: File): ByteArray? = RandomAccessFile(file, "r").use { f ->
        val mdats = boxes(f, 0, f.length())?.filter { it.type == "mdat" }?.takeIf { it.isNotEmpty() } ?: return null
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        for (m in mdats) {
            f.seek(m.at + m.header); var left = m.size - m.header
            while (left > 0) { val n = f.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break; md.update(buf, 0, n); left -= n }
        }
        md.digest()
    }

    // ------------------------------------------------------------ Helpers

    private fun syncsafe(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0x7F) shl 21) or ((b[at + 1].toInt() and 0x7F) shl 14) or ((b[at + 2].toInt() and 0x7F) shl 7) or (b[at + 3].toInt() and 0x7F)

    private fun syncsafeBytes(v: Int) = byteArrayOf((v shr 21 and 0x7F).toByte(), (v shr 14 and 0x7F).toByte(), (v shr 7 and 0x7F).toByte(), (v and 0x7F).toByte())

    private fun be(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun copyRest(f: RandomAccessFile, out: java.io.OutputStream) {
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = f.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
    }
}

// ============================================================================ LyricsToFiles.kt

/**
 * Saves synced lyrics into your own music files (#16): Local files, and the lossless files Prism plays in place of
 * songs. Each song's best lyrics (saved, or found now) go into the file's tag ([LyricsTags]), so any player shows them.
 * Android asks once, for all of them, before files that other apps made can be changed. Prism's own downloads live
 * in its storage rather than as files, so there's nothing there to tag.
 */
class LyricsToFiles(private val context: Context, private val c: AppContainer) {
    class Target(val song: Song, val uri: Uri, val kind: LyricsTags.Kind)
    class Item(val target: Target, val text: String)

    private val _requests = MutableSharedFlow<List<Song>?>(extraBufferCapacity = 1)
    /** Asks for lyrics to be saved into these songs' files (null: every music file). The app's root carries it out. */
    val requests = _requests.asSharedFlow()

    fun request(songs: List<Song>?) { _requests.tryEmit(songs) }

    /** The files [songs] play from that can take lyrics (FLAC, MP3 and M4A); null: all of them. */
    fun targets(songs: List<Song>?): List<Target> {
        val local = c.localMusic.tracks.value.associateBy { it.song.id }
        fun of(s: Song): Target? {
            if (s.isLocal) {
                val t = local[s.id] ?: return null
                return LyricsTags.kindOf(t.mime)?.let { Target(s, t.uri, it) }
            }
            val t = c.localLossless.match(s) ?: return null
            return LyricsTags.kindOf(t.mime)?.let { Target(s, t.uri, it) }
        }
        val all = songs ?: (local.values.map { it.song } + c.downloads.downloads.value.values.filter { it.lossless }.mapNotNull { it.song })
        return all.mapNotNull(::of).distinctBy { it.uri }
    }

    /** Each file's lyrics text: saved ones, or looked up now when online (a few at a time). Files without any are left out. */
    suspend fun prepare(targets: List<Target>): List<Item> = coroutineScope {
        val online = c.network.isOnline()
        val s = c.settings.current
        // Settings → Lyrics & Sing → Your music files (1.7.9.2, Reddit): word timings and the translation, when asked for.
        val to = s.lyrics.translateTo.ifBlank { com.prism.music.ui.player.defaultTranslateTarget() }
        val gate = Semaphore(4)
        targets.map { t ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    val l = runCatching { c.lyrics.best(t.song, fetch = online) }.getOrNull()
                        ?.takeIf { it.lines.any { line -> !line.isGap && line.text.isNotBlank() } } ?: return@withPermit null
                    // Kept translations come back without the network (1.7.8); a song already in that language gets none.
                    val translations = if (!s.lyrics.fileTranslation) null else runCatching {
                        c.translator.translate(l.lines.map { if (it.isGap) "" else it.text }, to).takeUnless { it.sameLanguage }?.translations
                    }.getOrNull()
                    Item(t, LyricsTags.text(l, words = s.lyrics.fileWords, translations = translations))
                }
            }
        }.awaitAll().filterNotNull()
    }

    /** Android's own "allow Prism to modify these files?" (Android 11+), for every file at once. */
    fun writeRequest(items: List<Item>): IntentSender? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createWriteRequest(context.contentResolver, items.map { it.target.uri }).intentSender else null

    /** Writes each file's lyrics in, on the app's own scope (it carries on if the screen that asked goes). How many changed. */
    suspend fun write(items: List<Item>): Int = withContext(c.scope.coroutineContext + Dispatchers.IO) {
        recover()
        var done = 0
        for ((n, item) in items.withIndex()) {
            val src = File(work, "in"); val out = File(work, "out")
            try {
                context.contentResolver.openInputStream(item.target.uri)?.use { input -> src.outputStream().use { input.copyTo(it) } } ?: continue
                if (!LyricsTags.write(src, out, item.target.kind, item.text)) continue
                // The new file has to hold exactly the old one's audio, or it doesn't go back.
                if (!LyricsTags.audioIntact(src, out, item.target.kind)) continue
                // Until the new file is fully back in place, the original is kept (with where it goes), so a failed or
                // cut-short write can be put right, here or at the next launch ([recover]).
                val backup = File(work, "backup-$n")
                if (!src.renameTo(backup)) continue
                File(work, "backup-$n.uri").writeText("${item.target.uri}\n${out.length()}")
                val ok = runCatching {
                    context.contentResolver.openOutputStream(item.target.uri, "wt")?.use { o -> out.inputStream().use { it.copyTo(o) } } != null &&
                        sizeOf(item.target.uri) == out.length()
                }.getOrDefault(false)
                if (ok) done++ else restore(item.target.uri, backup)
                backup.delete(); File(work, "backup-$n.uri").delete()
            } catch (e: Exception) {
                Log.w("PrismLyricsTags", "Couldn't save lyrics into ${item.target.uri}: $e")
            } finally {
                src.delete(); out.delete()
            }
        }
        done
    }

    private val work get() = File(context.filesDir, "lyrics-tags").apply { mkdirs() }

    private fun sizeOf(uri: Uri): Long = context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1

    private fun restore(uri: Uri, backup: File) {
        runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { o -> backup.inputStream().use { it.copyTo(o) } } }
            .onFailure { Log.w("PrismLyricsTags", "Couldn't put $uri back: $it") }
    }

    /**
     * A write that was cut short (Prism closed mid-way) left its original behind: if the file isn't the size the new
     * one should have been, the original goes back. Runs at launch and before each batch.
     */
    fun recover() {
        work.listFiles { f -> f.name.endsWith(".uri") }?.forEach { meta ->
            val backup = File(work, meta.name.removeSuffix(".uri"))
            val (uriText, size) = meta.readText().lines().let { it.getOrNull(0).orEmpty() to (it.getOrNull(1)?.toLongOrNull() ?: -1) }
            if (backup.exists() && uriText.isNotBlank()) {
                val uri = Uri.parse(uriText)
                if (runCatching { sizeOf(uri) }.getOrDefault(-1) != size) restore(uri, backup)
            }
            backup.delete(); meta.delete()
        }
    }
}

// ============================================================================ OpenedAudio.kt

/**
 * "Open with Prism" (1.8.5, Reddit): an audio file opened from a file manager or a chat plays in Prism as a one-song
 * queue, straight from the file it came as (nothing is copied, no storage permission is asked for: the opener's read
 * grant is enough). It's a local song ([Song.isLocal]) whose id carries the file's address, so the player finds it the
 * way it finds Local music's files ([LocalMusic.uriFor]).
 */
object OpenedAudio {
    /** Types besides audio/... that file managers give audio files. */
    val OTHER_TYPES = setOf("application/ogg", "application/x-flac")

    /** A file (content:// or file://) of an audio type, opened with Prism. */
    fun accepts(action: String?, uri: Uri?, type: String?): Boolean {
        if (action != Intent.ACTION_VIEW || uri == null) return false
        if (uri.scheme != "content" && uri.scheme != "file") return false
        val t = type?.lowercase() ?: return false
        return t.startsWith("audio/") || t in OTHER_TYPES
    }

    /**
     * Another app can name Prism's own files to it ("file:///data/data/<Prism>/…", or a content:// address on one of
     * Prism's own providers): Prism would read them with its own rights and keep the address in its queue and history.
     * True for those, which are never opened.
     */
    fun prismsOwn(context: Context, uri: Uri): Boolean {
        val pkg = context.packageName
        val dirs = buildList {
            runCatching { add(context.dataDir.path) }
            runCatching { add(context.filesDir.path) }
            runCatching { add(context.cacheDir.path) }
            runCatching { context.getExternalFilesDirs(null).forEach { d -> d?.parentFile?.let { add(it.path) } } }
            runCatching { context.externalCacheDirs.forEach { d -> d?.parentFile?.let { add(it.path) } } }
            runCatching { context.obbDirs.forEach { d -> d?.let { add(it.path) } } }
        }
        val authorities = runCatching {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.GET_PROVIDERS)
            info.providers?.flatMap { it.authority?.split(';').orEmpty() }?.toSet()
        }.getOrNull().orEmpty()
        return prismsOwn(uri, pkg, dirs, authorities)
    }

    /**
     * [prismsOwn] for the app [pkg] with its data folders [dirs] and its providers' [authorities]. A file's path is taken
     * as it really is ([canonical]: "..", and links followed), and one that can't be is refused too.
     */
    internal fun prismsOwn(
        uri: Uri,
        pkg: String,
        dirs: List<String>,
        authorities: Set<String>,
        canonical: (String) -> String? = { p -> runCatching { java.io.File(p).canonicalPath }.getOrNull() },
    ): Boolean = when (uri.scheme?.lowercase()) {
        "content" -> {
            // "10@authority" names a provider for another user of the phone: the authority is after the '@'.
            val a = uri.authority?.substringAfterLast('@')?.lowercase()
            a == null || a == pkg.lowercase() || a.startsWith(pkg.lowercase() + ".") || authorities.any { it.lowercase() == a }
        }
        "file" -> {
            val real = uri.path?.let(canonical)
            real == null || real.split('/', '\\').any { it == pkg } || dirs.any { d ->
                canonical(d)?.trimEnd('/', '\\')?.takeIf { it.isNotEmpty() }
                    ?.let { own -> real == own || real.startsWith("$own/") || real.startsWith("$own\\") } == true
            }
        }
        else -> false
    }

    /** The file an opened song plays from; null for any other song (Local music's are MediaStore ids). */
    fun uriOf(id: String): Uri? {
        if (!id.startsWith(Song.LOCAL_PREFIX)) return null
        val rest = id.removePrefix(Song.LOCAL_PREFIX)
        return if (rest.startsWith("content://") || rest.startsWith("file://")) Uri.parse(rest) else null
    }

    /** The song for the file at [uri]: its tags when it has them, else its file name ([displayName], else the path's end). */
    fun song(uri: Uri, displayName: String?, title: String?, artist: String?, album: String?, durationMs: Long?): Song {
        val name = (displayName?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: uri.toString())
            .let { n -> n.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: n }
        return Song(
            id = Song.LOCAL_PREFIX + uri.toString(),
            title = title?.trim()?.takeIf { it.isNotEmpty() } ?: name,
            artists = LocalMusic.artistsOf(artist),
            album = album?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" }?.let { AlbumRef(it) },
            durationSec = ((durationMs ?: 0L) / 1000).toInt(),
        )
    }

    /**
     * Reads the file's name and tags (off the main thread: it opens the file). A file whose tags can't be read is still
     * tried by its name: if Android can't play it either, the player says so as for any song.
     */
    fun read(context: Context, uri: Uri): Song {
        // A grant that may be kept (a document picked from the system's Files) lets it play again after a restart.
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val displayName = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            fun tag(key: Int) = runCatching { r.extractMetadata(key) }.getOrNull()
            song(
                uri, displayName,
                tag(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE),
                tag(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: tag(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                tag(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM),
                tag(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
            )
        } catch (e: Exception) {
            song(uri, displayName, null, null, null, null)
        } finally {
            runCatching { r.release() }
        }
    }
}

// ============================================================================ OwnFiles.kt

/**
 * Your own song files (1.8.1, #314): MP3, AAC/M4A and Ogg/Opus files on the phone that lossless sync matches to songs
 * and plays in place of YouTube's stream, when Downloads, storage & data → "Use your own song files" is on (off by
 * default). Lossless files stay apart: they come first ([PlaySourceRule]), and they still need lossless playback.
 */
object OwnFiles {
    /** Which kinds of files on the phone sync looks at: lossless ones (as in 1.8.0) and your own lossy ones. */
    data class Kinds(val lossless: Boolean, val lossy: Boolean) {
        val any: Boolean get() = lossless || lossy
    }

    /** Lossless files need lossless playback and its file access, as in 1.8.0; your own lossy files need only their switch. */
    fun kinds(s: com.prism.music.data.prefs.AppSettings) = Kinds(s.lossless && s.losslessLocal, s.sound.ownLossyFiles)

    /**
     * MP3 and Ogg/Opus/AAC (ADTS) files by the MIME type Android's media store gives them, asked for in the query itself
     * (a phone with thousands of MP3s never loads the rest). MP4 audio (.m4a) comes from the ALAC pass, which reads
     * each once to tell AAC from ALAC ([MP4_MIMES]).
     */
    val LOSSY_MIMES = listOf(
        "audio/mpeg", "audio/mp3", "audio/mpeg3", "audio/x-mpeg", "audio/x-mp3",
        "audio/aac", "audio/x-aac", "audio/aacp",
        "audio/ogg", "application/ogg", "audio/opus", "audio/x-opus+ogg", "audio/vorbis", "audio/x-vorbis+ogg",
    )
    /** MP4 audio: AAC or ALAC inside, which only the file itself says. */
    val MP4_MIMES = listOf("audio/mp4", "audio/x-m4a", "audio/m4a", "audio/mp4a-latm")

    fun isLossyMime(mime: String): Boolean = mime.lowercase().let { it in LOSSY_MIMES || it in MP4_MIMES }

    /** "MP3", "AAC", "Opus" or "Ogg" for a lossy file, by its MIME type and, for Ogg, its name (.opus); null otherwise. */
    fun formatOf(mime: String, name: String = ""): String? {
        val m = mime.lowercase()
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            m in listOf("audio/mpeg", "audio/mp3", "audio/mpeg3", "audio/x-mpeg", "audio/x-mp3") -> "MP3"
            m in MP4_MIMES || m in listOf("audio/aac", "audio/x-aac", "audio/aacp") -> "AAC"
            m.contains("opus") || (ext == "opus" && m in LOSSY_MIMES) -> "Opus"
            m in LOSSY_MIMES -> "Ogg"
            else -> null
        }
    }

    /** Lossy files' keys in lossless sync's link and miss lists: the file and when it last changed (retagged = new key). */
    fun key(uri: String, modified: Long) = "$KEY_PREFIX$uri@$modified"
    fun isOwnKey(key: String) = key.startsWith(KEY_PREFIX)
    private const val KEY_PREFIX = "own:"

    /** A lookup that found nothing for one of your files is tried again only after this long, or when the file changes. */
    const val MISS_RETRY_MS = 90L * 86_400_000L

    /** The words a lossy file's quality is shown in: "MP3 · 320 kbps". */
    fun label(t: LocalLossless.Track): String = listOfNotNull(t.format, t.bitrateKbps.takeIf { it > 0 }?.let { "$it kbps" }).joinToString(" · ")

    /** The player's source line for a song playing from your file (stats for nerds; the quality badge reads it). */
    const val SOURCE = "Your file"
    fun source(t: LocalLossless.Track) = "$SOURCE · ${label(t)}"

    // ------------------------------------------------------------------ Matching on messy tags

    /** A file's title and artist, cleaned up: track numbers, "Artist - Title" titles, "<unknown>" artists. */
    data class Tags(val title: String, val artist: String)

    /** "03 - ", "03_", "07. ", "1) ", "A1 - " (a vinyl side); not "4.44" or "7 Rings". */
    private val trackNumber = Regex("^\\s*(?:\\d{1,3}|[a-d]\\d{1,2})\\s*(?:[-_]|[.)]\\s)\\s*", RegexOption.IGNORE_CASE)
    private val unknownArtist = setOf("<unknown>", "unknown", "unknown artist", "various artists", "various", "va")

    fun clean(title: String, artist: String): Tags {
        var t = title.trim()
        var a = artist.trim().takeUnless { it.lowercase() in unknownArtist }.orEmpty()
        // "03 - Title", "03. Title", "A1 - Title"; "7 Rings" and "1979" keep their numbers (no separator after them).
        if (trackNumber.containsMatchIn(t) && t.replace(trackNumber, "").isNotBlank()) t = t.replace(trackNumber, "")
        val dash = t.indexOf(" - ")
        if (dash > 0) {
            val before = t.substring(0, dash).trim()
            val after = t.substring(dash + 3).trim()
            when {
                // "Artist - Title" in the title, no artist tag.
                a.isBlank() && after.isNotBlank() -> { a = before; t = after }
                // "Artist - Title" with the artist tag the same.
                a.isNotBlank() && norm(before) == norm(a) && after.isNotBlank() -> t = after
            }
        }
        return Tags(t, a)
    }

    private val artistSplit = Regex("\\s*(?:;|,|&|/|\\bfeat\\.?|\\bft\\.?|\\bfeaturing\\b)\\s*", RegexOption.IGNORE_CASE)

    /** "Daft Punk feat. Pharrell Williams; Nile Rodgers" → [daft punk, pharrell williams, nile rodgers], plus the whole name. */
    fun artistNames(artist: String): List<String> {
        fun n(s: String) = norm(s).removePrefix("the ").trim()
        return (listOf(n(artist.replace(Regex("\\s(&|and)\\s", RegexOption.IGNORE_CASE), " and "))) + artist.split(artistSplit).map(::n))
            .filter { it.isNotBlank() }.distinct()
    }

    /**
     * Whether one of your files is [song], strictly (a wrong file playing for a song is worse than the stream): after
     * [clean], the same title exactly, an artist they share by name, and both lengths known and within [LENGTH_SLACK_SEC].
     * A file with no artist at all is never matched.
     */
    fun sameSong(fileTitle: String, fileArtist: String, fileMs: Long, song: Song): Boolean {
        if (song.isVideo || song.isLive || song.isEpisode) return false
        val tags = clean(fileTitle, fileArtist)
        val title = norm(tags.title)
        if (title.isBlank() || title != norm(song.title)) return false
        val mine = artistNames(tags.artist).toSet()
        if (mine.isEmpty()) return false
        val theirs = song.artists.flatMap { artistNames(it.name) }.toSet()
        if (theirs.none { it in mine }) return false
        return fileMs > 0 && song.durationSec > 0 && kotlin.math.abs(fileMs / 1000.0 - song.durationSec) <= LENGTH_SLACK_SEC
    }

    /** Seconds a file and the song may differ by: rips match YouTube's length to the second or two; edits don't. */
    const val LENGTH_SLACK_SEC = 3
}

/**
 * Which plays a song when files of it are on the phone (#314): **a lossless file, then one of your own lossy files, then
 * the stream.** A lossy file is passed over for the stream when it's clearly worse than YouTube's (Opus ~128-160 kbps,
 * AAC 128/256): under [minKbps] for its format, or a sample rate under [MIN_SAMPLE_RATE].
 */
object PlaySourceRule {
    /** Hz: 32 kHz and 22 kHz files have lost their highs; YouTube streams at 44.1/48 kHz. */
    const val MIN_SAMPLE_RATE = 44_000
    /** A measured bitrate can read a little under its nominal one (128 kbps files read 126): this much is let through. */
    const val SLACK_KBPS = 4

    /** The lowest bitrate a lossy file may have and still play instead of the stream. */
    fun minKbps(format: String): Int = when (format) {
        "Opus" -> 96 // Opus at 96 holds up against AAC at 128
        "Ogg" -> 112
        else -> 128 // MP3, AAC
    }

    /** False when the file is clearly worse than the stream; an unknown bitrate (no length) counts as worse. */
    fun beatsStream(format: String, kbps: Int, sampleRate: Int): Boolean {
        if (kbps <= 0 || kbps + SLACK_KBPS < minKbps(format)) return false
        if (sampleRate in 1 until MIN_SAMPLE_RATE) return false
        return true
    }

    fun beatsStream(t: LocalLossless.Track): Boolean = !t.lossy || beatsStream(t.format, t.bitrateKbps, t.sampleRate)

    /** 2 = lossless, 1 = your own lossy file, 0 = the stream instead. */
    fun rank(t: LocalLossless.Track): Int = when {
        !t.lossy -> 2
        beatsStream(t) -> 1
        else -> 0
    }

    /** The file to play from [files] (all the same song), or null for the stream. The first wins among equals. */
    fun choose(files: List<LocalLossless.Track>): LocalLossless.Track? {
        var best: LocalLossless.Track? = null
        for (f in files) if (rank(f) > 0 && (best == null || rank(f) > rank(best))) best = f
        return best
    }
}
