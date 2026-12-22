package ai.signalboost.backend

import ai.signalboost.backend.crowd.CrowdApiController
import ai.signalboost.backend.shared.CORRELATION_ID_HEADER
import ai.signalboost.backend.shared.CorrelationIdFilter
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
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
class CrowdDefaultOffAndHealthApiTest {

    @Autowired
    private lateinit var webApplicationContext: WebApplicationContext

    private lateinit var mockMvc: MockMvc

    @BeforeEach
    fun setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .addFilters<DefaultMockMvcBuilder>(CorrelationIdFilter())
            .build()
    }

    @Test
    fun `health and ready probes respond UP and report crowdUploadEnabled false by default`() {
        mockMvc.perform(get("/api/v1/health"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.service").value("signalboost-backend"))

        mockMvc.perform(get("/api/v1/ready"))
            .andExpect(status().isOk)
            .andExpect(header().exists(CORRELATION_ID_HEADER))
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.crowdUploadEnabled").value(false))
    }

    @Test
    fun `ADR-005 crowd endpoints return 403 when feature flag is default OFF`() {
        mockMvc.perform(
            post("/api/v1/crowd/contributions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"sessionId":"s1","contributorBucketHash":"c1","coarseCellId":"h3-uz-1","timeBucket":"2026-12-22T10:00Z/PT1H","transport":"CELLULAR","deviceFamily":"Pixel 8","consentGranted":true}""")
        )
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("CROWD_UPLOAD_DISABLED_BY_POLICY"))

        mockMvc.perform(get("/api/v1/crowd/tiles"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("CROWD_UPLOAD_DISABLED_BY_POLICY"))
    }
}

@SpringBootTest(
    properties = [
        "signalboost.ai.gemini.api-key=",
        "signalboost.crowd.upload-enabled=true"
    ]
)
class CrowdEnabledPrivacyApiTest {

    @Autowired
    private lateinit var webApplicationContext: WebApplicationContext

    @Autowired
    private lateinit var crowdApiController: CrowdApiController

    private lateinit var mockMvc: MockMvc

    @BeforeEach
    fun setUp() {
        crowdApiController.clearForTests()
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .addFilters<DefaultMockMvcBuilder>(CorrelationIdFilter())
            .build()
    }

    @Test
    fun `V2 crowd API rejects exact GPS and non-consented uploads and serves privacy-safe suppressed tiles`() {
        // 1. Reject exact GPS field (FR-CROWD-002)
        mockMvc.perform(
            post("/api/v1/crowd/contributions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "sessionId": "gps-bad-1",
                      "contributorBucketHash": "c-1",
                      "coarseCellId": "h3-tashkent-01",
                      "timeBucket": "2026-12-22T10:00Z/PT1H",
                      "transport": "CELLULAR",
                      "deviceFamily": "Pixel 8",
                      "latitude": 41.299496,
                      "longitude": 69.240073,
                      "consentGranted": true
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("PRIVACY_POLICY_VIOLATION"))

        // 2. Reject non-consented upload (FR-CROWD-001)
        mockMvc.perform(
            post("/api/v1/crowd/contributions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "sessionId": "no-consent-1",
                      "contributorBucketHash": "c-1",
                      "coarseCellId": "h3-tashkent-01",
                      "timeBucket": "2026-12-22T10:00Z/PT1H",
                      "transport": "CELLULAR",
                      "deviceFamily": "Pixel 8",
                      "consentGranted": false
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("PRIVACY_POLICY_VIOLATION"))

        // 3. Submit 10 valid consented contributions across 5 contributors and 2 device families
        for (i in 1..10) {
            val device = if (i % 2 == 0) "Pixel 8" else "Galaxy S24"
            mockMvc.perform(
                post("/api/v1/crowd/contributions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "sessionId": "secret-session-$i",
                          "contributorBucketHash": "secret-contrib-${i % 5}",
                          "coarseCellId": "h3-tashkent-01",
                          "timeBucket": "2026-12-22T10:00Z/PT1H",
                          "transport": "CELLULAR",
                          "radioTechnology": "LTE",
                          "operatorCode": "UZ-OP-1",
                          "deviceFamily": "$device",
                          "downloadBps": 24000000,
                          "uploadBps": 9000000,
                          "latencyMs": 28.0,
                          "consentGranted": true
                        }
                        """.trimIndent()
                    )
            ).andExpect(status().isAccepted)
        }

        // 4. Query public tiles and verify zero leakage of session/contributor IDs (FR-CROWD-005)
        val body = mockMvc.perform(get("/api/v1/crowd/tiles"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.tiles.length()").value(1))
            .andExpect(jsonPath("$.tiles[0].coarseCellId").value("h3-tashkent-01"))
            .andExpect(jsonPath("$.tiles[0].sampleCountBand").value("10-24"))
            .andReturn()
            .response
            .contentAsString

        assertFalse(body.contains("secret-session-"))
        assertFalse(body.contains("secret-contrib-"))
    }
}
