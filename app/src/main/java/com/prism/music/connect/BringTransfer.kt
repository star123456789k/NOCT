package com.prism.music.connect

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.prism.music.R
import com.prism.music.data.model.Song
import com.prism.music.playback.together.fromPeer
import com.prism.music.tr
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * What a phone brings to a TV ("Bring your Prism", 1.8.0): [size] bytes (a bundle in the backup's format,
 * [com.prism.music.data.Backup.bringBundle]) whose SHA-256 is [sha256], read from [open].
 */
class BringSource(val size: Long, val sha256: String, val open: () -> InputStream) {
    companion object {
        fun of(file: File): BringSource = BringSource(file.length(), BringTransfer.sha256(file)) { file.inputStream() }
    }
}

/**
 * "Bring your Prism" over a link ([HandoffPeer]), after both sides proved the pairing, every line sealed: Begin (size,
 * SHA-256, how many chunks), numbered chunks of at most [CHUNK] bytes each answered by the TV, then End. The TV writes
 * the chunks to a file of its own, checks the size and the hash, and only then merges it in ([HandoffLocal.bringArrived]);
 * anything else (a line that doesn't open, a chunk out of turn, too much, a dropped connection) ends it with nothing
 * changed.
 */
object BringTransfer {
    /** One chunk's bytes: ≈ 350 KB in Base64, ≈ 470 KB as a sealed line (well under [HLink.SEALED_MAX_LINE]). */
    const val CHUNK = 256 * 1024
    /** The most a TV takes (a listener with years of history and many playlists is a few MB). */
    const val MAX_BYTES = 64L * 1024 * 1024
    /** The whole transfer, slow Wi-Fi and the merge included. */
    const val TRANSFER_MS = 15 * 60_000L

    fun chunksFor(size: Long): Int = ((size + CHUNK - 1) / CHUNK).toInt()

    fun sha256(file: File): String = file.inputStream().use { input ->
        val d = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { val n = input.read(buf); if (n < 0) break; d.update(buf, 0, n) }
        LinkKeys.hex(d.digest())
    }

    fun sha256(bytes: ByteArray): String = LinkKeys.hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** The phone's side, once the link is sealed: what came of it. [progress]: bytes the TV has, of [BringSource.size]. */
    fun send(link: HLink, source: BringSource, them: String, progress: (Long, Long) -> Unit): HandoffResult {
        val failed = HandoffResult.Failed(tr(R.string.bring_failed))
        val chunks = chunksFor(source.size)
        link.deadline(TRANSFER_MS)
        if (!link.send(HMsg.BringBegin(source.size, source.sha256, chunks))) return failed
        when (val r = link.read()) {
            HMsg.Ok -> Unit
            is HMsg.Denied -> return HandoffResult.Failed(r.reason)
            null -> return failed
            else -> return HandoffResult.Failed(tr(R.string.didn_t_answer, them))
        }
        progress(0, source.size)
        var sent = 0L
        source.open().use { input ->
            val buf = ByteArray(CHUNK)
            for (n in 0 until chunks) {
                val want = minOf(CHUNK.toLong(), source.size - sent).toInt()
                var got = 0
                while (got < want) { val k = input.read(buf, got, want - got); if (k < 0) break; got += k }
                if (got != want) return failed
                if (!link.send(HMsg.BringChunk(n, Base64.getEncoder().encodeToString(if (got == CHUNK) buf else buf.copyOf(got))))) return failed
                when (val r = link.read()) {
                    is HMsg.BringGot -> if (r.n != n) return failed
                    is HMsg.Denied -> return HandoffResult.Failed(r.reason)
                    else -> return failed
                }
                sent += got
                progress(sent, source.size)
            }
        }
        if (!link.send(HMsg.BringEnd)) return failed
        // The TV checks it and merges it in before it answers.
        link.timeout(120_000)
        return when (val r = link.read()) {
            HMsg.Ok -> HandoffResult.Done()
            is HMsg.Denied -> HandoffResult.Failed(r.reason)
            else -> failed
        }
    }

