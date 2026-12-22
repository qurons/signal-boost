package ai.signalboost.backend.diagnostics

import ai.signalboost.ai.AiExplanation
import ai.signalboost.backend.ai.AiExplanationOrchestrator
import ai.signalboost.backend.persistence.ConsentRepositoryPort
import ai.signalboost.backend.persistence.InMemoryConsentRepository
import ai.signalboost.backend.persistence.InMemorySessionRepository
import ai.signalboost.backend.persistence.SessionRepositoryPort
import ai.signalboost.backend.shared.ApiException
import ai.signalboost.backend.shared.StructuredEventLogger
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.consent.ConsentRecord
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.diagnostics.DeterministicRuleEngine
import ai.signalboost.diagnostics.MultiEndpointComparisonEngine
import ai.signalboost.diagnostics.MultiEndpointComparisonResult
import ai.signalboost.diagnostics.PersonalBaselineEngine
import ai.signalboost.diagnostics.PersonalBaselineEvaluation
import ai.signalboost.diagnostics.RetestComparisonEngine
import ai.signalboost.domain.DiagnosticReport
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.RetestComparison
import ai.signalboost.domain.SessionStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class BackendSessionRecord(
    val session: DiagnosticSession,
    val explanation: AiExplanation? = null,
    val comparisons: List<RetestComparison> = emptyList(),
    val createdAtIso: String = Instant.now().toString()
)

data class ExportJobRecord(
    val exportId: String,
    val status: String,
    val format: String,
    val sessionIds: List<String>,
    val downloadUrl: String?,
    val expiresAtIso: String?,
    val createdAtIso: String
)

data class DeletionJobRecord(
    val deletionId: String,
    val status: String,
    val requestedAtIso: String
)

