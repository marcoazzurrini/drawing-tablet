package io.marco.slate

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun pairingKey(code: String): SecretKeySpec {
    val bytes = Base64.getUrlDecoder().decode(code)
    require(bytes.size == 16)
    return SecretKeySpec(bytes, "AES")
}

private const val GCM = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
internal const val ACK_BYTES = 36
internal const val REPLY_BYTES = 61

internal fun hello() = ByteArray(17).also {
    SecureRandom().nextBytes(it)
    it[0] = 3
}

private fun open(cipher: Cipher, key: SecretKeySpec, data: ByteArray, size: Int, aad: ByteArray? = null): ByteArray? {
    if (data.size < size) return null
    return try {
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, IV_BYTES))
        if (aad != null) cipher.updateAAD(aad)
        cipher.doFinal(data, IV_BYTES, size - IV_BYTES)
    } catch (_: GeneralSecurityException) { null }
}

internal fun challenge(key: SecretKeySpec, hello: ByteArray, reply: ByteArray, length: Int): ByteArray? {
    if (length != REPLY_BYTES || hello.size != 17) return null
    val plain = open(Cipher.getInstance(GCM), key, reply, length) ?: return null
    if (!plain.copyOfRange(0, 17).contentEquals(hello)) return null
    return plain.copyOfRange(17, 33)
}

// Owned by the receive thread. Only authenticated progress extends the timeout.
internal class Acknowledgements(private val key: SecretKeySpec, private val challenge: ByteArray) {
    private val cipher = Cipher.getInstance(GCM)
    private var last = 0L

    fun accept(data: ByteArray, length: Int, sent: Long): Boolean {
        if (length != ACK_BYTES) return false
        val plain = open(cipher, key, data, length, challenge) ?: return false
        val number = ByteBuffer.wrap(plain).long
        if (number <= last || number > sent) return false
        last = number
        return true
    }
}

// Single writer. DatagramSocket.send consumes packet synchronously, so the
// next sample can reuse both buffers. Always initialize GCM with a fresh IV.
internal class SampleEncoder(private val key: SecretKeySpec, private val challenge: ByteArray) {
    private val cipher = Cipher.getInstance(GCM)
    private val plain = ByteBuffer.allocate(26)
    val packet = ByteArray(54)
    @Volatile var sequence = 0L
        private set
    private var stroke = 0
    var last = Point()
        private set

    fun encode(point: Point) {
        if (point.state == 2 && last.state != 2) stroke++
        last = point
        plain.clear()
        plain.putLong(++sequence).putInt(stroke).put(point.state.toByte())
            .putFloat(point.x).putFloat(point.y).putFloat(point.pressure).put(if (point.side) 1 else 0)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(challenge)
        val iv = cipher.iv
        check(iv.size == IV_BYTES)
        iv.copyInto(packet)
        check(cipher.doFinal(plain.array(), 0, plain.capacity(), packet, IV_BYTES) == packet.size - IV_BYTES)
    }
}
