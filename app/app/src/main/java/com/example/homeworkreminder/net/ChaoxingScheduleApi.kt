package com.example.homeworkreminder.net

import android.webkit.CookieManager
import com.example.homeworkreminder.schedule.PeriodDto
import com.example.homeworkreminder.schedule.ScheduleImport
import com.example.homeworkreminder.schedule.ScheduleRecord
import com.example.homeworkreminder.schedule.ScheduleReview
import com.example.homeworkreminder.schedule.SchoolPeriods
import com.example.homeworkreminder.schedule.schoolPeriodDtos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.coroutineContext

private const val SCHEDULE_URL = "https://kb.chaoxing.com/pc/curriculum/getMyLessons"
private const val MAX_ONLINE_WEEKS = 60
private const val MAX_ONLINE_RECORDS = 2000

internal data class OnlineScheduleProgress(val week: Int, val totalWeeks: Int)

/**
 * 学习通只读课表读取器。
 *
 * 每次调用执行一次完整学期读取：先请求第 1 周，再逐周请求到 maxWeek。
 * 不跨周合并课程；每条接口返回的课程都保留为独立的 [ScheduleRecord]，
 * 因此服务器下发的每个周次和每次教室/教师变化都不会被覆盖。
 */
internal class ChaoxingScheduleApi(private val userAgent: String) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchOnce(onProgress: (OnlineScheduleProgress) -> Unit = {}): ScheduleReview {
        coroutineContext.ensureActive()
        val first = postWeek(1)
        val curriculum = first.obj("data")?.obj("curriculum")
            ?: throw UnrecognizedPage()
        val maxWeek = curriculum.int("maxWeek")
        if (maxWeek !in 1..MAX_ONLINE_WEEKS) {
            throw IOException("学习通课表的学期周数无效：$maxWeek。")
        }

        val records = buildList {
            onProgress(OnlineScheduleProgress(1, maxWeek))
            addAll(parseLessons(first, 1))
            for (week in 2..maxWeek) {
                coroutineContext.ensureActive()
                onProgress(OnlineScheduleProgress(week, maxWeek))
                addAll(parseLessons(postWeek(week), week))
                if (size > MAX_ONLINE_RECORDS) throw IOException("在线课表记录超过 $MAX_ONLINE_RECORDS 条。")
            }
        }
        val review = ScheduleReview(
            term = curriculum.termLabel(),
            termStart = curriculum.firstWeekDate(),
            totalWeeks = maxWeek,
            periods = schoolPeriodDtos(),
            records = records,
            duplicateCount = 0,
        )
        return ScheduleImport.normalizeStored(review)
    }

    private suspend fun postWeek(week: Int): JsonObject = runInterruptible(Dispatchers.IO) {
        val target = SCHEDULE_URL.toHttpUrl()
        val request = Request.Builder()
            .url(target)
            .post(FormBody.Builder().add("week", week.toString()).build())
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", "https://kb.chaoxing.com/")
            .header("User-Agent", userAgent)
            .apply {
                CookieManager.getInstance().getCookie(target.toString())
                    ?.takeIf(String::isNotBlank)
                    ?.let { header("Cookie", it) }
            }
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (response.isRedirect) {
                val location = response.header("Location").orEmpty()
                if (location.contains("passport2.chaoxing.com", ignoreCase = true)) throw LoginRequired()
                throw UnrecognizedRedirect()
            }
            if (response.code == 401 || response.code == 403) throw LoginRequired()
            if (!response.isSuccessful) throw HttpStatusFailure(response.code)
            val body = response.body?.string().orEmpty()
            val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
                ?: throw UnrecognizedPage()
            if (root.string("result") != "1") {
                if (Regex("未登录|请登录|登录失效|login", RegexOption.IGNORE_CASE)
                        .containsMatchIn(root.string("msg"))) throw LoginRequired()
                throw IOException("学习通课表接口返回失败：${root.string("msg").ifBlank { "未知错误" }}")
            }
            root
        }
    }

    private fun parseLessons(root: JsonObject, week: Int): List<ScheduleRecord> {
        val lessons = root.obj("data")?.array("lessonArray").orEmpty()
        return lessons.mapNotNull { element ->
            val lesson = element as? JsonObject ?: return@mapNotNull null
            val name = lesson.string("name").ifBlank { lesson.string("displayCourseName") }
            val teacher = lesson.string("teacherName").ifBlank { lesson.string("teacher") }
            val room = lesson.string("location").ifBlank { lesson.string("onlineLocation") }
            val day = lesson.int("dayOfWeek")
            val from = lesson.int("beginNumber")
            val length = lesson.int("length").coerceAtLeast(1)
            val to = if (from > 0) from + length - 1 else 0
            val issues = buildList {
                if (name.isBlank()) add("缺少课程名")
                if (day !in 1..7) add("星期无效")
                if (from !in 1..SchoolPeriods.count || to !in from..SchoolPeriods.count) add("节次超出本应用支持范围")
            }
            ScheduleRecord(
                name = name,
                code = lesson.string("lessonId").ifBlank { lesson.string("id") },
                teacher = teacher,
                room = room,
                day = day,
                from = from,
                to = to,
                weeks = listOf(week),
                raw = lesson.toString(),
                error = issues.joinToString("；"),
            )
        }
    }

    private fun JsonObject.termLabel(): String {
        val schoolYear = string("schoolYear").trim()
        val semester = string("semester").trim()
        if (schoolYear.isNotBlank() && semester.isNotBlank()) return "$schoolYear-$semester"
        return string("termName").ifBlank { "学习通在线课表" }
    }

    private fun JsonObject.firstWeekDate(): String? {
        val raw = string("firstWeekDate").ifBlank { string("firstWeekDateReal") }
        if (raw.isBlank()) return null
        raw.toLongOrNull()?.let { millis ->
            return runCatching {
                Instant.ofEpochMilli(millis).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString()
            }.getOrNull()
        }
        return runCatching { LocalDate.parse(raw).toString() }.getOrNull()
    }

    private fun JsonObject.string(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeUnless { it == "null" }.orEmpty()

    private fun JsonObject.int(key: String): Int = string(key).toIntOrNull() ?: 0
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.array(key: String) = (this[key] as? kotlinx.serialization.json.JsonArray).orEmpty()
}

private val httpClient = okhttp3.OkHttpClient.Builder()
    .followRedirects(false)
    .callTimeout(java.util.concurrent.TimeUnit.SECONDS.toMillis(20), java.util.concurrent.TimeUnit.MILLISECONDS)
    .build()
