package co.candyhouse.sesame.ble.os3.hub3

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import co.candyhouse.sesame.ble.CHDeviceStatus
import co.candyhouse.sesame.ble.CHDeviceUtil
import co.candyhouse.sesame.ble.CHDevices
import co.candyhouse.sesame.ble.CHadv
import co.candyhouse.sesame.ble.DeviceSegmentType
import co.candyhouse.sesame.ble.NSError
import co.candyhouse.sesame.ble.SSM3PublishPayload
import co.candyhouse.sesame.ble.SesameItemCode
import co.candyhouse.sesame.ble.SesameResultCode
import co.candyhouse.sesame.ble.isBleAvailable
import co.candyhouse.sesame.ble.os2.sesame2.CHError
import co.candyhouse.sesame.ble.os3.base.CHSesameOS3
import co.candyhouse.sesame.ble.os3.base.SesameOS3BleCipher
import co.candyhouse.sesame.ble.os3.base.SesameOS3Payload
import co.candyhouse.sesame.ble.os3.wm2.CHWifiModule2Delegate
import co.candyhouse.sesame.ble.os3.wm2.CHWifiModule2MechSettings
import co.candyhouse.sesame.ble.os3.wm2.CHWifiModule2NetWorkStatus
import co.candyhouse.sesame.utils.AesCmac
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.bytesToShort
import co.candyhouse.sesame.utils.divideArray
import co.candyhouse.sesame.utils.hexStringToByteArray
import co.candyhouse.sesame.utils.noHashtoUUID
import co.candyhouse.sesame.utils.toHexString
import kotlin.experimental.and

@Suppress("DEPRECATION")
@SuppressLint("MissingPermission")
internal class CHHub3Device : CHSesameOS3(), CHHub3, CHDeviceUtil {
    override var mechSetting: CHWifiModule2MechSettings? = CHWifiModule2MechSettings(null, null)
        set(value) {
            if (field != value) {
                field = value
            }
        }

    /** 其他功能: connector */
    override var ssm2KeysMap: MutableMap<String, String> = mutableMapOf()

    /** 設備廣播 */
    override var advertisement: CHadv? = null
        set(value) {
            field = value
            parseADV(value)
        }


    /** 指令發送 */
    override fun login(token: String?) {
        deviceStatus = CHDeviceStatus.BleLogining
        val sessionAuth: ByteArray? = if (isNeedAuthFromServer == true) {
            token?.hexStringToByteArray()
        } else {
            AesCmac(sesame2KeyData!!.secretKey.hexStringToByteArray(), 16).computeMac(mSesameToken)
        }
        cipher = SesameOS3BleCipher(sessionAuth!!, ("00" + mSesameToken.toHexString()).hexStringToByteArray())
        sendCommand(SesameOS3Payload(SesameItemCode.login.value, sessionAuth!!.sliceArray(0..3)), DeviceSegmentType.plain) { res ->
            // 登录失败就断开，等下一条广播重连。
            if (res.cmdResultCode != SesameResultCode.success.value) {
                link?.close()
                return@sendCommand
            }
            deviceStatus = CHDeviceStatus.Unlocked
        }
    }

    override fun registrationSecret(payload: ByteArray): ByteArray {
        ssm2KeysMap.clear()
        return super.registrationSecret(payload)
    }

    override fun updateFirmwareBleOnly(onResponse: CHResult<BluetoothDevice>) {
        val result: CHResult<CHEmpty> = { }
        if (!isBleAvailable(result)) {
            onResponse.invoke(Result.failure(NSError("BLE unavailable", "SesameSDK", -2)))
        } else {
            sendCommand(SesameOS3Payload(SesameItemCode.moveTo.value, byteArrayOf())) { res ->
                if (res.cmdResultCode == SesameResultCode.success.value) {
                    onResponse.invoke(Result.success(CHResultState.CHResultStateBLE(advertisement!!.device!!)))
                } else {
                    onResponse.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
                }
            }
        }
    }

    override fun removeSesame(tag: String, result: CHResult<CHEmpty>) {
        if (!isBleAvailable(result)) return
        val noDashUUID = tag?.replace("-", "")
        if (noDashUUID != null) {
            sendCommand(SesameOS3Payload(SesameItemCode.REMOVE_SESAME.value, noDashUUID.hexStringToByteArray())) { ssm2ResponsePayload ->
                if (ssm2ResponsePayload.cmdResultCode != SesameResultCode.success.value) {
                    result.invoke(Result.failure(NSError(ssm2ResponsePayload.cmdResultCode.toString(), "CBCentralManager", ssm2ResponsePayload.cmdResultCode.toInt())))
                    return@sendCommand
                }
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            }
        }
    }

