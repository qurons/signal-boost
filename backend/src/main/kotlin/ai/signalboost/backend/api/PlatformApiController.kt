package ai.signalboost.backend.api

import ai.signalboost.backend.diagnostics.ExportJobRecord
import ai.signalboost.backend.diagnostics.SignalBoostBackendService
import ai.signalboost.backend.shared.ApiException
import ai.signalboost.backend.shared.CorrelationContext
import ai.signalboost.backend.shared.ErrorDetailDto
import ai.signalboost.backend.shared.IDEMPOTENCY_KEY_HEADER
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.diagnostics.DeterministicRuleEngine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class UpdateConsentApiRequest(
    val policyVersion: String,
    val granted: Boolean
)

@Serializable
data class CreateExportApiRequest(
    val format: String,
    val sessionIds: List<String>
)

@Configuration
class BackendSerializationConfiguration {
    @Bean
    fun kotlinxJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }
}

@RestController
@RequestMapping("/api/v1")
class PlatformApiController(
    private val service: SignalBoostBackendService,
    @param:Value("\${signalboost.api.version:1.0.0}") private val apiVersion: String,
    @param:Value("\${signalboost.api.min-supported-app-version:0.1.0}") private val minSupportedAppVersion: String,
    @param:Value("\${signalboost.ai.enabled:true}") private val aiExplanationEnabled: Boolean,
    @param:Value("\${signalboost.crowd.upload-enabled:false}") private val crowdUploadEnabled: Boolean,
    @param:Value("\${signalboost.persistence.mode:memory}") private val persistenceMode: String = "memory"
) {
    companion object {
        private const val AI_SCHEMA_VERSION = "1.0"
        private const val RULES_EFFECTIVE_DATE = "2026-12-18"
        private val SUPPORTED_EXPORT_FORMATS = listOf("JSON", "CSV")
    }

    private val exportIdempotencyIndex = ConcurrentHashMap<String, String>()

    @GetMapping("/health")
    fun health(): Map<String, Any?> = mapOf(
        "status" to "UP",
        "service" to "signalboost-backend",
        "apiVersion" to apiVersion,
        "correlationId" to CorrelationContext.current()
    )

    @GetMapping("/ready")
    fun ready(): Map<String, Any?> = mapOf(
        "status" to "READY",
        "apiVersion" to apiVersion,
        "persistenceMode" to persistenceMode,
        "aiExplanationEnabled" to aiExplanationEnabled,
        "crowdUploadEnabled" to crowdUploadEnabled,
        "rulesetVersion" to DeterministicRuleEngine.RULESET_VERSION,
        "correlationId" to CorrelationContext.current()
    )

    @GetMapping("/app-config")
    fun getAppConfig(): Map<String, Any?> = mapOf(
        "minSupportedAppVersion" to minSupportedAppVersion,
        "aiExplanationEnabled" to aiExplanationEnabled,
        "crowdUploadEnabled" to crowdUploadEnabled,
        "activeMeasurementEndpoints" to listOf(
            mapOf(
                "endpointId" to "ep-uz-tashkent-01",
                "region" to "uz-tashkent",
                "protocol" to "HTTPS",
                "baseUrl" to "https://meas-uz-01.signalboost.example",
                "healthy" to true
            ),
            mapOf(
                "endpointId" to "ep-eu-central-01",
                "region" to "eu-central-1",
                "protocol" to "HTTPS",
                "baseUrl" to "https://meas-eu-01.signalboost.example",
                "healthy" to true
            )
        ),
        "correlationId" to CorrelationContext.current()
    )

    @GetMapping("/capabilities")
    fun getCapabilities(): Map<String, Any?> = mapOf(
        "apiVersion" to apiVersion,
        "rulesetVersion" to DeterministicRuleEngine.RULESET_VERSION,
        "scoringVersion" to DeterministicRuleEngine.SCORING_VERSION,
        "aiSchemaVersion" to AI_SCHEMA_VERSION,
        "supportedExportFormats" to SUPPORTED_EXPORT_FORMATS,
        "correlationId" to CorrelationContext.current()
    )

    @GetMapping("/rules/metadata")
    fun getRulesMetadata(): Map<String, Any?> = mapOf(
        "rulesetVersion" to DeterministicRuleEngine.RULESET_VERSION,
        "scoringVersion" to DeterministicRuleEngine.SCORING_VERSION,
        "effectiveDate" to RULES_EFFECTIVE_DATE,
        "ruleCount" to DeterministicRuleEngine.RULE_COUNT,
        "correlationId" to CorrelationContext.current()
    )

    @GetMapping("/consents")
    fun getConsents(): Map<String, Any?> {
        val consents = service.listConsents().map { record ->
            mapOf(
                "purpose" to record.purpose.name,
                "policyVersion" to record.policyVersion,
                "granted" to record.granted,
                "recordedAt" to record.recordedAtIso,
                "withdrawnAt" to record.withdrawnAtIso
            )
        }
        return mapOf(
            "consents" to consents,
            "correlationId" to CorrelationContext.current()
        )
    }

    @PutMapping("/consents/{purpose}")
    fun updateConsent(
        @PathVariable purpose: String,
        @RequestBody req: UpdateConsentApiRequest
    ): Map<String, Any?> {
        val parsedPurpose = ConsentPurpose.entries.firstOrNull { it.name == purpose.uppercase() }
            ?: throw ApiException(
                status = HttpStatus.BAD_REQUEST,
                code = "INVALID_CONSENT_PURPOSE",
                messageKey = "error.consent.invalid_purpose",
                details = listOf(ErrorDetailDto("purpose", "Unsupported consent purpose: $purpose"))
            )
        if (req.policyVersion.isBlank()) {
            throw ApiException(
                status = HttpStatus.BAD_REQUEST,
                code = "INVALID_POLICY_VERSION",
                messageKey = "error.consent.invalid_policy_version",
                details = listOf(ErrorDetailDto("policyVersion", "policyVersion must not be blank"))
            )
        }
        val updated = service.updateConsent(parsedPurpose, req.granted, req.policyVersion)
        return mapOf(
            "purpose" to updated.purpose.name,
            "policyVersion" to updated.policyVersion,
            "granted" to updated.granted,
            "recordedAt" to updated.recordedAtIso,
            "withdrawnAt" to updated.withdrawnAtIso,
            "correlationId" to CorrelationContext.current()
        )
    }

    @PostMapping("/exports")
    fun createExport(
        @RequestHeader(name = IDEMPOTENCY_KEY_HEADER, required = false) idempotencyKey: String?,
        @RequestBody req: CreateExportApiRequest
    ): ResponseEntity<Map<String, Any?>> {
        if (!idempotencyKey.isNullOrBlank()) {
            exportIdempotencyIndex[idempotencyKey]?.let { existingId ->
                val existing = runCatching { service.getExport(existingId) }.getOrNull()
                if (existing != null) {
                    return ResponseEntity.status(HttpStatus.ACCEPTED).body(existing.toApiResponse())
                }
            }
        }
        val job = service.createExport(req.format, req.sessionIds)
        if (!idempotencyKey.isNullOrBlank()) {
            exportIdempotencyIndex[idempotencyKey] = job.exportId
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job.toApiResponse())
    }

    @GetMapping("/exports/{id}")
    fun getExport(@PathVariable id: String): Map<String, Any?> =
        service.getExport(id).toApiResponse()

    @DeleteMapping("/me/data")
    fun deleteUserData(): ResponseEntity<Map<String, Any?>> {
        exportIdempotencyIndex.clear()
        val job = service.deleteUserData()
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(
            mapOf(
                "deletionId" to job.deletionId,
                "status" to job.status,
                "requestedAt" to job.requestedAtIso,
                "correlationId" to CorrelationContext.current()
            )
        )
    }

    private fun ExportJobRecord.toApiResponse(): Map<String, Any?> = mapOf(
        "exportId" to exportId,
        "status" to status,
        "format" to format,
        "downloadUrl" to downloadUrl,
        "expiresAt" to expiresAtIso,
        "createdAt" to createdAtIso,
        "correlationId" to CorrelationContext.current()
    )
}
