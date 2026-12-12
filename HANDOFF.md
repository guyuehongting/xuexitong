# 交接文档 — 作业提醒（cy学习通）

> 写给下一个对话的 Agent。读完这份就能接上，不需要翻历史。
> 生成时间：2026-12-12 18:50 · 分支 `main` · 最新提交 `f4d2a65` · 工作树干净

---

## 1. 项目速览

| 项 | 值 |
|---|---|
| 仓库 | `E:\xuexitong`（**cwd 就是项目根**） |
| 技术栈 | Android Kotlin + Jetpack Compose，Gradle 工程在 `app/`，源码 `app/app/src/` |
| 包名 | `com.example.homeworkreminder`（debug 变体加后缀 `.demo`） |
| 版本 | versionName `0.1.27` / versionCode `28`；minSdk 26 / target 35 / compile 36 |
| 关键依赖 | Glance 1.1.1（桌面小组件）、WorkManager、OkHttp、kotlinx-coroutines |
| 测试 | **409 项，0 失败**（只增不减；撤预取时删了 6 条，回到基线） |
| 远程 | `https://github.com/guyuehongting/xuexitong.git`，分支 `main` |

### 硬约束（违反会返工）

- **只能离线构建**：`cd app && ./gradlew --offline <task>`。不升级依赖、不引入新库。
- **同一时间只能有一个 gradle 进程**，并发会抢 `R.jar` 文件锁。报 `Couldn't delete ...R.jar` 时先 `Get-Process java` 找老进程杀掉。
- **改动处写中文注释解释「为什么」**，不要写「做了什么」。
- **解析层「不猜」**：结构不确定就抛 `UnrecognizedPage` / `UnrecognizedWorkList`，不静默截断。
- **用户明确说过：不用 ZCode、不用 Codex。** 写代码派 `gpt-6.2-sol` 子会话，审核验收由主 Agent 做。
- 测试基线只增不减，改完必须自己跑一遍，**不能只信子会话报告**。

### 常用命令

```bash
cd app && ./gradlew --offline testDebugUnitTest --no-build-cache   # 单测
cd app && ./gradlew --offline assembleDebug                        # 构建（注意：没有 assembleDemoDebug，demo 是 applicationIdSuffix）
MSYS_NO_PATHCONV=1 E:/android-sdk/platform-tools/adb.exe devices
```

---

## 2. 已完成的工作（由新到旧）

### 本轮 `f4d2a65` — 点通知冷启动快 0.67 秒，撤掉会打扰学习通的活动页预取

#### 一、冷启动那 4.5 秒拆开看

Samsung Android 10、冷进程、同一台机、连跑 3 次几乎一致：

| 段 | 耗时 | 能不能动 |
|---|---|---|
| `START u0` → `ACT_START`（进程启动 + ART 类加载） | **1.42s** | 不做 baseline profile 动不了 |
| `ACT_START` → `ACT_PREFS`（SharedPreferences + ReminderRuntime） | 0.23s | 能，但只值 0.2s |
| `ACT_PREFS` → `FIRST_FRAME`（Compose 首帧） | **1.12s** | 这条路上是纯浪费，已省 |
| `SESSION` → `BROWSER_CREATED`（WebView 构造） | 0.33s | 不动 |
| `BROWSER_CREATED` → `PAGE_COMMIT`（页面加载） | 1.3s | 已预热的活剩下这一段 |

关键发现：首帧那 1.12 秒与网页在**同一个主线程**上，网页的 `onCreate` 要排在它后面——
实测 `FIRST_FRAME` 之后 27ms 才 `SESSION`。而这一屏用户根本看不到。

做法：`onCreate` 里发现本次已经把用户交给网页（`openNoticeTarget` 返回 true → `handedOff`），
就不建界面，等 `HANDOFF_COMPOSE_DELAY_MS = 2400ms`（网页自己上屏之后）再补建；
`onResume` 里用 `resumedOnce` 标记兜底，没等够 2.4s 就返回也能立刻看到界面。

- 点通知到页面上屏：**4.47s → 3.80s**（3 次中位）
- 2.4s 比 1.2s 好：1.2s 会落在页面加载窗口里，只省 0.35s；2.4s 避开整段，省 0.67s
- 普通启动、应用内点通知：不变；网页返回（等够 / 没等够）都正常

新增三个打点：`ACT_START` / `ACT_PREFS` / `FIRST_FRAME`，以后查启动耗时不用再临时加。

#### 二、撤掉活动页预取（审核第 4 条）

上一轮它值 180ms，但要给学习通发一次真实 GET，没法证明不会被记成已查看。
撤掉后点开活动页中位 **1.28s**（有预取时 1.18s，无预热无预取的基线 1.64s），代价约 0.1s。
`preloadTarget` 与它的 6 条单测一并删除（415 → 409，回到预取前的基线）。

