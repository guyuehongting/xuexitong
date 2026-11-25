package com.example.homeworkreminder.reminder

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.homeworkreminder.BuildConfig
import java.io.IOException

class ReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(EXTRA_REMINDER_JOB) ?: return Result.failure()
        val offset = inputData.getInt(EXTRA_OFFSET, 0)
        val deadline = inputData.getLong(EXTRA_DEADLINE, 0)
        if (offset !in 1..MAX_OFFSET_MINUTES || deadline <= 0) return Result.failure()
        if (!(BuildConfig.DEBUG && id == DEBUG_JOB_ID) &&
            (id.length != 64 || id.any { it !in "0123456789abcdef" })
        ) return Result.failure()
        return try {
            if (ReminderRuntime.get(applicationContext).deliver(ReminderKey(id, offset), deadline)) Result.success()
            else Result.retry()
        } catch (_: IOException) {
            if (System.currentTimeMillis() < deadline) Result.retry() else Result.success()
        }
    }
}
