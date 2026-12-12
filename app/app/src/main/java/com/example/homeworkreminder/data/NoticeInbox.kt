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
    /** 活动结束时间；为空表示不确定，按「未知」对待。 */
    val endTimeMillis: Long? = null,
    /** 活动开始时间；详情页需要它才能说清「什么时候开始的」。旧快照没有，允许为空。 */
    val startTimeMillis: Long? = null,
    /** 采到时就已结束或已参与：照常入收件箱、照常发通知，只是通知文案会标一句「已结束」。 */
    val expired: Boolean = false,
    // 旧快照没有课程定位参数，仍须能恢复已读状态和通知正文。
    val courseId: String? = null,
    val classId: String? = null,
    val cpi: String? = null,
    /** 考试而不是课程活动。收件箱按课程分组后，考试要排在该课程最上面。 */
    val isExam: Boolean = false,
    /** 活动类型决定详情页入口；旧快照缺少该字段时仍可恢复。 */
    val activeType: Int? = null,
)

@Serializable
internal data class NoticeSnapshot(
    val syncedAtMillis: Long,
    val items: List<Notice>,
    val seenKeys: Set<String>,
    val readKeys: Set<String> = emptySet(),
) {
    fun encode(): String = json.encodeToString(this)

    companion object {
        // 快照由不同版本写入，新增字段不应使旧版本丢弃整份数据。
        private val json = Json { ignoreUnknownKeys = true }

        fun decode(value: String?): NoticeSnapshot? {
            if (value == null) return null
            return runCatching { json.decodeFromString<NoticeSnapshot>(value) }.getOrNull()
                ?: runCatching {
                    // 通知正文能重新抓取，已读和已投递记录丢了就无法恢复。
                    val metadata = json.decodeFromString<SnapshotMetadata>(value)
                    NoticeSnapshot(metadata.syncedAtMillis, emptyList(), metadata.seenKeys, metadata.readKeys)
                }.getOrNull()
        }

        @Serializable
        private data class SnapshotMetadata(
            val syncedAtMillis: Long,
            val seenKeys: Set<String>,
            val readKeys: Set<String> = emptySet(),
        )
    }
}

internal data class InboxNotice(
    val sourceId: String,
    val sourceName: String,
    val notice: Notice,
    val isRead: Boolean = false,
)

internal val demoInbox = listOf(
    InboxNotice("activity", "课程通知", Notice("activity:8000184566599", "11.8签到", "线性代数A",
        "11-08 18:40", true, expired = true)),
    InboxNotice("activity", "课程通知", Notice("activity:7000182405525", "二维码签到", "马克思主义基本原理",
        "11-26 12:10", true, expired = true), isRead = true),
    InboxNotice("exam", "考试", Notice("demo-exam", "数据库原理期末考试", "数据库原理",
        "开始时间 12月18日 09:00", true)),
    InboxNotice("general", "其他通知", Notice("demo-general", "实验课教室调整", "计算机网络",
        "发布时间 12月7日 14:30", true), isRead = true),
)

internal fun demoInboxWithReadKeys(readKeys: Collection<String>): List<InboxNotice> =
    demoInbox.map { it.copy(isRead = it.isRead || it.notice.key in readKeys) }
