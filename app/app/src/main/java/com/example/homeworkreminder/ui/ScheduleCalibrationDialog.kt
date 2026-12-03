package com.example.homeworkreminder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.WeekCalibration
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val calibrationDate = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")
private val weekdayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

/**
 * 教务 XLS 只有周次、没有开学日期。用设备本地今天 + 用户确认的周次/星期，
 * 倒推第 1 周周一，整学期日期才能显示准确，并随课表一起保存。
 */
@Composable
internal fun WeekCalibrationDialog(
    term: String,
    totalWeeks: Int,
    initialWeek: Int,
    initialDayOfWeek: Int,
    saving: Boolean,
    today: LocalDate,
    importing: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (week: Int, dayOfWeek: Int) -> Unit,
) {
    var weekText by rememberSaveable { mutableStateOf(initialWeek.coerceIn(1, totalWeeks).toString()) }
    var day by rememberSaveable { mutableIntStateOf(initialDayOfWeek.coerceIn(1, 7)) }
    val week = weekText.trim().toIntOrNull()?.takeIf { it in 1..totalWeeks }
    val start = week?.let { WeekCalibration.termStart(today, it, day) }
    AlertDialog(
        shape = CardShape,
        containerColor = MaterialTheme.colorScheme.surface,
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("校准本学期日期") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("请确认 $term 的今天是第几周、星期几。",
                    style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = weekText,
                    onValueChange = { text -> weekText = text.filter(Char::isDigit).take(2) },
                    label = { Text("今天是第几周（1–$totalWeeks）") },
                    singleLine = true,
                    isError = weekText.isNotEmpty() && week == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("今天星期几", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..4).forEach { value -> WeekdayChip(value, day, saving) { day = value } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (5..7).forEach { value -> WeekdayChip(value, day, saving) { day = value } }
                }
                if (day != today.dayOfWeek.value) {
                    Text("手机日历今天是周${weekdayLabels[today.dayOfWeek.value - 1]}，将按你选择的周${weekdayLabels[day - 1]}计算教学周。",
                        color = MaterialTheme.colorScheme.error)
                }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                Text(
                    if (start != null) "第 1 周${if (day == today.dayOfWeek.value) "周一" else "教学周一"}：${start.format(calibrationDate)}"
                    else "请输入 $totalWeeks 以内的周次。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (start != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { week?.let { onConfirm(it, day) } },
                enabled = week != null && !saving,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (saving) "正在保存…" else if (importing) "确认导入" else "保存日期") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (importing) "取消导入" else "取消")
            }
        },
    )
}

@Composable
private fun WeekdayChip(value: Int, selected: Int, saving: Boolean, pick: () -> Unit) {
    FilterChip(
        selected = value == selected,
        onClick = { if (!saving) pick() },
        enabled = !saving,
        label = { Text("周${weekdayLabels[value - 1]}", modifier = Modifier.padding(horizontal = 2.dp)) },
        modifier = Modifier.width(64.dp),
    )
}
