package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.SubmittedMark
import com.example.homeworkreminder.data.TaskStatus
import com.example.homeworkreminder.ui.CLOSED_GRACE_MILLIS
import com.example.homeworkreminder.ui.EXPIRED_UNSUBMITTED
import com.example.homeworkreminder.ui.HALF_YEAR_MILLIS
import com.example.homeworkreminder.ui.homeworkSectionOf
import com.example.homeworkreminder.ui.HomeworkPage
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

internal class HomeworkSync(
    private val load: () -> HomeworkCache?,
    private val marks: ((String) -> List<SubmittedMark>)? = null,
    private val removeMarks: (String, Set<String>) -> Boolean = { _, _ -> true },
    private val save: suspend (HomeworkCache, () -> Boolean) -> Boolean,
) {
    private val refreshLock = Mutex()

    sealed interface Result {
        class Success(
            val cache: HomeworkCache,
            val details: HomeworkDetails,
            /**
             * 本次同步新出现的未交作业；界面层据此发「布置了新作业」通知。
             * 首次同步只取最紧急的几条，避免装好后一次弹满屏。
             */
            val newTasks: List<HomeworkCache.Entry> = emptyList(),
        ) : Result
        data class Partial(val diagnostic: SyncDiagnostic) : Result
        enum class Failure : Result { ALREADY_RUNNING, LOGIN_EXPIRED, SESSION_CHANGED, ACCESS_RESTRICTED, UNRECOGNIZED, NETWORK, STORAGE }
    }

    // With no WebView session (for example after an offline cold start), show the last local list.
    fun restore(account: String?): HomeworkCache? = restoreWithDetails(account).first

    fun restoreWithDetails(account: String?): Pair<HomeworkCache?, HomeworkDetails?> {
        val cache = load()?.takeIf { account == null || it.matches(account) } ?: return null to null
        if (account == null || marks == null) return cache to null
        val submitted = marks.invoke(account)
        val restored = mergeMarks(cache, submitted, System.currentTimeMillis(), restoring = true)
        return restored to HomeworkDetails.from(account, restored, submitted = submitted)
    }

    private fun SubmittedMark.outOfRetention(now: Long): Boolean =
        now - (deadline.takeIf { it > 0 } ?: submittedAt) > HALF_YEAR_MILLIS

    private fun mergeMarks(
        cache: HomeworkCache, submitted: List<SubmittedMark>, now: Long, restoring: Boolean = false,
        previous: HomeworkCache? = null,
    ): HomeworkCache {
        val ids = submitted.mapTo(mutableSetOf()) { it.reminderId }
        val seen = ids.toMutableSet()
        val pending = (cache.tasks + previous?.tasks.orEmpty()).filter {
            val eligible = it.status == "TODO" || it.status == EXPIRED_UNSUBMITTED ||
                (restoring && it.status == "EXPIRED" && it.deadline > 0 && now - it.deadline <= CLOSED_GRACE_MILLIS)
            eligible && (it.reminderId == null || seen.add(it.reminderId))
        }
        val local = submitted.mapNotNull { mark ->
            val expired = mark.deadline > 0 && mark.deadline < now
            if (mark.outOfRetention(now)) return@mapNotNull null
            HomeworkCache.Entry(mark.title, mark.courseName, mark.deadline, mark.deadlineText,
                reminderId = mark.reminderId, courseId = mark.courseId, classId = mark.classId, workId = mark.workId,
                status = if (expired) "EXPIRED" else "SUBMITTED")
        }
        return cache.copy(tasks = (pending + local).filter { homeworkSectionOf(it.status, it.deadline, now) != null })
    }

    suspend fun refresh(
        account: String,
        stillCurrent: () -> Boolean,
        fetch: suspend () -> ChaoxingApi.Snapshot,
    ): Result {
        coroutineContext.ensureActive()
        if (!refreshLock.tryLock()) return Result.Failure.ALREADY_RUNNING
        try {
            return refreshOnce(account, stillCurrent, fetch)
        } finally {
            refreshLock.unlock()
        }
    }

    private suspend fun refreshOnce(
        account: String,
        stillCurrent: () -> Boolean,
        fetch: suspend () -> ChaoxingApi.Snapshot,
    ): Result {
        val context = coroutineContext
        context.ensureActive()
        if (!stillCurrent()) return Result.Failure.SESSION_CHANGED
        val snapshot = try {
            fetch()
        } catch (_: HomeworkSessionChanged) {
            context.ensureActive()
            return Result.Failure.SESSION_CHANGED
        } catch (_: LoginRequired) {
            context.ensureActive()
            return if (stillCurrent()) Result.Failure.LOGIN_EXPIRED else Result.Failure.SESSION_CHANGED
        } catch (error: PartialSync) {
            context.ensureActive()
            return if (stillCurrent()) Result.Partial(error.diagnostic) else Result.Failure.SESSION_CHANGED
        } catch (error: HttpStatusFailure) {
            context.ensureActive()
            return when {
                !stillCurrent() -> Result.Failure.SESSION_CHANGED
                error.code == 403 || error.code == 429 -> Result.Failure.ACCESS_RESTRICTED
                else -> Result.Failure.NETWORK
            }
        } catch (_: UnrecognizedPage) {
            context.ensureActive()
            return if (stillCurrent()) Result.Failure.UNRECOGNIZED else Result.Failure.SESSION_CHANGED
        } catch (_: IOException) {
            context.ensureActive()
            return if (stillCurrent()) Result.Failure.NETWORK else Result.Failure.SESSION_CHANGED
        }
        context.ensureActive()
        if (!stillCurrent()) return Result.Failure.SESSION_CHANGED
        val previous = load()?.takeIf { it.matches(account) }
        val previousById = previous?.tasks.orEmpty().associateBy { it.reminderId }
        val unavailableDetails = snapshot.unavailableDetails.mapTo(mutableSetOf()) { HomeworkCache.reminderKey(account, it) }
        val cache = HomeworkCache.from(account, snapshot)
        val now = cache.syncedAtMillis ?: System.currentTimeMillis()
        val fresh = cache.copy(tasks = cache.tasks.map { entry ->
            val old = previousById[entry.reminderId]
            when {
                entry.status == "EXPIRED" -> entry.copy(status = EXPIRED_UNSUBMITTED,
                    deadline = entry.deadline.takeIf { it > 0 }
                        ?: old?.takeIf { it.status == "TODO" || it.status == EXPIRED_UNSUBMITTED }?.deadline ?: 0)
                entry.reminderId in unavailableDetails && old?.status == "TODO" -> {
                    val remaining = entry.remainingMillis
                    val oldDeadline = old.deadline.takeIf { deadline ->
                        entry.deadline <= 0 && deadline > 0 && (remaining <= 0 ||
                            (deadline > now && abs(deadline - now - remaining) <
                                HtmlParsers.remainingPrecisionMillis(entry.deadlineText)))
                    }
                    entry.copy(
                        deadline = oldDeadline ?: entry.deadline,
                        deadlineText = if (oldDeadline != null) old.deadlineText else entry.deadlineText,
                        courseId = entry.courseId ?: old.courseId,
                        classId = entry.classId ?: old.classId,
                        workId = entry.workId ?: old.workId,
                    )
                }
                else -> entry
            }
        })
        val submitted = marks?.invoke(account).orEmpty()
        val updated = mergeMarks(fresh, submitted, now, previous = previous)
        val newTasks = newlyDiscovered(previous, fresh.tasks, now)
        val saved = save(updated) { context.isActive && stillCurrent() }
        context.ensureActive()
        if (!stillCurrent()) return Result.Failure.SESSION_CHANGED
        if (!saved) return Result.Failure.STORAGE
        // 过期标记已从本次结果过滤，清理失败可随下次同步重试。
        val stale = submitted.filter { it.outOfRetention(now) }.mapTo(mutableSetOf()) { it.reminderId }
        if (stale.isNotEmpty()) removeMarks(account, stale)
        return Result.Success(updated, HomeworkDetails.from(account, updated, snapshot, submitted), newTasks)
    }

    /**
     * 作业一布置就提醒：挑出上一份缓存里没有的未交作业。
     * 首次同步（本地没有任何缓存）时最多报 3 条，否则装好应用第一次同步会一次弹一屏。
     * 已经过了截止时间的不算「新布置」——同步到的旧作业不能被当成刚发的作业弹出来。
     */
    private fun newlyDiscovered(
        previous: HomeworkCache?,
        tasks: List<HomeworkCache.Entry>,
        now: Long,
    ): List<HomeworkCache.Entry> {
        val todo = tasks.filter {
            it.status == TaskStatus.TODO.name && (it.deadline <= 0 || it.deadline > now)
        }
        if (previous == null || previous.tasks.isEmpty()) return todo.take(FIRST_SYNC_LIMIT)
        val known = previous.tasks.mapNotNullTo(mutableSetOf()) { it.reminderId }
        return todo.filter { entry -> entry.reminderId?.let { it !in known } ?: false }
    }
}

