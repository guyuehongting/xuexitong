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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.SchoolPeriods
import com.example.homeworkreminder.schedule.hhmm
import java.time.LocalTime

/** 一行两个时间，都是用户还没保存的文本。 */
private data class PeriodRow(val from: String, val to: String)

private val clockPattern = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")

/**
 * 上课时间：所有周共用一套作息。
 * 改完立刻影响时间列、当前节高亮和导出的 Excel，所以放在这里明说，不做成「只改本周」。
 */
@Composable
internal fun PeriodTimesDialog(
    dismiss: () -> Unit,
    save: (List<Pair<LocalTime, LocalTime>>?) -> Unit,
) {
    var rows by remember {
        mutableStateOf(SchoolPeriods.current().map { PeriodRow(it.first.hhmm(), it.second.hhmm()) })
    }
    val parsed = rows.map { row -> parse(row) }
    val invalid = parsed.any { it == null }
    val ordered = parsed.zipWithNext().all { (a, b) -> a == null || b == null || !b.first.isBefore(a.second) }
    val descending = parsed.any { pair -> pair != null && !pair.first.isBefore(pair.second) }
    val message = when {
        invalid -> "时间要写成 08:30 这样，24 小时制。"
        descending -> "下课时间要晚于上课时间。"
        !ordered -> "后一节不要早于前一节的下课时间。"
        else -> null
    }

    AnimatedDialog(onDismiss = dismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("上课时间", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "所有周共用这套作息。改完课表左边的时间列和导出的表格都会跟着变。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            rows.forEachIndexed { index, row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "第 ${index + 1} 节",
                        Modifier.width(64.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    ClockField(row.from) { text ->
                        rows = rows.toMutableList().also { it[index] = row.copy(from = text) }
                    }
                    Text("–", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    ClockField(row.to) { text ->
                        rows = rows.toMutableList().also { it[index] = row.copy(to = text) }
                    }
                }
            }
            if (message != null) Text(
                message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { rows = SchoolPeriods.defaultTimes().map { PeriodRow(it.first.hhmm(), it.second.hhmm()) } },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("恢复默认") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = dismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消") }
                TextButton(
                    onClick = { save(parsed.filterNotNull()) },
                    enabled = message == null,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("保存") }
            }
            Text(
                "改了作息不会改动任何一门课，只是课表显示的时间跟着变。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start,
            )
        }
    }
}

@Composable
private fun ClockField(value: String, change: (String) -> Unit) {
    OutlinedTextField(
        value, { change(it.filterNot(Char::isWhitespace).take(5)) },
        modifier = Modifier.width(84.dp),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
    )
}

private fun parse(row: PeriodRow): Pair<LocalTime, LocalTime>? {
    val from = toTime(row.from) ?: return null
    val to = toTime(row.to) ?: return null
    return from to to
}

private fun toTime(text: String): LocalTime? {
    val match = clockPattern.matchEntire(text.trim()) ?: return null
    val (hour, minute) = match.destructured
    return LocalTime.of(hour.toInt(), minute.toInt())
}
