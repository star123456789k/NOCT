package com.prism.music.ui.screens

import com.prism.music.R
import com.prism.music.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.AppSettings
import com.prism.music.ui.components.Artwork
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.PrismUi
import com.prism.music.ui.theme.ThemeColors

/** How wide preview phones draw their content, in dp, whatever size they're shown at. */
private const val PHONE_DP = 360f

/** [s]'s type, corners, spacing and colors for what's inside, without touching the app's own theme. */
@Composable
fun LookTheme(s: AppSettings, dark: Boolean, content: @Composable (ThemeColors) -> Unit) {
    val c = rememberColors(s, dark)
    val typography = remember(s.fontChoice, s.fontStamp, s.type) { com.prism.music.ui.theme.appTypography(s) }
    val ui = remember(s.corners, s.shapes, s.uiDensity, s.cardSize, s.titleSize, s.reduceMotion) { PrismUi.from(s) }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalAppSettings provides s, LocalIsDark provides dark, LocalUi provides ui,
        LocalDensity provides Density(density.density, density.fontScale * s.textScale),
    ) {
        MaterialTheme(colorScheme = c.scheme, typography = typography, shapes = ui.materialShapes) {
            CompositionLocalProvider(LocalContentColor provides c.scheme.onBackground) { content(c) }
        }
    }
}

/** A phone [width] wide (twice as tall) showing [screen] drawn at [PHONE_DP] across. */
@Composable
fun PreviewPhone(width: Dp, modifier: Modifier = Modifier, screen: @Composable () -> Unit) {
    val shape = RoundedCornerShape(width * 0.12f)
    Box(
        modifier.size(width, width * 2.05f)
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f), shape),
    ) {
        val outer = LocalDensity.current
        val shrink = width.value / PHONE_DP
        CompositionLocalProvider(LocalDensity provides Density(outer.density * shrink, outer.fontScale)) {
            Box(Modifier.fillMaxSize()) { screen() }
        }
    }
}

/** A cover: the song's own, or a stand-in gradient. */
@Composable
internal fun StandIn(song: Song?, modifier: Modifier, shape: Shape, hues: List<Color>) {
    if (song?.thumbnail != null) Artwork(song.thumbnail, modifier, shape = shape, size = 226)
    else Box(modifier.clip(shape).background(Brush.linearGradient(hues)))
}

internal val standIns = listOf(
    listOf(Color(0xFF2B1F4A), Color(0xFFE0735A)), listOf(Color(0xFF0E3B4F), Color(0xFF3DDC97)),
    listOf(Color(0xFF3A1240), Color(0xFFFF7EB3)), listOf(Color(0xFF1B2A6B), Color(0xFF7CE0FF)),
    listOf(Color(0xFF4A2E10), Color(0xFFFFC75F)),
)

/** Sample sung line split into words with their spaces for lyrics settings previews. */
internal fun sampleLyricWords(): List<String> =
    Regex("\\S+\\s*").findAll(tr(R.string.every_color_finds_its_way)).map { it.value }.toList()
