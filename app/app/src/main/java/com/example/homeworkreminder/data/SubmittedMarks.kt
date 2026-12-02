package com.example.homeworkreminder.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class SubmittedMark(
    val reminderId: String, val title: String, val courseName: String,
    val deadline: Long, val deadlineText: String, val submittedAt: Long,
    val courseId: String = "", val classId: String = "", val workId: String = "",
    val detailUrl: String = "", val answerUrl: String = "",
)

@Serializable
internal data class SubmittedMarkTable(val owner: String, val marks: List<SubmittedMark>) {
    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(value: String?): SubmittedMarkTable? = value?.let {
            runCatching { Json.decodeFromString<SubmittedMarkTable>(it) }.getOrNull()
        }
    }
}

internal class SubmittedMarks(private val prefs: Prefs, account: String) {
    private val owner = HomeworkCache.ownerKey(account)

    fun all(): List<SubmittedMark> = synchronized(prefs) { prefs.submittedMarks(owner) }

    fun put(mark: SubmittedMark): Boolean = synchronized(prefs) {
        prefs.saveSubmittedMarks(SubmittedMarkTable(owner, all().filterNot { it.reminderId == mark.reminderId } + mark))
    }

    fun remove(reminderId: String): Boolean = removeAll(setOf(reminderId))

    fun removeAll(ids: Set<String>): Boolean = synchronized(prefs) {
        ids.isEmpty() || prefs.saveSubmittedMarks(SubmittedMarkTable(owner, all().filterNot { it.reminderId in ids }))
    }

    fun pruneExpired(now: Long): List<SubmittedMark> = synchronized(prefs) {
        val (expired, active) = all().partition { it.deadline > 0 && it.deadline < now }
        if (expired.isNotEmpty()) prefs.saveSubmittedMarks(SubmittedMarkTable(owner, active))
        expired
    }
}
