package com.prism.music.custom

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 가사 표시 모드 (가사 화면 및 미니 가사 카드 공통 적용).
 */
enum class LyricsDisplayMode(
    private val labelKo: String,
    private val labelEn: String,
    private val subtitleKo: String,
    private val subtitleEn: String,
) {
    ORIGINAL_ONLY("원문만", "Original", "원문 가사만 표시", "Show original lyrics only"),
    TRANSLATION("번역", "Translated", "원문 + 번역", "Original + translation"),
    PRONUNCIATION_AND_TRANSLATION("발음+번역", "Pronunciation", "원문 + 한글 독음 + 번역", "Original + pronunciation + translation");

    val label: String get() = com.prism.music.trBi(labelKo, labelEn)
    val subtitle: String get() = com.prism.music.trBi(subtitleKo, subtitleEn)

    val showsTranslation: Boolean get() = this != ORIGINAL_ONLY
    val showsPronunciation: Boolean get() = this == PRONUNCIATION_AND_TRANSLATION

    companion object {
        val DEFAULT: LyricsDisplayMode = TRANSLATION

        fun fromStored(raw: String?): LyricsDisplayMode =
            entries.firstOrNull { it.name == raw } ?: DEFAULT
    }
}

/**
 * 커스텀 설정값 관리 및 SharedPreferences 영속화
 */
object CustomSettings {
    private const val PREFS_NAME = "star_custom_prefs"
    private const val KEY_LYRICS_DISPLAY_MODE = "lyrics_display_mode"
    private const val KEY_STRIP_TRANSLATION = "strip_lyrics_translation"
    private const val KEY_STRIP_LYRICS_SCALE = "strip_lyrics_scale"
    private const val KEY_STRIP_TRANS_SCALE = "strip_trans_scale"
    private const val KEY_STRIP_TOP_GAP = "strip_top_gap_dp"
    private const val KEY_FS_VIDEO_LYRICS = "fs_video_lyrics_enabled"
    private const val KEY_FS_VIDEO_TRANSLATION = "fs_video_translation_enabled"
    private const val KEY_FS_VIDEO_TRANSLATION_ONLY = "fs_video_translation_only"
    private const val KEY_FS_VIDEO_ORIG_SCALE = "fs_video_orig_scale"
    private const val KEY_FS_VIDEO_TRANS_SCALE = "fs_video_trans_scale"
    private const val KEY_TITLE_TRANSLATION_ENABLED = "title_translation_enabled"
    private const val KEY_TITLE_TRANSLATE_ENGLISH = "title_translate_english"
    private const val KEY_TITLE_TRANSLATION_SCALE = "title_translation_scale"
    private const val KEY_BASS_HAPTIC_LEVEL = "bass_haptic_level"
    private const val KEY_BASS_HAPTIC_SYNC_MS = "bass_haptic_sync_ms"
    private const val KEY_BASS_HAPTIC_BT_AUTO = "bass_haptic_bt_auto_delay"
    private const val KEY_BASS_HAPTIC_BT_DELAY_MS = "bass_haptic_bt_delay_ms"
    private const val KEY_VOCAL_REACTIVE_LYRICS = "vocal_reactive_lyrics"
    private const val KEY_SHOW_AUDIO_BITRATE = "show_audio_bitrate"
    private const val KEY_MOOD_EFFECT_ENABLED = "mood_effect_enabled"
    private const val KEY_MOOD_EFFECT_OVERRIDE = "mood_effect_override"
    private const val KEY_MOOD_EFFECT_V2_MIGRATED = "mood_effect_v2_migrated"
    private const val KEY_LYRICS_TRANS_BRIGHTNESS = "lyrics_trans_brightness"
    private const val KEY_DISABLE_DRC = "disable_drc"
    private const val KEY_RTA_GHOST_PEAK_HOLD = "rta_ghost_peak_hold"
    private const val KEY_RTA_DSP_COMPARE = "rta_dsp_compare"
    private const val KEY_RTA_FREQ_SCALE = "rta_freq_scale"

    const val MIN_LYRICS_TRANS_BRIGHTNESS = 0.45f
    const val MAX_LYRICS_TRANS_BRIGHTNESS = 1.00f
    const val DEFAULT_LYRICS_TRANS_BRIGHTNESS = 0.91927946f

    const val DEFAULT_BASS_HAPTIC_LEVEL = 0 // 0: Off, 1: Ultra light, 2: Light, 3: Medium, 4: Strong
    val BASS_HAPTIC_LABELS: List<String>
        get() = listOf(
            com.prism.music.trBi("끄기", "Off"),
            com.prism.music.trBi("초미세", "Ultra light"),
            com.prism.music.trBi("미세", "Light"),
            com.prism.music.trBi("보통", "Medium"),
            com.prism.music.trBi("강함", "Strong"),
        )

