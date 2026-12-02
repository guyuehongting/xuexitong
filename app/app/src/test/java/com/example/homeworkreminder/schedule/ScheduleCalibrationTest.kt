package com.example.homeworkreminder.schedule

import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ScheduleCalibrationTest {

    // 2026-09-07（周一）是第 1 周，2026-11-30（周一）正好是第 13 周。
    private val today = LocalDate.of(2026, 11, 30)
    private val termStart = LocalDate.of(2026, 9, 7)

    @Test
    fun `周一导入按周次回推第1周周一`() {
        assertEquals(termStart, WeekCalibration.termStart(today, 13, 1))
    }

    @Test
    fun `周中导入也用当天回推同一周的周一`() {
        // 2026-12-02 周三，第 13 周；第 1 周周一仍是 9/7。
        assertEquals(termStart, WeekCalibration.termStart(LocalDate.of(2026, 12, 2), 13, 3))
        // 周日属于同一教学周，不回推成下一周。
        assertEquals(termStart, WeekCalibration.termStart(LocalDate.of(2026, 12, 6), 13, 7))
    }

    @Test
    fun `校准后周次与日期互相一致`() {
        val start = WeekCalibration.termStart(today, 13, 1)
        val review = ScheduleReview("虚构学期", start.toString(), 19, schoolPeriodDtos(), emptyList())
        assertEquals(LocalDate.of(2026, 11, 30), review.weekStart(13))
        assertEquals(13, review.currentWeek(today))
        assertEquals(LocalDate.of(2026, 9, 7), review.weekStart(1))
    }

    @Test
    fun `默认周次按已有开学日计算并限制在学期内`() {
        assertEquals(13, WeekCalibration.defaultWeek(termStart, today, 19))
        // 还没开学或已过学期末尾时，落到 1 / 最后一周年。
        assertEquals(1, WeekCalibration.defaultWeek(termStart, LocalDate.of(2026, 8, 1), 19))
        assertEquals(19, WeekCalibration.defaultWeek(termStart, LocalDate.of(2027, 3, 1), 19))
        // 没有开学日期时从第 1 周开始，由用户自己改。
        assertEquals(1, WeekCalibration.defaultWeek(null, today, 19))
    }

    @Test
    fun `星期编号与设备本地日历一致`() {
        assertEquals(1, WeekCalibration.dayOfWeek(LocalDate.of(2026, 11, 30)))
        assertEquals(7, WeekCalibration.dayOfWeek(LocalDate.of(2026, 12, 6)))
    }

    @Test
    fun `非法周次或星期被拒绝`() {
        assertThrows(IllegalArgumentException::class.java) { WeekCalibration.termStart(today, 0, 1) }
        assertThrows(IllegalArgumentException::class.java) { WeekCalibration.termStart(today, 61, 1) }
        assertThrows(IllegalArgumentException::class.java) { WeekCalibration.termStart(today, 13, 0) }
        assertThrows(IllegalArgumentException::class.java) { WeekCalibration.termStart(today, 13, 8) }
    }

    @Test
    fun `开学日期能随课表序列化并读回`() {
        val review = ScheduleReview("虚构学期", termStart.toString(), 19, schoolPeriodDtos(), emptyList())
        val text = Json.encodeToString(ScheduleReview.serializer(), review)
        val restored = Json.decodeFromString<ScheduleReview>(text)
        assertEquals("2026-09-07", restored.termStart)
        assertEquals(termStart, restored.weekStart(1))
        // 没有校准的课表读回仍是 null，由界面提示校准。
        val fresh = Json.decodeFromString<ScheduleReview>(
            Json.encodeToString(ScheduleReview.serializer(), review.copy(termStart = null)))
        assertNull(fresh.termStart)
    }

    @Test
    fun `星期不一致按输入锚定日期并延伸到学期末`() {
        val start = WeekCalibration.termStart(today, 13, 3)
        val review = ScheduleReview("虚构学期", start.toString(), 18, schoolPeriodDtos(), emptyList())
        assertEquals(LocalDate.of(2026, 9, 5), start)
        assertEquals(today, review.weekStart(13)?.plusDays(2))
        assertEquals(13, review.currentWeek(today))
        assertEquals(LocalDate.of(2027, 1, 8), review.weekStart(18)?.plusDays(6))
    }

    @Test
    fun `相同文件重新确认生成包含替换日期与选中来源的完整快照`() {
        val review = ScheduleReview("虚构学期", termStart.toString(), 18, schoolPeriodDtos(), emptyList())
        val source = ScheduleSource("虚构文件", review, imported = true, id = "test")
        val previous = ScheduleCatalog().selectCalibrated(source)
        val updated = source.copy(review = review.copy(termStart = "2026-09-05"))
        val committed = previous.selectCalibrated(updated)
        assertEquals(source, previous.sources[source.id])
        assertEquals(committed, Json.decodeFromString<ScheduleCatalog>(Json.encodeToString(ScheduleCatalog.serializer(), committed)))
        assertEquals(updated, committed.sources[committed.selectedId])
    }
}
