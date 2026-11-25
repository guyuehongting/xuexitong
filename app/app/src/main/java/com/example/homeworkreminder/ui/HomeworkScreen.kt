package com.example.homeworkreminder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.net.HtmlParsers
import com.example.homeworkreminder.reminder.DEBUG_JOB_ID
import kotlinx.coroutines.delay

@Composable
internal fun HomeworkScreen(
    snapshot: HomeworkCache?,
    showingCache: Boolean,
    signedIn: Boolean,
    syncing: Boolean,
    error: String?,
    onLogin: () -> Unit,
    onSync: () -> Unit,
    modifier: Modifier = Modifier,
    onProbe: (() -> Unit)? = null,
    probing: Boolean = false,
    reminderTarget: String? = null,
    onReminderTargetShown: () -> Unit = {},
    reminderControls: @Composable () -> Unit = {},
) {
    val listState = rememberLazyListState()
    LaunchedEffect(reminderTarget, snapshot) {
        if (reminderTarget != null) {
            val index = snapshot?.tasks?.indexOfFirst { it.reminderId == reminderTarget } ?: -1
            listState.scrollToItem(if (index >= 0) index + 1 else 0)
            if (reminderTarget != DEBUG_JOB_ID) onReminderTargetShown()
        }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("未交作业", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                if (signedIn) {
                    TextButton(onClick = onLogin, enabled = !syncing && !probing) { Text("重新登录") }
                    IconButton(onClick = onSync, enabled = !syncing && !probing) {
                        Icon(Icons.Default.Refresh, contentDescription = "同步作业")
                    }
                }
            }
            reminderControls()
            if (reminderTarget == DEBUG_JOB_ID) {
                Text("这是测试作业的提醒，不属于学习通列表。")
                TextButton(onClick = onReminderTargetShown) { Text("关闭测试提示") }
            }
            if (signedIn && onProbe != null) {
                TextButton(onClick = onProbe, enabled = !syncing && !probing) {
                    Text(if (probing) "正在核对…" else "单课入口核对")
                }
            }
            if (syncing) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                Text("正在同步作业…", Modifier.padding(top = 8.dp))
            }
            if (error != null) {
                Text(error, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
            }
            if (showingCache && snapshot != null) {
                Text("上次同步的结果", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!signedIn) {
                Button(onClick = onLogin, modifier = Modifier.padding(top = 16.dp)) { Text("登录学习通") }
            }
            if (snapshot != null) {
                val summary = if (snapshot.tasks.isEmpty()) "没有未交作业" else "${snapshot.tasks.size} 项未交"
                Text("${snapshot.courses} 门课程  ·  $summary", Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            } else if (signedIn && !syncing && error == null) {
                Button(onClick = onSync, enabled = !probing, modifier = Modifier.padding(top = 16.dp)) { Text("同步作业") }
            }
        }
        items(snapshot?.tasks.orEmpty()) { task ->
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(task.title, style = MaterialTheme.typography.titleMedium)
                Text(task.courseName, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val deadline = if (task.deadline > 0) "${HtmlParsers.formatTime(task.deadline)}（北京时间）"
                    else task.deadlineText.ifBlank { "未知" }
                Text("截止：$deadline", style = MaterialTheme.typography.bodyMedium)
                remainingTime(task.deadline, now)?.let { remaining ->
                    Text(remaining, style = MaterialTheme.typography.labelMedium,
                        color = if (task.deadline - now < 3_600_000) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

internal fun remainingTime(deadline: Long, now: Long): String? {
    if (deadline <= 0) return null
    if (deadline <= now) return "已到截止时间"
    val minutes = (deadline - now) / 60_000
    if (minutes == 0L) return "剩余不到 1 分钟"
    val days = minutes / (24 * 60)
    val hours = minutes / 60 % 24
    return when {
        days > 0 -> "剩余 ${days} 天 ${hours} 小时"
        hours > 0 -> "剩余 ${hours} 小时 ${minutes % 60} 分钟"
        else -> "剩余 ${minutes} 分钟"
    }
}
