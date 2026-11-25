package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.HomeworkTask
import com.example.homeworkreminder.data.TaskStatus
import com.example.homeworkreminder.data.statusFromCode
import com.example.homeworkreminder.data.statusFromText
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val PLATFORM_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
internal const val MOOC_API = "https://mooc1-api.chaoxing.com"
internal val MOOC_HOSTS = setOf("mooc1-api.chaoxing.com", "mooc1.chaoxing.com", "mooc1-1.chaoxing.com")

/** Mobile H5 structure referenced from siye4366/xxt-Tool (MIT). */
internal object HtmlParsers {
    private const val FULL_DATE = "[0-9]{4}[-/.年][0-9]{1,2}[-/.月][0-9]{1,2}日?"
    private const val SHORT_DATE = "[0-9]{1,2}[-/月][0-9]{1,2}日?"
    private const val CLOCK = "[0-9]{1,2}[:：][0-9]{2}(?:[:：][0-9]{2})?"
    private fun field(labels: String) = Regex("(?:$labels)\\s*[:：]?\\s*((?:$FULL_DATE|$SHORT_DATE)\\s+$CLOCK)(?![0-9:：])")
    private val startField = field("开始时间|发布时间")
    private val endField = field("截止时间|结束时间")
    private val datePart = Regex("(?:([0-9]{4})[-/.年])?([0-9]{1,2})[-/.月]([0-9]{1,2})日?\\s+([0-9]{1,2})[:：]([0-9]{2})(?:[:：]([0-9]{2}))?")
    private val publicationDate = Regex("^($FULL_DATE)(?=\\s|$)")
    private val display = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(PLATFORM_ZONE)

    /** A recognized empty list returns emptyList(); an unrecognized page fails the sync. */
    fun parseWorkList(html: String, courseId: String, classId: String, courseName: String): List<HomeworkTask> {
        val doc = Jsoup.parse(html)
        val rows = doc.select("dt[data][status], .worksList dt[data]")
        if (rows.isEmpty()) {
            val list = doc.selectFirst("dl.worksList") ?: throw UnrecognizedWorkList(classifyMissingList(html, doc))
            if (list.select("dt").isEmpty()) return emptyList()
            throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_ROWS)
        }
        return rows.map { node ->
            val rawLink = node.attr("data").trim()
            val title = node.selectFirst("h3")?.text()?.trim().orEmpty()
            val action = node.selectFirst("b")?.text()?.trim().orEmpty()
            val code = statusFromCode(node.attr("status").toIntOrNull())
            val status = if (code == TaskStatus.UNKNOWN) statusFromText(action) else code
            if (title.isEmpty()) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_TITLE)
            if (status == TaskStatus.UNKNOWN) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_STATUS)
            val link = if (rawLink.isEmpty()) null else "$MOOC_API/".toHttpUrlOrNull()?.resolve(rawLink)
                ?.takeIf { it.isHttps && it.host in MOOC_HOSTS && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() }
            val id = link?.queryParameter("taskrefId") ?: link?.queryParameter("workId")
            val keyPart = id?.takeIf { it.isNotBlank() } ?: link?.toString() ?: rawLink.ifEmpty { title }
            HomeworkTask(
                key = "WORK|$courseId|$classId|$keyPart", courseId = courseId,
                courseName = courseName, title = title, status = status.name,
                url = link?.toString().orEmpty(),
                publishText = node.selectFirst("p")?.text()?.trim().orEmpty(),
            )
        }
    }

    // Recognize only fixed hints for diagnosis. None of these hints makes the list valid.
    private fun classifyMissingList(html: String, doc: Document): SyncDiagnostic.Reason.Category {
        val text = doc.body().text()
        fun hasHint(vararg hints: String): Boolean = hints.any { hint ->
            hint in text && doc.body().getAllElements().any { it.ownText().trimEnd('。', '！', '!', '…').trim() == hint }
        }
        return when {
            html.isBlank() -> SyncDiagnostic.Reason.Category.LIST_BLANK
            hasHint("请登录", "请重新登录", "未登录", "登录已失效", "无权限", "没有权限", "您没有权限", "没有访问权限", "无权访问") ->
                SyncDiagnostic.Reason.Category.LIST_ACCESS_MARKER
            hasHint("系统繁忙", "服务器繁忙", "系统异常", "系统错误", "服务暂不可用", "参数错误", "非法请求", "访问异常", "课程不存在", "访问受限") ->
                SyncDiagnostic.Reason.Category.LIST_ERROR_MARKER
            hasHint("暂无作业", "没有作业", "当前没有作业", "还没有作业", "暂时没有作业", "无作业", "暂无作业数据") ->
                SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER
            html.trimStart().startsWith('{') && runCatching { Json.parseToJsonElement(html) }.getOrNull() is JsonObject ->
                SyncDiagnostic.Reason.Category.LIST_JSON
            else -> SyncDiagnostic.Reason.Category.LIST_CONTAINER
        }
    }

    data class WorkDetail(val deadline: Long, val deadlineText: String)

    fun parseWorkDetail(html: String, published: String = ""): WorkDetail {
        val text = Jsoup.parse(html).text()
        val publishedDate = publicationDate.find(published)?.groupValues?.get(1)?.let {
            parseDateTime("$it 00:00", null)?.toLocalDate()
        }
        val start = startField.find(text)?.groupValues?.get(1)?.let { parseDateTime(it, publishedDate) }
        val raw = endField.find(text)?.groupValues?.get(1).orEmpty()
        val deadline = parseDateTime(raw, start?.toLocalDate() ?: publishedDate)
        val noDeadline = Regex("(?:截止时间|结束时间)\\s*[:：]?\\s*(?:长期有效|不限|无)(?=\\s|$|[，。])").containsMatchIn(text)
        return WorkDetail(
            deadline?.atZone(PLATFORM_ZONE)?.toInstant()?.toEpochMilli() ?: 0,
            if (deadline == null && raw.isNotEmpty() && datePart.matchEntire(raw)?.groupValues?.get(1).isNullOrEmpty()) {
                "$raw（年份未知）"
            } else if (noDeadline) "不限" else "",
        )
    }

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

    fun formatTime(timestamp: Long): String = display.format(java.time.Instant.ofEpochMilli(timestamp))
}
