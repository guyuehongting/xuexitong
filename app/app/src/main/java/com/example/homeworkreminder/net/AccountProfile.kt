package com.example.homeworkreminder.net

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

/** 只含展示字段的个人资料；任一字段都可能为 null。 */
internal data class AccountProfile(val phone: String?, val name: String?, val school: String?) {
    /** 三个字段都空则没有可用信息。 */
    fun isEmpty(): Boolean = phone == null && name == null && school == null
}

/**
 * 官方 SSO 用户信息接口返回的 JSON，`msg` 里带 `phone`/`name`/`schoolname`。
 * 纯函数，供单测用内联假 JSON 覆盖。`result=false` 视为会话失效。
 */
internal fun parseUserInfoJson(json: String?): AccountProfile? {
    if (json.isNullOrBlank()) return null
    val msg = jsonObjectAfter(json, "msg") ?: return null
    if (Regex("\"result\"\\s*:\\s*false").containsMatchIn(json)) return null
    val phone = jsonField(msg, "phone")?.takeIf { PLAIN_PHONE.matches(it) }
    val name = listOf("name", "uname", "nick").firstNotNullOfOrNull { key ->
        jsonField(msg, key)?.takeIf { it.length <= 30 }
    }
    val school = jsonField(msg, "schoolname")?.takeIf { it.length <= 40 }
    if (phone == null && name == null && school == null) return null
    return AccountProfile(phone, name, school)
}

/** 取 `"key":"value"` 的字符串值；不做完整 JSON 解析，避免单测里依赖 Android 的 org.json。 */
private fun jsonField(json: String, key: String): String? {
    val match = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        .find(json) ?: return null
    return match.groupValues[1]
        .replace("\\\"", "\"")
        .replace("\\\\", "\\")
        .trim()
        .takeIf { it.isNotEmpty() }
}

/** 从 `"key":{...}` 里按花括号配平取出这个子对象，避免外层字段干扰。 */
private fun jsonObjectAfter(json: String, key: String): String? {
    val keyIndex = json.indexOf("\"" + key + "\"")
    if (keyIndex < 0) return null
    val colon = json.indexOf(':', keyIndex + key.length + 2)
    if (colon < 0) return null
    val start = json.indexOf('{', colon)
    if (start < 0) return null
    var depth = 0
    var inString = false
    var previous = ' '
    for (index in start until json.length) {
        val char = json[index]
        if (inString) {
            if (char == '"' && previous != '\\') inString = false
        } else when (char) {
            '"' -> inString = true
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return json.substring(start, index + 1)
            }
        }
        previous = char
    }
    return null
}

/**
 * 纯函数解析 HTML 兜底页（无 IO），供单测用内联假 HTML 覆盖。
 *
 * - 姓名：base 页 `aria-label="账号：XXX"`（容忍全角/半角冒号与多余空白）。
 * - 学校：base 页 `id="siteName"` 的 `title` 属性（缺失时退回文本）。
 * - 手机号：优先 accountManage 页，再退回 base 页；支持完整 `1[3-9]xxxxxxxxx`
 *   与站点打码的 `1xx****xxxx`。
 * - 两页都为空或三字段全空返回 null。
 */
internal fun parseAccountProfile(baseHtml: String?, accountManageHtml: String?): AccountProfile? {
    val name = baseHtml?.let { parseAccountName(it) }
    val school = baseHtml?.let { parseAccountSchool(it) }
    val phone = parseAccountPhone(accountManageHtml) ?: parseAccountPhone(baseHtml)
    if (phone == null && name == null && school == null) return null
    return AccountProfile(phone, name, school)
}

private val NAME_LABEL = Regex("^\\s*账号\\s*[:：]\\s*(.+?)\\s*$")
private val PLAIN_PHONE = Regex("(?<![0-9])1[3-9][0-9]{9}(?![0-9])")
private val MASKED_PHONE = Regex("(?<![0-9])1[0-9]{2}\\*{2,6}[0-9]{4}(?![0-9])")

private fun parseAccountName(html: String): String? {
    val doc = Jsoup.parse(html)
    for (element in doc.select("[aria-label]")) {
        val match = NAME_LABEL.find(element.attr("aria-label")) ?: continue
        val value = match.groupValues[1].trim()
        if (value.isNotEmpty()) return value
    }
    return null
}

