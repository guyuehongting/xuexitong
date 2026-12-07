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

    data class ExamListRow(val key: String, val notice: Notice?)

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

    fun parseExamListPage(html: String, course: Course): TaskListPage<ExamListRow> =
        parseListPage(html, allowHomeworkEmpty = false) { node ->
            // 仅支持显式类型的合成结构。缺字段或未知值可能意味着页面改版，不能当作空快照。
            val type = node.attr("taskType").trim().lowercase()
            if (!isVisible(node) || type !in setOf("work", "exam")) throw UnrecognizedPage()
            val title = node.selectFirst("p, h3")?.text()?.trim()?.takeIf(String::isNotEmpty)
                ?: throw UnrecognizedPage()
            val id = node.attr("data1").trim().ifEmpty { null }
            val time = noticeTimeField.find(node.text())?.value
            val rowIdentity = when {
                id != null -> "id\u0000$id"
                type == "work" && node.attr("data").isNotBlank() -> "link\u0000${node.attr("data")}"
                else -> "display\u0000$title\u0000${time.orEmpty()}"
            }
            val key = HomeworkCache.ownerKey("${course.courseId}\u0000${course.classId}\u0000$type\u0000$rowIdentity")
            val notice = if (type == "exam") Notice(
                key, title, course.name.ifBlank { "课程 ${course.courseId}" }, time, id != null,
            ) else null
            ExamListRow(key, notice)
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
        var deadline = parseDateTime(raw, anchor)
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

    fun formatTime(timestamp: Long): String = display.format(Instant.ofEpochMilli(timestamp))
}
