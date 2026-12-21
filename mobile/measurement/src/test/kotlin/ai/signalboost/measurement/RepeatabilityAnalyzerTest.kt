package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatabilityAnalyzerTest {

    private fun run(
        id: String,
        endpointId: String = "ep-uz-tashkent-01",
        region: String = "uz-central",
        downloadBps: Long? = null,
        uploadBps: Long? = null,
        latencyMs: Double? = null,
        jitterMs: Double? = null,
        dnsDurationMs: Double? = null,
        status: MeasurementStatus = MeasurementStatus.COMPLETED,
        flags: Set<QualityFlag> = setOf(QualityFlag.VALID)
    ): PerformanceMeasurement = PerformanceMeasurement(
        measurementId = id,
        sessionId = "sess-rep",
        testMethodVersion = "perf-1.0.0",
        endpointId = endpointId,
        endpointRegion = region,
        protocol = "HTTPS",
        startedAtIso = "2026-12-21T04:00:00Z",
        completedAtIso = "2026-12-21T04:00:08Z",
        downloadBps = downloadBps,
        uploadBps = uploadBps,
        latencyMs = latencyMs,
        latencySampleCount = if (latencyMs != null) 10 else 0,
        jitterMs = jitterMs,
        jitterMethod = if (jitterMs != null) "CONSECUTIVE_ABS_DIFF_MEAN" else null,
        dnsDurationMs = dnsDurationMs,
        dnsResolverPath = if (dnsDurationMs != null) "system-dns" else null,
        bytesDownloaded = downloadBps?.div(8) ?: 0L,
        bytesUploaded = uploadBps?.div(8) ?: 0L,
        status = status,
        qualityFlags = flags
    )

    @Test
    fun `computes median IQR min max and relative spread for K runs`() {
        // Download Mbps as bps: 20, 22, 18, 21, 19, 23, 20, 17, 24, 20  (x 1e6)
        val downloads = listOf(20, 22, 18, 21, 19, 23, 20, 17, 24, 20).map { it * 1_000_000L }
        val latencies = listOf(40.0, 42.0, 38.0, 41.0, 39.0, 45.0, 40.0, 37.0, 44.0, 40.0)

        val runs = downloads.indices.map { i ->
            run(
                id = "m-$i",
                downloadBps = downloads[i],
                uploadBps = 8_000_000L + (i * 100_000L),
                latencyMs = latencies[i],
                jitterMs = 8.0 + (i % 3),
                dnsDurationMs = 20.0 + i
            )
        }

        val summary = RepeatabilityAnalyzer.summarizeBatch(batchId = "REP-01", runs = runs)

        assertEquals("REP-01", summary.batchId)
        assertEquals("ep-uz-tashkent-01", summary.endpointId)
        assertEquals(10, summary.runCount)
        assertEquals(10, summary.completedOrPartialRuns)
        assertEquals("perf-1.0.0", summary.testMethodVersion)

        // Sorted downloads: 17,18,19,20,20,20,21,22,23,24 (Mbps)
        // median = (20+20)/2 = 20 Mbps; p25=19, p75=22 -> IQR=3; relative=3/20=0.15
        assertEquals(20_000_000.0, summary.downloadBps.median!!, 1e-6)
        assertEquals(3_000_000.0, summary.downloadBps.iqr!!, 1e-6)
        assertEquals(17_000_000.0, summary.downloadBps.min!!, 1e-6)
        assertEquals(24_000_000.0, summary.downloadBps.max!!, 1e-6)
        assertEquals(0.15, summary.downloadBps.relativeSpread!!, 1e-9)

        // Sorted latency: 37,38,39,40,40,40,41,42,44,45 -> median 40; p25=39; p75=42; IQR=3
        assertEquals(40.0, summary.latencyMs.median!!, 1e-6)
        assertEquals(3.0, summary.latencyMs.iqr!!, 1e-6)
        assertTrue(summary.anomalyFlags.isEmpty())

        val row = RepeatabilityAnalyzer.formatEvidenceRow(summary, dateUtc = "2026-12-21")
        assertTrue(row.contains("REP-01"))
        assertTrue(row.contains("20.00 / 3.00"))
        assertTrue(row.contains("perf-1.0.0"))
    }

    @Test
    fun `excludes null metrics and collects anomaly flags without inventing zeros`() {
        val runs = listOf(
            run(
                id = "ok",
                downloadBps = 15_000_000L,
                latencyMs = 50.0,
                status = MeasurementStatus.COMPLETED
            ),
            run(
                id = "partial",
                downloadBps = null,
                latencyMs = 55.0,
                status = MeasurementStatus.PARTIAL,
                flags = setOf(QualityFlag.PARTIAL, QualityFlag.TRANSPORT_CHANGED)
            ),
            run(
                id = "failed",
                downloadBps = null,
                latencyMs = null,
                status = MeasurementStatus.FAILED,
                flags = setOf(QualityFlag.ENDPOINT_UNHEALTHY)
            )
        )

        val summary = RepeatabilityAnalyzer.summarizeBatch("REP-EDGE", runs)
        assertEquals(1, summary.downloadBps.sampleCount)
        assertEquals(15_000_000.0, summary.downloadBps.median!!, 1e-6)
        // With one sample, p25 and p75 are both the only value → IQR = 0
        assertEquals(0.0, summary.downloadBps.iqr!!, 1e-9)
        assertEquals(2, summary.latencyMs.sampleCount)
        assertTrue(QualityFlag.TRANSPORT_CHANGED in summary.anomalyFlags)
        assertTrue(QualityFlag.ENDPOINT_UNHEALTHY in summary.anomalyFlags)
        assertFalse(QualityFlag.VALID in summary.anomalyFlags)
        assertEquals(2, summary.completedOrPartialRuns)
        assertEquals(1, summary.statusHistogram[MeasurementStatus.FAILED])
    }

    @Test
    fun `compares primary vs secondary endpoint batches for bias isolation`() {
        val primaryRuns = List(5) { i ->
            run(
                id = "p-$i",
                downloadBps = 20_000_000L + i * 200_000L,
                latencyMs = 40.0 + i,
                jitterMs = 10.0,
                dnsDurationMs = 22.0
            )
        }
        val secondaryRuns = List(5) { i ->
            run(
                id = "s-$i",
                endpointId = "ep-eu-frankfurt-01",
                region = "eu-central",
                downloadBps = 12_000_000L + i * 150_000L,
                latencyMs = 70.0 + i,
                jitterMs = 14.0,
                dnsDurationMs = 28.0
            )
        }

        val primary = RepeatabilityAnalyzer.summarizeBatch("REP-01", primaryRuns)
        val secondary = RepeatabilityAnalyzer.summarizeBatch("REP-02", secondaryRuns)
        val bias = RepeatabilityAnalyzer.compareEndpoints(primary, secondary)

        assertTrue(bias.sameMethodVersion)
        assertTrue(bias.distinctEndpoints)
        assertNotNull(bias.downloadMedianDeltaBps)
        assertTrue(bias.downloadMedianDeltaBps!! > 0.0) // primary faster
        assertTrue(bias.latencyMedianDeltaMs!! < 0.0) // primary lower RTT

        val relativeDl = RepeatabilityAnalyzer.relativeMedianDelta(
            primary.downloadBps.median,
            secondary.downloadBps.median
        )
        assertNotNull(relativeDl)
        assertTrue(relativeDl!! > 0.2)
    }

    @Test
    fun `latency distribution reports percentiles without fabricating empty samples`() {
        val empty = LatencyDistribution.fromSamples(emptyList(), timeoutCount = 3)
        assertEquals(0, empty.sampleCount)
        assertEquals(3, empty.timeoutCount)
        assertNull(empty.medianMs)

        // Sorted: 10,20,30,40,50,60,70,80,90,100
        val samples = listOf(100.0, 10.0, 50.0, 30.0, 70.0, 20.0, 90.0, 40.0, 80.0, 60.0)
        val dist = LatencyDistribution.fromSamples(samples, timeoutCount = 1)
        assertEquals(10, dist.sampleCount)
        assertEquals(1, dist.timeoutCount)
        assertEquals(10.0, dist.minMs!!, 1e-9)
        assertEquals(55.0, dist.medianMs!!, 1e-9) // (50+60)/2
        assertEquals(90.0, dist.p90Ms!!, 1e-9) // ceil(0.9*10)=9 -> index 8 -> 90
        assertEquals(100.0, dist.p95Ms!!, 1e-9) // ceil(0.95*10)=10 -> 100
        assertEquals(100.0, dist.maxMs!!, 1e-9)
    }
}
