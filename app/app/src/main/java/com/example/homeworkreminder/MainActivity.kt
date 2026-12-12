package com.example.homeworkreminder

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.CookieManager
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Person
import com.example.homeworkreminder.ui.HomeworkTheme
import com.example.homeworkreminder.ui.MatchStatusBarToSurface
import com.example.homeworkreminder.ui.DetailWait
import com.example.homeworkreminder.schedule.PeriodTimesStore
import com.example.homeworkreminder.schedule.SchoolPeriods
import com.example.homeworkreminder.ui.selectionAccent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.activityDetailUrl
import com.example.homeworkreminder.data.courseActivitiesUrl
import com.example.homeworkreminder.data.noticeDetail
import com.example.homeworkreminder.data.canOpenNoticePage
import com.example.homeworkreminder.net.HomeworkSessionChanged
import com.example.homeworkreminder.ui.HomeworkPage
import com.example.homeworkreminder.data.TestMode
import com.example.homeworkreminder.data.demoInbox
import com.example.homeworkreminder.data.demoInboxWithReadKeys
import com.example.homeworkreminder.data.SubmittedMark
import com.example.homeworkreminder.data.SubmittedMarks
import com.example.homeworkreminder.ui.SubmitSuccessSignal
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.data.AccountSlot
import com.example.homeworkreminder.data.restoreCookies
import com.example.homeworkreminder.data.snapshotCookies
import com.example.homeworkreminder.data.accountLabel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.example.homeworkreminder.data.HomeworkDot
import com.example.homeworkreminder.data.HOMEWORK_DOT_WINDOW_MS
import com.example.homeworkreminder.ui.HomeworkDotOverlay
import kotlinx.coroutines.delay
import com.example.homeworkreminder.net.WorkListResponse
import com.example.homeworkreminder.net.ChaoxingApi
import com.example.homeworkreminder.net.HomeworkSync
import com.example.homeworkreminder.net.NoticeSync
import com.example.homeworkreminder.net.HomeworkDetails
import com.example.homeworkreminder.ui.HomeworkWebActivity
import com.example.homeworkreminder.ui.WebViewWarmUp
import com.example.homeworkreminder.ui.NavDiag
import com.example.homeworkreminder.net.currentAccount
import com.example.homeworkreminder.net.nextPollDelayMillis
import com.example.homeworkreminder.reminder.isReminderJobId
import com.example.homeworkreminder.reminder.EXTRA_REMINDER_JOB
import com.example.homeworkreminder.reminder.EXTRA_NOTICE_OWNER
import com.example.homeworkreminder.reminder.EXTRA_NOTICE_COURSE_URL
import com.example.homeworkreminder.reminder.EXTRA_OPEN_HOMEWORK
import com.example.homeworkreminder.reminder.ReminderRuntime
import com.example.homeworkreminder.reminder.NotificationPrompt
import com.example.homeworkreminder.reminder.notificationPrompt
import com.example.homeworkreminder.ui.HomeworkScreen
import com.example.homeworkreminder.ui.InAppReminderDialogue
import com.example.homeworkreminder.ui.LoginActivity
import com.example.homeworkreminder.ui.MineScreen
import com.example.homeworkreminder.ui.NoticeDetailScreen
import com.example.homeworkreminder.ui.NoticeInboxScreen
import com.example.homeworkreminder.ui.ScheduleScreen
import com.example.homeworkreminder.ui.SubmitSuccessOverlay
import com.example.homeworkreminder.ui.shouldAutoSyncOnLaunch
import com.example.homeworkreminder.widget.ACTION_WIDGET_HOMEWORK
import com.example.homeworkreminder.widget.ACTION_WIDGET_NOTICES
import com.example.homeworkreminder.widget.ACTION_WIDGET_SCHEDULE
import com.example.homeworkreminder.widget.WidgetRefresh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private var autoSyncedOnLaunch = false
private var expiredLaunchAccount: String? = null

// 等网页自己上屏之后再把首页补出来，避开两者抢主线程的那一段。
private const val HANDOFF_COMPOSE_DELAY_MS = 2400L

// 等界面真正在前台且画完之后，再付 Chromium 初始化这笔账。
private const val WEB_VIEW_WARM_UP_DELAY_MS = 900L

private class TabRequest(val tab: Int)

class MainActivity : ComponentActivity() {
    private var autoSyncOnLaunch by mutableStateOf(true)
    private var motionEnabled by mutableStateOf(true)
    @Volatile private var account: String? = null
    private var signedIn by mutableStateOf(false)
    private var loginExpired by mutableStateOf(false)
    private var snapshot by mutableStateOf<HomeworkCache?>(null)
    private var details by mutableStateOf<HomeworkDetails?>(null)
    private var detailRequest by mutableStateOf<String?>(null)
    private var detailRequestAccount: String? = null
    private var showingCache by mutableStateOf(false)
    private var syncing by mutableStateOf(false)
    private var syncProgress by mutableStateOf<String?>(null)
    private var savingHomework by mutableStateOf(false)
    private var syncJob: Job? = null
    private var syncDiagnostic by mutableStateOf<String?>(null)
    private var cacheAccountUnconfirmed by mutableStateOf(false)
    private var clearingReminderAccount by mutableStateOf(false)

    // 本次 onCreate 已经把用户交给网页，这一屏不会被看到，界面推迟到网页上屏后再建。
    private var handedOff = false

    // 界面只建一次：交给网页那条路会推迟建，返回时由 onResume 补上。
    private var composed = false
    private var resumedOnce = false
    private var reminderRefresh: Job? = null

