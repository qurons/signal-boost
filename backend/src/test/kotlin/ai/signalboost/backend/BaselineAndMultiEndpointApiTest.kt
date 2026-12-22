package ai.signalboost.backend

import ai.signalboost.backend.shared.CORRELATION_ID_HEADER
import ai.signalboost.backend.shared.CorrelationIdFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext

@SpringBootTest(
    properties = [
        "signalboost.ai.gemini.api-key="
    ]
)
class BaselineAndMultiEndpointApiTest {

    @Autowired
    private lateinit var webApplicationContext: WebApplicationContext

    private lateinit var mockMvc: MockMvc
    private val json = Json { ignoreUnknownKeys = true }

    @BeforeEach
    fun setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .addFilters<DefaultMockMvcBuilder>(CorrelationIdFilter())
            .build()
        mockMvc.perform(delete("/api/v1/me/data"))
    }

    @AfterEach
    fun tearDown() {
        mockMvc.perform(delete("/api/v1/me/data"))
    }

    private fun createSessionWithMeasurement(
        clientSessionId: String,
        endpointId: String,
        endpointRegion: String,
        downloadBps: Long,
        latencyMs: Double
    ): String {
        val createRes = mockMvc.perform(
            post("/api/v1/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "clientSessionId": "$clientSessionId",
                      "platform": "ANDROID",
                      "appVersion": "0.1.0",
                      "osVersion": "15",
                      "transport": "CELLULAR",
                      "radioTechnology": "LTE",
                      "startedAt": "2026-12-22T10:00:00Z",
                      "capabilityProfileVersion": "android-v1"
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isCreated)
            .andReturn()
            .response
            .contentAsString

        val sessionId = json.parseToJsonElement(createRes).jsonObject["sessionId"]!!.jsonPrimitive.content

        addMeasurement(sessionId, endpointId, endpointRegion, downloadBps, latencyMs)
        return sessionId
    }

    private fun addMeasurement(
        sessionId: String,
        endpointId: String,
        endpointRegion: String,
        downloadBps: Long,
        latencyMs: Double
    ) {
        mockMvc.perform(
            post("/api/v1/sessions/$sessionId/measurements")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "testMethodVersion": "perf-1.0.0",
                      "endpointId": "$endpointId",
                      "endpointRegion": "$endpointRegion",
                      "protocol": "HTTPS",
                      "startedAt": "2026-12-22T10:00:01Z",
                      "completedAt": "2026-12-22T10:00:05Z",
                      "downloadBps": $downloadBps,
                      "uploadBps": 8000000,
                      "latencyMs": $latencyMs,
                      "status": "COMPLETED"
                    }
                    """.trimIndent()
                )
        ).andExpect(status().isCreated)
    }

    @Test
    fun `GET personal baseline compares current session against historical sessions on same transport`() {
        createSessionWithMeasurement("hist-1", "ep-uz-1", "uz-tashkent", 20_000_000L, 30.0)
        createSessionWithMeasurement("hist-2", "ep-uz-1", "uz-tashkent", 22_000_000L, 28.0)
        createSessionWithMeasurement("hist-3", "ep-uz-1", "uz-tashkent", 18_000_000L, 32.0)

        val degradedId = createSessionWithMeasurement("cur-degraded", "ep-uz-1", "uz-tashkent", 6_000_000L, 85.0)

        mockMvc.perform(get("/api/v1/sessions/$degradedId/baseline"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.sessionId").value(degradedId))
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.sessionCount").value(3))
            .andExpect(jsonPath("$.methodComparability").value("COMPARABLE"))
            .andExpect(jsonPath("$.deviation").value("WORSE_THAN_USUAL"))
    }

    @Test
    fun `GET endpoints-comparison distinguishes remote endpoint bias from local bottleneck`() {
        val sessionId = createSessionWithMeasurement("multi-1", "ep-uz-1", "uz-tashkent", 30_000_000L, 22.0)
        addMeasurement(sessionId, "ep-eu-1", "eu-central", 5_000_000L, 145.0)

        mockMvc.perform(get("/api/v1/sessions/$sessionId/endpoints-comparison"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.sessionId").value(sessionId))
            .andExpect(jsonPath("$.verdict").value("REMOTE_PATH_OR_ENDPOINT_BIAS"))
            .andExpect(jsonPath("$.endpoints.length()").value(2))
    }
}
