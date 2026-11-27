package com.example.homeworkreminder.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.util.Log
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import com.example.homeworkreminder.BuildConfig
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.serialization.json.*

class HomeworkWebActivity : ComponentActivity() {
    private var browser: WebView? = null
    private var pendingWindow: WebView? = null
    private var lastTouchAt: Long? = null
    private var navigationNotice by mutableStateOf<String?>(null)
    private val version = PageReadVersion()
    private var rendererGone by mutableStateOf(false)
    private var rendererFailures by mutableStateOf(0)
    private var loading by mutableStateOf(true)
    private var failed by mutableStateOf(false)
    private var reading by mutableStateOf(false)
    private var readable by mutableStateOf(false)
    private var active = false
    private var result by mutableStateOf<VisibleHomework?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                BackHandler { back() }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { finish() }) { Text("返回作业") }
                            TextButton(onClick = { back() }, enabled = browser?.canGoBack() == true) { Text("网页后退") }
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = ::openWorkLink, enabled = readable && !loading && !failed && !reading,
                                modifier = Modifier.weight(1f)) { Text("打开作业列表") }
                            Button(onClick = ::readPage, enabled = readable && !loading && !failed && !reading,
                                modifier = Modifier.weight(1f)) { Text("读取本页未完成作业") }
                        }
                        navigationNotice?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
                        if (loading || reading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (failed) TextButton(onClick = ::retry) { Text("重试：打开学习通入口") }
                        if (!rendererGone) key(rendererFailures) {
                            AndroidView(factory = { createBrowser() }, modifier = Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
                result?.let { captured ->
                    AlertDialog(onDismissRequest = { result = null }, title = { Text("本页未完成作业") },
                        text = {
                            LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                item { Text(captured.summary) }
                                items(captured.titles) { title -> Text(title) }
                            }
                        }, confirmButton = { TextButton(onClick = { result = null }) { Text("返回网页") } })
                }
            }
        }
    }

    private fun retry() {
        navigationNotice = null
        failed = false
        loading = true
        if (rendererGone) rendererGone = false else browser?.loadUrl(HomeworkPage.entry)
    }

    private fun back() {
        lastTouchAt = null
        pendingWindow?.let(::closeWindow)
        navigationNotice = null
        invalidateRead()
        browser?.takeIf { it.canGoBack() }?.goBack() ?: finish()
    }

    private fun invalidateRead() {
        version.next()
        reading = false
        result = null
    }

    override fun onResume() {
        super.onResume()
        active = true
    }

    override fun onPause() {
        active = false
        lastTouchAt = null
        pendingWindow?.let(::closeWindow)
        invalidateRead()
        super.onPause()
    }

    private fun openWorkLink() {
        val view = browser ?: return
        val source = view.url
        if (!active || failed || loading || reading || !HomeworkPage.allowed(source, reading = true)) return
        val ticket = version.next()
        navigationNotice = null
        reading = true
        view.evaluateJavascript(HomeworkPage.findWorkLink) { raw ->
            if (!active || !version.current(ticket) || browser !== view) return@evaluateJavascript
            reading = false
            if (loading || failed || view.url != source) return@evaluateJavascript
            val href = runCatching { Json.parseToJsonElement(raw.orEmpty()).jsonObject.getValue("href").jsonPrimitive.content }.getOrNull()
            when {
                href == null -> signal("WORKLINK_NONE", "当前页面没有找到作业入口，请在网页内手动进入作业列表。")
                !HomeworkPage.allowed(href) -> {
                    debugEvent("WORKLINK_FOUND")
                    signal("WORKLINK_BLOCKED", "作业入口不在允许范围内，未打开。请在网页内手动进入作业列表。")
                }
                else -> {
                    debugEvent("WORKLINK_FOUND")
                    invalidateRead()
                    lastTouchAt = null
                    loading = true
                    readable = false
                    debugEvent("WORKLINK_LOADED") // Dispatched, not confirmation of page success.
                    view.loadUrl(href)
                }
            }
        }
    }

    private fun readPage() {
        val view = browser ?: return
        val url = view.url
        if (!active || failed || loading || reading || !HomeworkPage.allowed(url, reading = true)) return
        val ticket = version.next()
        reading = true
        view.evaluateJavascript(HomeworkPage.extract) { raw ->
            if (!active || !version.current(ticket) || browser !== view) return@evaluateJavascript
            reading = false
            if (loading || failed || view.url != url) return@evaluateJavascript
            result = VisibleHomework.decode(raw)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser() = object : WebView(this) {
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL -> lastTouchAt = null
                MotionEvent.ACTION_UP -> if (active && !event.isObscuredTouch()) lastTouchAt = event.eventTime
            }
            return super.onTouchEvent(event)
        }

        private fun MotionEvent.isObscuredTouch() = flags and
            (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
    }.apply {
        browser = this
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true)
        }
        webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                val source = view.url
                val ignored = HomeworkPage.popupIgnore(active, view === browser, loading || failed || pendingWindow != null,
                    source, isUserGesture, lastTouchAt, SystemClock.uptimeMillis())
                val transport = resultMsg.obj as? WebView.WebViewTransport
                if (ignored != null || transport == null) {
                    debugEvent("POPUP_IGNORED_${ignored ?: "STALE"}")
                    return false
                }
                lastTouchAt = null
                signal("USER_POPUP", "正在打开学习通链接…")
                val receiver = WebView(this@HomeworkWebActivity).apply {
                    settings.apply {
                        blockNetworkLoads = true
                        allowFileAccess = false
                        allowContentAccess = false
                        javaScriptEnabled = false
                        domStorageEnabled = false
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onRenderProcessGone(child: WebView, detail: RenderProcessGoneDetail): Boolean {
                            if (pendingWindow === child) {
                                pendingWindow = null
                                child.destroy()
                                if (!rendererGone) signal("POPUP_RENDERER_GONE", "新窗口已停止，可在网页内重试。")
                            }
                            return true
                        }

                        override fun shouldOverrideUrlLoading(child: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) {
                                if (BuildConfig.DEBUG) Log.d("HomeworkWebNav", "POPUP_BLOCKED_MAINFRAME")
                                return true
                            }
                            val target = request.url.toString()
                            val rejection = HomeworkPage.popupRejection(target, request.isForMainFrame, request.method)
                            view.post {
                                if (pendingWindow !== child || !active || loading || failed || browser !== view || view.url != source) {
                                    closeWindow(child)
                                    if (BuildConfig.DEBUG) Log.d("HomeworkWebNav", "POPUP_BLOCKED_STALE")
                                    return@post
                                }
                                closeWindow(child)
                                if (rejection == null) {
                                    invalidateRead()
                                    signal("POPUP_FORWARDED", null)
                                    view.loadUrl(target)
                                } else signal("POPUP_BLOCKED_$rejection", "新窗口链接不受支持，未打开。")
                            }
                            return true
                        }

                        override fun onPageStarted(child: WebView, url: String, favicon: Bitmap?) {
                            child.stopLoading()
                            // No fallback to a rendered child or a request without navigation metadata.
                        }
                    }
                }
                pendingWindow = receiver
                transport.webView = receiver
                resultMsg.sendToTarget()
                view.postDelayed({
                    if (pendingWindow === receiver) {
                        closeWindow(receiver)
                        signal("POPUP_NO_TARGET", "未取得可打开的链接，请在网页内重试。")
                    }
                }, 2500)
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (browser === view) {
                    browser = null
                    rendererGone = true
                    rendererFailures++
                    lastTouchAt = null
                    pendingWindow?.let { child ->
                        pendingWindow = null
                        child.destroy()
                    }
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                    fail("LOAD_RENDERER_GONE", rendererRecoveryNotice(rendererFailures))
                }
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (browser !== view) return true
                invalidateRead()
                val blocked = !HomeworkPage.allowed(request.url.toString())
                if (request.isForMainFrame) {
                    pendingWindow?.let(::closeWindow)
                    if (blocked) signal("NAV_BLOCKED", "此链接不在允许的学习通网页范围内，未打开。")
                    else navigationNotice = null
                } else if (blocked) debugEvent("SUBFRAME_BLOCKED")
                return blocked
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (browser !== view) return
                lastTouchAt = null
                pendingWindow?.let(::closeWindow)
                invalidateRead()
                loading = true
                readable = false
                failed = !HomeworkPage.allowed(url)
                if (failed) {
                    signal("NAV_BLOCKED", "此链接不在允许的学习通网页范围内，未打开。")
                    view.stopLoading()
                    loading = false
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (browser !== view) return
                if (pendingWindow != null) {
                    pendingWindow?.let(::closeWindow)
                    navigationNotice = null
                }
                invalidateRead()
                readable = !loading && !failed && HomeworkPage.allowed(url, reading = true)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (browser !== view || url != view.url) return
                loading = false
                readable = !failed && HomeworkPage.allowed(url, reading = true)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (browser === view && request.isForMainFrame) fail()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (browser === view && request.isForMainFrame) fail("LOAD_HTTP_FAILED")
            }
        }
        loadUrl(HomeworkPage.entry)
    }

    private fun signal(kind: String, notice: String?) {
        navigationNotice = notice
        debugEvent(kind)
    }

    private fun debugEvent(kind: String) {
        if (BuildConfig.DEBUG) Log.d("HomeworkWebNav", kind)
    }

    private fun closeWindow(receiver: WebView) {
        if (pendingWindow !== receiver) return
        pendingWindow = null
        receiver.stopLoading()
        receiver.destroy()
    }

    private fun fail(kind: String = "LOAD_FAILED", notice: String = "学习通网页加载失败，可返回入口重试。") {
        signal(kind, notice)
        invalidateRead()
        failed = true
        readable = false
        loading = false
    }

    override fun onDestroy() {
        pendingWindow?.let(::closeWindow)
        invalidateRead()
        browser?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.destroy()
        }
        browser = null
        super.onDestroy()
    }
}