    // 界面拆到 composeUi() 里之后仍要用；只在 onCreate 里赋一次。
    private lateinit var prefs: Prefs
    private var reminderError by mutableStateOf<String?>(null)
    private var scheduleEditing by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private lateinit var homeworkSync: HomeworkSync
    private lateinit var reminders: ReminderRuntime
    private var reminderTarget by mutableStateOf<String?>(null)
    private var inboxOpen by mutableStateOf(false)
    // 当前正在看的通知详情；存在时压过收件箱列表显示。
    private var inboxDetail by mutableStateOf<InboxNotice?>(null)
    private var tabRequest by mutableStateOf<TabRequest?>(null)
    private var inboxNotices by mutableStateOf<List<InboxNotice>>(emptyList())
    private var demoNotices by mutableStateOf(demoInbox)
    private var noticeStatus by mutableStateOf<String?>(null)
    private var noticeSyncing by mutableStateOf(false)
    private var noticeAlertsEnabled by mutableStateOf(true)
    private var noticeJob: Job? = null
    @Volatile private var noticeGeneration = 0
    private var noticeLoadRevision = 0
    private var resumed by mutableStateOf(false)
    private var suppressInApp by mutableStateOf(false)
    private var homeworkDotEnabled by mutableStateOf(false)
    private var homeworkDotRevision by mutableStateOf(0)
    private var inAppShown = false
    private var inAppBatch by mutableStateOf<List<HomeworkCache.Entry>>(emptyList())
    private var notificationRequested by mutableStateOf(false)
    // 通知能不能真的发出去：关掉或没授权时 notify() 静默失败，界面上必须把这一步说出来。
    private var notificationsAllowed by mutableStateOf(true)
    private val openLogin = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            resetNoticeAccount()
            account = currentAccount()
            signedIn = account != null
            loginExpired = false
            detailRequest = null
            detailRequestAccount = null
            val restored = account?.let(homeworkSync::restoreWithDetails)
            snapshot = restored?.first
            details = restored?.second
            showingCache = snapshot != null
            cacheAccountUnconfirmed = false
            syncDiagnostic = null
            error = null
            if (inboxOpen) reloadNoticeInbox()
            refreshAccountWidgets()
            refreshReminders()
        }
    }

    private val askNotificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // 系统授权框只弹一次，所以无论用户点允许还是拒绝都要记下来：拒绝后再 launch 不会有任何界面。
        notificationRequested = true
        reminders.markNotificationPromptRequested()
        notificationsAllowed = reminders.notificationsAllowed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NavDiag.event("ACT_START")
        // 作息要先于任何界面读取，课表时间列、当前节高亮和讲解都靠它。
        SchoolPeriods.applyCustom(PeriodTimesStore.load(this))
        prefs = Prefs.get(this)
        autoSyncOnLaunch = prefs.autoSyncOnLaunch()
        motionEnabled = prefs.motionEnabled()
        homeworkDotEnabled = prefs.homeworkDotEnabled()
        noticeAlertsEnabled = prefs.noticeAlertsEnabled()
        reminders = ReminderRuntime.get(this)
        notificationsAllowed = reminders.notificationsAllowed()
        notificationRequested = prefs.notificationPromptRequested()
        homeworkSync = HomeworkSync(
            prefs::homeworkCache, { SubmittedMarks(prefs, it).all() },
            { owner, ids -> SubmittedMarks(prefs, owner).removeAll(ids) },
        ) { cache, stillCurrent ->
            savingHomework = true
            syncProgress = "正在保存完整结果"
            withContext(Dispatchers.IO) { prefs.saveHtmlHomeworkCache(cache, stillCurrent) }
        }
        account = currentAccount()
        signedIn = account != null
        NavDiag.event("ACT_PREFS")
        homeworkSync.restoreWithDetails(account).let { (restored, restoredDetails) ->
            snapshot = restored
            details = restoredDetails
        }
        showingCache = snapshot != null
        cacheAccountUnconfirmed = account == null && snapshot != null
        inboxOpen = savedInstanceState?.getBoolean("notice.inbox.open") == true
        val demoRead = savedInstanceState?.getStringArrayList("notice.demo.read").orEmpty()
        if (TestMode.demoMode) demoNotices = demoInboxWithReadKeys(prefs.demoNoticeReadKeys() + demoRead)
        if (inboxOpen) reloadNoticeInbox()
        receiveNavigation(intent)
        if (handedOff) {
            // 点通知直进网页时这一屏用户根本看不到，而它的首帧要 1.1 秒，且和网页在同一个主线程上，
            // 会把网页的启动一起堵在后面。等网页自己上屏后再补建，返回时界面已经在了。
            lifecycleScope.launch {
                delay(HANDOFF_COMPOSE_DELAY_MS)
                composeUi()
            }
            return
        }
        composeUi()
    }

    private fun composeUi() {
        if (composed) return
        composed = true
        setContent {
            LaunchedEffect(Unit) {
                withFrameNanos { }
                NavDiag.event("FIRST_FRAME")
            }
            HomeworkTheme(motionEnabled = motionEnabled) {
                MatchStatusBarToSurface()
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    autoSyncHomeworkOnLaunch()
                }
                // Chromium 首次初始化要占主线程约 0.3 秒。两个前提：界面已经画完，
                // 且 MainActivity 真的在前台——点通知直接进网页时它已经退到后台，
                // 这时再建 WebView 只会跟正在加载的可见页面抢主线程。
                LaunchedEffect(Unit) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        delay(WEB_VIEW_WARM_UP_DELAY_MS)
                        if (WebViewWarmUp.begin()) {
                            NavDiag.event("WARM_UP")
                            WebViewWarmUp.warm(this@MainActivity)
                        }
                    }
                }
                InAppReminderHost()
                NoticePolling()
                Surface(Modifier.fillMaxSize()) {
                    AppRoot(reminderTarget, tabRequest, scheduleEditing, { scheduleEditing = it }, onLeaveHomework = {
                        // 只清详情不清列表：从课表/我的回来还应该停在收件箱列表。
                        inboxDetail = null
                    }, dot = { openList ->
                        HomeworkDotHost {
                            closeNoticeInbox()
                            openList()
                        }
                    }, overlay = {
                        SubmitSuccessOverlay(resumed)
                    }, mine = { modifier ->
                        MineScreen(
                            reminders, reminderError, modifier, signedIn, loginExpired, ::login,
                            resumed = resumed,
                            accountUid = account, accountBusy = syncing || clearingReminderAccount,
                            onAddAccount = ::addAccount, onSwitchAccount = ::switchAccount,
                            onLogout = { done -> logout(); done() }, homeworkDotEnabled = homeworkDotEnabled,
                            onHomeworkDotEnabledChange = { enabled ->
                                if (prefs.setHomeworkDotEnabled(enabled)) homeworkDotEnabled = enabled
                                else toast("未能保存小浮点设置，请重试。")
                            },
                            autoSyncOnLaunch = autoSyncOnLaunch,
                            onAutoSyncOnLaunchChange = { enabled ->
                                if (prefs.setAutoSyncOnLaunch(enabled)) autoSyncOnLaunch = enabled
                                else toast("未能保存自动刷新设置，请重试。")
                            },
                            motionEnabled = motionEnabled,
                            onMotionEnabledChange = { enabled ->
                                if (prefs.setMotionEnabled(enabled)) motionEnabled = enabled
                                else toast("未能保存动效设置，请重试。")
                            },
                            noticeAlertsEnabled = noticeAlertsEnabled,
                            onNoticeAlertsEnabledChange = { enabled ->
                                if (prefs.setNoticeAlertsEnabled(enabled)) noticeAlertsEnabled = enabled
                                else toast("未能保存通知提醒设置，请重试。")
                            },
                            onOpenNotices = {
                                tabRequest = TabRequest(0)
                                openNoticeInbox()
                            },
                        )
                    }, schedule = { modifier, onImmersive ->
                        ScheduleScreen(loginExpired, ::login, modifier, onEditingChange = onImmersive)
                    }) { modifier ->
                        val owner = account
                        val ownerMarker = remember(owner) { owner?.let { HomeworkCache.ownerKey(it) } }
                        // 「通知」按钮上的红点：没进收件箱也要能看出有新东西。
                        // 演示模式下看演示数据，否则看真实收件箱。
                        val noticeUnread = (if (owner == null && TestMode.demoMode) demoNotices else inboxNotices)
                            .any { !it.isRead }
                        key(ownerMarker ?: "offline") {
                            val homeworkState = rememberSaveableStateHolder()
                            if (inboxOpen) {
                                val demo = owner == null && TestMode.demoMode
                                val available = reminders.noticeInbox.hasEnabledSources
                                val status = when {
                                    demo -> "演示模式 · 示例通知"
                                    noticeSyncing -> "正在同步通知"
                                    noticeStatus != null -> noticeStatus
                                    !available -> "考试和其他通知来源暂未开启"
                                    !signedIn -> "登录学习通后可同步通知"
                                    else -> null
                                }
                                // 详情页优先展示：它属于收件箱里的一条，但不再依赖网页。
                                val opened = inboxDetail
                                val source = if (demo) demoNotices else inboxNotices
                                if (opened != null) {
                                    val current = source.firstOrNull { it.sourceId == opened.sourceId &&
                                        it.notice.key == opened.notice.key } ?: opened
                                    val detail = noticeDetail(current.notice, current.sourceName,
                                        nowMillis = System.currentTimeMillis(),
                                        // 快照里的开始时间必须传进来，否则详情页会谎报「未公布」。
                                        startMillis = current.notice.startTimeMillis)
                                    NoticeDetailScreen(
                                        detail,
                                        onBack = { inboxDetail = null },
                                        modifier = modifier,
                                    )
                                } else NoticeInboxScreen(
                                    source, status, noticeSyncing,
                                    onBack = { closeNoticeInbox() },
                                    onRefresh = if (available && signedIn && !clearingReminderAccount) ::syncNoticeInbox else null,
                                    onRead = ::openNotice,
                                    onMarkAllRead = ::markAllNoticesRead,
                                    modifier = modifier,
                                )
                            } else {
                                homeworkState.SaveableStateProvider("list") {
                                    HomeworkScreen(
                                        snapshot, showingCache, signedIn, syncing, error, ::login, ::syncHomework, modifier,
                                        detailIds = details?.targetsFor(snapshot)?.keys.orEmpty(),
                                        onOpenDetail = ::openHomeworkDetail,
                                        detailPendingId = detailRequest,
                                        syncProgress = syncProgress,
                                        onCancel = { if (!savingHomework) syncJob?.cancel() },
                                        saving = savingHomework,
                                        loginExpired = loginExpired,
                                        diagnostic = syncDiagnostic,
                                        cacheAccountUnconfirmed = cacheAccountUnconfirmed,
                                        reminderTarget = reminderTarget,
                                        onReminderTargetShown = { reminderTarget = null },
                                        noticeUnread = noticeUnread,
                                        onOpenNotices = ::openNoticeInbox,
                                        notificationPrompt = if (signedIn) {
                                            notificationPrompt(notificationsAllowed, Build.VERSION.SDK_INT, notificationRequested)
                                        } else NotificationPrompt.NONE,
                                        onNotificationPrompt = ::askForNotifications,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("notice.inbox.open", inboxOpen)
        outState.putStringArrayList("notice.demo.read", ArrayList(demoNotices.filter { it.isRead }.map { it.notice.key }))
    }

    override fun onResume() {
        super.onResume()
        // 从网页返回时若还没建界面（推迟建的那次可能还没到），在这里补上。
        // onCreate 后紧跟的第一次 onResume 不算：那时网页还没上来，建了就等于没推迟。
        if (resumedOnce) composeUi() else resumedOnce = true
        val live = currentAccount()
        if (!clearingReminderAccount && live != account) {
            adoptAccount(live)
            syncJob?.cancel()
            error = null
            syncDiagnostic = null
        }
        refreshReminders()
        notificationsAllowed = reminders.notificationsAllowed()
        // 从系统授权框或通知设置回来时要把两件事都重读：一个入口申请过，另一个入口就不能再弹框。
        notificationRequested = reminders.notificationPromptRequested()
        SubmitSuccessSignal.consume()?.let { (owner, ids) ->
            val id = HomeworkCache.reminderKey(owner, "WORK|${ids.courseId}|${ids.classId}|${ids.workId}")
            val entry = snapshot?.takeIf { owner == live && owner == account && it.matches(owner) }
                ?.tasks?.firstOrNull { it.reminderId == id ||
                    (it.courseId == ids.courseId && it.classId == ids.classId && it.workId == ids.workId) }
            val entryId = entry?.reminderId
            if (entry == null || entryId == null) {
                NavDiag.event("SUBMITTED_MARK_MISSING")
            } else if (SubmittedMarks(Prefs.get(this), owner).put(SubmittedMark(
                    entryId, entry.title, entry.courseName, entry.deadline, entry.deadlineText, System.currentTimeMillis(),
                    ids.courseId, ids.classId, ids.workId,
                    details?.targetsFor(snapshot)?.get(entryId).orEmpty(),
                    details?.answerFor(snapshot, entryId).orEmpty(),
                ))) {
                WidgetRefresh.homework(this)
                syncHomework()
            } else NavDiag.event("SUBMITTED_MARK_WRITE_FAILED")
        }
        resumed = true
    }

    override fun onPause() {
        resumed = false
        inAppBatch = emptyList()
        super.onPause()
    }

    override fun onStop() {
        inAppShown = false
        suppressInApp = false
        super.onStop()
    }

    override fun onDestroy() {
        // 旋转、切深色模式会重建 Activity；这时留着实例（已用 application context，不会泄漏），
        // 省下重建时再付一次 Chromium 初始化的钱。
        if (!isChangingConfigurations) WebViewWarmUp.release()
        super.onDestroy()
    }

    @Composable
    private fun InAppReminderHost() {
        val cache = snapshot
        val demo = TestMode.isDemoHomework(cache)
        val owner = account ?: if (demo) cache?.ownerMarker else null
        fun eligible() = resumed && (signedIn || (demo && owner != null)) && !loginExpired && !syncing &&
            !scheduleEditing && !clearingReminderAccount && !suppressInApp && reminderTarget == null
        val ready = eligible()
        LaunchedEffect(cache, owner, ready) {
            if (!ready || inAppShown || cache == null || owner == null) return@LaunchedEffect
            fun current() = eligible() && snapshot === cache &&
                (if (signedIn) account == owner && currentAccount() == owner else true)
            if (!current()) return@LaunchedEffect
            try {
                val claimKey = if (signedIn) HomeworkCache.ownerKey(owner) else owner
                val batch = reminders.claimInApp(cache, claimKey, ::current)
                if (batch.isNotEmpty() && current()) {
                    inAppShown = true
                    inAppBatch = batch
                }
            } catch (_: IOException) {
                // Do not show a batch that could not be recorded reliably.
            }
        }
        if (ready && inAppBatch.isNotEmpty()) InAppReminderDialogue(inAppBatch) { inAppBatch = emptyList() }
    }

    @Composable
    private fun HomeworkDotHost(openList: () -> Unit) {
        val prefs = Prefs.get(this)
        val cache = snapshot
        val demo = TestMode.isDemoHomework(cache)
        val owner = account ?: if (demo) cache?.ownerMarker else null
        val ready = homeworkDotEnabled && resumed && (signedIn || (demo && owner != null)) &&
            !loginExpired && !clearingReminderAccount
        val revision = homeworkDotRevision
        var now by androidx.compose.runtime.remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(ready, cache) {
            while (ready && cache != null) {
                val time = System.currentTimeMillis()
                now = time
                val transition = cache.tasks.asSequence()
                    .map { HomeworkDot.effectiveDeadline(it, cache.syncedAtMillis) }.filter { it > time }
                    .map { if (it > time + HOMEWORK_DOT_WINDOW_MS) it - HOMEWORK_DOT_WINDOW_MS else it }
                    .minOrNull()
                delay(transition?.let { (it - time).coerceIn(1L, 60_000L) } ?: 60_000L)
            }
        }
        fun select(time: Long): HomeworkDot.Batch {
            if (!ready || owner == null || cache == null) return HomeworkDot.Batch(emptyList())
            return HomeworkDot.select(owner, cache, time, prefs.clickedHomeworkDots(owner))
        }
        val batch = androidx.compose.runtime.remember(ready, owner, cache, now, revision) { select(now) }
        HomeworkDotOverlay(batch, Modifier.fillMaxSize()) {
            if (owner == null || cache == null) return@HomeworkDotOverlay
            fun current() = ready && !loginExpired && homeworkDotEnabled && !clearingReminderAccount &&
                snapshot === cache && (if (signedIn) account == owner && currentAccount() == owner else true)
            if (!resumed || !current()) return@HomeworkDotOverlay
            val clickTime = System.currentTimeMillis()
            val clicked = select(clickTime)
            if (clicked != batch) {
                now = System.currentTimeMillis()
                return@HomeworkDotOverlay
            }
            // 点一次只消掉一条：数字减一，并跳到那条作业的卡片。hits 已按截止时间升序。
            val next = clicked.hits.firstOrNull() ?: return@HomeworkDotOverlay
            if (!prefs.markHomeworkDotsClicked(owner, mapOf(next.clickedKey to next.deadline), clickTime, ::current)) {
                toast("未能保存小浮点记录，请重试。")
                return@HomeworkDotOverlay
            }
            homeworkDotRevision++
            reminderTarget = next.reminderId
            openList()
        }
    }

    private fun openHomeworkDetail(id: String) {
        val live = currentAccount()
        val activeAccount = account
        if (activeAccount != null && live != activeAccount) {
            adoptAccount(live)
            toast("登录状态已变更，请重新打开详情。")
            return
        }
        val target = details?.targetsFor(snapshot)?.get(id)
        val status = snapshot?.tasks?.firstOrNull { it.reminderId == id }?.status.orEmpty()
        when (DetailRecovery.action(signedIn && activeAccount != null, target != null, clearingReminderAccount,
            canSync = DetailRecovery.canSync(status))) {
            DetailRecovery.Action.MISSING_LINK -> toast("这份作业缺少详情链接")
            DetailRecovery.Action.OPEN -> if (activeAccount != null && target != null) launchDetail(id, target, activeAccount)
            DetailRecovery.Action.LOGIN -> toast("请先登录学习通，再打开作业详情。")
            DetailRecovery.Action.BUSY -> toast("正在切换账号，请稍后再打开详情。")
            DetailRecovery.Action.SYNC -> {
                if (activeAccount == null) return
                // 冷启动只有缓存列表时没有详情链接：复用已授权同步按稳定 ID 找回，链接只留在内存。
                detailRequest = id
                detailRequestAccount = activeAccount
                // 点下去就把详情页立起来：顶部栏和加载提示立刻可见，不用对着列表页等。
                DetailWait.begin(id)
                HomeworkWebActivity.openWaitingDetail(this, id)
                if (!syncing) recoverHomeworkDetail(id, activeAccount)
            }
        }
    }

    private fun recoverHomeworkDetail(id: String, owner: String) {
        val cache = snapshot?.takeIf { it.matches(owner) }
        val entry = cache?.tasks?.firstOrNull { it.reminderId == id }
        if (cache == null || entry == null || entry.courseId.isNullOrBlank()) {
            syncHomework()
            return
        }
        // 单课补链期间复用同步互斥状态，避免全量结果和内存补链相互覆盖。
        syncing = true
        syncJob = lifecycleScope.launch {
            val stillCurrent = { account == owner && currentAccount() == owner && !clearingReminderAccount }
            // 补链没拿到链接时要退回全量同步，而 syncHomework() 自己会检查 syncing。
            // 互斥必须在回退之前放开，否则全量同步被自己挡回去，详情页只能一直转圈。
            var delivered = false
            var fallback = false
            var aborted = false
            try {
                val target = try {
                    val api = ChaoxingApi.forAndroid(WebSettings.getDefaultUserAgent(this@MainActivity), stillCurrent = stillCurrent)
                    HomeworkPage.mobileDetail(api.recoverHomeworkDetail(owner, entry)?.mobileDetailUrl)
                } catch (_: HomeworkSessionChanged) {
                    null
                }
                if (detailRequest != id || detailRequestAccount != owner) {
                    // 用户已经离开这个详情页，补链结果作废，不要让它影响下一次打开。
                    aborted = true
                } else if (!stillCurrent() || snapshot !== cache) {
                    failPendingDetail("登录状态或作业列表已变更，请重新打开详情。")
                    aborted = true
                } else if (DetailWait.isWaiting(id)) {
                    if (target == null) {
                        fallback = true
                    } else {
                        // 链接属于当前列表，只更新内存，不保存单课快照或触发新作业通知。
                        details = (details ?: HomeworkDetails.from(owner, cache)).withRecoveredTarget(cache, id, target)
                        DetailWait.deliver(id, target, details?.answerFor(cache, id), detailGuard(id, target, owner))
                        delivered = true
                    }
                }
            } catch (cancelled: CancellationException) {
                if (detailRequest == id && detailRequestAccount == owner) {
                    failPendingDetail("已取消同步，未打开详情。")
                    detailRequest = null
                    detailRequestAccount = null
                }
                throw cancelled
            } finally {
                syncing = false
            }
            // 只有「确实要回退且等待页还在」时才把请求留给全量同步接管；其余情况一律收尾。
            val canFallback = fallback && detailRequest == id && detailRequestAccount == owner &&
                stillCurrent() && DetailWait.isWaiting(id)
            if (canFallback) {
                syncHomework()
            } else {
                detailRequest = null
                detailRequestAccount = null
            }
        }
    }

    private fun launchDetail(id: String, target: String, activeAccount: String) {
        val answer = details?.answerFor(snapshot, id)
        val submitted = snapshot?.tasks?.any { it.reminderId == id && !DetailRecovery.canSync(it.status) } == true
        val current = detailGuard(id, target, activeAccount)
        if (submitted) HomeworkWebActivity.openSubmittedDetail(this, target, answer, current)
        else HomeworkWebActivity.openDetail(this, target, answer, current)
    }

    /** 详情页在加载过程中反复用到的「还是不是同一份详情」判定。 */
    private fun detailGuard(id: String, target: String, activeAccount: String): () -> Boolean = {
        DetailRecovery.stillCurrent(
            signedIn, activeAccount, account, currentAccount(), target,
            details?.targetsFor(snapshot)?.get(id),
        )
    }

    /** 正在等待链接的那个详情页要收尾，否则它会一直停在加载圈上。 */
    private fun failPendingDetail(message: String) {
        val request = detailRequest ?: return
        if (DetailWait.isWaiting(request)) DetailWait.fail(request, message)
    }

    /**
     * 通知权限入口：系统授权框没弹过就直接弹，弹过就只能带用户去应用通知设置。
     * 低版本没有 POST_NOTIFICATIONS 运行时权限，launch 出去不会有任何界面，所以也走设置。
     */
    private fun askForNotifications() {
        if (notificationPrompt(notificationsAllowed, Build.VERSION.SDK_INT, notificationRequested) == NotificationPrompt.REQUEST) {
            askNotificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast("找不到通知设置页面。")
        } catch (_: SecurityException) {
            toast("找不到通知设置页面。")
        }
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun adoptAccount(live: String?) {
        resetNoticeAccount()
        inAppBatch = emptyList()
        // 账号变了，正在等链接的详情页也不会再有结果，先把它收掉。
        failPendingDetail("登录状态已变更，请重新打开详情。")
        details = null
        detailRequest = null
        detailRequestAccount = null
        account = live
        signedIn = live != null
        loginExpired = false
        homeworkSync.restoreWithDetails(live).let { (restored, restoredDetails) ->
            snapshot = restored
            details = restoredDetails
        }
        showingCache = snapshot != null
        cacheAccountUnconfirmed = live == null && snapshot != null
        if (inboxOpen) reloadNoticeInbox()
        refreshAccountWidgets()
    }

    private fun refreshAccountWidgets() {
        WidgetRefresh.homework(this)
        WidgetRefresh.notices(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveNavigation(intent)
    }

    private fun receiveNavigation(intent: Intent) {
        when (intent.action) {
            ACTION_WIDGET_SCHEDULE, ACTION_WIDGET_HOMEWORK, ACTION_WIDGET_NOTICES -> {
                val destination = intent.action
                intent.action = null
                suppressInApp = true
                inAppBatch = emptyList()
                reminderTarget = null
                tabRequest = TabRequest(if (destination == ACTION_WIDGET_SCHEDULE) 1 else 0)
                if (destination == ACTION_WIDGET_NOTICES) openNoticeInbox() else closeNoticeInbox()
            }
            else -> receiveReminder(intent)
        }
    }

    private fun receiveReminder(intent: Intent) {
        val noticeOwner = intent.getStringExtra(EXTRA_NOTICE_OWNER)
        if (noticeOwner != null) {
            intent.removeExtra(EXTRA_NOTICE_OWNER)
            val targetUrl = intent.getStringExtra(EXTRA_NOTICE_COURSE_URL)
            intent.removeExtra(EXTRA_NOTICE_COURSE_URL)
            val owner = account
            if (owner != null && HomeworkCache.ownerKey(owner) == noticeOwner && currentAccount() == owner) {
                suppressInApp = true
                inAppBatch = emptyList()
                reminderTarget = null
                tabRequest = TabRequest(0)
                // 旧通知可能没有链接，或链接已失效，仍须能从收件箱找到。
                if (!openNoticeTarget(targetUrl, owner)) openNoticeInbox()
            }
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_HOMEWORK, false)) {
            intent.removeExtra(EXTRA_OPEN_HOMEWORK)
            closeNoticeInbox()
            suppressInApp = true
            inAppBatch = emptyList()
            reminderTarget = null
            tabRequest = TabRequest(0)
        }
        val target = intent.getStringExtra(EXTRA_REMINDER_JOB) ?: return
        intent.removeExtra(EXTRA_REMINDER_JOB)
        if (isReminderJobId(target)) {
            closeNoticeInbox()
            suppressInApp = true
            inAppBatch = emptyList()
            reminderTarget = target
        }
    }

    private fun openNoticeInbox() {
        // 外部入口（系统通知、小组件）应该落在列表，不从上次看过的详情接着显示。
        inboxDetail = null
        inboxOpen = true
        reloadNoticeInbox()
    }

    /** 退出收件箱时一并丢掉详情，防止下次进入时残留上一条的内容。 */
    private fun closeNoticeInbox() {
        inboxOpen = false
        inboxDetail = null
    }

    private fun cancelNoticeSync() {
        noticeGeneration++
        noticeJob?.cancel()
        noticeJob = null
        noticeSyncing = false
        noticeStatus = null
    }

    private fun resetNoticeAccount() {
        cancelNoticeSync()
        inboxNotices = emptyList()
        // 切账号/退出后旧账号的详情必须一并丢掉，否则 ?: opened 会继续展示别人的通知。
        inboxDetail = null
    }

    private fun noticeSession(owner: String, generation: Int): () -> Boolean =
        { noticeGeneration == generation && account == owner && currentAccount() == owner }

    private fun reloadNoticeInbox() {
        val owner = account ?: return
        val stillCurrent = noticeSession(owner, noticeGeneration)
        val revision = ++noticeLoadRevision
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { reminders.noticeInbox.restore(owner) }
            if (revision == noticeLoadRevision && stillCurrent()) inboxNotices = saved
        }
    }

    private fun openNotice(entry: InboxNotice) {
        if (clearingReminderAccount) return
        val owner = account
        // 旧快照和缺少定位参数的活动仍要能从课程列表找到。
        val target = entry.notice.activityDetailUrl(currentAccount()) ?: entry.notice.courseActivitiesUrl()
        val canOpenTarget = canOpenNoticePage(
            target, signedIn && owner != null && currentAccount() == owner,
            demo = owner == null && TestMode.demoMode,
        )
        if (!entry.isRead) markNoticeRead(entry)
        // 打开网页时保留列表位置；会话不可用时仍可查看本地正文。
        if (!canOpenTarget || owner == null || !openNoticeTarget(target, owner)) inboxDetail = entry
    }

    private fun openNoticeTarget(url: String?, owner: String): Boolean {
        val current = noticeSession(owner, noticeGeneration)
        return HomeworkWebActivity.openNoticeTarget(this, url) { !clearingReminderAccount && current() }
            .also { if (it) handedOff = true }
    }

    private fun markNoticeRead(entry: InboxNotice) {
        if (clearingReminderAccount) return
        val owner = account
        if (owner == null && TestMode.demoMode) {
            lifecycleScope.launch {
                val prefs = Prefs.get(this@MainActivity)
                val saved = withContext(Dispatchers.IO) { prefs.markDemoNoticeRead(entry.notice.key) }
                if (saved) {
                    demoNotices = demoNotices.map { if (it == entry) it.copy(isRead = true) else it }
                    WidgetRefresh.notices(this@MainActivity)
                } else toast("未能标记已读，请重试。")
            }
            return
        }
        if (owner == null) return
        val stillCurrent = noticeSession(owner, noticeGeneration)
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { reminders.noticeInbox.markRead(owner, entry, stillCurrent) }
            if (stillCurrent()) {
                if (saved) reloadNoticeInbox() else toast("未能标记已读，请重试。")
            }
        }
    }

    private fun markAllNoticesRead() {
        if (clearingReminderAccount) return
        val owner = account
        if (owner == null && TestMode.demoMode) {
            val keys = demoNotices.filterNot { it.isRead }.map { it.notice.key }
            if (keys.isEmpty()) {
                toast("没有未读通知")
                return
            }
            lifecycleScope.launch {
                val prefs = Prefs.get(this@MainActivity)
                val saved = withContext(Dispatchers.IO) { keys.all { prefs.markDemoNoticeRead(it) } }
                if (saved) {
                    demoNotices = demoNotices.map { it.copy(isRead = true) }
                    WidgetRefresh.notices(this@MainActivity)
                    toast("已全部标为已读")
                } else toast("未能标记已读，请重试。")
            }
            return
        }
        if (owner == null) return
        val stillCurrent = noticeSession(owner, noticeGeneration)
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { reminders.noticeInbox.markAllRead(owner, stillCurrent) }
            if (!stillCurrent()) return@launch
            reloadNoticeInbox()
            toast(if (saved) "已全部标为已读" else "没有未读通知")
        }
    }

    @Composable
    private fun NoticePolling() {
        LaunchedEffect(account, signedIn, clearingReminderAccount, noticeAlertsEnabled) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                reminders.states.map { it.settings.enabled }.distinctUntilChanged()
                    .catch { failure -> if (failure !is IOException) throw failure }
                    .collectLatest { remindersOn ->
                        val interval = nextPollDelayMillis(
                            hasEnabledSources = reminders.noticeInbox.hasEphemeralSources,
                            signedIn = signedIn && !clearingReminderAccount,
                            remindersOn = remindersOn,
                            noticeAppEnabled = noticeAlertsEnabled,
                        ) ?: return@collectLatest
                        // 轮询发起的请求随前台生命周期取消，手动刷新仍走原有流程。
                        coroutineScope {
                            while (isActive) {
                                delay(interval)
                                syncNoticeInbox(this)
                            }
                        }
                    }
            }
        }
    }

    private fun syncNoticeInbox() = syncNoticeInbox(lifecycleScope)

    private fun syncNoticeInbox(scope: CoroutineScope) {
        if (!reminders.noticeInbox.hasEnabledSources || !signedIn || clearingReminderAccount || noticeSyncing) return
        val owner = account ?: return
        val generation = noticeGeneration
        val stillCurrent = noticeSession(owner, generation)
        val api = ChaoxingApi.forAndroid(WebSettings.getDefaultUserAgent(this), stillCurrent = stillCurrent)
        noticeSyncing = true
        noticeStatus = null
        noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = withContext(Dispatchers.IO) { reminders.noticeInbox.refresh(owner, api, stillCurrent = stillCurrent) }
                if (!stillCurrent()) return@launch
                noticeStatus = when (result) {
                    NoticeSync.Result.AlreadyRunning -> "上一次通知同步仍在结束，请稍后重试。"
                    NoticeSync.Result.SessionChanged -> "登录状态已变更，请重试。"
                    is NoticeSync.Result.Finished -> when {
                        result.failedSources.isNotEmpty() ->
                            "${result.failedSources.joinToString("、")}同步未完成，请稍后重试。"
                        result.deliveryFailed -> "已更新收件箱，系统通知发送失败。"
                        else -> null
                    }
                }
                reloadNoticeInbox()
            } finally {
                if (noticeGeneration == generation) noticeSyncing = false
            }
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

    private suspend fun clearSessionCookies() {
        val manager = CookieManager.getInstance()
        suspendCancellableCoroutine<Unit> { continuation ->
            manager.removeAllCookies { if (continuation.isActive) continuation.resume(Unit) }
        }
        withContext(Dispatchers.IO) { manager.flush() }
    }

    private fun addAccount(done: () -> Unit) {
        if (syncing || clearingReminderAccount) return
        clearingReminderAccount = true
        cancelNoticeSync()
        lifecycleScope.launch {
            try {
                clearSessionCookies()
            } catch (_: RuntimeException) {
                toast("未能清除当前会话，请重试。")
                return@launch
            } finally {
                clearingReminderAccount = false
            }
            adoptAccount(null)
            snapshot = null
            showingCache = false
            cacheAccountUnconfirmed = false
            login()
            done()
        }
    }

    private fun switchAccount(target: AccountSlot, done: () -> Unit) {
        if (syncing || clearingReminderAccount || target.uid == account) return
        clearingReminderAccount = true
        cancelNoticeSync()
        lifecycleScope.launch {
            try {
                val previous = snapshotCookies()
                val owner = account
                if (!restoreCookies(target.cookies) || currentAccount() != target.uid) {
                    val restored = restoreCookies(previous) && currentAccount() == owner
                    toast("切换失败，该账号可能需要重新登录")
                    if (!restored) {
                        clearSessionCookies()
                        resetNoticeAccount()
                        signedIn = false
                        loginExpired = owner != null
                        refreshAccountWidgets()
                    }
                    return@launch
                }
                adoptAccount(target.uid)
                error = null
                syncDiagnostic = null
                toast("已切换到『${accountLabel(target.phone, target.name, target.uid)}』")
                done()
            } catch (_: RuntimeException) {
                toast("切换失败，该账号可能需要重新登录")
            } finally {
                clearingReminderAccount = false
                refreshReminders()
            }
        }
    }

    private fun logout() {
        if (syncing || clearingReminderAccount) return
        val uid = account
        clearingReminderAccount = true
        cancelNoticeSync()
        lifecycleScope.launch {
            try {
                clearSessionCookies()
                reminderRefresh?.cancelAndJoin()
                val cleaned = withContext(Dispatchers.IO) {
                    val prefs = Prefs.get(this@MainActivity)
                    val slot = uid == null || prefs.removeAccountSlot(uid)
                    val cache = prefs.clearHomeworkCache()
                    val dots = uid == null || prefs.clearClickedHomeworkDots(uid)
                    val profile = uid == null || prefs.clearAccountProfile(uid)
                    val notices = uid == null || prefs.clearNoticeSnapshots(HomeworkCache.ownerKey(uid))
                    slot && cache && dots && profile && notices
                }
                try {
                    withContext(Dispatchers.IO) { reminders.clearAccount() }
                    reminderError = null
                } catch (_: IOException) {
                    reminderError = "未能清理旧账号的提醒设置。"
                }
                account = null
                resetNoticeAccount()
                signedIn = false
                loginExpired = false
                snapshot = null
                showingCache = false
                details = null
                detailRequest = null
                detailRequestAccount = null
                cacheAccountUnconfirmed = false
                syncDiagnostic = null
                error = null
                inAppBatch = emptyList()
                refreshAccountWidgets()
                if (!cleaned || reminderError != null) toast("已退出登录，但部分本机记录未能清除。")
            } catch (_: RuntimeException) {
                toast("未能完成退出登录，请重试。")
            } finally {
                clearingReminderAccount = false
            }
        }
    }

    private fun login() {
        if (syncing || clearingReminderAccount) return
        inAppBatch = emptyList()
        clearingReminderAccount = true
        cancelNoticeSync()
        lifecycleScope.launch {
            try {
                reminderRefresh?.cancelAndJoin()
                withContext(Dispatchers.IO) { reminders.clearAccount() }
            } catch (_: IOException) {
                reminderError = "未能清理旧账号的提醒设置。"
                error = "未能停止旧账号的提醒，请重试登录。"
                return@launch
            } finally { clearingReminderAccount = false }
            details = null
            detailRequest = null
            detailRequestAccount = null
            snapshot = null
            showingCache = false
            cacheAccountUnconfirmed = false
            syncDiagnostic = null
            error = null
            account = null
            resetNoticeAccount()
            signedIn = false
            openLogin.launch(Intent(this@MainActivity, LoginActivity::class.java))
        }
    }

    private fun autoSyncHomeworkOnLaunch() {
        if (shouldAutoSyncOnLaunch(
                enabled = autoSyncOnLaunch,
                signedIn = signedIn,
                loginExpired = loginExpired || (account != null && account == expiredLaunchAccount),
                syncing = syncing,
                accountBusy = clearingReminderAccount,
                scheduleEditing = scheduleEditing,
                alreadySynced = autoSyncedOnLaunch,
            )) {
            syncHomework()
        }
    }

    private fun syncHomework() {
        if (!signedIn || syncing || clearingReminderAccount) return
        val activeAccount = account ?: return
        autoSyncedOnLaunch = true
        syncing = true
        syncProgress = "正在读取课程列表"
        syncDiagnostic = null
        error = null
        syncJob = lifecycleScope.launch {
            try {
                var redirected = false
                var response: WorkListResponse? = null
                val stillCurrent = {
                    account == activeAccount && currentAccount() == activeAccount
                }
                val api = ChaoxingApi.forAndroid(WebSettings.getDefaultUserAgent(this@MainActivity),
                    { redirected = true }, { response = it }, onAnswerLink = NavDiag::event, stillCurrent = stillCurrent)
                val result = homeworkSync.refresh(activeAccount, stillCurrent) { api.fetch { progress ->
                    response = null
                    redirected = false
                    syncProgress = progress.displayText()
                } }
                if (result !is HomeworkSync.Result.Success) {
                    showingCache = snapshot != null
                    syncDiagnostic = buildString {
                        if (result is HomeworkSync.Result.Partial) appendLine(result.diagnostic.displayText())
                        response?.let { appendLine("HTTP ${it.status} · 媒体类型：${it.media.label}") }
                        if (response != null || redirected) appendLine("HTTP 跳转：${if (redirected) "有" else "未观察到"}")
                        api.listStructure?.let { append("goTask：${it.goTask} · 结构行：${it.rows} · 续页标志：${it.continuation}") }
                    }.trimEnd().ifEmpty { null }
                }
                when (result) {
                    is HomeworkSync.Result.Success -> {
                        snapshot = result.cache
                        details = result.details
                        showingCache = false
                        cacheAccountUnconfirmed = false
                        WidgetRefresh.homework(this@MainActivity)
                        refreshReminders()
                        // 作业一布置就提醒：新出现的未交作业直接上通知栏，不等截止前。
                        if (result.newTasks.isNotEmpty()) {
                            reminders.postNewHomework(activeAccount, result.newTasks, stillCurrent)
                        }
                        syncNoticeInbox()
                        val request = detailRequest
                        val requestAccount = detailRequestAccount
                        if (request != null) {
                            detailRequest = null
                            detailRequestAccount = null
                            val target = DetailRecovery.resolve(request, requestAccount, account, result.details.targetsFor(result.cache))
                            if (target != null) {
                                if (DetailWait.isWaiting(request)) {
                                    DetailWait.deliver(request, target, result.details.answerFor(result.cache, request),
                                        detailGuard(request, target, activeAccount))
                                } else launchDetail(request, target, activeAccount)
                            } else if (DetailWait.isWaiting(request)) {
                                DetailWait.fail(request, "同步完成，但没有找到这份作业的详情入口；它可能已提交或已移除。")
                            } else toast("同步完成，但没有找到这份作业的详情入口；它可能已提交或已移除，可在学习通网页中查看。")
                        }
                    }
                    is HomeworkSync.Result.Partial -> error = result.diagnostic.userMessage()
                    is HomeworkSync.Result.Failure -> error = when (result) {
                        HomeworkSync.Result.Failure.ALREADY_RUNNING -> "正在同步作业，请稍后再试。"
                        HomeworkSync.Result.Failure.LOGIN_EXPIRED -> {
                            cancelNoticeSync()
                            details = null
                            signedIn = false
                            loginExpired = true
                            expiredLaunchAccount = activeAccount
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
                if (result !is HomeworkSync.Result.Success && detailRequest != null && detailRequestAccount == activeAccount) {
                    val message = if (result == HomeworkSync.Result.Failure.LOGIN_EXPIRED)
                        "登录已失效，请重新登录后再打开详情。"
                    else "未能获取详情，请重试或在学习通网页中查看。"
                    failPendingDetail(message)
                    detailRequest = null
                    detailRequestAccount = null
                    toast(message)
                }
            } catch (cancelled: CancellationException) {
                if (account == activeAccount) {
                    val live = currentAccount()
                    if (live != activeAccount) adoptAccount(live)
                    else {
                        showingCache = snapshot != null
                        error = "已取消同步。"
                        if (detailRequestAccount == activeAccount) {
                            failPendingDetail("已取消同步，未打开详情。")
                            detailRequest = null
                            detailRequestAccount = null
                            toast("已取消同步，未打开详情。")
                        }
                    }
                }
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
    tabRequest: TabRequest?,
    immersive: Boolean,
    onImmersiveChange: (Boolean) -> Unit,
    /** 离开作业页时清掉通知详情，免得下次回来还指着上次那条。 */
    onLeaveHomework: () -> Unit,
    dot: @Composable (() -> Unit) -> Unit,
    overlay: @Composable () -> Unit,
    mine: @Composable (Modifier) -> Unit,
    schedule: @Composable (Modifier, (Boolean) -> Unit) -> Unit,
    homework: @Composable (Modifier) -> Unit,
) {
    // 默认落在课表：课表是每天看得最多的页，作业靠小浮点和通知提醒
    var tab by rememberSaveable { mutableStateOf(1) }
    // 外部提醒只回作业页：先退出课表编辑态，避免留下被隐藏的 tab
    LaunchedEffect(reminderTarget) {
        if (reminderTarget != null) {
            onImmersiveChange(false)
            tab = 0
        }
    }
    LaunchedEffect(tabRequest) {
        if (tabRequest != null) {
            onImmersiveChange(false)
            tab = tabRequest.tab
        }
    }
    LaunchedEffect(tab) { if (tab != 1) onImmersiveChange(false) }
    Scaffold(
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        bottomBar = {
            if (!immersive) Column {
                val colors = MaterialTheme.colorScheme
                val accent = selectionAccent()
                HorizontalDivider(color = colors.outlineVariant)
                NavigationBar(containerColor = colors.surface) {
                    listOf("作业" to Icons.AutoMirrored.Outlined.List, "课表" to Icons.Outlined.DateRange,
                        "我的" to Icons.Outlined.Person).forEachIndexed { index, (label, icon) ->
                        NavigationBarItem(
                            selected = tab == index,
                            onClick = {
                                // 离开作业页就把详情收掉，下次回来应该看到列表而不是上次那条。
                                if (tab != index) onLeaveHomework()
                                tab = index
                            },
                            icon = { Icon(icon, contentDescription = null) },
                            label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(
                                // 不要胶囊底：图标看起来该是一个入口，而不是一个开关
                                indicatorColor = Color.Transparent,
                                selectedIconColor = accent,
                                selectedTextColor = accent,
                                unselectedIconColor = colors.onSurfaceVariant,
                                unselectedTextColor = colors.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        },
    ) { insets ->
        val savedTabs = rememberSaveableStateHolder()
        Box(Modifier.fillMaxSize().padding(insets)) {
            when (tab) {
                1 -> savedTabs.SaveableStateProvider("schedule") { schedule(Modifier.fillMaxSize(), onImmersiveChange) }
                2 -> mine(Modifier.fillMaxSize())
                else -> savedTabs.SaveableStateProvider("homework") { homework(Modifier.fillMaxSize()) }
            }
            dot {
                onImmersiveChange(false)
                tab = 0
            }
            overlay()
        }
    }
}
