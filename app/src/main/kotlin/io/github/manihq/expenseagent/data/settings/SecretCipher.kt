package io.github.manihq.expenseagent.data.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts small secrets (the LLM API key) for storage. Blocking; call on IO. */
interface SecretCipher {
    fun encrypt(plaintext: String): String

    /** @throws GeneralSecurityException if the value was tampered with or the key is gone. */
    fun decrypt(ciphertext: String): String
}

/**
 * AES-256-GCM. Output: base64(version byte, 12-byte random IV, ciphertext + 16-byte tag).
 * The associated data ties a ciphertext to its purpose, so it can't be swapped in for
 * another encrypted value.
 */
class AesGcmSecretCipher(
    private val associatedData: ByteArray = DEFAULT_AAD,
    private val keyProvider: () -> SecretKey,
) : SecretCipher {

    override fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider()) // the provider picks a fresh random IV
        cipher.updateAAD(associatedData)
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "Unexpected IV size ${iv.size}" }
        val sealed = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(byteArrayOf(VERSION) + iv + sealed)
    }

    override fun decrypt(ciphertext: String): String {
        val bytes = try {
            Base64.getDecoder().decode(ciphertext)
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("Not base64", e)
        }
        if (bytes.size < 1 + IV_BYTES + TAG_BITS / 8 || bytes[0] != VERSION) throw GeneralSecurityException("Unknown format")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, bytes, 1, IV_BYTES))
        cipher.updateAAD(associatedData)
        return String(cipher.doFinal(bytes, 1 + IV_BYTES, bytes.size - 1 - IV_BYTES), Charsets.UTF_8)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val VERSION: Byte = 1
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private val DEFAULT_AAD = "expense-agent:llm-api-key".toByteArray()
    }
}

/**
 * An AES-256 key that lives in the Android Keystore: the key material never enters the app's
 * memory or files, so copying the DataStore file off the device yields nothing usable.
 */
object AndroidKeystoreKey {
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "expense_agent_settings_key"

    @Synchronized
    fun get(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    fun cipher(): SecretCipher = AesGcmSecretCipher(keyProvider = ::get)
}
