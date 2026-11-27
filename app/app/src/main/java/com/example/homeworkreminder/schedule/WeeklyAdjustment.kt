package com.example.homeworkreminder.schedule

import kotlinx.serialization.Serializable

/** One replacement for one occurrence in the original schedule. */
@Serializable
internal data class WeeklyAdjustment(
    val week: Int,
    val original: ScheduleRecord,
    val day: Int,
    val from: Int,
    val room: String,
)

internal fun ScheduleReview.withWeeklyAdjustment(week: Int, adjustment: WeeklyAdjustment?): List<ScheduleRecord> {
    val base = inWeek(week)
    if (adjustment == null || adjustment.week != week) return base
    val moved = adjustedOccurrence(adjustment) ?: return base
    return base.map { if (it.sameOccurrence(adjustment.original)) moved else it }
        .sortedWith(compareBy({ it.day }, { it.from }, { it.name }, { it.code }))
}

/** 导出用的整份课表：当周被调走的课换成调课后的位置，其余周保持原样。 */
internal fun ScheduleReview.exportReview(week: Int, adjustment: WeeklyAdjustment?): ScheduleReview {
    val saved = adjustment?.takeIf { it.week == week } ?: return this
    val moved = adjustedOccurrence(saved) ?: return this
    return copy(records = records.map { if (it.sameOccurrence(saved.original)) moved else it })
}

internal fun ScheduleReview.adjustedOccurrence(adjustment: WeeklyAdjustment): ScheduleRecord? {
    val record = adjustment.original
    if (adjustment.week !in 1..totalWeeks || inWeek(adjustment.week).count { it.sameOccurrence(record) } != 1) return null
    val week = listOf(adjustment.week)
    val last = adjustment.from + (record.to - record.from)
    if (adjustment.day !in 1..7 || !isSchoolPeriodRange(adjustment.from, last) ||
        adjustment.room.isBlank() || adjustment.room.length > 120 || adjustment.room.any(Char::isISOControl)) return null
    return record.copy(day = adjustment.day, from = adjustment.from, to = last, room = adjustment.room,
        weeks = week, conflictWeeks = emptyList())
}

private fun ScheduleRecord.sameOccurrence(other: ScheduleRecord) = copy(conflictWeeks = other.conflictWeeks) == other
