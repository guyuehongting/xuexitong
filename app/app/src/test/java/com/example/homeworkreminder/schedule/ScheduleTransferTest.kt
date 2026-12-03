package com.example.homeworkreminder.schedule

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class ScheduleTransferTest {
    @Test
    fun jsonImportsRangesAndParityAndKeepsInvalidBlock() {
        val review = jsonReview()
        assertEquals("2030-2031-1", review.term)
        assertEquals(LocalDate.of(2030, 9, 9), review.weekStart(2))
        assertEquals(1, review.duplicateCount)
        assertEquals(1, review.anomalies)
        assertEquals(2, review.placed)
        assertEquals(2, review.conflicts)
        val odd = review.records.single { it.name == "=1+2" }
        assertEquals(listOf(1, 3, 5), odd.weeks)
        assertEquals("代课教师", odd.teacher)
        val ranged = review.records.single { it.name == "虚构区间课" }
        assertEquals(listOf(2, 3, 4), ranged.weeks)
        assertEquals("示例教师", ranged.teacher)
        assertEquals(listOf(3), odd.conflictWeeks)
        assertEquals(listOf(3), ranged.conflictWeeks)
        val invalid = review.records.single { it.name == "虚构异常课" }
        assertFalse(invalid.canPlace)
        assertTrue(invalid.error.contains("周次缺失或无效"))
        assertTrue(invalid.raw.contains("\"weeks\":\"原样保留?\""))
    }

    @Test
    fun biff8ImportsSchoolLayoutAndMergesOnlyMatchingAdjacentSlots() {
        val bytes = schoolWorkbook()
        assertTrue(SchoolXls.matches(bytes))
        val cells = SchoolXls.read(bytes)
        assertEquals("1", cells.single { it.row == 2 && it.col == 0 }.text)
        assertEquals("星期日", cells.single { it.row == 1 && it.col == 8 }.text)
        val review = ScheduleImport.decode(bytes)
        assertEquals("2030-2031-1", review.term)
        // 源表只有 6 周，导入后统一抬到学期下限 20 周。
        assertEquals(20, review.totalWeeks)
        assertEquals(11, review.periods.size)
        assertEquals("20:20–21:05", review.periods.last().time)
        assertEquals(1, review.duplicateCount)
        assertEquals(3, review.placed)
        assertEquals(0, review.conflicts)
        val odd = review.records.single { it.name == "虚构实验" && it.from == 1 }
        assertEquals(1, odd.day)
        assertEquals(2, odd.to)
        assertEquals(listOf(1, 3, 5), odd.weeks)
        assertEquals(listOf(2, 4, 6), review.records.single { it.name == "虚构实验" && it.from == 3 }.weeks)
        assertEquals(listOf("虚构实验", "虚构选修"), review.inWeek(2).map { it.name })
        val invalid = review.records.single { it.error.isNotEmpty() }
        assertEquals("待核对 & <原文>", invalid.raw)
        assertFalse(invalid.canPlace)
    }

    @Test
    fun emptyInputIsRejectedButEmptyTimetablesCanBeExported() {
        assertThrows(ScheduleImportError::class.java) { ScheduleImport.decode(byteArrayOf()) }
        assertThrows(ScheduleImportError::class.java) { ScheduleImport.fromJson(" ") }
        val json = ScheduleImport.fromJson("""{"term":"2030-2031-1","totalWeeks":6,"courses":[]}""")
        val school = ScheduleImport.decode(schoolWorkbook(includeCourses = false))
        for (review in listOf(json, school)) {
            assertTrue(review.records.isEmpty())
            val parts = export(review, 1)
            assertTrue(parts.getValue(SHEET1).tags("t").any { it.textContent == "本周无排课" })
            assertEquals(1, parts.getValue(SHEET2).tags("row").size)
        }
    }

    @Test
    fun workbookExportsSelectedWeekAndAllReviewRowsAsInlineText() {
        val review = jsonReview()
        val parts = export(review, 3)
        assertEquals(listOf("周课表", "核对明细"), parts.getValue("xl/workbook.xml").tags("sheet").map { it.getAttribute("name") })
        val weekly = parts.getValue(SHEET1)
        assertEquals("2030-2031-1 · 第 3 周（2030-09-16 至 2030-09-22）", weekly.cell("A1").textContent)
        assertEquals("08:30–09:15", weekly.cell("B3").textContent)
        val monday = weekly.cell("C3")
        assertEquals("inlineStr", monday.getAttribute("t"))
        assertEquals(setOf("=1+2 · A&B <101>", "虚构区间课 · B202"), monday.textContent.lines().toSet())
        assertEquals("", weekly.cell("D3").textContent)
        assertEquals("=1+2 · A&B <101>", export(review, 5).getValue(SHEET1).cell("C3").textContent)

        val details = parts.getValue(SHEET2)
        assertEquals("原始文本", details.cell("K1").textContent)
        assertEquals(4, details.tags("row").size)
        val formulaLike = details.tags("c").single { it.textContent == "=1+2" }
        assertEquals("inlineStr", formulaLike.getAttribute("t"))
        val conflictRow = formulaLike.getAttribute("r").drop(1)
        assertEquals("冲突", details.cell("I$conflictRow").textContent)
        assertTrue(details.cell("J$conflictRow").textContent.contains("第 3 周"))
        val anomalyRow = details.tags("c").single { it.textContent == "异常" }.getAttribute("r").drop(1)
        assertEquals(review.records.single { !it.canPlace }.raw, details.cell("K$anomalyRow").textContent)
        for (sheet in listOf(weekly, details)) assertTrue(sheet.tags("f").isEmpty())
    }

    @Test
    fun schoolGridKeepsEleventhSlotAndRetainsEleventhToTwelfthRowsAsAnomalies() {
        val eleven = "晚课甲 / (203020311)T009 / 教师 / 【1-2】, R101"
        val crossing = "晚课乙 / (203020311)T010 / 教师 / 【1-2】, R102"
        val twelfth = "晚课丙 / (203020311)T011 / 教师 / 【1-2】, R103"
        val cells = buildList {
            add(Triple(0, 0, "2030–2031 学年 第一学期"))
            listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日").forEachIndexed { i, day ->
                add(Triple(1, i + 2, day))
            }
            (1..12).forEach { n ->
                add(Triple(n + 1, 0, n.toString()))
                add(Triple(n + 1, 1, "%02d:%02d-%02d:%02d".format(8 + n / 2, n % 2 * 30, 8 + n / 2, 45 + n % 2 * 5)))
            }
            add(Triple(12, 2, eleven))
            add(Triple(12, 3, crossing)) // merged down into row 13 = 第 12 节
            add(Triple(13, 4, twelfth))
        }
        val review = ScheduleImport.decode(schoolSheet(cells, periods = 12, merges = listOf(listOf(12, 13, 3))))
        assertEquals(11, review.periods.size)
        assertEquals("20:20–21:05", review.periods.last().time)
        assertEquals(1, review.placed)
        assertEquals("11", review.records.single { it.canPlace }.periodLabel)
        val anomalies = review.records.filter { it.error.isNotEmpty() }
        assertEquals(2, anomalies.size)
        assertEquals(setOf("11–12", "12"), anomalies.map { it.periodLabel }.toSet())
        assertTrue(anomalies.all { it.error.contains("仅支持 1–11 节") })
        assertEquals(setOf(crossing, twelfth), anomalies.map { it.raw }.toSet())
        assertTrue(anomalies.all { it.weeks == listOf(1, 2) })
        assertEquals(listOf("晚课甲", "晚课乙", "晚课丙"), review.records.map { it.name })
        val exported = export(review, 1)
        assertEquals("20:20–21:05", exported.getValue(SHEET1).cell("B13").textContent)
    }

    @Test
    fun preservesOutOfRangeRowsInNewAndLegacySourcesAndExcelRoundTrip() {
        val source = ScheduleImport.fromJson("""{
            "term":"2030-2031-1","totalWeeks":2,"courses":[{"name":"晚课","teacher":"教师","blocks":[
                {"day":1,"from":11,"to":11,"weeks":[[1,2]],"room":"A"},
                {"day":1,"from":11,"to":12,"weeks":[[1,2]],"room":"B"},
                {"day":1,"from":12,"to":12,"weeks":[[1,2]],"room":"C"}
            ]}]}
        """)
        assertEquals(2, source.anomalies)
        assertEquals(1, source.placed)
        assertEquals(0, source.conflicts)
        val legacy = source.copy(periods = listOf(PeriodDto(12, "21:10–21:55")),
            records = source.records.map { it.copy(error = "", conflictWeeks = listOf(1)) })
        assertEquals(source, ScheduleImport.normalizeStored(legacy))
        val sheets = export(source, 1)
        val weekly = sheets.getValue(SHEET1)
        assertEquals(13, weekly.tags("row").size)
        assertEquals("20:20–21:05", weekly.cell("B13").textContent)
        assertEquals("晚课 · A", weekly.cell("C13").textContent)
        assertTrue(sheets.getValue(SHEET2).tags("t").any { it.textContent == "11–12" })
        val output = ByteArrayOutputStream()
        ScheduleWorkbook.write(source, 1, output)
        assertEquals(source, ScheduleImport.decode(output.toByteArray()))
    }

    private fun jsonReview(): ScheduleReview {
        val odd = """{"day":1,"from":1,"to":1,"weeks":"1–6(单周)","room":"A&B <101>","teacher":"代课教师"}"""
        return ScheduleImport.fromJson(
            """{
                "term":"2030-2031-1", "termStart":"2030-09-02", "totalWeeks":6,
                "periods":[{"n":1,"time":"08:00–08:45"}],
                "courses":[
                    {"name":"=1+2","teacher":"示例教师","blocks":[$odd,$odd]},
                    {"name":"虚构区间课","teacher":"示例教师","blocks":[
                        {"day":1,"from":1,"to":1,"weeks":[[2,4],[3,3]],"room":"B202"}]},
                    {"name":"虚构异常课","teacher":"示例教师","blocks":[
                        {"day":2,"from":1,"to":1,"weeks":"原样保留?","room":"C303"}]}
                ]
            }""".trimIndent(),
        )
    }

    private fun export(review: ScheduleReview, week: Int): Map<String, Document> {
        val out = ByteArrayOutputStream()
        ScheduleWorkbook.write(review, week, out)
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        return buildMap {
            ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name.endsWith(".xml") || entry.name.endsWith(".rels")) put(entry.name, parser.parse(zip.readBytes().inputStream()))
                    zip.closeEntry()
                }
            }
        }
    }

    private fun Document.tags(name: String): List<Element> = getElementsByTagNameNS(XLSX_NS, name).let { nodes ->
        List(nodes.length) { nodes.item(it) as Element }
    }

    private fun Document.cell(address: String): Element = tags("c").single { it.getAttribute("r") == address }

    private fun schoolWorkbook(includeCourses: Boolean = true): ByteArray {
        val odd = "虚构实验 / (203020311)T001 / 示例教师 / 【1-6(单周)】, 示例楼101"
        val even = "虚构实验 / (203020311)T001 / 示例教师 / 【1-6双周】, 示例楼101"
        val elective = "虚构选修 / (203020311)T002 / 示例教师 / 【2-6双】, 示例楼202"
        val cells = buildList {
            add(Triple(0, 0, "2030–2031 学年 第一学期"))
            listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日").forEachIndexed { i, day ->
                add(Triple(1, i + 2, day))
            }
            listOf("08:00-08:45", "09:00-09:45", "10:00-10:45").forEachIndexed { i, time ->
                add(Triple(i + 2, 1, time))
            }
            if (includeCourses) {
                add(Triple(2, 2, "$odd ★ $odd"))
                add(Triple(3, 2, odd))
                add(Triple(4, 2, even))
                add(Triple(4, 8, elective))
                add(Triple(2, 3, "待核对 & <原文>"))
            }
        }
        return schoolSheet(cells)
    }

    private fun schoolSheet(cells: List<Triple<Int, Int, String>>, periods: Int = 3,
                            merges: List<List<Int>> = emptyList()): ByteArray {
        val strings = cells.map { it.third }.distinct()
        val sst = ByteArrayOutputStream().apply {
            write(le(8).putInt(cells.size).putInt(strings.size).array())
            for (text in strings) {
                write(le(3).short(text.length).put(1).array())
                write(text.toByteArray(Charsets.UTF_16LE))
            }
        }
        val workbook = ByteArrayOutputStream()
        fun record(id: Int, payload: ByteArray = byteArrayOf()) {
            workbook.write(le(4).short(id).short(payload.size).array())
            workbook.write(payload)
        }
        fun bof(kind: Int) = record(0x0809, le(16).short(0x0600).short(kind).short(0x0dbb)
            .short(0x07cc).putInt(0x41).putInt(6).array())
        bof(5) // Workbook globals, then a worksheet substream.
        val sheetName = "Test".toByteArray(Charsets.US_ASCII)
        val sheetOffset = workbook.size() + 4 + 8 + sheetName.size + 4 + sst.size() + 4
        record(0x0085, le(8 + sheetName.size).putInt(sheetOffset).short(0).put(sheetName.size.toByte()).put(0).put(sheetName).array())
        record(0x00fc, sst.toByteArray())
        record(0x000a)
        bof(0x10)
        for ((row, col, text) in cells) {
            record(0x00fd, le(10).short(row).short(col).short(0).putInt(strings.indexOf(text)).array())
        }
        for (period in 1..periods) {
            record(0x0203, le(14).short(period + 1).short(0).short(0).putDouble(period.toDouble()).array())
        }
        if (merges.isNotEmpty()) {
            val payload = le(2 + 8 * merges.size).short(merges.size)
            merges.forEach { (first, last, column) -> payload.putShort(first.toShort()).putShort(last.toShort())
                .putShort(column.toShort()).putShort(column.toShort()) }
            record(0x00e5, payload.array())
        }
        record(0x000a)

        // CFB v3: FAT sector 0, directory sector 1, workbook sectors 2–9.
        // Pad to the standard 4096-byte cutoff to use the regular FAT stream.
        val file = le(11 * 512)
        file.put(byteArrayOf(0xd0.toByte(), 0xcf.toByte(), 0x11, 0xe0.toByte(), 0xa1.toByte(), 0xb1.toByte(), 0x1a, 0xe1.toByte()))
        file.position(24)
        file.short(0x003e).short(3).short(0xfffe).short(9).short(6)
        file.position(44)
        file.putInt(1).putInt(1).putInt(0).putInt(4096).putInt(-2).putInt(0).putInt(-2).putInt(0)
        file.putInt(0)
        repeat(108) { file.putInt(-1) }
        file.position(512)
        file.putInt(-3).putInt(-2)
        for (next in 3..9) file.putInt(next)
        file.putInt(-2)
        repeat(118) { file.putInt(-1) }
        fun directory(offset: Int, name: String, type: Int, child: Int, sector: Int, length: Int) {
            val encoded = "$name\u0000".toByteArray(Charsets.UTF_16LE)
            file.position(offset)
            file.put(encoded)
            file.position(offset + 64)
            file.short(encoded.size).put(type.toByte()).put(1).putInt(-1).putInt(-1).putInt(child)
            file.position(offset + 116)
            file.putInt(sector).putLong(length.toLong())
        }
        directory(1024, "Root Entry", 5, 1, -2, 0)
        directory(1152, "Workbook", 2, -1, 2, 4096)
        check(workbook.size() <= 4096)
        file.position(1536)
        file.put(workbook.toByteArray())
        return file.array()
    }

    private fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    private fun ByteBuffer.short(value: Int) = putShort(value.toShort())

    private companion object {
        const val XLSX_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        const val SHEET1 = "xl/worksheets/sheet1.xml"
        const val SHEET2 = "xl/worksheets/sheet2.xml"
    }
}
