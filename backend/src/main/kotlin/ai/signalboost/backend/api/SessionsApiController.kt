package ai.signalboost.backend.api

import ai.signalboost.backend.diagnostics.SignalBoostBackendService
import ai.signalboost.backend.shared.CorrelationContext
import ai.signalboost.backend.shared.IDEMPOTENCY_KEY_HEADER
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.diagnostics.DeterministicRuleEngine
import kotlinx.serialization.Serializable
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@Serializable
data class CreateSessionApiRequest(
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
data class MetricApiInput(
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
data class SubmitSnapshotApiRequest(
    val snapshotId: String = UUID.randomUUID().toString(),
    val capturedAt: String,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology? = null,
    val internetValidated: Boolean? = null,
    val captivePortalDetected: Boolean? = null,
    val capabilityProfileVersion: String,
    val metrics: List<MetricApiInput>,
    val qualityFlags: Set<QualityFlag> = emptySet()
)

@Serializable
data class SubmitMeasurementApiRequest(
    val measurementId: String = UUID.randomUUID().toString(),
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
data class ExplanationApiRequest(
    val locale: String? = "en",
    val mode: String? = "SIMPLE"
)

@Serializable
data class ComparisonApiRequest(
    val retestSessionId: String,
    val actionTakenCode: String? = null
)

@RestController
@RequestMapping("/api/v1/sessions")
class SessionsApiController(
    private val service: SignalBoostBackendService
) {

    @PostMapping
    fun createSession(
        @RequestHeader(name = IDEMPOTENCY_KEY_HEADER, required = false) idempotencyKey: String?,
        @RequestBody req: CreateSessionApiRequest
    ): ResponseEntity<Map<String, Any?>> {
        val created = service.createSession(
            idempotencyKey = idempotencyKey,
            clientSessionId = req.clientSessionId,
            platform = req.platform,
            appVersion = req.appVersion,
            osVersion = req.osVersion,
            deviceFamily = req.deviceFamily,
            transport = req.transport,
            radioTechnology = req.radioTechnology,
            startedAtIso = req.startedAt,
            capabilityProfileVersion = req.capabilityProfileVersion
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(
            mapOf(
                "sessionId" to created.sessionId,
                "status" to created.status.name,
                "rulesetVersion" to DeterministicRuleEngine.RULESET_VERSION,
                "correlationId" to CorrelationContext.current()
            )
        )
    }

    @GetMapping
    fun listSessions(
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "20") limit: Int
    ): Map<String, Any?> {
        val (records, nextCursor) = service.listSessions(cursor, limit)
        val items = records.map { rec ->
            mapOf(
                "sessionId" to rec.session.sessionId,
                "startedAt" to rec.session.startedAtIso,
                "completedAt" to rec.session.completedAtIso,
                "transport" to rec.session.transport.name,
                "status" to rec.session.status.name,
                "overallStatus" to (rec.session.report?.overallStatus?.name ?: "INSUFFICIENT_EVIDENCE"),
                "confidence" to (rec.session.report?.confidence?.name ?: "LOW")
            )
        }
        return mapOf(
            "items" to items,
            "nextCursor" to nextCursor,
            "correlationId" to CorrelationContext.current()
        )
    }

    @GetMapping("/{id}")
    fun getSession(@PathVariable id: String): Map<String, Any?> {
        val rec = service.getSession(id)
        return mapOf(
            "session" to rec.session,
            "snapshots" to rec.session.snapshots,
            "measurements" to rec.session.measurements,
            "findings" to (rec.session.report?.findings ?: emptyList()),
            "explanation" to rec.explanation,
            "correlationId" to CorrelationContext.current()
        )
    }

    @PostMapping("/{id}/snapshots")
    fun submitSnapshot(
        @PathVariable id: String,
        @RequestBody req: SubmitSnapshotApiRequest
    ): ResponseEntity<Map<String, Any?>> {
        val existing = service.getSession(id).session
        val snapshot = NetworkSnapshot(
            snapshotId = req.snapshotId,
            sessionId = id,
            platform = existing.platform,
            capturedAtIso = req.capturedAt,
            transport = req.transport,
            radioTechnology = req.radioTechnology,
            internetValidated = req.internetValidated,
            captivePortalDetected = req.captivePortalDetected,
            capabilityProfileVersion = req.capabilityProfileVersion,
            metrics = req.metrics.map { m ->
                MetricValue(
                    metricId = m.metricId,
                    code = m.code,
                    rawValue = m.rawValue,
                    numericValue = m.numericValue,
                    unit = m.unit,
                    source = m.source,
                    observedAtIso = m.observedAt,
                    collectedAtIso = m.collectedAt,
                    availability = m.availability,
                    limitationReason = m.limitationReason,
                    quality = m.quality
                )
            },
            qualityFlags = req.qualityFlags
        )
        val saved = service.addSnapshot(id, snapshot)
        return ResponseEntity.status(HttpStatus.CREATED).body(
            mapOf(
                "snapshotId" to saved.snapshotId,
                "sessionId" to id,
                "correlationId" to CorrelationContext.current()
            )
        )
    }

    @PostMapping("/{id}/measurements")
    fun submitMeasurement(
        @PathVariable id: String,
        @RequestBody req: SubmitMeasurementApiRequest
    ): ResponseEntity<Map<String, Any?>> {
        val measurement = PerformanceMeasurement(
            measurementId = req.measurementId,
            sessionId = id,
            testMethodVersion = req.testMethodVersion,
            endpointId = req.endpointId,
            endpointRegion = req.endpointRegion,
            protocol = req.protocol,
            startedAtIso = req.startedAt,
            completedAtIso = req.completedAt,
            downloadBps = req.downloadBps,
            uploadBps = req.uploadBps,
            latencyMs = req.latencyMs,
            jitterMs = req.jitterMs,
            jitterMethod = req.jitterMethod,
            packetLossRatio = req.packetLossRatio,
            packetLossMethod = req.packetLossMethod,
            dnsDurationMs = req.dnsDurationMs,
            dnsResolverPath = req.dnsResolverPath,
            bytesDownloaded = req.bytesDownloaded,
            bytesUploaded = req.bytesUploaded,
            status = req.status,
            qualityFlags = req.qualityFlags
        )
        val saved = service.addMeasurement(id, measurement)
        return ResponseEntity.status(HttpStatus.CREATED).body(
            mapOf(
                "measurementId" to saved.measurementId,
                "sessionId" to id,
                "correlationId" to CorrelationContext.current()
            )
        )
    }

    @PostMapping("/{id}/diagnose")
    fun diagnose(@PathVariable id: String): Map<String, Any?> {
        val report = service.diagnose(id)
        return mapOf(
            "sessionId" to report.sessionId,
            "diagnosisVersion" to report.diagnosisVersion,
            "rulesetVersion" to report.rulesetVersion,
            "scoringVersion" to report.scoringVersion,
            "findings" to report.findings,
            "componentScores" to report.componentScores,
            "overallStatus" to report.overallStatus.name,
            "confidence" to report.confidence.name,
            "unknowns" to report.unknowns,
            "createdAt" to report.createdAtIso,
            "correlationId" to CorrelationContext.current()
        )
    }

    @PostMapping("/{id}/explanation")
    fun explain(
        @PathVariable id: String,
        @RequestBody(required = false) req: ExplanationApiRequest?
    ): Map<String, Any?> {
        val exp = service.explain(id, req?.locale, req?.mode)
        return mapOf(
            "schemaVersion" to exp.schemaVersion,
            "headline" to exp.headline,
            "plainLanguageSummary" to exp.plainLanguageSummary,
            "likelyCauses" to exp.likelyCauses,
            "evidenceRefs" to exp.evidenceRefs,
            "alternativeExplanations" to exp.alternativeExplanations,
            "unknowns" to exp.unknowns,
            "recommendedActions" to exp.recommendedActions,
            "retestRecommended" to exp.retestRecommended,
            "fallbackUsed" to exp.fallbackUsed,
            "validationStatus" to exp.validationStatus.name,
            "provider" to exp.provider,
            "modelId" to exp.modelId,
            "promptVersion" to exp.promptVersion,
            "correlationId" to CorrelationContext.current()
        )
    }

    @PostMapping("/{id}/comparison")
    fun compare(
        @PathVariable id: String,
        @RequestBody req: ComparisonApiRequest
    ): Map<String, Any?> {
        val cmp = service.compare(id, req.retestSessionId, req.actionTakenCode)
        return mapOf(
            "comparisonId" to cmp.comparisonId,
            "baselineSessionId" to cmp.baselineSessionId,
            "retestSessionId" to cmp.retestSessionId,
            "methodComparability" to cmp.methodComparability.name,
            "differences" to cmp.differences,
            "deltas" to mapOf(
                "downloadDeltaPct" to cmp.downloadDeltaPct,
                "uploadDeltaPct" to cmp.uploadDeltaPct,
                "latencyDeltaMs" to cmp.latencyDeltaMs,
                "rsrpDeltaDbm" to cmp.rsrpDeltaDbm
            ),
            "outcome" to cmp.outcome.name,
            "correlationId" to CorrelationContext.current()
        )
    }

    @GetMapping("/{id}/baseline")
    fun getPersonalBaseline(
        @PathVariable id: String,
        @RequestParam(defaultValue = "false") matchRadioTechnology: Boolean,
        @RequestParam(defaultValue = "3") minSessions: Int
    ): Map<String, Any?> {
        val eval = service.evaluatePersonalBaseline(id, matchRadioTechnology, minSessions)
        return mapOf(
            "sessionId" to eval.sessionId,
            "baselineVersion" to eval.profile.baselineVersion,
            "status" to eval.profile.status.name,
            "transport" to eval.profile.transport.name,
            "radioTechnology" to eval.profile.radioTechnology?.name,
            "sessionCount" to eval.profile.sessionCount,
            "minSessionsRequired" to eval.profile.minSessionsRequired,
            "confidence" to eval.profile.confidence.name,
            "methodComparability" to eval.methodComparability.name,
            "deviation" to eval.deviation.name,
            "profile" to eval.profile,
            "deltas" to mapOf(
                "downloadDeltaPct" to eval.downloadDeltaPct,
                "uploadDeltaPct" to eval.uploadDeltaPct,
                "latencyDeltaMs" to eval.latencyDeltaMs,
                "signalDeltaDbm" to eval.signalDeltaDbm
            ),
            "notes" to eval.notes,
            "correlationId" to CorrelationContext.current()
        )
    }

    @GetMapping("/{id}/endpoints-comparison")
    fun getMultiEndpointComparison(@PathVariable id: String): Map<String, Any?> {
        val result = service.compareEndpoints(id)
        return mapOf(
            "engineVersion" to result.engineVersion,
            "sessionId" to result.sessionId,
            "verdict" to result.verdict.name,
            "confidence" to result.confidence.name,
            "endpoints" to result.endpoints,
            "downloadRatioMaxToMin" to result.downloadRatioMaxToMin,
            "latencySpreadMs" to result.latencySpreadMs,
            "notes" to result.notes,
            "correlationId" to CorrelationContext.current()
        )
    }
}
