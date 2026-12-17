package com.prism.music.ui.tour

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.Strings
import com.prism.music.data.model.Song
import com.prism.music.tr
import com.prism.music.ui.Routes
import com.prism.music.ui.components.PrismButton
import com.prism.music.ui.components.PrismTextButton
import com.prism.music.ui.screens.settings.SettingsPageId
import com.prism.music.ui.theme.AppCorners
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke

/*
 * First steps: hands-on 9-step interactive onboarding where the listener learns NOCT by interacting with real
 * controls—each spotlight step automatically detects the live state change, celebrates completion, and advances.
 */
object FirstSteps {
    const val COUNT = 9
    /** The step on the Settings tab, which opens Theme & colors ([redirect]). */
    const val LOOKS_STEP = 8

    /** Where the Settings step lands: Settings → Theme & colors. */
    val looksRoute: String get() = Routes.settings(SettingsPageId.THEME_COLORS.key)

    /** The closing card's "Open the Guide". */
    val guideRoute: String get() = Routes.GUIDE

    /** In the "tour" prefs file, beside the What's new pager's "seen_version". */
    internal const val PREF = "first_steps"
    internal const val DUE = 1
    internal const val DONE = 2

    private fun prefs(context: Context) = context.getSharedPreferences("tour", Context.MODE_PRIVATE)

    /** First steps is still to come (a new install that hasn't finished or skipped it). Snapshot state. */
    var pending by mutableStateOf(false)
        private set

    /** The closing card is up (First steps was finished, not skipped). Kept here so a rotation keeps it. */
    var closing by mutableStateOf(false)

    /** The first Quick pick on Home, told by Home while a coach tour runs. */
    var quickPick: Song? = null
        internal set

    /** The First steps tour running, if it is. */
    private var current: CoachRun? = null

    fun load(context: Context, returning: Boolean) {
        val p = prefs(context)
        if (!p.contains(PREF) && !returning && Tour.seenVersion(context) == 0) {
            p.edit().putInt(PREF, DUE).apply()
            Tour.markSeen(context)
        }
        pending = p.getInt(PREF, 0) == DUE
    }

    /** Finished or skipped: never again automatically. */
    fun markDone(context: Context) {
        prefs(context).edit().putInt(PREF, DONE).apply()
        pending = false
    }

    fun offersWait(pending: Boolean = this.pending): Boolean = pending

    fun holidayWaits(pending: Boolean = this.pending, closing: Boolean = this.closing, newInstallSession: Boolean): Boolean =
        pending || closing || newInstallSession

    fun start(context: Context, loadPick: () -> Unit): CoachRun? {
        val app = context.applicationContext
        closing = false
        val run = Coach.start(steps { loadPick() }) { end ->
            current = null
            markDone(app)
            if (end == CoachEnd.FINISHED) closing = true
        }
        current = run
        return run
    }

    /** Settings tapped during the Settings step opens Theme & colors. */
    fun redirect(route: String?): String? {
        val run = current ?: return null
        if (Coach.run !== run || run.index != LOOKS_STEP) return null
        return if (route == Routes.SETTINGS) looksRoute else null
    }

