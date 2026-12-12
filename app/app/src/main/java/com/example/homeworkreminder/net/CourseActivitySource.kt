package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Notice
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
        // 活动接口与考试接口采用同一并发上限，避免一次同步压满服务端。
        val gate = Semaphore(4)
        val results = coroutineScope {
            courses.map { course ->
                async {
                    gate.withPermit {
                        coroutineContext.ensureActive()
                        try {
                            Result.success(api.fetchCourseActivities(course))
                        } catch (failure: HomeworkSessionChanged) {
                            throw failure
                        } catch (failure: IOException) {
                            coroutineContext.ensureActive()
                            Result.failure(failure)
                        }
                    }
                }
            }.awaitAll()
        }
        val successfulCourses = results.count { it.isSuccess }
        // 按课程列表顺序取最后一次失败，全部失败时让调用方保留旧快照。
        if (successfulCourses == 0) results.lastOrNull()?.getOrThrow()
        val notices = results.flatMap { it.getOrNull().orEmpty() }
        // 每一门课各自只保留前 40 条，拼起来仍是「课程顺序优先」。
        // 收件箱看起来像按时间排，这里也按活动是否结束、发生时间排，让新的在前。
        return NoticeFetch(
            notices.sortedWith(compareBy({ it.expired }, { -(it.endTimeMillis ?: 0L) })),
            // 有课程失败时只是部分结果，调用方要拿它和旧快照合并而不是覆盖。
            complete = successfulCourses == courses.size,
        )
    }
}
