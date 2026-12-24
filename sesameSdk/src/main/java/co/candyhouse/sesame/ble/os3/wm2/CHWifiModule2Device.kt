package co.candyhouse.sesame.ble.os3.wm2

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import co.candyhouse.sesame.ble.BleLink
import co.candyhouse.sesame.ble.CHBleSupport
import co.candyhouse.sesame.ble.CHDevice
import co.candyhouse.sesame.ble.CHDeviceLoginStatus
import co.candyhouse.sesame.ble.CHDeviceStatus
import co.candyhouse.sesame.ble.CHDeviceUtil
import co.candyhouse.sesame.ble.CHDevices
import co.candyhouse.sesame.ble.CHProductModel
import co.candyhouse.sesame.ble.CHSesameLock
import co.candyhouse.sesame.ble.CHadv
import co.candyhouse.sesame.ble.DeviceSegmentType
import co.candyhouse.sesame.ble.NSError
import co.candyhouse.sesame.ble.SSM3PublishPayload
import co.candyhouse.sesame.ble.SesameResultCode
import co.candyhouse.sesame.ble.os2.sesame2.CHError
import co.candyhouse.sesame.ble.os3.base.CHSesameOS3
import co.candyhouse.sesame.ble.os3.base.SesameOS3BleCipher
import co.candyhouse.sesame.ble.os3.base.SesameOS3Payload
import co.candyhouse.sesame.utils.AesCmac
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.EccKey
import co.candyhouse.sesame.utils.L
import co.candyhouse.sesame.utils.base64Encode
import co.candyhouse.sesame.utils.base64decodeHex
import co.candyhouse.sesame.utils.bytesToShort
import co.candyhouse.sesame.utils.divideArray
import co.candyhouse.sesame.utils.hexStringToByteArray
import co.candyhouse.sesame.utils.noHashtoUUID
import co.candyhouse.sesame.utils.toHexString
import java.util.Locale
import java.util.Locale.getDefault
import java.util.UUID
import kotlin.experimental.and

@SuppressLint("MissingPermission")
internal class CHWifiModule2Device : CHSesameOS3(), CHWifiModule2, CHDeviceUtil {
    override var ssm2KeysMap: MutableMap<String, String> = mutableMapOf()

    override var mechSetting: CHWifiModule2MechSettings? = CHWifiModule2MechSettings(null, null)
        set(value) {
            if (field != value) {
                field = value
            }
        }


    override var advertisement: CHadv? = null
        set(value) {

            field = value
            if (value == null) {
                deviceStatus = CHDeviceStatus.NoBleSignal
                return
            }
            rssi = advertisement!!.rssi
            deviceId = advertisement!!.deviceID

            isRegistered = advertisement?.isRegistered == true

            if (deviceStatus == CHDeviceStatus.NoBleSignal || deviceStatus == CHDeviceStatus.Busy) {
                if (advertisement?.isConnectable == true) {
                    deviceStatus = CHDeviceStatus.ReceivedAdV
                } else {
                    deviceStatus = CHDeviceStatus.Busy
                }
            }


        }

    override val linkSpec = BleLink.Spec(Wm2Chars.uuidService01, Wm2Chars.writeChar, Wm2Chars.receiveChr)

    // 固件设 SSID 找不到热点时回包的指令码是设密码，只能按发送顺序对应回包。
    override val serialCommands get() = true

    override fun onGattSesamePublish(receivePayload: SSM3PublishPayload) = onGattWM2Publish(receivePayload)

