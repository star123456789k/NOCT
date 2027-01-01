package com.prism.music.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import android.os.Build
import android.view.RoundedCorner
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prism.music.custom.AudioSyncPresetStore
import com.prism.music.custom.CustomMoodEffects
import com.prism.music.custom.vfx.MoodTransitionPhysics
import com.prism.music.playback.GlobalMixPostDspCapture
import com.prism.music.playback.MasteringRtaFrame
import com.prism.music.playback.PostDspSpectrumProcessor
import com.prism.music.playback.ReactiveAudioEngine
import com.prism.music.playback.RtaConfig
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianFonts
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * 플레이어 5개 뷰 + 시트/전체화면/외부 화면 9단계 RTA·광학 대기 동시 제어 모드.
 */
internal enum class PlayerVisualMode {
    MAIN_AUDIO,
    STATS_FOR_NERDS,
    PORTRAIT_MV_LIVE,
    FULL_LYRICS,
    QUEUE,
    FULLSCREEN_VIDEO,
    SHEET_OPEN,
    OUTSIDE_PLAYER_OR_MINI,
    FLOATING_LYRICS,
}

/**
 * 단일 호이스팅 Mastering Horizon RTA 및 6종 광학 대기 효과의 연속 모핑 목표 사양.
 *
 * - 음원 메인: RTA `100% / 1.00f` | 6종 대기 `100%`
 * - 전문가용 통계: RTA `100% / 1.00f` | 6종 대기 `OFF`
 * - 세로 MV / 라이브: RTA `70% (~105.dp) / 0.75f` | 6종 대기 `OFF`
 * - 전체 가사: RTA `47% (~70.dp) / 0.60f` (사용자 스크롤 시 `0.00f` 페이드아웃 -> 1.5초 정지 시 복귀) | 6종 대기 `50%`
 * - 대기열: RTA `43% (~65.dp) / 0.55f` | 6종 대기 `OFF`
 * - 가로 전체화면 MV / 영상: RTA `OFF` | 6종 대기 `OFF`
 * - 댓글·옵션·재생목록 시트 (`sheetProgress > 0.3f`): RTA `0fps 즉시 정지` | 6종 대기 `즉시 정지`
 * - 홈·보관함·검색·미니 플레이어 / 전역 플로팅 가사: 절대 `OFF`
 */
internal data class PlayerRtaAtmosphereSpec(
    val mode: PlayerVisualMode,
    val rtaHeightScale: Float,
    val rtaAlphaScale: Float,
    val rtaEngineActive: Boolean,
    val atmosphereAlphaScale: Float,
    val atmosphereEngineActive: Boolean,
    val sheetPaused: Boolean,
    val showFreqScale: Boolean = false,
)

/**
 * 곡선 과밀 방지 규칙 ("화면 곡선 최대 2개"):
 * `DSP 전·후 비교`가 켜져 있으면 고스트 피크 홀드 선을 자동으로 숨깁니다.
 */
internal fun resolveEffectiveGhostPeakEnabled(
    ghostPeakRequested: Boolean,
    dspCompareEnabled: Boolean,
): Boolean = ghostPeakRequested && !dspCompareEnabled

/**
 * 9개 플레이어·오버레이 상태 매트릭스를 결정론적으로 해석하여
 * 단일 호이스팅 RTA 레이어와 6종 광학 대기의 320ms 연속 모핑 목표를 산출합니다.
 */
internal fun resolvePlayerRtaAtmosphereMatrix(
    inPlayerScreen: Boolean = true,
    floatingLyricsOnly: Boolean = false,
    sheetProgress: Float = 0f,
    fullscreenVideo: Boolean = false,
    videoMode: Boolean = false,
    statsOpen: Boolean = false,
    lyricsOpen: Boolean = false,
    queueOpen: Boolean = false,
    lyricsUserScrolling: Boolean = false,
    inkLight: Boolean = false,
    canvasQuiet: Boolean = false,
    isYouTubeOnly: Boolean = false,
): PlayerRtaAtmosphereSpec {
    if (floatingLyricsOnly) {
        return PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.FLOATING_LYRICS,
            rtaHeightScale = 0f,
            rtaAlphaScale = 0f,
            rtaEngineActive = false,
            atmosphereAlphaScale = 0f,
            atmosphereEngineActive = false,
            sheetPaused = false,
            showFreqScale = false,
        )
    }
    if (!inPlayerScreen) {
        return PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.OUTSIDE_PLAYER_OR_MINI,
            rtaHeightScale = 0f,
            rtaAlphaScale = 0f,
            rtaEngineActive = false,
            atmosphereAlphaScale = 0f,
            atmosphereEngineActive = false,
            sheetPaused = false,
            showFreqScale = false,
        )
    }
    if (sheetProgress > RtaConfig.SHEET_PAUSE_THRESHOLD) {
        return PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.SHEET_OPEN,
            rtaHeightScale = 0f,
            rtaAlphaScale = 0f,
            rtaEngineActive = false,
            atmosphereAlphaScale = 0f,
            atmosphereEngineActive = false,
            sheetPaused = true,
            showFreqScale = false,
        )
    }
    if (fullscreenVideo) {
        return PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.FULLSCREEN_VIDEO,
            rtaHeightScale = 0f,
            rtaAlphaScale = 0f,
            rtaEngineActive = false,
            atmosphereAlphaScale = 0f,
            atmosphereEngineActive = false,
            sheetPaused = false,
            showFreqScale = false,
        )
    }

    val rtaSuppressed = inkLight || canvasQuiet
    val base = when {
        videoMode -> PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.PORTRAIT_MV_LIVE,
            rtaHeightScale = 0.70f,
            rtaAlphaScale = 0.75f,
            rtaEngineActive = true,
            atmosphereAlphaScale = 0f,
            atmosphereEngineActive = false,
            sheetPaused = false,
            showFreqScale = true,
        )
        statsOpen -> PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.STATS_FOR_NERDS,
            rtaHeightScale = 1.00f,
            rtaAlphaScale = 1.00f,
            rtaEngineActive = true,
            atmosphereAlphaScale = 0f,
            atmosphereEngineActive = false,
            sheetPaused = false,
            showFreqScale = true,
        )
        lyricsOpen -> PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.FULL_LYRICS,
            rtaHeightScale = 0.47f,
            rtaAlphaScale = if (lyricsUserScrolling) 0.00f else 0.60f,
            rtaEngineActive = true,
            atmosphereAlphaScale = 0.50f,
            atmosphereEngineActive = true,
            sheetPaused = false,
            showFreqScale = false,
        )
        queueOpen -> PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.QUEUE,
            rtaHeightScale = 0.43f,
            rtaAlphaScale = 0.55f,
            rtaEngineActive = true,
            atmosphereAlphaScale = 0f,
            atmosphereEngineActive = false,
            sheetPaused = false,
            showFreqScale = false,
        )
        else -> PlayerRtaAtmosphereSpec(
            mode = PlayerVisualMode.MAIN_AUDIO,
            rtaHeightScale = 1.00f,
            rtaAlphaScale = 1.00f,
            rtaEngineActive = true,
            atmosphereAlphaScale = 1.00f,
            atmosphereEngineActive = true,
            sheetPaused = false,
            showFreqScale = true,
        )
    }

    return base.copy(
        rtaHeightScale = if (rtaSuppressed) 0f else base.rtaHeightScale,
        rtaAlphaScale = if (rtaSuppressed) 0f else base.rtaAlphaScale,
        rtaEngineActive = !rtaSuppressed && base.rtaEngineActive,
        atmosphereAlphaScale = if (isYouTubeOnly) 0f else base.atmosphereAlphaScale,
        atmosphereEngineActive = !isYouTubeOnly && base.atmosphereEngineActive,
        showFreqScale = !rtaSuppressed && base.showFreqScale,
    )
}

