package com.prism.music.ui.screens

import com.prism.music.R
import com.prism.music.tr
import com.prism.music.trp
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import androidx.compose.ui.graphics.Color
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import com.prism.music.ui.components.PrismButton
import com.prism.music.ui.components.PrismOutlinedButton
import com.prism.music.ui.components.PrismTextButton
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.PrismTokens
import com.prism.music.ui.theme.drawPrismAvatar
import kotlinx.coroutines.launch

/**
 * Returns `true` when [url] is empty or matches known Google/YouTube default silhouette avatar URLs
 * so NOCT renders its clean `#1E1E24` obsidian circle + `#9E9EAA` silver person icon immediately.
 */
internal fun isGoogleDefaultAvatarUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return true
    val lower = url.lowercase()
    return lower.contains("/default-user") ||
        lower.contains("aaaaaaaaaai/aaaaaaaaaaa") ||
        lower.contains("default_avatar") ||
        lower.contains("default-avatar") ||
        lower.contains("silhouette")
}

private fun rgbDistSq(r1: Int, g1: Int, b1: Int, r2: Int, g2: Int, b2: Int): Float {
    val dr = (r1 - r2).toFloat()
    val dg = (g1 - g2).toFloat()
    val db = (b1 - b2).toFloat()
    return dr * dr + dg * dg + db * db
}

/** Squared Euclidean distance from RGB point `(r,g,b)` to line segment `[(ar,ag,ab), (br,bg,bb)]`. */
private fun distSqToRgbSegment(
    r: Int, g: Int, b: Int,
    ar: Float, ag: Float, ab: Float,
    br: Float, bg: Float, bb: Float,
): Float {
    val vx = br - ar
    val vy = bg - ag
    val vz = bb - ab
    val lenSq = vx * vx + vy * vy + vz * vz
    if (lenSq <= 1e-4f) {
        val dx = r - ar; val dy = g - ag; val dz = b - ab
        return dx * dx + dy * dy + dz * dz
    }
    val t = (((r - ar) * vx + (g - ag) * vy + (b - ab) * vz) / lenSq).coerceIn(0f, 1f)
    val px = ar + t * vx
    val py = ag + t * vy
    val pz = ab + t * vz
    val dx = r - px; val dy = g - py; val dz = b - pz
    return dx * dx + dy * dy + dz * dz
}

/**
 * Pure pixel-level detector for Google/YouTube's 2~3 color flat default silhouette or initial-letter
 * vector avatars (including muddy-brown, tan, purple, teal, green, red, blue, or grey Material circles
 * served from random hashed `lh3.googleusercontent.com/a/...` URLs), while preserving real photos
 * (including color and B&W studio portraits against solid backdrops).
 *
 * Key properties:
 * 1. Samples the upper 220° inscribed perimeter arc (strictly avoiding the bottom 50°..130° shoulder
 *    zone where Google's silhouette torso meets the circle edge) to verify a uniform flat background.
 * 2. Verifies interior pixels lie on a 2~3 color flat vector palette (background + 1..2 foreground
 *    plateaus + anti-aliased edge blends along the RGB segment), with low smooth-interior color entropy.
 */
