package com.example.homeworkreminder

/**
 * 点「查看详情」时的最小决策：只决定“直接打开 / 复用同步找回 / 先登录 / 等账号切换”，
 * 缺少链接的已完成或已截止作业不触发同步。
 */
internal object DetailRecovery {
    enum class Action { OPEN, SYNC, LOGIN, BUSY, MISSING_LINK }

    // Completion can remove the task from the pending list without ending its open session.
    fun stillCurrent(
        signedIn: Boolean, openedAccount: String, activeAccount: String?,
        liveAccount: String?, openedTarget: String, listedTarget: String?,
    ): Boolean = signedIn && openedAccount == activeAccount && openedAccount == liveAccount &&
        (listedTarget == null || listedTarget == openedTarget)


    fun firstPage(detail: String, verifiedAnswer: String?, preferAnswer: Boolean): String =
        if (preferAnswer) verifiedAnswer ?: detail else detail

    fun canSync(status: String): Boolean = status != "SUBMITTED" && status != "EXPIRED" &&
        status != com.example.homeworkreminder.ui.EXPIRED_UNSUBMITTED

    fun action(signedIn: Boolean, hasTarget: Boolean, switchingAccount: Boolean, canSync: Boolean = true): Action = when {
        !signedIn -> Action.LOGIN
        switchingAccount -> Action.BUSY
        hasTarget -> Action.OPEN
        canSync -> Action.SYNC
        else -> Action.MISSING_LINK
    }

    /** 同步完成后按稳定作业 ID 取详情；请求账号与当前账号不一致时不跨账号打开。 */
    fun resolve(requestId: String?, requestAccount: String?, activeAccount: String?, targets: Map<String, String>): String? {
        if (requestId == null || requestAccount == null || requestAccount != activeAccount) return null
        return targets[requestId]
    }
}
