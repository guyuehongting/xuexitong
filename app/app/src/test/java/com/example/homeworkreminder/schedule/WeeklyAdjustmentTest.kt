package com.example.homeworkreminder.schedule

import org.junit.Assert.*
import org.junit.Test

class WeeklyAdjustmentTest {
    private val original = ScheduleImport.fromJson("""{
        "term":"2030-2031-1","totalWeeks":5,"courses":[{"name":"试验课","teacher":"测试教师",
        "blocks":[{"day":1,"from":1,"to":2,"weeks":[[1,5]],"room":"A101"}]}]
    }""")

    @Test
    fun movesOnlyOneOccurrenceAndCanReturnToBase() {
        val change = WeeklyAdjustment(week = 3, original = original.inWeek(3).single(), day = 4, from = 2, room = "B202")
        assertEquals(original.inWeek(2), original.withWeeklyAdjustment(2, change))
        val moved = original.withWeeklyAdjustment(3, change).single()
        assertEquals(listOf(4, 2, 3), listOf(moved.day, moved.from, moved.to))
        assertEquals("B202", moved.room)
        assertEquals(original.inWeek(3), original.withWeeklyAdjustment(3, null))
        assertEquals(listOf(1, 2, 3, 4, 5), original.records.single().weeks)
    }

    @Test
    fun oldSourceSerializationAndWorkbookRemainReadableAfterAWeekChange() {
        val restored = kotlinx.serialization.json.Json.decodeFromString(
            ScheduleSource.serializer(),
            kotlinx.serialization.json.Json.encodeToString(ScheduleSource.serializer(), ScheduleSource("旧课表", original)),
        ).review
        val change = WeeklyAdjustment(3, restored.inWeek(3).single(), 2, 3, "新教室")
        val encoded = kotlinx.serialization.json.Json.encodeToString(WeeklyAdjustment.serializer(), change)
        val decoded = kotlinx.serialization.json.Json.decodeFromString(WeeklyAdjustment.serializer(), encoded)
        assertEquals("新教室", restored.withWeeklyAdjustment(3, decoded).single().room)
        assertTrue(weekSheet(restored, 3).contains("A101"))
        assertFalse(weekSheet(restored, 3).contains("新教室"))
    }

    @Test
    fun exportUsesTheMovedOccurrenceOnlyInItsOwnWeek() {
        val change = WeeklyAdjustment(3, original.inWeek(3).single(), 2, 2, "B202")
        assertEquals(original, original.exportReview(3, null))
        val moved = original.exportReview(3, change)
        assertEquals("B202", moved.records.single().room)
        assertEquals(listOf(3), moved.records.single().weeks)
        assertTrue(weekSheet(moved, 3).contains("B202"))
        assertFalse(weekSheet(moved, 3).contains("A101"))
        assertEquals("A101", original.exportReview(2, change).records.single().room)
        assertTrue(weekSheet(original.exportReview(2, change), 2).contains("A101"))
        val stale = original.inWeek(3).single().copy(room = "旧教室")
        assertEquals(original, original.exportReview(3, WeeklyAdjustment(3, stale, 2, 2, "B202")))
    }

    private fun weekSheet(review: ScheduleReview, week: Int): String {
        val workbook = java.io.ByteArrayOutputStream()
        ScheduleWorkbook.write(review, week, workbook)
        return java.util.zip.ZipInputStream(workbook.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.first { it.name == "xl/worksheets/sheet1.xml" }
            zip.readBytes().toString(Charsets.UTF_8)
        }
    }

    @Test
    fun twoPeriodOccurrenceCanEndAtElevenButCannotCrossIt() {
        val record = original.inWeek(3).single()
        val change = WeeklyAdjustment(3, record, 2, 10, "B202")
        assertEquals(11, original.adjustedOccurrence(change)?.to)
        assertNull(original.adjustedOccurrence(change.copy(from = 11)))
    }

    @Test
    fun staleOrOutOfBoundsChangeDoesNotMoveAnyOccurrence() {
        val record = original.inWeek(3).single()
        assertEquals(original.inWeek(3), original.withWeeklyAdjustment(3, WeeklyAdjustment(3, record.copy(room = "旧教室"), 2, 1, "B202")))
        assertEquals(original.inWeek(3), original.withWeeklyAdjustment(3, WeeklyAdjustment(3, record, 2, 24, "B202")))
    }
}
