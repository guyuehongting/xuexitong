package com.example.homeworkreminder.ui

import androidx.compose.runtime.saveable.SaverScope
import com.example.homeworkreminder.schedule.ScheduleImport
import com.example.homeworkreminder.schedule.ScheduleRecord
import com.example.homeworkreminder.schedule.ScheduleReview
import com.example.homeworkreminder.schedule.WeeklyCellEdit
import com.example.homeworkreminder.schedule.WeeklyEdits
import com.example.homeworkreminder.schedule.withWeekEdits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeekEditDraftTest {
    /** 周一 1–2 课，周三 10–11 课（末节），其余周为空周。 */
    private val review: ScheduleReview = ScheduleImport.fromJson(
        """{
            "term":"2030-2031-1","termStart":"2030-09-02","totalWeeks":4,
            "courses":[
                {"name":"高数","teacher":"张老师","blocks":[{"day":1,"from":1,"to":2,"weeks":[[1,1]],"room":"A101"}]},
                {"name":"体育","teacher":"李老师","blocks":[{"day":3,"from":10,"to":11,"weeks":[[1,1]],"room":"操场"}]}
            ]
        }""".trimIndent(),
    )
    private val week1 = review.inWeek(1)

    @Test fun prefillPrefersSavedEditThenCourse() {
        val saved = WeeklyCellEdit(1, 1, "自习", "图书馆", "", 10, null)
        val fromEdit = WeekEditDraft.prefill(listOf(saved), week1, 1, 1)
        assertEquals(CellDraft("自习", "图书馆", "", 10, null), fromEdit.draft)
        assertTrue(fromEdit.fromSavedEdit)

        val fromCourse = WeekEditDraft.prefill(listOf(saved), week1, 1, 2)
        assertEquals(CellDraft("高数", "A101", "张老师"), fromCourse.draft)
        assertEquals(false, fromCourse.fromSavedEdit)

        assertEquals(CellDraft(), WeekEditDraft.prefill(emptyList(), week1, 2, 1).draft)
    }

    @Test fun unchangedCellIsNotWrittenEvenOnConflict() {
        val occupied = WeekEditDraft.occupants(week1, 1, 1)
        val prefill = WeekEditDraft.prefill(emptyList(), week1, 1, 1)
        assertEquals(emptyList<WeeklyCellEdit>(), WeekEditDraft.merge(emptyList(), 1, 1, prefill.draft, prefill, occupied))
        // 只改空格的写法也不能变成覆盖
        val padded = prefill.draft.copy(name = " 高数 ", room = "A101 ")
        assertEquals(emptyList<WeeklyCellEdit>(), WeekEditDraft.merge(emptyList(), 1, 1, padded, prefill, occupied))
    }

    @Test fun blankClearsOccupiedCellAndDropsEmptyOne() {
        val occupied = WeekEditDraft.occupants(week1, 1, 1)
        val prefill = WeekEditDraft.prefill(emptyList(), week1, 1, 1)
        val cleared = WeekEditDraft.merge(emptyList(), 1, 1, CellDraft(), prefill, occupied)
        assertEquals(1, cleared.size)
        assertTrue(WeeklyEdits.isBlank(cleared.single()))
        assertEquals(1, cleared.single().day)
        assertEquals(1, cleared.single().period)

        // 本来就没课的空格：留空等于什么都没做
        val emptyCell = WeekEditDraft.prefill(emptyList(), week1, 2, 3)
        assertEquals(emptyList<WeeklyCellEdit>(), WeekEditDraft.merge(emptyList(), 2, 3, CellDraft(), emptyCell, emptyList()))
    }

    @Test fun blankRemovesSavedEditWithoutTouchingOthers() {
        val saved = listOf(WeeklyCellEdit(1, 1, "自习", "", ""), WeeklyCellEdit(5, 4, "答疑", "B202", "王老师"))
        val prefill = WeekEditDraft.prefill(saved, week1, 5, 4)
        val merged = WeekEditDraft.merge(saved, 5, 4, CellDraft(), prefill, emptyList())
        assertEquals(listOf(WeeklyCellEdit(1, 1, "自习", "", "")), merged)
    }

    @Test fun mergeKeepsOtherCellsSortedAndStoresSizes() {
        val saved = listOf(WeeklyCellEdit(7, 2, "讲座", "", ""))
        val prefill = WeekEditDraft.prefill(saved, week1, 3, 11)
        val merged = WeekEditDraft.merge(saved, 3, 11, CellDraft("自习", "图书馆", "张老师", 14, 9), prefill, emptyList())
        assertEquals(listOf(3, 7), merged.map { it.day })
        assertEquals(WeeklyCellEdit(3, 11, "自习", "图书馆", "张老师", 14, 9), merged.first())
    }

    @Test fun sizeStepStartsInTheMiddleAndClamps() {
        assertEquals(12, WeekEditDraft.step(null, 1))
        assertEquals(13, WeekEditDraft.step(12, 1))
        assertEquals(16, WeekEditDraft.step(16, 1))
        assertEquals(8, WeekEditDraft.step(8, -1))
        assertEquals(8, WeekEditDraft.step(9, -1))
    }

    @Test fun lastPeriodEditSplitsCourseAtTheEndOfTheDay() {
        val prefill = WeekEditDraft.prefill(emptyList(), week1, 3, 11)
        val edits = WeekEditDraft.merge(emptyList(), 3, 11, CellDraft("自习", "", ""), prefill, WeekEditDraft.occupants(week1, 3, 11))
        val merged = review.withWeekEdits(1, edits)
        assertEquals(listOf(3 to 10, 3 to 11), merged.filter { it.day == 3 }.sortedBy { it.from }.map { it.day to it.to })
        assertEquals("体育", merged.first { it.day == 3 && it.to == 10 }.name)
        assertEquals("自习", merged.first { it.day == 3 && it.from == 11 }.name)
    }

    @Test fun emptyWeekStartsWithNoEditsAndAcceptsNewCell() {
        assertEquals(emptyList<ScheduleRecord>(), review.inWeek(2))
        val edits = WeekEditDraft.merge(emptyList(), 6, 11, CellDraft("自习", "图书馆", ""), WeekEditDraft.prefill(emptyList(), emptyList(), 6, 11), emptyList())
        val merged = review.withWeekEdits(2, edits)
        assertEquals("自习", merged.single().name)
        assertEquals(6, merged.single().day)
        assertEquals(11, merged.single().to)
    }

    /** 草稿能过重建，基线也得能，否则回来后再也「放弃」不了。 */
    @Test fun draftSaverRoundTripsBaselineAcrossRecreation() {
        val scope = SaverScope { true }
        val cells = listOf(
            WeeklyCellEdit(1, 1, "自习", "图书馆", "", 10, null),
            WeeklyCellEdit(5, 11, "答疑", "B202", "王老师", null, 9),
        )
        val saved = with(weekDraftSaver) { scope.save(cells) }
        assertEquals(cells, weekDraftSaver.restore(saved!!))
        val nullSaved = with(weekDraftSaver) { scope.save(null) }
        assertEquals(null, weekDraftSaver.restore(nullSaved!!))
        val emptySaved = with(weekDraftSaver) { scope.save(emptyList()) }
        assertEquals(emptyList<WeeklyCellEdit>(), weekDraftSaver.restore(emptySaved!!))
    }

    @Test fun discardIsConfirmedOnlyWhenThisSessionChangedSomething() {
        val before = listOf(WeeklyCellEdit(1, 1, "自习", "", ""))
        val after = listOf(WeeklyCellEdit(1, 1, "自习", "图书馆", ""))
        assertTrue(WeekEditDraft.needsDiscardConfirm(after, before))
        // 没改、没进编辑、基线丢失（旧版本重建后）：都不该弹「放弃本周编辑？」
        assertFalse(WeekEditDraft.needsDiscardConfirm(before, before))
        assertFalse(WeekEditDraft.needsDiscardConfirm(null, before))
        assertFalse(WeekEditDraft.needsDiscardConfirm(after, null))
    }
}
