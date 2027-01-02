package com.prism.music.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.prism.music.R
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.CanvasKinds
import com.prism.music.data.prefs.LockLayout
import com.prism.music.data.prefs.LockPaused
import com.prism.music.data.prefs.PanelPlayer
import com.prism.music.data.prefs.PlayerPart
import com.prism.music.data.prefs.PlayerTimes
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.data.prefs.VolumeControl
import com.prism.music.data.prefs.shows
import com.prism.music.tr
import com.prism.music.trBi
import com.prism.music.ui.screens.Needs
import com.prism.music.ui.screens.SettingEntry
import com.prism.music.ui.screens.SettingNeeds
import com.prism.music.ui.screens.ShowOption
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons

private val page = SettingsPageId.PLAYER

/**
 * Settings → Player: streamlined around NOCT's unified Matte Obsidian player.
 * Conflicting layout/skin/scrubber/title/cover-shape overrides are removed; all functional controls
 * (video controls, times, scrolling titles, animated covers & Canvas, panels/queue, visualizer,
 * bass haptics, mood VFX, CoverFlight animation, lock screen, desk mode, screen) remain intact.
 */
@Composable
fun PlayerPage(bottomPadding: Dp, find: String? = null, showBack: Boolean = true, onSearch: (() -> Unit)? = null) {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val context = LocalContext.current
    // Subscribe to custom settings displayed on this page so PageReset reacts immediately to changes.
    com.prism.music.custom.CustomSettings.rememberShowAudioBitrateEnabled()
    com.prism.music.custom.CustomSettings.rememberBassHapticLevel()
    com.prism.music.custom.CustomSettings.rememberBassHapticSyncMs()
    com.prism.music.custom.CustomSettings.rememberBassHapticBtAutoDelayEnabled()
    com.prism.music.custom.CustomSettings.rememberBassHapticBtDelayMs()
    com.prism.music.custom.CustomSettings.rememberVocalReactiveLyricsEnabled()
    com.prism.music.custom.CustomSettings.rememberMoodEffectEnabled()
    com.prism.music.custom.CustomSettings.rememberMoodEffectOverride()
    val changed = playerSettings.filter { it.changed(s) }.map { it.line(s) } + playerCustomChanges(context)
    SettingsPageScaffold(
        page.title, bottomPadding, showBack = showBack, onSearch = onSearch,
        reset = PageReset(changed) { resetPlayerPage(prefs, s, context) },
        find = find?.let { playerOldGroups[it] ?: it },
        preview = { strip -> PlayerPagePreview(strip) },
    ) {
        group(PlayerGroups.progress) { PlayerProgressRows() }
        group(PlayerGroups.title) { PlayerTitleRows() }
        group(PlayerGroups.cover) { PlayerCoverRows() }
        group(PlayerGroups.onIt) { PlayerOnItRows() }
        group(PlayerGroups.modes) { PlayerModesRows() }
    }
}

/** Whether the setting stored as [key] differs from NOCT defaults (the row's changed dot). */
@Composable
private fun ch(key: String): Boolean = playerSetting(key).changed(LocalAppSettings.current)

private fun words(vararg parts: String?): String? = infoWords(*parts)

internal fun infoWords(vararg parts: String?): String? =
    parts.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.let { list ->
        buildString {
            list.forEachIndexed { i, p ->
                val part = if (i < list.lastIndex) sentenceEnd(p) else p
                if (isNotEmpty() && !endsWith("。")) append(' ')
                append(part)
            }
        }.ifBlank { null }
    }

private fun sentenceEnd(p: String): String {
    val last = p.last()
    if (!Character.isLetterOrDigit(last) && last != ')' && last != '"' && last != '”') return p
    val script = Character.UnicodeScript.of(last.code)
    return when (script) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> "$p。"
        Character.UnicodeScript.THAI -> p
        else -> "$p."
    }
}

private fun chipInfo(vararg chips: Pair<String, String>): String = chips.joinToString("\n") { tr(R.string.settings_player_chip_info, it.first, it.second) }

// ---------------------------------------------------------------------------- Progress bar and times

@Composable
internal fun PlayerProgressRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val context = LocalContext.current
    PickCardsRow(tr(R.string.times), PlayerTimes.entries, s.player.times, { it.label }, changed = ch("player_times"), onPick = { prefs.setPlayerTimes(it) }) { PlayerTimesSample(it) }
    ChoiceRow(
        tr(R.string.settings_player_right_hand_time), listOf(false, true), s.showTrackLength, { if (it) tr(R.string.song_length) else tr(R.string.time_left) },
        info = tr(R.string.settings_player_right_hand_time_info), changed = ch("show_track_length"),
    ) { prefs.setShowTrackLength(it) }
    val showAudioBitrate = com.prism.music.custom.CustomSettings.rememberShowAudioBitrateEnabled()
    SwitchRow(
        trBi("오디오 비트레이트 표시", "Show audio bitrate"),
        showAudioBitrate,
        info = trBi(
            "재생 바 아래 코덱 표기(예: OPUS 774) 옆에 스트림 비트레이트(예: · 256K)를 함께 표시합니다.",
            "Show stream bitrate (e.g. · 256K) beside the codec label under the progress bar (e.g. OPUS 774).",
        ),
        changed = showAudioBitrate != com.prism.music.custom.CustomSettings.DEFAULT_SHOW_AUDIO_BITRATE,
    ) { com.prism.music.custom.CustomSettings.setShowAudioBitrateEnabled(context, it) }
    if (s.mix.on) SwitchRow(
        tr(R.string.crossfade_on_the_progress_bar), s.view.crossfadeShape, info = tr(R.string.crossfade_shape_info), changed = ch("crossfade_shape"),
    ) { prefs.setCrossfadeShape(it) }
    val video = VideoControls.toMerged(s.view.videoControlsHide to s.view.videoButtonsHide)
    PickListRow(
        tr(R.string.settings_player_controls_over_videos), VideoControls.choices(video), video, { it.label },
        info = words(tr(R.string.while_a_music_video_plays_the), tr(R.string.buttons_on_videos_wait_for_a_tap_info)), changed = ch("video_controls_hide"),
    ) { v -> v.toStored().let { (controls, buttons) -> prefs.setVideoControlsHide(controls); prefs.setVideoButtonsHide(buttons) } }
}

