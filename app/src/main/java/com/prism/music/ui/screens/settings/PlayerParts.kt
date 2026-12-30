package com.prism.music.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.R
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.CanvasKinds
import com.prism.music.data.prefs.LyricsAlign
import com.prism.music.data.prefs.PanelPlayer
import com.prism.music.data.prefs.PlayerTimes
import com.prism.music.data.prefs.SettingsRepository
import com.prism.music.data.prefs.asItComes
import com.prism.music.tr
import com.prism.music.ui.components.KeepUpwardScroll
import com.prism.music.ui.components.PrismSheet
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import kotlin.math.roundToInt

/*
 * Settings → Player: merged controls, reset descriptors, sheets, Obsidian preview, and inline samples.
 */

private fun <M, S> keep(merged: M, was: S, toMerged: (S) -> M, own: (M) -> S): S = if (toMerged(was) == merged) was else own(merged)

/** Cover flies into place + Cover flies back too. Stored: (flight, back). */
enum class CoverAnimation {
    OFF, OPENING, OPENING_AND_CLOSING;

    val label: String
        get() = when (this) {
            OFF -> tr(R.string.off)
            OPENING -> tr(R.string.settings_player_opening)
            OPENING_AND_CLOSING -> tr(R.string.settings_player_opening_and_closing)
        }

    fun toStored(was: Pair<Boolean, Boolean>): Pair<Boolean, Boolean> = keep(this, was, ::toMerged) {
        when (it) { OFF -> false to false; OPENING -> true to false; OPENING_AND_CLOSING -> true to true }
    }

    companion object {
        fun toMerged(stored: Pair<Boolean, Boolean>): CoverAnimation = when {
            !stored.first -> OFF
            stored.second -> OPENING_AND_CLOSING
            else -> OPENING
        }
    }
}

internal fun canvasPlaceWords(fills: Boolean): String = if (fills) tr(R.string.full_screen) else tr(R.string.settings_player_on_the_cover)
internal fun canvasBothWords(videoFirst: Boolean): String = if (videoFirst) tr(R.string.music_video_3) else tr(R.string.animated_cover)

internal fun canvasWords(s: AppSettings, powerSave: Boolean = false): String {
    if (!CanvasKinds.shown(s).videos) return tr(R.string.off)
    val place = canvasPlaceWords(s.behavior.canvas.fillsBackground)
    return if (com.prism.music.ui.player.heldBySaver(powerSave, s.behavior.canvas.movesInSaver)) "$place · ${tr(R.string.canvas_still_in_saver)}" else place
}

internal fun animatedCoversHeldWords(s: AppSettings, powerSave: Boolean): String? =
    if (CanvasKinds.shown(s).covers && com.prism.music.ui.player.heldBySaver(powerSave, s.behavior.canvas.movesInSaver)) tr(R.string.canvas_still_in_saver) else null

enum class VideoControls(val controlsHide: Boolean, val buttonsHide: Boolean) {
    ALWAYS(false, false), HIDE_CONTROLS(true, false), HIDE_CONTROLS_AND_BUTTONS(true, true), BUTTONS_WAIT(false, true);

    val label: String
        get() = when (this) {
            ALWAYS -> tr(R.string.video_controls_always_shown)
            HIDE_CONTROLS -> tr(R.string.settings_player_hide_controls)
            HIDE_CONTROLS_AND_BUTTONS -> tr(R.string.settings_player_hide_controls_and_buttons)
            BUTTONS_WAIT -> tr(R.string.settings_player_buttons_wait_only)
        }

    fun toStored(): Pair<Boolean, Boolean> = controlsHide to buttonsHide

    companion object {
        fun toMerged(stored: Pair<Boolean, Boolean>): VideoControls = entries.first { it.controlsHide == stored.first && it.buttonsHide == stored.second }
        fun choices(now: VideoControls): List<VideoControls> = listOf(ALWAYS, HIDE_CONTROLS, HIDE_CONTROLS_AND_BUTTONS) + listOfNotNull(BUTTONS_WAIT.takeIf { now == it })
    }
}

enum class QueueChip {
    HEADINGS, DJ, LENGTHS, MOVE_PLAYED, TIDIER;

