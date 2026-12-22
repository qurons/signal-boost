package ai.signalboost.consent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationPrivacyGuardTest {

    @Test
    fun `FR-CROWD-002 clean MVP telemetry payload without location fields is allowed`() {
        val payload = """
            {
              "clientSessionId": "sess-001",
              "platform": "ANDROID",
              "appVersion": "0.1.0",
              "osVersion": "15",
              "transport": "CELLULAR",
              "radioTechnology": "LTE",
              "metrics": [
                { "code": "LTE_RSRP_DBM", "numericValue": -95.0, "unit": "dBm" },
                { "code": "DOWNLOAD_BPS", "numericValue": 24500000.0, "unit": "bps" }
              ]
            }
        """.trimIndent()

        val result = LocationPrivacyGuard.inspectOutboundPayload(payload)
        assertTrue("Clean MVP payload should pass inspection", result.allowed)
        assertTrue(result.violations.isEmpty())
    }

    @Test
    fun `FR-CROWD-002 rejects exact GPS fields, routes, and hardware IDs at any nesting level`() {
        val payload = """
            {
              "sessionId": "sess-002",
              "exact_location": {
                "latitude": 41.299496,
                "longitude": 69.240073
              },
              "telemetry": {
                "route": ["a", "b"],
                "nested": [
                  { "bssid": "aa:bb:cc:dd:ee:ff", "imei": "123456789012345" }
                ]
              }
            }
        """.trimIndent()

        val result = LocationPrivacyGuard.inspectOutboundPayload(payload)
        assertFalse(result.allowed)
        val codes = result.violations.map { it.code }.toSet()
        assertTrue(PrivacyViolationCode.FORBIDDEN_LOCATION_FIELD in codes)
        assertTrue(PrivacyViolationCode.FORBIDDEN_ROUTE_FIELD in codes)
        assertTrue(PrivacyViolationCode.FORBIDDEN_HARDWARE_ID_FIELD in codes)
    }

    @Test
    fun `FR-CROWD-002 rejects exact GPS coordinates smuggled in free-text or geo URI values`() {
        val smuggledPair = """{"note": "User measured near 41.299496, 69.240073 today"}"""
        val smuggledGeoUri = """{"source": "geo:41.2995,69.2401"}"""

        val resPair = LocationPrivacyGuard.inspectOutboundPayload(smuggledPair)
        assertFalse(resPair.allowed)
        assertTrue(resPair.violations.any { it.code == PrivacyViolationCode.EXACT_COORDINATES_IN_VALUE })

        val resUri = LocationPrivacyGuard.inspectOutboundPayload(smuggledGeoUri)
        assertFalse(resUri.allowed)
        assertTrue(resUri.violations.any { it.code == PrivacyViolationCode.EXACT_COORDINATES_IN_VALUE })
    }

    @Test
    fun `FR-CROWD-001 and FR-CROWD-002 enforce opt-in consent and coarse spatial buckets for crowd uploads`() {
        val consent = ConsentStateMachine()
        val validCrowdPayload = """
            {
              "coarseCellId": "h3-tashkent-center",
              "timeBucket": "2026-12-22T10:00Z/PT1H",
              "transport": "CELLULAR",
              "downloadBps": 25000000
            }
        """.trimIndent()

        // Default OFF consent must block crowd upload
        val blockedDefault = LocationPrivacyGuard.inspectOutboundPayload(
            payloadJson = validCrowdPayload,
            consentState = consent,
            isCrowdUpload = true
        )
        assertFalse(blockedDefault.allowed)
        assertEquals(
            listOf(PrivacyViolationCode.CROWD_CONSENT_NOT_GRANTED),
            blockedDefault.violations.map { it.code }
        )

        // After explicit opt-in, coarse-bucket payload is allowed
        consent.update(ConsentPurpose.CROWD_TELEMETRY, true, "privacy-1.0.0", "2026-12-22T10:00:00Z")
        val allowedOptIn = LocationPrivacyGuard.inspectOutboundPayload(
            payloadJson = validCrowdPayload,
            consentState = consent,
            isCrowdUpload = true
        )
        assertTrue(allowedOptIn.allowed)

        // Overly fine geohash (>5 chars) or raw coordinates in coarseCellId must still be rejected
        val fineGeohashPayload = """{"coarseCellId": "geohash-tx3k8p9q"}"""
        val rejectedFine = LocationPrivacyGuard.inspectOutboundPayload(
            payloadJson = fineGeohashPayload,
            consentState = consent,
            isCrowdUpload = true
        )
        assertFalse(rejectedFine.allowed)
        assertTrue(rejectedFine.violations.any { it.code == PrivacyViolationCode.OVERLY_FINE_SPATIAL_BUCKET })
    }

    @Test
    fun `coarse spatial bucket validation accepts approved prefixes and rejects raw coordinates`() {
        assertTrue(LocationPrivacyGuard.isValidCoarseCellId("h3-tashkent-01"))
        assertTrue(LocationPrivacyGuard.isValidCoarseCellId("grid-uz-04"))
        assertTrue(LocationPrivacyGuard.isValidCoarseCellId("region-tashkent"))
        assertTrue(LocationPrivacyGuard.isValidCoarseCellId("geohash-tx3k8"))

        assertFalse(LocationPrivacyGuard.isValidCoarseCellId("41.299496,69.240073"))
        assertFalse(LocationPrivacyGuard.isValidCoarseCellId("geo:41.2995,69.2401"))
        assertFalse(LocationPrivacyGuard.isValidCoarseCellId("geohash-tx3k8p9"))
        assertFalse(LocationPrivacyGuard.isValidCoarseCellId("   "))
    }
}
