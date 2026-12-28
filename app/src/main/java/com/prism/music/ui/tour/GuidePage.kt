package com.prism.music.ui.tour

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.prism.music.BuildConfig
import com.prism.music.R
import com.prism.music.tr
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.Routes
import com.prism.music.ui.components.PrismButton
import com.prism.music.ui.components.PrismTextButton
import com.prism.music.ui.components.SearchField
import com.prism.music.ui.screens.settings.LinkRow
import com.prism.music.ui.screens.settings.SettingsPageId
import com.prism.music.ui.screens.settings.SettingsPageScaffold
import com.prism.music.ui.theme.AppCorners
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianFonts
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke

/*
 * The Guide (upgraded): interactive First Steps hero, searchable topics & cards across all 8 TourTopics, and
 * hands-on "Try it interactively" mini-tours across 7 core topics using live spotlight controls.
 */

object GuideTags {
    const val SEARCH = "guide:search"
    const val TOPIC = "guide:topic"
    const val NOTHING = "guide:nothing"
    const val FIRST_STEPS = "guide:firstSteps"
    const val SHOW_ME_HOW = "guide:showMeHow"
    const val CARD = "guide:card"
}

/** The topics whose name, line or cards hold [query] (all of them for a blank one), in the Guide's order. */
fun guideTopics(query: String): List<TourTopic> {
    val q = query.trim()
    if (q.isEmpty()) return TourTopic.entries
    return TourTopic.entries.filter { t ->
        (listOf(t.title, t.line) + t.cards.flatMap { listOf(it.title, it.body) + it.points }).any { it.contains(q, ignoreCase = true) }
    }
}

/**
 * The Guide's interactive "Show me how" mini-tours: short hands-on coach missions on real UI controls.
 * Every step uses `allowNextImmediately = false` so interacting with the highlighted control advances automatically.
 */
object GuideTours {
    private val play: CoachStep get() {
        var startSong: String? = null
        var startPlaying = false
        return CoachStep(
            anchor = TourAnchor.QUICK_PICK,
            category = com.prism.music.trBi("재생 체험", "Playback"),
            icon = PrismIcons.Play,
            title = com.prism.music.trBi("빠른 선곡 재생하기", "Start Playing a Track"),
            caption = tr(R.string.first_steps_play),
            missionHint = com.prism.music.trBi("강조된 곡을 눌러 재생을 시작해 보세요", "Tap the highlighted track to start playing"),
            done = { s ->
                if (!s.playing) startPlaying = false
                s.playing && s.song != null && (s.song.id != startSong || !startPlaying)
            },
            prep = { s ->
                startSong = s.song?.id
                startPlaying = s.playing
                TourSignals.dismissPlayerOverlays()
                setPlayerOpen(false)
                tab(Routes.HOME)
            },
        )
    }

    private val player get() = CoachStep(
        anchor = TourAnchor.MINI_PLAYER,
        category = com.prism.music.trBi("플레이어", "Player"),
        icon = PrismIcons.PlayCircle,
        title = com.prism.music.trBi("전체 플레이어 열기", "Open the Full Player"),
        caption = tr(R.string.first_steps_player),
        missionHint = com.prism.music.trBi("미니플레이어를 탭해 전체 화면을 열어 보세요", "Tap the mini player to expand"),
        done = { it.playerOpen },
        prep = {
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(false)
        },
    )

    private val queue get() = CoachStep(
        anchor = TourAnchor.PLAYER_QUEUE,
        category = com.prism.music.trBi("대기열", "Up Next"),
        icon = PrismIcons.Queue,
        title = com.prism.music.trBi("재생목록(대기열) 확인하기", "Open Up Next Queue"),
        caption = com.prism.music.trBi("다음에 재생될 곡을 확인하고 순서를 자유롭게 바꿀 수 있어요.", "Inspect upcoming tracks and reorder your queue anytime."),
        missionHint = com.prism.music.trBi("하단 재생목록 버튼을 눌러 대기열을 열어 보세요", "Tap the Queue button to open Up Next"),
        done = { it.queueOpen },
        prep = {
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(true)
        },
    )

