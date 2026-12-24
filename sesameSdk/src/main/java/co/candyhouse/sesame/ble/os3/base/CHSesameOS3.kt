package co.candyhouse.sesame.ble.os3.base

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import co.candyhouse.sesame.ble.BleCommands
import co.candyhouse.sesame.ble.BleLink
import co.candyhouse.sesame.ble.BleThread
import co.candyhouse.sesame.ble.CHBaseDevice
import co.candyhouse.sesame.ble.CHBleSupport
import co.candyhouse.sesame.ble.CHDevice
import co.candyhouse.sesame.ble.CHDeviceStatus
import co.candyhouse.sesame.ble.CHDeviceUtil
import co.candyhouse.sesame.ble.CHDevices
import co.candyhouse.sesame.ble.CHProductModel
import co.candyhouse.sesame.ble.CHadv
import co.candyhouse.sesame.ble.DeviceSegmentType
import co.candyhouse.sesame.ble.NSError
import co.candyhouse.sesame.ble.SSM2OpCode
import co.candyhouse.sesame.ble.SSM3PublishPayload
import co.candyhouse.sesame.ble.SSM3ResponsePayload
import co.candyhouse.sesame.ble.Sesame2Chars
import co.candyhouse.sesame.ble.SesameItemCode
import co.candyhouse.sesame.ble.SesameNotifypayload
import co.candyhouse.sesame.ble.SesameResultCode
import co.candyhouse.sesame.ble.isBleAvailable
import co.candyhouse.sesame.ble.os2.sesame2.CHError
import co.candyhouse.sesame.utils.AesCmac
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.EccKey
import co.candyhouse.sesame.utils.L
import co.candyhouse.sesame.utils.hexStringToByteArray
import co.candyhouse.sesame.utils.isInternetAvailable
import co.candyhouse.sesame.utils.toHexString
import co.candyhouse.sesame.utils.toUInt32ByteArray

internal typealias SesameOS3ResponseCallback = (result: SSM3ResponsePayload) -> Unit

@SuppressLint("MissingPermission")
internal abstract class CHSesameOS3 : CHBaseDevice() {

    var cipher: SesameOS3BleCipher? = null//[加解密層]
    override val linkSpec
        get() = BleLink.Spec(
            Sesame2Chars.uuidService01,
            Sesame2Chars.uuidChr02,
            Sesame2Chars.uuidChr03,
            if (productModel in LARGE_MTU_MODELS) 251 else null,
            writeWithoutResponse = true
        )
    protected open val serialCommands: Boolean get() = false
    private val commands by lazy { BleCommands<SSM3ResponsePayload>(serialCommands, COMMAND_TIMEOUT_MS, BleThread::schedule) }

    override fun onLinkEnded() {
        cipher = null
        commands.failAll()
    }

    override fun onLinkSegment(type: DeviceSegmentType, data: ByteArray) {
        val plaintext = if (type == DeviceSegmentType.cipher) cipher?.decrypt(data) ?: return else data
        val notify = SesameNotifypayload(plaintext)
        when (notify.notifyOpCode) {
            SSM2OpCode.response -> SSM3ResponsePayload(notify.payload).let { commands.resolve(it.cmdItCode, it) }
            SSM2OpCode.publish -> onGattSesamePublish(SSM3PublishPayload(notify.payload))
            else -> {}
        }
    }

    /** 每条指令都会回调一次：设备回包，或没能发出、超时、断线时结果码为 UNKNOWN 的回包。 */
    fun sendCommand(
        payload: SesameOS3Payload,
        isEncrypt: DeviceSegmentType = DeviceSegmentType.cipher,
        onResponse: SesameOS3ResponseCallback
    ) {
        BleThread.post {
            val link = link
            val failure = SSM3ResponsePayload(byteArrayOf(payload.itemCode.toByte(), SesameResultCode.UNKNOWN.value.toByte()))
            if (link == null || !link.isOpen) return@post onResponse(failure)
            commands.submit(payload.itemCode, {
                // 加密带计数器，必须在真正发出时才加密，顺序才和设备一致。
                val data = if (isEncrypt == DeviceSegmentType.cipher) cipher?.encrypt(payload.toDataWithHeader()) else payload.toDataWithHeader()
                data != null && link.send(isEncrypt, data)
            }) { onResponse(it ?: failure) }
        }
    }

    protected open val registeredStatus: CHDeviceStatus get() = CHDeviceStatus.Unlocked

    /** 从注册回包取出设备公钥，算出设备密钥。锁类设备的回包里公钥前面还有状态，由子类处理。 */
    protected open fun registrationSecret(payload: ByteArray): ByteArray = deviceSecret(payload.sliceArray(0..63))

    protected fun deviceSecret(publicKey: ByteArray): ByteArray = EccKey.ecdh(publicKey).sliceArray(0..15)

