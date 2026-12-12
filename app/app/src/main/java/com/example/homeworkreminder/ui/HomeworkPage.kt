package com.example.homeworkreminder.ui

import java.net.URI
import com.example.homeworkreminder.data.isNoticeActivityRoute
import com.example.homeworkreminder.net.MOOC_HOSTS
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object HomeworkPage {
    const val entry = "https://mooc1.chaoxing.com/course/phone/courselisthead"

    fun allowed(url: String?): Boolean = rejection(url) == null

    private fun rejection(url: String?): String? {
        val uri = runCatching { URI(url.orEmpty()) }.getOrNull() ?: return "INVALID_URL"
        val host = uri.host?.lowercase().orEmpty()
        return when {
            !"https".equals(uri.scheme, ignoreCase = true) -> "SCHEME"
            uri.rawUserInfo != null -> "USERINFO"
            uri.port !in setOf(-1, 443) -> "PORT"
            listOf("xuexitong.com", "chaoxing.com").none { host == it || host.endsWith(".$it") } -> "HOST"
            else -> null
        }
    }

    fun noticeTarget(url: String?): String? {
        if (url == null || !allowed(url)) return null
        val target = url.toHttpUrlOrNull() ?: return null
        // 通知携带的是外部入口参数，只接受已知的课程和活动页面。
        val courseList = target.host == "widget-course.chaoxing.com" &&
            target.encodedPath == "/widget/weixin/stucourse/index"
        return target.toString().takeIf { courseList || isNoticeActivityRoute(target) }
    }

    /** 官方作业详情/提交页：列表行给出的入口页，以及手机端答题页。 */
    private val detailPaths = setOf(
        "/mooc-ans/android/mtaskmsgspecial",
        "/work/phone/task-work",
        "/mooc-ans/work/phone/task-work",
        "/mooc-ans/work/doHomeWorkNew",
        "/work/doHomeWorkNew",
        "/mooc-ans/work/selectWorkQuestion",
        "/work/selectWorkQuestion",
    )

    fun detailTarget(url: String?): String? {
        if (!allowed(url)) return null
        val uri = runCatching { URI(url.orEmpty()) }.getOrNull() ?: return null
        if (uri.rawPath.trimEnd('/') !in detailPaths || uri.rawFragment != null) return null
        val target = url?.toHttpUrlOrNull() ?: return null
        if (target.host !in MOOC_HOSTS) return null
        val ids = target.queryParameterValues("taskrefId") + target.queryParameterValues("workId")
        return url.takeIf { ids.size == 1 && !ids.single().isNullOrBlank() }
    }

    /**
     * 是否是站点自己给出的官方答题页：只接受白名单主机上的 https 答题路径，
     * 不改写任何参数，也不推断缺失字段。
     */
    fun isAnswerPage(url: String?): Boolean {
        if (!allowed(url) || url == null) return false
        val target = url.toHttpUrlOrNull() ?: return false
        if (target.host !in MOOC_HOSTS) return false
        return target.encodedPath.trimEnd('/') in answerPaths
    }

    /** 官方手机答题页与答题页；web 端答题页作为有根据的次选。 */
    private val answerPaths = setOf(
        "/mooc-ans/work/phone/doHomeWork",
        "/mooc-ans/work/doHomeWorkNew",
    )

    fun mobileDetail(url: String?): String? = detailTarget(url)?.takeIf { routeLabel(it) == "PHONE_DETAIL" }

    private val detailId = Regex("[A-Za-z0-9_-]+")

    internal data class DetailIds(val courseId: String, val classId: String, val workId: String)

    fun detailIds(url: String?): DetailIds? {
        val target = mobileDetail(url)?.toHttpUrlOrNull() ?: return null
        fun one(vararg keys: String) = keys.flatMap(target::queryParameterValues)
            .singleOrNull()?.takeIf(detailId::matches)
        return DetailIds(one("courseId") ?: return null, one("classId", "clazzId") ?: return null,
            one("taskrefId", "workId") ?: return null)
    }

    fun detailUrl(courseId: String?, classId: String?, workId: String?): String? {
        if (listOf(courseId, classId, workId).any { it == null || !detailId.matches(it) }) return null
        return mobileDetail(okhttp3.HttpUrl.Builder()
            .scheme("https").host("mooc1.chaoxing.com").addPathSegments("work/phone/task-work")
            .addQueryParameter("courseId", courseId).addQueryParameter("classId", classId)
            .addQueryParameter("taskrefId", workId).build().toString())
    }

    fun verifiedPhoneAnswer(detail: String?, answer: String?): String? {
        val source = mobileDetail(detail)?.toHttpUrlOrNull() ?: return null
        if (routeLabel(answer) != "PHONE_ANSWER") return null
        val target = answer?.toHttpUrlOrNull() ?: return null
        if (target.host != source.host || target.fragment != null || target.queryParameterValues("workId").size != 1) return null
        fun identity(url: okhttp3.HttpUrl): List<String>? {
            fun one(vararg keys: String) = keys.flatMap(url::queryParameterValues).singleOrNull()?.takeIf(String::isNotBlank)
            return listOf(one("courseId") ?: return null, one("classId", "clazzId") ?: return null,
                one("taskrefId", "workId") ?: return null)
        }
        val expected = identity(source) ?: return null
        return answer.takeIf { identity(target) == expected }
    }

    fun selectMobileDetail(candidates: List<String>, course: String, clazz: String, work: String?): String? {
        if (work.isNullOrBlank()) return null
        return candidates.distinct().filter { raw ->
            val url = mobileDetail(raw)?.toHttpUrlOrNull() ?: return@filter false
            url.queryParameterValues("courseId").singleOrNull() == course &&
                (url.queryParameterValues("classId") + url.queryParameterValues("clazzId")).singleOrNull() == clazz &&
                (url.queryParameterValues("taskrefId") + url.queryParameterValues("workId")).singleOrNull() == work
        }.singleOrNull()
    }

    /** Fixed labels only: never emit the host, path, or query from a page. */
    fun routeLabel(url: String?): String {
        if (!allowed(url)) return "OTHER"
        val target = url?.toHttpUrlOrNull() ?: return "OTHER"
        if (target.host !in MOOC_HOSTS) return "OTHER"
        return when (target.encodedPath.trimEnd('/')) {
            "/mooc-ans/android/mtaskmsgspecial" -> "LEGACY_DETAIL"
            "/work/phone/task-work", "/mooc-ans/work/phone/task-work" -> "PHONE_DETAIL"
            "/mooc-ans/work/phone/doHomeWork" -> "PHONE_ANSWER"
            "/mooc-ans/work/doHomeWorkNew", "/work/doHomeWorkNew" -> "WEB_ANSWER"
            else -> "OTHER"
        }
    }

    /** Only emit a fixed set of public endpoint components; unknown paths may contain identifiers. */
    fun diagnosticTarget(url: String?): String {
        if (!allowed(url)) return "REDACTED"
        val target = url?.toHttpUrlOrNull() ?: return "REDACTED"
        if (target.host !in MOOC_HOSTS) return "REDACTED"
        val path = target.encodedPath.trimEnd('/')
        return "${target.host}${if (path in detailPaths || path in answerPaths) path else "/REDACTED"}"
    }

    /** 固定接口前缀：用于识别提交请求打到了哪类端点，不含任何标识符。 */
    private val requestPrefixes = listOf(
        "/mooc-ans/work/", "/work/", "/mooc-ans/mooc2/", "/mooc2-ans/",
        "/mooc-ans/js/", "/mooc-ans/css/", "/mooc-ans/images/"
    )

    /** 网络请求诊断：只保留主机与固定接口前缀，路径细节与查询一律遮蔽。 */
    fun diagnosticRequest(url: String?): String {
        if (!allowed(url)) return "REDACTED"
        val target = url?.toHttpUrlOrNull() ?: return "REDACTED"
        if (target.host !in MOOC_HOSTS) return "REDACTED"
        val path = target.encodedPath
        val prefix = requestPrefixes.firstOrNull { path.startsWith(it) } ?: return "${target.host}/REDACTED"
        return "${target.host}$prefix*"
    }

    fun blockedRequestLabel(url: String?): String = when (rejection(url)) {
        "SCHEME" -> when (runCatching { URI(url.orEmpty()).scheme?.lowercase() }.getOrNull()) {
            "js", "jsbridge", "cx" -> "BRIDGE_CANDIDATE"
            "http" -> "CLEARTEXT"
            "intent" -> "INTENT"
            else -> "OTHER_SCHEME"
        }
        "HOST" -> "HOST"
        "PORT" -> "PORT"
        "USERINFO" -> "USERINFO"
        "INVALID_URL" -> "INVALID_URL"
        else -> "ALLOWED"
    }

    /** 诊断标签：只描述帧、方法类别与白名单结论，不包含 URL。 */
    fun navLabel(url: String?, mainFrame: Boolean, method: String): String {
        val decision = if (allowed(url)) "ALLOW" else "BLOCK"
        val frame = if (mainFrame) "MAIN" else "SUB"
        val verb = when (method.uppercase()) {
            "GET", "POST" -> method.uppercase()
            else -> "OTHER"
        }
        return "NAV_${frame}_${verb}_$decision"
    }
}
