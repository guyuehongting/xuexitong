package com.example.homeworkreminder.reminder

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi

// The promotion request extra is the equivalent of NotificationCompat.Builder.setRequestPromotedOngoing.
private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

internal fun buildReminderNotification(
    context: Context,
    channel: ReminderChannel,
    tap: PendingIntent,
    title: String,
    style: NotificationStyle,
    extras: Bundle,
    now: Long,
    live: LiveDeadline? = null,
): Notification {
    val builder = Notification.Builder(context, channel.id)
        .setSmallIcon(android.R.drawable.ic_popup_reminder)
        .setContentTitle(title)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setOnlyAlertOnce(true)
        .setAutoCancel(true)
        .setContentIntent(tap)
        .addExtras(extras)
    when (style) {
        is NotificationStyle.BigText -> builder.setContentText(style.text)
            .setStyle(Notification.BigTextStyle().bigText(style.text))
        is NotificationStyle.Inbox -> {
            val inbox = Notification.InboxStyle()
            style.lines.forEach { inbox.addLine(it) }
            style.summary?.let { inbox.setSummaryText(it) }
            builder.setContentText(style.summary ?: style.lines.first()).setStyle(inbox)
        }
    }
    if (Build.VERSION.SDK_INT >= 36 && live != null) builder.promote(live, now)
    return builder.build()
}

@RequiresApi(36)
private fun Notification.Builder.promote(live: LiveDeadline, now: Long) {
    requestPromotion()
    setAutoCancel(false)
    setShortCriticalText(live.shortCriticalText)
    setWhen(live.deadline)
    setShowWhen(true)
    setUsesChronometer(true)
    setChronometerCountDown(true)
    setTimeoutAfter(live.deadline - now)
}

private fun Notification.Builder.requestPromotion(): Notification.Builder = setOngoing(true)
    .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })

@RequiresApi(36)
internal fun supportsPromotionStyle(context: Context): Boolean = try {
    Notification.Builder(context, ReminderChannel.URGENT.id)
        .setSmallIcon(android.R.drawable.ic_popup_reminder)
        .setContentTitle("截止提醒")
        .setContentText("作业即将截止")
        .setStyle(Notification.BigTextStyle().bigText("作业即将截止"))
        .requestPromotion()
        .setShortCriticalText("即将截止")
        .build().hasPromotableCharacteristics()
} catch (_: NoSuchMethodError) {
    false
}
