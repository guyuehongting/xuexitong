package com.example.homeworkreminder.data

import com.example.homeworkreminder.net.ChaoxingApi
import com.example.homeworkreminder.ui.HomeworkPage
import org.junit.Assert.*
import org.junit.Test

class HomeworkDotTest {
    private val owner = "fixture-owner"
    private val now = 1_000_000L
    private val target = requireNotNull(HomeworkPage.detailUrl("20", "10", "fixture-work"))
    private fun task(key: String, deadline: Long = now + 1, status: TaskStatus = TaskStatus.TODO) =
        HomeworkTask(key, "20", "fixture-course", "fixture-task", status.name, deadline = deadline, mobileDetailUrl = target)

    private fun cache(vararg tasks: HomeworkTask, account: String = owner) =
        HomeworkCache.from(account, ChaoxingApi.Snapshot(1, tasks.toList()))

    /** 生产默认窗口在测试模式下被放开，这里显式钉住 12 小时。 */
    private fun select(cache: HomeworkCache, clicked: Set<String> = emptySet(), account: String = owner) =
        HomeworkDot.select(account, cache, now, clicked, HOMEWORK_DOT_WINDOW_MS)

    @Test fun windowUsesExclusiveNowAndInclusiveTwelveHours() {
        val twelveHours = 43_200_000L
        val result = select(cache(task("boundary", now + twelveHours), task("inside", now + twelveHours - 60_000),
            task("outside", now + twelveHours + 60_000), task("expired", now - 1), task("now", now), task("unknown", 0)))
        assertEquals(listOf("inside" to now + twelveHours - 60_000, "boundary" to now + twelveHours).map { (id, due) ->
            HomeworkDot.clickedKey(owner, HomeworkCache.reminderKey(owner, id), due)
        }, result.hits.map { it.clickedKey })
    }

    @Test fun hitsAreSortedByDeadlineSoEachTapConsumesTheSoonest() {
        val result = select(cache(task("late", now + 5_000), task("soon", now + 1_000), task("middle", now + 3_000)))
        assertEquals(listOf(now + 1_000, now + 3_000, now + 5_000), result.hits.map { it.deadline })
        assertEquals(HomeworkCache.reminderKey(owner, "soon"), result.hits.first().reminderId)
    }

    @Test fun onlyTodoCanAppearWithoutFilteringTheSnapshot() {
        val snapshot = cache(*TaskStatus.entries.map { task(it.name, status = it) }.toTypedArray())
        assertEquals(TaskStatus.entries.map { it.name }, snapshot.tasks.map { it.status })
        val hit = select(snapshot).hits.single()
        assertEquals(HomeworkDot.clickedKey(owner, HomeworkCache.reminderKey(owner, "TODO"), now + 1), hit.clickedKey)
    }

    @Test fun fiveArgumentEntryDefaultsToUnknownAndDoesNotAppear() {
        val entry = HomeworkCache.Entry("fixture-task", "fixture-course", now + 1, "", "fixture-reminder")
        assertEquals("fixture-reminder", entry.reminderId)
        assertEquals("UNKNOWN", entry.status)
        val snapshot = HomeworkCache(HomeworkCache.ownerKey(owner), 1, listOf(entry))
        assertTrue(HomeworkDot.select(owner, snapshot, now, emptySet(), HOMEWORK_DOT_WINDOW_MS).hits.isEmpty())
    }

    @Test fun writePrunesExpiredHashesAndKeepsSeparateOwnerBucket() {
        val other = "fixture-other"
        val expired = HomeworkDot.clickedKey(owner, "expired", now - 1)
        val live = HomeworkDot.clickedKey(owner, "live", now + 1)
        val boundary = HomeworkDot.clickedKey(owner, "boundary", now)
        val legacy = HomeworkDot.clickedKey(owner, "legacy", now + 2)
        val orphan = HomeworkDot.clickedKey(owner, "orphan", now + 2)
        val fresh = HomeworkDot.clickedKey(owner, "fresh", now + 3)
        val otherRecords = setOf("${HomeworkDot.clickedKey(other, "live", now + 1)}:${now + 1}")
        val buckets = mutableMapOf(
            HomeworkDot.storageKey(owner) to setOf("$expired:${now - 1}", "$live:${now + 1}", "$boundary:$now", legacy, orphan),
            HomeworkDot.storageKey(other) to otherRecords,
        )
        assertEquals(2, buckets.size)
        val key = HomeworkDot.storageKey(owner)
        assertTrue(legacy in HomeworkDot.storedKeys(buckets.getValue(key)))
        buckets[key] = HomeworkDot.updateRecords(buckets.getValue(key), mapOf(fresh to now + 3), now, mapOf(legacy to now + 2))
        assertEquals(setOf("$live:${now + 1}", "$boundary:$now", "$legacy:${now + 2}", "$fresh:${now + 3}"), buckets[key])
        assertEquals(otherRecords, buckets[HomeworkDot.storageKey(other)])
    }

    @Test fun cacheWithDetailIdsStillUsesOnlyAllowedFields() {
        val snapshot = cache(task("whitelist").copy(url = target, answerUrl = target, remainingMillis = 300_000L))
        val entry = kotlinx.serialization.json.Json.parseToJsonElement(snapshot.encode())
        val fields = ((entry as kotlinx.serialization.json.JsonObject).getValue("tasks") as kotlinx.serialization.json.JsonArray)
            .single() as kotlinx.serialization.json.JsonObject
        assertEquals(setOf("title", "courseName", "deadline", "deadlineText", "reminderId", "status", "courseId", "classId", "workId", "remainingMillis"), fields.keys)
        assertFalse(snapshot.encode().contains("https://"))
    }

