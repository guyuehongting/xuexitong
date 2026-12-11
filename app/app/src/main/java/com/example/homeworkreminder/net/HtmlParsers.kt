package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.HomeworkTask
import com.example.homeworkreminder.data.Notice
import com.example.homeworkreminder.data.TaskStatus
import com.example.homeworkreminder.data.statusFromCode
import com.example.homeworkreminder.data.statusFromText
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal val PLATFORM_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
internal const val MOOC_API = "https://mooc1-api.chaoxing.com"
internal val MOOC_HOSTS = setOf("mooc1-api.chaoxing.com", "mooc1.chaoxing.com", "mooc1-1.chaoxing.com")

/** 考试行里的考试编号，用于生成稳定的去重键。 */
private val EXAM_REF_ID = Regex("""[?&]taskrefId=([0-9]+)""")
/** 考试状态里出现这些词就表示不用再提醒了。 */
private val examDoneMarkers = listOf("已完成", "已结束", "已交卷", "已批阅", "已过期")

/** 官方手机页 work/task-list 的解析器；页面由官方界面“任务 → 作业/考试”打开。 */
internal object HtmlParsers {
    private const val FULL_DATE = "[0-9]{4}[-/.年][0-9]{1,2}[-/.月][0-9]{1,2}日?"
    private const val SHORT_DATE = "[0-9]{1,2}[-/月][0-9]{1,2}日?"
    private const val CLOCK = "[0-9]{1,2}[:：][0-9]{2}(?:[:：][0-9]{2})?"
    private fun field(labels: String) = Regex("(?:$labels)\\s*[:：]?\\s*((?:$FULL_DATE|$SHORT_DATE)\\s+$CLOCK)(?![0-9:：])")
    private val detailLabel = Regex("截止时间|结束时间|开始时间|发布时间")
    private val startField = field("开始时间|发布时间")
    private val endField = field("截止时间|结束时间")
    private val noticeTimeField = field("开始时间|发布时间|截止时间|结束时间")
    private val datePart = Regex("(?:([0-9]{4})[-/.年])?([0-9]{1,2})[-/.月]([0-9]{1,2})日?\\s+([0-9]{1,2})[:：]([0-9]{2})(?:[:：]([0-9]{2}))?")
    private val publicationDate = Regex("^($FULL_DATE)(?=\\s|$)")
    private val display = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(PLATFORM_ZONE)

    /**
     * 一页作业列表：第 1 页带 #pageNum/#totalPage，后续页只返回行片段。
     * totalPage 为 0 表示该页没有给出总页数（续页片段），由调用方决定是否可接受。
     */
    data class TaskListPage<T>(
        val tasks: List<T>,
        val totalPage: Int,
        val pageNum: Int,
        val empty: Boolean,
    )

