package com.prism.music.playback

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Serializes audio-session open/close broadcasts on a dedicated daemon thread so a stalled
 * Android audio server can never block the main thread.
 */
internal class EffectQueue(private val executor: ExecutorService) {
    fun run(task: () -> Unit) {
        try {
            executor.execute {
                try { task() } catch (e: Throwable) { android.util.Log.w("PrismEffects", "effect work failed", e) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Closed: the service is gone.
        }
    }

    fun close(last: () -> Unit) {
        run(last)
        executor.shutdown()
    }

    companion object {
        fun thread(): ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "PrismEffects").apply { isDaemon = true }
        }
    }
}

/**
 * Lightweight audio session announcer so Android / OEM system audio sessions know when
 * Prism's player opens and closes its audio session, plus output-device & encoding format helpers.
 */
class AudioEffects(
    private val context: Context,
    executor: ExecutorService = EffectQueue.thread(),
    private val announce: Boolean = true,
) {
    private val queue = EffectQueue(executor)

    // Touched only on the effects thread.
    private var sessionId = 0
    private var live = false
    private var trackBeforeSession = false
    private var announced = false

    /** Tests only: told of each announcement ("open 42", "close 42"). */
    @Volatile internal var trace: ((String) -> Unit)? = null

    /** Moves the session announcer to the player's audio session [newSession] (0 is ignored). */
    fun attach(newSession: Int) {
        if (newSession == 0) return
        queue.run { attachNow(newSession) }
    }

    /** The player made its audio track (Media3's onAudioTrackInitialized). */
    fun trackReady() {
        queue.run { trackReadyNow() }
    }

    /** Announces that the audio session is closed. */
    fun release(broadcast: Boolean = true) {
        queue.run { releaseNow(broadcast) }
    }

    /** Service shutting down: closes the session after queued work, then stops the thread. */
    fun shutdown() {
        queue.close { releaseNow(broadcast = true); sessionId = 0 }
    }

    private fun attachNow(newSession: Int) {
        if (newSession == sessionId) return
        val carried = sessionId == 0 && trackBeforeSession
        releaseNow(broadcast = true)
        sessionId = newSession
        live = false
        trackBeforeSession = false
        if (carried) trackReadyNow()
    }

    private fun trackReadyNow() {
        if (sessionId == 0) { trackBeforeSession = true; return }
        if (live) return
        live = true
        if (announce) {
            trace?.invoke("open $sessionId")
            context.sendBroadcast(Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            })
            announced = true
        }
    }

    private fun releaseNow(broadcast: Boolean) {
        if (sessionId != 0 && broadcast && announced) {
            trace?.invoke("close $sessionId")
            context.sendBroadcast(Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            })
            announced = false
        }
    }

    companion object {
        fun outputDevice(context: Context): String {
            val am = context.getSystemService(AudioManager::class.java) ?: return "Unknown"
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val preferred = listOf(
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            )
            val d = preferred.firstNotNullOfOrNull { t -> devices.firstOrNull { it.type == t } } ?: return "Unknown"
            val kind = when (d.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth"
                AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired"
                else -> "Speaker"
            }
            val name = d.productName?.toString()?.takeIf { it.isNotBlank() && it != android.os.Build.MODEL }
            return if (name != null) "$kind · $name" else kind
        }

        fun encodingName(encoding: Int): String = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
            AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM 24-bit"
            AudioFormat.ENCODING_PCM_32BIT -> "PCM 32-bit"
            AudioFormat.ENCODING_OPUS -> "Opus (offload)"
            AudioFormat.ENCODING_AAC_LC -> "AAC (offload)"
            else -> "Encoding $encoding"
        }
    }
}
