package com.example.homeworkreminder.reminder

import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.Notice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveredNoticeReminderTest {
    @Test fun deliveryChecksPermissionAndStopsWhenAccountChanges() = runBlocking {
        var owner = "owner-a"
        var allowed = false
        val posted = mutableListOf<Pair<String, String>>()
        val cleared = mutableListOf<String?>()
        val coordinator = ReminderCoordinator(
            clock = Clock { 100L },
            readState = { error("Discovery does not require a deadline plan") },
            saveState = { error("Discovery does not change deadline plans") },
            localOwner = { owner },
            cachedHomework = { null },
            clearLegacy = {},
            cancelScheduled = {},
            cancelNotification = {},
            enqueue = {},
            notificationsAllowed = { allowed },
            notify = { _, _ -> error("Discovery has its own notification type") },
            notifyDiscovered = { account, entry, current ->
                assertTrue(current())
                posted += account to entry.notice.key
                owner = "owner-b"
            },
            clearDiscoveredExcept = { cleared += it },
        )
        val first = InboxNotice("exam", "考试", Notice("1", "期中考试", "数据库原理", null, true))
        val second = first.copy(notice = first.notice.copy(key = "2"))
        coordinator.deliverDiscovered("owner-a", listOf(first, second)) { true }
        assertTrue(posted.isEmpty())
        allowed = true
        coordinator.deliverDiscovered("owner-a", listOf(first, second)) { false }
        assertTrue(posted.isEmpty())
        coordinator.deliverDiscovered("owner-a", listOf(first, second)) { true }
        assertEquals(listOf("owner-a" to "1"), posted)

        coordinator.clearDiscovered(keepCurrent = true)
        coordinator.clearDiscovered(keepCurrent = false)
        assertEquals(listOf("owner-b", null), cleared)
    }
}