    override fun register(result: CHResult<CHEmpty>) {
        if (isRegistered) {
            result.invoke(Result.failure(CHError.BleInvalidAction.value))
            return
        }
        if (deviceStatus != CHDeviceStatus.ReadyToRegister) {
            result.invoke(Result.failure(CHError.BleInvalidAction.value))
            return
        }
        deviceStatus = CHDeviceStatus.Registering

        sendCommand(
            SesameOS3Payload(WM2ActionCode.REGISTER_WM2.value, EccKey.getPubK().hexStringToByteArray()),
            DeviceSegmentType.plain
        ) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                isRegistered = true
                deviceStatus = CHDeviceStatus.WaitApConnect
                val ecdhSecret_pre16 = EccKey.ecdh(res.payload.sliceArray(0..63)).sliceArray(0..15)
                val wm2Key = ecdhSecret_pre16.toHexString()

                val candyDevice = CHDevice(deviceId.toString(), CHProductModel.WM2.deviceModel(), null, "", wm2Key, "")
                sesame2KeyData = candyDevice

                cipher = SesameOS3BleCipher(ecdhSecret_pre16, mSesameToken!!)

                CHBleSupport.keys.insert(candyDevice) {
                    result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
                }
            } else {
                failRegistration(CHError.BleInvalidAction.value, result)
            }
        }
    }

    override fun login(token: String?) {
        deviceStatus = CHDeviceStatus.BleLogining
        val loginTag = AesCmac(sesame2KeyData!!.secretKey.hexStringToByteArray(), 16).computeMac(mSesameToken)
        cipher = SesameOS3BleCipher(sesame2KeyData!!.secretKey.hexStringToByteArray(), mSesameToken)
        sendCommand(SesameOS3Payload(WM2ActionCode.LOGIN_WM2.value, loginTag), DeviceSegmentType.plain) { res ->
            // 登录失败就断开，等下一条广播重连。
            if (res.cmdResultCode != SesameResultCode.success.value) link?.close()
        }
    }

    override fun scanWifiSSID(result: CHResult<CHEmpty>) {
        sendCommand(SesameOS3Payload(WM2ActionCode.SCAN_WIFI_SSID.value, byteArrayOf())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))

            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", (res.cmdResultCode).toInt())))
            }
        }
    }

    override fun setWifiSSID(ssid: String, result: CHResult<CHEmpty>) {
        sendCommand(SesameOS3Payload(WM2ActionCode.UPDATE_WIFI_SSID.value, ssid.toByteArray())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", (res.cmdResultCode).toInt())))
            }
        }
    }


    override fun setWifiPassword(password: String, result: CHResult<CHEmpty>) {
        sendCommand(SesameOS3Payload(WM2ActionCode.UPDATE_WIFI_PASSWORD.value, password.toByteArray())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }
    }

    override fun connectWifi(result: CHResult<CHEmpty>) {
        val company = CHBleSupport.gatewayTenantId.replace(":", "").replace("-", "")
        val verification = company + ":" + deviceId.toString().uppercase().split('-').last()
        L.d("wm2", "verification: $verification")
        sendCommand(SesameOS3Payload(WM2ActionCode.CONNECT_WIFI.value, verification.toByteArray())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(CHError.NotfoundError.value))
            }
        }
    }

    override fun insertSesames(sesame: CHDevices, result: CHResult<CHEmpty>) {

        if (!(sesame is CHSesameLock)) {
            result.invoke(Result.failure(CHError.BleInvalidAction.value))
            return
        }
        val ssm = sesame as CHDeviceUtil
        val noHashUUID = ssm.sesame2KeyData!!.deviceUUID.replace("-", "")
        val b64k = noHashUUID.hexStringToByteArray().base64Encode().replace("=", "")
        val ssmIRData = b64k.toByteArray()

        val ssmPKData = if ((ssm.sesame2KeyData!!.deviceModel == "sesame_5")
            || (ssm.sesame2KeyData!!.deviceModel == "sesame_5_pro")
            || (ssm.sesame2KeyData!!.deviceModel == "sesame_5_us")

            || (ssm.sesame2KeyData!!.deviceModel == "bike_2")
        ) {
            "41B6D190EBBC1E9FA49E62710D80092784E998649FCA150419D2C70C6573BCA4666481EA47FDD755BB0761AB95EF95C9BD24016D54B14606EB5835541E45F27E".hexStringToByteArray()
        } else {
            ssm.sesame2KeyData!!.sesame2PublicKey.hexStringToByteArray()
        }


        val ssmSecKa = ssm.sesame2KeyData!!.secretKey.hexStringToByteArray()
        val ssmUUid = ssm.sesame2KeyData!!.deviceUUID.uppercase(Locale.getDefault()).toByteArray()
        val allKey = ssmIRData + ssmPKData + ssmSecKa + ssmUUid

        sendCommand(SesameOS3Payload(WM2ActionCode.ADD_SESAME.value, allKey)) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }

    }

    override fun removeSesame(sesameKeyTag: String, result: CHResult<CHEmpty>) {
        sendCommand(SesameOS3Payload(WM2ActionCode.DELETE_SESAME.value, sesameKeyTag.uppercase(getDefault()).toByteArray())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }
    }


    override fun getVersionTag(result: CHResult<String>) {
        if (deviceStatus.value == CHDeviceLoginStatus.unlogined) {
            result.invoke(Result.failure(CHError.SesameUnlogin.value))
            return
        }
        sendCommand(SesameOS3Payload(WM2ActionCode.VERSION_TAG.value, byteArrayOf())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                val versionTag = String(res.payload)
                result.invoke(Result.success(CHResultState.CHResultStateBLE(versionTag)))
                CHBleSupport.backend.updateDeviceFirmwareVersion(deviceId.toString().uppercase(), versionTag) {}
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }

    }

    override fun updateFirmware(onResponse: CHResult<BluetoothDevice>) {
        sendCommand(SesameOS3Payload(WM2ActionCode.OPEN_OTA_SERVER.value, byteArrayOf())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                onResponse.invoke(Result.success(CHResultState.CHResultStateBLE(advertisement!!.device!!)))
            } else {
                onResponse.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }
    }


    private fun onGattWM2Publish(receivePayload: SSM3PublishPayload) {


        if (receivePayload.cmdItCode == WM2ActionCode.OPEN_OTA_SERVER.value) {
            (delegate as? CHWifiModule2Delegate)?.onOTAProgress(this, receivePayload.payload.first())
        }
        if (receivePayload.cmdItCode == WM2ActionCode.SESAME_KEYS.value) {
            ssm2KeysMap.clear()

            val keyDatas = receivePayload.payload.divideArray(23)
            keyDatas.forEach {
                val ss2_ir_22 = it.sliceArray(IntRange(0, 21))
                val lock_status =
                    it[22]
                try {
                    val ssmID = (String(ss2_ir_22) + "==").base64decodeHex().noHashtoUUID()
                    ssm2KeysMap.put(ssmID.toString(), lock_status.toString())
                } catch (e: Exception) {
                    L.e("CHWifiModule2Device", "bad key entry", e)
                }
            }
            (delegate as? CHWifiModule2Delegate)?.onSSM2KeysChanged(this, ssm2KeysMap)

        }
        if (receivePayload.cmdItCode == WM2ActionCode.SCAN_WIFI_SSID.value) {
            val ssidRssi = bytesToShort(receivePayload.payload[0], receivePayload.payload[1])
            val ssidStr = String(receivePayload.payload.drop(2).toByteArray())
            (delegate as? CHWifiModule2Delegate)?.onScanWifiSID(this, ssidStr, ssidRssi)
        }
        if (receivePayload.cmdItCode == WM2ActionCode.UPDATE_WIFI_SSID.value) {
            val ssidStr = String(receivePayload.payload)
            mechSetting?.wifiSSID = ssidStr
            (delegate as? CHWifiModule2Delegate)?.onAPSettingChanged(this, mechSetting!!)
        }
        if (receivePayload.cmdItCode == WM2ActionCode.UPDATE_WIFI_PASSWORD.value) {
            val passStr = String(receivePayload.payload)
            mechSetting?.wifiPassWord = passStr
            (delegate as? CHWifiModule2Delegate)?.onAPSettingChanged(this, mechSetting!!)
        }

        if (receivePayload.cmdItCode == WM2ActionCode.NETWORK_STATUS.value) {
            val isAp: Boolean = (receivePayload.payload[0] and 2) > 0
            val isNet: Boolean = (receivePayload.payload[0] and 4) > 0
            val isIot: Boolean = (receivePayload.payload[0] and 8) > 0
            val isAPCheck: Boolean = (receivePayload.payload[0] and 16) > 0
            val isAPConnecting: Boolean = (receivePayload.payload[0] and 32) > 0
            val isNETConnecting: Boolean = (receivePayload.payload[0] and 64) > 0
            val isIOTConnecting: Boolean = receivePayload.payload[0] < 0
            mechStatus = CHWifiModule2NetWorkStatus(isAp, isNet, isIot, isAPConnecting, isNETConnecting, isIOTConnecting, isAPCheck)

            if (isRegistered) {
                if (isAPCheck) {
                    deviceStatus = if (isIot) CHDeviceStatus.IotConnected else CHDeviceStatus.IotDisconnected
                } else {
                    deviceStatus = CHDeviceStatus.WaitApConnect
                }
            }
        }
        if (receivePayload.cmdItCode == WM2ActionCode.INITIAL.value) {
            mSesameToken = receivePayload.payload
            if (isRegistered) {
                login()
            } else {
                deviceStatus = CHDeviceStatus.ReadyToRegister
            }
        }
    }

}

internal object Wm2Chars {
    val uuidService01 = UUID.fromString("1b7e8251-2877-41c3-b46e-cf057c562524")
    val writeChar = UUID.fromString("aca0ef7c-eeaa-48ad-9508-19a6cef6b356")
    val receiveChr = UUID.fromString("8ac32d3f-5cb9-4d44-bec2-ee689169f626")
}

internal enum class WM2ActionCode(val value: UByte) {
    CODE_NON(0U), REGISTER_WM2(1U), LOGIN_WM2(2U), UPDATE_WIFI_SSID(3U), UPDATE_WIFI_PASSWORD(4U), CONNECT_WIFI(5U), NETWORK_STATUS(6U), DELETE_SESAME(7U), ADD_SESAME(8U), INITIAL(
        13U
    ),
    CCCD(14U), SESAME_KEYS(16U), RESET_WM2(18U), SCAN_WIFI_SSID(19U), OPEN_OTA_SERVER(126U), VERSION_TAG(127U), ;
}