    /**
     * The TV's side of [begin], from [them] ([fromTv]: the caller said it's a TV, which never brings its Prism). Nothing
     * reaches [local] but whole, checked bundles.
     */
    fun receive(link: HLink, begin: HMsg.BringBegin, local: HandoffLocal, them: String, fromTv: Boolean) {
        if (fromTv) { link.send(HMsg.Denied(tr(R.string.bring_from_a_phone))); return }
        if (begin.size > MAX_BYTES) { link.send(HMsg.Denied(tr(R.string.bring_too_big))); return }
        if (begin.size <= 0 || begin.chunks != chunksFor(begin.size) || LinkKeys.unhex(begin.sha256)?.size != 32) {
            link.send(HMsg.Denied(tr(R.string.both_devices_need_the_latest_prism))); return
        }
        local.bringStarting(them, begin.size)?.let { link.send(HMsg.Denied(it)); return }
        var ok = false
        val file = runCatching { local.bringScratch() }.getOrNull()
        try {
            if (file == null) { link.send(HMsg.Denied(tr(R.string.bring_failed))); return }
            val digest = MessageDigest.getInstance("SHA-256")
            var got = 0L
            link.deadline(TRANSFER_MS)
            link.send(HMsg.Ok)
            file.outputStream().buffered().use { out ->
                for (n in 0 until begin.chunks) {
                    // A dropped connection, a line that doesn't open, anything out of turn: the end of it, nothing kept.
                    val m = link.read() as? HMsg.BringChunk ?: return
                    if (m.n != n) return
                    val bytes = runCatching { Base64.getDecoder().decode(m.data) }.getOrNull() ?: return
                    if (bytes.size > CHUNK || got + bytes.size > begin.size) { link.send(HMsg.Denied(tr(R.string.bring_too_big))); return }
                    out.write(bytes)
                    digest.update(bytes)
                    got += bytes.size
                    local.bringProgress(them, got, begin.size)
                    if (!link.send(HMsg.BringGot(n))) return
                }
            }
            if (link.read() != HMsg.BringEnd) return
            if (got != begin.size || !LinkKeys.same(LinkKeys.hex(digest.digest()).toByteArray(), begin.sha256.lowercase().toByteArray())) {
                link.send(HMsg.Denied(tr(R.string.bring_didn_t_check_out)))
                return
            }
            val why = runCatching { local.bringArrived(file, them) }.getOrElse { tr(R.string.bring_failed) }
            ok = why == null
            link.send(why?.let { HMsg.Denied(it) } ?: HMsg.Ok)
        } finally {
            runCatching { file?.delete() }
            local.bringEnded(them, ok)
        }
    }
}

// ============================================================================ CastBodies.kt

/** Something the media server hands a renderer: its type, its length, and its bytes from any point (for Range requests). */
interface CastBody {
    val mime: String
    val length: Long
    /** Decoded on the phone rather than the file itself (DLNA's "converted" flag). */
    val converted: Boolean
    /** Writes bytes [start]..[end] (inclusive) to [out]. Throws when the other side goes. */
    fun write(start: Long, end: Long, out: OutputStream)
}

/** A cover or other small thing, all in memory. */
class BytesBody(override val mime: String, private val bytes: ByteArray) : CastBody {
    override val length get() = bytes.size.toLong()
    override val converted get() = false
    override fun write(start: Long, end: Long, out: OutputStream) = out.write(bytes, start.toInt(), (end - start + 1).toInt())
}

/** A file as it is (an MP3 or FLAC on the phone), read from wherever [open] puts it. */
class FileBody(override val mime: String, override val length: Long, private val open: (Long) -> InputStream) : CastBody {
    override val converted get() = false
    override fun write(start: Long, end: Long, out: OutputStream) {
        open(start).use { input ->
            val buf = ByteArray(64 * 1024)
            var left = end - start + 1
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
            // A file shorter than it said: the rest as silence-free zeros, so the length promised holds.
            if (left > 0) writeZeros(out, left)
        }
    }
}

/** Decoded audio, 16-bit stereo, a piece at a time from wherever it was started. */
interface PcmFrames : Closeable {
    /** The next piece (interleaved left/right), or null at the end of the song. */
    fun read(): ShortArray?
}

/**
 * A song decoded on the phone as plain PCM, which every renderer plays: WAV (a 44-byte header, then little-endian
 * samples) or L16 (big-endian samples, no header, DLNA's own LPCM). 16-bit stereo at [rate]. Its length is fixed up front
 * from the song's length ([frames]), so any byte can be asked for: the decoder is started at that byte's frame. If
 * the decoder runs out early the rest is silence; anything past the length is left out.
 */
class PcmBody(
    val rate: Int,
    val frames: Long,
    val wav: Boolean,
    /** How WAV is named to the renderer (the spelling it listed: audio/wav, audio/x-wav…). */
    wavMime: String = "audio/wav",
    /** Decoded frames starting at the frame asked for. */
    private val from: (Long) -> PcmFrames,
) : CastBody {
    private val header = if (wav) Wav.header(rate, 2, frames * 4) else ByteArray(0)
    override val mime = if (wav) wavMime else "audio/L16;rate=$rate;channels=2"
    override val length = header.size + frames * 4
    override val converted get() = true

    override fun write(start: Long, end: Long, out: OutputStream) {
        var pos = start
        if (pos < header.size) {
            val until = minOf(end + 1, header.size.toLong())
            out.write(header, pos.toInt(), (until - pos).toInt())
            pos = until
        }
        if (pos > end) return
        val dataStart = pos - header.size
        var left = end - pos + 1
        // A range starting mid-frame: the frame's first bytes are left out.
        var skip = (dataStart % 4).toInt()
        val bytes = ByteArray(PIECE_BYTES)
        fun emit(n: Int) {
            val drop = minOf(skip, n)
            skip -= drop
            val count = minOf((n - drop).toLong(), left).toInt()
            if (count > 0) { out.write(bytes, drop, count); left -= count }
        }
        from(dataStart / 4).use { pcm ->
            while (left > 0) {
                val piece = pcm.read() ?: break
                var n = 0
                for (s in piece) {
                    val v = s.toInt()
                    if (wav) { bytes[n++] = v.toByte(); bytes[n++] = (v shr 8).toByte() } else { bytes[n++] = (v shr 8).toByte(); bytes[n++] = v.toByte() }
                    if (n == bytes.size) { emit(n); n = 0; if (left <= 0) break }
                }
                if (n > 0 && left > 0) emit(n)
            }
        }
        if (left > 0) writeZeros(out, left)
    }

    private companion object { const val PIECE_BYTES = 32 * 1024 }
}

