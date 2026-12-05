package com.example.homeworkreminder.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 截止提醒的落点：AlarmManager 到点后广播到这里，由它把通知发出去。
 *
 * 从 WorkManager 的延迟任务换成精确闹钟，是因为延迟任务在国产 ROM（尤其 MIUI）上会被
 * 电池策略整段压住：到点不执行，等下次打开应用才补上，看起来就是「通知从来不来」。
 */
class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REMINDER_ALARM) return
        val jobId = intent.getStringExtra(EXTRA_REMINDER_JOB) ?: return
        val offset = intent.getIntExtra(EXTRA_OFFSET, 0)
        val deadline = intent.getLongExtra(EXTRA_DEADLINE, 0L)
        if (offset !in 1..MAX_OFFSET_MINUTES || deadline <= 0) return
        if (!isReminderJobId(jobId)) return
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch {
            try {
                ReminderRuntime.get(app).deliver(ReminderKey(jobId, offset), deadline)
            } catch (_: Throwable) {
                // 取不到状态或写盘失败时放弃这一档：下一次 refresh 会按缓存重排。
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

internal const val ACTION_REMINDER_ALARM = "com.example.homeworkreminder.REMINDER_ALARM"

/** 真实作业 id 是 64 位小写十六进制；测试档位用 [DEBUG_JOB_ID]，两种情况都放行。 */
internal fun isReminderJobId(id: String): Boolean =
    id == DEBUG_JOB_ID || (id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' })

/**
 * 闹钟的身份：作业 + 档位 + 截止时间三者合一。
 *
 * 截止时间必须进身份里：作业延期后同一个档位会重排，若身份不变，取消旧闹钟时会把新排的
 * 那条一起取消掉。PendingIntent 的相等性只认 action/data/component，所以身份写进 data。
 */
internal fun alarmIdentity(slot: ReminderSlot): String =
    "homeworkreminder://alarm/${slot.key.jobId}/${slot.key.offsetMinutes}/${slot.deadline}"

/** 一条通知对应一个作业，而不是一个档位：12 小时那条和 1 小时那条互相替换，不会并排堆两条。 */
internal fun reminderNotificationId(key: ReminderKey): String = "job:${key.jobId}"
