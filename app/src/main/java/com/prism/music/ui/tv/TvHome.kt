package com.prism.music.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.MoodItem
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.data.model.quickPicks
import com.prism.music.data.model.speedDial
import com.prism.music.data.prefs.HomeSectionConfig
import com.prism.music.data.prefs.HomeSections
import com.prism.music.tr
import com.prism.music.ui.components.Artwork
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A screen's light behind everything (TV, 1.8.0): the cover's color glowing from the top corner into the background.
 * No blur and no motion (TVs before Android 12 can't blur, and slow ones stutter on moving backgrounds).
 */
fun Modifier.tvBackdrop(accent: Color?, base: Color): Modifier = drawBehind {
    drawRect(base)
    if (accent != null) drawRect(
        Brush.radialGradient(
            listOf(accent.copy(alpha = 0.42f), accent.copy(alpha = 0.12f), Color.Transparent),
            center = Offset(size.width * 0.18f, 0f), radius = size.width * 0.75f,
        ),
    )
}

/**
 * Home (TV): what's playing as a large hero at the top, then rows the remote moves through (Quick picks, Speed dial,
 * your mixes, recently played, YouTube's shelves). Focus opens on the hero's "Now playing" (or the first row's first
 * card when nothing plays); each row remembers its column.
 */
@Composable
fun TvHomeScreen(
    greeting: String,
    now: TvNow?,
    shelves: List<TvShelf>,
    onPlayPause: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenLyrics: () -> Unit,
    onItem: (row: Int, index: Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    banner: (@Composable () -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    /** Where the now-playing hero sits among [shelves] (0: on top, as it comes); -1: hidden (Customize Home). */
    heroAt: Int = 0,
    /** Customize Home, at the end of Home. */
    onCustomize: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val heroShown = now != null && heroAt >= 0
    val heroIndex = if (heroShown) heroAt.coerceIn(0, shelves.size) else -1
    // Search stands in while Home loads; if it had focus when the song or the rows come (it goes), focus goes to their
    // first item as on opening Home, not to the side navigation.
    val memory = LocalTvFocusMemory.current
    val screen = LocalTvScreen.current
    if ((heroShown || shelves.isNotEmpty()) && memory.lastFocused[screen] == "$TAG_HOME/search") {
        memory.lastFocused.remove(screen)
        memory.opening(screen)
    }
    // Rows run to the screen's edges (their cards grow when focused, and slide in from the edge); everything else keeps
    // the 48 dp margins.
    // Keys that stay with each row (and card) as Home refreshes, so what's on screen isn't redrawn for nothing.
    val rowKeys = remember(shelves) { occurrenceKeys(shelves.map { it.title }) }
    val list = rememberLazyListState()
    // The list's items above the rows: the banner, and the greeting or the hero on top.
    TvPrefetch(list, shelves, rowsBefore = (if (banner != null) 1 else 0) + (if (!heroShown || heroIndex == 0) 1 else 0))
    LazyColumn(
        modifier.fillMaxSize().testTag(TAG_HOME),
        state = list,
        contentPadding = PaddingValues(top = 27.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        if (banner != null) item { Box(Modifier.padding(horizontal = 48.dp)) { banner() } }
        // Focus opens on Home's first thing: the hero's "Now playing" when it's on top, else the first row's first card.
        val hero: @Composable () -> Unit = {
            Box(Modifier.padding(horizontal = 48.dp).testTag("$TAG_HOME/hero")) {
                if (now != null) TvNowHero(now, onPlayPause, onOpenPlayer, onOpenLyrics, entry = heroIndex == 0)
            }
        }
        if (!heroShown) item {
            Box(Modifier.padding(horizontal = 48.dp)) {
                Column {
                    Text(greeting, style = MaterialTheme.typography.displaySmall, color = scheme.onBackground)
                    // Nothing to show yet (offline, or Home still loading): Search, so focus is never nowhere.
                    if (shelves.isEmpty() && onSearch != null) {
                        Spacer(Modifier.height(24.dp))
                        TvButton(tr(R.string.search), onSearch, Modifier.tvItem("$TAG_HOME/search", entry = true), icon = PrismIcons.Search)
                    }
                }
            }
        }
        if (heroIndex == 0) item(key = HERO_ITEM) { hero() }
        shelves.forEachIndexed { r, shelf ->
            item(key = rowKeys[r]) {
                Column {
                    TvRowTitle(shelf.title, Modifier.padding(start = 48.dp).testTag("$TAG_HOME/title$r"))
                    LazyRow(
                        Modifier.rememberedFocus().testTag("$TAG_HOME/row$r"),
                        contentPadding = TvRowPadding,
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        itemsIndexed(shelf.items, key = { i, item -> item.id + "#" + i }) { i, item ->
                            val first = heroIndex != 0 && r == 0 && i == 0
                            TvCard(
                                item.art, item.title, item.subtitle, { onItem(r, i) },
                                modifier = Modifier.tvItem("$TAG_HOME/row$r/$i", entry = first),
                                round = item.kind == TvItem.Kind.ARTIST,
                            )
                        }
                    }
                }
            }
            if (heroIndex == r + 1) item(key = HERO_ITEM) { hero() }
        }
        // The way to Customize Home from Home itself: at its end, after the last row.
        if (onCustomize != null && (heroShown || shelves.isNotEmpty())) item {
            Box(Modifier.padding(horizontal = 48.dp)) {
                TvButton(tr(R.string.customize_home), onCustomize, Modifier.tvItem("$TAG_HOME/customize"), icon = PrismIcons.Customize)
            }
        }
    }
}

/** Home's hero: the playing song's cover, title, artist and progress, with play/pause, the player and its lyrics. */
@Composable
private fun TvNowHero(now: TvNow, onPlayPause: () -> Unit, onOpenPlayer: () -> Unit, onOpenLyrics: () -> Unit, entry: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(196.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(now.art, Modifier.size(196.dp), shape = RoundedCornerShape(14.dp), size = 544)
        Spacer(Modifier.width(32.dp))
        Column(Modifier.weight(1f)) {
            Text(tr(R.string.now_playing).uppercase(), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, brush = tvLight()))
            Spacer(Modifier.height(6.dp))
            Text(now.title, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(now.artist, style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(14.dp))
            TvProgress(now.fraction, now.played, now.total, Modifier.width(420.dp))
            Spacer(Modifier.height(10.dp))
            // Left from the hero's first button opens the side navigation (not the row of cards below; the cover beside
            // it can't take focus).
            val nav = LocalTvNavFocus.current
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                TvIconButton(
                    if (now.playing) PrismIcons.Pause else PrismIcons.Play,
                    tr(if (now.playing) R.string.widget_pause else R.string.widget_play), onPlayPause,
                    Modifier.focusProperties { if (nav != null) left = nav }.tvItem("$TAG_HOME/playpause"),
                )
                TvButton(tr(R.string.now_playing), onOpenPlayer, Modifier.tvItem("$TAG_HOME/player", entry = entry), icon = PrismIcons.PlayCircle, primary = true)
                if (now.hasLyrics) TvButton(tr(R.string.lyrics), onOpenLyrics, Modifier.tvItem("$TAG_HOME/lyrics"), icon = PrismIcons.Lyrics)
            }
        }
    }
}

/** The update banner on Home (TV): a new Prism is out; OK downloads and installs it (Android asks once to allow it). */
@Composable
fun TvUpdateBanner(version: String, onUpdate: () -> Unit, modifier: Modifier = Modifier, note: String? = null) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().tvGlass(TvShapes.card).padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr(R.string.tv_update_ready, version), style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            Text(note ?: tr(R.string.tv_update_note), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        TvButton(tr(R.string.update), onUpdate, Modifier.tvItem("$TAG_HOME/update"), icon = PrismIcons.Update, primary = true)
    }
}

const val TAG_HOME = "tv_home"
/** The hero's item key in Home's list (row keys are their titles, which never start with a space). */
private const val HERO_ITEM = " hero"

/** Keys from [titles], unique: a title that comes twice gets "#2" the second time. */
internal fun occurrenceKeys(titles: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return titles.map { t -> val n = seen.merge(t, 1, Int::plus) ?: 1; if (n == 1) t else "$t#$n" }
}

/** How many cards of a row ahead are fetched (a row's first screenful on a TV). */
private const val PREFETCH_CARDS = 8

/**
 * Fetches the next rows' pictures (at the size their cards draw them) as Home scrolls, so a row comes in with its
 * covers already there. [rowsBefore]: the list's items above the rows (the hero, a banner).
 */
@Composable
fun TvPrefetch(list: androidx.compose.foundation.lazy.LazyListState, shelves: List<TvShelf>, rowsBefore: Int) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { 132.dp.roundToPx() }
    LaunchedEffect(list, shelves) {
        val fetched = HashSet<Int>()
        androidx.compose.runtime.snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            val loader = coil3.SingletonImageLoader.get(context)
            for (r in (last - rowsBefore + 1)..(last - rowsBefore + 2)) {
                val shelf = shelves.getOrNull(r) ?: continue
                if (!fetched.add(r)) continue
                shelf.items.take(PREFETCH_CARDS).mapNotNull { it.art }.forEach { url ->
                    loader.enqueue(coil3.request.ImageRequest.Builder(context).data(com.prism.music.data.model.hiRes(url, 360)).size(px).build())
                }
            }
        }
    }
}

