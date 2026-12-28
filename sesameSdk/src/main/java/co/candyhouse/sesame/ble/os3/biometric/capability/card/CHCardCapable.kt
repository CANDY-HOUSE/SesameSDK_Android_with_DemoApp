package co.candyhouse.sesame.ble.os3.biometric.capability.card

import co.candyhouse.sesame.ble.os3.biometric.capability.baseCapable.CHCapabilityHost
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import java.util.UUID

interface CHCardCapable {
    fun sendNfcCardsDataGetCmd(deviceUUID: String, result: CHResult<String>)
    fun cardDelete(cardID: String, result: CHResult<CHEmpty>)

    /** @param nameUUID 名称的 UUID（v4）。设备只存它，开锁历史也只带它；名称的文字存在云端。 */
    fun cardAdd(id: ByteArray, nameUUID: UUID, result: CHResult<CHEmpty>)
    fun cardBatchAdd(id: ByteArray, progressCallback: ((current: Int, total: Int) -> Unit)? = null, result: CHResult<CHEmpty>)

    /** @param hexName 名称的十六进制字符串。 */
    fun cardChange(ID: String, hexName: String, result: CHResult<CHEmpty>)
    fun cardModeGet(result: CHResult<Byte>)
    fun cardModeSet(mode: Byte, result: CHResult<CHEmpty>)

    fun registerEventDelegate(device: CHCapabilityHost, delegate: CHCardDelegate)
    fun unregisterEventDelegate(device: CHCapabilityHost, delegate: CHCardDelegate)
}
