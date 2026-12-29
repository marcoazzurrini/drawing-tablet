package io.marco.slate

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class Pairing(val host: String, val code: String) {
    override fun toString() = "Pairing(redacted)"
}

// Serialize reads, migrations and writes across Activity recreation. The
// non-exportable wrapping key is only used at setup, never per pen sample.
internal class PairingStore(private val context: Context) {
    private companion object {
        val io = Executors.newSingleThreadExecutor()
        const val ALIAS = "slate-pairing"
        const val PROVIDER = "AndroidKeyStore"
        const val GCM = "AES/GCM/NoPadding"
    }

    private val prefs by lazy { context.getSharedPreferences("pair", Context.MODE_PRIVATE) }

    fun load(done: (Result<Pairing?>) -> Unit) {
        io.execute {
            val result = runCatching { read() }
            context.mainExecutor.execute { done(result) }
        }
    }

    fun save(pairing: Pairing, done: (Boolean) -> Unit) {
        io.execute {
            val saved = runCatching { write(pairing) }.isSuccess
            context.mainExecutor.execute { done(saved) }
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    private fun read(): Pairing? {
        val host = prefs.getString("pairedHost", null) ?: return null
        val wrapped = prefs.getString("wrappedKey", null)
        if (wrapped == null) {
            val legacy = prefs.getString("pairedKey", null) ?: return null
            return Pairing(host, legacy).also { write(it) }
        }
        val data = Base64.getDecoder().decode(wrapped)
        require(data.size == 44)
        val cipher = Cipher.getInstance(GCM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(host.toByteArray())
        val raw = cipher.doFinal(data, 12, 32)
        return Pairing(host, Base64.getUrlEncoder().withoutPadding().encodeToString(raw))
    }

    private fun write(pairing: Pairing) {
        val cipher = Cipher.getInstance(GCM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(pairing.host.toByteArray())
        val data = cipher.iv + cipher.doFinal(pairingKey(pairing.code).encoded)
        check(data.size == 44)
        check(prefs.edit().clear().putString("pairedHost", pairing.host)
            .putString("wrappedKey", Base64.getEncoder().encodeToString(data)).commit())
    }
}
