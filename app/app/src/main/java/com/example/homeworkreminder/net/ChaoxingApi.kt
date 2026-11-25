package com.example.homeworkreminder.net

import android.webkit.CookieManager
import com.example.homeworkreminder.data.Course
import com.example.homeworkreminder.data.HomeworkTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

internal const val LOGIN_URL = "https://passport2.chaoxing.com/login?fid=&newversion=true&refer=https%3A%2F%2Fi.chaoxing.com"
internal val COURSE_URL = "$MOOC_API/mycourse/backclazzdata?view=json&getTchClazzType=1&mcode=".toHttpUrl()

internal class LoginRequired : IOException()
internal open class UnrecognizedPage : IOException()
internal class UnrecognizedRedirect : UnrecognizedPage()

internal fun accountId(cookie: String?): String? = cookie?.split(';')?.firstNotNullOfOrNull {
    it.trim().takeIf { part -> part.startsWith("_uid=") }?.substringAfter('=')?.takeIf(String::isNotBlank)
}

internal fun currentAccount(): String? = accountId(CookieManager.getInstance().getCookie(COURSE_URL.toString()))

internal class ChaoxingApi(private val load: suspend (HttpUrl) -> String) {
    companion object {
        fun forAndroid(userAgent: String, onRedirect: () -> Unit = {}) =
            ChaoxingApi { loadChaoxingPage(it, userAgent, onRedirect) }
    }

    data class Snapshot(val courses: Int, val tasks: List<HomeworkTask>)

    suspend fun fetchCourses(): List<Course> = parseCourses(load(COURSE_URL))

    internal suspend fun fetchWorkList(course: Course): List<HomeworkTask> {
        val url = "$MOOC_API/phone/moocAnalysis/workList".toHttpUrl().newBuilder()
            .addQueryParameter("courseId", course.courseId)
            .addQueryParameter("classId", course.classId).build()
        return HtmlParsers.parseWorkList(load(url), course.courseId, course.classId, course.name)
    }

    suspend fun fetch(): Snapshot {
        val courses = fetchCourses()
        val tasks = linkedMapOf<String, HomeworkTask>()
        for ((index, course) in courses.withIndex()) {
            coroutineContext.ensureActive()
            val rows = readPart(SyncDiagnostic.Stage.WORK_LIST, index, courses.size) { fetchWorkList(course) }
            rows.filter(HomeworkTask::isTodo).forEach { tasks.putIfAbsent(it.key, it) }
        }
        val details = tasks.values.mapIndexed { index, task ->
            coroutineContext.ensureActive()
            if (task.url.isEmpty()) return@mapIndexed task
            readPart(SyncDiagnostic.Stage.WORK_DETAIL, index, tasks.size) {
                val detail = HtmlParsers.parseWorkDetail(load(task.url.toHttpUrl()), task.publishText)
                task.copy(deadline = detail.deadline, deadlineText = detail.deadlineText)
            }
        }
        return Snapshot(courses.size, details.sortedWith(compareBy({ it.deadline.takeIf { at -> at > 0 } ?: Long.MAX_VALUE }, { it.title })))
    }

    private suspend inline fun <T> readPart(
        stage: SyncDiagnostic.Stage,
        index: Int,
        total: Int,
        read: () -> T,
    ): T = try {
        read()
    } catch (error: LoginRequired) {
        throw error
    } catch (error: IOException) {
        coroutineContext.ensureActive()
        throw PartialSync(SyncDiagnostic(stage, index + 1, total, SyncDiagnostic.Reason.from(error)))
    }
}

internal fun parseCourses(body: String): List<Course> {
    val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: throw UnrecognizedPage()
    if (root.string("result") != "1") {
        if (Regex("未登录|请登录|重新登录|登录失效|login", RegexOption.IGNORE_CASE).containsMatchIn(root.string("msg"))) {
            throw LoginRequired()
        }
        throw UnrecognizedPage()
    }
    val channels = root["channelList"] as? JsonArray ?: throw UnrecognizedPage()
    val courses = buildList {
        for (entry in channels) {
            val channel = entry as? JsonObject ?: throw UnrecognizedPage()
            val content = when (val value = channel["content"]) {
                is JsonObject -> value
                is JsonPrimitive -> runCatching { Json.parseToJsonElement(value.content) as? JsonObject }.getOrNull()
                else -> null
            } ?: throw UnrecognizedPage()
            val data = (content["course"] as? JsonObject)?.get("data") as? JsonArray
            if (!data.isNullOrEmpty()) {
                val classId = content.string("id").ifEmpty { channel.string("key") }
                if (classId.isBlank()) throw UnrecognizedPage()
                for (entry in data) {
                    val item = entry as? JsonObject ?: throw UnrecognizedPage()
                    val id = item.string("id")
                    if (id.isBlank()) throw UnrecognizedPage()
                    add(Course(id, classId, item.string("name")))
                }
            } else {
                val id = content.string("id")
                val classes = content["clazz"] as? JsonArray ?: throw UnrecognizedPage()
                if (id.isBlank() || classes.isEmpty()) throw UnrecognizedPage()
                for (entry in classes) {
                    val item = entry as? JsonObject ?: throw UnrecognizedPage()
                    val classId = item.string("id")
                    if (classId.isBlank()) throw UnrecognizedPage()
                    add(Course(id, classId, content.string("name")))
                }
            }
        }
    }
    return courses.distinctBy { it.courseId to it.classId }
}

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.content?.takeUnless { it == "null" }.orEmpty()

private val http = OkHttpClient.Builder()
    .followRedirects(false)
    .callTimeout(20, TimeUnit.SECONDS)
    .build()

private suspend fun loadChaoxingPage(url: HttpUrl, userAgent: String, onRedirect: () -> Unit): String = runInterruptible(Dispatchers.IO) {
    var target = url
    val cookies = CookieManager.getInstance()
    repeat(5) {
        if (target.host == "passport2.chaoxing.com" || target.host == "passport2-api.chaoxing.com") throw LoginRequired()
        if (!target.isHttps || target.port != 443 || target.host !in MOOC_HOSTS ||
            target.username.isNotEmpty() || target.password.isNotEmpty()
        ) throw UnrecognizedRedirect()
        val request = Request.Builder().url(target).header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("User-Agent", userAgent)
            .header("Referer", if (target.encodedPath == COURSE_URL.encodedPath) "https://i.chaoxing.com/" else "https://mooc1.chaoxing.com/")
        cookies.getCookie(target.toString())?.takeIf(String::isNotBlank)?.let { request.header("Cookie", it) }
        http.newCall(request.build()).execute().use { response ->
            if (response.code == 401) throw LoginRequired()
            if (response.isRedirect) {
                onRedirect()
                target = response.header("Location")?.let(target::resolve) ?: throw UnrecognizedRedirect()
            } else {
                if (!response.isSuccessful) throw HttpStatusFailure(response.code)
                val body = response.body?.string() ?: throw UnrecognizedPage()
                if (body.contains("id=\"loginForm\"") || body.contains("id=\"pwd\"") && body.contains("passport2.chaoxing.com")) {
                    throw LoginRequired()
                }
                return@runInterruptible body
            }
        }
    }
    throw UnrecognizedRedirect()
}
