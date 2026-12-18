package ai.signalboost.consent

import kotlinx.serialization.Serializable

/**
 * Granular, purpose-specific consent state machine (SignalDoc/14_SECURITY_PRIVACY.md Sec 4).
 * Invariants:
 *  - CROWD_TELEMETRY is strictly opt-in and default OFF (FR-CROWD-001).
 *  - CLOUD_HISTORY_SYNC, AI_EXTERNAL_EXPLANATION, OPTIONAL_ANALYTICS default OFF.
 *  - Purposes are never bundled into one toggle.
 */

@Serializable
enum class ConsentPurpose {
    LOCAL_DIAGNOSTICS,
    CLOUD_HISTORY_SYNC,
    AI_EXTERNAL_EXPLANATION,
    CROWD_TELEMETRY,
    OPTIONAL_ANALYTICS
}

@Serializable
data class ConsentRecord(
    val purpose: ConsentPurpose,
    val policyVersion: String,
    val granted: Boolean,
    val recordedAtIso: String,
    val withdrawnAtIso: String? = null
)

class ConsentStateMachine(
    initialPolicyVersion: String = "privacy-1.0.0",
    initialTimestampIso: String = "2026-12-18T00:00:00Z"
) {
    private val records = linkedMapOf<ConsentPurpose, ConsentRecord>()

    init {
        ConsentPurpose.entries.forEach { purpose ->
            records[purpose] = ConsentRecord(
                purpose = purpose,
                policyVersion = initialPolicyVersion,
                // Only local on-device diagnostics enabled by default; all cloud/crowd/external default OFF.
                granted = (purpose == ConsentPurpose.LOCAL_DIAGNOSTICS),
                recordedAtIso = initialTimestampIso,
                withdrawnAtIso = null
            )
        }
    }

    fun getAll(): List<ConsentRecord> = records.values.toList()

    fun isGranted(purpose: ConsentPurpose): Boolean = records[purpose]?.granted == true

    fun update(
        purpose: ConsentPurpose,
        granted: Boolean,
        policyVersion: String,
        timestampIso: String
    ): ConsentRecord {
        val previous = records[purpose]
        val withdrawnAt = if (!granted && previous?.granted == true) timestampIso else null
        val updated = ConsentRecord(
            purpose = purpose,
            policyVersion = policyVersion,
            granted = granted,
            recordedAtIso = timestampIso,
            withdrawnAtIso = withdrawnAt
        )
        records[purpose] = updated
        return updated
    }

    fun withdrawAllOptional(policyVersion: String, timestampIso: String): List<ConsentRecord> {
        return ConsentPurpose.entries
            .filter { it != ConsentPurpose.LOCAL_DIAGNOSTICS }
            .map { update(it, granted = false, policyVersion = policyVersion, timestampIso = timestampIso) }
    }
}
