package co.candyhouse.sesame.ble.os3.biometric.capability.baseCapable

/**
 *
 *
 * @author frey on 2026/3/31
 */
interface CHEventHandlerHost {
    fun addEventHandler(handler: CHEventHandler)
    fun removeEventHandler(handler: CHEventHandler)
}