    /**
     * 9 focused steps: 1 concise intro + 8 real hands-on interactive missions.
     * Every mission highlights a live control (`allowNextImmediately = false`) and advances automatically the moment
     * the listener interacts with it.
     */
    fun steps(loadPick: (TourState) -> Unit): List<CoachStep> {
        val appName = Strings.applyBrand("NOCT")
        var startSong: String? = null
        var startPlaying = false
        var likedSong: String? = null
        var likedBefore = false

        return listOf(
            // 1. Welcome & interactive mission intro
            CoachStep(
                anchor = null,
                category = com.prism.music.trBi("시작하기", "Get Started"),
                icon = PrismIcons.Spatial,
                title = com.prism.music.trBi("%s 첫걸음 체험하기", "Interactive Tour of %s", appName),
                caption = com.prism.music.trBi(
                    "설명만 읽는 대신, 실제 버튼을 직접 눌러보며 재생·가사·대기열·분위기 이펙트·보관함·설정까지 하나씩 익혀 볼게요.",
                    "Instead of just reading, try each real control hands-on—playback, lyrics, queue, mood effects, library, and settings.",
                ),
                tips = listOf(
                    com.prism.music.trBi("강조된 버튼을 직접 눌러 기능을 체험하면 자동으로 다음 단계로 넘어갑니다.", "Tap each highlighted control to try it—the tour advances automatically as you explore."),
                    com.prism.music.trBi("잠시 멈추면 '이 단계 건너뛰기'도 나타나며, 언제든 우측 상단에서 종료할 수 있어요.", "A step-skip button appears if you pause, and you can exit anytime from the top corner."),
                ),
                done = { false },
                prep = { s ->
                    TourSignals.dismissPlayerOverlays()
                    setPlayerOpen(false)
                    if (s.route != Routes.HOME) tab(Routes.HOME)
                },
                allowNextImmediately = true,
                nextLabel = com.prism.music.trBi("직접 체험 시작", "Start Interactive Tour"),
            ),

            // 2. Play a song from Home (Interactive)
            CoachStep(
                anchor = TourAnchor.QUICK_PICK,
                category = com.prism.music.trBi("기본 재생", "Playback"),
                icon = PrismIcons.Play,
                title = com.prism.music.trBi("홈에서 첫 노래 재생하기", "Play Your First Song"),
                caption = tr(R.string.first_steps_play),
                detail = com.prism.music.trBi(
                    "홈의 빠른 선곡·데일리 믹스는 로그인 없이도 즉시 스트리밍 재생할 수 있어요.",
                    "Stream tracks immediately from Quick Picks and Daily Mixes—no sign-in required.",
                ),
                missionHint = com.prism.music.trBi("강조된 노래를 눌러 재생을 시작해 보세요", "Tap the highlighted song to start playing"),
                done = { s ->
                    if (!s.playing) startPlaying = false
                    s.playing && s.song != null && (s.song.id != startSong || !startPlaying)
                },
                prep = { s ->
                    startSong = s.song?.id
                    startPlaying = s.playing
                    TourSignals.dismissPlayerOverlays()
                    setPlayerOpen(false)
                    if (s.route != Routes.HOME) tab(Routes.HOME)
                },
                allowNextImmediately = false,
            ),

            // 3. Open Full Player from Mini Player (Interactive)
            CoachStep(
                anchor = TourAnchor.MINI_PLAYER,
                category = com.prism.music.trBi("플레이어", "Player"),
                icon = PrismIcons.PlayCircle,
                title = com.prism.music.trBi("미니플레이어로 전체 화면 열기", "Expand the Full Player"),
                caption = tr(R.string.first_steps_player),
                tips = listOf(
                    com.prism.music.trBi("전체 화면에서는 앨범 커버 좌우 스와이프로 곡 전환, 좌우 더블탭으로 10초 이동이 가능해요.", "Swipe the artwork to skip tracks, or double-tap either side to seek 10 seconds."),
                    com.prism.music.trBi("하단 버튼바에서 가사 · 동영상 · 댓글 · 재생목록을 한 손으로 바로 전환할 수 있어요.", "Switch between Lyrics, Video, Comments, and Queue right from the bottom bar."),
                ),
                missionHint = com.prism.music.trBi("하단 미니플레이어를 탭해 전체 플레이어를 열어 보세요", "Tap the mini player bar to open the full player"),
                done = { it.playerOpen },
                prep = { s ->
                    TourSignals.dismissPlayerOverlays()
                    setPlayerOpen(false)
                    if (s.song == null) loadPick(s)
                },
                allowNextImmediately = false,
            ),

            // 4. Open Synced Lyrics & AI Translation (Interactive)
            CoachStep(
                anchor = TourAnchor.PLAYER_LYRICS,
                category = com.prism.music.trBi("실시간 가사 · AI", "Live Lyrics & AI"),
                icon = PrismIcons.Lyrics,
                title = com.prism.music.trBi("실시간 가사 & 번역 열어보기", "Open Synced Lyrics & Translation"),
                caption = tr(R.string.first_steps_lyrics),
                tips = listOf(
                    com.prism.music.trBi("원하는 가사 줄을 누르면 해당 구간으로 즉시 이동하며, 외국어 곡은 AI·Google 번역을 함께 볼 수 있어요.", "Tap any line to seek immediately, and view live translations for foreign tracks."),
                    com.prism.music.trBi("설정 › 가사에서 NOCT 옵티컬 필 · 시네마 HUD 플로팅 가사도 켤 수 있어요.", "Enable Optical Pill or Cinema HUD floating lyrics anytime in Settings › Lyrics."),
                ),
                missionHint = com.prism.music.trBi("하단 가사 버튼을 눌러 실시간 가사를 열어 보세요", "Tap the Lyrics button to view synced lyrics"),
                done = { it.lyricsOpen },
                passOver = { it.songHasLyrics == false },
                prep = { s ->
                    TourSignals.dismissPlayerOverlays()
                    if (s.song == null) loadPick(s)
                    setPlayerOpen(true)
                },
                allowNextImmediately = false,
            ),

            // 5. Open Up Next Queue (Interactive)
            CoachStep(
                anchor = TourAnchor.PLAYER_QUEUE,
                category = com.prism.music.trBi("대기열 · 믹스", "Queue & Mix"),
                icon = PrismIcons.Queue,
                title = com.prism.music.trBi("다음 재생목록(대기열) 확인하기", "Explore the Up Next Queue"),
                caption = com.prism.music.trBi(
                    "이어질 곡 순서를 한눈에 보고 드래그해 바꾸거나, 자동 추천 곡을 더해 끊김 없이 감상할 수 있어요.",
                    "See upcoming tracks, reorder with a drag, and keep the session flowing with smart recommendations.",
                ),
                missionHint = com.prism.music.trBi("하단 재생목록 버튼을 눌러 대기열을 열어 보세요", "Tap the Queue button to open Up Next"),
                done = { it.queueOpen },
                prep = { s ->
                    TourSignals.dismissPlayerOverlays()
                    if (s.song == null) loadPick(s)
                    setPlayerOpen(true)
                },
                allowNextImmediately = false,
            ),

            // 6. Open Player Options (60 Optical Mood VFX, AI Song Insights, Visualizer, Haptics) (Interactive)
            CoachStep(
                anchor = TourAnchor.PLAYER_MORE,
                category = com.prism.music.trBi("광학 VFX · AI 분석", "Optical VFX & AI"),
                icon = PrismIcons.Spatial,
                title = com.prism.music.trBi("60종 광학 분위기 이펙트 & AI 곡 해석", "60 Optical Mood Effects & AI Insights"),
                caption = com.prism.music.trBi(
                    "플레이어 옵션(⋯)에서 60종 라이카 광학 분위기 이펙트, AI 곡 종합 해석, 비주얼라이저, 서브우퍼 햅틱을 한곳에서 제어할 수 있어요.",
                    "Open the ⋯ menu to control 60 optical mood effects, AI song insights, visualizer, and subwoofer haptics.",
                ),
                tips = listOf(
                    com.prism.music.trBi("Spatial Masking이 중앙 가사 가독성을 지키면서 상단·가장자리에 감성 광학 효과를 연출합니다.", "Spatial Masking keeps lyrics crisp while rendering atmospheric optical effects around the edges."),
                ),
                missionHint = com.prism.music.trBi("곡 제목 옆 ⋯ 버튼을 눌러 플레이어 옵션 메뉴를 열어 보세요", "Tap the ⋯ button next to the title to open options"),
                done = { it.playerOptionsOpen },
                prep = { s ->
                    TourSignals.dismissPlayerOverlays()
                    if (s.song == null) loadPick(s)
                    setPlayerOpen(true)
                },
                allowNextImmediately = false,
            ),

            // 7. Like a Song (Interactive)
            CoachStep(
                anchor = TourAnchor.PLAYER_LIKE,
                category = com.prism.music.trBi("내 음악 저장", "Favorites"),
                icon = PrismIcons.Heart,
                title = com.prism.music.trBi("마음에 드는 곡 하트로 저장하기", "Save Songs You Love"),
                caption = tr(R.string.first_steps_like),
                detail = com.prism.music.trBi(
                    "하트를 누른 곡은 보관함의 '좋아요 표시한 음악'에 저장되고 개인 추천도 더욱 정교해져요.",
                    "Liked songs collect in your Library and sharpen your personalized mixes.",
                ),
                missionHint = com.prism.music.trBi("하트(♡) 버튼을 눌러 이 곡을 저장해 보세요", "Tap the heart button to save or toggle this song"),
                done = { s ->
                    s.song != null && (s.songLiked != likedBefore || (s.songLiked && s.song.id != likedSong))
                },
                prep = { s ->
                    TourSignals.dismissPlayerOverlays()
                    likedSong = s.song?.id
                    likedBefore = s.songLiked
                    if (s.song == null) loadPick(s)
                    setPlayerOpen(true)
                },
                allowNextImmediately = false,
            ),

            // 8. Visit Library & Mood Collections (Interactive)
            CoachStep(
                anchor = TourAnchor.LIBRARY_TAB,
                category = com.prism.music.trBi("내 보관함", "Library"),
                icon = PrismIcons.Library,
                title = com.prism.music.trBi("보관함 & 분위기별 모음 열어보기", "Open Library & Mood Collections"),
                caption = com.prism.music.trBi(
                    "좋아요 곡, 재생목록, 오프라인 다운로드와 60종 분위기별로 자동 정리된 모음을 한눈에 볼 수 있어요.",
                    "Access Liked Songs, playlists, downloads, and automatically grouped Mood Collections in one place.",
                ),
                missionHint = com.prism.music.trBi("하단 보관함 탭을 눌러 내 보관함으로 이동해 보세요", "Tap the Library tab to browse your music"),
                done = { it.route == Routes.LIBRARY },
                prep = {
                    TourSignals.dismissPlayerOverlays()
                    setPlayerOpen(false)
                },
                allowNextImmediately = false,
            ),

            // 9. Visit Settings → Theme, Motion & Unified Search (Interactive, LOOKS_STEP = 8)
            CoachStep(
                anchor = TourAnchor.SETTINGS_TAB,
                category = com.prism.music.trBi("설정 · 커스텀", "Settings & Custom"),
                icon = PrismIcons.Settings,
                title = com.prism.music.trBi("설정에서 테마 · 모션 · AI 커스텀하기", "Customize Theme, Motion & AI in Settings"),
                caption = tr(R.string.first_steps_looks),
                tips = listOf(
                    com.prism.music.trBi("설정 상단 검색창에 '분위기', '플로팅', '햅틱', '번역', '모션'을 입력하면 원하는 옵션을 바로 찾아요.", "Search 'mood', 'floating', 'haptic', 'translate', or 'motion' at the top of Settings."),
                    com.prism.music.trBi("원클릭 백업으로 커스텀 설정과 번역·분위기 캐시까지 안전하게 보관할 수 있어요.", "Back up all custom settings along with translation and mood caches in one file."),
                ),
                missionHint = com.prism.music.trBi("설정 탭을 눌러 테마·모션 설정으로 이동하면 첫걸음이 완료됩니다", "Tap Settings to open Theme & Colors and finish the tour"),
                done = { it.route == looksRoute || it.route == Routes.SETTINGS },
                prep = { s ->
                    TourSignals.dismissPlayerOverlays()
                    setPlayerOpen(false)
                    if (!settingsTabShown(s) && s.route != Routes.HOME) tab(Routes.HOME)
                },
                allowNextImmediately = false,
            ),
        )
    }

