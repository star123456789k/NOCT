package com.prism.music.ui.player

import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.LinearGradient as AndroidLinearGradient
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient as AndroidRadialGradient
import android.graphics.RectF as AndroidRectF
import android.graphics.Shader as AndroidShader
import android.os.Build
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.palette.graphics.Palette
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.playback.ReactiveAudioEngine
import com.prism.music.playback.ReactiveAudioFrame
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * View.requestedFrameRate(120f) 참조 카운터 게이트 (API 35+).
 * 비주얼라이저와 분위기 이펙트 레이어가 독립적으로 켜지고 꺼져도 한쪽 해제 시 다른 쪽의 120Hz 요청이 덮어써지지 않습니다.
 */
internal object FrameRate120Gate {
    private class RefState(var count: Int = 0, var baseline: Float = 0f)
    private val owners = WeakHashMap<View, RefState>()

    fun acquire(view: View) {
        if (Build.VERSION.SDK_INT < 35) return
        val st = owners.getOrPut(view) { RefState(0, view.requestedFrameRate) }
        if (st.count == 0) {
            st.baseline = view.requestedFrameRate
            view.requestedFrameRate = 120f
        }
        st.count++
    }

    fun release(view: View) {
        if (Build.VERSION.SDK_INT < 35) return
        val st = owners[view] ?: return
        st.count--
        if (st.count <= 0) {
            view.requestedFrameRate = st.baseline
            owners.remove(view)
        }
    }
}

private inline fun withArgbAlpha(rgbInt: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (a shl 24) or (rgbInt and 0x00FFFFFF)
}

/**
 * 120fps 비주얼라이저 제로-할당 네이티브 드로잉 캐시 (Paint · Path · Shader · Contour).
 */
internal class ReactiveDrawCache {
    private fun makeScreenPaint(style: AndroidPaint.Style): AndroidPaint =
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            this.style = style
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                blendMode = AndroidBlendMode.SCREEN
            } else {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            }
        }

    val screenFillPaint: AndroidPaint = makeScreenPaint(AndroidPaint.Style.FILL)
    val screenStrokePaint: AndroidPaint = makeScreenPaint(AndroidPaint.Style.STROKE)
    val srcFillPaint: AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
    }
    val srcStrokePaint: AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.STROKE
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
    }

    val nativeWavePath: AndroidPath = AndroidPath()
    val nativeFillPath: AndroidPath = AndroidPath()
    val nativeEchoPath: AndroidPath = AndroidPath()
    val tempRect: AndroidRectF = AndroidRectF()

    // 정규화 알파 비율 기반 RadialGradient 캐시 (paint.alpha로 매 프레임 투명도 조절 -> 할당 0)
    private val radialKeys = LongArray(4)
    private val radialShaders = arrayOfNulls<AndroidShader>(4)
    private val tmpColors3 = IntArray(3)
    private val tmpStops3 = floatArrayOf(0f, 0.5f, 1f)

    fun radial3(
        slot: Int,
        cx: Float,
        cy: Float,
        radius: Float,
        c0Argb: Int,
        stop1: Float,
        c1Argb: Int,
        c2Argb: Int,
        cxBucket: Int = (cx / 6f).toInt(),
        cyBucket: Int = (cy / 6f).toInt(),
    ): AndroidShader {
        val rSafe = radius.coerceAtLeast(1f)
        val rB = (rSafe / 4f).toInt()
        val sB = (stop1 * 100f).toInt()
        var k = (slot.toLong() + 17L) * -7046029254386353131L
        k = (k xor cxBucket.toLong()) * -7046029254386353131L
        k = (k xor cyBucket.toLong()) * -7046029254386353131L
        k = (k xor rB.toLong()) * -7046029254386353131L
        k = (k xor sB.toLong()) * -7046029254386353131L
        k = (k xor c0Argb.toLong()) * -7046029254386353131L
        k = (k xor c1Argb.toLong()) * -7046029254386353131L
        val existing = radialShaders[slot]
        if (existing != null && radialKeys[slot] == k) return existing
        tmpColors3[0] = c0Argb
        tmpColors3[1] = c1Argb
        tmpColors3[2] = c2Argb and 0x00FFFFFF
        tmpStops3[0] = 0f
        tmpStops3[1] = stop1
        tmpStops3[2] = 1f
        val created = AndroidRadialGradient(cx, cy, rSafe, tmpColors3.clone(), tmpStops3.clone(), AndroidShader.TileMode.CLAMP)
        radialKeys[slot] = k
        radialShaders[slot] = created
        return created
    }

    // 4면 통짜 스펙트럼 LinearGradient 캐시 (paint.alpha로 가시성 조절)
    private val sideKeys = LongArray(4)
    private val sideShaders = arrayOfNulls<AndroidShader>(4)

    fun bassSideGradient(
        side: Int,
        w: Float,
        h: Float,
        gradReach: Float,
        edgeInsetPx: Float,
        deepRgb: Int,
        midRgb: Int,
        brightRgb: Int,
    ): AndroidShader {
        var k = (side.toLong() + 31L) * -7046029254386353131L
        k = (k xor w.toInt().toLong()) * -7046029254386353131L
        k = (k xor h.toInt().toLong()) * -7046029254386353131L
        k = (k xor gradReach.toInt().toLong()) * -7046029254386353131L
        k = (k xor midRgb.toLong()) * -7046029254386353131L
        val existing = sideShaders[side]
        if (existing != null && sideKeys[side] == k) return existing
        val brightC = withArgbAlpha(brightRgb, 0.94f)
        val midC = withArgbAlpha(midRgb, 0.88f)
        val deepC = withArgbAlpha(deepRgb, 0.82f)
        val created = when (side) {
            0 -> AndroidLinearGradient(0f, -gradReach, 0f, edgeInsetPx, intArrayOf(brightC, midC, deepC), null, AndroidShader.TileMode.CLAMP)
            1 -> AndroidLinearGradient(w - edgeInsetPx, 0f, w + gradReach, 0f, intArrayOf(deepC, midC, brightC), null, AndroidShader.TileMode.CLAMP)
            2 -> AndroidLinearGradient(0f, h - edgeInsetPx, 0f, h + gradReach, intArrayOf(deepC, midC, brightC), null, AndroidShader.TileMode.CLAMP)
            else -> AndroidLinearGradient(-gradReach, 0f, edgeInsetPx, 0f, intArrayOf(brightC, midC, deepC), null, AndroidShader.TileMode.CLAMP)
        }
        sideKeys[side] = k
        sideShaders[side] = created
        return created
    }

    // 소프트 엣지 글로우 4면 LinearGradient 캐시 (paint.alpha로 매 프레임 강도만 갱신 -> 할당 0)
    private val edgeFrameKeys = LongArray(4)
    private val edgeFrameShaders = arrayOfNulls<AndroidShader>(4)

    fun edgeFrameGradient(side: Int, w: Float, h: Float, accentRgb: Int): AndroidShader {
        val rgbOnly = accentRgb and 0x00FFFFFF
        var k = (side.toLong() + 53L) * -7046029254386353131L
        k = (k xor w.toInt().toLong()) * -7046029254386353131L
        k = (k xor h.toInt().toLong()) * -7046029254386353131L
        k = (k xor rgbOnly.toLong()) * -7046029254386353131L
        val existing = edgeFrameShaders[side]
        if (existing != null && edgeFrameKeys[side] == k) return existing
        val topH = (h * 0.26f).coerceAtLeast(1f)
        val sideW = (w * 0.28f).coerceAtLeast(1f)
        val solidC = withArgbAlpha(rgbOnly, 1f)
        val clearC = rgbOnly
        val created = when (side) {
            0 -> AndroidLinearGradient(0f, 0f, 0f, topH, solidC, clearC, AndroidShader.TileMode.CLAMP)
            1 -> AndroidLinearGradient(0f, h - topH, 0f, h, clearC, solidC, AndroidShader.TileMode.CLAMP)
            2 -> AndroidLinearGradient(0f, 0f, sideW, 0f, solidC, clearC, AndroidShader.TileMode.CLAMP)
            else -> AndroidLinearGradient(w - sideW, 0f, w, 0f, clearC, solidC, AndroidShader.TileMode.CLAMP)
        }
        edgeFrameKeys[side] = k
        edgeFrameShaders[side] = created
        return created
    }
}

