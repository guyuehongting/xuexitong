package com.example.homeworkreminder.ui

import org.junit.Assert.*
import org.junit.Test

class HomeworkPageTest {
    @org.junit.Test fun rendererRecoveryRequiresManualRetryAndReportsRepeatedFailures() {
        val first = com.example.homeworkreminder.ui.rendererRecoveryNotice(1)
        val repeated = com.example.homeworkreminder.ui.rendererRecoveryNotice(2)
        org.junit.Assert.assertTrue(first.contains("LOAD_RENDERER_GONE") && first.contains("手动重试"))
        org.junit.Assert.assertTrue(repeated.contains("多次") && repeated.contains("不会自动重试"))
    }

    @Test fun navigationAndReadPermissionsDiffer() {
        assertTrue(HomeworkPage.allowed(HomeworkPage.entry, reading = true))
        assertTrue(HomeworkPage.allowed("https://passport2.xuexitong.com/login"))
        assertFalse(HomeworkPage.allowed("https://passport2.xuexitong.com/login", reading = true))
        assertFalse(HomeworkPage.allowed("https://i.xuexitong.com/login", reading = true))
        assertFalse(HomeworkPage.allowed("https://i.xuexitong.com.example.org/base"))
        assertFalse(HomeworkPage.allowed("http://i.xuexitong.com/base"))
        assertFalse(HomeworkPage.allowed("https://user@i.xuexitong.com/base"))
    }

    @Test fun popupRequiresNativeGestureOrRecentTouchAndValidSource() {
        val now = 4000L
        fun check(active: Boolean = true, gesture: Boolean = false, busy: Boolean = false,
                  source: String = HomeworkPage.entry, touch: Long? = null, current: Boolean = true) =
            HomeworkPage.popupIgnore(active, current, busy, source, gesture, touch, now)
        assertNull(check(gesture = true))
        assertNull(check(touch = now - HomeworkPage.popupTouchWindowMs))
        assertEquals("NO_GESTURE", check(touch = now - HomeworkPage.popupTouchWindowMs - 1))
        assertEquals("NO_GESTURE", check(touch = now + 1))
        assertEquals("NO_GESTURE", check())
        assertEquals("BUSY", check(busy = true, touch = now))
        assertEquals("SOURCE", check(source = "https://example.org/", touch = now))
        assertEquals("STALE", check(active = false, gesture = true))
        assertEquals("STALE", check(current = false, touch = now))
    }

    @Test fun popupForwardsOnlyOfficialHttpsMainFrameGet() {
        val official = "https://mooc2-ans.xuexitong.com/course"
        assertNull(HomeworkPage.popupRejection(official, true, "GET"))
        assertEquals("MAINFRAME", HomeworkPage.popupRejection(official, false, "GET"))
        assertEquals("METHOD", HomeworkPage.popupRejection(official, true, "POST"))
        for ((url, reason) in mapOf(
            "about:blank" to "SCHEME", "javascript:void(0)" to "SCHEME",
            "https://mooc2-ans.xuexitong.com.example.org/" to "HOST",
            "http://i.xuexitong.com/base" to "SCHEME", "https://i.xuexitong.com:444/base" to "PORT",
            "https://user@i.xuexitong.com/base" to "USERINFO", "https://[" to "INVALID_URL",
        )) assertEquals(reason, HomeworkPage.popupRejection(url, true, "GET"))
    }

    @Test fun officialNavigationDoesNotBroadenReading() {
        for (host in listOf("xuexitong.com", "chaoxing.com", "course.xuexitong.com", "school.chaoxing.com")) {
            assertTrue(HomeworkPage.allowed("https://$host:443/course"))
            assertFalse(HomeworkPage.allowed("https://$host:443/course", reading = true))
        }
        assertFalse(HomeworkPage.allowed("https://notchaoxing.com/course"))
        val course = "https://mooc1-ans.xuexitong.com"
        assertTrue(HomeworkPage.allowed("$course/course", reading = true))
        for (path in listOf("login", "passport/start", "signin", "%6cogin")) {
            assertTrue(HomeworkPage.allowed("$course/$path"))
            assertFalse(HomeworkPage.allowed("$course/$path", reading = true))
        }
    }

    @Test fun workLinkRequiresAbsoluteOfficialHttps() {
        assertTrue(HomeworkPage.allowed("https://mooc2-ans.xuexitong.com/work"))
        for (href in listOf("/work", "//i.xuexitong.com/work", "https://example.org/work", "http://i.xuexitong.com/work", "https://user@i.xuexitong.com/work")) {
            assertFalse(HomeworkPage.allowed(href))
        }
    }

    @Test fun navigationInvalidatesEarlierReads() {
        val version = PageReadVersion()
        val first = version.next()
        assertTrue(version.current(first))
        val second = version.next()
        assertFalse(version.current(first))
        assertTrue(version.current(second))
    }

    @Test fun keepsSameNamedVisibleTodosWithoutCountingOtherStatuses() {
        val result = page("""{"title":"实验","status":"todo"},{"title":"实验","status":"todo"},{"title":"已交","status":"done"},{"title":"过期","status":"late"},{"title":"未知","status":"unknown"}""", partial = true)
        assertEquals(listOf("实验", "实验"), result.titles)
        assertTrue(result.summary.contains("已识别 2 项"))
        assertTrue(result.summary.contains("无法确认"))
    }

    @Test fun recognizedCompletedAndEmptyDifferFromUnrecognizedAndTruncated() {
        assertTrue(page("""{"title":"实验","status":"done"}""").summary.contains("已识别 0 项"))
        assertTrue(page("", empty = 1).summary.contains("本页没有作业"))
        assertTrue(page("", lists = 0).summary.contains("未能确认"))
        assertFalse(page("", limit = true).summary.contains("0 项"))
        assertTrue(page("", empty = 1, pages = true).summary.contains("未读取其他页"))
    }

    private fun page(rows: String, lists: Int = 1, empty: Int = 0, partial: Boolean = false, limit: Boolean = false, pages: Boolean = false) =
        VisibleHomework.decode("""{"rows":[$rows],"lists":$lists,"empty":$empty,"partial":$partial,"limit":$limit,"pages":$pages,"pending":false}""")
}