internal class HomeworkDetails private constructor(
    private val cache: HomeworkCache,
    private val targets: Map<String, String>,
    private val answers: Map<String, String> = emptyMap(),
) {
    fun answerFor(displayed: HomeworkCache?, id: String): String? =
        if (displayed === cache) answers[id] else null

    fun targetsFor(displayed: HomeworkCache?): Map<String, String> =
        if (displayed === cache) targets else emptyMap()

    // 单课补链只叠加到当前列表对应的内存缓存，其他作业的链接仍然有效。
    fun withRecoveredTarget(displayed: HomeworkCache, id: String, target: String): HomeworkDetails =
        HomeworkDetails(displayed, targetsFor(displayed) + (id to target), if (displayed === cache) answers - id else emptyMap())

    companion object {
        fun from(
            account: String, cache: HomeworkCache, snapshot: ChaoxingApi.Snapshot? = null,
            submitted: List<SubmittedMark> = emptyList(),
        ): HomeworkDetails {
            if (!cache.matches(account)) return HomeworkDetails(cache, emptyMap())
            val ids = cache.tasks.mapNotNull { it.reminderId }.toSet()
            val live = snapshot?.tasks.orEmpty().mapNotNull { task ->
                val id = HomeworkCache.reminderKey(account, task.key)
                val target = HomeworkPage.mobileDetail(task.mobileDetailUrl)
                if (id in ids && target != null) id to target else null
            }
            val targets = live.toMap().toMutableMap()
            val answers = snapshot?.tasks.orEmpty().mapNotNull { task ->
                val id = HomeworkCache.reminderKey(account, task.key)
                HomeworkPage.verifiedPhoneAnswer(targets[id], task.answerUrl)?.let { id to it }
            }.toMap().toMutableMap()
            cache.tasks.filter { it.status == "EXPIRED" || it.status == "TODO" }.forEach { entry ->
                val id = entry.reminderId ?: return@forEach
                HomeworkPage.detailUrl(entry.courseId, entry.classId, entry.workId)?.let { targets.putIfAbsent(id, it) }
            }
            submitted.filter { it.reminderId in ids }.forEach { mark ->
                val target = HomeworkPage.mobileDetail(mark.detailUrl)
                    ?: HomeworkPage.detailUrl(mark.courseId, mark.classId, mark.workId)
                    ?: targets[mark.reminderId] ?: return@forEach
                targets[mark.reminderId] = target
                HomeworkPage.verifiedPhoneAnswer(target, mark.answerUrl)?.let { answers[mark.reminderId] = it }
            }
            return HomeworkDetails(cache, targets, answers)
        }
    }
}

/** 首次同步最多提醒几条新作业：装好应用第一次同步不该一次弹一屏。 */
private const val FIRST_SYNC_LIMIT = 3