    val label: String
        get() = when (this) {
            HEADINGS -> tr(R.string.settings_player_queue_headings)
            DJ -> tr(R.string.settings_player_queue_dj)
            LENGTHS -> tr(R.string.settings_player_queue_lengths)
            MOVE_PLAYED -> tr(R.string.settings_player_queue_move_played)
            TIDIER -> tr(R.string.settings_player_queue_tidier)
        }

    companion object {
        fun toMerged(stored: List<Boolean>): Set<QueueChip> = entries.filterIndexed { i, _ -> stored[i] }.toSet()
        fun toStored(merged: Set<QueueChip>): List<Boolean> = entries.map { it in merged }
    }
}

enum class PanelChip {
    SCROLL_SHOWS_CONTROLS, REOPEN_LAST_PAGE, STEADIER_LYRICS;

    val label: String
        get() = when (this) {
            SCROLL_SHOWS_CONTROLS -> tr(R.string.settings_player_scroll_for_controls)
            REOPEN_LAST_PAGE -> tr(R.string.reopen_on_the_last_page)
            STEADIER_LYRICS -> tr(R.string.steadier_lyrics)
        }

    companion object {
        fun toMerged(stored: List<Boolean>): Set<PanelChip> = entries.filterIndexed { i, _ -> stored[i] }.toSet()
        fun toStored(merged: Set<PanelChip>): List<Boolean> = entries.map { it in merged }
    }
}

data class LineOnPlayer(val align: LyricsAlign, val lines: Int) {
    fun toStored(): Pair<LyricsAlign, Boolean> = align to (lines == 2)

    companion object {
        val all: List<LineOnPlayer> = LyricsAlign.entries.flatMap { a -> listOf(LineOnPlayer(a, 1), LineOnPlayer(a, 2)) }
        fun toMerged(stored: Pair<LyricsAlign, Boolean>): LineOnPlayer = LineOnPlayer(stored.first, if (stored.second) 2 else 1)
    }
}

// ---------------------------------------------------------------------------- The page's settings

internal object PlayerGroups {
    val progress get() = tr(R.string.settings_player_progress_and_times)
    val title get() = tr(R.string.title)
    val cover get() = tr(R.string.cover)
    val onIt get() = tr(R.string.settings_player_on_it)
    val modes get() = tr(R.string.settings_player_modes)
}

internal class PlayerSetting<T>(
    val keys: List<String>,
    val group: String,
    val row: String,
    val sheet: String?,
    val get: (AppSettings) -> T,
    val words: (T) -> String,
    val set: (SettingsRepository, T) -> Unit,
) {
    fun changed(s: AppSettings): Boolean = get(s) != get(s.asItComes())
    fun line(s: AppSettings): String = resetLine(if (sheet == null) row else tr(R.string.settings_player_chip_info, sheet, row), words(get(s)), words(get(s.asItComes())))
    fun reset(prefs: SettingsRepository, s: AppSettings) = set(prefs, get(s.asItComes()))
}

private fun onOff(v: Boolean) = if (v) tr(R.string.on_2) else tr(R.string.off)
internal fun percent(v: Float) = "${(v * 100).roundToInt()}%"