internal data class VisibleHomework(val titles: List<String>, val summary: String) {
    companion object {
        fun decode(raw: String?) = runCatching {
            val page = Json.parseToJsonElement(raw.orEmpty()).jsonObject
            fun flag(key: String) = page.getValue(key).jsonPrimitive.boolean
            val titles = page.getValue("rows").jsonArray.map { it.jsonObject }
                .filter { it.getValue("status").jsonPrimitive.content == "todo" }
                .map { it.getValue("title").jsonPrimitive.content }
            val lists = page.getValue("lists").jsonPrimitive.int
            val incomplete = flag("partial") || flag("limit") || flag("pending")
            val summary = when {
                lists == 0 -> "未能确认作业列表。请在当前窗口打开官方作业列表，加载完成后再读取。"
                incomplete -> if (titles.isEmpty()) "部分内容未能识别、尚未加载或已截断，无法确认本页数量。"
                    else "已识别 ${titles.size} 项未完成；另有内容无法确认，本页数量可能更多。"
                page.getValue("empty").jsonPrimitive.int == lists -> "已确认本页没有作业。"
                else -> "本页已识别 ${titles.size} 项未完成作业。"
            } + if (flag("pages")) " 检测到分页，本结果未读取其他页。" else " 本结果不代表全量。"
            VisibleHomework(titles, summary)
        }.getOrElse { VisibleHomework(emptyList(), "无法读取当前页面，请打开官方作业列表后重试。") }
    }
}

internal fun rendererRecoveryNotice(failures: Int): String =
    if (failures > 1) "LOAD_RENDERER_GONE：网页已多次停止。不会自动重试，可手动重试或返回作业。"
    else "LOAD_RENDERER_GONE：网页已停止，可手动重试或返回作业。"
