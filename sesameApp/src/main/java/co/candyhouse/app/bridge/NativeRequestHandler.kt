package co.candyhouse.app.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import co.candyhouse.app.BuildConfig
import co.candyhouse.app.SesameApp
import co.candyhouse.app.ble.BleController
import co.candyhouse.app.ble.BleFirmwareUpdate
import co.candyhouse.app.ble.BleRegistrationController
import co.candyhouse.app.ble.BotSettings
import co.candyhouse.app.ble.DeviceLocation
import co.candyhouse.app.ble.InternalTest
import co.candyhouse.app.ble.LockSettings
import co.candyhouse.app.connecteddevice.AutoUnlockGeofenceManager
import co.candyhouse.app.connecteddevice.AutoUnlockSettings
import co.candyhouse.app.connecteddevice.SesameConnectedDeviceService
import co.candyhouse.app.data.KeyHandoff
import co.candyhouse.app.data.auth.RestoreKey
import co.candyhouse.app.media.MediaSaver
import co.candyhouse.app.ui.AppAppearance
import co.candyhouse.app.ui.AppRoute
import co.candyhouse.app.ui.ExternalPage
import co.candyhouse.app.ui.SystemAuth
import co.candyhouse.app.util.AppIdentity
import co.candyhouse.app.util.toKeyJson
import co.candyhouse.sesame.utils.L
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/** Routes H5 requests to native capabilities without owning an Activity or WebView. */
class NativeRequestHandler(
    private val context: Context,
    private val ble: BleController,
    private val registration: BleRegistrationController,
    private val keyHandoff: KeyHandoff,
    private val language: () -> String,
    private val requestBle: () -> Unit,
    private val startDiscovery: () -> Unit,
    private val stopDiscovery: () -> Unit,
    private val registeredKey: () -> JSONObject?,
    private val showRoute: (AppRoute) -> Unit,
    private val pushInfo: suspend () -> JSONObject,
    private val notificationSettings: () -> Unit,
    private val openWebPage: (String) -> Unit,
    private val openExternal: (String) -> Unit,
    private val externalPage: ExternalPage? = null,
    private val openAuth: (suspend (String, String) -> JSONObject)? = null,
    private val requestLocationPermission: () -> Unit = { error("Location permission requires an Activity") },
    private val openAppSettings: () -> Unit = { error("App settings require an Activity") },
    private val locationDisclosure: (Boolean) -> Unit = {},
    private val watchNfc: (String?) -> Unit = {},
    private val haptic: (Long) -> Unit = {},
    private val setAppearance: (AppAppearance) -> Unit = {},
    private val uiReady: () -> Unit = {},
    requestPermission: suspend (String) -> Boolean = { false }
) {
    private val media = MediaSaver(context, requestPermission)

    suspend fun handle(json: JSONObject, respond: (Boolean, Any?, String?) -> Unit) {
        fun reply(ok: Boolean, data: Any? = null, error: String? = null) = respond(ok, data, error)
        runCatching {
            when (json.optString("action")) {
                "home.uiReady" -> {
                    uiReady(); reply(true)
                }

                "home.ready" -> {
                    ble.snapshot(); reply(true)
                }

                "home.currentLocation" -> reply(true, DeviceLocation.current(context))

                "home.appVersion" -> reply(
                    true,
                    JSONObject().put("versionName", BuildConfig.VERSION_NAME).put("versionCode", BuildConfig.VERSION_CODE).put(
                        "display",
                        "${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})-${BuildConfig.GIT_HASH}-${BuildConfig.BUILD_TYPE}-${Build.MODEL}:${Build.VERSION.SDK_INT}"
                    )
                )

                "home.session" -> {
                    keyHandoff.initialize()
                    reply(
                        true, JSONObject().put("language", language())
                            .put("guestIdentityId", AppIdentity.get(context))
                            .put("capabilities", JSONArray(CAPABILITIES).apply {
                                if (RestoreKey.supported(context)) put("restoreKey")
                                if (openAuth != null) put("systemAuth")
                                if (externalPage != null) put("shopAuth")
                            })
                    )
                }

                "home.retireSession" -> {
                    externalPage?.closeShop()
                    if (openAuth != null) SystemAuth.cancel()
                    keyHandoff.clearSavedScope()
                    // Drain the previous account's BLE list before acknowledging the switch.
                    ble.accept(JSONArray(), null).join()
                    reply(true)
                }

                "home.devices" -> {
                    ble.accept(json.getJSONArray("devices"), json.optString("historyTag"), json.optString("historyName"))
                    if (json.getJSONArray("devices").length() > 0) requestBle()
                    reply(true)
                }

                "home.offlineDevices" -> {
                    ble.restoreSaved()
                    requestBle()
                    reply(true, JSONObject().put("devices", keyHandoff.offlineDevices()).put("language", language()))
                    ble.snapshot()
                }

                "home.localKeys" -> reply(true, JSONArray().apply {
                    keyHandoff.pending().forEach { put(it.toKeyJson().put("deviceName", keyHandoff.name(it)).put("keyLevel", keyHandoff.level(it))) }
                })

                "home.deviceKey" -> reply(true, keyHandoff.key(json.getString("deviceUUID")).toKeyJson())

                "home.keysUploaded" -> {
                    keyHandoff.acknowledge(json.getString("deviceUUID")); reply(true)
                }

                "home.command", "home.scripts" -> ble.handle(json.getString("action"), json) { ok, error -> reply(ok, error = error) }
                "home.firmwareTrace" -> {
                    val transport = json.optString("transport")
                    val phase = json.optString("phase")
                    if (transport in setOf("ble", "gateway") && phase in setOf("start", "progress", "completed", "failed", "version")) {
                        L.d("SesameFirmware", "transport=$transport phase=$phase progress=${json.optInt("progress", -1)}")
                    }
                    reply(true)
                }

                "home.firmwareStatus" -> reply(true, BleFirmwareUpdate.snapshot())
                "home.firmwareStart" -> reply(
                    true,
                    BleFirmwareUpdate.start(context, requireNotNull(ble.device(json.getString("deviceUUID"))), json.getString("url"), ble::reconnect)
                )

                "home.firmwareInfo" -> reply(
                    true,
                    JSONObject().put("productType", requireNotNull(ble.device(json.getString("deviceUUID"))).productModel.productType())
                        .put("firmwareDir", InternalTest.firmwareDir(context))
                )

                "home.devicePreferences" -> {
                    val app = context.applicationContext as SesameApp
                    val id = json.getString("deviceUUID")
                    require(ble.device(id) != null)
                    when (json.optString("operation")) {
                        "widget" -> app.devicePreferences.setEnabled("wid", id, json.getBoolean("value"))
                        "clearNfc" -> app.devicePreferences.setNfc(id, null)
                        "watchNfc" -> watchNfc(id)
                        "stopNfc" -> watchNfc(null)
                    }
                    SesameConnectedDeviceService.sync(context)
                    reply(true, app.devicePreferences.snapshot(id))
                }

                "home.autoUnlock" -> reply(true, AutoUnlockSettings.handle(context, json, requestLocationPermission, openAppSettings))
                "home.locationDisclosure" -> {
                    locationDisclosure(json.getBoolean("accepted"))
                    reply(true)
                }

                "home.haptic" -> {
                    haptic(json.optLong("duration", 0).coerceIn(0, 100)); reply(true)
                }

                "home.setAppearance" -> {
                    setAppearance(AppAppearance.from(json))
                    reply(true)
                }

                "home.dropDevice" -> {
                    val app = context.applicationContext as SesameApp
                    val id = json.getString("deviceUUID")
                    ble.drop(id); keyHandoff.acknowledge(id); app.devicePreferences.clear(id)
                    AutoUnlockGeofenceManager.sync(context)
                    SesameConnectedDeviceService.sync(context)
                    reply(true)
                }

                "home.peripheralSettings" -> reply(true, ble.peripheralSettings.handle(json))
                "home.hubSettings" -> reply(true, ble.hubSettings.handle(json))
                "home.botSettings" -> reply(true, BotSettings.handle(ble, json))
                "home.lockSettings" -> reply(true, LockSettings.handle(ble, json))
                "home.scanStart" -> {
                    registration.removedDevices =
                        json.optJSONArray("removedDevices")?.let { list -> (0 until list.length()).map { list.getString(it).uppercase() }.toSet() } ?: emptySet()
                    startDiscovery(); reply(true)
                }

                "home.scanStop" -> {
                    stopDiscovery(); reply(true)
                }

                "home.register" -> {
                    val network = context.getSystemService(ConnectivityManager::class.java)
                    if (network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) {
                        reply(false, error = "Registration requires network")
                    } else registration.register(json.getString("deviceUUID")) { ok, error ->
                        if (ok) ble.peripheralSettings.registered(json.getString("deviceUUID"))
                        reply(ok, registeredKey(), error)
                    }
                }

                "home.internalTest" -> InternalTest.handle(context, ble, json, ::reply)

                "home.route" -> {
                    showRoute(AppRoute.from(json)); reply(true)
                }

                "home.pushInfo" -> reply(true, pushInfo())
                "home.notificationSettings" -> {
                    notificationSettings(); reply(true)
                }

                "home.auth.open" -> reply(true, checkNotNull(openAuth)(json.get("url") as String, json.get("state") as String))

                "home.auth.cancel" -> {
                    checkNotNull(openAuth)
                    reply(true, JSONObject().put("cancelled", SystemAuth.cancel(json.get("state") as String)))
                }

                "home.shop.open" -> checkNotNull(externalPage).openShop(json.get("store") as String, json.get("visit") as String) { id, error ->
                    if (id != null) reply(true, JSONObject().put("id", id)) else reply(false, error = error)
                }

                "home.shop.exchange" -> {
                    val opened = checkNotNull(externalPage).exchange(
                        json.get("store") as String, json.get("visit") as String, json.get("id") as String, json.get("path") as String,
                        if (json.has("handoff")) json.get("handoff") as String else null
                    )
                    if (opened) reply(true, JSONObject().put("opened", true)) else reply(false, error = "shop_cancelled")
                }

                "home.shop.cancel" -> {
                    val cancelled = checkNotNull(externalPage).closeShop(json.get("visit") as String)
                    reply(true, JSONObject().put("cancelled", cancelled))
                }

                "home.openWebPage" -> {
                    openWebPage(json.getString("url")); reply(true)
                }

                "home.external" -> {
                    openExternal(json.getString("url")); reply(true)
                }

                "home.saveMedia" -> reply(true, media.handle(json))

                "home.restoreKey" -> reply(true, RestoreKey.handle(context, json))

                else -> reply(false, error = "This native capability is not available in this version")
            }
        }.onFailure {
            if (it is CancellationException) throw it
            reply(false, null, if (it is MediaSaver.PermissionDenied || it is RestoreKey.Failure || it is SystemAuth.Failure) it.message else "Native request failed; retry when connected")
        }
    }

    private companion object {
        // Biz assumes nfc + widget when this list is absent; keep them when adding new entries.
        val CAPABILITIES = listOf("nfc", "widget")
    }
}