// ---------------------------------------------------------------------------- Title

@Composable
internal fun PlayerTitleRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    SwitchRow(
        tr(R.string.scrolling_titles), s.player.titleScroll, info = tr(R.string.a_long_title_scrolls_across_off), changed = ch("player_title_scroll"),
    ) { prefs.setPlayerTitleScroll(it) }
    PickCardsRow(
        tr(R.string.each_artist_its_own_link), listOf(false, true), s.view.artistLinks, ::artistLinksWords, info = tr(R.string.each_artist_its_own_link_info),
        changed = ch("player_artist_links"), onPick = { prefs.setArtistLinks(it) },
    ) { PlayerArtistLinksSample(it) }
}

// ---------------------------------------------------------------------------- Cover

@Composable
internal fun PlayerCoverRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    SwitchRow(
        tr(R.string.shrink_when_paused), s.artShrinkOnPause,
        info = tr(R.string.the_cover_eases_back_while_paused), changed = ch("art_shrink_on_pause"),
    ) { prefs.setArtShrinkOnPause(it) }
    val kinds = CanvasKinds.shown(s)
    val powerSave = com.prism.music.ui.player.rememberPhoneStrain().value.powerSave
    SwitchRow(
        tr(R.string.animated_covers), kinds.covers, value = animatedCoversHeldWords(s, powerSave),
        info = tr(R.string.motion_artwork_and_video_covers_turn), changed = ch("canvas_covers"),
    ) { prefs.setCanvasKinds(covers = it, videos = kinds.videos) }
    SheetRow(
        tr(R.string.canvas), canvasWords(s, powerSave),
        changed = listOf("canvas_use_videos", "canvas_videos_cellular", "canvas_video_first", "canvas_lighter", "canvas_fills_background", "canvas_keep_controls", "canvas_lyrics", "canvas_spotify_first", "canvas_moves_in_saver").any { ch(it) },
    ) { CanvasOptions() }
}

/** The mini player's cover flying into the player (and back). */
@Composable
internal fun PlayerCoverAnimationRow() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val flight = s.view.coverFlight to s.view.coverFlightBack
    ChoiceRow(
        tr(R.string.settings_player_cover_animation), CoverAnimation.entries, CoverAnimation.toMerged(flight), { it.label },
        info = words(tr(R.string.opening_the_player_the_mini_player), tr(R.string.instead_of_the_whole_player_sliding), tr(R.string.cover_flies_back_too_info)),
        changed = ch("cover_flight"),
    ) { v -> v.toStored(flight).let { (open, back) -> prefs.setCoverFlight(open); prefs.setCoverFlightBack(back) } }
}

@Composable
private fun CanvasOptions() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val c = s.behavior.canvas
    val kinds = CanvasKinds.shown(s)
    SwitchRow(
        tr(R.string.canvas), kinds.videos, info = tr(R.string.canvas_use_videos_info), changed = ch("canvas_use_videos"),
    ) { prefs.setCanvasKinds(covers = kinds.covers, videos = it) }
    val spotifySession by com.prism.music.data.spotify.SpotifySessionNow.on.collectAsState()
    val spotifyShown = spotifySession
    if (spotifyShown) SwitchRow(
        tr(R.string.spot_canvas_first), c.spotifyFirst, info = tr(R.string.spot_canvas_first_info), changed = ch("canvas_spotify_first"),
    ) { prefs.setCanvasSpotifyFirst(it) }
    if (kinds.videos || (spotifyShown && c.spotifyFirst)) SwitchRow(
        tr(R.string.use_mobile_data), c.videosOnCellular, info = tr(R.string.canvas_from_videos_info), changed = ch("canvas_videos_cellular"),
    ) { prefs.setCanvasVideosOnCellular(it) }
    if (kinds.covers && kinds.videos) ChoiceRow(
        tr(R.string.canvas_both), listOf(false, true), c.videoFirst, ::canvasBothWords, info = tr(R.string.canvas_both_info), changed = ch("canvas_video_first"),
    ) { prefs.setCanvasVideoFirst(it) }
    if (kinds.videos) SwitchRow(
        tr(R.string.canvas_lighter), c.lighter, info = tr(R.string.canvas_lighter_info), changed = ch("canvas_lighter"),
    ) { prefs.setCanvasLighter(it) }
    if (kinds.videos) ChoiceRow(
        tr(R.string.canvas_where), listOf(false, true), s.behavior.canvas.fillsBackground, ::canvasPlaceWords,
        info = tr(R.string.the_moving_artwork_fills_the_whole), changed = ch("canvas_fills_background"),
    ) { prefs.setCanvasFillsBackground(it) }
    if (kinds.videos && s.behavior.canvas.fillsBackground) SwitchRow(
        tr(R.string.canvas_keep_controls), c.keepControls, info = tr(R.string.canvas_keep_controls_info), changed = ch("canvas_keep_controls"),
    ) { prefs.setCanvasKeepControls(it) }
    if (kinds.videos && s.behavior.canvas.fillsBackground) SwitchRow(
        tr(R.string.canvas_lyrics), c.lyrics, info = tr(R.string.canvas_lyrics_info), changed = ch("canvas_lyrics"),
    ) { prefs.setCanvasLyrics(it) }
    if (canvasAnyMoves(s, spotifyShown)) SwitchRow(
        tr(R.string.canvas_moves_in_saver), c.movesInSaver, info = tr(R.string.canvas_moves_in_saver_info), changed = ch("canvas_moves_in_saver"),
    ) { prefs.setCanvasMovesInSaver(it) }
}

