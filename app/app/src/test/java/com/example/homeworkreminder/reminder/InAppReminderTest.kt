package com.example.homeworkreminder.reminder

import androidx.compose.ui.Modifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.ui.dismissInAppReminderOnClick
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class InAppReminderTest {
    private val now = 200_000_000L
    private val owner = HomeworkCache.ownerKey("fake-a")
    private val other = HomeworkCache.ownerKey("fake-b")
    private val notification = ReminderSettings()

    private fun task(id: String?, remaining: Long) = HomeworkCache.Entry("Task", "Course", now + remaining, "", id)
    private fun cache(vararg tasks: HomeworkCache.Entry, marker: String = owner, synced: Long? = now) =
        HomeworkCache(marker, 1, tasks.toList(), synced)

    @Test fun legacyOffsetsAreFollowedWithoutEnablingNotification() {
        val old = Json.decodeFromString<ReminderState>("""{"settings":{"enabled":false,"offsets":[90,15]}}""")
        val app = Json.decodeFromString<InAppReminderState>("{}").settings
        assertTrue(app.enabled)
        assertFalse(old.settings.enabled)
        assertEquals(listOf(90, 15), app.offsets(old.settings))
        assertEquals(listOf(720, 60), app.offsets(notification))
    }

    @Test fun separateOffsetsSurviveFollowingAgain() {
        val local = InAppReminderSettings().follow(false, notification)
        assertEquals(notification.offsets, local.separateOffsets)
        val custom = local.copy(separateOffsets = listOf(20))
        val changedNotification = notification.copy(offsets = listOf(240))
        val following = custom.follow(true, changedNotification)
        assertEquals(listOf(240), following.offsets(changedNotification))
        assertEquals(listOf(20), following.follow(false, changedNotification).offsets(changedNotification))
        val empty = custom.copy(separateOffsets = emptyList()).follow(true, notification).follow(false, notification)
        assertTrue(empty.offsets(notification).isEmpty())
    }

    @Test fun onlyFreshOwnedCacheWithValidDeadlinesQualifiesAtLargestLead() {
        val state = InAppReminderState()
        val valid = cache(task("edge", 720 * MINUTE_MS), task("soon", 1), task("over", 720 * MINUTE_MS + 1),
            task("expired", 0), task("unknown", -now), task(null, 1))
        assertEquals(listOf("soon", "edge"), state.candidates(valid, owner, notification, now).map { it.reminderId })
        assertTrue(state.candidates(valid, other, notification, now).isEmpty())
        for (invalid in listOf(null, now + 1, now - 1440 * MINUTE_MS - 1)) {
            assertTrue(state.candidates(cache(task("soon", 1), synced = invalid), owner, notification, now).isEmpty())
        }
        assertTrue(state.copy(settings = InAppReminderSettings(enabled = false)).candidates(valid, owner, notification, now).isEmpty())
    }

    @Test fun entireBatchIsDeduplicatedAcrossSerializationAndDeadlineChangesButNotAcrossAccounts() {
        val state = InAppReminderState()
        val initial = cache(task("one", 1), task("two", 2), task("three", 3), task("one", 4))
        val batch = state.candidates(initial, owner, notification, now)
        assertEquals(3, batch.size)
        val restored = Json.decodeFromString<InAppReminderState>(Json.encodeToString(state.mark(owner, batch)))
        val moved = cache(task("one", 123), task("three", 456))
        assertTrue(restored.candidates(moved, owner, notification, now).isEmpty())
        assertEquals(2, restored.candidates(cache(*moved.tasks.toTypedArray(), marker = other), other, notification, now).size)
    }

    @Test fun cardClickExposesALabeledAccessibilityActionThatDismisses() {
        var dismissals = 0
        val modifier = Modifier.dismissInAppReminderOnClick { dismissals++ }
        val semantics = modifier.foldIn(SemanticsConfiguration()) { config, element ->
            val node = (element as? ModifierNodeElement<*>)?.create()
            if (node is SemanticsModifierNode) with(node) { config.applySemantics() }
            config
        }

        val click = semantics[SemanticsActions.OnClick]
        assertEquals("关闭作业临期提醒", click.label)
        assertEquals(0, dismissals)
        assertTrue(requireNotNull(click.action).invoke())
        assertEquals(1, dismissals)
    }
}
