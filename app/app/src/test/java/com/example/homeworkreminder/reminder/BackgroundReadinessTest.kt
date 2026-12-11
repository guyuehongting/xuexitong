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

    private class FakeProvider(
        private val notifications: Boolean = true,
        private val battery: Boolean = false,
        private val alarms: Boolean = true,
        private val supported: Boolean = true,
        private val promotionAllowed: Boolean? = true,
    ) : BackgroundStatusProvider {
        override fun notificationsAllowed() = notifications
        override fun batteryOptimizationIgnored() = battery
        override fun exactAlarmsAllowed() = alarms
        override fun supportsLiveUpdates() = supported
        override fun canPostPromotedNotifications() = requireNotNull(promotionAllowed)
    }
}
