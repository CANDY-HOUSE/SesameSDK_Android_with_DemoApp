package co.candyhouse.sesame.ble.os3.biometric.capability.card

import co.candyhouse.sesame.ble.os3.biometric.capability.baseCapbale.CHCapabilityHost
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult

interface CHCardCapable {
    fun sendNfcCardsDataGetCmd(deviceUUID: String, result: CHResult<String>)
    fun cardDelete(cardID: String, result: CHResult<CHEmpty>)
    fun cardMove(cardId: String, touchProUUID: String, result: CHResult<CHEmpty>)
    /** @param hexName 名称的文字，不是十六进制；以 UTF-8 写入，最多 20 字节。 */
    fun cardAdd(id: ByteArray, hexName: String, result: CHResult<CHEmpty>)
    fun cardBatchAdd(id: ByteArray, progressCallback: ((current: Int, total: Int) -> Unit)? = null, result: CHResult<CHEmpty>)
    /** @param hexName 名称的十六进制字符串。 */
    fun cardChange(ID: String, hexName: String, result: CHResult<CHEmpty>)
    fun cardChangeValue(ID: String, newID: String, result: CHResult<CHEmpty>)
    fun cardModeGet(result: CHResult<Byte>)
    fun cardModeSet(mode: Byte, result: CHResult<CHEmpty>)

    fun registerEventDelegate(device: CHCapabilityHost, delegate: CHCardDelegate)
    fun unregisterEventDelegate(device: CHCapabilityHost, delegate: CHCardDelegate)
}
