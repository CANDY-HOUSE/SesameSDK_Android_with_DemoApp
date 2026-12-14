package co.candyhouse.sesame.ble.os3.biometric.capability.passcode

import co.candyhouse.sesame.ble.os3.biometric.capability.baseCapbale.CHCapabilityHost
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult

interface CHPassCodeCapable {
    fun sendKeyBoardPassCodeDataGetCmd(result: CHResult<CHEmpty>)
    /** @param hexName 名称的十六进制字符串。 */
    fun keyBoardPassCodeChange(ID: String, hexName: String, result: CHResult<CHEmpty>)
    /** @param hexName 名称的文字，不是十六进制；以 UTF-8 写入，最多 20 字节。 */
    fun keyBoardPassCodeAdd(id: ByteArray, hexName: String, result: CHResult<CHEmpty>)
    fun keyBoardPassCodeBatchAdd(data: ByteArray, progressCallback: ((current: Int, total: Int) -> Unit)? = null, result: CHResult<CHEmpty>)
    fun keyBoardPassCodeDelete(keyBoardPassCodeID: String, deviceId: String, result: CHResult<CHEmpty>)
    fun keyBoardPassCodeMove(keyBoardPassCodeID: String, touchProUUID: String, result: CHResult<CHEmpty>)
    fun keyBoardPassCodeModeGet(result: CHResult<Byte>)
    fun keyBoardPassCodeModeSet(mode: Byte, result: CHResult<CHEmpty>)

    fun registerEventDelegate(device: CHCapabilityHost, delegate: CHPassCodeDelegate)
    fun unregisterEventDelegate(device: CHCapabilityHost, delegate: CHPassCodeDelegate)
}
