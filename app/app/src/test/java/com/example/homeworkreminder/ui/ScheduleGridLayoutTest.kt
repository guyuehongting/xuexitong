package com.example.homeworkreminder.ui

import com.example.homeworkreminder.schedule.ScheduleRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ScheduleGridLayoutTest {
    private val count = 11

    private fun record(
        name: String, day: Int, from: Int, to: Int = from,
    ) = ScheduleRecord(name = name, day = day, from = from, to = to, weeks = listOf(1), raw = name)

    @Test fun groupsByDayAndSortsEachDayByStartPeriod() {
        val index = dayRecordIndex(
            listOf(
                record("周一第三节", 1, 3),
                record("周二第一节", 2, 1),
                record("周一第一节", 1, 1),
            ),
            count,
        )
        assertEquals(listOf(1, 2), index.keys.sorted())
        assertEquals(listOf("周一第一节", "周一第三节"), index.getValue(1).map { it.name })
        assertEquals(listOf("周二第一节"), index.getValue(2).map { it.name })
    }

    @Test fun dropsRecordsOutsideWeekdayRange() {
        // 网格只有 7 列；day=0 或 8 的记录画不出来，直接丢弃而不是塞进某一列。
        val index = dayRecordIndex(
            listOf(record("越界", 0, 1), record("越界", 8, 1), record("正常", 3, 1)),
            count,
        )
        assertEquals(setOf(3), index.keys)
    }

    @Test fun dropsRecordsWithPeriodOutsideGrid() {
        // 节次越界（from=0、to>count、to<from）会让课程块算出负高度，同样丢弃。
        val index = dayRecordIndex(
            listOf(
                record("起点越界", 1, 0, 2),
                record("终点越界", 1, 1, count + 1),
                record("区间倒置", 1, 5, 3),
                record("正常", 1, 1, 2),
            ),
            count,
        )
        assertEquals(listOf("正常"), index.getValue(1).map { it.name })
    }

    @Test fun emptyInputProducesEmptyIndex() {
        assertEquals(emptyMap<Int, List<ScheduleRecord>>(), dayRecordIndex(emptyList(), count))
        assertEquals(emptyMap<Int, List<ScheduleRecord>>(), cellOccupancy(emptyList(), count))
    }

    @Test fun occupancyRepeatsCrossPeriodCourseInEveryCoveredPeriod() {
        val occupancy = cellOccupancy(listOf(record("跨三节", 1, 1, 3)), count)
        // 跨节课程要出现在它覆盖的每一节里，否则课程块会从第二节开始断开。
        assertEquals(setOf(1, 2, 3), occupancy.keys)
        assertEquals(listOf("跨三节"), occupancy.getValue(2).map { it.name })
    }

    @Test fun occupancyKeepsBothCoursesWhenTwoShareOnePeriod() {
        val occupancy = cellOccupancy(
            listOf(record("甲", 1, 2), record("乙", 1, 2, 3)),
            count,
        )
        // 重叠的节下要同时保留两门课：上层据此判定「冲突」而不是随手挑一门显示。
        assertEquals(listOf("甲", "乙"), occupancy.getValue(2).map { it.name })
        assertEquals(listOf("乙"), occupancy.getValue(3).map { it.name })
        // 用 containsKey 而不是 assertEquals(null)：同时挡住「key 存在但 value 为空列表」的退化。
        assertFalse(occupancy.containsKey(1))
    }

    @Test fun occupancySkipsRecordsWithPeriodOutsideGrid() {
        // dayRecordIndex 已过滤过一遍，但 cellOccupancy 是对外暴露的纯函数，
        // 直接传越界记录进来也不能展开成负高度/越界节次。
        assertEquals(emptyMap<Int, List<ScheduleRecord>>(), cellOccupancy(listOf(record("越界", 1, 0)), count))
        assertEquals(emptyMap<Int, List<ScheduleRecord>>(), cellOccupancy(listOf(record("越界", 1, 1, count + 1)), count))
    }
}
