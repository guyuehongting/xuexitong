package com.example.homeworkreminder.schedule

import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 一个学期固定 20 周：课表可能只排到第 13 周，但周次浏览仍应能翻到学期末。 */
internal const val TERM_TOTAL_WEEKS = 20

/** 一节时段，如 第1节 08:30–09:15 */
data class Period(val n: Int, val time: String)

/**
 * 一条排课（把 schedule.json 里一个 block 展开成一节课）。
 * weeks 存周次集合，便于快速判断“这周上不上”。
 */
data class Lesson(
    val courseName: String,
    val room: String,
    val teacher: String,
    val day: Int,          // 1=周一 … 7=周日
    val fromPeriod: Int,
    val toPeriod: Int,
    val weeks: Set<Int>,
)

data class Schedule(
    val term: String,
    val termStart: LocalDate,
    val totalWeeks: Int,
    val periods: List<Period>,
    val lessons: List<Lesson>,
) {
    fun periodTime(n: Int): String = periods.firstOrNull { it.n == n }?.time ?: ""

    /**
     * 某一周实际要上的课。
     * 同一天里同一门课如果首尾相接（如 9-10 节和 11 节）或重叠，合并成一块，教室用 / 连接，
     * 这样“同一门课被拆成好几格”会显示成一个大方格。
     */
    fun blocksIn(week: Int): List<Lesson> =
        lessons.filter { week in it.weeks && isSchoolPeriodRange(it.fromPeriod, it.toPeriod) }
            .groupBy { it.day to it.courseName }
            .flatMap { (_, sameCourse) ->
                val sorted = sameCourse.sortedBy { it.fromPeriod }
                val merged = mutableListOf<Lesson>()
                var current = sorted.first()
                for (next in sorted.drop(1)) {
                    if (next.fromPeriod <= current.toPeriod + 1) {
                        val rooms = (current.room.split("/") + next.room.split("/"))
                            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                        current = current.copy(
                            toPeriod = maxOf(current.toPeriod, next.toPeriod),
                            room = rooms.joinToString("/"),
                        )
                    } else {
                        merged += current
                        current = next
                    }
                }
                merged += current
                merged
            }
            .sortedWith(compareBy({ it.day }, { it.fromPeriod }, { it.courseName }))
}

object ScheduleParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): Schedule {
        val dto = json.decodeFromString<ScheduleDto>(text)
        val lessons = dto.courses.flatMap { course ->
            course.blocks.map { block ->
                Lesson(
                    courseName = course.name,
                    room = block.room,
                    teacher = block.teacher.ifBlank { course.teacher },
                    day = block.day,
                    fromPeriod = block.from,
                    toPeriod = block.to,
                    weeks = expandWeeks(block.weeks),
                )
            }
        }
        return Schedule(
            term = dto.term,
            termStart = LocalDate.parse(dto.termStart, DateTimeFormatter.ISO_DATE),
            totalWeeks = dto.totalWeeks.coerceAtLeast(TERM_TOTAL_WEEKS),
            periods = schoolPeriodDtos().map { Period(it.n, it.time) },
            lessons = lessons,
        )
    }

    /** [[1,2],[4,4],[6,9]] -> {1,2,4,6,7,8,9}；单双周由数据侧拆成 [[x,x]] 区间表达。 */
    fun expandWeeks(ranges: List<List<Int>>): Set<Int> = buildSet {
        for (r in ranges) {
            if (r.size < 2) continue
            val from = r[0]
            val to = r[1]
            if (from > to) continue
            for (w in from..to) add(w)
        }
    }
}

object WeekCalculator {
    /** 开学第 1 周的周一即 termStart；返回 1..totalWeeks，未开学返回 0，超出返回计算值（调用方自行裁剪）。 */
    fun weekOf(termStart: LocalDate, date: LocalDate): Int {
        val days = java.time.temporal.ChronoUnit.DAYS.between(termStart, date)
        if (days < 0) return 0
        return (days / 7).toInt() + 1
    }

    /** 返回第 week 周的周一日期。 */
    fun weekStart(termStart: LocalDate, week: Int): LocalDate = termStart.plusWeeks((week - 1).toLong())
}
