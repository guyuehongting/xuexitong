package com.example.homeworkreminder.reminder

import kotlinx.serialization.Serializable

internal fun interface Clock { fun nowMillis(): Long }

internal const val MINUTE_MS = 60_000L
internal const val MAX_OFFSET_MINUTES = 43_200
internal const val DEBUG_JOB_ID = "debug"
internal val DEBUG_OFFSETS = listOf(5, 4)
internal const val DEBUG_TEST_DURATION_MS = 5 * MINUTE_MS + 30_000L

internal enum class ReminderOffsetUnit(val minutesPerUnit: Int) {
    MINUTES(1),
    HOURS(60),
    DAYS(1440),
}

internal fun parseOffsetMinutes(input: String, unit: ReminderOffsetUnit): Int? {
    val number = buildString {
        for (char in input.trim()) {
            append(when (char) {
                '.', ',', '．', '，' -> '.'
                else -> char.digitToIntOrNull()?.digitToChar() ?: return null
            })
        }
    }
    val value = number.toBigDecimalOrNull() ?: return null
    return try {
        value.multiply(unit.minutesPerUnit.toBigDecimal()).intValueExact().takeIf { it in 1..MAX_OFFSET_MINUTES }
    } catch (_: ArithmeticException) {
        null
    }
}

@Serializable
internal data class ReminderSettings(
    val enabled: Boolean = false,
    val offsets: List<Int> = listOf(720, 60),
)

internal data class ReminderJob(val id: String, val course: String, val title: String, val deadline: Long)

@Serializable
internal data class ReminderKey(val jobId: String, val offsetMinutes: Int)

@Serializable
internal data class ReminderSlot(
    val key: ReminderKey,
    val deadline: Long,
    val delivered: Boolean = false,
    val catchUp: Boolean = false,
) {
    val triggerAt: Long get() = deadline - key.offsetMinutes * MINUTE_MS
    val workName: String get() = "deadline:${key.jobId}:${key.offsetMinutes}:$deadline"
}

internal data class ReminderPlan(
    val retained: List<ReminderSlot>,
    val cancel: List<ReminderSlot>,
    val schedule: List<ReminderSlot>,
)

internal class ReminderPlanner(private val clock: Clock) {
    fun reconcile(
        settings: ReminderSettings,
        jobs: List<ReminderJob>,
        previous: List<ReminderSlot> = emptyList(),
        keepDelayed: Boolean = true,
    ): ReminderPlan {
        val now = clock.nowMillis()
        val prior = previous.associateBy { it.key }
        val offsets = settings.offsets.filter { it in 1..MAX_OFFSET_MINUTES }.distinct()
        val retained = if (!settings.enabled) emptyList() else jobs.asSequence()
            .filter { it.deadline > now && it.deadline > 0 }
            .flatMap { job ->
                val slots = offsets.map { ReminderSlot(ReminderKey(job.id, it), job.deadline) }
                val due = slots.filter { it.triggerAt <= now }
                // 首次发现作业已在窗口内，只补最接近截止的一档，避免一次弹多条。
                val catchUp = if (keepDelayed && due.none { prior[it.key]?.deadline == job.deadline }) {
                    due.minByOrNull { it.key.offsetMinutes }
                } else null
                slots.mapNotNull { slot ->
                    val old = prior[slot.key]?.takeIf { it.deadline == slot.deadline }
                    when {
                        old?.delivered == true -> old
                        slot.triggerAt > now -> slot
                        old != null && keepDelayed -> old
                        slot == catchUp -> slot.copy(catchUp = true)
                        else -> null
                    }
                }
            }.distinctBy { it.key }.toList()
        val next = retained.associateBy { it.key }
        return ReminderPlan(
            retained,
            previous.filter { next[it.key]?.deadline != it.deadline },
            retained.filterNot { it.delivered },
        )
    }

    fun canDeliver(settings: ReminderSettings, job: ReminderJob, slot: ReminderSlot): Boolean {
        val now = clock.nowMillis()
        return settings.enabled && !slot.delivered && slot.key.jobId == job.id && slot.deadline == job.deadline &&
            slot.key.offsetMinutes in settings.offsets && now >= slot.triggerAt && now < slot.deadline
    }
}

internal fun formatOffset(minutes: Int): String {
    val days = minutes / 1440
    val hours = minutes % 1440 / 60
    val rest = minutes % 60
    return buildList {
        if (days > 0) add("$days 天")
        if (hours > 0) add("$hours 小时")
        if (rest > 0 || isEmpty()) add("$rest 分钟")
    }.joinToString(" ")
}