    private val lyrics get() = CoachStep(
        anchor = TourAnchor.PLAYER_LYRICS,
        category = com.prism.music.trBi("가사 · 번역", "Lyrics"),
        icon = PrismIcons.Lyrics,
        title = com.prism.music.trBi("실시간 가사 열기", "Open Synced Lyrics"),
        caption = tr(R.string.first_steps_lyrics),
        missionHint = com.prism.music.trBi("가사 버튼을 눌러 싱크 가사와 번역을 확인해 보세요", "Tap the Lyrics button to open synced lyrics"),
        done = { it.lyricsOpen },
        passOver = { it.playerOpen && it.songHasLyrics == false },
        prep = {
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(true)
        },
    )

    private val like: CoachStep get() {
        var likedSong: String? = null
        var likedBefore = false
        return CoachStep(
            anchor = TourAnchor.PLAYER_LIKE,
            category = com.prism.music.trBi("보관함", "Library"),
            icon = PrismIcons.Heart,
            title = com.prism.music.trBi("좋아요 곡으로 저장하기", "Like a Song"),
            caption = tr(R.string.first_steps_like),
            missionHint = com.prism.music.trBi("하트 버튼을 눌러 좋아요에 저장해 보세요", "Tap the heart button to save this track"),
            done = { s ->
                s.song != null && (s.songLiked != likedBefore || (s.songLiked && s.song.id != likedSong))
            },
            prep = { s ->
                TourSignals.dismissPlayerOverlays()
                likedSong = s.song?.id
                likedBefore = s.songLiked
                setPlayerOpen(true)
            },
        )
    }

    private val libraryTab get() = CoachStep(
        anchor = TourAnchor.LIBRARY_TAB,
        category = com.prism.music.trBi("보관함", "Library"),
        icon = PrismIcons.Library,
        title = com.prism.music.trBi("보관함 탭 열기", "Open Your Library"),
        caption = tr(R.string.guide_how_library),
        missionHint = com.prism.music.trBi("하단 보관함 탭을 눌러 내 음악을 확인해 보세요", "Tap the Library tab to view your collection"),
        done = { it.route == Routes.LIBRARY },
        prep = {
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(false)
        },
    )

    private val searchTab get() = CoachStep(
        anchor = TourAnchor.SEARCH_TAB,
        category = com.prism.music.trBi("탐색 · 검색", "Search"),
        icon = PrismIcons.Search,
        title = com.prism.music.trBi("검색 & 음악 인식 열기", "Open Search & Recognition"),
        caption = com.prism.music.trBi("곡·아티스트·가사 구절 검색과 주변 음악 인식을 한곳에서 사용할 수 있어요.", "Search tracks, artists, and lyrics—or identify songs playing around you."),
        missionHint = com.prism.music.trBi("검색 탭을 눌러 검색 화면을 열어 보세요", "Tap the Search tab to explore"),
        done = { it.route == Routes.SEARCH },
        prep = {
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(false)
        },
    )

    private val playerMore get() = CoachStep(
        anchor = TourAnchor.PLAYER_MORE,
        category = com.prism.music.trBi("사운드 · 옵션", "Sound & Effects"),
        icon = PrismIcons.Equalizer,
        title = com.prism.music.trBi("플레이어 옵션에서 사운드·효과 제어", "Open Player Sound & Effects Menu"),
        caption = com.prism.music.trBi("⋯ 메뉴에서 서브우퍼 저음 햅틱, 비주얼라이저, 5종 광학 대기 이펙트(자동 매칭)와 AI 분석을 바로 조절해요.", "Adjust subwoofer haptics, visualizer, 5 optical atmospheres (auto-match), and AI insights from the ⋯ menu."),
        missionHint = com.prism.music.trBi("곡 제목 옆 ⋯ 버튼을 눌러 옵션 시트를 열어 보세요", "Tap ⋯ next to the track title to open options"),
        done = { it.playerOptionsOpen },
        prep = {
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(true)
        },
    )

