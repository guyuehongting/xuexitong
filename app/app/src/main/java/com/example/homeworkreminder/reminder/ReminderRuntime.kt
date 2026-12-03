package com.example.homeworkreminder.reminder

import android.Manifest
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
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.example.homeworkreminder.BuildConfig
import com.example.homeworkreminder.MainActivity
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.data.TestMode
import com.example.homeworkreminder.net.currentAccount
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val EXTRA_REMINDER_JOB = "reminder.job"
internal const val EXTRA_OFFSET = "reminder.offset"
internal const val EXTRA_DEADLINE = "reminder.deadline"
internal const val REMINDER_WORK_TAG = "deadline-reminders"
private const val EARLY_CHANNEL = "deadline_early"
private const val URGENT_CHANNEL = "deadline_urgent"

internal class ReminderRuntime private constructor(private val context: Application) {
    private val clock = Clock(System::currentTimeMillis)
    private val store = ReminderStore(context)
    private val work by lazy { WorkManager.getInstance(context) }
    private val notifications = context.getSystemService(NotificationManager::class.java)
    val states get() = store.states
    val inAppSettings get() = store.inAppSettings

    suspend fun setInAppSettings(update: (InAppReminderSettings, ReminderSettings) -> InAppReminderSettings) =
        reminderOperation { store.updateInApp(update) }

    suspend fun claimInApp(cache: HomeworkCache, owner: String, eligible: () -> Boolean) =
        reminderOperation { store.claimInApp(cache, owner, clock, eligible) }

    fun notificationsAllowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun localOwner() = currentAccount()?.let(HomeworkCache::ownerKey)

    private val coordinator = ReminderCoordinator(
        clock = clock,
        readState = store::read,
        saveState = store::save,
        localOwner = ::localOwner,
        cachedHomework = { Prefs.get(context).homeworkCache() },
        debug = BuildConfig.DEBUG,
        clearLegacy = { clearLegacyAlarms(context, it) },
        cancelWork = { work.cancelUniqueWork(it).await() },
        cancelNotification = { notifications.cancel(identity(it, "alarm").toString(), 0) },
        enqueue = ::schedule,
        notificationsAllowed = ::canPostNotifications,
        notify = ::postNotification,
    )

    suspend fun refresh() = reminderOperation {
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
        coordinator.update { it.copy(accountMarker = null) }
    }

    suspend fun setSettings(update: (ReminderSettings) -> ReminderSettings) = reminderOperation {
        coordinator.update { it.copy(settings = update(it.settings)) }
    }

    suspend fun debugTest(): Boolean = reminderOperation {
        if (!BuildConfig.DEBUG || !canPostNotifications()) return@reminderOperation false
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
        val tap = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val remainingMillis = slot.deadline - clock.nowMillis()
        if (remainingMillis <= 0) return false
        val remaining = if (remainingMillis < MINUTE_MS) "不到 1 分钟"
            else formatOffset(((remainingMillis + MINUTE_MS - 1) / MINUTE_MS).toInt())
        val body = "${job.title} 还剩 $remaining"
        val notification = NotificationCompat.Builder(context, if (urgent) URGENT_CHANNEL else EARLY_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("【${job.course}】作业即将截止")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(tap).build()
        notifications.notify(identity(key, "alarm").toString(), 0, notification)
        return true
    }

    private fun createChannels() {
        notifications.createNotificationChannels(listOf(
            NotificationChannel(EARLY_CHANNEL, "12 小时提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "12 小时及其他超过 1 小时的提前提醒"
            },
            NotificationChannel(URGENT_CHANNEL, "1 小时提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "截止前 1 小时以内的提醒"
            },
        ))
    }

    private fun identity(key: ReminderKey, kind: String) = Uri.Builder().scheme("homeworkreminder").authority(kind)
        .appendPath(key.jobId).appendPath(key.offsetMinutes.toString()).build()

    private suspend fun schedule(slot: ReminderSlot) {
        val now = clock.nowMillis()
        if (slot.deadline <= now) return
        val delay = (slot.triggerAt - now).coerceAtLeast(0)
        createChannels()
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(EXTRA_REMINDER_JOB to slot.key.jobId, EXTRA_OFFSET to slot.key.offsetMinutes, EXTRA_DEADLINE to slot.deadline))
            .addTag(REMINDER_WORK_TAG)
            .build()
        work.enqueueUniqueWork(slot.workName, ExistingWorkPolicy.KEEP, request).await()
    }

    companion object {
        @Volatile private var instance: ReminderRuntime? = null
        fun get(context: Context): ReminderRuntime = instance ?: synchronized(this) {
            instance ?: ReminderRuntime(context.applicationContext as Application).also { instance = it }
        }
    }
}
