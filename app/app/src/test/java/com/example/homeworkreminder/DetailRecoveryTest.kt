package com.example.homeworkreminder

import com.example.homeworkreminder.DetailRecovery.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetailRecoveryTest {
    @Test fun openSessionSurvivesRemovalFromPendingList() {
        org.junit.Assert.assertTrue(DetailRecovery.stillCurrent(true, "a", "a", "a", "detail", null))
        org.junit.Assert.assertTrue(DetailRecovery.stillCurrent(true, "a", "a", "a", "detail", "detail"))
    }

    @Test fun openSessionRejectsAccountOrTargetChange() {
        org.junit.Assert.assertFalse(DetailRecovery.stillCurrent(false, "a", "a", "a", "detail", null))
        org.junit.Assert.assertFalse(DetailRecovery.stillCurrent(true, "a", "b", "a", "detail", null))
        org.junit.Assert.assertFalse(DetailRecovery.stillCurrent(true, "a", "a", "b", "detail", null))
        org.junit.Assert.assertFalse(DetailRecovery.stillCurrent(true, "a", "a", "a", "detail", "other"))
    }

    @Test fun unauthenticatedTapAsksForLoginEvenWithStaleTarget() {
        assertEquals(Action.LOGIN, DetailRecovery.action(signedIn = false, hasTarget = true, switchingAccount = false))
        assertEquals(Action.LOGIN, DetailRecovery.action(signedIn = false, hasTarget = false, switchingAccount = false))
    }

    @Test fun accountSwitchBlocksOpening() {
        assertEquals(Action.BUSY, DetailRecovery.action(signedIn = true, hasTarget = true, switchingAccount = true))
        assertEquals(Action.BUSY, DetailRecovery.action(signedIn = true, hasTarget = false, switchingAccount = true))
    }

    @Test fun knownTargetOpensDirectly() {
        assertEquals(Action.OPEN, DetailRecovery.action(signedIn = true, hasTarget = true, switchingAccount = false))
    }

    /** 冷启动只有缓存列表、没有详情映射时，点击必须走同步找回而不是无反应。 */
    @Test fun coldStartWithoutTargetStartsRecoverySync() {
        assertEquals(Action.SYNC, DetailRecovery.action(signedIn = true, hasTarget = false, switchingAccount = false))
    }

    @Test fun recoveryResolvesByStableIdAfterSync() {
        val targets = mapOf("id-a" to "https://mooc1.chaoxing.com/work/phone/task-work?taskrefId=1", "id-b" to "x")
        assertEquals(targets["id-a"], DetailRecovery.resolve("id-a", "account", "account", targets))
        assertEquals(targets["id-b"], DetailRecovery.resolve("id-b", "account", "account", targets))
    }

    @Test fun recoveryNeverCrossesAccounts() {
        val targets = mapOf("id-a" to "https://mooc1.chaoxing.com/work/phone/task-work?taskrefId=1")
        assertNull(DetailRecovery.resolve("id-a", "old-account", "new-account", targets))
        assertNull(DetailRecovery.resolve("id-a", null, "account", targets))
        assertNull(DetailRecovery.resolve(null, "account", "account", targets))
    }

    @Test fun missingAfterSyncIsExplicitlyUnresolved() {
        val targets = mapOf("id-a" to "https://mooc1.chaoxing.com/work/phone/task-work?taskrefId=1")
        assertNull(DetailRecovery.resolve("id-gone", "account", "account", targets))
    }
}
