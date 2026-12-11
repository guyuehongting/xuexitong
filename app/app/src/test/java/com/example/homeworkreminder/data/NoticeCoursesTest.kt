package com.example.homeworkreminder.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NoticeCoursesTest {
    private fun entry(key: String, courseId: String?, source: String = "activity", expired: Boolean = false) =
        InboxNotice(source, source, Notice(key, key, "同名课程", null, true, expired = expired, courseId = courseId))

    @Test
    fun courseNotificationDeduplicatesAndKeepsThreeCurrentActivities() {
        val first = entry("1", "10")
        val second = entry("2", "10")
        val third = entry("3", "10")
        val groups = discoveredCourseGroups(listOf(first, first, entry("old", "10", expired = true),
            second, third, entry("4", "10")))
        assertEquals(mapOf("course:10" to listOf(first, second, third)), groups)
    }

    @Test
    fun sameNameDoesNotMixCourseIdsOrUnidentifiedSources() {
        val groups = groupNoticesByCourse(listOf(entry("1", "10"), entry("2", "11"),
            entry("3", null, "exam"), entry("3", null, "general"), entry("4", "10", "general")))
        assertEquals(listOf(2, 1, 1, 1), groups.values.map { it.size })
        assertEquals(4, groups.keys.map { discoveredNoticeTag("owner", it) }.toSet().size)
        assertNotEquals(discoveredNoticeTag("owner", "course:10"), discoveredNoticeTag("other", "course:10"))
    }

    @Test
    fun parallelClassesKeepSeparateInboxGroupsAndNotificationTags() {
        val first = entry("1", "10").let { it.copy(notice = it.notice.copy(classId = "20")) }
        val second = entry("2", "10").let { it.copy(notice = it.notice.copy(classId = "21")) }
        val old = entry("3", "10").let { it.copy(notice = it.notice.copy(classId = " ")) }
        val entries = listOf(first, second, old)
        val expected = mapOf("course:10:20" to listOf(first), "course:10:21" to listOf(second), "course:10" to listOf(old))
        assertEquals(expected, groupNoticesByCourse(entries))
        assertEquals(expected, discoveredCourseGroups(entries))
        assertEquals(listOf("notice:owner:course:10:20", "notice:owner:course:10:21", "notice:owner:course:10"),
            discoveredCourseGroups(entries).keys.map { discoveredNoticeTag("owner", it) })
    }

    @Test
    fun oldSnapshotStillDecodesAndCourseUrlEncodesParameters() {
        val snapshot = NoticeSnapshot.decode("""{"syncedAtMillis":1,"items":[{"key":"1","title":"活动","course":"课程 A&B","timeLabel":null,"hasStableId":true}],"seenKeys":["1"],"readKeys":["1"]}""")!!
        val old = snapshot.items.single()
        assertEquals(setOf("1"), snapshot.readKeys)
        assertEquals(null, old.courseActivitiesUrl())
        val url = old.copy(courseId = "10", classId = "20", cpi = "30").courseActivitiesUrl()!!.toHttpUrl()
        assertEquals("widget-course.chaoxing.com", url.host)
        assertEquals("/widget/weixin/stucourse/index", url.encodedPath)
        assertEquals(listOf("10", "20", "30", "课程 A&B"),
            listOf("courseId", "classId", "cpi", "courseName").map { url.queryParameter(it) })
    }

    @Test
    fun newHomeworkTagSeparatesBatchesButNotRepeats() {
        // 固定 tag 会让同一天第二次新作业被当成静默更新，通知栏里看不到。
        assertNotEquals(newHomeworkTag("owner", "batch1"), newHomeworkTag("owner", "batch2"))
        assertEquals(newHomeworkTag("owner", "batch1"), newHomeworkTag("owner", "batch1"))
        assertNotEquals(newHomeworkTag("a", "b"), newHomeworkTag("b", "a"))
    }
}