internal fun canvasAnyMoves(s: AppSettings, spotifySession: Boolean): Boolean =
    CanvasKinds.shown(s).let { it.covers || it.videos } || (spotifySession && s.behavior.canvas.spotifyFirst)

// ---------------------------------------------------------------------------- On it

@Composable
internal fun PlayerOnItRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    var editMenu by remember { mutableStateOf(false) }
    LinkRow(
        tr(R.string.settings_player_edit_menu), value = tr(R.string.the_player_s_menu_its_tiles_and_actions), icon = PrismIcons.More, changed = ch("player_menu_hidden"),
    ) { editMenu = true }
    if (editMenu) com.prism.music.ui.player.MenuEditorSheet { editMenu = false }
    PickCardsRow(
        tr(R.string.settings_player_while_panels_open), PanelPlayer.entries, s.view.panelPlayer, { it.label }, info = tr(R.string.the_player_s_controls_while_the),
        changed = ch("panel_player"), onPick = { prefs.setPanelPlayer(it) },
    ) { PlayerPanelSample(it) }
    val autoHide = s.view.panelPlayer == PanelPlayer.AUTO_HIDE
    ShowChipsRow(
        tr(R.string.lyrics_and_the_queue),
        listOfNotNull(
            if (autoHide) ShowOption(PanelChip.SCROLL_SHOWS_CONTROLS.label, s.behavior.scrollShowsControls) { prefs.setScrollShowsControls(it) } else null,
            ShowOption(PanelChip.REOPEN_LAST_PAGE.label, s.behavior.playerRemembersPage) { prefs.setPlayerRemembersPage(it) },
            ShowOption(PanelChip.STEADIER_LYRICS.label, s.behavior.lyricsSteady) { prefs.setLyricsSteady(it) },
        ),
        info = chipInfo(
            PanelChip.SCROLL_SHOWS_CONTROLS.label to tr(R.string.off_scrolling_back_up_to_an),
            PanelChip.REOPEN_LAST_PAGE.label to tr(R.string.reopen_on_the_last_page_info),
            PanelChip.STEADIER_LYRICS.label to tr(R.string.steadier_lyrics_info),
        ),
        changed = ch("scroll_shows_controls"),
    )
    ShowChipsRow(
        tr(R.string.settings_player_in_the_queue),
        listOf(
            ShowOption(QueueChip.HEADINGS.label, s.view.queueHeadings) { prefs.setQueueHeadings(it) },
            ShowOption(QueueChip.DJ.label, s.view.queueDjChip) { prefs.setQueueDjChip(it) },
            ShowOption(QueueChip.LENGTHS.label, s.view.queueLengths) { prefs.setQueueLengths(it) },
            ShowOption(QueueChip.MOVE_PLAYED.label, s.view.queuePlayedMoves) { prefs.setQueuePlayedMoves(it) },
            ShowOption(QueueChip.TIDIER.label, s.view.queueTidy) { prefs.setQueueTidy(it) },
        ),
        info = chipInfo(
            QueueChip.HEADINGS.label to tr(R.string.off_the_queue_is_one_list),
            QueueChip.DJ.label to tr(R.string.dj_in_the_queue_info),
            QueueChip.MOVE_PLAYED.label to tr(R.string.move_songs_you_have_played_info),
            QueueChip.TIDIER.label to tr(R.string.tidier_queue_info),
        ),
        changed = ch("queue_headings"),
    )
    val volumeBarShown = s.shows(PlayerPart.VOLUME)
    val prismVolume = s.volumeControl == VolumeControl.PRISM
    SwitchRow(
        trBi("플레이어 볼륨 바 표시", "Show volume slider on player"),
        volumeBarShown,
        value = if (prismVolume) trBi("앱 자체 볼륨 사용 중 항상 표시", "Always shown for independent app volume") else null,
        info = trBi(
            "재생 화면 하단에 볼륨 조절 슬라이더를 표시합니다. 켜면 기기 미디어 볼륨 대신 NOCT 앱 자체 볼륨만 조절하도록 전환할 수 있습니다.",
            "Shows a volume slider on the player deck. Once enabled, you can switch it between device media volume and independent NOCT app volume.",
        ),
        changed = ch("hide_volume_bar"),
        enabled = !prismVolume,
    ) { prefs.setHideVolumeBar(!it) }
    if (volumeBarShown) ChoiceRow(
        tr(R.string.the_volume_slider_changes), VolumeControl.entries, s.volumeControl, { it.label },
        info = words(tr(R.string.like_the_phone_s_volume_buttons), tr(R.string.only_prism_gets_quieter_or_louder)), changed = ch("volume_control"),
    ) { prefs.setVolumeControl(it) }
}

// ---------------------------------------------------------------------------- Modes

