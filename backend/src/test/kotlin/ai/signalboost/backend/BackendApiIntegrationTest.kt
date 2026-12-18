package ai.signalboost.backend

import ai.signalboost.backend.shared.CORRELATION_ID_HEADER
import ai.signalboost.backend.shared.CorrelationIdFilter
import ai.signalboost.backend.shared.IDEMPOTENCY_KEY_HEADER
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.util.UUID

@SpringBootTest(
    properties = [
        "signalboost.ai.gemini.api-key="
    ]
)
class BackendApiIntegrationTest {

    @Autowired
    private lateinit var webApplicationContext: WebApplicationContext

    @Autowired
    private lateinit var correlationIdFilter: CorrelationIdFilter

    private lateinit var mockMvc: MockMvc
    private val json = Json { ignoreUnknownKeys = true }

    @BeforeEach
    fun setUp() {
        mockMvc = MockMvcBuilders
            .webAppContextSetup(webApplicationContext)
            .addFilters<DefaultMockMvcBuilder>(correlationIdFilter)
            .build()
    }

    @AfterEach
    fun tearDown() {
        mockMvc.perform(delete("/api/v1/me/data"))
    }

    @Test
    fun `platform configuration capabilities and rules metadata endpoints match contract`() {
        val configResult = mockMvc.perform(
            get("/api/v1/app-config")
                .header(CORRELATION_ID_HEADER, "corr-config-1")
        )
            .andExpect(status().isOk)
            .andExpect(header().string(CORRELATION_ID_HEADER, "corr-config-1"))
            .andExpect(jsonPath("$.minSupportedAppVersion").value("0.1.0"))
            .andExpect(jsonPath("$.aiExplanationEnabled").value(true))
            .andExpect(jsonPath("$.crowdUploadEnabled").value(false))
            .andExpect(jsonPath("$.activeMeasurementEndpoints").isArray)
            .andExpect(jsonPath("$.activeMeasurementEndpoints[0].endpointId").isNotEmpty)
            .andExpect(jsonPath("$.activeMeasurementEndpoints[0].region").isNotEmpty)
            .andExpect(jsonPath("$.activeMeasurementEndpoints[0].protocol").value("HTTPS"))
            .andExpect(jsonPath("$.activeMeasurementEndpoints[0].baseUrl").isNotEmpty)
            .andExpect(jsonPath("$.activeMeasurementEndpoints[0].healthy").value(true))
            .andExpect(jsonPath("$.correlationId").value("corr-config-1"))
            .andReturn()

        val configBody = json.parseToJsonElement(configResult.response.getContentAsString(Charsets.UTF_8)).jsonObject
        assertTrue(configBody["activeMeasurementEndpoints"]!!.jsonArray.isNotEmpty())

        mockMvc.perform(get("/api/v1/capabilities"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.apiVersion").value("1.0.0"))
            .andExpect(jsonPath("$.rulesetVersion").value("rules-1.0.0"))
            .andExpect(jsonPath("$.scoringVersion").value("score-1.0.0"))
            .andExpect(jsonPath("$.aiSchemaVersion").value("1.0"))
            .andExpect(jsonPath("$.supportedExportFormats[0]").value("JSON"))
            .andExpect(jsonPath("$.supportedExportFormats[1]").value("CSV"))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        mockMvc.perform(get("/api/v1/rules/metadata"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.rulesetVersion").value("rules-1.0.0"))
            .andExpect(jsonPath("$.scoringVersion").value("score-1.0.0"))
            .andExpect(jsonPath("$.effectiveDate").isNotEmpty)
            .andExpect(jsonPath("$.ruleCount").value(14))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
    }

    @Test
    fun `full diagnostic session lifecycle comparison pagination exports and deletion`() {
        // 1. POST /api/v1/sessions with Idempotency-Key deduplication
        val idempotencyKey = UUID.randomUUID().toString()
        val baselineClientSessionId = UUID.randomUUID().toString()
        val createBaselinePayload = """
            {
              "clientSessionId": "$baselineClientSessionId",
              "platform": "ANDROID",
              "appVersion": "0.1.0",
              "osVersion": "15",
              "deviceFamily": "Pixel 8",
              "transport": "CELLULAR",
              "radioTechnology": "LTE",
              "startedAt": "2026-12-18T10:00:00Z",
              "capabilityProfileVersion": "android-35-v1"
            }
        """.trimIndent()

        val createFirst = mockMvc.perform(
            post("/api/v1/sessions")
                .header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBaselinePayload)
        )
            .andExpect(status().isCreated)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.status").value("CREATED"))
            .andExpect(jsonPath("$.rulesetVersion").value("rules-1.0.0"))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
            .andReturn()

        val baselineSessionId = json.parseToJsonElement(
            createFirst.response.getContentAsString(Charsets.UTF_8)
        ).jsonObject["sessionId"]!!.jsonPrimitive.content

        val createDuplicate = mockMvc.perform(
            post("/api/v1/sessions")
                .header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBaselinePayload)
        )
            .andExpect(status().isCreated)
            .andReturn()

        val duplicateSessionId = json.parseToJsonElement(
            createDuplicate.response.getContentAsString(Charsets.UTF_8)
        ).jsonObject["sessionId"]!!.jsonPrimitive.content
        assertEquals(baselineSessionId, duplicateSessionId)

        // 2. POST /api/v1/sessions/{id}/snapshots
        val baselineSnapshotId = UUID.randomUUID().toString()
        mockMvc.perform(
            post("/api/v1/sessions/$baselineSessionId/snapshots")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "snapshotId": "$baselineSnapshotId",
                      "capturedAt": "2026-12-18T10:00:01Z",
                      "transport": "CELLULAR",
                      "radioTechnology": "LTE",
                      "internetValidated": true,
                      "captivePortalDetected": false,
                      "capabilityProfileVersion": "android-35-v1",
                      "metrics": [
                        {
                          "metricId": "metric-rsrp-baseline",
                          "code": "LTE_RSRP",
                          "rawValue": "-116",
                          "numericValue": -116.0,
                          "unit": "dBm",
                          "source": "android.telephony.CellSignalStrengthLte.getRsrp",
                          "observedAt": "2026-12-18T10:00:01Z",
                          "collectedAt": "2026-12-18T10:00:01Z",
                          "availability": "AVAILABLE",
                          "quality": ["VALID"]
                        }
                      ],
                      "qualityFlags": ["VALID"]
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isCreated)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.snapshotId").value(baselineSnapshotId))
            .andExpect(jsonPath("$.sessionId").value(baselineSessionId))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        // 3. POST /api/v1/sessions/{id}/measurements
        val baselineMeasurementId = UUID.randomUUID().toString()
        mockMvc.perform(
            post("/api/v1/sessions/$baselineSessionId/measurements")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "measurementId": "$baselineMeasurementId",
                      "testMethodVersion": "perf-1.0.0",
                      "endpointId": "ep-uz-tashkent-01",
                      "endpointRegion": "uz-tashkent",
                      "protocol": "HTTPS",
                      "startedAt": "2026-12-18T10:00:02Z",
                      "completedAt": "2026-12-18T10:00:09Z",
                      "downloadBps": 3500000,
                      "uploadBps": 1200000,
                      "latencyMs": 190.0,
                      "jitterMs": 35.0,
                      "jitterMethod": "rfc3550-smoothed",
                      "packetLossRatio": 0.01,
                      "packetLossMethod": "https-probe-window",
                      "dnsDurationMs": 95.0,
                      "dnsResolverPath": "system-default",
                      "bytesDownloaded": 3000000,
                      "bytesUploaded": 1000000,
                      "status": "COMPLETED",
                      "qualityFlags": ["VALID"]
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isCreated)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.measurementId").value(baselineMeasurementId))
            .andExpect(jsonPath("$.sessionId").value(baselineSessionId))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        // 4. POST /api/v1/sessions/{id}/diagnose
        mockMvc.perform(post("/api/v1/sessions/$baselineSessionId/diagnose"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.sessionId").value(baselineSessionId))
            .andExpect(jsonPath("$.rulesetVersion").value("rules-1.0.0"))
            .andExpect(jsonPath("$.scoringVersion").value("score-1.0.0"))
            .andExpect(jsonPath("$.overallStatus").value("POOR"))
            .andExpect(jsonPath("$.findings").isArray)
            .andExpect(jsonPath("$.findings").isNotEmpty)
            .andExpect(jsonPath("$.unknowns").isNotEmpty)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        // 5. POST /api/v1/sessions/{id}/explanation in UZ and EN
        val uzExplainResult = mockMvc.perform(
            post("/api/v1/sessions/$baselineSessionId/explanation")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"locale":"uz","mode":"SIMPLE"}""")
        )
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.schemaVersion").value("1.0"))
            .andExpect(jsonPath("$.fallbackUsed").value(true))
            .andExpect(jsonPath("$.validationStatus").value("FALLBACK_OFFLINE"))
            .andExpect(jsonPath("$.unknowns").isNotEmpty)
            .andExpect(jsonPath("$.recommendedActions").isNotEmpty)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
            .andReturn()

        val uzHeadline = json.parseToJsonElement(
            uzExplainResult.response.getContentAsString(Charsets.UTF_8)
        ).jsonObject["headline"]!!.jsonPrimitive.content

        val enExplainResult = mockMvc.perform(
            post("/api/v1/sessions/$baselineSessionId/explanation")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"locale":"en","mode":"SIMPLE"}""")
        )
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.schemaVersion").value("1.0"))
            .andExpect(jsonPath("$.fallbackUsed").value(true))
            .andExpect(jsonPath("$.validationStatus").value("FALLBACK_OFFLINE"))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
            .andReturn()

        val enHeadline = json.parseToJsonElement(
            enExplainResult.response.getContentAsString(Charsets.UTF_8)
        ).jsonObject["headline"]!!.jsonPrimitive.content
        assertNotEquals(uzHeadline, enHeadline)

        // 6. GET /api/v1/sessions/{id}
        mockMvc.perform(get("/api/v1/sessions/$baselineSessionId"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.session.sessionId").value(baselineSessionId))
            .andExpect(jsonPath("$.snapshots[0].snapshotId").value(baselineSnapshotId))
            .andExpect(jsonPath("$.measurements[0].measurementId").value(baselineMeasurementId))
            .andExpect(jsonPath("$.findings").isNotEmpty)
            .andExpect(jsonPath("$.explanation.schemaVersion").value("1.0"))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        // 7. Create second (retest) session + snapshot + measurement + diagnose + comparison
        val retestCreate = mockMvc.perform(
            post("/api/v1/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "clientSessionId": "${UUID.randomUUID()}",
                      "platform": "ANDROID",
                      "appVersion": "0.1.0",
                      "osVersion": "15",
                      "deviceFamily": "Pixel 8",
                      "transport": "CELLULAR",
                      "radioTechnology": "LTE",
                      "startedAt": "2026-12-18T10:05:00Z",
                      "capabilityProfileVersion": "android-35-v1"
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isCreated)
            .andReturn()

        val retestSessionId = json.parseToJsonElement(
            retestCreate.response.getContentAsString(Charsets.UTF_8)
        ).jsonObject["sessionId"]!!.jsonPrimitive.content

        mockMvc.perform(
            post("/api/v1/sessions/$retestSessionId/snapshots")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "snapshotId": "${UUID.randomUUID()}",
                      "capturedAt": "2026-12-18T10:05:01Z",
                      "transport": "CELLULAR",
                      "radioTechnology": "LTE",
                      "internetValidated": true,
                      "captivePortalDetected": false,
                      "capabilityProfileVersion": "android-35-v1",
                      "metrics": [
                        {
                          "metricId": "metric-rsrp-retest",
                          "code": "LTE_RSRP",
                          "rawValue": "-92",
                          "numericValue": -92.0,
                          "unit": "dBm",
                          "source": "android.telephony.CellSignalStrengthLte.getRsrp",
                          "observedAt": "2026-12-18T10:05:01Z",
                          "collectedAt": "2026-12-18T10:05:01Z",
                          "availability": "AVAILABLE",
                          "quality": ["VALID"]
                        }
                      ],
                      "qualityFlags": ["VALID"]
                    }
                    """.trimIndent()
                )
        ).andExpect(status().isCreated)

        mockMvc.perform(
            post("/api/v1/sessions/$retestSessionId/measurements")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "measurementId": "${UUID.randomUUID()}",
                      "testMethodVersion": "perf-1.0.0",
                      "endpointId": "ep-uz-tashkent-01",
                      "endpointRegion": "uz-tashkent",
                      "protocol": "HTTPS",
                      "startedAt": "2026-12-18T10:05:02Z",
                      "completedAt": "2026-12-18T10:05:09Z",
                      "downloadBps": 45000000,
                      "uploadBps": 18000000,
                      "latencyMs": 32.0,
                      "jitterMs": 6.0,
                      "dnsDurationMs": 25.0,
                      "bytesDownloaded": 15000000,
                      "bytesUploaded": 6000000,
                      "status": "COMPLETED",
                      "qualityFlags": ["VALID"]
                    }
                    """.trimIndent()
                )
        ).andExpect(status().isCreated)

        mockMvc.perform(post("/api/v1/sessions/$retestSessionId/diagnose"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.overallStatus").value("GOOD"))

        mockMvc.perform(
            post("/api/v1/sessions/$baselineSessionId/comparison")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "retestSessionId": "$retestSessionId",
                      "actionTakenCode": "MOVE_NEAR_WINDOW_OR_OUTDOORS"
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.baselineSessionId").value(baselineSessionId))
            .andExpect(jsonPath("$.retestSessionId").value(retestSessionId))
            .andExpect(jsonPath("$.methodComparability").value("COMPARABLE"))
            .andExpect(jsonPath("$.outcome").value("IMPROVED"))
            .andExpect(jsonPath("$.deltas.rsrpDeltaDbm").value(24.0))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        // 8. GET /api/v1/sessions cursor pagination (limit=1 -> page 1 + cursor -> page 2)
        val page1Result = mockMvc.perform(get("/api/v1/sessions").param("limit", "1"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.nextCursor").isNotEmpty)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
            .andReturn()

        val page1Json = json.parseToJsonElement(page1Result.response.getContentAsString(Charsets.UTF_8)).jsonObject
        val page1SessionId = page1Json["items"]!!.jsonArray[0].jsonObject["sessionId"]!!.jsonPrimitive.content
        val nextCursor = page1Json["nextCursor"]!!.jsonPrimitive.content

        val page2Result = mockMvc.perform(
            get("/api/v1/sessions")
                .param("limit", "1")
                .param("cursor", nextCursor)
        )
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
            .andReturn()

        val page2Json = json.parseToJsonElement(page2Result.response.getContentAsString(Charsets.UTF_8)).jsonObject
        val page2SessionId = page2Json["items"]!!.jsonArray[0].jsonObject["sessionId"]!!.jsonPrimitive.content
        assertNotEquals(page1SessionId, page2SessionId)
        assertNull(page2Json["nextCursor"]?.jsonPrimitive?.contentOrNull)

        // 9. POST /api/v1/exports (202) and GET /api/v1/exports/{id} (200)
        val exportCreateResult = mockMvc.perform(
            post("/api/v1/exports")
                .header(IDEMPOTENCY_KEY_HEADER, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "format": "JSON",
                      "sessionIds": ["$baselineSessionId", "$retestSessionId"]
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isAccepted)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.exportId").isNotEmpty)
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.format").value("JSON"))
            .andExpect(jsonPath("$.downloadUrl").isNotEmpty)
            .andExpect(jsonPath("$.expiresAt").isNotEmpty)
            .andExpect(jsonPath("$.createdAt").isNotEmpty)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
            .andReturn()

        val exportId = json.parseToJsonElement(
            exportCreateResult.response.getContentAsString(Charsets.UTF_8)
        ).jsonObject["exportId"]!!.jsonPrimitive.content

        mockMvc.perform(get("/api/v1/exports/$exportId"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.exportId").value(exportId))
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.format").value("JSON"))
            .andExpect(jsonPath("$.downloadUrl").isNotEmpty)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        // 10. DELETE /api/v1/me/data (202) clears sessions & exports
        mockMvc.perform(delete("/api/v1/me/data"))
            .andExpect(status().isAccepted)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.deletionId").isNotEmpty)
            .andExpect(jsonPath("$.status").value("ACCEPTED"))
            .andExpect(jsonPath("$.requestedAt").isNotEmpty)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        mockMvc.perform(get("/api/v1/sessions"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items").isEmpty)

        mockMvc.perform(get("/api/v1/exports/$exportId"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("EXPORT_NOT_FOUND"))
    }

    @Test
    fun `consents default CROWD_TELEMETRY false and support grant and withdrawal`() {
        val listResult = mockMvc.perform(get("/api/v1/consents"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.consents").isArray)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
            .andReturn()

        val consents = json.parseToJsonElement(
            listResult.response.getContentAsString(Charsets.UTF_8)
        ).jsonObject["consents"]!!.jsonArray

        val crowdRecord = consents.firstOrNull {
            it.jsonObject["purpose"]?.jsonPrimitive?.content == "CROWD_TELEMETRY"
        }?.jsonObject
        val localRecord = consents.firstOrNull {
            it.jsonObject["purpose"]?.jsonPrimitive?.content == "LOCAL_DIAGNOSTICS"
        }?.jsonObject

        assertNotNull(crowdRecord)
        assertNotNull(localRecord)
        assertFalse(crowdRecord!!["granted"]!!.jsonPrimitive.boolean)
        assertTrue(localRecord!!["granted"]!!.jsonPrimitive.boolean)

        mockMvc.perform(
            put("/api/v1/consents/CROWD_TELEMETRY")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"policyVersion":"privacy-1.1.0","granted":true}""")
        )
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.purpose").value("CROWD_TELEMETRY"))
            .andExpect(jsonPath("$.policyVersion").value("privacy-1.1.0"))
            .andExpect(jsonPath("$.granted").value(true))
            .andExpect(jsonPath("$.recordedAt").isNotEmpty)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)

        mockMvc.perform(
            put("/api/v1/consents/CROWD_TELEMETRY")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"policyVersion":"privacy-1.1.0","granted":false}""")
        )
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.purpose").value("CROWD_TELEMETRY"))
            .andExpect(jsonPath("$.granted").value(false))
            .andExpect(jsonPath("$.withdrawnAt").isNotEmpty)
            .andExpect(jsonPath("$.correlationId").isNotEmpty)
    }

    @Test
    fun `missing session returns 404 ErrorEnvelope with X-Correlation-Id header`() {
        val correlationId = "corr-404-${UUID.randomUUID()}"
        val missingSessionId = UUID.randomUUID().toString()

        mockMvc.perform(
            get("/api/v1/sessions/$missingSessionId")
                .header(CORRELATION_ID_HEADER, correlationId)
        )
            .andExpect(status().isNotFound)
            .andExpect(header().string(CORRELATION_ID_HEADER, correlationId))
            .andExpect(jsonPath("$.error.code").value("SESSION_NOT_FOUND"))
            .andExpect(jsonPath("$.error.messageKey").value("error.session.not_found"))
            .andExpect(jsonPath("$.error.correlationId").value(correlationId))
            .andExpect(jsonPath("$.error.retryable").value(false))
            .andExpect(jsonPath("$.error.details").isArray)
    }
}
