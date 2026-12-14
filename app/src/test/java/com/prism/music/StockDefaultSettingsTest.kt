package com.prism.music

import com.prism.music.custom.CustomSettings
import com.prism.music.custom.VisualThemeStyle
import com.prism.music.data.prefs.AddToQueue
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.ArtworkChange
import com.prism.music.data.prefs.ArtworkSwatch
import com.prism.music.data.prefs.ColorSource
import com.prism.music.data.prefs.ContrastLevel
import com.prism.music.data.prefs.FontChoice
import com.prism.music.data.prefs.GlassKind
import com.prism.music.data.prefs.HomeHeader
import com.prism.music.data.prefs.HomeSections
import com.prism.music.data.prefs.LibraryTile
import com.prism.music.data.prefs.LibraryView
import com.prism.music.data.prefs.LocalSection
import com.prism.music.data.prefs.LyricsSource
import com.prism.music.data.prefs.LyricsWeight
import com.prism.music.data.prefs.MenuAction
import com.prism.music.data.prefs.NavTab
import com.prism.music.data.prefs.NewInstall
import com.prism.music.data.prefs.PipMode
import com.prism.music.data.prefs.PlayerBackground
import com.prism.music.data.prefs.PlayerTitleSize
import com.prism.music.data.prefs.Preload
import com.prism.music.data.prefs.QuickPicksSource
import com.prism.music.data.prefs.ReplayGraph
import com.prism.music.data.prefs.RomanizeMode
import com.prism.music.data.prefs.ScrubberStyle
import com.prism.music.data.prefs.ScrubberThumb
import com.prism.music.data.prefs.SearchSection
import com.prism.music.data.prefs.SessionButton
import com.prism.music.data.prefs.ShuffleButton
import com.prism.music.data.prefs.TabTint
import com.prism.music.data.prefs.ThemeMode
import com.prism.music.data.prefs.TransportStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StockDefaultSettingsTest {

    @Test
    fun appSettings_matchesStockDefaultsProfile() {
        val d = AppSettings()

        // Fresh install safety: onboarding and personal folder filters stay clean
        assertFalse(d.onboarded)
        assertTrue(d.behavior.localSkipFolders.isEmpty())

        // Theme, color & liquid glass
        assertEquals(ThemeMode.DARK, d.themeMode)
        assertFalse(d.pureBlack)
        assertEquals(ColorSource.ARTWORK, d.colorSource)
        assertEquals("COVER", d.spectrumPreset)
        assertEquals(ContrastLevel.MEDIUM, d.contrast)
        assertEquals(ArtworkSwatch.MUTED, d.artworkSwatch)
        assertEquals(ArtworkChange.SLOW, d.artworkChange)
        assertTrue(d.liquidGlass)
        assertEquals(GlassKind.REGULAR, d.glassKind)
        assertFalse(d.frostedGlass)
        assertTrue(d.frostedPages)
        assertEquals(
            mapOf(
                "HOME" to "PRISM_CRYSTAL",
                "SEARCH" to "PRISM_CRYSTAL",
                "LIBRARY" to "PRISM_CRYSTAL",
                "REPLAY" to "PRISM_CRYSTAL",
                "SETTINGS" to "PRISM_CRYSTAL",
            ),
            d.backdrops,
        )
        assertEquals(0.61330885f, d.backdropDim, 1e-5f)
        assertTrue(d.view.glass.more)
        assertTrue(d.replayThemeColors)

        // Typography & navigation
        assertEquals(FontChoice.SYSTEM, d.fontChoice)
        assertEquals(FontChoice.SYSTEM.name, d.lyrics.font)
        assertFalse(d.navHideOnScroll)
        assertEquals(listOf(NavTab.HOME, NavTab.REPLAY, NavTab.LIBRARY, NavTab.SEARCH), d.navTabs)
        assertEquals(TabTint.ACCENT, d.shapes.tabTint)

        // Player & mini player
        assertEquals(PlayerBackground.APPEARANCE, d.player.background)
        assertEquals(1f, d.player.backdropShow, 1e-5f)
        assertEquals(16, d.player.artCorners)
        assertEquals(PlayerTitleSize.SMALL, d.player.titleSize)
        assertEquals(1.2690579f, d.player.blur, 1e-5f)
        assertFalse(d.player.shuffleRepeat)
        assertEquals(TransportStyle.GLYPHS, d.transportStyle)
        assertEquals(ScrubberStyle.BOLD, d.scrubberStyle)
        assertEquals(ScrubberThumb.NONE, d.scrubberThumb)
        assertFalse(d.showOutputDevice)
        assertTrue(d.showTrackLength)
        assertEquals(1f, d.meshSpeed, 1e-5f)
        assertEquals(1.5f, d.meshIntensity, 1e-5f)
        assertEquals(0.5704791f, d.view.miniFillStrength, 1e-5f)
        assertFalse(d.view.playRing)
        assertFalse(d.view.buttonsPill)
        assertFalse(d.view.queueDjChip)
        assertTrue(d.view.coverFlight)
        assertTrue(d.view.coverFlightBack)
        assertTrue(d.view.backdropFade)
        assertEquals(ReplayGraph.DAYS, d.view.replayGraph)
        assertEquals(0.400393f, d.view.gradientDepth, 1e-5f)
        assertTrue(d.view.parts.menuTiles.isEmpty())
        assertEquals(28, d.view.parts.menuHidden.size)
        assertTrue(MenuAction.RADIO in d.view.parts.menuHidden)
        assertTrue(MenuAction.COVER in d.view.parts.menuHidden)

        // Lyrics
        assertTrue(d.lyrics.translate)
        assertEquals(RomanizeMode.OFF, d.romanize)
        assertTrue(d.singAlwaysReady)
        assertFalse(d.lyrics.blur)
        assertFalse(d.lyrics.progressLine)
        assertEquals(1.0036397f, d.lyrics.scale, 1e-5f)
        assertTrue(d.lyrics.stripTwoLines)
        assertEquals(0f, d.lyricsLook.blurAmount, 1e-5f)
        assertEquals(0.9989734f, d.lyricsLook.spacing, 1e-5f)
        assertEquals(LyricsWeight.BOLD, d.lyricsLook.weight)
        assertEquals(1.2214758f, d.lyricsLook.extraSize, 1e-5f)
        assertEquals(
            listOf(
                LyricsSource.APPLE, LyricsSource.LYRICSPLUS, LyricsSource.YTMUSIC, LyricsSource.BINI,
                LyricsSource.KUGOU, LyricsSource.NETEASE, LyricsSource.YOUTUBE_CAPTIONS,
                LyricsSource.LRCLIB, LyricsSource.GENIUS, LyricsSource.UNISON, LyricsSource.QQ, LyricsSource.EMBEDDED,
            ),
            d.lyrics.order,
        )

        // Playback, canvas, audio & downloads
        assertTrue(d.premiumStream)
        assertFalse(d.lossless)
        assertFalse(d.autoplay)
        assertEquals(-14, d.sound.normalizeTarget)
        assertEquals(listOf(-14, -16, -23), com.prism.music.data.prefs.NORMALIZE_TARGETS.map { it.first })
        assertTrue(d.sound.pauseFade)
        assertEquals("사용자 지정", d.eq.preset)
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, -3f, 0f, 0f), d.eq.bands)
        assertFalse(d.downloadWifiOnly)
        assertFalse(d.downloadLikes)
        assertEquals(Preload.NEXT, d.preload)
        assertTrue(d.preloadCellular)
        assertTrue(d.behavior.keepShuffle)
        assertEquals(ShuffleButton.SHUFFLE_ONLY, d.behavior.shuffleButton)
        assertEquals(AddToQueue.NEXT_IN_ORDER, d.behavior.addToQueue)
        assertEquals(PipMode.MENU, d.behavior.pip)
        assertTrue(d.audioDiagnostics)
        assertEquals(
            listOf(SessionButton.LIKE, SessionButton.SHUFFLE, SessionButton.REPEAT, SessionButton.DISLIKE, SessionButton.CAR_LYRICS),
            d.sessionButtons,
        )
        assertTrue(d.behavior.canvas.fillsBackground)
        assertTrue(d.behavior.canvas.videoFirst)
        assertTrue(d.behavior.canvas.lyrics)
        assertTrue(d.behavior.canvas.keepControls)
        assertTrue(d.behavior.canvas.withDownloadsCellular)
        assertFalse(d.behavior.canvas.useVideos)
        assertEquals(2, d.mix.seconds)
        assertTrue(d.mix.keepAlbums)
        assertTrue(d.mix.tempoOnCellular)

        // Home, search & library
        assertEquals(HomeHeader.NONE, d.home.header)
        assertEquals(setOf(HomeSections.KIND_PODCASTS), d.home.hideKinds)
        assertTrue(d.home.shortcuts.isEmpty())
        assertEquals(0, d.home.recentTiles)
        assertFalse(d.home.podcastsButton)
        assertFalse(d.home.customizeTopButton)
        assertFalse(d.greetingShowName)
        assertFalse(d.quickPicksRadio)
        assertEquals(QuickPicksSource.YOUTUBE, d.behavior.quickPicksSource)
        assertEquals(
            listOf(
                HomeSections.REPLAY to false,
                HomeSections.GREETING to false,
                HomeSections.QUICK_PICKS to true,
                "${HomeSections.YT_PREFIX}mixed for you" to true,
                HomeSections.NEW_RELEASES to true,
                HomeSections.MADE_FOR_YOU to true,
                HomeSections.ON_REPEAT to true,
                HomeSections.SEASONAL to false,
            ),
            d.home.layout.map { it.key to it.visible },
        )
        assertEquals(listOf(SearchSection.EXPLORE, SearchSection.RECENT, SearchSection.MOODS), d.searchSections)
        assertEquals(listOf(LibraryTile.LIKED, LibraryTile.NEW_PLAYLIST), d.library.tiles)
        assertTrue(d.library.playlistsFirst)
        assertEquals(mapOf("PLAYLISTS" to LibraryView.LIST), d.library.views)
        assertFalse(d.behavior.playlistGenres)
        assertEquals(listOf(LocalSection.SONGS), d.localSections)

        // NewInstall does not re-enable disabled flags
        assertFalse("artist_you" in NewInstall.on)
        assertFalse("finish_lyric" in NewInstall.on)
        assertFalse("album_hero_cover" in NewInstall.on)
    }

    @Test
    fun customSettings_andVisualThemeDefaults_matchStarCustomPrefs() {
        assertEquals(VisualThemeStyle.PRISM_SYNTH, VisualThemeStyle.DEFAULT)
        assertEquals(0.9494966f, CustomSettings.DEFAULT_STRIP_SCALE, 1e-5f)
        assertEquals(1.2181402f, CustomSettings.DEFAULT_STRIP_TRANS_SCALE, 1e-5f)
        assertEquals(23.87476f, CustomSettings.DEFAULT_STRIP_TOP_GAP, 1e-5f)
        assertEquals(0.91927946f, CustomSettings.DEFAULT_LYRICS_TRANS_BRIGHTNESS, 1e-5f)
    }
}
