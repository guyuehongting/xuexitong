package com.example.homeworkreminder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeworkCacheTest {
    @Test
    fun decodeIgnoresUnknownEntryFields() {
        val json = """
            {
              "owner": "test-owner", "courses": 1, "syncedAtMillis": 123,
              "tasks": [{
                "title": "Exercise", "courseName": "Math", "deadline": 456,
                "deadlineText": "Tomorrow", "reminderId": "test-reminder",
                "courseId": "course-1", "classId": "class-1", "workId": "work-1",
                "status": "pending", "remainingMillis": 333
              }]
            }
        """.trimIndent()

        val decoded = HomeworkCache.decode(json)
        assertNotNull("Unknown entry fields should not invalidate the cache", decoded)
        val cache = checkNotNull(decoded)
        assertTrue(cache.matchesOwner("test-owner"))
        assertEquals(1, cache.courses)
        assertEquals(123L, cache.syncedAtMillis)
        assertEquals(
            listOf(
                HomeworkCache.Entry(
                    "Exercise", "Math", 456L, "Tomorrow", "test-reminder",
                    courseId = "course-1", classId = "class-1", workId = "work-1",
                    status = "pending", remainingMillis = 333,
                ),
            ),
            cache.tasks,
        )
    }
}
