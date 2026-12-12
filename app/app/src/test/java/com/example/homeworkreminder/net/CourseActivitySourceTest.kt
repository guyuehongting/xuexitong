package com.example.homeworkreminder.net

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CourseActivitySourceTest {
    @Test fun failedCourseDoesNotDiscardSuccessfulActivities() = runBlocking {
        val api = ChaoxingApi(load = { url ->
            when {
                url == COURSE_LIST_URL -> """<li courseid="1" clazzid="10"></li><li courseid="2" clazzid="20"></li>"""
                url == INTERACTION_URL -> "fid=1"
                url.queryParameter("courseId") == "1" -> throw IOException("课程不可用")
                else -> """{"result":1,"data":{"activeList":[{"id":2,"startTime":1000,"nameOne":"签到"}]}}"""
            }
        }, nowMillis = { 1000L })
        val result = CourseActivitySource.fetchWithCompleteness(api)
        assertFalse(result.complete)
        assertEquals(listOf("activity:2"), result.items.map { it.key })
    }

    private val now = 1794133858000L

    @Test fun reusesFidAndSkipsOneFailedCourse() = runBlocking {
        val requests = mutableListOf<HttpUrl>()
        var interactionRequests = 0
        val api = api { url ->
            if (url == INTERACTION_URL) {
                interactionRequests++
                """<script>var fid = "1648";</script>"""
            } else {
                requests += url
                if (url.queryParameter("courseId") == "1") throw IOException("模拟课程请求失败")
                """{"result":1,"data":{"activeList":[{"id":8000184566599,"activeType":14,"startTime":$now}]}}"""
            }
        }
        val notice = CourseActivitySource.fetch(api).single()
        assertEquals("线性代数A", notice.course)
        assertEquals("activity:8000184566599", notice.key)
        assertEquals(1, interactionRequests)
        assertEquals(listOf("1" to "11", "2" to "22"), requests.map {
            it.queryParameter("courseId") to it.queryParameter("classId")
        })
        for (url in requests) {
            assertEquals("https", url.scheme)
            assertEquals("widget-course.chaoxing.com", url.host)
            assertEquals("/widget/weixin/stucourse/activelist", url.encodedPath)
            assertEquals("COURSEID", url.queryParameter("DB_STRATEGY"))
            assertEquals("courseId", url.queryParameter("STRATEGY_PARA"))
            assertEquals("1648", url.queryParameter("fid"))
            assertEquals("2,4,5,11,23,42,43,14,51,35,44,48,64,69,57,59,74,77,80", url.queryParameter("activeTypes"))
            // cpi 决定这门课能不能查到活动：属性上和链接里两种写法都得取到，缺了则退回空。
            val expectedCpi = when (url.queryParameter("courseId")) {
                "1" -> "999888"
                "2" -> "484270971"
                else -> ""
            }
            assertEquals(expectedCpi, url.queryParameter("cpi"))
        }
    }

    @Test fun missingFidFailsTheSourceWithoutRequestingActivities() = runBlocking {
        val api = api { url ->
            assertEquals(INTERACTION_URL, url)
            "<html>缺少机构编号</html>"
        }
        assertTrue(runCatching { CourseActivitySource.fetch(api) }.exceptionOrNull() is UnrecognizedPage)
    }

    @Test fun accountChangeStopsTheSourceBeforeNextCourse() = runBlocking {
        val courses = mutableListOf<String?>()
        val api = api { url ->
            if (url == INTERACTION_URL) "fid=1648"
            else {
                courses += url.queryParameter("courseId")
                throw HomeworkSessionChanged()
            }
        }
        assertTrue(runCatching { CourseActivitySource.fetch(api) }.exceptionOrNull() is HomeworkSessionChanged)
        assertEquals(listOf("1"), courses)
    }

    private fun api(loadNotice: suspend (HttpUrl) -> String) = ChaoxingApi(
        load = { error("通知应使用通知页面加载器") },
        nowMillis = { now },
        loadNoticePage = { url ->
            if (url == COURSE_LIST_URL) """<ul>
                <li courseid="1" clazzid="11"><a href="/mycourse/studentstudy?cpi=999888">课程</a><p class="courseName">模拟课程</p></li>
                <li courseid="2" clazzid="22" cpi="484270971"><p class="courseName">线性代数A</p></li>
                </ul>""".trimIndent()
            else loadNotice(url)
        },
    )
}
