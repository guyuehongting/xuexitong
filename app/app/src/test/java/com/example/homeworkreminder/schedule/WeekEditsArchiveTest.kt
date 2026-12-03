package com.example.homeworkreminder.schedule

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 内存版落地：换一个 archive 实例就等于「重开应用」，但读到的是同一份文件。 */
private class MemoryWeekEditsStore(
    val files: MutableMap<String, String> = mutableMapOf(),
) : WeekEditsStore {
    override fun read(name: String): String? = files[name]
    override fun write(name: String, text: String) {
        files[name] = text
    }
}

/**
 * 逐格编辑存档的往返测试：写盘 → 重建实例读取 → 套到课表网格上。
 * 这正是用户遇到的「改完划掉应用再打开」路径，只是没有 UI 参与。
 */
class WeekEditsArchiveTest {
    /** 示例课表 周一 1-2（第 1–8 周，示例楼A-101）；周三 5-6（第 1–8 周）。 */
    private fun source(id: String = "built-in"): ScheduleSource = ScheduleSource(
        label = "示例课表",
        review = ScheduleImport.fromJson(
            """{
                "term":"2030-2031-1","termStart":"2030-09-02","totalWeeks":8,
                "courses":[
                    {"name":"示例课程甲","teacher":"示例老师A","blocks":[{"day":1,"from":1,"to":2,"weeks":[[1,8]],"room":"示例楼A-101"}]},
                    {"name":"示例课程乙","teacher":"示例老师B","blocks":[{"day":3,"from":5,"to":6,"weeks":[[1,8]],"room":"示例楼B-202"}]}
                ]
            }""".trimIndent(),
        ),
        id = id,
    )

    private fun archive(store: WeekEditsStore) = WeekEditsArchive(store) { _, _ -> null }

    private val sample = WeeklyCellEdit(day = 2, period = 3, name = "示例调课", room = "示例楼D-404", teacher = "示例老师D")

    @Test
    fun savedCellComesBackAfterRestartAndLandsOnTheGrid() = runBlocking {
        val store = MemoryWeekEditsStore()
        archive(store).save(source(), 3, listOf(sample))

        // 换实例 = 重开应用后再读同一份存档
        val loaded = archive(store).read(source(), 3)
        assertEquals(listOf(sample), loaded)

        val grid = source().review.withWeekEdits(3, loaded)
        val moved = grid.single { it.name == "示例调课" }
        assertEquals(2, moved.day)
        assertEquals(3 to 3, moved.from to moved.to)
        assertEquals("示例楼D-404", moved.room)
        assertEquals("示例老师D", moved.teacher)
        // 其他周不受影响，原课表两条记录仍在
        assertTrue(source().review.withWeekEdits(4, emptyList()).none { it.name == "示例调课" })
        assertEquals(2, source().review.records.size)
    }

    @Test
    fun clearingACellSurvivesRestart() = runBlocking {
        val store = MemoryWeekEditsStore()
        // 周一第 1 节清空；同一块的第二节仍是示例课程甲
        val cleared = listOf(WeeklyCellEdit(day = 1, period = 1, name = "", room = "", teacher = ""))
        archive(store).save(source(), 2, cleared)
        val loaded = archive(store).read(source(), 2)
        val grid = source().review.withWeekEdits(2, loaded)
        assertEquals(listOf(2 to 2), grid.filter { it.name == "示例课程甲" }.map { it.from to it.to })
        assertTrue(grid.none { it.day == 1 && 1 in it.from..it.to })
    }

    @Test
    fun emptyListResetsTheWeek() = runBlocking {
        val store = MemoryWeekEditsStore()
        archive(store).save(source(), 5, listOf(sample))
        archive(store).save(source(), 5, emptyList())
        assertEquals(emptyList<WeeklyCellEdit>(), archive(store).read(source(), 5))
    }

