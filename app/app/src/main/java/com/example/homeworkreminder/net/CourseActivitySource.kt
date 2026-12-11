package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Notice
import kotlinx.coroutines.ensureActive
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal object CourseActivitySource : NoticeSource {
    override val id = "activity"
    override val name = "课程通知"
    override val enabled = true

    override suspend fun fetch(api: ChaoxingApi): List<Notice> = fetchWithCompleteness(api).items

    override suspend fun fetchWithCompleteness(api: ChaoxingApi): NoticeFetch {
        val courses = api.fetchNoticeCourses()
        val notices = mutableListOf<Notice>()
        var successfulCourses = 0
        var lastFailure: IOException? = null
        for (course in courses) {
            coroutineContext.ensureActive()
            try {
                notices += api.fetchCourseActivities(course)
                successfulCourses++
            } catch (failure: HomeworkSessionChanged) {
                throw failure
            } catch (failure: IOException) {
                coroutineContext.ensureActive()
                lastFailure = failure
            }
        }
        // 全部失败时保留原快照，避免把接口错误当成没有活动。
        if (successfulCourses == 0) lastFailure?.let { throw it }
        // 每一门课各自只保留前 40 条，拼起来仍是「课程顺序优先」。
        // 收件箱看起来像按时间排，这里也按活动是否结束、发生时间排，让新的在前。
        return NoticeFetch(
            notices.sortedWith(compareBy({ it.expired }, { -(it.endTimeMillis ?: 0L) })),
            // 有课程失败时只是部分结果，调用方要拿它和旧快照合并而不是覆盖。
            complete = successfulCourses == courses.size,
        )
    }
}
