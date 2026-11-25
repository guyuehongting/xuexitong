package com.example.homeworkreminder.data

/** 学习通作业状态。列表页 status 属性：1 未交 2 已过期 3 待批阅 4 已完成 */
enum class TaskStatus { TODO, EXPIRED, SUBMITTED, GRADED, UNKNOWN }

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
) {
    val isTodo: Boolean get() = status == TaskStatus.TODO.name
}

data class Course(
    val courseId: String,
    val classId: String,
    val name: String,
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
    text in setOf("未交", "未提交", "做作业", "继续作答", "去完成", "未完成") -> TaskStatus.TODO
    text in setOf("已完成", "已批阅", "完成") -> TaskStatus.GRADED
    text in setOf("待批阅", "等待教师批阅", "已提交", "已交") -> TaskStatus.SUBMITTED
    text in setOf("已过期", "过期", "已结束", "已截止") -> TaskStatus.EXPIRED
    else -> TaskStatus.UNKNOWN
}
