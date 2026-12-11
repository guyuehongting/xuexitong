package com.example.homeworkreminder.widget

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.schedule.ScheduleRecord
import com.example.homeworkreminder.schedule.WEEKDAYS
import com.example.homeworkreminder.schedule.hhmm
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

internal enum class SectionKind { CLASS, HOMEWORK, NOTICE, EXAM }

internal data class WidgetSection(
    val kind: SectionKind,
    val heading: String,
    val rows: List<WidgetRow>,
    val emptyNote: String? = null,
    val footer: String? = null,
)

internal data class NextClass(val name: String, val room: String, val time: String, val dayLabel: String)

internal const val CLASS_LOOKAHEAD_DAYS = 7L

internal fun nextClassContent(
    records: List<ScheduleRecord>,
    periods: List<Pair<LocalTime, LocalTime>>,
    now: LocalDateTime,
    week: Int?,
): NextClass? {
    if (week == null) return null
    val today = now.toLocalDate()
    val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
    return nextClassContent(periods, now) { date ->
        val dateWeek = week + ChronoUnit.WEEKS.between(monday, date).toInt()
        records.filter { dateWeek in it.weeks }
    }
}

internal fun nextClassContent(
    periods: List<Pair<LocalTime, LocalTime>>,
    now: LocalDateTime,
    recordsOn: (LocalDate) -> List<ScheduleRecord>,
): NextClass? {
    val today = now.toLocalDate()
    for (daysAhead in 0..CLASS_LOOKAHEAD_DAYS) {
        val date = today.plusDays(daysAhead)
        val first = recordsOn(date).mapNotNull { record ->
            if (record.day != date.dayOfWeek.value || !record.canPlace) return@mapNotNull null
            val start = periods.getOrNull(record.from - 1)?.first ?: return@mapNotNull null
            val end = periods.getOrNull(record.to - 1)?.second ?: return@mapNotNull null
            if (daysAhead == 0L && !start.isAfter(now.toLocalTime())) return@mapNotNull null
            val dayLabel = when (daysAhead) {
                0L -> "今天"
                1L -> "明天"
                else -> "周${WEEKDAYS[record.day - 1].last()}"
            }
            start to NextClass(record.name, record.room, "${start.hhmm()}–${end.hhmm()}", dayLabel)
        }.minByOrNull { it.first }
        if (first != null) return first.second
    }
    return null
}

internal fun upcomingHomeworkContent(
    cache: HomeworkCache?,
    now: ZonedDateTime,
    submittedIds: Set<String> = emptySet(),
): WidgetContent = pendingHomeworkContent(
    cache, now, submittedIds, latestDeadline = now.plusHours(24).toInstant().toEpochMilli(), maxRows = 3,
)

internal fun topNoticeContent(inbox: List<InboxNotice>): WidgetContent = topInboxContent(
    "通知", inbox.firstOrNull { !it.isRead && it.sourceId != "exam" },
)

internal fun topExamContent(inbox: List<InboxNotice>): WidgetContent = topInboxContent(
    "考试",
    inbox.asSequence().filter { it.sourceId == "exam" }.minWithOrNull(
        compareBy<InboxNotice, String?>(nullsLast(naturalOrder<String>())) { examTimePrefix(it.notice.timeLabel) }
            .thenBy { it.notice.key },
    ),
)

private fun topInboxContent(heading: String, entry: InboxNotice?): WidgetContent =
    WidgetContent(heading, listOfNotNull(entry?.toWidgetRow()), "暂无$heading")

private val examDateTime = Regex(
    """(?:(\d{4})[-/.年])?(\d{1,2})[-/.月](\d{1,2})日?\s+(\d{1,2})[:：](\d{2})(?:[:：](\d{2}))?""",
)
private val examClock = Regex("""^(\d{1,2})[:：](\d{2})(?:[:：](\d{2}))?""")

// 补齐日期和时间前缀的位数，兼容 9 月、10 月以及不同的分隔符。
private fun examTimePrefix(timeLabel: String?): String? {
    val label = timeLabel?.trim() ?: return null
    val dateTime = examDateTime.find(label)?.groupValues
    if (dateTime != null) {
        return dateTime[1].padStart(4, '0') + dateTime.drop(2).joinToString("") { it.padStart(2, '0') }
    }
    return examClock.find(label)?.groupValues?.drop(1)?.joinToString("") { it.padStart(2, '0') }
}

internal fun combinedWidgetContent(
    nextClass: NextClass?,
    homework: WidgetContent,
    notice: WidgetContent,
    exam: WidgetContent,
    showClasses: Boolean,
    showHomework: Boolean,
    showNotice: Boolean,
    showExam: Boolean,
): List<WidgetSection> = buildList {
    if (showClasses && nextClass != null) {
        val detail = listOf(nextClass.time, nextClass.room).filter(String::isNotBlank).joinToString(" · ")
        add(WidgetSection(SectionKind.CLASS, "下一节课 · ${nextClass.dayLabel}", listOf(WidgetRow(nextClass.name, detail))))
    }
    if (showHomework && homework.rows.isNotEmpty()) add(homework.toSection(SectionKind.HOMEWORK))
    if (showNotice && notice.rows.isNotEmpty()) add(notice.toSection(SectionKind.NOTICE))
    if (showExam && exam.rows.isNotEmpty()) add(exam.toSection(SectionKind.EXAM))
}

private fun WidgetContent.toSection(kind: SectionKind) = WidgetSection(kind, heading, rows, footer = footer)

internal data class CombinedWidgetDisplay(
    val dateLabel: String,
    val sections: List<WidgetSectionDisplay>,
    val emptyNotes: List<String>,
)

internal data class WidgetSectionDisplay(
    val kind: SectionKind,
    val heading: String,
    val rows: List<WidgetRowDisplay>,
    val footers: List<String>,
)

internal data class WidgetRowDisplay(val title: String, val details: List<String>)

internal fun widgetAccountEmptyNote(
    hasAccount: Boolean,
    hasLoginHistory: Boolean,
    accountReadFailed: Boolean = false,
): String? = when {
    hasAccount -> null
    accountReadFailed || hasLoginHistory -> "打开应用同步一次"
    else -> "登录学习通后这里会显示课表"
}

internal fun combinedWidgetDisplay(
    date: LocalDate,
    sections: List<WidgetSection>? = null,
    accountNote: String? = null,
) = CombinedWidgetDisplay(
    dateLabel = "${date.monthValue}月${date.dayOfMonth}日",
    sections = sections.orEmpty().map { section ->
        val rows = section.rows.map { row ->
            if (section.kind == SectionKind.CLASS) WidgetRowDisplay(row.title, listOf(row.detail))
            else WidgetRowDisplay("${row.title} · ${row.detail}", emptyList())
        }
        WidgetSectionDisplay(section.kind, section.heading, rows, listOfNotNull(section.footer))
    },
    emptyNotes = if (sections?.isEmpty() == true) listOf(accountNote ?: "暂无课程和待办") else emptyList(),
)
