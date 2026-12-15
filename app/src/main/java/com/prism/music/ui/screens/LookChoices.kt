package com.prism.music.ui.screens

import com.prism.music.R
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.SettingsRepository
import com.prism.music.tr

/** Changing screens (1.8.0): "Fades between screens" and "Slide between screens" (#208) as one choice. */
enum class ScreenChange(val label: String) { FADE(tr(R.string.fade)), SLIDE(tr(R.string.slide)), NONE(tr(R.string.none)) }

/**
 * Customize Prism's merged screen-transition choices.
 */
object LookChoices {
    /** Slide only ever worked with fades on, so fades off reads as None whatever pageSlide says. */
    fun screenChange(s: AppSettings): ScreenChange = when {
        !s.behavior.screenFades -> ScreenChange.NONE
        s.behavior.pageSlide -> ScreenChange.SLIDE
        else -> ScreenChange.FADE
    }

    /** screenFades, pageSlide. */
    fun screenChangeValues(c: ScreenChange): Pair<Boolean, Boolean> = when (c) {
        ScreenChange.FADE -> true to false
        ScreenChange.SLIDE -> true to true
        ScreenChange.NONE -> false to false
    }

    fun setScreenChange(prefs: SettingsRepository, c: ScreenChange) {
        val (fades, slide) = screenChangeValues(c)
        prefs.setPageSlide(slide)
        prefs.setScreenFades(fades)
    }
}