#### 三、进度条终于截到了（§4 第 13 条）

`screencap` 慢是因为加载态太短。改用 CDP 把网速压到 15KB/s、延迟 1.5s 再 reload，
加载态拖到几秒，就能拍到。脚本 `.tmp/team/throttle.ps1`。
证据：进度条在内容区顶部（y≈72–77，状态栏下方），蓝色已完成段 + 浅蓝轨道，
截图 `.tmp/team/loading-throttled-2.png`，裁图 `.tmp/team/bar-strip.png`。

### `6a2e436` — 审核后修掉预热 WebView 的三个真实失效场景

让 `workbuddy/kimi-k3.1-pro` 子会话审了 `5b0952e`（delegation `6349bcff-4ec5-4562-92c1-6e5c35a8c608`），它查出三条代码可确认的问题，逐条核实后都成立：

1. **旋转/切深色模式后预热永久失效**：配置变更重建 Activity → `onDestroy` 里 `release()` 销毁实例，但 `started` 没重置，之后 `begin()` 永远 false。
   - `release()` 现在把状态整体退回去（`started`/`browser`/`loadedUrl`/`pendingUrl`）。
   - 配置变更时干脆不 `release()`（实例已改用 `application context`，不会泄漏 Activity），省掉重建时再付一次 Chromium 初始化。
2. **点通知冷启动时后台预热抢主线程**：MainActivity 被 `HomeworkWebActivity` 盖住后，原来那个 900ms 定时任务仍会醒来建第二个 WebView。改成 `lifecycle.repeatOnLifecycle(RESUMED)`，后台不预热。真机确认：点通知冷启动全程无 `WARM_UP` 事件。
3. **隐藏实例没有导航白名单**：初始 URL 在白名单内，但 302 / `location` 跳转能把请求带出站外。补 `shouldOverrideUrlLoading` + `onPageStarted` 兜底，与可见页面共用 `HomeworkPage.allowed`。

顺手两处：实例没建好时的预取先排队（`pendingUrl`），建好后直接拉它（原来这次预取会白丢）；主框架请求失败清掉 `loadedUrl`，一次断网不该让这个地址整个进程内不再重试。

真机（Samsung Android 10，`0.1.26`/27）：冷进程点通知 **1.23s** 上屏；**旋转后**点通知 1.03s 且没有重建 WebView；**退出 Activity 后重开** `WARM_UP` 重新触发（原 bug 已修）；点通知冷启动无 `WARM_UP`。测试 413 → **415**。

> 审核第 4 条（预取会给学习通发真实 GET，可能被记成已查看）**没有采纳为修复**：没有实测证据，也没法从代码证明。保留现状并作为已知风险记在 §4。

### `5b0952e` — 打开活动页不再白等一秒半

用户反馈「点通知要等 2 秒」。用 logcat 打点 + CDP `performance` 拆开看，服务器 TTFB 只要 60ms，慢的全在 App 侧和冷缓存：Chromium 首次初始化约 0.3s、到 `mobilewx` 的握手约 0.28s、页面共享 CSS/JS 冷缓存约 0.6s。

- 新增 `ui/WebViewWarmUp.kt`：首帧后 900ms 建一个隐藏 WebView 拉同域小文件（`properties/language.properties`），把 Chromium 和连接先付掉；收件箱出现后再 `preload` 预取「最可能被点的那条活动页」（`data/NoticeActivityUrl.kt` 的 `preloadTarget`：优先第一条未读且能直达的）。页面 `onPageFinished` 后立刻清成 `about:blank`，否则百度地图和统计脚本会在后台一直跑定时器。
- 课程页首屏前给一条 2dp `LinearProgressIndicator`：用 `WebViewClient.onPageCommitVisible` 判断「真上屏了」，比 `onPageFinished` 早 1 秒左右。`failed` 时不显示（否则会永远转圈）。
- 打开网页不要系统转场动画（`overridePendingTransition(0, 0)`）。
- 真机（Samsung Android 10，冷进程 + 删 `cache/WebView/Default/HTTP Cache`，各 3 次取中位）：**1.64s → 1.18s**；白屏段 **711ms → 448ms**。最后一次终验 853ms。
- 测试 409 → **413**，0 失败。

### `f294a05` — 课程通知点开直达活动详情页

以前收件箱点一条课程活动只打开**课程活动列表页**，用户还得在列表里自己找一遍。
现在按学习通 H5 自己的 `readActive(id)` 映射（真机抓到的 `/widget/weixin/stucourse/stuActiveListView` 源码，存档 `.tmp/team/active-list-view.html` 第 421–850 行）直接打开该活动自己的页面。

