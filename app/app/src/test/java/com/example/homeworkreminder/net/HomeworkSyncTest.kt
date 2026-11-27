package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.ui.remainingTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZonedDateTime

/**
 * 课程与作业都来自官方页面：courselisthead「我学的课」的课程片段 + work/task-list 作业页。
 * 下面的 HTML 是按真实结构手写的脱敏合成页，不含任何真实账号、课程或作业内容。
 */
class HomeworkSyncTest {
    private val courses = """<ul id="courseList"><li courseid="20" clazzid="10">""" +
        """<dl><dt class="courseName">合成课程</dt><dd></dd></dl></li></ul>"""

    /** 固定时钟：2026-12-31 08:00（北京时间），让剩余时间与详情日期可复算。 */
    private val now = ZonedDateTime.parse("2026-12-31T08:00:00+08:00").toInstant().toEpochMilli()

    private fun row(id: Int, status: String, title: String = "同名作业", remaining: String = "剩余1天2小时") =
        """<li data="https://mooc1.chaoxing.com/mooc-ans/android/mtaskmsgspecial?taskrefId=$id&amp;clazzId=10" """ +
            """data1="$id" onclick="goTask(this);"><div><p>$title</p><span>$status</span>""" +
            (if (remaining.isEmpty()) "" else """<span class="fr">$remaining</span>""") + "</div></li>"

    private fun page(vararg rows: String, totalPage: Int = 1, empty: String? = null) =
        """<html><body><input type="hidden" id="pageNum" value="1"><input type="hidden" id="totalPage" value="$totalPage">""" +
            """<ul class="nav">${rows.joinToString("")}</ul>""" + (empty?.let { """<p class="empty">$it</p>""" } ?: "") + "</body></html>"

    private fun continuation(vararg rows: String) = """<html><body><ul class="nav">${rows.joinToString("")}</ul></body></html>"""

    private val course = Course("20", "10", "合成课程")

