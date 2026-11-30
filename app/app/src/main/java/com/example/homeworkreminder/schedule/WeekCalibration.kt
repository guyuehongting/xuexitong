package com.example.homeworkreminder.schedule

import java.time.LocalDate

/**
 * 用“设备本地今天 + 今天属于第几周 + 今天星期几”倒推第 1 周周一。
 * 导入教务 XLS 时它没有开学日期，只有周次，靠这一步把整学期日期钉住。
 */
internal object WeekCalibration {
    /** 第 1 周周一（开学日）。[week] 为 1–60，[dayOfWeek] 为 1=周一 … 7=周日。 */
    fun termStart(today: LocalDate, week: Int, dayOfWeek: Int): LocalDate {
        require(week in 1..60) { "周次不在 1–60 之间。" }
        require(dayOfWeek in 1..7) { "星期不在 1–7 之间。" }
        return today.minusDays((dayOfWeek - 1).toLong()).minusWeeks((week - 1).toLong())
    }

    /** 校准弹窗的默认周次：已有开学日期就按今天算，没有就从第 1 周开始让用户改。 */
    fun defaultWeek(termStart: LocalDate?, today: LocalDate, totalWeeks: Int): Int {
        if (totalWeeks < 1) return 1
        val week = termStart?.let { WeekCalculator.weekOf(it, today) } ?: 0
        return week.coerceIn(1, totalWeeks)
    }

    /** 设备本地“今天”的星期，1=周一 … 7=周日。 */
    fun dayOfWeek(today: LocalDate): Int = today.dayOfWeek.value
}
