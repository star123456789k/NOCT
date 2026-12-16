package com.prism.music.custom

import com.prism.music.custom.vfx.OpticalSpatialMask

/**
 * Shared optical color and Spatial Masking helpers retained for NOCT's 6-engine Leica Cinema VFX
 * pipeline and Obsidian design-system tests.
 *
 * All legacy cartoon, clipart, sticker, heart, and flat-shape mood renderers have been permanently
 * removed in favor of the data-driven optical engines under `com.prism.music.custom.vfx`.
 */
internal const val OBSIDIAN_BOKEH_OPACITY_SCALE: Float = 0.42f
internal const val OBSIDIAN_BOKEH_MAX_ORB_ALPHA: Float = 0.24f

internal fun argb(rgb: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (a shl 24) or (rgb and 0x00FFFFFF)
}

internal fun lerpRgb(rgbA: Int, rgbB: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val rA = (rgbA ushr 16) and 0xFF
    val gA = (rgbA ushr 8) and 0xFF
    val bA = rgbA and 0xFF
    val rB = (rgbB ushr 16) and 0xFF
    val gB = (rgbB ushr 8) and 0xFF
    val bB = rgbB and 0xFF
    val r = (rA + (rB - rA) * f + 0.5f).toInt().coerceIn(0, 255)
    val g = (gA + (gB - gA) * f + 0.5f).toInt().coerceIn(0, 255)
    val b = (bA + (bB - bA) * f + 0.5f).toInt().coerceIn(0, 255)
    return (r shl 16) or (g shl 8) or b
}

/**
 * 중앙 가사·재생 컨트롤 영역(화면 중앙~하단 40%)만 부드럽게 보호 마스킹(alpha * 0.35f)하고
 * 상단·좌우 가장자리·앨범 뒤편은 1.0f로 또렷하게 노출하는 Spatial Masking 감쇠 계수.
 */
internal fun centralReadabilityAttenuation(xNorm: Float, yNorm: Float): Float =
    OpticalSpatialMask.factor(xNorm, yNorm)
