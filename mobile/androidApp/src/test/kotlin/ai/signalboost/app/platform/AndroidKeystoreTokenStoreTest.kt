package ai.signalboost.app.platform

import ai.signalboost.networking.InMemoryTokenStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidKeystoreTokenStoreTest {

    private fun generateAes256Key(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `AesGcmTokenEnvelope encrypts and decrypts token without plaintext leakage`() {
        val key = generateAes256Key()
        val token = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.signalboost-test-token"

        val encrypted1 = AesGcmTokenEnvelope.encrypt(token, key)
        val encrypted2 = AesGcmTokenEnvelope.encrypt(token, key)

        // Distinct random IVs produce distinct ciphertexts
        assertFalse(encrypted1.contentEquals(encrypted2))
        // Plaintext token bytes must not appear verbatim in ciphertext
        assertFalse(encrypted1.decodeToString().contains("signalboost-test-token"))

        assertEquals(token, AesGcmTokenEnvelope.decrypt(encrypted1, key))
        assertEquals(token, AesGcmTokenEnvelope.decrypt(encrypted2, key))
    }

    @Test
    fun `AesGcmTokenEnvelope returns null on tampered payload, truncated input, or wrong key`() {
        val key = generateAes256Key()
        val wrongKey = generateAes256Key()
        val encrypted = AesGcmTokenEnvelope.encrypt("secret-token-value", key)

        // Tamper last byte (GCM auth tag)
        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        assertNull(AesGcmTokenEnvelope.decrypt(tampered, key))

        // Truncated payload
        assertNull(AesGcmTokenEnvelope.decrypt(encrypted.copyOf(8), key))

        // Wrong key
        assertNotEquals(key, wrongKey)
        assertNull(AesGcmTokenEnvelope.decrypt(encrypted, wrongKey))
    }

    @Test
    fun `InMemoryTokenStore supports write, read, and clear lifecycle`() = runBlocking {
        val store = InMemoryTokenStore()
        assertNull(store.read())

        store.write("oidc-token-123")
        assertEquals("oidc-token-123", store.read())

        store.clear()
        assertNull(store.read())
    }
}