// ---------------------------------------------------------------------------- 앨범 아트 3색 오로라 팔레트

@Immutable
internal data class AlbumThreeColors(val c0: Color, val c1: Color, val c2: Color)

private val albumThreeCache = object : LinkedHashMap<String, AlbumThreeColors>(0, 0.75f, true) {
    override fun removeEldestEntry(eldest: Map.Entry<String, AlbumThreeColors>) = size > 64
}

private fun tuneAuroraColor(rgb: Int, minLight: Float = 0.34f, maxLight: Float = 0.58f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(rgb, hsl)
    hsl[1] = (hsl[1] * 1.24f).coerceIn(0.42f, 0.94f)
    hsl[2] = hsl[2].coerceIn(minLight, maxLight)
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun shiftHue(color: Color, degrees: Float, lightDelta: Float = 0f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[0] = (hsl[0] + degrees + 360f) % 360f
    hsl[1] = hsl[1].coerceIn(0.45f, 0.92f)
    hsl[2] = (hsl[2] + lightDelta).coerceIn(0.32f, 0.60f)
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun hueDelta(a: Float, b: Float): Float {
    val d = abs(a - b)
    return if (d > 180f) 360f - d else d
}

@Composable
internal fun rememberAlbumThreeColors(url: String?, fallbackAccent: Color): AlbumThreeColors {
    val context = LocalContext.current
    val defaultSet = remember(fallbackAccent) {
        AlbumThreeColors(
            c0 = tuneAuroraColor(fallbackAccent.toArgb(), 0.36f, 0.56f),
            c1 = shiftHue(fallbackAccent, 42f, -0.04f),
            c2 = shiftHue(fallbackAccent, -46f, -0.06f),
        )
    }
    var raw by remember(url) {
        mutableStateOf(url?.let { synchronized(albumThreeCache) { albumThreeCache[it] } })
    }
    LaunchedEffect(url) {
        if (url == null) {
            raw = null
            return@LaunchedEffect
        }
        synchronized(albumThreeCache) { albumThreeCache[url] }?.let {
            raw = it
            return@LaunchedEffect
        }
        val built = withContext(Dispatchers.Default) {
            runCatching {
                val bmp = decodeSmall(context, url, 128) ?: return@runCatching null
                val palette = Palette.from(bmp).maximumColorCount(16).clearFilters().generate()
                val swatches = palette.swatches
                    .filter { it.population > 0 }
                    .sortedByDescending { sw ->
                        val hsl = FloatArray(3)
                        ColorUtils.colorToHSL(sw.rgb, hsl)
                        val lightWeight = when {
                            hsl[2] < 0.08f -> 0.25f
                            hsl[2] > 0.92f -> 0.35f
                            else -> 1f
                        }
                        sqrt(sw.population.toFloat()) * (0.30f + hsl[1]) * lightWeight
                    }
                val first = swatches.firstOrNull()?.rgb ?: return@runCatching null
                val h0 = FloatArray(3).also { ColorUtils.colorToHSL(first, it) }[0]
                val second = swatches.drop(1).firstOrNull { sw ->
                    val h = FloatArray(3).also { ColorUtils.colorToHSL(sw.rgb, it) }
                    h[1] >= 0.16f && hueDelta(h[0], h0) >= 28f
                }?.rgb
                val h1 = second?.let { FloatArray(3).also { a -> ColorUtils.colorToHSL(it, a) }[0] } ?: ((h0 + 48f) % 360f)
                val third = swatches.drop(1).firstOrNull { sw ->
                    if (sw.rgb == second) return@firstOrNull false
                    val h = FloatArray(3).also { ColorUtils.colorToHSL(sw.rgb, it) }
                    h[1] >= 0.14f && hueDelta(h[0], h0) >= 24f && hueDelta(h[0], h1) >= 24f
                }?.rgb
                val c0 = tuneAuroraColor(first, 0.36f, 0.58f)
                val c1 = second?.let { tuneAuroraColor(it, 0.34f, 0.56f) } ?: shiftHue(c0, 40f, -0.03f)
                val c2 = third?.let { tuneAuroraColor(it, 0.32f, 0.54f) } ?: shiftHue(c0, -44f, -0.05f)
                AlbumThreeColors(c0, c1, c2).also { synchronized(albumThreeCache) { albumThreeCache[url] = it } }
            }.getOrNull()
        }
        if (built != null) raw = built
    }
    val target = raw ?: defaultSet
    val anim0 by animateColorAsState(target.c0, tween(750, easing = FastOutSlowInEasing), label = "auroraC0")
    val anim1 by animateColorAsState(target.c1, tween(750, easing = FastOutSlowInEasing), label = "auroraC1")
    val anim2 by animateColorAsState(target.c2, tween(750, easing = FastOutSlowInEasing), label = "auroraC2")
    return AlbumThreeColors(anim0, anim1, anim2)
}

// ---------------------------------------------------------------------------- 120fps 오디오 반응형 상태 컨트롤러

/**
 * 120fps 비주얼라이저 실시간 상태 (Draw Phase 전용 읽기 -> 매 프레임 리컴포지션 0회).
 * - [presence] (0f..1f)로 재생 시작 시 부드럽게 페이드인, 일시정지 시 약 0.7초간 우아하게 페이드아웃됩니다.
 */
internal class ReactiveVisualizerState {
    val frameTick = mutableLongStateOf(0L)
    val presenceState = mutableFloatStateOf(0f)
    val drawCache = ReactiveDrawCache()
    val frame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)

    /** 0f(완전 정지) ~ 1f(활성). 일시정지/재개 시 부드러운 페이드 전환 담당. */
    var presence: Float = 0f

    /** 베이스 모드 우주 여행 빛 파티클 속도 배율 (매우 느림 0.35x ~ 초고속 2.25x). */
    @Volatile var bassStarSpeedMultiplier: Float = 1.0f

    /** 베이스 모드 스펙트럼 기준선 오프셋 (-16dp 표지 안쪽 매립 ~ +16dp 바깥쪽 돌출). */
    @Volatile var bassSpectrumOffsetDp: Float = 0f

    /** 멜로디 모드 스타일 전환 (false: 와이드 오로라 / true: 간결한 클래식). */
    @Volatile var melodyClassicBuild42: Boolean = false

    /** AI 가사 심층 해석 감정선 실시간 트래커 (Draw/Animation 전용 읽기 -> 리컴포지션 0회). */
    @Volatile var emotionTracker: com.prism.music.custom.EmotionIntensityTracker? = null

    /** 오토 씬 크로스페이드 진행도 (0f: 멜로디 ↔ 1f: 베이스). */
    var sceneBlend: Float = 0f

    /** 오토 씬 사비/클라이맥스 융합도 (0f: 단독 씬 ↔ 1f: 멜로디+베이스 동시 융합 폭발). */
    var climaxFusion: Float = 0f

    // 오토 씬 실시간 오디오 분류기 상태 (GC 0)
    private var autoKickDensity: Float = 0f
    private var autoBassAvg: Float = 0f
    private var autoMidHighAvg: Float = 0f
    private var autoRmsAvg: Float = 0f
    private var autoTargetBass: Boolean = false
    private var autoTargetClimax: Boolean = false
    private var autoDwellSec: Float = 0f
    private var autoClimaxDwellSec: Float = 0f

    // 보컬 성량 연동 가사 타이포용 부드러운 에너지 (0f..1f)
    var vocalEnergySmooth: Float = 0f

    // NOCT v2.1 §5.1: Acoustic Backlight Resonance (20~120Hz RMS, Attack 120ms / Release 450ms)
    var acousticResonance: Float = 0f

    // Acoustic String Scrubber: 7 compressed control points (5~7 spec), asymmetric LPF (Attack 90ms / Release 340ms),
    // and damped spring convergence on pause (dampingRatio = 0.7f) — zero per-frame allocations.
    val stringControlEnvelopes: FloatArray = FloatArray(ACOUSTIC_STRING_CONTROL_POINTS)
    val stringControlOffsets: FloatArray = FloatArray(ACOUSTIC_STRING_CONTROL_POINTS)
    private val stringControlVelocities: FloatArray = FloatArray(ACOUSTIC_STRING_CONTROL_POINTS)
    private var stringMode1Phase: Float = 0.35f
    private var stringMode2Phase: Float = 1.42f
    private var stringMode3Phase: Float = 2.68f
    private val stringLocalPhases: FloatArray = floatArrayOf(0.0f, 1.57f, 3.14f, 4.71f, 0.78f, 2.35f, 3.92f)

    // 서브베이스 백라이트 스무딩 상태
    var subGlowSmooth: Float = 0f

    // 공통 시간
    var auroraTimeSec: Float = 0f

    // 멜로디 모드 에너지 스무딩 상태
    var melodyBreath: Float = 0f
    var melodyHaloRms: Float = 0f
    var melodyShimmer: Float = 0f

    // 베이스 모드 에너지 상태 (표지 흔들림/색수차 제거 — 오직 백라이트·무드 연동 에너지용)
    var bassBounce: Float = 0f
    var bassBackdropPulse: Float = 0f
    var bassRmsSmooth: Float = 0f
    var kickImpulse: Float = 0f

    private var prevBass: Float = 0f
    private var kickCooldownSec: Float = 0f

    /** Smoothstep easing 적용된 최종 가시 계수 (0f..1f). */
    fun smoothPresence(): Float {
        val p = presence.coerceIn(0f, 1f)
        return p * p * (3f - 2f * p)
    }

    /** 오토 씬 크로스페이드용 Smoothstep 곡선 (0f: 멜로디 ↔ 1f: 베이스). */
    fun smoothSceneBlend(): Float {
        val b = sceneBlend.coerceIn(0f, 1f)
        return b * b * (3f - 2f * b)
    }

    /** 오토 씬 클라이맥스 융합 Smoothstep 곡선 (0f: 단독 ↔ 1f: 멜로디+베이스 동시 융합). */
    fun smoothClimaxFusion(): Float {
        val f = climaxFusion.coerceIn(0f, 1f)
        return f * f * (3f - 2f * f)
    }

    /** Returns true once all Acoustic String control points have converged to a flat line. */
    fun isStringAtRest(): Boolean {
        for (i in 0 until ACOUSTIC_STRING_CONTROL_POINTS) {
            if (abs(stringControlOffsets[i]) > 0.002f || abs(stringControlVelocities[i]) > 0.01f) {
                return false
            }
        }
        return true
    }

    fun resetToRest() {
        frame.clear()
        stringControlEnvelopes.fill(0f)
        stringControlOffsets.fill(0f)
        stringControlVelocities.fill(0f)
        acousticResonance = 0f
        subGlowSmooth = 0f
        presence = 0f
        presenceState.floatValue = 0f
        sceneBlend = 0f
        climaxFusion = 0f
        autoKickDensity = 0f
        autoBassAvg = 0f
        autoMidHighAvg = 0f
        autoRmsAvg = 0f
        autoTargetBass = false
        autoTargetClimax = false
        autoDwellSec = 0f
        autoClimaxDwellSec = 0f
        vocalEnergySmooth = 0f
        melodyBreath = 0f
        melodyHaloRms = 0f
        melodyShimmer = 0f
        bassBounce = 0f
        bassBackdropPulse = 0f
        bassRmsSmooth = 0f
        kickImpulse = 0f
        prevBass = 0f
        kickCooldownSec = 0f
        frameTick.longValue++
    }

    fun stepPhysics(dtSec: Float, style: VisualizerStyle, playing: Boolean) {
        val dt = dtSec.coerceIn(0.001f, 0.08f)

        presence = if (playing) {
            (presence + dt / 0.28f).coerceAtMost(1f)
        } else {
            (presence - dt / 0.68f).coerceAtLeast(0f)
        }
        val pEase = smoothPresence()

        val bass = frame.bassImpact * pEase
        val sub = frame.subBassEnergy * pEase
        val midHigh = frame.midHighEnergy * pEase
        val rms = frame.rmsEnergy * pEase

        // NOCT v2.1 §5.1: Acoustic Backlight Resonance (20~120Hz RMS, Attack 120ms / Release 450ms)
        var lowBandSum = 0f
        val lowBandCount = min(6, frame.bands.size)
        for (i in 0 until lowBandCount) {
            lowBandSum += frame.bands[i]
        }
        val lowBandRms = if (lowBandCount > 0) ((lowBandSum / lowBandCount) * pEase).coerceIn(0f, 1f).pow(1.15f) else 0f
        val lowBandTarget = maxOf(bass, sub * 0.92f, lowBandRms * 0.90f).coerceIn(0f, 1f)
        val resTau = if (lowBandTarget >= acousticResonance) {
            ACOUSTIC_RESONANCE_ATTACK_SEC
        } else {
            ACOUSTIC_RESONANCE_RELEASE_SEC
        }
        val resAlpha = 1f - exp((-dt / resTau).toDouble()).toFloat()
        acousticResonance += (lowBandTarget - acousticResonance) * resAlpha
        if (acousticResonance < 0.002f) acousticResonance = 0f

        // 서브베이스 백라이트 블룸 스무딩
        val subTau = if (sub > subGlowSmooth) 0.065f else 0.24f
        subGlowSmooth += (sub - subGlowSmooth) * (1f - exp((-dt / subTau).toDouble()).toFloat())
        if (subGlowSmooth < 0.002f) subGlowSmooth = 0f

        // 보컬 성량 연동 에너지 (가사 스트립 공유용)
        val vocalTarget = (midHigh * 0.72f + rms * 0.28f).coerceIn(0f, 1f)
        val vocalAlpha = 1f - exp((-dt / 0.105f).toDouble()).toFloat()
        vocalEnergySmooth += (vocalTarget - vocalEnergySmooth) * vocalAlpha

        // Acoustic String Scrubber: 7-point asymmetric LPF (Attack 90ms / Release 340ms) + Pin-End damped spring (GC 0)
        if (style != VisualizerStyle.OFF) {
            stepAcousticStringPhysics(dt, pEase, playing)
        }

        when (style) {
            VisualizerStyle.MELODY -> {
                sceneBlend = 0f
                climaxFusion = 0f
                stepMelodyPhysics(dt, pEase, bass, midHigh, rms)
                clearBassMotion()
            }

            VisualizerStyle.BASS -> {
                sceneBlend = 1f
                climaxFusion = 0f
                val eSpeed = emotionTracker?.speedMultiplier() ?: 1f
                auroraTimeSec += dt * (0.85f + rms * 0.45f) * eSpeed * (0.20f + 0.80f * pEase)
                stepBassPhysics(dt, pEase, bass, midHigh, rms, playing)
            }

            VisualizerStyle.AUTO -> {
                val slowAlpha = 1f - exp((-dt / 1.55f).toDouble()).toFloat()
                autoBassAvg += (bass - autoBassAvg) * slowAlpha
                autoMidHighAvg += (midHigh - autoMidHighAvg) * slowAlpha
                autoRmsAvg += (rms - autoRmsAvg) * slowAlpha

                val kickHit = playing && bass >= 0.42f && (prevBass < 0.40f || bass - prevBass >= 0.12f)
                val kickDecay = exp((-dt / 2.00f).toDouble()).toFloat()
                autoKickDensity = (autoKickDensity * kickDecay + if (kickHit) 0.40f else 0f).coerceIn(0f, 1.35f)

                val bassDominance = (autoBassAvg / (autoMidHighAvg * 0.60f + 0.16f)).coerceIn(0f, 1.5f)
                val bassScore = (autoKickDensity * 0.46f + autoBassAvg * 0.30f + bassDominance * 0.18f + subGlowSmooth * 0.16f + autoRmsAvg * 0.10f)
                    .coerceIn(0f, 1.35f)

                if (playing) {
                    autoDwellSec += dt
                    autoClimaxDwellSec += dt
                }

                val enterBass = !autoTargetBass && autoDwellSec >= 1.5f && (bassScore >= 0.48f || (bass >= 0.70f && autoRmsAvg >= 0.36f))
                val returnMelody = autoTargetBass && autoDwellSec >= 2.2f && bassScore <= 0.30f
                if (enterBass) {
                    autoTargetBass = true
                    autoDwellSec = 0f
                } else if (returnMelody) {
                    autoTargetBass = false
                    autoDwellSec = 0f
                }

                val bothHigh = autoMidHighAvg >= 0.38f && autoRmsAvg >= 0.40f && (autoKickDensity >= 0.28f || autoBassAvg >= 0.28f || subGlowSmooth >= 0.35f)
                val explosiveDrop = playing && midHigh >= 0.48f && bass >= 0.56f && rms >= 0.44f
                val exitClimax = autoMidHighAvg <= 0.26f || autoRmsAvg <= 0.30f || (autoKickDensity <= 0.16f && autoBassAvg <= 0.18f && subGlowSmooth <= 0.20f)
                if (!autoTargetClimax && (explosiveDrop || (bothHigh && autoClimaxDwellSec >= 1.2f))) {
                    autoTargetClimax = true
                    autoClimaxDwellSec = 0f
                } else if (autoTargetClimax && autoClimaxDwellSec >= 1.9f && exitClimax) {
                    autoTargetClimax = false
                    autoClimaxDwellSec = 0f
                }

                val targetBlend = if (autoTargetBass) 1f else 0f
                sceneBlend = if (targetBlend > sceneBlend) {
                    (sceneBlend + dt / 1.05f).coerceAtMost(1f)
                } else {
                    (sceneBlend - dt / 1.15f).coerceAtLeast(0f)
                }

                val targetFusion = if (autoTargetClimax && playing) 1f else 0f
                climaxFusion = if (targetFusion > climaxFusion) {
                    (climaxFusion + dt / 0.72f).coerceAtMost(1f)
                } else {
                    (climaxFusion - dt / 1.20f).coerceAtLeast(0f)
                }

                val needMelody = sceneBlend < 0.995f || climaxFusion > 0.005f
                val needBass = sceneBlend > 0.005f || climaxFusion > 0.005f

                if (needMelody) {
                    stepMelodyPhysics(dt, pEase, bass, midHigh, rms)
                } else {
                    val eSpeed = emotionTracker?.speedMultiplier() ?: 1f
                    auroraTimeSec += dt * (0.85f + rms * 0.45f) * eSpeed * (0.20f + 0.80f * pEase)
                }
                if (needBass) {
                    stepBassPhysics(dt, pEase, bass, midHigh, rms, playing)
                } else {
                    clearBassMotion()
                }
            }

            VisualizerStyle.OFF -> {}
        }

        prevBass = bass
        if (abs(pEase - presenceState.floatValue) > 0.005f ||
            (pEase == 0f && presenceState.floatValue != 0f) ||
            (pEase == 1f && presenceState.floatValue != 1f)
        ) {
            presenceState.floatValue = pEase
        }
        frameTick.longValue++
    }

    /**
     * Acoustic String Scrubber DSP & spring physics (0 allocations):
     * 1. Compresses 40 log-spaced FFT bands into 7 control points (spec: 5~7 points, never raw FFT).
     * 2. Applies asymmetric low-pass smoothing (Attack 90ms / Release 340ms) per control point.
     * 3. Drives in-place standing-wave Pin-End string vibration (no uniform scrolling Material You wave).
     * 4. Integrates each point with damped spring physics (dampingRatio = 0.7f) so pause converges
     *    cleanly to a flat straight line with a short organic tail.
     */
    private fun stepAcousticStringPhysics(dt: Float, pEase: Float, playing: Boolean) {
        val raw = frame.bands
        val bandN = raw.size
        val attackAlpha = 1f - exp((-dt / ACOUSTIC_STRING_ATTACK_SEC).toDouble()).toFloat()
        val releaseAlpha = 1f - exp((-dt / ACOUSTIC_STRING_RELEASE_SEC).toDouble()).toFloat()
        var envSum = 0f
        for (i in 0 until ACOUSTIC_STRING_CONTROL_POINTS) {
            val targetEnv = if (playing && bandN > 0) {
                val startIdx = STRING_BIN_STARTS[i].coerceAtMost(bandN - 1)
                val endIdx = STRING_BIN_ENDS[i].coerceAtMost(bandN - 1)
                var sum = 0f
                var peak = 0f
                var count = 0
                for (b in startIdx..endIdx) {
                    val v = raw[b].coerceIn(0f, 1f)
                    sum += v
                    if (v > peak) peak = v
                    count++
                }
                val avg = if (count > 0) sum / count else 0f
                val spectral = (avg * 0.45f + peak * 0.55f).coerceIn(0f, 1f)
                val bassCoupling = when (i) {
                    2, 3, 4 -> acousticResonance * 0.36f
                    1, 5 -> acousticResonance * 0.24f
                    else -> acousticResonance * 0.14f
                }
                (maxOf(spectral, bassCoupling).pow(0.84f) * pEase).coerceIn(0f, 1f)
            } else {
                0f
            }
            val prev = stringControlEnvelopes[i]
            val alpha = if (targetEnv >= prev) attackAlpha else releaseAlpha
            val next = prev + (targetEnv - prev) * alpha
            val cleaned = if (next < 0.002f) 0f else next
            stringControlEnvelopes[i] = cleaned
            envSum += cleaned
        }

        val meanEnv = envSum / ACOUSTIC_STRING_CONTROL_POINTS
        val energyDrive = maxOf(meanEnv, acousticResonance, frame.rmsEnergy * pEase).coerceIn(0f, 1f)
        val twoPi = (2.0 * PI).toFloat()
        if (playing) {
            val driveRate = 0.72f + energyDrive * 0.85f + frame.bassImpact * 0.45f
            // Incommensurate standing-wave modal ratios prevent periodic worm-wave repetition
            stringMode1Phase = (stringMode1Phase + dt * 13.5f * driveRate) % twoPi
            stringMode2Phase = (stringMode2Phase + dt * 21.8f * driveRate) % twoPi
            stringMode3Phase = (stringMode3Phase + dt * 32.1f * driveRate) % twoPi
            for (i in 0 until ACOUSTIC_STRING_CONTROL_POINTS) {
                val freq = 11.2f + i * 2.9f
                stringLocalPhases[i] = (stringLocalPhases[i] + dt * freq * (0.65f + stringControlEnvelopes[i] * 0.80f)) % twoPi
            }
        }

        val omega = if (playing) ACOUSTIC_STRING_ACTIVE_OMEGA else ACOUSTIC_STRING_PAUSE_OMEGA
        val zeta = ACOUSTIC_STRING_PAUSE_DAMPING_RATIO
        val subDt = dt * 0.5f
        for (i in 0 until ACOUSTIC_STRING_CONTROL_POINTS) {
            val targetY = if (playing) {
                val u = (i + 1f) / (ACOUSTIC_STRING_CONTROL_POINTS + 1f)
                val pinWindow = sin(PI * u).toFloat().coerceAtLeast(0f).pow(0.85f)
                val env = stringControlEnvelopes[i]
                val standing =
                    0.54f * sin(PI * u).toFloat() * cos(stringMode1Phase) +
                    0.28f * sin(2.0 * PI * u).toFloat() * cos(stringMode2Phase) +
                    0.18f * sin(3.0 * PI * u).toFloat() * cos(stringMode3Phase)
                val localBand = 0.44f * env * cos(stringLocalPhases[i])
                val ampScale = (0.35f * energyDrive + 0.65f * env).coerceIn(0f, 1f)
                ((standing * ampScale + localBand) * pinWindow).coerceIn(-1f, 1f)
            } else {
                0f
            }

            var y = stringControlOffsets[i]
            var v = stringControlVelocities[i]
            repeat(2) {
                val accel = omega * omega * (targetY - y) - 2f * zeta * omega * v
                v += accel * subDt
                y += v * subDt
            }
            if (!playing && abs(y) < 0.0015f && abs(v) < 0.008f) {
                y = 0f
                v = 0f
            }
            stringControlOffsets[i] = y.coerceIn(-1f, 1f)
            stringControlVelocities[i] = v
        }
    }

    private fun clearBassMotion() {
        kickImpulse = 0f
        bassBounce = 0f
        bassBackdropPulse = 0f
    }

    private fun stepMelodyPhysics(dt: Float, pEase: Float, bass: Float, midHigh: Float, rms: Float) {
        val breathAlpha = 1f - exp((-dt / 0.055f).toDouble()).toFloat()
        melodyBreath += (bass - melodyBreath) * breathAlpha
        val rmsAlpha = 1f - exp((-dt / 0.18f).toDouble()).toFloat()
        melodyHaloRms += (rms - melodyHaloRms) * rmsAlpha
        val shimmerAlpha = 1f - exp((-dt / 0.065f).toDouble()).toFloat()
        melodyShimmer += (midHigh - melodyShimmer) * shimmerAlpha
        val eSpeed = emotionTracker?.speedMultiplier() ?: 1f

        val speedFactor = if (melodyClassicBuild42) 0.76f + rms * 0.44f else 0.88f + rms * 0.56f
        auroraTimeSec += dt * speedFactor * eSpeed * (0.25f + 0.75f * pEase)
    }

    private fun stepBassPhysics(dt: Float, pEase: Float, bass: Float, midHigh: Float, rms: Float, playing: Boolean) {
        val targetBounce = bass.pow(1.60f)
        val bounceAlpha = if (targetBounce >= bassBounce) 1f else 1f - exp((-dt / 0.120f).toDouble()).toFloat()
        bassBounce += (targetBounce - bassBounce) * bounceAlpha

        val targetPulse = maxOf(bass.pow(1.25f), subGlowSmooth * 0.82f)
        val pulseAlpha = 1f - exp((-dt / (if (targetPulse > bassBackdropPulse) 0.120f else 0.450f)).toDouble()).toFloat()
        bassBackdropPulse += (targetPulse - bassBackdropPulse) * pulseAlpha

        val rmsAlpha = 1f - exp((-dt / 0.22f).toDouble()).toFloat()
        bassRmsSmooth += (rms - bassRmsSmooth) * rmsAlpha

        kickCooldownSec = (kickCooldownSec - dt).coerceAtLeast(0f)
        val isHardKick = playing && bass >= HARD_KICK_THRESHOLD && (prevBass < HARD_KICK_THRESHOLD || kickCooldownSec <= 0f)
        if (isHardKick) {
            val over = ((bass - HARD_KICK_THRESHOLD) / (1f - HARD_KICK_THRESHOLD)).coerceIn(0f, 1f)
            kickImpulse = (0.70f + 0.30f * over).coerceAtLeast(kickImpulse)
            kickCooldownSec = 0.105f
        }
        if (kickImpulse > 0.008f) {
            kickImpulse *= exp((-dt / 0.060f).toDouble()).toFloat()
        } else {
            kickImpulse = 0f
        }
    }

    companion object {
        const val HARD_KICK_THRESHOLD = 0.62f
        /** NOCT v2.1 §5.1: Acoustic Backlight Resonance analog attack (120ms). */
        const val ACOUSTIC_RESONANCE_ATTACK_SEC = 0.120f
        /** NOCT v2.1 §5.1: Acoustic Backlight Resonance analog release (450ms). */
        const val ACOUSTIC_RESONANCE_RELEASE_SEC = 0.450f
        /** Acoustic String Scrubber: 7 interior spline control points (spec: 5~7). */
        const val ACOUSTIC_STRING_CONTROL_POINTS = 7
        /** Acoustic String Scrubber: asymmetric low-pass Attack (90ms, spec: 80~100ms). */
        const val ACOUSTIC_STRING_ATTACK_SEC = 0.090f
        /** Acoustic String Scrubber: asymmetric low-pass Release (340ms, spec: 300~380ms). */
        const val ACOUSTIC_STRING_RELEASE_SEC = 0.340f
        /** Acoustic String Scrubber: pause spring damping ratio (spec: dampingRatio = 0.7f). */
        const val ACOUSTIC_STRING_PAUSE_DAMPING_RATIO = 0.7f
        /** Active tracking natural frequency (rad/s) for taut string elasticity. */
        const val ACOUSTIC_STRING_ACTIVE_OMEGA = 30f
        /** Pause convergence natural frequency (rad/s) for short organic ring-out tail. */
        const val ACOUSTIC_STRING_PAUSE_OMEGA = 22f
        /** NOCT v2.1 §7.3: LTPO idle ambient pacing (42fps within 30~45fps target). */
        const val IDLE_AMBIENT_FPS = 42f
        const val IDLE_AMBIENT_FRAME_INTERVAL_NS = 23_809_524L

        private val STRING_BIN_STARTS = intArrayOf(0, 5, 11, 17, 23, 29, 34)
        private val STRING_BIN_ENDS = intArrayOf(4, 10, 16, 22, 28, 33, 39)
    }
}

/**
 * NOCT v2.1 Acoustic Backlight Resonance lifecycle & BT-sync controller.
 * - Uses LTPO-friendly ~36fps idle ambient pacing (30~45fps range) instead of forcing 120Hz while idle.
 * - Stops FFT collection immediately when paused, hidden, covered, in video mode, or backgrounded.
 */
@Composable
internal fun rememberReactiveVisualizer(
    style: VisualizerStyle,
    songId: String,
    isPlaying: Boolean,
    visible: Boolean,
    reduceMotion: Boolean,
    bassStarSpeedMultiplier: Float = 1.0f,
    bassSpectrumOffsetDp: Float = 0f,
    melodyClassicBuild42: Boolean = false,
    emotionTracker: com.prism.music.custom.EmotionIntensityTracker? = null,
): ReactiveVisualizerState? {
    if (style == VisualizerStyle.OFF || reduceMotion) return null

    val pc = LocalContainer.current.player
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val audioSyncOffsetMs by com.prism.music.custom.AudioSyncPresetStore.observeActiveOffsetMs(context).collectAsState()
    val audioSyncOffsetRef = androidx.compose.runtime.rememberUpdatedState(audioSyncOffsetMs)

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

    val overlayPaused by com.prism.music.custom.CustomMoodEffects.overlayPausedFlow.collectAsState()
    val renderEligible = visible && lifecycleStarted && !overlayPaused
    val audioActive = renderEligible && isPlaying
    val state = remember { ReactiveVisualizerState() }
    state.bassStarSpeedMultiplier = bassStarSpeedMultiplier
    state.bassSpectrumOffsetDp = bassSpectrumOffsetDp
    state.melodyClassicBuild42 = melodyClassicBuild42
    state.emotionTracker = emotionTracker

    DisposableEffect(audioActive) {
        if (audioActive) {
            ReactiveAudioEngine.acquire()
            onDispose { ReactiveAudioEngine.release() }
        } else {
            onDispose { }
        }
    }

    DisposableEffect(renderEligible) {
        if (!renderEligible) state.resetToRest()
        onDispose { }
    }

    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(renderEligible, isPlaying, style, songId, jumps) {
        if (!renderEligible) {
            state.resetToRest()
            return@LaunchedEffect
        }
        if (!isPlaying && state.presence <= 0.004f && state.frame.isNearZero() && state.isStringAtRest()) {
            state.resetToRest()
            return@LaunchedEffect
        }

        val mediaIdHash = songId.hashCode()
        var shownPosMs = pc.position.toDouble()
        var lastEmittedNanos = -1L

        while (true) {
            var keepRunning = true
            withFrameNanos { nowNanos ->
                if (lastEmittedNanos >= 0L && (nowNanos - lastEmittedNanos) < ReactiveVisualizerState.IDLE_AMBIENT_FRAME_INTERVAL_NS) {
                    return@withFrameNanos
                }
                val actualPosMs = pc.position
                val player = pc.player
                val dtSec: Float
                if (lastEmittedNanos < 0L) {
                    shownPosMs = actualPosMs.toDouble()
                    dtSec = 1f / ReactiveVisualizerState.IDLE_AMBIENT_FPS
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

                val syncedPosMs = com.prism.music.custom.AudioSyncPresetStore.applySyncedPosition(
                    shownPosMs.toLong(),
                    audioSyncOffsetRef.value,
                )
                if (isPlaying) {
                    val matched = ReactiveAudioEngine.sampleAt(syncedPosMs, mediaIdHash, state.frame)
                    if (!matched) state.frame.decay(dtSec)
                } else {
                    state.frame.decay(dtSec * 1.15f)
                }
                val fallbackEnergy = (state.frame.rmsEnergy * 0.60f + state.frame.midHighEnergy * 0.40f).coerceIn(0f, 1f)
                state.emotionTracker?.stepAtFrame(nowNanos, syncedPosMs, dtSec, fallbackEnergy)
                state.stepPhysics(dtSec, style, playing = isPlaying)

                if (!isPlaying && state.presence <= 0.004f && state.frame.isNearZero() && state.isStringAtRest()) {
                    state.resetToRest()
                    keepRunning = false
                }
            }
            if (!keepRunning) break
        }
    }

    return state
}

/**
 * 비주얼라이저가 꺼져 있거나 가사 화면이 열려 있을 때도 보컬 성량 연동 가사 타이포를
 * 제로 리컴포지션으로 구동하는 경량 오디오 팔로워 (전역 햅틱은 PlaybackService가 전담).
 */
internal class ReactiveVocalState {
    val frameTick = mutableLongStateOf(0L)
    var vocalEnergy: Float = 0f
    var rmsEnergy: Float = 0f
}

@Composable
internal fun rememberReactiveVocalState(
    songId: String,
    isPlaying: Boolean,
    active: Boolean,
    enableVocal: Boolean,
    reduceMotion: Boolean,
): ReactiveVocalState? {
    val needVocal = enableVocal && !reduceMotion
    if (!needVocal) return null

    val pc = LocalContainer.current.player
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val audioSyncOffsetMs by com.prism.music.custom.AudioSyncPresetStore.observeActiveOffsetMs(context).collectAsState()
    val audioSyncOffsetRef = androidx.compose.runtime.rememberUpdatedState(audioSyncOffsetMs)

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

    val overlayPaused by com.prism.music.custom.CustomMoodEffects.overlayPausedFlow.collectAsState()
    val running = active && isPlaying && lifecycleStarted && !overlayPaused
    val state = remember { ReactiveVocalState() }
    val frame = remember { ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT) }

    DisposableEffect(running) {
        if (running) {
            ReactiveAudioEngine.acquire()
            onDispose { ReactiveAudioEngine.release() }
        } else {
            onDispose { }
        }
    }

    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(running, songId, jumps) {
        if (!running) {
            state.vocalEnergy = 0f
            state.rmsEnergy = 0f
            state.frameTick.longValue++
            return@LaunchedEffect
        }
        val mediaIdHash = songId.hashCode()
        var shownPosMs = pc.position.toDouble()
        var lastEmittedNanos = -1L

        while (true) {
            withFrameNanos { nowNanos ->
                if (lastEmittedNanos >= 0L && (nowNanos - lastEmittedNanos) < ReactiveVisualizerState.IDLE_AMBIENT_FRAME_INTERVAL_NS) {
                    return@withFrameNanos
                }
                val actualPosMs = pc.position
                val player = pc.player
                val dtSec: Float
                if (lastEmittedNanos < 0L) {
                    shownPosMs = actualPosMs.toDouble()
                    dtSec = 1f / ReactiveVisualizerState.IDLE_AMBIENT_FPS
                } else {
                    val dtMs = ((nowNanos - lastEmittedNanos) / 1_000_000.0).coerceIn(1.0, 80.0)
                    dtSec = (dtMs / 1000.0).toFloat()
                    if (player?.isPlaying == true) {
                        val speed = player.playbackParameters.speed.coerceIn(0.25f, 4f)
                        shownPosMs += dtMs * speed
                        val err = actualPosMs - shownPosMs
                        shownPosMs = if (abs(err) > 250.0) actualPosMs.toDouble() else shownPosMs + err * 0.06
                    } else {
                        shownPosMs = actualPosMs.toDouble()
                    }
                }
                lastEmittedNanos = nowNanos

                val syncedPosMs = com.prism.music.custom.AudioSyncPresetStore.applySyncedPosition(
                    shownPosMs.toLong(),
                    audioSyncOffsetRef.value,
                )
                val matched = ReactiveAudioEngine.sampleAt(syncedPosMs, mediaIdHash, frame)
                if (!matched) frame.decay(dtSec)

                val targetV = (frame.midHighEnergy * 0.74f + frame.rmsEnergy * 0.26f).coerceIn(0f, 1f)
                val a = 1f - exp((-dtSec / 0.115f).toDouble()).toFloat()
                state.vocalEnergy += (targetV - state.vocalEnergy) * a
                state.rmsEnergy += (frame.rmsEnergy - state.rmsEnergy) * a
                state.frameTick.longValue++
            }
        }
    }

    return state
}

@Composable
internal fun ReactiveControlLegibilityScrim(
    state: ReactiveVisualizerState?,
    inkLight: Boolean,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
) {
    if (state == null || inkLight) return
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = (visibility().coerceIn(0f, 1f) * state.presenceState.floatValue).coerceIn(0f, 1f)
            }
            .drawWithCache {
                val scrimBrush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.60f to Color.Transparent,
                    0.82f to Color.Black.copy(alpha = 0.09f),
                    1.0f to Color.Black.copy(alpha = 0.16f),
                )
                onDrawBehind {
                    drawRect(scrimBrush)
                }
            },
    )
}

