# 成都大学课表导入：系统浏览器 + 分享接收 vs 受限 WebView 的可行性对比

> 日期：2026-11-28　范围：只做调研，不改应用代码、不部署、不登录真实系统、不运行第三方代码。
> 前置事实见 `docs/research/2026-11-28-cdu-schedule-import-handoff.md`：成都大学官方路径为
> VPN 门户 `https://vpn.cdu.edu.cn/portal/#!/login` → 数智教务 `https://szjw.cdu.edu.cn/` → 信息查询 → 我的课表 → 打印 → 报表 Excel 图标；
> Android 10 真机已实测「默认浏览器下载 `.xls` → 回 App 手动导入」成功（46 条，0 异常）。
> 本轮只回答一个问题：**在不触及账号、会话、内部接口的前提下，还能把哪几步省掉。**

## 0. 结论先行

1. **优先做 A：系统浏览器走官方入口 + 让 App 接收用户主动分享的课表文件（Android Sharesheet）。**
   它不改认证链路、不读页面、不需新增广泛存储权限。预计能省掉回 App 翻下载目录的步骤，实际点击数和分享兼容性待真机验证。现有解析器可复用，但当前导入在解析后立即落盘；若要「预览后确认」，需将解析和保存分开。
2. **B（App 内受限 WebView）当前不能判定可行，只能作为待验证实验。**
   公开源码里同类实现（晴课表、上课）能跑起来，靠的正是本仓库明确拒绝的四件事：
   放行明文、放行混合内容、放行第三方 Cookie、带 Cookie 重放 `/print-data` 之类的内部接口。
   少了这些放宽，WebVPN 门户能否在 WebView 里完成统一身份认证、被代理的教务页面能否同源可读，**没有任何证据**。
3. **要省教务菜单，优先核验校方有没有常态可用的「我的课表」快捷入口或受支持的链接。** 目前只证实了手动点菜单和登录后的当前页结构，未找到可跨会话复用的官方直达链接。应由用户正常登录，在系统浏览器用新会话和已有会话分别验证；未证实就继续打开官方 VPN 门户，不把某次会话的代理地址写入 App。分享接收不会缩短教务菜单。

## 1. 已确认的边界（本仓库）

| 约束 | 现状依据 |
| --- | --- |
| 不改网络安全策略 | `app/app/src/main/AndroidManifest.xml:9` `android:usesCleartextTraffic="false"` |
| 不重放会话/调内部接口 | 现有课表模块无任何 HTTP 客户端残留（上轮已删 `net/ChaoxingScheduleApi.kt`） |
| 不存学校账号 | 全局约束；App 只做本地数据 |
| 导入管线可复用 | `schedule/ScheduleTransfer.kt:70` `ScheduleImport.decode` 分派：PK 头→xlsx、`SchoolXls.matches`→教务 `.xls`、其余按 JSON；`ScheduleRepository.kt:101` 已是 `contentResolver.openInputStream(uri)` 读 Uri |

**分享接收可复用现有解析器，但不只是加一个 intent-filter。** 接收端还需校验单个 `content://` Uri、处理临时读取授权与失败提示，并让预览和确认先于保存。

## 2. 源码核查（固定 commit，只读，不运行）

### 2.1 晴课表 `cakeni/CourseSchedule` — MIT，commit `ae1432dbc57807f66480141332db37acd9e861e9`

- 形态：`AcademicWebImportActivity`（`AndroidManifest.xml:54` 起，`exported="false"`）内嵌**可见 WebView**，用户自己登录，
  页面就绪后注入抓取脚本，把「当前可见课表」的表格结构回传给本地解析器。这是 B 路线最完整的公开实现。
- 抓取范围：脚本名与注释即「Captures only schedule-shaped fields and visible timetable markup from the trusted page」
  （`AcademicCaptureScript.kt:5`），按教务系统预置 CSS 选择器（`#Table1`、`#kbgrid_table`、`.displayTag` 等）取 DOM，
  并有 `visitedDocs`/`scope(url)` 把可读范围限制在该校课表路由内（`AcademicCaptureScript.kt` 内 `readable()`）。
