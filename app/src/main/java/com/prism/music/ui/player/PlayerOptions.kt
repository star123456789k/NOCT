package com.prism.music.ui.player

import com.prism.music.R
import com.prism.music.data.prefs.CanvasPrefs
import com.prism.music.tr
import com.prism.music.ui.theme.PrismIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import com.prism.music.custom.LiquidCapsuleMotion
import com.prism.music.custom.chromaticPrismOverlay
import com.prism.music.custom.liquidCapsuleContainer
import com.prism.music.custom.liquidCapsuleSlot
import com.prism.music.custom.liquidSlidingCapsule
import com.prism.music.custom.prismCapsuleTravelDispersion
import com.prism.music.custom.rememberLiquidCapsuleState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.custom.CustomLiquidGlass.extendedGlassRim
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.MenuAction
import com.prism.music.data.prefs.MenuGroup
import com.prism.music.data.prefs.PerformancePart
import com.prism.music.data.prefs.PlayerButton
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.data.prefs.episodeMenuFromPlayer
import com.prism.music.data.prefs.menuFolds
import com.prism.music.data.prefs.menuFromPlayer
import com.prism.music.data.prefs.menuLayout
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.Routes
import com.prism.music.ui.components.ActionGroup
import com.prism.music.data.shown
import com.prism.music.ui.components.ActionHeader
import com.prism.music.ui.components.ActionItem
import com.prism.music.ui.components.ActionSheet
import com.prism.music.ui.components.Eyebrow
import com.prism.music.ui.components.PlaylistPicker
import com.prism.music.ui.components.QuickActions
import com.prism.music.ui.components.SheetIconButton
import com.prism.music.ui.components.pane
import com.prism.music.ui.components.runAction
import com.prism.music.ui.components.shareTarget
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalUi
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The player's ⋯ menu, in the app's frosted look (the song's cover as frosted glass): like and share up top, four quick
 * tiles, then This song, Lyrics, Playing and Help (1.8.0). What the listener hid with "Edit this menu" folds under "More"
 * at the end, never gone; "Player settings" and "Edit this menu" always stay. What the player's hidden parts did (its
 * lyrics and queue buttons, previous / next…) shows under Playing, so hiding a part never takes a feature away.
 */
