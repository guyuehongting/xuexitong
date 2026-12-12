package com.example.homeworkreminder.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.reminder.InAppReminderSettings
import com.example.homeworkreminder.reminder.ReminderRuntime
import com.example.homeworkreminder.reminder.ReminderState
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
internal fun ReminderControls(
    runtime: ReminderRuntime,
    reconcileError: String?,
    entry: (@Composable (open: () -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var show by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var readFailed by remember { mutableStateOf(false) }
    val states = remember(runtime) {
        runtime.states.catch { failure ->
            if (failure !is IOException) throw failure
            readFailed = true
        }
    }
    val state: ReminderState? by states.collectAsState(initial = null)
    val inAppStates = remember(runtime) {
        runtime.inAppSettings.catch { failure ->
            if (failure !is IOException && failure !is IllegalArgumentException) throw failure
            readFailed = true
        }
    }
    val inApp: InAppReminderSettings? by inAppStates.collectAsState(initial = null)
    var allowed by remember { mutableStateOf(runtime.notificationsAllowed()) }
    var exactAllowed by remember { mutableStateOf(runtime.canScheduleExactAlarms()) }
    fun refreshPermissions() {
        allowed = runtime.notificationsAllowed()
        exactAllowed = runtime.canScheduleExactAlarms()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // 这里也要记一笔：否则用户先从提醒设置里拒绝，作业页还会再给一个「开启」按钮，点了却什么都不会发生。
        runtime.markNotificationPromptRequested()
        refreshPermissions()
    }
    val systemSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshPermissions() }
    fun open(intent: Intent) {
        try { systemSettings.launch(intent) }
        catch (_: android.content.ActivityNotFoundException) { status = "找不到对应的系统设置。" }
    }
    fun change(run: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            try {
                run()
            } catch (_: IOException) {
                status = "未能保存或更新提醒，请重试。"
            } finally { busy = false }
        }
    }
    LaunchedEffect(show) { if (show) refreshPermissions() }
    if (entry != null) entry { show = true }
    else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        IconButton(onClick = { show = true }) {
            Icon(Icons.Outlined.Notifications, contentDescription = "截止提醒")
        }
        if (state?.settings?.enabled == true) {
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = (-12).dp, y = 12.dp).size(6.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
    }
    if (show) {
        val current = state
        val app = inApp
        if (current == null || app == null) {
            AnimatedConfirmDialog(
                title = "截止提醒",
                onDismiss = { show = false },
                confirmLabel = "完成",
                onConfirm = { show = false },
            ) {
                Text(if (readFailed) "无法读取提醒设置，请重新打开应用。" else "正在读取提醒设置…")
            }
            return
        }
        val packageUri = Uri.fromParts("package", context.packageName, null)
        ReminderSettingsDialog(
            settings = current.settings,
            inApp = app,
            onInAppEnable = { enabled -> change { runtime.setInAppSettings { value, _ -> value.copy(enabled = enabled) } } },
            onFollow = { follow -> change { runtime.setInAppSettings { value, notification -> value.follow(follow, notification) } } },
            onSeparateOffset = { offset, add -> change {
                runtime.setInAppSettings { value, notification ->
                    if (value.followsNotifications) value else {
                        val offsets = value.offsets(notification)
                        value.copy(separateOffsets = if (add) (offsets + offset).distinct() else offsets - offset)
                    }
                }
            } },
            notificationsAllowed = allowed,
            exactAlarmsAllowed = exactAllowed,
            onExactAlarms = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    open(
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri),
                    )
                }
            },
            onClose = { show = false },
            onEnable = { enabled ->
                change {
                    runtime.setSettings { it.copy(enabled = enabled) }
                    refreshPermissions()
                    if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onAdd = { minutes -> change { runtime.setSettings { it.copy(offsets = (it.offsets + minutes).distinct()) } } },
            onRemove = { minutes -> change { runtime.setSettings { it.copy(offsets = it.offsets - minutes) } } },
            onNotifications = {
                open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            },
            onBattery = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)) },
            onTest = ({
                // 不要因为前置条件不满足就把按钮置灰又不解释：点下来先说清楚缺什么，需要权限就直接请求。
                if (!allowed) {
                    status = "测试提醒需要通知权限，已在系统里弹出授权请求。"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                } else change {
                    val wasEnabled = state?.settings?.enabled == true
                    if (!wasEnabled) runtime.setSettings { it.copy(enabled = true) }
                    val submitted = runtime.debugTest()
                    status = when {
                        submitted && !wasEnabled -> "已打开提醒总开关，并排了两档测试提醒。"
                        submitted -> "已排两档测试提醒。"
                        else -> "测试未排程：系统通知被关闭，请到系统设置里允许本应用发通知。"
                    }
                    refreshPermissions()
                }
            }),
            busy = busy,
            status = status ?: reconcileError,
        )
    }
}
