package com.example.homeworkreminder.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * 预热 WebView 进程与学习通页面缓存。
 *
 * 真机实测（Samsung Android 10，冷进程点通知）：
 * - 从点通知到页面开始导航约 710ms，其中约 280ms 是 Chromium 首次初始化、约 280ms 是
 *   到 `mobilewx.chaoxing.com` 的 TCP+TLS 握手。这两笔跟点哪条通知无关，全落在白屏里；
 * - 页面自身 TTFB 只有 60ms，但冷缓存首次上屏要 1.5 秒，缓存热了只要 0.8 秒。
 *
 * 所以在界面空闲时先付掉：留一个隐藏 WebView，先拉一个同域小文件把 Chromium 和连接热起来，
 * 收件箱出现后再把「最可能被点的那条活动页」拉一遍，让共享的 CSS/JS 进 HTTP 缓存。
 * 用户真点开时省下的是初始化 + 握手 + 静态资源下载三段。
 *
 * 实例只建一次，且只在 [warm] 里建；[preload] 不建实例，避免在用户正在看列表时卡一下。
 * 任何一步失败都不影响功能，宁可慢也不要崩。
 */
internal object WebViewWarmUp {
    /** 冷启动先付的最小代价：能触发 DNS + TCP + TLS，内容本身不需要。 */
    private const val CONNECT_URL = "https://mobilewx.chaoxing.com/properties/language.properties"

    private var started = false
    private var browser: WebView? = null
    private var loadedUrl: String? = null

    /** 实例还没建时先记下要预取的地址，等 [warm] 建好实例直接拉它，别白跑一趟 CONNECT_URL。 */
    private var pendingUrl: String? = null

    /** 返回 true 表示由本次调用创建预热实例；已经建过返回 false。 */
    fun begin(): Boolean {
        if (started) return false
        started = true
        return true
    }

    /**
     * 建实例并拉一个地址。必须留在主线程：WebView 构造内部会绑定当前线程的 Looper。
     * 构造函数要 200~300ms，所以调用方要挑界面已经画完之后。
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun warm(context: Context, url: String = CONNECT_URL) {
        // 有排队中的预取就拉它：同一个地址既热连接又热静态资源，比拉小文件划算。
        val target = pendingUrl ?: url
        if (target == loadedUrl) {
            pendingUrl = null
            return
        }
        // 用 application 的 context：这个实例活得比某个 Activity 长，绑 Activity 就是泄漏。
        val view = browser ?: runCatching { WebView(context.applicationContext) }.getOrNull()?.also { browser = it }
        if (view == null) {
            // 构造失败要把状态退回去，否则这个进程里再也不会重试。
            started = false
            return
        }
        pendingUrl = null
        // 预热页不会被看见，但必须真的执行：缓存命中靠的就是它把 CSS/JS 下载下来。
        view.settings.javaScriptEnabled = true
        view.webViewClient = warmClient
        view.loadUrl(target)
        loadedUrl = target
    }

    /**
     * 预取一个页面。实例还没建就先排队，[warm] 建好后会直接拉它。
     * 同一个地址只拉一次，重复调用不会反复打学习通。
     */
    fun preload(url: String?) {
        if (url == null || url == loadedUrl) return
        val view = browser
        if (view == null) {
            pendingUrl = url
            return
        }
        warm(view.context, url)
    }

    fun release() {
        browser?.destroy()
        browser = null
        loadedUrl = null
        pendingUrl = null
        // 配置变更会重建 Activity 并走到这里；不重置的话这个进程里就再也不会预热了。
        started = false
    }

    private val warmClient = object : WebViewClient() {
        // 预热实例不给人看，但 302 和 location 跳转一样会把请求带出白名单；
        // 可见页面怎么挡，这里就怎么挡。
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            !HomeworkPage.allowed(request.url.toString())

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (url != "about:blank" && !HomeworkPage.allowed(url)) view.stopLoading()
        }

        // 页面加载完就把隐藏实例清空：HTTP 缓存已落在磁盘上，留着只会让百度地图、
        // 统计脚本在后台继续跑定时器。连接池和渲染进程是进程级的，清空页面不会弄丢。
        override fun onPageFinished(view: WebView, url: String) {
            if (url != "about:blank") view.loadUrl("about:blank")
        }

        // 请求失败就不算预热过，否则一次断网会让这个地址整个进程内不再重试。
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) loadedUrl = null
        }
    }
}
