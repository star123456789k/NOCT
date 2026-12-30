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

    // 120fps 스튜디오 스펙트럼 & 중력 피크-홀드 도트 상태 (GC 0)
    val displayBands: FloatArray = FloatArray(ReactiveAudioEngine.BAND_COUNT)
    val peakCaps: FloatArray = FloatArray(ReactiveAudioEngine.BAND_COUNT)
    private val peakHoldSec: FloatArray = FloatArray(ReactiveAudioEngine.BAND_COUNT)
    private val peakDropVel: FloatArray = FloatArray(ReactiveAudioEngine.BAND_COUNT)

    // 서브베이스 백라이트 블룸 & 킥 광학 공명 링 상태
    var subGlowSmooth: Float = 0f
    var kickRingProgress: Float = 1f
    var kickRingStrength: Float = 0f

    // 공통 시간
    var auroraTimeSec: Float = 0f

    // 멜로디 모드 에너지 스무딩 상태
    var melodyBreath: Float = 0f
    var melodyHaloRms: Float = 0f
    var melodyShimmer: Float = 0f

    // 베이스 모드 (Bass / Pulse) 물리 상태
    var bassBounce: Float = 0f
    var bassBackdropPulse: Float = 0f
    var bassRmsSmooth: Float = 0f
    var kickImpulse: Float = 0f
    var shakeXDp: Float = 0f
    var shakeYDp: Float = 0f
    var rotationDeg: Float = 0f
    var chromaPx: Float = 0f

    private var prevBass: Float = 0f
    private var kickDir: Float = 1f
    private var kickAngle: Float = 0f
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

    fun resetToRest() {
        frame.clear()
        displayBands.fill(0f)
        peakCaps.fill(0f)
        peakHoldSec.fill(0f)
        peakDropVel.fill(0f)
        subGlowSmooth = 0f
        kickRingProgress = 1f
        kickRingStrength = 0f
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
        shakeXDp = 0f
        shakeYDp = 0f
        rotationDeg = 0f
        chromaPx = 0f
        prevBass = 0f
        kickCooldownSec = 0f
        frameTick.longValue++
    }

    fun stepPhysics(dtSec: Float, style: VisualizerStyle, playing: Boolean) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)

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

        // 서브베이스 백라이트 블룸 스무딩
        val subTau = if (sub > subGlowSmooth) 0.045f else 0.19f
        subGlowSmooth += (sub - subGlowSmooth) * (1f - exp((-dt / subTau).toDouble()).toFloat())
        if (subGlowSmooth < 0.002f) subGlowSmooth = 0f

        // 보컬 성량 연동 에너지 (가사 스트립 공유용)
        val vocalTarget = (midHigh * 0.72f + rms * 0.28f).coerceIn(0f, 1f)
        val vocalAlpha = 1f - exp((-dt / 0.105f).toDouble()).toFloat()
        vocalEnergySmooth += (vocalTarget - vocalEnergySmooth) * vocalAlpha

        // 40밴드 스튜디오 스펙트럼 & 중력 피크-홀드 도트 물리 업데이트 (GC 0)
        if (style != VisualizerStyle.OFF) {
            stepSpectrumPhysics(dt, pEase)
        }

        // 광학 공명 링 진행
        if (kickRingProgress < 1f) {
            kickRingProgress = (kickRingProgress + dt / 0.56f).coerceAtMost(1f)
            if (kickRingProgress >= 1f) kickRingStrength = 0f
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
                // 최근 ~1.6초 구간 오디오 특성(킥 밀도, 저음, 보컬/고음, 전체 성량)으로 3상태(멜로디 / 베이스 / 클라이맥스 융합) 자동 분류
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

                // 1) 단독 멜로디 ↔ 단독 베이스 전환 (히스테리시스 + 민첩한 최소 체류 시간)
                val enterBass = !autoTargetBass && autoDwellSec >= 1.5f && (bassScore >= 0.48f || (bass >= 0.70f && autoRmsAvg >= 0.36f))
                val returnMelody = autoTargetBass && autoDwellSec >= 2.2f && bassScore <= 0.30f
                if (enterBass) {
                    autoTargetBass = true
                    autoDwellSec = 0f
                } else if (returnMelody) {
                    autoTargetBass = false
                    autoDwellSec = 0f
                }

                // 2) 멜로디(보컬·선율) + 저음(킥·베이스)이 함께 터지는 사비/클라이맥스 융합 판정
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

    private fun stepSpectrumPhysics(dt: Float, pEase: Float) {
        val raw = frame.bands
        val n = displayBands.size
        val attackAlpha = 1f - exp((-dt / 0.022f).toDouble()).toFloat()
        val releaseAlpha = 1f - exp((-dt / 0.130f).toDouble()).toFloat()
        for (i in 0 until n) {
            val left = raw[if (i > 0) i - 1 else 0]
            val center = raw[i]
            val right = raw[if (i + 1 < n) i + 1 else n - 1]
            val blended = (left * 0.15f + center * 0.70f + right * 0.15f).coerceIn(0f, 1f)
            val target = (blended.pow(0.86f) * pEase).coerceIn(0f, 1f)
            val prev = displayBands[i]
            val a = if (target >= prev) attackAlpha else releaseAlpha
            val next = prev + (target - prev) * a
            displayBands[i] = if (next < 0.002f) 0f else next

            // 중력 피크-홀드 마이크로 도트 물리
            val cur = displayBands[i]
            if (cur >= peakCaps[i]) {
                peakCaps[i] = cur
                peakHoldSec[i] = 0.16f
                peakDropVel[i] = 0f
            } else {
                if (peakHoldSec[i] > 0f) {
                    peakHoldSec[i] = (peakHoldSec[i] - dt).coerceAtLeast(0f)
                } else {
                    peakDropVel[i] = (peakDropVel[i] + dt * 1.90f).coerceAtMost(2.8f)
                    val dropped = (peakCaps[i] - peakDropVel[i] * dt).coerceAtLeast(cur)
                    peakCaps[i] = if (dropped < 0.003f) 0f else dropped
                }
            }
        }
    }

    private fun clearBassMotion() {
        kickImpulse = 0f
        shakeXDp = 0f
        shakeYDp = 0f
        rotationDeg = 0f
        chromaPx = 0f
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
        val bounceAlpha = if (targetBounce >= bassBounce) 1f else 1f - exp((-dt / 0.075f).toDouble()).toFloat()
        bassBounce += (targetBounce - bassBounce) * bounceAlpha

        val targetPulse = maxOf(bass.pow(1.25f), subGlowSmooth * 0.82f)
        val pulseAlpha = 1f - exp((-dt / (if (targetPulse > bassBackdropPulse) 0.060f else 0.19f)).toDouble()).toFloat()
        bassBackdropPulse += (targetPulse - bassBackdropPulse) * pulseAlpha

        val rmsAlpha = 1f - exp((-dt / 0.20f).toDouble()).toFloat()
        bassRmsSmooth += (rms - bassRmsSmooth) * rmsAlpha

        kickCooldownSec = (kickCooldownSec - dt).coerceAtLeast(0f)
        val isHardKick = playing && bass >= HARD_KICK_THRESHOLD && (prevBass < HARD_KICK_THRESHOLD || kickCooldownSec <= 0f)
        if (isHardKick) {
            val over = ((bass - HARD_KICK_THRESHOLD) / (1f - HARD_KICK_THRESHOLD)).coerceIn(0f, 1f)
            kickImpulse = (0.70f + 0.30f * over).coerceAtLeast(kickImpulse)
            if (kickRingProgress >= 0.42f) {
                kickRingProgress = 0f
                kickRingStrength = (0.58f + 0.42f * over).coerceIn(0f, 1f)
            }
            kickDir = -kickDir
            kickAngle += 2.39996f
            kickCooldownSec = 0.105f
        }

        if (kickImpulse > 0.008f) {
            kickImpulse *= exp((-dt / 0.036f).toDouble()).toFloat()
            val osc = sin(kickImpulse * 13f)
            shakeXDp = 2.0f * kickImpulse * kickDir * cos(kickAngle)
            shakeYDp = 1.7f * kickImpulse * sin(kickAngle) * (0.6f + 0.4f * osc)
            rotationDeg = 0.58f * kickImpulse * kickDir
            chromaPx = 1.45f * kickImpulse
        } else {
            kickImpulse = 0f
            shakeXDp = 0f
            shakeYDp = 0f
            rotationDeg = 0f
            chromaPx = 0f
        }
    }

    companion object {
        const val HARD_KICK_THRESHOLD = 0.62f
    }
}