object Wav {
    /** A canonical 44-byte PCM WAV header for [dataBytes] of 16-bit audio. */
    fun header(rate: Int, channels: Int, dataBytes: Long): ByteArray {
        val data = dataBytes.coerceAtMost(0xFFFFFFFFL - 36)
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt((36 + data).toInt()).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
            .putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        b.put("data".toByteArray()).putInt(data.toInt())
        return b.array()
    }
}

internal fun writeZeros(out: OutputStream, count: Long) {
    val z = ByteArray(16 * 1024)
    var left = count
    while (left > 0) {
        val n = minOf(z.size.toLong(), left).toInt()
        out.write(z, 0, n)
        left -= n
    }
}

// ============================================================================ CastMisses.kt

/**
 * When a renderer counts as lost: [max] polls in a row with no answer. #239 (1.8.3): a poll that failed while Android
 * held Prism's network back (it had left the screen) says nothing about the speaker and isn't counted; before, ~28 s of
 * that ended a Sonos session that was playing fine.
 */
internal class CastMisses(private val max: Int) {
    var count = 0
        private set

    fun ok() { count = 0 }

    /** A poll went unanswered; true when the renderer is now taken as lost. */
    fun failed(blocked: Boolean): Boolean {
        if (blocked) return false
        return ++count >= max
    }
}

// ============================================================================ CastSource.kt

/**
 * A song's bytes as the player gets them (downloads, then the song cache, then the network), for the phone's own
 * decoder to read at any position. One connection is kept open and read on from; a jump elsewhere reopens it there.
 */
@OptIn(UnstableApi::class)
internal class SongBytes(private val factory: DataSource.Factory, private val id: String) : MediaDataSource() {
    private var source: DataSource? = null
    private var at = -1L
    private var size = -1L

    @Synchronized
    override fun getSize(): Long {
        if (size < 0 && source == null) runCatching { open(0) }
        return size
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (size in 0..position) return -1
        if (source == null || position != at) open(position)
        val n = source!!.read(buffer, offset, length)
        if (n == C.RESULT_END_OF_INPUT) return -1
        at += n
        return n
    }

    private fun open(position: Long) {
        closeSource()
        val s = factory.createDataSource()
        val n = s.open(DataSpec.Builder().setUri("prism://audio/$id").setKey(id).setPosition(position).build())
        if (size < 0 && n != C.LENGTH_UNSET.toLong()) size = position + n
        source = s
        at = position
    }

    private fun closeSource() {
        runCatching { source?.close() }
        source = null
    }

    @Synchronized
    override fun close() = closeSource()
}

/** What [CastDecoder.probe] found out: the decoder's real output rate and the song's length in frames at that rate. */
data class CastProbe(val rate: Int, val frames: Long)

/**
 * Decodes a song for casting as 16-bit stereo, with the phone's own decoders. [setSource] points a fresh extractor at
 * the song (each Range request gets its own decoder). At most a few run at once; a TV opening more waits its turn.
 */
class CastDecoder(private val setSource: (MediaExtractor) -> Unit) {
    /** The output rate (HE-AAC decodes to twice the rate its track says, so it's read off a decoded piece) and length. */
    fun probe(fallbackMs: Long): CastProbe {
        Frames(setSource, 0, 0).use { f ->
            f.read() // the first decoded piece settles the output format
            val rate = f.rate
            val us = f.durationUs.takeIf { it > 0 } ?: (fallbackMs * 1000)
            if (rate <= 0 || us <= 0) throw IOException(tr(R.string.couldn_t_read_the_song_s))
            return CastProbe(rate, us * rate / 1_000_000)
        }
    }

    /** Frames from [startFrame] at [rate] (the probed rate). */
    fun from(startFrame: Long, rate: Int): PcmFrames {
        if (!permits.tryAcquire(20, TimeUnit.SECONDS)) throw IOException(tr(R.string.too_many_decoders_at_once))
        return try {
            object : PcmFrames {
                val f = Frames(setSource, startFrame, rate)
                override fun read() = f.read()
                override fun close() { f.close(); permits.release() }
            }
        } catch (e: Exception) {
            permits.release()
            throw e
        }
    }

    private class Frames(setSource: (MediaExtractor) -> Unit, private val startFrame: Long, private var expectRate: Int) : PcmFrames {
        private val extractor = MediaExtractor()
        private val codec: MediaCodec
        private val info = MediaCodec.BufferInfo()
        private var inputDone = false
        private var outputDone = false
        private var channels: Int
        private var floatPcm = false
        var rate: Int
            private set
        val durationUs: Long
        /** Until the first frame at or after [startFrame] has gone out, pieces are lined up by their timestamps. */
        private var aligned = startFrame <= 0

