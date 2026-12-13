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
import com.prism.music.custom.LocalPrismDesignTokens
import com.prism.music.custom.PrismDesignTokens
import com.prism.music.custom.VisualThemeStyle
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
        tokens: PrismDesignTokens,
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
                    LocalPrismDesignTokens provides tokens,
                ) {
                    val modalOverlayOpen by CustomMoodEffects.overlayPausedFlow.collectAsState()
                    val mainPrismTokens = LocalPrismDesignTokens.current
                    val modalGlassEnabled = CustomLiquidGlass.isEnabled()
                    val modalBackdropBlurEnabled = modalOverlayOpen &&
                        (modalGlassEnabled || mainPrismTokens.isPrismSynth)
                    val modalBackdropBlur by animateDpAsState(
                        targetValue = when {
                            !modalBackdropBlurEnabled -> 0.dp
                            mainPrismTokens.isCrystalCut -> CustomLiquidGlass.CRYSTAL_MODAL_BACKDROP_BLUR_DP.dp
                            else -> CustomLiquidGlass.MODAL_BACKDROP_BLUR_DP.dp
                        },
                        animationSpec = tween(220),
                        label = "modalBackdropBlur",
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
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
                            ) { close ->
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
    fun actionSheet_rendersInPrismSynthCrystalCutWithoutCrash() {
        renderInFullShell(
            PrismDesignTokens.resolve(
                style = VisualThemeStyle.PRISM_SYNTH,
                intensityLevel = 1,
                crystalCutEnabled = true,
            ),
        )
    }

    @Test
    fun actionSheet_rendersInPrismSynthObsidianWithoutCrash() {
        renderInFullShell(
            PrismDesignTokens.resolve(
                style = VisualThemeStyle.PRISM_SYNTH,
                intensityLevel = 1,
                crystalCutEnabled = false,
            ),
        )
    }

    @Test
    fun actionSheet_rendersInLiquidGlassWithoutCrash() {
        renderInFullShell(
            PrismDesignTokens.resolve(
                style = VisualThemeStyle.LIQUID_GLASS,
                intensityLevel = 1,
                crystalCutEnabled = false,
            ),
        )
    }

    @Test
    fun actionSheet_rendersWithGlassOffWithoutCrash() {
        renderInFullShell(
            tokens = PrismDesignTokens.resolve(
                style = VisualThemeStyle.LIQUID_GLASS,
                intensityLevel = 1,
                crystalCutEnabled = false,
            ),
            settings = AppSettings(liquidGlass = false, frostedGlass = false),
        )
    }

    @Test
    fun customLiquidGlassHelpers_toggleCrystalAndGlassWithoutSlotTableCrash() {
        var liquidGlass by mutableStateOf(false)
        var crystalCut by mutableStateOf(false)
        composeRule.setContent {
            val tokens = PrismDesignTokens.resolve(
                style = if (crystalCut) VisualThemeStyle.PRISM_SYNTH else VisualThemeStyle.LIQUID_GLASS,
                intensityLevel = 1,
                crystalCutEnabled = crystalCut,
            )
            PrismTheme(
                settings = AppSettings(liquidGlass = liquidGlass, frostedGlass = false),
                artworkColor = Color(0xFF4A90E2),
            ) {
                CompositionLocalProvider(LocalPrismDesignTokens provides tokens) {
                    val enabled = CustomLiquidGlass.isEnabled()
                    val crystal = CustomLiquidGlass.isCrystalTone()
                    val scale = CustomLiquidGlass.intensityScale()
                    val optics = CustomLiquidGlass.visualizerOpticsStrength()
                    val crystalViz = CustomLiquidGlass.crystalVisualizerStrength()
                    val scrim = CustomLiquidGlass.readingSheetScrimColor()
                    Text("$enabled:$crystal:$scale:$optics:$crystalViz:${scrim.alpha}")
                }
            }
        }
        composeRule.waitForIdle()
        liquidGlass = true
        composeRule.waitForIdle()
        crystalCut = true
        composeRule.waitForIdle()
        liquidGlass = false
        composeRule.waitForIdle()
        crystalCut = false
        composeRule.waitForIdle()
    }
}
