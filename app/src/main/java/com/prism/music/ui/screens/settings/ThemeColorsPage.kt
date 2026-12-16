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
import com.prism.music.data.prefs.Corners
import com.prism.music.data.prefs.CoverShape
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
import kotlin.math.abs
import kotlin.math.roundToInt

private val page = SettingsPageId.THEME_COLORS

private fun changesInfo(what: String, changes: String): String =
    tr(R.string.changes, what, changes)

/** The corners' value in words: a step's name when it is (nearly) on one, else a percentage. */
private fun cornerText(v: Float): String =
    Corners.entries.minByOrNull { abs(it.scale - v) }!!.let {
        if (abs(it.scale - v) < 0.08f) it.label else "${(v * 100).roundToInt()}%"
    }

private fun onOff(on: Boolean) = if (on) tr(R.string.on_2) else tr(R.string.off)

/**
 * "Reset this page": one line per row that differs from how NOCT comes.
 */
fun themeColorsChanges(s: AppSettings, dark: Boolean, likeStar: Boolean = false): List<String> {
    val d = s.asItComes()
    val out = ArrayList<String>()
    fun line(changed: Boolean, title: String, now: String, default: String) {
        if (changed) out += resetLine(title, now, default)
    }
    val corner = s.shapes.cornerScale ?: s.corners.scale
    line(
        LookChoices.screenChange(s) != LookChoices.screenChange(d),
        tr(R.string.changing_screens),
        LookChoices.screenChange(s).label,
        LookChoices.screenChange(d).label,
    )
    line(s.contrast != d.contrast, tr(R.string.text_contrast), s.contrast.label, d.contrast.label)
    line(s.textScale != d.textScale, tr(R.string.app_text_size), percent(s.textScale), percent(d.textScale))
    line(likeStar, tr(R.string.likes_as_stars), onOff(likeStar), onOff(false))
    line(
        cornerText(corner) != cornerText(d.corners.scale),
        tr(R.string.card_and_cover_corners),
        cornerText(corner),
        cornerText(d.corners.scale),
    )
    line(s.shapes.songs != d.shapes.songs, tr(R.string.songs_covers), s.shapes.songs.label, d.shapes.songs.label)
    line(s.shapes.albums != d.shapes.albums, tr(R.string.albums_covers), s.shapes.albums.label, d.shapes.albums.label)
    line(s.shapes.artists != d.shapes.artists, tr(R.string.artists_pictures), s.shapes.artists.label, d.shapes.artists.label)
    line(
        s.squareVideoCovers != d.squareVideoCovers,
        tr(R.string.square_video_covers),
        onOff(s.squareVideoCovers),
        onOff(d.squareVideoCovers),
    )
    return out
}

/**
 * Settings → Display & icons: unified Cinematic Obsidian display settings, text scaling,
 * branding/icons, and card/cover shapes.
 */
