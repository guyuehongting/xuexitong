package com.example.homeworkreminder.ui

import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.SchoolPeriods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleGridGeometryTest {
    private val slot = 40.dp
    private val count = 11

    @Test fun weekReturnButtonLeavesSpaceForHeadingOnNarrowScreensAndWithLargeText() {
        assertEquals(56.dp, weekReturnButtonWidth(320.dp, 1f))
        assertEquals(0.dp, weekReturnButtonWidth(303.dp, 1f))
        assertEquals(0.dp, weekReturnButtonWidth(360.dp, 1.5f))
        assertEquals(84.dp, weekReturnButtonWidth(408.dp, 1.5f))
    }

    @Test fun rowsKeepRowHeightAndShareGapCoordinates() {
        for (period in 1..count) {
            assertEquals(slot, GridRows.bottom(period, slot, count) - GridRows.top(period, slot, count))
        }
        // 无间距的行首尾相接：1→2→3→4、5→6→7→8、9→10→11
        for (period in listOf(1, 2, 3, 5, 6, 7, 9, 10)) {
            assertEquals(GridRows.bottom(period, slot, count), GridRows.top(period + 1, slot, count))
        }
        // 分组间距只在第 5、9 节前，共两处
        assertEquals(slot * 4 + 4.dp, GridRows.top(5, slot, count))
        assertEquals(slot * 8 + 8.dp, GridRows.top(9, slot, count))
        assertEquals(slot * count + 8.dp, GridRows.bodyHeight(slot, count))
        assertEquals(GridRows.bodyHeight(slot, count), GridRows.bottom(count, slot, count))
    }

    @Test fun cardSpanningOneGapReachesRowBottom() {
        // 4→5：跨一个 4dp 间距，高度含间距，底边与第 5 节行底一致
        assertEquals(slot * 3, GridRows.top(4, slot, count))
        assertEquals(GridRows.bottom(5, slot, count), GridRows.top(4, slot, count) + GridRows.height(4, 5, slot, count))
        assertEquals(slot * 2 + 4.dp, GridRows.height(4, 5, slot, count))
        // 8→9：跨一个 4dp 间距
        assertEquals(GridRows.bottom(9, slot, count), GridRows.top(8, slot, count) + GridRows.height(8, 9, slot, count))
        assertEquals(slot * 2 + 4.dp, GridRows.height(8, 9, slot, count))
    }

    @Test fun cardSpanningTwoGapsReachesRowBottom() {
        // 4→9：跨两个间距，高度含 8dp
        assertEquals(slot * 6 + 8.dp, GridRows.height(4, 9, slot, count))
        assertEquals(GridRows.bottom(9, slot, count), GridRows.top(4, slot, count) + GridRows.height(4, 9, slot, count))
        // 4→11：一直到底，卡片底边等于整列可绘制高度
        assertEquals(GridRows.bodyHeight(slot, count), GridRows.top(4, slot, count) + GridRows.height(4, count, slot, count))
    }

    @Test fun cardWithoutGapIsUnchanged() {
        assertEquals(slot, GridRows.height(1, 1, slot, count))
        assertEquals(slot * 4, GridRows.height(1, 4, slot, count))
        assertEquals(slot * 3, GridRows.height(6, 8, slot, count))
        // 不越出列底：任何卡片的底边都不超过整列高度
        for (from in 1..count) for (to in from..count) {
            val bottom = GridRows.top(from, slot, count) + GridRows.height(from, to, slot, count)
            assertTrue(bottom <= GridRows.bodyHeight(slot, count))
        }
    }

    @Test fun everyPeriodShowsFullStartAndEndTime() {
        // 时间轴取消节次序号后，11 节都要有完整的开始与结束时间（各 5 个字符，不留省略）
        for (period in 1..count) {
            val (start, end) = timeLines(period)
            assertEquals(5, start.length)
            assertEquals(5, end.length)
            assertEquals(SchoolPeriods.start(period).toString(), start)
            assertEquals(SchoolPeriods.end(period).toString(), end)
        }
        assertEquals("08:30" to "09:15", timeLines(1))
        assertEquals("18:40" to "19:25", timeLines(9))
        assertEquals("20:20" to "21:05", timeLines(11))
        // 两行时间按实测宽度占轴：默认 10% 不够时按需加宽，不裁切
        assertEquals(44.dp, timeAxisWidth(320.dp, 44.dp))
    }

    @Test fun timeAxisKeepsDefaultThenGrowsForMeasuredText() {
        // 默认规则：10% 且不超过 52dp
        assertEquals(32.dp, timeAxisWidth(320.dp, 24.dp))
        assertEquals(52.dp, timeAxisWidth(800.dp, 24.dp))
        // 实测更宽时按实测加宽，避免 “16:05” 末位裁切
        assertEquals(44.dp, timeAxisWidth(320.dp, 44.dp))
        // 极端实测也留下七列各 34dp，不横向滚动
        assertEquals(82.dp, timeAxisWidth(320.dp, 200.dp))
    }

    @Test fun widthsFollowMeasuredTextAndNeverExceedAvailable() {
        // 等宽需求 → 七列均分
        assertEquals(List(7) { 320f / 7 }, allocateWidths(320f, List(7) { 20f }))
        // 周一日期更长 → 按其需要取宽，余量在其余六列均分
        val widths = allocateWidths(320f, listOf(60f, 20f, 20f, 20f, 20f, 20f, 20f))
        assertEquals(60f, widths[0], 0.01f)
        assertEquals((320f - 60f) / 6, widths[1], 0.01f)
        assertEquals(320f, widths.sum(), 0.01f)
        // 需求总和超过可用宽度 → 退回等分，不横向溢出
        val tight = allocateWidths(320f, List(7) { 100f })
        assertEquals(List(7) { 320f / 7 }, tight)
        assertEquals(320f, tight.sum(), 0.01f)
    }

    @Test fun compactRuleMatchesBaseline() {
        // 360dp / 1.1×：七列 46dp，常规字号
        assertFalse(isCompact(360.dp, 36.dp, 1.1f))
        // 320dp / 1.5×：紧凑字号
        assertTrue(isCompact(320.dp, 32.dp, 1.5f))
    }

    @Test fun headerDateRuleOnlyDropsMonthForLargeFont() {
        assertTrue(showsMonth(24, 1, 1.1f))
        assertTrue(showsMonth(23, 0, 1.5f))
        assertTrue(showsMonth(1, 3, 1.5f))
        assertFalse(showsMonth(24, 1, 1.5f))
    }

    @Test fun rowSlotFitsAllElevenRowsAtLargeFont() {
        // 320dp / 1.5×：视口约 550dp，实测文字下限 44dp 时 11 节同屏
        val slotLarge = rowSlot(550.dp, 49.5.dp, 11, 44.dp)
        assertTrue((slotLarge * 11 + 8.dp).value <= (550.dp - 49.5.dp).value + 0.001f)
        assertTrue(slotLarge >= 44.dp)
        // 360dp / 1.1×：仍按视口均分，保持原行高
        assertEquals(48.dp, rowSlot(572.3.dp, 36.3.dp, 11, 33.dp))
        // 视口极小时不低于实测下限，交给纵向滚动
        assertEquals(48.dp, rowSlot(200.dp, 49.5.dp, 11, 48.dp))
    }

    // ---- 合并大卡 ----

    private fun course(
        name: String = "大学物理A(2)", room: String = "7202", teacher: String = "李明",
        title: Int? = null, roomSize: Int? = null,
    ) = CellKey(name, room, teacher, title, roomSize)

    private fun runs(merged: Boolean = true, cells: Map<Int, List<CellKey>>): List<Pair<Int, Int>> {
        val runs = if (merged) mergeCells(count) { cells[it].orEmpty() } else splitCells(count) { cells[it].orEmpty() }
        return runs.map { it.from to it.to }
    }

    @Test fun mergesAdjacentSameCourseIntoOneBigCard() {
        val physics = course()
        // 1–4 节连上（4 节）、6–8 节连上（3 节）：各并成一张卡，顶底仍按行坐标
        val cells = (1..4).associateWith { listOf(physics) } + (6..8).associateWith { listOf(physics) }
        assertEquals(listOf(1 to 4, 6 to 8), runs(cells = cells))
        assertEquals(slot * 4, GridRows.height(1, 4, slot, count))
        assertEquals(slot * 3, GridRows.height(6, 8, slot, count))
    }

    @Test fun mergedCardCrossesGroupGapsCorrectly() {
        val physics = course()
        // 4→5、8→9 各跨一个 4dp 间距
        val short = mapOf(4 to listOf(physics), 5 to listOf(physics), 8 to listOf(physics), 9 to listOf(physics))
        assertEquals(listOf(4 to 5, 8 to 9), runs(cells = short))
        assertEquals(slot * 2 + 4.dp, GridRows.height(4, 5, slot, count))
        assertEquals(slot * 2 + 4.dp, GridRows.height(8, 9, slot, count))
        // 4–9 跨两个间距合成一张，底边与第 9 节行底一致
        val span = (4..9).associateWith { listOf(physics) }
        val merged = mergeCells(count) { span[it].orEmpty() }.single()
        assertEquals(4 to 9, merged.from to merged.to)
        assertEquals(
            GridRows.bottom(9, slot, count),
            GridRows.top(merged.from, slot, count) + GridRows.height(merged.from, merged.to, slot, count),
        )
    }

    @Test fun blankPeriodsBreakTheMerge() {
        val physics = course()
        // 第 3 节空 → 1–2 与 4–5 各自成卡
        val cells = mapOf(1 to listOf(physics), 2 to listOf(physics), 4 to listOf(physics), 5 to listOf(physics))
        assertEquals(listOf(1 to 2, 4 to 5), runs(cells = cells))
    }

    @Test fun differentSizesBreakTheMerge() {
        val normal = course()
        val bigger = course(title = 14)
        val cells = mapOf(1 to listOf(normal), 2 to listOf(normal), 3 to listOf(bigger), 4 to listOf(bigger))
        assertEquals(listOf(1 to 2, 3 to 4), runs(cells = cells))
    }

    @Test fun doesNotMergeRealOverlaps() {
        val physics = course()
        val math = course(name = "高等数学A(1)", room = "M409", teacher = "王芳")
        val cells = mapOf(
            1 to listOf(physics), 2 to listOf(physics),
            3 to listOf(physics, math), 4 to listOf(physics, math),
            5 to listOf(physics),
        )
        val merged = mergeCells(count) { cells[it].orEmpty() }
        assertEquals(listOf(1 to 2, 3 to 3, 4 to 4, 5 to 5), merged.map { it.from to it.to })
        assertFalse(merged[0].conflict)
        assertTrue(merged[1].conflict)
        assertEquals(2, merged[1].keys.size)
        assertTrue(merged[2].conflict)
        assertFalse(merged[3].conflict)
    }

    @Test fun differentRoomOrTeacherIsNotMerged() {
        val a = course()
        val otherRoom = course(room = "M409")
        val otherTeacher = course(teacher = "王芳")
        assertEquals(listOf(1 to 1, 2 to 2), runs(cells = mapOf(1 to listOf(a), 2 to listOf(otherRoom))))
        assertEquals(listOf(1 to 1, 2 to 2), runs(cells = mapOf(1 to listOf(a), 2 to listOf(otherTeacher))))
    }

    @Test fun editModeKeepsEveryPeriodSeparate() {
        val physics = course()
        val cells = mapOf(1 to listOf(physics), 2 to listOf(physics), 3 to listOf(physics), 5 to listOf(physics))
        // 编辑模式不合并，每格独立成块（空格由界面另给可点区域）
        assertEquals(listOf(1 to 1, 2 to 2, 3 to 3, 5 to 5), runs(merged = false, cells = cells))
    }

    // ---- 卡内文字自适应 ----

    @Test fun fitCellTextKeepsTitleThenShrinksRoom() {
        // 课名 20px 固定；地点 10sp→30px、9sp→27px、8sp→24px；可用 48px
        val fit = fitCellText(
            available = 48f, gap = 2f,
            titleSizes = listOf(10f, 9f, 8f), roomSizes = listOf(10f, 9f, 8f),
            titleHeight = { 20f }, roomHeight = { it * 3f },
        )
        assertEquals(10f, fit.titleSizeSp)
        assertEquals(8f, fit.roomSizeSp)
        assertTrue(fit.fits)
    }

    @Test fun fitCellTextHonoursSingleCellOverride() {
        // 单格字号覆盖时课名尺寸固定（14sp），地点继续缩小让位
        val fit = fitCellText(
            available = 64f, gap = 2f,
            titleSizes = listOf(14f), roomSizes = listOf(10f, 8f),
            titleHeight = { it * 2f }, roomHeight = { it * 4f },
        )
        assertEquals(14f, fit.titleSizeSp)
        assertEquals(8f, fit.roomSizeSp)
        assertTrue(fit.fits)
    }

    @Test fun fitCellTextReportsWhenEvenSmallestSizeOverflows() {
        // 卡太矮、地点太长：退回最小字号并标记 fits=false，界面改用可滚动路径而不是省略
        val fit = fitCellText(
            available = 10f, gap = 2f,
            titleSizes = listOf(10f, 9f, 8f), roomSizes = listOf(10f, 9f, 8f),
            titleHeight = { it * 2f }, roomHeight = { it * 4f },
        )
        assertEquals(8f, fit.titleSizeSp)
        assertEquals(8f, fit.roomSizeSp)
        assertFalse(fit.fits)
    }

    @Test fun gridTextScaleStepsByTenPercentAndClamps() {
        assertEquals(1.1f, nextGridTextScale(1f, 0.1f))
        assertEquals(1f, nextGridTextScale(1.1f, -0.1f))
        // 下限 80%、上限 150%，到边界后不再变化
        assertEquals(0.8f, nextGridTextScale(0.8f, -0.1f))
        assertEquals(0.8f, nextGridTextScale(0.85f, -0.1f))
        assertEquals(1.5f, nextGridTextScale(1.5f, 0.1f))
        assertEquals(1.5f, nextGridTextScale(1.46f, 0.1f))
        // 浮点误差不会产生 1.2000001 之类显示值
        assertEquals(1.2f, nextGridTextScale(1.1f, 0.1f))
        assertEquals(1.3f, nextGridTextScale(1.2f, 0.1f))
    }
}
