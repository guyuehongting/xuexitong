package com.example.homeworkreminder.data

import android.content.Context
import android.content.SharedPreferences

/** 本机作业摘要。登录会话由 WebView 管理。 */
class Prefs private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("hw_prefs", Context.MODE_PRIVATE)

    init {
        // 删除旧回退路径可能留下的字段，不读出或迁移它。
        if (sp.contains(LEGACY_COOKIE_KEY)) sp.edit().remove(LEGACY_COOKIE_KEY).apply()
    }

    @Synchronized
    internal fun homeworkCache(): HomeworkCache? = HomeworkCache.decode(sp.getString(KEY_HOMEWORK_CACHE, null))

    @Synchronized
    internal fun saveHomeworkCache(cache: HomeworkCache): Boolean {
        val previous = sp.getString(KEY_HOMEWORK_CACHE, null)
        if (sp.edit().putString(KEY_HOMEWORK_CACHE, cache.encode()).commit()) return true
        // A failed commit can still change the in-memory value.
        sp.edit().putString(KEY_HOMEWORK_CACHE, previous).apply()
        return false
    }

    companion object {
        private const val LEGACY_COOKIE_KEY = "cookie"
        private const val KEY_HOMEWORK_CACHE = "homework_snapshot"

        @Volatile
        private var instance: Prefs? = null

        fun get(context: Context): Prefs =
            instance ?: synchronized(this) {
                instance ?: Prefs(context.applicationContext).also { instance = it }
            }
    }
}
