package ai.signalboost.measurement

import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetComplianceAnalyzerTest {

    private val primaryEndpoint = MeasurementEndpoint(
        endpointId = "ep-uz-tashkent-01",
        region = "uz-central",
        protocol = "HTTPS",
        baseUrl = "https://perf-uz-1.signalboost.ai",
        healthy = true
    )

    private class FakeNetworkProbeTransport(
        private val downloadHandler: suspend (Long) -> TransferResult = { target ->
            TransferResult(success = true, bytesTransferred = target, durationMs = 1_000L)
        },
        private val uploadHandler: suspend (Long) -> TransferResult = { target ->
            TransferResult(success = true, bytesTransferred = target, durationMs = 1_000L)
        }
    ) : NetworkProbeTransport {
        private val rttIndex = AtomicInteger(0)
        val lastDownloadTarget = AtomicLong(-1L)
        val lastUploadTarget = AtomicLong(-1L)

        override suspend fun probeEndpointHealth(endpoint: MeasurementEndpoint, timeoutMs: Long): Boolean = true

        override suspend fun measureDnsMillis(host: String): DnsProbeResult =
            DnsProbeResult(success = true, durationMs = 12.0, resolverPath = "system-dns")

        override suspend fun measureRttMillis(endpoint: MeasurementEndpoint, timeoutMs: Long): RttSampleResult {
            rttIndex.incrementAndGet()
            return RttSampleResult(success = true, rttMs = 25.0)
        }

        override suspend fun measureDownload(
            endpoint: MeasurementEndpoint,
            targetBytes: Long,
            warmUpMs: Long,
            onProgress: (Float) -> Unit
        ): TransferResult {
            lastDownloadTarget.set(targetBytes)
            onProgress(1f)
            return downloadHandler(targetBytes)
        }

        override suspend fun measureUpload(
            endpoint: MeasurementEndpoint,
            targetBytes: Long,
            warmUpMs: Long,
            onProgress: (Float) -> Unit
        ): TransferResult {
            lastUploadTarget.set(targetBytes)
            onProgress(1f)
            return uploadHandler(targetBytes)
        }
    }

    private fun measurement(
        id: String,
        download: Long = 0L,
        upload: Long = 0L,
        status: MeasurementStatus = MeasurementStatus.COMPLETED,
        flags: Set<QualityFlag> = setOf(QualityFlag.VALID)
    ): PerformanceMeasurement = PerformanceMeasurement(
        measurementId = id,
        sessionId = "sess-budget",
        testMethodVersion = "perf-1.0.0",
        endpointId = primaryEndpoint.endpointId,
        endpointRegion = primaryEndpoint.region,
        protocol = "HTTPS",
        startedAtIso = "2026-12-21T05:00:00Z",
        completedAtIso = "2026-12-21T05:00:10Z",
        bytesDownloaded = download,
        bytesUploaded = upload,
        status = status,
        qualityFlags = flags
    )

    @Test
    fun `budget targets match MEASUREMENT_PROTOTYPE_PLAN hard guards`() {
        assertEquals(250_000L, MeasurementBudgetTargets.QUICK_HEALTH_MAX_BYTES)
        assertEquals(40_000_000L, MeasurementBudgetTargets.STANDARD_HARD_BYTE_CAP)
        assertEquals(20_000L, MeasurementBudgetTargets.STANDARD_MAX_DURATION_MS)
        assertEquals(1.0, MeasurementBudgetTargets.ACTIVE_BATTERY_DELTA_PERCENT_MAX, 0.0)
        assertEquals(0.0, MeasurementBudgetTargets.IDLE_BACKGROUND_DRAIN_PERCENT_MAX, 0.0)
        assertEquals(500L, MeasurementBudgetTargets.CANCEL_TO_IDLE_MAX_MS)
    }

    @Test
    fun `quick health profile stays under quick-health byte budget for disclosed payload`() {
        val range = MeasurementConfig.QUICK_HEALTH.estimateDataUsageRangeMb()
        assertTrue(range.endInclusive <= 0.25)
        assertEquals(0L, MeasurementConfig.QUICK_HEALTH.downloadPayloadBytes)
        assertEquals(0L, MeasurementConfig.QUICK_HEALTH.uploadPayloadBytes)
        assertEquals(
            MeasurementBudgetTargets.QUICK_HEALTH_MAX_DURATION_MS,
            MeasurementConfig.QUICK_HEALTH.maxDurationMs
        )
    }

    @Test
    fun `hard byte cap truncates download and upload targets and marks PARTIAL`() = runBlocking {
        val transport = FakeNetworkProbeTransport()
        val engine = PerformanceMeasurementEngine(
            transport = transport,
            activeTransportProvider = ActiveTransportProvider { NetworkTransport.WIFI }
        )

        // Cap of 5 MB with 4 MB download + 4 MB upload requested → download 4 MB, upload 1 MB
        val result = engine.runMeasurement(
            sessionId = "sess-cap",
            endpoint = primaryEndpoint,
            config = MeasurementConfig(
                downloadPayloadBytes = 4_000_000L,
                uploadPayloadBytes = 4_000_000L,
                rttSampleCount = 5,
                warmUpMs = 0L,
                rttInterProbeDelayMs = 0L,
                hardByteCapBytes = 5_000_000L
            )
        )

        assertEquals(4_000_000L, transport.lastDownloadTarget.get())
        assertEquals(1_000_000L, transport.lastUploadTarget.get())
        assertEquals(4_000_000L, result.bytesDownloaded)
        assertEquals(1_000_000L, result.bytesUploaded)
        assertEquals(MeasurementStatus.PARTIAL, result.status)
        assertTrue(QualityFlag.PARTIAL in result.qualityFlags)
        assertFalse(QualityFlag.VALID in result.qualityFlags)
        assertTrue(
            BudgetComplianceAnalyzer.totalTransferBytes(result) <= 5_000_000L
        )
    }

    @Test
    fun `disclosure compliance accepts actual bytes inside pre-test range`() {
        val config = MeasurementConfig(
            downloadPayloadBytes = 5_000_000L,
            uploadPayloadBytes = 2_000_000L,
            rttSampleCount = 5,
            warmUpMs = 0L
        )
        val range = config.estimateDataUsageRangeMb()
        val run = measurement(
            id = "m1",
            download = 5_000_000L,
            upload = 2_000_000L
        )
        val check = BudgetComplianceAnalyzer.checkDisclosure(run, range)
        assertTrue(check.withinDisclosedBounds)
        assertTrue(check.underHardByteCap)
        // Payload-only actual may sit below disclosed min (which includes probe overhead).
        assertTrue(check.actualTransferMb < range.start)
        assertTrue(check.actualTransferMb <= range.endInclusive)

        val over = measurement(id = "over", download = 50_000_000L, upload = 0L)
        val overCheck = BudgetComplianceAnalyzer.checkDisclosure(over, range)
        assertFalse(overCheck.withinDisclosedBounds)
        assertFalse(overCheck.underHardByteCap)
    }

    @Test
    fun `batch evaluator flags hard-cap breaches and cancelled accounting`() {
        val ok = measurement("ok", download = 5_000_000L, upload = 2_000_000L)
        val cancelled = measurement(
            id = "cancel",
            download = 500_000L,
            upload = 0L,
            status = MeasurementStatus.CANCELLED,
            flags = setOf(QualityFlag.CANCELLED)
        )
        val over = measurement(
            id = "over",
            download = 30_000_000L,
            upload = 15_000_000L
        )

        val batch = BudgetComplianceAnalyzer.evaluateBatch(
            runs = listOf(ok, cancelled, over),
            disclosedRangeByMeasurementId = mapOf(
                "ok" to (7.0..8.5),
                "cancel" to (0.0..8.5)
            )
        )

        assertEquals(3, batch.runCount)
        assertEquals(1, batch.cancelledRunCount)
        assertTrue(batch.cancelledRunsStopByteGrowth)
        assertFalse(batch.allUnderHardByteCap)
        assertEquals(45_000_000L, batch.maxSingleRunTransferBytes)
        assertTrue(batch.disclosureChecks.all { it.withinDisclosedBounds })
    }

    @Test
    fun `remainingByteBudget and cappedTargetBytes never go negative`() {
        assertEquals(0L, BudgetComplianceAnalyzer.remainingByteBudget(1_000L, 2_000L))
        assertEquals(250L, BudgetComplianceAnalyzer.remainingByteBudget(1_000L, 750L))
        assertEquals(0L, BudgetComplianceAnalyzer.cappedTargetBytes(500L, 0L))
        assertEquals(100L, BudgetComplianceAnalyzer.cappedTargetBytes(500L, 100L))
    }
}
