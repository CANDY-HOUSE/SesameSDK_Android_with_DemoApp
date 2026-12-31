package co.candyhouse.sesame.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import co.candyhouse.sesame.ble.CHBleManager.appContext
import co.candyhouse.sesame.utils.L
import java.util.UUID

/** 所有连接、指令表和设备状态都只在这一条线程上改动。 */
internal object BleThread {
    private val handler = Handler(HandlerThread("SesameBle").apply { start() }.looper)

    fun post(block: () -> Unit) {
        if (handler.looper.isCurrentThread) block() else handler.post(block)
    }

    fun schedule(delayMs: Long, block: () -> Unit): () -> Unit {
        val task = Runnable(block)
        handler.postDelayed(task, delayMs)
        return { handler.removeCallbacks(task) }
    }
}

/**
 * 一条 GATT 连接：连接、发现服务、订阅、分包收发和收尾都在这里。
 * GATT 操作一次只做一个，上一个的回调到了才做下一个；一条连接只在 [finish] 收尾一次。
 */
@SuppressLint("MissingPermission")
internal class BleLink(
    private val device: BluetoothDevice,
    private val spec: Spec,
    private val events: Events,
) {
    class Spec(val service: UUID, val write: UUID, val notify: UUID, val mtu: Int? = null, val writeWithoutResponse: Boolean = false)

    interface Events {
        fun onLinkDiscovering()
        fun onLinkReady()
        fun onLinkSegment(type: DeviceSegmentType, data: ByteArray)
        fun onLinkClosed()
    }

    private var gatt: BluetoothGatt? = null
    private var writer: BluetoothGattCharacteristic? = null
    private var notifier: BluetoothGattCharacteristic? = null
    private val receiver = SesameBleReceiver()
    private val outbox = ArrayDeque<ByteArray>()
    private var writing = false
    private var busySince = 0L
    private var ready = false
    private var awaitingMtu = false
    private var closing = false
    private var finished = false

    fun open() = BleThread.post {
        if (!busy.add(device.address)) {
            finished = true
            events.onLinkClosed()
            return@post
        }
        gatt = device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE) ?: return@post finish()
        BleThread.schedule(SETUP_TIMEOUT_MS) { if (!ready) close() }
    }

    /** 连接没在收尾。只在蓝牙线程上读。 */
    val isOpen get() = !closing && !finished

    /**
     * 只在蓝牙线程上调用。返回 false 表示连接已在收尾，没有发出。
     * 订阅还没确认时先排队：设备在订阅生效时就推送 INITIAL，登录指令可能早于订阅回调。
     */
    fun send(type: DeviceSegmentType, data: ByteArray): Boolean {
        if (!isOpen) return false
        val transmit = SesameBleTransmit(type, data)
        while (true) outbox.addLast(transmit.getChunk() ?: break)
        flush()
        return true
    }

    /** 主动断开。已订阅的先关掉通知：ESP32-C3 的固件不这样做收不到断线事件。 */
    fun close() = BleThread.post {
        if (closing || finished) return@post
        closing = true
        outbox.clear()
        val gatt = gatt
        val notifier = notifier
        if (gatt == null || !ready || notifier == null || !CHBleManager.bluetoothAdapter.isEnabled) return@post finish()
        gatt.setCharacteristicNotification(notifier, false)
        if (!writeDescriptor(gatt, notifier, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)) return@post finish()
        BleThread.schedule(DISABLE_NOTIFY_TIMEOUT_MS) { finish() }
    }

    private fun finish() {
        if (finished) return
        finished = true
        closing = true
        ready = false
        outbox.clear()
        gatt?.let {
            it.disconnect()
            it.close()
        }
        gatt = null
        writer = null
        notifier = null
        busy.remove(device.address)
        events.onLinkClosed()
    }

    private fun flush() {
        if (!ready) return
        val gatt = gatt ?: return
        val writer = writer ?: return
        if (writing) return
        val chunk = outbox.firstOrNull() ?: return
        val sent = try {
            write(gatt, writer, chunk)
        } catch (e: RuntimeException) {
            // 系统蓝牙进程重启后，Android 13 起在旧连接上写会抛异常：这条连接已不可用，不再重试。
            L.e("BleLink", "write on dead link ${device.address}", e)
            return finish()
        }
        if (sent) {
            outbox.removeFirst()
            writing = true
            busySince = 0L
            return
        }
        // 系统的发送缓冲满了：稍后再试，超过上限说明连接已不可用。
        val now = System.currentTimeMillis()
        if (busySince == 0L) busySince = now
        if (now - busySince > WRITE_BUSY_LIMIT_MS) {
            L.e("BleLink", "write stuck, closing ${device.address}")
            return close()
        }
        BleThread.schedule(WRITE_RETRY_MS) { flush() }
    }

    @Suppress("DEPRECATION")
    private fun write(gatt: BluetoothGatt, writer: BluetoothGattCharacteristic, chunk: ByteArray): Boolean {
        val type = if (spec.writeWithoutResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else writer.writeType
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return gatt.writeCharacteristic(writer, chunk, type) == BluetoothStatusCodes.SUCCESS
        }
        writer.writeType = type
        writer.value = chunk
        return gatt.writeCharacteristic(writer)
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptor(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        val descriptor = characteristic.getDescriptor(CCCD) ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return try {
                gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } catch (e: RuntimeException) {
                L.e("BleLink", "write descriptor on dead link ${device.address}", e)
                false
            }
        }
        descriptor.value = value
        return gatt.writeDescriptor(descriptor)
    }

    private fun discover(gatt: BluetoothGatt) {
        events.onLinkDiscovering()
        if (!gatt.discoverServices()) finish()
    }

    private fun subscribe(gatt: BluetoothGatt) {
        val service = gatt.getService(spec.service) ?: return finish()
        // 2022-12 到 2025-02 出厂的固件里，同一个服务下有两个 UUID 相同的写入特征值：前一个是占位（写进去只回确认、不处理），
        // 后一个才有效。getCharacteristic 取的是第一个，所以要取最后一个。
        writer = service.characteristics.lastOrNull { it.uuid == spec.write } ?: return finish()
        val notifier = service.getCharacteristic(spec.notify) ?: return finish()
        this.notifier = notifier
        if (!gatt.setCharacteristicNotification(notifier, true)) return finish()
        if (!writeDescriptor(gatt, notifier, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) finish()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) = BleThread.post {
            if (gatt !== this@BleLink.gatt || finished) return@post
            if (newState != BluetoothProfile.STATE_CONNECTED) return@post finish()
            if (closing) return@post
            val mtu = spec.mtu
            // iOS 由系统协商 MTU，Android 要自己请求，否则刷卡机类设备的长回包会被截断。
            awaitingMtu = mtu != null && gatt.requestMtu(mtu)
            if (!awaitingMtu) discover(gatt)
        }

        // 同一设备上其他客户端（如 DFU）协商 MTU 也会回调到这里，只认自己发起的那次。
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) = BleThread.post {
            if (gatt !== this@BleLink.gatt || closing || !awaitingMtu) return@post
            awaitingMtu = false
            discover(gatt)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = BleThread.post {
            if (gatt !== this@BleLink.gatt || closing) return@post
            if (status != BluetoothGatt.GATT_SUCCESS) return@post finish()
            subscribe(gatt)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = BleThread.post {
            if (gatt !== this@BleLink.gatt) return@post
            if (closing) return@post finish()
            if (status != BluetoothGatt.GATT_SUCCESS) return@post finish()
            ready = true
            events.onLinkReady()
            flush()
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = BleThread.post {
            if (gatt !== this@BleLink.gatt) return@post
            writing = false
            if (status != BluetoothGatt.GATT_SUCCESS) return@post close()
            flush()
        }

        // Android 13 起系统两个回调都会调，只实现旧的这个，所有版本都会走到。
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") val value = characteristic.value?.copyOf() ?: return
            BleThread.post {
                if (gatt !== this@BleLink.gatt || closing) return@post
                try {
                    val segment = receiver.feed(value) ?: return@post
                    events.onLinkSegment(segment.first, segment.second)
                } catch (e: Exception) {
                    // 解不开或解析不了的包跳过。所有设备共用一条线程，一台的数据有误不能让其他设备跟着崩溃。
                    L.e("BleLink", "bad data from ${device.address}", e)
                }
            }
        }
    }

    companion object {
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val SETUP_TIMEOUT_MS = 10_000L
        private const val DISABLE_NOTIFY_TIMEOUT_MS = 500L
        private const val WRITE_RETRY_MS = 10L
        private const val WRITE_BUSY_LIMIT_MS = 2_000L

        /** 还没收尾的连接地址。同一台设备的上一条连接收尾前不开新连接。 */
        private val busy = mutableSetOf<String>()
    }
}