/**
 * 일시정지 4중 동기화(Orchestrated Stillness) 단일 기준 계약.
 * 단일 `isPlaying` 트리거로 4개 요소가 동시 정지합니다:
 * 1. 앨범 아트 스케일 `0.86f` 축소
 * 2. 3D 백라이트 `35%` 감광 (`1.00f -> 0.65f`)
 * 3. RTA `-62 dBFS` 무음 게이트 소거 (`alpha -> 0.00f`, `0fps` 루프 종료, 잔류선 0px)
 * 4. 6종 광학 대기 속도 `0.15x` 둔화 및 밝기 감광 (`0.50f`)
 */
internal object OrchestratedStillnessSpec {
    const val PAUSE_ART_SCALE: Float = NoctMotionPhysics.PAUSE_ART_SCALE
    const val BACKLIGHT_PLAY_INTENSITY: Float = NoctMotionPhysics.BACKLIGHT_PLAY_INTENSITY
    const val BACKLIGHT_PAUSE_INTENSITY: Float = NoctMotionPhysics.BACKLIGHT_PAUSE_INTENSITY
    const val BACKLIGHT_DIM_FRACTION: Float = BACKLIGHT_PLAY_INTENSITY - BACKLIGHT_PAUSE_INTENSITY
    const val RTA_SILENCE_GATE_DB: Float = RtaConfig.SILENCE_GATE_DB
    const val ATMOSPHERE_PAUSE_SPEED_SCALE: Float = MoodTransitionPhysics.PAUSE_SPEED_SCALE
    const val ATMOSPHERE_PAUSE_ALPHA_SCALE: Float = MoodTransitionPhysics.PAUSE_ALPHA_SCALE
}

/**
 * `midX` 수평 접선 3차 베지어 세그먼트 (단위 테스트 및 무오버슈트 수학 검증용).
 * 두 제어점이 `(midX, y0)`와 `(midX, y1)`에 놓이므로 볼록 껍질(Convex Hull) 성질에 의해
 * 모든 `t ∈ [0, 1]`에서 `y(t) ∈ [min(y0, y1), max(y0, y1)]`가 성립하여 기준선 아래 오버슈트 0%를 보장합니다.
 */
internal data class MasteringHorizonCubicSegment(
    val x0: Float,
    val y0: Float,
    val c1x: Float,
    val c1y: Float,
    val c2x: Float,
    val c2y: Float,
    val x1: Float,
    val y1: Float,
)

/**
 * 순수 Kotlin `midX` 수평 접선 3차 베지어 솔버 (단위 테스트 검증용).
 */
internal fun computeMasteringHorizonCubicSegments(
    vertices: FloatArray,
    width: Float,
    height: Float,
    topInsetPx: Float = 0f,
): List<MasteringHorizonCubicSegment> {
    val n = vertices.size
    if (n < 2 || width <= 0f || height <= 0f) return emptyList()
    val usableHeight = (height - topInsetPx).coerceAtLeast(0f)
    val dx = width / (n - 1).toFloat()
    val out = ArrayList<MasteringHorizonCubicSegment>(n - 1)
    var x0 = 0f
    var y0 = height - vertices[0].coerceIn(0f, 1f) * usableHeight
    for (i in 1 until n) {
        val x1 = if (i == n - 1) width else i * dx
        val y1 = height - vertices[i].coerceIn(0f, 1f) * usableHeight
        val midX = (x0 + x1) * 0.5f
        out.add(
            MasteringHorizonCubicSegment(
                x0 = x0,
                y0 = y0,
                c1x = midX,
                c1y = y0,
                c2x = midX,
                c2y = y1,
                x1 = x1,
                y1 = y1,
            ),
        )
        x0 = x1
        y0 = y1
    }
    return out
}

/**
 * 제로-할당 Draw-phase `midX` 수평 접선 3차 베지어 경로 빌더.
 * 사전 할당된 [strokePath]와 선택적 [fillPath]를 매 프레임 재사용하여 GC 할당 0을 유지합니다.
 */
