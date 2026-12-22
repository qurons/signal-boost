package ai.signalboost.networking

import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.consent.ConsentPurpose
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
import ai.signalboost.contracts.OverallStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.RadioTechnology
import ai.signalboost.contracts.Severity
import ai.signalboost.domain.AppResult
import ai.signalboost.domain.ComponentScores
import ai.signalboost.domain.DiagnosticFinding
import ai.signalboost.domain.DiagnosticReport
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.SessionStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class SignalBoostApiClientTest {

    private class RecordingTransport(
        private val handler: (ApiHttpRequest) -> ApiHttpResponse
    ) : ApiHttpTransport {
        val requests = mutableListOf<ApiHttpRequest>()

        override suspend fun execute(request: ApiHttpRequest): ApiHttpResponse {
            requests += request
            return handler(request)
        }
    }

    private fun sampleSession(withReport: Boolean = true): DiagnosticSession {
        val snapshot = NetworkSnapshot(
            snapshotId = "snap-001",
            sessionId = "local-sess-001",
            platform = Platform.ANDROID,
            capturedAtIso = "2026-12-19T02:00:00Z",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            internetValidated = true,
            captivePortalDetected = false,
            capabilityProfileVersion = "android-cap-1.0.0",
            metrics = listOf(
                MetricValue(
                    metricId = "m-rsrp-1",
                    code = "LTE_RSRP",
                    rawValue = "-118",
                    numericValue = -118.0,
                    unit = "dBm",
                    source = "android.telephony.CellSignalStrengthLte.getRsrp",
                    observedAtIso = "2026-12-19T01:59:59Z",
                    collectedAtIso = "2026-12-19T02:00:00Z",
                    availability = AvailabilityStatus.AVAILABLE,
                    quality = setOf(QualityFlag.VALID, QualityFlag.DEVICE_REPORTED)
                ),
                MetricValue(
                    metricId = "m-sinr-1",
                    code = "LTE_RSSNR",
                    rawValue = null,
                    numericValue = null,
                    unit = "dB",
                    source = "android.telephony.CellSignalStrengthLte.getRssnr",
                    collectedAtIso = "2026-12-19T02:00:00Z",
                    availability = AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
                    limitationReason = "CellInfo.UNAVAILABLE"
                )
            ),
            qualityFlags = setOf(QualityFlag.VALID)
        )

        val measurement = PerformanceMeasurement(
            measurementId = "meas-001",
            sessionId = "local-sess-001",
            endpointId = "ep-uz-tashkent-01",
            endpointRegion = "uz-tashkent",
            protocol = "HTTPS",
            startedAtIso = "2026-12-19T02:00:01Z",
            completedAtIso = "2026-12-19T02:00:08Z",
            downloadBps = 2_400_000L,
            uploadBps = 800_000L,
            latencyMs = 95.0,
            latencySampleCount = 5,
            jitterMs = 18.0,
            jitterMethod = "RFC3550_APPROX",
            packetLossRatio = 0.0,
            packetLossMethod = "HTTPS_PROBE_LOSS",
            dnsDurationMs = 42.0,
            dnsResolverPath = "SYSTEM_DEFAULT",
            bytesDownloaded = 2_097_152L,
            bytesUploaded = 524_288L,
            status = MeasurementStatus.COMPLETED,
            qualityFlags = setOf(QualityFlag.VALID)
        )

        val report = if (withReport) {
            DiagnosticReport(
                sessionId = "local-sess-001",
                findings = listOf(
                    DiagnosticFinding(
                        findingId = "f-1",
                        ruleId = "R-RAD-001",
                        ruleVersion = "rules-1.0.0",
                        category = HypothesisCode.RADIO_POWER_LIMITATION,
                        severity = Severity.HIGH,
                        confidence = ConfidenceBand.HIGH,
                        evidenceRefs = listOf("m-rsrp-1", "meas-001"),
                        limitations = listOf("Single-location measurement only."),
                        allowedActionCodes = listOf(
                            ActionCode.MOVE_NEAR_WINDOW_OR_OUTDOORS,
                            ActionCode.RETEST_SAME_NETWORK
                        )
                    )
                ),
                componentScores = ComponentScores(
                    radioQuality = 15,
                    internetPerformance = 20,
                    stability = 65,
                    dnsReachability = 85,
                    dataCompleteness = 90
                ),
                overallStatus = OverallStatus.POOR,
                confidence = ConfidenceBand.HIGH,
                unknowns = listOf("Operator-internal scheduling is not observable from the handset."),
                createdAtIso = "2026-12-19T02:00:09Z"
            )
        } else {
            null
        }

        return DiagnosticSession(
            sessionId = "local-sess-001",
            clientSessionId = "client-uuid-001",
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "Android 15",
            deviceFamily = "Pixel",
            capabilityProfileVersion = "android-cap-1.0.0",
            transport = NetworkTransport.CELLULAR,
            radioTechnology = RadioTechnology.LTE,
            startedAtIso = "2026-12-19T02:00:00Z",
            completedAtIso = "2026-12-19T02:00:09Z",
            status = SessionStatus.COMPLETED,
            snapshots = listOf(snapshot),
            measurements = listOf(measurement),
            report = report
        )
    }

    @Test
    fun `syncSession is blocked when CLOUD_HISTORY_SYNC consent is OFF`() = runBlocking {
        val consent = ConsentStateMachine()
        val transport = RecordingTransport {
            error("Transport must not be invoked without CLOUD_HISTORY_SYNC consent")
        }
        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = transport
        )

        val result = client.syncSession(sampleSession())

        assertTrue(result is AppResult.Err)
        val err = result as AppResult.Err
        assertEquals("CONSENT_REQUIRED", err.code)
        assertEquals("error.consent.cloud_sync_required", err.messageKey)
        assertFalse(err.retryable)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `syncSession succeeds with Idempotency-Key and X-Correlation-Id when CLOUD_HISTORY_SYNC is ON`() = runBlocking {
        val consent = ConsentStateMachine()
        consent.update(ConsentPurpose.CLOUD_HISTORY_SYNC, true, "privacy-1.0.0", "2026-12-19T02:00:00Z")

        val transport = RecordingTransport { req ->
            when {
                req.method == "POST" && req.url.endsWith("/api/v1/sessions") -> ApiHttpResponse(
                    statusCode = 201,
                    body = """{"sessionId":"remote-sess-99","status":"CREATED","rulesetVersion":"rules-1.0.0","correlationId":"c-1"}"""
                )
                req.method == "POST" && req.url.endsWith("/api/v1/sessions/remote-sess-99/snapshots") -> ApiHttpResponse(
                    statusCode = 201,
                    body = """{"snapshotId":"snap-001","sessionId":"remote-sess-99","correlationId":"c-2"}"""
                )
                req.method == "POST" && req.url.endsWith("/api/v1/sessions/remote-sess-99/measurements") -> ApiHttpResponse(
                    statusCode = 201,
                    body = """{"measurementId":"meas-001","sessionId":"remote-sess-99","correlationId":"c-3"}"""
                )
                else -> ApiHttpResponse(statusCode = 404, body = "{}")
            }
        }

        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = transport
        )

        val result = client.syncSession(sampleSession())

        assertTrue(result is AppResult.Ok)
        assertEquals("remote-sess-99", (result as AppResult.Ok).value)
        assertEquals(3, transport.requests.size)

        transport.requests.forEach { req ->
            assertEquals("application/json", req.headers["Accept"])
            assertEquals("application/json", req.headers["Content-Type"])
            assertFalse(req.headers["X-Correlation-Id"].isNullOrBlank())
            assertFalse(req.headers["Idempotency-Key"].isNullOrBlank())
        }

        // Verify null numericValue for unavailable metric was never converted to 0
        val snapshotBody = transport.requests[1].body!!
        assertTrue(snapshotBody.contains("\"metricId\":\"m-sinr-1\""))
        assertTrue(snapshotBody.contains("\"numericValue\":null"))
    }

    @Test
    fun `requestCloudExplanation is blocked when AI_EXTERNAL_EXPLANATION consent is OFF`() = runBlocking {
        val consent = ConsentStateMachine()
        val transport = RecordingTransport {
            error("Transport must not be invoked without AI_EXTERNAL_EXPLANATION consent")
        }
        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example/api/v1",
            consentState = consent,
            transport = transport
        )

        val result = client.requestCloudExplanation(sampleSession(), LocaleCode.EN)

        assertTrue(result is AppResult.Err)
        val err = result as AppResult.Err
        assertEquals("CONSENT_REQUIRED", err.code)
        assertEquals("error.consent.ai_required", err.messageKey)
        assertFalse(err.retryable)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `requestCloudExplanation executes full pipeline and returns validated AiExplanation when consent is ON`() = runBlocking {
        val consent = ConsentStateMachine()
        consent.update(ConsentPurpose.AI_EXTERNAL_EXPLANATION, true, "privacy-1.0.0", "2026-12-19T02:00:00Z")

        val transport = RecordingTransport { req ->
            when {
                req.method == "POST" && req.url.endsWith("/api/v1/sessions") -> ApiHttpResponse(
                    statusCode = 201,
                    body = """{"sessionId":"remote-ai-42","status":"CREATED","rulesetVersion":"rules-1.0.0","correlationId":"c-1"}"""
                )
                req.method == "POST" && req.url.endsWith("/api/v1/sessions/remote-ai-42/snapshots") -> ApiHttpResponse(
                    statusCode = 201,
                    body = """{"snapshotId":"snap-001","sessionId":"remote-ai-42","correlationId":"c-2"}"""
                )
                req.method == "POST" && req.url.endsWith("/api/v1/sessions/remote-ai-42/measurements") -> ApiHttpResponse(
                    statusCode = 201,
                    body = """{"measurementId":"meas-001","sessionId":"remote-ai-42","correlationId":"c-3"}"""
                )
                req.method == "POST" && req.url.endsWith("/api/v1/sessions/remote-ai-42/explanation") -> ApiHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "schemaVersion": "1.0",
                          "headline": "Weak LTE signal is likely limiting your mobile speed",
                          "plainLanguageSummary": "Your handset reported very low LTE RSRP (-118 dBm) alongside reduced download throughput.",
                          "likelyCauses": [
                            {
                              "code": "RADIO_POWER_LIMITATION",
                              "confidence": "HIGH",
                              "evidenceRefs": ["m-rsrp-1", "meas-001"]
                            }
                          ],
                          "evidenceRefs": ["m-rsrp-1", "meas-001"],
                          "alternativeExplanations": ["Indoor wall attenuation or local cell load may also contribute."],
                          "unknowns": ["Carrier-side cell scheduling cannot be observed directly from the device."],
                          "recommendedActions": [
                            {
                              "actionCode": "MOVE_NEAR_WINDOW_OR_OUTDOORS",
                              "title": "Move near a window or outdoors",
                              "steps": ["Step closer to an exterior window.", "Wait 10 seconds for the modem to settle."],
                              "expectedOutcome": "Improved LTE RSRP and steadier throughput if walls caused signal loss."
                            }
                          ],
                          "retestRecommended": true,
                          "fallbackUsed": false,
                          "validationStatus": "VALID",
                          "provider": "gemini",
                          "modelId": "gemini-2.5-flash",
                          "promptVersion": "prompt-1.0.0",
                          "correlationId": "c-4"
                        }
                    """.trimIndent()
                )
                else -> ApiHttpResponse(statusCode = 404, body = "{}")
            }
        }

        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = transport
        )

        val result = client.requestCloudExplanation(sampleSession(), LocaleCode.UZ, mode = "PROFESSIONAL")

        assertTrue(result is AppResult.Ok)
        val explanation = (result as AppResult.Ok).value
        assertEquals("1.0", explanation.schemaVersion)
        assertEquals(AiValidationStatus.VALID, explanation.validationStatus)
        assertEquals(1, explanation.likelyCauses.size)
        assertEquals(HypothesisCode.RADIO_POWER_LIMITATION, explanation.likelyCauses.first().code)
        assertEquals(ActionCode.MOVE_NEAR_WINDOW_OR_OUTDOORS, explanation.recommendedActions.first().actionCode)
        assertEquals(4, transport.requests.size)

        val explainReq = transport.requests.last()
        assertTrue(explainReq.url.endsWith("/api/v1/sessions/remote-ai-42/explanation"))
        assertTrue(explainReq.body!!.contains("\"locale\":\"uz\""))
        assertTrue(explainReq.body!!.contains("\"mode\":\"PROFESSIONAL\""))
        assertFalse(explainReq.headers["Idempotency-Key"].isNullOrBlank())
        assertFalse(explainReq.headers["X-Correlation-Id"].isNullOrBlank())
    }

    @Test
    fun `requestCloudExplanation rejects fabricated evidenceRefs from cloud response`() = runBlocking {
        val consent = ConsentStateMachine()
        consent.update(ConsentPurpose.AI_EXTERNAL_EXPLANATION, true, "privacy-1.0.0", "2026-12-19T02:00:00Z")

        val transport = RecordingTransport { req ->
            when {
                req.url.endsWith("/sessions") -> ApiHttpResponse(
                    201,
                    """{"sessionId":"remote-ai-bad","status":"CREATED","rulesetVersion":"rules-1.0.0"}"""
                )
                req.url.endsWith("/snapshots") -> ApiHttpResponse(
                    201,
                    """{"snapshotId":"snap-001","sessionId":"remote-ai-bad"}"""
                )
                req.url.endsWith("/measurements") -> ApiHttpResponse(
                    201,
                    """{"measurementId":"meas-001","sessionId":"remote-ai-bad"}"""
                )
                else -> ApiHttpResponse(
                    200,
                    """
                        {
                          "schemaVersion": "1.0",
                          "headline": "Fabricated evidence response should fail validation",
                          "plainLanguageSummary": "Contains a hallucinated metric reference that was never collected.",
                          "likelyCauses": [
                            {
                              "code": "RADIO_POWER_LIMITATION",
                              "confidence": "HIGH",
                              "evidenceRefs": ["hallucinated-metric-999"]
                            }
                          ],
                          "evidenceRefs": ["hallucinated-metric-999"],
                          "alternativeExplanations": [],
                          "unknowns": ["Carrier internals are unknown."],
                          "recommendedActions": [],
                          "retestRecommended": true,
                          "fallbackUsed": false
                        }
                    """.trimIndent()
                )
            }
        }

        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = transport
        )

        val result = client.requestCloudExplanation(sampleSession(), LocaleCode.EN)

        assertTrue(result is AppResult.Err)
        val err = result as AppResult.Err
        assertEquals("AI_RESPONSE_INVALID", err.code)
        assertEquals("error.ai.invalid_response", err.messageKey)
        assertFalse(err.retryable)
    }

    @Test
    fun `backend 4xx and 5xx ErrorEnvelope map cleanly to AppResult Err`() = runBlocking {
        val consent = ConsentStateMachine()

        val client4xx = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = RecordingTransport {
                ApiHttpResponse(
                    statusCode = 400,
                    body = """
                        {
                          "error": {
                            "code": "INVALID_POLICY_VERSION",
                            "messageKey": "error.consent.invalid_policy_version",
                            "correlationId": "corr-400",
                            "retryable": false,
                            "details": [{"field": "policyVersion", "reason": "must not be blank"}]
                          }
                        }
                    """.trimIndent()
                )
            }
        )

        val err4xx = client4xx.updateRemoteConsent(ConsentPurpose.CLOUD_HISTORY_SYNC, true, "")
        assertTrue(err4xx is AppResult.Err)
        err4xx as AppResult.Err
        assertEquals("INVALID_POLICY_VERSION", err4xx.code)
        assertEquals("error.consent.invalid_policy_version", err4xx.messageKey)
        assertFalse(err4xx.retryable)
        assertEquals("policyVersion: must not be blank", err4xx.detail)

        val client5xx = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = RecordingTransport {
                ApiHttpResponse(
                    statusCode = 500,
                    body = """
                        {
                          "error": {
                            "code": "INTERNAL_ERROR",
                            "messageKey": "error.internal",
                            "correlationId": "corr-500",
                            "retryable": true,
                            "details": []
                          }
                        }
                    """.trimIndent()
                )
            }
        )

        val err5xx = client5xx.getAppConfig()
        assertTrue(err5xx is AppResult.Err)
        err5xx as AppResult.Err
        assertEquals("INTERNAL_ERROR", err5xx.code)
        assertEquals("error.internal", err5xx.messageKey)
        assertTrue(err5xx.retryable)
    }

    @Test
    fun `network exceptions map cleanly to retryable NETWORK_UNREACHABLE without throwing`() = runBlocking {
        val consent = ConsentStateMachine()
        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = RecordingTransport {
                throw SocketTimeoutException("connect timed out")
            }
        )

        val configResult = client.getAppConfig()
        assertTrue(configResult is AppResult.Err)
        val err = configResult as AppResult.Err
        assertEquals("NETWORK_UNREACHABLE", err.code)
        assertEquals("error.network.unreachable", err.messageKey)
        assertTrue(err.retryable)

        val ioClient = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = RecordingTransport {
                throw IOException("Network is unreachable")
            }
        )
        val deleteResult = ioClient.deleteCloudData()
        assertTrue(deleteResult is AppResult.Err)
        assertEquals("NETWORK_UNREACHABLE", (deleteResult as AppResult.Err).code)
        assertTrue(deleteResult.retryable)
    }

    @Test
    fun `Bearer token from SecureTokenStore is attached when present and omitted when anonymous`() = runBlocking {
        val consent = ConsentStateMachine()
        val tokenStore = InMemoryTokenStore()
        val transport = RecordingTransport {
            ApiHttpResponse(
                statusCode = 200,
                body = """
                    {
                      "minSupportedAppVersion": "0.1.0",
                      "aiExplanationEnabled": true,
                      "crowdUploadEnabled": false,
                      "activeMeasurementEndpoints": [
                        {
                          "endpointId": "ep-uz-tashkent-01",
                          "region": "uz-tashkent",
                          "protocol": "HTTPS",
                          "baseUrl": "https://meas-uz-01.signalboost.example",
                          "healthy": true
                        }
                      ],
                      "correlationId": "corr-cfg"
                    }
                """.trimIndent()
            )
        }
        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            tokenStore = tokenStore,
            transport = transport
        )

        // 1. Anonymous request: Authorization header must be omitted
        val anonResult = client.getAppConfig()
        assertTrue(anonResult is AppResult.Ok)
        assertEquals(1, (anonResult as AppResult.Ok).value.activeMeasurementEndpoints.size)
        assertNull(transport.requests[0].headers["Authorization"])

        // 2. Authenticated request: Authorization header must carry Bearer token
        tokenStore.write("eyJhbGciOiJSUzI1NiJ9.test-token")
        val authResult = client.getAppConfig()
        assertTrue(authResult is AppResult.Ok)
        assertEquals("Bearer eyJhbGciOiJSUzI1NiJ9.test-token", transport.requests[1].headers["Authorization"])

        // Verify token redaction in string representations
        assertFalse(transport.requests[1].toString().contains("test-token"))
        assertFalse(tokenStore.toString().contains("test-token"))

        // 3. After clearing tokenStore: Authorization header is omitted again
        tokenStore.clear()
        client.getAppConfig()
        assertNull(transport.requests[2].headers["Authorization"])
    }

    @Test
    fun `updateRemoteConsent and deleteCloudData parse backend responses cleanly`() = runBlocking {
        val consent = ConsentStateMachine()
        val tokenStore = InMemoryTokenStore()
        tokenStore.write("jwt-session-token")

        val transport = RecordingTransport { req ->
            when {
                req.method == "PUT" && req.url.endsWith("/api/v1/consents/CLOUD_HISTORY_SYNC") -> ApiHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "purpose": "CLOUD_HISTORY_SYNC",
                          "policyVersion": "privacy-1.1.0",
                          "granted": true,
                          "recordedAt": "2026-12-19T02:30:00Z",
                          "withdrawnAt": null,
                          "correlationId": "corr-c1"
                        }
                    """.trimIndent()
                )
                req.method == "DELETE" && req.url.endsWith("/api/v1/me/data") -> ApiHttpResponse(
                    statusCode = 202,
                    body = """
                        {
                          "deletionId": "del-uuid-77",
                          "status": "ACCEPTED",
                          "requestedAt": "2026-12-19T02:31:00Z",
                          "correlationId": "corr-d1"
                        }
                    """.trimIndent()
                )
                else -> ApiHttpResponse(statusCode = 404, body = "{}")
            }
        }

        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example/",
            consentState = consent,
            tokenStore = tokenStore,
            transport = transport
        )

        val consentRes = client.updateRemoteConsent(ConsentPurpose.CLOUD_HISTORY_SYNC, true, "privacy-1.1.0")
        assertTrue(consentRes is AppResult.Ok)
        val record = (consentRes as AppResult.Ok).value
        assertEquals(ConsentPurpose.CLOUD_HISTORY_SYNC, record.purpose)
        assertTrue(record.granted)
        assertEquals("privacy-1.1.0", record.policyVersion)
        assertTrue(consent.isGranted(ConsentPurpose.CLOUD_HISTORY_SYNC))

        val deleteRes = client.deleteCloudData()
        assertTrue(deleteRes is AppResult.Ok)
        assertEquals("del-uuid-77", (deleteRes as AppResult.Ok).value)
        assertNotNull(transport.requests[1].headers["X-Correlation-Id"])
        assertEquals("Bearer jwt-session-token", transport.requests[1].headers["Authorization"])
    }

    @Test
    fun `fetchPersonalBaseline and fetchMultiEndpointComparison decode backend responses cleanly`() = runBlocking {
        val consent = ConsentStateMachine()
        val transport = RecordingTransport { req ->
            when {
                req.method == "GET" && req.url.endsWith("/api/v1/sessions/sess-99/baseline?matchRadioTechnology=true&minSessions=3") ->
                    ApiHttpResponse(
                        statusCode = 200,
                        body = """
                            {
                              "sessionId": "sess-99",
                              "baselineVersion": "baseline-1.0.0",
                              "status": "READY",
                              "transport": "CELLULAR",
                              "radioTechnology": "LTE",
                              "sessionCount": 5,
                              "minSessionsRequired": 3,
                              "confidence": "MEDIUM",
                              "methodComparability": "COMPARABLE",
                              "deviation": "WORSE_THAN_USUAL",
                              "profile": {
                                "baselineVersion": "baseline-1.0.0",
                                "transport": "CELLULAR",
                                "radioTechnology": "LTE",
                                "status": "READY",
                                "sessionCount": 5,
                                "minSessionsRequired": 3,
                                "confidence": "MEDIUM",
                                "downloadMbps": { "sampleCount": 5, "median": 20.0, "p25": 18.0, "p75": 22.0 }
                              },
                              "deltas": {
                                "downloadDeltaPct": -55.0,
                                "latencyDeltaMs": 40.0
                              },
                              "notes": [],
                              "correlationId": "corr-base-1"
                            }
                        """.trimIndent()
                    )
                req.method == "GET" && req.url.endsWith("/api/v1/sessions/sess-99/endpoints-comparison") ->
                    ApiHttpResponse(
                        statusCode = 200,
                        body = """
                            {
                              "engineVersion": "multi-ep-1.0.0",
                              "sessionId": "sess-99",
                              "verdict": "REMOTE_PATH_OR_ENDPOINT_BIAS",
                              "confidence": "MEDIUM",
                              "endpoints": [
                                {
                                  "endpointId": "ep-uz-1",
                                  "endpointRegion": "uz-tashkent",
                                  "protocol": "HTTPS",
                                  "testMethodVersion": "perf-1.0.0",
                                  "downloadMbps": 30.0,
                                  "latencyMs": 22.0
                                },
                                {
                                  "endpointId": "ep-eu-1",
                                  "endpointRegion": "eu-central",
                                  "protocol": "HTTPS",
                                  "testMethodVersion": "perf-1.0.0",
                                  "downloadMbps": 5.0,
                                  "latencyMs": 145.0
                                }
                              ],
                              "downloadRatioMaxToMin": 6.0,
                              "latencySpreadMs": 123.0,
                              "notes": ["Divergence detected."],
                              "correlationId": "corr-ep-1"
                            }
                        """.trimIndent()
                    )
                else -> ApiHttpResponse(statusCode = 404, body = "{}")
            }
        }

        val client = SignalBoostApiClient(
            baseUrl = "https://api.signalboost.example",
            consentState = consent,
            transport = transport
        )

        val baseRes = client.fetchPersonalBaseline("sess-99", matchRadioTechnology = true, minSessions = 3)
        assertTrue(baseRes is AppResult.Ok)
        val base = (baseRes as AppResult.Ok).value
        assertEquals("READY", base.status)
        assertEquals("WORSE_THAN_USUAL", base.deviation)
        assertEquals(20.0, base.profile.downloadMbps!!.median, 1e-6)
        assertEquals(-55.0, base.deltas.downloadDeltaPct!!, 1e-6)

        val epRes = client.fetchMultiEndpointComparison("sess-99")
        assertTrue(epRes is AppResult.Ok)
        val ep = (epRes as AppResult.Ok).value
        assertEquals("REMOTE_PATH_OR_ENDPOINT_BIAS", ep.verdict)
        assertEquals(2, ep.endpoints.size)
        assertEquals(6.0, ep.downloadRatioMaxToMin!!, 1e-6)
    }
}
