package com.example.homeworkreminder.net

import android.webkit.CookieManager
import com.example.homeworkreminder.data.Course
import com.example.homeworkreminder.data.HomeworkTask
import com.example.homeworkreminder.data.TaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

internal const val LOGIN_URL = "https://passport2.chaoxing.com/login?fid=&newversion=true&refer=https%3A%2F%2Fi.chaoxing.com"

/** 登录会话仍用 mooc1-api 的 cookie 判断账号；作业与课程都改走 courselisthead 的官方页面。 */
internal val COURSE_URL = "$MOOC_API/mycourse/backclazzdata?view=json&getTchClazzType=1&mcode=".toHttpUrl()

/** courselisthead「我学的课」标签页自己请求的课程片段（type=2 表示我学的课）。 */
internal val COURSE_LIST_URL = ("https://mooc1.chaoxing.com/mooc-ans/course/phone/courselistdata" +
    "?courseFolderId=0&isFiled=0&query=&type=2&queryFile=").toHttpUrl()

/** 官方「任务 → 作业/考试」打开的作业列表页。 */
internal val WORK_LIST_URL = "https://mooc1.chaoxing.com/work/task-list".toHttpUrl()

internal class LoginRequired : IOException()
internal open class UnrecognizedPage : IOException()
internal class UnrecognizedRedirect : UnrecognizedPage()

/** 一次页面响应的事实元信息，只用于同步诊断展示。 */
internal data class WorkListResponse(val status: Int, val media: Media) {
    enum class Media(val label: String) { HTML("HTML"), JSON("JSON"), OTHER("其他"), UNSPECIFIED("未声明") }
}

internal fun accountId(cookie: String?): String? = cookie?.split(';')?.firstNotNullOfOrNull {
    it.trim().takeIf { part -> part.startsWith("_uid=") }?.substringAfter('=')?.takeIf(String::isNotBlank)
}

internal fun currentAccount(): String? = accountId(CookieManager.getInstance().getCookie(COURSE_URL.toString()))

internal data class LoadedPage(val body: String, val finalUrl: String)

