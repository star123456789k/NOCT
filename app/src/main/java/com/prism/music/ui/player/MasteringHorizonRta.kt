package com.prism.music.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prism.music.custom.AudioSyncPresetStore
import com.prism.music.custom.CustomMoodEffects
import com.prism.music.playback.MasteringRtaFrame
import com.prism.music.playback.ReactiveAudioEngine
import com.prism.music.playback.RtaConfig
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.obsidian.ObsidianColors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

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
) {
    strokePath.reset()
    fillPath?.reset()
    val n = vertices.size
    if (n < 2 || width <= 0f || height <= 0f) return

    val usableHeight = (height - topInsetPx).coerceAtLeast(0f)
    val dx = width / (n - 1).toFloat()

    var x0 = 0f
    var y0 = height - vertices[0].coerceIn(0f, 1f) * usableHeight
    strokePath.moveTo(x0, y0)
    fillPath?.moveTo(x0, y0)

    for (i in 1 until n) {
        val x1 = if (i == n - 1) width else i * dx
        val y1 = height - vertices[i].coerceIn(0f, 1f) * usableHeight
        val midX = (x0 + x1) * 0.5f
        strokePath.cubicTo(midX, y0, midX, y1, x1, y1)
        fillPath?.cubicTo(midX, y0, midX, y1, x1, y1)
        x0 = x1
        y0 = y1
    }

    if (fillPath != null) {
        fillPath.lineTo(width, height)
        fillPath.lineTo(0f, height)
        fillPath.close()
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
    val ghostPeaks = FloatArray(vertexCount)
    private val ghostHoldTimers = FloatArray(vertexCount)
    var ghostPeakMax: Float = 0f
        private set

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
        var maxPeak = 0f
        for (i in 0 until vertexCount) {
            val cur = activeFrame.vertices[i]
            var g = ghostPeaks[i]
            if (playing) {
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

    /** 메인 곡선과 고스트 피크 모두 완전 무음(0px)에 도달했는지 여부. */
    fun isAtRest(): Boolean =
        activeFrame.isZero() && ghostPeakMax < RtaConfig.PAUSE_ZERO_EPSILON

    fun resetToSilence() {
        activeFrame.clear()
        ghostPeaks.fill(0f)
        ghostHoldTimers.fill(0f)
        ghostPeakMax = 0f
        frameTick.longValue++
    }
}

/**
 * 60fps Mastering Horizon RTA 라이프사이클 · 블루투스 싱크 · 0fps 유휴 절전 컨트롤러.
 * - 일시정지/정지 시 ~350ms 탄도 감쇠 후 `withFrameNanos` 루프를 즉시 종료(0fps, 잔여 노이즈 0px).
 * - 비활성/패널/MV/백그라운드 시 `ReactiveAudioEngine.releaseRta()`로 4096-pt FFT 워커 즉시 휴면.
 */
@Composable
internal fun rememberMasteringHorizonRtaState(
    enabled: Boolean,
    ghostPeakEnabled: Boolean,
    songId: String,
    isPlaying: Boolean,
    visible: Boolean,
    reduceMotion: Boolean,
): MasteringHorizonRtaState? {
    if (!enabled || reduceMotion) return null

    val pc = LocalContainer.current.player
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val audioSyncOffsetMs by AudioSyncPresetStore.observeActiveOffsetMs(context).collectAsState()
    val audioSyncOffsetRef = rememberUpdatedState(audioSyncOffsetMs)
    val ghostEnabledRef = rememberUpdatedState(ghostPeakEnabled)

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
    val renderEligible = visible && lifecycleStarted && !overlayPaused
    val audioActive = renderEligible && isPlaying
    val state = remember { MasteringHorizonRtaState(RtaConfig.VERTEX_COUNT) }

    DisposableEffect(audioActive) {
        if (audioActive) {
            ReactiveAudioEngine.acquireRta()
            onDispose { ReactiveAudioEngine.releaseRta() }
        } else {
            onDispose { }
        }
    }

    DisposableEffect(renderEligible) {
        if (!renderEligible) state.resetToSilence()
        onDispose { }
    }

    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(renderEligible, isPlaying, songId, jumps) {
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

                val offsetMs = AudioSyncPresetStore.clampOffsetMs(audioSyncOffsetRef.value)
                val syncedPosUs = ((shownPosMs - offsetMs.toDouble()) * 1_000.0).toLong().coerceAtLeast(0L)
                if (isPlaying) {
                    val matched = ReactiveAudioEngine.sampleRtaAtUs(syncedPosUs, mediaIdHash, state.activeFrame)
                    if (!matched) state.activeFrame.decayToSilence(dtSec)
                } else {
                    state.activeFrame.decayToSilence(dtSec)
                }
                state.stepGhostPeaks(dtSec, playing = isPlaying, enabled = ghostEnabledRef.value)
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
 * NOCT v3.0 Mastering Horizon RTA v2 GPU 가속 풀블리드 레이어.
 * - 좌우 패딩 `0.dp`, 최대 높이 `~155.dp` (`OPUS 774` 타임스탬프 하단 `14.dp` 아래까지 동적 클램핑), `zIndex(0.5f)` 하단 레이어.
 * - `drawWithCache`로 Path 3개·Stroke 2개·세로 그라데이션 Brush를 사전 캐싱하여 프레임당 GC 할당 0 유지.
 * - 능선: `1.1.dp`, `#FFFFFF @ 0.34~0.42f` / 면 Fill: 앨범 테마색 스모크 `12% → 2%` / 고스트 피크: `0.5.dp`, `#FFFFFF @ 0.12f`.
 */
@Composable
internal fun MasteringHorizonRtaLayer(
    state: MasteringHorizonRtaState?,
    visible: Boolean,
    albumTint: Color,
    ghostPeakEnabled: Boolean,
    modifier: Modifier = Modifier,
    maxHeightDp: Dp = RtaConfig.MAX_HEIGHT_DP.dp,
) {
    val visAlphaState = animateFloatAsState(
        targetValue = if (state != null && visible) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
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

    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(safeHeight)
            .testTag("mastering_horizon_rta")
            .drawWithCache {
                val strokePath = Path()
                val fillPath = Path()
                val ghostPath = Path()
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
                val fillBrush = Brush.verticalGradient(
                    0.0f to smoothTint.copy(alpha = RtaConfig.FILL_TOP_ALPHA),
                    1.0f to smoothTint.copy(alpha = RtaConfig.FILL_BOTTOM_ALPHA),
                    startY = topInsetPx,
                    endY = size.height,
                )
                onDrawBehind {
                    @Suppress("UNUSED_VARIABLE")
                    val tick = rtaState.frameTick.longValue
                    val vis = visAlphaState.value
                    if (vis <= 0.002f || rtaState.isAtRest()) return@onDrawBehind

                    if (!rtaState.activeFrame.isZero()) {
                        populateMasteringHorizonPaths(
                            vertices = rtaState.activeFrame.vertices,
                            width = size.width,
                            height = size.height,
                            topInsetPx = topInsetPx,
                            strokePath = strokePath,
                            fillPath = fillPath,
                        )
                        drawPath(
                            path = fillPath,
                            brush = fillBrush,
                            alpha = vis,
                        )
                        val peakBoost = (RtaConfig.STROKE_PEAK_ALPHA - RtaConfig.STROKE_BASE_ALPHA) *
                            rtaState.activeFrame.peakEnergy.coerceIn(0f, 1f)
                        val strokeAlpha = (RtaConfig.STROKE_BASE_ALPHA + peakBoost) * vis
                        drawPath(
                            path = strokePath,
                            color = Color.White.copy(alpha = strokeAlpha),
                            style = mainStroke,
                        )
                    }

                    if (ghostPeakEnabled && rtaState.ghostPeakMax >= RtaConfig.PAUSE_ZERO_EPSILON) {
                        populateMasteringHorizonPaths(
                            vertices = rtaState.ghostPeaks,
                            width = size.width,
                            height = size.height,
                            topInsetPx = topInsetPx,
                            strokePath = ghostPath,
                            fillPath = null,
                        )
                        drawPath(
                            path = ghostPath,
                            color = Color.White.copy(alpha = RtaConfig.GHOST_PEAK_ALPHA * vis),
                            style = ghostStroke,
                        )
                    }
                }
            },
    )
}