internal fun populateMasteringHorizonPaths(
    vertices: FloatArray,
    width: Float,
    height: Float,
    topInsetPx: Float,
    strokePath: Path,
    fillPath: Path?,
    heightScale: Float = 1f,
    upperClipPath: Path? = null,
) {
    strokePath.reset()
    fillPath?.reset()
    upperClipPath?.reset()
    val n = vertices.size
    val safeScale = heightScale.coerceIn(0f, 1f)
    if (n < 2 || width <= 0f || height <= 0f || safeScale <= 0f) return

    val usableHeight = (height - topInsetPx).coerceAtLeast(0f) * safeScale
    val dx = width / (n - 1).toFloat()

    var x0 = 0f
    var y0 = height - vertices[0].coerceIn(0f, 1f) * usableHeight
    strokePath.moveTo(x0, y0)
    fillPath?.moveTo(x0, y0)
    upperClipPath?.moveTo(x0, y0)

    for (i in 1 until n) {
        val x1 = if (i == n - 1) width else i * dx
        val y1 = height - vertices[i].coerceIn(0f, 1f) * usableHeight
        val midX = (x0 + x1) * 0.5f
        strokePath.cubicTo(midX, y0, midX, y1, x1, y1)
        fillPath?.cubicTo(midX, y0, midX, y1, x1, y1)
        upperClipPath?.cubicTo(midX, y0, midX, y1, x1, y1)
        x0 = x1
        y0 = y1
    }

    if (fillPath != null) {
        fillPath.lineTo(width, height)
        fillPath.lineTo(0f, height)
        fillPath.close()
    }
    if (upperClipPath != null) {
        upperClipPath.lineTo(width, 0f)
        upperClipPath.lineTo(0f, 0f)
        upperClipPath.close()
    }
}

/**
 * Mastering Horizon RTA 60fps 실시간 상태 컨트롤러 (Draw Phase 전용 읽기 -> 리컴포지션 0회).
 */
internal class MasteringHorizonRtaState(
    val vertexCount: Int = RtaConfig.VERTEX_COUNT,
) {
    val frameTick = mutableLongStateOf(0L)
    val activeFrame = MasteringRtaFrame(vertexCount)
    val postFrame = MasteringRtaFrame(vertexCount)
    var postSignalActive: Boolean = false
    val ghostPeaks = FloatArray(vertexCount)
    private val ghostHoldTimers = FloatArray(vertexCount)
    var ghostPeakMax: Float = 0f
        private set

    /**
     * `-62 dBFS` 평균 레벨 무음 게이트 알파 (`0.00f..1.00f`).
     * 무음 구간이나 일시정지 시 정확히 `0.00f`로 수렴하여 바닥 `1.dp` 잔류 실선을 완전 소거합니다.
     */
    var silenceGateAlpha: Float = 0f
        private set

    fun stepSilenceGate(dtSec: Float, playing: Boolean): Float {
        val dt = dtSec.coerceIn(0.001f, 0.08f)
        val gateOpen = playing && !activeFrame.isBelowSilenceGate() && !activeFrame.isZero()
        val target = if (gateOpen) 1f else 0f
        val tau = if (gateOpen) {
            RtaConfig.SILENCE_GATE_ATTACK_TAU_SEC
        } else {
            RtaConfig.SILENCE_GATE_RELEASE_TAU_SEC
        }
        val alpha = RtaConfig.emaAlpha(dt, tau)
        var next = silenceGateAlpha + (target - silenceGateAlpha) * alpha
        if (!gateOpen && next < RtaConfig.PAUSE_ZERO_EPSILON) next = 0f
        if (gateOpen && next > 1f - RtaConfig.PAUSE_ZERO_EPSILON) next = 1f
        silenceGateAlpha = next.coerceIn(0f, 1f)
        return silenceGateAlpha
    }

    fun stepGhostPeaks(dtSec: Float, playing: Boolean, enabled: Boolean) {
        if (!enabled) {
            if (ghostPeakMax > 0f) {
                ghostPeaks.fill(0f)
                ghostHoldTimers.fill(0f)
                ghostPeakMax = 0f
            }
            return
        }
        val dt = dtSec.coerceIn(0.001f, 0.08f)
        val pauseMult = exp((-dt / RtaConfig.PAUSE_DECAY_TAU_SEC).toDouble()).toFloat()
        val fallStep = dt * RtaConfig.GHOST_PEAK_FALL_RATE_PER_SEC
        val pauseLinear = dt * RtaConfig.PAUSE_LINEAR_FLOOR_RATE * 0.25f
        val activeSignal = playing
        var maxPeak = 0f
        for (i in 0 until vertexCount) {
            val cur = activeFrame.vertices[i]
            var g = ghostPeaks[i]
            if (activeSignal) {
                if (cur >= g) {
                    g = cur
                    ghostHoldTimers[i] = RtaConfig.GHOST_PEAK_HOLD_SEC
                } else {
                    val hold = ghostHoldTimers[i] - dt
                    if (hold > 0f) {
                        ghostHoldTimers[i] = hold
                    } else {
                        ghostHoldTimers[i] = 0f
                        g = max(cur, g - fallStep)
                    }
                }
            } else {
                ghostHoldTimers[i] = 0f
                g = max(0f, min(g * pauseMult, g - pauseLinear))
            }
            if (g < RtaConfig.PAUSE_ZERO_EPSILON) g = 0f
            ghostPeaks[i] = g
            if (g > maxPeak) maxPeak = g
        }
        ghostPeakMax = maxPeak
    }

    /** 메인 곡선·Post 곡선·고스트 피크·무음 게이트 알파 모두 완전 소거(0px, 0.00f)에 도달했는지 여부. */
    fun isAtRest(): Boolean =
        activeFrame.isZero() &&
            postFrame.isZero() &&
            ghostPeakMax < RtaConfig.PAUSE_ZERO_EPSILON &&
            silenceGateAlpha < RtaConfig.PAUSE_ZERO_EPSILON

    fun resetToSilence() {
        activeFrame.clear()
        postFrame.clear()
        postSignalActive = false
        ghostPeaks.fill(0f)
        ghostHoldTimers.fill(0f)
        ghostPeakMax = 0f
        silenceGateAlpha = 0f
        frameTick.longValue++
    }
}

