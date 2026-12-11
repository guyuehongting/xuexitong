package com.example.homeworkreminder.reminder

internal interface BackgroundStatusProvider {
    fun notificationsAllowed(): Boolean
    fun batteryOptimizationIgnored(): Boolean
    fun exactAlarmsAllowed(): Boolean
    fun supportsLiveUpdates(): Boolean
    fun canPostPromotedNotifications(): Boolean
    fun backgroundRestricted(): Boolean
}

internal enum class LiveUpdateStatus { UNSUPPORTED, BLOCKED, READY }

internal data class BackgroundReadiness(
    val notificationsAllowed: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val exactAlarmsAllowed: Boolean,
    val liveUpdates: LiveUpdateStatus,
    // 和「忽略电池优化」是两套机制：这里对应 App Standby 的后台限制（appops RUN_ANY_IN_BACKGROUND），
    // 真机实测它会让 WorkManager 的周期任务彻底不跑，所以必须单独报出来。
    val backgroundRestricted: Boolean = false,
)

internal fun checkBackgroundReadiness(provider: BackgroundStatusProvider): BackgroundReadiness = BackgroundReadiness(
    notificationsAllowed = provider.notificationsAllowed(),
    batteryOptimizationIgnored = provider.batteryOptimizationIgnored(),
    exactAlarmsAllowed = provider.exactAlarmsAllowed(),
    liveUpdates = when {
        !provider.supportsLiveUpdates() -> LiveUpdateStatus.UNSUPPORTED
        provider.canPostPromotedNotifications() -> LiveUpdateStatus.READY
        else -> LiveUpdateStatus.BLOCKED
    },
    backgroundRestricted = provider.backgroundRestricted(),
)
