package com.example.homeworkreminder.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 重启、更新安装包之后精确闹钟会被系统清空，这里按已保存的作业缓存重排一次。
 *
 * MIUI 上这个广播只有在「自启动」允许时才到，所以界面里仍然保留了后台设置引导。
 */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in RESCHEDULE_ACTIONS) return
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch {
            try {
                ReminderRuntime.get(app).refresh()
            } catch (_: Throwable) {
                // 重排失败就等用户下次打开应用；不要在这里重试。
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val RESCHEDULE_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
        )
    }
}