/**
 * 60fps Mastering Horizon RTA 라이프사이클 · 블루투스 싱크 · 전역 믹스 Post-DSP 캡처 · 0fps 유휴 절전 컨트롤러.
 * - 일시정지/정지 시 `-62 dBFS` 무음 게이트 소거 및 탄도 감쇠 후 `withFrameNanos` 루프를 즉시 종료(0fps, 잔여 노이즈 0px).
 * - 시트 열림(`sheetProgress > 0.3f`)·가로 전체화면·백그라운드 시 루프와 4096-pt FFT 워커 및 `Visualizer(0)`를 즉시 정지.
 * - `dspCompareEnabled == true`일 때 고스트 피크 홀드를 자동 억제하여 화면 최대 2곡선 원칙을 유지합니다.
 */
@Composable
internal fun rememberMasteringHorizonRtaState(
    enabled: Boolean,
    ghostPeakEnabled: Boolean,
    songId: String,
    isPlaying: Boolean,
    visible: Boolean,
    reduceMotion: Boolean,
    sheetPaused: Boolean = false,
    dspCompareEnabled: Boolean = false,
    audioSessionId: Int = 0,
): MasteringHorizonRtaState? {
    if (!enabled || reduceMotion) return null

    val pc = LocalContainer.current.player
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val audioSyncOffsetMs by AudioSyncPresetStore.observeActiveOffsetMs(context).collectAsState()
    val audioSyncOffsetRef = rememberUpdatedState(audioSyncOffsetMs)
    val ghostEnabledRef = rememberUpdatedState(ghostPeakEnabled)
    val dspCompareRef = rememberUpdatedState(dspCompareEnabled)
    val resolvedSessionId = if (audioSessionId > 0) audioSessionId else (pc.player?.audioSessionId ?: 0)
    val audioSessionIdRef = rememberUpdatedState(resolvedSessionId)

    var lifecycleStarted by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val overlayPaused by CustomMoodEffects.overlayPausedFlow.collectAsState()
    val renderEligible = visible && lifecycleStarted && !overlayPaused && !sheetPaused
    val audioActive = renderEligible && isPlaying
    val state = remember { MasteringHorizonRtaState(RtaConfig.VERTEX_COUNT) }
    val postCapture = remember { GlobalMixPostDspCapture() }
    val postProcessor = remember { PostDspSpectrumProcessor(RtaConfig.VERTEX_COUNT) }
    val postFftScratch = remember { ByteArray(1024) }

    DisposableEffect(audioActive) {
        if (audioActive) {
            ReactiveAudioEngine.acquireRta()
            onDispose { ReactiveAudioEngine.releaseRta() }
        } else {
            onDispose { }
        }
    }

    // 전역 출력 믹스(세션 0) 우선 + 플레이어 세션 자동 폴백 Post-DSP Visualizer 라이프사이클
    DisposableEffect(audioActive, dspCompareEnabled, resolvedSessionId) {
        if (audioActive && dspCompareEnabled) {
            postProcessor.reset()
            postCapture.start(context, fallbackSessionId = resolvedSessionId)
            onDispose {
                postCapture.stop()
                postProcessor.reset()
                state.postSignalActive = false
            }
        } else {
            postCapture.stop()
            postProcessor.reset()
            state.postSignalActive = false
            onDispose { }
        }
    }

    DisposableEffect(renderEligible) {
        if (!renderEligible) {
            postCapture.stop()
            postProcessor.reset()
            state.resetToSilence()
        }
        onDispose { }
    }

    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(renderEligible, isPlaying, songId, jumps, dspCompareEnabled) {
        if (!renderEligible) {
            state.resetToSilence()
            return@LaunchedEffect
        }
        if (!isPlaying && state.isAtRest()) {
            state.resetToSilence()
            return@LaunchedEffect
        }

        val mediaIdHash = songId.hashCode()
        var shownPosMs = pc.position.toDouble()
        var lastEmittedNanos = -1L
        var lastPostSeq = -1L

        while (true) {
            var keepRunning = true
            withFrameNanos { nowNanos ->
                if (lastEmittedNanos >= 0L && (nowNanos - lastEmittedNanos) < RtaConfig.FRAME_INTERVAL_NS) {
                    return@withFrameNanos
                }
                val actualPosMs = pc.position
                val player = pc.player
                val dtSec: Float
                if (lastEmittedNanos < 0L) {
                    shownPosMs = actualPosMs.toDouble()
                    dtSec = 1f / RtaConfig.TARGET_FPS.toFloat()
                } else {
                    val dtMs = ((nowNanos - lastEmittedNanos) / 1_000_000.0).coerceIn(1.0, 80.0)
                    dtSec = (dtMs / 1000.0).toFloat()
                    if (isPlaying && player?.isPlaying == true) {
                        val speed = player.playbackParameters.speed.coerceIn(0.25f, 4f)
                        shownPosMs += dtMs * speed
                        val err = actualPosMs - shownPosMs
                        shownPosMs = if (abs(err) > 250.0) actualPosMs.toDouble() else shownPosMs + err * 0.06
                    } else {
                        shownPosMs = actualPosMs.toDouble()
                    }
                }
                lastEmittedNanos = nowNanos

                val compareOn = dspCompareRef.value
                val offsetMs = AudioSyncPresetStore.clampOffsetMs(audioSyncOffsetRef.value)
                // Post-DSP 전역 믹스 출력 지연(~42ms)에 Pre-DSP 링버퍼 타임스탬프를 정렬
                val postSyncBiasMs = if (compareOn && postCapture.isRunning) RtaConfig.POST_DSP_OUTPUT_LATENCY_MS else 0L
                val syncedPosUs = ((shownPosMs - offsetMs.toDouble() - postSyncBiasMs.toDouble()) * 1_000.0)
                    .toLong()
                    .coerceAtLeast(0L)
                if (isPlaying) {
                    val matched = ReactiveAudioEngine.sampleRtaAtUs(syncedPosUs, mediaIdHash, state.activeFrame)
                    if (!matched) state.activeFrame.decayToSilence(dtSec)
                } else {
                    state.activeFrame.decayToSilence(dtSec)
                }

                if (compareOn && isPlaying && postCapture.isRunning) {
                    val preHasSignal = !state.activeFrame.isZero() && !state.activeFrame.isBelowSilenceGate()
                    postCapture.checkSilenceFallback(
                        context = context,
                        fallbackSessionId = audioSessionIdRef.value,
                        preSignalActive = preHasSignal,
                    )
                    var fresh = false
                    postCapture.pollLatestDelayed(
                        btDelayMs = offsetMs.toLong(),
                        lastConsumedSeq = lastPostSeq,
                        dst = postFftScratch,
                    ) { seq, byteCount, srHz, isFresh ->
                        fresh = isFresh
                        if (byteCount >= 64) {
                            lastPostSeq = seq
                            postProcessor.ingestVisualizerFftBytes(postFftScratch, byteCount, srHz)
                        }
                    }
                    if (fresh) {
                        val stepped = postProcessor.stepFrame(dtSec, state.activeFrame, state.postFrame)
                        state.postSignalActive = stepped
                    } else {
                        state.postFrame.decayToSilence(dtSec)
                        if (state.postFrame.isZero()) state.postSignalActive = false
                    }
                } else {
                    state.postFrame.decayToSilence(dtSec)
                    if (!compareOn || state.postFrame.isZero()) state.postSignalActive = false
                }

                state.stepSilenceGate(dtSec, playing = isPlaying)
                val effectiveGhost = resolveEffectiveGhostPeakEnabled(
                    ghostPeakRequested = ghostEnabledRef.value,
                    dspCompareEnabled = compareOn,
                )
                state.stepGhostPeaks(dtSec, playing = isPlaying, enabled = effectiveGhost)
                state.frameTick.longValue++

                if (!isPlaying && state.isAtRest()) {
                    state.resetToSilence()
                    keepRunning = false
                }
            }
            if (!keepRunning) break
        }
    }

    return state
}

