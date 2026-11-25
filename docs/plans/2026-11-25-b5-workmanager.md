# B5 WorkManager 通知迁移 Implementation Plan

> **For Claude:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 保留默认关闭的作业截止通知，用 WorkManager 取代应用自行登记的闹钟。

**Architecture:** `ReminderPlanner` 仍用可注入的时钟规划档位。对每个未来档位登记一个有唯一名称的本地 `OneTimeWorkRequest`，名称包含不透明作业键、档位和截止版本；运行时重新检查 DataStore 和最后完整同步的缓存。首次对账按旧 PendingIntent 身份迁移，不引入后台网络同步。

**Tech Stack:** Kotlin 2.1.0、WorkManager 2.10.0、DataStore Preferences、Compose、Android SDK 35。

---

### 1. 用单测锁定调度语义

文件：`app/app/src/main/java/com/example/homeworkreminder/reminder/ReminderPlanner.kt`，`app/app/src/test/java/com/example/homeworkreminder/reminder/ReminderPlannerTest.kt`。

1. 以假时钟验证同一档同一截止的任务名不变、延期后变更，已送达不重复登记。
2. 保留已登记且未到截止的延迟任务，但不对新发现的过时档位补排。取消后持久状态和 Worker 的二次核对应共同阻止旧通知。
3. 在 `app` 下运行 `./gradlew --offline testDebugUnitTest`，期望全部通过。

### 2. 接入 WorkManager，迁移旧排程

文件：`app/app/build.gradle.kts`、`app/app/src/main/AndroidManifest.xml`、`app/app/src/main/java/com/example/homeworkreminder/reminder/{ReminderRuntime,ReminderStore,ReminderWorker,LegacyReminderCleanup}.kt`。

1. 启用版本目录现有的 `implementation(libs.androidx.work)`；移除应用自己的精确权限、开机和精确权限变更接收器。WorkManager 自身的合并权限与组件保留。
2. 首次对账用旧广播 action、组件和档位 URI 查找并取消旧 PendingIntent；成功后记录迁移标记。取消旧任务后持久化新计划，再按未来档位 `KEEP` 登记；重复刷新不重置同一任务。
3. `ReminderWorker` 以作业键、档位、截止版本重新核对，通知沿用两个渠道及点击定位。不传作业名、账号或链接给调度器。

### 3. 调整设置和验收

文件：`app/app/src/main/java/com/example/homeworkreminder/ui/{ReminderControls,ReminderSettingsDialog}.kt`。保留开关、权限、档位与后台设置入口，移除精确闹钟入口，Debug 说明匹配真实延时。

1. 在 `app` 下分别运行 `./gradlew --offline testDebugUnitTest`、`./gradlew --offline lintDebug`、`./gradlew --offline assembleDebug`；验证签名、APK 哈希及 APK 不含 `SCHEDULE_EXACT_ALARM`。如必要，依赖解析只按已有仓库配置尝试，网络失败即停止报告。
2. 三星 Android 10 覆盖安装；核对原登录、默认关及档位；排测试通知，在通知栏核对实际送达、点击返回测试作业，检查过滤后的 crash 缓冲。
3. 再排一次并立即关开关，核对系统提醒任务已取消，过触发点后也无测试通知；确认复原，不重启。

工作区没有 Git 元数据，不创建 worktree 或执行提交。`PLAN.md` 和 `BUILD-PLAN.md` 不修改。
