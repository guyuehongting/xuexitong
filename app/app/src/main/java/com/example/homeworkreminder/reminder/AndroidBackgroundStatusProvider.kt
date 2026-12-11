package com.example.homeworkreminder.reminder

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

internal class AndroidBackgroundStatusProvider(private val context: Context) : BackgroundStatusProvider {
    override fun notificationsAllowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    override fun batteryOptimizationIgnored(): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    override fun exactAlarmsAllowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    // isBackgroundRestricted 是 API 28 才有的；低版本没有这个限制，直接当未受限。
    override fun backgroundRestricted(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        context.getSystemService(ActivityManager::class.java).isBackgroundRestricted()

    // Base Android 16 and QPR1 share an SDK level. Probe the opt-in style without posting it.
    override fun supportsLiveUpdates(): Boolean = Build.VERSION.SDK_INT >= 36 && supportsPromotionStyle(context)

    override fun canPostPromotedNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return try {
            context.getSystemService(NotificationManager::class.java).canPostPromotedNotifications()
        } catch (_: NoSuchMethodError) {
            false
        }
    }
}

internal fun promotionSettingsIntent(context: Context): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