// ---------------------------------------------------------------------------- 표지 레이어 (NOCT v2.1: LP 재킷 고정 — 흔들림/색수차 금지)

internal fun Modifier.reactiveCoverLayer(
    @Suppress("UNUSED_PARAMETER") state: ReactiveVisualizerState?,
    @Suppress("UNUSED_PARAMETER") style: VisualizerStyle,
    baseScale: () -> Float,
    baseTranslationX: () -> Float,
    baseAlpha: () -> Float,
    @Suppress("UNUSED_PARAMETER") visibility: () -> Float,
): Modifier = this.graphicsLayer {
    val idle = baseScale()
    scaleX = idle
    scaleY = idle
    translationX = baseTranslationX()
    translationY = 0f
    rotationZ = 0f
    alpha = baseAlpha()
}

internal fun Modifier.reactiveCoverChroma(
    @Suppress("UNUSED_PARAMETER") state: ReactiveVisualizerState?,
    @Suppress("UNUSED_PARAMETER") style: VisualizerStyle,
    @Suppress("UNUSED_PARAMETER") visibility: () -> Float,
): Modifier = this

// ---------------------------------------------------------------------------- NOCT v2.1 어쿠스틱 백라이트 공명 (0px 추가 도형 · Recomposition 0회)

/**
 * NOCT Design Specification v2.1 §5.1 — Acoustic Backlight Resonance:
 * - Zero extra geometry (`0px`) around album artwork (no rings, waves, or perimeter bars).
 * - Low-band energy (`20~120Hz RMS`, smoothed with Attack `120ms` / Release `450ms`) gently
 *   swells only the existing 3D album backlight radius (`+4~8%`) and luminance (`+0.05~0.09f`).
 * - Reads all providers strictly inside `Modifier.drawWithCache { ... onDrawBehind { ... } }`
 *   for 0 recompositions and 0 allocations.
 */