// ============================================================================ TvHomeEditor.kt

/** One row of Home in the editor: its name and whether it shows. */
data class TvHomeEditorRow(val key: String, val title: String, val shown: Boolean)

/**
 * Customize Home (TV, 1.8.0): Home's rows top to bottom, as they'll be. The D-pad moves between them; OK shows or hides
 * one; Move beside it (or OK held) picks it up, Up and Down carry it, OK (or Back) puts it down. "Back to default" is
 * Home as it comes. Each change is kept at once.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TvHomeEditorScreen(
    rows: List<TvHomeEditorRow>,
    moving: String?,
    onToggle: (String) -> Unit,
    onPickUp: (String) -> Unit,
    onStep: (String, Int) -> Unit,
    onPutDown: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    /** The row being carried, as the page keeps it: read when a key comes, so a key before the next frame still finds it. */
    movingState: androidx.compose.runtime.State<String?>? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    // The row focus opens on: the first as the page opened (not whichever is first after a move, which would take
    // focus from the row being carried).
    val firstKey = remember { rows.firstOrNull()?.key }
    // What the rows' keys act on is read when the key comes, not when the row was last drawn: on a slow TV a key can
    // come before a row is drawn again (the TV suite: Up on a row just picked up still moved focus, the row "not moving").
    val movingUpdated = rememberUpdatedState(moving)
    val movingNow = movingState ?: movingUpdated
    val stepNow = rememberUpdatedState(onStep)
    val pickUpNow = rememberUpdatedState(onPickUp)
    val putDownNow = rememberUpdatedState(onPutDown)
    val toggleNow = rememberUpdatedState(onToggle)
    // Focus coming into the page (as it opens, or handed on by Android when the page under it went) lands on the list's
    // first row, not on "Back to default" above it: the list is what the page is for.
    val firstRow = remember { FocusRequester() }
    // Until the remote is first pressed here: if focus was put on "Back to default" anyway (Android hands focus to the
    // page's top item when the page under it goes), it goes to the first row.
    var touched by remember { mutableStateOf(false) }
    var resetFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repeat(ENTRY_CHECKS) {
            kotlinx.coroutines.delay(ENTRY_CHECK_MS)
            if (!touched && resetFocused) runCatching { firstRow.requestFocus() }
        }
    }
    Column(
        modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp).testTag(TAG_HOME_EDITOR)
            .focusProperties { onEnter = { firstRow.requestFocus() } }.focusGroup()
            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) touched = true; false },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr(R.string.customize_home), style = MaterialTheme.typography.headlineMedium, color = scheme.onBackground)
                Spacer(Modifier.height(6.dp))
                val moved = rows.firstOrNull { it.key == moving }
                Text(
                    if (moved != null) tr(R.string.tv_home_moving, moved.title) else tr(R.string.tv_home_editor_how),
                    style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("$TAG_HOME_EDITOR/how"),
                )
            }
            Spacer(Modifier.width(24.dp))
            TvButton(tr(R.string.tv_home_back_to_default), onReset, Modifier.onFocusChanged { resetFocused = it.isFocused }.tvItem("$TAG_HOME_EDITOR/reset"), icon = PrismIcons.Undo)
        }
        Spacer(Modifier.height(20.dp))
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().rememberedFocus().testTag("$TAG_HOME_EDITOR/list"),
            state = list,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 27.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(rows, key = { it.key }) { r ->
                val isMoving = r.key == movingNow.value
                val bring = remember { BringIntoViewRequester() }
                val scope = rememberCoroutineScope()
                // A row being carried keeps focus where it was picked up (the row, or its Move button) as it goes from
                // place to place, and stays in view past the list's edge.
                val rowFocus = remember { FocusRequester() }
                val buttonFocus = remember { FocusRequester() }
                var onButton by remember { mutableStateOf(false) }
                var focused by remember { mutableStateOf(false) }
                LaunchedEffect(isMoving, rows.indexOf(r)) {
                    if (!isMoving) return@LaunchedEffect
                    runCatching { bring.bringIntoView() }
                    if (!focused) runCatching { (if (onButton) buttonFocus else rowFocus).requestFocus() }
                }
                Row(
                    Modifier.fillMaxWidth().bringIntoViewRequester(bring).onPreviewKeyEvent { e ->
                        val carried = r.key == movingNow.value
                        if (e.type == KeyEventType.KeyDown && (e.key == Key.DirectionUp || e.key == Key.DirectionDown)) android.util.Log.d(EDITOR_LOG, "key ${e.key} on ${r.key} moving=$carried")
                        if (!carried || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionUp -> { stepNow.value(r.key, -1); scope.launch { runCatching { bring.bringIntoView() } }; true }
                            Key.DirectionDown -> { stepNow.value(r.key, 1); scope.launch { runCatching { bring.bringIntoView() } }; true }
                            // Carried, it stays itself: Left and Right don't wander off to the other button.
                            Key.DirectionLeft, Key.DirectionRight -> true
                            else -> false
                        }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val click = { if (r.key == movingNow.value) putDownNow.value() else toggleNow.value(r.key) }
                    val hold = { if (r.key == movingNow.value) putDownNow.value() else pickUpNow.value(r.key) }
                    var held by remember { mutableStateOf(false) }
                    // A key-up whose key-down this row never had (OK let go on the page that opened the editor) is no press.
                    var pressed by remember { mutableStateOf(false) }
                    ListItem(
                        selected = isMoving,
                        onClick = click,
                        onLongClick = hold,
                        // OK pressed or held is read here, by how long the key has been down (a remote's repeats, or one
                        // key-down and its key-up apart), so a hold never also counts as a press when it's let go.
                        modifier = Modifier.weight(1f).onPreviewKeyEvent { e ->
                            if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                            val n = e.nativeKeyEvent
                            val long = n.eventTime - n.downTime >= HOLD_MS
                            when (e.type) {
                                KeyEventType.KeyDown -> { pressed = true; if (long && !held) { held = true; hold() } }
                                KeyEventType.KeyUp -> when {
                                    !pressed -> Unit
                                    held -> { held = false; pressed = false }
                                    long -> { pressed = false; hold() }
                                    else -> { pressed = false; click() }
                                }
                            }
                            true
                        }.then(if (r.key == rows.firstOrNull()?.key) Modifier.focusRequester(firstRow) else Modifier)
                            .focusRequester(rowFocus).onFocusChanged { if (it.isFocused) { onButton = false; focused = true } else if (!onButton) focused = false }
                            .tvItem("$TAG_HOME_EDITOR/row/${r.key}", entry = r.key == firstKey),
                        leadingContent = { Icon(if (isMoving) PrismIcons.SwapVertical else if (r.shown) PrismIcons.Visible else PrismIcons.Hidden, null, Modifier.size(22.dp)) },
                        headlineContent = { Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(tr(if (r.shown) R.string.shown else R.string.hidden), maxLines = 1) },
                        trailingContent = { Switch(checked = r.shown, onCheckedChange = null) },
                        colors = ListItemDefaults.colors(
                            containerColor = Color.Transparent, selectedContainerColor = TvGlassFill, selectedContentColor = scheme.onSurface,
                            focusedContainerColor = scheme.onSurface, focusedContentColor = scheme.surface,
                            focusedSelectedContainerColor = scheme.onSurface, focusedSelectedContentColor = scheme.surface,
                        ),
                        // As the settings' rows: Prism's soft corners, the split light round the focused one.
                        shape = ListItemDefaults.shape(TvShapes.card),
                        border = ListItemDefaults.border(focusedBorder = tvFocusBorder(TvShapes.card, TV_RING_THIN)),
                    )
                    Spacer(Modifier.width(8.dp))
                    TvIconButton(
                        if (isMoving) PrismIcons.Check else PrismIcons.SwapVertical,
                        if (isMoving) tr(R.string.done) else tr(R.string.tv_home_move, r.title),
                        hold,
                        Modifier.focusRequester(buttonFocus).onFocusChanged { if (it.isFocused) { onButton = true; focused = true } else if (onButton) focused = false }
                            .tvItem("$TAG_HOME_EDITOR/move/${r.key}"),
                        on = isMoving,
                    )
                }
            }
        }
    }
}

