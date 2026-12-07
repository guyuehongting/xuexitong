package com.example.homeworkreminder.schedule

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.text.Normalizer

internal val WEEKDAYS = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
internal const val MAX_SCHEDULE_BYTES = 2 * 1024 * 1024
internal const val MAX_RECORDS = 2000
internal const val MAX_WEEK = 60
private val periodIssue get() = "节次无效（仅支持 1–${SchoolPeriods.count} 节）"

@Serializable
internal data class ScheduleReview(
    val term: String,
    val termStart: String? = null,
    val totalWeeks: Int,
    val periods: List<PeriodDto>,
    val records: List<ScheduleRecord>,
    val duplicateCount: Int = 0,
) {
    val anomalies get() = records.count { it.error.isNotEmpty() }
    val conflicts get() = records.count { it.conflictWeeks.isNotEmpty() }
    val placed get() = records.count { it.canPlace }
    fun inWeek(week: Int) = records.filter { it.canPlace && week in it.weeks }
    fun weekStart(week: Int): LocalDate? = termStart?.let { WeekCalculator.weekStart(LocalDate.parse(it), week) }
    fun currentWeek(today: LocalDate = LocalDate.now()): Int = termStart?.let {
        WeekCalculator.weekOf(LocalDate.parse(it), today).coerceIn(1, totalWeeks)
    } ?: 1
    fun exportName(week: Int): String {
        val label = term.replace(Regex("[^0-9A-Za-z\\p{L}._-]"), "-").take(48)
        val suffix = if (label.isEmpty()) "" else "-$label"
        return "课表$suffix-第${week}周.xlsx"
    }
}

@Serializable
internal data class ScheduleRecord(
    val name: String = "",
    val code: String = "",
    val teacher: String = "",
    val room: String = "",
    val day: Int = 0,
    val from: Int = 0,
    val to: Int = 0,
    val weeks: List<Int> = emptyList(),
    val raw: String,
    val error: String = "",
    val conflictWeeks: List<Int> = emptyList(),
) {
    val canPlace get() = name.isNotEmpty() && day in 1..7 && isSchoolPeriodRange(from, to) && weeks.isNotEmpty()
    val status get() = when {
        error.isNotEmpty() && conflictWeeks.isNotEmpty() -> "异常 / 冲突"
        error.isNotEmpty() -> "异常"
        conflictWeeks.isNotEmpty() -> "冲突"
        else -> "正常"
    }
    val reasons get() = listOf(error, if (conflictWeeks.isNotEmpty()) "第 ${conflictWeeks.joinToString("、")} 周节次重叠" else "")
        .filter { it.isNotEmpty() }.joinToString("；")
    val dayLabel get() = WEEKDAYS.getOrNull(day - 1).orEmpty()
    val periodLabel get() = when { from <= 0 || to < from -> ""; from == to -> "$from"; else -> "$from–$to" }
}

internal class ScheduleImportError(message: String) : IllegalArgumentException(message)

internal object ScheduleImport {
    private val json = Json { ignoreUnknownKeys = true }
    private val chineseTerm = Regex("(\\d{4})\\s*[-–－]\\s*(\\d{4})\\s*学年\\s*第?\\s*([12一二])\\s*学期")
    private val entry = Regex("(.*?)\\s*/\\s*\\((\\d{9})\\)([^/]*?)\\s*/\\s*(.*?)\\s*/\\s*【([^】]*)】\\s*[,，]?([\\s\\S]*)")
    private val periodTime = Regex("(\\d{1,2}:\\d{2})\\s*[-–—~至]?\\s*(\\d{1,2}:\\d{2})")
    private val weekPart = Regex("(\\d{1,2})(?:[-–—~至](\\d{1,2}))?(?:\\(([单双])(?:周)?\\)|([单双]))?")

