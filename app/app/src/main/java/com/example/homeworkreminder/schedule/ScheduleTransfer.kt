package com.example.homeworkreminder.schedule

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.text.Normalizer

internal val WEEKDAYS = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
internal const val MAX_SCHEDULE_BYTES = 2 * 1024 * 1024
private const val MAX_RECORDS = 2000
private const val MAX_WEEK = 60
private const val MAX_PERIOD = 24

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
    fun exportName(week: Int) = "课表-${term.replace(Regex("[^0-9A-Za-z\\p{L}._-]"), "-").take(48)}-第${week}周.xlsx"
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
    val canPlace get() = name.isNotEmpty() && day in 1..7 && from in 1..MAX_PERIOD && to in from..MAX_PERIOD && weeks.isNotEmpty()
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
        return if (SchoolXls.matches(bytes)) {
            val cells = try { SchoolXls.read(bytes) } catch (_: IllegalArgumentException) {
                throw ScheduleImportError("无法读取该 XLS。请重新下载未加密的教务课表。")
            } catch (_: IndexOutOfBoundsException) {
                throw ScheduleImportError("XLS 结构不完整，请重新下载教务课表。")
            }
            fromCells(cells, reference)
        } else {
            val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
            if (!text.startsWith('{')) throw ScheduleImportError("仅支持教务课表 .xls 或项目格式 .json。")
            fromJson(text)
        }
    }

    fun fromJson(text: String): ScheduleReview {
        val root = try { json.parseToJsonElement(text) as? JsonObject } catch (_: IllegalArgumentException) { null }
            ?: throw ScheduleImportError("JSON 格式不正确。")
        val term = root["term"].text().clean()
        val start = root["termStart"].text()
        val date = if (start.isBlank()) null else runCatching { LocalDate.parse(start) }.getOrElse {
            throw ScheduleImportError("JSON 的开学日期无效，应为 YYYY-MM-DD。")
        }
        val total = root["totalWeeks"].number()
        val courses = root["courses"] as? JsonArray ?: throw ScheduleImportError("JSON 缺少课程列表。")
        if (term.isBlank() || term.length > 80 || total !in 1..MAX_WEEK) throw ScheduleImportError("请检查学期和总周数（1–60）。")
        val periods = (root["periods"] as? JsonArray).orEmpty().mapNotNull {
            val obj = it as? JsonObject ?: return@mapNotNull null
            val n = obj["n"].number()
            if (n in 1..MAX_PERIOD) PeriodDto(n, obj["time"].text().clean()) else null
        }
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
        return review(term, date?.toString(), total, periods, records, mergeSchoolSlots = false)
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
                if (n in 1..MAX_PERIOD && time != null) return@mapNotNull r to PeriodDto(n, "${time.groupValues[1]}–${time.groupValues[2]}")
            }
            null
        }.toMap()
        if (periodByRow.isEmpty()) throw ScheduleImportError("找不到带上课时间的节次行。")
        val gridRows = periodByRow.keys.min()..periodByRow.keys.max()
        val records = buildList {
            for (c in cells.filter { it.row > header.key && it.col in days }) {
                val text = c.text.trim()
                if (text.isBlank() || text == "-") continue
                val period = periodByRow[c.row]?.n ?: 0
                if (c.row !in gridRows && !text.contains('★') && !entry.matches(text)) continue // footer outside the grid
                val pieces = text.split('★').filter { it.isNotBlank() }.ifEmpty { listOf(text) }
                for (piece in pieces) {
                    if (size >= MAX_RECORDS) throw ScheduleImportError("课表记录超过 $MAX_RECORDS 条。")
                    val raw = piece.trim()
                    val matching = entry.matchEntire(raw)
                    val day = days.getValue(c.col)
                    if (matching == null) {
                        add(ScheduleRecord(day = day, from = period, to = period, raw = raw, error = "无法解析教务课表单元格"))
                    } else {
                        val (name, termCode, code, teacher, weeks, room) = matching.destructured
                        val rowTerm = "${termCode.take(4)}-${termCode.substring(4, 8)}-${termCode.last()}"
                        val record = checkRecord(name.clean(), code.clean(), teacher.clean(), room.clean(), day, period, period,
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
        return review(actualTerm, metadata?.termStart, maxOf(metadata?.totalWeeks ?: 1, inferred), periodByRow.values.toList(), records, true)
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
            if (from !in 1..MAX_PERIOD || to !in from..MAX_PERIOD) add("节次无效")
            if (weeks.isEmpty()) add("周次缺失或无效")
        }
        return ScheduleRecord(name, code, teacher, room, day, from, to, weeks, raw, issues.joinToString("；"))
    }

    private fun review(term: String, date: String?, total: Int, periods: List<PeriodDto>, records: List<ScheduleRecord>,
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
        // Compare within day+period; count each row once per week, even across several overlapping cells.
        val flagged = List(arranged.size) { sortedSetOf<Int>() }
        val slots = mutableMapOf<Triple<Int, Int, Int>, Int>()
        arranged.forEachIndexed { i, row -> if (row.canPlace) {
            for (week in row.weeks) for (period in row.from..row.to) {
                val first = slots.putIfAbsent(Triple(week, row.day, period), i)
                if (first != null) { flagged[first].add(week); flagged[i].add(week) }
            }
        } }
        val result = arranged.mapIndexed { i, row -> row.copy(conflictWeeks = flagged[i].toList()) }
            .sortedWith(compareBy({ it.day }, { it.from }, { it.name }, { it.code }))
        return ScheduleReview(term, date, total, periods.distinctBy { it.n }.sortedBy { it.n }, result, records.size - unique.size)
    }

    private fun String.clean() = Normalizer.normalize(trim(), Normalizer.Form.NFKC).replace(Regex("\\s+"), " ")
    private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonElement?.number() = text().toIntOrNull() ?: 0
}
