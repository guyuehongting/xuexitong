package com.example.homeworkreminder.schedule

import android.content.Context
import com.example.homeworkreminder.widget.WidgetRefresh
import java.time.LocalTime

/**
 * 作息时间的本地存档：`08:30-09:15;09:20-10:05;…`，一节一段。
 * 读到半截或节数对不上时整份丢弃，退回学校默认，不让一个坏值影响整个课表。
 */
internal object PeriodTimesStore {
    private const val PREFS = "schedule-period-times"
    private const val KEY = "times"
    private val clock = Regex("^([01]\\d|2[0-3]):([0-5]\\d)$")

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 没存过、或存的内容不完整时返回 null，调用方据此保持默认。 */
    fun load(context: Context): List<Pair<LocalTime, LocalTime>>? =
        prefs(context).getString(KEY, null)?.let(::parse)

    fun save(context: Context, rows: List<Pair<LocalTime, LocalTime>>?) {
        val editor = prefs(context).edit()
        if (rows == null) editor.remove(KEY) else editor.putString(KEY, encode(rows))
        editor.apply()
        WidgetRefresh.schedule(context)
    }

    internal fun parse(raw: String): List<Pair<LocalTime, LocalTime>>? {
        val rows = raw.split(';').map { part ->
            val bounds = part.split('-')
            if (bounds.size != 2) return null
            val from = toTime(bounds[0]) ?: return null
            val to = toTime(bounds[1]) ?: return null
            if (!from.isBefore(to)) return null
            from to to
        }
        return rows.takeIf { it.size == SchoolPeriods.count }
    }

    internal fun encode(rows: List<Pair<LocalTime, LocalTime>>): String =
        rows.joinToString(";") { "${it.first.hhmm()}-${it.second.hhmm()}" }

    private fun toTime(text: String): LocalTime? {
        val match = clock.matchEntire(text) ?: return null
        val (hour, minute) = match.destructured
        return LocalTime.of(hour.toInt(), minute.toInt())
    }
}
