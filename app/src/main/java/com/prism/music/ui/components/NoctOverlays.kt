package com.prism.music.ui.components

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.custom.CustomLiquidGlass.obsidianModalSheetSurface
import com.prism.music.custom.PauseBackgroundEffectsWhileOpen
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/**
 * NOCT v3.0 global toast event bus with top-window Z-order routing.
 *
 * Separate Android windows (`ModalBottomSheet`, `Dialog`) render above `MainActivity`.
 * By tracking a lightweight stack of mounted host tokens, [NoctToastOverlay] renders exclusively
 * in whichever window is currently topmost — so toasts are never hidden behind sheets or dialogs,
 * and never duplicated. When no foreground Compose host is mounted (background / service / overlay),
 * [NoctToast.show] safely falls back to system [Toast.makeText].
 */
object NoctToastBus {
    data class ToastEvent(val id: Long, val message: String, val durationMs: Long = 2200L)

    private val seq = AtomicLong(1L)
    private val hostSeq = AtomicLong(1L)
    private val _events = MutableSharedFlow<ToastEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val _current = MutableStateFlow<ToastEvent?>(null)
    val current = _current.asStateFlow()

    private val _hostStack = MutableStateFlow<List<Long>>(emptyList())
    val hostStack = _hostStack.asStateFlow()

    fun nextHostToken(): Long = hostSeq.getAndIncrement()

    fun registerHost(token: Long) {
        _hostStack.update { stack -> if (token in stack) stack else stack + token }
    }

    fun unregisterHost(token: Long) {
        _hostStack.update { stack -> stack.filterNot { it == token } }
    }

    fun hasActiveHost(): Boolean = _hostStack.value.isNotEmpty()

    fun emit(message: String, durationMs: Long = 2200L) {
        val text = message.trim()
        if (text.isEmpty()) return
        val event = ToastEvent(id = seq.getAndIncrement(), message = text, durationMs = durationMs)
        _current.value = event
        _events.tryEmit(event)
    }

    internal fun clearIf(id: Long) {
        _current.update { cur -> if (cur?.id == id) null else cur }
    }
}

/**
 * Drop-in replacement for `Toast.makeText(...).show()` across NOCT v3.0.
 * Routes through [NoctToastBus] while any Compose host is mounted in the foreground,
 * and falls back to system [Toast] when invoked from a background service or system overlay.
 */
object NoctToast {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun show(context: Context, message: CharSequence?, longDuration: Boolean = false) {
        val text = message?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        if (NoctToastBus.hasActiveHost()) {
            NoctToastBus.emit(text, durationMs = if (longDuration) 3000L else 2200L)
        } else {
            val appCtx = context.applicationContext ?: context
            val length = if (longDuration) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Toast.makeText(appCtx, text, length).show()
            } else {
                mainHandler.post { Toast.makeText(appCtx, text, length).show() }
            }
        }
    }

    fun show(context: Context, resId: Int, longDuration: Boolean = false) {
        show(context, context.getString(resId), longDuration)
    }
}

/**
 * Renders the NOCT v3.0 smoked obsidian toast bar (`4.dp`, `#1C1C24`, `0.75.dp` top catchlight)
 * strictly inside whichever window is currently topmost in [NoctToastBus.hostStack].
 */