- `Notice` 增加 `activeType`（可空，旧快照照常解出），`parseCourseActivities` 写入；取不到就留 null，不猜。
- 新增 `data/NoticeActivityUrl.kt`：`activityDetailUrl(uid)` 覆盖签到 2/74、投票 43、选人 11、抽签 59/80、抢答 4、随堂练习 42、问卷 14、评分 23、课程通知 45。类型未知、活动 ID 非数字、80 型抽签缺 classId/courseId 一律返回 null。
- 讨论 5 / 章节 48 / 资源 44 / 群聊 46 / 同步课堂 51 / 分组任务 35 / 教案 57 / 64 / 69 / 77 需要额外接口或 `content` 里的地址，这些字段没存，继续退回课程活动页（行为不变）。
- 通知栏那条课程通知点开同样直达：`EXTRA_NOTICE_COURSE_URL` 过去是**读了就丢的死代码**，现在真正消费；`postDiscovered` 用原始 uid（`currentAccount()`，且校验 `ownerKey(uid) == owner`）生成链接。
- 安全：`HomeworkPage.noticeTarget` 只放行「host + 具体 path」白名单（课程列表 + 上面 10 条活动路由），**不是只校验域名**。真机验证外域、同域其他路径都被拒。
- `shouldOpenNoticeCourse` 改名 `canOpenNoticePage`，它已经不只管课程页。
- 真机（Samsung Android 10）：force-stop 冷启动 → 作业 → 通知 → 展开理论力学 → 点「二十四」→ 直接到 `preSign?activeId=1000185206188&puid=403774644`，渲染「签到结果」；用 `am start --es notice.owner/--es notice.courseUrl` 模拟通知点击同样直达。
- 测试 391 → **409**，0 失败。

### 本轮 `fd10349` — 补上通知权限缺口

以前 `POST_NOTIFICATIONS` 只在「提醒设置 → 打开总开关」时才申请：从没进过那个弹窗的用户永远收不到任何作业提醒，界面上也看不出原因（真机实测 `areNotificationsEnabled()` 为 false 时 `notify()` 完全静默）。

- 作业页顶部常驻提示条 `NotificationPromptNotice`（只在已登录时出现）：没问过就弹系统授权框，问过就带用户去应用通知设置。权限补上后提示条随 `onResume` 重读状态自动消失。
- 「问过没有」持久化到 `notification_prompt_requested`，两个申请入口（作业页、提醒设置）共用；否则用户从提醒设置里拒绝后，作业页还会给一个点了什么都不发生的「开启」按钮。
- 低版本（API < 33）没有运行时权限，`launch` 不会有任何界面，直接走设置。
- 判定逻辑抽成纯函数 `notificationPrompt(notificationsAllowed, sdkInt, alreadyRequested)`，4 条单测覆盖四种分支。
- 真机验证（Samsung Android 10）：关掉通知后提示条出现、点「去设置」打开 `AppNotificationSettingsActivity`、重新打开通知后提示条消失。

### 本轮 `2321b39` — 通知直达 + 提速

- **点通知直接进学习通课程页**：不再先停在只有「开始时间/结束时间」的本地详情页。缺 `courseId` 的旧快照、未登录、演示模式仍读本地详情。「去学习通查看该课程」按钮已删除。
- **课程活动抓取限并发 4**（`CourseActivitySource`），和考试接口同档；部分课程失败返回 `complete=false` 走并集合并，全部失败才抛错保留旧快照。
- **作业列表抓取限并发 2**（`ChaoxingApi.fetch`），遇 429 取消同轮请求后退回串行重试该轮及后续。
- **详情页等待提速**：冷启动点作业不再全量同步 44 门课，先按缓存 `courseId` 只抓目标课程补链接；补链无结果时**先放开 `syncing` 互斥再退回全量**（这里原本有 bug，见 §6）。
- 真机实测：点通知直达「理论力学2025级」课程页；冷启动点作业 **3.2 秒**看到内容；44 门课全量同步 **8.8 秒**（含冷启动）。

### `63e090e` / `0e86865` — 验证补强

- 真实学习通 `.xls` 文件（OLE2/BIFF8）钉住课表解析：46 条记录、46 条可排、0 异常；`.xls → 项目 json → 导入` 往返测试。
- Xiaomi 14（Android 17）真机报告：`docs/2026-12-11-Xiaomi14-真机测试报告.md`。

### `62ab834` — 致命 bug：小组件在桌面列表里找不到

`TodayClassesWidgetReceiver` 的 `android:exported="false"` → 系统桌面小部件列表里**完全找不到**。根因：AppWidgetProvider 由系统 AppWidgetManager 跨进程绑定，launcher 也要查询 provider。**离屏渲染脚本验证不出这个**，只有真机桌面能看到。

### `a5dd72c` — 后台自检增加「允许后台活动」