        init {
            try {
                setSource(extractor)
                val track = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: throw IOException(tr(R.string.no_audio_in_the_song))
                extractor.selectTrack(track)
                val format = extractor.getTrackFormat(track)
                rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
                codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
                codec.configure(format, null, null, 0)
                codec.start()
                if (startFrame > 0 && expectRate > 0) {
                    // A little early: decoders need a moment of pre-roll after a jump (Opus 80 ms), and the timestamps
                    // then say where the frame asked for is.
                    val us = startFrame * 1_000_000 / expectRate
                    extractor.seekTo((us - PRE_ROLL_US).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }
            } catch (e: Exception) {
                runCatching { extractor.release() }
                throw e
            }
        }

        override fun read(): ShortArray? {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIdx >= 0 -> {
                        val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val piece = take(outIdx)
                        if (end) outputDone = true
                        if (piece != null && piece.isNotEmpty()) return piece
                    }
                }
            }
            return null
        }

        private fun take(outIdx: Int): ShortArray? {
            val out = codec.getOutputBuffer(outIdx)!!.order(ByteOrder.nativeOrder())
            out.position(info.offset); out.limit(info.offset + info.size)
            val ch = channels.coerceAtLeast(1)
            val frames = (if (floatPcm) info.size / 4 else info.size / 2) / ch
            var skip = 0
            if (!aligned) {
                val r = if (expectRate > 0) expectRate else rate
                val first = (info.presentationTimeUs * r + 500_000) / 1_000_000
                val wanted = startFrame - first
                if (wanted >= frames) { codec.releaseOutputBuffer(outIdx, false); return null }
                skip = wanted.coerceAtLeast(0).toInt()
                aligned = true
            }
            val pcm = ShortArray((frames - skip) * 2)
            var at = 0
            for (f in 0 until frames) {
                var l = 0; var rr = 0
                for (c in 0 until ch) {
                    val v = if (floatPcm) (out.float.coerceIn(-1f, 1f) * 32767f).toInt() else out.short.toInt()
                    if (c == 0) l = v else if (c == 1) rr = v
                }
                if (f < skip) continue
                pcm[at++] = l.toShort()
                pcm[at++] = (if (ch == 1) l else rr).toShort()
            }
            codec.releaseOutputBuffer(outIdx, false)
            return pcm
        }

        override fun close() {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
        }
    }

    companion object {
        private const val PRE_ROLL_US = 150_000L
        private val permits = Semaphore(4)

        /** The decoder for a song file on the phone. */
        fun forUri(context: Context, uri: android.net.Uri) = CastDecoder { it.setDataSource(context, uri, null) }

        /** The decoder for a YouTube song, read through [factory] (downloads, song cache, network). */
        @OptIn(UnstableApi::class)
        fun forSong(factory: DataSource.Factory, id: String) = CastDecoder { it.setDataSource(SongBytes(factory, id)) }
    }
}

// ============================================================================ Discovery.kt

/** SSDP searches for renderers (the same on the phone and in tests, which point [to] at a pretend one). */
object SsdpSearch {
    /**
     * Asks for MediaRenderers and Sonos speakers (three times, as UDP can drop a packet) and passes every answer that's about one to
     * [onFound] for [windowMs]. Blocking.
     */
    fun run(
        windowMs: Long,
        to: InetSocketAddress = InetSocketAddress(Ssdp.ADDRESS, Ssdp.PORT),
        stop: () -> Boolean = { false },
        onFound: (SsdpMessage, InetAddress) -> Unit,
    ) {
        DatagramSocket().use { s ->
            s.soTimeout = 300
            val until = System.currentTimeMillis() + windowMs
            val buf = ByteArray(8 * 1024)
            var rounds = 0
            var nextSend = 0L
            while (System.currentTimeMillis() < until && !stop()) {
                if (rounds < 3 && System.currentTimeMillis() >= nextSend) {
                    for (t in listOf(Ssdp.RENDERER, Ssdp.AV_TRANSPORT, Ssdp.ZONE_PLAYER)) {
                        val b = Ssdp.search(t).toByteArray()
                        runCatching { s.send(DatagramPacket(b, b.size, to)) }
                    }
                    rounds++
                    nextSend = System.currentTimeMillis() + 350
                }
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                val m = SsdpMessage.parse(String(p.data, 0, p.length, Charsets.UTF_8)) ?: continue
                if (Ssdp.isRenderer(m) && Ssdp.speaksForItself(m, p.address)) onFound(m, p.address)
            }
        }
    }
}

object Describe {
    /** Whether [location] is on the local network, by address (names aren't looked up: a renderer gives its address). */
    fun isLocalLink(location: String): Boolean = runCatching {
        val u = URI(location)
        if (u.scheme?.lowercase() != "http") return@runCatching false
        val host = u.host?.removePrefix("[")?.removeSuffix("]") ?: return@runCatching false
        val literal = host.contains(':') || host.split('.').let { p -> p.size == 4 && p.all { it.toIntOrNull() in 0..255 } }
        literal && Lan.isLocal(InetAddress.getByName(host))
    }.getOrDefault(false)

