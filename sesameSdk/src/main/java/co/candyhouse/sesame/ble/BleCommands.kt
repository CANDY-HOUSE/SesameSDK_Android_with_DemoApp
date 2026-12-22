package co.candyhouse.sesame.ble

/**
 * 一条连接上的指令表。每条指令只回一次：设备的回包，或超时、断线时的 null。
 * 同一指令码同时只有一条在途，后来的排队；serial 时所有指令共用一条在途（OS2 的回包按顺序对应请求）。
 * 只在蓝牙线程上调用。
 */
internal class BleCommands<R : Any>(
    private val serial: Boolean,
    private val timeoutMs: Long,
    private val schedule: (Long, () -> Unit) -> () -> Unit,
) {
    private class Entry<R>(val key: UByte, val send: () -> Boolean, val done: (R?) -> Unit) {
        var cancel: () -> Unit = {}
    }

    private val waiting = ArrayDeque<Entry<R>>()
    private val inFlight = LinkedHashMap<UByte, Entry<R>>()

    /** send 返回 false 表示没能发出，这条指令立即以 null 结束。 */
    fun submit(key: UByte, send: () -> Boolean, done: (R?) -> Unit) {
        waiting.addLast(Entry(key, send, done))
        pump()
    }

    /** 交给在途的指令；没有对应的在途指令时返回 false。 */
    fun resolve(key: UByte, result: R): Boolean {
        val entry = (if (serial) inFlight.values.firstOrNull() else inFlight[key]) ?: return false
        inFlight.remove(entry.key)
        entry.cancel()
        entry.done(result)
        pump()
        return true
    }

    fun failAll() {
        val all = inFlight.values + waiting
        inFlight.clear()
        waiting.clear()
        all.forEach {
            it.cancel()
            it.done(null)
        }
    }

    private fun pump() {
        while (true) {
            val next = waiting.firstOrNull { if (serial) inFlight.isEmpty() else it.key !in inFlight } ?: return
            waiting.remove(next)
            inFlight[next.key] = next
            next.cancel = schedule(timeoutMs) { expire(next) }
            if (!next.send()) {
                next.cancel()
                expire(next)
            }
        }
    }

    private fun expire(entry: Entry<R>) {
        if (inFlight[entry.key] !== entry) return
        inFlight.remove(entry.key)
        entry.done(null)
        pump()
    }
}