`backgroundRestricted()` 与 `batteryOptimizationIgnored()` **分开上报**：App Standby 和 Doze 白名单是两套独立机制。

### `07cdbd0` — WorkManager 后台定时同步

15 分钟周期 + `NetworkType.CONNECTED`，`HomeworkSyncWorker` 一律 `Result.success()` 不 retry；后台 WebView 预热失败直接退出（不能静默变成「读不到 cookie → 没有新作业」）。Samsung Android 10 验证：`RUN_ANY_IN_BACKGROUND: ignore` 是根因，改 `allow` + Doze 白名单后 `period_count` 1→2。

### `77542e6` — 第二次新作业被静默

固定 tag + `setOnlyAlertOnce(true)` 会让第二次同 tag 投递被系统当静默更新。改为 `newHomeworkTag(owner, batch)`，batch = 本批 reminderId 排序拼接的 hash。

### `e87eba8` / `89e2a27` — 提醒时机与定年

- 作业**一布置就上通知栏**，过期作业不算「新布置」。
- 无年份且无倒计时的截止时间按「不晚于今天的最近一次」定年（按未来算会把去年作业推成明年）。

### `443a12f` / `5b536f0` / `1aa7f96` / `c2e5737` — 通知与 UI

- 考试通知**置顶**（`isExam` 布尔排序，不靠时间）；状态栏跟随主题 surface；课程页去掉重复标题栏。
- 通知一律上通知栏、一键清红点、详情页立刻可见（`DetailWait` 机制）。
- 收件箱按课程折叠、未读红点（文字后 6dp 圆点）、只保留最近两个月（写盘 + 读时两端裁剪）。
- 快照解码分级抢救：完整解析失败时只保元数据（`items` 可重抓，`seenKeys`/`readKeys` 丢了不可逆）。

---

## 3. 子会话清单 ★

### 3.1 可继续找回的（有完整 ID）

新对话用 `mcp__collaboration__continue_delegation` 传 `delegationId` 即可续跑，会沿用原 `childSessionId`。

| 项 | 值 |
|---|---|
| **delegationId** | `0f8d33c2-10b5-4004-8508-9ec397488a1f` |
| childSessionId | `fc1003b1-e6d2-4c49-88b2-5eb11738518c` |
| 模型 | `gpt-6.2-sol`（在 `1346ca66` 渠道） |
| taskKey | `notice-activity-url-standby` |
| 角色 | 写代码（`f294a05`；`5b0952e` 的提速是本 Agent 自己改的） |
| 状态 | `completed`，`resumable: true` |

**建会话时踩的坑**：主会话所在渠道（magpie 反代）的模型列表里**没有 `gpt-6.2-sol`**，直接派会被拒（`创建协作子会话模型不属于当前渠道或未启用`）。正确做法：先建一个「待命」子会话，让用户在界面里换到有该模型的渠道，再用 `continue_delegation` 派任务。

**审核会话（本轮新增，可直接续用）**：

| 项 | 值 |
|---|---|
| **delegationId** | `6349bcff-4ec5-4562-92c1-6e5c35a8c608` |
| childSessionId | `04821855-0f54-43ac-ba3b-f461954804ce` |
| 模型 | `workbuddy/kimi-k3.1-pro`（主渠道自带，不用换渠道） |
| taskKey | `review-webview-warmup-2026-12-12` |
| 角色 | 只读审核（审出 `6a2e436` 那三个问题） |
| 状态 | `completed`，`resumable: true` |
| brief | `.tmp/team/review-brief.md`（可复制给下一个审核任务改） |

选模型的依据：主渠道（`7180e098` magpie 反代）18 个模型里大多数是 flash 档，审代码要长上下文 + 推理深度，选非 flash 的 pro 档；`kimi-k3.1-pro` 与主会话的 `deepseek-v4.1-flash` 不同家族，能避开同源盲区。备选 `minimax-code/MiniMax-M4`。

| 项 | 值 |
|---|---|
| **delegationId** | `eaaf9635-ca7d-4aa7-8e46-357c15ff7d58` |
| childSessionId | `4763244e-835b-481a-8892-f133842db0e7` |
| 模型 | `gpt-6.2-sol` |
| taskKey | `xuexitong-code-review-idle-2026-12-09` |
| 角色 | 原始定位是 review，**实际已用于写代码**（本轮 `2321b39`） |
| 状态 | `completed`，`resumable: true` |
| 续跑方式 | `continue_delegation(delegationId: "eaaf9635-...", message: "<新指令>")` |

**这个会话是「写代码」主力**。本轮它实现了 I-brief 四项，387 项测试 0 失败，但我审核时发现一个会让人永久转圈的 bug（§6），已由我修掉。下次派活仍然给它，但**必须自己读 diff**。

