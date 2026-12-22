package co.candyhouse.sesame.ble.os3.biometric.capability.passcode

import co.candyhouse.sesame.ble.CHDevices
import co.candyhouse.sesame.ble.SSM3PublishPayload
import co.candyhouse.sesame.ble.SesameItemCode
import co.candyhouse.sesame.ble.os3.biometric.capability.baseCapable.CHEventHandler
import co.candyhouse.sesame.ble.os3.biometric.parseData.CHSesameTouchCard

class CHPassCodeEventHandler(private val delegate: CHPassCodeDelegate?) : CHEventHandler {
    @OptIn(ExperimentalStdlibApi::class)
    override fun handleEvent(device: CHDevices, payload: SSM3PublishPayload): Boolean {
        if (delegate == null) return false

        when (payload.cmdItCode) {
            SesameItemCode.SSM_OS3_PASSCODE_CHANGE.value -> {
                val card = CHSesameTouchCard(payload.payload)
                delegate.onKeyBoardChanged(device, card.cardID, card.cardName, card.cardType)
                return true
            }

            SesameItemCode.SSM_OS3_PASSCODE_NOTIFY.value -> {
                var cardDataSize = 0
                var cards = payload.payload
                var card: CHSesameTouchCard
                do {
                    cards = cards.drop(cardDataSize).toByteArray()
                    if (cards.isEmpty()) break
                    card = CHSesameTouchCard(cards)
                    cardDataSize = 1 + 1 + card.idLength + 1 + card.nameLength
                    delegate.onKeyBoardReceive(device, card.cardID, card.cardName, card.cardType)
                } while ((cards.isNotEmpty()))
                return true
            }

            SesameItemCode.SSM_OS3_PASSCODE_FIRST.value -> {
                delegate.onKeyBoardReceiveStart(device)
                return true
            }

            SesameItemCode.SSM_OS3_PASSCODE_LAST.value -> {
                delegate.onKeyBoardReceiveEnd(device)
                return true
            }

            SesameItemCode.SSM_OS3_PASSCODE_MODE_SET.value -> {
                delegate.onKeyBoardModeChange(device, payload.payload[0])
                return true
            }

            SesameItemCode.SSM_OS3_PASSCODE_DELETE.value -> {
                val pwdIDLen = payload.payload[2].toInt()
                val pwdID = payload.payload.sliceArray(3..pwdIDLen + 2).toHexString()
                delegate.onKeyBoardDelete(device, pwdID)
                return true
            }

            else -> return false
        }
    }
}
