package com.example.homeworkreminder

/**
 * 点「查看详情」时的最小决策：只决定“直接打开 / 复用同步找回 / 先登录 / 等账号切换”，
 * 不猜 URL，也不把带鉴权的详情地址写进任何存储。
 */
internal object DetailRecovery {
    enum class Action { OPEN, SYNC, LOGIN, BUSY }

    fun action(signedIn: Boolean, hasTarget: Boolean, switchingAccount: Boolean): Action = when {
        !signedIn -> Action.LOGIN
        switchingAccount -> Action.BUSY
        hasTarget -> Action.OPEN
        else -> Action.SYNC
    }

    /** 同步完成后按稳定作业 ID 取详情；请求账号与当前账号不一致时不跨账号打开。 */
    fun resolve(requestId: String?, requestAccount: String?, activeAccount: String?, targets: Map<String, String>): String? {
        if (requestId == null || requestAccount == null || requestAccount != activeAccount) return null
        return targets[requestId]
    }
}
