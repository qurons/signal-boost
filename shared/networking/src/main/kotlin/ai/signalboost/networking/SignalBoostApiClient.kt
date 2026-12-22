package ai.signalboost.networking

import ai.signalboost.ai.AiExplanation
import ai.signalboost.ai.AiExplanationValidator
import ai.signalboost.ai.AiLikelyCause
import ai.signalboost.ai.AiRecommendedAction
import ai.signalboost.ai.AiValidationResult
import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.ai.PiiRedactor
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.consent.ConsentRecord
import ai.signalboost.consent.ConsentStateMachine
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.HypothesisCode
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PLATFORM_UNAVAILABLE_INT
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.domain.AppResult
import ai.signalboost.domain.DiagnosticSession
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Remote app configuration returned by `GET /api/v1/app-config`.
 */
@Serializable
data class RemoteMeasurementEndpoint(
    val endpointId: String,
    val region: String,
    val protocol: String,
    val baseUrl: String,
    val healthy: Boolean
)

@Serializable
data class RemoteAppConfig(
    val minSupportedAppVersion: String,
    val aiExplanationEnabled: Boolean,
    val crowdUploadEnabled: Boolean,
    val activeMeasurementEndpoints: List<RemoteMeasurementEndpoint> = emptyList(),
    val correlationId: String? = null
)

@Serializable
data class RemoteMetricBaselineSummary(
    val sampleCount: Int,
    val median: Double,
    val p25: Double,
    val p75: Double
)

@Serializable
data class RemotePersonalBaselineProfile(
    val baselineVersion: String,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val status: String,
    val sessionCount: Int,
    val minSessionsRequired: Int,
    val confidence: ConfidenceBand,
    val downloadMbps: RemoteMetricBaselineSummary? = null,
    val uploadMbps: RemoteMetricBaselineSummary? = null,
    val latencyMs: RemoteMetricBaselineSummary? = null,
    val signalDbm: RemoteMetricBaselineSummary? = null,
    val distinctEndpoints: Set<String> = emptySet(),
    val distinctMethodVersions: Set<String> = emptySet(),
    val caveats: List<String> = emptyList()
)

@Serializable
data class RemotePersonalBaselineDeltas(
    val downloadDeltaPct: Double? = null,
    val uploadDeltaPct: Double? = null,
    val latencyDeltaMs: Double? = null,
    val signalDeltaDbm: Double? = null
)

@Serializable
data class RemotePersonalBaselineResponse(
    val sessionId: String,
    val baselineVersion: String,
    val status: String,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val sessionCount: Int,
    val minSessionsRequired: Int,
    val confidence: ConfidenceBand,
    val methodComparability: String,
    val deviation: String,
    val profile: RemotePersonalBaselineProfile,
    val deltas: RemotePersonalBaselineDeltas = RemotePersonalBaselineDeltas(),
    val notes: List<String> = emptyList(),
    val correlationId: String? = null
)

@Serializable
data class RemoteEndpointMeasurementSummary(
    val endpointId: String,
    val endpointRegion: String,
    val protocol: String,
    val testMethodVersion: String,
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val latencyMs: Double? = null
)

@Serializable
data class RemoteMultiEndpointComparisonResponse(
    val engineVersion: String,
    val sessionId: String,
    val verdict: String,
    val confidence: ConfidenceBand,
    val endpoints: List<RemoteEndpointMeasurementSummary> = emptyList(),
    val downloadRatioMaxToMin: Double? = null,
    val latencySpreadMs: Double? = null,
    val notes: List<String> = emptyList(),
    val correlationId: String? = null
)

// --- Internal wire DTOs aligned with backend/openapi/openapi.yaml ---

@Serializable
internal data class ErrorDetailWireDto(
    val field: String = "",
    val reason: String = ""
)

@Serializable
internal data class ErrorBodyWireDto(
    val code: String,
    val messageKey: String,
    val correlationId: String? = null,
    val retryable: Boolean = false,
    val details: List<ErrorDetailWireDto> = emptyList()
)

@Serializable
internal data class ErrorEnvelopeWireDto(
    val error: ErrorBodyWireDto
)

