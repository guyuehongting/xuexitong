package com.example.homeworkreminder.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class Notice(
    val key: String,
    val title: String,
    val course: String,
    val timeLabel: String?,
    val hasStableId: Boolean,
)

@Serializable
internal data class NoticeSnapshot(
    val syncedAtMillis: Long,
    val items: List<Notice>,
    val seenKeys: Set<String>,
    val readKeys: Set<String> = emptySet(),
) {
    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(value: String?): NoticeSnapshot? =
            value?.let { runCatching { Json.decodeFromString<NoticeSnapshot>(it) }.getOrNull() }
    }
}

internal data class InboxNotice(
    val sourceId: String,
    val sourceName: String,
    val notice: Notice,
    val isRead: Boolean = false,
)

internal val demoInbox = listOf(
    InboxNotice("exam", "考试", Notice("demo-exam", "数据库原理期末考试", "数据库原理",
        "开始时间 12月18日 09:00", true)),
    InboxNotice("general", "其他通知", Notice("demo-general", "实验课教室调整", "计算机网络",
        "发布时间 12月7日 14:30", true), isRead = true),
)
