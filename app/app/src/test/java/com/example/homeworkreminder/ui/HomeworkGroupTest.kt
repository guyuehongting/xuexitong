package com.example.homeworkreminder.ui

import com.example.homeworkreminder.data.HomeworkCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeworkGroupTest {
    private val now = 1_700_000_000_000L
    private val day = 86_400_000L

    private fun task(title: String, deadline: Long) =
        HomeworkCache.Entry(title = title, courseName = "课程", deadline = deadline, deadlineText = "")

    @Test
    fun groupsKeepFixedOrderAndDeadlineBoundaries() {
        val groups = groupHomework(
            listOf(
                task("later", now + 7 * day + 1),
                task("weekEdge", now + 7 * day),
                task("todayEdge", now + day),
                task("overdue", now - 1),
                task("unknown", 0),
                task("atDeadline", now),
            ),
            now,
        )
        assertEquals(
            listOf(
                HomeworkBucket.Today,
                HomeworkBucket.Week,
                HomeworkBucket.Later,
                HomeworkBucket.Unknown,
                HomeworkBucket.Overdue,
            ),
            groups.map { it.bucket },
        )
        // 正好到期仍在 Today；只有严格早于当前时间才算截止。
        assertEquals(listOf("overdue"), groups[4].entries.map { it.title })
        assertEquals(listOf("atDeadline", "todayEdge"), groups[0].entries.map { it.title })
        assertEquals(listOf("weekEdge"), groups[1].entries.map { it.title })
        assertEquals(listOf("later"), groups[2].entries.map { it.title })
        assertEquals(listOf("unknown"), groups[3].entries.map { it.title })
    }

    @Test
    fun emptyGroupsAreNotRendered() {
        val groups = groupHomework(listOf(task("onlyLater", now + 30 * day)), now)
        assertEquals(1, groups.size)
        assertEquals(HomeworkBucket.Later, groups.single().bucket)
        assertTrue(groupHomework(emptyList(), now).isEmpty())
    }

    @Test
    fun overdueOnlyAndReminderIndexIncludeGroupHeaders() {
        val overdue = task("overdue", now - 1).copy(reminderId = "expired")
        val today = task("today", now + 1).copy(reminderId = "upcoming")
        val mixed = groupHomework(listOf(overdue, today), now)
        assertEquals(1, reminderItemIndex(mixed, "upcoming"))
        assertEquals(3, reminderItemIndex(mixed, "expired"))
        assertEquals(null, reminderItemIndex(mixed, "missing"))
        val only = groupHomework(listOf(overdue), now)
        assertEquals(HomeworkBucket.Overdue, only.single().bucket)
        assertEquals(1, reminderItemIndex(only, "expired"))
    }

    @Test
    fun submittedUpcomingIsOnlyInCompletedImmediatelyAfterToday() {
        val pending = task("pending", now + 1)
        val submitted = task("submitted", now + 1).copy(status = "SUBMITTED", reminderId = "same")
        val groups = groupHomework(listOf(pending, submitted, submitted.copy(status = "TODO"),
            task("closed-submitted", now - 1).copy(status = "GRADED")), now)
        assertEquals(listOf(HomeworkBucket.Today, HomeworkBucket.Completed), groups.map { it.bucket })
        assertEquals(listOf(pending, submitted), groups.flatMap { it.entries })
    }

    @Test
    fun labelsAndUrgencyStayStable() {
        assertEquals(
            listOf("24 小时内", "已完成", "7 天内", "更晚", "待确认", "已截止"),
            HomeworkBucket.entries.map { it.label },
        )
        assertEquals("待确认", urgencyLabel(0, now))
        assertEquals("已逾期 2 天", urgencyLabel(now - 2 * day, now))
        assertEquals("剩余 4 天", urgencyLabel(now + 4 * day, now))
        assertEquals("剩余 3 小时 12 分钟", urgencyLabel(now + 3 * 3_600_000L + 12 * 60_000L, now))
    }
}
