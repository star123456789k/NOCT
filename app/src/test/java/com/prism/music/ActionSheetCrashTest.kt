package com.prism.music

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.custom.CustomMoodEffects
import com.prism.music.custom.LocalExtendedHazeState
import com.prism.music.data.prefs.AppSettings
import com.prism.music.ui.components.ActionGroup
import com.prism.music.ui.components.ActionHeader
import com.prism.music.ui.components.ActionItem
import com.prism.music.ui.components.ActionSheet
import com.prism.music.ui.components.QuickActions
import com.prism.music.ui.components.SheetIconButton
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalHazeState
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.PrismTheme
import com.prism.music.ui.theme.glassSource
import com.prism.music.ui.theme.obsidian.ObsidianTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActionSheetCrashTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderInFullShell(
        settings: AppSettings = AppSettings(),
        withArtUrl: Boolean = true,
    ) {
        var openSheet by mutableStateOf(false)
        composeRule.setContent {
            PrismTheme(settings = settings, artworkColor = Color(0xFF4A90E2)) {
                val haze = remember { HazeState() }
                val extHaze = remember { HazeState() }
                CompositionLocalProvider(
                    LocalHazeState provides haze,
                    LocalExtendedHazeState provides extHaze,
                ) {
                    val modalOverlayOpen by CustomMoodEffects.overlayPausedFlow.collectAsState()
                    val modalGlassEnabled = CustomLiquidGlass.isEnabled()
                    val modalBackdropBlurEnabled = modalOverlayOpen && modalGlassEnabled
                    val modalBackdropBlur by animateDpAsState(
                        targetValue = if (modalBackdropBlurEnabled) CustomLiquidGlass.MODAL_BACKDROP_BLUR_DP.dp else 0.dp,
                        animationSpec = tween(220),
                        label = "modalBackdropBlur",
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(ObsidianTheme.colors.canvas)
                            .then(
                                if (modalBackdropBlur > 0.5.dp) {
                                    Modifier.blur(modalBackdropBlur, BlurredEdgeTreatment.Rectangle)
                                } else Modifier,
                            ),
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .glassSource(haze, true, MaterialTheme.colorScheme.background),
                        ) {
                            Box(Modifier.fillMaxSize().hazeSource(extHaze)) {
                                Text("Background content")
                            }
                            GlassSurface(
                                modifier = Modifier.fillMaxWidth().height(64.dp),
                                scrimFloor = true,
                            ) {
                                Text("MiniPlayer")
                            }
                        }
                        if (openSheet) {
                            ActionSheet(
                                art = if (withArtUrl) "https://example.com/cover.jpg" else null,
                                onDismiss = { openSheet = false },
                            ) { _ ->
                                ActionHeader(
                                    art = if (withArtUrl) "https://example.com/cover.jpg" else null,
                                    title = "Test Song",
                                    subtitle = "Test Artist",
                                ) {
                                    SheetIconButton(PrismIcons.Heart, "Like", active = true) {}
                                    SheetIconButton(PrismIcons.Share, "Share", active = false) {}
                                }
                                QuickActions(
                                    items = listOf(
                                        ActionItem(PrismIcons.Play, "Play") {},
                                        ActionItem(PrismIcons.Shuffle, "Shuffle") {},
                                        ActionItem(PrismIcons.PlaylistPlay, "Next") {},
                                        ActionItem(PrismIcons.QueueMusic, "Queue") {},
                                    ),
                                    unifiedTone = true,
                                ) {}
                                ActionGroup(
                                    title = "Group",
                                    items = listOf(
                                        ActionItem(PrismIcons.Download, "Download", value = "Ready") {},
                                        ActionItem(PrismIcons.AnimatedCover, "Canvas", toggle = true, active = true) {},
                                        ActionItem(PrismIcons.Translate, "AI Batch", subtitle = "Subtitle line") {},
                                        ActionItem(PrismIcons.Delete, "Delete", danger = true) {},
                                    ),
                                ) {}
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        repeat(2) {
            openSheet = true
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
            openSheet = false
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
        }
    }

    @Test
    fun actionSheet_rendersInObsidianSmokedGlassWithoutCrash() {
        renderInFullShell(settings = AppSettings(liquidGlass = true, frostedGlass = false))
    }

    @Test
    fun actionSheet_rendersWithoutArtworkUrlWithoutCrash() {
        renderInFullShell(settings = AppSettings(liquidGlass = true, frostedGlass = false), withArtUrl = false)
    }

    @Test
    fun actionSheet_rendersWithGlassOffWithoutCrash() {
        renderInFullShell(settings = AppSettings(liquidGlass = false, frostedGlass = false))
    }

    @Test
    fun customLiquidGlassHelpers_toggleGlassWithoutSlotTableCrash() {
        var liquidGlass by mutableStateOf(false)
        composeRule.setContent {
            PrismTheme(
                settings = AppSettings(liquidGlass = liquidGlass, frostedGlass = false),
                artworkColor = Color(0xFF4A90E2),
            ) {
                val enabled = CustomLiquidGlass.isEnabled()
                val scale = CustomLiquidGlass.intensityScale()
                val optics = CustomLiquidGlass.visualizerOpticsStrength()
                val scrim = CustomLiquidGlass.readingSheetScrimColor()
                Text("$enabled:$scale:$optics:${scrim.alpha}")
            }
        }
        composeRule.waitForIdle()
        liquidGlass = true
        composeRule.waitForIdle()
        liquidGlass = false
        composeRule.waitForIdle()
    }
}
