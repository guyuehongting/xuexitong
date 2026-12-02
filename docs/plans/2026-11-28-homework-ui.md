# 作业页 UI 重构设计（2026-11-28）

面向 `ui/HomeworkScreen.kt` 的视觉与信息结构改造。数据、同步、缓存、提醒逻辑一律不动，只改呈现层级与交互入口的归位。

## 1. 现状问题（来自真机截图）

1. **首屏被状态信息占满**：标题 → 大统计卡 → 会话状态 → 主按钮 → 文本按钮 → 同步来源 → 同步时间，共 7 层，第一条作业要滚过大半屏才出现。
2. **统计卡权重失衡**：整块 `primaryContainer` 只放两个数字，却占掉约 1/5 屏，把真正需要扫读的作业压到下面。
3. **卡内四行同权重**：作业标题、课程名、"截止：…"、剩余时间字号接近，扫读时无法一眼抓到标题和紧迫度。
4. **状态文案重复**：分组标题"已到截止时间 · 1 项"与卡片内"已到截止时间"重复；"上次完整同步的结果""暂无同步时间记录""已有学习通会话"三行都在描述同一件事。
5. **操作按钮混在内容流里**，"打开学习通网页"以文本按钮呈现，看起来像正文，误触成本低。
6. **零项分组也占一行**（如"24 小时内截止 · 0 项"），制造空噪声。
7. **紧迫度只靠文字颜色**：颜色之外没有位置、形状或标签层面的冗余编码，眯眼看不出哪条最急。

## 2. 目标

- 首屏第一眼看到"有几条要交、哪条最急"；第一张作业卡在 360dp 高度内出现。
- 组内卡片形成固定阅读节奏：**标题 → 课程 → 截止 + 紧迫标签**。
- 主操作唯一且固定位置；次要操作降为图标，不参与内容流。
- 颜色之外再用左侧色条 + 标签文字做冗余编码。
- 保持现有全部状态语义（缓存、登录失效、账号未确认、同步中、取消、失败保留旧结果、提醒跳转、同步诊断）。

## 3. 信息架构（自上而下）

```
┌ 顶栏 segmented：作业 | 课表
├ 汇总条（吸顶）
│   17 未交 | 0 今日 | 1 已过期         [刷新] [铃铛]
│   44 门课程 · 今天 12:34 已同步
├ 提示条（条件显示，最多一条）
│   同步失败 / 账号未确认 / 登录失效
└ LazyColumn
    已过期 1        ← 分组标题，0 项不显示
    [作业卡] [作业卡]
    24 小时内 2
    7 天内 3
    更晚 8
    待确认 3
```

### 3.1 顶栏

- 两段式 segmented control，容器 `surfaceContainer`，选中段 `primaryContainer` + `onPrimaryContainer` 文本；高度 40dp，外边距 16dp，触控区 48dp。
- 不再使用 `TabRow` 的整宽下划线，视觉上与卡片圆角体系一致。
- 滚动时保持可见（在 `Scaffold.topBar` 内）。

### 3.2 汇总条（吸顶）

- 三格等宽：**数字 24sp/600 + 标签 11sp**（`未交` / `今日` / `已过期`）。
- 数字用 `FontFeatureSetting` 等宽数字；`今日` 指 24 小时内截止数。
- 三格之间 1dp `outlineVariant` 竖分隔线，高 24dp。
- 右侧两个 48dp 图标按钮：刷新（`Icons.Outlined.Refresh`，同步中替换为 18dp 进度环）、提醒（`Icons.Outlined.Notifications`，已开启时右上角 6dp 圆点）。
- 底部一行 caption（`labelSmall` / `onSurfaceVariant`）：`44 门课程 · 今天 12:34 已同步`；无记录时 `尚未完整同步`。
- 除数字与 caption 外不出现其它说明文字，删掉"已有学习通会话"这类恒真句；登录失效时才用提示条表达。

### 3.3 提示条（条件渲染，同时最多一条，优先级从上到下）

| 场景 | 容器 | 图标 | 主文案 | 动作 |
| --- | --- | --- | --- | --- |
| 同步失败且无缓存 | `errorContainer` | `ErrorOutline` | 未能取得作业列表 | 重试 |
| 同步失败但有缓存 | `secondaryContainer` | `History` | 同步未完成，仍显示上次完整结果 | 重试 |
| 登录失效 | `errorContainer` | `Lock` | 学习通登录已失效 | 重新登录 |
| 账号未确认 | `surfaceContainerHigh` | `HelpOutline` | 当前账号未确认，显示历史缓存 | `重新登录` |
| 同步中 | 无提示条，改由汇总条 caption 显示进度 | — | `正在读取课程 12/44` | `取消` |

- 提示条圆角 12dp，内边距 12dp，正文 `bodySmall`，最多 3 行，超出省略 + 展开。
- 诊断信息（`diagnostic`）折叠进提示条的"详情"文本按钮，默认不显示。

### 3.4 分组标题

- `labelLarge`（12sp/600，字距 0.4sp）+ 数量徽标（`surfaceContainerHigh` 圆角 6dp，`labelSmall`）。
- 颜色按组：已过期 `error`、24 小时内 `tertiary`、7 天内 `primary`、更晚/待确认 `onSurfaceVariant`。
- 左侧 3dp×14dp 色条与文字同行，形成纵向节奏；分组间距上方 20dp、下方 8dp。
- **数量为 0 的组整组不渲染**（首屏不再出现"24 小时内 · 0 项"）。

### 3.5 作业卡

