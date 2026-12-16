![Sesame SDK](https://raw.githubusercontent.com/CANDY-HOUSE/.github/refs/heads/main/profile/images/SesameSDK.png)

# SesameOS3 Android

[日本語](README.md) | [简体中文](README_zh-CN.md) | English

An open-source project containing the Android Web App host and the Kotlin-based Sesame SDK. Pages, accounts and cloud business logic live in [Biz3](https://github.com/CANDY-HOUSE/biz.candyhouse.co); the WebView, Bluetooth and OS features live in Android (the same architecture as the iOS Web App).

**Biz owns business logic, Android owns native capabilities, and the Bridge owns communication.**

```mermaid
flowchart LR
  Biz[Biz3 React UI / Business] <-->|MessagePort| App[sesameApp Android]
  App --> SDK[sesameSdk BLE]
  SDK <--> Device[SESAME]
  App --> DB[(Room keys)]
  Biz <-->|WebSocket| AWS[Cloud services]
```

Running the app requires [Biz](https://github.com/CANDY-HOUSE/biz.candyhouse.co) (the app loads this page at startup).

## Integrating the SDK

Integrate `sesameSdk` into your Android application for BLE discovery, connection, registration, device control and status callbacks. Biz and Web App integration are not required. Your application chooses its UI, accounts, backend and storage.

Build the source with Android Studio and the repository Gradle wrapper. `gradle/gradle-daemon-jvm.properties` selects JDK 21 for the Gradle daemon; both modules use Java 17 source and bytecode compatibility. compileSdk is 36, application targetSdk is 36, and minSdk is 24.

### 1. Add the dependency

```kotlin
dependencies {
    implementation(project(":sesameSdk"))
}
```

To use JitPack, add the repository in `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

Then add the SDK dependency in the application’s `build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.github.CANDY-HOUSE:SesameSDK_Android_with_DemoApp:<version>")
}
```

Replace `<version>` with the desired release tag. Use the version and module coordinates listed on the [JitPack page](https://jitpack.io/#CANDY-HOUSE/SesameSDK_Android_with_DemoApp); tags are available in [Releases](https://github.com/CANDY-HOUSE/SesameSDK_Android_with_DemoApp/releases).

### 2. Permissions

The SDK manifest declares Bluetooth permissions. The current `CHBleManager.enableScan` checks `ACCESS_FINE_LOCATION` on every supported Android version, so the host must declare and request it. Android 12 (API 31) and later also require `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT`. This is a requirement of the current SDK implementation; location permission is not limited to older Android versions. Start scanning after permissions are granted and Bluetooth is enabled.

### 3. Initialize

Initialize `CHBleSupport` and `CHBleManager` in your Application. `backend` implements `CHBleHost` for registration, restricted-key signing and device-data callbacks. `keyStore` implements `CHKeyPersistence` to save and delete keys; `gatewayTenantId` identifies the gateway tenant. The SDK does not prescribe a backend provider, transport or database. See [CHBleSupport.kt](sesameSdk/src/main/java/co/candyhouse/sesame/ble/CHBleSupport.kt) for the interfaces.

```kotlin
CHBleSupport.initialize(backend, keyStore, gatewayTenantId)
CHBleManager(applicationContext)
```

The SDK itself never connects to the cloud. Every step that involves a backend is handed to your app through `CHBleHost`. SesameApp's `BleBackend` forwards them to Biz over the Bridge, which is how this app does it, not something the SDK requires. Using OS3 devices over Bluetooth only needs no server, and can be implemented like this:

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

| Method | Purpose | Without a backend |
| --- | --- | --- |
| `isNetworkAvailable` | Checked before logging in with a restricted key and before uploading history | Return `true` |
| `registerOs3` | Notifies the backend before an OS3 device is registered; registration continues once it reports success. The key is agreed locally between the app and the device and does not depend on what the backend returns | Report success |
| `signGuestKey` | Called when logging in with a restricted key (the SDK treats a key whose `secretKey` contains `000000` as restricted). The backend computes AES-CMAC of `token` with the device's real key and returns it as a hex string | Report failure |
| `shouldUploadHistory`, `postOS3History` | When the former returns `true`, each history record read from the device is passed to `postOS3History`; the SDK deletes the record from the device only after success is reported | Return `false` from `shouldUploadHistory` |
| `postBatteryData` | Called when the device reports battery data. Report `mapOf("batteryPercentage" to percentage)` and the SDK stores it in the device's `batteryPercentage` | Report failure |
| `updateDeviceFirmwareVersion` | Reports the firmware version after it is read | Report success |
| `registerOs2`, `postSS2History` | Registration (needs a server signature) and history upload for OS2 devices (OS2 receives fixes for known bugs only, no new features) | Report failure for registration |

### 4. Discover, connect and register

Display unregistered devices from the discovery callback. Connect to the device selected by the user and register after it reaches `ReadyToRegister`. Registration keys are saved through `CHKeyPersistence`.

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

### 5. Restore keys and control devices

Read a `CHDevice` from your own storage (`savedKey` below), restore it with `restoreDevice`, and assign a `CHDeviceStatusDelegate` (`statusDelegate` below) for connection and mechanical-state updates. Keep scanning enabled and wait for BLE authentication before sending commands.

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

Use the interface for the actual device: `CHSesame5` for compatible locks, or the relevant Bike, Bot, Biometric or Hub interface. Full keys support offline BLE operation; restricted-key authentication requires a signing service. Call `CHBleManager.disableScan` when scanning is no longer needed.

## Project structure

| Module / path | Responsibility |
| --- | --- |
| `sesameApp` | Android application: WebView host, BLE bridge and platform capabilities |
| `sesameSdk` | Standalone BLE SDK: discovery, connection, registration, control and status callbacks |
| `sesameSdk/src/main/java/co/candyhouse/sesame/ble` | Public device interfaces, product models and BLE management |
| `sesameSdk/src/main/java/co/candyhouse/sesame/ble/os3` | Sesame OS3 protocols and device implementations |
| `sesameApp/src/main/java/co/candyhouse/app/data` | Application-side key persistence |
| `app.properties` | Shared application configuration and Web App environment URLs |

## OS3 device architecture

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

### Maintained products

The supported product range is defined by `CHProductModel` and grouped below by the actual Device implementation.

| Device implementation | Products |
| --- | --- |
| `CHSesame5Device` | Sesame 5, Sesame 5 Pro, Sesame 5 US, Sesame 6, Sesame 6 Pro, Sesame 6 Pro SlidingDoor, Sesame miwa, BLE Connector 1 |
| `CHSesameBike2Device` | Sesame Bike 2 |
| `CHSesameBike3Device` | Sesame Bike 3 (with fingerprint capability) |
| `CHSesameBot2Device` | Sesame Bot 2, Sesame Bot 3 |
| `CHSesameBiometricDeviceImpl` | Open Sensor 1/2, Remote, Remote Nano, Sesame Touch 1/1 Pro/2/2 Pro, Sesame Face 1/1 Pro/1 AI/1 Pro AI/2/2 Pro/2 AI/2 Pro AI/3 |
| `CHHub3Device` | Hub 3, Hub 3 Pro |

> Known-bug fixes only, no new features: Sesame 3 (`SS2`), WiFi Module 2 (`WM2`), Sesame Bot 1, Sesame Bike 1, and Sesame 4 (`SS4`). These legacy models remain in `CHProductModel` with their implementations; they are not listed in the OS3 table above.

### Biometric capabilities

`CHSesameBiometricDeviceImpl` assembles capabilities based on each product profile.

| Product family | Capabilities |
| --- | --- |
| Touch | Card, fingerprint |
| Touch Pro | Card, fingerprint, passcode |
| Face | Card, fingerprint, palm, face |
| Face Pro | Card, fingerprint, passcode, palm, face |
| Face AI | Palm, face |
| Face Pro AI | Passcode, palm, face |

Related APIs: `CHCardCapable`, `CHPassCodeCapable`, `CHFingerPrintCapable`, `CHPalmCapable`, `CHFaceCapable`, and `CHRemoteNanoCapable`.

## Internal development

Keep shared project configuration in `app.properties`, loaded by the root `build.gradle.kts` and managed in the private repository. Use ignored `local.properties` only for developer-specific settings such as `sdk.dir`. Use your Firebase configuration in `sesameApp/google-services.json`. In the public repository these two files are public versions: they build as is, and you replace them with your own values for real use. The Debug build has package name `co.candyhouse.sesame2.debug`, is shown as "Sesame Debug" and installs beside the release build, so this file needs both package names. The two apps share the phone's single Bluetooth connection to a device: stop the other one before testing Bluetooth (for example `adb shell am force-stop co.candyhouse.sesame2`).

```properties
candyhouse.sesame.web.dev=http://localhost:3000
candyhouse.sesame.web.prod=https://biz.candyhouse.co
candyhouse.sesame.gatewayTenantId=<YOUR_GATEWAY_TENANT_ID>
```

`candyhouse.sesame.web.dev` selects the Debug page URL; `candyhouse.sesame.web.prod` selects the Release/CI page URL. These settings select the Biz staging or production environment independently of the Android branch name. The Biz staging branch can be deployed independently; production is `https://biz.candyhouse.co`. Rebuild Android after changing its page URL.

If you are not changing Biz, set `candyhouse.sesame.web.dev` to `https://biz.candyhouse.co` to load production Biz; you then do not need to run Biz or `adb reverse`.

To change Biz as well, clone it next to this repository with `git clone https://github.com/CANDY-HOUSE/biz.candyhouse.co.git Biz3`, then run these in two terminals from the parent directory. Keep the Biz dev server running:

```bash
# Terminal 1: Biz3
cd Biz3
nvm use
yarn install --frozen-lockfile
yarn dev
```

```bash
# Terminal 2: Android
cd <this repository>
adb reverse tcp:3000 tcp:3000
./gradlew :sesameApp:assembleDebug
```

## Responsibilities

Biz implements business rules, state management, page interactions and cloud requests. Android provides WebView, BLE, permissions, persistence and platform capabilities. Bridge validates trusted origins and carries requests, responses and events without owning business logic.

Android App Links and the in-app store share `https://biz.candyhouse.co/assistant#<code>`. Android accepts 64 lowercase hexadecimal characters and forwards the path and fragment once through `navigate` when Biz is ready. Biz restores the conversation and checks permissions. Browser verification requires the release package name and Google Play app signing certificate SHA-256 in `/.well-known/assetlinks.json` on the Biz domain.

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

The background WebView reuses Biz cloud transport; native components handle NFC, notifications, auto-unlock and firmware transfer. Biz draws the header, menu, QR scanner page and internal test page; Android only grants camera and photo-picker access.

## Startup and offline operation

```mermaid
flowchart LR
  Start[Cold start] --> Page{Network HTML available?}
  Page -->|Yes| Online[Latest Biz page]
  Page -->|No| Cache[Previously cached page]
  Online --> Local[Local device list / BLE]
  Cache --> Local
  Local -->|Cloud ready| Cloud[Updated device list]
```

- The APK contains no Biz pages. A first install, new origin or cleared WebView data needs one online start; later offline starts use the Service Worker cache, which the OS may evict.
- The offline list reads the local database; `offlineDevices` returns no keys. Registration, key sync/sharing and restricted-key signing still pass key material through the trusted Bridge and need connectivity.
- Keys live in native Room (`word_database`), not in WebView storage.
- An in-place update (same applicationId, compatible signing) keeps the data; a login from the previous native app is not carried over, so users sign in again, and KeyHandoff syncs the keys stored on the device.
