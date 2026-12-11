package com.example.homeworkreminder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class NoticeInboxOrderTest {
    private val zone: ZoneId = ZoneId.systemDefault()

    private fun daysAgo(days: Long): Long =
        LocalDate.now(zone).minusDays(days).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun entry(key: String, courseId: String, at: Long, read: Boolean = false) =
        InboxNotice("activity", "课程通知",
            Notice(key, key, "课程$courseId", null, true, startTimeMillis = at, courseId = courseId),
            isRead = read)

    private fun noticeAt(at: Long?): Notice =
        Notice("k", "标题", "课程", null, true, startTimeMillis = at)

    @Test
    fun groupsSortInsideAndBetweenByTime() {
        val now = daysAgo(0)
        // A 组两条（旧、新），B 组一条在中间；组顺序应让最新一条的 A 排前面。
        val groups = sortedNoticeGroups(listOf(
            entry("a-old", "A", now - 5_000),
            entry("b", "B", now - 3_000),
            entry("a-new", "A", now - 1_000),
        ))
        assertEquals(listOf("course:A", "course:B"), groups.map { it.first })
        // 组内也是新的在前，不是插入顺序。
        assertEquals(listOf("a-new", "a-old"), groups.first().second.map { it.notice.key })
    }

    @Test
    fun examsSitAtTheTopOfTheirCourseGroup() {
        val now = daysAgo(0)
        // 考试没有时间字段，混在时间序列里会被排到最后，而它恰恰最不能错过。
        val groups = sortedNoticeGroups(listOf(
            entry("a-new", "A", now - 1_000),
            InboxNotice("exam", "考试",
                Notice("exam:1", "期中考试", "课程A", "未开始", true, isExam = true, courseId = "A")),
            entry("a-old", "A", now - 9_000),
        ))
        assertEquals(listOf("exam:1", "a-new", "a-old"), groups.first().second.map { it.notice.key })
        // 组间顺序仍然按各组最新时间，不被考试拉乱。
        val two = sortedNoticeGroups(listOf(
            InboxNotice("exam", "考试",
                Notice("exam:2", "期末考试", "课程B", "未开始", true, isExam = true, courseId = "B")),
            entry("a-new", "A", now - 1_000),
        ))
        assertEquals(listOf("course:A", "course:B"), two.map { it.first })
    }

    @Test
    fun notificationLineMarksEndedActivities() {
        // 签到只有几分钟窗口，通知到的时候往往已经结束，行尾得说清楚。
        val ended = Notice("k", "二维码签到", "马原", "12-11 11:31", true, expired = true)
        assertEquals("二维码签到 · 12-11 11:31（已结束）", noticeNotificationLine(ended))
        val running = Notice("k2", "马原看世界", "马原", "12-11 11:31", true)
        assertEquals("马原看世界 · 12-11 11:31", noticeNotificationLine(running))
        val noTime = Notice("k3", "新作业", "马原", null, true, expired = true)
        assertEquals("新作业（已结束）", noticeNotificationLine(noTime))
    }

    @Test
    fun keepsNoticesWithinTwoMonths() {
        val now = daysAgo(0)
        val kept = pruneOldNotices(listOf(noticeAt(now - 59L * 24 * 60 * 60 * 1000)), now)
        assertEquals(1, kept.size)
        val dropped = pruneOldNotices(listOf(noticeAt(now - 61L * 24 * 60 * 60 * 1000)), now)
        assertEquals(0, dropped.size)
    }

    @Test
    fun keepsNoticesWithUnknownTime() {
        // 没有时间戳就没有证据说明它旧，宁可多留一条也不要凭空丢通知。
        val now = daysAgo(0)
        assertEquals(1, pruneOldNotices(listOf(noticeAt(null)), now).size)
    }

    @Test
    fun retentionBoundaryIsInclusive() {
        val now = daysAgo(0)
        val exactly = now - NOTICE_RETENTION_MILLIS
        assertEquals(1, pruneOldNotices(listOf(noticeAt(exactly)), now).size)
        assertEquals(0, pruneOldNotices(listOf(noticeAt(exactly - 1)), now).size)
    }

    @Test
    fun relativeDayLabelUsesFriendlyUnits() {
        val now = daysAgo(0)
        assertEquals("今天", relativeDayLabel(daysAgo(0), now))
        assertEquals("昨天", relativeDayLabel(daysAgo(1), now))
        assertEquals("3 天前", relativeDayLabel(daysAgo(3), now))
        assertNull(relativeDayLabel(0L, now))
    }

    @Test
    fun relativeDayLabelFallsBackToDateWhenOlderThanAWeek() {
        val now = daysAgo(0)
        val old = LocalDate.now(zone).minusDays(40).atStartOfDay(zone).toInstant().toEpochMilli()
        val label = relativeDayLabel(old, now)!!
        // 同一年的显示「M月D日」，不重复年份。
        assertEquals("${LocalDate.now(zone).minusDays(40).monthValue}月${LocalDate.now(zone).minusDays(40).dayOfMonth}日", label)
    }

    @Test
    fun relativeDayLabelKeepsYearAcrossNewYear() {
        val now = daysAgo(0)
        val lastYear = LocalDate.of(2025, 12, 31).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals("2025年12月31日", relativeDayLabel(lastYear, now))
    }
}