/** Customize Home's page: the TV's layout ([com.prism.music.data.prefs.TvPrefs.homeLayout]) and the phone's ([TvHomeLayout]'s file). */
@Composable
fun TvHomeEditorPage(nav: TvNav) {
    val c = LocalContainer.current
    val settings by c.settings.flow.collectAsState()
    val account = settings.accountEmail.ifBlank { settings.accountName }.takeIf { settings.isLoggedIn }
    val owner = settings.accountName.takeIf { it.isNotBlank() }
    // YouTube's shelves on Home now (this run's, else the copy kept on the TV): the rows there are to lay out.
    val shelves by produceState(TvHomeShelves.of(account, System.currentTimeMillis()).first, account) {
        if (value.isEmpty()) c.homeCache.read()?.let { value = it }
    }
    val titles = TvHomeTitles(tr(R.string.quick_picks), tr(R.string.section_speed_dial), tr(R.string.recently_played))
    // Every row the TV can have (empty ones too, so they can be turned on before they have anything in them).
    val natural = remember(shelves, owner, settings.home.layout) { tvHomeAvailable(shelves, owner, settings.home.layout, titles) }
    // The editor's own copies while it's open (the TV's layout: order and the hero; the phone's: which rows show), so
    // quick presses never act on a layout still being written.
    var localTv by remember { mutableStateOf<List<HomeSectionConfig>?>(null) }
    var localPhone by remember { mutableStateOf<List<HomeSectionConfig>?>(null) }
    val tvLayout = localTv ?: settings.tv.homeLayout
    val phoneLayout = localPhone ?: settings.home.layout
    val layout = TvHomeLayout.editable(tvLayout, natural, phoneLayout, settings.autoAddSections)
    val movingState = remember { mutableStateOf<String?>(null) }
    var moving by movingState
    // Rows turned on while the editor is open (Home hasn't shown them yet).
    val turnedOn = remember { mutableSetOf<String>() }
    fun keepTv(next: List<HomeSectionConfig>) { localTv = TvHomeLayout.saved(next); c.settings.setTvHomeLayout(localTv!!) }
    fun keepPhone(next: List<HomeSectionConfig>) { localPhone = next; c.settings.setHomeLayout(next) }
    BackHandler(enabled = moving != null) { moving = null }
    TvHomeEditorScreen(
        layout.map { TvHomeEditorRow(it.key, it.title, it.visible) },
        moving,
        onToggle = { key ->
            // As it is now, not as last drawn (see onStep).
            val phoneNow = localPhone ?: settings.home.layout
            val now = TvHomeLayout.editable(localTv ?: settings.tv.homeLayout, natural, phoneNow, settings.autoAddSections)
            val row = now.first { it.key == key }
            // The hero is the TV's own; the other rows are shown or hidden in the phone's Home layout too.
            if (key == TvHomeLayout.HERO) { if (!row.visible) turnedOn += key; keepTv(TvHomeLayout.toggled(now, key)) }
            else {
                if (!row.visible) turnedOn += key else turnedOn -= key
                keepPhone(layoutWithShown(phoneNow, key, row.title, !row.visible))
                // The order as it is now is the TV's from here on (the phone's layout may name the row in another place).
                keepTv(now)
            }
        },
        onPickUp = { android.util.Log.d(EDITOR_LOG, "pick up $it"); moving = it },
        // Each press carries the row past one row Home shows: rows hidden, empty or out of season now are passed on the way
        // (what Home showed last, plus rows turned on here; before Home has shown, every row turned on counts).
        onStep = { key, by ->
            // The layout as it is now (the last press may not be drawn yet on a slow TV), not as it was last drawn.
            val now = TvHomeLayout.editable(localTv ?: settings.tv.homeLayout, natural, localPhone ?: settings.home.layout, settings.autoAddSections)
            val home = TvHomeOnHome.keys
            val visible = now.filter { it.visible }.map { it.key }.toSet()
            val next = TvHomeLayout.movedPast(now, key, by) { k -> k in visible && (home.isEmpty() || k in home || k in turnedOn) }
            android.util.Log.d(EDITOR_LOG, "step $key by $by: ${now.indexOfFirst { it.key == key }} -> ${next.indexOfFirst { it.key == key }}")
            keepTv(next)
        },
        onPutDown = { android.util.Log.d(EDITOR_LOG, "put down $moving"); moving = null },
        movingState = movingState,
        onReset = {
            moving = null
            localTv = emptyList()
            c.settings.setTvHomeLayout(emptyList())
            keepPhone(TvHomeLayout.allShown(phoneLayout))
        },
    )
}