    const val MIN_BASS_HAPTIC_SYNC_MS = -200
    const val MAX_BASS_HAPTIC_SYNC_MS = 250
    const val DEFAULT_BASS_HAPTIC_SYNC_MS = 0

    const val DEFAULT_BASS_HAPTIC_BT_AUTO = true
    const val MIN_BASS_HAPTIC_BT_DELAY_MS = 0
    const val MAX_BASS_HAPTIC_BT_DELAY_MS = 350
    const val DEFAULT_BASS_HAPTIC_BT_DELAY_MS = 180

    const val DEFAULT_VOCAL_REACTIVE_LYRICS = false
    const val DEFAULT_SHOW_AUDIO_BITRATE = false
    const val DEFAULT_RTA_GHOST_PEAK_HOLD = true
    const val DEFAULT_RTA_DSP_COMPARE = false
    const val DEFAULT_RTA_FREQ_SCALE = false
    const val DEFAULT_MOOD_EFFECT_ENABLED = false
    const val DEFAULT_MOOD_EFFECT_INTENSITY = 1 // Fixed balanced intensity
    const val DEFAULT_MOOD_EFFECT_OVERRIDE = ""

    const val DEFAULT_STRIP_TRANSLATION = true
    const val DEFAULT_STRIP_SCALE = 0.9494966f
    const val DEFAULT_STRIP_TRANS_SCALE = 1.2181402f
    const val DEFAULT_STRIP_TOP_GAP = 23.87476f
    const val DEFAULT_FS_VIDEO_ORIG_SCALE = 1.0f
    const val DEFAULT_FS_VIDEO_TRANS_SCALE = 0.85f
    const val DEFAULT_TITLE_TRANSLATION_ENABLED = true
    const val DEFAULT_TITLE_TRANSLATE_ENGLISH = false
    const val DEFAULT_TITLE_TRANS_SCALE = 1.0f

    private var _stripTranslationFlow: MutableStateFlow<Boolean>? = null
    private var _stripLyricsScaleFlow: MutableStateFlow<Float>? = null
    private var _stripTransScaleFlow: MutableStateFlow<Float>? = null
    private var _stripTopGapFlow: MutableStateFlow<Float>? = null
    private var _fsVideoLyricsFlow: MutableStateFlow<Boolean>? = null
    private var _fsVideoTranslationFlow: MutableStateFlow<Boolean>? = null
    private var _fsVideoTranslationOnlyFlow: MutableStateFlow<Boolean>? = null
    private var _fsVideoOrigScaleFlow: MutableStateFlow<Float>? = null
    private var _fsVideoTransScaleFlow: MutableStateFlow<Float>? = null
    private var _titleTranslationFlow: MutableStateFlow<Boolean>? = null
    private var _titleTranslateEnglishFlow: MutableStateFlow<Boolean>? = null
    private var _titleTranslationScaleFlow: MutableStateFlow<Float>? = null
    private var _bassHapticLevelFlow: MutableStateFlow<Int>? = null
    private var _bassHapticSyncMsFlow: MutableStateFlow<Int>? = null
    private var _rtaGhostPeakHoldFlow: MutableStateFlow<Boolean>? = null
    private var _rtaDspCompareFlow: MutableStateFlow<Boolean>? = null
    private var _rtaFreqScaleFlow: MutableStateFlow<Boolean>? = null
    private var _bassHapticBtAutoFlow: MutableStateFlow<Boolean>? = null
    private var _bassHapticBtDelayMsFlow: MutableStateFlow<Int>? = null
    private var _vocalReactiveLyricsFlow: MutableStateFlow<Boolean>? = null
    private var _showAudioBitrateFlow: MutableStateFlow<Boolean>? = null
    private var _moodEffectEnabledFlow: MutableStateFlow<Boolean>? = null
    private var _moodEffectOverrideFlow: MutableStateFlow<String>? = null
    private var _lyricsTransBrightnessFlow: MutableStateFlow<Float>? = null
    private var _disableDrcFlow: MutableStateFlow<Boolean>? = null
    private var _lyricsDisplayModeFlow: MutableStateFlow<LyricsDisplayMode>? = null

    private fun getLyricsDisplayModeFlow(context: Context): MutableStateFlow<LyricsDisplayMode> {
        return _lyricsDisplayModeFlow ?: synchronized(this) {
            _lyricsDisplayModeFlow ?: MutableStateFlow(getLyricsDisplayMode(context)).also {
                _lyricsDisplayModeFlow = it
            }
        }
    }

    fun observeLyricsDisplayMode(context: Context): kotlinx.coroutines.flow.StateFlow<LyricsDisplayMode> =
        getLyricsDisplayModeFlow(context.applicationContext)

