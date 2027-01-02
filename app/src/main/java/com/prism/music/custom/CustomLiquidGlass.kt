package com.prism.music.custom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.data.prefs.PerformancePart
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalHazeState
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.glassSamplesThePage
import android.view.WindowManager
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogWindowProvider
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.anodizedSmokedObsidian
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 형제(Sibling) [HazeState] 홀더.
 * MainActivity 루트의 [LocalHazeState]와 분리해 페이지 내부에서 자기 자신을 샘플링하는 문제를 차단합니다.
 */
val LocalExtendedHazeState = compositionLocalOf<HazeState?> { null }

/**
 * 시네마틱 옵시디언 & 스모크드 옵티컬 글래스 공용 유틸리티.
 *
 * 구버전 다중 유리 모드(크리스탈 톤, 프리즘 신스, 유리 4종, 흐림/서리 슬라이더)는 전면 철거되었으며,
 * 모든 유리 표면은 단일 「아노다이징 스모크드 옵시디언」 + Top-Only Specular(0.75.dp) 시스템으로 통일되었습니다.
 */
object CustomLiquidGlass {

    /**
     * 동심원 곡률(Concentric Corner Radius): `내부 반지름 = 외부 반지름 - 패딩`.
     */
    fun concentricRadius(outer: Dp, padding: Dp, min: Dp = 1.dp): Dp =
        (outer - padding).coerceAtLeast(min)

