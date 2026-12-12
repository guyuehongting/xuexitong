package com.example.homeworkreminder.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.reminder.NotificationPrompt

/**
 * 通知发不出去时的常驻提示条。
 *
 * 以前只在「提醒设置」里打开总开关时才申请 POST_NOTIFICATIONS：从没进过那个弹窗的用户会一直收不到
 * 任何作业提醒，界面上也看不出原因。这里把缺口摆到作业列表顶上，一点就能补上。
 */
@Composable
internal fun NotificationPromptNotice(prompt: NotificationPrompt, onAction: () -> Unit) {
    if (prompt == NotificationPrompt.NONE) return
    val ask = prompt == NotificationPrompt.REQUEST
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Notifications, contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (ask) "开启通知，作业提醒才能弹出" else "通知已被关闭，作业提醒不会弹出",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onAction) {
                Text(if (ask) "开启" else "去设置", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