@Composable
fun PlayerOptionsSheet(
    song: Song,
    hasCanvas: Boolean,
    statsShown: Boolean,
    hasNext: Boolean,
    onLyricsSource: () -> Unit,
    onLyricsTiming: () -> Unit,
    onRedownloadLyrics: () -> Unit,
    onToggleStats: () -> Unit,
    onSleepTimer: () -> Unit,
    onCollapse: () -> Unit,
    /** Speed & pitch for songs (1.7.8, R12). */
    onSpeedPitch: () -> Unit = {},
    /** The lyrics have lines in a script other than Latin letters: romanizing them is offered. */
    romanizable: Boolean = false,
    onSing: () -> Unit = {},
    // What the player's hidden parts did (1.8.0).
    onOpenLyrics: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    videoMode: Boolean = false,
    videoAvailable: Boolean = false,
    onVideoMode: (Boolean) -> Unit = {},
    onButton: (PlayerButton) -> Unit = {},
    /** 1.8.6: the loop from the song's music video the player shows now, if that is what it shows. */
    shownClip: com.prism.music.data.canvas.VideoClip? = null,
    onDismiss: () -> Unit,
) {
    val c = LocalContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val liked by c.library.likedIds.collectAsState()
    val downloads by c.downloadState.collectAsState()
    val videos by c.videoState.collectAsState()
    // The song's two Canvas switches: its animated cover off ([hidden]), its loop from the music video off ([hiddenLoops]).
    val hidden by c.canvas.hidden.collectAsState()
    val hiddenLoops by c.canvas.hiddenLoops.collectAsState()
    val hiddenSpotify by c.canvas.hiddenSpotify.collectAsState()
    val saved by c.canvas.saved.collectAsState()
    val sleepAt by c.player.sleepAt.collectAsState()
    val sleepEnd by c.player.sleepEndOfSong.collectAsState()
    val together by c.together.state.collectAsState()
    val disliked by c.library.dislikedIds.collectAsState()
    var pickPlaylist by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    // 1.8.6 Canvas for this song: its row (a loop from the video, the listener's "Use:"), and the two sheets it opens.
    val clipChanges by c.canvasClips.changes.collectAsState()
    val clipRow by androidx.compose.runtime.produceState<com.prism.music.data.db.CanvasClipEntity?>(null, song.id, clipChanges) { value = c.canvasClips.row(song.id) }
    var canvasParts by remember { mutableStateOf(false) }
    var canvasUse by remember { mutableStateOf(false) }
    var canvasVideos by remember { mutableStateOf(false) }

    var outputs by remember { mutableStateOf(false) }
    var credits by remember { mutableStateOf(false) }
    if (credits) { com.prism.music.ui.components.SongCreditsSheet(song) { credits = false; onDismiss() }; return }
    var details by remember { mutableStateOf(false) }
    if (details) { com.prism.music.ui.components.SongDetailsSheet(song) { details = false; onDismiss() }; return }
    var versions by remember { mutableStateOf(false) }
    val picks by c.versions.picks.collectAsState()
    if (versions) { com.prism.music.ui.components.SongVersionsSheet(song) { versions = false; onDismiss() }; return }
    // #305: the song's own cover, in the menu's place.
    var coverPick by remember { mutableStateOf(false) }
    if (coverPick) { com.prism.music.ui.components.CoverPickSheet(com.prism.music.ui.components.CoverFor.OfSong(song, c.covers.songKey(song.id))) { coverPick = false; onDismiss() }; return }
    var editSortArtist by remember { mutableStateOf(false) }
    if (editSortArtist) { com.prism.music.custom.SortArtistEditSheet(song) { editSortArtist = false; onDismiss() }; return }
    val sortArtistVersion = com.prism.music.custom.CustomArtistSortStore.rememberVersion()
    val customSortArtist = remember(song.id, sortArtistVersion) { com.prism.music.custom.CustomArtistSortStore.getOverrideDisplay(context, song) }
    var editTranslatedTitle by remember { mutableStateOf(false) }
    if (editTranslatedTitle) { com.prism.music.custom.TranslatedTitleEditSheet(song) { editTranslatedTitle = false; onDismiss() }; return }
    val titleCacheVersion = com.prism.music.custom.CustomTitleTranslator.rememberCacheVersion()
    if (pickPlaylist) { PlaylistPicker(song) { pickPlaylist = false; onDismiss() }; return }
    var tagging by remember { mutableStateOf(false) }
    if (tagging) { com.prism.music.ui.components.TagPicker(listOf(song), song.title) { tagging = false; onDismiss() }; return }
    val songTags by remember(song.id) { c.tags.tagsOf(song.id) }.collectAsState(emptyList())
    // Speakers and TVs, from the menu too (Reddit 1.7: "where's the cast button?").
    if (outputs) {
        val profile by c.account.profile.collectAsState()
        val name = (profile?.name ?: c.settings.current.accountName).trim().split(" ").firstOrNull()?.takeIf { it.isNotBlank() }?.let { tr(R.string.s_phone, it) } ?: tr(R.string.this_phone)
        OutputPickerSheet(name) { outputs = false; onDismiss() }
        return
    }
    if (sharing) { com.prism.music.ui.components.ShareSheet(song.shareTarget()) { sharing = false; onDismiss() }; return }
    // Edit this menu, in its place; done, the menu comes back as it now is.
    if (editing) { MenuEditorSheet { editing = false }; return }
    if (canvasParts) { CanvasPartsSheet(song) { canvasParts = false; onDismiss() }; return }
    if (canvasVideos) { CanvasVideosSheet(song, clipRow?.videoId) { canvasVideos = false; onDismiss() }; return }
    if (canvasUse) { CanvasUseSheet(song, canvasUseNow(c.settings.current, clipRow, spotifys = c.canvas.spotifyAsked() && song.id !in hiddenSpotify && c.canvas.cached(song, spotifyOk = true, prismOk = false) != null)) { canvasUse = false; onDismiss() }; return }

    val isLiked = song.id in liked
    val dl = downloads[song.id]
    val downloaded = dl?.state == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED
    fun toast(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    val sleepMin = if (sleepAt > 0) ((sleepAt - System.currentTimeMillis()) / 60_000).coerceAtLeast(0) + 1 else 0
    val sleeping = sleepAt > 0 || sleepEnd
    val inSession = together !is com.prism.music.playback.together.TogetherState.Idle
    val downloadItem = ActionItem(
        if (downloaded) PrismIcons.DownloadDone else PrismIcons.Download, tr(R.string.download),
        value = when { downloaded -> tr(R.string.downloaded); dl != null -> "${dl.percent.toInt().coerceAtLeast(0)}%"; else -> null },
        active = downloaded, keepOpen = true,
    ) { if (dl != null) c.downloads.remove(song.id) else c.downloads.download(song) }
    val sleepItem = ActionItem(
        PrismIcons.Moon, tr(R.string.sleep_timer),
        value = when { sleepEnd -> tr(R.string.song_end); sleepAt > 0 -> tr(R.string.min, sleepMin); else -> null },
        active = sleeping, onClick = onSleepTimer,
    )

    val speed by c.player.episodeSpeed.collectAsState()
    val statsItem = ActionItem(PrismIcons.Stats, tr(R.string.stats_for_nerds), active = statsShown, onClick = onToggleStats)
    if (song.isEpisode) {
        val speeds = EPISODE_SPEEDS
        val episode = listOfNotNull(
            ActionItem(
                PrismIcons.Speed, tr(R.string.playback_speed_2), value = "${speed.toString().removeSuffix(".0")}×", active = speed != 1f, keepOpen = true,
            ) { c.player.setEpisodeSpeed(speeds[(speeds.indexOf(speed) + 1) % speeds.size]) },
            song.podcastId?.let { id -> ActionItem(PrismIcons.Podcasts, tr(R.string.go_to_podcast)) { onCollapse(); nav.go(Routes.podcast(id)) } },
            // What the episode's hidden row did (1.8.0): its queue.
            if (MenuAction.OPEN_QUEUE in c.settings.flow.collectAsState().value.episodeMenuFromPlayer())
                ActionItem(PrismIcons.Queue, tr(R.string.up_next), onClick = onOpenQueue) else null,
            statsItem,
        )
        ActionSheet(com.prism.music.data.PlaylistCovers.artOf(song), onDismiss) { close ->
            ActionHeader(com.prism.music.data.PlaylistCovers.artOf(song), song.shown.title, song.shown.artistText) {
                // (A feed's episode has no address on YouTube to share, and doesn't download.)
                if (!song.isRss) SheetIconButton(PrismIcons.Share, tr(R.string.share)) { sharing = true }
            }
            // An episode has no radio and goes in no playlist: download and sleep.
            QuickActions(listOfNotNull(downloadItem.takeIf { !song.isRss }, sleepItem.tile(MenuAction.SLEEP))) { runAction(it, close) }
            ActionGroup(tr(R.string.episode), episode) { runAction(it, close) }
        }
        return
    }

    val settings = c.settings.flow.collectAsState().value
    val translating = settings.lyrics.translate
    // Says which language, so turning it on for a song already in it explains itself.
    val translateInto = translateTargetName(settings)
    val singOn = c.sing.on.collectAsState().value
    val djOn = c.dj.on.collectAsState().value
    val cover = com.prism.music.data.canvas.CanvasRepository.albumKey(song)
    val musicSpeed by c.player.musicSpeed.collectAsState()
    val musicPitch by c.player.musicPitch.collectAsState()
    val local = song.isLocal
    val fromPlayer = settings.menuFromPlayer().toSet()

    // Every action this song has, by what it is ("Go to" one row per artist). A file on the phone has no radio, download,
    // music video or speed (a Prism playlist is fine).
    val items = linkedMapOf<MenuAction, List<ActionItem>>()
    fun put(a: MenuAction, item: ActionItem?) { if (item != null) items[a] = listOf(item) }
    // This song
    put(MenuAction.ADD_TO_PLAYLIST, ActionItem(PrismIcons.PlaylistAdd, tr(R.string.add_to_playlist), keepOpen = true) { pickPlaylist = true })
    put(MenuAction.TAGS, ActionItem(PrismIcons.Tag, tr(R.string.add_a_tag), value = com.prism.music.ui.components.tagsValue(songTags), active = songTags.isNotEmpty(), keepOpen = true) { tagging = true })
    if (!local) put(MenuAction.RADIO, ActionItem(PrismIcons.Radio, tr(R.string.start_radio)) { c.player.playRadio(song, announce = true) })
    if (!local) put(MenuAction.DOWNLOAD, downloadItem)
    put(MenuAction.ALBUM, song.shown.album?.id?.let { id -> ActionItem(PrismIcons.Album, tr(R.string.go_to_album)) { onCollapse(); nav.go(Routes.album(id)) } })
    com.prism.music.ui.components.goToArtists(song) { route -> onCollapse(); nav.go(route) }.takeIf { it.isNotEmpty() }?.let { items[MenuAction.ARTIST] = it }
    if (!song.isEpisode && !local && !song.isLive) put(MenuAction.CREDITS, ActionItem(PrismIcons.Info, tr(R.string.song_credits), keepOpen = true) { credits = true })
    // As in the song menu: YouTube has nothing to say about the listener's own uploads.
    if (!song.isEpisode && !local && !song.isLive && !song.isUpload) put(MenuAction.DETAILS, ActionItem(PrismIcons.Replay, tr(R.string.song_details), keepOpen = true) { details = true })
    // Another recording in its place (Reddit 1.7.9: an album song played as someone's cover).
    if (!local && !song.isLive && together !is com.prism.music.playback.together.TogetherState.Guest) put(
        MenuAction.VERSION, ActionItem(PrismIcons.SwapVertical, tr(R.string.play_a_different_version), active = song.id in picks, keepOpen = true) { versions = true },
    )
    // #305: a cover of the listener's choosing (a photo, another version's, or back to its own).
    if (!song.isLive) put(MenuAction.COVER, ActionItem(PrismIcons.Photo, tr(R.string.change_cover), active = c.covers.custom(c.covers.songKey(song.id)) != null, keepOpen = true) { coverPick = true })
    put(
        MenuAction.NOT_FOR_ME,
        if (song.id in disliked) ActionItem(PrismIcons.ThumbDownFilled, tr(R.string.not_for_me), active = true, keepOpen = true) { c.library.setDisliked(song, false) }
        else ActionItem(PrismIcons.ThumbDown, tr(R.string.not_for_me)) {
            c.library.setDisliked(song, true)
            toast(tr(R.string.got_it_prism_will_steer_clear))
            if (hasNext) c.player.next()
        },
    )
    // Lyrics
    put(MenuAction.LYRICS_SOURCE, ActionItem(PrismIcons.Lyrics, tr(R.string.lyrics_source), onClick = onLyricsSource))
    put(MenuAction.LYRICS_TIMING, ActionItem(PrismIcons.Timer, tr(R.string.lyrics_timing), onClick = onLyricsTiming))
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val currentDisplayMode = com.prism.music.custom.CustomSettings.rememberLyricsDisplayMode()
    put(
        MenuAction.TRANSLATE,
        ActionItem(PrismIcons.Translate, tr(R.string.translate_lyrics), value = if (currentDisplayMode.showsTranslation) tr(R.string.into, translateInto) else tr(R.string.off), active = currentDisplayMode.showsTranslation, keepOpen = true) {
            val nextOn = !currentDisplayMode.showsTranslation
            c.settings.setLyricsTranslate(nextOn)
            com.prism.music.custom.CustomSettings.setLyricsDisplayMode(
                appContext,
                if (nextOn) com.prism.music.custom.LyricsDisplayMode.TRANSLATION else com.prism.music.custom.LyricsDisplayMode.ORIGINAL_ONLY,
            )
        },
    )
    // Legacy standalone ROMANIZE action removed; pronunciation display is unified under the lyrics '표시' menu.
    put(MenuAction.LYRICS_AGAIN, ActionItem(PrismIcons.Refresh, tr(R.string.download_lyrics_again)) { onRedownloadLyrics(); toast(tr(R.string.downloading_lyrics_again)) })
    // Into your own FLAC / MP3 file, for other players (#16).
    if (local || c.downloads.downloads.value[song.id]?.lossless == true) put(MenuAction.LYRICS_INTO_FILE, ActionItem(PrismIcons.Download, tr(R.string.save_lyrics_into_the_file)) { c.lyricsToFiles.request(listOf(song)) })
    // Playing: first what the player's hidden parts did.
    if (MenuAction.OPEN_LYRICS in fromPlayer) put(MenuAction.OPEN_LYRICS, ActionItem(PrismIcons.Lyrics, tr(R.string.show_lyrics), onClick = onOpenLyrics))
    if (MenuAction.OPEN_QUEUE in fromPlayer) put(MenuAction.OPEN_QUEUE, ActionItem(PrismIcons.Queue, tr(R.string.up_next), onClick = onOpenQueue))
    if (MenuAction.VIDEO_SWITCH in fromPlayer && !local && (videoAvailable || videoMode)) put(
        MenuAction.VIDEO_SWITCH, ActionItem(PrismIcons.Video, if (videoMode) tr(R.string.back_to_the_song) else tr(R.string.music_video_3), active = videoMode) { onVideoMode(!videoMode) },
    )
    if (MenuAction.PREVIOUS in fromPlayer) put(MenuAction.PREVIOUS, ActionItem(PrismIcons.Previous, tr(R.string.previous_song), keepOpen = true) { c.player.previous() })
    if (MenuAction.NEXT in fromPlayer && hasNext) put(MenuAction.NEXT, ActionItem(PrismIcons.Next, tr(R.string.next_song), keepOpen = true) { c.player.next() })
    if (MenuAction.DJ in fromPlayer) put(MenuAction.DJ, ActionItem(if (djOn) PrismIcons.TurntableFilled else PrismIcons.Turntable, tr(R.string.dj_mode), active = djOn, keepOpen = true) { c.dj.setOn(!djOn) })
    if (MenuAction.EQUALIZER in fromPlayer) put(MenuAction.EQUALIZER, ActionItem(PrismIcons.Equalizer, tr(R.string.equalizer)) { onButton(PlayerButton.EQUALIZER) })
    put(MenuAction.SLEEP, sleepItem)
    if (!local && !song.isLive) put(
        MenuAction.SPEED_PITCH,
        ActionItem(
            PrismIcons.Speed, tr(R.string.speed_pitch_2),
            value = if (musicSpeed == 1f && musicPitch == 0) null else "${com.prism.music.ui.screens.speedText(musicSpeed)} · ${com.prism.music.ui.screens.pitchText(musicPitch)}",
            active = musicSpeed != 1f || musicPitch != 0, onClick = onSpeedPitch,
        ),
    )
    put(MenuAction.OUTPUT, ActionItem(PrismIcons.Cast, tr(R.string.play_on_a_speaker_or_tv), keepOpen = true) { outputs = true })
    if (!local) put(MenuAction.VIDEO_DOWNLOAD, com.prism.music.ui.components.videoDownloadAction(song, videos[song.id]))
    if (!local) put(MenuAction.LISTEN_TOGETHER, ActionItem(PrismIcons.Groups, tr(R.string.listen_together), value = if (inSession) tr(R.string.on_2) else null, active = inSession) { onCollapse(); nav.go(Routes.TOGETHER) })
    // Highlight (BestPart) option removed.
    // Which video the song's loop comes from: offered for every song while Canvas uses music videos, also one with no
    // loop yet (the listener may know a video Prism didn't find or wouldn't take).
    val canvasPrefs = settings.behavior.canvas
    val isSong = com.prism.music.data.canvas.ClipGate.isSong(song)
    val coverOff = song.id in hidden
    val loopOff = song.id in hiddenLoops
    val spotifyOff = song.id in hiddenSpotify
    val hasVideo = clipRow?.videoId != null
    // 1.8.7.6 (owner, 2026-11-16): three switches for the song, each on its own. Spotify's canvas, Prism's animated
    // cover (Apple Music, Tidal) and Prism Canvas (the loop from the music video); Spotify's shows first in the cover's
    // place, and "Animated covers" and Canvas (Prism's own) may both be off while it does.
    val spotifyCanvas = c.canvas.spotifyAsked()
    val spotifyKnown = if (spotifyCanvas) c.canvas.cached(song, spotifyOk = true, prismOk = false) else null
    val prismCover = c.canvas.cached(song, spotifyOk = false, prismOk = true)
    // What the cover's place shows for this song: Spotify's canvas unless switched off, else Prism's animated cover.
    val known = spotifyKnown.takeIf { !spotifyOff } ?: prismCover.takeIf { !coverOff }
    val hasCover = known != null
    val prismCovers = com.prism.music.data.canvas.prismCoversOn(settings)
    val coversKind = prismCovers || spotifyCanvas
    val canvasOn = settings.behavior.canvas.enabled || spotifyCanvas
    if (canvasVideoPickShown(settings.behavior.canvas.enabled, canvasPrefs.useVideos, isSong, loopOff)) {
        put(MenuAction.CANVAS_VIDEO, ActionItem(PrismIcons.Video, tr(R.string.canvas_pick_video), keepOpen = true) { canvasVideos = true })
    }
    // Each switch stays after it was switched off for the song, the only way back.
    val spotifySwitch = canvasSpotifySwitchShown(spotifyCanvas, spotifyKnown != null, spotifyOff)
    val coverSwitch = canvasCoverSwitchShown(settings.behavior.canvas.enabled, prismCovers, prismCover != null, coverOff)
    val loopSwitch = canvasLoopSwitchShown(settings.behavior.canvas.enabled, canvasPrefs.useVideos, isSong, hasVideo, loopOff)
    if ((hasCanvas || spotifySwitch || coverSwitch || loopSwitch) && !local) {
        if (coverSwitch) put(MenuAction.ANIMATED_COVER, canvasToggleItem(!coverOff, tr(R.string.animated_cover), PrismIcons.AnimatedCover) { c.canvas.setHidden(song.id, !coverOff) })
        if (spotifySwitch && loopSwitch && spotifyKnown != null) {
            // With Spotify's canvas there, only the one of the two loops that shows is checked; turning one on makes it
            // the song's choice, so the other reads as off without being switched off for the song.
            val pair = canvasPairShown(spotifyOff, loopOff, canvasUseNow(settings, clipRow, spotifys = true))
            put(MenuAction.SPOTIFY_CANVAS, canvasToggleItem(pair.spotify, tr(R.string.spotify_canvas), PrismIcons.AnimatedCover) {
                if (pair.spotify) c.canvas.setSpotifyHidden(song.id, true)
                else { c.canvas.setSpotifyHidden(song.id, false); c.scope.launch { c.canvasClips.setChoice(song.id, com.prism.music.data.canvas.CanvasSource.COVER) } }
            })
            put(MenuAction.CANVAS, canvasToggleItem(pair.prism) {
                if (pair.prism) c.canvas.setLoopHidden(song.id, true)
                else { c.canvas.setLoopHidden(song.id, false); c.scope.launch { c.canvasClips.setChoice(song.id, com.prism.music.data.canvas.CanvasSource.VIDEO) } }
            })
        } else {
            if (spotifySwitch) put(MenuAction.SPOTIFY_CANVAS, canvasToggleItem(!spotifyOff, tr(R.string.spotify_canvas), PrismIcons.AnimatedCover) { c.canvas.setSpotifyHidden(song.id, !spotifyOff) })
            if (loopSwitch) put(MenuAction.CANVAS, canvasToggleItem(!loopOff) { c.canvas.setLoopHidden(song.id, !loopOff) })
        }
        // A loop from the song's music video shows: another part of it, or not this video at all.
        if (shownClip != null && !loopOff) {
            put(MenuAction.CANVAS_PART, ActionItem(PrismIcons.Carousel, tr(R.string.canvas_pick_part), keepOpen = true) { canvasParts = true })
            put(MenuAction.CANVAS_NOT_THIS_VIDEO, ActionItem(PrismIcons.Block, tr(R.string.canvas_not_this_video)) {
                c.scope.launch { c.canvasClips.rejectVideo(song.id) }
            })
        }
        // The song has both an animated cover and a video loop: which one it uses, whatever "When a song has both" says.
        if (canvasUseShown(canvasOn, coversKind, settings.behavior.canvas.enabled && canvasPrefs.useVideos, hasCover, hasVideo, coverOff = false, loopOff = loopOff)) {
            val now = canvasUseNow(settings, clipRow, spotifys = known?.spotify == true)
            put(MenuAction.CANVAS_USE, ActionItem(PrismIcons.Video, tr(R.string.canvas_use), value = canvasSourceName(now), keepOpen = true) { canvasUse = true })
        }
        // Only a song that has an animated cover (a loop from its video is kept by itself, and with its download). Not
        // while Spotify's canvas is the one shown: it is never saved (1.8.7.6, plan D5).
        if (known != null && !known.spotify) put(
            MenuAction.SAVE_ANIMATED_COVER,
            if (saved.has(song.id, cover)) ActionItem(PrismIcons.Download, tr(R.string.animated_cover_saved), active = true, keepOpen = true) { c.canvasStore.unsave(song) }
            else ActionItem(PrismIcons.Download, tr(R.string.save_animated_cover), keepOpen = true) {
                c.canvasStore.save(song)
                toast(tr(R.string.saving_animated_covers_for_this_album))
            },
        )
    }
    // Help
    put(MenuAction.STATS, statsItem)

    val layout = settings.view.parts.menuLayout(items.keys, settings.menuFolds())
    var moreOpen by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(0) } // 0: 현재 곡, 1: 화면 · 효과
    com.prism.music.custom.PauseBackgroundEffectsWhileOpen()
    ActionSheet(com.prism.music.data.PlaylistCovers.artOf(song), onDismiss) { close ->
        ActionHeader(com.prism.music.data.PlaylistCovers.artOf(song), song.shown.title, song.shown.artistText) {
            SheetIconButton(if (isLiked) PrismIcons.HeartFilled else PrismIcons.Heart, if (isLiked) tr(R.string.remove_from_liked) else tr(R.string.widget_like), active = isLiked) {
                c.library.toggleLike(song)
            }
            if (!local) SheetIconButton(PrismIcons.Share, tr(R.string.share)) { sharing = true }
        }
        // 현재 곡 액션 vs 화면·효과(전역 설정) 2탭 분리
        PlayerOptionsTabBar(
            selectedTab = activeTab,
            onSelectTab = { activeTab = it },
        )
            val customize = com.prism.music.ui.components.LocalCustomize.current
            val settingsRow = ActionItem(PrismIcons.Settings, tr(R.string.player_settings)) {
                if (customize != null) customize(com.prism.music.ui.components.CustomizeTarget.PLAYER, null)
                else { onCollapse(); nav.go(Routes.settings(com.prism.music.ui.screens.SettingsSection.PLAYER.key)) }
            }
            if (activeTab == 0) {
                QuickActions(layout.tiles.mapNotNull { a -> items[a]?.firstOrNull()?.tile(a) }) { runAction(it, close) }
                layout.groups.forEach { (group, actions) ->
                    val groupLabel = if (group == MenuGroup.HELP) com.prism.music.trBi("정보 및 진단", "Info & Diagnostics") else group.label
                    ActionGroup(groupLabel, actions.flatMap { items[it].orEmpty() }) { runAction(it, close) }
                }
                // Hidden with Edit this menu: folded here, a tap away.
                if (layout.more.isNotEmpty()) {
                    val fold = ActionItem(if (moreOpen) PrismIcons.ChevronUp else PrismIcons.ChevronDown, tr(R.string.more), value = if (moreOpen) null else "${layout.more.size}", keepOpen = true) { moreOpen = !moreOpen }
                    ActionGroup(null, listOf(fold) + if (moreOpen) layout.more.flatMap { items[it].orEmpty() } else emptyList()) { runAction(it, close) }
                }
                val sortArtistRow = if (song.isEpisode) null else ActionItem(
                    PrismIcons.Person,
                    com.prism.music.trBi("정렬 아티스트명 변경", "Edit sort artist name"),
                    value = customSortArtist,
                    active = customSortArtist != null,
                    keepOpen = true,
                ) { editSortArtist = true }
                val titleTargetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
                val currentTranslatedTitle = remember(song.shown.id, titleCacheVersion, titleTargetLang) {
                    com.prism.music.custom.CustomTitleTranslator.getBestCached(context, song.shown, titleTargetLang)
                }
                val hasManualTranslatedTitle = remember(song.shown.id, titleCacheVersion) {
                    com.prism.music.custom.CustomTitleTranslator.getManualTranslation(context, song.shown.id) != null
                }
                val editTranslatedTitleRow = if (song.isEpisode) null else ActionItem(
                    PrismIcons.Edit,
                    com.prism.music.trBi("번역 제목 직접 입력", "Edit translated title"),
                    value = currentTranslatedTitle?.take(18),
                    active = hasManualTranslatedTitle,
                    keepOpen = true,
                ) { editTranslatedTitle = true }
                val retranslateTitleRow = if (song.isEpisode) null else ActionItem(
                    PrismIcons.Refresh,
                    com.prism.music.trBi("곡명 다시 번역", "Retranslate title"),
                ) {
                    com.prism.music.custom.CustomTitleTranslator.launchSongRetranslate(context, c.http, c.translator, song, titleTargetLang)
                }
                val editRow = ActionItem(PrismIcons.Edit, tr(R.string.edit_this_menu), keepOpen = true) { editing = true }
                ActionGroup(com.prism.music.trBi("표시 및 번역", "Display & Translation"), listOfNotNull(editTranslatedTitleRow, retranslateTitleRow, sortArtistRow, editRow)) { runAction(it, close) }
            } else {
                // 비주얼라이저 · 서브우퍼 햅틱 · 분위기 자동 이펙트 (화면·효과 전용 탭)
                val storedViz = c.settings.stored.collectAsState().value.visualizer
                val bassHapticLevel = com.prism.music.custom.CustomSettings.rememberBassHapticLevel()
                val bassHapticSyncMs = com.prism.music.custom.CustomSettings.rememberBassHapticSyncMs()
                val moodEffectEnabled = com.prism.music.custom.CustomSettings.rememberMoodEffectEnabled()
                val moodEffectOverride = com.prism.music.custom.CustomSettings.rememberMoodEffectOverride()
                val activeMood by com.prism.music.custom.CustomMoodEffects.activeMoodFlow.collectAsState()
                val noLyricsAccent by com.prism.music.custom.CustomMoodEffects.noLyricsAccentFlow.collectAsState()
                val hapticPreview = remember(context) { BassHapticEngine(context.applicationContext) }
                VisualizerModeQuickCard(
                    visualizerOn = storedViz != VisualizerStyle.OFF,
                    bassHapticLevel = bassHapticLevel,
                    bassHapticSyncMs = bassHapticSyncMs,
                    moodEffectEnabled = moodEffectEnabled,
                    moodEffectOverride = moodEffectOverride,
                    activeMood = activeMood,
                    noLyricsAccent = noLyricsAccent,
                    pausedNotice = null,
                    onSetVisualizerOn = { on ->
                        c.settings.setVisualizer(if (on) VisualizerStyle.AUTO else VisualizerStyle.OFF)
                    },
                    onSelectBassHapticLevel = { lvl ->
                        com.prism.music.custom.CustomSettings.setBassHapticLevel(context, lvl)
                        if (lvl > 0) hapticPreview.preview(lvl)
                    },
                    onChangeBassHapticSyncMs = { com.prism.music.custom.CustomSettings.setBassHapticSyncMs(context, it) },
                    onSetMoodEffectEnabled = { on ->
                        com.prism.music.custom.CustomSettings.setMoodEffectEnabled(context, on)
                    },
                    onSelectMoodOverride = { themeKey ->
                        com.prism.music.custom.CustomSettings.setMoodEffectOverride(context, themeKey)
                    },
                )
                ActionGroup(com.prism.music.trBi("플레이어", "Player"), listOf(settingsRow)) { runAction(it, close) }
            }
        }
    }

