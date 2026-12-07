package com.example.homeworkreminder.schedule

import java.io.OutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A formula-free XLSX. Imported text is always an inline string, never an Excel formula. */
internal object ScheduleWorkbook {
    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PACKAGE_REL = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val CT = "application/vnd.openxmlformats-officedocument.spreadsheetml."
    private const val DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"

    private const val REVIEW_PART = "schedule/review.json"

    fun read(bytes: ByteArray, reference: ScheduleReview? = null): ScheduleReview {
        var sheet: ByteArray? = null
        var strings: ByteArray? = null
        try {
            ZipInputStream(bytes.inputStream()).use { zip ->
                val buffer = ByteArray(8192)
                var remaining = 16 * MAX_SCHEDULE_BYTES
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val content = when (entry.name) {
                        REVIEW_PART, SchoolXlsx.SHEET_PART, SchoolXlsx.STRINGS_PART -> ByteArrayOutputStream()
                        else -> null
                    }
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        remaining -= count
                        if (remaining < 0) throw ScheduleImportError("Excel 展开后过大。")
                        content?.write(buffer, 0, count)
                    }
                    when (entry.name) {
                        REVIEW_PART -> {
                            val review = Json.decodeFromString<ScheduleReview>(checkNotNull(content).toString("UTF-8"))
                            require(review.totalWeeks in 1..MAX_WEEK && review.records.size <= MAX_RECORDS)
                            require(review.termStart == null || runCatching { java.time.LocalDate.parse(review.termStart) }.isSuccess)
                            return ScheduleImport.normalizeStored(review)
                        }
                        SchoolXlsx.SHEET_PART -> sheet = content?.toByteArray()
                        SchoolXlsx.STRINGS_PART -> strings = content?.toByteArray()
                    }
                }
            }
        } catch (e: ScheduleImportError) {
            throw e
        } catch (_: IOException) {
            throw ScheduleImportError("Excel 文件损坏，无法读取。")
        } catch (_: IllegalArgumentException) {
            throw ScheduleImportError("Excel 内的课表数据无效。")
        }
        val worksheet = sheet ?: throw ScheduleImportError("XLSX 缺少第一张工作表（sheet1.xml）。")
        return ScheduleImport.fromCells(SchoolXlsx.read(worksheet, strings), reference)
    }

    /** [weekRecords] 是第 [week] 周的展示内容（可带逐格编辑）；留空则直接用原课表。 */
    fun write(review: ScheduleReview, week: Int, output: OutputStream, weekRecords: List<ScheduleRecord>? = null) {
        require(week in 1..review.totalWeeks)
        ZipOutputStream(output).use { zip ->
            zip.part(REVIEW_PART, Json.encodeToString(ScheduleReview.serializer(), review))
            zip.part("[Content_Types].xml", """
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/$REVIEW_PART" ContentType="application/json"/>
                <Override PartName="/xl/workbook.xml" ContentType="${CT}sheet.main+xml"/>
                <Override PartName="/xl/styles.xml" ContentType="${CT}styles+xml"/>
                <Override PartName="/xl/worksheets/sheet1.xml" ContentType="${CT}worksheet+xml"/>
                <Override PartName="/xl/worksheets/sheet2.xml" ContentType="${CT}worksheet+xml"/>
                </Types>
            """)
            zip.part("_rels/.rels", relationships("officeDocument" to "xl/workbook.xml", "https://profer.app/relationships/schedule-review" to REVIEW_PART))
            zip.part("xl/workbook.xml", """
                <workbook xmlns="$MAIN" xmlns:r="$REL"><bookViews><workbookView/></bookViews><sheets>
                <sheet name="周课表" sheetId="1" r:id="rId1"/>
                <sheet name="核对明细" sheetId="2" r:id="rId2"/>
                </sheets></workbook>
            """)
            zip.part("xl/_rels/workbook.xml.rels", relationships(
                "worksheet" to "worksheets/sheet1.xml", "worksheet" to "worksheets/sheet2.xml", "styles" to "styles.xml"))
            zip.part("xl/styles.xml", styles())
            zip.part("xl/worksheets/sheet1.xml", weeklySheet(review, week, weekRecords ?: review.inWeek(week)))
            zip.part("xl/worksheets/sheet2.xml", detailSheet(review))
        }
    }

    private fun relationships(vararg entries: Pair<String, String>) = entries.mapIndexed { i, (type, target) ->
        """<Relationship Id="rId${i + 1}" Type="${if (type.startsWith("https://")) type else "$REL/$type"}" Target="$target"/>"""
    }.joinToString("", """<Relationships xmlns="$PACKAGE_REL">""", "</Relationships>")

    private fun weeklySheet(review: ScheduleReview, week: Int, records: List<ScheduleRecord>): String {
        val active = records.groupBy { it.day }
        val term = if (review.term.isBlank()) "" else "${review.term} · "
        val title = "${term}第 $week 周" + (review.weekStart(week)?.let { "（$it 至 ${it.plusDays(6)}）" } ?: "")
        return sheet(listOf(9, 17) + List(7) { 22 }, top = 2, tail = "<mergeCells count=\"1\"><mergeCell ref=\"A1:I1\"/></mergeCells>") {
            row(1, listOf(title), 1, 27)
            row(2, listOf("节次", "时间") + WEEKDAYS, 1, 23)
            for (p in 1..SchoolPeriods.count) {
                val entries = (1..7).map { day -> active[day].orEmpty().filter { p in it.from..it.to } }
                val values = entries.map { onSlot -> onSlot.joinToString("\n") { lesson ->
                    listOf(lesson.name, lesson.room).filter { it.isNotBlank() }.joinToString(" · ")
                } }
                row(p + 2, listOf(p.toString(), schoolPeriodLabel(p)) + values,
                    style = 2, height = (entries.maxOf { it.size } * 17).coerceIn(24, 96), highlighted = entries.mapIndexedNotNull { i, a -> (i + 2).takeIf { a.size > 1 } }.toSet())
            }
            if (active.isEmpty()) row(SchoolPeriods.count + 3, listOf("本周无排课"), 2, 24)
        }
    }

    private fun detailSheet(review: ScheduleReview): String = sheet(
        listOf(17, 24, 18, 12, 10, 24, 15, 18, 14, 37, 60), 1,
        "<autoFilter ref=\"A1:K${review.records.size + 1}\"/>",
    ) {
        row(1, listOf("学期", "课程", "课程编号", "星期", "节次", "周次", "教师", "教室", "状态", "原因", "原始文本"), 1, 25)
        review.records.forEachIndexed { i, r ->
            row(i + 2, listOf(review.term, r.name, r.code, r.dayLabel, r.periodLabel, r.weeks.joinToString(", "),
                r.teacher, r.room, r.status, r.reasons, r.raw), 2, 36, if (r.status == "正常") emptySet() else setOf(8, 9))
        }
    }

    private fun sheet(widths: List<Int>, top: Int, tail: String, rows: StringBuilder.() -> Unit) = buildString {
        append("""<worksheet xmlns="$MAIN"><sheetViews><sheetView workbookViewId="0"><pane ySplit="$top" topLeftCell="A${top + 1}" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>""")
        widths.forEachIndexed { i, width -> append("""<col min="${i + 1}" max="${i + 1}" width="$width" customWidth="1"/>""") }
        append("</cols><sheetData>"); rows(); append("</sheetData>"); append(tail); append("</worksheet>")
    }

    private fun StringBuilder.row(n: Int, values: List<String>, style: Int, height: Int, highlighted: Set<Int> = emptySet()) {
        append("""<row r="$n" ht="$height" customHeight="1">""")
        values.forEachIndexed { column, value ->
            val address = "${'A' + column}$n"
            append("""<c r="$address" s="${if (column in highlighted) 3 else style}" t="inlineStr"><is><t xml:space="preserve">""")
            append(escape(value)); append("</t></is></c>")
        }
        append("</row>")
    }

    private val excelEscape = Regex("_x[0-9a-fA-F]{4}_")
    private fun escape(text: String): String {
        // Excel limits cell text to 32767 UTF-16 units. Make unusually long values visibly truncated.
        val limited = if (text.length > 32767) text.take(32750).trimEnd { it.isHighSurrogate() } + "…[超长文本已截断]" else text
        val literal = excelEscape.replace(limited) { "_x005F" + it.value }
        val result = StringBuilder(literal.length)
        var i = 0
        while (i < literal.length) {
            val code = Character.codePointAt(literal, i)
            when (code) {
                38 -> result.append("&amp;"); 60 -> result.append("&lt;"); 62 -> result.append("&gt;")
                13 -> result.append("&#13;")
                9, 10, in 32..0xd7ff, in 0xe000..0xfffd, in 0x10000..0x10ffff -> result.appendCodePoint(code)
                else -> result.append('\uFFFD')
            }
            i += Character.charCount(code)
        }
        return result.toString()
    }

    private fun ZipOutputStream.part(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        val prefix = if (name == REVIEW_PART) "" else DECL
        write((prefix + content.trim()).toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun styles() = """
        <styleSheet xmlns="$MAIN">
        <fonts count="2"><font><sz val="11"/><name val="Arial"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="Arial"/></font></fonts>
        <fills count="4"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF24483F"/><bgColor indexed="64"/></patternFill></fill><fill><patternFill patternType="solid"><fgColor rgb="FFFFE8CF"/><bgColor indexed="64"/></patternFill></fill></fills>
        <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
        <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
        <cellXfs count="4"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
        <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
        <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf>
        <xf numFmtId="0" fontId="0" fillId="3" borderId="0" xfId="0" applyFill="1" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf>
        </cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>
    """
}
