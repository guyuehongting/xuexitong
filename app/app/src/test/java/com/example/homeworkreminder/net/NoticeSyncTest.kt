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

    @Test fun shippedSourcesAreDisabledAndDoNotRequestPages() = runBlocking {
        val fixture = Fixture(noticeSources)
        assertFalse(fixture.sync.hasEnabledSources)
        val api = ChaoxingApi(load = { error("Disabled sources must not use HTTP") })
        assertEquals(complete, fixture.refresh(api))
        assertTrue(fixture.saved.isEmpty())
    }

    @Test fun firstSyncBuildsBaselineAndOnlyNewStableIdsNotifyOnce() = runBlocking {
        val fixture = Fixture()
        val old = row("101", "第一次考试")
        val new = row("102", "第二次考试")
        val missingId = row(null, "待确认考试")
        val work = row("102", "普通作业", type = "work")
        var response = page(old, missingId, work)
        val api = api { _, _ -> response }

        assertEquals(complete, fixture.refresh(api))
        assertTrue(fixture.posted.isEmpty())
        assertEquals(100L, fixture.snapshot()!!.syncedAtMillis)
        val inbox = fixture.sync.restore("甲")
        assertEquals(listOf("第一次考试", "待确认考试"), inbox.map { it.notice.title })
        assertEquals("数据库原理", inbox.first().notice.course)
        assertEquals("开始时间：2026-12-18 09:00", inbox.first().notice.timeLabel)
        assertFalse(inbox.last().notice.hasStableId)
        assertTrue(fixture.sync.markRead("甲", inbox.first()) { true })

        fixture.now = 200
        response = page(old, new, missingId, work, row(null, "另一条无编号考试"))
        assertEquals(complete, fixture.refresh(api))
        assertEquals(listOf("第二次考试"), fixture.posted.map { it.notice.title })
        assertEquals(200L, fixture.snapshot()!!.syncedAtMillis)
        val restored = fixture.sync.restore("甲")
        assertTrue(restored.first().isRead)
        assertFalse(restored[1].isRead)
        assertEquals(4, restored.size)
        assertEquals(complete, fixture.refresh(api))
        assertEquals(1, fixture.posted.size)

        response = page(work)
        assertEquals(complete, fixture.refresh(api))
        assertTrue(fixture.sync.restore("甲").isEmpty())
        response = page(old, new, missingId, work)
        assertEquals(complete, fixture.refresh(api))
        assertEquals(1, fixture.posted.size)
        assertTrue(fixture.sync.restore("甲").first().isRead)
    }

    @Test fun partialHttpResponseOrChangedStructurePreservesCompleteSnapshot() = runBlocking {
        val fixture = Fixture()
        val old = row("100", "已缓存考试")
        val new = row("101", "新考试")
        val work = row("001", "普通作业", type = "work")
        assertEquals(complete, fixture.refresh(api { _, _ -> page(old) }))
        val baseline = fixture.saved.toMap()
        fixture.now = 300

        val unavailable = api { _, number ->
            if (number == 1) page(new, totalPages = 2) else throw IOException("offline")
        }
        assertEquals(sourceFailure, fixture.refresh(unavailable))
        assertEquals(baseline, fixture.saved)
        val changed = api { _, _ -> page(row("100", "已缓存考试", type = null), work) }
        assertEquals(sourceFailure, fixture.refresh(changed))
        assertEquals(baseline, fixture.saved)
        val ambiguousEmpty = api { _, _ -> """<div class="empty">暂无作业</div>""" }
        assertEquals(sourceFailure, fixture.refresh(ambiguousEmpty))
        assertEquals(baseline, fixture.saved)
        val repeatedPage = api { _, _ -> page(new, totalPages = 2) }
        assertEquals(sourceFailure, fixture.refresh(repeatedPage))
        assertEquals(baseline, fixture.saved)
        assertTrue(fixture.posted.isEmpty())

        val recovered = api { _, number -> if (number == 1) page(new, totalPages = 2) else old }
        assertEquals(complete, fixture.refresh(recovered))
        assertEquals(300L, fixture.snapshot()!!.syncedAtMillis)
        assertEquals(listOf("新考试", "已缓存考试"), fixture.sync.restore("甲").map { it.notice.title })
        assertEquals(listOf("新考试"), fixture.posted.map { it.notice.title })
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
        assertTrue(fixture.posted.isEmpty())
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
        assertTrue(fixture.posted.isEmpty())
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
        assertTrue(fixture.posted.isEmpty())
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
        assertEquals(listOf("新考试"), fixture.posted.map { it.notice.title })
    }

    @Test fun storageFailureDoesNotConsumeNewIdsOrDispatchNotifications() = runBlocking {
        val fixture = Fixture()
        assertEquals(complete, fixture.refresh(api { _, _ -> page(row("100", "原考试")) }))
        val baseline = fixture.saved.toMap()
        val next = api { _, _ -> page(row("101", "新考试")) }
        fixture.rejectSave = true
        assertEquals(sourceFailure, fixture.refresh(next))
        assertEquals(baseline, fixture.saved)
        assertTrue(fixture.posted.isEmpty())

        fixture.rejectSave = false
        assertEquals(complete, fixture.refresh(next))
        assertEquals(listOf("新考试"), fixture.posted.map { it.notice.title })
    }

    private class Fixture(sources: List<NoticeSource> = listOf(ExamNoticeSource(enabled = true))) {
        var account = "甲"
        var now = 100L
        var rejectSave = false
        val saved = mutableMapOf<Pair<String, String>, String>()
        val posted = mutableListOf<InboxNotice>()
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
                else -> error("Unexpected request path: ${url.encodedPath}")
            }
        })

    private fun course(classId: String, name: String) =
        """<li courseid="1" clazzid="$classId"><p class="courseName">$name</p></li>"""

    private fun row(id: String?, title: String, type: String? = "exam"): String {
        val idAttribute = id?.let { """data1="$it"""" }.orEmpty()
        val typeAttribute = type?.let { """taskType="$it"""" }.orEmpty()
        return """<li onclick="goTask(this);" $idAttribute $typeAttribute>
            <p>$title</p><span>开始时间：2026-12-18 09:00</span></li>"""
    }

    private fun page(vararg rows: String, totalPages: Int = 1) =
        """<input id="totalPage" value="$totalPages"><ul>${rows.joinToString("")}</ul>"""
}
