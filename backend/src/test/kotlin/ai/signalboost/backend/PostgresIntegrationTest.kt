package ai.signalboost.backend

import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.backend.ai.AiExplanationOrchestrator
import ai.signalboost.backend.ai.AiExplanationProvider
import ai.signalboost.backend.ai.AiProviderOutput
import ai.signalboost.backend.diagnostics.SignalBoostBackendService
import ai.signalboost.backend.persistence.JdbcConsentRepository
import ai.signalboost.backend.persistence.JdbcSessionRepository
import ai.signalboost.backend.shared.StructuredEventLogger
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.OverallStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.domain.ComparisonOutcome
import ai.signalboost.domain.DiagnosticReport
import ai.signalboost.domain.MethodComparability
import ai.signalboost.domain.SessionStatus
import java.sql.DriverManager
import java.util.UUID
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource

/**
 * Integration suite running against a live PostgreSQL 16 instance (e.g. `backend/docker-compose.yml`).
 * Automatically skipped via [assumeTrue] when PostgreSQL is not reachable so offline/CI unit runs
 * remain deterministic.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresIntegrationTest {

    private var postgresAvailable = false
    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var sessionRepository: JdbcSessionRepository
    private lateinit var consentRepository: JdbcConsentRepository
    private lateinit var service: SignalBoostBackendService

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    @BeforeAll
    fun connectPostgres() {
        val url = System.getenv("SIGNALBOOST_PG_URL") ?: "jdbc:postgresql://localhost:5432/signalboost"
        val user = System.getenv("SIGNALBOOST_PG_USER") ?: "signalboost"
        val password = System.getenv("SIGNALBOOST_PG_PASSWORD") ?: "signalboost_local_dev"

        DriverManager.setLoginTimeout(2)
        postgresAvailable = try {
            DriverManager.getConnection(url, user, password).use { conn ->
                conn.isValid(2)
            }
        } catch (_: Exception) {
            false
        }
        assumeTrue(postgresAvailable, "Skipping PostgresIntegrationTest: PostgreSQL not reachable at $url")

        val dataSource = DriverManagerDataSource(url, user, password)
        jdbcTemplate = JdbcTemplate(dataSource)
        sessionRepository = JdbcSessionRepository(jdbcTemplate, json)
        consentRepository = JdbcConsentRepository(jdbcTemplate)

        val eventLogger = StructuredEventLogger()
        val offlineProvider = object : AiExplanationProvider {
            override fun generate(
                report: DiagnosticReport,
                locale: LocaleCode,
                mode: String
            ): AiProviderOutput = AiProviderOutput.Unavailable(
                status = AiValidationStatus.FALLBACK_OFFLINE,
                reason = "PostgreSQL integration test offline mode"
            )
        }
        service = SignalBoostBackendService(
            aiOrchestrator = AiExplanationOrchestrator(offlineProvider, eventLogger),
            eventLogger = eventLogger,
            sessionRepository = sessionRepository,
            consentRepository = consentRepository
        )
    }

    @BeforeEach
    fun cleanTables() {
        assumeTrue(postgresAvailable)
        sessionRepository.deleteAll()
        jdbcTemplate.update("DELETE FROM consent_record")
    }

    @Test
    fun `V1 schema tables exist in PostgreSQL 16`() {
        val expectedTables = listOf(
            "account",
            "device_profile",
            "diagnostic_session",
            "network_snapshot",
            "performance_measurement",
            "diagnostic_finding",
            "recommendation",
            "ai_explanation",
            "consent_record",
            "retest_comparison"
        )
        val actualTables = jdbcTemplate.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'",
            String::class.java
        ).toSet()

        expectedTables.forEach { table ->
            assertTrue(actualTables.contains(table), "Missing PostgreSQL table: $table")
        }
    }

    @Test
    fun `full diagnostic session, retest comparison, consent, and deletion persist cleanly in PostgreSQL 16`() {
        val idemKey = "pg-idem-${UUID.randomUUID()}"
        val baseline = service.createSession(
            idempotencyKey = idemKey,
            clientSessionId = UUID.randomUUID().toString(),
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "15",
            deviceFamily = "Pixel 8",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            startedAtIso = "2026-12-22T10:00:00Z",
            capabilityProfileVersion = "android-35-v1"
        )
        // Idempotent retry returns the same session
        val duplicate = service.createSession(
            idempotencyKey = idemKey,
            clientSessionId = UUID.randomUUID().toString(),
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "15",
            deviceFamily = "Pixel 8",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            startedAtIso = "2026-12-22T10:00:00Z",
            capabilityProfileVersion = "android-35-v1"
        )
        assertEquals(baseline.sessionId, duplicate.sessionId)

        service.addSnapshot(
            baseline.sessionId,
            NetworkSnapshot(
                snapshotId = UUID.randomUUID().toString(),
                sessionId = baseline.sessionId,
                platform = Platform.ANDROID,
                capturedAtIso = "2026-12-22T10:00:01Z",
                transport = NetworkTransport.CELLULAR,
                radioTechnology = RadioTechnology.LTE,
                internetValidated = true,
                captivePortalDetected = false,
                capabilityProfileVersion = "android-35-v1",
                metrics = listOf(
                    MetricValue(
                        metricId = UUID.randomUUID().toString(),
                        code = "LTE_RSRP",
                        rawValue = "-118",
                        numericValue = -118.0,
                        unit = "dBm",
                        source = "CellSignalStrengthLte.rsrp",
                        observedAtIso = "2026-12-22T10:00:01Z",
                        collectedAtIso = "2026-12-22T10:00:01Z",
                        availability = AvailabilityStatus.AVAILABLE,
                        quality = setOf(QualityFlag.VALID)
                    )
                ),
                qualityFlags = setOf(QualityFlag.DEVICE_REPORTED)
            )
        )

        service.addMeasurement(
            baseline.sessionId,
            PerformanceMeasurement(
                measurementId = UUID.randomUUID().toString(),
                sessionId = baseline.sessionId,
                testMethodVersion = "perf-1.0.0",
                endpointId = "ep-uz-tashkent-01",
                endpointRegion = "uz-central",
                protocol = "HTTPS",
                startedAtIso = "2026-12-22T10:00:02Z",
                completedAtIso = "2026-12-22T10:00:08Z",
                downloadBps = 2_400_000L,
                uploadBps = 650_000L,
                latencyMs = 175.0,
                latencySampleCount = 10,
                jitterMs = 34.0,
                jitterMethod = "CONSECUTIVE_ABS_DIFF_MEAN",
                dnsDurationMs = 45.0,
                dnsResolverPath = "system-dns",
                bytesDownloaded = 5_000_000L,
                bytesUploaded = 2_000_000L,
                status = MeasurementStatus.COMPLETED,
                qualityFlags = setOf(QualityFlag.VALID)
            )
        )

        val report = service.diagnose(baseline.sessionId)
        assertEquals(OverallStatus.POOR, report.overallStatus)
        assertTrue(report.findings.isNotEmpty())

        val explanation = service.explain(baseline.sessionId, localeTag = "uz", mode = "SIMPLE")
        assertTrue(explanation.fallbackUsed)
        assertEquals(AiValidationStatus.FALLBACK_OFFLINE, explanation.validationStatus)

        val hydrated = service.getSession(baseline.sessionId)
        assertEquals(SessionStatus.COMPLETED, hydrated.session.status)
        assertNotNull(hydrated.explanation)

        // Retest session & comparison
        val retest = service.createSession(
            idempotencyKey = "pg-idem-${UUID.randomUUID()}",
            clientSessionId = UUID.randomUUID().toString(),
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "15",
            deviceFamily = "Pixel 8",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            startedAtIso = "2026-12-22T10:05:00Z",
            capabilityProfileVersion = "android-35-v1"
        )
        service.addMeasurement(
            retest.sessionId,
            PerformanceMeasurement(
                measurementId = UUID.randomUUID().toString(),
                sessionId = retest.sessionId,
                testMethodVersion = "perf-1.0.0",
                endpointId = "ep-uz-tashkent-01",
                endpointRegion = "uz-central",
                protocol = "HTTPS",
                startedAtIso = "2026-12-22T10:05:02Z",
                completedAtIso = "2026-12-22T10:05:08Z",
                downloadBps = 18_000_000L,
                uploadBps = 5_000_000L,
                latencyMs = 42.0,
                latencySampleCount = 10,
                jitterMs = 6.0,
                jitterMethod = "CONSECUTIVE_ABS_DIFF_MEAN",
                dnsDurationMs = 20.0,
                dnsResolverPath = "system-dns",
                bytesDownloaded = 5_000_000L,
                bytesUploaded = 2_000_000L,
                status = MeasurementStatus.COMPLETED,
                qualityFlags = setOf(QualityFlag.VALID)
            )
        )
        val retestReport = service.diagnose(retest.sessionId)
        assertEquals(OverallStatus.GOOD, retestReport.overallStatus)

        val comparison = service.compare(baseline.sessionId, retest.sessionId, "MOVE_NEAR_WINDOW_OR_OUTDOORS")
        assertEquals(MethodComparability.COMPARABLE, comparison.methodComparability)
        assertEquals(ComparisonOutcome.IMPROVED, comparison.outcome)

        // Consent grant & withdrawal
        val consent = consentRepository.upsert(
            purpose = ConsentPurpose.CLOUD_HISTORY_SYNC,
            granted = true,
            policyVersion = "v1.0.0",
            timestampIso = "2026-12-22T10:06:00Z"
        )
        assertTrue(consent.granted)
        val withdrawn = consentRepository.upsert(
            purpose = ConsentPurpose.CLOUD_HISTORY_SYNC,
            granted = false,
            policyVersion = "v1.0.0",
            timestampIso = "2026-12-22T10:07:00Z"
        )
        assertFalse(withdrawn.granted)

        // Pagination & delete
        val (page1, cursor1) = service.listSessions(cursor = null, limit = 1)
        assertEquals(1, page1.size)
        assertNotNull(cursor1)

        val (page2, cursor2) = service.listSessions(cursor = cursor1, limit = 1)
        assertEquals(1, page2.size)
        assertNull(cursor2)

        service.deleteUserData()
        assertTrue(sessionRepository.listAll().isEmpty())
        val (afterDelete, _) = service.listSessions(cursor = null, limit = 10)
        assertTrue(afterDelete.isEmpty())
    }
}
