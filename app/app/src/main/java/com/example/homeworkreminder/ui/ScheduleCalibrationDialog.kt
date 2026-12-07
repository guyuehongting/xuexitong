package com.example.homeworkreminder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.homeworkreminder.schedule.WeekCalibration
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val calibrationDate = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")
private val weekdayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

/**
 * 用设备本地今天 + 用户确认的周次/星期，
 * 倒推第 1 周周一，整学期日期才能显示准确，并随课表一起保存。
 *
 * 说明文字不写具体学年：同一份对话逻辑对所有学期都成立，写死年份会误导换成别的学期的人。
 */
@Composable
internal fun WeekCalibrationDialog(
    totalWeeks: Int,
    initialTerm: String,
    initialWeek: Int,
    initialDayOfWeek: Int,
    saving: Boolean,
    today: LocalDate,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (week: Int, dayOfWeek: Int, term: String) -> Unit,
) {
    val span = totalWeeks.coerceAtLeast(1)
    var week by rememberSaveable { mutableIntStateOf(initialWeek.coerceIn(1, span)) }
    var day by rememberSaveable { mutableIntStateOf(initialDayOfWeek.coerceIn(1, 7)) }
    var term by rememberSaveable(initialTerm) { mutableStateOf(initialTerm) }
    val start = WeekCalibration.termStart(today, week, day)
    AnimatedDialog(onDismiss = { if (!saving) onDismiss() }) {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("校准本学期日期", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("选择今天所在的教学周和星期，用于推算每周的起止日期。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (initialTerm.isBlank()) {
                    OutlinedTextField(
                        value = term,
                        onValueChange = { term = it.take(80) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("学期名称（选填）") },
                        enabled = !saving,
                        singleLine = true,
                    )
                }

                Text("今天所在的教学周", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    WeekStepButton("−", enabled = !saving && week > 1) { week -= 1 }
                    Text("第 $week 周",
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        fontSize = 18.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold)
                    WeekStepButton("+", enabled = !saving && week < span) { week += 1 }
                }
                Text("本学期共 $span 周", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)

                Text("今天星期几", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (value in 1..7) {
                        WeekdayChip(value, day, !saving, Modifier.weight(1f)) { day = value }
                    }
                }
                if (day != today.dayOfWeek.value) {
                    Text("手机日历今天是周${weekdayLabels[today.dayOfWeek.value - 1]}，将按你选的周${weekdayLabels[day - 1]}计算教学周。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                // 第 1 周周一由今天 + 所选周次/星期算出，不是写死的日期。
                Text("第 1 周周一：${start.format(calibrationDate)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("取消")
                    }
                    TextButton(
                        onClick = { onConfirm(week, day, initialTerm.ifBlank { term.trim() }) },
                        enabled = !saving,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(if (saving) "正在保存…" else "保存校准") }
                }
            }
    }
}

@Composable
private fun WeekStepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.width(56.dp).heightIn(min = 48.dp),
        contentPadding = PaddingValues(vertical = 0.dp)) {
        Text(label, fontSize = 20.sp, lineHeight = 22.sp)
    }
}

@Composable
private fun WeekdayChip(value: Int, selected: Int, enabled: Boolean, modifier: Modifier = Modifier, pick: () -> Unit) {
    val active = value == selected
    Box(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics { contentDescription = "周${weekdayLabels[value - 1]}" }
            .selectable(selected = active, enabled = enabled, role = Role.RadioButton, onClick = pick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            weekdayLabels[value - 1],
            fontSize = 14.sp,
            lineHeight = 16.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
