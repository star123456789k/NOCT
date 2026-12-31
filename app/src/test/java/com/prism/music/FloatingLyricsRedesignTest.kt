package com.prism.music

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.prism.music.custom.FloatingLeftAccessory
import com.prism.music.custom.FloatingLyricsConfig
import com.prism.music.custom.FloatingLyricsController
import com.prism.music.custom.FloatingLyricsMode
import com.prism.music.custom.FloatingLyricsNotification
import com.prism.music.custom.FloatingLyricsOverlayView
import com.prism.music.custom.FloatingLyricsSettings
import com.prism.music.custom.FloatingLyricsToggleReceiver
import com.prism.music.custom.buildKaraokeSweepText
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FloatingLyricsRedesignTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(FloatingLyricsSettings.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        FloatingLyricsSettings.reload(context)
    }

    @Test
    fun defaultsAndModeToggle_matchNoctSpecification() {
        val cfg = FloatingLyricsSettings.get(context)
        assertFalse(cfg.enabled)
        assertEquals(FloatingLyricsMode.OPTICAL_PILL, cfg.mode)
        assertEquals(FloatingLeftAccessory.ALBUM_ART, cfg.leftAccessory)
        assertTrue(cfg.showTranslation)
        assertEquals(1.0f, cfg.fontScale, 0.001f)
        assertFalse(cfg.touchThrough)
        assertTrue(cfg.dockedTop)

        assertEquals(FloatingLyricsMode.CINEMA_HUD, FloatingLyricsMode.OPTICAL_PILL.toggled())
        assertEquals(FloatingLyricsMode.OPTICAL_PILL, FloatingLyricsMode.CINEMA_HUD.toggled())
    }

    @Test
    fun settingsPersistence_clampsRangesAndMigratesLegacyKeys() {
        // Legacy keys from previous build migrate cleanly
        context.getSharedPreferences(FloatingLyricsSettings.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("show_album_art", false)
            .putFloat("orig_text_scale", 1.22f)
            .commit()
        FloatingLyricsSettings.reload(context)

        val migrated = FloatingLyricsSettings.get(context)
        assertEquals(FloatingLeftAccessory.EQUALIZER, migrated.leftAccessory)
        assertEquals(1.22f, migrated.fontScale, 0.001f)

        // Saving out-of-range values clamps safely
        FloatingLyricsSettings.save(
            context,
            migrated.copy(
                enabled = true,
                mode = FloatingLyricsMode.CINEMA_HUD,
                fontScale = 3.5f,
                dockedTop = false,
                posXFraction = 1.8f,
                posYDp = -40f,
            ),
        )
        FloatingLyricsSettings.reload(context)
        val saved = FloatingLyricsSettings.get(context)
        assertTrue(saved.enabled)
        assertEquals(FloatingLyricsMode.CINEMA_HUD, saved.mode)
        assertEquals(FloatingLyricsConfig.FONT_SCALE_RANGE.endInclusive, saved.fontScale, 0.001f)
        assertFalse(saved.dockedTop)
        assertEquals(FloatingLyricsConfig.POS_X_RANGE.endInclusive, saved.posXFraction, 0.001f)
        assertEquals(FloatingLyricsConfig.POS_Y_DP_RANGE.start, saved.posYDp, 0.001f)

        // resetAppearance restores defaults while preserving enabled/behavior flags
        FloatingLyricsSettings.resetAppearance(context)
        val reset = FloatingLyricsSettings.get(context)
        assertTrue(reset.enabled)
        assertEquals(FloatingLyricsMode.OPTICAL_PILL, reset.mode)
        assertEquals(FloatingLeftAccessory.ALBUM_ART, reset.leftAccessory)
        assertTrue(reset.dockedTop)
        assertEquals(1.0f, reset.fontScale, 0.001f)
    }

    @Test
    fun karaokeSweepText_handlesEdgesAndFeatheredMidpoint() {
        val sung = Color.White
        val upcoming = Color(0xFF8A8A98)

        assertEquals("", buildKaraokeSweepText("", 0.5f, sung, upcoming).text)

        val start = buildKaraokeSweepText("Silver light", 0f, sung, upcoming)
        assertEquals("Silver light", start.text)
        assertEquals(1, start.spanStyles.size)
        assertEquals(upcoming, start.spanStyles.first().item.color)

        val end = buildKaraokeSweepText("Silver light", 1f, sung, upcoming)
        assertEquals(1, end.spanStyles.size)
        assertEquals(sung, end.spanStyles.first().item.color)

        val mid = buildKaraokeSweepText("Underneath the silver sky", 0.5f, sung, upcoming)
        assertEquals("Underneath the silver sky", mid.text)
        assertTrue("Midpoint should contain sung + feather + upcoming spans", mid.spanStyles.size >= 3)
        assertEquals(sung, mid.spanStyles.first().item.color)
        assertEquals(upcoming, mid.spanStyles.last().item.color)
    }

    @Test
    fun controllerKaraokeProgress_computesWordSyncedAndLineSyncedAccurately() {
        val wordLine = LyricLine(
            timeMs = 1_000L,
            text = "Hello world",
            endMs = 3_000L,
            words = listOf(
                LyricWord(1_000L, 2_000L, "Hello "),
                LyricWord(2_000L, 3_000L, "world"),
            ),
        )
        assertEquals(0f, FloatingLyricsController.computeKaraokeProgress(wordLine, 900L), 0.01f)
        assertTrue(FloatingLyricsController.computeKaraokeProgress(wordLine, 2_000L) in 0.50f..0.60f)
        assertEquals(1f, FloatingLyricsController.computeKaraokeProgress(wordLine, 3_100L), 0.01f)

        val plainLine = LyricLine(timeMs = 10_000L, text = "Line synced", endMs = 14_000L)
        assertEquals(0f, FloatingLyricsController.computeKaraokeProgress(plainLine, 10_000L), 0.01f)
        assertEquals(0.5f, FloatingLyricsController.computeKaraokeProgress(plainLine, 12_000L), 0.01f)
        assertEquals(1f, FloatingLyricsController.computeKaraokeProgress(plainLine, 14_500L), 0.01f)
    }

    @Test
    fun instrumentalAutoCollapse_detectsGapBlankAndLongSilence() {
        val lines = listOf(
            LyricLine(0L, "", 5_000L, isGap = true),
            LyricLine(5_000L, "First verse line", 8_000L),
            LyricLine(20_000L, "Second verse line", 24_000L),
        )

        assertTrue(FloatingLyricsController.shouldCollapseToInstrumental(lines, -1, 1_000L))
        assertTrue(FloatingLyricsController.shouldCollapseToInstrumental(lines, 0, 2_000L))
        assertFalse(FloatingLyricsController.shouldCollapseToInstrumental(lines, 1, 6_500L))
        // Long instrumental silence after line 1 ended (8s + 2.2s < 12s, next line at 20s > 3s away)
        assertTrue(FloatingLyricsController.shouldCollapseToInstrumental(lines, 1, 12_000L))
        assertFalse(FloatingLyricsController.shouldCollapseToInstrumental(lines, 2, 21_500L))
    }

    @Test
    fun magneticTopDocking_snapsWithinThresholdAndPersistsFreeCoordinates() {
        val density = 3.0f
        val dockTopYPx = 120
        // Inside 44.dp snap zone -> snaps to top punch-hole
        assertTrue(FloatingLyricsController.isWithinTopDockZone(dragYPx = 120, dockTopYPx = dockTopYPx, density = density))
        assertTrue(FloatingLyricsController.isWithinTopDockZone(dragYPx = 240, dockTopYPx = dockTopYPx, density = density))
        // Dragged clearly downward -> unsnaps
        assertFalse(FloatingLyricsController.isWithinTopDockZone(dragYPx = 320, dockTopYPx = dockTopYPx, density = density))

        val (xFrac, yDp) = FloatingLyricsController.computeFreePositionFromWindowCoords(
            windowX = 108,
            windowY = 450,
            screenWidthPx = 1080,
            density = density,
        )
        assertEquals(0.6f, xFrac, 0.005f)
        assertEquals(150f, yDp, 0.5f)
    }

    @Test
    fun unlockSafetyReceiver_unlocksTouchThroughWithoutTrappingUser() {
        FloatingLyricsSettings.save(
            context,
            FloatingLyricsConfig(enabled = true, touchThrough = true),
        )
        assertTrue(FloatingLyricsSettings.get(context).touchThrough)

        val receiver = FloatingLyricsToggleReceiver()
        receiver.onReceive(context, Intent(FloatingLyricsNotification.ACTION_UNLOCK))

        val unlocked = FloatingLyricsSettings.get(context)
        assertTrue("Unlock keeps floating lyrics enabled", unlocked.enabled)
        assertFalse("Unlock immediately clears touchThrough", unlocked.touchThrough)

        // Toggling off clears both enabled and touchThrough
        FloatingLyricsSettings.update(context) { it.copy(touchThrough = true) }
        receiver.onReceive(context, Intent(FloatingLyricsNotification.ACTION_TOGGLE))
        val turnedOff = FloatingLyricsSettings.get(context)
        assertFalse(turnedOff.enabled)
        assertFalse(turnedOff.touchThrough)
    }

    @Test
    fun overlayView_nativeBlurActiveOnlyForOpticalPillWhenSupported() {
        val view = FloatingLyricsOverlayView(
            context = context,
            onPrev = {},
            onPlayPause = {},
            onNext = {},
            onLock = {},
            onToggleMode = {},
            onClose = {},
            onOpenApp = {},
            onDragStart = {},
            onDragMove = { _, _ -> false },
            onDragEnd = {},
            onHudExpandedChanged = {},
        )
        assertFalse(view.isNativeWindowBlurActive())

        view.setCrossWindowBlurEnabled(true)
        view.applyConfig(FloatingLyricsConfig(enabled = true, mode = FloatingLyricsMode.OPTICAL_PILL))
        assertTrue(view.isNativeWindowBlurActive())
        val blurDrawable = view.buildWindowBlurBackgroundDrawable()
        assertTrue("Window blur drawable must not be aliased to overlay view background", view.background !== blurDrawable)
        assertEquals(6f, FloatingLyricsOverlayView.NOCT_PILL_CORNER_RADIUS_DP, 0.01f)
        assertEquals(
            FloatingLyricsOverlayView.NOCT_PILL_CORNER_RADIUS_DP * context.resources.displayMetrics.density,
            blurDrawable.cornerRadius,
            0.5f,
        )

        // Cinema HUD never activates box blur
        view.applyConfig(FloatingLyricsConfig(enabled = true, mode = FloatingLyricsMode.CINEMA_HUD))
        assertFalse(view.isNativeWindowBlurActive())

        // Unsupported device falls back cleanly to Anodized Smoked Obsidian (#1E1E24@0.94f -> #111115@0.96f)
        view.applyConfig(FloatingLyricsConfig(enabled = true, mode = FloatingLyricsMode.OPTICAL_PILL))
        view.setCrossWindowBlurEnabled(false)
        assertFalse(view.isNativeWindowBlurActive())
        assertEquals(Color(0xFF1E1E24), FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_TOP_COLOR)
        assertEquals(Color(0xFF111115), FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_BOTTOM_COLOR)
        assertEquals(0.94f, FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_TOP_ALPHA, 0.001f)
        assertEquals(0.96f, FloatingLyricsOverlayView.NOCT_PILL_FALLBACK_BOTTOM_ALPHA, 0.001f)

        val controllerSrc = java.io.File("src/main/java/com/prism/music/custom/FloatingLyricsController.kt").let {
            if (it.exists()) it else java.io.File("app/src/main/java/com/prism/music/custom/FloatingLyricsController.kt")
        }.readText()
        assertTrue(controllerSrc.contains("PowerManager.ACTION_POWER_SAVE_MODE_CHANGED"))

        view.onDetached()
    }

    @Test
    fun syncedLyricsValidationAndRetryPolicy_handlePlainCacheAndEmptyRetry() {
        val src = com.prism.music.data.prefs.LyricsSource.LRCLIB
        val plain = com.prism.music.data.lyrics.Lyrics(
            source = src,
            synced = false,
            lines = listOf(LyricLine(0L, "Unsynced lyric line")),
        )
        val blankSynced = com.prism.music.data.lyrics.Lyrics(
            source = src,
            synced = true,
            lines = listOf(LyricLine(0L, "", isGap = true), LyricLine(2_000L, "   ")),
        )
        val validSynced = com.prism.music.data.lyrics.Lyrics(
            source = src,
            synced = true,
            lines = listOf(LyricLine(0L, "", isGap = true), LyricLine(3_000L, "Real synced line")),
        )

        assertFalse(FloatingLyricsController.isUsableSyncedLyrics(null))
        assertFalse(FloatingLyricsController.isUsableSyncedLyrics(plain))
        assertFalse(FloatingLyricsController.isUsableSyncedLyrics(blankSynced))
        assertTrue(FloatingLyricsController.isUsableSyncedLyrics(validSynced))

        val cooldown = FloatingLyricsController.EMPTY_RETRY_COOLDOWN_MS
        // Initial load always runs unless already in flight
        assertTrue(
            FloatingLyricsController.shouldLoadResources(
                songId = "songA",
                loadedSongId = null,
                hasSyncedLyrics = false,
                loadJobActive = false,
                lastEmptySongId = null,
                lastEmptyAtMs = 0L,
                nowMs = 1_000L,
            ),
        )
        assertFalse(
            FloatingLyricsController.shouldLoadResources(
                songId = "songA",
                loadedSongId = null,
                hasSyncedLyrics = false,
                loadJobActive = true,
                lastEmptySongId = null,
                lastEmptyAtMs = 0L,
                nowMs = 1_000L,
            ),
        )
        // Avoid spamming within cooldown after empty result
        assertFalse(
            FloatingLyricsController.shouldLoadResources(
                songId = "songA",
                loadedSongId = "songA",
                hasSyncedLyrics = false,
                loadJobActive = false,
                lastEmptySongId = "songA",
                lastEmptyAtMs = 1_000L,
                nowMs = 1_000L + cooldown - 1L,
            ),
        )
        // Retry allowed once cooldown elapses
        assertTrue(
            FloatingLyricsController.shouldLoadResources(
                songId = "songA",
                loadedSongId = "songA",
                hasSyncedLyrics = false,
                loadJobActive = false,
                lastEmptySongId = "songA",
                lastEmptyAtMs = 1_000L,
                nowMs = 1_000L + cooldown,
            ),
        )
        // Retry allowed immediately when OFF->ON clears lastEmptySongId
        assertTrue(
            FloatingLyricsController.shouldLoadResources(
                songId = "songA",
                loadedSongId = "songA",
                hasSyncedLyrics = false,
                loadJobActive = false,
                lastEmptySongId = null,
                lastEmptyAtMs = 1_000L,
                nowMs = 1_100L,
            ),
        )
        // Already loaded usable synced lyrics for same song -> skip reload
        assertFalse(
            FloatingLyricsController.shouldLoadResources(
                songId = "songA",
                loadedSongId = "songA",
                hasSyncedLyrics = true,
                loadJobActive = false,
                lastEmptySongId = null,
                lastEmptyAtMs = 0L,
                nowMs = 10_000L,
            ),
        )
    }
}
