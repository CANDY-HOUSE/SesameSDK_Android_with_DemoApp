![Sesame SDK](https://raw.githubusercontent.com/CANDY-HOUSE/.github/refs/heads/main/profile/images/SesameSDK.png)

# SesameOS3 Android

[日本語](README.md) | 简体中文 | [English](README_en.md)

Android Web App 宿主与 Kotlin Sesame SDK 开源项目。页面、账号与云端业务由 [Biz3](https://github.com/CANDY-HOUSE/biz.candyhouse.co) 负责，WebView、蓝牙与系统能力由 Android 负责（与 iOS Web App 架构相同）。

**Biz 负责业务逻辑，Android 负责原生能力，Bridge 负责通信。**

```mermaid
flowchart LR
  Biz[Biz3 React UI / Business] <-->|MessagePort| App[sesameApp Android]
  App --> SDK[sesameSdk BLE]
  SDK <--> Device[SESAME]
  App --> DB[(Room keys)]
  Biz <-->|WebSocket| AWS[Cloud services]
```

运行 App 需要 [Biz](https://github.com/CANDY-HOUSE/biz.candyhouse.co)（App 启动时加载该页面）。

## 接入 SDK

将 `sesameSdk` 集成到自己的 Android 应用即可使用蓝牙扫描、连接、注册、设备控制和状态回调，无需接入 Biz 或 Web App。界面、账号、服务端和数据存储由接入方选择。

源码构建使用 Android Studio 和仓库内的 Gradle wrapper。`gradle/gradle-daemon-jvm.properties` 指定 Gradle daemon 使用 JDK 21；两个模块的 Java 源码兼容级别和字节码目标为 17。compileSdk 为 36，应用 targetSdk 为 36，minSdk 为 24。

### 1. 添加依赖

```kotlin
dependencies {
    implementation(project(":sesameSdk"))
}
```

通过 JitPack 接入时，在 `settings.gradle.kts` 中添加仓库：

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

然后在应用的 `build.gradle.kts` 中添加 SDK 依赖：

```kotlin
dependencies {
    implementation("com.github.CANDY-HOUSE:SesameSDK_Android_with_DemoApp:<version>")
}
```

将 `<version>` 替换为所需的发布标签。版本及模块坐标以 [JitPack 页面](https://jitpack.io/#CANDY-HOUSE/SesameSDK_Android_with_DemoApp) 展示的产物为准；版本标签见 [Releases](https://github.com/CANDY-HOUSE/SesameSDK_Android_with_DemoApp/releases)。

### 2. 权限

SDK Manifest 已声明蓝牙权限。当前 `CHBleManager.enableScan` 在所有支持的 Android 版本上都会检查 `ACCESS_FINE_LOCATION`，宿主必须自行声明并申请该权限；Android 12（API 31）及以上还需申请 `BLUETOOTH_SCAN` 和 `BLUETOOTH_CONNECT`。这是当前 SDK 实现的要求，不能只在旧版 Android 申请定位。授权并开启蓝牙后再开始扫描。

### 3. 初始化

在 Application 初始化 `CHBleSupport` 和 `CHBleManager`。`backend` 实现 `CHBleHost`，提供注册、受限钥匙签名及设备数据回调；`keyStore` 实现 `CHKeyPersistence`，负责保存和删除钥匙；`gatewayTenantId` 是网关使用的租户标识。SDK 不限定服务端供应商、通信方式或数据库实现。接口定义见 [CHBleSupport.kt](sesameSdk/src/main/java/co/candyhouse/sesame/ble/CHBleSupport.kt)。

```kotlin
CHBleSupport.initialize(backend, keyStore, gatewayTenantId)
CHBleManager(applicationContext)
```

SDK 自身不连接云端，需要后端参与的环节都通过 `CHBleHost` 交给应用。SesameApp 的 `BleBackend` 把它们经 Bridge 转给 Biz，这是本 App 的做法，不是 SDK 的要求。只通过蓝牙使用 OS3 设备时不需要服务器，可按下例实现：

```kotlin
import co.candyhouse.sesame.ble.CHBleHost
import co.candyhouse.sesame.ble.CHRegistrationResult
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState

class Backend : CHBleHost {
    override fun isNetworkAvailable() = true
    override fun shouldUploadHistory(deviceId: String) = false

    override fun registerOs3(deviceId: String, productType: String, publicKey: String, onResponse: CHResult<Any>) =
        onResponse(Result.success(CHResultState.CHResultStateNetworks(Unit)))

    override fun signGuestKey(deviceId: String, token: String, secretKey: String, onResponse: CHResult<String>) =
        onResponse(Result.failure(UnsupportedOperationException()))

    override fun postOS3History(deviceID: String, hisHex: String, onResponse: CHResult<Any>) =
        onResponse(Result.success(CHResultState.CHResultStateNetworks(Unit)))

    override fun postSS2History(deviceID: String, hisHex: String, onResponse: CHResult<Any>) =
        onResponse(Result.success(CHResultState.CHResultStateNetworks(Unit)))

    override fun postBatteryData(deviceID: String, payloadString: String, onResponse: CHResult<Any>) =
        onResponse(Result.failure(UnsupportedOperationException()))

    override fun updateDeviceFirmwareVersion(deviceUUID: String, versionTag: String, onResponse: CHResult<Any>) =
        onResponse(Result.success(CHResultState.CHResultStateNetworks(Unit)))

    override fun registerOs2(deviceId: String, appKey: String, nonce: String, registrationKey: String, productType: String, onResponse: CHResult<CHRegistrationResult>) =
        onResponse(Result.failure(UnsupportedOperationException()))
}
```

| 方法 | 用途 | 没有后端时 |
| --- | --- | --- |
| `isNetworkAvailable` | 受限钥匙登录、历史上传前判断网络是否可用 | 返回 `true` |
| `registerOs3` | OS3 设备注册前通知后端，回调成功后才继续注册。钥匙由 App 与设备在本地协商，不依赖后端返回的内容 | 回调成功 |
| `signGuestKey` | 用受限钥匙登录时调用（SDK 把 `secretKey` 含 `000000` 的钥匙视为受限钥匙）。后端以设备的真实钥匙对 `token` 计算 AES-CMAC，返回十六进制字符串 | 回调失败 |
| `shouldUploadHistory`、`postOS3History` | 前者返回 `true` 时，读到的历史交给 `postOS3History`；回调成功后 SDK 才从设备删除该条 | `shouldUploadHistory` 返回 `false` |
| `postBatteryData` | 设备上报电量数据时调用。回调 `mapOf("batteryPercentage" to 百分比)` 后，SDK 写入设备的 `batteryPercentage` | 回调失败 |
| `updateDeviceFirmwareVersion` | 读取到固件版本后上报 | 回调成功 |
| `registerOs2`、`postSS2History` | OS2 设备的注册（需要服务器签名）与历史上传（OS2 只修复已发现的问题，不新增功能） | 注册回调失败 |

### 4. 扫描、连接和注册

通过扫描回调展示未注册设备；用户选定设备后连接，进入 `ReadyToRegister` 状态再注册。注册产生的钥匙由 `CHKeyPersistence` 保存。

```kotlin
import co.candyhouse.sesame.ble.*

CHBleManager.delegate = object : CHBleManagerDelegate {
    override fun didDiscoverUnRegisteredCHDevices(devices: List<CHDevices>) {
        // Display discovered devices for the user to select.
    }
}
CHBleManager.enableScan { result ->
    result.onFailure { /* Handle permission or Bluetooth errors. */ }
}

fun registerDevice(device: CHDevices) {
    var registering = false
    device.delegate = object : CHDeviceStatusDelegate {
        override fun onBleDeviceStatusChanged(device: CHDevices, status: CHDeviceStatus) {
            if (status == CHDeviceStatus.ReadyToRegister && !registering) {
                registering = true
                device.register { result ->
                    result.onSuccess { /* Registration completed. */ }
                    result.onFailure { /* Handle registration failure. */ }
                }
            }
        }
    }
    device.connect { result ->
        result.onFailure { /* Handle connection failure. */ }
    }
}
```

### 5. 恢复钥匙与蓝牙控制

从自己的持久化存储读取 `CHDevice`（下例 `savedKey`），用 `restoreDevice` 恢复设备，并设置 `CHDeviceStatusDelegate`（下例 `statusDelegate`）接收连接状态和机械状态。保持扫描开启，等待蓝牙鉴权完成后再发送控制命令。

```kotlin
val device = CHBleManager.restoreDevice(savedKey)
device?.delegate = statusDelegate
device?.connect { result ->
    result.onFailure { /* Handle connection failure. */ }
}

// After BLE authentication completes, for a CHSesame5-compatible device:
(device as? co.candyhouse.sesame.ble.os3.sesame5.CHSesame5)?.toggle { result ->
    result.onFailure { /* Handle command failure. */ }
}
```

按实际设备接口调用功能：锁可使用 `CHSesame5`，其他型号使用对应的 Bike、Bot、Biometric 或 Hub 接口。完整钥匙支持离线 BLE 操作；受限钥匙的鉴权需要签名服务。不再需要扫描时调用 `CHBleManager.disableScan`。

## 项目结构

| 模块 / 路径 | 说明 |
| --- | --- |
| `sesameApp` | Android 应用：WebView 宿主、蓝牙桥接和系统能力 |
| `sesameSdk` | 独立 BLE SDK：扫描、连接、注册、设备控制和状态通知 |
| `sesameSdk/src/main/java/co/candyhouse/sesame/ble` | 对外设备接口、产品型号与 BLE 管理入口 |
| `sesameSdk/src/main/java/co/candyhouse/sesame/ble/os3` | Sesame OS3 协议与设备实现 |
| `sesameApp/src/main/java/co/candyhouse/app/data` | 应用侧钥匙持久化 |
| `app.properties` | 应用共用配置与 Web App 环境地址 |

## OS3 设备架构

```mermaid
flowchart TB
    Devices[CHDevices]

    Devices --> Lock[CHSesameLock]
    Lock --> LockBase[CHSesameOS3LockBase]
    LockBase --> S5[CHSesame5Device]
    LockBase --> Bike2[CHSesameBike2Device]
    Bike2 --> Bike3[CHSesameBike3Device<br/>+ Fingerprint capability]
    LockBase --> Bot2[CHSesameBot2Device]

    Devices --> Connector[CHSesameConnector]
    Connector --> Bio[CHSesameBiometricDevice]
    Bio --> BioImpl[CHSesameBiometricDeviceImpl<br/>Capabilities by product profile]

    Devices --> Gateway[CHWifiModule2]
    Gateway --> Hub[CHHub3 / CHHub3Device]
```

### 当前维护产品

产品范围以 `CHProductModel` 为准，按实际 Device 实现分组：

| Device 实现 | 产品 |
| --- | --- |
| `CHSesame5Device` | Sesame 5、Sesame 5 Pro、Sesame 5 US、Sesame 6、Sesame 6 Pro、Sesame 6 Pro SlidingDoor、Sesame miwa、BLE Connector 1 |
| `CHSesameBike2Device` | Sesame Bike 2 |
| `CHSesameBike3Device` | Sesame Bike 3（组合指纹能力） |
| `CHSesameBot2Device` | Sesame Bot 2、Sesame Bot 3 |
| `CHSesameBiometricDeviceImpl` | Open Sensor 1/2、Remote、Remote Nano、Sesame Touch 1/1 Pro/2/2 Pro、Sesame Face 1/1 Pro/1 AI/1 Pro AI/2/2 Pro/2 AI/2 Pro AI/3 |
| `CHHub3Device` | Hub 3、Hub 3 Pro |

> 只修复已发现的问题、不新增功能：Sesame 3（`SS2`）、WiFi Module 2（`WM2`）、Sesame Bot 1、Sesame Bike 1、Sesame 4（`SS4`）。这些历史型号仍保留在 `CHProductModel` 和对应实现中；它们未列入上方 OS3 产品表。

### 生物识别能力

`CHSesameBiometricDeviceImpl` 通过产品 Profile 组合能力：

| 产品系列 | 能力 |
| --- | --- |
| Touch | 卡片、指纹 |
| Touch Pro | 卡片、指纹、密码 |
| Face | 卡片、指纹、掌纹、人脸 |
| Face Pro | 卡片、指纹、密码、掌纹、人脸 |
| Face AI | 掌纹、人脸 |
| Face Pro AI | 密码、掌纹、人脸 |

相关接口包括 `CHCardCapable`、`CHPassCodeCapable`、`CHFingerPrintCapable`、`CHPalmCapable`、`CHFaceCapable` 与 `CHRemoteNanoCapable`。

## 内部开发

项目共用配置保留在 `app.properties`，由根目录 `build.gradle.kts` 读取，并随私有仓库管理。`local.properties` 仅用于 `sdk.dir` 等开发者本机配置，不提交 Git。Firebase 文件为 `sesameApp/google-services.json`，使用自己的项目配置。公开仓库里的这两个文件是公开版文件，可直接编译，实际使用时换成自己的值。Debug 包名为 `co.candyhouse.sesame2.debug`、显示为「Sesame Debug」，可与正式版装在同一台手机上，所以这个文件要同时登记两个包名。两个 APP 共用手机到设备的同一条蓝牙连接，测蓝牙前先停掉另一个（如 `adb shell am force-stop co.candyhouse.sesame2`）。

```properties
candyhouse.sesame.web.dev=http://localhost:3000
candyhouse.sesame.web.prod=https://biz.candyhouse.co
candyhouse.sesame.gatewayTenantId=<YOUR_GATEWAY_TENANT_ID>
```

Debug 页面地址由 `candyhouse.sesame.web.dev` 指定；Release/CI 页面地址由 `candyhouse.sesame.web.prod` 指定。APP 通过这些配置选择 Biz 预发或正式环境，与 Android 的分支名称无关。Biz 预发分支可独立发布；正式环境地址为 `https://biz.candyhouse.co`。修改 APP 页面地址后重新构建 Android。

不修改 Biz 时，把 `candyhouse.sesame.web.dev` 设为 `https://biz.candyhouse.co` 即加载正式环境的 Biz，无需启动 Biz 或执行 `adb reverse`。

需要修改 Biz 时，用 `git clone https://github.com/CANDY-HOUSE/biz.candyhouse.co.git Biz3` 克隆到与本仓库同级的目录，再从上级目录在两个终端中分别运行；保持 Biz 开发服务运行：

```bash
# Terminal 1: Biz3
cd Biz3
nvm use
yarn install --frozen-lockfile
yarn dev
```

```bash
# Terminal 2: Android
cd <本仓库>
adb reverse tcp:3000 tcp:3000
./gradlew :sesameApp:assembleDebug
```

## 职责划分

Biz 实现业务规则、状态管理、页面交互和云端请求；Android 提供 WebView、BLE、权限、持久化及系统能力；Bridge 负责可信来源校验、请求／响应和事件通信，不承载业务逻辑。

浏览器的 Android App Links 和应用内商店共用 `https://biz.candyhouse.co/assistant#<code>`。Android 只接受 64 位小写十六进制码，等 Biz 就绪后通过 `navigate` 将路径和片段转交一次。Biz 负责恢复对话并核对权限。浏览器验证需要在 Biz 的 `/.well-known/assetlinks.json` 配置正式包名和 Google Play 应用签名证书的 SHA-256。

```mermaid
flowchart TB
  Activity[SesameActivity lifecycle] --> Bridge[WebViewBridge trusted origin]
  Activity --> Media[WebMediaAccess camera / file chooser]
  Bridge --> Handler[NativeRequestHandler]
  Handler --> BLE[BleController / Registration]
  Handler --> Platform[NFC / Push / AutoUnlock / Firmware]
  BLE --> Backend[BleBackend]
  Backend --> Biz[Biz WebSocket runtime]
```

背景 WebView 复用 Biz 云端连接；NFC、通知、自动开锁与固件传输由各原生能力组件承接。顶栏、菜单、扫码页面和内测页由 Biz 绘制，Android 只提供摄像头与图片选择的系统授权。

## 启动与离线

```mermaid
flowchart LR
  Start[Cold start] --> Page{Network HTML available?}
  Page -->|Yes| Online[Latest Biz page]
  Page -->|No| Cache[Previously cached page]
  Online --> Local[Local device list / BLE]
  Cache --> Local
  Local -->|Cloud ready| Cloud[Updated device list]
```

- APK 不内置 Biz 页面：首次安装、切换域名或清除 WebView 数据后需联网加载一次；之后断网使用 Service Worker 缓存的页面（可能被系统清理）。
- 离线列表读取本地数据库，`offlineDevices` 不返回钥匙；注册、钥匙同步／分享、受限钥匙签名仍经可信 Bridge 传递钥匙材料，并需要网络。
- 钥匙保存在原生 Room（`word_database`），不放入 WebView 存储。
- 覆盖安装（同 applicationId、兼容签名）保留数据；旧原生版的登录不衔接，需重新登录，本机钥匙由 KeyHandoff 同步。