@Composable
private fun PlayerOptionsTabBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = com.prism.music.ui.theme.LocalIsDark.current
    val settings = com.prism.music.ui.theme.LocalAppSettings.current
    val prismTokens = com.prism.music.custom.LocalPrismDesignTokens.current
    val prismSynthOn = prismTokens.isPrismSynth
    val glassOff = !settings.liquidGlass && !settings.frostedGlass && !prismSynthOn
    val accent = com.prism.music.custom.CustomLiquidGlass.harmonizeAccentForGlass(scheme.primary, dark || prismSynthOn)
    val extended = com.prism.music.custom.CustomLiquidGlass.isEnabled()
    val glassScale = com.prism.music.custom.CustomLiquidGlass.intensityScale()
    val crystal = com.prism.music.custom.CustomLiquidGlass.isCrystalTone()
    val reduceMotion = settings.reduceMotion
    val haptics = com.prism.music.ui.theme.rememberHaptics()
    val containerShape = CircleShape
    val tabs = listOf(0 to com.prism.music.trBi("현재 곡", "Now Playing"), 1 to com.prism.music.trBi("화면 · 효과", "Visuals & Effects"))
    val capsuleState = rememberLiquidCapsuleState(
        selectedIndex = selectedTab.coerceIn(0, tabs.lastIndex),
        slotCount = tabs.size,
        reduceMotion = reduceMotion,
    )
    val tabIndication = if (prismSynthOn) com.prism.music.custom.rememberRefractiveRipple(bounded = true) else null
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(containerShape)
            .then(
                when {
                    prismSynthOn -> Modifier.chromaticPrismOverlay(shape = containerShape, active = false)
                    glassOff -> Modifier.background(scheme.surfaceContainerHigh).border(0.8.dp, scheme.outlineVariant.copy(alpha = 0.4f), containerShape)
                    else -> Modifier
                        .background(com.prism.music.custom.CustomLiquidGlass.recessedGlassFill(dark, scheme.surfaceContainerHigh, alpha = if (dark) 0.44f else 0.72f))
                        .then(with(com.prism.music.custom.CustomLiquidGlass) { Modifier.specularGlassBorder(containerShape, dark = dark, width = 0.9.dp) })
                },
            )
            .padding(3.dp)
            .liquidCapsuleContainer(capsuleState),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .liquidSlidingCapsule(
                    state = capsuleState,
                    reduceMotion = reduceMotion,
                )
                .clip(containerShape)
                .let { m ->
                    when {
                        prismSynthOn -> m
                            .chromaticPrismOverlay(shape = containerShape, active = true, accentColor = accent)
                            .prismCapsuleTravelDispersion(
                                state = capsuleState,
                                shape = containerShape,
                                reduceMotion = reduceMotion,
                            )
                        glassOff -> m.background(scheme.primaryContainer)
                        extended -> m.background(accent.copy(alpha = 0.22f)).let { inner ->
                            with(com.prism.music.custom.CustomLiquidGlass) {
                                inner.liquidGlassChrome(
                                    shape = containerShape,
                                    dark = dark,
                                    active = true,
                                    accentTint = accent,
                                    intensity = glassScale * 0.85f,
                                    crystal = crystal,
                                    borderWidth = 1.dp,
                                )
                            }
                        }
                        else -> m.background(accent.copy(alpha = 0.22f)).let { inner ->
                            with(com.prism.music.custom.CustomLiquidGlass) {
                                inner.specularGlassBorder(containerShape, dark = dark, width = 1.dp, accentTint = accent)
                            }
                        }
                    }
                },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEachIndexed { idx, (tabId, label) ->
                val selected = selectedTab == tabId
                val tabInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .liquidCapsuleSlot(capsuleState, idx)
                        .let { m ->
                            if (extended && !prismSynthOn) with(com.prism.music.custom.CustomLiquidGlass) {
                                m.liquidGlassPress(tabInteraction, scaleDown = LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
                            } else m
                        }
                        .clip(containerShape)
                        .clickable(interactionSource = tabInteraction, indication = tabIndication) {
                            if (!selected) {
                                haptics.tick()
                                onSelectTab(tabId)
                            }
                        }
                        .padding(vertical = 9.dp)
                        .testTag("player_options_tab_$tabId"),
                    contentAlignment = Alignment.Center,
                ) {
                    val tabCrystalTone = com.prism.music.custom.CustomLiquidGlass.isCrystalTone()
                    val tabCrystalAny = prismTokens.isCrystalCut || tabCrystalTone
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            shadow = if (tabCrystalAny) com.prism.music.custom.PrismDesignTokens.CRYSTAL_READABILITY_SHADOW else null,
                        ),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = when {
                            prismSynthOn -> if (selected) Color.White else Color.White.copy(alpha = 0.72f)
                            glassOff -> if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                            else -> if (selected) scheme.onSurface else scheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 재생 화면 옵션(⋯) 최하단의 비주얼라이저 · 햅틱 · 분위기 이펙트 카드. */
@Composable
private fun VisualizerModeQuickCard(
    visualizerOn: Boolean,
    bassHapticLevel: Int,
    bassHapticSyncMs: Int,
    moodEffectEnabled: Boolean,
    moodEffectOverride: String,
    activeMood: com.prism.music.custom.MoodMatchResult?,
    noLyricsAccent: Boolean,
    pausedNotice: String?,
    onSetVisualizerOn: (Boolean) -> Unit,
    onSelectBassHapticLevel: (Int) -> Unit,
    onChangeBassHapticSyncMs: (Int) -> Unit,
    onSetMoodEffectEnabled: (Boolean) -> Unit,
    onSelectMoodOverride: (String) -> Unit,
) {
    val ui = LocalUi.current
    val scheme = MaterialTheme.colorScheme
    val dark = com.prism.music.ui.theme.LocalIsDark.current
    val settings = com.prism.music.ui.theme.LocalAppSettings.current
    val prismTokens = com.prism.music.custom.LocalPrismDesignTokens.current
    val prismSynthOn = prismTokens.isPrismSynth
    val glassOff = !settings.liquidGlass && !settings.frostedGlass && !prismSynthOn
    val accent = com.prism.music.custom.CustomLiquidGlass.harmonizeAccentForGlass(scheme.primary, dark || prismSynthOn)
    val haptics = com.prism.music.ui.theme.rememberHaptics()
    val innerButtonShape = ui.shape(com.prism.music.custom.CustomLiquidGlass.concentricRadius(com.prism.music.ui.theme.AppCorners.Large, 10.dp))
    val pillShape = innerButtonShape
    val speedPillShape = innerButtonShape

    val options = listOf(
        false to com.prism.music.trBi("끄기", "Off"),
        true to com.prism.music.trBi("켜기", "On"),
    )
    val hapticLabels = com.prism.music.custom.CustomSettings.BASS_HAPTIC_LABELS

    val cardShape = ui.card as? RoundedCornerShape ?: com.prism.music.ui.theme.AppCorners.LargeShape
    val cardCrystalTone = com.prism.music.custom.CustomLiquidGlass.isCrystalTone()
    val hazeReady = com.prism.music.custom.CustomLiquidGlass.isHazeReady()
    val useGlassCard = !prismSynthOn && !glassOff && hazeReady
    val cardTint = com.prism.music.custom.CustomLiquidGlass.recessedGlassFill(dark, scheme.surfaceContainerHigh, alpha = if (dark) 0.46f else 0.72f)

    @Composable
    fun optionPillMod(shape: androidx.compose.ui.graphics.Shape, active: Boolean, activeWidth: Dp = 1.dp, onClick: () -> Unit): Modifier {
        val interaction = remember { MutableInteractionSource() }
        val clickMod = if (prismSynthOn) {
            Modifier.clickable(
                interactionSource = interaction,
                indication = com.prism.music.custom.rememberRefractiveRipple(bounded = true),
                onClick = onClick,
            )
        } else {
            Modifier.clickable(onClick = onClick)
        }
        return Modifier
            .clip(shape)
            .then(
                when {
                    prismSynthOn -> Modifier.chromaticPrismOverlay(
                        shape = shape,
                        active = active,
                        accentColor = if (active) accent else Color.Unspecified,
                        rimWidth = if (active) 1.25.dp else 0.85.dp,
                        obsidianAlpha = if (active) null else 0.34f,
                    )
                    glassOff -> Modifier
                        .background(if (active) scheme.primaryContainer else scheme.surfaceContainerHighest)
                        .then(if (active) Modifier.border(1.dp, scheme.primary.copy(alpha = 0.45f), shape) else Modifier)
                    else -> Modifier
                        .background(if (active) accent.copy(alpha = 0.24f) else scheme.onSurface.copy(alpha = 0.05f))
                        .then(
                            with(com.prism.music.custom.CustomLiquidGlass) {
                                Modifier.specularGlassBorder(
                                    shape = shape,
                                    dark = dark,
                                    width = if (active) activeWidth else 0.85.dp,
                                    accentTint = if (active) accent else Color.Unspecified,
                                )
                            },
                        )
                },
            )
            .then(clickMod)
    }

    @Composable
    fun optionPillTextColor(active: Boolean): Color = when {
        prismSynthOn -> if (active) Color.White else Color.White.copy(alpha = 0.72f)
        glassOff -> if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant
        else -> if (active) scheme.onSurface else scheme.onSurfaceVariant
    }

    @Composable
    fun OptionSectionCard(title: String, body: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp)) {
            Eyebrow(title, Modifier.padding(start = 8.dp, bottom = 8.dp))
            when {
                prismSynthOn -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .chromaticPrismOverlay(shape = cardShape, active = false),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), content = body)
                    }
                }
                glassOff -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(scheme.surfaceContainerHigh),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), content = body)
                    }
                }
                useGlassCard -> {
                    com.prism.music.custom.CustomLiquidGlass.SurfaceGlassBox(
                        modifier = Modifier.fillMaxWidth(),
                        shape = cardShape,
                        tint = cardTint,
                        elevation = 4.dp,
                        contentAlignment = Alignment.TopStart,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), content = body)
                    }
                }
                else -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(cardTint)
                            .then(with(com.prism.music.custom.CustomLiquidGlass) { Modifier.specularGlassBorder(cardShape, dark = dark, width = 1.dp) }),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), content = body)
                    }
                }
            }
        }
    }

    // 1. 비주얼라이저 그룹 (끄기 / 켜기 통일 라벨)
    OptionSectionCard(com.prism.music.trBi("비주얼라이저", "Visualizer")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (enabled, title) ->
                val isSelected = visualizerOn == enabled
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            optionPillMod(pillShape, isSelected, activeWidth = 1.15.dp) {
                                if (!isSelected) {
                                    haptics.click()
                                    onSetVisualizerOn(enabled)
                                }
                            },
                        )
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val optCrystalShadow = if (prismTokens.isCrystalCut || cardCrystalTone) {
                        com.prism.music.custom.PrismDesignTokens.CRYSTAL_READABILITY_SHADOW
                    } else null
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge.copy(shadow = optCrystalShadow),
                        fontSize = 12.5.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = optionPillTextColor(isSelected),
                        maxLines = 1,
                    )
                }
            }
        }
        if (pausedNotice != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = pausedNotice,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }

    // 2. 햅틱 그룹
    OptionSectionCard(com.prism.music.trBi("햅틱", "Haptics")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = com.prism.music.trBi("서브우퍼 저음 햅틱", "Subwoofer Bass Haptics"),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = com.prism.music.trBi("모든 곡에 저음 진동 적용", "Applies low-end bass vibration to all songs"),
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.80f),
                )
            }
            Text(
                text = hapticLabels[bassHapticLevel.coerceIn(0, hapticLabels.lastIndex)],
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (bassHapticLevel > 0) accent else scheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            hapticLabels.forEachIndexed { idx, label ->
                val active = bassHapticLevel == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            optionPillMod(speedPillShape, active) {
                                if (!active) {
                                    onSelectBassHapticLevel(idx)
                                }
                            },
                        )
                        .padding(vertical = 8.dp, horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val hapticCrystalShadow = if (prismTokens.isCrystalCut || cardCrystalTone) {
                        com.prism.music.custom.PrismDesignTokens.CRYSTAL_READABILITY_SHADOW
                    } else null
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(shadow = hapticCrystalShadow),
                        fontSize = 10.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = optionPillTextColor(active),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    // 3. 분위기 이펙트 그룹
    OptionSectionCard(com.prism.music.trBi("분위기 이펙트", "Mood Effects")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = com.prism.music.trBi("곡 분위기 자동 이펙트 (AI·가사)", "Auto Song Mood Effects (AI · Lyrics)"),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
            val statusLabel = when {
                !moodEffectEnabled -> com.prism.music.trBi("꺼짐", "Off")
                activeMood != null -> "${activeMood.theme.emoji} ${activeMood.theme.label}"
                noLyricsAccent -> com.prism.music.trBi("🎨 강조 색상 이펙트", "🎨 Accent color effect")
                else -> com.prism.music.trBi("키워드 탐색 중", "Scanning keywords")
            }
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (moodEffectEnabled) accent else scheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(false to com.prism.music.trBi("끄기", "Off"), true to com.prism.music.trBi("켜기", "On")).forEach { (enabled, label) ->
                val active = moodEffectEnabled == enabled
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            optionPillMod(speedPillShape, active) {
                                if (!active) {
                                    haptics.click()
                                    onSetMoodEffectEnabled(enabled)
                                }
                            },
                        )
                        .padding(vertical = 9.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = optionPillTextColor(active),
                        maxLines = 1,
                    )
                }
            }
        }
        if (moodEffectEnabled) {
            Spacer(Modifier.height(8.dp))
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                item(key = "mood_auto") {
                    val isAuto = moodEffectOverride.isBlank()
                    val chipShape = com.prism.music.ui.theme.AppCorners.Pill
                    Box(
                        modifier = optionPillMod(chipShape, isAuto) {
                            if (!isAuto) {
                                haptics.click()
                                onSelectMoodOverride("")
                            }
                        }.padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = com.prism.music.trBi("✨ 자동 매칭", "✨ Auto Match"),
                            fontSize = 11.sp,
                            fontWeight = if (isAuto) FontWeight.SemiBold else FontWeight.Normal,
                            color = optionPillTextColor(isAuto),
                        )
                    }
                }
                items(com.prism.music.custom.MoodEffectTheme.entries, key = { it.name }) { theme ->
                    val active = moodEffectOverride == theme.name
                    val chipShape = com.prism.music.ui.theme.AppCorners.Pill
                    Box(
                        modifier = optionPillMod(chipShape, active) {
                            haptics.click()
                            onSelectMoodOverride(if (active) "" else theme.name)
                        }.padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = "${theme.emoji} ${theme.label}",
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = optionPillTextColor(active),
                        )
                    }
                }
            }
        }
    }
}

