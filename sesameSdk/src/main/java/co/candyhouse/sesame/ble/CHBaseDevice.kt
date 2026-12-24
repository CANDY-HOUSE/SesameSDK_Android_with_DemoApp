package co.candyhouse.sesame.ble

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.annotation.Keep
import co.candyhouse.sesame.ble.CHBleManager.appContext
import co.candyhouse.sesame.ble.CHDevices.Companion.UNSET_BLE_TX_POWER_VALUE
import co.candyhouse.sesame.ble.CHDevices.Companion.UNSET_LOCK_UNLOCK_SWITCH_POINT
import co.candyhouse.sesame.ble.CHDevices.Companion.UNSET_SENSOR_DETECT_INTERVAL_MS
import co.candyhouse.sesame.ble.os2.sesame2.CHError
import co.candyhouse.sesame.utils.CHEmpty
import co.candyhouse.sesame.utils.CHResult
import co.candyhouse.sesame.utils.CHResultState
import co.candyhouse.sesame.utils.L
import co.candyhouse.sesame.utils.isInternetAvailable
import java.util.UUID

internal interface CHDeviceUtil {
    var advertisement: CHadv?//廣播
    var sesame2KeyData: CHDevice?//鑰匙的資料
    fun login(token: String? = null)
}

@Keep
@SuppressLint("MissingPermission")
internal abstract class CHBaseDevice : BleLink.Events {
    lateinit var productModel: CHProductModel
    lateinit var mSesameToken: ByteArray//第一次連線的時候從設備收亂數token準備驗證
    var delegate: CHDeviceStatusDelegate? = null
    var deviceId: UUID? = null
    var isRegistered: Boolean = true
        set(value) {
            field = value
            // 连上时设备还没注册，这条连接不会登录；设备被注册后断开，重连时才登录。
            if (value && deviceStatus == CHDeviceStatus.ReadyToRegister) disconnect {}
        }
    var rssi: Int? = 0
    var batteryPercentage: Int? = null
        set(value) {
            if (field != value) {
                field = value
                delegate?.onMechStatus(this as CHDevices)
            }
        }
    var bleTxPower: Byte = UNSET_BLE_TX_POWER_VALUE.toByte()
        set(value) {
            if (field != value) {
                field = value
            }
            if (this is CHDevices) {
                val device: CHDevices = this
                delegate?.onBleTxPowerReceive(device, device.bleTxPower)
            }
        }
    var sensorDetectIntervalMs: Short = UNSET_SENSOR_DETECT_INTERVAL_MS
        set(value) {
            if (field == value) return
            field = value
            if (this is CHDevices) {
                val device: CHDevices = this
                delegate?.onSensorDetectIntervalReceive(device, device.sensorDetectIntervalMs)
            }
        }
    private var lockUnlockSwitchPointValue: Short = UNSET_LOCK_UNLOCK_SWITCH_POINT
    var lockUnlockSwitchPoint: Short
        get() = lockUnlockSwitchPointValue
        set(value) {
            if (lockUnlockSwitchPointValue == value) return
            lockUnlockSwitchPointValue = value
            notifyLockUnlockSwitchPointChanged()
        }
    private var hasLockUnlockSwitchPointSettingValue: Boolean = false
    var hasLockUnlockSwitchPointSetting: Boolean
        get() = hasLockUnlockSwitchPointSettingValue
        set(value) {
            if (hasLockUnlockSwitchPointSettingValue == value) return
            hasLockUnlockSwitchPointSettingValue = value
            notifyLockUnlockSwitchPointChanged()
        }

    /** 当前的连接，只在蓝牙线程上读写。 */
    protected var link: BleLink? = null
    var isNeedAuthFromServer: Boolean? = false
    var mechStatus: CHSesameProtocolMechStatus? = null
        set(value) {
            if (field != value) {
                field = value
                delegate?.onMechStatus(this as CHDevices)
            }
        }

    var deviceStatus: CHDeviceStatus = CHDeviceStatus.NoBleSignal
        set(value) {
            if (field != value) {
                field = value

                if (this is CHDevices) {
                    val device: CHDevices = this
                    delegate?.onBleDeviceStatusChanged(device, device.deviceStatus)
                }
            }
        }
    var sesame2KeyData: CHDevice? = null
        set(value) {
            if (field != value) {
                field = value
                sesame2KeyData?.let {
                    deviceId = UUID.fromString(it.deviceUUID)!!
                    isNeedAuthFromServer = it.secretKey.startsWith("0000000000000000")
                }
            }
        }

    fun dropKey(result: CHResult<CHEmpty>) {
        CHBleSupport.keys.deleteByDeviceId(deviceId.toString()) { deleteResult ->
            when {
                deleteResult.isSuccess -> {
                    val deletedCount = deleteResult.getOrNull() ?: 0
                    if (deletedCount > 0) {
                        delegate = null
                        deviceStatus = CHDeviceStatus.NoBleSignal
                        (this as CHDevices).disconnect {}
                        this.sesame2KeyData = null
                    }
                    result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
                }

                deleteResult.isFailure -> {
                    result.invoke(Result.failure(deleteResult.exceptionOrNull()!!))
                }
            }
        }
    }

