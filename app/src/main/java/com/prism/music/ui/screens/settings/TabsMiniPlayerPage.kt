package com.prism.music.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import com.prism.music.ui.components.NoctAlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.NavTab
import com.prism.music.data.prefs.TabBarPosition
import com.prism.music.data.prefs.cleanTabName
import com.prism.music.tr
import com.prism.music.trp
import com.prism.music.ui.components.DragGrip
import com.prism.music.ui.components.PrismTextButton
import com.prism.music.ui.components.PrismTextField
import com.prism.music.ui.components.ReorderList
import com.prism.music.ui.screens.PrismCheck
import com.prism.music.ui.screens.SettingEntry
import com.prism.music.ui.screens.ShowOption
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalWindowLayout

private val page = SettingsPageId.TABS_MINI_PLAYER

// ---------------------------------------------------------------------------- Status bar, one choice

/**
 * The status bar: "Hide the status bar" and "Hide it only on the player" as one choice. Underneath it is
 * still the two stored switches (`hide_status_bar`, `hide_status_bar_player`).
 */
enum class StatusBarChoice(val label: String) {
    SHOWN(tr(R.string.shown)),
    HIDDEN_ON_THE_PLAYER(tr(R.string.status_bar_hidden_on_the_player)),
    HIDDEN_EVERYWHERE(tr(R.string.status_bar_hidden_everywhere)),
}

/** The two stored switches as the one choice. Hidden everywhere wins: the player's own switch is moot under it. */
fun statusBarToMerged(hide: Boolean, hidePlayer: Boolean): StatusBarChoice = when {
    hide -> StatusBarChoice.HIDDEN_EVERYWHERE
    hidePlayer -> StatusBarChoice.HIDDEN_ON_THE_PLAYER
    else -> StatusBarChoice.SHOWN
}

/**
 * What [choice] stores, as (`hide_status_bar`, `hide_status_bar_player`). Hidden everywhere leaves the player's own
 * switch as it is ([hidePlayerNow]).
 */
fun statusBarToStored(choice: StatusBarChoice, hidePlayerNow: Boolean): Pair<Boolean, Boolean> = when (choice) {
    StatusBarChoice.SHOWN -> false to false
    StatusBarChoice.HIDDEN_ON_THE_PLAYER -> false to true
    StatusBarChoice.HIDDEN_EVERYWHERE -> true to hidePlayerNow
}

// ---------------------------------------------------------------------------- Mini player buttons, show chips

/** The mini player's buttons: three switches as chips that tick on and off. Each keeps its own stored value. */
enum class MiniButton(val label: String) {
    PREVIOUS(tr(R.string.widget_previous)), PLAY_PAUSE(tr(R.string.play_pause)), NEXT(tr(R.string.widget_next)),
}

/** The three stored switches (`mini_prev_button`, `mini_play_button`, `mini_skip_buttons`) as the buttons that show. */
fun miniButtonsToMerged(previous: Boolean, playPause: Boolean, next: Boolean): Set<MiniButton> = buildSet {
    if (previous) add(MiniButton.PREVIOUS)
    if (playPause) add(MiniButton.PLAY_PAUSE)
    if (next) add(MiniButton.NEXT)
}

/** The buttons that show, back as (`mini_prev_button`, `mini_play_button`, `mini_skip_buttons`). */
fun miniButtonsToStored(shown: Set<MiniButton>): Triple<Boolean, Boolean, Boolean> =
    Triple(MiniButton.PREVIOUS in shown, MiniButton.PLAY_PAUSE in shown, MiniButton.NEXT in shown)

private fun miniButtonsText(shown: Set<MiniButton>) = MiniButton.entries.filter { it in shown }.joinToString(" · ") { it.label }

// ---------------------------------------------------------------------------- The page

/** The tabs' reorder list tag. */
internal const val SETTINGS_LIST_TAG = "settings:list"

private fun onOff(on: Boolean) = if (on) tr(R.string.on_2) else tr(R.string.off)