/** A tile's own short word where the row's would be long (the menu's first four, as they always read). */
private fun ActionItem.tile(a: MenuAction): ActionItem {
    val short = when (a) {
        MenuAction.RADIO -> tr(R.string.radio_2)
        MenuAction.ADD_TO_PLAYLIST -> tr(R.string.playlist)
        MenuAction.SLEEP -> tr(R.string.sleep)
        else -> return this
    }
    return ActionItem(icon, short, value, active, keepOpen, danger, toggle, onClick = onClick)
}

/** An action's icon and name in Edit this menu, whatever song is playing. */
internal fun menuIcon(a: MenuAction): ImageVector = when (a) {
    MenuAction.ADD_TO_PLAYLIST -> PrismIcons.PlaylistAdd
    MenuAction.TAGS -> PrismIcons.Tag
    MenuAction.RADIO -> PrismIcons.Radio
    MenuAction.DOWNLOAD -> PrismIcons.Download
    MenuAction.ALBUM -> PrismIcons.Album
    MenuAction.ARTIST -> PrismIcons.Person
    MenuAction.CREDITS -> PrismIcons.Info
    MenuAction.DETAILS -> PrismIcons.Replay
    MenuAction.VERSION -> PrismIcons.SwapVertical
    MenuAction.COVER -> PrismIcons.Photo
    MenuAction.NOT_FOR_ME -> PrismIcons.ThumbDown
    MenuAction.SING -> PrismIcons.Mic
    MenuAction.LYRICS_SOURCE -> PrismIcons.Lyrics
    MenuAction.LYRICS_TIMING -> PrismIcons.Timer
    MenuAction.TRANSLATE -> PrismIcons.Translate
    MenuAction.ROMANIZE -> PrismIcons.Romanize
    MenuAction.LYRICS_AGAIN -> PrismIcons.Refresh
    MenuAction.LYRICS_INTO_FILE -> PrismIcons.Download
    MenuAction.OPEN_LYRICS -> PrismIcons.Lyrics
    MenuAction.OPEN_QUEUE -> PrismIcons.Queue
    MenuAction.VIDEO_SWITCH -> PrismIcons.Video
    MenuAction.PREVIOUS -> PrismIcons.Previous
    MenuAction.NEXT -> PrismIcons.Next
    MenuAction.DJ -> PrismIcons.Turntable
    MenuAction.EQUALIZER -> PrismIcons.Equalizer
    MenuAction.SLEEP -> PrismIcons.Moon
    MenuAction.SPEED_PITCH -> PrismIcons.Speed
    MenuAction.OUTPUT -> PrismIcons.Cast
    MenuAction.VIDEO_DOWNLOAD -> PrismIcons.Video
    MenuAction.LISTEN_TOGETHER -> PrismIcons.Groups
    MenuAction.BEST_PART -> PrismIcons.Flame
    MenuAction.SPOTIFY_CANVAS -> PrismIcons.AnimatedCover
    MenuAction.ANIMATED_COVER -> PrismIcons.AnimatedCover
    MenuAction.CANVAS -> PrismIcons.Video
    MenuAction.CANVAS_PART -> PrismIcons.Carousel
    MenuAction.CANVAS_VIDEO -> PrismIcons.Video
    MenuAction.CANVAS_USE -> PrismIcons.Video
    MenuAction.CANVAS_NOT_THIS_VIDEO -> PrismIcons.Block
    MenuAction.SAVE_ANIMATED_COVER -> PrismIcons.Download
    MenuAction.STATS -> PrismIcons.Stats
}

