package com.example.homeworkreminder.widget

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.Notice
import com.example.homeworkreminder.schedule.ScheduleReview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class WidgetContentTest {
    private val now = ZonedDateTime.parse("2026-12-08T09:20:00+08:00")

    @Test
    fun classesUseActualTermDates() {
        val review = ScheduleReview("本学期", "2026-11-30", 2, emptyList(), emptyList())

        assertEquals(2, todayScheduleWeek(review, now.toLocalDate()))
        assertNull(todayScheduleWeek(review, LocalDate.parse("2026-11-29")))
        assertNull(todayScheduleWeek(review, LocalDate.parse("2026-12-14")))
    }

    @Test
    fun homeworkSortsPendingDeadlinesAndMarksTheTwoHourBoundary() {
        val content = pendingHomeworkContent(
            cache(listOf(
                task("明天", 24 * 60L), task("三小时", 180), task("未知", null),
                task("刚过紧急线", 121), task("两小时", 120),
                task("推算截止", null).copy(remainingMillis = 30 * 60_000L),
                task("已提交", 50).copy(status = "SUBMITTED"), task("已截止", -1), task("刚截止", 0),
                task("本地已提交", 40).copy(reminderId = "submitted"),
            )),
            now, setOf("submitted"),
        )

        assertEquals(listOf("推算截止", "两小时", "刚过紧急线", "三小时", "明天"), content.rows.map { it.title })
        assertEquals(listOf(true, true, false, false, false), content.rows.map { it.urgent })
        assertEquals("30分钟后 · 数据库原理", content.rows.first().detail)
        assertEquals("3小时后 · 数据库原理", content.rows[3].detail)
        assertEquals("明天 · 数据库原理", content.rows.last().detail)
    }

    @Test
    fun homeworkWithUnknownDeadlineSortsLastAndIsNeverUrgent() {
        val content = pendingHomeworkContent(cache(listOf(task("未知", null), task("稍后", 30))), now)

        assertEquals(listOf("稍后", "未知"), content.rows.map { it.title })
        assertEquals("截止时间未知 · 数据库原理", content.rows.last().detail)
        assertFalse(content.rows.last().urgent)
    }

    @Test
    fun noticesSkipReadEntriesBeforeTakingThree() {
        val content = unreadNoticesContent(listOf(
            notice("已读", read = true), notice("考试", time = "09:00"), notice("通知"),
            notice("其他通知"), notice("超出上限"),
        ))

        assertEquals(listOf("考试", "通知", "其他通知"), content.rows.map { it.title })
        assertEquals("09:00", content.rows.first().detail)
        assertEquals("时间未知", content.rows[1].detail)
    }

    @Test
    fun emptyStatesUseTheirWidgetMessages() {
        val homework = pendingHomeworkContent(null, now)
        val notices = unreadNoticesContent(listOf(notice("已读", read = true)))

        assertTrue(listOf(homework, notices).all { it.rows.isEmpty() })
        assertEquals("没有待交作业", homework.emptyMessage)
        assertEquals("暂无通知", notices.emptyMessage)
    }

    private fun task(title: String, minutes: Long?) = HomeworkCache.Entry(
        title, "数据库原理", minutes?.let { now.plusMinutes(it).toInstant().toEpochMilli() } ?: 0L, "",
        status = "TODO",
    )

    private fun cache(tasks: List<HomeworkCache.Entry>) =
        HomeworkCache("owner", 1, tasks, syncedAtMillis = now.toInstant().toEpochMilli())

    private fun notice(title: String, time: String? = null, read: Boolean = false) =
        InboxNotice("exam", "考试", Notice(title, title, "", time, true), isRead = read)
}
