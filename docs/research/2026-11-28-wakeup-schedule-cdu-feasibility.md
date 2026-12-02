# WakeUp 课表源码核查与成都大学只读适配可行性（2026-11-28）

固定核查对象：`Ricraft/wakeup-schedule`，commit `222f2d26857577f7bd1573d910875abf569b9757`（2026-01-03，"Add English documentation"），仓库未归档，许可证 MIT（GitHub API 元数据）。下文“源码事实”均指该 commit 的文件内容；“README 承诺”另行列示，两者不一致处明确标注。

## 结论

1. 该类工具的自动导入并不是“程序调接口”，而是**用户在程序内嵌浏览器里自己登录，程序只在当前页面注入一段 JS 取 HTML，再本地解析**。登录态由浏览器会话承担，源码里没有读 Cookie/token、没有替用户提交账号密码。
2. 解析端**只有强智系（通用强智 + 南华大学子类）**。README/docs 写的“正方教务”在当前源码中**没有对应解析器**，相关测试也停留在旧版接口，不能作为支持正方的依据。
3. 成都大学官方入口可核对到：教务处 `jw.cdu.edu.cn`，教务系统登录入口 `https://szjw.cdu.edu.cn/`，VPN `https://vpn.cdu.edu.cn/`。官方《教务系统登录指南》把 szjw 与 5G 校园网、VPN 写在同一流程里；当前网络下 szjw/ehall/nic 均无法解析或连接，这与“需校园网或 VPN”一致。
4. **成都大学桌面端已验证可读取课表结构**：用户经官方 Web VPN 登录后，「我的课表」位于可读的同源 iframe 内。页面与 WakeUp 的强智解析特征不一致，应单独适配；Android WebView 的登录和读取仍待验证。

## 一、源码事实（固定 commit）

### 1.1 入口与触发链

| 环节 | 位置 | 事实 |
|---|---|---|
| 菜单入口 | `src/ui/main_window.py:225-227, 437-446` | “导入 → 教务系统自动导入 (WebView)”；`WebviewImportDialog(self)` 模态打开，`exec()` 返回真后取 `get_imported_data()` 合并进课表 |
| 对话框 | `src/ui/webview_import_dialog.py:41-53` | 标题“🌐 导入向导 - 智能识别”，默认地址 `https://jwxt.univ.edu.cn/`（占位域名），仅有一个地址栏，**没有学校下拉框** |
| 触发 | `src/ui/webview_import_dialog.py:105-108, 124-125` | 用户手动点“📥 提取当前页课表”；无自动抓取、无定时、无后台请求 |

### 1.2 登录由谁处理

- 内嵌 `QWebEngineView`（`PyQt6-WebEngine >= 6.6.0`，见 `requirements.txt`），用户在其中自行输入账号、验证码并完成 SSO 跳转。
- 源码没有 `requests` 调用参与该链路，没有读取 `document.cookie`，没有读取表单值，没有导出/上传登录态；`webview_import_dialog.py` 全文检索 `cookie|token|password|profile` 无命中。
- 会话落在 Qt WebEngine 的浏览器 profile 中（代码未显式配置或清理），**具体落盘行为未在本机验证**。这意味着“登录一次”的便利来自浏览器会话持久化，而不是应用自建凭据存储。

### 1.3 DOM / 接口读取方式

`src/ui/webview_import_dialog.py:127-170` 注入一段 JS：

1. 优先取 `document.getElementById('Frame1')`（注释写明“强智/南华常用”）；
2. 否则遍历 `iframe`，取 `src` 含 `xskb` 或 `kb` 的第一个；
3. 命中则 `contentDocument || contentWindow.document` 取 `documentElement.outerHTML`；
4. 跨域或不可访问时 `catch`，回落到**主页面** `outerHTML`。

要点：
- **纯 DOM 读取，不调用校内业务接口**，不构造请求参数。
- iframe 跨域时 Chromium 会拒绝 `contentDocument`，回流到主页面后通常解析不到课表——这是该方案的硬限制，源码注释自己也写了“跨域或无法访问 Iframe”。
- 文档里写的 `iframeautoheight`（正方特征）脚本**不在当前代码中**（见 1.5）。

### 1.4 解析与字段