/**
 * Settings → Tabs & mini player: streamlined for NOCT's unified Smoked Glass navigation bar
 * and morphing CoverFlight mini player.
 */
@Composable
fun TabsMiniPlayerPage(bottomPadding: Dp, find: String? = null, showBack: Boolean = true, onSearch: (() -> Unit)? = null) {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val d = remember { AppSettings() }
    val tabs = s.navTabs
    fun name(t: NavTab) = s.tabNames[t] ?: t.label
    val start = if (s.startTab in tabs) s.startTab else tabs.first()
    val status = statusBarToMerged(s.hideStatusBar, s.hideStatusBarPlayer)
    val statusDefault = statusBarToMerged(d.hideStatusBar, d.hideStatusBarPlayer)
    val buttons = miniButtonsToMerged(s.miniPrevButton, s.view.miniPlayButton, s.miniSkipButtons)
    val buttonsDefault = miniButtonsToMerged(d.miniPrevButton, d.view.miniPlayButton, d.miniSkipButtons)

    val rows = listOf(
        Triple(tr(R.string.tabs_on_a_tablet), s.behavior.tabBarPosition.label, d.behavior.tabBarPosition.label),
        Triple(tr(R.string.shrink_while_scrolling), onOff(s.navHideOnScroll), onOff(d.navHideOnScroll)),
        Triple(tr(R.string.tabs), tabs.joinToString(" · ") { name(it) }, d.navTabs.joinToString(" · ") { it.label }),
        Triple(tr(R.string.open_prism_on), start.label, d.startTab.label),
        Triple(tr(R.string.mini_player_buttons), miniButtonsText(buttons), miniButtonsText(buttonsDefault)),
        Triple(tr(R.string.status_bar), status.label, statusDefault.label),
    )
    val reset = PageReset(rows.filter { it.second != it.third }.map { resetLine(it.first, it.second, it.third) }) {
        prefs.resetLookKeys(tabsMiniPlayerLookKeys)
        if (s.behavior.tabBarPosition != d.behavior.tabBarPosition) prefs.setTabBarPosition(d.behavior.tabBarPosition)
    }

    SettingsPageScaffold(page.title, bottomPadding, showBack = showBack, onSearch = onSearch, reset = reset, find = find) {
        group(tr(R.string.navigation_bar)) { TabsMiniPlayerBarRows() }
        group(tr(R.string.tabs), info = tr(R.string.tick_up_to_tabs_and_hold, NavTab.MAX)) {
            TabsList()
            ChoiceRow(
                tr(R.string.open_prism_on), tabs, start, { name(it) }, info = tr(R.string.from_prism_s_next_start), changed = start != d.startTab,
            ) { prefs.setStartTab(it) }
        }
        group(tr(R.string.mini_player)) { TabsMiniPlayerMiniRows() }
        group(tr(R.string.pages)) { TabsMiniPlayerPagesRows() }
    }
}

/** The Navigation bar group's rows. */
@Composable
internal fun TabsMiniPlayerBarRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val d = remember { AppSettings() }
    val tablet = LocalWindowLayout.current.rail
    if (tablet) ChoiceRow(
        tr(R.string.tabs_on_a_tablet), TabBarPosition.entries, s.behavior.tabBarPosition, { it.label }, info = tr(R.string.tabs_on_a_tablet_info),
        changed = s.behavior.tabBarPosition != d.behavior.tabBarPosition,
    ) { prefs.setTabBarPosition(it) }
    SwitchRow(tr(R.string.shrink_while_scrolling), s.navHideOnScroll, changed = s.navHideOnScroll != d.navHideOnScroll) { prefs.setNavHideOnScroll(it) }
}