- **它为了让页面能开，做了这些放宽**（`AcademicWebImportActivity.kt:341` `configureWebView()`）：
  - `mixedContentMode = MIXED_CONTENT_COMPATIBILITY_MODE`（:355）
  - `CookieManager.setAcceptThirdPartyCookies(..., true)`（:363–365）
  - 全局 `usesCleartextTraffic="true"`（`AndroidManifest.xml:19`），旧系统 HTTP 时还弹窗确认
  - 桌面 UA 切换：`applyDesktopMode()`（:367）
- **明确越界的部分**：`captureShuweiPrintData()`（`AcademicWebImportActivity.kt:400` 起）会用
  `CookieManager.getInstance().getCookie(url)` 拿到会话 Cookie，**自己重放一个 `/print-data` GET** 再把 JSON 当作页面资源喂回去，
  注释写得很直白：“Replays a /print-data GET with the session cookie”。这正是本轮明令禁止的「隐藏接口/导出会话」模式。
- 文件导入：`FileImporter.kt:12` 只认 `.xlsx`/`.html`/`.json`/`.csv`/纯文本，
  **`.xls` 直接抛「暂不支持旧版 .xls，请在 Excel 中另存为 .xlsx」**（:17）。成都大学导出的正是 `.xls`，
  所以它的文件导入对我们不适用，但它没有 `ACTION_SEND`/`ACTION_VIEW` 文件入口——分享接收这条路它压根没做（`AndroidManifest.xml` 全文无 `action.SEND`）。
- 成熟度自述（`README.md:76`）：收录 3,566 条教务入口，但「收录不等于逐校适配或真机验证，目前只有西南石油大学经过用户真机验证」。
  **这直接说明 B 路线是逐校适配的活**，通用解析器撞上成都大学大概率拿不到完整字段。

### 2.2 轻屿课表 `Mutx163/mikcb` — GPL-3.0，commit `dcb9d71775508a9c23232301dc06b1f0f6041ff7`

- **Sharesheet 路线做得最全的公开实现**：`ShellExternalEntryActivity`（`AndroidManifest.xml:199` 起）注册了
  `ACTION_VIEW` + `ACTION_SEND`，覆盖 `text/calendar`、`application/json`、`text/csv`、`text/comma-separated-values`、
  `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`（:270–272），
  外加 `application/octet-stream`（:277–279，注释：“Mi Share and file managers often label unknown extensions as octet-stream”），
  以及按 `pathSuffix` 匹配 `.xlsx/.csv/.json/.ics/.mikcb` 的兜底 filter。
- **没有 `application/vnd.ms-excel`（旧版 `.xls`）**——成都大学的导出格式恰好是 `.xls`，
  所以照抄它的 filter 表在这里会漏；要接 `.xls` 必须自己补 `application/vnd.ms-excel`（并考虑 `octet-stream` 兜底）。
- 自动化程度远超我们能接受的范围（`WarehouseWebLoginHost.kt`）：
  `WarehouseRememberedLoginStore` + `KeystoreSecretCipher`（:259–262）加密记忆账号、
  `autofillAllowedOn()`（:287）在可信域自动填充、`WarehouseMacroStore`（:309–312）录制/回放操作宏。
  **这些是「省点击」的真实代价：把凭据和操作序列留在设备上**。本轮明确不做。

### 2.3 上课 `qiqqqqq517/shangkeschedule` — Apache-2.0，commit `43ef600b8ab7611b603f5592725444a79efb5095`

- 教务导入走 WebView，但关键在 `WebViewRequestInterceptor.kt`（:28 注释「过滤特定指纹 Header 并接管 XHR/Fetch POST 数据流」）：
  用 ktor **把 WebView 的请求转发出去、把 Cookie 塞回请求头**（:365 起 `forward()`，:413 逐个 `Set-Cookie`），
  再手工补 `Access-Control-Allow-Origin`（:514 起）让跨域子资源能通。这是网络层代理，属于「自己当中间人」，不可采用。
- `AndroidManifest.xml` 无任何 `ACTION_SEND`/`ACTION_VIEW` 文件入口，导入只在 App 内（`OPEN_DOCUMENT` 走 SAF，:56–66 的 `<queries>`）。
  有独立 Excel 解析器（`ExcelScheduleParser.kt`）。

### 2.4 嘎嘎课程表 `shuakami/timetable` — GPL-3.0，commit `5f140606260e0b3a9ba1f3cda23de87bff130551`

