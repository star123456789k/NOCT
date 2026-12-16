package com.prism.music.custom

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.prism.music.trBi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * NOCT 2 signature system-overlay floating lyrics modes.
 */
enum class FloatingLyricsMode(private val labelKo: String, private val labelEn: String) {
    /** Main signature mode: liquid rounded optical glass pill (`CornerRadius = 24.dp`). */
    OPTICAL_PILL("옵티컬 필", "Optical Pill"),

    /** Minimal borderless movie subtitle mode with soft radial dark halo & zero stroke. */
    CINEMA_HUD("시네마 HUD", "Cinema HUD");

    val label: String get() = trBi(labelKo, labelEn)

    fun toggled(): FloatingLyricsMode = when (this) {
        OPTICAL_PILL -> CINEMA_HUD
        CINEMA_HUD -> OPTICAL_PILL
    }
}

/**
 * Leading 26.dp visual anchor on the left side of the Optical Pill.
 */
enum class FloatingLeftAccessory(private val labelKo: String, private val labelEn: String) {
    ALBUM_ART("앨범 아트", "Album art"),
    EQUALIZER("3줄 이퀄라이저", "3-bar equalizer");

    val label: String get() = trBi(labelKo, labelEn)
}

@Immutable
data class FloatingLyricsConfig(
    val enabled: Boolean = false,
    val mode: FloatingLyricsMode = FloatingLyricsMode.OPTICAL_PILL,
    val leftAccessory: FloatingLeftAccessory = FloatingLeftAccessory.ALBUM_ART,
    val showTranslation: Boolean = true,
    val fontScale: Float = DEFAULT_FONT_SCALE,
    val touchThrough: Boolean = false,
    /** Magnetically docked right under the top camera punch-hole / status bar as an ultra-slim island bar. */
    val dockedTop: Boolean = true,
    /** Horizontal center fraction (`0.08f..0.92f`) persisted when free-floating (unsnapped). */
    val posXFraction: Float = DEFAULT_POS_X_FRACTION,
    /** Vertical top offset in dp persisted when free-floating (unsnapped). */
    val posYDp: Float = DEFAULT_POS_Y_DP,
    val showInApp: Boolean = false,
    val hideWhenPaused: Boolean = true,
    val showMediaButton: Boolean = true,
    val showNotificationControl: Boolean = false,
) {
    companion object {
        const val DEFAULT_FONT_SCALE = 1.0f
        const val DEFAULT_POS_X_FRACTION = 0.5f
        const val DEFAULT_POS_Y_DP = 104f

        val FONT_SCALE_RANGE = 0.80f..1.35f
        val POS_X_RANGE = 0.08f..0.92f
        val POS_Y_DP_RANGE = 0f..960f
    }
}

/**
 * NOCT 시스템 전역 플로팅 가사 설정 저장소.
 */
object FloatingLyricsSettings {
    const val PREFS_NAME = "star_floating_lyrics_prefs"

    private const val KEY_ENABLED = "enabled"
    private const val KEY_MODE = "noct_mode"
    private const val KEY_LEFT_ACCESSORY = "noct_left_accessory"
    private const val KEY_SHOW_TRANSLATION = "show_translation"
    private const val KEY_FONT_SCALE = "noct_font_scale"
    private const val KEY_TOUCH_THROUGH = "touch_through"
    private const val KEY_DOCKED_TOP = "noct_docked_top"
    private const val KEY_POS_X_FRACTION = "noct_pos_x_fraction"
    private const val KEY_POS_Y_DP = "noct_pos_y_dp"
    private const val KEY_SHOW_IN_APP = "show_in_app"
    private const val KEY_HIDE_WHEN_PAUSED = "hide_when_paused"
    private const val KEY_SHOW_MEDIA_BUTTON = "show_media_button"
    private const val KEY_SHOW_NOTIFICATION_CONTROL = "show_notification_control"
    // Legacy key migrated cleanly on first read
    private const val LEGACY_KEY_SHOW_ALBUM_ART = "show_album_art"
    private const val LEGACY_KEY_ORIG_TEXT_SCALE = "orig_text_scale"

    @Volatile
    private var stateFlow: MutableStateFlow<FloatingLyricsConfig>? = null
    private val _permissionPulse = MutableStateFlow(0)
    val permissionPulse: StateFlow<Int> = _permissionPulse.asStateFlow()

    fun notifyPermissionChanged() {
        _permissionPulse.value = _permissionPulse.value + 1
    }

    fun canDrawOverlays(context: Context): Boolean {
        return runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
    }

    private fun readFromPrefs(context: Context): FloatingLyricsConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = runCatching {
            FloatingLyricsMode.valueOf(prefs.getString(KEY_MODE, FloatingLyricsMode.OPTICAL_PILL.name)!!)
        }.getOrDefault(FloatingLyricsMode.OPTICAL_PILL)

