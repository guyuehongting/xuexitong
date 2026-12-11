package com.example.homeworkreminder.ui

/**
 * 「点进去立刻看到详情页」的等待位。
 *
 * 详情链接只留在内存里、不落盘，所以冷启动后点一份作业必须先同步一次才能拿到链接。
 * 以前这段只是弹一句 toast 停在列表页，看起来像点坏了；同步完才突然跳出详情页。
 * 现在点下去就先打开详情页（顶部栏、加载提示立刻可见），
 * 同步拿到链接后由这里把链接交接给已经在屏幕上的那个页面。
 */
internal object DetailWait {
    data class Payload(
        val target: String?,
        val answer: String?,
        val stillCurrent: () -> Boolean,
        val failure: String? = null,
    )

    @Volatile private var jobId: String? = null
    @Volatile private var payload: Payload? = null

    @Synchronized
    fun begin(job: String) {
        jobId = job
        payload = null
    }

    @Synchronized
    fun deliver(job: String, target: String, answer: String?, stillCurrent: () -> Boolean) {
        if (jobId == job && payload == null) payload = Payload(target, answer, stillCurrent)
    }

    @Synchronized
    fun fail(job: String, message: String) {
        if (jobId == job && payload == null) payload = Payload(null, null, { false }, message)
    }

    @Synchronized
    fun take(job: String): Payload? = if (jobId == job) payload else null

    @Synchronized
    fun isWaiting(job: String): Boolean = jobId == job

    @Synchronized
    fun cancel() {
        jobId = null
        payload = null
    }
}
