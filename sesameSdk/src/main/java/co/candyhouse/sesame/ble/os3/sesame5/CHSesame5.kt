package co.candyhouse.sesame.ble.os3.sesame5

import co.candyhouse.sesame.ble.CHSesameOS3Lock
import co.candyhouse.sesame.ble.CHSesameProtocolMechStatus
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.bytesToShort
import co.candyhouse.sesame.utils.bytesToUShort

interface CHSesame5 : CHSesameOS3Lock {
    var mechSetting: CHSesame5MechSettings?
    var opsSetting: CHSesame5OpsSettings?
    fun lock(historytag: ByteArray? = null, result: CHResult<CHEmpty>)
    fun unlock(historytag: ByteArray? = null, result: CHResult<CHEmpty>)
    fun toggle(historytag: ByteArray? = null, result: CHResult<CHEmpty>)
    fun magnet(result: CHResult<CHEmpty>)
    fun configureLockPosition(lockTarget: Short, unlockTarget: Short, result: CHResult<CHEmpty>)
    fun autolock(delay: Int, result: CHResult<Int>)
    fun opSensorControl(isEnable: Int, result: CHResult<Int>)
    fun sendAdvProductTypeCommand(data: ByteArray, result: CHResult<CHEmpty>)
}

class CHSesame5MechStatus(override val data: ByteArray) : CHSesameProtocolMechStatus {
    override val position: Short = bytesToShort(data[4], data[5])
    override val target: Short? = if ((bytesToShort(data[2], data[3]).toInt() == -32768)) null else bytesToShort(data[2], data[3])
    private val flags = data[6].toInt()
    override var isInLockRange: Boolean = flags and 2 > 0
}

class CHSesame5MechSettings(data: ByteArray) {
    var lockPosition: Short = bytesToShort(data[0], data[1])
    var unlockPosition: Short = bytesToShort(data[2], data[3])
    var autoLockSecond: Short = bytesToShort(data[4], data[5])
}

class CHSesame5OpsSettings(data: ByteArray) {
    var opsLockSecond: UShort = bytesToUShort(data[0], data[1])
}