        val defaultAccessory = if (prefs.getBoolean(LEGACY_KEY_SHOW_ALBUM_ART, true)) {
            FloatingLeftAccessory.ALBUM_ART
        } else {
            FloatingLeftAccessory.EQUALIZER
        }
        val leftAccessory = runCatching {
            FloatingLeftAccessory.valueOf(prefs.getString(KEY_LEFT_ACCESSORY, defaultAccessory.name)!!)
        }.getOrDefault(defaultAccessory)

        val legacyScale = prefs.getFloat(LEGACY_KEY_ORIG_TEXT_SCALE, FloatingLyricsConfig.DEFAULT_FONT_SCALE)
        val fontScale = if (prefs.contains(KEY_FONT_SCALE)) {
            prefs.getFloat(KEY_FONT_SCALE, FloatingLyricsConfig.DEFAULT_FONT_SCALE)
        } else {
            legacyScale
        }.coerceIn(FloatingLyricsConfig.FONT_SCALE_RANGE)

        return FloatingLyricsConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            mode = mode,
            leftAccessory = leftAccessory,
            showTranslation = prefs.getBoolean(KEY_SHOW_TRANSLATION, true),
            fontScale = fontScale,
            touchThrough = prefs.getBoolean(KEY_TOUCH_THROUGH, false),
            dockedTop = prefs.getBoolean(KEY_DOCKED_TOP, true),
            posXFraction = prefs.getFloat(KEY_POS_X_FRACTION, FloatingLyricsConfig.DEFAULT_POS_X_FRACTION)
                .coerceIn(FloatingLyricsConfig.POS_X_RANGE),
            posYDp = prefs.getFloat(KEY_POS_Y_DP, FloatingLyricsConfig.DEFAULT_POS_Y_DP)
                .coerceIn(FloatingLyricsConfig.POS_Y_DP_RANGE),
            showInApp = prefs.getBoolean(KEY_SHOW_IN_APP, false),
            hideWhenPaused = prefs.getBoolean(KEY_HIDE_WHEN_PAUSED, true),
            showMediaButton = prefs.getBoolean(KEY_SHOW_MEDIA_BUTTON, true),
            showNotificationControl = prefs.getBoolean(KEY_SHOW_NOTIFICATION_CONTROL, false),
        )
    }

    private fun getMutableFlow(context: Context): MutableStateFlow<FloatingLyricsConfig> {
        return stateFlow ?: synchronized(this) {
            stateFlow ?: MutableStateFlow(readFromPrefs(context.applicationContext)).also {
                stateFlow = it
            }
        }
    }

    fun observe(context: Context): StateFlow<FloatingLyricsConfig> {
        return getMutableFlow(context).asStateFlow()
    }

    fun get(context: Context): FloatingLyricsConfig {
        return getMutableFlow(context).value
    }

    fun save(context: Context, config: FloatingLyricsConfig) {
        val normalized = config.copy(
            fontScale = config.fontScale.coerceIn(FloatingLyricsConfig.FONT_SCALE_RANGE),
            posXFraction = config.posXFraction.coerceIn(FloatingLyricsConfig.POS_X_RANGE),
            posYDp = config.posYDp.coerceIn(FloatingLyricsConfig.POS_Y_DP_RANGE),
        )
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putString(KEY_MODE, normalized.mode.name)
            .putString(KEY_LEFT_ACCESSORY, normalized.leftAccessory.name)
            .putBoolean(KEY_SHOW_TRANSLATION, normalized.showTranslation)
            .putFloat(KEY_FONT_SCALE, normalized.fontScale)
            .putBoolean(KEY_TOUCH_THROUGH, normalized.touchThrough)
            .putBoolean(KEY_DOCKED_TOP, normalized.dockedTop)
            .putFloat(KEY_POS_X_FRACTION, normalized.posXFraction)
            .putFloat(KEY_POS_Y_DP, normalized.posYDp)
            .putBoolean(KEY_SHOW_IN_APP, normalized.showInApp)
            .putBoolean(KEY_HIDE_WHEN_PAUSED, normalized.hideWhenPaused)
            .putBoolean(KEY_SHOW_MEDIA_BUTTON, normalized.showMediaButton)
            .putBoolean(KEY_SHOW_NOTIFICATION_CONTROL, normalized.showNotificationControl)
            .apply()
        getMutableFlow(context).value = normalized
        FloatingLyricsTileService.update(context.applicationContext)
    }

    fun update(context: Context, transform: (FloatingLyricsConfig) -> FloatingLyricsConfig) {
        val next = transform(get(context))
        save(context, next)
    }

    fun reload(context: Context) {
        getMutableFlow(context).value = readFromPrefs(context.applicationContext)
        FloatingLyricsTileService.update(context.applicationContext)
    }

    fun resetAppearance(context: Context) {
        update(context) { cur ->
            FloatingLyricsConfig(
                enabled = cur.enabled,
                showMediaButton = cur.showMediaButton,
                showNotificationControl = cur.showNotificationControl,
                showInApp = cur.showInApp,
                hideWhenPaused = cur.hideWhenPaused,
            )
        }
    }

    @Composable
    fun rememberConfig(): FloatingLyricsConfig {
        val context = LocalContext.current
        val flow = remember(context) { observe(context) }
        val state by flow.collectAsState()
        return state
    }
}
