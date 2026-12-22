package ai.signalboost.backend.crowd

import ai.signalboost.consent.LocationPrivacyGuard
import ai.signalboost.consent.PayloadPrivacyInspectionResult
import ai.signalboost.consent.PrivacyViolation
import ai.signalboost.consent.PrivacyViolationCode
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

data class CrowdPayloadValidationResult(
    val accepted: Boolean,
    val featureFlagEnabled: Boolean,
    val violations: List<PrivacyViolation>,
    val rejectionReason: String? = null
)

/**
 * Backend-side payload privacy validator (`FR-CROWD-001`, `FR-CROWD-002`, `ADR-005`).
 *
 * Enforces:
 * - V2 crowd upload feature flag remains OFF by default (`signalboost.crowd.upload-enabled=false`).
 * - Explicit user consent is required before accepting crowd payloads.
 * - Zero exact GPS coordinates, routes, or stable hardware IDs in either MVP or V2 crowd payloads.
 */
@Component
class CrowdPayloadPrivacyValidator(
    @param:Value("\${signalboost.crowd.upload-enabled:false}")
    private val crowdUploadEnabled: Boolean = false
) {

    fun isCrowdUploadEnabled(): Boolean = crowdUploadEnabled

    fun validateMvpTelemetryPayload(payloadJson: String): PayloadPrivacyInspectionResult {
        return LocationPrivacyGuard.inspectOutboundPayload(
            payloadJson = payloadJson,
            consentState = null,
            isCrowdUpload = false
        )
    }

    fun validateCrowdUploadPayload(
        payloadJson: String,
        consentGranted: Boolean
    ): CrowdPayloadValidationResult {
        if (!crowdUploadEnabled) {
            return CrowdPayloadValidationResult(
                accepted = false,
                featureFlagEnabled = false,
                violations = emptyList(),
                rejectionReason = "CROWD_UPLOAD_DISABLED_BY_POLICY"
            )
        }

        val violations = mutableListOf<PrivacyViolation>()
        if (!consentGranted) {
            violations += PrivacyViolation(
                code = PrivacyViolationCode.CROWD_CONSENT_NOT_GRANTED,
                fieldPath = "$",
                detail = "Explicit CROWD_TELEMETRY consent is required (FR-CROWD-001)."
            )
        }

        val inspection = LocationPrivacyGuard.inspectOutboundPayload(
            payloadJson = payloadJson,
            consentState = null,
            isCrowdUpload = false
        )
        violations += inspection.violations

        return CrowdPayloadValidationResult(
            accepted = violations.isEmpty(),
            featureFlagEnabled = true,
            violations = violations,
            rejectionReason = if (violations.isEmpty()) null else "PRIVACY_POLICY_VIOLATION"
        )
    }
}
