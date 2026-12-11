package com.example.homeworkreminder.reminder

import com.example.homeworkreminder.reminder.ReminderOffsetUnit.DAYS
import com.example.homeworkreminder.reminder.ReminderOffsetUnit.HOURS
import com.example.homeworkreminder.reminder.ReminderOffsetUnit.MINUTES
import org.junit.Assert.*
import org.junit.Test

class ReminderPlannerTest {
    private var now = 10_000_000L
    private val planner = ReminderPlanner(Clock { now })
    private val settings = ReminderSettings(enabled = true)
    private val job = ReminderJob("local", "模拟课程", "模拟作业", now + 1440 * MINUTE_MS)
    private fun plan(job: ReminderJob = this.job, settings: ReminderSettings = this.settings) =
        planner.reconcile(settings, listOf(job))

    @Test fun defaultSlotsAreTwelveAndOneHoursBeforeDeadline() {
        assertFalse(ReminderSettings().enabled)
        assertEquals(listOf(job.deadline - 720 * MINUTE_MS, job.deadline - 60 * MINUTE_MS), plan().schedule.map { it.triggerAt })
    }

    @Test fun catchesUpOneDueSlotAndSkipsExpiredOrUnknownDeadlines() {
        val due = plan(job.copy(deadline = now + 60 * MINUTE_MS)).schedule.single()
        assertEquals(60, due.key.offsetMinutes)
        assertTrue(due.catchUp)
        for (deadline in listOf(now, now - 1, 0)) assertTrue(plan(job.copy(deadline = deadline)).schedule.isEmpty())
    }

    @Test fun sevenDayOffsetCanDeliverOnceForHomeworkDueInSixDays() {
        val sevenDays = settings.copy(offsets = listOf(10080))
        val homework = job.copy(deadline = now + 6 * 1440 * MINUTE_MS)
        val slot = plan(homework, sevenDays).retained.single()
        assertEquals(ReminderKey(job.id, 10080), slot.key)
        assertFalse(slot.delivered)
        assertTrue(planner.canDeliver(sevenDays, homework, slot))
        val delivered = slot.copy(delivered = true)
        val next = planner.reconcile(sevenDays, listOf(homework), listOf(delivered))
        assertEquals(listOf(delivered), next.retained)
        assertTrue(next.schedule.isEmpty())
    }

    @Test fun customOffsetsAreDeduplicatedAndValidated() {
        assertEquals(listOf(30, 90), plan(settings = settings.copy(offsets = listOf(30, 90, 30, 0, -1, MAX_OFFSET_MINUTES + 1)))
            .schedule.map { it.key.offsetMinutes })
    }

    @Test fun customMinutesAndDecimalHoursConvertToWholeMinutes() {
        assertEquals(37, parseOffsetMinutes("37", MINUTES))
        assertEquals(120, parseOffsetMinutes("2", HOURS))
        assertEquals(90, parseOffsetMinutes(" 1.5 ", HOURS))
        assertEquals(15, parseOffsetMinutes("0,25", HOURS))
        assertEquals(90, parseOffsetMinutes("１．５", HOURS))
        assertEquals(MAX_OFFSET_MINUTES, parseOffsetMinutes("720", HOURS))
        assertEquals(MAX_OFFSET_MINUTES, parseOffsetMinutes("43200", MINUTES))
        assertEquals(10080, parseOffsetMinutes("7", DAYS))
        assertEquals(MAX_OFFSET_MINUTES, parseOffsetMinutes("30", DAYS))
        assertNull(parseOffsetMinutes("31", DAYS))
    }

    @Test fun invalidCustomOffsetsAreRejectedWithoutRoundingOrTruncating() {
        for (input in listOf("", "0", "-2", "1.5", "2小时", "1 5", "1e2", "43,200", "43201", "432001", "99999999999")) {
            assertNull(input, parseOffsetMinutes(input, MINUTES))
        }
        for (input in listOf("0.01", "0.001", "720.1", "99999999999")) {
            assertNull(input, parseOffsetMinutes(input, HOURS))
        }
    }

