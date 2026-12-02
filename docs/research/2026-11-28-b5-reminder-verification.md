# B5 作业截止通知：现状核查、参考实现与真机验证

日期：2026-11-28　范围：B5（截止提醒）　任务图节点：b4bff6e4-6603-4419-bc22-955c366db0f6

## 结论

现有代码已实现 B5 的六项设计（默认关闭、双渠道、权限引导、档位可调、同步后对账、跨重启持久化）。本轮唯一的源码改动是 Debug 路径的可观测性修正（见第六节），功能逻辑未变。跨重启恢复与 Android 13+ 权限交互尚未完成真机验收。

真机（Samsung SM-G8750 / Android 10 / SDK 29）已验证：前台送达、后台送达、息屏送达、系统省电模式下送达、渠道分级、点击通知后自动滚动到 Debug 提示条、重复排程不产生重复通知、强行停止后取消并重新打开恢复、关闭开关后清空排程与通知。

未验证（原因见第四节）：Android 13+ 的 `POST_NOTIFICATIONS` 运行时权限弹窗与拒绝分支；真实 Doze 深度休眠；重启后自动重排；真实作业条目的滚动高亮。

## 一、现状实现

| 文件 | 职责 |
|---|---|
| `reminder/ReminderPlanner.kt` | 纯逻辑规划，`Clock` 可注入；档位限定 1..43200 分钟并去重；同一（作业键，档位）只保留一条；已过触发点不补排；截止后不再发送 |
| `reminder/ReminderCoordinator.kt` | 对账：先完成取消（WorkManager + 通知），再保存状态，最后入队；`Mutex` 串行 + `NonCancellable` |
| `reminder/ReminderRuntime.kt` | `enqueueUniqueWork(name, KEEP, …)`；两个通知渠道；`PendingIntent` 点击携带作业键；通知权限判断 |
| `reminder/ReminderWorker.kt` | 校验入参（作业键、档位、截止时间），再向运行时二次核对 |
| `reminder/ReminderStore.kt` | DataStore 持久化 `ReminderState`（档位、待发槽位、账号标记、待取消队列） |
| `reminder/LegacyReminderCleanup.kt` | 迁移期清理旧的 AlarmManager 广播 |
| `ui/ReminderControls.kt`、`ui/ReminderSettingsDialog.kt` | 开关、档位增删、权限与后台设置入口、Debug 测试按钮 |
| `MainActivity.kt` | `onCreate` / `onNewIntent` 读取 `reminder.job`，切回作业页并定位 |

调度语义：`triggerAt = deadline - offset`；默认档位 720 分钟与 60 分钟；`deliver()` 要求当前时间落在 `[triggerAt, deadline)` 且开关仍开、未送达。

## 二、许可证明确的参考实现

1. **siye4366/xxt-Tool**（MIT，Kotlin，3 star）——与需求最接近的公开实现。
   - 单一「下一次触发」精确闹钟：`setExactAndAllowWhileIdle`，Android 12+ 无权限时降级 `setAndAllowWhileIdle`。
   - `ReminderBootReceiver` 监听 `BOOT_COMPLETED`、`TIME_SET`、`TIMEZONE_CHANGED` 重排。
   - 注释明确写着「用精确闹钟补足 WorkManager 在清后台后的延迟」。
   - 与本项目的差异：本项目用「每档一条唯一 WorkManager 任务 + 持久化状态」，不申请精确闹钟权限；代价是精度较低，收益是不依赖 Android 12+ 精确闹钟权限；WorkManager 仍受系统休眠、应用待机和设备厂商的后台策略影响。
2. **Xposed-Modules-Repo/dev.chaoxingdeadline**（Apache-2.0，Java，LSPosed 模块，7 star）——hook 学习通进程捕获作业与考试截止时间后发系统通知。可借鉴「截止前提醒」的产品形态，但依赖 Xposed，不能用于本项目。
3. 未采用：`Baynith/studybell-android`、`DGtao13/EduFlow`——GitHub API 返回 `license: null`，无明确许可证，不作为参考来源。

## 三、官方文档交叉核查

- **通知运行时权限**：`POST_NOTIFICATIONS` 自 Android 13（API 33）起为运行时权限；targetSdk ≥ 33 的应用需要在合适时机申请；在 12L 及以下被用户关闭通知的应用，升级到 13 后拒绝状态保留。本项目 targetSdk 35，在用户打开提醒开关时申请，符合「用到才申请」。
- **通知渠道**：API 26+ 必须先建渠道才能发通知；渠道重要性创建后由用户控制，应用再改无效。本项目两渠道：`deadline_urgent`（HIGH）、`deadline_early`（DEFAULT）。
- **WorkManager 延迟**：`setInitialDelay` 是「至少延迟」，文档不保证准点执行；工作存于 SQLite，跨应用重启与设备重启持久并重排。
- **Doze / App Standby**：休眠时 jobs、syncs、alarms 被推迟到维护窗口；屏幕点亮、移动设备或充电时退出休眠。
- **强行停止**：应用被强行停止后处于 stopped 状态，已排程被系统取消（实测 20 → 0），需要用户再次启动应用才恢复。