@Composable
internal fun ObsidianArtworkBacklightGlow(
    primaryColor: Color,
    secondaryColor: Color,
    resonanceProvider: () -> Float,
    breathProvider: () -> Float,
    visibilityProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    androidx.compose.foundation.layout.Box(
        modifier = modifier.drawWithCache {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val minSide = min(size.width, size.height).coerceAtLeast(1f)
            val baseRadius = (minSide * 0.92f).coerceAtLeast(1f)
            val secondaryOffset = Offset(size.width * 0.56f, size.height * 0.62f)
            val primaryBrush = Brush.radialGradient(
                0.00f to primaryColor.copy(alpha = 0.85f),
                0.50f to primaryColor.copy(alpha = 0.62f),
                0.78f to primaryColor.copy(alpha = 0.24f),
                1.00f to Color.Transparent,
                center = Offset(cx, cy),
                radius = baseRadius,
            )
            val secondaryBrush = Brush.radialGradient(
                0.00f to secondaryColor.copy(alpha = 0.68f),
                0.54f to secondaryColor.copy(alpha = 0.34f),
                0.82f to secondaryColor.copy(alpha = 0.12f),
                1.00f to Color.Transparent,
                center = secondaryOffset,
                radius = baseRadius * 0.94f,
            )
            onDrawBehind {
                val vis = visibilityProvider().coerceIn(0f, 1f)
                val resonance = resonanceProvider().coerceIn(0f, 1f)
                if (vis <= 0.005f || size.width <= 1f || size.height <= 1f) return@onDrawBehind

                val breathWave = 0.5f + 0.5f * sin(breathProvider() * (2.0 * PI).toFloat())

                // v2.1 §5.1: Backlight radius +4~8% and luminance +0.05~0.09f on low-band resonance
                val scale = 1.00f + breathWave * 0.025f + resonance * 0.08f
                val primaryAlpha = ((0.16f + breathWave * 0.025f + resonance * 0.09f) * vis).coerceIn(0f, 0.34f)
                val secondaryAlpha = ((0.10f + (1f - breathWave) * 0.02f + resonance * 0.06f) * vis).coerceIn(0f, 0.22f)

                drawContext.canvas.save()
                drawContext.canvas.translate(cx, cy)
                drawContext.canvas.scale(scale, scale)
                drawContext.canvas.translate(-cx, -cy)
                drawCircle(
                    brush = primaryBrush,
                    radius = baseRadius,
                    center = Offset(cx, cy),
                    alpha = primaryAlpha,
                    blendMode = BlendMode.Screen,
                )
                drawCircle(
                    brush = secondaryBrush,
                    radius = baseRadius * 0.94f,
                    center = secondaryOffset,
                    alpha = secondaryAlpha,
                    blendMode = BlendMode.Screen,
                )
                drawContext.canvas.restore()
            }
        },
    )
}