internal fun menuLabel(a: MenuAction): String = when (a) {
    MenuAction.ADD_TO_PLAYLIST -> tr(R.string.add_to_playlist)
    MenuAction.TAGS -> tr(R.string.add_a_tag)
    MenuAction.RADIO -> tr(R.string.start_radio)
    MenuAction.DOWNLOAD -> tr(R.string.download)
    MenuAction.ALBUM -> tr(R.string.go_to_album)
    MenuAction.ARTIST -> tr(R.string.go_to_artist)
    MenuAction.CREDITS -> tr(R.string.song_credits)
    MenuAction.DETAILS -> tr(R.string.song_details)
    MenuAction.VERSION -> tr(R.string.play_a_different_version)
    MenuAction.COVER -> tr(R.string.change_cover)
    MenuAction.NOT_FOR_ME -> tr(R.string.not_for_me)
    MenuAction.SING -> tr(R.string.sing)
    MenuAction.LYRICS_SOURCE -> tr(R.string.lyrics_source)
    MenuAction.LYRICS_TIMING -> tr(R.string.lyrics_timing)
    MenuAction.TRANSLATE -> tr(R.string.translate_lyrics)
    MenuAction.ROMANIZE -> tr(R.string.romanize_lyrics)
    MenuAction.LYRICS_AGAIN -> tr(R.string.download_lyrics_again)
    MenuAction.LYRICS_INTO_FILE -> tr(R.string.save_lyrics_into_the_file)
    MenuAction.OPEN_LYRICS -> tr(R.string.show_lyrics)
    MenuAction.OPEN_QUEUE -> tr(R.string.up_next)
    MenuAction.VIDEO_SWITCH -> tr(R.string.music_video_3)
    MenuAction.PREVIOUS -> tr(R.string.previous_song)
    MenuAction.NEXT -> tr(R.string.next_song)
    MenuAction.DJ -> tr(R.string.dj_mode)
    MenuAction.EQUALIZER -> tr(R.string.equalizer)
    MenuAction.SLEEP -> tr(R.string.sleep_timer)
    MenuAction.SPEED_PITCH -> tr(R.string.speed_pitch_2)
    MenuAction.OUTPUT -> tr(R.string.play_on_a_speaker_or_tv)
    MenuAction.VIDEO_DOWNLOAD -> tr(R.string.download_video)
    MenuAction.LISTEN_TOGETHER -> tr(R.string.listen_together)
    MenuAction.BEST_PART -> tr(R.string.your_best_part)
    MenuAction.SPOTIFY_CANVAS -> tr(R.string.spotify_canvas)
    MenuAction.ANIMATED_COVER -> tr(R.string.animated_cover)
    MenuAction.CANVAS -> tr(R.string.prism_canvas)
    MenuAction.CANVAS_PART -> tr(R.string.canvas_pick_part)
    MenuAction.CANVAS_VIDEO -> tr(R.string.canvas_pick_video)
    MenuAction.CANVAS_USE -> tr(R.string.canvas_use)
    MenuAction.CANVAS_NOT_THIS_VIDEO -> tr(R.string.canvas_not_this_video)
    MenuAction.SAVE_ANIMATED_COVER -> tr(R.string.save_animated_cover)
    MenuAction.STATS -> tr(R.string.stats_for_nerds)
}