    fun decode(bytes: ByteArray, reference: ScheduleReview? = null): ScheduleReview {
        if (bytes.size > MAX_SCHEDULE_BYTES) throw ScheduleImportError("课表文件超过 2 MB。")
        if (bytes.size >= 4 && bytes[0] == 80.toByte() && bytes[1] == 75.toByte()) return ScheduleWorkbook.read(bytes, reference)
        return if (SchoolXls.matches(bytes)) {
            val cells = try { SchoolXls.read(bytes) } catch (_: IllegalArgumentException) {
                throw ScheduleImportError("无法读取该 XLS。请重新下载未加密的教务课表。")
            } catch (_: IndexOutOfBoundsException) {
                throw ScheduleImportError("XLS 结构不完整，请重新下载教务课表。")
            }
            fromCells(cells, reference)
        } else {
            val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
            when {
                text.startsWith('{') || text.startsWith('[') -> fromJson(text)
                text.startsWith("BEGIN:VCALENDAR", ignoreCase = true) -> uncalibrated(ScheduleCalendar.read(text))
                else -> throw ScheduleImportError("请选择课表文件（.xls、.xlsx、.ics 或 .json）。")
            }
        }
    }

    fun fromJson(text: String): ScheduleReview {
        val parsed = try { json.parseToJsonElement(text) } catch (_: IllegalArgumentException) {
            throw ScheduleImportError("JSON 格式不正确。")
        }
        if (parsed is JsonArray) return fromFlatJson(parsed)
        val root = parsed as? JsonObject ?: throw ScheduleImportError("JSON 格式不正确。")
        val term = root["term"].text().clean()
        val start = root["termStart"].text()
        val date = if (start.isBlank()) null else runCatching { LocalDate.parse(start) }.getOrElse {
            throw ScheduleImportError("JSON 的开学日期无效，应为 YYYY-MM-DD。")
        }
        val total = root["totalWeeks"].number()
        val courses = root["courses"] as? JsonArray ?: throw ScheduleImportError("JSON 缺少课程列表。")
        if (term.isBlank() || term.length > 80 || total !in 1..MAX_WEEK) throw ScheduleImportError("请检查学期和总周数（1–60）。")
        val records = buildList {
            for (course in courses) {
                if (size >= MAX_RECORDS) throw ScheduleImportError("课表记录超过 $MAX_RECORDS 条。")
                val obj = course as? JsonObject
                val name = obj?.get("name").text().clean()
                val code = obj?.get("code").text().clean()
                val teacher = obj?.get("teacher").text().clean()
                val blocks = obj?.get("blocks") as? JsonArray
                if (blocks.isNullOrEmpty()) {
                    add(ScheduleRecord(name, code, teacher, raw = course.toString(), error = "缺少排课记录"))
                    continue
                }
                for (value in blocks) {
                    if (size >= MAX_RECORDS) throw ScheduleImportError("课表记录超过 $MAX_RECORDS 条。")
                    val b = value as? JsonObject
                    val raw = buildJsonObject {
                        put("course", name); put("code", code); put("teacher", teacher); put("block", value)
                    }.toString()
                    val weekValue = b?.get("weeks")
                    val weeks = if (weekValue is JsonPrimitive) parseWeeks(weekValue.text(), total) else parseRanges(weekValue, total)
                    add(checkRecord(name, code, b?.get("teacher").text().clean().ifEmpty { teacher }, b?.get("room").text().clean(),
                        b?.get("day").number(), b?.get("from").number(), b?.get("to").number(), weeks, raw))
                }
            }
        }
        return review(term, date?.toString(), total.coerceAtLeast(TERM_TOTAL_WEEKS), records, mergeSchoolSlots = false)
    }

