package com.example.homeworkreminder.ui

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.SubmitState
import com.example.homeworkreminder.data.submitStateOf
import org.junit.Assert.*
import org.junit.Test

class HomeworkSectionsTest {
    private val now = 1_700_000_000_000L

    @Test fun sectionBoundaries() {
        assertEquals(HomeworkSection.PENDING, homeworkSectionOf("TODO", 0, now))
        assertEquals(HomeworkSection.PENDING, homeworkSectionOf("TODO", now + HALF_YEAR_MILLIS, now))
        assertNull(homeworkSectionOf("TODO", now + HALF_YEAR_MILLIS + 1, now))
        assertEquals(HomeworkSection.CLOSED, homeworkSectionOf("EXPIRED", now - CLOSED_GRACE_MILLIS, now))
        assertNull(homeworkSectionOf("TODO", now - CLOSED_GRACE_MILLIS - 1, now))
        assertEquals(HomeworkSection.COMPLETED, homeworkSectionOf("SUBMITTED", now, now))
        assertEquals(HomeworkSection.CLOSED, homeworkSectionOf("SUBMITTED", now - 1, now))
    }

    @Test fun unknownDeadlineKeepsPendingAndAwaitingReviewButNotGraded() {
        assertEquals(HomeworkSection.COMPLETED, homeworkSectionOf("SUBMITTED", 0, now))
        assertNull(homeworkSectionOf("GRADED", 0, now))
        assertEquals(HomeworkSection.PENDING, homeworkSectionOf("TODO", 0, now))
    }

    @Test fun knownDeadlineUsesTheWindowForLocalSubmissions() {
        for (status in listOf("SUBMITTED")) {
            assertEquals(HomeworkSection.COMPLETED, homeworkSectionOf(status, now, now))
            assertEquals(HomeworkSection.COMPLETED, homeworkSectionOf(status, now + HALF_YEAR_MILLIS, now))
            assertEquals(HomeworkSection.CLOSED, homeworkSectionOf(status, now - 1, now))
            assertNull(homeworkSectionOf(status, now + HALF_YEAR_MILLIS + 1, now))
        }
    }

    @Test fun expiredCodeUsesSubmissionText() {
        assertEquals(SubmitState.SUBMITTED, submitStateOf(2, "已过期 · 已完成"))
        assertEquals(SubmitState.NOT_SUBMITTED, submitStateOf(2, "已过期"))
        assertEquals(SubmitState.NOT_SUBMITTED, submitStateOf(2, "未交"))
    }

    @Test fun closedSubmittedLivesForHalfYear() {
        assertNull(homeworkSectionOf("EXPIRED", now - HALF_YEAR_MILLIS - 1, now))
        assertEquals(HomeworkSection.CLOSED, homeworkSectionOf("EXPIRED", now - CLOSED_GRACE_MILLIS, now))
    }

    @Test fun partitionCountsExcludeHiddenRows() {
        fun task(status: String, time: Long) = HomeworkCache.Entry("作业", "课程", time, "", status = status)
        val partitions = partitionHomework(listOf(task("TODO", 0), task("TODO", now + HALF_YEAR_MILLIS + 1),
            task("SUBMITTED", now), task("SUBMITTED", now - 1), task("GRADED", 0), task("TODO", now - 1)), now)
        assertEquals(listOf(1, 1, 2), HomeworkSection.entries.map { partitions[it]?.size })
    }
}
