package com.example.homeworkreminder.data

import okhttp3.HttpUrl.Companion.toHttpUrl

// 同课程的不同教学班不能共用通知。旧条目按来源和名称兜底，避免同名课程与考试串组。
internal fun groupNoticesByCourse(entries: List<InboxNotice>): Map<String, List<InboxNotice>> =
    entries.groupBy { entry ->
        entry.notice.courseId?.takeIf(String::isNotBlank)?.let { courseId ->
            val classId = entry.notice.classId?.takeIf(String::isNotBlank)
            if (classId == null) "course:$courseId" else "course:$courseId:$classId"
        }
            ?: "source:${entry.sourceId.length}:${entry.sourceId}:${entry.notice.course}"
    }

internal fun discoveredNoticeTag(owner: String, group: String): String = "notice:$owner:$group"

/**
 * 新作业通知的 tag：按「这一批新作业」区分。
 * 用固定 tag 时，同一天第二次新作业会被系统当成静默更新，通知栏里看不到；
 * 同一批重复同步仍落到同一个 tag，不会重复提醒。
 */
internal fun newHomeworkTag(owner: String, batch: String): String = "homework-new:$owner:$batch"

internal fun discoveredCourseGroups(entries: List<InboxNotice>): Map<String, List<InboxNotice>> =
    groupNoticesByCourse(entries.filterNot { it.notice.expired }).mapValues { (_, group) ->
        // 保留同步层给出的时间顺序，只截取通知栏的展示数量，不影响收件箱。
        group.distinctBy { it.notice.key }.take(3)
    }

internal fun Notice.courseActivitiesUrl(): String? {
    val course = courseId?.takeIf(String::isNotBlank) ?: return null
    val section = classId?.takeIf(String::isNotBlank) ?: return null
    // 课程列表沿用抓取时的参数，并由 URL 构造器编码课程名及查询值。
    return "https://widget-course.chaoxing.com/widget/weixin/stucourse/index".toHttpUrl().newBuilder()
        .addQueryParameter("courseId", course)
        .addQueryParameter("backType", "1")
        .addQueryParameter("classId", section)
        .addQueryParameter("from", "")
        .addQueryParameter("courseName", this.course)
        .addQueryParameter("cpi", cpi.orEmpty())
        .build().toString()
}

/** 收件箱只留最近两个月，再早的活动学习通那边也翻不到，留着只会把页面撑长。 */
internal const val NOTICE_RETENTION_MILLIS = 60L * 24 * 60 * 60 * 1000

/**
 * 排序用的时间戳。开始时间优先——活动可能还没结束，但「什么时候发生的」更稳定；
 * 旧快照没有开始时间时退回结束时间，两者都没有才给 0。
 */
internal fun noticeTimeMillis(notice: Notice): Long =
    notice.startTimeMillis ?: notice.endTimeMillis ?: 0L

/**
 * 通知栏里的一行文案：标题 · 时间。
 * 已结束的活动补一句「已结束」——签到只有几分钟窗口，通知到的时候往往已经晚了。
 */
internal fun noticeNotificationLine(notice: Notice): String =
    listOfNotNull(notice.title, notice.timeLabel).joinToString(" · ") +
        if (notice.expired) "（已结束）" else ""

/**
 * 按课程分组，但顺序全部按时间走：
 * 组内按时间倒序，组之间按各组最新一条的时间倒序。
 * 旧的 [groupNoticesByCourse] 保持原样，通知投递那边依赖它的插入顺序。
 */
internal fun sortedNoticeGroups(entries: List<InboxNotice>): List<Pair<String, List<InboxNotice>>> =
    groupNoticesByCourse(entries)
        // 组内考试置顶，其余按时间倒序。考试没有时间字段，混在时间序列里会被排到最后，
        // 而考试恰恰是最不能错过的那条。
        .mapValues { (_, group) ->
            group.sortedWith(
                compareByDescending<InboxNotice> { it.notice.isExam }
                    .thenByDescending { noticeTimeMillis(it.notice) },
            )
        }
        .toList()
        .sortedByDescending { (_, group) -> group.maxOfOrNull { noticeTimeMillis(it.notice) } ?: 0L }

/**
 * 裁掉两个月以外的条目。时间未知（0）的保留——没有证据说明它旧，宁可多显示一条。
 * seenKeys / readKeys 不跟着裁：裁掉会让「暂时消失又回来」的活动被当成新通知重复弹。
 */
internal fun pruneOldNotices(items: List<Notice>, nowMillis: Long): List<Notice> =
    items.filter {
        val at = noticeTimeMillis(it)
        at == 0L || nowMillis - at <= NOTICE_RETENTION_MILLIS
    }

/** 组头用的相对日期：今天 / 昨天 / N 天前 / 9月30日。 */
internal fun relativeDayLabel(millis: Long, nowMillis: Long): String? {
    if (millis <= 0L) return null
    val zone = java.time.ZoneId.systemDefault()
    val day = java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val today = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    return when {
        day == today -> "今天"
        day == today.minusDays(1) -> "昨天"
        day.isAfter(today.minusDays(7)) -> "${java.time.temporal.ChronoUnit.DAYS.between(day, today)} 天前"
        day.year == today.year -> "${day.monthValue}月${day.dayOfMonth}日"
        else -> "${day.year}年${day.monthValue}月${day.dayOfMonth}日"
    }
}

// 演示数据和未登录状态没有可用的学习通会话，只有本地详情可读。
// 目标既可能是活动详情也可能是课程列表，所以名字不再绑定「课程」。
internal fun canOpenNoticePage(targetUrl: String?, signedIn: Boolean, demo: Boolean): Boolean =
    targetUrl != null && signedIn && !demo
