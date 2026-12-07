package com.example.homeworkreminder.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.WorkManager
import androidx.work.await
import com.example.homeworkreminder.MainActivity
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.data.TestMode
import com.example.homeworkreminder.net.currentAccount
import com.example.homeworkreminder.net.NoticeSync
import com.example.homeworkreminder.net.noticeSources
import kotlinx.coroutines.CancellationException
import java.io.IOException

internal const val EXTRA_REMINDER_JOB = "reminder.job"
internal const val EXTRA_NOTICE_OWNER = "notice.owner"
internal const val EXTRA_OFFSET = "reminder.offset"
internal const val EXTRA_DEADLINE = "reminder.deadline"
internal const val REMINDER_WORK_TAG = "deadline-reminders"
private const val EARLY_CHANNEL = "deadline_early"
private const val URGENT_CHANNEL = "deadline_urgent"
private const val DISCOVERED_CHANNEL = "sync_discovered"
private const val DISCOVERED_TAG_PREFIX = "notice:"

internal class ReminderRuntime private constructor(private val context: Application) {
    private val clock = Clock(System::currentTimeMillis)
    private val store = ReminderStore(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val work by lazy { WorkManager.getInstance(context) }
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val prefs = Prefs.get(context)
    val states get() = store.states
    val inAppSettings get() = store.inAppSettings

    suspend fun setInAppSettings(update: (InAppReminderSettings, ReminderSettings) -> InAppReminderSettings) =
        reminderOperation { store.updateInApp(update) }

    suspend fun claimInApp(cache: HomeworkCache, owner: String, eligible: () -> Boolean) =
        reminderOperation { store.claimInApp(cache, owner, clock, eligible) }

    fun notificationsAllowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /**
     * Android 12 起精确闹钟属于需要用户授权的特殊权限，被关掉时只能退到不精确的闹钟（可能晚几分钟）。
     * 界面用它来决定要不要提示用户去开。
     */
    fun canScheduleExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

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
        cancelNotification = { notifications.cancel(reminderNotificationId(it), 0) },
        enqueue = ::schedule,
        notificationsAllowed = ::canPostNotifications,
        notify = ::postNotification,
        notifyDiscovered = ::postDiscovered,
        clearDiscoveredExcept = ::clearDiscoveredExcept,
    )

    val noticeInbox = NoticeSync(
        noticeSources, prefs::noticeSnapshot, prefs::saveNoticeSnapshot,
        deliver = { owner, notices, current ->
            reminderOperation { coordinator.deliverDiscovered(owner, notices, current) }
        },
    )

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

    private fun postNotification(slot: ReminderSlot, job: ReminderJob): Boolean {
        val key = slot.key
        createChannels()
        val urgent = if (job.id == DEBUG_JOB_ID) key.offsetMinutes == DEBUG_OFFSETS.min() else key.offsetMinutes <= 60
        val open = Intent(context, MainActivity::class.java)
            .setData(identity(key, "open"))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_REMINDER_JOB, job.id)
        val remainingMillis = slot.deadline - clock.nowMillis()
        if (remainingMillis <= 0) return false
        val remaining = if (remainingMillis < MINUTE_MS) "不到 1 分钟"
            else formatOffset(((remainingMillis + MINUTE_MS - 1) / MINUTE_MS).toInt())
        val body = "${job.title} 还剩 $remaining"
        val notification = notificationBuilder(if (urgent) URGENT_CHANNEL else EARLY_CHANNEL, open,
            "【${job.course}】作业即将截止", body).build()
        notifications.notify(reminderNotificationId(key), 0, notification)
        return true
    }

    private fun postDiscovered(owner: String, entry: InboxNotice, stillCurrent: () -> Boolean) {
        notifications.createNotificationChannel(
            NotificationChannel(DISCOVERED_CHANNEL, "同步发现", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "同步收件箱时发现的考试和其他通知"
            },
        )
        val tag = "$DISCOVERED_TAG_PREFIX$owner:${entry.sourceId}:${entry.notice.key}"
        val open = Intent(context, MainActivity::class.java)
            .setData(Uri.Builder().scheme("homeworkreminder").authority("notice")
                .appendPath(owner).appendPath(entry.sourceId).appendPath(entry.notice.key).build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_NOTICE_OWNER, owner)
        val body = "${entry.notice.course} · ${entry.notice.title}"
        val notification = notificationBuilder(DISCOVERED_CHANNEL, open, "同步发现 · ${entry.sourceName}", body).build()
        if (!stillCurrent()) return
        notifications.notify(tag, 0, notification)
        if (!stillCurrent()) notifications.cancel(tag, 0)
    }

    private fun clearDiscoveredExcept(owner: String?) {
        val keepPrefix = owner?.let { "$DISCOVERED_TAG_PREFIX$it:" }
        for (notification in notifications.activeNotifications) {
            val tag = notification.tag ?: continue
            if (tag.startsWith(DISCOVERED_TAG_PREFIX) && (keepPrefix == null || !tag.startsWith(keepPrefix))) {
                notifications.cancel(tag, notification.id)
            }
        }
    }

    private fun notificationBuilder(channel: String, open: Intent, title: String, body: String): NotificationCompat.Builder {
        val tap = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(tap)
    }

    private fun createChannels() {
        notifications.createNotificationChannels(listOf(
            NotificationChannel(EARLY_CHANNEL, "提前提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "距截止还有 1 小时以上时发出的提醒，档位由你在应用里设置"
            },
            NotificationChannel(URGENT_CHANNEL, "临近提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "距截止不到 1 小时时发出的提醒"
            },
        ))
    }

    private fun identity(key: ReminderKey, kind: String) = Uri.Builder().scheme("homeworkreminder").authority(kind)
        .appendPath(key.jobId).appendPath(key.offsetMinutes.toString()).build()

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
            instance ?: ReminderRuntime(context.applicationContext as Application).also { instance = it }
        }
    }
}
