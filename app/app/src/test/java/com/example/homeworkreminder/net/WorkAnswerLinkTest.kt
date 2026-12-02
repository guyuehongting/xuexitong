package com.example.homeworkreminder.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 合成 HTML：结构与官方详情页一致，但不含真实账号、作业或签名。
 * 只验证「从文档里读站点自己给的地址」，不验证服务端是否真的授权。
 */
class WorkAnswerLinkTest {
    private val detail = "https://mooc1.chaoxing.com/work/phone/task-work?taskrefId=1&courseId=20&classId=10"

    @Test fun prefersPhoneAnswerPageGivenBySite() {
        val html = """
            <div class="btn">
              <a href="https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?courseId=20&classId=10&workId=1&enc=e1">继续答题</a>
            </div>
        """.trimIndent()
        val result = WorkAnswerLink.extract(html, detail)
        assertEquals(WorkAnswerLink.Outcome.FOUND_PHONE, result.outcome)
        assertEquals(
            "https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?courseId=20&classId=10&workId=1&enc=e1",
            result.url,
        )
    }

    @Test fun resolvesOriginPlusCpPathIntoCurrentOrigin() {
        val html = """<script>var url = location.origin + _CP_ + '/work/phone/doHomeWork?workId=1&enc=e2'; location.href = url;</script>"""
        val result = WorkAnswerLink.extract(html, detail)
        assertEquals(WorkAnswerLink.Outcome.FOUND_PHONE, result.outcome)
        assertEquals("https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=1&enc=e2", result.url)
    }

    @Test fun acceptsDocumentedAnswerPageWhenPhoneLinkIsAbsent() {
        val html = """<a href="https://mooc1-api.chaoxing.com/mooc-ans/work/doHomeWorkNew?workId=2&amp;enc=e3">作业</a>"""
        val result = WorkAnswerLink.extract(html, detail)
        assertEquals(WorkAnswerLink.Outcome.FOUND_NEW, result.outcome)
        assertEquals("https://mooc1-api.chaoxing.com/mooc-ans/work/doHomeWorkNew?workId=2&enc=e3", result.url)
    }

    @Test fun rejectsAmbiguityAndForeignTargets() {
        val twoPhone = """
            <a href="https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=1">A</a>
            <a href="https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=2">B</a>
        """.trimIndent()
        assertEquals(WorkAnswerLink.Outcome.AMBIGUOUS, WorkAnswerLink.extract(twoPhone, detail).outcome)

        // 外部主机、明文、带用户信息、非答题路径都不算命中。
        val hostile = """
            <a href="https://example.org/mooc-ans/work/phone/doHomeWork?workId=1">X</a>
            <a href="http://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=1">Y</a>
            <a href="https://user@mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=1">Z</a>
            <a href="https://mooc1.chaoxing.com/work/phone/task-work?taskrefId=1">W</a>
        """.trimIndent()
        val rejected = WorkAnswerLink.extract(hostile, detail)
        assertNull(rejected.url)
        assertEquals(WorkAnswerLink.Outcome.ABSENT, rejected.outcome)
    }

    @Test fun doesNotSynthesizeFromRelativePathOrUntrustedDetail() {
        // 只写相对路径、没有 location.origin 前缀时不做拼接猜测。
        val relative = """<a href="/mooc-ans/work/phone/doHomeWork?workId=1">继续答题</a>"""
        assertEquals(WorkAnswerLink.Outcome.ABSENT, WorkAnswerLink.extract(relative, detail).outcome)

        // 详情链接本身不可信时不拼 _CP_。
        val cp = """<script>var u = location.origin + _CP_ + '/work/phone/doHomeWork?workId=1';</script>"""
        assertEquals(
            WorkAnswerLink.Outcome.ABSENT,
            WorkAnswerLink.extract(cp, "https://example.org/work/phone/task-work?taskrefId=1").outcome,
        )
    }
}