/** The Mini player group's rows. */
@Composable
internal fun TabsMiniPlayerMiniRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val d = remember { AppSettings() }
    val buttons = miniButtonsToMerged(s.miniPrevButton, s.view.miniPlayButton, s.miniSkipButtons)
    val buttonsDefault = miniButtonsToMerged(d.miniPrevButton, d.view.miniPlayButton, d.miniSkipButtons)
    ShowChipsRow(
        tr(R.string.mini_player_buttons),
        listOf(
            ShowOption(MiniButton.PREVIOUS.label, MiniButton.PREVIOUS in buttons) { prefs.setMiniPrevButton(it) },
            ShowOption(MiniButton.PLAY_PAUSE.label, MiniButton.PLAY_PAUSE in buttons) { prefs.setMiniPlayButton(it) },
            ShowOption(MiniButton.NEXT.label, MiniButton.NEXT in buttons) { prefs.setMiniSkipButtons(it) },
        ),
        info = listOf(R.string.swiping_right_goes_back_too, R.string.swiping_left_skips_too, R.string.the_player_and_your_phone_s_controls_still_have_it).joinToString(" · ") { tr(it) },
        changed = buttons != buttonsDefault,
    )
}

/** The Pages group's rows. */
@Composable
internal fun TabsMiniPlayerPagesRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val d = remember { AppSettings() }
    val status = statusBarToMerged(s.hideStatusBar, s.hideStatusBarPlayer)
    val statusDefault = statusBarToMerged(d.hideStatusBar, d.hideStatusBarPlayer)
    ChoiceRow(
        tr(R.string.status_bar), StatusBarChoice.entries, status, { it.label },
        info = tr(R.string.the_clock_battery_and_notification_icons) + " " + tr(R.string.only_while_the_player_its_lyrics),
        changed = status != statusDefault,
    ) { picked ->
        if (picked != status) {
            val (hide, hidePlayer) = statusBarToStored(picked, s.hideStatusBarPlayer)
            if (hide != s.hideStatusBar) prefs.setHideStatusBar(hide)
            if (hidePlayer != s.hideStatusBarPlayer) prefs.setHideStatusBarPlayer(hidePlayer)
        }
    }
}

/**
 * Which tabs the bar holds and in what order, each with its own name.
 */
@Composable
private fun TabsList() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val tabs = s.navTabs
    var renaming by remember { mutableStateOf<NavTab?>(null) }
    renaming?.let { t -> RenameTabDialog(t, s.tabNames[t] ?: t.label, { renaming = null }) { prefs.setTabName(t, it); renaming = null } }
    // Settings opens from Home and Library, or is a tab itself: one of them always stays.
    fun allowed(next: List<NavTab>) = next.size in 2..NavTab.MAX && next.any { it == NavTab.HOME || it == NavTab.LIBRARY || it == NavTab.SETTINGS }
    @Composable
    fun TabRow(t: NavTab, modifier: Modifier, grip: Modifier?) {
        val on = t in tabs
        val name = s.tabNames[t]
        Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PrismCheck(on, enabled = if (on) allowed(tabs - t) else allowed(tabs + t), label = t.label) { v ->
                val next = if (v) tabs + t else tabs - t
                if (allowed(next)) {
                    prefs.setNavTabs(next)
                    if (!v && s.startTab == t) prefs.setStartTab(next.first())
                }
            }
            Column(Modifier.weight(1f).clip(RoundedCornerShape(4.dp)).clickable(onClickLabel = tr(R.string.rename_2, t.label)) { renaming = t }.padding(vertical = 6.dp)) {
                Text(name ?: t.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                if (name != null) Text(t.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (grip != null) DragGrip(grip.padding(horizontal = 4.dp), tr(R.string.drag, t.label))
        }
    }
    Column(Modifier.fillMaxWidth().testTag(SETTINGS_LIST_TAG).padding(vertical = 4.dp)) {
        ReorderList(tabs, { it }, { prefs.setNavTabs(it) }) { t, _, _, mod -> TabRow(t, mod, Modifier.dragHandle()) }
        NavTab.entries.filter { it !in tabs && it != NavTab.REPLAY }.forEach { t -> TabRow(t, Modifier, null) }
    }
}

/** A tab's own name; blank gives it back its own. */
@Composable
private fun RenameTabDialog(tab: NavTab, current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    NoctAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.rename_2, tab.label)) },
        text = {
            PrismTextField(text, { text = cleanTabName(it) }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(tab.label) })
        },
        confirmButton = { PrismTextButton(onClick = { onSave(text) }) { Text(tr(R.string.save)) } },
        dismissButton = {
            Row {
                if (current != tab.label) PrismTextButton(onClick = { onSave("") }) { Text(tr(R.string.use_2, tab.label)) }
                PrismTextButton(onClick = onDismiss) { Text(tr(R.string.cancel)) }
            }
        },
    )
}

