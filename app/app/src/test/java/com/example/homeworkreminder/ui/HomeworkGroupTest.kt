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
                HomeworkBucket.Overdue,
                HomeworkBucket.Today,
                HomeworkBucket.Week,
                HomeworkBucket.Later,
                HomeworkBucket.Unknown,
            ),
            groups.map { it.bucket },
        )
        // 正好到期算已过期，组内按截止时间升序
        assertEquals(listOf("overdue", "atDeadline"), groups[0].entries.map { it.title })
        // 正好 24 小时落在“24 小时内”
        assertEquals(listOf("todayEdge"), groups[1].entries.map { it.title })
        // 正好 7 天落在“7 天内”
        assertEquals(listOf("weekEdge"), groups[2].entries.map { it.title })
        assertEquals(listOf("later"), groups[3].entries.map { it.title })
        // deadline == 0 视为待确认
        assertEquals(listOf("unknown"), groups[4].entries.map { it.title })
    }

    @Test
    fun emptyGroupsAreNotRendered() {
        val groups = groupHomework(listOf(task("onlyLater", now + 30 * day)), now)
        assertEquals(1, groups.size)
        assertEquals(HomeworkBucket.Later, groups.single().bucket)
        assertTrue(groupHomework(emptyList(), now).isEmpty())
    }

    @Test
    fun labelsAndUrgencyStayStable() {
        assertEquals(
            listOf("已过期", "24 小时内", "7 天内", "更晚", "待确认"),
            HomeworkBucket.entries.map { it.label },
        )
        assertEquals("待确认", urgencyLabel(0, now))
        assertEquals("已逾期 2 天", urgencyLabel(now - 2 * day, now))
        assertEquals("剩余 4 天", urgencyLabel(now + 4 * day, now))
        assertEquals("剩余 3 小时 12 分钟", urgencyLabel(now + 3 * 3_600_000L + 12 * 60_000L, now))
    }
}