    private fun fromFlatJson(rows: JsonArray): ScheduleReview {
        if (rows.size > MAX_RECORDS) throw ScheduleImportError("课表记录超过 $MAX_RECORDS 条。")
        val periods = SchoolPeriods.current()
        val records = rows.mapIndexed { index, value ->
            fun invalid(issue: String): Nothing = throw ScheduleImportError("JSON 第 ${index + 1} 条课程：$issue。")
            val row = value as? JsonObject ?: invalid("应为课程对象")
            fun field(vararg keys: String) = keys.firstNotNullOfOrNull { key -> row[key]?.takeUnless { it is JsonNull } }

            val name = field("name", "course", "title").text().clean().ifBlank { invalid("缺少课程名") }
            val day = flatWeekday(field("day", "weekday", "dayOfWeek").text())
            if (day !in 1..7) invalid("星期无效")
            val weekValue = field("weeks", "weekList")
            val weeks = if (weekValue is JsonArray) {
                buildSet {
                    for (part in weekValue) {
                        val parsed = if (part is JsonArray) parseRanges(JsonArray(listOf(part)), MAX_WEEK)
                            else parseWeeks(part.text(), MAX_WEEK)
                        addAll(parsed.ifEmpty { invalid("周次缺失或无效") })
                    }
                }.sorted()
            } else parseWeeks(weekValue.text(), MAX_WEEK)
            if (weeks.isEmpty()) invalid("周次缺失或无效")

            val first = field("startSection", "from")
            val last = field("endSection", "to")
            val sections = if (first != null || last != null) {
                val from = first.number()
                val to = last?.number() ?: from
                if (!isSchoolPeriodRange(from, to)) invalid(periodIssue)
                from..to
            } else {
                val start = flatTime(field("startTime").text()) ?: invalid("上课时间缺失或无效")
                val end = flatTime(field("endTime").text()) ?: invalid("下课时间缺失或无效")
                if (start >= end) invalid("下课时间应晚于上课时间")
                matchingSections(start, end, periods) ?: invalid("课程时间与作息节次不重叠")
            }
            ScheduleRecord(name, field("code").text().clean(), field("teacher").text().clean(),
                field("room", "location").text().clean(), day, sections.first, sections.last, weeks, value.toString())
        }
        return uncalibrated(records)
    }

    private fun flatWeekday(value: String): Int {
        val text = value.clean().lowercase(java.util.Locale.ROOT)
        text.toIntOrNull()?.let { return it }
        val cn = text.removePrefix("星期").removePrefix("礼拜").removePrefix("周")
        if (cn == "天") return 7
        val chinese = WEEKDAYS.indexOf("星期$cn")
        if (chinese >= 0) return chinese + 1
        return DayOfWeek.values().firstOrNull { day -> text.equals(day.name, true) ||
            text.equals(day.name.take(3), true) }?.value ?: 0
    }

    private fun flatTime(value: String): LocalTime? {
        val time = value.clean()
        if (':' !in time) return null
        return runCatching { LocalTime.parse(time.substringBefore(':').padStart(2, '0') + ":" + time.substringAfter(':')) }.getOrNull()
    }

    private fun uncalibrated(records: List<ScheduleRecord>): ScheduleReview {
        val inferred = records.maxOfOrNull { it.weeks.last() } ?: 1
        return review("", null, inferred.coerceAtLeast(TERM_TOTAL_WEEKS), records, mergeSchoolSlots = false)
    }

