package com.example.homeworkreminder.reminder

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 后台定时同步：app 没打开时也能发现新作业。
 *
 * 一律返回 success 而不是 retry —— 后台没有界面可以解释失败，
 * 重试只会在 Doze 里反复唤醒耗电；下次打开 app 会重新同步。
 */
internal class HomeworkSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { ReminderRuntime.get(applicationContext).syncHomeworkInBackground() }
        Result.success()
    }
}