- Capacitor（TypeScript + Android 壳），导入器在 `src/domain/importers/`（`xlsx.ts`、`html.ts`、`ics.ts`、`url.ts`）。
- Manifest：`usesCleartextTraffic="true"`（:11）；`ACTION_SEND`/`ACTION_VIEW` **只声明日历类型**（`text/calendar` 等，:63–67），
  文件入口是 `.ics` 的 `pathPattern`，**不接 Excel**。
- 参考价值：证明「分享接收」在真实 App 里是常规做法，但各家都只覆盖自己支持的那几种 MIME。

### 2.5 WakeUp 本体

官方 Android 版闭源。GitHub 上出现的 `WakeupSchedule_Kotlin`、`wakeup-noads`、`WakeUp2XiaoAi` 均为第三方逆向/配套，
不能作为「官方实现怎么省点击」的证据，也不应采用其代码。上轮对 `Ricraft/wakeup-schedule`（桌面端）的结论仍然成立：
登录由用户在内嵌 QWebEngineView 完成，之后取 iframe HTML 本地解析，只有强智系 parser，无成都大学适配。

### 2.6 横向对照

| 项目 | 许可证 | 页面读取方式 | 文件入口 | 明文/混合内容 | 凭据/接口越界 | 对成都大学的可用性 |
| --- | --- | --- | --- | --- | --- | --- |
| 晴课表 | MIT | 可见 WebView + 注入脚本读 DOM | 仅 App 内 SAF，不收分享，**不支持 `.xls`** | 放行（:355/:363，manifest:19） | **带 Cookie 重放 `/print-data`** | 需逐校适配，未适配成都大学 |
| 轻屿 | GPL-3.0 | 可见 WebView + 可录制宏 | **SEND/VIEW xlsx/csv/json/ics + octet-stream** | 未在本轮核到放宽点 | 加密记忆账号 + 自动填充 + 宏回放 | 文件入口最完整，但缺 `.xls` MIME |
| 上课 | Apache-2.0 | WebView + **网络层转发** | 仅 SAF | — | **自建代理转发并注入 Cookie** | 不可采用 |
| 嘎嘎 | GPL-3.0 | TS 导入器（文件） | 仅 `.ics` | 放行（:11） | 无明显越界 | 仅文件导入参考 |
| 本项目现状 | — | 无页面读取 | SAF `OpenDocument`（`ScheduleScreen.kt:168`） | 禁止明文（manifest:9） | 无 | 已验证 `.xls` 46 条，0 异常 |

**许可证提醒**：轻屿、嘎嘎是 GPL-3.0。研究它们的 intent-filter 写法可以，但不要整段复制代码进本仓库（会把传染性条款带进来）；
晴课表的 manifest 片段（MIT）也建议只借鉴做法、自己写。

## 3. 方案 A：系统浏览器官方入口 + 分享接收

### 3.1 形态

1. App 课表页提供「打开成都大学课表」按钮，用 `ACTION_VIEW` 打开官方门户 `https://vpn.cdu.edu.cn/portal/#!/login`
   （或 `CustomTabs`，见 3.5）。App 不感知登录、不注入脚本。
2. 用户在浏览器里正常登录 → 数智教务 → 我的课表 → 打印 → Excel，文件落到「下载」。
3. 在浏览器的下载完成通知/下载列表里点「分享」→ 选本 App → App 收到 `ACTION_SEND` 的 `content://` Uri →
   复用 `ScheduleImport.decode` 解析 → 进导入预览 → 用户确认。

### 3.2 能省 / 不能省

| 步骤 | 现状（已验证） | A 方案 | 说明 |
| --- | --- | --- | --- |
| VPN 认证 + 教务登录 | 用户手输 | 不变 | 不存凭据 |
| 三级菜单 + 打印 + Excel | 4–5 次点击（估算） | 不变 | 尚未验证官方直达入口，不写死代理 URL |
| 切回 App | 1–2 次 | **省掉** | 分享直接拉起本 App |
| 课表页 → 手动导入 → 文件选择器翻到 Downloads → 选中文件 | 4–5 次 | **省成 2 次（分享 → 选本 App）** | 这是唯一实质收益 |
| 导入确认 | 当前选中文件即解析并保存 | 预览后确认（新增） | 对照端到端点击数时应计入这一步 |

### 3.3 技术要点（预研结论，不是本次实施）

