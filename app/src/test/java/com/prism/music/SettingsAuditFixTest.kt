package com.prism.music

import com.prism.music.custom.CustomSettings
import com.prism.music.custom.LyricsDisplayMode
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.PlayerPart
import com.prism.music.data.prefs.VolumeControl
import com.prism.music.data.prefs.shows
import com.prism.music.ui.player.NOCT_STRIP_TRANS_DEFAULT_ALPHA
import com.prism.music.ui.player.NOCT_STRIP_TRANS_MAX_ALPHA
import com.prism.music.ui.player.NOCT_STRIP_TRANS_MIN_ALPHA
import com.prism.music.ui.player.noctStripTranslationAlpha
import com.prism.music.ui.player.resolveVideoOverlayVisibility
import com.prism.music.ui.screens.settings.lyricsSingChanges
import com.prism.music.ui.screens.settings.lyricsSingIndex
import com.prism.music.ui.screens.settings.playbackIndex
import com.prism.music.ui.screens.settings.playerCustomChanges
import com.prism.music.ui.screens.settings.playerIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsAuditFixTest {

    @Test
    fun miniLyricsBrightness_preservesDefaultSilverAndReachesFullBrightnessAt100Percent() {
        val atMin = noctStripTranslationAlpha(CustomSettings.MIN_LYRICS_TRANS_BRIGHTNESS)
        val atDefault = noctStripTranslationAlpha(CustomSettings.DEFAULT_LYRICS_TRANS_BRIGHTNESS)
        val atMidHigh = noctStripTranslationAlpha(0.96f)
        val atMax = noctStripTranslationAlpha(CustomSettings.MAX_LYRICS_TRANS_BRIGHTNESS)

        assertEquals(NOCT_STRIP_TRANS_MIN_ALPHA, atMin, 0.001f)
        assertEquals(NOCT_STRIP_TRANS_DEFAULT_ALPHA, atDefault, 0.001f)
        assertTrue("Slider above default must visibly brighten translation ($atMidHigh)", atMidHigh > atDefault + 0.10f)
        assertEquals(NOCT_STRIP_TRANS_MAX_ALPHA, atMax, 0.001f)
    }

    @Test
    fun videoControls_allFourModesControlDeckAndOverlayChipsDistinctly() {
        // 1. ALWAYS (false, false): deck stays visible, chips stay visible while toggled on.
        assertEquals(
            true to true,
            resolveVideoOverlayVisibility(
                controlsHide = false,
                buttonsHide = false,
                videoMode = true,
                isPlaying = true,
                deckRevealed = false,
                chipsToggled = true,
            ),
        )

        // 2. HIDE_CONTROLS (true, false): deck hides when idle, chips remain visible.
        assertEquals(
            false to true,
            resolveVideoOverlayVisibility(
                controlsHide = true,
                buttonsHide = false,
                videoMode = true,
                isPlaying = true,
                deckRevealed = false,
                chipsToggled = true,
            ),
        )

        // 3. HIDE_CONTROLS_AND_BUTTONS (true, true): both deck and chips hide together when idle.
        assertEquals(
            false to false,
            resolveVideoOverlayVisibility(
                controlsHide = true,
                buttonsHide = true,
                videoMode = true,
                isPlaying = true,
                deckRevealed = false,
                chipsToggled = true,
            ),
        )
        // ...and reappear together when tapped (deckRevealed = true) or paused.
        assertEquals(
            true to true,
            resolveVideoOverlayVisibility(
                controlsHide = true,
                buttonsHide = true,
                videoMode = true,
                isPlaying = true,
                deckRevealed = true,
                chipsToggled = false,
            ),
        )

        // 4. BUTTONS_WAIT (false, true): deck stays visible, chips stay hidden until tapped.
        assertEquals(
            true to false,
            resolveVideoOverlayVisibility(
                controlsHide = false,
                buttonsHide = true,
                videoMode = true,
                isPlaying = true,
                deckRevealed = false,
                chipsToggled = false,
            ),
        )
    }

    @Test
    fun pageResets_detectAndRestoreAllCustomLyricsAndPlayerSettings() {
        val ctx = RuntimeEnvironment.getApplication()
        CustomSettings.resetLyricsCustomSettings(ctx)
        CustomSettings.resetPlayerCustomSettings(ctx)

        val defaults = AppSettings()
        assertTrue(lyricsSingChanges(defaults, defaults, ctx).isEmpty())
        assertTrue(playerCustomChanges(ctx).isEmpty())

        // Mutate Lyrics custom settings
        CustomSettings.setLyricsDisplayMode(ctx, LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION)
        CustomSettings.setTitleTranslationEnabled(ctx, false)
        CustomSettings.setTitleTranslateEnglishEnabled(ctx, true)
        CustomSettings.setTitleTranslationScale(ctx, 1.35f)
        CustomSettings.setStripTranslationEnabled(ctx, false)
        CustomSettings.setStripLyricsScale(ctx, 1.25f)
        CustomSettings.setStripTransScale(ctx, 0.80f)
        CustomSettings.setStripTopGap(ctx, 8f)
        CustomSettings.setFullscreenVideoOrigScale(ctx, 1.30f)
        CustomSettings.setFullscreenVideoTransScale(ctx, 1.15f)
        CustomSettings.setLyricsTransBrightness(ctx, 1.0f)

        assertTrue(lyricsSingChanges(defaults, defaults, ctx).size >= 11)

        CustomSettings.resetLyricsCustomSettings(ctx)
        assertTrue(lyricsSingChanges(defaults, defaults, ctx).isEmpty())
        assertEquals(LyricsDisplayMode.DEFAULT, CustomSettings.getLyricsDisplayMode(ctx))
        assertEquals(CustomSettings.DEFAULT_LYRICS_TRANS_BRIGHTNESS, CustomSettings.getLyricsTransBrightness(ctx), 0.0001f)

        // Mutate Player custom settings
        CustomSettings.setBassHapticLevel(ctx, 3)
        CustomSettings.setBassHapticSyncMs(ctx, 75)
        CustomSettings.setBassHapticBtAutoDelayEnabled(ctx, false)
        CustomSettings.setBassHapticBtDelayMs(ctx, 90)
        CustomSettings.setVocalReactiveLyricsEnabled(ctx, true)
        CustomSettings.setMoodEffectEnabled(ctx, true)
        CustomSettings.setMoodEffectOverride(ctx, com.prism.music.custom.PlayerAtmosphereEffect.RAIN_STREAK.name)

        assertEquals(7, playerCustomChanges(ctx).size)

        CustomSettings.resetPlayerCustomSettings(ctx)
        assertTrue(playerCustomChanges(ctx).isEmpty())
        assertEquals(CustomSettings.DEFAULT_BASS_HAPTIC_LEVEL, CustomSettings.getBassHapticLevel(ctx))
        assertEquals(CustomSettings.DEFAULT_BASS_HAPTIC_SYNC_MS, CustomSettings.getBassHapticSyncMs(ctx))
        assertEquals(CustomSettings.DEFAULT_BASS_HAPTIC_BT_AUTO, CustomSettings.isBassHapticBtAutoDelayEnabled(ctx))
        assertEquals(CustomSettings.DEFAULT_BASS_HAPTIC_BT_DELAY_MS, CustomSettings.getBassHapticBtDelayMs(ctx))
        assertEquals(CustomSettings.DEFAULT_VOCAL_REACTIVE_LYRICS, CustomSettings.isVocalReactiveLyricsEnabled(ctx))
        assertEquals(CustomSettings.DEFAULT_MOOD_EFFECT_ENABLED, CustomSettings.isMoodEffectEnabled(ctx))
        assertEquals(CustomSettings.DEFAULT_MOOD_EFFECT_OVERRIDE, CustomSettings.getMoodEffectOverride(ctx))
    }

    @Test
    fun searchIndexesAndVolumeRecovery_areCleanAndConsistent() {
        // Phantom edge ring entry removed; floating lyrics label aligned with NOCT branding
        assertFalse(lyricsSingIndex.any { it.title.contains("가장자리") || it.title.contains("edge mood ring", ignoreCase = true) })
        assertTrue(lyricsSingIndex.any { it.title.contains("NOCT 플로팅 가사") || it.title.contains("NOCT floating lyrics") })

        // Duplicate Audio Sync entry removed from PlaybackPage (canonical home is SoundQualityPage)
        assertFalse(playbackIndex.any { it.title.contains("오디오 싱크") || it.title.contains("audio sync", ignoreCase = true) })

        // Player volume bar toggle is indexed and enables PlayerPart.VOLUME cleanly
        assertTrue(playerIndex.any { it.title.contains("볼륨 바") || it.title.contains("volume slider on player", ignoreCase = true) })
        val hiddenDefault = AppSettings()
        assertFalse(hiddenDefault.shows(PlayerPart.VOLUME))
        assertTrue(hiddenDefault.copy(hideVolumeBar = false).shows(PlayerPart.VOLUME))
        assertTrue(hiddenDefault.copy(volumeControl = VolumeControl.PRISM).shows(PlayerPart.VOLUME))
    }

    @Test
    fun playerCoverAlignment_matchesTitleAndSeekbarWidthWithZeroOverflow() {
        val referenceWidth = androidx.compose.ui.unit.Dp(330f) // e.g., 390dp phone - 2 * 30dp PLAYER_GUTTER
        val slotHeight = androidx.compose.ui.unit.Dp(520f)
        assertEquals(androidx.compose.ui.unit.Dp(0f), com.prism.music.ui.player.NOCT_GALLERY_ART_EXTRA_DP)
        val (artWidth, artHeight) = com.prism.music.ui.player.coverBox(
            maxWidth = referenceWidth,
            maxHeight = slotHeight,
            extra = com.prism.music.ui.player.NOCT_GALLERY_ART_EXTRA_DP,
            full = false,
        )
        assertEquals(referenceWidth, artWidth)
        assertEquals(referenceWidth, artHeight)
    }
}