internal val playerSettings: List<PlayerSetting<*>> by lazy {
    val g = PlayerGroups
    val lock = tr(R.string.settings_player_lock_options)
    val canvasSheet = tr(R.string.canvas)
    val screenSheet = tr(R.string.screen)
    fun <T> ps(keys: List<String>, group: String, row: Int, get: (AppSettings) -> T, words: (T) -> String, sheet: String? = null, set: (SettingsRepository, T) -> Unit) =
        PlayerSetting(keys, group, tr(row), sheet, get, words, set)
    fun flag(keys: List<String>, group: String, row: Int, get: (AppSettings) -> Boolean, sheet: String? = null, set: (SettingsRepository, Boolean) -> Unit) =
        ps(keys, group, row, get, ::onOff, sheet, set)
    listOf(
        // Progress bar and times
        ps(listOf("player_times"), g.progress, R.string.times, { it.player.times }, { it.label }) { p, v -> p.setPlayerTimes(v) },
        ps(listOf("show_track_length"), g.progress, R.string.settings_player_right_hand_time, { it.showTrackLength }, { if (it) tr(R.string.song_length) else tr(R.string.time_left) }) { p, v -> p.setShowTrackLength(v) },
        flag(listOf("crossfade_shape"), g.progress, R.string.crossfade_on_the_progress_bar, { it.view.crossfadeShape }) { p, v -> p.setCrossfadeShape(v) },
        ps(
            listOf("video_controls_hide", "video_buttons_hide"), g.progress, R.string.settings_player_controls_over_videos,
            { it.view.videoControlsHide to it.view.videoButtonsHide }, { VideoControls.toMerged(it).label },
        ) { p, v -> p.setVideoControlsHide(v.first); p.setVideoButtonsHide(v.second) },
        // Title
        flag(listOf("player_title_scroll"), g.title, R.string.scrolling_titles, { it.player.titleScroll }) { p, v -> p.setPlayerTitleScroll(v) },
        ps(listOf("player_artist_links"), g.title, R.string.each_artist_its_own_link, { it.view.artistLinks }, ::artistLinksWords) { p, v -> p.setArtistLinks(v) },
        // Cover
        flag(listOf("art_shrink_on_pause"), g.cover, R.string.shrink_when_paused, { it.artShrinkOnPause }) { p, v -> p.setArtShrinkOnPause(v) },
        flag(listOf("canvas_enabled", "canvas_covers"), g.cover, R.string.animated_covers, { CanvasKinds.shown(it).covers }) { p, v -> p.setCanvasKinds(covers = v) },
        flag(listOf("canvas_use_videos"), g.cover, R.string.canvas, { CanvasKinds.shown(it).videos }, canvasSheet) { p, v -> p.setCanvasKinds(videos = v) },
        flag(listOf("canvas_spotify_first", "canvas_spotify_offered"), g.cover, R.string.spot_canvas_first, { it.behavior.canvas.spotifyFirst }, canvasSheet) { p, v -> p.setCanvasSpotifyFirst(v) },
        flag(listOf("canvas_videos_cellular"), g.cover, R.string.use_mobile_data, { it.behavior.canvas.videosOnCellular }, canvasSheet) { p, v -> p.setCanvasVideosOnCellular(v) },
        ps(listOf("canvas_video_first"), g.cover, R.string.canvas_both, { it.behavior.canvas.videoFirst }, ::canvasBothWords, canvasSheet) { p, v -> p.setCanvasVideoFirst(v) },
        flag(listOf("canvas_lighter"), g.cover, R.string.canvas_lighter, { it.behavior.canvas.lighter }, canvasSheet) { p, v -> p.setCanvasLighter(v) },
        ps(listOf("canvas_fills_background"), g.cover, R.string.canvas_where, { it.behavior.canvas.fillsBackground }, ::canvasPlaceWords, canvasSheet) { p, v -> p.setCanvasFillsBackground(v) },
        flag(listOf("canvas_keep_controls"), g.cover, R.string.canvas_keep_controls, { it.behavior.canvas.keepControls }, canvasSheet) { p, v -> p.setCanvasKeepControls(v) },
        flag(listOf("canvas_lyrics"), g.cover, R.string.canvas_lyrics, { it.behavior.canvas.lyrics }, canvasSheet) { p, v -> p.setCanvasLyrics(v) },
        flag(listOf("canvas_moves_in_saver"), g.cover, R.string.canvas_moves_in_saver, { it.behavior.canvas.movesInSaver }, canvasSheet) { p, v -> p.setCanvasMovesInSaver(v) },
        // On it
        flag(listOf("hide_volume_bar"), g.onIt, R.string.volume, { !it.hideVolumeBar }) { p, v -> p.setHideVolumeBar(!v) },
        ps(listOf("volume_control"), g.onIt, R.string.the_volume_slider_changes, { it.volumeControl }, { it.label }) { p, v -> p.setVolumeControl(v) },
        ps(
            listOf("player_menu_hidden", "player_menu_tiles"), g.onIt, R.string.settings_player_edit_menu,
            { it.view.parts.menuHidden to it.view.parts.menuTiles }, { v ->
                val tiles = v.second.joinToString(" · ") { com.prism.music.ui.player.menuLabel(it) }
                if (v.first.isEmpty()) tiles else tr(R.string.settings_player_chip_info, tiles, tr(R.string.hidden_s, v.first.joinToString(", ") { com.prism.music.ui.player.menuLabel(it) }))
            },
        ) { p, _ -> p.resetMenu() },
        ps(listOf("panel_player"), g.onIt, R.string.settings_player_while_panels_open, { it.view.panelPlayer }, { it.label }) { p, v -> p.setPanelPlayer(v) },
        ps(
            listOf("scroll_shows_controls", "player_remembers_page", "lyrics_steady"), g.onIt, R.string.lyrics_and_the_queue,
            { listOf(it.behavior.scrollShowsControls, it.behavior.playerRemembersPage, it.behavior.lyricsSteady) },
            { v -> PanelChip.toMerged(v).joinToString(" · ") { it.label }.ifEmpty { tr(R.string.none) } },
        ) { p, v -> p.setScrollShowsControls(v[0]); p.setPlayerRemembersPage(v[1]); p.setLyricsSteady(v[2]) },
        ps(
            listOf("queue_headings", "queue_dj_chip", "queue_lengths", "queue_played_moves", "queue_tidy"), g.onIt, R.string.settings_player_in_the_queue,
            { listOf(it.view.queueHeadings, it.view.queueDjChip, it.view.queueLengths, it.view.queuePlayedMoves, it.view.queueTidy) },
            { v -> QueueChip.toMerged(v).joinToString(" · ") { it.label }.ifEmpty { tr(R.string.none) } },
        ) { p, v -> p.setQueueHeadings(v[0]); p.setQueueDjChip(v[1]); p.setQueueLengths(v[2]); p.setQueuePlayedMoves(v[3]); p.setQueueTidy(v[4]) },
        // Modes
        ps(listOf("visualizer"), g.modes, R.string.visualizer, { it.visualizer }, { it.label }) { p, v -> p.setVisualizer(v) },
        ps(
            listOf("cover_flight", "cover_flight_back"), g.modes, R.string.settings_player_cover_animation,
            { it.view.coverFlight to it.view.coverFlightBack }, { CoverAnimation.toMerged(it).label },
        ) { p, v -> p.setCoverFlight(v.first); p.setCoverFlightBack(v.second) },
        flag(listOf("lock_screen_player"), g.modes, R.string.lock_screen_title, { it.behavior.lockScreen }) { p, v -> p.setLockScreen(v) },
        ps(listOf("lock_screen_layout"), g.modes, R.string.lock_screen_layout_label, { it.behavior.lockScreenLayout }, { it.label }, lock) { p, v -> p.setLockScreenLayout(v) },
        flag(listOf("lock_screen_player_look"), g.modes, R.string.settings_player_same_look, { it.view.lockScreenPlayerLook }, lock) { p, v -> p.setLockScreenPlayerLook(v) },
        ps(
            listOf("lock_screen_volume", "lock_screen_like", "lock_screen_output", "lock_screen_repeat", "lock_screen_up_next"), g.modes, R.string.lock_screen_show,
            { b -> b.behavior.let { listOf(it.lockScreenVolume, it.lockScreenLike, it.lockScreenOutput, it.lockScreenRepeat, it.lockScreenUpNext) } },
            { v -> lockShowLabels().filterIndexed { i, _ -> v[i] }.joinToString(" · ").ifEmpty { tr(R.string.none) } }, lock,
        ) { p, v -> p.setLockScreenVolume(v[0]); p.setLockScreenLike(v[1]); p.setLockScreenOutput(v[2]); p.setLockScreenRepeat(v[3]); p.setLockScreenUpNext(v[4]) },
        ps(listOf("lock_screen_paused"), g.modes, R.string.lock_screen_paused_label, { it.behavior.lockScreenPaused }, { it.label }, lock) { p, v -> p.setLockScreenPaused(v) },
        flag(listOf("lock_screen_hide_song"), g.modes, R.string.lock_screen_hide, { it.behavior.lockScreenHideSong }, lock) { p, v -> p.setLockScreenHideSong(v) },
        flag(listOf("desk_mode"), g.modes, R.string.desk_mode, { it.tv.deskMode }) { p, v -> p.setDeskMode(v) },
        flag(listOf("player_screen_on"), g.modes, R.string.player_screen_on, { it.behavior.playerScreenOn }, screenSheet) { p, v -> p.setPlayerScreenOn(v) },
        flag(listOf("sideways_video_full"), g.modes, R.string.sideways_video_full, { it.behavior.sidewaysVideoFull }, screenSheet) { p, v -> p.setSidewaysVideoFull(v) },
    )
}

