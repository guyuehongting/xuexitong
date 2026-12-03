package com.example.homeworkreminder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Home
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.net.HtmlParsers
import com.example.homeworkreminder.net.PLATFORM_ZONE
import com.example.homeworkreminder.reminder.DEBUG_JOB_ID
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/** 作业分组：顺序、文案与判定边界集中在这里，UI 与单测共用。 */
internal enum class HomeworkBucket(val label: String) {
    Today("24 小时内"),
    Completed("已完成"),
    Week("7 天内"),
    Later("更晚"),
    Unknown("待确认"),
    Overdue("已截止"),
}

internal data class HomeworkGroup(val bucket: HomeworkBucket, val entries: List<HomeworkCache.Entry>)

/**
 * 按截止时间分组，过滤掉数量为 0 的组；组内按截止时间升序，无截止时间的排在组尾。
 * deadline == 0 视为待确认；正好 24 小时计入 [HomeworkBucket.Today]；正好 7 天计入 [HomeworkBucket.Week]。
 */
internal fun groupHomework(tasks: List<HomeworkCache.Entry>, now: Long): List<HomeworkGroup> {
    if (tasks.isEmpty()) return emptyList()
    val buckets = tasks.distinctBy { it.reminderId ?: it }.mapNotNull { task ->
        val bucket = homeworkBucketOf(task, now) ?: return@mapNotNull null
        bucket to task
    }.groupBy({ it.first }, { it.second })
    return HomeworkBucket.entries
        .mapNotNull { bucket ->
            buckets[bucket]?.takeIf { it.isNotEmpty() }?.let { entries ->
                HomeworkGroup(bucket, entries.sortedBy { if (it.deadline > 0) it.deadline else Long.MAX_VALUE })
            }
        }
}

private fun homeworkBucketOf(task: HomeworkCache.Entry, now: Long): HomeworkBucket? =
    when (homeworkSectionOf(task.status, task.deadline, now)) {
        HomeworkSection.COMPLETED -> HomeworkBucket.Completed
        HomeworkSection.CLOSED -> HomeworkBucket.Overdue
        HomeworkSection.PENDING -> when {
            task.deadline <= 0L -> HomeworkBucket.Unknown
            task.deadline - now <= DAY_MILLIS -> HomeworkBucket.Today
            task.deadline - now <= WEEK_MILLIS -> HomeworkBucket.Week
            else -> HomeworkBucket.Later
        }
        null -> null
    }