    private val crossfade get() = CoachStep(
        anchor = TourAnchor.CROSSFADE,
        category = com.prism.music.trBi("재생 · 사운드", "Playback & Sound"),
        icon = PrismIcons.Equalizer,
        title = com.prism.music.trBi("크로스페이드 & 오디오 설정", "Crossfade & Audio Controls"),
        caption = com.prism.music.trBi("곡과 곡 사이를 매끄럽게 이어주는 크로스페이드 옵션을 직접 눌러 확인해 보세요.", "Try toggling Crossfade to blend smoothly between songs."),
        missionHint = com.prism.music.trBi("강조된 크로스페이드 항목을 탭해 확인해 보세요", "Tap the highlighted Crossfade control"),
        done = { false },
        prep = {
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(false)
            go(Routes.settings("sound"))
        },
    )

    private val looks get() = CoachStep(
        anchor = TourAnchor.SETTINGS_TAB,
        category = com.prism.music.trBi("테마 · 모션", "Theme & Motion"),
        icon = PrismIcons.Palette,
        title = com.prism.music.trBi("테마 · 색상 · 모션 열기", "Open Theme, Colors & Motion"),
        caption = tr(R.string.first_steps_looks),
        missionHint = com.prism.music.trBi("설정 탭을 눌러 테마 및 색상 페이지로 이동해 보세요", "Tap Settings to customize NOCT's look and motion"),
        done = { isSettings(it.route) },
        prep = { s ->
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(false)
            if (!FirstSteps.settingsTabShown(s) && s.route != Routes.HOME) tab(Routes.HOME)
        },
    )

    private val replayTab get() = CoachStep(
        anchor = TourAnchor.REPLAY_TAB,
        category = com.prism.music.trBi("감상 통계", "Replay"),
        icon = PrismIcons.Stats,
        title = com.prism.music.trBi("Replay 감상 리포트 열기", "Open Your Replay Stats"),
        caption = com.prism.music.trBi("내가 가장 많이 들은 아티스트·곡·장르와 월간 감상 흐름을 시각적으로 확인할 수 있어요.", "See your top artists, tracks, genres, and listening milestones over time."),
        missionHint = com.prism.music.trBi("Replay 탭을 눌러 감상 통계를 확인해 보세요", "Tap the Replay tab to view your stats"),
        done = { it.route == Routes.REPLAY },
        prep = {
            TourSignals.dismissPlayerOverlays()
            setPlayerOpen(false)
        },
    )

    /** Settings, its first page or any page of it. */
    internal fun isSettings(route: String?) = route == Routes.SETTINGS || route?.startsWith("settings/") == true

    /** The topics that have an interactive hands-on mini-tour. */
    val topics: Set<TourTopic> = setOf(
        TourTopic.PLAYING,
        TourTopic.LYRICS,
        TourTopic.LIBRARY,
        TourTopic.FINDING,
        TourTopic.SOUND,
        TourTopic.LOOKS,
        TourTopic.REPLAY,
    )

    /** [topic]'s interactive steps, empty for a topic without a live tour. */
    fun of(topic: TourTopic): List<CoachStep> = when (topic) {
        TourTopic.PLAYING -> listOf(play, player, queue)
        TourTopic.LYRICS -> listOf(lyrics)
        TourTopic.LIBRARY -> listOf(like, libraryTab)
        TourTopic.FINDING -> listOf(searchTab)
        TourTopic.SOUND -> listOf(playerMore, crossfade)
        TourTopic.LOOKS -> listOf(looks)
        TourTopic.REPLAY -> listOf(replayTab)
        TourTopic.DEVICES -> emptyList()
    }

    /** Where a finished tour leaves the person. */
    fun after(topic: TourTopic): String? = when (topic) {
        TourTopic.LOOKS -> Routes.settings(SettingsPageId.THEME_COLORS.key)
        else -> null
    }