internal fun isFlatDefaultAvatarPixels(pixels: IntArray, w: Int, h: Int): Boolean {
    if (w < 8 || h < 8 || pixels.size < w * h) return false
    val cx = (w - 1) * 0.5f
    val cy = (h - 1) * 0.5f
    val minDim = minOf(w, h).toFloat()

    // 1. Sample 18 points along the upper 220° arc (160°..380° in screen coords where 90° is bottom)
    //    so silhouette shoulders at the bottom edge never corrupt the background color estimate.
    val arcR = minDim * 0.42f
    val ringR = IntArray(20)
    val ringG = IntArray(20)
    val ringB = IntArray(20)
    var ringCount = 0
    for (k in 0 until 18) {
        val deg = 160.0 + (220.0 * k / 17.0)
        val rad = Math.toRadians(deg)
        val sx = (cx + kotlin.math.cos(rad) * arcR).toInt().coerceIn(0, w - 1)
        val sy = (cy + kotlin.math.sin(rad) * arcR).toInt().coerceIn(0, h - 1)
        val px = pixels[sy * w + sx]
        if (((px ushr 24) and 0xFF) >= 200) {
            ringR[ringCount] = (px ushr 16) and 0xFF
            ringG[ringCount] = (px ushr 8) and 0xFF
            ringB[ringCount] = px and 0xFF
            ringCount++
        }
    }
    if (ringCount < 10) {
        // Handle transparent-perimeter flat monochrome default silhouette icons (e.g., white glyph on alpha 0)
        var opaqueCount = 0
        var sumR = 0L; var sumG = 0L; var sumB = 0L
        for (i in 0 until w * h) {
            val px = pixels[i]
            if (((px ushr 24) and 0xFF) >= 200) {
                sumR += (px ushr 16) and 0xFF
                sumG += (px ushr 8) and 0xFF
                sumB += px and 0xFF
                opaqueCount++
            }
        }
        if (opaqueCount < 12) return true
        val avgR = (sumR / opaqueCount).toInt()
        val avgG = (sumG / opaqueCount).toInt()
        val avgB = (sumB / opaqueCount).toInt()
        val monoTolSq = 28f * 28f
        var monoHits = 0
        for (i in 0 until w * h) {
            val px = pixels[i]
            if (((px ushr 24) and 0xFF) >= 200) {
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                if (rgbDistSq(r, g, b, avgR, avgG, avgB) <= monoTolSq) monoHits++
            }
        }
        return monoHits >= (opaqueCount * 0.88f).toInt()
    }

    // Component-wise median background color (immune to isolated JPEG/edge outliers)
    val sortedR = ringR.copyOf(ringCount).apply { sort() }
    val sortedG = ringG.copyOf(ringCount).apply { sort() }
    val sortedB = ringB.copyOf(ringCount).apply { sort() }
    val bgR = sortedR[ringCount / 2]
    val bgG = sortedG[ringCount / 2]
    val bgB = sortedB[ringCount / 2]

    val uniformTolSq = 22f * 22f
    var uniformHits = 0
    for (i in 0 until ringCount) {
        if (rgbDistSq(ringR[i], ringG[i], ringB[i], bgR, bgG, bgB) <= uniformTolSq) uniformHits++
    }
    if (uniformHits < (ringCount * 0.85f).toInt()) return false

    // 2. Gather opaque pixels inside the inscribed avatar disc (radius 0.46 * minDim)
    val innerR = minDim * 0.46f
    val innerRSq = innerR * innerR
    val bgTolSq = 24f * 24f

    var totalInterior = 0
    var bgCount = 0
    val nonBgIdx = IntArray(w * h)
    val nonBgDistSq = FloatArray(w * h)
    var nonBgCount = 0

    for (y in 0 until h) {
        val dy = y - cy
        for (x in 0 until w) {
            val dx = x - cx
            if (dx * dx + dy * dy > innerRSq) continue
            val idx = y * w + x
            val px = pixels[idx]
            if (((px ushr 24) and 0xFF) < 200) continue
            totalInterior++
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val dSq = rgbDistSq(r, g, b, bgR, bgG, bgB)
            if (dSq <= bgTolSq) {
                bgCount++
            } else {
                nonBgIdx[nonBgCount] = idx
                nonBgDistSq[nonBgCount] = dSq
                nonBgCount++
            }
        }
    }
    if (totalInterior < 16) return false
    // Completely solid flat circle/square (no photo content)
    if (bgCount >= (totalInterior * 0.96f).toInt()) return true
    if (nonBgCount < 4) return true

    // 3. Estimate primary foreground color (fg1) from the furthest 35% of non-background pixels
    //    to skip anti-aliased edge transition pixels and capture the pure silhouette/letter fill.
    val sortedDist = nonBgDistSq.copyOf(nonBgCount).apply { sort() }
    val fgThreshold = sortedDist[((nonBgCount - 1) * 0.65f).toInt()]
    var fg1R = 0.0; var fg1G = 0.0; var fg1B = 0.0; var fg1N = 0
    for (i in 0 until nonBgCount) {
        if (nonBgDistSq[i] >= fgThreshold) {
            val px = pixels[nonBgIdx[i]]
            fg1R += (px ushr 16) and 0xFF
            fg1G += (px ushr 8) and 0xFF
            fg1B += px and 0xFF
            fg1N++
        }
    }
    if (fg1N == 0) return false
    val f1r = (fg1R / fg1N).toFloat()
    val f1g = (fg1G / fg1N).toFloat()
    val f1b = (fg1B / fg1N).toFloat()

    // Check for an optional 3rd flat color (e.g., 3-tone silhouette avatar: bg + accent + icon)
    val segTolSq = 24f * 24f
    val offSegIdx = IntArray(nonBgCount)
    val offSegDistSq = FloatArray(nonBgCount)
    var offSegCount = 0
    for (i in 0 until nonBgCount) {
        val idx = nonBgIdx[i]
        val px = pixels[idx]
        val r = (px ushr 16) and 0xFF
        val g = (px ushr 8) and 0xFF
        val b = px and 0xFF
        val dSeg = distSqToRgbSegment(r, g, b, bgR.toFloat(), bgG.toFloat(), bgB.toFloat(), f1r, f1g, f1b)
        if (dSeg > segTolSq) {
            offSegIdx[offSegCount] = idx
            offSegDistSq[offSegCount] = nonBgDistSq[i]
            offSegCount++
        }
    }
    var hasFg2 = false
    var f2r = 0f; var f2g = 0f; var f2b = 0f
    if (offSegCount >= 8) {
        val sortedOff = offSegDistSq.copyOf(offSegCount).apply { sort() }
        val offThresh = sortedOff[((offSegCount - 1) * 0.55f).toInt()]
        var sR = 0.0; var sG = 0.0; var sB = 0.0; var sN = 0
        for (i in 0 until offSegCount) {
            if (offSegDistSq[i] >= offThresh) {
                val px = pixels[offSegIdx[i]]
                sR += (px ushr 16) and 0xFF
                sG += (px ushr 8) and 0xFF
                sB += px and 0xFF
                sN++
            }
        }
        if (sN > 0) {
            hasFg2 = true
            f2r = (sR / sN).toFloat()
            f2g = (sG / sN).toFloat()
            f2b = (sB / sN).toFloat()
        }
    }

    // 4. Verify both:
    //    (A) >= 92% of all interior pixels lie along the 2-3 color RGB segments (eliminates colorful photos)
    //    (B) >= 74% of all interior pixels sit on the 2-3 flat color plateaus AND >= 90% of smooth
    //        (non-edge) interior core pixels sit on those plateaus (eliminates B&W / studio portraits).
    val plateauFgTolSq = 28f * 28f
    val smoothNeighborTolSq = 18f * 18f
    var onSegmentCount = 0
    var plateauCount = 0
    var smoothCoreTotal = 0
    var smoothCoreOnPlateau = 0

    for (y in 0 until h) {
        val dy = y - cy
        for (x in 0 until w) {
            val dx = x - cx
            if (dx * dx + dy * dy > innerRSq) continue
            val px = pixels[y * w + x]
            if (((px ushr 24) and 0xFF) < 200) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF

            val onBg = rgbDistSq(r, g, b, bgR, bgG, bgB) <= bgTolSq
            val onFg1 = rgbDistSq(r, g, b, f1r.toInt(), f1g.toInt(), f1b.toInt()) <= plateauFgTolSq
            val onFg2 = hasFg2 && rgbDistSq(r, g, b, f2r.toInt(), f2g.toInt(), f2b.toInt()) <= plateauFgTolSq
            val onPlateau = onBg || onFg1 || onFg2
            if (onPlateau) {
                plateauCount++
                onSegmentCount++
            } else {
                val onSeg1 = distSqToRgbSegment(r, g, b, bgR.toFloat(), bgG.toFloat(), bgB.toFloat(), f1r, f1g, f1b) <= segTolSq
                val onSeg2 = hasFg2 && (
                    distSqToRgbSegment(r, g, b, bgR.toFloat(), bgG.toFloat(), bgB.toFloat(), f2r, f2g, f2b) <= segTolSq ||
                        distSqToRgbSegment(r, g, b, f1r, f1g, f1b, f2r, f2g, f2b) <= segTolSq
                    )
                if (onSeg1 || onSeg2) onSegmentCount++
            }

            // Smooth interior core pixel check (not on an anti-aliased boundary)
            if (x in 1 until (w - 1) && y in 1 until (h - 1)) {
                val left = pixels[y * w + (x - 1)]
                val right = pixels[y * w + (x + 1)]
                val up = pixels[(y - 1) * w + x]
                val down = pixels[(y + 1) * w + x]
                val smooth = rgbDistSq(r, g, b, (left ushr 16) and 0xFF, (left ushr 8) and 0xFF, left and 0xFF) <= smoothNeighborTolSq &&
                    rgbDistSq(r, g, b, (right ushr 16) and 0xFF, (right ushr 8) and 0xFF, right and 0xFF) <= smoothNeighborTolSq &&
                    rgbDistSq(r, g, b, (up ushr 16) and 0xFF, (up ushr 8) and 0xFF, up and 0xFF) <= smoothNeighborTolSq &&
                    rgbDistSq(r, g, b, (down ushr 16) and 0xFF, (down ushr 8) and 0xFF, down and 0xFF) <= smoothNeighborTolSq
                if (smooth) {
                    smoothCoreTotal++
                    if (onPlateau) smoothCoreOnPlateau++
                }
            }
        }
    }

    val segRatio = onSegmentCount.toFloat() / totalInterior
    val plateauRatio = plateauCount.toFloat() / totalInterior
    val corePlateauRatio = if (smoothCoreTotal > 0) smoothCoreOnPlateau.toFloat() / smoothCoreTotal else plateauRatio

    return segRatio >= 0.92f && plateauRatio >= 0.74f && corePlateauRatio >= 0.90f
}