/**
 * 플레이어 루트 하단과 `OPUS 774` 타임스탬프 행 하단 사이 실측 간격에서 [RtaConfig.OPUS_CLEARANCE_DP](`14.dp`)
 * 여유를 확보한 RTA 최대 무대 높이를 계산합니다 (세로 최대 `155.dp`, 가로 `WidePlayer` 최대 `112.dp`).
 */
internal fun computeRtaStageHeightDp(
    rootBottomPx: Float,
    scrubberBottomPx: Float,
    density: Float,
    wide: Boolean,
): Dp {
    val ceilingCap = if (wide) RtaConfig.WIDE_MAX_HEIGHT_DP else RtaConfig.MAX_HEIGHT_DP
    if (wide || density <= 0f || rootBottomPx <= 0f || scrubberBottomPx <= 0f || rootBottomPx <= scrubberBottomPx) {
        return ceilingCap.dp
    }
    val availableDp = (rootBottomPx - scrubberBottomPx) / density - RtaConfig.OPUS_CLEARANCE_DP
    return min(ceilingCap, availableDp).coerceAtLeast(32f).dp
}

/**
 * 다크 플레이어 환경에서 확장 RTA(`~155.dp`) 위로 올라오는 트랜스포트·하단 4아이콘의 광학 가독성을 보호하기 위해
 * 미세 다크 헤일로(`#09090B @ 45%`, 블러 반경 `10.dp`) 활성화 여부를 하위 컨트롤러에 전달합니다.
 */
internal val LocalRtaOpticalHaloEnabled = compositionLocalOf { false }

/**
 * 컨트롤러 광학 가독성 보호용 초박형 다크 헤일로 (`#09090B @ 45%`, 외곽 `+10.dp` 소프트 페더).
 * - `#09090B` 순흑 배경에서는 배경과 완벽히 동화되어 보이지 않으면서, 뒤를 스쳐 지나가는
 *   RTA 능선만 부드럽게 45% 감쇠시켜 아이콘 실루엣과 터치 인지를 100% 선명하게 유지합니다.
 * - 반드시 `.clip(...)` 이전에 적용하여 외곽 `+10.dp` 소프트 페더가 잘리지 않도록 유지합니다.
 * - `drawWithCache`로 RadialGradient Brush를 사전 캐싱하여 프레임당 GC 할당 0을 유지합니다.
 */
internal fun Modifier.noctOpticalControlHalo(
    enabled: Boolean = true,
    blurPadding: Dp = RtaConfig.CONTROL_HALO_BLUR_DP.dp,
    haloAlpha: Float = RtaConfig.CONTROL_HALO_ALPHA,
): Modifier {
    if (!enabled || haloAlpha <= 0.002f) return this
    return this.drawWithCache {
        val padPx = blurPadding.toPx()
        val radius = max(size.width, size.height) * 0.5f + padPx
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val base = ObsidianColors.Canvas
        val haloBrush = Brush.radialGradient(
            0.00f to base.copy(alpha = haloAlpha),
            0.48f to base.copy(alpha = haloAlpha * 0.68f),
            0.78f to base.copy(alpha = haloAlpha * 0.24f),
            1.00f to Color.Transparent,
            center = center,
            radius = radius.coerceAtLeast(1f),
        )
        onDrawBehind {
            drawCircle(
                brush = haloBrush,
                radius = radius,
                center = center,
            )
        }
    }
}

