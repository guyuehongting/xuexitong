package com.example.homeworkreminder.reminder

import com.example.homeworkreminder.data.HomeworkCache
import kotlinx.serialization.Serializable

@Serializable
internal data class InAppReminderSettings(
    val enabled: Boolean = true,
    val followsNotifications: Boolean = true,
    val separateOffsets: List<Int>? = null,
) {
    fun offsets(notification: ReminderSettings): List<Int> =
        if (followsNotifications) notification.offsets else separateOffsets ?: notification.offsets

    fun follow(follow: Boolean, notification: ReminderSettings) = copy(
        followsNotifications = follow,
        separateOffsets = if (follow) separateOffsets else separateOffsets ?: notification.offsets,
    )
}

@Serializable
internal data class InAppReminderState(
    val settings: InAppReminderSettings = InAppReminderSettings(),
    val seen: Map<String, Set<String>> = emptyMap(),
) {
    fun candidates(cache: HomeworkCache, owner: String, notification: ReminderSettings, now: Long): List<HomeworkCache.Entry> {
        if (!settings.enabled || !cache.matchesOwner(owner)) return emptyList()
        val synced = cache.syncedAtMillis ?: return emptyList()
        if (synced <= 0 || synced > now || now - synced > 1440 * MINUTE_MS) return emptyList()
        val lead = settings.offsets(notification).filter { it in 1..MAX_OFFSET_MINUTES }.maxOrNull()
            ?: return emptyList()
        val excluded = if (com.example.homeworkreminder.data.TestMode.isDemoHomework(cache)) emptySet() else seen[owner].orEmpty()
        return cache.tasks.asSequence().filter {
            val id = it.reminderId
            id != null && id.isNotBlank() && id !in excluded && it.deadline > now && it.deadline - now <= lead * MINUTE_MS
        }.sortedBy { it.deadline }.distinctBy { it.reminderId }.toList()
    }

    fun mark(owner: String, batch: List<HomeworkCache.Entry>) =
        copy(seen = seen + (owner to (seen[owner].orEmpty() + batch.mapNotNull { it.reminderId })))
}
