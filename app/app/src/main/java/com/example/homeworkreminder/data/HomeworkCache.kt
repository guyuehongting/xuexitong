package com.example.homeworkreminder.data

import com.example.homeworkreminder.net.ChaoxingApi
import com.example.homeworkreminder.ui.HomeworkPage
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
        val courseId: String? = null,
        val classId: String? = null,
        val workId: String? = null,
        /** 列表页状态（TaskStatus.name）。老缓存没有该字段时按 UNKNOWN 处理，不参与浮点。 */
        val status: String = "UNKNOWN",
        val remainingMillis: Long = 0,
    )

    /** 不透明所有者标记；演示模式下用作无账号时的本地缓存键。 */
    internal val ownerMarker: String get() = owner

    fun matches(account: String): Boolean = matchesOwner(ownerKey(account))

    fun matchesOwner(marker: String): Boolean = owner == marker

    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun from(account: String, snapshot: ChaoxingApi.Snapshot) = HomeworkCache(
            ownerKey(account), snapshot.courses,
            snapshot.tasks.map { task ->
                val ids = HomeworkPage.detailIds(task.mobileDetailUrl)?.takeIf { it.courseId == task.courseId }
                Entry(
                    task.title, task.courseName.ifBlank { "课程 ${task.courseId}" }, task.deadline, task.deadlineText,
                    reminderId = reminderKey(account, task.key),
                    // 即使没有已验证的详情链接，也要知道冷启动补链该查哪门课。
                    courseId = task.courseId.takeIf(String::isNotBlank), classId = ids?.classId, workId = ids?.workId,
                    status = task.status,
                    remainingMillis = task.remainingMillis,
                )
            },
            syncedAtMillis = snapshot.syncedAtMillis.takeIf { it > 0 },
        )

        fun decode(value: String?): HomeworkCache? = value?.let {
            runCatching { Json.decodeFromString<HomeworkCache>(it) }.getOrNull()
        }

        fun reminderKey(account: String, taskKey: String): String = ownerKey("reminder\u0000$account\u0000$taskKey")

        fun ownerKey(account: String): String = MessageDigest.getInstance("SHA-256")
            .digest(account.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
