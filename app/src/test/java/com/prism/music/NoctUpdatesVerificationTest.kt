package com.prism.music

import com.prism.music.data.imports.ImportSource
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.PlayerButton
import com.prism.music.ui.Routes
import com.prism.music.ui.player.PlayerActionSlot
import com.prism.music.ui.player.resolvePlayerActionSlots
import com.prism.music.ui.screens.SettingsSection
import com.prism.music.ui.screens.settings.SettingsMap
import com.prism.music.ui.tour.CoachActions
import com.prism.music.ui.tour.FirstSteps
import com.prism.music.ui.tour.GuideTours
import com.prism.music.ui.tour.TourAnchor
import com.prism.music.ui.tour.TourState
import com.prism.music.ui.tour.TourTopic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NoctUpdatesVerificationTest {

    @Test
    fun playerActionSlots_swapsCommentsAndVideoInDefaultAndCustomOrders() {
        val defaultSlots = resolvePlayerActionSlots(PlayerButton.DEFAULT, showCommentsButton = true)
        assertEquals(
            listOf(
                PlayerActionSlot.Button(PlayerButton.LYRICS),
                PlayerActionSlot.Button(PlayerButton.VIDEO),
                PlayerActionSlot.Comments,
                PlayerActionSlot.Button(PlayerButton.QUEUE),
            ),
            defaultSlots,
        )

        val customSlots = resolvePlayerActionSlots(
            listOf(PlayerButton.LYRICS, PlayerButton.QUEUE, PlayerButton.VIDEO),
            showCommentsButton = true,
        )
        assertEquals(
            listOf(
                PlayerActionSlot.Button(PlayerButton.LYRICS),
                PlayerActionSlot.Button(PlayerButton.VIDEO),
                PlayerActionSlot.Button(PlayerButton.QUEUE),
                PlayerActionSlot.Comments,
            ),
            customSlots,
        )

        val noVideoSlots = resolvePlayerActionSlots(
            listOf(PlayerButton.LYRICS, PlayerButton.QUEUE),
            showCommentsButton = true,
        )
        assertEquals(
            listOf(
                PlayerActionSlot.Button(PlayerButton.LYRICS),
                PlayerActionSlot.Comments,
                PlayerActionSlot.Button(PlayerButton.QUEUE),
            ),
            noVideoSlots,
        )

        val noCommentsSlots = resolvePlayerActionSlots(PlayerButton.DEFAULT, showCommentsButton = false)
        assertEquals(
            PlayerButton.DEFAULT.map { PlayerActionSlot.Button(it) },
            noCommentsSlots,
        )
    }

    @Test
    fun lastFm_removedFromImportsSettingsAndRouteAliases() {
        assertNull(ImportSource.of("lastfm"))
        assertTrue(ImportSource.entries.none { it.key.equals("lastfm", ignoreCase = true) })
        assertNull(SettingsSection.of("lastfm"))
        assertTrue(SettingsSection.entries.none { it.key.equals("lastfm", ignoreCase = true) })
        assertFalse("lastfm" in SettingsMap.aliases)
    }

    @Test
    fun firstSteps_allFeatureStepsAreInteractiveAndAdvanceOnUserAction() {
        val steps = FirstSteps.steps {}
        assertEquals(FirstSteps.COUNT, steps.size)
        assertEquals(FirstSteps.LOOKS_STEP, steps.lastIndex)

        // Step 0 is the concise intro card.
        assertFalse(steps[0].isInteractive)
        assertTrue(steps[0].allowNextImmediately)

        // Steps 1..8 must all be hands-on interactive missions with live spotlight anchors.
        val expectedAnchors = listOf(
            TourAnchor.QUICK_PICK,
            TourAnchor.MINI_PLAYER,
            TourAnchor.PLAYER_LYRICS,
            TourAnchor.PLAYER_QUEUE,
            TourAnchor.PLAYER_MORE,
            TourAnchor.PLAYER_LIKE,
            TourAnchor.LIBRARY_TAB,
            TourAnchor.SETTINGS_TAB,
        )
        expectedAnchors.forEachIndexed { offset, anchor ->
            val step = steps[offset + 1]
            assertTrue("Step ${offset + 1} must be interactive", step.isInteractive)
            assertFalse("Step ${offset + 1} must wait for user interaction", step.allowNextImmediately)
            assertEquals(anchor, step.anchor)
            assertNotNull(step.missionHint)
            assertTrue(step.missionHint!!.isNotBlank())
        }

        val song = Song(id = "song_1", title = "Night Drive")
        val actions = CoachActions()

        // Step 1: Play a song
        val stepPlay = steps[1]
        stepPlay.prep?.invoke(actions, TourState(route = Routes.HOME, playing = false))
        assertFalse(stepPlay.done(TourState(route = Routes.HOME, playing = false)))
        assertTrue(stepPlay.done(TourState(route = Routes.HOME, song = song, playing = true)))

        // Step 2: Open full player
        val stepPlayer = steps[2]
        assertFalse(stepPlayer.done(TourState(playerOpen = false, song = song)))
        assertTrue(stepPlayer.done(TourState(playerOpen = true, song = song)))

        // Step 3: Open lyrics
        val stepLyrics = steps[3]
        assertFalse(stepLyrics.done(TourState(playerOpen = true, lyricsOpen = false)))
        assertTrue(stepLyrics.done(TourState(playerOpen = true, lyricsOpen = true)))

        // Step 4: Open queue
        val stepQueue = steps[4]
        assertFalse(stepQueue.done(TourState(playerOpen = true, queueOpen = false)))
        assertTrue(stepQueue.done(TourState(playerOpen = true, queueOpen = true)))

        // Step 5: Open player ⋯ options
        val stepMore = steps[5]
        assertFalse(stepMore.done(TourState(playerOpen = true, playerOptionsOpen = false)))
        assertTrue(stepMore.done(TourState(playerOpen = true, playerOptionsOpen = true)))

        // Step 6: Like song
        val stepLike = steps[6]
        stepLike.prep?.invoke(actions, TourState(playerOpen = true, song = song, liked = emptySet()))
        assertFalse(stepLike.done(TourState(playerOpen = true, song = song, liked = emptySet())))
        assertTrue(stepLike.done(TourState(playerOpen = true, song = song, liked = setOf(song.id))))

        // Step 7: Open Library tab
        val stepLibrary = steps[7]
        assertFalse(stepLibrary.done(TourState(route = Routes.HOME)))
        assertTrue(stepLibrary.done(TourState(route = Routes.LIBRARY)))

        // Step 8: Open Settings tab
        val stepSettings = steps[8]
        assertFalse(stepSettings.done(TourState(route = Routes.LIBRARY)))
        assertTrue(stepSettings.done(TourState(route = Routes.SETTINGS)))
        assertTrue(stepSettings.done(TourState(route = FirstSteps.looksRoute)))
    }

    @Test
    fun guideTours_coversSevenInteractiveTopicsWithLiveAnchors() {
        val expectedTopics = setOf(
            TourTopic.PLAYING,
            TourTopic.LYRICS,
            TourTopic.LIBRARY,
            TourTopic.FINDING,
            TourTopic.SOUND,
            TourTopic.LOOKS,
            TourTopic.REPLAY,
        )
        assertEquals(expectedTopics, GuideTours.topics)
        for (topic in expectedTopics) {
            val steps = GuideTours.of(topic)
            assertTrue("Expected interactive steps for $topic", steps.isNotEmpty())
            assertTrue("All steps in $topic should be interactive", steps.all { it.isInteractive })
        }
    }
}
