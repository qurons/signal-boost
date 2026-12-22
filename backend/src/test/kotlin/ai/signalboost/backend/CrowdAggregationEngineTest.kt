package ai.signalboost.backend

import ai.signalboost.backend.crowd.CrowdAggregationEngine
import ai.signalboost.backend.crowd.CrowdContribution
import ai.signalboost.backend.crowd.CrowdSuppressionPolicy
import ai.signalboost.backend.crowd.SuppressionReason
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.RadioTechnology
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CrowdAggregationEngineTest {

    private val engine = CrowdAggregationEngine(
        CrowdSuppressionPolicy(
            minDistinctContributors = 5,
            minIndependentSessions = 10,
            maxSingleContributorShare = 0.40,
            minDistinctDeviceFamilies = 2
        )
    )

    private fun contribution(
        sessionId: String,
        contributor: String,
        cellId: String = "h3-tashkent-01",
        deviceFamily: String = "Pixel 8",
        downloadBps: Long = 20_000_000L,
        uploadBps: Long = 8_000_000L,
        latencyMs: Double = 35.0,
        consentGranted: Boolean = true
    ) = CrowdContribution(
        sessionId = sessionId,
        contributorBucketHash = contributor,
        coarseCellId = cellId,
        timeBucket = "2026-12-22T10:00Z/PT1H",
        transport = NetworkTransport.CELLULAR,
        radioTechnology = RadioTechnology.LTE,
        operatorCode = "UZ-OP-1",
        deviceFamily = deviceFamily,
        downloadBps = downloadBps,
        uploadBps = uploadBps,
        latencyMs = latencyMs,
        methodVersion = "perf-1.0.0",
        consentGranted = consentGranted
    )

    @Test
    fun `FR-CROWD-003 suppresses cohorts below session, contributor, diversity, or dominance thresholds`() {
        // 1. Cohort below minIndependentSessions (9 < 10)
        val smallCohort = (1..9).map { idx ->
            contribution(
                sessionId = "small-$idx",
                contributor = "contrib-${idx % 5}",
                cellId = "cell-small",
                deviceFamily = if (idx % 2 == 0) "Pixel 8" else "Galaxy S24"
            )
        }

        // 2. Cohort with 10 sessions but only 4 distinct contributors (< 5)
        val lowContributorCohort = (1..10).map { idx ->
            contribution(
                sessionId = "low-c-$idx",
                contributor = "contrib-${idx % 4}",
                cellId = "cell-low-contrib",
                deviceFamily = if (idx % 2 == 0) "Pixel 8" else "Galaxy S24"
            )
        }

        // 3. Cohort dominated by a single contributor (5 of 10 sessions = 50% > 40%)
        val dominatedCohort = (1..10).map { idx ->
            val contrib = if (idx <= 5) "whale-1" else "other-$idx"
            contribution(
                sessionId = "dom-$idx",
                contributor = contrib,
                cellId = "cell-dominated",
                deviceFamily = if (idx % 2 == 0) "Pixel 8" else "Galaxy S24"
            )
        }

        // 4. Cohort with single device family (< 2)
        val monoDeviceCohort = (1..10).map { idx ->
            contribution(
                sessionId = "mono-$idx",
                contributor = "contrib-${idx % 5}",
                cellId = "cell-mono-device",
                deviceFamily = "Pixel 8"
            )
        }

        val result = engine.aggregate(
            smallCohort + lowContributorCohort + dominatedCohort + monoDeviceCohort
        )

        assertTrue(result.publicTiles.isEmpty(), "All unsafe cohorts must be suppressed")
        assertEquals(4, result.suppressedCohortCount)
        assertEquals(1, result.suppressionReasons[SuppressionReason.INSUFFICIENT_SESSIONS])
        assertEquals(1, result.suppressionReasons[SuppressionReason.INSUFFICIENT_CONTRIBUTORS])
        assertEquals(1, result.suppressionReasons[SuppressionReason.SINGLE_CONTRIBUTOR_DOMINANCE])
        assertEquals(1, result.suppressionReasons[SuppressionReason.INSUFFICIENT_DEVICE_DIVERSITY])
    }

    @Test
    fun `FR-CROWD-001 and FR-CROWD-005 drop non-consented rows and never expose session or contributor IDs in public tiles`() {
        val validCohort = (1..12).map { idx ->
            contribution(
                sessionId = "secret-session-uuid-$idx",
                contributor = "secret-contributor-hash-${idx % 6}",
                cellId = "h3-tashkent-center",
                deviceFamily = if (idx % 2 == 0) "Pixel 8" else "Redmi Note 13",
                downloadBps = (10_000_000L + idx * 1_000_000L),
                uploadBps = 5_000_000L,
                latencyMs = 20.0 + idx,
                consentGranted = true
            )
        }
        // Duplicate sessionId upload should not inflate count; non-consented upload must be dropped
        val duplicateSession = validCohort.first()
        val nonConsented = (1..3).map { idx ->
            contribution(
                sessionId = "no-consent-$idx",
                contributor = "no-consent-c-$idx",
                cellId = "h3-tashkent-center",
                consentGranted = false
            )
        }

        val result = engine.aggregate(validCohort + duplicateSession + nonConsented)

        assertEquals(3, result.rejectedNonConsentedCount)
        assertEquals(0, result.suppressedCohortCount)
        assertEquals(1, result.publicTiles.size)

        val tile = result.publicTiles.single()
        assertEquals("h3-tashkent-center", tile.coarseCellId)
        assertEquals("10-24", tile.sampleCountBand)
        assertEquals(ConfidenceBand.LOW, tile.confidenceBand)
        assertEquals(16.5, tile.medianDownloadMbps!!, 1e-6)
        assertEquals(26.5, tile.medianLatencyMs!!, 1e-6)

        val serialized = Json.encodeToString(tile)
        assertFalse(serialized.contains("secret-session-uuid"))
        assertFalse(serialized.contains("secret-contributor-hash"))
        assertFalse(serialized.contains("Pixel 8"))
    }
}
