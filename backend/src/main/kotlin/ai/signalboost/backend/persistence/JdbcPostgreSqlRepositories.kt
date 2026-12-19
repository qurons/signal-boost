package ai.signalboost.backend.persistence

import ai.signalboost.ai.AiExplanation
import ai.signalboost.backend.diagnostics.BackendSessionRecord
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.consent.ConsentRecord
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.HypothesisCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.OverallStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.contracts.Severity
import ai.signalboost.diagnostics.DeterministicRuleEngine
import ai.signalboost.domain.ComparisonOutcome
import ai.signalboost.domain.DiagnosticFinding
import ai.signalboost.domain.DiagnosticReport
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.MethodComparability
import ai.signalboost.domain.RetestComparison
import ai.signalboost.domain.SessionStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.flywaydb.core.Flyway
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.SqlParameterValue
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.sql.ResultSet
import java.sql.Types
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource

/**
 * Optional JDBC DataSource / JdbcTemplate / Flyway wiring activated ONLY when
 * `signalboost.persistence.mode=jdbc`.
 * Keeps `signalboost.persistence.mode=memory` completely independent of external PostgreSQL.
 */
@Configuration
@ConditionalOnProperty(name = ["signalboost.persistence.mode"], havingValue = "jdbc")
class JdbcPersistenceConfiguration {

    @Bean
    @ConditionalOnMissingBean(DataSource::class)
    fun signalBoostDataSource(
        @Value("\${spring.datasource.url}") url: String,
        @Value("\${spring.datasource.username:}") username: String,
        @Value("\${spring.datasource.password:}") password: String,
        @Value("\${spring.datasource.driver-class-name:}") driverClassName: String
    ): DataSource {
        val builder = DataSourceBuilder.create().url(url)
        if (username.isNotBlank()) {
            builder.username(username)
            builder.password(password)
        }
        if (driverClassName.isNotBlank()) {
            builder.driverClassName(driverClassName)
        }
        return builder.build()
    }

    @Bean
    @ConditionalOnMissingBean(JdbcTemplate::class)
    fun signalBoostJdbcTemplate(dataSource: DataSource): JdbcTemplate = JdbcTemplate(dataSource)

    @Bean
    @ConditionalOnProperty(name = ["signalboost.persistence.flyway-enabled"], havingValue = "true")
    fun signalBoostFlyway(dataSource: DataSource): Flyway {
        val flyway = Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .load()
        flyway.migrate()
        return flyway
    }
}

@Serializable
private data class SnapshotCapabilityPayload(
    val snapshotId: String,
    val platform: Platform,
    val capabilityProfileVersion: String,
    val internetValidated: Boolean? = null,
    val captivePortalDetected: Boolean? = null
)

@Serializable
private data class MeasurementQualityPayload(
    val measurementId: String,
    val flags: List<QualityFlag> = emptyList(),
    val latencySampleCount: Int = 0,
    val jitterMethod: String? = null,
    val packetLossMethod: String? = null,
    val dnsResolverPath: String? = null
)

@Serializable
private data class ComparisonDeltaPayload(
    val comparisonId: String,
    val actionTakenCode: ActionCode? = null,
    val differences: List<String> = emptyList(),
    val downloadDeltaPct: Double? = null,
    val uploadDeltaPct: Double? = null,
    val latencyDeltaMs: Double? = null,
    val rsrpDeltaDbm: Double? = null
)

private data class SessionHeaderRow(
    val sessionId: String,
    val clientSessionId: String,
    val platform: Platform,
    val osVersion: String,
    val appVersion: String,
    val deviceFamily: String?,
    val capabilityProfileVersion: String,
    val startedAtIso: String,
    val completedAtIso: String?,
    val transport: NetworkTransport,
    val status: SessionStatus,
    val rulesetVersion: String,
    val scoringVersion: String,
    val overallStatus: OverallStatus,
    val confidenceBand: ConfidenceBand,
    val createdAtIso: String
)

private data class PersistedFindingRow(
    val findingId: String,
    val ruleId: String,
    val ruleVersion: String,
    val category: HypothesisCode,
    val severity: Severity,
    val confidence: ConfidenceBand,
    val evidenceRefs: List<String>,
    val limitations: List<String>
)

/**
 * JDBC PostgreSQL repository persisting against `V1__initial_schema.sql` tables:
 * `device_profile`, `diagnostic_session`, `network_snapshot`, `performance_measurement`,
 * `diagnostic_finding`, `retest_comparison`, `ai_explanation`.
 *
 * Compatible with both PostgreSQL 16 (`CAST(? AS JSONB)`) and H2 in PostgreSQL mode (`? FORMAT JSON`).
 */
