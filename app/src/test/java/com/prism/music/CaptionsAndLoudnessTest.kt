package com.prism.music

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.prism.music.data.lyrics.Ttml
import com.prism.music.data.lyrics.WordTiming
import com.prism.music.data.lyrics.YouTubeCaptions
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.playback.NormalizerProcessor
import com.prism.music.playback.RawLoudnessMeterProcessor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class CaptionsAndLoudnessTest {

    private fun testSong(title: String, artist: String) = Song(
        id = "dQw4w9WgXcQ",
        title = title,
        artists = listOf(ArtistRef(name = artist)),
        album = null,
        durationSec = 210,
        thumbnail = null,
    )

    @Test
    fun extractAndSelectTracks_skipsAsrAndPrefersOriginalLanguage() {
        val playerJson = Json.parseToJsonElement(
            """
            {
              "captions": {
                "playerCaptionsTracklistRenderer": {
                  "captionTracks": [
                    {
                      "baseUrl": "https://www.youtube.com/api/timedtext?v=test&lang=ja&kind=asr",
                      "name": { "simpleText": "Japanese (auto-generated)" },
                      "vssId": "a.ja",
                      "languageCode": "ja",
                      "kind": "asr"
                    },
                    {
                      "baseUrl": "https://www.youtube.com/api/timedtext?v=test&lang=ko",
                      "name": { "simpleText": "Korean" },
                      "vssId": ".ko",
                      "languageCode": "ko"
                    },
                    {
                      "baseUrl": "https://www.youtube.com/api/timedtext?v=test&lang=ja",
                      "name": { "simpleText": "Japanese" },
                      "vssId": ".ja",
                      "languageCode": "ja"
                    }
                  ],
                  "audioTracks": [
                    { "defaultCaptionTrackIndex": 2 }
                  ]
                }
              }
            }
            """.trimIndent(),
        ).jsonObject

        val tracks = YouTubeCaptions.extractTracks(playerJson)
        assertEquals(3, tracks.size)
        assertTrue(tracks[0].isAsr)
        assertFalse(tracks[1].isAsr)
        assertTrue(tracks[2].isDefaultAudioTrack)

        val selected = YouTubeCaptions.selectTracks(tracks, testSong("夜に駆ける", "YOASOBI"))
        assertEquals(2, selected.size)
        assertTrue(selected.none { it.isAsr })
        assertEquals("ja", selected.first().languageCode)
    }

    @Test
    fun parseJson3ToTtml_createsKaraokeWordTimedLyricsAndSkipsNonLyrics() {
        val json3 = """
            {
              "events": [
                {
                  "tStartMs": 1000,
                  "dDurationMs": 2000,
                  "segs": [ { "utf8": "[Music]" } ]
                },
                {
                  "tStartMs": 5000,
                  "dDurationMs": 3200,
                  "segs": [
                    { "utf8": "♪ Never " },
                    { "utf8": "gonna ", "tOffsetMs": 700 },
                    { "utf8": "give ", "tOffsetMs": 1400 },
                    { "utf8": "you ", "tOffsetMs": 2000 },
                    { "utf8": "up ♪", "tOffsetMs": 2500 }
                  ]
                },
                {
                  "tStartMs": 9000,
                  "dDurationMs": 2800,
                  "segs": [
                    { "utf8": "Never gonna let you down" }
                  ]
                },
                {
                  "tStartMs": 12500,
                  "dDurationMs": 2500,
                  "segs": [
                    { "utf8": "Never gonna run around and desert you" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val ttml = YouTubeCaptions.parseJson3ToTtml(json3)
        assertNotNull(ttml)
        assertTrue(ttml!!.contains("itunes:timing=\"Word\""))

        val parsed = Ttml.parse(ttml)
        val checked = WordTiming.checked(parsed)
        assertTrue("Expected word-synced karaoke lyrics", checked.any { it.isWordSynced })
        val lyricLines = checked.filter { !it.isGap }
        assertEquals(3, lyricLines.size)
        assertEquals("Never gonna give you up", lyricLines[0].text)
        assertEquals(5000L, lyricLines[0].timeMs)
        assertTrue(lyricLines[0].words.size >= 5)
        // Second line had no per-word offsets, so karaoke words should be synthesized
        assertEquals("Never gonna let you down", lyricLines[1].text)
        assertEquals(5, lyricLines[1].words.size)
        assertTrue(lyricLines[1].words.first().startMs < lyricLines[1].words.last().startMs)
    }

    @Test
    fun parseXmlToTtml_convertsTimedTextXmlToWordTimedKaraoke() {
        val xml = """
            <?xml version="1.0" encoding="utf-8" ?>
            <transcript>
              <text start="0.5" dur="2.0">[간주]</text>
              <text start="4.0" dur="3.0">沈むように溶けてゆくように</text>
              <text start="7.5" dur="3.2">二人だけの空が広がる夜に</text>
              <text start="11.2" dur="2.6">さよならだけだった</text>
            </transcript>
        """.trimIndent()

        val ttml = YouTubeCaptions.parseXmlToTtml(xml)
        assertNotNull(ttml)
        val parsed = Ttml.parse(ttml!!)
        val checked = WordTiming.checked(parsed)
        assertTrue(checked.any { it.isWordSynced })
        val lyricLines = checked.filter { !it.isGap }
        assertEquals(3, lyricLines.size)
        assertEquals(4000L, lyricLines[0].timeMs)
        assertTrue("Expected synthesized CJK karaoke spans", lyricLines[0].words.size >= 3)
    }

    @Test
    fun ttmlAndXmlParsers_handleLargeLongFormCaptionsLinearlyAndPreserveDuetAndBackground() {
        // Simulates a ~1 hour YouTube ASR auto-caption transcript (2,500 cues + word spans ≈ 1+ MB)
        // which previously triggered O(N * L) ICU MatcherNative copies via Kotlin Regex.findAll().toList().
        val cueCount = 2_500
        val ttmlSb = StringBuilder(cueCount * 320)
        ttmlSb.append("""<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" itunes:timing="Word"><body><div>""")
        for (i in 0 until cueCount) {
            val s0 = i * 2
            val s1 = s0 + 1
            val s2 = s0 + 2
            val agent = if (i % 2 == 0) "v1" else "v2"
            ttmlSb.append("<p begin=\"").append(s0).append(".000s\" end=\"").append(s2)
                .append(".000s\" ttm:agent=\"").append(agent).append("\">")
                .append("<span begin=\"").append(s0).append(".000s\" end=\"").append(s1).append(".000s\">사회초년생</span> ")
                .append("<span begin=\"").append(s1).append(".000s\" end=\"").append(s2).append(".000s\">매너#").append(i).append("</span>")
            if (i == 0) {
                ttmlSb.append("<span ttm:role=\"x-bg\"><span begin=\"0.500s\" end=\"1.500s\">(배경)</span></span>")
            }
            ttmlSb.append("</p>\n")
        }
        ttmlSb.append("</div></body></tt>")

        val parsed = Ttml.parse(ttmlSb.toString())
        val lines = parsed.filter { !it.isGap }
        assertEquals(cueCount, lines.size)
        assertEquals("사회초년생 매너#0", lines[0].text)
        assertEquals(false, lines[0].alignEnd)
        assertEquals(true, lines[1].alignEnd)
        assertEquals(2, lines[0].words.size)
        assertEquals(1, lines[0].background.size)
        assertEquals("(배경)", lines[0].background[0].text)
        assertEquals("사회초년생 매너#${cueCount - 1}", lines.last().text)

        // Also verify srv3 XML parser handles large transcripts cleanly.
        val srv3Sb = StringBuilder(cueCount * 120)
        srv3Sb.append("<timedtext format=\"3\"><body>")
        for (i in 0 until 1_500) {
            srv3Sb.append("<p t=\"").append(i * 2000).append("\" d=\"1800\">")
                .append("<s t=\"0\">단어A</s><s t=\"600\"> 단어B").append(i).append("</s></p>")
        }
        srv3Sb.append("</body></timedtext>")
        val srv3Ttml = YouTubeCaptions.parseXmlToTtml(srv3Sb.toString(), minLines = 1, keepNonLyricCues = true)
        assertNotNull(srv3Ttml)
        val srv3Lines = Ttml.parse(srv3Ttml!!).filter { !it.isGap }
        assertEquals(1_500, srv3Lines.size)
    }

    @Test
    fun liveLoudnessMeter_measuresBs1770StereoSineAndCheckpointsAccurately() {
        val sampleRate = 48_000
        val meter = NormalizerProcessor.LiveLoudnessMeter()
        meter.configure(sampleRate, 2)

        val emitted = mutableListOf<Triple<Float, Float?, Boolean>>()
        val freq = 1000.0
        val amp = 0.1f // -20 dBFS per channel -> stereo K-weighted ≈ -20.0 LUFS
        val totalFrames = sampleRate * 16 // 16 seconds -> should hit 2s, 6s, and 15s (all intermediate; not yet persisted)
        for (i in 0 until totalFrames) {
            val s = (amp * sin(2.0 * PI * freq * i / sampleRate)).toFloat()
            meter.feedStereo(s, s, "song-1") { _, lufs, peakDb, isFinal ->
                emitted += Triple(lufs, peakDb, isFinal)
            }
        }

        assertTrue("Expected at least 3 progressive checkpoints (2s, 6s, 15s)", emitted.size >= 3)
        assertFalse("2s checkpoint must not persist", emitted[0].third)
        assertFalse("6s checkpoint must not persist", emitted[1].third)
        assertFalse("15s checkpoint must stay memory-only (avoid locking in quiet intros)", emitted[2].third)

        // Short 20s track finishing naturally after 16s (~80% >= 50%) MUST persist as final
        val shortMeter = NormalizerProcessor.LiveLoudnessMeter()
        shortMeter.configure(sampleRate, 2)
        shortMeter.resetForNewSong(durationMs = 20_000L)
        val shortEmitted = mutableListOf<Triple<Float, Float?, Boolean>>()
        for (i in 0 until sampleRate * 16) {
            val s = (amp * sin(2.0 * PI * freq * i / sampleRate)).toFloat()
            shortMeter.feedStereo(s, s, "short-1") { _, lufs, peakDb, isFinal ->
                shortEmitted += Triple(lufs, peakDb, isFinal)
            }
        }
        assertTrue("15s of a 20s track (75% >= 60%) should reach final coverage", shortEmitted.any { it.third })

        val lufs = meter.computeGatedLufs()
        assertNotNull(lufs)
        // BS.1770 stereo 1kHz @ 0.1 amplitude: -0.691 + 10*log10(0.01) + ~0.72 dB K-weighting ≈ -19.97 LUFS
        assertTrue("Expected ~-20.0 LUFS, got $lufs", abs(lufs!! - (-20.0f)) < 0.8f)

        // Verify louder signal measures proportionally higher (linearity)
        val loudMeter = NormalizerProcessor.LiveLoudnessMeter()
        loudMeter.configure(sampleRate, 2)
        val loudAmp = 0.5f // +13.98 dB over 0.1f
        for (i in 0 until sampleRate * 4) {
            val s = (loudAmp * sin(2.0 * PI * freq * i / sampleRate)).toFloat()
            loudMeter.feedStereo(s, s, "song-2", null)
        }
        val loudLufs = loudMeter.computeGatedLufs()
        assertNotNull(loudLufs)
        val delta = loudLufs!! - lufs
        assertTrue("Expected ~+13.98 LU difference, got $delta", abs(delta - 13.98f) < 0.3f)
    }

    @Test
    fun gainFor_liftsQuietTracksWithHeadroomAndCutsLoudTracks() {
        // Quiet track (-22 LUFS, -8 dBFS peak) targeting -14 LUFS -> +8 dB lift cleanly within headroom (-1 - (-8) + 6 = +13 dB)
        assertEquals(8f, NormalizerProcessor.gainFor(-14f, -22f, -8f), 0.01f)
        // Hot/loud track (-7 LUFS, -0.2 dBFS peak) targeting -14 LUFS -> -7 dB cut
        assertEquals(-7f, NormalizerProcessor.gainFor(-14f, -7f, -0.2f), 0.01f)
        // Very quiet track with loud transient (-24 LUFS, -1 dBFS peak) -> capped by peak-safe limiter room (2 dB)
        assertEquals(2f, NormalizerProcessor.gainFor(-14f, -24f, -1f), 0.01f)
        // Unknown peakDb before live BS.1770 completes -> conservatively capped at +2.5 dB to prevent hot-track clipping
        assertEquals(2.5f, NormalizerProcessor.gainFor(-14f, -24f, null), 0.01f)
    }

    @Test
    fun rawLoudnessMeterProcessor_passes16BitPcmBitExactWhileMeasuringLufs() {
        val sampleRate = 48_000
        val meterTap = RawLoudnessMeterProcessor()
        val measured = mutableListOf<Triple<String, Float, Boolean>>()
        meterTap.shouldLiveMeasure = { it == "raw-song-1" }
        meterTap.onLiveLoudness = { id, lufs, _, isFinal ->
            measured += Triple(id, lufs, isFinal)
        }
        meterTap.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT))
        meterTap.flush()
        meterTap.setSongForTest("raw-song-1", durationMs = 16_000L)

        // 16 seconds of 1 kHz stereo sine at 0.1 amplitude (-20 dBFS -> ~ -20.0 LUFS)
        val chunkFrames = sampleRate // 1s chunks
        val rawChunk = ByteArray(chunkFrames * 2 * 2)
        for (sec in 0 until 16) {
            val inBuf = ByteBuffer.allocate(rawChunk.size).order(ByteOrder.nativeOrder())
            for (i in 0 until chunkFrames) {
                val idx = sec * chunkFrames + i
                val s = (3276.8 * sin(2.0 * PI * 1000.0 * idx / sampleRate)).roundToInt().toShort()
                inBuf.putShort(s); inBuf.putShort(s)
            }
            inBuf.flip()
            System.arraycopy(inBuf.array(), 0, rawChunk, 0, rawChunk.size)

            meterTap.queueInput(inBuf)
            val out = meterTap.getOutput()
            assertEquals(rawChunk.size, out.remaining())
            if (sec == 0) {
                val outBytes = ByteArray(out.remaining())
                out.get(outBytes)
                assertArrayEquals("RawLoudnessMeterProcessor must pass PCM bytes bit-for-bit untouched", rawChunk, outBytes)
            }
        }
        meterTap.queueEndOfStream()

        assertTrue("Expected progressive live checkpoints (~2s, ~6s, ~15s)", measured.size >= 3)
        assertTrue("Expected final checkpoint marked isFinal=true", measured.any { it.third })
        val finalLufs = measured.last().second
        assertTrue("Expected ~-20.0 LUFS from raw 16-bit PCM tap, got $finalLufs", abs(finalLufs - (-20.0f)) < 0.8f)
    }
}