## 四、真机验证

环境：Samsung SM-G8750（`dreamliteqltezc`），Android 10（SDK 29），应用 `com.example.homeworkreminder` 0.1.0 debug（`DEBUGGABLE`），已登录，提醒开关初始为默认关闭，两个渠道在验证前已存在。

方法：全部使用应用内 Debug 的「排两档测试提醒」——合成截止时间 = 现在 + 5 分 30 秒，档位 5 分钟与 4 分钟，分别在 +30 秒、+90 秒触发；通知文案为「测试作业（不是学习通数据）」，不触碰真实作业内容。证据取自 `dumpsys jobscheduler`、`dumpsys notification`、`dumpsys alarm`、`dumpsys power`、`uiautomator dump`（仅过滤提醒相关文本）。

| # | 场景 | 方法 | 结果 |
|---|---|---|---|
| 1 | 前台送达 | 应用在前台点测试按钮 | 两条均送达；`debug/5` → `deadline_early`（importance 3），`debug/4` → `deadline_urgent`（4） |
| 2 | 后台送达 | 排程后按 Home 回桌面 | 两条均在桌面状态下送达 |
| 3 | 息屏送达 | 排程后回桌面再按电源键息屏 | 两条均送达（`mWakefulness=Dozing`） |
| 4 | 调度登记 | `dumpsys jobscheduler` | 20 条 `SystemJobService` 任务，约束 `TIMING_DELAY`；成对延迟相差 10h59m59s，即 12 小时档与 1 小时档 |
| 5 | 重复排程去重 | 连续两次点测试按钮 | 旧 Debug 槽位被取消，通知条目数仍为 2，未出现重复 |
| 6 | 点击跳转 | 点通知 | 打开 `MainActivity`；Debug 目标显示「这是测试作业的提醒」提示条 |
| 7 | 点击后消失 | 点击其中一条 | 该条从 Notification List 移除（autoCancel） |
| 8 | 强行停止 | `am force-stop` | JobScheduler 20 → 0；重新打开应用后恢复 20 条 |
| 9 | 渠道分级 | `dumpsys notification` | `deadline_urgent` importance 4，`deadline_early` importance 3 |
| 10 | 系统省电模式 | `settings put global low_power 1`（`mSettingBatterySaverEnabled=true`）后排两档测试，回桌面等待 | 两条均在省电模式下送达；测试后已恢复 `low_power=0` |
| 11 | 点击自动定位 | 先把作业列表向下滑到底（提示条不可见，计数 0），再从通知栏点「还剩 5 分钟」 | 应用前台恢复后无需手动滚动，提示条已可见（`这是测试作业的提醒，不属于学习通列表。`） |
| 12 | 关闭开关后的清理 | 在提醒对话框把开关关掉并点「完成」 | 开关 `checked=false`；JobScheduler 20 → 0；已投递的提醒通知同时被清除（0 条） |

说明：第 6 项首次观察时提示条看似未出现，排查为作业列表当时处于滚动状态、提示条在列表顶部之外；因此第 11 项专门先把列表滑到底再点通知，验证自动定位。

### 关于设备重启

本轮开始时读取 `/proc/uptime`，设备已连续运行约 51.8 小时；App 未由本轮验收启动时已存在运行中的进程和 20 条排程。这些观察不能证明重启后自动重排。本轮未主动重启设备。

测试范围偏差：子对话有一次全量 `testDebugUnitTest` 误执行了要求排除的本地 `TestXskbImport`。该用例不计入 B5 验收证据，本文不引用其输出。后续复跑应同时在编译源集和执行范围中排除该测试。

### 未覆盖与受限

- **Android 13+ 通知权限**：本机 Android 10 没有 `POST_NOTIFICATIONS` 运行时权限模型，无法在此设备验证权限弹窗、拒绝后不显示、以及「拒绝再授予」的恢复路径。这项必须换 API 33+ 设备，不能把本轮结果当作新版权限验证。
- **真实 Doze 深度休眠**：设备通过 USB 充电，系统不进入 Doze（`mState=ACTIVE`），只能引用文档结论，未取得实测数据。省电模式（battery saver）已单独验证，但它不等同于 Doze。
- **重启后自动重排**：本轮确认设备未重启（uptime 51.8 小时），且未获再次重启授权，仍未验证。
- **省电模式 + 息屏组合**：为避免再次把设备停在锁屏密码界面，省电模式测试只在亮屏 + 应用后台条件下进行。
- **真实作业的滚动与高亮**：合成目标不在作业列表内，设备上只验证了「通知 → 应用 → 定位到可见提示条」；真实作业的 `scrollToItem(reminderItemIndex)` 与 500ms 高亮仍只由 `HomeworkGroupTest` 单测覆盖。

