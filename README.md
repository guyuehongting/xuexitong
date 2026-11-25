# 作业提醒

Android 应用：查看本地课表、同步学习通未完成作业，并按可配置档位发送截止通知。提醒默认关闭；WorkManager 只负责调度通知，目前不会周期性抓取新作业。

## 本地构建

使用 JDK 17 和 Android SDK 35。在 `app` 目录运行 `./gradlew assembleDebug`（Windows PowerShell 用 `./gradlew.bat assembleDebug`），单测任务为 `testDebugUnitTest`。

为了保护个人数据，仓库不包含真实课表、教务导出、签名密钥、登录数据或 APK。若要使用内置课表，请在构建前将你自己的课表 JSON 放到仓库根目录，命名为 `schedule.json`，构建任务会把它复制进 APK。没有这份数据时，内置课表无法加载。不要上传含真实课表的 APK。依赖原始真实课表的本地回归用例也不在远端仓库中。
