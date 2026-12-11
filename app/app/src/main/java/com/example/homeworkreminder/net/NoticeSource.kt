package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Notice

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

internal class ExamNoticeSource(override val enabled: Boolean = false) : NoticeSource {
    override val id = "exam"
    override val name = "考试"

    // 仓库里的 goTask 样本只有作业，尚无真实样本确认 taskType 的字段和值。
    // 解析只接受显式类型，保留给合成测试，确认真实结构前保持关闭。
    override suspend fun fetch(api: ChaoxingApi): List<Notice> =
        api.fetchNoticeCourses().flatMap { course -> api.fetchExamRows(course).mapNotNull { it.notice } }
}

internal object GeneralNoticeSource : NoticeSource {
    override val id = "general"
    override val name = "其他通知"
    override val enabled = false

    // 等官方只读页面和脱敏样本确认后，再补请求及解析。
    override suspend fun fetch(api: ChaoxingApi): List<Notice> = throw UnrecognizedPage()
}

internal val noticeSources: List<NoticeSource> = listOf(CourseActivitySource, ExamNoticeSource(), GeneralNoticeSource)
