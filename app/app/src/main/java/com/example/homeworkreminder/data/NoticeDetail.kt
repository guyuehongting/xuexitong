package com.example.homeworkreminder.data

/**
 * 通知详情页要展示的状态。
 *
 * 收件箱里的活动大多已经结束，学习通网页里那条活动早就翻不到了，
 * 点过去只会看到一个空课程页。所以在应用内给出一条自洽的详情：
 * 什么时候开始结束、现在还能不能动手、属于哪门课。
 */
internal enum class NoticeState(val label: String) {
    /** 还没到开始时间。 */
    UPCOMING("未开始"),

    /** 开始过、结束时间在未来，或没有结束时间但没被判定过期。 */
    OPEN("进行中"),

    /**
     * 我不再需要动手（已签到/已参与），但活动本身可能还没到结束时间。
     * 不能和「已结束」混用：说活动结束了，而它其实还在进行。
     */
    DONE("已完成"),

    /** 明确结束：结束时间已经过去。 */
    CLOSED("已结束"),
}

internal data class NoticeDetail(
    val title: String,
    val course: String,
    val sourceName: String,
    val state: NoticeState,
    /** 状态胶囊上的字；无结束时间时不能说死「进行中」，这里单独措辞。 */
    val stateLabel: String,
    val startLabel: String?,
    val endLabel: String?,
    val windowLabel: String?,
    /** 学习通里还能打开这条活动所在的课程页时给出入口。 */
    val courseUrl: String?,
)

/**
 * @param startMillis 活动开始时间。
 * @param endMillis 结束时间由 notice.endTimeMillis 给出，可能为空（接口不给或旧快照没有）。
 */
internal fun noticeDetail(
    notice: Notice,
    sourceName: String,
    nowMillis: Long,
    startMillis: Long? = null,
    clock: (Long) -> String = ::formatNoticeTime,
): NoticeDetail {
    // 只有结束时间真的过去了才算「已结束」。
    // notice.expired 是「不用再提醒」的合并标志（活动结束或我已参与），
    // 拿它当「活动已结束」会把还在进行的签到说成结束了。
    val endedByTime = notice.endTimeMillis?.let { it < nowMillis } == true
    val notStarted = startMillis?.let { it > nowMillis } == true
    val state = when {
        endedByTime -> NoticeState.CLOSED
        notice.expired -> NoticeState.DONE
        notStarted -> NoticeState.UPCOMING
        else -> NoticeState.OPEN
    }
    return NoticeDetail(
        title = notice.title,
        course = notice.course,
        sourceName = sourceName,
        state = state,
        // 没有结束时间时只知道「发出过」，说成「进行中」会骗人。
        stateLabel = if (state == NoticeState.OPEN && notice.endTimeMillis == null) "已发布" else state.label,        startLabel = startMillis?.let(clock),
        endLabel = notice.endTimeMillis?.let(clock),
        windowLabel = when {
            startMillis == null && notice.endTimeMillis == null -> null
            state == NoticeState.CLOSED -> "已结束，仅供翻阅"
            state == NoticeState.DONE -> "已参与或已处理，不再提醒"
            state == NoticeState.UPCOMING -> "还没开始"
            notice.endTimeMillis != null -> "还剩 " + formatRemaining(notice.endTimeMillis - nowMillis)
            else -> "结束时间未公布"
        },
        courseUrl = notice.courseActivitiesUrl(),
    )
}

/** 剩余时长按人话给：分钟以上给到分钟，一天以上只留小时。 */
internal fun formatRemaining(millis: Long): String {
    if (millis <= 0) return "不到 1 分钟"
    val minutes = millis / 60_000
    return when {
        minutes < 1 -> "不到 1 分钟"
        minutes < 60 -> "${minutes} 分钟"
        minutes < 24 * 60 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        else -> "${minutes / (24 * 60)} 天 ${(minutes % (24 * 60)) / 60} 小时"
    }
}

/** 活动时间统一按「月-日 时:分」显示，跨年时补上年。 */
internal fun formatNoticeTime(millis: Long, nowMillis: Long = System.currentTimeMillis()): String {
    val zone = java.time.ZoneId.systemDefault()
    val time = java.time.Instant.ofEpochMilli(millis).atZone(zone)
    val now = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
    return if (time.year == now.year) {
        "%02d-%02d %02d:%02d".format(time.monthValue, time.dayOfMonth, time.hour, time.minute)
    } else {
        "%d-%02d-%02d %02d:%02d".format(time.year, time.monthValue, time.dayOfMonth, time.hour, time.minute)
    }
}