/** The root's line for Tabs & mini player: tab count and start tab. */
fun tabsMiniPlayerValue(s: AppSettings, dark: Boolean): String {
    val start = if (s.startTab in s.navTabs) s.startTab else s.navTabs.first()
    return listOf(trp(R.plurals.n_tabs, s.navTabs.size), s.tabNames[start] ?: start.label).joinToString(" · ")
}

/** The look settings "Reset this page" puts back. */
val tabsMiniPlayerLookKeys: List<String> = listOf(
    "nav_hide_on_scroll", "nav_tabs", "start_tab", "mini_skip_buttons",
    "mini_prev_button", "mini_play_button", "hide_status_bar", "hide_status_bar_player",
    "tab_names",
)

/** Old group titles → this page's group keys. */
val tabsMiniPlayerOldGroups: Map<String, String> by lazy { mapOf(tr(R.string.screen) to tr(R.string.pages)) }

/** The page's lines in Settings' search. */
val tabsMiniPlayerIndex: List<SettingEntry> by lazy {
    val bar = tr(R.string.navigation_bar)
    val tabs = tr(R.string.tabs)
    val mini = tr(R.string.mini_player)
    val pages = tr(R.string.pages)
    val buttons = tr(R.string.mini_player_buttons)
    val statusWords = tr(R.string.status_bar_clock_notifications_full_screen)
    fun shownAs(row: String, part: String) = tr(R.string.search_shown_as, row, part)
    listOf(
        SettingEntry(page, bar, tr(R.string.tabs_on_a_tablet), tr(R.string.down_the_side) + " " + tr(R.string.at_the_bottom)),
        SettingEntry(page, bar, tr(R.string.shrink_while_scrolling), tr(R.string.tab_bar_hide)),
        SettingEntry(page, tabs, tabs, tr(R.string.tab_bar_order_home_search_library)),
        SettingEntry(page, tabs, tr(R.string.open_prism_on), tr(R.string.start_tab_first_screen)),
        SettingEntry(page, mini, buttons, tr(R.string.back_skip) + " " + tr(R.string.play_pause) + " " + tr(R.string.skip_forward)),
        SettingEntry(page, mini, tr(R.string.previous_button), tr(R.string.back_skip), shown = shownAs(buttons, MiniButton.PREVIOUS.label)),
        SettingEntry(page, mini, tr(R.string.play_pause_button), tr(R.string.play_pause), shown = shownAs(buttons, MiniButton.PLAY_PAUSE.label)),
        SettingEntry(page, mini, tr(R.string.next_button), tr(R.string.skip_forward), shown = shownAs(buttons, MiniButton.NEXT.label)),
        SettingEntry(page, pages, tr(R.string.status_bar), statusWords + " " + tr(R.string.hide_the_status_bar)),
        SettingEntry(page, pages, tr(R.string.hide_the_status_bar), statusWords + " " + tr(R.string.status_bar),
            shown = shownAs(tr(R.string.status_bar), StatusBarChoice.HIDDEN_EVERYWHERE.label)),
        SettingEntry(page, pages, tr(R.string.hide_status_bar_on_the_player), statusWords + " " + tr(R.string.status_bar),
            shown = shownAs(tr(R.string.status_bar), StatusBarChoice.HIDDEN_ON_THE_PLAYER.label)),
    )
}
