package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 合成页面，字段与官方 work/task-list 的结构一致（li[data][onclick=goTask] + p 标题 + span 状态 + span.fr 剩余）。
 * 课程名与作业名均为脱敏占位，不含真实账号、课程或作业内容。
 */
class TaskListPageTest {
    private val base = "https://mooc1.chaoxing.com/work/task-list?courseId=20&classId=10&vx=1"

    private fun row(
        id: Int,
        status: String,
        title: String = "合成作业",
        remaining: String = "剩余2天1小时",
        data: String? = "https://mooc1.chaoxing.com/mooc-ans/android/mtaskmsgspecial?taskrefId=$id&amp;clazzId=10",
    ) = """<li data="${data.orEmpty()}" data1="$id" onclick="goTask(this);"><div><p>$title</p><span>$status</span>""" +
        (if (remaining.isEmpty()) "" else """<span class="fr">$remaining</span>""") + "</div></li>"

    private fun page(
        vararg rows: String,
        totalPage: Int = 1,
        pageNum: Int = 1,
        empty: String? = null,
    ) = """<html><body><input type="hidden" id="pageNum" value="$pageNum">""" +
        """<input type="hidden" id="totalPage" value="$totalPage"><ul class="nav">${rows.joinToString("")}</ul>""" +
        (empty?.let { """<p class="empty">$it</p>""" } ?: "") + "</body></html>"

    private fun parse(html: String) = HtmlParsers.parseTaskListPage(html, "20", "10", "合成课程", base)

    @Test
    fun readsTitlesLinksStatusesAndRemainingCountdown() {
        val result = parse(
            page(
                row(1, "未交"),
                row(2, "待批阅", remaining = ""),
                row(3, "待互评", remaining = ""),
                row(4, "已完成", remaining = ""),
                row(5, "已互评", remaining = ""),
                row(6, "已过期", remaining = ""),
            ),
        )
        assertFalse(result.empty)
        assertEquals(1, result.totalPage)
        assertEquals(1, result.pageNum)
        assertEquals(
            listOf(TaskStatus.TODO, TaskStatus.SUBMITTED, TaskStatus.SUBMITTED, TaskStatus.GRADED, TaskStatus.SUBMITTED, TaskStatus.EXPIRED),
            result.tasks.map { TaskStatus.valueOf(it.status) },
        )
        val first = result.tasks.first()
        assertEquals("WORK|20|10|1", first.key)
        assertEquals("合成作业", first.title)
        assertEquals("mooc1.chaoxing.com", first.url.substringAfter("https://").substringBefore('/'))
        // 列表页只有相对倒计时，绝不能把它伪装成精确截止时间。
        assertEquals(0L, first.deadline)
        assertEquals("剩余2天1小时", first.deadlineText)
        assertEquals((2 * 24 + 1) * 3_600_000L, first.remainingMillis)
        assertEquals(0L, result.tasks[1].remainingMillis)
    }

    @Test
    fun parsesRemainingTextWithoutInventingADeadline() {
        assertEquals(79 * 3_600_000L + 19 * 60_000L, HtmlParsers.parseRemaining("剩余79小时19分钟"))
        assertEquals(30 * 60_000L, HtmlParsers.parseRemaining("剩余 30 分钟"))
        assertEquals(0L, HtmlParsers.parseRemaining("已过期"))
        assertEquals(0L, HtmlParsers.parseRemaining(""))
    }

    @Test
    fun emptyPageIsRecognizedOnlyWithTheEmptyMarker() {
        val empty = parse(page(totalPage = 1, empty = "暂无作业"))
        assertTrue(empty.empty)
        assertEquals(0, empty.tasks.size)

        // 只有「暂无作业」文字、没有空态容器时不能当作已确认的空列表。
        val bare = assertThrows(UnrecognizedWorkList::class.java) { parse("<html><body><p>暂无作业</p></body></html>") }
        assertEquals(SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER, bare.reason)

        // 有空态提示却又有行，属于互相矛盾。
        val mixed = assertThrows(UnrecognizedWorkList::class.java) { parse(page(row(1, "未交"), empty = "暂无作业")) }
        assertEquals(SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER, mixed.reason)
    }

    @Test
    fun rejectsRowsWithoutIdentityTitleOrKnownStatus() {
        val cases = mapOf(
            page(row(1, "未交", data = "")) to SyncDiagnostic.Reason.Category.LIST_ROWS,
            page(row(1, "未交", data = "https://example.org/work")) to SyncDiagnostic.Reason.Category.LIST_IDENTITY,
            page(row(1, "未交", data = "http://mooc1.chaoxing.com/work")) to SyncDiagnostic.Reason.Category.LIST_IDENTITY,
            page(row(1, "未交", title = "")) to SyncDiagnostic.Reason.Category.LIST_TITLE,
            page(row(1, "已退回")) to SyncDiagnostic.Reason.Category.LIST_STATUS,
            // 同一个作业 ID 出现两种状态：不能挑一个当成结果。
            page(row(7, "未交") + row(7, "已完成")) to SyncDiagnostic.Reason.Category.LIST_STATUS_CONFLICT,
        )
        for ((html, expected) in cases) {
            assertEquals(expected, assertThrows(UnrecognizedWorkList::class.java) { parse(html) }.reason)
        }
    }

    @Test
    fun rejectsEmptyBodyLoginAndServerShells() {
        val cases = mapOf(
            "  " to SyncDiagnostic.Reason.Category.LIST_BLANK,
            "<html><body><p>请重新登录</p></body></html>" to SyncDiagnostic.Reason.Category.LIST_ACCESS_MARKER,
            "<html><body><p>系统繁忙</p></body></html>" to SyncDiagnostic.Reason.Category.LIST_ERROR_MARKER,
            "<html><body><main aria-busy=\"true\"><p>加载中</p></main></body></html>" to SyncDiagnostic.Reason.Category.DYNAMIC_SHELL,
            """{"result":0}""" to SyncDiagnostic.Reason.Category.LIST_JSON,
            "<html><body><p>未知页面</p></body></html>" to SyncDiagnostic.Reason.Category.LIST_CONTAINER,
        )
        for ((html, expected) in cases) {
            assertEquals(expected, assertThrows(UnrecognizedWorkList::class.java) { parse(html) }.reason)
        }
    }

    @Test
    fun unknownPaginationProtocolIsRejectedAndKnownMarkersAreReported() {
        val next = assertThrows(UnrecognizedWorkList::class.java) {
            parse(page(row(1, "未交")) + "<a rel=\"next\" href=\"?page=2\">下一页</a>")
        }
        assertEquals(SyncDiagnostic.Reason.Category.LIST_CONTINUATION, next.reason)

        val structures = mutableListOf<SyncDiagnostic.ListStructure>()
        for (total in 1..2) {
            HtmlParsers.parseTaskListPage(page(row(1, "未交"), totalPage = total), "20", "10", "合成课程", base) {
                structures += it
            }
        }
        assertEquals(listOf(
            SyncDiagnostic.ListStructure(goTask = true, rows = 1, continuation = false),
            SyncDiagnostic.ListStructure(goTask = true, rows = 1, continuation = true),
        ), structures)

        // 续页片段没有 #totalPage：解析器不臆造总页数，由调用方核对。
        val continuation = parse("<html><body><ul class=\"nav\">${row(2, "未交")}</ul></body></html>")
        assertEquals(0, continuation.totalPage)
        assertEquals(1, continuation.tasks.size)
    }
}
