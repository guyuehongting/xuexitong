package com.example.homeworkreminder.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.homeworkreminder.net.LOGIN_URL
import com.example.homeworkreminder.net.currentAccount

class LoginActivity : ComponentActivity() {
    private var loading by mutableStateOf(true)
    private var failed by mutableStateOf(false)
    private var browser: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        TextButton(onClick = { finish() }) { Text("返回作业") }
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (failed) {
                            TextButton(onClick = { browser?.loadUrl(LOGIN_URL) }) { Text("登录页面加载失败，重试") }
                        }
                        AndroidView(factory = { createBrowser() }, modifier = Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser() = WebView(this).apply {
        browser = this
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                val host = url.host.orEmpty()
                return url.scheme != "https" || (host != "chaoxing.com" && !host.endsWith(".chaoxing.com"))
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                failed = false
                loading = true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) showError()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (request.isForMainFrame) showError()
            }

            override fun onPageFinished(view: WebView, url: String) {
                loading = false
                if (!failed && android.net.Uri.parse(url).host == "i.chaoxing.com" && currentAccount() != null) {
                    CookieManager.getInstance().flush()
                    setResult(Activity.RESULT_OK)
                    finish()
                }
            }
        }
        // Explicit login after an expired session must start with a fresh WebView session.
        CookieManager.getInstance().removeAllCookies {
            if (!isDestroyed && !isFinishing) loadUrl(LOGIN_URL)
        }
    }

    private fun showError() {
        loading = false
        failed = true
    }

    override fun onDestroy() {
        browser?.let { webView ->
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        browser = null
        super.onDestroy()
    }
}
