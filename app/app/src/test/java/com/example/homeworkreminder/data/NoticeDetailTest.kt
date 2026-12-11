package com.example.homeworkreminder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * 详情页的口径测试。
 *
 * 通知点开后进的是应用内页面，不再依赖学习通网页，所以「这条活动现在什么状态、
 * 还有没有剩余时间」必须由本地数据算准，否则用户看到的就是一句空话。
 */
class NoticeDetailTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z").toEpochMilli()

    private fun notice(
        expired: Boolean = false,
        end: Long? = null,
        courseId: String? = "266156007",
        classId: String? = "153319764",
    ) = Notice(
        key = "activity:1",
        title = "11.8签到",
        course = "线性代数A",
        timeLabel = "11-08 18:40",
        hasStableId = true,
        endTimeMillis = end,
        expired = expired,
        courseId = courseId,
        classId = classId,
    )

    @Test fun closedActivitySaysItIsOnlyForLooking() {
        val detail = noticeDetail(notice(expired = true, end = now - 60_000), "课程通知", now)
        assertEquals(NoticeState.CLOSED, detail.state)
        assertEquals("已结束，仅供翻阅", detail.windowLabel)
    }

    @Test fun joinedButStillRunningIsDoneNotClosed() {
        // 签到类已参与会被标 expired，但结束时间还在未来。
        // 这时说「已结束」是骗人的：活动还在进行，只是我不用再动手。
        val detail = noticeDetail(notice(expired = true, end = now + 600_000), "课程通知", now)
        assertEquals(NoticeState.DONE, detail.state)
        assertEquals("已完成", detail.stateLabel)
        assertEquals("已参与或已处理，不再提醒", detail.windowLabel)
    }

    @Test fun expiredWithoutEndTimeIsDoneNotClosed() {
        // 旧快照没有结束时间，expired 只说明不用提醒了，不能断言活动已结束。
        val detail = noticeDetail(notice(expired = true), "课程通知", now)
        assertEquals(NoticeState.DONE, detail.state)
    }

    @Test fun openActivityShowsRemainingTime() {        val detail = noticeDetail(notice(end = now + 90 * 60_000), "课程通知", now)
        assertEquals(NoticeState.OPEN, detail.state)
        assertEquals("还剩 1 小时 30 分钟", detail.windowLabel)
    }

    @Test fun futureStartIsUpcomingEvenWithNoEnd() {
        val detail = noticeDetail(notice(), "课程通知", now, startMillis = now + 60_000)
        assertEquals(NoticeState.UPCOMING, detail.state)
        assertEquals("还没开始", detail.windowLabel)
    }

    @Test fun unknownTimesDoNotInventAWindow() {
        val detail = noticeDetail(notice(), "课程通知", now)
        assertEquals(NoticeState.OPEN, detail.state)
        assertNull(detail.windowLabel)
        assertNull(detail.startLabel)
        // 什么时间都没有时只能说「发出过」，不能硬说「进行中」。
        assertEquals("已发布", detail.stateLabel)
    }

    @Test fun openActivityWithEndTimeKeepsOngoingLabel() {
        val detail = noticeDetail(notice(end = now + 60_000), "课程通知", now)
        assertEquals("进行中", detail.stateLabel)
        assertEquals("还剩 1 分钟", detail.windowLabel)
    }

    @Test fun knownStartTimeIsReportedInsteadOfUnknown() {
        // 快照里本来就有开始时间，详情页必须把它显示出来，不能谎报「未公布」。
        val detail = noticeDetail(notice(), "课程通知", now, startMillis = now - 3_600_000)
        assertEquals("已发布", detail.stateLabel)
        assertEquals("结束时间未公布", detail.windowLabel)
        assertEquals("12-09 19:00", detail.startLabel)
    }

    @Test fun courseUrlNeedsBothIds() {
        // 缺班级编号时课程页拼不出来，详情页就不给「去学习通」这个出口。
        assertNull(noticeDetail(notice(classId = null), "课程通知", now).courseUrl)
        assertEquals(
            "https://widget-course.chaoxing.com/widget/weixin/stucourse/index?courseId=266156007" +
                "&backType=1&classId=153319764&from=&courseName=%E7%BA%BF%E6%80%A7%E4%BB%A3%E6%95%B0A&cpi=",
            noticeDetail(notice(), "课程通知", now).courseUrl,
        )
    }

    @Test fun remainingTimeUsesReadableUnits() {
        assertEquals("不到 1 分钟", formatRemaining(30_000))
        assertEquals("45 分钟", formatRemaining(45 * 60_000))
        assertEquals("2 小时 5 分钟", formatRemaining(125 * 60_000))
        assertEquals("1 天 3 小时", formatRemaining(27 * 60 * 60_000))
    }

    @Test fun timeLabelOmitsYearWithinTheSameYear() {
        val sameYear = Instant.parse("2026-03-05T02:07:00Z").toEpochMilli()
        val reference = Instant.parse("2026-12-09T00:00:00Z").toEpochMilli()
        assertEquals("03-05 10:07", formatNoticeTime(sameYear, reference))
        val otherYear = Instant.parse("2025-03-05T02:07:00Z").toEpochMilli()
        assertEquals("2025-03-05 10:07", formatNoticeTime(otherYear, reference))
    }
}