/**
 * Every row the TV's Home can have, titled as Home names them: the hero, every phone section the TV shows
 * ([TvHomeLayout.CATALOG]), the phone's own pins and rules, then YouTube's shelves on Home now ([shelves]).
 */
internal fun tvHomeAvailable(shelves: List<Shelf>, owner: String?, phone: List<HomeSectionConfig>, titles: TvHomeTitles): List<HomeSectionConfig> {
    val youtube = tvHomeRows(shelves, owner, emptyList(), emptyList(), titles).filter { it.key.startsWith(HomeSections.YT_PREFIX) }
    return TvHomeLayout.available(youtube.map { HomeSectionConfig(it.key, it.title) }, phone) { key ->
        when (key) {
            TvHomeLayout.HERO -> tr(R.string.now_playing)
            else -> tvRowTitle(phone, key)
        }
    }
}

const val TAG_HOME_EDITOR = "tv_home_editor"
/** Customize Home's moves in logcat (pick up, each step, put down), for a failure on a TV. */
private const val EDITOR_LOG = "PrismTvEditor"

/** How long OK is held to pick a row up (Android's own long press). */
private const val HOLD_MS = 500L
/** How long the editor watches, as it opens, for focus put on "Back to default" instead of the list (20 × 100 ms).
 */
private const val ENTRY_CHECKS = 20
private const val ENTRY_CHECK_MS = 100L

// ============================================================================ TvHomeLayout.kt

/*
 * The TV's Home and its layout (1.8.0; the owner: "You should be able to customize the homescreen", then "I do not see
 * things like Prism Music mixes or Quick picks etc. that match my phone app"). Every phone Home section a TV can show
 * is a row here, by the phone's own key ([TvHomeLayout.CATALOG], plus pinned items and rules, "pin:*" / "rule:*", and
 * YouTube's shelves), so one layout drives both:
 * - Which rows show: the phone's own Home layout ([com.prism.music.data.prefs.AppSettings.homeLayout]). A row it names
 *   shows or hides as it says (a row hidden on one is hidden on the other); a row it doesn't name shows only if the TV's
 *   Home always had it (the hero, Quick picks, Speed dial, Recently played, and YouTube's shelves while the phone adds
 *   them, `autoAddSections`). The TV's own now-playing hero is shown or hidden in the TV's layout
 *   ([com.prism.music.data.prefs.TvPrefs.homeLayout]).
 * - Their order: the TV's layout once the TV's editor has been used; before that the phone's order (a fresh TV mirrors
 *   the phone), with the rows the phone doesn't place after, in [TvHomeLayout.CATALOG]'s order, then YouTube's.
 * Rows with nothing in them (no plays yet for On repeat) leave themselves out.
 * Back to default: no TV layout, and the rows the TV's Home always had shown again.
 */

/** A TV row's key in the phone's Home layout (the TV's rows use the phone's keys; "yt:<title>" is the older form). */
fun phoneKeyOf(tvKey: String): String = when {
    tvKey.startsWith(HomeSections.YT_PREFIX) -> tvKey
    tvKey.startsWith("yt:") -> HomeSections.shelfKey(tvKey.removePrefix("yt:"))
    else -> tvKey
}

/** Whether [layout] hides the row [tvKey]. */
fun hiddenIn(layout: List<HomeSectionConfig>, tvKey: String): Boolean = layout.firstOrNull { it.key == phoneKeyOf(tvKey) }?.visible == false

/**
 * [rows] as [layout] arranges them: those it names, in its order, in the places those rows had; the others where they
 * were. Hidden rows are kept ([hiddenIn] tells them apart).
 */
fun <R> arrangeTvRows(rows: List<R>, layout: List<HomeSectionConfig>, key: (R) -> String): List<R> {
    val order = layout.withIndex().associate { (i, s) -> s.key to i }
    val named = rows.withIndex().filter { (_, r) -> phoneKeyOf(key(r)) in order }
    if (named.size < 2) return rows
    val sorted = named.map { it.value }.sortedBy { order.getValue(phoneKeyOf(key(it))) }
    val out = rows.toMutableList()
    named.forEachIndexed { n, (slot, _) -> out[slot] = sorted[n] }
    return out
}

