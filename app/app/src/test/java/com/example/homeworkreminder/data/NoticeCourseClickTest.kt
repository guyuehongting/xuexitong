package com.example.homeworkreminder.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeCourseClickTest {
    @Test fun opensCourseOnlyWithLinkAndRealSignedInSession() {
        val url = "https://widget-course.chaoxing.com/widget/weixin/stucourse/index"
        assertTrue(canOpenNoticePage(url, signedIn = true, demo = false))
        assertFalse(canOpenNoticePage(null, signedIn = true, demo = false))
        assertFalse(canOpenNoticePage(url, signedIn = false, demo = false))
        assertFalse(canOpenNoticePage(url, signedIn = true, demo = true))
    }
}
