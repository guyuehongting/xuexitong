package com.example.homeworkreminder.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.work.WorkManager
import androidx.work.await
import com.example.homeworkreminder.MainActivity
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.activityDetailUrl
import com.example.homeworkreminder.data.courseActivitiesUrl
import com.example.homeworkreminder.data.discoveredCourseGroups
import com.example.homeworkreminder.data.discoveredNoticeTag
import com.example.homeworkreminder.data.newHomeworkTag
import com.example.homeworkreminder.data.noticeNotificationLine
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.data.TestMode
import com.example.homeworkreminder.net.currentAccount
import com.example.homeworkreminder.net.ChaoxingApi
import com.example.homeworkreminder.net.CourseActivitySource
import com.example.homeworkreminder.net.HomeworkSync
import com.example.homeworkreminder.net.NoticeSync
import com.example.homeworkreminder.net.noticeSources
import com.example.homeworkreminder.data.SubmittedMarks
import android.webkit.CookieManager
import android.webkit.WebSettings
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import java.util.concurrent.TimeUnit
import com.example.homeworkreminder.widget.WidgetRefresh
import kotlinx.coroutines.CancellationException
import java.io.IOException

internal const val EXTRA_REMINDER_JOB = "reminder.job"
internal const val EXTRA_OPEN_HOMEWORK = "reminder.open_homework"
internal const val EXTRA_NOTICE_OWNER = "notice.owner"
// 已有通知仍使用这个键，值可以是活动详情或课程列表。
internal const val EXTRA_NOTICE_COURSE_URL = "notice.courseUrl"
internal const val EXTRA_OFFSET = "reminder.offset"
internal const val EXTRA_DEADLINE = "reminder.deadline"
internal const val REMINDER_WORK_TAG = "deadline-reminders"
private const val DISCOVERED_TAG_PREFIX = "notice:"
private const val DEADLINE_BATCH_TAG_PREFIX = "deadline-batch:"
private const val EXTRA_BATCH_JOBS = "reminder.batch_jobs"
private const val EXTRA_LIVE_JOB_TITLE = "reminder.live_job_title"

