package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Notice
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * 一次抓取的结果。complete = false 表示只拿到部分课程（例如某几门课请求失败），
 * 这种结果不能拿来覆盖旧快照，否则别的课程的通知会被抹掉。
 */
internal data class NoticeFetch(val items: List<Notice>, val complete: Boolean = true)

/** 返回一个完整快照。页面、分页或字段无法确认时抛出 IOException。 */
internal interface NoticeSource {
    val id: String
    val name: String
    val enabled: Boolean
    suspend fun fetch(api: ChaoxingApi): List<Notice>

    /** 默认视为完整抓取；逐门课循环的来源可以覆盖它上报「只拿到一部分」。 */
    suspend fun fetchWithCompleteness(api: ChaoxingApi): NoticeFetch = NoticeFetch(fetch(api))
}

internal class ExamNoticeSource(override val enabled: Boolean = true) : NoticeSource {
    override val id = "exam"
    override val name = "考试"

    override suspend fun fetch(api: ChaoxingApi): List<Notice> = fetchWithCompleteness(api).items

    /**
     * 考试列表是逐门课一个接口，44 门课串行要十几秒，所以限并发 4。
     * 某几门课读失败只当作部分结果，不能因此把其余课程的考试从收件箱抹掉。
     */
    override suspend fun fetchWithCompleteness(api: ChaoxingApi): NoticeFetch {
        val courses = api.fetchNoticeCourses()
        val gate = Semaphore(EXAM_CONCURRENCY)
        var failed = 0
        val notices = coroutineScope {
            courses.map { course ->
                async {
                    gate.withPermit {
                        coroutineContext.ensureActive()
                        try {
                            api.fetchCourseExams(course)
                        } catch (failure: HomeworkSessionChanged) {
                            throw failure
                        } catch (failure: IOException) {
                            coroutineContext.ensureActive()
                            failed++
                            emptyList()
                        }
                    }
                }
            }.awaitAll().flatten()
        }
        // 全部失败时保留原快照，别把接口错误当成「一门课都没考试」。
        if (failed == courses.size) throw IOException("考试列表全部读取失败")
        return NoticeFetch(notices, complete = failed == 0)
    }

    private companion object {
        const val EXAM_CONCURRENCY = 4
    }
}

internal object GeneralNoticeSource : NoticeSource {
    override val id = "general"
    override val name = "其他通知"
    override val enabled = false

    // 等官方只读页面和脱敏样本确认后，再补请求及解析。
    override suspend fun fetch(api: ChaoxingApi): List<Notice> = throw UnrecognizedPage()
}

internal val noticeSources: List<NoticeSource> = listOf(CourseActivitySource, ExamNoticeSource(), GeneralNoticeSource)
