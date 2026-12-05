package com.example.homeworkreminder.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.ScheduleRecord
import com.example.homeworkreminder.schedule.SchoolPeriods
import com.example.homeworkreminder.schedule.WEEKDAYS
import com.example.homeworkreminder.schedule.WeeklyCellEdit
import java.time.format.DateTimeFormatter

private val editorDateFormat = DateTimeFormatter.ofPattern("M/d")

/** 一格里的三项文字与两个字号；字号 null 表示沿用自动字号。 */
internal data class CellDraft(
    val name: String = "",
    val room: String = "",
    val teacher: String = "",
    val titleSizeSp: Int? = null,
    val roomSizeSp: Int? = null,
) {
    val blank: Boolean get() = name.isBlank() && room.isBlank() && teacher.isBlank()

    fun trimmed() = copy(name = name.trim(), room = room.trim(), teacher = teacher.trim())
}

/** 打开一格时显示的初始内容，以及这一格原有的课程（用于判断“没改就不覆盖”和清空后是否需要写空值）。 */
internal data class CellPrefill(val draft: CellDraft, val fromSavedEdit: Boolean)

internal object WeekEditDraft {
    const val MIN_SIZE_SP = 8
    const val MAX_SIZE_SP = 16
    const val MID_SIZE_SP = 12

    /**
     * 退出编辑前要不要先问一句。
     * [baseline] 是进入编辑时的已存内容：只有它存在且和草稿不同，才说明本次确实改过、放弃要写回。
     * 基线丢了（旧版本重建后的情形）时草稿已逐格落盘，直接退出不会丢东西，也不再假装问一句。
     */
    fun needsDiscardConfirm(draft: List<WeeklyCellEdit>?, baseline: List<WeeklyCellEdit>?): Boolean =
        draft != null && baseline != null && draft != baseline

    /** 这一格上原有的课程；多门表示冲突格。 */
    fun occupants(records: List<ScheduleRecord>, day: Int, period: Int): List<ScheduleRecord> =
        records.filter { it.day == day && period in it.from..it.to }.sortedWith(compareBy({ it.from }, { it.name }))

    /**
     * 重入优先用手上已有（含刚保存）的编辑；这格没被覆盖时才用当格课程。
     * 冲突格只预填其中一门，但界面会提示保存后只保留这一门。
     */
    fun prefill(edits: List<WeeklyCellEdit>, records: List<ScheduleRecord>, day: Int, period: Int): CellPrefill {
        val saved = edits.firstOrNull { it.day == day && it.period == period }
        if (saved != null) return CellPrefill(
            CellDraft(saved.name, saved.room, saved.teacher, saved.titleSizeSp, saved.roomSizeSp), fromSavedEdit = true,
        )
        val first = occupants(records, day, period).firstOrNull() ?: return CellPrefill(CellDraft(), false)
        return CellPrefill(CellDraft(first.name, first.room, first.teacher), false)
    }

    /**
     * 把一格的新内容合并进整周草稿。
     * 内容与打开时完全一致就原样返回（只点确定不会覆盖，冲突格尤其如此）；
     * 三项都留空时只在原本有课时写一条空编辑（表示删除），别的格子不受影响。
     */
    fun merge(
        edits: List<WeeklyCellEdit>,
        day: Int,
        period: Int,
        input: CellDraft,
        prefill: CellPrefill,
        occupants: List<ScheduleRecord>,
    ): List<WeeklyCellEdit> {
        val cell = input.trimmed()
        if (cell == prefill.draft.trimmed()) return edits
        val others = edits.filterNot { it.day == day && it.period == period }
        val keep = !cell.blank || occupants.isNotEmpty()
        val next = if (keep) others + WeeklyCellEdit(day, period, cell.name, cell.room, cell.teacher, cell.titleSizeSp, cell.roomSizeSp)
        else others
        return next.sortedWith(compareBy({ it.day }, { it.period }))
    }

    /** 字号微调：从自动开始先落到中间值，之后每次 ±1 并夹在 8–16。 */
    fun step(size: Int?, delta: Int): Int =
        if (size == null) MID_SIZE_SP else (size + delta).coerceIn(MIN_SIZE_SP, MAX_SIZE_SP)

    /**
     * 把这一格的内容铺到同一天相邻的节次：up 格向上、down 格向下，超出 1..lastPeriod 的部分截掉。
     * 三项都空时不铺——复制空值等于连着删几格，容易误伤。
     */
    fun spread(
        edits: List<WeeklyCellEdit>,
        day: Int,
        period: Int,
        input: CellDraft,
        up: Int,
        down: Int,
        lastPeriod: Int,
    ): List<WeeklyCellEdit> {
        val cell = input.trimmed()
        if (cell.blank || (up <= 0 && down <= 0)) return edits
        val from = (period - up).coerceAtLeast(1)
        val to = (period + down).coerceAtMost(lastPeriod)
        val others = edits.filterNot { it.day == day && it.period in from..to }
        val added = (from..to).map {
            WeeklyCellEdit(day, it, cell.name, cell.room, cell.teacher, cell.titleSizeSp, cell.roomSizeSp)
        }
        return (others + added).sortedWith(compareBy({ it.day }, { it.period }))
    }
}

