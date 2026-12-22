package co.candyhouse.sesame.ble.os3.bot2

import android.annotation.SuppressLint
import co.candyhouse.sesame.ble.CHDeviceStatus
import co.candyhouse.sesame.ble.DeviceSegmentType
import co.candyhouse.sesame.ble.NSError
import co.candyhouse.sesame.ble.SSM3PublishPayload
import co.candyhouse.sesame.ble.SesameItemCode
import co.candyhouse.sesame.ble.SesameResultCode
import co.candyhouse.sesame.ble.historyTagBLE
import co.candyhouse.sesame.ble.isBleAvailable
import co.candyhouse.sesame.ble.os3.base.CHSesameOS3LockBase
import co.candyhouse.sesame.ble.os3.base.SesameOS3Payload
import co.candyhouse.sesame.ble.os3.sesame5.CHSesame5MechStatus
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.L
import co.candyhouse.sesame.utils.toHexString

@SuppressLint("MissingPermission")
internal class CHSesameBot2Device : CHSesameOS3LockBase(), CHSesameBot2 {

    override var scripts: CHSesamebot2Status =
        CHSesamebot2Status(curIdx = 0u, eventLength = 0u, events = emptyList())

    private val scriptNameListLock = Any()
    private var scriptNameListInFlight = false
    private val pendingScriptNameListResults = mutableListOf<CHResult<CHSesamebot2Status>>()

    override fun click(index: UByte?, historytag: ByteArray?, result: CHResult<CHEmpty>) {
        var itemCode = SesameItemCode.click
        if (index != null) {
            itemCode = SesameItemCode.values().find {
                it.value == (SesameItemCode.BOT2_ITEM_CODE_RUN_SCRIPT_0.value + index).toUByte()
            } ?: SesameItemCode.click
        }


        if (!isBleAvailable(result)) return

        sendCommand(
            SesameOS3Payload(itemCode.value, historyTagBLE(historytag)),
            DeviceSegmentType.cipher
        ) { res ->
            if (res.cmdResultCode != SesameResultCode.success.value) {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
                return@sendCommand
            }
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun sendClickScript(index: UByte, script: ByteArray, result: CHResult<CHEmpty>) {
        if (!isBleAvailable(result)) return

        val sendData = byteArrayOf(index.toByte()) + script
        sendCommand(
            SesameOS3Payload(SesameItemCode.BOT2_ITEM_CODE_EDIT_SCRIPT.value, sendData),
            DeviceSegmentType.cipher
        ) { res ->
            if (res.cmdResultCode != SesameResultCode.success.value) {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
                return@sendCommand
            }
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun selectScript(index: UByte, result: CHResult<CHEmpty>) {
        if (!isBleAvailable(result)) return
        L.d("selectScript", "[bot2]select[index:$index]")
        sendCommand(
            SesameOS3Payload(SesameItemCode.SCRIPT_SELECT.value, byteArrayOf(index.toByte())),
            DeviceSegmentType.cipher
        ) { res ->
            if (res.cmdResultCode != SesameResultCode.success.value) {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
                return@sendCommand
            }
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun getCurrentScript(index: UByte?, result: CHResult<CHSesamebot2Event>) {
        if (!isBleAvailable(result)) return

        val idx = index?.let { byteArrayOf(it.toByte()) } ?: byteArrayOf()
        sendCommand(
            SesameOS3Payload(SesameItemCode.SCRIPT_CURRENT.value, idx),
            DeviceSegmentType.cipher
        ) { res ->
            if (res.cmdResultCode == SesameResultCode.success.value) {
                val resp = CHSesamebot2Event.fromByteArray(res.payload)
                if (resp != null) {
                    result.invoke(Result.success(CHResultState.CHResultStateBLE(resp)))
                } else {
                    result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
                }
            } else {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
            }
        }
    }

    override fun getScriptNameList(result: CHResult<CHSesamebot2Status>) {
        L.d("getScriptNameList", "[send]getScriptNameList")
        if (!isBleAvailable(result)) {
            result.invoke(Result.failure(NSError("ble_unavailable", "SCRIPT_NAME_LIST", -2)))
            return
        }

        synchronized(scriptNameListLock) {
            pendingScriptNameListResults.add(result)
            if (scriptNameListInFlight) {
                L.d("getScriptNameList", "getScriptNameList merged (inFlight)")
                return
            }
            scriptNameListInFlight = true
        }

        sendCommand(
            SesameOS3Payload(SesameItemCode.SCRIPT_NAME_LIST.value, byteArrayOf()),
            DeviceSegmentType.cipher
        ) { res ->
            val callbacks: List<CHResult<CHSesamebot2Status>> = synchronized(scriptNameListLock) {
                scriptNameListInFlight = false
                val copy = pendingScriptNameListResults.toList()
                pendingScriptNameListResults.clear()
                copy
            }

            if (res.cmdResultCode == SesameResultCode.success.value) {
                val payload = res.payload
                L.d("getScriptNameList", "SCRIPT_NAME_LIST payload=${payload.toHexString()}")
                val status = CHSesamebot2Status.fromByteArray(payload)
                if (status != null) {
                    scripts = status
                    callbacks.forEach { cb ->
                        cb.invoke(Result.success(CHResultState.CHResultStateBLE(status)))
                    }
                } else {
                    callbacks.forEach { cb ->
                        cb.invoke(Result.failure(NSError("parse_failed", "SCRIPT_NAME_LIST", -1)))
                    }
                }
            } else {
                callbacks.forEach { cb ->
                    cb.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
                }
            }
        }
    }

    override fun handleDevicePublish(receivePayload: SSM3PublishPayload) {
        when (receivePayload.cmdItCode) {
            SesameItemCode.mechStatus.value -> {
                mechStatus = when (receivePayload.payload.size) {
                    7 -> CHSesame5MechStatus(receivePayload.payload)
                    3 -> CHSesameBot2MechStatus(receivePayload.payload)
                    else -> mechStatus
                }
                if (mechStatus != null) {
                    deviceStatus = if (mechStatus!!.isInLockRange) CHDeviceStatus.Locked else CHDeviceStatus.Unlocked
                    reportBatteryData(receivePayload.payload.sliceArray(0..1).toHexString())
                }
            }
        }
    }
}