private fun parseAccountSchool(html: String): String? {
    val doc = Jsoup.parse(html)
    val site = doc.getElementById("siteName") ?: return null
    return site.attr("title").trim().ifBlank { site.text().trim() }.takeIf { it.isNotEmpty() }
}

private fun parseAccountPhone(html: String?): String? {
    if (html == null) return null
    // Jsoup.text() 会把换行/连续空白折叠成单空格，避免手机号被标签拆断。
    val text = Jsoup.parse(html).text()
    MASKED_PHONE.find(text)?.let { return it.value }
    PLAIN_PHONE.find(text)?.let { return it.value }
    return null
}

/** 只允许的站点；https、443、无 userinfo 在 [fetchProfileBody] 里再校验一次。 */
private val PROFILE_HOSTS = setOf("i.chaoxing.com", "passport2.chaoxing.com", "sso.chaoxing.com")

private const val PROFILE_USER_INFO_URL = "https://sso.chaoxing.com/apis/login/userLogin4Uname.do"
private const val PROFILE_BASE_URL = "https://i.chaoxing.com/base"

/** 账号管理页，站点在这里把手机号以 `138****8000` 的形态给出。 */
private const val PROFILE_ACCOUNT_MANAGE_URL = "https://passport2.chaoxing.com/mooc/accountManage"

private val profileClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .followRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()
}

/**
 * 抓取个人资料：以官方 SSO 用户信息 JSON 为主，base/accountManage 两个 HTML 页只作兜底。
 * 不复用 [loadChaoxingPage]（后者会因 host 不在 MOOC_HOSTS 抛 LoginRequired）。
 * 会话失效时返回 null，不抛异常。绝不打印 URL/body/解析结果。
 */
internal suspend fun fetchAccountProfile(userAgent: String): AccountProfile? =
    runInterruptible(Dispatchers.IO) {
        val fromJson = parseUserInfoJson(fetchProfileBody(PROFILE_USER_INFO_URL, userAgent, json = true))
        if (fromJson?.phone != null) return@runInterruptible fromJson
        val fromHtml = parseAccountProfile(
            fetchProfileBody(PROFILE_BASE_URL, userAgent, json = false),
            fetchProfileBody(PROFILE_ACCOUNT_MANAGE_URL, userAgent, json = false),
        )
        when {
            fromJson == null -> fromHtml
            fromHtml == null -> fromJson
            else -> AccountProfile(
                fromJson.phone ?: fromHtml.phone,
                fromJson.name ?: fromHtml.name,
                fromJson.school ?: fromHtml.school,
            )
        }
    }

private fun fetchProfileBody(url: String, userAgent: String, json: Boolean): String? {
    val target = url.toHttpUrlOrNull() ?: return null
    if (!target.isHttps || target.port != 443 || target.host !in PROFILE_HOSTS ||
        target.username.isNotEmpty() || target.password.isNotEmpty()
    ) return null

    val request = Request.Builder().url(target)
        .header("Accept-Language", "zh-CN,zh;q=0.9")
        .header("User-Agent", userAgent)
        .header("Referer", "https://i.chaoxing.com/")
    CookieManager.getInstance().getCookie(target.toString())?.takeIf { it.isNotBlank() }
        ?.let { request.header("Cookie", it) }

    profileClient.newCall(request.build()).execute().use { response ->
        val finalUrl = response.request.url
        if (!response.isSuccessful) return null
        if (!finalUrl.isHttps || finalUrl.host !in PROFILE_HOSTS) return null
        if (finalUrl.host == "passport2.chaoxing.com" && finalUrl.encodedPath.contains("login")) return null
        val body = response.body?.string() ?: return null
        if (json) return body.takeIf { it.trimStart().startsWith("{") }
        if (isLoginPage(body)) return null
        return body
    }
}

private fun isLoginPage(html: String): Boolean =
    html.contains("id=\"loginForm\"") ||
        (html.contains("id=\"pwd\"") && html.contains("passport2.chaoxing.com")) ||
        Regex("请登录|登录已失效|重新登录").containsMatchIn(html)
