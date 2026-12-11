package com.example.homeworkreminder.widget

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.HomeworkDot
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.schedule.ScheduleReview
import com.example.homeworkreminder.schedule.WeekCalculator
import com.example.homeworkreminder.ui.HomeworkSection
import com.example.homeworkreminder.ui.homeworkSectionOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

internal data class WidgetRow(val title: String, val detail: String, val urgent: Boolean = false)

internal data class WidgetContent(
    val heading: String,
    val rows: List<WidgetRow>,
    val emptyMessage: String,
    val footer: String? = null,
)

internal fun todayScheduleWeek(review: ScheduleReview?, date: LocalDate): Int? {
    val start = review?.termStart ?: return 1
    return WeekCalculator.weekOf(LocalDate.parse(start), date).takeIf { it in 1..review.totalWeeks }
}

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val URGENT_MS = 2 * HOUR_MS

internal fun pendingHomeworkContent(
    cache: HomeworkCache?,
    now: ZonedDateTime,
    submittedIds: Set<String> = emptySet(),
    latestDeadline: Long? = null,
    maxRows: Int = 5,
): WidgetContent {
    val nowMillis = now.toInstant().toEpochMilli()
    val pending = cache?.tasks.orEmpty().mapNotNull { task ->
        if (task.reminderId in submittedIds) return@mapNotNull null
        val deadline = HomeworkDot.effectiveDeadline(task, cache?.syncedAtMillis)
        if (homeworkSectionOf(task.status, deadline, nowMillis) != HomeworkSection.PENDING ||
            (deadline != 0L && deadline <= nowMillis) ||
            (latestDeadline != null && deadline !in 1L..latestDeadline)
        ) return@mapNotNull null
        task to deadline
    }.sortedBy { (_, deadline) -> deadline.takeIf { it > 0 } ?: Long.MAX_VALUE }
    val rows = pending.take(maxRows).map { (task, deadline) ->
        val remaining = remainingTime(deadline, now, nowMillis)
        WidgetRow(
            task.title,
            if (task.courseName.isBlank()) remaining else "$remaining · ${task.courseName}",
            urgent = deadline > 0 && deadline - nowMillis <= URGENT_MS,
        )
    }
    val hidden = pending.size - rows.size
    return WidgetContent(
        "待办作业", rows, "没有待交作业", footer = if (latestDeadline != null && hidden > 0) "还有 $hidden 条" else null,
    )
}

private fun remainingTime(deadline: Long, now: ZonedDateTime, nowMillis: Long): String {
    if (deadline == 0L) return "截止时间未知"
    val remaining = deadline - nowMillis
    if (remaining < MINUTE_MS) return "不到1分钟"
    if (remaining < HOUR_MS) return "${remaining / MINUTE_MS}分钟后"
    val date = Instant.ofEpochMilli(deadline).atZone(now.zone).toLocalDate()
    return when {
        remaining <= URGENT_MS || date == now.toLocalDate() -> "${remaining / HOUR_MS}小时后"
        date == now.toLocalDate().plusDays(1) -> "明天"
        else -> "${date.monthValue}月${date.dayOfMonth}日"
    }
}

internal fun unreadNoticesContent(inbox: List<InboxNotice>): WidgetContent = WidgetContent(
    "通知／考试",
    inbox.asSequence().filterNot { it.isRead }.take(3).map(InboxNotice::toWidgetRow).toList(),
    "暂无通知",
)

internal fun InboxNotice.toWidgetRow() =
    WidgetRow(notice.title, notice.timeLabel?.takeIf(String::isNotBlank) ?: "时间未知")