    /**
     * The renderer a description at [location] describes, or null (not on the local network, not a renderer, no answer).
     * [problem] hears why, for diagnostics: a speaker that answers the search and then isn't listed is otherwise silent.
     */
    fun fetch(http: OkHttpClient, location: String, problem: (String) -> Unit = {}): Renderer? {
        if (!isLocalLink(location)) { problem("not on the local network: $location"); return null }
        val client = with(LanHttp) { http.newBuilder().lanFirst() }.connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build()
        val text = runCatching {
            client.newCall(Request.Builder().url(location).header("User-Agent", "Android UPnP/1.1 Prism/1.7").build()).execute().use { r ->
                if (!r.isSuccessful) { problem("HTTP ${r.code} from $location"); null } else r.body?.byteStream()?.use { s -> s.readNBytesCompat(512 * 1024) }?.toString(Charsets.UTF_8)
            }
        }.onFailure { problem("couldn't read $location: $it") }.getOrNull() ?: return null
        return Description.parse(text, location).also { if (it == null) problem("$location doesn't describe something that plays") }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

// ============================================================================ HandoffProtocol.kt

/**
 * What's playing, as it moves from one Prism to another: the whole queue, the song it's on and where, play order
 * (shuffled or not) and repeat. [order] lists queue indices in the order they play (empty when not shuffled).
 */
@Serializable
data class HandoffSnapshot(
    val songs: List<Song>,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
    val shuffle: Boolean = false,
    val order: List<Int> = emptyList(),
    val repeat: Int = 0,
    val title: String = "",
    /** Songs the sender left out before sending (files on it: their names never leave it). */
    val left: Int = 0,
) {
    /**
     * Made safe to play here: only YouTube songs ([fromPeer]; files on the other phone can't come along), with the
     * index and play order moved to match. Null when there's nothing left, or the song playing was one that can't come.
     */
    fun cleaned(): HandoffSnapshot? {
        val keep = songs.mapIndexedNotNull { i, s -> s.fromPeer()?.let { i to it } }.take(MAX_SONGS)
        val newIndex = HashMap<Int, Int>()
        keep.forEachIndexed { n, (old, _) -> newIndex[old] = n }
        val at = newIndex[index] ?: return null
        val playOrder = if (shuffle) order.mapNotNull { newIndex[it] }.distinct() else emptyList()
        // The order has to cover the whole queue exactly once; if it doesn't (an older Prism, a bad message), queue order.
        val orderOk = playOrder.size == keep.size
        return copy(
            songs = keep.map { it.second },
            index = at,
            positionMs = positionMs.coerceAtLeast(0),
            shuffle = shuffle && orderOk,
            order = if (shuffle && orderOk) playOrder else emptyList(),
            repeat = repeat.coerceIn(0, 2),
            title = title.take(200),
        )
    }

    /** How many songs the queue had that couldn't come (files on the other phone). */
    fun leftOut(cleaned: HandoffSnapshot): Int = songs.size - cleaned.songs.size + left.coerceIn(0, 100_000)

    companion object { const val MAX_SONGS = 2_000 }
}

/** What a TV is playing, for a phone being its remote. */
@Serializable
data class RemoteNow(
    val title: String,
    val artist: String,
    val thumbnail: String? = null,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    /** The TV's volume, 0–100. */
    val volume: Int = 0,
)

/** The phone-as-remote's buttons. */
enum class RemoteKey { TOGGLE, PLAY, PAUSE, NEXT, PREVIOUS, SEEK_TO, SEEK_BY, VOLUME_UP, VOLUME_DOWN }

/**
 * Playing on a Prism TV from the phone (1.8.0), what the phone sends: the songs around the one playing in play order
 * ([songs]: the one before, then [index], the one playing, then what plays next), whether it plays, and a place to go to
 * ([seekTo], -1: none). [index] is -1 when the song playing can't go to the TV (a file on the phone). [seq] counts up.
 */
@Serializable
data class FollowState(
    val songs: List<Song>,
    val index: Int,
    val playing: Boolean,
    val seekTo: Long = -1,
    val seq: Long = 0,
    val repeatOne: Boolean = false,
    val title: String = "",
    /**
     * The last of the TV's own [TvAct]s ([TvAct.n]) the phone had taken in when it sent this: one sent before the
     * TV's latest act is out of date and the TV doesn't take it.
     */
    val acts: Long = 0,
)

/** What the TV says back, about once a second: the song it's on and where, as of when it sent it. */
@Serializable
data class TvWhere(
    val songId: String?,
    val positionMs: Long,
    val playing: Boolean,
    val buffering: Boolean = false,
    val durationMs: Long = 0,
    /** The TV's volume, 0–100. */
    val volume: Int = 0,
    /** The last [FollowState.seq] it has taken in. */
    val seq: Long = 0,
)

/**
 * Something done on the TV itself (its remote, its own player, its queue), for the phone to do too: [kind] is one of
 * [PLAY], [PAUSE], [SEEK] ([positionMs]), [PICK] (the song at [index] of the last [FollowState.songs], [songId]) or
 * [REPLACE] (the TV started a queue of its own: [songs] from [index] at [positionMs]).
 */
@Serializable
data class TvAct(
    val kind: String,
    val positionMs: Long = 0,
    val index: Int = -1,
    val songId: String? = null,
    val songs: List<Song> = emptyList(),
    /** Counts the TV's acts up from 1, for the phone to say which it has taken in ([FollowState.acts]). */
    val n: Long = 0,
) {
    companion object {
        const val PLAY = "play"
        const val PAUSE = "pause"
        const val SEEK = "seek"
        const val PICK = "pick"
        const val REPLACE = "replace"
    }
}

/**
 * One message per line between two Prisms ([Handoff]). Version 2 (1.8.0): the hello and challenge carry fresh X25519
 * keys; after pairing or proving the pairing, every line is sealed ([SealedChannel]).
 */
@Serializable
sealed class HMsg {
    @Serializable @SerialName("hello")
    data class Hello(val name: String, val device: String, val version: Int = Handoff.VERSION, val key: String = "", val nonce: String = "", val tv: Boolean = false) : HMsg()

    /** The receiving side's answer: who it is, its own fresh key and number. */
    @Serializable @SerialName("challenge")
    data class Challenge(val name: String, val device: String, val nonce: String, val key: String = "", val tv: Boolean = false) : HMsg()

    /** The caller's proof that it holds the pairing's key, for this connection. */
    @Serializable @SerialName("auth")
    data class Auth(val mac: String) : HMsg()

    /** The receiving side's proof back (both prove it: neither can be stood in for). */
    @Serializable @SerialName("auth_ok")
    data class AuthOk(val mac: String) : HMsg()

    @Serializable @SerialName("pair_request")
    data object PairRequest : HMsg()

    /** The receiving side is showing a code: type it on the caller. */
    @Serializable @SerialName("enter_code")
    data object EnterCode : HMsg()

    /** One round of confirming the code: a commitment to a fresh number and one of the code's bits ([Passkey]). */
    @Serializable @SerialName("commit")
    data class Commit(val c: String) : HMsg()

    /** The number behind the last commitment. */
    @Serializable @SerialName("reveal")
    data class Reveal(val n: String) : HMsg()

    /** All twenty rounds held: paired (each side works out the key itself; it's never sent). */
    @Serializable @SerialName("paired")
    data object Paired : HMsg()

    @Serializable @SerialName("ok")
    data object Ok : HMsg()

    @Serializable @SerialName("denied")
    data class Denied(val reason: String, val unpaired: Boolean = false) : HMsg()

    /** Play this here (the caller stops once it's going). */
    @Serializable @SerialName("move")
    data class Move(val snapshot: HandoffSnapshot) : HMsg()

    /** Send me what you're playing (and stop once I've got it). */
    @Serializable @SerialName("pull")
    data object Pull : HMsg()

    @Serializable @SerialName("snapshot")
    data class Snap(val snapshot: HandoffSnapshot) : HMsg()

    /** It's playing on this side now: the other side can stop. */
    @Serializable @SerialName("moved")
    data object Moved : HMsg()

    /** A remote's button ([value]: the place for SEEK_TO, the jump for SEEK_BY, in ms). */
    @Serializable @SerialName("remote")
    data class Remote(val key: RemoteKey, val value: Long = 0) : HMsg()

    /** What are you playing? */
    @Serializable @SerialName("now")
    data object Now : HMsg()

    @Serializable @SerialName("now_is")
    data class NowIs(val now: RemoteNow?) : HMsg()

    /** Songs for the other side's queue: next, or at the end. */
    @Serializable @SerialName("add")
    data class Add(val songs: List<Song>, val next: Boolean) : HMsg()

    /** The phone's YouTube Music sign-in, for the TV (sent only after the listener said so on the phone). */
    @Serializable @SerialName("sign_in")
    data class SignIn(val values: Map<String, String>, val account: String) : HMsg()

    /** A Look, as its code, to use on the other side. */
    @Serializable @SerialName("look")
    data class Look(val code: String) : HMsg()

    /**
     * "Bring your Prism" (1.8.0): a phone's listening, likes and Prism playlists for a TV ([BringTransfer]), [size]
     * bytes in [chunks] chunks, whose SHA-256 is [sha256]. The TV answers Ok (send them) or Denied.
     */
    @Serializable @SerialName("bring_begin")
    data class BringBegin(val size: Long, val sha256: String, val chunks: Int) : HMsg()

    /** Chunk [n] (from 0), in Base64. */
    @Serializable @SerialName("bring_chunk")
    data class BringChunk(val n: Int, val data: String) : HMsg()

    /** The TV has chunk [n]. */
    @Serializable @SerialName("bring_got")
    data class BringGot(val n: Int) : HMsg()

    /** Every chunk sent: the TV checks the whole and merges it in, then answers Ok or Denied. */
    @Serializable @SerialName("bring_end")
    data object BringEnd : HMsg()

    /**
     * Phone → TV (1.8.0): play along with this phone, as a speaker it casts to; the TV answers Ok (or Denied) and the
     * connection stays open for the whole time, both ways ([FollowNow], [Where], [Act], [Volume], [FollowEnd]).
     */
    @Serializable @SerialName("follow_start")
    data class FollowStart(val state: FollowState) : HMsg()

    /** Phone → TV: what plays now. */
    @Serializable @SerialName("follow")
    data class FollowNow(val state: FollowState) : HMsg()

    /** TV → phone: where it is. */
    @Serializable @SerialName("where")
    data class Where(val at: TvWhere) : HMsg()

    /** TV → phone: something done on the TV. */
    @Serializable @SerialName("act")
    data class Act(val act: TvAct) : HMsg()

    /** Phone → TV: its volume, 0–100. */
    @Serializable @SerialName("volume")
    data class Volume(val level: Int) : HMsg()

    /** Either way: playing along is over ([back]: the music goes back to the phone). */
    @Serializable @SerialName("follow_end")
    data class FollowEnd(val back: Boolean = false) : HMsg()
}

object HWire {
    val json = Json { classDiscriminator = "t"; ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(m: HMsg): String = json.encodeToString(HMsg.serializer(), m)
    fun decode(line: String): HMsg? = runCatching { json.decodeFromString(HMsg.serializer(), line) }.getOrNull()
}

/**
 * A connection between two Prisms: [send] and [read] one message per line. Once [channel] is set every line is sealed
 * ("e:" and the sealed message in Base64); after that a line that isn't, or doesn't open, ends the connection. Before
 * it, lines are short handshake messages: a longer one, or one that isn't a message, ends the connection too.
 */
class HLink(private val socket: Socket) : Closeable {
    private val reader = com.prism.music.playback.together.LineReader(socket.getInputStream().buffered(), PLAIN_MAX_LINE).apply { endOnTooLong = true }
    private val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)

    /** Sealed lines carry whole queues (2,000 songs, in Base64): longer ones than the handshake's. */
    @Volatile var channel: SealedChannel? = null
        set(value) {
            field = value
            reader.max = if (value != null) SEALED_MAX_LINE else PLAIN_MAX_LINE
        }

    val remote: String get() = socket.inetAddress?.hostAddress ?: "?"

    fun timeout(ms: Int) { runCatching { socket.soTimeout = ms } }

    @Volatile private var closer: java.util.concurrent.ScheduledFuture<*>? = null

    /**
     * Closes the connection [ms] from now whatever it's doing (a read trickled a byte at a time never times out on its
     * own); replaces the last deadline. 0: none.
     */
    fun deadline(ms: Long) {
        closer?.cancel(false)
        closer = if (ms > 0) DEADLINES.schedule({ close() }, ms, java.util.concurrent.TimeUnit.MILLISECONDS) else null
    }

    fun send(m: HMsg): Boolean = synchronized(writer) {
        val text = HWire.encode(m)
        val line = channel?.let { "e:" + java.util.Base64.getEncoder().encodeToString(it.seal(text.toByteArray())) } ?: text
        runCatching { writer.write(line); writer.write("\n"); writer.flush() }.isSuccess
    }

    /** The next message it understands; null once the connection's gone (or the wait ran out, or a sealed line failed). */
    fun read(): HMsg? {
        while (true) {
            val line = runCatching { reader.readLine() }.getOrNull() ?: return null
            if (line.isBlank()) continue
            val ch = channel ?: return HWire.decode(line)
            if (!line.startsWith("e:")) return null
            val plain = runCatching { java.util.Base64.getDecoder().decode(line.substring(2)) }.getOrNull()?.let(ch::open) ?: return null
            return HWire.decode(plain.decodeToString())
        }
    }

    override fun close() {
        closer?.cancel(false)
        runCatching { socket.close() }
    }

    companion object {
        /** The handshake's lines (keys, numbers, names) are well under this. */
        const val PLAIN_MAX_LINE = 16 * 1024
        const val SEALED_MAX_LINE = 4 * 1024 * 1024
        private val DEADLINES = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "handoff-deadlines").apply { isDaemon = true }
        }
    }
}

