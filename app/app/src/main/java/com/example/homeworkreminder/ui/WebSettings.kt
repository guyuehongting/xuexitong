package com.example.homeworkreminder.ui

import android.annotation.SuppressLint
import android.webkit.WebSettings

@SuppressLint("SetJavaScriptEnabled")
internal fun WebSettings.configureLearningWebView() {
    javaScriptEnabled = true
    domStorageEnabled = true
    allowFileAccess = false
    allowContentAccess = false
    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
}
