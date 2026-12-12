package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Notice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

private const val BACKFILL_WINDOW_MS = 90 * 24 * 60 * 60_000L
private const val MAX_COURSE_ACTIVITIES = 40
private val participationTypes = setOf(2, 42, 43, 51, 57, 59)

internal fun parseCourseActivities(
    json: String,
    courseName: String,
    nowMillis: Long = System.currentTimeMillis(),
    courseId: String? = null,
    classId: String? = null,
    cpi: String? = null,
): List<Notice> {
    val root = try {
        Json.parseToJsonElement(json) as? JsonObject ?: throw UnrecognizedPage()
    } catch (_: IllegalArgumentException) {
        throw UnrecognizedPage()
    }
    if (root.primitive("result")?.intOrNull != 1) throw UnrecognizedPage()
    val activities = (root["data"] as? JsonObject)?.get("activeList") as? JsonArray ?: throw UnrecognizedPage()
    val earliest = nowMillis - BACKFILL_WINDOW_MS
    val typeCounts = mutableMapOf<Int, Int>()
    return activities.asSequence().mapNotNull { element ->
        val row = element as? JsonObject ?: throw UnrecognizedPage()
        val startTime = row.primitive("startTime")?.longOrNull ?: return@mapNotNull null
        if (startTime < earliest) return@mapNotNull null

        val type = row.primitive("activeType")?.intOrNull ?: row.primitive("type")?.intOrNull
        // 不按「是否已参与」过滤：用户要看的就是「11.8签到」这类课程活动。
        // 已结束的旧活动同样入快照，但只有还能动手的（签到进行中/未参与）才值得提醒。
        val status = row.primitive("status")?.intOrNull
        val endTime = row.primitive("endTime")?.longOrNull
        // 只认能确定的「已结束」信号；status 是未知值时当未结束处理，
        // 宁可多弹一次，也别把正在进行的签到当成历史活动洩掉。
        val ended = (endTime != null && endTime < nowMillis) || status == 2
        // attendNum 是全班的参与人数，不是「我参没参」；它只能说明活动已开过了。
        val joined = type in participationTypes && (row.primitive("attendNum")?.intOrNull ?: 0) > 0
        val idField = row["id"]
        if (idField == null || idField == JsonNull) return@mapNotNull null
        val id = row.primitive("id")?.longOrNull?.takeIf { it > 0 } ?: throw UnrecognizedPage()
        type?.let { typeCounts[it] = (typeCounts[it] ?: 0) + 1 }
        startTime to Notice(
            key = "activity:$id",
            title = row.primitive("nameOne")?.contentOrNull.orEmpty().ifBlank { "课程活动" },
            course = courseName,
            timeLabel = row.primitive("nameFour")?.contentOrNull,
            hasStableId = true,
            endTimeMillis = endTime,
            // 详情页要直接说「什么时候开始的」，这里把已经解析出的 startTime 一并存下。
            startTimeMillis = startTime,
            // 已结束、或签到类已参与者不推送；它们仍留在收件箱供翻阅。
            expired = ended || joined,
            courseId = courseId,
            classId = classId,
            cpi = cpi,
            // 详情页必须依据接口给出的类型，缺失时交给点击入口回退。
            activeType = type,
        )
    }.sortedByDescending { it.first }.take(MAX_COURSE_ACTIVITIES).map { it.second }.toList()
}

private fun JsonObject.primitive(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
