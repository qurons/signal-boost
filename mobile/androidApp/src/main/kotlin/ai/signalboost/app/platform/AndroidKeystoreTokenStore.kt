package ai.signalboost.app.platform

import ai.signalboost.networking.SecureTokenStore
import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware/OS-backed token store using Android Keystore (`AES/GCM/NoPadding`) and private
 * [SharedPreferences] storing `Base64(iv + ciphertext)` with zero plaintext persistence (FR-ID-003).
 *
 * Security invariants:
 * - Tokens are NEVER written in plaintext and NEVER logged.
 * - Corrupted or key-invalidated entries are cleared safely and return null.
 */
class AndroidKeystoreTokenStore(
    context: Context
) : SecureTokenStore {

    companion object {
        const val KEY_ALIAS = "signalboost_auth_token_key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val AES_KEY_SIZE_BITS = 256
        private const val PREFS_NAME = "signalboost_secure_token_store"
        private const val KEY_ENCRYPTED_TOKEN = "auth_token_enc_v1"
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val encoded = prefs.getString(KEY_ENCRYPTED_TOKEN, null) ?: return@withContext null
            try {
                val combined = Base64.decode(encoded, Base64.NO_WRAP)
                if (combined.size <= GCM_IV_LENGTH_BYTES) {
                    clearLocked()
                    return@withContext null
                }
                val iv = combined.copyOfRange(0, GCM_IV_LENGTH_BYTES)
                val ciphertext = combined.copyOfRange(GCM_IV_LENGTH_BYTES, combined.size)
                val secretKey = loadExistingSecretKey() ?: run {
                    clearLocked()
                    return@withContext null
                }
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
                val plaintextBytes = cipher.doFinal(ciphertext)
                String(plaintextBytes, Charsets.UTF_8)
            } catch (_: GeneralSecurityException) {
                clearLocked()
                null
            } catch (_: IllegalArgumentException) {
                clearLocked()
                null
            }
        }
    }

    override suspend fun write(token: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (token.isEmpty()) {
                clearLocked()
                return@withContext
            }
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
            prefs.edit().putString(KEY_ENCRYPTED_TOKEN, encoded).apply()
        }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            clearLocked()
        }
    }

    private fun clearLocked() {
        prefs.edit().remove(KEY_ENCRYPTED_TOKEN).apply()
    }

    private fun loadExistingSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        loadExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_SIZE_BITS)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}