object HandoffKeys {
    private val random = SecureRandom()

    fun newCode(): String = (100_000 + random.nextInt(900_000)).toString()
}

/**
 * A TV's pairing code (1.8.0): there only while its pairing screen is open ([open]). Each failed try tells a caller a
 * bit or two of the code, so a new one comes after every try ([ended]); once a phone has paired there is none.
 */
class PairingCode(private val newCode: () -> String = HandoffKeys::newCode) {
    private val _value = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** The code in force (shown on the TV and in its QR code), or null when it isn't taking pairings. */
    val value: kotlinx.coroutines.flow.StateFlow<String?> = _value

    @Synchronized fun open(): String = newCode().also { _value.value = it }
    @Synchronized fun close() { _value.value = null }

    /**
     * A try with [code] is over ([matched]: all its rounds held). True when it may pair: [code] is still in force (a try
     * that outlived its code, while another failed, gets nowhere either).
     */
    @Synchronized fun ended(code: String, matched: Boolean): Boolean {
        val inForce = _value.value == code
        if (inForce) _value.value = if (matched) null else newCode()
        return matched && inForce
    }
}

/**
 * Serves accepted connections ([serve], blocking) on threads of its own, so a slow or junk one never holds up the
 * app's other work: [max] at a time and [perAddress] from one address; more are closed at once.
 */
