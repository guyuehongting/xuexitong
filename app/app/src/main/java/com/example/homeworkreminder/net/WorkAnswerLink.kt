package com.example.homeworkreminder.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 从官方详情页 HTML 中提取站点自己给出的答题页地址。
 *
 * 只承认文档里写明的 https 链接，以及 `location.origin + _CP_ + '/path'` 这种
 * 明确以当前页面源为前缀的写法；不猜主机、不补参数、不重写查询串、不执行脚本。
 * 同一优先级出现多个不同地址视为歧义，返回 null 而不是挑一个。
 */
internal object WorkAnswerLink {
    /** 固定的诊断结论；只表示类别，不包含地址。 */
    enum class Outcome { FOUND_PHONE, FOUND_NEW, ABSENT, AMBIGUOUS }

    data class Result(val url: String?, val outcome: Outcome)

    private const val PHONE_PATH = "/mooc-ans/work/phone/doHomeWork"
    private const val ANSWER_PATH = "/mooc-ans/work/doHomeWorkNew"

    private val absolute = Regex("""https://[^\s"'<>\\]+""", RegexOption.IGNORE_CASE)
    private val originCp = Regex(
        """location\.origin\s*\+\s*_CP_\s*\+\s*['"](/[^'"]*)['"]""",
        RegexOption.IGNORE_CASE,
    )

    /** `_CP_` 是页面上下文路径；官方答题页都在它下面，历史写法的实际地址就是它加 `/mooc-ans`。 */
    private const val CP_PREFIX = "/mooc-ans"

    fun extract(html: String, detailUrl: String): Result {
        val text = html.replace("&amp;", "&").replace("&#38;", "&")
        val origin = origin(detailUrl)
        val candidates = LinkedHashSet<String>()
        absolute.findAll(text).forEach { candidates += normalize(it.value) }
        if (origin != null) originCp.findAll(text).forEach { match ->
            val path = match.groupValues[1].trim()
            val withContext = if (path.startsWith("$CP_PREFIX/")) path else CP_PREFIX + path
            candidates += origin + withContext
        }
        val source = detailUrl.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host in MOOC_HOSTS && it.port == 443 }
            ?: return Result(null, Outcome.ABSENT)
        val usable = candidates.filter { usable(it, source) }

        for ((path, outcome) in listOf(PHONE_PATH to Outcome.FOUND_PHONE, ANSWER_PATH to Outcome.FOUND_NEW)) {
            val hit = usable.filter { hopPath(it) == path }
            if (hit.size == 1) return Result(hit.single(), outcome)
            if (hit.size > 1) return Result(null, Outcome.AMBIGUOUS)
        }
        return Result(null, Outcome.ABSENT)
    }

    /** 只在详情链接本身可信时取它的源，用作 `_CP_` 前缀；否则不拼接任何相对地址。 */
    private fun origin(detailUrl: String): String? {
        val target = detailUrl.toHttpUrlOrNull() ?: return null
        if (!target.isHttps || target.port != 443) return null
        if (target.username.isNotEmpty() || target.password.isNotEmpty()) return null
        if (target.host !in MOOC_HOSTS) return null
        return "${target.scheme}://${target.host}"
    }

    /** 去掉尾部标点与实体残留；`//host` 补成 https。 */
    private fun normalize(raw: String): String {
        val trimmed = raw.trim().trimEnd(')', ',', '\'', '"', ';', '.')
        return if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
    }

    private fun usable(url: String, source: okhttp3.HttpUrl): Boolean {
        val target = url.toHttpUrlOrNull() ?: return false
        if (!target.isHttps || target.port != 443 || target.host !in MOOC_HOSTS || target.fragment != null) return false
        if (target.username.isNotEmpty() || target.password.isNotEmpty() || hopPath(url) == null) return false
        val workIds = target.queryParameterValues("workId")
        if (workIds.size != 1 || workIds.single().isNullOrBlank()) return false
        fun compatible(vararg names: String): Boolean {
            val expected = names.flatMap(source::queryParameterValues).filterNotNull().filter(String::isNotBlank).distinct()
            val actual = names.flatMap(target::queryParameterValues)
            return actual.isEmpty() || (actual.size == 1 && !actual.single().isNullOrBlank() &&
                (expected.isEmpty() || actual.single() in expected))
        }
        return compatible("courseId") && compatible("classId", "clazzId") && compatible("workId")
    }

    private fun hopPath(url: String): String? {
        val path = url.toHttpUrlOrNull()?.encodedPath?.trimEnd('/') ?: return null
        return path.takeIf { it == PHONE_PATH || it == ANSWER_PATH }
    }
}