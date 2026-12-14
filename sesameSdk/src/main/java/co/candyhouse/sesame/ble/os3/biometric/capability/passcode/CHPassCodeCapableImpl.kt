package co.candyhouse.sesame.ble.os3.biometric.capability.passcode

import co.candyhouse.sesame.ble.NSError
import co.candyhouse.sesame.ble.SesameItemCode
import co.candyhouse.sesame.ble.SesameResultCode
import co.candyhouse.sesame.ble.StpItemCode
import co.candyhouse.sesame.ble.os3.base.SesameOS3Payload
import co.candyhouse.sesame.ble.os3.biometric.capability.baseCapbale.CHAutoInitCapabilityImpl
import co.candyhouse.sesame.ble.os3.biometric.capability.baseCapbale.CHCapabilityHost
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.L
import co.candyhouse.sesame.utils.hexStringToByteArray
import co.candyhouse.sesame.utils.padEnd
import co.candyhouse.sesame.utils.toHexString
import co.candyhouse.sesame.utils.toReverseBytes
import java.lang.Thread.sleep
import java.util.concurrent.CountDownLatch

internal open class CHPassCodeCapableImpl() :
    CHAutoInitCapabilityImpl(),
    CHPassCodeCapable {

    private val eventHandlers = mutableMapOf<CHPassCodeDelegate, CHPassCodeEventHandler>()

    override fun keyBoardPassCodeModeGet(result: CHResult<Byte>) {
        sendCommandSafely(SesameOS3Payload(SesameItemCode.SSM_OS3_PASSCODE_MODE_GET.value, byteArrayOf()), result) { res ->
            result.invoke(Result.success(CHResultState.CHResultStateBLE(res.payload[0])))
        }
    }

    override fun keyBoardPassCodeModeSet(mode: Byte, result: CHResult<CHEmpty>) {
        sendCommandSafely(SesameOS3Payload(SesameItemCode.SSM_OS3_PASSCODE_MODE_SET.value, byteArrayOf(mode)), result) { res ->
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun keyBoardPassCodeAdd(id: ByteArray, hexName: String, result: CHResult<CHEmpty>) {
        // 设备的名称栏位是 20 字节，固件不检查长度，超出会写到栏位之外
        if (hexName.toByteArray().size > 20) {
            result.invoke(Result.failure(NSError("Credential name exceeds 20 bytes", "Sesame2SDK", 601)))
            return
        }
        sendCommandSafely(
            SesameOS3Payload(
                SesameItemCode.SSM_OS3_PASSCODE_ADD.value,
                byteArrayOf(0xF0/*KB_DATA_USED*/.toByte()) + byteArrayOf(0x00/*KB_TYPE_CLOUD*/.toByte()) + byteArrayOf(id.size.toByte()) + id.padEnd(
                    16,
                    0x00.toByte()
                ) + byteArrayOf(hexName.toByteArray().size.toByte()) + hexName.toByteArray().padEnd(16, 0x00.toByte())
            ), result
        ) { res ->
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun keyBoardPassCodeBatchAdd(data: ByteArray, progressCallback: ((current: Int, total: Int) -> Unit)?, result: CHResult<CHEmpty>) {
        Thread {
            try {
                val dataSize: Short = data.size.toShort()
                var dataIndex: Short = 0.toShort()
                val MAX_PAYLOAD_SIZE = 209

                // 计算总包数（向上取整）
                val totalPackets = (dataSize + MAX_PAYLOAD_SIZE - 1) / MAX_PAYLOAD_SIZE
                var currentPacket = 0

                L.d("sf", "totalPackets:$totalPackets dataSize:" + dataSize.toReverseBytes().toHexString())

                while (dataIndex < dataSize) {
                    currentPacket++

                    // 通知进度
                    progressCallback?.invoke(currentPacket, totalPackets)

                    val tempList = mutableListOf<Byte>()
                    tempList.addAll(dataIndex.toReverseBytes().toList())
                    tempList.addAll(dataSize.toReverseBytes().toList())

                    val remainingSize = dataSize - dataIndex
                    val chunkSize = minOf(remainingSize, MAX_PAYLOAD_SIZE)

                    tempList.addAll(data.slice(dataIndex until (dataIndex + chunkSize)))
                    dataIndex = (dataIndex + chunkSize).toShort()

                    val batchData = tempList.toByteArray()
                    L.d("sf", "Packet $currentPacket/$totalPackets - size: ${batchData.size}")

                    val latch = CountDownLatch(1)
                    var sendSuccess = false

                    sendCommandSafely(
                        SesameOS3Payload(StpItemCode.STP_ITEM_CODE_PASSCODES_ADD.value, batchData),
                        result
                    ) {
                        sendSuccess = true
                        latch.countDown()
                    }

                    latch.await()

                    if (!sendSuccess) {
                        result.invoke(Result.failure(Exception("Failed at index $currentPacket")))
                        return@Thread
                    }

                    // 如果还有数据要发送，延迟4秒
                    if (dataIndex < dataSize) {
                        sleep(4000)
                    }
                }

                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } catch (e: Exception) {
                result.invoke(Result.failure(e))
            }
        }.start()
    }

    override fun keyBoardPassCodeDelete(keyBoardPassCodeID: String, deviceId: String, result: CHResult<CHEmpty>) {
        sendCommandSafely(SesameOS3Payload(SesameItemCode.SSM_OS3_PASSCODE_DELETE.value, keyBoardPassCodeID.hexStringToByteArray()), result) { res ->
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun keyBoardPassCodeMove(cardId: String, touchProUUID: String, result: CHResult<CHEmpty>) {
        sendCommandSafely(
            SesameOS3Payload(
                SesameItemCode.SSM_OS3_PASSCODE_MOVE.value,
                byteArrayOf(cardId.hexStringToByteArray().size.toByte()) + cardId.hexStringToByteArray() + touchProUUID.toByteArray()
            ), result
        ) { res ->
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun keyBoardPassCodeChange(ID: String, hexName: String, result: CHResult<CHEmpty>) {
        sendCommandSafely(
            SesameOS3Payload(
                SesameItemCode.SSM_OS3_PASSCODE_CHANGE.value,
                byteArrayOf(ID.hexStringToByteArray().size.toByte()) + ID.hexStringToByteArray() + hexName.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            ),
            result
        ) { res ->
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun sendKeyBoardPassCodeDataGetCmd(result: CHResult<CHEmpty>) {
        sendCommandSafely(SesameOS3Payload(SesameItemCode.SSM_OS3_PASSCODE_GET.value, byteArrayOf()), result) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            } else {
                result.invoke(Result.failure(IllegalStateException("Passcode list rejected: ${res.cmdResultCode}")))
            }
        }
    }


    override fun registerEventDelegate(device: CHCapabilityHost, delegate: CHPassCodeDelegate) {
        setupSupport(device)
        val handler = CHPassCodeEventHandler(delegate)
        eventHandlers[delegate] = handler
        device.addEventHandler(handler)
    }

    override fun unregisterEventDelegate(device: CHCapabilityHost, delegate: CHPassCodeDelegate) {
        if (!isInitialized()) return
        eventHandlers[delegate]?.let { handler ->
            device.removeEventHandler(handler)
            eventHandlers.remove(delegate)
        }
    }
}