/**
 * Inspects a decoded [android.graphics.Bitmap] (safely handling hardware or non-ARGB_8888 configs)
 * and returns `true` when it is a Google/YouTube 2~3 color flat default silhouette or initial avatar.
 */
internal fun isFlatDefaultAvatar(bitmap: android.graphics.Bitmap): Boolean {
    if (bitmap.width < 8 || bitmap.height < 8) return false
    var softwareCopy: android.graphics.Bitmap? = null
    var scaled: android.graphics.Bitmap? = null
    return try {
        val readable = if (bitmap.config == android.graphics.Bitmap.Config.HARDWARE || bitmap.config != android.graphics.Bitmap.Config.ARGB_8888) {
            bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false).also { softwareCopy = it }
        } else {
            bitmap
        } ?: return false

        val targetW = readable.width.coerceAtMost(48)
        val targetH = readable.height.coerceAtMost(48)
        val sample = if (readable.width > 48 || readable.height > 48) {
            android.graphics.Bitmap.createScaledBitmap(readable, targetW, targetH, true).also { scaled = it }
        } else {
            readable
        }
        val pixels = IntArray(sample.width * sample.height)
        sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)
        isFlatDefaultAvatarPixels(pixels, sample.width, sample.height)
    } catch (_: Throwable) {
        false
    } finally {
        if (scaled != null && scaled !== softwareCopy && scaled !== bitmap) scaled.recycle()
        if (softwareCopy != null && softwareCopy !== bitmap) softwareCopy.recycle()
    }
}

