package com.prism.music.custom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import com.prism.music.playback.ReactiveAudioEngine
import com.prism.music.playback.ReactiveAudioFrame
import com.prism.music.playback.toSong
import com.prism.music.ui.player.BassHapticEngine
import com.prism.music.ui.tv.TvDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun isBluetoothOutputDeviceType(type: Int): Boolean {
    if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true
    if (Build.VERSION.SDK_INT >= 28 && type == AudioDeviceInfo.TYPE_HEARING_AID) return true
    if (Build.VERSION.SDK_INT >= 31 && (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) return true
    if (Build.VERSION.SDK_INT >= 33 && type == AudioDeviceInfo.TYPE_BLE_BROADCAST) return true
    return false
}

/**
 * 기본 사용자 싱크 오프셋과 블루투스 무선 오디오 지연 보정값을 합산한 최종 햅틱 지연(ms)을 계산합니다.
 * - 양수(+)일수록 FFT 링 버퍼에서 더 과거 시점을 읽어 진동이 소리 지연(블루투스 A2DP 등)에 맞춰 늦게 울립니다.
 */
internal fun computeEffectiveHapticDelayMs(
    baseSyncMs: Int,
    isBluetoothConnected: Boolean,
    btAutoEnabled: Boolean,
    btDelayMs: Int,
): Int {
    val btExtra = if (isBluetoothConnected && btAutoEnabled) {
        btDelayMs.coerceIn(CustomSettings.MIN_BASS_HAPTIC_BT_DELAY_MS, CustomSettings.MAX_BASS_HAPTIC_BT_DELAY_MS)
    } else {
        0
    }
    return (baseSyncMs + btExtra).coerceIn(-120, 600)
}

/**
 * 예약된 지연 햅틱 프레임.
 */
internal data class DelayedHapticFrame(
    val fireAtMs: Long,
    val bassImpact: Float,
    val subBassEnergy: Float,
    val level: Int,
)

/**
 * 60fps 핫 루프에서 객체 할당 없이 지연 햅틱 결과를 수신하기 위한 재사용 버퍼.
 */
internal class MutableDelayedHapticFrame(
    var fireAtMs: Long = 0L,
    var bassImpact: Float = 0f,
    var subBassEnergy: Float = 0f,
    var level: Int = 0,
)

/**
 * 출력 기기 오디오 싱크 오프셋(`activeOffsetMs > 0`)이 적용될 때 808 킥/저음 햅틱 트리거를
 * 정확히 `offsetMs`만큼 지연 실행하는 무할당(Zero-Allocation) 프리미티브 링 버퍼 딜레이 큐.
 * 곡 변경·일시정지·기기 전환 시 [clear]를 호출해 대기 중인 트리거를 즉시 취소합니다.
 */
internal class HapticDelayQueue(maxCapacity: Int = 160) {
    private val capacity = maxCapacity.coerceAtLeast(1)
    private val fireAt = LongArray(capacity)
    private val impacts = FloatArray(capacity)
    private val subBass = FloatArray(capacity)
    private val levels = IntArray(capacity)
    private var head = 0
    private var count = 0

    val size: Int get() = count

    fun enqueue(nowMs: Long, delayMs: Long, bassImpact: Float, subBassEnergy: Float, level: Int) {
        if (count >= capacity) {
            // Evict oldest slot when full
            head = (head + 1) % capacity
            count--
        }
        val tail = (head + count) % capacity
        fireAt[tail] = nowMs + delayMs.coerceAtLeast(0L)
        impacts[tail] = bassImpact
        subBass[tail] = subBassEnergy
        levels[tail] = level
        count++
    }

    /**
     * [nowMs] 이하의 만기 프레임을 모두 꺼내 [out]에 기록하고 true를 반환합니다 (0 allocation).
     * 충격값(bassImpact)은 누락 방지를 위해 만기 프레임 중 최대치를 보존합니다.
     */
    fun pollDueInto(nowMs: Long, out: MutableDelayedHapticFrame): Boolean {
        var found = false
        var peakImpact = 0f
        while (count > 0 && fireAt[head] <= nowMs) {
            val impact = impacts[head]
            if (impact > peakImpact) peakImpact = impact
            out.fireAtMs = fireAt[head]
            out.bassImpact = impact
            out.subBassEnergy = subBass[head]
            out.level = levels[head]
            head = (head + 1) % capacity
            count--
            found = true
        }
        if (found && peakImpact > out.bassImpact) {
            out.bassImpact = peakImpact
        }
        return found
    }

    /**
     * [nowMs] 이하의 만기 프레임을 모두 꺼내 가장 최신 에너지(충격값은 누락 방지를 위해 최대치 보존)를 반환합니다.
     */
    fun pollDue(nowMs: Long): DelayedHapticFrame? {
        val scratch = MutableDelayedHapticFrame()
        if (!pollDueInto(nowMs, scratch)) return null
        return DelayedHapticFrame(
            fireAtMs = scratch.fireAtMs,
            bassImpact = scratch.bassImpact,
            subBassEnergy = scratch.subBassEnergy,
            level = scratch.level,
        )
    }

    fun clear() {
        head = 0
        count = 0
    }
}

/**
 * PlaybackService에서 실행되는 전역 서브우퍼·저음 촉각 햅틱 컨트롤러.
 * - 앱 내 재생 화면뿐 아니라 홈 화면·다른 앱 사용 중에도 동일하게 연속 극저음 럼블 + 킥 햅틱을 전달합니다.
 * - `ReactiveAudioEngine`의 타임스탬프 동기화 FFT 링 버퍼(512슬롯 ≈ 5.4초)에서 `player.currentPosition`에
 *   정확히 대응하는 프레임을 조회해 ExoPlayer 오디오 선행 버퍼 밀림을 자동 보정하며,
 *   물리 진동 모터 기동 리드(+14ms), 사용자 싱크 오프셋, 블루투스 오디오 출력 자동 지연 보정까지 반영합니다.
 * - 설정 강도가 `끄기(0)`이거나, 일시정지, 또는 화면 꺼짐 시 즉시 `ReactiveAudioEngine`을 해제해 CPU/배터리를 0%로 유지합니다.
 */
class GlobalBassHapticController(
    private val context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val engine = BassHapticEngine(context.applicationContext)
    private val audioFrame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)
    private val scanFrame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)
    private val hapticDelayQueue = HapticDelayQueue()
    private val dueFrameScratch = MutableDelayedHapticFrame()

    private var levelJob: Job? = null
    private var syncJob: Job? = null
    private var btAutoJob: Job? = null
    private var btDelayJob: Job? = null
    private var deviceSyncJob: Job? = null
    private var tickJob: Job? = null
    private var receiverRegistered = false
    private var audioCallbackRegistered = false
    private var audioAcquired = false

    private var hapticLevel: Int = CustomSettings.getBassHapticLevel(context)
    @Volatile private var syncOffsetMs: Int = CustomSettings.getBassHapticSyncMs(context)
    @Volatile private var btAutoDelayEnabled: Boolean = CustomSettings.isBassHapticBtAutoDelayEnabled(context)
    @Volatile private var btDelayMs: Int = CustomSettings.getBassHapticBtDelayMs(context)
    @Volatile private var deviceSyncOffsetMs: Int = AudioSyncPresetStore.currentOffsetMs(context)
    @Volatile private var bluetoothAudioConnected: Boolean = false
    private var screenInteractive: Boolean = true
    private var currentSongId: String? = null
    private var lastSampledPosMs: Long = Long.MIN_VALUE

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshBluetoothRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshBluetoothRoute()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    syncLoop()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenInteractive = true
                    syncLoop()
                }
            }
        }
    }

    fun start() {
        if (TvDevice.isTv(context)) return
        levelJob?.cancel()
        syncJob?.cancel()
        btAutoJob?.cancel()
        btDelayJob?.cancel()
        deviceSyncJob?.cancel()
        screenInteractive = power?.isInteractive != false
        registerScreenReceiver()
        registerAudioDeviceCallback()
        refreshBluetoothRoute()

        levelJob = scope.launch(Dispatchers.Main) {
            CustomSettings.observeBassHapticLevel(context).collect { level ->
                hapticLevel = level
                syncLoop()
            }
        }
        syncJob = scope.launch(Dispatchers.Main) {
            CustomSettings.observeBassHapticSyncMs(context).collect { offset ->
                syncOffsetMs = offset
            }
        }
        btAutoJob = scope.launch(Dispatchers.Main) {
            CustomSettings.observeBassHapticBtAutoDelayEnabled(context).collect { enabled ->
                btAutoDelayEnabled = enabled
            }
        }
        btDelayJob = scope.launch(Dispatchers.Main) {
            CustomSettings.observeBassHapticBtDelayMs(context).collect { delayMs ->
                btDelayMs = delayMs
            }
        }
        deviceSyncJob = scope.launch(Dispatchers.Main) {
            AudioSyncPresetStore.observeActiveOffsetMs(context).collect { offset ->
                if (deviceSyncOffsetMs != offset) {
                    deviceSyncOffsetMs = offset
                    hapticDelayQueue.clear()
                }
            }
        }
        onSongChanged()
        onPlaybackChanged()
    }

    fun stop() {
        levelJob?.cancel()
        levelJob = null
        syncJob?.cancel()
        syncJob = null
        btAutoJob?.cancel()
        btAutoJob = null
        btDelayJob?.cancel()
        btDelayJob = null
        deviceSyncJob?.cancel()
        deviceSyncJob = null
        stopLoop()
        unregisterAudioDeviceCallback()
        unregisterScreenReceiver()
        currentSongId = null
    }

    fun onSongChanged() {
        if (TvDevice.isTv(context)) return
        currentSongId = player.currentMediaItem?.toSong()?.id ?: player.currentMediaItem?.mediaId
        lastSampledPosMs = Long.MIN_VALUE
        hapticDelayQueue.clear()
        engine.reset(cancelActive = true)
        syncLoop()
    }

    fun onSeek() {
        lastSampledPosMs = Long.MIN_VALUE
        hapticDelayQueue.clear()
    }

    fun onPlaybackChanged() {
        if (TvDevice.isTv(context)) return
        if (!player.isPlaying) {
            lastSampledPosMs = Long.MIN_VALUE
            hapticDelayQueue.clear()
        }
        refreshBluetoothRoute()
        syncLoop()
    }

    private fun refreshBluetoothRoute() {
        val am = audioManager ?: return
        bluetoothAudioConnected = AudioSyncPresetStore.queryMediaOutputDevices(am)
            .any { isBluetoothOutputDeviceType(it.type) }
    }

    private fun registerAudioDeviceCallback() {
        if (audioCallbackRegistered) return
        runCatching {
            audioManager?.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
            audioCallbackRegistered = true
        }
    }

    private fun unregisterAudioDeviceCallback() {
        if (!audioCallbackRegistered) return
        audioCallbackRegistered = false
        runCatching { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) }
    }

    /**
     * 직전 샘플 시점과 현재 [targetPosMs] 사이의 짧은 구간(최대 48ms, 8ms 간격)을 스캔해
     * 프레임 지터 사이에 숨은 순간 킥 피크를 누락 없이 포착합니다 (0 allocation).
     */
    private fun samplePeakPreserving(targetPosMs: Long, mediaIdHash: Int): Boolean {
        val matched = ReactiveAudioEngine.sampleAt(targetPosMs, mediaIdHash, audioFrame)
        val prev = lastSampledPosMs
        lastSampledPosMs = targetPosMs
        if (!matched) {
            audioFrame.decay(TICK_INTERVAL_MS / 1000f)
            return false
        }
        val gap = targetPosMs - prev
        if (prev != Long.MIN_VALUE && gap in 11L..48L) {
            var peakBass = audioFrame.bassImpact
            var t = prev + 8L
            var probes = 0
            while (t < targetPosMs && probes < 4) {
                if (ReactiveAudioEngine.sampleAt(t, mediaIdHash, scanFrame) && scanFrame.bassImpact > peakBass) {
                    peakBass = scanFrame.bassImpact
                }
                t += 8L
                probes++
            }
            audioFrame.bassImpact = peakBass
        }
        return true
    }

    private fun syncLoop() {
        val active = !TvDevice.isTv(context) &&
            engine.hasVibrator &&
            hapticLevel > 0 &&
            screenInteractive &&
            player.isPlaying &&
            currentSongId != null

        if (!active) {
            stopLoop()
            return
        }

        if (!audioAcquired) {
            ReactiveAudioEngine.acquire()
            audioAcquired = true
        }
        if (tickJob?.isActive == true) return

        tickJob = scope.launch(Dispatchers.Main) {
            try {
                while (isActive) {
                    val songId = currentSongId
                    if (!engine.hasVibrator || hapticLevel <= 0 || !screenInteractive || !player.isPlaying || songId == null) {
                        break
                    }
                    val speed = player.playbackParameters.speed.coerceIn(0.25f, 4f)
                    val presetDelayMs = deviceSyncOffsetMs
                    if (presetDelayMs > 0) {
                        // 출력 기기 프리셋이 활성화된 경우: 실시간 오디오 프레임을 경량 딜레이 큐에 예약하여
                        // presetDelayMs(0..1200ms)만큼 지연 실행 (블루투스 중복 지연 방지)
                        val leadMs = ((MOTOR_LEAD_MS - syncOffsetMs.toLong()) * speed).toLong()
                        val samplePosMs = (player.currentPosition + leadMs).coerceAtLeast(0L)
                        samplePeakPreserving(samplePosMs, songId.hashCode())
                        val nowMs = SystemClock.elapsedRealtime()
                        hapticDelayQueue.enqueue(
                            nowMs = nowMs,
                            delayMs = presetDelayMs.toLong(),
                            bassImpact = audioFrame.bassImpact,
                            subBassEnergy = audioFrame.subBassEnergy,
                            level = hapticLevel,
                        )
                        if (hapticDelayQueue.pollDueInto(nowMs, dueFrameScratch)) {
                            engine.step(
                                bassImpact = dueFrameScratch.bassImpact,
                                subBassEnergy = dueFrameScratch.subBassEnergy,
                                level = dueFrameScratch.level,
                                playing = true,
                            )
                        }
                    } else {
                        if (hapticDelayQueue.size > 0) hapticDelayQueue.clear()
                        // 물리 진동 모터 기동 리드(+16ms) 적용 후, 사용자 싱크 오프셋 + 블루투스 자동 지연 보정 반영
                        val effectiveDelayMs = computeEffectiveHapticDelayMs(
                            baseSyncMs = syncOffsetMs,
                            isBluetoothConnected = bluetoothAudioConnected,
                            btAutoEnabled = btAutoDelayEnabled,
                            btDelayMs = btDelayMs,
                        )
                        val leadMs = ((MOTOR_LEAD_MS - effectiveDelayMs.toLong()) * speed).toLong()
                        val samplePosMs = (player.currentPosition + leadMs).coerceAtLeast(0L)
                        samplePeakPreserving(samplePosMs, songId.hashCode())
                        engine.step(
                            bassImpact = audioFrame.bassImpact,
                            subBassEnergy = audioFrame.subBassEnergy,
                            level = hapticLevel,
                            playing = true,
                        )
                    }
                    delay(TICK_INTERVAL_MS)
                }
            } finally {
                if (tickJob == coroutineContext[Job]) {
                    tickJob = null
                }
                releaseAudioAndResetEngine()
            }
        }
    }

    private fun stopLoop() {
        val job = tickJob
        tickJob = null
        job?.cancel()
        releaseAudioAndResetEngine()
    }

    private fun releaseAudioAndResetEngine() {
        lastSampledPosMs = Long.MIN_VALUE
        hapticDelayQueue.clear()
        if (audioAcquired) {
            audioAcquired = false
            ReactiveAudioEngine.release()
        }
        audioFrame.clear()
        scanFrame.clear()
        engine.reset(cancelActive = true)
    }

    private fun registerScreenReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            // Exported on purpose: ACTION_USER_PRESENT is sent by System UI (protected broadcast),
            // so RECEIVER_NOT_EXPORTED drops unlock events on Android 14+ (matching LockScreenActivity).
            ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { context.unregisterReceiver(screenReceiver) }
    }

    private companion object {
        /** LRA 리니어 모터 IPC + 물리 기동 시간(~16ms) 선행 보정. */
        const val MOTOR_LEAD_MS = 16L
        /** 100Hz 고속 햅틱 샘플링 주기 (지터 반감 + 순간 킥 포착 정밀도 향상). */
        const val TICK_INTERVAL_MS = 10L
    }
}
