package ai.signalboost.backend.persistence

import ai.signalboost.backend.diagnostics.BackendSessionRecord
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.consent.ConsentRecord
import ai.signalboost.consent.ConsentStateMachine
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Repository
import java.util.concurrent.ConcurrentHashMap

/**
 * Hexagonal persistence ports for diagnostic sessions and granular consent records.
 * Default implementation uses thread-safe in-memory storage when
 * `signalboost.persistence.mode=memory` (or omitted).
 */
interface SessionRepositoryPort {
    fun saveSession(record: BackendSessionRecord): BackendSessionRecord
    fun findById(sessionId: String): BackendSessionRecord?
    fun findByIdempotencyKey(idempotencyKey: String): BackendSessionRecord?
    fun saveIdempotencyKey(idempotencyKey: String, sessionId: String)
    fun listAll(): List<BackendSessionRecord>
    fun deleteAll()
}

interface ConsentRepositoryPort {
    fun getAll(): List<ConsentRecord>
    fun upsert(
        purpose: ConsentPurpose,
        granted: Boolean,
        policyVersion: String,
        timestampIso: String
    ): ConsentRecord
    fun withdrawAllOptional(policyVersion: String, timestampIso: String): List<ConsentRecord>
}

@Repository
@ConditionalOnProperty(
    name = ["signalboost.persistence.mode"],
    havingValue = "memory",
    matchIfMissing = true
)
class InMemorySessionRepository : SessionRepositoryPort {
    private val sessions = ConcurrentHashMap<String, BackendSessionRecord>()
    private val idempotencyIndex = ConcurrentHashMap<String, String>()

    override fun saveSession(record: BackendSessionRecord): BackendSessionRecord {
        sessions[record.session.sessionId] = record
        return record
    }

    override fun findById(sessionId: String): BackendSessionRecord? = sessions[sessionId]

    override fun findByIdempotencyKey(idempotencyKey: String): BackendSessionRecord? {
        val sessionId = idempotencyIndex[idempotencyKey] ?: return null
        return sessions[sessionId]
    }

    override fun saveIdempotencyKey(idempotencyKey: String, sessionId: String) {
        idempotencyIndex[idempotencyKey] = sessionId
    }

    override fun listAll(): List<BackendSessionRecord> = sessions.values.toList()

    override fun deleteAll() {
        sessions.clear()
        idempotencyIndex.clear()
    }
}

@Repository
@ConditionalOnProperty(
    name = ["signalboost.persistence.mode"],
    havingValue = "memory",
    matchIfMissing = true
)
class InMemoryConsentRepository : ConsentRepositoryPort {
    private val consentState = ConsentStateMachine()

    @Synchronized
    override fun getAll(): List<ConsentRecord> = consentState.getAll()

    @Synchronized
    override fun upsert(
        purpose: ConsentPurpose,
        granted: Boolean,
        policyVersion: String,
        timestampIso: String
    ): ConsentRecord = consentState.update(purpose, granted, policyVersion, timestampIso)

    @Synchronized
    override fun withdrawAllOptional(policyVersion: String, timestampIso: String): List<ConsentRecord> =
        consentState.withdrawAllOptional(policyVersion, timestampIso)
}
