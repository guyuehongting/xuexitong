package com.example.homeworkreminder.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.reminder.BackgroundReadiness
import com.example.homeworkreminder.reminder.LiveUpdateStatus
import com.example.homeworkreminder.reminder.promotionSettingsIntent

@Composable
internal fun BackgroundReadinessScreen(readiness: BackgroundReadiness, onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val packageUri = Uri.fromParts("package", context.packageName, null)
    var settingsError by remember { mutableStateOf(false) }
    fun open(intent: Intent, fallback: Intent? = null) {
        fun launch(target: Intent): Boolean = try {
            context.startActivity(target)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        settingsError = !launch(intent) && (fallback == null || !launch(fallback))
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回设置") }
            Text("后台运行自检", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Surface(shape = CardShape) {
                Column {
                    ReadinessRow("通知权限", readiness.notificationsAllowed, actionLabel = "打开通知设置") {
                        open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }
                    HorizontalDivider()
                    ReadinessRow("忽略电池优化", readiness.batteryOptimizationIgnored, actionLabel = "允许忽略电池优化") {
                        open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri),
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                    HorizontalDivider()
                    ReadinessRow(
                        "允许后台活动", !readiness.backgroundRestricted,
                        detail = if (readiness.backgroundRestricted) {
                            "系统把本应用的后台运行设为「受限」，定时同步会被完全挡住。" +
                                "请在应用详情里把电池选项改为「不受限制」。"
                        } else null,
                        actionLabel = if (readiness.backgroundRestricted) "打开应用设置" else null,
                        onAction = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)) },
                    )
                    HorizontalDivider()
                    ReadinessRow("精确闹钟权限", readiness.exactAlarmsAllowed, actionLabel = "允许精确闹钟") {
                        open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri))
                    }
                    HorizontalDivider()
                    ReadinessRow(
                        "实时活动能力", readiness.liveUpdates == LiveUpdateStatus.READY,
                        detail = if (readiness.liveUpdates == LiveUpdateStatus.UNSUPPORTED) {
                            "当前系统未提供实时活动功能，需要 Android 16 QPR1 或更高版本支持。"
                        } else null,
                        actionLabel = if (readiness.liveUpdates == LiveUpdateStatus.BLOCKED) "打开实时活动设置" else null,
                        onAction = { open(promotionSettingsIntent(context),
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) },
                    )
                }
            }
            if (settingsError) {
                Text("无法打开对应的系统设置。", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ReadinessRow(title: String, ready: Boolean, detail: String? = null, actionLabel: String?, onAction: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            if (ready) "✅ 已就绪" else "⚠️ 需处理",
            color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
        if (!ready && actionLabel != null) TextButton(onClick = onAction) { Text(actionLabel) }
    }
}
