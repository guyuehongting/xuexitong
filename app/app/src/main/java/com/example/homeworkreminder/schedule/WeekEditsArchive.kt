package com.example.homeworkreminder.schedule

import kotlinx.serialization.json.Json

/**
 * 逐格编辑落盘的最小接口：只按文件名读写文本，不依赖 Android Context。
 * 这样「写盘 → 重建读取 → 网格应用」的往返可以在普通单元测试里用内存实现跑完整条链路。
 */
internal interface WeekEditsStore {
    fun read(name: String): String?
    fun write(name: String, text: String)
}

/**
 * 某一周的逐格编辑存档：文件名、读写规则、校验都在这里，读写因此天然对称。
 * 新格式优先；没有时把旧的单次调课迁移成等价逐格编辑（不改动旧文件与原始记录）。
 */
internal class WeekEditsArchive(
    private val store: WeekEditsStore,
    private val legacy: suspend (ScheduleSource, Int) -> WeeklyAdjustment?,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun read(source: ScheduleSource, week: Int): List<WeeklyCellEdit> {
        val stored = store.read(fileName(source, week))
            ?.let { text -> runCatching { json.decodeFromString<WeeklyCellEdits>(text) }.getOrNull() }
        if (stored != null) return if (stored.week == week) WeeklyEdits.sanitize(stored.edits) else emptyList()
        return WeeklyEdits.migrate(source.review, week, legacy(source, week))
    }

    /** 整体原子保存；空列表等于把这一周（包括从旧调课迁移来的编辑）重置回原课表。 */
    suspend fun save(source: ScheduleSource, week: Int, edits: List<WeeklyCellEdit>) {
        store.write(fileName(source, week), encode(week, edits))
    }

    /** 存档只按来源 + 周次定位，换进程重建后读到的还是同一份内容。 */
    fun fileName(source: ScheduleSource, week: Int): String {
        require(week in 1..source.review.totalWeeks) { "第 $week 周不在 1–${source.review.totalWeeks} 之间。" }
        require(source.id == "built-in" || source.id.matches(SOURCE_ID)) { "课表来源标识无效。" }
        return "${source.id}-$week.json"
    }

    internal fun encode(week: Int, edits: List<WeeklyCellEdit>): String =
        json.encodeToString(WeeklyCellEdits.serializer(), WeeklyCellEdits(week, WeeklyEdits.normalize(edits)))

    private companion object {
        val SOURCE_ID = Regex("[0-9a-f]{64}")
    }
}
