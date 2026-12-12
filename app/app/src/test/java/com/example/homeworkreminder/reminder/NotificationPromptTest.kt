package com.example.homeworkreminder.reminder

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationPromptTest {
    @Test fun allowedNotificationsNeedNoPrompt() {
        assertEquals(NotificationPrompt.NONE, notificationPrompt(true, 34, alreadyRequested = false))
        assertEquals(NotificationPrompt.NONE, notificationPrompt(true, 26, alreadyRequested = true))
    }

    @Test fun firstTimeOnAndroid13AsksDirectly() {
        // 33 起才有 POST_NOTIFICATIONS 运行时权限，没问过就直接弹系统授权框。
        assertEquals(NotificationPrompt.REQUEST, notificationPrompt(false, 33, alreadyRequested = false))
        assertEquals(NotificationPrompt.REQUEST, notificationPrompt(false, 36, alreadyRequested = false))
    }

    @Test fun belowAndroid13CanOnlyGuideToSettings() {
        // 低版本申请 POST_NOTIFICATIONS 不会有弹框，直接走系统设置，否则用户点了没反应。
        assertEquals(NotificationPrompt.SETTINGS, notificationPrompt(false, 32, alreadyRequested = false))
        assertEquals(NotificationPrompt.SETTINGS, notificationPrompt(false, 26, alreadyRequested = false))
    }

    @Test fun afterAskingOnceOnlySettingsRemains() {
        // 系统授权框只肯弹一次，问过之后再 launch 不会出现任何界面，必须改引导设置。
        assertEquals(NotificationPrompt.SETTINGS, notificationPrompt(false, 33, alreadyRequested = true))
        assertEquals(NotificationPrompt.SETTINGS, notificationPrompt(false, 36, alreadyRequested = true))
    }
}
