package com.prism.music.ui.tour

import com.prism.music.R
import com.prism.music.tr
import android.content.Context
import androidx.compose.ui.graphics.vector.ImageVector
import com.prism.music.BuildConfig
import com.prism.music.ui.Routes
import com.prism.music.ui.screens.settings.SettingsPageId
import com.prism.music.ui.theme.PrismIcons

/**
 * The Guide's eight topics (1.8.8, plan-tour.md §3 D), in the order the Guide lists them. Every card has one
 * ([TourStep.topic]); within a topic the newest cards come first.
 */
enum class TourTopic(val icon: ImageVector) {
    PLAYING(PrismIcons.Play),
    LYRICS(PrismIcons.Lyrics),
    LIBRARY(PrismIcons.Library),
    FINDING(PrismIcons.Search),
    SOUND(PrismIcons.Equalizer),
    LOOKS(PrismIcons.Palette),
    REPLAY(PrismIcons.Stats),
    DEVICES(PrismIcons.Cast),
    ;

    val title: String get() = tr(
        when (this) {
            PLAYING -> R.string.guide_topic_playing
            LYRICS -> R.string.guide_topic_lyrics
            LIBRARY -> R.string.guide_topic_library
            FINDING -> R.string.guide_topic_finding
            SOUND -> R.string.guide_topic_sound
            LOOKS -> R.string.guide_topic_looks
            REPLAY -> R.string.guide_topic_replay
            DEVICES -> R.string.guide_topic_devices
        },
    )

    /** One line under the topic's name: what's in it. */
    val line: String get() = tr(
        when (this) {
            PLAYING -> R.string.guide_topic_playing_line
            LYRICS -> R.string.guide_topic_lyrics_line
            LIBRARY -> R.string.guide_topic_library_line
            FINDING -> R.string.guide_topic_finding_line
            SOUND -> R.string.guide_topic_sound_line
            LOOKS -> R.string.guide_topic_looks_line
            REPLAY -> R.string.guide_topic_replay_line
            DEVICES -> R.string.guide_topic_devices_line
        },
    )

    /** Its cards, newest first (the order of [Tour.steps] within a release). */
    val cards: List<TourStep> get() = Tour.steps.filter { it.topic == this }.sortedByDescending { it.since }
}

/**
 * What's new's "Show me" with the coach (1.8.8): the place opens with the hole on [anchor] and [caption] beside it; the
 * step is done when [done] says so (never, by default: the person looks, then taps "Back to what's new").
 */
class ShowMeCoach(val anchor: TourAnchor, val caption: String, val done: (TourState) -> Boolean = { false })

/**
 * One page of Prism's tour.
 *
 * [since] is the versionCode of the release the feature (or its current look) came in. Someone updating sees the
 * newest release's steps, with the older ones they skipped folded into one line that opens the Guide
 * ([whatsNewPlan]); every step is in the Guide under its [topic]. To introduce a later release's features: add at most
 * two steps with that release's versionCode (the headline, with a [coach] target, and "Also new"; `TourTest` holds
 * releases from 1.8.8 on to it), and keep the older steps true to the app (the Guide still shows them).
 */
data class TourStep(
    val since: Int,
    val icon: ImageVector,
    val title: String,
    val body: String,
    val points: List<String> = emptyList(),
    /** Small icons beside the big one, for what the step covers. */
    val extras: List<ImageVector> = emptyList(),
    /** "Show me": where it opens (the tour steps aside, with a chip back to the next card; the Guide has it too). */
    val showMe: String? = null,
    val kind: Kind = Kind.PLAIN,
    /**
     * 1.8.7.6 (plan-1.8.7.6 §4.1 S6, D5): the card ends with one line asking to support Prism, shown once per release and
     * never with "I've supported Prism" on ([com.prism.music.ui.support.SupportWhatsNewLine]). Only on the last card of
     * a release's cards (`TourTest`).
     */
    val support: Boolean = false,
    /** The Guide's topic it is listed under (1.8.8). Every card has one (`TourTest`). */
    val topic: TourTopic? = null,
    /** "Show me" with the coach's hole on the exact control (1.8.8); without, Show me only opens [showMe]. */
    val coach: ShowMeCoach? = null,
) {
    enum class Kind { PLAIN, NOTIFICATIONS }
}

object Tour {
    /** Prism 1.7 (build 39): the redesign and its features. Everyone, new or updating, sees all of these once. */
    private const val V1_7 = 39
    /** Prism 1.7.2 (build 41): color, and the smaller things that came with it. */
    private const val V1_7_2 = 41
    private const val V1_7_3 = 42
    /** Prism 1.7.4 (build 43): the player, your way, and a faster Prism. */
    private const val V1_7_4 = 43
    /** Prism 1.7.5 (build 44): lyrics, your way. */
    private const val V1_7_5 = 44
    /** Prism 1.7.6 (build 45): Home, Library and Search, your way. */
    private const val V1_7_6 = 45
    /** Prism 1.7.7 (build 46): shapes, icons, type and widgets, and what you asked for. */
    private const val V1_7_7 = 46
    /** Prism 1.7.8 (build 48): sound, your way; Sing simpler; Classic Prism; your requests. */
    private const val V1_7_8 = 48
    /** Prism 1.7.9 (build 49): Prism in 31 languages; your requests. */
    private const val V1_7_9 = 49
/** Prism 1.7.9.2 (build 51): your requests, each an option. */
private const val V1_7_9_2 = 51
/** Prism 1.8.0 (build 53): Prism TV, Settings made clearer, the player and lyrics in parts. */
private const val V1_8_0 = 53
/** Prism 1.8.1 (build 55): your history brought in, Spotify with your own key, History & Replay, your requests. */
private const val V1_8_1 = 55
/** Prism 1.8.2 (build 57): the lock screen player. */
private const val V1_8_2 = 57
/** Prism 1.8.3 (build 59): your library, smarter. */
private const val V1_8_3 = 59
/** Prism 1.8.4 (build 61): Settings, made simple, and your requests. */
private const val V1_8_4 = 61
/** Prism 1.8.5 (build 63): Replay & Rewind 2026. */
private const val V1_8_5 = 63
private const val V1_8_6 = 64
private const val V1_8_7 = 65
/** Prism 1.8.7.5 (build 66): Your Spotify, and fixes. */
private const val V1_8_7_5 = 66
/** Prism 1.8.7.6 (build 67): the small things, and Spotify's canvas. */
private const val V1_8_7_6 = 67
/** Prism 1.8.8 (build 68): Mix, and the tour redone. The first release under the two-card rule. */
const val V1_8_8 = 68
/** Prism 1.8.8.5 (build 70; 69 went to the 1.8.8.1 fix): your queue, your way, and a tidier Library. */
const val V1_8_8_5 = 70
/** NOCT 2.0 core guide cards (grouped under "2.0" in the Guide). */
const val V2_0_CORE = 1999
/** NOCT 2.0 headline release (build 2000+: the 2 flagship cards shown in What's New). */
const val V2_0 = 2000

    /**
     * 1.8.8's headline card (`tour_188_mix_*`) is worded from what Mix ships (2026-11-22, in all languages). Its Show me
     * opens Playback with the hole on the Crossfade row (now a pick with Automix; the row still carries
     * [TourAnchor.CROSSFADE]); WhatsNewShowMeAppTest sees it on a device once the build is 1.8.8. `TourTest` fails if
     * this is true at 1.8.8.
     */
    const val MIX_HEADLINE_PLACEHOLDER = false