class LinkGate(private val max: Int, private val perAddress: Int, private val serve: (Socket) -> Unit) {
    private val threads = java.util.concurrent.ThreadPoolExecutor(
        0, max, 30, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.SynchronousQueue(),
    ) { r -> Thread(r, "handoff-link").apply { isDaemon = true } }
    private val from = HashMap<String, Int>()

    /** Serves [s], or closes it (too many already); whether it's served. */
    fun take(s: Socket): Boolean {
        val who = s.inetAddress?.hostAddress ?: "?"
        val ok = synchronized(from) {
            val n = from[who] ?: 0
            (n < perAddress).also { if (it) from[who] = n + 1 }
        }
        if (!ok) { runCatching { s.close() }; return false }
        val done = { synchronized(from) { val n = (from[who] ?: 1) - 1; if (n <= 0) from.remove(who) else from[who] = n } }
        return try {
            threads.execute { try { serve(s) } finally { runCatching { s.close() }; done() } }
            true
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            runCatching { s.close() }
            done()
            false
        }
    }
}

// ============================================================================ LinkReach.kt

/**
 * Reaching another Prism on the Wi-Fi (1.8.1, Reddit: a phone listed "Dr.'s Google TV Streamer", said "One moment…",
 * then "Couldn't reach … Is Prism open there, on the same Wi-Fi?"). A Prism found on the Wi-Fi can answer on several
 * addresses (IPv4 and IPv6, its Wi-Fi and its Ethernet, a TV's Thread radio), and the phone kept just one: the first
 * IPv4 address, or on Android 13 and older the one address Android's lookup gave, often an IPv6 link-local one that can't
 * be connected to as it came. Now every address is kept, the likeliest first, and each is tried in turn; and when none
 * answers, the listener is told what actually went wrong.
 */