## 五、建议

1. 精度要求提高时，可参考 xxt-Tool 增加精确闹钟作为补充通道；但需承担 Android 12+ `SCHEDULE_EXACT_ALARM` 权限与国产 ROM 的限制，当前 WorkManager 方案已避免这类问题。
2. ~~Debug 测试提示条建议在目标为 `DEBUG_JOB_ID` 时也滚动到顶部~~ 已实现：`HomeworkScreen.kt` 的 `LaunchedEffect` 在目标为 `DEBUG_JOB_ID` 且列表非空时先 `scrollToItem(0)`，使点击链路在设备上可观测（第 11 项）。
3. 通知权限引导目前覆盖「系统通知未开启」，可在 Android 13+ 设备上补一次拒绝后再开启的回归。

## 六、本轮源码改动

唯一改动：`app/app/src/main/java/com/example/homeworkreminder/ui/HomeworkScreen.kt`

```kotlin
LaunchedEffect(reminderTarget, groups) {
    val target = reminderTarget ?: return@LaunchedEffect
    if (target == DEBUG_JOB_ID) {
        if (groups.isNotEmpty()) listState.scrollToItem(0)
        return@LaunchedEffect
    }
    ...
}
```

原因：原先 Debug 目标直接 `return`，提示条固定插在列表首位但不滚动，列表处于滚动状态时用户点通知看不到任何反馈。改动仅在 Debug 分支，真实作业的 `scrollToItem` + 高亮逻辑未动。`groups.isNotEmpty()` 保证作业为空（列表未组合）时不会对未挂载的 `LazyListState` 调用滚动。

验证：`assembleDebug`、`lintDebug` 通过；`--tests "com.example.homeworkreminder.ui.*" --tests "com.example.homeworkreminder.reminder.*"` 通过；设备上按第 11 项复测通过。

## 七、验证结束时的设备状态

- 提醒开关：关闭（对话框开关 `checked=false`，DataStore 中 `settings.enabled` 不再出现，即 proto3 默认 false）。
- 排程：JobScheduler 中 `u0a238` 任务 0 条。
- 通知：`homeworkreminder://alarm/*` 已投递条目 0 条。
- 系统省电模式：已恢复 `low_power=0`，`mSettingBatterySaverEnabled=false`。
- 应用数据：未清除、未修改真实作业与账号数据；验证全程只用 Debug 合成作业。

## 八、测试执行范围说明

本轮为验证 `HomeworkScreen` 改动，只运行了 `--tests "com.example.homeworkreminder.ui.*"` 与 `--tests "com.example.homeworkreminder.reminder.*"` 两个过滤范围，未执行全量 `testDebugUnitTest`，因此未触发 `TestXskbImport`。

此前（2026-11-28 20:24）有一次全量 `testDebugUnitTest` 误执行了要求排除的本地 `TestXskbImport`（1 个用例，通过，0.074s）。该结果不计入 B5 验收证据，本文不引用其输出。

## 九、通知栏实拍（2026-11-29 01:39–01:40）

用应用内 Debug「排两档测试提醒」合成一次截止（现在 +5 分 30 秒，档位 5/4 分钟），在同一场次内分别抓取前台与后台两条系统通知栏实拍，并把「收起通知栏后的界面」作为同场切换凭证并列。

| 场景 | 触发时刻 | 通知栏实拍 | 同场凭证（收起通知栏后） | 焦点进程 |
|---|---|---|---|---|
| App 在前台 | 01:39:03 | `debug/5`「还剩 5 分钟」，渠道 `deadline_early` | App 作业页（含 Debug 提示条） | `com.example.homeworkreminder/.MainActivity` |
| App 在后台 | 01:40:03 | `debug/4`「还剩 4 分钟」，渠道 `deadline_urgent`；前一条仍在 | 桌面（launcher） | `com.sec.android.app.launcher/...LauncherActivity`，应用进程仍在 |

产物（会话产物目录，不在仓库内）：

- `C:\Users\tang\.profer\agent-workspaces\xuexitong\b5-notify-20261129\b5-notify-foreground.png`
- `C:\Users\tang\.profer\agent-workspaces\xuexitong\b5-notify-20261129\b5-notify-background.png`

脱敏处理：通知栏里其他应用/系统通知、状态栏调试浮层、以及应用界面中的作业列表内容全部用色块遮挡并标注；仅保留本应用的测试提醒卡片、时间与前后台凭证。原始未脱敏截图只存在于 `.tmp/b5/shots/`（gitignore），不对外。

测试结束后已恢复：提醒开关关闭、JobScheduler 0 条、提醒通知 0 条、`stay_on_while_plugged_in=0`、省电模式关闭。

补充：同一时段测得后台缓存进程 PSS ≈105 MB（含共享代码页），低内存后台方案对比见 `docs/research/2026-11-29-low-memory-background.md`。
