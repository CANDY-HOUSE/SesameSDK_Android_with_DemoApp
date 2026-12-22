package co.candyhouse.sesame.ble.os3.bike2

import co.candyhouse.sesame.ble.CHSesameOS3Lock
import co.candyhouse.sesame.ble.CHSesameProtocolMechStatus
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult

interface CHSesameBike2 : CHSesameOS3Lock {
    fun unlock(historytag: ByteArray? = null, result: CHResult<CHEmpty>)
}

class CHSesameBike2MechStatus(override val data: ByteArray) : CHSesameProtocolMechStatus {
    private val flags = data[2].toInt()
    override var isInLockRange: Boolean = flags and 2 > 0
}
