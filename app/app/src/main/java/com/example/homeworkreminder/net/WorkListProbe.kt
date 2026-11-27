package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import com.example.homeworkreminder.data.HomeworkTask
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

internal data class WorkListResponse(val status: Int, val media: Media) {
    enum class Media(val label: String) { HTML("HTML"), JSON("JSON"), OTHER("其他"), UNSPECIFIED("未声明") }
}

internal data class WorkListProbeResult(
    val page: Page,
    val redirected: Boolean,
    val response: WorkListResponse? = null,
    val rowCount: Int? = null,
    val unsubmittedCount: Int? = null,
    val reason: SyncDiagnostic.Reason.Category? = null,
    val structure: SyncDiagnostic.ListStructure? = null,
) {
    enum class Page(val label: String, val matchesList: Boolean) {
        LIST("作业列表", true),
        EMPTY("已识别的空列表", true),
        EMPTY_HINT("其他页面（有空态提示，未验证）", false),
        LOGIN_OR_ACCESS("登录、限流或权限页面", false),
        OTHER("其他页面", false),
        UNAVAILABLE("未取得可识别页面", false),
    }

    fun displayText(): String = buildString {
        append("页面类别：${page.label}\nHTTP 跳转：${if (redirected) "有" else "无"}\n匹配列表结构：${if (reason == SyncDiagnostic.Reason.Category.LIST_CONTINUATION) "未确认" else if (page.matchesList) "是" else "否"}")
        response?.let { append("\nHTTP ${it.status} · 媒体类型：${it.media.label}") }
        reason?.let { append("\n${it.label}") }
        rowCount?.let { append("\n识别 $it 行") }
        structure?.let { appendLine(); append("goTask：${it.goTask} · 结构行：${it.rows} · 续页标志：${it.continuation}") }
        unsubmittedCount?.let { append("\n本次识别的未交：$it 项（供官方同课对照）") }
    }
}

internal suspend fun probeWorkList(
    course: Course,
    api: (() -> Unit, (WorkListResponse) -> Unit) -> ChaoxingApi,
): WorkListProbeResult {
    val redirected = AtomicBoolean(false)
    val response = AtomicReference<WorkListResponse?>()
    val connector = api({ redirected.set(true) }, response::set)
    fun result(page: WorkListProbeResult.Page, reason: SyncDiagnostic.Reason.Category? = null) =
        WorkListProbeResult(page, redirected.get(), response.get(), reason = reason, structure = connector.listStructure)
    return try {
        val rows = connector.fetchWorkList(course)
        val page = if (rows.isEmpty()) WorkListProbeResult.Page.EMPTY else WorkListProbeResult.Page.LIST
        result(page).copy(rowCount = rows.size, unsubmittedCount = rows.filter(HomeworkTask::isTodo).distinctBy { it.key }.size)
    } catch (_: LoginRequired) {
        result(WorkListProbeResult.Page.LOGIN_OR_ACCESS)
    } catch (error: UnrecognizedWorkList) {
        val page = when (error.reason) {
            SyncDiagnostic.Reason.Category.LIST_EMPTY_MARKER -> WorkListProbeResult.Page.EMPTY_HINT
            SyncDiagnostic.Reason.Category.LIST_ACCESS_MARKER -> WorkListProbeResult.Page.LOGIN_OR_ACCESS
            else -> WorkListProbeResult.Page.OTHER
        }
        result(page, error.reason)
    } catch (error: HttpStatusFailure) {
        val page = if (error.code == 403 || error.code == 429) WorkListProbeResult.Page.LOGIN_OR_ACCESS else WorkListProbeResult.Page.UNAVAILABLE
        result(page)
    } catch (_: IOException) {
        coroutineContext.ensureActive()
        result(WorkListProbeResult.Page.UNAVAILABLE)
    }
}
