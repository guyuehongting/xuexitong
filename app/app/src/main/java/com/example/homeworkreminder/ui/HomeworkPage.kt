package com.example.homeworkreminder.ui

import java.net.URI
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

    /** Compare observed IDs exactly; never derive a work ID from a task reference. */
    fun canAdaptAnswerClick(initial: String, current: String, answer: String): Boolean {
        if (detailTarget(initial) == null || detailTarget(current) == null || !isAnswerPage(answer)) return false
        val source = initial.toHttpUrlOrNull() ?: return false
        val page = current.toHttpUrlOrNull() ?: return false
        val target = answer.toHttpUrlOrNull() ?: return false
        if (URI(current).rawPath != "/mooc-ans/work/phone/task-work" || URI(answer).rawFragment != null) return false
        fun identity(url: okhttp3.HttpUrl, vararg idNames: String): List<String>? {
            fun one(vararg names: String): String? = names.flatMap(url::queryParameterValues)
                .singleOrNull()?.takeIf { it.isNotBlank() }
            return listOf(one("courseId") ?: return null, one("classId", "clazzId") ?: return null,
                one(*idNames) ?: return null)
        }
        val expected = identity(source, "taskrefId", "workId") ?: return false
        return identity(page, "taskrefId", "workId") == expected && identity(target, "workId") == expected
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
