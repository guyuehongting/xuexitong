package com.example.homeworkreminder.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

internal fun clearLegacyAlarms(context: Context, slots: List<ReminderSlot>) {
    val alarms = context.getSystemService(AlarmManager::class.java)
    for (slot in slots) {
        val intent = Intent("com.example.homeworkreminder.REMINDER_ALARM")
            .setClassName(context, "com.example.homeworkreminder.reminder.ReminderReceiver")
            .setData(Uri.Builder().scheme("homeworkreminder").authority("alarm")
                .appendPath(slot.key.jobId).appendPath(slot.key.offsetMinutes.toString()).build())
        val pending = PendingIntent.getBroadcast(context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE) ?: continue
        alarms.cancel(pending)
        pending.cancel()
    }
}