    /**
     * 앨범 커버 추출 색상을 다크/라이트 옵시디언 유리 위에서 조화롭게 보정하는 순수 함수.
     */
    fun harmonizeAccentForGlass(accent: Color, isDark: Boolean = true): Color {
        if (!accent.isSpecified) return if (isDark) Color(0xFFDDE3EE) else Color(0xFF3A4458)
        val r = accent.red.coerceIn(0f, 1f)
        val g = accent.green.coerceIn(0f, 1f)
        val b = accent.blue.coerceIn(0f, 1f)
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f
        val s = if (delta < 1e-4f) 0f else delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-4f)
        val h = when {
            delta < 1e-4f -> 0f
            maxC == r -> (((g - b) / delta) % 6f + 6f) % 6f * 60f
            maxC == g -> (((b - r) / delta) + 2f) * 60f
            else -> (((r - g) / delta) + 4f) * 60f
        }
        if (s < 0.08f) {
            val neutralL = if (isDark) 0.78f else 0.36f
            return hslToColor(0f, 0.03f, neutralL, accent.alpha)
        }
        val harmonizedS = if (isDark) s.coerceIn(0.24f, 0.70f) else s.coerceIn(0.28f, 0.74f)
        val warmHighlightCap = if (h in 40f..115f) 0.70f else 0.75f
        val harmonizedL = if (isDark) l.coerceIn(0.56f, warmHighlightCap) else l.coerceIn(0.32f, 0.52f)
        return hslToColor(h, harmonizedS, harmonizedL, accent.alpha)
    }

    /**
     * 고명도 커버 위에 흰색 텍스트/아이콘이 얹힐 때 WCAG AA 4.5:1 이상 대비를 보장하도록 휘도를 클램핑합니다.
     */
    fun clampCoverSurfaceForWhiteText(coverColor: Color, maxLuminance: Float = 0.175f): Color {
        if (!coverColor.isSpecified) return ObsidianColors.SurfaceLevel1
        val currentLum = coverColor.luminance()
        if (currentLum <= maxLuminance) return coverColor
        val darkAnchor = ObsidianColors.Canvas
        var lo = 0f
        var hi = 1f
        repeat(10) {
            val mid = (lo + hi) * 0.5f
            val candidate = lerp(coverColor, darkAnchor, mid)
            if (candidate.luminance() > maxLuminance) lo = mid else hi = mid
        }
        return lerp(coverColor, darkAnchor, hi).copy(alpha = coverColor.alpha)
    }

    /**
     * 음각 다크 스모크드 옵시디언 채우기 (시트 내부 리스트 카드 · 가사 인용 박스 · 시크바 홈 공용).
     */
    fun recessedGlassFill(
        dark: Boolean,
        surfaceHint: Color = Color.Unspecified,
        alpha: Float = if (dark) 0.62f else 0.74f,
    ): Color {
        return if (dark) {
            val safeHint = if (surfaceHint.isSpecified) clampCoverSurfaceForWhiteText(surfaceHint, 0.16f) else ObsidianColors.SurfaceLevel1
            lerp(ObsidianColors.Canvas, safeHint, 0.25f).copy(alpha = alpha.coerceIn(0.32f, 0.84f))
        } else {
            val safeHint = if (surfaceHint.isSpecified) lerp(Color.White, surfaceHint, 0.08f) else Color(0xFFF3F5FA)
            safeHint.copy(alpha = alpha.coerceIn(0.55f, 0.88f))
        }
    }

    /**
     * Top-Only Specular 수직 그라데이션 테두리 브러시.
     */
    fun specularGlassBorderBrush(
        dark: Boolean,
        accentTint: Color = Color.Unspecified,
        elevated: Boolean = false,
    ): Brush {
        val topAlpha = if (elevated) 0.22f else 0.16f
        val midAlpha = if (elevated) 0.05f else 0.03f
        val botAlpha = if (elevated) 0.02f else 0.00f
        return if (dark) {
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = topAlpha),
                0.35f to Color.White.copy(alpha = midAlpha),
                1.00f to Color.White.copy(alpha = botAlpha),
            )
        } else {
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = if (elevated) 0.78f else 0.62f),
                0.45f to Color.White.copy(alpha = 0.18f),
                1.00f to Color.Black.copy(alpha = 0.06f),
            )
        }
    }

    /**
     * `Modifier.drawWithCache`에 캐싱된 `0.75.dp` Top-Only Specular 수직 그라데이션 스트로크.
     */
    @Composable
    fun Modifier.specularGlassBorder(
        shape: Shape,
        dark: Boolean = LocalIsDark.current,
        width: Dp = 0.75.dp,
        accentTint: Color = Color.Unspecified,
        elevated: Boolean = false,
    ): Modifier {
        val tier = if (elevated) ObsidianStrokeTier.FloatingGlass else ObsidianStrokeTier.Level2
        return this.obsidianSpecularStroke(shape = shape, tier = tier, strokeWidth = width)
    }

    private fun hslToColor(h: Float, s: Float, l: Float, alpha: Float): Color {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c * 0.5f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
            alpha = alpha,
        )
    }

    /**
     * 절전 모드 / 기기 발열(THERMAL_STATUS_MODERATE 이상) 시 광학 강도를 자동 완화하는 순수 함수.
     */
    fun effectiveGlassIntensityScale(
        baseScale: Float,
        isPowerSaveMode: Boolean,
        thermalStatus: Int,
    ): Float {
        if (baseScale <= 0f) return 0f
        return when {
            thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> (baseScale * 0.55f).coerceIn(0.45f, 0.72f)
            isPowerSaveMode || thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ->
                (baseScale * 0.72f).coerceIn(0.55f, 0.85f)
            else -> baseScale
        }
    }

    /** 절전 모드 또는 심각한 발열(SEVERE 이상) 시 실시간 백드롭 블러 샘플링을 경량 유리 폴백으로 전환 */
    fun shouldThrottleBackdropSampling(
        isPowerSaveMode: Boolean,
        thermalStatus: Int,
    ): Boolean = isPowerSaveMode || thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

    private val powerThermalState = MutableStateFlow(false to PowerManager.THERMAL_STATUS_NONE)
    @Volatile
    private var powerThermalRegistered = false

    private fun ensurePowerThermalRegistered(context: Context) {
        if (powerThermalRegistered) return
        synchronized(this) {
            if (powerThermalRegistered) return
            val appCtx = context.applicationContext ?: context
            val pm = runCatching { appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
            val initialPowerSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
            val initialThermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE }
                    .getOrDefault(PowerManager.THERMAL_STATUS_NONE)
            } else {
                PowerManager.THERMAL_STATUS_NONE
            }
            powerThermalState.value = initialPowerSave to initialThermal
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    val ps = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
                    powerThermalState.value = ps to powerThermalState.value.second
                }
            }
            val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.registerReceiver(receiver, filter)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
                runCatching {
                    pm.addThermalStatusListener { status ->
                        powerThermalState.value = powerThermalState.value.first to status
                    }
                }
            }
            powerThermalRegistered = true
        }
    }

    @Composable
    private fun rememberPowerThermalGuardrail(): Pair<Boolean, Int> {
        val context = LocalContext.current
        remember(context) {
            ensurePowerThermalRegistered(context)
            true
        }
        return powerThermalState.collectAsState().value
    }

    /** 옵시디언 스모크드 글래스 시스템 활성 여부 */
    @Composable
    fun isEnabled(): Boolean {
        val s = LocalAppSettings.current
        return s.liquidGlass || s.frostedGlass
    }

    /** 절전/발열 가드레일을 반영한 광학 강도 배율 (비활성 시 0f) */
    @Composable
    fun intensityScale(): Float {
        val enabled = isEnabled()
        val (powerSave, thermal) = rememberPowerThermalGuardrail()
        if (!enabled) return 0f
        return effectiveGlassIntensityScale(1.0f, powerSave, thermal)
    }

    /** 비주얼라이저 및 분위기 이펙트용 광학 질감 강도 */
    @Composable
    fun visualizerOpticsStrength(): Float {
        val s = LocalAppSettings.current
        val enabled = isEnabled()
        val scale = intensityScale()
        if (!enabled || s.performancePauses(PerformancePart.GLASS)) return 0f
        return scale
    }

    /** 현재 기기/설정에서 형제 HazeSource 샘플링이 활성화되어야 하는지 */
    @Composable
    fun shouldSampleBackdrop(): Boolean {
        val s = LocalAppSettings.current
        val (powerSave, thermal) = rememberPowerThermalGuardrail()
        if (shouldThrottleBackdropSampling(powerSave, thermal)) return false
        return glassSamplesThePage(Build.VERSION.SDK_INT, s.liquidGlass, s.frostedGlass)
    }

    /** 현재 트리에서 안전하게 분리된 형제 [HazeState]로 실시간 블러 유리를 그릴 수 있는지 */
    @Composable
    fun isHazeReady(): Boolean {
        val sample = shouldSampleBackdrop()
        val haze = LocalExtendedHazeState.current
        return sample && haze != null
    }

    /**
     * 플레이어/오버레이 위 버튼·캡슐용 스모크드 옵시디언 글래스 컨테이너.
     */
    @Composable
    fun MediaGlassBox(
        modifier: Modifier = Modifier,
        shape: Shape = RoundedCornerShape(4.dp),
        active: Boolean = false,
        pressed: Boolean = false,
        elevation: Dp = 6.dp,
        fallbackBg: Color = Color.Unspecified,
        fallbackBorder: Color = Color.Unspecified,
        glassTint: Color = Color.Unspecified,
        accentTint: Color = Color.Unspecified,
        contentAlignment: Alignment = Alignment.Center,
        content: @Composable BoxScope.() -> Unit,
    ) {
        val haze = LocalExtendedHazeState.current
        val sampleBackdrop = shouldSampleBackdrop()
        val effectiveActive = active || pressed
        val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(4.dp)

        if (sampleBackdrop && haze != null) {
            val resolvedTint = when {
                pressed -> ObsidianColors.SurfaceLevel3.copy(alpha = 0.86f)
                active -> ObsidianColors.SurfaceLevel3.copy(alpha = 0.78f)
                glassTint.isSpecified -> glassTint
                else -> ObsidianColors.SurfaceLevel2.copy(alpha = 0.72f)
            }
            CompositionLocalProvider(LocalHazeState provides haze) {
                GlassSurface(
                    modifier = modifier,
                    shape = rounded,
                    tint = resolvedTint,
                    onMedia = true,
                    elevation = elevation,
                    contentAlignment = contentAlignment,
                    content = content,
                )
            }
        } else {
            val fill = when {
                pressed -> ObsidianColors.SurfaceLevel3
                active -> ObsidianColors.SurfaceLevel3.copy(alpha = 0.92f)
                fallbackBg.isSpecified -> fallbackBg
                else -> ObsidianColors.SurfaceLevel2.copy(alpha = 0.90f)
            }
            val tier = if (effectiveActive) ObsidianStrokeTier.FloatingGlass else ObsidianStrokeTier.Level2
            Box(
                modifier = modifier
                    .clip(shape)
                    .background(fill, shape)
                    .obsidianSpecularStroke(shape = shape, tier = tier),
                contentAlignment = contentAlignment,
                content = content,
            )
        }
    }

    /**
     * 일반 페이지/시트 위 스모크드 옵시디언 글래스 컨테이너.
     */
    @Composable
    fun SurfaceGlassBox(
        modifier: Modifier = Modifier,
        shape: Shape = RoundedCornerShape(6.dp),
        tint: Color = Color.Unspecified,
        elevation: Dp = 8.dp,
        active: Boolean = false,
        pressed: Boolean = false,
        accentTint: Color = Color.Unspecified,
        contentAlignment: Alignment = Alignment.Center,
        content: @Composable BoxScope.() -> Unit,
    ) {
        val haze = LocalExtendedHazeState.current
        val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(6.dp)
        val resolvedTint = when {
            tint.isSpecified -> tint
            pressed -> ObsidianColors.SurfaceLevel3
            active -> ObsidianColors.SurfaceLevel3.copy(alpha = 0.88f)
            else -> Color.Unspecified
        }
        CompositionLocalProvider(LocalHazeState provides haze) {
            GlassSurface(
                modifier = modifier,
                shape = rounded,
                tint = resolvedTint,
                onMedia = false,
                elevation = elevation,
                contentAlignment = contentAlignment,
                content = content,
            )
        }
    }

    /**
     * 상단 미세 스페큘러 메니스커스 브러시 (아노다이징 스모크드 옵시디언 톤).
     */
    @Composable
    fun topMeniscusBrush(
        dark: Boolean,
        active: Boolean = false,
        pressed: Boolean = false,
        intensity: Float = 1f,
    ): Brush {
        val s = intensity.coerceIn(0.5f, 1.2f)
        val topA = ((if (pressed) 0.14f else if (active) 0.10f else 0.07f) * s).coerceIn(0f, 0.18f)
        return Brush.verticalGradient(
            0.00f to Color.White.copy(alpha = topA),
            0.35f to Color.White.copy(alpha = topA * 0.25f),
            1.00f to Color.Transparent,
        )
    }

    /**
     * Top-Only Specular 수직 그라데이션 림 브러시 (0.75.dp 기준).
     */
    @Composable
    fun specularRimBrush(
        dark: Boolean = LocalIsDark.current,
        active: Boolean = false,
        accentTint: Color = Color.Unspecified,
        intensity: Float = 1f,
    ): Brush = specularGlassBorderBrush(dark = dark, accentTint = accentTint, elevated = active)

    /**
     * 아노다이징 스모크드 옵시디언 크롬 오버레이 (`0.75.dp` Top-Only Specular 스트로크).
     */
    @Composable
    fun Modifier.liquidGlassChrome(
        shape: Shape,
        dark: Boolean,
        active: Boolean = false,
        pressed: Boolean = false,
        accentTint: Color = Color.Unspecified,
        intensity: Float = 1f,
        borderWidth: Dp = 0.75.dp,
    ): Modifier {
        val tier = if (active || pressed) ObsidianStrokeTier.FloatingGlass else ObsidianStrokeTier.Level2
        return this.obsidianSpecularStroke(shape = shape, tier = tier, strokeWidth = borderWidth)
    }

    /** `0.75.dp` Top-Only Specular 림 모디파이어. */
    @Composable
    fun Modifier.extendedGlassRim(
        shape: Shape,
        dark: Boolean = LocalIsDark.current,
        active: Boolean = false,
        width: Dp = 0.75.dp,
        accentTint: Color = Color.Unspecified,
    ): Modifier {
        val tier = if (active) ObsidianStrokeTier.FloatingGlass else ObsidianStrokeTier.Level2
        return this.obsidianSpecularStroke(shape = shape, tier = tier, strokeWidth = width)
    }

    /**
     * 터치 시 부드럽게 눌리며 탄성 있게 복원되는 프레스 모디파이어.
     */
    @Composable
    fun Modifier.liquidGlassPress(
        interactionSource: MutableInteractionSource,
        enabled: Boolean = true,
        scaleDown: Float = LiquidCapsuleMotion.BUTTON_PRESS_SCALE,
    ): Modifier {
        val reduceMotion = LocalAppSettings.current.reduceMotion
        if (!enabled || reduceMotion) return this
        val pressed by interactionSource.collectIsPressedAsState()
        val scaleState = animateFloatAsState(
            targetValue = if (pressed) scaleDown else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
            label = "liquidGlassPress",
        )
        return this.graphicsLayer {
            val s = scaleState.value
            scaleX = s
            scaleY = s
        }
    }

    /**
     * 메인 플레이어 앨범 커버 미세 스페큘러 틸트 (모션 줄이기/성능 모드 시 자동 비활성).
     */
    @Composable
    fun Modifier.coverHolographicTilt(
        enabled: Boolean = true,
        weightProvider: () -> Float = { 1f },
    ): Modifier = this

    /**
     * 플레이어 메인 앨범 커버용 절제된 스모크드 옵티컬 글래스 베젤 & 스와이프 광택.
     * RGB 무지개 포일·크리스탈 색분산 없이 중립 화이트 스페큘러만 사용합니다.
     */
    @Composable
    fun Modifier.coverGlassOverlay(
        shape: Shape,
        energyProvider: () -> Float,
        swipeFractionProvider: () -> Float,
        accentTint: Color = Color.Unspecified,
        visibility: () -> Float = { 1f },
    ): Modifier {
        val s = LocalAppSettings.current
        if (!isEnabled() || s.performanceMode || s.performancePauses(PerformancePart.GLASS)) return this
        val reduceMotion = s.reduceMotion
        return this
            .drawWithCache {
                val w = size.width
                val h = size.height
                val outline = shape.createOutline(size, layoutDirection, this)
                val clipPath = Path().apply {
                    when (outline) {
                        is Outline.Rectangle -> addRect(outline.rect)
                        is Outline.Rounded -> addRoundRect(outline.roundRect)
                        is Outline.Generic -> addPath(outline.path)
                    }
                }
                val safeW = w.coerceAtLeast(1f)
                val safeH = h.coerceAtLeast(1f)
                val swipeRibbonBrush = Brush.linearGradient(
                    0.0f to Color.Transparent,
                    0.35f to Color.White.copy(alpha = 0.28f),
                    0.5f to Color.White.copy(alpha = 0.55f),
                    0.65f to Color.White.copy(alpha = 0.28f),
                    1.0f to Color.Transparent,
                    start = Offset(-safeW * 0.24f, 0f),
                    end = Offset(safeW * 0.24f, safeH),
                )
                onDrawWithContent {
                    drawContent()
                    val vis = visibility().coerceIn(0f, 1f)
                    if (vis <= 0.01f || w <= 4f || h <= 4f || reduceMotion) return@onDrawWithContent
                    val swipeFrac = swipeFractionProvider().coerceIn(-1f, 1f)
                    val swipeMag = abs(swipeFrac)
                    if (swipeMag > 0.015f) {
                        clipPath(clipPath) {
                            val cx = w * (0.5f - swipeFrac * 0.42f)
                            val sheenAlpha = (min(1f, swipeMag * 1.3f) * 0.08f * vis).coerceIn(0f, 0.12f)
                            translate(left = cx) {
                                drawRect(
                                    brush = swipeRibbonBrush,
                                    topLeft = Offset(-cx, 0f),
                                    size = Size(w, h),
                                    alpha = sheenAlpha,
                                    blendMode = BlendMode.Screen,
                                )
                            }
                        }
                    }
                }
            }
            .obsidianSpecularStroke(shape = shape, tier = ObsidianStrokeTier.Level2)
    }

    /** 시트 등 Z축 상위 레이어 뒤쪽 배경에 적용하는 광학 가우시안 블러 반경(dp) */
    internal const val MODAL_BACKDROP_BLUR_DP = 40f

    /** 바텀시트 상단 드래그 핸들 표준 불투명도 (테두리 없는 단색 white @ 0.22f) */
    internal const val OBSIDIAN_DRAG_HANDLE_ALPHA = 0.25f

    /** 바텀시트 내부 리스트 그룹(단일/복수 항목 공통) 통일 모서리 반경 (v3.0: 6.dp) */
    internal const val OBSIDIAN_SHEET_GROUP_RADIUS_DP = 6f
    val OBSIDIAN_SHEET_GROUP_RADIUS: Dp = OBSIDIAN_SHEET_GROUP_RADIUS_DP.dp

    /** 댓글·AI 분석 등 텍스트 밀도가 높은 오버레이용 딥 스모크 베이스 틴트 */
    val OBSIDIAN_DENSE_OVERLAY_TINT: Color = Color(0xFF0C0C0F)
    internal const val OBSIDIAN_DENSE_OVERLAY_BLUR_ALPHA = 0.86f
    internal const val OBSIDIAN_DENSE_OVERLAY_FALLBACK_ALPHA = 0.96f

    /** API 31+에서 현재 ModalBottomSheet 다이얼로그 윈도우에 실시간 블러 사용 가능 여부 */
    @Composable
    fun supportsModalWindowBlur(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !isEnabled()) return false
        val settings = LocalAppSettings.current
        if (settings.performanceMode || settings.performancePauses(PerformancePart.GLASS)) return false
        val view = LocalView.current
        return remember(view) {
            runCatching {
                val window = (view.parent as? DialogWindowProvider)?.window
                window?.windowManager?.isCrossWindowBlurEnabled == true
            }.getOrDefault(false)
        }
    }

    /**
     * API 31+ ModalBottomSheet 다이얼로그 윈도우 뒤에 실시간 광학 블러를 적용합니다.
     * API < 31 또는 저사양·성능 모드 기기에서는 안전하게 생략되며, 시트 본체는 아노다이징 스모크드 옵시디언으로 자동 폴백됩니다.
     */
    @Composable
    fun ApplyModalWindowBlur(
        enabled: Boolean = true,
        radiusDp: Dp = MODAL_BACKDROP_BLUR_DP.dp,
    ) {
        val settings = LocalAppSettings.current
        val active = enabled && isEnabled() && !settings.performanceMode && !settings.performancePauses(PerformancePart.GLASS)
        val view = LocalView.current
        val radiusPx = with(LocalDensity.current) { radiusDp.roundToPx().coerceIn(0, 120) }
        SideEffect {
            runCatching {
                view.isVerticalScrollBarEnabled = false
                view.isHorizontalScrollBarEnabled = false
                val window = (view.parent as? DialogWindowProvider)?.window ?: return@runCatching
                window.decorView.isVerticalScrollBarEnabled = false
                window.decorView.isHorizontalScrollBarEnabled = false
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@runCatching
                val canBlur = active && window.windowManager.isCrossWindowBlurEnabled
                if (canBlur && radiusPx > 0) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val attrs = window.attributes
                    if (attrs.blurBehindRadius != radiusPx) {
                        attrs.blurBehindRadius = radiusPx
                        window.attributes = attrs
                    }
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val attrs = window.attributes
                    if (attrs.blurBehindRadius != 0) {
                        attrs.blurBehindRadius = 0
                        window.attributes = attrs
                    }
                }
            }
        }
    }

    /** 바텀 시트용 스모크드 옵시디언 컨테이너 색상 (블러 불가 시 아노다이징 스모크드 옵시디언 0.96f로 자동 폴백) */
    @Composable
    fun glassSheetContainerColor(fallback: Color = ObsidianColors.SurfaceLevel1): Color {
        if (!isEnabled()) return fallback
        val liveWindowBlur = supportsModalWindowBlur()
        return if (liveWindowBlur) {
            ObsidianColors.SurfaceLevel1.copy(alpha = 0.86f)
        } else {
            ObsidianColors.SurfaceLevel1.copy(alpha = 0.96f)
        }
    }

    /** AI 가사 해석·옵션 등 읽기 중심 바텀시트용 고가독성 스모크드 옵시디언 배경색 */
    @Composable
    fun glassReadingSheetContainerColor(fallback: Color = ObsidianColors.SurfaceLevel1): Color {
        if (!isEnabled()) return fallback
        val liveWindowBlur = supportsModalWindowBlur()
        return if (liveWindowBlur) {
            OBSIDIAN_DENSE_OVERLAY_TINT.copy(alpha = OBSIDIAN_DENSE_OVERLAY_BLUR_ALPHA)
        } else {
            OBSIDIAN_DENSE_OVERLAY_TINT.copy(alpha = OBSIDIAN_DENSE_OVERLAY_FALLBACK_ALPHA)
        }
    }

    /** 댓글창·AI 해설 등 텍스트 밀도가 높은 오버레이용 고밀도 딥 스모크 컨테이너 색상 */
    @Composable
    fun denseOverlaySheetContainerColor(liveBlurActive: Boolean = supportsModalWindowBlur()): Color {
        return if (liveBlurActive && isEnabled()) {
            OBSIDIAN_DENSE_OVERLAY_TINT.copy(alpha = OBSIDIAN_DENSE_OVERLAY_BLUR_ALPHA)
        } else {
            OBSIDIAN_DENSE_OVERLAY_TINT.copy(alpha = OBSIDIAN_DENSE_OVERLAY_FALLBACK_ALPHA)
        }
    }

    /** 바텀 시트 뒤쪽 스크림 */
    @Composable
    fun readingSheetScrimColor(): Color {
        val liveWindowBlur = supportsModalWindowBlur()
        return Color.Black.copy(alpha = if (liveWindowBlur) 0.52f else 0.68f)
    }

    /** 바텀 시트 상단 드래그 핸들 — NOCT v3.0 정밀 절삭 바 (32dp × 2.5dp, 1dp 모서리, white @ 25%) */
    @Composable
    fun GlassDragHandle(modifier: Modifier = Modifier) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 8.dp)
                .testTag("obsidian_sheet_drag_handle"),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(width = 32.dp, height = 2.5.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(Color.White.copy(alpha = OBSIDIAN_DRAG_HANDLE_ALPHA)),
            )
        }
    }

    /**
     * 모달 바텀시트 & 도킹 오버레이 외곽 표면 물성:
     * - API 31+ 실시간 블러([hazeState] 제공 시 Haze 40dp 블러, 또는 다이얼로그 윈도우 블러) + 어두운 스모크 틴트 + `0.75.dp` Top-Only Specular(`FloatingGlass`).
     * - API < 31 / 저사양 / 블러 비활성 시 **아노다이징 스모크드 옵시디언**(`#1E1E24 @ 0.94f` → `#111115 @ 0.96f`, 고밀도 텍스트 오버레이는 `#15151A @ 0.96f` → `#0C0C0F @ 0.98f`) 자동 폴백.
     */
    @Composable
    fun Modifier.obsidianModalSheetSurface(
        shape: Shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        denseTextOverlay: Boolean = false,
        hazeState: HazeState? = null,
    ): Modifier {
        val settings = LocalAppSettings.current
        val allowLiveBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            isEnabled() &&
            !settings.performanceMode &&
            !settings.performancePauses(PerformancePart.GLASS)

        if (allowLiveBlur && hazeState != null) {
            val veil = remember(denseTextOverlay) {
                if (denseTextOverlay) {
                    com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2SheetBackground
                } else {
                    com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2DeckBackground
                }
            }
            val blurStyle = remember(veil) {
                HazeBlurStyle {
                    blurRadius(MODAL_BACKDROP_BLUR_DP.dp)
                    noiseFactor(0f)
                    colorEffects(listOf(HazeColorEffect.tint(veil)))
                }
            }
            return this
                .clip(shape)
                .hazeBlur(
                    input = HazeInput.Backdrop(hazeState),
                    style = blurStyle,
                    performanceMode = HazePerformanceMode.Default,
                )
                .obsidianSpecularStroke(shape = shape, tier = ObsidianStrokeTier.SheetTopGlow)
        }

        val windowBlurActive = allowLiveBlur && supportsModalWindowBlur()
        if (windowBlurActive) {
            val fill = if (denseTextOverlay) {
                com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2SheetBackground
            } else {
                com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2DeckBackground
            }
            return this
                .clip(shape)
                .background(fill, shape)
                .obsidianSpecularStroke(shape = shape, tier = ObsidianStrokeTier.SheetTopGlow)
        }

        // API < 31 / 저사양 / non-blur 폴백: Z2 스모크드 시트 (#09090B @ 94% ~ #101014 @ 98%)
        return if (denseTextOverlay) {
            val denseGradient = remember {
                Brush.verticalGradient(
                    0f to com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2SheetBackground,
                    1f to com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2DeckBaseColor.copy(alpha = com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2SheetAlpha),
                )
            }
            this
                .clip(shape)
                .background(denseGradient, shape)
                .obsidianSpecularStroke(shape = shape, tier = ObsidianStrokeTier.SheetTopGlow)
        } else {
            this
                .clip(shape)
                .background(com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2SheetBackground, shape)
                .obsidianSpecularStroke(shape = shape, tier = ObsidianStrokeTier.SheetTopGlow)
        }
    }

    /** 바텀 시트 상단 아노다이징 스모크드 옵시디언 베벨 장식 Modifier */
    @Composable
    fun Modifier.glassSheetSurface(shape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)): Modifier {
        return this.obsidianModalSheetSurface(shape = shape, denseTextOverlay = false)
    }
}
