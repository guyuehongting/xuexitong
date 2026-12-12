package com.example.homeworkreminder.ui

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.net.Uri
import android.webkit.ValueCallback
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import android.app.Activity
import android.content.Intent
import android.util.Log
import android.view.MotionEvent
import android.webkit.ConsoleMessage
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import com.example.homeworkreminder.BuildConfig
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class HomeworkWebActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_DETAIL = "homework_detail"
        private const val EXTRA_WAIT = "homework_wait"
        private data class PendingDetail(val target: String, val answer: String?, val stillCurrent: () -> Boolean, val preferAnswer: Boolean, val course: Boolean = false)
        private var pendingDetail: PendingDetail? = null
        private var waitingJob: String? = null

        /** @param answer 详情页自己给出的答题页地址；为空表示站点没提供，不提供入口。 */
        internal fun openDetail(context: Context, url: String, answer: String?, stillCurrent: () -> Boolean) {
            open(context, url, answer, stillCurrent, preferAnswer = false)
        }

        internal fun openSubmittedDetail(context: Context, url: String, answer: String?, stillCurrent: () -> Boolean) {
            open(context, url, answer, stillCurrent, preferAnswer = true)
        }

        private fun open(context: Context, url: String, answer: String?, stillCurrent: () -> Boolean, preferAnswer: Boolean) {
            val target = HomeworkPage.mobileDetail(url) ?: return
            launch(context, PendingDetail(target, HomeworkPage.verifiedPhoneAnswer(target, answer), stillCurrent, preferAnswer))
        }

        internal fun openNoticeTarget(context: Context, url: String?, stillCurrent: () -> Boolean): Boolean {
            val target = HomeworkPage.noticeTarget(url) ?: return false
            if (!stillCurrent()) return false
            // 通知页和课程列表共用返回、加载失败与重试逻辑。
            launch(context, PendingDetail(target, null, stillCurrent, preferAnswer = false, course = true))
            return true
        }

        /**
         * 链接还没到手（冷启动后详情链接只在内存）时先打开详情页，
         * 顶部栏和「正在获取详情」立刻可见，链接由 [DetailWait] 送到后再加载。
         */
        internal fun openWaitingDetail(context: Context, job: String) {
            waitingJob = job
            try {
                context.startActivity(Intent(context, HomeworkWebActivity::class.java).putExtra(EXTRA_WAIT, true))
            } catch (error: RuntimeException) {
                waitingJob = null
                throw error
            }
        }

        private fun launch(context: Context, detail: PendingDetail) {
            pendingDetail = detail
            try {
                context.startActivity(Intent(context, HomeworkWebActivity::class.java).putExtra(EXTRA_DETAIL, true))
                // 页面本身要等网络，再叠一层系统转场动画只是把「点了没反应」拉长。
                // 直接出现，用户马上看到进度条，感知快很多。
                (context as? Activity)?.overridePendingTransition(0, 0)
            } catch (error: RuntimeException) {
                pendingDetail = null
                throw error
            }
        }
    }

    private var coursePage = false
    private lateinit var initialTarget: String
    private lateinit var detailTarget: String
    private var answerTarget: String? = null
    private var sessionGuard: (() -> Boolean)? = null
    private var browser: WebView? = null
    private var navigationNotice by mutableStateOf<String?>(null)
    private var rendererGone by mutableStateOf(false)
    private var rendererFailures by mutableStateOf(0)
    private var loading by mutableStateOf(true)
    // 首屏内容是否已经上屏；用来在真正出内容前给一点反馈。
    private var contentVisible by mutableStateOf(false)
    private var failed by mutableStateOf(false)
    // 链接还没到时不渲染 WebView，但顶部栏照旧立着。
    private var detailReady by mutableStateOf(false)
    private var waitJobId by mutableStateOf<String?>(null)
    private var waitError by mutableStateOf<String?>(null)

    private val submitOutcomeGate = SubmitOutcomeGate()
    private var submitObserverToken: String? = null
    private var submitObserverUrl: String? = null

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pickerOpen = false
    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        pickerOpen = false
        val callback = fileCallback
        fileCallback = null
        if (callback != null) {
            val files = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            callback.onReceiveValue(files?.takeIf { uris ->
                sessionGuard?.invoke() == true && uris.all { uri ->
                    uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
                        checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                }
            })
        }
    }

    private fun cancelPicker() {
        val callback = fileCallback
        fileCallback = null
        callback?.onReceiveValue(null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NavDiag.event("SESSION_${BuildConfig.VERSION_NAME}_${BuildConfig.VERSION_CODE}")
        val waiting = waitingJob?.takeIf { intent.getBooleanExtra(EXTRA_WAIT, false) }
        waitingJob = null
        val pending = pendingDetail
        pendingDetail = null
        if (waiting != null && savedInstanceState == null) {
            // 链接还没到手：先把详情页立起来，顶部栏立刻可见，不让用户对着列表页猜。
            waitJobId = waiting
        } else {
            val current = pending?.takeIf { intent.getBooleanExtra(EXTRA_DETAIL, false) && it.stillCurrent() }
            if (current == null || savedInstanceState != null) {
                android.widget.Toast.makeText(this, "详情链接已失效，请返回作业重新同步。", android.widget.Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            coursePage = current.course
            detailTarget = current.target
            initialTarget = com.example.homeworkreminder.DetailRecovery.firstPage(detailTarget, current.answer, current.preferAnswer)
            sessionGuard = current.stillCurrent
            answerTarget = current.answer
            detailReady = true
        }
        setContent {
            HomeworkTheme {
                BackHandler { back() }
                MatchStatusBarToSurface()
                waitJobId?.let { job -> LaunchedEffect(job) { awaitDetail(job) } }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                        if (coursePage) {
                            // 学习通课程页自带标题栏（课程名 + 刷新 + 任务/章节/更多），
                            // 再叠一条「课程活动」就是两条标题栏，所以这里只留一个悬浮返回。
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                BrowserArea(Modifier.fillMaxSize())
                                FloatingBack(::back, Modifier.align(Alignment.TopStart).padding(8.dp))
                                // 网页首屏上屏前约 0.4 秒是空白；一条细进度条把「点了没反应」
                                // 变成「正在打开」，位置和系统标题栏进度条一致。
                                if (!contentVisible && !failed) LinearProgressIndicator(
                                    Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter),
                                )
                            }
                        } else {
                            Row(
                                Modifier.fillMaxWidth().padding(end = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f)) { WebHeader("作业详情", ::finish) }
                                if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp)
                            }
                            BrowserArea(Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
            }
        }
    }

    /** 网页区域；等待态和失败态也在这里，保证顶部栏总能先立起来。 */
    @Composable
    private fun BrowserArea(modifier: Modifier = Modifier) {
        if (!detailReady) {
            WaitingDetail(waitError, modifier) {
                DetailWait.cancel()
                finish()
            }
            return
        }
        navigationNotice?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        if (failed) TextButton(onClick = ::retry) {
            Text(if (coursePage) "重试：打开课程活动" else "重试：打开作业详情")
        }
        if (rendererGone) return
        // WebView 的构造和首次布局要几百毫秒，会把第一帧一起拖住，
        // 表现就是「顶部栏要等网页加载完才冒出来」。先让顶部栏单独画一帧，再挂 WebView。
        var attachBrowser by remember(rendererFailures) { mutableStateOf(false) }
        LaunchedEffect(rendererFailures) {
            withFrameNanos { }
            withFrameNanos { }
            attachBrowser = true
        }
        if (attachBrowser) {
            key(rendererFailures) {
                AndroidView(factory = { createBrowser() }, modifier = modifier.fillMaxWidth())
            }
        } else {
            Box(modifier.fillMaxWidth())
        }
    }

    /** 课程页里唯一的返回入口：浮在网页左上角，不占第二条标题栏。 */
    @Composable
    private fun FloatingBack(onClick: () -> Unit, modifier: Modifier = Modifier) {
        Surface(
            onClick = onClick,
            modifier = modifier.size(40.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            shadowElevation = 3.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回作业",
                    tint = MaterialTheme.colorScheme.onSurface)
            }
        }
    }

    /** 等 MainActivity 同步出链接。轮询而不是回调，是为了不把 Activity 引用存到静态里。 */
    private suspend fun awaitDetail(job: String) {
        while (true) {
            val payload = DetailWait.take(job)
            if (payload != null) {
                if (payload.failure != null) {
                    waitError = payload.failure
                    return
                }
                val target = payload.target
                if (target == null || !payload.stillCurrent()) {
                    waitError = "详情链接已失效，请返回作业重新同步。"
                    return
                }
                coursePage = false
                detailTarget = target
                answerTarget = payload.answer
                sessionGuard = payload.stillCurrent
                initialTarget = com.example.homeworkreminder.DetailRecovery.firstPage(target, payload.answer, preferAnswer = false)
                detailReady = true
                return
            }
            delay(120)
        }
    }

    private fun retry() {
        if (sessionGuard?.invoke() != true) {
            fail("DETAIL_EXPIRED", "详情链接已失效，请返回作业重新同步。")
            return
        }
        navigationNotice = null
        failed = false
        loading = true
        if (rendererGone) rendererGone = false else browser?.loadUrl(initialTarget)
    }

    private fun back() {
        navigationNotice = null
        if (waitJobId != null && !detailReady) {
            // 用户主动退出：告诉 MainActivity 别再往这个页面交接链接。
            DetailWait.cancel()
            finish()
            return
        }
        browser?.takeIf { it.canGoBack() }?.goBack() ?: finish()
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
        // 仅调试包开放 WebView 调试通道，供本地只读核对页面结构；正式包不受影响。
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        NavDiag.event("BROWSER_CREATED")
        // 多窗口保持默认关闭：window.open / target=_blank 由 WebView 当作当前页导航处理，
        // 与普通链接走同一条白名单校验；不再经过隐藏子窗口、手势时间窗和仅 GET 的闸门。
        settings.configureLearningWebView()
        webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                if (view !== browser || pickerOpen || failed || loading || sessionGuard?.invoke() != true ||
                    !HomeworkPage.allowed(view.url) || params.isCaptureEnabled ||
                    params.mode !in setOf(FileChooserParams.MODE_OPEN, FileChooserParams.MODE_OPEN_MULTIPLE)) return false
                fileCallback = callback
                pickerOpen = true
                try {
                    picker.launch(params.createIntent().apply {
                        action = Intent.ACTION_OPEN_DOCUMENT
                        addCategory(Intent.CATEGORY_OPENABLE)
                        setPackage(null)
                        component = null
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                    })
                } catch (_: android.content.ActivityNotFoundException) {
                    pickerOpen = false
                    cancelPicker()
                }
                return true
            }

            // Keep WebView's native dialog and its user-controlled result.
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                if (BuildConfig.DEBUG) NavDiag.event("JS_ALERT_LEN_${message.length}")
                return super.onJsAlert(view, url, message, result)
            }

            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                if (BuildConfig.DEBUG) NavDiag.event("JS_CONFIRM_LEN_${message.length}")
                return super.onJsConfirm(view, url, message, result)
            }

            override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean {
                if (BuildConfig.DEBUG) NavDiag.event("JS_PROMPT_LEN_${message.length}")
                return super.onJsPrompt(view, url, message, defaultValue, result)
            }

            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                // 只记级别与脱敏后的来源行号，不记正文；返回 true 同时阻止默认实现把脚本正文写进 logcat。
                val text = message.message().orEmpty()
                if (text.startsWith("${PROBE_PREFIX}SUBMIT_")) {
                    val token = submitObserverToken
                    if (token != null && !isFinishing && !failed && this@apply === browser &&
                        viewUrlMatchesSubmitObserver() && sessionGuard?.invoke() == true) {
                        when (submitOutcomeGate.consume(text, token)) {
                            SubmitOutcome.SUCCESS -> {
                                if (BuildConfig.DEBUG) NavDiag.event("SUBMIT_OK")
                                if (!SubmitSuccessSignal.publish(detailTarget, com.example.homeworkreminder.net.currentAccount())) {
                                    NavDiag.event("SUBMITTED_MARK_MISSING")
                                }
                                finish()
                            }
                            SubmitOutcome.FAILURE -> if (BuildConfig.DEBUG) NavDiag.event("SUBMIT_FAIL")
                            null -> Unit
                        }
                    }
                    return true
                }
                NavDiag.event("CONSOLE_${message.messageLevel().name}")
                if (BuildConfig.DEBUG) {
                    // 只放行探针自己的固定前缀，其余正文一律不落盘。
                    if (text.startsWith(PROBE_PREFIX)) NavDiag.event(text.removePrefix(PROBE_PREFIX).take(48))
                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        NavDiag.event("JS_ERR_${HomeworkPage.diagnosticTarget(message.sourceId())}_L${message.lineNumber()}")
                    }
                }
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (browser === view) {
                    cancelPicker()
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
                val blocked = !HomeworkPage.allowed(destination) ||
                    (request.isForMainFrame && destination.toHttpUrlOrNull() == answerTarget?.toHttpUrlOrNull() &&
                        sessionGuard?.invoke() != true)
                NavDiag.event(HomeworkPage.navLabel(request.url.toString(), request.isForMainFrame, request.method))
                if (BuildConfig.DEBUG) NavDiag.event("NAV_TARGET_${HomeworkPage.diagnosticTarget(destination)}")
                if (request.isForMainFrame) {
                    if (blocked) signal("NAV_BLOCKED", "此链接不在允许的学习通网页范围内，未打开。")
                    else navigationNotice = null
                } else if (blocked) {
                    NavDiag.event("SUBFRAME_BLOCKED_${HomeworkPage.blockedRequestLabel(request.url.toString())}")
                    debugEvent("SUBFRAME_BLOCKED")
                }
                return blocked
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (browser !== view) return
                // 每次主框架导航重新等首屏：否则返回上一页时进度条不会出现。
                contentVisible = false
                submitObserverToken = null
                submitObserverUrl = null
                if (BuildConfig.DEBUG) NavDiag.event("PAGE_START_TARGET_${HomeworkPage.diagnosticTarget(url)}")
                cancelPicker()
                loading = true
                failed = !HomeworkPage.allowed(url)
                NavDiag.event(if (failed) "PAGE_START_BLOCK" else "PAGE_START_ALLOW")
                if (failed) {
                    signal("NAV_BLOCKED", "此链接不在允许的学习通网页范围内，未打开。")
                    view.stopLoading()
                    loading = false
                }
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                if (browser !== view) return
                // 首屏内容已上屏：这是用户真正「看到页面」的时刻，比 onPageFinished 早得多。
                // 课程页只有悬浮返回键，不靠它就只能对着一片空白猜加载到哪了。
                NavDiag.event("PAGE_COMMIT")
                contentVisible = true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (browser !== view) return
                NavDiag.event("PAGE_FINISH")
                contentVisible = true
                if (!failed) NavDiag.event("PAGE_ROUTE_${HomeworkPage.routeLabel(url)}")
                // 调试包专用探针：包装而非改变站点行为，用固定前缀把「有没有调 window.open/
                // 有没有触发 submit/有没有脚本报错」带回来，正文不进日志。
                if (BuildConfig.DEBUG && !failed && HomeworkPage.routeLabel(url) == "PHONE_ANSWER") {
                    view.evaluateJavascript(probeScript, null)
                }
                // 主框架完成即收起加载圆环；SPA 改写历史时 url 可能与 view.url 不同。
                loading = false
                if (!failed && url == view.url && HomeworkPage.routeLabel(url) == "PHONE_ANSWER" &&
                    sessionGuard?.invoke() == true && submitObserverToken == null) {
                    val token = java.util.UUID.randomUUID().toString()
                    submitObserverToken = token
                    submitObserverUrl = url
                    view.evaluateJavascript("($submitObserverScript)('${token}')", null)
                }
                if (!coursePage && !failed && url == detailTarget && url == view.url && sessionGuard?.invoke() == true) {
                    val vx = url.toHttpUrlOrNull()?.queryParameterValues("vx")
                    NavDiag.event(if (vx == listOf("1")) "DETAIL_VX_ONE" else "DETAIL_VX_OTHER")
                    val target = answerTarget
                    if (target == null) NavDiag.event("ANSWER_ADAPT_NO_VERIFIED_LINK")
                    else {
                        val script = "($answerClickScript)(${org.json.JSONObject.quote(url)}, ${org.json.JSONObject.quote(target)})"
                        view.evaluateJavascript(script) { result ->
                            if (browser === view && view.url == url) {
                                // 只上报固定状态与是否原位替换，不含地址或正文。
                                val parts = result.trim('"').split(':')
                                NavDiag.event(when (parts.firstOrNull()) {
                                    "installed" -> "ANSWER_ADAPT_INSTALLED"
                                    "ambiguous" -> "ANSWER_ADAPT_AMBIGUOUS"
                                    "missing" -> "ANSWER_ADAPT_NO_CONTROL"
                                    else -> "ANSWER_ADAPT_SKIPPED"
                                })
                                NavDiag.event(if (parts.getOrNull(1) == "replaced") "ANSWER_ADAPT_CONTROL_REPLACED"
                                    else "ANSWER_ADAPT_CONTROL_KEEP_ORIGINAL")
                            }
                        }
                    }
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (browser === view) {
                    cancelPicker()
                    NavDiag.event(if (isReload) "HISTORY_RELOAD" else "HISTORY")
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (browser !== view) return
                if (request.isForMainFrame) {
                    NavDiag.event("ERR_MAIN_${error.errorCode}")
                    fail()
                } else if (BuildConfig.DEBUG) {
                    // 子框架与异步资源失败此前完全不可见。
                    NavDiag.event("ERR_SUB_${error.errorCode}")
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (browser !== view) return
                if (request.isForMainFrame) {
                    NavDiag.event("HTTP_MAIN_${error.statusCode}")
                    fail("LOAD_HTTP_FAILED")
                } else if (BuildConfig.DEBUG) {
                    NavDiag.event("HTTP_SUB_${error.statusCode}")
                }
            }

            /** 调试包专用：非 GET 请求才记，用来区分「处理函数没跑」与「请求发了但失败」。 */
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (browser === view && BuildConfig.DEBUG && request.method != "GET") {
                    NavDiag.event("REQ_${request.method.uppercase()}_${HomeworkPage.diagnosticRequest(request.url.toString())}")
                }
                return super.shouldInterceptRequest(view, request)
            }
        }
        loadUrl(initialTarget)
    }

    private fun viewUrlMatchesSubmitObserver(): Boolean =
        submitObserverUrl?.let { it == browser?.url } == true

    private val submitObserverScript by lazy {
        assets.open("homework-submit-observer.js").bufferedReader().use { it.readText() }
    }

    private val answerClickScript by lazy {
        assets.open("homework-answer-click.js").bufferedReader().use { it.readText() }
    }

    private fun signal(kind: String, notice: String?) {
        navigationNotice = notice
        debugEvent(kind)
    }

    private fun debugEvent(kind: String) {
        if (BuildConfig.DEBUG) Log.d("HomeworkWebNav", kind)
    }

    private fun fail(kind: String = "LOAD_FAILED", notice: String = if (coursePage) "课程活动加载失败，请重试。" else "作业详情加载失败，可重试或返回作业。") {
        NavDiag.event("FAIL_$kind")
        signal(kind, notice)
        failed = true
        loading = false
    }

    override fun onDestroy() {
        // 页面没了就别再往它手里交接链接。
        if (waitJobId != null) DetailWait.cancel()
        cancelPicker()
        browser?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.destroy()
        }
        browser = null
        super.onDestroy()
    }
}

