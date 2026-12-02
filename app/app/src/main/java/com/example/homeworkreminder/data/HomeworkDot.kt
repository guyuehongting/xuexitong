package com.example.homeworkreminder.data

import com.example.homeworkreminder.ui.HomeworkPage

internal const val HOMEWORK_DOT_WINDOW_MS = 12 * 60 * 60 * 1000L

internal object HomeworkDot {
    data class Hit(val clickedKey: String, val url: String?, val deadline: Long)

    data class Batch(val hits: List<Hit>) {
        val count: Int get() = hits.size
        val detailUrl: String? get() = hits.singleOrNull()?.url
        val opensList: Boolean get() = hits.isNotEmpty() && detailUrl == null
    }

    fun clickedKey(account: String, reminderId: String, deadline: Long): String =
        HomeworkCache.ownerKey("homework_dot\u0000$account\u0000$reminderId\u0000$deadline")

    fun storageKey(account: String) = "homework_dot_clicked_${HomeworkCache.ownerKey(account)}"

    fun storedKeys(records: Set<String>): Set<String> = records.mapTo(mutableSetOf()) { it.substringBefore(':') }

    // Keep the existing preference type; new entries encode the hash-to-deadline mapping.
    fun updateRecords(
        previous: Set<String>, clicked: Map<String, Long>, now: Long,
        legacyDeadlines: Map<String, Long> = emptyMap(),
    ): Set<String> {
        val deadlines = previous.mapNotNull { record ->
            val key = record.substringBefore(':')
            val deadline = if (':' in record) record.substringAfter(':').toLongOrNull() else legacyDeadlines[key]
            deadline?.let { key to it }
        }.toMap() + clicked
        return deadlines.filterValues { it >= now }.mapTo(mutableSetOf()) { (key, deadline) -> "$key:$deadline" }
    }

    fun cachedTarget(task: HomeworkCache.Entry): String? =
        HomeworkPage.detailUrl(task.courseId, task.classId, task.workId)

    /** 列表只提供剩余时间时，以同步时刻推算截止时间；0 表示未知。 */
    fun effectiveDeadline(task: HomeworkCache.Entry, syncedAtMillis: Long?): Long {
        if (task.deadline > 0) return task.deadline
        val anchor = syncedAtMillis ?: return 0
        val remaining = task.remainingMillis
        if (remaining <= 0 || anchor <= 0 || anchor > Long.MAX_VALUE - remaining) return 0
        return anchor + remaining
    }

    fun select(
        account: String,
        cache: HomeworkCache,
        now: Long,
        clicked: Set<String>,
        targetFor: (HomeworkCache.Entry) -> String?,
    ): Batch {
        if (!cache.matches(account)) return Batch(emptyList())
        return Batch(cache.tasks.mapNotNull { task ->
            val id = task.reminderId ?: return@mapNotNull null
            // 只提醒未交的作业；老缓存或无状态条目一律不弹。
            if (task.status != TaskStatus.TODO.name) return@mapNotNull null
            val deadline = effectiveDeadline(task, cache.syncedAtMillis)
            if (deadline == 0L || deadline <= now || deadline > now + HOMEWORK_DOT_WINDOW_MS) {
                return@mapNotNull null
            }
            val key = clickedKey(account, id, deadline)
            if (key in clicked) return@mapNotNull null
            val target = targetFor(task)
            Hit(key, target, deadline)
        }.distinctBy { it.clickedKey })
    }
}