package com.prism.music.ui.screens.settings

import android.appwidget.AppWidgetManager
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.prism.music.R
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.ContrastLevel
import com.prism.music.data.prefs.asItComes
import com.prism.music.tr
import com.prism.music.trBi
import com.prism.music.ui.screens.LookChoices
import com.prism.music.ui.screens.ScreenChange
import com.prism.music.ui.screens.SettingEntry
import com.prism.music.ui.screens.WidgetConfigActivity
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.widget.WidgetOptionsStore
import com.prism.music.widget.WidgetStyle

private val page = SettingsPageId.THEME_COLORS

private fun changesInfo(what: String, changes: String): String =
    tr(R.string.changes, what, changes)

/**
 * "Reset this page": one line per row that differs from how Prism comes.
 */
fun themeColorsChanges(s: AppSettings, dark: Boolean): List<String> {
    val d = s.asItComes()
    val out = ArrayList<String>()
    fun line(changed: Boolean, title: Int, now: String, default: String) {
        if (changed) out += resetLine(tr(title), now, default)
    }
    line(
        LookChoices.screenChange(s) != LookChoices.screenChange(d),
        R.string.changing_screens,
        LookChoices.screenChange(s).label,
        LookChoices.screenChange(d).label,
    )
    line(
        s.contrast != d.contrast,
        R.string.text_contrast,
        s.contrast.label,
        d.contrast.label,
    )
    return out
}

/**
 * Settings → Theme & colors: streamlined for the single-signature Cinematic Obsidian design system.
 * Legacy light/dark/black mode, rainbow spectrum, accent pickers, page backgrounds, and glass toggles
 * have been retired while keeping stored keys safely ignored.
 */
@Composable
fun ThemeColorsPage(bottomPadding: Dp, find: String? = null, showBack: Boolean = true, onSearch: (() -> Unit)? = null) {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val dark = LocalIsDark.current
    val d = s.asItComes()
    val widgets = placedWidgets()

    SettingsPageScaffold(
        page.title,
        bottomPadding,
        showBack = showBack,
        onSearch = onSearch,
        find = find,
        reset = PageReset(themeColorsChanges(s, dark)) {
            prefs.resetLookKeys(themeColorsLookKeys)
            LookChoices.setScreenChange(prefs, LookChoices.screenChange(d))
        },
    ) {
        group(tr(R.string.tl_theme_and_motion)) {
            val change = LookChoices.screenChange(s)
            ChoiceRow(
                tr(R.string.changing_screens),
                ScreenChange.entries,
                change,
                { it.label },
                info = tr(R.string.changing_screens_info),
                changed = change != LookChoices.screenChange(d),
            ) { LookChoices.setScreenChange(prefs, it) }
            ChoiceRow(
                tr(R.string.text_contrast),
                ContrastLevel.entries,
                s.contrast,
                { it.label },
                info = changesInfo(
                    tr(R.string.how_strong_grey_text_and_lines),
                    tr(R.string.secondary_text_artists_times_notes_dividers_all),
                ),
                changed = s.contrast != d.contrast,
            ) { prefs.setContrast(it) }
        }

        group(trBi("브랜딩 및 아이콘", "Branding & icon")) {
            com.prism.music.custom.CustomAppIconUi.CustomAppIconSection()
        }

        // Only while a Prism widget is on the home screen: each opens its own settings.
        if (widgets.isNotEmpty()) group(tr(R.string.home_screen_widgets), info = tr(R.string.each_widget_can_have_its_own)) {
            val context = LocalContext.current
            widgets.forEach { w ->
                LinkRow(
                    w.label,
                    value = if (w.own) tr(R.string.your_own_settings) else tr(R.string.as_designed),
                    changed = w.own,
                ) {
                    context.startActivity(
                        Intent(context, WidgetConfigActivity::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, w.id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
    }
}

/** A Prism widget on the home screen: its name there, and whether it has settings of its own. */
private class PlacedWidget(val id: Int, val label: String, val own: Boolean)

/** The Prism widgets on the home screen now, looked at again whenever the page comes back. */
@Composable
private fun placedWidgets(): List<PlacedWidget> {
    val context = LocalContext.current
    val manager = remember { AppWidgetManager.getInstance(context) }
    var tick by remember { mutableStateOf(0) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.currentStateFlow.collect { if (it == androidx.lifecycle.Lifecycle.State.RESUMED) tick++ }
    }
    return remember(tick) {
        WidgetStyle.entries.flatMap { style ->
            runCatching {
                manager.getAppWidgetIds(android.content.ComponentName(context, style.provider)).toList()
            }.getOrDefault(emptyList()).map { id ->
                val label = runCatching { manager.getAppWidgetInfo(id).loadLabel(context.packageManager) }.getOrNull() ?: style.name
                PlacedWidget(id, label, own = !WidgetOptionsStore.get(context, id).isDefault)
            }
        }
    }
}

// ---------------------------------------------------------------------------- The page's parts for the map

/** The root's line for Theme & colors: compact inline label for the single Obsidian signature look. */
fun themeColorsValue(s: AppSettings, dark: Boolean): String = trBi("옵시디언", "Obsidian")

/** The look settings "Reset this page" puts back. */
val themeColorsLookKeys: List<String> = listOf("contrast_level")

/** Old group titles → this page's surviving groups so legacy deep links resolve cleanly. */
val themeColorsOldGroups: Map<String, String> by lazy {
    val motion = tr(R.string.tl_theme_and_motion)
    mapOf(
        tr(R.string.theme) to motion,
        tr(R.string.motion) to motion,
        tr(R.string.spectrum) to motion,
        tr(R.string.accent_color) to motion,
        tr(R.string.page_background) to motion,
        tr(R.string.text_contrast) to motion,
        tr(R.string.artist_album_pages) to motion,
        tr(R.string.backgrounds) to motion,
    )
}

/** The page's lines in Settings' search, each in the group it is drawn in. */
val themeColorsIndex: List<SettingEntry> by lazy {
    val motion = tr(R.string.tl_theme_and_motion)
    val branding = trBi("브랜딩 및 아이콘", "Branding & icon")
    listOf(
        SettingEntry(
            page,
            motion,
            tr(R.string.changing_screens),
            listOf(
                R.string.motion,
                R.string.fades_between_screens_keywords,
                R.string.slide_between_screens_keywords,
                R.string.fades_between_screens,
                R.string.slide_between_screens,
            ).joinToString(" ") { tr(it) },
        ),
        SettingEntry(
            page,
            motion,
            tr(R.string.text_contrast),
            tr(R.string.high_contrast_accessibility_readability_legible),
        ),
        SettingEntry(
            page,
            branding,
            trBi("앱 이름", "App name"),
            "앱 이름 변경 Prism YT Music 브랜드 문구 app name brand",
        ),
        SettingEntry(
            page,
            branding,
            trBi("앱 아이콘", "App icon"),
            "앱 아이콘 변경 런처 아이콘 홈 화면 Prism YT Music app icon launcher",
        ),
        SettingEntry(
            page,
            tr(R.string.home_screen_widgets),
            tr(R.string.home_screen_widgets),
            tr(R.string.widget_background_transparent_see_through_color),
        ),
    )
}
