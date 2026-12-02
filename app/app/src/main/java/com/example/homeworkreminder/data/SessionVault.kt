package com.example.homeworkreminder.data

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * 超星会话覆盖的固定站点列表。快照/恢复都按这些 URL 读写 CookieManager。
 * 用无尾斜杠的 origin，`getCookie`/`setCookie` 会覆盖该站点及其子路径。
 */
internal val SESSION_URLS: List<String> = listOf(
    "https://i.chaoxing.com",
    "https://passport2.chaoxing.com",
    "https://mooc1.chaoxing.com",
    "https://mooc1-api.chaoxing.com",
    "https://mooc2-ans.chaoxing.com",
    "https://sso.chaoxing.com",
    "https://homewh.chaoxing.com",
    "https://xuexitong.com",
)

/** 逐站点读取 Cookie，非空才入 map；顺序与 [SESSION_URLS] 一致，便于稳定落盘。 */
internal fun snapshotCookies(): Map<String, String> {
    val manager = CookieManager.getInstance()
    val result = LinkedHashMap<String, String>()
    for (url in SESSION_URLS) {
        val cookie = manager.getCookie(url)?.takeIf { it.isNotBlank() } ?: continue
        result[url] = cookie
    }
    return result
}

/**
 * 用快照覆盖当前会话：先清空，再逐条 `setCookie`，最后 flush。
 *
 * - `CookieManager` 是 WebView 的 API，清空/setCookie 统一切回主线程执行；
 *   `removeAllCookies` 的回调本来也只保证在主线程到达，这样最稳（IO 线程无 Looper，回调可能不到）。
 * - 一次只传单个 `name=value`，Android 上一次传多个 pair 不可靠。
 * - `getCookie` 返回的串丢了 `Domain`，所以除按站点写一份 host-only 副本外，
 *   再尽力补一条带 `Domain` 的，让会话对其它子域同样生效；补失败时 host-only 那份仍在。
 * - `setCookie` 无返回值，成功与否以「无异常跑完 + flush」为准。
 */
internal suspend fun restoreCookies(cookies: Map<String, String>): Boolean {
    if (cookies.isEmpty()) return false
    return try {
        withContext(Dispatchers.Main) {
            val manager = CookieManager.getInstance()
            suspendCancellableCoroutine { continuation ->
                manager.removeAllCookies { if (continuation.isActive) continuation.resume(Unit) }
            }
            for ((url, raw) in cookies) {
                if (raw.isBlank()) continue
                val domain = sharedDomain(url)
                for (pair in raw.split(';')) {
                    val cookie = pair.trim()
                    if (cookie.isEmpty()) continue
                    manager.setCookie(url, cookie)
                    if (domain != null && !cookie.contains("domain=", ignoreCase = true)) {
                        manager.setCookie(url, "$cookie; Domain=$domain; Path=/")
                    }
                }
            }
        }
        withContext(Dispatchers.IO) { CookieManager.getInstance().flush() }
        true
    } catch (_: RuntimeException) {
        false
    }
}

/** Cookie 原本挂在哪个父域上；不在已知站点里就不补 Domain。 */
private fun sharedDomain(url: String): String? = when {
    url.contains("chaoxing.com") -> ".chaoxing.com"
    url.contains("xuexitong.com") -> ".xuexitong.com"
    else -> null
}