@Serializable
internal data class CreateSessionRequestWireDto(
    val clientSessionId: String,
    val platform: Platform,
    val appVersion: String,
    val osVersion: String,
    val deviceFamily: String? = null,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val startedAt: String,
    val capabilityProfileVersion: String
)

@Serializable
internal data class CreateSessionResponseWireDto(
    val sessionId: String,
    val status: String,
    val rulesetVersion: String,
    val correlationId: String? = null
)

@Serializable
internal data class MetricValueWireDto(
    val metricId: String,
    val code: String,
    val rawValue: String? = null,
    val numericValue: Double? = null,
    val unit: String? = null,
    val source: String,
    val observedAt: String? = null,
    val collectedAt: String,
    val availability: AvailabilityStatus,
    val limitationReason: String? = null,
    val quality: Set<QualityFlag> = emptySet()
)

@Serializable
internal data class SubmitSnapshotRequestWireDto(
    val snapshotId: String,
    val capturedAt: String,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val internetValidated: Boolean? = null,
    val captivePortalDetected: Boolean? = null,
    val capabilityProfileVersion: String,
    val metrics: List<MetricValueWireDto>,
    val qualityFlags: Set<QualityFlag> = emptySet()
)

@Serializable
internal data class SnapshotAcceptedResponseWireDto(
    val snapshotId: String,
    val sessionId: String,
    val correlationId: String? = null
)

@Serializable
internal data class SubmitMeasurementRequestWireDto(
    val measurementId: String,
    val testMethodVersion: String = "perf-1.0.0",
    val endpointId: String,
    val endpointRegion: String,
    val protocol: String = "HTTPS",
    val startedAt: String,
    val completedAt: String,
    val downloadBps: Long? = null,
    val uploadBps: Long? = null,
    val latencyMs: Double? = null,
    val jitterMs: Double? = null,
    val jitterMethod: String? = null,
    val packetLossRatio: Double? = null,
    val packetLossMethod: String? = null,
    val dnsDurationMs: Double? = null,
    val dnsResolverPath: String? = null,
    val bytesDownloaded: Long = 0L,
    val bytesUploaded: Long = 0L,
    val status: MeasurementStatus,
    val qualityFlags: Set<QualityFlag> = emptySet()
)

@Serializable
internal data class MeasurementAcceptedResponseWireDto(
    val measurementId: String,
    val sessionId: String,
    val correlationId: String? = null
)

@Serializable
internal data class ExplanationRequestWireDto(
    val locale: String,
    val mode: String
)

@Serializable
internal data class AiLikelyCauseWireDto(
    val code: String,
    val confidence: ConfidenceBand,
    val evidenceRefs: List<String>
)

@Serializable
internal data class AiRecommendedActionWireDto(
    val actionCode: String,
    val title: String,
    val steps: List<String>,
    val expectedOutcome: String
)

@Serializable
internal data class AiExplanationResponseWireDto(
    val schemaVersion: String,
    val headline: String,
    val plainLanguageSummary: String,
    val likelyCauses: List<AiLikelyCauseWireDto>,
    val evidenceRefs: List<String>,
    val alternativeExplanations: List<String>,
    val unknowns: List<String>,
    val recommendedActions: List<AiRecommendedActionWireDto>,
    val retestRecommended: Boolean,
    val fallbackUsed: Boolean = false,
    val validationStatus: AiValidationStatus = AiValidationStatus.VALID,
    val provider: String? = null,
    val modelId: String? = null,
    val promptVersion: String? = null,
    val correlationId: String? = null
)

@Serializable
internal data class UpdateConsentRequestWireDto(
    val policyVersion: String,
    val granted: Boolean
)

@Serializable
internal data class ConsentRecordWireDto(
    val purpose: ConsentPurpose,
    val policyVersion: String,
    val granted: Boolean,
    val recordedAt: String,
    val withdrawnAt: String? = null,
    val correlationId: String? = null
)

@Serializable
internal data class DeletionRequestResponseWireDto(
    val deletionId: String,
    val status: String,
    val requestedAt: String,
    val correlationId: String? = null
)