    fun fromCells(cells: List<SchoolXls.Cell>, reference: ScheduleReview? = null): ScheduleReview {
        val rows = cells.groupBy { it.row }.toSortedMap()
        val header = rows.entries.firstOrNull { (_, cols) -> WEEKDAYS.all { day -> cols.any { it.text.trim() == day } } }
            ?: throw ScheduleImportError("没找到星期一至星期日的表头，请导入教务系统的标准课表。")
        val days = header.value.mapNotNull { c -> WEEKDAYS.indexOf(c.text.trim()).takeIf { it >= 0 }?.let { c.col to it + 1 } }.toMap()
        val beforeHeader = rows.filterKeys { it < header.key }.values.flatten()
        val title = beforeHeader.firstNotNullOfOrNull { chineseTerm.find(it.text) }
        val term = title?.destructured?.let { (a, b, t) -> "$a-$b-${if (t == "一") "1" else if (t == "二") "2" else t}" }
            ?: beforeHeader.firstNotNullOfOrNull { Regex("\\b\\d{4}-\\d{4}-[12]\\b").find(it.text)?.value }
        val same = reference?.takeIf { it.term == term }
        val periodByRow = rows.filterKeys { it > header.key }.mapNotNull { (r, cols) ->
            for (c in cols.filter { it.col < days.keys.min() }) {
                val n = c.text.trim().toIntOrNull() ?: continue
                val time = cols.firstOrNull { it.col == c.col + 1 && it.col < days.keys.min() }?.let { periodTime.find(it.text) }
                if (n > 0 && time != null) return@mapNotNull r to n
            }
            null
        }.toMap()
        if (periodByRow.isEmpty()) throw ScheduleImportError("找不到带上课时间的节次行。")
        val gridRows = periodByRow.keys.min()..periodByRow.keys.max()
        val records = buildList {
            for (c in cells.filter { it.row > header.key && it.col in days }) {
                val text = c.text.trim()
                if (text.isBlank() || text == "-") continue
                val period = periodByRow[c.row] ?: 0
                val lastPeriod = periodByRow[c.lastRow] ?: 0
                if (c.row !in gridRows && !text.contains('★') && !entry.matches(text)) continue // footer outside the grid
                val pieces = text.split('★').filter { it.isNotBlank() }.ifEmpty { listOf(text) }
                for (piece in pieces) {
                    if (size >= MAX_RECORDS) throw ScheduleImportError("课表记录超过 $MAX_RECORDS 条。")
                    val raw = piece.trim()
                    val matching = entry.matchEntire(raw)
                    val day = days.getValue(c.col)
                    if (matching == null) {
                        add(ScheduleRecord(day = day, from = period, to = lastPeriod, raw = raw, error = "无法解析教务课表单元格"))
                    } else {
                        val (name, termCode, code, teacher, weeks, room) = matching.destructured
                        val rowTerm = "${termCode.take(4)}-${termCode.substring(4, 8)}-${termCode.last()}"
                        val record = checkRecord(name.clean(), code.clean(), teacher.clean(), room.clean(), day, period, lastPeriod,
                            parseWeeks(weeks, same?.totalWeeks ?: MAX_WEEK), raw)
                        add(if (term != null && rowTerm != term) record.copy(weeks = emptyList(),
                            error = listOf(record.error, "该行学期 $rowTerm 与表头不符").filter { it.isNotEmpty() }.joinToString("；")) else record)
                    }
                }
            }
        }
        val inferred = records.maxOfOrNull { it.weeks.lastOrNull() ?: 1 } ?: 1
        val inferredTerms = records.mapNotNull { entry.matchEntire(it.raw)?.groupValues?.get(2) }.distinct()
        if (term == null && inferredTerms.size > 1) throw ScheduleImportError("文件含不同学期，且缺少明确的学期表头。")
        val actualTerm = term ?: inferredTerms.singleOrNull()?.let { "${it.take(4)}-${it.substring(4, 8)}-${it.last()}" }
            ?: throw ScheduleImportError("未能识别学期，请保留教务课表原始表头。")
        val metadata = reference?.takeIf { it.term == actualTerm }
        return review(actualTerm, metadata?.termStart,
            maxOf(metadata?.totalWeeks ?: 1, inferred).coerceAtLeast(TERM_TOTAL_WEEKS), records, true)
    }

    fun parseWeeks(value: String, limit: Int): List<Int> {
        val text = value.clean().replace(" ", "").replace("周", "").replace('、', ',').replace('，', ',')
        if (text.isEmpty()) return emptyList()
        return buildSet {
            for (piece in text.split(',')) {
                val p = weekPart.matchEntire(piece) ?: return emptyList()
                val (a, b, wrapped, bare) = p.destructured
                val from = a.toInt()
                val to = b.toIntOrNull() ?: from
                if (from !in 1..limit || to !in from..limit) return emptyList()
                for (week in from..to) if (when (wrapped.ifEmpty { bare }) { "单" -> week % 2 == 1; "双" -> week % 2 == 0; else -> true }) add(week)
            }
        }.sorted()
    }

    private fun parseRanges(value: JsonElement?, limit: Int): List<Int> {
        val ranges = value as? JsonArray ?: return emptyList()
        return buildSet {
            for (row in ranges) {
                val range = row as? JsonArray ?: return emptyList()
                if (range.size != 2) return emptyList()
                val a = range[0].number()
                val b = range[1].number()
                if (a !in 1..limit || b !in a..limit) return emptyList()
                addAll(a..b)
            }
        }.sorted()
    }