internal class ChaoxingApi(
    private val load: suspend (HttpUrl) -> String,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val onAnswerLink: (String) -> Unit = {},
    private val loadDetailPage: (suspend (HttpUrl) -> LoadedPage)? = null,
) {
    internal var listStructure: SyncDiagnostic.ListStructure? = null
        private set
    companion object {
        fun forAndroid(
            userAgent: String,
            onRedirect: () -> Unit = {},
            onResponse: (WorkListResponse) -> Unit = {},
            onAnswerLink: (String) -> Unit = {},
        ) = ChaoxingApi(
            load = { loadChaoxingPage(it, userAgent, onRedirect, onResponse).body },
            loadDetailPage = { loadChaoxingPage(it, userAgent, onRedirect, onResponse) },
            onAnswerLink = onAnswerLink,
        )
    }

    data class Snapshot(val courses: Int, val tasks: List<HomeworkTask>, val syncedAtMillis: Long = 0)

    data class Progress(val stage: SyncDiagnostic.Stage?, val index: Int = 0, val total: Int = 0) {
        fun displayText(): String = when (stage) {
            null -> "正在读取课程列表"
            SyncDiagnostic.Stage.WORK_LIST -> "正在读取第 $index/$total 门课"
            SyncDiagnostic.Stage.WORK_DETAIL -> "正在读取第 $index/$total 项详情"
        }
    }

    suspend fun fetchCourses(): List<Course> = parseCourseList(load(COURSE_LIST_URL))

    private fun workListUrl(course: Course, page: Int): HttpUrl {
        val builder = WORK_LIST_URL.newBuilder()
            .addQueryParameter("courseId", course.courseId)
            .addQueryParameter("classId", course.classId)
            .addQueryParameter("vx", "1")
        if (page > 1) builder.addQueryParameter("pageNum", page.toString())
        return builder.build()
    }

    internal suspend fun fetchWorkList(course: Course): List<HomeworkTask> {
        listStructure = null
        val first = workListUrl(course, 1)
        val html = load(first)
        listStructure = HtmlParsers.listStructure(html)
        val page = HtmlParsers.parseTaskListPage(html, course.courseId, course.classId, course.name, first.toString())
        if (page.empty) return emptyList()
        // 第 1 页的 #totalPage 是唯一的完整根证据；缺失就不宣称读完了。
        if (page.totalPage < 1) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_INCOMPLETE)
        val tasks = linkedMapOf<String, HomeworkTask>()
        fun merge(rows: List<HomeworkTask>) {
            for (task in rows) {
                val previous = tasks.putIfAbsent(task.key, task)
                if (previous != null && previous.status != task.status) {
                    throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_STATUS_CONFLICT)
                }
            }
        }
        merge(page.tasks)
        for (number in 2..page.totalPage) {
            val url = workListUrl(course, number)
            val body = load(url)
            val next = HtmlParsers.parseTaskListPage(body, course.courseId, course.classId, course.name, url.toString())
            if (next.empty || next.tasks.isEmpty()) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_INCOMPLETE)
            if (next.totalPage > 0 && next.totalPage != page.totalPage) {
                throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_INCOMPLETE)
            }
            val before = tasks.size
            merge(next.tasks)
            // 续页没有带出新作业，说明分页没有真正推进（重复返回同一页或空页）。
            if (tasks.size == before) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_INCOMPLETE)
        }
        return tasks.values.toList()
    }

    suspend fun fetch(): Snapshot = fetch {}

    suspend fun fetch(onProgress: (Progress) -> Unit): Snapshot {
        coroutineContext.ensureActive()
        onProgress(Progress(null))
        val courses = fetchCourses()
        val tasks = linkedMapOf<String, HomeworkTask>()
        for ((index, course) in courses.withIndex()) {
            coroutineContext.ensureActive()
            onProgress(Progress(SyncDiagnostic.Stage.WORK_LIST, index + 1, courses.size))
            val rows = readPart(SyncDiagnostic.Stage.WORK_LIST, index, courses.size) { fetchWorkList(course) }
            rows.filter { it.isTodo || it.status == TaskStatus.EXPIRED.name }.forEach { tasks.putIfAbsent(it.key, it) }
        }
        val todo = tasks.values.filter(HomeworkTask::isTodo)
        val details = todo.mapIndexed { index, task ->
            coroutineContext.ensureActive()
            listStructure = null
            onProgress(Progress(SyncDiagnostic.Stage.WORK_DETAIL, index + 1, todo.size))
            // 单项作业详情读不出来时跳过它，而不是让整次同步作废：
            // 详情彼此独立，一个页面读失败不应该让其余作业全部丢失。
            // 代价：被跳过的那项可能停在列表页的“未知截止时间”，需要用户点开确认。
            try {
                readPart(SyncDiagnostic.Stage.WORK_DETAIL, index, todo.size) {
                    val request = task.url.toHttpUrl()
                    val loaded = loadDetailPage?.invoke(request) ?: LoadedPage(load(request), task.url)
                    val html = loaded.body
                    val redirectedDetail = verifiedDetailRedirect(task.url, loaded.finalUrl)
                    onAnswerLink(if (redirectedDetail != null) "DETAIL_RESPONSE_PHONE_MATCH"
                        else if (task.url == loaded.finalUrl) "DETAIL_RESPONSE_UNCHANGED" else "DETAIL_RESPONSE_REDIRECT_UNVERIFIED")
                    val detailNow = nowMillis()
                    val detail = HtmlParsers.parseWorkDetail(
                        html, task.publishText, detailNow, task.remainingMillis,
                    )
                    val answer = WorkAnswerLink.extract(html, loaded.finalUrl)
                    onAnswerLink("ANSWER_LINK_${answer.outcome.name}")
                    task.copy(
                        deadline = detail.deadline,
                        deadlineText = detail.deadlineText.ifBlank { task.deadlineText },
                        mobileDetailUrl = task.mobileDetailUrl ?: redirectedDetail,
                        answerUrl = com.example.homeworkreminder.ui.HomeworkPage.verifiedPhoneAnswer(
                            loaded.finalUrl.takeIf { it == (task.mobileDetailUrl ?: redirectedDetail) }, answer.url,
                        ).orEmpty(),
                    )
                }
            } catch (skipped: PartialSync) {
                onAnswerLink("DETAIL_SKIPPED")
                task
            }
        }
        val syncedAt = nowMillis()
        return Snapshot(
            courses.size,
            (details + tasks.values.filterNot(HomeworkTask::isTodo))
                .sortedWith(compareBy({ it.deadline.takeIf { at -> at > 0 } ?: Long.MAX_VALUE }, { it.title })),
            syncedAtMillis = syncedAt,
        )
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

internal fun parseCourseList(html: String): List<Course> {
    if (html.isBlank()) throw UnrecognizedPage()
    val doc = Jsoup.parse(html)
    if (doc.selectFirst("input[type=password]") != null) throw LoginRequired()
    if (Regex("请登录|登录已失效|重新登录").containsMatchIn(doc.text())) throw LoginRequired()
    val courses = doc.select("li[courseid]").map { item ->
        val courseId = item.attr("courseid").trim()
        val classId = item.attr("clazzid").trim()
        // 有课程条目却缺班级编号时不能静默跳过，否则会少读课程。
        if (courseId.isEmpty() || classId.isEmpty()) throw UnrecognizedPage()
        val name = item.selectFirst(".courseName")?.text()?.trim().orEmpty()
        Course(courseId, classId, name)
    }
    // 空的课程片段无法区分“没有课”与“页面未加载”，不拿它覆盖旧结果。
    if (courses.isEmpty()) throw UnrecognizedPage()
    return courses.distinctBy { it.courseId to it.classId }
}

private val http = OkHttpClient.Builder()
    .followRedirects(false)
    .callTimeout(45, TimeUnit.SECONDS)
    .build()

private suspend fun loadChaoxingPage(
    url: HttpUrl,
    userAgent: String,
    onRedirect: () -> Unit,
    onResponse: (WorkListResponse) -> Unit,
): LoadedPage = runInterruptible(Dispatchers.IO) {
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
            val content = response.body?.contentType()
            val media = when {
                content == null -> WorkListResponse.Media.UNSPECIFIED
                content.type == "text" && content.subtype == "html" ||
                    content.type == "application" && content.subtype == "xhtml+xml" -> WorkListResponse.Media.HTML
                content.type == "application" && (content.subtype == "json" || content.subtype.endsWith("+json")) -> WorkListResponse.Media.JSON
                else -> WorkListResponse.Media.OTHER
            }
            onResponse(WorkListResponse(response.code, media))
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
                return@runInterruptible LoadedPage(body, response.request.url.toString())
            }
        }
    }
    throw UnrecognizedRedirect()
}
