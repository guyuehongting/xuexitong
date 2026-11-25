package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.ui.remainingTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZonedDateTime

class HomeworkSyncTest {
    private val courses = """{"result":1,"channelList":[{"content":{"id":"10","course":{"data":[{"id":"20","name":"工程材料"}]}}}]}"""

    private fun row(id: Int, status: Int, title: String = "同名作业") = """
        <dt status="$status" data="/work/phone/task-work?taskrefId=$id"><h3>$title</h3><p>2026-12-25</p></dt>
    """.trimIndent()

    @Test
    fun syncKeepsDistinctUnsubmittedTasksAndSortsByDeadline() = runBlocking {
        val requestedDetails = mutableListOf<String?>()
        val api = ChaoxingApi { url ->
            when (url.encodedPath) {
                "/mycourse/backclazzdata" -> courses
                "/phone/moocAnalysis/workList" -> {
                    assertEquals("20", url.queryParameter("courseId"))
                    assertEquals("10", url.queryParameter("classId"))
                    """<dl class="worksList">${row(1, 1)}${row(2, 3)}${row(3, 4)}${row(4, 2)}${row(5, 1)}</dl>"""
                }
                "/work/phone/task-work" -> {
                    val id = url.queryParameter("taskrefId")
                    requestedDetails += id
                    if (id == "1") "截止时间：2027-01-02 10:00" else "截止时间：01-01 10:00"
                }
                else -> error("Unexpected path")
            }
        }
        val result = api.fetch()
        assertEquals(listOf("1", "5"), requestedDetails)
        assertEquals(1, result.courses)
        assertEquals(listOf("2027-01-01 10:00", "2027-01-02 10:00"), result.tasks.map { HtmlParsers.formatTime(it.deadline) })
        assertEquals(listOf("WORK|20|10|5", "WORK|20|10|1"), result.tasks.map { it.key })
    }

    @Test
    fun distinguishesEmptyListFromUnrecognizedPage() {
        val parse = { body: String -> HtmlParsers.parseWorkList(body, "20", "10", "工程材料") }
        assertEquals(emptyList<Any>(), parse("<dl class='worksList'></dl>"))
        val rejected = mapOf(
            "<html><form>请重新登录</form></html>" to SyncDiagnostic.Reason.Category.LIST_ACCESS_MARKER,
            "<main><p>暂无作业</p></main>" to SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER,
            "<main><p>参数错误</p></main>" to SyncDiagnostic.Reason.Category.LIST_ERROR_MARKER,
            """{"result":0}""" to SyncDiagnostic.Reason.Category.LIST_JSON,
            "  " to SyncDiagnostic.Reason.Category.LIST_BLANK,
            "<dl class='worksList'><dt><h3>作业</h3></dt></dl>" to SyncDiagnostic.Reason.Category.LIST_ROWS,
            "<dl class='worksList'>${row(1, 1, "")}</dl>" to SyncDiagnostic.Reason.Category.LIST_TITLE,
            "<dl class='worksList'>${row(1, 100)}</dl>" to SyncDiagnostic.Reason.Category.LIST_STATUS,
        )
        for ((html, expected) in rejected) {
            assertEquals(expected, assertThrows(UnrecognizedWorkList::class.java) { parse(html) }.reason)
        }
    }

    @Test
    fun doesNotRequestUntrustedDetailLinks() = runBlocking {
        val api = ChaoxingApi { url ->
            when (url.encodedPath) {
                "/mycourse/backclazzdata" -> courses
                "/phone/moocAnalysis/workList" -> """
                    <dl class="worksList"><dt status="1" data="https://chaoxing.com.example.test/entry"><h3>课后练习</h3></dt></dl>
                """.trimIndent()
                else -> error("Unexpected request")
            }
        }
        assertEquals(0L, api.fetch().tasks.single().deadline)
    }

    @Test
    fun missingDeadlineDoesNotUseStartOrPublishTime() {
        val result = HtmlParsers.parseWorkDetail("截止时间：未知 开始时间：2026-12-26 10:00", "2026-12-25")
        assertEquals(0L, result.deadline)
        assertEquals("不限", HtmlParsers.parseWorkDetail("截止时间：长期有效").deadlineText)
        assertEquals("01-02 09:30（年份未知）", HtmlParsers.parseWorkDetail("截止时间：01-02 09:30").deadlineText)
    }