| 项 | 值 |
|---|---|
| **delegationId** | `789216e3-5deb-4786-be4b-76e76890a9c9` |
| childSessionId | `fec021d9-408d-4fa8-9081-b52087de4b1b` |
| 模型 | `glm-5.4` |
| taskKey | `xuexitong-standby-2026-12-09-2055` |
| 角色 | 待命，从未派过活 |
| 状态 | `completed`，`resumable: true` |

可丢弃，没有历史价值。

### 3.2 历史轮次（brief 留档，delegationId 未保存）

更早的轮次派过 A~I 共 11 个子会话，**只留下了 brief 和产出，delegationId 没有记录**，无法直接续跑。要接着那条线做，按对应 brief 重建子会话即可。

| 代号 | brief 文件 | 承担的任务 |
|---|---|---|
| A | `.tmp/team/A-brief.md` | 通知抓取（课程活动列表） |
| B | `.tmp/team/B-brief.md` | 桌面小组件 |
| C1 | `.tmp/team/C1-brief.md` + `C1-brief2.md` | 课表流畅度 + 详情页圆环 |
| C2 | `.tmp/team/C2-brief.md` | 课表渲染缓存 |
| D | `.tmp/team/D-brief.md` | 磨砂小组件阶段 1 |
| E | `.tmp/team/E-brief.md` | 对比度 A 方案 |
| F | `.tmp/team/F-brief.md` | 小组件空态 + 刷新可靠性 |
| FIX | `.tmp/team/FIX-brief.md` | 三缺陷修复 |
| G | `.tmp/team/G-brief.md` | 第 G 轮改动 |
| H | `.tmp/team/H-brief.md` | 第 H 轮审核修复 |
| I | `.tmp/team/I-brief.md` | **本轮**：通知直达 + 并发提速 + 补链（产出 `2321b39`） |
| J | `.tmp/team/J-brief.md` | **本轮**：课程通知点开直达活动详情页（产出 `f294a05`） |

对应的产出记录在同名 `-out.md`（部分有）。brief 是自包含的，重读就能重建任务。

### 3.3 派工规则（照做）

- 新任务用**明确的 taskKey**，不要按文字相似度合并。
- 同一个 Worker 追加指令用 `continue_delegation`，**不要为追加重复创建**。
- 完成后要结果用 `list_delegations(includeCompleted: true)` 找回。
- 子 Agent 的结论**不等于已验证事实**。必须自己跑测试、自己读 diff、必要时真机验证。
- 派工 brief 写到 `.tmp/team/<代号>-brief.md`，便于留档和重建。

---

## 4. 未完成 / 未验证

### 需要用户配合才能验

1. **「提前 7 天」档真实弹出**：需要一条 7 天内截止的作业。代码层已确认 `MAX_OFFSET_MINUTES = 43_200`（30 天）覆盖 10080 分钟，档位能正常添加排程，但没有真实弹出的证据。
2. **小组件磨砂观感**：要换深色壁纸看是否透出。目前只用离屏渲染验证过结构。
3. **切账号清详情**：**用户没有第二个账号**，这条路径无法真机验证。

### 本轮遗留

10. ~~预取依赖「第一条未读」这条假设~~ —— 预取已撤（`f4d2a65`），这条不存在了。
11. ~~预取会给学习通多发一次 GET~~ —— 已撤（`f4d2a65`），代价约 0.1s。
12. **进一步提速的未做选项**：把 WebView 常驻 `MainActivity`（不跳 Activity）能再省掉剩余白屏，但要重做返回键、生命周期与提交探针，风险大于收益。
13. ~~进度条没截到图~~ —— 已用 CDP 限速拍到（`f4d2a65`），见本轮小节。
14. **进程启动那 1.42s 没法从应用层动**：`START u0` → `ACT_START` 全程在 ART 类加载里，没写任何应用代码。唯一正规手段是 baseline profile（需 `androidx.profileinstaller` + 真机跑 macrobenchmark 生成），离线环境做不了，也没手工写规则的把握。
15. **`HANDOFF_COMPOSE_DELAY_MS = 2400` 是个跟设备速度挂钩的经验值**：在更快的机器上网页 1 秒就上屏，这个延迟偏长（不影响正确性，只影响界面补建的时机）；更慢的机器上可能又偏短。真要自适应得让 `HomeworkWebActivity` 回传「已上屏」，目前没做。
16. **`ACT_START`→`ACT_PREFS` 那 0.23s 没动**：里面是 `PeriodTimesStore.load` + `Prefs.get`（首次 SharedPreferences 磁盘读）+ `ReminderRuntime.get` + 5 次 prefs 读，全在 `onCreate` 主线程。省下来最多 0.2s，但拆开有遗漏初始化状态的风险，没做。

### 上轮遗留