/** Alias preserved for backwards compatibility with existing callers/tests. */
internal fun isFlatDefaultBrownAvatar(bitmap: android.graphics.Bitmap): Boolean = isFlatDefaultAvatar(bitmap)

/**
 * Coil [Transformation] that intercepts Google/YouTube 2~3 color flat default silhouette and initial
 * avatars on the background decoder thread (with software decoding guaranteed) and replaces them with
 * a 1×1 fully transparent bitmap so NOCT's `#1E1E24` obsidian circle + `#9E9EAA` silver person icon
 * shows cleanly with zero flash. Real user photos pass through untouched.
 */
internal object ObsidianDefaultAvatarTransformation : Transformation() {
    override val cacheKey: String = "noct.obsidianDefaultAvatarGuard.v2"

    override suspend fun transform(input: android.graphics.Bitmap, size: Size): android.graphics.Bitmap {
        return if (isFlatDefaultAvatar(input)) {
            android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        } else {
            input
        }
    }
}

/**
 * Renders the account avatar inside an Obsidian circle, automatically falling back to NOCT's
 * `#1E1E24` circle + `#9E9EAA` silver person silhouette when no photo is set or when Google/YouTube
 * returns a default brown/flat silhouette or initial-letter avatar (even on random hashed URLs).
 */
