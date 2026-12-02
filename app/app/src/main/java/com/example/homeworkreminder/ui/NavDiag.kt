package com.example.homeworkreminder.ui

import android.util.Log
import com.example.homeworkreminder.BuildConfig

/**
 * 诊断事件上报：只写事件类别和白名单判定结果。
 * 不记录 URL 查询参数、页面标题/正文、Cookie、请求头、脚本报错原文或触摸坐标。
 */
internal object NavDiag {
    private const val TAG = "HomeworkDiag"

    // 调试包放宽上限：一次答题→提交的交互（9 个 iframe 的导航 + 每次点击两条触摸事件）
    // 很容易吃满旧上限，之后事件会被静默丢弃，让"没有日志"变成假象。正式包维持原上限。
    private val perKindLimit = if (BuildConfig.DEBUG) 400 else 40
    private val totalLimit = if (BuildConfig.DEBUG) 4000 else 400

    private val counts = HashMap<String, Int>()
    private var total = 0

    /** shouldInterceptRequest 在 WebView 线程回调，统计必须串行化。 */
    @Synchronized
    fun event(kind: String) {
        if (total >= totalLimit) return
        val seen = (counts[kind] ?: 0) + 1
        counts[kind] = seen
        total++
        if (seen <= perKindLimit) Log.i(TAG, if (seen == 1) kind else "$kind#$seen")
    }
}