    fun getLyricsDisplayMode(context: Context): LyricsDisplayMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return LyricsDisplayMode.fromStored(prefs.getString(KEY_LYRICS_DISPLAY_MODE, null))
    }

    fun setLyricsDisplayMode(context: Context, mode: LyricsDisplayMode) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LYRICS_DISPLAY_MODE, mode.name).apply()
        getLyricsDisplayModeFlow(context).value = mode
    }

    private fun getDisableDrcFlow(context: Context): MutableStateFlow<Boolean> {
        return _disableDrcFlow ?: synchronized(this) {
            _disableDrcFlow ?: MutableStateFlow(isDisableDrcEnabled(context)).also {
                _disableDrcFlow = it
            }
        }
    }

    fun observeDisableDrc(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getDisableDrcFlow(context.applicationContext)

    fun isDisableDrcEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_DISABLE_DRC, false)
    }

    fun setDisableDrcEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_DISABLE_DRC, enabled).apply()
        getDisableDrcFlow(context).value = enabled
    }

    private fun getLyricsTransBrightnessFlow(context: Context): MutableStateFlow<Float> {
        return _lyricsTransBrightnessFlow ?: synchronized(this) {
            _lyricsTransBrightnessFlow ?: MutableStateFlow(getLyricsTransBrightness(context)).also {
                _lyricsTransBrightnessFlow = it
            }
        }
    }

    fun observeLyricsTransBrightness(context: Context): kotlinx.coroutines.flow.StateFlow<Float> =
        getLyricsTransBrightnessFlow(context.applicationContext)

    fun getLyricsTransBrightness(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_LYRICS_TRANS_BRIGHTNESS, DEFAULT_LYRICS_TRANS_BRIGHTNESS)
            .coerceIn(MIN_LYRICS_TRANS_BRIGHTNESS, MAX_LYRICS_TRANS_BRIGHTNESS)
    }

    fun setLyricsTransBrightness(context: Context, brightness: Float) {
        val clamped = brightness.coerceIn(MIN_LYRICS_TRANS_BRIGHTNESS, MAX_LYRICS_TRANS_BRIGHTNESS)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_LYRICS_TRANS_BRIGHTNESS, clamped).apply()
        getLyricsTransBrightnessFlow(context).value = clamped
    }

    private fun getTranslationFlow(context: Context): MutableStateFlow<Boolean> {
        return _stripTranslationFlow ?: synchronized(this) {
            _stripTranslationFlow ?: MutableStateFlow(isStripTranslationEnabled(context)).also {
                _stripTranslationFlow = it
            }
        }
    }

    private fun getLyricsScaleFlow(context: Context): MutableStateFlow<Float> {
        return _stripLyricsScaleFlow ?: synchronized(this) {
            _stripLyricsScaleFlow ?: MutableStateFlow(getStripLyricsScale(context)).also {
                _stripLyricsScaleFlow = it
            }
        }
    }

    private fun getTransScaleFlow(context: Context): MutableStateFlow<Float> {
        return _stripTransScaleFlow ?: synchronized(this) {
            _stripTransScaleFlow ?: MutableStateFlow(getStripTransScale(context)).also {
                _stripTransScaleFlow = it
            }
        }
    }

    private fun getTopGapFlow(context: Context): MutableStateFlow<Float> {
        return _stripTopGapFlow ?: synchronized(this) {
            _stripTopGapFlow ?: MutableStateFlow(getStripTopGap(context)).also {
                _stripTopGapFlow = it
            }
        }
    }

    private fun getFsVideoLyricsFlow(context: Context): MutableStateFlow<Boolean> {
        return _fsVideoLyricsFlow ?: synchronized(this) {
            _fsVideoLyricsFlow ?: MutableStateFlow(isFullscreenVideoLyricsEnabled(context)).also {
                _fsVideoLyricsFlow = it
            }
        }
    }

    private fun getFsVideoTranslationFlow(context: Context): MutableStateFlow<Boolean> {
        return _fsVideoTranslationFlow ?: synchronized(this) {
            _fsVideoTranslationFlow ?: MutableStateFlow(isFullscreenVideoTranslationEnabled(context)).also {
                _fsVideoTranslationFlow = it
            }
        }
    }

    private fun getFsVideoOrigScaleFlow(context: Context): MutableStateFlow<Float> {
        return _fsVideoOrigScaleFlow ?: synchronized(this) {
            _fsVideoOrigScaleFlow ?: MutableStateFlow(getFullscreenVideoOrigScale(context)).also {
                _fsVideoOrigScaleFlow = it
            }
        }
    }

    private fun getFsVideoTransScaleFlow(context: Context): MutableStateFlow<Float> {
        return _fsVideoTransScaleFlow ?: synchronized(this) {
            _fsVideoTransScaleFlow ?: MutableStateFlow(getFullscreenVideoTransScale(context)).also {
                _fsVideoTransScaleFlow = it
            }
        }
    }

    private fun getTitleTranslationFlow(context: Context): MutableStateFlow<Boolean> {
        return _titleTranslationFlow ?: synchronized(this) {
            _titleTranslationFlow ?: MutableStateFlow(isTitleTranslationEnabled(context)).also {
                _titleTranslationFlow = it
            }
        }
    }

    private fun getTitleTranslateEnglishFlow(context: Context): MutableStateFlow<Boolean> {
        return _titleTranslateEnglishFlow ?: synchronized(this) {
            _titleTranslateEnglishFlow ?: MutableStateFlow(isTitleTranslateEnglishEnabled(context)).also {
                _titleTranslateEnglishFlow = it
            }
        }
    }

    private fun getTitleTranslationScaleFlow(context: Context): MutableStateFlow<Float> {
        return _titleTranslationScaleFlow ?: synchronized(this) {
            _titleTranslationScaleFlow ?: MutableStateFlow(getTitleTranslationScale(context)).also {
                _titleTranslationScaleFlow = it
            }
        }
    }

    fun isStripTranslationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_STRIP_TRANSLATION, true) // 기본값: 켜짐 (true)
    }

    fun setStripTranslationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_STRIP_TRANSLATION, enabled).apply()
        getTranslationFlow(context).value = enabled
    }

    fun getStripLyricsScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_STRIP_LYRICS_SCALE, DEFAULT_STRIP_SCALE)
    }

    fun setStripLyricsScale(context: Context, scale: Float) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_STRIP_LYRICS_SCALE, scale).apply()
        getLyricsScaleFlow(context).value = scale
    }

    fun getStripTransScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_STRIP_TRANS_SCALE, DEFAULT_STRIP_TRANS_SCALE)
    }

    fun setStripTransScale(context: Context, scale: Float) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_STRIP_TRANS_SCALE, scale).apply()
        getTransScaleFlow(context).value = scale
    }

    fun getStripTopGap(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_STRIP_TOP_GAP, DEFAULT_STRIP_TOP_GAP)
    }

    fun setStripTopGap(context: Context, gapDp: Float) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_STRIP_TOP_GAP, gapDp).apply()
        getTopGapFlow(context).value = gapDp
    }

    fun isFullscreenVideoLyricsEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FS_VIDEO_LYRICS, true)
    }

    fun setFullscreenVideoLyricsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FS_VIDEO_LYRICS, enabled).apply()
        getFsVideoLyricsFlow(context).value = enabled
    }

    fun isFullscreenVideoTranslationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FS_VIDEO_TRANSLATION, isStripTranslationEnabled(context))
    }

    fun setFullscreenVideoTranslationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FS_VIDEO_TRANSLATION, enabled).apply()
        getFsVideoTranslationFlow(context).value = enabled
    }

    private fun getFsVideoTranslationOnlyFlow(context: Context): MutableStateFlow<Boolean> =
        _fsVideoTranslationOnlyFlow ?: synchronized(this) {
            _fsVideoTranslationOnlyFlow ?: MutableStateFlow(isFullscreenVideoTranslationOnly(context)).also {
                _fsVideoTranslationOnlyFlow = it
            }
        }

    fun isFullscreenVideoTranslationOnly(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FS_VIDEO_TRANSLATION_ONLY, false)
    }

    fun setFullscreenVideoTranslationOnly(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FS_VIDEO_TRANSLATION_ONLY, enabled).apply()
        getFsVideoTranslationOnlyFlow(context).value = enabled
    }

    private fun getBassHapticBtAutoFlow(context: Context): MutableStateFlow<Boolean> =
        _bassHapticBtAutoFlow ?: synchronized(this) {
            _bassHapticBtAutoFlow ?: MutableStateFlow(isBassHapticBtAutoDelayEnabled(context)).also {
                _bassHapticBtAutoFlow = it
            }
        }

    fun observeBassHapticBtAutoDelayEnabled(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getBassHapticBtAutoFlow(context.applicationContext)

    fun isBassHapticBtAutoDelayEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_BASS_HAPTIC_BT_AUTO, true)
    }

    fun setBassHapticBtAutoDelayEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_BASS_HAPTIC_BT_AUTO, enabled).apply()
        getBassHapticBtAutoFlow(context).value = enabled
    }

    private fun getBassHapticBtDelayMsFlow(context: Context): MutableStateFlow<Int> =
        _bassHapticBtDelayMsFlow ?: synchronized(this) {
            _bassHapticBtDelayMsFlow ?: MutableStateFlow(getBassHapticBtDelayMs(context)).also {
                _bassHapticBtDelayMsFlow = it
            }
        }

    fun observeBassHapticBtDelayMs(context: Context): kotlinx.coroutines.flow.StateFlow<Int> =
        getBassHapticBtDelayMsFlow(context.applicationContext)

    fun getBassHapticBtDelayMs(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_BASS_HAPTIC_BT_DELAY_MS, DEFAULT_BASS_HAPTIC_BT_DELAY_MS)
            .coerceIn(MIN_BASS_HAPTIC_BT_DELAY_MS, MAX_BASS_HAPTIC_BT_DELAY_MS)
    }

    fun setBassHapticBtDelayMs(context: Context, delayMs: Int) {
        val clamped = delayMs.coerceIn(MIN_BASS_HAPTIC_BT_DELAY_MS, MAX_BASS_HAPTIC_BT_DELAY_MS)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BASS_HAPTIC_BT_DELAY_MS, clamped).apply()
        getBassHapticBtDelayMsFlow(context).value = clamped
    }

    fun getFullscreenVideoOrigScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_FS_VIDEO_ORIG_SCALE, DEFAULT_FS_VIDEO_ORIG_SCALE).coerceIn(0.65f, 1.60f)
    }

    fun setFullscreenVideoOrigScale(context: Context, scale: Float) {
        val clamped = scale.coerceIn(0.65f, 1.60f)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_FS_VIDEO_ORIG_SCALE, clamped).apply()
        getFsVideoOrigScaleFlow(context).value = clamped
    }

    fun getFullscreenVideoTransScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_FS_VIDEO_TRANS_SCALE, DEFAULT_FS_VIDEO_TRANS_SCALE).coerceIn(0.55f, 1.50f)
    }

    fun setFullscreenVideoTransScale(context: Context, scale: Float) {
        val clamped = scale.coerceIn(0.55f, 1.50f)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_FS_VIDEO_TRANS_SCALE, clamped).apply()
        getFsVideoTransScaleFlow(context).value = clamped
    }

    fun isTitleTranslationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_TITLE_TRANSLATION_ENABLED, true)
    }

    fun setTitleTranslationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_TITLE_TRANSLATION_ENABLED, enabled).apply()
        getTitleTranslationFlow(context).value = enabled
    }

    fun isTitleTranslateEnglishEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_TITLE_TRANSLATE_ENGLISH, false)
    }

    fun setTitleTranslateEnglishEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_TITLE_TRANSLATE_ENGLISH, enabled).apply()
        getTitleTranslateEnglishFlow(context).value = enabled
    }

    fun getTitleTranslationScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_TITLE_TRANSLATION_SCALE, DEFAULT_TITLE_TRANS_SCALE).coerceIn(0.65f, 1.60f)
    }

    fun setTitleTranslationScale(context: Context, scale: Float) {
        val clamped = scale.coerceIn(0.65f, 1.60f)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_TITLE_TRANSLATION_SCALE, clamped).apply()
        getTitleTranslationScaleFlow(context).value = clamped
    }

    private fun getBassHapticLevelFlow(context: Context): MutableStateFlow<Int> {
        return _bassHapticLevelFlow ?: synchronized(this) {
            _bassHapticLevelFlow ?: MutableStateFlow(getBassHapticLevel(context)).also {
                _bassHapticLevelFlow = it
            }
        }
    }

    fun observeBassHapticLevel(context: Context): kotlinx.coroutines.flow.StateFlow<Int> =
        getBassHapticLevelFlow(context.applicationContext)

    fun getBassHapticLevel(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_BASS_HAPTIC_LEVEL, DEFAULT_BASS_HAPTIC_LEVEL)
            .coerceIn(0, BASS_HAPTIC_LABELS.lastIndex)
    }

    fun setBassHapticLevel(context: Context, level: Int) {
        val clamped = level.coerceIn(0, BASS_HAPTIC_LABELS.lastIndex)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BASS_HAPTIC_LEVEL, clamped).apply()
        getBassHapticLevelFlow(context).value = clamped
    }

    private fun getBassHapticSyncMsFlow(context: Context): MutableStateFlow<Int> {
        return _bassHapticSyncMsFlow ?: synchronized(this) {
            _bassHapticSyncMsFlow ?: MutableStateFlow(getBassHapticSyncMs(context)).also {
                _bassHapticSyncMsFlow = it
            }
        }
    }

    fun observeBassHapticSyncMs(context: Context): kotlinx.coroutines.flow.StateFlow<Int> =
        getBassHapticSyncMsFlow(context.applicationContext)

    fun getBassHapticSyncMs(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_BASS_HAPTIC_SYNC_MS, DEFAULT_BASS_HAPTIC_SYNC_MS)
            .coerceIn(MIN_BASS_HAPTIC_SYNC_MS, MAX_BASS_HAPTIC_SYNC_MS)
    }

    fun setBassHapticSyncMs(context: Context, offsetMs: Int) {
        val clamped = offsetMs.coerceIn(MIN_BASS_HAPTIC_SYNC_MS, MAX_BASS_HAPTIC_SYNC_MS)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BASS_HAPTIC_SYNC_MS, clamped).apply()
        getBassHapticSyncMsFlow(context).value = clamped
    }

    private fun getVocalReactiveLyricsFlow(context: Context): MutableStateFlow<Boolean> {
        return _vocalReactiveLyricsFlow ?: synchronized(this) {
            _vocalReactiveLyricsFlow ?: MutableStateFlow(isVocalReactiveLyricsEnabled(context)).also {
                _vocalReactiveLyricsFlow = it
            }
        }
    }

    fun observeVocalReactiveLyricsEnabled(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getVocalReactiveLyricsFlow(context.applicationContext)

    fun isVocalReactiveLyricsEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_VOCAL_REACTIVE_LYRICS, DEFAULT_VOCAL_REACTIVE_LYRICS)
    }

    fun setVocalReactiveLyricsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_VOCAL_REACTIVE_LYRICS, enabled).apply()
        getVocalReactiveLyricsFlow(context).value = enabled
    }

    /**
     * NOCT v2.0 안전 마이그레이션:
     * - 기본값을 `OFF`로 내리되, 기존 v1 기기에서 명시적으로 켜 두거나 고정 테마를 선택해 둔 사용자는
     *   설정을 잃지 않고 대응하는 5종 추상 광학 대기로 안전하게 이전합니다.
     */
    @Synchronized
    fun migrateMoodEffectV2IfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MOOD_EFFECT_V2_MIGRATED, false)) return
        val hasExplicitEnabled = prefs.contains(KEY_MOOD_EFFECT_ENABLED)
        val rawOverride = prefs.getString(KEY_MOOD_EFFECT_OVERRIDE, "")?.trim().orEmpty()
        val editor = prefs.edit()
        if (rawOverride.isNotBlank()) {
            val mapped = PlayerAtmosphereEffect.fromStoredOrLegacy(rawOverride)
            when {
                mapped == PlayerAtmosphereEffect.OFF -> {
                    editor.putBoolean(KEY_MOOD_EFFECT_ENABLED, false)
                    editor.putString(KEY_MOOD_EFFECT_OVERRIDE, "")
                }
                mapped != null -> {
                    editor.putString(KEY_MOOD_EFFECT_OVERRIDE, mapped.name)
                    if (!hasExplicitEnabled) {
                        editor.putBoolean(KEY_MOOD_EFFECT_ENABLED, true)
                    }
                }
                else -> {
                    editor.putString(KEY_MOOD_EFFECT_OVERRIDE, "")
                }
            }
        }
        editor.putBoolean(KEY_MOOD_EFFECT_V2_MIGRATED, true).apply()
    }

    private fun getMoodEffectEnabledFlow(context: Context): MutableStateFlow<Boolean> {
        return _moodEffectEnabledFlow ?: synchronized(this) {
            _moodEffectEnabledFlow ?: MutableStateFlow(isMoodEffectEnabled(context)).also {
                _moodEffectEnabledFlow = it
            }
        }
    }

    fun observeMoodEffectEnabled(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getMoodEffectEnabledFlow(context.applicationContext)

    fun isMoodEffectEnabled(context: Context): Boolean {
        migrateMoodEffectV2IfNeeded(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_MOOD_EFFECT_ENABLED, DEFAULT_MOOD_EFFECT_ENABLED)
    }

    fun setMoodEffectEnabled(context: Context, enabled: Boolean) {
        migrateMoodEffectV2IfNeeded(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_MOOD_EFFECT_ENABLED, enabled).apply()
        getMoodEffectEnabledFlow(context).value = enabled
    }

    private fun getMoodEffectOverrideFlow(context: Context): MutableStateFlow<String> {
        return _moodEffectOverrideFlow ?: synchronized(this) {
            _moodEffectOverrideFlow ?: MutableStateFlow(getMoodEffectOverride(context)).also {
                _moodEffectOverrideFlow = it
            }
        }
    }

    fun observeMoodEffectOverride(context: Context): kotlinx.coroutines.flow.StateFlow<String> =
        getMoodEffectOverrideFlow(context.applicationContext)

    fun getMoodEffectOverride(context: Context): String {
        migrateMoodEffectV2IfNeeded(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MOOD_EFFECT_OVERRIDE, DEFAULT_MOOD_EFFECT_OVERRIDE) ?: DEFAULT_MOOD_EFFECT_OVERRIDE
        if (raw.isBlank()) return ""
        return PlayerAtmosphereEffect.fromStoredOrLegacy(raw)?.takeIf { it.isActive }?.name.orEmpty()
    }

    fun setMoodEffectOverride(context: Context, themeName: String) {
        migrateMoodEffectV2IfNeeded(context)
        val trimmed = themeName.trim()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (trimmed.isBlank()) {
            prefs.edit().putString(KEY_MOOD_EFFECT_OVERRIDE, "").apply()
            getMoodEffectOverrideFlow(context).value = ""
            return
        }
        val mapped = PlayerAtmosphereEffect.fromStoredOrLegacy(trimmed)
        if (mapped == PlayerAtmosphereEffect.OFF) {
            prefs.edit().putString(KEY_MOOD_EFFECT_OVERRIDE, "").apply()
            getMoodEffectOverrideFlow(context).value = ""
            setMoodEffectEnabled(context, false)
        } else {
            val normalized = mapped?.name.orEmpty()
            prefs.edit().putString(KEY_MOOD_EFFECT_OVERRIDE, normalized).apply()
            getMoodEffectOverrideFlow(context).value = normalized
        }
    }

    /** Resets all custom settings displayed on Settings → Lyrics & Sing back to NOCT defaults. */
    fun resetLyricsCustomSettings(context: Context) {
        setLyricsDisplayMode(context, LyricsDisplayMode.DEFAULT)
        setTitleTranslationEnabled(context, DEFAULT_TITLE_TRANSLATION_ENABLED)
        setTitleTranslateEnglishEnabled(context, DEFAULT_TITLE_TRANSLATE_ENGLISH)
        setTitleTranslationScale(context, DEFAULT_TITLE_TRANS_SCALE)
        setStripTranslationEnabled(context, DEFAULT_STRIP_TRANSLATION)
        setStripLyricsScale(context, DEFAULT_STRIP_SCALE)
        setStripTransScale(context, DEFAULT_STRIP_TRANS_SCALE)
        setStripTopGap(context, DEFAULT_STRIP_TOP_GAP)
        setFullscreenVideoOrigScale(context, DEFAULT_FS_VIDEO_ORIG_SCALE)
        setFullscreenVideoTransScale(context, DEFAULT_FS_VIDEO_TRANS_SCALE)
        setLyricsTransBrightness(context, DEFAULT_LYRICS_TRANS_BRIGHTNESS)
    }

    /** Resets all custom settings displayed on Settings → Player back to NOCT defaults. */
    fun resetPlayerCustomSettings(context: Context) {
        setShowAudioBitrateEnabled(context, DEFAULT_SHOW_AUDIO_BITRATE)
        setRtaGhostPeakHoldEnabled(context, DEFAULT_RTA_GHOST_PEAK_HOLD)
        setRtaDspCompareEnabled(context, DEFAULT_RTA_DSP_COMPARE)
        setRtaFreqScaleEnabled(context, DEFAULT_RTA_FREQ_SCALE)
        setBassHapticLevel(context, DEFAULT_BASS_HAPTIC_LEVEL)
        setBassHapticSyncMs(context, DEFAULT_BASS_HAPTIC_SYNC_MS)
        setBassHapticBtAutoDelayEnabled(context, DEFAULT_BASS_HAPTIC_BT_AUTO)
        setBassHapticBtDelayMs(context, DEFAULT_BASS_HAPTIC_BT_DELAY_MS)
        setVocalReactiveLyricsEnabled(context, DEFAULT_VOCAL_REACTIVE_LYRICS)
        setMoodEffectEnabled(context, DEFAULT_MOOD_EFFECT_ENABLED)
        setMoodEffectOverride(context, DEFAULT_MOOD_EFFECT_OVERRIDE)
    }

    fun reload(context: Context) {
        migrateMoodEffectV2IfNeeded(context)
        _stripTranslationFlow?.value = isStripTranslationEnabled(context)
        _stripLyricsScaleFlow?.value = getStripLyricsScale(context)
        _stripTransScaleFlow?.value = getStripTransScale(context)
        _stripTopGapFlow?.value = getStripTopGap(context)
        _fsVideoLyricsFlow?.value = isFullscreenVideoLyricsEnabled(context)
        _fsVideoTranslationFlow?.value = isFullscreenVideoTranslationEnabled(context)
        _fsVideoTranslationOnlyFlow?.value = isFullscreenVideoTranslationOnly(context)
        _fsVideoOrigScaleFlow?.value = getFullscreenVideoOrigScale(context)
        _fsVideoTransScaleFlow?.value = getFullscreenVideoTransScale(context)
        _titleTranslationFlow?.value = isTitleTranslationEnabled(context)
        _titleTranslateEnglishFlow?.value = isTitleTranslateEnglishEnabled(context)
        _titleTranslationScaleFlow?.value = getTitleTranslationScale(context)
        _showAudioBitrateFlow?.value = isShowAudioBitrateEnabled(context)
        _rtaGhostPeakHoldFlow?.value = isRtaGhostPeakHoldEnabled(context)
        _rtaDspCompareFlow?.value = isRtaDspCompareEnabled(context)
        _rtaFreqScaleFlow?.value = isRtaFreqScaleEnabled(context)
        _bassHapticLevelFlow?.value = getBassHapticLevel(context)
        _bassHapticSyncMsFlow?.value = getBassHapticSyncMs(context)
        _bassHapticBtAutoFlow?.value = isBassHapticBtAutoDelayEnabled(context)
        _bassHapticBtDelayMsFlow?.value = getBassHapticBtDelayMs(context)
        _vocalReactiveLyricsFlow?.value = isVocalReactiveLyricsEnabled(context)
        _moodEffectEnabledFlow?.value = isMoodEffectEnabled(context)
        _moodEffectOverrideFlow?.value = getMoodEffectOverride(context)
        _lyricsTransBrightnessFlow?.value = getLyricsTransBrightness(context)
        _disableDrcFlow?.value = isDisableDrcEnabled(context)
        _lyricsDisplayModeFlow?.value = getLyricsDisplayMode(context)
    }

    @Composable
    fun rememberStripTranslationEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getTranslationFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberStripLyricsScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getLyricsScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberStripTransScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getTransScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberStripTopGap(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getTopGapFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoLyricsEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoLyricsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoTranslationEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoTranslationFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoTranslationOnly(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoTranslationOnlyFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassHapticBtAutoDelayEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getBassHapticBtAutoFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassHapticBtDelayMs(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getBassHapticBtDelayMsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoOrigScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoOrigScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoTransScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoTransScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberTitleTranslationEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getTitleTranslationFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberTitleTranslateEnglishEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getTitleTranslateEnglishFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberTitleTranslationScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getTitleTranslationScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassHapticLevel(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getBassHapticLevelFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassHapticSyncMs(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getBassHapticSyncMsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberVocalReactiveLyricsEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getVocalReactiveLyricsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberMoodEffectEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getMoodEffectEnabledFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberMoodEffectOverride(): String {
        val context = LocalContext.current
        val flow = remember(context) { getMoodEffectOverrideFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberLyricsTransBrightness(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getLyricsTransBrightnessFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberDisableDrc(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getDisableDrcFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    private fun getShowAudioBitrateFlow(context: Context): MutableStateFlow<Boolean> {
        return _showAudioBitrateFlow ?: synchronized(this) {
            _showAudioBitrateFlow ?: MutableStateFlow(isShowAudioBitrateEnabled(context)).also {
                _showAudioBitrateFlow = it
            }
        }
    }

    fun observeShowAudioBitrateEnabled(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getShowAudioBitrateFlow(context.applicationContext)

    fun isShowAudioBitrateEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_SHOW_AUDIO_BITRATE, DEFAULT_SHOW_AUDIO_BITRATE)
    }

    fun setShowAudioBitrateEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SHOW_AUDIO_BITRATE, enabled).apply()
        getShowAudioBitrateFlow(context).value = enabled
    }

    @Composable
    fun rememberShowAudioBitrateEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getShowAudioBitrateFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberLyricsDisplayMode(): LyricsDisplayMode {
        val context = LocalContext.current
        val flow = remember(context) { getLyricsDisplayModeFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    private fun getRtaGhostPeakHoldFlow(context: Context): MutableStateFlow<Boolean> {
        return _rtaGhostPeakHoldFlow ?: synchronized(this) {
            _rtaGhostPeakHoldFlow ?: MutableStateFlow(isRtaGhostPeakHoldEnabled(context)).also {
                _rtaGhostPeakHoldFlow = it
            }
        }
    }

    fun isRtaGhostPeakHoldEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_RTA_GHOST_PEAK_HOLD, DEFAULT_RTA_GHOST_PEAK_HOLD)
    }

    fun setRtaGhostPeakHoldEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_RTA_GHOST_PEAK_HOLD, enabled).apply()
        getRtaGhostPeakHoldFlow(context).value = enabled
    }

    @Composable
    fun rememberRtaGhostPeakHoldEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getRtaGhostPeakHoldFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    private fun getRtaDspCompareFlow(context: Context): MutableStateFlow<Boolean> {
        return _rtaDspCompareFlow ?: synchronized(this) {
            _rtaDspCompareFlow ?: MutableStateFlow(isRtaDspCompareEnabled(context)).also {
                _rtaDspCompareFlow = it
            }
        }
    }

    fun isRtaDspCompareEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_RTA_DSP_COMPARE, DEFAULT_RTA_DSP_COMPARE)
    }

    fun setRtaDspCompareEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_RTA_DSP_COMPARE, enabled).apply()
        getRtaDspCompareFlow(context).value = enabled
    }

    @Composable
    fun rememberRtaDspCompareEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getRtaDspCompareFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    private fun getRtaFreqScaleFlow(context: Context): MutableStateFlow<Boolean> {
        return _rtaFreqScaleFlow ?: synchronized(this) {
            _rtaFreqScaleFlow ?: MutableStateFlow(isRtaFreqScaleEnabled(context)).also {
                _rtaFreqScaleFlow = it
            }
        }
    }

    fun isRtaFreqScaleEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_RTA_FREQ_SCALE, DEFAULT_RTA_FREQ_SCALE)
    }

    fun setRtaFreqScaleEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_RTA_FREQ_SCALE, enabled).apply()
        getRtaFreqScaleFlow(context).value = enabled
    }

    @Composable
    fun rememberRtaFreqScaleEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getRtaFreqScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }
}
