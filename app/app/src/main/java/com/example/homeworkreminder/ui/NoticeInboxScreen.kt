package com.example.homeworkreminder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.courseActivitiesUrl
import com.example.homeworkreminder.data.groupNoticesByCourse

@Composable
internal fun NoticeInboxScreen(
    notices: List<InboxNotice>,
    status: String?,
    syncing: Boolean,
    onBack: () -> Unit,
    onRefresh: (() -> Unit)?,
    onRead: (InboxNotice) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回作业")
            }
            Text("通知", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (onRefresh != null) {
                IconButton(onClick = onRefresh, enabled = !syncing) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "同步通知")
                }
            }
        }
        val colors = MaterialTheme.colorScheme
        if (status != null) {
            Text(status, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        if (notices.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (!syncing) Text("暂无通知", color = colors.onSurfaceVariant)
            }
        } else LazyColumn {
            // 按课程显示未读数，旧通知仍可在各自来源的课程分组中阅读。
            for ((group, entries) in groupNoticesByCourse(notices)) {
                item(key = "header:$group") {
                    Text("${entries.first().notice.course} · 未读 ${entries.count { !it.isRead }}",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                items(entries, key = { "${it.sourceId}:${it.notice.key}" }) { entry ->
                    val notice = entry.notice
                    val canOpen = notice.courseActivitiesUrl() != null
                    Column(
                        Modifier.fillMaxWidth().clickable(enabled = canOpen || !entry.isRead,
                            onClickLabel = if (canOpen) "打开课程活动" else "标记为已读") { onRead(entry) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(notice.title, Modifier.weight(1f).padding(end = 12.dp),
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(if (entry.isRead) "已读" else "未读", style = MaterialTheme.typography.bodySmall,
                                color = if (entry.isRead) colors.onSurfaceVariant else colors.primary)
                        }
                        Text(entry.sourceName, style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                        Text(notice.timeLabel ?: "时间未知", style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                }
            }
        }
    }
}
