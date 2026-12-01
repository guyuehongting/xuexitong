package com.example.homeworkreminder.net

import java.net.URI
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.example.homeworkreminder.ui.HomeworkPage

internal fun officialLink(raw: String, base: String): String? = runCatching {
    if (raw.isBlank() || raw.trim().startsWith('#')) return null
    val link = URI(base).resolve(URI(raw.trim()))
    val host = link.host?.lowercase() ?: return null
    link.toASCIIString().takeIf {
        link.scheme.equals("https", true) && link.rawUserInfo == null && link.port in setOf(-1, 443) &&
            listOf("chaoxing.com", "xuexitong.com").any { host == it || host.endsWith(".$it") }
    }
}.getOrNull()

// Accept a literal URL argument only. Do not run handlers or turn IDs into URLs.
internal fun workLiteral(handler: String): String? =
    Regex("""^\s*(?:return\s+)?goTask\(\s*(['"])([^'"\\]+)\1\s*\)\s*;?\s*$""")
        .matchEntire(handler)?.groupValues?.get(2)?.takeIf { it.startsWith('/') || it.contains('/') }

/** Only trust the exact official response URL when the source and destination identify the same work. */
internal fun verifiedDetailRedirect(source: String, finalUrl: String): String? {
    val link = HomeworkPage.detailTarget(source)?.toHttpUrlOrNull() ?: return null
    val course = link.queryParameterValues("courseId").singleOrNull()?.takeIf { it.isNotBlank() } ?: return null
    val clazz = (link.queryParameterValues("classId") + link.queryParameterValues("clazzId"))
        .singleOrNull()?.takeIf { it.isNotBlank() } ?: return null
    val work = (link.queryParameterValues("taskrefId") + link.queryParameterValues("workId")).singleOrNull()
    return HomeworkPage.selectMobileDetail(listOf(finalUrl), course, clazz, work)
}
