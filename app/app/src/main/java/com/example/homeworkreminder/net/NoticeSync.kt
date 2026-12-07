package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.NoticeSnapshot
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

    sealed interface Result {
        data class Finished(val failedSources: List<String>, val deliveryFailed: Boolean) : Result
        data object AlreadyRunning : Result
        data object SessionChanged : Result
    }

    fun restore(account: String): List<InboxNotice> {
        val owner = HomeworkCache.ownerKey(account)
        return sources.flatMap { source ->
            val saved = load(owner, source.id) ?: return@flatMap emptyList()
            saved.items.map { InboxNotice(source.id, source.name, it, it.key in saved.readKeys) }
        }
    }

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

    suspend fun refresh(account: String, api: ChaoxingApi, stillCurrent: () -> Boolean): Result {
        if (!refreshLock.tryLock()) return Result.AlreadyRunning
        try {
            val context = currentCoroutineContext()
            val current = { context[Job]?.isActive != false && stillCurrent() }
            val owner = HomeworkCache.ownerKey(account)
            val failedSources = mutableListOf<String>()
            var deliveryFailed = false
            for (source in enabledSources) {
                if (!current()) return Result.SessionChanged
                val items = try {
                    val rows = source.fetch(api)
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
                    val next = NoticeSnapshot(nowMillis(), items, seen + stable.map { it.key }, previous?.readKeys.orEmpty())
                    if (!save(owner, source.id, next, current)) return@withLock null
                    if (previous == null) emptyList()
                    else stable.filter { it.key !in seen }.map { InboxNotice(source.id, source.name, it) }
                }
                if (!current()) return Result.SessionChanged
                if (newNotices == null) {
                    failedSources += source.name
                } else if (newNotices.isNotEmpty()) {
                    try {
                        deliver(owner, newNotices, current)
                    } catch (_: IOException) {
                        deliveryFailed = true
                    }
                }
            }
            return if (current()) Result.Finished(failedSources, deliveryFailed) else Result.SessionChanged
        } finally {
            refreshLock.unlock()
        }
    }
}
