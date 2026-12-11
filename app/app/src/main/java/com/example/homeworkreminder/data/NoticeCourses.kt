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