    /** The release each versionCode with cards is called by (the Guide's "Since 1.8.3"). */
    val versionNames: Map<Int, String> = mapOf(
        V1_7 to "1.7", V1_7_2 to "1.7.2", V1_7_3 to "1.7.3", V1_7_4 to "1.7.4", V1_7_5 to "1.7.5", V1_7_6 to "1.7.6",
        V1_7_7 to "1.7.7", V1_7_8 to "1.7.8", V1_7_9 to "1.7.9", V1_7_9_2 to "1.7.9.2", V1_8_0 to "1.8.0", V1_8_1 to "1.8.1",
        V1_8_2 to "1.8.2", V1_8_3 to "1.8.3", V1_8_4 to "1.8.4", V1_8_5 to "1.8.5", V1_8_6 to "1.8.6", V1_8_7 to "1.8.7",
        V1_8_7_5 to "1.8.7.5", V1_8_7_6 to "1.8.7.6", V1_8_8 to "1.8.8", V1_8_8_5 to "1.8.8.5",
        V2_0_CORE to "2.0", V2_0 to "2.0",
    )

    /**
     * Every step, in the order they're shown, including those of the release being built: a step dated after this
     * build stays out of [steps] (it could never be marked seen) until the versionCode reaches it.
     */
    val allSteps: List<TourStep> get() = listOf(
        TourStep(
            V1_7, PrismIcons.Home, tr(R.string.home),
            tr(R.string.your_starting_point_made_from_what),
            listOf(
                tr(R.string.the_replay_card_at_the_top),
                tr(R.string.quick_picks_songs_around_the_artists),
                tr(R.string.made_for_you_daily_mixes_your),
                tr(R.string.the_grid_button_at_the_top),
                tr(R.string.continue_picks_up_the_album_you),
            ),
            listOf(PrismIcons.StarFilled, PrismIcons.Customize),
            topic = TourTopic.FINDING,
        ),
        TourStep(
            V1_7, PrismIcons.PlayCircle, tr(R.string.the_player),
            tr(R.string.tap_the_mini_player_or_swipe),
            listOf(
                tr(R.string.double_tap_the_cover_s_sides),
                tr(R.string.hold_previous_or_next_to_seek),
                tr(R.string.has_the_sleep_timer_stats_downloads),
            ),
            listOf(PrismIcons.Flame, PrismIcons.Moon),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_7, PrismIcons.Lyrics, tr(R.string.lyrics),
            tr(R.string.open_them_from_the_button_under),
            listOf(
                tr(R.string.tap_a_line_to_jump_there),
                tr(R.string.their_source_is_at_the_bottom),
                tr(R.string.translate_them_or_read_other_scripts),
            ),
            listOf(PrismIcons.Translate, PrismIcons.Romanize),
            topic = TourTopic.LYRICS,
        ),
        TourStep(
            // Simpler in 1.7.8: one button.
            V1_7_8, PrismIcons.Mic, tr(R.string.sing),
            tr(R.string.karaoke_with_the_song_s_own),
            listOf(
                tr(R.string.with_the_lyrics_open_tap_the),
                tr(R.string.hold_it_and_slide_for_how),
                tr(R.string.move_the_key_up_or_down),
            ),
            topic = TourTopic.LYRICS,
        ),
        TourStep(
            V1_7, PrismIcons.Equalizer, tr(R.string.dj_mode_and_crossfade),
            tr(R.string.let_prism_mix_your_music_songs),
            listOf(
                tr(R.string.in_the_queue_tap_dj_then),
                tr(R.string.long_press_an_album_or_playlist),
                tr(R.string.crossfade_settings_playback_sound_blends_any),
            ),
            listOf(PrismIcons.Queue, PrismIcons.Shuffle),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_7, PrismIcons.StarFilled, tr(R.string.made_for_you),
            tr(R.string.mixes_made_on_your_phone_from),
            listOf(
                tr(R.string.daily_mixes_group_the_artists_you),
                tr(R.string.release_radar_finds_new_music_from),
                tr(R.string.made_for_you_also_has_mixes),
                tr(R.string.when_the_queue_ends_prism_s),
                tr(R.string.tap_shuffle_twice_on_a_playlist),
                tr(R.string.not_for_me_and_leave_out),
            ),
            listOf(PrismIcons.SmartShuffle, PrismIcons.Block),
            topic = TourTopic.FINDING,
        ),
        TourStep(
            V1_7, PrismIcons.Search, tr(R.string.search_and_recognize),
            tr(R.string.find_anything_in_prism_music_or),
            listOf(
                tr(R.string.filters_for_songs_videos_albums_artists),
                tr(R.string.on_this_phone_searches_your_own),
                tr(R.string.the_waveform_button_in_the_search),
                tr(R.string.add_the_recognize_widget_or_quick),
                tr(R.string.podcasts_the_button_at_the_top),
            ),
            listOf(PrismIcons.Recognize),
            topic = TourTopic.FINDING,
        ),
        TourStep(
            V1_7, PrismIcons.LibraryFilled, tr(R.string.your_library),
            tr(R.string.everything_you_keep_with_or_without),
            listOf(
                tr(R.string.liked_songs_downloads_and_the_music),
                tr(R.string.make_playlists_and_save_albums_without),
                tr(R.string.a_prism_account_settings_at_the),
                tr(R.string.blend_makes_a_playlist_of_two),
                tr(R.string.listen_together_plays_in_step_with),
            ),
            listOf(PrismIcons.Blend, PrismIcons.Groups),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_7, PrismIcons.Stats, tr(R.string.replay_and_rewind),
            tr(R.string.your_listening_recapped_on_your_phone),
            listOf(
                tr(R.string.replay_your_top_songs_artists_and),
                tr(R.string.rewind_your_year_in_music_as),
                tr(R.string.share_any_slide_as_a_picture),
            ),
            listOf(PrismIcons.History),
            topic = TourTopic.REPLAY,
        ),
        TourStep(
            V1_7, PrismIcons.Cast, tr(R.string.prism_connect),
            tr(R.string.music_beyond_your_phone),
            listOf(
                tr(R.string.play_on_speakers_tvs_and_chromecasts),
                tr(R.string.control_prism_from_a_browser_on),
                tr(R.string.hand_what_s_playing_to_another),
            ),
            listOf(PrismIcons.Tv, PrismIcons.Handoff),
            showMe = Routes.settings("connect"),
            topic = TourTopic.DEVICES,
        ),
        TourStep(
            V1_7, PrismIcons.Palette,
            com.prism.music.trBi("NOCT 옵시디언 디스플레이", "NOCT Obsidian Display"),
            com.prism.music.trBi(
                "시네마틱 옵시디언 다크 캔버스 위에서 텍스트 대비, 글자 크기, 화면 전환과 브랜딩을 깔끔하게 맞춤 설정할 수 있어요.",
                "Tune text contrast, display scaling, transitions, and branding on the Cinematic Obsidian dark canvas.",
            ),
            listOf(
                com.prism.music.trBi("화면 전환 방식, 텍스트 대비, 앱 전체 글자 크기(85%~125%) 조절", "Adjust screen transitions, text contrast, and app-wide text scaling (85%–125%)"),
                com.prism.music.trBi("앱 이름(NOCT / YT Music), 런처 아이콘, 알림 아이콘 스타일 전환", "Switch app name (NOCT / YT Music), launcher icon, and notification icon style"),
                tr(R.string.layout_the_tab_bar_your_tabs),
                tr(R.string.search_settings_from_the_box_at),
            ),
            listOf(PrismIcons.Customize, PrismIcons.Settings),
            showMe = Routes.settings(SettingsPageId.THEME_COLORS.key),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_7_2, PrismIcons.Palette,
            com.prism.music.trBi("브랜드 및 아이콘 전환", "Brand & Icon Presets"),
            com.prism.music.trBi(
                "설정 → 화면 및 아이콘에서 NOCT 옵시디언과 YT Music 프리셋을 즉시 바꿀 수 있어요.",
                "Switch between NOCT Obsidian and YT Music presets anytime in Settings → Display & icons.",
            ),
            listOf(
                com.prism.music.trBi("NOCT 옵시디언 기본 아이콘(Android 13+ 단색 테마 지원)", "Default NOCT Obsidian adaptive icon with Android 13+ monochrome support"),
                com.prism.music.trBi("정사각형 영상 커버 옵션으로 16:9 썸네일의 검은 여백 정리", "Optional square video covers to crop letterbox bars cleanly"),
                com.prism.music.trBi("홈 화면 위젯별 개별 투명도·배경 설정 지원", "Per-widget background and transparency settings for placed home widgets"),
            ),
            listOf(PrismIcons.Customize),
            showMe = Routes.settings(SettingsPageId.THEME_COLORS.key),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_7_2, PrismIcons.LibraryFilled, tr(R.string.also_new),
            tr(R.string.smaller_things_that_make_prism_yours),
            listOf(
                tr(R.string.hold_prism_s_icon_for_search),
                tr(R.string.library_pick_its_tiles_or_put),
                tr(R.string.pin_prism_playlists_to_home_customize),
                tr(R.string.song_credits_in_any_song_s),
                tr(R.string.see_which_downloads_failed_and_why),
            ),
            listOf(PrismIcons.Edit),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_7_4, PrismIcons.PlayCircle, tr(R.string.the_player_your_way),
            com.prism.music.trBi(
                "설정 → 플레이어에서 옵시디언 플레이어 연출과 컨트롤을 원하는 대로 조합할 수 있어요.",
                "Customize player visuals, mood effects, and controls in Settings → Player.",
            ),
            listOf(
                com.prism.music.trBi("강조 색상에 맞춰 반응하는 오디오 비주얼라이저 간편 전환", "Easily toggle the audio-reactive visualizer that adapts to your active accent colors"),
                com.prism.music.trBi("곡 분위기와 가사에 반응하는 60종 광학 분위기 이펙트 자동 매칭", "Automatic 60 optical mood effects matched to song mood and lyrics"),
                tr(R.string.pick_the_buttons_under_the_controls),
                tr(R.string.put_the_lyric_line_progress_bar),
                tr(R.string.choose_what_swipes_a_double_tap),
            ),
            listOf(PrismIcons.Turntable, PrismIcons.Customize),
            showMe = Routes.settings(SettingsPageId.PLAYER.key),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_7_4, PrismIcons.Speed, tr(R.string.faster),
            tr(R.string.prism_scrolls_searches_and_opens_the),
            listOf(
                tr(R.string.prism_tells_android_which_of_its),
                tr(R.string.less_work_while_lists_scroll_while),
                tr(R.string.if_something_still_stutters_settings_backup),
            ),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_7_5, PrismIcons.Lyrics, tr(R.string.lyrics_your_way),
            tr(R.string.settings_customize_prism_lyrics_how_your),
            listOf(
                tr(R.string.six_styles_prism_classic_karaoke_bold),
                tr(R.string.the_sung_line_and_the_others),
                tr(R.string.weight_line_spacing_how_dim_the),
                tr(R.string.the_sung_line_near_the_top),
                tr(R.string.translations_over_or_under_each_line),
                tr(R.string.a_background_of_their_own_plain),
            ),
            listOf(PrismIcons.Lyrics, PrismIcons.Palette),
            showMe = Routes.settings("lyrics_look"),
            topic = TourTopic.LYRICS,
        ),
        TourStep(
            V1_7_5, PrismIcons.History, tr(R.string.also_new),
            tr(R.string.a_few_things_you_asked_for),
            listOf(
                tr(R.string.library_history_what_you_played_by),
                tr(R.string.liked_a_song_and_its_video),
                tr(R.string.prism_s_own_volume_apart_from),
                tr(R.string.hide_the_status_bar_customize_prism),
                tr(R.string.settings_pages_are_tidier_tap_beside),
                tr(R.string.library_s_tiles_the_edit_button),
            ),
            listOf(PrismIcons.History, PrismIcons.HeartFilled),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_7_6, PrismIcons.Home, tr(R.string.home_your_way),
            tr(R.string.customize_home_the_button_at_the),
            listOf(
                tr(R.string.hold_any_album_playlist_artist_or),
                tr(R.string.sections_from_your_own_listening_liked),
                tr(R.string.rename_any_section_leave_youtube_music),
                tr(R.string.the_top_of_home_the_greeting),
                tr(R.string.home_shows_at_once_when_prism),
            ),
            listOf(PrismIcons.Home, PrismIcons.Pin),
            showMe = Routes.CATALOGUE,
            topic = TourTopic.FINDING,
        ),
        TourStep(
            V1_7_6, PrismIcons.Library, tr(R.string.library_and_tabs_your_way),
            tr(R.string.folders_pins_and_tabs_of_your),
            listOf(
                tr(R.string.hold_a_playlist_move_to_a),
                tr(R.string.playlists_albums_and_artists_each_a),
                tr(R.string.make_a_cover_for_a_playlist),
                tr(R.string.keep_youtube_playlists_and_copy_them),
                tr(R.string.tabs_downloads_liked_songs_or_podcasts),
            ),
            listOf(PrismIcons.Folder, PrismIcons.Library),
            showMe = Routes.settings("interface"),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_7_6, PrismIcons.Search, tr(R.string.search_redesigned),
            tr(R.string.search_starts_from_your_music),
            listOf(
                tr(R.string.type_a_line_of_a_song),
                tr(R.string.what_you_opened_lately_your_artists),
                tr(R.string.artists_and_songs_with_their_pictures),
                tr(R.string.results_already_in_your_library_right),
            ),
            listOf(PrismIcons.Search, PrismIcons.Recognize),
            showMe = Routes.SEARCH,
            topic = TourTopic.FINDING,
        ),
        TourStep(
            V1_7_6, PrismIcons.Settings, tr(R.string.settings_easier_to_find),
            tr(R.string.settings_are_sorted_by_what_they),
            listOf(
                tr(R.string.everything_about_how_prism_looks_is),
                tr(R.string.gestures_and_buttons_in_controls_gestures),
                tr(R.string.every_mobile_data_choice_on_one),
            ),
            listOf(PrismIcons.Settings, PrismIcons.Search),
            showMe = Routes.SETTINGS,
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_7_7, PrismIcons.Category, tr(R.string.shapes_icons_and_type),
            tr(R.string.make_the_pieces_of_prism_yours),
            listOf(
                tr(R.string.covers_as_circles_squircles_flowers_arches),
                tr(R.string.corners_on_a_slider_and_pill),
                tr(R.string.icons_in_outline_duotone_or_filled),
                tr(R.string.bolder_or_lighter_text_wider_spacing),
                tr(R.string.each_home_screen_widget_with_its),
            ),
            listOf(PrismIcons.Category, PrismIcons.Signature),
            showMe = Routes.settings("icons"),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_7_7, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.rearrange_your_playlists_songs_rearrange_songs),
                tr(R.string.swipe_a_song_out_of_the),
                tr(R.string.the_light_from_the_playing_cover),
                tr(R.string.ribbons_a_progress_bar_with_strands),
                tr(R.string.a_bold_title_on_the_player),
            ),
            listOf(PrismIcons.SwapVertical, PrismIcons.Palette),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_7_8, PrismIcons.Equalizer, tr(R.string.sound_your_way),
            tr(R.string.settings_playback_sound),
            listOf(
                tr(R.string.speed_pitch_slowed_sped_up_or),
                tr(R.string.how_songs_cross_in_a_crossfade),
                tr(R.string.normalize_volume_s_level_and_albums),
                tr(R.string.fades_for_the_sleep_timer_and),
            ),
            listOf(PrismIcons.Speed, PrismIcons.Equalizer),
            showMe = Routes.settings("sound"),
            topic = TourTopic.SOUND,
        ),
        TourStep(
            V1_7_8, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.pick_several_songs_in_the_queue),
                tr(R.string.choose_what_goes_in_a_backup),
                tr(R.string.swipe_up_on_the_player_for),
                tr(R.string.lyrics_into_your_m4a_files_and),
            ),
            listOf(PrismIcons.Queue, PrismIcons.Calendar),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_7_9, PrismIcons.Globe, tr(R.string.tour_179_language),
            tr(R.string.tour_179_language_body),
            listOf(tr(R.string.tour_179_language_youtube)),
            showMe = Routes.settings("language"),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_7_9, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_179_versions),
                tr(R.string.tour_179_playlists),
                tr(R.string.search_in_local_files),
                tr(R.string.tour_179_lyrics_button, tr(R.string.sing)),
                tr(R.string.tour_179_widget),
            ),
            listOf(PrismIcons.Lyrics, PrismIcons.Palette),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_7_9_2, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_1792_search_chips),
                tr(R.string.tour_1792_small_player),
                tr(R.string.tour_1792_slide),
                tr(R.string.tour_1792_gestures),
                tr(R.string.tour_1792_colors),
            ),
            listOf(PrismIcons.Search, PrismIcons.Palette),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_8_0, PrismIcons.Tv, tr(R.string.tour_180_tv),
            tr(R.string.tour_180_tv_body),
            listOf(
                tr(R.string.tour_180_tv_phone),
                tr(R.string.tour_180_tv_get, com.prism.music.connect.TvInstall.DOWNLOADER_CODE),
                tr(R.string.tour_180_tv_big),
            ),
            listOf(PrismIcons.Tv, PrismIcons.Handoff),
            showMe = Routes.settings("connect"),
            topic = TourTopic.DEVICES,
        ),
        TourStep(
            V1_8_0, PrismIcons.Settings, tr(R.string.tour_180_settings),
            tr(R.string.tour_180_settings_body),
            listOf(
                tr(R.string.tour_180_settings_merged),
                tr(R.string.tour_180_settings_search),
                tr(R.string.tour_180_settings_tablet),
            ),
            listOf(PrismIcons.Settings, PrismIcons.Search),
            showMe = Routes.settings("sound"),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_8_0, PrismIcons.PlayCircle, tr(R.string.tour_180_player),
            tr(R.string.tour_180_player_body),
            listOf(tr(R.string.tour_180_player_parts), tr(R.string.tour_180_player_menu)),
            listOf(PrismIcons.PlayCircle, PrismIcons.Edit),
            showMe = Routes.settings("player"),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_8_0, PrismIcons.Lyrics, tr(R.string.tour_180_lyrics),
            tr(R.string.tour_180_lyrics_body),
            listOf(tr(R.string.tour_180_lyrics_start), tr(R.string.tour_180_lyrics_smooth)),
            listOf(PrismIcons.Lyrics, PrismIcons.Palette),
            showMe = Routes.settings("lyrics_look"),
            topic = TourTopic.LYRICS,
        ),
        TourStep(
            V1_8_0, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_180_desk),
                tr(R.string.tour_180_crossfade),
                tr(R.string.tour_180_silence),
                tr(R.string.tour_180_normalize),
                tr(R.string.tour_180_size),
            ),
            listOf(PrismIcons.Moon, PrismIcons.Equalizer),
            topic = TourTopic.SOUND,
        ),
        TourStep(
            V1_8_1, PrismIcons.History, tr(R.string.tour_181_history),
            tr(R.string.tour_181_history_body),
            listOf(
                tr(R.string.tour_181_history_spotify),
                tr(R.string.tour_181_history_others),
                tr(R.string.tour_181_history_replay),
            ),
            listOf(PrismIcons.Download, PrismIcons.Stats),
            showMe = Routes.BRING_HISTORY,
            topic = TourTopic.REPLAY,
        ),
        TourStep(
            V1_8_1, PrismIcons.Library, tr(R.string.tour_181_spotify),
            tr(R.string.tour_181_spotify_body),
            listOf(
                tr(R.string.tour_181_spotify_lists),
                tr(R.string.tour_181_spotify_plays),
                tr(R.string.tour_181_spotify_likes),
            ),
            listOf(PrismIcons.Sync, PrismIcons.HeartFilled),
            showMe = Routes.settings("spotify"),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            // Opens Recommendations & Replay at its History group (pause, what counts as a play).
            V1_8_1, PrismIcons.Stats, tr(R.string.tour_181_replay),
            tr(R.string.tour_181_replay_body),
            listOf(
                tr(R.string.tour_181_replay_pause),
                tr(R.string.tour_181_replay_counts),
                tr(R.string.tour_181_replay_graphs),
            ),
            listOf(PrismIcons.Pause, PrismIcons.History),
            showMe = Routes.settings("library", find = tr(R.string.hist_title)),
            topic = TourTopic.REPLAY,
        ),
        TourStep(
            V1_8_1, PrismIcons.Palette, tr(R.string.tour_181_yours),
            tr(R.string.tour_181_yours_body),
            listOf(
                tr(R.string.tour_181_yours_cover),
                tr(R.string.tour_181_yours_explicit),
                tr(R.string.tour_181_yours_white),
                tr(R.string.tour_181_yours_fonts),
                tr(R.string.tour_181_yours_artists),
            ),
            listOf(PrismIcons.Photo, PrismIcons.Signature),
            showMe = Routes.settings("appearance"),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_8_1, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_181_files),
                tr(R.string.tour_181_crossfade),
                tr(R.string.tour_181_auto),
                tr(R.string.tour_181_tv),
            ),
            listOf(PrismIcons.Car, PrismIcons.Tv),
            topic = TourTopic.DEVICES,
        ),
        TourStep(
            V1_8_2, PrismIcons.Lock, tr(R.string.tour_182_lock_title),
            tr(R.string.tour_182_lock_body),
            listOf(tr(R.string.tour_182_lock_point_1), tr(R.string.tour_182_lock_point_2), tr(R.string.tour_182_lock_point_3)),
            showMe = Routes.settings("player", find = tr(R.string.lock_screen_title)),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_8_2, PrismIcons.Radio, tr(R.string.tour_182_discover_title),
            tr(R.string.tour_182_discover_body),
            listOf(
                tr(R.string.tour_182_discover_new),
                tr(R.string.tour_182_discover_deep),
                tr(R.string.tour_182_discover_day),
                tr(R.string.tour_182_discover_tune),
            ),
            showMe = Routes.settings("library", find = tr(R.string.tune_radios)),
            topic = TourTopic.FINDING,
        ),
        TourStep(
            V1_8_2, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_182_also_shows),
                tr(R.string.tour_182_also_offline),
                tr(R.string.tour_182_also_pages),
                tr(R.string.tour_182_also_files),
                tr(R.string.tour_182_also_crossfade),
            ),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_8_3, PrismIcons.SmartShuffle, tr(R.string.tour_183_smart_title),
            tr(R.string.tour_183_smart_body),
            listOf(tr(R.string.tour_183_smart_point_1), tr(R.string.tour_183_smart_point_2), tr(R.string.tour_183_smart_point_3)),
            showMe = Routes.LIBRARY,
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_8_3, PrismIcons.Tag, tr(R.string.tour_183_tags_title),
            tr(R.string.tour_183_tags_body),
            listOf(tr(R.string.tour_183_tags_point_1), tr(R.string.tour_183_tags_point_2), tr(R.string.tour_183_tags_point_3)),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_8_3, PrismIcons.CheckCircle, tr(R.string.tour_183_select_title),
            tr(R.string.tour_183_select_body),
            listOf(tr(R.string.tour_183_select_point_1), tr(R.string.tour_183_select_point_2)),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_8_3, PrismIcons.Search, tr(R.string.tour_183_search_title),
            tr(R.string.tour_183_search_body),
            listOf(tr(R.string.tour_183_search_point_1), tr(R.string.tour_183_search_point_2), tr(R.string.tour_183_search_point_3)),
            showMe = Routes.librarySearch(),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_8_3, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_183_also_file),
                tr(R.string.tour_183_also_duplicates),
                tr(R.string.tour_183_also_songs_from),
                tr(R.string.tour_183_also_lock),
                tr(R.string.tour_183_also_uploads),
            ),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            // Opens Settings' new first page (plan §5).
            V1_8_4, PrismIcons.Settings, tr(R.string.tour_184_settings_title),
            tr(R.string.tour_184_settings_body),
            listOf(
                com.prism.music.trBi("맨 위에 검색과 내 계정, 원하는 설정을 바로 찾는 통합 검색", "Search and your account at the top, with unified search across every setting"),
                com.prism.music.trBi("기능별로 정리된 설정 페이지와 현재 적용 값을 한눈에 보여 주는 요약", "Organized settings pages with at-a-glance summaries of your active choices"),
                tr(R.string.tour_184_settings_point_3),
                tr(R.string.tour_184_settings_point_4),
                tr(R.string.tour_184_settings_point_5),
            ),
            listOf(PrismIcons.Search, PrismIcons.Speed),
            showMe = Routes.SETTINGS,
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            // #404, with #392 and the car's Long lines. Opens Lyrics & Sing at the group with "Lyrics earlier / later".
            V1_8_4, PrismIcons.Lyrics, tr(R.string.tour_184_lyrics_title),
            tr(R.string.tour_184_lyrics_body),
            listOf(tr(R.string.tour_184_lyrics_point_1), tr(R.string.tour_184_lyrics_point_2), tr(R.string.tour_184_lyrics_point_3)),
            listOf(PrismIcons.Timer, PrismIcons.Car),
            showMe = Routes.settings(SettingsPageId.LYRICS_SING.key, find = tr(R.string.ls_sources_and_timing)),
            topic = TourTopic.LYRICS,
        ),
        TourStep(
            // D53. Opens Player at Modes, where the lock screen and its options are.
            V1_8_4, PrismIcons.Lock, tr(R.string.tour_184_lock_title),
            tr(R.string.tour_184_lock_body),
            listOf(
                tr(R.string.tour_184_lock_point_1, tr(R.string.settings_player_same_look), tr(R.string.settings_player_lock_options)),
                tr(R.string.tour_184_lock_point_2),
                tr(R.string.tour_184_lock_point_3),
            ),
            listOf(PrismIcons.PlayCircle, PrismIcons.HeartFilled),
            showMe = Routes.settings(SettingsPageId.PLAYER.key, find = tr(R.string.settings_player_modes)),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            // D54, D55, D56 and #406. Opens Home & Library at Lists, with "Button to find the playing song".
            V1_8_4, PrismIcons.QueueMusic, tr(R.string.tour_184_lists_title),
            tr(R.string.tour_184_lists_body),
            listOf(
                tr(R.string.tour_184_lists_point_1, tr(R.string.go_to_the_playing_song)),
                tr(R.string.tour_184_lists_point_2, tr(R.string.hl_locate_button)),
                tr(R.string.tour_184_lists_point_3),
                tr(R.string.tour_184_lists_point_4),
                tr(R.string.tour_184_lists_point_5),
            ),
            listOf(PrismIcons.Album, PrismIcons.Library),
            showMe = Routes.settings(SettingsPageId.HOME_LIBRARY.key, find = tr(R.string.hl_lists)),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            // D57 + #416, D58/D59, #413, and the fixes #432 and #429.
            V1_8_4, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_184_also_shuffle),
                tr(R.string.tour_184_also_replay),
                tr(R.string.tour_184_also_color),
                tr(R.string.tour_184_also_crossfade),
                tr(R.string.tour_184_also_glass),
            ),
            listOf(PrismIcons.Shuffle, PrismIcons.Stats),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            // The listening clock, the calendar, milestones and the monthly recap. Opens Replay.
            V1_8_5, PrismIcons.Stats, tr(R.string.tour_185_replay_title),
            tr(R.string.tour_185_replay_body),
            listOf(
                tr(R.string.tour_185_replay_point_1),
                tr(R.string.tour_185_replay_point_2),
                tr(R.string.tour_185_replay_point_3),
                tr(R.string.tour_185_replay_point_4),
            ),
            listOf(PrismIcons.Timer, PrismIcons.StarFilled),
            showMe = Routes.REPLAY,
            topic = TourTopic.REPLAY,
        ),
        TourStep(
            V1_8_5, PrismIcons.ReplayFilled, tr(R.string.tour_185_rewind_title),
            tr(R.string.tour_185_rewind_body),
            listOf(tr(R.string.tour_185_rewind_point_1), tr(R.string.tour_185_rewind_point_2), tr(R.string.tour_185_rewind_point_3)),
            topic = TourTopic.REPLAY,
        ),
        TourStep(
            // The widgets, the two notices and Finish the lyric. Opens Recommendations & history at Replay, where the switches are.
            V1_8_5, PrismIcons.Update, tr(R.string.tour_185_more_title),
            tr(R.string.tour_185_more_body),
            listOf(
                tr(R.string.tour_185_more_point_1),
                tr(R.string.tour_185_more_point_2, tr(R.string.replay_notices)),
                tr(R.string.tour_185_more_point_3, tr(R.string.finish_lyric_title)),
            ),
            listOf(PrismIcons.Lyrics, PrismIcons.Home),
            showMe = Routes.settings(SettingsPageId.RECOMMENDATIONS_HISTORY.key, find = tr(R.string.replay_2)),
            topic = TourTopic.REPLAY,
        ),
        TourStep(
            // #469, #477, face-down pause, #374, #481 and Open with Prism.
            V1_8_5, PrismIcons.QueueMusic, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_185_also_history),
                tr(R.string.tour_185_also_search),
                tr(R.string.tour_185_also_face_down, tr(R.string.playback_face_down_pause)),
                tr(R.string.tour_185_also_dj),
                tr(R.string.tour_185_also_open_with),
            ),
            listOf(PrismIcons.Search, PrismIcons.Shuffle),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            // 1.8.6 Canvas. Opens the Player page at Cover, the group the Canvas row is in.
            V1_8_6, PrismIcons.AnimatedCover, tr(R.string.tour_186_canvas_title),
            tr(R.string.tour_186_canvas_about),
            listOf(
                tr(R.string.tour_186_canvas_point_1),
                // Owner, 2026-11-13: Canvas (the loops from music videos) and Animated covers are two settings.
                tr(R.string.tour_186_canvas_two, tr(R.string.canvas), tr(R.string.animated_covers)),
                tr(R.string.tour_186_canvas_point_3, tr(R.string.canvas_pick_video), tr(R.string.canvas_pick_part)),
                tr(R.string.tour_186_canvas_point_4),
            ),
            listOf(PrismIcons.Video, PrismIcons.Fullscreen),
            showMe = Routes.settings(SettingsPageId.PLAYER.key, find = tr(R.string.cover)),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            // The hours on Replay's "Hours by month" bars (the owner's ask, 2026-11-13).
            V1_8_6, PrismIcons.Stats, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(tr(R.string.tour_186_also_hours, tr(R.string.hours_by_month))),
            showMe = Routes.REPLAY,
            topic = TourTopic.REPLAY,
        ),
        TourStep(
            // 1.8.7 It just plays. Opens Backup & about at Diagnostics, where "Is playback working?" is.
            V1_8_7, PrismIcons.Play, tr(R.string.tour_187_plays_title),
            tr(R.string.tour_187_plays_about),
            listOf(
                tr(R.string.tour_187_plays_point_1),
                tr(R.string.tour_187_plays_point_2),
                tr(R.string.tour_187_plays_point_3),
                tr(R.string.tour_187_plays_point_4, tr(R.string.selftest_title), tr(R.string.diagnostics)),
            ),
            listOf(PrismIcons.Check, PrismIcons.Info),
            showMe = Routes.settings(SettingsPageId.BACKUP_ABOUT.key, find = tr(R.string.diagnostics)),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            // Opens the Player page at Cover: "Keep lyrics showing" is in the Canvas row's sheet there.
            V1_8_7, PrismIcons.Lyrics, tr(R.string.also_new),
            tr(R.string.tour_187_also_about),
            listOf(
                tr(R.string.tour_187_also_lyrics_line, tr(R.string.canvas_lyrics)),
                tr(R.string.tour_187_also_lyrics_right),
                tr(R.string.tour_187_also_blend, tr(R.string.crossfade)),
                tr(R.string.tour_187_also_lighter),
            ),
            listOf(PrismIcons.Shuffle, PrismIcons.Speed),
            showMe = Routes.settings(SettingsPageId.PLAYER.key, find = tr(R.string.cover)),
            topic = TourTopic.LYRICS,
        ),
        TourStep(
            // 1.8.7.5 Your Spotify. Opens Accounts & sharing at Spotify, where the Connect sheet's two cards are.
            V1_8_7_5, PrismIcons.Link, tr(R.string.tour_1875_spotify_title),
            tr(R.string.tour_1875_spotify_about),
            listOf(
                tr(R.string.tour_1875_spotify_point_1),
                tr(R.string.tour_1875_spotify_point_2),
                tr(R.string.tour_1875_spotify_point_3),
                tr(R.string.tour_1875_spotify_point_4),
            ),
            listOf(PrismIcons.Heart, PrismIcons.QueueMusic),
            showMe = Routes.settings(SettingsPageId.ACCOUNTS_SHARING.key, find = tr(R.string.spotify)),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V1_8_7_5, PrismIcons.Check, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_1875_also_queue),
                tr(R.string.tour_1875_also_home),
                tr(R.string.tour_1875_also_busy),
                tr(R.string.tour_1875_also_heard),
            ),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_8_7_6, PrismIcons.PlayCircle, tr(R.string.tour_1876_canvas_title),
            tr(R.string.tour_1876_canvas_about),
            listOf(
                tr(R.string.tour_1876_canvas_point_1),
                tr(R.string.tour_1876_canvas_point_2),
                tr(R.string.tour_1876_canvas_point_3),
            ),
            // The Canvas switch and "Spotify's canvas first" under it are in the Player page's Cover group.
            showMe = Routes.settings(SettingsPageId.PLAYER.key, find = tr(R.string.cover)),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V1_8_7_6, PrismIcons.Check, tr(R.string.also_new),
            tr(R.string.from_your_requests),
            listOf(
                tr(R.string.tour_1876_also_loop),
                tr(R.string.tour_1876_also_kids),
                tr(R.string.tour_1876_also_cast),
                tr(R.string.tour_1876_also_history),
            ),
            topic = TourTopic.PLAYING,
        ),
        // 1.8.8, the first release under the two-card rule (plan-tour.md §3 C, D8): the headline, whose Show me uses the
        // coach, then "Also new"; four points each at most.
        // 1.8.8.5: the queue (headline, Show me on Add to queue), then the Library's smaller things.
        TourStep(
            V1_8_8_5, PrismIcons.Queue, tr(R.string.tour_1885_queue_title),
            tr(R.string.tour_1885_queue_about),
            listOf(
                tr(R.string.tour_1885_queue_point_1, tr(R.string.add_to_queue_puts)),
                tr(R.string.tour_1885_queue_point_2, tr(R.string.tap_song_title)),
                tr(R.string.tour_1885_queue_point_3),
                tr(R.string.tour_1885_queue_point_4),
            ),
            listOf(PrismIcons.Shuffle, PrismIcons.Search),
            showMe = Routes.settings(SettingsPageId.PLAYBACK.key, find = tr(R.string.playback_queue_and_shuffle)),
            topic = TourTopic.PLAYING,
            coach = ShowMeCoach(TourAnchor.ADD_TO_QUEUE, tr(R.string.tour_1885_queue_coach)),
        ),
        TourStep(
            V1_8_8_5, PrismIcons.Check, tr(R.string.also_new),
            tr(R.string.tour_1885_also_about),
            listOf(
                tr(R.string.tour_1885_also_many),
                tr(R.string.tour_1885_also_hide, tr(R.string.hide_from_library)),
                tr(R.string.tour_1885_also_folders, tr(R.string.pin_to_the_top)),
                tr(R.string.tour_1885_also_likes),
            ),
            listOf(PrismIcons.Library, PrismIcons.Folder),
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            // Mix as it ships (Automix, Blend when I skip, your own transitions). Opens Playback at Song to song, the
            // hole on the Crossfade row.
            V1_8_8, PrismIcons.Equalizer, tr(R.string.tour_188_mix_title),
            tr(R.string.tour_188_mix_about),
            listOf(
                tr(R.string.tour_188_mix_point_1, tr(R.string.crossfade)),
                tr(R.string.tour_188_mix_point_2),
                tr(R.string.tour_188_mix_point_3),
                tr(R.string.tour_188_mix_point_4),
            ),
            listOf(PrismIcons.Shuffle, PrismIcons.Queue),
            showMe = Routes.settings(SettingsPageId.PLAYBACK.key, find = tr(R.string.playback_song_to_song)),
            topic = TourTopic.PLAYING,
            coach = ShowMeCoach(TourAnchor.CROSSFADE, tr(R.string.tour_188_mix_coach)),
        ),
        TourStep(
            V1_8_8, PrismIcons.Check, tr(R.string.also_new),
            tr(R.string.tour_188_also_about),
            listOf(
                tr(R.string.tour_188_also_guide),
                tr(R.string.tour_188_also_radio, tr(R.string.radio_started)),
                tr(R.string.tour_188_also_tv, tr(R.string.clear_cache)),
            ),
            listOf(PrismIcons.Mic, PrismIcons.Tv),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V2_0, PrismIcons.Translate,
            com.prism.music.trBi("AI 가사 번역 · 곡명 번역 · AI 곡 해석", "AI Lyrics, Title Translation & Song Insights"),
            com.prism.music.trBi(
                "BYOK 기반 Gemini·OpenAI 연동으로 외국어 가사와 제목을 자연스럽게 번역하고, 곡의 감정 흐름과 배경을 AI로 깊이 살펴보세요.",
                "Connect your own Gemini or OpenAI key (AES-256-GCM encrypted) for natural translations, section emotion arcs, and deep song insights.",
            ),
            listOf(
                com.prism.music.trBi(
                    "설정 › 가사에서 Google 번역 또는 AI 번역(Gemini · OpenAI)을 선택하고 곡명 번역을 켜세요. API 키는 Android Keystore AES-256-GCM으로 기기 내 암호화됩니다.",
                    "Choose Google Translate or AI translation (Gemini · OpenAI) in Settings › Lyrics. API keys are encrypted locally via Android Keystore AES-256-GCM.",
                ),
                com.prism.music.trBi(
                    "재생 화면 메뉴의 AI 곡 분석으로 구간별 감정 곡선·배경·핵심 가사 해설·공유 카드를 확인하고, 일본어 한자 글리프도 선명하게 렌더링됩니다.",
                    "Open AI Song Insights from the player for section-driven emotion arcs, commentary, and shareable PNG cards—with crisp Pretendard JP kanji rendering.",
                ),
                com.prism.music.trBi(
                    "재생바 위 스트립 가사, 전체화면 영상 가사 크기와 번역 가사 명도를 원하는 비율로 세밀하게 조절하세요.",
                    "Fine-tune mini strip lyrics, fullscreen video caption sizes, and translated lyric brightness to your liking.",
                ),
                com.prism.music.trBi(
                    "제목 번역 유무와 관계없이 곡 제목은 좌상단, 아티스트는 우하단으로 깔끔하게 정렬됩니다.",
                    "Song titles align cleanly to the top-left and artists to the bottom-right whether or not a translated title is shown.",
                ),
            ),
            listOf(PrismIcons.Lyrics, PrismIcons.Translate),
            showMe = Routes.settings(SettingsPageId.LYRICS_SING.key),
            topic = TourTopic.LYRICS,
        ),
        TourStep(
            V2_0_CORE, PrismIcons.Lyrics,
            com.prism.music.trBi("NOCT 옵티컬 필 & 시네마 HUD 플로팅 가사", "NOCT Optical Pill & Cinema HUD Floating Lyrics"),
            com.prism.music.trBi(
                "다른 앱 위에서도 하이파이 HUD처럼 자연스럽게 녹아드는 2종 시그니처 플로팅 가사를 즐길 수 있습니다.",
                "Enjoy two signature floating lyric modes—Optical Pill and Cinema HUD—designed to blend seamlessly over any app.",
            ),
            listOf(
                com.prism.music.trBi(
                    "NOCT 옵티컬 필: 현재 가사 길이에 맞춰 캡슐 너비가 물방울처럼 유려하게 변하며, 간주 구간에는 26dp 미니 알약으로 자동 축소됩니다.",
                    "NOCT Optical Pill: dynamically resizes to fit each lyric line and smoothly collapses into a compact album-art pill during instrumentals.",
                ),
                com.prism.music.trBi(
                    "시네마 HUD 모드, 카메라 펀치홀 상단 자석 도킹, 1탭 미니 HUD 제어·길게 눌러 앱 열기, 위치 잠금 및 일시정지 자동 숨김을 지원합니다.",
                    "Includes Cinema HUD mode, punch-hole top docking, 1-tap mini HUD / long-press open app, touch-through lock, and auto-hide on pause.",
                ),
                com.prism.music.trBi(
                    "Android 12+ 크로스윈도우 블러가 꺼지는 절전 모드 등에서는 즉시 아노다이징 옵시디언 폴백으로 전환되며, 알림바 버튼으로 한 번에 켜고 끌 수 있습니다.",
                    "Automatically switches to smoked Obsidian fallback whenever cross-window blur is disabled, with instant one-tap toggling from the notification bar.",
                ),
            ),
            listOf(PrismIcons.Lyrics, PrismIcons.Palette),
            showMe = Routes.settings(SettingsPageId.LYRICS_SING.key, find = tr(R.string.ls_language_and_translations)),
            topic = TourTopic.LYRICS,
        ),
        TourStep(
            V2_0, PrismIcons.Palette,
            com.prism.music.trBi("NOCT 2.0 옵시디언 디자인 · 초승달 광학 링 · 모션", "NOCT 2.0 Obsidian Design, Nocturne Eclipse & Motion"),
            com.prism.music.trBi(
                "디자인 헌법 v2.0의 고정 옵시디언 표면, 정밀 타이포그래피, 4단계 햅틱, 그리고 새 시그니처 마크 「Nocturne Eclipse」를 담았습니다.",
                "Refined with Design Constitution v2.0 Obsidian surfaces, curated typography, 4-tier haptics, and the 「Nocturne Eclipse」 crescent optical ring.",
            ),
            listOf(
                com.prism.music.trBi(
                    "Pretendard JP 본문·Geist Mono(고정폭 숫자)·Instrument Serif(32sp 이상 전용) 위계와 #EFEFF4 / #868692 명도 대비, 시맨틱 마이크로 LED(#D65A5A·#D49A5A)를 적용했습니다.",
                    "Pairs Pretendard JP, Geist Mono (tnum), and Instrument Serif (locked >= 32sp) with #EFEFF4 / #868692 ink contrast and Semantic Micro-LED indicators.",
                ),
                com.prism.music.trBi(
                    "120fps 시퀀셜 탭 전환·CoverFlight 리프트·4단계 NoctHaptics 다이얼/확인 진동으로 모든 터치에 정제된 손맛을 제공합니다.",
                    "120fps sequential tab transitions, CoverFlight player lift, and 4-tier NoctHaptics deliver crisp, tactile studio feedback.",
                ),
                com.prism.music.trBi(
                    "런처·스플래시·알림바·시작 화면 전역이 「Nocturne Eclipse」 초승달 광학 링으로 통일되었으며, 설정 › 테마 및 색상에서 '움직임 줄이기'와 아이콘을 변경할 수 있습니다.",
                    "Unified 「Nocturne Eclipse」 crescent optical ring across launcher, splash, notifications, welcome, and About—customizable under Settings › Theme & Colors.",
                ),
            ),
            listOf(PrismIcons.Palette, PrismIcons.Category),
            showMe = Routes.settings(SettingsPageId.THEME_COLORS.key),
            topic = TourTopic.LOOKS,
        ),
        TourStep(
            V2_0_CORE, PrismIcons.PlayCircle,
            com.prism.music.trBi("5종 추상 광학 대기 & 60종 무드 자동 매칭", "5 Curated Optical Atmospheres & Mood Matching"),
            com.prism.music.trBi(
                "앨범 아트와 가사를 방해하지 않도록 기본 꺼짐으로 설계된 5종 추상 광학 대기 이펙트와 60종 무드 자동 매칭을 제공합니다.",
                "Designed OFF by default so album art stays undisturbed—5 restrained abstract optical scenes paired with 60-mood auto-matching.",
            ),
            listOf(
                com.prism.music.trBi(
                    "빗결·설경 보케·별빛 성단·유리창 물방울·실크 오로라 5종만 선별해 피크 알파를 25% 이하로 엄격히 절제했습니다.",
                    "Five refined scenes—Rain Streak, Soft Snow DOF, Stardust Veil, Glass Raindrop, and Silk Aurora—strictly capped at 25% peak opacity.",
                ),
                com.prism.music.trBi(
                    "자동 매칭을 켜면 60종 AI 곡 분위기 분류 결과가 가장 어울리는 추상 광학 대기 1종으로 곡 전환 즉시 부드럽게 크로스 디졸브됩니다.",
                    "Auto-Match maps all 60 AI song moods into the best-fitting optical atmosphere with instant 700ms cross-dissolve on track changes.",
                ),
                com.prism.music.trBi(
                    "풍부한 60종 AI 무드 분류는 플레이어 장식이 아니라 보관함 › '분위기별 모음' 큐레이션 자산으로 온전히 보존됩니다.",
                    "Full 60-mood AI curation remains preserved in Library › Mood Collections for discovering and grouping your music.",
                ),
            ),
            listOf(PrismIcons.Palette, PrismIcons.PlayCircle),
            showMe = Routes.settings(SettingsPageId.PLAYER.key),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V2_0_CORE, PrismIcons.Touch,
            com.prism.music.trBi("플레이어 하단 버튼 · 동영상 & 댓글 전환 · 제스처", "Player Controls, Video & Comments, Gestures"),
            com.prism.music.trBi(
                "가사·동영상·댓글·재생목록을 한 손으로 빠르게 전환하고, 커버 스와이프와 10초 더블탭으로 직관적으로 조작해 보세요.",
                "Switch swiftly between Lyrics, Music Video, Comments, and Queue—and navigate tracks effortlessly with cover gestures.",
            ),
            listOf(
                com.prism.music.trBi(
                    "세로 16:9 MV는 영상 탭 시 오버레이가 나타나고 3초 무조작 시 자동 숨김되며, 가로 전체화면 MV는 시네마 스크림과 드롭 섀도우 자막을 제공합니다.",
                    "Portrait 16:9 MV auto-hides overlay controls after 3 seconds of inactivity; fullscreen MV adds cinema scrim and crisp shadowed subtitles.",
                ),
                com.prism.music.trBi(
                    "댓글 시트에서 인기순·최신순 정렬, 전체 번역, AI 핵심 반응 요약을 재생 컨트롤 겹침 없이 깔끔하게 이용할 수 있습니다.",
                    "Browse docked YouTube comments with Top/Newest sort, batch translation, and AI summaries without obstructing playback controls.",
                ),
                com.prism.music.trBi(
                    "앨범 커버 좌우 스와이프로 이전·다음 곡 이동, 좌우 두 번 탭으로 10초 앞뒤 탐색이 가능합니다.",
                    "Swipe left/right on the artwork to skip tracks, or double-tap either side to seek 10 seconds.",
                ),
            ),
            listOf(PrismIcons.PlayCircle, PrismIcons.Touch),
            showMe = Routes.settings(SettingsPageId.GESTURES_BUTTONS.key),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V2_0_CORE, PrismIcons.Equalizer,
            com.prism.music.trBi("서브우퍼 저음 햅틱 & 싱크 미세 조절", "Subwoofer Bass Haptics & Sync Calibration"),
            com.prism.music.trBi(
                "저음 타격과 깊은 베이스 드랍에 맞춰 기기가 묵직하게 울리는 전역 서브우퍼 햅틱을 지원합니다.",
                "Feel every bass hit and deep drop with system-wide audio-reactive subwoofer haptics.",
            ),
            listOf(
                com.prism.music.trBi(
                    "설정 › 플레이어나 재생 옵션에서 서브우퍼 저음 햅틱 강도를 4단계로 조절할 수 있으며, 홈·다른 앱에서도 작동합니다.",
                    "Choose from 4 intensity levels in Settings › Player or player options—works across the app and in the background.",
                ),
                com.prism.music.trBi(
                    "블루투스 이어폰 등 무선 지연이 있을 때는 '햅틱 싱크 미세 조절'로 진동 타이밍(ms)을 정확히 맞추세요.",
                    "Use Audio/Haptic Sync Calibration (ms) to align lyrics, visuals, and vibrations with Bluetooth headphones.",
                ),
            ),
            listOf(PrismIcons.Equalizer, PrismIcons.Speed),
            showMe = Routes.settings(SettingsPageId.PLAYER.key),
            topic = TourTopic.SOUND,
        ),
        TourStep(
            V2_0_CORE, PrismIcons.LibraryFilled,
            com.prism.music.trBi("60종 분위기별 모음 · 인기곡 재생수 · 차트 매칭", "60-Mood Collections, Play Counts & Charts"),
            com.prism.music.trBi(
                "보관함과 아티스트 페이지에서 음악을 더 직관적으로 탐색하고 정리할 수 있는 기능들이 강화되었습니다.",
                "Discover and organize your music more intuitively across Library, Explore, and Artist pages.",
            ),
            listOf(
                com.prism.music.trBi(
                    "보관함의 '분위기별 모음'에서 비·새벽·설렘·드라이브 등 60종 AI 무드로 자동 분류된 노래들을 바로 감상하세요.",
                    "Browse auto-grouped 60-mood AI collections in Library—rain, dawn, romance, midnight drive, and more.",
                ),
                com.prism.music.trBi(
                    "아티스트 페이지의 인기곡 목록에서 각 곡의 음원 재생수를 함께 확인할 수 있습니다.",
                    "View total stream play counts directly alongside top songs on Artist pages.",
                ),
                com.prism.music.trBi(
                    "YouTube Music·Apple Music 차트 탐색(정밀 후보 매칭으로 원곡 우선 재생)과 아티스트 정렬 이름 편집으로 내 보관함을 깔끔하게 관리하세요.",
                    "Explore YouTube Music and Apple Music charts with scored original-track matching, plus custom artist sort names.",
                ),
            ),
            listOf(PrismIcons.LibraryFilled, PrismIcons.Stats),
            showMe = Routes.LIBRARY,
            topic = TourTopic.LIBRARY,
        ),
        TourStep(
            V2_0_CORE, PrismIcons.Info,
            com.prism.music.trBi("자동 업데이트 · 재생 진단 · 오픈소스 출처", "Auto Updates, Diagnostics & Open Source"),
            com.prism.music.trBi(
                "원본 Prism(GNU GPL-3.0)을 기반으로 제작된 수정 버전으로, 인앱 업데이트와 재생 환경 진단을 지원합니다.",
                "Built upon upstream Prism (GNU GPL-3.0) with in-app updates and one-tap playback diagnostics.",
            ),
            listOf(
                com.prism.music.trBi(
                    "새 버전이 출시되면 홈 화면 배너와 설정 › 백업 및 정보에서 바로 확인하고 기존 데이터를 유지한 채 덮어쓰기 업데이트할 수 있습니다.",
                    "Update directly in-app from the Home banner or Settings › Backup & About without losing your data.",
                ),
                com.prism.music.trBi(
                    "재생이 원활하지 않을 때는 '재생이 잘 되고 있나요?' 진단으로 네트워크·스트림·배터리·알림 상태를 한 번에 점검하세요.",
                    "Run 'Is playback working?' diagnostics anytime to check network, streams, battery, and notifications.",
                ),
                com.prism.music.trBi(
                    "원본 Prism 프로젝트 출처(github.com/Yigder/Prism)와 GNU GPL-3.0 라이선스 전문은 '오픈소스 라이선스'에서 언제든 확인할 수 있습니다.",
                    "View upstream Prism attribution (github.com/Yigder/Prism) and the full GNU GPL-3.0 license under Open-source licenses.",
                ),
            ),
            listOf(PrismIcons.Update, PrismIcons.CheckCircle),
            showMe = Routes.settings(SettingsPageId.BACKUP_ABOUT.key),
            topic = TourTopic.PLAYING,
        ),
        TourStep(
            V1_7, PrismIcons.Update, tr(R.string.stay_in_the_loop),
            tr(R.string.let_prism_tell_you_when_something),
            listOf(
                tr(R.string.download_progress),
                tr(R.string.new_releases_from_artists_you_star),
                tr(R.string.your_rewind_ready_on_december_1),
            ),
            kind = TourStep.Kind.NOTIFICATIONS,
            topic = TourTopic.FINDING,
        ),
    )

    /** The steps of the releases up to this build: What's new and the Guide draw from these. */
    val steps: List<TourStep> get() = allSteps.filter { it.since <= BuildConfig.VERSION_CODE }

    private fun prefs(context: Context) = context.getSharedPreferences("tour", Context.MODE_PRIVATE)

    /** The versionCode of the last tour finished or skipped; 0 for none (a new install, or one from before tours). */
    fun seenVersion(context: Context): Int = prefs(context).getInt("seen_version", 0)

    /** The tour is done for this version: later only newer steps are shown. */
    fun markSeen(context: Context) = prefs(context).edit().putInt("seen_version", BuildConfig.VERSION_CODE).apply()

    /** The steps someone who last saw the tour at [seen] hasn't seen: all of them for 0. */
    fun stepsAfter(seen: Int): List<TourStep> = steps.filter { it.since > seen }
}
