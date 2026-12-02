package com.example.homeworkreminder.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSyncOnLaunchTest {
    private fun eligible(
        enabled: Boolean = true,
        signedIn: Boolean = true,
        loginExpired: Boolean = false,
        syncing: Boolean = false,
        accountBusy: Boolean = false,
        scheduleEditing: Boolean = false,
        alreadySynced: Boolean = false,
    ) = shouldAutoSyncOnLaunch(enabled, signedIn, loginExpired, syncing, accountBusy, scheduleEditing, alreadySynced)

    @Test fun skipsSignedOut() = assertFalse(eligible(signedIn = false))
    @Test fun skipsExpiredLogin() = assertFalse(eligible(loginExpired = true))
    @Test fun skipsDisabledSetting() = assertFalse(eligible(enabled = false))
    @Test fun skipsActiveSync() = assertFalse(eligible(syncing = true))
    @Test fun skipsAccountChanges() = assertFalse(eligible(accountBusy = true))
    @Test fun skipsScheduleEditing() = assertFalse(eligible(scheduleEditing = true))
    @Test fun skipsRepeatAttempt() = assertFalse(eligible(alreadySynced = true))
    @Test fun allowsEligibleLaunch() = assertTrue(eligible())
}