/**
 * NOCT v3.0 Mastering Horizon RTA v2 단일 호이스팅 GPU 가속 풀블리드 레이어 + 라이카 1옥타브 Hz 눈금.
 * - `PlayerScaffold` 루트 하단에 단 1개만 배치되며, `heightScaleProvider`·`alphaScaleProvider`를
 *   Draw Phase(`onDrawBehind`)에서만 읽어 5개 뷰 전환 시 리컴포지션 0회 · 320ms 연속 모핑을 수행합니다.
 * - 단일 모드 (`dspCompareEnabled == false`): 앨범 틴트 스모크 채움 + 메인 실선 + 선택적 고스트 피크 홀드.
 * - 2-Trace 비교 모드 (`dspCompareEnabled == true` & Post 활성):
 *   1. 고스트 피크 홀드 자동 숨김 (화면 최대 2곡선 원칙)
 *   2. Post-DSP 하단 스모크 (`white @ 0.09f -> 0.01f`) + `1.15.dp` 실버-화이트 곡선 (`0.42..0.50f`)
 *   3. 부스트 Delta Fill (`Post > Pre`): 쿨 플래티넘 (`#DCE3EC @ 0.16f`) Dual-Clip GPU 렌더링
 *   4. 컷 Delta Fill (`Post < Pre`): 웜 앰버 (`#D49A5A @ 0.09f`) Dual-Clip GPU 렌더링
 *   5. Pre-DSP 레퍼런스: 채움 없음 · `0.75.dp` 극세사 고스트 실선 (`white @ 0.20f`)
 * - 하단 Hz 눈금 (`freqScaleEnabled && freqScaleVisible`):
 *   시스템 하단 제스처 바 인셋 + `2.dp` 위 바닥선에 1옥타브 ISO 10밴드 + 반옥타브 버니어 틱 각인
 *   (`Geist Mono 8.sp`, 재생 `0.24f` -> 일시정지 `0.08f` 호흡 감광).
 */