    @Test
    fun resolvesShortDeadlineUsingDetailStartDate() {
        val detail = HtmlParsers.parseWorkDetail("开始时间：2026-12-25 08:00 截止时间：01-02 09:30")
        assertEquals("2027-01-02 09:30", HtmlParsers.formatTime(detail.deadline))
    }

    @Test
    fun invalidOrUnknownTimeIsNotFabricated() {
        assertEquals(0L, HtmlParsers.parseWorkDetail("截止时间：2027-02-30 10:00").deadline)
        assertEquals(0L, HtmlParsers.parseWorkDetail("截止时间：2027-01-01 28:00").deadline)
        val beijing = ZonedDateTime.parse("2027-01-01T10:00:00+08:00").toInstant().toEpochMilli()
        assertEquals(beijing, HtmlParsers.parseWorkDetail("截止时间：2027年1月1日 10：00").deadline)
        assertEquals("剩余 1 小时 1 分钟", remainingTime(beijing, beijing - 3_660_000))
        assertNull(remainingTime(0, beijing))
    }

    @Test
    fun rejectsPartiallyUnrecognizedCourseList() {
        val partial = courses.replace("\"name\":\"工程材料\"}", "\"name\":\"工程材料\"}, {\"name\":\"缺少课程编号\"}")
        assertThrows(UnrecognizedPage::class.java) { parseCourses(partial) }
    }

    @Test
    fun successfulSyncWithNoUnsubmittedWorkSavesAnEmptyResult() = runBlocking {
        val storage = TestCache()
        val api = ChaoxingApi { url ->
            when (url.encodedPath) {
                "/mycourse/backclazzdata" -> courses
                "/phone/moocAnalysis/workList" -> """<dl class="worksList">${row(1, 3)}</dl>"""
                else -> error("Unexpected request")
            }
        }
        val result = storage.open().refresh("local-test-account", { true }, api::fetch)
        val success = result as HomeworkSync.Result.Success
        assertEquals(1, success.cache.courses)
        assertEquals(emptyList<HomeworkCache.Entry>(), storage.open().restore("local-test-account")?.tasks)
    }