@Composable
fun ThemeColorsPage(bottomPadding: Dp, find: String? = null, showBack: Boolean = true, onSearch: (() -> Unit)? = null) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val s = LocalAppSettings.current
    val prefs = c.settings
    val dark = LocalIsDark.current
    val d = s.asItComes()
    val icons = remember { IconChoices(context.applicationContext) }
    val widgets = placedWidgets()

    SettingsPageScaffold(
        page.title,
        bottomPadding,
        showBack = showBack,
        onSearch = onSearch,
        find = find,
        reset = PageReset(themeColorsChanges(s, dark, icons.likeStar)) {
            prefs.resetLookKeys(themeColorsLookKeys)
            LookChoices.setScreenChange(prefs, LookChoices.screenChange(d))
            prefs.setSquareVideoCovers(d.squareVideoCovers)
            icons.reset()
            c.looks.iconsChanged()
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
            SliderRow(
                tr(R.string.app_text_size),
                s.textScale,
                0.85f..1.25f,
                ::percent,
                steps = 7,
                info = tr(R.string.on_top_of_your_phone_s),
                changed = s.textScale != d.textScale,
            ) { prefs.setTextScale(it) }
        }

        group(trBi("브랜딩 및 아이콘", "Branding & icons")) {
            com.prism.music.custom.CustomAppIconUi.CustomAppIconSection()
            SwitchRow(
                tr(R.string.likes_as_stars),
                icons.likeStar,
                info = tr(R.string.a_star_instead_of_a_heart),
                changed = icons.likeStar,
            ) {
                icons.saveLikeStar(it)
                c.looks.iconsChanged()
            }
            com.prism.music.custom.CustomNotificationIconUi.NotificationIconStyleSection()
        }

        group(tr(R.string.text_icons_shapes)) { TextIconsShapesRows() }

        // Only while a widget is on the home screen: each opens its own settings.
        if (widgets.isNotEmpty()) group(tr(R.string.home_screen_widgets), info = tr(R.string.each_widget_can_have_its_own)) {
            val ctx = LocalContext.current
            widgets.forEach { w ->
                LinkRow(
                    w.label,
                    value = if (w.own) tr(R.string.your_own_settings) else tr(R.string.as_designed),
                    changed = w.own,
                ) {
                    ctx.startActivity(
                        Intent(ctx, WidgetConfigActivity::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, w.id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
    }
}

/** The Shapes group's rows: on Display & icons, and in "Customize this" for a Home section. */
@Composable
internal fun TextIconsShapesRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val d = remember { AppSettings() }
    val corner = s.shapes.cornerScale ?: s.corners.scale
    SliderRow(
        tr(R.string.card_and_cover_corners),
        corner,
        0f..2f,
        ::cornerText,
        info = tr(R.string.card_and_cover_corners_info),
        changed = cornerText(corner) != cornerText(d.corners.scale),
    ) { v ->
        Corners.entries.firstOrNull { abs(it.scale - v) < 0.06f }?.let { prefs.setCorners(it) } ?: prefs.setCornerScale(v)
    }
    CoverShapeRow(tr(R.string.songs_covers), "songs", s.shapes.songs, d.shapes.songs)
    CoverShapeRow(tr(R.string.albums_covers), "albums", s.shapes.albums, d.shapes.albums)
    CoverShapeRow(tr(R.string.artists_pictures), "artists", s.shapes.artists, d.shapes.artists)
    SwitchRow(
        tr(R.string.square_video_covers),
        s.squareVideoCovers,
        info = tr(R.string.youtube_s_video_pictures_are_wide),
        changed = s.squareVideoCovers != d.squareVideoCovers,
    ) { prefs.setSquareVideoCovers(it) }
}

/** One kind of cover's shape: a Pick row whose sheet draws each shape as that kind of cover. */
@Composable
private fun CoverShapeRow(title: String, which: String, now: CoverShape, default: CoverShape) {
    val prefs = LocalContainer.current.settings
    PickCardsRow(
        title,
        CoverShape.entries,
        now,
        { it.label },
        info = tr(R.string.each_kind_of_picture_can_have),
        changed = now != default,
        columns = 3,
        onPick = { prefs.setCoverShape(which, it) },
    ) { CoverShapeExample(it, round = which == "artists") }
}

/** A widget on the home screen: its name there, and whether it has settings of its own. */
private class PlacedWidget(val id: Int, val label: String, val own: Boolean)

/** The widgets on the home screen now, looked at again whenever the page comes back. */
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

/** The root's line for Display & icons: compact inline label for the single Obsidian signature look. */
fun themeColorsValue(s: AppSettings, dark: Boolean): String =
    if (s.textScale != 1f) "${trBi("NOCT 옵시디언", "NOCT Obsidian")} · ${percent(s.textScale)}"
    else trBi("NOCT 옵시디언", "NOCT Obsidian")

/** The look settings "Reset this page" puts back. */
val themeColorsLookKeys: List<String> = listOf(
    "contrast_level",
    "text_scale",
    "corners",
    "corner_scale",
    "cover_shape_songs",
    "cover_shape_albums",
    "cover_shape_artists",
)

/** Old group titles → this page's surviving groups so legacy deep links resolve cleanly. */
val themeColorsOldGroups: Map<String, String> by lazy {
    val motion = tr(R.string.tl_theme_and_motion)
    val branding = trBi("브랜딩 및 아이콘", "Branding & icons")
    val shapes = tr(R.string.text_icons_shapes)
    mapOf(
        tr(R.string.theme) to motion,
        tr(R.string.motion) to motion,
        tr(R.string.spectrum) to motion,
        tr(R.string.accent_color) to motion,
        tr(R.string.page_background) to motion,
        tr(R.string.text_contrast) to motion,
        tr(R.string.artist_album_pages) to motion,
        tr(R.string.backgrounds) to motion,
        tr(R.string.type) to motion,
        tr(R.string.weight_and_spacing) to motion,
        tr(R.string.titles) to motion,
        tr(R.string.text) to motion,
        tr(R.string.app_icon) to branding,
        tr(R.string.icons) to branding,
        tr(R.string.shape) to shapes,
        tr(R.string.covers_shapes) to shapes,
    )
}

/** The page's lines in Settings' search, each in the group it is drawn in. */
val themeColorsIndex: List<SettingEntry> by lazy {
    val motion = tr(R.string.tl_theme_and_motion)
    val branding = trBi("브랜딩 및 아이콘", "Branding & icons")
    val shapes = tr(R.string.text_icons_shapes)
    val covers = tr(R.string.cover_shape_circle_squircle_flower_cookie) + " " + tr(R.string.covers_shapes)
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
            motion,
            tr(R.string.app_text_size),
            tr(R.string.font_size_scale_bigger_smaller) + " " + tr(R.string.text_size),
        ),
        SettingEntry(
            page,
            branding,
            trBi("앱 이름", "App name"),
            "앱 이름 변경 NOCT 브랜드 문구 app name brand",
        ),
        SettingEntry(
            page,
            branding,
            trBi("앱 아이콘", "App icon"),
            "앱 아이콘 변경 런처 아이콘 홈 화면 NOCT Obsidian app icon launcher",
        ),
        SettingEntry(
            page,
            branding,
            tr(R.string.likes_as_stars),
            tr(R.string.heart_star_like_favourite_favorite_icon),
        ),
        SettingEntry(
            page,
            branding,
            trBi("알림 아이콘 스타일", "Notification icon style"),
            "상태바 알림 아이콘 상단바 노티피케이션 YouTube Music 기본 숨김 투명 notification icon status bar",
        ),
        SettingEntry(
            page,
            shapes,
            tr(R.string.card_and_cover_corners),
            tr(R.string.rounded_square_shape_radius_slider) + " " + tr(R.string.corners),
        ),
        SettingEntry(page, shapes, tr(R.string.songs_covers), covers),
        SettingEntry(page, shapes, tr(R.string.albums_covers), covers),
        SettingEntry(page, shapes, tr(R.string.artists_pictures), covers),
        SettingEntry(
            page,
            shapes,
            tr(R.string.square_video_covers),
            tr(R.string.video_thumbnail_crop_black_bars_letterbox),
        ),
        SettingEntry(
            page,
            tr(R.string.home_screen_widgets),
            tr(R.string.home_screen_widgets),
            tr(R.string.widget_background_transparent_see_through_color),
        ),
    )
}
