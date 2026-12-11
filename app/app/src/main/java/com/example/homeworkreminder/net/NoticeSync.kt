package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.NoticeSnapshot
import com.example.homeworkreminder.data.pruneOldNotices
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

internal class NoticeSync(
    private val sources: List<NoticeSource>,
    private val load: (String, String) -> NoticeSnapshot?,
    private val save: (String, String, NoticeSnapshot, () -> Boolean) -> Boolean,
    private val deliver: suspend (String, List<InboxNotice>, () -> Boolean) -> Unit,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val refreshLock = Mutex()
    private val cacheLock = Mutex()
    private val enabledSources = sources.filter { it.enabled }
    val hasEnabledSources: Boolean get() = enabledSources.isNotEmpty()
    val hasEphemeralSources: Boolean get() = enabledSources.any { isEphemeral(it.id) }

    private fun isEphemeral(sourceId: String): Boolean = sourceId == CourseActivitySource.id

    sealed interface Result {
        data class Finished(val failedSources: List<String>, val deliveryFailed: Boolean) : Result
        data object AlreadyRunning : Result
        data object SessionChanged : Result
    }

    fun restore(account: String, nowMillis: Long = System.currentTimeMillis()): List<InboxNotice> =
        restoreNoticeInbox(account, sources, load, nowMillis)

    suspend fun markRead(account: String, entry: InboxNotice, stillCurrent: () -> Boolean): Boolean {
        val job = currentCoroutineContext()[Job]
        val current = { job?.isActive != false && stillCurrent() }
        return cacheLock.withLock {
            if (!current()) return@withLock false
            val owner = HomeworkCache.ownerKey(account)
            val saved = load(owner, entry.sourceId) ?: return@withLock false
            val key = entry.notice.key
            if (saved.items.none { it.key == key }) return@withLock false
            key in saved.readKeys || save(owner, entry.sourceId, saved.copy(readKeys = saved.readKeys + key), current)
        }
    }

    /**
     * 一键清红点：把所有来源的条目都记成已读。
     * readKeys 在刷新时会被原样带进新快照，所以清掉之后不会因为一次同步又冒出来。
     */
    suspend fun markAllRead(account: String, stillCurrent: () -> Boolean): Boolean {
        val job = currentCoroutineContext()[Job]
        val current = { job?.isActive != false && stillCurrent() }
        return cacheLock.withLock {
            if (!current()) return@withLock false
            val owner = HomeworkCache.ownerKey(account)
            var saved = false
            for (source in enabledSources) {
                if (!current()) return@withLock false
                val snapshot = load(owner, source.id) ?: continue
                val missing = snapshot.items.map { it.key }.filterNot { it in snapshot.readKeys }
                if (missing.isEmpty()) continue
                if (save(owner, source.id, snapshot.copy(readKeys = snapshot.readKeys + missing), current)) saved = true
            }
            saved
        }
    }

    suspend fun refresh(
        account: String,
        api: ChaoxingApi,
        firstRunMaxDelivered: Int = 3,
        stillCurrent: () -> Boolean,
    ): Result {
        if (!refreshLock.tryLock()) return Result.AlreadyRunning
        try {
            val context = currentCoroutineContext()
            val current = { context[Job]?.isActive != false && stillCurrent() }
            val owner = HomeworkCache.ownerKey(account)
            val failedSources = mutableListOf<String>()
            val discovered = mutableListOf<InboxNotice>()
            // 本轮写进 seenKeys 的稳定 key，按来源记录。deliver 失败时要能按批次退回，
            // 否则这批通知会被当成「已发过」，以后永远不再弹。
            val freshSeen = mutableMapOf<String, Set<String>>()
            // 本次只拿到部分课程的来源：保存时不能丢掉旧快照里的其他课程。
            val partialSources = mutableSetOf<String>()
            // 首轮限制的是活动条数，课程分组只能在选完这批活动之后进行。
            var firstRunRemaining = firstRunMaxDelivered.coerceAtLeast(0)
            for (source in enabledSources) {
                if (!current()) return Result.SessionChanged
                val items = try {
                    val fetched = source.fetchWithCompleteness(api)
                    if (!fetched.complete) partialSources += source.id
                    val rows = fetched.items
                    val byId = rows.distinctBy { it.key }
                    if (rows.distinct().size != byId.size) throw UnrecognizedPage()
                    byId
                } catch (_: HomeworkSessionChanged) {
                    return Result.SessionChanged
                } catch (_: IOException) {
                    context.ensureActive()
                    failedSources += source.name
                    continue
                }
                context.ensureActive()
                if (!current()) return Result.SessionChanged
                val newNotices = cacheLock.withLock {
                    if (!current()) return@withLock null
                    val previous = load(owner, source.id)
                    val stable = items.filter { it.hasStableId }
                    // 合并历史键，某条消息暂时消失再回来时保留已读状态和通知去重。
                    val seen = previous?.seenKeys.orEmpty()
                    val unread = stable.filter { it.key !in seen && it.key !in previous?.readKeys.orEmpty() }
                    // 首次只投递少量，其余留到下一轮补发。
                    // 采到时已经结束的活动也要弹：签到只有几分钟窗口，前台轮询根本赶不上，
                    // 按「已结束就不通知」处理等于短时活动永远收不到提醒。结束只影响文案。
                    val deliverable = unread.let {
                        if (previous == null) it.take(firstRunRemaining).also { kept ->
                            firstRunRemaining -= kept.size
                        } else it
                    }
                    // 只有「已投递」和「历史已结束、不再补发」的 key 才计入 seenKeys。
                    // 首投上限跳过的未结束项必须排在外，否则以后不会补发。
                    val delivered = deliverable.map { it.key }.toSet()
                    val skippedExpired = stable.filter { it.expired && it.key !in delivered }.map { it.key }
                    val batchSeen = delivered + skippedExpired
                    // 抓取是逐门课进行的，某几门课失败时拿到的只是部分结果。
                    // 这种结果不能直接覆盖旧快照，否则其余课程的通知会从收件箱里消失；
                    // 只在这种情况下和旧快照做并集，完整抓取仍然以本次结果为准。
                    val previousItems = if (source.id in partialSources) previous?.items.orEmpty() else emptyList()
                    val freshKeys = items.map { it.key }.toSet()
                    val merged = items + previousItems.filter { it.key !in freshKeys }
                    val next = NoticeSnapshot(
                        // 只存最近两个月：更早的活动学习通里也翻不到，留着只会把页面撑长。
                        nowMillis(), pruneOldNotices(merged, nowMillis()), seen + batchSeen, previous?.readKeys.orEmpty(),
                    )
                    if (!save(owner, source.id, next, current)) return@withLock null
                    if (batchSeen.isNotEmpty()) freshSeen[source.id] = batchSeen
                    deliverable.map { InboxNotice(source.id, source.name, it) }
                }
                if (!current()) return Result.SessionChanged
                if (newNotices == null) {
                    failedSources += source.name
                } else {
                    discovered += newNotices
                }
            }
            if (!current()) {
                // 中途切了账号：不把本轮 key 留在旧快照里，否则同一账号重新登录时
                // （owner 相同）这批还没投过的通知会被当成「发过了」而永久丢失。
                rollbackSeen(owner, freshSeen)
                return Result.SessionChanged
            }
            val deliveryFailed = if (discovered.isEmpty()) {
                // 没有要投的东西也把 expired 的 key 记进去的理由已在上面说完了；
                // 这里无需回滚，直接返回。
                false
            } else try {
                // 多课程并行时按课程顺序拼接会把「最近发生」排到后面，
                // 首次只投 3 条时会推到无关的历史文件。窗口内活动按发生时间新的优先。
                deliver(owner, discovered.sortedByDescending { it.notice.endTimeMillis ?: 0L }, current)
                false
            } catch (_: IOException) {
                // 投递没成：把这批刚记的 key 从快照里退回去，下一轮同步还能再发。
                // 不回滚的话这批通知会永久丢失（用户看到收件箱有、通知栏没有）。
                rollbackSeen(owner, freshSeen)
                true
            }
            return if (current()) Result.Finished(failedSources, deliveryFailed) else Result.SessionChanged
        } finally {
            refreshLock.unlock()
        }
    }

    /** 把本轮新记的 key 从快照中撤掉，让投递失败的那批下次同步时还能再发。 */
    private suspend fun rollbackSeen(owner: String, freshSeen: Map<String, Set<String>>) =
        cacheLock.withLock {
            for ((sourceId, keys) in freshSeen) {
                val previous = load(owner, sourceId) ?: continue
                val remaining = previous.seenKeys - keys
                // 没变化就不用再写盘，也避免无谓的 IO。
                if (remaining.size == previous.seenKeys.size) continue
                save(owner, sourceId, previous.copy(seenKeys = remaining)) { true }
            }
        }
}

internal fun restoreNoticeInbox(
    account: String,
    sources: List<NoticeSource>,
    load: (String, String) -> NoticeSnapshot?,
    // 旧快照是裁剪前存下的，读的时候也要过一遍，不然装上新版还要等一次同步才变短。
    nowMillis: Long = System.currentTimeMillis(),
): List<InboxNotice> {
    val owner = HomeworkCache.ownerKey(account)
    return sources.flatMap { source ->
        val saved = load(owner, source.id) ?: return@flatMap emptyList()
        pruneOldNotices(saved.items, nowMillis).map {
            InboxNotice(source.id, source.name, it, it.key in saved.readKeys)
        }
    }
}