internal fun reminderItemIndex(groups: List<HomeworkGroup>, target: String): Int? {
    var index = 0
    for (group in groups) {
        val position = group.entries.indexOfFirst { it.reminderId == target }
        if (position >= 0) return index + 1 + position
        index += group.entries.size + 1
    }
    return null
}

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
    detailIds: Set<String> = emptySet(),
    onOpenDetail: (String) -> Unit = {},
    detailPendingId: String? = null,
    syncProgress: String? = null,
    onCancel: (() -> Unit)? = null,
    saving: Boolean = false,
    diagnostic: String? = null,
    cacheAccountUnconfirmed: Boolean = false,
    loginExpired: Boolean = false,
    reminderTarget: String? = null,
    onReminderTargetShown: () -> Unit = {},
) {
    val listState = rememberLazyListState()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    val tasks = snapshot?.tasks.orEmpty()
    val partitions = remember(snapshot, now) { partitionHomework(tasks, now) }
    var module by rememberSaveable { mutableStateOf<HomeworkSection?>(null) }
    val groups = remember(snapshot, now) { groupHomework(tasks, now) }
    var highlighted by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(reminderTarget, groups) {
        val target = reminderTarget ?: return@LaunchedEffect
        module = null
        if (target == DEBUG_JOB_ID) {
            if (groups.isNotEmpty()) listState.scrollToItem(0)
            return@LaunchedEffect
        }
        reminderItemIndex(groups, target)?.let { index ->
            listState.scrollToItem(index)
            highlighted = target
        }
        onReminderTargetShown()
    }
    LaunchedEffect(highlighted) {
        if (highlighted != null) {
            delay(500)
            highlighted = null
        }
    }
    val activeModule = module
    BackHandler(enabled = activeModule != null) { module = null }
    if (activeModule != null) {
        HomeworkModule(activeModule, partitions[activeModule].orEmpty(), now, modifier,
            detailIds, detailPendingId, onOpenDetail, onExit = { module = null })
        return
    }
    Column(modifier.fillMaxSize()) {
        HomeworkSummaryBar(snapshot, partitions, now, syncing, onSync, showingCache, activeModule ?: HomeworkSection.PENDING) { module = it.takeUnless { section -> section == HomeworkSection.PENDING } }
        HomeworkNotice(
            snapshot = snapshot,
            syncing = syncing,
            error = error,
            signedIn = signedIn,
            onSync = onSync,
            onLogin = onLogin,
            syncProgress = syncProgress,
            onCancel = onCancel,
            saving = saving,
            diagnostic = diagnostic,
            cacheAccountUnconfirmed = cacheAccountUnconfirmed,
            loginExpired = loginExpired,
        )
        if (activeModule != null) {
            HomeworkModule(activeModule, partitions[activeModule].orEmpty(), now, Modifier.weight(1f),
                detailIds, detailPendingId, onOpenDetail)
        } else if (groups.isEmpty() && reminderTarget != DEBUG_JOB_ID) {
            HomeworkEmpty(snapshot, now, signedIn, syncing, onSync, onLogin, showingCache, Modifier.weight(1f))
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            ) {
                if (reminderTarget == DEBUG_JOB_ID) {
                    item {
                        HomeworkDebugNotice(onReminderTargetShown)
                    }
                }
                groups.forEach { group ->
                    item(key = "header-${group.bucket.name}") {
                        HomeworkGroupHeader(group.bucket, group.entries.size)
                    }
                    items(group.entries) { task ->
                        val detailId = task.reminderId
                        HomeworkCard(
                            onOpenDetail = detailId?.takeIf { it in detailIds || com.example.homeworkreminder.DetailRecovery.canSync(task.status) }?.let { id -> { onOpenDetail(id) } },
                            detailAvailable = detailId != null && detailId in detailIds,
                            detailPending = detailId != null && detailId == detailPendingId,
                            task = task,
                            bucket = group.bucket,
                            now = now,
                            highlighted = task.reminderId != null && task.reminderId == highlighted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeworkModule(
    section: HomeworkSection,
    entries: List<HomeworkCache.Entry>,
    now: Long,
    modifier: Modifier,
    detailIds: Set<String>,
    detailPendingId: String?,
    onOpenDetail: (String) -> Unit,
    onExit: () -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onExit) { Text("← 返回") }
            Text(section.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = onExit) { Icon(Icons.Filled.Home, contentDescription = "返回作业首页") }
        }
        HorizontalDivider()
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(section.emptyMessage, style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)) {
                items(entries.sortedBy { it.deadline.takeIf { deadline -> deadline > 0L } ?: Long.MAX_VALUE }) { task ->
                    val detailId = task.reminderId
                    HomeworkCard(
                        task = task,
                        bucket = requireNotNull(homeworkBucketOf(task, now)),
                        now = now,
                        highlighted = false,
                        onOpenDetail = detailId?.takeIf { it in detailIds || com.example.homeworkreminder.DetailRecovery.canSync(task.status) }?.let { id -> { onOpenDetail(id) } },
                        detailAvailable = detailId != null && detailId in detailIds,
                        detailPending = detailId != null && detailId == detailPendingId,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeworkSummaryBar(
    snapshot: HomeworkCache?,
    partitions: Map<HomeworkSection, List<HomeworkCache.Entry>>,
    now: Long,
    syncing: Boolean,
    onSync: () -> Unit,
    showingCache: Boolean,
    onOpenModule: (HomeworkSection) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("作业", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onSync, enabled = !syncing) {
                    if (syncing) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = "同步作业")
                    }
                }
            }
            Text(
                "${Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).format(summaryDateFormat)} · ${summaryCaption(snapshot, now, showingCache)}",
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HomeworkSection.entries.forEach { section ->
                    androidx.compose.material3.FilterChip(
                        modifier = Modifier.weight(1f), selected = section == selectedSection,
                        onClick = { onOpenModule(section) },
                        label = { Text("${section.label} ${partitions[section].orEmpty().size}") },
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

private val summaryDateFormat = DateTimeFormatter.ofPattern("M 月 d 日 · E", java.util.Locale.SIMPLIFIED_CHINESE)

@Composable
private fun SummaryCell(count: Int, label: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp)) {
        Text(
            "$count ›",
            modifier = Modifier.clearAndSetSemantics { contentDescription = "$label，$count 项，进入$label" },
            style = MaterialTheme.typography.headlineSmall.copy(
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = color,
            maxLines = 1,
        )
        Text(label, modifier = Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SummaryDivider() {
    Box(
        Modifier.padding(horizontal = 10.dp).width(1.dp).height(24.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

private fun summaryCaption(snapshot: HomeworkCache?, now: Long, showingCache: Boolean): String {
    if (snapshot == null) return "尚未完整同步"
    val syncedAt = snapshot.syncedAtMillis ?: return "${snapshot.courses} 门课程 · 同步时间未知"
    val stamp = HtmlParsers.formatTime(syncedAt)
    val day = HtmlParsers.formatTime(now).substring(0, 10)
    val whenText = if (stamp.startsWith(day)) "今天 ${stamp.substring(11)}" else stamp.substring(5)
    return if (showingCache) "${snapshot.courses} 门课程 · 上次同步 $whenText"
    else "${snapshot.courses} 门课程 · $whenText 已同步"
}

@Composable
private fun HomeworkNotice(
    snapshot: HomeworkCache?,
    syncing: Boolean,
    error: String?,
    signedIn: Boolean,
    onSync: () -> Unit,
    onLogin: () -> Unit,
    syncProgress: String?,
    onCancel: (() -> Unit)?,
    saving: Boolean,
    diagnostic: String?,
    cacheAccountUnconfirmed: Boolean,
    loginExpired: Boolean,
) {
    val container: Color
    val content: Color
    val icon: androidx.compose.ui.graphics.vector.ImageVector
    val title: String
    val actionLabel: String?
    val action: (() -> Unit)?
    when {
        syncing -> {
            container = MaterialTheme.colorScheme.surfaceContainer
            content = MaterialTheme.colorScheme.onSurface
            icon = Icons.Outlined.Refresh
            title = syncProgress ?: "正在读取课程列表"
            actionLabel = if (onCancel != null && !saving) "取消" else null
            action = if (onCancel != null && !saving) onCancel else null
        }
        error != null && snapshot == null -> {
            container = MaterialTheme.colorScheme.errorContainer
            content = MaterialTheme.colorScheme.onErrorContainer
            icon = Icons.Outlined.Warning
            title = "未能取得作业列表"
            actionLabel = if (signedIn) "重试" else "重新登录"
            action = if (signedIn) onSync else onLogin
        }
        error != null -> {
            container = MaterialTheme.colorScheme.secondaryContainer
            content = MaterialTheme.colorScheme.onSecondaryContainer
            icon = Icons.Outlined.Info
            title = "同步未完成，仍显示上次完整结果"
            actionLabel = if (signedIn) "重试" else "重新登录"
            action = if (signedIn) onSync else onLogin
        }
        loginExpired -> {
            container = MaterialTheme.colorScheme.errorContainer
            content = MaterialTheme.colorScheme.onErrorContainer
            icon = Icons.Outlined.Lock
            title = "学习通登录已失效"
            actionLabel = "重新登录"
            action = onLogin
        }
        cacheAccountUnconfirmed -> {
            container = MaterialTheme.colorScheme.surfaceContainerHigh
            content = MaterialTheme.colorScheme.onSurface
            icon = Icons.Outlined.Info
            title = "当前账号未确认，显示历史缓存"
            actionLabel = "重新登录"
            action = onLogin
        }
        diagnostic != null -> {
            container = MaterialTheme.colorScheme.surfaceContainer
            content = MaterialTheme.colorScheme.onSurface
            icon = Icons.Outlined.Info
            title = "同步信息"
            actionLabel = null
            action = null
        }
        else -> return
    }
    var detailOpen by rememberSaveable(diagnostic, title) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
        shape = RoundedCornerShape(12.dp),
        color = container,
        contentColor = content,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(icon, contentDescription = null, Modifier.padding(top = 1.dp).size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (actionLabel != null && action != null) {
                    TextButton(onClick = action) { Text(actionLabel, style = MaterialTheme.typography.labelMedium) }
                }
            }
            if (syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (diagnostic != null) {
                TextButton(onClick = { detailOpen = !detailOpen }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (detailOpen) "收起详情" else "详情", style = MaterialTheme.typography.labelSmall)
                }
                if (detailOpen) {
                    Text(
                        diagnostic,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeworkDebugNotice(onDismiss: () -> Unit) {
    Text(
        "这是测试作业的提醒，不属于学习通列表。",
        Modifier.fillMaxWidth().padding(top = 12.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = onDismiss) { Text("关闭测试提示") }
}

@Composable
private fun HomeworkGroupHeader(bucket: HomeworkBucket, count: Int) {
    val color = bucketColor(bucket)
    Row(
        Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(14.dp).background(color, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(7.dp))
        Text(
            bucket.label,
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.4.sp),
            color = color,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        ) {
            Text("$count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HomeworkCard(
    task: HomeworkCache.Entry,
    bucket: HomeworkBucket,
    now: Long,
    highlighted: Boolean,
    detailAvailable: Boolean,
    detailPending: Boolean,
    onOpenDetail: (() -> Unit)?,
) {
    val visualBucket = if (bucket == HomeworkBucket.Overdue || bucket == HomeworkBucket.Completed) HomeworkBucket.Week else bucket
    val accent = bucketColor(visualBucket)
    val container by animateColorAsState(
        targetValue = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        animationSpec = tween(durationMillis = if (highlighted) 0 else 500),
        label = "cardHighlight",
    )
    val border = when (visualBucket) {
        HomeworkBucket.Overdue -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f))
        HomeworkBucket.Today -> BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.28f))
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    val shape = RoundedCornerShape(14.dp)
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(accent, RoundedCornerShape(2.dp)))
            Row(Modifier.weight(1f).padding(start = 13.dp, top = 12.dp, end = 12.dp, bottom = 11.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        task.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (task.courseName.isNotBlank()) {
                        Text(
                            task.courseName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (detailPending) {
                        Text("正在获取详情…", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                    } else if (!detailAvailable) {
                        Text(if (com.example.homeworkreminder.DetailRecovery.canSync(task.status)) "点按同步后打开详情"
                            else "这份作业缺少详情链接", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.size(5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            cardDeadlineText(task, now),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        UrgencyChip(task.deadline, now, visualBucket,
                            submitted = task.status == "SUBMITTED" || task.status == "EXPIRED")
                    }
                }
                if (detailAvailable) {
                    Text("›", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                } else if (detailPending) {
                    CircularProgressIndicator(Modifier.padding(start = 8.dp).size(16.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = shape,
        color = container,
        border = border,
    ) {
        Box(if (onOpenDetail == null) Modifier else Modifier.clickable(
            onClickLabel = "打开作业详情", onClick = onOpenDetail,
        )) { content() }
    }
}

@Composable
private fun UrgencyChip(deadline: Long, now: Long, bucket: HomeworkBucket, submitted: Boolean) {
    val background: Color
    val foreground: Color
    when (bucket) {
        HomeworkBucket.Overdue -> {
            background = MaterialTheme.colorScheme.errorContainer
            foreground = MaterialTheme.colorScheme.onErrorContainer
        }
        HomeworkBucket.Today -> {
            background = MaterialTheme.colorScheme.tertiaryContainer
            foreground = MaterialTheme.colorScheme.onTertiaryContainer
        }
        HomeworkBucket.Unknown -> {
            background = MaterialTheme.colorScheme.surfaceContainer
            foreground = MaterialTheme.colorScheme.onSurfaceVariant
        }
        else -> {
            background = MaterialTheme.colorScheme.surfaceContainerHigh
            foreground = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    Box(
        Modifier.background(background, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            if (submitted) "已提交" else urgencyLabel(deadline, now),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = foreground,
            maxLines = 1,
        )
    }
}

@Composable
private fun HomeworkEmpty(
    snapshot: HomeworkCache?,
    now: Long,
    signedIn: Boolean,
    syncing: Boolean,
    onSync: () -> Unit,
    onLogin: () -> Unit,
    showingCache: Boolean,
    modifier: Modifier = Modifier,
) {
    val firstRun = snapshot == null
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            if (firstRun) Icons.Outlined.Search else Icons.Outlined.CheckCircle,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            if (firstRun) "还没有作业数据" else "当前没有可显示的作业",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (firstRun) {
                if (signedIn) "同步后可在这里查看作业。" else "登录学习通后可查看作业。"
            } else {
                summaryCaption(snapshot, now, showingCache).let { caption ->
                    if (caption.startsWith("尚未")) caption else "上次同步：${caption.substringAfter("· ").removeSuffix(" 已同步").removePrefix("上次同步 ")}"
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        when {
            !signedIn -> Button(onClick = onLogin) { Text("登录学习通") }
            syncing -> Button(onClick = {}, enabled = false) { Text("正在同步…") }
            else -> Button(onClick = onSync) { Text(if (firstRun) "同步作业" else "重新同步") }
        }
    }
}

@Composable
private fun bucketColor(bucket: HomeworkBucket): Color = when (bucket) {
    HomeworkBucket.Overdue -> MaterialTheme.colorScheme.error
    HomeworkBucket.Today -> MaterialTheme.colorScheme.tertiary
    HomeworkBucket.Week, HomeworkBucket.Completed -> MaterialTheme.colorScheme.primary
    HomeworkBucket.Later, HomeworkBucket.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
}

private const val DAY_MILLIS = 86_400_000L
private const val WEEK_MILLIS = 7 * DAY_MILLIS

private val SHORT_DATE = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(PLATFORM_ZONE)
private val FULL_DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(PLATFORM_ZONE)

/** 卡片底部截止时间：同一年用 `MM-dd HH:mm`，跨年补年份；无截止时间时退回解析到的原文。 */
internal fun cardDeadlineText(task: HomeworkCache.Entry, now: Long): String {
    if (task.deadline <= 0) return task.deadlineText.ifBlank { "截止时间待确认" }
    val zone = PLATFORM_ZONE
    val deadlineYear = Instant.ofEpochMilli(task.deadline).atZone(zone).year
    val nowYear = Instant.ofEpochMilli(now).atZone(zone).year
    return (if (deadlineYear == nowYear) SHORT_DATE else FULL_DATE).format(Instant.ofEpochMilli(task.deadline))
}

/** 紧迫标签：颜色之外的第二重编码，保证眯眼也能分辨最急的一条。 */
internal fun urgencyLabel(deadline: Long, now: Long): String {
    if (deadline <= 0) return "待确认"
    if (deadline <= now) {
        val minutes = (now - deadline) / 60_000
        val days = minutes / (24 * 60)
        val hours = minutes / 60 % 24
        return when {
            days > 0 -> "已逾期 $days 天"
            hours > 0 -> "已逾期 $hours 小时"
            else -> "已逾期"
        }
    }
    val minutes = (deadline - now) / 60_000
    if (minutes == 0L) return "剩余不到 1 分钟"
    val days = minutes / (24 * 60)
    val hours = minutes / 60 % 24
    return when {
        days > 0 && hours == 0L -> "剩余 $days 天"
        days > 0 -> "剩余 $days 天 $hours 小时"
        hours > 0 -> "剩余 $hours 小时 ${minutes % 60} 分钟"
        else -> "剩余 $minutes 分钟"
    }
}

/** 旧入口包装：保留既有可读文案，供既有单测与调试使用。 */
internal fun remainingTime(deadline: Long, now: Long): String? {
    if (deadline <= 0) return null
    if (deadline <= now) return "已到截止时间"
    return urgencyLabel(deadline, now)
}
