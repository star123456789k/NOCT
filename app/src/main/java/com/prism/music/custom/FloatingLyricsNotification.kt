package com.prism.music.custom

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 알림창(상태바 서랍)에서 플로팅 가사를 1탭으로 ON/OFF하거나,
 * 잠금(터치 투과) 상태에서 절대 갇히지 않도록 즉시 잠금 해제할 수 있는 조용한 빠른 제어 알림.
 */
object FloatingLyricsNotification {
    const val CHANNEL_ID = "floating_lyrics_control"
    const val NOTIFICATION_ID = 47201
    const val ACTION_TOGGLE = "com.prism.music.custom.ACTION_TOGGLE_FLOATING_LYRICS"
    const val ACTION_UNLOCK = "com.prism.music.custom.ACTION_UNLOCK_FLOATING_LYRICS"

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            com.prism.music.trBi("플로팅 가사 빠른 제어", "Floating lyrics quick control"),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = com.prism.music.trBi(
                "알림창에서 NOCT 플로팅 가사를 바로 켜고 끄거나 터치 잠금을 해제합니다",
                "Quickly toggle NOCT floating lyrics or unlock touch-through mode from the notification shade",
            )
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun sync(
        context: Context,
        config: FloatingLyricsConfig,
        songTitle: String?,
        hasSong: Boolean,
    ) {
        val hasOverlayPerm = FloatingLyricsSettings.canDrawOverlays(context)
        val isLockedAndActive = config.enabled && hasOverlayPerm && config.touchThrough
        // 안전장치: 터치 투과 잠금 중에는 별도 알림 설정이 꺼져 있어도 잠금 해제 경로를 자동 제공
        val shouldShow = isLockedAndActive || (config.showNotificationControl && hasSong)
        if (!shouldShow) {
            cancel(context)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nmCompat = NotificationManagerCompat.from(context)
        if (!nmCompat.areNotificationsEnabled()) return

        ensureChannel(context)

        val active = config.enabled && hasOverlayPerm
        val needsPerm = config.enabled && !hasOverlayPerm

        val togglePendingIntent: PendingIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, FloatingLyricsToggleReceiver::class.java).apply { action = ACTION_TOGGLE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val unlockPendingIntent: PendingIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 2,
            Intent(context, FloatingLyricsToggleReceiver::class.java).apply { action = ACTION_UNLOCK },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val contentPendingIntent: PendingIntent = when {
            needsPerm -> {
                // Android 12+ 알림 트램펄린 제한 회피: 권한 화면은 Activity PendingIntent로 직접 실행
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                PendingIntent.getActivity(
                    context,
                    NOTIFICATION_ID + 1,
                    permIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            isLockedAndActive -> unlockPendingIntent
            else -> togglePendingIntent
        }

        val cleanTitle = songTitle?.trim().orEmpty()
        val title = when {
            isLockedAndActive -> com.prism.music.trBi("플로팅 가사 잠금됨 (터치 통과)", "Floating lyrics locked (touch-through)")
            active -> com.prism.music.trBi("NOCT 플로팅 가사 켜짐 · %s", "NOCT floating lyrics on · %s", config.mode.label)
            needsPerm -> com.prism.music.trBi("플로팅 가사 · 권한 필요", "Floating lyrics · Permission needed")
            else -> com.prism.music.trBi("NOCT 플로팅 가사 꺼짐", "NOCT floating lyrics off")
        }
        val subtitle = when {
            isLockedAndActive -> com.prism.music.trBi("탭하여 잠금 해제 (컨트롤 및 드래그 복구)", "Tap to unlock controls and dragging")
            active -> if (cleanTitle.isNotEmpty()) {
                com.prism.music.trBi("$cleanTitle · 탭하여 끄기", "$cleanTitle · Tap to turn off")
            } else {
                com.prism.music.trBi("탭하여 플로팅 가사 끄기", "Tap to turn off floating lyrics")
            }
            needsPerm -> com.prism.music.trBi("탭하여 '다른 앱 위에 표시' 권한 허용", "Tap to allow 'Display over other apps'")
            else -> if (cleanTitle.isNotEmpty()) {
                com.prism.music.trBi("$cleanTitle · 탭하여 켜기", "$cleanTitle · Tap to turn on")
            } else {
                com.prism.music.trBi("탭하여 플로팅 가사 켜기", "Tap to turn on floating lyrics")
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CustomNotificationIconHelper.getNotificationIcon(context))
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (isLockedAndActive) {
            builder.addAction(0, com.prism.music.trBi("잠금 해제", "Unlock"), unlockPendingIntent)
            builder.addAction(0, com.prism.music.trBi("끄기", "Off"), togglePendingIntent)
        } else {
            val buttonLabel = when {
                active -> com.prism.music.trBi("끄기", "Off")
                needsPerm -> com.prism.music.trBi("권한 설정", "Grant permission")
                else -> com.prism.music.trBi("켜기", "On")
            }
            builder.addAction(0, buttonLabel, contentPendingIntent)
        }

        runCatching { nmCompat.notify(NOTIFICATION_ID, builder.build()) }
    }

    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}

class FloatingLyricsToggleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val appCtx = context.applicationContext
        when (intent?.action) {
            FloatingLyricsNotification.ACTION_UNLOCK -> {
                FloatingLyricsSettings.update(appCtx) { it.copy(touchThrough = false) }
                FloatingLyricsNotification.sync(appCtx, FloatingLyricsSettings.get(appCtx), null, hasSong = true)
            }
            FloatingLyricsNotification.ACTION_TOGGLE -> {
                val cur = FloatingLyricsSettings.get(appCtx)
                val nextEnabled = !cur.enabled
                FloatingLyricsSettings.update(appCtx) {
                    it.copy(
                        enabled = nextEnabled,
                        touchThrough = if (!nextEnabled) false else it.touchThrough,
                    )
                }
                FloatingLyricsNotification.sync(appCtx, FloatingLyricsSettings.get(appCtx), null, hasSong = true)
            }
        }
    }
}
