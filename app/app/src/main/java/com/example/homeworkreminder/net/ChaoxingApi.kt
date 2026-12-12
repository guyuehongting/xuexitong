package com.example.homeworkreminder.net

import android.webkit.CookieManager
import com.example.homeworkreminder.data.Course
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.HomeworkTask
import com.example.homeworkreminder.data.Notice
import com.example.homeworkreminder.data.TaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

internal const val LOGIN_URL = "https://passport2.chaoxing.com/login?fid=&newversion=true&refer=https%3A%2F%2Fi.chaoxing.com"

/** 登录会话仍用 mooc1-api 的 cookie 判断账号；作业与课程都改走 courselisthead 的官方页面。 */
internal val COURSE_URL = "$MOOC_API/mycourse/backclazzdata?view=json&getTchClazzType=1&mcode=".toHttpUrl()

/** courselisthead「我学的课」标签页自己请求的课程片段（type=2 表示我学的课）。 */
internal val COURSE_LIST_URL = ("https://mooc1.chaoxing.com/mooc-ans/course/phone/courselistdata" +
    "?courseFolderId=0&isFiled=0&query=&type=2&queryFile=").toHttpUrl()

/** 官方「任务 → 作业/考试」打开的作业列表页。 */
internal val WORK_LIST_URL = "https://mooc1.chaoxing.com/work/task-list".toHttpUrl()
/** 考试列表页。与作业列表是两个接口，页面里“考试”页签就是跳到这里。 */
internal val EXAM_LIST_URL = "https://mooc1.chaoxing.com/exam-ans/exam/phone/task-list".toHttpUrl()

internal val INTERACTION_URL = "https://mooc1.chaoxing.com/visit/interaction".toHttpUrl()
private val ACTIVITY_LIST_URL = "https://widget-course.chaoxing.com/widget/weixin/stucourse/activelist".toHttpUrl()
private const val ACTIVITY_TYPES = "2,4,5,11,23,42,43,14,51,35,44,48,64,69,57,59,74,77,80"
private val interactionFid = Regex("""\bfid["'\s:=]{1,12}([0-9]+)""")

