package ai.signalboost.app

import ai.signalboost.app.platform.AndroidKeystoreTokenStore
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gate G3 on-device instrumentation test for FR-ID-003:
 * verifies real Android Keystore AES-256-GCM encryption round-trip and zero plaintext
 * persistence in SharedPreferences.
 */
@RunWith(AndroidJUnit4::class)
class AndroidKeystoreInstrumentationTest {

    @Test
    fun frId003_keystoreRoundTripAndZeroPlaintextInSharedPreferences() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AndroidKeystoreTokenStore(context)
        val secretToken = "sb_live_device_token_9876543210_secret"

        store.clear()
        assertNull(store.read())

        store.write(secretToken)
        assertEquals(secretToken, store.read())

        val prefs = context.getSharedPreferences("signalboost_secure_token_store", Context.MODE_PRIVATE)
        val rawStored = prefs.getString("auth_token_enc_v1", null)
        assertNotNull("Encrypted blob must be stored in SharedPreferences", rawStored)
        assertFalse("Plaintext token must NEVER appear in SharedPreferences", rawStored!!.contains(secretToken))

        store.clear()
        assertNull(store.read())
    }
}
