package com.example.homeworkreminder.reminder

private const val MAX_INBOX_ITEMS = 5
private const val URGENT_WINDOW_MILLIS = 120 * MINUTE_MS

internal enum class ReminderChannel(val id: String) {
    GENERAL("reminders_general_v2"),
    URGENT("reminders_urgent_v2"),
}

internal fun reminderChannel(remainingMillis: Long): ReminderChannel =
    if (remainingMillis in 1..URGENT_WINDOW_MILLIS) ReminderChannel.URGENT else ReminderChannel.GENERAL

internal sealed interface NotificationStyle {
    data class BigText(val text: String) : NotificationStyle
    data class Inbox(val lines: List<String>, val overflow: Int) : NotificationStyle {
        val summary get() = if (overflow > 0) "还有 $overflow 条" else null
    }
}

internal fun notificationStyle(lines: List<String>): NotificationStyle =
    if (lines.size == 1) NotificationStyle.BigText(lines.single())
    else NotificationStyle.Inbox(lines.take(MAX_INBOX_ITEMS), (lines.size - MAX_INBOX_ITEMS).coerceAtLeast(0))

internal data class LiveDeadline(val deadline: Long, val shortCriticalText: String)

internal fun liveDeadline(enabled: Boolean, canPromote: Boolean, now: Long, deadline: Long?): LiveDeadline? {
    if (!enabled || !canPromote || deadline == null || reminderChannel(deadline - now) != ReminderChannel.URGENT) return null
    return LiveDeadline(deadline, "即将截止")
}