@Composable
internal fun PlayerModesRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val context = LocalContext.current
    val b = s.behavior
    PlayerVisualizerRows()
    PlayerCoverAnimationRow()

    val gate = com.prism.music.ui.lockscreen.LockScreenGate
    val resumed = com.prism.music.ui.components.rememberResumeCount()
    val canStart = remember(resumed, b.lockScreen) { gate.canStartDirectly(context) }
    val refused = remember(resumed, b.lockScreen) { com.prism.music.ui.lockscreen.LockScreenRefusals.lately(context) }
    SwitchRow(
        tr(R.string.lock_screen_title), b.lockScreen,
        value = when {
            !b.lockScreen -> null
            !canStart -> tr(R.string.lock_screen_needs_permission)
            refused -> tr(R.string.lock_screen_refused)
            else -> null
        },
        info = words(tr(R.string.lock_screen_detail), tr(R.string.lock_screen_info)), changed = ch("lock_screen_player"),
    ) { on ->
        prefs.setLockScreen(on)
        if (on && !gate.canStartDirectly(context) && !gate.mayBeRestricted) gate.openPermissionPage(context)
    }
    if (b.lockScreen) SheetRow(
        tr(R.string.settings_player_lock_options),
        listOf(b.lockScreenLayout.label, b.lockScreenPaused.label).joinToString(" · "),
        changed = playerSettings.any { it.sheet == tr(R.string.settings_player_lock_options) && it.changed(s) },
    ) { LockScreenOptions(canStart) }

    SwitchRow(tr(R.string.desk_mode), s.tv.deskMode, info = words(tr(R.string.desk_mode_detail), tr(R.string.desk_mode_info)), changed = ch("desk_mode")) { prefs.setDeskMode(it) }
    SheetRow(
        tr(R.string.screen), screenWords(b.playerScreenOn, b.sidewaysVideoFull),
        changed = ch("player_screen_on") || ch("sideways_video_full"),
    ) {
        SwitchRow(
            tr(R.string.player_screen_on), b.playerScreenOn, info = tr(R.string.player_screen_on_info), changed = ch("player_screen_on"),
        ) { prefs.setPlayerScreenOn(it) }
        SwitchRow(
            tr(R.string.sideways_video_full), b.sidewaysVideoFull, info = tr(R.string.sideways_video_full_info), changed = ch("sideways_video_full"),
        ) { prefs.setSidewaysVideoFull(it) }
    }
}

internal fun screenWords(stayOn: Boolean, sidewaysFull: Boolean): String =
    listOfNotNull(
        if (stayOn) tr(R.string.screen_stays_on) else null,
        if (sidewaysFull) tr(R.string.screen_sideways_full) else tr(R.string.screen_sideways_in_player),
    ).joinToString(" · ")