internal fun playerSetting(key: String): PlayerSetting<*> = playerSettings.first { key in it.keys }

internal fun artistLinksWords(separate: Boolean) = if (separate) tr(R.string.each_name_opens_its_artist) else tr(R.string.one_tap_asks_which)

internal fun lockShowLabels() = listOf(tr(R.string.volume), tr(R.string.lock_screen_show_like), tr(R.string.lock_screen_show_output), tr(R.string.repeat), tr(R.string.up_next))

internal fun playerCustomChanges(context: android.content.Context): List<String> = buildList {
    val cs = com.prism.music.custom.CustomSettings
    val showBitrate = cs.isShowAudioBitrateEnabled(context)
    if (showBitrate != cs.DEFAULT_SHOW_AUDIO_BITRATE) {
        add(resetLine(com.prism.music.trBi("오디오 비트레이트 표시", "Show audio bitrate"), onOff(showBitrate), onOff(cs.DEFAULT_SHOW_AUDIO_BITRATE)))
    }
    val microVu = cs.isVisualizerMicroVuEnabled(context)
    if (microVu != cs.DEFAULT_VISUALIZER_MICRO_VU) {
        add(resetLine(com.prism.music.trBi("5-Bar 마이크로 VU 미터", "5-Bar Micro VU Meter"), onOff(microVu), onOff(cs.DEFAULT_VISUALIZER_MICRO_VU)))
    }
    val hapticLvl = cs.getBassHapticLevel(context)
    if (hapticLvl != cs.DEFAULT_BASS_HAPTIC_LEVEL) {
        add(resetLine(com.prism.music.trBi("서브우퍼 저음 햅틱 (전역)", "Subwoofer bass haptics (global)"), cs.BASS_HAPTIC_LABELS[hapticLvl], cs.BASS_HAPTIC_LABELS[cs.DEFAULT_BASS_HAPTIC_LEVEL]))
    }
    val syncMs = cs.getBassHapticSyncMs(context)
    if (syncMs != cs.DEFAULT_BASS_HAPTIC_SYNC_MS) {
        add(resetLine(com.prism.music.trBi("저음 햅틱 싱크 미세 조정", "Bass haptic sync offset"), "${if (syncMs > 0) "+" else ""}${syncMs}ms", "0ms"))
    }
    val btAuto = cs.isBassHapticBtAutoDelayEnabled(context)
    if (btAuto != cs.DEFAULT_BASS_HAPTIC_BT_AUTO) {
        add(resetLine(com.prism.music.trBi("블루투스 햅틱 자동 지연 보정", "Bluetooth auto haptic delay"), onOff(btAuto), onOff(cs.DEFAULT_BASS_HAPTIC_BT_AUTO)))
    }
    val btDelay = cs.getBassHapticBtDelayMs(context)
    if (btDelay != cs.DEFAULT_BASS_HAPTIC_BT_DELAY_MS) {
        add(resetLine(com.prism.music.trBi("블루투스 기본 지연 시간", "Bluetooth fallback haptic delay"), "${btDelay}ms", "${cs.DEFAULT_BASS_HAPTIC_BT_DELAY_MS}ms"))
    }
    val vocal = cs.isVocalReactiveLyricsEnabled(context)
    if (vocal != cs.DEFAULT_VOCAL_REACTIVE_LYRICS) {
        add(resetLine(com.prism.music.trBi("보컬 성량 연동 가사 타이포", "Vocal-reactive lyrics typography"), onOff(vocal), onOff(cs.DEFAULT_VOCAL_REACTIVE_LYRICS)))
    }
    val moodOn = cs.isMoodEffectEnabled(context)
    if (moodOn != cs.DEFAULT_MOOD_EFFECT_ENABLED) {
        add(resetLine(com.prism.music.trBi("자동 분위기 이펙트", "Auto mood effects"), onOff(moodOn), onOff(cs.DEFAULT_MOOD_EFFECT_ENABLED)))
    }
    val moodOverride = cs.getMoodEffectOverride(context)
    if (moodOverride != cs.DEFAULT_MOOD_EFFECT_OVERRIDE) {
        val label = com.prism.music.custom.PlayerAtmosphereEffect.fromStoredOrLegacy(moodOverride)?.label ?: moodOverride
        add(resetLine(com.prism.music.trBi("분위기 이펙트 고정", "Pinned mood effect"), label, com.prism.music.trBi("자동", "Auto")))
    }
}

