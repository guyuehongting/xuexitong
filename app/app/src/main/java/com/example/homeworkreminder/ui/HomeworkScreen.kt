package com.example.homeworkreminder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
    onOpenWeb: (() -> Unit)? = null,
    onProbe: (() -> Unit)? = null,
    syncProgress: String? = null,
    onCancel: (() -> Unit)? = null,
    saving: Boolean = false,
    diagnostic: String? = null,
    cacheAccountUnconfirmed: Boolean = false,
    loginExpired: Boolean = false,
    probing: Boolean = false,
    reminderTarget: String? = null,
    onReminderTargetShown: () -> Unit = {},
    reminderControls: @Composable () -> Unit = {},
) {
    val listState = rememberLazyListState()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    val groups = remember(snapshot, now) {
        snapshot?.tasks.orEmpty().sortedBy { if (it.deadline > 0) it.deadline else Long.MAX_VALUE }
            .groupBy { task ->
                when {
                    task.deadline <= 0 -> "截止时间待确认"
                    task.deadline <= now -> "已到截止时间"
                    task.deadline - now <= DAY_MILLIS -> "24 小时内截止"
                    else -> "后续截止"
                }
            }
    }
    LaunchedEffect(reminderTarget, snapshot) {
        if (reminderTarget != null) {
            var offset = 1
            var targetIndex = 0
            for (entries in groups.values) {
                val index = entries.indexOfFirst { it.reminderId == reminderTarget }
                if (index >= 0) {
                    targetIndex = offset + index + 1
                    break
                }
                offset += entries.size + 1
            }
            listState.scrollToItem(targetIndex)
            if (reminderTarget != DEBUG_JOB_ID) onReminderTargetShown()
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text("未交作业", style = MaterialTheme.typography.headlineMedium)
            Surface(Modifier.fillMaxWidth().padding(vertical = 10.dp), RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(snapshot?.let { "${it.tasks.size} 项未交" } ?: "作业数量待同步", style = MaterialTheme.typography.titleLarge)
                    Text(snapshot?.let { "${it.courses} 门课程 · ${groups["24 小时内截止"]?.size ?: 0} 项 24 小时内截止" }
                        ?: "同步成功后，可按截止时间查看作业。", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(when {
                cacheAccountUnconfirmed -> "当前账号未确认"
                loginExpired -> "学习通登录已失效"
                signedIn -> "已有学习通会话"
                else -> "尚未登录学习通"
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                syncing -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                    Text(syncProgress ?: "正在读取课程列表", Modifier.padding(top = 8.dp))
                    if (onCancel != null && !saving) TextButton(onClick = onCancel) { Text("取消同步") }
                }
                signedIn -> Button(onClick = onSync, enabled = !probing, modifier = Modifier.padding(top = 8.dp)) {
                    Text(if (error == null) "同步作业" else "重试")
                }
                else -> Button(onClick = onLogin, modifier = Modifier.padding(top = 8.dp)) {
                    Text(if (loginExpired) "重新登录" else "登录学习通")
                }
            }
            if (onOpenWeb != null) TextButton(onClick = onOpenWeb) { Text("打开学习通网页") }
            if (error != null) {
                val heading = if (snapshot == null) "未能取得作业列表" else "同步未完成，仍显示上次完整结果"
                Text(heading, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error)
                Text(error, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
            if (snapshot != null) {
                val label = when {
                    cacheAccountUnconfirmed -> "历史缓存 · 账号未确认"
                    showingCache -> "上次完整同步的结果"
                    else -> "已完整同步 ${snapshot.courses} 门课程 · ${snapshot.tasks.size} 项未交"
                }
                Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                Text(snapshot.syncedAtMillis?.let { "上次完整同步：${HtmlParsers.formatTime(it)}（北京时间）" }
                    ?: "暂无同步时间记录", style = MaterialTheme.typography.bodySmall)
                if (snapshot.tasks.isEmpty()) {
                    Text(if (showingCache || cacheAccountUnconfirmed) "上次完整结果没有未交作业" else "当前范围没有未交作业",
                        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (snapshot == null) Text("暂无完整同步记录", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
            if (diagnostic != null) {
                Text("同步诊断：$diagnostic", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            reminderControls()
            if (reminderTarget == DEBUG_JOB_ID) {
                Text("这是测试作业的提醒，不属于学习通列表。")
                TextButton(onClick = onReminderTargetShown) { Text("关闭测试提示") }
            }
            if (signedIn && onProbe != null) {
                TextButton(onClick = onProbe, enabled = !syncing && !probing) {
                    Text(if (probing) "正在核对…" else "旧路线单课对照")
                }
            }
        }
        groups.forEach { (label, entries) ->
            item { Text("$label · ${entries.size} 项", style = MaterialTheme.typography.titleSmall) }
            items(entries) { task ->
                Surface(Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(task.title, style = MaterialTheme.typography.titleMedium)
                        Text(task.courseName, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val deadline = if (task.deadline > 0) "${HtmlParsers.formatTime(task.deadline)}（北京时间）"
                            else task.deadlineText.ifBlank { "未知" }
                        Text("截止：$deadline", style = MaterialTheme.typography.bodyMedium)
                        remainingTime(task.deadline, now)?.let { remaining ->
                            Text(if (task.deadline > now && task.deadline - now <= DAY_MILLIS) "即将截止 · $remaining" else remaining, style = MaterialTheme.typography.labelMedium,
                                color = if (task.deadline - now <= DAY_MILLIS) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

private const val DAY_MILLIS = 86_400_000L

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
