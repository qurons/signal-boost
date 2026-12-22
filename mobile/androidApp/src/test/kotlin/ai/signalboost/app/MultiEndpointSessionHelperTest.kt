package ai.signalboost.app

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.diagnostics.MultiEndpointVerdict
import ai.signalboost.domain.ComparisonOutcome
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.MethodComparability
import ai.signalboost.domain.RetestComparison
import ai.signalboost.domain.SessionStatus
import ai.signalboost.history.StoredSessionRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class MultiEndpointSessionHelperTest {

    private fun record(
        sessionId: String,
        transport: NetworkTransport,
        endpointId: String,
        downloadBps: Long,
        latencyMs: Double,
        baselineId: String? = null
    ): StoredSessionRecord {
        val session = DiagnosticSession(
            sessionId = sessionId,
            clientSessionId = sessionId,
            platform = Platform.ANDROID,
            appVersion = "0.1.0",
            osVersion = "15",
            capabilityProfileVersion = "android-v1",
            transport = transport,
            startedAtIso = "2026-12-22T10:00:00Z",
            status = SessionStatus.COMPLETED,
            measurements = listOf(
                PerformanceMeasurement(
                    measurementId = "m-$sessionId",
                    sessionId = sessionId,
                    endpointId = endpointId,
                    endpointRegion = "uz-tashkent",
                    startedAtIso = "2026-12-22T10:00:01Z",
                    completedAtIso = "2026-12-22T10:00:05Z",
                    downloadBps = downloadBps,
                    latencyMs = latencyMs,
                    status = MeasurementStatus.COMPLETED
                )
            )
        )
        val comparison = baselineId?.let {
            RetestComparison(
                comparisonId = "cmp-$sessionId",
                baselineSessionId = it,
                retestSessionId = sessionId,
                methodComparability = MethodComparability.PARTIALLY_COMPARABLE,
                differences = listOf("Endpoint changed"),
                outcome = ComparisonOutcome.UNCHANGED,
                createdAtIso = "2026-12-22T10:00:06Z"
            )
        }
        return StoredSessionRecord(session = session, comparison = comparison)
    }

    @Test
    fun `combines linked same-transport secondary endpoint retest to detect remote bias`() {
        val primary = record("s1", NetworkTransport.CELLULAR, "ep-uz-1", 30_000_000L, 24.0)
        val secondary = record("s2", NetworkTransport.CELLULAR, "ep-eu-1", 4_500_000L, 150.0, baselineId = "s1")

        val result = MultiEndpointSessionHelper.evaluate(secondary, listOf(primary, secondary))
        assertEquals(MultiEndpointVerdict.REMOTE_PATH_OR_ENDPOINT_BIAS, result.verdict)
        assertEquals(2, result.endpoints.size)
    }

    @Test
    fun `never mixes baseline measurements from a different transport`() {
        val wifiBaseline = record("w1", NetworkTransport.WIFI, "ep-uz-1", 80_000_000L, 15.0)
        val cellRetest = record("c2", NetworkTransport.CELLULAR, "ep-eu-1", 10_000_000L, 60.0, baselineId = "w1")

        val result = MultiEndpointSessionHelper.evaluate(cellRetest, listOf(wifiBaseline, cellRetest))
        assertEquals(MultiEndpointVerdict.INSUFFICIENT_ENDPOINTS, result.verdict)
        assertEquals(1, result.endpoints.size)
    }
}