/**
 * Edit this menu (1.8.0): the quick tiles as they'll look, then every action in its group, each with a pin (one of the
 * tiles, up to four) and a switch (in the menu, or folded under "More"). From the ⋯ menu itself and Settings → Player.
 */
@Composable
fun MenuEditorSheet(onDismiss: () -> Unit) {
    ActionSheet(null, onDismiss) { close -> MenuEditor(onDone = { close {} }) }
}

/** The editor's content, on its own for [MenuEditorSheet]. */
@Composable
fun MenuEditor(onDone: () -> Unit) {
    val prefs = LocalContainer.current.settings
    val s = prefs.flow.collectAsState().value
    MenuEditorContent(
        s.view.parts, onDone,
        onShown = prefs::setMenuShown, onTiles = prefs::setMenuTiles, onReset = prefs::resetMenu,
        fromPlayer = s.menuFromPlayer(), folds = s.menuFolds(),
    )
}

/** [MenuEditor] as it draws [parts] (the renders draw it without the app). */
@Composable
fun MenuEditorContent(
    parts: com.prism.music.data.prefs.PlayerParts,
    onDone: () -> Unit,
    onShown: (MenuAction, Boolean) -> Unit,
    onTiles: (List<MenuAction>) -> Unit,
    onReset: () -> Unit,
    /** What the player's hidden parts bring to the menu now ([menuFromPlayer]): the foldable ones are listed too (#345). */
    fromPlayer: Collection<MenuAction> = emptyList(),
    /** Of those, the ones that may go under "More" now ([menuFolds]); the others stay, as the player's only way there. */
    folds: Set<MenuAction> = emptySet(),
) {
    val tiles = parts.menuTiles
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("menuEditor")) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.edit_this_menu), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            com.prism.music.ui.components.PrismTextButton(onDone) { Text(tr(R.string.done)) }
        }
        // The tiles as the menu will show them; a tap takes one off.
        com.prism.music.ui.screens.Label(tr(R.string.quick_tiles), info = tr(R.string.up_to_four_actions_as_tiles_at_the_top))
        if (tiles.isEmpty()) Text(
            tr(R.string.no_quick_tiles), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        ) else QuickActions(tiles.map { a -> ActionItem(menuIcon(a), menuLabel(a)) { onTiles(tiles - a) } }) { it.onClick() }
        MenuGroup.entries.forEach { g ->
            val actions = MenuAction.entries.filter { it != MenuAction.SING && it != MenuAction.BEST_PART && it != MenuAction.ROMANIZE && it.group == g && (!it.fromPlayer || (it.foldable && it in fromPlayer)) }
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp)) {
                Eyebrow(g.label, Modifier.padding(start = 8.dp, bottom = 8.dp))
                val prismSynthOn = com.prism.music.custom.LocalPrismDesignTokens.current.isPrismSynth
                Column(Modifier.fillMaxWidth().pane(LocalUi.current.card)) {
                    actions.forEachIndexed { i, a ->
                        if (i > 0) {
                            if (prismSynthOn) com.prism.music.custom.OpticalFiberDivider(horizontalPadding = 16.dp)
                            else HorizontalDivider(Modifier.padding(start = 54.dp), color = scheme.onSurface.copy(alpha = 0.07f))
                        }
                        val tile = a in tiles
                        // From the player (#345): never a tile; while it's the player's only way there, it stays.
                        val stays = a.fromPlayer && a !in folds
                        MenuEditRow(
                            a, shown = tile || stays || a !in parts.menuHidden, tile = tile,
                            canTile = !a.fromPlayer && (tile || tiles.size < MenuAction.MAX_TILES),
                            onShown = { onShown(a, it) },
                            onTile = { on -> onTiles(if (on) tiles + a else tiles - a); if (on) onShown(a, true) },
                            stays = stays,
                        )
                    }
                }
            }
        }
        // Player settings and this row always stay: said once, under the ⓘ of the tiles' heading.
        if (parts.menuTiles != MenuAction.DEFAULT_TILES || parts.menuHidden != MenuAction.DEFAULT_HIDDEN) com.prism.music.ui.components.PrismTextButton(
            onReset, Modifier.padding(start = 20.dp, top = 10.dp),
        ) { Text(tr(R.string.back_to_prism_s_menu)) }
    }
}

