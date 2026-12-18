package ai.signalboost.diagnostics

import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.domain.ComparisonOutcome
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.MethodComparability
import ai.signalboost.domain.SessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetestComparisonEngineTest {

    private fun session(
        id: String,
        transport: NetworkTransport,
        endpoint: String,
        downloadBps: Long,
        latencyMs: Double
    ) = DiagnosticSession(
        sessionId = id,
        clientSessionId = id,
        platform = Platform.ANDROID,
        appVersion = "1.0.0",
        osVersion = "36",
        capabilityProfileVersion = "android-v1",
        transport = transport,
        startedAtIso = "2026-12-18T10:00:00Z",
        status = SessionStatus.COMPLETED,
        measurements = listOf(
            PerformanceMeasurement(
                measurementId = "m-$id",
                sessionId = id,
                endpointId = endpoint,
                endpointRegion = "eu-central",
                startedAtIso = "2026-12-18T10:00:01Z",
                completedAtIso = "2026-12-18T10:00:05Z",
                downloadBps = downloadBps,
                latencyMs = latencyMs,
                status = MeasurementStatus.COMPLETED
            )
        )
    )

    @Test
    fun `comparable retest with speed gain yields IMPROVED`() {
        val base = session("s1", NetworkTransport.WIFI, "ep-1", 4_000_000L, 120.0)
        val retest = session("s2", NetworkTransport.WIFI, "ep-1", 12_000_000L, 45.0)

        val cmp = RetestComparisonEngine.compare(base, retest, ActionCode.MOVE_CLOSER_TO_ROUTER)
        assertEquals(MethodComparability.COMPARABLE, cmp.methodComparability)
        assertEquals(ComparisonOutcome.IMPROVED, cmp.outcome)
        assertTrue(cmp.differences.isEmpty())
    }

    @Test
    fun `changing transport marks NOT_COMPARABLE and INCONCLUSIVE`() {
        val base = session("s1", NetworkTransport.CELLULAR, "ep-1", 4_000_000L, 120.0)
        val retest = session("s2", NetworkTransport.WIFI, "ep-1", 40_000_000L, 20.0)

        val cmp = RetestComparisonEngine.compare(base, retest)
        assertEquals(MethodComparability.NOT_COMPARABLE, cmp.methodComparability)
        assertEquals(ComparisonOutcome.INCONCLUSIVE, cmp.outcome)
        assertTrue(cmp.differences.any { it.contains("Transport changed") })
    }
}
