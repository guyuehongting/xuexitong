package com.example.homeworkreminder.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.data.maskPhone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.BuildConfig
import com.example.homeworkreminder.data.AccountSlot
import com.example.homeworkreminder.reminder.ReminderRuntime
import com.example.homeworkreminder.reminder.LiveUpdateStatus
import com.example.homeworkreminder.widget.WidgetRefresh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MineScreen(
    runtime: ReminderRuntime,
    reminderError: String?,
    modifier: Modifier = Modifier,
    signedIn: Boolean,
    loginExpired: Boolean,
    onLogin: () -> Unit,
    resumed: Boolean,
    accountUid: String?,
    accountBusy: Boolean,
    onOpenAccount: () -> Unit = {},
    onAddAccount: (() -> Unit) -> Unit,
    onSwitchAccount: (AccountSlot, () -> Unit) -> Unit,
    onLogout: (() -> Unit) -> Unit,
    homeworkDotEnabled: Boolean,
    onHomeworkDotEnabledChange: (Boolean) -> Unit,
    autoSyncOnLaunch: Boolean,
    onAutoSyncOnLaunchChange: (Boolean) -> Unit,
    motionEnabled: Boolean,
    onMotionEnabledChange: (Boolean) -> Unit,
    noticeAlertsEnabled: Boolean,
    onNoticeAlertsEnabledChange: (Boolean) -> Unit,
    onOpenNotices: () -> Unit,
) {
    var accountPage by rememberSaveable { mutableStateOf(false) }
    var backgroundPage by rememberSaveable { mutableStateOf(false) }
    if (accountPage) {
        AccountScreen(accountUid, signedIn, loginExpired, accountBusy, { accountPage = false },
            onLogin, onAddAccount, onSwitchAccount, onLogout, modifier)
        return
    }
    val context = LocalContext.current
    val readiness = remember(runtime, resumed, backgroundPage) { runtime.backgroundReadiness() }
    if (backgroundPage) {
        BackgroundReadinessScreen(readiness, onBack = { backgroundPage = false }, modifier = modifier)
        return
    }
    val profile = remember(context, accountUid, accountPage) { accountUid?.let(Prefs.get(context)::cachedAccountProfile) }
    var documentName by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Surface(shape = CardShape, color = MaterialTheme.colorScheme.surface) {
                SettingsRow(
                    listOfNotNull(profile?.name, profile?.school).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "学习通登录" },
                    listOfNotNull(maskPhone(profile?.phone), accountStatusText(signedIn, loginExpired).substringBefore("，")).joinToString(" · "),
                    icon = Icons.Outlined.Person to Color(0xFF6366F1),
                    onClick = { accountPage = true; onOpenAccount() },
                )
            }
            SettingsSection("作业") {
                SettingsRow("作业小浮点", "显示即将截止的未交作业", icon = Icons.Outlined.Settings to Color(0xFF3B82F6), trailing = {
                    Switch(checked = homeworkDotEnabled, onCheckedChange = onHomeworkDotEnabledChange,
                        modifier = Modifier.semantics { contentDescription = "作业小浮点" })
                })
                HorizontalDivider()
                SettingsRow("进入时自动刷新", "打开应用时自动同步一次作业", icon = Icons.Outlined.Settings to Color(0xFF3B82F6), trailing = {
                    Switch(checked = autoSyncOnLaunch, onCheckedChange = onAutoSyncOnLaunchChange,
                        modifier = Modifier.semantics { contentDescription = "进入时自动刷新" })
                })
                HorizontalDivider()
                SettingsRow("界面动效", "标题浮现、骨架屏、列表淡入等过渡；按钮反馈始终保留", icon = Icons.Outlined.Settings to Color(0xFF3B82F6), trailing = {
                    Switch(checked = motionEnabled, onCheckedChange = onMotionEnabledChange,
                        modifier = Modifier.semantics { contentDescription = "界面动效" })
                })
            }
            SettingsSection("提醒") {
                SettingsRow("通知", "通知提醒", icon = Icons.Outlined.Notifications to Color(0xFFF59E0B),
                    onClick = onOpenNotices, trailing = {
                        Switch(checked = noticeAlertsEnabled, onCheckedChange = onNoticeAlertsEnabledChange,
                            modifier = Modifier.semantics { contentDescription = "通知提醒" })
                    })
                HorizontalDivider()
                ReminderControls(runtime, reminderError) { open ->
                    SettingsRow("截止提醒设置", "通知栏与应用内提醒", icon = Icons.Outlined.Notifications to Color(0xFFF59E0B), onClick = open)
                }
                HorizontalDivider()
                LiveUpdateSetting(runtime, readiness.liveUpdates)
                HorizontalDivider()
                SettingsRow("后台运行自检", onClick = { backgroundPage = true })
            }
            SettingsSection("课表") {
                SettingsRow("获取课表文件", icon = Icons.Outlined.DateRange to Color(0xFF10B981),
                    onClick = { openSchedulePortal(context) })
            }
            SettingsSection("桌面小组件") {
                val prefs = remember(context) { Prefs.get(context) }
                WidgetSectionSwitch("显示下一节课", prefs::widgetShowClasses, prefs::setWidgetShowClasses)
                HorizontalDivider()
                WidgetSectionSwitch("显示待办作业", prefs::widgetShowHomework, prefs::setWidgetShowHomework)
                HorizontalDivider()
                WidgetSectionSwitch("显示通知", prefs::widgetShowNotice, prefs::setWidgetShowNotice)
                HorizontalDivider()
                WidgetSectionSwitch("显示考试", prefs::widgetShowExam, prefs::setWidgetShowExam)
            }
            SettingsSection("关于") {
                SettingsRow("应用版本", "${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
                for (document in MineDocument.entries) {
                    HorizontalDivider()
                    SettingsRow(document.title, icon = Icons.Outlined.Info to Color(0xFF64748B), onClick = { documentName = document.name })
                }
            }
        }
    }
    MineDocument.entries.firstOrNull { it.name == documentName }?.let { document ->
        AnimatedConfirmDialog(
            title = document.title,
            onDismiss = { documentName = null },
            confirmLabel = "关闭",
            onConfirm = { documentName = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                document.paragraphs.forEach { Text(it) }
            }
        }
    }
}

