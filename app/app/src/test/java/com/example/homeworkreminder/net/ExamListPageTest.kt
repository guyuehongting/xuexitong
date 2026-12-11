package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 考试列表页（/exam-ans/exam/phone/task-list）的解析。
 *
 * 结构与真实页面一致：li[onclick*=goTask][data=...] + p 名称 + span 状态，
 * 没有 taskType、没有时间字段。课程名与考试名均为脱敏占位。
 */
class ExamListPageTest {
    private val course = Course("266510396", "153108956", "合成课程", "484270971")

    private fun row(refId: Int, title: String, status: String) = """
        <li onclick="goTask(this);" data="https://mooc1.chaoxing.com/exam-ans/android/mtaskmsgspecial?taskrefId=$refId&amp;msgId=0&amp;courseId=266510396&amp;clazzId=153108956&amp;type=exam&amp;enc_task=abc" data-stopexam="0">
            <img src=//mooc1.chaoxing.com/exam-ans/images/exam/phone/task-exam-gray.png tabindex="-1" aria-hidden="true">
            <div tabindex="0" role="text" aria-label='考试名称：$title; 考试状态：$status;'>
                <p>$title</p>
                <span>$status</span>
            </div>
        </li>
    """.trimIndent()

    private fun page(hasMore: Int, vararg rows: String) = """
        <html><body>
        <input type="hidden" id="courseId" value="266510396" />
        <input type="hidden" id="totalPage" value="" />
        <ul class="nav">${rows.joinToString("\n")}</ul>
        <script>var hasMore = '$hasMore';</script>
        </body></html>
    """.trimIndent()

    @Test
    fun parsesExamRowsIntoNotices() {
        val notices = HtmlParsers.parseExamNotices(
            page(0, row(11136348, "合成考试甲", "已完成"), row(10923351, "合成考试乙", "未开始")),
            course,
        )
        assertEquals(listOf("合成考试甲", "合成考试乙"), notices.map { it.title })
        assertTrue(notices.all { it.isExam })
        assertEquals("合成课程", notices.first().course)
        // 用考试编号做去重键：同名考试不会互相覆盖。
        assertTrue(notices.first().key.contains("11136348"))
        assertTrue(notices.first().key.startsWith("exam:266510396:153108956:"))
        // 课程定位参数要带上，详情页才能跳回这门课。
        assertEquals("484270971", notices.first().cpi)
        assertEquals("153108956", notices.first().classId)
    }

    @Test
    fun finishedExamIsExpiredButPendingOneIsNot() {
        val notices = HtmlParsers.parseExamNotices(
            page(0, row(1, "已完成的", "已完成"), row(2, "没考的", "未开始")),
            course,
        )
        assertTrue(notices.first { it.title == "已完成的" }.expired)
        // 没考的考试必须留着提醒，不能被当成历史。
        assertFalse(notices.first { it.title == "没考的" }.expired)
        assertEquals("未开始", notices.first { it.title == "没考的" }.timeLabel)
    }

    @Test
    fun emptyExamListIsAValidResult() {
        // 「暂无考试」是正常空态，不能当成页面没读出来。
        val html = "<html><body><div>暂无考试</div><script>var hasMore = '0';</script></body></html>"
        assertTrue(HtmlParsers.parseExamNotices(html, course).isEmpty())
    }

    @Test
    fun morePagesAreRejectedInsteadOfTruncating() {
        // 服务端说还有下一页，而翻页参数没有真实样本确认：宁可整门课当未识别。
        val html = page(1, row(1, "合成考试", "未开始"))
        assertThrows(UnrecognizedWorkList::class.java) { HtmlParsers.parseExamNotices(html, course) }
    }

    @Test
    fun loginPageIsRecognised() {
        val html = "<html><body><input type='password' /><div>请登录</div></body></html>"
        assertThrows(LoginRequired::class.java) { HtmlParsers.parseExamNotices(html, course) }
    }

    @Test
    fun rowWithoutTitleIsRejected() {
        val html = page(0, "<li onclick=\"goTask(this);\" data=\"x\"><div></div></li>")
        assertThrows(UnrecognizedPage::class.java) { HtmlParsers.parseExamNotices(html, course) }
    }
}
