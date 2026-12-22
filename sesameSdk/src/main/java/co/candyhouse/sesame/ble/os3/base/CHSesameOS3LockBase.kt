package co.candyhouse.sesame.ble.os3.base

import android.annotation.SuppressLint
import co.candyhouse.sesame.ble.CHBleSupport
import co.candyhouse.sesame.ble.CHDeviceLoginStatus
import co.candyhouse.sesame.ble.CHDeviceStatus
import co.candyhouse.sesame.ble.CHDeviceUtil
import co.candyhouse.sesame.ble.CHSesameOS3Lock
import co.candyhouse.sesame.ble.CHadv
import co.candyhouse.sesame.ble.DeviceSegmentType
import co.candyhouse.sesame.ble.NSError
import co.candyhouse.sesame.ble.SSM3PublishPayload
import co.candyhouse.sesame.ble.SSM3ResponsePayload
import co.candyhouse.sesame.ble.SesameItemCode
import co.candyhouse.sesame.ble.SesameResultCode
import co.candyhouse.sesame.ble.isBleAvailable
import co.candyhouse.sesame.ble.os3.bike2.CHSesameBike2MechStatus
import co.candyhouse.sesame.ble.os3.sesame5.CHSesame5MechStatus
import co.candyhouse.sesame.utils.AesCmac
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.L
import co.candyhouse.sesame.utils.bytesToShort
import co.candyhouse.sesame.utils.hexStringToByteArray
import co.candyhouse.sesame.utils.isInternetAvailable
import co.candyhouse.sesame.utils.toBigLong
import co.candyhouse.sesame.utils.toReverseBytes
import co.candyhouse.sesame.utils.toUInt32ByteArray
import kotlin.math.abs

/**
 * 锁类公共基类
 *
 * @author frey on 2026/3/30
 */
@SuppressLint("MissingPermission")
internal abstract class CHSesameOS3LockBase : CHSesameOS3(), CHSesameOS3Lock, CHDeviceUtil {

    override var advertisement: CHadv? = null
        set(value) {
            field = value
            parseADV(value)
            value?.let {
                isHistory = it.adv_tag_b1
            }
        }

    protected var isHistory: Boolean = false
        set(value) {
            if (deviceStatus.value == CHDeviceLoginStatus.logined) {
                field = value
                if (field) {
                    readHistoryCommand()
                }
            } else {
                field = value
            }
        }

    override fun setBleTxPower(txPower: Byte, result: CHResult<CHEmpty>) {
        if (!isBleAvailable(result)) return
        sendCommand(SesameOS3Payload(SesameItemCode.SSM3_ITEM_CODE_BLE_TX_POWER_SETTING.value, byteArrayOf(txPower)), DeviceSegmentType.cipher) { response ->
            if (response.cmdResultCode == SesameResultCode.success.value) {
                bleTxPower = txPower
                result(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result(Result.failure(NSError(response.cmdResultCode.toString(), "CBCentralManager", response.cmdResultCode.toInt())))
            }
        }
    }

    override fun setSensorDetectInterval(intervalMs: Short, result: CHResult<CHEmpty>) {
        if (!isBleAvailable(result)) return
        sendCommand(SesameOS3Payload(SesameItemCode.SSM3_ITEM_CODE_SENSOR_DETECT_INTERVAL_SETTING.value, intervalMs.toReverseBytes()), DeviceSegmentType.cipher) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                sensorDetectIntervalMs = intervalMs
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }
    }

