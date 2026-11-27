package com.example.homeworkreminder.schedule

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class WeeklyCellEditsTest {
    private val editsJson = Json { ignoreUnknownKeys = true }

    /** 数据结构 周一 5-8（第 1–6 周）；选修课 周一 6（第 2–3 周，和前者冲突）；一条无法解析的异常行。 */
    private fun review(): ScheduleReview = ScheduleImport.fromJson(
        """{
            "term":"2030-2031-1","termStart":"2030-09-02","totalWeeks":6,
            "courses":[
                {"name":"数据结构","teacher":"张老师","blocks":[{"day":1,"from":5,"to":8,"weeks":[[1,6]],"room":"A101"}]},
                {"name":"选修课","teacher":"李老师","blocks":[{"day":1,"from":6,"to":6,"weeks":[[2,3]],"room":"B202"}]},
                {"name":"异常课","teacher":"王老师","blocks":[{"day":3,"from":2,"to":2,"weeks":"待核对","room":"C303"}]}
            ]
        }""".trimIndent(),
    )

    @Test
    fun editsChangeOnlyTheSelectedWeekAndSplitTheEditedBlock() {
        val base = review()
        assertTrue(base.records.single { it.name == "选修课" }.conflictWeeks.containsAll(listOf(2, 3)))
        val edits = listOf(WeeklyCellEdit(day = 1, period = 5, name = "临时调课", room = "C303", teacher = "代课老师"))
        val week3 = base.withWeekEdits(3, edits)
        assertEquals(listOf("临时调课", "数据结构", "选修课"), week3.map { it.name })
        assertEquals(5 to 5, week3[0].from to week3[0].to)
        assertEquals(6 to 8, week3[1].from to week3[1].to)
        assertEquals("A101", week3[1].room)
        assertEquals("B202", week3[2].room)
        // 编辑只作用于被调用那一周，原记录条数与周次不变
        assertEquals(base.inWeek(2), base.withWeekEdits(2, emptyList()))
        assertEquals(3, base.records.size)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), base.records.single { it.name == "数据结构" }.weeks)
        // 编辑后的那一格不再和选修课重叠，所以不带冲突；剩下的两门课仍标这一周冲突
        assertEquals(emptyList<Int>(), week3[0].conflictWeeks)
        assertEquals(listOf(2, 3), week3[1].conflictWeeks)
        assertEquals(listOf(2, 3), week3[2].conflictWeeks)
    }

    @Test
    fun blankFieldsClearTheCellAndKeepTheRestOfTheBlock() {
        val base = review()
        val week2 = base.withWeekEdits(2, listOf(WeeklyCellEdit(1, 6, "", "", "")))
        assertEquals(listOf("数据结构", "数据结构"), week2.map { it.name })
        assertEquals(listOf(5 to 5, 7 to 8), week2.map { it.from to it.to })
        assertFalse(week2.any { it.day == 1 && 6 in it.from..it.to })
        assertTrue(week2.none { it.name == "选修课" })
        // 原记录本身没被改动，其他周仍是两门课
        assertEquals(2, base.inWeek(3).size)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), base.records.single { it.name == "数据结构" }.weeks)
    }

    @Test
    fun untitledCellGetsPlaceholderNameButStoredEditStaysBlank() {
        val base = review()
        val saved = WeeklyEdits.normalize(listOf(WeeklyCellEdit(day = 2, period = 3, name = "   ", room = " 实验室 ", teacher = "")))
        assertEquals("", saved.single().name)
        assertEquals("实验室", saved.single().room)
        val record = base.withWeekEdits(4, saved).single { it.day == 2 }
        assertEquals(WeeklyEdits.UNTITLED, record.name)
        assertEquals("实验室", record.room)
        assertTrue(record.canPlace)
        assertTrue(base.records.none { it.day == 2 })
        // 重新读存档仍是空课名，编辑框不会冒出占位名
        val restored = editsJson.decodeFromString(
            WeeklyCellEdits.serializer(), editsJson.encodeToString(WeeklyCellEdits.serializer(), WeeklyCellEdits(4, saved)),
        )
        assertEquals("", restored.edits.single().name)
    }

    @Test
    fun adjacentCellsWithSameContentMergeButDifferentContentStaysSeparate() {
        val base = review()
        val same = base.withWeekEdits(3, listOf(WeeklyCellEdit(4, 9, "自习", "图书馆", "老师"),
            WeeklyCellEdit(4, 10, "自习", "图书馆", "老师")))
        assertEquals(1, same.count { it.day == 4 })
        assertEquals(9 to 10, same.single { it.day == 4 }.from to same.single { it.day == 4 }.to)
        val different = base.withWeekEdits(3, listOf(WeeklyCellEdit(4, 9, "自习", "图书馆", "老师"),
            WeeklyCellEdit(4, 10, "自习", "自习室", "老师")))
        assertEquals(2, different.count { it.day == 4 })
    }

    @Test
    fun emptyEditListKeepsTheWeekUntouched() {
        val base = review()
        assertEquals(base.inWeek(3), base.withWeekEdits(3, emptyList()))
        // 全空格等于清空，不会被当成“没有编辑”
        assertTrue(base.withWeekEdits(3, listOf(WeeklyCellEdit(1, 5, "", "", ""))).none { it.from == 5 && it.day == 1 })
    }

    @Test
    fun legacyAdjustmentMigratesToEquivalentCellEdits() {
        val base = review()
        val movement = WeeklyAdjustment(week = 3, original = base.inWeek(3).single { it.name == "数据结构" },
            day = 4, from = 5, room = "N101")
        val edits = WeeklyEdits.migrate(base, 3, movement)
        assertEquals(8, edits.size) // 原 4 格清空/还原 + 目标 4 格写入
        assertEquals(3, edits.count { it.day == 1 && it.name.isEmpty() })
        assertEquals(1, edits.count { it.day == 1 && it.name == "选修课" })
        assertEquals(4, edits.count { it.day == 4 && it.name == "数据结构" && it.room == "N101" })
        val fromEdits = base.withWeekEdits(3, edits).map(::shape)
        val fromAdjustment = base.withWeeklyAdjustment(3, movement).map(::shape)
        assertEquals(fromAdjustment, fromEdits)
        // 移走后选修课这一周不再冲突；原记录在其他周的冲突标记不受影响
        assertEquals(emptyList<Int>(), base.withWeekEdits(3, edits).single { it.name == "选修课" }.conflictWeeks)
        assertEquals(listOf(2, 3), base.inWeek(2).single { it.name == "选修课" }.conflictWeeks)
        // 旧调整不属于这一周时迁移为空
        assertTrue(WeeklyEdits.migrate(base, 4, movement).isEmpty())
        assertTrue(WeeklyEdits.migrate(base, 3, null).isEmpty())
    }

    @Test
    fun sanitizeDropsOnlyInvalidCellsAndStoredJsonStaysReadable() {
        val stored = listOf(
            WeeklyCellEdit(1, 5, "好格", "A101", "张老师", titleSizeSp = 14, roomSizeSp = 11),
            WeeklyCellEdit(8, 1, "星期越界", "", ""),
            WeeklyCellEdit(1, 12, "节次越界", "", ""),
            WeeklyCellEdit(2, 3, "字号越界", "", "", titleSizeSp = 999),
        )
        assertEquals(listOf("好格"), WeeklyEdits.sanitize(stored).map { it.name })
        assertEquals(WeeklyEdits.sanitize(stored), WeeklyEdits.normalize(WeeklyEdits.sanitize(stored)))
        var failed = false
        try {
            WeeklyEdits.normalize(stored)
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)

        val record = WeeklyCellEdits(3, WeeklyEdits.sanitize(stored))
        val restored = editsJson.decodeFromString(
            WeeklyCellEdits.serializer(), editsJson.encodeToString(WeeklyCellEdits.serializer(), record),
        )
        assertEquals(record, restored)
        assertEquals(14, restored.edits.single().titleSizeSp)

        // 旧存档没有字号字段也能读
        val legacy = """{"week":3,"edits":[{"day":1,"period":5,"name":"旧格","room":"R","teacher":"T"}]}"""
        val decoded = editsJson.decodeFromString(WeeklyCellEdits.serializer(), legacy)
        assertEquals("旧格", decoded.edits.single().name)
        assertNull(decoded.edits.single().titleSizeSp)
        assertNull(decoded.edits.single().roomSizeSp)
    }

    @Test
    fun exportedWeekCarriesEditsAndKeepsOtherWeeksAndAnomalies() {
        val base = review()
        val edits = listOf(WeeklyCellEdit(1, 5, "替换课", "C303", "老师"))
        val withEdits = export(base, 3, base.withWeekEdits(3, edits))
        val untouched = export(base, 3)
        assertEquals(1, base.records.count { it.name == "异常课" })
        assertEquals(base.records.size, untouched.getValue(SHEET2).tags("row").size - 1)
        // 选中周出现编辑后的内容
        assertTrue(withEdits.getValue(SHEET1).tags("t").any { it.textContent.contains("替换课") })
        assertTrue(withEdits.getValue(SHEET1).tags("t").any { it.textContent.contains("C303") })
        // 原课表这一周没有这门课，编辑只影响这一周的网格
        assertFalse(untouched.getValue(SHEET1).tags("t").any { it.textContent.contains("替换课") })
        // 其他周与异常行仍在明细里
        assertEquals(base.records.size, withEdits.getValue(SHEET2).tags("row").size - 1)
        assertTrue(withEdits.getValue(SHEET2).tags("t").any { it.textContent.contains("待核对") })
        assertTrue(withEdits.getValue(SHEET2).tags("t").any { it.textContent.contains("1, 2, 3, 4, 5, 6") })
        // 导出第 2 周（没有编辑）不含替换课，说明编辑只落在选中的那一周
        assertFalse(export(base, 2, null).getValue(SHEET1).tags("t").any { it.textContent.contains("替换课") })
    }

    @Test
    fun workbookWithoutEditArgumentKeepsPreviousBehaviour() {
        val base = review()
        assertEquals(base.inWeek(3).map(::shape), base.withWeekEdits(3, emptyList()).map(::shape))
        val parts = export(base, 3, null)
        assertEquals(base.records.size, parts.getValue(SHEET2).tags("row").size - 1)
        assertNotNull(parts.getValue(SHEET1).cell("A1"))
    }

    private fun shape(record: ScheduleRecord) =
        listOf(record.day, record.from, record.to, record.name, record.room, record.teacher)

    private fun export(review: ScheduleReview, week: Int, weekRecords: List<ScheduleRecord>? = null): Map<String, Document> {
        val out = ByteArrayOutputStream()
        ScheduleWorkbook.write(review, week, out, weekRecords)
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        return buildMap {
            ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name.endsWith(".xml")) put(entry.name, parser.parse(zip.readBytes().inputStream()))
                    zip.closeEntry()
                }
            }
        }
    }

    private fun Document.tags(name: String): List<Element> = getElementsByTagNameNS(XLSX_NS, name).let { nodes ->
        List(nodes.length) { nodes.item(it) as Element }
    }

    private fun Document.cell(address: String): Element = tags("c").single { it.getAttribute("r") == address }

    private companion object {
        const val XLSX_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        const val SHEET1 = "xl/worksheets/sheet1.xml"
        const val SHEET2 = "xl/worksheets/sheet2.xml"
    }
}
