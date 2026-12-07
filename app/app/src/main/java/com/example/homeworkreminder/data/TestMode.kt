package com.example.homeworkreminder.data

import com.example.homeworkreminder.BuildConfig

/**
 * 常驻测试开关：验收「作业小浮点」和「截止提醒」时，不用等真实截止时间凑够条件，
 * 让这两个功能一直处于可用状态。**交付前把两个常量改回 false。**
 */
internal object TestMode {
    /** 演示模式：没有真实账号时，用本机示例数据演示列表、小浮点和应用内临期提醒。由 buildConfig 控制，正式包恒为 false。 */
    val demoMode: Boolean = BuildConfig.DEMO_MODE

    fun isDemoHomework(cache: HomeworkCache?): Boolean = demoMode && cache?.matches("demo") == true

    /** 小浮点：不再要求 12 小时内到期，只要还有未交作业就显示。 */
    const val alwaysShowHomeworkDot = false

    /**
     * 提醒：强制打开总开关，并在每次进入应用 / 同步完成后重新排两个测试档
     * （约 30 秒、90 秒后各一条通知），方便反复看通知栏样式。
     */
    const val alwaysTestReminders = false
}