@Repository
@ConditionalOnProperty(name = ["signalboost.persistence.mode"], havingValue = "jdbc")
class JdbcSessionRepository(
    private val jdbcTemplate: JdbcTemplate,
    private val json: Json
) : SessionRepositoryPort {

    private val ruleEngine = DeterministicRuleEngine()
    private val idempotencyIndex = ConcurrentHashMap<String, String>()

    private val isH2Database: Boolean by lazy {
        runCatching {
            jdbcTemplate.dataSource?.connection?.use { conn ->
                conn.metaData.databaseProductName.contains("H2", ignoreCase = true)
            } ?: false
        }.getOrDefault(false)
    }

    private fun jsonPlaceholder(): String = if (isH2Database) "? FORMAT JSON" else "CAST(? AS JSONB)"

    override fun saveSession(record: BackendSessionRecord): BackendSessionRecord {
        val session = record.session
        val sessionUuid = toUuid(session.sessionId)
        val clientUuid = toUuid(session.clientSessionId)
        val deviceProfileUuid = upsertDeviceProfile(session)

        val startedAt = parseOffsetDateTime(session.startedAtIso)
        val completedAt = session.completedAtIso?.let(::parseOffsetDateTime)
        val createdAt = parseOffsetDateTime(record.createdAtIso)

        val rulesetVersion = session.report?.rulesetVersion ?: DeterministicRuleEngine.RULESET_VERSION
        val scoringVersion = session.report?.scoringVersion ?: DeterministicRuleEngine.SCORING_VERSION
        val overallStatus = session.report?.overallStatus?.name ?: OverallStatus.INSUFFICIENT_EVIDENCE.name
        val confidenceBand = session.report?.confidence?.name ?: ConfidenceBand.LOW.name

        val updatedRows = jdbcTemplate.update(
            """
            UPDATE diagnostic_session
            SET completed_at = ?,
                transport = ?,
                status = ?,
                ruleset_version = ?,
                scoring_version = ?,
                overall_status = ?,
                confidence_band = ?
            WHERE id = ?
            """.trimIndent(),
            nullableTimestampTz(completedAt),
            session.transport.name,
            session.status.name,
            rulesetVersion,
            scoringVersion,
            overallStatus,
            confidenceBand,
            sessionUuid
        )

        if (updatedRows == 0) {
            jdbcTemplate.update(
                """
                INSERT INTO diagnostic_session (
                    id, account_id, device_profile_id, client_session_id,
                    started_at, completed_at, transport, status,
                    ruleset_version, scoring_version, overall_status, confidence_band, created_at
                ) VALUES (?, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                sessionUuid,
                deviceProfileUuid,
                clientUuid,
                nullableTimestampTz(startedAt),
                nullableTimestampTz(completedAt),
                session.transport.name,
                session.status.name,
                rulesetVersion,
                scoringVersion,
                overallStatus,
                confidenceBand,
                nullableTimestampTz(createdAt)
            )
        }

        syncSnapshots(sessionUuid, session.snapshots)
        syncMeasurements(sessionUuid, session.measurements)
        session.report?.let { report -> syncFindings(sessionUuid, report.findings) }
        record.explanation?.let { explanation -> syncExplanation(sessionUuid, explanation) }
        syncComparisons(sessionUuid, record.comparisons)

        return record
    }

    override fun findById(sessionId: String): BackendSessionRecord? {
        val sessionUuid = toUuid(sessionId)
        val headers = jdbcTemplate.query(
            """
            SELECT s.id, s.client_session_id, s.started_at, s.completed_at,
                   s.transport, s.status, s.ruleset_version, s.scoring_version,
                   s.overall_status, s.confidence_band, s.created_at,
                   d.platform, d.os_version, d.app_version, d.device_family, d.capability_version
            FROM diagnostic_session s
            JOIN device_profile d ON d.id = s.device_profile_id
            WHERE s.id = ?
            """.trimIndent(),
            { rs, _ -> mapSessionHeader(rs) },
            sessionUuid
        )
        val header = headers.firstOrNull() ?: return null
        return hydrateSession(header)
    }

    override fun findByIdempotencyKey(idempotencyKey: String): BackendSessionRecord? {
        idempotencyIndex[idempotencyKey]?.let { existingId ->
            return findById(existingId)
        }
        if (idempotencyKey.startsWith("client:")) {
            val rawClientId = idempotencyKey.removePrefix("client:")
            val clientUuid = toUuid(rawClientId)
            val ids = jdbcTemplate.query(
                "SELECT id FROM diagnostic_session WHERE client_session_id = ? ORDER BY created_at DESC",
                { rs, _ -> readUuidString(rs, "id") },
                clientUuid
            )
            val matchedId = ids.firstOrNull() ?: return null
            return findById(matchedId)
        }
        return null
    }

    override fun saveIdempotencyKey(idempotencyKey: String, sessionId: String) {
        idempotencyIndex[idempotencyKey] = sessionId
    }

    override fun listAll(): List<BackendSessionRecord> {
        val headers = jdbcTemplate.query(
            """
            SELECT s.id, s.client_session_id, s.started_at, s.completed_at,
                   s.transport, s.status, s.ruleset_version, s.scoring_version,
                   s.overall_status, s.confidence_band, s.created_at,
                   d.platform, d.os_version, d.app_version, d.device_family, d.capability_version
            FROM diagnostic_session s
            JOIN device_profile d ON d.id = s.device_profile_id
            ORDER BY s.created_at DESC, s.id DESC
            """.trimIndent()
        ) { rs, _ -> mapSessionHeader(rs) }

        return headers.map { hydrateSession(it) }
    }

    override fun deleteAll() {
        jdbcTemplate.update("DELETE FROM retest_comparison")
        jdbcTemplate.update("DELETE FROM ai_explanation")
        jdbcTemplate.update("DELETE FROM diagnostic_finding")
        jdbcTemplate.update("DELETE FROM performance_measurement")
        jdbcTemplate.update("DELETE FROM network_snapshot")
        jdbcTemplate.update("DELETE FROM diagnostic_session")
        jdbcTemplate.update("DELETE FROM device_profile")
        idempotencyIndex.clear()
    }

    private fun upsertDeviceProfile(session: DiagnosticSession): UUID {
        val key = "device:${session.platform.name}:${session.osVersion}:${session.appVersion}:" +
            "${session.deviceFamily.orEmpty()}:${session.capabilityProfileVersion}"
        val profileUuid = UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8))
        val exists = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM device_profile WHERE id = ?",
            Int::class.javaObjectType,
            profileUuid
        ) ?: 0
        if (exists == 0) {
            jdbcTemplate.update(
                """
                INSERT INTO device_profile (
                    id, account_id, platform, os_version, app_version, device_family, capability_version
                ) VALUES (?, NULL, ?, ?, ?, ?, ?)
                """.trimIndent(),
                profileUuid,
                session.platform.name,
                session.osVersion,
                session.appVersion,
                nullableVarchar(session.deviceFamily),
                session.capabilityProfileVersion
            )
        }
        return profileUuid
    }

    private fun syncSnapshots(sessionUuid: UUID, snapshots: List<NetworkSnapshot>) {
        if (snapshots.isEmpty()) return
        val existingIds = jdbcTemplate.query(
            "SELECT id FROM network_snapshot WHERE session_id = ?",
            { rs, _ -> toUuid(readUuidString(rs, "id")) },
            sessionUuid
        ).toSet()

        val jp = jsonPlaceholder()
        snapshots.forEach { snapshot ->
            val snapUuid = toUuid(snapshot.snapshotId)
            if (snapUuid !in existingIds) {
                val metricJson = json.encodeToString(snapshot.metrics)
                val capabilityJson = json.encodeToString(
                    SnapshotCapabilityPayload(
                        snapshotId = snapshot.snapshotId,
                        platform = snapshot.platform,
                        capabilityProfileVersion = snapshot.capabilityProfileVersion,
                        internetValidated = snapshot.internetValidated,
                        captivePortalDetected = snapshot.captivePortalDetected
                    )
                )
                val qualityJson = json.encodeToString(snapshot.qualityFlags.toList())
                jdbcTemplate.update(
                    """
                    INSERT INTO network_snapshot (
                        id, session_id, captured_at, transport, rat,
                        metric_payload, capability_payload, quality_payload
                    ) VALUES (?, ?, ?, ?, ?, $jp, $jp, $jp)
                    """.trimIndent(),
                    snapUuid,
                    sessionUuid,
                    nullableTimestampTz(parseOffsetDateTime(snapshot.capturedAtIso)),
                    snapshot.transport.name,
                    nullableVarchar(snapshot.radioTechnology?.name),
                    metricJson,
                    capabilityJson,
                    qualityJson
                )
            }
        }
    }

    private fun syncMeasurements(sessionUuid: UUID, measurements: List<PerformanceMeasurement>) {
        if (measurements.isEmpty()) return
        val existingIds = jdbcTemplate.query(
            "SELECT id FROM performance_measurement WHERE session_id = ?",
            { rs, _ -> toUuid(readUuidString(rs, "id")) },
            sessionUuid
        ).toSet()

        val jp = jsonPlaceholder()
        measurements.forEach { m ->
            val measUuid = toUuid(m.measurementId)
            if (measUuid !in existingIds) {
                val qualityJson = json.encodeToString(
                    MeasurementQualityPayload(
                        measurementId = m.measurementId,
                        flags = m.qualityFlags.toList(),
                        latencySampleCount = m.latencySampleCount,
                        jitterMethod = m.jitterMethod,
                        packetLossMethod = m.packetLossMethod,
                        dnsResolverPath = m.dnsResolverPath
                    )
                )
                jdbcTemplate.update(
                    """
                    INSERT INTO performance_measurement (
                        id, session_id, test_method_version, endpoint_id, endpoint_region, protocol,
                        started_at, completed_at, download_bps, upload_bps, latency_ms, jitter_ms,
                        packet_loss_ratio, dns_duration_ms, bytes_downloaded, bytes_uploaded,
                        status, quality_flags
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, $jp)
                    """.trimIndent(),
                    measUuid,
                    sessionUuid,
                    m.testMethodVersion,
                    m.endpointId,
                    m.endpointRegion,
                    m.protocol,
                    nullableTimestampTz(parseOffsetDateTime(m.startedAtIso)),
                    nullableTimestampTz(parseOffsetDateTime(m.completedAtIso)),
                    nullableBigInt(m.downloadBps),
                    nullableBigInt(m.uploadBps),
                    nullableNumeric(m.latencyMs),
                    nullableNumeric(m.jitterMs),
                    nullableNumeric(m.packetLossRatio),
                    nullableNumeric(m.dnsDurationMs),
                    m.bytesDownloaded,
                    m.bytesUploaded,
                    m.status.name,
                    qualityJson
                )
            }
        }
    }

    private fun syncFindings(sessionUuid: UUID, findings: List<DiagnosticFinding>) {
        jdbcTemplate.update("DELETE FROM diagnostic_finding WHERE session_id = ?", sessionUuid)
        val jp = jsonPlaceholder()
        findings.forEach { finding ->
            jdbcTemplate.update(
                """
                INSERT INTO diagnostic_finding (
                    id, session_id, rule_id, rule_version, category,
                    severity, confidence_band, evidence_refs, limitations
                ) VALUES (?, ?, ?, ?, ?, ?, ?, $jp, $jp)
                """.trimIndent(),
                toUuid(finding.findingId),
                sessionUuid,
                finding.ruleId,
                finding.ruleVersion,
                finding.category.name,
                finding.severity.name,
                finding.confidence.name,
                json.encodeToString(finding.evidenceRefs),
                json.encodeToString(finding.limitations)
            )
        }
    }

    private fun syncExplanation(sessionUuid: UUID, explanation: AiExplanation) {
        jdbcTemplate.update("DELETE FROM ai_explanation WHERE session_id = ?", sessionUuid)
        val jp = jsonPlaceholder()
        jdbcTemplate.update(
            """
            INSERT INTO ai_explanation (
                id, session_id, provider, model_id, prompt_version,
                schema_version, response_payload, validation_status, fallback_used
            ) VALUES (?, ?, ?, ?, ?, ?, $jp, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            sessionUuid,
            nullableVarchar(explanation.provider),
            nullableVarchar(explanation.modelId),
            nullableVarchar(explanation.promptVersion),
            explanation.schemaVersion,
            json.encodeToString(explanation),
            explanation.validationStatus.name,
            explanation.fallbackUsed
        )
    }

    private fun syncComparisons(sessionUuid: UUID, comparisons: List<RetestComparison>) {
        if (comparisons.isEmpty()) return
        val existingIds = jdbcTemplate.query(
            "SELECT id FROM retest_comparison WHERE baseline_session_id = ?",
            { rs, _ -> toUuid(readUuidString(rs, "id")) },
            sessionUuid
        ).toSet()

        val jp = jsonPlaceholder()
        comparisons.forEach { cmp ->
            val cmpUuid = toUuid(cmp.comparisonId)
            if (cmpUuid !in existingIds) {
                val deltaJson = json.encodeToString(
                    ComparisonDeltaPayload(
                        comparisonId = cmp.comparisonId,
                        actionTakenCode = cmp.actionTakenCode,
                        differences = cmp.differences,
                        downloadDeltaPct = cmp.downloadDeltaPct,
                        uploadDeltaPct = cmp.uploadDeltaPct,
                        latencyDeltaMs = cmp.latencyDeltaMs,
                        rsrpDeltaDbm = cmp.rsrpDeltaDbm
                    )
                )
                jdbcTemplate.update(
                    """
                    INSERT INTO retest_comparison (
                        id, baseline_session_id, retest_session_id,
                        method_comparability, delta_payload, outcome, created_at
                    ) VALUES (?, ?, ?, ?, $jp, ?, ?)
                    """.trimIndent(),
                    cmpUuid,
                    toUuid(cmp.baselineSessionId),
                    toUuid(cmp.retestSessionId),
                    cmp.methodComparability.name,
                    deltaJson,
                    cmp.outcome.name,
                    nullableTimestampTz(parseOffsetDateTime(cmp.createdAtIso))
                )
            }
        }
    }

    private fun hydrateSession(header: SessionHeaderRow): BackendSessionRecord {
        val sessionUuid = toUuid(header.sessionId)
        val snapshots = loadSnapshots(sessionUuid, header.sessionId, header.platform, header.capabilityProfileVersion)
        val measurements = loadMeasurements(sessionUuid, header.sessionId)
        val persistedFindings = loadFindings(sessionUuid)
        val explanation = loadExplanation(sessionUuid)
        val comparisons = loadComparisons(sessionUuid)

        val report = if (
            header.status == SessionStatus.COMPLETED ||
            header.status == SessionStatus.PARTIAL ||
            header.completedAtIso != null ||
            persistedFindings.isNotEmpty()
        ) {
            val evaluated = ruleEngine.evaluate(
                sessionId = header.sessionId,
                snapshots = snapshots,
                measurements = measurements,
                evaluatedAtIso = header.completedAtIso ?: header.createdAtIso
            )
            val evaluatedByRule = evaluated.findings.associateBy { it.ruleId }
            val hydratedFindings = if (persistedFindings.isNotEmpty()) {
                persistedFindings.map { pf ->
                    val matched = evaluatedByRule[pf.ruleId]
                    DiagnosticFinding(
                        findingId = matched?.findingId ?: pf.findingId,
                        ruleId = pf.ruleId,
                        ruleVersion = pf.ruleVersion,
                        category = pf.category,
                        severity = pf.severity,
                        confidence = pf.confidence,
                        evidenceRefs = pf.evidenceRefs,
                        limitations = pf.limitations,
                        alternativeHypotheses = matched?.alternativeHypotheses ?: emptyList(),
                        allowedActionCodes = matched?.allowedActionCodes ?: emptyList()
                    )
                }
            } else {
                emptyList()
            }
            DiagnosticReport(
                sessionId = header.sessionId,
                diagnosisVersion = evaluated.diagnosisVersion,
                rulesetVersion = header.rulesetVersion,
                scoringVersion = header.scoringVersion,
                findings = hydratedFindings,
                componentScores = evaluated.componentScores,
                overallStatus = header.overallStatus,
                confidence = header.confidenceBand,
                unknowns = evaluated.unknowns,
                createdAtIso = header.completedAtIso ?: header.createdAtIso
            )
        } else {
            null
        }

        val session = DiagnosticSession(
            sessionId = header.sessionId,
            clientSessionId = header.clientSessionId,
            platform = header.platform,
            appVersion = header.appVersion,
            osVersion = header.osVersion,
            deviceFamily = header.deviceFamily,
            capabilityProfileVersion = header.capabilityProfileVersion,
            transport = header.transport,
            radioTechnology = snapshots.lastOrNull()?.radioTechnology,
            startedAtIso = header.startedAtIso,
            completedAtIso = header.completedAtIso,
            status = header.status,
            snapshots = snapshots,
            measurements = measurements,
            report = report
        )

        return BackendSessionRecord(
            session = session,
            explanation = explanation,
            comparisons = comparisons,
            createdAtIso = header.createdAtIso
        )
    }

    private fun loadSnapshots(
        sessionUuid: UUID,
        sessionId: String,
        defaultPlatform: Platform,
        defaultCapabilityVersion: String
    ): List<NetworkSnapshot> = jdbcTemplate.query(
        """
        SELECT id, captured_at, transport, rat, metric_payload, capability_payload, quality_payload
        FROM network_snapshot
        WHERE session_id = ?
        ORDER BY captured_at ASC, id ASC
        """.trimIndent(),
        { rs, _ ->
            val idStr = readUuidString(rs, "id")
            val metricsJson = readJsonColumn(rs, "metric_payload")
            val capabilityJson = readJsonColumn(rs, "capability_payload")
            val qualityJson = readJsonColumn(rs, "quality_payload")

            val metrics = json.decodeFromString<List<MetricValue>>(metricsJson)
            val cap = runCatching {
                json.decodeFromString<SnapshotCapabilityPayload>(capabilityJson)
            }.getOrNull()
            val qualityFlags = json.decodeFromString<List<QualityFlag>>(qualityJson).toSet()

            NetworkSnapshot(
                snapshotId = cap?.snapshotId ?: idStr,
                sessionId = sessionId,
                platform = cap?.platform ?: defaultPlatform,
                capturedAtIso = readInstantIso(rs, "captured_at") ?: Instant.now().toString(),
                transport = NetworkTransport.valueOf(rs.getString("transport")),
                radioTechnology = rs.getString("rat")?.let { RadioTechnology.valueOf(it) },
                internetValidated = cap?.internetValidated,
                captivePortalDetected = cap?.captivePortalDetected,
                capabilityProfileVersion = cap?.capabilityProfileVersion ?: defaultCapabilityVersion,
                metrics = metrics,
                qualityFlags = qualityFlags
            )
        },
        sessionUuid
    )

    private fun loadMeasurements(sessionUuid: UUID, sessionId: String): List<PerformanceMeasurement> =
        jdbcTemplate.query(
            """
            SELECT id, test_method_version, endpoint_id, endpoint_region, protocol,
                   started_at, completed_at, download_bps, upload_bps, latency_ms, jitter_ms,
                   packet_loss_ratio, dns_duration_ms, bytes_downloaded, bytes_uploaded,
                   status, quality_flags
            FROM performance_measurement
            WHERE session_id = ?
            ORDER BY started_at ASC, id ASC
            """.trimIndent(),
            { rs, _ ->
                val idStr = readUuidString(rs, "id")
                val qualityRaw = readJsonColumn(rs, "quality_flags").trim()
                val qualityPayload = if (qualityRaw.startsWith("[")) {
                    MeasurementQualityPayload(
                        measurementId = idStr,
                        flags = json.decodeFromString<List<QualityFlag>>(qualityRaw)
                    )
                } else {
                    json.decodeFromString<MeasurementQualityPayload>(qualityRaw)
                }

                // Never substitute SQL NULL numeric metrics with 0.
                PerformanceMeasurement(
                    measurementId = qualityPayload.measurementId,
                    sessionId = sessionId,
                    testMethodVersion = rs.getString("test_method_version"),
                    endpointId = rs.getString("endpoint_id"),
                    endpointRegion = rs.getString("endpoint_region"),
                    protocol = rs.getString("protocol"),
                    startedAtIso = readInstantIso(rs, "started_at") ?: Instant.now().toString(),
                    completedAtIso = readInstantIso(rs, "completed_at") ?: Instant.now().toString(),
                    downloadBps = readNullableLong(rs, "download_bps"),
                    uploadBps = readNullableLong(rs, "upload_bps"),
                    latencyMs = readNullableDouble(rs, "latency_ms"),
                    latencySampleCount = qualityPayload.latencySampleCount,
                    jitterMs = readNullableDouble(rs, "jitter_ms"),
                    jitterMethod = qualityPayload.jitterMethod,
                    packetLossRatio = readNullableDouble(rs, "packet_loss_ratio"),
                    packetLossMethod = qualityPayload.packetLossMethod,
                    dnsDurationMs = readNullableDouble(rs, "dns_duration_ms"),
                    dnsResolverPath = qualityPayload.dnsResolverPath,
                    bytesDownloaded = rs.getLong("bytes_downloaded"),
                    bytesUploaded = rs.getLong("bytes_uploaded"),
                    status = MeasurementStatus.valueOf(rs.getString("status")),
                    qualityFlags = qualityPayload.flags.toSet()
                )
            },
            sessionUuid
        )

    private fun loadFindings(sessionUuid: UUID): List<PersistedFindingRow> =
        jdbcTemplate.query(
            """
            SELECT id, rule_id, rule_version, category, severity, confidence_band,
                   evidence_refs, limitations
            FROM diagnostic_finding
            WHERE session_id = ?
            ORDER BY created_at ASC, id ASC
            """.trimIndent(),
            { rs, _ ->
                PersistedFindingRow(
                    findingId = readUuidString(rs, "id"),
                    ruleId = rs.getString("rule_id"),
                    ruleVersion = rs.getString("rule_version"),
                    category = HypothesisCode.valueOf(rs.getString("category")),
                    severity = Severity.valueOf(rs.getString("severity")),
                    confidence = ConfidenceBand.valueOf(rs.getString("confidence_band")),
                    evidenceRefs = json.decodeFromString<List<String>>(readJsonColumn(rs, "evidence_refs")),
                    limitations = json.decodeFromString<List<String>>(readJsonColumn(rs, "limitations"))
                )
            },
            sessionUuid
        )

    private fun loadExplanation(sessionUuid: UUID): AiExplanation? =
        jdbcTemplate.query(
            """
            SELECT response_payload
            FROM ai_explanation
            WHERE session_id = ?
            ORDER BY created_at DESC, id DESC
            """.trimIndent(),
            { rs, _ ->
                json.decodeFromString<AiExplanation>(readJsonColumn(rs, "response_payload"))
            },
            sessionUuid
        ).firstOrNull()

    private fun loadComparisons(sessionUuid: UUID): List<RetestComparison> =
        jdbcTemplate.query(
            """
            SELECT id, baseline_session_id, retest_session_id,
                   method_comparability, delta_payload, outcome, created_at
            FROM retest_comparison
            WHERE baseline_session_id = ?
            ORDER BY created_at ASC, id ASC
            """.trimIndent(),
            { rs, _ ->
                val delta = json.decodeFromString<ComparisonDeltaPayload>(readJsonColumn(rs, "delta_payload"))
                RetestComparison(
                    comparisonId = delta.comparisonId,
                    baselineSessionId = readUuidString(rs, "baseline_session_id"),
                    retestSessionId = readUuidString(rs, "retest_session_id"),
                    actionTakenCode = delta.actionTakenCode,
                    methodComparability = MethodComparability.valueOf(rs.getString("method_comparability")),
                    differences = delta.differences,
                    downloadDeltaPct = delta.downloadDeltaPct,
                    uploadDeltaPct = delta.uploadDeltaPct,
                    latencyDeltaMs = delta.latencyDeltaMs,
                    rsrpDeltaDbm = delta.rsrpDeltaDbm,
                    outcome = ComparisonOutcome.valueOf(rs.getString("outcome")),
                    createdAtIso = readInstantIso(rs, "created_at") ?: Instant.now().toString()
                )
            },
            sessionUuid
        )

    private fun mapSessionHeader(rs: ResultSet): SessionHeaderRow = SessionHeaderRow(
        sessionId = readUuidString(rs, "id"),
        clientSessionId = readUuidString(rs, "client_session_id"),
        platform = Platform.valueOf(rs.getString("platform")),
        osVersion = rs.getString("os_version"),
        appVersion = rs.getString("app_version"),
        deviceFamily = rs.getString("device_family"),
        capabilityProfileVersion = rs.getString("capability_version"),
        startedAtIso = readInstantIso(rs, "started_at") ?: Instant.now().toString(),
        completedAtIso = readInstantIso(rs, "completed_at"),
        transport = NetworkTransport.valueOf(rs.getString("transport")),
        status = SessionStatus.valueOf(rs.getString("status")),
        rulesetVersion = rs.getString("ruleset_version"),
        scoringVersion = rs.getString("scoring_version"),
        overallStatus = OverallStatus.valueOf(rs.getString("overall_status")),
        confidenceBand = ConfidenceBand.valueOf(rs.getString("confidence_band")),
        createdAtIso = readInstantIso(rs, "created_at") ?: Instant.now().toString()
    )

    private fun readJsonColumn(rs: ResultSet, column: String): String {
        val raw = rs.getString(column) ?: return "[]"
        val trimmed = raw.trim()
        return if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            runCatching { json.decodeFromString<String>(trimmed) }.getOrDefault(trimmed)
        } else {
            trimmed
        }
    }
}

/**
 * JDBC PostgreSQL repository persisting granular consent records against `consent_record`.
 * Enforces SignalBoost AI privacy defaults: only `LOCAL_DIAGNOSTICS` defaults ON;
 * `CROWD_TELEMETRY` and all optional purposes strictly default OFF.
 */
@Repository
@ConditionalOnProperty(name = ["signalboost.persistence.mode"], havingValue = "jdbc")
class JdbcConsentRepository(
    private val jdbcTemplate: JdbcTemplate,
    private val anonymousInstallId: UUID
) : ConsentRepositoryPort {

    @Autowired
    constructor(jdbcTemplate: JdbcTemplate) : this(jdbcTemplate, DEFAULT_ANONYMOUS_INSTALL_ID)

    companion object {
        val DEFAULT_ANONYMOUS_INSTALL_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000001")
        private const val DEFAULT_POLICY_VERSION = "privacy-1.0.0"
        private const val DEFAULT_TIMESTAMP_ISO = "2026-12-18T00:00:00Z"
    }

    override fun getAll(): List<ConsentRecord> {
        val persisted = linkedMapOf<ConsentPurpose, ConsentRecord>()
        val rows = jdbcTemplate.query(
            """
            SELECT purpose_code, policy_version, granted, recorded_at, withdrawn_at
            FROM consent_record
            WHERE anonymous_install_id = ?
            ORDER BY recorded_at DESC, id DESC
            """.trimIndent(),
            { rs, _ ->
                ConsentRecord(
                    purpose = ConsentPurpose.valueOf(rs.getString("purpose_code")),
                    policyVersion = rs.getString("policy_version"),
                    granted = rs.getBoolean("granted"),
                    recordedAtIso = readInstantIso(rs, "recorded_at") ?: DEFAULT_TIMESTAMP_ISO,
                    withdrawnAtIso = readInstantIso(rs, "withdrawn_at")
                )
            },
            anonymousInstallId
        )

        rows.forEach { record ->
            persisted.putIfAbsent(record.purpose, record)
        }

        return ConsentPurpose.entries.map { purpose ->
            persisted[purpose] ?: ConsentRecord(
                purpose = purpose,
                policyVersion = DEFAULT_POLICY_VERSION,
                granted = (purpose == ConsentPurpose.LOCAL_DIAGNOSTICS),
                recordedAtIso = DEFAULT_TIMESTAMP_ISO,
                withdrawnAtIso = null
            )
        }
    }

    override fun upsert(
        purpose: ConsentPurpose,
        granted: Boolean,
        policyVersion: String,
        timestampIso: String
    ): ConsentRecord {
        val previous = getAll().firstOrNull { it.purpose == purpose }
        val withdrawnAtIso = if (!granted && previous?.granted == true) timestampIso else null
        val recordedAt = parseOffsetDateTime(timestampIso)
        val withdrawnAt = withdrawnAtIso?.let(::parseOffsetDateTime)

        val updated = jdbcTemplate.update(
            """
            UPDATE consent_record
            SET policy_version = ?,
                granted = ?,
                recorded_at = ?,
                withdrawn_at = ?
            WHERE anonymous_install_id = ?
              AND purpose_code = ?
            """.trimIndent(),
            policyVersion,
            granted,
            nullableTimestampTz(recordedAt),
            nullableTimestampTz(withdrawnAt),
            anonymousInstallId,
            purpose.name
        )

        if (updated == 0) {
            jdbcTemplate.update(
                """
                INSERT INTO consent_record (
                    id, account_id, anonymous_install_id, purpose_code,
                    policy_version, granted, recorded_at, withdrawn_at
                ) VALUES (?, NULL, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                anonymousInstallId,
                purpose.name,
                policyVersion,
                granted,
                nullableTimestampTz(recordedAt),
                nullableTimestampTz(withdrawnAt)
            )
        }

        return ConsentRecord(
            purpose = purpose,
            policyVersion = policyVersion,
            granted = granted,
            recordedAtIso = timestampIso,
            withdrawnAtIso = withdrawnAtIso
        )
    }

    override fun withdrawAllOptional(policyVersion: String, timestampIso: String): List<ConsentRecord> =
        ConsentPurpose.entries
            .filter { it != ConsentPurpose.LOCAL_DIAGNOSTICS }
            .map { purpose -> upsert(purpose, granted = false, policyVersion = policyVersion, timestampIso = timestampIso) }
}

private fun toUuid(raw: String): UUID =
    runCatching { UUID.fromString(raw) }.getOrElse { UUID.nameUUIDFromBytes(raw.toByteArray(Charsets.UTF_8)) }

private fun parseOffsetDateTime(iso: String): OffsetDateTime =
    runCatching { OffsetDateTime.parse(iso).withOffsetSameInstant(ZoneOffset.UTC) }
        .getOrElse { Instant.parse(iso).atOffset(ZoneOffset.UTC) }

private fun readInstantIso(rs: ResultSet, column: String): String? {
    val odt = runCatching { rs.getObject(column, OffsetDateTime::class.java) }.getOrNull()
    if (odt != null) return odt.toInstant().toString()
    return rs.getTimestamp(column)?.toInstant()?.toString()
}

private fun readUuidString(rs: ResultSet, column: String): String =
    runCatching { rs.getObject(column, UUID::class.java)?.toString() }.getOrNull()
        ?: rs.getString(column)

private fun readNullableLong(rs: ResultSet, column: String): Long? =
    (rs.getObject(column) as? Number)?.toLong()

private fun readNullableDouble(rs: ResultSet, column: String): Double? =
    (rs.getObject(column) as? Number)?.toDouble()

private fun nullableVarchar(value: String?): SqlParameterValue =
    SqlParameterValue(Types.VARCHAR, value)

private fun nullableBigInt(value: Long?): SqlParameterValue =
    SqlParameterValue(Types.BIGINT, value)

private fun nullableNumeric(value: Double?): SqlParameterValue =
    SqlParameterValue(Types.NUMERIC, value?.let { BigDecimal.valueOf(it) })

private fun nullableTimestampTz(value: OffsetDateTime?): SqlParameterValue =
    SqlParameterValue(Types.TIMESTAMP_WITH_TIMEZONE, value)