/**
 * 실시간 오디오 반응형 비주얼라이저 120fps 생명주기 및 박자 자동 싱크 컨트롤러.
 * - 일시정지 시: 백그라운드 FFT 워커는 즉시 정지(CPU 0%)하고, UI 이펙트는 약 0.7초간 부드럽게 페이드아웃한 뒤 자동 종료.
 * - `Off`, 미니 플레이어 축소, 가사/대기열/시트 덮임, 비디오 모드, 백그라운드·화면 꺼짐 시 즉시 중단.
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
    val view = LocalView.current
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

    DisposableEffect(audioActive, view) {
        if (audioActive && Build.VERSION.SDK_INT >= 35) {
            FrameRate120Gate.acquire(view)
            onDispose { FrameRate120Gate.release(view) }
        } else {
            onDispose { }
        }
    }

    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(renderEligible, isPlaying, style, songId, jumps) {
        if (!renderEligible) {
            state.resetToRest()
            return@LaunchedEffect
        }
        if (!isPlaying && state.presence <= 0.004f && state.frame.isNearZero()) {
            state.resetToRest()
            return@LaunchedEffect
        }

        val mediaIdHash = songId.hashCode()
        var shownPosMs = pc.position.toDouble()
        var lastNanos = -1L

        while (true) {
            var keepRunning = true
            withFrameNanos { nowNanos ->
                val actualPosMs = pc.position
                val player = pc.player
                val dtSec: Float
                if (lastNanos < 0L) {
                    shownPosMs = actualPosMs.toDouble()
                    dtSec = 1f / 120f
                } else {
                    val dtMs = ((nowNanos - lastNanos) / 1_000_000.0).coerceIn(0.5, 50.0)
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
                lastNanos = nowNanos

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

                if (!isPlaying && state.presence <= 0.004f && state.frame.isNearZero()) {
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
        var lastNanos = -1L

        while (true) {
            withFrameNanos { nowNanos ->
                val actualPosMs = pc.position
                val player = pc.player
                val dtSec: Float
                if (lastNanos < 0L) {
                    shownPosMs = actualPosMs.toDouble()
                    dtSec = 1f / 60f
                } else {
                    val dtMs = ((nowNanos - lastNanos) / 1_000_000.0).coerceIn(0.5, 50.0)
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
                lastNanos = nowNanos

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

// ---------------------------------------------------------------------------- 표지 변형 (graphicsLayer 전용)

internal fun Modifier.reactiveCoverLayer(
    state: ReactiveVisualizerState?,
    style: VisualizerStyle,
    baseScale: () -> Float,
    baseTranslationX: () -> Float,
    baseAlpha: () -> Float,
    visibility: () -> Float,
): Modifier = this.graphicsLayer {
    val vis = visibility().coerceIn(0f, 1f)
    val idle = baseScale()
    var extraScale = 1f
    var shakeX = 0f
    var shakeY = 0f
    var rotZ = 0f

    if (state != null && vis > 0.005f) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val pVis = vis * state.smoothPresence()
        if (pVis > 0.005f) {
            when (style) {
                VisualizerStyle.MELODY -> {
                    extraScale = 1f + 0.032f * state.melodyBreath * pVis
                }
                VisualizerStyle.BASS -> {
                    extraScale = 1f + 0.068f * state.bassBounce * pVis
                    if (state.kickImpulse > 0.008f) {
                        shakeX = state.shakeXDp.dp.toPx() * pVis
                        shakeY = state.shakeYDp.dp.toPx() * pVis
                        rotZ = state.rotationDeg * pVis
                    }
                }
                VisualizerStyle.AUTO -> {
                    val b = state.smoothSceneBlend()
                    val f = state.smoothClimaxFusion()
                    val bassPower = maxOf(b, f)
                    val mScale = 0.032f * state.melodyBreath * (1f - bassPower)
                    val bScale = 0.068f * state.bassBounce * bassPower
                    extraScale = 1f + (mScale + bScale) * pVis
                    if (bassPower > 0.05f && state.kickImpulse > 0.008f) {
                        val kVis = pVis * bassPower
                        shakeX = state.shakeXDp.dp.toPx() * kVis
                        shakeY = state.shakeYDp.dp.toPx() * kVis
                        rotZ = state.rotationDeg * kVis
                    }
                }
                VisualizerStyle.OFF -> {}
            }
        }
    }

    val totalScale = idle * extraScale
    scaleX = totalScale
    scaleY = totalScale
    translationX = baseTranslationX() + shakeX
    translationY = shakeY
    rotationZ = rotZ
    alpha = baseAlpha()
}

internal fun Modifier.reactiveCoverChroma(
    state: ReactiveVisualizerState?,
    style: VisualizerStyle,
    visibility: () -> Float,
): Modifier = if (state == null || (style != VisualizerStyle.BASS && style != VisualizerStyle.AUTO)) {
    this
} else {
    this.drawWithContent {
        drawContent()
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val sceneMul = if (style == VisualizerStyle.AUTO) maxOf(state.smoothSceneBlend(), state.smoothClimaxFusion()) else 1f
        val pVis = visibility().coerceIn(0f, 1f) * state.smoothPresence() * sceneMul
        if (pVis > 0.02f && state.kickImpulse > 0.02f && state.chromaPx > 0.08f) {
            val shiftPx = (state.chromaPx * pVis * 1.15f).coerceIn(0.4f, 3.0f)
            val alpha = (state.kickImpulse * 0.24f * pVis).coerceIn(0f, 0.24f)
            if (alpha > 0.01f) {
                val w = size.width
                val h = size.height
                val corner = min(w, h) * 0.08f
                val paint = state.drawCache.screenStrokePaint
                val rect = state.drawCache.tempRect
                paint.shader = null
                paint.strokeWidth = 1.5.dp.toPx()
                // Leica optical chromatic dispersion (cool moonlight silver-blue + warm champagne rose)
                paint.color = android.graphics.Color.argb((alpha * 255f).roundToInt().coerceIn(0, 255), 0xC6, 0xD8, 0xEE)
                rect.set(shiftPx, 0f, w + shiftPx, h)
                drawContext.canvas.nativeCanvas.drawRoundRect(rect, corner, corner, paint)
                paint.color = android.graphics.Color.argb((alpha * 255f).roundToInt().coerceIn(0, 255), 0xE6, 0xC6, 0xB8)
                rect.set(-shiftPx, 0f, w - shiftPx, h)
                drawContext.canvas.nativeCanvas.drawRoundRect(rect, corner, corner, paint)
                paint.alpha = 255
            }
        }
    }
}

// ---------------------------------------------------------------------------- 앨범 아트 뒤편 확산광 (Backlight Ambient Glow — 다중 대역 블룸 + 광학 공명 링, Recomposition 0회)

/**
 * Diffused behind-artwork ambient backlight glow that gently breathes and swells with audio beat,
 * sub-bass depth, high-frequency vocal shimmer, and subtle expanding optical kick rings.
 *
 * - Reads all reactive providers strictly inside the Draw phase (`Modifier.drawWithCache { ... onDrawBehind { ... } }`)
 *   for 0 recompositions and 0 allocations at 120fps.
 */
