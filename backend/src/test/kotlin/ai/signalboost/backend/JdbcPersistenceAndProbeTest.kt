package ai.signalboost.backend

import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.backend.ai.AiExplanationOrchestrator
import ai.signalboost.backend.ai.AiExplanationProvider
import ai.signalboost.backend.ai.AiProviderOutput
import ai.signalboost.backend.api.MeasurementProbeController
import ai.signalboost.backend.api.SessionsApiController
import ai.signalboost.backend.diagnostics.SignalBoostBackendService
import ai.signalboost.backend.persistence.JdbcConsentRepository
import ai.signalboost.backend.persistence.JdbcSessionRepository
import ai.signalboost.backend.shared.CORRELATION_ID_HEADER
import ai.signalboost.backend.shared.CorrelationIdFilter
import ai.signalboost.backend.shared.ErrorEnvelopeDto
import ai.signalboost.backend.shared.GlobalExceptionHandler
import ai.signalboost.backend.shared.RateLimitFilter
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
import kotlinx.serialization.json.Json
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import java.util.UUID

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JdbcPersistenceAndProbeTest {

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
    fun initH2PostgresSchema() {
        val dataSource = SingleConnectionDataSource(
            "jdbc:h2:mem:signalboost_jdbc_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
            "sa",
            "",
            true
        )

        jdbcTemplate = JdbcTemplate(dataSource)
        // H2 2.x PostgreSQL mode does not pre-register the PostgreSQL shorthand TIMESTAMPTZ alias.
        jdbcTemplate.execute("CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE")

        val migrationResult = Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .load()
            .migrate()
        assertTrue(migrationResult.migrationsExecuted >= 1, "Expected V1__initial_schema.sql to execute")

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
                reason = "Test deterministic offline mode"
            )
        }
        val orchestrator = AiExplanationOrchestrator(offlineProvider, eventLogger)
        service = SignalBoostBackendService(
            aiOrchestrator = orchestrator,
            eventLogger = eventLogger,
            sessionRepository = sessionRepository,
            consentRepository = consentRepository
        )
    }

    @BeforeEach
    fun cleanTables() {
        sessionRepository.deleteAll()
        jdbcTemplate.update("DELETE FROM consent_record")
    }

    @Test
    fun `jdbc repositories persist full diagnostic lifecycle comparisons pagination and deleteAll against V1 schema`() {
        // 1. Create baseline session with idempotency deduplication
        val idemKey = "idem-${UUID.randomUUID()}"
        val baselineClientId = UUID.randomUUID().toString()
        val baseline = service.createSession(
            idempotencyKey = idemKey,
            clientSessionId = baselineClientId,
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "15",
            deviceFamily = "Pixel 8",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            startedAtIso = "2026-12-18T10:00:00Z",
            capabilityProfileVersion = "android-35-v1"
        )
        val deduplicated = service.createSession(
            idempotencyKey = idemKey,
            clientSessionId = baselineClientId,
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "15",
            deviceFamily = "Pixel 8",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            startedAtIso = "2026-12-18T10:00:00Z",
            capabilityProfileVersion = "android-35-v1"
        )
        assertEquals(baseline.sessionId, deduplicated.sessionId)
        assertEquals(1, countRows("device_profile"))
        assertEquals(1, countRows("diagnostic_session"))

        // 2. Persist network snapshot
        val baselineSnapId = UUID.randomUUID().toString()
        service.addSnapshot(
            baseline.sessionId,
            NetworkSnapshot(
                snapshotId = baselineSnapId,
                sessionId = baseline.sessionId,
                platform = Platform.ANDROID,
                capturedAtIso = "2026-12-18T10:00:01Z",
                transport = NetworkTransport.CELLULAR,
                radioTechnology = RadioTechnology.LTE,
                internetValidated = true,
                captivePortalDetected = false,
                capabilityProfileVersion = "android-35-v1",
                metrics = listOf(
                    MetricValue(
                        metricId = "metric-rsrp-jdbc-1",
                        code = "LTE_RSRP",
                        rawValue = "-116",
                        numericValue = -116.0,
                        unit = "dBm",
                        source = "android.telephony.CellSignalStrengthLte.getRsrp",
                        observedAtIso = "2026-12-18T10:00:01Z",
                        collectedAtIso = "2026-12-18T10:00:01Z",
                        availability = AvailabilityStatus.AVAILABLE,
                        quality = setOf(QualityFlag.VALID)
                    )
                ),
                qualityFlags = setOf(QualityFlag.VALID)
            )
        )
        assertEquals(1, countRows("network_snapshot"))

        // 3. Persist performance measurement (verify SQL NULL packetLossRatio never becomes 0.0)
        val baselineMeasId = UUID.randomUUID().toString()
        service.addMeasurement(
            baseline.sessionId,
            PerformanceMeasurement(
                measurementId = baselineMeasId,
                sessionId = baseline.sessionId,
                testMethodVersion = "perf-1.0.0",
                endpointId = "ep-uz-tashkent-01",
                endpointRegion = "uz-tashkent",
                protocol = "HTTPS",
                startedAtIso = "2026-12-18T10:00:02Z",
                completedAtIso = "2026-12-18T10:00:09Z",
                downloadBps = 3_500_000L,
                uploadBps = 1_200_000L,
                latencyMs = 190.0,
                latencySampleCount = 5,
                jitterMs = 35.0,
                jitterMethod = "CONSECUTIVE_ABS_DIFF_MEAN",
                packetLossRatio = null,
                packetLossMethod = null,
                dnsDurationMs = 95.0,
                dnsResolverPath = "system-dns",
                bytesDownloaded = 3_000_000L,
                bytesUploaded = 1_000_000L,
                status = MeasurementStatus.COMPLETED,
                qualityFlags = setOf(QualityFlag.VALID)
            )
        )
        assertEquals(1, countRows("performance_measurement"))

        val reloadedBeforeDiagnose = sessionRepository.findById(baseline.sessionId)
        assertNotNull(reloadedBeforeDiagnose)
        val reloadedMeas = reloadedBeforeDiagnose!!.session.measurements.single()
        assertEquals(baselineMeasId, reloadedMeas.measurementId)
        assertEquals(3_500_000L, reloadedMeas.downloadBps)
        assertNull(reloadedMeas.packetLossRatio, "SQL NULL metric must remain null and never become 0")
        assertEquals(5, reloadedMeas.latencySampleCount)

        // 4. Diagnose and persist findings
        val report = service.diagnose(baseline.sessionId)
        assertEquals(OverallStatus.POOR, report.overallStatus)
        assertTrue(report.findings.isNotEmpty())
        assertTrue(countRows("diagnostic_finding") >= report.findings.size)

        // 5. Generate and persist explanation
        val explanation = service.explain(baseline.sessionId, localeTag = "uz", mode = "SIMPLE")
        assertTrue(explanation.fallbackUsed)
        assertEquals(AiValidationStatus.FALLBACK_OFFLINE, explanation.validationStatus)
        assertEquals(1, countRows("ai_explanation"))

        val hydratedBaseline = service.getSession(baseline.sessionId)
        assertEquals(SessionStatus.COMPLETED, hydratedBaseline.session.status)
        assertNotNull(hydratedBaseline.session.report)
        assertEquals(OverallStatus.POOR, hydratedBaseline.session.report!!.overallStatus)
        assertEquals(report.findings.size, hydratedBaseline.session.report!!.findings.size)
        assertNotNull(hydratedBaseline.explanation)
        assertEquals("1.0", hydratedBaseline.explanation!!.schemaVersion)

        // 6. Create retest session, diagnose, and persist retest_comparison
        val retest = service.createSession(
            idempotencyKey = null,
            clientSessionId = UUID.randomUUID().toString(),
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "15",
            deviceFamily = "Pixel 8",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            startedAtIso = "2026-12-18T10:05:00Z",
            capabilityProfileVersion = "android-35-v1"
        )
        service.addSnapshot(
            retest.sessionId,
            NetworkSnapshot(
                snapshotId = UUID.randomUUID().toString(),
                sessionId = retest.sessionId,
                platform = Platform.ANDROID,
                capturedAtIso = "2026-12-18T10:05:01Z",
                transport = NetworkTransport.CELLULAR,
                radioTechnology = RadioTechnology.LTE,
                internetValidated = true,
                captivePortalDetected = false,
                capabilityProfileVersion = "android-35-v1",
                metrics = listOf(
                    MetricValue(
                        metricId = "metric-rsrp-jdbc-2",
                        code = "LTE_RSRP",
                        rawValue = "-92",
                        numericValue = -92.0,
                        unit = "dBm",
                        source = "android.telephony.CellSignalStrengthLte.getRsrp",
                        observedAtIso = "2026-12-18T10:05:01Z",
                        collectedAtIso = "2026-12-18T10:05:01Z",
                        availability = AvailabilityStatus.AVAILABLE,
                        quality = setOf(QualityFlag.VALID)
                    )
                ),
                qualityFlags = setOf(QualityFlag.VALID)
            )
        )
        service.addMeasurement(
            retest.sessionId,
            PerformanceMeasurement(
                measurementId = UUID.randomUUID().toString(),
                sessionId = retest.sessionId,
                testMethodVersion = "perf-1.0.0",
                endpointId = "ep-uz-tashkent-01",
                endpointRegion = "uz-tashkent",
                protocol = "HTTPS",
                startedAtIso = "2026-12-18T10:05:02Z",
                completedAtIso = "2026-12-18T10:05:09Z",
                downloadBps = 45_000_000L,
                uploadBps = 18_000_000L,
                latencyMs = 32.0,
                jitterMs = 6.0,
                dnsDurationMs = 25.0,
                bytesDownloaded = 15_000_000L,
                bytesUploaded = 6_000_000L,
                status = MeasurementStatus.COMPLETED,
                qualityFlags = setOf(QualityFlag.VALID)
            )
        )
        val retestReport = service.diagnose(retest.sessionId)
        assertEquals(OverallStatus.GOOD, retestReport.overallStatus)

        val comparison = service.compare(baseline.sessionId, retest.sessionId, "MOVE_NEAR_WINDOW_OR_OUTDOORS")
        assertEquals(MethodComparability.COMPARABLE, comparison.methodComparability)
        assertEquals(ComparisonOutcome.IMPROVED, comparison.outcome)
        assertEquals(24.0, comparison.rsrpDeltaDbm)
        assertEquals(1, countRows("retest_comparison"))

        val reloadedWithComparison = service.getSession(baseline.sessionId)
        assertEquals(1, reloadedWithComparison.comparisons.size)
        assertEquals(ComparisonOutcome.IMPROVED, reloadedWithComparison.comparisons.single().outcome)
        assertEquals(24.0, reloadedWithComparison.comparisons.single().rsrpDeltaDbm)

        // 7. Cursor pagination backed by SQL
        val (page1, cursor1) = service.listSessions(cursor = null, limit = 1)
        assertEquals(1, page1.size)
        assertNotNull(cursor1)

        val (page2, cursor2) = service.listSessions(cursor = cursor1, limit = 1)
        assertEquals(1, page2.size)
        assertNull(cursor2)
        assertNotEquals(page1.single().session.sessionId, page2.single().session.sessionId)

        // 8. Delete all removes all persisted rows cleanly
        service.deleteUserData()
        assertEquals(0, countRows("diagnostic_session"))
        assertEquals(0, countRows("network_snapshot"))
        assertEquals(0, countRows("performance_measurement"))
        assertEquals(0, countRows("diagnostic_finding"))
        assertEquals(0, countRows("retest_comparison"))
        assertEquals(0, countRows("ai_explanation"))
        assertEquals(0, countRows("device_profile"))
        assertTrue(sessionRepository.listAll().isEmpty())
    }

    @Test
    fun `jdbc consent repository enforces default OFF for CROWD_TELEMETRY and persists grant withdrawal`() {
        val defaults = consentRepository.getAll()
        assertEquals(ConsentPurpose.entries.size, defaults.size)

        val defaultLocal = defaults.first { it.purpose == ConsentPurpose.LOCAL_DIAGNOSTICS }
        val defaultCrowd = defaults.first { it.purpose == ConsentPurpose.CROWD_TELEMETRY }
        val defaultCloud = defaults.first { it.purpose == ConsentPurpose.CLOUD_HISTORY_SYNC }
        assertTrue(defaultLocal.granted)
        assertFalse(defaultCrowd.granted)
        assertFalse(defaultCloud.granted)

        // Grant CROWD_TELEMETRY
        val granted = consentRepository.upsert(
            purpose = ConsentPurpose.CROWD_TELEMETRY,
            granted = true,
            policyVersion = "privacy-1.1.0",
            timestampIso = "2026-12-18T11:00:00Z"
        )
        assertTrue(granted.granted)
        assertNull(granted.withdrawnAtIso)
        assertEquals(1, countRows("consent_record"))

        val afterGrant = consentRepository.getAll().first { it.purpose == ConsentPurpose.CROWD_TELEMETRY }
        assertTrue(afterGrant.granted)
        assertEquals("privacy-1.1.0", afterGrant.policyVersion)

        // Withdraw CROWD_TELEMETRY
        val withdrawn = consentRepository.upsert(
            purpose = ConsentPurpose.CROWD_TELEMETRY,
            granted = false,
            policyVersion = "privacy-1.1.0",
            timestampIso = "2026-12-18T11:05:00Z"
        )
        assertFalse(withdrawn.granted)
        assertEquals("2026-12-18T11:05:00Z", withdrawn.withdrawnAtIso)

        val afterWithdraw = consentRepository.getAll().first { it.purpose == ConsentPurpose.CROWD_TELEMETRY }
        assertFalse(afterWithdraw.granted)
        assertEquals("2026-12-18T11:05:00Z", afterWithdraw.withdrawnAtIso)

        // Grant another optional purpose and verify withdrawAllOptional turns it off while keeping LOCAL_DIAGNOSTICS ON
        consentRepository.upsert(
            purpose = ConsentPurpose.AI_EXTERNAL_EXPLANATION,
            granted = true,
            policyVersion = "privacy-1.1.0",
            timestampIso = "2026-12-18T11:10:00Z"
        )
        consentRepository.withdrawAllOptional("privacy-1.1.0", "2026-12-18T11:15:00Z")

        val finalState = consentRepository.getAll().associateBy { it.purpose }
        assertTrue(finalState.getValue(ConsentPurpose.LOCAL_DIAGNOSTICS).granted)
        assertFalse(finalState.getValue(ConsentPurpose.AI_EXTERNAL_EXPLANATION).granted)
        assertFalse(finalState.getValue(ConsentPurpose.CROWD_TELEMETRY).granted)
        assertFalse(finalState.getValue(ConsentPurpose.CLOUD_HISTORY_SYNC).granted)
        assertFalse(finalState.getValue(ConsentPurpose.OPTIONAL_ANALYTICS).granted)
    }

    @Test
    fun `measurement probe endpoints serve health rtt bounded download and upload sink`() {
        val probeMvc = MockMvcBuilders
            .standaloneSetup(MeasurementProbeController())
            .setControllerAdvice(GlobalExceptionHandler())
            .addFilters<StandaloneMockMvcBuilder>(CorrelationIdFilter())
            .build()

        // GET /probe/health
        probeMvc.perform(get("/probe/health"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.protocol").value("HTTPS"))

        // GET /probe/rtt & HEAD /probe/rtt
        probeMvc.perform(get("/probe/rtt"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))

        probeMvc.perform(head("/probe/rtt"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))

        // GET /probe/download?bytes=4096
        val downloadResult = probeMvc.perform(get("/probe/download").param("bytes", "4096"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andReturn()

        val downloadedBytes = downloadResult.response.contentAsByteArray
        assertEquals(4096, downloadedBytes.size)
        assertTrue(downloadedBytes.all { it == 0.toByte() }, "Download probe payload must be deterministic zero bytes")

        // Negative bytes rejected with 400 ErrorEnvelopeDto
        probeMvc.perform(get("/probe/download").param("bytes", "-1"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("INVALID_PROBE_SIZE"))

        // POST /probe/upload
        val payload = ByteArray(2048) { 0x5A }
        probeMvc.perform(
            post("/probe/upload")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(payload)
        )
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.bytesReceived").value(2048))
    }

    @Test
    fun `rate limit filter returns 429 ErrorEnvelopeDto with X-Correlation-Id when threshold exceeded`() {
        var fakeNowMs = 1_700_000_000_000L
        val rateLimitFilter = RateLimitFilter(
            enabled = true,
            maxRequestsPerMinute = 3,
            clockMillis = { fakeNowMs }
        )

        val mockMvc = MockMvcBuilders
            .standaloneSetup(SessionsApiController(service), MeasurementProbeController())
            .setControllerAdvice(GlobalExceptionHandler())
            .addFilters<StandaloneMockMvcBuilder>(CorrelationIdFilter(), rateLimitFilter)
            .build()

        val clientIp = "198.51.100.42"

        // First 3 requests within 1-minute window succeed
        repeat(3) {
            mockMvc.perform(
                get("/api/v1/sessions")
                    .header("X-Forwarded-For", clientIp)
            )
                .andExpect(status().isOk)
        }

        // 4th request exceeds threshold -> 429 ErrorEnvelopeDto + X-Correlation-Id
        val blockedResult = mockMvc.perform(
            get("/api/v1/sessions")
                .header("X-Forwarded-For", clientIp)
                .header(CORRELATION_ID_HEADER, "corr-rate-limit-429")
        )
            .andExpect(status().isTooManyRequests)
            .andExpect(header().string(CORRELATION_ID_HEADER, "corr-rate-limit-429"))
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andExpect(jsonPath("$.error.code").value("RATE_LIMIT_EXCEEDED"))
            .andExpect(jsonPath("$.error.messageKey").value("error.rate_limit.exceeded"))
            .andExpect(jsonPath("$.error.correlationId").value("corr-rate-limit-429"))
            .andExpect(jsonPath("$.error.retryable").value(true))
            .andExpect(jsonPath("$.error.details").isArray)
            .andReturn()

        val envelope = json.decodeFromString<ErrorEnvelopeDto>(
            blockedResult.response.getContentAsString(Charsets.UTF_8)
        )
        assertEquals("RATE_LIMIT_EXCEEDED", envelope.error.code)
        assertEquals("corr-rate-limit-429", envelope.error.correlationId)
        assertTrue(envelope.error.retryable)

        // Explanation endpoint is also protected by the same per-IP sliding window
        mockMvc.perform(
            post("/api/v1/sessions/${UUID.randomUUID()}/explanation")
                .header("X-Forwarded-For", clientIp)
                .header(CORRELATION_ID_HEADER, "corr-rate-limit-exp")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"locale":"en","mode":"SIMPLE"}""")
        )
            .andExpect(status().isTooManyRequests)
            .andExpect(header().string(CORRELATION_ID_HEADER, "corr-rate-limit-exp"))
            .andExpect(jsonPath("$.error.code").value("RATE_LIMIT_EXCEEDED"))

        // Non-rate-limited probe endpoint remains unaffected
        mockMvc.perform(
            get("/probe/health")
                .header("X-Forwarded-For", clientIp)
        )
            .andExpect(status().isOk)

        // Different client IP has its own independent bucket
        mockMvc.perform(
            get("/api/v1/sessions")
                .header("X-Forwarded-For", "198.51.100.99")
        )
            .andExpect(status().isOk)

        // Advancing clock past 60s window resets allowance for original IP
        fakeNowMs += 61_000L
        mockMvc.perform(
            get("/api/v1/sessions")
                .header("X-Forwarded-For", clientIp)
        )
            .andExpect(status().isOk)
    }

    private fun countRows(tableName: String): Int =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.javaObjectType) ?: 0
}
