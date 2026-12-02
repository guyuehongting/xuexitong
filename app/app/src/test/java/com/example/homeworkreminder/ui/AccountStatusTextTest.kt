package com.example.homeworkreminder.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountStatusTextTest {
    @Test fun reportsSignedIn() {
        assertEquals("已登录", accountStatusText(signedIn = true, loginExpired = false))
    }

    @Test fun expiryOutranksSignedIn() {
        // 同步判定登录失效后仍可能残留 signedIn，界面必须显示需要重新登录。
        assertEquals("登录已失效，点此重新登录", accountStatusText(signedIn = true, loginExpired = true))
    }

    @Test fun reportsMissingSession() {
        assertEquals("未登录，点此登录", accountStatusText(signedIn = false, loginExpired = false))
    }
}
