package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.Notice
import com.example.homeworkreminder.data.NoticeSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NoticeSyncTest {
    private val complete = NoticeSync.Result.Finished(emptyList(), deliveryFailed = false)
    private val sourceFailure = NoticeSync.Result.Finished(listOf("考试"), deliveryFailed = false)

    @Test fun courseActivitiesAndExamsAreEnabledByDefault() {
        // 考试是独立接口（/exam-ans/...），现在也默认开启；其他通知仍关着。
        assertEquals(
            listOf("activity", "exam"),
            noticeSources.filter { it.enabled }.map { it.id },
        )
        assertTrue(Fixture(noticeSources).sync.hasEphemeralSources)
    }

    @Test fun disabledSourcesDoNotRequestPages() = runBlocking {
        val fixture = Fixture(noticeSources.filterNot { it.enabled })
        assertFalse(fixture.sync.hasEnabledSources)
        val api = ChaoxingApi(load = { error("Disabled sources must not use HTTP") })
        assertEquals(complete, fixture.refresh(api))
        assertTrue(fixture.saved.isEmpty())
    }

    @Test fun firstSyncDeliversAtMostThreeStableIdsAndLaterOnlyNewOnes() = runBlocking {
        // 这一组只验证「首轮限 3 条、之后只发新的、被跳过的不丢」，
        // 与页面格式无关，所以直接用列表源，不再依赖考试页的 HTML 形状。
        var rows = listOf(
            notice("101", "第一次考试"),
            notice(null, "待确认考试"),
            notice("103", "历史考试甲"),
            notice("104", "历史考试乙"),
            notice("105", "历史考试丙"),
        )
        val fixture = Fixture(listOf(RowsSource { rows }))
        val api = api { _, _ -> page() }

        assertEquals(complete, fixture.refresh(api))
        val firstDelivery = listOf("第一次考试", "历史考试甲", "历史考试乙")
        assertEquals(firstDelivery, fixture.posted.map { it.notice.title })
        assertEquals(listOf(3), fixture.deliverySizes)
        assertEquals(100L, fixture.snapshot()!!.syncedAtMillis)
        val inbox = fixture.sync.restore("甲")
        assertEquals(listOf("第一次考试", "待确认考试", "历史考试甲", "历史考试乙", "历史考试丙"),
            inbox.map { it.notice.title })
        assertEquals("数据库原理", inbox.first().notice.course)
        assertEquals("开始时间：2026-12-18 09:00", inbox.first().notice.timeLabel)
        assertFalse(inbox[1].notice.hasStableId)
        assertTrue(fixture.sync.markRead("甲", inbox.first()) { true })

        fixture.now = 200
        rows = listOf(
            notice("101", "第一次考试"),
            notice("102", "第二次考试"),
            notice(null, "待确认考试"),
            notice(null, "另一条无编号考试"),
            notice("105", "历史考试丙"),
        )
        assertEquals(complete, fixture.refresh(api))
        // 首轮只发 3 条，剩余的「历史考试丙」必须留到下一轮补发，不能被静默吐掉。
        assertEquals(firstDelivery + "第二次考试" + "历史考试丙", fixture.posted.map { it.notice.title })
        assertEquals(200L, fixture.snapshot()!!.syncedAtMillis)
        val restored = fixture.sync.restore("甲")
        assertTrue(restored.first().isRead)
        assertFalse(restored[1].isRead)
        assertEquals(5, restored.size)
        assertEquals(complete, fixture.refresh(api))
        assertEquals(5, fixture.posted.size)

        rows = emptyList()
        assertEquals(complete, fixture.refresh(api))
        assertTrue(fixture.sync.restore("甲").isEmpty())
        rows = listOf(notice("101", "第一次考试"), notice("102", "第二次考试"), notice(null, "待确认考试"))
        assertEquals(complete, fixture.refresh(api))
        assertEquals(5, fixture.posted.size)
        assertTrue(fixture.sync.restore("甲").first().isRead)
    }

    @Test fun skippedHistoryIsRedeliveredOnLaterSyncsAndNeverRepeats() = runBlocking {
        // 首投上限只过滤「一次弹多少」，不能让剩下的历史条目永久丢失。
        val fixture = Fixture()
        val rows = (1..5).map { row("20$it", "历史活动$it") }
        val api = api { _, _ -> page(*rows.toTypedArray()) }

        assertEquals(complete, fixture.refresh(api))
        assertEquals(3, fixture.posted.size)
        assertEquals(complete, fixture.refresh(api))
        // 数据没变，第二轮必须把剩下的 2 条补上。
        assertEquals(5, fixture.posted.size)
        assertEquals(listOf(3, 2), fixture.deliverySizes)
        // 补完了就不该再弹。
        assertEquals(complete, fixture.refresh(api))
        assertEquals(5, fixture.posted.size)
    }

    @Test fun deliveryFailureRollsBackSeenKeysSoNextSyncRetries() = runBlocking {
        val fixture = Fixture()
        val rows = (1..2).map { row("30$it", "待投递$it") }
        val api = api { _, _ -> page(*rows.toTypedArray()) }
        fixture.failDelivery = true

        assertEquals(
            NoticeSync.Result.Finished(emptyList(), deliveryFailed = true),
            fixture.refresh(api),
        )
        // 收件箱已经存下了，但通知键不能被当成「发过了」。
        assertEquals(2, fixture.sync.restore("甲").size)
        assertTrue(fixture.snapshot()!!.seenKeys.isEmpty())
        assertTrue(fixture.posted.isEmpty())

        fixture.failDelivery = false
        assertEquals(complete, fixture.refresh(api))
        assertEquals(listOf("待投递1", "待投递2"), fixture.posted.map { it.notice.title })
    }

    @Test fun sourceFailurePreservesCompleteSnapshot() = runBlocking {
        // 分页细节属于页面解析（TaskListPageTest 覆盖），这里只验证同步层：
        // 来源报错时不能把上一份完整快照覆盖成空。
        var rows = listOf(notice("100", "已缓存考试"))
        var fail = false
        val fixture = Fixture(listOf(RowsSource { if (fail) throw IOException("offline") else rows }))
        val api = api { _, _ -> page() }
        assertEquals(complete, fixture.refresh(api))
        val baseline = fixture.saved.toMap()
        fixture.now = 300

        fail = true
        assertEquals(sourceFailure, fixture.refresh(api))
        assertEquals(baseline, fixture.saved)
        assertEquals(listOf("已缓存考试"), fixture.posted.map { it.notice.title })

        fail = false
        rows = listOf(notice("101", "新考试"), notice("100", "已缓存考试"))
        assertEquals(complete, fixture.refresh(api))
        assertEquals(300L, fixture.snapshot()!!.syncedAtMillis)
        assertEquals(listOf("新考试", "已缓存考试"), fixture.sync.restore("甲").map { it.notice.title })
        assertEquals(listOf("已缓存考试", "新考试"), fixture.posted.map { it.notice.title })
    }

    @Test fun equalIdsInDifferentClassesDoNotCollide() = runBlocking {
        val fixture = Fixture()
        val api = api(twoClasses = true) { clazz, _ -> page(row("101", "考试 $clazz")) }
        assertEquals(complete, fixture.refresh(api))
        val notices = fixture.sync.restore("甲")
        assertEquals(2, notices.map { it.notice.key }.toSet().size)
        assertTrue(fixture.sync.markRead("甲", notices.first()) { true })
        fixture.account = "乙"
        assertTrue(fixture.sync.restore("乙").isEmpty())
        assertEquals(complete, fixture.refresh(api))
        assertFalse(fixture.sync.restore("乙").first().isRead)
        assertTrue(fixture.sync.restore("甲").first().isRead)
        val keys = notices.map { it.notice.key }
        assertEquals(keys + keys, fixture.posted.map { it.notice.key })
    }

    @Test fun sourceBaselinesAndReadStateAreIndependent() = runBlocking {
        val exam = row("100", "期中考试")
        val general = object : NoticeSource {
            override val id = "test-general"
            override val name = "其他通知"
            override val enabled = true
            var items: List<Notice>? = null
            override suspend fun fetch(api: ChaoxingApi): List<Notice> = items ?: throw UnrecognizedPage()
        }
        val fixture = Fixture(listOf(ExamNoticeSource(enabled = true), general))
        val api = api { _, _ -> page(exam) }
        assertEquals(NoticeSync.Result.Finished(listOf("其他通知"), false), fixture.refresh(api))
        val savedExam = fixture.sync.restore("甲").single()
        assertTrue(fixture.sync.markRead("甲", savedExam) { true })

        general.items = listOf(savedExam.notice.copy(title = "调课通知"))
        assertEquals(complete, fixture.refresh(api))
        val entries = fixture.sync.restore("甲")
        assertEquals(listOf(true, false), entries.map { it.isRead })
        assertEquals(listOf("期中考试", "调课通知"), fixture.posted.map { it.notice.title })
    }

    @Test fun lateResultFromSwitchedAccountDoesNotWriteOrNotify() = runBlocking {
        val fixture = Fixture()
        assertEquals(complete, fixture.refresh(api { _, _ -> page(row("100", "原考试")) }))
        val baseline = fixture.saved.toMap()
        val requested = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val oldApi = api { _, _ ->
            requested.complete(Unit)
            release.await()
            page(row("101", "不能写入的考试"))
        }
        val oldSync = async { fixture.refresh(oldApi) }
        requested.await()
        fixture.account = "乙"
        release.complete(Unit)
        assertEquals(NoticeSync.Result.SessionChanged, oldSync.await())
        assertEquals(baseline, fixture.saved)
        assertEquals(listOf("原考试"), fixture.posted.map { it.notice.title })
        assertTrue(fixture.sync.restore("乙").isEmpty())
    }

    @Test fun concurrentRefreshGetsBusyWithoutHttpAndReadDuringFetchIsRetained() = runBlocking {
        val fixture = Fixture()
        val old = row("100", "原考试")
        assertEquals(complete, fixture.refresh(api { _, _ -> page(old) }))
        val entry = fixture.sync.restore("甲").single()
        val requested = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val heldApi = api { _, _ ->
            requested.complete(Unit)
            release.await()
            page(old, row("101", "新考试"))
        }
        val active = async { fixture.refresh(heldApi) }
        requested.await()
        val duplicateApi = ChaoxingApi(load = { error("Concurrent refresh must not use HTTP") })
        assertEquals(NoticeSync.Result.AlreadyRunning, fixture.refresh(duplicateApi))
        assertTrue(fixture.sync.markRead("甲", entry) { true })
        release.complete(Unit)
        assertEquals(complete, active.await())
        assertTrue(fixture.sync.restore("甲").first().isRead)
        assertEquals(listOf("原考试", "新考试"), fixture.posted.map { it.notice.title })
    }

    @Test fun storageFailureDoesNotConsumeNewIdsOrDispatchNotifications() = runBlocking {
        val fixture = Fixture()
        assertEquals(complete, fixture.refresh(api { _, _ -> page(row("100", "原考试")) }))
        val baseline = fixture.saved.toMap()
        val next = api { _, _ -> page(row("101", "新考试")) }
        fixture.rejectSave = true
        assertEquals(sourceFailure, fixture.refresh(next))
        assertEquals(baseline, fixture.saved)
        assertEquals(listOf("原考试"), fixture.posted.map { it.notice.title })

        fixture.rejectSave = false
        assertEquals(complete, fixture.refresh(next))
        assertEquals(listOf("原考试", "新考试"), fixture.posted.map { it.notice.title })
    }

    @Test fun newEntriesFromDifferentSourcesReachDeliveryTogether() = runBlocking {
        val general = object : NoticeSource {
            override val id = "test-general"
            override val name = "其他通知"
            override val enabled = true
            var items = listOf(Notice("first", "原通知", "课程", null, true))
            override suspend fun fetch(api: ChaoxingApi) = items
        }
        val fixture = Fixture(listOf(ExamNoticeSource(enabled = true), general))
        val oldExam = row("100", "原考试")
        assertEquals(complete, fixture.refresh(api { _, _ -> page(oldExam) }))
        general.items += Notice("second", "新通知", "课程", null, true)
        assertEquals(complete, fixture.refresh(api { _, _ -> page(oldExam, row("101", "新考试")) }))
        assertEquals(listOf(2, 2), fixture.deliverySizes)
        assertEquals(listOf("原考试", "原通知", "新考试", "新通知"), fixture.posted.map { it.notice.title })
    }

    @Test fun alreadyEndedNoticesStillReachTheNotificationBar() = runBlocking {
        // 签到只有几分钟窗口，同步采到时往往已经结束。按「已结束就不弹」处理，
        // 等于短时活动永远收不到提醒——用户要的是「有新通知就发」，结束与否只影响文案。
        val ended = object : NoticeSource {
            override val id = "test-ended"
            override val name = "课程通知"
            override val enabled = true
            override suspend fun fetch(api: ChaoxingApi) = listOf(
                Notice("sign", "二维码签到", "马克思主义基本原理", "12-11 11:31", true,
                    endTimeMillis = 50L, expired = true),
            )
        }
        val fixture = Fixture(listOf(ended))
        assertEquals(complete, fixture.refresh(api { _, _ -> page() }))
        assertEquals(listOf("二维码签到"), fixture.posted.map { it.notice.title })
        assertTrue(fixture.posted.single().notice.expired)
        // 再同步一次不能重复弹。
        assertEquals(complete, fixture.refresh(api { _, _ -> page() }))
        assertEquals(listOf("二维码签到"), fixture.posted.map { it.notice.title })
    }

    @Test fun markAllReadClearsEverySourceAndSurvivesRefresh() = runBlocking {
        val general = object : NoticeSource {
            override val id = "test-general"
            override val name = "其他通知"
            override val enabled = true
            override suspend fun fetch(api: ChaoxingApi) = listOf(Notice("first", "原通知", "课程", null, true))
        }
        val fixture = Fixture(listOf(ExamNoticeSource(enabled = true), general))
        val exam = row("100", "原考试")
        assertEquals(complete, fixture.refresh(api { _, _ -> page(exam) }))
        assertEquals(2, fixture.sync.restore("甲").count { !it.isRead })

        assertTrue(fixture.sync.markAllRead("甲") { true })
        assertTrue(fixture.sync.restore("甲").all { it.isRead })
        // 一键清红点之后，下一次同步不能把已读状态又抹掉。
        assertEquals(complete, fixture.refresh(api { _, _ -> page(exam) }))
        assertTrue(fixture.sync.restore("甲").all { it.isRead })
    }

    @Test fun partialFetchDoesNotDropOtherCourses() = runBlocking {
        // 抓取是逐门课进行的，某几门课失败时拿到的只是部分结果；
        // 这种结果不能把其余课程的通知从收件箱里抹掉。
        val partial = object : NoticeSource {
            override val id = "test-partial"
            override val name = "课程通知"
            override val enabled = true
            var items = listOf(Notice("a", "甲课通知", "甲课", null, true))
            var complete = true
            override suspend fun fetch(api: ChaoxingApi) = items
            override suspend fun fetchWithCompleteness(api: ChaoxingApi) = NoticeFetch(items, complete)
        }
        val fixture = Fixture(listOf(partial))
        assertEquals(complete, fixture.refresh(api { _, _ -> page() }))
        partial.items += Notice("b", "乙课通知", "乙课", null, true)
        assertEquals(complete, fixture.refresh(api { _, _ -> page() }))
        assertEquals(2, fixture.sync.restore("甲").size)

        // 只返回一条，另一门课这次没抓到：乙课那条必须留着。
        partial.items = listOf(Notice("a", "甲课通知", "甲课", null, true))
        partial.complete = false
        assertEquals(complete, fixture.refresh(api { _, _ -> page() }))
        assertEquals(listOf("甲课通知", "乙课通知"), fixture.sync.restore("甲").map { it.notice.title })

        // 完整抓取时仍然以本次结果为准：真被老师删掉的活动要消失。
        partial.complete = true
        assertEquals(complete, fixture.refresh(api { _, _ -> page() }))
        assertEquals(listOf("甲课通知"), fixture.sync.restore("甲").map { it.notice.title })
    }

    @Test fun markAllReadStopsWhenSessionChanges() = runBlocking {
        val fixture = Fixture()
        assertEquals(complete, fixture.refresh(api { _, _ -> page(row("100", "原考试")) }))
        assertFalse(fixture.sync.markAllRead("甲") { false })
        assertTrue(fixture.sync.restore("甲").any { !it.isRead })
    }

    private class Fixture(sources: List<NoticeSource> = listOf(ExamNoticeSource(enabled = true))) {
        var account = "甲"
        var now = 100L
        var rejectSave = false
        var failDelivery = false
        val saved = mutableMapOf<Pair<String, String>, String>()
        val posted = mutableListOf<InboxNotice>()
        val deliverySizes = mutableListOf<Int>()
        val sync = NoticeSync(
            sources,
            load = { owner, source -> NoticeSnapshot.decode(saved[owner to source]) },
            save = { owner, source, snapshot, current ->
                if (!current() || rejectSave) false
                else {
                    saved[owner to source] = snapshot.encode()
                    true
                }
            },
            deliver = { owner, notices, current ->
                assertTrue(current())
                assertEquals(HomeworkCache.ownerKey(account), owner)
                if (failDelivery) throw IOException("通知发送失败")
                deliverySizes += notices.size
                posted += notices
            },
            nowMillis = { now },
        )

        suspend fun refresh(api: ChaoxingApi): NoticeSync.Result {
            val owner = account
            return sync.refresh(owner, api) { account == owner }
        }

        fun snapshot(): NoticeSnapshot? =
            NoticeSnapshot.decode(saved[HomeworkCache.ownerKey(account) to "exam"])
    }

    /** 不经过页面、直接给定结果的来源，用于只关心同步层行为的用例。 */
    private class RowsSource(private val rows: suspend () -> List<Notice>) : NoticeSource {
        override val id = "exam"
        override val name = "考试"
        override val enabled = true
        override suspend fun fetch(api: ChaoxingApi) = rows()
        override suspend fun fetchWithCompleteness(api: ChaoxingApi) = NoticeFetch(rows())
    }

    private fun notice(id: String?, title: String) = Notice(
        key = "exam:1:${id ?: title}",
        title = title,
        course = "数据库原理",
        timeLabel = "开始时间：2026-12-18 09:00",
        hasStableId = id != null,
        isExam = true,
        courseId = "1",
    )

    private fun api(twoClasses: Boolean = false, response: suspend (String, Int) -> String) =
        ChaoxingApi(load = { url ->
            when (url.encodedPath) {
                COURSE_LIST_URL.encodedPath -> {
                    val second = if (twoClasses) course("21", "数据库原理二班") else ""
                    "<ul>${course("11", "数据库原理")}$second</ul>"
                }
                WORK_LIST_URL.encodedPath -> response(
                    requireNotNull(url.queryParameter("classId")),
                    url.queryParameter("pageNum")?.toInt() ?: 1,
                )
                // 考试走独立接口，页面形状一致，同一份 response 两边都能用。
                EXAM_LIST_URL.encodedPath -> response(
                    requireNotNull(url.queryParameter("classId")),
                    1,
                )
                else -> error("Unexpected request path: ${url.encodedPath}")
            }
        })

    private fun course(classId: String, name: String) =
        """<li courseid="1" clazzid="$classId"><p class="courseName">$name</p></li>"""

    private fun row(id: String?, title: String, type: String? = "exam"): String {
        val idAttribute = id?.let { """data1="$it"""" }.orEmpty()
        val typeAttribute = type?.let { """taskType="$it"""" }.orEmpty()
        // 真实考试行的稳定编号藏在 data 链接的 taskrefId 里，解析器按它去重。
        val dataAttribute = id?.let {
            """data="https://mooc1.chaoxing.com/exam-ans/android/mtaskmsgspecial?taskrefId=$it&type=exam"""
        }.orEmpty()
        return """<li onclick="goTask(this);" $dataAttribute $idAttribute $typeAttribute>
            <p>$title</p><span>开始时间：2026-12-18 09:00</span></li>"""
    }

    private fun page(vararg rows: String, totalPages: Int = 1) =
        if (rows.isEmpty()) {
            // 考试页用「暂无考试」表达空态，没有这个标记会被当成页面没读出来。
            """<input id="totalPage" value="$totalPages"><div>暂无考试</div>"""
        } else {
            """<input id="totalPage" value="$totalPages"><ul>${rows.joinToString("")}</ul>"""
        }
}
