package com.example.homeworkreminder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoticeActivityUrlTest {
    private fun notice(type: Int?) = Notice(
        key = "activity:123", title = "活动", course = "课程", timeLabel = null, hasStableId = true,
        courseId = "c+1", classId = "g/2", activeType = type,
    )

    private fun assertMobile(type: Int, pathAndQuery: String) {
        // 用保留字符检查参数编码，避免账号值被解释成额外的查询参数。
        assertEquals("https://mobilewx.chaoxing.com/widget/weixin/$pathAndQuery", notice(type).activityDetailUrl("u&1"))
    }

    @Test fun signIn() {
        assertMobile(2, "sign/stuSignController/preSign?activeId=123&puid=u%261")
    }

    @Test fun alternateSignIn() {
        assertMobile(74, "sign/stuSignController/preSign?activeId=123&puid=u%261")
    }

    @Test fun poll() {
        assertMobile(43, "qvote/stuqvote/preVote?activeId=123&puid=u%261")
    }

    @Test fun pickStudent() {
        assertMobile(11, "pick/stuPickController/prePick?activeId=123&puid=u%261")
    }

    @Test fun drawLots2() {
        assertMobile(59, "pick/stuDrawLotsController/stuShowDrawLots2?activeId=123&puid=u%261&DB_STRATEGY=PRIMARY_KEY&STRATEGY_PARA=activeId")
    }

    @Test fun drawLots4() {
        assertMobile(80, "pick/stuDrawLotsController/stuShowDrawLots4?activeId=123&puid=u%261&classId=g%2F2&courseId=c%2B1&DB_STRATEGY=PRIMARY_KEY&STRATEGY_PARA=activeId")
    }

    @Test fun quickAnswer() {
        assertMobile(4, "answer/stuAnswerController/preAnswer?activeId=123&puid=u%261")
    }

    @Test fun classExercise() {
        assertMobile(42, "vote/stuVoteController/preVote?activeId=123&puid=u%261")
    }

    @Test fun questionnaire() {
        assertMobile(14, "vote/stuVoteController/preVote?activeId=123&puid=u%261")
    }

    @Test fun score() {
        assertMobile(23, "score/stuScoreController/queryScore?activeId=123&puid=u%261")
    }

    @Test fun announcementOmitsUid() {
        assertEquals("https://mobilelearn.chaoxing.com/widget/notice/noticeView?activeId=123", notice(45).activityDetailUrl("u1"))
    }

    @Test fun missingTypeFallsBack() {
        assertNull(notice(null).activityDetailUrl())
    }

    @Test fun unsupportedTypesFallBack() {
        listOf(5, 48, 44, 46, 51, 35, 57, 64, 69, 77, 999).forEach {
            assertNull(notice(it).activityDetailUrl())
        }
    }

    @Test fun invalidActivityKeyFallsBack() {
        listOf("123", "other:123", "activity:", "activity:12a", "other:activity:123", "activity:１２３").forEach {
            assertNull(notice(2).copy(key = it).activityDetailUrl())
        }
    }

    @Test fun missingUidOmitsPuid() {
        assertEquals("https://mobilewx.chaoxing.com/widget/weixin/sign/stuSignController/preSign?activeId=123", notice(2).activityDetailUrl())
    }

    @Test fun drawLots4RequiresClassAndCourse() {
        assertNull(notice(80).copy(classId = null).activityDetailUrl())
        assertNull(notice(80).copy(courseId = "").activityDetailUrl())
    }

    private fun inbox(key: String, type: Int?, read: Boolean) = InboxNotice(
        "activity", "课程通知",
        notice(type).copy(key = key, title = key), isRead = read,
    )

    private fun signUrl(id: String) =
        "https://mobilewx.chaoxing.com/widget/weixin/sign/stuSignController/preSign?activeId=$id&puid=u1"

    @Test fun preloadPrefersFirstUnread() {
        val notices = listOf(
            inbox("activity:1", 2, read = true),
            inbox("activity:2", 2, read = false),
            inbox("activity:3", 2, read = false),
        )
        assertEquals(signUrl("2"), preloadTarget(notices, "u1"))
    }

    @Test fun preloadFallsBackToFirstReachableWhenAllRead() {
        val notices = listOf(
            inbox("activity:1", 2, read = true),
            inbox("activity:2", 2, read = true),
        )
        assertEquals(signUrl("1"), preloadTarget(notices, "u1"))
    }

    @Test fun preloadSkipsUnreadWithoutDetailPage() {
        // 讨论/章节这类没有直达链接的未读通知不能占位，否则预取就白花了。
        val notices = listOf(
            inbox("activity:1", 5, read = false),
            inbox("activity:2", 2, read = true),
        )
        assertEquals(signUrl("2"), preloadTarget(notices, "u1"))
    }

    @Test fun preloadGivesUpWhenNothingReachable() {
        assertNull(preloadTarget(listOf(inbox("activity:1", 5, read = false)), "u1"))
        assertNull(preloadTarget(emptyList(), "u1"))
    }

    @Test fun preloadSkipsDrawLotsMissingClassOrCourse() {
        // 80 型抽签缺 classId/courseId 时 activityDetailUrl 会返回 null，
        // 不能因为它未读就占住名额，否则预取变成一次空跑。
        val broken = InboxNotice(
            "activity", "课程通知",
            notice(80).copy(key = "activity:1", classId = null), isRead = false,
        )
        assertEquals(signUrl("2"), preloadTarget(listOf(broken, inbox("activity:2", 2, read = true)), "u1"))
    }

    @Test fun preloadWithoutAccountOmitsPuid() {
        // 账号还没读到也要能热缓存，只是不拼 puid。
        val notices = listOf(inbox("activity:1", 2, read = false))
        assertEquals(
            "https://mobilewx.chaoxing.com/widget/weixin/sign/stuSignController/preSign?activeId=1",
            preloadTarget(notices, null),
        )
    }
}