4. **通知栏真实投递没走过**：`postDiscovered` 生成链接那段（原始 uid 校验 + `activityDetailUrl`）没有真实的「新活动通知」可等，只用 `am start --es notice.owner/--es notice.courseUrl` 模拟了消费端。
5. **只真机验了签到（type 2）**：投票/选人/抽签/抢答/评分等的 URL 照学习通 H5 抄的，只有单测覆盖，没有真实活动可点。
6. **课程通知 45 型抓不到**：`ACTIVITY_TYPES` 不含 45，映射已写好但没有数据能触发。
7. **改动前的同步耗时基线没测**：8.8 秒是绝对值，没有同机对照。并发 2 的理论提速是推算不是实测。
8. **429 降级只有单测覆盖**：真实风控没触发过，真遇上会不会被学习通加重限流不清楚。
9. **本地详情页 fallback 真机没走到**：所有条目都有 `courseId`，那条分支只在单测里验证。

### 更早的遗留

7. `POST_NOTIFICATIONS` 首次进入时没有提示（当前只在打开提醒开关时请求）。—— **本轮已修**（`fd10349`），但 API 33+ 的授权框真机没验（Xiaomi 掉线，Samsung 是 Android 10 走不到那条分支）。
8. 通知栏按课程分组一次投递 13 条是否触发系统限流，未验。
9. `DONE` 态真机未验。
10. `clearOrphanedDeadlineBatches` 对无 `EXTRA_BATCH_JOBS` 的历史通知会跳过。
11. 多课程同时投递可能被限流。
12. `joined` 用 `attendNum > 0` 判定不准。
13. 死资源：`res/xml/widget_pending_homework.xml`、`widget_unread_notices.xml`。
14. Glance `SessionWorker` 有 1 条历史 FAILED 记录（`exported` 修复前留下的，无功能影响）。
15. **未发版**：`v0.1.23` tag（`ab3352a`）之后已积累 20+ 提交，需要时整理版本说明。

### 可选优化方向

- `MainActivity`（1123 行）/ `HomeworkWebActivity`（607 行）拆分。
- 死代码用 Kotlin 编译器警告 + 逐符号引用计数清理。

---

## 5. 关键决策（别推翻，除非有证据）

| 决策 | 原因 |
|---|---|
| 解析层不猜结构 | 静默截断比报错更难查 |
| 部分抓取不覆盖整份快照 | `NoticeFetch.complete` 显式上报，只有 `complete == false` 才并集 |
| 过期作业不算「新布置」 | `newlyDiscovered` 过滤 `deadline > 0 && deadline < now` |
| 新作业 tag 按批次区分 | 固定 tag + `setOnlyAlertOnce` 会让第二次投递被静默 |
| 「已结束」与「已完成」分开 | `CLOSED` 只在 `endTime < now`；仅 `expired` 归 `DONE` |
| 折叠维度 = 课程 | 组内倒序、组间按最新时间倒序，默认全部收起 |
| 裁剪做在两端 | 写盘 + 读时都裁；`seenKeys`/`readKeys` 不裁；时间 0 的条目保留 |
| 快照解码分级抢救 | `items` 可重抓，`seenKeys`/`readKeys` 丢了不可逆 |
| 考试是独立接口 | `/exam-ans/exam/phone/task-list`，无 `taskType` 无时间字段，`hasMore='1'` 直接拒绝而不是猜页码 |
| 后台同步一律 `Result.success()` | 不 retry，避免 15 分钟周期里堆积 |
| `backgroundRestricted` 与 `batteryOptimizationIgnored` 分开 | App Standby 和 Doze 白名单是两套机制 |
| 通知按课程分组用 `course:$courseId:$classId` | — |
| 磨砂只靠叠层逼近 | 对比度修复只改字色不动底色，不得提高底色不透明度 |
| 不做活动页预取 | 值 0.1s，但会给学习通发一次无法证明无害的 GET（`f4d2a65`） |
| 点通知直进网页时不建首页界面 | 首页首帧 1.1s 且与网页同主线程，会把网页启动一起堵住；延迟 2.4s 补建，返回时由 `onResume` 兜底 |
| 预热 WebView 只在 RESUMED 时建 | 否则会和正在加载的可见页面抢主线程 |

---

## 6. 踩坑记录（省时间用）

### 本轮新踩

**`am start` 传带 `&` 的 URL 必须给设备 shell 加单引号。**
`adb shell "am start ... --es notice.courseUrl 'https://...?a=1&b=2'"` 才是对的。少一层引号时 `&` 会把参数截成两个命令，App 收到的是半个 URL。