- 第一期仅接收 `ACTION_SEND` 的单个 `EXTRA_STREAM`，先声明 Excel MIME：
  `application/vnd.ms-excel`、`application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`。可选 `ACTION_VIEW` 和不准确 MIME 的兼容应根据真机数据另评估。
- 读文件：只走 `contentResolver.openInputStream(uri)`（已有，`ScheduleRepository.kt:101`），**不要**把 Uri 转成真实路径；
  分享带来的读权限是临时的，不要持久化 Uri。
- 校验：`ScheduleImport.decode` 已有 2 MB 上限、PK 头判断、`SchoolXls.matches` 魔数判断、JSON 结构校验，
  非课表文件会落到明确报错，不需要新增权限。
- 兜底：若手机 MIME 识别异常（部分浏览器给 `.xls` 报 `application/octet-stream` 甚至 `application/zip`），
  保底仍是现有「手动导入」入口，两者并存。

### 3.4 点击数（估算，标注「已验证」者除外）

| 场景 | 到「文件已下载」 | 下载 → 导入完成 | 合计 |
| --- | --- | --- | --- |
| 冷启动（VPN 未登录） | 约 6–8 次点击 + 账号密码输入 | **3 次**（分享 → 选 App → 预览确认） | 约 9–11 |
| 热登录（VPN + 教务会话都在） | 约 5–6 次点击 | **3 次** | 约 8–9 |
| 现行手动导入（热登录） | 约 5–6 次 | 约 4–6 次（回 App → 课表 → 手动导入 → 找文件，具体取决于导航和文件选择器状态） | 约 9–12 |

说明：冷/热登录的差异全在认证与菜单，A 方案对此**零影响**；它只削掉文件搬运那一段。

### 3.5 可选强化：`CustomTabs`

用 `androidx.browser` 的 Custom Tabs 打开同一官方 URL，可复用系统浏览器 Cookie、和用户已登录的会话共享，
比 `ACTION_VIEW` 少一次「选浏览器」的歧义（真机实测当前装了两个浏览器、无默认浏览器，`ACTION_VIEW` 会弹 ResolverActivity）。
代价：多一个依赖；仍是系统浏览器渲染，App 读不到页面。**没有必须做的理由，先不做。**

### 3.6 风险

- 分享面板里本 App 会出现在「任何 xls/xlsx」的候选里（若声明 `octet-stream` 还会更宽），需要在导入页把「这不是课表」的失败提示写清楚。
- 各浏览器「分享下载文件」的入口位置不同（Chrome 在下载页条目菜单里，三星浏览器在下载列表），用户教育成本存在；
  好在失败可退回手动导入。

## 4. 方案 B：受限可见 WebView

### 4.1 必须先被证明的四件事（当前全部未知）

1. **统一身份认证能否在 WebView 里完成**：`vpn.cdu.edu.cn` 是统一身份认证入口，是否拦 UA/要求 JS 挑战/弹二次验证，
   无证据。晴课表之所以要「桌面 UA 切换」，就是因为不少教务/SSO 页面按 UA 分支。
2. **WebVPN 的页面代理是否同源**：深信服类 WebVPN 会把内网站点重写成 `https://vpn.cdu.edu.cn/https/xxxx/...`，
   理论上同源、iframe 可读；但 `szjw.cdu.edu.cn` 的页面若含绝对地址脚本、`target=_blank`、跨域 XHR，
   在 WebView 里可能白屏。晴课表为此开了 `setSupportMultipleWindows(false)` 把 `window.open` 收进同一页，
   并且还得开第三方 Cookie——**说明「同源」在实践中并不成立**。
3. **导出下载如何落地**：点 Excel 图标会触发下载响应。WebView 默认不下载，需要 `DownloadListener` 或交给
   `DownloadManager`；这一步落到系统下载目录后，还是回到「读文件」——收益被吃掉一半。
4. **TLS/明文**：本仓库 `usesCleartextTraffic="false"` 且不打算改。若被代理页面里混有 `http://` 资源，
   默认阻止；晴课表为此开 `MIXED_CONTENT_COMPATIBILITY_MODE`。**我们不开，就得接受可能的资源加载失败。**

### 4.2 在本仓库边界内能写成什么样（假设 4.1 全部成立）

