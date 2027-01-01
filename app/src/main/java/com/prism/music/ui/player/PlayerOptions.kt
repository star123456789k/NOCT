package com.prism.music.ui.player

import com.prism.music.R
import com.prism.music.data.prefs.CanvasPrefs
import com.prism.music.tr
import com.prism.music.ui.theme.PrismIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import com.prism.music.custom.LiquidCapsuleMotion
import com.prism.music.custom.liquidCapsuleContainer
import com.prism.music.custom.liquidCapsuleSlot
import com.prism.music.custom.liquidSlidingCapsule
import com.prism.music.custom.rememberLiquidCapsuleState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import com.prism.music.playback.videoModeId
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
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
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
    // What the player's hidden parts did (1.8.0).
    onOpenLyrics: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    videoMode: Boolean = false,
    videoAvailable: Boolean = false,
    onVideoMode: (Boolean) -> Unit = {},
    onButton: (PlayerButton) -> Unit = {},
    /** Direct 1-tap YouTube comments entry from the player options sheet. */
    onOpenComments: (() -> Unit)? = null,
    /** True when the active item is a non-music YouTube upload (`YOUTUBE_ONLY`, excluded from Replay). */
    isYouTubeOnly: Boolean = false,
    /** Opens live video stream quality picker (Auto / 1440p / 1080p / 720p / 480p / 360p). */
    onVideoQuality: (() -> Unit)? = null,
    /** Opens YouTube video description and clickable chapters sheet. */
    onVideoDetails: (() -> Unit)? = null,
    /** Opens Bluetooth audio/video sync calibration sheet. */
    onAudioSync: (() -> Unit)? = null,
    /** Opens YouTube captions & auto-translate selector sheet. */
    onVideoCaptions: (() -> Unit)? = null,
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
    val watchLaterIds by c.watchLater.ids.collectAsState()
    val haptics = com.prism.music.ui.theme.obsidian.rememberNoctHaptics()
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
    var pickVideoQuality by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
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
    if (pickVideoQuality) { com.prism.music.ui.components.VideoQualityDownloadSheet(listOf(song), youtubeOnly = isYouTubeOnly) { pickVideoQuality = false; onDismiss() }; return }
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
    if (canvasParts) { CanvasPartsSheet(song) { canvasParts = false; onDismiss() }; return }
    if (canvasVideos) { CanvasVideosSheet(song, clipRow?.videoId) { canvasVideos = false; onDismiss() }; return }
    if (canvasUse) { CanvasUseSheet(song, canvasUseNow(c.settings.current, clipRow, spotifys = c.canvas.spotifyAsked() && song.id !in hiddenSpotify && c.canvas.cached(song, spotifyOk = true, prismOk = false) != null)) { canvasUse = false; onDismiss() }; return }

    val isLiked = song.id in liked
    val dl = downloads[song.id]
    val downloaded = dl?.state == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED
    fun toast(text: String) = com.prism.music.ui.components.NoctToast.show(context, text)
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
    // This song (Add to playlist is now directly accessible via the [+] glyph in the main player header)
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
    if (!local) put(MenuAction.VIDEO_DOWNLOAD, com.prism.music.ui.components.videoDownloadAction(song, videos[song.id]) { pickVideoQuality = true })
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
            if (activeTab == 0) {
                QuickActions(
                    layout.tiles
                        .filter { it != MenuAction.ADD_TO_PLAYLIST }
                        .mapNotNull { a -> items[a]?.firstOrNull()?.tile(a) },
                ) { runAction(it, close) }
                val inWatchLater = song.id in watchLaterIds
                val liveQuality by com.prism.music.playback.YouTubeVideoRegistry.activeVideoMaxHeight.collectAsState()
                val btSyncOffset = com.prism.music.custom.AudioSyncPresetStore.rememberActiveOffsetMs()
                val btVideoOn = com.prism.music.custom.AudioSyncPresetStore.rememberVideoSyncEnabled()
                val btVideoExtra = com.prism.music.custom.AudioSyncPresetStore.rememberVideoExtraOffsetMs()
                val btVideoEff = com.prism.music.custom.AudioSyncPresetStore.effectiveVideoSyncOffsetMs(btSyncOffset, btVideoOn, btVideoExtra)
                val isVideoTrack = videoMode || isYouTubeOnly || song.isVideo
                val watchLaterRow = if (local || song.isRss || !isVideoTrack) null else ActionItem(
                    if (inWatchLater) PrismIcons.BookmarkFilled else PrismIcons.Bookmark,
                    if (inWatchLater) com.prism.music.trBi("나중에 보기에서 삭제", "Remove from Watch Later")
                    else com.prism.music.trBi("나중에 보기에 추가", "Save to Watch Later"),
                    active = inWatchLater,
                    keepOpen = true,
                ) {
                    val added = c.watchLater.toggle(song, youtubeOnly = isYouTubeOnly)
                    if (added) haptics.playlistAddedConfirm() else haptics.lyricMicroTap()
                    toast(if (added) com.prism.music.trBi("나중에 보기에 추가됨", "Added to Watch Later") else com.prism.music.trBi("나중에 보기에서 삭제됨", "Removed from Watch Later"))
                }
                val videoQualityRow = if (!local && (videoMode || isYouTubeOnly) && !song.isLive && onVideoQuality != null) ActionItem(
                    PrismIcons.Video,
                    com.prism.music.trBi("재생 화질 선택", "Video quality"),
                    value = liveQuality?.let { "${it}p" } ?: com.prism.music.trBi("자동 · %dp", "Auto · %dp", settings.videoMaxHeight),
                    active = liveQuality != null,
                    onClick = onVideoQuality,
                ) else null
                val ytCaptionVer by com.prism.music.data.lyrics.YouTubeCaptions.activeVersion.collectAsState()
                val activeYtCaption = remember(song.id, ytCaptionVer) {
                    com.prism.music.data.lyrics.YouTubeCaptions.activeInfo(song.id)
                }
                val videoCaptionsRow = if (!local && !song.isEpisode && (videoMode || isYouTubeOnly || song.isVideo) && onVideoCaptions != null) ActionItem(
                    PrismIcons.Lyrics,
                    com.prism.music.trBi("YouTube 자막 · 자동 번역", "YouTube captions & translate"),
                    value = activeYtCaption?.label ?: com.prism.music.trBi("제공 · 자동자막", "CC · Auto"),
                    active = activeYtCaption != null,
                    onClick = onVideoCaptions,
                ) else null
                val videoSyncRow = if ((videoMode || isYouTubeOnly) && onAudioSync != null) ActionItem(
                    PrismIcons.Headphones,
                    com.prism.music.trBi("블루투스 동영상 싱크", "Bluetooth video sync"),
                    value = if (btVideoEff > 0) "+${btVideoEff} ms" else "0 ms",
                    active = btVideoEff > 0,
                    onClick = onAudioSync,
                ) else null
                val videoDetailsRow = if (!local && (videoMode || isYouTubeOnly || song.isVideo) && onVideoDetails != null) ActionItem(
                    PrismIcons.Info,
                    com.prism.music.trBi("영상 설명 · 챕터", "Video description & chapters"),
                    onClick = onVideoDetails,
                ) else null
                val openInYouTubeRow = if (!local && (videoMode || isYouTubeOnly || song.isVideo)) ActionItem(
                    PrismIcons.OpenInNew,
                    com.prism.music.trBi("YouTube 앱에서 열기", "Open in YouTube"),
                ) {
                    val vid = c.player.player?.currentMediaItem?.videoModeId ?: song.id
                    com.prism.music.ui.screens.openExternalYouTubeUrl(context, "https://www.youtube.com/watch?v=$vid")
                } else null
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
                val unifiedRows = buildList {
                    videoQualityRow?.let(::add)
                    videoCaptionsRow?.let(::add)
                    videoSyncRow?.let(::add)
                    videoDetailsRow?.let(::add)
                    watchLaterRow?.let(::add)
                    layout.groups.forEach { (_, actions) ->
                        actions
                            .filter { it != MenuAction.ADD_TO_PLAYLIST }
                            .forEach { action -> addAll(items[action].orEmpty()) }
                    }
                    openInYouTubeRow?.let(::add)
                    editTranslatedTitleRow?.let(::add)
                    retranslateTitleRow?.let(::add)
                    sortArtistRow?.let(::add)
                }
                if (unifiedRows.isNotEmpty()) {
                    ActionGroup(null, unifiedRows) { runAction(it, close) }
                }
            } else {
                // 비주얼라이저 · 서브우퍼 햅틱 · 분위기 자동 이펙트 (화면·효과 전용 탭)
                val storedViz = c.settings.stored.collectAsState().value.visualizer
                val bassHapticLevel = com.prism.music.custom.CustomSettings.rememberBassHapticLevel()
                val bassHapticSyncMs = com.prism.music.custom.CustomSettings.rememberBassHapticSyncMs()
                val moodEffectEnabled = com.prism.music.custom.CustomSettings.rememberMoodEffectEnabled()
                val moodEffectOverride = com.prism.music.custom.CustomSettings.rememberMoodEffectOverride()
                val activeMood by com.prism.music.custom.CustomMoodEffects.activeMoodFlow.collectAsState()
                val activeAtmosphere by com.prism.music.custom.CustomMoodEffects.activeAtmosphereFlow.collectAsState()
                val noLyricsAccent by com.prism.music.custom.CustomMoodEffects.noLyricsAccentFlow.collectAsState()
                val hapticPreview = remember(context) { BassHapticEngine(context.applicationContext) }
                VisualizerModeQuickCard(
                    visualizerOn = storedViz != VisualizerStyle.OFF,
                    bassHapticLevel = bassHapticLevel,
                    bassHapticSyncMs = bassHapticSyncMs,
                    moodEffectEnabled = moodEffectEnabled,
                    moodEffectOverride = moodEffectOverride,
                    activeMood = activeMood,
                    activeAtmosphere = activeAtmosphere,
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
            }
        }
    }

