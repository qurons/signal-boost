package ai.signalboost.backend

import ai.signalboost.backend.api.CreateSessionApiRequest
import ai.signalboost.backend.api.MetricApiInput
import ai.signalboost.backend.api.SubmitMeasurementApiRequest
import ai.signalboost.backend.api.SubmitSnapshotApiRequest
import ai.signalboost.backend.crowd.CrowdAggregationEngine
import ai.signalboost.backend.crowd.CrowdContribution
import ai.signalboost.backend.crowd.CrowdPayloadPrivacyValidator
import ai.signalboost.backend.crowd.CrowdSuppressionPolicy
import ai.signalboost.consent.PrivacyViolationCode
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.Platform
import ai.signalboost.contracts.RadioTechnology
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CrowdPayloadPrivacyTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun `FR-CROWD-002 MVP session, snapshot, and measurement API payloads contain zero exact location fields`() {
        val validator = CrowdPayloadPrivacyValidator(crowdUploadEnabled = false)
        assertFalse(validator.isCrowdUploadEnabled(), "Crowd upload must remain OFF by default (ADR-005)")

        val createSessionPayload = json.encodeToString(
            CreateSessionApiRequest(
                clientSessionId = "client-sess-1",
                platform = Platform.ANDROID,
                appVersion = "0.1.0",
                osVersion = "15",
                deviceFamily = "Pixel 8",
                transport = NetworkTransport.CELLULAR,
                radioTechnology = RadioTechnology.LTE,
                startedAt = "2026-12-22T10:00:00Z",
                capabilityProfileVersion = "cap-1.0.0"
            )
        )
        val snapshotPayload = json.encodeToString(
            SubmitSnapshotApiRequest(
                snapshotId = "snap-1",
                capturedAt = "2026-12-22T10:00:01Z",
                transport = NetworkTransport.CELLULAR,
                radioTechnology = RadioTechnology.LTE,
                internetValidated = true,
                captivePortalDetected = false,
                capabilityProfileVersion = "cap-1.0.0",
                metrics = listOf(
                    MetricApiInput(
                        metricId = "m-1",
                        code = "LTE_RSRP_DBM",
                        rawValue = "-92",
                        numericValue = -92.0,
                        unit = "dBm",
                        source = "android.telephony.CellSignalStrengthLte",
                        collectedAt = "2026-12-22T10:00:01Z",
                        availability = AvailabilityStatus.AVAILABLE
                    )
                )
            )
        )
        val measurementPayload = json.encodeToString(
            SubmitMeasurementApiRequest(
                measurementId = "meas-1",
                endpointId = "ep-uz-1",
                endpointRegion = "uz-tashkent",
                startedAt = "2026-12-22T10:00:02Z",
                completedAt = "2026-12-22T10:00:08Z",
                downloadBps = 28_000_000L,
                uploadBps = 12_000_000L,
                latencyMs = 24.5,
                status = MeasurementStatus.COMPLETED
            )
        )

        assertTrue(validator.validateMvpTelemetryPayload(createSessionPayload).allowed)
        assertTrue(validator.validateMvpTelemetryPayload(snapshotPayload).allowed)
        assertTrue(validator.validateMvpTelemetryPayload(measurementPayload).allowed)
    }

    @Test
    fun `FR-CROWD-001 and FR-CROWD-002 validator enforces feature flag, consent, and exact location rejection`() {
        val validCrowdJson = """
            {
              "coarseCellId": "h3-tashkent-01",
              "timeBucket": "2026-12-22T10:00Z/PT1H",
              "transport": "CELLULAR",
              "downloadBps": 20000000
            }
        """.trimIndent()

        // 1. Default OFF feature flag blocks crowd upload even with consent
        val disabledValidator = CrowdPayloadPrivacyValidator(crowdUploadEnabled = false)
        val disabledResult = disabledValidator.validateCrowdUploadPayload(validCrowdJson, consentGranted = true)
        assertFalse(disabledResult.accepted)
        assertEquals("CROWD_UPLOAD_DISABLED_BY_POLICY", disabledResult.rejectionReason)

        // 2. When V2 flag enabled, non-consented upload is rejected
        val enabledValidator = CrowdPayloadPrivacyValidator(crowdUploadEnabled = true)
        val noConsentResult = enabledValidator.validateCrowdUploadPayload(validCrowdJson, consentGranted = false)
        assertFalse(noConsentResult.accepted)
        assertTrue(noConsentResult.violations.any { it.code == PrivacyViolationCode.CROWD_CONSENT_NOT_GRANTED })

        // 3. When V2 flag enabled + consented, exact GPS payload is rejected
        val gpsCrowdJson = """
            {
              "coarseCellId": "h3-tashkent-01",
              "latitude": 41.299496,
              "longitude": 69.240073,
              "transport": "CELLULAR"
            }
        """.trimIndent()
        val gpsResult = enabledValidator.validateCrowdUploadPayload(gpsCrowdJson, consentGranted = true)
        assertFalse(gpsResult.accepted)
        assertTrue(gpsResult.violations.any { it.code == PrivacyViolationCode.FORBIDDEN_LOCATION_FIELD })

        // 4. Clean consented coarse-bucket payload is accepted
        val okResult = enabledValidator.validateCrowdUploadPayload(validCrowdJson, consentGranted = true)
        assertTrue(okResult.accepted)
        assertTrue(okResult.violations.isEmpty())
    }

    @Test
    fun `FR-CROWD-002 CrowdAggregationEngine drops contributions smuggling exact GPS into coarseCellId`() {
        val engine = CrowdAggregationEngine(
            CrowdSuppressionPolicy(
                minDistinctContributors = 5,
                minIndependentSessions = 10,
                maxSingleContributorShare = 0.40,
                minDistinctDeviceFamilies = 2
            )
        )

        val smuggled = (1..12).map { idx ->
            CrowdContribution(
                sessionId = "gps-smuggle-$idx",
                contributorBucketHash = "contrib-${idx % 6}",
                coarseCellId = "41.299496,69.240073",
                timeBucket = "2026-12-22T10:00Z/PT1H",
                transport = NetworkTransport.CELLULAR,
                radioTechnology = RadioTechnology.LTE,
                operatorCode = "UZ-OP-1",
                deviceFamily = if (idx % 2 == 0) "Pixel 8" else "Galaxy S24",
                downloadBps = 20_000_000L,
                consentGranted = true
            )
        }

        val result = engine.aggregate(smuggled)
        assertTrue(result.publicTiles.isEmpty())
        assertEquals(12, result.rejectedInvalidLocationCount)
    }
}
