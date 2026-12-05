package com.example.homeworkreminder.reminder

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.IOException

class ReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(EXTRA_REMINDER_JOB) ?: return Result.failure()
        val offset = inputData.getInt(EXTRA_OFFSET, 0)
        val deadline = inputData.getLong(EXTRA_DEADLINE, 0)
        if (offset !in 1..MAX_OFFSET_MINUTES || deadline <= 0) return Result.failure()
        if (!isReminderJobId(id)) return Result.failure()
        return try {
            if (ReminderRuntime.get(applicationContext).deliver(ReminderKey(id, offset), deadline)) Result.success()
            else Result.retry()
        } catch (_: IOException) {
            if (System.currentTimeMillis() < deadline) Result.retry() else Result.success()
        }
    }
}
