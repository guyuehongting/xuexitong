package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Notice

/** 返回一个完整快照。页面、分页或字段无法确认时抛出 IOException。 */
internal interface NoticeSource {
    val id: String
    val name: String
    val enabled: Boolean
    suspend fun fetch(api: ChaoxingApi): List<Notice>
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