    override fun setLockUnlockSwitchPoint(point: Short, result: CHResult<CHEmpty>) {
        if (!isBleAvailable(result)) return
        sendCommand(SesameOS3Payload(SesameItemCode.SSM3_ITEM_CODE_LOCK_UNLOCK_SWITCH_POINT_SETTING.value, point.toReverseBytes()), DeviceSegmentType.cipher) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                updateLockUnlockSwitchPointSetting(point)
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }
    }

    override fun login(token: String?) {
        deviceStatus = CHDeviceStatus.BleLogining

        val sessionAuth: ByteArray? = if (isNeedAuthFromServer == true) {
            token?.hexStringToByteArray()
        } else {
            AesCmac(sesame2KeyData!!.secretKey.hexStringToByteArray(), 16).computeMac(mSesameToken)
        }

        cipher = SesameOS3BleCipher(sessionAuth!!, ("00" + mSesameToken.toHexString()).hexStringToByteArray())

        sendCommand(SesameOS3Payload(SesameItemCode.login.value, sessionAuth.sliceArray(0..3)), DeviceSegmentType.plain) { loginPayload ->
            handleLoginResponse(loginPayload)
        }
    }

    protected open fun handleLoginResponse(loginPayload: SSM3ResponsePayload) {
        // 登录失败就断开，等下一条广播重连；不断开会一直停在「登录中」占着设备。
        if (loginPayload.cmdResultCode != SesameResultCode.success.value) {
            link?.close()
            return
        }
        val systemTime = loginPayload.payload.sliceArray(0..3).toBigLong()
        val currentTimestamp = System.currentTimeMillis() / 1000
        val timeMinus = currentTimestamp.minus(systemTime)
        if (abs(timeMinus) > 3) {
            sendCommand(SesameOS3Payload(SesameItemCode.time.value, System.currentTimeMillis().toUInt32ByteArray()), DeviceSegmentType.cipher) {}
        }
    }

    override val registeredStatus get() = if (mechStatus?.isInLockRange == true) CHDeviceStatus.Locked else CHDeviceStatus.Unlocked

    /** 回包是状态 7、设置 6、公钥 64 字节；Bot 2 / Bike 2 的旧格式是状态 3、公钥 64 字节。 */
    override fun registrationSecret(payload: ByteArray): ByteArray {
        val secret = runCatching { deviceSecret(payload.sliceArray(13..76)) }.getOrNull()
        if (secret != null) {
            mechStatus = CHSesame5MechStatus(payload.sliceArray(0..6))
            return secret
        }
        return deviceSecret(payload.sliceArray(3..66)).also { mechStatus = CHSesameBike2MechStatus(payload.sliceArray(0..2)) }
    }

    protected fun reportBatteryData(payloadString: String) {
        L.d("os3lock", "[reportBatteryData] ${isInternetAvailable()}, payload: $payloadString")
        CHBleSupport.backend.postBatteryData(deviceId.toString().uppercase(), payloadString) {
            it.onSuccess { resp ->
                batteryPercentage = ((resp.data as? Map<*, *>)?.get("batteryPercentage") as? Number)?.toInt()
            }
        }
    }

    protected fun readHistoryCommand() {
        val isConnectNET = isInternetAvailable()
        sendCommand(SesameOS3Payload(SesameItemCode.history.value, byteArrayOf(0x01)), DeviceSegmentType.cipher) { res ->
            val historyPayload = res.payload

            if (res.cmdResultCode == SesameResultCode.success.value) {
                if (isConnectNET && CHBleSupport.backend.shouldUploadHistory(deviceId.toString())) {
                    CHBleSupport.backend.postOS3History(deviceId.toString().uppercase(), historyPayload.toHexString()) { postResult ->
                        val recordId = historyPayload.sliceArray(0..3)
                        postResult.onSuccess {
                            sendCommand(SesameOS3Payload(SesameItemCode.SSM2_ITEM_CODE_HISTORY_DELETE.value, recordId), DeviceSegmentType.cipher) { deleteRes ->
                                L.d("os3lock", "[history][delete]: ${deleteRes.cmdResultCode}")
                            }
                        }
                        postResult.onFailure { exception ->
                            L.d("os3lock", "[history] post failed: $exception")
                        }
                    }
                }
            }
        }
    }

    override fun onGattSesamePublish(receivePayload: SSM3PublishPayload) {
        super.onGattSesamePublish(receivePayload)

        when (receivePayload.cmdItCode) {
            SesameItemCode.SSM3_ITEM_CODE_BATTERY_VOLTAGE.value -> {
                reportBatteryData(receivePayload.payload.toHexString())
            }

            SesameItemCode.SSM3_ITEM_CODE_BLE_TX_POWER_SETTING.value -> {
                bleTxPower = receivePayload.payload[0]
            }

            SesameItemCode.SSM3_ITEM_CODE_SENSOR_DETECT_INTERVAL_SETTING.value -> {
                if (receivePayload.payload.size >= 2) {
                    val intervalMs = bytesToShort(receivePayload.payload[0], receivePayload.payload[1])
                    L.d("os3lock", "[sensorDetectIntervalMs] $intervalMs")
                    sensorDetectIntervalMs = intervalMs
                } else {
                    L.e("os3lock", "[sensorDetectIntervalMs] invalid payload size=${receivePayload.payload.size}")
                }
            }

            SesameItemCode.SSM3_ITEM_CODE_LOCK_UNLOCK_SWITCH_POINT_SETTING.value -> {
                if (receivePayload.payload.size >= 2) {
                    val point = bytesToShort(receivePayload.payload[0], receivePayload.payload[1])
                    L.d("os3lock", "[lockUnlockSwitchPoint] $point")
                    updateLockUnlockSwitchPointSetting(point)
                } else {
                    L.e("os3lock", "[lockUnlockSwitchPoint] invalid payload size=${receivePayload.payload.size}")
                }
            }
        }

        handleDevicePublish(receivePayload)
    }

    protected abstract fun handleDevicePublish(receivePayload: SSM3PublishPayload)
}
