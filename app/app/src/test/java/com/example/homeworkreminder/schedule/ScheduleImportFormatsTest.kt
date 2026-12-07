package com.example.homeworkreminder.schedule

import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleImportFormatsTest {
    @Test
    fun xlsxReadsSharedAndInlineTextNumericSectionsAndVerticalMerges() {
        val headers = WEEKDAYS.mapIndexed { index, day ->
            """<c r="${'C' + index}2" t="inlineStr"><is><t>$day</t></is></c>"""
        }.joinToString("")
        val worksheet = """
            <worksheet xmlns="$NS">
              <sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c></row>
                <row r="2">$headers</row>
                <row r="3">
                  <c r="A3"><v>1.0</v></c><c r="B3" t="inlineStr"><is><t>08:30–09:15</t></is></c>
                  <c r="C3" t="s"><v>1</v></c>
                </row>
                <row r="4"><c><v>2</v></c><c t="inlineStr"><is><t>09:20–10:05</t></is></c></row>
              </sheetData>
              <mergeCells><mergeCell ref="C3:C4"/></mergeCells>
            </worksheet>
        """.trimIndent()
        val strings = """
            <x:sst xmlns:x="$NS">
              <x:si><x:t>2030–2031 学年 第一学期</x:t></x:si>
              <x:si><x:r><x:t>材料 &amp; </x:t></x:r><x:r><x:t>工艺 / (203020311)C001 / 王老师 / 【1-7单】, 实验室</x:t></x:r>
              <x:rPh sb="0" eb="1"><x:t>ignored</x:t></x:rPh></x:si>
            </x:sst>
        """.trimIndent()
        val reference = projectReview()
        val review = ScheduleImport.decode(workbook(
            SHEET to worksheet,
            "xl/sharedStrings.xml" to strings,
            "xl/worksheets/sheet2.xml" to "<unused/>",
        ), reference)

        assertEquals(reference.term, review.term)
        assertEquals(reference.termStart, review.termStart)
        val course = review.records.single()
        assertEquals("材料 & 工艺", course.name)
        assertEquals(1, course.day)
        assertEquals(1..2, course.from..course.to)
        assertEquals(listOf(1, 3, 5, 7), course.weeks)
        assertEquals(0, review.anomalies)
    }

    @Test
    fun xlsxRejectsMissingSheetBadStringIndexAndDoctype() {
        assertError("缺少第一张工作表", workbook("unrelated.xml" to "<item/>"))
        assertError("共享字符串索引无效", workbook(
            SHEET to """<worksheet xmlns="$NS"><sheetData><row><c t="s"><v>5</v></c></row></sheetData></worksheet>""",
        ))
        assertError("格式无效", workbook(
            SHEET to """<!DOCTYPE worksheet [<!ENTITY x "示例">]><worksheet xmlns="$NS">&x;</worksheet>""",
        ))
    }

    @Test
    fun appWorkbookSnapshotTakesPriorityEvenWhenItFollowsTheWorksheet() {
        val original = projectReview()
        val snapshot = "schedule/review.json"
        val corruptedSheet = SHEET to "<incomplete"
        assertEquals(original, ScheduleImport.decode(workbook(corruptedSheet,
            snapshot to Json.encodeToString(ScheduleReview.serializer(), original))))
        assertError("课表数据无效", workbook(corruptedSheet, snapshot to "{"))
    }

    @Test
    fun icsSplitsWeeklyByDayAndCountsOccurrencesIncludingStart() {
        val bytes = calendar(
            """
                BEGIN:VEVENT
                SUMMARY:工程\,基础
                DTSTART:20300902T083000
                DTEND:20300902T100500
                LOCATION:理科
                 楼
                RRULE:FREQ=WEEKLY;BYDAY=MO,WE;COUNT=4;INTERVAL=2
                BEGIN:VALARM
                SUMMARY:闹钟
                END:VALARM
                END:VEVENT
            """,
            """
                BEGIN:VEVENT
                SUMMARY:补课
                DTSTART:20300915T103500
                DTEND:20300915T112000
                END:VEVENT
            """,
            """
                BEGIN:VEVENT
                DTSTART;VALUE=DATE:20300801
                SUMMARY:全天假期
                END:VEVENT
            """,
        )
        val review = ScheduleImport.decode(bytes)
        assertEquals("", review.term)
        assertNull(review.termStart)
        assertEquals(20, review.totalWeeks)
        assertEquals("课表-第1周.xlsx", review.exportName(1))
        val recurring = review.records.filter { it.name == "工程,基础" }
        assertEquals(listOf(1, 3), recurring.map { it.day })
        assertTrue(recurring.all { it.weeks == listOf(1, 3) && it.room == "理科楼" && it.from == 1 && it.to == 2 })
        val single = review.records.single { it.name == "补课" }
        assertEquals(7, single.day)
        assertEquals(listOf(2), single.weeks)
        assertEquals(3, review.records.size)
        assertEquals(0, review.anomalies)
    }

    @Test
    fun icsConvertsUtcAndTzidAndIncludesTheUntilBoundary() {
        val bytes = calendar(
            """
                BEGIN:VEVENT
                SUMMARY:UTC 课
                DTSTART:20300902T003000Z
                DTEND:20300902T011500Z
                RRULE:FREQ=WEEKLY;UNTIL=20300916T003000Z
                END:VEVENT
            """,
            """
                BEGIN:VEVENT
                SUMMARY:带时区的课
                DTSTART;TZID="Asia/Shanghai":20300903T092000
                DTEND;TZID="Asia/Shanghai":20300903T100500
                RRULE:FREQ=WEEKLY;BYDAY=TU;UNTIL=20300910
                END:VEVENT
            """,
        )
        val records = ScheduleCalendar.read(bytes.decodeToString(), ZoneId.of("Asia/Shanghai"))
        val utc = records.single { it.name == "UTC 课" }
        assertEquals(1, utc.from)
        assertEquals(listOf(1, 2, 3), utc.weeks)
        val zoned = records.single { it.name == "带时区的课" }
        assertEquals(2, zoned.day)
        assertEquals(2, zoned.from)
        assertEquals(listOf(1, 2), zoned.weeks)
    }

    @Test
    fun icsRejectsMissingEndInvalidDateAndUnsupportedRuleInChinese() {
        val timed = """
            BEGIN:VEVENT
            SUMMARY:课程
            DTSTART:20300902T083000
            DTEND:20300902T091500
            END:VEVENT
        """.trimIndent()
        assertError("缺少 DTEND", calendar(timed.replace("DTEND:20300902T091500\n", "")))
        assertError("日期或时间无效", calendar(timed.replace("20300902T083000", "20300230T083000")))
        assertError("仅支持按周重复", calendar(timed.replace("END:VEVENT", "RRULE:FREQ=MONTHLY\nEND:VEVENT")))
        assertError("超过 60 周", calendar(timed.replace("END:VEVENT", "RRULE:FREQ=WEEKLY;COUNT=61\nEND:VEVENT")))
    }

    @Test
    fun icsBoundsUnendingRulesAndKeepsLaterStarts() {
        val records = ScheduleImport.decode(calendar(
            """
                BEGIN:VEVENT
                SUMMARY:早课
                DTSTART:20300902T083000
                DTEND:20300902T091500
                RRULE:FREQ=WEEKLY
                END:VEVENT
            """,
            """
                BEGIN:VEVENT
                SUMMARY:后续课
                DTSTART:20310203T083000
                DTEND:20310203T091500
                RRULE:FREQ=WEEKLY;INTERVAL=2
                END:VEVENT
            """,
        )).records.associateBy { it.name }
        assertEquals((1..20).toList(), records.getValue("早课").weeks)
        assertEquals(listOf(23), records.getValue("后续课").weeks)
    }

    @Test
    fun flatJsonMapsAliasesSectionsTimesAndWeekForms() {
        val review = decode("""
            [
              {"name":"化学","weekday":"周三","startSection":1,"endSection":2,"weekList":[1,"3-7单",[8,9]]},
              {"course":"音乐","dayOfWeek":"Sun","startTime":"9:20","endTime":"10:05","weeks":"21周","location":"音乐厅"},
              {"title":"夜课","day":5,"startSection":"11","weeks":[2]}
            ]
        """)
        assertEquals("", review.term)
        assertNull(review.termStart)
        assertEquals(21, review.totalWeeks)
        val chemistry = review.records.single { it.name == "化学" }
        assertEquals(3, chemistry.day)
        assertEquals(1..2, chemistry.from..chemistry.to)
        assertEquals(listOf(1, 3, 5, 7, 8, 9), chemistry.weeks)
        val music = review.records.single { it.name == "音乐" }
        assertEquals(7, music.day)
        assertEquals(2..2, music.from..music.to)
        assertEquals("音乐厅", music.room)
        assertEquals(11, review.records.single { it.name == "夜课" }.from)
        assertEquals(0, review.anomalies)
    }

    @Test
    fun flatJsonRejectsBadFieldsAndInvalidJsonInChinese() {
        assertError("JSON 格式不正确", "[{".encodeToByteArray())
        assertError("第 1 条课程：缺少课程名", """[{"day":1}]""".encodeToByteArray())
        assertError("星期无效", """[{"course":"课程","day":8}]""".encodeToByteArray())
        assertError("周次缺失或无效", """[{"name":"课程","day":1,"weeks":[2,61]}]""".encodeToByteArray())
        assertError("下课时间应晚于", """[{"name":"课程","day":1,"weeks":"1","startTime":"9:20","endTime":"08:30"}]""".encodeToByteArray())
        assertError("课表记录超过 2000 条", (1..2001).joinToString(",", "[", "]") { "{}" }.encodeToByteArray())
    }

    @Test
    fun flatJsonAndIcsReachTheCatalogWithoutAffectingProjectJsonOrItsCalibration() {
        val project = projectReview()
        val flat = importedScheduleSource(
            """[{"name":"外部课","day":1,"startSection":1,"weeks":[1]}]""".encodeToByteArray(), "外部.json")
        val ics = importedScheduleSource(calendar("""
            BEGIN:VEVENT
            SUMMARY:日历课
            DTSTART:20300902T083000
            DTEND:20300902T091500
            END:VEVENT
        """), "课表.ics")
        val withDate = ics.copy(review = ics.review.copy(term = "补填学期", termStart = "2030-09-02"))
        val catalog = ScheduleCatalog().selectImported(flat).selectImported(ics).saveAndSelect(withDate)
        val saved = Json.decodeFromString<ScheduleCatalog>(Json.encodeToString(ScheduleCatalog.serializer(), catalog))
        assertNull(saved.sources.getValue(flat.id).review.termStart)
        assertEquals(withDate, saved.selectImported(ics).sources.getValue(ics.id))
        assertEquals(LocalDate.of(2030, 9, 2), saved.sources.getValue(ics.id).review.weekStart(1))
        assertEquals(project, projectReview())
        assertEquals(1, project.placed)
        assertEquals("2030-09-02", project.termStart)
    }

    private fun decode(text: String) = ScheduleImport.decode(("\uFEFF " + text.trimIndent()).encodeToByteArray())

    private fun projectReview() = decode("""
        {"term":"2030-2031-1","termStart":"2030-09-02","totalWeeks":20,"courses":[
          {"name":"项目课","teacher":"教师","blocks":[{"day":1,"from":1,"to":1,"weeks":[[1,2]],"room":"101"}]}
        ]}
    """)

    private fun calendar(vararg events: String) =
        ("BEGIN:VCALENDAR\nVERSION:2.0\n" + events.joinToString("\n") { it.trimIndent() } + "\nEND:VCALENDAR")
            .replace("\n", "\r\n").encodeToByteArray()

    private fun workbook(vararg parts: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, value) in parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun assertError(message: String, bytes: ByteArray) {
        val error = assertThrows(ScheduleImportError::class.java) { ScheduleImport.decode(bytes) }
        assertTrue(error.message, error.message.orEmpty().contains(message))
    }

    private companion object {
        const val NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        const val SHEET = "xl/worksheets/sheet1.xml"
    }
}
