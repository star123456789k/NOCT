package com.prism.music.custom

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.annotation.DrawableRes
import com.prism.music.R
import com.prism.music.Strings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 앱 표시 이름 선택지: 시그니처 기본 NOCT (앱 내 문구 및 런처 라벨 모두 연동). */
enum class AppBrandName(
    val key: String,
    val label: String,
    private val descriptionKo: String,
    private val descriptionEn: String,
) {
    NOCT(
        key = "noct",
        label = "NOCT",
        descriptionKo = "시그니처 기본 앱 이름 · 앱 내 문구를 NOCT로 표시",
        descriptionEn = "Signature default name · Displays NOCT throughout the app",
    ),
    YT_MUSIC(
        key = "yt_music",
        label = "YT Music",
        descriptionKo = "보조 옵션 · 앱 이름과 문구를 YT Music으로 표시",
        descriptionEn = "Optional legacy label · Displays YT Music as the app name",
    );

    val description: String get() = if (com.prism.music.isKoreanLocale()) descriptionKo else descriptionEn

    companion object {
        fun fromKey(key: String?): AppBrandName = when (key) {
            YT_MUSIC.key -> YT_MUSIC
            else -> NOCT // null, "noct", and legacy "prism" cleanly resolve to NOCT
        }
    }
}

/** 앱 런처 아이콘 선택지: 1번 시그니처 기본 NOCT Obsidian, 보조 클래식 레드(YTM). */
enum class CustomAppIconPreset(
    val key: String,
    val title: String,
    val alias: String,
    @DrawableRes val backgroundRes: Int,
    @DrawableRes val foregroundRes: Int,
    private val descriptionKo: String,
    private val descriptionEn: String,
) {
    NOCT_OBSIDIAN(
        key = "noct_obsidian",
        title = "NOCT Obsidian",
        alias = ".MainActivity",
        backgroundRes = R.drawable.ic_launcher_background,
        foregroundRes = R.drawable.ic_launcher_foreground,
        descriptionKo = "시그니처 NOCT 초승달 광학 링 (Nocturne Eclipse)",
        descriptionEn = "Signature NOCT Nocturne Eclipse crescent icon",
    ),
    YTM(
        key = "ytm",
        title = "YT Music",
        alias = ".IconCustomYtm",
        backgroundRes = R.drawable.ic_custom_bg_ytm,
        foregroundRes = R.drawable.ic_custom_fg_ytm,
        descriptionKo = "보조 YT Music 클래식 아이콘",
        descriptionEn = "Optional classic YT Music icon",
    );

    val description: String get() = if (com.prism.music.isKoreanLocale()) descriptionKo else descriptionEn

    companion object {
        fun fromKey(key: String?): CustomAppIconPreset = when (key) {
            YTM.key -> YTM
            else -> NOCT_OBSIDIAN // null, "noct_obsidian", and legacy "default" map to NOCT Obsidian
        }

        fun fromAlias(alias: String): CustomAppIconPreset = when (alias) {
            ".IconCustomYtm", ".IconYtmNamePrism" -> YTM
            else -> NOCT_OBSIDIAN
        }
    }
}

object CustomAppIconHelper {
    private const val PREFS_NAME = "star_app_icon_prefs"
    private const val KEY_SELECTED_ICON = "selected_app_icon"
    private const val KEY_APP_BRAND = "selected_app_brand"
    internal const val KEY_NOCT_REBRAND_MIGRATED_V1 = "noct_rebrand_migrated_v1"

    private const val DEFAULT_ENABLED_ALIAS = ".MainActivity"

    val ALL_KNOWN_ALIASES = listOf(
        ".MainActivity",
        ".IconPrismNameYtm",
        ".IconYtmNamePrism",
        ".IconCustomYtm",
    )

    private val _currentPresetFlow = MutableStateFlow(CustomAppIconPreset.NOCT_OBSIDIAN)
    val currentPresetFlow: StateFlow<CustomAppIconPreset> = _currentPresetFlow.asStateFlow()

    private val _currentBrandFlow = MutableStateFlow(AppBrandName.NOCT)
    val currentBrandFlow: StateFlow<AppBrandName> = _currentBrandFlow.asStateFlow()

    private fun component(context: Context, alias: String): ComponentName =
        ComponentName(context.packageName, "com.prism.music$alias")

    /** (아이콘, 앱 이름) 조합에 대응하는 단일 런처 activity-alias 이름. */
    fun aliasFor(preset: CustomAppIconPreset, brand: AppBrandName): String = when (preset) {
        CustomAppIconPreset.NOCT_OBSIDIAN -> when (brand) {
            AppBrandName.NOCT -> ".MainActivity"
            AppBrandName.YT_MUSIC -> ".IconPrismNameYtm"
        }
        CustomAppIconPreset.YTM -> when (brand) {
            AppBrandName.NOCT -> ".IconYtmNamePrism"
            AppBrandName.YT_MUSIC -> ".IconCustomYtm"
        }
    }