@Composable
internal fun ObsidianArtworkBacklightGlow(
    primaryColor: Color,
    secondaryColor: Color,
    beatProvider: () -> Float,
    breathProvider: () -> Float,
    visibilityProvider: () -> Float,
    modifier: Modifier = Modifier,
    midHighProvider: () -> Float = { 0f },
    subBassProvider: () -> Float = { 0f },
    kickRingProgressProvider: () -> Float = { 1f },
    kickRingStrengthProvider: () -> Float = { 0f },
) {
    androidx.compose.foundation.layout.Box(
        modifier = modifier.drawWithCache {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val minSide = min(size.width, size.height).coerceAtLeast(1f)
            val baseRadius = (minSide * 0.74f).coerceAtLeast(1f)
            val secondaryOffset = Offset(size.width * 0.56f, size.height * 0.62f)
            val ringStroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.25.dp.toPx())
            val ringColor = lerp(primaryColor, Color.White, 0.38f)
            val primaryBrush = Brush.radialGradient(
                0.00f to primaryColor.copy(alpha = 0.88f),
                0.42f to primaryColor.copy(alpha = 0.36f),
                0.76f to primaryColor.copy(alpha = 0.09f),
                1.00f to Color.Transparent,
                center = Offset(cx, cy),
                radius = baseRadius,
            )
            val secondaryBrush = Brush.radialGradient(
                0.00f to secondaryColor.copy(alpha = 0.68f),
                0.55f to secondaryColor.copy(alpha = 0.18f),
                1.00f to Color.Transparent,
                center = secondaryOffset,
                radius = baseRadius * 0.94f,
            )
            onDrawBehind {
                val vis = visibilityProvider().coerceIn(0f, 1f)
                if (vis <= 0.005f || size.width <= 1f || size.height <= 1f) return@onDrawBehind

                val beat = beatProvider().coerceIn(0f, 1f)
                val sub = subBassProvider().coerceIn(0f, 1f)
                val midHigh = midHighProvider().coerceIn(0f, 1f)
                val breathWave = 0.5f + 0.5f * sin(breathProvider() * (2.0 * PI).toFloat())
                val lowEnergy = maxOf(beat, sub * 0.88f)
                val scale = 1.04f + breathWave * 0.055f + lowEnergy * 0.17f + midHigh * 0.045f
                val primaryAlpha = ((0.18f + breathWave * 0.05f + lowEnergy * 0.20f) * vis).coerceIn(0f, 0.46f)
                val secondaryAlpha = ((0.11f + (1f - breathWave) * 0.04f + midHigh * 0.15f + beat * 0.07f) * vis).coerceIn(0f, 0.34f)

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

                // Expanding optical resonance ring on punchy kick hits
                val ringProg = kickRingProgressProvider().coerceIn(0f, 1f)
                val ringStr = kickRingStrengthProvider().coerceIn(0f, 1f)
                if (ringProg in 0.001f..0.995f && ringStr > 0.02f) {
                    val easeOut = 1f - (1f - ringProg) * (1f - ringProg)
                    val fade = (1f - ringProg) * (1f - ringProg)
                    val ringAlpha = (fade * ringStr * 0.22f * vis).coerceIn(0f, 0.24f)
                    if (ringAlpha > 0.008f) {
                        val ringRadius = minSide * (0.48f + 0.34f * easeOut)
                        drawCircle(
                            color = ringColor.copy(alpha = ringAlpha),
                            radius = ringRadius,
                            center = Offset(cx, cy),
                            style = ringStroke,
                            blendMode = BlendMode.Screen,
                        )
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------------------- NOCT 스튜디오 정밀 헤어라인 스펙트럼 + 중력 피크 도트 (120fps, 0-Allocation)

/**
 * Symmetric studio hairline spectrum analyzer with 120fps gravity peak-hold micro-dots.
 * Anchored cleanly along the artwork-to-title horizon (matching `PLAYER_GUTTER` width) strictly when
 * the user enables the Visualizer.
 */
@Composable
internal fun ObsidianReactiveSpectrumBar(
    state: ReactiveVisualizerState?,
    primaryColor: Color,
    secondaryColor: Color,
    visibilityProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    if (state == null) return
    val pArgb = primaryColor.toArgb()
    val sArgb = secondaryColor.toArgb()
    val pR = (pArgb shr 16) and 0xFF
    val pG = (pArgb shr 8) and 0xFF
    val pB = pArgb and 0xFF
    val sR = (sArgb shr 16) and 0xFF
    val sG = (sArgb shr 8) and 0xFF
    val sB = sArgb and 0xFF

    Box(
        modifier = modifier.drawWithCache {
            val pairCount = 24
            val totalBars = pairCount * 2
            val barWidthPx = 1.8.dp.toPx()
            val barRadiusPx = barWidthPx * 0.5f
            val minBarPx = 1.6.dp.toPx()
            val dotRadiusPx = 0.95.dp.toPx()
            val dotGapPx = 1.8.dp.toPx()
            val baselineStrokePx = 0.6.dp.toPx()

            // Precompute Gaussian horizontal taper & band index map (0 allocation per frame)
            val edgeWeights = FloatArray(totalBars) { idx ->
                val u = (idx + 0.5f) / totalBars.toFloat()
                (0.24f + 0.76f * sin(u * PI).toFloat().coerceAtLeast(0f).pow(0.55f))
            }
            val mirrorBandIdx = IntArray(totalBars) { idx ->
                val distFromCenter = if (idx < pairCount) (pairCount - 1 - idx) else (idx - pairCount)
                // Map center -> low/mid bass (bins 0..31) and outer edges -> crisp treble (up to bin 35)
                ((distFromCenter.toFloat() / (pairCount - 1).coerceAtLeast(1)) * 34f)
                    .roundToInt()
                    .coerceIn(0, ReactiveAudioEngine.BAND_COUNT - 1)
            }
            val mirrorMix = FloatArray(totalBars) { idx ->
                val distFromCenter = if (idx < pairCount) (pairCount - 1 - idx) else (idx - pairCount)
                (distFromCenter.toFloat() / (pairCount - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
            }

            onDrawBehind {
                @Suppress("UNUSED_VARIABLE")
                val tick = state.frameTick.longValue
                val pVis = visibilityProvider().coerceIn(0f, 1f) * state.smoothPresence()
                if (pVis <= 0.008f || size.width <= 4f || size.height <= 4f) return@onDrawBehind

                val w = size.width
                val h = size.height
                val baseY = h - 1f
                val maxExcursion = (h - dotRadiusPx * 2f - dotGapPx - 1f).coerceAtLeast(minBarPx)
                val stepX = w / totalBars.toFloat()
                val nativeCanvas = drawContext.canvas.nativeCanvas
                val fillPaint = state.drawCache.srcFillPaint
                val rect = state.drawCache.tempRect
                fillPaint.shader = null

                // Whisper-subtle calibrated horizon baseline
                fillPaint.color = android.graphics.Color.argb((pVis * 0.11f * 255f).roundToInt().coerceIn(0, 255), 0xEF, 0xEF, 0xF4)
                rect.set(0f, baseY - baselineStrokePx, w, baseY)
                nativeCanvas.drawRect(rect, fillPaint)

                val bands = state.displayBands
                val peaks = state.peakCaps
                for (i in 0 until totalBars) {
                    val bIdx = mirrorBandIdx[i]
                    val taper = edgeWeights[i]
                    val level = (bands[bIdx] * taper).coerceIn(0f, 1f)
                    val peak = (peaks[bIdx] * taper).coerceIn(0f, 1f)
                    val barH = minBarPx + level * (maxExcursion - minBarPx)
                    val cx = (i + 0.5f) * stepX
                    val halfW = barWidthPx * 0.5f

                    // Color blend: center primaryColor -> edge secondaryColor -> moonlight silver lift on high energy
                    val m = mirrorMix[i]
                    val lift = (level * 0.42f + 0.18f).coerceIn(0f, 0.72f)
                    val baseR = pR + ((sR - pR) * m)
                    val baseG = pG + ((sG - pG) * m)
                    val baseB = pB + ((sB - pB) * m)
                    val r = (baseR + (244f - baseR) * lift).roundToInt().coerceIn(0, 255)
                    val g = (baseG + (244f - baseG) * lift).roundToInt().coerceIn(0, 255)
                    val b = (baseB + (248f - baseB) * lift).roundToInt().coerceIn(0, 255)
                    val barAlpha = ((0.24f + 0.62f * level) * pVis).coerceIn(0f, 0.86f)

                    fillPaint.color = android.graphics.Color.argb((barAlpha * 255f).roundToInt().coerceIn(0, 255), r, g, b)
                    rect.set(cx - halfW, baseY - barH, cx + halfW, baseY)
                    nativeCanvas.drawRoundRect(rect, barRadiusPx, barRadiusPx, fillPaint)

                    // Floating gravity peak-hold micro-dot (PureWhite moonlight pinpoint)
                    if (peak > 0.08f) {
                        val peakY = (baseY - (minBarPx + peak * (maxExcursion - minBarPx)) - dotGapPx)
                            .coerceIn(dotRadiusPx, baseY - minBarPx)
                        val dotAlpha = ((0.30f + 0.46f * peak) * pVis).coerceIn(0f, 0.76f)
                        fillPaint.color = android.graphics.Color.argb((dotAlpha * 255f).roundToInt().coerceIn(0, 255), 0xFF, 0xFF, 0xFF)
                        nativeCanvas.drawCircle(cx, peakY, dotRadiusPx, fillPaint)
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------------------- 하단 옵시디언 실크 하모닉 웨이브 (Backdrop Layer, 120fps 0-Allocation)

/**
 * Feather-soft dual silk Bezier harmonic wave undulating along the lower edge of the player backdrop
 * when Visualizer is enabled. Drawn beneath [ReactiveControlLegibilityScrim] so transport controls
 * stay 100% legible.
 */
@Composable
internal fun ObsidianAcousticHorizon(
    state: ReactiveVisualizerState?,
    primaryColor: Color,
    secondaryColor: Color,
    visibilityProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    if (state == null) return
    val pRgb = primaryColor.toArgb() and 0x00FFFFFF
    val sRgb = secondaryColor.toArgb() and 0x00FFFFFF

    Box(
        modifier = modifier.drawWithCache {
            val knotCount = 17 // 16 smooth Bezier spans across width
            val xs = FloatArray(knotCount)
            val ysPrimary = FloatArray(knotCount)
            val ysEcho = FloatArray(knotCount)
            val crestWidthPx = 1.1.dp.toPx()

            onDrawBehind {
                @Suppress("UNUSED_VARIABLE")
                val tick = state.frameTick.longValue
                val pVis = visibilityProvider().coerceIn(0f, 1f) * state.smoothPresence()
                if (pVis <= 0.008f || size.width <= 4f || size.height <= 4f) return@onDrawBehind

                val w = size.width
                val h = size.height
                val bands = state.displayBands
                val phase = state.auroraTimeSec
                val bassEnergy = maxOf(state.bassBounce, state.subGlowSmooth * 0.85f)
                val crestBoost = 0.72f + 0.28f * maxOf(state.smoothSceneBlend(), state.smoothClimaxFusion())

                for (i in 0 until knotCount) {
                    val u = i.toFloat() / (knotCount - 1).toFloat()
                    xs[i] = u * w
                    // Symmetric frequency mapping: center = bass/low-mid, flanks = mid/highs
                    val centerDist = abs(u - 0.5f) * 2f
                    val bIdx = (centerDist * 28f).roundToInt().coerceIn(0, ReactiveAudioEngine.BAND_COUNT - 1)
                    val env = sin(u * PI).toFloat().coerceAtLeast(0f).pow(0.85f)
                    val harmonic = 0.5f + 0.5f * sin(u * 5.2f + phase * 1.35f)
                    val ampPrimary = (bands[bIdx] * 0.72f + bassEnergy * 0.20f + harmonic * state.melodyShimmer * 0.14f)
                        .coerceIn(0f, 1f) * env * crestBoost
                    val ampEcho = (bands[(bIdx + 6).coerceAtMost(ReactiveAudioEngine.BAND_COUNT - 1)] * 0.62f +
                        state.melodyHaloRms * 0.20f + (1f - harmonic) * 0.10f)
                        .coerceIn(0f, 1f) * env

                    ysPrimary[i] = h - (h * 0.08f + h * 0.66f * ampPrimary)
                    ysEcho[i] = h - (h * 0.05f + h * 0.52f * ampEcho)
                }

                val cache = state.drawCache
                val nativeCanvas = drawContext.canvas.nativeCanvas
                val fillPaint = cache.screenFillPaint
                val strokePaint = cache.screenStrokePaint

                // Secondary silk echo wave (behind)
                val echoPath = cache.nativeEchoPath
                echoPath.reset()
                echoPath.moveTo(0f, h)
                echoPath.lineTo(xs[0], ysEcho[0])
                for (i in 1 until knotCount) {
                    val midX = (xs[i - 1] + xs[i]) * 0.5f
                    echoPath.cubicTo(midX, ysEcho[i - 1], midX, ysEcho[i], xs[i], ysEcho[i])
                }
                echoPath.lineTo(w, h)
                echoPath.close()

                fillPaint.shader = null
                fillPaint.color = withArgbAlpha(sRgb, (0.13f + 0.08f * state.melodyShimmer) * pVis)
                nativeCanvas.drawPath(echoPath, fillPaint)

                // Primary silk wave fill + luminous crest hairline
                val fillPath = cache.nativeFillPath
                val wavePath = cache.nativeWavePath
                fillPath.reset()
                wavePath.reset()
                fillPath.moveTo(0f, h)
                fillPath.lineTo(xs[0], ysPrimary[0])
                wavePath.moveTo(xs[0], ysPrimary[0])
                for (i in 1 until knotCount) {
                    val midX = (xs[i - 1] + xs[i]) * 0.5f
                    fillPath.cubicTo(midX, ysPrimary[i - 1], midX, ysPrimary[i], xs[i], ysPrimary[i])
                    wavePath.cubicTo(midX, ysPrimary[i - 1], midX, ysPrimary[i], xs[i], ysPrimary[i])
                }
                fillPath.lineTo(w, h)
                fillPath.close()

                fillPaint.color = withArgbAlpha(pRgb, (0.16f + 0.09f * bassEnergy) * pVis)
                nativeCanvas.drawPath(fillPath, fillPaint)

                strokePaint.shader = null
                strokePaint.strokeWidth = crestWidthPx
                strokePaint.color = withArgbAlpha(0xEFEFF4, (0.16f + 0.16f * maxOf(bassEnergy, state.melodyShimmer)) * pVis)
                nativeCanvas.drawPath(wavePath, strokePaint)
            }
        },
    )
}