`src/importers/html_importer.py:40-60, 78-119`：`HTMLImporter` 是路由器，候选只有两个——`USCImporter`（南华大学）与 `QiangZhiImporter(school_name="通用强智系统")`。两者都不匹配就 `raise ValueError("未找到适配的解析引擎")`，**没有通用兜底**（与其自身 docstring “最后回退到通用解析”矛盾）。

`src/importers/qiangzhi_importer.py`：

| 维度 | 实现 |
|---|---|
| 表格定位 | 对所有 `table`（无果再对 `div`）打“积分”：含“星期”+10、“节次”+10、`x-y(周)` 每个 +5、`[x-y节]` 每个 +5、`id="kbtable"` +50；文本 <50 字记 0 |
| 布局侦测 | 找含“星期/周一”的表头行，判断星期日是否在星期一之前、首列是否为节次列（`:126-171`） |
| 单元格 | 优先 `div.kbcontent`，否则取第一个有文本的 `div`；按 `-{10,}` 拆多门课（`:232-250`） |
| 字段 | 课程名 = 首个文本片段（去掉尾部括号）；教师/教室/周次(节次) 优先读 `font[title=老师/教室/周次(节次)]`，否则按文本标记取下一项（`:262-286`） |
| 星期 | 由列号 + 布局偏移推算，周日映射为 7（`:300-312`） |
| 节次 | 正则 `\[(\d+)-(\d+)节\]`，`step = 结束-开始+1`（`:276-280`） |
| 周次 | 正则 `([\d\-,]+)\(周\)`，支持 `1-16`、`1,3,5` 与组合（`:332-347`） |
| 单双周 | 文本含“单周/双周”判定（`:326-330`） |

新增学校的官方做法（`docs/ADD_NEW_SCHOOL_GUIDE.md`）：继承 `QiangZhiImporter` 改参数，或在 `HTMLImporter` 注册自定义导入器。也就是说，**这套解析的前提是“强智 jsxsd 形状的课表页”**，换教务厂商需要新写 parser，而不是填个 URL。

### 1.5 源码事实 vs README / 文档承诺

| 承诺 | 出处 | 实际源码 |
|---|---|---|
| “支持系统：正方教务系统、强智教务系统” | `README.md:62, 179-181` | 只有强智系解析器（`html_importer.py`）；无正方 parser |
| “内置常用高校教务系统 URL”“在下拉框中选择你的学校” | `README.md:63, 173`；`docs/WEBVIEW_IMPORT_GUIDE.md` 列苏州大学/南京大学/东南大学 | 对话框中只有一个地址栏，默认 `https://jwxt.univ.edu.cn/`，无下拉、无内置校名列表 |
| “本功能主要针对正方教务系统优化”，特征 `id="Table1"`，JS 取 `iframeautoheight` | `docs/WEBVIEW_IMPORT_GUIDE.md` | 代码取 `Frame1` 或 `src` 含 `xskb|kb` 的 iframe；解析器按强智 `kbtable`/`kbcontent` 设计 |
| 自动化导入 | `README.md:60-65`、指南标题“WebView 自动化导入” | 实际是**半自动**：人登录、人导航、人点提取，程序只做 DOM 取页 + 解析 |
| 测试覆盖 WebView 导入 | `tests/test_webview_auto.py` | 断言 `WebviewImportDialog` 存在 `url_combo`、`COMMON_URLS`、`html_importer`，标题为“从教务系统导入课表”——与当前类名、属性、标题均不符，属旧版残留，静态阅读即可判定无法通过 |
| 正方格式可解析 | `tests/test_html_importer.py:31-49` 用 `table id="Table1"` + `高等数学 周一{第1-16周 张老师 A101` 断言能解析 | 当前 `HTMLImporter` 只接受强智特征；该样例既无 `[x-y节]` 也无 `(周)`，按 `validate` 规则会被拒绝（静态推断，未运行第三方代码） |

结论：这个仓库适合借鉴**交互模式**（内嵌浏览器 + 人工触发 + 页面 HTML 解析），不适合当作“已支持正方/成都大学”的现成实现，也不适合直接复制解析代码。

## 二、成都大学官方入口核查

核查方式：Profer 受管浏览器访问公开页面，仅查看页面文字与链接；未登录、未填写任何凭据、未读取表单值或 Cookie、未调用校内接口。