- 独立的 `Activity` + 可见 `WebView`，`javaScriptEnabled`、`domStorageEnabled`，**不注入凭据、不读 Cookie、不重放接口**。
- 只在用户点「读取当前页课表」时，对**当前可见 DOM** 做一次结构化提取（表格文本 + 周次/节次/教室），
  提取不到就明确报错，不猜。
- 导出文件走系统下载，再由现有导入管线读取。
- 会话 Cookie 由 WebView 自己管；必须提供「清除登录状态」入口，不做后台常驻、不跨设备同步。

### 4.3 点击数（估算）

| 场景 | 到「课表页已显示」 | 读取 + 确认 | 合计 |
| --- | --- | --- | --- |
| 冷启动 | 约 6–8 次 + 账号密码 | 2 次 | 约 8–10 |
| 热登录 | 约 4–5 次 | 2 次 | 约 6–7 |

比 A 少 2–3 次（省掉浏览器切换与分享面板），但**这是最好情况**；一旦某一步在 WebView 里失败，用户会退化成「App 里打不开 → 再回浏览器」，比现状更差。

### 4.4 风险

- 认证页面把 WebView 判为不安全环境 → 直接不可用（部分高校 SSO 明确禁止嵌入式 WebView）。
- 逐校适配成本真实存在（晴课表自述只有 1 所学校真机验证过）。
- 会话驻留在 App 私有 WebView 存储里，隐私面比 A 大；需要显式退出与清理。
- 与「不绕网络/认证」的红线贴得很近：只要实现里出现「拦截请求、改 UA 伪装、重放接口」，就越界。

## 5. 点击数汇总

| 方案 | 冷启动 | 热登录 | 相对现状省 | 风险 |
| --- | --- | --- | --- | --- |
| 现状：浏览器 + 手动导入 | 热登录基线另加本次认证步骤 | 约 9–12 | — | 现行流程已实测 |
| **A：浏览器 + 分享接收** | 约 9–11（不含输入） | 约 8–9 | 取决于下载页的分享位置与文件选择器状态 | MIME 与临时读取授权待实测 |
| A′：A + Custom Tabs | 取决于系统浏览器配置 | 可能与 A 相同 | 未实测 | 多一依赖 |
| B：受限 WebView（未证明可行） | 约 8–10（不含输入） | 约 6–7 | 仅为理想路径估算 | 高（认证、同源、明文等） |

点击数只用于比较步骤，不是实测数据。若下载页能直接分享文件，预计可省数次操作；若必须额外打开文件管理器、找文件或展开菜单，收益会缩小。登录、验证码和教务导航仍照常，除非验证到校方支持且稳定的课表快捷入口。

## 6. 真机最小验证清单

### A 方案（半天内可验完，不需要改网络策略）

1. 用同一份 `.xls` 在目标浏览器下载列表或文件管理器验证分享入口是否好找；当前 APK 未注册 Excel 分享，预期不会出现在候选列表。
2. 需要验证接收和临时 Uri 授权时，使用带接收逻辑的测试包，从手机实际的浏览器下载页或文件管理器发起系统分享；普通 ADB 构造 Intent 不能替代真实来源和授权链路。
3. 先仅声明 Excel MIME，实测触发来源的行为；不因个别来源标为 `application/octet-stream` 就默认放宽到任意二进制文件。无法分享时保留手动导入。
4. 端到端：下载 → 分享 → 预览确认 → 与教务原表逐字段核对（学期、星期、合并节次、连续/零散周次、单双周、教室）。

### B 方案（若仍想推进，必须先做隔离实验）

1. 单独写一个**一次性测试 Activity**（不进生产包），只放一个干净 WebView（不开明文、不开混合内容、不改 UA），
   加载 `https://vpn.cdu.edu.cn/portal/#!/login`，记录：能否完成认证、有无白屏、控制台报错类型。
2. 若认证通过，再导航到数智教务，检查被代理页面的 `location.origin` 是否统一为 `vpn.cdu.edu.cn`，
   iframe/表格能否被 `evaluateJavascript` 读到（只读 DOM，不读 Cookie）。
3. 点一次 Excel 导出，观察是否触发 `DownloadListener`，文件是否落到系统下载。
4. 以上任一步失败即判定 B 不可行，**不做任何放宽去凑**。

## 7. 降级条件

