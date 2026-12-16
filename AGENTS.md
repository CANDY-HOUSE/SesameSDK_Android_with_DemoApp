# SesameOS3 Android

Android Web APP 原生壳和 Sesame BLE SDK。壳承载 WebView，提供 BLE、NFC、推送等平台能力。结构与分工见 README。

## 中心思想（来自 CEO Jerming）

1. **以项目架构师的全局视角去实作去改。** 不要东一块补丁西一块补丁。先看懂整体，找到问题的根，在根上改一次。
2. **亲眼做全量测试。** PC 浏览器、Android 和 iOS 的 APP 及手机浏览器、浅色与深色模式、多语言，都要测到。没看过的不能说「没问题」；没测到的范围要明讲。
3. **Apple, Inc. 风格。** 简洁、一致、留白充足。代码也一样：越少越好。
4. 同一件事只留一套写法。不要 workaround，不要备份文件，不要留下没人用的代码。
5. 没确认的事不要瞎说瞎猜，给我确认清楚。
6. 影响到的每个页面都要测，不是抽样。
7. 汇报时分清楚：哪些是量测过的，哪些是亲眼看过的，哪些没测。

## 改动范围

- 只维护当前 Web APP。清除旧版原生 APP 专用的兼容和迁移逻辑、废弃接口及无用依赖。
- Biz 负责 Web APP 的页面、文案、业务和云端请求。壳将系统和 SDK 的失败原因原样传给 Biz。
- Bridge（`sesameApp/src/main/java/co/candyhouse/app/bridge`）只负责通信。改协议时核对 iOS 实现和 Biz 的 `src/services/appBridge.js`，确保 action 名、参数、返回结构一致，协调发布顺序。
- OS2（`sesameSdk/src/main/java/co/candyhouse/sesame/ble/os2`，Sesame 3 / 4、Bot 1、Bike 1）和 WiFi Module 2 只修已发现的 Bug，不新增功能。

## 约定

- `master` 同步到公开仓库。含密钥或内部配置的文件须在同一提交中加入 `.github/workflows/sync-to-public.yml` 的排除项。编译或运行所需的公开版放在 `public-overlay/` 同路径，配置项变更时同一提交更新。
- 改动影响 README 时，同步更新日、中、英三版。

## 验证

- 运行 `./gradlew :sesameApp:assembleDebug`，安装到真机验证改动。本机 Biz 和 `adb reverse` 配置见 README「内部开发」。
- 原生文案（权限弹窗、通知等）改动后逐一查看 `ja`、`en`、`zh-CN`、`zh-TW`。
