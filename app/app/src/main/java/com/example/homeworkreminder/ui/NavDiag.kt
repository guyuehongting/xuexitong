package com.example.homeworkreminder.ui

import android.util.Log

/**
 * 诊断事件上报：只写事件类别和白名单判定结果。
 * 不记录 URL、页面标题/正文、Cookie、请求头、脚本报错原文或触摸坐标。
 */
internal object NavDiag {
    private const val TAG = "HomeworkDiag"
    private const val PER_KIND_LIMIT = 40
    private const val TOTAL_LIMIT = 400
    private val counts = HashMap<String, Int>()
    private var total = 0

    fun event(kind: String) {
        if (total >= TOTAL_LIMIT) return
        val seen = (counts[kind] ?: 0) + 1
        counts[kind] = seen
        total++
        if (seen <= PER_KIND_LIMIT) Log.i(TAG, if (seen == 1) kind else "$kind#$seen")
    }
}
