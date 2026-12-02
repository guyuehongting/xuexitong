package com.example.homeworkreminder.net

import com.example.homeworkreminder.DetailRecovery
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.SubmittedMark
import com.example.homeworkreminder.data.SubmittedMarkTable
import com.example.homeworkreminder.ui.HomeworkPage
import org.junit.Assert.*
import org.junit.Test

class SubmittedDetailsTest {
    private val owner = "test-account"
    private val mark = SubmittedMark("id", "task", "course", 0, "", System.currentTimeMillis())
    private val detail = requireNotNull(HomeworkPage.detailUrl("20", "10", "1"))
    private val answer = "https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?courseId=20&classId=10&workId=1&enc=fixture"
    private val cache = HomeworkCache(HomeworkCache.ownerKey(owner), 1,
        listOf(HomeworkCache.Entry("task", "course", 0, "", "id", status = "SUBMITTED")))

    @Test fun restoresSavedDetailAndPrefersVerifiedAnswer() {
        val sync = HomeworkSync({ cache }, { listOf(mark.copy(detailUrl = detail, answerUrl = answer)) }) { _, _ -> true }
        val (restored, details) = sync.restoreWithDetails(owner)
        val target = details!!.targetsFor(restored).getValue("id")
        assertEquals(detail, target)
        assertEquals(answer, details.answerFor(restored, "id"))
        assertEquals(answer, DetailRecovery.firstPage(target, details.answerFor(restored, "id"), true))
    }

    @Test fun idsRebuildDetailWhenUrlIsMissing() {
        val details = HomeworkDetails.from(owner, cache, submitted = listOf(mark.copy(courseId = "20", classId = "10", workId = "1")))
        assertEquals(detail, details.targetsFor(cache)["id"])
        assertEquals(detail, DetailRecovery.firstPage(detail, details.answerFor(cache, "id"), true))
    }

    @Test fun legacyMarksDecodeWithoutLinksAndCannotTriggerSync() {
        val legacy = """{"owner":"fixture","marks":[{"reminderId":"id","title":"task","courseName":"course","deadline":0,"deadlineText":"","submittedAt":1}]}"""
        val decoded = requireNotNull(SubmittedMarkTable.decode(legacy)).marks.single()
        assertEquals("", decoded.courseId)
        assertEquals("", decoded.detailUrl)
        assertEquals("", decoded.answerUrl)
        val details = HomeworkDetails.from(owner, cache, submitted = listOf(decoded))
        val available = "id" in details.targetsFor(cache)
        assertFalse(available)
        for (status in listOf("SUBMITTED", "EXPIRED")) {
            assertEquals(DetailRecovery.Action.MISSING_LINK,
                DetailRecovery.action(true, available, false, DetailRecovery.canSync(status)))
        }
    }
}
