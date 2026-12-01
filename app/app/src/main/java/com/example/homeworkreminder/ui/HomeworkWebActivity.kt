package com.example.homeworkreminder.ui

import android.annotation.SuppressLint
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.graphics.Bitmap
import android.os.Bundle
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.MotionEvent
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import com.example.homeworkreminder.BuildConfig
import android.webkit.WebChromeClient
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
import androidx.compose.material3.*
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

class HomeworkWebActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_DETAIL = "homework_detail"
        private const val EXTRA_ANSWER = "homework_answer_route"
        private data class PendingDetail(val target: String, val answer: String?, val stillCurrent: () -> Boolean)
        private var pendingDetail: PendingDetail? = null

        /** @param answer 详情页自己给出的答题页地址；为空表示站点没提供，不提供入口。 */
        internal fun openDetail(context: Context, url: String, answer: String?, stillCurrent: () -> Boolean) {
            val target = HomeworkPage.detailTarget(url) ?: return
            val answerTarget = answer?.takeIf(HomeworkPage::isAnswerPage)
            pendingDetail = PendingDetail(target, answerTarget, stillCurrent)
            try {
                context.startActivity(Intent(context, HomeworkWebActivity::class.java).putExtra(EXTRA_DETAIL, true))
            } catch (error: RuntimeException) {
                pendingDetail = null
                throw error
            }
        }
    }

    private var initialTarget = HomeworkPage.entry
    private var detailMode = false
    private var answerTarget: String? = null
    private var answerGuard: (() -> Boolean)? = null
    private var browser: WebView? = null
    private var navigationNotice by mutableStateOf<String?>(null)
    private var rendererGone by mutableStateOf(false)
    private var rendererFailures by mutableStateOf(0)
    private var loading by mutableStateOf(true)
    private var failed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NavDiag.event("SESSION_${BuildConfig.VERSION_NAME}_${BuildConfig.VERSION_CODE}")
        val answerMode = intent.getBooleanExtra(EXTRA_ANSWER, false)
        detailMode = intent.getBooleanExtra(EXTRA_DETAIL, false) || answerMode
        if (detailMode) {
            val pending = pendingDetail
            pendingDetail = null
            val current = pending?.takeIf { it.stillCurrent() }
            // 答题地址是站点自己给出的，这里只复验白名单与答题页路径，不做任何改写。
            val target = if (answerMode) current?.answer?.takeIf(HomeworkPage::isAnswerPage)
                else HomeworkPage.detailTarget(current?.target)
            if (target == null || savedInstanceState != null) {
                android.widget.Toast.makeText(this, "详情链接已失效，请返回作业重新打开或同步。", android.widget.Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            initialTarget = target
            if (!answerMode) {
                answerTarget = current?.answer
                answerGuard = current?.stillCurrent
            }
        }
        setContent {
            MaterialTheme {
                BackHandler { back() }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { finish() }) { Text("返回作业") }
                            if (detailMode && answerTarget != null) {
                                TextButton(onClick = ::openAnswerRoute) { Text("打开手机答题页") }
                            }
                        }
                        navigationNotice?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (failed) TextButton(onClick = ::retry) { Text(if (detailMode) "重试：打开作业详情" else "重试：打开官方课程网页") }
                        if (!rendererGone) key(rendererFailures) {
                            AndroidView(factory = { createBrowser() }, modifier = Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
            }
        }
    }

    private fun retry() {
        navigationNotice = null
        failed = false
        loading = true
        if (rendererGone) rendererGone = false else browser?.loadUrl(initialTarget)
    }

    private fun back() {
        navigationNotice = null
        browser?.takeIf { it.canGoBack() }?.goBack() ?: finish()
    }

    /**
     * 显式入口：只打开详情页自己给出的答题地址，不做路径改写、不拼参数、不模拟桥。
     * 会话已失效则只提示，不静默降级。
     */
    private fun openAnswerRoute() {
        val guard = answerGuard
        val target = answerTarget
        if (guard == null || target == null || !guard() || !HomeworkPage.isAnswerPage(target)) {
            NavDiag.event("ANSWER_ROUTE_UNAVAILABLE")
            android.widget.Toast.makeText(this, "答题页入口暂不可用，请返回作业重新打开。", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        NavDiag.event("ANSWER_ROUTE_OPEN")
        pendingDetail = PendingDetail(target, target, guard)
        try {
            startActivity(
                Intent(this, HomeworkWebActivity::class.java)
                    .putExtra(EXTRA_DETAIL, true)
                    .putExtra(EXTRA_ANSWER, true)
            )
        } catch (error: RuntimeException) {
            pendingDetail = null
            throw error
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser() = object : WebView(this) {
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> NavDiag.event("TOUCH_DOWN")
                MotionEvent.ACTION_UP -> NavDiag.event(
                    if (event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or
                            MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0) "TOUCH_UP_OBSCURED"
                    else "TOUCH_UP_CLEAN"
                )
            }
            return super.onTouchEvent(event)
        }
    }.apply {
        browser = this
        NavDiag.event("BROWSER_CREATED")
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // 多窗口保持默认关闭：window.open / target=_blank 由 WebView 当作当前页导航处理，
            // 与普通链接走同一条白名单校验；不再经过隐藏子窗口、手势时间窗和仅 GET 的闸门。
        }
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                // 只记级别，不记正文；返回 true 同时阻止默认实现把脚本正文写进 logcat。
                NavDiag.event("CONSOLE_${message.messageLevel().name}")
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (browser === view) {
                    NavDiag.event("RENDERER_GONE")
                    browser = null
                    rendererGone = true
                    rendererFailures++
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                    fail("LOAD_RENDERER_GONE", rendererRecoveryNotice(rendererFailures))
                }
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (browser !== view) return true
                val destination = request.url.toString()
                val staleAnswer = request.isForMainFrame && answerTarget != null &&
                    destination.toHttpUrlOrNull() == answerTarget?.toHttpUrlOrNull() && answerGuard?.invoke() != true
                val blocked = staleAnswer || !HomeworkPage.allowed(destination)
                NavDiag.event(HomeworkPage.navLabel(request.url.toString(), request.isForMainFrame, request.method))
                if (request.isForMainFrame) {
                    if (staleAnswer) signal("ANSWER_ROUTE_UNAVAILABLE", "答题页入口暂不可用，请返回作业重新打开。")
                    else if (blocked) signal("NAV_BLOCKED", "此链接不在允许的学习通网页范围内，未打开。")
                    else navigationNotice = null
                } else if (blocked) {
                    NavDiag.event("SUBFRAME_BLOCKED_${HomeworkPage.blockedRequestLabel(request.url.toString())}")
                    debugEvent("SUBFRAME_BLOCKED")
                }
                return blocked
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (browser !== view) return
                loading = true
                failed = !HomeworkPage.allowed(url)
                NavDiag.event(if (failed) "PAGE_START_BLOCK" else "PAGE_START_ALLOW")
                if (failed) {
                    signal("NAV_BLOCKED", "此链接不在允许的学习通网页范围内，未打开。")
                    view.stopLoading()
                    loading = false
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (browser !== view) return
                NavDiag.event("PAGE_FINISH")
                if (!failed) NavDiag.event("PAGE_ROUTE_${HomeworkPage.routeLabel(url)}")
                // 主框架完成即收起进度条；SPA 改写历史时 url 可能与 view.url 不同。
                loading = false
                if (detailMode && !failed && url == view.url && answerGuard?.invoke() == true) {
                    installAnswerClick(view, url)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (browser === view) NavDiag.event(if (isReload) "HISTORY_RELOAD" else "HISTORY")
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (browser === view && request.isForMainFrame) {
                    NavDiag.event("ERR_MAIN_${error.errorCode}")
                    fail()
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (browser === view && request.isForMainFrame) {
                    NavDiag.event("HTTP_MAIN_${error.statusCode}")
                    fail("LOAD_HTTP_FAILED")
                }
            }
        }
        loadUrl(initialTarget)
    }

    private val answerClickScript by lazy {
        assets.open("homework-answer-click.js").bufferedReader().use { it.readText() }
    }

    private fun installAnswerClick(view: WebView, url: String) {
        val target = answerTarget ?: return
        if (!HomeworkPage.canAdaptAnswerClick(initialTarget, url, target)) {
            if (HomeworkPage.routeLabel(url) == "PHONE_DETAIL") NavDiag.event("ANSWER_ADAPT_IDENTITY_UNVERIFIED")
            return
        }
        val script = "($answerClickScript)(${org.json.JSONObject.quote(url)}, ${org.json.JSONObject.quote(target)})"
        view.evaluateJavascript(script) { result ->
            if (browser === view && view.url == url) NavDiag.event(when (result) {
                "\"installed\"" -> "ANSWER_ADAPT_INSTALLED"
                "\"ambiguous\"" -> "ANSWER_ADAPT_AMBIGUOUS"
                "\"missing\"" -> "ANSWER_ADAPT_NO_CONTROL"
                else -> "ANSWER_ADAPT_SKIPPED"
            })
        }
    }

    private fun signal(kind: String, notice: String?) {
        navigationNotice = notice
        debugEvent(kind)
    }

    private fun debugEvent(kind: String) {
        if (BuildConfig.DEBUG) Log.d("HomeworkWebNav", kind)
    }

    private fun fail(kind: String = "LOAD_FAILED", notice: String = if (detailMode) "作业详情加载失败，可重试或返回作业。" else "官方课程网页加载失败，可返回作业重试。") {
        NavDiag.event("FAIL_$kind")
        signal(kind, notice)
        failed = true
        loading = false
    }

    override fun onDestroy() {
        browser?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.destroy()
        }
        browser = null
        super.onDestroy()
    }
}

internal fun rendererRecoveryNotice(failures: Int): String =
    if (failures > 1) "LOAD_RENDERER_GONE：网页已多次停止。不会自动重试，可手动重试或返回作业。"
    else "LOAD_RENDERER_GONE：网页已停止，可手动重试或返回作业。"
