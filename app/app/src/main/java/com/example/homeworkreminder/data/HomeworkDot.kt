package com.example.homeworkreminder.data

internal const val HOMEWORK_DOT_WINDOW_MS = 12 * 60 * 60 * 1000L

private const val DAY_MS = 24 * 60 * 60 * 1000L

internal object HomeworkDot {
    data class Hit(val clickedKey: String, val deadline: Long, val reminderId: String)

    data class Batch(val hits: List<Hit>) {
        val count: Int get() = hits.size
    }

    /**
     * 已点记录的键。截止时间只取到「天」：昼夜不变，但重新排期到另一天会重新出现。
     * 不能直接用毫秒：年份未知的作业靠「同步时刻 + 剩余时间」推算截止时间，每次同步都会漂几十秒，
     * 键一变，已点记录就对不上，小浮点会重新跳回大数字。
     */
    fun clickedKey(account: String, reminderId: String, deadline: Long): String =
        HomeworkCache.ownerKey("homework_dot\u0000$account\u0000$reminderId\u0000${deadline / DAY_MS}")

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

    /** 列表只提供剩余时间时，以同步时刻推算截止时间；0 表示未知。 */
    fun effectiveDeadline(task: HomeworkCache.Entry, syncedAtMillis: Long?): Long {
        if (task.deadline > 0) return task.deadline
        val anchor = syncedAtMillis ?: return 0
        val remaining = task.remainingMillis
        if (remaining <= 0 || anchor <= 0 || anchor > Long.MAX_VALUE - remaining) return 0
        return anchor + remaining
    }

    /** 生产默认窗口：测试模式放开时间限制，只看「还没截止」。 */
    private val defaultWindowMs: Long
        get() = if (TestMode.alwaysShowHomeworkDot) Long.MAX_VALUE else HOMEWORK_DOT_WINDOW_MS

    fun select(
        account: String,
        cache: HomeworkCache,
        now: Long,
        clicked: Set<String>,
        windowMs: Long = defaultWindowMs,
    ): Batch {
        if (!cache.matches(account) && !(TestMode.demoMode && cache.matchesOwner(account))) return Batch(emptyList())
        return Batch(cache.tasks.mapNotNull { task ->
            val id = task.reminderId ?: return@mapNotNull null
            // 只提醒未交的作业；老缓存或无状态条目一律不弹。
            if (task.status != TaskStatus.TODO.name) return@mapNotNull null
            val deadline = effectiveDeadline(task, cache.syncedAtMillis)
            if (deadline == 0L || deadline <= now) return@mapNotNull null
            // deadline > now 已保证差值为正，用减法避免 now + Long.MAX_VALUE 溢出。
            if (deadline - now > windowMs) return@mapNotNull null
            val key = clickedKey(account, id, deadline)
            if (key in clicked) return@mapNotNull null
            Hit(key, deadline, id)
        }.sortedBy { it.deadline }.distinctBy { it.clickedKey })
    }
}