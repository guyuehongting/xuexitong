package com.example.homeworkreminder.schedule

import java.time.LocalTime

/** 学校统一作息：全应用（含界面与 Excel 导出）唯一的节次时间来源。 */
object SchoolPeriods {
    private val times = listOf(
        LocalTime.of(8, 30) to LocalTime.of(9, 15),
        LocalTime.of(9, 20) to LocalTime.of(10, 5),
        LocalTime.of(10, 35) to LocalTime.of(11, 20),
        LocalTime.of(11, 25) to LocalTime.of(12, 10),
        LocalTime.of(14, 0) to LocalTime.of(14, 45),
        LocalTime.of(14, 50) to LocalTime.of(15, 35),
        LocalTime.of(16, 5) to LocalTime.of(16, 50),
        LocalTime.of(16, 55) to LocalTime.of(17, 40),
        LocalTime.of(18, 40) to LocalTime.of(19, 25),
        LocalTime.of(19, 30) to LocalTime.of(20, 15),
        LocalTime.of(20, 20) to LocalTime.of(21, 5),
    )

    val count: Int get() = times.size

    fun start(n: Int): LocalTime {
        require(n in 1..count) { "节次 $n 不在 1–$count" }
        return times[n - 1].first
    }

    fun end(n: Int): LocalTime {
        require(n in 1..count) { "节次 $n 不在 1–$count" }
        return times[n - 1].second
    }
}

internal fun schoolPeriodLabel(n: Int) = "${SchoolPeriods.start(n)}–${SchoolPeriods.end(n)}"
internal fun schoolPeriodDtos() = (1..SchoolPeriods.count).map { PeriodDto(it, schoolPeriodLabel(it)) }
internal fun isSchoolPeriodRange(from: Int, to: Int) = from in 1..SchoolPeriods.count && to in from..SchoolPeriods.count