    @Test
    fun expiredLoginLeavesLastSuccessUnchanged() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val api = ChaoxingApi { """{"result":0,"msg":"请登录"}""" }
        assertEquals(
            HomeworkSync.Result.Failure.LOGIN_EXPIRED,
            storage.open().refresh("local-test-account", { true }, api::fetch),
        )
        assertEquals(original, storage.encoded)
        assertEquals(1, storage.writes)
    }

    @Test
    fun failingSecondCourseDoesNotReplaceLastCompleteSnapshot() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val twoCourses = courses.replace(
            "\"name\":\"工程材料\"}",
            "\"name\":\"工程材料\"},{\"id\":\"21\",\"name\":\"第二门课\"}",
        )
        val requestedCourses = mutableListOf<String?>()
        val api = ChaoxingApi { url ->
            if (url.encodedPath == "/mycourse/backclazzdata") twoCourses else {
                val course = url.queryParameter("courseId")
                requestedCourses += course
                if (course == "20") "<dl class='worksList'></dl>" else "<html>不匹配的测试页面</html>"
            }
        }
        val result = storage.open().refresh("local-test-account", { true }, api::fetch) as HomeworkSync.Result.Partial
        assertEquals(
            SyncDiagnostic(SyncDiagnostic.Stage.WORK_LIST, 2, 2, SyncDiagnostic.Reason.Category.LIST_CONTAINER),
            result.diagnostic,
        )
        assertEquals("第 2/2 门课：作业列表：找不到列表容器", result.diagnostic.displayText())
        assertEquals(listOf("20", "21"), requestedCourses)
        assertEquals(original, storage.encoded)
        assertEquals(1, storage.writes)
    }

    @Test
    fun failingDetailReportsItsIndexAndHttpStatusWithoutSaving() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val api = ChaoxingApi { url ->
            when (url.encodedPath) {
                "/mycourse/backclazzdata" -> courses
                "/phone/moocAnalysis/workList" -> """<dl class="worksList">${row(1, 1)}${row(2, 1)}</dl>"""
                "/work/phone/task-work" -> if (url.queryParameter("taskrefId") == "1") {
                    "截止时间：2027-01-02 10:00"
                } else throw HttpStatusFailure(503)
                else -> error("Unexpected request")
            }
        }
        val result = storage.open().refresh("local-test-account", { true }, api::fetch) as HomeworkSync.Result.Partial
        assertEquals(
            SyncDiagnostic(SyncDiagnostic.Stage.WORK_DETAIL, 2, 2, SyncDiagnostic.Reason.HttpStatus(503)),
            result.diagnostic,
        )
        assertEquals("第 2/2 项作业：作业详情 HTTP 503", result.diagnostic.displayText())
        assertEquals(original, storage.encoded)
        assertEquals(1, storage.writes)
    }

    @Test
    fun timeoutDiagnosticNeverCopiesExceptionMessage() = runBlocking {
        val api = ChaoxingApi { url ->
            if (url.encodedPath == "/mycourse/backclazzdata") courses
            else throw SocketTimeoutException("不应出现的模拟错误内容")
        }
        val storage = TestCache()
        val result = storage.open().refresh("local-test-account", { true }, api::fetch) as HomeworkSync.Result.Partial
        assertEquals("第 1/1 门课：作业列表：网络超时", result.diagnostic.displayText())
        assertEquals(0, storage.writes)
    }

    @Test
    fun offlineRestartRestoresOnlyTheLastSuccessfulSummary() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val restarted = storage.open()
        assertEquals("课后练习", restarted.restore(null)?.tasks?.single()?.title)
        assertNull(restarted.restore("different-account"))
        val expect = restarted.restore("local-test-account")?.tasks?.single()
        assertEquals("2027-01-02 10:00", expect?.let { HtmlParsers.formatTime(it.deadline) })
        val api = ChaoxingApi { throw UnknownHostException() }
        assertEquals(HomeworkSync.Result.Failure.NETWORK, restarted.refresh("local-test-account", { true }, api::fetch))
        assertEquals(original, storage.encoded)
        assertEquals(1, storage.writes)
        assertEquals(expect, storage.open().restore("local-test-account")?.tasks?.single())
        val json = kotlinx.serialization.json.Json.parseToJsonElement(requireNotNull(storage.encoded))
        val root = json as kotlinx.serialization.json.JsonObject
        val entry = (root.getValue("tasks") as kotlinx.serialization.json.JsonArray).single() as kotlinx.serialization.json.JsonObject
        assertEquals(setOf("title", "courseName", "deadline", "deadlineText", "reminderId"), entry.keys)
        assertTrue(requireNotNull(expect?.reminderId).matches(Regex("[a-f0-9]{64}")))
    }

    @Test
    fun failedSaveIsNotReportedAsSuccessfulEmptySync() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val sync = HomeworkSync({ HomeworkCache.decode(storage.encoded) }) { false }
        assertEquals(
            HomeworkSync.Result.Failure.STORAGE,
            sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, emptyList()) },
        )
        assertEquals(original, storage.encoded)
        assertEquals("课后练习", sync.restore("local-test-account")?.tasks?.single()?.title)
    }

    private class TestCache {
        var encoded: String? = null
        var writes = 0
        fun open() = HomeworkSync({ HomeworkCache.decode(encoded) }) { cache ->
            encoded = cache.encode()
            writes++
            true
        }
    }

    private suspend fun seededCache() = TestCache().also { storage ->
        val api = ChaoxingApi { url ->
            when (url.encodedPath) {
                "/mycourse/backclazzdata" -> courses
                "/phone/moocAnalysis/workList" -> """<dl class="worksList">${row(1, 1, "课后练习")}</dl>"""
                "/work/phone/task-work" -> "截止时间：2027-01-02 10:00"
                else -> error("Unexpected request")
            }
        }
        storage.open().refresh("local-test-account", { true }, api::fetch)
    }

    @Test
    fun distinguishesLoginErrorFromEmptyCourses() {
        assertThrows(LoginRequired::class.java) { parseCourses("""{"result":0,"msg":"请登录"}""") }
        assertThrows(UnrecognizedPage::class.java) { parseCourses("<html></html>") }
        assertEquals(emptyList<Any>(), parseCourses("""{"result":1,"channelList":[]}"""))
    }
}