    open fun register(result: CHResult<CHEmpty>) {
        if (deviceStatus != CHDeviceStatus.ReadyToRegister) {
            result.invoke(Result.failure(CHError.BUSY.value))
            return
        }
        deviceStatus = CHDeviceStatus.Registering
        val sesameToken = mSesameToken
        CHBleSupport.backend.registerOs3(deviceId.toString(), productModel.productType().toString(), sesameToken.toHexString()) { registration ->
            BleThread.post {
                registration.fold(
                    onSuccess = { sendRegistration(sesameToken, result) },
                    onFailure = { failRegistration(it, result) }
                )
            }
        }
    }

    private fun sendRegistration(sesameToken: ByteArray, result: CHResult<CHEmpty>) {
        val payload = EccKey.getPubK().hexStringToByteArray() + System.currentTimeMillis().toUInt32ByteArray()
        sendCommand(SesameOS3Payload(SesameItemCode.registration.value, payload), DeviceSegmentType.plain) { res ->
            if (res.cmdResultCode != SesameResultCode.success.value) {
                rejectRegistration(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt()), result)
                return@sendCommand
            }
            val secret = runCatching { registrationSecret(res.payload) }.getOrElse {
                rejectRegistration(it, result)
                return@sendCommand
            }
            cipher = SesameOS3BleCipher(AesCmac(secret, 16).computeMac(sesameToken)!!, ("00" + sesameToken.toHexString()).hexStringToByteArray())
            val deviceKey = CHDevice(deviceId.toString(), productModel.deviceModel(), null, "0000", secret.toHexString(), sesameToken.toHexString())
            sesame2KeyData = deviceKey
            isRegistered = true
            deviceStatus = registeredStatus
            CHBleSupport.keys.insert(deviceKey) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            }
        }
    }

    /** 預設指令: 版本。重置。更新韌體(DFU) */
    open fun getVersionTag(result: CHResult<String>) {
        if (!(this as CHDevices).isBleAvailable(result)) return
        sendCommand(
            SesameOS3Payload(SesameItemCode.versionTag.value, byteArrayOf()),
            DeviceSegmentType.cipher
        ) { res ->
            val deviceUUID = deviceId.toString().uppercase()
            if (res.cmdResultCode == SesameResultCode.success.value) {
                val versionTag = String(res.payload)
                L.d("getVersionTag", "$deviceUUID == $versionTag")
                result.invoke(Result.success(CHResultState.CHResultStateBLE(versionTag)))
                CHBleSupport.backend.updateDeviceFirmwareVersion(deviceUUID, versionTag) {
                    it.onFailure { error ->
                        L.e("getVersionTag", error.message.toString())
                    }
                }
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }
    }

    open fun updateFirmware(onResponse: CHResult<BluetoothDevice>) {
        val device = (this as CHDeviceUtil).advertisement?.device
        if (device != null) {
            onResponse.invoke(Result.success(CHResultState.CHResultStateBLE(device)))
        } else {
            // Handle the case where device is null, perhaps by invoking a failure result
            onResponse.invoke(Result.failure(RuntimeException("Bluetooth device is not available.")))
        }
    }

    fun parseADV(value: CHadv?) {
        value?.let {
            rssi = it.rssi
            deviceId = it.deviceID
            isRegistered = it.isRegistered
            productModel = it.productModel!!
            deviceStatus = when {
                deviceStatus == CHDeviceStatus.NoBleSignal -> CHDeviceStatus.ReceivedAdV
                deviceStatus == CHDeviceStatus.WaitingForAuth && isInternetAvailable() -> CHDeviceStatus.ReceivedAdV
                else -> deviceStatus
            }
        } ?: run {
            deviceStatus = CHDeviceStatus.NoBleSignal
        }
    }

    open fun onGattSesamePublish(receivePayload: SSM3PublishPayload) {
        if (receivePayload.cmdItCode == SesameItemCode.initial.value) {
            mSesameToken = receivePayload.payload
            if (isRegistered) {
                if (isNeedAuthFromServer == true) {
                    loginWithServerSign(mSesameToken.toHexString())
                } else {
                    (this as CHDeviceUtil).login()
                }
            } else {
                deviceStatus = CHDeviceStatus.ReadyToRegister
            }
        }
    }
}

/** 回包会超过默认 MTU 的刷卡机类设备。251 与 iOS 协商的结果一致。 */
private val LARGE_MTU_MODELS = setOf(
    CHProductModel.SSMTouch, CHProductModel.SSMTouch2, CHProductModel.SSMTouchPro, CHProductModel.SSMTouch2Pro,
    CHProductModel.SSMFace, CHProductModel.SSMFace2, CHProductModel.SSMFacePro, CHProductModel.SSMFace2Pro,
    CHProductModel.SSMFaceAI, CHProductModel.SSMFace2AI, CHProductModel.SSMFaceProAI, CHProductModel.SSMFace2ProAI,
)

data class SesameOS3Payload(val itemCode: UByte, val data: ByteArray) {
    fun toDataWithHeader(): ByteArray {
        return byteArrayOf(itemCode.toByte()) + data
    }
}