internal fun resetPlayerPage(prefs: SettingsRepository, s: AppSettings, context: android.content.Context? = null) {
    val rest = playerSettings.filter { it.changed(s) && !playerLookKeys.containsAll(it.keys) }
    prefs.resetLookKeys(playerLookKeys)
    rest.forEach { it.reset(prefs, s) }
    context?.let { com.prism.music.custom.CustomSettings.resetPlayerCustomSettings(it) }
}

// ---------------------------------------------------------------------------- Sheets

@Composable
internal fun SheetRow(
    title: String,
    value: String,
    info: String? = null,
    changed: Boolean = false,
    icon: ImageVector? = null,
    sheetTitle: String? = title,
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable(title, "player-sheet") { mutableStateOf(false) }
    LinkRow(title, value = value, icon = icon, info = info, changed = changed) { open = true }
    if (open) {
        if (sheetTitle != null) RowsSheet(sheetTitle, { open = false }, info, content)
        else UntitledSheet({ open = false }, content)
    }
}

@Composable
private fun UntitledSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    PrismSheet(onDismiss, containerColor = scheme.surfaceContainerLow, contentColor = scheme.onSurface, dragHandle = null) { _ ->
        Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(scheme.onSurface.copy(alpha = 0.3f)))
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.85f).testTag(SettingsTags.SHEET)
                .nestedScroll(KeepUpwardScroll).verticalScroll(rememberScrollState()).padding(bottom = 22.dp),
            content = content,
        )
    }
}

