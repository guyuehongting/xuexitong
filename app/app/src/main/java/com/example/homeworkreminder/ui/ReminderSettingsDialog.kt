package com.example.homeworkreminder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.reminder.DEBUG_OFFSETS
import com.example.homeworkreminder.reminder.DEBUG_TEST_DURATION_MS
import com.example.homeworkreminder.reminder.MINUTE_MS
import com.example.homeworkreminder.reminder.MAX_OFFSET_MINUTES
import com.example.homeworkreminder.reminder.InAppReminderSettings
import com.example.homeworkreminder.reminder.ReminderSettings
import com.example.homeworkreminder.reminder.formatOffset

@Composable
internal fun ReminderSettingsDialog(
    settings: ReminderSettings,
    inApp: InAppReminderSettings,
    onInAppEnable: (Boolean) -> Unit,
    onFollow: (Boolean) -> Unit,
    onSeparateOffset: (Int, Boolean) -> Unit,
    notificationsAllowed: Boolean,
    onClose: () -> Unit,
    onEnable: (Boolean) -> Unit,
    onAdd: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onNotifications: () -> Unit,
    onBattery: () -> Unit,
    onTest: (() -> Unit)?,
    busy: Boolean,
    status: String?,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var help by rememberSaveable { mutableStateOf(false) }
    val minutes = input.toIntOrNull()?.takeIf { it in 1..MAX_OFFSET_MINUTES && it !in settings.offsets }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("截止提醒") },
        confirmButton = { TextButton(onClick = onClose) { Text("完成") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("通知栏提醒", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Switch(checked = settings.enabled, enabled = !busy, onCheckedChange = onEnable)
                }
                Text("提醒以最后一次完整同步的作业为准。通知由系统后台调度，省电时可能延迟；关闭后取消待发提醒。", style = MaterialTheme.typography.bodySmall)
                if (settings.enabled && !notificationsAllowed) {
                    Text("系统通知未开启，提醒不会显示。", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onNotifications) { Text("打开系统通知设置") }
                }
                Spacer(Modifier.height(12.dp))
                Text("通知栏提前档位", style = MaterialTheme.typography.titleMedium)
                if (settings.offsets.isEmpty()) Text("还没有档位")
                settings.offsets.sortedDescending().forEach { offset ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("提前 ${formatOffset(offset)}", modifier = Modifier.weight(1f))
                        TextButton(onClick = { onRemove(offset) }, enabled = !busy,
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("移除") }
                    }
                }
                OutlinedTextField(
                    value = input, onValueChange = { input = it.filter(Char::isDigit).take(5) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("提前分钟数") },
                    shape = ControlShape, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                TextButton(enabled = minutes != null && !busy, onClick = { minutes?.let(onAdd); input = "" }) { Text("添加档位") }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("应用内提醒", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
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
                    var appInput by rememberSaveable { mutableStateOf("") }
                    val appMinutes = appInput.toIntOrNull()?.takeIf { it in 1..MAX_OFFSET_MINUTES && it !in appOffsets }
                    if (appOffsets.isEmpty()) Text("还没有档位")
                    appOffsets.sortedDescending().forEach { offset ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("提前 ${formatOffset(offset)}", Modifier.weight(1f))
                            TextButton(onClick = { onSeparateOffset(offset, false) }, enabled = !busy,
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("移除") }
                        }
                    }
                    OutlinedTextField(
                        value = appInput, onValueChange = { appInput = it.filter(Char::isDigit).take(5) },
                        modifier = Modifier.fillMaxWidth(), label = { Text("应用内提前分钟数") },
                        shape = ControlShape, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    TextButton(enabled = appMinutes != null && !busy, onClick = {
                        appMinutes?.let { onSeparateOffset(it, true) }
                        appInput = ""
                    }) { Text("添加应用内档位") }
                }
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { help = !help }) { Text("后台提醒引导") }
                if (help) {
                    Text("若锁屏后收不到提醒，请在系统设置里把本 App 设为电池使用不受限制；如系统有自启动或休眠应用名单，也请允许自启动、移出休眠名单。", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onBattery) { Text("打开应用系统设置") }
                }
                if (onTest != null) {
                    Button(onClick = onTest, shape = ControlShape, enabled = settings.enabled && notificationsAllowed && !busy, modifier = Modifier.padding(top = 4.dp)) {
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
        },
    )
}
