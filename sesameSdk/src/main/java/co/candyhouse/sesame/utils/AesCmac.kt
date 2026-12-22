package co.candyhouse.sesame.utils

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** AES-CMAC（RFC 4493），用于设备登录时由密钥和设备随机数算出会话认证码。 */
internal class AesCmac(key: ByteArray, private val tagSize: Int) {
    private val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
    private val subKey1 = double(aes.doFinal(ByteArray(BLOCK)))
    private val subKey2 = double(subKey1)

    fun computeMac(data: ByteArray): ByteArray {
        val blocks = maxOf(1, (data.size + BLOCK - 1) / BLOCK)
        val tail = data.copyOfRange((blocks - 1) * BLOCK, data.size)
        val last = if (tail.size == BLOCK) {
            xor(tail, subKey1)
        } else {
            xor(tail + 0x80.toByte() + ByteArray(BLOCK - tail.size - 1), subKey2)
        }
        var state = ByteArray(BLOCK)
        for (i in 0 until blocks - 1) {
            state = aes.doFinal(xor(state, data.copyOfRange(i * BLOCK, (i + 1) * BLOCK)))
        }
        return aes.doFinal(xor(state, last)).copyOf(tagSize)
    }

    private companion object {
        const val BLOCK = 16

        fun xor(a: ByteArray, b: ByteArray) = ByteArray(BLOCK) { (a[it].toInt() xor b[it].toInt()).toByte() }

        fun double(block: ByteArray): ByteArray {
            val out = ByteArray(BLOCK) { ((block[it].toInt() shl 1) or (if (it < BLOCK - 1) (block[it + 1].toInt() and 0xff) ushr 7 else 0)).toByte() }
            if (block[0] < 0) out[BLOCK - 1] = (out[BLOCK - 1].toInt() xor 0x87).toByte()
            return out
        }
    }
}
