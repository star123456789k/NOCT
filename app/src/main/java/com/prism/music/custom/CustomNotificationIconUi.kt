package com.prism.music.custom

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke

object CustomNotificationIconUi {

    @Composable
    fun NotificationIconStyleSection() {
        val context = LocalContext.current
        var currentStyle by remember { mutableStateOf(CustomNotificationIconHelper.getStyle(context)) }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = com.prism.music.trBi("알림 아이콘 스타일", "Notification icon style"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ObsidianColors.TextPrimary,
                )
                Text(
                    text = currentStyle.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = ObsidianColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Text(
                text = com.prism.music.trBi(
                    "미디어 재생 시 상단 상태바 및 알림창에 표시되는 작은 로고를 변경합니다.",
                    "Changes the small logo shown in the status bar and media notification while playing.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = ObsidianColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NotificationIconStyle.entries.forEach { style ->
                    NotificationStyleCard(
                        style = style,
                        isSelected = style == currentStyle,
                        modifier = Modifier.weight(1f),
                    ) {
                        currentStyle = style
                        CustomNotificationIconHelper.setStyle(context, style)
                        Toast.makeText(
                            context,
                            com.prism.music.trBi("${style.title} 스타일로 변경되었습니다.", "Notification icon changed to ${style.title}."),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }
    }

    @Composable
    private fun NotificationStyleCard(
        style: NotificationIconStyle,
        isSelected: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
    ) {
        val shape = RoundedCornerShape(14.dp)
        val bgColor = if (isSelected) ObsidianColors.SurfaceLevel3 else ObsidianColors.SurfaceLevel2

        Column(
            modifier = modifier
                .clip(shape)
                .background(bgColor)
                .then(
                    if (isSelected) {
                        Modifier.border(1.dp, Color.White.copy(alpha = 0.72f), shape)
                    } else {
                        Modifier.obsidianSpecularStroke(shape, ObsidianStrokeTier.Level2)
                    },
                )
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) ObsidianColors.Canvas else ObsidianColors.SurfaceLevel1),
                contentAlignment = Alignment.Center,
            ) {
                if (style == NotificationIconStyle.HIDDEN) {
                    Text(
                        text = "Ø",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = ObsidianColors.TextTertiary,
                    )
                } else {
                    Icon(
                        painter = painterResource(style.iconRes),
                        contentDescription = style.title,
                        modifier = Modifier.size(22.dp),
                        tint = if (isSelected) Color.White else ObsidianColors.TextPrimary,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = style.title,
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isSelected) Color.White else ObsidianColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