    /** The bar shows a Settings tab; without one, Home's profile picture is [TourAnchor.SETTINGS_TAB]. */
    fun settingsTabShown(s: TourState): Boolean = com.prism.music.data.prefs.NavTab.SETTINGS in s.settings.navTabs

    /** The first of [picks] Home actually shows: "Hide explicit" leaves explicit songs off its rows. */
    fun firstShown(mode: com.prism.music.data.prefs.ExplicitContent, picks: List<Song>): Song? =
        com.prism.music.data.ExplicitFilter.shown(mode, picks).firstOrNull()

    /** Home tells the first Quick pick while a coach tour runs (one line there). */
    @Composable
    fun QuickPick(song: Song?) {
        SideEffect { quickPick = song }
    }
}

const val FIRST_STEPS_CLOSING_TAG = "firstSteps:closing"
const val FIRST_STEPS_GUIDE_TAG = "firstSteps:guide"
const val FIRST_STEPS_DONE_TAG = "firstSteps:done"

/** The closing card after First steps: NOCT Obsidian wrap-up with quick entry to the full Guide or Home. */
@Composable
fun FirstStepsClosing(onGuide: () -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val scheme = MaterialTheme.colorScheme
    val shape = AppCorners.ExtraLargeShape
    val text = tr(R.string.first_steps_closing)
    Box(
        Modifier.fillMaxSize().background(Color(0xC809090B))
            .pointerInput(Unit) { detectTapGestures {} }
            .testTag(FIRST_STEPS_CLOSING_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp).widthIn(max = 396.dp).fillMaxWidth()
                .shadow(24.dp, shape)
                .clip(shape)
                .background(ObsidianColors.SurfaceLevel2)
                .obsidianSpecularStroke(shape, ObsidianStrokeTier.Level2)
                .padding(horizontal = 22.dp, vertical = 24.dp)
                .semantics { paneTitle = text },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PrismIcons.CheckCircle, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Text(
                com.prism.music.trBi("첫걸음 체험 완료!", "Interactive Tour Complete!"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = scheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(AppCorners.MediumShape)
                    .background(Color.White.copy(alpha = 0.05f))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), AppCorners.MediumShape)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                ClosingTipRow(PrismIcons.Spatial, com.prism.music.trBi("60종 라이카 광학 분위기 이펙트 & Spatial Masking", "60 Leica Optical Mood Effects & Spatial Masking"))
                ClosingTipRow(PrismIcons.Translate, com.prism.music.trBi("AI 가사·곡명 번역 · AI 곡 종합 해석", "AI Lyrics & Title Translation · Song Insights"))
                ClosingTipRow(PrismIcons.Lyrics, com.prism.music.trBi("NOCT 옵티컬 필 & 시네마 HUD 플로팅 가사", "NOCT Optical Pill & Cinema HUD Floating Lyrics"))
            }
            Spacer(Modifier.height(2.dp))
            PrismButton(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().testTag(FIRST_STEPS_DONE_TAG),
                shape = AppCorners.MediumShape,
            ) { Text(com.prism.music.trBi("음악 들으러 가기", "Start Listening")) }
            PrismTextButton(
                onClick = onGuide,
                modifier = Modifier.fillMaxWidth().testTag(FIRST_STEPS_GUIDE_TAG),
            ) { Text(tr(R.string.first_steps_open_guide), color = Color.White.copy(alpha = 0.85f)) }
        }
    }
}

@Composable
private fun ClosingTipRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = scheme.onSurface.copy(alpha = 0.92f))
    }
}