**用 `--es notice.owner` 模拟通知时，hash 必须现取，不能拿快照里的 `owner`。**
`receiveReminder` 比的是 `ownerKey(account)`（当前登录账号的 SHA-256）。快照里的 `owner` 可能来自别的账号，拿它测会得到 `keyMatch=false` 然后静默走 `openNoticeInbox()`——看起来像「功能没生效」。现取的办法：临时在 `receiveReminder` 打一行 `NavDiag.event("NOTICE_INTENT ... key=${ownerKey(account)}")`，拿到真值再测（本轮实际值 `2eba62ac...`，与快照里的 `716fcee3...` 不同）。

**测启动速度必须删 WebView 的 HTTP 缓存，否则量的是上次的结果。**
`run-as <pkg> rm -rf "cache/WebView/Default/HTTP Cache"`（app 停止状态下）。不删的话第二轮开始全是缓存命中，看不出预热有没有用。

**`screencap` 在这台机器上要 500ms 以上。**
想截「加载中」的帧截不到，拍下来都已经上屏了。两个办法：
1. 用 `PAGE_COMMIT` 这类事件日志判定；
2. 想看加载态长什么样，就用 CDP 把网速压慢（`Network.emulateNetworkConditions`，本轮用 15KB/s + 1.5s 延迟），
   加载态被拖到几秒，`screencap` 就来得及。脚本在 `.tmp/team/throttle.ps1`。
   注意：限速是会话级的，脚本退出前要恢复（`latency=0, throughput=-1`），否则那个 WebView 会一直很慢。
   另外 `adb exec-out screencap -p > x.png` 在 PowerShell 里会把二进制写坏（文件变成 `data`），
   要 `adb shell screencap -p /sdcard/x.png` + `adb pull`。

**量「点通知冷启动」跟量「应用内点通知」是两回事。**
后者测的是 `START HomeworkWebActivity` → `PAGE_COMMIT`（约 1.2s）；前者还包含进程启动 1.42s
和首页 `onCreate` 那一大块，总共 4.5s 量级。只报 1.2s 会让人以为点通知就等一秒。

**`am start` 带 `FLAG_ACTIVITY_SINGLE_TOP` 打不到 `onNewIntent`，只要目标 Activity 不在栈顶。**
验证通知点击链路时，`HomeworkWebActivity` 还压在 `MainActivity` 上面，`am start -f 0x20000000 -n .../MainActivity` 只会「把任务提到前台」，`onNewIntent` 根本不执行，看起来像「新代码没生效」。先 `input keyevent KEYCODE_BACK` 把网页关掉（或先 HOME），确认 `mResumedActivity` 真的是 `MainActivity` 再发 intent。

**WebView 的 devtools socket 名字随进程变。** `webview_devtools_remote_<pid>` 每次重启都不同，旧 `adb forward tcp:9222` 会指向已死进程，`curl :9222/json` 直接返回空。重新取：
```bash
adb shell "cat /proc/net/unix | strings | grep -o 'webview_devtools_remote_[0-9]*' | sort -u"
adb forward --remove-all tcp:9222 && adb forward tcp:9222 localabstract:webview_devtools_remote_<pid>
```
（`cat /proc/net/unix` 在 adb shell 里被当成二进制，直接 grep 会输出 `Binary file matches`，必须过 `strings`。）

**`cmd appops set <pkg> POST_NOTIFICATION ignore` 在 Samsung Android 10 上不影响 `areNotificationsEnabled()`。**
用它造「通知被关」的状态，app 里读到的仍然是 `true`，提示条不会出现，很容易误判成代码没生效。
验证通知被关只能走系统设置页：应用详情 → 通知 → 关掉「显示通知」（或 `am start -a android.settings.APP_NOTIFICATION_SETTINGS` 在 Samsung 上不生效，得从应用详情进去）。
另：Activity 已经在 RESUMED 时 `am start` 不会再触发 `onCreate`/`onResume`，改了系统状态后要按 HOME 再拉起来才会重读。

**协程内回退到受同一互斥保护的方法，必须先放开互斥。**
`recoverHomeworkDetail` 补链失败要调 `syncHomework()`，而 `syncHomework()` 第一行就是 `if (!signedIn || syncing || ...) return`。调用点还在 `syncing = true` 的协程体内，`finally` 要到协程结束才跑 → **全量同步被自己的互斥挡回去，详情页永久转圈**。修法：用局部变量记录 `delivered`/`fallback`/`aborted`，把回退调用放到 `finally` 之后，并重新校验请求是否还是同一个。详见 `.profer/memory/协程内回退要先放开互斥.md`。

### 设备与调试

- **`am start` 打不开 `HomeworkWebActivity`**（`not exported from uid`）。
- **`am force-stop` 不能用于后台验证**：会连 WorkManager 的 job 一起取消；用 `run-as <pkg> kill <pid>`。
- **HyperOS 通知栏只能用 `input motionevent` 打开**：`cmd statusbar expand-notifications` 返回 0 但不生效；`input swipe` 被拦；从屏幕中间下拉会进控制中心。
  ```text
  input motionevent DOWN 540 8; MOVE 540 200; MOVE 540 600; MOVE 540 1200; MOVE 540 1700; UP 540 1700
  ```
