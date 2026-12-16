![Sesame SDK](https://raw.githubusercontent.com/CANDY-HOUSE/.github/refs/heads/main/profile/images/SesameSDK.png)

# SesameOS3 Android

日本語 | [简体中文](README_zh-CN.md) | [English](README_en.md)

Android Web App のホストと Kotlin 製 Sesame SDK を収録したオープンソースプロジェクトです。画面・アカウント・クラウド業務は [Biz3](https://github.com/CANDY-HOUSE/biz.candyhouse.co)、WebView・Bluetooth・OS 機能は Android が担当します（iOS Web App と同じ構成）。

**Biz は業務ロジック、Android はネイティブ機能、Bridge は通信を担当します。**

```mermaid
flowchart LR
  Biz[Biz3 React UI / Business] <-->|MessagePort| App[sesameApp Android]
  App --> SDK[sesameSdk BLE]
  SDK <--> Device[SESAME]
  App --> DB[(Room keys)]
  Biz <-->|WebSocket| AWS[Cloud services]
```

App の実行には [Biz](https://github.com/CANDY-HOUSE/biz.candyhouse.co) が必要です（App は起動時にこのページを読み込みます）。

## SDK の導入

`sesameSdk` を Android アプリに組み込むことで、BLE スキャン・接続・登録・デバイス操作・状態通知を利用できます。Biz や Web App の導入は不要です。画面、アカウント、バックエンド、保存方式は導入側で選択します。

ソースのビルドには Android Studio とリポジトリの Gradle wrapper を使用します。`gradle/gradle-daemon-jvm.properties` は Gradle daemon に JDK 21 を指定し、両モジュールの Java ソースとバイトコードの互換レベルは 17 です。compileSdk は 36、アプリの targetSdk は 36、minSdk は 24 です。

### 1. 依存関係の追加

```kotlin
dependencies {
    implementation(project(":sesameSdk"))
}
```

JitPack を利用する場合は `settings.gradle.kts` にリポジトリを追加します。

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

続いてアプリの `build.gradle.kts` に SDK の依存関係を追加します。

```kotlin
dependencies {
    implementation("com.github.CANDY-HOUSE:SesameSDK_Android_with_DemoApp:<version>")
}
```

`<version>` を使用するリリースタグに置き換えてください。バージョンとモジュール座標は [JitPack ページ](https://jitpack.io/#CANDY-HOUSE/SesameSDK_Android_with_DemoApp) の公開成果物を参照してください。タグ一覧は [Releases](https://github.com/CANDY-HOUSE/SesameSDK_Android_with_DemoApp/releases) にあります。

### 2. 権限

SDK の Manifest に Bluetooth 権限を宣言しています。現在の `CHBleManager.enableScan` は対応するすべての Android バージョンで `ACCESS_FINE_LOCATION` を確認するため、ホスト側で宣言・取得してください。Android 12（API 31）以降は `BLUETOOTH_SCAN` と `BLUETOOTH_CONNECT` も必要です。これは現在の SDK 実装の要件であり、位置情報権限は旧 Android だけの要件ではありません。権限取得と Bluetooth 有効化の後にスキャンを開始します。

### 3. 初期化

Application で `CHBleSupport` と `CHBleManager` を初期化します。`backend` は登録・制限付き鍵の署名・デバイス情報通知を提供する `CHBleHost`、`keyStore` は鍵の保存と削除を担当する `CHKeyPersistence` の実装です。`gatewayTenantId` はゲートウェイ用のテナント識別子です。SDK はバックエンドの提供元、通信方式、DB を指定しません。インターフェースは [CHBleSupport.kt](sesameSdk/src/main/java/co/candyhouse/sesame/ble/CHBleSupport.kt) を参照してください。

```kotlin
CHBleSupport.initialize(backend, keyStore, gatewayTenantId)
CHBleManager(applicationContext)
```

SDK 自体はクラウドに接続しません。バックエンドが関わる処理はすべて `CHBleHost` を通じてアプリに任されます。SesameApp の `BleBackend` はこれらを Bridge 経由で Biz に渡していますが、これは本アプリの実装であり、SDK の要件ではありません。Bluetooth だけで OS3 デバイスを使う場合、サーバーは不要で、次のように実装できます。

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

| メソッド | 用途 | バックエンドがない場合 |
| --- | --- | --- |
| `isNetworkAvailable` | 制限付き鍵でのログインや履歴アップロードの前に、ネットワークが使えるかを判定します | `true` を返す |
| `registerOs3` | OS3 デバイスの登録前にバックエンドへ通知し、成功が返ってから登録を続けます。鍵はアプリとデバイスの間でローカルに決まり、バックエンドの応答内容には依存しません | 成功を返す |
| `signGuestKey` | 制限付き鍵でログインするときに呼ばれます（SDK は `secretKey` に `000000` を含む鍵を制限付き鍵として扱います）。バックエンドはデバイスの本来の鍵で `token` の AES-CMAC を計算し、16 進文字列で返します | 失敗を返す |
| `shouldUploadHistory`、`postOS3History` | 前者が `true` を返すと、読み出した履歴が `postOS3History` に渡されます。成功が返ってから SDK がデバイス上のその履歴を削除します | `shouldUploadHistory` で `false` を返す |
| `postBatteryData` | デバイスが電池データを通知したときに呼ばれます。`mapOf("batteryPercentage" to パーセント値)` を返すと、SDK がデバイスの `batteryPercentage` に反映します | 失敗を返す |
| `updateDeviceFirmwareVersion` | ファームウェアのバージョンを読み取った後に報告します | 成功を返す |
| `registerOs2`、`postSS2History` | OS2 デバイスの登録（サーバーの署名が必要）と履歴アップロードです（OS2 は既知の不具合の修正のみで、新機能は追加しません） | 登録は失敗を返す |

### 4. スキャン・接続・登録

検出コールバックで未登録デバイスを表示します。ユーザーが選んだデバイスに接続し、`ReadyToRegister` になってから登録します。生成された鍵は `CHKeyPersistence` で保存します。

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

### 5. 鍵の復元と BLE 操作

独自ストレージから `CHDevice`（下記の `savedKey`）を読み、`restoreDevice` で復元します。接続・機械状態の通知を受ける `CHDeviceStatusDelegate`（下記の `statusDelegate`）を設定してください。スキャンを継続し、BLE 認証完了後に操作コマンドを送信します。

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

機種に対応するインターフェースを使用します。対応する鍵は `CHSesame5`、その他は Bike・Bot・Biometric・Hub の各インターフェースを利用します。完全な鍵ではオフライン BLE 操作が可能です。制限付き鍵の認証には署名サービスが必要です。スキャン不要時は `CHBleManager.disableScan` を呼び出します。

## プロジェクト構成

| モジュール / パス | 役割 |
| --- | --- |
| `sesameApp` | Android アプリ：WebView ホスト、BLE ブリッジ、OS 機能 |
| `sesameSdk` | 独立 BLE SDK：スキャン・接続・登録・操作・状態通知 |
| `sesameSdk/src/main/java/co/candyhouse/sesame/ble` | 公開デバイスインターフェース、製品モデル、BLE 管理 |
| `sesameSdk/src/main/java/co/candyhouse/sesame/ble/os3` | Sesame OS3 プロトコルとデバイス実装 |
| `sesameApp/src/main/java/co/candyhouse/app/data` | アプリ側の鍵永続化 |
| `app.properties` | アプリ共通設定と Web App 環境 URL |

## OS3 デバイス構成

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

### メンテナンス対象製品

対応範囲は `CHProductModel` を基準とし、実際の Device 実装ごとに分類しています。

| Device 実装 | 製品 |
| --- | --- |
| `CHSesame5Device` | Sesame 5、Sesame 5 Pro、Sesame 5 US、Sesame 6、Sesame 6 Pro、Sesame 6 Pro SlidingDoor、Sesame miwa、BLE Connector 1 |
| `CHSesameBike2Device` | Sesame Bike 2 |
| `CHSesameBike3Device` | Sesame Bike 3（指紋機能を組み合わせ） |
| `CHSesameBot2Device` | Sesame Bot 2、Sesame Bot 3 |
| `CHSesameBiometricDeviceImpl` | Open Sensor 1/2、Remote、Remote Nano、Sesame Touch 1/1 Pro/2/2 Pro、Sesame Face 1/1 Pro/1 AI/1 Pro AI/2/2 Pro/2 AI/2 Pro AI/3 |
| `CHHub3Device` | Hub 3、Hub 3 Pro |

> 既知の不具合の修正のみ・新機能の追加なし：Sesame 3（`SS2`）、WiFi Module 2（`WM2`）、Sesame Bot 1、Sesame Bike 1、Sesame 4（`SS4`）。これらの旧モデルは `CHProductModel` と各実装に残っています。上記の OS3 製品表には含めていません。

### 生体認証 Capability

`CHSesameBiometricDeviceImpl` は製品 Profile に応じて機能を組み合わせます。

| 製品シリーズ | 機能 |
| --- | --- |
| Touch | カード、指紋 |
| Touch Pro | カード、指紋、暗証番号 |
| Face | カード、指紋、手のひら、顔認証 |
| Face Pro | カード、指紋、暗証番号、手のひら、顔認証 |
| Face AI | 手のひら、顔認証 |
| Face Pro AI | 暗証番号、手のひら、顔認証 |

関連 API：`CHCardCapable`、`CHPassCodeCapable`、`CHFingerPrintCapable`、`CHPalmCapable`、`CHFaceCapable`、`CHRemoteNanoCapable`。

## 内部開発

プロジェクト共通設定は `app.properties` に保持し、ルートの `build.gradle.kts` で読み込み、プライベートリポジトリで管理します。`local.properties` は `sdk.dir` など開発者のローカル設定専用とし、Git にコミットしません。Firebase 設定は `sesameApp/google-services.json` で、自分のプロジェクトの設定を使用します。公開リポジトリにあるこの 2 つのファイルは公開用のファイルで、そのままビルドできます。実際に使用する際は自分の値に置き換えます。Debug のパッケージ名は `co.candyhouse.sesame2.debug`、表示名は「Sesame Debug」で、正式版と同じ端末に共存できるため、このファイルには両方のパッケージ名を登録します。2 つの APP は端末からデバイスへの Bluetooth 接続を共有するので、Bluetooth を確認する前にもう一方を停止します（例：`adb shell am force-stop co.candyhouse.sesame2`）。

```properties
candyhouse.sesame.web.dev=http://localhost:3000
candyhouse.sesame.web.prod=https://biz.candyhouse.co
candyhouse.sesame.gatewayTenantId=<YOUR_GATEWAY_TENANT_ID>
```

Debug のページ URL は `candyhouse.sesame.web.dev`、Release/CI は `candyhouse.sesame.web.prod` で指定します。Android のブランチ名とは独立して、Biz のステージング環境または本番環境を選択できます。Biz のステージングブランチは個別に配信でき、本番 URL は `https://biz.candyhouse.co` です。APP のページ URL を変更した場合は Android を再ビルドします。

Biz を変更しない場合は、`candyhouse.sesame.web.dev` を `https://biz.candyhouse.co` にすると本番の Biz を読み込むため、Biz の起動と `adb reverse` は不要です。

Biz も変更する場合は、`git clone https://github.com/CANDY-HOUSE/biz.candyhouse.co.git Biz3` で本リポジトリと同じ階層に clone し、親ディレクトリから、それぞれ別のターミナルで実行します。Biz の開発サーバーは起動したままにします。

```bash
# Terminal 1: Biz3
cd Biz3
nvm use
yarn install --frozen-lockfile
yarn dev
```

```bash
# Terminal 2: Android
cd <このリポジトリ>
adb reverse tcp:3000 tcp:3000
./gradlew :sesameApp:assembleDebug
```

## 役割分担

Biz は業務ルール・状態管理・画面操作・クラウド要求を実装します。Android は WebView・BLE・権限・永続化・OS 機能を提供します。Bridge は信頼元の検証と要求・応答・イベントの通信を担当し、業務ロジックを持ちません。

ブラウザの Android App Links とアプリ内ストアは `https://biz.candyhouse.co/assistant#<code>` を共用します。Android は 64 桁の小文字の 16 進コードだけを受け付け、Biz の準備ができたら `navigate` でパスとフラグメントを一度だけ渡します。会話の復元と権限確認は Biz が行います。ブラウザから開くには、Biz の `/.well-known/assetlinks.json` に正式版のパッケージ名と Google Play のアプリ署名証明書の SHA-256 を登録します。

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

バックグラウンド WebView も Biz のクラウド接続を利用し、NFC・通知・自動解錠・ファームウェア転送は各ネイティブ機能が担当します。ヘッダー・メニュー・QR スキャン画面・内部テストは Biz が描画し、Android はカメラと写真選択の権限のみを提供します。

## 起動とオフライン

```mermaid
flowchart LR
  Start[Cold start] --> Page{Network HTML available?}
  Page -->|Yes| Online[Latest Biz page]
  Page -->|No| Cache[Previously cached page]
  Online --> Local[Local device list / BLE]
  Cache --> Local
  Local -->|Cloud ready| Cloud[Updated device list]
```

- APK に Biz の画面は同梱しません。初回インストール・ドメイン変更・WebView データ削除後は一度オンラインで起動が必要で、以降のオフライン時は Service Worker のキャッシュを使います（OS により削除される場合があります）。
- オフライン一覧はローカル DB から取得し、`offlineDevices` は鍵を返しません。登録・鍵の同期／共有・制限付き鍵の署名では信頼された Bridge 経由で鍵情報を渡し、通信が必要です。
- 鍵はネイティブの Room（`word_database`）に保存し、WebView ストレージには置きません。
- 上書き更新（同じ applicationId・互換署名）ではデータを引き継ぎます。旧ネイティブ版のログインは引き継がれず再ログインが必要で、端末内の鍵は KeyHandoff が同期します。
