package com.example.homeworkreminder.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.SchoolPeriods
import kotlin.math.roundToInt

/**
 * 网格行几何：节高、分组间距、课程块顶底都从同一处推导，
 * 跨一个或两个分组间距的课程块都与网格行边界对齐（此前跨间距的卡片少 4dp）。
 */
internal object GridRows {
    /** 第 5 节（上午→下午）与第 9 节（下午→晚上）前的分组间距。 */
    val separator: Dp = 4.dp

    /** [period] 行之前累计的分组间距。 */
    fun gapBefore(period: Int, count: Int): Dp = when (period) {
        in 5..8 -> separator
        in 9..count -> separator * 2
        else -> 0.dp
    }

    /** 行（及其课程块）顶边纵坐标。 */
    fun top(period: Int, slot: Dp, count: Int): Dp = slot * (period - 1) + gapBefore(period, count)

    /** 行（及其课程块）底边纵坐标。行高始终为 [slot]，不含间距。 */
    fun bottom(period: Int, slot: Dp, count: Int): Dp = top(period, slot, count) + slot

    /** 从第 [from] 节到第 [to] 节的课程块高度：跨过的分组间距计入，行高本身不变。 */
    fun height(from: Int, to: Int, slot: Dp, count: Int): Dp = bottom(to, slot, count) - top(from, slot, count)

    /** 整列可绘制高度（含两处分组间距），与 [bottom] 的末节底边一致。 */
    fun bodyHeight(slot: Dp, count: Int): Dp = slot * count + separator * 2
}

/**
 * 时间轴宽度：默认取可用宽度的 10%，上限 52dp；只有实测文字更宽时才加宽，
 * 且给七列各留 [minDayColumn] 的最小宽度、整体不超过可用宽度的 30%。
 */
internal fun timeAxisWidth(available: Dp, measured: Dp, minDayColumn: Dp = 34.dp): Dp {
    val default = (available * 0.10f).coerceAtMost(52.dp)
    val cap = maxOf(default, minOf(available * 0.30f, available - minDayColumn * 7))
    return measured.coerceIn(default, cap)
}

/** 窄列或大字号时用紧凑排版：9sp 课程文字。 */
internal fun isCompact(available: Dp, axis: Dp, fontScale: Float): Boolean =
    (available - axis) / 7 < 44.dp || fontScale >= 1.25f

/** 时间轴每节显示的两行文字：开始、结束。全部 11 节都完整显示，不再按节次奇偶筛选。 */
internal fun timeLines(period: Int): Pair<String, String> =
    SchoolPeriods.start(period).toString() to SchoolPeriods.end(period).toString()

/** 表头日期是否带月份：仅常用字号，或周一、每月 1 日显示。 */
internal fun showsMonth(dayOfMonth: Int, column: Int, fontScale: Float): Boolean =
    fontScale < 1.3f || column == 0 || dayOfMonth == 1

/**
 * 格内字号一键调整：每档 10%，限制在 80%–150%。
 * 只改倍率，具体每格再按卡片高度自适应，放不下时卡片内可滚动。
 */
internal fun nextGridTextScale(current: Float, delta: Float): Float =
    (((current + delta) * 10f).roundToInt()).coerceIn(8, 15) / 10f

/**
 * 节高：按视口高度均分，尽量让 11 节同屏；不小于实测文字所需高度，最多 64dp。
 * 超出视口时表体纵向滚动，此时 [minSlot] 保证文字不被压扁。
 */
internal fun rowSlot(availableHeight: Dp, header: Dp, count: Int, minSlot: Dp): Dp {
    val fit = (availableHeight - header - 8.dp) / count
    return fit.coerceIn(minSlot, maxOf(64.dp, minSlot))
}

/**
 * 把 [total] 宽度分给各列：先等分，实测文字更宽的列按需取用，余量在其余列再均分。
 * 返回与 [needs] 等长的列表，总和等于 [total]；需求全部超出时退回等分，保证不横向滚动。
 */
internal fun allocateWidths(total: Float, needs: List<Float>): List<Float> {
    if (needs.isEmpty()) return emptyList()
    val result = MutableList(needs.size) { 0f }
    val open = needs.indices.toMutableList()
    var remaining = total
    while (open.isNotEmpty()) {
        val share = remaining / open.size
        val demanding = open.filter { needs[it] > share }
        if (demanding.isEmpty() || demanding.size == open.size) {
            open.forEach { result[it] = share }
            break
        }
        demanding.forEach { result[it] = needs[it]; remaining -= needs[it] }
        open.removeAll(demanding)
    }
    return result
}

/**
 * 一格的“内容签名”：课名、教室、教师与两个字号都相同，才算可以相邻合并的同一张卡。
 * 字号算进签名，保证“字号一致”才合并；真正重叠的两门课签名不同，不会被并成一块。
 */
internal data class CellKey(
    val name: String,
    val room: String,
    val teacher: String,
    val titleSizeSp: Int? = null,
    val roomSizeSp: Int? = null,
)

/** 一列里合并出的一张卡：[from]–[to] 节；[keys] 多于一个表示这几节是重叠冲突。 */
internal data class CellRun(val from: Int, val to: Int, val keys: List<CellKey>) {
    val conflict: Boolean get() = keys.size > 1
}

/**
 * 浏览模式合并：节次相邻、内容签名相同（含字号）的格子并成一张大卡，
 * 至少 3、4 节甚至跨上午/下午的长课都只画一张卡，顶底仍由 [GridRows] 推导，跨 4dp 分隔正确。
 * 空格断开合并；同一格有 2 门及以上不同课程的节签名不同，单独成块，不会被误合并。
 */
internal fun mergeCells(count: Int, cellAt: (period: Int) -> List<CellKey>): List<CellRun> {
    val runs = mutableListOf<CellRun>()
    var previous: CellRun? = null
    for (period in 1..count) {
        val keys = cellAt(period)
        if (keys.isEmpty()) {
            previous = null
            continue
        }
        val last = previous
        if (keys.size == 1 && last != null && last.to == period - 1 && last.keys == keys) {
            val merged = last.copy(to = period)
            runs[runs.lastIndex] = merged
            previous = merged
            continue
        }
        val run = CellRun(period, period, keys)
        runs += run
        previous = run
    }
    return runs
}

/** 编辑模式：每一格独立成块，不做任何合并（空格由调用方另外提供可点击区域）。 */
internal fun splitCells(count: Int, cellAt: (period: Int) -> List<CellKey>): List<CellRun> =
    (1..count).mapNotNull { period ->
        cellAt(period).takeIf { it.isNotEmpty() }?.let { CellRun(period, period, it) }
    }

/** 卡内文字排布结果；[fits] 为 false 表示最小字号仍放不下，需要可滚动的兜底路径。 */
internal data class CellFit(val titleSizeSp: Float, val roomSizeSp: Float, val fits: Boolean)

/**
 * 在卡片高度内排“课名 + 地点”：由大到小尝试字号，课名优先保持较大，地点靠缩小让位，
 * 都放不下时退回最小字号并报告 fits=false（调用方给地点留可滚动路径，绝不省略文字）。
 */
internal fun fitCellText(
    available: Float,
    gap: Float,
    titleSizes: List<Float>,
    roomSizes: List<Float>,
    titleHeight: (Float) -> Float,
    roomHeight: (Float) -> Float,
): CellFit {
    for (title in titleSizes) {
        for (room in roomSizes) {
            if (titleHeight(title) + gap + roomHeight(room) <= available) return CellFit(title, room, true)
        }
    }
    return CellFit(titleSizes.last(), roomSizes.last(), false)
}