    override fun scanWifiSSID(result: CHResult<CHEmpty>) {
        if (!isBleAvailable(result)) return
        sendCommand(SesameOS3Payload(SesameItemCode.HUB3_ITEM_CODE_WIFI_SSID.value, byteArrayOf())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError("WiFi scan rejected", "SesameSDK", res.cmdResultCode.toInt())))
            }
        }
    }

    override fun setWifiPassword(password: String, result: CHResult<CHEmpty>) {
        sendCommand(SesameOS3Payload(SesameItemCode.HUB3_ITEM_CODE_WIFI_PASSWORD.value, password.toByteArray())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }
    }

    override fun setWifiSSID(ssid: String, result: CHResult<CHEmpty>) {
        sendCommand(SesameOS3Payload(SesameItemCode.HUB3_UPDATE_WIFI_SSID.value, ssid.toByteArray())) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", (res.cmdResultCode).toInt())))
            }
        }
    }

    /** 指令接收 */
    override fun onGattSesamePublish(receivePayload: SSM3PublishPayload) {
        super.onGattSesamePublish(receivePayload)
        when (receivePayload.cmdItCode) {
            SesameItemCode.mechSetting.value -> {
                if (receivePayload.payload.size < 96) { // 旧的Hub3固件， 只有 60 个字节
                    mechSetting?.wifiSSID =
                        String(receivePayload.payload.copyOfRange(0, 30)).trimEnd(0.toChar(), '?'.toChar()) // 0...29 转换为字符串并去除末尾的零字符和问号字符
                    mechSetting?.wifiPassWord =
                        String(receivePayload.payload.copyOfRange(30, 60)).trimEnd(0.toChar(), '?'.toChar()) // 30...59 转换为字符串并去除末尾的零字符和问号字符
                } else { // 新的 Hub3 固件， 有96个字节
                    mechSetting?.wifiSSID =
                        String(receivePayload.payload.copyOfRange(0, 32)).trimEnd(0.toChar(), '?'.toChar()) // 0...31 转换为字符串并去除末尾的零字符和问号字符
                    mechSetting?.wifiPassWord =
                        String(receivePayload.payload.copyOfRange(32, 96)).trimEnd(0.toChar(), '?'.toChar()) // 32...95 转换为字符串并去除末尾的零字符和问号字符
                }
                (delegate as? CHWifiModule2Delegate)?.onAPSettingChanged(this, mechSetting!!)
            }

            SesameItemCode.mechStatus.value -> {
                val isAp: Boolean = (receivePayload.payload[0] and 2) > 0
                val isNet: Boolean = (receivePayload.payload[0] and 4) > 0
                val isIot: Boolean = (receivePayload.payload[0] and 8) > 0
                val isAPCheck: Boolean = (receivePayload.payload[0] and 16) > 0
                val isAPConnecting: Boolean = (receivePayload.payload[0] and 32) > 0
                val isNETConnecting: Boolean = (receivePayload.payload[0] and 64) > 0
                val isIOTConnecting: Boolean = receivePayload.payload[0] < 0
                mechStatus = CHWifiModule2NetWorkStatus(isAp, isNet, isIot, isAPConnecting, isNETConnecting, isIOTConnecting, isAPCheck)
            }

            SesameItemCode.PUB_KEY_SESAME.value -> {
                ssm2KeysMap.clear()
                val keyDatas = receivePayload.payload.divideArray(23)
                keyDatas.forEachIndexed { index, it ->
                    val lock_status = it[22].toInt()
                    if (lock_status != 0) {
                        val ss5_id = it.sliceArray(IntRange(0, 15))
                        val ssmID = ss5_id.toHexString().noHashtoUUID().toString()
                        ssm2KeysMap.put(ssmID, "$index")
                    }
                }
                (delegate as? CHHub3Delegate)?.onSSM2KeysChanged(this, ssm2KeysMap)
            }

            SesameItemCode.moveTo.value -> {
                (delegate as? CHHub3Delegate)?.onOTAProgress(this, receivePayload.payload.first())
            }

            SesameItemCode.HUB3_ITEM_CODE_SSID_FIRST.value -> (delegate as? CHHub3Delegate)?.onWifiScanStarted(this)
            SesameItemCode.HUB3_ITEM_CODE_SSID_LAST.value -> (delegate as? CHHub3Delegate)?.onWifiScanFinished(this)
            SesameItemCode.HUB3_ITEM_CODE_SSID_NOTIFY.value -> {
                val ssidRssi = bytesToShort(receivePayload.payload[0], receivePayload.payload[1])
                val ssidStr = String(receivePayload.payload.drop(2).toByteArray())
                (delegate as? CHWifiModule2Delegate)?.onScanWifiSID(this, ssidStr, ssidRssi)
            }

            else -> {}
        }
    }

    // Hub3 收到密码后自己连网，配对的锁由云端下发，这两条是 WM2 才有的指令。
    override fun connectWifi(result: CHResult<CHEmpty>) = result(Result.failure(CHError.BleInvalidAction.value))

    override fun insertSesames(sesame: CHDevices, result: CHResult<CHEmpty>) = result(Result.failure(CHError.BleInvalidAction.value))

    override fun <T> isBleAvailable(result: CHResult<T>): Boolean {
        return (this as CHDevices).isBleAvailable(result)
    }

}