@Composable
internal fun WeekCellEditDialog(
    week: Int,
    day: Int,
    period: Int,
    prefill: CellPrefill,
    conflicts: Int,
    dismiss: () -> Unit,
    confirm: (CellDraft, up: Int, down: Int) -> Unit,
) {
    var draft by remember(week, day, period) { mutableStateOf(prefill.draft) }
    // 复制范围用文本保存：空和 0 都算不复制，输入时允许暂时为空。
    var upText by remember(week, day, period) { mutableStateOf("") }
    var downText by remember(week, day, period) { mutableStateOf("") }
    val up = upText.toIntOrNull() ?: 0
    val down = downText.toIntOrNull() ?: 0
    val spreading = !draft.blank && (up > 0 || down > 0)
    val changed = draft.trimmed() != prefill.draft.trimmed()
    AnimatedDialog(onDismiss = dismiss) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "第 $week 周 · ${WEEKDAYS.getOrElse(day - 1) { "" }} 第 $period 节",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (conflicts > 1) Text(
                    "这一格原有 $conflicts 门课重叠，保存后只保留下面这门。不做修改直接保存不会改动它。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
                OutlinedTextField(
                    draft.name, { draft = draft.copy(name = it.filterNot(Char::isISOControl).take(60)) }, label = { Text("课程名") },
                    modifier = Modifier.fillMaxWidth(), maxLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                OutlinedTextField(
                    draft.room, { draft = draft.copy(room = it.filterNot(Char::isISOControl).take(120)) }, label = { Text("地点") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                )
                OutlinedTextField(
                    draft.teacher, { draft = draft.copy(teacher = it.filterNot(Char::isISOControl).take(40)) }, label = { Text("老师") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                )
                SizeStep("课程名字号", draft.titleSizeSp, { draft = draft.copy(titleSizeSp = it) })
                SizeStep("地点字号", draft.roomSizeSp, { draft = draft.copy(roomSizeSp = it) })
                Text(
                    if (draft.blank) "三项都留空：保存后清除这一格。"
                    else "只填地点或老师也可以，课程名会显示为「未命名课程」。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { draft = CellDraft() }, enabled = !draft.blank, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("清空此格")
                }
                HorizontalDivider()
                Text("复制到相邻节次", style = MaterialTheme.typography.bodyMedium)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CountField("上", upText) { upText = it }
                    Text("节", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(14.dp))
                    CountField("下", downText) { downText = it }
                    Text("节", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "0 表示不复制。会把上面填写的内容写到同一天相邻的节次，超出第 1–${SchoolPeriods.count} 节的部分自动截掉。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = dismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消") }
                    TextButton(onClick = { confirm(draft, up, down) }, enabled = changed || spreading || !prefill.fromSavedEdit,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text(if (spreading) "保存并复制" else "保存此格") }
                }
            }
    }
}

@Composable
private fun CountField(label: String, value: String, change: (String) -> Unit) {
    Text(label, style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value, { change(it.filter(Char::isDigit).take(2)) },
        modifier = Modifier.width(60.dp),
        singleLine = true,
        placeholder = { Text("0", style = MaterialTheme.typography.bodyMedium) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun SizeStep(label: String, value: Int?, change: (Int?) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(value?.let { "$it sp" } ?: "自动", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = { change(WeekEditDraft.step(value, -1)) }, enabled = value != WeekEditDraft.MIN_SIZE_SP,
            modifier = Modifier.heightIn(min = 48.dp)) { Text("A−") }
        TextButton(onClick = { change(WeekEditDraft.step(value, 1)) }, enabled = value != WeekEditDraft.MAX_SIZE_SP,
            modifier = Modifier.heightIn(min = 48.dp)) { Text("A+") }
        TextButton(onClick = { change(null) }, enabled = value != null, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("自动")
        }
    }
}

/** 编辑模式顶部固定条：取消 / 保存，不随课表滚动。改一格就已落盘，这里只显示保存状态。 */
@Composable
internal fun WeekEditTopBar(
    week: Int,
    weekStart: java.time.LocalDate?,
    saving: Boolean,
    notice: String?,
    cancel: () -> Unit,
    periods: () -> Unit,
    save: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = cancel, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("第 $week 周 · 编辑课表", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                    weekStart?.let {
                        Text(
                            "${it.format(editorDateFormat)}–${it.plusDays(6).format(editorDateFormat)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                TextButton(onClick = periods, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("作息", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(4.dp))
                Button(onClick = save, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (saving) "保存中…" else "保存")
                }
            }
            if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (notice != null) Text(
                notice,
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
