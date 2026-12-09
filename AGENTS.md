# SesameOS3 Android

Android Web APP 的原生壳和 Sesame BLE SDK。壳承载 WebView，只提供平台能力（BLE、NFC、推送、自动解锁、固件升级）；业务规则、页面和文案在 Biz。目录见 README 的「项目结构」，壳与 Bridge 的分工见「职责分工」。

## 改动范围

- 不在壳里复制 Biz 已有的业务逻辑。操作失败时把系统、SDK 给的原因原样传给 Biz，给用户看的句子由 Biz 写。
- Bridge（`sesameApp/src/main/java/co/candyhouse/app/bridge`）的 action 名、参数、返回结构与 iOS 一致：新增或修改时，同时确认 `SesameOS3_iOS` 和 Biz 的 `src/services/appBridge.js`。
- Biz 发布即生效，壳要等用户更新：改 Bridge 时，新 Biz 配旧壳、旧 Biz 配新壳都要能用。
- OS2（`sesameSdk/src/main/java/co/candyhouse/sesame/ble/os2`：Sesame 3 / 4、Bot 1、Bike 1）和 WiFi Module 2：只修已发现的 bug，不新增功能。

## 约定

- 本仓库推送 master 后同步到公开仓库：新增含密钥或内部配置的文件时，同一提交中在 `.github/workflows/sync-to-public.yml` 加排除规则。
- 改动让 README 的内容不再成立时，同一次改动里更新，日、中、英三个版本一起改。

## 验证

```bash
./gradlew :sesameApp:assembleDebug
```

- 装到真机上实际操作改到的功能；页面来自本机 Biz，配置和 `adb reverse` 见 README 的「内部开发」。
- 原生自绘的文案（权限弹窗、通知）有改动时，`ja`、`en`、`zh-CN`、`zh-TW` 四种语言都看。
