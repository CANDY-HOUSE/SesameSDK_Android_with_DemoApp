package co.candyhouse.sesame.ble.os3.bike2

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
import co.candyhouse.sesame.utils.toHexString

@SuppressLint("MissingPermission")
internal open class CHSesameBike2Device : CHSesameOS3LockBase(), CHSesameBike2 {

    override fun unlock(historytag: ByteArray?, result: CHResult<CHEmpty>) {
        if (!isBleAvailable(result)) return
        sendCommand(
            SesameOS3Payload(SesameItemCode.unlock.value, historyTagBLE(historytag)),
            DeviceSegmentType.cipher
        ) { res ->
            if (res.cmdResultCode != SesameResultCode.success.value) {
                result.invoke(Result.failure(NSError(res.cmdResultCode.toString(), "CBCentralManager", res.cmdResultCode.toInt())))
                return@sendCommand
            }
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    override fun handleDevicePublish(receivePayload: SSM3PublishPayload) {
        when (receivePayload.cmdItCode) {
            SesameItemCode.mechStatus.value -> {
                mechStatus = when (receivePayload.payload.size) {
                    7 -> CHSesame5MechStatus(receivePayload.payload)
                    3 -> CHSesameBike2MechStatus(receivePayload.payload)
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
