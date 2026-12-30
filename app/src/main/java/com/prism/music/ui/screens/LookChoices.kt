package com.prism.music.ui.screens

import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.SettingsRepository
import com.prism.music.trBi

/**
 * Settings → Display & icons → "Changing screens" (화면 전환).
 *
 * Consolidated to 2 signature options:
 * - [NOCT_MOTION]: Default NOCT spatial motion (Sequential Obsidian Fade-Through tabs,
 *   3D Depth Parallax Push/Pop, Cinematic Lift player modal, Optical Focus hero reveal).
 * - [REDUCE_MOTION]: Ultra-short clean fade with zero translation/scale.
 */
enum class ScreenChange(private val labelKo: String, private val labelEn: String) {
    NOCT_MOTION("NOCT 모션 (기본)", "NOCT Motion (Default)"),
    REDUCE_MOTION("움직임 줄이기", "Reduce motion");

    val label: String get() = trBi(labelKo, labelEn)
}

/**
 * Pure backward-compatible mapping between the 2-choice [ScreenChange] UI and the underlying
 * persisted `screenFades` / `pageSlide` preference keys:
 * - Legacy "페이드" (`screenFades = true, pageSlide = false`) → [ScreenChange.NOCT_MOTION]
 * - Legacy "슬라이드" (`screenFades = true, pageSlide = true`) → [ScreenChange.NOCT_MOTION]
 * - Legacy "없음" (`screenFades = false, pageSlide = *`) → [ScreenChange.REDUCE_MOTION]
 */
object LookChoices {
    fun screenChange(s: AppSettings): ScreenChange =
        if (!s.behavior.screenFades) ScreenChange.REDUCE_MOTION else ScreenChange.NOCT_MOTION

    /** Resolves `(screenFades, pageSlide)` preference values for [c]. */
    fun screenChangeValues(c: ScreenChange): Pair<Boolean, Boolean> = when (c) {
        ScreenChange.NOCT_MOTION -> true to true
        ScreenChange.REDUCE_MOTION -> false to false
    }

    fun setScreenChange(prefs: SettingsRepository, c: ScreenChange) {
        val (fades, slide) = screenChangeValues(c)
        prefs.setScreenFades(fades)
        prefs.setPageSlide(slide)
    }
}
