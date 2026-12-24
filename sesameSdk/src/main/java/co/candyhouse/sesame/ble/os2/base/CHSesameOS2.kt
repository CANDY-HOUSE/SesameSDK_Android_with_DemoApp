package co.candyhouse.sesame.ble.os2.base

import co.candyhouse.sesame.ble.BleCommands
import co.candyhouse.sesame.ble.BleThread
import co.candyhouse.sesame.ble.CHBaseDevice
import co.candyhouse.sesame.ble.CHBleSupport
import co.candyhouse.sesame.ble.CHDevice
import co.candyhouse.sesame.ble.CHDeviceStatus
import co.candyhouse.sesame.ble.CHRegistrationResult
import co.candyhouse.sesame.ble.DeviceSegmentType
import co.candyhouse.sesame.ble.NSError
import co.candyhouse.sesame.ble.SSM2OpCode
import co.candyhouse.sesame.ble.SSM2ResponsePayload
import co.candyhouse.sesame.ble.SSM3PublishPayload
import co.candyhouse.sesame.ble.SesameItemCode
import co.candyhouse.sesame.ble.SesameNotifypayload
import co.candyhouse.sesame.ble.SesameResultCode
import co.candyhouse.sesame.ble.os2.sesame2.CHError
import co.candyhouse.sesame.utils.AesCmac
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.EccKey
import co.candyhouse.sesame.utils.L
import co.candyhouse.sesame.utils.base64Encode
import co.candyhouse.sesame.utils.base64decodeByteArray
import co.candyhouse.sesame.utils.generateRandomData
import co.candyhouse.sesame.utils.hexStringToByteArray
import co.candyhouse.sesame.utils.toHexString
import co.candyhouse.sesame.utils.toUInt32ByteArray

internal typealias SesameOS2ResponseCallback = (result: SSM2ResponsePayload) -> Unit

internal abstract class CHSesameOS2 : CHBaseDevice() {
    var cipher: SesameOS2BleCipher? = null
    val mAppToken = generateRandomData(4)

    // OS2 的回包不带请求序号，只能按发送顺序对应，所以一次只发一条。
    private val commands = BleCommands<SSM2ResponsePayload>(serial = true, COMMAND_TIMEOUT_MS, BleThread::schedule)

    /** 设备确认注册后会紧接着推送 login，带回锁的状态，收到后注册才算完成。这时断线也算完成：密钥已经生效并保存。 */
    private var registrationCompletion: (() -> Unit)? = null

    protected abstract fun onGattSesamePublish(receivePayload: SSM3PublishPayload)

    override fun onLinkEnded() {
        cipher = null
        commands.failAll()
        completeRegistration()
    }

    private fun completeRegistration() {
        val completion = registrationCompletion
        registrationCompletion = null
        completion?.invoke()
    }

    override fun onLinkSegment(type: DeviceSegmentType, data: ByteArray) {
        val plaintext = if (type == DeviceSegmentType.cipher) cipher?.decrypt(data) ?: return else data
        val notify = SesameNotifypayload(plaintext)
        when (notify.notifyOpCode) {
            SSM2OpCode.response -> SSM2ResponsePayload(notify.payload).let { commands.resolve(it.cmdItCode, it) }
            SSM2OpCode.publish -> SSM3PublishPayload(notify.payload).let {
                onGattSesamePublish(it)
                if (it.cmdItCode == SesameItemCode.login.value) completeRegistration()
            }

            else -> {}
        }
    }

    /** 每条指令都会回调一次：设备回包，或没能发出、超时、断线时结果码为 UNKNOWN 的回包。 */
    protected fun sendEncryptCommand(payload: SSM2Payload, isCipher: DeviceSegmentType = DeviceSegmentType.cipher, onResponse: SesameOS2ResponseCallback) {
        BleThread.post {
            val link = link
            val failure = SSM2ResponsePayload(byteArrayOf(payload.itemCode.value.toByte(), payload.opCode.value, SesameResultCode.UNKNOWN.value.toByte()))
            if (link == null || !link.isOpen) return@post onResponse(failure)
            commands.submit(payload.itemCode.value, {
                // 加密带计数器，必须在真正发出时才加密，顺序才和设备一致。
                val data = if (isCipher == DeviceSegmentType.cipher) cipher?.encrypt(payload.toDataWithHeader()) else payload.toDataWithHeader()
                data != null && link.send(isCipher, data)
            }) { onResponse(it ?: failure) }
        }
    }