@Composable
internal fun PlayerVisualizerRows() {
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val context = LocalContext.current
    val visualizerOn = s.visualizer != VisualizerStyle.OFF
    val ghostPeakHold = com.prism.music.custom.CustomSettings.rememberRtaGhostPeakHoldEnabled()
    val dspCompareOn = com.prism.music.custom.CustomSettings.rememberRtaDspCompareEnabled()
    val freqScaleOn = com.prism.music.custom.CustomSettings.rememberRtaFreqScaleEnabled()
    val dspAudioPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        com.prism.music.custom.CustomSettings.setRtaDspCompareEnabled(context, granted)
    }
    SwitchRow(
        trBi("마스터링 호라이즌 RTA", "Mastering Horizon RTA"),
        visualizerOn,
        info = trBi(
            "20Hz–20kHz 1/14옥타브 60fps 연속 곡선 스펙트럼을 플레이어 최하단 풀블리드에 표시합니다(기본 꺼짐으로 하드웨어 오디오 오프로드 보호).",
            "Renders a 20Hz–20kHz 1/14-octave 60fps continuous spline RTA along the bottom edge of the player (off by default to preserve hardware audio offload).",
        ),
        changed = ch("visualizer"),
    ) { on ->
        prefs.setVisualizer(if (on) VisualizerStyle.AUTO else VisualizerStyle.OFF)
    }
    if (visualizerOn) {
        SwitchRow(
            trBi("고스트 피크 홀드", "Ghost Peak Hold"),
            ghostPeakHold,
            info = if (dspCompareOn) {
                trBi(
                    "DSP 전·후 비교가 켜져 있는 동안 곡선 과밀 방지를 위해 고스트 피크 선을 자동으로 숨깁니다(화면 최대 2곡선 유지).",
                    "Automatically hidden while Pre/Post-DSP compare is active to keep at most 2 curves on screen.",
                )
            } else {
                trBi(
                    "메인 RTA 곡선 위로 순간 피크를 잠시 붙잡았다가 천천히 내려오는 0.5dp 극세선 보조선을 표시합니다.",
                    "Displays a subtle 0.5dp slow-falling peak-hold trace above the main RTA curve.",
                )
            },
            changed = ghostPeakHold != com.prism.music.custom.CustomSettings.DEFAULT_RTA_GHOST_PEAK_HOLD,
        ) { on ->
            com.prism.music.custom.CustomSettings.setRtaGhostPeakHoldEnabled(context, on)
        }
        val postCaptureStatus by com.prism.music.playback.PostDspCaptureTelemetry.statusFlow.collectAsState()
        val dspInfoText = when {
            !dspCompareOn -> trBi(
                "원음(Pre-DSP 0.75dp)과 전역 출력 믹스 후단(Post-DSP 1.15dp)을 RMS 정규화·BT 지연 싱크 정렬로 겹쳐 부스트(플래티넘)·컷(앰버) 변화를 실시간 표시합니다.",
                "Overlays Pre-DSP reference (0.75dp) and global mix Post-DSP output (1.15dp) with RMS normalization and BT sync alignment to reveal boost (platinum) and cut (amber).",
            )
            postCaptureStatus == com.prism.music.playback.PostDspCaptureStatus.CAPTURING_GLOBAL_MIX -> trBi(
                "전역 출력 믹스(세션 0) 실시간 비교 중 · 블루투스 지연 동기화 활성.",
                "Live global output mix (session 0) compare active with Bluetooth sync alignment.",
            )
            postCaptureStatus == com.prism.music.playback.PostDspCaptureStatus.CAPTURING_APP_SESSION -> trBi(
                "플레이어 세션 실시간 비교 중 (전역 믹스 제한 기기 자동 폴백).",
                "Live player session compare active (automatic fallback from restricted session 0).",
            )
            postCaptureStatus == com.prism.music.playback.PostDspCaptureStatus.PERMISSION_REQUIRED -> trBi(
                "전역 출력 캡처를 위해 마이크(오디오) 권한이 필요합니다.",
                "Audio permission is required for Post-DSP capture.",
            )
            else -> trBi(
                "재생 시 전역 출력 믹스(세션 0)에 자동 연결되며, 기기 제한 시 플레이어 세션으로 자동 폴백합니다.",
                "Connects to global mix (session 0) on playback and automatically falls back to the player session if restricted.",
            )
        }
        SwitchRow(
            trBi("DSP 전·후 비교 (2-Trace)", "Pre/Post-DSP Compare (2-Trace)"),
            dspCompareOn,
            info = dspInfoText,
            changed = dspCompareOn != com.prism.music.custom.CustomSettings.DEFAULT_RTA_DSP_COMPARE,
        ) { on ->
            if (!on) {
                com.prism.music.custom.CustomSettings.setRtaDspCompareEnabled(context, false)
            } else if (com.prism.music.playback.GlobalMixPostDspCapture.hasRecordAudioPermission(context)) {
                com.prism.music.custom.CustomSettings.setRtaDspCompareEnabled(context, true)
            } else {
                dspAudioPermLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }
        SwitchRow(
            trBi("하단 주파수 눈금 (Hz)", "Bottom Frequency Scale (Hz)"),
            freqScaleOn,
            info = trBi(
                "음원 메인·전문가용 통계·세로 MV 바닥선에 1옥타브 10밴드(31Hz–16kHz)와 반옥타브 미세 눈금을 Geist Mono로 표시하며 일시정지 시 부드럽게 감광합니다.",
                "Displays an ISO 10-band 1-octave (31Hz–16kHz) plus half-octave vernier scale in Geist Mono on main audio, stats, and portrait MV views, dimming softly when paused.",
            ),
            changed = freqScaleOn != com.prism.music.custom.CustomSettings.DEFAULT_RTA_FREQ_SCALE,
        ) { on ->
            com.prism.music.custom.CustomSettings.setRtaFreqScaleEnabled(context, on)
        }
    }
    val hapticLevel = com.prism.music.custom.CustomSettings.rememberBassHapticLevel()
    val hapticSyncMs = com.prism.music.custom.CustomSettings.rememberBassHapticSyncMs()
    val hapticBtAuto = com.prism.music.custom.CustomSettings.rememberBassHapticBtAutoDelayEnabled()
    val hapticBtDelayMs = com.prism.music.custom.CustomSettings.rememberBassHapticBtDelayMs()
    val hapticPreview = remember(context) { com.prism.music.ui.player.BassHapticEngine(context.applicationContext) }
    ChoiceRow(
        trBi("서브우퍼 저음 햅틱 (전역)", "Subwoofer bass haptics (global)"),
        listOf(0, 1, 2, 3, 4),
        hapticLevel,
        { com.prism.music.custom.CustomSettings.BASS_HAPTIC_LABELS[it] },
        info = trBi(
            "킥 드럼 타격에 깔끔하고 묵직하게 반응하며, 강한 극저음 드랍 구간에서만 은은한 서브우퍼 진동을 더합니다(홈 화면·타 앱 전역 작동, 오디오 버퍼 자동 동기화).",
            "Delivers crisp kick-drum haptics and subtle sub-bass rumble during heavy drops (works globally across home screen and other apps with automatic audio-buffer sync).",
        ),
        changed = hapticLevel != com.prism.music.custom.CustomSettings.DEFAULT_BASS_HAPTIC_LEVEL,
    ) { lvl ->
        com.prism.music.custom.CustomSettings.setBassHapticLevel(context, lvl)
        if (lvl > 0) hapticPreview.preview(lvl)
    }
    if (hapticLevel > 0) {
        SliderRow(
            trBi("저음 햅틱 싱크 미세 조정", "Bass haptic sync offset"),
            hapticSyncMs.toFloat(),
            com.prism.music.custom.CustomSettings.MIN_BASS_HAPTIC_SYNC_MS.toFloat()..com.prism.music.custom.CustomSettings.MAX_BASS_HAPTIC_SYNC_MS.toFloat(),
            valueText = { v ->
                val snapped = (kotlin.math.round(v / 5f) * 5f).toInt()
                "${if (snapped > 0) "+" else ""}${snapped}ms"
            },
            steps = ((com.prism.music.custom.CustomSettings.MAX_BASS_HAPTIC_SYNC_MS - com.prism.music.custom.CustomSettings.MIN_BASS_HAPTIC_SYNC_MS) / 5) - 1,
            info = trBi(
                "진동이 소리보다 빠르면 +(양수), 느리면 -(음수)로 조절해 킥 드럼 타격 시점을 정확히 맞춥니다.",
                "Adjust positive (+) if haptics feel early or negative (-) if they feel late to align with kick-drum transients.",
            ),
            changed = hapticSyncMs != com.prism.music.custom.CustomSettings.DEFAULT_BASS_HAPTIC_SYNC_MS,
        ) { v ->
            val snapped = (kotlin.math.round(v / 5f) * 5f).toInt()
            com.prism.music.custom.CustomSettings.setBassHapticSyncMs(context, snapped)
        }
        SwitchRow(
            trBi("블루투스 햅틱 자동 지연 보정", "Bluetooth auto haptic delay"),
            hapticBtAuto,
            info = trBi(
                "기기별 오디오 싱크 프리셋이 없을 때 블루투스 오디오 지연을 자동으로 보정합니다. 저지연 코덱 사용 시 끄거나 지연 시간을 줄일 수 있습니다.",
                "Automatically delays bass haptics over Bluetooth when no per-device Audio Sync preset is calibrated. Disable or lower for low-latency codecs.",
            ),
            changed = hapticBtAuto != com.prism.music.custom.CustomSettings.DEFAULT_BASS_HAPTIC_BT_AUTO,
        ) { com.prism.music.custom.CustomSettings.setBassHapticBtAutoDelayEnabled(context, it) }
        if (hapticBtAuto) {
            SliderRow(
                trBi("블루투스 기본 지연 시간", "Bluetooth fallback haptic delay"),
                hapticBtDelayMs.toFloat(),
                com.prism.music.custom.CustomSettings.MIN_BASS_HAPTIC_BT_DELAY_MS.toFloat()..com.prism.music.custom.CustomSettings.MAX_BASS_HAPTIC_BT_DELAY_MS.toFloat(),
                valueText = { v -> "${(kotlin.math.round(v / 10f) * 10f).toInt()}ms" },
                steps = ((com.prism.music.custom.CustomSettings.MAX_BASS_HAPTIC_BT_DELAY_MS - com.prism.music.custom.CustomSettings.MIN_BASS_HAPTIC_BT_DELAY_MS) / 10) - 1,
                info = trBi(
                    "오디오 싱크 미보정 블루투스 연결 시 적용되는 기본 지연(기본 180ms)을 조절합니다.",
                    "Sets the fallback Bluetooth haptic delay (default 180 ms) used when no Audio Sync preset is calibrated.",
                ),
                changed = hapticBtDelayMs != com.prism.music.custom.CustomSettings.DEFAULT_BASS_HAPTIC_BT_DELAY_MS,
            ) { v ->
                val snapped = (kotlin.math.round(v / 10f) * 10f).toInt()
                com.prism.music.custom.CustomSettings.setBassHapticBtDelayMs(context, snapped)
            }
        }
    }
    val vocalLyrics = com.prism.music.custom.CustomSettings.rememberVocalReactiveLyricsEnabled()
    SwitchRow(
        trBi("보컬 성량 연동 가사 타이포", "Vocal-reactive lyrics typography"),
        vocalLyrics,
        info = trBi(
            "보컬이 고조되는 구간에서 재생 화면 및 가사 화면의 현재 줄에 은은한 광채와 미세 호흡을 더합니다.",
            "Adds a soft glow and subtle breathing motion to the active lyric line as vocals swell.",
        ),
        changed = vocalLyrics != com.prism.music.custom.CustomSettings.DEFAULT_VOCAL_REACTIVE_LYRICS,
    ) { com.prism.music.custom.CustomSettings.setVocalReactiveLyricsEnabled(context, it) }
    val moodEffectOn = com.prism.music.custom.CustomSettings.rememberMoodEffectEnabled()
    SwitchRow(
        trBi("자동 분위기 이펙트", "Auto mood effects"),
        moodEffectOn,
        info = trBi(
            "곡 분위기에 맞춰 플레이어 배경에 은은한 분위기 이펙트를 자동으로 적용합니다. 보관함의 '분위기별 모음'은 이 설정과 관계없이 유지됩니다.",
            "Automatically matches a subtle ambient mood effect to each song. Library Mood Collections remain available either way.",
        ),
        changed = moodEffectOn != com.prism.music.custom.CustomSettings.DEFAULT_MOOD_EFFECT_ENABLED,
    ) { on ->
        if (on) com.prism.music.custom.CustomSettings.setMoodEffectOverride(context, "")
        com.prism.music.custom.CustomSettings.setMoodEffectEnabled(context, on)
    }
}