    /** Runs [topic]'s tour; [go] opens where it leaves off. */
    fun start(topic: TourTopic, go: (String) -> Unit): CoachRun? =
        Coach.start(of(topic)) { end -> if (end == CoachEnd.FINISHED) after(topic)?.let(go) }
}

/**
 * Settings → Backup & about → Guide. [onFirstSteps] starts interactive First steps again; without it the hero isn't
 * shown.
 */
@Composable
fun GuideScreen(
    bottomPadding: Dp,
    onFirstSteps: (() -> Unit)? = null,
    onWhatsNew: (() -> Unit)? = null,
) {
    val nav = LocalNavigator.current
    GuideContent(
        bottomPadding = bottomPadding,
        onFirstSteps = onFirstSteps,
        onTopic = { nav.go(Routes.guideTopic(it.name.lowercase())) },
        onShowMe = { nav.go(it) },
        onWhatsNew = onWhatsNew,
    )
}

/** Cards across all topics matching [query], newest first. */
internal fun guideMatchingCards(query: String): List<Pair<TourTopic, TourStep>> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    return TourTopic.entries.flatMap { topic ->
        topic.cards.filter { card ->
            (listOf(topic.title, card.title, card.body) + card.points).any { it.contains(q, ignoreCase = true) }
        }.map { topic to it }
    }
}