object LinkReach {
    /** How long one address gets to answer (a TV on the same Wi-Fi answers in milliseconds). */
    const val CONNECT_MS = 3_000
    /** Addresses tried at most, from one lookup. */
    const val MOST = 5

    /** How an address didn't answer. */
    enum class Failure {
        /** Something answered there, but nothing listens on Prism's port: Prism isn't open (or not taking connections). */
        REFUSED,
        /** Nothing came back in time (the device is asleep or gone, or the Wi-Fi keeps devices apart). */
        TIMEOUT,
        /** The device couldn't be found on the network the address belongs to (gone, or the Wi-Fi keeps devices apart). */
        NO_HOST,
        /** This phone has no network the address belongs to (an IPv6 address, another network's). */
        NO_NETWORK,
        OTHER,
    }

    fun failure(t: Throwable): Failure {
        val m = t.message.orEmpty()
        return when {
            t is SocketTimeoutException || "ETIMEDOUT" in m -> Failure.TIMEOUT
            "ECONNREFUSED" in m -> Failure.REFUSED
            "ENETUNREACH" in m || "EADDRNOTAVAIL" in m || "EINVAL" in m -> Failure.NO_NETWORK
            t is NoRouteToHostException || "EHOSTUNREACH" in m -> Failure.NO_HOST
            t is ConnectException -> Failure.OTHER
            else -> Failure.OTHER
        }
    }

    /**
     * The addresses to try for a Prism, the likeliest first: an IPv4 address on this phone's own network, any other
     * private IPv4 one, IPv6 ones (unique-local or global), then the rest, IPv6 link-local last (given this phone's Wi-Fi
     * as their scope, [scoped], without which they can't be connected to). [resolved]: what the lookup gave;
     * [advertised]: the IPv4 addresses the Prism itself says it has (its "a" attribute, for phones whose lookup gives
     * only one, IPv6, address); [own]: this phone's addresses and prefix lengths.
     */
    fun order(
        resolved: List<InetAddress>,
        advertised: List<String>,
        own: List<Pair<InetAddress, Int>>,
        scoped: (Inet6Address) -> InetAddress = { it },
    ): List<String> {
        val all = (resolved + advertised.mapNotNull { literal(it) }).map { a ->
            if (a is Inet6Address && a.isLinkLocalAddress && a.scopeId == 0 && a.scopedInterface == null) scoped(a) else a
        }
        return all.filterNot { it.isLoopbackAddress || it.isAnyLocalAddress || it.isMulticastAddress }
            .sortedBy { rank(it, own) }
            .mapNotNull { it.hostAddress }
            .distinct()
            .take(MOST)
    }

    private fun rank(a: InetAddress, own: List<Pair<InetAddress, Int>>): Int = when {
        a is Inet4Address && Lan.sameNetwork(a, own) -> 0
        a is Inet4Address && a.isSiteLocalAddress -> 1
        a is Inet6Address && !a.isLinkLocalAddress -> 2
        a is Inet4Address -> 3
        else -> 4
    }

    /** An IPv4 address written out ("192.168.1.20"), never a name to look up; null otherwise. */
    fun literal(s: String): InetAddress? {
        val parts = s.trim().split('.')
        if (parts.size != 4 || parts.any { p -> p.isEmpty() || p.length > 3 || p.any { !it.isDigit() } || p.toInt() > 255 }) return null
        return runCatching { InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray()) }.getOrNull()
    }

    /** What the listener is told when none of a Prism's addresses ([failures], one each) answered: what went wrong. */
    fun why(name: String, failures: List<Failure>): String = when {
        failures.isEmpty() -> tr(R.string.couldn_t_reach_is_prism_open, name)
        // Something there said no: the TV's own system answered, Prism didn't.
        Failure.REFUSED in failures -> tr(R.string.link_refused, name)
        failures.all { it == Failure.NO_NETWORK } -> tr(R.string.link_other_network, name)
        // Found on this Wi-Fi a moment ago, yet nothing answers: asleep or closed, or a Wi-Fi that keeps devices apart.
        failures.any { it == Failure.TIMEOUT || it == Failure.NO_HOST } -> tr(R.string.link_no_answer, name)
        else -> tr(R.string.couldn_t_reach_is_prism_open, name)
    }
}
