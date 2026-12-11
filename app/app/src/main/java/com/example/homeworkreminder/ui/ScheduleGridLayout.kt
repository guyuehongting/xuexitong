package com.example.homeworkreminder.ui

import com.example.homeworkreminder.schedule.ScheduleRecord

/**
 * 课表网格的布局预计算。
 *
 * 原先这些分组/覆盖计算写在 `ScheduleGrid` 的组合期里：每列都重新 `active.filter`、
 * 每节都重新 `records.filter`，一周切过去要跑 77 次线性扫描外加几十次列表分配，
 * 切周掉帧主要来自这里。抽成纯函数后既能在组合期用 remember 缓存，
 * 也能在 JVM 单元测试里直接验证，不必起 UI。
 */

/** 节次范围过滤：与网格里 `it.from in 1..count && it.to in it.from..count` 的判定保持一致。 */
private fun ScheduleRecord.fitsRange(count: Int): Boolean =
    from in 1..count && to in from..count

/**
 * 按星期分组并按起始节排序，一次性算完，替代每列各自的 filter + sortedBy。
 *
 * [day] 越界的记录（0 或 8 以上）直接丢弃：网格只有 7 列，画不出来。
 * 不在 [1, count] 区间内的节次同样丢弃，避免绘制时算出负高度。
 */
internal fun dayRecordIndex(records: List<ScheduleRecord>, count: Int): Map<Int, List<ScheduleRecord>> =
    records.asSequence()
        .filter { it.day in 1..7 && it.fitsRange(count) }
        .groupBy { it.day }
        .mapValues { (_, dayRecords) -> dayRecords.sortedBy { it.from } }

/**
 * 单天内每节被哪些课覆盖：跨节课程会出现在它覆盖的每一节里。
 *
 * 返回 1..[count] 的稀疏映射——没有课的节不出现在 key 里，
 * 调用方用 `occupancy[period].orEmpty()` 读取即可。
 */
internal fun cellOccupancy(dayRecords: List<ScheduleRecord>, count: Int): Map<Int, List<ScheduleRecord>> =
    buildMap {
        for (record in dayRecords) {
            if (!record.fitsRange(count)) continue
            for (period in record.from..record.to) {
                put(period, get(period).orEmpty() + record)
            }
        }
    }