/** [layout] with the row [tvKey] shown or hidden ([shown]); a row it doesn't name yet is added (after the others). */
fun layoutWithShown(layout: List<HomeSectionConfig>, tvKey: String, title: String, shown: Boolean): List<HomeSectionConfig> {
    val k = phoneKeyOf(tvKey)
    return if (layout.any { it.key == k }) layout.map { if (it.key == k) it.copy(visible = shown) else it }
    else layout + HomeSectionConfig(k, title, visible = shown)
}

/** [order] with the item at [from] moved [by] places (−1 up, +1 down), held within the list. */
fun <T> moved(order: List<T>, from: Int, by: Int): List<T> {
    if (from !in order.indices) return order
    val to = (from + by).coerceIn(0, order.lastIndex)
    if (to == from) return order
    return order.toMutableList().apply { add(to, removeAt(from)) }
}

/** The TV Home as laid out: its [rows] in order, and where the now-playing hero goes among them (-1: hidden). */
data class TvHomeArranged(val rows: List<TvHomeRow>, val heroAt: Int)

/**
 * The TV's own Home layout: a list of the phone's [HomeSectionConfig]s in the TV's order, with [HERO] for the
 * now-playing hero (its `visible` is the hero's; the other rows' are the phone layout's, see the file's note). A row the
 * layout doesn't know yet (a new shelf from YouTube) shows after the row it follows on Home.
 */
object TvHomeLayout {
    /** The TV's now-playing hero (the phone has no such section). */
    const val HERO = "tv:now_playing"

    /**
     * Every phone Home section the TV has a row for, in the order they come when the phone's layout doesn't place them.
     * Pinned items and rules ("pin:*", "rule:*") and YouTube's shelves come after. The phone's Moods & genres tiles open
     * their page on the TV too; nothing of the phone's Home is left out.
     */
    val CATALOG = listOf(
        HomeSections.REPLAY, HomeSections.GREETING, HomeSections.QUICK_PICKS, HomeSections.SEASONAL, HomeSections.SPEED_DIAL, HomeSections.MADE_FOR_YOU,
        HomeSections.NEW_RELEASES, HomeSections.ON_REPEAT, HomeSections.REPEAT_REWIND, HomeSections.FORGOTTEN, HomeSections.RECENT,
        HomeSections.LIKED, HomeSections.GENRES, HomeSections.MOODS, HomeSections.DOWNLOADS,
    )
    /** The rows Prism makes itself: the hero, then [CATALOG]. */
    val FIXED = listOf(HERO) + CATALOG
    /** Shown when the phone's layout doesn't name them: the rows the TV's Home always had. */
    val SHOWN_UNNAMED = setOf(HERO, KEY_PICKS, KEY_DIAL, KEY_RECENT)
    /** How many rows a layout keeps. */
    private const val MAX_KEPT = 80

    /** A section of the listener's own: a pinned album, playlist, artist or mix, or a rule over their listening. */
    fun isOwn(key: String) = key.startsWith(HomeSections.PIN_PREFIX) || key.startsWith("rule:")

    /** Whether [key] is one of the TV Home's kinds of row (not a phone-only section). */
    fun isTvRow(key: String) = key in FIXED || key.startsWith(HomeSections.YT_PREFIX) || isOwn(key)

    private fun heroShown(stored: List<HomeSectionConfig>) = stored.firstOrNull { it.key == HERO }?.visible != false

    /**
     * Whether the row [key] shows: the hero as the TV's [stored] layout says; the others as the [phone]'s layout says, and
     * when it doesn't name them, if the TV's Home always had them ([SHOWN_UNNAMED]; YouTube's shelves while the phone adds
     * them, [autoAdd]).
     */
    fun isShown(key: String, stored: List<HomeSectionConfig>, phone: List<HomeSectionConfig>, autoAdd: Boolean = true): Boolean {
        if (key == HERO) return heroShown(stored)
        phone.firstOrNull { it.key == phoneKeyOf(key) }?.let { return it.visible }
        return key in SHOWN_UNNAMED || (autoAdd && key.startsWith(HomeSections.YT_PREFIX))
    }

    /**
     * Home's own order of the rows there are ([rows], in [CATALOG]'s order then YouTube's, see [tvAllRows]): the hero,
     * then the ones the [phone]'s layout places in its order, then the rest as they came.
     */
    fun natural(rows: List<HomeSectionConfig>, phone: List<HomeSectionConfig>): List<HomeSectionConfig> {
        val byKey = rows.associateBy { it.key }
        val hero = byKey[HERO] ?: HomeSectionConfig(HERO, "")
        return (listOf(hero) + phone.mapNotNull { byKey[phoneKeyOf(it.key)] } + rows).distinctBy { it.key }
    }

    /** [rows] (from [tvAllRows]) as the TV's [stored] layout and the [phone]'s Home layout lay them out. */
    fun arrange(stored: List<HomeSectionConfig>, rows: List<TvHomeRow>, phone: List<HomeSectionConfig> = emptyList(), autoAdd: Boolean = true): TvHomeArranged {
        val natural = natural(rows.map { HomeSectionConfig(it.key, it.title) }, phone)
        val keys = (if (stored.isEmpty()) natural else merged(stored, natural)).map { it.key }
        val byKey = rows.groupBy { it.key }
        val out = ArrayList<TvHomeRow>()
        var heroAt = -1
        for (k in keys) {
            if (!isShown(k, stored, phone, autoAdd)) continue
            if (k == HERO) heroAt = out.size else byKey[k]?.let { out += it }
        }
        return TvHomeArranged(out, heroAt)
    }

    /**
     * [stored] with each row of [natural] it doesn't have put in after the row before it in [natural], so a new shelf
     * lands where Home would have put it; rows it has take [natural]'s title (YouTube may recase it).
     */
    fun merged(stored: List<HomeSectionConfig>, natural: List<HomeSectionConfig>): List<HomeSectionConfig> {
        val titles = natural.associate { it.key to it.title }
        val out = stored.distinctBy { it.key }.map { s -> titles[s.key]?.takeIf { it.isNotBlank() }?.let { s.copy(title = it) } ?: s }.toMutableList()
        for ((i, n) in natural.withIndex()) {
            if (out.any { it.key == n.key }) continue
            val before = (i - 1 downTo 0).map { natural[it].key }.firstOrNull { k -> out.any { it.key == k } }
            out.add(if (before == null) 0 else out.indexOfFirst { it.key == before } + 1, n.copy(visible = true))
        }
        return out
    }

