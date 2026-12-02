# 低内存后台方案对比：WorkManager、精确闹钟与常驻服务

日期：2026-11-29　范围：B5（作业截止提醒）后续调研　任务图节点：37068770-9cc6-45df-bbd8-34b0532bee22

## 结论

1. **维持现状**：本应用继续用 WorkManager（每档一个唯一命名的一次性任务 + 持久状态对账），不引入前台服务，也不引入精确闹钟。理由见第三节：通知类需求对"分钟级误差"不敏感，而精确闹钟要付出 `SCHEDULE_EXACT_ALARM` 权限与 Play 政策的代价。
2. **没有任何一种方案能做到"零内存"**。WorkManager 的 Worker 同样跑在**应用自己的进程**里（官方 `JobScheduler` 文档原文："will be executed in your application's own process"），系统要执行任务时必然先把进程拉起来。可以承诺的是"**空闲时不留常驻进程，进程可被系统回收，需要时再被拉起**"，不能承诺"不占内存"。
3. **"常驻通知"不等于"常驻进程"**。参考实现 xxt-Tool 的"常驻通知"只是一个 `FLAG_NO_CLEAR` 的通知（`ReminderNotifications.kt`），其清单里**没有任何 `<service>` 声明**——通知由系统持有，进程照样可以被回收。真正钉住进程的是**前台服务**，代价是常驻通知 + `FOREGROUND_SERVICE` 权限 + 数十 MB 常驻内存。
4. 实测（本机 Android 10）：本应用后台缓存进程 PSS ≈ **105 MB**（其中共享代码页 ≈ 55 MB），提醒开启时注册 **20 条** JobScheduler 任务，合并清单**不含**任何精确闹钟权限。

## 一、许可证明确的参考实现

### 1.1 WorkManager 官方样例

