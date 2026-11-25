package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

internal data class WorkListProbeResult(val page: Page, val redirected: Boolean) {
    enum class Page(val label: String, val matchesList: Boolean) {
        LIST("作业列表", true),
        EMPTY("已识别的空列表", true),
        EMPTY_HINT("其他页面（有空态提示，未验证）", false),
        LOGIN_OR_ACCESS("登录或权限页面", false),
        OTHER("其他页面", false),
        UNAVAILABLE("未取得可识别页面", false),
    }

    fun displayText(): String = "页面类别：${page.label}\nHTTP 跳转：${if (redirected) "有" else "无"}\n匹配列表结构：${if (page.matchesList) "是" else "否"}"
}

internal suspend fun probeWorkList(
    course: Course,
    api: (() -> Unit) -> ChaoxingApi,
): WorkListProbeResult {
    val redirected = AtomicBoolean(false)
    val page = try {
        val rows = api { redirected.set(true) }.fetchWorkList(course)
        if (rows.isEmpty()) WorkListProbeResult.Page.EMPTY else WorkListProbeResult.Page.LIST
    } catch (_: LoginRequired) {
        WorkListProbeResult.Page.LOGIN_OR_ACCESS
    } catch (error: UnrecognizedWorkList) {
        when (error.reason) {
            SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER -> WorkListProbeResult.Page.EMPTY_HINT
            SyncDiagnostic.Reason.Category.LIST_ACCESS_MARKER -> WorkListProbeResult.Page.LOGIN_OR_ACCESS
            else -> WorkListProbeResult.Page.OTHER
        }
    } catch (_: IOException) {
        coroutineContext.ensureActive()
        WorkListProbeResult.Page.UNAVAILABLE
    }
    return WorkListProbeResult(page, redirected.get())
}