| 入口 | URL | 状态与事实 |
|---|---|---|
| 教务处 | `https://jw.cdu.edu.cn/`（`/index.htm`） | 公网可访问，标题“教务处”；首页有“教务系统登录入口”“教务管理系统”“教务系统登录指南” |
| 课表查看说明 | `https://jw.cdu.edu.cn/index/xsyw/kbck.htm` | 官方原文：“通过登录教务系统，通过我的课表进行查看；通过信息查看可以查看全校教室课表、班级课表。”未提及导出 |
| 教务系统登录指南 | `https://jw.cdu.edu.cn/info/1043/12082.htm`（2025-09-05） | 正文以 PDF 嵌入，PDF 文本层仅能提取出 `https://szjw.cdu.edu.cn`、`https://ehall.cdu.edu.cn`、`https://vpn.cdu.edu.cn`、`https://nic.cdu.edu.cn/info/1035/1785.htm`、`https://self.cdu.edu.cn` 及“5G/VPN”字样；中文正文因字体缺 Unicode 映射无法可靠提取 |
| 教务系统 | `https://szjw.cdu.edu.cn/`（教务处“登录入口”链接指向） | 当前网络下受管浏览器报“无法确认目标网站的公网地址”，随后直接 `ERR_FAILED`；本机 DNS 查询该域超时 |
| VPN | `https://vpn.cdu.edu.cn/portal/#!/login` | 公网可访问，标题“VPN”；页面文案：“请使用您的统一身份认证账号登录”“忘记密码请移步 `https://self.cdu.edu.cn`”；提供账号登录、证书登录、USB-KEY、客户端下载。页面为门户式 Web VPN |
| 办事大厅 | `https://ehall.cdu.edu.cn` | 当前网络不可达（同 szjw） |
| 信息网络中心说明 | `https://nic.cdu.edu.cn/info/1035/1785.htm` | 当前网络不可达 |

可核对到的网络事实：**教务处信息公开，教务系统与管理类站点在校外不可直接访问，官方流程要求 5G 校园网或 VPN（vpn.cdu.edu.cn）**。这与“必须在校内网络环境登录”的判断一致，但 szjw 是否只在校园网内解析，仍需在校园网/VPN 下复核（当前无法区分是 DNS 限制还是站点仅内网）。

登录前尚未确认的课表结构与操作入口，见 §3.3 的登录后验证。教务系统厂商仍未确认。

## 三、成都大学只读适配可行性

### 3.1 前置条件链

```text
校园网(5G) 或 VPN 登录(统一身份认证)
  → szjw.cdu.edu.cn 可达并完成 SSO
  → 进入“我的课表”
  → 课表在顶层文档 or 同源 iframe（可读） or 跨域 iframe（不可读）
  → 表格结构与字段匹配（星期/节次/周次/单双周）
  → 本地解析 → 预览确认 → 入库
```

任何一环断裂，网页读取方案就不成立；断在前两环时，只能走“官方导出文件 + 现有 XLS 导入”。

### 3.2 已知风险

1. **厂商假设风险**：WakeUp 的解析器是强智形状；若成大为正方/URP/树维，现有解析逻辑基本不适用，需要按真实页面新写规则。
2. **跨域 iframe**：若课表在跨域 iframe 内，桌面 WebEngine 与 Android WebView 都拿不到内容（同源策略一致），只能引导用户打开内层页面。
3. **校内网络**：Android 端需设备本身在校园 5G 或已连 VPN；PC 上登录 VPN 不会让手机进入校内网络。
4. **SSO 与 WebView**：统一身份认证可能有验证码、二次确认或 UA 限制，需在真实设备验证；不做绕过。
5. **合规边界**：只做“用户自己登录后读取自己可见页面”，不直接调接口、不保存凭据、不批量抓取。

### 3.3 桌面登录后验证

用户在父会话的受管浏览器自行完成 VPN 和教务登录，并打开「我的课表」。子会话不能访问该标签，以下结构由父会话在原标签只读核验：

