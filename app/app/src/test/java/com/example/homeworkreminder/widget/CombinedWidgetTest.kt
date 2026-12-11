package com.example.homeworkreminder.widget

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.Notice
import com.example.homeworkreminder.schedule.ScheduleRecord
import com.example.homeworkreminder.schedule.SchoolPeriods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class CombinedWidgetTest {
    private val now = ZonedDateTime.parse("2026-12-08T09:20:00+08:00")
    private val periods = SchoolPeriods.defaultTimes()
    private val empty = WidgetContent("", emptyList(), "")

    @Test
    fun nextClassTakesTheEarliestFutureStartToday() {
        val records = listOf(lesson("下午课", 5), lesson("已开始", 2), lesson("上午课", 3, end = 4))

        assertEquals(NextClass("上午课", "教学楼 301", "10:35–12:10", "今天"), nextClass(records))
    }

    @Test
    fun nextClassFallsBackToTheEarliestClassTomorrow() {
        val records = listOf(lesson("今天已开始", 2), lesson("明天下午", 5, day = 3), lesson("明天早八", 1, day = 3))

        assertEquals(NextClass("明天早八", "教学楼 301", "08:30–09:15", "明天"), nextClass(records))
    }

    @Test
    fun nextClassIsNullWhenNoClassIsScheduledOrWeekIsUnknown() {
        assertNull(nextClass(emptyList()))
        assertNull(nextClass(listOf(lesson("未校准周次", 3)), week = null))
    }

    @Test
    fun nextClassSkipsMismatchedWeeksAndClassesBeyondSevenDays() {
        val records = listOf(lesson("上周的课", 3, week = 1), lesson("八天后的课", 1, day = 3, week = 3))

        assertNull(nextClass(records))
    }

    @Test
    fun nextClassChecksTheFollowingWeeksRecordsOnTheSeventhDay() {
        val records = listOf(lesson("上周的课", 1, day = 1), lesson("下周二的课", 1, week = 3))

        assertEquals(NextClass("下周二的课", "教学楼 301", "08:30–09:15", "周二"), nextClass(records))
    }

    @Test
    fun homeworkIncludesOnlyKnownFutureDeadlinesThroughTwentyFourHours() {
        val homework = cache(
            task("25小时后", 25), task("23小时后", 23), task("已截止", -1), task("刚截止", 0),
            task("未知", null), task("整24小时后", 24),
        )

        assertEquals(listOf("23小时后", "整24小时后"), upcomingHomeworkContent(homework, now).rows.map { it.title })
    }

    @Test
    fun homeworkSortsAndShowsOnlyThreeRowsAndTheOmittedCount() {
        val homework = cache(task("四小时后", 4), task("两小时后", 2), task("一小时后", 1), task("三小时后", 3))

        val content = upcomingHomeworkContent(homework, now)

        assertEquals(listOf("一小时后", "两小时后", "三小时后"), content.rows.map { it.title })
        assertEquals("还有 1 条", content.footer)
    }

    @Test
    fun noticesAndExamsEachHaveOneRow() {
        val inbox = listOf(
            notice("已读通知", read = true),
            notice("十月考试", source = "exam", time = "开始时间：10月8日 09:00"),
            notice("第一条未读"),
            notice("九月考试", source = "exam", time = "开始时间：9月30日 10:00", read = true),
            notice("第二条未读"),
        )

        assertEquals(listOf("第一条未读"), topNoticeContent(inbox).rows.map { it.title })
        assertEquals(listOf("九月考试"), topExamContent(inbox).rows.map { it.title })
    }

    @Test
    fun examOrderingFallsBackToKeyAndMissingExamsAreEmpty() {
        val inbox = listOf(notice("考试乙", source = "exam", key = "b"), notice("考试甲", source = "exam", key = "a"))

        assertEquals("考试甲", topExamContent(inbox).rows.single().title)
        assertTrue(topExamContent(listOf(notice("课程通知"))).rows.isEmpty())
    }

    @Test
    fun disabledSectionsAreOmittedAndEnabledSectionsKeepTheirOrder() {
        val classContent = NextClass("数据库原理", "教学楼 301", "10:35–12:10", "明天")
        val homework = upcomingHomeworkContent(cache(task("实验报告", 2)), now)
        val inbox = listOf(notice("课程通知"), notice("期末考试", source = "exam"))
        val notice = topNoticeContent(inbox)
        val exam = topExamContent(inbox)

        val sections = combinedWidgetContent(classContent, homework, notice, exam, true, true, true, true)
        assertEquals(SectionKind.entries, sections.map { it.kind })
        assertEquals("10:35–12:10 · 教学楼 301", sections.first().rows.single().detail)
        assertEquals(listOf(SectionKind.CLASS, SectionKind.NOTICE), combinedWidgetContent(
            classContent, homework, notice, exam, true, false, true, false,
        ).map { it.kind })
        assertEquals(listOf(SectionKind.HOMEWORK, SectionKind.EXAM), combinedWidgetContent(
            classContent, homework, notice, exam, false, true, false, true,
        ).map { it.kind })
    }

    @Test
    fun emptyContentProducesNoSections() {
        val sections = combinedWidgetContent(null, empty, empty, empty, true, true, true, true)

        assertTrue(sections.isEmpty())
        assertEquals(listOf("暂无课程和待办"), combinedWidgetDisplay(now.toLocalDate(), sections).emptyNotes)
    }

    @Test
    fun emptyContentDistinguishesMissingLoginFromUnavailableAccount() {
        // 有登录记录但读不到 Cookie 时，引导恢复会话；首次使用则提示登录。
        val date = now.toLocalDate()
        fun notes(hasAccount: Boolean, hasHistory: Boolean, readFailed: Boolean = false) =
            combinedWidgetDisplay(date, emptyList(), widgetAccountEmptyNote(hasAccount, hasHistory, readFailed)).emptyNotes

        assertEquals(listOf("登录学习通后这里会显示课表"), notes(false, false))
        assertEquals(listOf("打开应用同步一次"), notes(false, true))
        assertEquals(listOf("打开应用同步一次"), notes(false, false, readFailed = true))
        assertEquals(listOf("暂无课程和待办"), notes(true, true))
        assertEquals(listOf("暂无课程和待办"), notes(true, false))
    }

    private fun nextClass(records: List<ScheduleRecord>, week: Int? = 2) =
        nextClassContent(records, periods, now.toLocalDateTime(), week)

    private fun lesson(name: String, start: Int, end: Int = start, day: Int = 2, week: Int = 2) =
        ScheduleRecord(name = name, room = "教学楼 301", day = day, from = start, to = end,
            weeks = listOf(week), raw = name)

    private fun task(title: String, hours: Long?) = HomeworkCache.Entry(
        title, "数据库原理", hours?.let { now.plusHours(it).toInstant().toEpochMilli() } ?: 0L, "", status = "TODO",
    )

    private fun cache(vararg tasks: HomeworkCache.Entry) =
        HomeworkCache("owner", 1, tasks.toList(), syncedAtMillis = now.toInstant().toEpochMilli())

    private fun notice(title: String, source: String = "activity", time: String? = null, read: Boolean = false, key: String = title) =
        InboxNotice(source, "通知", Notice(key, title, "数据库原理", time, true), isRead = read)
}