@Composable
fun BoxScope.NoctToastOverlay(
    bottomPadding: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val hostToken = remember { NoctToastBus.nextHostToken() }
    DisposableEffect(hostToken) {
        NoctToastBus.registerHost(hostToken)
        onDispose { NoctToastBus.unregisterHost(hostToken) }
    }
    val hostStack by NoctToastBus.hostStack.collectAsState()
    val isTopmost = hostStack.lastOrNull() == hostToken
    val event by NoctToastBus.current.collectAsState()

    LaunchedEffect(event?.id, isTopmost) {
        val active = event ?: return@LaunchedEffect
        if (!isTopmost) return@LaunchedEffect
        delay(active.durationMs)
        NoctToastBus.clearIf(active.id)
    }

    val shape = RoundedCornerShape(4.dp)
    AnimatedVisibility(
        visible = isTopmost && event != null,
        enter = fadeIn(tween(150)) + slideInVertically(tween(180)) { it / 2 },
        exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 },
        modifier = modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 20.dp)
            .padding(bottom = bottomPadding)
            .testTag("noct_toast_bar"),
    ) {
        val msg = event?.message.orEmpty()
        Box(
            modifier = Modifier
                .widthIn(min = 120.dp, max = 420.dp)
                .clip(shape)
                .background(Color(0xFF1C1C24))
                .border(0.75.dp, Color.White.copy(alpha = 0.08f), shape)
                .drawBehind {
                    drawLine(
                        color = Color.White.copy(alpha = 0.20f),
                        start = Offset(0f, 0.375.dp.toPx()),
                        end = Offset(size.width, 0.375.dp.toPx()),
                        strokeWidth = 0.75.dp.toPx(),
                    )
                }
                .padding(horizontal = 16.dp, vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = msg,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = ObsidianColors.TextPrimary,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * NOCT v3.0 unified modal bottom sheet wrapper (`12.dp` top corners, `#101014` surface,
 * full-width `0.75.dp` top catchlight, built-in `32×2.5.dp (1.dp)` drag handle,
 * and top-window [NoctToastOverlay] routing).
 *
 * Preserves per-sheet contracts across all `custom/` sheets via [skipPartiallyExpanded],
 * [denseTextOverlay], [pauseBackgroundEffects], [dismissGuard], [onBeforeDismiss], and [strokeTier].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoctBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    skipPartiallyExpanded: Boolean = true,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded),
    denseTextOverlay: Boolean = false,
    pauseBackgroundEffects: Boolean = true,
    showDragHandle: Boolean = true,
    dismissGuard: () -> Boolean = { true },
    onBeforeDismiss: (() -> Unit)? = null,
    strokeTier: ObsidianStrokeTier = ObsidianStrokeTier.FloatingGlass,
    useCustomSurfaceOnly: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (pauseBackgroundEffects) {
        PauseBackgroundEffectsWhileOpen()
    }
    val sheetShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
    val handleDismiss: () -> Unit = {
        if (dismissGuard()) {
            onBeforeDismiss?.invoke()
            onDismissRequest()
        }
    }

    ModalBottomSheet(
        onDismissRequest = handleDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = Color.Transparent,
        contentColor = ObsidianColors.TextPrimary,
        tonalElevation = 0.dp,
        scrimColor = CustomLiquidGlass.readingSheetScrimColor(),
        dragHandle = null,
    ) {
        CustomLiquidGlass.ApplyModalWindowBlur()
        val surfaceModifier = if (useCustomSurfaceOnly) {
            Modifier
                .fillMaxWidth()
                .clip(sheetShape)
                .background(com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2SheetBackground)
                .obsidianSpecularStroke(sheetShape, strokeTier)
        } else {
            with(CustomLiquidGlass) {
                Modifier
                    .fillMaxWidth()
                    .obsidianModalSheetSurface(
                        shape = sheetShape,
                        denseTextOverlay = denseTextOverlay,
                    )
            }
        }
        Box(
            modifier = modifier
                .then(surfaceModifier)
                .drawBehind {
                    val hairlinePx = com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2HairlineWidth.toPx()
                    drawLine(
                        color = com.prism.music.ui.theme.obsidian.NoctOverlayTokens.Z2HairlineColor,
                        start = Offset(0f, hairlinePx * 0.5f),
                        end = Offset(size.width, hairlinePx * 0.5f),
                        strokeWidth = hairlinePx,
                    )
                },
        ) {
            Column(Modifier.fillMaxWidth()) {
                if (showDragHandle) {
                    CustomLiquidGlass.GlassDragHandle()
                }
                content()
            }
            NoctToastOverlay(
                bottomPadding = 16.dp,
                modifier = Modifier.navigationBarsPadding(),
            )
        }
    }
}

/**
 * NOCT v3.0 precision obsidian modal dialog (`8.dp` corners, `#141418` fill, `0.75.dp` top catchlight,
 * `black @ 72%` backdrop, `4.dp` action buttons). Strictly for modal alerts/confirmations/pickers —
 * fullscreen editors/viewers and native blur dialogs remain separate windows.
 */
@Composable
fun NoctAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
) {
    val dialogShape = RoundedCornerShape(8.dp)
    val dismissInteraction = remember { MutableInteractionSource() }
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(
                    interactionSource = dismissInteraction,
                    indication = null,
                    onClick = {
                        if (properties.dismissOnClickOutside) onDismissRequest()
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(min = 280.dp, max = 420.dp)
                    .fillMaxWidth()
                    .clip(dialogShape)
                    .background(Color(0xFF141418))
                    .border(0.75.dp, Color.White.copy(alpha = 0.08f), dialogShape)
                    .drawBehind {
                        drawLine(
                            color = Color.White.copy(alpha = 0.18f),
                            start = Offset(0f, 0.375.dp.toPx()),
                            end = Offset(size.width, 0.375.dp.toPx()),
                            strokeWidth = 0.75.dp.toPx(),
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(22.dp)
                    .testTag("noct_alert_dialog"),
            ) {
                if (icon != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CompositionLocalProvider(LocalContentColor provides ObsidianColors.TextPrimary) {
                            icon()
                        }
                    }
                }
                if (title != null) {
                    CompositionLocalProvider(LocalContentColor provides ObsidianColors.TextPrimary) {
                        ProvideTextStyle(
                            MaterialTheme.typography.titleLarge.copy(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        ) {
                            title()
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                if (text != null) {
                    CompositionLocalProvider(LocalContentColor provides ObsidianColors.TextSecondary) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                            text()
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                } else {
                    Spacer(Modifier.height(12.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
            NoctToastOverlay(
                bottomPadding = 24.dp,
                modifier = Modifier.navigationBarsPadding(),
            )
        }
    }
}

/** Shared `8.dp` obsidian modal container styling for custom standalone modal cards (e.g., AI share card). */
fun Modifier.noctModalCardSurface(): Modifier {
    val shape = RoundedCornerShape(8.dp)
    return this
        .clip(shape)
        .background(Color(0xFF141418))
        .border(0.75.dp, Color.White.copy(alpha = 0.08f), shape)
        .drawBehind {
            drawLine(
                color = Color.White.copy(alpha = 0.18f),
                start = Offset(0f, 0.375.dp.toPx()),
                end = Offset(size.width, 0.375.dp.toPx()),
                strokeWidth = 0.75.dp.toPx(),
            )
        }
}