- 课表 iframe 的相对路径含 `/xsd/pkgl/xskb/queryKbForXsd`；`contentDocument` 在该 VPN 页面可读取，无嵌套 iframe。
- 课表是一个 14 行的表格，表头为星期一至星期日，包含合并单元格，页面有「节次」「周次」标记。课表格包含周次范围特征；未确认完整文本格式、单双周、教师和地点的字段映射。
- 未出现 `kbtable`、`.kbcontent`、`font[title="老师"]` 等强智解析特征；不应直接套用 WakeUp 的解析器，厂商也不能仅凭路径确定。
- 在可见的按钮、链接等常见控件中检测到「打印」，未检测到「导出」或「下载」。未点击打印，未验证其他页面或菜单的导出能力。

只记录结构，不记录课程明细、姓名、学号或会话信息。移动网络和 Android WebView 的 VPN 登录、页面渲染与 DOM 读取仍待验证。

## 四、PC 已登录能否代表 Android 接入

不能。依据：

1. **会话不共享**：WakeUp 的登录态存在桌面 Qt WebEngine 的 profile 里；本项目 Android 端使用系统 WebView 自己的 CookieManager。两者是不同设备、不同进程、不同存储，源码中也没有任何“导出 Cookie 给别的端”的能力。
2. **网络不共享**：成都大学 VPN 是门户式 Web VPN（`vpn.cdu.edu.cn/portal`），按设备/会话授权；PC 连上 VPN 不等于手机进入校内网络。手机需自己连校园 5G 或安装/登录 VPN 客户端（或使用 Web VPN 的资源列表代理）。
3. **同源策略一致**：即使两端都能打开页面，跨域 iframe 在桌面和 Android 上同样读不到。
4. **SSO 跳转要按端验证**：统一身份认证在移动 WebView 中的行为（验证码、UA、跳转链路）不能由 PC 结果推定。

推论：PC 端“能登录、能看到课表”只能证明账号与网络路径可用，**不能证明 Android 端可以自动读取**；Android 必须单独跑一遍登录 + 页面结构验证。

## 五、建议的下一步（按成本排序）

1. **先做 Android 真机只读验证**：验证设备能通过学校官方 VPN 或校园网登录，且 WebView 能正常显示并读取「我的课表」的同源 iframe。桌面验证不能代替这一步。
2. **验证通过后做成都大学专用半自动导入**：用户登录 → 点击「读取当前课表」→ 本地解析合并单元格、星期、节次与周次 → 用官方页面对照校验 → 预览确认后入库。参考 WakeUp 的交互，不移植其桌面代码或强智解析器，不做后台同步或直接请求校内接口。
3. **保留 XLS 手动导入**：只有能取得受支持的官方 Excel 文件时才能走现有导入；可见的「打印」入口不等于 Excel 导出，打印 PDF 也不能直接复用现有 XLS 导入。

## 六、来源

WakeUp（固定 commit `222f2d2`）：
- 导入对话框：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/src/ui/webview_import_dialog.py
- 主窗口触发：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/src/ui/main_window.py
- HTML 路由：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/src/importers/html_importer.py
- 强智解析器：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/src/importers/qiangzhi_importer.py
- 南华子类：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/src/importers/usc_importer.py
- 新增学校指南：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/docs/ADD_NEW_SCHOOL_GUIDE.md
- WebView 指南：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/docs/WEBVIEW_IMPORT_GUIDE.md
- 陈旧测试：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/tests/test_webview_auto.py
- 正方样例测试：https://github.com/Ricraft/wakeup-schedule/blob/222f2d26857577f7bd1573d910875abf569b9757/tests/test_html_importer.py

成都大学（官方）：
- 教务处：https://jw.cdu.edu.cn/index.htm
- 课表查看说明：https://jw.cdu.edu.cn/index/xsyw/kbck.htm
- 教务系统登录指南（2025-09-05）：https://jw.cdu.edu.cn/info/1043/12082.htm
- 教务系统入口（教务处链接）：https://szjw.cdu.edu.cn/
- VPN：https://vpn.cdu.edu.cn/portal/#!/login

## 七、限制与未验证项

- 未运行 WakeUp 的任何代码；解析行为均为源码静态阅读结论，未做运行时复现。
- 成都大学教务系统厂商、完整字段映射、打印输出内容和 Android 真机兼容性尚未验证。
- PDF 指南中文正文无法可靠提取，仅采用其中可核对的 URL 与“5G/VPN”关键词；未以其推断登录步骤细节。
- 本次未修改应用代码，未提交。
