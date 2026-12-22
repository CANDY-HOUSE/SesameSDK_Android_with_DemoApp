package co.candyhouse.sesame.ble.os3.biometric

import androidx.lifecycle.LiveData
import co.candyhouse.sesame.ble.CHDevices
import co.candyhouse.sesame.ble.CHSesameConnector
import co.candyhouse.sesame.ble.os3.biometric.capability.baseCapable.CHCapabilityHost
import co.candyhouse.sesame.ble.os3.biometric.parseData.CHRemoteNanoTriggerSettings
import co.candyhouse.sesame.utils.Event

/**
 * 统一的生物识别设备接口
 *
 * @author frey on 2025/8/18
 */
interface CHSesameBiometricDevice : CHSesameConnector, CHCapabilityHost {
    val deviceType: BiometricDeviceType
    var triggerDelaySetting: CHRemoteNanoTriggerSettings?

    fun supportedCapabilities(): Set<BiometricCapability>
    fun login(token: String?)
    fun getSSM2KeysLiveData(): LiveData<Map<String, ByteArray>>?
    fun getSSM2SlotFullLiveData(): LiveData<Event<Boolean>>?
    fun getSSM2SupportLiveData(): LiveData<Event<Boolean>>?
    fun getRadarReceiveLiveData(): LiveData<Event<ByteArray>>?
}

// 设备支持的能力
enum class BiometricCapability {
    CARD, FINGERPRINT, PASSCODE, FACE, PALM
}

enum class BiometricDeviceType {
    OPEN_SENSOR,
    OPEN_SENSOR_2,
    REMOTE,
    SESAME_TOUCH,
    SESAME_TOUCH_PRO,
    SESAME_FACE,
    SESAME_FACE_PRO,
    SESAME_FACE_AI,
    SESAME_FACE_PRO_AI,
}

object DeviceProfiles {
    val SESAME_TOUCH = setOf(BiometricCapability.CARD, BiometricCapability.FINGERPRINT)
    val SESAME_TOUCH_PRO = setOf(BiometricCapability.FINGERPRINT, BiometricCapability.PASSCODE, BiometricCapability.CARD)
    val SESAME_FACE = setOf(BiometricCapability.CARD, BiometricCapability.FINGERPRINT, BiometricCapability.PALM, BiometricCapability.FACE)
    val SESAME_FACE_AI = setOf(BiometricCapability.PALM, BiometricCapability.FACE)
    val SESAME_FACE_PRO = setOf(
        BiometricCapability.PASSCODE,
        BiometricCapability.CARD,
        BiometricCapability.FINGERPRINT,
        BiometricCapability.PALM,
        BiometricCapability.FACE
    )
    val SESAME_FACE_PRO_AI = setOf(BiometricCapability.PASSCODE, BiometricCapability.PALM, BiometricCapability.FACE)
}

fun CHDevices.isRemote(): Boolean {
    return this is CHSesameBiometricDevice && deviceType == BiometricDeviceType.REMOTE
}
