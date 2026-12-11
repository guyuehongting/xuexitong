package com.example.homeworkreminder.reminder

import com.example.homeworkreminder.data.HomeworkCache
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ReminderCoordinatorTest {
    private val ownerA = HomeworkCache.ownerKey("fixture-a")
    private val ownerB = HomeworkCache.ownerKey("fixture-b")
    private var localOwner: String? = ownerA
    private var now = 10_000_000L
    private val entry = HomeworkCache.Entry("Fixture homework", "Fixture course", now + 24 * 60 * MINUTE_MS, "", "fixture-job")
    private var cache: HomeworkCache? = HomeworkCache(ownerA, 1, listOf(entry))
    private var saved = Json.encodeToString(ReminderState.serializer(), ReminderState(
        settings = ReminderSettings(enabled = true), accountMarker = ownerA, legacyAlarmsCleared = true,
    ))
    private val state get() = Json.decodeFromString(ReminderState.serializer(), saved)
    private val queued = linkedMapOf<String, ReminderSlot>()
    private val shown = mutableListOf<ReminderKey>()
    private var failEnqueue = false
    private var failCancel = false
    private var notificationsAllowed = true
    private val checkedJobIds = mutableListOf<Set<String>>()

    private fun coordinator() = ReminderCoordinator(
        clock = Clock { now },
        readState = { state },
        saveState = { saved = Json.encodeToString(ReminderState.serializer(), it) },
        localOwner = { localOwner },
        cachedHomework = { cache },
        clearLegacy = { error("Fixture does not contain legacy alarms") },
        cancelScheduled = { slot -> if (failCancel) throw IOException("cancel interrupted"); queued.remove(slot.workName) },
        cancelNotification = {},
        enqueue = { slot -> if (failEnqueue) throw IOException("enqueue interrupted"); queued.putIfAbsent(slot.workName, slot) },
        notificationsAllowed = { notificationsAllowed },
        notify = { batch -> shown += batch.map { it.slot.key }; true },
        clearOrphanedDeadlineBatches = { checkedJobIds += it },
    )

    @Test fun reconciliationChecksBatchesAgainstTheSavedPlanEvenWithoutPendingCancellations() = runBlocking {
        val coordinator = coordinator()
        coordinator.update { it }
        assertEquals(listOf(setOf("fixture-job")), checkedJobIds)
        cache = HomeworkCache(ownerA, 1, emptyList())
        coordinator.update { it }
        assertTrue(state.pendingCancellation.isEmpty())
        assertEquals(emptySet<String>(), checkedJobIds.last())
        coordinator.update { it }
        assertEquals(listOf(setOf("fixture-job"), emptySet(), emptySet()), checkedJobIds)
    }

    @Test fun refreshDropsOldBindingWhenLocalIdentityDisappears() = runBlocking {
        coordinator().update { it }
        assertEquals(2, queued.size)
        localOwner = null
        coordinator().update { it.copy(accountMarker = ownerA) }
        assertNull(state.accountMarker)
        assertTrue(state.slots.isEmpty())
        assertTrue(queued.isEmpty())
    }

    @Test fun workerWithoutMatchingLocalIdentityCleansOtherWorkWithoutPosting() = runBlocking {
        coordinator().update { it }
        val running = queued.values.first()
        now = running.triggerAt
        localOwner = ownerB
        assertTrue(coordinator().deliver(running.key, running.deadline))
        assertNull(state.accountMarker)
        assertTrue(state.slots.isEmpty())
        assertEquals(listOf(running), queued.values.toList()) // The running request returns success itself.
        assertTrue(shown.isEmpty())
    }

    @Test fun cacheOwnerMustAlsoMatchAndDebugWorkStaysIndependent() = runBlocking {
        coordinator().update { it }
        val running = queued.values.first()
        now = running.triggerAt
        cache = HomeworkCache(ownerB, 1, listOf(entry))
        assertTrue(coordinator().deliver(running.key, running.deadline))
        assertNull(state.accountMarker)
        assertTrue(shown.isEmpty())
        localOwner = null
        coordinator().update { it.copy(testDeadline = now + DEBUG_TEST_DURATION_MS) }
        val test = queued.values.first { it.key.jobId == DEBUG_JOB_ID }
        now = test.triggerAt
        notificationsAllowed = false
        assertTrue(coordinator().deliver(test.key, test.deadline))
        assertTrue(shown.isEmpty())
        notificationsAllowed = true
        assertTrue(coordinator().deliver(test.key, test.deadline))
        assertEquals(listOf(test.key), shown)
        coordinator().update { it.copy(settings = ReminderSettings(), testDeadline = 0) }
        assertTrue(coordinator().deliver(test.key, test.deadline))
        assertEquals(listOf(test.key), shown)
    }

    @Test fun freshInstanceResubmitsSavedWorkWithoutRevivingDeliveredOrExpiredSlots() = runBlocking {
        failEnqueue = true
        assertTrue(runCatching { coordinator().update { it } }.exceptionOrNull() is IOException)
        assertEquals(2, state.slots.size)
        assertTrue(queued.isEmpty())
        val early = state.slots.first()
        now = early.triggerAt + MINUTE_MS
        failEnqueue = false
        coordinator().update { it }
        coordinator().update { it }
        assertEquals(2, queued.size)
        assertTrue(coordinator().deliver(early.key, early.deadline))
        assertTrue(coordinator().deliver(early.key, early.deadline))
        queued.remove(early.workName) // The scheduler completes the running request.
        coordinator().update { it }
        assertFalse(queued.containsKey(early.workName))
        assertEquals(listOf(early.key), shown)
        now = entry.deadline
        coordinator().update { it }
        assertTrue(queued.isEmpty())
        assertTrue(state.slots.isEmpty())
    }

    @Test fun freshInstanceFinishesInterruptedCancellationWithoutRevivingTheSlot() = runBlocking {
        coordinator().update { it }
        val removed = queued.values.first()
        now = removed.triggerAt
        failCancel = true
        assertTrue(runCatching {
            coordinator().update { it.copy(settings = it.settings.copy(offsets = listOf(60))) }
        }.exceptionOrNull() is IOException)
        assertFalse(state.slots.any { it.key == removed.key })
        assertTrue(queued.containsKey(removed.workName))
        assertTrue(coordinator().deliver(removed.key, removed.deadline))
        assertTrue(shown.isEmpty())
        failCancel = false
        coordinator().update { it }
        coordinator().update { it }
        assertEquals(listOf(60), queued.values.map { it.key.offsetMinutes })
    }

    @Test fun simultaneousDeadlinesAreDeliveredOnceAsOneBatch() = runBlocking {
        val other = entry.copy(title = "Second fixture homework", reminderId = "other-job")
        val later = entry.copy(deadline = entry.deadline + MINUTE_MS, reminderId = "later-job")
        cache = HomeworkCache(ownerA, 1, listOf(entry, other, later))
        coordinator().update { it }
        val early = queued.values.first()
        now = early.triggerAt
        assertTrue(coordinator().deliver(early.key, early.deadline))
        val simultaneous = queued.values.filter { it.triggerAt == now }
        assertEquals(simultaneous.map { it.key }, shown)
        simultaneous.forEach { coordinator().deliver(it.key, it.deadline) }
        assertEquals(2, shown.size)
        assertEquals(simultaneous.map { it.key }.toSet(), state.slots.filter { it.delivered }.map { it.key }.toSet())
    }

    @Test fun savedCustomOffsetsReconcileWithOtherTiersWhenSettingsOrDeadlineChange() = runBlocking {
        val minutes = requireNotNull(parseOffsetMinutes("37", ReminderOffsetUnit.MINUTES))
        val hours = requireNotNull(parseOffsetMinutes("1.5", ReminderOffsetUnit.HOURS))
        coordinator().update { it }
        val defaults = queued.values.associateBy { it.key.offsetMinutes }

        coordinator().update { it.copy(settings = it.settings.copy(offsets = listOf(60, minutes, hours))) }
        assertEquals(listOf(60, 37, 90), state.settings.offsets)
        assertEquals(
            mapOf(
                60 to entry.deadline - 60 * MINUTE_MS,
                37 to entry.deadline - 37 * MINUTE_MS,
                90 to entry.deadline - 90 * MINUTE_MS,
            ),
            queued.values.associate { it.key.offsetMinutes to it.triggerAt },
        )
        assertTrue(queued.containsKey(defaults.getValue(60).workName))
        assertFalse(queued.containsKey(defaults.getValue(720).workName))

        val previous = queued.values.toList()
        val synced = entry.copy(deadline = now + 75 * MINUTE_MS)
        cache = HomeworkCache(ownerA, 2, listOf(synced))
        coordinator().update { it.copy(accountMarker = localOwner) }
        assertEquals(listOf(60, 37, 90), state.settings.offsets)
        assertTrue(previous.none { queued.containsKey(it.workName) })
        assertEquals(
            mapOf(60 to now + 15 * MINUTE_MS, 37 to now + 38 * MINUTE_MS),
            queued.values.associate { it.key.offsetMinutes to it.triggerAt },
        )
    }

    @Test fun newlyDiscoveredHomeworkInsideSevenDayWindowIsPostedOnce() = runBlocking {
        cache = HomeworkCache(ownerA, 2, listOf(entry.copy(deadline = now + 6 * 1440 * MINUTE_MS)))
        val coordinator = coordinator()
        val key = ReminderKey(requireNotNull(entry.reminderId), 10080)
        notificationsAllowed = false
        coordinator.update { it.copy(settings = it.settings.copy(offsets = listOf(10080))) }
        assertEquals(key, state.slots.single().key)
        assertFalse(state.slots.single().delivered)
        assertTrue(shown.isEmpty())
        notificationsAllowed = true
        coordinator.update { it }
        coordinator.update { it }
        assertEquals(listOf(key), shown)
        assertTrue(state.slots.single().delivered)
        assertTrue(queued.isEmpty())
    }
}
