package com.example.homeworkreminder.ui

import android.webkit.WebSettings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.data.maskPhone
import com.example.homeworkreminder.data.snapshotCookies
import com.example.homeworkreminder.net.AccountProfile
import com.example.homeworkreminder.net.currentAccount
import com.example.homeworkreminder.net.fetchAccountProfile
import java.io.IOException
import com.example.homeworkreminder.data.AccountSlot
import com.example.homeworkreminder.data.accountLabel

internal data class AccountRow(val uid: String, val label: String, val isCurrent: Boolean)

internal fun accountRows(slots: List<AccountSlot>, currentUid: String?): List<AccountRow> =
    slots.map { AccountRow(it.uid, accountPrimaryLine(it.phone, it.name, it.uid), it.uid == currentUid) }

internal fun accountPrimaryLine(phone: String?, name: String?, uid: String?): String =
    accountLabel(phone, name, uid)

@Composable
internal fun AccountScreen(
    uid: String?, signedIn: Boolean, loginExpired: Boolean, busy: Boolean,
    onBack: () -> Unit, onLogin: () -> Unit, onAdd: (() -> Unit) -> Unit,
    onSwitch: (AccountSlot, () -> Unit) -> Unit, onLogout: (() -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = remember(context) { Prefs.get(context) }
    var profile by remember(uid) { mutableStateOf(uid?.let(prefs::cachedAccountProfile)) }
    var loading by remember(uid) { mutableStateOf(uid != null) }
    var failed by remember(uid) { mutableStateOf(false) }
    var retry by remember(uid) { mutableStateOf(0) }
    var list by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var confirmAdd by rememberSaveable { mutableStateOf(false) }
    var slots by remember { mutableStateOf(prefs.accountSlots()) }
    fun slotFor(owner: String, data: AccountProfile?) = AccountSlot(
        owner, data?.phone, data?.name, data?.school, snapshotCookies(), System.currentTimeMillis(),
    )
    fun saveCurrent(): Boolean {
        if (uid == null) return true
        val saved = currentAccount() == uid && prefs.saveAccountSlot(slotFor(uid, profile)) { currentAccount() == uid }
        if (!saved) Toast.makeText(context, "未能保存当前账号，请重试。", Toast.LENGTH_SHORT).show()
        return saved
    }
    LaunchedEffect(uid, retry, list, busy) {
        if (uid == null || list || busy) return@LaunchedEffect
        loading = true
        failed = false
        val fetched = try {
            fetchAccountProfile(WebSettings.getDefaultUserAgent(context))
        } catch (_: IOException) {
            null
        }
        if (currentAccount() == uid && fetched != null && !fetched.isEmpty()) {
            val merged = AccountProfile(fetched.phone ?: profile?.phone, fetched.name ?: profile?.name,
                fetched.school ?: profile?.school)
            profile = merged
            if (!loginExpired) {
                val slot = slotFor(uid, merged)
                if (prefs.saveAccountSlot(slot) { currentAccount() == uid }) prefs.saveAccountProfile(slot)
            }
        }
        loading = false
        failed = maskPhone(fetched?.phone) == null || currentAccount() != uid
    }
    val back: () -> Unit = { if (list) list = false else onBack() }
    BackHandler { if (!busy) back() }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back, enabled = !busy) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(if (list) "切换账号" else "账号", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp)) {
            if (list) {
                val rows = accountRows(slots, uid)
                rows.zip(slots).forEach { (row, target) ->
                    ListItem(
                        headlineContent = { Text(row.label) },
                        supportingContent = if (row.isCurrent) ({ Text("当前账号") }) else null,
                        modifier = if (row.isCurrent) Modifier else Modifier.clickable(enabled = !busy) {
                            onSwitch(target, onBack)
                        },
                    )
                    HorizontalDivider()
                }
            } else {
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Text(profile?.name?.trim()?.take(1)?.ifBlank { "账" } ?: "账")
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val label = accountPrimaryLine(profile?.phone, profile?.name, uid)
                            Text(if (loading && profile == null) "正在读取账号信息…" else label,
                                style = MaterialTheme.typography.titleMedium)
                            val subtitle = listOfNotNull(profile?.name, profile?.school).map { it.trim() }
                                .filter { it.isNotEmpty() && it != label }.distinct().joinToString(" · ")
                            if (subtitle.isNotEmpty()) Text(subtitle)
                            Text(when { loginExpired -> "登录已失效"; signedIn -> "已登录"; else -> "未登录" })
                        }
                    }
                }
                if (failed) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("未能读取手机号", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { retry++ }, enabled = !busy) { Text("重试") }
                }
                if (!signedIn) TextButton(onClick = onLogin, enabled = !busy) {
                    Text(if (loginExpired) "重新登录" else "登录学习通")
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            if (list) {
                OutlinedButton(onClick = { if (saveCurrent()) onAdd(onBack) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth()) { Text("添加账号") }
            } else {
                OutlinedButton(onClick = {
                    if (saveCurrent()) {
                        slots = prefs.accountSlots()
                        // 只有一个已存账号时，「切换账号」实际要先退出再去登录另一个，属破坏性操作，必须先确认。
                        if (slots.any { it.uid != uid }) list = true else confirmAdd = true
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("切换账号") }
                TextButton(onClick = { confirm = true }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("退出登录")
                }
            }
        }
    }
    if (confirmAdd) AlertDialog(
        onDismissRequest = { confirmAdd = false }, title = { Text("切换账号") },
        text = { Text("目前只保存了一个账号。切换需要先退出当前账号，再登录另一个账号；本机作业缓存会在退出时清除，学习通密码不受影响。是否继续？") },
        confirmButton = {
            TextButton(onClick = { confirmAdd = false; onAdd(onBack) }, enabled = !busy) { Text("继续") }
        },
        dismissButton = { TextButton(onClick = { confirmAdd = false }) { Text("取消") } },
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, title = { Text("退出登录") },
        text = { Text("退出后本机保存的作业缓存、提醒设置和该账号记录会被清除，学习通密码不受影响。是否继续？") },
        confirmButton = { TextButton(onClick = { confirm = false; onLogout(onBack) }, enabled = !busy) { Text("退出") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
}
