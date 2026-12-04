package com.example.homeworkreminder.schedule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalTime

/**
 * 学校统一作息：全应用（含界面与 Excel 导出）唯一的节次时间来源。
 * 默认是学校作息；用户改过之后用改过的，节数固定不变，只换每节的起止时间。
 */
object SchoolPeriods {
    private val defaults = listOf(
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

    // 用 Compose 状态：改完作息保存后，时间列、当前节高亮和导出信息会立刻跟着变，不用重启。
    private var custom by mutableStateOf<List<Pair<LocalTime, LocalTime>>?>(null)

    private val times: List<Pair<LocalTime, LocalTime>> get() = custom ?: defaults

    val count: Int get() = defaults.size

    /** 当前生效的作息；界面编辑它的一份拷贝，保存后整体换掉。 */
    fun current(): List<Pair<LocalTime, LocalTime>> = times

    /** 学校默认作息，用来「恢复默认」。 */
    fun defaultTimes(): List<Pair<LocalTime, LocalTime>> = defaults

    /** 传 null 或与默认相同表示恢复默认；节数与默认不一致时忽略，避免把课表打乱。 */
    fun applyCustom(rows: List<Pair<LocalTime, LocalTime>>?) {
        custom = rows?.takeIf { it.size == defaults.size && it != defaults }
    }

    fun start(n: Int): LocalTime {
        require(n in 1..count) { "节次 $n 不在 1–$count" }
        return times[n - 1].first
    }

    fun end(n: Int): LocalTime {
        require(n in 1..count) { "节次 $n 不在 1–$count" }
        return times[n - 1].second
    }
}

internal fun schoolPeriodLabel(n: Int) = "${SchoolPeriods.start(n).hhmm()}–${SchoolPeriods.end(n).hhmm()}"
internal fun schoolPeriodDtos() = (1..SchoolPeriods.count).map { PeriodDto(it, schoolPeriodLabel(it)) }
internal fun isSchoolPeriodRange(from: Int, to: Int) = from in 1..SchoolPeriods.count && to in from..SchoolPeriods.count

/** 界面、存档、导出统一的 `HH:mm`；秒和纳秒一律不显示。 */
internal fun LocalTime.hhmm(): String = "%02d:%02d".format(hour, minute)