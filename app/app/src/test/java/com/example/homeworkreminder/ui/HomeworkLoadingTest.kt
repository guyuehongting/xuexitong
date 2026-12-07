package com.example.homeworkreminder.ui

import com.example.homeworkreminder.data.HomeworkCache
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeworkLoadingTest {
    private val empty = HomeworkCache(HomeworkCache.ownerKey("fixture"), 1, emptyList())

    @Test fun onlyShowsSkeletonDuringSyncWithoutAResult() {
        assertFalse(shouldShowHomeworkSkeleton(snapshot = null, syncing = false))
        assertTrue(shouldShowHomeworkSkeleton(snapshot = null, syncing = true))
    }

    @Test fun keepsBothEmptyAndPopulatedSnapshotsVisibleDuringRefresh() {
        assertFalse(shouldShowHomeworkSkeleton(empty, syncing = true))
        val populated = empty.copy(tasks = listOf(HomeworkCache.Entry("作业", "课程", 0, "", status = "TODO")))
        assertFalse(shouldShowHomeworkSkeleton(populated, syncing = true))
    }
}
