package com.example.homeworkreminder.schedule

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleCatalogTest {
    private fun file(course: String) = """
        {"term":"2030-2031-1","totalWeeks":20,"courses":[
            {"name":"$course","teacher":"示例教师","blocks":[{"day":1,"from":1,"to":2,"weeks":[[1,20]],"room":"101"}]}
        ]}
    """.trimIndent().encodeToByteArray()

    private fun reload(catalog: ScheduleCatalog): ScheduleCatalog =
        Json.decodeFromString(Json.encodeToString(ScheduleCatalog.serializer(), catalog))

    @Test fun sameNameAndTermImportsRemainSeparateAndSelectionSurvivesReload() {
        val first = importedScheduleSource(file("示例物理"), "课表.json")
        val second = importedScheduleSource(file("示例数学"), "课表.json")
        assertNotEquals(first.id, second.id)

        val calibrated = first.copy(review = first.review.copy(termStart = "2030-09-02"))
        val initial = ScheduleCatalog().selectImported(first).saveAndSelect(calibrated)
        val loaded = reload(initial.selectImported(second))
        assertEquals(setOf(first.id, second.id), loaded.sources.keys)
        assertEquals("示例数学", selectedScheduleSource(loaded.sources.values.toList(), loaded.selectedId)?.review?.inWeek(1)?.single()?.name)
        assertNull(loaded.sources.getValue(second.id).review.termStart)

        val switched = reload(loaded.select(first.id))
        assertEquals(loaded.sources, switched.sources)
        assertEquals(calibrated, selectedScheduleSource(switched.sources.values.toList(), switched.selectedId))
    }

    @Test fun importingIdenticalBytesKeepsSourceAndCalibrationIncludingLegacyImports() {
        val bytes = file("示例课程")
        val original = importedScheduleSource(bytes, "课表.json")
        val legacy = original.copy(review = original.review.copy(termStart = "2030-09-02"))
        val renamed = importedScheduleSource(bytes, "副本.json")
        assertEquals(original.id, renamed.id)

        val migrated = ScheduleCatalog().selectImported(renamed, legacy)
        assertEquals(legacy, migrated.sources.getValue(original.id))
        assertEquals(migrated, reload(migrated.select("built-in").selectImported(renamed)))
    }

    @Test fun missingSelectionFallsBackToImportedThenBuiltIn() {
        val imported = importedScheduleSource(file("示例课程"), "课表.json")
        val builtIn = ScheduleSource("内置课表", imported.review)
        val sources = listOf(builtIn, imported)
        assertEquals(builtIn, selectedScheduleSource(sources, "built-in"))
        assertEquals(imported, selectedScheduleSource(sources, "missing"))
        assertEquals(builtIn, selectedScheduleSource(listOf(builtIn), null))
        assertNull(selectedScheduleSource(emptyList(), null))
    }
}
