package com.prism.music.ui.screens.settings

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.data.prefs.ButtonShape
import com.prism.music.data.prefs.CoverShape
import com.prism.music.tr
import com.prism.music.ui.components.PrismSlider
import com.prism.music.ui.components.PrismSwitch
import com.prism.music.ui.theme.AppIcon
import com.prism.music.ui.theme.AppIcons
import com.prism.music.ui.theme.CoverShapes
import com.prism.music.ui.theme.IconFill
import com.prism.music.ui.theme.IconPack
import com.prism.music.ui.theme.IconStyle
import com.prism.music.ui.theme.IconWeight
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.PrismTokens

/*
 * Settings → Text & icons (1.8.4): what the page's rows draw. The examples are the old Text and Icons & shapes pages'
 * (`OldTextIcons.kt`), drawn the same; they sit in pick sheets now.
 */

// ---------------------------------------------------------------------------- The icon style (kept apart from the settings)

/**
 * The icon style as saved ([IconStyle], plain preferences read as Prism starts) and the launcher icon, held for the
 * page: a change is saved for the next start, and [restart] says when what's saved isn't what's drawn.
 */
internal class IconChoices(private val context: Context) {
    var line by mutableStateOf(IconStyle.saved(context))
        private set
    var pack by mutableStateOf(IconStyle.savedPack(context))
        private set
    var likeStar by mutableStateOf(IconStyle.savedLikeStar(context))
        private set
    var fill by mutableStateOf(IconStyle.savedFill(context))
        private set
    var appIcon by mutableStateOf(AppIcons.current(context))
        private set

    val restart: Boolean
        get() = line != (IconStyle.weight to IconStyle.rounded) || pack != IconStyle.pack || likeStar != IconStyle.likeStar || fill != IconStyle.fill

    fun saveLine(v: Pair<IconWeight, Boolean>) { line = v; IconStyle.save(context, v.first, v.second) }
    fun savePack(v: IconPack) { pack = v; IconStyle.savePack(context, v) }
    fun saveLikeStar(v: Boolean) { likeStar = v; IconStyle.saveLikeStar(context, v) }
    fun saveFill(v: IconFill) { fill = v; IconStyle.saveFill(context, v) }
    fun saveAppIcon(v: AppIcon) { if (v != appIcon) { AppIcons.set(context, v); appIcon = v } }

    /** Back to how Prism comes (the launcher icon is left alone, as the old page's reset left it). */
    fun reset() {
        saveLine(IconWeight.REGULAR to true)
        savePack(IconPack.PRISM)
        saveLikeStar(false)
        saveFill(IconFill.OUTLINE)
    }
}

/**
 * Prism's icons in [fill] and [pack]: four of them, or with [fills] the three that show a fill best. (The drawings' own
 * names, never words on the screen: translated, "Inicio" had no drawing, #255.)
 */
@Composable
internal fun rememberIconSamples(fill: IconFill, pack: IconPack, fills: Boolean = false) = remember(fill, pack, fills) {
    when {
        // Cupertino is drawn by hand for its own icons; the others come from the drawings.
        pack == IconPack.CUPERTINO -> PrismIcons.cupertinoPreview()
        fills -> listOf("Home", "Library", "Heart").map { PrismIcons.preview(it, fill, pack) }
        else -> listOf("Home", "Search", "Heart", "Play").map { PrismIcons.preview(it, fill, pack) }
    }
}

@Composable
internal fun IconsSample(fill: IconFill, pack: IconPack, fills: Boolean = false) {
    val icons = rememberIconSamples(fill, pack, fills)
    Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        icons.forEach { Icon(it, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface) }
    }
}

/** A launcher icon as its own two layers in a rounded square, [size] across. */
@Composable
internal fun AppIconPicture(icon: AppIcon, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 4))) {
        // An adaptive icon's layers are 108 units with the visible 72 in the middle: draw them 1.5× and crop.
        Image(painterResource(icon.background), null, Modifier.fillMaxSize().scale(1.5f))
        Image(painterResource(icon.foreground), null, Modifier.fillMaxSize().scale(1.5f))
    }
}

// ---------------------------------------------------------------------------- Examples

/** [shape] drawn as a cover would be ([round]: as an artist's picture). */
@Composable
internal fun CoverShapeExample(shape: CoverShape, round: Boolean) {
    val ui = LocalUi.current
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth(0.82f).aspectRatio(1f).clip(CoverShapes.of(shape, ui.r(14.dp)))
                .background(Brush.linearGradient(listOf(scheme.primary, PrismTokens.spectrumAt(if (round) 0.75f else 0.3f)))),
            contentAlignment = Alignment.Center,
        ) { Icon(if (round) PrismIcons.Person else PrismIcons.Song, null, tint = Color.White.copy(alpha = 0.85f)) }
    }
}

@Composable
internal fun ButtonShapeSample(b: ButtonShape) {
    val scheme = MaterialTheme.colorScheme
    val shape = LocalUi.current.copy(buttonShape = b).button
    Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(30.dp).clip(shape).background(scheme.onSurface), contentAlignment = Alignment.Center) {
            Text(tr(R.string.widget_play), style = MaterialTheme.typography.labelMedium, color = scheme.surface)
        }
    }
}

@Composable
internal fun PlayButtonSample(outlined: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val shape = LocalUi.current.button
    Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.fillMaxWidth().height(34.dp).clip(shape)
                .then(if (outlined) Modifier.border(1.5.dp, scheme.onSurface, shape) else Modifier.background(scheme.onSurface)),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PrismIcons.Play, null, Modifier.size(16.dp), tint = if (outlined) scheme.onSurface else scheme.surface)
            Spacer(Modifier.width(4.dp))
            Text(tr(R.string.widget_play), style = MaterialTheme.typography.labelMedium, color = if (outlined) scheme.onSurface else scheme.surface)
        }
    }
}

/** A slider and a switch drawn Prism's way or Prism 1.6's. */
@Composable
internal fun ControlsSample(classic: Boolean) {
    CompositionLocalProvider(LocalUi provides LocalUi.current.copy(classicControls = classic)) {
        Box {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PrismSlider(0.6f, {}, Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                PrismSwitch(true, null)
            }
            // A picture of the controls, not controls: a tap on the slider is a tap on the card it's drawn in (the
            // slider would keep the tap, and the choice wouldn't be picked).
            Box(Modifier.matchParentSize().pointerInput(Unit) {})
        }
    }
}
