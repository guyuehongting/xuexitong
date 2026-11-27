package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkListProbeTest {
    private val course = Course("20", "10", "测试课程")

    private fun row(id: Int, status: String, title: String) =
        """<li data="https://mooc1.chaoxing.com/mooc-ans/android/mtaskmsgspecial?taskrefId=$id&amp;clazzId=10" """ +
            """data1="$id" onclick="goTask(this);"><div><p>$title</p><span>$status</span></div></li>"""

    private fun page(vararg rows: String, totalPage: Int = 1, empty: String? = null) =
        """<html><body><input type="hidden" id="pageNum" value="1"><input type="hidden" id="totalPage" value="$totalPage">""" +
            """<ul class="nav">${rows.joinToString("")}</ul>""" + (empty?.let { """<p class="empty">$it</p>""" } ?: "") + "</body></html>"

    @Test
    fun readsOnlyTheSelectedListAndReportsRedirectWithoutPageContent() = runBlocking {
        var requests = 0
        val result = probeWorkList(course) { redirect, response ->
            fixtureApi { url ->
                requests++
                assertEquals("/work/task-list", url.encodedPath)
                assertEquals("20", url.queryParameter("courseId"))
                assertEquals("10", url.queryParameter("classId"))
                redirect()
                response(WorkListResponse(200, WorkListResponse.Media.HTML))
                page(
                    row(1, "未交", "测试作业"),
                    row(2, "已交", "已交作业"),
                    row(1, "未交", "测试作业"),
                )
            }
        }
        assertEquals(1, requests)
        assertEquals(WorkListProbeResult.Page.LIST, result.page)
        assertEquals(2, result.rowCount) // 重复行按作业 ID 合并
        assertEquals(1, result.unsubmittedCount)
        val text = result.displayText()
        assertTrue(text.contains("HTTP 跳转：有"))
        assertTrue(text.contains("HTTP 200 · 媒体类型：HTML"))
        assertTrue(text.contains("匹配列表结构：是"))
        assertFalse(text.contains("测试作业"))
        assertFalse(text.contains("taskrefId"))
    }

    @Test
    fun onlyRecognizedEmptyListMatchesListStructure() = runBlocking {
        val empty = page(totalPage = 1, empty = "暂无作业")
        val pages = mapOf(
            empty to WorkListProbeResult.Page.EMPTY,
            "<main><p>暂无作业</p></main>" to WorkListProbeResult.Page.EMPTY_HINT,
            "<main><p>请登录</p></main>" to WorkListProbeResult.Page.LOGIN_OR_ACCESS,
            "<main>未知响应</main>" to WorkListProbeResult.Page.OTHER,
            "<html><body><ul class=\"nav\">${row(1, "未交", "课后练习")}</ul></body></html>" +
                "<a rel='next' href='?page=2'>下一页</a>" to WorkListProbeResult.Page.OTHER,
        )
        for ((body, expected) in pages) {
            val result = probeWorkList(course) { _, _ -> fixtureApi { body } }
            assertEquals(expected, result.page)
            assertFalse(result.redirected)
            if (expected == WorkListProbeResult.Page.EMPTY) assertEquals(0, result.unsubmittedCount)
            else assertNull(result.unsubmittedCount)
        }
    }
}
