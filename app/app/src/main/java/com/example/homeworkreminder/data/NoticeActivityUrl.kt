package com.example.homeworkreminder.data

import okhttp3.HttpUrl

private data class ActivityRoute(val host: String, val path: String)

private fun mobileActivity(path: String) = ActivityRoute("mobilewx.chaoxing.com", "/widget/weixin/$path")

// 生成链接和校验入口共用官方 H5 的路由，避免新增映射时两处清单不一致。
private val activityRoutes = mapOf(
    2 to mobileActivity("sign/stuSignController/preSign"),
    74 to mobileActivity("sign/stuSignController/preSign"),
    43 to mobileActivity("qvote/stuqvote/preVote"),
    11 to mobileActivity("pick/stuPickController/prePick"),
    59 to mobileActivity("pick/stuDrawLotsController/stuShowDrawLots2"),
    80 to mobileActivity("pick/stuDrawLotsController/stuShowDrawLots4"),
    4 to mobileActivity("answer/stuAnswerController/preAnswer"),
    42 to mobileActivity("vote/stuVoteController/preVote"),
    14 to mobileActivity("vote/stuVoteController/preVote"),
    23 to mobileActivity("score/stuScoreController/queryScore"),
    45 to ActivityRoute("mobilelearn.chaoxing.com", "/widget/notice/noticeView"),
)

internal fun isNoticeActivityRoute(url: HttpUrl): Boolean =
    ActivityRoute(url.host, url.encodedPath) in activityRoutes.values

/**
 * 收件箱打开时先预取哪一条：优先第一条未读且能直达的活动页，都读过了就取列表里
 * 第一条能直达的。预取一次能省掉整轮静态资源下载，但选错条目就白花流量，
 * 所以规则放在这里单测。
 */
internal fun preloadTarget(notices: List<InboxNotice>, uid: String?): String? =
    notices.firstOrNull { !it.isRead && it.notice.activityDetailUrl(uid) != null }
        ?.notice?.activityDetailUrl(uid)
        ?: notices.firstNotNullOfOrNull { it.notice.activityDetailUrl(uid) }

/** 类型未知或缺参数时留给调用方回退，避免跳到错误的活动。 */
internal fun Notice.activityDetailUrl(uid: String? = null): String? {
    val id = key.substringAfter("activity:", missingDelimiterValue = "")
    if (!key.startsWith("activity:") || id.isEmpty() || id.any { it !in '0'..'9' }) return null
    val route = activityRoutes[activeType] ?: return null
    val url = HttpUrl.Builder().scheme("https").host(route.host).encodedPath(route.path)
        .addQueryParameter("activeId", id)
    // 课程通知只认活动 ID，其他页面可以同时接收当前登录账号。
    if (activeType != 45 && uid != null) url.addQueryParameter("puid", uid)
    if (activeType == 80) {
        // 这一版抽签依赖班级和课程定位，少任何一个参数都应回退。
        url.addQueryParameter("classId", classId?.takeIf { it.isNotBlank() } ?: return null)
            .addQueryParameter("courseId", courseId?.takeIf { it.isNotBlank() } ?: return null)
    }
    if (activeType == 59 || activeType == 80) {
        url.addQueryParameter("DB_STRATEGY", "PRIMARY_KEY").addQueryParameter("STRATEGY_PARA", "activeId")
    }
    return url.build().toString()
}