@Composable
private fun PlayerOptionsTabBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
) {
    val settings = com.prism.music.ui.theme.LocalAppSettings.current
    val reduceMotion = settings.reduceMotion
    val haptics = com.prism.music.ui.theme.rememberHaptics()
    val containerShape = RoundedCornerShape(6.dp)
    val tabShape = RoundedCornerShape(4.dp)
    val tabs = listOf(0 to com.prism.music.trBi("현재 곡", "Now Playing"), 1 to com.prism.music.trBi("화면 · 효과", "Visuals & Effects"))
    val capsuleState = rememberLiquidCapsuleState(
        selectedIndex = selectedTab.coerceIn(0, tabs.lastIndex),
        slotCount = tabs.size,
        reduceMotion = reduceMotion,
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(containerShape)
            .background(ObsidianColors.SurfaceLevel1)
            .obsidianSpecularStroke(containerShape, ObsidianStrokeTier.Level1)
            .padding(2.dp)
            .liquidCapsuleContainer(capsuleState),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .liquidSlidingCapsule(
                    state = capsuleState,
                    reduceMotion = reduceMotion,
                )
                .clip(tabShape)
                .background(ObsidianColors.SurfaceLevel2)
                .obsidianSpecularStroke(tabShape, ObsidianStrokeTier.FloatingGlass),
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
                            with(com.prism.music.custom.CustomLiquidGlass) {
                                m.liquidGlassPress(tabInteraction, scaleDown = LiquidCapsuleMotion.BUTTON_PRESS_SCALE)
                            }
                        }
                        .clip(tabShape)
                        .clickable(interactionSource = tabInteraction, indication = null) {
                            if (!selected) {
                                haptics.tick()
                                onSelectTab(tabId)
                            }
                        }
                        .padding(vertical = 9.dp)
                        .testTag("player_options_tab_$tabId"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) {
                            com.prism.music.ui.theme.obsidian.ObsidianColors.TextPrimary
                        } else {
                            com.prism.music.ui.theme.obsidian.ObsidianColors.TextSecondary
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 재생 화면 옵션(⋯) 최하단의 비주얼라이저 · 햅틱 · 분위기 이펙트 플랫 섹션 (Plan 3/4: 카드 박스 해체 + 0.5.dp 헤어라인 + 모노크롬 1.8dp 심볼). */
@Composable
private fun VisualizerModeQuickCard(
    visualizerOn: Boolean,
    bassHapticLevel: Int,
    @Suppress("UNUSED_PARAMETER") bassHapticSyncMs: Int,
    moodEffectEnabled: Boolean,
    moodEffectOverride: String,
    activeMood: com.prism.music.custom.MoodMatchResult?,
    activeAtmosphere: com.prism.music.custom.PlayerAtmosphereEffect,
    noLyricsAccent: Boolean,
    pausedNotice: String?,
    onSetVisualizerOn: (Boolean) -> Unit,
    onSelectBassHapticLevel: (Int) -> Unit,
    @Suppress("UNUSED_PARAMETER") onChangeBassHapticSyncMs: (Int) -> Unit,
    onSetMoodEffectEnabled: (Boolean) -> Unit,
    onSelectMoodOverride: (String) -> Unit,
) {
    val haptics = com.prism.music.ui.theme.rememberHaptics()
    val context = androidx.compose.ui.platform.LocalContext.current
    val hapticLabels = com.prism.music.custom.CustomSettings.BASS_HAPTIC_LABELS

    @Composable
    fun OptionFlatSection(
        title: String,
        showTopDivider: Boolean = true,
        body: @Composable ColumnScope.() -> Unit,
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (showTopDivider) {
                com.prism.music.ui.theme.obsidian.NoctFlatSheetDivider(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            Eyebrow(
                title,
                Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                content = body,
            )
        }
    }

    Column(Modifier.fillMaxWidth().testTag("effects_sheet_flat_list")) {
        // 1. 비주얼라이저 그룹 (Mastering Horizon RTA + 고스트 피크 홀드 + DSP 전·후 비교 + 하단 Hz 눈금)
        val ghostPeakHold = com.prism.music.custom.CustomSettings.rememberRtaGhostPeakHoldEnabled()
        val dspCompareOn = com.prism.music.custom.CustomSettings.rememberRtaDspCompareEnabled()
        val freqScaleOn = com.prism.music.custom.CustomSettings.rememberRtaFreqScaleEnabled()
        var dspPermDeniedNotice by remember { mutableStateOf(false) }
        val dspAudioPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                dspPermDeniedNotice = false
                com.prism.music.custom.CustomSettings.setRtaDspCompareEnabled(context, true)
            } else {
                dspPermDeniedNotice = true
                com.prism.music.custom.CustomSettings.setRtaDspCompareEnabled(context, false)
            }
        }
        OptionFlatSection(com.prism.music.trBi("비주얼라이저", "Visualizer"), showTopDivider = false) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.MinTouchHeight)
                    .toggleable(
                        value = visualizerOn,
                        role = Role.Switch,
                        onValueChange = { next ->
                            haptics.click()
                            onSetVisualizerOn(next)
                        },
                    )
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = com.prism.music.trBi("마스터링 호라이즌 RTA", "Mastering Horizon RTA"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ObsidianColors.TextPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (visualizerOn) {
                            com.prism.music.trBi("20Hz–20kHz 1/14옥타브 60fps 풀블리드 켜짐", "20Hz–20kHz 1/14-oct 60fps full-bleed on")
                        } else {
                            com.prism.music.trBi("꺼짐 · 오디오 하드웨어 오프로드 보호", "Off · Hardware audio offload preserved")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.StaticMetaInk,
                    )
                }
                com.prism.music.ui.components.PrismSwitch(
                    checked = visualizerOn,
                    onCheckedChange = null,
                )
            }
            if (visualizerOn) {
                com.prism.music.ui.theme.obsidian.NoctFlatSheetDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.MinTouchHeight)
                        .toggleable(
                            value = ghostPeakHold,
                            role = Role.Switch,
                            onValueChange = { next ->
                                haptics.click()
                                com.prism.music.custom.CustomSettings.setRtaGhostPeakHoldEnabled(context, next)
                            },
                        )
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = com.prism.music.trBi("고스트 피크 홀드", "Ghost Peak Hold"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (dspCompareOn) ObsidianColors.TextPrimary.copy(alpha = 0.56f) else ObsidianColors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = if (dspCompareOn) {
                                com.prism.music.trBi("DSP 비교 시 자동 숨김 · 화면 최대 2곡선 유지", "Auto-hidden during DSP compare · max 2 curves")
                            } else {
                                com.prism.music.trBi("메인 곡선 위 0.5dp 느린 낙하 보조선", "0.5dp slow-falling peak-hold trace")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.StaticMetaInk,
                        )
                    }
                    com.prism.music.ui.components.PrismSwitch(
                        checked = ghostPeakHold,
                        onCheckedChange = null,
                    )
                }

                com.prism.music.ui.theme.obsidian.NoctFlatSheetDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rta_dsp_compare_toggle")
                        .heightIn(min = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.MinTouchHeight)
                        .toggleable(
                            value = dspCompareOn,
                            role = Role.Switch,
                            onValueChange = { next ->
                                haptics.click()
                                if (!next) {
                                    dspPermDeniedNotice = false
                                    com.prism.music.custom.CustomSettings.setRtaDspCompareEnabled(context, false)
                                } else if (com.prism.music.playback.GlobalMixPostDspCapture.hasRecordAudioPermission(context)) {
                                    dspPermDeniedNotice = false
                                    com.prism.music.custom.CustomSettings.setRtaDspCompareEnabled(context, true)
                                } else {
                                    dspAudioPermLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                }
                            },
                        )
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = com.prism.music.trBi("DSP 전·후 비교 (2-Trace)", "Pre/Post-DSP Compare (2-Trace)"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ObsidianColors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = if (dspPermDeniedNotice) {
                                com.prism.music.trBi("전역 출력 캡처를 위해 마이크(오디오) 권한이 필요합니다", "Audio permission is required for global mix Post-DSP capture")
                            } else {
                                com.prism.music.trBi("원음(Pre) + 전역 출력 DSP(Post) · 플래티넘 부스트 / 앰버 컷", "Pre-DSP ref + global mix Post-DSP · platinum boost / amber cut")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.StaticMetaInk,
                        )
                    }
                    com.prism.music.ui.components.PrismSwitch(
                        checked = dspCompareOn,
                        onCheckedChange = null,
                    )
                }

                com.prism.music.ui.theme.obsidian.NoctFlatSheetDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rta_freq_scale_toggle")
                        .heightIn(min = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.MinTouchHeight)
                        .toggleable(
                            value = freqScaleOn,
                            role = Role.Switch,
                            onValueChange = { next ->
                                haptics.click()
                                com.prism.music.custom.CustomSettings.setRtaFreqScaleEnabled(context, next)
                            },
                        )
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = com.prism.music.trBi("하단 주파수 눈금 (Hz)", "Bottom Frequency Scale (Hz)"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ObsidianColors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = com.prism.music.trBi("1옥타브 10밴드 + 반옥타브 눈금 (31Hz–16kHz)", "1-octave 10-band + half-octave vernier scale (31Hz–16kHz)"),
                            style = MaterialTheme.typography.bodySmall,
                            color = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.StaticMetaInk,
                        )
                    }
                    com.prism.music.ui.components.PrismSwitch(
                        checked = freqScaleOn,
                        onCheckedChange = null,
                    )
                }
            }
            if (pausedNotice != null) {
                Text(
                    text = pausedNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.StaticMetaInk,
                    modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                )
            }
        }

        // 2. 햅틱 그룹 (5개 사각 박스 해체 → 수평 타이포그래피 도트 셀렉터: • 끄기 초미세 미세 보통 강함)
        OptionFlatSection(com.prism.music.trBi("햅틱", "Haptics")) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = com.prism.music.trBi("서브우퍼 저음 햅틱", "Subwoofer Bass Haptics"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ObsidianColors.TextPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = com.prism.music.trBi("모든 곡에 저음 진동 적용", "Applies low-end bass vibration to all songs"),
                        style = MaterialTheme.typography.bodySmall,
                        color = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.StaticMetaInk,
                    )
                }
                Text(
                    text = hapticLabels[bassHapticLevel.coerceIn(0, hapticLabels.lastIndex)],
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (bassHapticLevel > 0) ObsidianColors.PureWhite else com.prism.music.ui.theme.obsidian.NoctBareActionTokens.StaticMetaInk,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(androidx.compose.foundation.rememberScrollState())
                    .testTag("haptic_dot_selector_row"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                hapticLabels.forEachIndexed { idx, label ->
                    val active = bassHapticLevel == idx
                    com.prism.music.ui.theme.obsidian.NoctDotTabItem(
                        label = label,
                        selected = active,
                        onClick = {
                            if (!active) {
                                onSelectBassHapticLevel(idx)
                            }
                        },
                        testTagName = "haptic_dot_level_$idx",
                    )
                }
            }
        }

        // 3. 분위기 이펙트 그룹 (기본 OFF · 추상 광학 대기 6종 + 자동 매칭, 최대 알파 0.25f)
        OptionFlatSection(com.prism.music.trBi("분위기 이펙트", "Mood Effects")) {
            val pinnedAtmosphere = remember(moodEffectOverride) {
                if (moodEffectOverride.isBlank()) null
                else com.prism.music.custom.PlayerAtmosphereEffect.fromStoredOrLegacy(moodEffectOverride)
            }
            val statusIcon: ImageVector? = when {
                !moodEffectEnabled -> ObsidianMoodSymbols.of(com.prism.music.custom.PlayerAtmosphereEffect.OFF)
                pinnedAtmosphere != null -> ObsidianMoodSymbols.of(pinnedAtmosphere)
                activeAtmosphere.isActive -> ObsidianMoodSymbols.of(activeAtmosphere)
                noLyricsAccent -> ObsidianMoodSymbols.AccentRing
                else -> ObsidianMoodSymbols.AutoSparkle
            }
            val statusLabel = when {
                !moodEffectEnabled -> com.prism.music.trBi("꺼짐", "Off")
                pinnedAtmosphere != null -> "${pinnedAtmosphere.label} · ${pinnedAtmosphere.subtitle}"
                activeAtmosphere.isActive && activeMood != null -> com.prism.music.trBi(
                    "자동 · ${activeAtmosphere.label} (${activeMood.theme.label})",
                    "Auto · ${activeAtmosphere.label} (${activeMood.theme.label})",
                )
                activeAtmosphere.isActive -> com.prism.music.trBi(
                    "자동 · ${activeAtmosphere.label}",
                    "Auto · ${activeAtmosphere.label}",
                )
                noLyricsAccent -> com.prism.music.trBi("자동 · 앨범 톤 연동", "Auto · Album tone")
                else -> com.prism.music.trBi("자동 · 분위기 분석 중", "Auto · Analyzing mood")
            }
            val statusTint = if (moodEffectEnabled) ObsidianColors.TextPrimary else com.prism.music.ui.theme.obsidian.NoctBareActionTokens.StaticMetaInk

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = com.prism.music.ui.theme.obsidian.NoctBareActionTokens.MinTouchHeight)
                    .toggleable(
                        value = moodEffectEnabled,
                        role = Role.Switch,
                        onValueChange = { next ->
                            haptics.click()
                            onSetMoodEffectEnabled(next)
                        },
                    )
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = com.prism.music.trBi("자동 분위기 이펙트", "Auto Mood Effect"),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = ObsidianColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (statusIcon != null) {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = null,
                                tint = statusTint,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (moodEffectEnabled) FontWeight.Medium else FontWeight.Normal,
                            color = statusTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                com.prism.music.ui.components.PrismSwitch(
                    checked = moodEffectEnabled,
                    onCheckedChange = null,
                )
            }
            com.prism.music.ui.theme.obsidian.NoctFlatSheetDivider()
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .testTag("mood_effects_chip_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item(key = "mood_off") {
                    val isOff = !moodEffectEnabled
                    com.prism.music.ui.theme.obsidian.NoctBareModeToggle(
                        icon = ObsidianMoodSymbols.of(com.prism.music.custom.PlayerAtmosphereEffect.OFF),
                        label = com.prism.music.custom.PlayerAtmosphereEffect.OFF.label,
                        active = isOff,
                        onClick = {
                            if (!isOff) {
                                haptics.click()
                                onSetMoodEffectEnabled(false)
                            }
                        },
                        testTagName = "mood_chip_off",
                    )
                }
                item(key = "mood_auto") {
                    val isAuto = moodEffectEnabled && moodEffectOverride.isBlank()
                    com.prism.music.ui.theme.obsidian.NoctBareModeToggle(
                        icon = ObsidianMoodSymbols.AutoSparkle,
                        label = com.prism.music.trBi("자동", "Auto"),
                        active = isAuto,
                        onClick = {
                            haptics.click()
                            onSetMoodEffectEnabled(true)
                            onSelectMoodOverride("")
                        },
                        testTagName = "mood_chip_auto",
                    )
                }
                items(com.prism.music.custom.PlayerAtmosphereEffect.ACTIVE_EFFECTS, key = { it.name }) { atmo ->
                    val active = moodEffectEnabled && pinnedAtmosphere == atmo
                    com.prism.music.ui.theme.obsidian.NoctBareModeToggle(
                        icon = ObsidianMoodSymbols.of(atmo),
                        label = atmo.label,
                        active = active,
                        onClick = {
                            haptics.click()
                            if (active) {
                                onSelectMoodOverride("")
                            } else {
                                onSetMoodEffectEnabled(true)
                                onSelectMoodOverride(atmo.name)
                            }
                        },
                        testTagName = "mood_chip_${atmo.name.lowercase()}",
                    )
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
    val tiles = parts.menuTiles.filter { it != MenuAction.ADD_TO_PLAYLIST }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("menuEditor")) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.edit_this_menu), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            com.prism.music.ui.components.PrismTextButton(onDone) { Text(tr(R.string.done)) }
        }
        // The tiles as the menu will show them; a tap takes one off.
        com.prism.music.ui.screens.Label(
            tr(R.string.quick_tiles),
            info = com.prism.music.trBi(
                "최대 4개 항목을 상단 빠른 타일로 고정하거나, 아래 목록에서 각 항목의 표시 여부를 전환할 수 있습니다.",
                "Pin up to four actions as quick tiles at the top, or toggle any action below to show or hide it in the menu.",
            ),
        )
        if (tiles.isEmpty()) Text(
            tr(R.string.no_quick_tiles), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        ) else QuickActions(tiles.map { a -> ActionItem(menuIcon(a), menuLabel(a)) { onTiles(tiles - a) } }) { it.onClick() }
        MenuGroup.entries.forEach { g ->
            val actions = MenuAction.entries.filter {
                it != MenuAction.ADD_TO_PLAYLIST &&
                    it != MenuAction.SING &&
                    it != MenuAction.EQUALIZER &&
                    it != MenuAction.BEST_PART &&
                    it != MenuAction.ROMANIZE &&
                    it.group == g &&
                    (!it.fromPlayer || (it.foldable && it in fromPlayer))
            }
            if (actions.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp)) {
                    Eyebrow(g.label, Modifier.padding(start = 8.dp, bottom = 8.dp))
                    val groupShape = RoundedCornerShape(com.prism.music.custom.CustomLiquidGlass.OBSIDIAN_SHEET_GROUP_RADIUS)
                    Column(Modifier.fillMaxWidth().pane(groupShape)) {
                        actions.forEachIndexed { i, a ->
                            if (i > 0) {
                                HorizontalDivider(Modifier.padding(start = 54.dp), color = scheme.onSurface.copy(alpha = 0.07f))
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
        }
        val effectiveHidden = parts.menuHidden - MenuAction.ADD_TO_PLAYLIST
        val defaultHidden = MenuAction.DEFAULT_HIDDEN - MenuAction.ADD_TO_PLAYLIST
        if (tiles != MenuAction.DEFAULT_TILES || effectiveHidden != defaultHidden) com.prism.music.ui.components.PrismTextButton(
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
            if (!shown) Text(com.prism.music.trBi("메뉴에서 숨김", "Hidden from menu"), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            else if (stays) Text(tr(R.string.menu_lyrics_only_way), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        val pinLabel = tr(R.string.quick_tile_s, label)
        Icon(
            if (tile) PrismIcons.PinFilled else PrismIcons.Pin, null,
            Modifier.size(48.dp)
                .toggleable(tile, enabled = canTile, role = Role.Checkbox, onValueChange = onTile)
                .semantics { contentDescription = pinLabel }
                .padding(13.dp),
            tint = when { tile -> scheme.onSurface; canTile -> scheme.onSurfaceVariant; else -> scheme.onSurfaceVariant.copy(alpha = 0.3f) },
        )
        com.prism.music.ui.components.PrismSwitch(shown, null)
    }
}