    /**
     * The editor's list: every row the TV can have ([available]: the whole [CATALOG], the phone's own sections, YouTube's
     * shelves now), in the order Home shows them, each shown or hidden as Home has it. Empty rows are listed too, so
     * they can be turned on before they have anything in them.
     */
    fun editable(
        stored: List<HomeSectionConfig>, available: List<HomeSectionConfig>, phone: List<HomeSectionConfig> = emptyList(), autoAdd: Boolean = true,
    ): List<HomeSectionConfig> {
        val natural = natural(available, phone)
        val there = natural.map { it.key }.toSet()
        val base = if (stored.isEmpty()) natural else merged(stored, natural).filter { it.key in there }
        return base.map { it.copy(visible = isShown(it.key, stored, phone, autoAdd)) }
    }

    /**
     * Every row the TV can have, for the editor: the hero, [CATALOG], the [phone]'s pinned items and rules (by their
     * names there), then [youtube]'s shelves. [title] names the hero and [CATALOG]'s rows.
     */
    fun available(youtube: List<HomeSectionConfig>, phone: List<HomeSectionConfig>, title: (String) -> String): List<HomeSectionConfig> =
        (FIXED.map { HomeSectionConfig(it, title(it)) } + phone.filter { isOwn(it.key) }.map { HomeSectionConfig(it.key, it.name ?: it.title) } + youtube)
            .distinctBy { it.key }

    /** What the TV's layout keeps for the editor's [list]. */
    fun saved(list: List<HomeSectionConfig>): List<HomeSectionConfig> = list.distinctBy { it.key }.take(MAX_KEPT)

    /** [list] with [key] shown if it was hidden, hidden if it was shown. */
    fun toggled(list: List<HomeSectionConfig>, key: String): List<HomeSectionConfig> =
        list.map { if (it.key == key) it.copy(visible = !it.visible) else it }

    /**
     * [list] with [key] carried past [by] of the rows Home shows right now ([onHome]; up is negative), so each press of
     * Up or Down moves it on Home: the rows Home doesn't show (hidden, empty, out of season) are passed on the way, and
     * it stops at either end.
     */
    fun movedPast(list: List<HomeSectionConfig>, key: String, by: Int, onHome: (String) -> Boolean): List<HomeSectionConfig> {
        val from = list.indexOfFirst { it.key == key }
        if (from < 0 || by == 0) return list
        val rest = list.toMutableList().apply { removeAt(from) }
        val step = if (by < 0) -1 else 1
        var left = kotlin.math.abs(by)
        // Where it goes among the others (an index into [rest]), one row passed at a time.
        var at = from
        while (left > 0) {
            val next = if (step < 0) at - 1 else at
            if (next !in rest.indices) break
            at = if (step < 0) next else next + 1
            if (onHome(rest[next].key)) left--
        }
        // Going up it lands right before the last row it passed; going down, right after it.
        rest.add(at.coerceIn(0, rest.size), list[from])
        return rest
    }

    /** [list] with [key] moved [by] places (up is negative), stopping at either end. */
    fun moved(list: List<HomeSectionConfig>, key: String, by: Int): List<HomeSectionConfig> =
        com.prism.music.ui.tv.moved(list, list.indexOfFirst { it.key == key }, by)

    /**
     * The [phone]'s layout with the rows the TV's Home always had shown again (Back to default): Quick picks, Speed dial,
     * Recently played and YouTube's shelves. The other sections stay as the phone has them.
     */
    fun allShown(phone: List<HomeSectionConfig>): List<HomeSectionConfig> =
        phone.map { if (!it.visible && (it.key in SHOWN_UNNAMED || it.key.startsWith(HomeSections.YT_PREFIX))) it.copy(visible = true) else it }

    /** How many of the TV's rows a layout hides (Settings' line under Customize Home). */
    fun hiddenCount(stored: List<HomeSectionConfig>, phone: List<HomeSectionConfig>): Int =
        (if (heroShown(stored)) 0 else 1) + phone.count { !it.visible && isTvRow(it.key) }
}

// ============================================================================ TvHomeRows.kt

/** One of Home's rows on the TV, with the items behind its cards (what OK opens or plays). */
data class TvHomeRow(val key: String, val title: String, val items: List<BrowseItem>)

/** Most cards a TV row holds (more is a long walk with a remote). */
private const val ROW_SIZE = 20
/** The Speed dial row's size, as on the phone's Speed dial (#267). */
private const val DIAL_SIZE = 18

/**
 * Home's rows on the TV (1.8.0), in the phone's default order: Quick picks, Speed dial (YouTube's tiles, then your most
 * played), Recently played, then YouTube's other shelves as it sends them. Mood and genre tiles come in their own row
 * (Moods & genres, [tvMoodRow]), not in YouTube's shelves; empty rows are left out. The rows Prism makes from your own
 * music are [TvOwnRow]s (TvHomeSources).
 */
fun tvHomeRows(
    shelves: List<Shelf>,
    owner: String?,
    recent: List<Song>,
    mostPlayed: List<BrowseItem>,
    titles: TvHomeTitles,
): List<TvHomeRow> {
    val picks = shelves.quickPicks(owner)
    val dial = shelves.speedDial(owner)
    val rows = ArrayList<TvHomeRow>()
    picks?.items?.filterIsInstance<SongItem>()?.take(ROW_SIZE)?.takeIf { it.isNotEmpty() }?.let { rows += TvHomeRow(KEY_PICKS, titles.quickPicks, it) }
    val dialItems = (dial?.items.orEmpty().filter { it !is MoodItem } + mostPlayed).distinctBy { it.id }.take(DIAL_SIZE)
    if (dialItems.isNotEmpty()) rows += TvHomeRow(KEY_DIAL, titles.speedDial, dialItems)
    recent.distinctBy { it.id }.take(ROW_SIZE).map(::SongItem).takeIf { it.isNotEmpty() }?.let { rows += TvHomeRow(KEY_RECENT, titles.recent, it) }
    for (s in shelves) {
        if (s === picks || s === dial) continue
        val items = s.items.filter { it !is MoodItem }.take(ROW_SIZE)
        if (items.isNotEmpty()) rows += TvHomeRow(HomeSections.shelfKey(s.title), s.title, items)
    }
    return rows
}

/** The row titles Prism writes itself (translated). */
data class TvHomeTitles(val quickPicks: String, val speedDial: String, val recent: String)

/** The rows' keys are the phone's Home sections' (one layout's names on both). */
const val KEY_PICKS = HomeSections.QUICK_PICKS
const val KEY_DIAL = HomeSections.SPEED_DIAL
const val KEY_RECENT = HomeSections.RECENT

