package com.prism.music.custom

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.prism.music.R

/**
 * 상단 알림창(빠른 설정 패널)에서 NOCT 플로팅 가사를 1탭으로 ON/OFF하거나
 * 잠금(터치 투과) 상태를 즉시 해제하는 Quick Settings 타일.
 */
class FloatingLyricsTileService : TileService() {

    override fun onStartListening() {
        refresh()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val cur = FloatingLyricsSettings.get(this)
        val hasPerm = FloatingLyricsSettings.canDrawOverlays(this)
        when {
            !cur.enabled || !hasPerm -> {
                FloatingLyricsSettings.update(this) { it.copy(enabled = true) }
                if (!hasPerm) {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (Build.VERSION.SDK_INT >= 34) {
                        startActivityAndCollapse(
                            PendingIntent.getActivity(
                                this,
                                0,
                                permIntent,
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                            )
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        startActivityAndCollapse(permIntent)
                    }
                }
            }
            cur.touchThrough -> {
                // 잠금(터치 투과) 안전 해제: 1탭으로 즉시 잠금을 해제해 조작 복구
                FloatingLyricsSettings.update(this) { it.copy(touchThrough = false) }
            }
            else -> {
                FloatingLyricsSettings.update(this) { it.copy(enabled = false) }
            }
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val config = FloatingLyricsSettings.get(this)
        val hasPerm = FloatingLyricsSettings.canDrawOverlays(this)
        val active = config.enabled && hasPerm
        val locked = active && config.touchThrough
        val needsPerm = config.enabled && !hasPerm

        tile.label = getString(R.string.tile_floating_lyrics)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_floating_lyrics)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                locked -> com.prism.music.trBi("잠금됨 · 탭 해제", "Locked · Tap unlock")
                active -> config.mode.label
                needsPerm -> com.prism.music.trBi("권한 필요", "Permission needed")
                else -> com.prism.music.trBi("꺼짐", "Off")
            }
        }
        tile.contentDescription = when {
            locked -> com.prism.music.trBi("플로팅 가사 잠금됨, 탭하여 잠금 해제", "Floating lyrics locked, tap to unlock")
            active -> com.prism.music.trBi("플로팅 가사 켜짐, 탭하여 끄기", "Floating lyrics on, tap to turn off")
            needsPerm -> com.prism.music.trBi("플로팅 가사 권한 필요", "Floating lyrics permission needed")
            else -> com.prism.music.trBi("플로팅 가사 꺼짐, 탭하여 켜기", "Floating lyrics off, tap to turn on")
        }
        tile.updateTile()
    }

    companion object {
        fun update(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, FloatingLyricsTileService::class.java))
            }
        }
    }
}
