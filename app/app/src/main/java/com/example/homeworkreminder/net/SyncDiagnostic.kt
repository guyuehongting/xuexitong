package com.example.homeworkreminder.net

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

internal data class SyncDiagnostic(
    val stage: Stage,
    val index: Int,
    val total: Int,
    val reason: Reason,
) {
    data class ListStructure(val goTask: Boolean, val rows: Int, val continuation: Boolean)

    enum class Stage(val label: String, val unit: String) {
        WORK_LIST("作业列表", "门课"),
        WORK_DETAIL("作业详情", "项作业"),
    }

    sealed interface Reason {
        data class HttpStatus(val code: Int) : Reason
        enum class Category(val label: String) : Reason {
            TIMEOUT("网络超时"),
            STRUCTURE("结构未识别"),
            LIST_CONTAINER("找不到列表容器"),
            LIST_EMPTY_MARKER("页面有无作业提示，但列表未确认"),
            LIST_ACCESS_MARKER("页面有登录或权限提示"),
            LIST_ERROR_MARKER("页面有服务错误提示"),
            LIST_JSON("返回了非预期 JSON"),
            LIST_BLANK("响应为空"),
            LIST_ROWS("容器内没有可识别的作业行"),
            LIST_TITLE("作业行缺少标题"),
            LIST_STATUS("作业行状态未识别"),
            LIST_STATUS_CONFLICT("同一作业的状态不一致"),
            LIST_IDENTITY("作业行缺少可信标识或详情入口"),
            LIST_CONTINUATION("有续页信号，尚未确认如何读取完整列表"),
            LIST_INCOMPLETE("缺少作业列表完整或末页标记"),
            DYNAMIC_SHELL("页面尚未提供可核对的内容"),
            REDIRECT("无法跟随页面跳转"),
            NETWORK("网络读取失败"),
        }

        companion object {
            fun from(error: IOException): Reason = when (error) {
                is HttpStatusFailure -> HttpStatus(error.code)
                is UnrecognizedRedirect -> Category.REDIRECT
                is UnrecognizedWorkList -> error.reason
                is UnrecognizedPage -> Category.STRUCTURE
                is SocketTimeoutException -> Category.TIMEOUT
                is InterruptedIOException -> if (error.message == "timeout") Category.TIMEOUT else Category.NETWORK
                else -> Category.NETWORK
            }
        }
    }

    fun userMessage(): String = when (reason) {
        Reason.Category.LIST_ACCESS_MARKER, Reason.HttpStatus(403) -> "请先在学习通核对该课程的访问权限。"
        Reason.HttpStatus(429) -> "请求过于频繁，请稍后重试。"
        Reason.Category.TIMEOUT, Reason.Category.NETWORK -> "请检查网络后重试。"
        else -> "请稍后重试，或在学习通查看作业。"
    }

    fun displayText(): String {
        val label = when (reason) {
            is Reason.HttpStatus -> " HTTP ${reason.code}"
            is Reason.Category -> if (reason == Reason.Category.STRUCTURE) reason.label else "：${reason.label}"
        }
        val code = (reason as? Reason.Category)?.name
        return "第 $index/$total ${stage.unit}：${stage.label}$label" +
            if (stage == Stage.WORK_LIST) " · 数量未确认 [${code ?: "HTTP"}]" else ""
    }
}

internal class UnrecognizedWorkList(val reason: SyncDiagnostic.Reason.Category) : UnrecognizedPage()
internal class HttpStatusFailure(val code: Int) : IOException()
internal class PartialSync(val diagnostic: SyncDiagnostic) : IOException()
