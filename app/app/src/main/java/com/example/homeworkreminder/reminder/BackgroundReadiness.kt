package com.example.homeworkreminder.reminder

internal interface BackgroundStatusProvider {
    fun notificationsAllowed(): Boolean
    fun batteryOptimizationIgnored(): Boolean
    fun exactAlarmsAllowed(): Boolean
    fun supportsLiveUpdates(): Boolean
    fun canPostPromotedNotifications(): Boolean
}

internal enum class LiveUpdateStatus { UNSUPPORTED, BLOCKED, READY }

internal data class BackgroundReadiness(
    val notificationsAllowed: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val exactAlarmsAllowed: Boolean,
    val liveUpdates: LiveUpdateStatus,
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
)