- B 的第 1 步（认证）失败或需要放宽明文/混合内容/UA → 直接降级 A。
- B 的第 2 步读不到表格（跨域/白屏）→ 降级 A。
- A 的 MIME 适配在主流浏览器上不稳定（分享面板不出现本 App）→ 保留手动导入为唯一入口，只保留「打开官方门户」按钮，成本最低。
- 任何情况下都不引入：请求拦截/转发、Cookie 读取或重放、凭据存储与自动填充、宏回放、明文放行。

## 8. 推荐

**先做 A，并把 A 做成「加一个分享入口 + 一个打开官方门户的按钮」，其余不动。**
理由是收益/风险比：A 的每一步都能在本仓库现有能力里落地（`ScheduleImport.decode` 已支持 `.xls`，`contentResolver` 读 Uri 已就位），
失败面只有 MIME 适配，且随时可退回已验证的手动导入；B 即使全部打通，也只再多省 2–3 次点击，
却要同时押注「SSO 允许 WebView」「WebVPN 同源」「导出能下载」「不放宽明文也能渲染」四个未知，且隐私面更大。

## 9. 来源（固定链接）

- 晴课表 `cakeni/CourseSchedule` @ `ae1432dbc57807f66480141332db37acd9e861e9`（MIT）
  - `AndroidManifest.xml`：https://github.com/cakeni/CourseSchedule/blob/ae1432dbc57807f66480141332db37acd9e861e9/app/src/main/AndroidManifest.xml
  - `AcademicWebImportActivity.kt`：https://github.com/cakeni/CourseSchedule/blob/ae1432dbc57807f66480141332db37acd9e861e9/app/src/main/java/com/courseschedule/ui/importdata/AcademicWebImportActivity.kt
  - `AcademicCaptureScript.kt`：https://github.com/cakeni/CourseSchedule/blob/ae1432dbc57807f66480141332db37acd9e861e9/app/src/main/java/com/courseschedule/ui/importdata/AcademicCaptureScript.kt
  - `FileImporter.kt`：https://github.com/cakeni/CourseSchedule/blob/ae1432dbc57807f66480141332db37acd9e861e9/app/src/main/java/com/courseschedule/ui/importdata/FileImporter.kt
  - `README.md`：https://github.com/cakeni/CourseSchedule/blob/ae1432dbc57807f66480141332db37acd9e861e9/README.md
- 轻屿课表 `Mutx163/mikcb` @ `dcb9d71775508a9c23232301dc06b1f0f6041ff7`（GPL-3.0）
  - `AndroidManifest.xml`：https://github.com/Mutx163/mikcb/blob/dcb9d71775508a9c23232301dc06b1f0f6041ff7/android/app/src/main/AndroidManifest.xml
  - `WarehouseWebLoginHost.kt`：https://github.com/Mutx163/mikcb/blob/dcb9d71775508a9c23232301dc06b1f0f6041ff7/android/app/src/composeP1/kotlin/com/mutx163/qingyu/pages/import/warehouse/WarehouseWebLoginHost.kt
- 上课 `qiqqqqq517/shangkeschedule` @ `43ef600b8ab7611b603f5592725444a79efb5095`（Apache-2.0）
  - `WebViewRequestInterceptor.kt`：https://github.com/qiqqqqq517/shangkeschedule/blob/43ef600b8ab7611b603f5592725444a79efb5095/shared/src/androidMain/kotlin/com/shangkeschedule/ui/schoolselection/web/WebViewRequestInterceptor.kt
  - `AndroidManifest.xml`：https://github.com/qiqqqqq517/shangkeschedule/blob/43ef600b8ab7611b603f5592725444a79efb5095/androidApp/src/main/AndroidManifest.xml
- 嘎嘎课程表 `shuakami/timetable` @ `5f140606260e0b3a9ba1f3cda23de87bff130551`（GPL-3.0）
  - `AndroidManifest.xml`：https://github.com/shuakami/timetable/blob/5f140606260e0b3a9ba1f3cda23de87bff130551/android/app/src/main/AndroidManifest.xml
- 本仓库：`app/app/src/main/AndroidManifest.xml`、`app/app/src/main/java/com/example/homeworkreminder/schedule/ScheduleTransfer.kt`、`ScheduleRepository.kt`、`ui/ScheduleScreen.kt`
- 官方入口：`https://vpn.cdu.edu.cn/portal/#!/login`、`https://szjw.cdu.edu.cn/`、`https://jw.cdu.edu.cn/index/xsyw/kbck.htm`