- **WorkManager 数据库在 `no_backup/androidx.work.workdb`**（不是 `databases/`），读取要同时拉 `-wal` / `-shm`。
- **`dumpsys jobscheduler` 里的 `/2` 不是可用的 jobId**，`cmd jobscheduler run -f <pkg> 2` 会报 `Could not find job 2`。
- **`post_frequency.muted` 在 Android 10 上不能作为「通知被丢弃」的证据**，看 `AggregatedStats.numPostedByApp / numBlocked`。

### 造数据

- **不要改 prefs、不要断网**来造「即将截止」数据：改 prefs 会被同步覆盖，断网让调度不触发（用户为此质问过）。
- 正确入口：app 自带「排两档测试提醒」（`ReminderRuntime.debugTest()` / `armTestReminders()`，UI 在 `ui/ReminderControls.kt:171`），触发在 +30s / +90s，`deadline = now + 5.5min`，落在 `URGENT_WINDOW_MILLIS = 120min` 内 → 走 `liveDeadline()` 分支。

### 构建

- 增量编译改 data 类后不 `--rerun-tasks` 会大量 `NoSuchMethodError`。
- `testDebugUnitTest` 可能 `FROM-CACHE`，需 `--no-build-cache`。
- 长构建用 `nohup ... > log 2>&1 &` 后轮询日志。
- **`edit` 工具对 CRLF/LF 敏感**；`write` 工具要求先完整读取。

### PowerShell / 编码

- PS 5.1 按 ANSI 读 UTF-8 无 BOM → 中文乱码。用 `[System.IO.File]::WriteAllText($p,$t,(New-Object System.Text.UTF8Encoding($true)))`。
- 本机**没有 python3**。
- 改 `hw_prefs.xml` 的坑：作业快照 JSON 含 0x1F 控制字符，`[xml]` 回写会报错；`sed` 替换串里 `&` 需转义成 `\&`。

---

## 7. 设备

| 设备 | 序列号 | 系统 | 状态 |
|---|---|---|---|
| Samsung SM_G8750 | `c3696a79` | Android 10 / API 29，1080x2220，密度 420 | 本轮在线，**会反复掉线** |
| Xiaomi 24031PN0DC | `23df4928` | Android 17 / SDK 37，HyperOS 4.0，1440x3200 | 本轮掉线 |

Samsung UI 坐标：作业 `(171,2004)`、课表 `(500,2004)`、我的 `(868,2004)`。
Xiaomi UI 坐标：作业 `(172,2284)`、课表 `(540,2284)`、我的 `(906,2284)`。

adb 路径 `E:/android-sdk/platform-tools/adb.exe`，路径含 `/` 需 `MSYS_NO_PATHCONV=1`。

---

## 8. 新对话怎么开始

1. 读这份 `HANDOFF.md`。
2. 读 `.profer/memory/MEMORY.md`（短索引，正文在同目录）。
3. 跑一次基线确认：
   ```bash
   cd app && ./gradlew --offline testDebugUnitTest --no-build-cache
   ```
   期望 **409 项 0 失败**。
4. 要写代码 → `continue_delegation(delegationId: "0f8d33c2-10b5-4004-8508-9ec397488a1f")`（或 `eaaf9635-...`），brief 写到 `.tmp/team/<新代号>-brief.md`。
   ⚠️ `gpt-6.2-sol` 不在主会话渠道（magpie 反代）的模型列表里，直接派会被拒。先建「待命」子会话 → 让用户换模型 → 再 `continue_delegation` 派活。
5. 要接着 A~H 某条线 → 读对应 `.tmp/team/<代号>-brief.md` 重建子会话。
6. 改完必须：自己读 diff → 自己跑测试 → 必要时真机验 → 标注未验证项 → 提交并推送（用户已授权 `git commit` / `push`）。

### 当前最值得推进的三件事

1. **「提前 7 天」档的真实验证** —— 等一条 7 天内截止的作业自然进入窗口，或让用户手动导入含近期截止的作业数据。
2. **给同步提速做同机对照** —— 临时把并发数改成 1 跑一次，拿到真实基线，替代现在的推算。
3. ~~`POST_NOTIFICATIONS` 首次进入提示~~ —— 已做（`fd10349`）；剩下的只是 Android 13+ 真机看一次授权框，Xiaomi 在线时顺手验。

> 本轮已完成：网页提速（`5b0952e`）→ 审核后修三个失效场景（`6a2e436`）→ 冷启动快 0.67s 并撤预取（`f4d2a65`）。
> 下一步可选：等 Xiaomi 上线验 Android 13+ 授权框；或者从 §4 里挑。
