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
            LIST_EMPTY_MARKER("缺少列表容器，页面有明确的无作业提示"),
            LIST_ACCESS_MARKER("缺少列表容器，页面有登录或权限提示"),
            LIST_ERROR_MARKER("缺少列表容器，页面有服务错误提示"),
            LIST_JSON("缺少列表容器，返回了 JSON"),
            LIST_BLANK("缺少列表容器，响应为空"),
            LIST_ROWS("容器内没有可识别的作业行"),
            LIST_TITLE("作业行缺少标题"),
            LIST_STATUS("作业行状态未识别"),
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

    fun displayText(): String {
        val label = when (reason) {
            is Reason.HttpStatus -> " HTTP ${reason.code}"
            is Reason.Category -> if (reason == Reason.Category.STRUCTURE) reason.label else "：${reason.label}"
        }
        return "第 $index/$total ${stage.unit}：${stage.label}$label"
    }
}

internal class UnrecognizedWorkList(val reason: SyncDiagnostic.Reason.Category) : UnrecognizedPage()
internal class HttpStatusFailure(val code: Int) : IOException()
internal class PartialSync(val diagnostic: SyncDiagnostic) : IOException()