    private fun checkRecord(name: String, code: String, teacher: String, room: String, day: Int, from: Int, to: Int,
                            weeks: List<Int>, raw: String): ScheduleRecord {
        val issues = buildList {
            if (name.isBlank()) add("缺少课程名")
            if (teacher.isBlank()) add("缺少教师")
            if (room.isBlank()) add("缺少教室")
            if (day !in 1..7) add("星期无效")
            if (!isSchoolPeriodRange(from, to)) add(periodIssue)
            if (weeks.isEmpty()) add("周次缺失或无效")
        }
        return ScheduleRecord(name, code, teacher, room, day, from, to, weeks, raw, issues.joinToString("；"))
    }

    private fun review(term: String, date: String?, total: Int, records: List<ScheduleRecord>,
                       mergeSchoolSlots: Boolean): ScheduleReview {
        if (records.size > MAX_RECORDS) throw ScheduleImportError("课表记录超过 $MAX_RECORDS 条。")
        val unique = records.groupBy { if (it.canPlace) it.copy(raw = "") else it }.values.map { copies ->
            copies.first().copy(raw = copies.map { it.raw }.distinct().joinToString("\n"))
        }
        val arranged = if (!mergeSchoolSlots) unique else unique.filterNot { it.canPlace } + unique.filter { it.canPlace }
            .groupBy { it.copy(from = 0, to = 0, raw = "") }.values.flatMap { same ->
                val blocks = mutableListOf<ScheduleRecord>()
                for (record in same.sortedBy { it.from }) {
                    val last = blocks.lastOrNull()
                    if (last != null && record.from == last.to + 1) {
                        blocks[blocks.lastIndex] = last.copy(to = record.to, raw = (last.raw.lines() + record.raw.lines()).distinct().joinToString("\n"))
                    } else blocks.add(record)
                }
                blocks
            }
        val result = withConflicts(arranged)
            .sortedWith(compareBy({ it.day }, { it.from }, { it.name }, { it.code }))
        return ScheduleReview(term, date, total, schoolPeriodDtos(), result, records.size - unique.size)
    }

    /** 旧存档没有节次的时间表；统一成 11 节，越界行只改标注、不丢弃原文。 */
    fun normalizeStored(review: ScheduleReview): ScheduleReview {
        val records = review.records.map { row ->
            // from/to = 0 表示节次行没识别出来，由原有错误说明，不再叠加节次越界。
            if (isSchoolPeriodRange(row.from, row.to) || (row.from == 0 && row.to == 0 && row.error.isNotEmpty())) row
            else {
                val otherIssues = row.error.split("；").filterNot { it.isBlank() || it.startsWith("节次无效") }
                row.copy(error = (otherIssues + periodIssue).joinToString("；"))
            }
        }
        return review.copy(
            totalWeeks = review.totalWeeks.coerceAtLeast(TERM_TOTAL_WEEKS),
            periods = schoolPeriodDtos(),
            records = withConflicts(records),
        )
    }

    private fun withConflicts(arranged: List<ScheduleRecord>): List<ScheduleRecord> {
        // Compare within day+period; count each row once per week, even across several overlapping cells.
        val flagged = List(arranged.size) { sortedSetOf<Int>() }
        val slots = mutableMapOf<Triple<Int, Int, Int>, Int>()
        arranged.forEachIndexed { i, row -> if (row.canPlace) {
            for (week in row.weeks) for (period in row.from..row.to) {
                val first = slots.putIfAbsent(Triple(week, row.day, period), i)
                if (first != null) { flagged[first].add(week); flagged[i].add(week) }
            }
        } }
        return arranged.mapIndexed { i, row -> row.copy(conflictWeeks = flagged[i].toList()) }
    }

    private fun String.clean() = Normalizer.normalize(trim(), Normalizer.Form.NFKC).replace(Regex("\\s+"), " ")
    private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonElement?.number() = text().toIntOrNull() ?: 0
}

/** Match all school periods that overlap the half-open interval [start, end). */
internal fun matchingSections(start: LocalTime, end: LocalTime, periods: List<Pair<LocalTime, LocalTime>>): IntRange? {
    val matches = periods.indices.filter { i -> start < periods[i].second && end > periods[i].first }
    return if (matches.isEmpty()) null else matches.first() + 1..matches.last() + 1
}
