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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.data.maskPhone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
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

@Composable
internal fun MineScreen(
    runtime: ReminderRuntime,
    reminderError: String?,
    modifier: Modifier = Modifier,
    signedIn: Boolean,
    loginExpired: Boolean,
    onLogin: () -> Unit,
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
) {
    var accountPage by rememberSaveable { mutableStateOf(false) }
    if (accountPage) {
        AccountScreen(accountUid, signedIn, loginExpired, accountBusy, { accountPage = false },
            onLogin, onAddAccount, onSwitchAccount, onLogout, modifier)
        return
    }
    val context = LocalContext.current
    val profile = remember(context, accountUid, accountPage) { accountUid?.let(Prefs.get(context)::cachedAccountProfile) }
    var documentName by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Surface(shape = CardShape, color = MaterialTheme.colorScheme.surface) {
                MineRow(
                    listOfNotNull(profile?.name, profile?.school).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "学习通登录" },
                    listOfNotNull(maskPhone(profile?.phone), accountStatusText(signedIn, loginExpired).substringBefore("，")).joinToString(" · "),
                    icon = Icons.Outlined.Person to Color(0xFF6366F1),
                    onClick = { accountPage = true; onOpenAccount() },
                )
            }
            MineSection("作业") {
                MineRow("作业小浮点", "显示即将截止的未交作业", icon = Icons.Outlined.Settings to Color(0xFF3B82F6), trailing = {
                    Switch(checked = homeworkDotEnabled, onCheckedChange = onHomeworkDotEnabledChange,
                        modifier = Modifier.semantics { contentDescription = "作业小浮点" })
                })
                HorizontalDivider()
                MineRow("进入时自动刷新", "打开应用时自动同步一次作业", icon = Icons.Outlined.Settings to Color(0xFF3B82F6), trailing = {
                    Switch(checked = autoSyncOnLaunch, onCheckedChange = onAutoSyncOnLaunchChange,
                        modifier = Modifier.semantics { contentDescription = "进入时自动刷新" })
                })
            }
            MineSection("提醒") {
                ReminderControls(runtime, reminderError) { open ->
                    MineRow("截止提醒设置", "通知栏与应用内提醒", icon = Icons.Outlined.Notifications to Color(0xFFF59E0B), onClick = open)
                }
            }
            MineSection("课表") {
                MineRow("获取课表文件", icon = Icons.Outlined.DateRange to Color(0xFF10B981),
                    onClick = { openSchedulePortal(context) })
            }
            MineSection("关于") {
                MineRow("应用版本", "${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
                for (document in MineDocument.entries) {
                    HorizontalDivider()
                    MineRow(document.title, icon = Icons.Outlined.Info to Color(0xFF64748B), onClick = { documentName = document.name })
                }
            }
        }
    }
    MineDocument.entries.firstOrNull { it.name == documentName }?.let { document ->
        AlertDialog(
            onDismissRequest = { documentName = null },
            title = { Text(document.title) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    document.paragraphs.forEach { Text(it) }
                }
            },
            confirmButton = { TextButton(onClick = { documentName = null }) { Text("关闭") } },
        )
    }
}

/** 「我的」页登录状态摘要。只依赖会话状态，不暴露账号标识。 */
internal fun accountStatusText(signedIn: Boolean, loginExpired: Boolean): String = when {
    loginExpired -> "登录已失效，点此重新登录"
    signedIn -> "已登录"
    else -> "未登录，点此登录"
}

@Composable
private fun MineSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title, Modifier.padding(horizontal = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(Modifier.fillMaxWidth(), shape = CardShape) { Column { content() } }
    }
}

@Composable
private fun MineRow(
    title: String,
    summary: String? = null,
    icon: Pair<ImageVector, Color>? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = icon?.let { (image, tint) -> { Icon(image, contentDescription = null, tint = tint) } },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = trailing ?: onClick?.let { { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) } },
        modifier = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier,
    )
}

private enum class MineDocument(val title: String, val paragraphs: List<String>) {
    TERMS("用户协议", listOf(
        "私测说明：本应用是独立的作业提醒与课表辅助工具，不是学习通或学校的官方应用。此版本仅供私测。",
        "请仅使用你有权访问的账号和文件，遵守学校及第三方服务的使用规则。不使用本应用代替官方渠道提交作业。",
        "同步、课表和提醒可能因网页变更、缓存、网络或系统限制而不准确或不及时。请以学校和学习通公布的课程、作业与截止时间为准。",
    )),
    PRIVACY("隐私声明", listOf(
        "私测说明：本应用未配置自有数据接收服务。使用第三方网页时，网页服务方按其自身规则处理数据。",
        "账号与作业：登录信息由你在学习通网页输入；本应用使用 WebView 管理的会话 Cookie 向学习通发起同步请求。多账号会话 Cookie 和账号资料按账号保存在本机，可随时用「退出登录」清除该账号的记录。作业摘要（课程、作业名称、状态和截止时间等）、用于定位作业详情的课班及作业标识以及用于区分缓存归属的账号标识摘要保存在本机。打开作业网页时，网页由第三方提供。",
        "课表：应用读取内置课表或你主动选择的文件，导入的课表和本地编辑保存在本机；导出写入你选择的位置。若打开学校门户，该网页的交互由学校服务处理。",
        "提醒与诊断：提醒设置和调度记录保存在本机。启用系统通知后，作业信息可能在系统通知中显示，是否出现在锁屏取决于系统设置。应用可写入不含网页正文或 Cookie 的本机导航诊断事件。",
        "清除数据：用 Android 系统设置清除本应用的存储，可删除本机应用数据（包括会话、作业缓存和本地课表编辑）；不会删除另存的导出文件或第三方服务中的数据。",
    )),
}