    @Test fun sameDeadlineIsRememberedButRescheduledToAnotherDayReturns() {
        val day = 24 * 60 * 60 * 1000L
        val clicked = select(cache(task("same"))).hits.single().clickedKey
        assertTrue(select(cache(task("same")), setOf(clicked)).hits.isEmpty())
        // 同一天内截止时间小幅漂移（年份未知时靠同步时刻推算）：仍然算已点，不能又冒出来。
        assertTrue(select(cache(task("same", now + 60_000)), setOf(clicked)).hits.isEmpty())
        // 改到另一天算新安排，重新参与浮点（放宽窗口，专门验键的变化）。
        val later = cache(task("same", now + 2 * day))
        assertEquals(1, HomeworkDot.select(owner, later, now, setOf(clicked), Long.MAX_VALUE).hits.size)
    }

    @Test fun ownerIsolatesCacheAndClickedKeys() {
        val other = "fixture-other"
        val clicked = select(cache(task("same"))).hits.single().clickedKey
        assertTrue(select(cache(task("same")), account = other).hits.isEmpty())
        assertEquals(1, select(cache(task("same"), account = other), setOf(clicked), other).hits.size)
    }

    @Test fun constructedUrlIsValidatedPhoneDetailAndRoundTripsIds() {
        assertEquals("PHONE_DETAIL", HomeworkPage.routeLabel(target))
        assertEquals(target, HomeworkPage.mobileDetail(target))
        val restored = HomeworkCache.decode(cache(task("roundtrip")).encode())!!
        assertEquals(HomeworkCache.reminderKey(owner, "roundtrip"), select(restored).hits.single().reminderId)
        assertNull(HomeworkPage.detailUrl("20", null, "fixture-work"))
        assertNull(HomeworkPage.detailUrl("20", "10", "not an id"))
    }

    @Test fun legacyCacheNeedsTodoToAppearAtAll() {
        // 老缓存没有 ID 也没有状态：即便能推导出目标，也不得弹出（无状态一律不当未交）。
        val legacy = HomeworkCache.decode("""{"owner":"${HomeworkCache.ownerKey(owner)}","courses":1,"tasks":[{"title":"fixture-task","courseName":"fixture-course","deadline":${now + 1},"deadlineText":"","reminderId":"fixture-reminder"}]}""")!!
        assertEquals("UNKNOWN", legacy.tasks.single().status)
        assertTrue(select(legacy).hits.isEmpty())
        // 补上未交状态后就能参与浮点，定位只靠 reminderId。
        val legacyTodo = HomeworkCache.decode("""{"owner":"${HomeworkCache.ownerKey(owner)}","courses":1,"tasks":[{"title":"fixture-task","courseName":"fixture-course","deadline":${now + 1},"deadlineText":"","reminderId":"fixture-reminder","status":"TODO"}]}""")!!
        assertEquals("fixture-reminder", select(legacyTodo).hits.single().reminderId)
    }

    @Test fun countsHits() {
        val empty = select(cache())
        val single = select(cache(task("one")))
        val multiple = select(cache(task("one"), task("two")))
        assertEquals(0, empty.count)
        assertTrue(empty.hits.isEmpty())
        assertEquals(1, single.count)
        assertEquals(HomeworkCache.reminderKey(owner, "one"), single.hits.single().reminderId)
        assertEquals(2, multiple.count)
    }

    @Test fun effectiveDeadlinePrefersAbsoluteAndRequiresRemainingAndAnchor() {
        val entry = HomeworkCache.Entry("fixture-task", "fixture-course", 0, "")
        assertEquals(now + 10, HomeworkDot.effectiveDeadline(entry.copy(deadline = now + 10, remainingMillis = 20), now))
        assertEquals(now + 20, HomeworkDot.effectiveDeadline(entry.copy(remainingMillis = 20), now))
        assertEquals(0L, HomeworkDot.effectiveDeadline(entry, now))
        assertEquals(0L, HomeworkDot.effectiveDeadline(entry.copy(remainingMillis = 20), null))
    }

    @Test fun remainingTimeSurvivesCacheAndHitsWithStableKey() {
        val remaining = 5 * 60 * 60 * 1000L
        val snapshot = HomeworkCache.from(owner, ChaoxingApi.Snapshot(1,
            listOf(task("remaining", deadline = 0).copy(remainingMillis = remaining)), now))
        val restored = requireNotNull(HomeworkCache.decode(snapshot.encode()))
        fun evaluate(at: Long) = HomeworkDot.select(owner, restored, at, emptySet(), HOMEWORK_DOT_WINDOW_MS).hits.single()
        val first = evaluate(now + 60_000)
        assertEquals(HomeworkCache.reminderKey(owner, "remaining"), first.reminderId)
        assertEquals(now + remaining, first.deadline)
        assertEquals(first.clickedKey, evaluate(now + 120_000).clickedKey)
    }

    @Test fun missingDetailUrlStillYieldsAHit() {
        // 浮点只依赖 reminderId：没有详情地址也要能定位到列表卡片。
        val batch = select(cache(task("no-target").copy(mobileDetailUrl = null)))
        assertEquals(1, batch.count)
        assertEquals(HomeworkCache.reminderKey(owner, "no-target"), batch.hits.single().reminderId)
    }
}
