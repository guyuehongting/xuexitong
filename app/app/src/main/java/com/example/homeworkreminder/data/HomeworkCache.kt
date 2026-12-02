package com.example.homeworkreminder.data

import com.example.homeworkreminder.net.ChaoxingApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** Offline display fields and an opaque B5 alarm key; never serialize links or request keys. */
@Serializable
internal data class HomeworkCache(
    private val owner: String,
    val courses: Int,
    val tasks: List<Entry>,
    val syncedAtMillis: Long? = null,
) {
    @Serializable
    data class Entry(
        val title: String,
        val courseName: String,
        val deadline: Long,
        val deadlineText: String,
        val reminderId: String? = null,
    )

    fun matches(account: String): Boolean = matchesOwner(ownerKey(account))

    fun matchesOwner(marker: String): Boolean = owner == marker

    fun encode(): String = Json.encodeToString(this)

    companion object {
        private val cacheDecoder = Json { ignoreUnknownKeys = true }
        fun from(account: String, snapshot: ChaoxingApi.Snapshot) = HomeworkCache(
            ownerKey(account), snapshot.courses,
            snapshot.tasks.map { task ->
                Entry(
                    task.title, task.courseName.ifBlank { "课程 ${task.courseId}" }, task.deadline, task.deadlineText,
                    reminderId = reminderKey(account, task.key),
                )
            },
            syncedAtMillis = snapshot.syncedAtMillis.takeIf { it > 0 },
        )

        fun decode(value: String?): HomeworkCache? = value?.let {
            runCatching { cacheDecoder.decodeFromString<HomeworkCache>(it) }.getOrNull()
        }

        fun reminderKey(account: String, taskKey: String): String = ownerKey("reminder\u0000$account\u0000$taskKey")

        fun ownerKey(account: String): String = MessageDigest.getInstance("SHA-256")
            .digest(account.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
