package com.example.homeworkreminder.ui

import org.junit.Assert.*
import org.junit.Test

class HomeworkPageTest {
    @Test fun officialCourseEntryIsWebOnly() {
        val entry = HomeworkPage.entry
        assertEquals("https://mooc1.chaoxing.com/course/phone/courselisthead", entry)
        assertNull(HomeworkPage.detailTarget(entry))
        assertFalse(HomeworkPage.isAnswerPage(entry))
        assertEquals("NAV_MAIN_GET_ALLOW", HomeworkPage.navLabel(entry, true, "GET"))
        assertEquals("NAV_MAIN_POST_ALLOW", HomeworkPage.navLabel(entry, true, "POST"))
        assertFalse(HomeworkPage.allowed("jsbridge://fixture"))
    }
    @Test fun adaptsOnlyExactPhoneDetailWithMatchingWorkIdentity() {
        val host = "https://mooc1.chaoxing.com"
        val ids = "workId=w1&courseId=c1&classId=b1"
        val initial = "$host/work/phone/task-work?$ids"
        val current = "$host/mooc-ans/work/phone/task-work?$ids&from=fixture"
        val answer = "$host/mooc-ans/work/phone/doHomeWork?$ids"
        assertTrue(HomeworkPage.canAdaptAnswerClick(initial, current, answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial, initial, answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial, answer, answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial, current.replace("b1", "b2"), answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial, current, answer.replace("w1", "w2")))
        assertTrue(HomeworkPage.canAdaptAnswerClick(initial.replace("workId", "taskrefId"), current.replace("workId", "taskrefId"), answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial.replace("workId=w1", "taskrefId=W1"), current, answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial.replace("workId", "taskRefId"), current, answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial.replace("&courseId=c1", ""), current, answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial, "$current&taskrefId=w1", answer))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial, current, "$answer&workId=w1"))
        assertFalse(HomeworkPage.canAdaptAnswerClick(initial, current, "$answer&clazzId=b1"))
    }
    @Test fun diagnosticsReportOnlyFixedCategories() {
        val origin = "https://mooc1.chaoxing.com"
        assertEquals("LEGACY_DETAIL", HomeworkPage.routeLabel("$origin/mooc-ans/android/mtaskmsgspecial?secret=fixture"))
        assertEquals("PHONE_DETAIL", HomeworkPage.routeLabel("$origin/mooc-ans/work/phone/task-work?secret=fixture"))
        assertEquals("PHONE_ANSWER", HomeworkPage.routeLabel("$origin/mooc-ans/work/phone/doHomeWork?secret=fixture"))
        assertEquals("OTHER", HomeworkPage.routeLabel("https://example.org/mooc-ans/work/phone/task-work"))
        val bridge = "jsbridge://fixture/private?secret=fixture"
        assertEquals("BRIDGE_CANDIDATE", HomeworkPage.blockedRequestLabel(bridge))
        assertFalse(HomeworkPage.allowed(bridge))
        assertEquals("HOST", HomeworkPage.blockedRequestLabel("https://example.org/fixture"))
        assertEquals("OTHER_SCHEME", HomeworkPage.blockedRequestLabel("custom://fixture"))
    }
    @org.junit.Test fun acceptsExactMobileDetailRouteWithoutRewritingQuery() {
        val url = "https://mooc1.chaoxing.com/mooc-ans/work/phone/task-work?sig=fixture%2f%2B&taskrefId=f1&z=2"
        assertTrue(HomeworkPage.detailTarget(url) == url)
        assertTrue(HomeworkPage.detailTarget(url.replace("taskrefId=f1", "workId=f1")) != null)
        assertTrue(HomeworkPage.detailTarget(url.replace("task-work?", "task-work-extra?")) == null)
        assertTrue(HomeworkPage.detailTarget(url.replace("mooc1.chaoxing.com", "example.org")) == null)
        assertTrue(HomeworkPage.detailTarget(url + "&workId=f1") == null)
        assertTrue(HomeworkPage.detailTarget(url.replace("taskrefId=f1", "taskrefId=")) == null)
    }
    @org.junit.Test fun rendererRecoveryRequiresManualRetryAndReportsRepeatedFailures() {
        val first = com.example.homeworkreminder.ui.rendererRecoveryNotice(1)
        val repeated = com.example.homeworkreminder.ui.rendererRecoveryNotice(2)
        org.junit.Assert.assertTrue(first.contains("LOAD_RENDERER_GONE") && first.contains("手动重试"))
        org.junit.Assert.assertTrue(repeated.contains("多次") && repeated.contains("不会自动重试"))
    }

    @Test fun navigationRequiresOfficialHttpsHost() {
        assertTrue(HomeworkPage.allowed(HomeworkPage.entry))
        assertTrue(HomeworkPage.allowed("https://passport2.xuexitong.com/login"))
        assertFalse(HomeworkPage.allowed("https://i.xuexitong.com.example.org/base"))
        assertFalse(HomeworkPage.allowed("http://i.xuexitong.com/base"))
        assertFalse(HomeworkPage.allowed("https://user@i.xuexitong.com/base"))
        for (host in listOf("xuexitong.com", "chaoxing.com", "course.xuexitong.com", "school.chaoxing.com")) {
            assertTrue(HomeworkPage.allowed("https://$host:443/course"))
        }
        assertFalse(HomeworkPage.allowed("https://notchaoxing.com/course"))
    }

    @Test fun continueAnsweringTargetsNavigateInPlaceWithinOfficialHosts() {
        val officialTargets = listOf(
            "https://mooc1.chaoxing.com/mooc-ans/work/doHomeWorkNew?courseId=20&classId=10&workId=fixture",
            "https://mooc1.chaoxing.com/work/doHomeWorkNew?courseId=20&classId=10&workId=fixture",
            "https://mooc1.chaoxing.com/mooc-ans/work/selectWorkQuestion?courseId=20&classId=10&workId=fixture",
            "https://mooc2-ans.xuexitong.com/mooc-ans/work/doHomeWorkNew?workId=fixture",
            "https://i.chaoxing.com/base",
        )
        officialTargets.forEach { assertTrue(it, HomeworkPage.allowed(it)) }
        // 非导航 scheme 不会到达 WebViewClient，也不能当成可放行目标。
        listOf("about:blank", "javascript:void(0)", "data:text/html,fixture").forEach {
            assertFalse(it, HomeworkPage.allowed(it))
        }
        // 站外、明文、非 443 端口仍然拦住（提示而不是静默失败）。
        listOf(
            "https://example.org/mooc-ans/work/doHomeWorkNew",
            "http://mooc1.chaoxing.com/mooc-ans/work/doHomeWorkNew",
            "https://mooc1.chaoxing.com:8443/mooc-ans/work/doHomeWorkNew",
            "https://user@mooc1.chaoxing.com/mooc-ans/work/doHomeWorkNew",
        ).forEach { assertFalse(it, HomeworkPage.allowed(it)) }
    }

    /**
     * 答题页只接受站点自己给出的官方答题地址；不做路径改写、不补参数。
     */
    @Test fun answerPageAcceptsOnlyOfficialAnswerPaths() {
        assertTrue(HomeworkPage.isAnswerPage("https://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?courseId=20&classId=10&workId=f1&enc=e1"))
        assertTrue(HomeworkPage.isAnswerPage("https://mooc1-api.chaoxing.com/mooc-ans/work/doHomeWorkNew?workId=f2"))
        // 详情页、入口页、外部主机、明文、非 443 都不是答题页。
        listOf(
            "https://mooc1.chaoxing.com/work/phone/task-work?taskrefId=f1",
            "https://mooc1.chaoxing.com/mooc-ans/android/mtaskmsgspecial?taskrefId=f1",
            HomeworkPage.entry,
            "https://example.org/mooc-ans/work/phone/doHomeWork?workId=f1",
            "http://mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork?workId=f1",
            "https://mooc1.chaoxing.com:8443/mooc-ans/work/phone/doHomeWork?workId=f1",
        ).forEach { assertFalse(it, HomeworkPage.isAnswerPage(it)) }
        assertFalse(HomeworkPage.isAnswerPage(null))
    }

    @Test fun workLinkRequiresAbsoluteOfficialHttps() {
        assertTrue(HomeworkPage.allowed("https://mooc2-ans.xuexitong.com/work"))
        for (href in listOf("/work", "//i.xuexitong.com/work", "https://example.org/work", "http://i.xuexitong.com/work", "https://user@i.xuexitong.com/work")) {
            assertFalse(HomeworkPage.allowed(href))
        }
    }
}
