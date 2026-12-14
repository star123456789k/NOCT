package com.prism.music.data

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.prism.music.R
import com.prism.music.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A Bluetooth device's address, or "" before Android 9 (where it doesn't exist and calling it crashes). */
fun AudioDeviceInfo.addressOrBlank(): String = if (android.os.Build.VERSION.SDK_INT >= 28) address else ""

/**
 * Tracks the currently active audio output device (Bluetooth, USB, wired, or speaker)
 * so features like "Keep screen on in the car" can react to audio route changes.
 */
class AudioOutputMonitor(
    private val context: Context,
    scope: CoroutineScope,
    /** The output picked in the player, if any (else the system's media route counts). */
    private val preferred: StateFlow<AudioDeviceInfo?>,
) {
    /** Where the music is currently routed. */
    data class Output(val key: String, val name: String, val headphones: Boolean)

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val redetect = Runnable { _output.value = detect() }

    @Volatile private var lastDetected: Output? = null
    private val _output = MutableStateFlow(detect())
    val output: StateFlow<Output?> = _output

    init {
        context.getSystemService(AudioManager::class.java)?.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = detectSoon()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = detectSoon()
        }, null)
        scope.launch(Dispatchers.Main) {
            preferred.collect { _output.value = detect() }
        }
    }

    private fun detect(): Output? {
        val d = runCatching { com.prism.music.ui.player.currentOutput(context, preferred.value) }.getOrNull() ?: return null
        return Output(keyOf(d), nameOf(d), isHeadphones(d)).also { o ->
            if (o != lastDetected) {
                com.prism.music.playback.AudioDiagnostics.log(
                    "output",
                    "output is now ${com.prism.music.playback.AudioDiagnostics.describe(d)}",
                )
            }
            lastDetected = o
        }
    }

    fun refreshOutput() { _output.value = detect() }

    private fun detectSoon() {
        main.removeCallbacks(redetect)
        main.postDelayed(redetect, SETTLE_MS)
    }

    companion object {
        private const val SETTLE_MS = 1_000L

        fun isHeadphones(d: AudioDeviceInfo): Boolean = d.type in setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )

        /** Stable device key across reconnects: Bluetooth by address, others by kind and name. */
        fun keyOf(d: AudioDeviceInfo): String = when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                "bt:" + d.addressOrBlank().ifBlank { d.productName.toString() }
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "usb:" + d.productName
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"
            else -> "other:${d.type}"
        }

        fun nameOf(d: AudioDeviceInfo): String = when (d.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> tr(R.string.wired_headphones)
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> tr(R.string.phone_speaker)
            else -> d.productName?.toString()?.takeIf { it.isNotBlank() && it != android.os.Build.MODEL } ?: tr(R.string.headphones)
        }
    }
}