/** The Guide's page: Interactive First Steps hero, search line, topics with interactive badges, quick gestures, and matching cards. */
@Composable
fun GuideContent(
    bottomPadding: Dp,
    onFirstSteps: (() -> Unit)?,
    onTopic: (TourTopic) -> Unit,
    onShowMe: (String) -> Unit = {},
    onWhatsNew: (() -> Unit)? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val topics = remember(query) { guideTopics(query) }
    val matchingCards = remember(query) { guideMatchingCards(query) }
    SettingsPageScaffold(tr(R.string.guide), bottomPadding) {
        if (onFirstSteps != null && query.isBlank()) item("guide:first") {
            InteractiveOfferCard(
                badge = com.prism.music.trBi("${FirstSteps.COUNT}단계 직접 체험", "${FirstSteps.COUNT}-Step Interactive"),
                icon = PrismIcons.Touch,
                title = com.prism.music.trBi("직접 눌러보며 익히는 첫걸음", "Hands-On First Steps"),
                line = com.prism.music.trBi(
                    "강조된 실제 버튼을 눌러 기능을 체험하면 자동으로 다음 단계로 넘어갑니다.",
                    "Try real buttons hands-on—each step advances automatically as you explore.",
                ),
                button = com.prism.music.trBi("체험 시작", "Start"),
                tag = GuideTags.FIRST_STEPS,
                onClick = onFirstSteps,
            )
        }
        if (onWhatsNew != null && query.isBlank()) {
            group(null, key = "guide:whatsNewGroup") {
                LinkRow(
                    com.prism.music.trBi("NOCT 2.0 새로운 기능 다시 보기", "Replay NOCT 2.0 Highlights"),
                    value = "v${BuildConfig.VERSION_NAME}",
                    info = com.prism.music.trBi(
                        "NOCT 2.0의 핵심 디자인·AI·광학 변경 사항 카드를 다시 확인합니다.",
                        "Revisit the flagship NOCT 2.0 design, AI, and optical feature cards.",
                    ),
                    icon = PrismIcons.Spatial,
                    onClick = onWhatsNew,
                )
            }
        }
        item("guide:search") {
            SearchField(query, tr(R.string.guide_search_hint), { query = it }, Modifier.padding(bottom = 14.dp).testTag(GuideTags.SEARCH))
        }
        if (topics.isEmpty() && matchingCards.isEmpty()) {
            item("guide:nothing") {
                Text(
                    tr(R.string.guide_nothing_found), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag(GuideTags.NOTHING),
                    style = MaterialTheme.typography.bodyMedium, color = ObsidianColors.TextSecondary,
                )
            }
        } else {
            if (topics.isNotEmpty()) {
                group(if (query.isNotBlank()) com.prism.music.trBi("일치하는 주제", "Matching topics") else null, key = "guide:topics") {
                    for (t in topics) {
                        val count = t.cards.size
                        val interactiveTag = if (t in GuideTours.topics) {
                            " · " + com.prism.music.trBi("직접 해보기", "Interactive")
                        } else ""
                        LinkRow(
                            t.title,
                            Modifier.testTag(GuideTags.TOPIC),
                            value = "${t.line} · ${com.prism.music.trBi("%d개 안내", "%d guides", count)}$interactiveTag",
                            icon = t.icon,
                        ) { onTopic(t) }
                    }
                }
            }
            if (query.isBlank()) {
                item("guide:gestures") {
                    QuickGesturesCard()
                }
            }
            if (matchingCards.isNotEmpty()) {
                item("guide:matches:header") {
                    Text(
                        com.prism.music.trBi("검색된 안내 카드 (%d)", "Matching guides (%d)", matchingCards.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = ObsidianColors.TextSecondary,
                        modifier = Modifier.padding(start = 8.dp, top = 6.dp, bottom = 8.dp),
                    )
                }
                matchingCards.forEachIndexed { idx, (topic, card) ->
                    item("guide:match:$idx") { GuideCard(card, onShowMe, topicLabel = topic.title) }
                }
            }
        }
    }
}

/** Compact NOCT 2.0 quick-gesture reference card rendered on Obsidian Level 1 glass. */
@Composable
private fun QuickGesturesCard() {
    val shape = LocalUi.current.shape(20.dp)
    val items = listOf(
        "SWIPE" to com.prism.music.trBi("앨범 커버 좌우 스와이프로 이전 / 다음 곡 이동", "Swipe left/right on cover to skip tracks"),
        "2× TAP" to com.prism.music.trBi("커버 좌우 두 번 탭으로 10초 앞뒤 탐색", "Double-tap cover sides to seek ±10s"),
        "TAP LINE" to com.prism.music.trBi("실시간 가사 줄을 탭해 해당 시점으로 즉시 이동", "Tap any synced lyric line to jump there"),
        "1-TAP / HOLD" to com.prism.music.trBi("플로팅 가사: 1탭 미니 HUD · 길게 눌러 앱 열기", "Floating lyrics: 1-tap mini HUD, long-press open app"),
        "TOP DOCK" to com.prism.music.trBi("플로팅 가사를 상단 끝으로 끌어 펀치홀 옆에 도킹", "Drag floating lyrics to top edge to dock by punch-hole"),
    )
    Column(
        Modifier
            .padding(top = 6.dp, bottom = 14.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(ObsidianColors.SurfaceLevel1)
            .obsidianSpecularStroke(shape, ObsidianStrokeTier.Level1)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            com.prism.music.trBi("빠른 제스처 & 단축 팁", "Quick Gestures & Tips"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = ObsidianColors.TextPrimary,
            modifier = Modifier.semantics { heading() },
        )
        items.forEach { (keyLabel, description) ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .clip(AppCorners.SmallShape)
                        .background(ObsidianColors.SurfaceLevel2)
                        .border(0.75.dp, Color.White.copy(alpha = 0.10f), AppCorners.SmallShape)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        keyLabel,
                        fontFamily = ObsidianFonts.TechnicalMono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.05.em,
                        color = ObsidianColors.TextPrimary,
                    )
                }
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = ObsidianColors.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** One of the Guide's topics, by its name in lower case (an unknown one shows nothing). */
@Composable
fun GuideTopicScreen(bottomPadding: Dp, name: String?) {
    val topic = TourTopic.entries.firstOrNull { it.name.lowercase() == name } ?: return
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val tv = remember { com.prism.music.ui.tv.TvDevice.isTv(context) }
    GuideTopicContent(
        bottomPadding, topic,
        onShowMeHow = if (tv || topic !in GuideTours.topics) null else ({ GuideTours.start(topic) { nav.go(it) } }),
        onShowMe = { nav.go(it) },
    )
}

/** A topic's page: its interactive "Show me how" launcher, then its cards, newest first. */
@Composable
fun GuideTopicContent(bottomPadding: Dp, topic: TourTopic, onShowMeHow: (() -> Unit)?, onShowMe: (String) -> Unit) {
    val cards = remember(topic) { topic.cards }
    val stepCount = remember(topic) { GuideTours.of(topic).size }
    SettingsPageScaffold(topic.title, bottomPadding) {
        if (onShowMeHow != null) item("guide:how") {
            InteractiveOfferCard(
                badge = com.prism.music.trBi("${stepCount}단계 직접 체험", "$stepCount-Step Live Walkthrough"),
                icon = PrismIcons.Touch,
                title = tr(R.string.guide_show_me_how),
                line = tr(R.string.guide_show_me_how_line),
                button = tr(R.string.start),
                tag = GuideTags.SHOW_ME_HOW,
                onClick = onShowMeHow,
            )
        }
        cards.forEachIndexed { i, card -> item("guide:card:$i") { GuideCard(card, onShowMe) } }
    }
}

/** Obsidian glass interactive offer card (First steps & per-topic Show me how). */
@Composable
private fun InteractiveOfferCard(
    badge: String,
    icon: ImageVector,
    title: String,
    line: String,
    button: String,
    tag: String,
    onClick: () -> Unit,
) {
    val shape = LocalUi.current.shape(20.dp)
    Column(
        Modifier
            .padding(bottom = 14.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(ObsidianColors.SurfaceLevel2)
            .obsidianSpecularStroke(shape, ObsidianStrokeTier.Level2)
            .padding(horizontal = 16.dp, vertical = 15.dp)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(13.dp))
            Text(
                badge,
                style = MaterialTheme.typography.labelSmall,
                color = ObsidianColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ObsidianColors.TextPrimary,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ObsidianColors.TextSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            PrismButton(onClick = onClick, shape = AppCorners.Pill) { Text(button) }
        }
    }
}

/** One tour card as the Guide shows it: Obsidian surface, icon, title, release label, points, and Show me. */
@Composable
internal fun GuideCard(step: TourStep, onShowMe: (String) -> Unit, topicLabel: String? = null) {
    val shape = LocalUi.current.shape(20.dp)
    Column(
        Modifier
            .padding(bottom = 12.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(ObsidianColors.SurfaceLevel1)
            .obsidianSpecularStroke(shape, ObsidianStrokeTier.Level1)
            .padding(16.dp)
            .testTag(GuideTags.CARD),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(step.icon, null, tint = ObsidianColors.TextPrimary, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    step.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ObsidianColors.TextPrimary,
                    modifier = Modifier.semantics { heading() },
                )
                val meta = listOfNotNull(
                    topicLabel,
                    Tour.versionNames[step.since]?.let { tr(R.string.guide_since, it) },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        meta,
                        fontFamily = ObsidianFonts.TechnicalMono,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            letterSpacing = 0.03.em,
                            fontFeatureSettings = "tnum",
                        ),
                        color = ObsidianColors.TextSecondary,
                    )
                }
            }
        }
        Text(step.body, style = MaterialTheme.typography.bodyMedium, color = ObsidianColors.TextPrimary.copy(alpha = 0.94f))
        step.points.forEach { p ->
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.30f)),
                )
                Spacer(Modifier.width(11.dp))
                Text(p, style = MaterialTheme.typography.bodyMedium, color = ObsidianColors.TextSecondary)
            }
        }
        step.showMe?.let { route ->
            PrismTextButton(onClick = { onShowMe(route) }) {
                Text(tr(R.string.show_me), color = ObsidianColors.TextPrimary.copy(alpha = 0.90f))
            }
        }
    }
}
