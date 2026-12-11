package com.example.homeworkreminder.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPresentationTest {
    @Test fun singleNotificationExpandsToShowTheFullText() {
        val text = "这是一条需要展开后阅读的作业截止提醒，正文包含完整的作业名称及剩余时间。"
        assertEquals(NotificationStyle.BigText(text), notificationStyle(listOf(text)))
    }

    @Test fun groupedNotificationShowsAtMostFiveItemsAndCountsTheRest() {
        val lines = (1..7).map { "作业 $it" }
        val full = notificationStyle(lines) as NotificationStyle.Inbox
        assertEquals(lines.take(5), full.lines)
        assertEquals("还有 2 条", full.summary)
        assertNull((notificationStyle(lines.take(5)) as NotificationStyle.Inbox).summary)
        assertEquals(lines.take(2), (notificationStyle(lines.take(2)) as NotificationStyle.Inbox).lines)
    }

    @Test fun urgentChannelUsesRemainingTimeIncludingTheTwoHourBoundary() {
        assertEquals(ReminderChannel.GENERAL, reminderChannel(120 * MINUTE_MS + 1))
        assertEquals(ReminderChannel.URGENT, reminderChannel(120 * MINUTE_MS))
        assertEquals(ReminderChannel.URGENT, reminderChannel(1))
        assertEquals(ReminderChannel.GENERAL, reminderChannel(0))
    }

    @Test fun liveFieldsRequireOptInSystemCapabilityAndAnUpcomingDeadline() {
        val now = 1000L
        val deadline = now + 8 * MINUTE_MS
        assertNull(liveDeadline(enabled = false, canPromote = true, now, deadline))
        assertNull(liveDeadline(enabled = true, canPromote = false, now, deadline))
        assertNull(liveDeadline(enabled = true, canPromote = true, now, null))
        assertNull(liveDeadline(enabled = true, canPromote = true, now, now))
        assertNull(liveDeadline(enabled = true, canPromote = true, now, now + 121 * MINUTE_MS))
        val live = requireNotNull(liveDeadline(enabled = true, canPromote = true, now, deadline))
        assertEquals(deadline, live.deadline)
        assertTrue(live.shortCriticalText.length <= 7)
    }
}
