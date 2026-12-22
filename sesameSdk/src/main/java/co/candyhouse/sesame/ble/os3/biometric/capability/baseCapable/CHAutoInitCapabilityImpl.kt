package co.candyhouse.sesame.ble.os3.biometric.capability.baseCapable

import co.candyhouse.sesame.ble.NSError
import co.candyhouse.sesame.ble.SSM3ResponsePayload
import co.candyhouse.sesame.ble.SesameResultCode
import co.candyhouse.sesame.ble.os3.base.SesameOS3Payload
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.L
import co.candyhouse.sesame.utils.toReverseBytes

/**
 * 自动初始化的能力基类
 */
abstract class CHAutoInitCapabilityImpl {
    // 支持对象
    protected lateinit var support: CHCapabilitySupport
    private val tag = this.javaClass.simpleName

    fun setupSupport(support: CHCapabilitySupport) {
        this.support = support
    }

    /**
     * 检查是否已初始化
     */
    protected fun isInitialized(): Boolean {
        return ::support.isInitialized
    }

    /**
     * 检查蓝牙可用性
     */
    protected fun <T> checkBleAvailability(result: CHResult<T>): Boolean {
        if (!isInitialized()) {
            result.invoke(Result.failure(IllegalStateException("Capability not initialized")))
            L.d(tag, "Error:! checkBleAvailability: Capability not initialized")
            return false
        }
        return support.isBleAvailable(result)
    }

    /**
     * 安全发送命令：设备回成功才调 onSuccess，否则以结果码报失败。
     */
    protected fun <T> sendCommandSafely(
        payload: SesameOS3Payload,
        result: CHResult<T>,
        onSuccess: (SSM3ResponsePayload) -> Unit
    ) {
        if (!checkBleAvailability(result)) return
        support.sendCommand(payload) { response ->
            if (response.cmdResultCode == SesameResultCode.success.value) onSuccess(response)
            else result.invoke(Result.failure(NSError(response.cmdResultCode.toString(), "CBCentralManager", response.cmdResultCode.toInt())))
        }
    }

    /**
     * 分包发送一批数据。每包以 [起始位置, 总长] 开头，收到设备回包再发下一包。
     * 设备每包先回包再存入内存，收齐后才写 flash，所以不需要在包之间等待。
     */
    protected fun sendBatch(itemCode: UByte, data: ByteArray, progress: ((current: Int, total: Int) -> Unit)?, result: CHResult<CHEmpty>) {
        if (!checkBleAvailability(result)) return
        val total = (data.size + BATCH_PAYLOAD_SIZE - 1) / BATCH_PAYLOAD_SIZE
        fun send(index: Int) {
            val start = index * BATCH_PAYLOAD_SIZE
            if (start >= data.size) return result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            progress?.invoke(index + 1, total)
            val chunk = data.copyOfRange(start, minOf(start + BATCH_PAYLOAD_SIZE, data.size))
            val packet = start.toShort().toReverseBytes() + data.size.toShort().toReverseBytes() + chunk
            support.sendCommand(SesameOS3Payload(itemCode, packet)) { res ->
                if (res.cmdResultCode == SesameResultCode.success.value) send(index + 1)
                else result.invoke(Result.failure(Exception("Failed at index ${index + 1}")))
            }
        }
        send(0)
    }

    private companion object {
        const val BATCH_PAYLOAD_SIZE = 209
    }
}