    fun register(result: CHResult<CHEmpty>) {
        if (deviceStatus != CHDeviceStatus.ReadyToRegister) {
            result.invoke(Result.failure(CHError.BUSY.value))
            return
        }
        deviceStatus = CHDeviceStatus.Registering
        val sesameToken = mSesameToken
        sendEncryptCommand(SSM2Payload(SSM2OpCode.read, SesameItemCode.IRER, byteArrayOf()), DeviceSegmentType.plain) { res ->
            if (res.cmdResultCode != SesameResultCode.success.value) {
                rejectRegistration(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt()), result)
                return@sendEncryptCommand
            }
            CHBleSupport.backend.registerOs2(
                deviceId.toString(),
                EccKey.getRegisterAK(),
                sesameToken.base64Encode(),
                res.payload.drop(16).toByteArray().toHexString(),
                productModel.productType().toString()
            ) { registration ->
                BleThread.post {
                    registration.mapCatching { sendRegistration(it.data, sesameToken, result) }.onFailure { failRegistration(it, result) }
                }
            }
        }
    }

    private fun sendRegistration(registration: CHRegistrationResult, sesameToken: ByteArray, result: CHResult<CHEmpty>) {
        val signature = registration.signature.base64decodeByteArray().sliceArray(0..3)
        val serverToken = registration.token.base64decodeByteArray()
        val sesamePublicKey = registration.publicKey.base64decodeByteArray()
        val sessionToken = serverToken + sesameToken
        val registerKey = AesCmac(EccKey.ecdh(sesamePublicKey).sliceArray(0..15), 16).computeMac(sessionToken)
        val ownerKey = AesCmac(registerKey, 16).computeMac("owner_key".toByteArray())
        val sessionKey = AesCmac(registerKey, 16).computeMac(sessionToken)
        cipher = SesameOS2BleCipher(sessionKey!!, sessionToken)

        val payload = signature + EccKey.getPubK().hexStringToByteArray() + serverToken
        sendEncryptCommand(SSM2Payload(SSM2OpCode.create, SesameItemCode.registration, payload), DeviceSegmentType.plain) { res ->
            if (res.cmdResultCode != SesameResultCode.success.value) {
                rejectRegistration(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt()), result)
                return@sendEncryptCommand
            }
            val deviceKey = CHDevice(deviceId.toString(), productModel.deviceModel(), null, "0000", ownerKey!!.toHexString(), sesamePublicKey.toHexString())
            sesame2KeyData = deviceKey
            isRegistered = true
            CHBleSupport.keys.insert(deviceKey) {}
            registrationCompletion = {
                sendEncryptCommand(SSM2Payload(SSM2OpCode.update, SesameItemCode.timePhone, System.currentTimeMillis().toUInt32ByteArray())) {
                    result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
                }
            }
        }
    }

    protected fun reportBatteryData(payloadString: String) {
        CHBleSupport.backend.postBatteryData(deviceId.toString().uppercase(), payloadString) {
            it.onSuccess { resp ->
                batteryPercentage = ((resp.data as? Map<*, *>)?.get("batteryPercentage") as? Number)?.toInt()
                L.d("os2lock", "[reportBatteryData] ${deviceId.toString().uppercase()} $batteryPercentage")
            }
        }
    }
}

internal data class SSM2Payload(val opCode: SSM2OpCode, val itemCode: SesameItemCode, val data: ByteArray) {
    fun toDataWithHeader(): ByteArray {
        return byteArrayOf(opCode.value, itemCode.value.toByte()) + data
    }
}
