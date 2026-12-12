package com.example.homeworkreminder.reminder

import android.os.Build

/**
 * 通知被系统挡掉时，界面该把用户往哪一步带。
 *
 * Android 13 起 POST_NOTIFICATIONS 是运行时权限：没授权时 notify() 直接失败，屏幕上没有任何痕迹，
 * 用户只会觉得「这应用从来不提醒」，却不知道差一步授权。系统的授权框对同一个应用只肯弹一次
 * （用户拒绝后不再弹），所以必须把「问过没有」持久化下来：没问过就直接弹框，问过就只剩引导去系统设置。
 */
internal enum class NotificationPrompt {
    /** 通知发得出去，不需要提示。 */
    NONE,

    /** 还没问过：可以直接弹系统授权框。 */
    REQUEST,

    /** 问过了，或系统层面关掉了：只能引导用户去应用通知设置。 */
    SETTINGS,
}

internal fun notificationPrompt(
    notificationsAllowed: Boolean,
    sdkInt: Int,
    alreadyRequested: Boolean,
): NotificationPrompt = when {
    notificationsAllowed -> NotificationPrompt.NONE
    // API 33 以下没有 POST_NOTIFICATIONS 运行时权限，launch 申请也不会有任何弹框，只能去系统设置开。
    sdkInt < Build.VERSION_CODES.TIRAMISU -> NotificationPrompt.SETTINGS
    alreadyRequested -> NotificationPrompt.SETTINGS
    else -> NotificationPrompt.REQUEST
}
