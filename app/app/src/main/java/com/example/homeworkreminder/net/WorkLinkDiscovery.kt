package com.example.homeworkreminder.net

import java.net.URI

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
