package com.example.homeworkreminder.schedule

import kotlinx.serialization.Serializable

/** 与根目录 schedule.json 一一对应；由 tools/build-schedule.js 生成。 */
@Serializable
data class ScheduleDto(
    val term: String,
    val termStart: String,
    val totalWeeks: Int,
    val periods: List<PeriodDto>,
    val courses: List<CourseDto>,
)

@Serializable
data class PeriodDto(val n: Int, val time: String)

@Serializable
data class CourseDto(
    val name: String,
    val code: String = "",
    val teacher: String = "",
    val blocks: List<BlockDto> = emptyList(),
    val lab: Boolean = false,
)

@Serializable
data class BlockDto(
    val day: Int,
    val from: Int,
    val to: Int,
    val weeks: List<List<Int>> = emptyList(),
    val room: String = "",
    val teacher: String = "",
)