    @Test
    fun editsOfOneWeekAreNeverReadAsAnotherWeek() = runBlocking {
        val store = MemoryWeekEditsStore()
        archive(store).save(source(), 3, listOf(sample))
        // 文件周次和请求周次不符（例如历史遗留的错位文件）时读回空，不会把别的周套上来
        store.files["built-in-4.json"] = store.files.getValue("built-in-3.json")
        assertEquals(emptyList<WeeklyCellEdit>(), archive(store).read(source(), 4))
    }

    @Test
    fun differentSourcesKeepSeparateFiles() = runBlocking {
        val store = MemoryWeekEditsStore()
        val other = source(id = "a".repeat(64))
        archive(store).save(source(), 1, listOf(sample))
        assertEquals(emptyList<WeeklyCellEdit>(), archive(store).read(other, 1))
        assertNull(store.files["${"a".repeat(64)}-1.json"])
    }

    @Test
    fun savingRejectsIllegalCellsInsteadOfWritingThem() = runBlocking {
        val store = MemoryWeekEditsStore()
        val outOfRange = listOf(WeeklyCellEdit(0, 3, name = "示例越界", room = "", teacher = ""))
        val error = runCatching { archive(store).save(source(), 3, outOfRange) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        // 写入失败不留下半截文件，原本的代换课还在
        assertNull(store.files["built-in-3.json"])
        assertEquals(emptyList<WeeklyCellEdit>(), archive(store).read(source(), 3))
    }

    @Test
    fun trimmingHappensOnWrite() = runBlocking {
        val store = MemoryWeekEditsStore()
        archive(store).save(source(), 3, listOf(WeeklyCellEdit(2, 3, name = "  示例调课  ", room = " 示例楼D-404 ", teacher = "")))
        val loaded = archive(store).read(source(), 3)
        assertEquals(1, loaded.size)
        assertEquals("示例调课", loaded[0].name)
        assertEquals("示例楼D-404", loaded[0].room)
    }

    @Test
    fun illegalCellInAHandEditedFileIsDroppedOnRead() = runBlocking {
        val store = MemoryWeekEditsStore()
        archive(store).save(source(), 3, listOf(sample))
        val text = store.files.getValue("built-in-3.json")
        store.files["built-in-3.json"] = text.replace("\"day\":2", "\"day\":0")
        val loaded = archive(store).read(source(), 3)
        assertTrue(loaded.none { it.day == 0 })
    }

    @Test
    fun corruptedFileFallsBackToTheOriginalTimetable() = runBlocking {
        val store = MemoryWeekEditsStore()
        store.files["built-in-2.json"] = "{ 这不是 JSON"
        assertEquals(emptyList<WeeklyCellEdit>(), archive(store).read(source(), 2))
    }

    @Test
    fun legacyAdjustmentIsMigratedWhenNoNewFileExists() = runBlocking {
        val store = MemoryWeekEditsStore()
        val base = source()
        val original = base.review.records.first { it.name == "示例课程乙" }
        val migrated = WeekEditsArchive(store) { _, week ->
            if (week == 2) WeeklyAdjustment(week = 2, original = original, day = 4, from = 7, room = "示例楼E-5") else null
        }
        val loaded = migrated.read(base, 2)
        assertTrue(loaded.any { it.day == 4 && it.period == 7 && it.room == "示例楼E-5" })
        assertTrue(migrated.read(base, 3).none { it.room == "示例楼E-5" })
    }

    @Test
    fun invalidWeekOrSourceIsRejected() = runBlocking {
        val store = MemoryWeekEditsStore()
        val archive = archive(store)
        assertTrue(runCatching { archive.fileName(source(), 0) }.isFailure)
        // 课表只写到第 8 周，但学期下限被抬到 20 周：21 周才越界。
        assertTrue(runCatching { archive.fileName(source(), 21) }.isFailure)
        assertTrue(runCatching { archive.fileName(source(id = "../etc"), 1) }.isFailure)
        assertEquals("built-in-1.json", archive.fileName(source(), 1))
    }
}
