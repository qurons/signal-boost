package ai.signalboost.backend.crowd

import ai.signalboost.backend.shared.ApiException
import ai.signalboost.backend.shared.CorrelationContext
import ai.signalboost.backend.shared.ErrorDetailDto
import kotlinx.serialization.json.Json
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Feature-flagged V2 Crowd Intelligence API (`FR-CROWD-001`..`FR-CROWD-005`, `ADR-005`).
 *
 * Disabled by default (`signalboost.crowd.upload-enabled=false`). When disabled, every
 * endpoint returns HTTP 403 `CROWD_UPLOAD_DISABLED_BY_POLICY`. When enabled after V2
 * Privacy Gate approval, every upload is inspected by [CrowdPayloadPrivacyValidator]
 * and public tile queries expose only suppressed [PublicCrowdTile] aggregates.
 */
@RestController
@RequestMapping("/api/v1/crowd")
class CrowdApiController(
    private val privacyValidator: CrowdPayloadPrivacyValidator,
    private val crowdRepository: CrowdRepositoryPort,
    private val json: Json
) {
    private val engine = CrowdAggregationEngine()

    @PostMapping("/contributions")
    fun submitContribution(@RequestBody rawPayload: String): ResponseEntity<Map<String, Any?>> {
        if (!privacyValidator.isCrowdUploadEnabled()) {
            throw ApiException(
                status = HttpStatus.FORBIDDEN,
                code = "CROWD_UPLOAD_DISABLED_BY_POLICY",
                messageKey = "error.crowd.disabled"
            )
        }

        val parsed = runCatching {
            json.decodeFromString<CrowdContribution>(rawPayload)
        }.getOrElse {
            // Still run raw payload inspection so privacy violations are surfaced clearly
            val rawCheck = privacyValidator.validateCrowdUploadPayload(rawPayload, consentGranted = true)
            if (rawCheck.violations.isNotEmpty()) {
                throw ApiException(
                    status = HttpStatus.BAD_REQUEST,
                    code = "PRIVACY_POLICY_VIOLATION",
                    messageKey = "error.crowd.privacy_violation",
                    details = rawCheck.violations.map { ErrorDetailDto(it.fieldPath, "${it.code.name}: ${it.detail}") }
                )
            }
            throw ApiException(
                status = HttpStatus.BAD_REQUEST,
                code = "INVALID_CROWD_PAYLOAD",
                messageKey = "error.crowd.invalid_payload"
            )
        }

        val validation = privacyValidator.validateCrowdUploadPayload(
            payloadJson = rawPayload,
            consentGranted = parsed.consentGranted
        )
        if (!validation.accepted) {
            throw ApiException(
                status = HttpStatus.BAD_REQUEST,
                code = validation.rejectionReason ?: "PRIVACY_POLICY_VIOLATION",
                messageKey = "error.crowd.privacy_violation",
                details = validation.violations.map { ErrorDetailDto(it.fieldPath, "${it.code.name}: ${it.detail}") }
            )
        }

        crowdRepository.saveContribution(parsed)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(
            mapOf(
                "accepted" to true,
                "coarseCellId" to parsed.coarseCellId,
                "timeBucket" to parsed.timeBucket,
                "correlationId" to CorrelationContext.current()
            )
        )
    }

    @GetMapping("/tiles")
    fun listPublicTiles(): Map<String, Any?> {
        if (!privacyValidator.isCrowdUploadEnabled()) {
            throw ApiException(
                status = HttpStatus.FORBIDDEN,
                code = "CROWD_UPLOAD_DISABLED_BY_POLICY",
                messageKey = "error.crowd.disabled"
            )
        }
        val result = engine.aggregate(crowdRepository.listContributions())
        crowdRepository.replacePublicTiles(result.publicTiles)
        return mapOf(
            "tiles" to crowdRepository.listPublicTiles(),
            "suppressedCohortCount" to result.suppressedCohortCount,
            "correlationId" to CorrelationContext.current()
        )
    }

    internal fun clearForTests() {
        crowdRepository.clearAll()
    }
}
