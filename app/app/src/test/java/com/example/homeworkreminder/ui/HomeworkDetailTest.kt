package com.example.homeworkreminder.ui

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.HomeworkTask
import com.example.homeworkreminder.net.ChaoxingApi
import com.example.homeworkreminder.net.HomeworkDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeworkDetailTest {
    private val base = "https://mooc1.chaoxing.com/mooc-ans/android/mtaskmsgspecial"
    private val first = "$base?taskrefId=fixture-one"
    private val second = "$base?workId=fixture-two"
    private val workPage = "https://mooc1.chaoxing.com/work/phone/task-work?taskrefId=fixture-three&courseId=20&classId=10"
    private val answerPage = "https://mooc1.chaoxing.com/mooc-ans/work/doHomeWorkNew?courseId=20&classId=10&workId=fixture-four"

    @Test fun acceptsOnlyRecognizedDetailTargets() {
        assertEquals(first, HomeworkPage.detailTarget(first))
        assertEquals(second, HomeworkPage.detailTarget(second))
        // 列表行实际给出的官方入口页与答题页也必须能打开，否则卡片不可点。
        assertEquals(workPage, HomeworkPage.detailTarget(workPage))
        assertEquals(answerPage, HomeworkPage.detailTarget(answerPage))
        val byWorkId = workPage.replace("taskrefId", "workId")
        assertEquals(byWorkId, HomeworkPage.detailTarget(byWorkId))
        val trailingSlash = workPage.replace("/task-work?", "/task-work/?")
        assertEquals(trailingSlash, HomeworkPage.detailTarget(trailingSlash))
        listOf(null, "", HomeworkPage.entry, base, "$base?workId=", "$first&workId=duplicate",
            "$first#fragment", first.replace("https:", "http:"),
            first.replace("mooc1.chaoxing.com", "mooc1.chaoxing.com.example.test"),
            first.replace("mooc1.chaoxing.com", "viewer@mooc1.chaoxing.com"),
            first.replace("mooc1.chaoxing.com", "mooc1.chaoxing.com:8443"),
            first.replace("mtaskmsgspecial", "login"),
            // 作业列表页本身不是详情页，不能当详情打开。
            "https://mooc1.chaoxing.com/work/task-list?courseId=20&classId=10",
            "https://mooc1.chaoxing.com/work/phone/task-work",
        ).forEach { assertNull(HomeworkPage.detailTarget(it)) }
    }

    @Test fun targetsUseOpaqueIdsAndOnlyTheExactLiveSnapshot() {
        val tasks = listOf(first, "", workPage).mapIndexed { index, url ->
            HomeworkTask("fixture-$index", "course", "Course", "Same title", url = url,
                mobileDetailUrl = url.takeIf { index == 2 })
        }
        val account = "synthetic-account"
        val snapshot = ChaoxingApi.Snapshot(1, tasks)
        val cache = HomeworkCache.from(account, snapshot)
        val details = HomeworkDetails.from(account, cache, snapshot.copy(tasks = tasks.reversed()))
        val targets = details.targetsFor(cache)
        assertNull(targets[cache.tasks[0].reminderId])
        assertNull(targets[cache.tasks[1].reminderId])
        // 官方入口页（/work/phone/task-work）也要映射成可点的详情目标。
        assertEquals(workPage, targets[cache.tasks[2].reminderId])
        assertTrue(details.targetsFor(HomeworkCache.decode(cache.encode())).isEmpty())
        assertTrue(details.targetsFor(HomeworkCache.from("other-account", snapshot)).isEmpty())
        assertTrue(HomeworkDetails.from("other-account", cache, snapshot).targetsFor(cache).isEmpty())
    }
}
