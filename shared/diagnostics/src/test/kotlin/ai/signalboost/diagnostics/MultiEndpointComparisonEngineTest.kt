package ai.signalboost.diagnostics

import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiEndpointComparisonEngineTest {

    private fun measurement(
        id: String,
        endpointId: String,
        region: String = "uz-tashkent",
        protocol: String = "HTTPS",
        methodVersion: String = "perf-1.0.0",
        downloadBps: Long? = 25_000_000L,
        uploadBps: Long? = 10_000_000L,
        latencyMs: Double? = 30.0,
        status: MeasurementStatus = MeasurementStatus.COMPLETED,
        flags: Set<QualityFlag> = emptySet()
    ) = PerformanceMeasurement(
        measurementId = id,
        sessionId = "sess-multi",
        testMethodVersion = methodVersion,
        endpointId = endpointId,
        endpointRegion = region,
        protocol = protocol,
        startedAtIso = "2026-12-22T10:00:00Z",
        completedAtIso = "2026-12-22T10:00:05Z",
        downloadBps = downloadBps,
        uploadBps = uploadBps,
        latencyMs = latencyMs,
        status = status,
        qualityFlags = flags
    )

    @Test
    fun `returns INSUFFICIENT_ENDPOINTS when fewer than 2 distinct usable endpoints exist`() {
        val single = listOf(
            measurement("m1", "ep-uz-1"),
            measurement("m2", "ep-uz-1", downloadBps = 22_000_000L),
            measurement("m3", "ep-eu-1", status = MeasurementStatus.CANCELLED, flags = setOf(QualityFlag.CANCELLED))
        )

        val result = MultiEndpointComparisonEngine.compareMeasurements("sess-multi", single)
        assertEquals(MultiEndpointVerdict.INSUFFICIENT_ENDPOINTS, result.verdict)
        assertEquals(ConfidenceBand.LOW, result.confidence)
        assertEquals(1, result.endpoints.size)
    }

    @Test
    fun `detects REMOTE_PATH_OR_ENDPOINT_BIAS when endpoints diverge sharply`() {
        val divergent = listOf(
            measurement("m1", "ep-uz-1", region = "uz-tashkent", downloadBps = 32_000_000L, latencyMs = 22.0),
            measurement("m2", "ep-eu-1", region = "eu-central", downloadBps = 4_000_000L, latencyMs = 155.0)
        )

        val result = MultiEndpointComparisonEngine.compareMeasurements("sess-multi", divergent)
        assertEquals(MultiEndpointVerdict.REMOTE_PATH_OR_ENDPOINT_BIAS, result.verdict)
        assertEquals(ConfidenceBand.MEDIUM, result.confidence)
        assertEquals(8.0, result.downloadRatioMaxToMin!!, 1e-6)
        assertEquals(133.0, result.latencySpreadMs!!, 1e-6)
    }

    @Test
    fun `detects ACCESS_NETWORK_OR_LOCAL_BOTTLENECK when all independent endpoints are degraded`() {
        val allPoor = listOf(
            measurement("m1", "ep-uz-1", region = "uz-tashkent", downloadBps = 2_400_000L, latencyMs = 135.0),
            measurement("m2", "ep-eu-1", region = "eu-central", downloadBps = 2_100_000L, latencyMs = 150.0)
        )

        val result = MultiEndpointComparisonEngine.compareMeasurements("sess-multi", allPoor)
        assertEquals(MultiEndpointVerdict.ACCESS_NETWORK_OR_LOCAL_BOTTLENECK, result.verdict)
        assertNotNull(result.downloadRatioMaxToMin)
        assertTrue(result.downloadRatioMaxToMin!! < 2.0)
    }

    @Test
    fun `returns CONSISTENT_ACROSS_ENDPOINTS with HIGH confidence across 3 agreeing endpoints`() {
        val consistent = listOf(
            measurement("m1", "ep-uz-1", region = "uz-tashkent", downloadBps = 28_000_000L, latencyMs = 25.0),
            measurement("m2", "ep-kz-1", region = "kz-almaty", downloadBps = 25_000_000L, latencyMs = 38.0),
            measurement("m3", "ep-eu-1", region = "eu-central", downloadBps = 22_000_000L, latencyMs = 52.0)
        )

        val result = MultiEndpointComparisonEngine.compareMeasurements("sess-multi", consistent)
        assertEquals(MultiEndpointVerdict.CONSISTENT_ACROSS_ENDPOINTS, result.verdict)
        assertEquals(ConfidenceBand.HIGH, result.confidence)
        assertEquals(3, result.endpoints.size)
    }
}
