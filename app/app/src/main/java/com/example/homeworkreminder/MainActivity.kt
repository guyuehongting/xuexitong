package com.example.homeworkreminder

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.webkit.WebSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.example.homeworkreminder.data.Course
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.net.WorkListResponse
import com.example.homeworkreminder.net.ChaoxingApi
import com.example.homeworkreminder.net.HomeworkSync
import com.example.homeworkreminder.net.currentAccount
import com.example.homeworkreminder.net.probeWorkList
import com.example.homeworkreminder.reminder.DEBUG_JOB_ID
import com.example.homeworkreminder.reminder.EXTRA_REMINDER_JOB
import com.example.homeworkreminder.reminder.ReminderRuntime
import com.example.homeworkreminder.ui.ReminderControls
import com.example.homeworkreminder.ui.HomeworkScreen
import com.example.homeworkreminder.ui.LoginActivity
import com.example.homeworkreminder.ui.ScheduleScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class MainActivity : ComponentActivity() {
    @Volatile private var account: String? = null
    private var signedIn by mutableStateOf(false)
    private var loginExpired by mutableStateOf(false)
    private var snapshot by mutableStateOf<HomeworkCache?>(null)
    private var showingCache by mutableStateOf(false)
    private var syncing by mutableStateOf(false)
    private var syncProgress by mutableStateOf<String?>(null)
    private var savingHomework by mutableStateOf(false)
    private var syncJob: Job? = null
    private var syncDiagnostic by mutableStateOf<String?>(null)
    private var cacheAccountUnconfirmed by mutableStateOf(false)
    private var probing by mutableStateOf(false)
    private var clearingReminderAccount = false
    private var reminderRefresh: Job? = null
    private var reminderError by mutableStateOf<String?>(null)
    private var scheduleEditing by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private lateinit var homeworkSync: HomeworkSync
    private lateinit var reminders: ReminderRuntime
    private var reminderTarget by mutableStateOf<String?>(null)
    private val openLogin = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            account = currentAccount()
            signedIn = account != null
            loginExpired = false
            snapshot = account?.let(homeworkSync::restore)
            showingCache = snapshot != null
            cacheAccountUnconfirmed = false
            syncDiagnostic = null
            error = null
            refreshReminders()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs.get(this)
        reminders = ReminderRuntime.get(this)
        receiveReminder(intent)
        homeworkSync = HomeworkSync(prefs::homeworkCache) { cache, stillCurrent ->
            savingHomework = true
            syncProgress = "正在保存完整结果"
            withContext(Dispatchers.IO) { prefs.saveHtmlHomeworkCache(cache, stillCurrent) }
        }
        account = currentAccount()
        signedIn = account != null
        snapshot = homeworkSync.restore(account)
        showingCache = snapshot != null
        cacheAccountUnconfirmed = account == null && snapshot != null
        setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.lightColorScheme(
                primary = androidx.compose.ui.graphics.Color(0xFF1E6FE8),
                primaryContainer = androidx.compose.ui.graphics.Color(0xFFDDEBFF),
                onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF123D78),
                surface = androidx.compose.ui.graphics.Color(0xFFF8FAFE),
                surfaceContainer = androidx.compose.ui.graphics.Color(0xFFEEF3FA),
            )) {
                Surface(Modifier.fillMaxSize()) {
                    AppRoot(reminderTarget, scheduleEditing, { scheduleEditing = it }, schedule = { modifier, onImmersive ->
                        ScheduleScreen(signedIn, loginExpired, ::login, modifier, onEditingChange = onImmersive)
                    }) { modifier ->
                        HomeworkScreen(
                            snapshot, showingCache, signedIn, syncing, error, ::login, ::syncHomework, modifier,
                            onOpenWeb = { startActivity(Intent(this@MainActivity, com.example.homeworkreminder.ui.HomeworkWebActivity::class.java)) },
                            syncProgress = syncProgress,
                            onCancel = { if (!savingHomework) syncJob?.cancel() },
                            saving = savingHomework,
                            loginExpired = loginExpired,
                            diagnostic = syncDiagnostic,
                            cacheAccountUnconfirmed = cacheAccountUnconfirmed,
                            onProbe = if (BuildConfig.DEBUG) ::selectProbeCourse else null,
                            probing = probing,
                            reminderTarget = reminderTarget,
                            onReminderTargetShown = { reminderTarget = null },
                            reminderControls = { ReminderControls(reminders, reminderError) },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val live = currentAccount()
        if (!syncing && !clearingReminderAccount && live != account) {
            adoptAccount(live)
            error = null
            syncDiagnostic = null
        }
        refreshReminders()
    }

    private fun adoptAccount(live: String?) {
        account = live
        signedIn = live != null
        loginExpired = false
        snapshot = homeworkSync.restore(live)
        showingCache = snapshot != null
        cacheAccountUnconfirmed = live == null && snapshot != null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveReminder(intent)
    }

    private fun receiveReminder(intent: Intent) {
        val target = intent.getStringExtra(EXTRA_REMINDER_JOB) ?: return
        intent.removeExtra(EXTRA_REMINDER_JOB)
        if ((BuildConfig.DEBUG && target == DEBUG_JOB_ID) || target.length == 64 && target.all { it in "0123456789abcdef" }) {
            reminderTarget = target
        }
    }

    private fun refreshReminders() {
        if (clearingReminderAccount) return
        reminderRefresh?.cancel()
        reminderRefresh = lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { reminders.refresh() }
                reminderError = null
            } catch (_: IOException) {
                reminderError = "未能重排截止提醒。请减少提醒档位，或重新打开应用重试。"
            }
        }
    }

    private fun login() {
        if (probing || syncing || clearingReminderAccount) return
        clearingReminderAccount = true
        lifecycleScope.launch {
            try {
                reminderRefresh?.cancelAndJoin()
                withContext(Dispatchers.IO) { reminders.clearAccount() }
            } catch (_: IOException) {
                reminderError = "未能清理旧账号的提醒设置。"
                error = "未能停止旧账号的提醒，请重试登录。"
                return@launch
            } finally { clearingReminderAccount = false }
            snapshot = null
            showingCache = false
            cacheAccountUnconfirmed = false
            syncDiagnostic = null
            error = null
            account = null
            signedIn = false
            openLogin.launch(Intent(this@MainActivity, LoginActivity::class.java))
        }
    }

    private fun selectProbeCourse() {
        if (!BuildConfig.DEBUG || !signedIn || syncing || probing || clearingReminderAccount) return
        val activeAccount = account ?: return
        val userAgent = WebSettings.getDefaultUserAgent(this)
        probing = true
        lifecycleScope.launch {
            try {
                val courses = ChaoxingApi.forAndroid(userAgent).fetchCourses()
                if (currentAccount() != activeAccount) {
                    showProbeNotice("登录状态已变更")
                } else if (courses.isEmpty()) {
                    showProbeNotice("未取得可对照的课程")
                } else {
                    val labels = courses.mapIndexed { index, course -> "${index + 1}. ${course.name}" }.toTypedArray()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("选择对照课程")
                        .setItems(labels) { _, index -> runCourseProbe(courses[index], activeAccount, userAgent) }
                        .setNeutralButton("复现第 1 门") { _, _ -> runCourseProbe(courses.first(), activeAccount, userAgent) }
                        .setNegativeButton("取消", null)
                        .show()
                }
            } catch (_: IOException) {
                showProbeNotice("未能读取课程")
            } finally {
                probing = false
            }
        }
    }

    private fun runCourseProbe(course: Course, activeAccount: String, userAgent: String) {
        if (probing || syncing || !signedIn) return
        if (account != activeAccount || currentAccount() != activeAccount) {
            showProbeNotice("登录状态已变更")
            return
        }
        probing = true
        lifecycleScope.launch {
            try {
                val result = probeWorkList(course) { redirect, response -> ChaoxingApi.forAndroid(userAgent, redirect, response) }
                val message = if (currentAccount() == activeAccount) result.displayText() else "登录状态已变更"
                showProbeNotice(message)
            } finally {
                probing = false
            }
        }
    }

    private fun showProbeNotice(message: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle("旧路线单课对照")
            .setMessage(message)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun syncHomework() {
        if (!signedIn || syncing || probing || clearingReminderAccount) return
        val activeAccount = account ?: return
        syncing = true
        syncProgress = "正在读取课程列表"
        syncDiagnostic = null
        error = null
        syncJob = lifecycleScope.launch {
            try {
                var redirected = false
                var response: WorkListResponse? = null
                val api = ChaoxingApi.forAndroid(WebSettings.getDefaultUserAgent(this@MainActivity),
                    { redirected = true }, { response = it })
                val result = homeworkSync.refresh(activeAccount, {
                    account == activeAccount && currentAccount() == activeAccount
                }) { api.fetch { progress ->
                    response = null
                    redirected = false
                    syncProgress = progress.displayText()
                } }
                if (result !is HomeworkSync.Result.Success) {
                    showingCache = snapshot != null
                    syncDiagnostic = buildString {
                        if (result is HomeworkSync.Result.Partial) appendLine(result.diagnostic.displayText())
                        response?.let { appendLine("HTTP ${it.status} · 媒体类型：${it.media.label}") }
                        append("HTTP 跳转：${if (redirected) "有" else "未观察到"}")
                        api.listStructure?.let { appendLine(); append("goTask：${it.goTask} · 结构行：${it.rows} · 续页标志：${it.continuation}") }
                    }
                }
                when (result) {
                    is HomeworkSync.Result.Success -> {
                        snapshot = result.cache
                        showingCache = false
                        cacheAccountUnconfirmed = false
                        refreshReminders()
                    }
                    is HomeworkSync.Result.Partial -> error = result.diagnostic.userMessage()
                    is HomeworkSync.Result.Failure -> error = when (result) {
                        HomeworkSync.Result.Failure.LOGIN_EXPIRED -> {
                            signedIn = false
                            loginExpired = true
                            cacheAccountUnconfirmed = snapshot != null
                            "登录已失效，请重新登录学习通。"
                        }
                        HomeworkSync.Result.Failure.SESSION_CHANGED -> {
                            adoptAccount(currentAccount())
                            "登录状态已变更，本次同步已停止。"
                        }
                        HomeworkSync.Result.Failure.ACCESS_RESTRICTED -> if (response?.status == 429)
                            "请求过于频繁，请稍后重试。" else "请在学习通核对课程访问权限。"
                        HomeworkSync.Result.Failure.UNRECOGNIZED -> "返回页面结构未识别，请在学习通查看作业。"
                        HomeworkSync.Result.Failure.NETWORK -> "请检查网络后重试。"
                        HomeworkSync.Result.Failure.STORAGE -> "本次结果未能保存，请重试。"
                    }
                }
            } catch (cancelled: CancellationException) {
                val live = currentAccount()
                if (live != activeAccount) adoptAccount(live)
                showingCache = snapshot != null
                error = "已取消同步。"
                throw cancelled
            } finally {
                syncProgress = null
                savingHomework = false
                syncing = false
            }
        }
    }
}

@Composable
private fun AppRoot(
    reminderTarget: String?,
    immersive: Boolean,
    onImmersiveChange: (Boolean) -> Unit,
    schedule: @Composable (Modifier, (Boolean) -> Unit) -> Unit,
    homework: @Composable (Modifier) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(0) }
    // 外部提醒只回作业页：先退出课表编辑态，避免留下被隐藏的 tab
    LaunchedEffect(reminderTarget) {
        if (reminderTarget != null) {
            onImmersiveChange(false)
            tab = 0
        }
    }
    LaunchedEffect(tab) { if (tab != 1) onImmersiveChange(false) }
    Scaffold(
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        topBar = {
            if (!immersive) TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("作业") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("课表") })
            }
        },
    ) { insets ->
        val savedTabs = rememberSaveableStateHolder()
        Box(Modifier.fillMaxSize().padding(insets)) {
            if (tab == 0) homework(Modifier.fillMaxSize())
            else savedTabs.SaveableStateProvider("schedule") { schedule(Modifier.fillMaxSize(), onImmersiveChange) }
        }
    }
}
