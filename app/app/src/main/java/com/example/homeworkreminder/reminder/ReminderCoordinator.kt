package com.example.homeworkreminder.reminder

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class DueReminder(val slot: ReminderSlot, val job: ReminderJob)

internal class ReminderCoordinator(
    clock: Clock,
    private val readState: suspend () -> ReminderState,
    private val saveState: suspend (ReminderState) -> Unit,
    private val localOwner: () -> String?,
    private val cachedHomework: () -> HomeworkCache?,
    private val clearLegacy: (List<ReminderSlot>) -> Unit,
    private val cancelScheduled: suspend (ReminderSlot) -> Unit,
    private val cancelNotification: (ReminderKey) -> Unit,
    private val enqueue: suspend (ReminderSlot) -> Unit,
    private val notificationsAllowed: () -> Boolean,
    private val notify: (List<DueReminder>) -> Boolean,
    private val notifyDiscovered: (String, List<InboxNotice>, () -> Boolean) -> Unit = { _, _, _ -> },
    private val clearDiscoveredExcept: (String?) -> Unit = {},
    private val noticeAlertsEnabled: () -> Boolean = { true },
    private val clearOrphanedDeadlineBatches: (Set<String>) -> Unit = {},
) {
    private val clock = clock
    private val planner = ReminderPlanner(clock)
    private val mutex = Mutex()

    suspend fun update(transform: (ReminderState) -> ReminderState) = mutex.withLock {
        val old = readState()
        reconcile(old, transform(old))
    }

    suspend fun deliverDiscovered(owner: String, notices: List<InboxNotice>, stillCurrent: () -> Boolean) =
        mutex.withLock {
            val eligible = { noticeAlertsEnabled() && stillCurrent() && localOwner() == owner }
            if (notices.isNotEmpty() && eligible() && notificationsAllowed()) notifyDiscovered(owner, notices, eligible)
        }

    suspend fun clearDiscovered(keepCurrent: Boolean) = mutex.withLock {
        clearDiscoveredExcept(if (keepCurrent) localOwner() else null)
    }

    private fun validCache(state: ReminderState): HomeworkCache? {
        val marker = state.accountMarker ?: return null
        return if (localOwner() == marker) cachedHomework()?.takeIf { it.matchesOwner(marker) } else null
    }

    private fun realJobs(cache: HomeworkCache?): List<ReminderJob> = cache?.tasks.orEmpty().mapNotNull { entry ->
        entry.reminderId?.let { ReminderJob(it, entry.courseName, entry.title, entry.deadline) }
    }

    private fun testJobs(state: ReminderState): List<ReminderJob> =
        if (state.testDeadline > 0) listOf(ReminderJob(DEBUG_JOB_ID, "提醒测试", "测试作业（不是学习通数据）", state.testDeadline))
        else emptyList()

    private suspend fun reconcile(previous: ReminderState, desired: ReminderState, runningWork: String? = null) = withContext(NonCancellable) {
        // Finish old cancellations before saving a plan that may reuse those work names.
        val old = finishCancellation(previous, runningWork)
        val cache = validCache(desired)
        val next = desired.copy(
            accountMarker = desired.accountMarker.takeIf { cache != null },
            testDeadline = desired.testDeadline.takeIf { desired.settings.enabled && it > clock.nowMillis() } ?: 0,
        )
        val jobs = realJobs(cache)
        val plans = listOf(
            planner.reconcile(next.settings, jobs, old.slots.filterNot { it.key.jobId == DEBUG_JOB_ID }, old.legacyAlarmsCleared),
            planner.reconcile(next.settings.copy(offsets = DEBUG_OFFSETS), testJobs(next), old.slots.filter { it.key.jobId == DEBUG_JOB_ID }, old.legacyAlarmsCleared),
        )
        val updated = next.copy(
            slots = plans.flatMap { it.retained },
            legacyAlarmsCleared = true,
            pendingCancellation = (old.pendingCancellation + plans.flatMap { it.cancel }).distinctBy { it.workName },
        )
        if (updated.slots.count { !it.delivered } > 400) throw IOException("Too many reminder tasks")
        if (!old.legacyAlarmsCleared) clearLegacy(old.slots)
        if (old != updated) saveState(updated)
        val settled = finishCancellation(updated, runningWork)
        // 用已写入的档位对账，避免清扫时读到尚未完成的提醒计划。
        clearOrphanedDeadlineBatches(settled.slots.map { it.key.jobId }.toSet())
        val (catchUp, scheduled) = plans.flatMap { it.schedule }.partition { it.catchUp }
        for (slot in scheduled) enqueue(slot)
        if (catchUp.isNotEmpty() && next.accountMarker != null && localOwner() == next.accountMarker && notificationsAllowed()) {
            val jobsById = jobs.associateBy { it.id }
            val due = catchUp.mapNotNull { slot ->
                val job = jobsById[slot.key.jobId] ?: return@mapNotNull null
                if (planner.canDeliver(next.settings, job, slot)) DueReminder(slot, job) else null
            }.sortedBy { it.slot.deadline }
            // 先保存待投递档位，通知权限恢复或中途失败后还能在下次刷新时补发。
            postAndMark(settled, due)
        }
    }

    private suspend fun finishCancellation(state: ReminderState, runningWork: String?): ReminderState {
        if (state.pendingCancellation.isEmpty()) return state
        for (slot in state.pendingCancellation) {
            // This worker has already rejected the request; let it finish without cancelling itself.
            if (slot.workName != runningWork) cancelScheduled(slot)
            cancelNotification(slot.key)
        }
        // Keep an unacknowledged record for the running worker until another call can drain it.
        val remaining = state.pendingCancellation.filter { it.workName == runningWork }
        if (remaining == state.pendingCancellation) return state
        return state.copy(pendingCancellation = remaining).also { saveState(it) }
    }

    suspend fun deliver(key: ReminderKey, deadline: Long): Boolean = mutex.withLock {
        val state = readState()
        val request = ReminderSlot(key, deadline)
        val slot = state.slots.firstOrNull { it.key == key && it.deadline == deadline }
        if (slot == null) {
            // Resume cleanup if the previous process exited after removing this slot.
            withContext(NonCancellable) { finishCancellation(state, request.workName) }
            return@withLock true
        }
        val isDebug = key.jobId == DEBUG_JOB_ID
        val cache = if (isDebug) null else validCache(state)
        if (!isDebug && cache == null) {
            reconcile(state, state.copy(accountMarker = null), slot.workName)
            return@withLock true
        }
        val jobs = if (isDebug) testJobs(state) else realJobs(cache)
        val job = jobs.firstOrNull { it.id == key.jobId } ?: return@withLock true
        if (clock.nowMillis() < slot.triggerAt) return@withLock false
        val settings = if (isDebug) state.settings.copy(offsets = DEBUG_OFFSETS) else state.settings
        if (!planner.canDeliver(settings, job, slot) || !notificationsAllowed()) return@withLock true
        val jobsById = jobs.associateBy { it.id }
        val batch = state.slots.asSequence()
            .filter { it.triggerAt == slot.triggerAt }
            .mapNotNull { candidate ->
                val candidateJob = jobsById[candidate.key.jobId] ?: return@mapNotNull null
                if (planner.canDeliver(settings, candidateJob, candidate)) DueReminder(candidate, candidateJob) else null
            }
            .sortedWith(compareBy({ it.slot.deadline }, { it.job.id }))
            .toList()
        withContext(NonCancellable) { postAndMark(state, batch) }
        true
    }

    private suspend fun postAndMark(state: ReminderState, batch: List<DueReminder>) {
        if (batch.isEmpty() || !notify(batch)) return
        val delivered = batch.map { it.slot }.toSet()
        saveState(state.copy(slots = state.slots.map { if (it in delivered) it.copy(delivered = true) else it }))
    }
}
