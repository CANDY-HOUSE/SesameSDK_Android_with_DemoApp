package co.candyhouse.sesame.ble.os3.biometric.capability.passcode

import co.candyhouse.sesame.ble.os3.biometric.capability.baseCapable.CHCapabilityHost
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import java.util.UUID

interface CHPassCodeCapable {
    fun sendKeyBoardPassCodeDataGetCmd(result: CHResult<CHEmpty>)

    /** @param hexName 名称的十六进制字符串。 */
    fun keyBoardPassCodeChange(ID: String, hexName: String, result: CHResult<CHEmpty>)

    /** @param nameUUID 名称的 UUID（v4）。设备只存它，开锁历史也只带它；名称的文字存在云端。 */
    fun keyBoardPassCodeAdd(id: ByteArray, nameUUID: UUID, result: CHResult<CHEmpty>)
    fun keyBoardPassCodeBatchAdd(data: ByteArray, progressCallback: ((current: Int, total: Int) -> Unit)? = null, result: CHResult<CHEmpty>)
    fun keyBoardPassCodeDelete(keyBoardPassCodeID: String, deviceId: String, result: CHResult<CHEmpty>)
    fun keyBoardPassCodeModeGet(result: CHResult<Byte>)
    fun keyBoardPassCodeModeSet(mode: Byte, result: CHResult<CHEmpty>)

    fun registerEventDelegate(device: CHCapabilityHost, delegate: CHPassCodeDelegate)
    fun unregisterEventDelegate(device: CHCapabilityHost, delegate: CHPassCodeDelegate)
}
