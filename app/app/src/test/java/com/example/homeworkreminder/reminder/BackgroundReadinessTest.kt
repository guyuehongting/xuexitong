package com.example.homeworkreminder.reminder

import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundReadinessTest {
    @Test fun permissionsAreReportedIndependently() {
        assertEquals(BackgroundReadiness(true, false, true, LiveUpdateStatus.READY), checkBackgroundReadiness(FakeProvider()))
        assertEquals(BackgroundReadiness(false, true, false, LiveUpdateStatus.BLOCKED), checkBackgroundReadiness(
            FakeProvider(notifications = false, battery = true, alarms = false, promotionAllowed = false),
        ))
    }

    @Test fun unsupportedDeviceDoesNotCallThePromotionApi() {
        assertEquals(BackgroundReadiness(true, false, true, LiveUpdateStatus.UNSUPPORTED), checkBackgroundReadiness(
            FakeProvider(supported = false, promotionAllowed = null),
        ))
    }

    @Test fun backgroundRestrictionIsReportedSeparatelyFromBatteryOptimization() {
        // 真机实测：忽略电池优化已允许，但 RUN_ANY_IN_BACKGROUND 仍为 ignore，
        // WorkManager 的周期任务完全不会跑。两项必须分别上报。
        val ready = checkBackgroundReadiness(FakeProvider(battery = true, restricted = false))
        val blocked = checkBackgroundReadiness(FakeProvider(battery = true, restricted = true))
        assertEquals(true, ready.batteryOptimizationIgnored)
        assertEquals(false, ready.backgroundRestricted)
        assertEquals(true, blocked.batteryOptimizationIgnored)
        assertEquals(true, blocked.backgroundRestricted)
    }

    private class FakeProvider(
        private val notifications: Boolean = true,
        private val battery: Boolean = false,
        private val alarms: Boolean = true,
        private val supported: Boolean = true,
        private val promotionAllowed: Boolean? = true,
        private val restricted: Boolean = false,
    ) : BackgroundStatusProvider {
        override fun notificationsAllowed() = notifications
        override fun batteryOptimizationIgnored() = battery
        override fun exactAlarmsAllowed() = alarms
        override fun supportsLiveUpdates() = supported
        override fun canPostPromotedNotifications() = requireNotNull(promotionAllowed)
        override fun backgroundRestricted() = restricted
    }
}
