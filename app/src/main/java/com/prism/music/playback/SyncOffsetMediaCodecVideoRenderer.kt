package com.prism.music.playback

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.nio.ByteBuffer
import kotlin.math.roundToLong

/**
 * Pure timing math for delaying video frame release to match calibrated Bluetooth / external DAC audio latency.
 *
 * When audio arrives at the listener's ears [offsetMs] after ExoPlayer's audio clock (`positionUs`),
 * video frames must be held back by `offsetMs * playbackSpeed` so lip-sync and percussive hits stay
 * locked with lyrics, haptics, and wireless audio. Clamping to [streamStartPositionUs] ensures the
 * very first frame after playback start or seek renders immediately without a black-screen stall.
 */
object VideoSyncClockMath {
    const val MAX_OFFSET_MS = 1200

    fun computeAdjustedPositionUs(
        positionUs: Long,
        streamStartPositionUs: Long,
        offsetMs: Int,
        playbackSpeed: Float = 1f,
    ): Long {
        val clampedMs = offsetMs.coerceIn(0, MAX_OFFSET_MS)
        if (clampedMs == 0) return positionUs
        val safeSpeed = if (playbackSpeed.isFinite() && playbackSpeed > 0.05f) playbackSpeed else 1f
        val offsetUs = (clampedMs.toLong() * 1_000L * safeSpeed.toDouble()).roundToLong().coerceAtLeast(0L)
        val shifted = positionUs - offsetUs
        return if (streamStartPositionUs != C.TIME_UNSET && positionUs >= streamStartPositionUs) {
            maxOf(streamStartPositionUs, shifted)
        } else {
            shifted
        }
    }
}

/**
 * [MediaCodecVideoRenderer] subclass that applies NOCT's active output-device Bluetooth/DAC sync offset
 * in real time with zero allocations per frame and zero re-buffering when devices connect or disconnect.
 */
@OptIn(UnstableApi::class)
class SyncOffsetMediaCodecVideoRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    mediaCodecSelector: MediaCodecSelector,
    allowedJoiningTimeMs: Long,
    enableDecoderFallback: Boolean,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
    maxDroppedFramesToNotify: Int,
    private val videoSyncOffsetMsProvider: () -> Int,
) : MediaCodecVideoRenderer(
    context,
    codecAdapterFactory,
    mediaCodecSelector,
    allowedJoiningTimeMs,
    enableDecoderFallback,
    eventHandler,
    eventListener,
    maxDroppedFramesToNotify,
) {
    override fun processOutputBuffer(
        positionUs: Long,
        elapsedRealtimeUs: Long,
        codec: MediaCodecAdapter?,
        buffer: ByteBuffer?,
        bufferIndex: Int,
        bufferFlags: Int,
        sampleCount: Int,
        bufferPresentationTimeUs: Long,
        isDecodeOnlyBuffer: Boolean,
        isLastBuffer: Boolean,
        format: Format,
    ): Boolean {
        val offsetMs = videoSyncOffsetMsProvider()
        val adjustedPositionUs = if (offsetMs > 0) {
            VideoSyncClockMath.computeAdjustedPositionUs(
                positionUs = positionUs,
                streamStartPositionUs = outputStreamStartPositionUs,
                offsetMs = offsetMs,
                playbackSpeed = playbackSpeed,
            )
        } else {
            positionUs
        }
        return super.processOutputBuffer(
            adjustedPositionUs,
            elapsedRealtimeUs,
            codec,
            buffer,
            bufferIndex,
            bufferFlags,
            sampleCount,
            bufferPresentationTimeUs,
            isDecodeOnlyBuffer,
            isLastBuffer,
            format,
        )
    }
}