    /**
     * 考试列表页（/exam-ans/exam/phone/task-list）。
     *
     * 真实页面和作业列表不同：行里没有 taskType 属性，也没有时间字段，
     * 只有名称和一个状态词（已完成 / 未开始 ……），所以单独解析。
     */
    fun parseExamNotices(html: String, course: Course): List<Notice> {
        if (html.isBlank()) throw UnrecognizedPage()
        val doc = Jsoup.parse(html)
        if (doc.selectFirst("input[type=password]") != null) throw LoginRequired()
        if (Regex("请登录|登录已失效|重新登录").containsMatchIn(doc.text())) throw LoginRequired()
        // 服务端用 hasMore='1' 宣告还有下一页。翻页参数没有真实样本确认，
        // 与其猜一个页码把考试读成不完整，不如整门课当作未识别。
        if (Regex("""var hasMore = '1'""").containsMatchIn(html)) {
            throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_CONTINUATION)
        }
        val rows = doc.select("li[onclick*=goTask]")
        // 没有考试是正常结果，不能当成页面没读出来。
        if (rows.isEmpty()) {
            if (doc.text().contains("暂无考试")) return emptyList()
            throw UnrecognizedPage()
        }
        return rows.map { row ->
            val title = row.selectFirst("p")?.text()?.trim().orEmpty()
            // 有行却读不出名字，说明页面结构变了，不能静默丢考试。
            if (title.isEmpty()) throw UnrecognizedPage()
            val status = row.selectFirst("span")?.text()?.trim().orEmpty()
            val refId = EXAM_REF_ID.find(row.attr("data"))?.groupValues?.get(1)
            Notice(
                // 优先用考试编号；取不到时退回名称，同一门课不会出现两条同名考试。
                key = "exam:${course.courseId}:${course.classId}:${refId ?: title}",
                title = title,
                course = course.name.ifBlank { "课程 ${course.courseId}" },
                timeLabel = status.ifBlank { null },
                // 没有考试编号就无法去重，只能当作不稳定条目：不参与首轮上限，也不记为已投递。
                hasStableId = refId != null,
                isExam = true,
                // 已完成的考试不再弹通知，但仍留在收件箱供翻阅。
                expired = examDoneMarkers.any { it in status },
                courseId = course.courseId,
                classId = course.classId,
                cpi = course.cpi,
            )
        }
    }


    private fun hasContinuation(doc: Document) = doc.selectFirst(".pagination, .pager") != null ||
        doc.select("a[rel][href], link[rel][href]").any { node ->
            node.attr("rel").split(Regex("\\s+")).any { it.equals("next", ignoreCase = true) }
        }

    /** 只有明确的空态或完整的行集合才算识别成功，其余情况抛出带分类的异常。 */
    fun parseTaskListPage(
        html: String, courseId: String, classId: String, courseName: String, base: String,
        onStructure: (SyncDiagnostic.ListStructure) -> Unit = {},
    ): TaskListPage<HomeworkTask> {
        val page = parseListPage(html, onStructure) { node -> parseRow(node, courseId, classId, courseName, base) }
        val statuses = mutableMapOf<String, String>()
        for (task in page.tasks) {
            val previous = statuses.putIfAbsent(task.key, task.status)
            if (previous != null && previous != task.status) {
                throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_STATUS_CONFLICT)
            }
        }
        return page
    }

    private fun <T> parseListPage(
        html: String,
        onStructure: (SyncDiagnostic.ListStructure) -> Unit = {},
        allowHomeworkEmpty: Boolean = true,
        parseRow: (Element) -> T,
    ): TaskListPage<T> {
        val doc = Jsoup.parse(html)
        val totalPage = doc.selectFirst("#totalPage")?.attr("value")?.toIntOrNull() ?: 0
        val rows = doc.select("li[onclick*=goTask]")
        val continuation = hasContinuation(doc)
        onStructure(SyncDiagnostic.ListStructure(rows.isNotEmpty(), rows.size, totalPage > 1 || continuation))
        val hint = pageHint(html, doc)
        if (hint != null && hint != SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER) throw UnrecognizedWorkList(hint)
        // 未知的续页协议宁可拒绝，也不猜测下一页地址。
        if (continuation) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_CONTINUATION)
        val pageNum = doc.selectFirst("#pageNum")?.attr("value")?.toIntOrNull() ?: 0
        val emptyMarker = doc.select(".empty, .empty-state, .no-data").any { node ->
            isVisible(node) && node.text().trimEnd('。', '！', '!', '…').trim() in emptyListMessages
        }
        if (rows.isEmpty()) {
            if (allowHomeworkEmpty && emptyMarker && totalPage <= 1) {
                return TaskListPage(emptyList(), maxOf(totalPage, 1), maxOf(pageNum, 1), true)
            }
            throw UnrecognizedWorkList(hint ?: SyncDiagnostic.Reason.Category.LIST_CONTAINER)
        }
        if (emptyMarker) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER)
        return TaskListPage(rows.map(parseRow), totalPage, maxOf(pageNum, 1), false)
    }

    private fun parseRow(node: Element, courseId: String, classId: String, courseName: String, base: String): HomeworkTask {
        val candidates = listOf(node.attr("data")) + node.select("a[href]").map { it.attr("href") } +
            listOfNotNull(workLiteral(node.attr("onclick")))
        val rawLink = candidates.map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_ROWS)
        val link = officialLink(rawLink, base)?.toHttpUrlOrNull()
            ?.takeIf { it.isHttps && it.host in MOOC_HOSTS && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() }
            ?: throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_IDENTITY)
        val title = node.selectFirst("p, h3")?.text()?.trim().orEmpty()
        if (title.isEmpty()) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_TITLE)
        // 行的状态是第一个非右侧剩余时间的 span；页面若改回 status 编码则优先用编码。
        val action = node.select("span").firstOrNull { !it.hasClass("fr") && it.text().trim().isNotEmpty() }?.text()?.trim().orEmpty()
        val code = node.attr("status").toIntOrNull()
        val original = if (node.attr("status").isBlank()) statusFromText(action) else statusFromCode(code)
        val status = if (original in setOf(TaskStatus.EXPIRED, TaskStatus.UNKNOWN)) {
            when (com.example.homeworkreminder.data.submitStateOf(code, action)) {
                com.example.homeworkreminder.data.SubmitState.SUBMITTED -> TaskStatus.SUBMITTED
                com.example.homeworkreminder.data.SubmitState.NOT_SUBMITTED -> if (original == TaskStatus.EXPIRED) original else TaskStatus.TODO
                com.example.homeworkreminder.data.SubmitState.UNKNOWN -> original
            }
        } else original
        if (status == TaskStatus.UNKNOWN) {
            throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_STATUS)
        }
        val id = link.queryParameter("taskrefId") ?: link.queryParameter("workId")
            ?: node.attr("data1").takeIf(String::isNotBlank)
        val remainingText = node.selectFirst("span.fr")?.text()?.trim().orEmpty()
        return HomeworkTask(
            key = "WORK|$courseId|$classId|${id ?: link}",
            courseId = courseId,
            courseName = courseName,
            title = title,
            status = status.name,
            url = link.toString(),
            publishText = "",
            deadline = endField.find(node.text())?.groupValues?.get(1)?.let { parseDateTime(it, null) }
                ?.atZone(PLATFORM_ZONE)?.toInstant()?.toEpochMilli() ?: 0,
            deadlineText = remainingText,
            remainingMillis = parseRemaining(remainingText),
            mobileDetailUrl = com.example.homeworkreminder.ui.HomeworkPage.selectMobileDetail(
                candidates.mapNotNull { officialLink(it.trim(), base) }, courseId, classId, id,
            ),
        )
    }

    /**
     * “剩余N天M小时K分钟”换算成毫秒。只用于校验详情页年份，不会当作截止时间。
     */
    fun parseRemaining(text: String): Long {
        val match = remainingPattern.find(text) ?: return 0
        val (days, hours, minutes) = match.destructured
        if (days.isEmpty() && hours.isEmpty() && minutes.isEmpty()) return 0
        val dayMs = (days.toLongOrNull() ?: 0) * 24 * 3_600_000
        val hourMs = (hours.toLongOrNull() ?: 0) * 3_600_000
        val minuteMs = (minutes.toLongOrNull() ?: 0) * 60_000
        return dayMs + hourMs + minuteMs
    }

    fun remainingPrecisionMillis(text: String): Long {
        val (days, hours, minutes) = remainingPattern.find(text)?.destructured ?: return 0
        return when {
            minutes.isNotEmpty() -> 60_000L
            hours.isNotEmpty() -> 3_600_000L
            days.isNotEmpty() -> 86_400_000L
            else -> 0
        }
    }

    private fun isVisible(node: org.jsoup.nodes.Element): Boolean =
        (sequenceOf(node) + node.parents().asSequence()).none {
            it.hasAttr("hidden") || it.attr("aria-hidden").equals("true", ignoreCase = true)
        }

    private val emptyListMessages = setOf("暂无作业", "没有作业", "当前没有作业", "还没有作业", "暂时没有作业", "无作业", "暂无作业数据")
    private val remainingPattern = Regex("""剩余\s*(?:(\d+)\s*天)?\s*(?:(\d+)\s*小时)?\s*(?:(\d+)\s*分钟)?""")

    // Recognize only fixed hints for diagnosis. None of these hints makes the list valid.
    private fun pageHint(html: String, doc: Document): SyncDiagnostic.Reason.Category? {
        val text = doc.body().text()
        fun hasHint(vararg hints: String): Boolean = hints.any { hint ->
            hint in text && doc.body().getAllElements().any { it.ownText().trimEnd('。', '！', '!', '…').trim() == hint }
        }
        return when {
            html.isBlank() -> SyncDiagnostic.Reason.Category.LIST_BLANK
            doc.selectFirst("input[type=password]") != null || hasHint("请登录", "请重新登录", "未登录", "登录已失效", "无权限", "没有权限", "您没有权限", "没有访问权限", "无权访问") ->
                SyncDiagnostic.Reason.Category.LIST_ACCESS_MARKER
            hasHint("系统繁忙", "服务器繁忙", "系统异常", "系统错误", "服务暂不可用", "参数错误", "非法请求", "访问异常", "课程不存在", "访问受限") ->
                SyncDiagnostic.Reason.Category.LIST_ERROR_MARKER
            html.trimStart().startsWith('{') && runCatching { Json.parseToJsonElement(html) }.getOrNull() is JsonObject ->
                SyncDiagnostic.Reason.Category.LIST_JSON
            doc.selectFirst("[aria-busy=true]") != null -> SyncDiagnostic.Reason.Category.DYNAMIC_SHELL
            hasHint(*emptyListMessages.toTypedArray()) ->
                SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER
            else -> null
        }
    }

    data class WorkDetail(val deadline: Long, val deadlineText: String)

    /**
     * @param published 列表页给出的发布日期文字（可能为空）
     * @param remainingMillis 列表页“剩余…”换算的毫秒数，用来确认详情页缺少年份的日期属于哪一年；
     *        与详情页日期相差超过 36 小时即判为不可确认，绝不把倒计时直接当截止时间。
     */
    fun parseWorkDetail(
        html: String,
        published: String = "",
        nowMillis: Long = System.currentTimeMillis(),
        remainingMillis: Long = 0,
    ): WorkDetail {
        val doc = Jsoup.parse(html)
        pageHint(html, doc)?.let { throw UnrecognizedWorkList(it) }
        val text = doc.text()
        if (text.isBlank() || !detailLabel.containsMatchIn(text)) throw UnrecognizedPage()
        val publishedDate = publicationDate.find(published)?.groupValues?.get(1)?.let {
            parseDateTime("$it 00:00", null)?.toLocalDate()
        }
        val start = startField.find(text)?.groupValues?.get(1)?.let { parseDateTime(it, publishedDate) }
        val anchor = if (remainingMillis > 0) {
            Instant.ofEpochMilli(nowMillis + remainingMillis).atZone(PLATFORM_ZONE).toLocalDate()
        } else {
            start?.toLocalDate() ?: publishedDate
        }
        val raw = endField.find(text)?.groupValues?.get(1).orEmpty()
        // 没有任何参照日期时，只能按「不晚于今天的最近一次」定年。
        // 按未来算会把去年的作业推成明年，界面显示「剩余 341 天」，比判成已截止更坑。
        // 理论力学这类课程页整页都没有「剩余…」，只能走这条路。
        var deadline = if (anchor != null) parseDateTime(raw, anchor)
            else parseDateTimeBackward(raw, Instant.ofEpochMilli(nowMillis).atZone(PLATFORM_ZONE).toLocalDate())
        if (deadline != null && remainingMillis > 0) {
            val target = nowMillis + remainingMillis
            val parsed = deadline.atZone(PLATFORM_ZONE).toInstant().toEpochMilli()
            if (abs(parsed - target) > ANCHOR_TOLERANCE_MS) deadline = null
        }
        val noDeadline = Regex("(?:截止时间|结束时间)\\s*[:：]?\\s*(?:长期有效|不限|无)(?=\\s|$|[，。])").containsMatchIn(text)
        return WorkDetail(
            deadline?.atZone(PLATFORM_ZONE)?.toInstant()?.toEpochMilli() ?: 0,
            if (deadline == null && raw.isNotEmpty() && datePart.matchEntire(raw)?.groupValues?.get(1).isNullOrEmpty()) {
                "$raw（年份未知）"
            } else if (noDeadline) "不限" else "",
        )
    }

    private const val ANCHOR_TOLERANCE_MS = 36 * 3_600_000L

    private fun parseDateTime(raw: String, reference: LocalDate?): LocalDateTime? {
        val match = datePart.matchEntire(raw) ?: return null
        val (year, month, day, hour, minute, second) = match.destructured
        val baseYear = year.toIntOrNull() ?: reference?.year ?: return null
        return runCatching {
            val m = month.toInt()
            val d = day.toInt()
            val rolls = year.isEmpty() && reference != null &&
                (m < reference.monthValue || (m == reference.monthValue && d < reference.dayOfMonth))
            LocalDateTime.of(baseYear + if (rolls) 1 else 0, m, d, hour.toInt(), minute.toInt(), second.toIntOrNull() ?: 0)
        }.getOrNull()
    }

    /**
     * 无年份又无参照时的定年：取「不晚于 [reference] 的最近一次」。
     * 只在没有任何倒计时或开始时间可用时才调用，因此不能按「下一年的同一天」算。
     */
    private fun parseDateTimeBackward(raw: String, reference: LocalDate): LocalDateTime? {
        val match = datePart.matchEntire(raw) ?: return null
        val (year, month, day, hour, minute, second) = match.destructured
        if (year.isNotEmpty()) return parseDateTime(raw, reference)
        val m = month.toIntOrNull() ?: return null
        val d = day.toIntOrNull() ?: return null
        val candidate = runCatching {
            LocalDateTime.of(reference.year, m, d, hour.toInt(), minute.toInt(), second.toIntOrNull() ?: 0)
        }.getOrNull() ?: return null
        return if (candidate.toLocalDate().isAfter(reference)) runCatching { candidate.minusYears(1) }.getOrNull()
        else candidate
    }

    fun formatTime(timestamp: Long): String = display.format(Instant.ofEpochMilli(timestamp))
}