// ---------------------------------------------------------------------------- The pinned preview

@Composable
internal fun PlayerPagePreview(strip: Boolean) {
    val s = LocalAppSettings.current
    val song by LocalContainer.current.player.currentSong.collectAsState()
    Row(
        Modifier.fillMaxSize().padding(horizontal = if (strip) 14.dp else 18.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (strip) 12.dp else 18.dp, Alignment.CenterHorizontally),
    ) {
        PlainPlayerPhone(if (strip) 28.dp else 86.dp)
        Column(Modifier.weight(1f, fill = false)) {
            Text(song?.title ?: tr(R.string.northern_lights), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                playerValue(s, true), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (strip) 1 else 3, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal object PlayerPreviewTags {
    const val LIVE = "settings:player:preview:live"
    const val PLAIN = "settings:player:preview:plain"
}

@Composable
private fun PlainPlayerPhone(width: Dp) {
    val shape = RoundedCornerShape(width * 0.12f)
    val edge = Color.White.copy(alpha = 0.12f)
    val hues = listOf(Color(0xFF282834), Color(0xFF14141A))
    androidx.compose.foundation.Canvas(
        Modifier.size(width, width * 2.05f).testTag(PlayerPreviewTags.PLAIN).clip(shape).background(Color(0xFF0A0A0C)).border(1.dp, edge, shape),
    ) {
        val w = size.width
        val h = size.height
        val side = w * 0.10f
        val cover = w - side * 2
        val r = CornerRadius(w * 0.06f)
        drawRoundRect(
            Brush.linearGradient(hues, Offset(side, h * 0.14f), Offset(side + cover, h * 0.14f + cover)),
            Offset(side, h * 0.14f),
            Size(cover, cover),
            r,
        )
        val line = h * 0.022f
        val lr = CornerRadius(line / 2)
        var y = h * 0.14f + cover + h * 0.05f
        drawRoundRect(Color.White.copy(alpha = 0.92f), Offset(side, y), Size(cover * 0.68f, line), lr)
        y += line * 2
        drawRoundRect(Color.White.copy(alpha = 0.50f), Offset(side, y), Size(cover * 0.44f, line * 0.8f), lr)
        y += line * 3
        drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(side, y), Size(cover, line * 0.35f), lr)
        drawRoundRect(Color.White.copy(alpha = 0.92f), Offset(side, y), Size(cover * 0.38f, line * 0.35f), lr)
        y += line * 4
        for (i in -1..1) drawCircle(Color.White.copy(alpha = if (i == 0) 0.95f else 0.72f), if (i == 0) w * 0.07f else w * 0.042f, Offset(w / 2 + i * w * 0.25f, y))
    }
}

// ---------------------------------------------------------------------------- Inline Obsidian Samples

@Composable
private fun ObsidianSampleBox(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF1A1A20), Color(0xFF0C0C10))))
            .border(0.75.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp)),
        content = content,
    )
}

