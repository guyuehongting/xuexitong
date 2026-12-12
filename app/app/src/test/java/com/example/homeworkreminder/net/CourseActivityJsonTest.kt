package com.example.homeworkreminder.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CourseActivityJsonTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z").toEpochMilli()

    @Test fun recordedActivityShapePreservesTypeAndLeavesMissingTypeUnknown() {
        // 快照需要保留原始活动类型，才能给这条签到定位到详情页。
        val items = parseCourseActivities(
            """{"result":1,"data":{"activeList":[
            {"id":1000185206188,"nameOne":"二十四","startTime":1796967333000,"endTime":1796969133000,"activeType":2,"type":2},
            {"id":123,"startTime":1796967333000,"type":43},
            {"id":124,"startTime":1796967333000}
            ]}}""".trimIndent(), "理论力学2025级", 1796980967643L,
        )
        val byKey = items.associateBy { it.key }
        assertEquals(2, byKey.getValue("activity:1000185206188").activeType)
        assertEquals(43, byKey.getValue("activity:123").activeType)
        assertEquals(null, byKey.getValue("activity:124").activeType)
    }

    @Test fun providedSampleKeepsAnnouncementAndMapsFields() {
        val items = parseCourseActivities(
            """{"result":1,"data":{"activeList":[
            {"nameOne":"11.8签到","type":2,"activeType":2,"startTime":1794133858000,"endTime":1794134458000,"id":8000184566599,"status":2,"attendNum":96,"userStatus":1,"nameFour":"11-08 18:40"},
            {"nameOne":"10.20签到","type":2,"activeType":2,"startTime":1792463466000,"endTime":1792463766000,"id":8000180945031,"status":2,"attendNum":93,"userStatus":1,"nameFour":"10-20 10:36"},
            {"nameOne":"期中考试时间安排：","type":14,"activeType":14,"startTime":1791907975000,"endTime":1791994375000,"id":8000179832881,"status":2,"attendNum":0,"userStatus":1,"nameFour":"10-15 00:12"},
            {"nameOne":"计算三阶行列式","type":42,"activeType":42,"startTime":1790736773000,"endTime":1790739000000,"id":8000178245991,"status":2,"attendNum":86,"userStatus":1,"nameFour":"09-30 11:30"},
            {"nameOne":"位置签到","type":2,"activeType":2,"startTime":1790735677000,"endTime":1790735977000,"id":8000178242109,"status":2,"attendNum":90,"userStatus":1,"nameFour":"09-30 10:39"}
            ]}}""".trimIndent(), "线性代数A", now,
        )
        val notice = items.first { it.key == "activity:8000179832881" }
        assertEquals("期中考试时间安排：", notice.title)
        assertEquals("线性代数A", notice.course)
        assertEquals("10-15 00:12", notice.timeLabel)
        // 详情页要直接说「什么时候开始的」，开始时间必须真正落进快照。
        assertEquals(1791907975000L, notice.startTimeMillis)
        assertEquals(1791994375000L, notice.endTimeMillis)
        assertTrue(notice.hasStableId)
        // 用户要看到「11.8签到」，所以已参与的签到也入列表，只是不发提醒通知。
        assertEquals(5, items.size)
        assertTrue(items.first { it.key == "activity:8000184566599" }.expired)
    }

    @Test fun participationMarksExpiredInsteadOfDroppingRows() {
        val items = parse(
            row(1, now - 10, type = 2, attendees = 1),
            row(2, now - 20, type = 2, attendees = 0, userStatus = 2),
            row(3, now - 30, type = 2, attendees = 0, userStatus = 0),
            row(4, now - 40, type = 2, end = now + 60_000, attendees = 1, userStatus = 0),
            row(5, now - 50, type = 14, end = now + 60_000, attendees = 1, userStatus = 0),
            row(6, now - 60, type = 999, end = now + 60_000, attendees = 1, userStatus = 0),
            row(7, now - 70, type = 42, end = now + 60_000, attendees = 0, userStatus = 2),
        )
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7).map { "activity:$it" }, items.map { it.key })
        // 已结束（endTime 已过）或签到类已有人参与的不弹；其他未结束活动照旧提醒。
        // 3 号只看 status 判定：status 不是确认的结束值时当未结束，宁可多弹也别漏签到。
        assertEquals(
            listOf(2, 3, 5, 6, 7),
            items.filterNot { it.expired }.map { it.key.substringAfter(':').toInt() },
        )
    }

    @Test fun onlyConfirmedEndedStatusMarksExpired() {
        // 接口目前只观测到 status=1（进行中）和 status=2（已结束）；
        // 未知值（如 0、3）必须当未结束，否则可能把正在进行的签到当历史活动洩掉。
        val items = parse(
            row(1, now - 10, status = 2, end = now + 60_000),
            row(2, now - 20, status = 1, end = now + 60_000),
            row(3, now - 30, status = 0, end = now + 60_000),
            row(4, now - 40, status = 3, end = now + 60_000),
        )
        assertEquals(
            listOf(2, 3, 4),
            items.filterNot { it.expired }.map { it.key.substringAfter(':').toInt() },
        )
    }

    @Test fun sortsBeforeTakingFortyAndDropsRowsOutsideNinetyDays() {
        val cutoff = now - 90 * 24 * 60 * 60_000L
        assertEquals(listOf("activity:2", "activity:1"), parse(
            row(1, cutoff), row(2, now), row(3, cutoff - 1),
        ).map { it.key })

        val rows = (1..42).map { row(it, now - 100 + it) }.toTypedArray()
        assertEquals((42 downTo 3).map { "activity:$it" }, parse(*rows).map { it.key })
    }

    @Test fun rejectsUnknownPageShapes() {
        for (page in listOf(
            """{"result":0,"data":{"activeList":[]}}""", """{"result":1,"data":{}}""", "weixin/error",
        )) {
            assertThrows(UnrecognizedPage::class.java) { parseCourseActivities(page, "线性代数A", now) }
        }
    }

    private fun parse(vararg rows: String) = parseCourseActivities(
        """{"result":1,"data":{"activeList":[${rows.joinToString()}]}}""", "线性代数A", now,
    )

    private fun row(
        id: Int, start: Long, type: Int = 14, status: Int = 1,
        attendees: Int = 0, userStatus: Int = 1, end: Long? = null,
    ) = buildString {
        append("{\"id\":$id,\"startTime\":$start,\"activeType\":$type,\"status\":$status")
        append(",\"attendNum\":$attendees,\"userStatus\":$userStatus")
        if (end != null) append(",\"endTime\":$end")
        append('}')
    }
}