@Composable
private fun LockScreenOptions(canStart: Boolean) {
    val s = LocalAppSettings.current
    val c = LocalContainer.current
    val prefs = c.settings
    val context = LocalContext.current
    val b = s.behavior
    val gate = com.prism.music.ui.lockscreen.LockScreenGate
    val maker = remember { com.prism.music.ui.lockscreen.LockScreenMaker.of() }
    val song by c.player.currentSong.collectAsState()
    if (!canStart) {
        if (gate.mayBeRestricted) {
            LinkRow(tr(R.string.lock_screen_app_info), value = tr(R.string.lock_screen_app_info_detail), info = tr(R.string.lock_screen_app_info_info), external = true) { gate.openAppInfo(context) }
            LinkRow(tr(R.string.lock_screen_allow_step), value = tr(R.string.lock_screen_allow_detail), info = tr(R.string.lock_screen_allow_info), external = true) { gate.openPermissionPage(context) }
        } else {
            LinkRow(tr(R.string.lock_screen_allow), value = tr(R.string.lock_screen_allow_detail), info = tr(R.string.lock_screen_allow_info), external = true) { gate.openPermissionPage(context) }
        }
    }
    maker?.let { m ->
        val detail = if (m == com.prism.music.ui.lockscreen.LockScreenMaker.XIAOMI) R.string.lock_screen_maker_xiaomi_detail else R.string.lock_screen_maker_vivo_detail
        LinkRow(tr(R.string.lock_screen_maker_step), value = tr(detail), info = tr(R.string.lock_screen_maker_info), external = true) { com.prism.music.ui.lockscreen.LockScreenMaker.openPage(context, m) }
    }
    PickCardsRow(
        tr(R.string.lock_screen_layout_label), LockLayout.entries, b.lockScreenLayout, { it.label },
        info = null, changed = ch("lock_screen_layout"),
        onPick = { prefs.setLockScreenLayout(it) },
    ) { com.prism.music.ui.lockscreen.LockScreenSample(it, song) }
    SwitchRow(
        tr(R.string.settings_player_same_look), s.view.lockScreenPlayerLook, info = tr(R.string.settings_player_same_look_info), changed = ch("lock_screen_player_look"),
    ) { prefs.setLockScreenPlayerLook(it) }
    val labels = lockShowLabels()
    ShowChipsRow(
        tr(R.string.lock_screen_show),
        listOf(
            ShowOption(labels[0], b.lockScreenVolume) { prefs.setLockScreenVolume(it) },
            ShowOption(labels[1], b.lockScreenLike) { prefs.setLockScreenLike(it) },
            ShowOption(labels[2], b.lockScreenOutput) { prefs.setLockScreenOutput(it) },
            ShowOption(labels[3], b.lockScreenRepeat) { prefs.setLockScreenRepeat(it) },
            ShowOption(labels[4], b.lockScreenUpNext) { prefs.setLockScreenUpNext(it) },
        ),
        info = tr(R.string.lock_screen_show_info), changed = ch("lock_screen_volume"),
    )
    ChoiceRow(
        tr(R.string.lock_screen_paused_label), LockPaused.entries, b.lockScreenPaused, { it.label }, info = tr(R.string.lock_screen_paused_info), changed = ch("lock_screen_paused"),
    ) { prefs.setLockScreenPaused(it) }
    SwitchRow(
        tr(R.string.lock_screen_hide), b.lockScreenHideSong, info = words(tr(R.string.lock_screen_hide_detail), tr(R.string.lock_screen_hide_info)), changed = ch("lock_screen_hide_song"),
    ) { prefs.setLockScreenHideSong(it) }
}

