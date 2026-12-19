package ai.signalboost.networking

import java.util.concurrent.atomic.AtomicReference

/**
 * Platform-neutral abstraction for storing OIDC access tokens securely
 * (Android Keystore-backed storage on Android, Keychain on iOS).
 *
 * Security invariant: Implementations MUST NEVER log raw token values.
 */
interface SecureTokenStore {
    suspend fun read(): String?
    suspend fun write(token: String)
    suspend fun clear()
}

/**
 * Thread-safe in-memory [SecureTokenStore] suitable for tests and ephemeral sessions.
 */
class InMemoryTokenStore(initialToken: String? = null) : SecureTokenStore {
    private val tokenRef = AtomicReference<String?>(initialToken)

    override suspend fun read(): String? = tokenRef.get()

    override suspend fun write(token: String) {
        tokenRef.set(token)
    }

    override suspend fun clear() {
        tokenRef.set(null)
    }

    override fun toString(): String = "InMemoryTokenStore(hasToken=${!tokenRef.get().isNullOrBlank()})"
}
