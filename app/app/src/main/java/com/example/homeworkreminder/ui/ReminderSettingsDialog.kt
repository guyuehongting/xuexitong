package com.example.homeworkreminder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.reminder.DEBUG_OFFSETS
import com.example.homeworkreminder.reminder.DEBUG_TEST_DURATION_MS
import com.example.homeworkreminder.reminder.InAppReminderSettings
import com.example.homeworkreminder.reminder.MAX_OFFSET_MINUTES
import com.example.homeworkreminder.reminder.MINUTE_MS
import com.example.homeworkreminder.reminder.ReminderOffsetUnit
import com.example.homeworkreminder.reminder.ReminderSettings
import com.example.homeworkreminder.reminder.formatOffset
import com.example.homeworkreminder.reminder.parseOffsetMinutes

@Composable
internal fun ReminderSettingsDialog(
    settings: ReminderSettings,
    inApp: InAppReminderSettings,
    onInAppEnable: (Boolean) -> Unit,
    onFollow: (Boolean) -> Unit,
    onSeparateOffset: (Int, Boolean) -> Unit,
    notificationsAllowed: Boolean,
    exactAlarmsAllowed: Boolean,
    onClose: () -> Unit,
    onEnable: (Boolean) -> Unit,
    onAdd: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onNotifications: () -> Unit,
    onBattery: () -> Unit,
    onExactAlarms: () -> Unit,
    onTest: (() -> Unit)?,
    busy: Boolean,
    status: String?,
) {
    var help by rememberSaveable { mutableStateOf(false) }
    AnimatedDialog(onDismiss = onClose) {
        Column(
            Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("截止提醒", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("通知栏提醒", modifier = Modifier.weight(1f))
                    Switch(checked = settings.enabled, enabled = !busy, onCheckedChange = onEnable)
                }
                Text("提醒以最后一次完整同步的作业为准。每一档都由系统闹钟在到点那一刻提醒，不受“省电时延后执行”影响。", style = MaterialTheme.typography.bodySmall)
                if (settings.enabled && !notificationsAllowed) {
                    Text("系统通知未开启，提醒不会显示。", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onNotifications) { Text("打开系统通知设置") }
                }
                if (settings.enabled && !exactAlarmsAllowed) {
                    Text("精确闹钟未允许，提醒可能晚几分钟到几十分钟。", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onExactAlarms) { Text("允许精确提醒") }
                }
                HorizontalDivider()
                Text("通知栏提前档位", style = MaterialTheme.typography.titleSmall)
                if (settings.offsets.isEmpty()) Text("还没有档位")
                settings.offsets.sortedDescending().forEach { offset ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("提前 ${formatOffset(offset)}", modifier = Modifier.weight(1f))
                        TextButton(onClick = { onRemove(offset) }, enabled = !busy) { Text("移除") }
                    }
                }
                CustomReminderOffset(settings.offsets, busy, "添加档位", onAdd)
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("应用内提醒", Modifier.weight(1f))
                    Switch(checked = inApp.enabled, enabled = !busy, onCheckedChange = onInAppEnable)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("同步通知栏档位", Modifier.weight(1f))
                    Checkbox(checked = inApp.followsNotifications, enabled = !busy, onCheckedChange = onFollow)
                }
                val appOffsets = inApp.offsets(settings)
                if (inApp.followsNotifications) {
                    Text(appOffsets.sortedDescending().joinToString("、") { formatOffset(it) }.ifEmpty { "还没有档位" })
                } else {
                    if (appOffsets.isEmpty()) Text("还没有档位")
                    appOffsets.sortedDescending().forEach { offset ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("提前 ${formatOffset(offset)}", Modifier.weight(1f))
                            TextButton(onClick = { onSeparateOffset(offset, false) }, enabled = !busy) { Text("移除") }
                        }
                    }
                    CustomReminderOffset(appOffsets, busy, "添加应用内档位") { onSeparateOffset(it, true) }
                }
                HorizontalDivider()
                TextButton(onClick = { help = !help }) { Text("后台提醒引导") }
                if (help) {
                    Text("提醒靠手机自己的闹钟发出，不需要应用留在后台。如果锁屏后还是收不到，检查两项：一、应用信息里的「省电策略」设为无限制；二、小米/华为等系统里把本应用允许「自启动」、移出休眠应用名单。", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onBattery) { Text("打开应用系统设置") }
                }
                if (onTest != null) {
                    // 前置条件不满足也让点：点了才知道缺什么，总比干按没反应好。
                    Button(onClick = onTest, enabled = !busy, modifier = Modifier.padding(top = 4.dp)) {
                        Text("排两档测试提醒")
                    }
                    val delayLabels = DEBUG_OFFSETS.joinToString("和") { offset ->
                        val seconds = (DEBUG_TEST_DURATION_MS - offset * MINUTE_MS) / 1000
                        if (seconds < 60) "$seconds 秒" else "${seconds / 60} 分 ${seconds % 60} 秒"
                    }
                    Text("测试通知最早在 $delayLabels 后发送，可能延迟，不改正式档位。", style = MaterialTheme.typography.bodySmall)
                }
                if (status != null) Text(status, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End)) { Text("完成") }
        }
    }
}

@Composable
private fun CustomReminderOffset(
    offsets: List<Int>,
    busy: Boolean,
    addLabel: String,
    onAdd: (Int) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf(ReminderOffsetUnit.MINUTES) }
    var choosingUnit by remember { mutableStateOf(false) }
    val minutes = parseOffsetMinutes(input, unit)
    val error = when {
        input.isBlank() -> null
        minutes == null -> "提前量须在 1 分钟至 ${formatOffset(MAX_OFFSET_MINUTES)}之间，精确到整分钟。"
        minutes in offsets -> "已有这个提前档位。"
        else -> null
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.weight(1f),
            label = { Text("提前量") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = error != null,
        )
        Box {
            TextButton(onClick = { choosingUnit = true }, enabled = !busy) {
                Text("单位：${unit.label}")
            }
            DropdownMenu(expanded = choosingUnit, onDismissRequest = { choosingUnit = false }) {
                ReminderOffsetUnit.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            unit = option
                            choosingUnit = false
                        },
                    )
                }
            }
        }
    }
    if (error != null) {
        Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    TextButton(enabled = minutes != null && error == null && !busy, onClick = {
        if (minutes != null) {
            onAdd(minutes)
            input = ""
        }
    }) { Text(addLabel) }
}

private val ReminderOffsetUnit.label: String
    get() = when (this) {
        ReminderOffsetUnit.MINUTES -> "分钟"
        ReminderOffsetUnit.HOURS -> "小时"
        ReminderOffsetUnit.DAYS -> "天"
    }
