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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class MainActivity : ComponentActivity() {
    private var account: String? = null
    private var signedIn by mutableStateOf(false)
    private var loginExpired by mutableStateOf(false)
    private var snapshot by mutableStateOf<HomeworkCache?>(null)
    private var showingCache by mutableStateOf(false)
    private var syncing by mutableStateOf(false)
    private var probing by mutableStateOf(false)
    private var clearingReminderAccount = false
    private var reminderRefresh: Job? = null
    private var reminderError by mutableStateOf<String?>(null)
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
            refreshReminders()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs.get(this)
        reminders = ReminderRuntime.get(this)
        receiveReminder(intent)
        homeworkSync = HomeworkSync(prefs::homeworkCache) { cache ->
            withContext(Dispatchers.IO) { prefs.saveHomeworkCache(cache) }
        }
        account = currentAccount()
        signedIn = account != null
        snapshot = homeworkSync.restore(account)
        showingCache = snapshot != null
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    AppRoot(reminderTarget, schedule = { modifier ->
                        ScheduleScreen(signedIn, loginExpired, ::login, modifier)
                    }) { modifier ->
                        HomeworkScreen(
                            snapshot, showingCache, signedIn, syncing, error, ::login, ::syncHomework, modifier,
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
        refreshReminders()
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
                val result = probeWorkList(course) { redirect -> ChaoxingApi.forAndroid(userAgent, redirect) }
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
            .setTitle("单课入口核对")
            .setMessage(message)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun syncHomework() {
        if (!signedIn || syncing || probing || clearingReminderAccount) return
        val activeAccount = account ?: return
        val userAgent = WebSettings.getDefaultUserAgent(this)
        syncing = true
        error = null
        lifecycleScope.launch {
            try {
                when (val result = homeworkSync.refresh(activeAccount, { currentAccount() == activeAccount }) {
                    ChaoxingApi.forAndroid(userAgent).fetch()
                }) {
                    is HomeworkSync.Result.Success -> {
                        snapshot = result.cache
                        showingCache = false
                        refreshReminders()
                    }
                    is HomeworkSync.Result.Partial -> {
                        showingCache = snapshot != null
                        error = if (BuildConfig.DEBUG) result.diagnostic.displayText()
                        else "部分课程或作业详情读取失败，请重新同步。"
                    }
                    is HomeworkSync.Result.Failure -> {
                        showingCache = snapshot != null
                        error = when (result) {
                            HomeworkSync.Result.Failure.LOGIN_EXPIRED -> {
                                signedIn = false
                                loginExpired = true
                                "登录已失效，请重新登录学习通。"
                            }
                            HomeworkSync.Result.Failure.UNRECOGNIZED -> "未能识别学习通返回的页面，暂时无法确认作业列表。"
                            HomeworkSync.Result.Failure.NETWORK -> "同步失败，请检查网络后重试。"
                            HomeworkSync.Result.Failure.STORAGE -> "本次结果未能保存，请重新同步。"
                        }
                    }
                }
            } finally {
                syncing = false
            }
        }
    }
}

@Composable
private fun AppRoot(
    reminderTarget: String?,
    schedule: @Composable (Modifier) -> Unit,
    homework: @Composable (Modifier) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(reminderTarget) { if (reminderTarget != null) tab = 0 }
    Scaffold(
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        topBar = {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("作业") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("课表") })
            }
        },
    ) { insets ->
        val savedTabs = rememberSaveableStateHolder()
        Box(Modifier.fillMaxSize().padding(insets)) {
            if (tab == 0) homework(Modifier.fillMaxSize())
            else savedTabs.SaveableStateProvider("schedule") { schedule(Modifier.fillMaxSize()) }
        }
    }
}
