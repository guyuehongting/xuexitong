package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkListProbeTest {
    private val course = Course("20", "10", "测试课程")

    @Test
    fun readsOnlyTheSelectedListAndReportsRedirectWithoutPageContent() = runBlocking {
        var requests = 0
        val result = probeWorkList(course) { redirect ->
            ChaoxingApi { url ->
                requests++
                assertEquals("/phone/moocAnalysis/workList", url.encodedPath)
                assertEquals("20", url.queryParameter("courseId"))
                assertEquals("10", url.queryParameter("classId"))
                redirect()
                """<dl class="worksList"><dt status="1" data="/work/phone/task-work?taskrefId=1"><h3>测试作业</h3></dt></dl>"""
            }
        }
        assertEquals(1, requests)
        assertEquals(WorkListProbeResult(WorkListProbeResult.Page.LIST, true), result)
        assertEquals("页面类别：作业列表\nHTTP 跳转：有\n匹配列表结构：是", result.displayText())
    }

    @Test
    fun onlyRecognizedEmptyListMatchesListStructure() = runBlocking {
        val pages = mapOf(
            "<dl class='worksList'></dl>" to WorkListProbeResult.Page.EMPTY,
            "<main><p>暂无作业</p></main>" to WorkListProbeResult.Page.EMPTY_HINT,
            "<main><p>请登录</p></main>" to WorkListProbeResult.Page.LOGIN_OR_ACCESS,
            "<main>未知响应</main>" to WorkListProbeResult.Page.OTHER,
        )
        for ((body, expected) in pages) {
            val result = probeWorkList(course) { ChaoxingApi { body } }
            assertEquals(WorkListProbeResult(expected, false), result)
        }
    }
}