```
▏ 示例作业标题最多两行…                        ›
▏ 课程名（1 行省略）
▏ 11-29 23:59          剩余 3 小时
```

- 容器：`surface` + 1dp `outlineVariant`（更晚组）/ `error` 24% 描边（已过期组）/ `tertiary` 24%（24 小时内组）；圆角 14dp；内边距 14dp；卡片间距 8dp。
- 左侧 3dp 竖条贯穿卡片高度（`Modifier.drawBehind` 圆角），颜色同分组。
- 标题 `titleMedium`（16sp/600），`maxLines = 2`，`TextOverflow.Ellipsis`。
- 课程 `bodySmall` / `onSurfaceVariant` / 1 行省略。
- 底行两端对齐：左 `labelMedium` 截止绝对时间（`11-29 23:59`，跨年补年份）；右紧迫标签。
- 紧迫标签（`labelSmall`，圆角 6dp，内边距 6dp×2dp，浅底色 + 深字）：
  - 已过期：`已逾期 2 天`（error 系）
  - 24 小时内：`剩余 3 小时 12 分`（tertiary 系）
  - 其它：`剩余 4 天`（`surfaceContainerHigh` 中性色，弱化）
  - 无截止时间：`待确认`（outline 系）
- 整卡可点：打开该作业的学习通网页详情（`url` 非空时）；末尾 16dp `ChevronRight` 提示可点；无链接时不显示箭头也不可点。
- 点击态用 M3 ripple，不做自定义缩放动画。

### 3.6 空态与首次使用

- **无未交作业**：居中 `Icons.Outlined.TaskAlt`（48dp，`onSurfaceVariant` 60%）+ `当前没有未交作业`（`titleMedium`）+ `上次同步：今天 12:34`（`bodySmall`）。
- **从未同步**：居中 `Icons.Outlined.CloudOff` + `还没有作业数据` + 主按钮 `登录学习通` 或 `同步作业`（按 `signedIn`）。
- 空态容器上下留白 ≥ 64dp，不再渲染分组标题。

## 4. 视觉 token

| 用途 | 值 |
| --- | --- |
| primary / container | `#1E6FE8` / `#DDEBFF`（沿用） |
| tertiary（紧迫） | `#B45309`，容器 `#FDF0DC` |
| error / container | M3 默认 / `#FBE9E7` |
| surface / surfaceContainer / surfaceContainerHigh | `#F8FAFE` / `#EEF3FA` / `#E3EAF4` |
| 页面左右边距 | 16dp（现为 20dp） |
| 卡片内边距 | 14dp；卡片间距 8dp |
| 分组间距 | 上 20dp / 下 8dp |
| 圆角 | 卡片 14dp、提示条 12dp、标签 6dp、segmented 20dp |
| 字号 | 汇总数字 24sp/600、卡片标题 16sp/600、课程 12sp、截止 12sp、标签 11sp |

暗色模式：以上容器色通过 `MaterialTheme.colorScheme` 取，禁止硬编码；若后续加暗色主题需保持 4.5:1 对比。

## 5. 交互与可访问性

- 所有图标按钮触控区 ≥ 48dp，并带 `contentDescription`（`同步作业`、`截止提醒`）。
- 紧迫度不能只靠颜色：色条 + 文字标签 + 分组标题三重编码。
- 卡片内多行文本设置 `maxLines`，避免长标题把卡片撑高破坏节奏。
- 汇总条吸顶后需保留 8dp 阴影或 1dp 分隔线，防止与卡片粘连。
- 提醒跳转（`reminderTarget`）滚动定位到目标卡片后，给该卡片 500ms `primaryContainer` 高亮衰减，让用户知道"滚到的是这条"。

## 6. 实现清单

| 文件 | 变更 |
| --- | --- |
| `ui/HomeworkScreen.kt` | 拆分为 `HomeworkSummaryBar`、`HomeworkNotice`、`HomeworkGroupHeader`、`HomeworkCard`、`HomeworkEmpty`；保留全部入参与回调签名 |
| `ui/HomeworkScreen.kt` | 分组改为 `已过期 / 24 小时内 / 7 天内 / 更晚 / 待确认`，过滤空组 |
| `ui/ReminderControls.kt` | 入口由文本按钮改为图标按钮（`截止提醒`），保持对话框逻辑不变 |
| `ui/HomeworkScreen.kt` | `onOpenWeb` 从正文文本按钮改为汇总条图标（`language`），保留语义标签 |
| `MainActivity.kt` | 仅在需要新回调时改动；顶栏 segmented 若移到 `AppRoot` 则一并调整 |

约束：不得改变缓存语义、失败保留旧结果、`syncedAtMillis` 显示、诊断内容与提醒跳转逻辑；改完 `testDebugUnitTest` 必须全绿，并补 1 个"空组不渲染"的分组函数单测。

## 7. 验收

1. 360×780dp 下，首屏可见汇总条 + 至少 2 张作业卡。
2. 逾期、24 小时内、更晚、待确认四种卡片在同一屏可区分（色条 + 标签）。
3. 空列表、登录失效、同步失败（有/无缓存）、账号未确认、同步中五种状态各截一图核对。
4. 长标题（20 字以上）、无课程名、无截止时间三种脏数据不破版。
5. 提醒点击进入后目标卡片在视口首行并高亮。

## 8. 不做

- 不改同步、解析、缓存、提醒、课表逻辑。
- 不引入新依赖、不改 `build.gradle.kts`。
- 不做暗色主题、不做图表、不做手势删除。