internal class ReminderRuntime private constructor(private val context: Application) {
    private val clock = Clock(System::currentTimeMillis)
    private val store = ReminderStore(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val work by lazy { WorkManager.getInstance(context) }
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val statusProvider = AndroidBackgroundStatusProvider(context)
    private val prefs = Prefs.get(context)
    private val notificationLock = Any()
    val states get() = store.states
    val inAppSettings get() = store.inAppSettings

    suspend fun setInAppSettings(update: (InAppReminderSettings, ReminderSettings) -> InAppReminderSettings) =
        reminderOperation { store.updateInApp(update) }

    suspend fun claimInApp(cache: HomeworkCache, owner: String, eligible: () -> Boolean) =
        reminderOperation { store.claimInApp(cache, owner, clock, eligible) }

    fun notificationsAllowed(): Boolean = statusProvider.notificationsAllowed()

    // 系统授权框对同一个应用只肯弹一次：哪个入口申请过都要记下来，作业页的提示才知道还能不能再弹框。
    fun notificationPromptRequested(): Boolean = prefs.notificationPromptRequested()
    fun markNotificationPromptRequested() { prefs.setNotificationPromptRequested(true) }
    fun canScheduleExactAlarms(): Boolean = statusProvider.exactAlarmsAllowed()
    fun backgroundReadiness() = checkBackgroundReadiness(statusProvider)
    fun liveUpdateEnabled() = prefs.liveUpdateEnabled()

    fun setLiveUpdateEnabled(enabled: Boolean): Boolean = synchronized(notificationLock) {
        if (!prefs.setLiveUpdateEnabled(enabled)) return@synchronized false
        if (!enabled) downgradeLiveNotifications()
        true
    }

    private fun localOwner() = currentAccount()?.let(HomeworkCache::ownerKey)

    private val coordinator = ReminderCoordinator(
        clock = clock,
        readState = store::read,
        saveState = store::save,
        localOwner = ::localOwner,
        cachedHomework = prefs::homeworkCache,
        clearLegacy = { clearLegacyAlarms(context, it) },
        cancelScheduled = { slot ->
            cancelAlarm(slot)
            runCatching { work.cancelUniqueWork(slot.workName).await() }
        },
        cancelNotification = ::cancelDeadlineNotification,
        enqueue = ::schedule,
        notificationsAllowed = ::canPostNotifications,
        notify = ::postNotification,
        notifyDiscovered = ::postDiscovered,
        clearDiscoveredExcept = ::clearDiscoveredExcept,
        noticeAlertsEnabled = prefs::noticeAlertsEnabled,
        clearOrphanedDeadlineBatches = ::clearOrphanedDeadlineBatches,
    )

    val noticeInbox = NoticeSync(
        noticeSources, prefs::noticeSnapshot,
        save = { owner, source, snapshot, current ->
            prefs.saveNoticeSnapshot(owner, source, snapshot, current).also { saved ->
                if (saved) WidgetRefresh.notices(context)
            }
        },
        deliver = { owner, notices, current ->
            reminderOperation { coordinator.deliverDiscovered(owner, notices, current) }
        },
    )

    /**
     * 后台定时同步作业：app 没打开时也能发现新作业并投递通知。
     *
     * 只做这一件事。登录失效、网络失败、结构变化都直接返回 false ——
     * 后台没有界面可以解释错误，也不该因此让 WorkManager 反复重试耗电；
     * 这些情况用户下次打开 app 时会重新同步。
     */
    suspend fun syncHomeworkInBackground(): Boolean = reminderOperation {
        // 后台进程里 WebView 可能还没初始化，而 CookieManager 依赖它。
        // 先显式预热一次：初始化不了就明确退出，不要让它静默变成「读不到 cookie → 没有新作业」。
        val webViewReady = runCatching {
            WebSettings.getDefaultUserAgent(context)
            CookieManager.getInstance()
        }.isSuccess
        if (!webViewReady) return@reminderOperation false
        val owner = localOwner() ?: return@reminderOperation false
        val stillCurrent = { localOwner() == owner }
        val api = ChaoxingApi.forAndroid(backgroundUserAgent(), stillCurrent = stillCurrent)
        val sync = HomeworkSync(
            prefs::homeworkCache,
            { SubmittedMarks(prefs, it).all() },
            { account, ids -> SubmittedMarks(prefs, account).removeAll(ids) },
        ) { cache, current -> prefs.saveHtmlHomeworkCache(cache, current) }
        val result = runCatching { sync.refresh(owner, stillCurrent) { api.fetch { } } }.getOrNull()
        if (result !is HomeworkSync.Result.Success || result.newTasks.isEmpty()) return@reminderOperation false
        postNewHomework(owner, result.newTasks, stillCurrent)
        true
    }

    /**
     * 后台同步靠 WebView 的 UA 才能拿到和前台一样的页面。
     * 后台进程里 WebView 可能初始化失败，降级用系统 UA —— 宁可少报，不要因此抛异常。
     */
    private fun backgroundUserAgent(): String = runCatching { WebSettings.getDefaultUserAgent(context) }
        .getOrElse { System.getProperty("http.agent").orEmpty() }

    /**
     * 15 分钟是 WorkManager 的周期下限；Doze 下系统会推迟，做不到准点。
     * 这里要的是「有新作业时最终能弹出来」，不是准点。
     */
    fun scheduleBackgroundSync() {
        val request = PeriodicWorkRequestBuilder<HomeworkSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        work.enqueueUniquePeriodicWork(BACKGROUND_SYNC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    suspend fun refresh() = reminderOperation {
        coordinator.clearDiscovered(keepCurrent = true)
        coordinator.update { state ->
            // 测试模式：总开关强制打开，否则测试档位排不进去。
            val settings = if (TestMode.alwaysTestReminders && !state.settings.enabled) {
                state.settings.copy(enabled = true)
            } else {
                state.settings
            }
            state.copy(accountMarker = localOwner(), settings = settings)
        }
        if (TestMode.alwaysTestReminders) armTestReminders()
    }

    /** 测试模式：没有待发的测试档位时重排一次，约 30 秒、90 秒后各来一条通知。 */
    private suspend fun armTestReminders() {
        if (!canPostNotifications()) return
        coordinator.update { state ->
            val pending = state.slots.any { it.key.jobId == DEBUG_JOB_ID && !it.delivered }
            if (!state.settings.enabled || pending) state
            else state.copy(testDeadline = clock.nowMillis() + DEBUG_TEST_DURATION_MS)
        }
    }

    suspend fun clearAccount() = reminderOperation {
        coordinator.clearDiscovered(keepCurrent = false)
        coordinator.update { it.copy(accountMarker = null) }
    }

    suspend fun setSettings(update: (ReminderSettings) -> ReminderSettings) = reminderOperation {
        coordinator.update { it.copy(settings = update(it.settings)) }
    }

    suspend fun debugTest(): Boolean = reminderOperation {
        if (!canPostNotifications()) return@reminderOperation false
        var submitted = false
        coordinator.update { state ->
            if (!state.settings.enabled) state else {
                submitted = true
                state.copy(testDeadline = clock.nowMillis() + DEBUG_TEST_DURATION_MS)
            }
        }
        submitted
    }

    suspend fun deliver(key: ReminderKey, deadline: Long): Boolean = reminderOperation {
        coordinator.deliver(key, deadline)
    }

    private suspend fun <T> reminderOperation(run: suspend () -> T): T = try {
        run()
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        throw IOException("Reminder operation failed", e)
    } catch (e: java.util.concurrent.ExecutionException) {
        throw IOException("Reminder scheduler operation failed", e)
    }

    private fun canPostNotifications() = notificationsAllowed() &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun postNotification(batch: List<DueReminder>): Boolean = synchronized(notificationLock) {
        val now = clock.nowMillis()
        val active = batch.filter { it.slot.deadline > now }
        if (active.isEmpty()) return@synchronized false
        createChannels()
        val (first, job) = active.first()
        val remaining = first.deadline - now
        val single = active.size == 1
        val channel = reminderChannel(remaining)
        val tag = if (single) reminderNotificationId(first.key) else "$DEADLINE_BATCH_TAG_PREFIX${first.workName}"
        val open = Intent(context, MainActivity::class.java)
            .setData(Uri.Builder().scheme("homeworkreminder").authority("open").appendPath(tag).build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (single) open.putExtra(EXTRA_REMINDER_JOB, job.id) else open.putExtra(EXTRA_OPEN_HOMEWORK, true)
        val liveEnabled = liveUpdateEnabled()
        val live = liveDeadline(liveEnabled, liveEnabled && channel == ReminderChannel.URGENT &&
            single && statusProvider.supportsLiveUpdates() && statusProvider.canPostPromotedNotifications(),
            now, first.deadline.takeIf { single })
        val title = if (single) "【${job.course}】作业即将截止" else "${active.size} 项作业即将截止"
        val lines = if (single) {
            listOf(if (live != null) job.title else deadlineText(job.title, remaining))
        } else active.map { (slot, item) -> deadlineText("${item.course} · ${item.title}", slot.deadline - now) }
        val extras = Bundle().apply {
            if (!single) putStringArrayList(EXTRA_BATCH_JOBS, ArrayList(active.map { it.job.id }))
            if (live != null) putString(EXTRA_LIVE_JOB_TITLE, job.title)
        }
        notifications.notify(tag, 0, buildReminderNotification(context, channel, tap(open), title,
            notificationStyle(lines), extras, now, live))
        if (!single) active.forEach { notifications.cancel(reminderNotificationId(it.slot.key), 0) }
        true
    }

    private fun postDiscovered(owner: String, entries: List<InboxNotice>, stillCurrent: () -> Boolean) {
        createChannels()
        synchronized(notificationLock) {
            val postedTags = mutableListOf<String>()
            try {
                for ((group, activities) in discoveredCourseGroups(entries)) {
                    if (!stillCurrent()) break
                    val first = activities.first()
                    // 通知归属使用哈希；详情页参数只接受与归属匹配的原始账号。
                    val uid = currentAccount()?.takeIf { HomeworkCache.ownerKey(it) == owner } ?: break
                    val target = first.notice.activityDetailUrl(uid) ?: first.notice.courseActivitiesUrl()
                    val open = Intent(context, MainActivity::class.java)
                        .setData(Uri.Builder().scheme("homeworkreminder").authority("notice")
                            .appendPath(owner).appendPath(group).build())
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(EXTRA_NOTICE_OWNER, owner)
                        .putExtra(EXTRA_NOTICE_COURSE_URL, target)
                    val title = first.notice.course.ifBlank { first.sourceName }
                    val lines = activities.map { entry -> noticeNotificationLine(entry.notice) }
                    val notification = buildReminderNotification(context, ReminderChannel.GENERAL, tap(open), title,
                        notificationStyle(lines), Bundle(), clock.nowMillis())
                    // 固定分组 tag 让同班新通知覆盖旧通知，同时保留其他班级的通知。
                    val tag = discoveredNoticeTag(owner, group)
                    notifications.notify(tag, 0, notification)
                    postedTags += tag
                }
            } finally {
                // 整批发完再核对账号，切换时撤掉本批所有已发通知。
                if (!stillCurrent()) postedTags.forEach { notifications.cancel(it, 0) }
            }
        }
    }

    private fun clearOrphanedDeadlineBatches(activeJobIds: Set<String>) = synchronized(notificationLock) {
        for (active in notifications.activeNotifications) {
            if (active.tag?.startsWith(DEADLINE_BATCH_TAG_PREFIX) != true) continue
            val jobIds = active.notification.extras.getStringArrayList(EXTRA_BATCH_JOBS) ?: continue
            // 没有取消记录的旧批次也要对账，仅在所有作业均脱离当前计划时撤掉。
            if (jobIds.isNotEmpty() && jobIds.none { it in activeJobIds }) {
                notifications.cancel(active.tag, active.id)
            }
        }
    }

    /**
     * 作业一布置就提醒：新出现的未交作业立刻发一条，不等截止前。
     * 固定 tag，同一账号的多次同步只留最新一条，不会把通知栏堆满。
     */
    fun postNewHomework(owner: String, entries: List<HomeworkCache.Entry>, stillCurrent: () -> Boolean) {
        if (entries.isEmpty()) return
        createChannels()
        synchronized(notificationLock) {
            val open = Intent(context, MainActivity::class.java)
                .setData(Uri.Builder().scheme("homeworkreminder").authority("open").appendPath("new-homework").build())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_HOMEWORK, true)
            val title = if (entries.size == 1) "【${entries.first().courseName}】布置了新作业"
            else "${entries.size} 项新作业"
            val lines = entries.map { "${it.courseName} · ${it.title}" }
            val notification = buildReminderNotification(context, ReminderChannel.GENERAL, tap(open), title,
                notificationStyle(lines), Bundle(), clock.nowMillis())
            // 同一批新作业用同一个 tag（重复同步不会重复提醒），不同批次各发一条。
            val batch = entries.mapNotNull { it.reminderId }.sorted().joinToString(",")
                .hashCode().toUInt().toString(16)
            val tag = newHomeworkTag(owner, batch)
            notifications.notify(tag, 0, notification)
            if (!stillCurrent()) notifications.cancel(tag, 0)
        }
    }

    private fun deadlineText(title: String, remaining: Long): String {
        val label = if (remaining < MINUTE_MS) "不到 1 分钟"
            else formatOffset(((remaining + MINUTE_MS - 1) / MINUTE_MS).toInt())
        return "$title 还剩 $label"
    }

    private fun cancelDeadlineNotification(key: ReminderKey) = synchronized(notificationLock) {
        notifications.cancel(reminderNotificationId(key), 0)
        for (active in notifications.activeNotifications) {
            if (active.tag?.startsWith(DEADLINE_BATCH_TAG_PREFIX) != true) continue
            if (key.jobId in active.notification.extras.getStringArrayList(EXTRA_BATCH_JOBS).orEmpty()) {
                notifications.cancel(active.tag, active.id)
            }
        }
    }

    private fun downgradeLiveNotifications() {
        val now = clock.nowMillis()
        for (active in notifications.activeNotifications) {
            val notification = active.notification
            val jobTitle = notification.extras.getString(EXTRA_LIVE_JOB_TITLE) ?: continue
            val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: continue
            val remaining = notification.`when` - now
            val contentIntent = notification.contentIntent
            if (remaining <= 0 || contentIntent == null) {
                notifications.cancel(active.tag, active.id)
            } else {
                notifications.notify(active.tag, active.id, buildReminderNotification(context, reminderChannel(remaining),
                    contentIntent, title, NotificationStyle.BigText(deadlineText(jobTitle, remaining)), Bundle(), now))
            }
        }
    }

    private fun clearDiscoveredExcept(owner: String?) {
        // 只保留当前账号的新分组通知，旧版来源级聚合通知也一并清理。
        val keepPrefix = owner?.let { "$DISCOVERED_TAG_PREFIX$it:" }
        notifications.activeNotifications
            .filter { notification ->
                val tag = notification.tag ?: return@filter false
                tag.startsWith(DISCOVERED_TAG_PREFIX) && (keepPrefix == null || !tag.startsWith(keepPrefix) ||
                    tag.removePrefix(keepPrefix).let { !it.startsWith("course:") && !it.startsWith("source:") })
            }
            .forEach { notifications.cancel(it.tag, it.id) }
    }

    private fun tap(open: Intent): PendingIntent =
        PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun createChannels() {
        notifications.createNotificationChannels(listOf(
            NotificationChannel(ReminderChannel.GENERAL.id, "普通提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "一般截止提醒和同步发现的通知"
            },
            NotificationChannel(ReminderChannel.URGENT.id, "紧急提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "距截止 2 小时以内的作业提醒"
            },
        ))
    }

    /**
     * 每一档提醒排一条精确闹钟。
     *
     * 已经过了触发点但还没截止的档位（比如关机一整夜回来）不再补发：到点那一刻的意义已经没了，
     * 补发只会和后面的档位一起响两条重叠的通知。
     */
    private fun schedule(slot: ReminderSlot) {
        val now = clock.nowMillis()
        if (slot.deadline <= now || slot.triggerAt <= now) return
        createChannels()
        val pending = alarmPendingIntent(slot)
        if (canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, slot.triggerAt, pending)
                return
            } catch (_: SecurityException) {
                // 权限在运行中被收回（设置里关掉精确闹钟）：降级，不要让整次重排失败。
            }
        }
        // 没有精确闹钟权限时降级：系统会自己挑个时间，可能晚几分钟（Doze 下更久）。
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, slot.triggerAt, pending)
    }

    private fun cancelAlarm(slot: ReminderSlot) {
        val pending = alarmPendingIntent(slot)
        alarms.cancel(pending)
        pending.cancel()
    }

    private fun alarmPendingIntent(slot: ReminderSlot): PendingIntent {
        val intent = Intent(context, ReminderAlarmReceiver::class.java)
            .setAction(ACTION_REMINDER_ALARM)
            .setData(Uri.parse(alarmIdentity(slot)))
            .putExtra(EXTRA_REMINDER_JOB, slot.key.jobId)
            .putExtra(EXTRA_OFFSET, slot.key.offsetMinutes)
            .putExtra(EXTRA_DEADLINE, slot.deadline)
        return PendingIntent.getBroadcast(
            context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        @Volatile private var instance: ReminderRuntime? = null
        fun get(context: Context): ReminderRuntime = instance ?: synchronized(this) {
            instance ?: ReminderRuntime(context.applicationContext as Application).also {
                instance = it
                it.scheduleBackgroundSync()
            }
        }
    }
}

/** 后台定时同步的唯一任务名；KEEP 策略保证重复调度不会叠加。 */
private const val BACKGROUND_SYNC_WORK = "homework-background-sync"