/** 链接还没到手时的页面主体：顶部栏由外面统一渲染，这里只负责中间那块提示。 */
@Composable
private fun WaitingDetail(error: String?, modifier: Modifier = Modifier, onCancel: () -> Unit) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (error == null) {
            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
            Spacer(Modifier.size(16.dp))
            Text("正在获取作业详情…", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.size(6.dp))
            Text("同步完成后会自动打开", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(error, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.size(12.dp))
            TextButton(onClick = onCancel) { Text("返回作业") }
        }
    }
}

internal fun rendererRecoveryNotice(failures: Int): String =
    if (failures > 1) "LOAD_RENDERER_GONE：网页已多次停止。不会自动重试，可手动重试或返回作业。"
    else "LOAD_RENDERER_GONE：网页已停止，可手动重试或返回作业。"

/** 探针回传前缀：只有带这个前缀的控制台文本会被记录。 */
private const val PROBE_PREFIX = "PROFER_PROBE:"

/** 只观察、不改写站点逻辑：window.open 原样转交，submit/error 仅旁听。 */
private const val probeScript = """
(function () {
  if (window.__proferProbe) { return; }
  window.__proferProbe = true;
  var originalOpen = window.open;
  window.open = function () {
    try { console.error('PROFER_PROBE:WINDOW_OPEN'); } catch (e) {}
    return originalOpen.apply(window, arguments);
  };
  document.addEventListener('submit', function () {
    try { console.error('PROFER_PROBE:FORM_SUBMIT'); } catch (e) {}
  }, true);
  window.addEventListener('error', function () {
    try { console.error('PROFER_PROBE:SCRIPT_ERROR'); } catch (e) {}
  }, true);
})();
"""