/** A card for [this]: an artist's is round, a mix or station is a mix, a music video is a video. */
fun BrowseItem.toTvItem(): TvItem = TvItem(
    id = id, title = title, subtitle = subtitle.takeIf { it.isNotBlank() }, art = thumbnail,
    kind = when (this) {
        is SongItem -> if (song.isVideo) TvItem.Kind.VIDEO else TvItem.Kind.SONG
        is AlbumItem -> TvItem.Kind.ALBUM
        is PlaylistItem -> if (isMix) TvItem.Kind.MIX else TvItem.Kind.PLAYLIST
        is ArtistItem -> TvItem.Kind.ARTIST
        else -> TvItem.Kind.PLAYLIST
    },
)

/**
 * A card's id that plays one of Prism's own lists (a mix, your liked songs, the year's top songs…) rather than opening
 * a YouTube page: [TvOwnRow.plays] holds the list.
 */
const val TV_PLAY = "tvplay:"

/** A list a card plays, under its name (the queue's source). */
data class TvPlayList(val title: String, val songs: List<Song>)

/** A row Prism makes from your own music, with the lists its cards play ([TV_PLAY] ids). */
data class TvOwnRow(val row: TvHomeRow, val plays: Map<String, TvPlayList> = emptyMap())

/** Songs as a row (each once, at most a row's worth); null when there are none. */
fun tvSongRow(key: String, title: String, songs: List<Song>): TvOwnRow? =
    songs.distinctBy { it.id }.take(ROW_SIZE).map(::SongItem).takeIf { it.isNotEmpty() }?.let { TvOwnRow(TvHomeRow(key, title, it)) }

/**
 * Made for you: Prism's own mixes (the time-of-day mix, the Daily Mixes, Release Radar, then the mixes from your music)
 * as cards that play them; a mix with no songs is left out.
 */
fun tvMixRow(title: String, mixes: List<com.prism.music.data.foryou.Mix>): TvOwnRow? {
    val shown = mixes.filter { it.songs.isNotEmpty() }.distinctBy { it.id }.take(ROW_SIZE)
    if (shown.isEmpty()) return null
    val items = shown.map { m -> PlaylistItem(TV_PLAY + "mix:" + m.id, m.title, m.subtitle, m.covers.firstOrNull(), isMix = true) }
    return TvOwnRow(TvHomeRow(HomeSections.MADE_FOR_YOU, title, items), shown.associate { m -> TV_PLAY + "mix:" + m.id to TvPlayList(m.title, m.songs) })
}

/**
 * The season's holiday mixes (1.8.0; "Thanksgiving" through November, "Holiday music" through December): each a card of
 * its own cover ([cover]: the picture HolidayCovers keeps), opening as the phone's do: the mix is made when it's
 * picked, not before (the card's id is [TV_PLAY] + "holiday:" + its id). Nothing outside its season ([mixes] empty).
 */
fun tvHolidayRow(
    title: String, mixes: List<com.prism.music.data.seasonal.HolidayMix>,
    name: (com.prism.music.data.seasonal.HolidayMix) -> String, blurb: (com.prism.music.data.seasonal.HolidayMix) -> String,
    cover: (com.prism.music.data.seasonal.HolidayMix) -> String?,
): TvOwnRow? = mixes.take(ROW_SIZE).map { m -> PlaylistItem(TV_HOLIDAY + m.id, name(m), blurb(m), cover(m), isMix = true) }
    .takeIf { it.isNotEmpty() }?.let { TvOwnRow(TvHomeRow(HomeSections.SEASONAL, title, it)) }

/** A holiday mix's card id: [TV_PLAY] + "holiday:" + the mix's id ("season:<key>"). */
const val TV_HOLIDAY = TV_PLAY + "holiday:"

/** New from your artists: the releases (newest first, as the store has them) as album cards. */
fun tvReleaseRow(title: String, releases: List<com.prism.music.data.db.ReleaseEntity>): TvOwnRow? =
    releases.take(15).map { r -> AlbumItem(r.id, r.title, "${r.kind} · ${r.artistName}", r.thumbnail, r.playlistId) }
        .takeIf { it.isNotEmpty() }?.let { TvOwnRow(TvHomeRow(HomeSections.NEW_RELEASES, title, it)) }

/** Moods & genres: YouTube's tiles that fit you best, each opening its page. */
fun tvMoodRow(title: String, moods: List<MoodItem>): TvOwnRow? =
    moods.take(12).takeIf { it.isNotEmpty() }?.let { TvOwnRow(TvHomeRow(HomeSections.MOODS, title, it)) }

/**
 * The Replay card on the TV: your year's time listened (OK plays the year's top songs) and your top song. Nothing until
 * there's [MIN_REPLAY_MS] of listening, as on the phone.
 */
fun tvReplayRow(title: String, msListened: Long, total: String, listened: String, topSongs: List<Song>, topSongLine: String?): TvOwnRow? {
    if (msListened < MIN_REPLAY_MS || topSongs.isEmpty()) return null
    val top = topSongs.first()
    val items = listOfNotNull(
        PlaylistItem(TV_PLAY + "replay", total, listened, top.thumbnail),
        topSongLine?.let { PlaylistItem(TV_PLAY + "replay:top", top.title, it, top.thumbnail) },
    )
    return TvOwnRow(
        TvHomeRow(HomeSections.REPLAY, title, items),
        mapOf(TV_PLAY + "replay" to TvPlayList(title, topSongs), TV_PLAY + "replay:top" to TvPlayList(top.title, listOf(top))),
    )
}

/** As the phone's Replay card: a year with less listening than this has no card. */
const val MIN_REPLAY_MS = 60_000L

/**
 * The shortcut tiles: your liked songs and downloads (each plays), your pinned playlists, and the albums you played
 * last (each opens). [likedTitle]/[downloadsTitle] with their counts as second lines.
 */
fun tvTilesRow(
    title: String,
    liked: TvPlayList?, likedLine: String,
    downloads: TvPlayList?, downloadsLine: String,
    pinned: List<BrowseItem>, recentAlbums: List<BrowseItem>,
): TvOwnRow? {
    val plays = LinkedHashMap<String, TvPlayList>()
    val items = ArrayList<BrowseItem>()
    liked?.takeIf { it.songs.isNotEmpty() }?.let { items += PlaylistItem(TV_PLAY + "liked", it.title, likedLine, it.songs.firstOrNull()?.thumbnail); plays[TV_PLAY + "liked"] = it }
    downloads?.takeIf { it.songs.isNotEmpty() }?.let { items += PlaylistItem(TV_PLAY + "downloads", it.title, downloadsLine, it.songs.firstOrNull()?.thumbnail); plays[TV_PLAY + "downloads"] = it }
    items += pinned
    items += recentAlbums
    val shown = items.distinctBy { it.id }.take(ROW_SIZE)
    return shown.takeIf { it.isNotEmpty() }?.let { TvOwnRow(TvHomeRow(HomeSections.GREETING, title, it), plays) }
}

