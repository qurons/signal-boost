package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceMeasurementEngineTest {

    private val primaryEndpoint = MeasurementEndpoint(
        endpointId = "ep-uz-tashkent-01",
        region = "uz-central",
        protocol = "HTTPS",
        baseUrl = "https://perf-uz-1.signalboost.ai",
        healthy = true
    )

    private class FakeNetworkProbeTransport(
        private val dnsResult: DnsProbeResult = DnsProbeResult(
            success = true,
            durationMs = 24.5,
            resolverPath = "system-dns"
        ),
        private val rttResults: List<RttSampleResult> = emptyList(),
        private val healthResult: Boolean = true,
        private val downloadHandler: suspend (MeasurementEndpoint, Long, Long, (Float) -> Unit) -> TransferResult =
            { _, target, _, onProgress ->
                onProgress(1f)
                TransferResult(success = true, bytesTransferred = target, durationMs = 2_000L)
            },
        private val uploadHandler: suspend (MeasurementEndpoint, Long, Long, (Float) -> Unit) -> TransferResult =
            { _, target, _, onProgress ->
                onProgress(1f)
                TransferResult(success = true, bytesTransferred = target, durationMs = 1_000L)
            }
    ) : NetworkProbeTransport {
        private val rttCallIndex = AtomicInteger(0)
        var dnsCallCount: Int = 0
            private set
        var healthCallCount: Int = 0
            private set

        override suspend fun probeEndpointHealth(
            endpoint: MeasurementEndpoint,
            timeoutMs: Long
        ): Boolean {
            healthCallCount++
            return healthResult
        }

        override suspend fun measureDnsMillis(host: String): DnsProbeResult {
            dnsCallCount++
            return dnsResult
        }

        override suspend fun measureRttMillis(
            endpoint: MeasurementEndpoint,
            timeoutMs: Long
        ): RttSampleResult {
            val idx = rttCallIndex.getAndIncrement()
            return rttResults.getOrElse(idx) {
                RttSampleResult(success = false, errorMessage = "No sample configured")
            }
        }

        override suspend fun measureDownload(
            endpoint: MeasurementEndpoint,
            targetBytes: Long,
            warmUpMs: Long,
            onProgress: (Float) -> Unit
        ): TransferResult = downloadHandler(endpoint, targetBytes, warmUpMs, onProgress)

        override suspend fun measureUpload(
            endpoint: MeasurementEndpoint,
            targetBytes: Long,
            warmUpMs: Long,
            onProgress: (Float) -> Unit
        ): TransferResult = uploadHandler(endpoint, targetBytes, warmUpMs, onProgress)
    }

    @Test
    fun `computes goodput math, median RTT, consecutive diff jitter, and DNS timing`() = runBlocking {
        // Chronological RTT samples: [20, 30, 25, 35, 20]
        // Sorted: [20, 20, 25, 30, 35] -> median = 25.0 ms
        // Consecutive abs diffs: |30-20|=10, |25-30|=5, |35-25|=10, |20-35|=15 -> mean = 40 / 4 = 10.0 ms
        val rttSamples = listOf(20.0, 30.0, 25.0, 35.0, 20.0)
        val transport = FakeNetworkProbeTransport(
            dnsResult = DnsProbeResult(success = true, durationMs = 18.25, resolverPath = "system-dns"),
            rttResults = rttSamples.map { RttSampleResult(success = true, rttMs = it) },
            // 5,000,000 bytes in 2.0 s => floor(5_000_000 * 8.0 / 2.0) = 20_000_000 bps
            downloadHandler = { _, target, _, onProgress ->
                onProgress(0.5f)
                onProgress(1.0f)
                TransferResult(success = true, bytesTransferred = target, durationMs = 2_000L)
            },
            // 2,000,000 bytes in 1.6 s => floor(2_000_000 * 8.0 / 1.6) = 10_000_000 bps
            uploadHandler = { _, target, _, onProgress ->
                onProgress(1.0f)
                TransferResult(success = true, bytesTransferred = target, durationMs = 1_600L)
            }
        )

        val timestamps = ArrayDeque(
            listOf(
                Instant.parse("2026-06-01T10:00:00Z"),
                Instant.parse("2026-06-01T10:00:05Z")
            )
        )
        val engine = PerformanceMeasurementEngine(
            transport = transport,
            activeTransportProvider = ActiveTransportProvider { NetworkTransport.WIFI },
            clock = { timestamps.removeFirst() },
            idGenerator = { "meas-001" }
        )

        val config = MeasurementConfig(
            downloadPayloadBytes = 5_000_000L,
            uploadPayloadBytes = 2_000_000L,
            rttSampleCount = 5,
            rttTimeoutMs = 2_000L,
            dnsProbeHost = "probe.signalboost.ai",
            maxDurationMs = 20_000L,
            warmUpMs = 0L,
            rttInterProbeDelayMs = 0L
        )

        val result = engine.runMeasurement(
            sessionId = "sess-001",
            endpoint = primaryEndpoint,
            config = config
        )

        assertEquals("meas-001", result.measurementId)
        assertEquals("sess-001", result.sessionId)
        assertEquals("perf-1.0.0", result.testMethodVersion)
        assertEquals(primaryEndpoint.endpointId, result.endpointId)
        assertEquals(primaryEndpoint.region, result.endpointRegion)
        assertEquals("HTTPS", result.protocol)
        assertEquals("2026-06-01T10:00:00Z", result.startedAtIso)
        assertEquals("2026-06-01T10:00:05Z", result.completedAtIso)

        assertEquals(20_000_000L, result.downloadBps)
        assertEquals(10_000_000L, result.uploadBps)
        assertEquals(5_000_000L, result.bytesDownloaded)
        assertEquals(2_000_000L, result.bytesUploaded)

        assertEquals(25.0, result.latencyMs!!, 1e-6)
        assertEquals(5, result.latencySampleCount)
        assertEquals(10.0, result.jitterMs!!, 1e-6)
        assertEquals("CONSECUTIVE_ABS_DIFF_MEAN", result.jitterMethod)

        assertEquals(18.25, result.dnsDurationMs!!, 1e-6)
        assertEquals("system-dns", result.dnsResolverPath)
        assertNull(result.packetLossRatio)
        assertNull(result.packetLossMethod)

        assertEquals(MeasurementStatus.COMPLETED, result.status)
        assertTrue(QualityFlag.VALID in result.qualityFlags)
        assertFalse(QualityFlag.LOW_SAMPLE_COUNT in result.qualityFlags)
    }

    @Test
    fun `marks LOW_SAMPLE_COUNT when fewer than 5 RTT samples succeed`() = runBlocking {
        // Even sample count [12, 22, 16, 20] -> sorted [12, 16, 20, 22] -> median = 18.0
        // Consecutive diffs: |22-12|=10, |16-22|=6, |20-16|=4 -> mean = 20 / 3 = 6.666666...
        val transport = FakeNetworkProbeTransport(
            rttResults = listOf(
                RttSampleResult(success = true, rttMs = 12.0),
                RttSampleResult(success = true, rttMs = 22.0),
                RttSampleResult(success = true, rttMs = 16.0),
                RttSampleResult(success = true, rttMs = 20.0),
                RttSampleResult(success = false, errorMessage = "connection reset")
            )
        )
        val engine = PerformanceMeasurementEngine(
            transport = transport,
            activeTransportProvider = ActiveTransportProvider { NetworkTransport.CELLULAR }
        )

        val result = engine.runMeasurement(
            sessionId = "sess-low-samples",
            endpoint = primaryEndpoint,
            config = MeasurementConfig(rttSampleCount = 5, warmUpMs = 0L, rttInterProbeDelayMs = 0L)
        )

        assertEquals(4, result.latencySampleCount)
        assertEquals(18.0, result.latencyMs!!, 1e-6)
        assertEquals(20.0 / 3.0, result.jitterMs!!, 1e-6)
        assertTrue(QualityFlag.LOW_SAMPLE_COUNT in result.qualityFlags)
        assertFalse(QualityFlag.VALID in result.qualityFlags)
    }

    @Test
    fun `transport handover WIFI to CELLULAR sets TRANSPORT_CHANGED and PARTIAL`() = runBlocking {
        var currentTransport = NetworkTransport.WIFI
        val transport = FakeNetworkProbeTransport(
            rttResults = List(5) { RttSampleResult(success = true, rttMs = 30.0) },
            downloadHandler = { _, target, _, _ ->
                // Simulate mid-test handover from Wi-Fi to Cellular
                currentTransport = NetworkTransport.CELLULAR
                TransferResult(success = true, bytesTransferred = target, durationMs = 1_000L)
            },
            uploadHandler = { _, target, _, _ ->
                TransferResult(success = true, bytesTransferred = target, durationMs = 1_000L)
            }
        )

        val engine = PerformanceMeasurementEngine(
            transport = transport,
            activeTransportProvider = ActiveTransportProvider { currentTransport }
        )

        val result = engine.runMeasurement(
            sessionId = "sess-handover",
            endpoint = primaryEndpoint,
            config = MeasurementConfig(rttSampleCount = 5, warmUpMs = 0L, rttInterProbeDelayMs = 0L)
        )

        assertEquals(MeasurementStatus.PARTIAL, result.status)
        assertTrue(QualityFlag.TRANSPORT_CHANGED in result.qualityFlags)
        assertFalse(QualityFlag.VALID in result.qualityFlags)
    }

    @Test
    fun `endpoint failure sets ENDPOINT_UNHEALTHY and FAILED without substituting zero metrics`() = runBlocking {
        val failingTransport = FakeNetworkProbeTransport(
            dnsResult = DnsProbeResult(success = true, durationMs = 15.0, resolverPath = "system-dns"),
            rttResults = List(5) { RttSampleResult(success = false, errorMessage = "HTTP 503") },
            downloadHandler = { _, _, _, _ ->
                TransferResult(success = false, bytesTransferred = 0L, durationMs = 0L, errorMessage = "HTTP 503")
            },
            uploadHandler = { _, _, _, _ ->
                TransferResult(success = false, bytesTransferred = 0L, durationMs = 0L, errorMessage = "HTTP 503")
            }
        )

        val engine = PerformanceMeasurementEngine(
            transport = failingTransport,
            activeTransportProvider = ActiveTransportProvider { NetworkTransport.WIFI }
        )

        val result = engine.runMeasurement(
            sessionId = "sess-fail-probes",
            endpoint = primaryEndpoint,
            config = MeasurementConfig(rttSampleCount = 5, warmUpMs = 0L, rttInterProbeDelayMs = 0L)
        )

        assertEquals(MeasurementStatus.FAILED, result.status)
        assertTrue(QualityFlag.ENDPOINT_UNHEALTHY in result.qualityFlags)
        assertNull(result.downloadBps)
        assertNull(result.uploadBps)
        assertNull(result.latencyMs)
        assertNull(result.jitterMs)
        assertNull(result.jitterMethod)

        // Also verify pre-flagged unhealthy endpoint fails fast without probing
        val unhealthyEndpoint = primaryEndpoint.copy(healthy = false)
        val fastFailTransport = FakeNetworkProbeTransport()
        val fastFailEngine = PerformanceMeasurementEngine(transport = fastFailTransport)
        val fastFailResult = fastFailEngine.runMeasurement(
            sessionId = "sess-unhealthy-ep",
            endpoint = unhealthyEndpoint
        )

        assertEquals(MeasurementStatus.FAILED, fastFailResult.status)
        assertTrue(QualityFlag.ENDPOINT_UNHEALTHY in fastFailResult.qualityFlags)
        assertEquals(0, fastFailTransport.dnsCallCount)
    }

    @Test
    fun `cancellation during measurement produces CANCELLED status and CANCELLED flag`() = runBlocking {
        val startedDownload = CompletableDeferred<Unit>()
        val cancellingTransport = FakeNetworkProbeTransport(
            rttResults = List(5) { RttSampleResult(success = true, rttMs = 22.0) },
            downloadHandler = { _, _, _, _ ->
                startedDownload.complete(Unit)
                // Cooperative suspension point until cancelled
                delay(10_000L)
                TransferResult(success = true, bytesTransferred = 1_000L, durationMs = 100L)
            }
        )

        val engine = PerformanceMeasurementEngine(
            transport = cancellingTransport,
            activeTransportProvider = ActiveTransportProvider { NetworkTransport.WIFI }
        )

        var capturedResult: PerformanceMeasurement? = null
        val job = launch {
            capturedResult = engine.runMeasurement(
                sessionId = "sess-cancel",
                endpoint = primaryEndpoint,
                config = MeasurementConfig(rttSampleCount = 5, warmUpMs = 0L, rttInterProbeDelayMs = 0L)
            )
        }

        startedDownload.await()
        job.cancelAndJoin()

        assertNotNull(capturedResult)
        assertEquals(MeasurementStatus.CANCELLED, capturedResult!!.status)
        assertTrue(QualityFlag.CANCELLED in capturedResult!!.qualityFlags)
        assertFalse(QualityFlag.VALID in capturedResult!!.qualityFlags)
        // Partial RTT metrics captured before cancel remain honest
        assertEquals(5, capturedResult!!.latencySampleCount)
        assertNull(capturedResult!!.downloadBps)

        // Also verify direct CancellationException thrown by transport
        val directCancelTransport = FakeNetworkProbeTransport(
            rttResults = List(5) { RttSampleResult(success = true, rttMs = 25.0) },
            downloadHandler = { _, _, _, _ -> throw CancellationException("User tapped cancel") }
        )
        val directCancelResult = PerformanceMeasurementEngine(transport = directCancelTransport)
            .runMeasurement(
                sessionId = "sess-cancel-direct",
                endpoint = primaryEndpoint,
                config = MeasurementConfig(rttSampleCount = 5, warmUpMs = 0L, rttInterProbeDelayMs = 0L)
            )
        assertEquals(MeasurementStatus.CANCELLED, directCancelResult.status)
        assertTrue(QualityFlag.CANCELLED in directCancelResult.qualityFlags)
    }

    @Test
    fun `pre-test data usage estimate is positive and matches configured payload bounds`() {
        val defaultConfig = MeasurementConfig.DEFAULT
        val defaultRange = defaultConfig.estimateDataUsageRangeMb()

        val expectedPayloadMb = (defaultConfig.downloadPayloadBytes + defaultConfig.uploadPayloadBytes) / 1_000_000.0
        assertTrue("min estimate must be positive", defaultRange.start > 0.0)
        assertTrue("max estimate must exceed min estimate", defaultRange.endInclusive > defaultRange.start)
        assertTrue("min estimate must cover configured payload", defaultRange.start >= expectedPayloadMb)
        assertTrue(
            "max estimate must remain bounded near payload + overhead",
            defaultRange.endInclusive <= expectedPayloadMb * 1.25 + 0.1
        )

        val customConfig = MeasurementConfig(
            downloadPayloadBytes = 10_000_000L,
            uploadPayloadBytes = 4_000_000L,
            rttSampleCount = 8
        )
        val customRange = customConfig.estimateDataUsageRangeMb()
        assertTrue(customRange.start >= 14.0)
        assertTrue(customRange.endInclusive > customRange.start)
        assertTrue(customRange.start > defaultRange.start)

        val plan = MeasurementPlan(endpoint = primaryEndpoint, config = customConfig)
        assertEquals(customRange, plan.estimatedDataUsageMb)
    }

    @Test
    fun `pre-test health probe failure sets ENDPOINT_UNHEALTHY without further probing`() = runBlocking {
        val transport = FakeNetworkProbeTransport(
            healthResult = false,
            rttResults = List(5) { RttSampleResult(success = true, rttMs = 20.0) }
        )
        val engine = PerformanceMeasurementEngine(transport = transport)

        val result = engine.runMeasurement(
            sessionId = "sess-health-fail",
            endpoint = primaryEndpoint,
            config = MeasurementConfig(rttSampleCount = 5, warmUpMs = 0L, rttInterProbeDelayMs = 0L)
        )

        assertEquals(MeasurementStatus.FAILED, result.status)
        assertTrue(QualityFlag.ENDPOINT_UNHEALTHY in result.qualityFlags)
        assertEquals(1, transport.healthCallCount)
        assertEquals(0, transport.dnsCallCount)
        assertNull(result.downloadBps)
        assertNull(result.latencyMs)
    }

    @Test
    fun `steady-state goodput excludes warm-up bytes while total bytes remain disclosed`() = runBlocking {
        val transport = FakeNetworkProbeTransport(
            rttResults = List(5) { RttSampleResult(success = true, rttMs = 25.0) },
            downloadHandler = { _, target, warmUpMs, onProgress ->
                assertTrue(warmUpMs > 0L)
                onProgress(1f)
                // Full transfer: 5_000_000 bytes / 3_000 ms; steady-state after warm-up: 4_000_000 / 2_000 ms
                TransferResult(
                    success = true,
                    bytesTransferred = target,
                    durationMs = 3_000L,
                    steadyStateBytes = 4_000_000L,
                    steadyStateDurationMs = 2_000L
                )
            },
            uploadHandler = { _, target, warmUpMs, onProgress ->
                assertTrue(warmUpMs > 0L)
                onProgress(1f)
                TransferResult(
                    success = true,
                    bytesTransferred = target,
                    durationMs = 2_000L,
                    steadyStateBytes = 1_500_000L,
                    steadyStateDurationMs = 1_000L
                )
            }
        )
        val engine = PerformanceMeasurementEngine(
            transport = transport,
            activeTransportProvider = ActiveTransportProvider { NetworkTransport.WIFI }
        )

        val result = engine.runMeasurement(
            sessionId = "sess-warmup",
            endpoint = primaryEndpoint,
            config = MeasurementConfig(
                downloadPayloadBytes = 5_000_000L,
                uploadPayloadBytes = 2_000_000L,
                rttSampleCount = 5,
                warmUpMs = 1_000L,
                rttInterProbeDelayMs = 0L
            )
        )

        // Download: floor(4_000_000 * 8 / 2.0) = 16_000_000; Upload: floor(1_500_000 * 8 / 1.0) = 12_000_000
        assertEquals(16_000_000L, result.downloadBps)
        assertEquals(12_000_000L, result.uploadBps)
        assertEquals(5_000_000L, result.bytesDownloaded)
        assertEquals(2_000_000L, result.bytesUploaded)
        assertEquals(MeasurementStatus.COMPLETED, result.status)
    }

    @Test
    fun `endpoint registry filters unhealthy endpoints and supports RETEST_SECOND_ENDPOINT lookup`() {
        val registry = MeasurementEndpointRegistry.default()
        val primary = registry.selectPrimary(preferredRegion = "uz-central")
        assertNotNull(primary)
        assertEquals("ep-uz-tashkent-01", primary!!.endpointId)

        val secondary = registry.selectSecondary(excludeEndpointId = primary.endpointId)
        assertNotNull(secondary)
        assertNotEquals(primary.endpointId, secondary!!.endpointId)
        assertNotEquals(primary.region, secondary.region)

        val degradedRegistry = registry.withHealth(primary.endpointId, healthy = false)
        assertFalse(degradedRegistry.healthyEndpoints().any { it.endpointId == primary.endpointId })
        val fallbackPrimary = degradedRegistry.selectPrimary(preferredRegion = "uz-central")
        assertNotNull(fallbackPrimary)
        assertNotEquals(primary.endpointId, fallbackPrimary!!.endpointId)
    }
}
