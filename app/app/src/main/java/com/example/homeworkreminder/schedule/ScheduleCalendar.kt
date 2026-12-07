package com.example.homeworkreminder.schedule

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.TemporalAdjusters.previousOrSame
import java.util.Locale

internal object ScheduleCalendar {
    private val dateTime = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)
    private val weekdays = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    private val folding = Regex("(?:\\r\\n|\\n|\\r)[ \\t]")
    private val parameters = Regex(";([^;=]+)=(?:\"([^\"]*)\"|([^;]*))")
    private val textEscape = Regex("""\\([nN,;\\])""")
    private val exceptions = setOf("EXDATE", "RDATE", "RECURRENCE-ID")
    private val eventKeys = exceptions + setOf("SUMMARY", "DTSTART", "DTEND", "RRULE", "LOCATION")
    private val ruleKeys = setOf("FREQ", "BYDAY", "COUNT", "UNTIL", "INTERVAL", "WKST")

    fun read(text: String, localZone: ZoneId = ZoneId.systemDefault()): List<ScheduleRecord> {
        val events = readEvents(text)
        val firstDay = events.minOfOrNull { it.displayTime(it.start, localZone).toLocalDate() }
            ?: invalid("没有可导入的有时段事件")
        // The earliest timed event's Monday supplies provisional week numbers. Calibration sets the stored date.
        val monday = firstDay.with(previousOrSame(DayOfWeek.MONDAY))
        val endOfTerm = monday.plusWeeks(MAX_WEEK.toLong())
        val defaultEnd = monday.plusWeeks(TERM_TOTAL_WEEKS.toLong())
        val periods = SchoolPeriods.current()
        return buildList {
            for (event in events) {
                val weeksBySlot = linkedMapOf<Pair<Int, IntRange>, MutableSet<Int>>()
                val firstDate = event.displayTime(event.start, localZone).toLocalDate()
                if (!firstDate.isBefore(endOfTerm)) invalid("事件周次超过 $MAX_WEEK 周")
                val unboundedEnd = maxOf(defaultEnd, firstDate.with(previousOrSame(DayOfWeek.MONDAY)).plusWeeks(1))
                for (occurrence in occurrences(event)) {
                    val start = event.displayTime(occurrence, localZone)
                    val date = start.toLocalDate()
                    if (event.rule?.isUnbounded == true && !date.isBefore(unboundedEnd)) break
                    if (!date.isBefore(endOfTerm)) invalid("事件周次超过 $MAX_WEEK 周")
                    val end = event.displayTime(occurrence.plus(event.duration), localZone)
                    if (date != end.toLocalDate() || start.toLocalTime() >= end.toLocalTime()) {
                        invalid("「${event.name}」的起止时间须在同一天且按顺序排列")
                    }
                    val sections = matchingSections(start.toLocalTime(), end.toLocalTime(), periods)
                        ?: invalid("「${event.name}」的时间与作息节次不重叠")
                    val weeks = weeksBySlot.getOrPut(date.dayOfWeek.value to sections) { sortedSetOf() }
                    weeks.add(WeekCalculator.weekOf(monday, date))
                }
                for ((slot, weeks) in weeksBySlot) {
                    if (size >= MAX_RECORDS) throw ScheduleImportError("课表记录超过 $MAX_RECORDS 条。")
                    val (day, sections) = slot
                    add(ScheduleRecord(name = event.name, room = event.room, day = day, from = sections.first,
                        to = sections.last, weeks = weeks.toList(), raw = event.raw))
                }
            }
        }
    }

    private data class Property(val value: String, val params: Map<String, String>, val raw: String)

    private data class Event(
        val name: String, val room: String, val start: ZonedDateTime, val duration: Duration,
        val floating: Boolean, val rule: Rule?, val raw: String,
    ) {
        // Floating values keep their wall time. UTC and IANA TZID recur in their source zones,
        // then convert to the device zone before week/day/period placement. Embedded VTIMEZONE is ignored.
        fun displayTime(time: ZonedDateTime, localZone: ZoneId): LocalDateTime =
            (if (floating) time else time.withZoneSameInstant(localZone)).toLocalDateTime()
    }

    private data class Rule(
        val count: Int?, val until: ZonedDateTime?, val interval: Long, val weekStart: DayOfWeek, val offsets: List<Long>,
    ) {
        val isUnbounded get() = count == null && until == null
    }

    private fun readEvents(text: String): List<Event> = buildList {
        val components = mutableListOf<String>()
        val props = linkedMapOf<String, Property>()
        var eventCount = 0
        var closed = false
        for (line in text.replace(folding, "").lineSequence()) {
            if (line.isBlank()) continue
            val name = line.substringBefore(':').substringBefore(';').uppercase(Locale.ROOT)
            when (name) {
                "BEGIN" -> {
                    val component = line.substringAfter(':', "").trim().uppercase(Locale.ROOT)
                    if (component.isEmpty() || components.size >= 64 ||
                        (components.isEmpty() && (closed || component != "VCALENDAR"))
                    ) invalid("日历结构无效")
                    if (components.size == 1 && component == "VEVENT") {
                        if (++eventCount > MAX_RECORDS) throw ScheduleImportError("课表记录超过 $MAX_RECORDS 条。")
                        props.clear()
                    }
                    components.add(component)
                }
                "END" -> {
                    val component = line.substringAfter(':', "").trim().uppercase(Locale.ROOT)
                    if (components.lastOrNull() != component) invalid("日历组件未正确闭合")
                    if (component == "VEVENT" && components.size == 2) parseEvent(props)?.let(::add)
                    components.removeAt(components.lastIndex)
                    if (components.isEmpty()) closed = true
                }
                else -> {
                    if (components.isEmpty()) invalid("日历结构无效")
                    // Only direct VEVENT properties count. VALARM and other nested components are ignored.
                    if (components.size == 2 && components.last() == "VEVENT" && name in eventKeys) {
                        if (props.put(name, property(line)) != null) invalid("事件中 $name 重复")
                    }
                }
            }
        }
        if (!closed || components.isNotEmpty()) invalid("日历组件未正确闭合")
    }

    private fun property(line: String): Property {
        var quoted = false
        val separator = line.indexOfFirst { char ->
            if (char == '"') quoted = !quoted
            char == ':' && !quoted
        }
        if (separator < 0) invalid("事件字段格式无效")
        val params = parameters.findAll(line.substring(0, separator)).associate { match ->
            match.groupValues[1].uppercase(Locale.ROOT) to (match.groups[2]?.value ?: match.groupValues[3])
        }
        return Property(line.substring(separator + 1), params, line)
    }

    private fun parseEvent(props: Map<String, Property>): Event? {
        val startProp = props["DTSTART"] ?: invalid("事件缺少 DTSTART")
        // All-day events do not occupy timetable periods, even if they recur.
        if (startProp.params["VALUE"].equals("DATE", true) || startProp.value.length == 8) {
            parseDate(startProp.value, "DTSTART")
            return null
        }
        val name = props["SUMMARY"]?.value?.unescape()?.trim().orEmpty().ifEmpty { invalid("事件缺少 SUMMARY 课程名") }
        if (props.keys.any { it in exceptions }) invalid("「$name」含暂不支持的重复例外")
        val endProp = props["DTEND"] ?: invalid("「$name」缺少 DTEND")
        val start = parseTime(startProp, "DTSTART")
        val end = parseTime(endProp, "DTEND")
        val floating = startProp.isFloating()
        if (floating != endProp.isFloating()) invalid("「$name」的起止时间须使用兼容的时区")
        val duration = Duration.between(start, end)
        if (duration.isNegative || duration.isZero) invalid("「$name」的结束时间须晚于开始时间")
        val rule = props["RRULE"]?.let { parseRule(it.value, start) }
        return Event(name, props["LOCATION"]?.value?.unescape()?.trim().orEmpty(), start, duration, floating, rule,
            props.values.joinToString("\n") { it.raw })
    }

    private fun Property.isFloating() = "TZID" !in params && !value.endsWith('Z', ignoreCase = true)

    private fun parseTime(property: Property, field: String, defaultZone: ZoneId = ZoneOffset.UTC): ZonedDateTime {
        val value = property.value.uppercase(Locale.ROOT)
        val tzid = property.params["TZID"]
        if (value.endsWith('Z') && tzid != null) invalid("$field 同时指定了 UTC 和 TZID")
        val zone = when {
            value.endsWith('Z') -> ZoneOffset.UTC
            tzid != null -> try { ZoneId.of(tzid) } catch (_: DateTimeException) { invalid("$field 的时区 $tzid 无法识别") }
            else -> defaultZone
        }
        return try { LocalDateTime.parse(value.removeSuffix("Z"), dateTime).atZone(zone) }
            catch (_: DateTimeException) { invalid("$field 日期或时间无效") }
    }

    private fun parseDate(value: String, field: String): LocalDate =
        try { LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE) }
        catch (_: DateTimeException) { invalid("$field 日期无效") }

    private fun parseRule(value: String, start: ZonedDateTime): Rule {
        val fields = mutableMapOf<String, String>()
        for (part in value.uppercase(Locale.ROOT).split(';')) {
            val key = part.substringBefore('=')
            val data = part.substringAfter('=', "")
            if (data.isEmpty() || fields.put(key, data) != null) invalid("RRULE 格式无效")
        }
        if (fields["FREQ"] != "WEEKLY" || fields.keys.any { it !in ruleKeys }) {
            invalid("RRULE 仅支持按周重复（WEEKLY）")
        }
        fun positive(key: String) = fields[key]?.let { it.toIntOrNull()?.takeIf { n -> n > 0 } ?: invalid("RRULE 的 $key 无效") }
        fun weekday(code: String): DayOfWeek {
            val index = weekdays.indexOf(code)
            if (index < 0) invalid("RRULE 的星期值 $code 无效")
            return DayOfWeek.of(index + 1)
        }
        val count = positive("COUNT")
        val until = fields["UNTIL"]?.let {
            if (it.length == 8) parseDate(it, "UNTIL").atTime(23, 59, 59).atZone(start.zone)
            else parseTime(Property(it, emptyMap(), ""), "UNTIL", start.zone)
        }
        if (count != null && until != null) invalid("RRULE 不能同时使用 COUNT 和 UNTIL")
        if (until != null && until.isBefore(start)) invalid("RRULE 的 UNTIL 早于 DTSTART")
        val weekStart = fields["WKST"]?.let(::weekday) ?: DayOfWeek.MONDAY
        val days = fields["BYDAY"]?.split(',')?.map(::weekday) ?: listOf(start.dayOfWeek)
        val offsets = days.map { ((it.value - weekStart.value + 7) % 7).toLong() }.distinct().sorted()
        return Rule(count, until, positive("INTERVAL")?.toLong() ?: 1L, weekStart, offsets)
    }

    private fun occurrences(event: Event): Sequence<ZonedDateTime> = sequence {
        val start = event.start
        yield(start)
        val rule = event.rule ?: return@sequence
        var count = 1
        var week = start.toLocalDate().with(previousOrSame(rule.weekStart))
        while (count != rule.count) {
            for (offset in rule.offsets) {
                val next = week.plusDays(offset).atTime(start.toLocalTime()).atZone(start.zone)
                if (!next.isAfter(start)) continue
                if (rule.until != null && next.isAfter(rule.until)) return@sequence
                yield(next)
                if (++count == rule.count) return@sequence
            }
            week = week.plusWeeks(rule.interval)
        }
    }

    private fun String.unescape() = textEscape.replace(this) { match ->
        when (val char = match.groupValues[1]) { "n", "N" -> "\n"; else -> char }
    }

    private fun invalid(issue: String): Nothing = throw ScheduleImportError("ICS：$issue。")
}