// ---------------------------------------------------------------------------- The page's parts for the map

/** The root's line for Player: NOCT Obsidian signature summary. */
fun playerValue(s: AppSettings, dark: Boolean): String {
    val extras = listOfNotNull(
        if (CanvasKinds.shown(s).videos) tr(R.string.canvas) else null,
        if (s.visualizer != VisualizerStyle.OFF) tr(R.string.visualizer) else null,
    )
    return (listOf(trBi("NOCT 옵시디언", "NOCT Obsidian")) + extras).joinToString(" · ")
}

/** The look settings "Reset this page" puts back by their keys. */
val playerLookKeys: List<String> = listOf(
    "video_controls_hide", "video_buttons_hide",
    "crossfade_shape", "player_times",
    "player_title_scroll", "player_artist_links",
    "art_shrink_on_pause",
    "cover_flight", "cover_flight_back", "canvas_fills_background",
    "panel_player", "queue_headings", "queue_dj_chip", "queue_lengths", "queue_played_moves", "queue_tidy",
    "visualizer", "lock_screen_player_look",
)

/** Old group titles → this page's surviving groups. */
val playerOldGroups: Map<String, String> by lazy {
    val g = PlayerGroups
    mapOf(
        tr(R.string.look) to g.progress,
        tr(R.string.settings_player_layout_group) to g.progress,
        tr(R.string.progress_bar) to g.progress,
        tr(R.string.title_and_times) to g.title,
        tr(R.string.animated_covers) to g.cover,
        tr(R.string.what_s_on_the_player) to g.onIt,
        tr(R.string.lyrics_and_the_queue) to g.onIt,
        tr(R.string.visualizer) to g.modes,
        tr(R.string.lock_screen_title) to g.modes,
        tr(R.string.desk_mode) to g.modes,
    )
}