    @Test
    fun syncKeepsDistinctUnsubmittedTasksAndSortsByDeadline() = runBlocking {
        val requestedDetails = mutableListOf<String?>()
        val api = fixtureApi(now) { url ->
            when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> {
                    assertEquals("20", url.queryParameter("courseId"))
                    assertEquals("10", url.queryParameter("classId"))
                    page(row(1, "未交"), row(2, "待批阅"), row(3, "已完成"), row(4, "已过期"), row(5, "未交"))
                }
                "/mooc-ans/android/mtaskmsgspecial" -> {
                    val id = url.queryParameter("taskrefId")
                    requestedDetails += id
                    if (id == "1") "开始时间：12-31 08:00 截止时间：2027-01-02 10:00"
                    else "开始时间：12-31 08:00 截止时间：01-01 10:00"
                }
                else -> error("Unexpected path " + url.encodedPath)
            }
        }
        val result = api.fetch()
        // 只为未交作业读取详情，其余状态不产生详情请求。
        assertEquals(listOf("1", "5"), requestedDetails)
        assertEquals(1, result.courses)
        assertEquals(listOf("2027-01-01 10:00", "2027-01-02 10:00"), result.tasks.map { HtmlParsers.formatTime(it.deadline) })
        assertEquals(listOf("WORK|20|10|5", "WORK|20|10|1"), result.tasks.map { it.key })
    }

    @Test
    fun readsEveryDeclaredPageAndMergesRows() = runBlocking {
        val pages = mutableListOf<String?>()
        val api = fixtureApi(now) { url ->
            when {
                url.encodedPath == "/mooc-ans/course/phone/courselistdata" -> courses
                url.encodedPath == "/work/task-list" -> {
                    pages += url.queryParameter("pageNum")
                    when (url.queryParameter("pageNum")) {
                        null -> page(row(1, "未交"), row(2, "已完成"), totalPage = 2)
                        "2" -> continuation(row(3, "已完成"), row(4, "已完成"))
                        else -> error("Unexpected page")
                    }
                }
                else -> error("Unexpected path")
            }
        }
        val rows = api.fetchWorkList(course)
        assertEquals(listOf(null, "2"), pages)
        assertEquals(4, rows.size)
        assertEquals(1, rows.count { it.isTodo })
    }

    @Test
    fun repeatedContinuationPageIsRejectedAsIncomplete() = runBlocking {
        val api = fixtureApi(now) { url -> when {
            url.encodedPath == "/mooc-ans/course/phone/courselistdata" -> courses
            url.encodedPath == "/work/task-list" && url.queryParameter("pageNum") == null ->
                page(row(1, "未交"), row(2, "已完成"), totalPage = 2)
            // 声明有两页，但续页重发了第一页：不能当成读完。
            url.encodedPath == "/work/task-list" -> continuation(row(1, "未交"), row(2, "已完成"))
            else -> error("Unexpected path")
        } }
        val failure = runCatching { api.fetchWorkList(course) }.exceptionOrNull() as UnrecognizedWorkList
        assertEquals(SyncDiagnostic.Reason.Category.LIST_INCOMPLETE, failure.reason)
    }

    @Test
    fun relativeCountdownNeverBecomesAnAbsoluteDeadline() = runBlocking {
        val early = ZonedDateTime.parse("2026-06-01T00:00:00+08:00").toInstant().toEpochMilli()
        val api = fixtureApi(early) { url ->
            when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "未交", remaining = "剩余2天"), totalPage = 1)
                "/mooc-ans/android/mtaskmsgspecial" -> "截止时间：01-01 10:00"
                else -> error("Unexpected path")
            }
        }
        val task = api.fetch().tasks.single()
        // 详情页只给出月日，与列表倒计时相差 200 多天 → 年份不可确认，既不猜年份也不生成精确提醒。
        assertEquals(0L, task.deadline)
        assertEquals("01-01 10:00（年份未知）", task.deadlineText)
    }

    @Test
    fun recognizesEmptyListOnlyFromTheOfficialEmptyState() {
        assertEquals(
            emptyList<Any>(),
            HtmlParsers.parseTaskListPage(
                page(totalPage = 1, empty = "暂无作业"), "20", "10", "合成课程", "https://mooc1.chaoxing.com/work/task-list",
            ).tasks,
        )
        val rejected = assertThrows(UnrecognizedWorkList::class.java) {
            HtmlParsers.parseTaskListPage(
                "<html><body><p>暂无作业</p></body></html>", "20", "10", "合成课程", "https://mooc1.chaoxing.com/work/task-list",
            )
        }
        assertEquals(SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER, rejected.reason)
    }

    @Test
    fun errorShellAndContinuationNeverOverwriteTheLastCompleteResult() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val pages = listOf(
            "<main><p>没有权限</p><ul class=\"nav\">${row(1, "未交")}</ul></main>",
            "<main><p>系统繁忙</p><ul class=\"nav\">${row(1, "未交")}</ul></main>",
            "<main aria-busy=\"true\"><p>加载中</p></main>",
            // 有行但没有 #totalPage：无法证明读完了。
            "<html><body><ul class=\"nav\">${row(1, "未交")}</ul></body></html>",
            // 未知的续页协议。
            page(row(1, "未交")) + "<a rel=\"next\" href=\"?page=2\">下一页</a>",
            page(row(1, "未交"), totalPage = 2) + "<a rel=\"next\" href=\"?page=2\">下一页</a>",
            // 行缺少可信链接。
            page("""<li onclick="goTask(this);"><div><p>损坏</p><span>未交</span></div></li>"""),
        )
        for (body in pages) {
            val api = fixtureApi(now) { url -> if (url.encodedPath == "/mooc-ans/course/phone/courselistdata") courses else body }
            val result = storage.open().refresh("local-test-account", { true }, api::fetch)
            assertTrue("page #${pages.indexOf(body) + 1} should not be complete", result is HomeworkSync.Result.Partial)
            assertEquals(original, storage.encoded)
            assertEquals(HomeworkCache.decode(original), storage.open().restore("local-test-account"))
            assertEquals(1, storage.writes)
        }
    }

    @Test
    fun conflictingStatusesForOneTaskDoNotPublishAnUnsubmittedResult() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val api = fixtureApi(now) { url -> when (url.encodedPath) {
            "/mooc-ans/course/phone/courselistdata" -> courses
            "/work/task-list" -> page(row(1, "未交") + row(1, "已完成"))
            else -> "截止时间：不限"
        } }
        assertTrue(storage.open().refresh("local-test-account", { true }, api::fetch) is HomeworkSync.Result.Partial)
        assertEquals(original, storage.encoded)
        assertEquals(1, storage.writes)
    }

    @Test
    fun detailWithAnAccessOrErrorMarkerCannotBecomeAnUnknownDeadline() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        for (body in listOf("<main>无权限</main>", "<main>系统繁忙</main>", "<main aria-busy='true'></main>")) {
            val api = fixtureApi(now) { url -> when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "未交"))
                else -> body
            } }
            val result = storage.open().refresh("local-test-account", { true }, api::fetch)
            assertTrue(result is HomeworkSync.Result.Partial)
            assertEquals(original, storage.encoded)
        }
    }

    @Test
    fun doesNotRequestUntrustedDetailLinks() = runBlocking {
        val api = fixtureApi(now) { url ->
            when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(
                    """<li data="https://chaoxing.com.example.test/entry" onclick="goTask(this);"><div><p>课后练习</p><span>未交</span></div></li>""",
                )
                else -> error("Unexpected request")
            }
        }
        val failure = runCatching { api.fetch() }.exceptionOrNull() as PartialSync
        assertEquals(SyncDiagnostic.Reason.Category.LIST_IDENTITY, failure.diagnostic.reason)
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
        val missingClass = """<li courseid="20"><dl><dt class="courseName">合成课程</dt></dl></li>"""
        assertThrows(UnrecognizedPage::class.java) { parseCourseList(missingClass) }
        assertEquals(listOf(Course("20", "10", "合成课程")), parseCourseList(courses))
        assertThrows(LoginRequired::class.java) { parseCourseList("<ul><li><p>请登录</p></li></ul>") }
        assertThrows(UnrecognizedPage::class.java) { parseCourseList("   ") }
        assertThrows(UnrecognizedPage::class.java) { parseCourseList("<ul><li>没有课程条目</li></ul>") }
    }

    @Test
    fun successfulSyncWithNoUnsubmittedWorkSavesAnEmptyResult() = runBlocking {
        val storage = TestCache()
        val api = fixtureApi(now) { url ->
            when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "已完成", remaining = ""))
                else -> error("Unexpected request")
            }
        }
        val result = storage.open().refresh("local-test-account", { true }, api::fetch)
        val success = result as HomeworkSync.Result.Success
        assertEquals(1, success.cache.courses)
        assertEquals(emptyList<HomeworkCache.Entry>(), storage.open().restore("local-test-account")?.tasks)
    }

    @Test
    fun unrecognizedCourseResponseDoesNotReplaceCompleteCache() = runBlocking {
        val storage = seededCache()
        val before = storage.encoded
        val api = ChaoxingApi({ "<main>课程结构未知</main>" }, { now })
        assertEquals(
            HomeworkSync.Result.Failure.UNRECOGNIZED,
            storage.open().refresh("local-test-account", { true }, api::fetch),
        )
        assertEquals(before, storage.encoded)
        assertEquals(1, storage.writes)
    }

    @Test
    fun expiredLoginLeavesLastSuccessUnchanged() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val api = fixtureApi(now) { """{"result":0,"msg":"请登录"}""" }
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
            "</ul>",
            """<li courseid="21" clazzid="11"><dl><dt class="courseName">第二门课</dt><dd></dd></dl></li></ul>""",
        )
        val requestedCourses = mutableListOf<String?>()
        val api = fixtureApi(now) { url ->
            if (url.encodedPath == "/mooc-ans/course/phone/courselistdata") twoCourses else {
                val course = url.queryParameter("courseId")
                requestedCourses += course
                if (course == "20") page(totalPage = 1, empty = "暂无作业") else "<html>不匹配的测试页面</html>"
            }
        }
        val result = storage.open().refresh("local-test-account", { true }, api::fetch) as HomeworkSync.Result.Partial
        assertEquals(
            SyncDiagnostic(SyncDiagnostic.Stage.WORK_LIST, 2, 2, SyncDiagnostic.Reason.Category.LIST_CONTAINER),
            result.diagnostic,
        )
        assertEquals("第 2/2 门课：作业列表：找不到列表容器 · 数量未确认 [LIST_CONTAINER]", result.diagnostic.displayText())
        assertEquals(listOf("20", "21"), requestedCourses)
        assertEquals(original, storage.encoded)
        assertEquals(1, storage.writes)
    }

    @Test
    fun failingDetailReportsItsIndexAndHttpStatusWithoutSaving() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val api = fixtureApi(now) { url ->
            when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "未交"), row(2, "未交"))
                "/mooc-ans/android/mtaskmsgspecial" -> if (url.queryParameter("taskrefId") == "1") {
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
        val api = fixtureApi(now) { url ->
            if (url.encodedPath == "/mooc-ans/course/phone/courselistdata") courses
            else throw SocketTimeoutException("不应出现的模拟错误内容")
        }
        val storage = TestCache()
        val result = storage.open().refresh("local-test-account", { true }, api::fetch) as HomeworkSync.Result.Partial
        assertEquals("第 1/1 门课：作业列表：网络超时 · 数量未确认 [TIMEOUT]", result.diagnostic.displayText())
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
        val api = fixtureApi(now) { throw UnknownHostException() }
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
        val sync = HomeworkSync({ HomeworkCache.decode(storage.encoded) }) { _, _ -> false }
        assertEquals(
            HomeworkSync.Result.Failure.STORAGE,
            sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, emptyList()) },
        )
        assertEquals(original, storage.encoded)
        assertEquals("课后练习", sync.restore("local-test-account")?.tasks?.single()?.title)
    }

    @Test
    fun identityChangingAtStorageBoundaryPreventsLatePublication() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        var current = true
        val sync = HomeworkSync({ HomeworkCache.decode(storage.encoded) }) { cache, stillCurrent ->
            current = false
            if (!stillCurrent()) false else {
                storage.encoded = cache.encode()
                true
            }
        }
        assertEquals(
            HomeworkSync.Result.Failure.SESSION_CHANGED,
            sync.refresh("local-test-account", { current }) { ChaoxingApi.Snapshot(1, emptyList()) },
        )
        assertEquals(original, storage.encoded)
        assertNull(sync.restore("new-fixture-account"))
    }

    @Test
    fun cancellationDuringDetailReadPreservesLastCompleteResult() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val reachedDetail = CompletableDeferred<Unit>()
        val finishDetail = CompletableDeferred<String>()
        val api = fixtureApi(now) { url -> when (url.encodedPath) {
            "/mooc-ans/course/phone/courselistdata" -> courses
            "/work/task-list" -> page(row(1, "未交"))
            "/mooc-ans/android/mtaskmsgspecial" -> {
                reachedDetail.complete(Unit)
                try { finishDetail.await() } catch (_: CancellationException) { "截止时间：不限" }
            }
            else -> error("Unexpected request")
        } }
        val sync = launch { storage.open().refresh("local-test-account", { true }, api::fetch) }
        reachedDetail.await()
        sync.cancelAndJoin()
        assertTrue(sync.isCancelled)
        assertEquals(original, storage.encoded)
        assertEquals(1, storage.writes)
    }

    @Test
    fun crossCourseSyncCollectsEveryCourseAndKeepsSameTitlesSeparate() = runBlocking {
        val twoCourses = courses.replace(
            "</ul>",
            """<li courseid="21" clazzid="11"><dl><dt class="courseName">第二门课</dt><dd></dd></dl></li></ul>""",
        )
        val requested = mutableListOf<String?>()
        val api = fixtureApi(now) { url ->
            when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> twoCourses
                "/work/task-list" -> when (url.queryParameter("courseId")) {
                    "20" -> page(row(1, "未交"), row(2, "已完成", remaining = ""))
                    "21" -> page(row(7, "未交"), row(8, "未交", title = "另一项"))
                    else -> error("Unexpected course")
                }
                "/mooc-ans/android/mtaskmsgspecial" -> {
                    requested += url.queryParameter("taskrefId")
                    "截止时间：01-01 10:00"
                }
                else -> error("Unexpected path")
            }
        }
        val snapshot = api.fetch()
        assertEquals(2, snapshot.courses)
        // 只为未交作业取详情，已完成的那条不产生请求。
        assertEquals(listOf("1", "7", "8"), requested)
        assertEquals(3, snapshot.tasks.size)
        val sameTitle = snapshot.tasks.filter { it.title == "同名作业" }
        assertEquals(setOf("WORK|20|10|1", "WORK|21|11|7"), sameTitle.map { it.key }.toSet())
        assertEquals(setOf("合成课程", "第二门课"), sameTitle.map { it.courseName }.toSet())
        assertEquals(setOf("2027-01-01 10:00"), snapshot.tasks.map { HtmlParsers.formatTime(it.deadline) }.toSet())
    }

    @Test
    fun emptyContinuationPageNeverCountsAsACompleteList() = runBlocking {
        val api = fixtureApi(now) { url -> when {
            url.encodedPath == "/mooc-ans/course/phone/courselistdata" -> courses
            url.encodedPath == "/work/task-list" && url.queryParameter("pageNum") == null ->
                page(row(1, "未交"), totalPage = 2)
            url.encodedPath == "/work/task-list" -> continuation()
            else -> error("Unexpected path")
        } }
        val failure = runCatching { api.fetchWorkList(course) }.exceptionOrNull() as UnrecognizedWorkList
        assertEquals(SyncDiagnostic.Reason.Category.LIST_CONTAINER, failure.reason)
    }

    @Test
    fun accessShellOnAContinuationPageKeepsTheLastCompleteResult() = runBlocking {
        val storage = seededCache()
        val original = storage.encoded
        val api = fixtureApi(now) { url -> when {
            url.encodedPath == "/mooc-ans/course/phone/courselistdata" -> courses
            url.encodedPath == "/work/task-list" && url.queryParameter("pageNum") == null ->
                page(row(1, "未交"), totalPage = 2)
            url.encodedPath == "/work/task-list" ->
                """<html><body><input type="password"><p>请登录</p></body></html>"""
            else -> error("Unexpected path")
        } }
        val result = storage.open().refresh("local-test-account", { true }, api::fetch) as HomeworkSync.Result.Partial
        assertEquals(SyncDiagnostic.Stage.WORK_LIST, result.diagnostic.stage)
        assertEquals(SyncDiagnostic.Reason.Category.LIST_ACCESS_MARKER, result.diagnostic.reason)
        assertEquals(original, storage.encoded)
        assertEquals(1, storage.writes)
    }

    @Test
    fun listCountdownStaysVisibleWhenTheDetailPageHasNoDeadline() = runBlocking {
        val api = fixtureApi(now) { url -> when (url.encodedPath) {
            "/mooc-ans/course/phone/courselistdata" -> courses
            "/work/task-list" -> page(row(1, "未交"))
            "/mooc-ans/android/mtaskmsgspecial" -> "开始时间：未知"
            else -> error("Unexpected path")
        } }
        val task = api.fetch().tasks.single()
        // 详情页没有截止日期时保留列表原文，不把倒计时换算成绝对时间。
        assertEquals(0L, task.deadline)
        assertEquals("剩余1天2小时", task.deadlineText)
    }

    @Test
    fun successfulSyncRecordsWhenItWasComplete() = runBlocking {
        val api = fixtureApi(now) { url -> when (url.encodedPath) {
            "/mooc-ans/course/phone/courselistdata" -> courses
            "/work/task-list" -> page(totalPage = 1, empty = "暂无作业")
            else -> error("Unexpected path")
        } }
        val snapshot = api.fetch()
        assertEquals(now, snapshot.syncedAtMillis)
        val storage = TestCache()
        val success = storage.open().refresh("local-test-account", { true }) { snapshot } as HomeworkSync.Result.Success
        assertEquals(now, success.cache.syncedAtMillis)
        assertEquals(now, storage.open().restore("local-test-account")?.syncedAtMillis)
    }

    private class TestCache {
        var encoded: String? = null
        var writes = 0
        fun open() = HomeworkSync({ HomeworkCache.decode(encoded) }) { cache, stillCurrent ->
            if (!stillCurrent()) false else {
                encoded = cache.encode()
                writes++
                true
            }
        }
    }

    private suspend fun seededCache() = TestCache().also { storage ->
        val api = fixtureApi(now) { url ->
            when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "未交", title = "课后练习"))
                "/mooc-ans/android/mtaskmsgspecial" -> "截止时间：2027-01-02 10:00"
                else -> error("Unexpected request")
            }
        }
        storage.open().refresh("local-test-account", { true }, api::fetch)
    }
}

internal fun fixtureApi(now: Long = 1_790_000_000_000L, load: suspend (okhttp3.HttpUrl) -> String) =
    ChaoxingApi(load, { now })
