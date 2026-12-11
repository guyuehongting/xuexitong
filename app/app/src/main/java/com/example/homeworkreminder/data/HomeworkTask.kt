package com.example.homeworkreminder.data

/** 学习通作业状态。列表页 status 属性：1 未交 2 已过期 3 待批阅 4 已完成 */
enum class TaskStatus { TODO, EXPIRED, SUBMITTED, GRADED, UNKNOWN }

enum class SubmitState { NOT_SUBMITTED, SUBMITTED, UNKNOWN }

private val submittedMarkers = listOf("待批阅", "等待教师批阅", "已提交", "已交", "已完成", "已批阅", "待互评", "已互评")
private val unsubmittedMarkers = listOf("未交", "未提交", "未完成", "待提交", "待交", "未开始", "待重做", "重做", "继续作答")

internal fun submitStateOf(statusCode: Int?, statusText: String): SubmitState = when {
    statusCode == 1 -> SubmitState.NOT_SUBMITTED
    statusCode == 3 || statusCode == 4 -> SubmitState.SUBMITTED
    submittedMarkers.any { it in statusText } -> SubmitState.SUBMITTED
    statusCode == 2 || unsubmittedMarkers.any { it in statusText } -> SubmitState.NOT_SUBMITTED
    else -> submitStateFromStored(statusFromText(statusText.trim()).name)
}

internal fun submitStateFromStored(status: String): SubmitState = when (status) {
    TaskStatus.TODO.name, TaskStatus.EXPIRED.name -> SubmitState.NOT_SUBMITTED
    TaskStatus.SUBMITTED.name, TaskStatus.GRADED.name -> SubmitState.SUBMITTED
    else -> SubmitState.UNKNOWN
}

data class HomeworkTask(
    /** 课程、班级和作业 ID（没有 ID 时用详情地址区分）。 */
    val key: String,
    val courseId: String,
    val courseName: String,
    val title: String,
    val status: String = "UNKNOWN",
    val url: String = "",
    val publishText: String = "",
    /** 截止时间（毫秒），0 表示未知 */
    val deadline: Long = 0,
    val deadlineText: String = "",
    /** 列表页“剩余N小时M分钟”换算的毫秒数；只用于校验详情页年份，不当作截止时间 */
    val remainingMillis: Long = 0,
    /** 详情页自己给出的答题页地址；只留在内存，不写入缓存。 */
    val answerUrl: String = "",
    val mobileDetailUrl: String? = null,
) {
    val isTodo: Boolean get() = status == TaskStatus.TODO.name
}

data class Course(
    val courseId: String,
    val classId: String,
    val name: String,
    // 活动列表接口靠 cpi 定位这次开课，缺它时大多数课只回空列表，这门课的通知就全丢了。
    // 老页面不提供这个值，留空即退回原来的行为。
    val cpi: String = "",
)

fun statusFromCode(code: Int?): TaskStatus = when (code) {
    1 -> TaskStatus.TODO
    2 -> TaskStatus.EXPIRED
    3 -> TaskStatus.SUBMITTED
    4 -> TaskStatus.GRADED
    else -> TaskStatus.UNKNOWN
}

/** 只有文字没有 status 属性时的兜底判断 */
fun statusFromText(text: String): TaskStatus = when {
    text in setOf("未交", "未提交", "做作业", "继续作答", "去完成", "未完成", "待提交", "待交", "未开始", "待重做", "重做") -> TaskStatus.TODO
    text in setOf("已完成", "已批阅", "完成") -> TaskStatus.GRADED
    // 待互评/已互评是提交后的同伴互评阶段，仍属于已交，不会再次提醒。
    text in setOf("待批阅", "等待教师批阅", "已提交", "已交", "待互评", "已互评") -> TaskStatus.SUBMITTED
    text in setOf("已过期", "过期", "已结束", "已截止", "逾期", "已逾期") -> TaskStatus.EXPIRED
    else -> TaskStatus.UNKNOWN
}