    protected open val linkSpec = BleLink.Spec(Sesame2Chars.uuidService01, Sesame2Chars.uuidChr02, Sesame2Chars.uuidChr03)

    open fun connect(result: CHResult<CHEmpty>) {
        if (CHBleManager.mScanning == CHScanStatus.BleClose) {
            val unauthorized = appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
            result.invoke(Result.failure(if (unauthorized) CHError.BleUnauth.value else CHError.BlePoweroff.value))
            return
        }
        BleThread.post {
            if (link != null) return@post result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            val device = (this as CHDeviceUtil).advertisement?.device
            if (device == null || deviceStatus != CHDeviceStatus.ReceivedAdV) return@post result.invoke(Result.failure(CHError.Noble.value))
            if (isNeedAuthFromServer == true && !isInternetAvailable()) {
                deviceStatus = CHDeviceStatus.WaitingForAuth
                return@post result.invoke(Result.failure(CHError.NetWorkError.value))
            }
            deviceStatus = CHDeviceStatus.BleConnecting
            val link = BleLink(device, linkSpec, this)
            this.link = link
            link.open()
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
            // 连上后限时登录：超时就断开，等下一条广播重连，否则这条连接会一直占着设备。
            BleThread.schedule(LOGIN_TIMEOUT_MS) {
                if (this.link === link && deviceStatus in setOf(CHDeviceStatus.BleConnecting, CHDeviceStatus.DiscoverServices, CHDeviceStatus.BleLogining)) link.close()
            }
        }
    }

    open fun disconnect(result: CHResult<CHEmpty>) {
        BleThread.post {
            link?.close()
            result.invoke(Result.success(CHResultState.CHResultStateBLE(CHEmpty())))
        }
    }

    /** 访客钥匙没有密钥，由云端签名后登录。签不出或登录不了就断开，等下一条广播重连。 */
    protected fun loginWithServerSign(token: String) {
        val signing = link
        CHBleSupport.backend.signGuestKey(deviceId.toString().uppercase(), token, sesame2KeyData!!.secretKey) { signed ->
            BleThread.post {
                // 签名期间连接断了或换了，这次签名作废，等重连后再签。
                if (link !== signing) return@post
                try {
                    (this as CHDeviceUtil).login(signed.getOrThrow().data)
                } catch (e: Exception) {
                    L.e("CHBaseDevice", "guest key login failed", e)
                    link?.close()
                }
            }
        }
    }

    /** 注册没有完成，连接还在就回到可重试的状态。 */
    protected fun failRegistration(error: Throwable, result: CHResult<CHEmpty>) {
        if (deviceStatus == CHDeviceStatus.Registering) deviceStatus = CHDeviceStatus.ReadyToRegister
        result.invoke(Result.failure(error))
    }

    /** 设备没有接受注册：断开，重连后换新的会话再注册。 */
    protected fun rejectRegistration(error: Throwable, result: CHResult<CHEmpty>) {
        failRegistration(error, result)
        link?.close()
    }

    /** 本条连接上要发的指令立即失败，加解密状态作废。 */
    protected abstract fun onLinkEnded()

    override fun onLinkDiscovering() {
        deviceStatus = CHDeviceStatus.DiscoverServices
    }

    override fun onLinkReady() {}

    // 状态回到无信号时，下一条广播必须能重新连接，所以最后才清广播。
    override fun onLinkClosed() {
        link = null
        onLinkEnded()
        (this as CHDeviceUtil).advertisement = null
    }

    protected fun updateLockUnlockSwitchPointSetting(point: Short) {
        if (hasLockUnlockSwitchPointSettingValue && lockUnlockSwitchPointValue == point) return
        lockUnlockSwitchPointValue = point
        hasLockUnlockSwitchPointSettingValue = true
        notifyLockUnlockSwitchPointChanged()
    }

    private fun notifyLockUnlockSwitchPointChanged() {
        if (this is CHDevices) {
            val device: CHDevices = this
            delegate?.onLockUnlockSwitchPointReceive(device, device.lockUnlockSwitchPoint)
        }
    }


    companion object {
        private const val LOGIN_TIMEOUT_MS = 15_000L
        const val COMMAND_TIMEOUT_MS = 30_000L
    }
}

internal fun <T> CHDevices.isBleAvailable(result: CHResult<T>): Boolean {
    if (appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
        if (CHBleManager.mScanning == CHScanStatus.BleClose) {
            result.invoke(Result.failure(CHError.BleUnauth.value))
            return false
        }
    }
    if (CHBleManager.mScanning == CHScanStatus.BleClose) {
        result.invoke(Result.failure(CHError.BlePoweroff.value))
        return false
    }
    if (deviceStatus.value == CHDeviceLoginStatus.unlogined) {
        result.invoke(Result.failure(CHError.SesameUnlogin.value))
        return false
    }
    return true
}
