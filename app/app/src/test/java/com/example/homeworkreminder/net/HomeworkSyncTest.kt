package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.HomeworkTask
import com.example.homeworkreminder.reminder.ReminderJob
import com.example.homeworkreminder.reminder.ReminderPlanner
import com.example.homeworkreminder.reminder.ReminderSettings
import com.example.homeworkreminder.ui.HomeworkSection
import com.example.homeworkreminder.ui.partitionHomework
import com.example.homeworkreminder.ui.remainingTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDateTime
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

    @Test
    fun detailRecoveryReadsOnlyTargetCourseAndReturnsNullForMissingTask() = runBlocking {
        val requested = mutableListOf<String?>()
        val api = fixtureApi(now) { url ->
            if (url == COURSE_LIST_URL) courses + """<li courseid="21" clazzid="11"></li>"""
            else {
                assertEquals(WORK_LIST_URL.encodedPath, url.encodedPath)
                requested += url.queryParameter("courseId")
                page(row(1, "未交").replace("</div>",
                    """<a href="/work/phone/task-work?courseId=20&amp;classId=10&amp;taskrefId=1">详情</a></div>"""))
            }
        }
        val cached = HomeworkCache.from("owner", ChaoxingApi.Snapshot(2,
            listOf(HomeworkTask("WORK|20|10|1", "20", "课程", "作业")))).tasks.single()
        assertNull(cached.workId)
        assertTrue(api.recoverHomeworkDetail("owner", cached)?.mobileDetailUrl?.contains("taskrefId=1") == true)
        assertNull(api.recoverHomeworkDetail("owner", cached.copy(reminderId = "missing")))
        assertEquals(listOf("20", "20"), requested)
    }

    @Test
    fun rateLimitedWorkListFallsBackToSerialForRemainingCourses() = runBlocking {
        val firstPair = CompletableDeferred<Unit>()
        val requests = mutableListOf<String>()
        val api = fixtureApi(now) { url ->
            if (url == COURSE_LIST_URL) (20..23).joinToString("") { """<li courseid="$it" clazzid="10"></li>""" }
            else {
                val courseId = url.queryParameter("courseId")!!
                requests += courseId
                when {
                    requests.size == 1 -> {
                        firstPair.await()
                        throw HttpStatusFailure(429)
                    }
                    requests.size == 2 -> {
                        firstPair.complete(Unit)
                        awaitCancellation()
                    }
                    else -> page(row(1, "已过期"))
                }
            }
        }
        val progress = mutableListOf<Int>()
        val result = withTimeout(5_000) { api.fetch { if (it.stage == SyncDiagnostic.Stage.WORK_LIST) progress += it.index } }
        assertEquals(listOf("20", "21", "20", "21", "22", "23"), requests)
        assertEquals(listOf(1, 2, 1, 2, 3, 4), progress)
        assertEquals(4, result.tasks.size)
    }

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
                    page(row(1, "未交"), row(2, "待批阅"), row(3, "已完成"),
                        row(4, "已过期", remaining = "截止时间：2026-12-30 08:00"), row(5, "未交"))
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
        assertEquals(listOf("1", "5"), requestedDetails.sortedBy { it })
        assertEquals(1, result.courses)
        val pending = result.tasks.filter { it.isTodo }
        assertEquals(listOf("2027-01-01 10:00", "2027-01-02 10:00"), pending.map { HtmlParsers.formatTime(it.deadline) })
        assertEquals(listOf("WORK|20|10|5", "WORK|20|10|1"), pending.map { it.key })
        val expired = result.tasks.single { !it.isTodo }
        assertEquals("EXPIRED", expired.status)
        assertEquals(now - 86_400_000, expired.deadline)
        assertEquals("截止时间：2026-12-30 08:00", expired.deadlineText)
    }

    @Test
    fun readsEachDistinctPendingDetailEvenWithAListDeadlineAndMobileLink() = runBlocking {
        fun withMobileLink(id: Int, remaining: String) = row(id, "未交", remaining = remaining).replace(
            "</div>",
            """<a href="/work/phone/task-work?courseId=20&amp;classId=10&amp;taskrefId=$id">详情</a></div>""",
        )
        val complete = withMobileLink(1, "截止时间：2027-01-02 10:00")
        val needsDeadline = withMobileLink(2, "剩余1天2小时")
        val answer = "https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?courseId=20&classId=10&workId=1&enc=fixture"
        val details = mutableListOf<String?>()
        val api = fixtureApi(now) { url -> when (url.encodedPath) {
            "/mooc-ans/course/phone/courselistdata" -> courses
            "/work/task-list" -> if (url.queryParameter("pageNum") == null) {
                page(complete, needsDeadline, totalPage = 2)
            } else continuation(needsDeadline, row(3, "已完成"))
            "/work/phone/task-work" -> {
                val id = url.queryParameter("taskrefId")
                details += id
                if (id == "1") """开始时间：未知 <a href="$answer">继续答题</a>"""
                else "截止时间：2027-01-01 10:00"
            }
            else -> error("Unexpected path " + url.encodedPath)
        } }
        val snapshot = api.fetch()
        assertEquals(listOf("1", "2"), details.sortedBy { it })
        assertEquals(listOf("2027-01-01 10:00", "2027-01-02 10:00"),
            snapshot.tasks.map { HtmlParsers.formatTime(it.deadline) })
        assertTrue(snapshot.tasks.all { it.mobileDetailUrl != null })
        assertEquals(answer, snapshot.tasks.single { it.key == "WORK|20|10|1" }.answerUrl)
    }

    @Test
    fun twoDetailsCanOverlapAndAFreeWorkerStartsTheNextItem() = runBlocking {
        withTimeout(5_000) {
            val started = Channel<String>(Channel.UNLIMITED)
            val release = (1..3).associate { it.toString() to CompletableDeferred<Unit>() }
            val api = fixtureApi(now) { url -> when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "未交"), row(2, "未交"), row(3, "未交"))
                else -> {
                    val id = requireNotNull(url.queryParameter("taskrefId"))
                    started.send(id)
                    release.getValue(id).await()
                    "截止时间：2027-01-02 10:00"
                }
            } }
            val sync = async { api.fetch() }
            assertEquals(setOf("1", "2"), setOf(started.receive(), started.receive()))
            assertTrue(started.tryReceive().isFailure)
            release.getValue("2").complete(Unit)
            assertEquals("3", started.receive())
            release.getValue("1").complete(Unit)
            release.getValue("3").complete(Unit)
            assertEquals(3, sync.await().tasks.size)
        }
    }

    @Test
    fun throttlingStopsPendingDetailsAndKeepsTheLastCompleteCache() = runBlocking {
        withTimeout(5_000) {
            val account = "local-test-account"
            val storage = seededCache()
            val original = storage.encoded
            val siblingStarted = CompletableDeferred<Unit>()
            val siblingStopped = CompletableDeferred<Unit>()
            val api = fixtureApi(now) { url -> when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "未交"), row(2, "未交"), row(3, "未交"))
                else -> when (url.queryParameter("taskrefId")) {
                    "1" -> {
                        siblingStarted.await()
                        throw HttpStatusFailure(429)
                    }
                    "2" -> try {
                        siblingStarted.complete(Unit)
                        awaitCancellation()
                    } finally {
                        siblingStopped.complete(Unit)
                    }
                    else -> error("Queued details must stop after HTTP 429")
                }
            } }
            val result = storage.open().refresh(account, { true }, api::fetch) as HomeworkSync.Result.Partial
            assertEquals(SyncDiagnostic.Reason.HttpStatus(429), result.diagnostic.reason)
            assertTrue(siblingStopped.isCompleted)
            assertEquals(original, storage.encoded)
            assertEquals(1, storage.writes)
        }
    }

    @Test
    fun siteExpiredMovesToClosedWhileOmittedPendingSurvives() = runBlocking {
        val account = "local-test-account"
        val sync = TestCache().open()
        fun task(key: String, status: String, deadline: Long) =
            com.example.homeworkreminder.data.HomeworkTask(key, "20", "course", key, status, deadline = deadline)
        suspend fun refresh(time: Long, vararg rows: com.example.homeworkreminder.data.HomeworkTask) =
            (sync.refresh(account, { true }) { ChaoxingApi.Snapshot(1, rows.toList(), time) }
                as HomeworkSync.Result.Success).cache.tasks
        val day = 86_400_000L
        refresh(now, task("A", "TODO", now), task("B", "TODO", 0))
        val expiredA = task("A", "EXPIRED", 0)
        val expiredUnknown = task("unknown", "EXPIRED", 0)
        val next = refresh(now + day, expiredA, expiredUnknown)
        val sections = com.example.homeworkreminder.ui.partitionHomework(next, now + day)
        assertEquals(listOf("B"), sections.getValue(com.example.homeworkreminder.ui.HomeworkSection.PENDING).map { it.title })
        assertEquals(listOf("A", "unknown"),
            sections.getValue(com.example.homeworkreminder.ui.HomeworkSection.CLOSED).map { it.title })
        assertEquals(now, next.single { it.title == "A" }.deadline)
        assertEquals(0L, next.single { it.title == "unknown" }.deadline)
        assertEquals(setOf("B", "unknown"), refresh(now + 8 * day, expiredA, expiredUnknown).map { it.title }.toSet())
        val observedAgain = refresh(now + 9 * day, expiredA.copy(deadline = now), expiredUnknown)
        assertEquals(setOf("B", "unknown"), observedAgain.map { it.title }.toSet())
    }

    @Test
    fun siteExpiredWithoutKnownDeadlineIsClosed() {
        assertEquals(com.example.homeworkreminder.ui.HomeworkSection.CLOSED,
            com.example.homeworkreminder.ui.homeworkSectionOf(com.example.homeworkreminder.ui.EXPIRED_UNSUBMITTED, 0, now))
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
    fun relativeCountdownDoesNotGuessYearOfConflictingDetail() = runBlocking {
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
        // 不为冲突的月日猜年份，改用列表倒计时的估算值与原文。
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
        // 单个详情读不出来（无权限/系统繁忙/未就绪）只跳过该项：不编造截止时间，也不拖垮整次同步。
        val storage = seededCache()
        val original = storage.encoded
        for (body in listOf("<main>无权限</main>", "<main>系统繁忙</main>", "<main aria-busy='true'></main>")) {
            val api = fixtureApi(now) { url -> when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "未交", remaining = "剩余2天2小时"), row(2, "未交"))
                else -> body
            } }
            val result = storage.open().refresh("local-test-account", { true }, api::fetch)
            val success = result as HomeworkSync.Result.Success
            val byId = success.cache.tasks.associateBy { it.reminderId }
            val previous = byId.getValue(HomeworkCache.reminderKey("local-test-account", "WORK|20|10|1"))
            val discovered = byId.getValue(HomeworkCache.reminderKey("local-test-account", "WORK|20|10|2"))
            assertEquals("2027-01-02 10:00", HtmlParsers.formatTime(previous.deadline))
            assertEquals(0L, discovered.deadline)
            assertTrue(storage.encoded != original)
        }
    }

    @Test
    fun failedDetailsKeepOnlyOldDeadlinesCompatibleWithTheNewCountdown() = runBlocking {
        val sync = TestCache().open()
        val account = "local-test-account"
        val hour = 3_600_000L
        val compatibleDeadline = now + 26 * hour + hour / 2
        val oldDeadlines = listOf(now - hour, now + 29 * hour, compatibleDeadline)
        val oldTasks = oldDeadlines.mapIndexed { index, deadline ->
            HomeworkTask("WORK|20|10|${index + 1}", "20", "合成课程", "作业 ${index + 1}", "TODO",
                deadline = deadline, deadlineText = HtmlParsers.formatTime(deadline))
        }
        val oldSync = sync.refresh(account, { true }) { ChaoxingApi.Snapshot(1, oldTasks, now - 2 * hour) }
        assertTrue(oldSync is HomeworkSync.Result.Success)

        val api = fixtureApi(now) { url -> when (url.encodedPath) {
            "/mooc-ans/course/phone/courselistdata" -> courses
            "/work/task-list" -> page(*(1..3).map { row(it, "未交", title = "作业 $it") }.toTypedArray())
            "/mooc-ans/android/mtaskmsgspecial" -> throw HttpStatusFailure(503)
            else -> error("Unexpected path")
        } }
        val result = sync.refresh(account, { true }, api::fetch) as HomeworkSync.Result.Success
        val entries = result.cache.tasks.sortedBy { it.title }
        assertEquals(listOf(0L, 0L, compatibleDeadline), entries.map { it.deadline })
        assertEquals(listOf("剩余1天2小时", "剩余1天2小时"), entries.take(2).map { it.deadlineText })
        assertEquals(mapOf(HomeworkSection.PENDING to entries), partitionHomework(entries, now))

        val jobs = entries.map { ReminderJob(requireNotNull(it.reminderId), it.courseName, it.title, it.deadline) }
        val plan = ReminderPlanner { now }.reconcile(ReminderSettings(enabled = true, offsets = listOf(60)), jobs)
        assertEquals(listOf(entries.last().reminderId), plan.schedule.map { it.key.jobId })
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
    }

    @Test
    fun yearlessDeadlineWithoutCountdownFallsBackToThePast() {
        // 学习通不再给「剩余…」= 它认为已截止；此时把 11-17 推成明年会变成「还有 341 天」。
        val now = LocalDateTime.of(2026, 12, 11, 17, 0).atZone(PLATFORM_ZONE).toInstant().toEpochMilli()
        val past = HtmlParsers.parseWorkDetail("开始时间：11-10 10:18 截止时间：11-17 11:18", nowMillis = now)
        assertEquals(LocalDateTime.of(2026, 11, 17, 11, 18).atZone(PLATFORM_ZONE).toInstant().toEpochMilli(), past.deadline)
        assertEquals("", past.deadlineText)
        // 今年还没到的月日也不推到明年：没有倒计时就没有「未来」的依据。
        val earlier = HtmlParsers.parseWorkDetail("截止时间：01-02 09:30", nowMillis = now)
        assertEquals(LocalDateTime.of(2026, 1, 2, 9, 30).atZone(PLATFORM_ZONE).toInstant().toEpochMilli(), earlier.deadline)
    }

    @Test
    fun countdownStillDecidesTheYearWhenPresent() {
        // 有倒计时时必须继续按「未来」定年，不能被反向推断覆盖。
        val now = LocalDateTime.of(2026, 12, 11, 17, 0).atZone(PLATFORM_ZONE).toInstant().toEpochMilli()
        val detail = HtmlParsers.parseWorkDetail(
            "截止时间：12-31 23:55",
            nowMillis = now,
            remainingMillis = 20L * 24 * 3_600_000,
        )
        assertEquals(LocalDateTime.of(2026, 12, 31, 23, 55).atZone(PLATFORM_ZONE).toInstant().toEpochMilli(), detail.deadline)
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
    fun successfulSyncWithOnlyClosedSubmittedWorkSavesAnEmptyResult() = runBlocking {
        val storage = TestCache()
        val api = fixtureApi(now) { url ->
            when (url.encodedPath) {
                "/mooc-ans/course/phone/courselistdata" -> courses
                "/work/task-list" -> page(row(1, "已完成", remaining = ""))
                "/mooc-ans/android/mtaskmsgspecial" -> "截止时间：2026-12-30 10:00"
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
    fun failingDetailIsSkippedInsteadOfDiscardingTheWholeSync() = runBlocking {
        // 详情 503 只丢掉那一项：其余作业照常发布，被跳过项保留列表页信息。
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
        val success = storage.open().refresh("local-test-account", { true }, api::fetch) as HomeworkSync.Result.Success
        val deadlines = success.cache.tasks.map { it.deadline }
        assertTrue(success.cache.tasks.size == 2)
        // 读到详情的那项拿到截止时间，被跳过的那项保持未知。
        assertTrue(deadlines.count { it > 0 } == 1)
        assertTrue(deadlines.count { it == 0L } == 1)
        assertTrue(storage.encoded != original)
        assertEquals(2, storage.writes)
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
        // 缓存字段白名单：只允许最小标识集，不得出现页面 URL、query 或正文。
        assertEquals(
            setOf("title", "courseName", "deadline", "deadlineText", "reminderId", "courseId", "status", "remainingMillis"),
            entry.keys
        )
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
    fun newRefreshIsRejectedDuringAnActiveAttemptAndAllowedAfterCancellation() = runBlocking {
        withTimeout(5_000) {
            val storage = seededCache()
            val account = "local-test-account"
            val sync = storage.open()
            val started = CompletableDeferred<Unit>()
            val active = launch {
                sync.refresh(account, { true }) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
            started.await()
            assertEquals(HomeworkSync.Result.Failure.ALREADY_RUNNING, sync.refresh(account, { true }) {
                error("Duplicate refresh must not request data")
            })
            active.cancelAndJoin()
            assertEquals(1, storage.writes)
            assertTrue(sync.refresh(account, { true }) { ChaoxingApi.Snapshot(1, emptyList(), now) }
                is HomeworkSync.Result.Success)
            assertEquals(2, storage.writes)
        }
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
                    "截止时间：2027-01-01 10:00"
                }
                else -> error("Unexpected path")
            }
        }
        val snapshot = api.fetch()
        assertEquals(2, snapshot.courses)
        assertEquals(listOf("1", "7", "8"), requested.sortedBy { it })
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
        // 详情未提供截止日期时估算时间，但仍展示列表原文。
        assertEquals(0L, task.deadline)
        assertEquals("剩余1天2小时", task.deadlineText)
    }

    @Test
    fun submittedRowsNeverRequestDetails() = runBlocking {
        val api = fixtureApi(now) { url -> when (url.encodedPath) {
            "/mooc-ans/course/phone/courselistdata" -> courses
            "/work/task-list" -> page(row(1, "已提交", remaining = "剩余18天"), row(2, "已完成", remaining = ""))
            else -> error("Submitted rows must not request details")
        } }
        assertTrue(api.fetch().tasks.isEmpty())
    }

    @Test
    fun refreshMergesLocalMarksAndPrunesExpiredOnes() = runBlocking {
        val storage = TestCache()
        val account = "local-test-account"
        fun mark(key: String, deadline: Long) = com.example.homeworkreminder.data.SubmittedMark(
            HomeworkCache.reminderKey(account, key), key, "课程", deadline, "", now,
        )
        val marks = mutableListOf(mark("active", now + 1000), mark("unknown", 0),
            mark("recent", now - 8L * 86_400_000), mark("stale", now - 184L * 86_400_000))
        val sync = HomeworkSync({ HomeworkCache.decode(storage.encoded) }, { marks.toList() }, { _, ids ->
            marks.removeAll { it.reminderId in ids }
            true
        }) { cache, _ -> storage.encoded = cache.encode(); true }
        val task = com.example.homeworkreminder.data.HomeworkTask("active", "20", "课程", "active", "TODO")
        val result = sync.refresh(account, { true }) { ChaoxingApi.Snapshot(1, listOf(task), now) }
            as HomeworkSync.Result.Success
        assertEquals(listOf("active", "unknown", "recent"), result.cache.tasks.map { it.title })
        assertEquals(listOf("SUBMITTED", "SUBMITTED", "EXPIRED"), result.cache.tasks.map { it.status })
        assertEquals(listOf("active", "unknown", "recent"), marks.map { it.title })
    }

    @Test
    fun omittedPendingSurviveUntilEightDaysOverdue() = runBlocking {
        val sync = TestCache().open()
        val account = "local-test-account"
        fun task(key: String, deadline: Long) =
            com.example.homeworkreminder.data.HomeworkTask(key, "20", "course", key, "TODO", deadline = deadline)
        val tasks = listOf(task("one", now), task("two", now), task("unknown", 0))
        suspend fun refresh(rows: List<com.example.homeworkreminder.data.HomeworkTask>, time: Long) =
            (sync.refresh(account, { true }) { ChaoxingApi.Snapshot(1, rows, time) }
                as HomeworkSync.Result.Success).cache.tasks.map { it.title }
        assertEquals(3, refresh(tasks, now).size)
        val retained = refresh(tasks.take(2), now)
        assertEquals(3, retained.size)
        assertEquals(setOf("one", "two", "unknown"), retained.toSet())
        assertEquals(listOf("unknown"), refresh(emptyList(), now + 8L * 86_400_000))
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

    @Test
    fun refreshDropsUnmarkedHistoryAndPrunesOutOfWindowRows() = runBlocking {
        val storage = TestCache()
        val account = "local-test-account"
        fun task(key: String, status: String, deadline: Long) =
            com.example.homeworkreminder.data.HomeworkTask(key, "20", "课程", key, status, deadline = deadline)
        suspend fun refresh(vararg tasks: com.example.homeworkreminder.data.HomeworkTask) =
            storage.open().refresh(account, { true }) { ChaoxingApi.Snapshot(1, tasks.toList(), now) }
        val deadline = now + 1000
        assertTrue(refresh(task("omitted", "GRADED", deadline), task("downgraded", "SUBMITTED", deadline))
            is HomeworkSync.Result.Success)
        assertTrue(refresh(task("downgraded", "TODO", 0), task("far", "TODO", now + 184L * 86_400_000),
            task("stale", "EXPIRED", now - 8L * 86_400_000)) is HomeworkSync.Result.Success)
        val saved = storage.open().restore(account)!!.tasks.associateBy { it.title }
        assertEquals(setOf("downgraded"), saved.keys)
        assertEquals("TODO", saved.getValue("downgraded").status)
        assertEquals(0L, saved.getValue("downgraded").deadline)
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

    @Test
    fun firstSyncReportsAtMostThreeNewTasks() = runBlocking {
        val storage = TestCache()
        val sync = storage.open()
        val tasks = (1..5).map { index ->
            HomeworkTask("WORK|20|10|$index", "20", "合成课程", "作业 $index", "TODO",
                deadline = now + index * 3_600_000L)
        }
        val result = sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, tasks) }
        assertTrue(result is HomeworkSync.Result.Success)
        // 装好应用第一次同步不该一次弹一屏。
        assertEquals(3, (result as HomeworkSync.Result.Success).newTasks.size)
    }

    @Test
    fun onlyNewlyDiscoveredHomeworkIsReported() = runBlocking {
        val storage = TestCache()
        val sync = storage.open()
        val first = HomeworkTask("WORK|20|10|1", "20", "合成课程", "作业 1", "TODO", deadline = now + 3_600_000L)
        val second = HomeworkTask("WORK|20|10|2", "20", "合成课程", "作业 2", "TODO", deadline = now + 7_200_000L)
        sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, listOf(first)) }
        val again = sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, listOf(first)) }
        assertEquals(0, (again as HomeworkSync.Result.Success).newTasks.size)
        val grown = sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, listOf(first, second)) }
        assertEquals(listOf("作业 2"), (grown as HomeworkSync.Result.Success).newTasks.map { it.title })
    }

    @Test
    fun alreadySubmittedHomeworkIsNotAnnouncedAsNew() = runBlocking {
        val storage = TestCache()
        val sync = storage.open()
        val done = HomeworkTask("WORK|20|10|1", "20", "合成课程", "作业 1", "SUBMITTED", deadline = now + 3_600_000L)
        sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, emptyList()) }
        val result = sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, listOf(done)) }
        assertEquals(0, (result as HomeworkSync.Result.Success).newTasks.size)
    }

    @Test
    fun alreadyExpiredHomeworkIsNotAnnouncedAsNew() = runBlocking {
        val storage = TestCache()
        val sync = storage.open()
        val past = HomeworkTask("WORK|20|10|1", "20", "合成课程", "过期作业", "TODO", deadline = now - 24 * 3_600_000L)
        val future = HomeworkTask("WORK|20|10|2", "20", "合成课程", "新作业", "TODO", deadline = now + 3_600_000L)
        val result = sync.refresh("local-test-account", { true }) { ChaoxingApi.Snapshot(1, listOf(past, future), now) }
        // 同步到的旧作业不能被当成刚发的作业弹出来。
        assertEquals(listOf("新作业"), (result as HomeworkSync.Result.Success).newTasks.map { it.title })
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
