package com.example.homeworkreminder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.courseActivitiesUrl
import com.example.homeworkreminder.data.noticeTimeMillis
import com.example.homeworkreminder.data.relativeDayLabel
import com.example.homeworkreminder.data.sortedNoticeGroups

@Composable
internal fun NoticeInboxScreen(
    notices: List<InboxNotice>,
    status: String?,
    syncing: Boolean,
    onBack: () -> Unit,
    onRefresh: (() -> Unit)?,
    onRead: (InboxNotice) -> Unit,
    onMarkAllRead: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    // 分组默认全部收起：课程一多，全展开就是那条几百行的长页面。
    // 用 rememberSaveable 记住展开状态，切到课表再回来不会又缩回去。
    val expanded = rememberSaveable(
        saver = listSaver<SnapshotStateList<String>, String>(
            save = { it.toList() },
            restore = { it.toMutableStateList() },
        ),
    ) { mutableStateListOf<String>() }
    val groups = remember(notices) { sortedNoticeGroups(notices) }
    val now = remember(notices) { System.currentTimeMillis() }
    val unreadTotal = notices.count { !it.isRead }
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回作业")
            }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text("通知", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (unreadTotal > 0) {
                    Spacer(Modifier.width(8.dp))
                    UnreadDot()
                }
            }
            if (unreadTotal > 0 && onMarkAllRead != null) {
                // 一键清红点：课程多的时候逐条点开不现实。
                TextButton(onClick = onMarkAllRead) { Text("全部已读") }
            }
            if (onRefresh != null) {
                IconButton(onClick = onRefresh, enabled = !syncing) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "同步通知")
                }
            }
        }
        if (status != null) {
            Text(status, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        if (notices.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (!syncing) Text("暂无通知", color = colors.onSurfaceVariant)
            }
        } else LazyColumn {
            for ((group, entries) in groups) {
                val isExpanded = group in expanded
                item(key = "header:$group") {
                    GroupHeader(
                        course = entries.first().notice.course,
                        unread = entries.count { !it.isRead },
                        total = entries.size,
                        latest = relativeDayLabel(noticeTimeMillis(entries.first().notice), now),
                        expanded = isExpanded,
                        onClick = {
                            if (isExpanded) expanded.remove(group) else expanded.add(group)
                        },
                    )
                }
                if (isExpanded) {
                    items(entries, key = { "${it.sourceId}:${it.notice.key}" }) { entry ->
                        NoticeRow(entry, onRead)
                    }
                }
            }
        }
    }
}

/** 组头：课程名 + 未读红点 + 最近一条的时间 + 展开箭头。整行可点。 */
@Composable
private fun GroupHeader(
    course: String,
    unread: Int,
    total: Int,
    latest: String?,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = if (expanded) "收起$course" else "展开$course", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 用文字箭头而不是图标：项目没引入 material-icons-extended。
        Text(if (expanded) "▾" else "▸", Modifier.width(20.dp),
            style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
        Text(course, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold, maxLines = 1)
        if (unread > 0) {
            Spacer(Modifier.width(6.dp))
            UnreadDot()
            Text(" $unread", style = MaterialTheme.typography.labelMedium,
                color = colors.error, fontWeight = FontWeight.SemiBold)
        } else if (total > 0) {
            Spacer(Modifier.width(6.dp))
            Text("$total 条", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
        if (latest != null) {
            Spacer(Modifier.width(8.dp))
            Text(latest, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun NoticeRow(entry: InboxNotice, onRead: (InboxNotice) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val notice = entry.notice
    val canOpen = notice.courseActivitiesUrl() != null
    Column(
        Modifier.fillMaxWidth()
            .clickable(enabled = canOpen || !entry.isRead,
                onClickLabel = if (canOpen) "打开课程活动" else "标记为已读") { onRead(entry) }
            // 缩进一级，看得出从属于上面那个组头。
            .padding(start = 32.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(notice.title, Modifier.weight(1f).padding(end = 12.dp),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (!entry.isRead) UnreadDot()
        }
        Text(entry.sourceName, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Text(notice.timeLabel ?: "时间未知", style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant)
    }
    HorizontalDivider(Modifier.padding(start = 32.dp), color = colors.outlineVariant)
}

/** 统一的红点：有新通知就点一下，不靠文字也知道该看哪。 */
@Composable
internal fun UnreadDot(size: Int = 8) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.error)
            .semantics { contentDescription = "有新通知" },
    )
}