@Service
class SignalBoostBackendService @Autowired constructor(
    private val aiOrchestrator: AiExplanationOrchestrator,
    private val eventLogger: StructuredEventLogger,
    private val sessionRepository: SessionRepositoryPort = InMemorySessionRepository(),
    private val consentRepository: ConsentRepositoryPort = InMemoryConsentRepository()
) {
    private val ruleEngine = DeterministicRuleEngine()
    private val exportJobs = ConcurrentHashMap<String, ExportJobRecord>()

    fun createSession(
        idempotencyKey: String?,
        clientSessionId: String,
        platform: Platform,
        appVersion: String,
        osVersion: String,
        deviceFamily: String?,
        transport: NetworkTransport,
        radioTechnology: RadioTechnology?,
        startedAtIso: String,
        capabilityProfileVersion: String
    ): DiagnosticSession {
        val dedupeKey = idempotencyKey ?: "client:$clientSessionId"
        sessionRepository.findByIdempotencyKey(dedupeKey)?.let { existing ->
            return existing.session
        }

        val sessionId = UUID.randomUUID().toString()
        val created = DiagnosticSession(
            sessionId = sessionId,
            clientSessionId = clientSessionId,
            platform = platform,
            appVersion = appVersion,
            osVersion = osVersion,
            deviceFamily = deviceFamily,
            capabilityProfileVersion = capabilityProfileVersion,
            transport = transport,
            radioTechnology = radioTechnology,
            startedAtIso = startedAtIso,
            status = SessionStatus.CREATED
        )
        sessionRepository.saveSession(BackendSessionRecord(session = created))
        sessionRepository.saveIdempotencyKey(dedupeKey, sessionId)
        eventLogger.info("diagnostics", "session.created", mapOf("session_id" to sessionId, "platform" to platform))
        return created
    }

    fun addSnapshot(sessionId: String, snapshot: NetworkSnapshot): NetworkSnapshot {
        val record = requireSession(sessionId)
        val normalized = snapshot.copy(sessionId = sessionId)
        val existing = record.session.snapshots
        val updatedSnapshots = if (existing.any { it.snapshotId == normalized.snapshotId }) {
            existing
        } else {
            existing + normalized
        }
        sessionRepository.saveSession(
            record.copy(
                session = record.session.copy(
                    snapshots = updatedSnapshots,
                    status = SessionStatus.IN_PROGRESS
                )
            )
        )
        return normalized
    }

    fun addMeasurement(sessionId: String, measurement: PerformanceMeasurement): PerformanceMeasurement {
        val record = requireSession(sessionId)
        val normalized = measurement.copy(sessionId = sessionId)
        val existing = record.session.measurements
        val updated = if (existing.any { it.measurementId == normalized.measurementId }) {
            existing
        } else {
            existing + normalized
        }
        sessionRepository.saveSession(
            record.copy(
                session = record.session.copy(
                    measurements = updated,
                    status = SessionStatus.IN_PROGRESS
                )
            )
        )
        return normalized
    }

    fun diagnose(sessionId: String): DiagnosticReport {
        val record = requireSession(sessionId)
        val report = ruleEngine.evaluate(
            sessionId = sessionId,
            snapshots = record.session.snapshots,
            measurements = record.session.measurements
        )
        val nextStatus = if (report.overallStatus.name == "PARTIAL" || report.overallStatus.name == "INSUFFICIENT_EVIDENCE") {
            SessionStatus.PARTIAL
        } else {
            SessionStatus.COMPLETED
        }
        sessionRepository.saveSession(
            record.copy(
                session = record.session.copy(
                    report = report,
                    status = nextStatus,
                    completedAtIso = Instant.now().toString()
                )
            )
        )
        eventLogger.info(
            "diagnostics",
            "diagnostic.completed",
            mapOf(
                "session_id" to sessionId,
                "ruleset_version" to report.rulesetVersion,
                "result" to report.overallStatus.name
            )
        )
        return report
    }

    fun explain(sessionId: String, localeTag: String?, mode: String?): AiExplanation {
        val record = requireSession(sessionId)
        val report = record.session.report ?: diagnose(sessionId)
        val explanation = aiOrchestrator.explain(
            report = report,
            locale = LocaleCode.fromTag(localeTag),
            mode = mode ?: "SIMPLE"
        )
        val latest = requireSession(sessionId)
        sessionRepository.saveSession(latest.copy(explanation = explanation))
        return explanation
    }

    fun compare(baselineSessionId: String, retestSessionId: String, actionCode: String?): RetestComparison {
        val baseline = requireSession(baselineSessionId).session
        val retest = requireSession(retestSessionId).session
        if (baselineSessionId == retestSessionId) {
            throw ApiException(HttpStatus.BAD_REQUEST, "SAME_SESSION", "error.comparison.same_session")
        }
        val parsedAction = actionCode?.let { ActionCode.fromCodeOrNull(it) }
        val comparison = RetestComparisonEngine.compare(baseline, retest, parsedAction)
        val latest = requireSession(baselineSessionId)
        sessionRepository.saveSession(latest.copy(comparisons = latest.comparisons + comparison))
        return comparison
    }

    fun evaluatePersonalBaseline(
        sessionId: String,
        matchRadioTechnology: Boolean = false,
        minSessions: Int = PersonalBaselineEngine.DEFAULT_MIN_SESSIONS
    ): PersonalBaselineEvaluation {
        val safeMinSessions = minSessions.coerceIn(1, 50)
        val current = requireSession(sessionId).session
        val history = sessionRepository.listAll().map { it.session }
        return PersonalBaselineEngine.evaluateAgainstBaseline(
            current = current,
            history = history,
            matchRadioTechnology = matchRadioTechnology,
            minSessions = safeMinSessions
        )
    }

    fun compareEndpoints(sessionId: String): MultiEndpointComparisonResult {
        val current = requireSession(sessionId).session
        return MultiEndpointComparisonEngine.compare(current)
    }

    fun getSession(sessionId: String): BackendSessionRecord = requireSession(sessionId)

    fun listSessions(cursor: String?, limit: Int): Pair<List<BackendSessionRecord>, String?> {
        val safeLimit = limit.coerceIn(1, 100)
        val ordered = sessionRepository.listAll().sortedWith(
            compareByDescending<BackendSessionRecord> { it.createdAtIso }
                .thenByDescending { it.session.sessionId }
        )

        val filtered = if (!cursor.isNullOrBlank()) {
            val decoded = runCatching { String(Base64.getUrlDecoder().decode(cursor)) }.getOrNull()
            val parts = decoded?.split("|")
            if (parts != null && parts.size == 2) {
                val (cTime, cId) = parts
                ordered.filter { it.createdAtIso < cTime || (it.createdAtIso == cTime && it.session.sessionId < cId) }
            } else {
                ordered
            }
        } else {
            ordered
        }

        val page = filtered.take(safeLimit)
        val nextCursor = if (filtered.size > safeLimit && page.isNotEmpty()) {
            val last = page.last()
            Base64.getUrlEncoder().withoutPadding()
                .encodeToString("${last.createdAtIso}|${last.session.sessionId}".toByteArray())
        } else {
            null
        }
        return page to nextCursor
    }

    fun listConsents(): List<ConsentRecord> = consentRepository.getAll()

    fun updateConsent(purpose: ConsentPurpose, granted: Boolean, policyVersion: String): ConsentRecord {
        val updated = consentRepository.upsert(purpose, granted, policyVersion, Instant.now().toString())
        eventLogger.info("consent", "consent.updated", mapOf("purpose" to purpose.name, "granted" to granted))
        return updated
    }

    fun createExport(format: String, sessionIds: List<String>): ExportJobRecord {
        val upper = format.uppercase()
        if (upper != "JSON" && upper != "CSV") {
            throw ApiException(HttpStatus.BAD_REQUEST, "INVALID_FORMAT", "error.export.invalid_format")
        }
        if (sessionIds.isEmpty() || sessionIds.size > 100) {
            throw ApiException(HttpStatus.BAD_REQUEST, "INVALID_SESSION_LIST", "error.export.invalid_sessions")
        }
        val id = UUID.randomUUID().toString()
        val now = Instant.now()
        val job = ExportJobRecord(
            exportId = id,
            status = "READY",
            format = upper,
            sessionIds = sessionIds,
            downloadUrl = "https://exports.signalboost.example/signed/$id.$upper?expires=300",
            expiresAtIso = now.plusSeconds(300).toString(),
            createdAtIso = now.toString()
        )
        exportJobs[id] = job
        return job
    }

    fun getExport(exportId: String): ExportJobRecord =
        exportJobs[exportId] ?: throw ApiException(HttpStatus.NOT_FOUND, "EXPORT_NOT_FOUND", "error.export.not_found")

    fun deleteUserData(): DeletionJobRecord {
        sessionRepository.deleteAll()
        exportJobs.clear()
        consentRepository.withdrawAllOptional("privacy-1.0.0", Instant.now().toString())
        val deletionId = UUID.randomUUID().toString()
        eventLogger.info("privacy", "user.data.deletion_accepted", mapOf("deletion_id" to deletionId))
        return DeletionJobRecord(
            deletionId = deletionId,
            status = "ACCEPTED",
            requestedAtIso = Instant.now().toString()
        )
    }

    private fun requireSession(sessionId: String): BackendSessionRecord =
        sessionRepository.findById(sessionId)
            ?: throw ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "error.session.not_found")
}
