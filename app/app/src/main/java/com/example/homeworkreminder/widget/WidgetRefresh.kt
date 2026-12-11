package com.example.homeworkreminder.widget

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object WidgetRefresh {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshLock = Mutex()

    fun all(context: Context) = request(context, TodayClassesWidget)
    fun schedule(context: Context) = all(context)
    fun homework(context: Context) = all(context)
    fun notices(context: Context) = all(context)

    private fun request(context: Context, widget: GlanceAppWidget) {
        val app = context.applicationContext
        scope.launch {
            try {
                refreshLock.withLock {
                    val ids = GlanceAppWidgetManager(app).getGlanceIds(widget.javaClass)
                    for (id in ids) {
                        try {
                            val previous = getAppWidgetState(app, PreferencesGlanceStateDefinition, id)[widgetRevision]
                            refreshWidgetRevision(previous, writeRevision = { revision ->
                                updateAppWidgetState(app, id) { prefs ->
                                    if (revision == null) prefs.remove(widgetRevision)
                                    else prefs[widgetRevision] = revision
                                }
                            }, update = { widget.update(app, id) })
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            // 一个实例更新失败时，其余桌面实例仍应刷新。
                            Log.w("WidgetRefresh", "刷新小组件实例失败：$id", error)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("WidgetRefresh", "刷新小组件失败：${widget.javaClass.simpleName}", error)
            }
        }
    }
}

internal suspend fun refreshWidgetRevision(
    previous: Int?,
    writeRevision: suspend (Int?) -> Unit,
    update: suspend () -> Unit,
) {
    // 活跃的 Glance 会话在 update 时读取版本号，所以先写新版本，更新失败时恢复原值。
    writeRevision((previous ?: 0) + 1)
    try {
        update()
    } catch (error: Exception) {
        // 取消也是更新未完成，仍需尝试恢复版本，并保留原始错误供调用方处理。
        withContext(NonCancellable) {
            try {
                writeRevision(previous)
            } catch (rollbackError: Exception) {
                if (rollbackError !== error) error.addSuppressed(rollbackError)
            }
        }
        throw error
    }
}