/** The page's lines in Settings' search. */
val playerIndex: List<SettingEntry> by lazy {
    with(SettingNeeds) {
        val g = PlayerGroups
        val volumeShown = turnOn(trBi("플레이어 볼륨 바 표시", "Show volume slider on player")) { it.shows(PlayerPart.VOLUME) }
        val canvasVideos = turnOn(tr(R.string.canvas)) { CanvasKinds.shown(it).videos }
        val canvasBoth = Needs(tr(R.string.turn_on_first, tr(R.string.animated_covers) + " · " + tr(R.string.canvas))) {
            CanvasKinds.shown(it).let { k -> k.covers && k.videos }
        }
        listOf(
            // Progress bar and times
            SettingEntry(page, g.progress, tr(R.string.times), tr(R.string.times_under_the_progress_bar) + " " + tr(R.string.elapsed_remaining_time_left_none) + " " + tr(R.string.duration_time_left_remaining)),
            SettingEntry(page, g.progress, tr(R.string.settings_player_right_hand_time), tr(R.string.time_left) + " " + tr(R.string.song_length) + " " + tr(R.string.duration_time_left_remaining)),
            SettingEntry(page, g.progress, trBi("오디오 비트레이트 표시", "Show audio bitrate"), "오디오 비트레이트 코덱 음질 스펙 OPUS 774 251 bitrate telemetry codec audio quality"),
            SettingEntry(page, g.progress, tr(R.string.crossfade_on_the_progress_bar), tr(R.string.crossfade_shape_keywords), needs = crossfade),
            SettingEntry(
                page, g.progress, tr(R.string.settings_player_controls_over_videos),
                tr(R.string.hide_controls_over_videos) + " " + tr(R.string.music_video_controls_hide_tap_full) + " " + tr(R.string.buttons_on_videos_wait_for_a_tap) + " " + tr(R.string.buttons_on_videos_keywords),
            ),
            // Title
            SettingEntry(page, g.title, tr(R.string.scrolling_titles), tr(R.string.marquee_scroll_long_title_ellipsis)),
            SettingEntry(page, g.title, tr(R.string.each_artist_its_own_link), tr(R.string.each_artist_its_own_link_keywords)),
            // Cover
            SettingEntry(page, g.cover, tr(R.string.shrink_when_paused)),
            SettingEntry(page, g.cover, tr(R.string.animated_covers), tr(R.string.canvas_motion_video_cover) + " " + tr(R.string.animated_cover)),
            SettingEntry(
                page, g.cover, tr(R.string.canvas),
                tr(R.string.canvas_keywords) + " " + tr(R.string.canvas_use_videos) + " " + tr(R.string.canvas_use_videos_keywords) + " " + tr(R.string.music_videos_label),
            ),
            SettingEntry(
                page, g.cover, tr(R.string.spot_canvas_first), tr(R.string.spot_canvas_first_keywords),
                needs = Needs(tr(R.string.spot_signin_title)) { com.prism.music.data.spotify.SpotifySessionNow.on.value },
            ),
            SettingEntry(page, g.cover, tr(R.string.use_mobile_data), tr(R.string.canvas_from_videos) + " " + tr(R.string.cellular_mobile_data) + " " + tr(R.string.canvas), needs = canvasVideos),
            SettingEntry(page, g.cover, tr(R.string.canvas_both), tr(R.string.canvas_both_keywords), needs = canvasBoth),
            SettingEntry(page, g.cover, tr(R.string.canvas_lighter), tr(R.string.canvas_lighter_keywords), needs = canvasVideos),
            SettingEntry(
                page, g.cover, tr(R.string.canvas_where),
                tr(R.string.fill_the_player) + " " + tr(R.string.full_screen) + " " + tr(R.string.settings_player_on_the_cover) + " " + tr(R.string.canvas_background_full_screen_behind),
                needs = canvasVideos,
            ),
            SettingEntry(
                page, g.cover, tr(R.string.canvas_keep_controls), tr(R.string.canvas_keep_controls_keywords),
                needs = turnOn(tr(R.string.full_screen)) { CanvasKinds.shown(it).videos && it.behavior.canvas.fillsBackground },
            ),
            SettingEntry(
                page, g.cover, tr(R.string.canvas_lyrics), tr(R.string.canvas_lyrics_keywords),
                needs = turnOn(tr(R.string.full_screen)) { CanvasKinds.shown(it).videos && it.behavior.canvas.fillsBackground },
            ),
            SettingEntry(
                page, g.cover, tr(R.string.canvas_moves_in_saver), tr(R.string.canvas_moves_in_saver_keywords),
                needs = turnOn(tr(R.string.animated_covers) + " · " + tr(R.string.canvas)) { canvasAnyMoves(it, com.prism.music.data.spotify.SpotifySessionNow.on.value) },
            ),
            // On it
            SettingEntry(page, g.onIt, tr(R.string.settings_player_edit_menu), tr(R.string.edit_this_menu) + " " + tr(R.string.edit_this_menu_keywords)),
            SettingEntry(page, g.onIt, tr(R.string.settings_player_while_panels_open), tr(R.string.player_controls_hide_full_screen_lyrics)),
            SettingEntry(
                page, g.onIt, tr(R.string.lyrics_and_the_queue),
                PanelChip.entries.joinToString(" ") { it.label } + " " + tr(R.string.scrolling_up_shows_the_controls) + " " + tr(R.string.scroll_swipe_down_lyrics_seek_bar) + " " + tr(R.string.reopen_on_the_last_page_keywords) + " " + tr(R.string.steadier_lyrics_keywords),
            ),
            SettingEntry(
                page, g.onIt, tr(R.string.settings_player_in_the_queue),
                listOf(R.string.queue_headings, R.string.played_now_playing_up_next_headings, R.string.dj_in_the_queue, R.string.dj_in_the_queue_keywords, R.string.song_lengths_in_the_queue,
                    R.string.song_lengths_in_the_queue_keywords, R.string.move_songs_you_have_played, R.string.move_songs_you_have_played_keywords, R.string.tidier_queue, R.string.tidier_queue_keywords,
                ).joinToString(" ") { tr(it) },
            ),
            SettingEntry(page, g.onIt, trBi("플레이어 볼륨 바 표시", "Show volume slider on player"), "볼륨 바 슬라이더 표시 숨김 앱 볼륨 volume slider bar show hide"),
            SettingEntry(page, g.onIt, tr(R.string.the_volume_slider_changes), tr(R.string.volume_independent_app_volume_prism_s), needs = volumeShown),
            // Modes
            SettingEntry(page, g.modes, trBi("마스터링 호라이즌 RTA", "Mastering Horizon RTA"), "비주얼라이저 마스터링 호라이즌 RTA 스펙트럼 1/12 옥타브 고스트 피크 홀드 백라이트 공명 오디오 반응형 visualizer mastering horizon rta spectrum fft ghost peak hold backlight resonance"),
            SettingEntry(page, g.modes, trBi("서브우퍼 저음 햅틱 (전역)", "Subwoofer bass haptics (global)"), "서브우퍼 저음 베이스 진동 햅틱 타격 킥 드럼 전역 싱크 블루투스 지연 bass subwoofer haptic vibration sync bluetooth delay"),
            SettingEntry(page, g.modes, trBi("보컬 성량 연동 가사 타이포", "Vocal-reactive lyrics typography"), "보컬 반응 가사 성량 광채 호흡 타이포 vocal reactive lyrics glow"),
            SettingEntry(page, g.modes, trBi("자동 분위기 이펙트", "Auto mood effects"), "분위기 이펙트 자동 분위기 유리창 빗방울 극세사 부유 촛불 온기 실크 광막 아날로그 필름 아나모픽 광택 AI 가사 Glass Rain Fine Dust Warm Candlelight Silk Veil Analog Film Optical Shimmer mood atmosphere"),
            SettingEntry(
                page, g.modes, tr(R.string.settings_player_cover_animation),
                tr(R.string.cover_flies_into_place) + " " + tr(R.string.cover_flies_back_too) + " " + tr(R.string.animation_transition_open_player_cover_mini),
            ),
            SettingEntry(page, g.modes, tr(R.string.lock_screen_title), tr(R.string.lock_screen_keywords)),
            SettingEntry(page, g.modes, tr(R.string.settings_player_lock_options), tr(R.string.lock_screen_keywords), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.lock_screen_allow), tr(R.string.lock_screen_keywords), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.lock_screen_app_info), tr(R.string.lock_screen_keywords), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.lock_screen_allow_step), tr(R.string.lock_screen_keywords), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.lock_screen_layout_label), tr(R.string.lock_screen_keywords), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.settings_player_same_look), tr(R.string.lock_screen_keywords) + " " + tr(R.string.look_lock_screen_like_player), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.lock_screen_show), tr(R.string.lock_screen_keywords), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.lock_screen_paused_label), tr(R.string.lock_screen_keywords), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.lock_screen_hide), tr(R.string.lock_screen_keywords), needs = lockScreen),
            SettingEntry(page, g.modes, tr(R.string.desk_mode), tr(R.string.desk_mode_keywords)),
            SettingEntry(page, g.modes, tr(R.string.screen), tr(R.string.player_screen_on_keywords) + " " + tr(R.string.sideways_video_full_keywords)),
            SettingEntry(page, g.modes, tr(R.string.player_screen_on), tr(R.string.player_screen_on_keywords)),
            SettingEntry(page, g.modes, tr(R.string.sideways_video_full), tr(R.string.sideways_video_full_keywords)),
        )
    }
}
