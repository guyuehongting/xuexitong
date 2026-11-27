package com.example.homeworkreminder.schedule

import kotlinx.serialization.Serializable

/**
 * 某一周某一格的手工内容。name/room/teacher 全空表示清空这一格；
 * 只要有一项有值就保存并显示，课名留空时排课与导出用 [WeeklyEdits.UNTITLED] 占位，
 * 但存档里仍然保持空串，重新打开编辑框仍是空的。
 */
@Serializable
internal data class WeeklyCellEdit(
    val day: Int,
    val period: Int,
    val name: String,
    val room: String,
    val teacher: String,
    val titleSizeSp: Int? = null,
    val roomSizeSp: Int? = null,
)

/** 一周的全部逐格编辑；空列表表示这一周没有编辑，回到原课表（含清掉旧的单次调课）。 */
@Serializable
internal data class WeeklyCellEdits(val week: Int, val edits: List<WeeklyCellEdit> = emptyList())

internal object WeeklyEdits {
    /** 只填了教室/教师时给排课与导出用的占位课名。 */
    const val UNTITLED = "未命名课程"
    private const val MIN_SIZE_SP = 6
    private const val MAX_SIZE_SP = 72

    /** 三个字段都空的格子代表清空。 */
    fun isBlank(edit: WeeklyCellEdit) = edit.name.isBlank() && edit.room.isBlank() && edit.teacher.isBlank()

    /** 读取存档用：丢掉坏格子，不影响其余编辑。 */
    fun sanitize(edits: List<WeeklyCellEdit>): List<WeeklyCellEdit> = cleaned(edits, strict = false)

    /** 保存用：坏格子直接报错，避免把界面状态写坏。 */
    fun normalize(edits: List<WeeklyCellEdit>): List<WeeklyCellEdit> = cleaned(edits, strict = true)

    private fun cleaned(edits: List<WeeklyCellEdit>, strict: Boolean): List<WeeklyCellEdit> {
        val cells = LinkedHashMap<Pair<Int, Int>, WeeklyCellEdit>()
        for (edit in edits) {
            val clean = edit.copy(
                name = edit.name.trim().take(60),
                room = edit.room.trim().take(120),
                teacher = edit.teacher.trim().take(40),
            )
            val valid = clean.day in 1..7 && isSchoolPeriodRange(clean.period, clean.period) &&
                listOf(clean.name, clean.room, clean.teacher).none { value -> value.any(Char::isISOControl) } &&
                clean.titleSizeSp.fits() && clean.roomSizeSp.fits()
            if (!valid) {
                if (strict) throw IllegalArgumentException("第 ${edit.day} 天第 ${edit.period} 节的编辑内容无效。")
                continue
            }
            cells[edit.day to edit.period] = clean
        }
        return cells.values.sortedWith(compareBy({ it.day }, { it.period }))
    }

    private fun Int?.fits() = this == null || this in MIN_SIZE_SP..MAX_SIZE_SP

    /**
     * 把旧的“单次调课”换成等价的逐格变更：原位置逐格清空，目标位置逐格写入。
     * 只读旧文件，不改动旧记录；原位置若有别的课共用这一格（冲突格），写回那门课的内容，不跟着一起清掉。
     */
    fun migrate(review: ScheduleReview, week: Int, adjustment: WeeklyAdjustment?): List<WeeklyCellEdit> {
        val saved = adjustment?.takeIf { it.week == week } ?: return emptyList()
        val record = saved.original
        val last = saved.from + (record.to - record.from)
        if (record.day !in 1..7 || !isSchoolPeriodRange(record.from, record.to)) return emptyList()
        if (saved.day !in 1..7 || !isSchoolPeriodRange(saved.from, last)) return emptyList()
        val others = review.inWeek(week).filterNot { it.sameAs(record) }
        val edits = mutableListOf<WeeklyCellEdit>()
        for (period in record.from..record.to) {
            val sharing = others.filter { it.day == record.day && period in it.from..it.to }.minByOrNull { it.from }
            edits += if (sharing == null) WeeklyCellEdit(record.day, period, "", "", "")
            else WeeklyCellEdit(record.day, period, sharing.name, sharing.room, sharing.teacher)
        }
        for (period in saved.from..last) edits += WeeklyCellEdit(saved.day, period, record.name, saved.room, record.teacher)
        return sanitize(edits)
    }
}

private fun ScheduleRecord.sameAs(other: ScheduleRecord) = copy(conflictWeeks = other.conflictWeeks) == other

/**
 * 第 [week] 周叠加逐格编辑后的课表。
 * 没被编辑的格子保持原记录，跨节课程在被编辑处准确分片，冲突按剩余记录重新标注（原本的冲突不会被悄悄抹掉）。
 */
internal fun ScheduleReview.withWeekEdits(week: Int, edits: List<WeeklyCellEdit>): List<ScheduleRecord> {
    require(week in 1..totalWeeks) { "第 $week 周不在 1–$totalWeeks 之间。" }
    val base = inWeek(week)
    val cells = WeeklyEdits.normalize(edits).associateBy { it.day to it.period }
    if (cells.isEmpty()) return base
    val pieces = mutableListOf<ScheduleRecord>()
    for (record in base) {
        if ((record.from..record.to).none { cells.containsKey(record.day to it) }) {
            pieces += record
            continue
        }
        var runStart = record.from
        for (period in record.from..record.to + 1) {
            if (period > record.to || cells.containsKey(record.day to period)) {
                if (period > runStart) pieces += record.copy(from = runStart, to = period - 1)
                runStart = period + 1
            }
        }
    }
    val written = mutableListOf<ScheduleRecord>()
    for (edit in cells.values.filterNot(WeeklyEdits::isBlank).sortedWith(compareBy({ it.day }, { it.period }))) {
        val record = ScheduleRecord(
            name = edit.name.ifBlank { WeeklyEdits.UNTITLED },
            teacher = edit.teacher,
            room = edit.room,
            day = edit.day,
            from = edit.period,
            to = edit.period,
            weeks = listOf(week),
            raw = "手动编辑：${listOf(edit.name, edit.room, edit.teacher).filter { it.isNotBlank() }.joinToString(" / ")}",
        )
        val last = written.lastOrNull()
        // 同一天相邻、内容完全相同的格并成一块，5-6 两格新填同一门课时显示为一张卡。
        if (last != null && last.day == record.day && last.to + 1 == record.from &&
            last.copy(from = 0, to = 0, weeks = emptyList(), raw = "") == record.copy(from = 0, to = 0, weeks = emptyList(), raw = "")
        ) {
            written[written.lastIndex] = last.copy(to = record.to)
        } else {
            written += record
        }
    }
    val all = pieces + written
    val slots = HashMap<Pair<Int, Int>, MutableList<Int>>()
    all.forEachIndexed { index, record ->
        for (period in record.from..record.to) slots.getOrPut(record.day to period) { mutableListOf() } += index
    }
    val conflicting = BooleanArray(all.size)
    slots.values.filter { it.size > 1 }.forEach { indexes -> indexes.forEach { conflicting[it] = true } }
    return all.mapIndexed { index, record ->
        val others = record.conflictWeeks.filter { it != week }
        record.copy(conflictWeeks = if (conflicting[index]) (others + week).sorted() else others)
    }.sortedWith(compareBy({ it.day }, { it.from }, { it.name }, { it.code }))
}
