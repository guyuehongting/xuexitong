package com.example.homeworkreminder.ui

import com.example.homeworkreminder.schedule.ScheduleReview
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleGridTest {
    private val review = ScheduleReview("test", "2026-11-16", 3, emptyList(), emptyList())

    @Test fun emptyScheduleOffersImportWithNormalCopy() {
        assertEquals(
            ScheduleEmptyContent("还没有课表", "导入教务 Excel（.xls）、本应用导出的 Excel（.xlsx）或项目课表（.json）。", "导入课表"),
            scheduleEmptyContent,
        )
    }

    @Test fun currentPeriodUsesDisplayedWeekAndExactLocalTime() {
        fun period(week: Int, now: String) = currentGridPeriod(review, week, LocalDateTime.parse(now))
        assertEquals(3, period(2, "2026-11-26T10:35"))
        assertEquals(11, period(2, "2026-11-26T20:20"))
        assertNull(period(1, "2026-11-26T10:35"))
        assertNull(period(2, "2026-11-26T11:20"))
        assertNull(period(2, "2026-11-26T13:45"))
        assertNull(period(3, "2026-12-07T10:35"))
        assertNull(period(4, "2026-12-07T10:35"))
        assertNull(currentGridPeriod(review.copy(termStart = null), 2, LocalDateTime.parse("2026-11-26T10:35")))
    }
}
