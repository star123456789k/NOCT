package com.prism.music

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.prism.music.custom.CustomMoodEffects
import com.prism.music.custom.GlobalAppMoodState
import com.prism.music.custom.LocalGlobalAppMoodState
import com.prism.music.custom.MoodEffectTheme
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.Navigator
import com.prism.music.ui.Routes
import com.prism.music.ui.components.LocalHiddenByPlayer
import com.prism.music.ui.components.LocalMusicPlaying
import com.prism.music.ui.components.LocalPlayerCover
import com.prism.music.ui.components.LocalRowMarks
import com.prism.music.ui.components.LocalSongSelection
import com.prism.music.ui.components.PlayerCover
import com.prism.music.ui.components.SongSelection
import com.prism.music.ui.components.rememberRowMarks
import com.prism.music.ui.screens.HomeScreen
import com.prism.music.ui.screens.LibraryScreen
import com.prism.music.ui.theme.BackdropScreen
import com.prism.music.ui.theme.LocalChromeStart
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalHazeState
import com.prism.music.ui.theme.PrismTheme
import com.prism.music.ui.theme.ScreenBackdrop
import com.prism.music.ui.theme.glassSource
import com.prism.music.ui.theme.obsidian.NoctMotion
import com.prism.music.ui.theme.obsidian.NoctNavDestinationFrame
import com.prism.music.ui.theme.obsidian.NoctNavTransitionKind
import com.prism.music.ui.theme.obsidian.NoctNavTransitionRegistry
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeLibrarySwitchStabilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rapidHomeLibraryTabSwitching_completesWithoutFreezeOrCrash() {
        val app = RuntimeEnvironment.getApplication() as PrismApp
        val c = app.container
        lateinit var navCtrl: NavHostController
        lateinit var selectTabFn: (String) -> Unit
        lateinit var navInstance: Navigator

        composeRule.setContent {
            val settings by c.settings.flow.collectAsState()
            val navController = rememberNavController()
            navCtrl = navController
            val haze = rememberHazeState()
            val navigator = remember(navController) {
                Navigator(navController, openPlayer = {}, playMix = {})
            }
            navInstance = navigator
            val tabRoutesList = listOf(Routes.HOME, Routes.EXPLORE, Routes.REPLAY, Routes.LIBRARY, Routes.SEARCH)
            val root = remember { Routes.HOME }

            val selectTab: (String) -> Unit = { r ->
                if (navController.currentDestination != null) {
                    val tabRoutes = tabRoutesList.toSet()
                    val stack = navController.currentBackStack.value.mapNotNull { it.destination.route?.substringBefore('?') }
                    val topRoute = stack.lastOrNull()
                    val currentTab = stack.drop(1).firstOrNull { it in tabRoutes } ?: root
                    runCatching {
                        when {
                            r == root -> when {
                                stack.size == 1 && topRoute == root -> Unit
                                root in stack -> navController.popBackStack(root, inclusive = false, saveState = true)
                                else -> navController.navigate(root) {
                                    popUpTo(navController.graph.id) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                            r == currentTab -> if (topRoute != r) navController.popBackStack(r, inclusive = false)
                            else -> navController.navigate(r) {
                                popUpTo(root) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                }
            }
            selectTabFn = selectTab
            val selectTabNow by rememberUpdatedState(selectTab)
            val tabsNow by rememberUpdatedState(tabRoutesList)
            SideEffect {
                navigator.tabOpener = { target ->
                    val clean = com.prism.music.ui.normalizedRoute(target)
                    val match = tabsNow.firstOrNull { it == clean }
                    if (match != null) {
                        selectTabNow(match)
                        true
                    } else false
                }
            }

            PrismTheme(settings = settings, artworkColor = null) {
                val playerCover = remember { PlayerCover() }
                val hiddenByPlayer = remember(playerCover) { { playerCover.hides } }
                val globalAppMoodState = remember { GlobalAppMoodState() }
                val musicPlaying = c.player.isPlaying.collectAsState()
                val playingNow = remember(musicPlaying) { { musicPlaying.value } }
                val rowMarks = rememberRowMarks(c.library.likedIds, c.downloadState, c.downloadStandIns, c.videoState) { false }
                val selection = remember { SongSelection() }
                val backStack by navController.currentBackStackEntryAsState()
                @Suppress("UNUSED_VARIABLE")
                val route = backStack?.destination?.route

                CompositionLocalProvider(
                    LocalContainer provides c,
                    LocalRowMarks provides rowMarks,
                    LocalSongSelection provides selection,
                    LocalPlayerCover provides playerCover,
                    LocalMusicPlaying provides playingNow,
                    LocalGlobalAppMoodState provides globalAppMoodState,
                    LocalNavigator provides navigator,
                    LocalHazeState provides haze,
                    LocalChromeStart provides 0.dp,
                    LocalHiddenByPlayer provides hiddenByPlayer,
                ) {
                    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    val tabEnterOffsetYPx = with(LocalDensity.current) {
                        NoctMotion.TAB_ENTER_TRANSLATION_Y_DP.roundToPx()
                    }
                    val activeTabRoutes = remember(tabRoutesList) {
                        tabRoutesList.map { NoctMotion.normalizeRoute(it) }.toSet()
                    }
                    val navTransitionRegistry = remember { NoctNavTransitionRegistry() }

                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .glassSource(haze, true, MaterialTheme.colorScheme.background),
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = Routes.HOME,
                            enterTransition = {
                                val isTab = NoctMotion.isBottomTabTransition(initialState.destination.route, targetState.destination.route, activeTabRoutes)
                                navTransitionRegistry.record(initialState.id, targetState.id, if (isTab) NoctNavTransitionKind.TAB else NoctNavTransitionKind.PUSH)
                                if (isTab) NoctMotion.tabEnterTransition(false, tabEnterOffsetYPx) else NoctMotion.pushEnterTransition(false, isRtl)
                            },
                            exitTransition = {
                                val isTab = NoctMotion.isBottomTabTransition(initialState.destination.route, targetState.destination.route, activeTabRoutes)
                                navTransitionRegistry.record(initialState.id, targetState.id, if (isTab) NoctNavTransitionKind.TAB else NoctNavTransitionKind.PUSH)
                                if (isTab) NoctMotion.tabExitTransition(false) else NoctMotion.pushExitTransition(false, isRtl)
                            },
                            popEnterTransition = {
                                val isTab = NoctMotion.isBottomTabTransition(initialState.destination.route, targetState.destination.route, activeTabRoutes)
                                navTransitionRegistry.record(initialState.id, targetState.id, if (isTab) NoctNavTransitionKind.TAB else NoctNavTransitionKind.POP)
                                if (isTab) NoctMotion.tabEnterTransition(false, tabEnterOffsetYPx) else NoctMotion.popEnterTransition(false, isRtl)
                            },
                            popExitTransition = {
                                val isTab = NoctMotion.isBottomTabTransition(initialState.destination.route, targetState.destination.route, activeTabRoutes)
                                navTransitionRegistry.record(initialState.id, targetState.id, if (isTab) NoctNavTransitionKind.TAB else NoctNavTransitionKind.POP)
                                if (isTab) NoctMotion.tabExitTransition(false) else NoctMotion.popExitTransition(false, isRtl)
                            },
                        ) {
                            composable(Routes.HOME) { entry ->
                                NoctNavDestinationFrame(entry.id, navTransitionRegistry, isRtl, false) {
                                    ScreenBackdrop(BackdropScreen.HOME) { HomeScreen(80.dp) }
                                }
                            }
                            composable(Routes.LIBRARY) { entry ->
                                NoctNavDestinationFrame(entry.id, navTransitionRegistry, isRtl, false) {
                                    ScreenBackdrop(BackdropScreen.LIBRARY) { LibraryScreen(80.dp) }
                                }
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(Routes.HOME, navCtrl.currentBackStackEntry?.destination?.route)

        // 1. Settled switches (Home -> Library via tab and via goTab, repeated active-tab taps, back to Home)
        repeat(6) { idx ->
            composeRule.runOnIdle {
                if (idx % 2 == 0) selectTabFn(Routes.LIBRARY) else navInstance.goTab(Routes.LIBRARY)
            }
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
            assertEquals(Routes.LIBRARY, navCtrl.currentBackStackEntry?.destination?.route)

            // Tapping the already-active tab repeatedly must be a safe no-op.
            composeRule.runOnIdle { selectTabFn(Routes.LIBRARY) }
            composeRule.waitForIdle()
            assertEquals(Routes.LIBRARY, navCtrl.currentBackStackEntry?.destination?.route)

            composeRule.runOnIdle { selectTabFn(Routes.HOME) }
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
            assertEquals(Routes.HOME, navCtrl.currentBackStackEntry?.destination?.route)
        }

        // 2. Rapid mid-transition toggles (simulating fast back-and-forth taps while 240ms transition is mid-flight)
        composeRule.mainClock.autoAdvance = false
        repeat(20) {
            composeRule.runOnUiThread { selectTabFn(Routes.LIBRARY) }
            composeRule.mainClock.advanceTimeBy(45L)
            composeRule.runOnUiThread { selectTabFn(Routes.HOME) }
            composeRule.mainClock.advanceTimeBy(45L)
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        assertEquals(Routes.HOME, navCtrl.currentBackStackEntry?.destination?.route)
        composeRule.runOnIdle { selectTabFn(Routes.LIBRARY) }
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.waitForIdle()
        assertEquals(Routes.LIBRARY, navCtrl.currentBackStackEntry?.destination?.route)
    }

    @Test
    fun syncExistingAiCaches_isNonBlockingForConcurrentReadsAndShortCircuits() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val cacheDir = File(ctx.filesDir, "ai_mood_effect_cache").apply { mkdirs() }
        cacheDir.listFiles()?.forEach { it.delete() }
        CustomMoodEffects.reloadFromDisk(ctx)

        val songs = (1..300).map { i ->
            Song(
                id = "song_id_$i",
                title = "Track $i",
                artists = listOf(ArtistRef("a$i", "Artist $i")),
                durationSec = 200,
            )
        }

        // Write 100 legacy cache files (without songId field, so hash matching is exercised)
        fun md5(s: String): String =
            MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        for (i in 1..100) {
            val hash = md5("song_id_$i")
            val json = JSONObject().apply {
                put("theme", MoodEffectTheme.entries.first().name)
                put("keyword", "night")
                put("savedAt", 1_700_000_000_000L + i)
            }
            File(cacheDir, "v4_${hash}_0.json").writeText(json.toString())
        }

        assertTrue(CustomMoodEffects.hasAnyAiCacheFiles(ctx))

        val syncJob = async(Dispatchers.IO) {
            CustomMoodEffects.syncExistingAiCaches(ctx, songs)
        }
        // Repeatedly read mood summaries concurrently (simulates main thread composition during sync)
        var maxReadMs = 0L
        repeat(20) {
            val t0 = SystemClock.elapsedRealtime()
            CustomMoodEffects.getMoodCollectionSummaries(ctx)
            val dt = SystemClock.elapsedRealtime() - t0
            if (dt > maxReadMs) maxReadMs = dt
            Thread.sleep(2L)
        }
        syncJob.await()

        assertTrue("Main-thread mood summary read stalled on indexLock: ${maxReadMs}ms", maxReadMs < 100L)

        val summaries = CustomMoodEffects.getMoodCollectionSummaries(ctx)
        assertEquals(100, summaries.sumOf { it.second.size })

        // Calling syncExistingAiCaches again with the same songs (e.g., returning to Library tab) must short-circuit quickly
        val tSecond = SystemClock.elapsedRealtime()
        CustomMoodEffects.syncExistingAiCaches(ctx, songs)
        val secondElapsed = SystemClock.elapsedRealtime() - tSecond
        assertTrue("Second sync with unchanged songs took too long: ${secondElapsed}ms", secondElapsed < 50L)
    }

    @Test
    fun matteScreenBackdrop_doesNotTriggerRedundantDoubleCompositionOnSizeChange() {
        val app = RuntimeEnvironment.getApplication() as PrismApp
        val c = app.container
        var homeCompositions = 0
        var libraryCompositions = 0

        composeRule.setContent {
            val settings by c.settings.flow.collectAsState()
            PrismTheme(settings = settings, artworkColor = null) {
                CompositionLocalProvider(
                    LocalContainer provides c,
                    LocalChromeStart provides 0.dp,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        ScreenBackdrop(BackdropScreen.HOME) {
                            homeCompositions++
                            Box(Modifier.fillMaxSize())
                        }
                        ScreenBackdrop(BackdropScreen.LIBRARY) {
                            libraryCompositions++
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("HOME matte ScreenBackdrop should compose once, not recompose on size change", 1, homeCompositions)
        assertEquals("LIBRARY matte ScreenBackdrop should compose once, not recompose on size change", 1, libraryCompositions)
    }
}
