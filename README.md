# cy学习通

> **这不是官方工具。** 本应用由个人开发，**与超星学习通、学校及教务系统没有任何隶属、授权、合作或认可关系**，也不是学习通官方客户端。名字里的「学习通」仅表示它读取学习通的作业数据，不代表任何官方身份。请勿把它当作学校或平台的官方渠道，也请勿用它代替官方签到、答题、提交作业或考试——这些操作请回到学习通或教务系统完成。

Android 本地应用：看课表、同步学习通未完成作业、按截止时间发通知。所有数据只存本机，不建服务器、不保存平台密码。

## 功能

**作业**：在应用内 WebView 完成学习通官方登录并保存会话，抓取各课程未完成作业，按「已过期 / 24 小时内 / 7 天内 / 更晚 / 待确认」分组，显示剩余时间。同步失败时保留上次结果。

**课表**：周网格、周次切换、单元格编辑、教务 Excel（`.xls`）导入。首次使用需校准「今天在第几周、星期几」，由此倒推整学期日期。

**提醒**：默认关闭，档位可调（默认截止前 12 小时和 1 小时），每一档由系统精确闹钟到点投递，不依赖 WorkManager 的延迟任务。App 不周期抓取，提醒依据本地已有的作业数据。

刻意不做：自动答题、自动提交、签到、刷课、考试提醒。作业详情页由学习通自己提供，应用只负责把它打开，作答与提交仍在官方页面上由你本人完成。

## 数据来源与请求的网址

应用只在你自己登录之后，带着你的会话去读学习通网页上你本来就能看到的内容。没有自建服务端，没有第三方数据接口，也不把数据转给任何人。以下是全部会访问的地址：

| 用途 | 地址 |
|---|---|
| 登录页（应用内 WebView，你输入账号密码，应用不经手） | `https://passport2.chaoxing.com/login` |
| 登录后的个人页与会话校验 | `https://i.chaoxing.com/base` |
| 账号昵称、学校（只用于「我的」页展示） | `https://sso.chaoxing.com/apis/login/userLogin4Uname.do` |
| 课程列表（HTML，jsoup 解析） | `https://mooc1.chaoxing.com/mooc-ans/course/phone/courselistdata` |
| 作业列表（HTML，jsoup 解析） | `https://mooc1.chaoxing.com/work/task-list` |
| 课程页、作业详情页（在应用内 WebView 打开） | `https://mooc1.chaoxing.com/course/phone/courselisthead`、`https://mooc1.chaoxing.com/mooc-ans/work/...` |

课表不联网：数据来自你自己从教务系统导出的 `.xls` 文件，只在本地解析，不上传。

这些地址是照着学习通公开网页自己分析得出的。本项目**没有使用任何第三方 App 的代码、反编译产物或私有接口**。

## 素材与图片来源

界面里的图标与插图部分取自网络上的公开素材（图标库、免费插画），只用于这个个人学习作品的展示，不作商业用途、不单独售卖。素材的作者与授权条款没有逐一追溯到每一张；如果你认为某张图片不宜在此使用，请按文末方式联系，我会立刻删除或替换。

## 隐私

- 没有自建数据接收服务，不上传账号、作业或课表；依赖里没有广告、统计或崩溃上报 SDK。
- 登录信息由用户在 WebView 里输入，应用不经手也不保存密码；会话 Cookie 由 WebView 管理，按账号存在本机。
- 仓库不含真实课表、教务导出、登录数据、签名密钥或 APK。依赖真实课表的本地回归用例同样不在仓库里。

界面内的《用户协议》和《隐私声明》是完整版本。

## 构建

JDK 17 + Android SDK 35。

```bash
cd app
./gradlew.bat assembleDebug      # Windows
./gradlew assembleDebug          # macOS / Linux
./gradlew.bat testDebugUnitTest  # 单元测试
```

## 下载安装

去 [Releases](https://github.com/guyuehongting/xuexitong/releases) 下载最新的 `app-release.apk`，传到手机安装即可（Android 8.0 及以上，允许「安装未知来源应用」）。

源码仓库本身不放 APK：`.gitignore` 排除了所有 `.apk` / `.aab`，安装包只作为 Release 附件分发。安装包用自己的 key 签名，不通过 Google Play，也不会上架任何应用商店。

## 自己构建

构建完成后，产物在：

```
app/app/build/outputs/apk/debug/app-debug.apk
```

装到手机：`adb install -r app/app/build/outputs/apk/debug/app-debug.apk`。

默认构建出来的包不带任何课表，可以随便装；但如果你在根目录放了自己的 `schedule.json`，构建会把私人课表打进 `assets/`，那种包只适合自己用，不要发给别人。

**内置课表是可选的**：根目录有 `schedule.json` 就复制进 APK，没有就不带，应用显示「还没有课表」并提示导入。这个文件含真实课表，被 `.gitignore` 排除，所以全新克隆的仓库没有它——这是刻意的：默认分发的应该是空课表。

## 目录

```
app/app/src/main/java/com/example/homeworkreminder/
  ui/         Compose 界面（作业 / 课表 / 我的）
  net/        学习通抓取、HTML 解析、同步
  schedule/   课表模型、周次计算、xls 导入
  reminder/   通知渠道与 WorkManager 调度
  data/       本机存储
  sync/       同步编排
docs/         设计规范、重设计方案、调研与计划
tools/        开发期脚本（Node / PowerShell）
```

`DESIGN.md` 是界面规范，改 UI 前先读；`PLAN.md` 是产品范围。

## 版本

`0.1.23`（versionCode 24），minSdk 26 / targetSdk 35，Kotlin + Jetpack Compose。

## 免责

同步、课表和提醒都是辅助信息：网页改版、缓存、网络异常或系统省电策略都可能让数据滞后或缺失。与学校、学习通公布的内容不一致时，以后者为准。重要的截止时间建议另设备忘。

## 联系与侵权处理

本项目用于个人学习与交流，不隶属于超星学习通、学校或教务系统。「学习通」「超星」等名称与商标归其权利人所有，此处仅作说明用途。

如果你认为本仓库里的代码、文字或图片素材侵犯了你的权益（包括但不限于图片版权），请通过 GitHub Issues 联系我，说明具体文件与理由，核实后我会删除或替换相关内容。