@Composable
private fun WidgetSectionSwitch(title: String, read: () -> Boolean, save: (Boolean) -> Unit) {
    val context = LocalContext.current
    var checked by remember(context) { mutableStateOf(read()) }
    SettingsRow(title, trailing = {
        Switch(
            checked = checked,
            onCheckedChange = { enabled ->
                save(enabled)
                checked = enabled
                WidgetRefresh.all(context)
            },
            modifier = Modifier.semantics { contentDescription = title },
        )
    })
}

@Composable
private fun LiveUpdateSetting(runtime: ReminderRuntime, status: LiveUpdateStatus) {
    val title = "实时活动（Android 16+）"
    val supported = status != LiveUpdateStatus.UNSUPPORTED
    val summary = "在状态栏和锁屏置顶显示当前课程/截止状态。仅 Android 16 QPR1 及以上支持，其他设备无效果"
    val scope = rememberCoroutineScope()
    var checked by remember(runtime) { mutableStateOf(runtime.liveUpdateEnabled()) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val detail = when {
        saveFailed -> "未能保存实时活动设置，请重试。"
        !supported -> "当前系统未提供实时活动功能。"
        checked && status == LiveUpdateStatus.BLOCKED -> "请在后台运行自检中允许系统显示实时活动。"
        else -> null
    }
    SettingsRow(title, listOfNotNull(summary, detail).joinToString("\n"), trailing = {
        Switch(
            checked = supported && checked,
            enabled = supported && !saving,
            onCheckedChange = { enabled ->
                saving = true
                scope.launch {
                    try {
                        saveFailed = !withContext(Dispatchers.IO) { runtime.setLiveUpdateEnabled(enabled) }
                        checked = runtime.liveUpdateEnabled()
                    } finally {
                        saving = false
                    }
                }
            },
            modifier = Modifier.semantics { contentDescription = title },
        )
    })
}

/** 「我的」页登录状态摘要。只依赖会话状态，不暴露账号标识。 */
internal fun accountStatusText(signedIn: Boolean, loginExpired: Boolean): String = when {
    loginExpired -> "登录已失效，点此重新登录"
    signedIn -> "已登录"
    else -> "未登录，点此登录"
}

private enum class MineDocument(val title: String, val paragraphs: List<String>) {
    TERMS("用户协议", listOf(
        "本应用 cy学习通 是个人开发者做的作业提醒与课表辅助工具，与学习通、学校及其教务系统没有隶属、授权或合作关系，也不代表它们发声。当前版本仅用于私测，不是对外发行的正式版本。",
        "请只使用你有权访问的账号、课表和文件。不要用它绕过学校的账号管理，不要代替官方渠道完成签到、提交作业或参加考试；这些操作请回到学习通或教务系统进行。",
        "同步、课表和提醒都是辅助信息：网页改版、缓存、网络异常或系统省电策略都可能让数据滞后或缺失。当本应用显示的内容与学校、学习通公布的不一致时，以后者为准。",
        "因上述原因造成的漏提醒、数据不准或由此产生的考勤、成绩影响，本应用不承担责任。是否依赖提醒请自行判断，重要的截止时间建议另设备忘。",
        "私测版本可能随时调整功能、变更或停止维护。条款更新后继续使用，视为接受更新后的内容。",
    )),
    PRIVACY("隐私声明", listOf(
        "本应用没有自建的数据接收服务器，不会把你的账号、作业或课表上传给我们。依赖里没有广告、统计或崩溃上报 SDK，应用也不含用户行为分析。",
        "账号与会话：登录信息由你在学习通网页里输入，本应用不经手也不保存密码。应用用 WebView 的会话 Cookie 向学习通发起同步；多账号的会话 Cookie 和账号资料按账号存在本机，可用「退出登录」清除该账号的记录。",
        "作业数据：课程、作业名称、状态、截止时间等摘要，以及定位作业详情所需的课班与作业标识、区分缓存归属的账号标识摘要，都只存在本机。打开作业网页时，页面由第三方提供，其处理规则以学习通为准。",
        "课表与文件：应用读取内置课表或你主动选择的文件；导入的课表和本地编辑存在本机，导出只写入你指定的位置。若打开学校门户，该网页的交互由学校服务处理。",
        "提醒与通知：提醒设置和调度记录存在本机。开启系统通知后，作业信息可能出现在通知栏，是否显示在锁屏由系统设置决定；通知权限可随时在系统设置里关闭。",
        "诊断记录：应用会在本机写入导航诊断事件，内容不包含网页正文或 Cookie，也不会上传。",
        "清除数据：用 Android 系统设置清除本应用存储，会删掉本机的会话、作业缓存和课表编辑；已另存的导出文件和第三方服务里的数据不受影响。",
        "未成年人：如你是未成年人，请在监护人指导下使用，并由监护人理解上述数据保存方式。",
    )),
}
