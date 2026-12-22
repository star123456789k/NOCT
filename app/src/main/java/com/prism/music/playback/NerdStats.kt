package com.prism.music.playback

/** Snapshot shown in the "Stats for nerds" overlay. */
data class NerdStats(
    val videoId: String = "",
    val source: String = "—",            // Downloaded / Cached / Streaming
    val itag: Int = 0,
    val container: String = "",
    val codec: String = "",
    val decoder: String = "",
    val streamBitrateKbps: Int = 0,
    val sampleRate: Int = 0,
    /** Bits per sample of uncompressed (PCM) input such as WAV; 0 when it's compressed or not known. */
    val bitDepth: Int = 0,
    val channels: Int = 0,
    val contentLength: Long = 0,
    val client: String = "",
    val outputEncoding: String = "",
    val outputSampleRate: Int = 0,
    val offload: Boolean = false,
    val bandwidthKbps: Long = 0,
    val bufferMs: Long = 0,
    /** The song's loudness: measured (LUFS) when [loudnessMeasured], else YouTube's figure (dB from its reference). */
    val loudnessDb: Double? = null,
    val loudnessMeasured: Boolean = false,
    val normalizationGainDb: Float = 0f,
    val audioSessionId: Int = 0,
    val outputDevice: String = "",
    val effects: String = "",
    val videoResolution: String = "",
    val videoCodec: String = "",
    val droppedFrames: Int = 0,
    val underruns: Int = 0,
    /** The format ("ALAC") of this song's file on the phone that this phone couldn't decode, so its stream plays; blank when none. */
    val undecodedFile: String = "",
)

/** A music file's format by its MIME type, as people know it: "audio/x-wav" → "WAV", "audio/mpeg" → "MP3". */
fun fileFormatName(mime: String): String {
    val sub = mime.substringAfter('/').removePrefix("x-").lowercase()
    return when {
        sub == "wav" || sub == "wave" || sub == "vnd.wave" -> "WAV"
        sub.startsWith("aif") -> "AIFF"
        sub == "mpeg" || sub == "mp3" -> "MP3"
        sub == "mp4" || sub == "m4a" || sub == "aac" -> "AAC"
        sub == "ogg" || sub == "vorbis" -> "Ogg"
        sub == "matroska" || sub == "mka" -> "MKA"
        else -> sub.uppercase()
    }
}

/**
 * Extracts bit depth from FLAC STREAMINFO or ALAC magic cookie initialization data when Media3
 * leaves [androidx.media3.common.Format.pcmEncoding] unset (e.g. MP4/MKA-wrapped lossless files).
 */
internal fun inferBitDepthFromInitData(mimeOrCodec: String, initData: List<ByteArray>): Int {
    if (initData.isEmpty()) return 0
    val lower = mimeOrCodec.lowercase(java.util.Locale.ROOT)
    if (lower.contains("flac")) {
        for (buf in initData) {
            val base = when {
                buf.size >= 42 && buf[0] == 'f'.code.toByte() && buf[1] == 'L'.code.toByte() &&
                    buf[2] == 'a'.code.toByte() && buf[3] == 'C'.code.toByte() -> 8
                buf.size == 34 -> 0
                else -> -1
            }
            if (base >= 0 && buf.size >= base + 14) {
                val bps = (((buf[base + 12].toInt() and 0x01) shl 4) or ((buf[base + 13].toInt() and 0xF0) ushr 4)) + 1
                if (bps in 8..32) return bps
            }
        }
    }
    if (lower.contains("alac")) {
        for (buf in initData) {
            val configOffset = when {
                buf.size >= 36 && buf[4] == 'a'.code.toByte() && buf[5] == 'l'.code.toByte() &&
                    buf[6] == 'a'.code.toByte() && buf[7] == 'c'.code.toByte() -> 12
                buf.size == 28 -> 4
                buf.size == 24 -> 0
                else -> -1
            }
            if (configOffset >= 0 && buf.size >= configOffset + 6) {
                val compatibleVersion = buf[configOffset + 4].toInt() and 0xFF
                val bps = buf[configOffset + 5].toInt() and 0xFF
                if (compatibleVersion == 0 && bps in setOf(16, 20, 24, 32)) return bps
            }
        }
    }
    return 0
}