/** Your top genres (from your liked songs): a card each, playing that genre's liked songs; [line] is its count. */
fun tvGenreRow(title: String, genres: List<Pair<String, List<Song>>>, line: (Int) -> String): TvOwnRow? {
    val shown = genres.filter { it.second.isNotEmpty() }.take(8)
    if (shown.isEmpty()) return null
    val items = shown.map { (g, songs) -> PlaylistItem(TV_PLAY + "genre:" + g, g, line(songs.size), songs.first().thumbnail) }
    return TvOwnRow(TvHomeRow(HomeSections.GENRES, title, items), shown.associate { (g, songs) -> TV_PLAY + "genre:" + g to TvPlayList(g, songs) })
}

/** [liked]'s songs by genre ([genreOf]: song id → genre), most songs first. */
fun tvTopGenres(liked: List<Song>, genreOf: Map<String, String>): List<Pair<String, List<Song>>> =
    liked.mapNotNull { s -> genreOf[s.id]?.let { it to s } }.groupBy({ it.first }, { it.second })
        .entries.sortedByDescending { it.value.size }.map { it.key to it.value }

/**
 * Every row Home has now, in Home's own order before any layout: [TvHomeLayout.CATALOG]'s, then your own sections
 * (pins and rules), then YouTube's shelves as it sent them.
 */
fun tvAllRows(rows: List<TvHomeRow>): List<TvHomeRow> = rows.sortedBy { r ->
    TvHomeLayout.CATALOG.indexOf(r.key).takeIf { it >= 0 } ?: if (TvHomeLayout.isOwn(r.key)) TvHomeLayout.CATALOG.size else TvHomeLayout.CATALOG.size + 1
}

// ============================================================================ TvModels.kt

/*
 * What Prism TV's screens show (1.8.0): plain values, filled from the shared engine by each screen's holder, so the
 * screens themselves are only drawing and focus (and are drawn with sample values for the design pages and tests).
 */

/** Something in a row: a song, an album, a playlist, a mix, an artist (round) or a music video (wide). */
data class TvItem(val id: String, val title: String, val subtitle: String?, val art: String?, val kind: Kind = Kind.ALBUM) {
    enum class Kind { SONG, ALBUM, PLAYLIST, MIX, ARTIST, VIDEO }
}

/** A row of [items] under its [title] (Quick picks, Your mixes, one of YouTube's shelves…). */
data class TvShelf(val title: String, val items: List<TvItem>)

/** One song in a list. */
data class TvSong(val id: String, val title: String, val artist: String, val length: String?, val art: String? = null)

/** The song playing, as the player and Home's hero show it. */
data class TvNow(
    val title: String,
    val artist: String,
    val album: String?,
    val art: String?,
    /** How far it is, 0–1, and the two times under the line. */
    val fraction: Float,
    val played: String,
    val total: String,
    val playing: Boolean,
    val liked: Boolean = false,
    val shuffle: Boolean = false,
    /** Media3's repeat mode: 0 off, 1 one, 2 all. */
    val repeat: Int = 0,
    val hasLyrics: Boolean = true,
    val hasVideo: Boolean = false,
    /** The song after this one, for the player's "Up next" line. */
    val next: String? = null,
)

/** Lyrics as the TV shows them: the lines, which one is sung now, and the playhead for the sung line's sweep. */
data class TvLyrics(val lines: List<LyricLine>, val current: Int, val positionMs: Long, val source: String?)

// ============================================================================ TvNowState.kt

/** How often the TV's progress line moves (it's a thin line seen from across the room: twice a second is smooth). */
private const val TICK_MS = 500L

/** A time as the player shows it: "3:41", "1:02:05". */
fun tvTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000).toInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** What the TV shows of [song] playing: everything the player and Home's hero need, worked out in one place. */
fun tvNow(
    song: Song,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    liked: Boolean,
    shuffle: Boolean,
    repeat: Int,
    hasVideo: Boolean,
    next: Song?,
): TvNow {
    val total = durationMs.takeIf { it > 0 } ?: (song.durationSec * 1000L)
    val fraction = if (total > 0) (positionMs.toFloat() / total).coerceIn(0f, 1f) else 0f
    return TvNow(
        title = song.title,
        artist = song.artistText,
        album = song.album?.title?.takeIf { it.isNotBlank() },
        art = song.thumbnail,
        fraction = fraction,
        played = tvTime(positionMs),
        total = if (song.isLive) "" else tvTime(total),
        playing = playing,
        liked = liked,
        shuffle = shuffle,
        repeat = repeat,
        // Every song can have lyrics; the lyrics screen says when none are found.
        hasLyrics = !song.isEpisode,
        hasVideo = hasVideo,
        next = next?.let { "${it.title} · ${it.artistText}" },
    )
}

/** The song playing now as [TvNow] (null when nothing is lined up), its progress moving while it's on screen. */
@Composable
fun rememberTvNow(c: AppContainer): TvNow? {
    val song by c.player.currentSong.collectAsState()
    val playing by c.player.isPlaying.collectAsState()
    val shuffle by c.player.shuffle.collectAsState()
    val repeat by c.player.repeatMode.collectAsState()
    val video by c.player.videoAvailable.collectAsState()
    val queue by c.player.queue.collectAsState()
    val upNext by c.player.upNext.collectAsState()
    val likedIds by c.library.likedIds.collectAsState()
    var position by remember { mutableLongStateOf(c.player.position) }
    var duration by remember { mutableLongStateOf(c.player.duration) }
    // A seek moves the line at once (paused too: the video's ← →, the remote's rewind and fast forward).
    val jumps by c.player.jumps.collectAsState()
    // Only while the screen is on view (stopped, nothing's watching it move).
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(song?.id, playing, lifecycle, jumps) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                position = c.player.position
                duration = c.player.duration
                if (!playing) break
                delay(TICK_MS)
            }
        }
    }
    val s = song ?: return null
    val next = upNext.firstOrNull()?.let { i -> queue.getOrNull(i)?.song }
    return tvNow(s, playing, position, duration, s.id in likedIds, shuffle, repeat, video, next)
}