| 仓库 | 许可证 | 取用的部分 |
|---|---|---|
| [google-developer-training/basic-android-kotlin-compose-training-workmanager](https://github.com/google-developer-training/basic-android-kotlin-compose-training-workmanager) | Apache-2.0 | `workers/BlurWorker.kt`、`CleanupWorker.kt`、`SaveImageToFileWorker.kt`、`WorkManagerBluromaticRepository.kt`、`WorkerUtils.kt`（在 Worker 里建渠道并发通知的标准写法） |
| [android/codelab-android-workmanager](https://github.com/android/codelab-android-workmanager) | Apache-2.0 | 一次性/链式任务的入门结构 |
| [androidx/androidx](https://github.com/androidx/androidx)（`work/`） | Apache-2.0 | 库本体，WorkManager 行为以它为准 |

`WorkerUtils.makeStatusNotification()` 的要点与本项目一致：API 26+ 先 `createNotificationChannel`（`IMPORTANCE_HIGH`），再用 `NotificationCompat.Builder` + `NotificationManagerCompat.notify()` 发通知。差别在于本项目把渠道固定为 `deadline_early`/`deadline_urgent` 两档，而不是一条调试渠道。

### 1.2 精确闹钟参考：[siye4366/xxt-Tool](https://github.com/siye4366/xxt-Tool)（MIT，Kotlin）

同领域（学习通作业提醒），实现方式与本项目不同，是很好的对照：

- **清单**（`app/src/main/AndroidManifest.xml`）：`POST_NOTIFICATIONS`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`、`USE_EXACT_ALARM`；`ReminderAlarmReceiver`、`ReminderBootReceiver`（监听 `BOOT_COMPLETED` / `TIME_SET` / `TIMEZONE_CHANGED`）。**没有 `<service>`**。
- **精确闹钟**（`ReminderAlarmScheduler.kt`）：只维护**一条**闹钟，指向"下一次需要提醒的时刻"；`canScheduleExactAlarms()` 为真用 `setExactAndAllowWhileIdle`，否则退回 `setAndAllowWhileIdle`，并捕获 `SecurityException`。源码注释直接写明取舍：*"用精确闹钟补足 WorkManager 在清后台后的延迟；进程被杀后闹钟仍能拉起检查。"*
- **WorkManager 兜底**（`ReminderWorker.kt`）：`PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES)` + `NetworkType.CONNECTED` 约束 + `enqueueUniquePeriodicWork(KEEP)`，注释为"后台兜底：每 15 分钟抓一次并检查提醒"。
- **常驻通知**（`ReminderNotifications.kt`）：独立低优先级渠道 `persistent_reminder`，`setOnlyAlertOnce(true)`、`setSilent(true)`、`notification.flags |= FLAG_NO_CLEAR`，**不是** `startForeground`。

两者策略差异可以直接概括成一句话：xxt-Tool 是"**粗粒度轮询 + 单条精确闹钟校准 + 开机重排**"，本项目是"**每档精确建一条一次性任务 + 持久状态对账**"。前者省任务数但依赖精确闹钟权限，后者任务数随档位数增长（20 条）但不需要任何特殊权限。

## 二、官方文档核对

| 问题 | 官方原文要点 | 来源 |
|---|---|---|
| 任务能否跨进程死亡/重启存活 | "WorkManager features a robust scheduling mechanism that lets tasks persist across app restarts and device reboots." | [Task scheduling](https://developer.android.com/develop/background-work/background-tasks/persistent) |
| Worker 跑在哪个进程 | `JobScheduler`："This is an API for scheduling various types of jobs against the framework that will be executed in your application's own process." | [JobScheduler 参考](https://developer.android.com/reference/android/app/job/JobScheduler) |
| 任务运行期间是否会被打断 | "While a job is running, the system holds a wakelock on behalf of your app." | 同上 |
| 周期任务的时间精度 | "Periodic work has a minimum interval of 15 minutes." / "execution may be delayed because WorkManager is subject to OS battery optimizations, such as doze mode." | [PeriodicWorkRequest 参考](https://developer.android.com/reference/androidx/work/PeriodicWorkRequest) |
| 系统何时回收进程 | "a well-running system ... regularly kills the cached apps as needed"；"Since cached processes can be killed by the system at any time, apps should cease all work while in the cached state." | [Processes and app lifecycle](https://developer.android.com/guide/components/activities/process-lifecycle) |
| Doze 对任务/闹钟的影响 | "During this maintenance window, the system runs all pending syncs, jobs, and alarms"；Doze 会推迟 `JobScheduler`/`WorkManager`；`setAndAllowWhileIdle()`/`setExactAndAllowWhileIdle()` 可在 Doze 中触发 | [Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby) |
| 精确闹钟的代价 | "AlarmManager's exact alarms wake a device from Doze mode. It is therefore not efficient in terms of power and resource management." | Task scheduling（同上） |
| 精确闹钟权限 | `SCHEDULE_EXACT_ALARM` 由用户授予；"is not pre-granted to fresh installs of apps targeting Android 13 (API level 33) and higher"；`USE_EXACT_ALARM` 自动授予但"Subject to an upcoming Google Play policy" | [Schedule alarms](https://developer.android.com/develop/background-work/services/alarms/schedule) |
| 前台服务的前提 | "Foreground services show a status bar notification to make users aware that your app is performing a task in the foreground"；"Only use a foreground service when your app needs to perform a task that is noticeable by the user" | [Foreground services overview](https://developer.android.com/develop/background-work/services/fgs) |

## 三、三种方案对比

| 维度 | WorkManager（本项目现状） | 精确闹钟 + 广播（xxt-Tool 主线） | 前台服务 / 常驻通知 |
|---|---|---|---|
| 进程是否常驻 | 否，任务跑完即可被回收 | 否，广播处理完即可被回收 | 是，服务存活期间进程为 service 级，优先级明显高于缓存进程 |
| 系统是否按需拉起 | 是（框架行为：任务在应用进程内执行，触发时系统启动进程） | 是（广播同理） | 不适用 |
| 空闲内存占用 | 进程被回收后为 0；缓存态仍有 PSS（本机实测 ≈105 MB，含共享页） | 同上 | 常驻期间持续占用，且服务本身要常驻内存 |
| Doze 下行为 | 推迟到维护窗口（分钟到小时级延迟） | `setExactAndAllowWhileIdle` 可穿透 Doze；`setAndAllowWhileIdle` 受配额限制 | 服务继续运行，但系统仍可杀；省电模式可能限制后台 |
| 需要的权限 | 无（仅通知权限） | `SCHEDULE_EXACT_ALARM`（用户可撤销）或 `USE_EXACT_ALARM`（受 Play 政策限制）+ `RECEIVE_BOOT_COMPLETED` | `FOREGROUND_SERVICE` +（Android 14+）`FOREGROUND_SERVICE_*` 类型 + 通知权限 |
| 时间精度 | 不保证，可能晚数分钟到更久 | 秒级（权限允许时） | 秒级（但要自己维持计时） |
| 用户可见成本 | 无 | 无 | 常驻通知，用户可感知 |
| 主要失败模式 | 用户"强行停止"会取消全部任务 | 同左；但开机/时间变更广播可重建 | 服务被系统杀掉后需重启；国产 ROM 常驻限制 |

**框架行为与实测的边界**：上表"系统按需拉起""进程可被回收"来自官方文档对框架的描述；本机实测只覆盖了内存占用与任务登记/取消，未覆盖"进程被回收后由系统自动拉起执行任务"（见第五节限制）。

## 四、本机实测数据（SM-G8750 / Android 10 / SDK 29）

| 项目 | 方法 | 结果 |
|---|---|---|
| 后台缓存进程内存 | `dumpsys meminfo com.example.homeworkreminder` | TOTAL PSS **105 119 KB**；Java Heap 11 468 KB；Native Heap 13 804 KB；Code 56 360 KB；System 11 275 KB |
| 任务登记量 | `dumpsys jobscheduler \| grep -c 'JOB #u0a238'` | 开启提醒后 **20** 条 `SystemJobService`（2 条 Debug 合成 + 18 条真实档位） |
| 权限面 | 合并清单（aapt2 dump） | 含 `POST_NOTIFICATIONS`/`WAKE_LOCK`/`RECEIVE_BOOT_COMPLETED`/`FOREGROUND_SERVICE`；**不含** `SCHEDULE_EXACT_ALARM`/`USE_EXACT_ALARM` |
| 关闭开关后的清理 | 应用内关闭开关 | 任务 20 → 0，已投递提醒通知同步清空 |
| 强行停止 | `am force-stop` | 任务 20 → 0；重新打开应用后恢复 20 |
| 送达 | 前台 / 后台 / 息屏 / 系统省电模式 | 四类场景下两档提醒均按时送达 |

**关于 105 MB 这个数字**：PSS 统计包含与其他进程共享的代码页（本机 Code 一项就有 56 MB，绝大部分是共享的 framework/库映射）。它说明的是"进程存在时的内存足迹"，不能当作本应用的独占增量；进程被系统回收后这部分归零。

## 五、测量方法与限制

想复核内存，用这几条：

```bash
adb shell dumpsys meminfo com.example.homeworkreminder     # 当前 PSS/RSS
adb shell dumpsys procstats --hours 3                       # 一段时间内的进程驻留占比
adb shell dumpsys jobscheduler | grep -c 'JOB #u0a238'      # 登记的任务数
```

限制：

- **未实测"进程被回收后由系统拉起"**：原计划用 `am kill`（只杀后台进程）验证"杀掉后任务仍能送达"，但执行前设备进入锁屏（`mCurrentFocus=StatusBar`，锁屏时钟），按约束不绕过锁屏，该条只能作为框架行为陈述，不算实测证据。
- 本机是 Android 10，`POST_NOTIFICATIONS` 运行时权限、`FOREGROUND_SERVICE_*` 类型化权限都不适用，相关结论全部来自官方文档。
- 未做真机 Doze 实测（设备 USB 充电不进 Doze），Doze 结论来自文档。
- 未对 xxt-Tool 做编译或运行验证，只读其源码与清单。

## 六、建议

1. **保持 WorkManager**：通知类需求的误差容忍度远大于分钟级，现有实现不需要精确闹钟权限，也不会因为 Android 13+ 不预授予 `SCHEDULE_EXACT_ALARM` 而在新设备上退化。
2. **若将来要求"分钟级准时"**：按 xxt-Tool 模式补一条指向"下一次提醒"的精确闹钟，并加 `BOOT_COMPLETED`/`TIME_SET`/`TIMEZONE_CHANGED` 重排；同时要在 UI 上处理"权限被拒"的降级提示，并接受 Play 对 `USE_EXACT_ALARM` 的政策审查。
3. **不引入前台服务**：本项目没有"用户可感知的持续任务"，加前台服务只会换来一条常驻通知和更高的常驻内存。
4. **对外表述**：可以说"空闲时不在后台常驻、进程可被系统回收"，不要说"零内存占用"或"绝对准时"。

## 七、来源清单

| 来源 | 类型 | 许可证 | 访问日期 |
|---|---|---|---|
| https://github.com/google-developer-training/basic-android-kotlin-compose-training-workmanager | 代码 | Apache-2.0 | 2026-11-29 |
| https://github.com/android/codelab-android-workmanager | 代码 | Apache-2.0 | 2026-11-29 |
| https://github.com/androidx/androidx | 代码 | Apache-2.0 | 2026-11-29 |
| https://github.com/siye4366/xxt-Tool | 代码 | MIT | 2026-11-29 |
| https://developer.android.com/develop/background-work/background-tasks/persistent | 文档 | Google 内容许可 | 2026-11-29 |
| https://developer.android.com/reference/android/app/job/JobScheduler | 文档 | Google 内容许可 | 2026-11-29 |
| https://developer.android.com/reference/androidx/work/PeriodicWorkRequest | 文档 | Google 内容许可 | 2026-11-29 |
| https://developer.android.com/guide/components/activities/process-lifecycle | 文档 | Google 内容许可 | 2026-11-29 |
| https://developer.android.com/training/monitoring-device-state/doze-standby | 文档 | Google 内容许可 | 2026-11-29 |
| https://developer.android.com/develop/background-work/services/alarms/schedule | 文档 | Google 内容许可 | 2026-11-29 |
| https://developer.android.com/develop/background-work/services/fgs | 文档 | Google 内容许可 | 2026-11-29 |
