package com.prism.music.custom

import android.content.Context
import androidx.annotation.DrawableRes
import com.prism.music.R

enum class NotificationIconStyle(
    val id: String,
    private val titleKo: String,
    private val titleEn: String,
    @DrawableRes val iconRes: Int
) {
    DEFAULT("default", "기본 (Prism)", "Default (Prism)", R.drawable.ic_notification),
    YTM("ytm", "YouTube Music", "YouTube Music", R.drawable.ic_custom_notif_ytm),
    HIDDEN("hidden", "숨김 (완전 투명)", "Hidden (transparent)", R.drawable.ic_custom_notif_transparent);

    val title: String
        get() = if (this == DEFAULT) {
            com.prism.music.trBi("기본 (${com.prism.music.Strings.brand.label})", "Default (${com.prism.music.Strings.brand.label})")
        } else {
            com.prism.music.trBi(titleKo, titleEn)
        }

    companion object {
        fun fromId(id: String?): NotificationIconStyle =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

object CustomNotificationIconHelper {
    private const val PREFS_NAME = "custom_notification_prefs"
    private const val KEY_ICON_STYLE = "notification_icon_style"

    var onIconChanged: (() -> Unit)? = null

    fun getStyle(context: Context): NotificationIconStyle {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return NotificationIconStyle.fromId(prefs.getString(KEY_ICON_STYLE, NotificationIconStyle.DEFAULT.id))
    }

    fun setStyle(context: Context, style: NotificationIconStyle) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ICON_STYLE, style.id).apply()
        onIconChanged?.invoke()
    }

    @DrawableRes
    fun getNotificationIcon(context: Context): Int {
        return getStyle(context).iconRes
    }
}