@Composable
internal fun MasteringHorizonRtaLayer(
    state: MasteringHorizonRtaState?,
    visible: Boolean,
    albumTint: Color,
    ghostPeakEnabled: Boolean,
    modifier: Modifier = Modifier,
    maxHeightDp: Dp = RtaConfig.MAX_HEIGHT_DP.dp,
    heightScaleProvider: () -> Float = { 1f },
    alphaScaleProvider: () -> Float = { 1f },
    dspCompareEnabled: Boolean = false,
    freqScaleEnabled: Boolean = false,
    freqScaleVisible: Boolean = false,
    isPlaying: Boolean = true,
) {
    val visAlphaState = animateFloatAsState(
        targetValue = if (state != null && visible) 1f else 0f,
        animationSpec = tween(durationMillis = RtaConfig.MORPH_DURATION_MS, easing = FastOutSlowInEasing),
        label = "masteringHorizonRtaAlpha",
    )
    val smoothTint by animateColorAsState(
        targetValue = albumTint,
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "masteringHorizonRtaTint",
    )
    if (state == null && visAlphaState.value <= 0.002f) return
    val rtaState = state ?: return
    val safeHeight = maxHeightDp.coerceIn(32.dp, RtaConfig.MAX_HEIGHT_DP.dp)
    val effectiveGhost = resolveEffectiveGhostPeakEnabled(ghostPeakEnabled, dspCompareEnabled)
    val density = LocalDensity.current
    val view = LocalView.current
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(safeHeight),
    ) {
        val containerWidthDp = maxWidth.value
        val cornerSafePadDp = remember(view, navBottomDp, density.density, containerWidthDp) {
            val navBottomPx = with(density) { navBottomDp.toPx() }
            val (blRadiusPx, brRadiusPx) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val insets = view.rootWindowInsets
                val bl = insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f
                val br = insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f
                bl to br
            } else {
                0f to 0f
            }
            RtaConfig.computeBottomCornerSafeHorizontalPaddingDp(
                bottomLeftRadiusPx = blRadiusPx,
                bottomRightRadiusPx = brRadiusPx,
                navBarBottomPx = navBottomPx,
                density = density.density,
                screenWidthDp = containerWidthDp,
            ).dp
        }

        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = cornerSafePadDp)
                .testTag("mastering_horizon_rta")
                .drawWithCache {
                    val strokePath = Path()
                    val fillPath = Path()
                    val ghostPath = Path()
                    val postStrokePath = Path()
                    val postFillPath = Path()
                    val preUpperClipPath = Path()
                    val postUpperClipPath = Path()

                    val topInsetPx = 1.5.dp.toPx()
                    val mainStroke = Stroke(
                        width = RtaConfig.STROKE_WIDTH_DP.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    val ghostStroke = Stroke(
                        width = RtaConfig.GHOST_PEAK_STROKE_DP.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    val preRefStroke = Stroke(
                        width = RtaConfig.PRE_TRACE_STROKE_DP.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    val postMainStroke = Stroke(
                        width = RtaConfig.POST_TRACE_STROKE_DP.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    // 바닥선(y = size.height) 위 잔여 수평 가로실·틴트 글로우를 100% 소거하는 사전 캐시 수직 알파 페이드
                    val floorFadePx = RtaConfig.RTA_FLOOR_FADE_DP.dp.toPx()
                    val floorZeroPx = RtaConfig.RTA_FLOOR_ZERO_DP.dp.toPx()
                    val fadeStartFrac = ((size.height - floorFadePx) / size.height.coerceAtLeast(1f))
                        .coerceIn(0.70f, 0.98f)
                    val fadeZeroFrac = ((size.height - floorZeroPx) / size.height.coerceAtLeast(1f))
                        .coerceIn(fadeStartFrac + 0.005f, 0.995f)
                    val strokeFadeBrush = Brush.verticalGradient(
                        0.0f to Color.White,
                        fadeStartFrac to Color.White,
                        fadeZeroFrac to Color.Transparent,
                        1.0f to Color.Transparent,
                        startY = 0f,
                        endY = size.height,
                    )
                    val fillBrush = Brush.verticalGradient(
                        0.0f to smoothTint.copy(alpha = RtaConfig.FILL_TOP_ALPHA),
                        fadeStartFrac to smoothTint.copy(alpha = RtaConfig.FILL_TOP_ALPHA * 0.14f),
                        fadeZeroFrac to Color.Transparent,
                        1.0f to Color.Transparent,
                        startY = topInsetPx,
                        endY = size.height,
                    )
                    val postSmokeBrush = Brush.verticalGradient(
                        0.0f to Color.White.copy(alpha = RtaConfig.POST_FILL_TOP_ALPHA),
                        fadeStartFrac to Color.White.copy(alpha = RtaConfig.POST_FILL_TOP_ALPHA * 0.14f),
                        fadeZeroFrac to Color.Transparent,
                        1.0f to Color.Transparent,
                        startY = topInsetPx,
                        endY = size.height,
                    )
                    val boostDeltaColor = Color(RtaConfig.BOOST_DELTA_COLOR_ARGB)
                    val cutDeltaColor = Color(RtaConfig.CUT_DELTA_COLOR_ARGB)
                    val boostDeltaBrush = Brush.verticalGradient(
                        0.0f to boostDeltaColor.copy(alpha = RtaConfig.BOOST_DELTA_ALPHA),
                        fadeStartFrac to boostDeltaColor.copy(alpha = RtaConfig.BOOST_DELTA_ALPHA),
                        fadeZeroFrac to Color.Transparent,
                        1.0f to Color.Transparent,
                        startY = 0f,
                        endY = size.height,
                    )
                    val cutDeltaBrush = Brush.verticalGradient(
                        0.0f to cutDeltaColor.copy(alpha = RtaConfig.CUT_DELTA_ALPHA),
                        fadeStartFrac to cutDeltaColor.copy(alpha = RtaConfig.CUT_DELTA_ALPHA),
                        fadeZeroFrac to Color.Transparent,
                        1.0f to Color.Transparent,
                        startY = 0f,
                        endY = size.height,
                    )

                    onDrawBehind {
                        @Suppress("UNUSED_VARIABLE")
                        val tick = rtaState.frameTick.longValue
                        val morphHeight = heightScaleProvider().coerceIn(0f, 1f)
                        val morphAlpha = alphaScaleProvider().coerceIn(0f, 1f)
                        val gateAlpha = rtaState.silenceGateAlpha.coerceIn(0f, 1f)
                        val vis = visAlphaState.value * morphAlpha * gateAlpha
                        if (vis <= 0.002f || morphHeight <= 0.002f || rtaState.isAtRest()) return@onDrawBehind

                        val dualTraceActive = dspCompareEnabled &&
                            rtaState.postSignalActive &&
                            !rtaState.postFrame.isZero() &&
                            !rtaState.activeFrame.isZero()

                        if (dualTraceActive) {
                            populateMasteringHorizonPaths(
                                vertices = rtaState.activeFrame.vertices,
                                width = size.width,
                                height = size.height,
                                topInsetPx = topInsetPx,
                                strokePath = strokePath,
                                fillPath = fillPath,
                                heightScale = morphHeight,
                                upperClipPath = preUpperClipPath,
                            )
                            populateMasteringHorizonPaths(
                                vertices = rtaState.postFrame.vertices,
                                width = size.width,
                                height = size.height,
                                topInsetPx = topInsetPx,
                                strokePath = postStrokePath,
                                fillPath = postFillPath,
                                heightScale = morphHeight,
                                upperClipPath = postUpperClipPath,
                            )

                            // 1. Post-DSP 하단 스모크 채움 (white @ 0.09f -> 바닥선 전 0.00f 완전 소거)
                            drawPath(
                                path = postFillPath,
                                brush = postSmokeBrush,
                                alpha = vis,
                            )

                            // 2. Boost Delta Fill (Post > Pre): Above(Pre) ∩ PostFill -> 쿨 플래티넘 (#DCE3EC @ 0.16f)
                            clipPath(preUpperClipPath) {
                                drawPath(
                                    path = postFillPath,
                                    brush = boostDeltaBrush,
                                    alpha = vis,
                                )
                            }

                            // 3. Cut Delta Fill (Post < Pre): Above(Post) ∩ PreFill -> 웜 앰버 (#D49A5A @ 0.09f)
                            clipPath(postUpperClipPath) {
                                drawPath(
                                    path = fillPath,
                                    brush = cutDeltaBrush,
                                    alpha = vis,
                                )
                            }

                            // 4. Pre-DSP (원음 레퍼런스): 채움 없음 · 0.75.dp 극세사 고스트 실선 (바닥선 잔류 0)
                            drawPath(
                                path = strokePath,
                                brush = strokeFadeBrush,
                                alpha = (RtaConfig.PRE_TRACE_ALPHA * vis).coerceIn(0f, 1f),
                                style = preRefStroke,
                            )

                            // 5. Post-DSP (메인 출력): 1.15.dp 선명한 실버-화이트 곡선 (바닥선 잔류 0)
                            val postPeakBoost = (RtaConfig.POST_TRACE_PEAK_ALPHA - RtaConfig.POST_TRACE_BASE_ALPHA) *
                                rtaState.postFrame.peakEnergy.coerceIn(0f, 1f)
                            val postAlpha = ((RtaConfig.POST_TRACE_BASE_ALPHA + postPeakBoost) * vis).coerceIn(0f, 1f)
                            drawPath(
                                path = postStrokePath,
                                brush = strokeFadeBrush,
                                alpha = postAlpha,
                                style = postMainStroke,
                            )
                        } else {
                            if (!rtaState.activeFrame.isZero()) {
                                populateMasteringHorizonPaths(
                                    vertices = rtaState.activeFrame.vertices,
                                    width = size.width,
                                    height = size.height,
                                    topInsetPx = topInsetPx,
                                    strokePath = strokePath,
                                    fillPath = fillPath,
                                    heightScale = morphHeight,
                                )
                                drawPath(
                                    path = fillPath,
                                    brush = fillBrush,
                                    alpha = vis,
                                )
                                val peakBoost = (RtaConfig.STROKE_PEAK_ALPHA - RtaConfig.STROKE_BASE_ALPHA) *
                                    rtaState.activeFrame.peakEnergy.coerceIn(0f, 1f)
                                val strokeAlpha = ((RtaConfig.STROKE_BASE_ALPHA + peakBoost) * vis).coerceIn(0f, 1f)
                                drawPath(
                                    path = strokePath,
                                    brush = strokeFadeBrush,
                                    alpha = strokeAlpha,
                                    style = mainStroke,
                                )
                            }

                            if (effectiveGhost && rtaState.ghostPeakMax >= RtaConfig.PAUSE_ZERO_EPSILON) {
                                populateMasteringHorizonPaths(
                                    vertices = rtaState.ghostPeaks,
                                    width = size.width,
                                    height = size.height,
                                    topInsetPx = topInsetPx,
                                    strokePath = ghostPath,
                                    fillPath = null,
                                    heightScale = morphHeight,
                                )
                                drawPath(
                                    path = ghostPath,
                                    brush = strokeFadeBrush,
                                    alpha = (RtaConfig.GHOST_PEAK_ALPHA * vis).coerceIn(0f, 1f),
                                    style = ghostStroke,
                                )
                            }
                        }
                    }
                },
        )

        if (freqScaleEnabled) {
            NoctLogFreqScaleOverlay(
                visible = visible && freqScaleVisible,
                isPlaying = isPlaying,
                horizontalSafePadding = cornerSafePadDp,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/**
 * 라이카·브라운 계기판 감성의 하단 1옥타브 정밀 로그 Hz 눈금 오버레이 (GC 할당 0).
 * - 위치: 시스템 하단 제스처 바 인셋 바로 위(`bottom = navBarInset + 2.dp`), RTA 0dB 바닥선 밀착.
 * - 좌우 모서리 안전 여백([horizontalSafePadding]): RTA 곡선과 1:1 동일한 대칭 좌우 여백을 적용해
 *   곡률 디스플레이 모서리에서도 `31`~`16K` 전체가 잘림 없이 RTA 피크와 정확히 수직 정렬됩니다.
 * - 주 눈금(10개, 1옥타브 정확 균등 `10.03%`): `31 · 63 · 125 · 250 · 500 · 1K · 2K · 4K · 8K · 16K`
 *   + 각 숫자 바로 위 `1.dp × 3.dp` (`white @ 0.16f`) 수직 극세 틱.
 * - 보조 버니어 틱(9개, 반옥타브 중간점): `0.75.dp × 2.dp` (`white @ 0.10f`) 마이크로 틱(라벨 없음).
 * - 타이포: `Geist Mono`, `8.sp`, ALL CAPS, 재생 시 `0.24f` -> 일시정지 시 `0.08f`로 부드럽게 호흡 감광.
 */
@Composable
internal fun NoctLogFreqScaleOverlay(
    visible: Boolean,
    isPlaying: Boolean,
    horizontalSafePadding: Dp = RtaConfig.RTA_MIN_CORNER_SAFE_PAD_DP.dp,
    modifier: Modifier = Modifier,
) {
    val targetLabelAlpha = when {
        !visible -> 0f
        isPlaying -> RtaConfig.FREQ_SCALE_ACTIVE_ALPHA
        else -> RtaConfig.FREQ_SCALE_PAUSED_ALPHA
    }
    val labelAlpha by animateFloatAsState(
        targetValue = targetLabelAlpha,
        animationSpec = tween(durationMillis = RtaConfig.MORPH_DURATION_MS, easing = FastOutSlowInEasing),
        label = "noctFreqScaleAlpha",
    )
    if (labelAlpha <= 0.002f) return

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = remember {
        TextStyle(
            fontFamily = ObsidianFonts.TechnicalMono,
            fontWeight = FontWeight.Normal,
            fontSize = RtaConfig.FREQ_SCALE_LABEL_SP.sp,
            letterSpacing = 0.2.sp,
            fontFeatureSettings = "tnum",
        )
    }
    val measuredLabels = remember(textMeasurer, labelStyle) {
        RtaConfig.MAJOR_OCTAVE_TICKS.map { tick ->
            tick to textMeasurer.measure(tick.label, style = labelStyle)
        }
    }

    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = horizontalSafePadding,
                end = horizontalSafePadding,
                bottom = navBottom + RtaConfig.FREQ_SCALE_BOTTOM_INSET_EXTRA_DP.dp,
            )
            .height(15.dp)
            .testTag("noct_rta_freq_scale")
            .drawWithCache {
                val majorTickW = RtaConfig.FREQ_SCALE_MAJOR_TICK_WIDTH_DP.dp.toPx()
                val majorTickH = RtaConfig.FREQ_SCALE_MAJOR_TICK_HEIGHT_DP.dp.toPx()
                val minorTickW = RtaConfig.FREQ_SCALE_MINOR_TICK_WIDTH_DP.dp.toPx()
                val minorTickH = RtaConfig.FREQ_SCALE_MINOR_TICK_HEIGHT_DP.dp.toPx()
                val labelTopY = majorTickH + 1.5.dp.toPx()
                onDrawBehind {
                    val alpha = labelAlpha.coerceIn(0f, RtaConfig.FREQ_SCALE_ACTIVE_ALPHA)
                    if (alpha <= 0.002f) return@onDrawBehind
                    val breathRatio = (alpha / RtaConfig.FREQ_SCALE_ACTIVE_ALPHA).coerceIn(0f, 1f)
                    val majorTickColor = Color.White.copy(alpha = RtaConfig.FREQ_SCALE_MAJOR_TICK_ALPHA * breathRatio)
                    val minorTickColor = Color.White.copy(alpha = RtaConfig.FREQ_SCALE_MINOR_TICK_ALPHA * breathRatio)
                    val textColor = Color.White.copy(alpha = alpha)

                    // 1. 반옥타브 보조 버니어 틱 (9개, 라벨 없음)
                    val minorTop = (majorTickH - minorTickH).coerceAtLeast(0f)
                    for (normX in RtaConfig.MINOR_HALF_OCTAVE_TICKS_X) {
                        val x = normX * size.width
                        drawLine(
                            color = minorTickColor,
                            start = Offset(x, minorTop),
                            end = Offset(x, majorTickH),
                            strokeWidth = minorTickW,
                        )
                    }

                    // 2. 1옥타브 ISO 10밴드 주 눈금 틱 + Geist Mono 8.sp 라벨 (1:1 RTA 수직 정렬)
                    for ((tick, layoutResult) in measuredLabels) {
                        val x = tick.normalizedX * size.width
                        drawLine(
                            color = majorTickColor,
                            start = Offset(x, 0f),
                            end = Offset(x, majorTickH),
                            strokeWidth = majorTickW,
                        )
                        val textW = layoutResult.size.width.toFloat()
                        val textLeft = x - textW * 0.5f
                        drawText(
                            textLayoutResult = layoutResult,
                            color = textColor,
                            topLeft = Offset(textLeft, labelTopY),
                        )
                    }
                }
            },
    )
}