/** One action in Edit this menu: the row shows or hides it, the pin makes it a tile. */
@Composable
private fun MenuEditRow(
    a: MenuAction, shown: Boolean, tile: Boolean, canTile: Boolean, onShown: (Boolean) -> Unit, onTile: (Boolean) -> Unit,
    /** The player's only way to what it does (#345): it stays in the menu, its switch on and still. */
    stays: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val label = menuLabel(a)
    Row(
        // A tile is in the menu already: its switch stays on until it's unpinned.
        Modifier.fillMaxWidth().testTag("menuEdit:${a.name}").toggleable(shown, enabled = !tile && !stays, role = Role.Switch, onValueChange = onShown)
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(menuIcon(a), null, Modifier.size(22.dp), tint = if (shown) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.6f))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (shown) scheme.onSurface else scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!shown) Text(tr(R.string.under_more), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            else if (stays) Text(tr(R.string.menu_lyrics_only_way), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        val pinLabel = tr(R.string.quick_tile_s, label)
        Icon(
            if (tile) PrismIcons.PinFilled else PrismIcons.Pin, null,
            Modifier.size(44.dp)
                .toggleable(tile, enabled = canTile, role = Role.Checkbox, onValueChange = onTile)
                .semantics { contentDescription = pinLabel }
                .padding(11.dp),
            tint = when { tile -> scheme.onSurface; canTile -> scheme.onSurfaceVariant; else -> scheme.onSurfaceVariant.copy(alpha = 0.3f) },
        )
        com.prism.music.ui.components.PrismSwitch(shown, null)
    }
}
