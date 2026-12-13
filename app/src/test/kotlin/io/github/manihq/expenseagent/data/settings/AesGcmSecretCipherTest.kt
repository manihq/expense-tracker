package io.github.manihq.expenseagent.data.settings

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The cipher with a software AES key; on devices the key comes from the Android Keystore. */
class AesGcmSecretCipherTest {

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmSecretCipher { key }
    private val apiKey = "sk-proj-abc123DEF456ghi789"

    @Test
    fun `round trips and never contains the plaintext`() {
        val sealed = cipher.encrypt(apiKey)
        assertEquals(apiKey, cipher.decrypt(sealed))
        assertFalse(sealed.contains(apiKey))
        assertFalse(String(Base64.getDecoder().decode(sealed), Charsets.ISO_8859_1).contains(apiKey))
    }

    @Test
    fun `each encryption uses a fresh IV`() {
        assertNotEquals(cipher.encrypt(apiKey), cipher.encrypt(apiKey))
    }

    @Test
    fun `tampered values are rejected`() {
        val bytes = Base64.getDecoder().decode(cipher.encrypt(apiKey))
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertThrows(GeneralSecurityException::class.java) { cipher.decrypt(Base64.getEncoder().encodeToString(bytes)) }
    }

    @Test
    fun `another key or another purpose can't decrypt`() {
        val sealed = cipher.encrypt(apiKey)
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertThrows(GeneralSecurityException::class.java) { AesGcmSecretCipher { otherKey }.decrypt(sealed) }
        assertThrows(GeneralSecurityException::class.java) { AesGcmSecretCipher("other".toByteArray()) { key }.decrypt(sealed) }
    }

    @Test
    fun `garbage is rejected as a security exception, not a crash`() {
        listOf("", "not base64 !!", Base64.getEncoder().encodeToString(byteArrayOf(9, 1, 2))).forEach { value ->
            assertThrows(value, GeneralSecurityException::class.java) { cipher.decrypt(value) }
        }
    }
}