    /**
     * Initializes brand & launcher icon state. On the first launch after upgrading to NOCT,
     * migrates any legacy saved brand/icon preference or sticky PackageManager activity-alias
     * (such as `.IconCustomYtm` / `.IconPrismNameYtm`) back to `.MainActivity` (`NOCT` + `NOCT Obsidian`)
     * once, while honoring any subsequent manual picks.
     *
     * When [asyncAliasSync] is true (used in `PrismApp.onCreate()`), PackageManager IPC runs on a
     * background thread so cold-start never blocks the main thread.
     */
    fun init(context: Context, asyncAliasSync: Boolean = false) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_NOCT_REBRAND_MIGRATED_V1, false)) {
            prefs.edit()
                .putString(KEY_APP_BRAND, AppBrandName.NOCT.key)
                .putString(KEY_SELECTED_ICON, CustomAppIconPreset.NOCT_OBSIDIAN.key)
                .putBoolean(KEY_NOCT_REBRAND_MIGRATED_V1, true)
                .apply()
            _currentBrandFlow.value = AppBrandName.NOCT
            _currentPresetFlow.value = CustomAppIconPreset.NOCT_OBSIDIAN
            Strings.setBrand(AppBrandName.NOCT)
            if (asyncAliasSync) {
                val appCtx = context.applicationContext
                Thread(
                    { runCatching { applyLauncherAlias(appCtx, CustomAppIconPreset.NOCT_OBSIDIAN, AppBrandName.NOCT) } },
                    "NoctIconSync",
                ).start()
            } else {
                applyLauncherAlias(context, CustomAppIconPreset.NOCT_OBSIDIAN, AppBrandName.NOCT)
            }
            return
        }
        val brand = getCurrentBrand(context)
        val preset = getCurrentPreset(context)
        _currentBrandFlow.value = brand
        _currentPresetFlow.value = preset
        Strings.setBrand(brand)
    }

    fun getCurrentBrand(context: Context): AppBrandName {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_APP_BRAND, null)
        if (saved != null) return AppBrandName.fromKey(saved)
        // Check enabled launcher alias as fallback
        val pm = context.packageManager
        val ytmNameAliases = listOf(".IconPrismNameYtm", ".IconCustomYtm")
        for (alias in ytmNameAliases) {
            val state = runCatching { pm.getComponentEnabledSetting(component(context, alias)) }
                .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return AppBrandName.YT_MUSIC
            }
        }
        return AppBrandName.NOCT
    }

    fun getCurrentPreset(context: Context): CustomAppIconPreset {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedKey = prefs.getString(KEY_SELECTED_ICON, null)
        if (savedKey != null) return CustomAppIconPreset.fromKey(savedKey)
        val pm = context.packageManager
        for (alias in listOf(".IconYtmNamePrism", ".IconCustomYtm")) {
            val state = runCatching { pm.getComponentEnabledSetting(component(context, alias)) }
                .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return CustomAppIconPreset.YTM
            }
        }
        return CustomAppIconPreset.NOCT_OBSIDIAN
    }

    /**
     * 백업 복원 직후 저장된 앱 이름 및 커스텀 런처 아이콘 프리셋을 PackageManager alias와 문자열에 자동 재적용합니다.
     */
    fun applyRestoredIconIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedIcon = prefs.getString(KEY_SELECTED_ICON, null)
        val savedBrand = prefs.getString(KEY_APP_BRAND, null)
        val targetPreset = CustomAppIconPreset.fromKey(savedIcon)
        val targetBrand = AppBrandName.fromKey(savedBrand)
        Strings.setBrand(targetBrand)
        _currentBrandFlow.value = targetBrand
        _currentPresetFlow.value = targetPreset
        if (savedIcon != null || savedBrand != null) {
            applyLauncherAlias(context, targetPreset, targetBrand)
        }
    }

    fun setAppBrand(context: Context, brand: AppBrandName) {
        val preset = _currentPresetFlow.value
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_APP_BRAND, brand.key).apply()
        Strings.setBrand(brand)
        _currentBrandFlow.value = brand
        applyLauncherAlias(context, preset, brand)

        Toast.makeText(
            context,
            com.prism.music.trBi(
                "앱 이름이 ${brand.label}(으)로 변경되었습니다\n(런처 반영에 잠시 시간이 걸릴 수 있습니다)",
                "App name changed to ${brand.label}\n(Your launcher may take a moment to update)",
            ),
            Toast.LENGTH_SHORT,
        ).show()
    }

    fun setAppIcon(context: Context, preset: CustomAppIconPreset) {
        val brand = _currentBrandFlow.value
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_ICON, preset.key).apply()
        _currentPresetFlow.value = preset
        applyLauncherAlias(context, preset, brand)

        Toast.makeText(
            context,
            com.prism.music.trBi(
                "${preset.title} 아이콘으로 변경되었습니다\n(런처 반영에 잠시 시간이 걸릴 수 있습니다)",
                "App icon changed to ${preset.title}\n(Your launcher may take a moment to update)",
            ),
            Toast.LENGTH_SHORT,
        ).show()
    }

    internal fun needsComponentStateChange(
        currentState: Int,
        wantEnabled: Boolean,
        defaultEnabledInManifest: Boolean,
    ): Boolean = if (wantEnabled) {
        currentState != PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
            !(defaultEnabledInManifest && currentState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
    } else {
        currentState != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
            !(!defaultEnabledInManifest && currentState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
    }

    private fun applyLauncherAlias(context: Context, preset: CustomAppIconPreset, brand: AppBrandName) {
        val pm = context.packageManager
        val targetAlias = aliasFor(preset, brand)
        val targetComponent = component(context, targetAlias)

        runCatching {
            val cur = pm.getComponentEnabledSetting(targetComponent)
            if (needsComponentStateChange(cur, wantEnabled = true, defaultEnabledInManifest = targetAlias == DEFAULT_ENABLED_ALIAS)) {
                pm.setComponentEnabledSetting(
                    targetComponent,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }

        ALL_KNOWN_ALIASES.filter { it != targetAlias }.forEach { otherAlias ->
            runCatching {
                val otherComponent = component(context, otherAlias)
                val cur = pm.getComponentEnabledSetting(otherComponent)
                if (needsComponentStateChange(cur, wantEnabled = false, defaultEnabledInManifest = otherAlias == DEFAULT_ENABLED_ALIAS)) {
                    pm.setComponentEnabledSetting(
                        otherComponent,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
    }
}