@Composable
internal fun ObsidianAccountAvatarImage(
    url: String?,
    description: String?,
    iconSize: Dp,
) {
    val context = LocalContext.current
    var replacedByGuard by remember(url) { mutableStateOf(false) }
    val showRemote = !isGoogleDefaultAvatarUrl(url) && !replacedByGuard
    Icon(
        PrismIcons.Person,
        if (showRemote) null else description,
        Modifier.size(iconSize),
        tint = Color(0xFF9E9EAA),
    )
    if (showRemote && url != null) {
        val request = remember(context, url) {
            ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false)
                .transformations(ObsidianDefaultAvatarTransformation)
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = description,
            contentScale = ContentScale.Crop,
            onState = { state ->
                if (state is AsyncImagePainter.State.Success) {
                    val img = state.result.image
                    if (img.width <= 1 && img.height <= 1) {
                        replacedByGuard = true
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * The listener's picture, wherever Prism shows who they are: their Prism Account's picture, else (signed in) their
 * Google picture, else their initial on glass ringed in split light (with a Prism Account), else a person.
 */
@Composable
fun ProfilePicture(modifier: Modifier = Modifier, description: String = tr(R.string.your_account)) {
    val c = LocalContainer.current
    val s = LocalAppSettings.current
    val profile by c.account.profile.collectAsState()
    val p = profile
    BoxWithConstraints(
        modifier
            .clip(CircleShape)
            .background(ObsidianColors.SurfaceLevel2)
            .obsidianSpecularStroke(CircleShape, ObsidianStrokeTier.Level2),
        contentAlignment = Alignment.Center,
    ) {
        val side = maxWidth
        when {
            p != null && p.picture > 0 && c.account.pictureFile.exists() -> coil3.compose.AsyncImage(
                coil3.request.ImageRequest.Builder(LocalContext.current).data(c.account.pictureFile)
                    .memoryCacheKey("account#${p.picture}").diskCacheKey("account#${p.picture}").build(),
                description, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            )
            p != null && com.prism.music.ui.theme.PrismAvatar.of(p.avatar) != null -> {
                val a = com.prism.music.ui.theme.PrismAvatar.of(p.avatar)!!
                AvatarArt(a, Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = description })
            }
            p != null -> Text(
                p.name.trim().take(1).uppercase(), Modifier.clearAndSetSemantics { contentDescription = description },
                color = ObsidianColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = (side.value * 0.42f).sp, fontWeight = FontWeight.Medium),
            )
            s.isLoggedIn -> ObsidianAccountAvatarImage(
                url = s.accountAvatar,
                description = description,
                iconSize = side * 0.52f,
            )
            else -> Icon(
                PrismIcons.Person,
                description,
                Modifier.size(side * 0.52f),
                tint = Color(0xFF9E9EAA),
            )
        }
    }
}

/** One of Prism's own profile pictures, drawn at any size (clip it to a circle). */
@Composable
fun AvatarArt(avatar: com.prism.music.ui.theme.PrismAvatar, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier) { drawPrismAvatar(avatar) }
}

/**
 * Prism's own pictures to pick from, after "Your photos": a row of small discs, the chosen one ringed in split light.
 */
@Composable
private fun AvatarPicker(selected: String?, photoChosen: Boolean, onPhotos: () -> Unit, onPick: (com.prism.music.ui.theme.PrismAvatar) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item("photos") {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp)) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(com.prism.music.ui.components.glassFill(1.6f))
                        .border(if (photoChosen) 2.dp else 1.dp, if (photoChosen) PrismTokens.spectrumRing() else com.prism.music.ui.components.glassEdge(), CircleShape)
                        .clickable(onClickLabel = tr(R.string.pick_a_photo)) { onPhotos() },
                    contentAlignment = Alignment.Center,
                ) { Icon(PrismIcons.Photo, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface) }
                Text(tr(R.string.photos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
            }
        }
        items(com.prism.music.ui.theme.PrismAvatar.entries.size) { i ->
            val a = com.prism.music.ui.theme.PrismAvatar.entries[i]
            val on = a.id == selected
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp)) {
                Box(
                    Modifier.size(56.dp).then(if (on) Modifier.border(2.dp, PrismTokens.spectrumRing(), CircleShape).padding(4.dp) else Modifier)
                        .clip(CircleShape).clickable(onClickLabel = a.label) { onPick(a) },
                ) { AvatarArt(a, Modifier.fillMaxSize()) }
                Text(
                    a.label, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/**
 * Making or changing the Prism Account: a picture (from the photo picker) and a name, kept on this phone. With
 * [onboarding] it's a step of setting up (after the welcome screen), with "Skip" beside "Make my account". Otherwise
 * it's the account's own page: change it, copy a YouTube Music library into Prism, or remove it (the music stays).
 */
@Composable
fun PrismAccountScreen(onboarding: Boolean, bottomPadding: Dp, onDone: () -> Unit) {
    val c = LocalContainer.current
    val s = LocalAppSettings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by c.account.profile.collectAsState()
    var name by remember { mutableStateOf(profile?.name ?: s.accountName.trim()) }
    var removing by remember { mutableStateOf(false) }
    var bringing by remember { mutableStateOf<String?>(null) }
    // A picture picked before the account exists waits until it's made.
    var pendingPicture by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingAvatar by remember { mutableStateOf<com.prism.music.ui.theme.PrismAvatar?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (c.account.profile.value == null) { pendingPicture = uri; pendingAvatar = null }
        else scope.launch { if (!c.account.setPicture(uri)) Toast.makeText(context, tr(R.string.couldn_t_use_that_picture), Toast.LENGTH_SHORT).show() }
    }
    fun pickPicture() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    fun save() {
        if (name.isBlank()) { com.prism.music.ui.components.NoctToast.show(context, tr(R.string.type_a_name_first)); return }
        val made = c.account.profile.value == null
        c.account.create(name)
        scope.launch {
            pendingPicture?.let { c.account.setPicture(it) }
            pendingAvatar?.let { c.account.setAvatar(it.id) }
            pendingPicture = null
            pendingAvatar = null
            if (made) com.prism.music.ui.components.NoctToast.show(context, tr(R.string.your_prism_account_is_ready))
            if (made || onboarding) onDone()
        }
    }

    if (removing) com.prism.music.ui.components.NoctAlertDialog(
        onDismissRequest = { removing = false },
        title = { Text(tr(R.string.remove_your_prism_account)) },
        text = { Text(tr(R.string.only_your_name_and_picture_go)) },
        confirmButton = { PrismTextButton({ removing = false; c.account.delete(); onDone() }) { Text(tr(R.string.remove)) } },
        dismissButton = { PrismTextButton({ removing = false }) { Text(tr(R.string.keep_it)) } },
    )

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).then(if (onboarding) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
            .padding(bottom = bottomPadding + 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!onboarding) Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp)) {
            com.prism.music.ui.components.RoundAction(PrismIcons.ArrowBack, tr(R.string.back), glass = true) { onDone() }
        }
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(if (onboarding) 48.dp else 8.dp))
            Text(
                if (profile == null) tr(R.string.your_prism_account) else profile!!.name,
                style = com.prism.music.ui.components.pageTitleStyle(), textAlign = TextAlign.Center,
            )
            Text(
                tr(R.string.who_you_are_in_prism_kept),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(28.dp))
            // The picture: tap to pick one.
            Box(Modifier.size(132.dp).clip(CircleShape).clickable(onClickLabel = tr(R.string.pick_a_picture)) { pickPicture() }, contentAlignment = Alignment.Center) {
                val pending = pendingPicture
                val pendingArt = pendingAvatar
                if (pending != null) coil3.compose.AsyncImage(
                    pending, tr(R.string.your_picture), Modifier.fillMaxSize().clip(CircleShape).border(1.5.dp, PrismTokens.spectrumRing(), CircleShape), contentScale = ContentScale.Crop,
                ) else if (pendingArt != null) AvatarArt(pendingArt, Modifier.fillMaxSize().clip(CircleShape))
                else if (profile != null) ProfilePicture(Modifier.fillMaxSize())
                else Box(
                    Modifier.fillMaxSize().clip(CircleShape).background(com.prism.music.ui.components.glassFill(1.4f)).border(1.5.dp, PrismTokens.spectrumRing(), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (name.isNotBlank()) Text(name.trim().take(1).uppercase(), style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Light))
                    else Icon(PrismIcons.Photo, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val hasPicture = (profile?.picture ?: 0) > 0 || profile?.avatar != null || pendingPicture != null || pendingAvatar != null
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp)) {
                Text(tr(R.string.pick_a_picture), style = MaterialTheme.typography.titleSmall)
                if (hasPicture) PrismTextButton({ pendingPicture = null; pendingAvatar = null; c.account.clearPicture() }) { Text(tr(R.string.use_my_initial)) }
            }
        }
        // Full width, so the row of pictures runs to the screen's edges.
        AvatarPicker(
            selected = pendingAvatar?.id ?: profile?.avatar.takeIf { pendingPicture == null },
            photoChosen = pendingPicture != null || (pendingAvatar == null && (profile?.picture ?: 0) > 0),
            onPhotos = { pickPicture() },
        ) { a ->
            if (profile == null) { pendingAvatar = a; pendingPicture = null } else c.account.setAvatar(a.id)
        }
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(18.dp))
            com.prism.music.ui.components.PrismTextField(
                name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(tr(R.string.your_name)) },
            )
            Text(
                tr(R.string.home_greets_you_by_it_blend),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp),
            )
            Spacer(Modifier.height(22.dp))
            val changed = profile == null || name.trim() != profile?.name
            PrismButton({ save() }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = changed || pendingPicture != null || pendingAvatar != null) {
                Text(if (profile == null) tr(R.string.make_my_account) else tr(R.string.save))
            }
            if (onboarding) PrismTextButton(onDone, Modifier.fillMaxWidth().padding(top = 4.dp)) { Text(tr(R.string.skip_for_now)) }

            if (profile != null && !onboarding) {
                Spacer(Modifier.height(32.dp))
                Column(Modifier.fillMaxWidth().clip(com.prism.music.ui.theme.LocalUi.current.card).background(com.prism.music.ui.components.glassFill(1.2f)).padding(18.dp)) {
                    com.prism.music.ui.components.Eyebrow(tr(R.string.on_this_phone))
                    Spacer(Modifier.height(8.dp))
                    val lists by c.prismLibrary.lists.collectAsState()
                    val albums by c.prismLibrary.albums.collectAsState()
                    // As Liked songs counts them (a song and its video as one, when that's on), so the two numbers agree.
                    val liked by c.library.likedShown.collectAsState()
                    val stars by c.artistPrefs.favorites.collectAsState()
                    Text(
                        listOf(
                            trp(R.plurals.n_liked_songs, liked.size),
                            trp(R.plurals.n_playlists, lists.size),
                            trp(R.plurals.n_saved_albums, albums.size),
                            trp(R.plurals.n_starred_artists, stars.size),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (s.isLoggedIn) {
                        Spacer(Modifier.height(14.dp))
                        Text(tr(R.string.your_youtube_music_library), style = MaterialTheme.typography.titleSmall)
                        Text(
                            tr(R.string.copy_its_playlists_saved_albums_and_all),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                        )
                        val at = profile?.broughtAt ?: 0
                        PrismOutlinedButton({
                            if (bringing != null) return@PrismOutlinedButton
                            bringing = tr(R.string.starting)
                            scope.launch {
                                val r = runCatching { c.account.bringOver { bringing = it } }.getOrNull()
                                bringing = null
                                Toast.makeText(
                                    context,
                                    if (r == null) tr(R.string.couldn_t_reach_youtube_music_try)
                                    else tr(R.string.copied_playlists_albums_and_artists, trp(R.plurals.n_playlists, r.playlists), trp(R.plurals.n_albums, r.albums), trp(R.plurals.n_artists, r.artists)) + if (r.failed > 0) trp(R.plurals.n_playlists_couldn_t_be_read, r.failed) else "",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }, Modifier.fillMaxWidth(), enabled = bringing == null) {
                            if (bringing != null) { com.prism.music.ui.components.PrismSpinner(Modifier.size(16.dp), stroke = 2.dp); Spacer(Modifier.width(10.dp)); Text(bringing!!) }
                            else Text(if (at > 0) tr(R.string.copy_again) else tr(R.string.copy_into_prism))
                        }
                        if (at > 0) Text(
                            tr(R.string.last_copied, java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(at))),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
                PrismTextButton({ removing = true }) { Text(tr(R.string.remove_prism_account), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