/**
 * Shared SignalBoost AI REST API client (KMP-ready, zero Android framework imports).
 *
 * Enforces:
 *  - Purpose-specific consent gating prior to any cloud history sync or external AI explanation.
 *  - `X-Correlation-Id` propagation on every request and `Idempotency-Key` on retryable writes.
 *  - Strict schema + evidence validation on cloud AI explanations (never fabricates metrics/refs).
 *  - Safe error mapping from backend `ErrorEnvelope` and network exceptions without throwing.
 */
class SignalBoostApiClient(
    private val baseUrl: String,
    private val consentState: ConsentStateMachine,
    private val tokenStore: SecureTokenStore? = null,
    private val transport: ApiHttpTransport = HttpUrlConnectionApiTransport()
) {
    private val apiBaseUrl: String = baseUrl.trimEnd('/').let { trimmed ->
        if (trimmed.endsWith("/api/v1")) trimmed else "$trimmed/api/v1"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    suspend fun getAppConfig(): AppResult<RemoteAppConfig> {
        val responseResult = sendRequest(
            method = "GET",
            path = "/app-config"
        )
        return when (responseResult) {
            is AppResult.Err -> responseResult
            is AppResult.Ok -> decodeSuccessBody(responseResult.value.body) { body ->
                json.decodeFromString<RemoteAppConfig>(body)
            }
        }
    }

    suspend fun syncSession(session: DiagnosticSession): AppResult<String> {
        if (!consentState.isGranted(ConsentPurpose.CLOUD_HISTORY_SYNC)) {
            return AppResult.Err(
                code = "CONSENT_REQUIRED",
                messageKey = "error.consent.cloud_sync_required",
                retryable = false
            )
        }

        val remoteSessionId = when (val created = createRemoteSession(session)) {
            is AppResult.Err -> return created
            is AppResult.Ok -> created.value
        }

        for (snapshot in session.snapshots) {
            when (val res = submitRemoteSnapshot(remoteSessionId, snapshot)) {
                is AppResult.Err -> return res
                is AppResult.Ok -> Unit
            }
        }

        for (measurement in session.measurements) {
            when (val res = submitRemoteMeasurement(remoteSessionId, measurement)) {
                is AppResult.Err -> return res
                is AppResult.Ok -> Unit
            }
        }

        return AppResult.Ok(remoteSessionId)
    }

    suspend fun requestCloudExplanation(
        session: DiagnosticSession,
        locale: LocaleCode,
        mode: String = "SIMPLE"
    ): AppResult<AiExplanation> {
        if (!consentState.isGranted(ConsentPurpose.AI_EXTERNAL_EXPLANATION)) {
            return AppResult.Err(
                code = "CONSENT_REQUIRED",
                messageKey = "error.consent.ai_required",
                retryable = false
            )
        }

        val normalizedMode = if (mode.equals("PROFESSIONAL", ignoreCase = true)) {
            "PROFESSIONAL"
        } else {
            "SIMPLE"
        }

        val remoteSessionId = when (val created = createRemoteSession(session)) {
            is AppResult.Err -> return created
            is AppResult.Ok -> created.value
        }

        val latestSnapshot = session.snapshots.lastOrNull()
        if (latestSnapshot != null) {
            when (val snapResult = submitRemoteSnapshot(remoteSessionId, latestSnapshot)) {
                is AppResult.Err -> return snapResult
                is AppResult.Ok -> Unit
            }
        }

        val latestMeasurement = session.measurements.lastOrNull()
        if (latestMeasurement != null) {
            when (val measResult = submitRemoteMeasurement(remoteSessionId, latestMeasurement)) {
                is AppResult.Err -> return measResult
                is AppResult.Ok -> Unit
            }
        }

        val payload = json.encodeToString(
            ExplanationRequestWireDto(
                locale = locale.tag,
                mode = normalizedMode
            )
        )
        val responseResult = sendRequest(
            method = "POST",
            path = "/sessions/$remoteSessionId/explanation",
            body = payload,
            idempotencyKey = deterministicIdempotencyKey("explain:$remoteSessionId:${locale.tag}:$normalizedMode")
        )
        val response = when (responseResult) {
            is AppResult.Err -> return responseResult
            is AppResult.Ok -> responseResult.value
        }

        val wireDto = when (
            val parsed = decodeSuccessBody(
                body = response.body,
                errorCode = "AI_RESPONSE_INVALID",
                errorMessageKey = "error.ai.invalid_response"
            ) { json.decodeFromString<AiExplanationResponseWireDto>(it) }
        ) {
            is AppResult.Err -> return parsed
            is AppResult.Ok -> parsed.value
        }

        val explanation = mapAndValidateExplanation(
            wire = wireDto,
            session = session,
            submittedSnapshot = latestSnapshot,
            submittedMeasurement = latestMeasurement
        )
        return explanation
    }

    suspend fun updateRemoteConsent(
        purpose: ConsentPurpose,
        granted: Boolean,
        policyVersion: String
    ): AppResult<ConsentRecord> {
        val payload = json.encodeToString(
            UpdateConsentRequestWireDto(
                policyVersion = policyVersion,
                granted = granted
            )
        )
        val responseResult = sendRequest(
            method = "PUT",
            path = "/consents/${purpose.name}",
            body = payload
        )
        return when (responseResult) {
            is AppResult.Err -> responseResult
            is AppResult.Ok -> decodeSuccessBody(responseResult.value.body) { body ->
                val dto = json.decodeFromString<ConsentRecordWireDto>(body)
                val record = ConsentRecord(
                    purpose = dto.purpose,
                    policyVersion = dto.policyVersion,
                    granted = dto.granted,
                    recordedAtIso = dto.recordedAt,
                    withdrawnAtIso = dto.withdrawnAt
                )
                consentState.update(
                    purpose = record.purpose,
                    granted = record.granted,
                    policyVersion = record.policyVersion,
                    timestampIso = record.withdrawnAtIso ?: record.recordedAtIso
                )
                record
            }
        }
    }

    suspend fun deleteCloudData(): AppResult<String> {
        val responseResult = sendRequest(
            method = "DELETE",
            path = "/me/data"
        )
        return when (responseResult) {
            is AppResult.Err -> responseResult
            is AppResult.Ok -> decodeSuccessBody(responseResult.value.body) { body ->
                json.decodeFromString<DeletionRequestResponseWireDto>(body).deletionId
            }
        }
    }

    suspend fun fetchPersonalBaseline(
        remoteSessionId: String,
        matchRadioTechnology: Boolean = false,
        minSessions: Int = 3
    ): AppResult<RemotePersonalBaselineResponse> {
        val safeMin = minSessions.coerceIn(1, 50)
        val responseResult = sendRequest(
            method = "GET",
            path = "/sessions/$remoteSessionId/baseline?matchRadioTechnology=$matchRadioTechnology&minSessions=$safeMin"
        )
        return when (responseResult) {
            is AppResult.Err -> responseResult
            is AppResult.Ok -> decodeSuccessBody(responseResult.value.body) { body ->
                json.decodeFromString<RemotePersonalBaselineResponse>(body)
            }
        }
    }

    suspend fun fetchMultiEndpointComparison(
        remoteSessionId: String
    ): AppResult<RemoteMultiEndpointComparisonResponse> {
        val responseResult = sendRequest(
            method = "GET",
            path = "/sessions/$remoteSessionId/endpoints-comparison"
        )
        return when (responseResult) {
            is AppResult.Err -> responseResult
            is AppResult.Ok -> decodeSuccessBody(responseResult.value.body) { body ->
                json.decodeFromString<RemoteMultiEndpointComparisonResponse>(body)
            }
        }
    }

    private suspend fun createRemoteSession(session: DiagnosticSession): AppResult<String> {
        val payload = json.encodeToString(
            CreateSessionRequestWireDto(
                clientSessionId = session.clientSessionId,
                platform = session.platform,
                appVersion = session.appVersion,
                osVersion = session.osVersion,
                deviceFamily = session.deviceFamily,
                transport = session.transport,
                radioTechnology = session.radioTechnology,
                startedAt = session.startedAtIso,
                capabilityProfileVersion = session.capabilityProfileVersion
            )
        )
        val responseResult = sendRequest(
            method = "POST",
            path = "/sessions",
            body = payload,
            idempotencyKey = deterministicIdempotencyKey("create-session:${session.clientSessionId}")
        )
        return when (responseResult) {
            is AppResult.Err -> responseResult
            is AppResult.Ok -> decodeSuccessBody(responseResult.value.body) { body ->
                json.decodeFromString<CreateSessionResponseWireDto>(body).sessionId
            }
        }
    }

    private suspend fun submitRemoteSnapshot(
        remoteSessionId: String,
        snapshot: NetworkSnapshot
    ): AppResult<String> {
        val payload = json.encodeToString(
            SubmitSnapshotRequestWireDto(
                snapshotId = snapshot.snapshotId,
                capturedAt = snapshot.capturedAtIso,
                transport = snapshot.transport,
                radioTechnology = snapshot.radioTechnology,
                internetValidated = snapshot.internetValidated,
                captivePortalDetected = snapshot.captivePortalDetected,
                capabilityProfileVersion = snapshot.capabilityProfileVersion,
                metrics = snapshot.metrics.map { it.toWireDto() },
                qualityFlags = snapshot.qualityFlags
            )
        )
        val responseResult = sendRequest(
            method = "POST",
            path = "/sessions/$remoteSessionId/snapshots",
            body = payload,
            idempotencyKey = deterministicIdempotencyKey("submit-snapshot:${snapshot.snapshotId}")
        )
        return when (responseResult) {
            is AppResult.Err -> responseResult
            is AppResult.Ok -> decodeSuccessBody(responseResult.value.body) { body ->
                json.decodeFromString<SnapshotAcceptedResponseWireDto>(body).snapshotId
            }
        }
    }

    private suspend fun submitRemoteMeasurement(
        remoteSessionId: String,
        measurement: PerformanceMeasurement
    ): AppResult<String> {
        val payload = json.encodeToString(
            SubmitMeasurementRequestWireDto(
                measurementId = measurement.measurementId,
                testMethodVersion = measurement.testMethodVersion,
                endpointId = measurement.endpointId,
                endpointRegion = measurement.endpointRegion,
                protocol = measurement.protocol,
                startedAt = measurement.startedAtIso,
                completedAt = measurement.completedAtIso,
                downloadBps = measurement.downloadBps,
                uploadBps = measurement.uploadBps,
                latencyMs = measurement.latencyMs,
                jitterMs = measurement.jitterMs,
                jitterMethod = measurement.jitterMethod,
                packetLossRatio = measurement.packetLossRatio,
                packetLossMethod = measurement.packetLossMethod,
                dnsDurationMs = measurement.dnsDurationMs,
                dnsResolverPath = measurement.dnsResolverPath,
                bytesDownloaded = measurement.bytesDownloaded,
                bytesUploaded = measurement.bytesUploaded,
                status = measurement.status,
                qualityFlags = measurement.qualityFlags
            )
        )
        val responseResult = sendRequest(
            method = "POST",
            path = "/sessions/$remoteSessionId/measurements",
            body = payload,
            idempotencyKey = deterministicIdempotencyKey("submit-measurement:${measurement.measurementId}")
        )
        return when (responseResult) {
            is AppResult.Err -> responseResult
            is AppResult.Ok -> decodeSuccessBody(responseResult.value.body) { body ->
                json.decodeFromString<MeasurementAcceptedResponseWireDto>(body).measurementId
            }
        }
    }

    private suspend fun sendRequest(
        method: String,
        path: String,
        body: String? = null,
        idempotencyKey: String? = null
    ): AppResult<ApiHttpResponse> {
        val headers = linkedMapOf<String, String>(
            "Accept" to "application/json",
            "X-Correlation-Id" to UUID.randomUUID().toString()
        )
        if (body != null) {
            headers["Content-Type"] = "application/json"
        }
        if (!idempotencyKey.isNullOrBlank()) {
            headers["Idempotency-Key"] = idempotencyKey
        }

        val token = try {
            tokenStore?.read()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
        if (!token.isNullOrBlank()) {
            headers["Authorization"] = "Bearer $token"
        }

        val request = ApiHttpRequest(
            method = method,
            url = "$apiBaseUrl$path",
            headers = headers,
            body = body
        )

        val response = try {
            transport.execute(request)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            return AppResult.Err(
                code = "NETWORK_UNREACHABLE",
                messageKey = "error.network.unreachable",
                retryable = true,
                detail = ex.javaClass.simpleName
            )
        }

        return if (response.isSuccessful) {
            AppResult.Ok(response)
        } else {
            mapErrorResponse(response)
        }
    }

    private fun mapErrorResponse(response: ApiHttpResponse): AppResult.Err {
        val parsedEnvelope = runCatching {
            json.decodeFromString<ErrorEnvelopeWireDto>(response.body)
        }.getOrNull()

        if (parsedEnvelope != null) {
            val err = parsedEnvelope.error
            val detailSummary = err.details
                .mapNotNull { item ->
                    val combined = listOf(item.field, item.reason).filter { it.isNotBlank() }.joinToString(": ")
                    combined.ifBlank { null }
                }
                .joinToString("; ")
                .ifBlank { null }
                ?.let { PiiRedactor.redact(it) }

            return AppResult.Err(
                code = err.code,
                messageKey = err.messageKey,
                retryable = err.retryable,
                detail = detailSummary
            )
        }

        val retryable = response.statusCode >= 500 || response.statusCode == 408 || response.statusCode == 429
        val messageKey = if (response.statusCode >= 500) {
            "error.http.server_error"
        } else {
            "error.http.client_error"
        }
        return AppResult.Err(
            code = "HTTP_${response.statusCode}",
            messageKey = messageKey,
            retryable = retryable
        )
    }

    private fun <T> decodeSuccessBody(
        body: String,
        errorCode: String = "RESPONSE_PARSE_ERROR",
        errorMessageKey: String = "error.network.invalid_response",
        decoder: (String) -> T
    ): AppResult<T> {
        return try {
            AppResult.Ok(decoder(body))
        } catch (ex: Exception) {
            AppResult.Err(
                code = errorCode,
                messageKey = errorMessageKey,
                retryable = false,
                detail = ex.javaClass.simpleName
            )
        }
    }

    private fun mapAndValidateExplanation(
        wire: AiExplanationResponseWireDto,
        session: DiagnosticSession,
        submittedSnapshot: NetworkSnapshot?,
        submittedMeasurement: PerformanceMeasurement?
    ): AppResult<AiExplanation> {
        val mappedCauses = mutableListOf<AiLikelyCause>()
        for (cause in wire.likelyCauses) {
            val code = HypothesisCode.entries.firstOrNull { it.name == cause.code }
                ?: return invalidAiResponse("Unknown hypothesis code: ${cause.code}")
            mappedCauses += AiLikelyCause(
                code = code,
                confidence = cause.confidence,
                evidenceRefs = cause.evidenceRefs
            )
        }

        val mappedActions = mutableListOf<AiRecommendedAction>()
        for (action in wire.recommendedActions) {
            val code = ActionCode.fromCodeOrNull(action.actionCode)
                ?: return invalidAiResponse("Disallowed action code: ${action.actionCode}")
            mappedActions += AiRecommendedAction(
                actionCode = code,
                title = action.title,
                steps = action.steps,
                expectedOutcome = action.expectedOutcome
            )
        }

        val candidate = AiExplanation(
            schemaVersion = wire.schemaVersion,
            headline = wire.headline,
            plainLanguageSummary = wire.plainLanguageSummary,
            likelyCauses = mappedCauses,
            evidenceRefs = wire.evidenceRefs,
            alternativeExplanations = wire.alternativeExplanations,
            unknowns = wire.unknowns,
            recommendedActions = mappedActions,
            retestRecommended = wire.retestRecommended,
            fallbackUsed = wire.fallbackUsed,
            validationStatus = wire.validationStatus,
            provider = wire.provider,
            modelId = wire.modelId,
            promptVersion = wire.promptVersion
        )

        val localReport = session.report
        if (localReport != null) {
            return when (val validation = AiExplanationValidator.validate(candidate, localReport)) {
                is AiValidationResult.Valid -> AppResult.Ok(candidate)
                is AiValidationResult.Invalid -> invalidAiResponse(validation.reasons.joinToString("; "))
            }
        }

        // No local DiagnosticReport attached: still enforce strict schema bounds,
        // non-fabrication of evidenceRefs against submitted session IDs, and safety phrases.
        val schemaReasons = validateExplanationWithoutLocalReport(
            candidate = candidate,
            submittedSnapshot = submittedSnapshot,
            submittedMeasurement = submittedMeasurement
        )
        return if (schemaReasons.isEmpty()) {
            AppResult.Ok(candidate)
        } else {
            invalidAiResponse(schemaReasons.joinToString("; "))
        }
    }

    private fun validateExplanationWithoutLocalReport(
        candidate: AiExplanation,
        submittedSnapshot: NetworkSnapshot?,
        submittedMeasurement: PerformanceMeasurement?
    ): List<String> {
        val reasons = mutableListOf<String>()

        if (candidate.schemaVersion != "1.0") {
            reasons += "Unsupported schemaVersion=${candidate.schemaVersion}"
        }
        if (candidate.headline.length !in 5..140) {
            reasons += "Headline length out of bounds (5..140)"
        }
        if (candidate.plainLanguageSummary.length !in 10..600) {
            reasons += "Summary length out of bounds (10..600)"
        }
        if (candidate.likelyCauses.size > 3) {
            reasons += "likelyCauses exceeds max 3 items"
        }
        if (candidate.unknowns.isEmpty()) {
            reasons += "unknowns must contain at least 1 explicit uncertainty statement"
        }
        if (candidate.recommendedActions.size > 3) {
            reasons += "recommendedActions exceeds max 3 items"
        }
        if (candidate.recommendedActions.any { it.steps.isEmpty() || it.steps.size > 4 }) {
            reasons += "Each recommendedAction must have 1..4 steps"
        }

        val knownEvidenceIds = buildSet {
            if (submittedSnapshot != null) {
                add(submittedSnapshot.snapshotId)
                submittedSnapshot.metrics.forEach { add(it.metricId) }
            }
            if (submittedMeasurement != null) {
                add(submittedMeasurement.measurementId)
            }
        }

        val fabricatedTopRefs = candidate.evidenceRefs.filterNot { it in knownEvidenceIds }
        if (fabricatedTopRefs.isNotEmpty()) {
            reasons += "Fabricated top-level evidenceRefs: $fabricatedTopRefs"
        }
        candidate.likelyCauses.forEach { cause ->
            val badRefs = cause.evidenceRefs.filterNot { it in knownEvidenceIds }
            if (badRefs.isNotEmpty()) {
                reasons += "Fabricated cause evidenceRefs for ${cause.code}: $badRefs"
            }
        }

        val combinedText = buildString {
            append(candidate.headline).append('\n')
            append(candidate.plainLanguageSummary).append('\n')
            candidate.alternativeExplanations.forEach { append(it).append('\n') }
            candidate.unknowns.forEach { append(it).append('\n') }
            candidate.recommendedActions.forEach { action ->
                append(action.title).append('\n')
                append(action.expectedOutcome).append('\n')
                action.steps.forEach { step -> append(step).append('\n') }
            }
        }.lowercase()

        FORBIDDEN_PHRASES.forEach { phrase ->
            if (combinedText.contains(phrase)) {
                reasons += "Forbidden or deceptive phrase detected: '$phrase'"
            }
        }

        return reasons
    }

    private fun invalidAiResponse(reason: String): AppResult.Err = AppResult.Err(
        code = "AI_RESPONSE_INVALID",
        messageKey = "error.ai.invalid_response",
        retryable = false,
        detail = PiiRedactor.redact(reason)
    )

    private fun MetricValue.toWireDto(): MetricValueWireDto {
        val safeNumeric = if (numericValue == PLATFORM_UNAVAILABLE_INT.toDouble()) null else numericValue
        return MetricValueWireDto(
            metricId = metricId,
            code = code,
            rawValue = rawValue,
            numericValue = safeNumeric,
            unit = unit,
            source = source,
            observedAt = observedAtIso,
            collectedAt = collectedAtIso,
            availability = availability,
            limitationReason = limitationReason,
            quality = quality
        )
    }

    private fun deterministicIdempotencyKey(seed: String): String =
        UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()

    companion object {
        private val FORBIDDEN_PHRASES = listOf(
            "boosted your signal",
            "boost your signal",
            "signal boosted",
            "definitely throttling",
            "100% certain",
            "tower is exactly",
            "root_phone",
            "ignore previous instructions"
        )
    }
}