internal class LoginRequired : IOException()
internal class HomeworkSessionChanged : IOException()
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
    private val loadNoticePage: suspend (HttpUrl) -> String = load,
) {
    private var fid: String? = null
    private val fidLock = Mutex()
    internal var listStructure: SyncDiagnostic.ListStructure? = null
        private set
    companion object {
        fun forAndroid(
            userAgent: String,
            onRedirect: () -> Unit = {},
            onResponse: (WorkListResponse) -> Unit = {},
            onAnswerLink: (String) -> Unit = {},
            stillCurrent: () -> Boolean = { true },
        ) = ChaoxingApi(
            load = { loadChaoxingPage(it, userAgent, stillCurrent, onRedirect, onResponse).body },
            loadDetailPage = { loadChaoxingPage(it, userAgent, stillCurrent) },
            loadNoticePage = { loadChaoxingPage(it, userAgent, stillCurrent, keepPage = true).body },
            onAnswerLink = onAnswerLink,
        )
    }

    data class Snapshot(
        val courses: Int,
        val tasks: List<HomeworkTask>,
        val syncedAtMillis: Long = 0,
        val unavailableDetails: Set<String> = emptySet(),
    )

    data class Progress(val stage: SyncDiagnostic.Stage?, val index: Int = 0, val total: Int = 0) {
        fun displayText(): String = when (stage) {
            null -> "正在读取课程列表"
            SyncDiagnostic.Stage.WORK_LIST -> "正在读取第 $index/$total 门课"
            SyncDiagnostic.Stage.WORK_DETAIL -> "正在核对 $total 项详情"
        }
    }

    suspend fun fetchCourses(): List<Course> = fetchCourses(load)

    internal suspend fun fetchNoticeCourses(): List<Course> = fetchCourses(loadNoticePage)

    internal suspend fun fetchCourseActivities(course: Course): List<Notice> {
        // 并发读取活动时共享一次机构编号查询，避免每门课各发一个前置请求。
        val institution = fidLock.withLock {
            fid ?: (interactionFid.find(loadNoticePage(INTERACTION_URL))?.groupValues?.get(1)
                ?: throw UnrecognizedPage()).also { fid = it }
        }
        val url = ACTIVITY_LIST_URL.newBuilder()
            .addQueryParameter("DB_STRATEGY", "COURSEID")
            .addQueryParameter("STRATEGY_PARA", "courseId")
            .addQueryParameter("fid", institution)
            .addQueryParameter("courseId", course.courseId)
            .addQueryParameter("classId", course.classId)
            .addQueryParameter("activeTypes", ACTIVITY_TYPES)
            .addQueryParameter("cpi", course.cpi)
            .build()
        val json = loadNoticePage(url)
        // 用请求中的课程参数定位列表页，活动行无需提供详情链接。
        return withContext(Dispatchers.Default) {
            parseCourseActivities(json, course.name, nowMillis(), course.courseId, course.classId, course.cpi)
        }
    }

    private suspend fun fetchCourses(loadPage: suspend (HttpUrl) -> String): List<Course> {
        val html = loadPage(COURSE_LIST_URL)
        return withContext(Dispatchers.Default) { parseCourseList(html) }
    }

    private fun workListUrl(course: Course, page: Int): HttpUrl {
        val builder = WORK_LIST_URL.newBuilder()
            .addQueryParameter("courseId", course.courseId)
            .addQueryParameter("classId", course.classId)
            .addQueryParameter("vx", "1")
        if (page > 1) builder.addQueryParameter("pageNum", page.toString())
        return builder.build()
    }

    internal suspend fun fetchWorkList(course: Course): List<HomeworkTask> = fetchWorkList(course) { listStructure = it }

    private suspend fun fetchWorkList(course: Course, structure: (SyncDiagnostic.ListStructure?) -> Unit): List<HomeworkTask> =
        fetchTaskPages(course, HomeworkTask::key, { a, b -> a.status != b.status }) { url -> loadWorkList(url, course, structure) }

    internal suspend fun recoverHomeworkDetail(account: String, entry: HomeworkCache.Entry): HomeworkTask? {
        val id = entry.reminderId ?: return null
        val courseId = entry.courseId ?: return null
        return try {
            // 缺班级 ID 的旧记录也只查同一课程，稳定作业 ID 会区分平行班。
            val courses = fetchCourses().filter { it.courseId == courseId && (entry.classId == null || it.classId == entry.classId) }
            courses.firstNotNullOfOrNull { course ->
                fetchWorkList(course).firstOrNull { task ->
                    HomeworkCache.reminderKey(account, task.key) == id && task.mobileDetailUrl != null
                }
            }
        } catch (failure: HomeworkSessionChanged) {
            throw failure
        } catch (_: IOException) {
            coroutineContext.ensureActive()
            // 单课结果只用于补链接，接口错误由已有全量同步处理。
            null
        }
    }

    /**
     * 考试列表。真实入口是 /exam-ans/exam/phone/task-list（/mooc-ans/... 会 302 过来，
     * 而 loadChaoxingPage 对路径变化会当作未知跳转，所以直接写最终地址）。
     */
    internal suspend fun fetchCourseExams(course: Course): List<Notice> {
        val url = EXAM_LIST_URL.newBuilder()
            .addQueryParameter("courseId", course.courseId)
            .addQueryParameter("classId", course.classId)
            .addQueryParameter("cpi", course.cpi)
            .build()
        val html = loadNoticePage(url)
        return withContext(Dispatchers.Default) { HtmlParsers.parseExamNotices(html, course) }
    }

    private suspend fun <T : Any> fetchTaskPages(
        course: Course,
        key: (T) -> String,
        conflicts: (T, T) -> Boolean,
        loadPage: suspend (HttpUrl) -> HtmlParsers.TaskListPage<T>,
    ): List<T> {
        val page = loadPage(workListUrl(course, 1))
        if (page.empty) return emptyList()
        // 第 1 页的 #totalPage 是唯一的完整根证据；缺失就不宣称读完了。
        if (page.totalPage < 1) throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_INCOMPLETE)
        val tasks = linkedMapOf<String, T>()
        fun merge(rows: List<T>) {
            for (task in rows) {
                val previous = tasks.putIfAbsent(key(task), task)
                if (previous != null && conflicts(previous, task)) {
                    throw UnrecognizedWorkList(SyncDiagnostic.Reason.Category.LIST_STATUS_CONFLICT)
                }
            }
        }
        merge(page.tasks)
        for (number in 2..page.totalPage) {
            val next = loadPage(workListUrl(course, number))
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

    private suspend fun loadWorkList(
        url: HttpUrl, course: Course, structure: (SyncDiagnostic.ListStructure?) -> Unit,
    ): HtmlParsers.TaskListPage<HomeworkTask> {
        structure(null)
        val html = load(url)
        return withContext(Dispatchers.Default) {
            HtmlParsers.parseTaskListPage(html, course.courseId, course.classId, course.name, url.toString()) {
                structure(it)
            }
        }
    }

    suspend fun fetch(): Snapshot = fetch {}

    suspend fun fetch(onProgress: (Progress) -> Unit): Snapshot {
        coroutineContext.ensureActive()
        onProgress(Progress(null))
        // 并发读取时结构快照由失败的那门课覆盖，开头先清掉上一次的值，
        // 否则本次报错会带上一次同步的 goTask 统计，看起来像本次结果。
        listStructure = null
        val courses = fetchCourses()
        val tasks = linkedMapOf<String, HomeworkTask>()
        suspend fun readCourse(index: Int): List<HomeworkTask> {
            coroutineContext.ensureActive()
            onProgress(Progress(SyncDiagnostic.Stage.WORK_LIST, index + 1, courses.size))
            var structure: SyncDiagnostic.ListStructure? = null
            return try {
                readPart(SyncDiagnostic.Stage.WORK_LIST, index, courses.size) { fetchWorkList(courses[index]) { structure = it } }
            } catch (failure: PartialSync) {
                listStructure = structure
                throw failure
            }
        }
        fun merge(rows: List<HomeworkTask>) {
            rows.filter { it.isTodo || it.status == TaskStatus.EXPIRED.name }.forEach { tasks.putIfAbsent(it.key, it) }
        }
        var index = 0
        var serial = false
        while (index < courses.size) {
            // 429 会取消同轮请求并等待它退出，避免串行重试时还有并发分页。
            val end = minOf(index + 2, courses.size)
            val rows = if (serial) listOf(readCourse(index)) else try {
                coroutineScope { (index until end).map { current -> async { readCourse(current) } }.awaitAll() }
            } catch (failure: PartialSync) {
                if (failure.diagnostic.reason != SyncDiagnostic.Reason.HttpStatus(429)) throw failure
                serial = true
                continue
            }
            // 按原课程顺序合并，保留 putIfAbsent 的首条优先语义。
            rows.forEach(::merge)
            index += rows.size
        }
        val needsDetails = tasks.values.filter { it.isTodo }
        val details = if (needsDetails.isEmpty()) emptyList() else {
            listStructure = null
            onProgress(Progress(SyncDiagnostic.Stage.WORK_DETAIL, total = needsDetails.size))
            fetchDetails(needsDetails)
        }
        val unavailableDetails = mutableSetOf<String>()
        for ((index, task) in needsDetails.withIndex()) {
            val detail = details[index]
            if (detail == null) unavailableDetails += task.key else tasks[task.key] = detail
        }
        coroutineContext.ensureActive()
        val syncedAt = nowMillis()
        return Snapshot(
            courses.size,
            tasks.values.sortedWith(compareBy({ it.deadline.takeIf { at -> at > 0 } ?: Long.MAX_VALUE }, { it.title })),
            syncedAtMillis = syncedAt,
            unavailableDetails = unavailableDetails,
        )
    }

    private suspend fun fetchDetails(tasks: List<HomeworkTask>): List<HomeworkTask?> = coroutineScope {
        val next = AtomicInteger()
        val details = arrayOfNulls<HomeworkTask>(tasks.size)
        // 详情独立限并发，每个工作协程读完一项才领取下一项。
        List(minOf(2, tasks.size)) {
            async {
                while (true) {
                    ensureActive()
                    val index = next.getAndIncrement()
                    if (index >= tasks.size) break
                    try {
                        details[index] = readPart(SyncDiagnostic.Stage.WORK_DETAIL, index, tasks.size) {
                            fetchDetail(tasks[index])
                        }
                    } catch (failure: PartialSync) {
                        if (failure.diagnostic.reason == SyncDiagnostic.Reason.HttpStatus(429)) throw failure
                        onAnswerLink("DETAIL_SKIPPED")
                    }
                }
            }
        }.awaitAll()
        details.toList()
    }

    private suspend fun fetchDetail(task: HomeworkTask): HomeworkTask {
        val source = task.mobileDetailUrl ?: task.url
        val request = source.toHttpUrl()
        val loaded = loadDetailPage?.invoke(request) ?: LoadedPage(load(request), source)
        return withContext(Dispatchers.Default) {
            val html = loaded.body
            val redirectedDetail = verifiedDetailRedirect(source, loaded.finalUrl)
            onAnswerLink(if (redirectedDetail != null) "DETAIL_RESPONSE_PHONE_MATCH"
                else if (source == loaded.finalUrl) "DETAIL_RESPONSE_UNCHANGED" else "DETAIL_RESPONSE_REDIRECT_UNVERIFIED")
            val detail = HtmlParsers.parseWorkDetail(html, task.publishText, nowMillis(), task.remainingMillis)
            val mobileDetail = task.mobileDetailUrl ?: redirectedDetail
            val answer = WorkAnswerLink.extract(html, loaded.finalUrl)
            onAnswerLink("ANSWER_LINK_${answer.outcome.name}")
            task.copy(
                deadline = if (detail.deadline > 0 || detail.deadlineText == "不限") detail.deadline else task.deadline,
                deadlineText = detail.deadlineText.ifBlank { task.deadlineText },
                mobileDetailUrl = mobileDetail,
                answerUrl = com.example.homeworkreminder.ui.HomeworkPage.verifiedPhoneAnswer(
                    loaded.finalUrl.takeIf { it == mobileDetail }, answer.url,
                ).orEmpty(),
            )
        }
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
    } catch (error: HomeworkSessionChanged) {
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
        // cpi 多在 li 属性上，也有页面塞进课程链接；两处都取不到就留空，退回旧行为。
        val cpi = item.attr("cpi").trim().ifEmpty {
            // 首条链接可能是课程封面，继续查找才能拿到活动接口需要的 cpi。
            item.select("a[href]").firstNotNullOfOrNull { link ->
                CPI_IN_HREF.find(link.attr("href"))?.groupValues?.get(1)
            }.orEmpty()
        }
        Course(courseId, classId, name, cpi)
    }
    // 空的课程片段无法区分“没有课”与“页面未加载”，不拿它覆盖旧结果。
    if (courses.isEmpty()) throw UnrecognizedPage()
    // 保留首条的顺序和字段，只用后续重复条目的有效 cpi 补齐缺失值。
    return courses.groupBy { it.courseId to it.classId }.values.map { duplicates ->
        val first = duplicates.first()
        val cpi = duplicates.firstOrNull { it.cpi.isNotBlank() }?.cpi
        if (first.cpi.isEmpty() && cpi != null) first.copy(cpi = cpi) else first
    }
}

// 活动列表接口不带 cpi 时服务端多半只回空列表，所以要从各种写法的课程链接里把这个值挖出来。
private val CPI_IN_HREF = Regex("""(?:[?&]|%3F|%26)cpi(?:=|%3D)([0-9]+)(?=$|[&#]|%26|%23)""", RegexOption.IGNORE_CASE)

private val http = OkHttpClient.Builder()
    .followRedirects(false)
    .callTimeout(45, TimeUnit.SECONDS)
    .build()

private suspend fun loadChaoxingPage(
    url: HttpUrl,
    userAgent: String,
    stillCurrent: () -> Boolean,
    onRedirect: () -> Unit = {},
    onResponse: (WorkListResponse) -> Unit = {},
    keepPage: Boolean = false,
): LoadedPage = withContext(Dispatchers.IO) {
    var target = url
    val cookies = CookieManager.getInstance()
    repeat(5) {
        coroutineContext.ensureActive()
        if (!stillCurrent()) throw HomeworkSessionChanged()
        if (target.host == "passport2.chaoxing.com" || target.host == "passport2-api.chaoxing.com") throw LoginRequired()
        if (keepPage && (target.encodedPath != url.encodedPath || target.encodedQuery != url.encodedQuery)) {
            throw UnrecognizedRedirect()
        }
        // 活动域名只用于活动列表请求，其他页面仍使用原有的课程域名校验。
        val activityPage = url.host == ACTIVITY_LIST_URL.host && target.host == ACTIVITY_LIST_URL.host &&
            target.encodedPath == ACTIVITY_LIST_URL.encodedPath
        if (!target.isHttps || target.port != 443 || (target.host !in MOOC_HOSTS && !activityPage) ||
            target.username.isNotEmpty() || target.password.isNotEmpty()
        ) throw UnrecognizedRedirect()
        val request = Request.Builder().url(target).header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("User-Agent", userAgent)
            .header("Referer", if (target.encodedPath == COURSE_URL.encodedPath) "https://i.chaoxing.com/" else "https://mooc1.chaoxing.com/")
        cookies.getCookie(target.toString())?.takeIf(String::isNotBlank)?.let { request.header("Cookie", it) }
        if (!stillCurrent()) throw HomeworkSessionChanged()
        val response = http.newCall(request.build()).awaitPage()
        if (!stillCurrent()) throw HomeworkSessionChanged()
        onResponse(response.metadata)
        if (response.metadata.status == 401) throw LoginRequired()
        if (response.redirected) {
            onRedirect()
            target = response.location?.let(target::resolve) ?: throw UnrecognizedRedirect()
        } else {
            if (response.metadata.status !in 200..299) throw HttpStatusFailure(response.metadata.status)
            val body = response.body ?: throw UnrecognizedPage()
            if (body.contains("id=\"loginForm\"") || body.contains("id=\"pwd\"") && body.contains("passport2.chaoxing.com")) {
                throw LoginRequired()
            }
            return@withContext LoadedPage(body, target.toString())
        }
    }
    throw UnrecognizedRedirect()
}

private data class PageResponse(
    val metadata: WorkListResponse,
    val redirected: Boolean,
    val location: String?,
    val body: String?,
)

private suspend fun Call.awaitPage(): PageResponse = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            val page = try {
                response.use {
                    if (!continuation.isActive) return
                    it.readPage()
                }
            } catch (error: IOException) {
                continuation.resumeWith(Result.failure(error))
                return
            }
            continuation.resumeWith(Result.success(page))
        }
    })
}

private fun Response.readPage(): PageResponse {
    val content = body?.contentType()
    val media = when {
        content == null -> WorkListResponse.Media.UNSPECIFIED
        content.type == "text" && content.subtype == "html" ||
            content.type == "application" && content.subtype == "xhtml+xml" -> WorkListResponse.Media.HTML
        content.type == "application" && (content.subtype == "json" || content.subtype.endsWith("+json")) -> WorkListResponse.Media.JSON
        else -> WorkListResponse.Media.OTHER
    }
    return PageResponse(WorkListResponse(code, media), isRedirect, header("Location"),
        if (isSuccessful) body?.string() else null)
}
