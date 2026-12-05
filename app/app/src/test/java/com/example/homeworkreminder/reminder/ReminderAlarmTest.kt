package com.example.homeworkreminder.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderAlarmTest {
    private val jobId = "a".repeat(64)
    private val deadline = 1_700_000_000_000L
    private val slot = ReminderSlot(ReminderKey(jobId, 60), deadline)

    @Test fun realJobIdMustBeSixtyFourLowercaseHex() {
        assertTrue(isReminderJobId(jobId))
        assertTrue(isReminderJobId(DEBUG_JOB_ID))
        assertFalse(isReminderJobId(""))
        assertFalse(isReminderJobId(jobId.dropLast(1)))
        assertFalse(isReminderJobId(jobId.uppercase()))
        assertFalse(isReminderJobId("z".repeat(64)))
    }

    @Test fun alarmIdentitySeparatesOffsetAndDeadline() {
        val otherOffset = ReminderSlot(ReminderKey(jobId, 30), deadline)
        val extended = ReminderSlot(ReminderKey(jobId, 60), deadline + 60 * MINUTE_MS)
        assertNotEquals(alarmIdentity(slot), alarmIdentity(otherOffset))
        // 作业延期后同一档位必须换身份，否则取消旧闹钟会连新的那条一起取消。
        assertNotEquals(alarmIdentity(slot), alarmIdentity(extended))
        assertEquals(alarmIdentity(slot), alarmIdentity(slot.copy(delivered = true)))
    }

    @Test fun oneNotificationPerJobNotPerOffset() {
        assertEquals(reminderNotificationId(slot.key), reminderNotificationId(ReminderKey(jobId, 720)))
        assertNotEquals(reminderNotificationId(slot.key), reminderNotificationId(ReminderKey("b".repeat(64), 60)))
    }

    @Test fun customOffsetComputesItsOwnTrigger() {
        val custom = ReminderSlot(ReminderKey(jobId, 37), deadline)
        assertEquals(deadline - 37 * MINUTE_MS, custom.triggerAt)
    }
}