@Composable
internal fun PlayerArtistLinksSample(separate: Boolean) {
    ObsidianSampleBox(Modifier.fillMaxWidth().height(72.dp)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(tr(R.string.northern_lights), color = Color.White, fontSize = 12.sp, maxLines = 1, fontWeight = FontWeight.Medium)
            val names = listOf(tr(R.string.sample_artist_one), tr(R.string.sample_artist_two), tr(R.string.sample_artist_three))
            Row(verticalAlignment = Alignment.CenterVertically) {
                names.forEachIndexed { i, n ->
                    val mark = if (separate) Modifier.drawBehind {
                        drawLine(Color.White.copy(alpha = if (i == 1) 0.9f else 0.35f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    } else Modifier
                    Text(n, mark, color = Color.White.copy(alpha = if (separate && i == 1) 0.95f else 0.6f), fontSize = 10.sp, maxLines = 1)
                    if (i < names.lastIndex) Text(", ", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp)
                }
            }
            Spacer(Modifier.height(4.dp))
            if (separate) Text(tr(R.string.opens_artist_page, names[1]), color = Color.White.copy(alpha = 0.8f), fontSize = 9.sp)
            else Row(
                Modifier.clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) { names.forEach { Text(it, color = Color.White.copy(alpha = 0.8f), fontSize = 8.sp) } }
        }
    }
}

@Composable
internal fun PlayerTimesSample(times: PlayerTimes) {
    ObsidianSampleBox(Modifier.fillMaxWidth().height(44.dp)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 9.dp)) {
            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))) {
                Box(Modifier.fillMaxWidth(0.35f).height(3.dp).background(Color.White.copy(alpha = 0.92f)))
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (times == PlayerTimes.BOTH || times == PlayerTimes.ELAPSED) "1:12" else "", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp)
                Text(if (times == PlayerTimes.BOTH || times == PlayerTimes.LEFT) "−2:31" else "", color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp)
            }
        }
    }
}

@Composable
internal fun PlayerPanelSample(mode: PanelPlayer) {
    val ink = MaterialTheme.colorScheme.onSurface
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 18.dp, vertical = 6.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(ink.copy(alpha = 0.06f), cornerRadius = CornerRadius(10.dp.toPx()))
        val controls = mode != PanelPlayer.HIDDEN
        val small = mode == PanelPlayer.SMALL
        val linesEnd = if (small) h * 0.76f else if (controls) h * 0.62f else h * 0.92f
        var y = h * 0.12f
        var i = 0
        while (y < linesEnd) {
            drawRoundRect(
                ink.copy(alpha = if (i == 1) 0.85f else 0.3f), Offset(w * 0.12f, y),
                Size(w * (if (i % 2 == 0) 0.62f else 0.74f), h * 0.07f), CornerRadius(h * 0.035f),
            )
            y += h * 0.14f; i++
        }
        if (small) {
            drawRect(ink.copy(alpha = 0.5f), Offset(w * 0.12f, h * 0.83f), Size(w * 0.76f, h * 0.02f))
            listOf(0.4f, 0.5f, 0.6f).forEachIndexed { k, x ->
                drawCircle(ink.copy(alpha = 0.85f), if (k == 1) h * 0.05f else h * 0.03f, Offset(w * x, h * 0.92f))
            }
        } else if (controls) {
            val a = if (mode == PanelPlayer.AUTO_HIDE) 0.3f else 0.85f
            drawRect(ink.copy(alpha = a * 0.6f), Offset(w * 0.12f, h * 0.72f), Size(w * 0.76f, h * 0.025f))
            listOf(0.32f, 0.5f, 0.68f).forEachIndexed { k, x ->
                drawCircle(ink.copy(alpha = a), if (k == 1) h * 0.08f else h * 0.05f, Offset(w * x, h * 0.86f))
            }
        }
    }
}