    @Test fun changedDeadlineCancelsAndReschedulesTheSameKeys() {
        val old = plan().schedule
        val changed = job.copy(deadline = job.deadline + 6 * MINUTE_MS)
        val result = planner.reconcile(settings, listOf(changed), old)
        assertEquals(old, result.cancel)
        assertEquals(old.map { it.triggerAt + 6 * MINUTE_MS }, result.schedule.map { it.triggerAt })
        val formerlySoon = job.copy(deadline = now + 120 * MINUTE_MS)
        assertTrue(planner.reconcile(settings, listOf(formerlySoon), old).cancel.any { it.key == ReminderKey(job.id, 720) })
    }

    @Test fun switchingOffCancelsAllAndDoesNotSchedule() {
        val old = plan().retained
        val result = planner.reconcile(ReminderSettings(), listOf(job), old)
        assertEquals(old, result.cancel)
        assertTrue(result.schedule.isEmpty())
    }

    @Test fun jobAndOffsetRemovalCancelAssociatedSlots() {
        val old = plan().schedule
        assertEquals(old, planner.reconcile(settings, emptyList(), old).cancel)
        assertEquals(listOf(old.first()), planner.reconcile(settings.copy(offsets = listOf(60)), listOf(job), old).cancel)
    }

    @Test fun migrationDoesNotQueueOldAlarmSlotsThatAreAlreadyPast() {
        val old = plan().retained
        now = old.first().triggerAt + 1
        val migrated = planner.reconcile(settings, listOf(job), old, keepDelayed = false)
        assertEquals(listOf(old.last()), migrated.schedule)
        assertEquals(listOf(old.first()), migrated.cancel)
    }

    @Test fun savedButUnsubmittedWorkCanBeRecoveredUntilDeadline() {
        val old = plan().retained
        now = old.first().triggerAt + 1
        val result = planner.reconcile(settings, listOf(job), old)
        assertEquals(old, result.retained)
        assertEquals(old, result.schedule)
        assertTrue(result.cancel.isEmpty())
        assertTrue(planner.canDeliver(settings, job, old.first()))
        assertFalse(plan().retained.contains(old.first()))
        now = job.deadline
        assertTrue(planner.reconcile(settings, listOf(job), old).schedule.isEmpty())
    }

    @Test fun deliveryRejectsStaleEarlyExpiredOrAlreadyDeliveredSlots() {
        val slot = plan().schedule.first()
        assertFalse(planner.canDeliver(settings, job, slot))
        now = slot.triggerAt
        assertTrue(planner.canDeliver(settings, job, slot))
        assertFalse(planner.canDeliver(settings, job.copy(deadline = job.deadline + 1), slot))
        assertFalse(planner.canDeliver(ReminderSettings(), job, slot))
        assertFalse(planner.canDeliver(settings, job, slot.copy(delivered = true)))
        now = job.deadline
        assertFalse(planner.canDeliver(settings, job, slot))
    }

    @Test fun workIdentityIsStableOnRefreshAndChangesWithDeadline() {
        val old = plan().retained
        assertEquals(old.map { it.workName }, planner.reconcile(settings, listOf(job), old).schedule.map { it.workName })
        assertEquals(2, old.map { it.workName }.toSet().size)
        val changed = planner.reconcile(settings, listOf(job.copy(deadline = job.deadline + MINUTE_MS)), old)
        assertTrue(old.map { it.workName }.intersect(changed.schedule.map { it.workName }.toSet()).isEmpty())
    }

    @Test fun deliveredSlotIsRetainedWithoutSchedulingAgain() {
        val old = plan().retained
        val delivered = old.first().copy(delivered = true)
        now = delivered.triggerAt + 1
        val result = planner.reconcile(settings, listOf(job), listOf(delivered, old.last()))
        assertEquals(listOf(delivered, old.last()), result.retained)
        assertEquals(listOf(old.last()), result.schedule)
        assertTrue(result.cancel.isEmpty())
    }
}
