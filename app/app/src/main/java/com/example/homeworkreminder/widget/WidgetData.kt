package com.example.homeworkreminder.widget

import android.content.Context
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.InboxNotice
import com.example.homeworkreminder.data.Prefs
import com.example.homeworkreminder.data.TaskStatus
import com.example.homeworkreminder.data.TestMode
import com.example.homeworkreminder.data.demoInboxWithReadKeys
import com.example.homeworkreminder.net.currentAccount
import com.example.homeworkreminder.net.noticeSources
import com.example.homeworkreminder.net.restoreNoticeInbox
import com.example.homeworkreminder.schedule.PeriodTimesStore
import com.example.homeworkreminder.schedule.ScheduleRecord
import com.example.homeworkreminder.schedule.ScheduleRepository
import com.example.homeworkreminder.schedule.SchoolPeriods
import com.example.homeworkreminder.schedule.withWeekEdits
import kotlinx.coroutines.CancellationException
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

internal suspend fun loadCombinedWidget(context: Context): CombinedWidgetDisplay {
    val now = ZonedDateTime.now()
    val prefs = Prefs.get(context)
    val accountRead = runCatching { currentAccount() }
    val account = accountRead.getOrElse { error ->
        if (error is RuntimeException && error !is CancellationException) null else throw error
    }
    val (homework, submitted) = localHomework(prefs, account, now)
    val inbox = localInbox(prefs, account)
    val sections = combinedWidgetContent(
        nextClass = loadTodayClasses(context, now.toLocalDateTime()),
        homework = upcomingHomeworkContent(homework, now, submitted),
        notice = topNoticeContent(inbox),
        exam = topExamContent(inbox),
        showClasses = prefs.widgetShowClasses(),
        showHomework = prefs.widgetShowHomework(),
        showNotice = prefs.widgetShowNotice(),
        showExam = prefs.widgetShowExam(),
    )
    // 账号槽和真实作业缓存能提示用户恢复会话，但不能代替当前账号读取私有数据。
    val hasLoginHistory = !TestMode.demoMode && account == null &&
        (prefs.accountSlots().isNotEmpty() || prefs.homeworkCache()?.matches("demo") == false)
    val accountNote = if (TestMode.demoMode) null else widgetAccountEmptyNote(
        hasAccount = account != null,
        hasLoginHistory = hasLoginHistory,
        accountReadFailed = accountRead.isFailure,
    )
    return combinedWidgetDisplay(now.toLocalDate(), sections, accountNote)
}

private suspend fun loadTodayClasses(context: Context, now: LocalDateTime): NextClass? {
    val periods = PeriodTimesStore.load(context) ?: SchoolPeriods.defaultTimes()
    val repository = ScheduleRepository(context)
    return try {
        val source = repository.loadSources().selected
        if (source == null) {
            if (!TestMode.demoMode) return null
            return nextClassContent(demoClasses(periods, now), periods, now, week = 1)
        }
        val today = now.toLocalDate()
        val weeksByDate = (0..CLASS_LOOKAHEAD_DAYS).map(today::plusDays)
            .associateWith { date -> todayScheduleWeek(source.review, date) }
        // 搜索可能跨周，每周只读取一次该周的逐格编辑。
        val recordsByWeek = weeksByDate.values.filterNotNull().distinct().associateWith { week ->
            source.review.withWeekEdits(week, repository.readWeekEdits(source, week))
        }
        nextClassContent(periods, now) { date -> recordsByWeek[weeksByDate[date]].orEmpty() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

internal fun loadPendingHomework(context: Context): WidgetContent {
    val now = ZonedDateTime.now()
    val (homework, submitted) = localHomework(Prefs.get(context), localAccount(), now)
    return pendingHomeworkContent(homework, now, submitted)
}

private fun localHomework(prefs: Prefs, account: String?, now: ZonedDateTime): Pair<HomeworkCache?, Set<String>> {
    val owner = account?.let(HomeworkCache::ownerKey)
    val cache = prefs.homeworkCache()
    val visible = when {
        owner != null -> cache?.takeIf { it.matchesOwner(owner) }
        TestMode.demoMode -> cache?.takeIf(TestMode::isDemoHomework) ?: demoHomework(now)
        else -> null
    }
    val submitted = owner?.let(prefs::submittedMarks).orEmpty().mapTo(mutableSetOf()) { it.reminderId }
    return visible to submitted
}

internal fun loadUnreadNotices(context: Context): WidgetContent =
    unreadNoticesContent(localInbox(Prefs.get(context), localAccount()))

private fun localInbox(prefs: Prefs, account: String?): List<InboxNotice> = when {
    account != null -> restoreNoticeInbox(account, noticeSources, prefs::noticeSnapshot)
    TestMode.demoMode -> demoInboxWithReadKeys(prefs.demoNoticeReadKeys())
    else -> emptyList()
}

// 小组件冷启动也只从本机 WebView 取当前账号。
private fun localAccount(): String? = try {
    currentAccount()
} catch (_: RuntimeException) {
    null
}

private fun demoClasses(periods: List<Pair<LocalTime, LocalTime>>, now: LocalDateTime): List<ScheduleRecord> {
    val names = listOf("数据库原理", "计算机网络", "软件工程")
    val upcoming = periods.indices.filter { periods[it].first.isAfter(now.toLocalTime()) }
    return upcoming.zip(names).mapIndexed { index, (period, name) ->
        ScheduleRecord(name = name, room = "教学楼 ${301 + index}", day = now.dayOfWeek.value,
            from = period + 1, to = period + 1, weeks = listOf(1), raw = name)
    }
}

private fun demoHomework(now: ZonedDateTime): HomeworkCache = HomeworkCache(
    HomeworkCache.ownerKey("demo"), 3, listOf(
        HomeworkCache.Entry("关系数据库练习", "数据库原理", now.plusMinutes(80).toInstant().toEpochMilli(), "",
            status = TaskStatus.TODO.name),
        HomeworkCache.Entry("传输层实验报告", "计算机网络", now.plusHours(3).toInstant().toEpochMilli(), "",
            status = TaskStatus.TODO.name),
        HomeworkCache.Entry("需求分析作业", "软件工程", now.plusDays(1).toInstant().toEpochMilli(), "",
            status = TaskStatus.TODO.name),
    ),
)
