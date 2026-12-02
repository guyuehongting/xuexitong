package com.example.homeworkreminder.ui

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.SubmitState
import com.example.homeworkreminder.data.TaskStatus
import com.example.homeworkreminder.data.submitStateFromStored

internal const val HALF_YEAR_MILLIS = 183L * 24 * 60 * 60 * 1000
internal const val CLOSED_GRACE_MILLIS = 7L * 24 * 60 * 60 * 1000
internal const val EXPIRED_UNSUBMITTED = "EXPIRED_UNSUBMITTED"

internal enum class HomeworkSection(val label: String, val emptyMessage: String) {
    PENDING("待完成", "没有待完成的作业"),
    COMPLETED("已完成", "没有已提交未截止的作业"),
    CLOSED("已截止", "没有已截止的作业"),
}

internal fun homeworkSectionOf(status: String, deadline: Long, now: Long): HomeworkSection? {
    if (deadline > now + HALF_YEAR_MILLIS) return null
    val expired = deadline > 0 && deadline < now
    return when {
        status == EXPIRED_UNSUBMITTED -> HomeworkSection.CLOSED.takeIf {
            deadline <= 0 || now - deadline <= CLOSED_GRACE_MILLIS
        }
        status == TaskStatus.SUBMITTED.name && !expired -> HomeworkSection.COMPLETED
        (status == TaskStatus.EXPIRED.name || status == TaskStatus.SUBMITTED.name) &&
            expired && now - deadline <= HALF_YEAR_MILLIS -> HomeworkSection.CLOSED
        status != TaskStatus.EXPIRED.name && submitStateFromStored(status) != SubmitState.SUBMITTED ->
            if (!expired) HomeworkSection.PENDING else HomeworkSection.CLOSED.takeIf { now - deadline <= CLOSED_GRACE_MILLIS }
        else -> null
    }
}

internal fun partitionHomework(tasks: List<HomeworkCache.Entry>, now: Long): Map<HomeworkSection, List<HomeworkCache.Entry>> =
    tasks.mapNotNull { task -> homeworkSectionOf(task.status, task.deadline, now)?.let { it to task } }
        .groupBy({ it.first }, { it.second })
